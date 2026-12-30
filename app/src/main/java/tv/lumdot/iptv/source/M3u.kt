package tv.lumdot.iptv.source

import tv.lumdot.iptv.data.*
import java.io.BufferedReader

object M3u {
    private val ATTR = Regex("""([A-Za-z0-9_-]+)="([^"]*)"""")
    private val EPISODE = Regex("""^(.*?)[\s._-]*\bS(\d{1,2})[\s._-]*E(\d{1,3})\b.*$""", RegexOption.IGNORE_CASE)
    private val VOD_EXT = listOf(".mp4", ".mkv", ".avi", ".mov", ".m4v")

    data class Result(val catalog: Catalog, val episodes: Map<String, List<Episode>>)

    fun parse(reader: BufferedReader): Result {
        val items = ArrayList<Item>()
        val categories = Kind.values().associateWith { LinkedHashSet<String>() }
        val episodes = LinkedHashMap<String, MutableList<Episode>>()
        var epgUrls = emptyList<String>()
        var info: String? = null
        var group = ""
        var userAgent = ""
        var referrer = ""
        var order = 0
        var number = 0
        var sawHeader = false
        reader.forEachLine { raw ->
            val line = raw.trim().removePrefix("\uFEFF")
            when {
                line.startsWith("#EXTM3U") -> {
                    sawHeader = true
                    val a = attributes(line)
                    epgUrls = (a["url-tvg"] ?: a["x-tvg-url"] ?: "").split(',').map { it.trim() }.filter { it.startsWith("http") }
                }
                line.startsWith("#EXTINF") -> info = line
                line.startsWith("#EXTGRP:") -> group = line.substringAfter(':').trim()
                line.startsWith("#EXTVLCOPT:") -> {
                    val opt = line.substringAfter(':')
                    if (opt.startsWith("http-user-agent=")) userAgent = opt.substringAfter('=')
                    if (opt.startsWith("http-referrer=")) referrer = opt.substringAfter('=')
                }
                line.isEmpty() || line.startsWith("#") -> {}
                else -> {
                    val meta = info
                    if (meta != null) {
                        val split = metadataEnd(meta)
                        val a = attributes(if (split < 0) meta else meta.substring(0, split))
                        // The display name follows the first comma outside quotes and is kept as sent.
                        val name = (if (split < 0) "" else meta.substring(split + 1).trim()).ifEmpty { a["tvg-name"].orEmpty() }
                        val cat = a["group-title"]?.ifEmpty { null } ?: group
                        val path = line.substringBefore('?').lowercase()
                        val kind = when {
                            path.contains("/series/") -> Kind.SERIES
                            path.contains("/movie/") || VOD_EXT.any { path.endsWith(it) } ->
                                if (EPISODE.matches(name)) Kind.SERIES else Kind.MOVIE
                            else -> Kind.LIVE
                        }
                        val added = a["added"]?.toLongOrNull() ?: 0L
                        val logo = a["tvg-logo"].orEmpty()
                        if (kind == Kind.SERIES) {
                            val m = EPISODE.matchEntire(name)
                            val show = m?.groupValues?.get(1)?.ifEmpty { null } ?: name
                            val id = "s:$cat:$show"
                            val list = episodes.getOrPut(id) {
                                items.add(Item(id, kind, show, logo, cat, added = added, order = order++))
                                categories.getValue(kind).add(cat)
                                ArrayList()
                            }
                            list.add(Episode(line, m?.groupValues?.get(2)?.toInt() ?: 1, m?.groupValues?.get(3)?.toInt() ?: (list.size + 1), name, line, image = logo))
                        } else {
                            val catchup = a["catchup"] ?: a["catchup-type"] ?: ""
                            val days = (a["catchup-days"] ?: a["tvg-rec"] ?: a["timeshift"])?.toIntOrNull() ?: 0
                            val chno = a["tvg-chno"]?.toIntOrNull()
                            items.add(Item(
                                id = line, kind = kind, name = name, logo = logo, group = cat, url = line, added = added, order = order++,
                                number = if (kind == Kind.LIVE) chno ?: ++number else 0,
                                epgId = a["tvg-id"].orEmpty(),
                                archiveDays = if (days > 0) days else if (catchup.isNotEmpty()) 1 else 0,
                                catchupType = catchup.ifEmpty { if (days > 0) "shift" else "" },
                                catchupSource = a["catchup-source"].orEmpty(),
                                radio = a["radio"] == "true", userAgent = userAgent, referrer = referrer,
                            ))
                            categories.getValue(kind).add(cat)
                        }
                    }
                    info = null; group = ""; userAgent = ""; referrer = ""
                }
            }
        }
        require(sawHeader || items.isNotEmpty()) { "This is not an M3U playlist" }
        val cats = categories.mapValues { (_, v) -> v.filter { it.isNotEmpty() } }
        return Result(Catalog(items, cats, epgUrls = epgUrls), episodes)
    }

    private fun attributes(line: String) = ATTR.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }

    private fun metadataEnd(line: String): Int {
        var quoted = false
        for (i in line.indices) {
            if (line[i] == '"') quoted = !quoted
            else if (line[i] == ',' && !quoted) return i
        }
        return -1
    }
}

package tv.lumdot.iptv.source

import tv.lumdot.iptv.data.*
import java.io.File

/** A connected provider. All calls block and belong on a background thread. */
interface Source {
    fun load(): Catalog
    fun episodes(series: Item): List<Episode>
    fun info(item: Item): Info = Info(rating = item.rating, year = item.year, genre = item.group)
    /** The URL to hand to a player or recorder right now. */
    fun resolve(item: Item): String = item.url
    fun resolveEpisode(episode: Episode): String = episode.url
    /** The exact handoff URI, if it is already known without calling a portal. */
    fun readyPlaybackUrl(item: Item, episode: Episode?): String? = episode?.url ?: item.url
    /** Stream of a past (or current, for Start over) stretch of a channel; null when not supported. */
    fun catchup(channel: Item, start: Long, end: Long): String? = null
    /** The provider's own guide, as XMLTV links. */
    fun guideUrls(catalog: Catalog): List<String> = catalog.epgUrls
    /** Provider guide for one channel, for providers without an XMLTV link. */
    fun guide(channel: Item, from: Long, to: Long): List<Programme> = emptyList()
    /** Provider guide for all channels at once, where the provider offers it without XMLTV. */
    fun guideAll(channels: List<Item>, from: Long, to: Long): List<Programme> = emptyList()

    companion object {
        fun of(profile: Profile): Source = when (profile.type) {
            SourceType.XTREAM -> Xtream(profile)
            SourceType.STALKER -> Stalker(profile)
            else -> Playlist(profile)
        }

        fun base(url: String): String {
            val u = url.trim().trimEnd('/')
            return if (u.contains("://")) u else "http://$u"
        }
    }
}

class Playlist(private val profile: Profile) : Source {
    private var episodes: Map<String, List<Episode>> = emptyMap()

    override fun load(): Catalog {
        val input = when (profile.type) {
            SourceType.M3U_LINK -> Http.stream(Source.base(profile.url))
            else -> Http.unzip(File(profile.url).inputStream()) // files and pasted text are copied into app storage
        }
        val result = input.bufferedReader().use { M3u.parse(it) }
        episodes = result.episodes
        return result.catalog
    }

    override fun episodes(series: Item): List<Episode> {
        if (episodes.isEmpty()) load()
        return episodes[series.id].orEmpty()
    }

    override fun catchup(channel: Item, start: Long, end: Long) = Catchup.url(channel, start, end, System.currentTimeMillis())

    override fun guideUrls(catalog: Catalog) = listOf(profile.epgUrl).filter { it.isNotBlank() } + catalog.epgUrls
}

/** Catch-up address styles used by playlists. */
object Catchup {
    fun url(c: Item, start: Long, end: Long, now: Long): String? {
        if (c.catchupType.isEmpty()) return null
        val s = start / 1000
        val d = (minOf(end, now) - start) / 1000
        fun fill(template: String) = template
            .replace("\${start}", "$s").replace("{utc}", "$s").replace("\${timestamp}", "${now / 1000}").replace("{lutc}", "${now / 1000}")
            .replace("\${end}", "${end / 1000}").replace("{utcend}", "${end / 1000}")
            .replace("\${offset}", "${(now - start) / 1000}").replace("\${duration}", "$d").replace("{duration}", "$d")
        val join = if (c.url.contains('?')) "&" else "?"
        return when (c.catchupType.lowercase()) {
            "default" -> c.catchupSource.ifEmpty { null }?.let { fill(it) }
            "append" -> c.catchupSource.ifEmpty { null }?.let { c.url + fill(it) }
            "shift", "timeshift" -> "${c.url}${join}utc=$s&lutc=${now / 1000}"
            "flussonic", "fs", "flussonic-hls", "flussonic-ts" -> {
                val base = c.url.substringBefore('?')
                val query = c.url.substringAfter('?', "").let { if (it.isEmpty()) "" else "?$it" }
                val ext = if (base.endsWith(".ts") || base.endsWith("/mpegts")) "ts" else "m3u8"
                "${base.substringBeforeLast('/')}/archive-$s-$d.$ext$query"
            }
            else -> null
        }
    }
}

package tv.lumdot.iptv.source

import org.json.JSONArray
import org.json.JSONObject
import tv.lumdot.iptv.data.*
import java.net.URL
import java.net.URLEncoder

/** Ministra / Stalker middleware portal, signed in by MAC address. */
class Stalker(private val profile: Profile) : Source {
    private var endpoint = ""
    private var token = ""
    private val mac = profile.mac.trim().uppercase()

    private fun headers() = mapOf(
        "User-Agent" to "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3",
        "X-User-Agent" to "Model: MAG250; Link: WiFi",
        "Cookie" to "mac=${URLEncoder.encode(mac, "UTF-8")}; stb_lang=en; timezone=UTC",
        "Referer" to Source.base(profile.url) + "/",
        "Authorization" to if (token.isEmpty()) "" else "Bearer $token",
    )

    @Synchronized
    fun connect() {
        if (token.isNotEmpty()) return
        val given = Source.base(profile.url)
        val root = URL(given).let { "${it.protocol}://${it.authority}" }
        val path = URL(given).path.removeSuffix("/c").removeSuffix("/")
        val candidates = listOf(
            "$root$path/server/load.php", "$root$path/portal.php",
            "$root/stalker_portal/server/load.php", "$root/portal.php",
        ).distinct()
        var last: Exception? = null
        for (candidate in candidates) {
            try {
                val js = JSONObject(Http.text("$candidate?type=stb&action=handshake&JsHttpRequest=1-xml", headers())).getJSONObject("js")
                token = js.getString("token")
                endpoint = candidate
                call("type=stb&action=get_profile")
                return
            } catch (e: Exception) {
                token = ""
                endpoint = ""
                last = e
            }
        }
        throw IllegalStateException("The portal did not accept the connection: ${last?.message}")
    }

    private fun call(query: String): Any? = JSONObject(Http.text("$endpoint?$query&JsHttpRequest=1-xml", headers())).opt("js")
    private fun array(value: Any?): List<JSONObject> {
        val a = value as? JSONArray ?: (value as? JSONObject)?.optJSONArray("data") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }
    private fun JSONObject.str(key: String) = if (isNull(key)) "" else optString(key)
    private fun genres(query: String) = array(call(query)).filter { it.str("id") != "*" }.associate { it.str("id") to it.str("title") }

    private fun logo(value: String) = when {
        value.isEmpty() || value.startsWith("http") -> value
        value.startsWith("/") -> URL(URL(endpoint), value).toString()
        else -> endpoint.substringBefore("/server/load.php").substringBefore("/portal.php") + "/misc/logos/320/" + value
    }

    private fun pages(query: String, max: Int = 400): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        for (page in 1..max) {
            val js = call("$query&p=$page") as? JSONObject ?: break
            val rows = array(js)
            out.addAll(rows)
            val total = js.optInt("total_items", -1)
            if (rows.isEmpty() || (total >= 0 && out.size >= total)) break
        }
        return out
    }

    override fun load(): Catalog {
        connect()
        val dates = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
        fun added(item: JSONObject): Long {
            val text = item.str("added")
            if (text.isEmpty()) return 0
            return runCatching { dates.parse(text)?.time?.div(1000) ?: 0 }.getOrDefault(0)
        }
        val items = ArrayList<Item>()
        val categories = HashMap<Kind, List<String>>()
        var order = 0
        val genres = genres("type=itv&action=get_genres")
        categories[Kind.LIVE] = genres.values.toList()
        for (o in array(call("type=itv&action=get_all_channels"))) {
            val days = o.str("tv_archive_duration").toIntOrNull()?.let { (it + 23) / 24 } ?: 0
            val archive = o.str("enable_tv_archive") == "1" || o.str("archive") == "1"
            items.add(Item(o.str("id"), Kind.LIVE, o.str("name"), logo(o.str("logo")), genres[o.str("tv_genre_id")].orEmpty(),
                o.str("cmd"), added(o), order++, o.str("number").toIntOrNull() ?: 0, o.str("xmltv_id"),
                if (archive) maxOf(1, days) else 0, if (archive) "stalker" else ""))
        }
        // Radio and video libraries are optional parts of a portal.
        runCatching {
            for (o in pages("type=radio&action=get_ordered_list")) {
                items.add(Item("radio-" + o.str("id"), Kind.LIVE, o.str("name"), logo(o.str("logo")), "", o.str("cmd"), added(o), order++,
                    o.str("number").toIntOrNull() ?: 0, radio = true))
            }
        }
        for ((type, kind) in listOf("vod" to Kind.MOVIE, "series" to Kind.SERIES)) {
            runCatching {
                val cats = genres("type=$type&action=get_categories")
                categories[kind] = cats.values.toList()
                for (o in pages("type=$type&action=get_ordered_list&category=*&sortby=added")) {
                    items.add(Item(o.str("id"), kind, o.str("name"), logo(o.str("screenshot_uri")), cats[o.str("category_id")].orEmpty(),
                        o.str("cmd"), added(o), order++, rating = o.str("rating_imdb"), year = o.str("year").take(4)))
                }
            }
        }
        return Catalog(items, categories)
    }

    private fun link(type: String, cmd: String, extra: String = ""): String {
        connect()
        val js = call("type=$type&action=create_link&cmd=${URLEncoder.encode(cmd, "UTF-8")}$extra") as JSONObject
        val value = js.str("cmd").ifEmpty { throw IllegalStateException("The portal did not give a stream link") }
        return value.substringAfterLast(' ')
    }

    override fun readyPlaybackUrl(item: Item, episode: Episode?): String? =
        if (item.radio && episode == null) item.url.substringAfterLast(' ') else null

    override fun resolve(item: Item): String = when {
        item.radio -> item.url.substringAfterLast(' ')
        item.kind == Kind.LIVE -> link("itv", item.url)
        else -> link("vod", item.url)
    }

    override fun episodes(series: Item): List<Episode> {
        connect()
        return pages("type=series&action=get_ordered_list&movie_id=${URLEncoder.encode(series.id, "UTF-8")}").flatMap { season ->
            val number = Regex("\\d+").findAll(season.str("name")).lastOrNull()?.value?.toInt() ?: 1
            val list = season.optJSONArray("series") ?: JSONArray()
            (0 until list.length()).map { list.getInt(it) }.sorted().map { n ->
                Episode("${season.str("id")}:$n", number, n, "Episode $n", season.str("cmd") + "\n" + n)
            }
        }.sortedWith(compareBy({ it.season }, { it.number }))
    }

    override fun resolveEpisode(episode: Episode): String {
        val (cmd, n) = episode.url.split('\n')
        return link("vod", cmd, "&series=$n")
    }

    override fun catchup(channel: Item, start: Long, end: Long): String? {
        if (channel.archiveDays <= 0) return null
        val programme = guide(channel, start, start + 1000).firstOrNull { it.start == start } ?: guide(channel, start, start + 1000).firstOrNull() ?: return null
        val id = archiveIds[channel.id to programme.start] ?: return null
        return link("tv_archive", "auto /media/$id.mpg")
    }

    private val archiveIds = HashMap<Pair<String, Long>, String>()

    override fun guideAll(channels: List<Item>, from: Long, to: Long): List<Programme> {
        connect()
        val hours = ((to - System.currentTimeMillis()) / 3_600_000).coerceIn(12, 96)
        val data = (call("type=itv&action=get_epg_info&period=$hours") as? JSONObject)?.optJSONObject("data") ?: return emptyList()
        val wanted = channels.mapTo(HashSet()) { it.id }
        val out = ArrayList<Programme>()
        for (id in data.keys()) {
            if (id !in wanted) continue
            val rows = data.optJSONArray(id) ?: continue
            for (i in 0 until rows.length()) {
                val o = rows.getJSONObject(i)
                val start = o.optLong("start_timestamp") * 1000
                val stop = o.optLong("stop_timestamp") * 1000
                if (stop > from && start < to) out.add(Programme(id, start, stop, o.str("name"), o.str("descr"), o.optInt("mark_archive") == 1))
            }
        }
        return out
    }

    override fun guide(channel: Item, from: Long, to: Long): List<Programme> {
        connect()
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        val out = ArrayList<Programme>()
        var t = from
        while (t < to + 86_400_000) {
            val rows = pages("type=epg&action=get_simple_data_table&ch_id=${channel.id}&date=${day.format(java.util.Date(t))}", 10)
            for (o in rows) {
                val start = o.optLong("start_timestamp") * 1000
                val stop = o.optLong("stop_timestamp") * 1000
                if (stop > from && start < to) {
                    out.add(Programme(channel.id, start, stop, o.str("name"), o.str("descr"), o.optInt("mark_archive") == 1))
                    archiveIds[channel.id to start] = o.str("id")
                }
            }
            t += 86_400_000
        }
        return out.distinctBy { it.start }.sortedBy { it.start }
    }
}

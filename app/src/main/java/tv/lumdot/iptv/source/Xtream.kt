package tv.lumdot.iptv.source

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import tv.lumdot.iptv.data.*
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.SimpleTimeZone
import java.util.TimeZone
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

class Xtream(private val profile: Profile) : Source {
    private val base = Source.base(profile.url)
    private val user = URLEncoder.encode(profile.username, "UTF-8")
    private val pass = URLEncoder.encode(profile.password, "UTF-8")
    private var serverZone: String? = null
    /** How far the server's clock reads from UTC, worked out from the two times it reports. */
    private var serverShift: Int? = null

    data class Account(val status: String, val expires: Long, val maxConnections: Int)

    fun account(): Account {
        val root = JSONObject(Http.text("$base/player_api.php?username=$user&password=$pass"))
        val info = root.optJSONObject("user_info")
        require(info != null && info.optInt("auth", 0) == 1) { "The server rejected this username or password" }
        val server = root.optJSONObject("server_info")
        serverZone = server?.optString("timezone")?.ifEmpty { null }
        serverShift = server?.let { clockShift(it.optString("time_now"), it.optLong("timestamp_now")) }
        return Account(info.optString("status"), info.optString("exp_date").toLongOrNull() ?: 0, info.optString("max_connections").toIntOrNull() ?: 0)
    }

    private fun api(action: String, extra: String = "") = Http.text("$base/player_api.php?username=$user&password=$pass&action=$action$extra")
    private fun list(action: String): List<JSONObject> = JSONArray(api(action)).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }

    private fun JSONObject.str(key: String) = if (isNull(key)) "" else optString(key)

    fun liveUrl(id: String) = "$base/live/$user/$pass/$id.ts"

    override fun load(): Catalog {
        val account = account()
        val items = ArrayList<Item>()
        val categories = HashMap<Kind, List<String>>()
        var order = 0
        fun names(action: String) = list(action).associate { it.str("category_id") to it.str("category_name") }

        // Catalog metadata requests do not start playback. Run the independent tabs concurrently,
        // within a shared three-request budget even if the user switches profiles during a load.
        val liveTask = catalogRequests.submit<Pair<Map<String, String>, List<JSONObject>>> {
            names("get_live_categories") to list("get_live_streams")
        }
        fun optional(categoryAction: String, itemAction: String) = catalogRequests.submit<Pair<Map<String, String>, List<JSONObject>>> {
            val labels = runCatching { names(categoryAction) }.getOrNull() ?: return@submit emptyMap<String, String>() to emptyList()
            labels to runCatching { list(itemAction) }.getOrDefault(emptyList())
        }
        val movieTask = optional("get_vod_categories", "get_vod_streams")
        val seriesTask = optional("get_series_categories", "get_series")
        val (live, liveRows) = try { liveTask.get() } catch (e: Exception) {
            movieTask.cancel(true)
            seriesTask.cancel(true)
            throw if (e is ExecutionException) e.cause ?: e else e
        }
        categories[Kind.LIVE] = live.values.toList()
        for (o in liveRows) {
            val id = o.str("stream_id")
            val archive = if (o.optInt("tv_archive") == 1) o.str("tv_archive_duration").toIntOrNull() ?: 0 else 0
            items.add(Item(id, Kind.LIVE, o.str("name"), o.str("stream_icon"), live[o.str("category_id")].orEmpty(),
                liveUrl(id), o.str("added").toLongOrNull() ?: 0, order++, o.optInt("num"),
                o.str("epg_channel_id"), archive, if (archive > 0) "xtream" else "", radio = o.str("stream_type") == "radio_streams"))
        }
        // A panel without this library must not stop the rest from loading.
        runCatching {
            val (movies, movieRows) = movieTask.get()
            categories[Kind.MOVIE] = movies.values.toList()
            for (o in movieRows) {
                val id = o.str("stream_id")
                val ext = o.str("container_extension").ifEmpty { "mp4" }
                items.add(Item(id, Kind.MOVIE, o.str("name"), o.str("stream_icon"), movies[o.str("category_id")].orEmpty(),
                    "$base/movie/$user/$pass/$id.$ext", o.str("added").toLongOrNull() ?: 0, order++,
                    rating = o.str("rating"), year = o.str("year")))
            }
        }
        // A panel without this library must not stop the rest from loading.
        runCatching {
            val (series, seriesRows) = seriesTask.get()
            categories[Kind.SERIES] = series.values.toList()
            for (o in seriesRows) {
                items.add(Item(o.str("series_id"), Kind.SERIES, o.str("name"), o.str("cover"), series[o.str("category_id")].orEmpty(),
                    added = o.str("last_modified").toLongOrNull() ?: 0, order = order++,
                    rating = o.str("rating"), year = o.str("releaseDate").take(4)))
            }
        }
        return Catalog(items, categories, account.maxConnections)
    }

    override fun episodes(series: Item): List<Episode> {
        val root = JSONObject(api("get_series_info", "&series_id=${series.id}"))
        // Seasons come as an object keyed by number, or on some panels as a plain list.
        val seasons = root.optJSONObject("episodes")?.let { o -> o.keys().asSequence().map { it to o.getJSONArray(it) }.toList() }
            ?: root.optJSONArray("episodes")?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.let { "${it.optJSONObject(0)?.optInt("season", i + 1) ?: i + 1}" to it } } }
            ?: return emptyList()
        val out = ArrayList<Episode>()
        for ((key, a) in seasons) {
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val id = o.str("id")
                val info = o.optJSONObject("info")
                out.add(Episode(id, key.toIntOrNull() ?: 1, o.optInt("episode_num", i + 1), o.str("title"),
                    "$base/series/$user/$pass/$id.${o.str("container_extension").ifEmpty { "mp4" }}",
                    info?.str("duration").orEmpty(), info?.str("movie_image").orEmpty()))
            }
        }
        return out.sortedWith(compareBy({ it.season }, { it.number }))
    }

    override fun info(item: Item): Info {
        val action = if (item.kind == Kind.MOVIE) "get_vod_info&vod_id=${item.id}" else "get_series_info&series_id=${item.id}"
        val o = JSONObject(api(action)).optJSONObject("info") ?: return super.info(item)
        return Info(o.str("plot"), o.str("cast"), o.str("genre").ifEmpty { item.group }, o.str("duration"),
            o.str("rating").ifEmpty { item.rating }, o.str("releasedate").take(4).ifEmpty { item.year }, o.str("movie_image"))
    }

    /** Xtream expects the start time written in the server's own timezone. */
    override fun catchup(channel: Item, start: Long, end: Long): String? {
        if (channel.archiveDays <= 0) return null
        if (serverZone == null && serverShift == null) account()
        val format = SimpleDateFormat("yyyy-MM-dd:HH-mm", Locale.US)
        // The zone name knows about clock changes, so it is kept when it agrees with the server's clock.
        val named = serverZone?.let { TimeZone.getTimeZone(it) }
        val shift = serverShift
        format.timeZone = if (shift != null && (named == null || named.getOffset(System.currentTimeMillis()) != shift))
            SimpleTimeZone(shift, "server") else named ?: TimeZone.getTimeZone("UTC")
        val minutes = maxOf(1, (end - start) / 60_000)
        return "$base/timeshift/$user/$pass/$minutes/${format.format(Date(start))}/${channel.id}.ts"
    }

    private fun clockShift(wall: String, seconds: Long): Int? {
        if (seconds <= 0) return null
        val utc = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC"); isLenient = false }
        val read = runCatching { utc.parse(wall)?.time }.getOrNull() ?: return null
        val quarter = 15 * 60_000L
        val shift = Math.round((read - seconds * 1000) / quarter.toDouble()) * quarter
        return shift.takeIf { Math.abs(it) <= 14 * 3_600_000L }?.toInt()
    }

    override fun guideUrls(catalog: Catalog) = listOf("$base/xmltv.php?username=$user&password=$pass")

    override fun guide(channel: Item, from: Long, to: Long): List<Programme> {
        val a = JSONObject(api("get_simple_data_table", "&stream_id=${channel.id}")).optJSONArray("epg_listings") ?: return emptyList()
        fun decode(s: String) = String(Base64.decode(s, Base64.DEFAULT))
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            Programme(channel.id, it.optLong("start_timestamp") * 1000, it.optLong("stop_timestamp") * 1000,
                decode(it.str("title")), decode(it.str("description")), it.optInt("has_archive") == 1)
        }.filter { it.end > from && it.start < to }
    }
    private companion object {
        val catalogRequests = Executors.newFixedThreadPool(3) { action ->
            Thread(action, "catalog-request").apply { isDaemon = true }
        }
    }

}

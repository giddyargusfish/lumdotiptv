package tv.lumdot.iptv.epg

import android.content.Context
import org.json.JSONObject
import tv.lumdot.iptv.data.*
import tv.lumdot.iptv.source.Source
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.Locale

/**
 * Refreshes guide data: the provider's guide, then the user's XMLTV links, then free built-in
 * sources for the countries seen among the channels. Downloads are kept for a day so free
 * services are asked at most once daily.
 */
class GuideSync(private val context: Context, private val db: GuideDb, private val store: Store) {
    private data class Feed(val url: String, val rank: Int, val country: String? = null)

    fun sync(profile: Profile, source: Source, catalog: Catalog, force: Boolean = false, reread: Boolean = false) = synchronized(SYNC) {
        val channels = catalog.of(Kind.LIVE).filter { !it.radio }
        if (channels.isEmpty()) return@synchronized
        if (!force && !reread && System.currentTimeMillis() - store.guideSynced(profile.id) < Store.DAY_MS) return@synchronized
        val index = Matcher.Index(channels)
        val now = System.currentTimeMillis()
        val byCountry = channels.groupBy { Matcher.country(it) }
        val countryById = channels.associate { it.id to Matcher.country(it) }
        val pastDays = channels.maxOf { it.archiveDays }.coerceIn(0, 7)
        val from = now - pastDays * Store.DAY_MS - 6 * 3_600_000
        val to = now + 4 * Store.DAY_MS
        val own = runCatching { source.guideAll(channels, from, to) }.getOrDefault(emptyList())
        val picked = channels.mapNotNull { c -> store.guideOverride(profile.id, c.id)?.takeIf { it.isNotEmpty() }?.let { it to c.id } }.groupBy({ it.first }, { it.second })
        val feeds = source.guideUrls(catalog).map { Feed(it, 0) } + store.guideUrls.map { Feed(it, 1) } + imported() + builtInFeeds(channels)
        val staging = "guide-stage:${profile.id}"
        val covered = HashSet<String>()
        val seenUrls = HashSet<String>()
        var loaded = own.isNotEmpty()
        db.clear(staging)
        try {
            if (own.isNotEmpty()) db.batch {
                own.forEach {
                    db.add(staging, it.channel, 0, "0|portal|${it.channel}", it)
                    if (it.end > now && it.start < now + 12 * 3_600_000) covered.add(it.channel)
                }
            }
            for (feed in feeds) {
                val (url, rank, country) = feed
                val local = url == GuideImport.URL
                val prefix = if (local) "$rank|${GuideImport.LABEL}|" else if (rank <= 2) "$rank|${label(url)}|" else "$rank|${url.substringAfter("://")}|"
                // Later automatic sources fill gaps. A manually chosen listing is still loaded.
                if (rank > 2 && byCountry[country].orEmpty().all { it.id in covered } && picked.keys.none { it.startsWith(prefix) }) continue
                if (!seenUrls.add(url)) continue
                val file = (if (local) GuideImport.file(context) else runCatching { fetch(url, if (force && rank < 2) 0 else Store.DAY_MS) }.getOrNull()) ?: continue
                val targets = HashMap<String, List<String>>()
                val thisFeed = HashSet<String>()
                val ok = runCatching {
                    // A malformed/truncated feed rolls back its own rows, not every healthy feed.
                    db.batch {
                        Http.unzip(file.inputStream()).use { input ->
                            Xmltv.parse(input, from, to, { id, names ->
                                val matches = index.match(id, names).filter { channel ->
                                    rank <= 2 || countryById[channel] == null || countryById[channel] == country
                                }
                                (matches + picked[prefix + id].orEmpty()).distinct().also { targets[id] = it }.isNotEmpty()
                            }, { id, name -> db.addGuideChannel(staging, prefix + id, name) }) { p ->
                                targets[p.channel]?.forEach {
                                    // A built-in feed for another country only fills what nothing closer covers.
                                    val other = rank > 1 && country != null && countryById[it] != null && countryById[it] != country
                                    db.add(staging, it, if (other) rank + CROSS_COUNTRY else rank, prefix + p.channel, p)
                                    if (!other && p.end > now && p.start < now + 12 * 3_600_000) thisFeed.add(it)
                                }
                            }
                        }
                    }
                }.isSuccess
                if (ok) { loaded = true; covered.addAll(thisFeed) } else if (!local) file.delete()
            }
            if (loaded && (!db.hasData(profile.id) || db.hasData(staging))) {
                db.publish(staging, profile.id)
                store.setGuideSynced(profile.id, System.currentTimeMillis())
            }
        } finally {
            db.clear(staging)
        }
    }

    private fun imported() = if (store.importedGuideName != null && GuideImport.file(context).isFile) listOf(Feed(GuideImport.URL, 1)) else emptyList()

    /** Select only the supported feeds for the most represented countries, in source priority. */
    private fun builtInFeeds(channels: List<Item>): List<Feed> {
        val directory = JSONObject(context.assets.open("guide_sources.json").bufferedReader().use { it.readText() })
        val countryCounts = channels.mapNotNull { Matcher.country(it) }.groupingBy { it }.eachCount()
        val sources = directory.getJSONArray("sources")
        // Only countries with a free source take a place in the list.
        val supported = (0 until sources.length()).flatMapTo(HashSet()) { sources.getJSONObject(it).getJSONObject("countries").keys().asSequence().toList() }
        val countries = countryCounts.entries.filter { it.key in supported }.sortedByDescending { it.value }.take(MAX_COUNTRIES).map { it.key }
        var nextRank = 3
        return (0 until sources.length()).flatMap { i ->
            val spec = sources.getJSONObject(i)
            val rank = if (spec.optBoolean("fallback")) nextRank++ else 2
            val urls = spec.getJSONObject("countries")
            countries.mapNotNull { country -> urls.optString(country).takeIf { it.isNotEmpty() }?.let { Feed(it, rank, country) } }
        }.distinctBy { it.url }
    }

    fun builtIn(channels: List<Item>): List<String> = builtInFeeds(channels).map { it.url }

    private fun label(url: String) = url.substringAfter("://").substringBefore('/')

    private fun fetch(url: String, maxAge: Long): File? {
        val dir = File(context.cacheDir, "guide").apply { mkdirs() }
        val legacy = File(dir, Integer.toHexString(url.hashCode()) + ".xml")
        val openKey = GuideFetchLimit.openFile(url)
        val file = if (openKey == null) legacy else File(dir, "open-epg-" + openKey.substringAfterLast('/'))
        val now = System.currentTimeMillis()
        val fresh = if (openKey == null) maxAge else Store.DAY_MS
        if (file.isFile && now - file.lastModified() < fresh) return file
        // An older app version might already have downloaded this file as a manual guide.
        if (openKey != null && legacy.isFile && now - legacy.lastModified() < Store.DAY_MS) return legacy
        if (openKey != null && !GuideFetchLimit(context).reserve(openKey, now)) return file.takeIf { it.isFile }
        val temp = File.createTempFile("download-", ".part", dir)
        try {
            val connection = Http.open(url, timeoutMs = 45_000)
            try { connection.inputStream.use { input -> temp.outputStream().use { input.copyTo(it, 65536) } } }
            finally { connection.disconnect() }
            if (!temp.renameTo(file)) throw IOException("Could not store guide file")
            return file
        } catch (e: IOException) {
            return file.takeIf { it.isFile } ?: legacy.takeIf { it.isFile }
        } finally {
            temp.delete()
        }
    }

    companion object {
        private const val MAX_COUNTRIES = 6
        private const val CROSS_COUNTRY = 100
        private val SYNC = Any()
    }
}

/** Direct feed aliases (www, HTTP, query string) share the same persisted once-per-file limit. */
internal class GuideFetchLimit(context: Context) {
    private val prefs = context.getSharedPreferences("guide-fetch-limits", Context.MODE_PRIVATE)

    fun reserve(file: String, now: Long): Boolean = synchronized(LOCK) {
        if (prefs.contains(file) && now - prefs.getLong(file, 0) < Store.DAY_MS) return@synchronized false
        // Reserve before the request, including attempts that fail or are cancelled.
        prefs.edit().putLong(file, now).commit()
    }

    companion object {
        private val LOCK = Any()
        private val fileName = Regex("[a-z0-9_-]+[.]xml(?:[.]gz)?")

        fun openFile(url: String): String? {
            val uri = runCatching { URI(url) }.getOrNull() ?: return null
            val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return null
            if (host != "open-epg.com" && !host.endsWith(".open-epg.com")) return null
            val path = uri.normalize().path.orEmpty().lowercase(Locale.ROOT)
            val name = path.substringAfterLast('/')
            return if (fileName.matches(name)) "/files/$name" else null
        }
    }
}

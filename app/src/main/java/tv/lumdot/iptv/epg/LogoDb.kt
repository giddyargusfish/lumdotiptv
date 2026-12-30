package tv.lumdot.iptv.epg

import android.content.Context
import android.util.JsonReader
import tv.lumdot.iptv.data.Http
import tv.lumdot.iptv.data.Item
import tv.lumdot.iptv.data.Store
import java.io.File

/** Fallback logos from the free iptv-org database, for channels whose playlist has none. */
class LogoDb(private val context: Context) {
    fun lookup(channels: List<Item>): Map<String, String> {
        val missing = channels.filter { it.logo.isEmpty() }
        if (missing.isEmpty()) return emptyMap()
        val byName = missing.groupBy { Matcher.key(it.name) }
        val byEpg = missing.filter { it.epgId.isNotEmpty() }.groupBy { it.epgId.substringBefore('@').lowercase() }
        val wanted = HashMap<String, MutableList<Item>>() // database id to channels
        each("https://iptv-org.github.io/api/channels.json", "channels.json") { fields, names ->
            val id = fields["id"] ?: return@each
            val found = byEpg[id.lowercase()] ?: names.firstNotNullOfOrNull { n ->
                byName[Matcher.key(n)]?.filter { c -> Matcher.country(c).let { it == null || it.equals(fields["country"], true) || (it == "gb" && fields["country"] == "UK") } }?.ifEmpty { null }
            }
            found?.let { wanted.getOrPut(id) { ArrayList() }.addAll(it) }
        }
        val out = HashMap<String, String>()
        each("https://iptv-org.github.io/api/logos.json", "logos.json") { fields, _ ->
            val url = fields["url"] ?: return@each
            // Android can't draw SVG files here.
            if (url.substringBefore('?').endsWith(".svg", true)) return@each
            wanted[fields["channel"]]?.forEach { out.putIfAbsent(it.id, url) }
        }
        return out
    }

    private fun each(url: String, name: String, block: (Map<String, String>, List<String>) -> Unit) {
        val file = File(context.cacheDir, name)
        if (!file.exists() || System.currentTimeMillis() - file.lastModified() > 7 * Store.DAY_MS) {
            val temp = File(context.cacheDir, "$name.part")
            Http.stream(url).use { i -> temp.outputStream().use { i.copyTo(it) } }
            temp.renameTo(file)
        }
        JsonReader(file.bufferedReader()).use { r ->
            r.beginArray()
            while (r.hasNext()) {
                val fields = HashMap<String, String>()
                val names = ArrayList<String>()
                r.beginObject()
                while (r.hasNext()) {
                    val key = r.nextName()
                    when (r.peek()) {
                        android.util.JsonToken.STRING -> r.nextString().let { fields[key] = it; if (key == "name") names.add(0, it) }
                        android.util.JsonToken.BEGIN_ARRAY -> {
                            r.beginArray()
                            while (r.hasNext()) if (key == "alt_names" && r.peek() == android.util.JsonToken.STRING) names.add(r.nextString()) else r.skipValue()
                            r.endArray()
                        }
                        else -> r.skipValue()
                    }
                }
                r.endObject()
                block(fields, names)
            }
            r.endArray()
        }
    }
}

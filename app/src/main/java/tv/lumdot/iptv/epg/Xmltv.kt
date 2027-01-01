package tv.lumdot.iptv.epg

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import tv.lumdot.iptv.data.Programme
import java.io.InputStream
import java.util.Calendar
import java.util.TimeZone

/** Streaming XMLTV reader; guide files can be far bigger than memory. */
object Xmltv {
    /** [wanted] is asked once per guide channel, with its id and display names. */
    fun parse(input: InputStream, from: Long, to: Long, wanted: (String, List<String>) -> Boolean, channel: (String, String) -> Unit = { _, _ -> }, emit: (Programme) -> Unit): Boolean {
        val p = Xml.newPullParser()
        p.setInput(input, null)
        val names = HashMap<String, MutableList<String>>()
        val keep = HashMap<String, Boolean>()
        var event = p.eventType
        var validRoot = false
        var closed = false
        var channelId: String? = null
        var start = 0L
        var end = 0L
        var programme: String? = null
        var title = ""
        var desc = ""
        val category = StringBuilder()
        var fresh = false
        // A film from this year or last counts as new.
        val newYear = Calendar.getInstance(TimeZone.getTimeZone("UTC")).get(Calendar.YEAR) - 1
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && p.depth == 1) {
                require(p.name == "tv") { "This file is not an XMLTV guide" }
                validRoot = true
            }
            if (event == XmlPullParser.START_TAG) when (p.name) {
                "channel" -> channelId = p.getAttributeValue(null, "id")
                "display-name" -> channelId?.let { names.getOrPut(it) { ArrayList() }.add(p.nextText()) }
                "programme" -> {
                    val id = p.getAttributeValue(null, "channel") ?: ""
                    start = time(p.getAttributeValue(null, "start"))
                    end = time(p.getAttributeValue(null, "stop"))
                    val ok = id.isNotEmpty() && start != 0L && end > start && end > from && start < to && keep.getOrPut(id) { wanted(id, names[id].orEmpty()) }
                    programme = if (ok) id else null
                    title = ""; desc = ""; category.clear(); fresh = false
                }
                "title" -> if (programme != null && title.isEmpty()) title = p.nextText()
                "desc" -> if (programme != null && desc.isEmpty()) desc = p.nextText()
                "premiere", "new" -> if (programme != null) fresh = true
                "date" -> if (programme != null && (p.nextText().trim().take(4).toIntOrNull() ?: 0) >= newYear) fresh = true
                "category" -> if (programme != null && category.length < 200) category.append(p.nextText().take(60)).append('|')
            } else if (event == XmlPullParser.END_TAG) when (p.name) {
                "tv" -> if (p.depth == 1) closed = true
                "channel" -> { channelId?.let { channel(it, names[it]?.firstOrNull() ?: it) }; channelId = null }
                "programme" -> {
                    if (fresh) category.append(Events.NEW_TAG).append('|')
                    programme?.let { emit(Programme(it, start, end, title, desc.take(600), category = category.toString().trimEnd('|'))) }
                    programme = null
                }
            }
            event = p.next()
        }
        require(validRoot) { "This file is not an XMLTV guide" }
        return closed // false when the file stops before </tv>
    }

    /** "20261229200000 +0200" to epoch milliseconds; a missing offset means UTC. */
    fun time(value: String?): Long {
        if (value == null || value.length < 12) return 0
        fun n(a: Int, b: Int) = value.substring(a, b).toInt()
        return try {
            val c = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
            c.isLenient = false
            c.clear()
            c.set(n(0, 4), n(4, 6) - 1, n(6, 8), n(8, 10), n(10, 12), if (value.length >= 14 && value[12].isDigit()) n(12, 14) else 0)
            var t = c.timeInMillis
            val sign = value.indexOfAny(charArrayOf('+', '-'), 12)
            if (sign > 0 && value.length >= sign + 5) {
                val offset = (n(sign + 1, sign + 3) * 60 + n(sign + 3, sign + 5)) * 60_000L
                t += if (value[sign] == '+') -offset else offset
            }
            t
        } catch (e: IllegalArgumentException) { 0 }
    }
}

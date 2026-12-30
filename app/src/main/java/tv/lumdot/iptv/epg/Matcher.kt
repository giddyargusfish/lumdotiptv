package tv.lumdot.iptv.epg

import tv.lumdot.iptv.data.Item
import java.text.Normalizer
import java.util.Locale

/** Pairs channels with guide listings. Works on normalized copies; channel names are never changed. */
object Matcher {
    private val TAGS = Regex("""\b(uhd|fhd|hd|sd|hq|lq|4k|8k|hevc|h\.?265|h\.?264|1080p|720p|50fps|60fps|raw|backup|vip)\b""")
    private val MARKS = Regex("""\p{Mn}+""")
    private val BRACKETS = Regex("""\[[^\]]*]|\([^)]*\)""")
    /** A leading "label |" or "label:" in front of the real name. */
    private val SEGMENT = Regex("""^\s*([^|:]{0,14}?)\s*([|:])\s*(?=\S)""")
    /** "US - name". The space keeps names like "Al-Jazeera" whole. */
    private val DASH = Regex("""^\s*\(?([A-Za-z]{2,3})\)?(?:\s+-\s*|-\s+)(?=\S)""")
    private val ISO = Locale.getISOCountries().map { it.lowercase(Locale.ROOT) }.toHashSet()
    private val ALIASES = mapOf(
        "uk" to "gb", "gbr" to "gb", "eng" to "gb", "usa" to "us", "can" to "ca", "ger" to "de", "deu" to "de",
        "fra" to "fr", "ita" to "it", "esp" to "es", "tur" to "tr", "irn" to "ir", "ara" to "ae", "alb" to "al",
        "rus" to "ru", "ukr" to "ua", "srb" to "rs", "cro" to "hr", "mor" to "ma", "arg" to "ar", "bra" to "br",
        "ind" to "in", "pol" to "pl", "por" to "pt", "prt" to "pt", "nld" to "nl", "swe" to "se", "nor" to "no",
        "dnk" to "dk", "arm" to "am", "bih" to "ba", "col" to "co", "bu" to "bg", "rom" to "ro", "cze" to "cz", "bul" to "bg", "aus" to "au", "isr" to "il"
    )
    private val LABELS = setOf("spt", "sport", "sports", "spt-vip", "vip", "kids", "ex-yu", "news", "movies", "music", "hd", "fhd", "4k", "latin")

    private fun code(label: String): String? {
        val l = label.trim().removePrefix("(").removeSuffix(")").lowercase(Locale.ROOT)
        return ALIASES[l] ?: l.takeIf { it in ISO }
    }

    /** Removes the labels in front of a name and returns the name with the first country they named. */
    private fun split(name: String): Pair<String, String?> {
        var rest = name.trimStart(' ', '|', '\t')
        var country: String? = null
        while (true) {
            val segment = SEGMENT.find(rest)
            val match = segment ?: DASH.find(rest) ?: break
            val label = match.groupValues[1]
            val found = code(label)
            // A pipe always separates a label; a colon or dash after a short tag or a label we know.
            val isLabel = if (segment == null) found != null || label.length == 2
                else segment.groupValues[2] == "|" || label.length in 2..3 || label.lowercase(Locale.ROOT) in LABELS
            if (!isLabel) break
            if (country == null) country = found
            rest = rest.substring(match.range.last + 1).trimStart(' ', '|')
        }
        return rest to country
    }

    fun key(name: String): String {
        val plain = Normalizer.normalize(split(name).first, Normalizer.Form.NFKD).replace(MARKS, "").lowercase(Locale.ROOT)
        return plain.replace("+", "plus").replace("&", "and")
            .replace(BRACKETS, " ").replace(TAGS, " ").filter { it.isLetterOrDigit() }
    }

    /** Country code hinted by a channel: from its guide id, name tag or category. */
    fun country(c: Item): String? {
        val suffix = c.epgId.substringBefore('@').substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (suffix.length == 2) return ALIASES[suffix] ?: suffix
        return split(c.name).second ?: split(c.group).second
    }

    /** Index of the user's channels by guide id and by normalized name. */
    class Index(channels: List<Item>) {
        private val byId = channels.filter { it.epgId.isNotEmpty() }.groupBy { it.epgId.lowercase() }
        private val byName = channels.groupBy { key(it.name) }.filterKeys { it.isNotEmpty() }

        /** Channel ids served by one guide listing. An exact guide id wins over a name match. */
        fun match(guideId: String, names: List<String>): List<String> {
            byId[guideId.lowercase()]?.let { list -> return list.map { it.id } }
            for (n in names + guideId.substringBefore('@').substringBeforeLast('.')) {
                byName[key(n)]?.let { list -> return list.map { it.id } }
            }
            return emptyList()
        }
    }
}

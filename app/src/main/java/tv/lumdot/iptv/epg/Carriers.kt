package tv.lumdot.iptv.epg

import tv.lumdot.iptv.data.Item
import java.text.Normalizer
import java.util.Locale

/** Telling that two names mean the same event, whatever each guide or channel calls it. */
object EventNames {
    private val MARKS = Regex("""\p{Mn}+""")
    private val OTHER = Regex("""[^\p{L}\p{N}]+""")
    private val TIMES = Regex("""\b\d{1,2}[:h.]\d{2}\b""")
    private val NOISE = Regex("""^(?:(?:live|new|en vivo|en direct|canlı)\b\s*[:\-|]?\s*)+|\((?:live|new|hd)\)""", RegexOption.IGNORE_CASE)
    private val VERSUS = Regex("""\s+(?:vs\.?|v\.?|×)\s+""", RegexOption.IGNORE_CASE)
    /** Short names guides use for the same club. */
    private val ALIASES = mapOf("man utd" to "manchester united", "man united" to "manchester united", "man city" to "manchester city", "spurs" to "tottenham")
    private val CLUB = setOf("fc", "afc", "cf", "sc", "ac", "live", "hd", "fhd", "4k")

    /** Lower case, no accents, single spaces. */
    fun plain(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKD).replace(MARKS, "")
        .lowercase(Locale.ROOT).replace(OTHER, " ").trim()

    /** Whole words only, so "Inter" is not found inside "International". */
    fun has(text: String, phrase: String) = phrase.isNotEmpty() && " $text ".contains(" $phrase ")

    /** The two sides of "A vs B", without a competition in front or details after. */
    fun teams(title: String): Pair<String, String>? {
        val parts = title.replace(TIMES, " ").trim().replace(NOISE, "").split(VERSUS)
        if (parts.size != 2) return null
        fun side(text: String) = plain(text).split(' ').filter { it !in CLUB }.joinToString(" ").let { ALIASES[it] ?: it }
        val home = side(parts[0].split(':', '|').last().substringAfterLast(" - "))
        val away = side(parts[1].split(':', '|', '(', '[', ',').first().substringBefore(" - "))
        return if (home.length < 3 || away.length < 3) null else home to away
    }

    /** Equal for two titles that name the same event. */
    fun key(title: String): String = teams(title)?.toList()?.sorted()?.joinToString(" v ")
        ?: plain(title.trim().replace(NOISE, ""))
}

/** The user's live channels, indexed to find every one of them that carries an event. Names are never changed. */
class Lineup(channels: List<Item>) {
    private val keys = channels.associate { it.id to Matcher.key(it.name) }
    private val countries = channels.associate { it.id to Matcher.country(it) }
    private val brands = channels.groupBy { keys.getValue(it.id) }
    private val names = channels.map { it to EventNames.plain(it.name) }

    /** Channels whose own name is an "A vs B" event, as providers name pay-per-view channels on the day. */
    val named: List<Item> by lazy { channels.filter { EventNames.teams(it.name) != null } }

    /** The same channel under other prefix, quality or group tags, never one from another country. */
    fun variants(c: Item): List<Item> {
        val key = keys[c.id] ?: return emptyList()
        if (key.length < 3) return emptyList()
        val brand = brands[key].orEmpty()
        // A name without a country joins a country's feeds only when the brand is known from that one country.
        val only = brand.mapNotNull { countries[it.id] }.distinct().singleOrNull()
        val country = countries[c.id] ?: only
        return brand.filter { it.id != c.id && (countries[it.id] ?: only) == country }
    }

    /** Channels that say the event in their own name. */
    fun naming(title: String): List<Item> {
        val teams = EventNames.teams(title)
        if (teams != null) return names.filter { EventNames.has(it.second, teams.first) && EventNames.has(it.second, teams.second) }.map { it.first }
        val phrase = EventNames.key(title)
        if (phrase.length < 12 || ' ' !in phrase) return emptyList()
        return names.filter { EventNames.has(it.second, phrase) }.map { it.first }
    }
}

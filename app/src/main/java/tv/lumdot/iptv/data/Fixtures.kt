package tv.lumdot.iptv.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** One match or race session. [home] and [away] are null when it isn't a meeting of two sides. */
data class Fixture(
    val competition: String, val title: String, val start: Long,
    val home: String? = null, val away: String? = null, val homeShort: String = "", val awayShort: String = "",
    val session: String = "",
)

/**
 * Optional match lists from two free services: football-data.org with the user's own key, and the Jolpica
 * Formula 1 calendar. Answers are kept on disk; a failed call leaves the last good one.
 */
class Fixtures(private val folder: File, private val fetch: (String, Map<String, String>) -> String = { url, headers -> Http.text(url, headers) }) {
    /** What is already held; never touches the network. */
    fun held(footballKey: String, formula1: Boolean): List<Fixture> =
        (if (footballKey.isNotEmpty()) read(FOOTBALL, ::football) else emptyList()) +
            (if (formula1) read(F1, ::formula1) else emptyList())

    /** Asks again where the held copy is old. Returns the error to show for the football key, if it failed. */
    fun refresh(footballKey: String, formula1: Boolean, now: Long): String? {
        var problem: String? = null
        if (footballKey.isNotEmpty()) {
            // The free plan answers at most ten days at a time.
            val url = "https://api.football-data.org/v4/matches?dateFrom=${day(now)}&dateTo=${day(now + 9 * DAY)}"
            keep(FOOTBALL, now, FOOTBALL_AGE, "matches") { fetch(url, mapOf("X-Auth-Token" to footballKey)) }?.let {
                problem = if (it is Http.StatusException && (it.code == 400 || it.code == 401 || it.code == 403)) "football-data.org did not accept this key"
                else "football-data.org didn't answer. Showing what was saved."
            }
        }
        if (formula1) keep(F1, now, F1_AGE, "MRData") { fetch("https://api.jolpi.ca/ergast/f1/current.json", emptyMap()) }
        return problem
    }

    /** Changes whenever a held answer does. */
    fun stamp() = "${File(folder, FOOTBALL).lastModified()}/${File(folder, F1).lastModified()}"

    fun clear() { File(folder, FOOTBALL).delete(); File(folder, F1).delete() }

    private fun read(name: String, parse: (String) -> List<Fixture>) = runCatching { parse(File(folder, name).readText()) }.getOrDefault(emptyList())

    private fun keep(name: String, now: Long, age: Long, marker: String, get: () -> String): Throwable? {
        val file = File(folder, name)
        if (file.isFile && now - file.lastModified() in 0 until age) return null
        return runCatching {
            val body = get()
            // A changed or broken answer must not replace a good one.
            check(JSONObject(body).has(marker))
            folder.mkdirs()
            file.writeText(body)
            file.setLastModified(now)
        }.exceptionOrNull()
    }

    companion object {
        private const val FOOTBALL = "football.json"
        private const val F1 = "f1.json"
        private const val DAY = 86_400_000L
        private const val FOOTBALL_AGE = 3 * 3_600_000L
        private const val F1_AGE = DAY

        /** football-data.org's competition codes, as the follow list names them. */
        private val CODES = mapOf("PL" to "Premier League", "ELC" to "Championship", "CL" to "Champions League", "PD" to "La Liga",
            "SA" to "Serie A", "BL1" to "Bundesliga", "FL1" to "Ligue 1", "DED" to "Eredivisie", "PPL" to "Primeira Liga",
            "WC" to "World Cup", "EC" to "European Championship")

        private fun day(time: Long) = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(time))

        private fun time(text: String): Long? {
            val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            return runCatching { format.parse(text)?.time }.getOrNull()
        }

        private fun JSONArray?.objects(): List<JSONObject> =
            if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

        private fun JSONObject?.word(key: String): String = if (this == null || isNull(key)) "" else optString(key)

        fun football(json: String): List<Fixture> = JSONObject(json).optJSONArray("matches").objects().mapNotNull { m ->
            // A date without a kickoff time yet, or a match that is off, can't be matched to a channel.
            if (m.optString("status") !in setOf("TIMED", "IN_PLAY", "PAUSED")) return@mapNotNull null
            val start = time(m.optString("utcDate")) ?: return@mapNotNull null
            val home = m.optJSONObject("homeTeam")
            val away = m.optJSONObject("awayTeam")
            val homeName = home.word("name").ifEmpty { return@mapNotNull null }
            val awayName = away.word("name").ifEmpty { return@mapNotNull null }
            val competition = m.optJSONObject("competition")
            val homeShort = home.word("shortName")
            val awayShort = away.word("shortName")
            Fixture(CODES[competition.word("code")] ?: competition.word("name"), "${homeShort.ifEmpty { homeName }} vs ${awayShort.ifEmpty { awayName }}",
                start, homeName, awayName, homeShort, awayShort)
        }

        fun formula1(json: String): List<Fixture> =
            JSONObject(json).optJSONObject("MRData")?.optJSONObject("RaceTable")?.optJSONArray("Races").objects().flatMap { race ->
                val name = race.word("raceName")
                fun at(o: JSONObject?) = o?.let { time("${it.word("date")}T${it.word("time")}") }
                listOf("Race" to race, "Qualifying" to race.optJSONObject("Qualifying"), "Sprint" to race.optJSONObject("Sprint"),
                    "Sprint Qualifying" to race.optJSONObject("SprintQualifying")).mapNotNull { (session, o) ->
                    at(o)?.let { Fixture("Formula 1", name, it, session = session) }
                }
            }
    }
}

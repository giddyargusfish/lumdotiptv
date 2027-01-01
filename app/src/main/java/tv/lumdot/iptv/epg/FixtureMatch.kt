package tv.lumdot.iptv.epg

import tv.lumdot.iptv.data.Fixture
import java.text.Normalizer

/** Decides whether a programme title, or a channel named after an event, is showing a given match or race. */
object FixtureMatch {
    private val marks = Regex("\\p{Mn}+")
    private val splitters = Regex("[^\\p{L}\\p{N}]+")
    /** "Nott'm Forest" is one word, as the alias writes it. */
    private val shortened = Regex("(?<=\\p{L})['’](?=m\\b)")

    /** Club-form words that listings add or drop freely. */
    private val filler = setOf("fc", "cf", "afc", "sc", "ac", "as", "cd", "ud", "club", "de", "the", "ssc", "vfl", "vfb", "tsg", "rc")
    /** Words too common to stand for a team on their own. */
    private val weak = setOf("united", "city", "town", "real", "sporting", "athletic", "atletico", "inter", "rovers", "county", "state", "new", "saint", "st", "rangers", "wanderers", "wednesday",
        "madrid", "milan", "milano", "munich", "munchen", "albion", "hove", "germain", "women", "womens", "ladies", "men", "reserves", "youth")

    private val aliases = mapOf(
        "manchester united" to listOf("man utd", "man united", "manchester utd"), "manchester city" to listOf("man city"),
        "tottenham hotspur" to listOf("tottenham", "spurs"), "wolverhampton wanderers" to listOf("wolves"),
        "paris saint germain" to listOf("psg", "paris sg"), "bayern munich" to listOf("bayern", "bayern munchen"),
        "bayern munchen" to listOf("bayern", "bayern munich"), "internazionale milano" to listOf("inter milan", "inter"),
        "internazionale" to listOf("inter milan", "inter"), "inter milan" to listOf("inter", "internazionale"), "atletico madrid" to listOf("atletico", "atl madrid"),
        "newcastle united" to listOf("newcastle", "newcastle utd"), "nottingham forest" to listOf("nottm forest"),
        "sheffield united" to listOf("sheffield utd", "sheff utd"), "sheffield wednesday" to listOf("sheffield wed", "sheff wed"),
    )

    /** Lower case, no accents, single spaces, padded so a phrase can be looked up whole. */
    fun plain(text: String): String = " " + Normalizer.normalize(text, Normalizer.Form.NFD).replace(marks, "").replace(shortened, "")
        .lowercase().split(splitters).filter { it.isNotEmpty() }.joinToString(" ") + " "

    /** The ways a listing may write this team: full name, without club words, aliases, a distinctive last word. */
    fun names(team: String): Set<String> {
        val words = plain(team).trim().split(' ')
        val core = words.filterNot { it in filler }.ifEmpty { words }
        val full = core.joinToString(" ")
        val out = linkedSetOf(words.joinToString(" "), full)
        aliases[full]?.let(out::addAll)
        if (core.size > 1) core.last().takeIf { it.length > 3 && it !in weak }?.let(out::add)
        return out
    }

    private val notLive = Regex(" (highlights?|replay|rerun|preview|build up|review|classics?|magazine|best of|story|pre match|post match) ")
    /** A women's, youth or reserve side is a different match from the senior men's one. */
    private val grades = listOf(Regex(" (women|womens|ladies|femenino|feminine|wsl|w) "), Regex(" u ?(1[5-9]|2[0-3]) "), Regex(" (reserves|youth) "))

    private fun sameGrade(fixture: Fixture, said: String) =
        sameGrade(plain("${fixture.competition} ${fixture.home.orEmpty()} ${fixture.away.orEmpty()}"), said)

    /** Both in [plain] form. */
    fun sameGrade(of: String, said: String): Boolean = grades.all { it.containsMatchIn(of) == it.containsMatchIn(said) }

    /** Whether [said] names a team by one of [names]. "Inter Milan" is not AC Milan. */
    fun says(said: String, names: Collection<String>): Boolean = names.any {
        val heard = if (it == "milan") said.replace(" inter milan ", " ") else said
        " $it " in heard
    }

    /**
     * [title] is a programme title, on air from [start] to [stop]. Both sides must be named and the match
     * must begin inside the programme (listings often open a little early or late).
     */
    fun programme(fixture: Fixture, title: String, start: Long, stop: Long): Boolean =
        fixture.start >= start - SLACK && fixture.start < stop && named(fixture, title)

    /** A channel set up for one match carries both sides in its name, with no guide needed. */
    fun channel(fixture: Fixture, name: String): Boolean = fixture.home != null && named(fixture, name)

    /** A channel given over to the whole competition ("Sky Sport F1"). It may or may not have this match. */
    fun carries(fixture: Fixture, channelName: String): Boolean {
        val said = plain(channelName)
        return Sports.league(fixture.competition)?.words.orEmpty().any { " ${plain(it).trim()} " in said }
    }

    private fun named(fixture: Fixture, text: String): Boolean {
        val said = plain(text)
        if (notLive.containsMatchIn(said) || !sameGrade(fixture, said)) return false
        val home = fixture.home
        val away = fixture.away
        if (home != null && away != null) {
            fun says(team: String, short: String) = says(said, names(team) + names(short.ifEmpty { team }))
            return says(home, fixture.homeShort) && says(away, fixture.awayShort)
        }
        // A race weekend: the Grand Prix by name, and the same session of it.
        val event = plain(fixture.title).trim()
        if (event.isEmpty()) return false
        val short = event.replace("grand prix", "gp")
        if (" $event " !in said && " $short " !in said) return false
        return session(said) == session(plain(fixture.session))
    }

    private fun session(said: String): String = when {
        " sprint " in said && (" qualifying " in said || " shootout " in said) -> "sprint qualifying"
        " sprint " in said -> "sprint"
        " qualifying " in said -> "qualifying"
        " practice " in said || " fp1 " in said || " fp2 " in said || " fp3 " in said -> "practice"
        else -> "race"
    }

    private const val SLACK = 30 * 60_000L
}

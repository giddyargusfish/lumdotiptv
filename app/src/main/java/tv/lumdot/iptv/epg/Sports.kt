package tv.lumdot.iptv.epg

/** A competition that can be followed. [words] are the ways a listing writes it. */
class League(val name: String, val words: List<String>)

class Sport(val name: String, val words: List<String>, val leagues: List<League>)

/** What the user follows: a whole sport, one competition, a team or a player. */
data class Follow(val kind: Kind, val name: String) {
    enum class Kind(val label: String) { SPORT("Sport"), LEAGUE("League"), TEAM("Team"), PLAYER("Player") }

    fun save() = "${kind.name}|$name"

    /** Whether a programme or channel title names what is followed. */
    fun names(title: String): Boolean {
        val said = FixtureMatch.plain(title)
        // Following a side is not following its women's or youth team.
        if (kind == Kind.TEAM && !FixtureMatch.sameGrade(FixtureMatch.plain(name), said)) return false
        return FixtureMatch.says(said, ways())
    }

    private fun ways(): Collection<String> = when (kind) {
        Kind.SPORT -> Sports.ALL.firstOrNull { it.name == name }?.let { s -> (s.words + s.leagues.flatMap { it.words }).map(::bare)
            // Darts, snooker and athletics have championships too.
            .filterNot { it == "championship" } }.orEmpty()
        Kind.LEAGUE -> Sports.league(name)?.words?.map(::bare).orEmpty()
        Kind.TEAM -> FixtureMatch.names(name)
        Kind.PLAYER -> {
            val full = bare(name)
            // A surname alone is how listings write most players.
            listOfNotNull(full, full.substringAfterLast(' ').takeIf { it != full && it.length > 3 })
        }
    }.filter { it.isNotEmpty() }

    private fun bare(text: String) = FixtureMatch.plain(text).trim()

    companion object {
        fun load(saved: String): Follow? {
            val kind = Kind.values().firstOrNull { it.name == saved.substringBefore('|') } ?: return null
            return Follow(kind, saved.substringAfter('|', "").ifBlank { return null })
        }
    }
}

object Sports {
    private fun of(name: String, vararg also: String) = League(name, listOf(name) + also)

    val ALL: List<Sport> = listOf(
        Sport("Football", listOf("football", "soccer", "futbol", "fútbol", "calcio"), listOf(
            of("Premier League", "EPL"), of("Champions League", "UCL"), of("Europa League"), of("Championship", "EFL Championship"),
            of("La Liga", "LaLiga"), of("Serie A"), of("Bundesliga"), of("Ligue 1"), of("Eredivisie"),
            of("Primeira Liga", "Liga Portugal"), of("FA Cup"), of("World Cup"), of("European Championship", "UEFA Euro"), of("MLS"))),
        Sport("Basketball", listOf("basketball"), listOf(of("NBA"), of("WNBA"), of("EuroLeague"))),
        Sport("American football", listOf("american football"), listOf(of("NFL", "Super Bowl"), of("College football", "College Gameday"))),
        Sport("Baseball", listOf("baseball"), listOf(of("MLB", "World Series"))),
        Sport("Ice hockey", listOf("hockey"), listOf(of("NHL"))),
        Sport("Motorsport", listOf("motorsport", "grand prix"), listOf(
            of("Formula 1", "F1", "Formula One"), of("MotoGP", "Moto GP"), of("NASCAR"), of("IndyCar", "Indy 500"))),
        Sport("Tennis", listOf("tennis"), listOf(of("Wimbledon"), of("Roland Garros", "French Open"), of("US Open"), of("Australian Open"), of("ATP"), of("WTA"))),
        Sport("Golf", listOf("golf"), listOf(of("PGA Tour", "PGA"), of("The Masters", "Masters Tournament"), of("Ryder Cup"))),
        Sport("Combat sports", listOf("boxing", "wrestling", "mma"), listOf(of("UFC"), of("WWE"))),
        Sport("Cricket", listOf("cricket"), listOf(of("Indian Premier League", "IPL"), of("Cricket World Cup", "T20 World Cup"), of("The Ashes"))),
        Sport("Rugby", listOf("rugby"), listOf(of("Six Nations"), of("Top 14"), of("Super League"))),
        Sport("Cycling", listOf("cycling"), listOf(of("Tour de France"), of("Giro d'Italia"), of("Vuelta a España", "La Vuelta"))),
    )

    fun league(name: String): League? = ALL.asSequence().flatMap { it.leagues.asSequence() }.firstOrNull { it.name == name }
}

package tv.lumdot.iptv.epg

/** The kinds of special event the "where to watch" screen lists, read from what the guide calls a programme. */
enum class EventKind(val label: String) {
    SPORTS("Sports"), AWARDS("Awards"), HOLIDAY("Holiday specials"), FASHION("Fashion shows"), GALA("Concerts & galas")
}

object Events {
    /** A whole word or phrase: not inside a longer word, in any alphabet. */
    private fun words(vararg parts: String) = Regex("(?<![\\p{L}\\p{N}])(?:${parts.joinToString("|")})(?![\\p{L}\\p{N}])")

    private val competitions = words(
        "grand prix", "formula ?[1e]", "f1", "moto ?gp", "champions league", "europa league", "conference league", "premier league",
        "la ?liga", "serie a", "bundesliga", "ligue 1", "s[uü]per lig", "nba", "nfl", "nhl", "mlb", "ufc", "wwe", "world cup", "copa am[eé]rica",
        "copa del rey", "libertadores", "olympics", "olympic games", "wimbledon", "roland garros", "australian open", "us open",
        "french open", "super bowl", "tour de france", "six nations", "cup final", "grand slam",
        "(?:rose|cotton|peach|orange|sugar|fiesta|citrus|gator|alamo|sun|las vegas|holiday) bowl", "fa cup", "efl cup", "carabao cup", "coppa italia", "dfb[- ]pokal", "coupe de france", "world championships?", "national championship", "(?:afc|nfc) championship", "cfp",
        "winter classic", "daytona 500", "indy(?:anapolis)? 500", "x games", "four hills", "vierschanzentournee", "all-star game",
    )
    /** Words that only mean a live event when the channel itself is a sports channel. */
    private val onSportsChannel = words("vs?\\.?", "live", "en vivo", "en direct", "canlı", "final", "semi-?finals?", "cup", "league", "liga", "derby", "مباشر")
    /** Programmes about a competition rather than an event in it. */
    private val aboutSport = words("highlights", "bloopers", "best of", "official films?", "magazine", "trivia", "review", "preview", "classics", "filler", "top \\d+", "grandes jogos", "road to", "replay", "rerun", "match of the day", "(?:nfl|nba|nhl|mlb) classic", "college gameday", "live gameday", "in[- ]game", "pre-?game", "post-?game")
    /** A film channel's "Christmas" or "Halloween" titles are films, not specials. */
    private val movieChannel = Regex("movie|cinema|cinéma|sinema|film|kino|cine ")
    private val sportsChannel = Regex("sport|spor(?![\\p{L}])|bein|espn|dazn|setanta|arena sport|supersport|спорт|رياض")

    private val awards = words(
        "golden globes?", "grammys?", "grammy awards?", "academy awards?", "the oscars", "oscars? (?:ceremony|night|red carpet|\\d{4})", "\\d{1,3}(?:st|nd|rd|th) (?:annual )?oscars",
        "emmys", "emmy awards?", "bafta", "baftas", "tony awards?", "brit awards?", "billboard music awards?", "ballon d.or",
        "awards", "award (?:show|ceremony|night)", "red carpet", "premios", "globos de oro", "globes d.or", "جوائز",
    )
    private val holiday = words(
        "christmas(?! island)", "xmas", "new year'?s? (?:eve|day|concert|gala|countdown|special|party|celebration|show|live)", "rockin' eve", "rose parade", "thanksgiving", "halloween", "easter(?! island)", "hanukkah",
        "eid", "valentine'?s", "no[eë]l(?! (?:gallagher|edmonds|fielding))", "r[eé]veillon", "weihnacht\\p{L}*", "heiligabend", "silvester\\p{L}*",
        "navidad", "nochebuena", "nochevieja", "a[nñ]o nuevo", "natale", "capodanno", "ano novo", "kerst\\p{L}*", "yılbaşı",
        "عيد الميلاد", "رأس السنة", "الكريسماس", "عيد الفطر", "عيد الأضحى",
    )
    private val fashion = words("fashion show", "fashion week", "victoria.?s secret", "met gala", "haute couture", "runway show", "d[eé]fil[eé] de mode")
    private val gala = words(
        "in concert", "concert", "concierto", "konzert", "konser", "gala", "music festival", "eurovision", "coachella", "glastonbury",
        "tomorrowland", "حفل",
    )

    /** Every kind a programme title belongs to; [channel] is the channel's name and category. */
    fun kinds(title: String, channel: String = ""): Set<EventKind> {
        val t = title.lowercase().replace('’', '\'')
        val out = HashSet<EventKind>()
        val sport = competitions.containsMatchIn(t) || (onSportsChannel.containsMatchIn(t) && sportsChannel.containsMatchIn(channel.lowercase()))
        if (sport && !aboutSport.containsMatchIn(t)) out.add(EventKind.SPORTS)
        if (awards.containsMatchIn(t)) out.add(EventKind.AWARDS)
        if (holiday.containsMatchIn(t) && !movieChannel.containsMatchIn(channel.lowercase())) out.add(EventKind.HOLIDAY)
        if (fashion.containsMatchIn(t)) out.add(EventKind.FASHION)
        if (gala.containsMatchIn(t)) out.add(EventKind.GALA)
        return out
    }
}

package tv.lumdot.iptv.epg

/** The kinds of special event the "where to watch" screen lists, read from what the guide calls a programme. */
enum class EventKind(val label: String) {
    SPORTS("Sports"), AWARDS("Awards"), HOLIDAY("Holiday specials"), FASHION("Fashion shows"), GALA("Concerts & galas"), MOVIES("New movies")
}

object Events {
    /** Added to a listing's tags by the guide reader when the guide marks it new or dates it this year or last. */
    const val NEW_TAG = "lumdot:new"

    /** A whole word or phrase: not inside a longer word, in any alphabet. */
    private fun words(vararg parts: String) = Regex("(?<![\\p{L}\\p{N}])(?:${parts.joinToString("|")})(?![\\p{L}\\p{N}])")

    private val competitions = words(
        "grand prix", "formula ?[1e]", "f1", "moto ?gp", "champions league", "europa league", "conference league", "premier league",
        "la ?liga", "serie a", "bundesliga", "ligue 1", "s[uü]per lig", "nba", "nfl", "nhl", "mlb", "ufc", "wwe", "world cup", "copa am[eé]rica",
        "copa del rey", "libertadores", "olympics", "olympic games", "wimbledon", "roland garros", "australian open", "us open",
        "french open", "super bowl", "tour de france", "six nations", "cup final", "grand slam",
        "(?:rose|cotton|peach|orange|sugar|fiesta|citrus|gator|alamo|sun|las vegas|holiday) bowl", "fa cup", "efl cup", "carabao cup", "coppa italia", "dfb[- ]pokal", "coupe de france", "world championships?", "national championship", "(?:afc|nfc) championship", "cfp",
        "winter classic", "(?:world|european|asian|african|pan[- ]american|national|efl|sec|acc|big ten|big 12)(?: [\\p{L}-]+){0,3} championships?",
        "(?:uefa )?euro(?: 20\\d\\d)?:? (?:semi-?)?final", "uefa euro", "africa cup of nations", "afcon", "daytona 500", "indy(?:anapolis)? 500", "x games", "four hills", "vierschanzentournee", "all-star game",
    )
    /** Words that only mean a live event when the channel itself is a sports channel. */
    private val onSportsChannel = words("vs?\\.?", "live", "en vivo", "en direct", "canlı", "final", "semi-?finals?", "cup", "league", "liga", "derby", "مباشر")
    /** Programmes about a competition rather than an event in it. */
    private val aboutSport = words("highlights", "bloopers", "best of", "official films?", "magazine", "trivia", "review", "preview", "classics", "filler", "top \\d+", "grandes jogos", "road to", "replay", "rerun", "match of the day", "(?:nfl|nba|nhl|mlb) classic", "college gameday", "live gameday", "in[- ]game", "pre-?game", "post-?game", "greatest", "story", "dog show")
    /** A film channel's "Christmas" or "Halloween" titles are films, not specials. */
    private val movieChannel = Regex("movie|cinema|cinéma|sinema|film|kino|cine ")
    private val sportsChannel = Regex("sport|spor(?![\\p{L}])|bein|espn|dazn|setanta|arena sport|supersport|спорт|رياض")

    private val awards = words(
        "golden globes?", "grammys?", "grammy awards?", "academy awards?", "the oscars", "oscars? (?:ceremony|night|red carpet|\\d{4})", "\\d{1,3}(?:st|nd|rd|th) (?:annual )?oscars?",
        "emmys", "emmy awards?", "bafta", "baftas", "tony awards?", "brit awards?", "billboard music awards?", "ballon d.or",
        "awards", "award (?:show|ceremony|night)", "red carpet", "premios", "globos de oro", "globes d.or", "جوائز",
    )
    private val holiday = words(
        "christmas(?! island)", "xmas", "carols (?:from|at|by)", "new year'?s? (?:eve|day|concert|gala|countdown|special|party|celebration|show|live|bash)", "rockin' eve", "rose parade", "thanksgiving", "halloween", "easter(?! island)", "hanukkah",
        "eid", "valentine'?s", "no[eë]l(?! (?:gallagher|edmonds|fielding))", "r[eé]veillon", "weihnacht\\p{L}*", "heiligabend", "silvester\\p{L}*",
        "navidad", "nochebuena", "nochevieja", "a[nñ]o nuevo", "natale", "capodanno", "ano novo", "kerst\\p{L}*", "yılbaşı",
        "عيد الميلاد", "رأس السنة", "الكريسماس", "عيد الفطر", "عيد الأضحى",
    )
    /** Holiday words that film titles use too, and the words that show a long programme is still an occasion. */
    private val filmWords = words("christmas", "xmas", "halloween", "easter", "no[eë]l", "navidad", "natale", "kerst", "weihnachten")
    private val occasion = Regex("(?<![\\p{L}])(?:special|live|concerto?|concierto|carols|service|mass|message|parade|market|eve|day|lights|gala|countdown|show|celebration|party|spectacular|especial|spécial|speciale)(?![\\p{L}])|konzert")
    /** A programme this long on a general channel, named like a film, is taken to be one. */
    private const val FILM_MINUTES = 70

    private val filmTags = words("movies?", "films?", "filmes?", "spielfilm", "feature film", "cine", "película", "sinema", "фильм")
    private val sportTags = words("sports?", "desportos?", "futebol", "спорт", "deportes?", "football", "soccer")
    private val foodTags = words("food", "cook\\p{L}*", "cocina", "cuisine", "culin\\p{L}*")
    private val storyTags = words("drama", "crime", "mystery", "krimi", "thriller")

    private val fashion = words("fashion show", "fashion week", "victoria.?s secret", "met gala", "haute couture", "runway show", "d[eé]fil[eé] de mode")
    private val gala = words(
        "in concert", "concert", "concierto", "konzert", "konser", "gala", "music festival", "eurovision", "coachella", "glastonbury",
        "tomorrowland", "حفل",
    )

    /** Every kind a programme title belongs to; [channel] is the channel's name and category. */
    /*
     * [category] holds the guide's own tags, "|" between them. It is a strong hint where it says something
     * this knows; an empty or unknown tag leaves the title rules to decide.
     */
    fun kinds(title: String, channel: String = "", minutes: Long = 0, category: String = ""): Set<EventKind> {
        val t = title.lowercase().replace('’', '\'')
        val tags = category.lowercase().split('|').map { it.trim() }.filter { it.isNotEmpty() }
        fun tagged(words: Regex) = tags.any { words.containsMatchIn(it) }
        val filmTag = tagged(filmTags)
        // A "non-event" tag is the guide saying outright that this is talk about sport.
        val nonEvent = tags.any { "non-event" in it }
        val sportTag = tagged(sportTags) && !nonEvent
        val foodTag = tagged(foodTags)
        val out = HashSet<EventKind>()
        val sport = competitions.containsMatchIn(t) || (onSportsChannel.containsMatchIn(t) && (sportTag || sportsChannel.containsMatchIn(channel.lowercase())))
        if (sport && !nonEvent && !filmTag && !aboutSport.containsMatchIn(t) && !movieChannel.containsMatchIn(channel.lowercase())) out.add(EventKind.SPORTS)
        if (awards.containsMatchIn(t)) out.add(EventKind.AWARDS)
        val film = filmTag || minutes >= FILM_MINUTES && !foodTag && filmWords.containsMatchIn(t) && !occasion.containsMatchIn(t)
        if (holiday.containsMatchIn(t) && !film && !movieChannel.containsMatchIn(channel.lowercase())) out.add(EventKind.HOLIDAY)
        if (fashion.containsMatchIn(t)) out.add(EventKind.FASHION)
        if (gala.containsMatchIn(t) && !filmTag && !tagged(storyTags)) out.add(EventKind.GALA)
        val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val isFilm = filmTag || movieChannel.containsMatchIn(channel.lowercase()) && minutes >= FILM_MINUTES
        if (isFilm && (NEW_TAG in tags || "($year)" in t || "(${year - 1})" in t)) out.add(EventKind.MOVIES)
        return out
    }
}

package tv.lumdot.iptv.data

enum class SourceType(val label: String) { XTREAM("Xtream login"), M3U_LINK("M3U link"), M3U_FILE("M3U file"), M3U_TEXT("M3U text"), STALKER("Stalker portal") }

data class Profile(
    val id: String,
    val type: SourceType,
    val name: String,
    /** Server, playlist link, local playlist path or portal address. */
    val url: String,
    val username: String = "",
    val password: String = "",
    val mac: String = "",
    val epgUrl: String = "",
)

enum class Kind { LIVE, MOVIE, SERIES }

/** One channel, movie or series. [name] is always exactly what the source sent. */
data class Item(
    val id: String,
    val kind: Kind,
    val name: String,
    val logo: String = "",
    val group: String = "",
    /** Stream URL, or a Stalker command to be resolved at play time. */
    val url: String = "",
    /** Seconds since the epoch when the provider added it, 0 if unknown. */
    val added: Long = 0,
    val order: Int = 0,
    val number: Int = 0,
    val epgId: String = "",
    val archiveDays: Int = 0,
    val catchupType: String = "",
    val catchupSource: String = "",
    val radio: Boolean = false,
    val rating: String = "",
    val year: String = "",
    val userAgent: String = "",
    val referrer: String = "",
)

data class Episode(
    val id: String,
    val season: Int,
    val number: Int,
    val title: String,
    val url: String,
    val duration: String = "",
    val image: String = "",
)

data class Info(
    val plot: String = "",
    val cast: String = "",
    val genre: String = "",
    val duration: String = "",
    val rating: String = "",
    val year: String = "",
    val poster: String = "",
    val fromTmdb: Boolean = false,
)

data class Catalog(val items: List<Item>, val categories: Map<Kind, List<String>>, val maxConnections: Int = 0, val epgUrls: List<String> = emptyList()) {
    private val byKind by lazy { items.groupBy { it.kind } }
    fun of(kind: Kind): List<Item> = byKind[kind].orEmpty()
    private val byGroup by lazy { items.groupBy { it.kind to it.group } }
    fun group(kind: Kind, group: String) = byGroup[kind to group].orEmpty()
    fun prepareIndexes() { byKind; byGroup }
}

data class Programme(val channel: String, val start: Long, val end: Long, val title: String, val description: String = "", val archived: Boolean = false, val category: String = "")

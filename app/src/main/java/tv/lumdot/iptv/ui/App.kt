package tv.lumdot.iptv.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import tv.lumdot.iptv.data.*
import tv.lumdot.iptv.epg.GuideDb
import tv.lumdot.iptv.epg.GuideSync
import tv.lumdot.iptv.epg.LogoDb
import tv.lumdot.iptv.record.Jobs
import tv.lumdot.iptv.source.Source
import java.util.concurrent.Executors

/** Shared data for the screens: the active profile's catalog, guide and marks. */
class App(context: Context) {
    val context: Context = context.applicationContext
    val store = Store(context)
    val jobs = Jobs(context)
    val players = tv.lumdot.iptv.play.External.Directory(context.applicationContext)
    val guide = GuideDb(context.applicationContext)
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(3)
    private val guidePool = Executors.newSingleThreadExecutor()

    var profile: Profile? = null
        private set
    var source: Source? = null
        private set
    var catalog: Catalog? = null
        private set
    var loading = false
        private set
    var error: String? = null
        private set
    /** Now and next per channel id. */
    var nowNext: Map<String, List<Programme>> = emptyMap()
        private set
    private var logos: Map<String, String> = emptyMap()

    /** True while the PIN has been entered and locked items are on show. */
    var unlocked = false
        private set
    private var lastUsed = 0L
    fun unlock() { unlocked = true; touch() }
    fun lockNow() { unlocked = false }
    fun touch() { lastUsed = android.os.SystemClock.elapsedRealtime() }
    /** Returns true if it just locked again after sitting unused. */
    fun relockIfIdle(): Boolean {
        val minutes = store.lockIdleMinutes
        if (!unlocked || minutes <= 0 || android.os.SystemClock.elapsedRealtime() - lastUsed < minutes * 60_000L) return false
        unlocked = false
        return true
    }

    private val hiding get() = store.hasPin && !unlocked

    /** Set by the screen host to redraw after background work. */
    var onChange: () -> Unit = {}

    fun <T> background(work: () -> T, done: (Result<T>) -> Unit) {
        pool.execute {
            val result = runCatching(work)
            main.post { done(result) }
        }
    }

    fun open(p: Profile?, force: Boolean = false) {
        if (!force && p == profile && (catalog != null || loading)) return
        profile = p
        catalog = null
        error = null
        nowNext = emptyMap()
        logos = emptyMap()
        source = p?.let { Source.of(it) }
        loading = p != null
        onChange()
        val s = source ?: return
        background({ s.load().also { it.prepareIndexes() } }) { result ->
            if (s !== source) return@background
            loading = false
            result.onSuccess { catalog = it; afterLoad(s, it) }
                .onFailure { error = it.message ?: "The source didn't answer" }
            onChange()
        }
    }

    private fun afterLoad(s: Source, c: Catalog) {
        val p = profile ?: return
        background({ LogoDb(context).lookup(c.of(Kind.LIVE)) }) { r ->
            if (s === source) r.onSuccess { logos = it; if (it.isNotEmpty()) onChange() }
        }
        refreshNowNext()
        refreshGuide(force = false)
    }

    fun refreshGuide(force: Boolean, reread: Boolean = false, done: () -> Unit = {}) {
        val p = profile
        val s = source
        val c = catalog
        if (p == null || s == null || c == null) return
        guidePool.execute {
            runCatching { GuideSync(context, guide, store).sync(p, s, c, force, reread) }
            main.post { if (s === source) { refreshNowNext(); done() } }
        }
    }

    /** After an import, replace or remove: forget the old file's listings and read the guide again. */
    fun importedGuideChanged() {
        guidePool.execute { runCatching { guide.removeImported() } }
        store.profiles().forEach { store.setGuideSynced(it.id, 0) }
        refreshNowNext()
        refreshGuide(force = false, reread = true)
    }

    private var nowNextRequest = 0L

    fun refreshNowNext() {
        val p = profile ?: return
        val c = catalog ?: return
        val request = ++nowNextRequest
        val ids = c.of(Kind.LIVE).map { it.id }
        val now = System.currentTimeMillis()
        val overrides = overrides(ids)
        background({ guide.between(p.id, ids, now, now + 12 * 3_600_000, overrides) }) { r ->
            if (c === catalog && request == nowNextRequest) r.onSuccess { nowNext = it; onChange() }
        }
    }

    fun overrides(ids: List<String>): Map<String, String> {
        val p = profile ?: return emptyMap()
        return ids.mapNotNull { id -> store.guideOverride(p.id, id)?.let { id to it } }.toMap()
    }

    fun logo(item: Item) = item.logo.ifEmpty { logos[item.id].orEmpty() }

    /** Locked items and locked or hidden categories stay out of sight. */
    fun visible(kind: Kind, group: String? = null): List<Item> {
        val p = profile ?: return emptyList()
        val c = catalog ?: return emptyList()
        val all = if (group == null) c.of(kind) else c.group(kind, group)
        val hidden = store.hiddenCategories(p.id, kind)
        val locked = if (hiding) store.locked(p.id, kind) else emptySet()
        val lockedCats = if (hiding) store.lockedCategories(p.id, kind) else emptySet()
        if (hidden.isEmpty() && locked.isEmpty() && lockedCats.isEmpty()) return all
        return all.filter { it.group !in hidden && it.group !in lockedCats && it.id !in locked }
    }

    /** Locked itself, or part of a locked category. */
    fun isLocked(item: Item): Boolean {
        val p = profile ?: return false
        return item.id in store.locked(p.id, item.kind) || item.group in store.lockedCategories(p.id, item.kind)
    }

    /** The Hidden category exists only after the PIN, while there is something in it. */
    fun hasHidden(kind: Kind): Boolean {
        val p = profile ?: return false
        if (!store.hasPin || !unlocked) return false
        val locked = store.locked(p.id, kind)
        val groups = store.lockedCategories(p.id, kind)
        return (locked.isNotEmpty() || groups.isNotEmpty()) && visible(kind).any { it.id in locked || it.group in groups }
    }

    fun categories(kind: Kind): List<String> {
        val p = profile ?: return emptyList()
        val hidden = store.hiddenCategories(p.id, kind) + if (hiding) store.lockedCategories(p.id, kind) else emptySet()
        return catalog?.categories?.get(kind).orEmpty().filter { it !in hidden }
    }

    fun filtered(kind: Kind, filter: String): List<Item> {
        val p = profile ?: return emptyList()
        if (filter !in Filters.system) return visible(kind, filter)
        val items = visible(kind)
        return when (filter) {
            Filters.ALL -> items
            Filters.FAVORITES -> store.favorites(p.id, kind).let { f -> items.filter { it.id in f } }
            Filters.WATCHED -> {
                val byId = items.associateBy { it.id }
                store.recents(p.id, kind).mapNotNull { byId[it.first] }
            }
            Filters.ADDED -> Lists.recentlyAdded(items)
            Filters.RADIO -> items.filter { it.radio }
            Filters.HIDDEN -> {
                val locked = store.locked(p.id, kind)
                val groups = store.lockedCategories(p.id, kind)
                items.filter { it.id in locked || it.group in groups }
            }
            else -> emptyList()
        }
    }
}

object Filters {
    val system get() = systemFilters
    const val ALL = "All"
    const val HIDDEN = "Hidden"
    const val FAVORITES = "Favorites"
    const val WATCHED = "Recently Watched"
    const val ADDED = "Recently Added"
    const val RADIO = "Radio"
    private val systemFilters = setOf(ALL, FAVORITES, WATCHED, ADDED, RADIO, HIDDEN)

}

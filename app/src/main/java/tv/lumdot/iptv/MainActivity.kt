package tv.lumdot.iptv

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.FrameLayout
import android.view.ViewGroup
import android.widget.ScrollView
import androidx.recyclerview.widget.RecyclerView
import android.view.View
import android.widget.Toast
import tv.lumdot.iptv.data.*
import tv.lumdot.iptv.ui.*

enum class Tab(val label: String, val icon: Icon) {
    LIVE("Live TV", Icon.TV), MOVIES("Movies", Icon.MOVIE), SERIES("Series", Icon.SERIES), EVENTS("Events", Icon.STAR),
    DOWNLOADS("Downloads", Icon.DOWNLOAD), SETTINGS("Settings", Icon.SETTINGS);
    val kind get() = when (this) { MOVIES -> Kind.MOVIE; SERIES -> Kind.SERIES; else -> Kind.LIVE }
}

/** What the content area shows on top of the current tab. */
sealed class Page {
    object Home : Page()
    object Guide : Page()
    object Profiles : Page()
    object ProfileForm : Page()
    object GuideSearch : Page()
    object HiddenCategories : Page()
    data class Detail(val item: Item) : Page()
}

enum class EventsView { LIST, CALENDAR, FOLLOW }

class MainActivity : Activity() {
    lateinit var app: App
    lateinit var ui: Ui

    var tab = Tab.LIVE
    var page: Page = Page.Home
    val filters = HashMap<Tab, String>()
    val sorts = HashMap<Tab, Sort>()
    /** Null when the search box is closed. */
    var playerRequest = 0L
    var query: String? = null
    /** Channel whose panel is open. */
    var panel: Item? = null
    var settingsSection = 0
    var draft: Draft? = null
    var guideQuery = ""
    /** The search box on Events is open. */
    var eventsSearch = false
    /** Set while the guide was opened from an event, so Back returns there. */
    var fromEvents = false
    private var eventsBack: Page = Page.Guide
    /** The event whose channels are showing, and the list row to return to. */
    var eventOpen: tv.lumdot.iptv.ui.EventFound? = null
    var eventRow = ""
    /** The Events page's view: list, calendar or the follow page. */
    var eventsView = EventsView.LIST
    /** Months from this one, and the day picked in the calendar (0 is today). */
    var eventsMonth = 0
    var eventsDay = 0L

    /** Searches events from the guide; Back returns to where it was opened from. */
    fun openEvents() {
        eventsBack = page
        guideQuery = ""
        eventOpen = null
        eventRow = ""
        show(Page.GuideSearch)
    }
    var hiddenKind = Kind.LIVE

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val idleCheck = object : Runnable {
        override fun run() {
            if (app.relockIfIdle()) { closeRelockedContent(); render() }
            handler.postDelayed(this, 30_000)
        }
    }

    /** Red dot in the top corner of every screen while a recording is running. */
    private var recordDot: View? = null
    private var recordDotLit = true
    private val recordCheck = object : Runnable {
        override fun run() {
            updateRecordDot()
            // Blink: bright and nearly off, about once a second.
            recordDotLit = !recordDotLit
            recordDot?.alpha = if (recordDotLit) 1f else 0.15f
            handler.postDelayed(this, 600)
        }
    }

    private fun updateRecordDot() {
        val on = app.jobs.all().any { it.type == tv.lumdot.iptv.record.JobType.RECORDING && it.state == tv.lumdot.iptv.record.JobState.RUNNING }
        recordDot?.visibility = if (on) View.VISIBLE else View.GONE
    }

    private fun addRecordDot() {
        val dot = View(this)
        dot.tag = "record-dot"
        dot.contentDescription = "Recording"
        dot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFFF3B3B.toInt()) }
        val size = ui.px(24, 12)
        val margin = ui.px(18, 8)
        addContentView(dot, FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.END).apply { topMargin = margin; marginEnd = margin })
        dot.alpha = if (recordDotLit) 1f else 0.15f
        recordDot = dot
        updateRecordDot()
    }

    override fun onUserInteraction() {
        if (app.relockIfIdle()) { closeRelockedContent(); render() }; app.touch()
    }

    override fun onPause() {
        if (shown === this) shown = null
        handler.removeCallbacks(idleCheck)
        handler.removeCallbacks(recordCheck)
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        app = App(this)
        takeReminder(intent)
        app.onChange = {
            openReminded()
            val typing = page is Page.ProfileForm || page is Page.GuideSearch || (page is Page.Home && (tab == Tab.SETTINGS || tab == Tab.EVENTS && (eventsSearch || guideQuery.isNotEmpty())))
            if (!typing) render()
        }
        val p = app.store.active()
        if (p == null) page = Page.Profiles
        app.open(p)
        render()
    }

    override fun onResume() {
        super.onResume()
        if (::app.isInitialized) app.players.invalidate()
        if (app.relockIfIdle()) closeRelockedContent()
        handler.postDelayed(idleCheck, 30_000)
        tv.lumdot.iptv.record.Scheduler.restore(this)
        // Some devices drop alarms when the app is force-stopped.
        tv.lumdot.iptv.record.Reminders.restore(this)
        app.refreshNowNext()
        render()
        resumeUpdate()
        handler.post(recordCheck)
        shown = this
        openReminded()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeReminder(intent)
        openReminded()
    }

    /** The channel a tapped reminder asked for, kept until its list has loaded. */
    private var reminded: Pair<String, String>? = null

    private fun takeReminder(intent: Intent?) {
        val data = intent?.data?.takeIf { it.scheme == "reminder" } ?: return
        val r = tv.lumdot.iptv.record.Reminders.take(this, android.net.Uri.decode(data.encodedSchemeSpecificPart)) ?: return
        reminded = r.profile to r.channel
    }

    private fun openReminded() {
        val (profile, channel) = reminded ?: return
        if (app.profile?.id != profile) {
            val wanted = app.store.profiles().firstOrNull { it.id == profile }
            if (wanted == null) reminded = null else { app.store.activeId = wanted.id; app.open(wanted) }
            return
        }
        if (app.catalog == null) return
        reminded = null
        // Locked and hidden channels are not in this list.
        app.visible(Kind.LIVE).firstOrNull { it.id == channel }?.let { watch(it) } ?: message("That channel isn't available")
    }

    /** A reminder came due while the app is on screen. */
    fun reminderDue(r: tv.lumdot.iptv.record.Reminder) {
        if (isFinishing) return
        confirm(r.title, tv.lumdot.iptv.record.Reminders.words(this, r), "Watch") {
            reminded = r.profile to r.channel
            openReminded()
        }
    }

    private fun closeRelockedContent() {
        panel = null
        val detail = page as? Page.Detail ?: return
        if (app.isLocked(detail.item)) page = Page.Home
    }

    fun go(newTab: Tab) {
        if (newTab == Tab.EVENTS) { guideQuery = ""; eventsSearch = false; eventRow = ""; if (eventsView == EventsView.FOLLOW) eventsView = EventsView.LIST }
        eventOpen = null
        fromEvents = false
        tab = newTab
        page = Page.Home
        query = null
        panel = null
        render("nav:${newTab.name}")
    }

    fun show(newPage: Page) {
        page = newPage
        query = null
        panel = null
        render()
    }

    fun pick(filter: String) {
        filters[tab] = filter
        if (tab == Tab.EVENTS && eventsView == EventsView.FOLLOW) eventsView = EventsView.LIST
        if (page is Page.Detail) page = Page.Home
        panel = null
        render("filter:$filter")
    }

    val filter: String get() {
        val chosen = filters[tab] ?: Filters.ALL
        // Once locked again, or emptied, Hidden is gone.
        return if (chosen == Filters.HIDDEN && !app.hasHidden(tab.kind)) Filters.ALL else chosen
    }
    val sort get() = sorts[tab] ?: Sort.DEFAULT

    /** Rebuilds the screen, keeping focus on the view with the same tag. */
    fun render(focus: String? = null) {
        val wanted = focus ?: currentFocus?.tag as? String
        // Lists keep their place when the same screen is rebuilt.
        val key = "$tab|$filter|$sort|$query|$page|$settingsSection|$eventsView"
        val saved = if (key == shownKey) shownRoot?.let { root -> scrollers(root).map { it.saved() } } else null
        val root = Shell(this).build()
        setContentView(root)
        addRecordDot()
        saved?.let { states -> scrollers(root).zip(states).forEach { (view, state) -> view.restore(state) } }
        shownKey = key
        shownRoot = root
        root.post {
            val target: View? = wanted?.let { root.findViewWithTag(it) }
            var fallback: View? = root.findViewWithTag<View?>("content")
            if (fallback == null) fallback = root.findViewWithTag<View?>("nav:${tab.name}")
            val next = target ?: fallback
            // Asking a list that already holds the focus would move it back to the first row.
            if (next != null && !(next is ViewGroup && next.hasFocus())) next.requestFocus()
        }
    }

    private var shownKey = ""
    private var shownRoot: View? = null

    private fun scrollers(view: View): List<View> =
        if (view is RecyclerView || view is ScrollView) listOf(view)
        else if (view is ViewGroup) (0 until view.childCount).flatMap { scrollers(view.getChildAt(it)) }
        else emptyList()

    private fun View.saved(): Any? = when (this) { is RecyclerView -> layoutManager?.onSaveInstanceState(); else -> scrollY }

    private fun View.restore(state: Any?) {
        if (this is RecyclerView) (state as? Parcelable)?.let { layoutManager?.onRestoreInstanceState(it) }
        else if (state is Int) post { scrollTo(0, state) }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            panel != null -> { val id = panel!!.id; panel = null; render("item:$id") }
            query != null -> { query = null; render("search") }
            page is Page.Profiles && app.profile == null -> finish()
            page is Page.ProfileForm -> { draft = null; page = Page.Profiles; render() }
            page is Page.Guide && fromEvents -> { fromEvents = false; tab = Tab.EVENTS; page = Page.Home; render("content") }
            page is Page.Home && tab == Tab.EVENTS && eventOpen != null -> { eventOpen = null; render("content") }
            page is Page.Home && tab == Tab.EVENTS && eventsView == EventsView.FOLLOW -> { eventsView = EventsView.LIST; render("follow") }
            page is Page.Home && tab == Tab.EVENTS && (eventsSearch || guideQuery.isNotEmpty()) -> closeEventsSearch()
            page is Page.GuideSearch && eventOpen != null -> { eventOpen = null; render("back") }
            page is Page.GuideSearch -> { page = eventsBack; render(if (eventsBack is Page.Home) "events" else "search") }
            page is Page.HiddenCategories -> { page = Page.Home; render("set:Hidden categories") }
            page !is Page.Home -> { page = Page.Home; render() }
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    fun closeEventsSearch() {
        guideQuery = ""
        eventsSearch = false
        render("search-open")
    }

    fun message(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()


    fun askToRunInBackground() {
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        if (ui.tv || Build.VERSION.SDK_INT < 23) return
        val prefs = getSharedPreferences("asked", MODE_PRIVATE)
        val power = getSystemService(POWER_SERVICE) as android.os.PowerManager
        if (prefs.getBoolean("battery", false) || power.isIgnoringBatteryOptimizations(packageName)) return
        prefs.edit().putBoolean("battery", true).apply()
        runCatching {
            startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName")))
        }
    }

    companion object {
        const val REQUEST_BACKUP = 10
        const val REQUEST_RESTORE = 11
        const val REQUEST_PLAYLIST = 12
        const val REQUEST_GUIDE = 13
        /** The activity while it is on screen. */
        var shown: MainActivity? = null
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        if (requestCode == REQUEST_PLAYLIST) {
            val d = draft ?: return
            app.background({
                val copy = java.io.File(filesDir, "playlists/${d.id}-${System.currentTimeMillis()}.m3u")
                copy.parentFile?.mkdirs()
                contentResolver.openInputStream(uri)!!.use { input -> copy.outputStream().use { input.copyTo(it) } }
                copy.path
            }) { r -> r.onSuccess { d.file = it; d.steps = emptyList(); if (page == Page.ProfileForm) render("f:file") }.onFailure { message("Couldn't read that file") } }
            return
        }
        if (requestCode == REQUEST_GUIDE) {
            importGuide(uri)
            return
        }
        runCatching {
            if (requestCode == REQUEST_BACKUP) {
                contentResolver.openOutputStream(uri, "wt")!!.use { it.write(app.store.export().toByteArray()) }
                message("Backup saved")
            } else if (requestCode == REQUEST_RESTORE) {
                app.store.restore(contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() })
                app.open(app.store.active(), force = true)
                message("Backup restored")
            }
        }.onFailure { message(it.message ?: "That didn't work") }
    }
}

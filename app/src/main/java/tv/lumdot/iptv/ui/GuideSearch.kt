package tv.lumdot.iptv.ui

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import tv.lumdot.iptv.*
import tv.lumdot.iptv.data.*
import tv.lumdot.iptv.epg.EventKind
import tv.lumdot.iptv.epg.EventNames
import tv.lumdot.iptv.epg.Events
import tv.lumdot.iptv.epg.FixtureMatch
import tv.lumdot.iptv.epg.Follow
import tv.lumdot.iptv.epg.Lineup
import tv.lumdot.iptv.epg.Matcher
import tv.lumdot.iptv.record.Reminder
import tv.lumdot.iptv.record.Reminders
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs

/** How a channel was found: its guide lists the event, it is the same channel as one that does, or its name says so. */
enum class Via(val heading: String) { GUIDE("In the guide"), SAME("Same channel, other versions"), LEAGUE("Channels for this competition (may not have it)"), NAME("Named in the channel (a guess)") }

class Carrier(val channel: Item, val via: Via)

/** One event and every channel of the user's that carries it. [start] is 0 when only a channel name tells of it. */
class EventFound(val title: String, val start: Long, val end: Long, val channels: List<Carrier>, val kinds: Set<EventKind> = emptySet(), val favorite: Boolean = false, val competition: String = "") {
    fun followed(follow: Follow) = when (follow.kind) {
        Follow.Kind.LEAGUE -> competition == follow.name || follow.names(title)
        Follow.Kind.SPORT -> follow.names("$competition $title")
        else -> follow.names(title)
    }

    val tag get() = "event:$start:$title"

    /** Channels counted once however many versions of each there are. */
    val distinctChannels by lazy { channels.map { Matcher.key(it.channel.name).ifEmpty { it.channel.id } + "|" + Matcher.country(it.channel) }.distinct().size }
}

/** Special events from the guide, by category, and which of the user's channels carry each. */
class GuideSearchScreen(internal val a: MainActivity) {
    internal val ui = a.ui
    private val fixtures = fixturesOf(a)

    private class Row(val title: String, val events: List<EventFound>)

    companion object {
        private val worker: ExecutorService = Executors.newSingleThreadExecutor()
        private val network: ExecutorService = Executors.newSingleThreadExecutor()
        private const val MATCH_LENGTH = 2 * 60 * 60 * 1000L
        /** What the last call to football-data.org said went wrong, if it did. */
        @Volatile var dataProblem: String? = null

        fun fixturesOf(a: MainActivity) = Fixtures(java.io.File(a.filesDir, "fixtures"))

        /** The switch an event kind belongs to. */
        fun switchOf(kind: EventKind) = when (kind) { EventKind.SPORTS -> "sports"; EventKind.MOVIES -> "movies"; else -> "special" }
        private var latest = 0
        private var cacheKey = ""
        private var cache: List<EventFound> = emptyList()
        private const val NEAR = 45 * 60_000L
        private const val PER_KIND = 800
        private const val PER_ROW = 20
        /** How far ahead an event counts as starting soon. */
        private const val SOON_MS = 60 * 60 * 1000L

        /** The second menu column: everything, then each category. */
        val CATEGORIES: List<String> = listOf(Filters.ALL) + EventKind.values().map { it.label }

        /** How many events a category holds right now, once they have been read. */
        fun countOf(category: String): Int? {
            if (cacheKey.isEmpty() || cache.isEmpty()) return null
            val now = System.currentTimeMillis()
            return cache.count { (it.start == 0L || it.end > now) && (category == Filters.ALL || it.kinds.any { k -> k.label == category }) }
        }

        private fun quality(name: String): Int {
            val n = EventNames.plain(name)
            fun has(vararg tags: String) = tags.any { EventNames.has(n, it) }
            return when { has("8k", "4k", "uhd") -> 4; has("fhd", "1080p") -> 3; has("hd", "720p") -> 2; has("sd", "lq") -> 0; else -> 1 }
        }
    }

    private val searching get() = a.page is Page.GuideSearch

    private fun results(query: String, channels: Map<String, Item>, favorites: Set<String>): List<EventFound> {
        val p = a.app.profile ?: return emptyList()
        val q = query.trim()
        val now = System.currentTimeMillis()
        fun kindsOf(channel: Item, title: String, minutes: Long, category: String) = Events.kinds(title, "${channel.name} ${channel.group}", minutes, category)
        val taken = HashMap<EventKind, Int>()
        val found = if (q.length >= 2) a.app.guide.search(p.id, q, now, 3000).filter { it.channel in channels }
        else a.app.guide.upcoming(p.id, now, PER_KIND * EventKind.values().size) { id, title, minutes, category ->
            val c = channels[id] ?: return@upcoming false
            // Each category has its own room, so a busy sports day cannot crowd out an award show.
            val open = kindsOf(c, title, minutes, category).filter { (taken[it] ?: 0) < PER_KIND }
            open.forEach { taken[it] = (taken[it] ?: 0) + 1 }
            open.isNotEmpty()
        }
        val lineup = Lineup(channels.values.toList())
        // Every channel that could carry one of them, so one pass reads all their guides.
        val ids = found.map { it.channel }.distinct().flatMap { id -> listOf(id) + lineup.variants(channels.getValue(id)).map { it.id } }.distinct()
        val guide = if (found.isEmpty()) emptyMap() else
            a.app.guide.between(p.id, ids, found.minOf { it.start } - 1, found.maxOf { it.end } + 1, a.app.overrides(ids))
        // Only what each channel's chosen guide says.
        val listed = found.filter { f -> guide[f.channel]?.any { it.start == f.start && it.title == f.title } == true }
        val groups = LinkedHashMap<String, MutableList<MutableList<Programme>>>()
        for (programme in listed) {
            val same = groups.getOrPut(EventNames.key(programme.title)) { mutableListOf() }
            same.firstOrNull { abs(it.first().start - programme.start) <= NEAR }?.add(programme) ?: same.add(mutableListOf(programme))
        }
        val order = compareBy<Carrier>({ it.via }, { it.channel.id !in favorites }, { -quality(it.channel.name) })
        val events = groups.values.flatten().sortedBy { it.first().start }.take(600).map { group ->
            val first = group.first()
            val key = EventNames.key(first.title)
            val carriers = LinkedHashMap<String, Carrier>()
            group.forEach { carriers[it.channel] = Carrier(channels.getValue(it.channel), Via.GUIDE) }
            for (listing in group) for (v in lineup.variants(channels.getValue(listing.channel))) {
                // A version whose own guide shows something else at that time is a different feed.
                val own = guide[v.id].orEmpty().filter { it.start < first.end - 300_000 && it.end > first.start + 300_000 }
                if (own.isEmpty() || own.any { EventNames.key(it.title) == key }) carriers.getOrPut(v.id) { Carrier(v, Via.SAME) }
            }
            lineup.naming(first.title).forEach { carriers.getOrPut(it.id) { Carrier(it, Via.NAME) } }
            val kinds = group.flatMap { kindsOf(channels.getValue(it.channel), it.title, (it.end - it.start) / 60_000, it.category) }.toSet()
            EventFound(first.title, first.start, first.end, carriers.values.sortedWith(order), kinds, carriers.keys.any { it in favorites })
        }
        // Events only a channel name tells of. No time is known for them.
        val told = events.flatMap { e -> e.channels.map { it.channel.id } }.toSet()
        val byName = lineup.named.filter { it.id !in told && (q.length < 2 || it.name.contains(q, ignoreCase = true)) }
            .groupBy { EventNames.key(it.name) }.values.map { same ->
                EventFound(same.first().name, 0, 0, same.map { Carrier(it, Via.NAME) }.sortedWith(order), setOf(EventKind.SPORTS), same.any { it.id in favorites })
            }
        return withMatches(events, q, channels, lineup, favorites, order) + byName
    }

    /** Adds what the optional match lists know: only matches that some channel of the user's can be tied to. */
    private fun withMatches(events: List<EventFound>, q: String, channels: Map<String, Item>, lineup: Lineup, favorites: Set<String>, order: Comparator<Carrier>): List<EventFound> {
        val p = a.app.profile ?: return events
        val now = System.currentTimeMillis()
        val wanted = fixtures.held(a.app.store.footballKey, a.app.store.formula1)
            .filter { it.start + MATCH_LENGTH > now && (q.length < 2 || "${it.title} ${it.competition}".contains(q, ignoreCase = true)) }
            .sortedBy { it.start }
        if (wanted.isEmpty()) return events
        val listed = HashMap<Fixture, MutableList<String>>()
        a.app.guide.titles(p.id, wanted.first().start - MATCH_LENGTH, wanted.last().start + MATCH_LENGTH) { channel, start, stop, title ->
            if (channel in channels) for (f in wanted) {
                if (f.start >= stop) break
                if (FixtureMatch.programme(f, title, start, stop)) listed.getOrPut(f) { mutableListOf() }.add(channel)
            }
        }
        val out = events.toMutableList()
        for (f in wanted) {
            val carriers = LinkedHashMap<String, Carrier>()
            listed[f].orEmpty().forEach { carriers[it] = Carrier(channels.getValue(it), Via.GUIDE) }
            // The same match may already be listed from the guide: it takes the competition and the other channels.
            val same = out.indexOfFirst { e -> e.start != 0L && abs(e.start - f.start) <= NEAR && (FixtureMatch.programme(f, e.title, e.start, e.end) || e.channels.any { it.via == Via.GUIDE && it.channel.id in carriers }) }
            if (same >= 0) out[same].channels.forEach { carriers[it.channel.id] = it }
            channels.values.forEach { c ->
                if (FixtureMatch.channel(f, c.name)) carriers.getOrPut(c.id) { Carrier(c, Via.NAME) }
                else if (FixtureMatch.carries(f, c.name)) carriers.getOrPut(c.id) { Carrier(c, Via.LEAGUE) }
            }
            if (carriers.isEmpty()) continue
            val old = if (same >= 0) out[same] else null
            val title = if (f.session.isEmpty() || f.session == "Race") f.title else "${f.title}: ${f.session}"
            val event = EventFound(title, old?.start ?: f.start, old?.end ?: (f.start + MATCH_LENGTH), carriers.values.sortedWith(order),
                old?.kinds.orEmpty() + EventKind.SPORTS, carriers.keys.any { it in favorites }, f.competition)
            if (same >= 0) out[same] = event else out.add(event)
        }
        return out.sortedBy { it.start }
    }

    /** Live and coming events the switches let through. */
    private fun switched(all: List<EventFound>): List<EventFound> {
        val off = a.app.store.eventsOff()
        return if (off.isEmpty()) all else all.filter { e -> e.kinds.isEmpty() || e.kinds.any { switchOf(it) !in off } }
    }

    /** Events in the chosen category that have not ended. */
    private fun current(all: List<EventFound>): List<EventFound> {
        val now = System.currentTimeMillis()
        val chosen = Filters.ALL
        return all.filter { (it.start == 0L || it.end > now) && (chosen == Filters.ALL || it.kinds.any { k -> k.label == chosen }) }
    }

    private fun rows(all: List<EventFound>): List<Row> {
        val now = System.currentTimeMillis()
        // Live: the one ending soonest first.
        val live = all.filter { it.start in 1..now }.sortedBy { it.end }
        val (soon, coming) = all.filter { it.start > now }.partition { it.start - now <= SOON_MS }
        val out = mutableListOf(Row("Live now", live), Row("Starting soon", soon))
        val profile = a.app.profile?.id.orEmpty()
        // One row per follow that has something on.
        a.app.store.follows(profile).mapNotNull(Follow::load).sortedBy { it.name }.forEach { follow ->
            out.add(Row("Following: ${follow.name}", all.filter { it.followed(follow) }.sortedBy { it.start }))
        }
        out.add(Row("Coming up", coming))
        for (kind in EventKind.values()) out.add(Row(kind.label, all.filter { kind in it.kinds && it.start != 0L }))
        out.add(Row("Named in your channels", all.filter { it.start == 0L }))
        // In every row, what a favourite channel carries comes first; the order by time holds otherwise.
        return out.filter { it.events.isNotEmpty() }.map { row -> Row(row.title, row.events.sortedByDescending { it.favorite }) }
    }

    private fun day(time: Long) = if (a.format("yyyyMMdd", time) == a.format("yyyyMMdd", System.currentTimeMillis())) "Today" else a.format("EEE d", time)

    private fun times(e: EventFound): View {
        val column = if (e.start == 0L) ui.column(ui.text("Time not listed", 18, 11, Palette.MUTED))
        else ui.column(ui.text(day(e.start), 22, 13),
            ui.text("${a.clock(e.start)} – ${a.clock(e.end)}" + if (e.start <= System.currentTimeMillis()) " · on now" else "", 18, 11, Palette.ACCENT).size(top = ui.px(6, 3)))
        column.gravity = Gravity.RIGHT
        return column
    }

    private fun count(n: Int, word: String) = if (n == 1) "1 $word" else "$n ${word}s"

    private fun channelCount(e: EventFound) =
        if (e.channels.size == e.distinctChannels) count(e.distinctChannels, "channel")
        else count(e.distinctChannels, "channel") + " · " + count(e.channels.size, "version")

    fun build(): View = a.eventOpen?.let { carriers(it) }
        ?: if (!searching && a.eventsView == EventsView.FOLLOW) FollowScreen(a).build() else events()

    private fun frame(): LinearLayout {
        val screen = ui.column()
        if (searching && !ui.tv) screen.setPadding(ui.px(0, 14), ui.px(0, 10), ui.px(0, 14), ui.px(0, 8))
        return screen
    }

    private fun list(): RecyclerView = RecyclerView(a).apply {
        layoutManager = LinearLayoutManager(a)
        itemAnimator = null
    }

    private fun wrapped(view: View, bottom: Int): View = ui.column(view.size(MATCH, bottom = bottom)).apply {
        layoutParams = FrameLayout.LayoutParams(MATCH, WRAP)
    }

    /** The channels carrying one event, with the names the provider gave them. */
    private fun carriers(e: EventFound): View {
        val screen = frame()
        val now = System.currentTimeMillis()
        val back = ui.button("", Icon.BACK) { a.onBackPressed() }.apply { tag = "back" }
        screen.addView(ui.row(back.size(ui.px(60, 40), ui.px(60, 40)),
            ui.text(e.title, 30, 17, bold = true, lines = 2).size(0, weight = 1f, left = ui.px(20, 10)),
            times(e).size(WRAP, left = ui.px(20, 10))).also { bar -> remindButton(e)?.let { bar.addView(it.size(WRAP, ui.px(64, 40), left = ui.px(20, 10))) } })
        val hint = if (e.start in 1..now) "Pick a channel to open it in your player." else if (e.start == 0L) "Pick a channel to open it." else "Pick a channel to see it in the guide, or record it."
        screen.addView(ui.text("${channelCount(e)} · $hint", 20, 11, Palette.MUTED, lines = 2).size(top = ui.px(16, 8), bottom = ui.px(10, 4)))
        e.channels.firstOrNull()?.channel?.let { best ->
            val play = ui.button("Play on best channel", Icon.PLAY, primary = true) { a.watch(best) }.apply { tag = "play-best" }
            screen.addView(ui.row(play.size(WRAP, ui.px(70, 42)), ui.text(best.name, 20, 11.5, Palette.MUTED).size(0, weight = 1f, left = ui.px(18, 10)))
                .size(MATCH, bottom = ui.px(14, 6)))
        }
        // Headings between the ways a channel was found.
        val entries: List<Any> = e.channels.groupBy { it.via }.flatMap { (via, found) -> listOf<Any>(via) + found }
        val list = list()
        list.tag = "content"
        list.adapter = Rows({ entries }) { entry, i ->
            if (entry is Via) return@Rows wrapped(ui.text(entry.heading, 21, 11.5, Palette.MUTED, bold = true), ui.px(8, 4))
            val carrier = entry as Carrier
            val c = carrier.channel
            val row = ui.row()
            row.background = ui.focusable(Palette.PANEL, ui.px(12, 10))
            row.setPadding(ui.px(20, 12), ui.px(14, 8), ui.px(24, 14), ui.px(14, 8))
            row.addView(ui.artwork(initials(c.name), a.app.logo(c), ui.px(62, 38), ui.px(62, 38), ui.px(12, 8), ui.px(20, 12), ImageView.ScaleType.FIT_CENTER))
            // A guess from the name is shown fainter than what a guide says.
            val text = ui.column(ui.text(c.name, 23, 13.5, if (carrier.via == Via.NAME) Palette.MUTED else Palette.TEXT, bold = true, lines = 2))
            if (c.group.isNotEmpty()) text.addView(ui.text(c.group, 18, 11, Palette.MUTED).size(top = ui.px(6, 3)))
            row.addView(text.size(0, weight = 1f, left = ui.px(20, 12)))
            row.tag = "carrier:$i"
            ui.click(row) {
                if (e.start > System.currentTimeMillis() && carrier.via != Via.NAME) { a.fromEvents = true; a.showInGuide(c, e.start) } else a.watch(c)
            }
            val line = ui.row(row.size(0, weight = 1f))
            val programme = Programme(c.id, e.start, e.end, e.title)
            val extra = when {
                e.start > System.currentTimeMillis() -> ui.button("Record", Icon.RECORD) { a.scheduleRecording(c, programme) }
                e.start > 0 && c.archiveDays > 0 -> ui.button("From start", Icon.RESTART) { a.startOver(c, programme) }
                else -> null
            }
            extra?.let { it.tag = "extra:$i"; line.addView(it.size(WRAP, ui.px(70, 40), left = ui.px(14, 8))) }
            wrapped(line, ui.px(8, 4))
        }
        screen.addView(list.size(MATCH, 0, 1f))
        // The remote starts on the first channel, not on the list around it.
        focusWhenLaidOut(list) { screen.findViewWithTag("play-best") }
        return screen
    }

    /** For an event still to come: a reminder on its best channel, the first in the list. */
    private fun remindButton(e: EventFound): View? {
        val p = a.app.profile ?: return null
        if (e.start <= System.currentTimeMillis()) return null
        val best = e.channels.firstOrNull()?.channel ?: return null
        val id = Reminders.id(p.id, e.title, e.start)
        val set = Reminders.get(a, id) != null
        return ui.button(if (set) "Reminder on" else "Remind me", Icon.CLOCK, primary = set) {
            if (set) { Reminders.remove(a, id); a.message("Reminder removed") }
            else {
                Reminders.add(a, Reminder(id, p.id, best.id, best.name, best.group, e.title, e.start))
                if (Build.VERSION.SDK_INT >= 33) a.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
                a.message(if (ui.tv) "You'll be asked 10 minutes before, while LumdotIPTV is open" else "You'll get a reminder about 10 minutes before")
            }
            a.render("remind")
        }.apply { tag = "remind" }
    }

    /** How old the guide is, in words. */
    private fun guideAge(): String {
        val synced = a.app.store.guideSynced(a.app.profile?.id.orEmpty())
        if (synced == 0L) return "The TV guide hasn't been downloaded yet."
        val minutes = (System.currentTimeMillis() - synced) / 60_000
        return "Guide updated " + when {
            minutes < 2 -> "just now."
            minutes < 60 -> "$minutes minutes ago."
            minutes < 48 * 60 -> count((minutes / 60).toInt(), "hour") + " ago."
            else -> "${minutes / 1440} days ago."
        }
    }

    /** Focuses a row once the list has drawn it, unless the user's focus is already somewhere else. */
    private fun focusWhenLaidOut(list: RecyclerView, pick: () -> View?) {
        var tries = 0
        list.post(object : Runnable {
            override fun run() {
                val target = pick()
                val now = list.rootView.findFocus()
                if (target != null && target.isLaidOut) { if (now == null || now === list) target.requestFocus() }
                else if (tries++ < 20) list.postDelayed(this, 30)
            }
        })
    }

    private fun events(): View {
        val screen = frame()
        val status = ui.text("", 20, 11, Palette.MUTED)
        val note = ui.text("", 22, 13, Palette.MUTED, lines = 6).apply { gravity = Gravity.CENTER_HORIZONTAL }
        val list = list()
        val calendar = !searching && a.eventsView == EventsView.CALENDAR
        val month = ui.column()
        val sync = ui.button("Sync now", Icon.RESTART, primary = true) {
            a.message("Refreshing the guide…")
            a.app.refreshGuide(force = true) { a.message("Guide refreshed"); if (!a.isFinishing) a.render("content") }
        }.apply { tag = "sync"; visibility = View.GONE }
        var rows: List<Row> = emptyList()
        var flat: List<EventFound> = emptyList()
        // A single category, or a search, reads as a list; everything together as rows of cards.
        val cards = !calendar && !searching && a.filter == Filters.ALL && a.guideQuery.trim().length < 2
        list.adapter = if (cards) Rows({ rows }) { row, _ -> shelf(row) } else Rows({ flat }) { e, _ -> line(e) }
        fun show(all: List<EventFound>) {
            val shown = current(all)
            rows = rows(shown)
            flat = if (calendar) EventCalendar(a).onDay(shown) else shown
            if (calendar) EventCalendar(a).fill(month, shown) { render -> a.render(render) }
            list.adapter?.notifyDataSetChanged()
            val q = a.guideQuery.trim()
            status.text = if (shown.isEmpty()) "" else count(shown.size, "event")
            note.visibility = if (shown.isEmpty() && !calendar) View.VISIBLE else View.GONE
            dataProblem?.let { if (a.app.store.footballKey.isNotEmpty()) status.text = if (status.text.isEmpty()) it else "${status.text} · $it" }
            val what = if (searching || a.filter == Filters.ALL) "special events" else a.filter.lowercase()
            note.text = if (q.length >= 2) "Nothing found for \"$q\"\n\nNo programme or channel name in your list names it. The guide only covers the days your sources publish."
                else "No $what in your guide data right now\n\n${guideAge()}\nThe guide only covers the days your sources publish. Search by name to look through everything."
            sync.visibility = if (!calendar && shown.isEmpty() && q.length < 2 && a.app.catalog != null) View.VISIBLE else View.GONE
            // Back from an event's channels: return to its card or row.
            val at = if (calendar) flat.indexOfFirst { it.tag == a.eventRow } else if (cards) rows.indexOfFirst { r -> r.events.take(PER_ROW).any { it.tag == a.eventRow } } else shown.indexOfFirst { it.tag == a.eventRow }
            if (at >= 0) {
                val wanted = a.eventRow
                a.eventRow = ""
                list.scrollToPosition(at)
                focusWhenLaidOut(list) { list.findViewWithTag(wanted) }
            }
        }
        fun update() {
            val q = a.guideQuery.trim().let { if (it.length < 2) "" else it }
            val channels = a.app.visible(Kind.LIVE).associateBy { it.id }
            val profile = a.app.profile?.id.orEmpty()
            val favorites = a.app.store.favorites(profile, Kind.LIVE)
            val key = "$profile|$q|${a.app.store.eventsOff()}|${fixtures.stamp()}|${a.app.store.footballKey.isNotEmpty()}|${a.app.store.formula1}|${a.app.store.guideSynced(profile)}|${channels.size}|${channels.keys.hashCode()}|${favorites.hashCode()}|${System.currentTimeMillis() / 300_000}"
            val turn = ++latest
            if (key == cacheKey) { show(cache); return }
            status.text = "Looking through the guide…"
            note.visibility = View.GONE
            sync.visibility = View.GONE
            worker.execute {
                if (turn != latest) return@execute
                val result = runCatching { switched(results(q, channels, favorites)) }.getOrDefault(emptyList())
                a.runOnUiThread {
                    if (turn != latest) return@runOnUiThread
                    if (q.isEmpty()) {
                        // Redraw so the category counts appear beside their names.
                        cacheKey = key
                        cache = result
                        if (!searching && a.guideQuery.trim().length < 2 && a.query == null) a.render() else show(result)
                    } else show(result)
                }
            }
        }
        val box = ui.row()
        box.background = ui.shape(Palette.BG, ui.px(12, 10), ui.px(3, 1))
        box.setPadding(ui.px(18, 12), ui.px(4, 2), ui.px(8, 4), ui.px(4, 2))
        box.addView(ui.icon(Icon.SEARCH, 28, 18))
        val input = ui.field(a.guideQuery, "Find a match or show", "query") {
            val wasCards = !searching && a.filter == Filters.ALL && a.guideQuery.trim().length < 2
            a.guideQuery = it
            // Typing turns the card rows into one list, and clearing turns it back.
            if (wasCards != (!searching && a.filter == Filters.ALL && it.trim().length < 2)) a.render("query") else update()
        }
        input.background = null
        // A phone shows the keyboard as soon as the box takes focus, without a second tap.
        input.setOnFocusChangeListener { v, focused ->
            if (focused) v.post { a.getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(v, 0) }
        }
        box.addView(input.size(0, weight = 1f))
        // Which kinds of event to show: lit when on, like the view buttons.
        val switches = mutableListOf<View>()
        if (!searching) for ((group, label) in listOf("special" to "Shows", "movies" to "Movies", "sports" to "Sports")) {
            val on = group !in a.app.store.eventsOff()
            switches.add(ui.button(label, primary = on) { a.app.store.toggleEvents(group); a.render("switch:$group") }
                .apply { tag = "switch:$group"; isSelected = on })
        }
        fun icon(icon: Icon, label: String, tagged: String, primary: Boolean = false, action: () -> Unit) =
            ui.button("", icon, primary = primary, action = action).apply { tag = tagged; contentDescription = label }
        fun LinearLayout.square(view: View, left: Int = ui.px(10, 6)) = addView(view.size(ui.px(64, 44), ui.px(64, 40), left = left))
        val header = ui.row()
        if (searching) {
            box.addView(ui.button("", Icon.CLOSE) { a.onBackPressed() }.size(ui.px(56, 36), ui.px(52, 36)))
            val back = ui.button("", Icon.BACK) { a.onBackPressed() }.apply { tag = "back" }
            header.addView(back.size(ui.px(60, 40), ui.px(60, 40)))
            header.addView(box.size(0, weight = 1f, left = ui.px(20, 10)))
        } else {
            header.addView(ui.text("Events", 46, 24, serif = true).size(WRAP, right = ui.px(18, 8)))
            switches.forEach { chip -> header.addView(chip.size(WRAP, ui.px(64, 40), left = ui.px(10, 6))) }
            // The view buttons sit at the right edge; an open search takes their place.
            if (a.eventsSearch || a.guideQuery.isNotEmpty()) {
                box.addView(icon(Icon.CLOSE, "Close search", "search-close") { a.closeEventsSearch() }.size(ui.px(56, 36), ui.px(52, 36)))
                header.addView(box.size(0, weight = 1f, left = ui.px(28, 14)))
            } else {
                header.addView(ui.flex())
                for ((view, look) in listOf(EventsView.LIST to (Icon.LIST to "List"), EventsView.CALENDAR to (Icon.CALENDAR to "Calendar"))) {
                    val tagged = "view-" + look.second.lowercase()
                    header.square(icon(look.first, look.second, tagged, a.eventsView == view) { a.eventsView = view; a.eventRow = ""; a.render(tagged) })
                }
                header.square(icon(Icon.HEART, "Follow", "follow") { a.eventsView = EventsView.FOLLOW; a.render("content") })
                header.square(icon(Icon.SEARCH, "Search", "search-open") { a.eventsSearch = true; a.render("query") })
            }
        }
        screen.addView(header)
        // How many events, or what is being looked through.
        screen.addView(status.size(MATCH, top = ui.px(8, 4), bottom = ui.px(10, 6)))
        screen.addView(note.size(MATCH, top = ui.px(40, 16)))
        screen.addView(ui.row(ui.flex(), sync.size(WRAP, ui.px(64, 42)), ui.flex()).size(MATCH, top = ui.px(20, 10)))
        list.tag = "content"
        if (calendar) screen.addView(ui.row(month.size(ui.px(640, 330), MATCH), list.size(0, MATCH, 1f, left = ui.px(24, 14))).size(MATCH, 0, 1f))
        else screen.addView(list.size(MATCH, 0, 1f))
        update()
        // Match lists are asked for in the background; the page is redrawn only if something new arrived.
        val key = a.app.store.footballKey
        val formula1 = a.app.store.formula1
        if (key.isNotEmpty() || formula1) network.execute {
            val before = fixtures.stamp()
            dataProblem = fixtures.refresh(key, formula1, System.currentTimeMillis())
            if (fixtures.stamp() != before) a.runOnUiThread { if (!a.isFinishing && list.isAttachedToWindow) update() }
        }
        return screen
    }

    private fun open(e: EventFound) {
        a.eventOpen = e
        a.eventRow = e.tag
        a.render("content")
    }

    /** A titled row of cards that scrolls sideways. */
    private fun shelf(row: Row): View {
        val cards = ui.row()
        row.events.take(PER_ROW).forEach { e -> cards.addView(card(e).size(ui.px(420, 210), ui.px(230, 118), right = ui.px(16, 8))) }
        val scroller = HorizontalScrollView(a)
        scroller.isHorizontalScrollBarEnabled = false
        scroller.addView(cards)
        val more = if (row.events.size > PER_ROW) " · first $PER_ROW of ${row.events.size}" else " · ${row.events.size}"
        val column = ui.column(ui.text(row.title + more, 24, 13, bold = true).size(bottom = ui.px(10, 5)), scroller.size(MATCH))
        return wrapped(column, ui.px(22, 10))
    }

    private fun card(e: EventFound): View {
        val now = System.currentTimeMillis()
        val live = e.start in 1..now
        val card = ui.column()
        card.background = ui.focusable(Palette.PANEL, ui.px(14, 10))
        card.setPadding(ui.px(20, 12), ui.px(14, 8), ui.px(20, 12), ui.px(14, 8))
        val category = e.kinds.minByOrNull { it.ordinal }?.label.orEmpty()
        val time = if (e.start == 0L) "Time not listed" else if (live) "LIVE · until ${a.clock(e.end)}" else "${day(e.start)} ${a.clock(e.start)}"
        card.addView(ui.row(ui.text(category, 17, 9.5, Palette.MUTED).size(0, weight = 1f),
            ui.text(time, 17, 9.5, if (live) Palette.NOW else Palette.ACCENT, bold = true).size(WRAP, left = ui.px(10, 4))).size(MATCH))
        card.addView(ui.text(matchTitle(e.title), 24, 13.5, bold = true, lines = 3).size(MATCH, 0, 1f, top = ui.px(10, 5)))
        val count = ui.text(channelCount(e), 18, 10.5, Palette.MUTED)
        if (!e.favorite) card.addView(count.size(top = ui.px(6, 3)))
        else card.addView(ui.row(count.size(0, weight = 1f),
            ui.icon(Icon.HEART, 22, 13, Palette.ACCENT, filled = true).apply { tag = "favorite-mark"; contentDescription = "On a favourite channel" }).size(MATCH, top = ui.px(6, 3)))
        card.tag = e.tag
        ui.click(card) { open(e) }
        return card
    }

    /** A match reads as two teams, one above the other, with a small "vs" before the second. */
    private fun matchTitle(title: String): CharSequence {
        if (EventNames.teams(title) == null) return title
        val sides = title.replace(Regex("""^(?:(?:live|new|en vivo|en direct|canlı)\s*[:\-|]\s*)+""", RegexOption.IGNORE_CASE), "")
            .split(Regex("""\s+(?:vs\.?|v\.?|×)\s+""", RegexOption.IGNORE_CASE))
        val out = SpannableStringBuilder(sides.first())
        for (side in sides.drop(1)) {
            out.append('\n')
            val at = out.length
            out.append("vs ")
            out.setSpan(ForegroundColorSpan(Palette.MUTED), at, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            out.setSpan(RelativeSizeSpan(0.7f), at, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            out.append(side)
        }
        return out
    }

    private fun line(e: EventFound): View {
        // In the calendar the list is half as wide, so the times sit under the title.
        val narrow = !searching && a.eventsView == EventsView.CALENDAR
        val c = e.channels.first().channel
        val row = ui.row()
        row.background = ui.focusable(Palette.PANEL, ui.px(12, 10))
        row.setPadding(ui.px(20, 12), ui.px(14, 8), ui.px(24, 14), ui.px(14, 8))
        row.addView(ui.artwork(initials(c.name), a.app.logo(c), ui.px(62, 38), ui.px(62, 38), ui.px(12, 8), ui.px(20, 12), ImageView.ScaleType.FIT_CENTER))
        val about = if (narrow) "${a.clock(e.start)} – ${a.clock(e.end)} · ${c.name}" else "${channelCount(e)} · ${c.name}"
        row.addView(ui.column(ui.text(e.title, 23, 13.5, bold = true, lines = 2), ui.text(about, 18, 11, Palette.MUTED).size(top = ui.px(6, 3)))
            .size(0, weight = 1f, left = ui.px(20, 12)))
        if (!narrow) row.addView(times(e).size(WRAP, left = ui.px(20, 10)))
        row.tag = e.tag
        ui.click(row) { open(e) }
        return wrapped(row, ui.px(8, 4))
    }
}

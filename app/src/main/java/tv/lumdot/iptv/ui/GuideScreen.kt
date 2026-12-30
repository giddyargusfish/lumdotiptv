package tv.lumdot.iptv.ui

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import tv.lumdot.iptv.*
import tv.lumdot.iptv.data.*
import tv.lumdot.iptv.record.*
import java.util.Calendar

/** Channels as rows, time across, day chips, a "now" line and a detail strip for the selected programme. */
class GuideScreen(private val a: MainActivity) {
    companion object {
        /** Selects a programme before the guide is built. */
        fun jump(a: MainActivity, channel: Item, start: Long) {
            fun civilDay(time: Long): Long {
                val local = Calendar.getInstance(a.timeZone()).apply { timeInMillis = time }
                return Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
                    clear(); set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
                }.timeInMillis / Store.DAY_MS
            }
            State.day = (civilDay(start) - civilDay(System.currentTimeMillis())).toInt()
            State.channel = channel.id
            State.start = start
            State.jumped = true
            State.scrollDay = Int.MIN_VALUE
        }
    }

    private val ui = a.ui

    private object State {
        var day = 0
        var channel = ""
        var start = 0L
        var jumped = false
        var scrollDay = Int.MIN_VALUE
        var scroll = 0
    }

    private val halfHour = 1_800_000L
    private val halfWidth = ui.px(194, 107)
    private val nameWidth = ui.px(230, 125)
    private val rowHeight = ui.px(92, 38)
    private val now = System.currentTimeMillis()

    /** Today starts an hour or so back so catch-up is reachable; other days start at midnight. */
    private val from: Long
    private val to: Long

    init {
        val c = Calendar.getInstance(a.timeZone())
        c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.add(Calendar.DAY_OF_MONTH, State.day)
        val midnight = c.timeInMillis
        c.add(Calendar.DAY_OF_MONTH, 1)
        to = c.timeInMillis
        // Today reaches back to midnight so earlier programmes can be opened.
        from = midnight
    }

    private val strip = ui.row()
    private val scrollers = ArrayList<HorizontalScrollView>()
    private var syncing = false
    private var scrollX = when {
        State.jumped -> maxOf(0L, (State.start - from) / halfHour - 2).toInt() * halfWidth
        State.scrollDay == State.day -> State.scroll
        State.day == 0 -> maxOf(0L, (now - from) / halfHour - 1).toInt() * halfWidth
        else -> 0
    }.also { State.jumped = false }
    private var channels: List<Item> = emptyList()
    private val cache = HashMap<String, List<Programme>>()
    private val jobs = a.app.jobs.all().filter {
        it.profile == a.app.profile?.id && it.type == JobType.RECORDING && (it.state == JobState.SCHEDULED || it.state == JobState.RUNNING)
    }.groupBy { it.itemId }
    private fun programmes(channel: String): List<Programme> = cache.getOrPut(channel) {
        a.app.guide.between(a.app.profile?.id.orEmpty(), listOf(channel), from, to, a.app.overrides(listOf(channel)))[channel].orEmpty()
    }

    fun build(): View {
        val screen = ui.column()
        if (!ui.tv) screen.setPadding(ui.px(0, 14), ui.px(0, 10), ui.px(0, 14), ui.px(0, 8))
        channels = Lists.sort(a.app.filtered(Kind.LIVE, a.filter), a.sort).filter { !it.radio }
        val p = a.app.profile?.id.orEmpty()
        val anyData = a.app.guide.hasData(p)

        val bar = ui.row(ui.button("", Icon.BACK) { a.onBackPressed() }.size(ui.px(60, 40), ui.px(60, 40)),
            ui.text("Guide", 46, 22, serif = true).size(left = ui.px(20, 10)),
            ui.text(if (a.filter == Filters.ALL) "All channels" else a.filter, 22, 11, Palette.MUTED).size(left = ui.px(20, 8)))
        if (ui.tv) bar.addView(ui.flex()) else bar.addView(scrolling(days()).size(0, weight = 1f, left = ui.px(0, 16)))
        bar.addView(a.sortButton().size(ui.px(290, 40), ui.px(64, 40), right = ui.px(14, 8)))
        bar.addView(ui.button("", Icon.SEARCH) { a.openEvents() }.apply { tag = "search" }.size(ui.px(72, 40), ui.px(64, 40)))
        screen.addView(bar)
        if (ui.tv) screen.addView(scrolling(days()).size(MATCH, top = ui.px(18, 0)))

        screen.addView(ui.row(View(a).size(nameWidth, 1), ruler().size(0, weight = 1f)).size(MATCH, top = ui.px(14, 4)))
        if (channels.isEmpty() || !anyData) {
            val status = ui.text(if (channels.isEmpty()) "No channels here" else "No guide data for these channels yet", 23, 13, Palette.MUTED)
            status.gravity = Gravity.CENTER
            screen.addView(status.size(MATCH, 0, 1f))
        } else {
            val list = RecyclerView(a)
            list.layoutManager = LinearLayoutManager(a)
            list.itemAnimator = null
            list.tag = "content"
            list.adapter = Rows({ channels }) { c, _ -> line(c) }
            screen.addView(list.size(MATCH, 0, 1f, top = ui.px(6, 2)))
            channels.indexOfFirst { it.id == State.channel }.takeIf { it > 0 }?.let { list.scrollToPosition(it) }
        }
        strip.background = ui.shape(Palette.PANEL, ui.px(16, 12))
        strip.setPadding(ui.px(30, 12), ui.px(16, 7), ui.px(30, 12), ui.px(16, 7))
        if (anyData) screen.addView(strip.size(MATCH, ui.px(118, 54), top = ui.px(12, 6)))
        // Keep the earlier selection, else what is on now on the first channel.
        if (anyData) {
            val current = channels.firstOrNull { it.id == State.channel }
            val candidates = channels.take(200)
            val first = current?.takeIf { programmes(it.id).isNotEmpty() }
                ?: candidates.firstOrNull()?.takeIf { programmes(it.id).isNotEmpty() }
                ?: candidates.drop(1).let { tail ->
                    val ids = tail.map { it.id }
                    val id = a.app.guide.firstAvailable(p, ids, from, to, a.app.overrides(ids))
                    tail.firstOrNull { it.id == id }
                }
            if (first != null) {
                val list = programmes(first.id)
                val chosen = list.firstOrNull { it.start == State.start && first.id == State.channel }
                    ?: list.firstOrNull { it.start <= now && it.end > now } ?: list.firstOrNull()
                if (chosen != null) select(first, chosen)
            }
        }
        return screen
    }

    private fun scrolling(row: View): View {
        val scroller = HorizontalScrollView(a)
        scroller.isHorizontalScrollBarEnabled = false
        scroller.addView(row)
        // Start with today in view, or the chosen earlier day.
        scroller.post { (row as LinearLayout).findViewWithTag<View>("day:${minOf(State.day, 0)}")?.let { scroller.scrollTo(it.left, 0) } }
        return scroller
    }

    private fun days(): View {
        val row = ui.row()
        // Earlier days appear when a channel's catch-up reaches that far.
        val back = a.app.visible(Kind.LIVE).maxOfOrNull { it.archiveDays }?.coerceAtMost(7) ?: 0
        for (i in -back..3) {
            val label = if (i == 0) (if (ui.tv) "Today, ${a.format("EEE d", now)}" else "Today") else a.format("EEE d", Calendar.getInstance(a.timeZone()).apply { timeInMillis = now; add(Calendar.DAY_OF_MONTH, i) }.timeInMillis)
            val chip = ui.button(label, primary = i == State.day) { State.day = i; State.start = 0; a.render("day:$i") }
            chip.tag = "day:$i"
            row.addView(chip.size(WRAP, ui.px(64, 30), right = ui.px(14, 6)))
        }
        return row
    }

    private fun width(start: Long, end: Long) = ((end - start) * halfWidth / halfHour).toInt()

    private fun synced(content: View): HorizontalScrollView {
        val scroller = object : HorizontalScrollView(a) {
            override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
                super.onScrollChanged(l, t, oldl, oldt)
                if (!syncing && l != scrollX && isAttachedToWindow) {
                    scrollX = l
                    State.scroll = l
                    State.scrollDay = State.day
                    syncing = true
                    try { scrollers.forEach { if (it !== this) it.scrollTo(l, 0) } } finally { syncing = false }
                }
            }
        }
        scroller.isHorizontalScrollBarEnabled = false
        scroller.addView(content)
        scroller.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { scrollers.add(scroller); scroller.scrollTo(scrollX, 0) }
            override fun onViewDetachedFromWindow(v: View) { scrollers.remove(scroller) }
        })
        scroller.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> if (v.scrollX != scrollX) v.scrollTo(scrollX, 0) }
        return scroller
    }

    private fun ruler(): View {
        val row = ui.row()
        var t = from
        while (t < to) {
            row.addView(ui.text(a.clock(t), 20, 10, Palette.MUTED).size(halfWidth))
            t += halfHour
        }
        return synced(row)
    }

    private fun recordingFor(channel: Item, p: Programme): Job? = jobs[channel.id]?.firstOrNull {
        it.start < p.end && (if (it.end == 0L) Long.MAX_VALUE else it.end) > p.start && (it.end != 0L || p.end > now && p.start <= now)
    }

    private fun onCatchup(c: Item, p: Programme) = p.end <= now && c.archiveDays > 0 && p.start >= now - c.archiveDays * Store.DAY_MS

    private fun line(channel: Item): View {
        val name = ui.row(ui.artwork(initials(channel.name), a.app.logo(channel), ui.px(52, 24), ui.px(52, 24), ui.px(10, 5), ui.px(18, 9), ImageView.ScaleType.FIT_CENTER),
            ui.text(channel.name, 19, 10, lines = 2).size(0, weight = 1f, left = ui.px(14, 8)))
        val cells = FrameLayout(a)
        cells.minimumWidth = width(from, to)
        for (p in programmes(channel.id)) {
            val start = maxOf(p.start, from)
            val w = width(start, minOf(p.end, to)) - ui.px(6, 3)
            if (w < 2) continue
            val past = p.end <= now
            val onNow = p.start <= now && p.end > now
            val cell = ui.column()
            cell.gravity = Gravity.CENTER_VERTICAL
            cell.setPadding(ui.px(18, 8), 0, ui.px(6, 4), 0)
            cell.background = ui.focusable(if (onNow) 0xff203532.toInt() else if (past) 0xff101615.toInt() else 0xff151e1c.toInt(), ui.px(10, 6))
            val title = ui.text(p.title, 20, 11, if (past) Palette.MUTED else Palette.TEXT)
            val mark = if (recordingFor(channel, p) != null) Icon.RECORD else if (onCatchup(channel, p)) Icon.CLOCK else null
            if (mark != null) {
                title.setCompoundDrawables(IconDrawable(mark, if (past) Palette.MUTED else Palette.TEXT, ui.px(18, 10)), null, null, null)
                title.compoundDrawablePadding = ui.px(8, 4)
            }
            cell.addView(title)
            cell.addView(ui.text("${a.clock(p.start)} – ${a.clock(p.end)}", 15, 8, Palette.MUTED).size(top = ui.px(6, 2)))
            cell.tag = "cell:${channel.id}:${p.start}"
            cell.setOnFocusChangeListener { _, focused -> if (focused) select(channel, p) }
            ui.click(cell) { select(channel, p) }
            cells.addView(cell.place(w, rowHeight - ui.px(6, 3), left = width(from, start)))
        }
        if (now in from until to) {
            cells.addView(View(a).apply { setBackgroundColor(Palette.NOW) }.place(maxOf(2, ui.px(3, 1)), rowHeight, left = width(from, now)))
        }
        val row = ui.row(name.size(nameWidth, rowHeight), synced(cells).size(0, rowHeight, 1f))
        row.layoutParams = FrameLayout.LayoutParams(MATCH, rowHeight)
        return row
    }

    private fun select(channel: Item, p: Programme) {
        State.channel = channel.id
        State.start = p.start
        strip.removeAllViews()
        strip.addView(ui.artwork(initials(channel.name), a.app.logo(channel), ui.px(80, 34), ui.px(80, 34), ui.px(12, 7), ui.px(26, 12), ImageView.ScaleType.FIT_CENTER))
        val job = recordingFor(channel, p)
        val times = "${a.clock(p.start)} – ${a.clock(p.end)}"
        val catchup = onCatchup(channel, p)
        val detail = "${channel.name} · $times" + (if (job?.state == JobState.SCHEDULED) " · Scheduled" else if (catchup) " · on catch-up" else "")
        strip.addView(ui.column(ui.text(p.title, 28, 13, bold = true), ui.text(detail, 20, 10.5, Palette.MUTED).size(top = ui.px(8, 3)))
            .size(0, weight = 1f, left = ui.px(24, 10)))
        fun add(view: View) = strip.addView(view.size(WRAP, ui.px(64, 34), left = ui.px(20, 8)))
        if (p.end <= now) {
            if (catchup) {
                add(ui.button("Download", Icon.DOWNLOAD) { a.downloadCatchup(channel, p) })
                add(ui.button("Play from catch-up", Icon.EXTERNAL, primary = true) { a.playCatchup(channel, p.start, p.end) })
            }
        } else {
            add(when (job?.state) {
                JobState.SCHEDULED -> ui.button("Cancel recording", Icon.RECORD) { a.cancelJob(job) }
                JobState.RUNNING -> ui.button("Stop recording", Icon.STOP) { RecordService.send(a, RecordService.ACTION_STOP, job.id); strip.postDelayed({ a.render() }, 800) }
                else -> ui.button("Record", Icon.RECORD) { a.scheduleRecording(channel, p) }
            })
            add(ui.button("Open channel in player", Icon.EXTERNAL, primary = true) { a.watch(channel) })
        }
    }
}

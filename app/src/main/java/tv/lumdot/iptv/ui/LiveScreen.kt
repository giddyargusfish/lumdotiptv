package tv.lumdot.iptv.ui

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import tv.lumdot.iptv.*
import tv.lumdot.iptv.data.*

/** A RecyclerView of plain views built on bind. */
class Rows<T>(private val items: () -> List<T>, private val make: (T, Int) -> View) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    override fun getItemCount() = items().size
    override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
        val frame = FrameLayout(parent.context)
        frame.layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
        return object : RecyclerView.ViewHolder(frame) {}
    }
    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val frame = holder.itemView as FrameLayout
        frame.removeAllViews()
        frame.addView(make(items()[position], position))
    }
}

fun Ui.progress(fraction: Float, height: Int): View {
    val track = row()
    track.background = shape(0xff333d3b.toInt(), height)
    val done = View(context)
    done.background = shape(Palette.ACCENT, height)
    val f = fraction.coerceIn(0f, 1f)
    track.addView(done.size(0, height, f))
    track.addView(View(context).size(0, height, 1f - f))
    return track
}

class LiveScreen(private val a: MainActivity) {
    private val ui = a.ui
    private val p = a.app.profile

    private fun items() = Lists.search(Lists.sort(a.app.filtered(Kind.LIVE, a.filter), a.sort), a.query.orEmpty())

    fun build(): View {
        val screen = ui.column()
        var shown = items()
        val list = RecyclerView(a)
        list.layoutManager = LinearLayoutManager(a)
        list.itemAnimator = null
        var favorites = favoritesNow(shown)
        // The favourites strip, when there is one, is the first entry and scrolls away with the list.
        fun entries(): List<Any> = if (favorites.isEmpty()) shown else listOf<Any>(favorites) + shown
        var listed = entries()
        list.adapter = Rows({ listed }) { entry, i -> if (entry is Item) row(entry, i - (listed.size - shown.size)) else strip(favorites) }
        val header = a.header("Live TV", "${a.filter} · ${shown.size} channels", true) {
            val wasEmpty = shown.isEmpty()
            shown = items()
            favorites = favoritesNow(shown)
            listed = entries()
            if (wasEmpty != shown.isEmpty()) a.render("searchbox") else list.adapter?.notifyDataSetChanged()
        }
        screen.addView(header)
        if (a.app.catalog == null) {
            screen.addView(a.sourceState("Loading channels…").size(MATCH, 0, 1f))
            return screen
        }
        if (shown.isEmpty()) {
            screen.addView(a.emptyState("channel").size(MATCH, 0, 1f))
            return screen
        }
        // The panel sits beside the list, never over it.
        val body = ui.row(list.apply { tag = "content" }.size(0, MATCH, 1f))
        a.panel?.let { body.addView(channelPanel(it).size(ui.px(400, 270), MATCH, left = ui.px(18, 10))) }
        screen.addView(body.size(MATCH, 0, 1f))
        a.panel?.let { open -> shown.indexOfFirst { it.id == open.id }.takeIf { it > 2 }?.let { list.scrollToPosition(it + listed.size - shown.size) } }
        return screen
    }

    /** Favourite channels with something on right now. Only on the plain, unsearched list. */
    private fun favoritesNow(shown: List<Item>): List<Item> {
        val profile = p ?: return emptyList()
        if (a.filter != Filters.ALL || a.query != null) return emptyList()
        val favorites = a.app.store.favorites(profile.id, Kind.LIVE)
        return shown.asSequence().filter { it.id in favorites && programmes(it).first != null }.take(20).toList()
    }

    private fun strip(channels: List<Item>): View {
        val cards = ui.row()
        channels.forEach { item ->
            val now = programmes(item).first ?: return@forEach
            val card = ui.column(ui.text(item.name, 17, 10, Palette.MUTED),
                ui.text(now.title, 23, 13, bold = true).size(top = ui.px(6, 3)),
                ui.progress(fraction(now), ui.px(5, 3)).size(MATCH, top = ui.px(10, 6)),
                ui.text("until ${a.clock(now.end)}", 16, 9.5, Palette.MUTED).size(top = ui.px(6, 3)))
            card.background = ui.focusable(Palette.PANEL, ui.px(14, 10))
            card.setPadding(ui.px(20, 12), ui.px(12, 8), ui.px(20, 12), ui.px(12, 8))
            card.tag = "fav:${item.id}"
            ui.click(card) { a.panel = item; a.render("open") }
            card.setOnLongClickListener { a.holdMenu(card, item); true }
            cards.addView(card.size(ui.px(340, 180), right = ui.px(14, 8)))
        }
        val scroller = android.widget.HorizontalScrollView(a)
        scroller.isHorizontalScrollBarEnabled = false
        scroller.addView(cards)
        val column = ui.column(ui.text("Now on your favorites", 24, 13, bold = true).size(bottom = ui.px(10, 5)), scroller.size(MATCH))
        val wrap = ui.column(column.size(MATCH, bottom = ui.px(18, 10)))
        wrap.layoutParams = FrameLayout.LayoutParams(MATCH, WRAP)
        return wrap
    }

    private fun programmes(item: Item): Pair<Programme?, Programme?> {
        val now = System.currentTimeMillis()
        val all = a.app.nowNext[item.id].orEmpty()
        val current = all.firstOrNull { it.start <= now && it.end > now }
        return current to all.firstOrNull { it.start >= (current?.end ?: now) }
    }

    private fun fraction(x: Programme) = (System.currentTimeMillis() - x.start).toFloat() / (x.end - x.start)

    private fun row(item: Item, index: Int): View {
        val row = ui.row()
        row.background = ui.focusable(if (a.panel?.id == item.id) Palette.SELECTED else Palette.PANEL, ui.px(12, 10))
        row.setPadding(ui.px(20, 14), ui.px(14, 10), ui.px(20, 16), ui.px(14, 10))
        row.minimumHeight = ui.px(100, 62)
        if (ui.tv && a.panel == null) row.addView(ui.text("%02d".format(if (item.number > 0) item.number else index + 1), 22, 0, Palette.MUTED).size(ui.px(60, 0)))
        row.addView(ui.artwork(initials(item.name), a.app.logo(item), ui.px(62, 42), ui.px(62, 42), ui.px(12, 8), ui.px(22, 13), ImageView.ScaleType.FIT_CENTER))
        val title = ui.text(item.name, 22, 15, bold = true)
        val middle = ui.column(title.size())
        val (now, next) = programmes(item)
        if (now != null || next != null) {
            val line = android.text.SpannableStringBuilder()
            fun add(text: String, color: Int) {
                val at = line.length
                line.append(text)
                line.setSpan(android.text.style.ForegroundColorSpan(color), at, line.length, 0)
            }
            now?.let { add("Now ", Palette.ACCENT); add(it.title, Palette.TEXT) }
            next?.let { add((if (now != null) " · " else "") + "Next " + it.title, Palette.MUTED) }
            middle.addView(ui.text(line, 18.5, 12).size(top = ui.px(6, 4)))
            now?.let { middle.addView(ui.progress(fraction(it), ui.px(5, 3)).size(ui.px(520, 260), top = ui.px(6, 4))) }
        }
        row.addView(middle.size(0, weight = 1f, left = ui.px(20, 12)))
        val favorite = p != null && item.id in a.app.store.favorites(p.id, Kind.LIVE)
        // Lock beside the heart. Not inside Hidden, where every row is locked.
        if (a.app.isLocked(item) && a.filter != Filters.HIDDEN) {
            val lock = ui.icon(if (a.app.unlocked) Icon.UNLOCK else Icon.LOCK, 24, 16, Palette.MUTED)
            row.addView(lock.apply { layoutParams = android.widget.LinearLayout.LayoutParams(ui.px(24, 16), ui.px(24, 16)).apply { marginEnd = ui.px(26, 18) } })
        }
        row.addView(ui.icon(Icon.HEART, 28, 20, if (favorite) Palette.ACCENT else Palette.HEART_OFF, filled = favorite))
        row.tag = "item:${item.id}"
        // Selecting opens the panel; playback starts from there.
        ui.click(row) { a.panel = item; a.render("open") }
        row.setOnLongClickListener { a.holdMenu(row, item); true }
        val wrap = ui.column(row.size(MATCH, bottom = ui.px(8, 4)))
        wrap.layoutParams = FrameLayout.LayoutParams(MATCH, WRAP)
        return wrap
    }

    private fun channelPanel(item: Item): View {
        if (ui.tv) a.app.source?.readyPlaybackUrl(item, null)?.takeIf { it.isNotEmpty() }?.let { url ->
            a.app.players.get(tv.lumdot.iptv.play.External.intent(url, item.name))
        }
        val panel = ui.column()
        panel.setPadding(ui.px(30, 12), ui.px(30, 10), ui.px(30, 12), ui.px(24, 10))
        val (now, next) = programmes(item)
        val logo = ui.artwork(initials(item.name), a.app.logo(item), ui.px(110, 40), ui.px(110, 40), ui.px(16, 8), ui.px(36, 13), ImageView.ScaleType.FIT_CENTER)
        if (ui.tv) {
            panel.addView(logo)
            panel.addView(ui.text(item.name, 34, 0, serif = true, lines = 2).size(top = ui.px(20, 0)))
            now?.let {
                val time = a.clock(it.start)
                panel.addView(ui.text("NOW · $time", 15, 0, Palette.MUTED).apply { letterSpacing = 0.15f }.size(top = ui.px(20, 0)))
                panel.addView(ui.text(it.title, 26, 0, lines = 2).size(top = ui.px(6, 0)))
                panel.addView(ui.progress(fraction(it), ui.px(5, 0)).size(MATCH, top = ui.px(10, 0)))
            }
            next?.let { panel.addView(ui.text("Next: ${it.title}", 17, 0, Palette.MUTED).size(top = ui.px(14, 0))) }
        } else {
            val words = ui.column(ui.text(item.name, 0, 15, serif = true))
            now?.let { words.addView(ui.text("Now: ${it.title}", 0, 10.5, Palette.MUTED)) }
            next?.let { words.addView(ui.text("Next: ${it.title}", 0, 10.5, Palette.MUTED)) }
            val close = ui.button("", Icon.CLOSE) { a.onBackPressed() }
            close.background = ui.focusable(0)
            panel.addView(ui.row(logo, words.size(0, weight = 1f, left = ui.px(0, 10)), close.size(ui.px(0, 30), ui.px(0, 30))))
        }
        val gap = ui.px(10, 4)
        val height = ui.px(64, 36)
        fun add(view: View, top: Int = gap) = panel.addView(view.size(MATCH, height, top = top))
        val open = ui.button("Open in external player", Icon.EXTERNAL, primary = true) { a.watch(item) }
        open.tag = "open"
        add(open, ui.px(22, 6))
        val job = a.recording(item)
        if (job == null) add(ui.button("Record", Icon.RECORD) { a.recordNow(item) }.apply { tag = "record" })
        else {
            val status = "● Recording · ${(System.currentTimeMillis() - maxOf(job.start, job.created)) / 60_000} min · ${job.bytes / 1_000_000} MB"
            panel.addView(ui.text(status, 18, 11).size(top = ui.px(14, 6)), panel.childCount - 1)
            add(ui.button("Stop recording", Icon.STOP) { a.stopRecording(job) }.apply { tag = "record" })
        }
        if (item.archiveDays > 0) {
            if (now != null) add(ui.button("Start over", Icon.RESTART) { a.startOver(item, now) })
            add(ui.button("Catch-up", Icon.CLOCK) { a.openCatchup(item) })
        }
        // Offered only when there is some guide to choose from.
        if (p != null && !item.radio && (a.app.guide.listings(p.id, item.id).isNotEmpty() || a.app.guide.hasGuideChannels(p.id))) {
            add(ui.button("Change guide", Icon.GUIDE) { a.changeGuide(item) })
        }
        val favorite = p != null && item.id in a.app.store.favorites(p.id, Kind.LIVE)
        val heart = ui.button("Favorite", Icon.HEART, filled = favorite, iconColor = if (favorite) Palette.ACCENT else Palette.TEXT) { a.toggleFavorite(item) }
        heart.tag = "favorite"
        val locked = p != null && item.id in a.app.store.locked(p.id, Kind.LIVE)
        val lock = ui.button(if (locked) "Unlock" else "Lock", if (locked) Icon.UNLOCK else Icon.LOCK) { a.toggleLock(item) }
        lock.tag = "lock"
        add(ui.row(heart.size(0, height, 1f), lock.size(0, height, 1f, left = gap)))
        return ScrollView(a).apply {
            isFillViewport = true
            background = ui.shape(Palette.PANEL, ui.px(16, 12))
            addView(panel)
        }
    }
}

package tv.lumdot.iptv.ui

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import tv.lumdot.iptv.*
import tv.lumdot.iptv.data.*

/** Movies and Series: a poster grid. */
class PosterScreen(private val a: MainActivity) {
    private val ui = a.ui
    private val kind = a.tab.kind

    private fun items() = Lists.search(Lists.sort(a.app.filtered(kind, a.filter), a.sort), a.query.orEmpty())

    fun build(): View {
        val screen = ui.column()
        var shown = items()
        val columns = 5
        val width = a.resources.displayMetrics.widthPixels - ui.px(480, 209) - ui.px(40, 16)
        val cell = (width / columns - ui.px(16, 8)).coerceAtLeast(ui.px(24, 24))
        val grid = RecyclerView(a)
        grid.layoutManager = GridLayoutManager(a, columns)
        grid.itemAnimator = null
        grid.tag = "content"
        grid.clipToPadding = false
        grid.setPadding(ui.px(6, 3), ui.px(6, 3), 0, 0)
        grid.adapter = Rows({ shown }) { item, _ -> poster(item, cell) }
        val noun = if (kind == Kind.MOVIE) "movies" else "series"
        screen.addView(a.header(a.tab.label, "${a.filter} · ${shown.size} $noun", false) {
            val wasEmpty = shown.isEmpty()
            shown = items()
            if (wasEmpty != shown.isEmpty()) a.render("searchbox") else grid.adapter?.notifyDataSetChanged()
        })
        if (a.app.catalog == null) screen.addView(a.sourceState("Loading $noun…").size(MATCH, 0, 1f))
        else if (shown.isEmpty()) screen.addView(a.emptyState(if (kind == Kind.MOVIE) "movie" else "series").size(MATCH, 0, 1f))
        else screen.addView(grid.size(MATCH, 0, 1f))
        return screen
    }

    private fun poster(item: Item, width: Int): View {
        val p = a.app.profile?.id.orEmpty()
        val height = (width * 3 / 2 - ui.px(20, 10)).coerceAtLeast(1)
        val art = ui.artwork(item.name, item.logo, width, height, ui.px(14, 10), ui.px(22, 13), ImageView.ScaleType.CENTER_CROP, bottomTitle = true)
        if (item.id in a.app.store.favorites(p, kind)) {
            art.addView(ui.icon(Icon.HEART, 26, 16, Palette.ACCENT, filled = true).place(WRAP, WRAP, Gravity.TOP or Gravity.RIGHT, top = ui.px(10, 6), right = ui.px(10, 6)))
        }
        // Lock badge on the poster corner. Not inside Hidden.
        if (a.app.unlocked && a.filter != Filters.HIDDEN && a.app.isLocked(item)) {
            val badge = ui.icon(Icon.UNLOCK, 16, 10, Palette.TEXT)
            badge.background = ui.shape(0xd00c1110.toInt(), ui.px(20, 12))
            val pad = ui.px(6, 4)
            badge.setPadding(pad, pad, pad, pad)
            art.addView(badge.place(ui.px(30, 19), ui.px(30, 19), Gravity.TOP or Gravity.LEFT, top = ui.px(8, 5), left = ui.px(8, 5)))
        }
        val tile = ui.column(art, ui.text(listOf(item.name, item.year).filter { it.isNotEmpty() }.joinToString(" · "), 16, 10, Palette.MUTED).size(width, top = ui.px(8, 4)))
        tile.setPadding(ui.px(4, 2), ui.px(4, 2), ui.px(4, 2), ui.px(4, 2))
        tile.background = ui.focusable(0, ui.px(16, 12))
        tile.tag = "item:${item.id}"
        ui.click(tile) { a.show(Page.Detail(item)) }
        tile.setOnLongClickListener { a.holdMenu(tile, item); true }
        val wrap = LinearLayout(a)
        wrap.setPadding(0, 0, 0, ui.px(10, 6))
        wrap.addView(tile.size())
        wrap.layoutParams = FrameLayout.LayoutParams(MATCH, WRAP)
        return wrap
    }
}

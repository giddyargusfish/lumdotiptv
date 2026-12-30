package tv.lumdot.iptv.ui

import android.view.Gravity
import android.view.View
import android.widget.ScrollView
import tv.lumdot.iptv.*
import tv.lumdot.iptv.data.Kind

class HiddenCategoriesScreen(private val a: MainActivity) {
    private val ui = a.ui

    fun build(): View {
        val screen = ui.column()
        screen.setPadding(ui.px(60, 18), ui.px(36, 10), ui.px(60, 18), ui.px(10, 6))
        val back = ui.button("", Icon.BACK) { a.onBackPressed() }.apply { tag = "back" }
        screen.addView(ui.row(back.size(ui.px(60, 38), ui.px(60, 38)), ui.text("Hidden categories", 44, 22, serif = true).size(left = ui.px(20, 12)),
            ui.text("Select a category to hide or show it", 20, 11, Palette.MUTED).size(left = ui.px(20, 12))))
        val body = ui.column()
        val tabs = ui.row()
        listOf("Live TV" to Kind.LIVE, "Movies" to Kind.MOVIE, "Series" to Kind.SERIES).forEach { (label, kind) ->
            val b = ui.button(label, primary = a.hiddenKind == kind) { a.hiddenKind = kind; a.render("kind:$label") }
            b.tag = "kind:$label"
            tabs.addView(b.size(WRAP, ui.px(60, 36), right = ui.px(14, 8)))
        }
        body.addView(tabs.size(bottom = ui.px(18, 9)))
        val p = a.app.profile?.id.orEmpty()
        val hidden = a.app.store.hiddenCategories(p, a.hiddenKind)
        val names = a.app.catalog?.categories?.get(a.hiddenKind).orEmpty()
        if (names.isEmpty()) body.addView(ui.text("This source has no categories here", 22, 13, Palette.MUTED))
        names.chunked(2).forEachIndexed { line, pair ->
            val row = ui.row()
            pair.forEachIndexed { i, name ->
                val off = name in hidden
                val cell = ui.row(ui.text(name, 22, 12.5).size(0, weight = 1f), ui.text(if (off) "Hidden" else "Shown ✓", 20, 11.5, if (off) Palette.MUTED else Palette.ACCENT))
                cell.background = ui.focusable(Palette.PANEL, ui.px(12, 8))
                cell.setPadding(ui.px(22, 12), ui.px(16, 9), ui.px(22, 12), ui.px(16, 9))
                cell.tag = if (line == 0 && i == 0) "content" else "cat:$name"
                ui.click(cell) { a.app.store.toggleHidden(p, a.hiddenKind, name); a.render(cell.tag as String) }
                row.addView(cell.size(0, weight = 1f, left = if (i == 1) ui.px(10, 6) else 0))
            }
            if (pair.size == 1) row.addView(View(a).size(0, 1, 1f, left = ui.px(10, 6)))
            body.addView(row.size(MATCH, bottom = ui.px(10, 6)))
        }
        val width = minOf(ui.px(1200, 760), a.resources.displayMetrics.widthPixels - ui.px(120, 36))
        val center = ui.row(body.size(width))
        center.gravity = Gravity.CENTER_HORIZONTAL
        center.setPadding(0, ui.px(36, 12), 0, 0)
        screen.addView(ScrollView(a).apply { addView(center) }.size(MATCH, 0, 1f))
        return screen
    }
}

package tv.lumdot.iptv.ui

import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import tv.lumdot.iptv.*

/** Full page of circle tiles, one per source. */
class ProfilesScreen(private val a: MainActivity) {
    private val ui = a.ui

    fun build(): View {
        val screen = ui.frame()
        if (a.app.profile != null) {
            val back = ui.button(if (ui.tv) "Back" else "", Icon.BACK) { a.onBackPressed() }
            screen.addView(back.place(if (ui.tv) WRAP else ui.px(0, 42), ui.px(64, 42), left = ui.px(48, 16), top = ui.px(36, 16)))
        }
        val middle = ui.column()
        middle.gravity = Gravity.CENTER_HORIZONTAL
        middle.addView(ui.text("Profiles", 46, 26, serif = true).size())
        middle.addView(ui.text(if (a.app.store.profiles().isEmpty()) "Add your first profile to start watching" else "Choose which one to watch", 22, 13, Palette.MUTED).size(top = ui.px(16, 8)))
        val tiles = ui.row()
        tiles.gravity = Gravity.TOP
        val active = a.app.store.active()?.id
        a.app.store.profiles().forEach { p ->
            val circle = ui.text(p.name.take(1).uppercase(), 78, 40, serif = true)
            circle.gravity = Gravity.CENTER
            val tint = listOf(0xff24505a, 0xff6b4226, 0xff4b3560, 0xff3b5732).map { it.toInt() }[Math.floorMod(p.id.hashCode(), 4)]
            circle.background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR, intArrayOf(tint, darker(tint)))
                .apply { cornerRadius = ui.px(200, 100).toFloat() }
            val tile = tile(circle, p.name, p.type.label, if (p.id == active) "✓ In use" else "")
            tile.tag = if (p.id == active) "content" else "profile:${p.id}"
            ui.click(tile) {
                a.app.store.activeId = p.id
                a.filters.clear()
                a.page = Page.Home
                a.app.open(p)
                a.go(a.tab)
            }
            tile.setOnLongClickListener {
                ui.dropdown(tile, listOf(
                    MenuEntry("Edit", Icon.EDIT) { a.editProfile(p) },
                    MenuEntry("Remove", Icon.TRASH) { a.removeProfile(p) },
                    MenuEntry("Close", Icon.CLOSE) {},
                ))
                true
            }
            tiles.addView(tile.size(ui.px(230, 130), left = ui.px(20, 6), right = ui.px(20, 6)))
        }
        val plus = ui.text("+", 70, 40, Palette.ACCENT)
        plus.gravity = Gravity.CENTER
        plus.background = ui.shape(0, ui.px(200, 100), ui.px(4, 2), Palette.HEART_OFF, ui.px(10, 5))
        val add = tile(plus, "Add profile", "", "")
        add.tag = if (active == null) "content" else "add"
        ui.click(add) { a.editProfile(null) }
        tiles.addView(add.size(ui.px(230, 130), left = ui.px(20, 6), right = ui.px(20, 6)))
        middle.addView(HorizontalScrollView(a).apply { addView(tiles); isHorizontalScrollBarEnabled = false }.size(WRAP, top = ui.px(60, 24)))
        screen.addView(middle.place(MATCH, WRAP, Gravity.CENTER))
        val hint = ui.text(if (ui.tv) "Hold OK on a profile to edit or remove it" else "Press and hold a profile to edit or remove it", 18, 11, Palette.MUTED)
        if (a.app.store.profiles().isNotEmpty()) screen.addView(hint.place(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, bottom = ui.px(60, 18)))
        return screen
    }

    private fun tile(circle: View, name: String, type: String, status: String): LinearLayout {
        val box = ui.column()
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.background = ui.focusable(0, ui.px(24, 16))
        box.setPadding(0, ui.px(14, 6), 0, ui.px(14, 6))
        box.addView(circle.size(ui.px(190, 104), ui.px(190, 104)))
        box.addView(ui.text(name, 23, 13.5).size(top = ui.px(24, 10)))
        if (type.isNotEmpty()) box.addView(ui.text(type, 17, 11, Palette.MUTED).size(top = ui.px(8, 4)))
        if (status.isNotEmpty()) box.addView(ui.text(status, 17, 11, Palette.ACCENT).size(top = ui.px(8, 4)))
        return box
    }
}

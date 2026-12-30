package tv.lumdot.iptv.ui

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import tv.lumdot.iptv.*

private fun MainActivity.centered(vararg views: View): LinearLayout = ui.column(*views).apply { gravity = Gravity.CENTER }

/** While the source loads, or after it failed. */
fun MainActivity.sourceState(loadingText: String): View {
    val problem = app.error
    if (problem == null) {
        val spinner = ProgressBar(this)
        spinner.indeterminateTintList = android.content.res.ColorStateList.valueOf(Palette.ACCENT)
        return centered(spinner.size(ui.px(90, 44), ui.px(90, 44)), ui.text(loadingText, 23, 13).size(top = ui.px(20, 12)))
    }
    val retry = ui.button("Try again", primary = true) { app.open(app.profile, force = true) }.apply { tag = "content" }
    val profiles = ui.button("Profiles") { show(Page.Profiles) }
    return centered(
        ui.text("Couldn't load ${app.profile?.name.orEmpty()}", 32, 17, serif = true).size(),
        ui.text(problem, 22, 12.5, Palette.MUTED, lines = 3).apply { gravity = Gravity.CENTER }.size(top = ui.px(14, 8), bottom = ui.px(26, 14)),
        ui.row(retry.size(WRAP, ui.px(64, 40)), profiles.size(WRAP, ui.px(64, 40), left = ui.px(14, 8))).size(),
    )
}

fun MainActivity.emptyState(noun: String): View {
    val hold = if (ui.tv) "Hold OK" else "Press and hold"
    val one = if (noun == "series") "series" else "a $noun"
    val many = if (noun == "series") noun else noun + "s"
    val (title, hint) = when {
        !query.isNullOrBlank() -> "Nothing found" to "No $noun name here contains \"${query!!.trim()}\"."
        filter == Filters.FAVORITES -> "No favorites yet" to "$hold on $one to add it here."
        filter == Filters.WATCHED -> "Nothing watched yet" to "What you open in your player shows up here."
        filter == Filters.ADDED -> "Nothing new" to "This source doesn't say when items were added."
        else -> "Nothing here" to "This source lists no $many."
    }
    return centered(ui.text(title, 32, 17, serif = true).size(), ui.text(hint, 22, 12.5, Palette.MUTED, lines = 3).size(top = ui.px(14, 8)))
}

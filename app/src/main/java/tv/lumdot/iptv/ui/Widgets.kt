package tv.lumdot.iptv.ui

import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.PopupWindow

private val TINTS = listOf(0xff24505a, 0xff6b4226, 0xff3b5732, 0xff4b3560, 0xff2b5f5d, 0xff62272f, 0xff7c6529, 0xff3a5273).map { it.toInt() }

/** Initials or title on a tinted tile, replaced by artwork once it loads. */
fun Ui.artwork(initials: String, url: String, w: Int, h: Int, radius: Int, textSize: Int, fit: ImageView.ScaleType, bottomTitle: Boolean = false): FrameLayout {
    val tint = TINTS[Math.floorMod(initials.hashCode(), TINTS.size)]
    val box = frame()
    box.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(tint, darker(tint))).apply { cornerRadius = radius.toFloat() }
    val label = text(initials, 0, 0, bold = true, serif = bottomTitle, lines = 3)
    label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, textSize.toFloat())
    label.gravity = if (bottomTitle) Gravity.BOTTOM else Gravity.CENTER
    label.setPadding(w / 14, w / 14, w / 14, w / 14)
    box.addView(label.place())
    val image = ImageView(context)
    image.scaleType = fit
    box.addView(image.place())
    box.clipToOutline = true
    box.outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, radius.toFloat())
    }
    Images.load(image, url, w)
    box.layoutParams = android.widget.LinearLayout.LayoutParams(w, h)
    return box
}

fun initials(name: String) = name.split(' ', '-', '|', ':').filter { it.firstOrNull()?.isLetterOrDigit() == true }
    .take(2).joinToString("") { it.take(1) }.uppercase().ifEmpty { "TV" }

fun darker(color: Int) = Color.rgb(Color.red(color) * 45 / 100, Color.green(color) * 45 / 100, Color.blue(color) * 45 / 100)

data class MenuEntry(val label: String, val icon: Icon?, val selected: Boolean = false, val action: () -> Unit)

/** Small dropdown that opens right under its anchor. Back or a tap outside closes it. */
fun Ui.dropdown(anchor: View, entries: List<MenuEntry>, checkStyle: Boolean = false): PopupWindow {
    val list = column()
    list.background = shape(0xff161f1d.toInt(), px(12, 10), 1, 0xff2c3936.toInt())
    list.setPadding(px(8, 6), px(8, 6), px(8, 6), px(8, 6))
    val popup = PopupWindow(list, px(330, 180), WRAP, true)
    popup.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
    popup.elevation = px(20, 10).toFloat()
    var focus: View? = null
    entries.forEachIndexed { index, e ->
        // Sort lists mark the current choice; hold menus highlight where the remote starts.
        val strong = if (checkStyle) e.selected else index == 0
        val color = if (strong) Palette.ON_ACCENT else Palette.TEXT
        val row = row()
        row.background = focusable(if (strong) Palette.ACCENT else 0, px(10, 8))
        row.setPadding(px(16, 12), 0, px(16, 12), 0)
        if (e.icon != null) row.addView(icon(e.icon, 24, 16, color).size(right = px(14, 10)))
        row.addView(text((if (checkStyle && e.selected) "✓ " else "") + e.label, 22, 13, color, bold = strong))
        click(row) { popup.dismiss(); e.action() }
        list.addView(row.size(MATCH, px(58, 38), bottom = px(4, 2)))
        if (focus == null || e.selected) focus = row
    }
    popup.showAsDropDown(anchor, px(20, 10), px(4, 2))
    focus?.post { focus?.requestFocus() }
    return popup
}

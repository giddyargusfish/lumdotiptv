package tv.lumdot.iptv.ui

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.PathParser

object Palette {
    const val BG = 0xff0c1110.toInt()
    const val PANEL = 0xff121a18.toInt()
    const val SELECTED = 0xff1c2826.toInt()
    const val BUTTON = 0xff1d2927.toInt()
    const val ACCENT = 0xff8fe3c4.toInt()
    const val ON_ACCENT = 0xff08201a.toInt()
    const val TEXT = 0xffeef3f1.toInt()
    const val MUTED = 0xff9aa8a4.toInt()
    const val HEART_OFF = 0xff4a5a56.toInt()
    const val NOW = 0xffff6b6b.toInt()
}

enum class Icon(val path: String) {
    BACK("M15,5l-7,7l7,7"), SEARCH("M11,5a6,6 0,1 0,0.01 0M16,16l4,4"),
    TV("M5,8h14a2,2 0,0 1,2 2v8a2,2 0,0 1,-2 2h-14a2,2 0,0 1,-2 -2v-8a2,2 0,0 1,2 -2zM8,3l4,5l4,-5"),
    MOVIE("M5,4h14a2,2 0,0 1,2 2v12a2,2 0,0 1,-2 2h-14a2,2 0,0 1,-2 -2v-12a2,2 0,0 1,2 -2zM10,9l5,3l-5,3z"),
    SERIES("M5,7h10a2,2 0,0 1,2 2v10a2,2 0,0 1,-2 2h-10a2,2 0,0 1,-2 -2v-10a2,2 0,0 1,2 -2zM8,3h11a2,2 0,0 1,2 2v11"),
    DOWNLOAD("M12,4v11M7,10l5,5l5,-5M5,20h14"),
    SETTINGS("M4,8h10M18,8h2M4,16h2M10,16h10M16,6a2,2 0,1 0,0.01 0M8,14a2,2 0,1 0,0.01 0"),
    LOCK("M7,11h10a2,2 0,0 1,2 2v6a2,2 0,0 1,-2 2h-10a2,2 0,0 1,-2 -2v-6a2,2 0,0 1,2 -2zM8,11v-4a4,4 0,0 1,8 0v4"),
    CLOSE("M6,6l12,12M18,6l-12,12"),
    EXTERNAL("M14,4h6v6M20,4l-9,9M18,14v5a1,1 0,0 1,-1 1h-12a1,1 0,0 1,-1 -1v-12a1,1 0,0 1,1 -1h5"),
    SORT("M8,4v16M4,8l4,-4l4,4M16,20v-16M12,16l4,4l4,-4"),
    GUIDE("M6,5h12a2,2 0,0 1,2 2v11a2,2 0,0 1,-2 2h-12a2,2 0,0 1,-2 -2v-11a2,2 0,0 1,2 -2zM8,3v4M16,3v4M4,10h16M8,14h5M11,17h5"),
    HEART("M12,20c0,0 -8,-5 -8,-11a4.5,4.5 0,0 1,8 -2.5a4.5,4.5 0,0 1,8 2.5c0,6 -8,11 -8,11z"),
    STAR("M12,4l2.4,5l5.6,0.8l-4,3.9l1,5.5l-5,-2.6l-5,2.6l1,-5.5l-4,-3.9l5.6,-0.8z"),
    CHECK("M12,3a9,9 0,1 0,0.01 0M8,12l3,3l5,-5"),
    RECORD("M12,4a8,8 0,1 0,0.01 0"),
    STOP("M7,7h10v10h-10z"), PAUSE("M9,6v12M15,6v12"), PLAY("M8,5l11,7l-11,7z"),
    RESTART("M5,12a7,7 0,1 0,2.5 -5.4M7,3v4h4"),
    CLOCK("M12,4a8,8 0,1 0,0.01 0M12,8v4l3,2"),
    LIST("M9,6h11M9,12h11M9,18h11M4.5,6h0.01M4.5,12h0.01M4.5,18h0.01"),
    CALENDAR("M6,5h12a2,2 0,0 1,2 2v11a2,2 0,0 1,-2 2h-12a2,2 0,0 1,-2 -2v-11a2,2 0,0 1,2 -2zM4,10h16M8,3v4M16,3v4"),
    PLUS("M12,5v14M5,12h14"),
    UNLOCK("M7,11h10a2,2 0,0 1,2 2v6a2,2 0,0 1,-2 2h-10a2,2 0,0 1,-2 -2v-6a2,2 0,0 1,2 -2zM8,11v-4a4,4 0,0 1,7.5 -2"),
    EDIT("M4,20l4,-1l11,-11l-3,-3l-11,11z"),
    TRASH("M4,7h16M9,7v-3h6v3M6,7l1,13h10l1,-13"),
}

class IconDrawable(private val icon: Icon, color: Int, private val size: Int, filled: Boolean = false) : Drawable() {
    private val source = PathParser.createPathFromPathData(icon.path)
    private val drawn = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = if (filled) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = size * 1.8f / 24
    }
    init { setBounds(0, 0, size, size) }
    override fun draw(canvas: Canvas) {
        val m = Matrix()
        m.setScale(bounds.width() / 24f, bounds.height() / 24f)
        m.postTranslate(bounds.left.toFloat(), bounds.top.toFloat())
        source.transform(m, drawn)
        canvas.drawPath(drawn, paint)
        if (icon == Icon.RECORD) {
            // Solid centre.
            val style = paint.style
            paint.style = Paint.Style.FILL
            canvas.drawCircle(bounds.exactCenterX(), bounds.exactCenterY(), bounds.width() * 4f / 24, paint)
            paint.style = style
        }
    }
    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** TV is viewed from across the room, so the 1920-wide design is drawn this much larger. */
private const val TV_SCALE = 1.35f

/**
 * Sizes are written as (TV, phone): TV values in pixels of the 1920-wide design,
 * phone values in dp of the 915-wide design.
 */
class Ui(val context: Context) {
    val tv: Boolean = (context.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
        context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION ||
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
        !context.packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)

    /** One pixel of a 1920-wide screen, in device pixels. */
    private val screen: Float = context.resources.displayMetrics.let { maxOf(it.widthPixels, it.heightPixels) / 1920f }
    private val unit: Float = if (tv) screen * TV_SCALE else context.resources.displayMetrics.density

    /** Smallest text on TV: 12sp on a 1080p screen, readable from the sofa. */
    private val smallest = if (tv) 24 * screen else 0f

    fun textPx(tvSize: Number, phone: Number) = maxOf(px(tvSize, phone).toFloat(), smallest)

    fun px(tvSize: Number, phone: Number): Int = ((if (tv) tvSize else phone).toFloat() * unit).toInt()

    fun shape(color: Int, radius: Int, stroke: Int = 0, strokeColor: Int = Palette.ACCENT, dash: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
        if (stroke > 0) setStroke(stroke, strokeColor, dash.toFloat(), dash.toFloat())
    }

    /** Background with a clear accent border while focused. */
    fun focusable(color: Int, radius: Int = px(12, 8), pressed: Int = Palette.SELECTED) = StateListDrawable().apply {
        val ring = maxOf(2, px(4, 2))
        addState(intArrayOf(android.R.attr.state_focused), shape(if (color == 0) Palette.SELECTED else color, radius, ring,
            if (color == Palette.ACCENT) Palette.TEXT else Palette.ACCENT))
        addState(intArrayOf(android.R.attr.state_pressed), shape(if (color == Palette.ACCENT) color else pressed, radius))
        addState(intArrayOf(), shape(color, radius))
    }

    fun text(value: CharSequence, tvSize: Number, phone: Number, color: Int = Palette.TEXT, bold: Boolean = false, serif: Boolean = false, lines: Int = 1) =
        TextView(context).apply {
            text = value
            setTextSize(TypedValue.COMPLEX_UNIT_PX, textPx(tvSize, phone))
            setTextColor(color)
            typeface = Typeface.create(if (serif) Typeface.SERIF else Typeface.DEFAULT, if (bold || serif) Typeface.BOLD else Typeface.NORMAL)
            includeFontPadding = false
            if (lines > 0) { maxLines = lines; ellipsize = TextUtils.TruncateAt.END }
        }

    fun row(vararg children: View) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        children.forEach { addView(it) }
    }

    fun column(vararg children: View) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        children.forEach { addView(it) }
    }

    fun frame() = FrameLayout(context)

    fun icon(icon: Icon, tvSize: Number, phone: Number, color: Int = Palette.TEXT, filled: Boolean = false) = ImageView(context).apply {
        setImageDrawable(IconDrawable(icon, color, px(tvSize, phone), filled))
    }

    fun click(view: View, action: () -> Unit) {
        view.isFocusable = true
        view.isClickable = true
        view.setOnClickListener { action() }
    }

    /** Text button with an optional icon; an empty label gives a square icon button. */
    fun button(label: String, icon: Icon? = null, primary: Boolean = false, filled: Boolean = false, iconColor: Int? = null, action: () -> Unit): LinearLayout {
        val color = if (primary) Palette.ON_ACCENT else Palette.TEXT
        val b = row()
        b.gravity = Gravity.CENTER
        b.background = focusable(if (primary) Palette.ACCENT else Palette.BUTTON)
        b.minimumHeight = px(64, if (label.isEmpty()) 46 else 36)
        b.minimumWidth = px(68, 46)
        b.setPadding(px(24, 14), px(8, 4), px(24, 14), px(8, 4))
        if (label.isEmpty()) b.setPadding(0, 0, 0, 0)
        if (icon != null) b.addView(icon(icon, 28, if (label.isEmpty()) 22 else 16, iconColor ?: color, filled))
        if (label.isNotEmpty()) b.addView(text(label, 23, 13, color, bold = primary).apply { if (icon != null) setPadding(px(12, 8), 0, 0, 0) })
        click(b, action)
        return b
    }

    fun space(w: Int = 0, h: Int = 0) = View(context).apply { layoutParams = LinearLayout.LayoutParams(w, h) }
    fun flex() = View(context).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }
}

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun <T : View> T.size(w: Int = WRAP, h: Int = WRAP, weight: Float = 0f, left: Int = 0, top: Int = 0, right: Int = 0, bottom: Int = 0): T {
    layoutParams = LinearLayout.LayoutParams(w, h, weight).apply { setMargins(left, top, right, bottom) }
    return this
}

fun <T : View> T.place(w: Int = MATCH, h: Int = MATCH, gravity: Int = Gravity.TOP or Gravity.LEFT, left: Int = 0, top: Int = 0, right: Int = 0, bottom: Int = 0): T {
    layoutParams = FrameLayout.LayoutParams(w, h, gravity).apply { setMargins(left, top, right, bottom) }
    return this
}

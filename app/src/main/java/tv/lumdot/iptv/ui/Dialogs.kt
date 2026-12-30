package tv.lumdot.iptv.ui

import tv.lumdot.iptv.play.External
import android.widget.ImageView
import android.content.Intent
import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import tv.lumdot.iptv.MainActivity

/** A text field in the app's style. */
fun Ui.field(value: String, hint: String = "", tag: String, password: Boolean = false, lines: Int = 1, onChange: (String) -> Unit): EditText {
    val input = EditText(context)
    input.setText(value)
    input.setSelection(input.text.length)
    input.hint = hint
    input.tag = tag
    input.setHintTextColor(Palette.MUTED)
    input.setTextColor(Palette.TEXT)
    input.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(22, 13).toFloat())
    input.inputType = InputType.TYPE_CLASS_TEXT or
        (if (password) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) or
        (if (lines > 1) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
    if (lines > 1) { input.minLines = lines; input.maxLines = lines; input.gravity = Gravity.TOP }
    input.imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI or
        (if (lines > 1) 0 else android.view.inputmethod.EditorInfo.IME_ACTION_DONE)
    val states = android.graphics.drawable.StateListDrawable()
    states.addState(intArrayOf(android.R.attr.state_focused), shape(Palette.BG, px(10, 8), px(4, 2)))
    states.addState(intArrayOf(), shape(Palette.BG, px(10, 8), px(2, 1), 0xff33423e.toInt()))
    input.background = states
    input.setPadding(px(20, 12), px(14, 8), px(20, 12), px(14, 8))
    input.addTextChangedListener(object : TextWatcher {
        override fun afterTextChanged(s: Editable) = onChange(s.toString())
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    })
    return input
}

/** Centered card over a dimmed screen. */
fun MainActivity.dialog(width: Int, content: LinearLayout): Dialog {
    val d = Dialog(this)
    d.requestWindowFeature(Window.FEATURE_NO_TITLE)
    content.background = ui.shape(0xff161f1d.toInt(), ui.px(18, 14))
    content.setPadding(ui.px(36, 20), ui.px(30, 14), ui.px(36, 20), ui.px(30, 14))
    d.setContentView(content)
    d.window!!.apply {
        setBackgroundDrawable(ColorDrawable(0))
        setLayout(minOf(width, resources.displayMetrics.widthPixels - ui.px(60, 20)), WindowManager.LayoutParams.WRAP_CONTENT)
        addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        setDimAmount(0.8f)
        setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
    }
    d.show()
    return d
}

private fun MainActivity.buttonRow(vararg buttons: View) = ui.row(ui.flex()).apply {
    buttons.forEach { addView(it.size(WRAP, ui.px(64, 38), left = ui.px(14, 8))) }
}

fun MainActivity.confirm(title: String, text: String, yes: String, action: () -> Unit) {
    val content = ui.column(ui.text(title, 31, 17, serif = true, lines = 2), ui.text(text, 22, 12.5, Palette.MUTED, lines = 5).size(top = ui.px(14, 8)))
    lateinit var d: Dialog
    val cancel = ui.button("Cancel") { d.dismiss() }
    content.addView(buttonRow(cancel, ui.button(yes, primary = true) { d.dismiss(); action() }).size(MATCH, top = ui.px(28, 14)))
    d = dialog(ui.px(820, 430), content)
    cancel.requestFocus()
}

fun MainActivity.noPlayer() {
    val content = ui.column(ui.text("No video player found", 31, 17, serif = true),
        ui.text("LumdotIPTV opens everything in a separate video player. Install one, then try again.", 22, 12.5, Palette.MUTED, lines = 4).size(top = ui.px(14, 8)))
    lateinit var d: Dialog
    val ok = ui.button("OK", primary = true) { d.dismiss() }
    content.addView(buttonRow(ok).size(MATCH, top = ui.px(28, 14)))
    d = dialog(ui.px(820, 430), content)
    ok.requestFocus()
}

/** Keypad for a 4-digit PIN. [entered] returns an error to show, or null to close. */
fun MainActivity.pinDialog(title: String, subtitle: String, firstError: String = "", entered: (String) -> String?) {
    var pin = ""
    lateinit var d: Dialog
    val dots = ui.row()
    dots.gravity = Gravity.CENTER
    val error = ui.text(firstError, 20, 12, 0xffff8f8f.toInt(), lines = 2).apply { gravity = Gravity.CENTER }
    fun draw() {
        dots.removeAllViews()
        for (i in 0 until 4) {
            val dot = View(this)
            dot.background = ui.shape(if (i < pin.length) Palette.ACCENT else 0xff33423e.toInt(), ui.px(20, 10))
            dots.addView(dot.size(ui.px(18, 10), ui.px(18, 10), left = ui.px(9, 5), right = ui.px(9, 5)))
        }
    }
    fun submit() {
        if (pin.length < 4) return
        val problem = entered(pin)
        if (problem == null) d.dismiss() else { pin = ""; error.text = problem; draw() }
    }
    fun press(key: String) {
        error.text = ""
        when (key) {
            "⌫" -> pin = pin.dropLast(1)
            "✓" -> submit()
            else -> if (pin.length < 4) pin += key
        }
        draw()
        if (pin.length == 4) submit()
    }
    var five: View? = null
    val pad = ui.column()
    listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", "✓")).forEach { keys ->
        val line = ui.row()
        keys.forEach { key ->
            val b = ui.button(key) { press(key) }
            b.minimumHeight = 0
            if (key == "5") five = b
            line.addView(b.size(ui.px(118, 56), ui.px(84, 40), left = ui.px(5, 3), right = ui.px(5, 3)))
        }
        pad.addView(line.size(WRAP, top = ui.px(10, 6)))
    }
    val info = ui.column(
        ui.text(title, 32, 17, serif = true).apply { gravity = Gravity.CENTER },
        ui.text(subtitle, 22, 12, Palette.MUTED, lines = 2).apply { gravity = Gravity.CENTER }.size(MATCH, top = ui.px(12, 8)),
        dots.size(MATCH, top = ui.px(22, 14)), error.size(MATCH, top = ui.px(14, 10)),
    )
    val content = if (ui.tv) ui.column(info.size(MATCH), pad.size(WRAP)) else ui.row(info.size(0, weight = 1f, right = ui.px(0, 16)), pad.size(WRAP))
    content.gravity = if (ui.tv) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
    draw()
    d = dialog(ui.px(560, 500), content)
    d.setOnKeyListener { _, code, event ->
        val digit = code - KeyEvent.KEYCODE_0
        if (event.action == KeyEvent.ACTION_DOWN && digit in 0..9) { press(digit.toString()); true } else false
    }
    five?.requestFocus()
}

data class Choice(val title: String, val detail: String, val current: Boolean, val pick: () -> Unit)

/** A searchable list in a dialog. */
fun MainActivity.picker(title: String, hint: String, width: Int, choices: (String) -> List<Choice>) {
    lateinit var d: Dialog
    val list = ui.column()
    fun fill(query: String) {
        list.removeAllViews()
        choices(query).forEach { c ->
            val words = ui.column(ui.text(c.title, 22, 12.5, bold = c.detail.isNotEmpty()))
            if (c.detail.isNotEmpty()) words.addView(ui.text(c.detail, 18, 10.5, Palette.MUTED).size(top = ui.px(6, 3)))
            val row = ui.row(words.size(0, weight = 1f))
            if (c.current) row.addView(ui.text("✓", 22, 13, Palette.ACCENT))
            row.background = ui.focusable(Palette.PANEL, ui.px(10, 8))
            row.setPadding(ui.px(20, 12), ui.px(12, 7), ui.px(20, 12), ui.px(12, 7))
            ui.click(row) { d.dismiss(); c.pick() }
            list.addView(row.size(MATCH, bottom = ui.px(8, 4)))
        }
    }
    val content = ui.column(ui.text(title, 31, 17, serif = true))
    content.addView(ui.field("", hint, "pickersearch") { fill(it) }.size(MATCH, top = ui.px(16, 8), bottom = ui.px(12, 8)))
    val height = (resources.displayMetrics.heightPixels * if (ui.tv) 0.5f else 0.42f).toInt()
    content.addView(ScrollView(this).apply { addView(list) }.size(MATCH, height))
    content.addView(buttonRow(ui.button("Cancel") { d.dismiss() }).size(MATCH, top = ui.px(14, 8)))
    fill("")
    d = dialog(width, content)
    list.getChildAt(0)?.requestFocus()
}

/**
 * Hands [intent] to a video player. On TV the installed players are always listed, since the system
 * may otherwise open one by itself without asking. Phones use Android's own hand-off.
 */
fun MainActivity.openInPlayer(intent: Intent, opened: () -> Unit = {}) {
    fun launch(chosen: Intent) { if (External.start(this, chosen)) opened() else noPlayer() }
    if (!ui.tv) return launch(intent)
    val request = ++playerRequest
    val source = app.source
    val currentTab = tab
    val currentPage = page
    val currentPanel = panel
    fun isCurrent() = request == playerRequest && source === app.source && tab == currentTab && page == currentPage &&
        panel == currentPanel && !isFinishing && !isDestroyed
    app.players.get(intent) { players ->
        if (isCurrent()) showPlayers(intent, players, opened, ::isCurrent)
    }
}

private fun MainActivity.showPlayers(intent: Intent, players: List<External.Player>, opened: () -> Unit, isCurrent: () -> Boolean) {
    if (players.isEmpty()) return noPlayer()
    val content = ui.column(ui.text("Open with", 31, 17, serif = true))
    val list = ui.column()
    lateinit var d: Dialog
    var first: View? = null
    for (player in players) {
        val icon = ImageView(this).apply { setImageDrawable(player.icon?.newDrawable(resources)) }
        val row = ui.row(icon.size(ui.px(48, 32), ui.px(48, 32)),
            ui.text(player.label, 24, 14).size(left = ui.px(20, 12)))
        row.setPadding(ui.px(20, 12), ui.px(14, 8), ui.px(20, 12), ui.px(14, 8))
        row.background = ui.focusable(Palette.BUTTON)
        row.tag = "player:${player.activity.packageName}"
        ui.click(row) {
            d.dismiss()
            if (!isCurrent()) return@click
            if (External.startChosen(this, intent, player.activity)) opened()
            else message("Could not open the selected player")
        }
        list.addView(row.size(MATCH, bottom = ui.px(10, 6)))
        if (first == null) first = row
    }
    val scroll = ScrollView(this).apply { addView(list) }
    val height = (resources.displayMetrics.heightPixels * 0.55f).toInt()
    // Short lists take only the room they need.
    content.addView(scroll.size(MATCH, if (players.size > 4) height else WRAP, top = ui.px(22, 12)))
    content.addView(buttonRow(ui.button("Cancel") { d.dismiss() }).size(MATCH, top = ui.px(14, 8)))
    d = dialog(ui.px(720, 430), content)
    first?.requestFocus()
}

/** A missing file or unavailable storage path should not take down the screen. */
fun MainActivity.playSavedFile(path: String, title: String) {
    val file = java.io.File(path)
    if (!file.isFile || file.length() == 0L) { message("There is no playable file for this download"); return }
    val intent = runCatching { External.fileIntent(this, file, title) }.getOrNull()
    if (intent == null) message("Couldn't open the saved file") else openInPlayer(intent)
}

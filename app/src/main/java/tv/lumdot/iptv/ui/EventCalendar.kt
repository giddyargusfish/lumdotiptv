package tv.lumdot.iptv.ui

import android.view.Gravity
import android.widget.LinearLayout
import tv.lumdot.iptv.*
import java.util.Calendar

/** The month beside the Events list: how many events each day has, and which day the list shows. */
class EventCalendar(private val a: MainActivity) {
    private val ui = a.ui

    private fun calendar(time: Long) = Calendar.getInstance(a.timeZone()).apply { timeInMillis = time }

    private fun dayKey(time: Long) = a.format("yyyyMMdd", time)

    private fun picked() = if (a.eventsDay == 0L) System.currentTimeMillis() else a.eventsDay

    /** The events of the picked day. What is on now counts as today's. */
    fun onDay(all: List<EventFound>): List<EventFound> {
        val day = dayKey(picked())
        val now = System.currentTimeMillis()
        return all.filter { it.start != 0L && dayKey(maxOf(it.start, now)) == day }.sortedBy { it.start }
    }

    fun fill(into: LinearLayout, all: List<EventFound>, redraw: (String) -> Unit) {
        val focused = into.findFocus()?.tag
        into.removeAllViews()
        val now = System.currentTimeMillis()
        val counts = all.filter { it.start != 0L }.groupingBy { dayKey(maxOf(it.start, now)) }.eachCount()
        val month = calendar(now).apply { set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 12); add(Calendar.MONTH, a.eventsMonth) }
        fun turn(by: Int, tagged: String, label: String) = ui.button(label) {
            a.eventsMonth += by
            a.eventsDay = if (a.eventsMonth == 0) 0L else calendar(month.timeInMillis).apply { add(Calendar.MONTH, by) }.timeInMillis
            redraw(tagged)
        }.apply { tag = tagged; contentDescription = if (by < 0) "Previous month" else "Next month" }
        into.addView(ui.row(turn(-1, "month-back", "‹").size(ui.px(68, 40), ui.px(52, 32)),
            ui.text(a.format("MMMM yyyy", month.timeInMillis), 26, 14, bold = true).apply { gravity = Gravity.CENTER }.size(0, weight = 1f),
            turn(1, "month-next", "›").size(ui.px(68, 40), ui.px(52, 32))).size(MATCH, bottom = ui.px(10, 4)))

        val first = month.firstDayOfWeek
        val names = ui.row()
        val label = calendar(month.timeInMillis)
        label.set(Calendar.DAY_OF_WEEK, first)
        repeat(7) {
            names.addView(ui.text(a.format("EEE", label.timeInMillis), 18, 10, Palette.MUTED).apply { gravity = Gravity.CENTER }.size(0, weight = 1f))
            label.add(Calendar.DAY_OF_MONTH, 1)
        }
        into.addView(names.size(MATCH, bottom = ui.px(6, 2)))

        val blanks = (month.get(Calendar.DAY_OF_WEEK) - first + 7) % 7
        val length = month.getActualMaximum(Calendar.DAY_OF_MONTH)
        val chosen = dayKey(picked())
        var row = ui.row()
        for (cell in 0 until (blanks + length + 6) / 7 * 7) {
            if (cell % 7 == 0) { row = ui.row(); into.addView(row.size(MATCH, 0, 1f)) }
            val number = cell - blanks + 1
            if (number < 1 || number > length) { row.addView(ui.space().size(0, MATCH, 1f)); continue }
            val day = calendar(month.timeInMillis).apply { set(Calendar.DAY_OF_MONTH, number) }.timeInMillis
            val key = dayKey(day)
            val count = counts[key] ?: 0
            val selected = key == chosen
            val box = ui.column()
            box.gravity = Gravity.CENTER
            box.background = ui.focusable(if (selected) Palette.ACCENT else if (count > 0) Palette.PANEL else 0, ui.px(10, 6))
            val color = if (selected) Palette.ON_ACCENT else if (key < dayKey(now)) Palette.MUTED else Palette.TEXT
            box.addView(ui.text("$number", 22, 12, color, bold = selected || key == dayKey(now)).apply { gravity = Gravity.CENTER })
            if (count > 0) box.addView(ui.text("$count", 16, 9, if (selected) Palette.ON_ACCENT else Palette.ACCENT).apply { gravity = Gravity.CENTER })
            box.tag = "day:$number"
            box.contentDescription = a.format("d MMMM", day) + if (count > 0) ", $count events" else ""
            ui.click(box) { a.eventsDay = day; redraw("day:$number") }
            row.addView(box.size(0, MATCH, 1f, left = ui.px(3, 2), top = ui.px(3, 2)))
        }
        if (focused != null) into.post { into.findViewWithTag<android.view.View>(focused)?.requestFocus() }
    }
}

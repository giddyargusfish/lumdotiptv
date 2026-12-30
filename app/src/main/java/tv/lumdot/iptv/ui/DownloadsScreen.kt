package tv.lumdot.iptv.ui

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import tv.lumdot.iptv.*
import tv.lumdot.iptv.data.*
import tv.lumdot.iptv.play.External
import tv.lumdot.iptv.record.*
import java.io.File
import java.util.Locale

class DownloadsScreen(private val a: MainActivity) {
    private val ui = a.ui

    private fun items(): List<Job> {
        val kind = when (a.filters[Tab.DOWNLOADS]) { "Live TV" -> Kind.LIVE; "Movies" -> Kind.MOVIE; "Series" -> Kind.SERIES; else -> null }
        val q = a.query.orEmpty().trim()
        val list = a.app.jobs.all().filter { (kind == null || it.kind == kind) && (q.isEmpty() || it.title.contains(q, true) || it.detail.contains(q, true)) }
        return when (a.sort) {
            Sort.DEFAULT -> list
            Sort.NEWEST -> list.sortedByDescending { it.created }
            Sort.OLDEST -> list.sortedBy { it.created }
            Sort.AZ -> list.sortedBy { it.title.lowercase() }
            Sort.ZA -> list.sortedByDescending { it.title.lowercase() }
        }
    }

    fun build(): View {
        val screen = ui.column()
        var shown = items()
        val list = RecyclerView(a)
        list.layoutManager = LinearLayoutManager(a)
        list.itemAnimator = null
        list.tag = "content"
        list.adapter = Rows({ shown }) { job, _ -> row(job) }
        screen.addView(a.header("Downloads", "${a.filters[Tab.DOWNLOADS] ?: "All"} · ${shown.size} items", false) {
            shown = items()
            list.adapter?.notifyDataSetChanged()
        })
        if (shown.isEmpty() && a.query.isNullOrBlank()) {
            val none = ui.text("Nothing downloaded or recorded yet", 23, 13, Palette.MUTED)
            none.gravity = Gravity.CENTER
            screen.addView(none.size(MATCH, 0, 1f))
        } else screen.addView(list.size(MATCH, 0, 1f))
        // Keep progress and elapsed time current while this screen is up.
        val tick = object : Runnable {
            override fun run() {
                if (!list.isAttachedToWindow) return
                if (shown.any { it.state == JobState.RUNNING }) {
                    val focused = list.focusedChild?.let { list.getChildAdapterPosition(it) }
                    shown = items()
                    list.adapter?.notifyDataSetChanged()
                    if (focused != null) list.post { list.findViewHolderForAdapterPosition(focused)?.itemView?.requestFocus() }
                }
                list.postDelayed(this, 3000)
            }
        }
        list.postDelayed(tick, 3000)
        return screen
    }

    private fun size(bytes: Long) = if (bytes >= 1_000_000_000) String.format(Locale.US, "%.1f GB", bytes / 1e9) else "${bytes / 1_000_000} MB"

    private fun describe(j: Job): String = when {
        j.error.isNotEmpty() -> listOf(j.detail, j.error).filter { it.isNotEmpty() }.joinToString(" · ")
        j.type == JobType.RECORDING && j.state == JobState.RUNNING ->
            "● Recording · ${j.detail} · ${(System.currentTimeMillis() - maxOf(j.start, j.created)) / 60_000} min · ${size(j.bytes)}"
        j.state == JobState.SCHEDULED -> "◷ Scheduled · ${j.detail} · ${day(j.start)} ${a.clock(j.start)} – ${a.clock(j.end)}"
        j.type == JobType.RECORDING -> "Recording · ${j.detail} · ${a.format("MMM d", j.created)} · ${size(j.bytes)}"
        else -> {
            val type = when (j.type) { JobType.MOVIE -> "Movie"; JobType.EPISODE -> "Episode ${j.detail}"; else -> "Catch-up · ${j.detail}" }
            when (j.state) {
                JobState.DONE -> "$type · ${size(j.bytes)}" + if (j.type == JobType.MOVIE) " · Downloaded" else ""
                else -> "$type · ${if (j.state == JobState.PAUSED) "Paused" else "Downloading"} · " +
                    if (j.total > 0) "${j.bytes * 100 / j.total}%" else size(j.bytes)
            }
        }
    }

    private fun day(time: Long) = if (a.format("yyyyMMdd", time) == a.format("yyyyMMdd", System.currentTimeMillis())) "Today" else a.format("EEE d", time)

    private fun deleteMenu(anchor: View, j: Job) {
        val what = when (j.type) { JobType.RECORDING -> "recording"; JobType.MOVIE -> "movie"; JobType.EPISODE -> "episode"; else -> "download" }
        ui.dropdown(anchor, listOf(
            MenuEntry("Delete", Icon.TRASH) {
                val size = if (j.bytes > 0) " (${size(j.bytes)})" else ""
                a.confirm("Delete this $what?", "\"${j.title}\"$size will be removed from this device. This can't be undone.", "Delete") {
                    if (j.state == JobState.RUNNING) RecordService.send(a, RecordService.ACTION_STOP, j.id)
                    a.cancelJob(j)
                }
            },
            MenuEntry("Close", Icon.CLOSE) {},
        ))
    }

    private fun row(j: Job): View {
        val row = ui.row()
        row.background = ui.shape(Palette.PANEL, ui.px(12, 10))
        row.setPadding(ui.px(20, 12), ui.px(16, 8), ui.px(20, 12), ui.px(16, 8))
        row.addView(ui.artwork(initials(j.title), "", ui.px(56, 34), ui.px(78, 46), ui.px(10, 8), ui.px(18, 11), ImageView.ScaleType.CENTER_CROP))
        val words = ui.column(ui.text(j.title, 24, 13.5, bold = true), ui.text(describe(j), 18, 11, Palette.MUTED).size(top = ui.px(8, 4)))
        if ((j.state == JobState.RUNNING || j.state == JobState.PAUSED) && j.total > 0) {
            words.addView(ui.progress(j.bytes.toFloat() / j.total, ui.px(5, 3)).size(ui.px(390, 220), top = ui.px(10, 6)))
        }
        row.addView(words.size(0, weight = 1f, left = ui.px(24, 14)))
        fun refresh() = row.postDelayed({ a.render() }, 700)
        val button = when {
            j.state == JobState.SCHEDULED -> ui.button("Cancel", Icon.CLOSE) { a.cancelJob(j) }
            j.state == JobState.RUNNING && j.type == JobType.RECORDING ->
                ui.button("Stop", Icon.STOP, primary = true) { RecordService.send(a, RecordService.ACTION_STOP, j.id); refresh() }
            j.state == JobState.RUNNING -> ui.button("Pause", Icon.PAUSE) { RecordService.send(a, RecordService.ACTION_STOP, j.id); refresh() }
            j.state == JobState.PAUSED -> ui.button("Resume", Icon.PLAY) { RecordService.send(a, RecordService.ACTION_START, j.id); refresh() }
            else -> ui.button("Open", Icon.EXTERNAL) {
                a.playSavedFile(j.file, j.title)
            }
        }
        button.tag = "job:${j.id}"
        button.setPadding(ui.px(12, 6), 0, ui.px(12, 6), 0)
        button.setOnLongClickListener { deleteMenu(button, j); true }
        row.setOnLongClickListener { deleteMenu(button, j); true }
        row.addView(button.size(ui.px(180, 116), ui.px(60, 38)))
        val wrap = ui.column(row.size(MATCH, bottom = ui.px(10, 6)))
        wrap.layoutParams = FrameLayout.LayoutParams(MATCH, WRAP)
        return wrap
    }
}

package tv.lumdot.iptv.ui

import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import tv.lumdot.iptv.*
import tv.lumdot.iptv.data.*
import tv.lumdot.iptv.play.External
import tv.lumdot.iptv.record.JobState
import tv.lumdot.iptv.source.Tmdb
import java.io.File

/** Movie page and series page. */
class DetailScreen(private val a: MainActivity, private val item: Item) {
    private val ui = a.ui

    private object Cache {
        val info = HashMap<String, Info>()
        val episodes = HashMap<String, List<Episode>>()
        var season = HashMap<String, Int>()
        val asked = HashSet<String>()
    }

    private val key = "${a.app.profile?.id}:${item.kind}:${item.id}:${a.app.store.tmdbKey.hashCode()}"
    private val info get() = Cache.info[key] ?: Info(rating = item.rating, year = item.year, genre = item.group)

    private fun fetch() {
        val s = a.app.source ?: return
        if (!Cache.asked.add(key)) return
        a.app.background({
            var info = runCatching { s.info(item) }.getOrElse { Info(rating = item.rating, year = item.year, genre = item.group) }
            val tmdb = a.app.store.tmdbKey
            if (tmdb.isNotEmpty()) info = runCatching { Tmdb(tmdb).info(item, info) }.getOrDefault(info)
            info to if (item.kind == Kind.SERIES) s.episodes(item) else emptyList()
        }) { r ->
            r.onSuccess { Cache.info[key] = it.first; Cache.episodes[key] = it.second; if (a.app.source === s && a.page == Page.Detail(item)) a.render() }
                .onFailure { Cache.asked.remove(key); a.message(it.message ?: "Couldn't load the details") }
        }
    }

    fun build(): View {
        fetch()
        return if (item.kind == Kind.MOVIE) movie() else series()
    }

    private fun back() = ui.button("", Icon.BACK) { a.onBackPressed() }.apply { tag = "back" }
    private fun facts(i: Info) = listOf(if (i.rating.isNotEmpty() && i.rating != "0") "★ ${i.rating}" else "", i.year, i.genre, if (item.kind == Kind.MOVIE) i.duration else "")
        .filter { it.isNotEmpty() }.joinToString(" · ")

    private val profile get() = a.app.profile?.id.orEmpty()

    private fun favoriteButton(label: String): LinearLayout {
        val on = item.id in a.app.store.favorites(profile, item.kind)
        return ui.button(label, Icon.HEART, filled = on, iconColor = if (on) Palette.ACCENT else Palette.TEXT) { a.toggleFavorite(item) }.apply { tag = "favorite" }
    }

    private fun lockButton(label: String): LinearLayout {
        val locked = item.id in a.app.store.locked(profile, item.kind)
        val words = if (locked && label.isNotEmpty()) "Unlock" else label
        return ui.button(words, if (locked) Icon.UNLOCK else Icon.LOCK) { a.toggleLock(item) }.apply { tag = "lock" }
    }

    private fun movie(): View {
        val i = info
        val screen = ui.column()
        screen.addView(back().size(ui.px(60, 40), ui.px(60, 40), bottom = ui.px(30, 10)))
        val art = ui.artwork(item.name, i.poster.ifEmpty { item.logo }, ui.px(270, 130), ui.px(400, 195), ui.px(14, 10), ui.px(34, 16), ImageView.ScaleType.CENTER_CROP, bottomTitle = true)
        val words = ui.column(ui.text(item.name, 62, 26, serif = true, lines = 2))
        words.addView(ui.text(facts(i), 20, 12, Palette.MUTED).size(top = ui.px(16, 8)))
        words.addView(ui.text(i.plot, 24, 13, lines = 6).size(top = ui.px(22, 10)))
        if (i.cast.isNotEmpty()) words.addView(ui.text("Cast: ${i.cast}", 20, 12, Palette.MUTED, lines = 2).size(top = ui.px(22, 10)))
        if (i.fromTmdb) words.addView(ui.text("Info from TMDB", 16, 10.5, Palette.MUTED).size(top = ui.px(6, 4)))
        screen.addView(ui.row(art, words.size(0, weight = 1f, left = ui.px(36, 20))).apply { gravity = android.view.Gravity.TOP })
        val watched = item.id in a.app.store.watched(profile)
        val open = ui.button("Open in external player", Icon.EXTERNAL, primary = true) { a.watch(item) }.apply { tag = "content" }
        val get = downloadButton(item.id, true) { a.download(item) }
        val mark = ui.button(if (watched) "Mark unwatched" else "Mark watched", Icon.CHECK) { a.app.store.toggleWatched(profile, item.id); a.render() }.apply { tag = "watched" }
        fun line(vararg views: View) = ui.row().apply { views.forEach { addView(it.size(WRAP, ui.px(64, 40), right = ui.px(14, 8))) } }
        screen.addView(line(open, get, mark).size(top = ui.px(30, 14)))
        screen.addView(line(favoriteButton("Favorite"), lockButton("Lock")).size(top = ui.px(14, 8)))
        return ScrollView(a).apply { addView(screen) }
    }

    /** Download, progress, or open the saved copy. */
    private val downloads by lazy { a.app.jobs.all().filter { it.profile == profile }.groupBy { it.type }.mapValues { (_, jobs) -> jobs.asReversed().associateBy { it.itemId } } }

    private fun downloadButton(itemId: String, label: Boolean, start: () -> Unit): LinearLayout {
        val job = downloads[if (item.kind == Kind.MOVIE) tv.lumdot.iptv.record.JobType.MOVIE else tv.lumdot.iptv.record.JobType.EPISODE]?.get(itemId)
        val text = when (job?.state) { null -> "Download"; JobState.DONE -> "Downloaded"; JobState.PAUSED -> "Paused"; else -> "Downloading" }
        return ui.button(if (label) text else "", Icon.DOWNLOAD, iconColor = if (job?.state == JobState.DONE) Palette.ACCENT else Palette.TEXT) {
            when {
                job == null -> start()
                job.state == JobState.DONE -> a.playSavedFile(job.file, job.title)
                else -> a.go(Tab.DOWNLOADS)
            }
        }.apply { tag = "download:$itemId" }
    }

    private fun series(): View {
        val i = info
        val screen = ui.column()
        val top = ui.row(back().size(ui.px(60, 40), ui.px(60, 40)), ui.text(item.name, 46, 24, serif = true).size(left = ui.px(20, 12)))
        top.addView(ui.text(facts(i) + if (!ui.tv && i.fromTmdb) " · Info from TMDB" else "", 20, 11, Palette.MUTED).size(0, weight = 1f, left = ui.px(20, 12)))
        top.addView(favoriteButton(if (ui.tv) "Favorite" else "").size(if (ui.tv) WRAP else ui.px(0, 40), ui.px(64, 40), left = ui.px(14, 8)))
        top.addView(lockButton(if (ui.tv) "Lock" else "").size(if (ui.tv) WRAP else ui.px(0, 40), ui.px(64, 40), left = ui.px(14, 8)))
        screen.addView(top)
        screen.addView(ui.text(i.plot, 22, 13, lines = 2).size(top = ui.px(18, 8)))
        if (ui.tv && i.fromTmdb) screen.addView(ui.text("Info from TMDB", 16, 0, Palette.MUTED).size(top = ui.px(6, 0)))
        val all = Cache.episodes[key]
        if (all == null) return screen.apply { addView(ui.text("Loading…", 23, 13, Palette.MUTED).size(top = ui.px(30, 16))) }
        val seasons = all.map { it.season }.distinct()
        val season = Cache.season[key]?.takeIf { it in seasons } ?: seasons.firstOrNull() ?: 1
        val tabs = ui.row()
        seasons.forEach { n ->
            val b = ui.button("Season $n", primary = n == season) { Cache.season[key] = n; a.render() }
            b.tag = "season:$n"
            tabs.addView(b.size(WRAP, ui.px(60, 34), right = ui.px(12, 8)))
        }
        val list = ui.column()
        val watched = a.app.store.watched(profile)
        val ids = all.filter { it.season == season }.map { "e:${it.id}" }
        val seen = ids.isNotEmpty() && ids.all { it in watched }
        val whole = ui.button(if (seen) "Mark all as unwatched" else "Mark all as watched", Icon.CHECK) {
            a.app.store.setWatched(profile, if (seen) ids + "s:${item.id}" else ids, !seen)
            a.render("season-watched")
        }.apply { tag = "season-watched" }
        val line = ui.row(HorizontalScrollView(a).apply { addView(tabs); isHorizontalScrollBarEnabled = false }.size(0, weight = 1f),
            whole.size(WRAP, ui.px(60, 34), left = ui.px(14, 8)))
        screen.addView(line.size(MATCH, top = ui.px(18, 6), bottom = ui.px(18, 8)))
        all.filter { it.season == season }.forEach { e -> list.addView(episodeRow(e, "e:${e.id}" in watched, list.childCount == 0).size(MATCH, bottom = ui.px(10, 6))) }
        screen.addView(ScrollView(a).apply { addView(list) }.size(MATCH, 0, 1f))
        return screen
    }

    /** Unmarking an episode means the series is no longer watched as a whole. */
    private fun clearSeriesMark() {
        if ("s:${item.id}" in a.app.store.watched(profile)) a.app.store.toggleWatched(profile, "s:${item.id}")
    }

    private fun episodeRow(e: Episode, watched: Boolean, first: Boolean): View {
        val row = ui.row()
        row.background = ui.shape(Palette.PANEL, ui.px(12, 10))
        row.setPadding(ui.px(16, 10), ui.px(14, 6), ui.px(16, 10), ui.px(14, 6))
        row.addView(ui.artwork("", e.image, ui.px(120, 64), ui.px(68, 36), ui.px(8, 6), 1, ImageView.ScaleType.CENTER_CROP))
        val job = downloads[tv.lumdot.iptv.record.JobType.EPISODE]?.get(e.id)
        val facts = listOf(e.duration, if (watched) "Watched" + (if (ui.tv) " ✓" else "") else "", if (!ui.tv && job?.state == JobState.DONE) "Downloaded" else "")
            .filter { it.isNotEmpty() }.joinToString(" · ")
        row.addView(ui.column(ui.text("${e.number}. ${e.title}", 22, 13, bold = true, lines = 2), ui.text(facts, 17, 11, Palette.MUTED).size(top = ui.px(6, 3)))
            .size(0, weight = 1f, left = ui.px(20, 12)))
        val open = ui.button(if (ui.tv) "Open" else "", Icon.EXTERNAL) { a.watch(item, e) }.apply { tag = if (first) "content" else "open:${e.id}" }
        val get = downloadButton(e.id, ui.tv) { a.download(item, e) }
        val mark = ui.button(if (!ui.tv) "" else if (watched) "Mark unwatched" else "Mark watched", Icon.CHECK, iconColor = if (watched) Palette.ACCENT else Palette.TEXT) {
            a.app.store.toggleWatched(profile, "e:${e.id}"); if (watched) clearSeriesMark(); a.render()
        }.apply { tag = "mark:${e.id}" }
        listOf(open, get, mark).forEach { row.addView(it.size(if (ui.tv) WRAP else ui.px(0, 40), ui.px(60, 36), left = ui.px(14, 10))) }
        return row
    }
}

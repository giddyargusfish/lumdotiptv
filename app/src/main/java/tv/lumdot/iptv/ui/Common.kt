package tv.lumdot.iptv.ui

import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import tv.lumdot.iptv.*
import tv.lumdot.iptv.data.*
import tv.lumdot.iptv.play.External

/** Title row with the Sort dropdown and per-tab search; [onQuery] refreshes the list while typing. */
fun MainActivity.header(title: String, subtitle: String, guideButton: Boolean, onQuery: () -> Unit): LinearLayout {
    val bar = ui.row()
    bar.setPadding(0, 0, 0, ui.px(20, 10))
    val searching = query != null
    if (!(searching && !ui.tv)) {
        bar.addView(ui.text(title, 46, 24, serif = true))
        if (ui.tv && !guideButton) bar.addView(ui.text(subtitle, 22, 0, Palette.MUTED).size(left = ui.px(20, 0)))
        bar.addView(ui.flex())
        if (guideButton) {
            val guide = ui.button(if (ui.tv) "Guide" else "", Icon.GUIDE) { show(Page.Guide) }
            guide.tag = "guide"
            bar.addView(guide.size(if (ui.tv) WRAP else ui.px(150, 46), ui.px(64, 46), right = ui.px(14, 8)))
        }
        bar.addView(sortButton().size(if (ui.tv && guideButton) WRAP else ui.px(290, 46), ui.px(64, 46), right = ui.px(14, 8)))
    }
    if (searching) {
        bar.addView(searchBox("Search ${tab.label}", onQuery, { query = null; render("search") }).size(if (ui.tv) ui.px(420, 0) else 0, ui.px(64, 46), if (ui.tv) 0f else 1f))
    } else {
        val search = ui.button("", Icon.SEARCH) { query = ""; render("searchbox") }
        search.tag = "search"
        bar.addView(search.size(ui.px(72, 46), ui.px(64, 46)))
    }
    return bar
}

fun MainActivity.sortButton(): View {
    val button = ui.button(if (ui.tv) "Sort by ${sort.label} ▾" else "", if (ui.tv) null else Icon.SORT) {}
    button.tag = "sort"
    button.setOnClickListener {
        ui.dropdown(button, Sort.values().map { s -> MenuEntry("Sort by ${s.label}", null, s == sort) { sorts[tab] = s; render("sort") } }, checkStyle = true)
    }
    return button
}

fun MainActivity.searchBox(hint: String, onQuery: () -> Unit, close: () -> Unit): LinearLayout {
    val box = ui.row()
    box.background = ui.shape(Palette.BG, ui.px(12, 10), ui.px(3, 1))
    box.setPadding(ui.px(18, 12), 0, ui.px(8, 6), 0)
    box.addView(ui.icon(Icon.SEARCH, 28, 18))
    val input = EditText(this)
    input.setText(query.orEmpty())
    input.setSelection(input.text.length)
    input.hint = hint
    input.setHintTextColor(Palette.MUTED)
    input.setTextColor(Palette.TEXT)
    input.setTextSize(TypedValue.COMPLEX_UNIT_PX, ui.px(23, 14).toFloat())
    input.background = null
    input.setSingleLine()
    input.tag = "searchbox"
    input.imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
    input.addTextChangedListener(object : TextWatcher {
        override fun afterTextChanged(s: Editable) { query = s.toString(); onQuery() }
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    })
    input.setOnFocusChangeListener { v, focused ->
        if (focused) v.post { (getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(v, 0) }
    }
    box.addView(input.size(0, MATCH, 1f, left = ui.px(10, 6)))
    val x = ui.button("", Icon.CLOSE) { close() }
    box.addView(x.size(ui.px(52, 36), ui.px(48, 36)))
    return box
}

/** Hands a channel, movie or episode to the external player and records it as watched. */
fun MainActivity.watch(item: Item, episode: Episode? = null) {
    val s = app.source ?: return
    val p = app.profile ?: return
    val startPage = page
    val startTab = tab
    val startPanel = panel
    fun handoff(url: String) {
        if (app.source !== s || isFinishing || isDestroyed ||
            (ui.tv && (page != startPage || tab != startTab || panel != startPanel)) ||
            (app.store.hasPin && !app.unlocked && app.isLocked(item))) return
        val title = episode?.let { "${item.name} S${it.season} E${it.number}" } ?: item.name
        openInPlayer(External.intent(url, title, item.userAgent, item.referrer)) { app.store.recordWatched(p.id, item.kind, item.id) }
    }
    val ready = if (ui.tv) s.readyPlaybackUrl(item, episode) else null
    if (ready != null) handoff(ready)
    else app.background({ if (episode != null) s.resolveEpisode(episode) else s.resolve(item) }) { r ->
        r.onSuccess(::handoff).onFailure { if (app.source === s) message(it.message ?: "Couldn't open this") }
    }
}

fun MainActivity.toggleFavorite(item: Item) {
    app.store.toggleFavorite(app.profile!!.id, item.kind, item.id)
    render()
}

fun MainActivity.toggleLock(item: Item) {
    val p = app.profile!!.id
    if (item.id in app.store.locked(p, item.kind)) { app.store.toggleLock(p, item.kind, item.id); render() }
    else {
        app.store.toggleLock(p, item.kind, item.id)
        if (!app.store.hasPin) message("Locked. Set a PIN in Settings to hide locked items.")
        if (app.store.hasPin && !app.unlocked) { panel = null; if (page is Page.Detail) page = Page.Home }
        render()
    }
}

/** The press-and-hold menu for a channel, movie or series. */
fun MainActivity.holdMenu(anchor: View, item: Item) {
    val p = app.profile?.id ?: return
    val favorite = item.id in app.store.favorites(p, item.kind)
    val locked = item.id in app.store.locked(p, item.kind)
    // Watched marks apply to movies and series; a live channel has nothing to mark.
    val watched = watchedKey(item) in app.store.watched(p)
    ui.dropdown(anchor, listOfNotNull(
        if (item.kind == Kind.LIVE) null
        else MenuEntry(if (watched) "Mark as unwatched" else "Mark as watched", Icon.CHECK) { setWatched(item, !watched) },
        MenuEntry(if (favorite) "Remove from favorite" else "Add to favorite", Icon.HEART) { toggleFavorite(item) },
        MenuEntry(if (locked) "Unlock" else "Lock", if (locked) Icon.UNLOCK else Icon.LOCK) { toggleLock(item) },
        MenuEntry("Close", Icon.CLOSE) {},
    ))
}

private fun watchedKey(item: Item) = if (item.kind == Kind.SERIES) "s:${item.id}" else item.id

/** Marks a movie, or a series together with all of its episodes. */
fun MainActivity.setWatched(item: Item, seen: Boolean) {
    val p = app.profile?.id ?: return
    val store = app.store
    fun set(keys: Collection<String>) = store.setWatched(p, keys, seen)
    val done = if (seen) "Marked as watched" else "Marked as unwatched"
    if (item.kind != Kind.SERIES) { set(listOf(watchedKey(item))); message(done); render(); return }
    val source = app.source ?: return
    app.background({ source.episodes(item) }) { r ->
        r.onSuccess { list -> if (app.source === source) { set(list.map { "e:${it.id}" } + watchedKey(item)); message(done); render() } }
            .onFailure { message("Couldn't load the episodes, so nothing was changed") }
    }
}

package tv.lumdot.iptv.ui

import tv.lumdot.iptv.*
import tv.lumdot.iptv.data.*
import tv.lumdot.iptv.epg.GuideImport
import tv.lumdot.iptv.epg.Matcher

/** Opens the guide with one programme selected. */
fun MainActivity.showInGuide(channel: Item, start: Long) {
    tab = Tab.LIVE
    filters[Tab.LIVE] = Filters.ALL
    GuideScreen.jump(this, channel, start)
    show(Page.Guide)
}

/** The Catch-up button: the guide at this channel's most recent past programme. */
fun MainActivity.openCatchup(channel: Item) {
    val p = app.profile ?: return
    val now = System.currentTimeMillis()
    val past = app.guide.between(p.id, listOf(channel.id), now - channel.archiveDays * Store.DAY_MS, now, app.overrides(listOf(channel.id)))[channel.id]
        .orEmpty().lastOrNull { it.end <= now }
    if (past == null) message("The guide lists no past programmes for this channel yet") else showInGuide(channel, past.start)
}

fun MainActivity.changeGuide(channel: Item) {
    val p = app.profile ?: return
    val chosen = app.store.guideOverride(p.id, channel.id)
    val matched = app.guide.listings(p.id, channel.id)
    val all = app.guide.guideChannels(p.id)
    val names = all.toMap()
    val key = Matcher.key(channel.name)
    val now = System.currentTimeMillis()

    fun source(listing: String) = listing.split('|').let { if (it.firstOrNull() == "0") "Provider guide" else it.getOrElse(1) { "Guide" } }
    fun label(listing: String) = names[listing] ?: listing.substringAfterLast('|')
    fun onNow(listing: String) = app.guide.programme(p.id, channel.id, listing, now)?.let { " · now: ${it.title}" }.orEmpty()
    fun set(value: String?) {
        app.store.setGuideOverride(p.id, channel.id, value)
        app.refreshNowNext()
        // A listing that wasn't in use has to be read from the downloaded guide first.
        if (!value.isNullOrEmpty() && value !in matched) { message("Loading that guide…"); app.refreshGuide(force = false, reread = true) }
        render()
    }

    picker("Change guide · ${channel.name}", "Search guide channels", ui.px(900, 520)) { q ->
        val query = q.trim()
        val candidates = if (query.isEmpty()) {
            val similar = if (key.length < 3) emptyList() else all.filter { (_, n) -> Matcher.key(n).let { it.length >= 3 && (it.startsWith(key) || key.startsWith(it)) } }.map { it.first }
            (listOfNotNull(chosen?.ifEmpty { null }) + matched + similar).distinct().take(30)
        } else all.filter { it.second.contains(query, true) }.map { it.first }.take(60)
        val top = if (query.isNotEmpty()) emptyList() else listOf(Choice("Automatic",
            matched.firstOrNull()?.let { "${label(it)} · ${source(it)}" } ?: "Best match by channel name", chosen == null) { set(null) })
        val bottom = if (query.isNotEmpty()) emptyList() else listOf(Choice("No guide", "Show no programme information", chosen == "") { set("") })
        top + candidates.map { l -> Choice(label(l), source(l) + onNow(l), chosen == l) { set(l) } } + bottom
    }
}

fun MainActivity.timezonePicker() {
    val now = System.currentTimeMillis()
    fun offset(id: String): String {
        val m = java.util.TimeZone.getTimeZone(id).getOffset(now) / 60_000
        return "GMT%+d".format(m / 60) + if (m % 60 != 0) ":%02d".format(Math.abs(m % 60)) else ""
    }
    val zones = java.util.TimeZone.getAvailableIDs().filter { it.contains('/') && !it.startsWith("Etc/") && !it.startsWith("SystemV/") }.sorted()
    picker("Choose timezone", "Search city or region", ui.px(850, 520)) { q ->
        val query = q.trim().replace(' ', '_')
        val device = java.util.TimeZone.getDefault().id
        val auto = if (query.isNotEmpty()) emptyList() else listOf(Choice("Automatic (device)   $device · ${offset(device)}", "", app.store.timezone == null) { app.store.timezone = null; render() })
        auto + zones.filter { it.contains(query, true) }.take(80).map { id ->
            Choice("$id   ${offset(id)}", "", app.store.timezone == id) { app.store.timezone = id; render() }
        }
    }
}

fun MainActivity.guideLinks() {
    var typed = ""
    lateinit var d: android.app.Dialog
    val content = ui.column(ui.text("XMLTV links", 31, 17, serif = true),
        ui.text("Link to an XMLTV guide file (.xml or .xml.gz)", 20, 11, Palette.MUTED).size(top = ui.px(12, 8), bottom = ui.px(10, 6)))
    content.addView(ui.field("", "https://", "xmltv") { typed = it }.size(MATCH))
    if (app.store.guideUrls.isNotEmpty()) content.addView(ui.text("Added links", 20, 11, Palette.MUTED).size(top = ui.px(20, 10), bottom = ui.px(8, 4)))
    val links = ui.column()
    app.store.guideUrls.forEach { url ->
        val row = ui.row(ui.text(url, 20, 11.5, lines = 2).size(0, weight = 1f))
        row.background = ui.shape(Palette.PANEL, ui.px(10, 8))
        row.setPadding(ui.px(18, 10), ui.px(8, 4), ui.px(10, 6), ui.px(8, 4))
        row.addView(ui.button("Remove") {
            app.store.guideUrls = app.store.guideUrls - url
            d.dismiss(); app.refreshGuide(force = false, reread = true); render(); guideLinks()
        }.size(WRAP, ui.px(56, 34), left = ui.px(12, 8)))
        links.addView(row.size(MATCH, bottom = ui.px(8, 4)))
    }
    content.addView(android.widget.ScrollView(this).apply { addView(links) }.size(MATCH))
    val add = ui.button("Add", primary = true) {
        val url = typed.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) message("Enter a link starting with http:// or https://")
        else {
            app.store.guideUrls = (app.store.guideUrls + url).distinct()
            d.dismiss(); message("Added. Refreshing the guide…"); app.refreshGuide(force = true) { message("Guide refreshed") }; render()
        }
    }
    content.addView(ui.row(ui.flex(), ui.button("Close") { d.dismiss() }.size(WRAP, ui.px(64, 38)), add.size(WRAP, ui.px(64, 38), left = ui.px(14, 8))).size(MATCH, top = ui.px(20, 10)))
    d = dialog(ui.px(900, 520), content)
}

fun MainActivity.pickGuideFile() {
    val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("*/*")
    runCatching { startActivityForResult(intent, MainActivity.REQUEST_GUIDE) }.onFailure { message("This device has no file picker") }
}

fun MainActivity.importGuide(uri: android.net.Uri) {
    message("Importing the guide file…")
    app.background({
        val name = GuideImport.displayName(applicationContext, uri)
        contentResolver.openInputStream(uri)!!.use { GuideImport.save(applicationContext, it) }
        name
    }) { r ->
        r.onSuccess { app.store.importedGuideName = it; app.importedGuideChanged(); message("Guide file imported"); render() }
            .onFailure { message(it.message ?: "Couldn't read that file") }
    }
}

fun MainActivity.removeImportedGuide() {
    app.store.importedGuideName = null
    GuideImport.file(this).delete()
    app.importedGuideChanged()
    message("Imported guide removed")
    render()
}

/** Asks for the PIN, then runs [then]. Runs it directly when no PIN is set. */
fun MainActivity.withPin(why: String, then: () -> Unit) {
    if (!app.store.hasPin) then()
    else pinDialog("Enter PIN", why) { if (app.store.checkPin(it)) { then(); null } else "Wrong PIN" }
}

fun MainActivity.setPin(error: String = "") {
    pinDialog("Choose a PIN", "4 digits", error) { first ->
        window.decorView.post {
            pinDialog("Enter it again", "Confirm your new 4-digit PIN") { second ->
                if (second == first) { app.store.setPin(first); app.lockNow(); render(); null }
                else { window.decorView.post { setPin("The PINs don't match") }; null }
            }
        }
        null
    }
}

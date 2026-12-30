package tv.lumdot.iptv.ui

import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import tv.lumdot.iptv.*
import tv.lumdot.iptv.data.*
import tv.lumdot.iptv.source.*
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class StepState { OK, FAILED, WAITING }
data class Step(val state: StepState, val title: String, val detail: String = "")

/** What the add/edit form holds while the screen is rebuilt. */
class Draft(val id: String, val editing: Boolean) {
    var type = SourceType.XTREAM
    var name = ""
    var server = ""
    var link = ""
    var portal = ""
    var username = ""
    var password = ""
    var mac = ""
    var epg = ""
    var text = ""
    /** Copy of a picked playlist file inside app storage. */
    var file = ""
    var steps: List<Step> = emptyList()
    var testing = false

    val m3u get() = type == SourceType.M3U_LINK || type == SourceType.M3U_FILE || type == SourceType.M3U_TEXT

    fun missing(): String? = when {
        type == SourceType.XTREAM && (server.isBlank() || username.isBlank() || password.isBlank()) -> "Enter the server address, username and password"
        type == SourceType.M3U_LINK && link.isBlank() -> "Enter the playlist link"
        type == SourceType.M3U_FILE && file.isEmpty() -> "Choose a playlist file"
        type == SourceType.M3U_TEXT && text.isBlank() -> "Paste the playlist text"
        type == SourceType.STALKER && (portal.isBlank() || !Regex("""([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}""").matches(mac.trim())) -> "Enter the portal address and a MAC address like 00:1A:79:12:34:56"
        else -> null
    }

    /** [textPath] is where pasted text is written. */
    fun profile(textPath: File): Profile {
        val url = when (type) {
            SourceType.XTREAM -> server.trim()
            SourceType.M3U_LINK -> link.trim()
            SourceType.M3U_FILE -> file
            SourceType.M3U_TEXT -> textPath.apply { parentFile?.mkdirs(); writeText(text) }.path
            SourceType.STALKER -> portal.trim()
        }
        val fallback = if (type == SourceType.STALKER) "My portal" else if (m3u) "My playlist" else "My IPTV"
        return Profile(id, type, name.trim().ifEmpty { fallback }, url,
            if (type == SourceType.XTREAM) username.trim() else "", if (type == SourceType.XTREAM) password.trim() else "",
            if (type == SourceType.STALKER) mac.trim().uppercase() else "", if (m3u) epg.trim() else "")
    }

    companion object {
        fun from(p: Profile) = Draft(p.id, true).apply {
            type = p.type; name = p.name; username = p.username; password = p.password; mac = p.mac; epg = p.epgUrl
            when (p.type) {
                SourceType.XTREAM -> server = p.url
                SourceType.M3U_LINK -> link = p.url
                SourceType.M3U_FILE -> file = p.url
                SourceType.M3U_TEXT -> text = runCatching { File(p.url).readText() }.getOrDefault("")
                SourceType.STALKER -> portal = p.url
            }
        }
    }
}

/** Step-by-step connection check. Blocks; run in the background. */
fun testConnection(p: Profile): List<Step> {
    val file = p.type == SourceType.M3U_FILE || p.type == SourceType.M3U_TEXT
    val names = listOf(if (file) "Opened the playlist" else "Reached the server",
        if (p.type == SourceType.XTREAM || p.type == SourceType.STALKER) "Signed in" else "Read the playlist", "Load channel list")
    val done = ArrayList<Step>()
    fun result(failed: String, why: String) = done + Step(StepState.FAILED, failed, why) + names.drop(done.size + 1).map { Step(StepState.WAITING, it) }
    fun why(e: Throwable) = when (e) {
        is java.net.UnknownHostException -> "That address doesn't exist, or there is no internet connection."
        is java.net.SocketTimeoutException -> "The server took too long to answer."
        else -> e.message ?: "Something went wrong."
    }
    fun refused(e: Throwable) = e is Http.StatusException && (e.code == 401 || e.code == 403)
    val source = Source.of(p)
    try {
        var account = ""
        when (source) {
            is Xtream -> {
                val a = source.account()
                val until = if (a.expires > 0) " until " + SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(a.expires * 1000)) else ""
                val limit = if (a.maxConnections > 0) " · ${a.maxConnections} connection${if (a.maxConnections > 1) "s" else ""} allowed" else ""
                account = "Account ${a.status.lowercase().ifEmpty { "active" }}$until$limit"
            }
            is Stalker -> source.connect()
            else -> if (p.type == SourceType.M3U_LINK) Http.open(Source.base(p.url)).disconnect() else File(p.url).inputStream().close()
        }
        done.add(Step(StepState.OK, names[0]))
        if (source is Xtream || source is Stalker) done.add(Step(StepState.OK, names[1], account))
        val c = source.load()
        if (done.size == 1) done.add(Step(StepState.OK, names[1]))
        val counts = "${c.of(Kind.LIVE).size} channels, ${c.of(Kind.MOVIE).size} movies, ${c.of(Kind.SERIES).size} series"
        if (c.items.isEmpty()) return result("Channel list is empty", "The source answered but listed nothing.")
        done.add(Step(StepState.OK, "Channel list loaded", counts))
        return done
    } catch (e: Throwable) {
        // A server that answers with an error, or rejects the login, was still reached.
        if (done.isEmpty() && (refused(e) || e is IllegalArgumentException && source is Xtream || e is IllegalStateException && source is Stalker)) done.add(Step(StepState.OK, names[0]))
        return result(when (done.size) { 0 -> if (file) "Couldn't open the playlist" else "Couldn't reach the server"; 1 -> if (source is Xtream || source is Stalker) "Sign in failed" else "Couldn't read the playlist"; else -> "Couldn't load the channel list" },
            if (refused(e)) "The server refused these details. Check them and try again." else why(e))
    }
}

class ProfileFormScreen(private val a: MainActivity) {
    private val ui = a.ui
    private val d = a.draft!!

    fun build(): View {
        val screen = ui.column()
        screen.setPadding(ui.px(60, 18), ui.px(36, 10), ui.px(60, 18), ui.px(10, 6))
        val back = ui.button("", Icon.BACK) { a.onBackPressed() }.apply { tag = "back" }
        screen.addView(ui.row(back.size(ui.px(60, 38), ui.px(60, 38)), ui.text(if (d.editing) "Edit profile" else "Add profile", 44, 22, serif = true).size(left = ui.px(20, 12))))

        val body = ui.column()
        fun chips(vararg chips: Triple<String, Boolean, () -> Unit>) = ui.row().apply {
            chips.forEach { (label, on, pick) ->
                val b = ui.button(label, primary = on) { pick(); d.steps = emptyList(); a.render("chip:$label") }
                b.tag = if (label == "Xtream Codes") "content" else "chip:$label"
                addView(b.size(WRAP, ui.px(60, 36), right = ui.px(14, 8)))
            }
            // Spacing goes on the row: a bottom margin on a centred child pushes its top corners out of view.
            setPadding(0, 0, 0, ui.px(18, 9))
        }
        body.addView(chips(
            Triple("Xtream Codes", d.type == SourceType.XTREAM) { d.type = SourceType.XTREAM },
            Triple("M3U", d.m3u) { if (!d.m3u) d.type = SourceType.M3U_LINK },
            Triple("Stalker portal", d.type == SourceType.STALKER) { d.type = SourceType.STALKER },
        ))
        if (d.m3u) body.addView(chips(
            Triple("Link", d.type == SourceType.M3U_LINK) { d.type = SourceType.M3U_LINK },
            Triple("File", d.type == SourceType.M3U_FILE) { d.type = SourceType.M3U_FILE },
            Triple("Pasted text", d.type == SourceType.M3U_TEXT) { d.type = SourceType.M3U_TEXT },
        ))

        fun labelled(label: String, view: View) = ui.column(ui.text(label, 18, 10.5, Palette.MUTED).size(bottom = ui.px(6, 3)), view.size(MATCH))
        fun input(label: String, value: String, tag: String, hint: String = "", password: Boolean = false, set: (String) -> Unit) =
            labelled(label, ui.field(value, hint, tag, password, onChange = set))
        val fields = ArrayList<View>()
        fields.add(input("Profile name", d.name, "f:name") { d.name = it })
        when (d.type) {
            SourceType.XTREAM -> {
                fields.add(input("Server address", d.server, "f:server", "http://server.example:8080") { d.server = it })
                fields.add(input("Username", d.username, "f:user") { d.username = it })
                fields.add(input("Password", d.password, "f:pass", password = true) { d.password = it })
            }
            SourceType.STALKER -> {
                fields.add(input("Portal address", d.portal, "f:portal", "http://portal.example/c/") { d.portal = it })
                fields.add(input("MAC address", d.mac, "f:mac", "00:1A:79:12:34:56") { d.mac = it })
            }
            else -> {
                when (d.type) {
                    SourceType.M3U_LINK -> fields.add(input("Playlist link", d.link, "f:link", "https://example.com/list.m3u") { d.link = it })
                    SourceType.M3U_TEXT -> fields.add(labelled("Playlist text", ui.field(d.text, "#EXTM3U", "f:text", lines = if (ui.tv) 4 else 2) { d.text = it }))
                    else -> fields.add(labelled("Playlist file", ui.button(if (d.file.isEmpty()) "Choose file" else "File chosen ✓ · Choose another") { a.pickPlaylist() }.apply { tag = "f:file" }))
                }
                fields.add(input("Guide link (optional)", d.epg, "f:epg", "Paste an XMLTV link") { d.epg = it })
            }
        }
        if (ui.tv) fields.forEach { body.addView(it.size(MATCH, bottom = ui.px(16, 0))) }
        else fields.chunked(2).forEach { pair ->
            val line = ui.row(*pair.toTypedArray())
            line.gravity = Gravity.TOP
            pair.forEachIndexed { i, v -> v.size(0, weight = 1f, left = if (i == 1) ui.px(0, 10) else 0, bottom = ui.px(0, 8)) }
            if (pair.size == 1) line.addView(View(a).size(0, 1, 1f, left = ui.px(0, 10)))
            body.addView(line)
        }

        val test = ui.button(if (d.testing) "Testing…" else "Test connection") { a.testDraft() }.apply { tag = "test" }
        val save = ui.button("Save", primary = true) { a.saveDraft() }.apply { tag = "save" }
        body.addView(ui.row(test.size(WRAP, ui.px(64, 38)), save.size(WRAP, ui.px(64, 38), left = ui.px(14, 8))).size(top = ui.px(6, 4)))

        val steps = if (d.steps.isEmpty()) null else results()
        val content: View = if (ui.tv) {
            steps?.let { body.addView(it.size(MATCH, top = ui.px(20, 0))) }
            ui.row(body.size(ui.px(1100, 0))).apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, ui.px(30, 0), 0, 0) }
        } else {
            val both = ui.row(body.size(0, weight = 1f))
            both.gravity = Gravity.TOP
            steps?.let { both.addView(it.size(ui.px(0, 300), left = ui.px(0, 14))) }
            both.setPadding(0, ui.px(0, 10), 0, 0)
            both
        }
        screen.addView(ScrollView(a).apply { addView(content) }.size(MATCH, 0, 1f))
        return screen
    }

    private fun results(): LinearLayout {
        val card = ui.column()
        card.background = ui.shape(Palette.PANEL, ui.px(14, 10))
        card.setPadding(ui.px(24, 14), ui.px(16, 10), ui.px(24, 14), ui.px(16, 10))
        d.steps.forEach { s ->
            val (mark, color) = when (s.state) { StepState.OK -> "✓" to Palette.ACCENT; StepState.FAILED -> "✕" to 0xffff8f8f.toInt(); else -> "○" to Palette.MUTED }
            val words = ui.column(ui.text(s.title, 22, 12.5, lines = 2))
            if (s.detail.isNotEmpty()) words.addView(ui.text(s.detail, 18, 10.5, Palette.MUTED, lines = 5))
            card.addView(ui.row(ui.text(mark, 22, 13, color, bold = true).size(ui.px(36, 22)), words.size(0, weight = 1f))
                .apply { gravity = Gravity.TOP }.size(MATCH, top = ui.px(5, 4), bottom = ui.px(5, 4)))
        }
        return card
    }
}

private fun MainActivity.textFile(id: String) = File(filesDir, "playlists/$id.txt")

fun MainActivity.pickPlaylist() {
    runCatching { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), MainActivity.REQUEST_PLAYLIST) }
        .onFailure { message("This device has no file picker. Use a link or pasted text instead.") }
}

fun MainActivity.testDraft() {
    val d = draft ?: return
    if (d.testing) return
    d.missing()?.let { message(it); return }
    val profile = d.profile(File(cacheDir, "test.txt"))
    d.testing = true
    d.steps = emptyList()
    render("test")
    app.background({ testConnection(profile) }) { r ->
        d.testing = false
        d.steps = r.getOrElse { listOf(Step(StepState.FAILED, "The test didn't finish", it.message.orEmpty())) }
        if (draft === d && page == Page.ProfileForm) render("test")
    }
}

fun MainActivity.saveDraft() {
    val d = draft ?: return
    d.missing()?.let { message(it); return }
    val profile = d.profile(textFile(d.id))
    app.store.saveProfile(profile)
    draft = null
    if (!d.editing) app.store.activeId = profile.id
    if (app.store.activeId == profile.id) {
        filters.clear()
        app.open(profile, force = true)
        go(Tab.LIVE)
    } else show(Page.Profiles)
}

fun MainActivity.editProfile(p: Profile?) {
    draft = if (p == null) Draft(app.store.newId(), false) else Draft.from(p)
    show(Page.ProfileForm)
}

fun MainActivity.removeProfile(p: Profile) = confirm("Remove ${p.name}?",
    "Its favorites, Recently Watched and locks on this device are removed too. Downloaded files stay.", "Remove") {
    // Recordings that can no longer run are dropped; everything already saved stays.
    app.jobs.all().filter { it.profile == p.id }.forEach {
        if (it.state == tv.lumdot.iptv.record.JobState.SCHEDULED) cancelJob(it)
        else if (it.state == tv.lumdot.iptv.record.JobState.RUNNING) tv.lumdot.iptv.record.RecordService.send(this, tv.lumdot.iptv.record.RecordService.ACTION_STOP, it.id)
    }
    app.store.removeProfile(p.id)
    app.guide.clear(p.id)
    File(filesDir, "playlists").listFiles()?.filter { it.name.startsWith(p.id) }?.forEach { it.delete() }
    app.open(app.store.active())
    show(Page.Profiles)
}

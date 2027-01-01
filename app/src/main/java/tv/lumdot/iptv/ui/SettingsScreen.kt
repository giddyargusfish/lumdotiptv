package tv.lumdot.iptv.ui

import android.content.Intent
import android.os.Build
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import tv.lumdot.iptv.*
import tv.lumdot.iptv.data.UpdateChannel
import tv.lumdot.iptv.data.UpdateState
import tv.lumdot.iptv.data.Updates
import tv.lumdot.iptv.epg.GuideImport
import tv.lumdot.iptv.source.Tmdb
import java.util.TimeZone

/** Sections as cards in two columns. */
class SettingsScreen(private val a: MainActivity) {
    private val ui = a.ui
    private val store = a.app.store
    private val cards = ArrayList<View>()

    fun build(): View {
        val screen = ui.column()
        screen.addView(ui.text("Settings", 46, 24, serif = true).size(bottom = ui.px(30, 12)))

        val zone = a.timeZone()
        val offset = zone.getOffset(System.currentTimeMillis()) / 60_000
        val gmt = "GMT%+d".format(offset / 60) + if (offset % 60 != 0) ":%02d".format(Math.abs(offset % 60)) else ""
        card("Timezone", "Used for guide times and scheduled recordings.",
            field((if (store.timezone == null) "Automatic (device) · " else "") + "${zone.id}, $gmt"),
            buttons(
                button("Automatic", store.timezone == null, "content") { store.timezone = null; a.render() },
                button("Choose timezone ▾", store.timezone != null) { a.timezonePicker() },
            ))

        val key = EditText(a)
        key.setText(store.tmdbKey)
        key.hint = "Paste your TMDB API key"
        key.setHintTextColor(Palette.MUTED)
        key.setTextColor(Palette.TEXT)
        key.setTextSize(TypedValue.COMPLEX_UNIT_PX, ui.px(17, 11).toFloat())
        key.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        key.imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
        key.background = ui.focusable(Palette.BG, ui.px(8, 6))
        key.setPadding(ui.px(14, 10), ui.px(10, 7), ui.px(14, 10), ui.px(10, 7))
        key.tag = "tmdbkey"
        card("Metadata", "Your own TMDB key, for movie and series info.", key,
            buttons(
                button("Save key") { store.tmdbKey = key.text.toString(); a.message("Saved") },
                button("Test") {
                    val typed = key.text.toString().trim()
                    a.app.background({ Tmdb(typed).test() }) { r -> a.message(if (r.isSuccess) "The key works" else "TMDB rejected the key or didn't answer") }
                },
            ),
            ui.text("This product uses the TMDB API but is not endorsed or certified by TMDB.", 13, 9, Palette.MUTED, lines = 2))

        val days = store.retentionDays
        fun keep(n: Int, label: String) = button(label, days == n) { store.retentionDays = n; a.render() }
        card("Recently Watched", "Remove entries automatically after:",
            buttons(keep(30, "30 days"), keep(90, "90 days"), keep(180, "180 days"), keep(0, "Never")),
            buttons(button("Clear Recently Watched") { store.clearRecents(); a.message("Recently Watched cleared") }))

        val imported = store.importedGuideName?.takeIf { GuideImport.file(a).isFile }
        val guide = arrayListOf(
            field(store.guideUrls.joinToString("\n").ifEmpty { "No custom links added" }),
            buttons(
                button("Add XMLTV URL") { a.guideLinks() },
                button("Import XMLTV file") { a.pickGuideFile() },
                button("Refresh now") { a.message("Refreshing the guide…"); a.app.refreshGuide(force = true) { a.message("Guide refreshed") } },
            ))
        if (imported != null) {
            guide.add(field("$imported\nImported file. It doesn't update itself."))
            guide.add(buttons(button("Replace") { a.pickGuideFile() }, button("Remove") { a.removeImportedGuide() }))
        }
        card("TV guide", "Built-in XMLTV sources matched by country, refreshed daily.", *guide.toTypedArray())

        card("Backup", "Save profiles, favorites and settings to a file, or bring them back.",
            buttons(
                button("Back up") {
                    pick(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json").putExtra(Intent.EXTRA_TITLE, "lumdotiptv-backup.json"), MainActivity.REQUEST_BACKUP)
                },
                button("Restore") { pick(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), MainActivity.REQUEST_RESTORE) },
            ))

        val hidden = button("Hidden categories") { a.withPin("To change hidden categories") { a.show(Page.HiddenCategories) } }
        if (!store.hasPin) {
            card("Parental lock", "A PIN protects locked channels and titles.", buttons(button("Set PIN") { a.setPin() }, hidden))
        } else {
            val idle = store.lockIdleMinutes
            fun after(minutes: Int, label: String) = button(label, idle == minutes) { a.withPin("To change this") { store.lockIdleMinutes = minutes; a.render() } }
            card("Parental lock", "A PIN protects locked channels and titles.",
                buttons(
                    button("Change PIN") { a.withPin("Your current PIN") { a.window.decorView.post { a.setPin() } } },
                    button("Remove PIN") { a.withPin("To remove the PIN") { store.setPin(null); a.app.lockNow(); a.render() } },
                    hidden,
                ),
                ui.text("Lock again after being unused for:", 16, 10.5, Palette.MUTED),
                buttons(after(5, "5 min"), after(15, "15 min"), after(30, "30 min"), after(0, "Only when the app restarts")))
        }

        card("Language", "App language", buttons(button("English ▾") {}))

        updateCard()

        // TV: Timezone, Metadata, Recently Watched and Language on the left; the rest on the right. Phone: in pairs.
        val left = if (ui.tv) listOf(0, 1, 2, 6, 7) else listOf(0, 1, 4, 5)
        val right = if (ui.tv) listOf(3, 4, 5) else listOf(2, 3, 6, 7)
        fun columnOf(indexes: List<Int>) = ui.column().apply { indexes.forEach { addView(cards[it].size(MATCH, bottom = ui.px(18, 9))) } }
        val both = ui.row(columnOf(left).size(0, weight = 1f), columnOf(right).size(0, weight = 1f, left = ui.px(20, 9)))
        both.gravity = Gravity.TOP
        val scroll = ScrollView(a).apply { addView(both) }
        screen.addView(scroll.size(MATCH, 0, 1f))
        // Choosing a section in column 2 brings its card into view.
        scroll.post { cards.getOrNull(a.settingsSection)?.let { if (a.settingsSection > 0) scroll.smoothScrollTo(0, it.top) } }
        return screen
    }

    /**
     * Two buttons that stay put: checking, and getting what the check found. The second is grey until there is
     * a newer release. Neither is disabled while busy, so the remote's focus stays where it was.
     */
    private fun updateCard() {
        Updates.changed = { if (a.tab == Tab.SETTINGS && !a.isDestroyed) a.render(a.window.decorView.findFocus()?.tag as? String) }
        val s = Updates.state
        val busy = s == UpdateState.Checking || s is UpdateState.Downloading
        val status = when (s) {
            UpdateState.Idle -> null
            UpdateState.Checking -> "Checking…"
            UpdateState.Current -> "You have the latest version."
            is UpdateState.Available -> "Version ${s.release.version} is available."
            is UpdateState.Downloading -> "Downloading version ${s.release.version}…"
            is UpdateState.Ready -> s.note.ifEmpty { "Version ${s.release.version} is downloaded." }
            is UpdateState.Failed -> s.message
        }
        val check = button("Check for updates", tag = "update-check") { if (!busy) a.checkForUpdate() }
        val get: Pair<String, (() -> Unit)?> = when (s) {
            is UpdateState.Available -> "Download and install" to { a.downloadUpdate(s.release) }
            is UpdateState.Downloading -> "Downloading…" to {}
            is UpdateState.Ready -> "Install" to { a.installUpdate(s.release, s.file) }
            is UpdateState.Failed -> "Download and install" to s.release?.let { r -> { a.downloadUpdate(r) } }
            else -> "Download and install" to null
        }
        val install = button(get.first, tag = "update-install") { get.second?.invoke() }
        if (get.second == null) {
            install.isEnabled = false
            install.isFocusable = false
            install.alpha = 0.4f
        }
        // Words go above the buttons: the card is last, and what is below the focused button can be off screen.
        val content = arrayListOf<View>()
        content.add(ui.text("Update channel:", 16, 10.5, Palette.MUTED))
        content.add(buttons(*UpdateChannel.entries.map { channel ->
            button(channel.label, store.updateChannel == channel, "channel:${channel.name}") {
                // A running check or download keeps its channel until it ends.
                if (!busy && store.updateChannel != channel) {
                    store.updateChannel = channel
                    Updates.state = UpdateState.Idle
                    a.render("channel:${channel.name}")
                }
            }
        }.toTypedArray()))
        status?.let { content.add(ui.text(it, 17, 11, lines = 6)) }
        content.add(buttons(check, install))
        card("Update", "Version ${BuildConfig.VERSION_NAME} is installed.", *content.toTypedArray())
    }

    private fun pick(intent: Intent, request: Int) {
        runCatching { a.startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE), request) }
            .onFailure { a.message("This device has no file picker") }
    }

    private fun field(value: String) = ui.text(value, 17, 11, lines = 6).apply {
        background = ui.shape(Palette.BG, ui.px(8, 6), ui.px(2, 1), 0xff2c3936.toInt())
        setPadding(ui.px(14, 10), ui.px(10, 7), ui.px(14, 10), ui.px(10, 7))
    }

    private fun button(label: String, selected: Boolean = false, tag: String = "set:$label", action: () -> Unit) =
        ui.button(label, primary = selected, action = action).apply { this.tag = tag; minimumHeight = ui.px(54, 34) }

    /** Buttons wrap onto further lines when a card is narrow. */
    private fun buttons(vararg views: View): View {
        val box = FlowLayout(a, ui.px(12, 8))
        views.forEach { box.addView(it) }
        return box
    }

    private fun card(title: String, note: String, vararg content: View) {
        val card = ui.column(ui.text(title, 26, 16, serif = true), ui.text(note, 16, 10.5, Palette.MUTED, lines = 3).size(top = ui.px(6, 4)))
        content.forEach { card.addView(it.size(MATCH, top = ui.px(14, 8))) }
        card.background = ui.shape(Palette.PANEL, ui.px(16, 12))
        card.setPadding(ui.px(24, 14), ui.px(20, 12), ui.px(24, 14), ui.px(20, 12))
        cards.add(card)
    }
}

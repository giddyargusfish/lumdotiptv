package tv.lumdot.iptv.ui

import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import tv.lumdot.iptv.*
import tv.lumdot.iptv.data.Kind

val SETTINGS_SECTIONS = listOf("Timezone", "Metadata", "Recently Watched", "TV guide", "Backup", "Parental lock", "Language")

/** The two-column drawer and the content beside it. */
class Shell(private val a: MainActivity) {
    private val ui = a.ui

    fun build(): View {
        val root = ui.row()
        root.gravity = Gravity.TOP
        root.setBackgroundColor(Palette.BG)
        val page = a.page
        val bare = page is Page.Profiles || page is Page.ProfileForm || page is Page.HiddenCategories ||
            ((page is Page.Guide || page is Page.GuideSearch) && !ui.tv)
        if (!bare) {
            root.addView(mainMenu().size(ui.px(240, 76), MATCH))
            root.addView(filterColumn().size(ui.px(if (a.tab == Tab.EVENTS) 285 else 240, 133), MATCH))
        }
        val content = when (page) {
            is Page.Profiles -> ProfilesScreen(a).build()
            is Page.Guide -> GuideScreen(a).build()
            is Page.ProfileForm -> ProfileFormScreen(a).build()
            is Page.GuideSearch -> GuideSearchScreen(a).build()
            is Page.HiddenCategories -> HiddenCategoriesScreen(a).build()
            is Page.Detail -> DetailScreen(a, page.item).build()
            is Page.Home -> when (a.tab) {
                Tab.LIVE -> LiveScreen(a).build()
                Tab.MOVIES, Tab.SERIES -> PosterScreen(a).build()
                Tab.EVENTS -> GuideSearchScreen(a).build()
                Tab.DOWNLOADS -> DownloadsScreen(a).build()
                Tab.SETTINGS -> SettingsScreen(a).build()
            }
        }
        if (!bare) content.setPadding(ui.px(4, 4), ui.px(38, 12), ui.px(36, 12), ui.px(10, 4))
        root.addView(content.size(0, MATCH, 1f))
        return root
    }

    private fun mainMenu(): View {
        val c = ui.column()
        c.setPadding(ui.px(20, 4), ui.px(30, 10), ui.px(20, 4), ui.px(24, 4))
        val name = a.app.profile?.name ?: "Profiles"
        val avatar = ui.text(name.take(1).uppercase(), 22, 13, Palette.ON_ACCENT, bold = true)
        avatar.gravity = Gravity.CENTER
        avatar.background = ui.shape(Palette.ACCENT, ui.px(60, 40))
        avatar.size(ui.px(46, 28), ui.px(46, 28))
        val chip = if (ui.tv) {
            val logo = android.text.SpannableString("LumdotIPTV")
            logo.setSpan(android.text.style.ForegroundColorSpan(Palette.ACCENT), 0, 6, 0)
            c.addView(ui.text(logo, 28, 0, bold = true).size(left = ui.px(6, 0), bottom = ui.px(24, 0)))
            ui.row(avatar, ui.column(ui.text(name, 19, 0), ui.text("Profiles ›", 15, 0, Palette.MUTED)).size(0, weight = 1f, left = ui.px(14, 0))).apply {
                setPadding(ui.px(12, 0), ui.px(12, 0), ui.px(12, 0), ui.px(12, 0))
                background = ui.focusable(Palette.PANEL)
            }
        } else {
            ui.column(avatar, ui.text("Profiles", 0, 9.5, Palette.MUTED).size()).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                background = ui.focusable(0)
                setPadding(0, ui.px(0, 2), 0, ui.px(0, 2))
            }
        }
        chip.tag = "profiles"
        ui.click(chip) { a.show(Page.Profiles) }
        c.addView(chip.size(MATCH, bottom = ui.px(14, 2)))

        for (t in Tab.values()) {
            val on = t == a.tab
            val color = if (on) Palette.TEXT else 0xffc3ceca.toInt()
            val item = if (ui.tv) {
                ui.row(ui.icon(t.icon, 28, 0, color), ui.text(t.label, 23, 0, color).size(left = ui.px(16, 0))).apply { setPadding(ui.px(18, 0), 0, 0, 0) }
            } else {
                ui.column(ui.icon(t.icon, 0, 18, color), ui.text(t.label, 0, 9.5, color).size(top = ui.px(0, 3))).apply { gravity = Gravity.CENTER }
            }
            item.background = if (on) marked() else ui.focusable(0)
            item.tag = "nav:${t.name}"
            ui.click(item) { a.go(t) }
            // Phone rows share the height so all of them always fit.
            c.addView(if (ui.tv) item.size(MATCH, ui.px(66, 0), bottom = ui.px(4, 0)) else item.size(MATCH, 0, 1f))
        }
        if (ui.tv) {
            c.addView(View(a).size(MATCH, 0, 1f))
            c.addView(ui.text("YOUR SOURCES.\nYOUR SCREEN.", 15, 0, Palette.MUTED, bold = true, lines = 2).apply { letterSpacing = 0.08f }.size(left = ui.px(6, 0)))
        }
        return c
    }

    /** Selected main-menu row: tinted, with an accent bar at the start. */
    private fun marked(): android.graphics.drawable.Drawable {
        val bar = ui.shape(Palette.ACCENT, ui.px(12, 8))
        val body = ui.shape(Palette.SELECTED, ui.px(12, 8))
        val layers = LayerDrawable(arrayOf(bar, body))
        layers.setLayerInset(1, ui.px(5, 3), 0, 0, 0)
        val states = android.graphics.drawable.StateListDrawable()
        states.addState(intArrayOf(android.R.attr.state_focused), ui.shape(Palette.SELECTED, ui.px(12, 8), ui.px(4, 2)))
        states.addState(intArrayOf(), layers)
        return states
    }

    private fun entries(): List<Pair<String, Boolean>> = when (a.tab) {
        Tab.LIVE -> {
            val radio = a.app.profile?.type == tv.lumdot.iptv.data.SourceType.STALKER && a.app.visible(Kind.LIVE).any { it.radio }
            (listOf(Filters.ALL, Filters.FAVORITES, Filters.WATCHED, Filters.ADDED) + (if (radio) listOf(Filters.RADIO) else emptyList())).map { it to false } +
                a.app.categories(Kind.LIVE).map { it to true }
        }
        Tab.MOVIES, Tab.SERIES -> listOf(Filters.ALL, Filters.FAVORITES, Filters.WATCHED, Filters.ADDED).map { it to false } +
            a.app.categories(a.tab.kind).map { it to true }
        Tab.EVENTS -> GuideSearchScreen.CATEGORIES.map { it to false }
        Tab.DOWNLOADS -> listOf("All", "Live TV", "Movies", "Series").map { it to false }
        Tab.SETTINGS -> SETTINGS_SECTIONS.map { it to false }
    }

    private fun filterColumn(): View {
        val list = RecyclerView(a)
        list.tag = "category-list"
        list.layoutManager = LinearLayoutManager(a)
        list.itemAnimator = null
        list.isVerticalScrollBarEnabled = false
        list.setPadding(ui.px(18, 4), ui.px(40, 12), ui.px(18, 4), ui.px(24, 6))
        val kind = a.tab.kind
        val profile = a.app.profile?.id.orEmpty()
        val shown = entries().toMutableList()
        if ((a.tab == Tab.LIVE || a.tab == Tab.MOVIES || a.tab == Tab.SERIES) && a.app.hasHidden(kind)) shown.add(1, Filters.HIDDEN to false)
        val lockedGroups = a.app.store.lockedCategories(profile, kind)
        val picked = a.filter
        val showLocked = a.tab != Tab.EVENTS && a.tab != Tab.DOWNLOADS && a.tab != Tab.SETTINGS && a.app.store.hasPin && !a.app.unlocked &&
            (a.app.store.locked(profile, kind).isNotEmpty() || lockedGroups.isNotEmpty())
        if (showLocked) shown.add("" to false)
        list.adapter = Rows({ shown }) { entry, index ->
            if (showLocked && index == shown.lastIndex) {
                val footer = ui.column()
                footer.addView(View(a).apply { setBackgroundColor(0xff2c3936.toInt()) }.size(MATCH, maxOf(1, ui.px(2, 1)), top = ui.px(10, 4), bottom = ui.px(6, 3)))
                val row = ui.row(ui.icon(Icon.LOCK, 24, 14), ui.text("Show locked", 23, 12.5).size(left = ui.px(12, 7)))
                row.minimumHeight = ui.px(70, 32)
                row.setPadding(ui.px(18, 10), 0, ui.px(12, 6), 0)
                row.background = ui.focusable(0)
                row.tag = "showlocked"
                ui.click(row) { a.withPin("To show locked items") { a.app.unlock(); a.render("filter:${Filters.HIDDEN}") } }
                footer.addView(row.size(MATCH))
                return@Rows footer
            }
            val (name, category) = entry
            val on = if (a.tab == Tab.SETTINGS) index == a.settingsSection else name == picked
            val amount = if (a.tab == Tab.EVENTS) GuideSearchScreen.countOf(name) else null
            val row = ui.text(if (amount == null) name else "$name  $amount", 23, 12.5, if (on) Palette.ACCENT else Palette.TEXT, bold = on, lines = 2)
            row.gravity = Gravity.CENTER_VERTICAL
            row.minHeight = ui.px(70, 32)
            row.setPadding(ui.px(18, 10), ui.px(6, 2), ui.px(12, 6), ui.px(6, 2))
            row.background = ui.focusable(if (on) Palette.SELECTED else 0)
            row.tag = "filter:$name"
            ui.click(row) {
                a.eventOpen = null
                if (a.tab == Tab.SETTINGS) { a.settingsSection = index; a.show(Page.Home) } else a.pick(name)
            }
            if (!category && name == Filters.HIDDEN && a.tab != Tab.SETTINGS) row.setOnLongClickListener {
                ui.dropdown(row, listOf(
                    MenuEntry("Lock again", Icon.LOCK) { a.app.lockNow(); a.panel = null; a.page = Page.Home; a.filters[a.tab] = Filters.ALL; a.render("filter:${Filters.ALL}") },
                    MenuEntry("Close", Icon.CLOSE) {},
                ))
                true
            }
            if (category) row.setOnLongClickListener {
                val locked = name in a.app.store.lockedCategories(profile, kind)
                ui.dropdown(row, listOf(
                    MenuEntry(if (locked) "Unlock" else "Lock", Icon.LOCK) {
                        a.app.store.toggleCategoryLock(profile, kind, name)
                        if (!locked && a.filter == name && a.app.store.hasPin && !a.app.unlocked) a.filters[a.tab] = Filters.ALL
                        a.panel = null
                        a.render()
                    },
                    MenuEntry("Close", Icon.CLOSE) {},
                ))
                true
            }
            if (category && name in lockedGroups) {
                row.setCompoundDrawables(null, null, IconDrawable(if (a.app.unlocked) Icon.UNLOCK else Icon.LOCK, if (a.app.unlocked) Palette.ACCENT else Palette.MUTED, ui.px(22, 13)), null)
            }
            row
        }
        val index = if (a.tab == Tab.SETTINGS) a.settingsSection else shown.indexOfFirst { it.first == picked }
        if (index >= 5) list.scrollToPosition(index)
        return list
    }
}

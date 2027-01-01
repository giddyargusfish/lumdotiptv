package tv.lumdot.iptv.ui

import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import tv.lumdot.iptv.*
import tv.lumdot.iptv.epg.Follow
import tv.lumdot.iptv.epg.Sports

/** What to follow (sports, leagues, teams, players) and the optional match data. */
class FollowScreen(private val a: MainActivity) {
    private val ui = a.ui

    fun build(): View {
        val store = a.app.store
        val profile = a.app.profile?.id.orEmpty()
        val followed = store.follows(profile)
        val page = ui.column()

        fun toggle(follow: Follow, tagged: String) { store.toggleFollow(profile, follow.save()); a.render(tagged) }
        fun chip(label: String, follow: Follow): View {
            val on = follow.save() in followed
            val tagged = "follow:${follow.save()}"
            return ui.button(label, if (on) Icon.CHECK else Icon.PLUS, primary = on) { toggle(follow, tagged) }.apply { tag = tagged }
        }
        fun strip(chips: List<View>): View {
            val row = ui.row()
            chips.forEach { row.addView(it.size(WRAP, ui.px(56, 36), right = ui.px(10, 6))) }
            return HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(row) }
        }
        fun heading(text: String) = ui.text(text, 25, 13.5, bold = true).also { page.addView(it.size(top = ui.px(22, 12), bottom = ui.px(8, 4))) }

        val back = ui.button("", Icon.BACK) { a.onBackPressed() }.apply { tag = "back" }
        val screen = ui.column(ui.row(back.size(ui.px(60, 40), ui.px(60, 40)), ui.text("Follow", 40, 22, serif = true).size(left = ui.px(20, 10))))

        heading("Following")
        val mine = followed.mapNotNull(Follow::load).sortedWith(compareBy({ it.kind }, { it.name }))
        if (mine.isEmpty()) page.addView(ui.text("Nothing yet. What you follow gets its own row on the Events page.", 21, 12, Palette.MUTED, lines = 2))
        else page.addView(strip(mine.map { f ->
            ui.button("${f.name} · ${f.kind.label}", Icon.CLOSE) { toggle(f, "content") }.apply { tag = "unfollow:${f.save()}" }
        }))

        heading("A team or player")
        var name = ""
        val field = ui.field("", "Name, as TV listings write it", "follow-name") { name = it }
        fun add(kind: Follow.Kind) {
            val typed = name.trim().replace("|", " ")
            if (typed.length < 2) { a.message("Type a name first"); return }
            if (Follow(kind, typed).save() !in followed) store.toggleFollow(profile, Follow(kind, typed).save())
            a.render("content")
        }
        page.addView(ui.row(field.size(ui.px(620, 220), WRAP),
            ui.button("Add team", Icon.PLUS) { add(Follow.Kind.TEAM) }.apply { tag = "add-team" }.size(WRAP, ui.px(64, 40), left = ui.px(14, 8)),
            ui.button("Add player", Icon.PLUS) { add(Follow.Kind.PLAYER) }.apply { tag = "add-player" }.size(WRAP, ui.px(64, 40), left = ui.px(10, 6))))

        for (sport in Sports.ALL) {
            heading(sport.name)
            page.addView(strip(listOf(chip("All ${sport.name.lowercase().replace("american", "American")}", Follow(Follow.Kind.SPORT, sport.name))) +
                sport.leagues.map { chip(it.name, Follow(Follow.Kind.LEAGUE, it.name)) }))
        }

        heading("Match data (optional)")
        fun note(text: String) = ui.text(text, 20, 11.5, Palette.MUTED, lines = 4).also { page.addView(it.size(MATCH, bottom = ui.px(10, 6))) }
        note("The TV guide is enough on its own. These add kickoff and race times, matched to your channels.")
        var key = store.footballKey
        val keyField = ui.field(key, "football-data.org key (free plan)", "football-key", password = true) { key = it }
        page.addView(ui.row(keyField.size(ui.px(620, 220), WRAP), ui.button("Save key") {
            store.footballKey = key.trim()
            GuideSearchScreen.dataProblem = null
            if (key.isBlank()) GuideSearchScreen.fixturesOf(a).clear()
            a.message(if (key.isBlank()) "Key removed" else "Saved")
        }.apply { tag = "save-key" }.size(WRAP, ui.px(64, 40), left = ui.px(14, 8))).size(MATCH, bottom = ui.px(10, 6)))
        note("Get a free key at football-data.org/client/register. Football data provided by the Football-Data.org API.")
        val f1 = store.formula1
        page.addView(ui.row(ui.button("Formula 1 calendar", if (f1) Icon.CHECK else Icon.PLUS, primary = f1) {
            store.formula1 = !f1; a.render("f1")
        }.apply { tag = "f1" }.size(WRAP, ui.px(64, 40))).size(MATCH, bottom = ui.px(8, 4)))
        note("From the Jolpica F1 project (CC BY-NC-SA 4.0). No key needed.")

        val scroll = ScrollView(a)
        scroll.addView(page)
        scroll.tag = "follow-page"
        screen.addView(scroll.size(MATCH, 0, 1f))
        return screen
    }
}

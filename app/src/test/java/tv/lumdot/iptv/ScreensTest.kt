package tv.lumdot.iptv

import tv.lumdot.iptv.ui.resumeUpdate
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.lumdot.iptv.data.*
import tv.lumdot.iptv.record.*
import tv.lumdot.iptv.ui.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ScreensTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val out = File(System.getenv("LUMDOT_SHOTS") ?: "build/shots").apply { mkdirs() }

    private val names = listOf("Aurora News", "Civic One", "Fieldside Sports [FHD]", "Motion Arena", "Horizon Kids", "Kitchen Lab", "Atlas Docs", "Night Music")
    private val shows = listOf("Global Window", "City Hall Live", "Cup Final: Rovers v United", "Grand Prix Qualifying", "Moon Scouts", "Holiday Table", "Deep Rivers", "New Year Concert")

    private fun seed() {
        val now = System.currentTimeMillis()
        val f = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
        val xml = File(context.filesDir, "g.xml")
        xml.writeText("<tv>" + names.indices.joinToString("") { i ->
            (-4..6).joinToString("") { k ->
                val s = (now / 1_800_000) * 1_800_000 + k * 3_600_000L
                "<programme channel=\"c$i\" start=\"${f.format(Date(s))}\" stop=\"${f.format(Date(s + 3_600_000))}\"><title>${if (k == 0) shows[i] else "Programme ${k + 5}"}</title></programme>"
            }
        } + "</tv>")
        val m3u = File(context.filesDir, "p.m3u")
        val groups = listOf("News", "News", "Sports", "Sports", "Kids", "Entertainment", "Documentaries", "Music")
        m3u.writeText("#EXTM3U\n" + names.indices.joinToString("") { i ->
            "#EXTINF:-1 tvg-id=\"c$i\" group-title=\"${groups[i]}\" tvg-logo=\"x\" added=\"${1000 + i}\" ${if (i == 0) "catchup=\"shift\" catchup-days=\"2\"" else ""},${names[i]}\nhttp://example.invalid/live/$i.ts\n"
        } + listOf("Black Water", "North Line", "Paper Moon", "Red Orchard", "Night Ferry", "Salt Road", "The Long Thaw").joinToString("") {
            "#EXTINF:-1 group-title=\"Drama\" added=\"5\",$it\nhttp://example.invalid/movie/$it.mp4\n"
        } + (1..4).joinToString("") { "#EXTINF:-1 group-title=\"Crime\",Harbor S01 E0$it\nhttp://example.invalid/series/h$it.mp4\n" })
        m3u.appendText("#EXTINF:-1 group-title=\"Sports\",UK| FIELDSIDE SPORTS 4K\nhttp://example.invalid/live/90.ts\n#EXTINF:-1 group-title=\"Sports\",VIP| UK: Fieldside Sports HD\nhttp://example.invalid/live/91.ts\n")
        val store = Store(context)
        store.saveProfile(Profile("p1", SourceType.M3U_FILE, "Home IPTV", m3u.path))
        store.saveProfile(Profile("p2", SourceType.XTREAM, "Sports pack", "http://example.invalid"))
        store.toggleFavorite("p1", Kind.LIVE, "http://example.invalid/live/0.ts")
        store.toggleFavorite("p1", Kind.MOVIE, "http://example.invalid/movie/Black Water.mp4")
        store.setGuideSynced("p1", now)
        val db = tv.lumdot.iptv.epg.GuideDb(context)
        xml.inputStream().use { input ->
            tv.lumdot.iptv.epg.Xmltv.parse(input, now - 86_400_000, now + 86_400_000, { _, _ -> true }) { p ->
                db.add("p1", "http://example.invalid/live/${p.channel.drop(1)}.ts", 0, "t", p)
            }
        }
        db.close()
        val jobs = Jobs(context)
        fun job(t: JobType, s: JobState, title: String, detail: String) = jobs.save(Job(type = t, state = s, title = title, detail = detail,
            profile = "p1", itemId = title, bytes = 610_000_000, total = 1_000_000_000, start = now + 3_600_000, end = now + 7_200_000))
        job(JobType.MOVIE, JobState.PAUSED, "North Line", "")
        job(JobType.MOVIE, JobState.DONE, "Black Water", "")
        job(JobType.RECORDING, JobState.SCHEDULED, "Post-match Show", "Fieldside Sports")
    }

    private fun settle() = repeat(40) { Thread.sleep(25); shadowOf(Looper.getMainLooper()).idle() }

    private fun shoot(activity: MainActivity, name: String) {
        settle()
        activity.window.decorView.findViewWithTag<View>("record-dot")?.alpha = 1f
        settle()
        val root = activity.window.decorView
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tour(prefix: String) {
        // A TV has no touch mode: focus behaves as with a remote.
        if (prefix == "tv") androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        seed()
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        shoot(a, "$prefix-1-live")
        a.panel = a.app.visible(Kind.LIVE).first(); a.render("open"); shoot(a, "$prefix-2-panel")
        a.panel = null; a.show(Page.Guide); shoot(a, "$prefix-3-guide")
        a.page = Page.Home; a.go(Tab.MOVIES); shoot(a, "$prefix-4-movies")
        a.show(Page.Detail(a.app.visible(Kind.MOVIE).first())); shoot(a, "$prefix-5-movie")
        a.go(Tab.SERIES); a.show(Page.Detail(a.app.visible(Kind.SERIES).first())); shoot(a, "$prefix-6-series")
        a.go(Tab.DOWNLOADS); shoot(a, "$prefix-7-downloads")
        a.go(Tab.SETTINGS); shoot(a, "$prefix-8-settings")
        // The Update card: before a check, and with a newer release on offer.
        a.settingsSection = 7; a.render(); settle()
        fun at(tag: String) = a.window.decorView.findViewWithTag<View>(tag)
        assert(!at("update-install").isEnabled) { "install enabled before a check" }
        if (prefix == "tv") assert(at("update-check").requestFocus()) { "check not focusable" }
        // The card is the last one; bring the whole of it into the picture.
        fun toEnd() { settle(); var v: android.view.ViewParent = at("update-check").parent
            while (v !is android.widget.ScrollView) v = v.parent
            v.scrollTo(0, v.getChildAt(0).height) }
        toEnd(); shoot(a, "$prefix-8d-update")
        at("channel:PRERELEASE").performClick(); settle()
        assert(a.app.store.updateChannel == tv.lumdot.iptv.data.UpdateChannel.PRERELEASE) { "channel not kept" }
        if (prefix == "tv") assert(a.window.decorView.findFocus()?.tag == "channel:PRERELEASE") { "channel focus: ${a.window.decorView.findFocus()?.tag}" }
        a.app.store.updateChannel = tv.lumdot.iptv.data.UpdateChannel.STABLE; a.render(); settle()
        if (prefix == "tv") assert(at("update-check").requestFocus())
        val newer = tv.lumdot.iptv.data.Release("0.5.1", "https://example.invalid/a.apk", 1, "")
        tv.lumdot.iptv.data.Updates.set(tv.lumdot.iptv.data.UpdateState.Available(newer))
        toEnd(); shoot(a, "$prefix-8e-update-found")
        assert(at("update-install").isEnabled) { "install still grey" }
        if (prefix == "tv") assert(a.window.decorView.findFocus()?.tag == "update-check") { "update focus: ${a.window.decorView.findFocus()?.tag}" }
        // Install without the permission goes straight to the switch, then carries on when the viewer is back.
        val apk = File(context.filesDir, "u.apk").apply { writeText("x") }
        tv.lumdot.iptv.data.Updates.set(tv.lumdot.iptv.data.UpdateState.Ready(newer, apk))
        toEnd(); shoot(a, "$prefix-8f-update-ready")
        val shadow = org.robolectric.Shadows.shadowOf(a)
        while (shadow.nextStartedActivity != null) Unit
        org.robolectric.Shadows.shadowOf(a.packageManager).setCanRequestPackageInstalls(false)
        at("update-install").performClick()
        val asked = shadow.nextStartedActivity
        assert(asked?.action == android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES) { "opened ${asked?.action}" }
        assert(asked!!.dataString == "package:${context.packageName}") { "data ${asked.dataString}" }
        val waiting = context.getSharedPreferences("update-pending", 0)
        assert(waiting.getString("version", null) == "0.5.1") { "nothing waiting" }
        org.robolectric.Shadows.shadowOf(a.packageManager).setCanRequestPackageInstalls(true)
        tv.lumdot.iptv.data.Updates.state = tv.lumdot.iptv.data.UpdateState.Idle
        val sessions = a.packageManager.packageInstaller.allSessions.size
        a.resumeUpdate(); settle()
        assert(waiting.getString("version", null) == null) { "still waiting" }
        assert(a.packageManager.packageInstaller.allSessions.size > sessions || tv.lumdot.iptv.data.Updates.state is tv.lumdot.iptv.data.UpdateState.Ready) { "install not resumed" }
        tv.lumdot.iptv.data.Updates.state = tv.lumdot.iptv.data.UpdateState.Idle; a.settingsSection = 0; a.render()
        tv.lumdot.iptv.epg.GuideImport.file(context).apply { parentFile!!.mkdirs(); writeText("<tv/>") }
        a.app.store.importedGuideName = "LumdotIPTV-my-channels.xml.gz"; a.render(); shoot(a, "$prefix-8b-imported")
        a.settingsSection = 3; a.render()
        a.settingsSection = 0; a.app.store.importedGuideName = null; tv.lumdot.iptv.epg.GuideImport.file(context).delete()
        a.show(Page.Profiles); shoot(a, "$prefix-9-profiles")

        // Screens approved in the second round.
        a.editProfile(null); a.draft!!.server = "http://example.invalid"; a.draft!!.name = "Home IPTV"
        a.draft!!.steps = listOf(Step(StepState.OK, "Reached the server"), Step(StepState.FAILED, "Sign in failed", "The server rejected this username or password"), Step(StepState.WAITING, "Load channel list"))
        a.render(); shoot(a, "$prefix-10-form")
        a.window.decorView.findViewWithTag<View>("chip:M3U").performClick(); settle(); shoot(a, "$prefix-10m-form-m3u")
        a.window.decorView.findViewWithTag<View>("content").performClick(); settle()
        a.draft = null; a.page = Page.Home; a.go(Tab.LIVE)
        a.go(Tab.EVENTS); shoot(a, "$prefix-11-events")
        val card = a.window.decorView.findViewsByPrefix("event:").first { (it.tag as String).contains("Cup Final") }
        card.performClick(); shoot(a, "$prefix-11a-channels")
        // The remote starts on a channel, and Back returns to the same card.
        if (prefix == "tv") assert((a.window.decorView.findFocus()?.tag as? String)?.startsWith("carrier:") == true) { "channel focus: ${a.window.decorView.findFocus()}" }
        val opened = a.eventOpen!!.tag
        assert(a.eventOpen!!.channels.map { it.channel.name }.containsAll(listOf("Fieldside Sports [FHD]", "UK| FIELDSIDE SPORTS 4K", "VIP| UK: Fieldside Sports HD")))
        a.onBackPressed(); assert(a.eventOpen == null && a.tab == Tab.EVENTS)
        settle(); if (prefix == "tv") assert(a.window.decorView.findFocus()?.tag == opened) { "card focus: ${a.window.decorView.findFocus()?.tag}" }
        assert(a.window.decorView.findViewWithTag<View>("category-list") == null) { "side list still on Events" }
        a.pick(Filters.ALL); a.guideQuery = "cup"; a.render(); shoot(a, "$prefix-11c-search")
        a.onBackPressed(); assert(a.guideQuery.isEmpty() && a.tab == Tab.EVENTS && !a.isFinishing)
        a.guideQuery = ""; a.go(Tab.LIVE); shoot(a, "$prefix-11d-live")
        // An event about to begin gets its own row, and a favourite channel's event leads its row with a heart.
        val soon = System.currentTimeMillis() + 30 * 60_000
        a.app.guide.add("p1", "http://example.invalid/live/3.ts", 0, "t", tv.lumdot.iptv.data.Programme("c3", soon, soon + 3_600_000, "Grand Prix Sprint"))
        a.app.store.toggleFavorite("p1", Kind.LIVE, "http://example.invalid/live/3.ts")
        a.go(Tab.EVENTS); shoot(a, "$prefix-11e-soon")
        fun View.texts(): List<String> = listOfNotNull((this as? android.widget.TextView)?.text?.toString()) +
            (if (this is android.view.ViewGroup) (0 until childCount).flatMap { getChildAt(it).texts() } else emptyList())
        assert(a.window.decorView.texts().any { it.startsWith("Starting soon") }) { "no Starting soon row" }
        assert(a.window.decorView.findViewsByPrefix("favorite-mark").isNotEmpty())
        val firstLive = a.window.decorView.findViewsByPrefix("event:").first().texts()
        assert(firstLive.any { it.startsWith("Grand Prix Qualifying") }) { "favourite not first: $firstLive" }
        // A coming event offers a reminder, which can be set and taken back.
        a.window.decorView.findViewsByPrefix("event:").first { (it.tag as String).contains("Sprint") }.performClick(); settle()
        a.window.decorView.findViewWithTag<View>("remind").performClick(); settle(); shoot(a, "$prefix-30-remind")
        val reminder = tv.lumdot.iptv.record.Reminders.id("p1", "Grand Prix Sprint", a.eventOpen!!.start)
        assert(tv.lumdot.iptv.record.Reminders.get(context, reminder)?.channel == "http://example.invalid/live/3.ts")
        tv.lumdot.iptv.record.Reminders.restore(context)
        assert(tv.lumdot.iptv.record.Reminders.get(context, reminder) != null)
        a.reminderDue(tv.lumdot.iptv.record.Reminders.get(context, reminder)!!); shootDialog("$prefix-31-due")
        org.robolectric.shadows.ShadowDialog.getLatestDialog().dismiss()
        a.window.decorView.findViewWithTag<View>("remind").performClick(); settle()
        assert(tv.lumdot.iptv.record.Reminders.get(context, reminder) == null)
        a.onBackPressed(); settle()
        // A match list entry is tied to the programme and channel that name both sides.
        val format = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        java.io.File(context.filesDir, "fixtures").apply { mkdirs() }.resolve("football.json").writeText(
            """{"matches":[{"utcDate":"${format.format(java.util.Date())}","status":"TIMED","competition":{"code":"PL"},"homeTeam":{"name":"Rovers FC","shortName":"Rovers"},"awayTeam":{"name":"United FC","shortName":"United"}}]}""")
        a.app.store.footballKey = "test"
        a.window.decorView.findViewWithTag<View>("follow").performClick(); settle()
        a.window.decorView.findViewWithTag<View>("follow:LEAGUE|Premier League").performClick(); settle()
        a.window.decorView.findViewWithTag<View>("follow:LEAGUE|Formula 1").performClick(); settle(); shoot(a, "$prefix-35-follow")
        a.onBackPressed(); settle(); shoot(a, "$prefix-36-following")
        val top = a.window.decorView.findViewWithTag<View>("switch:special").parent as android.view.ViewGroup
        val row = (0 until top.childCount).mapNotNull { top.getChildAt(it).tag }
        org.junit.Assert.assertEquals(listOf("switch:special", "switch:movies", "switch:sports", "view-list", "view-calendar", "follow", "search-open"), row)
        // Search takes the place of List, Calendar and Follow; the three cards stay.
        a.window.decorView.findViewWithTag<View>("search-open").performClick(); settle(); shoot(a, "$prefix-37-searchopen")
        for (gone in listOf("view-list", "view-calendar", "follow")) assert(a.window.decorView.findViewWithTag<View>(gone) == null) { "$gone still shown" }
        assert(a.window.decorView.findViewWithTag<View>("switch:movies") != null)
        a.onBackPressed(); settle()
        assert(a.window.decorView.findViewWithTag<View>("view-list") != null)
        assert(a.window.decorView.texts().any { it.startsWith("Following: Premier League") }) { "no followed row: " + a.window.decorView.texts() }
        a.window.decorView.findViewWithTag<View>("view-calendar").performClick(); settle(); shoot(a, "$prefix-34-calendar")
        assert(a.window.decorView.findViewsByPrefix("event:").isNotEmpty()) { "nothing on today" }
        a.window.decorView.findViewWithTag<View>("view-list").performClick(); settle()
        a.window.decorView.findViewWithTag<View>("switch:sports").performClick(); settle()
        assert(a.window.decorView.findViewsByPrefix("event:").none { (it.tag as String).contains("Sprint") }) { "sports still shown" }
        a.window.decorView.findViewWithTag<View>("switch:sports").performClick(); settle()
        a.app.store.footballKey = ""
        a.go(Tab.LIVE); settle(); shoot(a, "$prefix-32-favorites")
        assert(a.window.decorView.findViewsByPrefix("fav:").isNotEmpty())
        a.app.guide.clear("p1"); a.app.store.setGuideSynced("p1", System.currentTimeMillis() - 3 * 3_600_000L)
        a.go(Tab.EVENTS); settle(); shoot(a, "$prefix-33-noevents")
        assert(a.window.decorView.findViewWithTag<View>("sync").visibility == View.VISIBLE)
        a.app.guide.add("p1", "http://example.invalid/live/3.ts", 0, "t", tv.lumdot.iptv.data.Programme("c3", soon, soon + 3_600_000, "Grand Prix Sprint"))
        a.app.store.toggleFavorite("p1", Kind.LIVE, "http://example.invalid/live/3.ts"); a.go(Tab.LIVE); settle()
        a.app.store.setPin("1234"); a.app.store.toggleLock("p1", Kind.LIVE, "http://example.invalid/live/1.ts")
        a.go(Tab.LIVE); shoot(a, "$prefix-12-hidden")
        assert(a.app.visible(Kind.LIVE).none { it.name == "Civic One" })
        a.app.unlock(); a.render(); shoot(a, "$prefix-13-unlocked")
        a.filters[Tab.LIVE] = Filters.HIDDEN; a.render(); shoot(a, "$prefix-13b-hidden")
        assert(a.filter == Filters.HIDDEN)
        a.app.lockNow(); assert(a.filter == Filters.ALL); a.app.unlock(); a.filters.clear()
        a.show(Page.HiddenCategories); shoot(a, "$prefix-14-hiddencats")
        a.page = Page.Home; a.go(Tab.SERIES); a.show(Page.Detail(a.app.visible(Kind.SERIES).first())); shoot(a, "$prefix-15-season")
        a.go(Tab.LIVE); a.filters[Tab.LIVE] = Filters.WATCHED; a.render(); shoot(a, "$prefix-16-empty")
        a.filters.clear()
        a.openCatchup(a.app.visible(Kind.LIVE).first()); shoot(a, "$prefix-17-catchup")
        a.page = Page.Home; a.go(Tab.LIVE)
        a.pinDialog("Enter PIN", "To show locked items") { null }; shootDialog("$prefix-18-pin")
        a.timezonePicker(); shootDialog("$prefix-19-zone")
        a.changeGuide(a.app.visible(Kind.LIVE).first()); shootDialog("$prefix-20-changeguide")
        a.guideLinks(); shootDialog("$prefix-21-links")
        a.go(Tab.DOWNLOADS); settle()
        a.window.decorView.findViewWithTag<View>("job:" + a.app.jobs.all().first().id).performLongClick(); settle()
        a.recordNow(a.app.visible(Kind.LIVE).first()); settle()
        a.panel = a.app.visible(Kind.LIVE).first(); a.go(Tab.LIVE); a.panel = a.app.visible(Kind.LIVE).first(); a.render("open"); shoot(a, "$prefix-22-recording")
        a.panel = null; a.go(Tab.LIVE); shoot(a, "$prefix-25-dot-live")
        a.show(Page.Guide); shoot(a, "$prefix-26-dot-guide")
        a.page = Page.Home; a.go(Tab.MOVIES); shoot(a, "$prefix-27-dot-movies")
        val film = a.app.visible(Kind.MOVIE).first()
        a.setWatched(film, true); settle()
        assert(film.id in a.app.store.watched("p1"))
        a.holdMenu(a.window.decorView.findViewWithTag<View>("item:${film.id}") ?: a.window.decorView, film); settle()
        a.show(Page.Profiles); shoot(a, "$prefix-28-dot-profiles")
        a.page = Page.Home; a.go(Tab.SERIES); a.show(Page.Detail(a.app.visible(Kind.SERIES).first())); shoot(a, "$prefix-29-dot-series")
        a.page = Page.Home; a.go(Tab.LIVE)
        a.noPlayer(); shootDialog("$prefix-23-noplayer")
        a.app.store.removeProfile("p1"); a.app.store.removeProfile("p2"); a.app.open(null); a.panel = null; a.show(Page.Profiles); shoot(a, "$prefix-24-first")
    }

    private fun shootDialog(name: String) {
        settle()
        val d = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        val root = d.window!!.decorView
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply { drawColor(0xff0c1110.toInt()); root.draw(this) }
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        d.dismiss()
    }

    @Test @Config(qualifiers = "w960dp-h540dp-land-television-xhdpi") fun largeCategoryDrawerOnlyBindsVisibleRows() {
        val playlist = File(context.filesDir, "large.m3u").apply {
            bufferedWriter().use { out ->
                out.appendLine("#EXTM3U")
                repeat(350) { i -> out.appendLine("#EXTINF:-1 group-title=\"Group $i\" tvg-logo=\"x\",Channel $i\nhttp://example.invalid/live/$i.ts") }
            }
        }
        Store(context).apply {
            saveProfile(Profile("large", SourceType.M3U_FILE, "Synthetic", playlist.path))
            setGuideSynced("large", System.currentTimeMillis())
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        settle()
        val list = a.findViewWithTag<androidx.recyclerview.widget.RecyclerView>("category-list")
        org.junit.Assert.assertEquals(354, list.adapter!!.itemCount)
        org.junit.Assert.assertTrue("only viewport rows should be attached: ${list.childCount}", list.childCount in 1..30)
        println("PERF sidebar-bound ${list.childCount} of ${list.adapter!!.itemCount}")
        a.pick("Group 349")
        settle()
        org.junit.Assert.assertEquals("Channel 349", a.app.filtered(Kind.LIVE, a.filter).single().name)
        org.junit.Assert.assertNotNull(a.findViewWithTag<View>("filter:Group 349"))
        controller.pause().stop().destroy()
    }

    private fun <T : View> MainActivity.findViewWithTag(tag: String): T = window.decorView.findViewWithTag(tag)

    @Test @Config(qualifiers = "w960dp-h540dp-land-television-xhdpi") fun tv() = tour("tv")
    @Test @Config(qualifiers = "w915dp-h412dp-land-xhdpi") fun phone() = tour("ph")

    private fun View.findViewsByPrefix(prefix: String): List<View> =
        (if ((tag as? String)?.startsWith(prefix) == true) listOf(this) else emptyList()) +
            (if (this is android.view.ViewGroup) (0 until childCount).flatMap { getChildAt(it).findViewsByPrefix(prefix) } else emptyList())
}

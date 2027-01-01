package tv.lumdot.iptv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.lumdot.iptv.data.Fixture
import tv.lumdot.iptv.data.Fixtures
import tv.lumdot.iptv.epg.EventKind
import tv.lumdot.iptv.epg.Events
import tv.lumdot.iptv.epg.FixtureMatch
import tv.lumdot.iptv.epg.Follow

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EventsHubTest {
    @get:Rule val folder = TemporaryFolder()

    private val football = """{"matches":[
        {"utcDate":"2026-04-12T15:30:00Z","status":"TIMED","competition":{"code":"PL","name":"Premier League"},
         "homeTeam":{"name":"Arsenal FC","shortName":"Arsenal"},"awayTeam":{"name":"Chelsea FC","shortName":"Chelsea"}},
        {"utcDate":"2026-04-19T00:00:00Z","status":"SCHEDULED","competition":{"code":"PL"},"homeTeam":{"name":"A"},"awayTeam":{"name":"B"}},
        {"utcDate":"2026-04-19T12:00:00Z","status":"POSTPONED","competition":{"code":"PL"},"homeTeam":{"name":"A"},"awayTeam":{"name":"B"}}]}"""

    private val formula1 = """{"MRData":{"RaceTable":{"Races":[{"raceName":"British Grand Prix","date":"2026-07-05","time":"14:00:00Z",
        "Qualifying":{"date":"2026-07-04","time":"15:00:00Z"}}]}}}"""

    @Test fun readsMatchListsAndDropsWhatHasNoKickoff() {
        val match = Fixtures.football(football).single()
        assertEquals("Premier League", match.competition)
        assertEquals("Arsenal vs Chelsea", match.title)
        assertEquals(listOf("Race", "Qualifying"), Fixtures.formula1(formula1).map { it.session })
    }

    @Test fun keepsTheLastGoodAnswerAndSaysWhenTheKeyFails() {
        var body = football
        var asked = 0
        val fixtures = Fixtures(folder.root) { _, headers -> asked++; assertEquals("k", headers["X-Auth-Token"]); body }
        assertNull(fixtures.refresh("k", false, 1_000_000))
        assertNull(fixtures.refresh("k", false, 2_000_000))
        assertEquals(1, asked)
        body = "<html>busy</html>"
        assertTrue(fixtures.refresh("k", false, 100_000_000) != null)
        assertEquals(1, fixtures.held("k", false).size)
        assertTrue(fixtures.held("", false).isEmpty())
    }

    @Test fun matchesTheSameMatchOnly() {
        val f = Fixtures.football(football).single()
        val at = f.start
        fun on(title: String) = FixtureMatch.programme(f, title, at - 600_000, at + 7_200_000)
        assertTrue(on("Live: Arsenal v Chelsea"))
        assertTrue(on("Premier League: Arsenal FC - Chelsea FC"))
        assertFalse(on("Arsenal Women vs Chelsea Women"))
        assertFalse(on("Arsenal U21 vs Chelsea U21"))
        assertFalse(on("Arsenal vs Chelsea: Highlights"))
        assertFalse(on("Arsenal vs Chelsea: Build-up"))
        assertFalse(on("Arsenal vs Liverpool"))
        assertFalse(FixtureMatch.programme(f, "Arsenal vs Chelsea", at + 86_400_000, at + 93_600_000))
        val derby = Fixture("Championship", "Sheffield Utd vs Sheffield Wed", at, "Sheffield United", "Sheffield Wednesday")
        assertTrue(FixtureMatch.channel(derby, "Sheffield Utd vs Sheffield Wed"))
        assertFalse(FixtureMatch.channel(derby, "Sheffield United vs Manchester United"))
    }

    @Test fun matchesTheRightSessionOfARace() {
        val (race, qualifying) = Fixtures.formula1(formula1)
        fun on(f: Fixture, title: String) = FixtureMatch.programme(f, title, f.start, f.start + 7_200_000)
        assertTrue(on(race, "Formula 1: British Grand Prix"))
        assertFalse(on(race, "British Grand Prix Qualifying"))
        assertTrue(on(qualifying, "British GP Qualifying"))
        assertFalse(on(qualifying, "British Grand Prix"))
        assertFalse(on(race, "British Grand Prix Highlights"))
        assertTrue(FixtureMatch.carries(race, "Sky Sport F1 HD"))
    }

    @Test fun followsNameWhatTheyShouldAndNoMore() {
        assertTrue(Follow(Follow.Kind.TEAM, "Manchester United").names("Man Utd v Everton"))
        assertFalse(Follow(Follow.Kind.TEAM, "Manchester United").names("Sheffield United v Everton"))
        assertTrue(Follow(Follow.Kind.PLAYER, "Carlos Alcaraz").names("Alcaraz v Sinner"))
        assertTrue(Follow(Follow.Kind.LEAGUE, "Formula 1").names("F1: Italian Grand Prix"))
        assertTrue(Follow(Follow.Kind.SPORT, "Tennis").names("Wimbledon: Day 3"))
        assertEquals(Follow(Follow.Kind.TEAM, "Ajax"), Follow.load("TEAM|Ajax"))
        assertNull(Follow.load("nonsense"))
    }

    @Test fun aRemovedPlaylistRemindsNobody() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = tv.lumdot.iptv.data.Store(context)
        store.saveProfile(tv.lumdot.iptv.data.Profile("p1", tv.lumdot.iptv.data.SourceType.M3U_FILE, "Home", "/x.m3u"))
        val r = tv.lumdot.iptv.record.Reminder("p1|1|Final", "p1", "c", "One", "Sports", "Final", 1)
        assertTrue(tv.lumdot.iptv.record.Reminders.mayShow(context, r, false))
        store.removeProfile("p1")
        assertFalse(tv.lumdot.iptv.record.Reminders.mayShow(context, r, false))
    }

    @Test fun sharedLastWordsDoNotStandForATeam() {
        assertFalse(Follow(Follow.Kind.TEAM, "Real Madrid").names("Atletico Madrid vs Getafe"))
        assertTrue(Follow(Follow.Kind.TEAM, "Real Madrid").names("Real Madrid v Getafe"))
        assertFalse(Follow(Follow.Kind.TEAM, "AC Milan").names("Inter Milan vs Roma"))
        assertTrue(Follow(Follow.Kind.TEAM, "AC Milan").names("Milan vs Roma"))
        assertFalse(Follow(Follow.Kind.TEAM, "Arsenal").names("Arsenal Women vs Chelsea"))
        assertFalse(Follow(Follow.Kind.TEAM, "Arsenal Women").names("Chelsea Women vs Everton Women"))
        assertTrue(Follow(Follow.Kind.TEAM, "Inter Milan").names("Inter vs Roma"))
        assertTrue(Follow(Follow.Kind.TEAM, "Nottingham Forest").names("Nott'm Forest v Leeds"))
        assertFalse(Follow(Follow.Kind.SPORT, "Football").names("World Darts Championship"))
        assertTrue(Follow(Follow.Kind.SPORT, "Football").names("EFL Championship: Leeds v Hull"))
    }

    @Test fun onlyADueReminderCanBeOpenedOnceAndTheKeyStaysOutOfBackups() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = tv.lumdot.iptv.data.Store(context)
        store.saveProfile(tv.lumdot.iptv.data.Profile("p1", tv.lumdot.iptv.data.SourceType.M3U_FILE, "Home", "/x.m3u"))
        val reminders = tv.lumdot.iptv.record.Reminders
        val r = tv.lumdot.iptv.record.Reminder("p1|1|Final", "p1", "c", "One", "Sports", "Final", System.currentTimeMillis() + 3_600_000)
        reminders.add(context, r)
        assertNull(reminders.take(context, r.id))
        reminders.due(context, r.id)
        assertEquals(r, reminders.take(context, r.id))
        assertNull(reminders.take(context, r.id))

        store.footballKey = "secret-key"
        val backup = store.export()
        assertFalse("secret-key" in backup)
        store.restore(backup)
        assertEquals("secret-key", store.footballKey)
    }

    @Test fun newMoviesNeedToBeFilmsAndNew() {
        val tags = "Movie|${Events.NEW_TAG}"
        assertTrue(EventKind.MOVIES in Events.kinds("The Long Road", "Cinema One", 110, tags))
        assertFalse(EventKind.MOVIES in Events.kinds("The Long Road", "Cinema One", 110, "Movie"))
        assertFalse(EventKind.MOVIES in Events.kinds("Evening News", "News", 30, Events.NEW_TAG))
    }
}

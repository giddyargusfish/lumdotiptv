package tv.lumdot.iptv

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.lumdot.iptv.data.*
import tv.lumdot.iptv.epg.Matcher
import tv.lumdot.iptv.epg.Xmltv
import tv.lumdot.iptv.record.Transfer
import tv.lumdot.iptv.source.M3u

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CoreTest {
    @Test fun playlistKeepsNamesAndSortsKinds() {
        val r = M3u.parse("""#EXTM3U url-tvg="http://g/x.xml"
#EXTINF:-1 tvg-id="a.us" group-title="News, World" catchup="shift" catchup-days="3",US| ABC News [FHD]
http://h/live/1.ts
#EXTINF:-1,A Film
http://h/movie/2.mkv
#EXTINF:-1,Show S02E03
http://h/series/3.mp4
""".reader().buffered())
        val live = r.catalog.of(Kind.LIVE).single()
        assertEquals("US| ABC News [FHD]", live.name)
        assertEquals("News, World", live.group)
        assertEquals(3, live.archiveDays)
        assertEquals("A Film", r.catalog.of(Kind.MOVIE).single().name)
        assertEquals("Show", r.catalog.of(Kind.SERIES).single().name)
        assertEquals(2, r.episodes.values.single().single().season)
        assertEquals("abcnews", Matcher.key(live.name))
        assertEquals("us", Matcher.country(live))
    }

    @Test fun guideNamesDropLabelsAndKeepRealNames() {
        fun key(name: String) = Matcher.key(name)
        assertEquals(key("beIN Sports 1"), key("Spt-VIP| FR: BeIN Sports 1 FHD"))
        assertEquals(key("RTS 2"), key("Ex-Yu | Srb: RTS 2"))
        assertEquals(key("Disney Channel"), key("Kids:  Disney Channel HD"))
        assertEquals(key("CNN"), key("|US| CNN HEVC"))
        assertEquals("aljazeera", key("Al-Jazeera HD"))
        assertNotEquals(key("Drama"), key("UK: Drama +1"))
        assertNotEquals(key("Sky Sport News"), key("Sky Sports News"))
        fun country(name: String, group: String = "") = Matcher.country(Item("1", Kind.LIVE, name, group = group))
        assertEquals("fr", country("Spt-VIP| FR: RMC Sport 4"))
        assertEquals("al", country("Alb: Klan"))
        assertEquals("gb", country("Sky News", "UK | News"))
        assertNull(country("Spt-VIP| Eurosport"))
    }

    @Test fun guideTimesAndOrder() {
        assertEquals(Xmltv.time("20261229200000 +0000"), Xmltv.time("20261229220000 +0200"))
        val items = listOf("b", "A", "c").mapIndexed { i, n -> Item(n, Kind.LIVE, n, added = i.toLong()) }
        assertEquals(listOf("A", "b", "c"), Lists.sort(items, Sort.AZ).map { it.name })
        assertEquals(listOf("c", "A", "b"), Lists.sort(items, Sort.NEWEST).map { it.name })
        assertEquals(listOf("A", "c", "b"), Lists.sort(items, Sort.OLDEST).map { it.name })
    }

    @Test fun recentlyWatchedExpiresAndCaps() {
        val store = Store(ApplicationProvider.getApplicationContext())
        val now = 1_000L * Store.DAY_MS
        store.recordWatched("p", Kind.LIVE, "old", now - 91 * Store.DAY_MS)
        repeat(205) { store.recordWatched("p", Kind.LIVE, "c$it", now - 205 + it) }
        assertEquals(200, store.recents("p", Kind.LIVE, now).size)
        assertEquals("c204", store.recents("p", Kind.LIVE, now).first().first)
        store.setPin("1234")
        assertTrue(store.checkPin("1234"))
        val backup = store.export()
        store.clearRecents()
        store.restore(backup)
        assertEquals(200, store.recents("p", Kind.LIVE, now).size)
    }

    @Test fun guideQueriesAgreeAndFailedBatchKeepsTheSnapshot() {
        val db = tv.lumdot.iptv.epg.GuideDb(ApplicationProvider.getApplicationContext(), null)
        db.use {
            db.add("p", "c", 0, "preferred", Programme("c", 900, 1000, "Outside the window"))
            db.add("p", "c", 1, "available", Programme("c", 0, 200, "Current"))
            assertEquals(listOf("Current"), db.between("p", listOf("c"), 10, 100)["c"]!!.map { it.title })
            assertEquals(db.between("p", listOf("c"), 10, 100), db.between("p", listOf("c") + (0..61).map { "other$it" }, 10, 100))
            assertTrue(runCatching {
                db.batch {
                    db.clear("p")
                    Xmltv.parse("<html/>".byteInputStream(), 0, 100, { _, _ -> true }) { }
                }
            }.isFailure)
            assertTrue(db.hasData("p"))
        }
    }

    @Test fun sparseGuideLookupMatchesPerChannelSearch() {
        tv.lumdot.iptv.epg.GuideDb(ApplicationProvider.getApplicationContext(), null).use { db ->
            val channels = (0 until 200).map { "c$it" }
            db.batch {
                for (i in 199 until 12000) db.add("p", "c$i", 0, "listing", Programme("c$i", 0, 100, "Show"))
                db.add("p", "c0", 0, "wrong guide", Programme("c0", 0, 100, "Wrong"))
                db.add("p", "c1", 0, "listing", Programme("c1", 0, 100, "Disabled"))
            }
            val overrides = mapOf("c0" to "missing", "c1" to "")
            val baseline = mutableListOf<Long>()
            val batched = mutableListOf<Long>()
            repeat(4) { run ->
                val a = System.nanoTime()
                val old = channels.firstOrNull { db.between("p", listOf(it), 1, 99, overrides)[it].orEmpty().isNotEmpty() }
                val b = System.nanoTime()
                val new = db.firstAvailable("p", channels, 1, 99, overrides)
                val c = System.nanoTime()
                assertEquals("c199", old)
                assertEquals(old, new)
                if (run > 0) { baseline.add((b - a) / 1_000); batched.add((c - b) / 1_000) }
            }
            println("PERF sparse-guide-microseconds lookup-by-channel=$baseline batched=$batched")
        }
    }

    @Test fun directoryIncludesVerifiedCountryFallbacksWithoutCombinedFeed() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        tv.lumdot.iptv.epg.GuideDb(context, null).use { db ->
            val sync = tv.lumdot.iptv.epg.GuideSync(context, db, Store(context))
            val urls = sync.builtIn(listOf(Item("1", Kind.LIVE, "AR | Channel"), Item("2", Kind.LIVE, "GB | Channel")))
            assertTrue("https://www.open-epg.com/files/argentina.xml.gz" in urls)
            assertTrue("https://www.open-epg.com/files/unitedkingdom.xml.gz" in urls)
            assertTrue("https://epg.monster/epg.php?source=.ar.movistar" in urls)
            assertTrue("https://epg.monster/epg.php?source=.freeview.gb" in urls)
            assertTrue("https://epgshare01.online/epgshare01/epg_ripper_AR1.xml.gz" in urls)
            assertFalse("https://epg.monster/epg.xml" in urls)
            assertTrue(sync.builtIn(listOf(Item("3", Kind.LIVE, "Unlabelled Channel"))).isEmpty())
        }
    }

    @Test fun openEpgAliasesSharePersistentDailyAttemptLimit() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefix = tv.lumdot.iptv.epg.GuideFetchLimit.openFile("https://www.open-epg.com/files/argentina.xml.gz")!!
        val alias = tv.lumdot.iptv.epg.GuideFetchLimit.openFile("http://open-epg.com/files/argentina.xml.gz?refresh=1")!!
        assertEquals(prefix, alias)
        assertNull(tv.lumdot.iptv.epg.GuideFetchLimit.openFile("https://open-epg.com.example.invalid/files/argentina.xml.gz"))
        assertTrue(tv.lumdot.iptv.epg.GuideFetchLimit(context).reserve(prefix, 1000))
        assertFalse(tv.lumdot.iptv.epg.GuideFetchLimit(context).reserve(alias, 1000 + Store.DAY_MS - 1))
        assertTrue(tv.lumdot.iptv.epg.GuideFetchLimit(context).reserve(alias, 1000 + Store.DAY_MS))
    }

    @Test fun stagingKeepsLiveGuideUntilPublishAndMalformedFeedRollsBack() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        tv.lumdot.iptv.epg.GuideDb(context, null).use { db ->
            val old = Programme("c", 0, 100, "Old")
            val new = Programme("c", 0, 100, "New")
            db.add("p", "c", 0, "old", old)
            db.batch { db.add("stage", "c", 3, "new", new); db.addGuideChannel("stage", "new", "New channel") }
            assertTrue(runCatching {
                db.batch { db.add("stage", "c", 2, "partial", old); error("bad feed") }
            }.isFailure)
            assertEquals(listOf(old), db.between("p", listOf("c"), 1, 99)["c"])
            db.publish("stage", "p")
            assertEquals(listOf(new), db.between("p", listOf("c"), 1, 99)["c"])
            assertEquals(listOf("new" to "New channel"), db.guideChannels("p"))
            assertFalse(db.hasData("stage"))
        }
    }

    @Test fun importedGuideValidatesFillsChannelsAndCanBeRemoved() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val guides = tv.lumdot.iptv.epg.GuideImport
        val now = System.currentTimeMillis()
        val f = java.text.SimpleDateFormat("yyyyMMddHHmmss Z", java.util.Locale.US)
        val xml = "<tv><channel id=\"t0\"><display-name>Plain One</display-name></channel><programme channel=\"t0\" start=\"${f.format(java.util.Date(now - 60_000))}\" stop=\"${f.format(java.util.Date(now + 3_600_000))}\"><title>Imported show</title></programme></tv>"
        val gz = java.io.ByteArrayOutputStream().also { out -> java.util.zip.GZIPOutputStream(out).use { it.write(xml.toByteArray()) } }.toByteArray()
        guides.save(context, gz.inputStream())
        val kept = guides.file(context).readBytes()
        for (bad in listOf("<html></html>".toByteArray(), "<tv></tv>".toByteArray(), xml.dropLast(30).toByteArray(), gz.copyOf(gz.size - 12))) {
            assertTrue("accepted bad file of " + bad.size, runCatching { guides.save(context, bad.inputStream()) }.isFailure)
            assertArrayEquals(kept, guides.file(context).readBytes())
        }
        val store = Store(context)
        store.importedGuideName = "mine.xml.gz"
        val profile = Profile("imp", SourceType.M3U_TEXT, "Synthetic", "unused")
        val catalog = M3u.parse("#EXTM3U\n#EXTINF:-1,Plain One\nhttp://h/live/1.ts\n".reader().buffered()).catalog
        val id = catalog.of(Kind.LIVE).single().id
        tv.lumdot.iptv.epg.GuideDb(context, null).use { db ->
            val sync = tv.lumdot.iptv.epg.GuideSync(context, db, store)
            sync.sync(profile, tv.lumdot.iptv.source.Playlist(profile), catalog, force = true)
            assertEquals("Imported show", db.between("imp", listOf(id), now, now + 1000)[id]!!.single().title)
            assertTrue("sync must not delete the imported copy", guides.file(context).isFile)
            db.removeImported()
            assertFalse(db.hasData("imp"))
        }
    }

    @Test fun staleWorkerCannotRecreateDeletedJob() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = tv.lumdot.iptv.record.Jobs(context)
        val worker = tv.lumdot.iptv.record.Jobs(context)
        val j = tv.lumdot.iptv.record.Job(type = tv.lumdot.iptv.record.JobType.MOVIE,
            state = tv.lumdot.iptv.record.JobState.RUNNING, title = "Movie", detail = "", profile = "p", itemId = "id")
        store.save(j)
        assertTrue(worker.update(j.copy(bytes = 42)))
        assertEquals(42L, store.get(j.id)?.bytes)
        store.delete(j.id)
        assertFalse(worker.update(j.copy(bytes = 200)))
        assertNull(store.get(j.id))
    }

    @Test fun hlsPlaylist() {
        val master = Transfer.parse("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\nlo.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=9\nhi.m3u8\n", "http://h/a/index.m3u8")
        assertEquals("http://h/a/hi.m3u8", master.variant)
        val media = Transfer.parse("#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:7\n#EXTINF:6,\ns7.ts\n#EXTINF:6,\n/s8.ts\n#EXT-X-ENDLIST\n", "http://h/a/hi.m3u8")
        assertEquals(listOf(7L, 8L), media.segments.map { it.sequence })
        assertEquals("http://h/s8.ts", media.segments[1].url)
        assertTrue(media.ended)
    }

    @Test fun theGuideCategoryIsAStrongHint() {
        fun kinds(title: String, category: String, minutes: Long = 100, channel: String = "Civic One") = tv.lumdot.iptv.epg.Events.kinds(title, channel, minutes, category).map { it.label }.toSet()
        val holiday = "Holiday specials"; val gala = "Concerts & galas"; val sports = "Sports"
        assertTrue(holiday in kinds("Christmas Kitchen", "Food|Cooking"))
        assertTrue(gala !in kinds("The Gala Dinner Murders", "Drama|Crime"))
        assertTrue(holiday !in kinds("A Christmas Special", "Movie", 45))
        assertTrue(sports !in kinds("Grand Prix", "Film"))
        assertTrue(sports in kinds("Rovers vs United", "Sports"))
        assertTrue(sports !in kinds("Rovers vs United", "Sports non-event"))
        assertTrue(sports !in kinds("NFL Total Access", "Sports non-event"))
        assertTrue(holiday in kinds("Christmas Kitchen", "Culinária"))
        assertTrue(gala !in kinds("The Gala Dinner", "Filmes e séries"))
        assertTrue(sports !in kinds("Rovers vs United", ""))
        // Missing or unknown tags leave the title rules in charge.
        assertTrue(holiday !in kinds("A Christmas Carol", "Entertainment"))
        assertTrue(gala in kinds("Concert for George", "Special"))
    }

    @Test fun specialEventsAreRecognisedByKind() {
        fun kinds(title: String, channel: String = "Civic One") = tv.lumdot.iptv.epg.Events.kinds(title, channel)
        val awards = tv.lumdot.iptv.epg.EventKind.AWARDS
        val holiday = tv.lumdot.iptv.epg.EventKind.HOLIDAY
        val sports = tv.lumdot.iptv.epg.EventKind.SPORTS
        for (t in listOf("The 84th Golden Globe Awards", "Grammy's Red Carpet", "The Oscars 2027", "MTV Video Music Awards")) assertTrue(t, awards in kinds(t))
        for (t in listOf("Road to the NHL Winter Classic", "New Year New Laws", "Arsenal v Chelsea (Replay)")) assertEquals(t, emptySet<Any>(), kinds(t, "Fieldside Sports"))
        for (t in listOf("NHL Winter Classic", "Allstate Sugar Bowl", "Daytona 500", "X Games Aspen 2027")) assertTrue(t, sports in kinds(t))
        for (t in listOf("FA Cup: Arsenal vs Leeds", "FA Cup Third Round", "Coppa Italia: Final", "Cheez-It Citrus Bowl", "Alamo Bowl")) assertTrue(t, sports in kinds(t))
        assertTrue(kinds("99th Oscars").isNotEmpty())
        assertTrue(awards in kinds("99th Oscar"))
        for (t in listOf("European Figure Skating Championships", "EFL Championship", "SEC Championship Game", "UEFA Euro 2028 Final", "Africa Cup of Nations: Final")) assertTrue(t, sports in kinds(t))
        for (t in listOf("A Christmas Carol", "The Christmas Chronicles")) assertTrue(t, holiday !in tv.lumdot.iptv.epg.Events.kinds(t, "Civic One", 100))
        for (t in listOf("Christmas Day Service", "A Christmas Carol Special", "Christmas Carols from the Cathedral", "New Year's Eve Party")) assertTrue(t, holiday in tv.lumdot.iptv.epg.Events.kinds(t, "Civic One", 100))
        assertTrue(holiday in tv.lumdot.iptv.epg.Events.kinds("The Great Christmas Bake", "Civic One", 45))
        for (t in listOf("NFL Classic: Cowboys v 49ers", "College Football Playoff In-Game Live Gameday", "FA Cup Highlights")) assertEquals(t, emptySet<Any>(), kinds(t, "Fieldside Sports"))
        assertTrue(holiday !in kinds("A Christmas Carol", "Fieldside Movies"))
        for (t in listOf("New Year’s Eve Live", "A Christmas Carol Special", "Weihnachtskonzert", "Nochevieja 2026", "Thanksgiving Parade")) assertTrue(t, holiday in kinds(t))
        assertTrue(tv.lumdot.iptv.epg.EventKind.FASHION in kinds("The Victoria's Secret Fashion Show"))
        assertTrue(tv.lumdot.iptv.epg.EventKind.GALA in kinds("New Year's Concert"))
        assertTrue(sports in kinds("Grand Prix Qualifying"))
        assertTrue(sports in kinds("Rovers v United", "Fieldside Sports"))
        for (t in listOf("Ford v Ferrari", "An Award-Winning Life", "Galactic Patrol", "Christmas Island Wildlife", "Evening News", "Premier League Highlights", "MLB Bloopers")) assertEquals(t, emptySet<Any>(), kinds(t))
    }

    @Test fun everyChannelCarryingAnEventIsFound() {
        fun ch(id: String, name: String) = Item(id, Kind.LIVE, name)
        val main = ch("1", "Spt-VIP | UK: Fieldside Main Event HD")
        val channels = listOf(main, ch("2", "UK| FIELDSIDE MAIN EVENT 4K"), ch("3", "Fieldside Main Event [FHD]"), ch("4", "IT: Fieldside Main Event"),
            ch("5", "PPV 01: Rovers vs United 20:00"), ch("6", "UK: Other Channel"), ch("7", "US: Internacional v Unitedville"))
        val lineup = tv.lumdot.iptv.epg.Lineup(channels)
        // An unmarked name is ambiguous while the brand exists in two countries, and safe when it exists in one.
        assertEquals(listOf("2"), lineup.variants(main).map { it.id })
        assertEquals(listOf("2", "3"), tv.lumdot.iptv.epg.Lineup(channels.filter { it.id != "4" }).variants(main).map { it.id })
        assertEquals(listOf("5"), lineup.naming("Premier League: Rovers v United").map { it.id })
        assertEquals("UK| FIELDSIDE MAIN EVENT 4K", lineup.variants(main).first().name)
        val names = tv.lumdot.iptv.epg.EventNames
        assertEquals(names.key("Live: Rovers FC vs. United"), names.key("Cup Final: United v Rovers"))
        assertNull(names.teams("Evening News"))
    }
}

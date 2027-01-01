package tv.lumdot.iptv

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tv.lumdot.iptv.data.*
import tv.lumdot.iptv.epg.GuideDb
import tv.lumdot.iptv.epg.GuideSync
import tv.lumdot.iptv.record.*
import tv.lumdot.iptv.source.*
import tv.lumdot.iptv.ui.StepState
import tv.lumdot.iptv.ui.testConnection
import java.io.File
import java.net.ServerSocket
import kotlin.concurrent.thread
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.*

/** Xtream, Stalker and transfers against a small local server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProviderTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var server: ServerSocket
    private lateinit var base: String
    @Volatile private var large = false
    @Volatile private var refuseLinks = 0
    @Volatile private var clock = ""
    private val asked = java.util.Collections.synchronizedList(ArrayList<String>())
    private val payload = ByteArray(300_000) { (it % 251).toByte() }
    private val now = System.currentTimeMillis()
    private val slot = now / 3_600_000 * 3_600_000

    @Before fun start() {
        server = ServerSocket(0)
        base = "http://127.0.0.1:${server.localPort}"
        val f = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
        fun reply(target: String, headers: Map<String, String>): Pair<Int, ByteArray> {
            asked.add(target)
            val path = target.substringBefore('?')
            val q = target.substringAfter('?', "").split('&').filter { it.contains('=') }
                .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            if (large && path == "/player_api.php" && q["action"] != null) {
                Thread.sleep(150)
                val action = q.getValue("action")
                val (count, row) = when (action) {
                    "get_live_categories", "get_vod_categories", "get_series_categories" -> 350 to { i: Int -> """{"category_id":"$i","category_name":"Country $i"}""" }
                    "get_live_streams" -> 12000 to { i: Int -> """{"num":$i,"name":"Channel $i","stream_id":$i,"category_id":"${i%350}"}""" }
                    "get_vod_streams" -> 5000 to { i: Int -> """{"name":"Movie $i","stream_id":$i,"category_id":"${i%350}","container_extension":"mkv"}""" }
                    else -> 3000 to { i: Int -> """{"name":"Series $i","series_id":$i,"category_id":"${i%350}"}""" }
                }
                return 200 to (0 until count).joinToString(",", "[", "]", transform = row).toByteArray()
            }
            var status = 200
            val body: ByteArray = when {
                path == "/player_api.php" && q["password"] != "pw" -> """{"user_info":{"auth":0}}""".toByteArray()
                path == "/player_api.php" -> when (q["action"]) {
                    null -> """{"user_info":{"auth":1,"status":"Active","exp_date":"1804000000","max_connections":"1"},"server_info":{"timezone":"UTC"$clock}}"""
                    "get_live_categories" -> """[{"category_id":"1","category_name":"News"}]"""
                    "get_live_streams" -> """[{"num":1,"name":"UK | One HD","stream_id":10,"category_id":"1","epg_channel_id":"one.uk","tv_archive":1,"tv_archive_duration":"3","added":"100"}]"""
                    "get_vod_categories" -> """[{"category_id":"2","category_name":"Drama"}]"""
                    "get_vod_streams" -> """[{"name":"Film","stream_id":20,"category_id":"2","container_extension":"mkv"}]"""
                    "get_series_categories" -> "[]"
                    "get_series" -> """[{"series_id":30,"name":"Show"}]"""
                    "get_series_info" -> """{"info":{"plot":"p"},"episodes":{"1":[{"id":"301","episode_num":1,"title":"Pilot","container_extension":"mp4"}]}}"""
                    else -> "{}"
                }.toByteArray()
                path == "/xmltv.php" -> ("<tv><channel id=\"one.uk\"><display-name>One</display-name></channel>" +
                    "<programme channel=\"one.uk\" start=\"${f.format(Date(slot))}\" stop=\"${f.format(Date(slot + 3_600_000))}\"><title>Oscars Night</title></programme></tv>").toByteArray()
                path == "/portal.php" -> when (q["action"]) {
                    "handshake" -> """{"js":{"token":"T"}}"""
                    "get_profile" -> """{"js":{}}"""
                    "get_genres" -> """{"js":[{"id":"*","title":"All"},{"id":"5","title":"Sport"}]}"""
                    "get_all_channels" -> """{"js":{"data":[{"id":"7","name":"Match TV","number":"1","tv_genre_id":"5","cmd":"ffrt http://x/7","enable_tv_archive":1,"tv_archive_duration":"48"}]}}"""
                    "get_ordered_list" -> if (q["type"] == "radio") """{"js":{"total_items":1,"data":[{"id":"9","name":"FM","cmd":"ffrt $base/fm"}]}}""" else """{"js":{"total_items":0,"data":[]}}"""
                    "get_categories" -> """{"js":[]}"""
                    "create_link" -> if (refuseLinks-- > 0) """{"js":{}}""" else """{"js":{"cmd":"ffmpeg $base/live/7.ts?token=1"}}"""
                    "get_epg_info" -> """{"js":{"data":{"7":[{"id":"1","name":"Derby","descr":"","start_timestamp":${slot / 1000},"stop_timestamp":${slot / 1000 + 3600}}]}}}"""
                    else -> """{"js":[]}"""
                }.toByteArray()
                path == "/file.mp4" -> headers["range"]?.let { r -> status = 206; payload.copyOfRange(r.removePrefix("bytes=").removeSuffix("-").toInt(), payload.size) } ?: payload
                path == "/hls/index.m3u8" -> "#EXTM3U\n#EXTINF:1,\na.ts\n#EXTINF:1,\nb.ts\n#EXT-X-ENDLIST\n".toByteArray()
                path == "/hls/a.ts" -> "AAAA".toByteArray()
                path == "/hls/b.ts" -> "BBBB".toByteArray()
                path == "/live/7.ts" -> payload
                path == "/update.apk" -> payload
                else -> { status = 404; ByteArray(0) }
            }
            return status to body
        }
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    runCatching {
                        socket.use {
                            val input = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                            val target = input.readLine().split(' ')[1]
                            val headers = generateSequence { input.readLine()?.takeIf { line -> line.isNotEmpty() } }
                                .associate { line -> line.substringBefore(':').lowercase() to line.substringAfter(':').trim() }
                            val (status, body) = reply(target, headers)
                            it.getOutputStream().apply {
                                write("HTTP/1.1 $status X\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                                write(body)
                                flush()
                            }
                        }
                    }
                }
            }
        }
    }

    @After fun stop() = server.close()

    @Test fun xtream() {
        val p = Profile("x", SourceType.XTREAM, "X", base, "u", "pw")
        val s = Xtream(p)
        val c = s.load()
        assertEquals("UK | One HD", c.of(Kind.LIVE).single().name)
        assertEquals(1, c.maxConnections)
        assertEquals("$base/movie/u/pw/20.mkv", c.of(Kind.MOVIE).single().url)
        assertEquals("$base/series/u/pw/301.mp4", s.episodes(c.of(Kind.SERIES).single()).single().url)
        val t = 1_800_000_000_000L
        assertEquals("$base/timeshift/u/pw/60/2027-01-15:08-00/10.ts", s.catchup(c.of(Kind.LIVE).single(), t, t + 3_600_000))
        val db = GuideDb(context, null)
        val store = Store(context)
        GuideSync(context, db, store).apply { sync(p, s, c.copy(items = c.items.map { it.copy(name = "One", epgId = it.epgId.removeSuffix(".uk") + ".uk") }), force = true) }
        assertEquals("Oscars Night", db.search("x", "oscars", now).first().title)
    }

    @Test fun largeCatalogPreservesOrderAndCategories() {
        large = true
        val profile = Profile("large", SourceType.XTREAM, "Synthetic", base, "u", "pw")
        Xtream(profile).account() // Warm the HTTP client without issuing catalog requests.
        val times = (1..3).map {
            val t = System.nanoTime()
            val catalog = Xtream(profile).load()
            val ms = (System.nanoTime() - t) / 1_000_000
            assertEquals(listOf(12000, 5000, 3000), Kind.values().map { catalog.of(it).size })
            assertEquals(listOf(350, 350, 350), Kind.values().map { catalog.categories[it]?.size })
            assertEquals("Channel 11999", catalog.of(Kind.LIVE).last().name)
            assertEquals((0 until 20000).toList(), catalog.items.map { it.order })
            ms
        }
        println("PERF provider-catalog-ms $times")
    }

    @Test fun connectionSteps() {
        val ok = testConnection(Profile("x", SourceType.XTREAM, "X", base, "u", "pw"))
        assertTrue(ok.all { it.state == StepState.OK })
        val bad = testConnection(Profile("x", SourceType.XTREAM, "X", base, "u", "no"))
        assertEquals(listOf(StepState.OK, StepState.FAILED, StepState.WAITING), bad.map { it.state })
        val gone = testConnection(Profile("x", SourceType.XTREAM, "X", "http://127.0.0.1:1", "u", "pw"))
        assertEquals(StepState.FAILED, gone.first().state)
    }

    @Test fun stalker() {
        val p = Profile("s", SourceType.STALKER, "S", "$base/c/", mac = "00:1a:79:00:00:01")
        val s = Stalker(p)
        val c = s.load()
        val live = c.of(Kind.LIVE)
        assertEquals(listOf("Match TV", "FM"), live.map { it.name })
        assertTrue(live[1].radio)
        assertEquals(2, live[0].archiveDays)
        assertEquals("$base/live/7.ts?token=1", s.resolve(live[0]))
        assertEquals("Derby", s.guideAll(live, now - 7_200_000, now + 7_200_000).single().title)
    }

    @Test fun scheduledRecordingNeedsNoCatalog() {
        fun job(id: String, link: String = "") = Job(type = JobType.RECORDING, state = JobState.SCHEDULED, title = "t", detail = "c", profile = "p", itemId = id, link = link)
        val xtream = Profile("p", SourceType.XTREAM, "x", base, "u", "pw")
        assertEquals("$base/live/u/pw/10.ts", RecordingLink.of(xtream, job("10")))
        val m3u = Profile("p", SourceType.M3U_LINK, "m", "$base/list.m3u")
        assertEquals("http://h/booked.ts", RecordingLink.of(m3u, job("a", "http://h/booked.ts")))
        assertTrue(asked.isEmpty())
        val stalker = Profile("p", SourceType.STALKER, "s", base, mac = "00:1A:79:00:00:01")
        val live = Source.of(stalker).load().of(Kind.LIVE).first { !it.radio }
        asked.clear()
        RecordingLink.of(stalker, job(live.id, live.url))
        assertTrue(asked.toString(), asked.any { it.contains("create_link") })
        assertTrue(asked.toString(), asked.none { it.contains("get_all_channels") || it.contains("get_genres") || it.contains("get_ordered_list") })
        val kept = Jobs(context)
        kept.save(job("10", "cmd x"))
        assertEquals("cmd x", kept.all().first().link)
        assertEquals("LumdotIPTV/0.5.0", Http.USER_AGENT)
    }

    @Test fun refusedBookedLinkIsReplacedOnce() {
        val file = File(context.filesDir, "renew.ts").apply { delete() }
        var renewals = 0
        Transfer.record("$base/no-such-stream", file, emptyMap(), { file.length() > 0 }, { renewals++; "$base/live/7.ts" }) {}
        assertEquals(1, renewals)
        assertTrue(file.length() > 0)
    }

    @Test fun downloadResumesAndHlsRecords() {
        val file = File(context.cacheDir, "d.mp4").apply { writeBytes(payload.copyOfRange(0, 1000)) }
        assertTrue(Transfer.download("$base/file.mp4", file, emptyMap(), { false }) { _, _ -> })
        assertArrayEquals(payload, file.readBytes())
        val rec = File(context.cacheDir, "r.ts").apply { delete() }
        Transfer.record("$base/hls/index.m3u8", rec, emptyMap(), { false }) {}
        assertEquals("AAAABBBB", rec.readText())
    }

    private fun run(job: Job): Job {
        val jobs = Jobs(context)
        jobs.save(job)
        val intent = android.content.Intent(context, RecordService::class.java).setAction(RecordService.ACTION_START).putExtra(RecordService.EXTRA_ID, job.id)
        org.robolectric.Robolectric.buildService(RecordService::class.java, intent).create().startCommand(0, 1)
        val until = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < until && (job.id in RecordService.active || jobs.get(job.id)!!.state == JobState.SCHEDULED)) Thread.sleep(50)
        return jobs.get(job.id)!!
    }

    @Test fun nothingIsWrittenWhenTheDeviceIsAlmostFull() {
        val keep = RecordService.minFree
        RecordService.minFree = Long.MAX_VALUE
        try {
            val film = run(Job(type = JobType.MOVIE, state = JobState.SCHEDULED, title = "f", detail = "", profile = "p", itemId = "20", url = "$base/file.mp4"))
            assertEquals(JobState.PAUSED, film.state)
            assertTrue(film.error, film.error.contains("out of space"))
            assertEquals(0L, film.bytes)
        } finally { RecordService.minFree = keep }
    }

    @Test fun recordingTriesAgainWhenItsLinkFailsAtTheStart() {
        val keepFree = RecordService.minFree
        val keepDelay = RecordService.retryDelay
        RecordService.minFree = 0
        RecordService.retryDelay = 100
        try {
            Store(context).saveProfile(Profile("p", SourceType.STALKER, "s", base, mac = "00:1A:79:00:00:01"))
            refuseLinks = 2
            val done = run(Job(type = JobType.RECORDING, state = JobState.SCHEDULED, title = "m", detail = "", profile = "p", itemId = "7", link = "ffrt http://x/7", end = System.currentTimeMillis() + 3000))
            assertEquals(JobState.DONE, done.state)
            assertTrue(done.error, done.bytes > 0)
            assertTrue(refuseLinks < 0)
        } finally { RecordService.minFree = keepFree; RecordService.retryDelay = keepDelay }
    }

    @Test fun catchupFollowsTheServerClockWhenItsZoneNameIsWrong() {
        val f = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val seconds = now / 1000
        clock = ",\"timestamp_now\":$seconds,\"time_now\":\"${f.format(Date(seconds * 1000 + 3 * 3_600_000))}\""
        val source = Xtream(Profile("p", SourceType.XTREAM, "x", base, "u", "pw"))
        val item = Item("10", Kind.LIVE, "One", archiveDays = 1)
        val start = slot - 3_600_000
        val expected = SimpleDateFormat("yyyy-MM-dd:HH-mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(start + 3 * 3_600_000))
        assertTrue(source.catchup(item, start, slot)!!.contains("/$expected/"))
    }

    @Test fun interruptedWorkIsSettled() {
        val jobs = Jobs(context)
        val manual = Job(type = JobType.RECORDING, state = JobState.RUNNING, title = "m", detail = "", profile = "p", itemId = "1")
        val film = Job(type = JobType.MOVIE, state = JobState.RUNNING, title = "f", detail = "", profile = "p", itemId = "2")
        val missed = Job(type = JobType.RECORDING, state = JobState.SCHEDULED, title = "s", detail = "", profile = "p", itemId = "3", start = now - 7_200_000, end = now - 3_600_000)
        listOf(manual, film, missed).forEach { jobs.save(it) }
        Scheduler.restore(context)
        assertEquals(JobState.DONE, jobs.get(manual.id)!!.state)
        assertEquals(JobState.PAUSED, jobs.get(film.id)!!.state)
        assertTrue(jobs.get(missed.id)!!.error.startsWith("Missed"))
    }

    @Test fun updateIsFoundFetchedAndChecked() {
        val sum = java.security.MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
        fun json(tag: String) = """{"tag_name":"$tag","assets":[
            {"name":"App-universal.apk","size":300000,"digest":"sha256:$sum","browser_download_url":"$base/update.apk"},
            {"name":"App-arm64-v8a.apk","size":300000,"digest":"sha256:$sum","browser_download_url":"$base/update.apk"},
            {"name":"notes.txt","size":1,"browser_download_url":"$base/notes"}]}"""
        Updates.source = "$base/latest"
        assertNull(Updates.parse(json("v0.4.0"), "0.4.0", listOf("arm64-v8a")))
        assertNull(Updates.parse(json("v0.3.9"), "0.4.0", listOf("arm64-v8a")))
        assertTrue(Updates.newer("0.10.0", "0.9.1"))
        val release = Updates.parse(json("v0.4.1"), "0.4.0", listOf("arm64-v8a"))!!
        assertEquals("0.4.1", release.version)
        val folder = File(context.cacheDir, "update")
        val apk = Updates.download(release, folder)
        assertArrayEquals(payload, apk.readBytes())
        // A file that doesn't match what the release says is thrown away.
        assertThrows(java.io.IOException::class.java) { Updates.download(release.copy(sha256 = "0".repeat(64)), folder) }
        assertThrows(java.io.IOException::class.java) { Updates.download(release.copy(size = 10), folder) }
        assertEquals(0, folder.listFiles()!!.size)
        Updates.source = Updates.RELEASES
    }

    @Test fun updateChannelPicksTheHighestVersionItTakes() {
        fun one(tag: String, pre: Boolean = false, draft: Boolean = false) = """{"tag_name":"$tag","prerelease":$pre,"draft":$draft}"""
        val list = listOf(one("v0.4.0"), one("v2.1.0", draft = true), one("v1.0.0"), one("v1.2.0"), one("v1.3.0", pre = true), one("v0.9.0"))
            .joinToString(",", "[", "]")
        fun tag(channel: UpdateChannel, json: String = list) = Updates.newest(json, channel)?.let { org.json.JSONObject(it).getString("tag_name") }
        assertEquals("v1.2.0", tag(UpdateChannel.STABLE))
        assertEquals("v1.3.0", tag(UpdateChannel.PRERELEASE))
        assertEquals("v1.0.0", tag(UpdateChannel.MAJOR))
        assertNull(tag(UpdateChannel.MAJOR, "[${one("v0.4.0")}]"))
        assertNull(tag(UpdateChannel.STABLE, "[]"))
        assertEquals(UpdateChannel.STABLE, Store(context).updateChannel)
    }

    @Test fun installGoesThroughTheSystemInstallerAndFailsWithDirections() {
        val release = Release("0.4.1", "$base/update.apk", 4, "")
        val file = File(context.cacheDir, "u.apk").apply { writeText("apk!") }
        fun status(code: Int, confirm: android.content.Intent? = null) = tv.lumdot.iptv.ui.InstallReceiver().onReceive(context,
            android.content.Intent().putExtra("version", "0.4.1").putExtra("path", file.path)
                .putExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, code).putExtra(android.content.Intent.EXTRA_INTENT, confirm))
        // The system asks the user: its own confirmation screen is opened.
        status(android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION, android.content.Intent("test.CONFIRM"))
        val app = context.applicationContext as android.app.Application
        assertEquals("test.CONFIRM", org.robolectric.Shadows.shadowOf(app).nextStartedActivity.action)
        status(android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED)
        assertTrue((Updates.state as UpdateState.Ready).note.contains("cancelled"))
        status(android.content.pm.PackageInstaller.STATUS_FAILURE)
        assertTrue((Updates.state as UpdateState.Ready).note.contains("Choose Install"))
        assertEquals(release.version, (Updates.state as UpdateState.Ready).release.version)
        Updates.state = UpdateState.Idle
    }
}

package tv.lumdot.iptv

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import tv.lumdot.iptv.data.*
import tv.lumdot.iptv.play.External
import tv.lumdot.iptv.ui.watch
import java.io.File

/** "Open in external player" on a TV-sized screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class PlayerTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val url = "http://example.invalid/live/0.ts"

    private fun install(pkg: String) {
        val name = ComponentName(pkg, "$pkg.Play")
        val packages = shadowOf(context.packageManager)
        packages.addActivityIfNotPresent(name).exported = true
        packages.addIntentFilterForActivity(name, IntentFilter(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            addDataScheme("http")
            addDataScheme("https")
            addDataType("video/*")
        })
    }

    private fun settle() = repeat(20) { Thread.sleep(25); shadowOf(Looper.getMainLooper()).idle() }

    private fun openChannel(): MainActivity = openMedia(Kind.LIVE)

    private fun openMedia(kind: Kind, watch: Boolean = true): MainActivity {
        val list = File(context.filesDir, "p.m3u").apply { writeText("#EXTM3U\n#EXTINF:-1 group-title=\"News\",Aurora News\n$url\n#EXTINF:-1,Film\nhttps://example.invalid/movie/5.mkv?token=a%2Bb\n") }
        Store(context).apply {
            saveProfile(Profile("p1", SourceType.M3U_FILE, "Home", list.path))
            setGuideSynced("p1", System.currentTimeMillis())
        }
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        settle()
        if (watch) {
            a.watch(a.app.visible(kind).first())
            settle()
        }
        return a
    }

    @Test fun listsInstalledPlayersAndOpensTheChosenOne() {
        install("org.example.one")
        install("org.example.two")
        install("com.android.tv.frameworkpackagestubs")
        val a = openChannel()
        val dialog = ShadowDialog.getLatestDialog()
        assertTrue(dialog.isShowing)
        assertNull("nothing starts before a choice", shadowOf(a).nextStartedActivity)
        val root = dialog.window!!.decorView
        assertNull(root.findViewWithTag<View>("player:com.android.tv.frameworkpackagestubs"))
        val out = File(System.getenv("LUMDOT_SHOTS") ?: "build/shots").apply { mkdirs() }
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        File(out, "tv-player-picker.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        root.findViewWithTag<View>("player:org.example.two").performClick()
        settle()
        val started = shadowOf(a).nextStartedActivity
        assertEquals("org.example.two", started.component!!.packageName)
        assertEquals(url, started.dataString)
        assertFalse(dialog.isShowing)
    }

    @Test fun networkMovieUsesTheExportedPlaybackActivity() {
        val pkg = "org.videolan.vlc"
        install(pkg)
        val direct = ComponentName(pkg, "org.videolan.vlc.gui.video.VideoPlayerActivity")
        shadowOf(context.packageManager).addActivityIfNotPresent(direct).exported = true
        val a = openMedia(Kind.MOVIE)
        ShadowDialog.getLatestDialog().window!!.decorView.findViewWithTag<View>("player:$pkg").performClick()
        val chosen = shadowOf(a).nextStartedActivity
        assertEquals(direct, chosen.component)
        assertEquals(Intent.ACTION_VIEW, chosen.action)
        assertEquals("https://example.invalid/movie/5.mkv?token=a%2Bb", chosen.dataString)
        assertEquals("video/*", chosen.type)
        assertEquals("Film", chosen.getStringExtra("title"))
        assertTrue(chosen.getBooleanExtra("from_external", false))
    }

    @Test fun networkChannelFallsBackWhenDirectActivityIsUnavailable() {
        val pkg = "org.videolan.vlc"
        install(pkg)
        val a = openChannel()
        ShadowDialog.getLatestDialog().window!!.decorView.findViewWithTag<View>("player:$pkg").performClick()
        val chosen = shadowOf(a).nextStartedActivity
        assertEquals(ComponentName(pkg, "$pkg.Play"), chosen.component)
        assertEquals(url, chosen.dataString)
    }

    @Test fun warmedLivePickerOpensWithoutWaitingForAWorker() {
        install("org.example.one")
        val a = openMedia(Kind.LIVE, watch = false)
        val channel = a.app.visible(Kind.LIVE).first()
        a.panel = channel
        a.render("open")
        settle()
        assertNull(shadowOf(a).nextStartedActivity)
        a.watch(channel)
        val dialog = ShadowDialog.getLatestDialog()
        assertTrue(dialog.isShowing)
        assertNotNull(dialog.window!!.decorView.findViewWithTag<View>("player:org.example.one"))
    }

    @Test fun streamIntentKeepsProviderHeadersAndEncodedUrl() {
        val i = External.intent("HTTPS://example.invalid/live/7.ts?token=a%2Fb", "Live", "My Agent", "https://example.invalid/")
        assertEquals("https://example.invalid/live/7.ts?token=a%2Fb", i.dataString)
        assertArrayEquals(arrayOf("User-Agent", "My Agent", "Referer", "https://example.invalid/"), i.getStringArrayExtra("headers"))
        assertEquals("My Agent", i.getBundleExtra("android.media.intent.extra.HTTP_HEADERS")!!.getString("User-Agent"))
    }

    @Test fun saysSoWhenOnlyThePlaceholderIsThere() {
        install("com.android.tv.frameworkpackagestubs")
        val a = openChannel()
        assertTrue(ShadowDialog.getLatestDialog().isShowing)
        assertNull(shadowOf(a).nextStartedActivity)
    }
}

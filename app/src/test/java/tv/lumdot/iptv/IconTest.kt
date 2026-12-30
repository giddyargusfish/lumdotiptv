package tv.lumdot.iptv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Draws the packaged launcher icon and TV banner for a visual check. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "xxxhdpi")
class IconTest {
    @Test fun draw() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val out = File(System.getenv("LUMDOT_SHOTS") ?: "build/shots").apply { mkdirs() }
        for ((name, id, w, h) in listOf(Art("icon", R.mipmap.ic_launcher, 432, 432), Art("banner", R.drawable.banner, 640, 360))) {
            val d = context.getDrawable(id)!!
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, w, h)
            d.draw(Canvas(bitmap))
            File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private data class Art(val name: String, val id: Int, val w: Int, val h: Int)
}

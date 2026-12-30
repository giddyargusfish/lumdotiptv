package tv.lumdot.iptv

import android.graphics.*
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Draws the TV banner: the grid and the name styled as in the side menu. Run with LUMDOT_BANNER=1 to rewrite it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class BannerArt {
    @Test fun draw() {
        Assume.assumeTrue(System.getenv("LUMDOT_BANNER") == "1")
        val s = 4f
        val big = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(big)
        canvas.drawColor(Color.parseColor("#0b0f0e"))
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; textSize = 33 * s }
        val side = 82 * s
        val gap = 14 * s
        val left = (1280 - side - gap - text.measureText("LumdotIPTV")) / 2
        val top = (720 - side) / 2
        val rows = listOf("LLDDD", "LLLLD", "LLLLW", "LLLLD", "LLDDD")
        val cell = Paint(Paint.ANTI_ALIAS_FLAG)
        rows.forEachIndexed { r, row ->
            row.forEachIndexed { c, kind ->
                cell.color = Color.parseColor(when (kind) { 'L' -> "#90e2c5"; 'D' -> "#28392f"; else -> "#eef3f1" })
                val x = left + c * 17 * s
                val y = top + r * 17 * s
                canvas.drawRoundRect(x, y, x + 14 * s, y + 14 * s, 3.5f * s, 3.5f * s, cell)
            }
        }
        val bounds = Rect().also { text.getTextBounds("LIPTV", 0, 5, it) }
        val baseline = 360 - bounds.exactCenterY()
        val start = left + side + gap
        text.color = Color.parseColor("#8fe3c4")
        canvas.drawText("Lumdot", start, baseline, text)
        val after = start + text.measureText("Lumdot")
        text.color = Color.parseColor("#eef3f1")
        canvas.drawText("IPTV", after, baseline, text)
        File("src/main/res/drawable-xhdpi/banner.png").outputStream().use { Bitmap.createScaledBitmap(big, 320, 180, true).compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

package tv.lumdot.iptv.epg

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import tv.lumdot.iptv.data.Http
import java.io.File
import java.io.IOException
import java.io.InputStream

/** One XMLTV file picked from the device, kept as a private copy. It never updates itself. */
object GuideImport {
    const val URL = "import:xmltv"
    const val LABEL = "Imported file"
    private const val MAX_BYTES = 512L * 1024 * 1024

    fun file(context: Context) = File(context.filesDir, "guide-import/guide.xmltv")

    fun displayName(context: Context, uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "guide.xml"

    /** Copies and checks the whole file before it replaces the earlier import. Throws and keeps the old one if bad. */
    @Synchronized
    fun save(context: Context, input: InputStream) {
        val target = file(context)
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "incoming.part")
        try {
            temp.outputStream().use { out ->
                val buffer = ByteArray(65536)
                var total = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) throw IOException("That file is too large")
                    out.write(buffer, 0, n)
                }
            }
            var programmes = false
            try {
                Http.unzip(temp.inputStream()).use { stream ->
                    require(Xmltv.parse(stream, 0, Long.MAX_VALUE, { _, _ -> programmes = true; false }) {})
                    // Read to the end so a cut-off .gz fails its own length and checksum test.
                    val rest = ByteArray(8192)
                    while (stream.read(rest) >= 0) Unit
                }
            } catch (e: Exception) {
                throw IOException("That isn't a readable XMLTV file (.xml or .xml.gz)")
            }
            if (!programmes) throw IOException("That XMLTV file has no programmes")
            if (!temp.renameTo(target)) throw IOException("Couldn't save the guide file")
        } finally {
            temp.delete()
        }
    }
}

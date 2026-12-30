package tv.lumdot.iptv.record

import tv.lumdot.iptv.data.Http
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URL
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Saves streams and files to disk. No player is involved. */
object Transfer {
    /** Resumable file download. Returns true when complete, false when [stop] asked to pause. */
    fun download(url: String, file: File, headers: Map<String, String>, stop: () -> Boolean, progress: (Long, Long) -> Unit): Boolean {
        var have = if (file.exists()) file.length() else 0L
        val c = try {
            Http.open(url, if (have > 0) headers + ("Range" to "bytes=$have-") else headers)
        } catch (e: Http.StatusException) {
            if (e.code == 416 && have > 0) return true else throw e
        }
        if (have > 0 && c.responseCode != 206) have = 0 // server ignored the range: start over
        val length = c.getHeaderField("Content-Length")?.toLongOrNull()
        val total = length?.plus(have) ?: -1
        c.inputStream.use { input ->
            FileOutputStream(file, have > 0).use { out ->
                val buffer = ByteArray(65536)
                while (true) {
                    if (stop()) return false
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    have += n
                    progress(have, total)
                }
            }
        }
        if (total > 0 && have < total) throw IOException("The download was cut off")
        return true
    }

    /**
     * Records until [stop] says so. Plain streams are appended as they arrive and reconnected if they
     * drop; HLS playlists are followed segment by segment.
     */
    fun record(url: String, file: File, headers: Map<String, String>, stop: () -> Boolean, renew: (() -> String?)? = null, progress: (Long) -> Unit) {
        var url = url
        var renewal = renew
        var failures = 0
        var written = if (file.exists()) file.length() else 0L
        while (!stop()) {
            try {
                val c = Http.open(url, headers)
                val type = c.contentType.orEmpty().lowercase()
                if (type.contains("mpegurl") || c.url.path.endsWith(".m3u8")) {
                    c.disconnect()
                    hls(url, file, headers, stop, progress)
                    return
                }
                c.inputStream.use { input ->
                    FileOutputStream(file, true).use { out ->
                        val buffer = ByteArray(65536)
                        while (!stop()) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            written += n
                            failures = 0
                            progress(written)
                        }
                    }
                }
                if (!stop()) { failures++; pause(2000, stop) }
            } catch (e: IOException) {
                val again = renewal
                if (e is Http.StatusException && written == 0L && again != null) {
                    renewal = null
                    val next = runCatching(again).getOrNull()
                    if (next != null && next != url) { url = next; continue }
                }
                failures++
                if (failures > 30) throw e
                pause(minOf(30_000L, failures * 2000L), stop)
            }
            if (failures > 30) throw IOException("The stream ended")
        }
    }

    data class Segment(val sequence: Long, val url: String, val keyUrl: String?, val iv: ByteArray?)
    data class Playlist(val variant: String?, val segments: List<Segment>, val init: String?, val ended: Boolean, val target: Int)

    fun parse(text: String, base: String): Playlist {
        fun absolute(u: String) = URL(URL(base), u).toString()
        fun attribute(line: String, name: String) = Regex("""$name=("[^"]*"|[^,]*)""").find(line)?.groupValues?.get(1)?.trim('"')
        var sequence = 0L
        var key: String? = null
        var iv: ByteArray? = null
        var init: String? = null
        var ended = false
        var target = 6
        var bandwidth = -1L
        var best = -1L
        var variant: String? = null
        val segments = ArrayList<Segment>()
        var expectSegment = false
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXT-X-STREAM-INF") -> bandwidth = attribute(line, "BANDWIDTH")?.toLongOrNull() ?: 0
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> sequence = line.substringAfter(':').toLong()
                line.startsWith("#EXT-X-TARGETDURATION:") -> target = line.substringAfter(':').toIntOrNull() ?: 6
                line.startsWith("#EXT-X-KEY:") -> {
                    val method = attribute(line, "METHOD")
                    if (method == "AES-128") {
                        key = attribute(line, "URI")?.let { absolute(it) }
                        iv = attribute(line, "IV")?.removePrefix("0x")?.removePrefix("0X")?.chunked(2)?.map { it.toInt(16).toByte() }?.toByteArray()
                    } else if (method == "NONE") { key = null; iv = null }
                    else throw IOException("This stream is protected and can't be saved")
                }
                line.startsWith("#EXT-X-MAP:") -> init = attribute(line, "URI")?.let { absolute(it) }
                line.startsWith("#EXTINF") -> expectSegment = true
                line == "#EXT-X-ENDLIST" -> ended = true
                line.isEmpty() || line.startsWith("#") -> {}
                bandwidth >= 0 -> { if (bandwidth > best) { best = bandwidth; variant = absolute(line) }; bandwidth = -1 }
                expectSegment -> { segments.add(Segment(sequence++, absolute(line), key, iv)); expectSegment = false }
            }
        }
        return Playlist(variant, segments, init, ended, target)
    }

    private fun hls(url: String, file: File, headers: Map<String, String>, stop: () -> Boolean, progress: (Long) -> Unit) {
        var playlistUrl = url
        var last = -1L
        var wroteInit = false
        var failures = 0
        var written = file.length()
        val keys = HashMap<String, ByteArray>()
        FileOutputStream(file, true).use { out ->
            while (!stop()) {
                try {
                    val connection = Http.open(playlistUrl, headers)
                    val list = parse(connection.inputStream.bufferedReader().use { it.readText() }, connection.url.toString())
                    if (list.variant != null) { playlistUrl = list.variant; continue }
                    if (!wroteInit && list.init != null) {
                        val bytes = Http.open(list.init, headers).inputStream.use { it.readBytes() }
                        out.write(bytes); written += bytes.size; wroteInit = true
                    }
                    // A restarted stream counts from the beginning again.
                    if (list.segments.isNotEmpty() && list.segments.last().sequence < last - list.segments.size) last = -1
                    for (s in list.segments) {
                        if (stop()) break
                        if (s.sequence <= last) continue
                        var bytes = Http.open(s.url, headers).inputStream.use { it.readBytes() }
                        s.keyUrl?.let { k ->
                            val key = keys.getOrPut(k) { Http.open(k, headers).inputStream.use { it.readBytes() } }
                            val iv = s.iv ?: ByteArray(16).also { a -> for (i in 0..7) a[15 - i] = (s.sequence shr (8 * i)).toByte() }
                            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
                            bytes = cipher.doFinal(bytes)
                        }
                        out.write(bytes)
                        written += bytes.size
                        last = s.sequence
                        failures = 0
                        progress(written)
                    }
                    if (list.ended) return
                    pause(maxOf(1000L, list.target * 500L), stop)
                } catch (e: IOException) {
                    if (++failures > 30) throw e
                    pause(minOf(30_000L, failures * 2000L), stop)
                }
            }
        }
    }

    private fun pause(ms: Long, stop: () -> Boolean) {
        var left = ms
        while (left > 0 && !stop()) { Thread.sleep(minOf(250L, left)); left -= 250 }
    }
}

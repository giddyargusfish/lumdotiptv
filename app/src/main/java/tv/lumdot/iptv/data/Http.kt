package tv.lumdot.iptv.data

import tv.lumdot.iptv.BuildConfig
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

object Http {
    const val USER_AGENT = "LumdotIPTV/${BuildConfig.VERSION_NAME}"

    class StatusException(val code: Int) : IOException("The server answered with error $code")

    /** Opens a GET, following redirects, including between http and https. */
    fun open(url: String, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 20_000): HttpURLConnection {
        var current = url
        repeat(6) {
            val c = URL(current).openConnection() as HttpURLConnection
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", USER_AGENT)
            headers.forEach { (k, v) -> if (v.isNotEmpty()) c.setRequestProperty(k, v) }
            val code = c.responseCode
            if (code in 300..399) {
                current = URL(URL(current), c.getHeaderField("Location") ?: throw StatusException(code)).toString()
                c.disconnect()
            } else {
                if (code >= 400) { c.disconnect(); throw StatusException(code) }
                return c
            }
        }
        throw IOException("Too many redirects")
    }

    fun text(url: String, headers: Map<String, String> = emptyMap()): String =
        stream(url, headers).use { it.readBytes().toString(Charsets.UTF_8) }

    /** Body stream, unpacked if it is gzip whether or not the server says so. */
    fun stream(url: String, headers: Map<String, String> = emptyMap()): InputStream = unzip(open(url, headers).inputStream)

    fun unzip(raw: InputStream): InputStream {
        val s = raw.buffered(65536)
        s.mark(2)
        val gz = s.read() == 0x1f && s.read() == 0x8b
        s.reset()
        return if (gz) GZIPInputStream(s, 65536) else s
    }
}

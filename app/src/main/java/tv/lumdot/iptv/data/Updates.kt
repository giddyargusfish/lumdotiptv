package tv.lumdot.iptv.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** A newer build of this app, as published with one of its releases. */
data class Release(val version: String, val url: String, val size: Long, val sha256: String)

/** Where the Update card in Settings stands. */
sealed class UpdateState {
    object Idle : UpdateState()
    object Checking : UpdateState()
    object Current : UpdateState()
    class Available(val release: Release) : UpdateState()
    class Downloading(val release: Release) : UpdateState()
    class Ready(val release: Release, val file: File, val note: String = "") : UpdateState()
    class Failed(val message: String, val release: Release? = null) : UpdateState()
}

/** Which releases the Update card offers. */
enum class UpdateChannel(val label: String) {
    /** Every normal release. */
    STABLE("Stable"),
    /** Test builds as well. */
    PRERELEASE("Pre-release"),
    /** Only whole versions: 1.0.0, 2.0.0 and so on. */
    MAJOR("Major only");

    fun takes(version: String, prerelease: Boolean): Boolean = when (this) {
        STABLE -> !prerelease
        PRERELEASE -> true
        MAJOR -> !prerelease && Regex("[1-9]\\d*\\.0\\.0").matches(version)
    }
}

object Updates {
    const val RELEASES = "https://api.github.com/repos/giddyargusfish/lumdotiptv/releases?per_page=100"

    /** Outlives the screen, which Android may rebuild while the installer is up. */
    var state: UpdateState = UpdateState.Idle
    /** Redraws the card, when it is showing. */
    var changed: (() -> Unit)? = null

    fun set(next: UpdateState) {
        state = next
        changed?.invoke()
    }

    /** Where [check] looks; tests point it at their own server. */
    var source = RELEASES

    /** The channel's newest release if it is newer than [installed], else null. */
    fun check(installed: String, abis: List<String>, channel: UpdateChannel): Release? =
        newest(Http.text(source, mapOf("Accept" to "application/vnd.github+json")), channel)?.let { parse(it, installed, abis) }

    /** The highest version the channel takes, from GitHub's list of releases. */
    fun newest(json: String, channel: UpdateChannel): String? {
        val list = JSONArray(json)
        var best: JSONObject? = null
        var bestVersion = ""
        for (i in 0 until list.length()) {
            val release = list.getJSONObject(i)
            val version = release.getString("tag_name").removePrefix("v")
            if (release.optBoolean("draft") || !channel.takes(version, release.optBoolean("prerelease"))) continue
            if (best == null || newer(version, bestVersion)) { best = release; bestVersion = version }
        }
        return best?.toString()
    }

    fun parse(json: String, installed: String, abis: List<String>): Release? {
        val release = JSONObject(json)
        val version = release.getString("tag_name").removePrefix("v")
        if (!newer(version, installed)) return null
        val assets = release.getJSONArray("assets")
        val apks = (0 until assets.length()).map { assets.getJSONObject(it) }.filter { it.getString("name").endsWith(".apk") }
        // The build made for this device first, then the one made for every device.
        val asset = (abis + "universal").firstNotNullOfOrNull { abi -> apks.firstOrNull { it.getString("name").endsWith("-$abi.apk") } }
            ?: apks.firstOrNull() ?: throw IOException("That release has no app file")
        val url = asset.getString("browser_download_url")
        if (source.startsWith("https://") && !url.startsWith("https://")) throw IOException("The download link isn't secure")
        val digest = asset.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:").orEmpty()
        return Release(version, url, asset.getLong("size"), digest)
    }

    /** Compares dotted version numbers part by part, so 0.10.0 is newer than 0.9.1. */
    fun newer(candidate: String, installed: String): Boolean {
        val a = parts(candidate)
        val b = parts(installed)
        for (i in 0 until maxOf(a.size, b.size)) {
            val d = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 })
            if (d != 0) return d > 0
        }
        return false
    }

    private fun parts(version: String) = version.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }

    /** Saves the release as the only file in [folder]; a file that doesn't match the release is thrown away. */
    fun download(release: Release, folder: File): File {
        folder.mkdirs()
        folder.listFiles()?.forEach { it.delete() }
        val part = File(folder, "update.part")
        val hash = MessageDigest.getInstance("SHA-256")
        var total = 0L
        try {
            Http.open(release.url).inputStream.use { input ->
                part.outputStream().use { out ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > release.size) break
                        hash.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                    }
                }
            }
            val sum = hash.digest().joinToString("") { "%02x".format(it) }
            if (total != release.size || (release.sha256.isNotEmpty() && !sum.equals(release.sha256, true)))
                throw IOException("The downloaded file doesn't match the release")
            val apk = File(folder, "LumdotIPTV-${release.version.filter { it.isDigit() || it == '.' }}.apk")
            if (!part.renameTo(apk)) throw IOException("The update couldn't be saved")
            return apk
        } finally {
            part.delete()
        }
    }
}

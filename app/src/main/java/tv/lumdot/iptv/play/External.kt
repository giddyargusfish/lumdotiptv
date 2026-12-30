package tv.lumdot.iptv.play

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.graphics.drawable.Drawable
import android.util.LruCache
import java.util.concurrent.Executors
import androidx.core.content.FileProvider
import java.io.File

/** The only way anything is watched: Android's standard hand-off to the user's video player. */
object External {
    fun intent(url: String, title: String, userAgent: String = "", referrer: String = ""): Intent {
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url).normalizeScheme(), "video/*")
        intent.putExtra("title", title)
        val headers = ArrayList<String>()
        if (userAgent.isNotEmpty()) headers.addAll(listOf("User-Agent", userAgent))
        if (referrer.isNotEmpty()) headers.addAll(listOf("Referer", referrer))
        if (headers.isNotEmpty()) {
            intent.putExtra("headers", headers.toTypedArray())
            intent.putExtra("android.media.intent.extra.HTTP_HEADERS", Bundle().apply { headers.chunked(2).forEach { putString(it[0], it[1]) } })
        }
        return intent
    }

    fun fileIntent(context: Context, file: File, title: String): Intent {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/*").putExtra("title", title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** Installed apps that can play this. Some TVs ship a placeholder that only flashes a black screen; it is not a player. */
    fun players(context: Context, intent: Intent): List<ResolveInfo> =
        context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY).filter {
            val app = it.activityInfo
            app.exported && app.packageName != context.packageName && !app.packageName.contains("frameworkpackagestubs")
        }.distinctBy { it.activityInfo.packageName }

    data class Player(val activity: ActivityInfo, val label: String, val icon: Drawable.ConstantState?)

    /** Short-lived, exact-intent cache. Only UI-thread callers access the cache and waiters. */
    class Directory(private val context: Context) {
        private data class CacheEntry(val expiry: Long, val players: List<Player>)
        private val cache = LruCache<Intent.FilterComparison, CacheEntry>(16)
        private val waiting = HashMap<Intent.FilterComparison, MutableList<(List<Player>) -> Unit>>()
        private val main = Handler(Looper.getMainLooper())
        private var generation = 0

        fun invalidate() {
            generation++
            cache.evictAll()
        }

        fun get(intent: Intent, done: ((List<Player>) -> Unit)? = null) {
            val probe = Intent(intent).replaceExtras(null as Bundle?)
            val key = Intent.FilterComparison(probe)
            cache.get(key)?.takeIf { SystemClock.elapsedRealtime() < it.expiry }?.let { done?.invoke(it.players); return }
            waiting[key]?.let { if (done != null) it.add(done); return }
            waiting[key] = mutableListOf<(List<Player>) -> Unit>().apply { if (done != null) add(done) }
            val requested = generation
            discovery.execute {
                val pm = context.packageManager
                val matches = runCatching {
                    players(context, probe).map {
                        Player(it.activityInfo, it.loadLabel(pm).toString(), runCatching { it.loadIcon(pm).constantState }.getOrNull())
                    }
                }.getOrDefault(emptyList())
                main.post {
                    val callbacks = waiting.remove(key).orEmpty()
                    if (requested == generation && matches.isNotEmpty()) cache.put(key, CacheEntry(SystemClock.elapsedRealtime() + 10_000, matches))
                    if (requested != generation && callbacks.isNotEmpty()) callbacks.forEach { get(probe, it) }
                    else callbacks.forEach { it(matches) }
                }
            }
        }
    }

    private val discovery = Executors.newSingleThreadExecutor { task ->
        Thread(task, "player-discovery").apply { isDaemon = true }
    }

    private val directVideo = mapOf(
        "org.videolan.vlc" to "org.videolan.vlc.gui.video.VideoPlayerActivity"
    )

    /** Keep the selected package; use its exported video entry point when available. */
    fun startChosen(context: Context, intent: Intent, player: ActivityInfo): Boolean {
        val pkg = player.packageName
        val standard = Intent(intent).setClassName(pkg, player.name)
        val scheme = intent.data?.scheme
        if (scheme == "http" || scheme == "https") {
            val component = directVideo[pkg]?.let { ComponentName(pkg, it) }
            if (component != null) {
                @Suppress("DEPRECATION")
                val activity = try { context.packageManager.getActivityInfo(component, 0) }
                    catch (_: PackageManager.NameNotFoundException) { null }
                    catch (_: SecurityException) { null }
                if (activity?.exported == true && activity.enabled &&
                    start(context, Intent(intent).setComponent(component).putExtra("from_external", true))) return true
            }
        }
        return start(context, standard)
    }

    /** Returns false when the player couldn't be started. */
    fun start(context: Context, intent: Intent) = try {
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) { false } catch (e: SecurityException) { false }
}

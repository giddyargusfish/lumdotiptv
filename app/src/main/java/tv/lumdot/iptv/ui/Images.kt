package tv.lumdot.iptv.ui

import android.content.Context
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import android.view.View
import android.os.SystemClock
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicInteger
import tv.lumdot.iptv.data.Http
import java.io.File
import java.util.concurrent.Executors

/** Small image loader with memory and disk cache. */
object Images {
    private val pool = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 10).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private data class Key(val url: String, val width: Int)
    private class Pending {
        val views = LinkedHashSet<Request>()
        val count = AtomicInteger()
    }
    private val waiting = HashMap<Key, Pending>()
    private val failures = LruCache<Key, Long>(128)
    private val diskLocks = Array(32) { Any() }

    private class Request(view: ImageView, val key: Key) : View.OnAttachStateChangeListener {
        val ref = WeakReference(view)
        override fun onViewAttachedToWindow(v: View) { enqueue(this) }
        override fun onViewDetachedFromWindow(v: View) { cancel(this) }
    }

    fun load(view: ImageView, url: String, width: Int) {
        (view.tag as? Request)?.let { view.removeOnAttachStateChangeListener(it); cancel(it) }
        view.tag = null
        view.setImageDrawable(null)
        if (url.isEmpty() || width <= 0) return
        val request = Request(view, Key(url, width))
        view.tag = request
        view.addOnAttachStateChangeListener(request)
        if (view.isAttachedToWindow) enqueue(request)
    }

    private fun token(key: Key) = "${key.width}:${key.url}"

    private fun cancel(request: Request) {
        waiting[request.key]?.let { if (it.views.remove(request)) it.count.decrementAndGet() }
    }

    private fun enqueue(request: Request) {
        val view = request.ref.get() ?: return
        val key = request.key
        cache.get(token(key))?.let { view.setImageBitmap(it); return }
        if ((failures.get(key) ?: 0) > SystemClock.elapsedRealtime()) return
        waiting[key]?.let { if (it.views.add(request)) it.count.incrementAndGet(); return }
        val job = Pending().apply { views.add(request); count.set(1) }
        waiting[key] = job
        val context = view.context.applicationContext
        pool.execute {
            val attempted = job.count.get() > 0
            val bitmap = if (!attempted) null else runCatching {
                val file = synchronized(diskLocks[(key.url.hashCode() and Int.MAX_VALUE) % diskLocks.size]) { fetch(context, key.url) }
                decode(file, key.width)
            }.getOrNull()
            main.post {
                waiting.remove(key)
                if (bitmap != null) {
                    cache.put(token(key), bitmap)
                    job.views.forEach { subscriber ->
                        subscriber.ref.get()?.takeIf { it.tag === subscriber && it.isAttachedToWindow }?.setImageBitmap(bitmap)
                    }
                } else if (attempted) failures.put(key, SystemClock.elapsedRealtime() + 15_000)
                else job.views.forEach { enqueue(it) } // A replacement view attached after the worker skipped the old one.
            }
        }
    }

    private fun fetch(context: Context, url: String): File {
        val dir = File(context.cacheDir, "images").apply { mkdirs() }
        val file = File(dir, Integer.toHexString(url.hashCode()) + "-" + url.length)
        if (!file.exists()) {
            val temp = File(dir, file.name + ".part" + Thread.currentThread().id)
            val connection = Http.open(url, timeoutMs = 10_000)
            try {
                connection.inputStream.use { i -> temp.outputStream().use { i.copyTo(it) } }
                check(temp.renameTo(file)) { "Could not store artwork" }
            } finally {
                connection.disconnect()
                if (temp.exists()) temp.delete()
            }
        }
        return file
    }

    private fun decode(file: File, width: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample / 2 >= width || maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}

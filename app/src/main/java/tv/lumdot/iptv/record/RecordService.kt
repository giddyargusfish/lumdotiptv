package tv.lumdot.iptv.record

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import tv.lumdot.iptv.MainActivity
import tv.lumdot.iptv.R
import tv.lumdot.iptv.data.Store
import tv.lumdot.iptv.source.Source
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Foreground service doing all recording and downloading; keeps the device awake while it works. */
class RecordService : Service() {
    private val running = ConcurrentHashMap<String, Thread>()
    private val stopping = ConcurrentHashMap.newKeySet<String>()
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        foreground()
        val jobs = Jobs(this)
        val id = intent?.getStringExtra(EXTRA_ID)
        when (intent?.action) {
            ACTION_START -> id?.let { jobs.get(it) }?.let { start(it) }
            ACTION_STOP -> id?.let { stop(it) }
            // Restarted by the system: pick up whatever was in progress.
            else -> jobs.all().filter { it.state == JobState.RUNNING }.forEach { start(it) }
        }
        finishIfIdle()
        return START_STICKY
    }

    @Synchronized
    private fun start(job: Job) {
        if (running.containsKey(job.id)) return
        stopping.remove(job.id)
        val jobs = Jobs(this)
        if (job.file.isEmpty()) job.file = newFile(job).path
        job.state = JobState.RUNNING
        job.error = ""
        if (!jobs.update(job)) return
        hold()
        val thread = Thread {
            var saved = 0L
            fun progress(bytes: Long, total: Long) {
                job.bytes = bytes
                job.total = total
                val now = System.currentTimeMillis()
                if (now - saved > 1000) { saved = now; if (!jobs.update(job)) stopping.add(job.id) }
            }
            val headers = mapOf("User-Agent" to job.userAgent, "Referer" to job.referrer)
            val folder = File(job.file).parentFile
            var full = false
            var looked = 0L
            /** Recording stops while there is still room left on the device. Looked up every two seconds. */
            fun noRoom(): Boolean {
                val now = System.currentTimeMillis()
                if (!full && now - looked >= 2000 && folder != null) { looked = now; full = folder.usableSpace < minFree }
                return full
            }
            fun over() = job.id in stopping || (job.end > 0 && job.type == JobType.RECORDING && System.currentTimeMillis() >= job.end)
            fun stopped() = over() || noRoom()
            try {
                val complete = when {
                    noRoom() -> false
                    job.type == JobType.RECORDING -> {
                        record(job, headers, ::stopped) { progress(it, -1) }
                        true
                    }
                    else -> {
                        val url = job.url.ifEmpty { freshUrl(job) }
                        if (url.substringBefore('?').endsWith(".m3u8")) {
                            File(job.file).delete()
                            Transfer.record(url, File(job.file), headers, ::stopped) { progress(it, -1) }
                            !stopped()
                        } else Transfer.download(url, File(job.file), headers, ::stopped, ::progress)
                    }
                }
                job.state = if (complete || job.type == JobType.RECORDING) JobState.DONE else JobState.PAUSED
                if (full) job.error = "Stopped: the device is almost out of space"
                else if (job.type == JobType.RECORDING && File(job.file).length() == 0L) job.error = "Nothing was recorded"
            } catch (e: Exception) {
                job.error = e.message ?: "Failed"
                job.state = if (job.type == JobType.RECORDING) JobState.DONE else JobState.PAUSED
            }
            job.bytes = File(job.file).length()
            // A cancelled or deleted job must not come back.
            if (!jobs.update(job)) File(job.file).delete()
            running.remove(job.id)
            active.remove(job.id)
            stopping.remove(job.id)
            finishIfIdle()
        }
        running[job.id] = thread
        active.add(job.id)
        thread.start()
    }

    /**
     * Records [job]. While nothing has been saved yet and its time slot is still open, a failed
     * start is tried again with a fresh link. A recording without an end gets one minute of tries.
     */
    private fun record(job: Job, headers: Map<String, String>, stopped: () -> Boolean, progress: (Long) -> Unit) {
        val last = if (job.end > 0) job.end else System.currentTimeMillis() + 60_000
        while (true) {
            try {
                val url = job.url.ifEmpty { freshUrl(job) }
                val renew = if (job.url.isEmpty()) ({ RecordingLink.renewed(Store(this).profiles().first { it.id == job.profile }, job) }) else null
                Transfer.record(url, File(job.file), headers, stopped, renew, progress)
                return
            } catch (e: Exception) {
                if (File(job.file).length() > 0 || stopped() || System.currentTimeMillis() + retryDelay >= last) throw e
                val next = System.currentTimeMillis() + retryDelay
                while (System.currentTimeMillis() < next && !stopped()) Thread.sleep(minOf(250L, retryDelay))
                if (stopped()) return
            }
        }
    }

    /** Scheduled recordings ask the provider for their link when they start, not when booked. */
    private fun freshUrl(job: Job): String = RecordingLink.of(Store(this).profiles().first { it.id == job.profile }, job)

    private fun stop(id: String) {
        if (running.containsKey(id)) stopping.add(id)
        val jobs = Jobs(this)
        val job = jobs.get(id) ?: return
        if (!running.containsKey(id) && job.state == JobState.RUNNING) {
            job.state = if (job.type == JobType.RECORDING) JobState.DONE else JobState.PAUSED
            jobs.save(job)
        }
    }

    private fun newFile(job: Job): File {
        val dir = (getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: File(filesDir, "movies")).apply { mkdirs() }
        val safe = job.title.replace(Regex("""[^\p{L}\p{N} ._-]"""), "_").take(80).trim()
        val ext = if (job.type == JobType.RECORDING || job.type == JobType.CATCHUP) "ts"
            else job.url.substringBefore('?').substringAfterLast('.', "mp4").takeIf { it.length in 2..4 && it != "m3u8" } ?: "ts"
        return File(dir, "$safe ${job.id}.$ext")
    }

    private fun hold() {
        if (wake == null) {
            wake = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lumdot:record").apply { setReferenceCounted(false) }
            @Suppress("DEPRECATION")
            wifi = (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "lumdot:record").apply { setReferenceCounted(false) }
        }
        wake?.acquire()
        wifi?.acquire()
    }

    @Synchronized
    private fun finishIfIdle() {
        if (running.isNotEmpty()) return
        wake?.takeIf { it.isHeld }?.release()
        wifi?.takeIf { it.isHeld }?.release()
        @Suppress("DEPRECATION")
        stopForeground(true)
        stopSelf()
    }

    private fun foreground() {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(NotificationChannel(CHANNEL, "Recording and downloads", NotificationManager.IMPORTANCE_LOW))
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = builder.setSmallIcon(R.drawable.ic_notify).setContentTitle("LumdotIPTV")
            .setContentText("Recording or downloading").setContentIntent(open).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(1, notification)
    }

    companion object {
        /** Free space that recording and downloads always leave alone. */
        internal var minFree = 300L * 1024 * 1024
        internal var retryDelay = 15_000L
        /** Jobs being worked on in this process. */
        val active: MutableSet<String> = ConcurrentHashMap.newKeySet()
        private const val CHANNEL = "transfers"
        const val ACTION_START = "tv.lumdot.iptv.START"
        const val ACTION_STOP = "tv.lumdot.iptv.STOP"
        const val EXTRA_ID = "id"

        fun send(context: Context, action: String, id: String) {
            val intent = Intent(context, RecordService::class.java).setAction(action).putExtra(EXTRA_ID, id)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
        }
    }
}

/** Exact alarms for scheduled recordings; they survive restarts through [BootReceiver]. */
object Scheduler {
    private fun alarm(context: Context, id: String) = PendingIntent.getBroadcast(
        context, id.hashCode(), Intent(context, AlarmReceiver::class.java).setData(android.net.Uri.parse("job:$id")),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun schedule(context: Context, job: Job) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        // An alarm clock entry is exact, wakes from deep sleep and may start a foreground service.
        manager.setAlarmClock(AlarmManager.AlarmClockInfo(maxOf(job.start, System.currentTimeMillis() + 1000), open), alarm(context, job.id))
    }

    fun cancel(context: Context, id: String) = (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(alarm(context, id))

    /** After a reboot, update or force-close: book future recordings again and settle unfinished work. */
    fun restore(context: Context, now: Long = System.currentTimeMillis()) {
        val jobs = Jobs(context)
        for (job in jobs.all()) {
            if (job.state == JobState.RUNNING) {
                if (job.id in RecordService.active) continue
                // A timed recording still inside its slot carries on. Anything else waits or is finished.
                if (job.type == JobType.RECORDING && job.end > now) RecordService.send(context, RecordService.ACTION_START, job.id)
                else {
                    job.state = if (job.type == JobType.RECORDING) JobState.DONE else JobState.PAUSED
                    jobs.save(job)
                }
            } else if (job.state == JobState.SCHEDULED) {
                if (job.end in 1..now) {
                    job.state = JobState.DONE
                    job.error = "Missed: the device was off"
                    jobs.save(job)
                } else if (job.start > now) schedule(context, job)
                else RecordService.send(context, RecordService.ACTION_START, job.id)
            }
        }
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.data?.schemeSpecificPart ?: return
        val job = Jobs(context).get(id) ?: return
        if (job.state == JobState.SCHEDULED) RecordService.send(context, RecordService.ACTION_START, id)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            Scheduler.restore(context)
            Reminders.restore(context)
        }
    }
}

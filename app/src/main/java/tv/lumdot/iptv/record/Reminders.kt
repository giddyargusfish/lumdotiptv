package tv.lumdot.iptv.record

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import org.json.JSONObject
import tv.lumdot.iptv.MainActivity
import tv.lumdot.iptv.R
import tv.lumdot.iptv.data.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** "Tell me before it starts" for one event on one channel. */
data class Reminder(val id: String, val profile: String, val channel: String, val channelName: String, val group: String, val title: String, val start: Long)

object Reminders {
    /** How long before the start the reminder is due. */
    const val AHEAD = 10 * 60_000L
    private const val CHANNEL = "reminders"

    private fun prefs(context: Context) = context.getSharedPreferences("reminders", Context.MODE_PRIVATE)

    fun id(profile: String, title: String, start: Long) = "$profile|$start|$title"

    fun get(context: Context, id: String): Reminder? = prefs(context).getString(id, null)?.let { read(id, it) }

    private fun read(id: String, text: String): Reminder? =
        runCatching {
            val o = JSONObject(text)
            Reminder(id, o.getString("profile"), o.getString("channel"), o.getString("name"), o.optString("group"), o.getString("title"), o.getLong("start"))
        }.getOrNull()

    fun add(context: Context, r: Reminder) {
        prefs(context).edit().putString(r.id, JSONObject().put("profile", r.profile).put("channel", r.channel).put("name", r.channelName)
            .put("group", r.group).put("title", r.title).put("start", r.start).toString()).apply()
        schedule(context, r)
    }

    fun remove(context: Context, id: String) {
        prefs(context).edit().remove(id).apply()
        (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(alarm(context, id))
    }

    /** After a restart or an update: book what is still to come and forget what has started. */
    fun restore(context: Context, now: Long = System.currentTimeMillis()) {
        for (key in prefs(context).all.keys.toList()) {
            val r = get(context, key)
            if (r == null || r.start <= now) remove(context, key) else schedule(context, r)
        }
    }

    private fun alarm(context: Context, id: String) = PendingIntent.getBroadcast(context, id.hashCode(),
        Intent(context, ReminderReceiver::class.java).setData(Uri.parse("reminder:" + Uri.encode(id))),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** An ordinary alarm: a few minutes of slack is fine, and it needs no special permission. */
    private fun schedule(context: Context, r: Reminder) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val due = maxOf(r.start - AHEAD, System.currentTimeMillis() + 1000)
        if (Build.VERSION.SDK_INT >= 23) manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, due, alarm(context, r.id))
        else manager.set(AlarmManager.RTC_WAKEUP, due, alarm(context, r.id))
    }

    fun words(context: Context, r: Reminder): String {
        val zone = Store(context).timezone?.let { TimeZone.getTimeZone(it) } ?: TimeZone.getDefault()
        val at = SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = zone }.format(Date(r.start))
        return "Starts at $at on ${r.channelName}"
    }

    /** Nothing is said about a channel that has been locked or hidden since. */
    fun mayShow(context: Context, r: Reminder, unlocked: Boolean): Boolean {
        val store = Store(context)
        // Its playlist may have been removed since.
        if (store.profiles().none { it.id == r.profile }) return false
        if (r.group in store.hiddenCategories(r.profile, Kind.LIVE)) return false
        if (!store.hasPin || unlocked) return true
        return r.channel !in store.locked(r.profile, Kind.LIVE) && r.group !in store.lockedCategories(r.profile, Kind.LIVE)
    }

    private fun fired(context: Context) = context.getSharedPreferences("reminders-fired", Context.MODE_PRIVATE)

    /**
     * The reminder behind a tapped notification, once. The activity is open to other apps, so what an intent
     * says is not trusted: only the id of a reminder that came due here leads anywhere.
     */
    fun take(context: Context, id: String): Reminder? {
        val text = fired(context).getString(id, null) ?: return null
        fired(context).edit().remove(id).apply()
        return read(id, text)
    }

    fun due(context: Context, id: String) {
        val text = prefs(context).getString(id, null) ?: return
        val r = read(id, text) ?: return
        prefs(context).edit().remove(id).apply()
        val screen = MainActivity.shown
        if (!mayShow(context, r, screen?.app?.unlocked == true)) return
        // With the app on screen, ask there. This is also what a TV can show.
        if (screen != null) { screen.reminderDue(r); return }
        // Keep the last few, for the tap on their notification.
        val kept = fired(context)
        val edit = kept.edit()
        if (kept.all.size >= 20) edit.clear()
        edit.putString(id, text).apply()
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(NotificationChannel(CHANNEL, "Event reminders", NotificationManager.IMPORTANCE_HIGH))
        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, CHANNEL)
            else Notification.Builder(context).setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL)
        val open = Intent(context, MainActivity::class.java).setData(Uri.parse("reminder:" + Uri.encode(id)))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val notification = builder.setSmallIcon(R.drawable.ic_notify).setContentTitle(r.title).setContentText(words(context, r))
            .setContentIntent(PendingIntent.getActivity(context, id.hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).build()
        manager.notify(id, 2, notification)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Reminders.due(context, Uri.decode(intent.data?.encodedSchemeSpecificPart ?: return))
    }
}

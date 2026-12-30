package tv.lumdot.iptv.ui

import tv.lumdot.iptv.MainActivity
import tv.lumdot.iptv.data.*
import tv.lumdot.iptv.play.External
import tv.lumdot.iptv.record.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

fun MainActivity.timeZone(): TimeZone = app.store.timezone?.let { TimeZone.getTimeZone(it) } ?: TimeZone.getDefault()

fun MainActivity.format(pattern: String, time: Long): String =
    SimpleDateFormat(pattern, Locale.US).apply { timeZone = timeZone() }.format(Date(time))

fun MainActivity.clock(time: Long) = format("HH:mm", time)

/** One connection can carry one stream; refuse overlaps instead of letting both fail. */
private fun MainActivity.connectionFree(start: Long, end: Long): Boolean {
    val limit = app.catalog?.maxConnections ?: 0
    if (limit <= 0) return true
    val busy = app.jobs.all().count { j ->
        j.type == JobType.RECORDING && j.profile == app.profile?.id &&
            (j.state == JobState.RUNNING || j.state == JobState.SCHEDULED) &&
            (if (end > 0) end else Long.MAX_VALUE) > j.start && (j.end == 0L || j.end > start)
    }
    if (busy < limit) return true
    message("Your account allows $limit connection${if (limit > 1) "s" else ""}, already taken by another recording then.")
    return false
}

private fun MainActivity.begin(job: Job) {
    app.jobs.save(job)
    askToRunInBackground()
    RecordService.send(this, RecordService.ACTION_START, job.id)
}

fun MainActivity.recording(channel: Item): Job? = app.jobs.all().firstOrNull {
    it.itemId == channel.id && it.profile == app.profile?.id && it.type == JobType.RECORDING && it.state == JobState.RUNNING
}

fun MainActivity.stopRecording(job: Job) {
    RecordService.send(this, RecordService.ACTION_STOP, job.id)
    window.decorView.postDelayed({ render() }, 800)
}

fun MainActivity.recordNow(channel: Item) {
    val p = app.profile ?: return
    val s = app.source ?: return
    if (recording(channel) != null) return
    val now = System.currentTimeMillis()
    if (!connectionFree(now, 0)) return
    app.background({ s.resolve(channel) }) { r ->
        r.onSuccess { url ->
            val title = app.nowNext[channel.id]?.firstOrNull { it.start <= now && it.end > now }?.title ?: channel.name
            begin(Job(type = JobType.RECORDING, state = JobState.RUNNING, title = title, detail = channel.name, profile = p.id,
                itemId = channel.id, url = url, userAgent = channel.userAgent, referrer = channel.referrer, start = now))
            window.decorView.postDelayed({ render() }, 500)
        }.onFailure { message(it.message ?: "Couldn't start recording") }
    }
}

fun MainActivity.scheduleRecording(channel: Item, programme: Programme) {
    val p = app.profile ?: return
    if (!connectionFree(programme.start, programme.end)) return
    val now = System.currentTimeMillis()
    val job = Job(type = JobType.RECORDING, state = JobState.SCHEDULED, title = programme.title, detail = channel.name, profile = p.id,
        itemId = channel.id, userAgent = channel.userAgent, referrer = channel.referrer, start = programme.start, end = programme.end, link = channel.url)
    if (programme.start <= now) {
        job.state = JobState.RUNNING
        begin(job)
    } else {
        app.jobs.save(job)
        Scheduler.schedule(this, job)
        askToRunInBackground()
    }
    render()
}

fun MainActivity.cancelJob(job: Job) {
    Scheduler.cancel(this, job.id)
    app.jobs.delete(job.id)
    render()
}

fun MainActivity.startOver(channel: Item, programme: Programme) = playCatchup(channel, programme.start, programme.end)

fun MainActivity.playCatchup(channel: Item, start: Long, end: Long) {
    val s = app.source ?: return
    val p = app.profile ?: return
    app.background({ s.catchup(channel, start, end) ?: error("Catch-up isn't available for this channel") }) { r ->
        r.onSuccess { url ->
            openInPlayer(External.intent(url, channel.name, channel.userAgent, channel.referrer)) { app.store.recordWatched(p.id, Kind.LIVE, channel.id) }
        }.onFailure { message(it.message ?: "Couldn't open this") }
    }
}

fun MainActivity.downloadCatchup(channel: Item, programme: Programme) {
    val p = app.profile ?: return
    val s = app.source ?: return
    app.background({ s.catchup(channel, programme.start, programme.end) ?: error("Catch-up isn't available for this channel") }) { r ->
        r.onSuccess { url ->
            begin(Job(type = JobType.CATCHUP, state = JobState.RUNNING, title = programme.title, detail = channel.name, profile = p.id,
                itemId = channel.id, url = url, userAgent = channel.userAgent, referrer = channel.referrer))
            message("Downloading ${programme.title}")
        }.onFailure { message(it.message ?: "Couldn't download this") }
    }
}

fun MainActivity.download(item: Item, episode: Episode? = null) {
    val p = app.profile ?: return
    val s = app.source ?: return
    app.background({ if (episode != null) s.resolveEpisode(episode) else s.resolve(item) }) { r ->
        r.onSuccess { url ->
            val title = if (episode != null) "${item.name}: ${episode.title}" else item.name
            val detail = episode?.let { "S${it.season} E${it.number}" }.orEmpty()
            begin(Job(type = if (episode != null) JobType.EPISODE else JobType.MOVIE, state = JobState.RUNNING, title = title, detail = detail,
                profile = p.id, itemId = episode?.id ?: item.id, url = url, userAgent = item.userAgent, referrer = item.referrer))
            render()
        }.onFailure { message(it.message ?: "Couldn't download this") }
    }
}

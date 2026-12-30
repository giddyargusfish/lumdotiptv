package tv.lumdot.iptv.record

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import tv.lumdot.iptv.data.Kind
import java.io.File
import java.util.UUID

enum class JobType { RECORDING, CATCHUP, MOVIE, EPISODE }
enum class JobState { SCHEDULED, RUNNING, PAUSED, DONE }

/** One row in Downloads. */
data class Job(
    val id: String = UUID.randomUUID().toString().take(8),
    val type: JobType,
    var state: JobState,
    val title: String,
    /** Channel name, or episode tag. */
    val detail: String,
    val profile: String,
    /** Id of the channel, movie or series, used to fetch a fresh link when the job starts. */
    val itemId: String,
    var url: String = "",
    val userAgent: String = "",
    val referrer: String = "",
    val start: Long = 0,
    val end: Long = 0,
    val created: Long = System.currentTimeMillis(),
    var file: String = "",
    var bytes: Long = 0,
    var total: Long = -1,
    var error: String = "",
    /** The channel's link (or Stalker command) as booked, so a later start needs no catalog. */
    val link: String = "",
) {
    /** Which Downloads filter shows it. */
    val kind get() = when (type) { JobType.MOVIE -> Kind.MOVIE; JobType.EPISODE -> Kind.SERIES; else -> Kind.LIVE }
}

class Jobs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("jobs", Context.MODE_PRIVATE)

    fun all(): List<Job> = synchronized(LOCK) {
        val a = JSONArray(prefs.getString("jobs", "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            Job(o.getString("id"), JobType.valueOf(o.getString("type")), JobState.valueOf(o.getString("state")), o.getString("title"),
                o.optString("detail"), o.optString("profile"), o.optString("itemId"), o.optString("url"), o.optString("ua"), o.optString("ref"),
                o.optLong("start"), o.optLong("end"), o.optLong("created"), o.optString("file"), o.optLong("bytes"), o.optLong("total", -1), o.optString("error"), o.optString("link"))
        }
    }

    fun get(id: String) = all().firstOrNull { it.id == id }

    fun save(job: Job) = synchronized(LOCK) {
        val list = all().toMutableList()
        val i = list.indexOfFirst { it.id == job.id }
        if (i < 0) list.add(0, job) else list[i] = job
        write(list)
    }

    /** Update an existing row only. A worker must not recreate a deleted job. */
    fun update(job: Job): Boolean = synchronized(LOCK) {
        val list = all().toMutableList()
        val i = list.indexOfFirst { it.id == job.id }
        if (i < 0) return@synchronized false
        list[i] = job
        write(list)
        true
    }

    /** Removes the row and its file. */
    fun delete(id: String) = synchronized(LOCK) {
        val list = all()
        list.firstOrNull { it.id == id }?.file?.takeIf { it.isNotEmpty() }?.let { File(it).delete() }
        write(list.filter { it.id != id })
    }

    private fun write(list: List<Job>) {
        prefs.edit().putString("jobs", JSONArray(list.map { j ->
            JSONObject().put("id", j.id).put("type", j.type.name).put("state", j.state.name).put("title", j.title).put("detail", j.detail)
                .put("profile", j.profile).put("itemId", j.itemId).put("url", j.url).put("ua", j.userAgent).put("ref", j.referrer)
                .put("start", j.start).put("end", j.end).put("created", j.created).put("file", j.file).put("bytes", j.bytes)
                .put("total", j.total).put("error", j.error).put("link", j.link)
        }).toString()).commit()
    }

    companion object { private val LOCK = Any() }
}

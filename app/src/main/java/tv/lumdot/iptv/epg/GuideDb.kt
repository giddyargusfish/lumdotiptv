package tv.lumdot.iptv.epg

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import tv.lumdot.iptv.data.Programme

/** Guide listings per profile and channel. [rank] orders sources: provider first, built-in last. */
class GuideDb(context: Context, name: String? = "guide.db") : SQLiteOpenHelper(context, name, null, 2) {
    init { setWriteAheadLoggingEnabled(true) }

    fun hasData(profile: String) = readableDatabase.rawQuery("SELECT 1 FROM programme WHERE profile=? LIMIT 1", arrayOf(profile)).use { it.moveToFirst() }
    fun hasGuideChannels(profile: String) = readableDatabase.rawQuery("SELECT 1 FROM guidechannel WHERE profile=? LIMIT 1", arrayOf(profile)).use { it.moveToFirst() }

    fun addGuideChannel(profile: String, listing: String, name: String) {
        writableDatabase.execSQL("INSERT OR REPLACE INTO guidechannel VALUES(?,?,?)", arrayOf(profile, listing, name))
    }

    /** Every channel the downloaded guides describe: listing id to name. */
    fun guideChannels(profile: String): List<Pair<String, String>> = readableDatabase.rawQuery(
        "SELECT listing, name FROM guidechannel WHERE profile=? ORDER BY name", arrayOf(profile)
    ).use { c -> generateSequence { if (c.moveToNext()) c.getString(0) to c.getString(1) else null }.toList() }

    fun programme(profile: String, channel: String, listing: String, at: Long): Programme? = readableDatabase.rawQuery(
        "SELECT start, stop, title FROM programme WHERE profile=? AND channel=? AND listing=? AND start<=$at AND stop>$at LIMIT 1", arrayOf(profile, channel, listing)
    ).use { if (it.moveToFirst()) Programme(channel, it.getLong(0), it.getLong(1), it.getString(2)) else null }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE programme(profile TEXT, channel TEXT, rank INTEGER, listing TEXT, start INTEGER, stop INTEGER, title TEXT, info TEXT, archived INTEGER, category TEXT DEFAULT '', PRIMARY KEY(profile, channel, listing, start))")
        db.execSQL("CREATE TABLE guidechannel(profile TEXT, listing TEXT, name TEXT, PRIMARY KEY(profile, listing))")
        db.execSQL("CREATE INDEX programme_time ON programme(profile, start, stop)")
    }

    override fun onUpgrade(db: SQLiteDatabase, from: Int, to: Int) {
        // Listings already saved have no category tag until the next guide update.
        if (from < 2) db.execSQL("ALTER TABLE programme ADD COLUMN category TEXT DEFAULT ''")
    }

    fun add(profile: String, channel: String, rank: Int, listing: String, p: Programme) {
        writableDatabase.insertWithOnConflict("programme", null, ContentValues().apply {
            put("profile", profile); put("channel", channel); put("rank", rank); put("listing", listing)
            put("start", p.start); put("stop", p.end); put("title", p.title); put("info", p.description); put("archived", if (p.archived) 1 else 0); put("category", p.category)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Drops every profile's listings that came from the imported file. */
    fun removeImported() = batch {
        val like = "1|${GuideImport.LABEL}|%"
        writableDatabase.delete("programme", "listing LIKE ?", arrayOf(like))
        writableDatabase.delete("guidechannel", "listing LIKE ?", arrayOf(like))
    }

    fun batch(block: () -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try { block(); db.setTransactionSuccessful() } finally { db.endTransaction() }
    }

    fun clear(profile: String) {
        writableDatabase.delete("programme", "profile=?", arrayOf(profile))
        writableDatabase.delete("guidechannel", "profile=?", arrayOf(profile))
    }

    /** Publish a complete staging profile atomically; readers keep the old guide until commit. */
    fun publish(staging: String, profile: String) = batch {
        clear(profile)
        writableDatabase.execSQL("INSERT INTO programme SELECT ?, channel, rank, listing, start, stop, title, info, archived, category FROM programme WHERE profile=?", arrayOf(profile, staging))
        writableDatabase.execSQL("INSERT INTO guidechannel SELECT ?, listing, name FROM guidechannel WHERE profile=?", arrayOf(profile, staging))
        clear(staging)
    }

    /**
     * One listing per channel: the user's chosen one (see [overrides]), else the best ranked.
     * An override of "" means no guide.
     */
    fun between(profile: String, channels: Collection<String>, from: Long, to: Long, overrides: Map<String, String> = emptyMap()): Map<String, List<Programme>> {
        val out = HashMap<String, List<Programme>>()
        if (channels.size > 60) {
            // One pass over the window is far cheaper than two queries per channel.
            val wanted = channels.toHashSet()
            val chosen = HashMap<String, String>()
            val lists = HashMap<String, ArrayList<Programme>>()
            readableDatabase.rawQuery(
                "SELECT channel, listing, start, stop, title, info, archived FROM programme WHERE profile=? AND stop>$from AND start<$to ORDER BY channel, rank, listing, start",
                arrayOf(profile)
            ).use { c ->
                while (c.moveToNext()) {
                    val channel = c.getString(0)
                    val listing = c.getString(1)
                    if (channel !in wanted) continue
                    val pick = overrides[channel] ?: chosen.getOrPut(channel) { listing }
                    if (pick == listing) lists.getOrPut(channel) { ArrayList() }
                        .add(Programme(channel, c.getLong(2), c.getLong(3), c.getString(4), c.getString(5), c.getInt(6) == 1))
                }
            }
            return lists
        }
        for (channel in channels) {
            val chosen = overrides[channel]
            if (chosen == "") continue
            val listing = chosen ?: readableDatabase.rawQuery(
                "SELECT listing FROM programme WHERE profile=? AND channel=? AND stop>$from AND start<$to ORDER BY rank, listing LIMIT 1", arrayOf(profile, channel)
            ).use { if (it.moveToFirst()) it.getString(0) else null } ?: continue
            readableDatabase.rawQuery(
                "SELECT start, stop, title, info, archived FROM programme WHERE profile=? AND channel=? AND listing=? AND stop>$from AND start<$to ORDER BY start",
                arrayOf(profile, channel, listing)
            ).use { c ->
                val list = ArrayList<Programme>()
                while (c.moveToNext()) list.add(Programme(channel, c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getInt(4) == 1))
                if (list.isNotEmpty()) out[channel] = list
            }
        }
        return out
    }

    /** Finds the first channel with a selectable listing, in the caller's display order. */
    fun firstAvailable(profile: String, channels: List<String>, from: Long, to: Long, overrides: Map<String, String>): String? {
        for (ids in channels.chunked(200)) {
            val bound = ids.joinToString(",") { "?" }
            val available = HashSet<String>()
            readableDatabase.rawQuery(
                "SELECT DISTINCT channel, listing FROM programme WHERE profile=? AND channel IN ($bound) AND stop>? AND start<?",
                (listOf(profile) + ids + listOf(from.toString(), to.toString())).toTypedArray()
            ).use { c ->
                while (c.moveToNext()) {
                    val channel = c.getString(0)
                    val pick = overrides[channel]
                    if (pick == null || pick.isNotEmpty() && pick == c.getString(1)) available.add(channel)
                }
            }
            ids.firstOrNull { it in available }?.let { return it }
        }
        return null
    }

    fun listings(profile: String, channel: String): List<String> = readableDatabase.rawQuery(
        "SELECT DISTINCT listing FROM programme WHERE profile=? AND channel=? ORDER BY rank", arrayOf(profile, channel)
    ).use { c -> generateSequence { if (c.moveToNext()) c.getString(0) else null }.toList() }

    /** Every programme that is on between [from] and [to], for matching against a match list. */
    fun titles(profile: String, from: Long, to: Long, each: (channel: String, start: Long, stop: Long, title: String) -> Unit) {
        readableDatabase.rawQuery("SELECT channel, start, stop, title FROM programme WHERE profile=? AND stop>$from AND start<$to", arrayOf(profile)).use { c ->
            while (c.moveToNext()) each(c.getString(0), c.getLong(1), c.getLong(2), c.getString(3))
        }
    }

    /** Current and coming programmes that [accept] takes, soonest first. */
    fun upcoming(profile: String, from: Long, limit: Int, accept: (channel: String, title: String, minutes: Long, category: String) -> Boolean): List<Programme> {
        val out = ArrayList<Programme>()
        val seen = HashSet<String>()
        readableDatabase.rawQuery(
            "SELECT channel, start, stop, title, category FROM programme WHERE profile=? AND stop>$from ORDER BY start", arrayOf(profile)
        ).use { c ->
            while (out.size < limit && c.moveToNext()) {
                val channel = c.getString(0)
                val title = c.getString(3)
                val category = c.getString(4).orEmpty()
                if (accept(channel, title, (c.getLong(2) - c.getLong(1)) / 60_000, category) && seen.add("$channel ${c.getLong(1)}")) out.add(Programme(channel, c.getLong(1), c.getLong(2), title, category = category))
            }
        }
        return out
    }

    /** Programmes that name the query, soonest first. Only what the guide data says. */
    fun search(profile: String, query: String, from: Long, limit: Int = 200): List<Programme> {
        val like = "%" + query.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        return readableDatabase.rawQuery(
            "SELECT channel, start, stop, title, info, category FROM programme WHERE profile=? AND stop>$from AND (title LIKE ? ESCAPE '\\' OR info LIKE ? ESCAPE '\\') GROUP BY channel, start ORDER BY start LIMIT $limit",
            arrayOf(profile, like, like)
        ).use { c -> generateSequence { if (c.moveToNext()) Programme(c.getString(0), c.getLong(1), c.getLong(2), c.getString(3), c.getString(4), category = c.getString(5).orEmpty()) else null }.toList() }
    }
}

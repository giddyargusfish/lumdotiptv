package tv.lumdot.iptv.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

/** Everything the user owns: profiles, favorites, history, marks and settings. Small enough for preferences. */
class Store(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("lumdot", Context.MODE_PRIVATE)

    // Profiles
    fun profiles(): List<Profile> = array("profiles").objects().map {
        Profile(it.getString("id"), SourceType.valueOf(it.getString("type")), it.getString("name"), it.getString("url"),
            it.optString("username"), it.optString("password"), it.optString("mac"), it.optString("epgUrl"))
    }

    fun saveProfile(p: Profile) {
        val list = profiles().toMutableList()
        val i = list.indexOfFirst { it.id == p.id }
        if (i < 0) list.add(p) else list[i] = p
        setGuideSynced(p.id, 0)
        writeProfiles(list)
        if (activeId == null) activeId = p.id
    }

    fun removeProfile(id: String) {
        writeProfiles(profiles().filter { it.id != id })
        val edit = prefs.edit()
        prefs.all.keys.filter { it.endsWith(":$id") }.forEach { edit.remove(it) }
        edit.apply()
        if (activeId == id) activeId = profiles().firstOrNull()?.id
    }

    private fun writeProfiles(list: List<Profile>) = put("profiles", JSONArray(list.map {
        JSONObject().put("id", it.id).put("type", it.type.name).put("name", it.name).put("url", it.url)
            .put("username", it.username).put("password", it.password).put("mac", it.mac).put("epgUrl", it.epgUrl)
    }))

    fun newId(): String = UUID.randomUUID().toString().take(8)

    var activeId: String?
        get() = prefs.getString("active", null)
        set(v) = prefs.edit().putString("active", v).apply()

    fun active(): Profile? = profiles().let { all -> all.firstOrNull { it.id == activeId } ?: all.firstOrNull() }

    // Per-profile marks. Keys look like "favorite:LIVE:<profile>".
    private fun set(key: String): Set<String> = prefs.getStringSet(key, emptySet())!!
    private fun toggle(key: String, value: String): Boolean {
        val next = set(key).toMutableSet()
        val added = next.add(value)
        if (!added) next.remove(value)
        prefs.edit().putStringSet(key, next).apply()
        return added
    }

    fun favorites(profile: String, kind: Kind) = set("favorite:$kind:$profile")
    fun toggleFavorite(profile: String, kind: Kind, id: String) = toggle("favorite:$kind:$profile", id)
    fun locked(profile: String, kind: Kind) = set("lock:$kind:$profile")
    fun toggleLock(profile: String, kind: Kind, id: String) = toggle("lock:$kind:$profile", id)
    fun lockedCategories(profile: String, kind: Kind) = set("lockcat:$kind:$profile")
    fun toggleCategoryLock(profile: String, kind: Kind, name: String) = toggle("lockcat:$kind:$profile", name)
    fun hiddenCategories(profile: String, kind: Kind) = set("hidden:$kind:$profile")
    fun toggleHidden(profile: String, kind: Kind, name: String) = toggle("hidden:$kind:$profile", name)

    /** Manual watched marks for movies and episodes. */
    fun follows(profile: String) = set("follow:$profile")
    fun toggleFollow(profile: String, saved: String) = toggle("follow:$profile", saved)
    /** Which of the Events page's switches are off: "sports", "special", "movies". */
    fun eventsOff() = set("events-off")
    fun toggleEvents(group: String) = toggle("events-off", group)
    var updateChannel: UpdateChannel
        get() = UpdateChannel.entries.firstOrNull { it.name == prefs.getString("update-channel", null) } ?: UpdateChannel.STABLE
        set(value) = prefs.edit().putString("update-channel", value.name).apply()
    var footballKey: String
        get() = prefs.getString("football-key", "")!!
        set(value) = prefs.edit().putString("football-key", value).apply()
    var formula1: Boolean
        get() = prefs.getBoolean("formula1", false)
        set(value) = prefs.edit().putBoolean("formula1", value).apply()
    fun watched(profile: String) = set("watched:$profile")
    fun toggleWatched(profile: String, id: String) = toggle("watched:$profile", id)
    fun setWatched(profile: String, ids: Collection<String>, seen: Boolean) {
        val key = "watched:$profile"
        val next = HashSet(set(key))
        if (if (seen) next.addAll(ids) else next.removeAll(ids.toSet())) prefs.edit().putStringSet(key, next).apply()
    }

    // Recently Watched: newest first, capped, expiring.
    var retentionDays: Int
        get() = prefs.getInt("retentionDays", 90)
        set(v) = prefs.edit().putInt("retentionDays", v).apply()

    fun recordWatched(profile: String, kind: Kind, id: String, now: Long = System.currentTimeMillis()) {
        val rest = recents(profile, kind, now).filter { it.first != id }
        val all = (listOf(id to now) + rest).take(RECENT_CAP)
        put("recent:$kind:$profile", JSONArray(all.map { JSONObject().put("id", it.first).put("at", it.second) }))
    }

    fun recents(profile: String, kind: Kind, now: Long = System.currentTimeMillis()): List<Pair<String, Long>> {
        val days = retentionDays
        return array("recent:$kind:$profile").objects()
            .map { it.getString("id") to it.getLong("at") }
            .filter { days <= 0 || now - it.second <= days * DAY_MS }
    }

    fun clearRecents() {
        val edit = prefs.edit()
        prefs.all.keys.filter { it.startsWith("recent:") }.forEach { edit.remove(it) }
        edit.apply()
    }

    fun guideSynced(profile: String) = prefs.getLong("synced:$profile", 0)
    fun setGuideSynced(profile: String, at: Long) = prefs.edit().putLong("synced:$profile", at).apply()

    // Guide overrides ("Change guide")
    fun guideOverride(profile: String, channel: String): String? = prefs.getString("guide/$channel:$profile", null)
    fun setGuideOverride(profile: String, channel: String, guideId: String?) =
        prefs.edit().apply { if (guideId == null) remove("guide/$channel:$profile") else putString("guide/$channel:$profile", guideId) }.apply()

    // Settings
    var timezone: String? // null means automatic
        get() = prefs.getString("timezone", null)
        set(v) = prefs.edit().putString("timezone", v).apply()
    var tmdbKey: String
        get() = prefs.getString("tmdbKey", "")!!
        set(v) = prefs.edit().putString("tmdbKey", v.trim()).apply()
    var guideUrls: List<String>
        get() = array("guideUrls").let { a -> (0 until a.length()).map { a.getString(it) } }
        set(v) = put("guideUrls", JSONArray(v))
    var importedGuideName: String? // display name of the imported XMLTV file
        get() = prefs.getString("importedGuide", null)
        set(v) = prefs.edit().putString("importedGuide", v).apply()
    var lockIdleMinutes: Int // 0 means only on restart
        get() = prefs.getInt("lockIdle", 15)
        set(v) = prefs.edit().putInt("lockIdle", v).apply()
    val hasPin get() = prefs.contains("pin")
    fun setPin(pin: String?) = prefs.edit().apply { if (pin == null) remove("pin") else putString("pin", hash(pin)) }.apply()
    fun checkPin(pin: String) = prefs.getString("pin", null) == hash(pin)
    private fun hash(pin: String) = MessageDigest.getInstance("SHA-256").digest("lumdot:$pin".toByteArray()).joinToString("") { "%02x".format(it) }

    // Backup: the app's own format, a JSON object with every stored value and its type.
    fun export(): String {
        val values = JSONObject()
        for ((key, value) in prefs.all) {
            // Backups get passed around; the user's own match-list key stays on this device.
            if (key == "football-key") continue
            val type = when (value) { is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is String -> "s"; is Set<*> -> "set"; else -> continue }
            values.put(key, JSONObject().put("t", type).put("v", if (value is Set<*>) JSONArray(value.toList()) else value))
        }
        return JSONObject().put("app", "LumdotIPTV").put("format", 1).put("values", values).toString(2)
    }

    /** Replaces all stored data. Throws without changing anything if the text is not a backup. */
    fun restore(text: String) {
        val root = JSONObject(text)
        require(root.optString("app") == "LumdotIPTV" && root.optInt("format") == 1) { "This file is not a LumdotIPTV backup" }
        val values = root.getJSONObject("values")
        val key0 = footballKey
        val edit = prefs.edit().clear()
        // Backups carry no match-list key, so the one on this device stays.
        if (key0.isNotEmpty()) edit.putString("football-key", key0)
        for (key in values.keys()) {
            if (key == "football-key") continue
            val v = values.getJSONObject(key)
            when (v.getString("t")) {
                "b" -> edit.putBoolean(key, v.getBoolean("v"))
                "i" -> edit.putInt(key, v.getInt("v"))
                "l" -> edit.putLong(key, v.getLong("v"))
                "s" -> edit.putString(key, v.getString("v"))
                "set" -> v.getJSONArray("v").let { a -> edit.putStringSet(key, (0 until a.length()).map { a.getString(it) }.toSet()) }
            }
        }
        edit.apply()
    }

    private fun array(key: String) = prefs.getString(key, null)?.let { JSONArray(it) } ?: JSONArray()
    private fun put(key: String, value: JSONArray) = prefs.edit().putString(key, value.toString()).apply()
    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

    companion object {
        const val RECENT_CAP = 200
        const val DAY_MS = 86_400_000L
    }
}

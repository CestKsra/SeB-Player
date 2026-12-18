package com.ksra.sebplayer

import android.content.Context
import org.json.JSONObject

/**
 * Local-only persistence: resume positions + watched flags. No network, no
 * account. Values are encrypted at rest (see SecureStore); legacy plaintext
 * is migrated on read, and any encryption failure falls back to plaintext
 * so data is never lost.
 */
object Store {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("sebplayer", Context.MODE_PRIVATE)

    private fun getStr(ctx: Context, key: String, default: String): String =
        SecureStore.getString(prefs(ctx), key, default) ?: default

    // Parsed in-memory caches (invalidated on write). Cards call these
    // during composition/scroll, so they must never hit disk/crypto/JSON.
    @Volatile private var progressCache: Map<String, Progress>? = null
    @Volatile private var progressCacheProfile: String = ""

    /** Per-profile data key (v2.6.7 Netflix-style profiles): the
     *  first/admin profile keeps the legacy keys so existing data
     *  stays put; other profiles get their own favorites/history/
     *  lists/continue/watched. kindOverrides stay global (file facts). */
    fun pk(key: String): String {
        val id = Profile.activeId
        val first = Profile.profiles.firstOrNull()?.id
        return if (id == first) key else key + "@" + id
    }
    fun onProfileChanged() { progressCache = null; progressCacheProfile = "" }
    private val setCache = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()
    private fun cachedSet(ctx: Context, key: String): Set<String> =
        setCache.getOrPut(key) { SecureStore.getStringSet(prefs(ctx), key) }
    private fun putSet(ctx: Context, key: String, values: Set<String>) {
        setCache[key] = values.toSet()
        SecureStore.putStringSet(prefs(ctx), key, values)
    }

    private fun putStr(ctx: Context, key: String, plain: String) {
        if (key.startsWith("progress")) progressCache = null
        val e = prefs(ctx).edit(); SecureStore.putString(e, key, plain); e.apply()
    }

    data class Progress(val posMs: Long, val durMs: Long, val title: String, val updatedAt: Long)

    private fun progressJson(ctx: Context): JSONObject =
        runCatching { JSONObject(getStr(ctx, pk("progress"), "{}")) }
            .getOrElse { JSONObject() }

    fun saveProgress(ctx: Context, uri: String, posMs: Long, durMs: Long, title: String) {
        if (durMs <= 0) return
        val all = progressJson(ctx)
        if (posMs > durMs * 0.95) {
            all.remove(uri)
            setWatched(ctx, uri, true)
            // Achievements: finished item counts once (unique by uri).
            // The auto-advance caller passes a fake huge duration; that
            // path records the exact kind from the player instead.
            if (durMs <= 12 * 3_600_000L)
                Achievements.recordWatchedGuess(ctx, uri, title, durMs)
        } else if (posMs > 5_000) {
            all.put(uri, JSONObject().apply {
                put("pos", posMs); put("dur", durMs); put("title", title)
                put("at", System.currentTimeMillis())
            })
        } else {
            all.remove(uri)
        }
        putStr(ctx, pk("progress"), all.toString())
    }

    fun progress(ctx: Context, uri: String): Progress? = allProgress(ctx)[uri]

    fun allProgress(ctx: Context): Map<String, Progress> {
        if (progressCacheProfile == Profile.activeId)
            progressCache?.let { return it }
        val all = progressJson(ctx)
        val out = mutableMapOf<String, Progress>()
        all.keys().forEach { k ->
            val o = all.optJSONObject(k)
            if (o != null) out[k] = Progress(o.optLong("pos"), o.optLong("dur"), o.optString("title"), o.optLong("at"))
        }
        progressCache = out; progressCacheProfile = Profile.activeId
        return out
    }

    fun isWatched(ctx: Context, uri: String): Boolean =
        cachedSet(ctx, pk("watched")).contains(uri)

    fun setWatched(ctx: Context, uri: String, watched: Boolean) {
        val set = HashSet(cachedSet(ctx, pk("watched")))
        if (watched) set.add(uri) else set.remove(uri)
        putSet(ctx, pk("watched"), set)
    }

    fun watchlist(ctx: Context): Set<String> = cachedSet(ctx, pk("watchlist"))

    fun toggleWatchlist(ctx: Context, uri: String): Boolean {
        val set = HashSet(watchlist(ctx))
        val now = if (set.contains(uri)) { set.remove(uri); false } else { set.add(uri); true }
        putSet(ctx, pk("watchlist"), set)
        return now
    }

    // Favorites, custom lists, history — all on-device.
    fun favorites(ctx: Context): Set<String> = cachedSet(ctx, pk("favorites"))

    fun toggleFavorite(ctx: Context, uri: String): Boolean {
        val set = HashSet(favorites(ctx))
        val now = if (set.contains(uri)) { set.remove(uri); false } else { set.add(uri); true }
        putSet(ctx, pk("favorites"), set)
        return now
    }

    fun lists(ctx: Context): Map<String, List<String>> {
        val o = runCatching { JSONObject(getStr(ctx, pk("lists"), "{}")) }
            .getOrElse { JSONObject() }
        val out = mutableMapOf<String, List<String>>()
        o.keys().forEach { k ->
            val arr = o.optJSONArray(k)
            if (arr != null) out[k] = (0 until arr.length()).map { arr.optString(it) }
        }
        return out
    }

    fun saveLists(ctx: Context, lists: Map<String, List<String>>) {
        val o = JSONObject()
        lists.forEach { (k, v) -> o.put(k, org.json.JSONArray(v)) }
        putStr(ctx, pk("lists"), o.toString())
    }

    data class HistoryEntry(val uri: String, val title: String, val at: Long)

    fun recordHistory(ctx: Context, uri: String, title: String) {
        val arr = runCatching { org.json.JSONArray(getStr(ctx, pk("history"), "[]")) }
            .getOrElse { org.json.JSONArray() }
        val out = org.json.JSONArray()
        out.put(JSONObject().apply { put("uri", uri); put("title", title); put("at", System.currentTimeMillis()) })
        for (i in 0 until arr.length()) {
            if (out.length() >= 100) break
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("uri") != uri) out.put(o)
        }
        putStr(ctx, pk("history"), out.toString())
    }

    fun history(ctx: Context): List<HistoryEntry> {
        val arr = runCatching { org.json.JSONArray(getStr(ctx, pk("history"), "[]")) }
            .getOrElse { org.json.JSONArray() }
        return (0 until arr.length()).mapNotNull {
            val o = arr.optJSONObject(it) ?: return@mapNotNull null
            HistoryEntry(o.optString("uri"), o.optString("title"), o.optLong("at"))
        }
    }

    /** Manual Library/Videos override per file uri: "library" or "videos". */
    fun kindOverrides(ctx: Context): Map<String, String> {
        val o = runCatching { JSONObject(getStr(ctx, "kindOverrides", "{}")) }
            .getOrElse { JSONObject() }
        val out = mutableMapOf<String, String>()
        o.keys().forEach { k -> out[k] = o.optString(k) }
        return out
    }

    fun setKindOverride(ctx: Context, uri: String, value: String?) {
        val o = runCatching { JSONObject(getStr(ctx, "kindOverrides", "{}")) }
            .getOrElse { JSONObject() }
        if (value == null) o.remove(uri) else o.put(uri, value)
        putStr(ctx, "kindOverrides", o.toString())
    }

    fun watchedSet(ctx: Context): Set<String> = cachedSet(ctx, pk("watched"))

    fun exportJson(ctx: Context): String = JSONObject().apply {
        put("app", "SeB Player"); put("version", 1)
        put("settings", Settings.toJson())
        put("profile", Profile.toJson())
        put("favorites", org.json.JSONArray(favorites(ctx).toList()))
        put("watched", org.json.JSONArray(watchedSet(ctx).toList()))
            put("watchlist", org.json.JSONArray(watchlist(ctx).toList()))
        put("progress", progressJson(ctx))
        put("kindOverrides", runCatching { JSONObject(getStr(ctx, "kindOverrides", "{}")) }.getOrElse { JSONObject() })
        put("lists", runCatching { JSONObject(getStr(ctx, pk("lists"), "{}")) }.getOrElse { JSONObject() })
        put("history", runCatching { org.json.JSONArray(getStr(ctx, pk("history"), "[]")) }.getOrElse { org.json.JSONArray() })
        put("achievements", Achievements.exportJson(ctx))
    }.toString(2)

    /**
     * Encrypted backup text ("enc1:..."), or null if encryption failed.
     * Device-bound by design: only this phone can import it. The plain
     * [exportJson] remains the way to move to another phone.
     */
    fun exportEncrypted(ctx: Context): String? = SecureStore.encrypt(exportJson(ctx))

    /**
     * Import a backup. Accepts the plain JSON export and the encrypted
     * export ("enc1:..." — only readable on the phone that made it, since
     * the key lives in that phone's Keystore).
     */
    fun importJson(ctx: Context, text: String): Boolean {
        return try {
            val plain = if (SecureStore.isEncrypted(text.trim()))
                SecureStore.decrypt(text.trim()) ?: return false
            else text
            val o = JSONObject(plain)
            if (o.optString("app") != "SeB Player") return false
            o.optJSONObject("settings")?.let { Settings.fromJson(it) }
            o.optJSONObject("profile")?.let { Profile.fromJson(it) }
            fun strSet(key: String): Set<String> {
                val arr = o.optJSONArray(key) ?: return emptySet()
                return (0 until arr.length()).map { arr.optString(it) }.toSet()
            }
            val e = prefs(ctx).edit()
            // v2.7.1 (audit): import through the same per-profile
            // keys export used — bare keys overwrote the first
            // profile's data when importing under another profile.
            if (o.has("favorites")) SecureStore.putStringSet(e, pk("favorites"), strSet("favorites"))
            if (o.has("watched")) SecureStore.putStringSet(e, pk("watched"), strSet("watched"))
            if (o.has("watchlist")) SecureStore.putStringSet(e, pk("watchlist"), strSet("watchlist"))
            o.optJSONObject("progress")?.let { SecureStore.putString(e, pk("progress"), it.toString()) }
            o.optJSONObject("kindOverrides")?.let { SecureStore.putString(e, "kindOverrides", it.toString()) }
            o.optJSONObject("lists")?.let { SecureStore.putString(e, pk("lists"), it.toString()) }
            o.optJSONArray("history")?.let { SecureStore.putString(e, pk("history"), it.toString()) }
            o.optJSONObject("achievements")?.let { Achievements.importJson(ctx, it) }
            e.apply()
            progressCache = null; setCache.clear()
            true
        } catch (e: Exception) { false }
    }
}

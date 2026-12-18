package com.ksra.sebplayer

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Cinemeta, one owner.
 *
 * What this file is: identity, metadata, episode list and trailers for
 * anything the library holds, plus the id map that lets a title survive
 * a library rescan.
 *
 * What it is NOT: a second poster cache. Poster.kt already owns poster
 * and backdrop bitmaps keyed by title, with its own LRU + disk + miss
 * cache, and it keeps working exactly as it does today. This file asks
 * the catalogue by IMDb id (a different endpoint and a different
 * payload: videos[], trailers[], runtime, cast, director), so the two
 * caches hold different things and never fight over a key.
 *
 * Verified live against v3-cinemeta.strem.io (manifest 3.0.14):
 *   meta      GET /meta/{movie|series}/{ttId}.json
 *   search    GET /catalog/{movie|series}/top/search={title}.json
 *   catalog   GET /catalog/{type}/{top|year|imdbRating}.json  (?skip=)
 * Catalog URLs answer 307 to cinemeta-catalogs.strem.io; HttpURLConnection
 * follows that itself, so no extra code and no hardcoded mirror.
 *
 * Measured response shape (not guessed):
 *   meta: name, year, runtime "173 min", imdbRating "8.4", genres[],
 *         description, cast[], director[], poster, background, released,
 *         trailers[{source: "<youtube id>", type: "Trailer"}],
 *         trailerStreams[{ytId}], videos[] for series:
 *         {season, episode, number, name, overview, released, firstAired,
 *          rating, thumbnail, id: "tt…:S:E"}
 *   Episodes carry NO runtime. An episode's duration can only come from
 *   the local file, never from Cinemeta.
 *
 * Offline: every answer is written to filesDir/sebmeta and served from
 * there for [META_TTL_MS]; when the network fails, a stale copy is
 * served instead of nothing (up to [STALE_MAX_MS]), and only then does
 * the caller get null. A null means "not known", never "no rating".
 *
 * Blocking: [meta], [searchId], [resolve] and [episodes] do disk and
 * network IO. Call them from Dispatchers.IO, never from composition.
 */
object SebCinemeta {

    const val MOVIE = "movie"
    const val SERIES = "series"

    private const val BASE = "https://v3-cinemeta.strem.io"
    private const val UA = "SeB Player (Android)"

    /** Fresh for a month, per the batch-one brief. */
    const val META_TTL_MS = 30L * 24 * 3600 * 1000
    /** Offline: a stale answer beats no answer, for half a year. */
    const val STALE_MAX_MS = 180L * 24 * 3600 * 1000

    // ---------------------------------------------------------------
    // Models
    // ---------------------------------------------------------------

    data class Trailer(val ytId: String, val name: String)

    data class Video(
        val season: Int,
        val episode: Int,
        val name: String,
        val overview: String?,
        val released: String?,
        val rating: String?,
        val thumbnail: String?,
    ) {
        /** "S1E3" — the only episode label the file list needs. */
        val code: String get() = "S${season}E$episode"
    }

    data class Meta(
        val type: String,
        val imdbId: String,
        val title: String,
        val year: String?,
        val runtimeMin: Int?,
        val rating: String?,
        val genres: List<String>,
        val description: String?,
        val cast: List<String>,
        val director: List<String>,
        val poster: String?,
        val background: String?,
        val released: String?,
        val videos: List<Video>,
        val trailers: List<Trailer>,
        val fetchedAt: Long,
    ) {
        val hasRating: Boolean get() = !rating.isNullOrBlank()
        /** The one trailer, or null when the service carries none. */
        val trailer: Trailer? get() = trailers.firstOrNull()
    }

    /** What a library item resolves to. [imdbId] null = not known yet. */
    data class Identity(
        val type: String,
        val title: String,
        val year: Int?,
        val imdbId: String?,
    )

    // ---------------------------------------------------------------
    // Storage
    // ---------------------------------------------------------------

    private fun dir(ctx: Context): File =
        File(ctx.filesDir, "sebmeta").apply { mkdirs() }

    private fun metaFile(ctx: Context, type: String, id: String): File =
        File(dir(ctx), "${type}_$id.json")

    private fun idsFile(ctx: Context): File = File(dir(ctx), "ids.json")

    // Striped locks: one in-flight request per key, no unbounded map.
    private val locks = Array(32) { Any() }
    private fun lockFor(key: String): Any =
        locks[(key.hashCode() and Int.MAX_VALUE) % locks.size]

    private val memMeta = ConcurrentHashMap<String, Meta>()

    /** uri -> imdb id ("" = looked, nothing found). Never disk on read. */
    @Volatile private var idMap: Map<String, String>? = null
    private val idLock = Any()

    fun clearMemory() { memMeta.clear(); idMap = null }

    // ---------------------------------------------------------------
    // HTTP + cache
    // ---------------------------------------------------------------

    private fun get(url: String): String? = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 10000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", UA)
        c.requestMethod = "GET"
        try {
            if (c.responseCode !in 200..299) return null
            c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }.getOrNull()

    private fun writeAtomically(dest: File, text: String) {
        runCatching {
            val tmp = File(dest.absolutePath + ".tmp")
            tmp.writeText(text)
            if (dest.exists()) dest.delete()
            tmp.renameTo(dest)
        }
    }

    /** Cache first (fresh), then network, then stale cache, then null. */
    fun meta(ctx: Context, type: String, imdbId: String): Meta? {
        if (!imdbId.startsWith("tt")) return null
        val key = "$type|$imdbId"
        val f = metaFile(ctx, type, imdbId)
        val now = System.currentTimeMillis()
        readCache(f)?.let { cached ->
            if (now - cached.fetchedAt < META_TTL_MS) {
                memMeta[key] = cached
                return cached
            }
        }
        return synchronized(lockFor(key)) {
            readCache(f)?.let { if (now - it.fetchedAt < META_TTL_MS) return@synchronized it }
            val body = get("$BASE/meta/$type/$imdbId.json")
            if (body == null) {
                // Offline / flaky: a stale copy is still the truth.
                readCache(f)?.let { stale ->
                    if (now - stale.fetchedAt < STALE_MAX_MS) {
                        memMeta[key] = stale
                        return@synchronized stale
                    }
                }
                return@synchronized null
            }
            val parsed = parseMeta(body, type, imdbId, now) ?: return@synchronized null
            writeAtomically(f, toJson(parsed).toString())
            memMeta[key] = parsed
            parsed
        }
    }

    /** Disk/memory only. Safe to call while composing a page. */
    fun cachedMeta(ctx: Context, type: String, imdbId: String?): Meta? {
        if (imdbId == null || !imdbId.startsWith("tt")) return null
        memMeta["$type|$imdbId"]?.let { return it }
        val m = readCache(metaFile(ctx, type, imdbId)) ?: return null
        memMeta["$type|$imdbId"] = m
        return m
    }

    private fun readCache(f: File): Meta? {
        if (!f.exists() || f.length() == 0L) return null
        return runCatching {
            val o = JSONObject(f.readText())
            fromJson(o)
        }.getOrNull()
    }

    // ---------------------------------------------------------------
    // JSON
    // ---------------------------------------------------------------

    private fun parseMeta(body: String, type: String, imdbId: String, now: Long): Meta? =
        runCatching {
            val meta = JSONObject(body).optJSONObject("meta") ?: return null
            val videos = meta.optJSONArray("videos")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    val v = arr.optJSONObject(i) ?: return@mapNotNull null
                    val season = v.optInt("season", 0)
                    val episode = v.optInt("episode", v.optInt("number", 0))
                    if (season <= 0 || episode <= 0) return@mapNotNull null
                    Video(
                        season = season,
                        episode = episode,
                        name = v.optString("name").ifBlank { "Episode $episode" },
                        overview = v.optString("overview").takeIf { it.isNotBlank() },
                        released = v.optString("released").takeIf { it.isNotBlank() },
                        rating = v.optString("rating").takeIf { it.isNotBlank() },
                        thumbnail = v.optString("thumbnail").takeIf { it.isNotBlank() },
                    )
                }.sortedWith(compareBy({ it.season }, { it.episode }))
            } ?: emptyList()
            val trailers = buildList {
                meta.optJSONArray("trailerStreams")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val t = arr.optJSONObject(i) ?: continue
                        val id = t.optString("ytId")
                        if (id.isNotBlank()) add(Trailer(id, t.optString("title").ifBlank { "Trailer" }))
                    }
                }
                if (isEmpty()) meta.optJSONArray("trailers")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val t = arr.optJSONObject(i) ?: continue
                        val id = t.optString("source")
                        if (id.isNotBlank()) add(Trailer(id, t.optString("type").ifBlank { "Trailer" }))
                    }
                }
            }
            Meta(
                type = type,
                imdbId = imdbId,
                title = meta.optString("name").ifBlank { "Unknown" },
                year = meta.optString("year").takeIf { it.isNotBlank() },
                runtimeMin = parseMinutes(meta.optString("runtime")),
                rating = meta.optString("imdbRating").takeIf { it.isNotBlank() },
                genres = meta.optJSONArray("genres")?.toStringList()
                    ?: meta.optJSONArray("genre")?.toStringList() ?: emptyList(),
                description = meta.optString("description").takeIf { it.isNotBlank() },
                cast = meta.optJSONArray("cast")?.toStringList() ?: emptyList(),
                director = meta.optJSONArray("director")?.toStringList() ?: emptyList(),
                poster = meta.optString("poster").takeIf { it.isNotBlank() },
                background = meta.optString("background").takeIf { it.isNotBlank() },
                released = meta.optString("released").takeIf { it.isNotBlank() },
                videos = videos,
                trailers = trailers,
                fetchedAt = now,
            )
        }.getOrNull()

    private fun JSONArray.toStringList(): List<String> =
        (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotBlank() } }

    private fun toJson(m: Meta): JSONObject = JSONObject().apply {
        put("type", m.type); put("imdbId", m.imdbId); put("title", m.title)
        put("year", m.year ?: ""); put("runtimeMin", m.runtimeMin ?: -1)
        put("rating", m.rating ?: ""); put("genres", JSONArray(m.genres))
        put("description", m.description ?: ""); put("cast", JSONArray(m.cast))
        put("director", JSONArray(m.director)); put("poster", m.poster ?: "")
        put("background", m.background ?: ""); put("released", m.released ?: "")
        put("fetchedAt", m.fetchedAt)
        put("videos", JSONArray().apply {
            m.videos.forEach { v ->
                put(JSONObject().apply {
                    put("season", v.season); put("episode", v.episode)
                    put("name", v.name); put("overview", v.overview ?: "")
                    put("released", v.released ?: ""); put("rating", v.rating ?: "")
                    put("thumbnail", v.thumbnail ?: "")
                })
            }
        })
        put("trailers", JSONArray().apply {
            m.trailers.forEach { t ->
                put(JSONObject().apply { put("ytId", t.ytId); put("name", t.name) })
            }
        })
    }

    private fun fromJson(o: JSONObject): Meta = Meta(
        type = o.optString("type", MOVIE),
        imdbId = o.optString("imdbId"),
        title = o.optString("title"),
        year = o.optString("year").takeIf { it.isNotBlank() },
        runtimeMin = o.optInt("runtimeMin", -1).takeIf { it > 0 },
        rating = o.optString("rating").takeIf { it.isNotBlank() },
        genres = o.optJSONArray("genres")?.toStringList() ?: emptyList(),
        description = o.optString("description").takeIf { it.isNotBlank() },
        cast = o.optJSONArray("cast")?.toStringList() ?: emptyList(),
        director = o.optJSONArray("director")?.toStringList() ?: emptyList(),
        poster = o.optString("poster").takeIf { it.isNotBlank() },
        background = o.optString("background").takeIf { it.isNotBlank() },
        released = o.optString("released").takeIf { it.isNotBlank() },
        videos = o.optJSONArray("videos")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val v = arr.optJSONObject(i) ?: return@mapNotNull null
                Video(
                    season = v.optInt("season", 1),
                    episode = v.optInt("episode", 0),
                    name = v.optString("name"),
                    overview = v.optString("overview").takeIf { it.isNotBlank() },
                    released = v.optString("released").takeIf { it.isNotBlank() },
                    rating = v.optString("rating").takeIf { it.isNotBlank() },
                    thumbnail = v.optString("thumbnail").takeIf { it.isNotBlank() },
                )
            }
        } ?: emptyList(),
        trailers = o.optJSONArray("trailers")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val t = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = t.optString("ytId")
                if (id.isBlank()) null else Trailer(id, t.optString("name"))
            }
        } ?: emptyList(),
        fetchedAt = o.optLong("fetchedAt", 0L),
    )

    /** "173 min" -> 173, "2h 4min" -> 124, anything else -> null. */
    fun parseMinutes(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val h = Regex("(\\d+)\\s*h").find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val m = Regex("(\\d+)\\s*m").find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val total = h * 60 + m
        if (total > 0) return total
        return raw.filter { it.isDigit() }.toIntOrNull()?.takeIf { it in 1..600 }
    }

    // ---------------------------------------------------------------
    // Identity: the resolver
    // ---------------------------------------------------------------

    private fun readIds(ctx: Context): Map<String, String> {
        idMap?.let { return it }
        synchronized(idLock) {
            idMap?.let { return it }
            val m = runCatching {
                val f = idsFile(ctx)
                if (!f.exists()) emptyMap() else {
                    val o = JSONObject(f.readText())
                    o.keys().asSequence().associateWith { k -> o.optString(k) }
                }
            }.getOrDefault(emptyMap())
            idMap = m
            return m
        }
    }

    private fun putId(ctx: Context, uri: String, imdbId: String) {
        synchronized(idLock) {
            val m = HashMap(readIds(ctx))
            m[uri] = imdbId
            idMap = m
            val o = JSONObject()
            m.forEach { (k, v) -> o.put(k, v) }
            writeAtomically(idsFile(ctx), o.toString())
        }
    }

    /** What kind of thing this file is, in catalogue terms. */
    fun identityOf(item: VideoItem): Identity {
        val series = item.isEpisode
        val title = if (series) (item.show ?: item.title) else item.title
        return Identity(
            type = if (series) SERIES else MOVIE,
            title = title,
            year = item.year,
            imdbId = null,
        )
    }

    /**
     * The IMDb id for a library item, in this order:
     *   1. the persisted uri -> id map (survives a rescan, no network),
     *   2. Poster's title+year meta cache (already on disk),
     *   3. the catalogue search, matched by normalised title and year.
     * Returns null when nothing matched; callers must treat that as
     * "not known", never as "no such film".
     */
    fun imdbIdFor(ctx: Context, item: VideoItem): String? {
        val uri = item.uri.toString()
        val known = if (uri.isNotBlank()) readIds(ctx)[uri] else null
        if (!known.isNullOrBlank()) return known
        val id = identityOf(item)
        Poster.cachedMeta(ctx, id.type, id.title, id.year)?.imdbId
            ?.takeIf { it.startsWith("tt") }
            ?.let { if (uri.isNotBlank()) putId(ctx, uri, it); return it }
        val found = searchId(ctx, id.type, id.title, id.year) ?: return null
        if (uri.isNotBlank()) putId(ctx, uri, found)
        return found
    }

    /** Catalogue search, cached in the same id map by title key. */
    fun searchId(ctx: Context, type: String, title: String, year: Int?): String? {
        if (title.isBlank()) return null
        val key = "$type|${Poster.normalize(title)}|${year ?: ""}"
        readIds(ctx)["title:$key"]?.let { return it.ifBlank { null } }
        return synchronized(lockFor("search:$key")) {
            readIds(ctx)["title:$key"]?.let { return@synchronized it.ifBlank { null } }
            val q = URLEncoder.encode(title, "UTF-8")
            val body = get("$BASE/catalog/$type/top/search=$q.json") ?: return@synchronized null
            val hit = runCatching {
                val arr = JSONObject(body).optJSONArray("metas") ?: return@runCatching null
                val want = Poster.normalize(title)
                var best: String? = null
                var bestScore = -1
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    val id = m.optString("imdb_id").ifBlank { m.optString("id") }
                    if (!id.startsWith("tt")) continue
                    val name = Poster.normalize(m.optString("name"))
                    var score = if (name == want) 3 else if (name.startsWith(want) || want.startsWith(name)) 2 else 0
                    if (score == 0) continue
                    val y = m.optString("releaseInfo").take(4).toIntOrNull()
                        ?: m.optString("year").take(4).toIntOrNull()
                    if (year != null && y == year) score += 2
                    else if (year != null && y != null && kotlin.math.abs(y - year) > 1) score -= 2
                    if (score > bestScore) { bestScore = score; best = id }
                }
                best
            }.getOrNull()
            // Only a hit is remembered; a miss is retried next time,
            // because the catalogue is searchable before it is complete.
            if (hit != null) putId(ctx, "title:$key", hit)
            hit
        }
    }

    /** The episode list for a series, from the cached meta. */
    fun episodes(ctx: Context, show: String, year: Int?): List<Video> {
        val probe = VideoItem(
            id = 0L, uri = android.net.Uri.EMPTY, name = show, folder = "",
            path = "", durationMs = 0L, sizeBytes = 0L, dateAdded = 0L,
            show = show, season = 1, episode = 1,
        )
        val id = imdbIdFor(ctx, probe) ?: return emptyList()
        return meta(ctx, SERIES, id)?.videos ?: emptyList()
    }

    /** The one trailer for an item, or null when Cinemeta has none. */
    fun trailerFor(ctx: Context, item: VideoItem): Trailer? {
        val identity = identityOf(item)
        val id = imdbIdFor(ctx, item) ?: return null
        return meta(ctx, identity.type, id)?.trailer
    }

    /**
     * One raw catalogue page, for Discovery. The base URL and the
     * redirect handling live here and nowhere else.
     */
    fun catalogueJson(type: String, catalogId: String, skip: Int = 0): String? =
        get("$BASE/catalog/$type/$catalogId.json" + if (skip > 0) "?skip=$skip" else "")

    /** The YouTube page for a trailer id; the in-app browser opens it. */
    fun trailerUrl(ytId: String): String = "https://www.youtube.com/watch?v=$ytId"
}

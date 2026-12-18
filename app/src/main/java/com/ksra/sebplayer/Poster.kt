package com.ksra.sebplayer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Real posters, free and key-free, no server of ours:
 *  - Movies + series: Stremio Cinemeta public catalog search
 *    (https://v3-cinemeta.strem.io/catalog/{movie|series}/top/search=<title>.json)
 *  - Series fallback: TVmaze search (https://api.tvmaze.com/search/shows?q=)
 * Matched by cleaned title + year when known.
 *
 * Persistent offline cache, checked before any network access:
 * memory (LRU) -> disk (filesDir/posters, survives relaunch; NOT cacheDir,
 * which the system may purge) -> negative cache -> network. Poster and
 * metadata misses are each remembered for a week ([MISS_TTL_MS]) so the
 * library does not hammer the APIs on every scroll or relaunch, and a miss
 * is only recorded when the lookup actually got an answer — being offline
 * or a flaky connection never suppresses a poster. Writes are atomic
 * (temp file + rename), corrupt cache entries are evicted, and concurrent
 * requests for the same title share one lookup. [prefetchLibrary] warms
 * the cache for the whole library at bounded concurrency (3).
 */
object Poster {
    private const val MISS_TTL_MS = 6L * 3600 * 1000 // retry same day; v3 invalidates old misses
    private const val PREFETCH_CONCURRENCY = 2

    /** One poster/metadata lookup. [type] is "movie" or "series". */
    data class Request(val type: String, val title: String, val year: Int? = null)

    // In-memory tier in front of the disk cache: repeat loads in a session
    // are instant, first load after relaunch comes straight from disk.
    // Tier-aware: weakest phones get half the old flat 6MB.
    private val memPosters = object : LruCache<String, Bitmap>(
        listOf(3, 4, 6, 8)[Perf.tier.coerceIn(0, 3)] * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }
    private val memMeta = ConcurrentHashMap<String, Meta>()

    /** Settings > Clear cache: in-memory copies go too. */
    fun clearMemory() { memPosters.evictAll(); memMeta.clear() }

    // Striped locks: one in-flight lookup per title, without an unbounded
    // lock map. Blocking IO threads only; never held across a suspension.
    private val locks = Array(32) { Any() }
    private fun lockFor(key: String): Any =
        locks[(key.hashCode() and Int.MAX_VALUE) % locks.size]

    private fun key(type: String, title: String, year: Int?): String {
        // Hash of the raw title too: titles that normalize alike
        // (punctuation/diacritics, Arabic variants) must not share a
        // cache entry and show each other's poster/rating.
        val rawHash = MessageDigest.getInstance("SHA-256")
            .digest(title.trim().lowercase().toByteArray())
            .joinToString("") { "%02x".format(it) }.take(10)
        return "$type|${normalize(title)}|${year ?: ""}|$rawHash"
    }

    fun cacheFile(ctx: Context, type: String, title: String, year: Int?): File {
        val dir = File(ctx.filesDir, "posters").apply { mkdirs() }
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(key(type, title, year).toByteArray())
            .joinToString("") { "%02x".format(it) }.take(24)
        return File(dir, "$hash.jpg")
    }

    private fun missFile(ctx: Context, type: String, title: String, year: Int?): File =
        File(cacheFile(ctx, type, title, year).absolutePath + ".miss")

    private fun metaMissFile(ctx: Context, type: String, title: String, year: Int?): File =
        File(cacheFile(ctx, type, title, year).absolutePath + ".meta.miss")

    /** True while a negative-cache entry is younger than [MISS_TTL_MS]. */
    private fun isFreshMiss(f: File): Boolean {
        if (!f.exists()) return false
        // Misses recorded before the multi-source artwork fix (v2.3.0)
        // must not suppress the new lookups.
        val marker = runCatching { f.readText() }.getOrDefault("")
        if (!marker.startsWith("v4:")) { try { f.delete() } catch (e: Exception) { }; return false }
        val age = System.currentTimeMillis() - f.lastModified()
        if (age >= MISS_TTL_MS) {
            try { f.delete() } catch (e: Exception) { }
            return false
        }
        return true // age < 0 (clock moved back) still counts as fresh
    }

    private fun writeMiss(f: File) {
        try { writeAtomically(f, ("v4:" + System.currentTimeMillis()).toByteArray()) }
        catch (e: Exception) { }
    }

    /** Temp file + fsync + rename, so a crash never leaves a torn cache entry. */
    private fun writeAtomically(dest: File, bytes: ByteArray) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.absolutePath + "." + Thread.currentThread().id +
            "." + System.nanoTime() + ".tmp")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                try { out.fd.sync() } catch (e: Exception) { }
            }
            if (!tmp.renameTo(dest)) {
                // Rename over an existing file can fail on some filesystems.
                tmp.inputStream().use { input ->
                    FileOutputStream(dest).use { input.copyTo(it) }
                }
                tmp.delete()
            }
        } catch (e: Exception) {
            try { tmp.delete() } catch (ignored: Exception) { }
            throw e
        }
    }

    /**
     * Poster from memory/disk only — never touches the network, so it is
     * safe offline and instant after relaunch. Corrupt entries are evicted
     * so the next online [fetch] can replace them.
     */
    fun cached(ctx: Context, type: String, title: String, year: Int?): Bitmap? {
        val k = key(type, title, year)
        memPosters.get(k)?.let { return it }
        val f = cacheFile(ctx, type, title, year)
        if (!f.exists() || f.length() == 0L) return null
        val bmp = Avatar.load(f, Perf.imageMaxPx)
        if (bmp == null) {
            try { f.delete() } catch (e: Exception) { }
            return null
        }
        memPosters.put(k, bmp)
        return bmp
    }

    /** Long-edge cap for hero art: sharper than card posters on strong
     *  phones, still bounded on weak ones (hero is one bitmap). */
    private val heroMaxPx: Int
        get() = listOf(420, 560, 800, 1080)[Perf.tier.coerceIn(0, 3)]

    /** Poster decoded at hero size from the disk cache (the in-memory
     *  tier holds the smaller card decode). Null if not cached. */
    fun cachedLarge(ctx: Context, type: String, title: String,
                    year: Int?): Bitmap? =
        Avatar.load(cacheFile(ctx, type, title, year), heroMaxPx)
            ?: cached(ctx, type, title, year)

    private fun backdropFile(ctx: Context, type: String, title: String,
                             year: Int?): File =
        File(cacheFile(ctx, type, title, year).absolutePath + ".backdrop.jpg")

    private fun backdropMissFile(ctx: Context, type: String, title: String,
                                 year: Int?): File =
        File(cacheFile(ctx, type, title, year).absolutePath + ".backdrop.miss")

    /** Wide backdrop from disk only. A non-wide file is not a backdrop
     *  (some sources answer with the poster) — evict and ignore it. */
    fun cachedBackdrop(ctx: Context, type: String, title: String,
                       year: Int?): Bitmap? {
        val f = backdropFile(ctx, type, title, year)
        val bmp = Avatar.load(f, heroMaxPx) ?: return null
        if (bmp.width < bmp.height * 1.15f) {
            try { f.delete() } catch (e: Exception) { }
            return null
        }
        return bmp
    }

    /**
     * Wide (16:9-ish) backdrop art for the Home hero, so a portrait
     * poster never has to be over-zoomed into a wide banner. Sources:
     * the Cinemeta "background" URL cached with the metadata, else the
     * metahub background for the matched IMDb id. Needs a prior
     * poster/meta match (call [fetch] or [meta] first); returns null
     * when unknown/offline and the caller falls back to the fitted
     * poster. Blocking; call from IO. Misses are negative-cached.
     */
    fun backdrop(ctx: Context, type: String, title: String,
                 year: Int?): Bitmap? {
        cachedBackdrop(ctx, type, title, year)?.let { return it }
        return synchronized(lockFor(key(type, title, year))) {
            cachedBackdrop(ctx, type, title, year)?.let { return@synchronized it }
            val miss = backdropMissFile(ctx, type, title, year)
            if (isFreshMiss(miss)) return@synchronized null
            if (!isOnline(ctx)) return@synchronized null
            val meta = readMetaCache(ctx, type, title, year)
            val id = meta?.imdbId?.takeIf { it.startsWith("tt") }
            val urls = linkedSetOf<String>()
            meta?.background?.let { urls += it }
            if (id != null) {
                urls += "https://images.metahub.space/background/medium/$id/img"
                urls += "https://images.metahub.space/background/small/$id/img"
            }
            if (urls.isEmpty()) return@synchronized null
            val bmp = downloadBackdrop(ctx, type, title, year, urls)
            if (bmp == null) writeMiss(miss)
            else try { miss.delete() } catch (e: Exception) { }
            bmp
        }
    }

    /**
     * Wide backdrop for a catalogue title whose IMDb id and background
     * URL are already known (the trending Featured hero). Direct URLs
     * only, never a title search that could match the wrong film.
     * Blocking; call from IO.
     */
    fun fetchCatalogueBackdrop(ctx: Context, type: String, title: String,
                               year: Int?, imdbId: String,
                               backgroundUrl: String?): Bitmap? {
        cachedBackdrop(ctx, type, title, year)?.let { return it }
        if (!isOnline(ctx)) return null
        return synchronized(lockFor(key(type, title, year))) {
            cachedBackdrop(ctx, type, title, year)?.let {
                return@synchronized it }
            val urls = linkedSetOf<String>()
            backgroundUrl?.takeIf { it.startsWith("http") }?.let {
                urls += it }
            if (imdbId.startsWith("tt")) {
                urls += "https://images.metahub.space/background/medium/$imdbId/img"
                urls += "https://images.metahub.space/background/small/$imdbId/img"
            }
            if (urls.isEmpty()) null
            else downloadBackdrop(ctx, type, title, year, urls)
        }
    }

    /** First wide-enough backdrop from [urls], cached beside the poster. */
    private fun downloadBackdrop(ctx: Context, type: String, title: String,
                                 year: Int?,
                                 urls: Collection<String>): Bitmap? {
        for (url in urls) {
            try {
                val bytes = httpGetBytes(url) ?: continue
                val bounds = BitmapFactory.Options()
                    .apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) continue
                if (bounds.outWidth < bounds.outHeight * 1.15f) continue
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) /
                    (sample * 2) >= heroMaxPx) sample *= 2
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                    BitmapFactory.Options()
                        .apply { inSampleSize = sample }) ?: continue
                val out = ByteArrayOutputStream()
                if (bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)) {
                    runCatching {
                        writeAtomically(
                            backdropFile(ctx, type, title, year),
                            out.toByteArray())
                    }
                }
                return bmp
            } catch (e: Exception) { continue }
            catch (e: OutOfMemoryError) { return null }
        }
        return null
    }

    // ------------------------------------------------------------------
    // Episode stills (v2.7.1): a real 16:9 image per episode.
    // Sources, both free/key-free like the poster sources:
    //  - Cinemeta series meta "videos[].thumbnail" for the matched
    //    IMDb id (season/episode fields, id "tt…:S:E" as backup);
    //  - TVmaze episode-by-number image for the matched show.
    // Disk-cached beside the series poster, negative-cached only
    // when a source actually answered. Blocking; call from IO.
    // ------------------------------------------------------------------

    private fun episodeFile(ctx: Context, show: String, year: Int?,
                            season: Int, episode: Int): File =
        File(cacheFile(ctx, "series", show, year).absolutePath +
            ".ep-s${season}e${episode}.jpg")

    private fun episodeMissFile(ctx: Context, show: String,
                                year: Int?, season: Int,
                                episode: Int): File =
        File(episodeFile(ctx, show, year, season, episode)
            .absolutePath + ".miss")

    private fun episodeMemKey(show: String, year: Int?,
                              season: Int, episode: Int): String =
        "ep|" + key("series", show, year) + "|s${season}e${episode}"

    /** Episode still from memory/disk only — never network. */
    fun cachedEpisodeStill(ctx: Context, show: String, year: Int?,
                           season: Int, episode: Int): Bitmap? {
        val k = episodeMemKey(show, year, season, episode)
        memPosters.get(k)?.let { return it }
        val f = episodeFile(ctx, show, year, season, episode)
        if (!f.exists() || f.length() == 0L) return null
        val bmp = Avatar.load(f, heroMaxPx)
        if (bmp == null) {
            try { f.delete() } catch (e: Exception) { }
            return null
        }
        memPosters.put(k, bmp)
        return bmp
    }

    private fun decodeCapped(bytes: ByteArray, cap: Int): Bitmap? {
        val bounds = BitmapFactory.Options()
            .apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) /
            (sample * 2) >= cap) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /**
     * Real still for one episode, or null when no source has one
     * (caller then falls back to series backdrop -> poster ->
     * frame). Needs season/episode; [year] is the series year
     * when known. Blocking; call from IO.
     */
    fun episodeStill(ctx: Context, show: String, year: Int?,
                     season: Int, episode: Int): Bitmap? {
        cachedEpisodeStill(ctx, show, year, season, episode)
            ?.let { return it }
        val epKey = episodeMemKey(show, year, season, episode)
        return synchronized(lockFor(epKey)) {
            cachedEpisodeStill(ctx, show, year, season, episode)
                ?.let { return@synchronized it }
            val miss = episodeMissFile(ctx, show, year, season,
                episode)
            if (isFreshMiss(miss)) return@synchronized null
            if (!isOnline(ctx)) return@synchronized null
            var answered = false
            val urls = linkedSetOf<String>()
            // Cinemeta: resolve the IMDb id (meta() also warms
            // the poster/rating cache), then read the episode
            // list from the series meta document.
            val imdbId = (readMetaCache(ctx, "series", show, year)
                ?: meta(ctx, "series", show, year))?.imdbId
                ?.takeIf { it.startsWith("tt") }
            if (imdbId != null) {
                val json = httpGetText(
                    "https://v3-cinemeta.strem.io/meta/series/" +
                        "$imdbId.json")
                if (json != null) {
                    answered = true
                    runCatching {
                        val videos = JSONObject(json)
                            .optJSONObject("meta")
                            ?.optJSONArray("videos")
                        if (videos != null) {
                            for (i in 0 until videos.length()) {
                                val v = videos.optJSONObject(i)
                                    ?: continue
                                val vs = v.optInt("season", -1)
                                val ve = v.optInt("episode", -1)
                                val idParts = v.optString("id")
                                    .split(":")
                                val idSeason = idParts
                                    .getOrNull(idParts.size - 2)
                                    ?.toIntOrNull()
                                val idEpisode = idParts
                                    .lastOrNull()?.toIntOrNull()
                                if ((vs == season && ve == episode) ||
                                    (idSeason == season &&
                                        idEpisode == episode)) {
                                    v.optString("thumbnail")
                                        .takeIf {
                                            it.startsWith("http") }
                                        ?.let { urls += it }
                                    break
                                }
                            }
                        }
                    }
                }
            }
            // TVmaze fallback: matched show -> episode image.
            if (urls.isEmpty()) {
                val q = URLEncoder.encode(show, "UTF-8")
                val search = httpGetText(
                    "https://api.tvmaze.com/search/shows?q=$q")
                if (search != null) {
                    answered = true
                    runCatching {
                        val arr = org.json.JSONArray(search)
                        var bestId = -1; var bestScore = -1
                        for (i in 0 until arr.length()) {
                            val s = arr.optJSONObject(i)
                                ?.optJSONObject("show") ?: continue
                            val name = s.optString("name")
                            val premiered = s.optString("premiered")
                            val metaYear = Regex("(19|20)\\d{2}")
                                .find(premiered)?.value?.toIntOrNull()
                            var score = titleScore(show, name)
                            if (year != null && metaYear != null)
                                score += if (year == metaYear) 50
                                    else -40
                            if (score > bestScore) {
                                bestScore = score
                                bestId = s.optInt("id", -1)
                            }
                        }
                        if (bestScore >= 60 && bestId > 0) {
                            val epJson = httpGetText(
                                "https://api.tvmaze.com/shows/" +
                                    "$bestId/episodebynumber" +
                                    "?season=$season&number=$episode")
                            if (epJson != null) {
                                val image = JSONObject(epJson)
                                    .optJSONObject("image")
                                (image?.optString("original")
                                    ?.takeIf {
                                        it.startsWith("http") }
                                    ?: image?.optString("medium")
                                        ?.takeIf {
                                            it.startsWith("http") })
                                    ?.let { urls += it }
                            }
                        }
                    }
                }
            }
            for (url in urls) {
                try {
                    val bytes = httpGetBytes(url) ?: continue
                    val bmp = decodeCapped(bytes, heroMaxPx)
                        ?: continue
                    val out = ByteArrayOutputStream()
                    if (bmp.compress(Bitmap.CompressFormat.JPEG,
                            82, out)) {
                        runCatching {
                            writeAtomically(
                                episodeFile(ctx, show, year,
                                    season, episode),
                                out.toByteArray())
                        }
                    }
                    try { miss.delete() } catch (e: Exception) { }
                    memPosters.put(epKey, bmp)
                    return@synchronized bmp
                } catch (e: Exception) { continue }
                catch (e: OutOfMemoryError) {
                    return@synchronized null
                }
            }
            // Only negative-cache when a source answered; being
            // offline/flaky must never suppress the still.
            if (answered) writeMiss(miss)
            null
        }
    }

    /** Cheap existence check (bounds decode only, no pixels) for prefetch/UI. */
    fun hasCachedPoster(ctx: Context, type: String, title: String, year: Int?): Boolean {
        if (memPosters.get(key(type, title, year)) != null) return true
        val f = cacheFile(ctx, type, title, year)
        if (!f.exists() || f.length() == 0L) return false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            try { f.delete() } catch (e: Exception) { }
            return false
        }
        return true
    }

    /**
     * True if usable metadata is cached (not a negative-cache entry).
     * Validates the disk entry and warms the memory tier, evicting corrupt
     * entries so prefetch can repair them.
     */
    fun hasCachedMeta(ctx: Context, type: String, title: String, year: Int?): Boolean =
        readMetaCache(ctx, type, title, year) != null

    /**
     * Blocking; call from IO. Memory/disk cache first, then a fresh
     * negative-cache entry, then (only when online) the network. Returns
     * the poster bitmap or null (fallback cover). A successful Cinemeta
     * match also populates the metadata cache as a side effect.
     */
    // Bounds simultaneous network lookups without holding the UI
    // image gate during a multi-source search.
    private val inFlight = java.util.concurrent.atomic.AtomicInteger(0)

    fun fetch(ctx: Context, type: String, title: String, year: Int?): Bitmap? {
        cached(ctx, type, title, year)?.let { return it }
        return synchronized(lockFor(key(type, title, year))) {
            cached(ctx, type, title, year)?.let { return@synchronized it }
            val miss = missFile(ctx, type, title, year)
            // A cached rating/imdb id proves a match exists: never let a
            // stale miss suppress its poster (the v2.3.1 initials bug).
            val knownId = readMetaCache(ctx, type, title, year)?.imdbId
                ?.takeIf { it.startsWith("tt") }
            if (knownId != null) try { miss.delete() } catch (e: Exception) { }
            else if (isFreshMiss(miss)) return@synchronized null
            if (!isOnline(ctx)) return@synchronized null
            // Too many lookups already running: bail (no miss recorded)
            // and let the card's retry / prefetch pick it up later.
            if (inFlight.incrementAndGet() > Perf.imageConcurrency * 2) {
                inFlight.decrementAndGet()
                return@synchronized null
            }
            try {
            val deadline = System.currentTimeMillis() + 25_000
            // Candidate URLs in order; download is tried per candidate and
            // failure falls through to the next source instead of giving up
            // (previously one blocked poster host = initials forever).
            val candidates = linkedSetOf<String>()
            if (knownId != null) {
                candidates += "https://images.metahub.space/poster/medium/$knownId/img"
                candidates += "https://images.metahub.space/poster/small/$knownId/img"
            }
            var answered = false
            try {
                for (v in titleVariants(title)) {
                    if (System.currentTimeMillis() > deadline) break
                    for (t in listOf(type, if (type == "movie") "series" else "movie")) {
                        if (System.currentTimeMillis() > deadline) break
                        for (y in listOf(year, null).distinct()) {
                            if (System.currentTimeMillis() > deadline) break
                            val r = cinemetaPoster(ctx, t, v, y, storeTitle = title, storeYear = year)
                            answered = answered || r.second
                            r.first?.let { candidates += it }
                            // Meta side-effect may now carry the imdb id.
                            readMetaCache(ctx, type, title, year)?.imdbId
                                ?.takeIf { it.startsWith("tt") }?.let {
                                    candidates += "https://images.metahub.space/poster/medium/$it/img"
                                }
                            if (candidates.isNotEmpty()) break
                        }
                        if (candidates.isNotEmpty()) break
                    }
                    if (candidates.isNotEmpty()) {
                        // Try what we have; only search more sources if
                        // every candidate download fails (below).
                        downloadFirst(ctx, type, title, year, candidates)?.let {
                            return@synchronized it
                        }
                        candidates.clear()
                    }
                    if (System.currentTimeMillis() > deadline) break
                    val tv = tvmazePoster(v, year); answered = answered || tv.second
                    tv.first?.let { candidates += it }
                    val it = itunesPoster(v, year, type); answered = answered || it.second
                    it.first?.let { candidates += it }
                    val wk = wikipediaPoster(v, type); answered = answered || wk.second
                    wk.first?.let { candidates += it }
                    if (candidates.isNotEmpty()) {
                        downloadFirst(ctx, type, title, year, candidates)?.let {
                            return@synchronized it
                        }
                        candidates.clear()
                    }
                }
            } catch (e: Exception) { }
            // Only negative-cache when lookups answered AND no known match.
            if (answered && knownId == null &&
                readMetaCache(ctx, type, title, year)?.imdbId.isNullOrBlank()) writeMiss(miss)
            null
            } finally {
                inFlight.decrementAndGet()
            }
        }
    }

    /**
     * Poster for a catalogue title whose IMDb id and poster URL are
     * already known. This deliberately avoids title search: Discovery
     * posters must be the exact Cinemeta artwork, never a same-name
     * match. Blocking; call from IO.
     */
    fun fetchCatalogue(ctx: Context, type: String, title: String,
                       year: Int?, imdbId: String,
                       posterUrl: String?): Bitmap? {
        cached(ctx, type, title, year)?.let { return it }
        if (!isOnline(ctx)) return null
        return synchronized(lockFor(key(type, title, year))) {
            cached(ctx, type, title, year)?.let { return@synchronized it }
            val candidates = linkedSetOf<String>()
            posterUrl?.takeIf { it.startsWith("http") }?.let {
                candidates += it
            }
            if (imdbId.startsWith("tt")) {
                candidates +=
                    "https://images.metahub.space/poster/medium/$imdbId/img"
                candidates +=
                    "https://images.metahub.space/poster/small/$imdbId/img"
            }
            if (candidates.isEmpty()) null
            else downloadFirst(ctx, type, title, year, candidates)
        }
    }

    /** Try each candidate URL; cache + return first decodable poster. */
    private fun downloadFirst(ctx: Context, type: String, title: String,
                              year: Int?, urls: Collection<String>): Bitmap? {
        for (url in urls) {
            try {
                val bytes = httpGetBytes(url) ?: continue
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) continue
                // Long-edge cap: the old both-edges condition let
                // pano/square sources decode at full size (RAM spike
                // in lists on weak phones).
                var sample = 1
                val cap = maxOf(Perf.imageMaxPx, 360)
                while (maxOf(bounds.outWidth, bounds.outHeight) /
                    (sample * 2) >= cap) sample *= 2
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                    BitmapFactory.Options().apply { inSampleSize = sample }) ?: continue
                val out = ByteArrayOutputStream()
                if (bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)) {
                    runCatching {
                        writeAtomically(cacheFile(ctx, type, title, year), out.toByteArray())
                    }
                }
                try { missFile(ctx, type, title, year).delete() } catch (e: Exception) { }
                memPosters.put(key(type, title, year), bmp)
                return bmp
            } catch (e: Exception) { continue }
            catch (e: OutOfMemoryError) { return null }
        }
        return null
    }

    data class Meta(val overview: String?, val rating: String?,
                    val genres: List<String>, val cast: List<String>,
                    val imdbId: String? = null, val title: String? = null,
                    /** Rating source label shown in UI (cached with meta). */
                    val ratingSource: String = "IMDb",
                    /** Wide backdrop art URL (Cinemeta "background"), if any. */
                    val background: String? = null)

    private fun metaFile(ctx: Context, type: String, title: String, year: Int?): File =
        File(cacheFile(ctx, type, title, year).absolutePath + ".meta.json")

    /** Metadata from memory/disk only — never touches the network. */
    fun cachedMeta(ctx: Context, type: String, title: String, year: Int?): Meta? =
        readMetaCache(ctx, type, title, year)

    private fun readMetaCache(ctx: Context, type: String, title: String, year: Int?): Meta? {
        val k = key(type, title, year)
        memMeta[k]?.let { return it }
        val f = metaFile(ctx, type, title, year)
        if (!f.exists() || f.length() == 0L) return null
        return try {
            // Meta cache is encrypted at rest; legacy plaintext migrates on
            // read. Undecryptable/corrupt entries are evicted, not retried.
            val raw = f.readText().trim()
            val plain = if (SecureStore.isEncrypted(raw))
                SecureStore.decrypt(raw) ?: run {
                    try { f.delete() } catch (e: Exception) { }
                    return null
                }
            else raw
            val o = JSONObject(plain)
            if (!SecureStore.isEncrypted(raw))
                runCatching { writeAtomically(f, SecureStore.encode(plain).toByteArray()) }
            fun arr(name: String) = o.optJSONArray(name)?.let { a ->
                (0 until a.length()).map { a.optString(it) } } ?: emptyList()
            Meta(o.optString("overview").ifBlank { null },
                o.optString("rating").ifBlank { null }, arr("genres"), arr("cast"),
                o.optString("imdbId").ifBlank { null },
                o.optString("title").ifBlank { null },
                o.optString("ratingSource").ifBlank { "IMDb" },
                o.optString("background").takeIf { it.startsWith("http") })
                .also { if (memMeta.size > 512) memMeta.clear(); memMeta[k] = it }
        } catch (e: Exception) {
            try { f.delete() } catch (ignored: Exception) { }
            null
        }
    }

    /**
     * Cached overview/rating/genres first (instant, offline-safe); fetches
     * from Cinemeta when online and not negative-cached. Blocking; call
     * from IO.
     */
    fun meta(ctx: Context, type: String, title: String, year: Int?): Meta? {
        readMetaCache(ctx, type, title, year)?.let {
            if (!it.rating.isNullOrBlank() && !it.title.isNullOrBlank()) return it
            if (!isOnline(ctx)) return it
            // Bound concurrent refetches (same cap as fetch): every
            // card with rating-less cached meta used to fire its own
            // unlocked multi-source search at once.
            if (inFlight.incrementAndGet() > Perf.imageConcurrency * 2) {
                inFlight.decrementAndGet(); return it
            }
            // Cached meta without rating/title: refetch once, keep old on failure.
            try {
                val deadline = System.currentTimeMillis() + 20_000
                outer@ for (v in titleVariants(title)) for (t in listOf(type, if (type=="movie") "series" else "movie"))
                    for (y in listOf(year, null).distinct()) {
                        if (System.currentTimeMillis() > deadline) break@outer
                        cinemetaPoster(ctx, t, v, y, force = true, storeTitle = title, storeYear = year)
                        if (!readMetaCache(ctx, type, title, year)?.rating.isNullOrBlank()) break@outer
                    }
            } catch (e: Exception) { }
            finally { inFlight.decrementAndGet() }
            return readMetaCache(ctx, type, title, year) ?: it
        }
        return synchronized(lockFor(key(type, title, year))) {
            readMetaCache(ctx, type, title, year)?.let { return@synchronized it }
            if (isFreshMiss(metaMissFile(ctx, type, title, year))) return@synchronized null
            if (!isOnline(ctx)) return@synchronized null
            // Populates the meta cache (or its negative entry) on answer.
            try {
                val deadline = System.currentTimeMillis() + 20_000
                outer@ for (v in titleVariants(title)) for (t in listOf(type, if (type=="movie") "series" else "movie"))
                    for (y in listOf(year, null).distinct()) {
                        if (System.currentTimeMillis() > deadline) break@outer
                        cinemetaPoster(ctx, t, v, y, storeTitle = title, storeYear = year)
                        if (!readMetaCache(ctx, type, title, year)?.rating.isNullOrBlank()) break@outer
                    }
            } catch (e: Exception) { }
            readMetaCache(ctx, type, title, year)
        }
    }

    // ------------------------------------------------------------------
    // Prefetch: warm poster + metadata cache for the library, offline-safe
    // ------------------------------------------------------------------

    /**
     * Fetch and cache posters (and metadata, unless [includeMeta] is false)
     * for [requests] at bounded concurrency ([PREFETCH_CONCURRENCY] = 3).
     * Already-cached and fresh negative-cache entries are skipped without
     * decoding or network traffic; offline it is a no-op. Cancellable via
     * the calling scope. Safe to call after every scan — repeats are cheap.
     */
    suspend fun prefetch(ctx: Context, requests: List<Request>, includeMeta: Boolean = true) {
        if (requests.isEmpty()) return
        // Weakest tier: no library-wide prefetch competing with
        // scrolling; cards load on demand through the capped fetch().
        if (Perf.tier <= 0) return
        val appCtx = ctx.applicationContext
        withContext(Dispatchers.IO) {
            pruneDiskCache(appCtx)
            val pending = requests
                .filter { it.title.isNotBlank() }
                .distinctBy { key(it.type, it.title, it.year) }
                .filter { req ->
                    val posterDone = hasCachedPoster(appCtx, req.type, req.title, req.year) ||
                        isFreshMiss(missFile(appCtx, req.type, req.title, req.year))
                    // Meta without a rating is NOT done: keep trying
                    // (meta() refetches) until a rating lands or a
                    // fresh negative-cache entry says there is none.
                    val metaDone = !includeMeta ||
                        !cachedMeta(appCtx, req.type, req.title, req.year)
                            ?.rating.isNullOrBlank() ||
                        isFreshMiss(metaMissFile(appCtx, req.type, req.title, req.year))
                    !(posterDone && metaDone)
                }
            if (pending.isEmpty() || !isOnline(appCtx)) return@withContext
            // Below the prefetch tier, warm only the first screenfuls.
            val work = if (Perf.prefetchPosters) pending else pending.take(24)
            val gate = Semaphore(minOf(PREFETCH_CONCURRENCY, Perf.imageConcurrency))
            coroutineScope {
                work.map { req ->
                    async {
                        gate.withPermit {
                            try {
                                // A newer scan cancels prefetch; do not
                                // start fresh network work for a dead batch.
                                ensureActive()
                                fetch(appCtx, req.type, req.title, req.year)
                                if (includeMeta) meta(appCtx, req.type, req.title, req.year)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                // One bad title must not sink the batch.
                            }
                        }
                    }
                }.awaitAll()
            }
        }
    }

    @Volatile private var lastPruneMs = 0L

    /** Bound the on-disk poster cache (posters + miss/meta files
     *  grew forever). At most hourly, only from prefetch (IO):
     *  above 6,000 files, delete oldest negative-cache entries
     *  first, then oldest posters, down to ~5,000. */
    private fun pruneDiskCache(ctx: Context) {
        val now = System.currentTimeMillis()
        if (now - lastPruneMs < 3600_000L) return
        lastPruneMs = now
        runCatching {
            val dir = File(ctx.filesDir, "posters")
            val files = dir.listFiles() ?: return
            if (files.size <= 6_000) return
            val excess = files.size - 5_000
            files.sortedWith(compareBy(
                { if (it.name.endsWith(".miss")) 0 else 1 },
                { it.lastModified() }))
                .take(excess).forEach { runCatching { it.delete() } }
        }
    }

    /**
     * [prefetch] for library items. [kindOf] decides what gets a poster —
     * pass MainActivity's override-aware classifier; [Kind.Video] items
     * (camera, screen recordings, short clips) are skipped so they never
     * hit Cinemeta. Series are fetched once per show, keyed by show name
     * and the first episode's year, matching the show/folder cards.
     */
    suspend fun prefetchLibrary(
        ctx: Context,
        videos: List<VideoItem>,
        kindOf: (VideoItem) -> Kind,
        includeMeta: Boolean = true
    ) {
        val requests = mutableListOf<Request>()
        val seriesFirst = LinkedHashMap<String, VideoItem>()
        for (v in videos) {
            when (try { kindOf(v) } catch (e: Exception) { Kind.Video }) {
                Kind.Movie -> requests.add(Request("movie", v.title, v.year))
                Kind.Series -> {
                    val show = v.show ?: v.title
                    val k = normalize(show)
                    val cur = seriesFirst[k]
                    if (cur == null ||
                        compareValuesBy(v, cur, { it.season ?: Int.MAX_VALUE },
                            { it.episode ?: Int.MAX_VALUE }) < 0) {
                        seriesFirst[k] = v
                    }
                }
                Kind.Video -> Unit
            }
        }
        seriesFirst.values.forEach { v ->
            requests.add(Request("series", v.show ?: v.title, v.year))
        }
        // Weak phones: warm only the first screenfuls; the rest load
        // on demand per card instead of competing with scrolling.
        // Every card gets poster + rating proactively; concurrency is
        // tier-bounded in prefetch(), so weak phones stay smooth.
        prefetch(ctx, requests.take(40), includeMeta)
    }

    /**
     * Fire-and-forget [prefetchLibrary] on [scope]; returns the [Job] so
     * the caller can cancel it (e.g. on a newer scan). Integration:
     * `Poster.prefetchLibraryAsync(ctx, videos, { kindOf(it) }, scope)`
     * after a successful scan, or `LaunchedEffect(videos) {
     * Poster.prefetchLibrary(ctx, videos) { kindOf(it) } }`.
     */
    fun prefetchLibraryAsync(
        ctx: Context,
        videos: List<VideoItem>,
        kindOf: (VideoItem) -> Kind,
        scope: CoroutineScope,
        includeMeta: Boolean = true
    ): Job = scope.launch(Dispatchers.IO) {
        prefetchLibrary(ctx, videos, kindOf, includeMeta)
    }

    /**
     * Returns poster URL to lookup-answered flag. On a match the metadata
     * cache is populated; on an answered no-match the metadata negative
     * cache is recorded. Network/parse failure answers false and records
     * nothing, so the next attempt retries.
     */
    private fun cinemetaPoster(ctx: Context, type: String, title: String,
                               year: Int?, force: Boolean = false,
                               storeTitle: String = title, storeYear: Int? = year): Pair<String?, Boolean> {
        val query = URLEncoder.encode(title, "UTF-8").replace("+", "%20")
        val json = httpGetText("https://v3-cinemeta.strem.io/catalog/$type/top/search=$query.json")
            ?: return null to false
        val metas = try {
            JSONObject(json).optJSONArray("metas")
        } catch (e: Exception) {
            return null to false
        } ?: run {
            writeMiss(metaMissFile(ctx, type, storeTitle, storeYear))
            return null to true
        }
        var best: String? = null
        var bestMeta: JSONObject? = null
        var bestScore = -1
        for (i in 0 until metas.length()) {
            val m = metas.optJSONObject(i) ?: continue
            // No poster must not discard the metadata/rating match.
            val poster = m.optString("poster").takeIf { it.startsWith("http") }
            val name = m.optString("name")
            val release = m.optString("releaseInfo")
            val metaYear = Regex("(19|20)\\d{2}").find(release)?.value?.toIntOrNull()
            var score = titleScore(title, name)
            if (year != null && metaYear != null) {
                score += if (year == metaYear) 50 else -40
            }
            if (score > bestScore) {
                // Poster and meta always from the same match; a
                // poster-less best match still writes its meta below
                // and the caller tries other poster sources.
                bestScore = score; bestMeta = m; best = poster
            }
        }
        // Require a real title match; never slap a random poster on a file.
        if (bestScore < 60) {
            writeMiss(metaMissFile(ctx, type, storeTitle, storeYear))
            return null to true
        }
        bestMeta?.let { m ->
            runCatching {
                val existing = readMetaCache(ctx, type, storeTitle, storeYear)
                val out = JSONObject().apply {
                    put("title", m.optString("name")
                        .ifBlank { existing?.title ?: "" })
                    put("overview", m.optString("description")
                        .ifBlank { existing?.overview ?: "" })
                    put("rating", m.optString("imdbRating").ifBlank {
                        val id = m.optString("imdb_id").ifBlank { m.optString("id") }
                        if (id.startsWith("tt")) runCatching {
                            JSONObject(httpGetText(
                                "https://v3-cinemeta.strem.io/meta/$type/$id.json") ?: "")
                                .optJSONObject("meta")?.optString("imdbRating") ?: ""
                        }.getOrDefault("") else ""
                    }.ifBlank { existing?.rating ?: "" })
                    put("ratingSource", "IMDb")
                    put("genres", m.optJSONArray("genres") ?: org.json.JSONArray())
                    put("cast", m.optJSONArray("cast") ?: org.json.JSONArray())
                    put("imdbId", m.optString("imdb_id").ifBlank { m.optString("id") })
                    put("background", m.optString("background")
                        .takeIf { it.startsWith("http") }
                        ?: existing?.background ?: "")
                }
                writeAtomically(metaFile(ctx, type, storeTitle, storeYear),
                    SecureStore.encode(out.toString()).toByteArray())
                try { metaMissFile(ctx, type, storeTitle, storeYear).delete() } catch (e: Exception) { }
                memMeta.remove(key(type, storeTitle, storeYear))
            }
        }
        return best to true
    }

    /** Returns poster URL to lookup-answered flag (see [cinemetaPoster]). */
    private fun tvmazePoster(title: String, year: Int?): Pair<String?, Boolean> {
        val query = URLEncoder.encode(title, "UTF-8")
        val json = httpGetText("https://api.tvmaze.com/search/shows?q=$query")
            ?: return null to false
        val arr = try {
            org.json.JSONArray(json)
        } catch (e: Exception) {
            return null to false
        }
        var best: String? = null
        var bestScore = -1
        for (i in 0 until arr.length()) {
            val show = arr.optJSONObject(i)?.optJSONObject("show") ?: continue
            val image = show.optJSONObject("image") ?: continue
            val poster = image.optString("original").takeIf { it.startsWith("http") }
                ?: image.optString("medium").takeIf { it.startsWith("http") } ?: continue
            val name = show.optString("name")
            val premiered = show.optString("premiered")
            val metaYear = Regex("(19|20)\\d{2}").find(premiered)?.value?.toIntOrNull()
            var score = titleScore(title, name)
            if (year != null && metaYear != null) score += if (year == metaYear) 50 else -40
            if (score > bestScore) { bestScore = score; best = poster }
        }
        return (if (bestScore >= 60) best else null) to true
    }


    fun titleVariants(title: String): List<String> {
        val clean = cleanTitle(title)
        val out = linkedSetOf(clean, title)
        out += clean.replace(Regex("(?i)^the\\s+"), "")
        out += clean.substringBefore(":").trim()
        out += clean.replace(Regex("(?i)\\b(part|chapter)\\s+(\\d+|i{1,3}|iv|v)\\b"), "Part $2").trim()
        out += clean.replace(Regex("(?i)\\s+(bokutox|yify|rarbg)\\s*$"), "").trim()
        return out.filter { it.isNotBlank() }.take(3)
    }

    /** iTunes movie/TV artwork — free, key-free extra poster source. */
    private fun itunesPoster(title: String, year: Int?, type: String): Pair<String?, Boolean> {
        val media = if (type == "series") "tvShow" else "movie"
        val q = URLEncoder.encode(title, "UTF-8")
        val json = httpGetText("https://itunes.apple.com/search?term=$q&media=$media&limit=10")
            ?: return null to false
        val results = try { JSONObject(json).optJSONArray("results") } catch (e: Exception) { null }
            ?: return null to true
        var best: String? = null; var bestScore = -1
        for (i in 0 until results.length()) {
            val m = results.optJSONObject(i) ?: continue
            val name = m.optString("trackName").ifBlank { m.optString("collectionName") }
            val art = m.optString("artworkUrl100").takeIf { it.startsWith("http") } ?: continue
            var score = titleScore(title, name)
            val y = Regex("(19|20)\\d{2}").find(m.optString("releaseDate"))?.value?.toIntOrNull()
            if (year != null && y != null) score += if (year == y) 50 else -25
            if (score > bestScore) { bestScore = score; best = art.replace("100x100", "600x900") }
        }
        return (if (bestScore >= 60) best else null) to true
    }

    /** Wikipedia page image for films/shows not in the catalogs. */
    private fun wikipediaPoster(title: String, type: String): Pair<String?, Boolean> {
        val suffix = if (type == "series") " TV series" else " film"
        val q = URLEncoder.encode(title + suffix, "UTF-8")
        val json = httpGetText("https://en.wikipedia.org/w/api.php?action=query&generator=search" +
            "&gsrsearch=$q&gsrlimit=5&prop=pageimages&piprop=original&format=json")
            ?: return null to false
        val pages = try { JSONObject(json).optJSONObject("query")?.optJSONObject("pages") }
            catch (e: Exception) { null } ?: return null to true
        var best: String? = null; var bestScore = -1
        val keys = pages.keys()
        while (keys.hasNext()) {
            val pg = pages.optJSONObject(keys.next()) ?: continue
            val src = pg.optJSONObject("original")?.optString("source")
                ?.takeIf { it.startsWith("http") } ?: continue
            val score = titleScore(title, pg.optString("title"))
            if (score > bestScore) { bestScore = score; best = src }
        }
        return (if (bestScore >= 60) best else null) to true
    }

    fun normalize(s: String): String = s.lowercase()
        // Unicode letters/numbers, not just a-z: Arabic (and other
        // non-Latin) titles used to normalize to "" and collide.
        .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
        .replace(Regex("\\b(the|a|an)\\b"), " ")
        .replace(Regex("\\s+"), " ").trim()

    private fun titleScore(want: String, got: String): Int {
        val a = normalize(want); val b = normalize(got)
        if (a.isEmpty() || b.isEmpty()) return 0
        if (a == b) return 100
        if (b.startsWith(a) || a.startsWith(b)) return 80
        val aw = a.split(" ").toSet(); val bw = b.split(" ").toSet()
        val overlap = aw.intersect(bw).size
        return if (overlap == 0) 0 else (overlap * 100) / maxOf(aw.size, bw.size)
    }

    private fun isOnline(ctx: Context): Boolean {
        return try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (e: Exception) {
            false
        }
    }

    private fun httpGetText(url: String): String? =
        httpGetBytes(url)?.toString(Charsets.UTF_8)

    private fun httpGetBytes(url: String): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 6000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "SeBPlayer/2.0 (Android)")
            }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > 2_000_000) return null // cap: posters/meta are small; x concurrency in RAM
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } catch (e: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}

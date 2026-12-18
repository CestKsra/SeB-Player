package com.ksra.sebplayer

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

data class VideoItem(
    val id: Long,
    val uri: Uri,
    val name: String,
    val folder: String,
    val path: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val dateAdded: Long,
    val show: String? = null,
    val season: Int? = null,
    val episode: Int? = null
) {
    val title: String by lazy { cleanTitle(name) }
    val year: Int? by lazy { extractYear(name) }
    val isEpisode: Boolean get() = show != null
}

private val releaseTags = Regex(
    "(?i)\\b(yify|yts(\\.mx|\\.am|\\.lt|\\.ag)?|rarbg|ettv|eztv|galaxyrg|galaxytv|galaxy|psa|ion10|tigole|etrg|fgt|cmrg|ntg|qxr|vyndros|axxo|evo|shaanig|pahe|amzn|dsnp|hmax|atvp|atmos|truehd|hdts|hdcam|camrip|dvdscr|"
        + "m?1080p|m?720p|m?480p|2160p|4k|uhd|bluray|blu-ray|brrip|bdrip|web[- ]?dl|webrip|web|hdrip|dvdrip|"
        + "hdtv|x264|x265|h264|h265|hevc|avc|aac|ac3|eac3|ddp?|dts|mp3|opus|flac|10bits?|8bits?|hdr10\\+?|hdr|dolby|proper|repack|extended|"
        + "unrated|remastered|internal|limited|multi|dual|subbed|dubbed)\\b"
)

// Strong release markers: everything from the first one onward is
// release junk, never part of the title (AAC5.1, 10bits, -Rapta...).
private val strongTag = Regex(
    "(?i)^(m?2160p|m?1080p|m?720p|m?480p|360p|4k|uhd|bluray|blu|brrip|bdrip|webrip|web|hdrip|dvdrip|hdtv|"
        + "x264|x265|h264|h265|hevc|avc|10bits?|8bits?|hdr10\\+?|hdr|web-dl|webdl|blu-ray|dts-hd|"
        + "aac|ac3|eac3|ddp?|dts|truehd|atmos|opus|flac|mp3|"
        + "yify|yts|rarbg|ettv|eztv|galaxyrg|psa|ion10|tigole|qxr|vyndros|pahe|mkvcage|ganool|shaanig|fgt|cmrg|ntg|axxo|evo|bokutox|"
        + "s\\d{1,2}e\\d{1,3}|\\d{1,2}x\\d{2,3})$"
)
private val yearToken = Regex("^(19|20)\\d{2}$")

fun extractYear(name: String): Int? {
    val base = name.substringBeforeLast('.')
    Regex("\\b(19\\d{2}|20\\d{2})\\b").findAll(base)
        .lastOrNull()?.value?.toIntOrNull()?.let { return it }
    // Mangled years in release names: "Scarface 198h3" -> 1983, "201x9" -> 2019.
    Regex("\\b((?:19|20)\\d)[a-zA-Z](\\d)\\b").find(base)?.let {
        return (it.groupValues[1] + it.groupValues[2]).toIntOrNull()
    }
    return null
}

/**
 * "Backrooms.2026.1080p.WEBRip.AAC5.1.10bits.x265-Rapta.mkv" -> "Backrooms",
 * "Prisoners.2013.YIFY.mp4" -> "Prisoners", "Dune 2021 -[YTS MX]" -> "Dune".
 *
 * Strategy: cut the name at the first release marker (year, resolution,
 * source, codec, audio config like AAC5.1, 10bits, SxxE) — everything
 * after it is release junk including the -Group suffix. A year that is
 * part of the title itself ("1917.2019...", "2001 A Space Odyssey 1968",
 * "Blade Runner 2049 2017") is kept.
 */
fun cleanTitle(name: String): String {
    var s = name.substringBeforeLast('.')
    if (s.trim().matches(Regex("\\d+"))) return s.trim()
    // Drop bracketed groups entirely: [YTS MX], (1080p), {RARBG} ...
    s = s.replace(Regex("\\[[^\\]]*\\]"), " ")
    s = s.replace(Regex("\\([^)]*\\)"), " ")
    s = s.replace(Regex("\\{[^}]*\\}"), " ")
    // Audio channel configs first, while the dots are still there:
    // AAC5.1 / DD5.1 / DDP5.1 / DTS-HD.MA.5.1 / TrueHD.7.1 -> gone.
    s = s.replace(Regex("(?i)\\b(aac|ddp?|eac3|ac3|dts(?:[- .]hd)?(?:[- .]ma)?|truehd|atmos|opus|flac)[ ._-]*\\d[ .]\\d\\b"), " ")
    s = s.replace(Regex("[._]+"), " ")
    // Split codec spellings: H 265 / x 264 / 10 bits -> one marker token.
    s = s.replace(Regex("(?i)\\b[hx]\\s(264|265)\\b"), " x$1 ")
    s = s.replace(Regex("(?i)\\b(8|10)\\sbits?\\b"), " $1bit ")
    s = s.replace(Regex("\\b(?:19|20)\\d[a-zA-Z]\\d\\b"), " ") // mangled years
    val tokens = s.split(Regex("\\s+")).filter { it.isNotBlank() }
    var cut = tokens.size
    for (i in tokens.indices) {
        val raw = tokens[i]
        val tok = raw.trim('-', '–', '—', ':', ',', '(', ')')
        val lower = tok.lowercase()
        val isYear = yearToken.matches(tok)
        val isStrong = strongTag.matches(lower) ||
            // Codec glued to release group: x265-Rapta, H.265 already split
            Regex("(?i)^(x26[45]|h26[45]|hevc)-.+").matches(tok) ||
            // Channel config that survived as one token: AAC51, 5.1 split to 5 1
            Regex("(?i)^(aac|ddp?|eac3|ac3)\\d\\d$").matches(tok)
        if (!isYear && !isStrong) continue
        if (i == 0) continue // leading year/tag is the title itself ("1917")
        if (isYear) {
            // "Blade Runner 2049 2017": a year followed by another year
            // is part of the title; cut at the second one.
            val next = tokens.getOrNull(i + 1)?.trim('-', ':', ',')
            if (next != null && yearToken.matches(next)) continue
            // Year with only title words after it and no release tags
            // anywhere after: still the release year ("Dune 2021").
            cut = i; break
        }
        cut = i; break
    }
    var title = tokens.take(cut).joinToString(" ")
    // Fallback cleanup for names with no strong marker (weak tags,
    // trailing group junk) — same rules as before.
    title = releaseTags.replace(title, " ")
    title = title.replace(Regex("(?i)\\s+(?=[a-z0-9]*\\d)(?=[a-z0-9]*[a-z])[a-z0-9]{4,}\\s*$"), "")
    title = title.replace(Regex("\\s[-–—]\\s"), " ")
    title = title.replace(Regex("[\\s\\-–—:]+$"), "")
    title = title.replace(Regex("^[-–—:\\s]+"), "")
    title = title.replace(Regex("\\s+"), " ").trim()
    return title.ifBlank { name.substringBeforeLast('.') }
}

private fun cleanShow(raw: String): String =
    cleanTitle(raw + ".mkv").ifBlank { "Unknown Show" }

// Compiled once: parseEpisode runs per MediaStore row, and Regex()
// construction per row was a measurable slice of scan time on weak SoCs.
private val epSxxE = Regex("(?i)^(.*?)[ ._-]*S(\\d{1,2})[ ._-]*E(\\d{1,3})")
private val epNxN = Regex("(?i)^(.*?)[ ._-]+(\\d{1,2})x(\\d{2,3})\\b")
private val epSeason = Regex("(?i)season[ ._-]*(\\d{1,2})")
private val epNum = Regex("(?i)(?:^|[ ._-])(?:EP?|episode)[ ._-]*(\\d{1,3})\\b")
private val epLeadNum = Regex("(?i)^(\\d{1,3})[ ._-]")

fun parseEpisode(name: String, path: String): Triple<String, Int, Int>? {
    val base = name.substringBeforeLast('.')
    epSxxE.find(base)?.let {
        return Triple(cleanShow(it.groupValues[1]), it.groupValues[2].toInt(), it.groupValues[3].toInt())
    }
    epNxN.find(base)?.let {
        return Triple(cleanShow(it.groupValues[1]), it.groupValues[2].toInt(), it.groupValues[3].toInt())
    }
    val seasonInPath = epSeason.find(path)
    if (seasonInPath != null) {
        val ep = epNum.find(base) ?: epLeadNum.find(base)
        if (ep != null) {
            val parts = path.trim('/').split('/').filter { it.isNotBlank() }
            val idx = parts.indexOfFirst { epSeason.containsMatchIn(it) }
            val showRaw = parts.getOrNull(idx - 1) ?: cleanShow(base)
            return Triple(cleanShow(showRaw), seasonInPath.groupValues[1].toInt(), ep.groupValues[1].toInt())
        }
    }
    return null
}

/**
 * Every video MediaStore exposes to the app, newest first — deliberately
 * UNFILTERED. No selection clause and no post-filtering: screen recordings,
 * camera/chat clips, very short clips, zero/unknown duration or size, and
 * videos in folders the user excluded from the Library all come back.
 * [classify] and the hide-short / excluded-folders settings are
 * presentation rules for the Library/Media sections only; they must never
 * gate this scan or the Folders tab (see [folderGroups]). Documents are a
 * separate scan (scanDocuments in Documents.kt) and are not mixed in here.
 *
 * The only rows dropped are exact duplicate ids (some OEM MediaStore
 * providers repeat a row across volumes). A missing DISPLAY_NAME no longer
 * drops the video; it falls back to the file name, then "Video <id>".
 * [VideoItem.path] is always the containing directory (RELATIVE_PATH on
 * API 29+, parent of DATA before that), so grouping by it groups by folder
 * on every Android version.
 */
/**
 * Scan coordination (v2.6.9 hang fix). Previously every trigger
 * (cold open, observer, vault return, Arcade) ran a full uncached
 * cursor walk + per-row File.exists() stat + regex compiles +
 * retriever probes, and cancelling the coroutine did not stop the
 * blocking loop, so rescans stacked on the IO pool and the app
 * "hung on scanning". Now: single-flight, 15s throttle unless
 * [markLibraryDirty]/force, persisted index reused when the cheap
 * MediaStore fingerprint is unchanged, unchanged rows reused
 * object-for-object, cooperative cancellation + progress every
 * chunk. Callers must still call from IO (or [scanVideosAsync]).
 */
object LibraryIndex {
    @Volatile var dirty: Boolean = true
    @Volatile internal var cached: List<VideoItem>? = null
    @Volatile internal var cachedAtMs: Long = 0L
    @Volatile internal var fingerprint: Long = 0L
    // ReentrantLock (not synchronized): contenders tryLock with a
    // short timeout and COALESCE onto the running scan instead of
    // queueing blocked IO threads behind it. If MediaProvider
    // itself hangs (thumbnail/codec storm), a synchronized queue
    // grows unbounded — every observer/resume/vault trigger parks
    // another IO thread until the 64-thread pool is exhausted and
    // all app IO (picker results included) stalls.
    internal val lock = java.util.concurrent.locks.ReentrantLock()
    @Volatile internal var scanStartedAtMs: Long = 0L
    // id -> (size, dateModified) of the cached/persisted row, for
    // incremental reuse without re-parsing unchanged videos.
    internal var rowStamps: Map<Long, Pair<Long, Long>> = emptyMap()
    fun markDirty() { dirty = true }
    /** Last completed scan, if any (instant paint while rescanning). */
    fun peek(): List<VideoItem>? = cached
}

/**
 * Process-wide bound on MediaProvider thumbnail IPC +
 * MediaMetadataRetriever probes. loadThumbnail() is a synchronous
 * binder call into MediaProvider, which generates the thumbnail
 * with a codec in the media process; screenshot save and the
 * system photo picker need the same MediaProvider binder pool.
 * Firing one loadThumbnail per visible card with no bound (the
 * Vault library picker did exactly this) saturates that pool and
 * the WHOLE device's media system hangs — no screenshots, no
 * photo picking in any app — until the queued generations drain.
 * Every thumbnail/probe path must go through this gate: at most
 * [MAX_CONCURRENT] in flight, ever, app-wide. Blocking semaphore
 * for IO-thread callers; [tryRun] skips instead of queueing.
 */
object MediaGate {
    const val MAX_CONCURRENT = 2
    private val sem = java.util.concurrent.Semaphore(MAX_CONCURRENT, true)
    /** Run [block] holding a permit; waits (fair) if saturated.
     *  Only for bounded, user-visible loads. IO threads only. */
    fun <T> run(block: () -> T): T {
        sem.acquire()
        try { return block() } finally { sem.release() }
    }
    /** Run [block] only if a permit is free within [waitMs];
     *  null = skipped (background probes must never queue). */
    fun <T> tryRun(waitMs: Long = 0L, block: () -> T): T? {
        val got = if (waitMs <= 0L) sem.tryAcquire()
            else sem.tryAcquire(waitMs,
                java.util.concurrent.TimeUnit.MILLISECONDS)
        if (!got) return null
        try { return block() } finally { sem.release() }
    }
    val inFlight: Int get() = MAX_CONCURRENT - sem.availablePermits()
}

private const val SCAN_THROTTLE_MS = 15_000L
private const val SCAN_CHUNK = 200
private const val SCAN_MAX_ROWS = 50_000

private fun indexFile(context: Context) =
    java.io.File(context.filesDir, "library_index.json")

/** Per-row fingerprint mix (splitmix64 finalizer). XOR-accumulated
 *  so the fingerprint is order-independent and can be re-derived
 *  from the scan's own stamps — a forced scan then needs no second
 *  full MediaStore query just to store a fingerprint. */
private fun rowFingerprint(id: Long, size: Long, modified: Long): Long {
    var h = id * -7046029254386353131L xor
        (size * -4658895280553007687L) xor
        (modified * -7723592293110705685L)
    h = (h xor (h ushr 30)) * -4658895280553007687L
    h = (h xor (h ushr 27)) * -7723592293110705685L
    return h xor (h ushr 31)
}

private fun fingerprintOf(stamps: Map<Long, Pair<Long, Long>>): Long {
    var h = 1469598103934665603L xor stamps.size.toLong()
    for ((id, st) in stamps) h = h xor rowFingerprint(id, st.first, st.second)
    return if (h == 0L) 1L else h
}

/** Cheap change detector: one pass over 3 long columns, no stats,
 *  no regex, no probes. Any add/remove/resize/modify flips it.
 *  Returns 0 when cancelled (caller treats 0 as "unknown"). */
private fun mediaFingerprint(context: Context,
                             isCancelled: () -> Boolean,
                             onCount: ((Int) -> Unit)? = null): Long {
    var h = 1469598103934665603L
    val proj = arrayOf(MediaStore.Video.Media._ID,
        MediaStore.Video.Media.SIZE,
        MediaStore.Video.Media.DATE_MODIFIED)
    var n = 0
    var cancelled = false
    context.contentResolver.query(
        MediaStore.Video.Media.EXTERNAL_CONTENT_URI, proj,
        null, null, null)?.use { c ->
        while (c.moveToNext() && n < SCAN_MAX_ROWS) {
            if (n % 1000 == 999) {
                onCount?.invoke(n)
                if (LibraryScan.awaitIfPaused(isCancelled)) {
                    cancelled = true; break
                }
            }
            h = h xor rowFingerprint(c.getLong(0), c.getLong(1), c.getLong(2))
            n++
        }
    }
    if (cancelled) return 0L
    h = h xor n.toLong()
    return if (h == 0L) 1L else h
}

private fun loadPersistedIndex(context: Context): List<VideoItem>? =
    runCatching {
        val f = indexFile(context)
        if (!f.isFile || f.length() !in 1..8_000_000L) return null
        val root = org.json.JSONObject(f.readText())
        if (root.optInt("v") != 1) return null
        LibraryIndex.fingerprint = root.optLong("fp")
        val arr = root.optJSONArray("items") ?: return null
        val stamps = HashMap<Long, Pair<Long, Long>>(arr.length())
        val out = ArrayList<VideoItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optLong("id"); if (id == 0L) continue
            val size = o.optLong("size")
            stamps[id] = size to o.optLong("mod")
            out.add(VideoItem(
                id = id,
                uri = ContentUris.withAppendedId(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id),
                name = o.optString("name"), folder = o.optString("folder"),
                path = o.optString("path"),
                durationMs = o.optLong("dur"), sizeBytes = size,
                dateAdded = o.optLong("added"),
                show = o.optString("show").ifBlank { null },
                season = o.optInt("season", -1).takeIf { it >= 0 },
                episode = o.optInt("episode", -1).takeIf { it >= 0 }))
        }
        LibraryIndex.rowStamps = stamps
        out
    }.getOrNull()

private fun persistIndex(context: Context, items: List<VideoItem>,
                         stamps: Map<Long, Pair<Long, Long>>, fp: Long) {
    if (items.size > 20_000) return // index file stays small on weak storage
    runCatching {
        val arr = org.json.JSONArray()
        for (v in items) arr.put(org.json.JSONObject().apply {
            put("id", v.id); put("name", v.name); put("folder", v.folder)
            put("path", v.path); put("dur", v.durationMs)
            put("size", v.sizeBytes); put("added", v.dateAdded)
            put("mod", stamps[v.id]?.second ?: 0L)
            put("show", v.show ?: ""); put("season", v.season ?: -1)
            put("episode", v.episode ?: -1)
        })
        val root = org.json.JSONObject().apply {
            put("v", 1); put("fp", fp); put("items", arr) }
        val dest = indexFile(context)
        val tmp = java.io.File(dest.absolutePath + ".tmp")
        tmp.writeText(root.toString())
        if (!tmp.renameTo(dest)) { tmp.copyTo(dest, overwrite = true); tmp.delete() }
    }
}

fun scanVideos(context: Context): List<VideoItem> =
    scanVideos(context, force = false, onProgress = null) { false }

/**
 * @param force bypass throttle + fingerprint (manual Scan now);
 *   unchanged rows are still reused, so it stays cheap.
 * @param onProgress (rowsDone, totalOrNull) per chunk, on the
 *   calling (IO) thread — hop to Main before touching UI state.
 * @param isCancelled polled per chunk and before each retriever
 *   probe; when true the scan aborts and returns the previous
 *   cached list (never a half-built one).
 */
fun scanVideos(context: Context, force: Boolean,
               onProgress: ((Int, Int?) -> Unit)?,
               isCancelled: () -> Boolean): List<VideoItem> {
    val now = System.currentTimeMillis()
    LibraryIndex.cached?.let {
        if (!force && !LibraryIndex.dirty &&
            now - LibraryIndex.cachedAtMs < SCAN_THROTTLE_MS) return it
    }
    // Watchdog: a scan running >60s means MediaProvider/mediaserver
    // is wedged. Never queue behind it — serve the cached list and
    // leave dirty set so a later trigger retries once it recovers.
    val started = LibraryIndex.scanStartedAtMs
    if (started != 0L && now - started > 60_000L)
        LibraryIndex.cached?.let { return it }
    // Single-flight WITH COALESCING: concurrent triggers do not
    // queue blocked IO threads behind the running scan (that pileup
    // is what exhausted the IO pool during media hangs). A short
    // wait covers the cold-start race; after that, serve cache.
    val locked = try {
        LibraryIndex.lock.tryLock(2_500L,
            java.util.concurrent.TimeUnit.MILLISECONDS)
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt(); false
    }
    if (!locked) return LibraryIndex.cached ?: emptyList()
    var toPersist: Triple<List<VideoItem>,
        Map<Long, Pair<Long, Long>>, Long>? = null
    // VLC-style scan notification session (LibraryScan). Begun
    // lazily: only when a full scan actually runs, or the cheap
    // fingerprint walk turns out slow (>1.2s). Throttled and
    // fingerprint-unchanged scans never notify.
    var scanSession = false
    var scanCancelled = false
    var scanVideosFound = 0
    var scanNewCount = 0
    var fullScanRan = false
    var scanThrew = false
    val callerCancelled = isCancelled
    val isCancelled2: () -> Boolean =
        { callerCancelled() || LibraryScan.cancelled }
    try {
        val t0 = System.currentTimeMillis()
        LibraryIndex.cached?.let {
            if (!force && !LibraryIndex.dirty &&
                t0 - LibraryIndex.cachedAtMs < SCAN_THROTTLE_MS) return it
        }
        LibraryScan.resetFlags()
        if (isCancelled2()) return LibraryIndex.cached ?: emptyList()
        LibraryIndex.scanStartedAtMs = t0
        // Cold start: load the persisted index first so its stored
        // fingerprint can short-circuit the full walk entirely.
        val persisted = if (LibraryIndex.cached == null)
            loadPersistedIndex(context) else null
        // Forced scan: skip the fingerprint query (a second full
        // MediaStore walk); the fingerprint is re-derived from the
        // scan's own stamps below.
        val fp = if (force) 0L else
            runCatching { mediaFingerprint(context, isCancelled2) { n ->
                if (!scanSession &&
                    System.currentTimeMillis() - t0 > 1_200L)
                    scanSession = LibraryScan.begin(context)
                if (scanSession) LibraryScan.progress(context, n, null,
                    phaseNow = Settings.tr("Checking for changes…",
                        "بنشوف إيه الجديد…"))
            } }.getOrDefault(0L)
        if (!force && fp != 0L && fp == LibraryIndex.fingerprint) {
            (LibraryIndex.cached ?: persisted)?.let {
                LibraryIndex.cached = it
                LibraryIndex.cachedAtMs = System.currentTimeMillis()
                LibraryIndex.dirty = false
                return it
            }
        }
        if (isCancelled2()) {
            scanCancelled = true
            return LibraryIndex.cached ?: emptyList()
        }
        // Fingerprint changed: persisted rows still seed incremental
        // reuse for the rows that did not change.
        if (LibraryIndex.cached == null && persisted != null)
            LibraryIndex.cached = persisted
        val previous = LibraryIndex.cached
            ?.associateBy { it.id } ?: emptyMap()
        val prevStamps = LibraryIndex.rowStamps
        if (!scanSession) scanSession = LibraryScan.begin(context)
        fullScanRan = true
        val result = scanVideosFull(context, previous, prevStamps,
            onProgress, isCancelled2,
            onDetail = { d, t, folder, file ->
                if (scanSession) LibraryScan.progress(
                    context, d, t, folder, file, phaseNow = "")
            })
            ?: run {
                scanCancelled = true
                return LibraryIndex.cached ?: emptyList() // cancelled
            }
        scanVideosFound = result.first.size
        scanNewCount = result.first.count { it.id !in previous }
        val newFp = if (fp != 0L) fp else fingerprintOf(result.second)
        val changed = newFp != LibraryIndex.fingerprint ||
            persisted == null && LibraryIndex.cachedAtMs == 0L
        LibraryIndex.cached = result.first
        LibraryIndex.rowStamps = result.second
        LibraryIndex.fingerprint = newFp
        LibraryIndex.cachedAtMs = System.currentTimeMillis()
        LibraryIndex.dirty = false
        if (changed) toPersist = Triple(result.first, result.second, newFp)
        return result.first
    } catch (e: Throwable) {
        scanThrew = true; throw e
    } finally {
        LibraryIndex.scanStartedAtMs = 0L
        LibraryIndex.lock.unlock()
        if (scanSession && fullScanRan && !scanCancelled)
            LibraryScan.progress(context,
            LibraryScan.done, LibraryScan.total.takeIf { it > 0 },
            phaseNow = Settings.tr("Saving library…",
                "بنحفظ المكتبة…"), force = true)
        // JSON build + file write AFTER releasing the scan lock:
        // it used to extend every scan's lock hold (and every
        // coalesced waiter's wait) by the full index serialization.
        toPersist?.let { (items, stamps, fp) ->
            persistIndex(context, items, stamps, fp) }
        if (scanSession) LibraryScan.finish(context,
            wasCancelled = scanCancelled ||
                (fullScanRan && LibraryScan.cancelled),
            videos = scanVideosFound, newCount = scanNewCount,
            silent = scanThrew || (!fullScanRan && !scanCancelled))
    }
}

/** IO-dispatcher scan with coroutine cancellation wired in.
 *  Preferred entry point; [onProgress] is invoked on IO. */
suspend fun scanVideosAsync(
    context: Context, force: Boolean = false,
    onProgress: ((Int, Int?) -> Unit)? = null
): List<VideoItem> = kotlinx.coroutines.withContext(
    kotlinx.coroutines.Dispatchers.IO) {
    val job = kotlinx.coroutines.currentCoroutineContext()[
        kotlinx.coroutines.Job]
    scanVideos(context.applicationContext, force, onProgress) {
        job?.isActive == false
    }
}

/** Full cursor walk. Null = cancelled mid-scan (caller keeps the
 *  previous list). Unchanged rows (id+size+dateModified) reuse the
 *  previous VideoItem, skipping episode parsing entirely. */
private fun scanVideosFull(
    context: Context,
    previous: Map<Long, VideoItem>,
    prevStamps: Map<Long, Pair<Long, Long>>,
    onProgress: ((Int, Int?) -> Unit)?,
    isCancelled: () -> Boolean,
    onDetail: ((Int, Int?, String, String) -> Unit)? = null
): Pair<List<VideoItem>, Map<Long, Pair<Long, Long>>>? {
    val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val pathCol = if (Build.VERSION.SDK_INT >= 29) MediaStore.Video.Media.RELATIVE_PATH else MediaStore.Video.Media.DATA
    val projection = if (Build.VERSION.SDK_INT >= 29) arrayOf(
        MediaStore.Video.Media._ID,
        MediaStore.Video.Media.DISPLAY_NAME,
        MediaStore.Video.Media.DURATION,
        MediaStore.Video.Media.SIZE,
        MediaStore.Video.Media.DATE_ADDED,
        MediaStore.Video.Media.DATE_MODIFIED,
        MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
        MediaStore.Video.Media.DATA,
        pathCol
    ) else arrayOf(
        MediaStore.Video.Media._ID,
        MediaStore.Video.Media.DISPLAY_NAME,
        MediaStore.Video.Media.DURATION,
        MediaStore.Video.Media.SIZE,
        MediaStore.Video.Media.DATE_ADDED,
        MediaStore.Video.Media.DATE_MODIFIED,
        pathCol
    )
    val out = mutableListOf<VideoItem>()
    val stamps = HashMap<Long, Pair<Long, Long>>()
    val seenIds = HashSet<Long>()
    var cancelled = false
    context.contentResolver.query(collection, projection, null, null,
        MediaStore.Video.Media.DATE_ADDED + " DESC")?.use { c ->
        val total = runCatching { c.count }.getOrNull()
        val idI = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
        val nameI = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
        val durI = c.getColumnIndex(MediaStore.Video.Media.DURATION)
        val sizeI = c.getColumnIndex(MediaStore.Video.Media.SIZE)
        val dateI = c.getColumnIndex(MediaStore.Video.Media.DATE_ADDED)
        val modI = c.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED)
        val bucketI = if (Build.VERSION.SDK_INT >= 29) c.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME) else -1
        val pathI = c.getColumnIndex(pathCol)
        val dataI = c.getColumnIndex(MediaStore.Video.Media.DATA)
        val durCache = context.getSharedPreferences(
            "seb_durations", Context.MODE_PRIVATE)
        // One bulk read instead of a prefs lookup per duration-0 row.
        @Suppress("UNCHECKED_CAST")
        val durKnown = (durCache.all as Map<String, Any?>)
            .mapValues { (it.value as? Long) ?: 0L }
        val durEdits = HashMap<String, Long>()
        // Native retriever probing is capped per scan, time-boxed,
        // and failures are cached: probing every duration-0 MKV
        // (HEVC 10-bit on a weak SoC) on every scan could
        // native-crash Home, and a failure used to retry forever.
        var probesLeft = if (SafeMode.active) 0 else 2
        val probeDeadline = System.currentTimeMillis() + 3_000L
        val filesRoot = context.filesDir.absolutePath
        val cacheRoot = context.cacheDir.absolutePath
        var row = 0
        var curFolder = ""
        var curFile = ""
        while (c.moveToNext()) {
            if (++row % SCAN_CHUNK == 0) {
                // Pause parks HERE, between chunks — never while
                // holding a MediaStore call.
                if (LibraryScan.awaitIfPaused(isCancelled)) {
                    cancelled = true; break
                }
                onProgress?.invoke(row, total)
                onDetail?.invoke(row, total, curFolder, curFile)
                Thread.yield()
            }
            if (row > SCAN_MAX_ROWS) break
            val id = c.getLong(idI)
            if (!seenIds.add(id)) continue
            val sizeBytes = if (sizeI >= 0) c.getLong(sizeI) else 0L
            val modified = if (modI >= 0) c.getLong(modI) else 0L
            stamps[id] = sizeBytes to modified
            // Incremental: unchanged row -> reuse, no parsing/stats.
            val prev = previous[id]
            if (prev != null && prevStamps[id] == (sizeBytes to modified) &&
                prev.durationMs > 0) {
                curFolder = prev.folder; curFile = prev.name
                out.add(prev); continue
            }
            val rawPath = if (pathI >= 0) c.getString(pathI) ?: "" else ""
            // Containing directory on both path flavours (see KDoc).
            val path = if (Build.VERSION.SDK_INT >= 29) rawPath
                else rawPath.substringBeforeLast('/', "")
            val name: String = c.getString(nameI)?.takeIf { it.isNotBlank() }
                ?: (if (Build.VERSION.SDK_INT < 29)
                    rawPath.substringAfterLast('/').takeIf { it.isNotBlank() } else null)
                ?: "Video $id"
            val folder = (if (bucketI >= 0) c.getString(bucketI) else null)
                ?.takeIf { it.isNotBlank() }
                ?: path.trim('/').substringAfterLast('/').ifBlank { "Videos" }
            curFolder = path.trim('/').ifBlank { folder }
            curFile = name
            // VAULT/STALE EXCLUSION (v2.5.7): a file moved into the
            // Vault leaves a stale MediaStore row pointing at the old
            // Download path. Never list vault/private paths. The
            // exists() stat is now limited to Download-folder rows
            // (the vault-move source): stat-ing every row on FUSE/SD
            // was a primary scan hang, and a stale row elsewhere is
            // harmless (player reports it missing).
            val dataPath = if (dataI >= 0) c.getString(dataI) ?: "" else ""
            if (dataPath.contains("/vault/", true) ||
                path.contains("/vault/", true) ||
                dataPath.contains("vault_play", true) ||
                path.contains("/.nomedia", true) ||
                dataPath.startsWith(filesRoot) ||
                dataPath.startsWith(cacheRoot)) continue
            if (dataPath.isNotBlank() &&
                (path.contains("download", true) ||
                    dataPath.contains("/Download", true)) &&
                !java.io.File(dataPath).exists() &&
                (android.os.Build.VERSION.SDK_INT < 30 ||
                    android.os.Environment.isExternalStorageManager())) continue
            val ep = parseEpisode(name, path)
            var durMs = if (durI >= 0) c.getLong(durI) else 0L
            if (durMs <= 0) {
                // MKV rows often carry duration 0 -> "--:--" cards.
                // Backfill once via retriever, cached by id+size.
                val key = "$id:$sizeBytes"
                durMs = durKnown[key] ?: 0L
                if (durMs < 0) durMs = 0L // cached failure: never re-probe
                else if (durMs <= 0 && probesLeft > 0 &&
                    !isCancelled() &&
                    System.currentTimeMillis() < probeDeadline) {
                    probesLeft--
                    // Through MediaGate, and only if a permit is
                    // free right now: a duration backfill must never
                    // queue behind (or add to) a thumbnail storm in
                    // MediaProvider/mediaserver. Skipped = retried on
                    // a later scan, no failure cached.
                    val probed = MediaGate.tryRun {
                        runCatching {
                            val r = android.media.MediaMetadataRetriever()
                            try {
                                r.setDataSource(context,
                                    ContentUris.withAppendedId(collection, id))
                                r.extractMetadata(android.media
                                    .MediaMetadataRetriever
                                    .METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                            } finally { runCatching { r.release() } }
                        }.getOrDefault(0L)
                    }
                    if (probed != null) {
                        durMs = probed
                        durEdits[key] = if (durMs > 0) durMs else -1L
                    }
                }
            }
            out.add(VideoItem(
                id = id,
                uri = ContentUris.withAppendedId(collection, id),
                name = name, folder = folder, path = path,
                durationMs = durMs,
                sizeBytes = sizeBytes,
                dateAdded = if (dateI >= 0) c.getLong(dateI) else 0L,
                show = ep?.first, season = ep?.second, episode = ep?.third
            ))
        }
        if (durEdits.isNotEmpty()) {
            // Bound the duration cache: one key per id:size ever
            // probed grew without limit (and durCache.all above
            // loads the whole map into RAM every scan).
            if (durKnown.size > 4_000) durCache.edit().clear().apply()
            val e = durCache.edit()
            for ((k, v) in durEdits) e.putLong(k, v)
            e.apply()
        }
        if (!cancelled) {
            onProgress?.invoke(row, total)
            onDetail?.invoke(row, total, curFolder, curFile)
        }
    }
    return if (cancelled) null else out to stamps
}

/**
 * Folders-tab data: group the RAW [scanVideos] result by containing folder.
 * Nothing is hidden here — classification, hide-short and excluded-folder
 * settings do not apply, so screen recordings, short clips and excluded
 * folders all appear. The only filter is the user's own [query] search
 * (title, file name, show, folder or path). Keys are the folder path
 * (falling back to the folder name), matching the existing FolderList /
 * FolderDetail contract; input order is preserved unless [order] is given.
 *
 * Integration: `val folders = remember(videos, query) { folderGroups(videos, query) }`
 * — note `videos` (raw scan), never the Library-filtered list.
 */
fun folderGroups(
    videos: List<VideoItem>,
    query: String = "",
    order: Comparator<VideoItem>? = null
): Map<String, List<VideoItem>> {
    val q = query.trim()
    val visible = if (q.isBlank()) videos else videos.filter {
        // Cheap raw fields first; title (lazy regex clean) last.
        it.name.contains(q, true) || it.folder.contains(q, true) ||
            it.path.contains(q, true) ||
            (it.show?.contains(q, true) == true) ||
            it.title.contains(q, true)
    }
    val grouped = visible.groupBy { it.path.ifBlank { it.folder } }
    return if (order == null) grouped
        else grouped.mapValues { (_, vids) -> vids.sortedWith(order) }
}

fun fmtDuration(ms: Long): String {
    if (ms <= 0) return "--:--"
    val s = ms / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

fun fmtSize(bytes: Long): String = when {
    bytes <= 0 -> "—" // unknown, never a fake "0 KB" badge
    bytes >= 1_073_741_824 -> "%.1f GB".format(bytes / 1_073_741_824.0)
    bytes >= 1_048_576 -> "%.0f MB".format(bytes / 1_048_576.0)
    else -> "%.0f KB".format(bytes / 1024.0)
}

/** Quality/codec badges parsed from the release name, e.g.
 *  ["1080p", "HDR", "x265"]. Empty when the name says nothing —
 *  never guess a badge the file does not claim. */
fun VideoItem.mediaBadges(): List<String> {
    val n = name.lowercase()
    val out = mutableListOf<String>()
    when {
        Regex("\\b(2160p|4k|uhd)\\b").containsMatchIn(n) -> out += "4K"
        Regex("\\b1080p\\b").containsMatchIn(n) -> out += "1080p"
        Regex("\\b720p\\b").containsMatchIn(n) -> out += "720p"
        Regex("\\b480p\\b").containsMatchIn(n) -> out += "480p"
    }
    if (Regex("\\bhdr10\\+?\\b|\\bhdr\\b").containsMatchIn(n))
        out += "HDR"
    when {
        Regex("\\b(x265|h\\.?265|hevc)\\b").containsMatchIn(n) ->
            out += "x265"
        Regex("\\b(x264|h\\.?264|avc)\\b").containsMatchIn(n) ->
            out += "x264"
    }
    return out
}

/** One honest meta line for media cards: year/episode, quality
 *  badges, duration and size — unknown parts omitted instead of
 *  "--:--" / "0 KB" placeholders. Cards in MainActivity should
 *  use this instead of joining year/fmtDuration/fmtSize raw. */
fun VideoItem.mediaMetaLine(): String = listOfNotNull(
    if (isEpisode && season != null && episode != null)
        "S%02dE%02d".format(season, episode) else null,
    year?.toString(),
    mediaBadges().joinToString(" ").ifBlank { null },
    if (durationMs > 0) fmtDuration(durationMs) else null,
    if (sizeBytes > 0) fmtSize(sizeBytes) else null,
).joinToString(" • ")


enum class Kind { Movie, Series, Video }

/**
 * Explainable on-device classification:
 *  - episode pattern (S01E02 / 1x02 / Season folder) -> Series
 *  - camera/chat/recording signals or short clips -> Video
 *  - long + movie signals (year, release tags, movie folder) -> Movie
 *  - ambiguous long files -> Video (keeps Library clean; user can move them)
 *
 * Library/Media presentation only: never use this to hide anything from
 * the Folders tab or from [scanVideos] — Folders mirrors the device as-is.
 */
fun classify(v: VideoItem, movieMinMinutes: Int): Kind {
    if (v.isEpisode) return Kind.Series
    val name = v.name.lowercase()
    val path = (v.path + "/" + v.folder).lowercase()
    val videoSignals = listOf(
        "dcim", "camera", "whatsapp", "telegram", "screenrecord", "screen record",
        "screenrecorder", "screen recording", "screen recordings", "screen_recording",
        "screenshots", "vid_", "img_", "pxl_", "mov_", "scr_",
        "recording", "snapchat", "instagram", "tiktok", "downloaded videos"
    )
    if (videoSignals.any { path.contains(it) || name.startsWith(it) }) return Kind.Video
    val minutes = v.durationMs / 60000
    if (v.durationMs <= 0) return Kind.Video // unknown duration (old Android): don't hide/force
    if (v.durationMs in 1 until 20 * 60_000L) return Kind.Video
    val movieSignals = v.year != null ||
        releaseTags.containsMatchIn(v.name) ||
        listOf("movie", "movies", "film", "films", "cinema").any { path.contains(it) }
    if (minutes >= movieMinMinutes && movieSignals) return Kind.Movie
    return Kind.Video
}


/** Folder display name: "267 (2026) [720p] [WEBRip] [YTS.BZ]" -> "267 (2026)".
 *  Keeps the year (folders have no separate year label), drops release tags. */
fun cleanFolderName(folder: String): String {
    var s = folder
    s = s.replace(Regex("\\[[^\\]]*\\]"), " ")
    s = s.replace(Regex("\\{[^}]*\\}"), " ")
    // Parenthesised groups that are not a year go too: (1080p), (WEB-DL)
    s = s.replace(Regex("\\((?!(19|20)\\d{2}\\))[^)]*\\)"), " ")
    s = s.replace(Regex("[._]+"), " ")
    // Release-group / site junk that survives generic tags, e.g.
    // "The Godfather BOKUTOX", "Scarface 198h3".
    s = s.replace(Regex("(?i)\\b(bokutox|yts\\s*mx|ettv|eztv|rarbg|galaxyrg|psa|ion10|tigole|qxr|vyndros|pahe|mkvcage|ganool|shaanig|fgt|cmrg|ntg|axxo|evo)\\b"), " ")
    s = s.replace(Regex("\\b(?:19|20)\\d[a-zA-Z]\\d\\b"), " ")
    s = releaseTags.replace(s, " ")
    // Trailing alphanumeric junk tokens (hashes/groups), keep real words
    // and roman numerals / sequel numbers.
    s = s.replace(Regex("(?i)\\s+(?=[a-z0-9]*\\d)(?=[a-z0-9]*[a-z])[a-z0-9]{4,}\\s*$"), "")
    s = s.replace(Regex("(?i)\\s+[a-z]{5,}\\s*$")) { m ->
        if (m.value.trim().lowercase() in setOf("bokutox")) "" else m.value
    }
    s = s.replace(Regex("\\s[-–—]\\s"), " ")
    s = s.replace(Regex("[\\s\\-–—:]+$"), "")
    s = s.replace(Regex("\\s+"), " ").trim()
    return s.ifBlank { folder }
}

/**
 * VLC-style scanning notification (v2.6.9 worker 17).
 *
 * One ongoing notification (id 7201, the id MainActivity's older
 * indeterminate notice already used, so this richer one simply
 * replaces it): determinate progress bar + percent, files checked
 * of total, current folder/file, Pause/Resume + Cancel actions.
 * Updates are throttled to ~2/s. A foreground service
 * (dataSync, permission already in the manifest) keeps the scan
 * alive when the user leaves the app; if Android refuses the FGS
 * start (background-start limits) the scan still runs in-process
 * with a plain notification. On finish the progress notice is
 * dismissed and ONE summary notification is posted (videos found,
 * how many new, duration); a cancelled scan says so and the
 * previous library is kept. No notification at all for throttled
 * or fingerprint-unchanged no-op scans — no spam.
 *
 * Pause is cooperative: the scan loop parks between chunks
 * (never inside a MediaStore call), so MediaProvider is never
 * held. Cancel aborts at the next chunk; a scan wedged inside
 * MediaProvider itself still relies on the existing 60s watchdog.
 */
object LibraryScan {
    const val NOTIF_ID = 7201
    const val SUMMARY_ID = 7203
    const val CHANNEL = "seb_scan"
    const val ACTION_TOGGLE = "com.ksra.sebplayer.SCAN_TOGGLE"
    const val ACTION_CANCEL = "com.ksra.sebplayer.SCAN_CANCEL"
    private const val POST_THROTTLE_MS = 500L

    @Volatile var active: Boolean = false; private set
    @Volatile var paused: Boolean = false; private set
    @Volatile var cancelled: Boolean = false; private set
    @Volatile internal var done: Int = 0
    @Volatile internal var total: Int = -1
    @Volatile internal var folder: String = ""
    @Volatile internal var file: String = ""
    @Volatile internal var phase: String = ""
    @Volatile private var lastPostMs: Long = 0L
    @Volatile private var startedMs: Long = 0L

    /** Reset per-scan flags. Called by the lock owner before any
     *  work, so a stale cancel from an earlier scan never leaks. */
    internal fun resetFlags() {
        if (!active) { paused = false; cancelled = false }
    }

    /** Begin showing the notification. False = a session is
     *  already running (nested/coalesced scan) — caller must not
     *  finish a session it did not start. */
    internal fun begin(ctx: Context): Boolean {
        if (active) return false
        active = true; paused = false; cancelled = false
        done = 0; total = -1; folder = ""; file = ""; phase = ""
        startedMs = System.currentTimeMillis(); lastPostMs = 0L
        val app = ctx.applicationContext
        runCatching {
            val nm = app.getSystemService(
                android.app.NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) nm?.createNotificationChannel(
                android.app.NotificationChannel(CHANNEL,
                    "Library scan",
                    android.app.NotificationManager.IMPORTANCE_LOW)
                    .apply { description =
                        "Progress while SeB scans your library" })
            nm?.cancel(SUMMARY_ID)
            nm?.notify(NOTIF_ID, build(app))
            lastPostMs = System.currentTimeMillis()
        }
        // NO foreground service (v2.8.1): scan runs in-process
        // on IO with its own notification. startForegroundService
        // crashed cold-open (ForegroundServiceDidNotStartInTime,
        // v54 trial) when onStartCommand was delayed past the
        // promotion window on the weak device. Removing the FGS
        // removes that crash class entirely.
        return true
    }

    internal fun progress(ctx: Context, doneNow: Int, totalNow: Int?,
                          folderNow: String = folder,
                          fileNow: String = file,
                          phaseNow: String = phase,
                          force: Boolean = false) {
        if (!active) return
        done = doneNow; total = totalNow ?: -1
        folder = folderNow; file = fileNow; phase = phaseNow
        val now = System.currentTimeMillis()
        if (!force && now - lastPostMs < POST_THROTTLE_MS) return
        lastPostMs = now
        runCatching {
            ctx.applicationContext.getSystemService(
                android.app.NotificationManager::class.java)
                ?.notify(NOTIF_ID, build(ctx.applicationContext))
        }
    }

    /** Park while paused. True = abort (cancelled by the user,
     *  the calling job, or thread interrupt). */
    internal fun awaitIfPaused(callerCancelled: () -> Boolean): Boolean {
        while (paused && !cancelled && !callerCancelled() &&
                !Thread.currentThread().isInterrupted) {
            try { Thread.sleep(150L) }
            catch (e: InterruptedException) {
                Thread.currentThread().interrupt(); return true
            }
        }
        return cancelled || callerCancelled() ||
            Thread.currentThread().isInterrupted
    }

    fun togglePause(ctx: Context) {
        if (!active) return
        paused = !paused
        progress(ctx, done, total.takeIf { it > 0 }, force = true)
    }

    fun cancel(ctx: Context) {
        if (!active) return
        cancelled = true; paused = false
        progress(ctx, done, total.takeIf { it > 0 },
            phaseNow = "Cancelling…", force = true)
    }

    /** Dismiss progress + stop the FGS. [silent] = nothing was
     *  really scanned (fingerprint unchanged): no summary.
     *  Otherwise one summary notification replaces it. */
    internal fun finish(ctx: Context, wasCancelled: Boolean,
                        videos: Int, newCount: Int,
                        silent: Boolean = false) {
        if (!active) return
        active = false; paused = false
        val app = ctx.applicationContext
        val secs = ((System.currentTimeMillis() - startedMs) / 1000)
            .coerceAtLeast(0L)
        runCatching {
            val nm = app.getSystemService(
                android.app.NotificationManager::class.java)
                ?: return
            nm.cancel(NOTIF_ID)
            if (silent) return
            val title: String; val text: String
            if (wasCancelled) {
                title = Settings.tr("Library scan cancelled",
                    "اتلغى فحص المكتبة")
                text = Settings.tr(
                    "Checked ${fmtCount(done)}" +
                        (if (total > 0) " of ${fmtCount(total)}" else "") +
                        " files — your library is unchanged.",
                    "فحصنا ${fmtCount(done)} ملف — مكتبتك زي ما هي.")
            } else {
                title = Settings.tr("Library scan complete",
                    "خلص فحص المكتبة")
                text = Settings.tr(
                    "${fmtCount(videos)} videos" +
                        (if (newCount > 0)
                            " · $newCount new" else " · nothing new") +
                        " · ${secs}s",
                    "${fmtCount(videos)} فيديو" +
                        (if (newCount > 0)
                            " · $newCount جديد" else " · مفيش جديد") +
                        " · ${secs} ثانية")
            }
            val open = android.app.PendingIntent.getActivity(app, 7213,
                android.content.Intent(app, MainActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP),
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                    android.app.PendingIntent.FLAG_IMMUTABLE)
            nm.notify(SUMMARY_ID,
                androidx.core.app.NotificationCompat.Builder(app, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_notify_sync)
                    .setContentTitle(title).setContentText(text)
                    .setStyle(androidx.core.app.NotificationCompat
                        .BigTextStyle().bigText(text))
                    .setContentIntent(open).setAutoCancel(true)
                    .setOnlyAlertOnce(true)
                    .setCategory(androidx.core.app.NotificationCompat
                        .CATEGORY_STATUS)
                    .setPriority(androidx.core.app.NotificationCompat
                        .PRIORITY_LOW)
                    .setColor(Settings.accentArgb)
                    .build())
        }
    }

    private fun fmtCount(n: Int): String =
        String.format(java.util.Locale.US, "%,d", n)

    internal fun build(ctx: Context): android.app.Notification {
        val pct = if (total > 0)
            (done * 100L / total).toInt().coerceIn(0, 100) else -1
        val title = when {
            phase == "Cancelling…" -> Settings.tr(
                "Cancelling scan…", "بنلغي الفحص…")
            paused -> Settings.tr("Scanning paused",
                "الفحص واقف مؤقتًا") +
                if (pct >= 0) " · $pct%" else ""
            pct >= 0 -> Settings.tr("Scanning library",
                "بنفحص المكتبة") + " · $pct%"
            else -> Settings.tr("Scanning library…",
                "بنفحص المكتبة…")
        }
        val line = when {
            total > 0 -> Settings.tr(
                "${fmtCount(done)} of ${fmtCount(total)} files",
                "${fmtCount(done)} من ${fmtCount(total)} ملف")
            done > 0 -> Settings.tr("${fmtCount(done)} files checked",
                "اتفحص ${fmtCount(done)} ملف")
            phase.isNotBlank() -> phase
            else -> Settings.tr("Looking for new files…",
                "بندور على ملفات جديدة…")
        }
        val detail = listOf(
            folder.takeIf { it.isNotBlank() }?.let {
                Settings.tr("Folder: ", "المجلد: ") + it },
            file.takeIf { it.isNotBlank() }?.let {
                Settings.tr("File: ", "الملف: ") + it }
        ).filterNotNull().joinToString("\n")
        fun actionPi(action: String, code: Int) =
            android.app.PendingIntent.getBroadcast(ctx, code,
                android.content.Intent(ctx,
                    LibraryScanActionReceiver::class.java)
                    .setAction(action),
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                    android.app.PendingIntent.FLAG_IMMUTABLE)
        val open = android.app.PendingIntent.getActivity(ctx, 7213,
            android.content.Intent(ctx, MainActivity::class.java)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                android.app.PendingIntent.FLAG_IMMUTABLE)
        val b = androidx.core.app.NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(title).setContentText(line)
            .setContentIntent(open)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setCategory(androidx.core.app.NotificationCompat
                .CATEGORY_PROGRESS)
            .setPriority(androidx.core.app.NotificationCompat
                .PRIORITY_LOW)
            // Line carries folder/file names: off the lock screen.
            .setVisibility(androidx.core.app.NotificationCompat
                .VISIBILITY_PRIVATE)
            .setColor(Settings.accentArgb)
            .setProgress(if (total > 0) total else 0,
                if (total > 0) done.coerceAtMost(total) else 0,
                total <= 0)
            .addAction(
                if (paused) android.R.drawable.ic_media_play
                else android.R.drawable.ic_media_pause,
                if (paused) Settings.tr("Resume", "كمّل")
                else Settings.tr("Pause", "إيقاف مؤقت"),
                actionPi(ACTION_TOGGLE, 7211))
            .addAction(android.R.drawable.ic_menu_close_clear_cancel,
                Settings.tr("Cancel", "إلغاء"),
                actionPi(ACTION_CANCEL, 7212))
        if (detail.isNotBlank()) b.setStyle(
            androidx.core.app.NotificationCompat.BigTextStyle()
                .bigText(line + "\n" + detail))
        return b.build()
    }
}

class LibraryScanActionReceiver :
        android.content.BroadcastReceiver() {
    override fun onReceive(ctx: Context,
                           intent: android.content.Intent?) {
        when (intent?.action) {
            LibraryScan.ACTION_TOGGLE -> LibraryScan.togglePause(ctx)
            LibraryScan.ACTION_CANCEL -> LibraryScan.cancel(ctx)
        }
    }
}

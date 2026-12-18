package com.ksra.sebplayer

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.*
import java.io.File
import java.util.UUID

/* Seal-like link downloader (yt-dlp engine) inside Downloads.
   Legal: only download content you own or have the right to download;
   the user is responsible for respecting copyright and site terms
   (also stated in Terms). Files land in app storage, then are exported
   to Movies/SeB Player so they appear in the library. */

class LinkJob(val id: String, val url: String, val quality: String,
              val subs: Boolean = true, val thumb: Boolean = false,
              val formatSelector: String? = null,
              val subLangs: String = "ar.*,en.*",
              val extractAudio: Boolean = false,
              val subsOnly: Boolean = false,
              val autoSubs: Boolean = true,
              val displayTitle: String = "",
              // Direct (non-yt-dlp) jobs must retry through their own
              // path, not be re-queued as a yt-dlp link job: kind is
              // "link" | "images" | "audio" | "file".
              val kind: String = "link",
              val imageUrls: List<String> = emptyList(),
              val directFileName: String = "",
              val directSubDir: String = "",
              val directArtist: String = "",
              /** Known/probed size from the sheet, 0 = unknown. */
              val expectedBytesInit: Long = 0L,
              /** Per-image probed sizes (0 = unknown), aligned
               *  with [imageUrls] for carousel jobs. */
              val imageSizes: List<Long> = emptyList()) {
    // Snapshot state: mutating these recomposes any UI reading them
    // (plain vars in a data class never triggered recomposition).
    var status: String by mutableStateOf("Queued")
    var progress: Float by mutableStateOf(0f)
    var speed: String by mutableStateOf("")
    var eta: String by mutableStateOf("")
    /** Bytes on disk / promised total for the MB line in
     *  Downloads. 0 total = honestly unknown, never invented;
     *  [expectedApprox] = lower bound (one stream of a merge
     *  known so far, or some carousel sizes unprobed). */
    var doneBytes: Long by mutableLongStateOf(0L)
    var expectedBytes: Long by mutableLongStateOf(expectedBytesInit)
    var expectedApprox: Boolean by mutableStateOf(false)
    var file: File? by mutableStateOf(null)
    var lastNotifiedPct: Int = -1
    @Volatile var enqueuedAt: Long = System.currentTimeMillis()
    @Volatile var lastProgressAt: Long = System.currentTimeMillis()
    @Volatile var startedAt: Long = 0L
    /** Bumped by pause/cancel/remove so in-flight direct-download
     *  loops and queued progress updates stop instead of
     *  resurrecting a Paused/Cancelled status. */
    @Volatile var generation: Int = 0
    @Volatile var autoRetries: Int = 0
    /** yt-dlp merge/extract phase: no progress callbacks for a
     *  while on weak devices — watchdog must not kill it. */
    @Volatile var postProcessing: Boolean = false
    /** Carousel slides already saved (retry downloads only missing). */
    val imageDone: MutableSet<Int> =
        java.util.Collections.synchronizedSet(mutableSetOf())
}

/**
 * Accurate human size: KB under 1 MB (a 240 KB image used to
 * read "0.0 MB"), MB with two decimals under 10 MB so small
 * TikTok/IG clips are not rounded to a whole megabyte, GB
 * above. Locale.US always — Arabic locale formatting turned
 * the decimal point into a comma and digits into Arabic-Indic
 * inside an otherwise English size line. 0/negative = unknown.
 */
fun formatSizeBytes(bytes: Long, approx: Boolean = false): String {
    if (bytes <= 0) return "size unknown"
    val p = if (approx) "≈ " else ""
    return when {
        bytes >= 1_000_000_000L -> p + "%.2f GB".format(
            java.util.Locale.US, bytes / 1_000_000_000.0)
        bytes >= 10_000_000L -> p + "%.1f MB".format(
            java.util.Locale.US, bytes / 1_000_000.0)
        bytes >= 1_000_000L -> p + "%.2f MB".format(
            java.util.Locale.US, bytes / 1_000_000.0)
        bytes >= 1_000L -> p + "%.0f KB".format(
            java.util.Locale.US, bytes / 1_000.0)
        else -> p + "$bytes B"
    }
}

/**
 * Total for a set of sizes (carousel selection, merged
 * streams). Every size known = exact total. Some unknown =
 * an honest lower bound, never a fake exact total; none
 * known = "total size unknown".
 */
fun formatSizeTotal(sizes: List<Long>): String {
    if (sizes.isEmpty()) return "total size unknown"
    val known = sizes.filter { it > 0 }
    if (known.isEmpty()) return "total size unknown"
    val sum = known.sum()
    return if (known.size == sizes.size)
        "total " + formatSizeBytes(sum)
    else "at least " + formatSizeBytes(sum) +
        " • ${sizes.size - known.size} size(s) unknown"
}

/** Persisted stand-in for a signed direct-url selector. */
const val DIRECT_URL_MARKER = "direct-url:refresh"

/** One selectable card in the browser download sheet. */
data class DlOption(val id: String, val label: String, val detail: String,
                    val sizeBytes: Long = 0L, val selector: String? = null,
                    val extractAudio: Boolean = false,
                    val subLang: String? = null, val autoSubs: Boolean = false,
                    val sizeApprox: Boolean = false) {
    /** Never blank: exact MB/GB, ≈ estimate, or explicit unknown. */
    val sizeLabel: String get() = formatSizeBytes(sizeBytes, sizeApprox)
}

/** Metadata for the download sheet — title/thumbnail/duration and real
    format cards with sizes, parsed from yt-dlp's JSON (no raw URL UI). */
data class DlInfo(val title: String, val thumbnail: String,
                  val durationSec: Long, val uploader: String,
                  val video: List<DlOption>, val audio: List<DlOption>,
                  val subtitles: List<DlOption>,
                  val images: List<String> = emptyList(),
                  /** Probed/reported size per image, aligned with
                   *  [images]; 0 = unknown for that slide. */
                  val imageSizes: List<Long> = emptyList()) {
    /** Photo/carousel post: Images tab only, never Video/Audio/Subs. */
    val isImageOnly: Boolean get() = images.isNotEmpty() && video.isEmpty()
    val hasAnything: Boolean get() = video.isNotEmpty() ||
        audio.isNotEmpty() || subtitles.isNotEmpty() || images.isNotEmpty()

    /** "3.42 MB" for slide [index], or "size unknown". */
    fun imageSizeLabel(index: Int): String =
        formatSizeBytes(imageSizes.getOrElse(index) { 0L })

    /** Exact total, honest lower bound, or total unknown —
     *  for all slides or a selected subset of indices. */
    fun imagesTotalLabel(selected: Collection<Int>? = null): String {
        val idx = selected ?: images.indices.toList()
        return formatSizeTotal(idx.map {
            imageSizes.getOrElse(it) { 0L } })
    }
}

/* ---- Media-type + size sanity (pure, unit-tested) ----
   Instagram/TikTok photo posts reach yt-dlp as image formats/entries
   (ext jpg, height 1080, vcodec blank/"none"). Treating height alone
   as "video" turned a 16-image carousel into fake 1080p/720p rows,
   and invented duration/bitrate estimates priced them at ≈107 MB.
   A format is video only with a real video codec (or, when the
   extractor omits vcodec, a known video container) and a non-image
   ext; sizes are shown only when exact/probed or estimated from a
   plausible reported bitrate × a sane duration. */

fun isImageExt(ext: String): Boolean =
    ext.lowercase().substringBefore('?').trim() in
        setOf("jpg", "jpeg", "png", "webp", "gif", "avif", "bmp",
            "heic", "heif")

/** Direct image URL (…/photo.jpg?sig=…) as positive evidence. */
fun isImageUrl(url: String): Boolean =
    url.startsWith("http") &&
        isImageExt(url.substringBefore('?').substringAfterLast('.', ""))

fun isVideoFormat(ext: String, vcodec: String, height: Int): Boolean {
    if (height <= 0 || isImageExt(ext)) return false
    val v = vcodec.lowercase().trim()
    if (v == "none") return false
    if (v.isNotBlank()) return true
    // Missing vcodec (some TikTok/generic formats): trust only a
    // known video container, never an image/unknown ext.
    return ext.lowercase().trim() in
        setOf("mp4", "mov", "webm", "mkv", "m4v", "ts", "3gp")
}

/** Video codec present but height unknown — still a real video. */
fun hasVideoCodec(ext: String, vcodec: String): Boolean {
    val v = vcodec.lowercase().trim()
    return !isImageExt(ext) && v.isNotBlank() && v != "none"
}

fun isAudioFormat(ext: String, acodec: String, vcodec: String,
                  height: Int): Boolean {
    if (isImageExt(ext)) return false
    val a = acodec.lowercase().trim()
    if (a.isBlank() || a == "none") return false
    return !isVideoFormat(ext, vcodec, height) &&
        !hasVideoCodec(ext, vcodec)
}

/** Generous ceiling for a plausible stream bitrate at [height]. */
fun maxPlausibleKbps(height: Int, audioOnly: Boolean = false): Long =
    when {
        audioOnly -> 2_048L
        height >= 2160 -> 80_000L
        height >= 1440 -> 45_000L
        height >= 1080 -> 30_000L
        height >= 720 -> 18_000L
        height >= 480 -> 10_000L
        height > 0 -> 6_000L
        else -> 30_000L
    }

/** Duration usable for size math; 0 = unknown/unreliable. */
fun saneDurationSec(sec: Long): Long =
    if (sec in 1..172_800L) sec else 0L

/** [size] if it is plausible for the duration/height, else 0
 *  (unknown — the sheet shows "size unknown", never an absurd ≈). */
fun saneSizeBytes(size: Long, durationSec: Long, height: Int,
                  audioOnly: Boolean = false): Long {
    if (size <= 0) return 0L
    val d = saneDurationSec(durationSec)
    if (d > 0) {
        val impliedKbps = size * 8.0 / 1000.0 / d
        if (impliedKbps > maxPlausibleKbps(height, audioOnly)) return 0L
        if (d > 10 && impliedKbps < 10.0) return 0L
    }
    return size
}

/** ≈ size from a *reported* bitrate only; 0 when the bitrate or
 *  duration is missing or implausible. Never invent either input. */
fun estimateSizeBytes(kbps: Double, durationSec: Long, height: Int,
                      audioOnly: Boolean = false): Long {
    val d = saneDurationSec(durationSec)
    if (d <= 0 || !kbps.isFinite() || kbps <= 0 ||
        kbps > maxPlausibleKbps(height, audioOnly)) return 0L
    return (kbps * 1000.0 / 8.0 * d).toLong()
}

/* ---- Platform link reading (pure, unit-tested) ----
   TikTok video failed while TikTok images worked: images are
   direct CDN URLs, but the video path re-extracted the page
   in runQueue with NO referer/User-Agent (fetchInfo sent
   both, the download request sent neither), and the sheet's
   exact format_id was the only selector — TikTok/IG/X mint
   fresh format ids per extraction, so the id read in the
   sheet often no longer exists at download time and yt-dlp
   died with "Requested format is not available". Fixes:
   one shared platform-header helper for reading AND
   downloading, and every selector carries a height-capped
   fallback chain so a stale id degrades to the same quality
   instead of failing. */

fun hostOf(url: String): String =
    runCatching { java.net.URI(url.trim()).host?.lowercase() ?: "" }
        .getOrDefault("")

/** Exact host match: [domain] itself or a real subdomain.
 *  Substring matching treated evil-tiktok.com and
 *  tiktok.com.evil.example as TikTok (wrong referer, extractor
 *  args and impersonation sent to a stranger's host). */
fun hostIs(host: String, domain: String): Boolean =
    host == domain || host.endsWith(".$domain")

fun isTikTokHost(url: String): Boolean =
    hostIs(hostOf(url), "tiktok.com")

fun isInstagramHost(url: String): Boolean =
    hostIs(hostOf(url), "instagram.com")

/** TikTok media CDN hosts (v16-webapp-prime.tiktokcdn.com,
 *  *.tiktokcdn-us.com, …): direct playAddr/image URLs live here,
 *  not on tiktok.com, and still need the TikTok referer. */
fun isTikTokCdnHost(url: String): Boolean {
    val h = hostOf(url)
    return hostIs(h, "tiktok.com") ||
        Regex("""(^|\.)tiktokcdn(-[a-z]+)?\.com$""").containsMatchIn(h) ||
        hostIs(h, "tiktokv.com")
}

/** Social hosts whose page/media fetches 403 without a
 *  browser-like referer + mobile UA. YouTube/Vimeo/etc. are
 *  deliberately absent: yt-dlp's own extractor headers work
 *  there and a forced mobile UA can trigger sign-in walls. */
fun socialReferer(url: String): String? {
    val h = hostOf(url)
    return when {
        hostIs(h, "tiktok.com") -> "https://www.tiktok.com/"
        hostIs(h, "instagram.com") -> "https://www.instagram.com/"
        hostIs(h, "facebook.com") || hostIs(h, "fb.watch") ->
            "https://www.facebook.com/"
        hostIs(h, "x.com") || hostIs(h, "twitter.com") ->
            "https://x.com/"
        hostIs(h, "threads.net") || hostIs(h, "threads.com") ->
            "https://www.threads.net/"
        hostIs(h, "reddit.com") -> "https://www.reddit.com/"
        hostIs(h, "pinterest.com") || hostIs(h, "pin.it") ->
            "https://www.pinterest.com/"
        hostIs(h, "snapchat.com") -> "https://www.snapchat.com/"
        else -> null
    }
}

const val SOCIAL_UA =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
        "Chrome/120 Mobile Safari/537.36"

/** Referer a CDN URL needs when probed/downloaded directly
 *  (image slides, format-size probes). */
fun cdnReferer(url: String): String? {
    val h = hostOf(url)
    return when {
        isTikTokCdnHost(url) -> "https://www.tiktok.com/"
        hostIs(h, "fbcdn.net") || hostIs(h, "cdninstagram.com") ||
            hostIs(h, "instagram.com") ->
            "https://www.instagram.com/"
        hostIs(h, "twimg.com") -> "https://x.com/"
        hostIs(h, "redd.it") || hostIs(h, "redditmedia.com") ||
            hostIs(h, "reddit.com") -> "https://www.reddit.com/"
        hostIs(h, "pinimg.com") -> "https://www.pinterest.com/"
        else -> socialReferer(url)
    }
}

/** curl_cffi (browser impersonation) is bundled only in the
 *  arm64 Python package; on armeabi every --impersonate rung is
 *  a guaranteed failure, so the ladders skip it there instead
 *  of burning an attempt (and misreporting a bot wall). */
fun impersonateCapable(abis: List<String>): Boolean =
    abis.any { it == "arm64-v8a" }

fun impersonateCapableNow(): Boolean = impersonateCapable(
    Build.SUPPORTED_ABIS?.toList() ?: emptyList())

/** Apply the shared platform headers to a yt-dlp request.
 *  [impersonate] adds curl-cffi browser impersonation for
 *  TikTok/IG bot walls. Two rules the old version broke:
 *  impersonation is NOT dropped just because the URL has no
 *  social referer (a direct CDN playAddr still needs the TLS
 *  fingerprint), and the mobile UA is NOT forced alongside
 *  impersonation (a Chrome TLS fingerprint claiming to be an
 *  Android WebView is exactly the mismatch bot walls check). */
fun applyPlatformOptions(req: YoutubeDLRequest, url: String,
                         impersonate: Boolean = false) {
    val referer = socialReferer(url) ?: cdnReferer(url)
    if (referer != null) {
        req.addOption("--referer", referer)
        req.addOption("--add-header",
            "Accept-Language:en-US,en;q=0.9")
        if (!impersonate) req.addOption("--user-agent", SOCIAL_UA)
    }
    if (impersonate) req.addOption("--impersonate", "chrome")
}

/** The ONE place TikTok extractor options are set, shared by
 *  the sheet read, the download and every ladder rung (the
 *  download path used to omit the API hostname the read used,
 *  so a link that read fine failed at download time). No
 *  session cookies, ever: public extraction only. */
fun applyTikTokOptions(req: YoutubeDLRequest, url: String,
                       impersonate: Boolean = false) {
    applyPlatformOptions(req, url, impersonate)
    if (isTikTokHost(url) || isTikTokCdnHost(url))
        req.addOption("--extractor-args",
            "tiktok:api_hostname=" +
                "api22-normal-c-useast2a.tiktokv.com;" +
                "app_info=7355728856979392262")
}

/** One rung of a read/download ladder. [selectorKind] is
 *  "primary" (the sheet's choice), "h264", "bestaudio" or
 *  "best" for downloads, "" for reads. */
data class DlRung(val selectorKind: String = "",
                  val withSubs: Boolean = false,
                  val impersonate: Boolean = false,
                  val generic: Boolean = false)

/** Read ladder: explicit impersonate AND no-impersonate rungs
 *  for TikTok/social (either can be the one the wall lets
 *  through), generic extractor last. Impersonate rungs are
 *  dropped when the engine cannot impersonate. */
fun readLadder(url: String, capable: Boolean): List<DlRung> {
    val rungs = when {
        isTikTokHost(url) -> listOf(
            DlRung(impersonate = true), DlRung(),
            DlRung(impersonate = true, generic = true),
            DlRung(generic = true))
        socialReferer(url) != null -> listOf(
            DlRung(), DlRung(impersonate = true),
            DlRung(impersonate = true, generic = true),
            DlRung(generic = true))
        else -> listOf(DlRung(), DlRung(generic = true))
    }
    return rungs.filter { capable || !it.impersonate }
        .distinct()
}

/** Download ladder: same explicit impersonate/no-impersonate
 *  pairing. Only the first rung writes subtitles (a subtitle
 *  failure must not kill the video). Audio jobs keep an audio
 *  fallback; video jobs fall back to H.264 progressive (plays
 *  on weak phones) then any best. */
fun downloadLadder(url: String, subsOnly: Boolean,
                   audioIntent: Boolean,
                   capable: Boolean): List<DlRung> {
    if (subsOnly) return listOf(
        DlRung("primary", withSubs = true,
            impersonate = isTikTokHost(url) && capable))
    val tail = if (audioIntent)
        listOf(DlRung("bestaudio"))
    else listOf(DlRung("h264"), DlRung("best"))
    val rungs = when {
        isTikTokHost(url) -> listOf(
            DlRung("primary", withSubs = true, impersonate = true),
            DlRung("primary")) +
            tail.mapIndexed { i, r ->
                r.copy(impersonate = i % 2 == 0) }
        socialReferer(url) != null -> listOf(
            DlRung("primary", withSubs = true),
            DlRung("primary", impersonate = true)) +
            tail.mapIndexed { i, r ->
                r.copy(impersonate = i % 2 == 1) }
        else -> listOf(DlRung("primary", withSubs = true)) + tail
    }
    return rungs.filter { capable || !it.impersonate }
        .distinctBy { it.selectorKind to it.impersonate }
}

/** Watermarked TikTok format (download_addr): never let it
 *  outrank a clean play_addr format at the same quality, and
 *  label it when it is the only one. */
fun isWatermarkedFormat(formatId: String, note: String): Boolean {
    val t = (formatId + " " + note).lowercase()
    return "watermark" in t || t.contains("download_addr") ||
        t.contains("downloadaddr")
}

/** Carousel dedupe key: one slide, however many CDN variants
 *  (signed query, ~tplv-…:1080:1080 size suffix) point at it. */
fun imageDedupeKey(url: String): String {
    val path = url.substringBefore('?')
    return if ("tplv" in path || "photomode" in path)
        path.substringBefore('~') else path
}

/** A file yt-dlp left in the download dir, for capture choice. */
data class CapturedFile(val name: String, val size: Long,
                        val modifiedMs: Long = 0L)

private val CAPTURE_VIDEO_EXTS = setOf(
    "mp4", "mkv", "webm", "mov", "m4v", "3gp", "avi", "ts")
private val CAPTURE_AUDIO_EXTS = setOf(
    "mp3", "m4a", "aac", "opus", "ogg", "wav", "flac")
private val CAPTURE_SUB_EXTS = setOf("vtt", "srt", "ass", "ssa")

/**
 * Choose the finished media file among everything an attempt
 * left behind. The old "largest new file with a media-ish ext,
 * captured path trusted blindly" could pick the thumbnail, a
 * subtitle, another job's file, or an audio stream for a video
 * job. Rules: this job's [tag] wins when present; thumbnails/
 * subtitles/partials are never the main file (subtitles only
 * for subs-only jobs); the intent's ext class wins; then the
 * largest file (merged output beats a leftover stream).
 */
fun chooseCapturedMedia(files: List<CapturedFile>, tag: String,
                        subsOnly: Boolean,
                        audioIntent: Boolean): CapturedFile? {
    fun ext(f: CapturedFile) =
        f.name.substringAfterLast('.', "").lowercase()
    val tagged = files.filter {
        tag.isNotBlank() && "[$tag]" in it.name }
    val pool = tagged.ifEmpty { files }
    val wanted = when {
        subsOnly -> CAPTURE_SUB_EXTS
        audioIntent -> CAPTURE_AUDIO_EXTS
        else -> CAPTURE_VIDEO_EXTS
    }
    val inClass = pool.filter { ext(it) in wanted && it.size > 0 }
    if (inClass.isNotEmpty())
        return inClass.maxByOrNull { it.size }
    // Intent class empty (e.g. extractor gave only a progressive
    // mp4 for an audio job): any real media, never thumb/sub.
    if (!subsOnly) {
        val anyMedia = pool.filter {
            (ext(it) in CAPTURE_VIDEO_EXTS ||
                ext(it) in CAPTURE_AUDIO_EXTS) && it.size > 0 }
        if (anyMedia.isNotEmpty())
            return anyMedia.maxByOrNull { it.size }
    }
    return null
}

/** Does a leftover .part/.ytdl belong to THIS attempt's main
 *  file? Scoped by job tag + basename (incl. the ".f137.mp4"
 *  stream suffix yt-dlp leaves), so another job's partial — or
 *  a stale partial from an earlier attempt at a different
 *  format — cannot fail a finished download. */
fun partialBlocksCompletion(partialName: String, mainName: String,
                            tag: String): Boolean {
    val lower = partialName.lowercase()
    if (!lower.endsWith(".part") && !lower.endsWith(".ytdl"))
        return false
    if (tag.isNotBlank() && "[$tag]" !in partialName) return false
    val stem = partialName.dropLast(5) // ".part" / ".ytdl"
    val mainStem = mainName.substringBeforeLast('.')
    return stem == mainName || stem == mainStem ||
        stem.startsWith("$mainStem.f")
}

/** QuickJS runtime bundled with ytdlnis Python 3.14.8: lets
 *  yt-dlp solve JS challenges (YouTube/TikTok). No-op when the
 *  library is absent (armeabi builds without it). */
fun enableQuickJs(ctx: Context, req: YoutubeDLRequest) {
    val qjs = File(ctx.applicationInfo.nativeLibraryDir,
        "libqjs.so")
    if (qjs.exists()) req.addOption("--js-runtimes",
        "quickjs:" + qjs.absolutePath)
}

/** Selector for one progressive (video+audio) format: exact
 *  id first, then same-height-capped best, then best — a
 *  stale TikTok/IG id must never be a hard failure. Height
 *  cap uses the real pixel height (portrait 1080x1920 caps
 *  at 1920, matching the format that was priced). */
fun progressiveSelector(id: String, height: Int): String =
    if (height > 0) "$id/best[height<=$height]/best"
    else "$id/best"

/** Selector for a video-only format merged with best audio,
 *  with the same stale-id fallback chain. */
fun mergedSelector(id: String, height: Int): String =
    if (height > 0)
        "$id+bestaudio/bestvideo[height<=$height]+bestaudio/" +
            "best[height<=$height]/best"
    else "$id+bestaudio/bestvideo+bestaudio/best"

/** Selector for one audio format with stale-id fallback. */
fun audioSelector(id: String): String = "$id/bestaudio/best"

/** Quality dimension shown to the user: the SHORT side.
 *  A 1080x1920 TikTok/Reel is "1080p", not "1920p". */
fun qualityDimension(width: Int, height: Int): Int =
    if (width > 0 && height > 0) minOf(width, height) else height

/** Direct media file link (…/clip.mp4?sig=…): classified
 *  without yt-dlp so the sheet reads it instantly and the
 *  size probe prices it exactly. */
fun directMediaKind(url: String): String? {
    if (!url.startsWith("http")) return null
    val ext = url.substringBefore('?').substringAfterLast('.', "")
        .lowercase()
    return when {
        isImageExt(ext) -> "image"
        ext in setOf("mp4", "mov", "webm", "mkv", "m4v", "3gp") ->
            "video"
        ext in setOf("mp3", "m4a", "aac", "ogg", "opus", "flac",
            "wav") -> "audio"
        else -> null
    }
}

/* ---- Download-path pure helpers (unit-tested) ---- */

/** What to do with an HTTP response to a Range-resume request. */
enum class RangeDecision { RESUME, RESTART, COMPLETE, RETRY }

fun rangeDecision(code: Int, have: Long, rangeStart: Long?,
                  rangeTotal: Long?, expectedTotal: Long): RangeDecision =
    when {
        code == 416 ->
            // Complete when the partial already holds every byte:
            // expectedTotal is only known within one process run,
            // so after a kill the 416 Content-Range total
            // ("bytes */<total>") is the evidence.
            if (have > 0 && ((expectedTotal > 0 &&
                    have == expectedTotal) ||
                (rangeTotal != null && rangeTotal > 0 &&
                    have == rangeTotal)))
                RangeDecision.COMPLETE else RangeDecision.RESTART
        code == 206 -> when {
            have <= 0L -> RangeDecision.RESTART
            rangeStart == null || rangeStart != have ->
                RangeDecision.RETRY
            rangeTotal != null && rangeTotal > 0 &&
                expectedTotal > 0 && rangeTotal != expectedTotal ->
                RangeDecision.RESTART
            else -> RangeDecision.RESUME
        }
        code in 200..299 -> RangeDecision.RESTART
        else -> RangeDecision.RETRY
    }

// Parse Content-Range; 416 form has unknown start, known total.
fun parseContentRange(header: String?): Pair<Long?, Long?> {
    if (header.isNullOrBlank()) return null to null
    val h = header.trim()
    Regex("""bytes\s+\*/(\d+)""").find(h)?.let {
        return null to it.groupValues[1].toLongOrNull() }
    val m = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""")
        .find(h) ?: return null to null
    return m.groupValues[1].toLongOrNull() to
        m.groupValues[3].toLongOrNull()
}

/** Image magic bytes: an HTML error page served with HTTP 200 must
 *  never be saved as a .jpg carousel slide. */
fun imageMagicOk(ext: String, h: ByteArray): Boolean = when (
    ext.lowercase().removePrefix(".")) {
    "jpg", "jpeg" -> h.size >= 3 &&
        h[0] == 0xFF.toByte() && h[1] == 0xD8.toByte() &&
        h[2] == 0xFF.toByte()
    "png" -> h.size >= 4 && h[0] == 0x89.toByte() &&
        h[1] == 'P'.code.toByte() && h[2] == 'N'.code.toByte() &&
        h[3] == 'G'.code.toByte()
    "gif" -> h.size >= 4 && String(h, 0, 4, Charsets.US_ASCII) == "GIF8"
    "webp" -> h.size >= 12 &&
        String(h, 0, 4, Charsets.US_ASCII) == "RIFF" &&
        String(h, 8, 4, Charsets.US_ASCII) == "WEBP"
    "avif", "heic", "heif" -> h.size >= 12 &&
        String(h, 4, 4, Charsets.US_ASCII) == "ftyp"
    else -> h.isNotEmpty()
}

/** True when [usable] can hold [needed] more bytes plus headroom.
 *  Unknown needed (<=0) only requires a small safety floor. */
fun storageFits(usable: Long, needed: Long,
                margin: Long = 16L * 1024 * 1024): Boolean =
    if (needed > 0) usable >= needed + margin else usable >= margin

fun isStorageErrorText(m: String): Boolean {
    val t = m.lowercase()
    return t.contains("no space") || t.contains("enospc") ||
        t.contains("disk full") || t.contains("storage full") ||
        t.contains("not enough storage") ||
        t.contains("insufficient storage")
}

fun isNetworkErrorText(m: String): Boolean {
    val t = m.lowercase()
    return t.contains("timeout") || t.contains("timed out") ||
        t.contains("unable to resolve") || t.contains("unknown host") ||
        t.contains("failed to connect") || t.contains("connection reset") ||
        t.contains("connection abort") || t.contains("network") ||
        t.contains("socket") || t.contains("http 408") ||
        t.contains("http 429") ||
        Regex("""http 5\d\d""").containsMatchIn(t)
}

/**
 * Overall yt-dlp progress: bestvideo+bestaudio downloads two streams
 * then merges, so the raw per-stream % jumps 100 -> 0 -> 100.
 * Map stream 0 to 0..80, stream 1 to 80..97, merge to 98; a single
 * progressive stream maps 0..97. Monotonic within an attempt.
 */
fun overallYtProgress(streamIndex: Int, expectedStreams: Int,
                      streamPct: Float, merging: Boolean): Float {
    if (merging) return 0.98f
    val pct = streamPct.coerceIn(0f, 100f) / 100f
    return if (expectedStreams >= 2) {
        if (streamIndex <= 0) pct * 0.80f
        else 0.80f + pct * 0.17f
    } else pct * 0.97f
}

/**
 * Stable notification id for a job/entry key. The old
 * 7600 + (hash and 0xFF) had only 256 slots: two downloads
 * routinely shared one notification (progress of one replaced
 * the other) and one Pause/Cancel PendingIntent (same request
 * code + action, extras overwritten), so tapping Pause could
 * pause the WRONG job. Spread the full hash over ~4M slots in a
 * range disjoint from the fixed ids (7101/7102 FGS, 7201 scan,
 * 7301 music, 7401 update, 4201 torrent FGS) and from the
 * torrent completion range (base 5_000_000). Deterministic, so
 * remove()/restore() cancel the same id after process death.
 */
fun stableNotificationId(key: String, base: Int = 100_000): Int {
    var h = key.hashCode()
    h = h xor (h ushr 16)
    h *= 0x45d9f3b
    h = h xor (h ushr 16)
    return base + (h and 0x3F_FFFF)
}

/**
 * Per-job partial-file name. Same-title direct downloads used to
 * share ONE "$safe.part" (audio) / "$safe.tmp" (book): two jobs
 * interleaved Range writes into one file, each verifying the
 * other's bytes, and removing one deleted the other's partial.
 * The job id (persisted, so Resume after process death finds
 * the same file) makes every partial unique.
 */
fun directPartName(safeBase: String, jobId: String,
                   suffix: String = ".part"): String {
    val tag = jobId.filter { it.isLetterOrDigit() || it == '-' }
        .ifBlank { "job" }
    return safeBase.take(60).trim().ifBlank { "download" } +
        "." + tag + suffix
}

/**
 * Enqueue dedupe key: same link at the same quality is one job,
 * however often it is shared/pasted/tapped. Scheme and host are
 * case-insensitive; path and query stay exact (signed links that
 * differ in the query are different downloads). Quality is the
 * sheet's label, trimmed and case-folded.
 */
internal fun linkDedupeKey(url: String, quality: String): String {
    // Normalized first: the same TikTok post shared with
    // different tracking params (or as prefixed share text) is
    // ONE job, not one per share.
    val u = normalizeSharedUrl(url) ?: url.trim()
    val normalized = runCatching {
        val uri = java.net.URI(u)
        val scheme = uri.scheme?.lowercase() ?: return@runCatching u
        val host = uri.host?.lowercase() ?: return@runCatching u
        buildString {
            append(scheme).append("://").append(host)
            if (uri.port > 0) append(':').append(uri.port)
            append(uri.rawPath ?: "")
            uri.rawQuery?.let { append('?').append(it) }
            uri.rawFragment?.let { append('#').append(it) }
        }
    }.getOrDefault(u)
    return normalized + "|" + quality.trim().lowercase()
}

/**
 * Whether an existing job's status blocks a duplicate enqueue.
 * Queued/active/paused/done jobs block (the file is coming or
 * already here); failed/cancelled jobs do not, so re-adding the
 * same link+quality after a failure is a fresh attempt.
 */
internal fun linkJobBlocksEnqueue(status: String): Boolean =
    !(status.startsWith("Failed") || status.startsWith("Cancelled"))

object LinkDownloads {
    /** Human reason only — never raw/obfuscated exception names. */
    fun friendlyDownloadError(t: Throwable): String {
        val m = (t.message ?: "").lowercase()
        return when {
            isStorageErrorText(m) ->
                "Not enough storage — free some space, then tap Retry"
            m.contains("sign in") || m.contains("login") ||
                Regex("""\bage[- ]?(restricted|gate|verification)\b""")
                    .containsMatchIn(m) ||
                m.contains("private video") || m.contains("403") ->
                "Site blocks downloads or needs sign-in"
            m.contains("429") || m.contains("too many requests") ->
                "Site is rate-limiting downloads — wait a bit, then tap Retry"
            m.contains("unsupported") || m.contains("no video") ||
                m.contains("not available") || m.contains("404") ->
                "Nothing downloadable found at this link — tap Retry"
            m.contains("format") -> "That quality is not available"
            isNetworkErrorText(m) ->
                "Network problem — check connection, then tap Retry"
            m.contains("incomplete") || m.contains("short copy") ->
                "Download was cut off before it finished — tap Retry"
            m.contains("corrupt") || m.contains("not playable") ||
                m.contains("no video track") ||
                m.contains("no audio track") ->
                "Downloaded file is incomplete or corrupt — tap Retry"
            m.contains("empty") -> "Link returned an empty file"
            else -> "Download could not finish — tap Retry"
        }
    }

    val jobs = mutableStateListOf<LinkJob>()
    private var running = false
    private var inited = false
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    @Volatile private var appCtx: Context? = null

    /** MP3 extraction bitrate from the drawer's Audio quality
     *  setting. parseDlInfo is top-level and cannot see the
     *  private appCtx, so it asks here; 192 before init. */
    fun audioQualityKbps(): Int =
        appCtx?.let { MusicStore.qualityBitrateKbps(it) } ?: 192

    /** DOWNLOAD diagnostics category, real callers at every
     *  state change that matters (queued/done/failed/paused/
     *  cancelled/watchdog/restore). Async append, so this is
     *  safe from main and from download threads. Title only —
     *  never the URL (signed/private links stay out of logs;
     *  the sanitizer would redact it anyway). */
    internal fun logDownload(ctx: Context?, job: LinkJob,
                             event: String) {
        val c = ctx ?: appCtx ?: return
        DiagnosticsLog.download(c,
            event + " kind=" + job.kind +
                " quality=" + job.quality.take(24) +
                " title=" + job.displayTitle.ifBlank { "link" }
                    .take(80))
    }

    /** Only http(s) URLs ever reach yt-dlp: anything else (file:, a
     *  leading-dash option-injection attempt, …) is rejected. */
    fun isValidUrl(url: String): Boolean {
        val u = url.trim()
        if (!(u.startsWith("https://", true) ||
                u.startsWith("http://", true))) return false
        if (u.any { it.isWhitespace() || it.isISOControl() }) return false
        val host = runCatching { java.net.URI(u).host }.getOrNull()
        return !host.isNullOrBlank()
    }

    /** Source thumbnail for cards/notifications (YouTube id). */
    fun thumbnailUrl(url: String): String {
        val id = Regex("(?:youtu\\.be/|youtube\\.com/(?:watch\\?v=|shorts/|embed/))([A-Za-z0-9_-]{6,})")
            .find(url)?.groupValues?.get(1) ?: return ""
        return "https://img.youtube.com/vi/$id/hqdefault.jpg"
    }
    private val thumbCache = mutableMapOf<String, android.graphics.Bitmap>()

    internal fun jobNotificationId(jobId: String): Int =
        stableNotificationId(jobId)

    /** Strip bitrate/quality junk from titles: "_160k", "[320kbps]",
     *  trailing ellipses/underscores (screenshot: "…_160k"). */
    fun cleanTitle(raw: String): String = raw
        .replace(Regex("""[\s_\-\[(]+\d{2,3}\s?k(bps)?[\])]?\s*$""",
            RegexOption.IGNORE_CASE), "")
        .replace(Regex("""[\s_.\-]+$"""), "")
        .replace(Regex("""\s{2,}"""), " ").trim()
        .ifBlank { "Link download" }

    /** Start the foreground service so the download survives the UI.
     *  Called on EVERY enqueue (browser sheet included). */
    /** Non-job background work (offline pack, subtitle fetch)
     *  sharing this FGS so it survives backgrounding/screen off. */
    @Volatile var bgWork = 0
    fun bgWorkStart(ctx: Context, title: String) {
        bgWork++
        startService(ctx, "", title)
        notify(ctx, "SeB Player download", title, 0)
    }
    fun bgWorkDone(ctx: Context, title: String, text: String) {
        bgWork = (bgWork - 1).coerceAtLeast(0)
        notify(ctx, title, text, 100)
    }

    fun startService(ctx: Context, jobId: String = "",
                     title: String = "") {
        appCtx = ctx.applicationContext
        runCatching {
            val svc = android.content.Intent(ctx, LinkDownloadService::class.java)
                .putExtra("alreadyQueued", true)
                .putExtra("jobId", jobId)
                .putExtra("jobTitle", cleanTitle(title))
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(svc)
            else ctx.startService(svc)
        }
    }

    fun enqueue(ctx: Context, url: String, quality: String, subs: Boolean, thumb: Boolean,
                formatSelector: String? = null, subLangs: String = "ar.*,en.*",
                extractAudio: Boolean = false, subsOnly: Boolean = false,
                autoSubs: Boolean = true, displayTitle: String = "",
                expectedBytes: Long = 0L) {
        // Shared/pasted text ("Check this out https://…") must
        // not silently die on isValidUrl: pull the link out.
        val cleanUrl = normalizeSharedUrl(url) ?: url.trim()
        if (!isValidUrl(cleanUrl)) return
        // Dedupe by URL+quality against restored + live jobs:
        // double-taps, re-shares and sheet retries used to queue
        // the same download twice. The existing job keeps going;
        // no second job, notification or file is created.
        runCatching { restore(ctx) }
        val dupe = jobs.firstOrNull {
            it.kind == "link" && linkJobBlocksEnqueue(it.status) &&
                linkDedupeKey(it.url, it.quality) ==
                    linkDedupeKey(cleanUrl, quality) }
        if (dupe != null) {
            ensureNetworkCallback(ctx)
            kickQueue(ctx)
            notify(ctx, "SeB Player download",
                dupe.displayTitle.ifBlank { "Link download" } +
                    " — Already in Downloads", 0, dupe.id)
            return
        }
        runCatching { Achievements.ensureSeeded(ctx) }
        val job = LinkJob(UUID.randomUUID().toString(), cleanUrl, quality,
            subs = subs, thumb = thumb, formatSelector = formatSelector,
            subLangs = subLangs, extractAudio = extractAudio, subsOnly = subsOnly,
            autoSubs = autoSubs,
            displayTitle = if (displayTitle.isBlank()) ""
                else cleanTitle(displayTitle),
            expectedBytesInit = expectedBytes.coerceAtLeast(0L))
        ensureNetworkCallback(ctx)
        jobs.add(0, job)
        persist(ctx)
        logDownload(ctx, job, "queued")
        startService(ctx, job.id, job.displayTitle)
        notify(ctx, "SeB Player download",
            job.displayTitle.ifBlank { "Link download" } + " — Queued",
            0, job.id)
        kickQueue(ctx)
    }

    @Volatile private var netCallbackOn = false
    /** Offline queue: queued jobs wait (runQueue) and start by
     *  themselves when connectivity returns — no manual Retry. */
    internal fun ensureNetworkCallback(ctx: Context) {
        if (netCallbackOn) return
        netCallbackOn = true
        val app = ctx.applicationContext
        runCatching {
            val cm = app.getSystemService(
                android.net.ConnectivityManager::class.java) ?: return
            cm.registerDefaultNetworkCallback(
                object : android.net.ConnectivityManager
                    .NetworkCallback() {
                    override fun onAvailable(
                        network: android.net.Network) {
                        if (jobs.any { it.status == "Queued" })
                            kickQueue(app)
                    }
                })
        }.onFailure { netCallbackOn = false }
    }

    private var queueGen = 0
    private var watchdogOn = false
    private val watchdogLock = Any()

    /** Start the queue processor + a watchdog that guarantees no job
     *  sits in Queued forever: if the active job makes no progress
     *  for 3 minutes (hung engine), it is failed with Retry and the
     *  queue is force-restarted even if the old execute() call is
     *  still blocked. */
    fun kickQueue(ctx: Context) {
        val app = ctx.applicationContext
        appCtx = app
        scope.launch {
            try { runQueue(app) }
            catch (t: Throwable) {
                // A download must NEVER crash the app (v2.5.0 trial:
                // "SeB Player keeps stopping" after Quick Download).
                jobs.filter { it.status == "Queued" ||
                    it.status.startsWith("Starting") }.forEach {
                    it.status = "Failed: engine error"
                    logDownload(app, it, "failed: engine error")
                    notify(app, "Download failed", it.status, 100, it.id)
                }
                persist(app)
            }
        }
        // Start/exit under one lock: an enqueue racing the
        // watchdog's exit used to leave the new job unwatched
        // (starter saw watchdogOn=true, watchdog then cleared
        // it and broke) or start a second watchdog.
        synchronized(watchdogLock) {
            if (watchdogOn) return
            watchdogOn = true
        }
        scope.launch {
            while (true) {
                delay(20_000)
                val now = System.currentTimeMillis()
                val active = jobs.firstOrNull {
                    it.status.startsWith("Starting") ||
                        it.status.startsWith("Downloading") ||
                        it.status.startsWith("Retrying") }
                val queued = jobs.filter { it.status == "Queued" }
                if (queued.isEmpty() && active == null) {
                    val exit = synchronized(watchdogLock) {
                        if (jobs.any { it.status == "Queued" ||
                                it.status.startsWith("Starting") ||
                                it.status.startsWith("Downloading") ||
                                it.status.startsWith("Retrying") })
                            false
                        else { watchdogOn = false; true }
                    }
                    if (exit) break else continue
                }
                val idleLimit = if (active?.postProcessing == true)
                    1_800_000L else 600_000L
                if (active != null &&
                    now - active.lastProgressAt > idleLimit &&
                    active.progress < 0.99f &&
                    Offline.isOnline(app)) {
                    runCatching { YoutubeDL.getInstance()
                        .destroyProcessById(active.id) }
                    // Generation bump (TASK C): failing the job
                    // without it left the possibly-still-running
                    // execute() in the SAME generation — after a
                    // quick Retry its progress callbacks (status
                    // checks only) overwrote the new attempt and
                    // refreshed lastProgressAt, masking a stall.
                    active.generation++
                    active.postProcessing = false
                    logDownload(app, active,
                        "watchdog failed (no progress)")
                    active.status = "Failed: no progress for " +
                        "${idleLimit / 60_000} minutes " +
                        "(engine or network stuck)"
                    notify(app, "Download failed", active.status,
                        100, active.id)
                    persist(app)
                    // Force-restart: abandon a possibly-blocked
                    // execute() so queued jobs actually start.
                    queueGen++; running = false
                    kickQueue(app)
                } else if (active == null && queued.isNotEmpty() &&
                    now - queued.minOf { it.enqueuedAt } > 30_000) {
                    running = false
                    kickQueue(app)
                }
            }
        }
    }

    fun cancel(job: LinkJob, ctx: Context? = null) {
        job.generation++
        runCatching { YoutubeDL.getInstance().destroyProcessById(job.id) }
        job.status = "Cancelled — tap Retry to resume"
        logDownload(ctx, job, "cancelled")
        job.lastNotifiedPct = -1
        (ctx ?: appCtx)?.let { persist(it) }
        (ctx ?: appCtx)?.let {
            notify(it, "Download cancelled",
                job.displayTitle.ifBlank { "Link download" } +
                    " — tap Retry in Downloads to resume", 100, job.id)
        }
    }
    /** Pause = stop the process, keep partial file; Resume continues it. */
    fun pause(job: LinkJob, ctx: Context? = null) {
        job.generation++
        runCatching { YoutubeDL.getInstance().destroyProcessById(job.id) }
        job.status = "Paused — tap Resume to continue"
        logDownload(ctx, job, "paused")
        job.lastNotifiedPct = -1
        (ctx ?: appCtx)?.let {
            notify(it, "Download paused",
                job.displayTitle.ifBlank { "Link download" } +
                    " — resume anytime in Downloads", 100, job.id)
            persist(it)
        }
    }

    fun remove(job: LinkJob, ctx: Context? = null) {
        job.generation++
        runCatching { YoutubeDL.getInstance().destroyProcessById(job.id) }
        jobs.remove(job)
        (ctx ?: appCtx)?.let { c ->
            // Removing the job removes its partial direct-download
            // file too (a finished file in the library is kept).
            scope.launch(Dispatchers.IO) { cleanupDirectTmp(c, job) }
        }
        (ctx ?: appCtx)?.let {
            it.getSystemService(NotificationManager::class.java)
                ?.cancel(jobNotificationId(job.id))
            persist(it)
        }
    }

    /** Persist jobs so the Downloads page survives app restarts. */
    fun persist(ctx: Context) {
        // v2.7.1 (audit): direct image/audio/book jobs could persist
        // before restore() and erase previously queued jobs.
        if (!restored) restore(ctx)
        // Restore parse failed (corrupt/secure-store error): the
        // stored jobs are still on disk but not in memory.
        // Persisting now would overwrite them with only the
        // in-memory jobs — losing every queued download for
        // good. Skip this persist; the next restore attempt
        // (next enqueue/launch) retries the parse.
        if (!restored) return
        runCatching {
            val arr = org.json.JSONArray()
            // Never truncate active/queued jobs; cap finished ones.
            val keep = (jobs.filter {
                !it.status.startsWith("Done") &&
                    !it.status.startsWith("Cancelled") } +
                jobs.filter { it.status.startsWith("Done") ||
                    it.status.startsWith("Cancelled") }.take(30))
                .distinct()
            keep.forEach { j ->
                arr.put(org.json.JSONObject().apply {
                    put("id", j.id); put("url", j.url)
                    put("quality", j.quality); put("title", j.displayTitle)
                    put("status", j.status); put("progress", j.progress.toDouble())
                    put("file", j.file?.absolutePath ?: "")
                    // A direct-url selector embeds a SIGNED CDN
                    // URL: never persist it (it expires, and it
                    // is a credential-like link). Persist the
                    // refresh marker; runQueue re-reads the
                    // page for a fresh playAddr after restart.
                    put("selector",
                        if (j.formatSelector
                                ?.startsWith("direct-url:") == true)
                            DIRECT_URL_MARKER
                        else j.formatSelector ?: "")
                    put("audio", j.extractAudio)
                    put("subsOnly", j.subsOnly); put("subLangs", j.subLangs)
                    put("subs", j.subs); put("thumb", j.thumb)
                    put("autoSubs", j.autoSubs)
                    put("kind", j.kind)
                    put("images", org.json.JSONArray(j.imageUrls))
                    put("imageDone", org.json.JSONArray(
                        synchronized(j.imageDone) { j.imageDone.toList() }))
                    put("directFileName", j.directFileName)
                    put("directSubDir", j.directSubDir)
                    put("directArtist", j.directArtist)
                    put("autoRetries", j.autoRetries)
                    put("expectedBytes", j.expectedBytes)
                    put("doneBytes", j.doneBytes)
                    put("expectedApprox", j.expectedApprox)
                    put("imageSizes", org.json.JSONArray(j.imageSizes))
                })
            }
            // Encrypted at rest: URLs can be signed/private.
            val e = ctx.getSharedPreferences("seb_link_downloads",
                Context.MODE_PRIVATE).edit()
            SecureStore.putString(e, "jobs", arr.toString())
            e.apply()
        }
    }

    @Volatile private var restored = false
    private val restoreLock = Any()
    fun restore(ctx: Context) {
        if (restored) return
        // Serialized: restore is called from UI, the FGS and the
        // cancel receiver; two racing restores double-added jobs.
        synchronized(restoreLock) {
        if (restored) return
        appCtx = ctx.applicationContext
        // Latch AFTER a successful parse only. The old code set
        // restored=true first and swallowed parse errors, so one
        // corrupt read lost every persisted job for the whole
        // process — and the next persist() then erased them
        // from disk too.
        runCatching {
            val raw = SecureStore.getString(ctx.getSharedPreferences(
                "seb_link_downloads", Context.MODE_PRIVATE),
                "jobs", null)
            if (raw == null) {
                restored = true; return@runCatching
            }
            val arr = org.json.JSONArray(raw)
            var restoredCount = 0
            for (i in 0 until arr.length()) {
              // One malformed entry must not lose the rest.
              runCatching {
                val o = arr.optJSONObject(i) ?: return@runCatching
                if (jobs.any { it.id == o.optString("id") })
                    return@runCatching
                if (!isValidUrl(o.optString("url")))
                    return@runCatching
                val job = LinkJob(o.optString("id").ifBlank { UUID.randomUUID().toString() },
                    o.optString("url"),
                    o.optString("quality", "Best"),
                    subs = o.optBoolean("subs", true),
                    thumb = o.optBoolean("thumb"),
                    formatSelector = o.optString("selector").ifBlank { null },
                    subLangs = o.optString("subLangs", "ar.*,en.*"),
                    extractAudio = o.optBoolean("audio"),
                    subsOnly = o.optBoolean("subsOnly"),
                    autoSubs = o.optBoolean("autoSubs", true),
                    displayTitle = o.optString("title")
                        .takeIf { it.isNotBlank() }
                        ?.let { cleanTitle(it) } ?: "",
                    kind = o.optString("kind", "link")
                        .takeIf { it in listOf(
                            "link", "images", "audio", "file") }
                        ?: "link",
                    imageUrls = o.optJSONArray("images")?.let { a ->
                        (0 until a.length()).mapNotNull {
                            a.optString(it).takeIf { u -> isValidUrl(u) } }
                    } ?: emptyList(),
                    directFileName = o.optString("directFileName"),
                    directSubDir = o.optString("directSubDir"),
                    directArtist = o.optString("directArtist"),
                    expectedBytesInit = o.optLong("expectedBytes")
                        .coerceAtLeast(0L),
                    imageSizes = o.optJSONArray("imageSizes")
                        ?.let { a -> (0 until a.length())
                            .map { a.optLong(it).coerceAtLeast(0L) } }
                        ?: emptyList())
                job.doneBytes = o.optLong("doneBytes")
                    .coerceAtLeast(0L)
                job.expectedApprox = o.optBoolean("expectedApprox")
                val st = o.optString("status")
                // Anything mid-flight when the app died becomes Paused,
                // never a silent stuck "Queued" again.
                // Interrupted mid-flight by process death: re-queue
                // and auto-resume (partial file continues) instead
                // of silently sitting Paused. A user pause persists
                // as "Paused…" and stays paused.
                job.status = when {
                    // Park exhausted/failed jobs: restore must not loop.
                    st.startsWith("Failed") -> st
                    (st == "Queued" || st.startsWith("Downloading") ||
                        st.startsWith("Starting")) &&
                        o.optInt("autoRetries", 0) >= 1 ->
                        "Failed: Download could not finish — tap Retry"
                    st == "Queued" || st.startsWith("Downloading") ||
                        st.startsWith("Starting") -> "Queued"
                    st.isBlank() -> "Paused — tap Resume to continue"
                    else -> st
                }
                job.progress = o.optDouble("progress", 0.0).toFloat()
                    .coerceIn(0f, 1f)
                job.autoRetries = o.optInt("autoRetries", 0)
                o.optJSONArray("imageDone")?.let { a ->
                    for (j in 0 until a.length())
                        job.imageDone.add(a.optInt(j, -1))
                    job.imageDone.remove(-1)
                }
                job.file = o.optString("file").ifBlank { null }
                    ?.let { File(it) }?.takeIf { it.exists() }
                if (job.status.startsWith("Done") && job.file == null &&
                    !job.subsOnly && job.kind != "images" &&
                    !job.quality.startsWith("Images")) {
                    job.status = "Failed: downloaded file is missing " +
                        "— tap Retry to download it again"
                    job.progress = 0f
                }
                jobs.add(job); restoredCount++
              }.onFailure {
                DiagnosticsLog.download(ctx,
                    "restore skipped one malformed job entry")
              }
            }
            restored = true
            if (restoredCount > 0) DiagnosticsLog.download(ctx,
                "restored $restoredCount download job(s)")
            ensureNetworkCallback(ctx)
            val queued = jobs.filter { it.status == "Queued" }
            if (queued.isNotEmpty()) {
                startService(ctx)
                // Direct jobs resume through their own path (Range
                // resume / missing slides), never as yt-dlp jobs.
                queued.filter { it.kind != "link" }
                    .forEach { startDirect(ctx, it) }
                if (queued.any { it.kind == "link" }) kickQueue(ctx)
            }
        }
        if (!restored) DiagnosticsLog.download(ctx,
            "restore failed — stored jobs kept on disk, " +
                "will retry (persist paused meanwhile)")
        }
    }

    fun retry(ctx: Context, job: LinkJob) {
        if (!isValidUrl(job.url)) return
        // Only from terminal/paused states: retrying an active job
        // re-queued the same job twice.
        if (job.status == "Queued" || job.status.startsWith("Downloading") ||
            job.status.startsWith("Starting") ||
            job.status.startsWith("Retrying")) return
        job.generation++
        job.autoRetries = 0
        job.postProcessing = false
        job.status = "Queued"
        // Keep the progress the partial file already earned —
        // resume continues from there, it does not restart at 0.
        job.progress = job.progress.coerceIn(0f, 0.99f)
        job.lastNotifiedPct = -1
        job.enqueuedAt = System.currentTimeMillis()
        job.lastProgressAt = job.enqueuedAt
        ensureNetworkCallback(ctx)
        persist(ctx)
        logDownload(ctx, job, "retry queued")
        startService(ctx, job.id, job.displayTitle)
        notify(ctx, "SeB Player download",
            job.displayTitle.ifBlank { "Link download" } + " — Queued", 0, job.id)
        if (job.kind == "link") kickQueue(ctx) else startDirect(ctx, job)
    }

    /** Re-run a direct (images/audio/file) job through its own path. */
    internal fun startDirect(ctx: Context, job: LinkJob) {
        when (job.kind) {
            "images" -> runDownloadImages(ctx, job, job.imageUrls)
            "audio" -> runDownloadDirectAudio(ctx, job)
            "file" -> runDownloadDirectFile(ctx, job)
            else -> kickQueue(ctx)
        }
    }

    /** Delete a direct job's partial (.tmp/.part) file, if any.
     *  Per-job names only; a legacy shared partial is deleted
     *  only when no other job could still own it. */
    internal fun cleanupDirectTmp(ctx: Context, job: LinkJob) {
        runCatching {
            when (job.kind) {
                "audio" -> {
                    val dir = File(ctx.filesDir, "music_offline")
                    val safe = job.displayTitle
                        .replace(Regex("[^A-Za-z0-9 _-]"), "_")
                        .take(80).trim().ifBlank { "song" }
                    File(dir, directPartName(safe, job.id)).delete()
                    if (jobs.none { it.id != job.id &&
                            it.kind == "audio" &&
                            it.displayTitle == job.displayTitle })
                        File(dir, "$safe.part").delete()
                }
                "file" -> {
                    val dir = File(ctx.filesDir,
                        SafePaths.subDir(job.directSubDir, "books"))
                    val safe = SafePaths.fileName(
                        job.directFileName, "book.epub")
                    File(dir, directPartName(
                        safe.substringBeforeLast('.'), job.id,
                        ".tmp")).delete()
                    if (jobs.none { it.id != job.id &&
                            it.kind == "file" &&
                            it.directFileName == job.directFileName &&
                            it.directSubDir == job.directSubDir })
                        File(SafePaths.child(dir, safe, "book.epub")
                            .absolutePath + ".tmp").delete()
                }
                "images" -> File(ctx.cacheDir, "link_images")
                    .listFiles()?.filter {
                        it.name.startsWith(job.id) }
                    ?.forEach { it.delete() }
            }
        }
    }

    @Synchronized
    private fun ensureEngine(ctx: Context) {
        if (inited) return
        YoutubeDL.getInstance().init(ctx)
        runCatching { FFmpeg.getInstance().init(ctx) }
        inited = true
        // Capability self-check, logged once: which ladder rungs
        // this build can actually run (impersonation is arm64-
        // only, QuickJS depends on the bundled lib). Diagnosing
        // a TikTok wall without this line was guesswork.
        runCatching {
            DiagnosticsLog.download(ctx,
                "engine capability impersonate=" +
                    impersonateCapableNow() +
                    " abi=" + (Build.SUPPORTED_ABIS
                        ?.joinToString(",") ?: "?") +
                    " quickjs=" + File(
                        ctx.applicationInfo.nativeLibraryDir,
                        "libqjs.so").exists())
        }
        // NOTE: no yt-dlp self-update here — it blocked the first
        // "Reading qualities…" for a long time. Updates run
        // throttled in the background after an extractor
        // failure (maybeUpdateEngine), never on the read path.
    }

    @Volatile private var engineUpdateRunning = false

    /**
     * Throttled background yt-dlp update: at most once a day,
     * only after an extractor failure (a stale extractor is the
     * usual cause of a sudden site-wide breakage), never while
     * a download is running, never blocking the caller. Uses
     * the library's update API reflectively so a build without
     * it simply skips instead of failing to compile/run; the
     * outcome is logged either way.
     */
    internal fun maybeUpdateEngine(ctx: Context) {
        if (engineUpdateRunning) return
        if (jobs.any { it.status.startsWith("Downloading") ||
                it.status.startsWith("Starting") }) return
        val prefs = ctx.getSharedPreferences(
            "seb_link_downloads", Context.MODE_PRIVATE)
        val last = prefs.getLong("ytdlp_update_at", 0L)
        if (System.currentTimeMillis() - last < 86_400_000L) return
        engineUpdateRunning = true
        scope.launch(Dispatchers.IO) {
            try {
                ensureEngine(ctx.applicationContext)
                val yt = YoutubeDL.getInstance()
                val channel = runCatching {
                    val cls = Class.forName(
                        "com.yausername.youtubedl_android" +
                            ".YoutubeDL\$UpdateChannel")
                    cls.enumConstants?.firstOrNull {
                        (it as Enum<*>).name.contains("STABLE") }
                }.getOrNull()
                val method = yt.javaClass.methods.firstOrNull {
                    it.name == "updateYoutubeDL" &&
                        it.parameterTypes.size == 2 }
                if (method == null || channel == null) {
                    DiagnosticsLog.download(ctx,
                        "engine update skipped: no update API " +
                            "in this build")
                    return@launch
                }
                prefs.edit().putLong("ytdlp_update_at",
                    System.currentTimeMillis()).apply()
                val status = method.invoke(yt, ctx, channel)
                DiagnosticsLog.download(ctx,
                    "engine update finished: $status")
            } catch (t: Throwable) {
                runCatching { DiagnosticsLog.download(ctx,
                    "engine update failed: " +
                        (t.cause?.message ?: t.message)
                            ?.take(120)) }
            } finally { engineUpdateRunning = false }
        }
    }

    /** Fetch sheet metadata; null on failure (the sheet shows a
        plain error + Retry, never invented cards). Sizes are
        exact when yt-dlp reports them or a Range probe answers,
        otherwise ≈ from a reported bitrate x duration, otherwise
        honestly unknown. */
    private val infoCache = object :
        android.util.LruCache<String, Pair<Long, DlInfo>>(20) {}

    /** Specific plain-language reason for the last failed read,
     *  shown in the sheet instead of a generic guess. */
    @Volatile var lastReadError: String? = null
        private set
    @Volatile var lastReadTech: String? = null
        private set
    // Keyed by normalized URL: two sheets/reads racing used to
    // show each other's error (the globals above stay as the
    // most-recent fallback for older callers).
    private val readErrors =
        java.util.concurrent.ConcurrentHashMap<String,
            Pair<String, String?>>()
    fun lastReadErrorFor(url: String): String? =
        readErrors[normalizeSharedUrl(url) ?: url.trim()]?.first
    fun lastReadTechFor(url: String): String? =
        readErrors[normalizeSharedUrl(url) ?: url.trim()]?.second
    internal fun noteReadError(url: String, error: String?,
                               tech: String?) {
        val key = normalizeSharedUrl(url) ?: url.trim()
        if (error == null) readErrors.remove(key)
        else readErrors[key] = error to tech
        lastReadError = error
        lastReadTech = tech
    }

    internal fun classifyReadError(
        url: String, e: Throwable?,
        capable: Boolean = impersonateCapableNow()): String {
        val m = (e?.message ?: "").lowercase()
        val host = runCatching {
            java.net.URI(url).host ?: "" }.getOrDefault("")
        return when {
            "403" in m || "forbidden" in m ->
                "$host blocked the download reader (403). " +
                    "This is usually a bot wall; retrying later " +
                    "or opening the post in the app may work."
            "login" in m || "sign in" in m || "cookies" in m ->
                "$host needs sign-in for this post, so the " +
                    "reader cannot fetch it without an account."
            "private" in m ->
                "This post is private, so it cannot be read."
            "unsupported url" in m || "no video" in m ->
                "No downloadable video or photos were found " +
                    "at this link."
            "timed out" in m || "timeout" in m ->
                "Reading timed out — the site answered too " +
                    "slowly. Check the connection and retry."
            "impersonate" in m || "curl_cffi" in m ||
                "curl-cffi" in m ->
                if (capable)
                    "Browser impersonation ran but $host's bot " +
                        "wall still blocked the reader. " +
                        "Retrying later may work."
                else
                    "The download engine lacks browser-" +
                        "impersonation support on this phone " +
                        "(curl_cffi is arm64-only), so $host's " +
                        "bot wall cannot be passed this way."
            "nothing downloadable" in m ->
                "$host answered, but with nothing downloadable " +
                    "(bot wall or empty post)."
            else -> "The reader failed on $host" +
                (e?.message?.take(120)?.let { ": $it" } ?: ".")
        }
    }

    /** Probe every carousel slide size in parallel (each/total
     *  in the sheet); 0 per slide = that size stayed unknown.
     *  Sequential probes made a 16-slide post hang the sheet. */
    internal fun probeImageSizes(urls: List<String>): List<Long> {
        if (urls.isEmpty()) return emptyList()
        val pool = java.util.concurrent.Executors
            .newFixedThreadPool(minOf(6, urls.size))
        return try {
            urls.map { u ->
                pool.submit<Long> {
                    probeFormatSize(u, cdnReferer(u)?.let {
                        mapOf("Referer" to it) } ?: emptyMap())
                }
            }.map { f ->
                runCatching {
                    f.get(6, java.util.concurrent.TimeUnit.SECONDS)
                }.getOrDefault(0L)
            }
        } finally { pool.shutdownNow() }
    }

    suspend fun fetchInfo(ctx: Context, urlRaw: String): DlInfo? =
        withContext(Dispatchers.IO) {
            // One normalization for read/enqueue/download:
            // share text extracted, TikTok tracking stripped,
            // vm./vt. short links followed by extractor/page.
            val url = normalizeSharedUrl(urlRaw) ?: urlRaw.trim()
            if (!isValidUrl(url)) return@withContext null
            // Cache only real, downloadable results, briefly:
            // the old cache kept a page-only/empty read forever,
            // so the sheet's Retry returned the same failure
            // without ever re-reading the link, and signed CDN
            // image URLs outlived their expiry in the cache.
            infoCache.get(url)?.let { (at, info) ->
                if (System.currentTimeMillis() - at < 600_000L &&
                    info.hasAnything) return@withContext info
                infoCache.remove(url)
            }
            // Direct media file: no extractor needed, size probed
            // exactly, one honest card.
            directMediaKind(url)?.let { kind ->
                val name = url.substringBefore('?')
                    .substringAfterLast('/')
                    .let { runCatching {
                        java.net.URLDecoder.decode(it, "UTF-8") }
                        .getOrDefault(it) }
                    .ifBlank { "Download" }
                val size = probeFormatSize(url,
                    cdnReferer(url)?.let { mapOf("Referer" to it) }
                        ?: emptyMap())
                val info = when (kind) {
                    "image" -> DlInfo(name, url, 0L, "",
                        emptyList(), emptyList(), emptyList(),
                        listOf(url), listOf(size))
                    "audio" -> DlInfo(name, "", 0L, "",
                        emptyList(),
                        listOf(DlOption("direct", "Audio",
                            "Direct file", size,
                            selector = "best")),
                        emptyList())
                    else -> DlInfo(name, "", 0L, "",
                        listOf(DlOption("direct", "Best",
                            "Direct file", size,
                            selector = "best")),
                        emptyList(), emptyList())
                }
                infoCache.put(url,
                    System.currentTimeMillis() to info)
                return@withContext info
            }
            val extracted = runCatching {
                ensureEngine(ctx.applicationContext)
                fun attempt(rung: DlRung): String {
                    val req = YoutubeDLRequest(url)
                    req.addOption("--dump-single-json")
                    req.addOption("--playlist-end", "30")
                    req.addOption("--no-warnings")
                    req.addOption("--socket-timeout", "10")
                    req.addOption("--retries", "1")
                    req.addOption("--extractor-retries", "2")
                    req.addOption("--no-check-formats")
                    // Photo/carousel posts have no video formats:
                    // without this yt-dlp errors out instead of
                    // returning the image entries to classify.
                    req.addOption("--ignore-no-formats-error")
                    req.addOption("--no-cache-dir")
                    if (rung.generic)
                        req.addOption("--force-generic-extractor")
                    // Same platform/TikTok options the download
                    // uses, from the one shared helper.
                    applyTikTokOptions(req, url, rung.impersonate)
                    enableQuickJs(ctx, req)
                    // Hard timeout per rung, and the process is
                    // actually cancelled on timeout — a hung
                    // extractor used to hold the sheet (and the
                    // python process) forever.
                    val processId = "info-" + UUID.randomUUID()
                    val future = java.util.concurrent
                        .CompletableFuture.supplyAsync {
                            YoutubeDL.getInstance()
                                .execute(req, processId).out }
                    return try {
                        future.get(100,
                            java.util.concurrent.TimeUnit.SECONDS)
                    } catch (e: java.util.concurrent
                            .TimeoutException) {
                        runCatching { YoutubeDL.getInstance()
                            .destroyProcessById(processId) }
                        throw Exception(
                            "reading timed out after 100s")
                    } catch (e: java.util.concurrent
                            .ExecutionException) {
                        throw (e.cause ?: e)
                    }
                }
                // Explicit impersonate + no-impersonate rungs
                // (capability-gated), generic last.
                var lastError: Throwable? = null
                var parsed: DlInfo? = null
                for (rung in readLadder(url,
                        impersonateCapableNow())) {
                    try {
                        val text = attempt(rung)
                        val json = org.json.JSONObject(
                            text.substring(text.indexOf('{')))
                        val info = parseDlInfo(json,
                            probeSizes = true)
                        // An extractor answer with nothing
                        // downloadable (bot-wall page, generic
                        // junk) is a failed read: keep climbing
                        // instead of caching/showing it. An
                        // answer with images/audio but NO video
                        // on a social post also keeps climbing:
                        // a later rung (or the page merge below)
                        // may still surface the video.
                        if (info.hasAnything &&
                            (info.video.isNotEmpty() ||
                                socialReferer(url) == null ||
                                info.images.isNotEmpty())) {
                            parsed = info; break }
                        if (info.hasAnything && parsed == null)
                            parsed = info
                        lastError = Exception(
                            "nothing downloadable")
                    } catch (t: Throwable) { lastError = t }
                }
                if (parsed == null) {
                    noteReadError(url,
                        classifyReadError(url, lastError),
                        lastError?.message?.take(160))
                    // Extractor failure is exactly when a stale
                    // yt-dlp hurts: throttled background update.
                    maybeUpdateEngine(ctx.applicationContext)
                }
                parsed ?: throw (lastError
                    ?: Exception("extractor failed"))
            }.getOrNull()
            // Page-metadata merge: TikTok photo posts make yt-dlp
            // fail or return no images/title/thumbnail, and a
            // bot-walled video post may return everything except
            // a video format — the page JSON's playAddr is then
            // the direct option. Real extractor formats win.
            val needsPage = extracted == null ||
                extracted.title.isBlank() ||
                extracted.thumbnail.isBlank() ||
                (socialReferer(url) != null &&
                    (extracted.video.isEmpty() ||
                        extracted.images.size <= 1))
            val page = if (needsPage)
                runCatching { fetchPageMeta(url) }.getOrNull()
            else null
            // Direct option from the page video URL, priced by
            // a Range probe (never an invented size).
            fun directOption(videoUrl: String): DlOption {
                val size = probeFormatSize(videoUrl,
                    cdnReferer(videoUrl)?.let {
                        mapOf("Referer" to it) } ?: emptyMap())
                return DlOption("page", "Best", "from page",
                    saneSizeBytes(size,
                        page?.durationSec ?: 0L, 0),
                    selector = "direct-url:" + videoUrl)
            }
            val merged = when {
                extracted != null && page != null -> {
                    // Full carousel wins: page JSON may list all
                    // slides where the extractor surfaced one.
                    val pageWins = page.images.size >
                        extracted.images.size
                    val imgs = if (pageWins) page.images
                        else extracted.images
                    // Inject the direct video when the extractor
                    // found none (audio/images only): without
                    // this the sheet showed no Video tab for a
                    // video post whose playAddr was right there.
                    val video = if (extracted.video.isEmpty() &&
                            page.videoUrl.isNotBlank())
                        listOf(directOption(page.videoUrl))
                    else extracted.video
                    val imageOnly = imgs.isNotEmpty() &&
                        video.isEmpty()
                    extracted.copy(
                        title = extracted.title.ifBlank { page.title }
                            .ifBlank { page.uploader },
                        thumbnail = extracted.thumbnail
                            .ifBlank { page.thumbnail }
                            .ifBlank { imgs.firstOrNull() ?: "" },
                        durationSec = when {
                            imageOnly -> 0L
                            extracted.durationSec > 0 ->
                                extracted.durationSec
                            else -> page.durationSec
                        },
                        uploader = extracted.uploader
                            .ifBlank { page.uploader },
                        video = video,
                        audio = if (imageOnly) emptyList()
                            else extracted.audio,
                        subtitles = if (imageOnly) emptyList()
                            else extracted.subtitles,
                        images = imgs,
                        imageSizes = if (pageWins) emptyList()
                            else extracted.imageSizes)
                }
                extracted != null -> extracted
                page != null && page.videoUrl.isNotBlank() -> DlInfo(
                    page.title.ifBlank { page.uploader },
                    page.thumbnail, page.durationSec,
                    page.uploader,
                    listOf(directOption(page.videoUrl)),
                    emptyList(), emptyList(), page.images)
                page != null && page.images.isNotEmpty() -> DlInfo(
                    page.title.ifBlank { page.uploader },
                    page.thumbnail, page.durationSec,
                    page.uploader, emptyList(), emptyList(),
                    emptyList(), page.images)
                // Title/thumbnail alone is NOT a readable link:
                // returning it made the sheet show an error while
                // Retry served the same cached non-result.
                else -> null
            }?.let { info ->
                // Price every slide (each + total) when the
                // extractor did not already report sizes.
                if (info.images.isNotEmpty() &&
                    info.imageSizes.none { it > 0 })
                    info.copy(imageSizes =
                        probeImageSizes(info.images))
                else info
            }
            if (merged != null && merged.hasAnything) {
                noteReadError(url, null, null)
                infoCache.put(url,
                    System.currentTimeMillis() to merged)
            }
            merged
        }

    /** Wait (as Queued) until online or paused/cancelled/removed.
     *  Returns false when the job should not run. Blocking; IO only. */
    private fun waitOnline(ctx: Context, job: LinkJob, gen: Int): Boolean {
        var notified = false
        while (!Offline.isOnline(ctx)) {
            if (gen != job.generation || job !in jobs ||
                job.status.startsWith("Paused") ||
                job.status.startsWith("Cancelled")) return false
            job.lastProgressAt = System.currentTimeMillis()
            if (!notified) {
                notified = true
                notify(ctx, "SeB Player download",
                    job.displayTitle.ifBlank { "Link download" } +
                        " — offline, queued; starts automatically " +
                        "when you reconnect", 0, job.id)
            }
            Thread.sleep(5_000)
        }
        return gen == job.generation && job in jobs &&
            !job.status.startsWith("Paused") &&
            !job.status.startsWith("Cancelled")
    }

    private class DirectResult(val done: Long, val total: Long,
                               val contentType: String)

    /**
     * Stream [url] into [tmp] with Range resume: pause/kill/network
     * loss keeps the partial file and the next run continues from
     * its exact byte offset (200 = server ignored Range -> restart,
     * 416 + exact size = already complete). Network drops retry
     * in-place up to 3 times; storage-full and 4xx are fatal plain
     * errors. Progress is monotonic and generation-guarded.
     */
    private fun streamResumable(
        ctx: Context, job: LinkJob, gen: Int, url: String, tmp: File,
        display: String, maxBytes: Long = Long.MAX_VALUE,
        referer: String? = null, accept: String? = null,
        reportProgress: Boolean = true,
        /** (done,total) of THIS file, for carousel totals. */
        onBytes: ((Long, Long) -> Unit)? = null
    ): DirectResult {
        var attempt = 0
        var expectedTotal = -1L
        while (true) {
            attempt++
            if (!waitOnline(ctx, job, gen))
                throw InterruptedException("paused")
            var have = if (tmp.isFile) tmp.length() else 0L
            if (expectedTotal > 0 && have == expectedTotal)
                return DirectResult(have, expectedTotal, "")
            if (expectedTotal > 0 && have > expectedTotal) {
                // Oversized partial (server sent more than
                // promised last attempt): Range-resuming it can
                // only 416 forever. Restart it clean.
                tmp.delete(); have = 0L
            }
            val c = java.net.URL(url).openConnection()
                as java.net.HttpURLConnection
            try {
                c.connectTimeout = 12_000; c.readTimeout = 30_000
                c.instanceFollowRedirects = true
                c.setRequestProperty("Accept-Encoding", "identity")
                c.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
                referer?.let { c.setRequestProperty("Referer", it) }
                accept?.let { c.setRequestProperty("Accept", it) }
                if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
                val code = c.responseCode
                val (rangeStart, rangeTotal) =
                    parseContentRange(c.getHeaderField("Content-Range"))
                when (rangeDecision(code, have, rangeStart, rangeTotal,
                        expectedTotal)) {
                    RangeDecision.COMPLETE ->
                        return DirectResult(have, expectedTotal,
                            c.contentType ?: "")
                    RangeDecision.RESTART -> {
                        if (code == 416 && have > 0) {
                            // Partial is not the promised size
                            // (stale/oversized): drop it and
                            // re-request from byte 0 instead of
                            // failing every retry with HTTP 416.
                            tmp.delete()
                            if (rangeTotal != null &&
                                rangeTotal > 0)
                                expectedTotal = rangeTotal
                            continue
                        }
                        if (code !in 200..299)
                            throw java.io.IOException("HTTP $code")
                        if (have > 0) tmp.delete()
                    }
                    RangeDecision.RETRY -> {
                        if (code in 400..499 && code != 408 &&
                            code != 429)
                            throw Exception("HTTP $code")
                        throw java.io.IOException("HTTP $code")
                    }
                    RangeDecision.RESUME -> Unit
                }
                val resumed = code == 206 && have > 0
                val total = when {
                    rangeTotal != null && rangeTotal > 0 -> rangeTotal
                    c.contentLengthLong > 0 ->
                        c.contentLengthLong + if (resumed) have else 0L
                    else -> -1L
                }
                if (total > 0) expectedTotal = total
                if (total > maxBytes)
                    throw Exception("file too large")
                val remaining = if (total > 0)
                    total - if (resumed) have else 0L else -1L
                val usable = (tmp.parentFile ?: ctx.filesDir)
                    .usableSpace
                if (!storageFits(usable, remaining))
                    throw Exception("no space left on device")
                var done = if (resumed) have else 0L
                var lastPct = -1
                c.inputStream.use { input ->
                    java.io.FileOutputStream(tmp, resumed).use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            if (gen != job.generation || job !in jobs ||
                                job.status.startsWith("Cancelled") ||
                                job.status.startsWith("Paused"))
                                throw InterruptedException("paused")
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n); done += n
                            if (done > maxBytes)
                                throw Exception("file too large")
                            if (total > 0 && done > total)
                                throw java.io.IOException(
                                    "incomplete download: server sent " +
                                        "more than promised")
                            job.lastProgressAt =
                                System.currentTimeMillis()
                            onBytes?.invoke(done, total)
                            if (reportProgress) {
                                job.doneBytes = done
                                if (total > 0)
                                    job.expectedBytes = total
                            }
                            val pct = if (total > 0)
                                (done * 100 / total).toInt()
                                    .coerceIn(0, 99) else -1
                            if (reportProgress && pct != lastPct) {
                                lastPct = pct
                                val g = gen
                                scope.launch {
                                    if (g != job.generation) return@launch
                                    if (pct >= 0) job.progress =
                                        maxOf(job.progress,
                                            pct / 100f)
                                    job.status = "Downloading" +
                                        if (pct >= 0) " $pct% • " +
                                            formatSizeBytes(done) +
                                            " of " +
                                            formatSizeBytes(total)
                                        else " " +
                                            formatSizeBytes(done) +
                                            " • size unknown"
                                }
                                notify(ctx, "SeB Player download",
                                    "$display — " +
                                        if (pct >= 0) "$pct%"
                                        else "downloading",
                                    pct.coerceAtLeast(0), job.id)
                            }
                        }
                        output.flush()
                        runCatching { output.fd.sync() }
                    }
                }
                if (!DownloadVerification.httpComplete(done, total))
                    throw java.io.IOException(
                        "incomplete download: $done of $total bytes")
                return DirectResult(done, total, c.contentType ?: "")
            } catch (e: InterruptedException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: ""
                if (isStorageErrorText(msg) ||
                    msg.contains("too large") ||
                    (e !is java.io.IOException)) throw e
                if (attempt >= 3) throw e
                // Network drop: keep the partial, resume after a
                // short backoff (waitOnline parks us while offline).
                Thread.sleep(2_000L * attempt)
            } finally {
                runCatching { c.disconnect() }
            }
        }
    }

    /** Download selected carousel images to Pictures/SeB Player. */
    fun downloadImages(ctx: Context, urls: List<String>, title: String,
                       sizes: List<Long> = emptyList()) {
        // Keep sizes aligned with the URLs that survive filtering.
        val pairs = urls.zip(
            if (sizes.size == urls.size) sizes
            else List(urls.size) { 0L })
            .filter { isValidUrl(it.first) }
            // One entry per slide, however many CDN variants
            // of it were collected.
            .distinctBy { imageDedupeKey(it.first) }
        val validUrls = pairs.map { it.first }
        if (validUrls.isEmpty()) return
        runCatching { restore(ctx) }
        ensureNetworkCallback(ctx)
        val job = LinkJob(UUID.randomUUID().toString(), validUrls.first(),
            "Images x${validUrls.size}",
            displayTitle = cleanTitle(title.ifBlank { "Images" }),
            kind = "images", imageUrls = validUrls,
            imageSizes = pairs.map { it.second.coerceAtLeast(0L) })
        jobs.add(0, job)
        persist(ctx)
        logDownload(ctx, job, "queued")
        startService(ctx, job.id, job.displayTitle)
        notify(ctx, "SeB Player download", job.displayTitle + " — Queued", 0, job.id)
        runDownloadImages(ctx, job, validUrls)
    }

    internal fun runDownloadImages(ctx: Context, job: LinkJob,
                                   urls: List<String>) {
        val validUrls = urls.filter { isValidUrl(it) }
        if (validUrls.isEmpty()) {
            job.status = "Failed: no image link — tap Retry"
            persist(ctx); return
        }
        val gen = job.generation
        val title = job.displayTitle
        scope.launch(Dispatchers.IO) {
            if (!waitOnline(ctx, job, gen)) { persist(ctx); return@launch }
            // Price the whole carousel up front (parallel probes;
            // sheet sizes win, missing ones are probed now) so
            // status/notification can show done MB of total MB,
            // or an honest lower bound when a probe fails.
            val sizes = validUrls.indices.map {
                job.imageSizes.getOrElse(it) { 0L } }.toMutableList()
            if (sizes.any { it <= 0 }) {
                val probed = probeImageSizes(validUrls)
                for (i in sizes.indices)
                    if (sizes[i] <= 0) sizes[i] = probed[i]
            }
            val knownTotal = sizes.filter { it > 0 }.sum()
            job.expectedBytes = knownTotal
            job.expectedApprox = sizes.any { it <= 0 }
            // Bytes of slides already saved on an earlier attempt.
            var completedBytes = job.imageDone
                .sumOf { sizes.getOrElse(it) { 0L } }
            job.doneBytes = completedBytes
            persist(ctx)
            val tmpDir = File(ctx.cacheDir, "link_images")
                .apply { mkdirs() }
            validUrls.forEachIndexed { i, u ->
                if (gen != job.generation || job !in jobs ||
                    job.status.startsWith("Cancelled") ||
                    job.status.startsWith("Paused"))
                    return@forEachIndexed
                if (i in job.imageDone) return@forEachIndexed
                runCatching {
                    val ext = u.substringBefore('?')
                        .substringAfterLast('.', "jpg").lowercase()
                        .takeIf { it in listOf(
                            "jpg", "jpeg", "png", "webp", "gif",
                            "avif", "heic", "heif") } ?: "jpg"
                    // Download + verify in cache first: a partial or
                    // HTML-error "image" never reaches the gallery.
                    val tmp = File(tmpDir, "${job.id}-$i.$ext.part")
                    val res = streamResumable(ctx, job, gen, u, tmp,
                        job.displayTitle, maxBytes = 64L * 1024 * 1024,
                        referer = cdnReferer(u)
                            ?: "https://www.google.com/",
                        accept = "image/avif,image/webp,image/*,*/*;q=0.8",
                        reportProgress = false,
                        onBytes = { done, _ ->
                            job.doneBytes = completedBytes + done
                        })
                    val header = ByteArray(16)
                    val headerLen = tmp.inputStream()
                        .use { it.read(header) }
                    if (!imageMagicOk(ext, header.copyOf(
                            headerLen.coerceAtLeast(0)))) {
                        tmp.delete()
                        error("corrupt image — site sent a web page, " +
                            "not a picture")
                    }
                    // Decode-bounds probe (no full bitmap in RAM).
                    val bounds = android.graphics.BitmapFactory
                        .Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory
                        .decodeFile(tmp.absolutePath, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                        tmp.delete()
                        error("corrupt image — could not be read")
                    }
                    val name = (title.ifBlank { "image" })
                        .replace(Regex("[^A-Za-z0-9 _-]"), "_")
                        .take(60) + "_" + (i + 1) + "." + ext
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                        put(MediaStore.MediaColumns.MIME_TYPE,
                            if (ext == "jpg") "image/jpeg"
                            else "image/$ext")
                        if (Build.VERSION.SDK_INT >= 29) {
                            put(MediaStore.MediaColumns.RELATIVE_PATH,
                                "Pictures/SeB Player")
                            put(MediaStore.MediaColumns.IS_PENDING, 1)
                        }
                    }
                    val uri = ctx.contentResolver.insert(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        values) ?: error("insert failed")
                    try {
                        var copied = 0L
                        ctx.contentResolver.openOutputStream(uri)
                            ?.use { out ->
                                tmp.inputStream().use {
                                    copied = it.copyTo(out) } }
                            ?: error("no output stream")
                        if (copied != res.done)
                            error("incomplete image download")
                        if (Build.VERSION.SDK_INT >= 29) {
                            values.clear()
                            values.put(
                                MediaStore.MediaColumns.IS_PENDING, 0)
                            if (ctx.contentResolver.update(
                                    uri, values, null, null) <= 0)
                                error("publish failed")
                        }
                    } catch (e: Exception) {
                        runCatching {
                            ctx.contentResolver.delete(uri, null, null) }
                        throw e
                    }
                    tmp.delete()
                    job.imageDone.add(i)
                    // Exact slide size now known: fold it into
                    // the total (probed total may have missed it).
                    if (sizes[i] <= 0) {
                        sizes[i] = res.done
                        job.expectedBytes =
                            sizes.filter { it > 0 }.sum()
                        job.expectedApprox = sizes.any { it <= 0 }
                    }
                    completedBytes += res.done
                    job.doneBytes = completedBytes
                    persist(ctx)
                }
                if (gen == job.generation && job in jobs &&
                    !job.status.startsWith("Paused") &&
                    !job.status.startsWith("Cancelled")) {
                    val doneCount = job.imageDone.size
                    val pct = doneCount * 100 / validUrls.size
                    val sizeLine = formatSizeBytes(
                        job.doneBytes) + " of " +
                        if (job.expectedBytes > 0)
                            (if (job.expectedApprox) "at least "
                             else "") +
                                formatSizeBytes(job.expectedBytes)
                        else "size unknown"
                    scope.launch {
                        if (gen != job.generation) return@launch
                        job.progress = pct / 100f
                        job.status = "Downloading images " +
                            "$doneCount/${validUrls.size} • $sizeLine"
                    }
                    notify(ctx, "SeB Player download",
                        job.displayTitle +
                            " — $doneCount/${validUrls.size} • " +
                            sizeLine,
                        pct, job.id)
                }
            }
            if (gen != job.generation || job !in jobs ||
                job.status.startsWith("Cancelled") ||
                job.status.startsWith("Paused")) {
                persist(ctx)
                return@launch
            }
            val done = job.imageDone.size
            val allDone = done == validUrls.size
            scope.launch {
                if (gen != job.generation) return@launch
                job.status = when {
                    allDone ->
                        "Done ✓ $done image(s) • " +
                            formatSizeBytes(job.doneBytes) +
                            " in Pictures/SeB Player"
                    done > 0 -> "Failed: only $done of " +
                        "${validUrls.size} images downloaded — tap Retry"
                    else -> "Failed: no image downloaded — tap Retry"
                }
                job.progress = if (allDone) 1f
                    else done.toFloat() / validUrls.size
            }
            persist(ctx)
            logDownload(ctx, job,
                if (allDone) "done ($done images)"
                else "failed ($done/${validUrls.size} images)")
            notify(ctx,
                if (allDone) "Download complete" else "Download failed",
                if (allDone) "$done image(s) saved"
                else "Only $done of ${validUrls.size} images saved — " +
                    "tap Retry in Downloads for the rest",
                100, job.id)
        }
    }

    /** Download a full song file (Audius / Internet Archive stream)
     *  into SeB's offline music library, as a Downloads-hub job with
     *  progress + notification. Only direct lawful audio URLs reach
     *  here — previews and YouTube embeds are play-only in the UI. */
    fun downloadDirectAudio(ctx: Context, url: String, title: String,
                            artist: String) {
        if (!isValidUrl(url)) return
        runCatching { restore(ctx) }
        ensureNetworkCallback(ctx)
        val display = cleanTitle(listOf(artist, title)
            .filter { it.isNotBlank() }.joinToString(" - ")
            .ifBlank { "Song" })
        val job = LinkJob(UUID.randomUUID().toString(), url,
            "Full song", displayTitle = display, kind = "audio",
            directArtist = artist)
        jobs.add(0, job); persist(ctx)
        logDownload(ctx, job, "queued")
        startService(ctx, job.id, display)
        notify(ctx, "SeB Player download", "$display — Queued", 0, job.id)
        runDownloadDirectAudio(ctx, job)
    }

    /** Adopt a pre-fix shared partial ("$safe.part"/".tmp") as
     *  this job's per-job partial, but ONLY when no other live
     *  job shares the title/name — otherwise the bytes are
     *  ambiguous and Range-resuming them would splice two
     *  downloads together. Ambiguous legacy partials are left
     *  alone (restart clean beats corrupt). */
    private fun adoptLegacyPart(legacy: File, tmp: File,
                                unshared: Boolean) {
        if (!unshared || tmp.exists() || !legacy.isFile) return
        runCatching {
            if (!legacy.renameTo(tmp)) {
                legacy.copyTo(tmp); legacy.delete()
            }
        }
    }

    /** Final file that never clobbers another live job's file:
     *  same-title downloads finishing together used to overwrite
     *  each other (last rename won, first job's file silently
     *  became the second song/book). Unclaimed existing files
     *  (re-download of the same title) are still replaced. */
    private val finalFileLock = Any()

    /** Pick the final name, move [tmp] onto it and claim it as
     *  [job].file, all under one lock — two same-title jobs
     *  finishing in the same instant cannot both pick the same
     *  free name and overwrite each other. */
    private fun finalizeDirect(tmp: File, dir: File,
                               safeBase: String, ext: String,
                               job: LinkJob, doneBytes: Long): File =
        synchronized(finalFileLock) {
            val out = uniqueFinalFile(dir, safeBase, ext, job)
            if (out.exists()) out.delete()
            if (!tmp.renameTo(out)) {
                tmp.copyTo(out, overwrite = true); tmp.delete()
                if (out.length() != doneBytes) {
                    out.delete()
                    error("incomplete download: short copy")
                }
            }
            job.file = out
            out
        }

    private fun uniqueFinalFile(dir: File, safeBase: String,
                                ext: String, job: LinkJob): File {
        var candidate = File(dir, "$safeBase.$ext")
        var n = 2
        while (candidate.exists() &&
            jobs.any { it.id != job.id &&
                it.file?.absolutePath == candidate.absolutePath }) {
            candidate = File(dir, "$safeBase ($n).$ext"); n++
        }
        return candidate
    }

    internal fun runDownloadDirectAudio(ctx: Context, job: LinkJob) {
        val gen = job.generation
        val display = job.displayTitle
        scope.launch(Dispatchers.IO) {
            try {
                val safe = display
                    .replace(Regex("[^A-Za-z0-9 _-]"), "_")
                    .take(80).trim().ifBlank { "song" }
                val dir = File(ctx.filesDir, "music_offline")
                    .apply { mkdirs() }
                // .part survives pause/kill/network loss; Resume
                // continues it with a Range request. Per-job name:
                // same-title songs no longer share one partial.
                val tmp = File(dir, directPartName(safe, job.id))
                adoptLegacyPart(File(dir, "$safe.part"), tmp,
                    jobs.none { it.id != job.id &&
                        it.kind == "audio" &&
                        it.displayTitle == job.displayTitle })
                val res = streamResumable(ctx, job, gen, job.url, tmp,
                    display)
                if (gen != job.generation || job !in jobs)
                    return@launch
                val type = res.contentType
                val ext = when {
                    type.contains("mpeg") -> "mp3"
                    type.contains("mp4") || type.contains("m4a") -> "m4a"
                    type.contains("ogg") -> "ogg"
                    job.url.substringBefore('?').endsWith(".m4a") -> "m4a"
                    job.url.substringBefore('?').endsWith(".ogg") -> "ogg"
                    else -> "mp3"
                }
                // Probe before Done: real audio track + duration.
                val verdict = DownloadVerification.evaluate(
                    DownloadVerification.probeFile(tmp, res.done),
                    requireVideo = false, requireAudio = true,
                    probeRequired =
                        DownloadVerification.probeRequiredFor(
                            "song.$ext"))
                if (!verdict.ok) {
                    tmp.delete()
                    error("corrupt audio: " + verdict.message)
                }
                val out = finalizeDirect(tmp, dir, safe, ext,
                    job, res.done)
                job.status = "Done ✓ full song offline in SeB"
                logDownload(ctx, job, "done")
                job.progress = 1f
                runCatching { Achievements.recordDownload(ctx,
                    "song:" + out.name) }
                persist(ctx)
                notify(ctx, "Download complete",
                    "$display — offline in SeB", 100, job.id)
            } catch (e: InterruptedException) {
                persist(ctx) // Paused/Cancelled already set by the user
            } catch (t: Throwable) {
                if (gen == job.generation && job in jobs &&
                    !job.status.startsWith("Cancelled") &&
                    !job.status.startsWith("Paused")) {
                    job.status = "Failed: " + friendlyDownloadError(t)
                    logDownload(ctx, job, "failed: " + job.status)
                    persist(ctx)
                    notify(ctx, "Download failed", job.status, 100, job.id)
                }
            }
        }
    }

    /** Direct file download (book EPUB/PDF link) into app storage,
     *  as a Downloads-hub job with one progress notification. */
    fun downloadDirectFile(ctx: Context, url: String, fileName: String,
                           subDir: String) {
        if (!isValidUrl(url)) return
        runCatching { restore(ctx) }
        ensureNetworkCallback(ctx)
        val display = cleanTitle(fileName.substringBeforeLast('.'))
        val job = LinkJob(UUID.randomUUID().toString(), url, "Book",
            displayTitle = display, kind = "file",
            directFileName = fileName, directSubDir = subDir)
        jobs.add(0, job); persist(ctx)
        logDownload(ctx, job, "queued")
        startService(ctx, job.id, display)
        notify(ctx, "SeB Player download", "$display — Queued", 0, job.id)
        runDownloadDirectFile(ctx, job)
    }

    internal fun runDownloadDirectFile(ctx: Context, job: LinkJob) {
        val gen = job.generation
        val display = job.displayTitle
        scope.launch(Dispatchers.IO) {
            try {
                val safe = SafePaths.fileName(
                    job.directFileName, "book.epub")
                val dir = File(ctx.filesDir,
                    SafePaths.subDir(job.directSubDir, "books"))
                    .apply { mkdirs() }
                val bookExt = safe.substringAfterLast('.', "epub")
                val tmp = File(dir, directPartName(
                    safe.substringBeforeLast('.'), job.id, ".tmp"))
                adoptLegacyPart(
                    File(SafePaths.child(dir, safe, "book.epub")
                        .absolutePath + ".tmp"), tmp,
                    jobs.none { it.id != job.id &&
                        it.kind == "file" &&
                        it.directFileName == job.directFileName &&
                        it.directSubDir == job.directSubDir })
                val res = streamResumable(ctx, job, gen, job.url, tmp,
                    display, maxBytes = 300L * 1024 * 1024)
                if (gen != job.generation || job !in jobs)
                    return@launch
                // An HTML error page saved as .epub/.pdf is not a book.
                val header = ByteArray(8)
                val headerLen = tmp.inputStream().use { it.read(header) }
                if (!DownloadVerification.bookMagicOk(
                        safe, header.copyOf(
                            headerLen.coerceAtLeast(0)))) {
                    tmp.delete()
                    error("corrupt book file — not a direct book link")
                }
                finalizeDirect(tmp, dir,
                    safe.substringBeforeLast('.'), bookExt,
                    job, res.done)
                job.status = "Done ✓ in your Books library"
                logDownload(ctx, job, "done")
                job.progress = 1f
                persist(ctx)
                notify(ctx, "Download complete",
                    "$display — in Books", 100, job.id)
            } catch (e: InterruptedException) {
                persist(ctx)
            } catch (t: Throwable) {
                if (gen == job.generation && job in jobs &&
                    !job.status.startsWith("Cancelled") &&
                    !job.status.startsWith("Paused")) {
                    job.status = "Failed: " + friendlyDownloadError(t)
                    logDownload(ctx, job, "failed: " + job.status)
                    persist(ctx)
                    notify(ctx, "Download failed", job.status, 100, job.id)
                }
            }
        }
    }

    @Volatile private var linkChannelOn = false
    private fun notify(ctx: Context, title: String, text: String, progress: Int = -1, jobId: String = "") {
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            if (!linkChannelOn && Build.VERSION.SDK_INT >= 26) {
                linkChannelOn = true
                nm.createNotificationChannel(
                    NotificationChannel("seb_link_dl_v2", "Link downloads",
                        NotificationManager.IMPORTANCE_DEFAULT))
            }
            val done = progress >= 100
            val b = NotificationCompat.Builder(ctx, "seb_link_dl_v2")
                .setSmallIcon(if (done) android.R.drawable.stat_sys_download_done
                    else android.R.drawable.stat_sys_download)
                .setContentTitle(title).setContentText(text)
                .setOngoing(progress in 0..99).setAutoCancel(done)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                // Text carries the download title: off the lock screen.
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setColor(0xFFF5B53F.toInt()).setOnlyAlertOnce(!done)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(android.app.PendingIntent.getActivity(ctx,
                    if (jobId.isBlank()) 7102 else jobNotificationId(jobId),
                    android.content.Intent(ctx, MainActivity::class.java)
                        .putExtra("open_downloads", true)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                        android.app.PendingIntent.FLAG_IMMUTABLE))
            if (progress in 0..99) b.setProgress(100, progress, false)
            // Thumbnail large icon / big picture when known.
            val jobUrl = jobs.firstOrNull { it.id == jobId }?.url ?: ""
            val thumbUrl = thumbnailUrl(jobUrl)
            val cached = thumbCache[thumbUrl]
            if (cached != null) {
                b.setLargeIcon(cached)
                if (done) b.setStyle(NotificationCompat.BigPictureStyle()
                    // One wide full-bleed picture filling the
                    // expanded card, not a fitted thumbnail.
                    .bigPicture(notificationArtwork(cached, wide = true))
                    .bigLargeIcon(null as android.graphics.Bitmap?))
            } else if (thumbUrl.isNotBlank()) {
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        val bytes = netBytesCapped(thumbUrl)
                        val bmp = decodeSampled(bytes, 480)
                        if (bmp != null) {
                            // Weak-device RAM: keep only a few thumbs.
                            if (thumbCache.size >= 8)
                                thumbCache.remove(
                                    thumbCache.keys.firstOrNull())
                            thumbCache[thumbUrl] = bmp
                            notify(ctx, title, text, progress, jobId)
                        }
                    }
                }
            }
            if (jobId.isNotBlank() && progress in 0..99) {
                fun act(action: String, code: Int) =
                    android.app.PendingIntent.getBroadcast(ctx, code,
                        android.content.Intent(ctx, LinkCancelReceiver::class.java)
                            .setAction(action).putExtra("jobId", jobId),
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                            android.app.PendingIntent.FLAG_IMMUTABLE)
                b.addAction(android.R.drawable.ic_media_pause, "Pause",
                    act("com.ksra.sebplayer.DL_PAUSE", jobNotificationId(jobId) + 1000))
                b.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel",
                    act("com.ksra.sebplayer.DL_CANCEL", jobNotificationId(jobId)))
            }
            nm.notify(if (jobId.isBlank()) 7101 else jobNotificationId(jobId), b.build())
        } catch (e: Exception) { }
    }

    private suspend fun runQueue(ctx: Context) {
        if (running) return
        running = true
        val gen = queueGen
        try {
            while (true) {
                if (gen != queueGen) break // watchdog force-restarted
                val job = jobs.lastOrNull {
                    it.status == "Queued" && it.kind == "link" } ?: break
                // Offline queue: wait as Queued (network callback +
                // this loop start it on reconnect) instead of
                // burning the extractor into a terminal failure.
                if (!Offline.isOnline(ctx)) {
                    notify(ctx, "SeB Player download",
                        job.displayTitle.ifBlank { "Link download" } +
                            " — offline, queued; starts automatically " +
                            "when you reconnect", 0, job.id)
                    while (!Offline.isOnline(ctx) &&
                        job.status == "Queued" && job in jobs) {
                        job.lastProgressAt = System.currentTimeMillis()
                        delay(5_000)
                    }
                    if (job.status != "Queued" || job !in jobs) continue
                }
                // Generation at attempt start: pause/cancel/
                // retry bump it, so a stale attempt finishing
                // after a quick pause+retry must not overwrite
                // the re-queued job with Failed/Done.
                val jobGen = job.generation
                job.status = "Starting engine…"
                job.startedAt = System.currentTimeMillis()
                job.lastProgressAt = job.startedAt
                persist(ctx)
                // Watchdog: a job with no progress for 3 minutes (dead
                // extractor / hung python runtime) is failed with a
                // reason instead of sitting Queued/Starting forever,
                // and the queue moves on to the next job.
                val watchdog = scope.launch {
                    while (job.generation == jobGen && job in jobs &&
                        (job.status == "Starting engine…" ||
                        job.status.startsWith("Downloading"))) {
                        delay(15_000)
                        val idle = System.currentTimeMillis() - job.lastProgressAt
                        val starting = job.status == "Starting engine…" &&
                            System.currentTimeMillis() - job.startedAt > 180_000
                        val idleLimit = if (job.postProcessing)
                            1_800_000L else 600_000L
                        if ((idle > idleLimit && job.progress < 0.99f &&
                                Offline.isOnline(ctx)) || starting) {
                            runCatching {
                                YoutubeDL.getInstance().destroyProcessById(job.id) }
                            if (job.generation == jobGen &&
                                !job.status.startsWith("Paused") &&
                                !job.status.startsWith("Cancelled")) {
                                // Invalidate the stuck attempt (see
                                // global watchdog): a later Retry
                                // must not inherit its callbacks.
                                job.generation++
                                job.postProcessing = false
                                logDownload(ctx, job,
                                    "watchdog failed (no progress)")
                                job.status = "Failed: no progress for " +
                                    "${idleLimit / 60_000} minutes " +
                                    "(engine or network stuck)"
                                notify(ctx, "Download failed", job.status,
                                    100, job.id)
                                persist(ctx)
                            }
                            break
                        }
                    }
                }
                try {
                    withContext(Dispatchers.IO) {
                        ensureEngine(ctx)
                        val dir = File(ctx.getExternalFilesDir(null), "link_downloads")
                            .apply { mkdirs() }
                        // Preflight with the sheet's expected
                        // size when known (the old check passed
                        // -1 and ignored it, so a 2 GB download
                        // started on 200 MB free and died at
                        // 90%); unknown size keeps the floor.
                        if (!storageFits(dir.usableSpace,
                                job.expectedBytes,
                                margin = 64L * 1024 * 1024))
                            throw Exception("no space left on device")
                        // Snapshot name -> (size, mtime): on retry the
                        // finished file may already exist under the same
                        // name, so name-only diffing missed it entirely.
                        val before = dir.listFiles()?.associate {
                            it.name to (it.length() to it.lastModified()) }
                            ?: emptyMap()
                        val startedAt = System.currentTimeMillis()
                        val isAudioQuality = job.quality in
                            listOf("Audio MP3", "Audio")
                        // ONE builder for every attempt: platform
                        // headers (TikTok/IG referer+UA — the old
                        // download request sent neither, so TikTok
                        // video 403'd while images worked),
                        // per-job output name, progress plumbing.
                        // Only the primary attempt writes subtitles:
                        // a subtitle failure must not kill the
                        // video, so fallbacks are video-only.
                        val pageUrl = normalizeSharedUrl(job.url)
                            ?: job.url
                        // Signed direct URL from the sheet, or
                        // null for a normal extractor job / the
                        // persisted refresh marker.
                        var directUrl = job.formatSelector
                            ?.takeIf {
                                it.startsWith("direct-url:") &&
                                    it != DIRECT_URL_MARKER }
                            ?.removePrefix("direct-url:")
                        if (job.formatSelector ==
                                DIRECT_URL_MARKER) {
                            // Restored after restart: the signed
                            // URL was never persisted, so re-read
                            // the page for a fresh one. Failure
                            // falls through to the extractor on
                            // the page URL.
                            directUrl = runCatching {
                                fetchPageMeta(pageUrl).videoUrl }
                                .getOrNull()
                                ?.takeIf { it.isNotBlank() }
                        }
                        fun buildRequest(selector: String?,
                                         withSubs: Boolean,
                                         impersonate: Boolean = false,
                                         effUrlOverride: String? = null,
                                         extract: Boolean =
                                             job.extractAudio ||
                                                 isAudioQuality):
                            YoutubeDLRequest {
                            val effUrl = effUrlOverride
                                ?: directUrl ?: pageUrl
                            val r = YoutubeDLRequest(effUrl)
                            // Per-job tag in the output name: same-
                            // title jobs shared one .part/output and
                            // corrupted/overwrote each other. The tag
                            // is stripped from the library display
                            // name on export.
                            // Title, else uploader, else id: a
                            // post with no title used to land as
                            // "NA [tag].mp4".
                            r.addOption("-o", File(dir,
                                "%(title,uploader,id).64s " +
                                    "[${job.id.take(8)}].%(ext)s")
                                .absolutePath)
                            r.addOption("--no-playlist")
                            // One shared helper; impersonation is
                            // the rung's explicit choice, never
                            // forced by host (that erased the
                            // no-impersonate rung for TikTok).
                            applyTikTokOptions(r,
                                if (effUrl == pageUrl) pageUrl
                                else effUrl, impersonate)
                            enableQuickJs(ctx, r)
                            if (job.subsOnly) {
                                r.addOption("--skip-download")
                            } else if (extract) {
                                r.addOption("-x")
                                r.addOption("--audio-format", "mp3")
                                // Bitrate from the Audio quality
                                // setting; sheet label/estimate use
                                // the same value.
                                r.addOption("--audio-quality",
                                    "${MusicStore.qualityBitrateKbps(ctx)}K")
                                r.addOption("-f",
                                    selector ?: "bestaudio/best")
                            } else {
                                r.addOption("-f", selector
                                    ?: "bestvideo+bestaudio/best")
                                r.addOption("--merge-output-format",
                                    "mp4")
                            }
                            if (withSubs && (job.subs || job.subsOnly)) {
                                r.addOption("--write-subs")
                                if (job.autoSubs)
                                    r.addOption("--write-auto-subs")
                                r.addOption("--sub-langs",
                                    job.subLangs.filter {
                                        it.isLetterOrDigit() ||
                                            it in ".*,-_" }
                                        .ifBlank { "ar.*,en.*" })
                            }
                            if (withSubs && job.thumb)
                                r.addOption("--write-thumbnail")
                            r.addOption("--continue")
                            // --print implies --quiet in yt-dlp;
                            // counter it so progress callbacks flow.
                            r.addOption("--print",
                                "after_move:SEB_FILE:%(filepath)s")
                            r.addOption("--no-quiet")
                            r.addOption("--progress")
                            r.addOption("--newline")
                            r.addOption("--retries", "3")
                            r.addOption("--fragment-retries", "3")
                            r.addOption("--socket-timeout", "30")
                            return r
                        }
                        val primarySelector = when {
                            job.subsOnly -> null
                            job.formatSelector != null &&
                                job.formatSelector.startsWith("direct-url:") ->
                                "best"
                            job.formatSelector != null &&
                                !job.formatSelector.startsWith("-") ->
                                job.formatSelector
                            isAudioQuality -> "bestaudio/best"
                            // Height caps must not exclude portrait
                            // video: a 720p TikTok is 720x1280, so
                            // height<=720 alone found nothing and
                            // fell through to full-size best. Cap
                            // by width OR height via two branches.
                            // Short-side cap: width branch first
                            // (portrait 1080x1920 = 1080p), height
                            // branch for landscape. Height-first
                            // downgraded portrait to 540p.
                            job.quality == "1080p" ->
                                "bestvideo[width<=1080]+bestaudio/" +
                                    "bestvideo[height<=1080]+bestaudio/" +
                                    "best[width<=1080]/best[height<=1080]/best"
                            job.quality == "720p" ->
                                "bestvideo[width<=720]+bestaudio/" +
                                    "bestvideo[height<=720]+bestaudio/" +
                                    "best[width<=720]/best[height<=720]/best"
                            job.quality == "480p" ->
                                "bestvideo[width<=480]+bestaudio/" +
                                    "bestvideo[height<=480]+bestaudio/" +
                                    "best[width<=480]/best[height<=480]/best"
                            else -> "bestvideo+bestaudio/best"
                        }
                        // Explicit ladder: impersonate AND
                        // no-impersonate rungs for TikTok/social
                        // (capability-gated), H.264/bestaudio
                        // tail, subs only on the first rung.
                        fun selectorFor(kind: String): String? =
                            when (kind) {
                                "primary" -> primarySelector
                                "h264" ->
                                    "best[vcodec~='^(avc|h264)']/" +
                                        "bestvideo[vcodec~='^(avc|h264)']" +
                                        "+bestaudio/best"
                                "bestaudio" -> "bestaudio/best"
                                else -> "best/worst"
                            }
                        val rungs = downloadLadder(pageUrl,
                            job.subsOnly,
                            job.extractAudio || isAudioQuality,
                            impersonateCapableNow())
                            .toMutableList()
                        // Direct-url jobs get ONE refresh rung
                        // appended on failure (below): a fresh
                        // playAddr from the page, since signed
                        // CDN URLs expire between sheet and
                        // download.
                        var directRefreshed = false
                        var directOverride: String? = null
                        var lastError: Throwable? = null
                        var succeeded = false
                        var capturedPath: String? = null
                        // Two-stream (video+audio+merge) downloads
                        // report per-stream %; map to one monotonic
                        // overall % instead of 100 -> 0 -> 100.
                        val expectedStreams = when {
                            job.subsOnly || job.extractAudio -> 1
                            job.formatSelector?.contains('+') == true -> 2
                            job.formatSelector != null -> 1
                            job.quality in listOf(
                                "Audio MP3", "Audio") -> 1
                            else -> 2
                        }
                        var attemptIdx = 0
                        while (attemptIdx < rungs.size) {
                            val rung = rungs[attemptIdx]
                            val req = buildRequest(
                                selectorFor(rung.selectorKind),
                                withSubs = rung.withSubs,
                                impersonate = rung.impersonate,
                                effUrlOverride = directOverride)
                            // v2.7.1 (audit): watchdog-Failed or removed
                            // jobs must not keep downloading in parallel.
                            if (job !in jobs ||
                                job.generation != jobGen ||
                                job.status.startsWith("Failed") ||
                                job.status.startsWith("Cancelled") ||
                                job.status.startsWith("Paused")) break
                            if (attemptIdx > 0) {
                                // Progressive fallback: one stream,
                                // progress legitimately restarts.
                                job.progress = 0f
                                job.postProcessing = false
                                job.status = "Retrying with a simpler format…"
                            }
                            var streamIndex = 0
                            var sawDestination = false
                            // Per-stream promised sizes (bytes),
                            // for an accurate done/total MB line
                            // across a video+audio merge.
                            val streamSizes = mutableMapOf<Int, Long>()
                            try {
                        YoutubeDL.getInstance().execute(req, job.id) { progress, eta, line ->
                            // Stale attempt (watchdog-failed, then
                            // retried): its lines must not touch
                            // the new attempt's progress/clock.
                            if (job.generation != jobGen)
                                return@execute
                            job.lastProgressAt = System.currentTimeMillis()
                            if (line.contains("[Merger]") ||
                                line.contains("[ExtractAudio]") ||
                                line.contains("Merging formats")) {
                                job.postProcessing = true
                                scope.launch {
                                    if (job.generation != jobGen ||
                                        job.status.startsWith("Paused") ||
                                        job.status.startsWith("Cancelled") ||
                                        job.status.startsWith("Failed"))
                                        return@launch
                                    job.progress = maxOf(job.progress, 0.98f)
                                    job.status =
                                        "Finishing (merging audio + video)…"
                                    notify(ctx, "SeB Player download",
                                        (job.displayTitle
                                            .ifBlank { "Link download" }) +
                                            " — finishing…", 98, job.id)
                                }
                                return@execute
                            }
                            if (line.contains("SEB_FILE:")) {
                                capturedPath = line
                                    .substringAfter("SEB_FILE:").trim()
                                return@execute
                            }
                            if (line.contains("[download] Destination:")) {
                                if (sawDestination) streamIndex++
                                sawDestination = true
                                return@execute
                            }
                            val streams = if (rung.selectorKind ==
                                    "primary") expectedStreams else 1
                            val overall = overallYtProgress(
                                streamIndex, streams, progress, false)
                            scope.launch {
                                if (job.generation != jobGen ||
                                    job.status.startsWith("Paused") ||
                                    job.status.startsWith("Cancelled") ||
                                    job.status.startsWith("Failed") ||
                                    job !in jobs)
                                    return@launch
                                // Monotonic: never slide backwards
                                // when the audio stream starts.
                                job.progress = maxOf(job.progress, overall)
                                job.speed = Regex("at\\s+([0-9.]+\\s*[KMG]iB/s)")
                                    .find(line)?.groupValues?.get(1) ?: job.speed
                                job.eta = if (eta > 0) "ETA ${eta}s" else ""
                                // "of ~12.34MiB" -> exact bytes.
                                val sizeMatch = Regex(
                                    "of\\s+~?([0-9.]+)\\s*([KMG])iB")
                                    .find(line)
                                if (sizeMatch != null) {
                                    val mult = when (
                                        sizeMatch.groupValues[2]) {
                                        "K" -> 1024.0
                                        "M" -> 1048576.0
                                        else -> 1073741824.0
                                    }
                                    val bytes = (sizeMatch
                                        .groupValues[1].toDoubleOrNull()
                                        ?: 0.0) * mult
                                    if (bytes > 0) streamSizes[
                                        streamIndex] = bytes.toLong()
                                }
                                if (streamSizes.isNotEmpty()) {
                                    val knownTotal =
                                        streamSizes.values.sum()
                                    // Sheet total wins when it is
                                    // the fuller number; otherwise
                                    // the streams seen so far are a
                                    // lower bound until audio starts.
                                    if (knownTotal >
                                        job.expectedBytes) {
                                        job.expectedBytes = knownTotal
                                        job.expectedApprox =
                                            streams >= 2 &&
                                                streamSizes.size < 2
                                    }
                                    val prior = streamSizes.entries
                                        .filter { it.key < streamIndex }
                                        .sumOf { it.value }
                                    val cur = streamSizes[streamIndex]
                                        ?: 0L
                                    job.doneBytes = prior +
                                        (cur * progress.coerceIn(
                                            0f, 100f) / 100f).toLong()
                                }
                                val overallPct =
                                    (job.progress * 100).toInt()
                                job.status = "Downloading $overallPct%" +
                                    (if (job.expectedBytes > 0)
                                        " \u2022 " +
                                            formatSizeBytes(
                                                job.doneBytes) +
                                            " of " +
                                            (if (job.expectedApprox)
                                                "at least " else "") +
                                            formatSizeBytes(
                                                job.expectedBytes)
                                     else " \u2022 size unknown") +
                                    (if (job.speed.isNotBlank()) " • ${job.speed}" else "") +
                                    (if (job.eta.isNotBlank()) " • ${job.eta}" else "")
                                if (overallPct != job.lastNotifiedPct) {
                                    job.lastNotifiedPct = overallPct
                                    notify(ctx, "SeB Player download",
                                        (job.displayTitle.ifBlank { "Link download" }) +
                                            " — " + job.status,
                                        overallPct, job.id)
                                }
                            }
                        }
                                succeeded = true
                                break
                            } catch (t: Throwable) {
                                lastError = t
                                capturedPath = null
                                val msg = (t.message ?: "").lowercase()
                                if (job !in jobs ||
                                    job.status.startsWith("Cancelled") ||
                                    job.status.startsWith("Paused") ||
                                    job.status.startsWith("Failed") ||
                                    // "sign in" no longer breaks:
                                    // the impersonation attempt is
                                    // exactly for bot-wall sign-in
                                    // errors on TikTok/IG.
                                    msg.contains("private video") ||
                                    msg.contains("this video is private"))
                                    break
                                attemptIdx++
                                // Last rung failed on a signed
                                // direct URL: refresh it ONCE
                                // from the page and retry, instead
                                // of failing on an expired link.
                                if (attemptIdx >= rungs.size &&
                                    !directRefreshed &&
                                    directUrl != null) {
                                    directRefreshed = true
                                    val fresh = runCatching {
                                        fetchPageMeta(pageUrl)
                                            .videoUrl }
                                        .getOrNull()
                                        ?.takeIf {
                                            it.isNotBlank() &&
                                                it != directUrl }
                                    if (fresh != null) {
                                        directOverride = fresh
                                        rungs += DlRung("primary",
                                            impersonate =
                                                isTikTokHost(pageUrl) &&
                                                    impersonateCapableNow())
                                    }
                                }
                            }
                        }
                        if (!succeeded) maybeUpdateEngine(ctx)
                        if (!succeeded) throw lastError
                            ?: Exception("download could not finish")
                        // Tag-filtered capture: only THIS job's
                        // files (output template carries the tag)
                        // count as new; another job finishing in
                        // the same dir must not be captured. The
                        // changed-since-snapshot set is only the
                        // fallback for untagged legacy files.
                        val tag = job.id.take(8)
                        val allFiles = dir.listFiles()
                            ?.filter { it.isFile } ?: emptyList()
                        val changed = allFiles.filter { f ->
                            val prev = before[f.name]
                            prev == null ||
                                prev.first != f.length() ||
                                prev.second != f.lastModified() ||
                                f.lastModified() >= startedAt - 2000 }
                        val newFiles = changed.filter {
                            "[$tag]" in it.name }
                            .ifEmpty { changed }
                        val audioIntent = job.extractAudio ||
                            isAudioQuality
                        // Captured SEB_FILE path is evidence, not
                        // truth: it must be inside the dir, carry
                        // this job's tag (when tagged files
                        // exist) and be the intent's media class
                        // — never the thumbnail/subtitle yt-dlp
                        // also printed. Otherwise choose by
                        // ext/tag/size, ignoring thumbs/subs.
                        val captured = capturedPath?.let { File(it) }
                            ?.takeIf { it.isFile && it.length() > 0 &&
                                it.canonicalFile.parentFile ==
                                    dir.canonicalFile }
                        val chosenName = chooseCapturedMedia(
                            (newFiles + listOfNotNull(captured))
                                .distinctBy { it.name }
                                .map { CapturedFile(it.name,
                                    it.length(),
                                    it.lastModified()) },
                            tag, job.subsOnly, audioIntent)?.name
                        val main = allFiles.firstOrNull {
                            it.name == chosenName }
                            ?: throw Exception(
                                "Download finished but no file " +
                                    "was produced")
                        if (job.generation != jobGen ||
                            job.status.startsWith("Paused") ||
                            job.status.startsWith("Cancelled") ||
                            job.status.startsWith("Failed") ||
                            job !in jobs) {
                            // Paused/cancelled/removed while yt-dlp was
                            // finishing: do not export or report Done.
                            persist(ctx)
                            return@withContext
                        }
                        // yt-dlp exiting cleanly is not proof of a
                        // playable file: probe size/track/duration/
                        // sample before Done or library export. A
                        // corrupt output is deleted so Retry really
                        // re-downloads instead of --continue trusting
                        // the bad file.
                        // Partial check scoped to this attempt:
                        // this job's tag + this file's basename.
                        if (allFiles.any {
                                partialBlocksCompletion(it.name,
                                    main.name, tag) &&
                                    it.lastModified() >=
                                        startedAt - 2000 })
                            throw Exception(
                                "incomplete download: partial file remains")
                        // Verdict by INTENT, not by whatever ext
                        // landed: a video job that produced an
                        // audio-only file is a failure (the old
                        // ext-based check reclassified it as an
                        // audio job and passed it), and an audio
                        // job must really have an audio track.
                        val probe = DownloadVerification.probeFile(
                            main, main.length())
                        val verdict = DownloadVerification.evaluate(
                            probe,
                            requireVideo = !job.subsOnly &&
                                !audioIntent,
                            requireAudio = !job.subsOnly &&
                                audioIntent,
                            probeRequired = !job.subsOnly &&
                                DownloadVerification
                                    .probeRequiredFor(main.name))
                        // Silent video (no audio track) is a
                        // valid download, but never a silent
                        // surprise: warn in the Done line.
                        val silentVideo = !job.subsOnly &&
                            !audioIntent && verdict.ok &&
                            !probe.probeFailed && probe.hasVideo &&
                            !probe.hasAudio
                        if (!verdict.ok) {
                            runCatching { main.delete() }
                            throw Exception("corrupt download: " +
                                verdict.message)
                        }
                        job.file = main
                        job.doneBytes = main.length()
                        job.expectedBytes = main.length()
                        job.expectedApprox = false
                        val exported = job.subsOnly ||
                            exportToLibrary(ctx, main)
                        if (job.generation != jobGen ||
                            job.status.startsWith("Paused") ||
                            job.status.startsWith("Cancelled") ||
                            job.status.startsWith("Failed") ||
                            job !in jobs) {
                            persist(ctx)
                            return@withContext
                        }
                        Achievements.recordDownload(ctx, "link:" + job.id)
                        // Codec-risky file: downloaded, but never
                        // claimed playable — warn + suggest x264.
                        val codec = if (!job.subsOnly && !audioIntent)
                            CodecCompat.assessFile(main) else null
                        val base = when {
                            job.subsOnly -> "Done ✓ subtitles saved"
                            exported -> "Done ✓ in your library"
                            else -> "Done ✓ in SeB (couldn't copy " +
                                "to your library)"
                        }
                        job.autoRetries = 0
                        job.postProcessing = false
                        job.status = DownloadVerification
                            .completedStatus(base,
                                codec?.risky == true,
                                codec?.warning ?: "") +
                            if (silentVideo)
                                " ⚠ no audio track (silent video)"
                            else ""
                        job.progress = 1f
                        logDownload(ctx, job, "done" +
                            (if (codec?.risky == true)
                                " (codec warning)" else "") +
                            if (silentVideo)
                                " (silent video)" else "")
                        persist(ctx)
                        notify(ctx,
                            if (codec?.risky == true)
                                "Downloaded — codec warning"
                            else "Download complete",
                            if (codec?.risky == true) job.status
                            else cleanTitle(
                                job.displayTitle.ifBlank { main.name }),
                            100, job.id)
                    }
                } catch (t: Throwable) {
                    val e = t
                    if (job.generation == jobGen &&
                        !job.status.startsWith("Cancelled") &&
                        !job.status.startsWith("Paused") &&
                        !job.status.startsWith("Failed") &&
                        job in jobs) {
                        val msg = e.message ?: ""
                        val networky = isNetworkErrorText(msg) ||
                            !Offline.isOnline(ctx)
                        if (networky && !isStorageErrorText(msg) &&
                            job.autoRetries < 1) {
                            // Offline queue/retry: partial file is
                            // kept (--continue resumes it); the job
                            // waits as Queued and restarts itself.
                            job.autoRetries++
                            job.postProcessing = false
                            job.status = "Queued"
                            logDownload(ctx, job,
                                "connection lost, re-queued")
                            job.enqueuedAt = System.currentTimeMillis()
                            job.lastProgressAt = job.enqueuedAt
                            persist(ctx)
                            notify(ctx, "SeB Player download",
                                job.displayTitle
                                    .ifBlank { "Link download" } +
                                    " — connection lost, queued; " +
                                    "resumes automatically",
                                (job.progress * 100).toInt(), job.id)
                        } else {
                            job.status = "Failed: " +
                                friendlyDownloadError(e)
                            SebDownloadDiag.note(ctx, job.id,
                                job.kind, job.url, cause = e)
                            logDownload(ctx, job,
                                "failed: " + job.status + " cause=" +
                                e.javaClass.simpleName + ": " +
                                (e.message ?: "").take(160))
                            notify(ctx, "Download failed",
                                job.status, 100, job.id)
                            persist(ctx)
                        }
                    }
                }
                watchdog.cancel()
            }
        } finally { if (gen == queueGen) running = false }
    }

    /** True only when the full file landed in the public library. */
    private fun exportToLibrary(ctx: Context, file: File): Boolean {
        var uri: android.net.Uri? = null
        try {
            val ext = file.extension.lowercase()
            val isAudio = ext in listOf("mp3", "m4a", "opus", "ogg", "wav", "flac")
            val mime = when (ext) {
                "mkv" -> "video/x-matroska"; "webm" -> "video/webm"
                "mov" -> "video/quicktime"; "avi" -> "video/x-msvideo"
                "mp4", "m4v" -> "video/mp4"
                "mp3" -> "audio/mpeg"; "m4a" -> "audio/mp4"
                "opus" -> "audio/opus"; "ogg" -> "audio/ogg"
                "wav" -> "audio/wav"; "flac" -> "audio/flac"
                else -> if (isAudio) "audio/mpeg" else "video/mp4"
            }
            val collection = if (isAudio) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val displayName = file.name.replace(
                Regex(""" \[[0-9a-fA-F]{8}](\.[^.]+)$"""), "$1")
            // Retry after a successful export must not duplicate
            // the library copy (same name + exact size already
            // there = already exported).
            if (Build.VERSION.SDK_INT >= 29) {
                val rel = (if (isAudio) "Music" else "Movies") +
                    "/SeB Player"
                val exists = runCatching {
                    var found = false
                    ctx.contentResolver.query(collection,
                        arrayOf(MediaStore.MediaColumns.SIZE),
                        "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND " +
                            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                        arrayOf(displayName, "$rel%"), null)?.use { c ->
                        while (c.moveToNext())
                            if (c.getLong(0) == file.length())
                                found = true
                    }
                    found
                }.getOrDefault(false)
                if (exists) { exportSidecars(ctx, file)
                    return true }
            }
            if (!storageFits(
                    (ctx.getExternalFilesDir(null) ?: ctx.filesDir)
                        .usableSpace, file.length()))
                return false
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                if (Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH,
                        (if (isAudio) "Music" else "Movies") + "/SeB Player")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            uri = ctx.contentResolver.insert(collection, values)
                ?: return false
            var copied = 0L
            ctx.contentResolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { copied = it.copyTo(out) } }
                ?: error("no output stream")
            if (copied != file.length()) error("short copy")
            if (Build.VERSION.SDK_INT >= 29) {
                values.clear(); values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                if (ctx.contentResolver.update(uri, values, null, null) <= 0)
                    error("publish failed")
            } else {
                // Pre-29: media-scan so the library picks it up.
                runCatching {
                    android.media.MediaScannerConnection.scanFile(
                        ctx, arrayOf(file.absolutePath),
                        arrayOf(mime), null)
                }
            }
            exportSidecars(ctx, file)
            return true
        } catch (e: Exception) {
            // Remove the pending row so no invisible/partial file remains.
            uri?.let { runCatching { ctx.contentResolver.delete(it, null, null) } }
            return false
        }
    }

    /** Export subtitle/thumbnail sidecars that match the main
     *  file's basename ("Title [tag].en.vtt", "Title [tag].jpg")
     *  alongside it — they used to stay stranded in the app dir
     *  while the video landed in the library without them.
     *  Best-effort: a sidecar failure never fails the main
     *  export, and only exact-basename files are touched. */
    private fun exportSidecars(ctx: Context, main: File) {
        val dir = main.parentFile ?: return
        val base = main.nameWithoutExtension
        val sidecars = dir.listFiles()?.filter { f ->
            f.isFile && f.name != main.name &&
                f.name.startsWith("$base.") &&
                f.extension.lowercase() in setOf(
                    "vtt", "srt", "ass", "ssa",
                    "jpg", "jpeg", "png", "webp")
        } ?: return
        for (f in sidecars) runCatching {
            val ext = f.extension.lowercase()
            val isImage = ext in setOf("jpg", "jpeg", "png", "webp")
            val mime = when (ext) {
                "vtt" -> "text/vtt"; "srt" -> "application/x-subrip"
                "ass", "ssa" -> "text/x-ssa"
                "png" -> "image/png"; "webp" -> "image/webp"
                else -> "image/jpeg"
            }
            val displayName = f.name.replace(
                Regex(""" \[[0-9a-fA-F]{8}](\..+)$"""), "$1")
            if (Build.VERSION.SDK_INT < 29) {
                android.media.MediaScannerConnection.scanFile(
                    ctx, arrayOf(f.absolutePath),
                    arrayOf(mime), null)
                return@runCatching
            }
            val collection = if (isImage)
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val rel = if (isImage) "Pictures/SeB Player"
                else "Download/SeB Player"
            // Already exported (same name + size): skip.
            val exists = runCatching {
                var found = false
                ctx.contentResolver.query(collection,
                    arrayOf(MediaStore.MediaColumns.SIZE),
                    "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND " +
                        "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                    arrayOf(displayName, "$rel%"), null)?.use { c ->
                    while (c.moveToNext())
                        if (c.getLong(0) == f.length()) found = true
                }
                found
            }.getOrDefault(false)
            if (exists) return@runCatching
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, rel)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(collection, values)
                ?: return@runCatching
            try {
                var copied = 0L
                ctx.contentResolver.openOutputStream(uri)?.use { out ->
                    f.inputStream().use { copied = it.copyTo(out) } }
                    ?: error("no output stream")
                if (copied != f.length()) error("short copy")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                if (ctx.contentResolver.update(uri, values,
                        null, null) <= 0) error("publish failed")
            } catch (e: Exception) {
                runCatching {
                    ctx.contentResolver.delete(uri, null, null) }
                throw e
            }
        }
    }
}


/** Probe a format URL's total size with a 1-byte Range GET (CDNs
 *  often reject HEAD but answer 206 + Content-Range), falling
 *  back to HEAD when Range is refused. TikTok/IG CDN URLs 403
 *  without their referer, which used to leave every TikTok
 *  size "unknown". 0 = unknown. */
fun probeFormatSize(u: String, headers: Map<String, String> = emptyMap()): Long {
    if (!u.startsWith("http")) return 0L
    fun open(method: String): java.net.HttpURLConnection =
        (java.net.URL(u).openConnection()
            as java.net.HttpURLConnection).apply {
            connectTimeout = 4000; readTimeout = 4000
            instanceFollowRedirects = true
            requestMethod = method
            setRequestProperty("User-Agent", SOCIAL_UA)
            setRequestProperty("Accept-Encoding", "identity")
            cdnReferer(u)?.let { setRequestProperty("Referer", it) }
            headers.forEach { (k, v) ->
                if (!k.equals("Range", true)) setRequestProperty(k, v) }
            if (method == "GET") setRequestProperty("Range", "bytes=0-0")
        }
    val ranged = runCatching {
        val c = open("GET")
        try {
            val code = c.responseCode
            val total = parseContentRange(
                c.getHeaderField("Content-Range")).second
            when {
                code == 206 && total != null && total > 0 -> total
                // Server ignored Range: Content-Length is the
                // whole file (disconnect before reading it).
                code == 200 -> c.contentLengthLong.coerceAtLeast(0)
                else -> 0L
            }
        } finally { c.disconnect() }
    }.getOrDefault(0L)
    if (ranged > 0) return ranged
    return runCatching {
        val c = open("HEAD")
        try {
            if (c.responseCode in 200..299)
                c.contentLengthLong.coerceAtLeast(0) else 0L
        } finally { c.disconnect() }
    }.getOrDefault(0L)
}

/** Parse yt-dlp --dump-single-json into sheet options. Pure except
 *  optional size probing. Handles TikTok-style formats (height in
 *  resolution/format_note, missing vcodec, filesize absent but
 *  tbr/vbr present), entries[] wrappers (video playlist, image
 *  carousel, or mixed), and single-format top-level url/filesize.
 *  Image entries/formats never become video/audio options. Sizes
 *  are exact, probed, or ≈ from a reported plausible bitrate × sane
 *  duration; otherwise 0 = "size unknown" — never invented. */
fun parseDlInfo(root: org.json.JSONObject, probeSizes: Boolean = false): DlInfo {
    // Size probes run in PARALLEL and are pre-warmed for every
    // candidate format below: sequential probes (4 s timeout
    // each) over every height + audio row made the sheet hang,
    // and the old cap of 4 left most rows "size unknown" even
    // though their CDN answers a Range probe exactly.
    var probeBudget = if (probeSizes) 16 else 0
    val probeFutures = mutableMapOf<String,
        java.util.concurrent.CompletableFuture<Long>>()
    fun probeAsync(u: String, headers: Map<String, String>) {
        if (!probeSizes || u.isBlank() || u in probeFutures ||
            probeBudget <= 0) return
        probeBudget--
        probeFutures[u] = java.util.concurrent.CompletableFuture
            .supplyAsync { probeFormatSize(u, headers) }
    }
    fun probeBudgeted(u: String, headers: Map<String, String>): Long {
        if (!probeSizes || u.isBlank()) return 0L
        probeAsync(u, headers)
        val f = probeFutures[u] ?: return 0L
        return runCatching {
            f.get(6, java.util.concurrent.TimeUnit.SECONDS)
        }.getOrDefault(0L)
    }
    val entriesList: List<org.json.JSONObject> =
        root.optJSONArray("entries")?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        } ?: emptyList()
    fun formatHeight(f: org.json.JSONObject): Int {
        var h = f.optInt("height")
        if (h <= 0) h = Regex("(\\d+)x(\\d+)")
            .find(f.optString("resolution"))
            ?.groupValues?.get(2)?.toIntOrNull() ?: 0
        if (h <= 0) h = Regex("(\\d{3,4})p")
            .find(f.optString("format_note") + " " +
                f.optString("format"))
            ?.groupValues?.get(1)?.toIntOrNull() ?: 0
        return h
    }
    fun entryHasVideo(e: org.json.JSONObject): Boolean {
        if (hasVideoCodec(e.optString("ext"), e.optString("vcodec")))
            return true
        val formats = e.optJSONArray("formats") ?: return false
        for (i in 0 until formats.length()) {
            val f = formats.optJSONObject(i) ?: continue
            if (isVideoFormat(f.optString("ext"),
                    f.optString("vcodec"), formatHeight(f)) ||
                hasVideoCodec(f.optString("ext"),
                    f.optString("vcodec"))) return true
        }
        return false
    }
    var json = root
    if (json.optJSONArray("formats") == null && entriesList.isNotEmpty()) {
        // Formats come from the first VIDEO entry; image entries are
        // collected separately below (all slides, not just entry 0).
        json = entriesList.firstOrNull { entryHasVideo(it) }
            ?: entriesList.firstOrNull {
                it.optJSONArray("formats") != null ||
                    it.optString("url").startsWith("http") }
            ?: root
    }
    var duration = saneDurationSec(json.optLong("duration"))
    if (duration <= 0) {
        val ds = json.optString("duration_string")
        if (ds.isNotBlank()) duration = saneDurationSec(ds.split(':')
            .mapNotNull { it.toLongOrNull() }
            .fold(0L) { acc, v -> acc * 60 + v })
    }
    data class F(val id: String, val ext: String, val height: Int,
                 val width: Int,
                 val fps: Double, val vcodec: String, val acodec: String,
                 val abr: Double, val tbr: Double, var size: Long,
                 var approx: Boolean, val url: String,
                 val headers: Map<String, String>,
                 val watermarked: Boolean = false)
    fun parseFormat(f: org.json.JSONObject): F? {
        val id = f.optString("format_id").ifBlank {
            if (f.optString("url").startsWith("http")) "direct" else "" }
        if (id.isBlank()) return null
        val height = formatHeight(f)
        var width = f.optInt("width")
        if (width <= 0) width = Regex("(\\d+)x(\\d+)")
            .find(f.optString("resolution"))
            ?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val ext = f.optString("ext")
        val vcodec = f.optString("vcodec")
        val acodec = f.optString("acodec")
        val audioOnly = isAudioFormat(ext, acodec, vcodec, height)
        // optDouble is NaN when absent — normalise before any math.
        fun num(d: Double) = if (d.isFinite() && d > 0) d else 0.0
        fun rawSize(key: String): Long {
            val l = f.optLong(key)
            if (l > 0) return l
            val d = f.optDouble(key)
            return if (d.isFinite() && d > 0) d.toLong() else 0L
        }
        var size = saneSizeBytes(rawSize("filesize"), duration, height,
            audioOnly)
        var approx = false
        if (size <= 0) {
            size = saneSizeBytes(rawSize("filesize_approx"), duration,
                height, audioOnly)
            approx = size > 0
        }
        val abr = num(f.optDouble("abr"))
        val rawTbr = num(f.optDouble("tbr"))
            .takeIf { it > 0 } ?: (num(f.optDouble("vbr")) + abr)
        val tbr = if (rawTbr <= maxPlausibleKbps(height, audioOnly))
            rawTbr else 0.0
        if (size <= 0) {
            size = estimateSizeBytes(tbr, duration, height, audioOnly)
            approx = size > 0
        }
        val headers = mutableMapOf<String, String>()
        f.optJSONObject("http_headers")?.let { h ->
            h.keys().forEach { k -> headers[k] = h.optString(k) } }
        return F(id, ext.ifBlank { "mp4" }, height, width,
            num(f.optDouble("fps")),
            vcodec, acodec, abr, tbr, size,
            approx, f.optString("url"), headers,
            watermarked = isWatermarkedFormat(id,
                f.optString("format_note") + " " +
                    f.optString("format")))
    }
    val fs = mutableListOf<F>()
    json.optJSONArray("formats")?.let { formats ->
        for (i in 0 until formats.length())
            formats.optJSONObject(i)?.let { parseFormat(it)?.let(fs::add) }
    }
    if (fs.isEmpty() && json.optString("url").startsWith("http")) {
        // Single-format extractor result (some TikTok/generic pages).
        parseFormat(org.json.JSONObject()
            .put("format_id", json.optString("format_id", "direct"))
            .put("ext", json.optString("ext", "mp4"))
            .put("height", json.optInt("height"))
            .put("width", json.optInt("width"))
            .put("vcodec", json.optString("vcodec"))
            .put("acodec", json.optString("acodec"))
            .put("tbr", json.optDouble("tbr").takeIf { it.isFinite() } ?: 0.0)
            .put("vbr", json.optDouble("vbr").takeIf { it.isFinite() } ?: 0.0)
            .put("abr", json.optDouble("abr").takeIf { it.isFinite() } ?: 0.0)
            .put("filesize", json.optLong("filesize"))
            .put("filesize_approx", json.optLong("filesize_approx"))
            .put("format_note", json.optString("format_note"))
            .put("url", json.optString("url"))
            .put("http_headers", json.optJSONObject("http_headers")
                ?: org.json.JSONObject()))?.let(fs::add)
    }
    // Pre-warm every size probe in parallel: video rows,
    // the best-audio half of merged rows, and audio rows.
    if (probeSizes) fs
        .filter { f -> f.size <= 0 && f.url.isNotBlank() &&
            (isVideoFormat(f.ext, f.vcodec, f.height) ||
                hasVideoCodec(f.ext, f.vcodec) ||
                isAudioFormat(f.ext, f.acodec, f.vcodec, f.height)) }
        // Top qualities first: the probe budget must price the
        // rows the sheet actually shows, not the first formats
        // in extractor order (usually the smallest).
        .sortedWith(compareBy<F> { it.watermarked }
            .thenByDescending {
                qualityDimension(it.width, it.height) }
            .thenByDescending { it.abr }
            .thenByDescending { it.tbr })
        .forEach { probeAsync(it.url, it.headers) }
    fun codecName(c: String) = when {
        c.startsWith("avc") || c.startsWith("h264") -> "H.264"
        c.startsWith("hev") || c.startsWith("hvc") ||
            c.startsWith("bytevc") || c.contains("265") -> "HEVC"
        c.startsWith("vp9") || c.startsWith("vp09") -> "VP9"
        c.startsWith("av01") -> "AV1"
        c.startsWith("mp4a") -> "AAC"
        c.startsWith("opus") -> "Opus"
        c.isBlank() || c == "none" -> ""
        else -> c.substringBefore('.').uppercase()
    }
    fun isVideo(f: F) = isVideoFormat(f.ext, f.vcodec, f.height)
    fun isAudio(f: F) = isAudioFormat(f.ext, f.acodec, f.vcodec, f.height)
    val bestAudio = fs.filter(::isAudio).maxByOrNull { it.abr }
    val video = mutableListOf<DlOption>()
    // Group/label by the SHORT side: portrait 1080x1920 is
    // 1080p (TikTok/Reels/Shorts), never "1920p".
    val heights = fs.filter(::isVideo)
        .groupBy { qualityDimension(it.width, it.height) }
        .entries.sortedByDescending { it.key }.take(8)
    heights.forEach { (q, group) ->
        fun codecRank(c: String) = when {
            c.startsWith("avc") || c.startsWith("h264") -> 3
            c.startsWith("vp9") || c.startsWith("vp09") -> 2
            else -> 1
        }
        // Clean before watermarked at the same quality: a
        // watermarked download_addr must never outrank the
        // clean play_addr just for a better codec/bitrate.
        val f = group.maxWithOrNull(
            compareBy<F>({ if (it.watermarked) 0 else 1 },
                { codecRank(it.vcodec) }, { it.fps }, { it.tbr }))
            ?: return@forEach
        val risky = CodecCompat.assessName(
            codecName(f.vcodec) + if (f.vcodec.contains("10")) " 10bit" else ""
        ).risky
        val h = f.height
        var total = f.size
        var approx = f.approx
        if (f.acodec == "none" && bestAudio != null) {
            // Merged total = video + audio, probing whichever
            // half yt-dlp did not price. The old code skipped
            // probing merged rows entirely, so every YouTube
            // DASH row read "size unknown". A partial sum is
            // still never shown as the total.
            var vSize = f.size
            var aSize = bestAudio.size
            if (vSize <= 0 && probeSizes) {
                vSize = saneSizeBytes(
                    probeBudgeted(f.url, f.headers), duration, h)
                if (vSize > 0) approx = false
            }
            if (aSize <= 0 && probeSizes) {
                aSize = saneSizeBytes(
                    probeBudgeted(bestAudio.url, bestAudio.headers),
                    duration, 0, audioOnly = true)
            }
            total = if (vSize > 0 && aSize > 0) vSize + aSize else 0L
            approx = approx || bestAudio.approx
        } else if (total <= 0 && probeSizes) {
            total = saneSizeBytes(probeBudgeted(f.url, f.headers),
                duration, h); approx = false
        }
        total = saneSizeBytes(total, duration, h)
        val fpsLabel = if (f.fps > 30) " ${f.fps.toInt()}fps" else ""
        video.add(DlOption("v$q", "${q}p$fpsLabel",
            listOf(f.ext.uppercase(), codecName(f.vcodec),
                if (f.watermarked) "watermarked" else "",
                if (risky) "⚠ may not play on this phone" else "✓ compatible",
                if (f.fps > 0) "${f.fps.toInt()} fps" else "")
                .filter { it.isNotBlank() }.joinToString(" • "),
            total,
            // Fallback chain: TikTok/IG format ids are minted
            // per extraction, so the exact id alone often no
            // longer exists when the download re-extracts.
            selector = if (f.acodec == "none")
                mergedSelector(f.id, h)
            else progressiveSelector(f.id, h),
            sizeApprox = approx))
    }
    val heightlessVideo = fs.filter {
        hasVideoCodec(it.ext, it.vcodec) }
    if (video.isEmpty() && heightlessVideo.isNotEmpty()) {
        // Real video codec but no height reported: one Best row.
        // (Image/storyboard/audio-only formats never reach here.)
        val f = heightlessVideo.maxWithOrNull(
            compareBy<F>({ if (it.watermarked) 0 else 1 },
                { maxOf(it.size, (it.tbr * 1000).toLong()) }))!!
        var total = f.size
        var approx = f.approx
        if (f.acodec == "none" && bestAudio != null) {
            var vSize = f.size
            var aSize = bestAudio.size
            if (vSize <= 0 && probeSizes)
                vSize = saneSizeBytes(
                    probeBudgeted(f.url, f.headers),
                    duration, f.height)
            if (aSize <= 0 && probeSizes)
                aSize = saneSizeBytes(
                    probeBudgeted(bestAudio.url, bestAudio.headers),
                    duration, 0, audioOnly = true)
            total = if (vSize > 0 && aSize > 0) vSize + aSize else 0L
            approx = approx || bestAudio.approx
        } else if (total <= 0 && probeSizes) {
            total = saneSizeBytes(probeBudgeted(f.url, f.headers),
                duration, f.height); approx = false
        }
        video.add(DlOption("vbest", "Best",
            "Highest quality available" +
                if (f.watermarked) " • watermarked" else "",
            saneSizeBytes(total, duration, f.height),
            selector = if (f.acodec == "none")
                mergedSelector(f.id, f.height)
            else progressiveSelector(f.id, f.height),
            sizeApprox = approx))
    } else if (video.isNotEmpty()) {
        // Best IS the top row: same selector, same priced size.
        // The old generic bestvideo+bestaudio/best let yt-dlp
        // pick a different (often HEVC) format than the size
        // shown, so Best's MB and playability both lied.
        val top = video.first()
        video.add(0, DlOption("vbest", "Best",
            "Highest quality available • " + top.label,
            top.sizeBytes, selector = top.selector,
            sizeApprox = top.sizeApprox))
    }
    val realAudio = fs.filter(::isAudio)
    val audio = mutableListOf<DlOption>()
    // Synthetic MP3 only when there is real audio/video to convert —
    // never an Audio tab on a photo post.
    if (video.isNotEmpty() || realAudio.isNotEmpty()) {
        // MP3 bitrate follows the drawer's Audio quality setting;
        // label and size estimate must say the same number the
        // extractor will use (panel 3 F1).
        val mp3Kbps = LinkDownloads.audioQualityKbps()
        audio.add(DlOption("mp3", "MP3", "Converted • $mp3Kbps kbps",
            estimateSizeBytes(mp3Kbps.toDouble(), duration, 0,
                audioOnly = true),
            selector = "bestaudio/best", extractAudio = true,
            sizeApprox = true))
    }
    realAudio
        .sortedByDescending { it.abr }
        .distinctBy { it.ext + (it.abr / 16).toInt() }.take(6)
        .forEach { f ->
            var size = f.size; var approx = f.approx
            if (size <= 0 && probeSizes) {
                size = saneSizeBytes(probeBudgeted(f.url, f.headers),
                    duration, 0, audioOnly = true); approx = false
            }
            if (size <= 0) {
                size = estimateSizeBytes(f.abr, duration, 0,
                    audioOnly = true); approx = size > 0
            }
            audio.add(DlOption("a" + f.id,
                f.ext.uppercase() + if (f.abr > 0) " ${f.abr.toInt()} kbps" else "",
                codecName(f.acodec), size,
                selector = audioSelector(f.id), sizeApprox = approx))
        }
    fun subOptions(obj: org.json.JSONObject?, auto: Boolean): List<DlOption> {
        if (obj == null) return emptyList()
        return obj.keys().asSequence().map { lang ->
            val name = runCatching {
                java.util.Locale.forLanguageTag(lang.replace('_', '-'))
                    .getDisplayLanguage(java.util.Locale.ENGLISH)
            }.getOrNull()?.takeIf { it.isNotBlank() && it != lang } ?: lang
            DlOption((if (auto) "as-" else "s-") + lang, name,
                if (auto) "Auto-generated" else "Subtitles",
                subLang = lang, autoSubs = auto)
        }.toList()
    }
    val manual = subOptions(json.optJSONObject("subtitles"), false)
    val auto = subOptions(json.optJSONObject("automatic_captions"), true)
        .filter { a -> manual.none { it.subLang == a.subLang } }
    fun rank(o: DlOption) = when {
        o.subLang?.startsWith("ar") == true -> 0
        o.subLang?.startsWith("en") == true -> 1
        else -> 2
    }
    val subs = if (video.isEmpty() && realAudio.isEmpty()) emptyList()
        else (manual + auto)
            .sortedWith(compareBy<DlOption>(
                { rank(it) }, { it.autoSubs }, { it.label }))
            .take(40)
    val thumb = json.optString("thumbnail").ifBlank {
        val arr = json.optJSONArray("thumbnails")
        var best = ""; var bestW = -1
        if (arr != null) for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val u = t.optString("url"); val w = t.optInt("width")
            if (u.startsWith("http") && w >= bestW) { best = u; bestW = w }
        }
        best
    }
    val images = mutableListOf<String>()
    // Reported size per slide, aligned with [images]
    // (0 = probe later / unknown).
    val imageSizes = mutableListOf<Long>()
    fun addImage(u: String, size: Long = 0L) {
        if (u.startsWith("http") && images.none {
                imageDedupeKey(it) == imageDedupeKey(u) }) {
            images += u
            imageSizes += size.coerceAtLeast(0L)
        }
    }
    run {
        // Every image entry is a carousel slide (all 16, not entry 0).
        // Video entries are skipped: their poster is not a slide.
        // An entry counts as image only on positive evidence (image
        // ext, image format, display_url) — a playlist entry's
        // thumbnail alone must not become a fake "image".
        for (e in entriesList) {
            if (entryHasVideo(e)) continue
            val direct = e.optString("url")
            var bestFormat = ""; var bestFormatW = -1
            var bestFormatSize = 0L
            e.optJSONArray("formats")?.let { formats ->
                for (j in 0 until formats.length()) {
                    val f = formats.optJSONObject(j) ?: continue
                    if (!isImageExt(f.optString("ext"))) continue
                    val u = f.optString("url")
                    val w = f.optInt("width")
                    if (u.startsWith("http") && w >= bestFormatW) {
                        bestFormat = u; bestFormatW = w
                        bestFormatSize = f.optLong("filesize")
                            .takeIf { it > 0 }
                            ?: f.optLong("filesize_approx")
                    }
                }
            }
            var bestThumb = ""; var bestThumbW = -1
            e.optJSONArray("thumbnails")?.let { ths ->
                for (j in 0 until ths.length()) {
                    val th = ths.optJSONObject(j) ?: continue
                    val u = th.optString("url"); val w = th.optInt("width")
                    if (u.startsWith("http") && w >= bestThumbW) {
                        bestThumb = u; bestThumbW = w
                    }
                }
            }
            val display = e.optString("display_url")
            val isImageEntry = isImageExt(e.optString("ext")) ||
                bestFormat.isNotBlank() || display.startsWith("http") ||
                isImageUrl(direct)
            if (!isImageEntry) continue
            addImage(when {
                bestFormat.isNotBlank() -> bestFormat
                direct.startsWith("http") &&
                    (isImageExt(e.optString("ext")) ||
                        isImageUrl(direct)) -> direct
                display.startsWith("http") -> display
                bestThumb.isNotBlank() -> bestThumb
                else -> e.optString("thumbnail")
            }, if (bestFormat.isNotBlank()) bestFormatSize
               else e.optLong("filesize"))
        }
        // Single image post (top-level image ext / image formats).
        if (images.isEmpty() && (isImageExt(json.optString("ext")) ||
                isImageUrl(json.optString("url")))) {
            addImage(json.optString("url"),
                json.optLong("filesize"))
            if (images.isEmpty()) addImage(thumb)
        }
        if (images.isEmpty() && video.isEmpty() &&
            realAudio.isEmpty()) {
            // Image formats on the chosen entry itself.
            json.optJSONArray("formats")?.let { formats ->
                var best = ""; var bestW = -1; var bestSize = 0L
                for (j in 0 until formats.length()) {
                    val f = formats.optJSONObject(j) ?: continue
                    if (!isImageExt(f.optString("ext"))) continue
                    val u = f.optString("url"); val w = f.optInt("width")
                    if (u.startsWith("http") && w >= bestW) {
                        best = u; bestW = w
                        bestSize = f.optLong("filesize")
                    }
                }
                addImage(best, bestSize)
            }
        }
        // Direct images[] array (some extractors / generic pages).
        for (src in listOf(json, root)) {
            val arr = src.optJSONArray("images") ?: continue
            for (i in 0 until arr.length()) {
                val u = arr.optString(i).ifBlank {
                    arr.optJSONObject(i)?.optString("url") ?: "" }
                if (u.startsWith("http"))
                    addImage(u, arr.optJSONObject(i)
                        ?.optLong("filesize") ?: 0L)
            }
        }
        // Photo post with no video formats: distinct thumbnail paths
        // are the carousel slides (video thumb variants share a path
        // stem, so require >=2 clearly different paths).
        if (images.isEmpty() && video.isEmpty() && realAudio.isEmpty()) {
            val paths = mutableSetOf<String>()
            val arr = json.optJSONArray("thumbnails")
            if (arr != null) for (i in 0 until arr.length()) {
                val u = arr.optJSONObject(i)?.optString("url") ?: continue
                if (!u.startsWith("http")) continue
                val path = u.substringBefore('?')
                if (paths.add(path)) addImage(u)
            }
            if (images.size < 2) {
                images.clear(); imageSizes.clear()
            }
        }
    }
    val imageOnly = images.isNotEmpty() && video.isEmpty() &&
        realAudio.isEmpty()
    return DlInfo(json.optString("title")
            .ifBlank { root.optString("title") }
            .ifBlank { json.optString("uploader") }
            .ifBlank { root.optString("uploader") }
            .ifBlank { json.optString("id") },
        thumb.ifBlank { root.optString("thumbnail") },
        if (imageOnly) 0L else duration,
        json.optString("uploader").ifBlank { root.optString("uploader") },
        video,
        if (imageOnly) emptyList() else audio,
        if (imageOnly) emptyList() else subs,
        images, imageSizes)
}


/**
 * Add-a-link card only. The jobs themselves are listed once, in
 * DownloadsHubSection above — repeating them here made every
 * download appear twice on the page. One short hint, one field,
 * quality, two toggles, one button: nothing else.
 */
@Composable
fun LinkDownloaderSection(initialUrl: String = "") {
    val ctx = LocalContext.current
    var url by remember(initialUrl) { mutableStateOf(initialUrl) }
    var quality by remember { mutableStateOf("Best") }
    var subs by remember { mutableStateOf(true) }
    var thumb by remember { mutableStateOf(false) }
    val motion = rememberSebMotion()
    SebCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SebIconTile(Icons.Outlined.Link)
            Spacer(Modifier.width(12.dp))
            SebFitText(Settings.tr("Link downloader", "تنزيل من رابط"),
                16.sp, color = TextMain,
                fontWeight = FontWeight.SemiBold, maxLines = 1,
                modifier = Modifier.weight(1f))
            if (!Offline.isOnline(ctx)) SebPill(
                Settings.tr("Offline", "غير متصل"),
                containerColor = Color.White.copy(alpha = 0.07f),
                contentColor = Amber, borderColor = GoldBorder,
                icon = Icons.Outlined.CloudOff, fontSize = 12.sp,
                minHeight = 30.dp)
        }
        Text(Settings.tr(
            "Paste a link, pick a quality, download. Only content " +
                "you may legally download.",
            "الصق رابطًا، اختر الجودة، ثم نزّل. محتوى يحق لك " +
                "تنزيله فقط."),
            color = TextMuted, fontSize = 13.sp, lineHeight = 18.sp,
            modifier = Modifier.padding(top = 8.dp))
        if (!Offline.isOnline(ctx)) Text(Settings.tr(
            "Offline — the link queues and waits in Downloads.",
            "غير متصل — سيبقى الرابط في قائمة التنزيلات."),
            color = Amber, fontSize = 12.5.sp, lineHeight = 17.sp,
            modifier = Modifier.padding(top = 6.dp))
        // Playback/download card blocked at system level:
        // explain + one tap to the exact settings page.
        notificationBlocker(ctx)?.let { blocker ->
            Spacer(Modifier.height(10.dp))
            Column(Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(14.dp)).background(Bg)
                .border(1.dp, Amber.copy(alpha = 0.55f),
                    RoundedCornerShape(14.dp)).padding(12.dp)) {
                Text(blocker, color = TextMain, fontSize = 12.5.sp,
                    lineHeight = 17.sp)
                TextButton(modifier = Modifier.heightIn(min = 48.dp),
                    onClick = { openNotificationSettings(ctx) }) {
                    SebLabel(Settings.tr("Open notification settings",
                        "فتح إعدادات الإشعارات"),
                        color = Amber, fontSize = 13.sp)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(url, { url = it }, singleLine = true,
            placeholder = { Text(Settings.tr("Paste link here…",
                "الصق الرابط هنا…"), color = TextMuted,
                maxLines = 1) },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Amber,
                unfocusedBorderColor = Color(0xFF3A3428),
                focusedTextColor = TextMain,
                unfocusedTextColor = TextMain,
                focusedContainerColor = Bg,
                unfocusedContainerColor = Bg))
        Spacer(Modifier.height(10.dp))
        // Short labels in equal cells: "Audio MP3" clipped to
        // "Audi…" in a FilterChip; the stored value is unchanged.
        Row(Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Best" to Settings.tr("Best", "الأفضل"),
                "720p" to "720p", "480p" to "480p",
                "Audio MP3" to Settings.tr("Audio", "صوت"))
                .forEach { (value, label) ->
                val selected = quality == value
                Box(Modifier.weight(1f).height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (selected) Amber else Bg)
                    .border(1.dp,
                        if (selected) Amber else GoldBorder,
                        RoundedCornerShape(14.dp))
                    .sebPress(motion) { quality = value },
                    contentAlignment = Alignment.Center) {
                    Text(label,
                        color = if (selected) Color.Black
                            else TextMuted,
                        fontSize = 13.sp,
                        fontWeight = if (selected)
                            FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        // One toggle per row, label never squeezed by the switch.
        listOf(
            Triple(Settings.tr("Subtitles", "ترجمة"), subs,
                { v: Boolean -> subs = v }),
            Triple(Settings.tr("Thumbnail", "الصورة المصغرة"),
                thumb, { v: Boolean -> thumb = v }),
        ).forEachIndexed { i, (label, checked, set) ->
            if (i > 0) Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(14.dp)).background(Bg)
                .border(1.dp, GoldBorder, RoundedCornerShape(14.dp))
                .padding(start = 14.dp, end = 8.dp,
                    top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = TextMain, fontSize = 14.sp,
                    maxLines = 1, modifier = Modifier.weight(1f))
                Switch(checked = checked, onCheckedChange = set,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.Black,
                        checkedTrackColor = Amber,
                        uncheckedThumbColor = TextMuted,
                        uncheckedTrackColor = Card,
                        uncheckedBorderColor = TextMuted))
            }
        }
        val pastedUrl = extractSharedUrl(url)
        if (url.isNotBlank() && pastedUrl == null) Text(
            Settings.tr("No link found — paste the full link.",
                "لم يتم العثور على رابط — الصق الرابط كاملًا."),
            color = Amber, fontSize = 12.5.sp,
            modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(12.dp))
        Button(onClick = {
            if (pastedUrl != null) {
                LinkDownloads.enqueue(ctx, pastedUrl, quality,
                    subs, thumb); url = ""
            }
        }, enabled = pastedUrl != null,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Amber, contentColor = Color.Black,
                disabledContainerColor = Card,
                disabledContentColor = TextMuted)) {
            Icon(Icons.Outlined.Download, null,
                modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            SebLabel(Settings.tr("Download", "تنزيل"),
                fontSize = 14.5.sp)
        }
    }
}

/* ---- Quick download share target (like Seal) ----
   Share a link -> "SeB Quick download" starts the download immediately
   in the background with default settings (Best quality, AR/EN subs),
   progress in a notification, no UI. The normal "SeB Player" share
   target still opens the app/Downloads screen as before. */

private val URL_REGEX = Regex("https?://[^\\s]+")

fun extractSharedUrl(text: String?): String? {
    val raw = (text ?: return null)
        // RTL marks / zero-width junk from Arabic share sheets
        // glued to the URL broke host parsing.
        .replace(Regex("[\\u200e\\u200f\\u202a-\\u202e\\ufeff]"), "")
    fun clean(u: String) = u.trimEnd(
        ')', ']', '}', ',', ';', '.', '!', '"', '\'', '>', '|')
    URL_REGEX.find(raw)?.value?.let { return clean(it) }
    // Bare links shared without scheme: www.… and known
    // platform hosts (vm.tiktok.com/…, instagram.com/reel/…,
    // youtu.be/…, fb.watch/…).
    Regex("www\\.[^\\s]+").find(raw)?.value?.let {
        return "https://" + clean(it)
    }
    Regex("(?:[a-z0-9-]+\\.)*(?:tiktok\\.com|instagram\\.com|" +
        "facebook\\.com|fb\\.watch|youtube\\.com|youtu\\.be|" +
        "x\\.com|twitter\\.com|threads\\.net|reddit\\.com|" +
        "pinterest\\.[a-z.]+|pin\\.it|snapchat\\.com)/[^\\s]*",
        RegexOption.IGNORE_CASE).find(raw)?.value?.let {
        return "https://" + clean(it)
    }
    return null
}

/**
 * The ONE normalization every entry point shares — sheet read,
 * enqueue and the download itself. Extracts the link from
 * share text (prefixed text, bare vm./vt. hosts), strips
 * TikTok share-tracking params (they mint a "different" link
 * per share and can trip the extractor), and folds m./www.
 * TikTok hosts together. Signed CDN URLs are NOT touched:
 * their query is the signature. Null = no link in the text.
 */
fun normalizeSharedUrl(text: String?): String? {
    val raw = extractSharedUrl(text) ?: return null
    if (!isTikTokHost(raw)) return raw
    val noQuery = raw.substringBefore('?')
    val kept = raw.substringAfter('?', "").split('&')
        .filter { kv ->
            val k = kv.substringBefore('=')
            k.isNotBlank() && k !in setOf(
                "_t", "_r", "is_from_webapp", "sender_device",
                "sender_web_id") && !k.startsWith("share_") }
        .joinToString("&")
    val folded = noQuery.replace(
        Regex("^(https?://)m\\.tiktok\\.com/", RegexOption.IGNORE_CASE),
        "$1www.tiktok.com/")
    return (if (kept.isBlank()) folded else "$folded?$kept")
        .removeSuffix("/")
}

/**
 * Why the playback/download notification card cannot appear,
 * or null when it can. This is the part fixable OUTSIDE the
 * frozen PlaybackService: a denied POST_NOTIFICATIONS
 * permission, notifications switched off for the app, or a
 * channel the user/OEM set to importance NONE (an app cannot
 * raise a channel's importance back — only the system
 * settings page can, hence the deep link in Downloads).
 */
fun notificationBlocker(ctx: Context): String? {
    if (Build.VERSION.SDK_INT >= 33 &&
        ctx.checkSelfPermission(
            android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED)
        return "Notifications are off for SeB, so the playback " +
            "card and download progress cannot appear."
    val nm = ctx.getSystemService(NotificationManager::class.java)
        ?: return null
    if (!nm.areNotificationsEnabled())
        return "Notifications are switched off for SeB in system " +
            "settings, so the playback card cannot appear."
    if (Build.VERSION.SDK_INT >= 26) {
        val blocked = listOf("seb_playback_v2", "seb_link_dl_v2")
            .mapNotNull { nm.getNotificationChannel(it) }
            .any { it.importance ==
                NotificationManager.IMPORTANCE_NONE }
        if (blocked)
            return "The playback/download notification channel " +
                "is blocked in system settings."
    }
    return null
}

/** Open the exact system page that unblocks the card. */
fun openNotificationSettings(ctx: Context) {
    runCatching {
        val intent = if (Build.VERSION.SDK_INT >= 26)
            android.content.Intent(
                android.provider.Settings
                    .ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,
                    ctx.packageName)
                .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID,
                    "seb_playback_v2")
        else android.content.Intent(
            android.provider.Settings
                .ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.parse("package:" + ctx.packageName))
        ctx.startActivity(intent.addFlags(
            android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

class QuickDownloadActivity : ComponentActivity() {
    // State, not a val: a second share while this activity is
    // alive arrives via onNewIntent and must RE-EXTRACT the new
    // link (the old code kept showing/downloading the first).
    private var sharedUrl by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        try { onCreateInner() } catch (t: Throwable) {
            runCatching { android.widget.Toast.makeText(this,
                "SeB Quick download couldn't start — open SeB Player > Downloads",
                android.widget.Toast.LENGTH_LONG).show() }
            finish()
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val url = extractFrom(intent)
        if (url == null) {
            android.widget.Toast.makeText(this,
                Settings.tr(
                    "SeB Quick download: no link found in what you shared",
                    "تحميل SeB السريع: مفيش لينك في اللي شاركته"),
                android.widget.Toast.LENGTH_LONG).show()
            return
        }
        // New link: the sheet is keyed by URL below, so this
        // re-reads formats for the new post from scratch.
        sharedUrl = url
    }

    private fun extractFrom(
        intent: android.content.Intent?): String? {
        val text = intent?.getStringExtra(
                android.content.Intent.EXTRA_TEXT)
            ?: intent?.getStringExtra(
                android.content.Intent.EXTRA_SUBJECT)
            ?: intent?.clipData?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.coerceToText(this)?.toString()
            ?: intent?.dataString
        return normalizeSharedUrl(text)
    }

    private fun onCreateInner() {
        // Share-target entry can be the process's first screen:
        // without init, Settings ran on defaults (English, 100%
        // font, Rounded) whatever the user had picked.
        runCatching { Settings.init(this) }
        val url = extractFrom(intent)
        if (url == null) {
            android.widget.Toast.makeText(this,
                Settings.tr(
                    "SeB Quick download: no link found in what you shared",
                    "تحميل SeB السريع: مفيش لينك في اللي شاركته"),
                android.widget.Toast.LENGTH_LONG).show()
            finish(); return
        }
        sharedUrl = url
        setContent {
            SebActivityTheme {
                val current = sharedUrl
                if (current != null) key(current) {
                    DownloadSheet(pageUrl = current, pageTitle = "",
                        onDismiss = { finish() },
                        onOpenDownloads = {
                            // The Downloads button must actually
                            // queue the download: it used to start
                            // the service with alreadyQueued=true
                            // and enqueue NOTHING, then toast
                            // "Download started".
                            LinkDownloads.enqueue(this, current,
                                "Best", subs = true, thumb = false)
                            android.widget.Toast.makeText(this,
                                Settings.tr(
                                    "Download started — progress in notifications",
                                    "التحميل بدأ — التقدم في الإشعارات"),
                                android.widget.Toast.LENGTH_SHORT)
                                .show()
                            finish()
                        })
                }
            }
        }
    }
}

/** Foreground service (dataSync) keeping a quick download alive while
    the app UI is closed; per-job progress notifications are posted by LinkDownloads;
    this service only keeps the process alive (its own FGS id 7101). */
class LinkDownloadService : android.app.Service() {
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var startedAt = 0L
    private var wakeLock: android.os.PowerManager.WakeLock? = null
    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null
    private fun acquireLocks() {
        // Screen-off must not stall a background download (the
        // torrent service already held these; link downloads
        // silently froze when the phone slept).
        runCatching {
            if (wakeLock?.isHeld != true) {
                val pm = getSystemService(
                    android.os.PowerManager::class.java)
                wakeLock = pm?.newWakeLock(
                    android.os.PowerManager.PARTIAL_WAKE_LOCK,
                    "SeBPlayer:link-downloads")?.apply {
                    setReferenceCounted(false)
                    acquire(6 * 60 * 60 * 1000L)
                }
            }
        }
        runCatching {
            if (wifiLock?.isHeld != true) {
                val wm = applicationContext.getSystemService(
                    android.net.wifi.WifiManager::class.java)
                @Suppress("DEPRECATION")
                wifiLock = wm?.createWifiLock(
                    android.net.wifi.WifiManager.WIFI_MODE_FULL,
                    "SeBPlayer:link-downloads")?.apply {
                    setReferenceCounted(false); acquire()
                }
            }
        }
    }
    private val tick = object : Runnable {
        override fun run() {
            val active = LinkDownloads.bgWork > 0 ||
                LinkDownloads.jobs.any {
                it.status == "Queued" || it.status.startsWith("Starting") ||
                it.status.startsWith("Downloading") ||
                // Merge/extract is still work: stopping the FGS
                // here dropped wake/wifi locks mid-merge.
                it.status.startsWith("Finishing") ||
                it.status.startsWith("Retrying") }
            if (active) acquireLocks()
            if (!active && System.currentTimeMillis() - startedAt > 5_000) {
                stopForeground(STOP_FOREGROUND_DETACH)
                stopSelf()
                return
            }
            handler.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: android.content.Intent?) = null

    override fun onStartCommand(intent: android.content.Intent?, flags: Int, startId: Int): Int {
        // FGS start can throw on Android 14/15 (type/quota/background
        // rules): never let that crash-loop the app.
        try { return onStartCommandInner(intent) }
        catch (t: Throwable) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            runCatching { stopSelf() }
            return START_NOT_STICKY
        }
    }

    private fun onStartCommandInner(intent: android.content.Intent?): Int {
        startedAt = System.currentTimeMillis()
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm?.createNotificationChannel(
            NotificationChannel("seb_link_dl_v2", "Link downloads",
                NotificationManager.IMPORTANCE_DEFAULT))
        // ONE notification per job: the foreground-service
        // notification uses the job's own notification id, so every
        // progress update replaces it in place (no duplicate
        // "Starting…" + "Queued" pair).
        val jobId = intent?.getStringExtra("jobId") ?: ""
        val jobTitle = intent?.getStringExtra("jobTitle") ?: ""
        val notifId = if (jobId.isBlank()) 7101
            else LinkDownloads.jobNotificationId(jobId)
        val notif = NotificationCompat.Builder(this, "seb_link_dl_v2")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("SeB Player download")
            .setContentText((jobTitle.ifBlank { "Link download" }) +
                " — Queued")
            .setOngoing(true).setProgress(100, 0, false)
            .setOnlyAlertOnce(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(notifId, notif,
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(notifId, notif)
        if (intent?.getBooleanExtra("alreadyQueued", false) != true)
            intent?.getStringExtra("url")?.let { url ->
                LinkDownloads.enqueue(this, url, "Best", subs = true, thumb = false)
            }
        // Process-death restart (intent null): restore persisted
        // jobs; interrupted ones re-queue and resume automatically.
        LinkDownloads.restore(this)
        acquireLocks()
        if (LinkDownloads.jobs.any {
                it.status == "Queued" && it.kind == "link" })
            LinkDownloads.kickQueue(this)
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 1000)
        return START_STICKY
    }

    /** Android 15 dataSync FGS time cap — stop cleanly (see DownloadService). */
    override fun onTimeout(startId: Int, fgsType: Int) {
        super.onTimeout(startId, fgsType)
        // Persist queue state so a restart resumes, not restarts.
        runCatching { LinkDownloads.persist(this) }
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        runCatching { LinkDownloads.persist(this) }
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        wakeLock = null; wifiLock = null
        super.onDestroy()
    }
}

class LinkCancelReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: android.content.Intent) {
        val id = intent.getStringExtra("jobId") ?: return
        LinkDownloads.restore(ctx)
        val job = LinkDownloads.jobs.firstOrNull { it.id == id } ?: return
        when (intent.action) {
            "com.ksra.sebplayer.DL_PAUSE" -> LinkDownloads.pause(job, ctx)
            else -> LinkDownloads.cancel(job, ctx)
        }
    }
}

package com.ksra.sebplayer

import android.content.Context
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import java.io.File
import java.net.URLDecoder

/**
 * Codec compatibility guard: never silently download a version this
 * phone cannot play (the Backrooms HEVC Main10 lesson). Parses the
 * release name, checks the phone's real hardware decoders, and gives
 * the UI a plain-language verdict + badge.
 */
object CodecCompat {
    data class Assessment(
        val codecLabel: String,   // "HEVC 10-bit", "x264", "AV1", "" unknown
        val risky: Boolean,       // hardware likely cannot play it
        val warning: String       // plain-language, "" when compatible
    ) {
        val badge: String get() = when {
            codecLabel.isBlank() -> ""
            risky -> "⚠ $codecLabel · may not play on this phone"
            else -> "✓ $codecLabel · compatible"
        }
    }

    private fun has(name: String, vararg pats: String): Boolean =
        pats.any { Regex("(?i)(^|[^a-z0-9])$it([^a-z0-9]|$)").containsMatchIn(name) }

    /** Hardware decoder support, cached (MediaCodecList is slow-ish). */
    @Volatile private var cached: Triple<Boolean, Boolean, Boolean>? = null
    // (hevcMain, hevcMain10, av1) hardware support at 1080p
    private fun hardware(): Triple<Boolean, Boolean, Boolean> {
        cached?.let { return it }
        var hevc = false; var hevc10 = false; var av1 = false
        runCatching {
            for (info in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
                if (info.isEncoder) continue
                // Software decoders (OMX.google.*, c2.android.*) must
                // NOT count as hardware: they suppress the warning on
                // exactly the weak phones it exists for.
                val hw = if (android.os.Build.VERSION.SDK_INT >= 29)
                    runCatching { info.isHardwareAccelerated }
                        .getOrDefault(false)
                else !info.name.startsWith("OMX.google", true) &&
                    !info.name.startsWith("c2.android", true) &&
                    !info.name.contains("ffmpeg", true)
                if (!hw) continue
                for (type in info.supportedTypes) {
                    val caps = runCatching { info.getCapabilitiesForType(type) }
                        .getOrNull() ?: continue
                    val sizeOk = runCatching {
                        caps.videoCapabilities?.isSizeSupported(1920, 1080) == true
                    }.getOrDefault(false)
                    if (!sizeOk) continue
                    when (type.lowercase()) {
                        "video/hevc" -> {
                            hevc = true
                            // HEVCProfileMain10 = 2, Main10HDR10 = 4096
                            if (caps.profileLevels.any { it.profile == 2 || it.profile == 4096 })
                                hevc10 = true
                        }
                        "video/av01" -> av1 = true
                    }
                }
            }
        }
        return Triple(hevc, hevc10, av1).also { cached = it }
    }

    /** Assess a release/file name (magnet dn, torrent title, file name). */
    fun assessName(name: String): Assessment {
        val n = name.replace('_', ' ')
        val (hwHevc, hwHevc10, hwAv1) = hardware()
        val is10 = has(n, "10bits?", "10-bit", "main ?10", "hdr10\\+?", "dolby ?vision", "dv")
        return when {
            has(n, "av1", "av01") -> Assessment("AV1", !hwAv1,
                if (!hwAv1) "This is AV1 — your phone has no AV1 hardware " +
                    "decoder, so it may stutter or not play. An x264 version " +
                    "plays smoothly." else "")
            has(n, "x265", "h\\.?265", "hevc") -> {
                val label = if (is10) "HEVC 10-bit" else "HEVC"
                val risky = if (is10) !hwHevc10 else !hwHevc
                Assessment(label, risky,
                    if (risky) "This is $label — your phone's hardware may " +
                        "not play it (black screen, audio only). SeB will " +
                        "try software decoding, but an x264 version is the " +
                        "safe choice." else "")
            }
            has(n, "x264", "h\\.?264", "avc") -> Assessment("x264", false, "")
            has(n, "vp9", "vp09") -> Assessment("VP9", false, "")
            else -> Assessment("", false, "")
        }
    }

    /** Display name inside a magnet link (dn=), or "". */
    fun magnetName(magnet: String): String {
        val q = magnet.substringAfter("magnet:?", "")
        for (part in q.split('&')) {
            if (part.startsWith("dn=")) return runCatching {
                URLDecoder.decode(part.substring(3), "UTF-8")
            }.getOrDefault("")
        }
        return ""
    }

    fun assessMagnet(magnet: String): Assessment = assessName(magnetName(magnet))

    /**
     * Plain codec/profile label from the REAL track format (codecs
     * string + mime), never from the release name: the Backrooms
     * file was named H.264 but was HEVC Main10, and the name-based
     * label hid the cause. Unknown codecs fall back to the raw
     * codecs/mime string instead of an invented name.
     */
    fun codecLabelFor(codecs: String?, mime: String?): String {
        val c = (codecs ?: "").lowercase()
        val m = (mime ?: "").lowercase()
        return when {
            // hvc1.2 / hev1.2 = HEVC Main10, .1 = Main, .3 = Main
            // Still Picture; profile is the first field after the tag.
            c.startsWith("hvc1.2") || c.startsWith("hev1.2") ||
                c.startsWith("hvc1.4") || c.startsWith("hev1.4") ->
                "HEVC Main10"
            c.startsWith("hvc1") || c.startsWith("hev1") ||
                m == "video/hevc" -> "HEVC"
            c.startsWith("av01") || m == "video/av01" -> "AV1"
            c.startsWith("avc1.64") || c.startsWith("avc3.64") ->
                "H.264 High"
            c.startsWith("avc1.4d") || c.startsWith("avc3.4d") ->
                "H.264 Main"
            c.startsWith("avc1.42") || c.startsWith("avc3.42") ->
                "H.264 Baseline"
            c.startsWith("avc1") || c.startsWith("avc3") ||
                m == "video/avc" -> "H.264"
            c.startsWith("vp09") || m == "video/x-vnd.on2.vp9" -> "VP9"
            c.startsWith("vp08") || m == "video/x-vnd.on2.vp8" -> "VP8"
            c.startsWith("mp4v") || m == "video/mp4v-es" -> "MPEG-4"
            c.isNotBlank() -> codecs!!.trim()
            m.isNotBlank() -> m.substringAfter('/').uppercase()
            else -> ""
        }
    }

    /**
     * One plain diagnostics line for the real video track:
     * "Video: HEVC Main10 · 1920×1080 · 23.98 fps · 8.2 Mbps".
     * Unknown fields are omitted, never guessed; "" when nothing
     * about the track is known yet.
     */
    fun describeVideo(codecs: String?, mime: String?, width: Int,
                      height: Int, frameRate: Float, bitrate: Int): String {
        val parts = mutableListOf<String>()
        codecLabelFor(codecs, mime).takeIf { it.isNotBlank() }
            ?.let { parts += it }
        if (width > 0 && height > 0) parts += "$width×$height"
        if (frameRate > 1f) parts +=
            "%.2f".format(java.util.Locale.US, frameRate)
                .trimEnd('0').trimEnd('.') + " fps"
        if (bitrate > 0) parts += if (bitrate >= 1_000_000)
            "%.1f Mbps".format(java.util.Locale.US,
                bitrate / 1_000_000.0)
        else "${bitrate / 1000} kbps"
        return if (parts.isEmpty()) "" else
            "Video: " + parts.joinToString(" · ")
    }

    /**
     * Probe a downloaded file's real video codec (MediaExtractor) and
     * assess it; falls back to the file name when probing fails.
     */
    fun assessFile(file: File): Assessment {
        val probed = runCatching {
            val ex = MediaExtractor()
            try {
                ex.setDataSource(file.absolutePath)
                var result: Assessment? = null
                for (i in 0 until ex.trackCount) {
                    val f = ex.getTrackFormat(i)
                    val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                    if (!mime.startsWith("video/")) continue
                    val profile = if (f.containsKey(MediaFormat.KEY_PROFILE))
                        f.getInteger(MediaFormat.KEY_PROFILE) else -1
                    val (hwHevc, hwHevc10, hwAv1) = hardware()
                    result = when (mime.lowercase()) {
                        "video/hevc" -> {
                            val is10 = profile == 2 || profile == 4096 ||
                                has(file.name, "10bits?", "hdr")
                            val label = if (is10) "HEVC 10-bit" else "HEVC"
                            val risky = if (is10) !hwHevc10 else !hwHevc
                            Assessment(label, risky,
                                if (risky) "Downloaded, but this is $label — " +
                                    "your phone's hardware may not play it. " +
                                    "SeB will try software decoding; an x264 " +
                                    "version is the safe choice." else "")
                        }
                        "video/av01" -> Assessment("AV1", !hwAv1,
                            if (!hwAv1) "Downloaded, but this is AV1 — your " +
                                "phone may not play it smoothly." else "")
                        "video/avc" -> Assessment("x264", false, "")
                        else -> Assessment(mime.substringAfter('/').uppercase(),
                            false, "")
                    }
                    break
                }
                result
            } finally { ex.release() }
        }.getOrNull()
        return probed ?: assessName(file.name)
    }
}
/**
 * Black-video watchdog policy (v2.7.0, Backrooms lesson): a video
 * track that is READY and playing but has rendered NO first frame
 * is a failure even when position advances and audio/subtitles
 * play — that is exactly a hardware decoder silently producing
 * black (HEVC Main10 on weak phones). The old watchdog treated
 * "position > 1.5s" as proof of picture and never fell back.
 * Only a rendered frame proves a picture. Pure + unit-tested;
 * the activity owns timing/stages, this owns the verdict.
 */
object BlackVideoGuard {
    /** READY + wants to play + video track + no frame = black. */
    fun isBlackVideo(ready: Boolean, playWhenReady: Boolean,
                     hasVideoTrack: Boolean,
                     frameRendered: Boolean): Boolean =
        ready && playWhenReady && hasVideoTrack && !frameRendered

    /**
     * Whether the watchdog should count this second as failing.
     * Audio-only (tracks known, no video track, READY) never
     * fails; ended/frame-rendered never fail; buffering/idle
     * without a frame still counts (slow-start protection is the
     * caller's grace window, and only playWhenReady seconds are
     * counted there, so a user pause never triggers anything).
     */
    fun isFailing(ready: Boolean, ended: Boolean,
                  tracksKnown: Boolean, hasVideoTrack: Boolean,
                  frameRendered: Boolean): Boolean {
        if (ended || frameRendered) return false
        if (ready && tracksKnown && !hasVideoTrack) return false
        return !ready || hasVideoTrack || !tracksKnown
    }
}

/**
 * Single source of truth for player-core facts that only the
 * SERVICE-side ExoPlayer can know authoritatively (v2.7.1).
 *
 * Why: PlayerActivity talks to a MediaController. Its
 * onRenderedFirstFrame/onVideoSizeChanged callbacks are session
 * forwards, and the v2.7.0 trial (Backrooms / Love / Blue Is The
 * Warmest Color all black, portrait, S logo, no poster) showed
 * the UI making poster/watchdog/orientation decisions from
 * controller-side guesses while the real decoder state lived in
 * PlaybackService. The service now publishes the real facts here
 * from an AnalyticsListener on the actual ExoPlayer (same
 * process), and the activity renders from this snapshot:
 * first-frame, decoder name, software/hardware, video size,
 * surface attachment, decoder generation (bumped on every
 * decoder rebuild so the UI can rebind its surface).
 */
object PlayerCoreState {
    data class Snapshot(
        val mediaId: String = "",
        val decoderName: String = "",
        val softwareDecoder: Boolean = false,
        val codecLabel: String = "",
        val width: Int = 0,
        val height: Int = 0,
        val fps: Float = 0f,
        val bitrate: Int = 0,
        /** Media whose frame the real decoder actually rendered. */
        val firstFrameMediaId: String = "",
        val firstFrameAtElapsedMs: Long = 0L,
        /** +1 per decoder rebuild; UI rebinds surface on change. */
        val decoderGeneration: Int = 0,
        val surfaceAttached: Boolean = false,
        /** Render path the service last received a surface for:
         *  "surface" (SurfaceView) / "texture" (TextureView) / ""
         *  (none yet). Diagnostics must name the path: a black
         *  picture on one path is the other path's cue. */
        val renderPath: String = "",
        /** UI-published visible/pixel truth, e.g.
         *  "VISIBLE/NONE proof=true pixelProof=true". */
        val pixelState: String = "",
        /** UI-published repair ladder state, e.g.
         *  "done=REBIND,SWITCH_PATH last=SWITCH_PATH". */
        val repairState: String = "",
        val lastError: String = "",
        /** Frames processed late (software-decoder load gauge,
         *  code169): rising fast = FFmpeg not keeping up. */
        val frameOffsetCount: Int = 0
    )

    var snapshot by androidx.compose.runtime.mutableStateOf(Snapshot())
        private set

    fun update(transform: (Snapshot) -> Snapshot) {
        snapshot = transform(snapshot)
    }

    fun frameRenderedFor(mediaId: String): Boolean =
        mediaId.isNotEmpty() && snapshot.firstFrameMediaId == mediaId
}

/**
 * Player diagnostics log API (v2.7.1) — for other workstreams /
 * Health Check / support. In-memory ring (last 200 lines) plus
 * an append-only file `filesDir/player-diagnostics.log`
 * (capped ~256 KB, rewritten from the ring when it grows past).
 * Media ids are hashed, never logged raw (Vault titles/paths
 * must not leak into a shareable log).
 *
 * Read API: [logLines] (oldest→newest), [snapshotLine] (one-line
 * current core state), [logFile] (the on-disk file to share).
 * Write API: [record] — safe from any thread, file IO on a
 * single daemon thread, never blocks playback/UI.
 */
object PlayerDiagnostics {
    private const val MAX_LINES = 200
    private const val MAX_FILE_BYTES = 256 * 1024L
    private val lock = Any()
    private val lines = ArrayDeque<String>()
    // Bumped by clear(): queued writes from before a clear must
    // not resurrect the deleted log file.
    private var generation = 0
    private val io = java.util.concurrent.Executors
        .newSingleThreadExecutor { r ->
            Thread(r, "seb-player-diag").apply { isDaemon = true }
        }

    fun hashId(mediaId: String?): String =
        if (mediaId.isNullOrEmpty()) "-"
        else "%08x".format(mediaId.hashCode())

    fun record(ctx: Context?, event: String, detail: String = "") {
        val stamp = java.text.SimpleDateFormat(
            "yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.US)
            .format(java.util.Date())
        val line = if (detail.isBlank()) "$stamp $event"
            else "$stamp $event $detail"
        val snapshotLines: List<String>
        val gen: Int
        synchronized(lock) {
            lines.addLast(line)
            while (lines.size > MAX_LINES) lines.removeFirst()
            snapshotLines = lines.toList()
            gen = generation
        }
        val app = ctx?.applicationContext ?: return
        io.execute {
            if (synchronized(lock) { gen != generation })
                return@execute
            runCatching {
                val f = logFile(app)
                if (f.length() > MAX_FILE_BYTES) {
                    f.writeText(snapshotLines.joinToString("\n") + "\n")
                } else {
                    f.appendText(line + "\n")
                }
            }
        }
    }

    fun logLines(): List<String> = synchronized(lock) { lines.toList() }

    /** Drop in-memory + on-disk player log (Diagnostics Clear).
     *  Synchronous delete so an immediate re-read sees it gone;
     *  the generation bump stops queued pre-clear writes. */
    fun clear(ctx: Context) {
        synchronized(lock) { lines.clear(); generation++ }
        runCatching { logFile(ctx.applicationContext).delete() }
    }

    fun logFile(ctx: Context): java.io.File =
        java.io.File(ctx.filesDir, "player-diagnostics.log")

    /** One-line current truth, e.g. for Health Check / stats. */
    fun snapshotLine(): String {
        val s = PlayerCoreState.snapshot
        return buildString {
            append("media=").append(hashId(s.mediaId))
            append(" decoder=").append(s.decoderName.ifBlank { "?" })
            append(if (s.softwareDecoder) " (software)" else " (hardware-first)")
            if (s.codecLabel.isNotBlank()) append(" codec=").append(s.codecLabel)
            if (s.width > 0) append(" ").append(s.width).append('x')
                .append(s.height)
            if (s.fps > 1f) append(" ").append(
                "%.2f".format(java.util.Locale.US, s.fps)).append("fps")
            if (s.bitrate > 0) append(" ").append(s.bitrate / 1000)
                .append("kbps")
            append(" surface=").append(s.surfaceAttached)
            append(" render=").append(s.renderPath.ifBlank { "?" })
            if (s.pixelState.isNotBlank())
                append(" pixel=").append(s.pixelState)
            if (s.repairState.isNotBlank())
                append(" repair=").append(s.repairState)
            append(" firstFrame=").append(
                s.firstFrameMediaId.isNotEmpty() &&
                    s.firstFrameMediaId == s.mediaId)
            append(" gen=").append(s.decoderGeneration)
            append(" frameOffset=").append(s.frameOffsetCount)
            if (s.lastError.isNotBlank()) append(" error=").append(s.lastError)
        }
    }
}

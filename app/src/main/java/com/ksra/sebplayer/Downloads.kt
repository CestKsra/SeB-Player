package com.ksra.sebplayer

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

/** Notification/deep-link request to open the Downloads page. */
object DownloadsOpenRequest {
    var seq by mutableIntStateOf(0)
    fun request() { seq++ }
}

/**
 * Completion integrity gate shared by torrent + link downloads.
 *
 * A download is only "complete" when the file on disk exists, is
 * non-empty, matches the expected size exactly (torrent file size /
 * HTTP Content-Length, when known) and — for containers Android can
 * probe — actually contains a playable track: a video (or audio)
 * track, a positive duration and at least one readable sample.
 * Anything else is incomplete/corrupt and must surface as a plain
 * error with a repair/retry option, never as a silent "Done"
 * (the Backrooms black-screen lesson: a finished-looking file that
 * was codec-risky and possibly incomplete).
 *
 * [evaluate] and friends are pure so they are unit-tested off-device;
 * [probeFile]/[probeUri] are the thin MediaExtractor shell.
 */
object DownloadVerification {
    enum class Outcome {
        OK, MISSING, EMPTY, SIZE_MISMATCH, UNREADABLE, NO_VIDEO, NO_AUDIO,
        NO_DURATION, NO_SAMPLE
    }

    /** What probing found. [expectedBytes] <= 0 means "size unknown". */
    data class Probe(
        val exists: Boolean,
        val sizeBytes: Long,
        val expectedBytes: Long = 0L,
        val durationUs: Long = -1L,
        val hasVideo: Boolean = false,
        val hasAudio: Boolean = false,
        val videoMime: String = "",
        val videoProfile: Int = -1,
        val hasSample: Boolean = false,
        val probeFailed: Boolean = false
    )

    data class Verdict(val outcome: Outcome, val message: String = "") {
        val ok: Boolean get() = outcome == Outcome.OK
    }

    fun sizeMatches(actualBytes: Long, expectedBytes: Long): Boolean =
        expectedBytes <= 0L || actualBytes == expectedBytes

    /** Exact HTTP completeness: a clean EOF short of (or past) the
     *  promised Content-Length is a truncated/corrupt transfer, not
     *  a finished file. Unknown length (chunked) can only check > 0.
     *  Callers must request identity encoding so the byte count and
     *  Content-Length describe the same bytes. */
    fun httpComplete(doneBytes: Long, totalBytes: Long): Boolean =
        doneBytes > 0L && sizeMatches(doneBytes, totalBytes)

    /** Containers MediaExtractor can reliably probe. For the rest
     *  (avi/wmv/flv/ts…) an exact-size file is accepted on size alone
     *  rather than false-failing a complete download. */
    fun probeRequiredFor(fileName: String): Boolean =
        fileName.substringAfterLast('.', "").lowercase() in setOf(
            "mp4", "m4v", "mkv", "webm", "mov", "3gp",
            "mp3", "m4a", "aac", "ogg", "opus", "flac", "wav")

    fun evaluate(
        probe: Probe,
        requireVideo: Boolean,
        requireAudio: Boolean = false,
        probeRequired: Boolean = true
    ): Verdict {
        if (!probe.exists)
            return Verdict(Outcome.MISSING,
                "The downloaded file is missing.")
        if (probe.sizeBytes <= 0L)
            return Verdict(Outcome.EMPTY,
                "The downloaded file is empty.")
        if (!sizeMatches(probe.sizeBytes, probe.expectedBytes))
            return Verdict(Outcome.SIZE_MISMATCH,
                if (probe.sizeBytes < probe.expectedBytes)
                    "This download is incomplete — " +
                        "${Updater.fmtMB(probe.sizeBytes)} of " +
                        "${Updater.fmtMB(probe.expectedBytes)} arrived."
                else
                    "This file doesn't match the expected size, so it " +
                        "may be corrupt.")
        if ((requireVideo || requireAudio) && probeRequired) {
            if (probe.probeFailed)
                return Verdict(Outcome.UNREADABLE,
                    "This file can't be read as " +
                        (if (requireVideo) "video" else "audio") +
                        " — it may be incomplete or corrupt.")
            if (requireVideo && !probe.hasVideo)
                return Verdict(Outcome.NO_VIDEO,
                    "This file has no video track — it may be " +
                        "incomplete or corrupt.")
            if (requireAudio && !probe.hasAudio)
                return Verdict(Outcome.NO_AUDIO,
                    "This file has no audio track — it may be " +
                        "incomplete or corrupt.")
            if (probe.durationUs <= 0L)
                return Verdict(Outcome.NO_DURATION,
                    "This file has no playable duration — it may be " +
                        "incomplete or corrupt.")
            if (!probe.hasSample)
                return Verdict(Outcome.NO_SAMPLE,
                    "No playable frames could be read from this " +
                        "file — it may be incomplete or corrupt.")
        }
        return Verdict(Outcome.OK)
    }

    /** Book files must really be books: an HTML error page saved as
     *  .epub/.pdf is a failed download, not a library book. */
    fun bookMagicOk(fileName: String, header: ByteArray): Boolean =
        when (fileName.substringAfterLast('.', "").lowercase()) {
            // EPUB is a zip; PDF starts with %PDF.
            "epub" -> header.size >= 2 &&
                header[0] == 'P'.code.toByte() &&
                header[1] == 'K'.code.toByte()
            "pdf" -> header.size >= 4 &&
                String(header, 0, 4, Charsets.US_ASCII) == "%PDF"
            else -> header.isNotEmpty()
        }

    /**
     * Plain completion line. A codec-risky file is downloaded, but
     * the line must never claim it will play: it warns and points at
     * the x264 version instead.
     */
    fun completedStatus(
        base: String,
        codecRisky: Boolean,
        codecWarning: String
    ): String = if (!codecRisky) base else {
        val warn = codecWarning.ifBlank {
            "This file's codec may not play on this phone."
        }
        val x264 = if (warn.contains("x264", ignoreCase = true)) ""
            else " An x264 version is the safe choice."
        "$base ⚠ $warn$x264"
    }

    fun probeFile(file: File, expectedBytes: Long = 0L): Probe {
        if (!file.isFile)
            return Probe(exists = false, sizeBytes = 0L,
                expectedBytes = expectedBytes, probeFailed = true)
        return probeInternal(file.length(), expectedBytes,
            openExtractor = { it.setDataSource(file.absolutePath) },
            openRetriever = { it.setDataSource(file.absolutePath) })
    }

    fun probeUri(
        ctx: Context, uri: Uri, sizeBytes: Long, expectedBytes: Long = 0L
    ): Probe = probeInternal(sizeBytes, expectedBytes,
        openExtractor = { it.setDataSource(ctx, uri, null) },
        openRetriever = { it.setDataSource(ctx, uri) })

    private fun probeInternal(
        sizeBytes: Long,
        expectedBytes: Long,
        openExtractor: (MediaExtractor) -> Unit,
        openRetriever: (MediaMetadataRetriever) -> Unit
    ): Probe {
        var durationUs = -1L
        var hasVideo = false
        var hasAudio = false
        var videoMime = ""
        var videoProfile = -1
        var hasSample = false
        var probeFailed = false
        val extractor = MediaExtractor()
        try {
            openExtractor(extractor)
            var sampleTrack = -1
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (format.containsKey(MediaFormat.KEY_DURATION)) {
                    val d = runCatching {
                        format.getLong(MediaFormat.KEY_DURATION)
                    }.getOrDefault(-1L)
                    if (d > durationUs) durationUs = d
                }
                when {
                    mime.startsWith("video/") -> {
                        hasVideo = true
                        if (videoMime.isBlank()) {
                            videoMime = mime
                            videoProfile = if (format.containsKey(
                                    MediaFormat.KEY_PROFILE))
                                runCatching {
                                    format.getInteger(MediaFormat.KEY_PROFILE)
                                }.getOrDefault(-1)
                            else -1
                        }
                        if (sampleTrack < 0) sampleTrack = i
                    }
                    mime.startsWith("audio/") -> {
                        hasAudio = true
                        if (sampleTrack < 0) sampleTrack = i
                    }
                }
            }
            if (sampleTrack >= 0) {
                // Header alone is not playable: at least one real
                // sample must be readable (catches header-only /
                // truncated files whose size happens to look right).
                hasSample = runCatching {
                    extractor.selectTrack(sampleTrack)
                    extractor.readSampleData(
                        java.nio.ByteBuffer.allocate(64 * 1024), 0) > 0
                }.getOrDefault(false)
            }
        } catch (e: Exception) {
            probeFailed = true
        } finally {
            runCatching { extractor.release() }
        }
        if (!probeFailed && durationUs <= 0L) {
            // Some MKVs carry no per-track duration; the container
            // duration from the retriever is the fallback before we
            // call a complete file corrupt.
            val retriever = MediaMetadataRetriever()
            try {
                openRetriever(retriever)
                val ms = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: -1L
                if (ms > 0) durationUs = ms * 1000L
            } catch (e: Exception) {
                // Keep durationUs <= 0: evaluate() decides.
            } finally {
                runCatching { retriever.release() }
            }
        }
        return Probe(
            exists = true, sizeBytes = sizeBytes,
            expectedBytes = expectedBytes, durationUs = durationUs,
            hasVideo = hasVideo, hasAudio = hasAudio,
            videoMime = videoMime, videoProfile = videoProfile,
            hasSample = hasSample, probeFailed = probeFailed)
    }
}

/**
 * Link downloads + the app-update download, one equal card each.
 * Torrents are NOT repeated here: TorrentScreen lists them once as
 * full cards below. Hidden entirely when there is nothing to show,
 * so the page never stacks an empty "Downloads" box over the add
 * controls. Music/podcast/audiobook files land in their library
 * sections; completed items here open in the player.
 */
@Composable
fun DownloadsHubSection(onPlay: (url: String, title: String) -> Unit) {
    val ctx = LocalContext.current
    val linkJobs = LinkDownloads.jobs
    LaunchedEffect(Unit) { LinkDownloads.restore(ctx); UpdateDownload.restore(ctx) }
    // Empty section stays hidden; it appears the moment a link or
    // update download exists (background progress + resume live here).
    if (linkJobs.isEmpty() && !UpdateDownload.hasJob) return

    // Section inside the downloads hub: it inherits the host
    // screen background, so no spec background layer here —
    // spec tokens/type only (Vault §16 row + count line).
    Column(Modifier.fillMaxWidth().sebCardSurface(rememberSebMetrics())
        .padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SebFitText(Settings.tr("Your downloads", "تنزيلاتك"), 15.sp, color = TextMain,
                fontWeight = FontWeight.SemiBold, maxLines = 1)
            Spacer(Modifier.weight(1f))
            val active = linkJobs.count {
                it.status == "Queued" || it.status.startsWith("Downloading") ||
                    it.status.startsWith("Starting") ||
                    it.status.startsWith("Retrying") ||
                    it.status.startsWith("Finishing") } +
                if (UpdateDownload.status == "Downloading") 1 else 0
            if (active > 0) Text((if (Settings.isArabic) "$active قيد التنزيل"
                else "$active downloading").uppercase(),
                style = SebSpecType.count, color = Amber)
        }
        // ---- app update download (background) ----
        if (UpdateDownload.hasJob) {
            Column(Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(SebSpec.RadiusRow))
                .background(SebSpec.RowFill)
                .border(1.dp, SebSpec.RowBorder,
                    RoundedCornerShape(SebSpec.RadiusRow))
                .padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(72.dp).height(52.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Amber.copy(alpha = 0.13f)),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.SystemUpdate, null, tint = Amber,
                            modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("SeB Player update " +
                            "v${UpdateDownload.manifest?.versionName}",
                            style = SebSpecType.rowName,
                            color = TextMain, fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Text("${UpdateDownload.status} · " +
                            "${UpdateDownload.progress}%",
                            color = TextMuted, fontSize = 12.sp,
                            maxLines = if (UpdateDownload.status
                                    .startsWith("Paused") ||
                                UpdateDownload.status
                                    .startsWith("Failed")) 3 else 1)
                        if (UpdateDownload.totalBytes > 0)
                            Text("${Updater.fmtMB(UpdateDownload.doneBytes)} of " +
                                Updater.fmtMB(UpdateDownload.totalBytes),
                                color = TextMuted, fontSize = 12.sp,
                                maxLines = 1)
                    }
                }
                if (UpdateDownload.status == "Downloading" ||
                    UpdateDownload.status.startsWith("Paused")) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { UpdateDownload.progress / 100f },
                        color = Amber,
                        trackColor = TextMuted.copy(alpha = 0.3f),
                        modifier = Modifier.fillMaxWidth())
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    when {
                        UpdateDownload.status == "Downloading" -> {
                            TextButton(modifier = Modifier.weight(1f), onClick = {
                                UpdateDownload.pause(ctx) }) {
                                Text(Settings.tr("Pause", "إيقاف مؤقت"), color = Amber, fontSize = 12.sp) }
                            TextButton(modifier = Modifier.weight(1f), onClick = {
                                UpdateDownload.cancel(ctx) }) {
                                Text(Settings.tr("Cancel", "إلغاء"), color = Color(0xFFFF8A80),
                                    fontSize = 12.sp) }
                        }
                        UpdateDownload.status == "Ready" &&
                            UpdateDownload.apk?.exists() == true ->
                            TextButton(modifier = Modifier.weight(1f), onClick = {
                                UpdateDownload.apk?.let {
                                    runCatching { Updater.install(ctx, it, UpdateDownload.manifest) } }
                            }) { Text(Settings.tr("Install update", "تثبيت التحديث"), color = Amber,
                                fontSize = 12.sp) }
                        UpdateDownload.status == "Ready" -> {
                            // Stale Ready: APK deleted since download.
                            TextButton(modifier = Modifier.weight(1f), onClick = {
                                UpdateDownload.resume(ctx) }) {
                                Text(Settings.tr("Download again", "تنزيل مجددًا"), color = Amber,
                                    fontSize = 12.sp) }
                            TextButton(modifier = Modifier.weight(1f), onClick = {
                                UpdateDownload.cancel(ctx) }) {
                                Text(Settings.tr("Cancel", "إلغاء"), color = Color(0xFFFF8A80),
                                    fontSize = 12.sp) }
                        }
                        else -> {
                            TextButton(modifier = Modifier.weight(1f), onClick = {
                                UpdateDownload.resume(ctx) }) {
                                Text(Settings.tr("Resume / Retry", "استئناف / إعادة"), color = Amber,
                                    fontSize = 12.sp) }
                            TextButton(modifier = Modifier.weight(1f), onClick = {
                                UpdateDownload.cancel(ctx) }) {
                                Text(Settings.tr("Cancel", "إلغاء"), color = Color(0xFFFF8A80),
                                    fontSize = 12.sp) }
                        }
                    }
                }
            }
        }
        // ---- link downloads ----
        linkJobs.forEach { job ->
            // Stale Done: finished badge but the file is gone
            // (deleted/moved since). Images/subtitles-only land
            // outside job.file, so they are exempt. A stale Done
            // must read as missing + Retry, never sit as "Done"
            // with no Play and a 0-size detail.
            val staleDone = job.status.startsWith("Done") &&
                job.kind != "images" && !job.subsOnly &&
                job.file?.exists() != true
            val kindLabel = when {
                job.subsOnly -> "Subtitles"
                job.kind == "images" -> "Images"
                job.kind == "audio" || job.extractAudio -> "Audio"
                job.kind == "file" -> "File"
                else -> "Video"
            }
            val title = job.displayTitle.ifBlank {
                runCatching { java.net.URI(job.url).host ?: "Link download" }
                    .getOrDefault("Link download") }
            Column(Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(SebSpec.RadiusRow))
                .background(SebSpec.RowFill)
                .border(1.dp, SebSpec.RowBorder,
                    RoundedCornerShape(SebSpec.RadiusRow))
                .padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Real thumbnail (source art or downloaded frame),
                    // never a bare link icon when art exists.
                    val thumbUrl = LinkDownloads.thumbnailUrl(job.url)
                    var thumbBmp by remember(job.id, job.file) {
                        mutableStateOf<android.graphics.Bitmap?>(null) }
                    LaunchedEffect(job.id, job.file) {
                        thumbBmp = kotlinx.coroutines.withContext(
                            kotlinx.coroutines.Dispatchers.IO) {
                            runCatching {
                                when {
                                    job.file?.exists() == true -> {
                                        val r = android.media.MediaMetadataRetriever()
                                        try {
                                            r.setDataSource(job.file!!.absolutePath)
                                            r.getFrameAtTime(1_000_000)
                                        } finally { r.release() }
                                    }
                                    thumbUrl.isNotBlank() &&
                                        Offline.isOnline(ctx) ->
                                        decodeSampled(netBytesCapped(thumbUrl), 320)
                                    else -> null
                                }
                            }.getOrNull()
                        }
                    }
                    Box(Modifier.width(72.dp).height(52.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Amber.copy(alpha = 0.13f)),
                        contentAlignment = Alignment.Center) {
                        val tb = thumbBmp
                        if (tb != null) androidx.compose.foundation.Image(
                            tb.asImageBitmap(), title,
                            Modifier.fillMaxSize(),
                            contentScale = androidx.compose.ui.layout
                                .ContentScale.Crop)
                        else Icon(Icons.Outlined.Link, null, tint = Amber,
                            modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("\u2068" + title + "\u2069",
                            style = SebSpecType.rowName,
                            color = TextMain, fontSize = 15.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        // Codec warnings / failure reasons must be
                        // readable in full, never ellipsised away.
                        Text(if (staleDone)
                            "File missing — tap Retry to download it again"
                            else job.status, color = TextMuted,
                            fontSize = 12.sp,
                            maxLines = if (job.status.contains("⚠") ||
                                job.status.startsWith("Failed") ||
                                job.status.startsWith("Paused") ||
                                job.status.contains("offline", true))
                                3 else 1,
                            overflow = TextOverflow.Ellipsis)
                        // Accurate MB: finished file size, else
                        // done-of-total while downloading, else
                        // an honest unknown — never blank-then-
                        // invented, never a partial sum as total.
                        val sizeDetail = when {
                            job.file?.takeIf {
                                it.exists() && it.length() > 0 } != null ->
                                formatSizeBytes(job.file!!.length())
                            job.expectedBytes > 0 ->
                                formatSizeBytes(job.doneBytes) +
                                    " of " +
                                    (if (job.expectedApprox)
                                        "at least " else "") +
                                    formatSizeBytes(job.expectedBytes)
                            job.doneBytes > 0 ->
                                formatSizeBytes(job.doneBytes) +
                                    " • size unknown"
                            job.status.startsWith("Downloading") ||
                                job.status == "Queued" ||
                                job.status.startsWith("Starting") ->
                                "size unknown"
                            else -> ""
                        }
                        val detail = listOf(kindLabel, job.quality,
                            sizeDetail)
                            .filter { it.isNotBlank() }
                            .distinct().joinToString(" · ")
                        if (detail.isNotBlank())
                            Text(detail, color = TextMuted,
                                fontSize = 12.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                    }
                }
                if (!staleDone && job.progress in 0.001f..0.999f) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(progress = { job.progress },
                        color = Amber, trackColor = TextMuted.copy(alpha = 0.3f),
                        modifier = Modifier.fillMaxWidth())
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    when {
                        job.status == "Queued" ||
                            job.status.startsWith("Downloading") ||
                            job.status.startsWith("Starting") ||
                            job.status.startsWith("Retrying") ||
                            job.status.startsWith("Finishing") -> {
                            TextButton(modifier = Modifier.weight(1f), onClick = { LinkDownloads.pause(job, ctx) }) {
                                Text(Settings.tr("Pause", "إيقاف مؤقت"), color = Amber, fontSize = 12.sp) }
                            TextButton(modifier = Modifier.weight(1f), onClick = { LinkDownloads.cancel(job, ctx) }) {
                                Text(Settings.tr("Cancel", "إلغاء"), color = Color(0xFFFF8A80),
                                    fontSize = 12.sp) }
                        }
                        job.status.startsWith("Paused") ||
                            job.status.startsWith("Failed") ||
                            job.status.startsWith("Cancelled") -> {
                            TextButton(modifier = Modifier.weight(1f), onClick = { LinkDownloads.retry(ctx, job) }) {
                                Text(Settings.tr("Resume / Retry", "استئناف / إعادة"), color = Amber,
                                    fontSize = 12.sp) }
                            TextButton(modifier = Modifier.weight(1f), onClick = { LinkDownloads.remove(job, ctx) }) {
                                Text(Settings.tr("Delete", "حذف"), color = Color(0xFFFF8A80),
                                    fontSize = 12.sp) }
                        }
                        staleDone -> {
                            TextButton(modifier = Modifier.weight(1f), onClick = { LinkDownloads.retry(ctx, job) }) {
                                Text(Settings.tr("Retry", "إعادة المحاولة"), color = Amber,
                                    fontSize = 12.sp) }
                            TextButton(modifier = Modifier.weight(1f), onClick = { LinkDownloads.remove(job, ctx) }) {
                                Text(Settings.tr("Remove", "إزالة"), color = TextMuted, fontSize = 12.sp) }
                        }
                        job.status.startsWith("Done") -> {
                            // Play only for playable video: audio /
                            // book-file / image / subtitle jobs land
                            // in their own libraries (status says
                            // where), opening them in the video
                            // player was a broken Done action.
                            if (job.file?.exists() == true &&
                                job.kind == "link" && !job.extractAudio &&
                                !job.subsOnly)
                                TextButton(modifier = Modifier.weight(1f), onClick = {
                                    onPlay(Uri.fromFile(job.file).toString(),
                                        job.file!!.name)
                                }) { Icon(Icons.Outlined.PlayArrow, null, tint = Amber,
                                    modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                SebLabel(Settings.tr("Play", "تشغيل"), color = Amber, fontSize = 13.sp) }
                            TextButton(modifier = Modifier.weight(1f), onClick = { LinkDownloads.remove(job, ctx) }) {
                                Text(Settings.tr("Remove", "إزالة"), color = TextMuted, fontSize = 12.sp) }
                        }
                    }
                }
            }
        }
    }
}

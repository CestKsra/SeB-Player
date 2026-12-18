package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v2.7.2 chunk E: download-path root causes. Pure-helper tests
 * (Range resume decisions, image magic, storage fit, yt-dlp
 * overall progress, torrent wanted/error mapping) plus source
 * guards that each path actually uses them.
 */
class DownloadPathsV272Test {

    @Test fun rangeResumeDecisions() {
        // Exact resume.
        assertEquals(RangeDecision.RESUME,
            rangeDecision(206, 500, 500, 1000, 1000))
        // Server ignored Range -> restart from zero, never splice.
        assertEquals(RangeDecision.RESTART,
            rangeDecision(200, 500, null, null, 1000))
        // 416 with exact size = already complete.
        assertEquals(RangeDecision.COMPLETE,
            rangeDecision(416, 1000, null, null, 1000))
        assertEquals(RangeDecision.RESTART,
            rangeDecision(416, 500, null, null, 1000))
        // Wrong offset / missing Content-Range -> retry, not append.
        assertEquals(RangeDecision.RETRY,
            rangeDecision(206, 500, 0, 1000, 1000))
        assertEquals(RangeDecision.RETRY,
            rangeDecision(206, 500, null, null, 1000))
        // Total changed under us -> restart.
        assertEquals(RangeDecision.RESTART,
            rangeDecision(206, 500, 500, 2000, 1000))
        assertEquals(RangeDecision.RETRY,
            rangeDecision(503, 500, null, null, 1000))
    }

    @Test fun contentRangeParsing() {
        assertEquals(500L to 1000L,
            parseContentRange("bytes 500-999/1000"))
        assertEquals(500L to null,
            parseContentRange("bytes 500-999/*"))
        assertEquals(null to null, parseContentRange(null))
        assertEquals(null to null, parseContentRange("garbage"))
    }

    @Test fun imageMagicRejectsErrorPages() {
        assertTrue(imageMagicOk("jpg",
            byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0)))
        assertFalse(imageMagicOk("jpg", "<html>".toByteArray()))
        assertTrue(imageMagicOk("png",
            byteArrayOf(0x89.toByte(), 'P'.code.toByte(),
                'N'.code.toByte(), 'G'.code.toByte())))
        assertFalse(imageMagicOk("png", "<html>".toByteArray()))
        assertTrue(imageMagicOk("webp",
            "RIFFxxxxWEBP".toByteArray()))
        assertFalse(imageMagicOk("webp",
            "RIFFxxxxWAVE".toByteArray()))
    }

    @Test fun storageFitAndErrorText() {
        val mb = 1024L * 1024
        assertTrue(storageFits(100 * mb, 50 * mb))
        assertFalse(storageFits(60 * mb, 50 * mb))
        assertFalse(storageFits(1 * mb, -1))
        assertTrue(isStorageErrorText("No space left on device"))
        assertTrue(isStorageErrorText("ENOSPC"))
        assertFalse(isStorageErrorText("connection reset"))
        assertTrue(isNetworkErrorText("Unable to resolve host"))
        assertTrue(isNetworkErrorText("HTTP 503"))
        assertFalse(isNetworkErrorText("HTTP 404"))
    }

    @Test fun ytProgressIsMonotonicAcrossStreams() {
        // Video stream 0..80, audio 80..97, merge 98, done 100.
        assertEquals(0.40f, overallYtProgress(0, 2, 50f, false), 0.001f)
        assertEquals(0.80f, overallYtProgress(0, 2, 100f, false), 0.001f)
        assertEquals(0.80f, overallYtProgress(1, 2, 0f, false), 0.001f)
        assertEquals(0.97f, overallYtProgress(1, 2, 100f, false), 0.001f)
        assertEquals(0.98f, overallYtProgress(1, 2, 100f, true), 0.001f)
        assertEquals(0.485f, overallYtProgress(0, 1, 50f, false), 0.001f)
        // Never backwards at the stream boundary.
        assertTrue(overallYtProgress(1, 2, 0f, false) >=
            overallYtProgress(0, 2, 100f, false))
    }

    @Test fun torrentWantedAndErrors() {
        val files = listOf(
            TorrentFileEntry(0, "sample.mp4", 10, 0, true),
            TorrentFileEntry(1, "film.mkv", 1000, 10, true),
            TorrentFileEntry(2, "subs.srt", 5, 1010, false))
        // Empty wanted = default pick everywhere (was all/none).
        assertEquals(setOf(1), effectiveWantedIndices(files, emptySet()))
        assertEquals(setOf(0, 2),
            effectiveWantedIndices(files, setOf(0, 2, 99)))
        assertTrue(torrentErrorMessage("No space left on device")
            .contains("Not enough storage"))
        assertTrue(torrentErrorMessage("Permission denied")
            .contains("can't write"))
        assertEquals(400L, torrentSpaceNeeded(1000, 600, false))
        assertEquals(1400L, torrentSpaceNeeded(1000, 600, true))
        assertEquals(1000L, torrentSpaceNeeded(1000, 5000, true))
    }

    @Test fun friendlyErrorsDoNotMisclassify() {
        // "message"/"storage" contain "age" — must not become
        // an age-restriction error.
        assertFalse(LinkDownloads.friendlyDownloadError(
            Exception("error message from extractor"))
            .contains("sign-in"))
        assertTrue(LinkDownloads.friendlyDownloadError(
            Exception("No space left on device"))
            .contains("Not enough storage"))
        assertTrue(LinkDownloads.friendlyDownloadError(
            Exception("Sign in to confirm your age"))
            .contains("sign-in"))
    }

    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return candidates.firstOrNull { it.exists() }?.readText()
            ?: error("source not found: $name")
    }

    @Test fun linkPathsUseResumeOfflineAndKindDispatch() {
        val l = source("LinkDownloader.kt")
        // Direct jobs retry through their own path.
        assertTrue(l.contains("startDirect(ctx, job)"))
        assertTrue(l.contains("kind = \"images\""))
        assertTrue(l.contains("kind = \"audio\""))
        assertTrue(l.contains("kind = \"file\""))
        // Range resume + partial kept on pause (no tmp.delete in
        // the pause/cancel branches of the direct loops).
        assertTrue(l.contains("streamResumable"))
        assertTrue(l.contains("\"Range\", \"bytes=\$have-\""))
        assertFalse(l.contains("tmp.delete()\n                                        return@launch"))
        // Offline queue + auto-requeue, image verification.
        assertTrue(l.contains("waitOnline"))
        // One automatic retry only, then it parks (code84:
        // a dead link must not loop restore->fail->requeue).
        assertTrue(l.contains("job.autoRetries < 1"))
        assertTrue(l.contains("imageMagicOk(ext"))
        assertTrue(l.contains("inJustDecodeBounds"))
        assertTrue(l.contains("job.imageDone"))
        // Overall progress + merge phase + captured filepath.
        assertTrue(l.contains("overallYtProgress("))
        assertTrue(l.contains("postProcessing = true"))
        assertTrue(l.contains("SEB_FILE:"))
        // Service locks so screen-off does not stall downloads.
        assertTrue(l.contains("SeBPlayer:link-downloads"))
    }

    @Test fun updaterStorageGenerationAndAutoResume() {
        val u = source("Updater.kt")
        assertTrue(u.contains("isStorageErrorText"))
        assertTrue(u.contains("autoResumeWanted"))
        assertTrue(u.contains("generation"))
        assertTrue(u.contains("parseContentRange"))
        assertTrue(u.contains("onServiceTimeout"))
        // Progress resumes from the .part size, not 0%.
        assertTrue(u.contains("part.length().coerceAtMost(m.sizeBytes)"))
    }

    @Test fun torrentErrorStateAndServiceControls() {
        val t = source("Torrent.kt")
        assertTrue(t.contains("s.errorCode()"))
        assertTrue(t.contains("totalWantedDone()"))
        assertTrue(t.contains("downloadPayloadRate()"))
        assertTrue(t.contains("effectiveWantedIndices("))
        assertTrue(t.contains("fun pauseAll()"))
        assertTrue(t.contains("fun resumeAll()"))
        val d = source("DownloadService.kt")
        assertTrue(d.contains("ACTION_PAUSE_ALL"))
        assertTrue(d.contains("ACTION_RESUME_ALL"))
        assertTrue(d.contains("lastNotifKey"))
    }
}

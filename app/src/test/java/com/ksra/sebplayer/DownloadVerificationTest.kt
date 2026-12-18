package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v2.7.0 worker D: a download is complete only when the file on
 * disk matches the expected size and probes playable. Pure-logic
 * tests for [DownloadVerification] plus source guards that the
 * torrent/link completion paths actually call the gate before
 * marking Done / notifying / exporting.
 */
class DownloadVerificationTest {
    private fun probe(
        exists: Boolean = true,
        size: Long = 1_000_000L,
        expected: Long = 1_000_000L,
        durationUs: Long = 3_600_000_000L,
        hasVideo: Boolean = true,
        hasAudio: Boolean = true,
        hasSample: Boolean = true,
        probeFailed: Boolean = false
    ) = DownloadVerification.Probe(
        exists = exists, sizeBytes = size, expectedBytes = expected,
        durationUs = durationUs, hasVideo = hasVideo,
        hasAudio = hasAudio, videoMime = "video/hevc",
        videoProfile = 2, hasSample = hasSample,
        probeFailed = probeFailed)

    @Test fun completePlayableVideoPasses() {
        val v = DownloadVerification.evaluate(probe(), requireVideo = true)
        assertTrue(v.ok)
        assertEquals(DownloadVerification.Outcome.OK, v.outcome)
    }

    @Test fun missingAndEmptyNeverComplete() {
        assertEquals(DownloadVerification.Outcome.MISSING,
            DownloadVerification.evaluate(
                probe(exists = false, size = 0), requireVideo = true).outcome)
        assertEquals(DownloadVerification.Outcome.EMPTY,
            DownloadVerification.evaluate(
                probe(size = 0, expected = 0), requireVideo = true).outcome)
    }

    @Test fun sizeMismatchEitherDirectionFails() {
        val short = DownloadVerification.evaluate(
            probe(size = 999_999), requireVideo = true)
        assertEquals(DownloadVerification.Outcome.SIZE_MISMATCH,
            short.outcome)
        assertTrue(short.message.contains("incomplete"))
        val over = DownloadVerification.evaluate(
            probe(size = 1_000_001), requireVideo = true)
        assertEquals(DownloadVerification.Outcome.SIZE_MISMATCH,
            over.outcome)
        // Unknown expected size: size alone cannot fail it.
        assertTrue(DownloadVerification.evaluate(
            probe(expected = 0), requireVideo = true).ok)
    }

    @Test fun unprobeableOrTracklessVideoFails() {
        assertEquals(DownloadVerification.Outcome.UNREADABLE,
            DownloadVerification.evaluate(
                probe(probeFailed = true), requireVideo = true).outcome)
        assertEquals(DownloadVerification.Outcome.NO_VIDEO,
            DownloadVerification.evaluate(
                probe(hasVideo = false), requireVideo = true).outcome)
        assertEquals(DownloadVerification.Outcome.NO_DURATION,
            DownloadVerification.evaluate(
                probe(durationUs = -1), requireVideo = true).outcome)
        assertEquals(DownloadVerification.Outcome.NO_SAMPLE,
            DownloadVerification.evaluate(
                probe(hasSample = false), requireVideo = true).outcome)
    }

    @Test fun audioAndNonProbeContainers() {
        assertTrue(DownloadVerification.evaluate(
            probe(hasVideo = false), requireVideo = false,
            requireAudio = true).ok)
        assertEquals(DownloadVerification.Outcome.NO_AUDIO,
            DownloadVerification.evaluate(
                probe(hasVideo = false, hasAudio = false),
                requireVideo = false, requireAudio = true).outcome)
        // AVI/WMV: MediaExtractor cannot probe, exact size decides.
        assertFalse(DownloadVerification.probeRequiredFor("film.avi"))
        assertTrue(DownloadVerification.probeRequiredFor("film.mkv"))
        assertTrue(DownloadVerification.probeRequiredFor("song.mp3"))
        assertTrue(DownloadVerification.evaluate(
            probe(probeFailed = true, hasVideo = false),
            requireVideo = true, probeRequired = false).ok)
        // …but a short AVI is still incomplete.
        assertFalse(DownloadVerification.evaluate(
            probe(size = 10, probeFailed = true),
            requireVideo = true, probeRequired = false).ok)
    }

    @Test fun httpCompletenessIsExact() {
        assertTrue(DownloadVerification.httpComplete(100, 100))
        assertFalse(DownloadVerification.httpComplete(99, 100))
        assertFalse(DownloadVerification.httpComplete(101, 100))
        assertFalse(DownloadVerification.httpComplete(0, 100))
        assertFalse(DownloadVerification.httpComplete(0, -1))
        // Chunked/unknown length can only require non-empty.
        assertTrue(DownloadVerification.httpComplete(100, -1))
    }

    @Test fun bookMagicRejectsErrorPages() {
        assertTrue(DownloadVerification.bookMagicOk(
            "book.epub", byteArrayOf('P'.code.toByte(),
                'K'.code.toByte(), 3, 4)))
        assertTrue(DownloadVerification.bookMagicOk(
            "book.pdf", "%PDF-1.7".toByteArray()))
        assertFalse(DownloadVerification.bookMagicOk(
            "book.epub", "<html>".toByteArray()))
        assertFalse(DownloadVerification.bookMagicOk(
            "book.pdf", "<html>".toByteArray()))
    }

    @Test fun codecRiskyStatusWarnsAndSuggestsX264() {
        val risky = DownloadVerification.completedStatus(
            "Done ✓ in your library", codecRisky = true,
            codecWarning = "This is HEVC 10-bit — your phone may " +
                "not play it.")
        assertTrue(risky.contains("⚠"))
        assertTrue(risky.contains("x264"))
        val safe = DownloadVerification.completedStatus(
            "Done ✓ in your library", codecRisky = false,
            codecWarning = "")
        assertEquals("Done ✓ in your library", safe)
    }

    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return candidates.firstOrNull { it.exists() }?.readText()
            ?: error("source not found: $name")
    }

    @Test fun torrentVerifiesBeforeCompleteNotifyExport() {
        val t = source("Torrent.kt")
        val poll = t.substringAfter("private fun pollEntry")
        val verifyAt = poll.indexOf("verifyWantedFiles(entry)")
        val notifyAt = poll.indexOf("notifyCompleted(entry)")
        val exportAt = poll.indexOf("exportCompleted(entry)")
        assertTrue(verifyAt in 0 until notifyAt)
        assertTrue(verifyAt < exportAt)
        // Sticky flags alone never complete an entry again.
        assertTrue(t.contains("failVerification"))
        assertTrue(t.contains("forceRecheck()"))
        assertTrue(t.contains("entry.verifyFailed"))
        // Export copies must be exact-size, not merely not-short.
        assertTrue(t.contains("copied != file.sizeBytes"))
        assertFalse(t.contains("copied < file.sizeBytes"))
        assertFalse(t.contains("onDisk.length() < file.sizeBytes"))
    }

    @Test fun linkDownloadsVerifyBeforeDone() {
        val l = source("LinkDownloader.kt")
        assertTrue(l.contains("DownloadVerification.httpComplete"))
        assertTrue(l.contains("DownloadVerification.evaluate"))
        assertTrue(l.contains("CodecCompat.assessFile(main)"))
        assertTrue(l.contains("copied != file.length()"))
        // Partial image sets and missing restored files are failures.
        assertTrue(l.contains("only \$done of"))
        assertTrue(l.contains("downloaded file is missing"))
        val d = source("Downloads.kt")
        assertTrue(d.contains("job.status.contains(\"⚠\")"))
    }
}

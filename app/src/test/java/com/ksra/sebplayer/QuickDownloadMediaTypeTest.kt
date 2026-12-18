package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Quick Download media-type regression: an Instagram image carousel
 * (16 slides) showed Video/Audio/Subtitles tabs priced Best ~107 MB /
 * 1080p ~97 MB / 720p ~54 MB from an invented 180 s duration.
 * org.json is not on the unit-test classpath, so parseDlInfo itself
 * is guarded by source checks and its pure helpers are tested here.
 */
class QuickDownloadMediaTypeTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        val f = candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")
        return f.readText()
    }

    @Test fun imageFormatsAreNeverVideoOrAudio() {
        // Carousel slide as yt-dlp reports it: jpg, height 1080,
        // vcodec blank or "none".
        assertFalse(isVideoFormat("jpg", "", 1080))
        assertFalse(isVideoFormat("jpg", "none", 1080))
        assertFalse(isVideoFormat("webp", "avc1.640028", 1350))
        assertFalse(hasVideoCodec("png", "avc1.640028"))
        assertFalse(isAudioFormat("jpg", "mp4a.40.2", "none", 1080))
        assertTrue(isImageExt("JPEG"))
        assertFalse(isImageExt("mp4"))
        assertTrue(isImageUrl("https://cdn.example/p.jpg?sig=abc"))
        assertFalse(isImageUrl("https://cdn.example/v.mp4?sig=abc"))
    }

    @Test fun realVideoFormatsStillDetected() {
        assertTrue(isVideoFormat("mp4", "avc1.640028", 1080))
        assertTrue(isVideoFormat("webm", "vp09.00.40.08", 720))
        // Missing vcodec (TikTok-style) trusted only for video ext.
        assertTrue(isVideoFormat("mp4", "", 720))
        assertFalse(isVideoFormat("mp4", "none", 720))
        assertFalse(isVideoFormat("mp4", "avc1", 0))
        assertTrue(hasVideoCodec("mp4", "avc1"))
        assertTrue(isAudioFormat("m4a", "mp4a.40.2", "none", 0))
        assertFalse(isAudioFormat("mp4", "mp4a.40.2", "avc1", 1080))
    }

    @Test fun absurdSizesBecomeUnknown() {
        val mb = 1_048_576L
        // 107 MB in 15 s at 1080p implies ~60 Mbps: unreliable.
        assertEquals(0L, saneSizeBytes(107 * mb, 15, 1080))
        assertEquals(0L, saneSizeBytes(54 * mb, 5, 720))
        // Absurdly small for the duration is also unreliable.
        assertEquals(0L, saneSizeBytes(1_000, 600, 720))
        // Plausible exact sizes are kept, incl. unknown duration.
        assertEquals(20 * mb, saneSizeBytes(20 * mb, 60, 1080))
        assertEquals(20 * mb, saneSizeBytes(20 * mb, 0, 1080))
        assertEquals(0L, saneSizeBytes(0, 60, 1080))
        assertEquals(0L, saneSizeBytes(-5, 60, 1080))
        // Audio ceiling is far lower than video.
        assertEquals(0L, saneSizeBytes(500 * mb, 180, 0,
            audioOnly = true))
    }

    @Test fun estimatesNeedReportedPlausibleBitrateAndDuration() {
        assertEquals(101_250_000L,
            estimateSizeBytes(4500.0, 180, 1080))
        assertEquals(1_440_000L,
            estimateSizeBytes(192.0, 60, 0, audioOnly = true))
        // Missing/implausible inputs -> unknown, never invented.
        assertEquals(0L, estimateSizeBytes(4500.0, 0, 1080))
        assertEquals(0L, estimateSizeBytes(0.0, 180, 1080))
        assertEquals(0L, estimateSizeBytes(Double.NaN, 180, 1080))
        assertEquals(0L, estimateSizeBytes(50_000.0, 180, 1080))
        assertEquals(0L, estimateSizeBytes(99_999.0, 180, 0,
            audioOnly = true))
        assertEquals(0L, saneDurationSec(0))
        assertEquals(0L, saneDurationSec(-5))
        assertEquals(0L, saneDurationSec(999_999))
        assertEquals(3600L, saneDurationSec(3600))
    }

    @Test fun imageOnlyInfoAndUnknownSizeLabel() {
        val carousel = DlInfo("post", "https://x/1.jpg", 0, "user",
            emptyList(), emptyList(), emptyList(),
            (1..16).map { "https://x/$it.jpg" })
        assertTrue(carousel.isImageOnly)
        assertTrue(carousel.hasAnything)
        assertEquals(16, carousel.images.size)
        val video = carousel.copy(
            video = listOf(DlOption("v1080", "1080p", "MP4")))
        assertFalse(video.isImageOnly)
        assertEquals("size unknown",
            DlOption("vbest", "Best", "").sizeLabel)
        assertTrue(DlOption("v1080", "1080p", "",
            sizeBytes = 20_000_000, sizeApprox = true)
            .sizeLabel.startsWith("≈"))
    }

    @Test fun parserClassifiesEntriesAndNeverInventsSizes() {
        val s = source("LinkDownloader.kt")
        // Photo posts must return entries instead of erroring out.
        assertTrue(s.contains("--ignore-no-formats-error"))
        assertTrue(s.contains("entryHasVideo"))
        assertTrue(s.contains("isImageExt(e.optString(\"ext\"))"))
        assertTrue(s.contains("val imageOnly = images.isNotEmpty()"))
        // No typical-rate fabrication anywhere in the parser.
        assertFalse(s.contains("typicalKbps"))
        assertFalse(s.contains("estimate(h)"))
        assertFalse(s.contains("estimate(720)"))
        // Synthetic MP3 only with real audio/video.
        assertTrue(s.contains(
            "if (video.isNotEmpty() || realAudio.isNotEmpty())"))
    }

    @Test fun sheetHasNoFallbackTabsOrInventedSizes() {
        val s = source("Browser.kt")
        assertFalse(s.contains("fallbackVideo"))
        assertFalse(s.contains("fallbackAudio"))
        assertFalse(s.contains("fallbackSubs"))
        assertFalse(s.contains("estDuration"))
        assertFalse(s.contains("else 180L"))
        // Tabs only for real content; plain error + Retry otherwise.
        assertTrue(s.contains(
            "if (loadingInfo || info == null) emptyList()"))
        assertTrue(s.contains("Couldn't read this link"))
        assertTrue(s.contains("retryTick++"))
        assertTrue(s.contains("Text(opt.sizeLabel"))
        // Carousel select some/all stays available.
        assertTrue(s.contains("Select all"))
        assertTrue(s.contains("image(s)"))
    }
}

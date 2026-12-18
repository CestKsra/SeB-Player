package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** code170: compile fixes — Diagnostics regex syntax and the
 *  frame-offset count API (DecoderCounters via analytics,
 *  not an ExoPlayer property). */
class PlayerCode170GuardTest {
    @Test fun frameOffsetViaAnalyticsCallback() {
        val s = File("src/main/java/com/ksra/sebplayer/" +
            "PlaybackService.kt").readText()
        assertFalse(s.contains(
            "player.videoFrameProcessingOffsetCount"))
        assertTrue(s.contains(
            "override fun onVideoFrameProcessingOffset("))
        assertTrue(s.contains("frameCount: Int"))
    }

    @Test fun sanitizerFactsStillSurvive() {
        val out = sanitizeDiagnostic(
            "player-error code=4003 frameOffset=12 " +
            "decoder=c2.unisoc.hevc.decoder " +
            "content://media/external/video/12345")
        assertTrue(out.contains("code=4003"))
        assertTrue(out.contains("frameOffset=12"))
        assertTrue(out.contains(
            "decoder=c2.unisoc.hevc.decoder"))
        assertFalse(out.contains("content://"))
    }
}

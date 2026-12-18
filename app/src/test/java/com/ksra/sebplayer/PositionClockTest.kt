package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v2.8.0 trial root cause: MediaController.currentPosition
 *  froze at the resume point (1:12:21) while the film played,
 *  so no subtitle cue ever became active. The anchored clock
 *  must extrapolate ONLY while frozen + advancing. */
class PositionClockTest {
    @Test fun frozenReportExtrapolatesWhilePlaying() {
        val c = PlayerPositionClock()
        val resume = 4_341_435L // 1:12:21.435, diagnostics
        assertEquals(resume, c.now(resume, true, 1f, 10_000L))
        // Report frozen for 5s of real playback.
        assertEquals(resume + 5_000L,
            c.now(resume, true, 1f, 15_000L))
        assertEquals(resume + 12_000L,
            c.now(resume, true, 1f, 22_000L))
    }

    @Test fun pausedNeverExtrapolates() {
        val c = PlayerPositionClock()
        assertEquals(60_000L, c.now(60_000L, false, 1f, 0L))
        assertEquals(60_000L, c.now(60_000L, false, 1f, 30_000L))
    }

    @Test fun movingReportTrustedAndReanchored() {
        val c = PlayerPositionClock()
        c.now(60_000L, true, 1f, 0L)
        val out = c.now(60_250L, true, 1f, 250L)
        assertTrue(out in 60_250L..60_300L)
        // Then freezes: extrapolates from the new anchor.
        assertEquals(62_250L, c.now(60_250L, true, 1f, 2_250L))
    }

    @Test fun seekJumpsTrustedVerbatimBothWays() {
        val c = PlayerPositionClock()
        c.now(4_341_435L, true, 1f, 0L)
        c.now(4_341_435L, true, 1f, 5_000L) // extrapolated
        assertEquals(4_351_435L,
            c.now(4_351_435L, true, 1f, 5_100L)) // +10s seek
        assertEquals(60_000L,
            c.now(60_000L, true, 1f, 5_200L)) // seek to 1:00
    }

    @Test fun speedAndDurationCap() {
        val c = PlayerPositionClock()
        c.now(0L, true, 2f, 0L, 10_000L)
        assertEquals(4_000L, c.now(0L, true, 2f, 2_000L, 10_000L))
        assertEquals(10_000L,
            c.now(0L, true, 2f, 60_000L, 10_000L))
    }

    @Test fun outOfOrderCueDoesNotHideLaterCues() {
        // Instinct root cause: credit block out of order.
        val cues = listOf(
            SubtitleEngine.Cue(0L, 2_000L, "credit"),
            SubtitleEngine.Cue(7_200_000L, 7_203_000L, "resync"),
            SubtitleEngine.Cue(60_000L, 63_000L, "real line"),
            SubtitleEngine.Cue(120_000L, 123_000L, "later"))
        assertEquals("real line",
            SubtitleEngine.activeText(cues, 61_000L))
        assertEquals("later",
            SubtitleEngine.activeText(cues, 121_000L))
        assertEquals(60_000L,
            SubtitleEngine.nextCue(cues, 30_000L)?.startMs)
        assertTrue(SubtitleEngine.unsortedCount(cues) > 0)
    }

    @Test fun cueBecomesActiveWhenClockAdvancesPastGap() {
        // Diagnostics shape: pos in a gap, next cue 1s later.
        val cues = listOf(
            SubtitleEngine.Cue(4_342_435L, 4_345_000L, "Line"))
        val c = PlayerPositionClock()
        val p0 = c.now(4_341_435L, true, 1f, 0L)
        assertEquals("", SubtitleEngine.activeText(cues, p0))
        val p1 = c.now(4_341_435L, true, 1f, 2_000L)
        assertEquals("Line", SubtitleEngine.activeText(cues, p1))
        // Arabic line renders + stays (selection separate).
        val ar = listOf(
            SubtitleEngine.Cue(1_000L, 3_000L, "صباح الخير"))
        assertEquals("صباح الخير",
            SubtitleEngine.activeText(ar, 1_000L))
        assertEquals("صباح الخير",
            SubtitleEngine.activeText(ar, 2_999L))
        assertEquals("", SubtitleEngine.activeText(ar, 3_000L))
    }
}

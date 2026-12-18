package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode176GuardTest {
    @Test fun coverScalesCropPortrait() {
        // Blue 1280x534 in 720x1640 portrait: uniform cover,
        // height full, width overflows and crops (VLC style).
        val (sx, sy) = AspectMath.coverScales(720f, 1640f, 1280f/534f)
        assertEquals(1f, sy, 0.001f)
        assertTrue(sx > 5f)
        // Displayed aspect preserved exactly.
        assertEquals(1280f/534f, (720f*sx)/(1640f*sy), 0.001f)
        // View already video aspect: identity, no double crop.
        val (ix, iy) = AspectMath.coverScales(1966f, 820f, 1280f/534f)
        assertEquals(1f, ix, 0.01f); assertEquals(1f, iy, 0.01f)
        // Portrait video in landscape: vertical cover.
        val (px, py) = AspectMath.coverScales(1640f, 720f, 0.5625f)
        assertEquals(1f, px, 0.001f); assertTrue(py > 1f)
    }
    @Test fun seek2008BacksOff() {
        val pos = 99L * 60_000L
        // code177: first retry same target (CLOSEST_SYNC probe).
        assertEquals(pos, SeekRecovery.backoffTarget(pos, 0, 600_000L))
        assertEquals(pos - 30_000L,
            SeekRecovery.backoffTarget(pos, 1, 600_000L))
        assertEquals(pos - 120_000L,
            SeekRecovery.backoffTarget(pos, 2, 600_000L))
        // Later try floors at last position that played.
        assertEquals(600_000L,
            SeekRecovery.backoffTarget(pos, 3, 600_000L))
        assertEquals(0L, SeekRecovery.backoffTarget(10_000L, 1, 0L))
    }
    @Test fun anchors() {
        val pa = File("src/main/java/com/ksra/sebplayer/PlayerActivity.kt").readText()
        assertTrue(pa.contains("AspectMath.coverScales("))
        // code182: single transform authority (Instinct).
        assertTrue(pa.contains("applyVideoTransform(view, coverArgs, ctx)"))
        assertTrue(pa.contains("target.scaleX = wantX"))
        assertTrue(pa.contains("ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE"))
        assertTrue(pa.contains("SeekRecovery.backoffTarget("))
        assertTrue(pa.contains("seek-recovery-2008"))
        assertTrue(pa.contains("lastGoodPosition = clockPos"))
    }
}

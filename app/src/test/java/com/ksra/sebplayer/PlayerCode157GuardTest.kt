package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode157GuardTest {
    private fun src() = File("src/main/java/com/ksra/sebplayer/PlayerActivity.kt").readText()
    @Test fun seekGraceWindow() {
        assertEquals(2_500L, SEEK_GRACE_MS)
        assertTrue(seekGraceActive(0L))
        assertTrue(seekGraceActive(2_499L))
        assertFalse(seekGraceActive(2_500L))
        assertFalse(seekGraceActive(60_000L))
        assertFalse(seekGraceActive(-1L))
        val s = src()
        // Watchdog consults lastSeekAt before counting a stall.
        assertTrue(s.contains("seekGraceActive("))
        assertTrue(s.contains("System.currentTimeMillis() - lastSeekAt))"))
    }
    @Test fun recoveryTargetAndPendingGuard() {
        assertEquals(5_000L, stallRecoveryBase(3_000L, 5_000L))
        assertEquals(5_000L, stallRecoveryBase(5_000L, 3_000L))
        assertEquals(0L, stallRecoveryBase(-1L, -5L))
        val s = src()
        assertTrue(s.contains("val at = stallRecoveryBase(pos, position)"))
        assertTrue(s.contains("if (pendingSeekTarget != null) {"))
        // code155 offset re-seek + baseline kept.
        assertTrue(s.contains("stallReseekTarget(at, stallDur)"))
        assertTrue(s.contains("readyStallSec = 0; lastPos = pos"))
    }
    @Test fun centreStaysCode155Size() {
        val s = src()
        // User said centre too big; code155 72/44 is smaller
        // than Instinct patch 84/54, so 72 wins.
        assertTrue(s.contains("if (bigControls) 72.dp else 64.dp"))
        assertTrue(s.contains("size = if (bigControls) 44.dp else 40.dp"))
        assertFalse(s.contains("if (bigControls) 84.dp"))
        assertFalse(s.contains("if (bigControls) 104.dp"))
    }
}

package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode155GuardTest {
    private fun src() = File("src/main/java/com/ksra/sebplayer/PlayerActivity.kt").readText()
    @Test fun postSeekFreezeRecoversFast() {
        assertEquals(2_500L, seekStallThresholdMs(1_000L))
        assertEquals(6_000L, seekStallThresholdMs(60_000L))
        assertTrue(seekStallExpired(true, true, 2_500L, false, 2_500L))
        assertFalse(seekStallExpired(true, true, 2_000L, false, 2_500L))
    }
    @Test fun reseekOffsetsAndKeepsBaseline() {
        assertEquals(8_500L, stallReseekTarget(10_000L, 100_000L))
        assertEquals(0L, stallReseekTarget(1_000L, 100_000L))
        val s = src()
        assertTrue(s.contains("stallReseekTarget(at, stallDur)"))
        assertTrue(s.contains("readyStallSec = 0; lastPos = pos"))
    }
    @Test fun centreButtonReasonable() {
        val s = src()
        assertTrue(s.contains("if (bigControls) 72.dp else 64.dp"))
        assertFalse(s.contains("if (bigControls) 104.dp"))
    }
}

package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Code145: Instinct merge. Duration placeholder, bubble,
 *  auto-hide during drag, stall re-seek, one-shot title,
 *  landscape controls all scale together. */
class PlayerCode145GuardTest {
    private fun source(): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/PlayerActivity.kt"),
            File("src/main/java/com/ksra/sebplayer/PlayerActivity.kt"),
            File("../app/src/main/java/com/ksra/sebplayer/PlayerActivity.kt"))
        return (candidates.firstOrNull { it.exists() }
            ?: error("PlayerActivity.kt not found")).readText()
    }

    @Test fun subSecondAndFarSmallerDurationIgnored() {
        // Probe/reconnect placeholder vs UI 3:00:08.
        assertEquals(10_808_000L, knownSeekDuration(400L, 10_808_000L))
        assertEquals(10_808_000L, knownSeekDuration(5_000L, 10_808_000L))
        assertEquals(0L, knownSeekDuration(400L, 0L))
        assertEquals(0L, knownSeekDuration(999L, 999L))
        assertEquals(7_200_000L, knownSeekDuration(7_200_000L, 7_100_000L))
        assertNull(seekBubbleText(0L, 400L))
        assertNull(seekBubbleText(0L, 999L))
    }

    @Test fun autoHideGatedWhileSeekDragging() {
        val s = source()
        assertTrue(s.contains("!scrubbing && !seekDragging"))
        assertTrue(s.contains("if (!seekDragging) showControls = false"))
        assertTrue(s.contains("seekBase = pendingSeekTarget"))
    }

    @Test fun firstStallReseeksWithoutSixtySecondGate() {
        val s = source()
        assertTrue(s.contains("var stallReseeks = 0"))
        assertTrue(s.contains("if (stallReseeks < 1)"))
        assertFalse(s.contains("sinceSeek < 60_000L"))
        assertTrue(s.contains("stallReseeks = 0"))
    }

    @Test fun titleOncePerItemAndControlsScale() {
        val s = source()
        assertTrue(s.contains("openingDoneFor != currentMediaId()"))
        assertTrue(s.contains("screenWidthDp >= 480"))
        assertTrue(s.contains("if (bigControls) 72.dp else 64.dp"))
        assertTrue(s.contains("if (bigControls) 44.dp else 40.dp"))
        assertTrue(s.contains("if (bigControls) 40.dp else 26.dp"))
    }
}

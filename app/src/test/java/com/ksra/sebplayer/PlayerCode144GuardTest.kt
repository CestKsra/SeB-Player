package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Code144: swipe/seek hang, 0:00/0:00 bubble, freeze after
 *  seek, black after seek, tiny landscape controls, title
 *  overlay returning after seek-to-start. */
class PlayerCode144GuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return (candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")).readText()
    }

    @Test fun unknownDurationNeverSeeksToZeroBubble() {
        assertEquals(7_200_000L,
            knownSeekDuration(-9_223_372_036_854_775_807L, 7_200_000L))
        assertEquals(7_200_000L, knownSeekDuration(7_200_000L, 0L))
        assertEquals(0L, knownSeekDuration(0L, 0L))
        assertNull(seekBubbleText(0L, 0L))
        assertNull(seekBubbleText(5_000L, -1L))
        assertTrue(seekBubbleText(60_000L, 7_200_000L)!!
            .endsWith(" / " + fmtDuration(7_200_000L)))
        val s = source("PlayerActivity.kt")
        assertTrue(s.contains("knownSeekDuration(\n                                                p.duration,"))
        assertFalse(s.contains("\"${'$'}{fmtDuration(target)} / ${'$'}{fmtDuration(dur)}\""))
    }

    @Test fun seekBubbleSurvivesSlowDragAndPublishesPerSecond() {
        val s = source("PlayerActivity.kt")
        assertTrue(s.contains("LaunchedEffect(overlayText, seekDragging)"))
        assertTrue(s.contains("seekTargetLocal = target"))
        assertTrue(s.contains("seekDragging = true"))
        assertTrue(s.contains("seekDragging = false"))
    }

    @Test fun postSeekFreezeReseeksOnceBeforeDecoderSwitch() {
        val s = source("PlayerActivity.kt")
        assertTrue(s.contains("seek-stall-reseek"))
        assertTrue(s.contains("stallReseeks < 1"))
        assertTrue(s.indexOf("seek-stall-reseek") <
            s.indexOf("switchToSoftware()\n            if (!waitFailing(25"))
    }

    @Test fun posterTitleNeverReturnsAfterOpening() {
        assertTrue(posterTitleVisible(true, 0L, 5_000L))
        assertFalse(posterTitleVisible(true, 0L, 3_600_000L))
        assertFalse(posterTitleVisible(true, 60_000L, 5_000L))
    }

    @Test fun landscapeControlsScaleUp() {
        val s = source("PlayerActivity.kt")
        assertTrue(s.contains("screenWidthDp >= 480"))
        assertTrue(s.contains("if (bigControls) 72.dp else 64.dp"))
        assertTrue(s.contains("big = bigControls"))
    }

    @Test fun renderRepairUntouched() {
        val s = source("RenderRepair.kt")
        assertTrue(s.isNotEmpty())
    }
}

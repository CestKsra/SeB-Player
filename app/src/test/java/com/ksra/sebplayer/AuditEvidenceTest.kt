package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Evidence tests for the 2026-12-15 audit FAIL rows. */
class AuditEvidenceTest {

    @Test fun overlappingCuesStack() {
        val cues = SubtitleEngine.parse("""
            1
            00:00:01,000 --> 00:00:04,000
            [door slams]

            2
            00:00:02,000 --> 00:00:04,000
            Hello.
        """.trimIndent())
        assertEquals("[door slams]\nHello.",
            SubtitleEngine.activeText(cues, 2_500))
        assertEquals(2, SubtitleEngine.activeCues(cues, 2_500).size)
    }

    @Test fun vttCueSettingsParse() {
        val cues = SubtitleEngine.parse("""
            WEBVTT

            00:00:01.000 --> 00:00:03.000 align:start position:10% line:20% size:50% vertical:rl
            Left sign

            00:00:04.000 --> 00:00:06.000 align:end
            Right line
        """.trimIndent())
        assertEquals(2, cues.size)
        assertEquals("start", cues[0].align)
        assertEquals(10f, cues[0].positionPct)
        assertEquals(20f, cues[0].linePct)
        assertEquals(50f, cues[0].sizePct)
        assertEquals("rl", cues[0].vertical)
        assertEquals("end", cues[1].align)
    }

    @Test fun embeddedSelectionKeepsSameLanguageOrdinal() {
        val sel = SubtitleMemory.Selection(
            SubtitleMemory.SelectionKind.EMBEDDED, "ar",
            trackOrdinal = 2)
        val back = SubtitleMemory.decodeSelection(
            SubtitleMemory.encodeSelection(sel))
        assertEquals("ar", back?.language)
        assertEquals(2, back?.trackOrdinal)
        // Legacy record without ordinal still decodes.
        assertEquals(0, SubtitleMemory.decodeSelection(
            "embedded:ar")?.trackOrdinal)
    }

    @Test fun aspectFitFillStretchAndRotation() {
        val fit = AspectMath.size(0, 1000f, 500f, 16f / 9f)
        assertTrue(fit.first <= 1000f && fit.second <= 500f)
        val fill = AspectMath.size(1, 1000f, 500f, 16f / 9f)
        assertTrue(fill.first >= 1000f && fill.second >= 500f)
        assertEquals(1000f to 500f, AspectMath.size(2, 1000f, 500f, 1f))
        assertEquals(0.5625f,
            AspectMath.videoAspect(1920, 1080, 1f, 90), 0.001f)
        assertEquals(1000f to 500f,
            AspectMath.size(0, 1000f, 500f, Float.NaN))
    }
}

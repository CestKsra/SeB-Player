package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode182GuardTest {
    @Test fun coverMathLovePortrait() {
        // Love a=2.388 in 720x1640 portrait: sx~5.44, sy=1,
        // displayed aspect exact, sides crop like VLC. A narrow
        // centre slice of a 2.39 film is the intended result.
        val (sx, sy) = AspectMath.coverScales(720f, 1640f, 2.388f)
        assertEquals(1f, sy, 0.001f)
        assertTrue(sx in 5.3f..5.6f)
        assertEquals(2.388f, (720f*sx)/(1640f*sy), 0.001f)
        // Rotate to landscape: view aspect near film aspect in
        // Fit is resizeMode's job; cover identity when equal.
        val (ix, iy) = AspectMath.coverScales(1640f, 720f, 1640f/720f)
        assertEquals(1f, ix, 0.001f); assertEquals(1f, iy, 0.001f)
    }
    @Test fun anchors() {
        val pa = File("src/main/java/com/ksra/sebplayer/PlayerActivity.kt").readText()
        // Instinct single authority, reconciled with code181:
        // stable aspect holder kept (Instinct file was code180
        // based and reverted it).
        assertTrue(pa.contains("val videoAspectState = remember { mutableFloatStateOf(0f) }"))
        assertFalse(pa.contains("var videoAspect by remember(queueSeq, currentIndex)"))
        assertTrue(pa.contains("private class CoverArgs"))
        assertTrue(pa.contains("private fun applyVideoTransform("))
        assertTrue(pa.contains("view.addOnLayoutChangeListener"))
        assertTrue(pa.contains("\\" live=\\""))
        // code185: composition only feeds mode/portrait; the
        // crop decision + resizeMode live in applyVideoTransform,
        // resize written before the scale inside it.
        assertTrue(pa.contains("coverArgs.mode = modeSnapshot"))
        assertFalse(pa.contains("coverArgs.crop"))
        val resizeIdx = pa.indexOf("if (pv != null && pv.resizeMode != wantResize)")
        val scaleIdx = pa.indexOf("target.scaleX = wantX")
        assertTrue(resizeIdx in 0 until scaleIdx)
        // No competing mechanisms left.
        assertFalse(pa.contains("Modifier.requiredSize(cw.dp, ch.dp)"))
        assertFalse(pa.contains("fun applyCover()"))
        assertFalse(pa.contains("lastAspectApplyLog"))
        // Version pin moved to PlayerCode183GuardTest.
    }
}

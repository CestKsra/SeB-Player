package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode178GuardTest {
    @Test fun coverMathUnchanged() {
        // Blue/Love 1280x534 in 720x1640 portrait: sx>5, sy=1,
        // displayed aspect exact, sides crop (VLC style).
        val (sx, sy) = AspectMath.coverScales(720f, 1640f, 1280f/534f)
        assertEquals(1f, sy, 0.001f)
        assertTrue(sx > 5f)
        assertEquals(1280f/534f, (720f*sx)/(1640f*sy), 0.001f)
        // Landscape fit view already video aspect: identity,
        // rotating the phone returns normal landscape.
        val (ix, iy) = AspectMath.coverScales(1640f, 720f, 1640f/720f)
        assertEquals(1f, ix, 0.001f); assertEquals(1f, iy, 0.001f)
    }
    @Test fun anchors() {
        val pa = File("src/main/java/com/ksra/sebplayer/PlayerActivity.kt").readText()
        // code182: crop via ONE view scale in applyVideoTransform,
        // not TextureView matrix (177) or LayoutParams box (181).
        assertTrue(pa.contains("val wantX = a.zoom * cx"))
        assertTrue(pa.contains("target.scaleX = wantX"))
        assertTrue(pa.contains("tv.setTransform(a.identity)"))
        assertFalse(pa.contains("m.setScale(sx, sy,"))
        // Zoom multiplies the cover crop, never resets it to 1.
        assertFalse(pa.contains("val wantScaleX = zoomSnapshot"))
        assertTrue(pa.contains("\"aspect-apply\""))
    }
}

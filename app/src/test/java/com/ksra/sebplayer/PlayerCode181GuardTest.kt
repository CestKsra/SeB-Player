package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode181GuardTest {
    @Test fun coverBoxMath() {
        // Blue 1280x534 (a=2.397) in 720x1640 portrait: cover
        // box 3931x1640 has the video aspect exactly, so the
        // buffer cannot stretch; sides crop (VLC portrait).
        val (sx, sy) = AspectMath.coverScales(720f, 1640f, 1280f/534f)
        assertEquals(1f, sy, 0.001f)
        assertEquals(1280f/534f, (720f*sx)/(1640f*sy), 0.001f)
        // Landscape phone, same film: box height grows, width
        // stays — top/bottom crop in Fill, identity-ish in Fit
        // is handled by resizeMode, not this math.
        val (lx, ly) = AspectMath.coverScales(1640f, 720f, 1280f/534f)
        assertEquals(1f, lx, 0.001f); assertTrue(ly > 1f)
    }
    @Test fun anchors() {
        val pa = File("src/main/java/com/ksra/sebplayer/PlayerActivity.kt").readText()
        // Root cause: aspect state must be a STABLE holder the
        // Player.Listener closure and composition share; keyed
        // remember(queueSeq, currentIndex) split them and the
        // aspect stayed 0, gating every crop mechanism off.
        assertTrue(pa.contains("val videoAspectState = remember { mutableFloatStateOf(0f) }"))
        assertFalse(pa.contains("var videoAspect by remember(queueSeq, currentIndex)"))
        assertTrue(pa.contains("videoAspectFor"))
        assertTrue(pa.contains("val effAspect"))
        // code182 superseded the LayoutParams cover box with
        // Instinct's single scale authority; container is the
        // screen, no requiredSize.
        assertTrue(pa.contains("val surfaceMod = Modifier.fillMaxSize()"))
        assertFalse(pa.contains("Modifier.requiredSize(cw.dp, ch.dp)"))
        assertFalse(pa.contains("tv.scaleX = zoomSnapshot * sx"))
        assertTrue(pa.contains("\"aspect-apply\""))
    }
}

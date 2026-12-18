package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode171GuardTest {
    @Test fun serviceSwitchesOn4003NoFrame() {
        assertTrue(SebCodecGate.serviceShouldSwitchToSoftware(4003,false,true,false))
        assertFalse(SebCodecGate.serviceShouldSwitchToSoftware(4003,true,true,true))
        assertFalse(SebCodecGate.serviceShouldSwitchToSoftware(4003,false,false,false))
        assertTrue(SebCodecGate.serviceShouldSwitchToSoftware(4001,false,true,false))
    }
    @Test fun portraitCropKeepsAspect() {
        val (w,h)=AspectMath.size(1,360f,820f,1.85f)
        assertEquals(820f,h,1f); assertEquals(1.85f,w/h,0.01f)
        assertTrue(w>360f*3f)
    }
    @Test fun anchors() {
        val svc=File("src/main/java/com/ksra/sebplayer/PlaybackService.kt").readText()
        assertTrue(svc.contains("service-software-switch"))
        assertTrue(svc.contains("force = liveHardware"))
        val pa=File("src/main/java/com/ksra/sebplayer/PlayerActivity.kt").readText()
        assertTrue(pa.contains("f.pixelWidthHeightRatio, f.rotationDegrees"))
        assertTrue(pa.contains("duration - 1000"))
    }
}

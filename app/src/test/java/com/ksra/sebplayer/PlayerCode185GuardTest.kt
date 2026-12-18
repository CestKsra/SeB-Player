package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode185GuardTest {
    @Test fun instinctLiveAspectReconciledWith184() {
        val s = File("src/main/java/com/ksra/sebplayer/" +
            "PlayerActivity.kt").readText()
        // Instinct: live aspect outside Compose state, crop
        // decision inside the applier, why= trigger log.
        assertTrue(s.contains("@Volatile var liveAspect"))
        assertTrue(s.contains("fun reapplyCover(reason: String)"))
        assertTrue(s.contains("reapplyCover(\"size\")"))
        assertTrue(s.contains("reapplyCover(\"tracks\")"))
        assertTrue(s.contains("reapplyCover(\"first-frame\")"))
        assertTrue(s.contains("\" why=\" + a.reason"))
        assertTrue(s.contains("val crop = a.mode == 1 ||"))
        // Reconciled, NOT reverted: code181 stable holder and
        // code184 service-snapshot source stay (Instinct file
        // was pre-184 and would have removed both).
        assertTrue(s.contains(
            "val videoAspectState = remember { mutableFloatStateOf(0f) }"))
        assertFalse(s.contains(
            "var videoAspect by remember(queueSeq, currentIndex)"))
        assertTrue(s.contains("val coreSnap = PlayerCoreState.snapshot"))
        assertTrue(s.contains("coverArgs.liveAspect = pollAspect"))
        assertTrue(s.contains("reapplyCover(pollSrc)"))
        // Stale live aspect from another item never crops.
        assertTrue(s.contains("a.liveAspectFor == a.mediaId"))
        val g = File("build.gradle.kts").readText()
        assertTrue(g.contains("versionCode = 185"))
        assertTrue(g.contains("\"3.15\""))
    }
    @Test fun coverMathUnchanged() {
        val a = AspectMath.videoAspect(1280, 534, 1f, 0)
        val (sx, sy) = AspectMath.coverScales(720f, 1640f, a)
        assertEquals(5.46f, sx, 0.01f)
        assertEquals(1f, sy, 0.001f)
    }
}

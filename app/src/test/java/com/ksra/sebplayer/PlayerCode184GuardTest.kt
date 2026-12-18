package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode184GuardTest {
    @Test fun aspectFromServiceSnapshotNotControllerListener() {
        val s = File("src/main/java/com/ksra/sebplayer/" +
            "PlayerActivity.kt").readText()
        // code184: MediaController never delivers video size;
        // aspect must come from PlayerCoreState.snapshot in
        // composition and from the poll sync.
        assertTrue(s.contains("val coreSnap = PlayerCoreState.snapshot"))
        assertTrue(s.contains("else -> coreAspect"))
        assertTrue(s.contains("\"aspect-source\""))
        assertTrue(s.contains("pollAspect"))
        val g = File("build.gradle.kts").readText()
        // version pin in PlayerCode185GuardTest
        
    }
    @Test fun coreAspectMath() {
        // Blue 1280x534 portrait cover scales.
        val a = AspectMath.videoAspect(1280, 534, 1f, 0)
        assertEquals(2.397f, a, 0.001f)
        val (sx, sy) = AspectMath.coverScales(720f, 1640f, a)
        assertEquals(5.46f, sx, 0.01f)
        assertEquals(1f, sy, 0.001f)
    }
}

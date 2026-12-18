package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerSettingsCode159GuardTest {
    private fun player() = File("src/main/java/com/ksra/sebplayer/PlayerActivity.kt").readText()
    private fun settings() = File("src/main/java/com/ksra/sebplayer/SebSettingsIndex.kt").readText()
    @Test fun bufferingBlackCountsForLadder() {
        val s = player()
        assertTrue(s.contains("p.playbackState == Player.STATE_BUFFERING"))
    }
    @Test fun posterBoundedNotHugeRing() {
        val s = player()
        assertTrue(s.contains("ContentScale.Fit"))
        assertTrue(s.contains("fillMaxWidth(0.62f)"))
        assertFalse(s.contains(".ContentScale.Crop,\n                        modifier = Modifier.fillMaxSize().alpha(0.55f)"))
    }
    @Test fun settingsBackgroundOpaqueOutsideFade() {
        val s = settings()
        assertTrue(s.contains("Box(Modifier.fillMaxSize().background(Bg)) {\n          Box(Modifier.fillMaxSize()"))
        assertFalse(s.contains("background(Bg)\n            .alpha("))
    }
}

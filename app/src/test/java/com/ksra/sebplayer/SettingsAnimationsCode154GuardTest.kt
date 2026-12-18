package com.ksra.sebplayer

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SettingsAnimationsCode154GuardTest {
    private val src = File(
        "src/main/java/com/ksra/sebplayer/Screens.kt").readText()

    @Test fun scrollEntranceStaggeredAndToggleAware() {
        assertTrue(src.contains("fun Modifier.settingsEnter"))
        assertTrue(src.contains("if (!Settings.animations) return this"))
        assertTrue(src.contains("settingsEnter(idx + 1)"))
        assertTrue(src.contains("settingsEnter(idx)"))
        assertTrue(src.contains("translationY"))
    }
    @Test fun expandCollapseAndTogglesAnimated() {
        assertTrue(src.contains(".animateContentSize(tween(Motion.ms(300)"))
        assertTrue(src.contains("label = \"toggleScale\""))
        assertTrue(src.contains("label = \"toggleTrack\""))
        // permissions expand/collapse kept
        assertTrue(src.contains("expandVertically("))
        assertTrue(src.contains("shrinkVertically("))
    }
    @Test fun colorThemeShapeTransitions() {
        assertTrue(src.contains("label = \"previewTop\""))
        assertTrue(src.contains("label = \"previewRadius\""))
        assertTrue(src.contains("Settings.shapeFactor"))
        assertTrue(src.contains("label = \"themeBorderColor\""))
        assertTrue(src.contains("label = \"swScale\""))
        assertTrue(src.contains("label = \"chipBg\""))
    }
}

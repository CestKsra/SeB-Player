package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Home card titles centred at the bottom, Films art inside its
 *  frame, and no gear badge on the top-right profile/logo. */
class HomeTitlesGearGuardTest {
    private fun home(): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/HomePicker.kt"),
            File("src/main/java/com/ksra/sebplayer/HomePicker.kt"),
            File("../app/src/main/java/com/ksra/sebplayer/HomePicker.kt"))
        return (candidates.firstOrNull { it.exists() }
            ?: error("HomePicker.kt not found")).readText()
    }

    @Test fun titlesCentredBottomAndNoGearBadge() {
        val home = home()
        assertTrue(home.contains(
            "horizontalAlignment = Alignment.CenterHorizontally"))
        assertTrue(home.split("textAlign = TextAlign.Center").size >= 3)
        assertFalse(home.contains("Icons.Outlined.Settings"))
        assertFalse(home.contains("gear badge), per"))
        assertTrue(home.contains("No gear/settings badge"))
    }

    @Test fun filmsArtStaysInsideFrame() {
        val home = home()
        assertTrue(home.contains("modifier.clip(shape)"))
        assertTrue(home.contains(
            "SebMode.FILMS -> BiasAlignment(0f, -0.25f)"))
        assertTrue(home.contains("Films stays inside its frame"))
    }
}

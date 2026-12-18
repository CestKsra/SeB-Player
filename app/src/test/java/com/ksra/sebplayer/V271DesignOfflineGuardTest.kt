package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v2.7.1 workstream F: modern design + offline guards for
 *  Music / Arcade / Tutorials / Achievements / LinkDownloader /
 *  Browser / Podcasts / CoachMark. */
class V271DesignOfflineGuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        val f = candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")
        return f.readText()
    }

    private val screens = listOf(
        "Music.kt", "Arcade.kt", "Tutorials.kt", "Achievements.kt",
        "LinkDownloader.kt", "Browser.kt", "Podcasts.kt", "CoachMark.kt")

    @Test fun oneLoadingAndNoScrollingTabRows() {
        for (name in screens) {
            val s = source(name)
            assertFalse(name, s.contains("CircularProgressIndicator("))
            assertFalse(name, s.contains("SebBuffering"))
            assertFalse(name, s.contains(".horizontalScroll("))
            assertFalse(name, s.contains("ScrollableTabRow"))
        }
        // Indeterminate loading is the shared S everywhere it appears.
        for (name in listOf("Music.kt", "Browser.kt", "Podcasts.kt")) {
            assertTrue(name, source(name).contains("SebLoading("))
        }
    }

    @Test fun noGlyphOrEmojiButtonLabels() {
        for (name in screens) {
            val s = source(name)
            for (bad in listOf(
                "Text(\" Play\"", "Text(\" Shuffle\"", "Text(\" Albums\"",
                "Text(\" Artists\"", "▶ Play", "🎓 Practice",
                "🎓 PRACTICE", "💡 Hint", "🔥 Combo", "🔥 combo",
                "⏱ $", "🔊 Tick", "🔇 Tick", "\"🔒\"", "▾\"")) {
                assertFalse("$name: $bad", s.contains(bad))
            }
        }
    }

    @Test fun offlineDegradesWithMessageAndRetry() {
        // Online parts check connectivity and explain plainly
        // instead of spinning / blanking.
        assertTrue(source("Podcasts.kt").contains("Offline.isOnline(ctx)"))
        assertTrue(source("Podcasts.kt")
            .contains("downloaded episodes still play"))
        assertTrue(source("Browser.kt").contains("onReceivedError"))
        assertTrue(source("Browser.kt").contains("SebLabel(\"Retry\""))
        assertTrue(source("LinkDownloader.kt")
            .contains("if (!Offline.isOnline(ctx)) Text(Settings.tr("))
        assertTrue(source("LinkDownloader.kt").contains(
            "Offline — the link queues and waits in Downloads."))
        assertTrue(source("Music.kt")
            .contains("Your songs on this phone still play"))
        // Local screens never gate on connectivity.
        for (name in listOf("Arcade.kt", "Tutorials.kt",
            "Achievements.kt", "CoachMark.kt")) {
            assertFalse(name, source(name).contains("Offline.isOnline"))
        }
    }

    @Test fun animationsRespectWeakDevices() {
        // v2.7.2: toggle-only gating; weak tier shortens via
        // Motion.ms / fadeOnly, never switches motion off.
        assertTrue(source("Settings.kt")
            .contains("val animationsOn: Boolean get() = animations"))
        assertFalse(source("Settings.kt")
            .contains("animationsAllowed"))
        assertTrue(source("MainActivity.kt")
            .contains("fun ms(normal: Int)"))
        assertTrue(source("Music.kt").contains("Motion.ms("))
        assertTrue(source("CoachMark.kt")
            .contains("Settings.animationsOn"))
    }
}

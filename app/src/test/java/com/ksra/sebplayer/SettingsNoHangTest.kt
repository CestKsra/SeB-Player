package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Settings no-hang guard (v2.6.9 trial: ~half the video stuck on
 * Settings Home, category taps not opening). Static guards so the
 * nested AnimatedContent list, unkeyed items, in-list prefs reads
 * and main-thread Storage Doctor scan cannot silently return.
 */
class SettingsNoHangTest {
    private fun source(): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/Screens.kt"),
            File("src/main/java/com/ksra/sebplayer/Screens.kt"),
            File("../app/src/main/java/com/ksra/sebplayer/Screens.kt"))
        return candidates.firstOrNull { it.exists() }?.readText()
            ?: error("Screens.kt not found from ${File(".").absolutePath}")
    }

    private fun settingsScreen(): String {
        val s = source()
        val start = s.indexOf("fun SettingsScreen(")
        val end = s.indexOf("fun BackupScreen(", start)
        assertTrue(start >= 0 && end > start)
        return s.substring(start, end)
    }

    @Test fun categorySwitchIsNotAnimatedContent() {
        val s = settingsScreen()
        assertFalse(s.contains("AnimatedContent(targetState = settingsTab"))
        // One list, fresh scroll per category, stable item keys.
        assertTrue(s.contains("LazyColumn(state = settingsListState"))
        assertTrue(s.contains("key = { _, it -> \"cat:\" + it.first }"))
        assertTrue(s.contains("item(key = \"tab:Appearance\""))
        assertTrue(s.contains("item(key = \"tab:Privacy-troubleshooting\""))
    }

    @Test fun tabAndQueryAreSaveable() {
        val s = settingsScreen()
        assertTrue(s.contains("rememberSaveable(initialTab)"))
        assertTrue(s.contains("var settingsQuery by rememberSaveable"))
    }

    @Test fun noPrefsOrIndexWorkInsideListItems() {
        val s = settingsScreen()
        val listStart = s.indexOf("LazyColumn(state = settingsListState")
        val inList = s.substring(listStart)
        // Hint prefs + tutorial count are hoisted above the list;
        // the only in-list prefs writes are hint dismissals.
        assertFalse(inList.contains("TutorialProgress.doneCount"))
        assertFalse(inList.contains("val index = listOf("))
        assertFalse(inList.contains("settingsQuery.isBlank()"))
    }

    @Test fun storageDoctorStatsRunOnIo() {
        val s = settingsScreen()
        assertFalse(s.contains("val dupGroups = remember(videos)"))
        assertTrue(s.contains("LaunchedEffect(videos, documents)"))
    }

    @Test fun searchHitsMatchEveryWord() {
        assertEquals(emptyList<Pair<String, String>>(),
            settingsSearchHits("  "))
        assertTrue(settingsSearchHits("eye night")
            .any { it.second == "Appearance" })
        assertTrue(settingsSearchHits("storage doctor")
            .any { it.second == "Downloads" })
        assertTrue(settingsSearchHits("zzzznope").isEmpty())
        // Every indexed destination is a real category page.
        val pages = setOf("Profiles & users", "Appearance", "Playback",
            "Subtitles", "Downloads", "Privacy", "Tutorials")
        assertTrue(settingsSearchIndex.all { it.second in pages })
    }
}

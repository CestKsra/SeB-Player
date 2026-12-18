package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v2.7.1 audit/polish guards + one behavior test (book copies). */
class V271GuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        val f = candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")
        return f.readText()
    }

    @Test fun noScrollingChipRows() {
        for (name in listOf("MainActivity.kt", "PlayerActivity.kt",
            "Podcasts.kt", "Arcade.kt", "Vault.kt", "Documents.kt")) {
            val s = source(name)
            assertFalse(name, s.contains(".horizontalScroll("))
            assertFalse(name, s.contains("horizontalScrollState()"))
        }
    }

    @Test fun loadingIsSebSNotSpinner() {
        for (name in listOf("Browser.kt", "Documents.kt", "Music.kt",
            "PlayerActivity.kt", "Podcasts.kt", "Screens.kt",
            "Services.kt", "Updater.kt", "Vault.kt")) {
            assertFalse(name,
                source(name).contains("CircularProgressIndicator("))
        }
    }

    @Test fun subtitleSettingsPersistInBlob() {
        val s = source("Settings.kt")
        for (k in listOf("subtitlePos", "subtitleLayout",
            "subtitleSmart", "subtitleAutoDownload")) {
            assertTrue(k, s.contains("put(\"$k\""))
            assertTrue(k, s.contains("o.opt") &&
                s.contains("\"$k\""))
        }
    }

    @Test fun profilePermissionsEnforcedAtDispatch() {
        val s = source("MainActivity.kt")
        assertTrue(s.contains("effectiveMoreScreen"))
        assertTrue(s.contains("Profile.can(\"media\")"))
        assertTrue(s.contains("creationDenied()"))
        // Vault entry is drawer-lock only: no Media header lock.
        assertTrue(s.contains("Replica of the real drawer header"))
    }

    @Test fun updaterHandles416AndMirrorTie() {
        val s = source("Updater.kt")
        assertTrue(s.contains("code == 416"))
        assertTrue(s.contains("workers.dev"))
    }

    @Test fun audioDelayEngineWired() {
        assertTrue(source("AudioDelay.kt")
            .contains("class AudioDelayProcessor"))
        assertTrue(source("PlaybackService.kt")
            .contains("seb.audio_delay"))
        assertTrue(source("PlayerActivity.kt")
            .contains("Audio delay (lip-sync)"))
    }

    @Test fun vaultCopyHonestAndRestoreHashChecked() {
        assertFalse(source("Tutorials.kt")
            .contains("moves it in encrypted"))
        assertTrue(source("Vault.kt")
            .contains("blank recorded hash must never"))
    }

    @Test fun bookSameNameCopiesInDifferentFoldersSurvive() {
        fun entry(id: String, uri: String, path: String) =
            BookIndexEntry(id, "يوتوبيا", "", uri, false,
                2_000_000, 1000, path, book = true)
        val merged = mergeBookIndex(emptyList(), listOf(
            entry("a", "content://x/1", "Download/يوتوبيا.pdf"),
            entry("b", "content://x/2", "Books/يوتوبيا.pdf"),
            entry("c", "content://x/3", "Documents/يوتوبيا.pdf")))
        assertEquals(3, merged.size)
    }
}

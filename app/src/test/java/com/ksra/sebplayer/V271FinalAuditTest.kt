package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v2.7.1 workstream J: final E2E audit guards. */
class V271FinalAuditTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        val f = candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")
        return f.readText()
    }

    @Test fun vaultCardNeverLeaksTitleOrPoster() {
        val player = source("PlayerActivity.kt")
        assertTrue(player.contains("putBoolean(\"seb_vault\", true)"))
        assertTrue(player.contains("if (!vault) scope.launch"))
        assertTrue(source("PlaybackService.kt")
            .contains("getBoolean(\"seb_vault\")"))
    }

    @Test fun perFileSubtitlePickKeepsEnglishDefault() {
        // Only Settings' choice row / first-launch may write the
        // global default; per-film picks are per-file memory.
        assertFalse(source("PlayerActivity.kt")
            .contains("Settings.prefSubLang ="))
        assertFalse(source("MainActivity.kt")
            .contains("Settings.prefSubLang ="))
        assertTrue(source("PlayerActivity.kt")
            .contains("val target = \"ar\""))
    }

    @Test fun subtitleDragPersistsAndDualIsMediaGuarded() {
        val s = source("PlayerActivity.kt")
        assertTrue(s.contains("onDragEnd = { Settings.save() }"))
        assertTrue(s.contains("val forMedia ="))
    }

    @Test fun permissionsGateSynchronouslyAndMediaArea() {
        val s = source("MainActivity.kt")
        assertTrue(s.contains("val effectiveMoreScreen"))
        assertTrue(s.contains("Media is off for this profile"))
        assertTrue(s.contains("if (!Profile.can(\"media\"))"))
    }

    @Test fun backupQrStrictAndImportNeedsConfirm() {
        val qr = source("BackupQr.kt")
        assertTrue(qr.contains("(1..total).toSet()"))
        assertTrue(qr.contains("out.size() > 5_000_000"))
        assertTrue(source("Screens.kt").contains("pendingQrJson"))
    }

    @Test fun incognitoWipeOnlyWhenDirty() {
        val s = source("Browser.kt")
        assertTrue(s.contains("incognito_dirty"))
        assertTrue(s.contains("if (!next && incognitoDirty())"))
    }

    @Test fun downloadNotificationsPrivateOnLockScreen() {
        for (name in listOf("DownloadService.kt",
            "LinkDownloader.kt", "Library.kt")) {
            assertTrue(name, source(name)
                .contains("VISIBILITY_PRIVATE"))
        }
    }

    @Test fun noDeadDuplicateProfileScreen() {
        val s = source("Screens.kt")
        assertFalse(s.contains("fun ProfileScreen("))
        assertFalse(s.contains("fun StatCard("))
    }

    @Test fun oneLoadingEverywhere() {
        val dir = listOf(
            File("app/src/main/java/com/ksra/sebplayer"),
            File("src/main/java/com/ksra/sebplayer"),
            File("../app/src/main/java/com/ksra/sebplayer"))
            .first { it.exists() }
        dir.listFiles { f -> f.extension == "kt" }!!.forEach { f ->
            assertFalse(f.name,
                f.readText().contains("CircularProgressIndicator("))
        }
    }
}

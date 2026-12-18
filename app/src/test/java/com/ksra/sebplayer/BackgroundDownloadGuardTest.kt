package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v2.6.5 guards: background downloads must never vanish silently
 *  (Shehab: tapped Download update, popup disappeared, no
 *  notification). Source-level regression checks. */
class BackgroundDownloadGuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return candidates.firstOrNull { it.exists() }?.readText()
            ?: error("source not found: $name")
    }

    @Test fun updateDialogStaysAsProgress() {
        val u = source("Updater.kt")
        // Download tap must not dismiss/snooze: dialog transforms
        // to progress with Pause/Resume/Hide states.
        assertTrue(u.contains("Hide — keep downloading"))
        assertTrue(u.contains("Resume download"))
        assertFalse(u.contains("Downloading in background — follow the notification"))
        // Visible notification channel + permission awareness.
        assertTrue(u.contains("seb_updates_v2"))
        assertTrue(u.contains("notificationsVisible"))
        assertTrue(u.contains("notifBlocked"))
        // Service resumes interrupted downloads; persistent banner.
        assertTrue(u.contains("ensureRunning"))
        assertTrue(u.contains("UpdateOpenRequest"))
    }

    @Test fun linkDownloadsAutoResumeAndSticky() {
        val l = source("LinkDownloader.kt")
        assertTrue(l.contains("return START_STICKY"))
        assertTrue(l.contains("bgWorkStart"))
        assertTrue(l.contains("seb_link_dl_v2"))
    }

    @Test fun torrentChannelVisible() {
        val d = source("DownloadService.kt")
        assertTrue(d.contains("seb_downloads_v2"))
        assertTrue(d.contains("START_STICKY"))
    }

    @Test fun splashExists() {
        val m = source("MainActivity.kt")
        assertTrue(m.contains("fun SebSplash()"))
        assertTrue(m.contains("2000L"))
    }
}

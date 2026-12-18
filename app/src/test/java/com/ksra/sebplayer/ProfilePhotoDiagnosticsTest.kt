package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Code140 worker E: profile-photo save/load path logic and
 * all-systems problem diagnostics. Pure functions are tested
 * for real; Android-bound paths get source guards (the picker,
 * copy-to-internal-storage and no-fake-PASS invariants).
 */
class ProfilePhotoDiagnosticsTest {

    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        val f = candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")
        return f.readText()
    }

    // ---- avatar path naming -----------------------------------

    @Test fun avatarFileNameSanitizesProfileId() {
        assertEquals("p123.jpg", Avatar.fileNameFor("p123"))
        assertEquals("guest_42.jpg", Avatar.fileNameFor("guest 42"))
        // A restored-backup id must never become a path.
        assertEquals(".._.._etc_passwd.jpg",
            Avatar.fileNameFor("../../etc/passwd"))
        assertFalse(Avatar.fileNameFor("../../etc/passwd")
            .contains("/"))
        assertEquals("profile.jpg", Avatar.fileNameFor(""))
        assertEquals("profile.jpg", Avatar.fileNameFor("   ".trim()))
        assertTrue(Avatar.fileNameFor("x".repeat(200))
            .length <= 64 + ".jpg".length)
    }

    // ---- downscale math ---------------------------------------

    @Test fun scaledSizeCapsLongEdgeAt1024() {
        assertEquals(1024 to 768,
            Avatar.scaledSize(4000, 3000, 1024))
        assertEquals(768 to 1024,
            Avatar.scaledSize(3000, 4000, 1024))
        assertEquals(1024 to 1024,
            Avatar.scaledSize(2048, 2048, 1024))
        // Never upscale, never below 1px.
        assertEquals(800 to 600, Avatar.scaledSize(800, 600, 1024))
        assertEquals(1024 to 1,
            Avatar.scaledSize(100_000, 10, 1024))
        assertEquals(0 to 0, Avatar.scaledSize(0, 0, 1024))
    }

    @Test fun sampleSizeIsPowerOfTwoAndKeepsDetail() {
        assertEquals(1, Avatar.sampleSize(800, 600, 1024))
        assertEquals(2, Avatar.sampleSize(4000, 3000, 1024))
        assertEquals(4, Avatar.sampleSize(8000, 6000, 1024))
        assertEquals(1, Avatar.sampleSize(1024, 1024, 1024))
    }

    // ---- diagnostics report formatting ------------------------

    @Test fun summarizeCountsEveryStatus() {
        val checks = listOf(
            DiagCheck("Films", "scan", DiagStatus.PASS, "3"),
            DiagCheck("Music", "scan", DiagStatus.FAIL, "boom"),
            DiagCheck("Cloud", "folder", DiagStatus.UNKNOWN,
                "not connected"),
            DiagCheck("Books", "index", DiagStatus.PASS, "2"))
        assertEquals(Triple(2, 1, 1),
            SebDiagnosticsAll.summarize(checks))
        assertEquals(Triple(0, 0, 0),
            SebDiagnosticsAll.summarize(emptyList()))
    }

    @Test fun formatReportGroupsBySystemWithVerdicts() {
        val checks = listOf(
            DiagCheck("Films", "Library scan",
                DiagStatus.PASS, "12 video(s) readable"),
            DiagCheck("Cloud", "Connected folder",
                DiagStatus.UNKNOWN, "not connected"),
            DiagCheck("Downloads", "Link download queue",
                DiagStatus.FAIL, "2 job(s): Failed×2"))
        val text = SebDiagnosticsAll.formatReport(
            "SeB Player problem diagnostics", checks)
        assertTrue(text.contains("1 pass · 1 fail · 1 unknown"))
        assertTrue(text.contains("== Films =="))
        assertTrue(text.contains(
            "[PASS] Library scan: 12 video(s) readable"))
        assertTrue(text.contains(
            "[UNKNOWN] Connected folder: not connected"))
        assertTrue(text.contains("[FAIL] Link download queue"))
        // Systems appear in check order, once each.
        assertTrue(text.indexOf("== Films ==") <
            text.indexOf("== Cloud =="))
        assertTrue(text.indexOf("== Cloud ==") <
            text.indexOf("== Downloads =="))
    }

    // ---- source guards: photo end-to-end ----------------------

    @Test fun editProfileSheetPicksAndSavesInSheet() {
        val s = source("EditProfileSheet.kt")
        // Own picker, internal copy, honest inline status.
        assertTrue(s.contains("ActivityResultContracts.OpenDocument()"))
        assertTrue(s.contains("Avatar.saveForProfile(ctx, uri, pid)"))
        assertTrue(s.contains("Avatar.removeForProfile"))
        assertTrue(s.contains("photoStatus"))
        // No longer delegates the photo to the old screen.
        assertFalse(s.contains("sebPress(motion, onPickAvatar)"))
    }

    @Test fun avatarSavesToInternalAvatarsDirNotUriOrCache() {
        val s = source("Avatar.kt")
        assertTrue(s.contains("\"avatars\""))
        assertTrue(s.contains("takePersistableUriPermission"))
        assertTrue(s.contains("bumpRevision()"))
        // Bounds-decode failure must fall through to byte decode,
        // not hard-fail as "not an image".
        assertTrue(s.contains("decodeFromBytes(ctx, uri)"))
        assertFalse(s.contains(".cacheDir"))
    }

    @Test fun avatarDisplaysRefreshOnRevision() {
        assertTrue(source("UsersScreen.kt")
            .contains("Avatar.revision"))
        assertTrue(source("YouSheet.kt")
            .contains("Avatar.revision"))
        assertTrue(source("EditProfileSheet.kt")
            .contains("Avatar.revision"))
    }

    // ---- source guards: diagnostics coverage ------------------

    @Test fun diagnosticsCoverEverySystem() {
        val s = source("SebDiagnosticsAll.kt")
        for (system in listOf(
            "\"App\"", "\"Permissions\"", "\"Films\"",
            "\"Music\"", "\"Books\"", "\"Files\"",
            "\"Photos\"", "\"Vault\"", "\"Downloads\"",
            "\"Cloud\"", "\"Settings\"", "\"Player\"",
            "\"Subtitles\"", "\"Updates\"")) {
            assertTrue("missing system $system",
                s.contains(system))
        }
        // Honest verdicts: UNKNOWN exists and is used for
        // cannot-run checks; failures carry the exact error.
        assertTrue(s.contains("DiagStatus.UNKNOWN"))
        assertTrue(s.contains("DiagStatus.FAIL to err(e)"))
        // Reachable from the existing diagnostics screen and
        // the troubleshooting sheet/report.
        assertTrue(source("Diagnostics.kt")
            .contains("ProblemDiagnosticsSection()"))
        assertTrue(source("Troubleshooting.kt")
            .contains("SebDiagnosticsAll"))
        // Entry row in the You sheet.
        assertTrue(source("YouSheet.kt")
            .contains("\"diagnostics\""))
    }

    @Test fun diagnosticsNeverReportDecoyOrTitles() {
        val s = source("SebDiagnosticsAll.kt")
        assertFalse(s.contains("hasDecoy"))
        assertFalse(s.contains("decoyDir"))
    }
}

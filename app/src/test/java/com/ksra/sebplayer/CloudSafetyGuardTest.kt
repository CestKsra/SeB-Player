package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Cloud + safety guard: SAF Drive-folder library (no fake Google
 * sign-in — there is no OAuth client ID), auto-backup reusing the
 * existing Store.exportJson payload, real StatFs storage-low
 * warning, and the reusable undo bar. Pure-logic assertions plus
 * source guards so the honest copy and wiring cannot regress.
 */
class CloudSafetyGuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return candidates.firstOrNull { it.exists() }?.readText()
            ?: error("$name not found from ${File(".").absolutePath}")
    }

    // ---- pure logic ----

    @Test fun storageLowThresholds() {
        val gib = 1024L * 1024 * 1024
        // Under 2 GiB free is low whatever the total.
        assertTrue(SebCloudLogic.isStorageLow(1 * gib, 128 * gib))
        // Under 5% free is low even above 2 GiB.
        assertTrue(SebCloudLogic.isStorageLow(4 * gib, 128 * gib))
        // Comfortable space is not low.
        assertFalse(SebCloudLogic.isStorageLow(40 * gib, 128 * gib))
        assertFalse(SebCloudLogic.isStorageLow(3 * gib, 32 * gib))
        // Unknown total never warns on invented numbers.
        assertFalse(SebCloudLogic.isStorageLow(0, 0))
        assertTrue(SebCloudLogic.isStorageCritical(100L * 1024 * 1024))
        assertFalse(SebCloudLogic.isStorageCritical(1 * gib))
    }

    @Test fun autoBackupDueDaily() {
        val day = SebCloudLogic.AUTO_BACKUP_INTERVAL_MS
        assertTrue(SebCloudLogic.backupDue(0L, 1_000_000L))
        assertFalse(SebCloudLogic.backupDue(1_000L, 1_000L + day - 1))
        assertTrue(SebCloudLogic.backupDue(1_000L, 1_000L + day))
        // Clock moved backwards: not due, no backup storm.
        assertFalse(SebCloudLogic.backupDue(10_000L, 5_000L))
    }

    @Test fun backupNamingAndPruneKeepsNewest() {
        val name = SebCloudLogic.backupFileName(1_700_000_000_000L)
        assertTrue(name.startsWith("seb-auto-backup-"))
        assertTrue(name.endsWith(".json"))
        assertTrue(SebCloudLogic.isBackupName(name))
        assertFalse(SebCloudLogic.isBackupName("film.mp4"))
        val names = (1..8).map {
            "seb-auto-backup-2026010$it-000000.json" } +
            listOf("notes.txt")
        val prune = SebCloudLogic.backupsToPrune(names, keep = 5)
        assertEquals(3, prune.size)
        assertTrue(prune.all { it.contains("2026010") })
        assertFalse(prune.any { it.contains("20260108") })
        assertTrue(SebCloudLogic.backupsToPrune(
            names.take(3), keep = 5).isEmpty())
    }

    @Test fun mediaClassificationAndOfflineName() {
        assertTrue(SebCloudLogic.isMediaName("Film.MKV", ""))
        assertTrue(SebCloudLogic.isMediaName("x", "video/mp4"))
        assertTrue(SebCloudLogic.isMediaName("song.flac", ""))
        assertFalse(SebCloudLogic.isMediaName("doc.pdf",
            "application/pdf"))
        assertFalse(SebCloudLogic.isMediaName("backup.json",
            "application/json"))
        assertEquals("a_b_c.mp4",
            SebCloudLogic.offlineFileName("a/b:c.mp4"))
        assertEquals("cloud-media",
            SebCloudLogic.offlineFileName("..."))
    }

    // ---- source guards: honest SAF shape ----

    @Test fun cloudIsSafFolderNotFakeGoogleSignIn() {
        val s = source("SebCloud.kt")
        assertTrue(s.contains("ActivityResultContracts.OpenDocumentTree()"))
        assertTrue(s.contains("takePersistableUriPermission"))
        assertTrue(s.contains("releasePersistableUriPermission"))
        assertTrue(s.contains("DocumentsContract.createDocument"))
        assertTrue(s.contains("buildChildDocumentsUriUsingTree"))
        assertTrue(s.contains("persistedUriPermissions"))
        // Honest copy: system picker + real quota, no sign-in claim.
        assertTrue(s.contains("system picker"))
        assertTrue(s.contains("15 GB"))
        assertTrue(s.contains("no Google sign-in inside"))
        assertFalse(s.contains("Sign in with Google"))
        assertFalse(s.contains("unlimited space"))
        assertFalse(s.contains("accounts.google.com"))
        assertFalse(s.contains("googleapis.com"))
    }

    @Test fun autoBackupReusesExistingPayload() {
        val s = source("SebCloud.kt")
        // Same payload BackupScreen/BackupQr export and
        // Store.importJson imports — not a second format.
        assertTrue(s.contains("Store.exportJson(ctx)"))
        assertTrue(s.contains("fun maybeAutoBackup"))
        assertTrue(s.contains("backupsToPrune"))
        assertTrue(s.contains("KEY_AUTO"))
        assertTrue(s.contains("lastBackupLabel"))
        // Settings open runs the daily check; rows are real.
        val settings = source("SebSettingsIndex.kt")
        assertTrue(settings.contains("SebCloud.maybeAutoBackup(ctx)"))
        assertTrue(settings.contains("onCloud: () -> Unit"))
        assertTrue(settings.contains("SebCloud.setAutoBackup(ctx, it)"))
        assertTrue(settings.contains("SebCloud.lastBackupLabel()"))
        assertTrue(settings.contains("SebCloud.connectedName"))
    }

    @Test fun storageWarningRealNumbersAndWiredInSpace() {
        val s = source("SebCloud.kt")
        assertTrue(s.contains("StatFs("))
        assertTrue(s.contains("availableBlocksLong"))
        assertTrue(s.contains("fun SebStorageLowBanner"))
        assertTrue(s.contains("LOW_FREE_BYTES"))
        assertTrue(s.contains("LOW_FREE_FRACTION"))
        val files = source("FilesHome.kt")
        assertTrue(files.contains("item(\"storage-low\")"))
        assertTrue(files.contains(
            "freeBytes = baseStorage.freeBytes"))
        assertTrue(files.contains(
            "totalBytes =\n                                            baseStorage.totalBytes") ||
            files.contains("baseStorage.totalBytes"))
    }

    @Test fun undoBarReusableAndWiredToRealRemoval() {
        val s = source("SebCloud.kt")
        assertTrue(s.contains("class SebUndoState"))
        assertTrue(s.contains("fun SebUndoBar"))
        assertTrue(s.contains("UNDO_TIMEOUT_MS"))
        assertTrue(s.contains("onExpire"))
        // Disconnect + offline-copy removal are undoable in cloud.
        assertTrue(s.contains("releaseGrant = false"))
        assertTrue(s.contains("Offline copy removed"))
        // FilesHome clear-thumbnails holds frames aside for undo.
        val files = source("FilesHome.kt")
        assertTrue(files.contains("frames_undo"))
        assertTrue(files.contains("SebUndoBar(undo, motion"))
        assertTrue(files.contains("undo.show("))
    }

    @Test fun cloudRowsStackTitleAndValueAt360dp() {
        // Tank trial 2026-12-18: "Cloud library (Drive fol…
        // Not connected" squeezed on one line. The general
        // settings value row now stacks title over value with
        // breathing padding; neither is single-line clipped.
        val settings = source("SebSettingsIndex.kt")
        val row = settings.substringAfter(
            "private fun GeneralValueRow(")
            .substringBefore("private fun GeneralToggleRow(")
        assertTrue(row.contains("Column(Modifier.weight(1f))"))
        assertTrue(row.contains("heightIn(min = 68.dp)"))
        assertTrue(row.contains("vertical = 13.dp"))
        assertFalse(row.contains("widthIn(max = 150.dp)"))
        // The cloud + last-backup rows themselves are real
        // and wired to the SAF folder screen.
        assertTrue(settings.contains(
            "\"Cloud library (Drive folder)\""))
        assertTrue(settings.contains("\"Last auto-backup\""))
        assertTrue(settings.contains("onCloud()"))
        val main = source("MainActivity.kt")
        assertTrue(main.contains("key == \"more:cloud\""))
        assertTrue(main.contains("SebCloudScreen("))
        // Cloud screen buttons are 48dp targets.
        val cloud = source("SebCloud.kt")
        assertFalse(cloud.contains(
            "Box(Modifier.size(44.dp).clip(CircleShape).background(Card)"))
    }

    @Test fun cloudScreenPlayDownloadUploadPaths() {
        val s = source("SebCloud.kt")
        assertTrue(s.contains("fun SebCloudScreen"))
        assertTrue(s.contains("onPlay: (Uri, String) -> Unit"))
        assertTrue(s.contains("fun downloadOffline"))
        assertTrue(s.contains("fun uploadFile"))
        assertTrue(s.contains("cloud_offline"))
        // Refuses a download that cannot fit real free space.
        assertTrue(s.contains("item.sizeBytes > info.freeBytes"))
        // All new copy goes through Settings.tr(en, ar).
        assertTrue(s.split("Settings.tr(").size > 30)
    }
}

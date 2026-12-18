package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Vault move-in / restore transaction guards (v2.6.8 publish gate:
 * a restored video disappeared and library search found nothing).
 * All files live in a JUnit temp folder — never user files.
 */
class VaultRestoreTxnTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun write(file: File, bytes: ByteArray): File {
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
        return file
    }

    @Test fun moveInThenRestoreRoundtripExactPlaceAndName() {
        val bytes = ByteArray(300_000) { (it % 251).toByte() }
        val origDir = tmp.newFolder("Movies", "only")
        val orig = write(File(origDir, "only clip.mp4"), bytes)
        val hash = VaultFileTxn.sha256(orig)

        // Vault-in: place verified copy in vault storage, only then
        // remove the original (one copy, never zero).
        val vaultFile = File(tmp.newFolder("vault", "files"), "entry-id")
        VaultFileTxn.placeVerified(vaultFile, bytes.size.toLong(), hash, "entry-id") { out ->
            orig.inputStream().use { it.copyTo(out) }
        }
        assertTrue(VaultFileTxn.matchesExpected(vaultFile, bytes.size.toLong(), hash))
        orig.delete()
        assertFalse(orig.exists())

        // Restore: exact original path/name/extension, verified,
        // only then the vault copy may be removed.
        VaultFileTxn.placeVerified(orig, bytes.size.toLong(), hash, "entry-id") { out ->
            vaultFile.inputStream().use { it.copyTo(out) }
        }
        assertTrue(orig.exists())
        assertEquals("only clip.mp4", orig.name)
        assertEquals(hash, VaultFileTxn.sha256(orig))
        assertTrue(bytes.contentEquals(orig.readBytes()))
        vaultFile.delete()
        // No half-moved temp left behind.
        assertTrue(origDir.listFiles()!!.none { VaultFileTxn.isRestoreTemp(it.name) })
    }

    @Test fun failureKeepsSourceCopyAndLeavesNoDestOrTemp() {
        val bytes = "video-bytes".toByteArray()
        val vaultFile = write(File(tmp.newFolder("vault"), "entry-id"), bytes)
        val destDir = tmp.newFolder("Movies")
        val dest = File(destDir, "clip.mp4")

        // Writer dies mid-copy.
        try {
            VaultFileTxn.placeVerified(dest, bytes.size.toLong(), "", "entry-id") { out ->
                out.write(bytes, 0, 3)
                throw RuntimeException("disk full")
            }
            fail("expected VaultRestoreException")
        } catch (e: VaultRestoreException) {
            assertTrue(e.message!!.contains("kept in the Vault"))
        }
        assertTrue(vaultFile.exists())
        assertTrue(bytes.contentEquals(vaultFile.readBytes()))
        assertFalse(dest.exists())
        assertTrue(destDir.listFiles()!!.none { VaultFileTxn.isRestoreTemp(it.name) })
    }

    @Test fun hashMismatchKeepsSourceAndLeavesNoDest() {
        val vaultFile = write(File(tmp.newFolder("vault"), "entry-id"), "abc".toByteArray())
        val dest = File(tmp.newFolder("Movies"), "clip.mp4")
        try {
            VaultFileTxn.placeVerified(dest, 3L, "0".repeat(64), "entry-id") { out ->
                vaultFile.inputStream().use { it.copyTo(out) }
            }
            fail("expected VaultRestoreException")
        } catch (e: VaultRestoreException) {
            assertFalse(e.canFallback)
        }
        assertTrue(vaultFile.exists())
        assertFalse(dest.exists())
    }

    @Test fun existingDifferentDestIsNeverOverwritten() {
        val vaultFile = write(File(tmp.newFolder("vault"), "entry-id"), "mine".toByteArray())
        val dest = write(File(tmp.newFolder("Movies"), "clip.mp4"), "someone else".toByteArray())
        try {
            VaultFileTxn.placeVerified(dest, 4L, VaultFileTxn.sha256(vaultFile), "entry-id") { out ->
                vaultFile.inputStream().use { it.copyTo(out) }
            }
            fail("expected VaultRestoreException")
        } catch (e: VaultRestoreException) {
            assertTrue(e.canFallback) // UI may offer Download/SeB
        }
        assertEquals("someone else", dest.readText())
        assertTrue(vaultFile.exists())
    }

    @Test fun alreadyPlacedExactBytesAreRecognisedForIdempotentRetry() {
        val bytes = "already restored".toByteArray()
        val dest = write(File(tmp.newFolder("Movies"), "clip.mp4"), bytes)
        assertTrue(
            VaultFileTxn.matchesExpected(
                dest, bytes.size.toLong(), VaultFileTxn.sha256(dest)))
        assertFalse(VaultFileTxn.matchesExpected(dest, bytes.size + 1L, ""))
        assertFalse(VaultFileTxn.matchesExpected(dest, bytes.size.toLong(), "f".repeat(64)))
    }

    @Test fun orphanDetectionCoversAllHalfMovedStates() {
        val orphans = VaultFileTxn.detectOrphans(
            recordIds = setOf("kept-moved", "kept-legacy", "missing-one"),
            movedFileNames = listOf("kept-moved", "orphan-file"),
            blobFileNames = listOf("kept-legacy.enc", "orphan-blob.enc"),
            tempNames = listOf(".seb-restore-kept-moved.tmp", "clip.mp4"),
        )
        assertEquals(listOf("orphan-file"), orphans.orphanFiles)
        assertEquals(listOf("missing-one"), orphans.missingRecords)
        assertEquals(listOf("orphan-blob"), orphans.orphanBlobs)
        assertEquals(listOf(".seb-restore-kept-moved.tmp"), orphans.halfMovedTemps)
        assertEquals("kept-moved", VaultFileTxn.restoreTempId(".seb-restore-kept-moved.tmp"))
        assertNull(VaultFileTxn.restoreTempId("clip.mp4"))
    }

    @Test fun restoreDestResolutionNeverGuesses() {
        val root = "/storage/emulated/0"
        // Exact recorded path wins.
        assertEquals(
            "/storage/emulated/0/Movies/only/clip.mp4",
            VaultFileTxn.resolveRestoreDest(
                "/storage/emulated/0/Movies/only/clip.mp4", "", "", "clip.mp4", root))
        // SAF primary-storage document uri decodes to the real place.
        assertEquals(
            "/storage/emulated/0/Movies/only/clip.mp4",
            VaultFileTxn.resolveRestoreDest(
                "",
                "content://com.android.externalstorage.documents/document/" +
                    "primary%3AMovies%2Fonly%2Fclip.mp4",
                "", "clip.mp4", root))
        // Real MediaStore relative path + name.
        assertEquals(
            "/storage/emulated/0/Movies/only/clip.mp4",
            VaultFileTxn.resolveRestoreDest("", "", "Movies/only/", "clip.mp4", root))
        // Unknown original place: null, so the UI asks first instead
        // of silently restoring to a guessed folder.
        assertNull(VaultFileTxn.resolveRestoreDest("", "", "", "clip.mp4", root))
        assertNull(
            VaultFileTxn.safPrimaryPath(
                "content://com.android.externalstorage.documents/document/" +
                    "1234-5678%3AMovies%2Fclip.mp4"))
    }

    @Test fun zeroByteFilePlacesAndVerifies() {
        val empty = write(File(tmp.newFolder("vault"), "empty"),
            ByteArray(0))
        val hash = VaultFileTxn.sha256(empty)
        val dest = File(tmp.newFolder("Download"), "empty.txt")
        VaultFileTxn.placeVerified(dest, 0L, hash, "empty") { }
        assertTrue(dest.isFile)
        assertEquals(0L, dest.length())
        assertTrue(VaultFileTxn.matchesExpected(dest, 0L, hash))
        assertFalse(VaultFileTxn.matchesExpected(dest, 1L, ""))
    }

    @Test fun restoreCollisionGetsNumberedName() {
        val dir = tmp.newFolder("Movies")
        write(File(dir, "clip.mp4"), "a".toByteArray())
        assertEquals("clip (1).mp4",
            VaultFileTxn.collisionFreeDest(
                File(dir, "clip.mp4")).name)
        write(File(dir, "clip (1).mp4"), "b".toByteArray())
        assertEquals("clip (2).mp4",
            VaultFileTxn.collisionFreeDest(
                File(dir, "clip.mp4")).name)
        write(File(dir, "notes"), "c".toByteArray())
        assertEquals("notes (1)",
            VaultFileTxn.collisionFreeDest(
                File(dir, "notes")).name)
        assertEquals("free.mp4",
            VaultFileTxn.collisionFreeDest(
                File(dir, "free.mp4")).name)
    }

    @Test fun sniffedExtensionKeepsRecoveredFilesIndexable() {
        val mp4Head = byteArrayOf(0, 0, 0, 24) + "ftypisom".toByteArray()
        assertEquals("mp4" to "video/mp4", VaultFileTxn.sniffType(mp4Head))
        val mkvHead = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte())
        assertEquals("mkv" to "video/x-matroska", VaultFileTxn.sniffType(mkvHead))
        assertEquals(
            "" to "application/octet-stream",
            VaultFileTxn.sniffType(byteArrayOf(1, 2, 3)))
    }
}

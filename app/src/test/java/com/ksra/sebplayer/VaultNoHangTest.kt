package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Vault no-hang publish gate (v2.6.9: device froze in the Vault).
 * Streaming/cancel/progress, secure delete, search/folders,
 * intruder log, and static ANR guards so main-thread IO and
 * whole-file re-hashing cannot silently return.
 */
class VaultNoHangTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun source(): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/Vault.kt"),
            File("src/main/java/com/ksra/sebplayer/Vault.kt"),
            File("../app/src/main/java/com/ksra/sebplayer/Vault.kt"))
        return candidates.firstOrNull { it.exists() }?.readText()
            ?: error("Vault.kt not found from ${File(".").absolutePath}")
    }

    @Test fun copyStreamingIsBoundedProgressAndCancellable() {
        val bytes = ByteArray(2_000_000) { (it % 253).toByte() }
        val out = ByteArrayOutputStream()
        val seen = mutableListOf<Int>()
        val n = VaultFileTxn.copyStreaming(
            ByteArrayInputStream(bytes), out, bytes.size.toLong(),
            "Hiding", { it.percent?.let(seen::add) })
        assertEquals(bytes.size.toLong(), n)
        assertTrue(bytes.contentEquals(out.toByteArray()))
        assertTrue(seen.isNotEmpty() && seen.last() == 100)
        assertTrue(VaultFileTxn.BUFFER_BYTES <= 128 * 1024)

        // Cancel mid-copy throws; caller cleanup owns the temp.
        var checks = 0
        try {
            VaultFileTxn.copyStreaming(
                ByteArrayInputStream(bytes), ByteArrayOutputStream(),
                bytes.size.toLong(), "Hiding", null,
                { ++checks > 3 })
            fail("expected VaultCancelledException")
        } catch (e: VaultCancelledException) {
            assertTrue(e.message!!.contains("kept"))
        }
    }

    @Test fun cancelledRestoreKeepsVaultCopyAndLeavesNoDestOrTemp() {
        val bytes = ByteArray(1_500_000) { (it % 251).toByte() }
        val vaultFile = File(tmp.newFolder("vault"), "entry")
            .apply { writeBytes(bytes) }
        val destDir = tmp.newFolder("Movies")
        val dest = File(destDir, "clip.mp4")
        var checks = 0
        try {
            VaultFileTxn.placeVerified(
                dest, bytes.size.toLong(),
                VaultFileTxn.sha256(vaultFile), "entry",
                null, { ++checks > 4 }) { out ->
                vaultFile.inputStream().use { ins ->
                    VaultFileTxn.copyStreaming(
                        ins, out, bytes.size.toLong(), "Restoring",
                        null, { checks > 4 })
                }
            }
            fail("expected VaultCancelledException")
        } catch (e: VaultCancelledException) {
            // expected
        }
        assertTrue(vaultFile.exists())
        assertTrue(bytes.contentEquals(vaultFile.readBytes()))
        assertFalse(dest.exists())
        assertTrue(destDir.listFiles()!!
            .none { VaultFileTxn.isRestoreTemp(it.name) })
    }

    @Test fun placeVerifiedHashesWhileWriting() {
        // Wrong expected hash is caught from the write digest,
        // with no second whole-file read needed.
        val src = File(tmp.newFolder("v"), "e")
            .apply { writeBytes("abc".toByteArray()) }
        val dest = File(tmp.newFolder("Movies"), "clip.mp4")
        try {
            VaultFileTxn.placeVerified(dest, 3L, "0".repeat(64), "e") {
                out -> src.inputStream().use { it.copyTo(out) } }
            fail("expected VaultRestoreException")
        } catch (e: VaultRestoreException) {
            assertFalse(e.canFallback)
        }
        assertFalse(dest.exists())
        assertTrue(src.exists())
    }

    @Test fun secureOverwriteZeroesAndTruncates() {
        val f = File(tmp.newFolder("vault"), "entry")
            .apply { writeBytes(ByteArray(500_000) { 7 }) }
        val seen = mutableListOf<Int>()
        VaultFileTxn.secureOverwrite(f) {
            it.percent?.let(seen::add) }
        assertTrue(f.exists())
        assertEquals(0L, f.length())
        assertEquals(100, seen.last())
        // Missing file is a no-op, never a crash.
        VaultFileTxn.secureOverwrite(File(tmp.root, "nope"))
    }

    @Test fun searchAndFoldersFilter() {
        val a = VaultEntry("1", "Beach.mp4", "video/mp4", 1, 1,
            moved = true, folder = "Trips")
        val b = VaultEntry("2", "lab.pdf", "application/pdf", 1, 2,
            moved = true)
        val c = VaultEntry("3", "beach notes.txt", "text/plain", 1, 3,
            moved = true, folder = "Trips")
        val all = listOf(a, b, c)
        assertEquals(listOf(a, c),
            filterVaultEntries(all, "beach", null))
        assertEquals(listOf(a, c),
            filterVaultEntries(all, "", "Trips"))
        assertEquals(listOf(b), filterVaultEntries(all, "", ""))
        assertEquals(listOf(c),
            filterVaultEntries(all, "notes", "Trips"))
        assertEquals("My Trips", sanitizeVaultFolder("  My/Trips  "))
        assertEquals("", sanitizeVaultFolder(" / "))
    }

    @Test fun intruderLogCapsAndRoundTrips() {
        var log = emptyList<Long>()
        repeat(80) { log = VaultIntruderLog.append(log, 1000L + it) }
        assertEquals(VaultIntruderLog.MAX_ENTRIES, log.size)
        assertEquals(1079L, log.last())
        assertEquals(log,
            VaultIntruderLog.parse(VaultIntruderLog.encode(log)))
        assertEquals(listOf(5L),
            VaultIntruderLog.parse("junk\n5\n-3\n"))
    }

    @Test fun autoLockOptionsAreSane() {
        // Default is on-leave (-1); positive choices are idle
        // timeouts on top of the always-on background lock.
        assertEquals(-1L, Vault.DEFAULT_AUTO_LOCK_MS)
        assertTrue(Vault.AUTO_LOCK_OPTIONS_MS.all {
            it in 30_000..900_000 })
        assertEquals(listOf(0L, -1L) + Vault.AUTO_LOCK_OPTIONS_MS,
            Vault.AUTO_LOCK_CHOICES_MS)
        // Stored positive idle choice is kept; junk migrates
        // to on-leave.
        assertEquals(60_000L, normalizeVaultAutoLockMs(60_000L))
        assertEquals(0L, normalizeVaultAutoLockMs(0L))
        assertEquals(-1L, normalizeVaultAutoLockMs(123_456L))
        assertEquals(-1L, normalizeVaultAutoLockMs(-99L))
    }

    @Test fun openRouteAndPendingExpiry() {
        assertEquals(VaultOpenRoute.Play,
            vaultOpenRoute("video/mp4", "a.mp4", false))
        assertEquals(VaultOpenRoute.Play,
            vaultOpenRoute("application/octet-stream",
                "song.flac", false))
        assertEquals(VaultOpenRoute.Unsupported,
            vaultOpenRoute("application/pdf", "a.pdf", false))
        assertEquals(VaultOpenRoute.External,
            vaultOpenRoute("application/pdf", "a.pdf", true))
        assertEquals(VaultOpenRoute.Unsupported,
            vaultOpenRoute("image/jpeg", "a.jpg", false))
        val now = 10_000_000L
        assertFalse(vaultPendingExpired(now - 60_000, now))
        assertTrue(vaultPendingExpired(
            now - VaultOpenRequest.PENDING_TTL_MS - 1, now))
        assertTrue(vaultPendingExpired(0L, now))
    }

    @Test fun staticAnrGuards() {
        val s = source()
        // No MiB-scale copy buffers return.
        assertFalse(s.contains("copyTo(out, 1024 * 1024)"))
        assertFalse(s.contains("BufferedOutputStream(fos, 1024 * 1024)"))
        assertFalse(s.contains("buffered(1024 * 1024)"))
        // MediaStore delete only inside the IO hideOriginals block:
        // it must be preceded by the Dispatchers.IO wrapper.
        val del = s.indexOf("contentResolver.delete")
        assertTrue(del > 0)
        assertTrue(s.substring(0, del)
            .contains("withContext(Dispatchers.IO)"))
        // Recovery scan once per unlock, not per refresh.
        assertTrue(s.contains("if (!recoveryDone)"))
        // verify() must not re-hash moved files (double-hash freeze).
        val verifyBody = s.substring(
            s.indexOf("suspend fun verify("),
            s.indexOf("suspend fun decryptToCache("))
        assertFalse(verifyBody.contains("matchesExpected("))
        // Progress + cancel are wired (v2.7.5 spec: VaultPill
        // is gone; the transfer card's Cancel is a
        // VaultTextButton that sets cancelRequested).
        assertTrue(s.contains("VaultProgress"))
        assertTrue(s.contains("LinearProgressIndicator"))
        assertTrue(s.contains("private fun VaultTextButton("))
        assertTrue(s.contains("cancelRequested.set(true)"))
        assertTrue(s.contains("secureOverwrite"))
        // Honest label: moved files are not claimed encrypted.
        assertTrue(s.contains("not encrypted"))
        // Vault fingerprint + PIN fallback; errors surface.
        assertTrue(s.contains("Use fingerprint"))
        assertTrue(s.contains("fingerprintBusy"))
        assertTrue(s.contains("pinStatus = it"))
        assertFalse(s.contains("onError = { }"))
        assertFalse(s.contains("DORMANT"))
    }
}

package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/**
 * TASK C systems: diagnostics async append + SUBTITLE/DOWNLOAD
 * callers, download .part/notification collisions, restore
 * latch, watchdog generation, subtitle httpGet off main, dual
 * delay, embedded cue line structure. Pure helpers tested
 * directly; wiring guarded by source checks (no APK build).
 */
class TaskCSystemsTest {

    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return candidates.firstOrNull { it.exists() }
            ?.readText() ?: error("source not found: $name")
    }

    @Test fun notificationIdsWideStableDisjoint() {
        val ids = (1..2000).map {
            stableNotificationId(UUID.randomUUID().toString()) }
        // Old 256-slot scheme collided constantly at this count.
        assertTrue(ids.distinct().size > 1990)
        assertTrue(ids.all { it in 100_000 until 100_000 + 0x40_0000 })
        // Deterministic: remove/restore cancel the same id.
        assertEquals(stableNotificationId("job-1"),
            stableNotificationId("job-1"))
        assertNotEquals(stableNotificationId("job-1"),
            stableNotificationId("job-2"))
        // Torrent range disjoint from link range and fixed ids.
        val torrent = stableNotificationId("job-1", base = 5_000_000)
        assertTrue(torrent >= 5_000_000)
        assertFalse(torrent in listOf(7101, 7201, 7301, 7401, 4201))
        val link = source("LinkDownloader.kt")
        assertFalse(link.contains("hashCode() and 0xFF"))
        assertFalse(source("Torrent.kt")
            .contains("hashCode() and 0x3FF"))
    }

    @Test fun directPartNamesUniquePerJob() {
        val a = directPartName("Same Song", "11111111-aaaa")
        val b = directPartName("Same Song", "22222222-bbbb")
        assertNotEquals(a, b)
        assertTrue(a.endsWith(".part"))
        assertTrue(directPartName("Book", "id-1", ".tmp")
            .endsWith(".tmp"))
        // Same job after process death: same partial (Resume).
        assertEquals(a, directPartName("Same Song", "11111111-aaaa"))
        val link = source("LinkDownloader.kt")
        assertFalse(link.contains("val tmp = File(dir, \"\$safe.part\")"))
        assertTrue(link.contains("adoptLegacyPart"))
        assertTrue(link.contains("finalizeDirect"))
        // yt-dlp output carries the per-job tag too.
        assertTrue(link.contains("%(title,uploader,id).64s "))
    }

    @Test fun restoreLatchOnlyAfterParse() {
        val link = source("LinkDownloader.kt")
        assertFalse(link.contains(
            "if (restored) return; restored = true"))
        assertTrue(link.contains("restore failed"))
        assertTrue(link.contains("if (!restored) return"))
        assertTrue(link.contains("restore skipped one malformed"))
    }

    @Test fun watchdogBumpsGeneration() {
        val link = source("LinkDownloader.kt")
        // Both watchdogs invalidate the stuck attempt.
        assertEquals(2, Regex("watchdog failed \\(no progress\\)")
            .findAll(link).count())
        assertTrue(link.contains(
            "if (job.generation != jobGen)\n                                return@execute"))
        assertTrue(link.contains("watchdogLock"))
    }

    @Test fun diagnosticsAppendIsAsyncWithFlush() {
        val diag = source("Diagnostics.kt")
        assertTrue(diag.contains("seb-diagnostics"))
        assertTrue(diag.contains("fun flush("))
        assertTrue(diag.contains("fun appendBlocking("))
        // read() flushes so a send sees its own queued line.
        val read = diag.substringAfter("fun read(ctx: Context")
        assertTrue(read.take(600).contains("flush()"))
        // Crash path must not lose its line to async append.
        assertTrue(source("CrashLog.kt").contains("appendBlocking"))
    }

    @Test fun subtitleAndDownloadCategoriesHaveCallers() {
        assertTrue(source("Subtitles.kt")
            .contains("DiagnosticsLog.subtitle"))
        assertTrue(source("LinkDownloader.kt")
            .contains("DiagnosticsLog.download"))
    }

    @Test fun httpGetForcedOffMain() {
        val subs = source("Subtitles.kt")
        assertTrue(subs.contains(
            "private suspend fun httpGet(url: String)"))
        assertTrue(subs.contains(
            "withContext(Dispatchers.IO) { httpGetBlocking(url) }"))
        assertTrue(subs.contains("private suspend fun fetchResults"))
    }

    @Test fun dualSubsFollowPrimaryDelay() {
        val dual = listOf(
            Triple(1_000L, 3_500L, "Bonjour"),
            Triple(4_000L, 6_000L, "Au revoir"))
        assertEquals("Bonjour",
            SubtitleEngine.dualActiveText(dual, 2_000))
        // +2s delay (later): dual moves with the primary.
        assertEquals("",
            SubtitleEngine.dualActiveText(dual, 2_999, 2_000))
        assertEquals("Bonjour",
            SubtitleEngine.dualActiveText(dual, 3_000, 2_000))
        assertEquals("",
            SubtitleEngine.dualActiveText(dual, 5_500, 2_000))
        // End exclusive, like the primary track.
        assertEquals("",
            SubtitleEngine.dualActiveText(dual, 3_500))
        // Stacked cues: both lines show (sign + dialogue).
        val stacked = dual + Triple(1_500L, 3_000L, "[sign]")
        assertEquals("Bonjour\n[sign]",
            SubtitleEngine.dualActiveText(stacked, 2_000))
        assertEquals("", SubtitleEngine.dualActiveText(
            emptyList(), 2_000, 1_000))
    }

    @Test fun embeddedCuesKeepLineStructure() {
        assertEquals("- Hello\n- Hi",
            SubtitleEngine.embeddedCueText(
                listOf("- Hello\n- Hi")))
        // Stacked sign + dialogue: separate lines, not run-on.
        assertEquals("[door slams]\nWe need to go.",
            SubtitleEngine.embeddedCueText(
                listOf("[door slams]", "We need to go.")))
        // ASS break + tags + entities cleaned.
        assertEquals("Line one\nLine two & more",
            SubtitleEngine.embeddedCueText(
                listOf("<i>Line one\\NLine two &amp; more</i>")))
        // Same cue from two tracks shows once.
        assertEquals("Hello",
            SubtitleEngine.embeddedCueText(
                listOf("Hello", "Hello", null, "  ")))
        assertEquals("", SubtitleEngine.embeddedCueText(
            listOf(null, "")))
    }
}

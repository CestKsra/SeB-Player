package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Downloads/Torrent declutter guards, v2.6.9. Trial video showed
 * stacked empty sections, three "Downloads" headings, duplicated
 * torrent rows and unequal buttons; the shade card named the app
 * three times.
 */
class DownloadsDeclutterGuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        val f = candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")
        return f.readText()
    }

    @Test fun hubHidesWhenEmptyAndDoesNotDuplicateTorrents() {
        val s = source("Downloads.kt")
        assertTrue(s.contains(
            "if (linkJobs.isEmpty() && !UpdateDownload.hasJob) return"))
        // Torrents live once, as full cards in TorrentScreen.
        assertFalse(s.contains("TorrentEntryState"))
        assertFalse(s.contains("Nothing downloading"))
        // Background update + resume controls stay reachable.
        assertTrue(s.contains("UpdateDownload.pause(ctx)"))
        assertTrue(s.contains("UpdateDownload.resume(ctx)"))
        assertTrue(s.contains("LinkDownloads.retry(ctx, job)"))
    }

    @Test fun torrentScreenHidesEmptySections() {
        val s = source("Torrent.kt")
        assertTrue(s.contains(
            "if (LinkDownloads.jobs.isNotEmpty() || " +
                "UpdateDownload.hasJob)"))
        // Count lives in the Torrent section label; a second
        // "Torrent downloads (n)" heading duplicated it.
        assertFalse(s.contains("Torrent downloads ("))
        assertFalse(s.contains("Nothing here yet"))
        assertFalse(s.contains("no \" +\n                    \"Export needed"))
        // No scrolling/wrapping button rows on the cards.
        assertFalse(s.contains("FlowRow("))
    }

    @Test fun shadeCardDoesNotRepeatAppName() {
        val s = source("PlaybackService.kt")
        val card = source("MediaCard.kt")
        assertFalse(s.contains(".setSubText("))
        assertFalse(card.contains(".setSubText("))
        // Title/poster/controls wiring (MediaCard renders the
        // card from sanitized session metadata, v2.8.1).
        assertTrue(card.contains(".setContentTitle(title)"))
        assertTrue(card.contains(".setLargeIcon(art)"))
        assertTrue(card.contains("setShowActionsInCompactView"))
    }
}

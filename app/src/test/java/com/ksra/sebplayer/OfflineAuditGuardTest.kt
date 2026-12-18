package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v2.7.1 workstream H (offline audit) guards. Source-level, like the
 * other guard tests: they pin the degrade-gracefully behaviour so a
 * later edit can't silently reintroduce an offline hang — a frozen
 * "Downloading" update retrying 40 times into a dead network, a
 * 120s magnet fetch with no offline message, unbounded DLNA/SMB
 * waits behind the Services busy indicator, or an Offline Pack that
 * reports "finished" while offline.
 */
class OfflineAuditGuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        val f = candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")
        return f.readText()
    }

    @Test fun offlineDistinguishesInternetFromLan() {
        val s = source("Offline.kt")
        assertTrue(s.contains("fun isOnline"))
        assertTrue(s.contains("fun hasNetwork"))
        assertTrue(s.contains("fun waitingMsg"))
        assertTrue(s.contains("fun lanMsg"))
    }

    @Test fun updateDownloadParksOfflineInsteadOfRetrying() {
        val s = source("Updater.kt")
        // Offline check inside the retry loop, before each attempt.
        assertTrue(s.contains("class OfflineException"))
        assertTrue(s.contains("throw OfflineException"))
        assertTrue(s.contains("catch (e: Updater.OfflineException)"))
        // Parked as resumable Paused (machine prefix in both
        // languages), and restore accepts Paused-with-message.
        assertTrue(s.contains("\"Paused — \""))
        assertTrue(s.contains("it.startsWith(\"Paused\")"))
        // Fatal answers don't burn all 40 attempts.
        assertTrue(s.contains("t !is java.io.IOException"))
        // Auto-check doesn't burn its retries while offline.
        assertTrue(s.contains("if (!Offline.isOnline(ctx)) break"))
        // Manual check shows the shared loading indicator.
        assertTrue(s.contains("SebLoading(size = 22.dp)"))
    }

    @Test fun torrentFetchFailsFastOfflineAndStreamIsBounded() {
        val s = source("Torrent.kt")
        // Magnet metadata: no-network fails fast with retry, both at
        // start and when the network drops mid-fetch.
        assertTrue(s.split("Offline.hasNetwork(appContext)").size >= 3)
        assertTrue(s.contains("exactSources.take(3)"))
        assertTrue(s.contains("deadlineMs"))
        // Offline mid-download message on the card.
        assertTrue(s.contains("Offline.waitingMsg(appContext)"))
        // Local stream EOF retry is bounded, not infinite.
        assertTrue(s.contains("++emptyReads > 150"))
        // Fetching uses SebLoading, not an indeterminate bar.
        assertFalse(s.contains("CircularProgressIndicator("))
        assertTrue(s.contains("SebLoading(size = 22.dp)"))
    }

    @Test fun networkWaitsAreBoundedAndCachedDataSurvives() {
        val n = source("Network.kt")
        assertTrue(n.contains("locations.take(12)"))
        assertTrue(n.contains("SafePaths.readCapped(it, 256 * 1024)"))
        assertTrue(n.contains("SafePaths.readCapped(it, 2 * 1024 * 1024)"))
        // SMB explicit timeouts + offline cached-copy playback.
        assertTrue(n.contains("SmbConfig.builder()"))
        assertTrue(n.contains("withSoTimeout"))
        assertTrue(n.contains("fun cachedFile"))
        // Cast searching state is bounded.
        assertTrue(n.contains("No TV found"))

        val svc = source("Services.kt")
        // Every busy=true is cleared in a finally (no stuck spinner).
        assertTrue(svc.split("busy = true").size - 1 <=
            svc.split("finally { busy = false }").size - 1)
        // LAN gates + cached listings kept on failure.
        assertTrue(svc.contains("Offline.lanMsg(ctx)"))
        assertTrue(svc.contains("showing the ones found before"))
        assertTrue(svc.contains("Smb.cachedFile(ctx, entry.path)"))
        // External opens explain offline instead of a dead browser.
        assertTrue(svc.contains("Offline.msg(ctx)"))
        assertFalse(svc.contains("CircularProgressIndicator("))
    }

    @Test fun offlinePackAndDownloadsDegradePlainly() {
        val e = source("Extras.kt")
        assertTrue(e.contains("Run the Offline Pack again"))
        assertTrue(e.contains("offlineStopped"))
        assertFalse(e.contains(
            "Offline pack finished — posters, subtitles and"))

        val d = source("Downloads.kt")
        // Local thumbnail frame before any network art; network art
        // only when online.
        assertTrue(d.indexOf("job.file?.exists() == true") <
            d.indexOf("netBytesCapped(thumbUrl)"))
        assertTrue(d.contains("Offline.isOnline(ctx)"))
        assertTrue(d.contains(
            "UpdateDownload.status.startsWith(\"Paused\")"))

        val svc = source("DownloadService.kt")
        assertTrue(svc.contains("Offline — waiting to reconnect"))
        // Wake lock is bounded, not held forever.
        assertTrue(svc.contains("acquire(6 * 60 * 60 * 1000L)"))
    }
}

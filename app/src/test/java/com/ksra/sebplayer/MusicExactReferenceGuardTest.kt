package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Music exact-reference verification guard (panels 1-4 audit,
 * 2026-12-17): every audit finding stays fixed — truthful
 * highlight/source/counts, no dead controls, reference layout.
 */
class MusicExactReferenceGuardTest {
    private fun read(name: String): String {
        val roots = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return (roots.firstOrNull { it.exists() }
            ?: error("$name not found")).readText()
    }

    @Test fun highlightMatchesContent() {
        val shell = read("MusicShell.kt")
        // Library returns to last library tab; highlight follows tab.
        assertTrue(shell.contains("tab:\$libraryTab"))
        assertTrue(shell.contains("onTabChanged"))
        assertTrue(shell.contains("libraryTab"))
        // Drawer Local files lands on Your Library's Songs view.
        assertTrue(shell.contains("onLocalFiles = {"))
        assertTrue(shell.contains("screenRequest = \"tab:Songs\""))
        // Expanded player hides banner AND bottom bar (panel 4).
        assertTrue(shell.contains("visible = !MusicMorph.expanded"))
        assertTrue(shell.contains("MusicBanner(onOpen"))
        // Account distinct from Profile; Storage is music storage.
        assertTrue(shell.contains("onOpenExisting(\"editprofile\")"))
        assertTrue(shell.contains("Music storage"))
        assertFalse(shell.contains("onStorage = { drawer = false; onOpenExisting"))
        // Counts from same deduped list, thousands separators.
        assertTrue(shell.contains("NumberFormat.getIntegerInstance()"))
        assertTrue(shell.contains("it.downloaded"))
    }

    @Test fun playingFromIsStoredNotInferred() {
        val mus = read("Music.kt")
        assertTrue(mus.contains("var sourceLabel by mutableStateOf"))
        assertTrue(mus.contains("source: String? = null"))
        assertTrue(mus.contains("indexOverride"))
        assertTrue(mus.contains("MusicPlayer.sourceLabel"))
        // Preparing is observable, spinner instead of lying Play.
        assertTrue(mus.contains("var preparing by mutableStateOf"))
        val banner = read("MusicBanner.kt")
        assertTrue(banner.contains("MusicPlayer.preparing"))
        assertTrue(banner.contains("SebLoading("))
        assertTrue(banner.contains("detectHorizontalDragGestures"))
    }

    @Test fun classificationAndDownloadsTruthful() {
        val mus = read("Music.kt")
        assertTrue(mus.contains("val downloaded: Boolean = false"))
        assertTrue(mus.contains("downloaded = true"))
        // No title-word heuristics / 20-minute cap classifying songs out.
        assertFalse(mus.contains("20 * 60"))
        // Lyrics: network failure never negative-cached.
        assertTrue(mus.contains("definitive"))
    }

    @Test fun playlistsDetailInPlaceNoBadges() {
        val mus = read("Music.kt")
        assertFalse(mus.contains("Songs are listed below"))
        assertTrue(mus.contains("playlistRow:"))
        assertTrue(mus.contains("query: String = \"\""))
        assertTrue(mus.contains("playlistsTick"))
    }

    @Test fun qualityWiredToExtractor() {
        val dl = read("LinkDownloader.kt")
        assertTrue(dl.contains("qualityBitrateKbps"))
        assertFalse(dl.contains("\"192K\""))
        assertFalse(dl.contains("Converted \u2022 192 kbps"))
    }

    @Test fun drawerTruthful() {
        val drawer = read("MusicDrawer.kt")
        assertTrue(drawer.contains("Avatar.load(Profile.avatarFile())"))
        assertTrue(drawer.contains("minOf(320f"))
        assertTrue(drawer.contains("0.78f"))
    }

    @Test fun noDoubleNavInset() {
        val bar = read("SebModeBar.kt")
        assertFalse(bar.contains(
            ".background(Bg)\n        .navigationBarsPadding()"))
    }

    @Test fun code136CompileFixes() {
        val mus = read("Music.kt")
        assertTrue(mus.contains("onStepChanged = { _ -> }) {"))
        val banner = read("MusicBanner.kt")
        assertTrue(banner.contains("MusicPlayer.next(ctx)"))
        assertTrue(banner.contains("MusicPlayer.prev(ctx)"))
        assertTrue(banner.contains("MusicPlayer.lastError"))
        assertFalse(banner.contains("MusicPlayer.error"))
        assertTrue(read("MusicShell.kt").contains("SebSpec.SurfaceHi"))
        val dl = read("LinkDownloader.kt")
        // parseDlInfo is top-level: it must not reference the
        // private LinkDownloads.appCtx directly (code137 CI fix).
        assertTrue(dl.contains("fun audioQualityKbps(): Int"))
        assertTrue(dl.contains("LinkDownloads.audioQualityKbps()"))
        assertFalse(dl.contains("val mp3Kbps = appCtx"))
    }
}

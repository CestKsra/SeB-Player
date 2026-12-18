package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** code133 polish: entry chrome clear of system bars, pin sync,
 *  Books route alias, Music mini dot + sound panel, Downloads
 *  equal localized torrent buttons. */
class Polish133GuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return (candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")).readText()
    }

    @Test fun entryChromeUsesRawInsetsAndPinSyncs() {
        val entry = source("SebEntry.kt")
        assertTrue(entry.contains("fun sebRawSafeTop()"))
        assertTrue(entry.contains("m.dp(14f) + rawTop"))
        assertTrue(entry.contains("m.dp(30f) + rawBottom"))
        assertFalse(entry.contains(".statusBarsPadding()"))
        assertFalse(entry.contains(".navigationBarsPadding()"))
        assertTrue(entry.contains("EntryHome.setClip(ctx, scene.clip)"))
        assertTrue(entry.contains("remember(clip, url)"))
        assertTrue(entry.contains("onPlayerError"))
    }

    @Test fun booksLibraryRouteAliasesShell() {
        val main = source("MainActivity.kt")
        val shell = source("BooksHomeShell.kt")
        assertFalse(main.contains(
            "more:booksLibrary\" -> BooksScreen"))
        assertTrue(main.contains("Legacy route name aliases"))
        assertTrue(shell.contains("readerReturn"))
        assertTrue(shell.contains("BooksOpenRequest.peek()"))
    }

    @Test fun musicAndDownloadsPolish() {
        val banner = source("MusicBanner.kt")
        val music = source("Music.kt")
        val torrent = source("Torrent.kt")
        assertTrue(banner.contains(".height(6.dp)"))
        assertTrue(music.contains("else if (!showLyrics) showQueue = true"))
        assertTrue(torrent.contains(
            "Settings.tr(\"Delete\", \"احذف\")"))
        assertTrue(torrent.split(".height(52.dp)").size >= 6)
    }
}

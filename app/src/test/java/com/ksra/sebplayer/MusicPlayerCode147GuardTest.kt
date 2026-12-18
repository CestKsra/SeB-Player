package com.ksra.sebplayer

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** code147: elegant Now Playing — two-line Playing-from header,
 *  big artwork, active lyric line, title/artist + check disc,
 *  seek, shuffle/prev/play/next/repeat, device/share/queue row,
 *  always-visible Lyrics card. Own SeB amber style. */
class MusicPlayerCode147GuardTest {
    private fun read(name: String): String {
        val roots = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return (roots.firstOrNull { it.exists() }
            ?: error("$name not found")).readText()
    }

    @Test fun headerArtworkLyricLine() {
        val mus = read("Music.kt")
        assertTrue(mus.contains("\"Playing from\""))
        assertTrue(mus.contains("Icons.Outlined.MoreVert"))
        assertTrue(mus.contains(".aspectRatio(1f)"))
        assertTrue(mus.contains("val activeLyric = lyrics.lastOrNull"))
        assertTrue(mus.contains("playerExpanded) && lyrics.isEmpty()"))
    }

    @Test fun controlsAndCheckDisc() {
        val mus = read("Music.kt")
        assertTrue(mus.contains("Icons.Outlined.Check"))
        assertTrue(mus.contains("Icons.Outlined.Shuffle"))
        assertTrue(mus.contains("Icons.Outlined.SkipPrevious"))
        assertTrue(mus.contains("PlayDisc(76, MusicPlayer.playing,"))
        assertTrue(mus.contains("Icons.Outlined.SkipNext"))
        assertTrue(mus.contains("Icons.Outlined.Repeat"))
    }

    @Test fun deviceShareQueueLyricsCard() {
        val mus = read("Music.kt")
        assertTrue(mus.contains("Icons.Outlined.Headphones"))
        assertTrue(mus.contains("Icons.Outlined.Share"))
        assertTrue(mus.contains("Icons.Outlined.QueueMusic"))
        assertTrue(mus.contains("Lyrics card (code147)"))
        assertTrue(mus.contains("Icons.Outlined.OpenInFull"))
    }
}

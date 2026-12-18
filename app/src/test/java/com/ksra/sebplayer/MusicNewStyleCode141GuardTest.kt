package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** code141: new clean Music is basis of every route; old
 *  Music/Discovery/Library bar and 2-col Albums/Artists grid
 *  must never surface again. */
class MusicNewStyleCode141GuardTest {
    private fun read(name: String): String {
        val roots = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return (roots.firstOrNull { it.exists() }
            ?: error("$name not found")).readText()
    }

    @Test fun noOldMusicBarAnywhere() {
        val bar = read("SebModeBar.kt")
        assertFalse(bar.contains(
            "SebMode.MUSIC, SebMode.DISCOVERY, SebMode.LIBRARY"))
        val shell = read("MusicShell.kt")
        assertTrue(shell.contains("\"Your Library\""))
        assertTrue(shell.contains("MusicBanner("))
    }

    @Test fun listRowsAreDefault() {
        val mus = read("Music.kt")
        assertTrue(mus.contains(
            "getBoolean(\"density_compact\", true)"))
        assertTrue(mus.contains("private fun MusicListRow("))
        assertFalse(mus.contains("albums.chunked(2)"))
        assertFalse(mus.contains("artists.chunked(2)"))
    }
}

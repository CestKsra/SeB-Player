package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Music owns its library. Trial 2026-12-17: Music's bottom Library
 * cell opened the Films library. Each mode's Library is its own:
 * Your Library = Songs/Albums/Artists/Playlists/Downloads over the
 * device's audio, with no Films data or routing shared into Music.
 * IA 2026-12-18: Home / Search / Your Library are three distinct
 * destinations; Home is not the library grid in disguise.
 */
class MusicLibrarySeparationTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        val f = candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")
        return f.readText()
    }

    @Test fun musicLibraryNeverRoutesToFilms() {
        val shell = source("MusicShell.kt")
        val main = source("MainActivity.kt")
        val music = source("Music.kt")
        // No Films library data or callback enters Music.
        assertFalse(shell.contains("onLibrary"))
        assertFalse(shell.contains("List<VideoItem>"))
        assertFalse(music.contains("library: List<VideoItem>"))
        assertFalse(main.contains("onLibrary = { moreScreen = \"films\" }"))
        // Library selection stays inside the music screen.
        assertTrue(shell.contains("\"Library\" -> {"))
        assertTrue(shell.contains("tab:\$libraryTab"))
        assertTrue(music.contains("req == \"home\" -> {"))
        // Home is the landing and its own screen; Library lands
        // on the last library tab, never the same screen twice.
        assertTrue(music.contains("mutableStateOf(\"Home\")"))
        assertTrue(shell.contains(
            "\"Home\" -> { destination = \"Home\"; request(\"home\") }"))
        assertTrue(shell.contains("\"Your Library\""))
    }
}

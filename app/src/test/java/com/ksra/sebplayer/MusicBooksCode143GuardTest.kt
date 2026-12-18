package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** code143: Music sizes reasonable (smaller chips/cards/
 *  headers/mini-player, pages kept), Books shelf/my-books
 *  overlap + lag fixes, short clean file display names. */
class MusicBooksCode143GuardTest {
    private fun read(name: String): String {
        val roots = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return (roots.firstOrNull { it.exists() }
            ?: error("$name not found")).readText()
    }

    @Test fun musicSizesSmallerPagesKept() {
        val mus = read("Music.kt")
        assertTrue(mus.contains("heightIn(min = 40.dp)"))
        assertTrue(mus.contains("MINI_PLAYER_SLOT_DP = 68"))
        assertTrue(mus.contains("PlayDisc(40, MusicPlayer.playing"))
        assertTrue(mus.contains("CuratedPlaylists.chunked(3)"))
        val f = read("MusicFilters.kt")
        assertTrue(f.contains(
            "listOf(\"Music\", \"Playlists\", \"Songs\", \"Podcasts\")"))
        assertTrue(f.contains("fontSize = 25.sp"))
        assertTrue(f.contains("size = 42"))
        assertTrue(mus.contains("Discover podcasts"))
    }

    @Test fun booksOverlapAndLagFixes() {
        // Strip comments: BooksHome explains the old bug in a
        // comment naming Modifier.rotate(-90f); only real code
        // must not call it.
        val home = read("BooksHome.kt").lines()
            .joinToString("\n") { it.substringBefore("//") }
        // Rotated spine label measured swapped + clipped,
        // never a 118dp layout inside a 34dp spine.
        assertFalse(home.contains(".rotate(-90f)"))
        assertTrue(home.contains("placeRelativeWithLayer"))
        assertTrue(home.contains("clipToBounds()"))
        // Shelf column width fixed from spine count.
        assertTrue(home.contains("spineCount * 34"))
        // No per-tile press animation in lazy rows.
        assertFalse(home.contains(".sebModePress { onOpenBook(b) }"))
        assertTrue(home.contains("b.shortDisplayTitle"))
        assertTrue(home.contains("book.shortDisplayTitle"))
    }

    @Test fun shortCleanFileNames() {
        assertEquals("Atomic Habits",
            cleanBookTitle("Atomic_Habits.by.James--Clear.pdf"))
        assertEquals("Some Unknown Title Here",
            cleanBookTitle("Some_Unknown.Title_Here.pdf"))
        assertEquals("Dr. Jekyll",
            cleanBookTitle("Dr. Jekyll.epub"))
        assertEquals("My New Book",
            cleanBookTitle("My_New_Book.pdf"))
        val long = shortBookTitle(
            "The_Very_Long_Title_Of_A_Book_That_Keeps_Going_" +
                "And_Going_Without_Stopping.pdf")
        assertTrue(long.length <= 43)
        assertTrue(long.endsWith("…"))
        assertFalse(long.contains("_"))
        assertFalse(long.contains(".pdf"))
    }
}

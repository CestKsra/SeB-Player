package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Scope B guards (trial 22121/22122/22123 + music reference sheets):
 * Music exact reference, working free Discovery, separate Music
 * library, visible Films ratings, Books one bottom bar.
 */
class ScopeBMusicBooksFilmsGuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        val f = candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")
        return f.readText()
    }

    @Test fun musicFilterLineCannotExpandFirstTab() {
        val f = source("MusicFilters.kt")
        val m = source("Music.kt")
        // Code140: fixed equal-weight chips replaced the filter
        // line entirely, so no chip can expand and hide others:
        // every chip takes weight(1f) in fixed rows of three.
        assertTrue(f.contains("SebMusicHomeChips"))
        assertTrue(f.contains("SebMusicLibraryChips"))
        assertTrue(m.contains("SebMusicLibraryChips.chunked(3)"))
        assertTrue(m.contains("modifier = Modifier.weight(1f)"))
        assertFalse(m.contains("MusicFilterLine("))
    }

    @Test fun musicLibraryHasNoClippedChipsOrSearchPill() {
        val m = source("Music.kt")
        assertFalse(m.contains("listOf(\"All\", \"Favorites\", \"Downloaded\")"))
        assertFalse(m.contains("Play a song first"))
        assertTrue(m.contains("showSoundSheet = true"))
        // Search expands on tap; resting layout is the reference.
        assertTrue(m.contains("if (searchOpen || query.isNotEmpty())"))
    }

    @Test fun musicDrawerMatchesReferenceRows() {
        val d = source("MusicDrawer.kt")
        assertTrue(d.contains("Icons.Outlined.PersonOutline"))
        assertTrue(d.contains("Icons.Outlined.CreditCard"))
        assertTrue(d.contains("Icons.Outlined.Bedtime"))
        assertTrue(d.contains("Icons.Outlined.GraphicEq"))
        assertFalse(d.contains("Listening stats"))
        assertFalse(d.contains("ChevronRight"))
    }

    @Test fun musicDiscoveryIsRealFreeCatalogue() {
        val d = source("MusicDiscovery.kt")
        val m = source("Music.kt")
        assertTrue(m.contains("fun trendingAudius"))
        assertTrue(m.contains("/v1/tracks/trending"))
        assertTrue(d.contains("FullSources.trendingAudius"))
        assertTrue(d.contains("FullSources.searchAudius"))
        assertTrue(d.contains("FullSources.searchArchive"))
        // Every free row is labelled with its source.
        assertTrue(d.contains("freeSourceLabel"))
        // Albums/artists carry covers, not bare text rows.
        assertTrue(d.contains("LibraryRow("))
    }

    @Test fun filmsRatingPillIsVisibleOnPosters() {
        val r = source("SebRail.kt")
        val d = source("SebDiscovery.kt")
        assertTrue(r.contains("Bg.copy(alpha = 0.86f)"))
        assertTrue(r.contains("Text(\"\\u2605\", color = Amber"))
        assertFalse(r.contains("TextMuted.copy(alpha = 0.18f)"))
        // One pill shape on library and discovery posters.
        assertTrue(d.contains("SebRatingPill(item.rating!!"))
    }

    @Test fun booksOneBottomBarAndNoRescan() {
        val b = source("Books.kt")
        val shell = source("BooksHomeShell.kt")
        assertFalse(b.contains("Triple(\"Files\""))
        assertFalse(b.contains("tab = \"Files\""))
        assertTrue(b.contains("initialBooks"))
        assertTrue(shell.contains("initialBooks = books"))
        // Grouped once off-main, reused by header + shelves
        // (2026-12-17: in-composition grouping was the lag).
        assertTrue(b.contains(
            "libraryGroups = withContext(Dispatchers.Default)"))
        assertFalse(b.contains("val headerCounts"))
        // Cover work is bounded.
        assertTrue(b.contains("bookCoverGate"))
        // Discovery dedupes by title+author, not only id.
        assertTrue(b.contains(
            "normalizeBookTitle(it.title) + \"|\""))
    }
}

package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 2026-12-17 trial: "لسا في تعليق هنا" (Books still lags) +
 * "الكتب المتحمله مش ظاهره ليه" (downloaded books don't show),
 * screenshot: Continue "The Prince 7 of 684" over "Reading now:
 * Nothing opened yet", 7 Books vs Unshelved 14 + shelf +9.
 *
 * Root causes guarded here:
 * 1. Discovery downloads land in filesDir/books/<Title>.epub
 *    (LinkDownloads subDir "books"); the scan walk must keep
 *    that root + .epub/.pdf, and a finished download must
 *    invalidate the 90 s scan cache and clear any old hidden
 *    flag, or the rescan filters it straight back out.
 * 2. The shell owned a stale copy of the library: BooksScreen
 *    local state (download insert) never reported up, and
 *    remember(initialBooks) reset local state whenever the
 *    shell list changed identity. One list, both directions.
 * 3. A download finishing while Books was not composed was
 *    seeded into seenDone, so no watcher/rescan ever ran.
 * 4. Home counted grouped books in the tile but copies on the
 *    shelves; Reading now excluded the only opened book.
 * 5. Lag: grouping/prefs/regex work in composition on the UI
 *    thread; filters re-ran per recomposition.
 */
class BooksDownloadLagGuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return (candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")).readText()
    }

    @Test fun downloadDirIsScannedWithBookExtensions() {
        val books = source("Books.kt")
        // Discovery + link downloads save under subDir "books".
        assertTrue(books.contains(
            "b.title + \".epub\", \"books\")"))
        // Scan roots include that exact dir, first.
        assertTrue(books.contains(
            "roots += File(ctx.filesDir, \"books\")"))
        // Walk accepts every downloaded My-books format.
        assertTrue(books.contains(
            "if (bookFormatOf(name) !in bookHomeFormats) continue"))
        // SeB-downloaded id/classification keeps it a book.
        assertTrue(books.contains("\"file:\" + f.name"))
        assertTrue(books.contains(
            "if (id.startsWith(\"file:\")) return true"))
        // filesDir itself is top-level only (no recursive
        // re-walk of books/ + all app data per scan).
        assertTrue(books.contains(
            "if (root.absolutePath == " +
                "ctx.filesDir.absolutePath)"))
    }

    @Test fun downloadCompletionInvalidatesCacheAndUnhides() {
        val books = source("Books.kt")
        assertTrue(books.contains(
            "internal fun registerDownloadedBook"))
        assertTrue(books.contains(
            "BooksStore.setHidden(ctx, item, false)"))
        assertTrue(books.contains("invalidateBooksScanCache()"))
        assertTrue(books.contains(
            "internal fun invalidateBooksScanCache()"))
        // Both watchers register, neither inserts raw.
        val shell = source("BooksHomeShell.kt")
        assertTrue(shell.contains("registerDownloadedBook(ctx, f)"))
        assertTrue(books.contains("registerDownloadedBook(ctx, f)"))
    }

    @Test fun oneLibraryListAcrossModeSwitches() {
        val books = source("Books.kt")
        val shell = source("BooksHomeShell.kt")
        // Local state is not reset by shell-list identity.
        assertFalse(books.contains(
            "var books by remember(initialBooks)"))
        assertFalse(books.contains(
            "var loading by remember(initialBooks)"))
        // Library/Discovery changes report up to the shell.
        assertTrue(books.contains("onBooksChanged: " +
            "(List<BookItem>) -> Unit"))
        assertTrue(books.contains(
            "LaunchedEffect(books) { onBooksChanged(books) }"))
        assertTrue(shell.contains("onBooksChanged = { updated ->"))
        // Shell watches downloads itself (Home showing).
        assertTrue(shell.contains("seenDoneBooks"))
        assertTrue(shell.contains("scanBooks(ctx, force = true)"))
        // Entry check for downloads finished while away.
        assertTrue(books.contains("missingDone"))
    }

    @Test fun homeCountsAndReadingNowShareGroupedData() {
        val data = source("BooksHomeData.kt")
        val home = source("BooksHome.kt")
        // Shelves/counts derive from grouped primaries.
        assertTrue(data.contains("val primaries = groups.map"))
        assertTrue(data.contains("booksCount = primaries.size"))
        assertTrue(data.contains("primaryByAnyId"))
        // No second grouping for the stat tile.
        assertFalse(home.contains("val booksCount by produceState"))
        assertTrue(home.contains("model.booksCount"))
        // My books carries every grouped downloaded item.
        assertTrue(data.contains("val myBooks"))
        assertTrue(home.contains("\"My books\""))
        assertFalse(home.contains(
            "b.id != model.continueBook?.id"))
    }

    @Test fun noGroupingOrRegexWorkInCompositionHotPaths() {
        val books = source("Books.kt")
        // Library grouping is off-main with stale-while-recompute.
        assertTrue(books.contains(
            "libraryGroups = withContext(Dispatchers.Default)"))
        assertFalse(books.contains(
            "val libraryGroups = remember(books, favTick, tick)"))
        // Search filters memoised on groups+query only.
        assertTrue(books.contains(
            "val filteredGroups = remember(libraryGroups, query)"))
        // Long-press sheet regroup is remembered, not per-frame.
        assertTrue(books.contains(
            "val group = remember(b.id, books)"))
        // Title cleaning memoised; regexes hoisted out of calls.
        assertTrue(books.contains("cleanTitleMemo"))
        assertTrue(books.contains("private val studyRegex"))
        assertFalse(books.contains(
            "val studyRegex = listOf(") &&
            books.indexOf("val studyRegex") >
            books.indexOf("internal fun hasStudySignal"))
        // Discovery match is title+author, not title-only.
        assertTrue(books.contains("bookAuthorKey(b.author)"))
        assertFalse(books.contains(
            "books.associateBy { it.title.lowercase() }"))
    }
}

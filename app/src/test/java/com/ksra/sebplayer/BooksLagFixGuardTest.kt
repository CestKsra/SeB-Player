package com.ksra.sebplayer

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * 2026-12-18 Books lag fixes (PLAN §2 items 1-6): entry
 * contention, page-flip recomposition, pagination
 * cancellation/cache, Perf cover gate, lazy My Books,
 * download-watcher isolation. Behaviour tests where the
 * logic is pure; source guards where it is Compose wiring.
 * Device lag itself is only proven by the Redmi A5 trial.
 */
class BooksLagFixGuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return (candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")).readText()
    }

    private fun fakeUri(): android.net.Uri {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val unsafe = unsafeClass.getDeclaredField("theUnsafe")
            .apply { isAccessible = true }.get(null)
        return unsafeClass.getDeclaredMethod("allocateInstance",
            Class::class.java).apply { isAccessible = true }
            .invoke(unsafe,
                android.net.FakeUri::class.java) as android.net.Uri
    }

    private fun item(id: String, title: String = "Book $id",
            dateAdded: Long = 1, pages: Int = 0) = BookItem(
        id = id, title = title, author = "Author",
        uri = fakeUri(), epub = true, sizeBytes = 2_000_000,
        dateAdded = dateAdded, path = "Download/$id.epub",
        pages = pages, format = "epub")

    // ---- Item 1: entry contention ----

    @Test fun scanCacheLongerThan90Seconds() {
        assertTrue(BOOKS_SCAN_CACHE_MS > 90_000L)
        val books = source("Books.kt")
        assertFalse(books.contains("< 90_000"))
        // Heavy scan deferrable past the entrance animation,
        // cached index still paints first.
        assertTrue(books.contains("deferHeavyMs"))
        assertTrue(books.contains("paintedCached"))
        val shell = source("BooksHomeShell.kt")
        assertTrue(shell.contains("armBooksEntranceGate"))
        assertTrue(shell.contains("deferHeavyMs = Motion.screenMs"))
        // Cover decode waits for the entrance gate.
        assertTrue(books.contains("awaitBooksEntranceGate()"))
    }

    @Test fun unchangedScanSkipsRebuild() {
        val a = listOf(item("1"), item("2"))
        // Same displayable content, different invisible
        // fields (dateAdded): same signature, no rebuild.
        val b = listOf(item("1", dateAdded = 99),
            item("2", dateAdded = 42))
        assertEquals(booksDisplaySignature(a),
            booksDisplaySignature(b))
        // Visible changes flip the signature.
        assertNotEquals(booksDisplaySignature(a),
            booksDisplaySignature(listOf(item("1", "Renamed"),
                item("2"))))
        assertNotEquals(booksDisplaySignature(a),
            booksDisplaySignature(listOf(item("1", pages = 300),
                item("2"))))
        assertNotEquals(booksDisplaySignature(a),
            booksDisplaySignature(listOf(item("1"))))
        val shell = source("BooksHomeShell.kt")
        assertTrue(shell.contains("booksDisplaySignature(found)"))
        assertTrue(shell.contains("booksDisplaySignature(cached)"))
    }

    // ---- Item 2: page flip draw-phase only ----

    @Test fun flipReadsProgressInDrawPhaseOnly() {
        val curl = source("ReaderCurl.kt")
        assertTrue(curl.contains("fun CurlBoxLive(t: () -> Float"))
        assertTrue(curl.contains("drawWithCache"))
        assertTrue(curl.contains("drawPoints"))
        // No per-frame 220-circle paper texture left.
        assertFalse(curl.contains(
            "repeat(if (Perf.tier <= 0) 90 else 220)"))
        val books = source("Books.kt")
        assertTrue(books.contains("CurlBoxLive(t = { displayPNow() }"))
        assertTrue(books.contains(
            "CurlBoxLive(t = { 1f - displayPNow() }"))
        // No composition read of drag progress remains.
        assertFalse(books.contains(
            "val displayP = if (dragP >= 0f) dragP"))
        // At rest only the plain page composes.
        assertTrue(books.contains("else if (!flipping)"))
        // Documents' Float CurlBox contract is preserved.
        assertTrue(curl.contains("fun CurlBox(t: Float"))
    }

    // ---- Item 3: pagination cancellation + cache ----

    @Test fun paginationAbortsWhenSuperseded() {
        val text = (1..400).joinToString("\n\n") {
            "Paragraph $it with enough words to wrap onto " +
                "several visual lines of the printed page." }
        try {
            paginateBookByLines(text, 40, 20,
                shouldContinue = { false })
            fail("superseded pagination must abort")
        } catch (e: CancellationException) {
            // expected
        }
        // Mid-run abort: allow the first checks, then stop.
        var checks = 0
        try {
            paginateBookByLines(text, 40, 20,
                shouldContinue = { ++checks < 3 })
            fail("mid-run supersede must abort")
        } catch (e: CancellationException) {
            // expected
        }
        // Uncancelled pagination still produces pages.
        assertTrue(paginateBookByLines(text, 40, 20)
            .isNotEmpty())
    }

    @Test fun paginationCacheKeyedByBookTextAndLayout() {
        val text = "hello world ".repeat(100)
        val k1 = paginationCacheKey("book1", text, 40, 20)
        assertEquals(k1,
            paginationCacheKey("book1", text, 40, 20))
        assertNotEquals(k1,
            paginationCacheKey("book2", text, 40, 20))
        assertNotEquals(k1,
            paginationCacheKey("book1", text, 41, 20))
        assertNotEquals(k1,
            paginationCacheKey("book1", text, 40, 19))
        assertNotEquals(k1, paginationCacheKey("book1",
            text + "x", 40, 20))
        storePagination(k1, text.length, listOf("p1", "p2"))
        assertEquals(listOf("p1", "p2"), cachedPagination(k1))
        assertNull(cachedPagination(k1 + "-other"))
        // Very large books are not retained.
        val bigKey = paginationCacheKey("big", text, 40, 20)
        storePagination(bigKey, 3_000_000, listOf("x"))
        assertNull(cachedPagination(bigKey))
        val books = source("Books.kt")
        assertTrue(books.contains("shouldContinue = { job.isActive }"))
        assertTrue(books.contains("paginateGen"))
    }

    // ---- Item 4: cover gate by Perf ----

    @Test fun coverGateFollowsPerfTier() {
        val books = source("Books.kt")
        assertFalse(books.contains("Semaphore(3)"))
        assertTrue(books.contains("Perf.imageConcurrency"))
        assertTrue(books.contains("bookCoverGate()"))
        // Idle prefetch only where Perf allows it.
        val shell = source("BooksHomeShell.kt")
        assertTrue(shell.contains("Perf.prefetchPosters"))
    }

    // ---- Item 5: lazy expanded My Books ----

    @Test fun expandedMyBooksIsLazy() {
        val home = source("BooksHome.kt")
        assertTrue(home.contains("LazyColumn("))
        assertTrue(home.contains("items(myBookRows,"))
        assertFalse(home.contains("chunked(3).forEach"))
        assertFalse(home.contains(".verticalScroll("))
        // Collapsed lazy row and exact front-page order kept.
        assertTrue(home.contains("items(shownMyBooks"))
        val cont = home.indexOf("ContinueCard(")
        val mine = home.indexOf("\"My books\", \"كتبي\"")
        val shelf = home.indexOf("\"Shelf folders\"")
        assertTrue(cont in 0 until mine && mine < shelf)
    }

    // ---- Item 6: download watcher isolation ----

    @Test fun downloadWatchersDoNotRecomposeShells() {
        val shell = source("BooksHomeShell.kt")
        assertTrue(shell.contains("BooksShellDownloadWatcher("))
        assertTrue(shell.contains("snapshotFlow"))
        assertFalse(shell.contains("val bookJobState"))
        assertFalse(shell.contains("LaunchedEffect(bookJobState)"))
        // Finished books still register + rescan.
        assertTrue(shell.contains("registerDownloadedBook(ctx, f)"))
        assertTrue(shell.contains("scanBooks(ctx, force = true)"))
        val books = source("Books.kt")
        assertTrue(books.contains("BooksScreenDownloadWatcher("))
        assertFalse(books.contains("LaunchedEffect(bookJobState)"))
        assertTrue(books.contains("registerDownloadedBook(ctx, f)"))
    }
}

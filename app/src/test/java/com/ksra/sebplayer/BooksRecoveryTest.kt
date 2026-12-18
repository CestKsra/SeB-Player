package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** v2.6.9 publish gate: book data never disappears (Shehab
 *  21:59 "Books hung + his book disappeared"). The library
 *  used to be one live MediaStore query with no index, so a
 *  transient empty/permission-hidden scan erased it. */
class BooksRecoveryTest {

    private fun entry(id: String, title: String = "Dune",
        epub: Boolean = true, size: Long = 123_456,
        book: Boolean = true, uri: String = "content://x/$id",
        path: String = "Download/$title.epub") =
        BookIndexEntry(id, title, "", uri, epub, size, 1000L,
            path, book)

    @Test fun emptyScanNeverErasesIndex() {
        val indexed = listOf(entry("ms:7"))
        val merged = mergeBookIndex(indexed, emptyList())
        assertEquals(1, merged.size)
        assertEquals("ms:7", merged[0].id)
        assertTrue(merged[0].missing) // kept, flagged — not gone
        assertTrue(merged[0].book)
    }

    @Test fun recoveredBookKeepsOldIdAndProgressKey() {
        // MediaStore reindex / file moved: same book, new id+uri.
        val indexed = listOf(entry("ms:7"))
        val scanned = listOf(entry("path:/storage/Download/Dune.epub",
            uri = "file:///storage/Download/Dune.epub",
            path = "/storage/Download/Dune.epub"))
        val merged = mergeBookIndex(indexed, scanned)
        assertEquals(1, merged.size)
        assertEquals("ms:7", merged[0].id) // page:ms:7 survives
        assertFalse(merged[0].missing)
        assertEquals("/storage/Download/Dune.epub", merged[0].path)
    }

    @Test fun classificationFlipCannotHideKnownBook() {
        // Was a book; now found under a study-looking path and
        // the fresh scan classifies it as a file.
        val indexed = listOf(entry("ms:7", epub = false))
        val scanned = listOf(entry("ms:9", epub = false,
            book = false, path = "Telegram/lecture/Dune.pdf"))
        val merged = mergeBookIndex(indexed, scanned)
        assertEquals(1, merged.size)
        assertTrue(merged[0].book)
        assertEquals("ms:7", merged[0].id)
    }

    @Test fun newBooksAddedAndDuplicatesCollapsed() {
        val merged = mergeBookIndex(listOf(entry("ms:7")),
            listOf(entry("ms:7"), entry("ms:8", title = "Emma",
                size = 999), entry("path:/x/Emma.epub",
                title = "Emma", size = 999)))
        assertEquals(2, merged.size)
        assertTrue(merged.none { it.missing })
    }

    @Test fun neverWriteEmptyOverNonEmpty() {
        assertFalse(shouldWriteBookIndex(3, 0))
        assertTrue(shouldWriteBookIndex(0, 0))
        assertTrue(shouldWriteBookIndex(3, 1))
        val dir = Files.createTempDirectory("booksidx").toFile()
        val f = File(dir, "books_index.tsv")
        assertTrue(writeBookIndex(f, listOf(entry("ms:7"))))
        assertFalse(writeBookIndex(f, emptyList()))
        assertEquals(1, loadBookIndex(f).size)
    }

    @Test fun transactionalWriteKeepsBackupAndRoundTrips() {
        val dir = Files.createTempDirectory("booksidx2").toFile()
        val f = File(dir, "books_index.tsv")
        val tricky = entry("file:كتاب (1).epub",
            title = "كتاب\tب\tأسطر\nجديدة", uri = "file:///a b/كتاب.epub")
        assertTrue(writeBookIndex(f, listOf(tricky)))
        assertEquals(listOf(tricky), loadBookIndex(f))
        assertTrue(writeBookIndex(f,
            listOf(tricky, entry("ms:8", title = "Emma", size = 5))))
        assertEquals(2, loadBookIndex(f).size)
        // Backup holds the previous index; torn main falls back.
        assertEquals(1, decodeBookIndex(
            File(f.path + ".bak").readText()).size)
        f.writeText("SEBBOOKS1\ngarbage-line\n")
        assertEquals(1, loadBookIndex(f).size)
        assertEquals(tricky.id, loadBookIndex(f)[0].id)
        assertFalse(File(f.path + ".tmp").exists())
    }

    @Test fun corruptIndexDecodesEmptyNotCrash() {
        assertTrue(decodeBookIndex("").isEmpty())
        assertTrue(decodeBookIndex("nonsense").isEmpty())
        assertTrue(decodeBookIndex("SEBBOOKS1\n\t\t\n").isEmpty())
    }

    private fun booksSource(): String {
        val roots = listOf(
            File("app/src/main/java/com/ksra/sebplayer/Books.kt"),
            File("src/main/java/com/ksra/sebplayer/Books.kt"),
            File("../app/src/main/java/com/ksra/sebplayer/Books.kt"))
        return (roots.firstOrNull { it.exists() }
            ?: error("Books.kt not found")).readText()
    }

    @Test fun scanIsAsyncTimedOutAndRecovering() {
        val s = booksSource()
        // Recovery sources beyond the old single query.
        assertTrue(s.contains("MediaStore.Downloads"))
        assertTrue(s.contains("application/epub+zip"))
        assertTrue(s.contains("\"Download\""))
        assertTrue(s.contains("mergeBookIndex(indexed, scanned)"))
        assertTrue(s.contains("writeBookIndex(indexFile, merged)"))
        assertTrue(s.contains("migrateProgress"))
        // Hang guards: timeout + finally + cached-first.
        assertTrue(s.contains("withTimeoutOrNull(25_000)"))
        assertTrue(s.contains("onCached"))
        // Pagination off the main thread, never in composition.
        assertTrue(s.contains("withContext(Dispatchers.Default)"))
        assertFalse(s.contains(
            "remember(text, charsPerLine, linesPerPage)"))
        // Empty state explains + Rescan.
        assertTrue(s.contains("Nothing was deleted"))
        assertTrue(s.contains("Text(Settings.tr(\"Rescan\""))
    }
}

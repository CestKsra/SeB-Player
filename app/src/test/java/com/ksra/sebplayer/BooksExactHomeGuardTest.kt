package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Exact Books first page + page flip, 2026-12-17. */
class BooksExactHomeGuardTest {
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

    private fun item(title: String, format: String,
            path: String = "Download/$title.$format",
            pages: Int = 0) = BookItem(
        id = "path:$path", title = title, author = "",
        uri = fakeUri(), epub = format == "epub",
        sizeBytes = 2_000_000, dateAdded = 1, path = path,
        pages = pages, format = format)

    @Test fun distinguishesBookPdfPptxAndFile() {
        assertEquals(BookFileKind.BOOK,
            bookFileKind(item("Atomic Habits", "pdf", pages = 300)))
        assertEquals(BookFileKind.PDF,
            bookFileKind(item("Section 4 notes", "pdf")))
        assertEquals(BookFileKind.PPTX,
            bookFileKind(item("Molecular Genetics", "pptx")))
        assertEquals(BookFileKind.FILE,
            bookFileKind(item("Assignment", "docx")))
        assertEquals(BookFileKind.BOOK,
            bookFileKind(item("Novel", "epub")))
    }

    @Test fun categoryFolders() {
        assertEquals("Science", bookCategoryFolder(
            item("Molecular Genetics", "pptx")))
        assertEquals("English", bookCategoryFolder(
            item("English Grammar", "pdf")))
        assertEquals("General knowledge", bookCategoryFolder(
            item("معلومات عامة", "pdf")))
        assertEquals("Presentations", bookCategoryFolder(
            item("Untitled deck", "pptx")))
        assertEquals("Files", bookCategoryFolder(
            item("Random", "docx")))
    }

    @Test fun exactOrderAndFlipDefaults() {
        val home = source("BooksHome.kt")
        val cont = home.indexOf("ContinueCard(")
        val stats = home.indexOf("StatTile(\"${'$'}{model.booksCount}\"")
        val mine = home.indexOf("\"My books\", \"كتبي\"")
        val shelf = home.indexOf("\"Shelf folders\"")
        val quote = home.indexOf("QuoteCard(q)")
        assertTrue(cont in 0 until stats)
        assertTrue(stats < mine && mine < shelf && shelf < quote)
        assertTrue(home.contains("items(shownMyBooks"))
        assertTrue(home.contains("kind.label"))
        val data = source("BooksHomeData.kt")
        assertTrue(data.contains("page_turn_flip_v2"))
        assertTrue(data.contains("else \"curl\""))
        val docs = source("Documents.kt")
        assertTrue(docs.contains(
            "Slides flip with the same page-curl animation"))
        assertTrue(source("Books.kt").contains(
            "if (fadeOnly) 380 else 520"))
    }
}

package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v2.7.1 real-book reader: evidence titles, denser
 *  pagination, real TOC, sentence selection, PDF fit and
 *  margin-crop bounds. */
class BookReaderV271Test {

    @Test fun evidenceTitlesNeverShowJunk() {
        assertEquals("يوتوبيا",
            cleanDisplayBookTitle("يوتوبيا.pdf"))
        assertEquals("يوتوبيا",
            cleanDisplayBookTitle("6xloYeolk9JBncc (1).pdf"))
        assertEquals("يوتوبيا",
            cleanDisplayBookTitle("6xloYeolk9JBncc (2).pdf"))
        assertEquals("فن اللامبالاة",
            cleanDisplayBookTitle("فن اللامبالاه PDF.pdf"))
        assertEquals("Dune",
            cleanDisplayBookTitle("Dune - Copy.pdf"))
    }

    @Test fun pageInsetsAreRealBookSized() {
        // Was 64+84=148dp reserved (half-empty page 829).
        assertTrue(BOOK_PAGE_TOP_DP <= 40f)
        assertTrue(BOOK_PAGE_BOTTOM_DP <= 60f)
        // Page number still clears the last line.
        assertTrue(BOOK_PAGE_BOTTOM_DP >=
            BOOK_PAGE_NUMBER_BOTTOM_DP + 12f + 24f)
    }

    @Test fun arabicLinesHoldMoreThanLatinEstimate() {
        val latin = bookCharsPerLine(360f, 19f, 1f, 18f)
        val arabic = bookCharsPerLine(360f, 19f, 1f, 18f,
            rtl = true)
        assertTrue(arabic > latin)
    }

    @Test fun denserPageHoldsMoreLines() {
        // 800dp tall, 19sp, 1.45 spacing: old geometry
        // (148dp insets + spare line) held ~21 lines.
        val lines = bookPageLines(800f, 19f, 1f, 1.45f)
        assertTrue("lines=$lines", lines >= 24)
    }

    @Test fun tocFromRealHeadingsOnly() {
        val pages = listOf(
            "Chapter 1\nIt was a bright day. The road " +
                "went on and on through the fields.",
            "More prose here, nothing heading-like at all " +
                "in this page of the book at all.",
            "Chapter 2\nThe next morning came slowly.")
        val toc = bookTocEntries(pages)
        assertEquals(listOf("Chapter 1" to 0,
            "Chapter 2" to 2), toc)
        assertTrue(bookTocEntries(listOf(
            "Just prose. More prose follows here."))
            .isEmpty())
    }

    @Test fun sentenceAroundOffset() {
        val page = "First sentence here. Second one is " +
            "the target! Third follows."
        assertEquals("Second one is the target!",
            bookSentenceAt(page, page.indexOf("target")))
        assertEquals("ar|en", bookTranslatePair("كتاب"))
        assertEquals("en|ar", bookTranslatePair("book"))
    }

    @Test fun pdfFitBoxModes() {
        // A4-ish page on a tall phone.
        val whole = pdfFitBox(360f, 740f, 0.707f, 0)
        assertEquals(360f, whole.first, 0.1f)
        assertTrue(whole.second < 740f)
        val width = pdfFitBox(360f, 740f, 0.707f, 1)
        assertEquals(360f, width.first, 0.1f)
        assertEquals(360f / 0.707f, width.second, 0.5f)
        // Landscape slide fits by height in whole mode.
        val slide = pdfFitBox(360f, 740f, 1.78f, 0)
        assertEquals(360f, slide.first, 0.1f)
        assertTrue(slide.second < 210f)
    }

    @Test fun marginCropBounds() {
        // Ink only in the middle band.
        val b = pdfContentBounds(1000, 1400) { x, y ->
            x in 150..850 && y in 200..1200 }
        assertTrue(b != null)
        assertTrue(b!![0] in 100..160)
        assertTrue(b[2] in 840..920)
        // Blank page and full-bleed page: no crop.
        assertNull(pdfContentBounds(1000, 1400) { _, _ -> false })
        assertNull(pdfContentBounds(1000, 1400) { _, _ -> true })
    }
}

package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.floor

/** v2.6.8/v2.6.9 regression: the last line of a book page
 *  was half-clipped above the page number, then STILL
 *  clipped with no scroll (Shehab 2026-12-13). Root cause:
 *  pagination counted characters, so a contents/dialogue
 *  page of many short lines packed ~45 rendered lines into
 *  a ~19-line page and the overflow clipped mid-line.
 *  Pagination must place only WHOLE wrapped lines inside
 *  the floored line budget — spare line, page-number
 *  clearance and safe-area inset included — at every
 *  screen/font setting.
 *
 *  v2.7.0 regression: huge gaps between sentence fragments
 *  (Shehab: "كلام بينه مسافة ليه خليه نفس الكتاب بالظبط").
 *  Root cause: EPUB XHTML is hard-wrapped in the source
 *  (~72-char lines in the screenshot); extraction kept
 *  those formatting newlines and pagination split on every
 *  newline, inserting a blank line, so each wrapped line
 *  became a fake paragraph. Paragraphs must be
 *  reconstructed (wrapped lines join, only blank-line /
 *  indent breaks count) and pages must return reflowable
 *  justified paragraph chunks with no blank gaps, while
 *  keeping the whole-line budget above. */
class BooksPaginationTest {

    @Test fun pageNumberClearsLastLine() {
        // Text block ends well above the page number
        // (18dp bottom padding + ~12sp glyph height).
        assertTrue(BOOK_PAGE_BOTTOM_DP >=
            BOOK_PAGE_NUMBER_BOTTOM_DP + 12f + 24f)
    }

    @Test fun estimatedPageFitsWholeLinesEverywhere() {
        val screens = listOf(320f to 568f, 360f to 640f,
            360f to 800f, 412f to 915f, 800f to 1280f,
            915f to 412f) // incl. landscape
        for ((w, h) in screens)
        for (font in listOf(14f, 17f, 19f, 22f, 26f))
        for (line in listOf(1.2f, 1.4f, 1.62f, 2.0f))
        for (margin in listOf(14f, 26f, 44f))
        for (scale in listOf(0.85f, 1.0f, 1.3f, 1.5f)) {
            val chars = bookCharsPerPage(w, h, font, scale,
                line, margin)
            // Independent conservative model: glyphs as wide
            // as 0.53em, only whole lines inside the rendered
            // insets (no window reserve — the real window),
            // 8% wasted on paragraph/dialogue raggedness.
            val textW = (w - margin * 2f).coerceAtLeast(120f)
            val perLine = textW / (font * scale * 0.53f)
            val textH = h - BOOK_PAGE_TOP_DP - BOOK_PAGE_BOTTOM_DP
            val wholeLines = floor(textH /
                (font * scale * line.coerceAtLeast(1.2f)))
            val capacity = perLine * wholeLines * 0.92f
            assertTrue(
                "overflow ${w}x$h font=$font line=$line " +
                    "margin=$margin scale=$scale: " +
                    "$chars > $capacity",
                chars <= capacity)
        }
    }

    @Test fun noForcedMinimumOverflowsBigFonts() {
        // Old coerceIn(320, …) floor: at max font/spacing/
        // margin + large system font on a small screen far
        // fewer than 320 chars fit, and forcing 320 clipped.
        val chars = bookCharsPerPage(320f, 568f, 26f, 1.5f,
            2.0f, 44f)
        assertTrue("expected < 320, was $chars", chars < 320)
        assertTrue(chars >= 40)
    }

    @Test fun charsShrinkAsTextGrows() {
        val base = bookCharsPerPage(360f, 800f, 19f, 1f,
            1.62f, 26f)
        assertTrue(bookCharsPerPage(360f, 800f, 26f, 1f,
            1.62f, 26f) < base)
        assertTrue(bookCharsPerPage(360f, 800f, 19f, 1.3f,
            1.62f, 26f) < base)
        assertTrue(bookCharsPerPage(360f, 800f, 19f, 1f,
            2.0f, 26f) < base)
        assertTrue(bookCharsPerPage(360f, 800f, 19f, 1f,
            1.62f, 44f) < base)
        assertTrue(bookCharsPerPage(360f, 640f, 19f, 1f,
            1.62f, 26f) < base)
    }

    private fun booksSource(): String {
        val roots = listOf(
            File("app/src/main/java/com/ksra/sebplayer/Books.kt"),
            File("src/main/java/com/ksra/sebplayer/Books.kt"),
            File("../app/src/main/java/com/ksra/sebplayer/Books.kt"))
        return (roots.firstOrNull { it.exists() }
            ?: error("Books.kt not found")).readText()
    }

    private fun readerCurlSource(): String {
        val roots = listOf(
            File("app/src/main/java/com/ksra/sebplayer/ReaderCurl.kt"),
            File("src/main/java/com/ksra/sebplayer/ReaderCurl.kt"),
            File("../app/src/main/java/com/ksra/sebplayer/ReaderCurl.kt"))
        return (roots.firstOrNull { it.exists() }
            ?: error("ReaderCurl.kt not found")).readText()
    }

    /** Estimated visual lines of a reflowable page: chunks
     *  are paragraphs, not physical lines. The first chunk
     *  renders without a first-line indent; later prose
     *  chunks reserve it, matching pagination. */
    private fun estimatedLines(page: String, cpl: Int): Int =
        page.split("\n").mapIndexed { index, chunk ->
            wrapBookParagraph(chunk, cpl,
                firstLineChars = if (index == 0) cpl
                    else null).size
        }.sum()

    @Test fun renderAndPaginationShareInsets() {
        val s = booksSource()
        // Rendered page must use the same constants the
        // pagination uses — no hard-coded drift — plus the
        // live safe-area inset on text and page number.
        assertTrue(s.contains("top = BOOK_PAGE_TOP_DP.dp"))
        assertTrue(s.contains(
            "bottom = (BOOK_PAGE_BOTTOM_DP +"))
        assertTrue(s.contains("BOOK_PAGE_NUMBER_BOTTOM_DP +"))
        assertTrue(s.contains("safeBottomDp"))
        assertTrue(s.contains("WindowInsets.safeDrawing"))
        assertTrue(s.contains("onSizeChanged"))
        assertTrue(s.contains("paginateBookByLines("))
        // Overflow can never silently clip again: the reader
        // detects it and repaginates with a smaller budget.
        assertTrue(s.contains("didOverflowHeight"))
        assertTrue(s.contains("overflowTrim"))
        // v2.7.0 book typesetting in BOTH fold and scroll
        // modes: justified, hyphenated, first-line indent,
        // per-paragraph direction, normal spacing default.
        assertTrue(s.contains("TextAlign.Justify"))
        assertTrue(s.contains("Hyphens.Auto"))
        assertTrue(s.contains("TextIndent("))
        assertTrue(s.contains("bookParagraphIsRtl"))
        assertTrue(s.contains("prefs.getFloat(\"line2\", 1.45f)"))
        assertFalse(s.contains("Ragged right, never justified"))
        // Resume remaps by fraction; Arabic fold mirrors.
        assertTrue(s.contains("paginate_v270:"))
        assertTrue(s.contains("remapBookPage("))
        assertTrue(s.contains("rtl = bookRtl"))
        val curl = readerCurlSource()
        assertTrue(curl.contains("readerCurlFoldX"))
        assertTrue(curl.contains("rtl: Boolean = false"))
    }

    @Test fun scrollModeAndEqualCardsWired() {
        val s = booksSource()
        // Scroll mode: persisted toggle, list of whole pages,
        // fold drag detector not installed while scrolling.
        assertTrue(s.contains("\"scroll_mode\""))
        assertTrue(s.contains("scrollListState"))
        assertTrue(s.contains("if (scrollMode) return@pointerInput"))
        // Equal-card rule in Books/Discover grids and rows.
        assertTrue(s.contains("IntrinsicSize.Max"))
        assertTrue(s.contains("minLines = 2"))
        assertTrue(s.contains("fillMaxHeight()"))
    }

    /** The exact failure shape: a long contents page of many
     *  short lines. Every page must fit whole lines only,
     *  last line fully inside the insets, no entry lost. */
    @Test fun tocShortLinesNeverClipLastLine() {
        val toc = (1..200).joinToString("\n\n") {
            "Chapter $it · The Long Road Home" }
        val screens = listOf(320f to 568f, 360f to 640f,
            360f to 800f, 412f to 915f, 800f to 1280f,
            915f to 412f)
        for ((w, h) in screens)
        for (font in listOf(14f, 17f, 19f, 22f, 26f))
        for (line in listOf(1.2f, 1.4f, 1.62f, 2.0f))
        for (margin in listOf(14f, 26f, 44f))
        for (scale in listOf(0.85f, 1.0f, 1.3f, 1.5f))
        for (safe in listOf(0f, 24f, 48f)) {
            val cpl = bookCharsPerLine(w, font, scale, margin)
            val budget = bookPageLines(h, font, scale, line,
                safe)
            val pages = paginateBookByLines(toc, cpl, budget)
            assertTrue(pages.isNotEmpty())
            // Spare line proof: budget + 1 whole lines fit in
            // the text area (top/bottom/page-number/safe
            // insets already subtracted), so the last placed
            // line ends at least one line above the inset.
            val lineH = font * scale * line.coerceAtLeast(1.2f)
            val textH = h - BOOK_PAGE_TOP_DP -
                BOOK_PAGE_BOTTOM_DP - BOOK_WINDOW_RESERVE_DP -
                safe
            if (budget > 3) assertTrue(
                "page overflows ${w}x$h font=$font scale=$scale",
                budget * lineH <= textH + 0.01)
            for (page in pages) {
                val chunks = page.split("\n")
                val estimated = estimatedLines(page, cpl)
                assertTrue(
                    "page lines $estimated > budget " +
                        "$budget (${w}x$h font=$font " +
                        "line=$line margin=$margin " +
                        "scale=$scale safe=$safe)",
                    estimated <= budget)
                // No blank separator lines, ever (v2.7.0).
                assertTrue(chunks.none { it.isBlank() })
                assertFalse(page.contains("\n\n"))
                // Last line is a whole line, never a fragment
                // of a contents entry cut mid-way.
                assertTrue(chunks.last().isNotBlank())
            }
            // No contents entry lost or duplicated.
            val joined = pages.joinToString(" ")
                .replace(Regex("\\s+"), " ")
            for (n in listOf(1, 57, 128, 200))
                assertTrue(joined.contains("Chapter $n "))
        }
    }

    @Test fun dialogueAndPoetryShortLinesFit() {
        val dialogue = (1..160).joinToString("\n\n") {
            if (it % 2 == 0) "\"Yes,\" she said."
            else "\"No. Never again.\"" }
        for (h in listOf(568f, 640f, 800f, 915f))
        for (font in listOf(14f, 19f, 26f))
        for (scale in listOf(1.0f, 1.5f)) {
            val cpl = bookCharsPerLine(360f, font, scale, 26f)
            val budget = bookPageLines(h, font, scale, 1.62f)
            val pages = paginateBookByLines(dialogue, cpl,
                budget)
            assertTrue(pages.all {
                estimatedLines(it, cpl) <= budget &&
                    !it.contains("\n\n") })
            // 160 short paragraphs cannot fit a handful of
            // pages — the old char budget claimed they could.
            assertTrue(pages.size > 4)
        }
    }

    @Test fun prosePagesStillFillAndLoseNoWords() {
        val para = ("The road wound through the dark hills " +
            "and the river kept its own counsel while the " +
            "travellers argued about maps, weather, and the " +
            "price of bread in the next town. ").repeat(6)
        val text = (1..12).joinToString("\n\n") { para }
        val cpl = bookCharsPerLine(360f, 19f, 1f, 26f)
        val budget = bookPageLines(800f, 19f, 1f, 1.62f)
        val pages = paginateBookByLines(text, cpl, budget)
        assertTrue(pages.size > 3)
        // Full pages are nearly full — no awkward half-empty
        // page from over-conservative budgeting (widow/
        // orphan control may leave a line, never more).
        for (page in pages.dropLast(1)) {
            assertTrue(estimatedLines(page, cpl) >= budget - 2)
            assertTrue(estimatedLines(page, cpl) <= budget)
            assertFalse(page.contains("\n\n"))
        }
        // Reflowable, not pre-wrapped: a paragraph chunk is
        // longer than one visual line, so the renderer can
        // justify it as continuous prose.
        assertTrue(pages.any { page ->
            page.split("\n").any { it.length > cpl } })
        val wordsIn = text.split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
        val wordsOut = pages.joinToString(" ")
            .split(Regex("\\s+")).filter { it.isNotEmpty() }
        assertTrue(wordsIn == wordsOut)
    }

    @Test fun mixedHeadingsAndProseFit() {
        val text = buildString {
            for (ch in 1..20) {
                append("CHAPTER $ch\n\n")
                append("It was a bright cold day in April, " +
                    "and the clocks were striking thirteen. " +
                    "Winston Smith, his chin nuzzled into " +
                    "his breast, slipped quickly through " +
                    "the glass doors.\n\n")
                append("\"Come in,\" she said.\n\n")
            }
        }
        for (font in listOf(14f, 19f, 22f, 26f))
        for (scale in listOf(0.85f, 1.3f)) {
            val cpl = bookCharsPerLine(360f, font, scale, 26f)
            val budget = bookPageLines(800f, font, scale,
                1.62f, 24f)
            val pages = paginateBookByLines(text, cpl, budget)
            assertTrue(pages.all {
                estimatedLines(it, cpl) <= budget &&
                    !it.contains("\n\n") })
        }
    }

    /** The screenshot itself: ~72-char hard-wrapped source
     *  lines, one sentence chopped into fragments with a
     *  blank gap after each. They must join into ONE
     *  continuous paragraph with no gaps. */
    @Test fun screenshotHardWrappedLinesJoinIntoOneParagraph() {
        val wrapped = listOf(
            "the false realism of our own day look merely " +
                "dead-alive. Take almost any",
            "Frenchman, except the late M. de Maupassant, " +
                "and watch him laboriously",
            "piling up strokes in the hope of giving a " +
                "complete impression. You get",
            "none; you are lucky if, discarding two-thirds " +
                "of what he gives, you can",
            "shape a real impression out of the rest. But " +
                "with Miss Austen the",
            "myriad, trivial, unforced strokes build up " +
                "the picture like magic.")
        val expected = wrapped.joinToString(" ")
        // Single newlines = wrapped lines.
        val paragraphs = bookParagraphs(
            wrapped.joinToString("\n"))
        assertEquals(1, paragraphs.size)
        assertEquals(expected, paragraphs[0].text)
        // Even blank-separated (converter made each printed
        // line its own block) the fragment run merges.
        val blankSeparated = bookParagraphs(
            wrapped.joinToString("\n\n"))
        assertEquals(1, blankSeparated.size)
        assertEquals(expected, blankSeparated[0].text)
        // Same for <br> after every printed line.
        val brSeparated = bookParagraphs(
            wrapped.joinToString("\u2028"))
        assertEquals(1, brSeparated.size)
        assertEquals(expected, brSeparated[0].text)
        // Paginated: one continuous chunk, no blank lines.
        val pages = paginateBookByLines(
            wrapped.joinToString("\n"), 38, 20)
        assertEquals(1, pages.size)
        assertFalse(pages[0].contains("\n"))
        assertTrue(pages[0].contains("any Frenchman"))
        assertTrue(pages[0].contains("laboriously piling"))
        assertTrue(pages[0].contains("get none"))
        assertTrue(pages[0].contains("can shape"))
        assertTrue(pages[0].contains("the myriad"))
    }

    @Test fun epubHtmlHardWrapsAreSpacesNotParagraphs() {
        val html = "<html><head><title>Hidden</title></head>" +
            "<body><p>the false realism\nof our own day " +
            "<em>labo</em>riously piling up strokes in the " +
            "hope of giving a complete impression.</p>" +
            "<p>Next&nbsp;paragraph &mdash; here.</p>" +
            "<p>line one<br/>line two<br/>line three</p>" +
            "<hr/><p>After the break.</p></body></html>"
        val text = epubHtmlToText(html)
        assertFalse(text.contains("Hidden"))
        assertTrue(text.contains(
            "the false realism of our own day laboriously"))
        assertTrue(text.contains("Next\u00A0paragraph — here."))
        val paragraphs = bookParagraphs(text)
        assertEquals(5, paragraphs.size)
        assertEquals(BookParagraphKind.VERSE,
            paragraphs[2].kind)
        assertTrue(paragraphs[2].text.contains('\u2028'))
        assertEquals(BookParagraphKind.SCENE,
            paragraphs[3].kind)
        assertEquals("After the break.", paragraphs[4].text)
    }

    @Test fun blankLineAndIndentAreRealParagraphBreaks() {
        val blank = bookParagraphs(
            "First paragraph ends here.\n\n" +
                "Second paragraph starts here.")
        assertEquals(2, blank.size)
        // First-line indent, wrapped lines flush: the
        // indented line starts a new paragraph, its wrapped
        // continuation joins it.
        val indented = bookParagraphs(
            "    First paragraph wrapped\n" +
                "line continues here.\n" +
                "    Second paragraph starts\n" +
                "and continues here.")
        assertEquals(2, indented.size)
        assertEquals(
            "First paragraph wrapped line continues here.",
            indented[0].text)
        assertEquals(
            "Second paragraph starts and continues here.",
            indented[1].text)
        // Real paragraphs ending in full stops never merge,
        // however fragment-sized they are.
        val real = bookParagraphs(
            "She walked to the window and looked out at " +
                "the rain falling over the town.\n\n" +
                "He said nothing at all for a long while, " +
                "and then he turned away from her.")
        assertEquals(2, real.size)
    }

    @Test fun hyphenationJoining() {
        assertEquals("laboriously",
            bookParagraphs("labo-\nriously")[0].text)
        assertEquals("dead-alive",
            bookParagraphs("dead-\nalive")[0].text)
        assertEquals("well-known",
            bookParagraphs("well-\nknown")[0].text)
        assertEquals("Anglo-Saxon",
            bookParagraphs("Anglo-\nSaxon")[0].text)
        assertEquals("laboriously",
            bookParagraphs("labo\u00AD\nriously")[0].text)
        // Arabic does not hyphenate: the split rejoins.
        assertEquals("الكتاب",
            bookParagraphs("الكتا-\nب")[0].text)
    }

    @Test fun arabicRtlParagraphsJoinAndSeparate() {
        val arabic = "كان يا ما كان في قديم الزمان\n" +
            "ملك عادل يحكم البلاد بالحكمة\n" +
            "والعدل بين الناس جميعا.\n\n" +
            "وفي يوم من الأيام خرج الملك\n" +
            "إلى السوق متنكرا ليرى أحوال الناس."
        assertTrue(bookTextIsRtl(arabic))
        assertFalse(bookTextIsRtl("It was a bright cold day"))
        assertTrue(bookParagraphIsRtl(arabic))
        assertFalse(bookParagraphIsRtl("Chapter one"))
        val paragraphs = bookParagraphs(arabic)
        assertEquals(2, paragraphs.size)
        assertTrue(paragraphs[0].text.contains(
            "الزمان ملك عادل"))
        val pages = paginateBookByLines(arabic, 34, 18)
        assertTrue(pages.isNotEmpty())
        assertTrue(pages.none { it.contains("\n\n") })
        assertTrue(pages.all {
            estimatedLines(it, 34) <= 18 })
        val wordsIn = arabic.split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
        val wordsOut = pages.joinToString(" ")
            .split(Regex("\\s+")).filter { it.isNotEmpty() }
        assertEquals(wordsIn, wordsOut)
    }

    @Test fun listAndVerseKeepTheirShape() {
        val list = bookParagraphs(
            "1. First item wrapped\ncontinuation here\n" +
                "2. Second item")
        assertEquals(2, list.size)
        assertEquals(BookParagraphKind.LIST, list[0].kind)
        assertTrue(list[0].text.contains(
            "wrapped continuation"))
        val verse = bookParagraphs(
            "roses are red\u2028violets are blue\u2028" +
                "sugar is sweet")
        assertEquals(1, verse.size)
        assertEquals(BookParagraphKind.VERSE, verse[0].kind)
    }

    @Test fun longWordReconstructionInsertsNoSpace() {
        val longWord = "a".repeat(55)
        val pages = paginateBookByLines(
            "see $longWord end of the line here", 20, 10)
        assertEquals(1, pages.size)
        assertTrue(pages[0].contains(longWord))
    }

    @Test fun widowOrphanAndHeadingKeepWithNext() {
        // cpl=20: first line holds 3 four-letter words
        // (indent reserve), later lines hold 4.
        fun para(word: String, count: Int) =
            List(count) { word }.joinToString(" ")
        // Orphan: 4-line paragraph + 4-line paragraph in a
        // 5-line budget — the second must not start with a
        // lone line at the foot of page one.
        val orphan = paginateBookByLines(
            para("aaaa", 12) + "\n\n" + para("bbbb", 12),
            20, 5)
        assertEquals(2, orphan.size)
        assertFalse(orphan[0].contains("bbbb"))
        assertTrue(orphan[1].contains("bbbb"))
        // Widow: a 6-line paragraph in a 5-line budget
        // leaves two lines for page two, never one.
        val widow = paginateBookByLines(para("aaaa", 20),
            20, 5)
        assertEquals(2, widow.size)
        assertEquals(4, estimatedLines(widow[0], 20))
        assertEquals(2, estimatedLines(widow[1], 20))
        // Heading never sits alone at the page foot.
        val heading = paginateBookByLines(
            para("aaaa", 12) + "\n\nCHAPTER 2\n\n" +
                para("bbbb", 12), 20, 5)
        assertEquals(2, heading.size)
        assertFalse(heading[0].contains("CHAPTER"))
        assertTrue(heading[1].startsWith("CHAPTER 2"))
    }

    @Test fun resumeRemapsByBookFraction() {
        // Screenshot book at page 40 (index 39): denser
        // pagination must land at the same fraction, not
        // jump ahead by the removed gaps.
        assertEquals(29, remapBookPage(39, 200, 150))
        assertEquals(0, remapBookPage(0, 200, 150))
        assertEquals(149, remapBookPage(199, 200, 150))
        assertEquals(32, remapBookPage(40, 0, 150))
        var previous = -1
        for (old in 0..199) {
            val mapped = remapBookPage(old, 200, 150)
            assertTrue(mapped >= previous)
            assertTrue(mapped in 0..149)
            previous = mapped
        }
    }

    @Test fun curlFoldMirrorsForRtl() {
        assertEquals(100.0, readerCurlFoldX(100f, 0f, false).toDouble(),
            0.01)
        assertEquals(0.0, readerCurlFoldX(100f, 1f, false).toDouble(),
            0.01)
        assertEquals(0.0, readerCurlFoldX(100f, 0f, true).toDouble(),
            0.01)
        assertEquals(100.0, readerCurlFoldX(100f, 1f, true).toDouble(),
            0.01)
        assertEquals(25.0, readerCurlFoldX(100f, 0.25f, true).toDouble(),
            0.01)
        assertEquals(75.0, readerCurlFoldX(100f, 0.25f, false).toDouble(),
            0.01)
    }
}

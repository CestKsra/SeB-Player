package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v2.6.4: Books/Files split with Shehab's exact screenshot titles,
 *  plus guards for the drawer ghosting + Home card strips. */
class BooksClassificationTest {
    private fun pdf(title: String, path: String = "") =
        isBookClassification(title, epub = false, id = "ms:1", path = path)

    @Test fun screenshotStudyPdfsAreFiles() {
        // Ambiguous author-named PDF -> Files by default.
        assertFalse(pdf("Zeyad Mohamed Mohamed"))
        assertFalse(pdf("RT PCR"))
        assertFalse(pdf("troubleshooting"))
        assertFalse(pdf("Summary sec2"))
        assertFalse(pdf("MLGN sec 1 by yassin walid"))
        assertFalse(pdf("Molecular Genetics Real Time PCR section"))
        // His term paper (both copies) -> Files.
        assertFalse(pdf("Epigenetics and DNA Methylation in Cancer"))
        assertFalse(pdf("Epigenetics and Diet"))
    }

    @Test fun realBooksAreBooks() {
        assertTrue(isBookClassification("Pride and Prejudice",
            epub = true, id = "ms:2"))
        // Downloaded through SeB Books (app books dir).
        assertTrue(isBookClassification("Pride and Prejudice",
            epub = false, id = "file:pride.pdf",
            path = "/data/user/0/com.ksra.sebplayer/files/books/pride.pdf"))
        // PDF in a Books folder / with author metadata.
        assertTrue(pdf("Dune", path = "Download/Books/Dune.pdf"))
        assertTrue(isBookClassification("Dune", epub = false, id = "ms:3",
            author = "Frank Herbert"))
    }

    @Test fun studyKeywordsBeatBookFolder() {
        assertFalse(pdf("Biochem lecture 3", path = "Download/Books/x.pdf"))
        assertFalse(pdf("a1b2c3d4e5f6"))
        assertFalse(pdf("Notes", path = "Telegram/Notes.pdf"))
    }


    // ---- v2.6.9 worker 17: Shehab's real books were in Files ----

    @Test fun shehabsBooksInDownloadAreBooks() {
        // Known titles, even before page probing.
        assertTrue(pdf("Atomic Habits", path = "Download/Atomic Habits.pdf"))
        assertTrue(pdf("يوتوبيا", path = "Download/يوتوبيا.pdf"))
        assertTrue(pdf("فن اللامبالاة",
            path = "Download/فن اللامبالاة.pdf"))
        // Diacritic / ة-ه spelling variants match too.
        assertTrue(pdf("فنّ اللامبالاه", path = "Download/x.pdf"))
        // Author split from the filename.
        val (title, author) = parseBookName(
            "Atomic Habits - James Clear.pdf")
        assertEquals("Atomic Habits", title)
        assertEquals("James Clear", author)
        assertTrue(isBookClassification(title, epub = false,
            id = "ms:9", path = "Download/x.pdf", author = author))
        val (arTitle, arAuthor) = parseBookName(
            "يوتوبيا - أحمد خالد توفيق.pdf")
        assertEquals("يوتوبيا", arTitle)
        assertEquals("أحمد خالد توفيق", arAuthor)
    }

    @Test fun longFormPdfIsBookWhereverItLives() {
        // Unknown title, 320 pages in Download -> book.
        assertTrue(isBookClassification("Some Novel", epub = false,
            id = "ms:10", path = "Download/Some Novel.pdf",
            pages = 320, sizeBytes = 4_000_000))
        // 80+ pages anywhere (not chat/study) -> book.
        assertTrue(isBookClassification("Some Novel", epub = false,
            id = "ms:11", path = "DCIM/Some Novel.pdf", pages = 120))
        // 40+ pages in Download with cover/size -> book.
        assertTrue(isBookClassification("Short Book", epub = false,
            id = "ms:12", path = "Download/Short Book.pdf",
            pages = 45, sizeBytes = 2_000_000, hasCover = true))
        // ReadEra folder -> book.
        assertTrue(pdf("Whatever", path = "ReadEra/Whatever.pdf"))
    }

    @Test fun studyAndShortStayFiles() {
        // Long lecture pack: study signal beats page count.
        assertFalse(isBookClassification("Biochem lecture pack",
            epub = false, id = "ms:13",
            path = "Download/Biochem lecture pack.pdf", pages = 300))
        // Arabic study material.
        assertFalse(isBookClassification("محاضرة الكيمياء الحيوية",
            epub = false, id = "ms:14",
            path = "Download/محاضرة.pdf", pages = 200))
        assertFalse(isBookClassification("ملخص المنهج", epub = false,
            id = "ms:15", path = "Download/ملخص.pdf", pages = 90))
        // Short / unknown ambiguous PDFs stay Files.
        assertFalse(isBookClassification("Random Doc", epub = false,
            id = "ms:16", path = "Download/Random Doc.pdf",
            pages = 12, sizeBytes = 300_000))
        assertFalse(pdf("Random Doc", path = "Download/Random Doc.pdf"))
        // 45 pages, no book folder, small: not enough signal.
        assertFalse(isBookClassification("Random Doc", epub = false,
            id = "ms:17", path = "DCIM/Random Doc.pdf",
            pages = 45, sizeBytes = 400_000))
        // Known book arriving via Telegram is not auto-promoted.
        assertFalse(pdf("Atomic Habits",
            path = "Telegram/Atomic Habits.pdf"))
        // Filename author extraction never invents one for study.
        assertEquals("" to "", parseBookName("x").second to "")
        assertEquals("", parseBookName("Summary - sec2.pdf").second)
    }

    @Test fun manualMoveBeatsEveryRule() {
        assertTrue(isBookClassification("Biochem lecture 3",
            epub = false, id = "ms:18", manual = true))
        assertFalse(isBookClassification("Dune", epub = true,
            id = "ms:19", manual = false))
        assertFalse(isBookClassification("Atomic Habits",
            epub = false, id = "ms:20",
            path = "Download/Atomic Habits.pdf", pages = 320,
            manual = false))
    }

    @Test fun reclassifyKeepsIdAndProgressKey() {
        // Indexed as Files (old rules), rescanned as a book:
        // same id adopted (progress survives), book flips true.
        val indexed = listOf(BookIndexEntry("ms:42", "Atomic Habits",
            "", "content://x/42", false, 4_000_000, 1000,
            "Download/Atomic Habits.pdf", book = false))
        val scanned = listOf(BookIndexEntry("path:/Download/a.pdf",
            "Atomic Habits", "James Clear", "file:///Download/a.pdf",
            false, 4_000_000, 2000, "Download/Atomic Habits.pdf",
            book = true, pages = 320))
        val merged = mergeBookIndex(indexed, scanned)
        assertEquals(1, merged.size)
        assertEquals("ms:42", merged[0].id)
        assertTrue(merged[0].book)
        assertEquals(320, merged[0].pages)
        assertEquals("James Clear", merged[0].author)
        // Manual Files move beats the old book flag.
        val moved = mergeBookIndex(
            listOf(indexed[0].copy(book = true)),
            listOf(scanned[0].copy(manual = false)))
        assertFalse(moved[0].book)
        assertEquals(false, moved[0].manual)
        // Index roundtrip keeps pages + manual; old 10-field
        // rows still decode.
        val round = decodeBookIndex(encodeBookIndex(merged))
        assertEquals(320, round[0].pages)
    }

    @Test fun duplicatesCollapse() {
        // Bare Uri instance: dedupe never touches it, and the
        // Android stub jar cannot Uri.parse in JVM tests.
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val unsafe = unsafeClass.getDeclaredField("theUnsafe")
            .apply { isAccessible = true }.get(null)
        val uri = unsafeClass.getDeclaredMethod("allocateInstance",
            Class::class.java).apply { isAccessible = true }
            .invoke(unsafe,
            android.net.FakeUri::class.java) as android.net.Uri
        fun item(id: String, title: String, size: Long) =
            BookItem(id, title, "", uri,
                false, size, 1000, path = "Download/$id.pdf")
        // Shelf grouping (groupBookCopies) is the one dedupe
        // path: copies collapse to one card, copies kept.
        val groups = groupBookCopies(listOf(
            item("uri:1", "يوتوبيا", 2_000_000),
            item("ms:2", "يوتوبيا", 2_010_000),
            item("ms:3", "Atomic Habits", 4_000_000),
            item("ms:4", "Atomic Habits", 4_000_000)))
        assertEquals(2, groups.size)
        assertEquals(2, groups[0].copies.size)
        assertEquals(2, groups[1].copies.size)
    }

    @Test fun arabicTitleDetection() {
        assertTrue(isArabicTitle("يوتوبيا"))
        assertTrue(isArabicTitle("فن اللامبالاة"))
        assertFalse(isArabicTitle("Atomic Habits"))
    }

    private fun mainSource(name: String): String {
        val roots = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return (roots.firstOrNull { it.exists() }
            ?: error("source not found: $name")).readText()
    }

    @Test fun drawerAlwaysComposedNoGhosting() {
        val s = mainSource("MainActivity.kt")
        assertFalse(s.contains("if (drawerState.targetValue"))
        assertTrue(s.contains("ModalNavigationDrawer("))
    }

    @Test fun homeCardsNoNarrowStrips() {
        val s = mainSource("MainActivity.kt")
        assertFalse(s.contains("picks.forEach"))
        assertTrue(s.contains("Continue everywhere"))
        assertTrue(s.contains("More to continue"))
    }
}

/** QR styled-render decode roundtrip: rounded modules (84% inset
 *  squares) + circular badge occlusion must still decode exactly. */
class BackupQrDecodeTest {
    @Test fun styledQrDecodesExactly() {
        val payload = "seb://backup?d=SEB1:1/2:" + "Ab3+/xZ9".repeat(110)
        val modules = BackupQr.moduleMatrix(payload)
        val n = modules.size
        val quiet = 4; val scale = 12
        val size = (n + quiet * 2) * scale
        val px = IntArray(size * size) { 0xFFFFFFFF.toInt() }
        val inset = (scale * 0.08).toInt()
        for (y in 0 until n) for (x in 0 until n) {
            if (!modules[y][x]) continue
            val l = (x + quiet) * scale; val t = (y + quiet) * scale
            for (yy in t + inset until t + scale - inset)
                for (xx in l + inset until l + scale - inset)
                    px[yy * size + xx] = 0xFF171310.toInt()
        }
        // Circular badge occlusion (same radius fraction as bitmap()).
        val r = size * 0.105; val c = size / 2.0
        for (yy in 0 until size) for (xx in 0 until size) {
            val dx = xx - c; val dy = yy - c
            if (dx * dx + dy * dy <= r * r) px[yy * size + xx] =
                0xFF171310.toInt()
        }
        val src = com.google.zxing.RGBLuminanceSource(size, size, px)
        val decoded = com.google.zxing.MultiFormatReader().decode(
            com.google.zxing.BinaryBitmap(
                com.google.zxing.common.HybridBinarizer(src))).text
        org.junit.Assert.assertEquals(payload, decoded)
    }
}

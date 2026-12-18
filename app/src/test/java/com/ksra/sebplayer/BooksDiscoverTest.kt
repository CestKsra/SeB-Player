package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v2.7.0 worker F: Books banner/shelves + Public library.
 *  Shehab 2026-12-14: banner smaller + collapses on scroll,
 *  organize books + fix names (eb0014 -> يوتوبيا), duplicate
 *  copies grouped, long-press details/controls, and the
 *  public library brought no books (Gutendex filtered queries
 *  time out; no cache/fallback, error looked like empty). */
class BooksDiscoverTest {

    // ---- display names ----

    @Test fun knownDownloadNamesBecomeRealTitles() {
        assertEquals("يوتوبيا", cleanBookTitle("eb0014.pdf"))
        assertEquals("يوتوبيا",
            cleanBookTitle("6xloYeolk9JBncc.pdf"))
        assertEquals("فن اللامبالاة",
            cleanBookTitle("تحميل كتاب فن اللامبالاه.pdf"))
        assertEquals("فن اللامبالاة",
            cleanBookTitle("تحميل رواية فن اللامبالاة.pdf"))
        assertEquals("أحمد خالد توفيق", knownBookAuthor("يوتوبيا"))
        assertEquals("James Clear",
            knownBookAuthor("Atomic Habits"))
    }

    @Test fun downloadSiteJunkStripped() {
        assertEquals("Dune",
            cleanBookTitle("[PDFDrive] Dune.pdf"))
        assertEquals("Dune",
            cleanBookTitle("Dune (z-lib.org).epub"))
        assertEquals("Atomic Habits",
            cleanBookTitle("Atomic Habits.pdf"))
        // Real names are untouched.
        assertEquals("Pride and Prejudice",
            cleanBookTitle("Pride and Prejudice.epub"))
    }

    @Test fun junkTitlesAndMetadataFallback() {
        assertTrue(isJunkBookTitle("eb0014"))
        assertTrue(isJunkBookTitle("6xloYeolk9JBncc"))
        assertTrue(isJunkBookTitle("Untitled"))
        assertTrue(isJunkBookTitle("Microsoft Word - doc1"))
        assertFalse(isJunkBookTitle("يوتوبيا"))
        assertFalse(isJunkBookTitle("Atomic Habits"))
        // Junk filename loses to embedded metadata title.
        assertEquals("يوتوبيا",
            displayBookTitle("eb0014", "يوتوبيا"))
        assertEquals("Dune",
            displayBookTitle("a1b2c3d4e5", "Dune"))
        // Real filename beats junk metadata.
        assertEquals("Dune",
            displayBookTitle("Dune", "Microsoft Word - Dune"))
    }

    @Test fun atomicHabitsClassificationKept() {
        assertTrue(isBookClassification("Atomic Habits",
            epub = false, id = "ms:1",
            path = "Download/Atomic Habits.pdf"))
        assertTrue(isBookClassification(
            cleanBookTitle("eb0014.pdf"), epub = false,
            id = "ms:2", path = "Download/eb0014.pdf"))
    }

    // ---- grouping copies ----

    private fun fakeUri(): android.net.Uri {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val unsafe = unsafeClass.getDeclaredField("theUnsafe")
            .apply { isAccessible = true }.get(null)
        return unsafeClass.getDeclaredMethod("allocateInstance",
            Class::class.java).apply { isAccessible = true }
            .invoke(unsafe,
                android.net.FakeUri::class.java) as android.net.Uri
    }

    private fun item(id: String, title: String, size: Long,
            author: String = "", epub: Boolean = false,
            path: String = "Download/$id.pdf") =
        BookItem(id, title, author, fakeUri(), epub, size, 1000,
            path = path)

    @Test fun utopiaCopiesGroupIntoOneCard() {
        val groups = groupBookCopies(listOf(
            item("ms:1", "يوتوبيا", 2_000_000, "أحمد خالد توفيق"),
            item("ms:2", "يوتوبيا", 3_500_000, "أحمد خالد توفيق"),
            item("ms:3", "يوتوبيا", 1_200_000),
            item("ms:4", "Atomic Habits", 4_000_000,
                "James Clear")))
        assertEquals(2, groups.size)
        assertEquals(3, groups[0].copies.size)
        assertEquals("يوتوبيا", groups[0].title)
        // Primary = largest/most complete copy by default.
        assertEquals("ms:2", groups[0].primary.id)
        // Preferred copy wins when the user chose one.
        val chosen = groupBookCopies(groups[0].copies,
            preferred = mapOf(groups[0].key to "ms:3"))
        assertEquals("ms:3", chosen[0].primary.id)
    }

    @Test fun sameTitleDifferentAuthorsStaySeparate() {
        val groups = groupBookCopies(listOf(
            item("ms:1", "Utopia", 1_000_000, "Thomas More"),
            item("ms:2", "Utopia", 2_000_000, "Ahmed Khaled")))
        assertEquals(2, groups.size)
    }

    @Test fun mergeKeepsRealCopiesCollapsesSameFile() {
        fun entry(id: String, uri: String, path: String,
                size: Long) = BookIndexEntry(id, "يوتوبيا", "",
            uri, false, size, 1000, path, book = true)
        val merged = mergeBookIndex(emptyList(), listOf(
            entry("ms:1", "content://x/1",
                "Download/eb0014.pdf", 2_000_000),
            // Same file via filesystem walk: collapses.
            entry("path:/Download/eb0014.pdf",
                "file:///Download/eb0014.pdf",
                "/storage/Download/eb0014.pdf", 2_000_000),
            // Real second copy, different file: kept.
            entry("ms:2", "content://x/2",
                "Download/6xloYeolk9JBncc.pdf", 3_500_000)))
        assertEquals(2, merged.size)
    }

    // ---- v2.7.1: one deduped entry, never a junk title ----

    @Test fun junkFilenameNeverShownAsTitle() {
        assertEquals("يوتوبيا", cleanDisplayBookTitle("eb0014"))
        assertEquals("يوتوبيا",
            cleanDisplayBookTitle("6xloYeolk9JBncc.pdf"))
        assertEquals("يوتوبيا", cleanDisplayBookTitle(
            "يوتوبيا - أحمد خالد توفيق"))
        assertEquals("Untitled book",
            cleanDisplayBookTitle("a1b2c3d4e5f6"))
        assertEquals("Dune", cleanDisplayBookTitle("Dune.epub"))
    }

    @Test fun knownCopiesGroupDespiteAuthorMismatch() {
        // Trial video: يوتوبيا showed twice with "2 copies" —
        // copies whose metadata authors disagree (or are junk)
        // must still be ONE shelf entry.
        val groups = groupBookCopies(listOf(
            item("ms:1", "eb0014", 2_000_000, "Unknown"),
            item("ms:2", "6xloYeolk9JBncc", 3_500_000,
                "أحمد خالد توفيق"),
            item("ms:3", "يوتوبيا - أحمد خالد توفيق",
                1_200_000, "someone else")))
        assertEquals(1, groups.size)
        assertEquals("يوتوبيا", groups[0].title)
        assertEquals(3, groups[0].copies.size)
    }

    @Test fun junkAuthorDoesNotSplitAGroup() {
        val groups = groupBookCopies(listOf(
            item("ms:1", "Dune", 1_000_000, "Unknown"),
            item("ms:2", "Dune", 2_000_000, "Frank Herbert")))
        assertEquals(1, groups.size)
    }

    // ---- collapsing banner ----

    @Test fun bannerCollapsesDownReturnsUpAndTop() {
        assertFalse(nextBannerVisible(true, atTop = false,
            scrollingDown = true, scrollingUp = false))
        assertTrue(nextBannerVisible(false, atTop = false,
            scrollingDown = false, scrollingUp = true))
        assertTrue(nextBannerVisible(false, atTop = true,
            scrollingDown = true, scrollingUp = false))
        assertFalse(nextBannerVisible(false, atTop = false,
            scrollingDown = false, scrollingUp = false))
    }

    // ---- public library / Discover ----

    @Test fun gutendexUrlCarriesFilters() {
        val url = gutendexUrl("dune messiah", "science fiction",
            "en", "descending")
        assertTrue(url.startsWith("https://gutendex.com/books/?"))
        assertTrue(url.contains("search=dune+messiah"))
        assertTrue(url.contains("topic=science+fiction"))
        assertTrue(url.contains("languages=en"))
        assertTrue(url.contains("sort=descending"))
        assertTrue(url.contains("mime_type=application%2Fepub%2Bzip"))
        // Default shelf = the cached popular query.
        val plain = gutendexUrl("", "", "", "popular")
        assertFalse(plain.contains("search="))
        assertTrue(plain.contains("sort=popular"))
    }

    @Test fun curatedClassicsAreRealGutenbergBooks() {
        val curated = curatedClassics()
        assertTrue(curated.size >= 20)
        assertEquals(curated.size,
            curated.distinctBy { it.id }.size)
        for (b in curated) {
            assertTrue(b.title.isNotBlank())
            assertEquals(
                "https://www.gutenberg.org/cache/epub/${b.id}/" +
                    "pg${b.id}.cover.medium.jpg", b.cover)
            assertEquals(
                "https://www.gutenberg.org/ebooks/${b.id}" +
                    ".epub3.images", b.epubUrl)
            assertEquals("en", b.language)
        }
        assertTrue(curated.any { it.title == "Pride and Prejudice" })
        assertTrue(curated.any { it.title == "Frankenstein" })
    }

    @Test fun offlineFiltersActuallyWork() {
        val curated = curatedClassics()
        val mystery = filterCatalog(curated, "", "mystery",
            "", "popular")
        assertTrue(mystery.isNotEmpty())
        assertTrue(mystery.all {
            it.subjects.contains("mystery") })
        assertTrue(mystery.any {
            it.title.contains("Sherlock") })
        val children = filterCatalog(curated, "", "children",
            "en", "popular")
        assertTrue(children.any { it.title.contains("Alice") })
        // Language filter is honest offline: no Arabic curated
        // shelf, so it returns empty (UI shows Retry/offline
        // note) instead of faking results.
        assertTrue(filterCatalog(curated, "", "", "ar",
            "popular").isEmpty())
        // Search matches title and author.
        assertEquals(1, filterCatalog(curated, "dracula", "",
            "", "popular").size)
        assertTrue(filterCatalog(curated, "dickens", "", "",
            "popular").size >= 3)
        // Sort: descending = newest Gutenberg id first.
        val recent = filterCatalog(curated, "", "", "",
            "descending")
        assertEquals(curated.maxOf { it.id }, recent.first().id)
    }

    @Test fun filterDedupesCachedPlusCurated() {
        val merged = (curatedClassics() + curatedClassics())
        val filtered = filterCatalog(merged, "", "", "",
            "popular")
        assertEquals(curatedClassics().size, filtered.size)
    }
}

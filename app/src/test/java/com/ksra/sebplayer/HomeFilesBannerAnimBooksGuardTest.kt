package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Trial 2026-12-17: Home Pick up/scroll, Files pages, bottom
 *  banner vanishing, invisible animations, Books lag. */
class HomeFilesBannerAnimBooksGuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return (candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")).readText()
    }

    @Test fun homeHasNoPickupOrScroll() {
        val home = source("HomePicker.kt")
        assertFalse(home.contains("PICK UP WHERE YOU LEFT OFF"))
        assertFalse(home.contains("verticalScroll"))
        assertFalse(home.contains("LazyColumn"))
        assertFalse(home.contains("LazyRow"))
        assertTrue(source("SebAdapters.kt")
            .contains("continueItems = emptyList()"))
    }

    @Test fun filesPagesStayUnderBar() {
        val files = source("FilesHome.kt")
        assertTrue(files.contains("SebFilesMode.FOLDERS ->"))
        assertTrue(files.contains("SebFilesMode.STORAGE ->"))
        assertTrue(files.contains("selectedIndex = mode.ordinal"))
        assertFalse(source("MainActivity.kt")
            .contains("SebFilesMode.FOLDERS ->\n                                    moreScreen = \"documents\""))
    }

    @Test fun bottomBannerOnOtherPages() {
        // Books intentionally has one bottom navigation bar:
        // Books/Reviews in BooksHome, Reviews and the reader host.
        val books = source("Books.kt")
        assertTrue(books.contains("The ONE bottom bar: Books / Reviews"))
        assertTrue(books.contains("SebModeBar("))
        assertTrue(books.contains("selectedIndex = 0"))
        val booksHome = source("BooksHome.kt")
        assertTrue(booksHome.contains("SebModeBar("))
        assertTrue(booksHome.contains(
            "selectedMode == SebBooksMode.REVIEWS"))

        val photos = source("PhotosShell.kt")
        assertTrue(photos.contains("page == PhotosPage.ALBUM"))
        assertTrue(photos.contains("page == PhotosPage.SWIPE"))
        assertTrue(photos.contains("page == PhotosPage.REVIEW"))
        assertTrue(photos.contains("SebModeBar("))

        val adapters = source("SebAdapters.kt")
        assertTrue(adapters.contains(
            "SebBottomBar(selected = SebMode.DOWNLOADS"))
    }

    @Test fun animationsVisibleAndBooksSingleFlight() {
        val main = source("MainActivity.kt")
        assertTrue(main.contains("alpha = 0.25f + 0.75f * anim.value"))
        assertTrue(main.contains("alpha = anim.value"))
        val books = source("Books.kt")
        assertTrue(books.contains("scanBooksMutex"))
        assertTrue(books.contains("cachedBookCount"))
        assertTrue(source("SebAdapters.kt")
            .contains("cachedBookCount(ctx)"))
    }
}

package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Reviews replaces Books Library; no Books Discovery. Home Photos
 *  circle is bigger with cut card corners and a clear gap. */
class BooksReviewsHomeCutGuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return (candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")).readText()
    }

    @Test fun booksBarIsBooksAndReviewsOnly() {
        val home = source("BooksHome.kt")
        val shell = source("BooksHomeShell.kt")
        val books = source("Books.kt")
        assertTrue(home.contains("REVIEWS(\"Reviews\")"))
        assertFalse(home.contains("DISCOVERY(\"Discovery\")"))
        assertFalse(home.contains("LIBRARY(\"Library\")"))
        assertTrue(shell.contains("SebBooksMode.REVIEWS -> BooksReviewsScreen"))
        assertTrue(shell.contains("SebBooksMode.READER"))
        assertFalse(shell.contains("SebBooksMode.DISCOVERY"))
        assertFalse(shell.contains("SebBooksMode.LIBRARY"))
        assertTrue(books.contains("The ONE bottom bar: Books / Reviews"))
        assertFalse(books.contains("tab = \"Discover\""))
        // Closing the reader returns Home, not old Library list.
        assertTrue(books.contains(
            "closing returns to Books Home"))
    }

    @Test fun reviewsAreRealSummariesAndRatings() {
        val reviews = source("BooksReviews.kt")
        assertTrue(reviews.contains("object BookReviewsStore"))
        assertTrue(reviews.contains("review_rating:"))
        assertTrue(reviews.contains("review_summary:"))
        assertTrue(reviews.contains("FeaturedReview"))
        assertTrue(reviews.contains("StarRow"))
        assertTrue(reviews.contains("ReviewEditor"))
        assertTrue(reviews.contains("Save review"))
        assertTrue(reviews.contains("No rating or summary is ever"))
        assertTrue(reviews.contains(
            "no Discovery tab or catalogue"))
        assertFalse(reviews.contains("DISCOVERY"))
    }

    @Test fun homePhotosCircleCutAndGap() {
        val home = source("HomePicker.kt")
        assertTrue(home.contains("size(h.dp(104f))"))
        assertTrue(home.contains("size(h.dp(118f))"))
        assertTrue(home.contains("HomeCardCutShape"))
        assertTrue(home.contains("PathOperation.Difference"))
        assertTrue(home.contains("innerOnRight = col == 0"))
        assertTrue(home.contains("innerOnBottom = row == 0"))
        assertTrue(home.contains("if (row == 1) 42f"))
        assertTrue(home.contains("if (row == 0) 42f"))
    }
}

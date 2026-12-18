package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Unified-search deep links: tapping a book/song/photo/game result
 *  must open THAT item, not the mode home. Films, documents and
 *  settings already deep-linked; these guards pin the other four
 *  rows, the optional-callback fallback, the SebAdapters wiring and
 *  the one-shot photo/game hand-offs. */
class SearchDeepLinkGuardTest {
    private fun src(name: String): String = listOf(
        File("app/src/main/java/com/ksra/sebplayer/$name"),
        File("src/main/java/com/ksra/sebplayer/$name"),
        File("../app/src/main/java/com/ksra/sebplayer/$name"))
        .first { it.exists() }.readText()

    @Test fun unifiedSearchHasTypedOptionalDeepLinks() {
        val s = src("SearchScreen.kt")
        assertTrue(s.contains(
            "onOpenBook: ((BookItem) -> Unit)? = null"))
        assertTrue(s.contains(
            "onOpenSong: ((Song, List<Song>) -> Unit)? = null"))
        assertTrue(s.contains(
            "onOpenPhoto: ((PhotoItem) -> Unit)? = null"))
        assertTrue(s.contains(
            "onOpenGame: ((String) -> Unit)? = null"))
    }

    @Test fun rowsOpenExactItemWithModeFallback() {
        val s = src("SearchScreen.kt")
        // Exact item first, mode home only as the fallback.
        assertTrue(s.contains(
            "onClick = { onOpenBook?.invoke(b) ?: onBooks() }"))
        assertTrue(s.contains(
            "onClick = { onOpenSong?.invoke(s, songs) ?: onMusic() }"))
        assertTrue(s.contains(
            "onClick = { onOpenPhoto?.invoke(p) ?: onPhotos() }"))
        assertTrue(s.contains(
            "onClick = { onOpenGame?.invoke(g.key) ?: onArcade() }"))
        // No row may still be wired straight to the mode home.
        assertFalse(s.contains("onClick = onBooks)"))
        assertFalse(s.contains("onClick = onMusic)"))
        assertFalse(s.contains("onClick = onPhotos)"))
        assertFalse(s.contains("onClick = onArcade)"))
        // Games keep their GameInfo so the tap carries the key,
        // not just a display title.
        assertFalse(s.contains("}.map { it.title }"))
        assertTrue(s.contains("key = { \"g\" + it.key }"))
    }

    @Test fun alreadyDeepLinkedRowsUnchanged() {
        val s = src("SearchScreen.kt")
        assertTrue(s.contains("onClick = { onPlayVideo(v) }"))
        assertTrue(s.contains(
            "onClick = { openDocument(ctx, d.uri, d.name, d.mime) }"))
        assertTrue(s.contains(
            "onClick = { onSettings(section) }"))
    }

    @Test fun sebSearchForwardsDeepLinks() {
        val s = src("SebSearch.kt")
        assertTrue(s.contains(
            "onOpenBook: ((BookItem) -> Unit)? = null"))
        assertTrue(s.contains("onOpenBook = onOpenBook"))
        assertTrue(s.contains("onOpenSong = onOpenSong"))
        assertTrue(s.contains("onOpenPhoto = onOpenPhoto"))
        assertTrue(s.contains("onOpenGame = onOpenGame"))
        // Mode-home fallbacks stay for hosts that omit a callback.
        assertTrue(s.contains("onBooks = { onOpenExisting(\"books\") }"))
        assertTrue(s.contains("onMusic = { onOpenExisting(\"music\") }"))
        assertTrue(s.contains("onArcade = { onOpenExisting(\"arcade\") }"))
        assertTrue(s.contains("onPhotos = { onOpenExisting(\"photos\") }"))
    }

    @Test fun adaptersWireEveryDeepLink() {
        val s = src("SebAdapters.kt")
        // Book: existing hand-off + the route whose BooksScreen
        // consumes it and opens the reader for that exact book.
        assertTrue(s.contains("BooksOpenRequest.request(book.id)"))
        assertTrue(s.contains("onOpenExisting(\"books\")"))
        // Song: actually plays that track (library queue kept for
        // next/prev), then lands on Music.
        assertTrue(s.contains("MusicPlayer.play(ctx, song,"))
        assertTrue(s.contains("queue.ifEmpty { listOf(song) }"))
        assertTrue(s.contains("MusicService.start(ctx)"))
        assertTrue(s.contains("onOpenExisting(\"music\")"))
        // Photo/game: one-shot request + existing mode route.
        assertTrue(s.contains("PhotosOpenRequest.request(photo.id)"))
        assertTrue(s.contains("onOpenExisting(\"photos\")"))
        assertTrue(s.contains("ArcadeOpenRequest.request(key)"))
        assertTrue(s.contains("onOpenExisting(\"arcade\")"))
    }

    @Test fun photoRequestPeekClearAndExpiry() {
        PhotosOpenRequest.clear()
        assertNull(PhotosOpenRequest.peek(now = 1_000L))
        PhotosOpenRequest.request(42L, now = 1_000L)
        // Peek does not consume: a still-loading library keeps it.
        assertEquals(42L, PhotosOpenRequest.peek(now = 2_000L))
        assertEquals(42L, PhotosOpenRequest.peek(now = 2_000L))
        // Stale requests die instead of firing on a later visit.
        assertNull(PhotosOpenRequest.peek(
            now = 1_000L + PhotosOpenRequest.EXPIRY_MS + 1L))
        PhotosOpenRequest.clear()
        assertNull(PhotosOpenRequest.peek(now = 2_000L))
    }

    @Test fun arcadeRequestPeekClearAndExpiry() {
        ArcadeOpenRequest.clear()
        assertNull(ArcadeOpenRequest.peek(now = 5_000L))
        ArcadeOpenRequest.request("snake", now = 5_000L)
        assertEquals("snake", ArcadeOpenRequest.peek(now = 6_000L))
        assertEquals("snake", ArcadeOpenRequest.peek(now = 6_000L))
        assertNull(ArcadeOpenRequest.peek(
            now = 5_000L + ArcadeOpenRequest.EXPIRY_MS + 1L))
        ArcadeOpenRequest.clear()
        assertNull(ArcadeOpenRequest.peek(now = 6_000L))
    }
}

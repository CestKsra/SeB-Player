package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Music / Books / Files / Photos gap fixes: trending cards vs
 * rows dedupe, drawer Downloads tab, mode-bar nav inset, Books
 * Home book-only + continue not duplicated + keyed initialBooks
 * + no force rescan on reader close, Files search + full-path
 * folder grouping + audio plays in place, Photos viewer before
 * editor + album grouping by bucketId.
 */
class ModeGapsGuardTest {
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

    // ---- Music ----

    @Test fun trendingCardsAndRowsNeverOverlap() {
        val tracks = (1..20).toList()
        val (cards, rows) = splitTrendingTracks(tracks)
        assertEquals((1..10).toList(), cards)
        assertEquals((11..20).toList(), rows)
        assertTrue(cards.intersect(rows.toSet()).isEmpty())
        // Short list: all cards, no duplicated rows.
        val (shortCards, shortRows) = splitTrendingTracks((1..6).toList())
        assertEquals(6, shortCards.size)
        assertTrue(shortRows.isEmpty())
        assertTrue(splitTrendingTracks(emptyList<Int>()).second.isEmpty())
    }

    @Test fun drawerDownloadsOpensDownloadsTab() {
        val shell = source("MusicShell.kt")
        assertTrue(shell.contains("screenRequest = \"downloads\""))
        assertFalse(shell.contains("request(\"download\")"))
        val music = source("Music.kt")
        assertTrue(music.contains("req == \"downloads\""))
        // Own rails are a labelled separate section in Discovery.
        val discovery = source("MusicDiscovery.kt")
        assertTrue(discovery.contains("splitTrendingTracks(trending)"))
        assertTrue(discovery.contains("From your library"))
        assertFalse(discovery.contains("items(trending.take(10)"))
    }

    @Test fun modeBarOwnsNavInsetOnce() {
        val bar = source("SebModeBar.kt")
        // Root safeDrawingPadding owns the inset once; the bar
        // must not add navigationBarsPadding again (double inset
        // left a dead strip, Music panel 1 audit F13).
        assertFalse(bar.contains(".background(Bg)\n        .navigationBarsPadding()"))
        // Callers no longer pad around it a second time.
        assertFalse(source("BooksHome.kt")
            .contains("modifier = Modifier.navigationBarsPadding()"))
        assertFalse(source("PhotosOrganize.kt")
            .contains("modifier = Modifier.navigationBarsPadding()"))
    }

    // ---- Books ----

    @Test fun readingNowNeverRepeatsContinueBook() {
        val uri = fakeUri()
        fun item(id: String, title: String) =
            BookItem(id, title, "", uri, true, 1_000_000, 1000,
                path = "Books/$id.epub")
        val cont = item("1", "Atomic Habits")
        val ordered = listOf(
            cont,
            item("2", "Atomic Habits"), // another copy
            item("3", "Utopia"),
            item("4", "Utopia"),        // duplicate copy
            item("5", "Dune"),
            item("6", "Foundation"),
        )
        val row = readingNowExcludingContinue(ordered, cont)
        assertEquals(listOf("3", "5", "6"), row.map { it.id })
        // No continue book: first three distinct books.
        assertEquals(listOf("1", "3", "5"),
            readingNowExcludingContinue(ordered, null).map { it.id })
    }

    @Test fun booksHomeShowsAllDownloadedAndReaderCloseDoesNotRescan() {
        val data = source("BooksHomeData.kt")
        assertTrue(data.contains(
            "val readable = books.filter { !it.missing }"))
        assertTrue(data.contains("val myBooks"))
        assertTrue(data.contains("readingNowExcludingContinue("))
        val books = source("Books.kt")
        // 2026-12-17: remember(initialBooks) reset local state
        // (download insert) on every shell-list identity change
        // and hid downloaded books; state now seeds once and
        // reports up via onBooksChanged (BooksDownloadLagGuardTest).
        assertFalse(books.contains(
            "var books by remember(initialBooks)"))
        assertTrue(books.contains(
            "LaunchedEffect(books) { onBooksChanged(books) }"))
        // Reader close refreshes progress, never the rescan tick.
        assertTrue(books.contains(
            "reading = null; favTick++"))
        assertFalse(books.contains(
            "EpubReader(readingBook) { reading = null; tick++ }"))
    }

    // ---- Files ----

    @Test fun folderGroupingUsesFullPath() {
        fun row(id: String, folder: String, path: String) = FileRow(
            id = id, name = "$id.mp3", kind = FileKind.AUDIO,
            badge = "MP3", sizeBytes = 10, dateAddedMs = 1,
            folder = folder, path = path)
        val a = row("a", "Download", "Download")
        val b = row("b", "Download", "Android/media/app/Download")
        val c = row("c", "Download", "Download/")
        assertEquals("Download", a.folderPath)
        assertEquals("Android/media/app/Download", b.folderPath)
        assertEquals("Download", b.folderName)
        // Same leaf, different place = different folder; a
        // trailing slash does not split one folder in two.
        val groups = listOf(a, b, c).groupBy { it.folderPath }
        assertEquals(2, groups.size)
        assertEquals(2, groups["Download"]!!.size)
        // Leaf fallback when no path is known.
        assertEquals("Music", row("d", "Music", "").folderPath)
    }

    @Test fun filesSearchMatchesNameBadgeAndPath() {
        val row = FileRow(
            id = "x", name = "Lecture 4.pdf", kind = FileKind.DOCUMENT,
            badge = "PDF", sizeBytes = 10, dateAddedMs = 1,
            folder = "Biotech", path = "Documents/Biotech")
        assertTrue(FilesData.matchesQuery(row, ""))
        assertTrue(FilesData.matchesQuery(row, "lecture"))
        assertTrue(FilesData.matchesQuery(row, "pdf"))
        assertTrue(FilesData.matchesQuery(row, "documents/biotech"))
        assertFalse(FilesData.matchesQuery(row, "music"))
    }

    @Test fun filesHasSearchFieldAndAudioPlaysInPlace() {
        val files = source("FilesHome.kt")
        assertTrue(files.contains("OutlinedTextField("))
        assertTrue(files.contains("FilesData.matchesQuery(it, query)"))
        assertTrue(files.contains("groupBy { it.folderPath }"))
        assertTrue(files.contains("MusicPlayer.play(ctx, song,"))
        assertTrue(files.contains("MusicBanner("))
        val data = source("FilesData.kt")
        assertTrue(data.contains("path = it.path"))
        assertTrue(data.contains("path = fullPath"))
    }

    // ---- Photos ----

    @Test fun albumsGroupByBucketIdNotName() {
        val uri = fakeUri()
        fun photo(id: Long, bucket: String, bucketId: Long,
                  name: String = "IMG_$id.jpg") = PhotoItem(
            id = id, uri = uri, name = name, sizeBytes = 100,
            dateAdded = id, bucket = bucket, bucketId = bucketId)
        val albums = PhotosData.albums(listOf(
            photo(1, "Camera", 11),
            photo(2, "Camera", 11),
            photo(3, "Camera", 22),   // same name, other folder
            photo(4, "Download", 33),
            photo(5, "Screenshots", 44, "Screenshot_5.png"),
            photo(6, "Pictures", 55, "Screenshot_6.png"),
        ), splitScreenshots = true)
        // Two Camera albums stay separate; screenshots split out
        // into one album of their own.
        assertEquals(4, albums.size)
        val cameras = albums.filter { it.name == "Camera" }
        assertEquals(2, cameras.size)
        assertEquals(setOf(11L, 22L), cameras.map { it.bucketId }.toSet())
        assertEquals(2, cameras.first { it.bucketId == 11L }.count)
        val screens = albums.first { it.name == "Screenshots" }
        assertEquals(2, screens.count)
        // Without the split, screenshots stay in their buckets.
        val unsplit = PhotosData.albums(listOf(
            photo(5, "Screenshots", 44, "Screenshot_5.png"),
            photo(6, "Pictures", 55, "Screenshot_6.png"),
        ), splitScreenshots = false)
        assertEquals(2, unsplit.size)
    }

    @Test fun viewerBeforeEditorAndHomeEverywhere() {
        val shell = source("PhotosShell.kt")
        // Tapping a photo opens the viewer, from grid and album.
        // Grid open + album open + editor cancel + back handler
        // + unified-search deep-link open (PhotosOpenRequest).
        assertEquals(5, shell.split("page = PhotosPage.VIEWER")
            .size - 1)
        assertTrue(shell.contains("PhotosViewerScreen("))
        // The editor is entered only from the viewer's Edit tap.
        assertEquals(1, shell.split("page = PhotosPage.EDIT").size - 1)
        assertTrue(shell.contains("onHome = onHome"))
        val library = source("PhotosLibrary.kt")
        assertTrue(library.contains("fun PhotosViewerScreen("))
        assertTrue(library.contains("contentScale = ContentScale.Fit"))
        // Home in editor, swipe and review headers.
        assertTrue(source("PhotosEdit.kt")
            .contains("SebCircleButton(Icons.Outlined.Home"))
        assertTrue(library.contains(
            "onHome: () -> Unit = {},"))
    }
}

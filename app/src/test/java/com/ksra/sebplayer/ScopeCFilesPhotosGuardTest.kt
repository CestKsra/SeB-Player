package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Scope C: Files Space donut by category + Photos rework
 *  (date grid / album cards / organise / one editor). */
class ScopeCFilesPhotosGuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return (candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")).readText()
    }

    @Test fun donutSlicesSumToUsedWithOtherRemainder() {
        val slices = FilesData.buildSpaceSlices(
            usedBytes = 100_000,
            appsBytes = 30_000, appsCount = 40,
            photosBytes = 20_000, photosCount = 900,
            videosBytes = 25_000, videosCount = 60,
            audioBytes = 5_000, audioCount = 300,
            documentsBytes = 2_000, documentsCount = 25,
        )
        assertEquals(
            listOf(
                SpaceCategory.APPS, SpaceCategory.PHOTOS,
                SpaceCategory.VIDEOS, SpaceCategory.AUDIO,
                SpaceCategory.DOCUMENTS, SpaceCategory.OTHER),
            slices.map { it.category })
        // Other is exactly the unmeasured remainder.
        assertEquals(18_000L, slices.last().bytes)
        assertEquals(100_000L, slices.sumOf { it.bytes })
        // Real counts ride along; Other's count is unknown.
        assertEquals(900, slices[1].count)
        assertEquals(0, slices.last().count)
    }

    @Test fun donutOtherNeverNegativeAndSharesCapAtOne() {
        val slices = FilesData.buildSpaceSlices(
            usedBytes = 10_000,
            appsBytes = 9_000, appsCount = 1,
            photosBytes = 9_000, photosCount = 1,
            videosBytes = 0, videosCount = 0,
            audioBytes = 0, audioCount = 0,
            documentsBytes = 0, documentsCount = 0,
        )
        assertEquals(0L, slices.last().bytes)
        val measured = slices.sumOf { it.bytes }
        val shares = slices.map {
            FilesData.spaceShare(it.bytes, 10_000, measured) }
        assertTrue(shares.all { it in 0f..1f })
        assertTrue(shares.sum() <= 1.001f)
        assertEquals(0f, FilesData.spaceShare(5, 0, 0))
    }

    @Test fun donutCategoriesOwnDistinctColours() {
        val colours = SpaceCategory.values()
            .map { FilesData.spaceColor(it) }
        assertEquals(colours.size, colours.distinct().size)
    }

    @Test fun spaceTabIsDonutNotRepeatedHero() {
        val files = source("FilesHome.kt")
        assertTrue(files.contains("SpaceDonutCard("))
        assertTrue(files.contains("drawArc("))
        // Legend carries size and percent, not just counts.
        assertTrue(files.contains("FilesData.size(slice.bytes, arabic)"))
        assertTrue(files.contains("%.1f%%"))
        // The Space page no longer repeats the Files-home hero.
        val spacePage = files.substringAfter("mode == SebFilesMode.STORAGE ->")
            .substringBefore("else -> LazyColumn")
        assertFalse(spacePage.contains("StorageHero("))
        val data = source("FilesData.kt")
        assertTrue(data.contains("scanSpaceExtras"))
        assertTrue(data.contains("MediaStore.Images.Media.SIZE"))
        assertTrue(data.contains("getInstalledApplications"))
    }

    @Test fun photosIsDateGridAndAlbumsAreCardsOnly() {
        val library = source("PhotosLibrary.kt")
        // No grouping switch can turn Photos into album/source/size.
        assertFalse(library.contains("PhotoGrouping"))
        assertTrue(library.contains("PhotosData.months(photos)"))
        // Albums render cards (cover + count), not the photo grid.
        assertTrue(library.contains("AlbumsGrid(albums)"))
        assertTrue(library.contains("AlbumCard("))
        assertTrue(library.contains("items · "))
        val albumsGrid = library.substringAfter("private fun AlbumsGrid")
            .substringBefore("private fun AlbumCard")
        assertFalse(albumsGrid.contains("PhotoCell("))
        assertFalse(albumsGrid.contains("DateGrid("))
        // Album detail is its own page over the exact subset.
        assertTrue(library.contains("fun PhotosAlbumDetailScreen"))
        val data = source("PhotosData.kt")
        assertTrue(data.contains("fun albums("))
        assertTrue(data.contains("fun smartPhotos("))
    }

    @Test fun homeButtonLeftOnPhotosPages() {
        val library = source("PhotosLibrary.kt")
        val header = library.substringAfter("Home left like every other mode")
        assertTrue(
            header.indexOf("Icons.Outlined.Home") <
                header.indexOf("selectedMode.label"))
        assertTrue(
            header.indexOf("selectedMode.label") <
                header.indexOf("Icons.Outlined.Search"))
        val organise = source("PhotosOrganize.kt")
        assertTrue(
            organise.indexOf("Icons.Outlined.Home") <
                organise.indexOf("Settings.tr(\"Organise\""))
    }

    @Test fun organiseIsSwipeAndSettingsOnly() {
        val organise = source("PhotosOrganize.kt")
        assertTrue(organise.contains("Swipe review"))
        assertTrue(organise.contains("Start swipe review"))
        assertTrue(organise.contains("Smart collections"))
        // Grouping chips that re-grouped Photos are gone.
        assertFalse(organise.contains("PhotoGrouping"))
        assertFalse(organise.contains("Group photos"))
        val shell = source("PhotosShell.kt")
        // Rules shape albums/collections/deck, not the date grid.
        assertTrue(shell.contains("PhotosData.dedupe(photos)"))
        assertTrue(shell.contains("photos = organisedPhotos"))
        assertTrue(shell.contains("photos = libraryPhotos"))
    }

    @Test fun oneUnifiedEditorWithDrawAndCompare() {
        val edit = source("PhotosEdit.kt")
        // The separate Filters screen is gone; Filters is a tab.
        assertFalse(edit.contains("PhotosFiltersScreen"))
        listOf("CROP", "FILTER", "ADJUST", "TEXT", "DRAW").forEach {
            assertTrue(edit.contains("PhotoEditTab.$it"))
        }
        // Rotate inside Crop; light/colour/sharpness sliders.
        assertTrue(edit.contains("Straighten"))
        assertTrue(edit.contains("PhotoAdjust.SHARPNESS"))
        assertTrue(edit.contains("Before / After"))
        assertTrue(edit.contains("LeftFractionShape"))
        assertTrue(edit.contains("data class PhotoStroke"))
        assertTrue(edit.contains("Save"))
        assertTrue(edit.contains("Cancel"))
        val shell = source("PhotosShell.kt")
        assertFalse(shell.contains("PhotosPage.FILTERS"))
        // Drawing is baked into the saved copy, not preview-only.
        assertTrue(shell.contains("drawPhotoStrokes(canvas, bmp, state)"))
        // Editor carries no mode bar; Album/Swipe/Review do.
        assertTrue(shell.contains("Persistent bottom banner"))
    }

    @Test fun editStateCarriesStrokes() {
        val state = PhotoEditState()
        assertTrue(state.strokes.isEmpty())
        val drawn = state.copy(strokes = listOf(
            PhotoStroke(
                listOf(PhotoPoint(0.1f, 0.2f), PhotoPoint(0.3f, 0.4f)),
                0xFFE8A458, 0.012f)))
        assertEquals(2, drawn.strokes.first().points.size)
    }
}

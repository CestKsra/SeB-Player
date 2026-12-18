package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class V274GuardTest {
    @Test fun centreUiStateIgnoresPixelProof() {
        // Visible picture + playing intent = Pause, even while
        // pixel proof lags (the stuck-S morph on Redmi A5).
        assertEquals(CenterMarkState.Pause, centreUiState(
            playerNull = false, bufferingSustained = false,
            isPlaying = true, playWhenReady = true))
        assertEquals(CenterMarkState.Loading, centreUiState(
            playerNull = false, bufferingSustained = true,
            isPlaying = false, playWhenReady = true))
        // Buffering flicker while already playing stays Pause.
        assertEquals(CenterMarkState.Pause, centreUiState(
            playerNull = false, bufferingSustained = true,
            isPlaying = true, playWhenReady = true))
        assertEquals(CenterMarkState.Play, centreUiState(
            playerNull = false, bufferingSustained = false,
            isPlaying = false, playWhenReady = false))
        assertEquals(CenterMarkState.Loading, centreUiState(
            playerNull = true, bufferingSustained = false,
            isPlaying = false, playWhenReady = false))
    }

    @Test fun absurdCueDurationCannotFreezeLine() {
        val cues = SubtitleEngine.normalizeCues(listOf(
            SubtitleEngine.Cue(1_000, 3_600_000, "stuck"),
            SubtitleEngine.Cue(120_000, 122_000, "next")))
        assertEquals("stuck", SubtitleEngine.activeText(cues, 2_000))
        assertEquals("", SubtitleEngine.activeText(cues, 100_000))
        assertEquals("next", SubtitleEngine.activeText(cues, 121_000))
        assertTrue(cues.all { it.endMs - it.startMs <= 90_000 })
    }

    @Test fun dualDelayMathStillExact() {
        val dual = listOf(Triple(10_000L, 12_000L, "dual"))
        assertEquals("", SubtitleEngine.dualActiveText(dual, 10_500, 2_000))
        assertEquals("dual", SubtitleEngine.dualActiveText(dual, 12_500, 2_000))
        assertEquals("", SubtitleEngine.dualActiveText(dual, 14_000, 2_000))
    }
}
// Generic fresh-device / new-file logic (no hardcoded titles,
// paths or device assumptions): unknown files classify and
// clean by general rules alone.
class V274GenericTest {
    @org.junit.Test fun unknownNewBookClassifiesGenerically() {
        org.junit.Assert.assertTrue(isBookClassification(
            "Some Unknown Novel", epub = true, id = "media:1",
            path = "/storage/emulated/0/Download/novel.epub"))
        org.junit.Assert.assertTrue(isBookClassification(
            "A Long Unknown Work", epub = false, id = "media:2",
            path = "/storage/emulated/0/Download/work.pdf",
            pages = 240))
        org.junit.Assert.assertFalse(isBookClassification(
            "Lecture 3 summary", epub = false, id = "media:3",
            path = "/storage/emulated/0/Download/lecture.pdf",
            pages = 4))
    }
    @org.junit.Test fun unknownTitlesCleanGenerically() {
        org.junit.Assert.assertEquals("My New Book",
            cleanBookTitle("My_New_Book.pdf"))
        org.junit.Assert.assertTrue(isJunkBookTitle("a1b2c3d4e5"))
        org.junit.Assert.assertFalse(isJunkBookTitle("Dune"))
    }
    @org.junit.Test fun emptySubtitleStateIsSafe() {
        org.junit.Assert.assertEquals("",
            SubtitleEngine.activeText(emptyList(), 60_000))
        org.junit.Assert.assertEquals("",
            SubtitleEngine.dualActiveText(emptyList(), 60_000, 0))
    }
}
class V274OpenWithTest {
    @org.junit.Test fun routingByMimeAndExtension() {
        org.junit.Assert.assertEquals(OpenWithKind.VIDEO,
            openWithKind("video/mp4", "x"))
        org.junit.Assert.assertEquals(OpenWithKind.VIDEO,
            openWithKind("application/octet-stream", "movie.mkv"))
        org.junit.Assert.assertEquals(OpenWithKind.AUDIO,
            openWithKind("", "song.flac"))
        org.junit.Assert.assertEquals(OpenWithKind.BOOK,
            openWithKind("", "novel.epub"))
        org.junit.Assert.assertEquals(OpenWithKind.DOCUMENT,
            openWithKind("", "slides.pptx"))
        org.junit.Assert.assertEquals(OpenWithKind.DOCUMENT,
            openWithKind("text/markdown", "notes"))
        org.junit.Assert.assertEquals(OpenWithKind.UNKNOWN,
            openWithKind("application/zip", "a.zip"))
    }
}

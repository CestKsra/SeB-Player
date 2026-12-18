package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Skip-intro / next-episode policy (v2.6.9): pure logic only.
 * Skip intro is a fixed +85s jump or a user-taught per-show point,
 * never detection; next episode resolves only from real queue /
 * library files of the same show.
 */
class EpisodeSkipNextTest {

    private fun ref(show: String, s: Int, e: Int) = EpisodeRef(show, s, e)

    @Test fun parsesSxxEyyFromTitleAndFilename() {
        assertEquals(ref("Dark", 1, 2),
            episodeRefFromText("Dark S01E02", "content://media/42"))
        val fromFile = episodeRefFromText("Dark",
            "file:///storage/emulated/0/TV/Dark.S02E03.1080p.mkv")
        assertEquals(2, fromFile?.season)
        assertEquals(3, fromFile?.episode)
        assertEquals("dark", normalizeShowName(fromFile!!.show))
        assertNull(episodeRefFromText("Some Movie 2024",
            "content://media/7"))
        assertNull(episodeRefFromText("Clip 12", "file:///x/clip12.mp4"))
    }

    @Test fun nextEpisodePrefersQueueSameShow() {
        val queue = listOf(ref("Dark", 1, 2), ref("Dark", 1, 3),
            ref("Dark", 1, 4))
        val target = resolveNextEpisode(
            current = queue[0], currentIndex = 0, currentUri = "u2",
            queueRefs = queue, queueTitles = listOf("Dark", "Dark", "Dark"),
            queueKindIsEpisode = true, library = emptyList())
        assertEquals(1, target?.queueIndex)
        assertEquals("S01E03  •  Dark", target?.label)
    }

    @Test fun differentShowNextInQueueIsNotNextEpisode() {
        val queue = listOf(ref("Dark", 1, 2), ref("Fargo", 1, 1))
        val library = listOf(
            LibraryEpisode("u3", ref("Dark", 1, 3), "Dark"))
        val target = resolveNextEpisode(
            current = queue[0], currentIndex = 0, currentUri = "u2",
            queueRefs = queue, queueTitles = listOf("Dark", "Fargo"),
            queueKindIsEpisode = true, library = library)
        // Falls through to the real next episode file in the library.
        assertEquals(-1, target?.queueIndex)
        assertEquals("u3", target?.uri)
        assertEquals(3, target?.ref?.episode)
    }

    @Test fun libraryNextIsSmallestGreaterAcrossSeasons() {
        val library = listOf(
            LibraryEpisode("a", ref("Dark", 2, 2), "Dark"),
            LibraryEpisode("b", ref("Dark", 2, 1), "Dark"),
            LibraryEpisode("c", ref("Dark", 1, 9), "Dark"),
            LibraryEpisode("cur", ref("Dark", 1, 10), "Dark"))
        val target = resolveNextEpisode(
            current = ref("Dark", 1, 10), currentIndex = 0,
            currentUri = "cur", queueRefs = listOf(ref("Dark", 1, 10)),
            queueTitles = listOf("Dark"), queueKindIsEpisode = true,
            library = library)
        assertEquals("b", target?.uri) // S02E01, not S02E02
    }

    @Test fun noNextEpisodeFileMeansNoTarget() {
        assertNull(resolveNextEpisode(
            current = ref("Dark", 3, 8), currentIndex = 0,
            currentUri = "u", queueRefs = listOf(ref("Dark", 3, 8)),
            queueTitles = listOf("Dark"), queueKindIsEpisode = true,
            library = listOf(
                LibraryEpisode("u", ref("Dark", 3, 8), "Dark"))))
        // A movie never gets a next-episode target.
        assertNull(resolveNextEpisode(
            current = null, currentIndex = 0, currentUri = "m",
            queueRefs = listOf(null, null),
            queueTitles = listOf("Movie", "Other"),
            queueKindIsEpisode = false, library = emptyList()))
    }

    @Test fun unparsedEpisodeKindUsesImmediateQueueItem() {
        val target = resolveNextEpisode(
            current = null, currentIndex = 0, currentUri = "u",
            queueRefs = listOf(null, null),
            queueTitles = listOf("Show", "Show"),
            queueKindIsEpisode = true, library = emptyList())
        assertEquals(1, target?.queueIndex)
    }

    @Test fun skipIntroFixedJumpFirst90SecondsOnly() {
        val dur = 42 * 60_000L
        assertEquals(85_000L, skipIntroTargetMs(0, dur, true, -1))
        assertEquals(95_000L, skipIntroTargetMs(10_000, dur, true, -1))
        assertEquals(175_000L, skipIntroTargetMs(90_000, dur, true, -1))
        assertNull(skipIntroTargetMs(90_001, dur, true, -1))
        // Movies and short clips get no fixed-jump pill.
        assertNull(skipIntroTargetMs(0, dur, false, -1))
        assertNull(skipIntroTargetMs(0, 120_000, true, -1))
        assertNull(skipIntroTargetMs(0, 0, true, -1))
    }

    @Test fun skipIntroRememberedPointWins() {
        val dur = 42 * 60_000L
        assertEquals(97_000L, skipIntroTargetMs(0, dur, true, 97_000))
        assertEquals(97_000L, skipIntroTargetMs(94_000, dur, true, 97_000))
        // At/past the remembered point the pill is gone.
        assertNull(skipIntroTargetMs(96_000, dur, true, 97_000))
        assertNull(skipIntroTargetMs(120_000, dur, true, 97_000))
        // A stale/absurd remembered point is ignored, fixed jump used.
        assertEquals(85_000L, skipIntroTargetMs(0, dur, true, 900_000))
    }

    @Test fun manualSeekTeachingRules() {
        // Scrub from 0:05 to 1:37 in an episode teaches 1:37.
        assertTrue(shouldRememberIntroEnd(5_000, 97_000, true))
        assertTrue(shouldRememberIntroEnd(120_000, 150_000, true))
        // +10s taps, late seeks, huge jumps, movies: no teaching.
        assertFalse(shouldRememberIntroEnd(5_000, 15_000, true))
        assertFalse(shouldRememberIntroEnd(121_000, 180_000, true))
        assertFalse(shouldRememberIntroEnd(5_000, 600_000, true))
        assertFalse(shouldRememberIntroEnd(5_000, 97_000, false))
        assertFalse(shouldRememberIntroEnd(97_000, 5_000, true))
    }
}

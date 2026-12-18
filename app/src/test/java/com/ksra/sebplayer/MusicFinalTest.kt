package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Music final: duplicate songs/cards/menus merged, crossfade/gapless,
 *  smart playlists, legal Spotify import, one mini-player. */
class MusicFinalTest {
    private fun uri(raw: String): android.net.Uri {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val unsafe = unsafeClass.getDeclaredField("theUnsafe")
            .apply { isAccessible = true }.get(null)
        val u = unsafeClass.getDeclaredMethod("allocateInstance",
            Class::class.java).apply { isAccessible = true }
            .invoke(unsafe, android.net.FakeUri::class.java)
            as android.net.FakeUri
        u.fake = raw
        return u
    }
    private fun song(id: Long, title: String, artist: String,
                     dur: Long = 200_000, kind: String = "song",
                     raw: String = "content://media/$id") =
        Song(id, title, artist, "Album", dur, uri(raw), kind)

    @Test fun identityKeyNormalizes() {
        assertEquals(songIdentityKey("505", "Arctic Monkeys"),
            songIdentityKey("505 (Remastered 2020)", "arctic monkeys"))
        assertEquals("heather|", songIdentityKey("Heather", "Saved in SeB"))
        assertEquals("heather|", songIdentityKey("Heather", "Unknown artist"))
    }

    @Test fun duplicateSongsCollapseToRichest() {
        val out = dedupeSongs(listOf(
            song(-5, "Heather", "Saved in SeB", dur = 0,
                raw = "file:///files/music_offline/Heather.mp3"),
            song(42, "Heather", "Conan Gray"),
            song(43, "Heather", "Conan Gray", dur = 201_500),
            song(44, "Heather", "Conan Gray", dur = 260_000), // other version
            song(45, "Memories", "Conan Gray")))
        assertEquals(3, out.size)
        assertTrue(out.any { it.id == 42L }) // richest, not offline copy
        assertTrue(out.any { it.id == 44L }) // long version stays
    }

    @Test fun duplicateIdsMadeUnique() {
        val out = dedupeSongs(listOf(
            song(7, "A", "X"), song(7, "B", "Y")))
        assertEquals(2, out.map { it.id }.distinct().size)
    }

    @Test fun recordingsNotMergedIntoSongs() {
        val out = dedupeSongs(listOf(
            song(1, "Lecture", "Prof", kind = "recording"),
            song(2, "Lecture", "Prof", kind = "song")))
        assertEquals(2, out.size)
    }

    @Test fun syncedLyricsParseForTapSeek() {
        val lines = parseLrc("[00:01.50]first\n[01:02.00]second\nplain")
        assertEquals(2, lines.size)
        assertEquals(1500L, lines[0].ms)
        assertEquals(62_000L, lines[1].ms)
    }

    @Test fun musicFinalGuards() {
        val roots = listOf(
            File("app/src/main/java/com/ksra/sebplayer/Music.kt"),
            File("src/main/java/com/ksra/sebplayer/Music.kt"),
            File("../app/src/main/java/com/ksra/sebplayer/Music.kt"))
        val mus = (roots.firstOrNull { it.exists() }
            ?: error("Music.kt not found")).readText()
        // One mini-player implementation kept; the shell banner owns
        // the slot in Music mode and requests expand into the screen.
        assertEquals(1, mus.split("fun MiniPlayer(").size - 1)
        assertFalse(mus.contains("MiniPlayer(onOpen ="))
        assertTrue(mus.contains("req == \"expand\" ->"))
        assertTrue(mus.contains("detectDragGestures")) // swipe-down hide
        // Dead duplicate menu aggregator removed.
        assertFalse(mus.contains("fun RecommendedPlaylists("))
        // Crossfade/gapless/visualizer/stats/smart/spotify wired once.
        assertTrue(mus.contains("fun setCrossfade("))
        assertTrue(mus.contains("adoptNext(it, remain"))
        assertTrue(mus.contains("Smart playlists"))
        assertTrue(mus.contains("Listening stats"))
        assertEquals(1, mus.split("PlaylistLinkImport(songs) {").size - 1)
        assertTrue(mus.contains("Icons.Outlined.DarkMode")) // sleep moon
        assertTrue(mus.contains("SebLoading")) // the one loader
    }
}

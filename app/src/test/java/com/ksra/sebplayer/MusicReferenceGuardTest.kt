package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Music IA guard (2026-12-18 orders): bottom nav Home / Search /
 * Your Library as three distinct destinations, fixed chips that
 * never scroll sideways, original SeB dark-amber identity (no
 * copied branding/glyph/green), and the Artist-grid overlap
 * regression (Tank screenshot: rows drawn over each other).
 */
class MusicReferenceGuardTest {
    private fun read(name: String): String {
        val roots = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return (roots.firstOrNull { it.exists() }
            ?: error("$name not found")).readText()
    }

    @Test fun homeSearchLibraryAreDistinctDestinations() {
        val mus = read("Music.kt")
        val shell = read("MusicShell.kt")
        assertTrue(mus.contains(
            "var tab by remember { mutableStateOf(\"Home\") }"))
        assertTrue(mus.contains("MusicHomeHeader("))
        assertTrue(mus.contains("\"Jump back in\""))
        assertTrue(mus.contains("CuratedPlaylistsSection("))
        assertTrue(mus.contains("req == \"home\" -> {"))
        assertTrue(shell.contains("\"Your Library\""))
        assertTrue(shell.contains("Icons.Outlined.Search"))
        assertTrue(shell.contains("destination == \"Search\""))
        assertFalse(shell.contains("SebMode.DISCOVERY"))
        assertFalse(shell.contains("SebMode.MUSIC"))
        assertTrue(mus.contains("MusicLibraryHeader("))
        assertTrue(mus.contains("library-pinned"))
        assertTrue(mus.contains("showCreatePlaylist = true"))
        assertTrue(mus.contains("fun createPlaylist("))
        val disc = read("MusicDiscovery.kt")
        assertTrue(disc.contains("MusicReferenceHeader("))
        assertFalse(disc.contains("SebModeHeader("))
        assertTrue(disc.contains("\"In your library\""))
        assertTrue(disc.contains("recent_searches"))
        assertTrue(disc.contains("\"Free sources\""))
        assertTrue(disc.contains("FullSources.searchAudius"))
        assertTrue(disc.contains("FullSources.searchArchive"))
        assertTrue(disc.contains("freeSourceLabel(song)"))
        assertFalse(disc.contains("LazyRow"))
    }

    @Test fun fixedChipsNeverScrollSideways() {
        val filters = read("MusicFilters.kt")
        assertTrue(filters.contains(
            "listOf(\"Music\", \"Playlists\", \"Songs\", \"Podcasts\")"))
        assertTrue(filters.contains(
            "\"All\", \"Playlists\", \"Artists\", \"Albums\", " +
                "\"Liked\", \"Downloads\""))
        assertFalse(filters.contains("fun MusicFilterLine("))
        assertFalse(filters.contains("horizontalScroll"))
        val mus = read("Music.kt")
        assertTrue(mus.contains("SebMusicHomeChips.forEach"))
        assertTrue(mus.contains("SebMusicLibraryChips.chunked(3)"))
        assertTrue(mus.contains("showLibraryOptions"))
        assertTrue(mus.contains("onLongClick = {"))
        assertTrue(mus.contains("searchOpen = true"))
        assertTrue(mus.contains("sortBy = opt"))
        assertTrue(mus.contains("compactRows = !compactRows"))
        assertTrue(mus.contains("tab = \"Recordings\""))
        assertTrue(mus.contains("showDownload = true"))
    }

    @Test fun noCopiedBranding() {
        val mus = read("Music.kt")
        assertFalse(mus.contains("fun SpotifyButton("))
        assertFalse(mus.contains("SPOTIFY_ICON_PATH"))
        assertFalse(mus.contains("0xFF1ED760"))
        assertFalse(mus.contains("full on Spotify"))
        assertTrue(mus.contains("fun FullSongButton("))
        assertTrue(mus.contains("\"Full song\""))
        assertTrue(mus.contains("30s preview"))
        assertTrue(mus.contains("fun PlaylistLinkImport("))
        assertFalse(mus.contains("Import a Spotify playlist"))
        assertTrue(mus.contains("Amber.copy(alpha"))
    }

    @Test fun artistGridCannotOverlap() {
        val mus = read("Music.kt")
        assertFalse(mus.contains("Modifier.animateItem()"))
        val enter = mus.substringAfter("private fun Modifier.musicEnter")
            .substringBefore("private fun rememberMusicPress")
        assertFalse(enter.contains("translationY"))
        assertFalse(enter.contains("translationX"))
        assertTrue(enter.contains("anim.snapTo(1f)"))
        val tile = mus.substringAfter("private fun MusicTile(")
            .substringBefore("/** Dominant artwork colour")
        assertFalse(tile.contains("BoxWithConstraints("))
        assertFalse(tile.contains("tileHeight"))
        assertTrue(mus.contains("item(\"artists\")"))
        assertTrue(mus.contains("item(\"albums\")"))
        assertTrue(mus.contains("item(\"playlists\")"))
        assertTrue(mus.contains("MusicListRow(artist,"))
        assertFalse(mus.contains("artists.chunked(2)"))
        assertFalse(mus.contains(".screenEnter(tab)"))
    }

    @Test fun detailAndPlayerPolish() {
        val mus = read("Music.kt")
        assertTrue(mus.split("MusicDetailHeader(").size - 1 >= 4)
        assertTrue(mus.contains("PlayDisc(56"))
        assertTrue(mus.contains("lerp(artColor, Amber, 0.35f)"))
        assertTrue(mus.contains("val npFav = cur.id in likedIds"))
        assertTrue(mus.contains("MusicPlayer.next(ctx)"))
        assertTrue(mus.contains("MusicPlayer.prev(ctx)"))
        assertTrue(mus.contains(
            "listOf(\"Lyrics\" to showLyrics, \"Queue\" to showQueue)"))
        assertTrue(mus.indexOf("MusicPanel(showQueue)") <
            mus.lastIndexOf("\"Add to playlist\""))
        val banner = read("MusicBanner.kt")
        assertTrue(banner.contains("MusicStore.toggleLiked(ctx, s.id)"))
        assertTrue(banner.contains("detectHorizontalDragGestures"))
        assertFalse(mus.contains("SebMode.FILMS"))
        assertFalse(read("MusicShell.kt").contains("SebMode.LIBRARY"))
    }

    @Test fun bareCoverGridsEverywhere() {
        val mus = read("Music.kt")
        assertTrue(mus.split("bare = true").size - 1 >= 6)
        val disc = read("MusicDiscovery.kt")
        assertTrue(disc.contains("trendingCards.chunked(2)"))
        assertTrue(disc.contains("splitTrendingTracks(trending)"))
        assertTrue(disc.contains(
            "distinctBy { songIdentityKey(it.title, it.artist) }"))
    }
}

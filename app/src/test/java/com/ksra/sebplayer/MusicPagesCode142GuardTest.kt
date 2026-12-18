package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** code142: Home split into Music/Playlists/Songs/Podcasts
 *  pages (no duplicate All), curated banner opens as a page,
 *  Podcasts has Discovery, preview queue never waits on
 *  network resolution of the whole list. */
class MusicPagesCode142GuardTest {
    private fun read(name: String): String {
        val roots = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return (roots.firstOrNull { it.exists() }
            ?: error("$name not found")).readText()
    }

    @Test fun homePagesNoDuplicateAll() {
        val f = read("MusicFilters.kt")
        assertTrue(f.contains(
            "listOf(\"Music\", \"Playlists\", \"Songs\", \"Podcasts\")"))
        val mus = read("Music.kt")
        assertTrue(mus.contains("homeFilter == \"Playlists\""))
        assertTrue(mus.contains("homeFilter == \"Songs\""))
        assertTrue(mus.contains("homeFilter == \"Podcasts\""))
        assertFalse(mus.contains("homeFilter != \"Podcasts\""))
    }

    @Test fun podcastsDiscoveryAndBannerPage() {
        val mus = read("Music.kt")
        assertTrue(mus.contains("Discover podcasts"))
        assertTrue(mus.contains("PodcastsSection(query = \"\""))
        assertTrue(mus.contains("if (open == null) {"))
    }

    @Test fun previewQueueInstant() {
        val mus = read("Music.kt")
        val q = mus.substringAfter("suspend fun resolveQueue(")
            .substringBefore("suspend fun resolveOne(")
        assertFalse(q.contains("audiusExact"))
        assertFalse(q.contains("archiveExact"))
        assertFalse(q.contains("awaitAll"))
    }
}

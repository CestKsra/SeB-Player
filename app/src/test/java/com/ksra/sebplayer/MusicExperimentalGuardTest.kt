package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Regression guard for the code133 CI failure: MusicTile uses the
 * experimental combinedClickable API, so its ExperimentalFoundationApi
 * opt-in must annotate MusicTile itself — not MusicOptionRow, which
 * was inserted between the annotation and MusicTile.
 */
class MusicExperimentalGuardTest {
    private fun readMusic(): String {
        val roots = listOf(
            File("app/src/main/java/com/ksra/sebplayer/Music.kt"),
            File("src/main/java/com/ksra/sebplayer/Music.kt"),
            File("../app/src/main/java/com/ksra/sebplayer/Music.kt"))
        return (roots.firstOrNull { it.exists() }
            ?: error("Music.kt not found")).readText()
    }

    @Test fun musicTileOwnsFoundationOptIn() {
        val mus = readMusic()
        assertTrue(mus.contains(
            "@OptIn(ExperimentalFoundationApi::class)\n" +
                "@Composable\n" +
                "private fun MusicTile("))
        assertFalse(mus.contains(
            "@OptIn(ExperimentalFoundationApi::class)\n" +
                "/** One row in the library-options sheet"))
    }
}

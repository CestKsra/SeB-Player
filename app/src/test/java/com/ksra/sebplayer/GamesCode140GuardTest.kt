package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** code140 Games style redesign guards: one live user accent
 *  (amber default) through SebSpec like Music/Books, warm-neutral
 *  grounds instead of per-game rainbow/cold hues, shared card and
 *  glass chrome, press/entry motion from the spec set, honest
 *  empty/loading states, real counts, no scrolling tab bars, and
 *  the full twelve-game inventory preserved. Style only: game
 *  logic and gameplay-semantic piece colours stay untouched. */
class GamesCode140GuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return candidates.firstOrNull { it.exists() }?.readText()
            ?: error("source not found: $name")
    }

    private val arcade get() = source("Arcade.kt")

    @Test fun accentIsLiveUserAccentThroughSebSpec() {
        val s = arcade
        // GamesStyle reads the same SebSpec accent Music/Books use;
        // SebSpec.Accent itself is Settings.accent (amber default).
        assertTrue(s.contains("internal object GamesStyle"))
        assertTrue(s.contains(
            "val accent: Color get() = SebSpec.Accent"))
        assertTrue(s.contains(
            "val accentSoft: Color get() = SebSpec.AccentSoft"))
        assertTrue(s.contains(
            "val accentLine: Color get() = SebSpec.AccentLine"))
        assertTrue(s.contains(
            "val accentActive: Color get() = SebSpec.AccentActive"))
        assertTrue(s.contains(
            "val onAccent: Color get() = SebSpec.OnAccent"))
        assertTrue(source("Ui.kt").contains(
            "val Accent: Color get() = Settings.accent"))
        assertTrue(source("Settings.kt").contains("0xFFE8A458"))
        // Per-game accent is a live getter, never a frozen hue.
        assertTrue(s.contains(
            "val accent: Color get() = SebSpec.Accent\n}"))
    }

    @Test fun sharedChromeUsesGamesTokens() {
        val s = arcade
        assertTrue(s.contains("private fun Modifier.gamesCard("))
        assertTrue(s.contains("private fun Modifier.gamesGlass("))
        assertTrue(s.contains("GamesStyle.radiusPanel"))
        assertTrue(s.contains("GamesStyle.radiusAction"))
        assertTrue(s.contains("GamesStyle.margin"))
        // Hub, stats, how-to, start/game-over and Bookworm cards
        // all sit on the one card surface.
        assertTrue(s.split(".gamesCard(").size - 1 >= 8)
        // Back/mute/help/HUD/hint/level banner share the glass.
        assertTrue(s.split(".gamesGlass(").size - 1 >= 6)
    }

    @Test fun oldRainbowAndColdGroundsGone() {
        val s = arcade
        // Old per-game accents (violet/blue/pink/teal) are gone.
        for (hex in listOf("0xFFB79CED", "0xFF6EC1E4", "0xFF64B5F6",
            "0xFFCE93D8", "0xFFE58BB1", "0xFF80CBC4", "0xFF7BD88F")) {
            // E58BB1/6EC1E4 may survive only as gameplay piece
            // colours inside games, never in the GAMES list.
            val gamesList = s.substringAfter("internal val GAMES")
                .substringBefore("internal object GamesStyle")
            assertFalse(hex, gamesList.contains(hex))
        }
        // Cold navy/violet/teal grounds and the old brown card
        // gradient are gone from every style surface.
        for (hex in listOf("0xFF14101E", "0xFF0E1626", "0xFF1E2E3A",
            "0xFF120E1E", "0xFF14081A", "0xFF123A36", "0xFF2E2314",
            "0xFF140F08", "0xF01A1409", "0xE60D0A06")) {
            assertFalse(hex, s.contains(hex))
        }
    }

    @Test fun gameInventoryPreservedExactly() {
        val s = arcade
        val gamesList = s.substringAfter("internal val GAMES")
            .substringBefore("internal object GamesStyle")
        val expected = listOf(
            "runner" to "SeB Runner", "memory" to "Memory Match",
            "merge" to "Reel Merge", "snake" to "Book Snake",
            "catch" to "Reel Catch", "puzzle" to "Poster Puzzle",
            "quiz" to "Cine Quiz", "stack" to "Moon Stack",
            "glide" to "Owl Glide", "bookworm" to "Bookworm",
            "breakout" to "Owl Breakout", "sort" to "Lantern Sort")
        assertEquals(12, expected.size)
        for ((key, title) in expected) {
            assertTrue(key, gamesList.contains("\"$key\", \"$title\""))
        }
        assertEquals(12, gamesList.split("GameInfo(").size - 1)
        // Every game still routed in ArcadeScreen, none dropped.
        for (fn in listOf("RunnerGame", "MemoryGame", "MergeGame",
            "SnakeGame", "CatchGame", "PuzzleGame", "QuizGame",
            "StackGame", "GlideGame", "BookwormGame",
            "BreakoutGame", "SortGame")) {
            assertTrue(fn, s.contains("-> $fn { tick++ }"))
        }
        assertTrue(s.contains("val gameCount: Int get() = GAME_KEYS.size"))
    }

    @Test fun noScrollingTabBarInGames() {
        val s = arcade
        for (bad in listOf("ScrollableTabRow", "TabRow(",
            "horizontalScroll", "LazyRow")) {
            assertFalse(bad, s.contains(bad))
        }
    }

    @Test fun motionAndPressFromSpecSet() {
        val s = arcade
        assertTrue(s.contains(".sebPress(motion)"))
        assertTrue(s.contains(".sebPress(hubMotion)"))
        assertTrue(s.contains("rememberSebMotion()"))
        assertTrue(s.contains("SebSpec.EnterStaggerMs"))
        assertTrue(s.contains("SebSpec.EaseDecelerate"))
        // Entrance keeps its alpha floor, never a ghost screen.
        assertTrue(s.contains("alpha = 0.86f + 0.14f * enter.value"))
    }

    @Test fun honestCountsEmptyAndLoading() {
        val s = arcade
        // Counts come from the real inventory, never hardcoded.
        assertTrue(s.contains("\${ArcadeScores.gameCount} games"))
        assertTrue(s.contains("trailing = \"\${GAMES.size}\""))
        assertFalse(s.contains("Twelve games"))
        assertFalse(s.contains("Twelve light games"))
        // Shared honest empty states (stats + Cine Quiz posters).
        assertTrue(s.split("SebEmptyState(").size - 1 >= 2)
        assertTrue(s.contains("Cine Quiz needs posters"))
        // Loading start cards show the S loader and disable taps.
        assertTrue(s.contains("SebLoading(size = 22.dp"))
        assertTrue(s.contains("enabled = !loading"))
        assertEquals(2, s.split("loading = loading").size - 1)
    }

    @Test fun textReservesFitLongestRealLabels() {
        val s = arcade
        // Longest hub subtitles get a reserved third line.
        assertTrue(s.contains("heightIn(min = 218.dp)"))
        assertTrue(s.contains(".height(48.dp))"))
        // Long hints and quiz choices wrap instead of clipping.
        assertTrue(s.contains(
            "SebLabel(text, color = TextMain, fontSize = 12.5.sp, maxLines = 2)"))
        assertTrue(s.contains("modifier = Modifier.weight(1f), maxLines = 2,"))
    }
}

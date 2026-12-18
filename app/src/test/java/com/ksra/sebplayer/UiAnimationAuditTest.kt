package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v2.7.2 UI/animation audit guards: toggle-only gating,
 *  no quarter-slide AnimatedContent overlap, no ghost
 *  entrances, scoped music seen-keys, reserved headers,
 *  fixed mini-player slot. */
class UiAnimationAuditTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return candidates.firstOrNull { it.exists() }?.readText()
            ?: error("source not found: $name")
    }

    @Test fun animationGatingIsUserToggleOnly() {
        assertTrue(source("Settings.kt").contains(
            "val animationsOn: Boolean get() = animations"))
        assertFalse(source("Settings.kt")
            .contains("animationsAllowed"))
        val main = source("MainActivity.kt")
        assertTrue(main.contains("fun ms(normal: Int)"))
        assertTrue(main.contains("Perf.tier <= 0 -> " +
            "(normal * 85 / 100).coerceAtLeast(160)"))
    }

    @Test fun noAnimatedContentOverlapTransitions() {
        for (name in listOf("MainActivity.kt", "Music.kt",
            "Books.kt", "Vault.kt", "Tutorials.kt", "Arcade.kt",
            "Screens.kt", "CoachMark.kt")) {
            val s = source(name)
            assertFalse(name, s.contains("AnimatedContent("))
            assertFalse(name, s.contains("slideInHorizontally("))
        }
        // Track changes swap directly, no crossfade ghost.
        assertFalse(source("Music.kt").contains("Crossfade(targetState"))
    }

    @Test fun entrancesHaveAlphaFloors() {
        val main = source("MainActivity.kt")
        // Entrance fades over the opaque Bg (single composition,
        // old screen gone): visible fade with a 0.25 alpha floor,
        // never a ghost of the previous screen.
        assertTrue(main.contains("alpha = 0.25f + 0.75f * anim.value"))
        assertFalse(main.contains("alpha = enter.value //"))
        assertTrue(source("Music.kt")
            .contains("0.88f + 0.12f * anim.value"))
    }

    @Test fun musicSeenKeysScopedPerEntry() {
        val music = source("Music.kt")
        assertTrue(music.contains("musicEnterScopeReset()"))
        assertTrue(music.contains("onDispose { musicEnterScopeReset() }"))
        assertTrue(music.contains("musicSeenKeys.size > 600"))
    }

    @Test fun layoutShiftGuards() {
        assertTrue(source("Books.kt")
            .contains("Reserved header line"))
        assertTrue(source("Music.kt")
            .contains("MINI_PLAYER_SLOT_DP = 68"))
        assertTrue(source("MainActivity.kt")
            .contains("animateContentSize("))
        // v2.7.5 Vault spec: the transfer/status card floats
        // above the pinned button and never takes layout
        // height; the PIN dots pill keeps a fixed height and
        // both hint lines are reserved, so nothing jumps.
        assertTrue(source("Vault.kt")
            .contains("never takes layout height"))
        assertTrue(source("Vault.kt")
            .contains("Fixed height: shrinking dots"))
        assertTrue(source("Vault.kt")
            .contains("Reserve BOTH hint lines"))
        assertTrue(source("Vault.kt").contains("pinCompact"))
        assertTrue(source("MainActivity.kt")
            .contains("heroTextMin"))
        assertTrue(source("MainActivity.kt")
            .contains("SebLoading(size = 44.dp)"))
    }
}

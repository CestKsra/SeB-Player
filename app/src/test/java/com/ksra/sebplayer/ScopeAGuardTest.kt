package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Scope A (code124 trial): entry scenes, profile size, light
 *  bands, approved Home, app-wide style. Source guards only —
 *  phone trial is still the visual proof. */
class ScopeAGuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return (candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")).readText()
    }

    @Test fun everyEntrySceneHasOwnVideoMusicNoShapes() {
        val entry = source("SebEntry.kt")
        // Each scene owns a distinct clip + its own melody/tempo.
        listOf(
            "Library" to "Shelves", "Cinema" to "Cinema",
            "Vinyl" to "Vinyl", "Rain" to "Rain", "Sea" to "Sea",
            "Desert" to "Desert", "Garden" to "Garden",
            "Moon" to "Moon",
        ).forEach { (scene, clip) ->
            assertTrue("scene $scene own clip",
                entry.contains("$scene(\"") &&
                    entry.contains("EntryClip.$clip,"))
        }
        listOf("rain", "sea", "desert", "garden", "moon").forEach {
            assertTrue("asset entry/$it.mp4",
                entry.contains("\"entry/$it.mp4\""))
        }
        // Procedural shapes over the video are gone for good.
        assertFalse(entry.contains("EntrySceneArt"))
        assertTrue(entry.contains("scene.melody"))
        assertTrue(entry.contains("scene.beatSeconds"))
        // A deliberate pick survives relaunch.
        assertTrue(entry.contains("EntryHome.setPinned(ctx, true)"))
    }

    @Test fun homeApprovedDesignNoScrollNoPickup() {
        val home = source("HomePicker.kt")
        assertFalse(home.contains("verticalScroll"))
        assertFalse(home.contains("LazyColumn"))
        assertFalse(home.contains("PICK UP"))
        // Dim real-content backgrounds + aligned icons + search bar.
        assertTrue(home.contains("card?.art"))
        assertTrue(home.contains("Color.Black.copy(alpha = 0.88f)"))
        assertTrue(home.contains("BiasAlignment(0f, -0.55f)"))
        assertFalse(home.contains("centreOnEnd"))
        assertTrue(home.contains("Search films, music, photos"))
        // Photos: larger circle, clear gap ring, inner card
        // corners concavely cut around it, text raised clear.
        assertTrue(home.contains("size(h.dp(104f))"))
        assertTrue(home.contains("size(h.dp(118f))"))
        assertTrue(home.contains("HomeCardCutShape"))
        assertTrue(home.contains("PathOperation.Difference"))
        assertTrue(home.contains("h.dp(66f)"))
        assertTrue(home.contains("if (row == 0) 42f"))
        assertFalse(home.contains("size(h.dp(80f))"))
        // Small user/settings button, no big search circle in header.
        assertTrue(home.contains("size(h.dp(44f))"))
        assertFalse(home.contains("size(h.dp(52f))"))
        // Real art sources, no fake/stock images.
        val adapters = source("SebAdapters.kt")
        assertTrue(adapters.contains("Poster.cachedBackdrop"))
        assertTrue(adapters.contains("ArtCache.load(ctx, s, localOnly = true)"))
        assertTrue(adapters.contains("cachedBookCoverArt(ctx)"))
        assertTrue(adapters.contains("Poster.cached(ctx, type"))
        assertTrue(adapters.contains("filesArt = null"))
        assertTrue(adapters.contains("continueItems = emptyList()"))
    }

    @Test fun lightBandsFullBleedBackgroundSafeContent() {
        val main = source("MainActivity.kt")
        assertTrue(main.contains(
            "Background art runs full-bleed under the"))
        assertTrue(main.contains("Box(Modifier.fillMaxSize()) {"))
        // Entry video + registration background escape the safe
        // padding; their content pads itself instead.
        val entry = source("SebEntry.kt")
        assertTrue(entry.contains("fun Modifier.sebFullBleed()"))
        assertTrue(entry.contains("Modifier\n            .sebFullBleed()"))
        assertTrue(main.contains("Modifier.sebFullBleed().fillMaxSize()"))
    }

    @Test fun profileBiggerAndLocalized() {
        assertTrue(source("YouSheet.kt").contains("size(m.dp(72f))"))
        assertTrue(source("UsersScreen.kt").contains("dp(104f)"))
        assertTrue(source("UsersScreen.kt").contains("dp(112f)"))
        val main = source("MainActivity.kt")
        assertTrue(main.contains("c.d(236f)"))
        assertTrue(main.contains("Settings.tr(\"New profile\""))
        assertTrue(source("EditProfileSheet.kt")
            .contains("size(m.dp(56f))"))
    }

    @Test fun shapeAccentLanguageApplyAppWide() {
        val settings = source("Settings.kt")
        assertTrue(settings.contains("shapeStyle"))
        assertTrue(settings.contains("put(\"shapeStyle\", shapeStyle)"))
        assertTrue(settings.contains("optString(\"shapeStyle\""))
        assertTrue(source("SebTokens.kt")
            .contains("Settings.shapeFactor"))
        assertTrue(source("SebType.kt")
            .contains("Settings.shapeFactor"))
        assertTrue(source("SebSettingsIndex.kt")
            .contains("Settings.applyShape"))
        assertTrue(source("Screens.kt")
            .contains("Settings.applyAccent(it)"))
        assertTrue(source("Screens.kt")
            .contains("Settings.applyShape"))
    }
}

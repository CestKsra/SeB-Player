package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v2.7.1 workstream C: hero truly last-played, episode art
 *  chain, diagnostics, Who/PIN premium, intro polish. */
class WorkstreamCTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return candidates.firstOrNull { it.exists() }
            ?.readText() ?: error("source not found: $name")
    }

    @Test fun heroLastPlayedBeatsFeaturedGate() {
        // Backrooms (just played, unknown/short duration so the
        // featured gate rejects it) must still beat The Prestige
        // (older, featured-eligible).
        val pick = pickHomeHero(
            candidates = listOf(
                HeroCandidate("The Prestige", 100L, true),
                HeroCandidate("Backrooms", 200L, true)),
            featured = listOf("The Prestige"),
            eligible = { it == "The Prestige" },
            lastPlayedEligible = { true })
        assertEquals("Backrooms", pick.item)
        assertTrue(pick.fromHistory)
    }

    @Test fun heroAdultLastPlayedStillSkipped() {
        val pick = pickHomeHero(
            candidates = listOf(
                HeroCandidate("adult-clip", 300L, true),
                HeroCandidate("Backrooms", 200L, true)),
            featured = listOf("Featured"),
            eligible = { true },
            lastPlayedEligible = { it != "adult-clip" })
        assertEquals("Backrooms", pick.item)
    }

    @Test fun playedRefResolvesByUniqueTitle() {
        data class Item(val id: Long, val uri: String,
                        val title: String, val show: String?)
        val items = listOf(
            Item(1, "content://media/1", "Backrooms", null),
            Item(2, "content://media/2", "The Prestige", null),
            Item(3, "content://media/3", "Episode One",
                "Chernobyl"))
        // Played as a download file URI with a year suffix.
        val resolved = resolveHeroCandidates(items,
            listOf(
                PlayedRef("file:///Download/backrooms.mkv",
                    "Backrooms  •  2026", 200L, true),
                PlayedRef("content://media/2", "The Prestige",
                    100L, true)),
            uriOf = { it.uri }, titleOf = { it.title },
            showOf = { it.show }, idOf = { it.id })
        assertEquals(listOf(1L, 2L), resolved.map { it.item.id })
        assertTrue(resolved.first().resumable)
        // Exact-title duplicates resolve (v2.7.2 hero fix).
        val dupes = items + Item(4, "content://media/4",
            "Backrooms", null)
        assertEquals(1L, matchPlayedItem(dupes,
            PlayedRef("file:///x", "Backrooms", 1L, true),
            uriOf = { it.uri }, titleOf = { it.title },
            showOf = { it.show })?.id)
    }

    @Test fun diagnosticsSanitizesPersonalData() {
        val out = sanitizeDiagnostic(
            "play /storage/emulated/0/Movies/Backrooms.mkv " +
                "content://media/external/42 " +
                "https://example.com/x?token=abc " +
                "mail me@example.com token=supersecretvalue")
        assertFalse(out.contains("/storage"))
        assertFalse(out.contains("content://"))
        assertFalse(out.contains("example.com"))
        assertFalse(out.contains("me@example.com"))
        assertFalse(out.contains("supersecretvalue"))
        assertTrue(sanitizeDiagnostic("play Backrooms")
            .contains("Backrooms"))
    }

    @Test fun episodeArtChainNoPurplePlaceholder() {
        val artwork = source("Artwork.kt")
        assertTrue(artwork.contains("fun EpisodeArtwork"))
        assertTrue(artwork.contains("Poster.episodeStill"))
        assertTrue(artwork.contains("Poster.backdrop"))
        assertTrue(artwork.contains("Poster.fetch"))
        assertTrue(artwork.contains("GatedThumbLoader.load"))
        assertFalse(artwork.contains("0xFF2E103A"))
        val poster = source("Poster.kt")
        assertTrue(poster.contains("fun episodeStill"))
        assertTrue(poster.contains("videos"))
        assertTrue(poster.contains("episodebynumber"))
        val main = source("MainActivity.kt")
        assertTrue(main.contains("EpisodeArtwork(ep, name,"))
        assertFalse(main.contains("0xFF2E103A"))
    }

    @Test fun diagnosticsPageWired() {
        val diag = source("Diagnostics.kt")
        assertTrue(diag.contains("object DiagnosticsLog"))
        assertTrue(diag.contains("fun DiagnosticsScreen"))
        assertTrue(diag.contains("Send to developer"))
        assertTrue(diag.contains("ContactQueue.post"))
        assertTrue(diag.contains("PlayerDiagnostics"))
        assertTrue(diag.contains("snapshotLine()"))
        assertTrue(diag.contains("SebLoading"))
        val main = source("MainActivity.kt")
        assertTrue(main.contains("\"more:diagnostics\""))
        assertTrue(main.contains("Diagnostics & logs"))
        val screens = source("Screens.kt")
        assertTrue(screens.contains("onOpenDiagnostics"))
    }

    @Test fun pinExactlyFourNoLegacyMode() {
        for (name in listOf("MainActivity.kt", "Screens.kt",
            "Settings.kt")) {
            val s = source(name)
            assertFalse(name, s.contains("longer than 4 digits"))
            assertFalse(name, s.contains("Unlock with old PIN"))
        }
        val main = source("MainActivity.kt")
        assertTrue(main.contains("LocalHapticFeedback"))
        // v2.7.5 spec sheet: exactly 4 digits auto-submits;
        // success clears the per-profile lockout.
        assertTrue(main.contains(
            "if (pin.length == PIN_LENGTH) submit(pin)"))
        assertTrue(main.contains("PinLockout.recordSuccess(it)"))
    }

    @Test fun whoPremiumNoFilmStripNoBottomPill() {
        val main = source("MainActivity.kt")
        // Entry screen (code103): clip + wordmark + profile
        // cards via SebEntryScreen replace the fanned deck.
        // Still no film-strip sprockets and no old
        // "PINs & permissions" pill; profile rules unchanged
        // (PIN sheet, registration, guest, max profiles gate
        // on the new-profile card).
        val who = main.substringAfter("fun WhoWatchingScreen")
            .substringBefore("private fun RegistrationScreen")
        assertFalse(who.contains("sprocket"))
        assertFalse(who.contains("PINs & permissions"))
        assertFalse(who.contains("DeckEntry"))
        assertTrue(who.contains("SebEntryScreen("))
        assertTrue(who.contains("showAdd = Profile.canAddProfile"))
        assertTrue(who.contains("PinSheet(c, prof.name,"))
        assertTrue(who.contains("RegistrationScreen(c,"))
        assertTrue(who.contains("Profile.addGuest()"))
        val entry = source("SebEntry.kt")
        assertTrue(entry.contains("RESIZE_MODE_ZOOM"))
        assertTrue(entry.contains("R.font.syne_medium"))
    }

    @Test fun continueEqualLargerGrid() {
        val main = source("MainActivity.kt")
        val cont = main.substringAfter(
            "// ---- Continue everywhere")
            .substringBefore("if (SafeMode.active)")
        assertTrue(cont.contains("contCells.chunked(2)"))
        // No fixed min height (dead space); equal fixed slots.
        assertFalse(cont.contains(".heightIn(min = 218.dp)"))
        assertTrue(cont.contains("maxLines = 1, minLines = 1"))
        assertTrue(cont.contains("Modifier.weight(1f)"))
    }

    @Test fun introTapSkipAdaptiveNoClippedTiles() {
        val main = source("MainActivity.kt")
        val splash = main.substringAfter("fun SebSplash()")
            .substringBefore("/** Warm-return state")
        assertTrue(splash.contains("Tap to skip"))
        assertTrue(splash.contains("Perf.tier <= 0"))
        assertTrue(splash.contains("Settings.animations"))
        assertTrue(splash.contains("104.dp"))
        assertTrue(main.contains("fadeOut(tween(1))"))
    }

    @Test fun noCircularSpinnersInWorkstreamFiles() {
        for (name in listOf("MainActivity.kt", "Screens.kt",
            "Library.kt", "Poster.kt", "Artwork.kt",
            "CrashLog.kt", "Troubleshooting.kt", "Settings.kt",
            "Diagnostics.kt")) {
            val s = source(name)
            assertFalse(name, s.contains("CircularProgressIndicator("))
            assertFalse(name, s.contains("SebBuffering("))
        }
    }
}

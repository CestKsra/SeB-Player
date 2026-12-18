package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v2.6.9 trial guards: searching "ali" put an adult-titled file
 *  in the Home FEATURED hero; Folders search hid behind the
 *  keyboard; the drawer overlapped Edit profile; Media cards had
 *  uneven heights. Pure-logic tests for the hero/search gate plus
 *  source guards for the UI wiring. */
class HeroSearchGuardTest {

    private fun hero(name: String, title: String,
                     durationMs: Long = 90 * 60_000L,
                     path: String = "/storage/emulated/0/Movies",
                     folder: String = "Movies",
                     show: String? = null, year: Int? = 2024,
                     season: Int? = null, episode: Int? = null) =
        isRealFilmForHero(name, title, show, path, folder,
            durationMs, year, show != null, season, episode)

    @Test fun adultTitledNeverHero() {
        // The trial file shape: long, dated, in Download.
        assertFalse(hero("Alice Bong First Anal For You 2026.mp4",
            "Alice Bong First Anal For You",
            durationMs = 52 * 60_000L,
            path = "/storage/emulated/0/Download",
            folder = "Download", year = 2026))
        assertTrue(isAdultTitled("Some XXX Movie"))
        assertTrue(isAdultTitled("clip", "/storage/porn/clip.mp4"))
        assertTrue(isAdultTitled("A Sex Tape"))
    }

    @Test fun realTitlesWithSimilarWordsStayEligible() {
        assertFalse(isAdultTitled("Sex Education"))
        assertFalse(isAdultTitled("Young Adult"))
        assertFalse(isAdultTitled("Analysis of a Murder"))
        assertTrue(hero("Alice in Wonderland 2010.mkv",
            "Alice in Wonderland", year = 2010))
        assertTrue(hero("Alien 1979.mkv", "Alien", year = 1979))
    }

    @Test fun junkAndShortNeverHero() {
        assertFalse(hero("screen-20261213-200702.mp4",
            "screen-20261213-200702"))
        assertFalse(hero("VID_20261213_200702.mp4",
            "VID 20261213 200702",
            path = "/storage/emulated/0/DCIM/Camera",
            folder = "Camera"))
        assertFalse(hero("IMG_4021.mp4", "IMG 4021"))
        assertFalse(hero("WhatsApp Video 2026-12-13.mp4",
            "WhatsApp Video",
            path = "/storage/emulated/0/WhatsApp/Media",
            folder = "WhatsApp Video"))
        assertFalse(hero("a3f9k2x7q8w9e0r1t2y3.mp4",
            "a3f9k2x7q8w9e0r1t2y3", year = null))
        // Short clip and unknown duration are not featured films.
        assertFalse(hero("Trailer 2024.mp4", "Trailer",
            durationMs = 2 * 60_000L))
        assertFalse(hero("Mystery 2024.mkv", "Mystery",
            durationMs = 0L))
        // A real episode may run under 20 min, not under 5.
        assertTrue(hero("Show S01E02.mkv", "Episode Two",
            durationMs = 12 * 60_000L, show = "Show",
            season = 1, episode = 2))
        assertFalse(hero("Show S01E02.mkv", "Episode Two",
            durationMs = 3 * 60_000L, show = "Show",
            season = 1, episode = 2))
    }

    @Test fun searchRelevanceExactPrefixFirstAdultDemoted() {
        val q = "ali"
        assertEquals(0, searchRank("Ali", null, "Ali.mkv", q))
        assertEquals(1, searchRank("Alice in Wonderland", null,
            "Alice.mkv", q))
        assertEquals(2, searchRank("The Alice Story", null,
            "x.mkv", q))
        assertEquals(3, searchRank("Mali Blues", null, "x.mkv", q))
        // Adult penalty puts even a prefix match below every
        // real contains match.
        val adult = searchRank("Alice Bong First Anal For You",
            null, "Alice Bong.mp4", q, penalty = 100)
        assertTrue(adult > searchRank("Mali Blues", null, "x.mkv", q))
        assertTrue(adult > searchRank("Alice in Wonderland", null,
            "Alice.mkv", q))
    }

    private fun mainSource(): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/MainActivity.kt"),
            File("src/main/java/com/ksra/sebplayer/MainActivity.kt"),
            File("../app/src/main/java/com/ksra/sebplayer/MainActivity.kt"))
        return candidates.firstOrNull { it.exists() }
            ?.readText() ?: error("MainActivity.kt not found")
    }

    @Test fun heroHasNoUngatedFallback() {
        val s = mainSource()
        assertFalse(s.contains("?: movies.firstOrNull() ?: all.firstOrNull()"))
        // Featured goes through the same heroEligible gate, and
        // only via pickHomeHero's no-history fallback.
        assertTrue(s.contains("eligible = { heroEligible(it) }"))
        assertTrue(s.contains(
            "lastPlayedEligible = { !adultTitled(it) }"))
        assertTrue(s.contains("homeMovies.filter { it.id != heroVideo?.id }"))
        // The old backwards order (featured movie excluding the
        // continue head, continue only as fallback) is gone.
        assertFalse(s.contains(
            "it.id != continueWatching.firstOrNull()?.id }"))
    }

    // v2.7.0: hero = last thing that played ("اخر حاجة اشتغلت").
    private fun cand(name: String, at: Long, resumable: Boolean) =
        HeroCandidate(name, at, resumable)

    @Test fun heroIsMostRecentPlayedNotFeatured() {
        val pick = pickHomeHero(
            candidates = listOf(
                cand("Older Film", 100L, resumable = true),
                cand("Last Played", 300L, resumable = true),
                cand("Middle Film", 200L, resumable = true)),
            featured = listOf("Featured Film"), eligible = { true })
        assertEquals("Last Played", pick.item)
        assertTrue(pick.isContinue)
        assertTrue(pick.fromHistory)
    }

    @Test fun heroFinishedLastPlayedStillBeatsFeatured() {
        // Finished last night: progress cleared (not resumable)
        // but history keeps it — still the hero, no progress bar.
        val pick = pickHomeHero(
            candidates = listOf(
                cand("Finished Film", 500L, resumable = false),
                cand("Half Watched", 400L, resumable = true)),
            featured = listOf("Featured Film"), eligible = { true })
        assertEquals("Finished Film", pick.item)
        assertFalse(pick.isContinue)
        assertTrue(pick.fromHistory)
    }

    @Test fun heroGateSkipsIneligibleRecentBeforeFeatured() {
        // Adult/junk/short recent items are skipped for the next
        // eligible last-played item, never straight to featured.
        val pick = pickHomeHero(
            candidates = listOf(
                cand("junk-clip", 900L, resumable = true),
                cand("Real Episode", 800L, resumable = true)),
            featured = listOf("Featured Film"), eligible = { it != "junk-clip" })
        assertEquals("Real Episode", pick.item)
        assertTrue(pick.fromHistory)
    }

    @Test fun heroFeaturedOnlyWhenNoEligibleHistory() {
        val noHistory = pickHomeHero(
            candidates = emptyList<HeroCandidate<String>>(),
            featured = listOf("junk", "Featured Film"), eligible = { it != "junk" })
        assertEquals("Featured Film", noHistory.item)
        assertFalse(noHistory.isContinue)
        assertFalse(noHistory.fromHistory)
        val noneEligible = pickHomeHero(
            candidates = listOf(cand("junk", 1L, resumable = true)),
            featured = listOf("also-junk"), eligible = { false })
        assertEquals(null, noneEligible.item)
    }

    // v2.7.3 (screenshots 21061/21059): artwork is ONE image
    // full-bleed in its banner/card everywhere — the framed
    // poster over a blurred copy of itself is gone from the
    // hero, Continue, Music, albums/artists, books and library
    // (all route through FittedArtwork / Crop), and the media
    // notification gets a wide full-bleed crop.
    @Test fun artworkSingleFullBleedNoPictureInPicture() {
        val main = mainSource()
        val artwork = listOf(
            File("app/src/main/java/com/ksra/sebplayer/Artwork.kt"),
            File("src/main/java/com/ksra/sebplayer/Artwork.kt"),
            File("../app/src/main/java/com/ksra/sebplayer/Artwork.kt"))
            .first { it.isFile }.readText()
        // The shared artwork composable: one Crop image, no blur
        // layer, no inset framed foreground.
        assertTrue(artwork.contains("contentScale = ContentScale.Crop"))
        assertFalse(artwork.contains("Modifier.blur"))
        assertFalse(artwork.contains("foregroundInset"))
        assertFalse(artwork.contains("foregroundAlignment"))
        // Hero uses it directly for backdrop and poster alike.
        assertFalse(main.contains("heroArtFullBleed"))
        assertTrue(main.contains(
            "b != null -> FittedArtwork(b, Modifier.fillMaxSize(),"))
        // Notification art: wide full-bleed crop exists and the
        // square music variant stays a plain centre crop.
        assertTrue(artwork.contains("fun notificationArtwork"))
    }

    @Test fun heroAndContinueWiring() {
        val s = mainSource()
        // Last-played merges progress + history timestamps and
        // refreshes on warm return from the player.
        assertTrue(s.contains("Store.history(ctx)"))
        assertTrue(s.contains("Lifecycle.Event.ON_RESUME"))
        assertTrue(s.contains("\"LAST PLAYED\""))
        assertTrue(s.contains(".aspectRatio(16f / 9f)"))
        // Hero art is not seeded with the portrait frame crop.
        assertFalse(s.contains("HeroPoster(heroVideo,"))
        assertTrue(s.contains("HomeHeroArt(heroVideo,"))
        // Continue cells: heading line-break, no hyphenation,
        // reserved two title lines, equal-height cells (intrinsic
        // row + fillMaxHeight, no fixed height leaving dead space).
        assertTrue(s.contains("style.Hyphens.None"))
        assertTrue(s.contains("maxLines = 2, minLines = 2, softWrap = true"))
        assertTrue(s.contains("Modifier.weight(1f).fillMaxHeight()"))
        assertFalse(s.contains("Modifier.weight(1f).height(172.dp)"))
        // No duplicate/hidden continue items around hero + cell.
        assertTrue(s.contains("val moreContinue = continueWatching.filter"))
    }

    @Test fun pinSheetOpaqueAndInBounds() {
        val s = mainSource()
        // v2.7.5 picker/PIN spec: the sheet is PinSheet (shared
        // by the picker and ProfilePinDialog), drawn on the
        // 720x1640 spec canvas. WhoBackdrop is gone.
        val pin = s.substringAfter("private fun PinSheet")
            .substringBefore("fun ProfilePinDialog")
        // No translucent gradient stop bleeding Who's-watching
        // through the panel; opaque spec gradient instead
        // (the 0.62 scrim around it is spec 8, panel is solid).
        assertFalse(pin.contains("Amber.copy(alpha = 0.10f)"))
        assertTrue(pin.contains("Brush.verticalGradient(listOf("))
        assertTrue(pin.contains(
            "Color(0xFF1C1C22), Color(0xFF141419)"))
        // Panel 680x1160 at (20,240) on the 720x1640 canvas:
        // v2.8.1 exact-balance (Shehab 2026-12-15 screenshot:
        // old 680x1230 panel was huge/tall with empty space,
        // keypad circles oversized, Cancel small at the edge).
        assertTrue(pin.contains(
            "offset(x = c.x(20f), y = c.y(240f))"))
        assertTrue(pin.contains(".size(c.d(680f), c.d(1160f))"))
        assertTrue(pin.contains(
            "val sheetIn = specProgress(120, 420, SpecEOut, reduced)"))
        // Exactly 4 digits, auto-unlock, no fingerprint/Unlock
        // button in the normal stage.
        assertTrue(pin.contains("repeat(PIN_LENGTH)"))
        assertTrue(pin.contains(
            "if (pin.length == PIN_LENGTH) submit(pin)"))
        assertFalse(pin.contains("Fingerprint"))
    }

    @Test fun keyboardAndDrawerWiring() {
        val s = mainSource()
        // Results stay above the keyboard.
        assertTrue(s.contains(".imePadding()"))
        // Legacy drawer edge-swipe is disabled entirely (new UI
        // owns navigation; the swipe resurfaced the old drawer
        // over new surfaces), and navigation waits for the
        // drawer to close (Edit profile overlap).
        assertTrue(s.contains("gesturesEnabled = false"))
        assertFalse(s.contains(
            "gesturesEnabled = moreScreen == null && !showSettings"))
        assertTrue(s.contains(
            "onEditProfile = { navFromDrawer { openExisting(\"editprofile\", moreScreen) } }"))
        assertTrue(s.contains(
            "scope.launch { drawerState.close(); block() }"))
    }

    // v2.7.0 trial: Continue-everywhere cells had dead bottom
    // space, truncated "Resume · 5…"/"Best 4 · 1 r…" labels, a
    // "SWVGLY" text-blob song cover and a bare gamepad icon.
    @Test fun continueEverywhereCellsAlignedNoBlob() {
        val s = mainSource()
        val cont = s.substringAfter("// ---- Continue everywhere")
            .substringBefore("if (SafeMode.active)")
        // Equal cells, aligned slots: intrinsic row, pinned
        // progress footer, track always rendered (not frac-gated).
        assertTrue(cont.contains("height(IntrinsicSize.Max)"))
        assertTrue(cont.contains("Spacer(Modifier.weight(1f))"))
        assertFalse(cont.contains("if (frac > 0f)"))
        // Two short reserved label lines — Resume/Best never
        // truncated by a one-line "Resume · 52%" at cell width.
        assertTrue(cont.contains("subTop: String, subBottom: String"))
        assertTrue(cont.contains("\"Resume\", \"\$pct%\""))
        assertTrue(cont.contains("\"Resume\" to \"\$bp%\""))
        assertTrue(cont.contains("\"Best \${ArcadeScores.best"))
        assertFalse(cont.contains("\"Resume · \$pct%\""))
        assertFalse(cont.contains("rounds\""))
        // Song: real artwork via ArtCache (embedded/local/online),
        // clean icon cover fallback — no SongArtwork/GeneratedCover
        // text blob in this cell.
        assertTrue(cont.contains("ContinueSongCover(contSong)"))
        assertTrue(cont.contains("ArtCache.load(ctx, song)"))
        assertTrue(cont.contains("Icons.Outlined.MusicNote"))
        assertFalse(cont.contains("SongArtwork("))
        assertFalse(cont.contains("GeneratedCover("))
        // Game: hooded-owl art, not the gamepad icon cover.
        assertTrue(cont.contains("HoodedOwlCover()"))
        assertFalse(cont.contains("Icons.Outlined.SportsEsports"))
        // Song bar is real when playing, percent-quantised.
        assertTrue(cont.contains("derivedStateOf"))
        assertTrue(cont.contains("songPct / 100f"))
    }

    @Test fun equalHeightCards() {
        val s = mainSource()
        assertTrue(s.contains("height(IntrinsicSize.Max)"))
        assertTrue(s.contains("pinnedFooter = true"))
        assertTrue(s.contains("heightIn(min = 48.dp)"))
    }

    // v2.7.0: closing the app and reopening goes Home (after
    // Who's watching if locked), not the last screen; leaving
    // to chat and returning warm still resumes the exact place.
    @Test fun coldSaversIgnoreBundleWarmRestoresExact() {
        // Tab: cold bundle value ignored for Home, warm exact.
        val tabs = Tab.entries.toTypedArray()
        assertEquals(Tab.Home,
            enumSaver(tabs, cold = true, Tab.Home).restore("Media"))
        assertEquals(Tab.Media,
            enumSaver(tabs, cold = false, Tab.Home).restore("Media"))
        // Query/settings/filter: cold defaults, warm exact.
        assertEquals("", coldSaver(true, "").restore("ali"))
        assertEquals("ali", coldSaver(false, "").restore("ali"))
        assertEquals(false, coldSaver(true, false).restore(true))
        assertEquals(true, coldSaver(false, false).restore(true))
        // Sub-screen/show/folder: cold null, warm exact, and
        // the saved form of null round-trips as null.
        assertEquals(null, coldNullableSaver(true).restore("music"))
        assertEquals("music", coldNullableSaver(false).restore("music"))
        assertEquals(null, coldNullableSaver(false).restore(""))
        // Splash: bundle never decides — fresh cold open plays,
        // any restore/recreation skips even mid-splash.
        assertEquals(true, coldOnlySaver(true).restore(false))
        assertEquals(false, coldOnlySaver(false).restore(true))
    }

    @Test fun coldStartConsumedOnceAndRearmedOnClose() {
        WarmReturn.coldStartPending = true
        WarmReturn.splashDone = true
        WarmReturn.whoDone = true
        WarmReturn.appLockDone = true
        // First activity of the process is cold; the next one
        // (warm return / same-process recreation) is not.
        assertTrue(WarmReturn.consumeColdStart())
        assertFalse(WarmReturn.consumeColdStart())
        // Explicit close re-arms cold + intro/Who/app-lock even
        // if the process stays cached.
        WarmReturn.markClosed()
        assertTrue(WarmReturn.consumeColdStart())
        assertFalse(WarmReturn.splashDone)
        assertFalse(WarmReturn.whoDone)
        assertFalse(WarmReturn.appLockDone)
        assertFalse(WarmReturn.autoLockPending)
        WarmReturn.coldStartPending = true
    }

    @Test fun coldStartGoesHomeWiring() {
        val s = mainSource()
        // Cold decided by process, not by the bundle: a
        // process-death restore is cold, warm recreation is not.
        assertTrue(s.contains(
            "val coldStart = WarmReturn.consumeColdStart()"))
        assertTrue(s.contains("App(coldStart)"))
        // Intro keeps its rule: fresh cold open only, never a
        // process-death task restore.
        assertTrue(s.contains(
            "val playIntro = coldStart"))
        assertFalse(s.contains("App(restored)"))
        assertFalse(s.contains("savedInstanceState != null"))
        // Duplicate launcher instance finishes BEFORE the cold
        // start is consumed, so re-tapping the icon over the
        // player still reveals the exact place.
        assertTrue(s.indexOf("duplicate = true") in
            0 until s.indexOf("WarmReturn.consumeColdStart()"))
        // Snapshot (last position) read only when warm.
        assertTrue(s.contains(
            "if (coldStart) null else WarmReturn.readSnapshot(ctx)"))
        // Every navigation value uses a cold-aware saver.
        assertTrue(s.contains(
            "enumSaver(Tab.entries.toTypedArray(),"))
        assertTrue(s.contains("coldStart, Tab.Home"))
        assertTrue(s.contains("coldSaver(coldStart, \"\")"))
        assertTrue(s.contains("coldNullableSaver(coldStart)"))
        assertTrue(s.contains("coldSaver(coldStart, false)"))
        // Drawer cannot reopen over Home on a cold restore.
        assertTrue(s.contains(
            "if (coldStart) drawerState.snapTo(DrawerValue.Closed)"))
        // Explicit close re-arms cold and forgets the position;
        // progress/Continue stores are never cleared here.
        assertTrue(s.contains("WarmReturn.markClosed()"))
        assertTrue(s.contains("WarmReturn.clearSnapshot(this)"))
        // Warm position still persisted for no-bundle returns.
        assertTrue(s.contains("WarmReturn.writeSnapshot(ctx,"))
        // Who's watching / PIN gates unchanged: process-flag
        // gated, exactly 4 digits (also covered above).
        assertTrue(s.contains(
            "Profile.whoWatching && !WarmReturn.whoDone"))
    }
}

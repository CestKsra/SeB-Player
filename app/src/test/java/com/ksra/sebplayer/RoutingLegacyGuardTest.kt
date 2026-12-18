package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Routing/legacy-gap guards (2026-12-17): old drawer edge-swipe,
 * mini-player stacking on Books/Downloads, Downloads bar surface,
 * Featured/trending in Library, rating vs progress, link enqueue
 * dedupe, Home download stats, profile avatar/stats, search
 * person/film dedupe. Pure helpers are tested directly; Compose
 * wiring is guarded by source checks like the other guard tests.
 */
class RoutingLegacyGuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        val f = candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")
        return f.readText()
    }

    @Test fun oldDrawerEdgeSwipeDisabledEntirely() {
        val s = source("MainActivity.kt")
        assertTrue(s.contains("gesturesEnabled = false,"))
        assertFalse(s.contains("gesturesEnabled = moreScreen"))
    }

    @Test fun miniPlayerDoesNotStackOnBooksOrDownloads() {
        val s = source("MainActivity.kt")
        val mini = s.substringAfter("val miniScreens = setOf(")
            .substringBefore(")")
        assertFalse(mini.contains("\"torrent\""))
        assertFalse(mini.contains("\"books\""))
        assertFalse(mini.contains("\"booksLibrary\""))
    }

    @Test fun downloadsRoutesShareFilmsHostedBarSurface() {
        val main = source("MainActivity.kt")
        val adapters = source("SebAdapters.kt")
        // Legacy torrent route mirrors the SebMode.DOWNLOADS host:
        // TorrentScreen over the Library/Discovery/Downloads bar.
        assertTrue(main.contains(
            "SebBottomBar(selected = SebMode.DOWNLOADS,"))
        assertTrue(main.contains("moreScreen = \"discovery\""))
        assertTrue(main.contains("key == \"more:discovery\""))
        // Inside NewHomeHost, downloads actions stay in-host.
        assertFalse(adapters.contains("onOpenExisting(\"torrent\")"))
        assertTrue(adapters.contains("mode = SebMode.DOWNLOADS"))
    }

    @Test fun featuredIsRandomOwnedExcludedFromGrid() {
        val s = source("SebFilmsMode.kt")
        assertTrue(s.contains(
            "val hero = sebRandomLibraryPick(films, featuredSeed)"))
        assertTrue(s.contains("filtered.filter { it.key != hero?.key }"))
        assertTrue(s.contains("itemsIndexed(gridFilms.chunked(3),"))
        // No unowned trending hero in Library; trending is
        // Discovery-shelves only.
        assertFalse(s.contains("trendingPool"))
        assertFalse(s.contains("sebFilmOfCatalogue"))
        assertFalse(s.contains("\"TRENDING\""))
    }

    @Test fun ratingNotReplacedByProgress() {
        val s = source("SebRail.kt")
        val card = s.substringAfter("fun SebPosterCard(")
            .substringBefore("fun SebRail(")
        // Pill is unconditional on rating (top-start); progress is
        // a separate bottom overlay, not an else-branch.
        assertTrue(card.contains("Alignment.TopStart"))
        assertFalse(card.contains("} else {"))
        assertTrue(card.contains("if (showProgress) {"))
    }

    @Test fun linkEnqueueDedupeKeyUrlPlusQuality() {
        assertEquals(
            linkDedupeKey("https://Example.com/v?id=1", "720p"),
            linkDedupeKey(" https://example.com/v?id=1 ", " 720P "))
        // Different quality or different signed query = new job.
        assertNotEquals(
            linkDedupeKey("https://example.com/v?id=1", "720p"),
            linkDedupeKey("https://example.com/v?id=1", "1080p"))
        assertNotEquals(
            linkDedupeKey("https://example.com/v?sig=a", "720p"),
            linkDedupeKey("https://example.com/v?sig=b", "720p"))
        // Active/done block a duplicate; failed/cancelled retry.
        assertTrue(linkJobBlocksEnqueue("Queued"))
        assertTrue(linkJobBlocksEnqueue("Downloading 40%"))
        assertTrue(linkJobBlocksEnqueue("Done"))
        assertFalse(linkJobBlocksEnqueue("Failed: network"))
        assertFalse(linkJobBlocksEnqueue("Cancelled — tap Retry"))
        val s = source("LinkDownloader.kt")
        assertTrue(s.contains("Already in Downloads"))
        assertTrue(s.contains(
            "linkDedupeKey(it.url, it.quality) =="))
    }

    @Test fun homeStatsCountLinkPlusTorrent() {
        val s = source("SebAdapters.kt")
        assertTrue(s.contains("internal fun sebActiveDownloadCount"))
        assertTrue(s.contains("LinkDownloads.jobs.count"))
        assertTrue(s.contains("TorrentManager.peekActiveCount(ctx)"))
        assertTrue(s.contains(
            "val downloads = sebActiveDownloadCount(ctx)"))
    }

    @Test fun profileAvatarAndRealStats() {
        val s = source("SebAdapters.kt")
        assertTrue(s.contains("Profile.avatarFileFor(pr.id)"))
        assertTrue(s.contains("Achievements.snapshot(ctx).level"))
        // Stats page only for the active profile, never borrowed.
        assertTrue(s.contains("if (u.id == Profile.activeId) SebUserPage("))
    }

    @Test fun settingsBackStackWalksSectionIndexOrigin() {
        // Direct section deep link (Music/Books/Files index
        // sheet, search): Back goes section -> index -> exit
        // to the origin mode, never straight Home, never the
        // old SettingsScreen category list.
        assertEquals(listOf("advanced", "section:Playback"),
            sebSettingsInitialStack("Playback"))
        assertEquals(listOf("advanced"),
            sebSettingsBackStack(
                sebSettingsInitialStack("Playback")))
        assertEquals(emptyList<String>(),
            sebSettingsBackStack(listOf("advanced")))
        // Plain Settings entry starts at general; Advanced
        // pushes on top and Back returns to general first.
        assertEquals(listOf("general"),
            sebSettingsInitialStack(null))
        assertEquals(listOf("general"),
            sebSettingsInitialStack("Home"))
        assertEquals(listOf("general", "advanced"),
            sebSettingsBackStack(
                listOf("general", "advanced", "section:Privacy")))
        // Index destinations are real routes; the rest are tabs.
        assertEquals("profiles",
            sebSettingsDestination(SebSettingsSection.USERS))
        assertEquals("about",
            sebSettingsDestination(SebSettingsSection.ABOUT))
        assertEquals("backup",
            sebSettingsDestination(SebSettingsSection.STORAGE))
        assertEquals(null,
            sebSettingsDestination(SebSettingsSection.PLAYBACK))
        assertEquals("Playback",
            SebSettingsSection.PLAYBACK.settingsTab())
    }

    @Test fun settingsRoutingNeverFlipsToHardcodedHome() {
        val main = source("MainActivity.kt")
        // Origin + stack + return-destination are explicit
        // state; every mode opens settings through them.
        assertTrue(main.contains("fun openSettings("))
        assertTrue(main.contains("fun exitSettings()"))
        assertTrue(main.contains("fun openFromSettings("))
        assertTrue(main.contains("fun backFromSettingsDest()"))
        assertTrue(main.contains("openExisting(dest, \"music\")"))
        assertTrue(main.contains("openExisting(dest, \"books\")"))
        assertTrue(main.contains("openExisting(dest, \"files\")"))
        assertTrue(main.contains("SebSettingsHost("))
        // The old flips are gone: no settings Back to a
        // hard-coded newhome, no drawer Settings that left
        // moreScreen set (screenKey priority hid it), and
        // Settings wins over a stale mode route.
        assertFalse(main.contains(
            "onBack = { showSettings = false; " +
                "moreScreen = \"newhome\" }"))
        assertFalse(main.contains(
            "onSettings = { navFromDrawer { showSettings = true } }"))
        val keyBlock = main.substringAfter("val screenKey = when {")
            .substringBefore("openShow != null")
        assertTrue(keyBlock.indexOf("effectiveSettings") <
            keyBlock.indexOf("effectiveMoreScreen"))
        // No full-screen slide+scale entrance into/out of
        // Settings; the host fades its own stages.
        assertTrue(main.contains("prevKeyBefore == \"settings\""))
        val index = source("SebSettingsIndex.kt")
        assertTrue(index.contains("fun SebSettingsHost("))
        assertFalse(index.contains("scaleX"))
        assertFalse(index.contains("rotationZ"))
    }

    @Test fun searchPersonFilmDedupe() {
        // Episodes collapse to the show; copies collapse by
        // clean title + year; a remake (other year) stays apart.
        assertEquals(
            sebSearchFilmKey("Dark", "Dark S01E01", 2017),
            sebSearchFilmKey("dark ", "Dark S01E02", 2017))
        assertEquals(
            sebSearchFilmKey(null, "Dune", 2021),
            sebSearchFilmKey(null, " dune ", 2021))
        assertNotEquals(
            sebSearchFilmKey(null, "Dune", 2021),
            sebSearchFilmKey(null, "Dune", 1984))
        assertTrue(sebPersonMatches(
            listOf("Timothee Chalamet", "Zendaya"), "zendaya"))
        assertFalse(sebPersonMatches(listOf("Zendaya"), ""))
        assertFalse(sebPersonMatches(emptyList(), "zendaya"))
        val s = source("SearchScreen.kt")
        assertTrue(s.contains("sebSearchFilmKey(it.show, it.title, it.year)"))
        assertTrue(s.contains("Poster.cachedMeta(ctx, t,"))
    }
}

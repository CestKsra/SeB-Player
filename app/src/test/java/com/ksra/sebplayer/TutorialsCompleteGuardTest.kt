package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Tutorials are complete and correct (Shehab: tutorials for
 * everything, each mode its own, first open has a tour +
 * Settings tutorial + cloud setup). Source-level guard in the
 * house style: required topics exist with real steps in EN+AR,
 * stale pre-overhaul text never comes back, and the
 * first-launch API + spotlight steps stay wired-ready.
 */
class TutorialsCompleteGuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        val f = candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")
        return f.readText()
    }

    private fun topicIds(tut: String): List<String> =
        Regex("""id = "(\w+)"""").findAll(tut)
            .map { it.groupValues[1] }.toList()

    private fun stepsPerTopic(tut: String): Map<String, Int> {
        val chunks = tut.split("\n    TutTopic(").drop(1)
        return chunks.mapNotNull { chunk ->
            val id = Regex("""id = "(\w+)"""")
                .find(chunk)?.groupValues?.get(1) ?: return@mapNotNull null
            id to Regex("""TutStep\(""").findAll(chunk).count()
        }.toMap()
    }

    @Test fun everyRequiredTopicExistsWithSteps() {
        val tut = source("Tutorials.kt")
        val ids = topicIds(tut)
        // intro=first-launch welcome/tour, newui=Home,
        // appearance=Settings (ids kept so saved progress
        // survives the retitle).
        val required = listOf(
            "intro", "newui", "films", "music", "books",
            "files", "photos", "downloads", "vault",
            "appearance", "cloud", "search")
        required.forEach { assertTrue("missing topic $it", it in ids) }
        assertEquals("topic ids must be unique",
            ids.size, ids.toSet().size)
        val steps = stepsPerTopic(tut)
        required.forEach {
            assertTrue("topic $it needs >=4 steps, has ${steps[it]}",
                (steps[it] ?: 0) >= 4)
        }
        // Hub order: tour, Home, modes, Settings, Cloud, Search first.
        assertEquals(required, ids.take(required.size))
    }

    @Test fun everyStepIsEnglishAndArabic() {
        val tut = source("Tutorials.kt")
        // Each lt(en, ar) pair: Arabic block present per topic.
        val arabic = Regex("[\\u0600-\\u06FF]")
        val chunks = tut.split("\n    TutTopic(").drop(1)
        chunks.forEach { chunk ->
            val id = Regex("""id = "(\w+)"""")
                .find(chunk)?.groupValues?.get(1) ?: return@forEach
            val ltCount = Regex("""lt\("""").findAll(chunk).count()
            val arLines = chunk.lines().count { arabic.containsMatchIn(it) }
            assertTrue("topic $id: $ltCount texts but only " +
                "$arLines Arabic lines", arLines >= ltCount / 2)
        }
    }

    @Test fun stalePreOverhaulTextIsGone() {
        val tut = source("Tutorials.kt")
        listOf(
            "Continue first", "Continue card on Home",
            "search circle at the top", "Simple or Advanced",
            "pick-up", "Cinemeta", "old home",
            "in Films with posters automatically",
            "الهوم/الميديا", "Four Modes",
        ).forEach {
            assertFalse("stale tutorial text: $it", tut.contains(it))
        }
    }

    @Test fun currentAppTruthIsTaught() {
        val tut = source("Tutorials.kt")
        listOf(
            // Home: single screen, centre Photos, bottom search.
            "One screen, no scrolling", "Photos in the centre",
            "Search at the bottom", "top-right",
            // Films / Music / Books bars and separation.
            "poster grid", "Letterboxd-style",
            "Music's Library is songs",
            "separate from the Films library",
            "One bottom bar: Books / Reviews",
            // Files / Photos.
            "Space donut", "Date grid", "Albums as cards",
            "Organise", "Pro editor",
            // Downloads dedup, Vault honesty.
            "deduplicates", "Private, not encrypted",
            "NOT encrypted", "fingerprint",
            // Settings app-wide.
            "Language", "Colour", "Theme", "Shape",
            "whole app at once",
            // Cloud: Drive picker, quota, stream/offline/backup.
            "Google Drive", "system picker", "quota",
            "Stream from Drive", "Download for offline",
            "auto-backup", "Storage warning", "Undo bar",
            // Search opens exact item.
            "opens the exact item",
        ).forEach {
            assertTrue("tutorial truth missing: $it", tut.contains(it))
        }
    }

    @Test fun firstLaunchTourIsWiredReady() {
        val tut = source("Tutorials.kt")
        val coach = source("CoachMark.kt")
        assertTrue(tut.contains("firstLaunchTourPending"))
        assertTrue(tut.contains("markFirstLaunchTourSeen"))
        assertTrue(tut.contains("firstLaunchTopicOrder"))
        assertTrue(tut.contains("FIRST_LAUNCH_TOPIC_ID = \"intro\""))
        // Cloud setup + Settings are inside the first-launch flow.
        assertTrue(coach.contains("fun firstLaunchTourSteps()"))
        assertTrue(coach.contains("Cloud setup"))
        assertTrue(coach.contains("Settings.tr("))
        assertTrue(coach.contains("PointerStyle.CLOUD"))
        assertTrue(coach.contains("PointerStyle.SEARCH"))
        assertTrue(coach.contains("PointerStyle.GRID"))
        // Progress API + hub signature stay compatible.
        assertTrue(tut.contains("object TutorialProgress"))
        assertTrue(tut.contains(
            "fun TutorialsHubScreen(onBack: () -> Unit,"))
        assertTrue(tut.contains("onOpenDestination: (String) -> Unit"))
    }
}

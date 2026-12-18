package com.ksra.sebplayer

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Code-140 tutorial truth pass, beyond TutorialsCompleteGuardTest:
 * bubble placement behaviour (pure logic), first-launch order
 * covering EVERY topic, completion written only on a real finish
 * path, skip never fake-completing, and the stale-copy regressions
 * found in this pass (Music "Discovery" tab that does not exist,
 * guided-tour card claiming a real-button spotlight, finished
 * screen denying its own checkmark).
 */
class TutorialsCode140GuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        val f = candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")
        return f.readText()
    }

    // ---- Behaviour: placeBubble (720x1640 @ density 2 = 360x820dp)

    @Test fun bubbleWithNoTargetAnchorsBottomInsideScreen() {
        val p = placeBubble(1640f, null, 400f, 2f)
        assertFalse(p.aboveTarget)
        assertTrue(p.topPx >= 0f)
        assertTrue("bubble bottom must stay on screen",
            p.topPx + 400f <= 1640f)
    }

    @Test fun bubbleGoesAboveLowTargetAndBelowHighTarget() {
        // Bottom-bar target: bubble above it, never covering it.
        val low = Rect(300f, 1450f, 420f, 1560f)
        val above = placeBubble(1640f, low, 400f, 2f)
        assertTrue(above.aboveTarget)
        assertTrue(above.topPx + 400f < low.top)
        // Header target: bubble below it.
        val high = Rect(600f, 60f, 680f, 140f)
        val below = placeBubble(1640f, high, 400f, 2f)
        assertFalse(below.aboveTarget)
        assertTrue(below.topPx > high.bottom)
        assertTrue(below.topPx + 400f <= 1640f)
    }

    @Test fun bubbleStaysOnScreenWhenNeitherSideFits() {
        // Tall bubble + mid target on a short screen: still placed
        // inside, so Skip/Next remain reachable (no hang).
        val mid = Rect(300f, 700f, 420f, 800f)
        val p = placeBubble(1640f, mid, 1200f, 2f)
        assertTrue(p.topPx >= 0f)
        assertTrue(p.topPx + 1200f <= 1640f + 48f)
    }

    @Test fun pointerStyleFollowsTopicPlace() {
        assertEquals(PointerStyle.LOCK, pointerStyleForTitle(" Vault "))
        assertEquals(PointerStyle.EQUALIZER,
            pointerStyleForTitle("music"))
        assertEquals(PointerStyle.CLOUD, pointerStyleForTitle("cloud"))
        assertEquals(PointerStyle.GRID, pointerStyleForTitle("photos"))
        assertEquals(PointerStyle.CINEMATIC,
            pointerStyleForTitle("something new"))
    }

    // ---- Inventory: every topic, first-launch order, dests

    @Test fun firstLaunchOrderCoversEveryTopicExactlyOnce() {
        val tut = source("Tutorials.kt")
        val ids = Regex("""id = "(\w+)"""").findAll(tut)
            .map { it.groupValues[1] }.toList()
        val orderBlock = tut.substringAfter("firstLaunchTopicOrder")
            .substringBefore(")")
        val order = Regex(""""(\w+)"""").findAll(orderBlock)
            .map { it.groupValues[1] }.toList()
        assertEquals("order must cover all topics, no dupes",
            ids.toSet(), order.toSet())
        assertEquals(ids.size, order.size)
        assertEquals("intro", order.first())
        // Settings + cloud setup come before the mode guides.
        assertTrue(order.indexOf("appearance") <
            order.indexOf("films"))
        assertTrue(order.indexOf("cloud") < order.indexOf("films"))
    }

    @Test fun everyTopicHasStepsMinutesAndKnownDest() {
        val tut = source("Tutorials.kt")
        val chunks = tut.split("\n    TutTopic(").drop(1)
        assertTrue("expected the full topic list", chunks.size >= 20)
        // Dest keys MainActivity's onOpenDestination maps today.
        val knownDests = setOf("tour", "home", "media", "music",
            "books", "files", "photos", "downloads", "settings",
            "cloud", "search", "arcade", "backup", "browser",
            "services")
        val noDest = mutableSetOf<String>()
        chunks.forEach { chunk ->
            val id = Regex("""id = "(\w+)"""").find(chunk)
                ?.groupValues?.get(1) ?: error("topic without id")
            val steps = Regex("""TutStep\(""").findAll(chunk).count()
            assertTrue("topic $id needs >=4 steps, has $steps",
                steps >= 4)
            val minutes = Regex("""minutes = (\d+)""").find(chunk)
                ?.groupValues?.get(1)?.toInt() ?: error("no minutes $id")
            assertTrue("topic $id minutes $minutes", minutes in 1..3)
            val dest = Regex("""dest = (?:"(\w+)"|null)""")
                .find(chunk) ?: error("no dest $id")
            val key = dest.groupValues[1]
            if (key.isEmpty()) noDest += id
            else assertTrue("topic $id dest $key unmapped",
                key in knownDests)
        }
        // Only the discreet Vault may lack a jump button;
        // browser/services dests are mapped in MainActivity.
        assertEquals(setOf("vault"), noDest)
    }

    // ---- Completion truth

    @Test fun completionWrittenOnlyOnFinishPaths() {
        val tut = source("Tutorials.kt")
        // Definition + the single goNext last-step call. Opening,
        // skipping or segment-tapping a topic writes nothing.
        assertEquals(2, Regex("""setDone\(ctx""")
            .findAll(tut).count())
        assertTrue(tut.contains(
            "if (step >= topic.steps.lastIndex)"))
        // Segment taps cannot jump past walked steps.
        assertTrue(tut.contains("visitedMax"))
        assertTrue(tut.contains("i <= visitedMax"))
        // First-launch seen flag: read and written under one key,
        // and marking seen never completes the intro topic.
        assertTrue(tut.contains(
            "getBoolean(\"first_launch_tour_seen\", false)"))
        assertTrue(tut.contains(
            "putBoolean(\"first_launch_tour_seen\", true)"))
        val markSeen = tut.substringAfter(
            "fun markFirstLaunchTourSeen")
            .substringBefore("\n    }")
        assertFalse(markSeen.contains("setDone"))
    }

    @Test fun skipNeverFinishesAndEmptyTourSettles() {
        val coach = source("CoachMark.kt")
        // Intro Skip and step Skip both go to onDone only;
        // onFinished fires solely from the last step's Done.
        assertTrue(coach.contains("onSkip = onDone"))
        assertEquals(1, Regex("""\(onFinished \?: onDone\)\(\)""")
            .findAll(coach).count())
        // Empty step list settles the caller instead of leaving
        // showTour stuck true with no UI.
        assertTrue(coach.contains("if (steps.isEmpty())"))
        assertTrue(coach.contains("LaunchedEffect(Unit) { onDone() }"))
        // Bubble cannot push its buttons off a 720x1640 screen.
        assertTrue(coach.contains("heightIn(max = (rootH"))
        assertTrue(coach.contains(".verticalScroll("))
    }

    @Test fun staleCopyFromThisPassStaysGone() {
        val tut = source("Tutorials.kt")
        listOf(
            // Music bar is Home/Search/Your Library; there is
            // no Discovery tab beside the Library.
            "Discovery beside it", "peek at Discovery",
            // Guided tour has no registered bounds: it is not a
            // spotlight over the real buttons.
            "Spotlight walk over the real buttons",
            // Finished screen: the checkmark IS already saved.
            "Almost there", "finish them anytime for the checkmark",
        ).forEach {
            assertFalse("stale tutorial text: $it", tut.contains(it))
        }
        // Current Music truth, Podcasts included.
        assertTrue(tut.contains("Home, Search, Your Library"))
        assertTrue(tut.contains("Podcasts & recordings"))
        assertTrue(tut.contains("The checkmark is saved in the hub."))
    }
}

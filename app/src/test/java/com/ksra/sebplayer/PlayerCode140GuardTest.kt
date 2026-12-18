package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Code140 player defects (2026-12-18 trial): dead swipes,
 * subtitle lines stacking at cue transitions, Backrooms stuck
 * processing, Vault film behaviour, centred title + centre S
 * stuck after seek, Blue freezing on seek jump. Behaviour tests
 * for the pure logic, source guards for the wiring.
 */
class PlayerCode140GuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        val f = candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")
        return f.readText()
    }

    // 1. Swipes: one pointerInput, concurrent detectors; the
    // fading-controls overlay never consumes touches; drag is
    // not gated on a connected player.
    @Test fun gestureLayerIsSingleConcurrentPointerInput() {
        val s = source("PlayerActivity.kt")
        assertEquals(1, s.split(".pointerInput(locked)").size - 1)
        assertTrue(s.contains("coroutineScope {"))
        assertFalse(s.contains("PointerEventPass.Initial"))
        assertFalse(s.contains(
            "val p = player ?: return@detectDragGestures"))
    }

    // 2. Subtitles: held previous line never stacks under the
    // live next line; hold still fills a real gap; near-
    // duplicate lines from two tracks collapse to one.
    @Test fun heldCueNeverStacksUnderLiveCue() {
        val cues = SubtitleEngine.parse("""
            1
            00:00:01,000 --> 00:00:03,000
            First line.

            2
            00:00:03,200 --> 00:00:05,000
            Second line.
        """.trimIndent()).sortedBy { it.startMs }
        // 300ms after cue 1 ended, cue 2 live: ONE line.
        assertEquals("Second line.",
            SubtitleEngine.activeTextFast(cues, 3_300, 0))
        // Gap with no live cue: hold still shows cue 1 briefly.
        assertEquals("First line.",
            SubtitleEngine.activeTextFast(cues, 3_100, 0))
    }

    @Test fun nearDuplicateCuesCollapseToOneLine() {
        assertEquals("Hello.",
            SubtitleEngine.embeddedCueText(
                listOf("Hello.", "- hello", "HELLO")))
        // Genuinely different stacked cues still both show.
        assertEquals("[door slams]\nWe need to go.",
            SubtitleEngine.embeddedCueText(
                listOf("[door slams]", "We need to go.")))
    }

    // Language order contract: English default, a chosen
    // Arabic stays Arabic (explicit pick beats everything).
    @Test fun englishDefaultArabicChoiceStays() {
        assertEquals(listOf("en", "ar"),
            SubtitleMemory.autoLangOrder(null, null))
        assertEquals("ar", SubtitleMemory.autoLangOrder(
            preferred = "en", explicit = "ar").first())
        assertEquals("ar", SubtitleMemory.autoLangOrder(
            preferred = "ar", explicit = null).first())
    }

    // 3. Backrooms: every service ack the load waits on is
    // bounded, and a dead controller connect errors honestly.
    @Test fun serviceAcksAndConnectAreBounded() {
        val s = source("PlayerActivity.kt")
        assertTrue(s.contains("decoder-fallback-ack-timeout"))
        assertTrue(s.contains("new-queue-ack-timeout"))
        assertTrue(s.contains("controller-timeout"))
        assertTrue(s.contains("fun fireDone()"))
        assertTrue(s.contains("fun fireLoad()"))
    }

    // 4. Vault: no subtitle auto-download leak, codec decision
    // from track format not hashed filename, and provisional
    // proof is reachable when sampling is refused.
    @Test fun vaultNeverLeaksOrGuessesFromHashName() {
        val s = source("PlayerActivity.kt")
        assertTrue(s.contains("if (file == null && !vault &&"))
        assertTrue(s.contains("if (vault) \"\" else \" \" +"))
        assertTrue(s.contains("SebCodecGate.isRisky(videoFormat)"))
    }

    @Test fun pixelUnavailableStillReachesProof() {
        val t = VisibleFrameTracker()
        t.onMedia("vault-film")
        t.onSurfaceAttached(1920, 1080, 0)
        t.onPixelUnavailable()
        // No first-frame callback ever arrives (controller lag):
        // advancing position must still prove after the sustain.
        t.onTick(1_000, playing = true, posMs = 1_000)
        assertFalse(t.proof)
        t.onTick(5_500, playing = true, posMs = 5_500)
        assertTrue(t.proof)
        assertFalse(t.pixelProof) // never claimed as pixel proof
    }

    // 5. Title + centre S: title is opening-only, centre mark
    // is never gated on poster proof.
    @Test fun posterTitleIsOpeningOnly() {
        assertTrue(posterTitleVisible(true, 0L))
        assertTrue(posterTitleVisible(true, 19_999L))
        assertFalse(posterTitleVisible(true, 3_850_000L))
        assertFalse(posterTitleVisible(false, 0L))
        val s = source("PlayerActivity.kt")
        assertFalse(s.contains("player == null || showPoster"))
        assertTrue(s.contains("playerNull = player == null,"))
    }

    // 6. Blue seek freeze: READY + playWhenReady + frozen
    // position expires into recovery; pause/credits never do.
    @Test fun seekStallExpiresOnlyWhenReallyStuck() {
        assertTrue(seekStallExpired(
            playWhenReady = true, ready = true,
            frozenMs = 6_000, nearEnd = false))
        assertFalse(seekStallExpired(
            playWhenReady = true, ready = true,
            frozenMs = 5_999, nearEnd = false))
        assertFalse(seekStallExpired(
            playWhenReady = false, ready = true,
            frozenMs = 60_000, nearEnd = false))
        assertFalse(seekStallExpired(
            playWhenReady = true, ready = true,
            frozenMs = 60_000, nearEnd = true))
        assertFalse(seekStallExpired(
            playWhenReady = true, ready = false,
            frozenMs = 60_000, nearEnd = false))
        val s = source("PlayerActivity.kt")
        assertTrue(s.contains("readyStallSec"))
    }
}

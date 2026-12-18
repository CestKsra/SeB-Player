package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v2.7.2 visible-frame proof: firstFrame alone never proves a
 *  picture (reported black: firstFrame=true, surface=false). */
class VisibleFrameTest {
    @Test fun frameBeforeAttachIsNotProof() {
        val t = VisibleFrameTracker()
        t.onMedia("a")
        t.onFirstFrame("a") // rendered to an earlier/no surface
        assertTrue(t.frameEver)
        assertFalse(t.proof)
        assertTrue(t.posterVisible(10_000))
    }

    @Test fun frameAfterAttachIsProof() {
        val t = VisibleFrameTracker()
        t.onMedia("a")
        t.onSurfaceAttached(1920, 1080, 0)
        assertFalse(t.proof)
        t.onFirstFrame("a")
        assertTrue(t.frameAfterAttach)
        assertTrue(t.proof)
        assertFalse(t.posterVisible(10_000))
    }

    @Test fun surfaceLossVoidsProofAndPosterReturnsAfterGrace() {
        val t = VisibleFrameTracker()
        t.onMedia("a")
        t.onSurfaceAttached(1920, 1080, 0)
        t.onFirstFrame("a")
        assertTrue(t.proof)
        t.onSurfaceLost(5_000)
        assertFalse(t.proof)
        assertFalse(t.posterVisible(5_300)) // rotation grace
        assertTrue(t.posterVisible(6_000))
    }

    @Test fun rebindAdvancingProvesWithoutNewFirstFrame() {
        val t = VisibleFrameTracker()
        t.onMedia("a")
        t.onSurfaceAttached(1920, 1080, 0)
        t.onFirstFrame("a")
        t.onSurfaceLost(5_000)
        t.onSurfaceAttached(1080, 1920, 6_000) // rotation recreate
        assertFalse(t.proof)
        t.onTick(6_100, playing = true, posMs = 10_000)
        t.onTick(6_500, playing = true, posMs = 10_400)
        assertFalse(t.proof) // not sustained yet
        t.onTick(6_900, playing = true, posMs = 10_800)
        assertTrue(t.proof)
    }

    @Test fun pausedOrZeroSizeNeverProves() {
        val t = VisibleFrameTracker()
        t.onMedia("a")
        t.onSurfaceAttached(0, 0, 0)
        t.onFirstFrame("a")
        assertFalse(t.proof)
        t.onSurfaceAttached(1920, 1080, 1_000)
        t.onTick(1_100, playing = false, posMs = 5_000)
        t.onTick(3_000, playing = false, posMs = 5_000)
        assertFalse(t.proof)
    }

    @Test fun resizeKeepsProofNewMediaAndRebuildVoidIt() {
        val t = VisibleFrameTracker()
        t.onMedia("a")
        t.onSurfaceAttached(1920, 1080, 0)
        t.onFirstFrame("a")
        t.onSurfaceAttached(1280, 720, 1_000) // live resize
        assertTrue(t.proof)
        t.onMedia("b") // Next: old proof must not carry over
        assertFalse(t.proof)
        assertFalse(t.frameEver)
        t.onFirstFrame("b")
        assertTrue(t.proof)
        t.onDecoderRebuild(2_000)
        assertFalse(t.proof)
        assertFalse(t.frameEver)
    }

    @Test fun recoveryLadderNeverBlackForever() {
        // Ladder (RenderRepair.kt): rebind -> switch render path
        // -> software -> recreate -> honest error, paced by due
        // times; full pacing covered in RenderRepairTest.
        assertNull(nextRepairStep(1_000, emptySet(), false,
            Long.MAX_VALUE, null))
        assertEquals(RepairStep.REBIND, nextRepairStep(
            3_000, emptySet(), false, Long.MAX_VALUE, null))
        assertEquals(RepairStep.SWITCH_PATH, nextRepairStep(
            7_000, setOf(RepairStep.REBIND), false,
            Long.MAX_VALUE, null))
        assertEquals(RepairStep.ERROR, nextRepairStep(
            60_000, setOf(RepairStep.REBIND,
                RepairStep.SWITCH_PATH, RepairStep.SOFTWARE,
                RepairStep.RECREATE), false, Long.MAX_VALUE, null))
    }

    @Test fun centreMarkReadsIntentNotBufferingPause() {
        assertEquals(CenterMarkState.Loading, centreUiState(
            playerNull = false, bufferingSustained = true,
            isPlaying = false, playWhenReady = true))
        assertEquals(CenterMarkState.Pause, centreUiState(
            playerNull = false, bufferingSustained = false,
            isPlaying = true, playWhenReady = true))
        assertEquals(CenterMarkState.Play, centreUiState(
            playerNull = false, bufferingSustained = false,
            isPlaying = false, playWhenReady = false))
        assertEquals(CenterMarkState.Loading, centreUiState(
            playerNull = true, bufferingSustained = false,
            isPlaying = false, playWhenReady = false))
    }

    private fun stats(mean: Float, std: Float, bright: Float,
                      hash: Long) =
        PixelSampleStats(mean, std, bright, hash)

    private fun provenTracker(): VisibleFrameTracker {
        val t = VisibleFrameTracker()
        t.onMedia("a"); t.onSurfaceAttached(1920, 1080, 0)
        t.onFirstFrame("a")
        assertTrue(t.proof); assertFalse(t.pixelProof)
        return t
    }

    @Test fun classifyOnlyUniformBlackIsBlack() {
        // Flat near-zero field: black.
        assertEquals(PixelVerdict.BLACK,
            classifyPixelSample(stats(2f, 1f, 0f, 1)))
        // Dim scene with structure: visible.
        assertEquals(PixelVerdict.VISIBLE,
            classifyPixelSample(stats(10f, 20f, 0.01f, 1)))
        // Small bright logo on black: visible.
        assertEquals(PixelVerdict.VISIBLE,
            classifyPixelSample(stats(4f, 8f, 0.01f, 1)))
        // Ordinary frame from raw pixels.
        val px = IntArray(48 * 27) { 0xFF804020.toInt() }
        assertEquals(PixelVerdict.VISIBLE,
            classifyPixelSample(pixelSampleStats(px)))
        val black = IntArray(48 * 27) { 0xFF000000.toInt() }
        assertEquals(PixelVerdict.BLACK,
            classifyPixelSample(pixelSampleStats(black)))
    }

    @Test fun visiblePixelSampleIsDefinitiveProof() {
        val t = provenTracker()
        // Even with the first-frame callback missed after a rebind,
        // non-black pixels + service-owned surface prove picture.
        val t2 = VisibleFrameTracker()
        t2.onMedia("a"); t2.onSurfaceAttached(1920, 1080, 0)
        assertFalse(t2.proof)
        assertTrue(t2.onPixelSample("a", t2.attachSeq,
            stats(60f, 30f, 0.4f, 7), 1_000, 5_000,
            serviceSurfaceAttached = true, blackSustainMs = 8_000))
        assertTrue(t2.proof); assertTrue(t2.pixelProof)
        // Service says it owns no surface: pixels alone do not
        // manufacture proof over the v2.7.1 attach bug.
        val t3 = VisibleFrameTracker()
        t3.onMedia("a"); t3.onSurfaceAttached(1920, 1080, 0)
        t3.onPixelSample("a", t3.attachSeq,
            stats(60f, 30f, 0.4f, 7), 1_000, 5_000,
            serviceSurfaceAttached = false, blackSustainMs = 8_000)
        assertTrue(t3.pixelVisible); assertFalse(t3.proof)
        assertTrue(t.proof)
    }

    @Test fun sustainedBlackVoidsProofDarkSceneDoesNot() {
        val t = provenTracker()
        val epoch = t.attachSeq
        // Dark-but-structured samples never suspect.
        for (i in 0..10) t.onPixelSample("a", epoch,
            stats(9f, 18f, 0.01f, i.toLong()),
            i * 1_000L, i * 1_000L, true, 8_000)
        assertEquals(VisibleSuspect.NONE, t.suspect)
        assertTrue(t.pixelProof)
        // Uniform black: brief fade is fine, sustained voids proof.
        t.onPixelSample("a", epoch, stats(1f, 0f, 0f, 99),
            20_000, 20_000, true, 8_000)
        t.onPixelSample("a", epoch, stats(1f, 0f, 0f, 99),
            24_000, 24_000, true, 8_000)
        assertEquals(VisibleSuspect.NONE, t.suspect)
        assertTrue(t.proof)
        t.onPixelSample("a", epoch, stats(1f, 0f, 0f, 99),
            28_500, 28_500, true, 8_000)
        assertEquals(VisibleSuspect.BLACK, t.suspect)
        assertFalse(t.proof); assertFalse(t.effectiveProof)
        assertTrue(t.posterVisible(28_500))
        // Advancing audio / a late firstFrame must not re-prove.
        t.onTick(29_000, playing = true, posMs = 29_000)
        t.onFirstFrame("a")
        assertFalse(t.proof)
        // Picture returns: suspect clears, pixel proof restored.
        t.onPixelSample("a", epoch, stats(70f, 30f, 0.5f, 5),
            30_000, 30_000, true, 8_000)
        assertEquals(VisibleSuspect.NONE, t.suspect)
        assertTrue(t.pixelProof)
    }

    @Test fun blackWhilePositionStalledDoesNotSuspect() {
        val t = provenTracker()
        val epoch = t.attachSeq
        // Buffering stall: position frozen, black samples restart
        // their baseline instead of declaring a picture failure.
        for (i in 0..12) t.onPixelSample("a", epoch,
            stats(1f, 0f, 0f, 99), i * 1_000L, 5_000, true, 8_000)
        assertEquals(VisibleSuspect.NONE, t.suspect)
    }

    @Test fun frozenSuspectsThenStaticAcceptReArmsOnChange() {
        val t = provenTracker()
        val epoch = t.attachSeq
        for (i in 0..10) t.onPixelSample("a", epoch,
            stats(60f, 30f, 0.4f, 42), i * 1_000L, i * 1_000L,
            true, 8_000)
        assertEquals(VisibleSuspect.FROZEN, t.suspect)
        assertTrue(t.proof) // picture is visible, just frozen
        assertFalse(t.effectiveProof)
        t.acceptStaticFrame(20_000)
        assertEquals(VisibleSuspect.NONE, t.suspect)
        // Same hash keeps playing: never re-suspects.
        for (i in 21..35) t.onPixelSample("a", epoch,
            stats(60f, 30f, 0.4f, 42), i * 1_000L, i * 1_000L,
            true, 8_000)
        assertEquals(VisibleSuspect.NONE, t.suspect)
        // Scene changes, then freezes again: detection re-armed.
        t.onPixelSample("a", epoch, stats(60f, 30f, 0.4f, 43),
            36_000, 36_000, true, 8_000)
        for (i in 37..47) t.onPixelSample("a", epoch,
            stats(60f, 30f, 0.4f, 43), i * 1_000L, i * 1_000L,
            true, 8_000)
        assertEquals(VisibleSuspect.FROZEN, t.suspect)
    }

    @Test fun staleEpochAndUnavailableFallback() {
        val t = provenTracker()
        val oldEpoch = t.attachSeq
        t.onSurfaceLost(5_000)
        t.onSurfaceAttached(1080, 1920, 6_000)
        // Copy requested before rotation lands after: ignored.
        assertFalse(t.onPixelSample("a", oldEpoch,
            stats(60f, 30f, 0.4f, 7), 6_100, 10_000, true, 8_000))
        assertFalse(t.pixelVisible)
        // Three copy errors: unavailable, provisional proof stands,
        // pixel proof honestly false.
        t.onFirstFrame("a")
        repeat(3) { t.onPixelError("a", t.attachSeq) }
        assertTrue(t.pixelUnavailable)
        assertTrue(t.proof); assertFalse(t.pixelProof)
        // A later successful copy clears unavailable.
        t.onPixelSample("a", t.attachSeq,
            stats(60f, 30f, 0.4f, 7), 7_000, 11_000, true, 8_000)
        assertFalse(t.pixelUnavailable); assertTrue(t.pixelProof)
    }

    @Test fun layerDropClearsSuspectAndDemandsReproof() {
        val t = provenTracker()
        val epoch = t.attachSeq
        t.onPixelSample("a", epoch, stats(60f, 30f, 0.4f, 7),
            1_000, 1_000, true, 3_000)
        assertTrue(t.pixelProof)
        // Filter layer blanks it: 3s sustain while layer active.
        for (i in 2..6) t.onPixelSample("a", epoch,
            stats(1f, 0f, 0f, 99), i * 1_000L, i * 1_000L,
            true, 3_000)
        assertEquals(VisibleSuspect.BLACK, t.suspect)
        t.onLayerDropped()
        assertEquals(VisibleSuspect.NONE, t.suspect)
        assertTrue(t.proof) // provisional restored
        assertFalse(t.pixelProof) // must re-prove with pixels
        t.onPixelSample("a", epoch, stats(60f, 30f, 0.4f, 8),
            7_000, 7_000, true, 8_000)
        assertTrue(t.pixelProof)
    }

    @Test fun displayTitleHumanisesRawFilenames() {
        assertEquals("Screen recording · 14 Dec 2026",
            displayTitle("screen-20261214"))
        assertEquals("Screen recording · 14 Dec 2026 · 12:34",
            displayTitle("screen-20261214-123456.mp4"))
        assertEquals("Video · 14 Dec 2026 · 12:34",
            displayTitle("VID_20261214_123456.mp4"))
        assertEquals("Love  •  2015", displayTitle("Love  •  2015"))
        assertEquals("Love", displayTitle("Love"))
        assertEquals("Movie Name 2024",
            displayTitle("Movie.Name.2024.mkv"))
        assertEquals("Video", displayTitle(""))
        assertEquals("Video", displayTitle(null))
    }
}

package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v2.7.3 render-path fallback + repair ladder: SurfaceView went
 *  black (audio+subs advancing) on the Unisoc Redmi A5 through
 *  v2.7.2, so TextureView is the Unisoc default and the ladder
 *  switches paths mid-playback before software/error. */
class RenderRepairTest {

    @Test fun unisocDetectionTokenBased() {
        assertTrue(isUnisocLike("ums9230", "ums9230_1h10", null))
        assertTrue(isUnisocLike(null, null, "Unisoc", "T7250"))
        assertTrue(isUnisocLike("sprd", "sharkl5pro"))
        assertTrue(isUnisocLike("Spreadtrum"))
        assertFalse(isUnisocLike("qcom", "kalama", "Qualcomm"))
        assertFalse(isUnisocLike("mt6789", "MediaTek"))
        assertFalse(isUnisocLike(null, "", "  "))
        // No substring false-positives.
        assertFalse(isUnisocLike("notunisocx", "xt7250x"))
    }

    @Test fun initialPathUnisocTextureOthersSurface() {
        assertEquals(RenderPath.TEXTURE_VIEW,
            initialRenderPath(unisocLike = true, null))
        assertEquals(RenderPath.SURFACE_VIEW,
            initialRenderPath(unisocLike = false, null))
    }

    @Test fun rememberedBlackPathOutranksSocDefault() {
        // Texture went black on this device: start on Surface
        // even on Unisoc, and vice versa.
        assertEquals(RenderPath.SURFACE_VIEW, initialRenderPath(
            unisocLike = true, RenderPath.TEXTURE_VIEW))
        assertEquals(RenderPath.TEXTURE_VIEW, initialRenderPath(
            unisocLike = false, RenderPath.SURFACE_VIEW))
    }

    @Test fun ladderOrderAndDueTimes() {
        fun next(ms: Long, done: Set<RepairStep> = emptySet(),
                 sw: Boolean = false) = nextRepairStep(
            ms, done, sw, Long.MAX_VALUE, null)
        assertNull(next(1_000))
        assertEquals(RepairStep.REBIND, next(2_500))
        assertNull(next(5_999, setOf(RepairStep.REBIND)))
        assertEquals(RepairStep.SWITCH_PATH,
            next(6_000, setOf(RepairStep.REBIND)))
        assertEquals(RepairStep.SOFTWARE, next(11_000,
            setOf(RepairStep.REBIND, RepairStep.SWITCH_PATH)))
        assertEquals(RepairStep.RECREATE, next(23_000, setOf(
            RepairStep.REBIND, RepairStep.SWITCH_PATH,
            RepairStep.SOFTWARE)))
        assertEquals(RepairStep.ERROR, next(30_000, setOf(
            RepairStep.REBIND, RepairStep.SWITCH_PATH,
            RepairStep.SOFTWARE, RepairStep.RECREATE)))
        // Exhausted: nothing left, never loops.
        assertNull(next(120_000, RepairStep.entries.toSet()))
    }

    @Test fun softwareAlreadyActiveIsSkippedNotRepeated() {
        val done = setOf(RepairStep.REBIND, RepairStep.SWITCH_PATH)
        assertNull(nextRepairStep(11_000, done, softwareDone = true,
            Long.MAX_VALUE, null))
        assertEquals(RepairStep.RECREATE, nextRepairStep(
            23_000, done, softwareDone = true, Long.MAX_VALUE, null))
        assertEquals(RepairStep.RECREATE,
            manualRepairStep(done, softwareDone = true))
    }

    @Test fun gracePacesWatchdogAfterManualStep() {
        // Manual switch at t=0: watchdog must not fire software
        // until the switch grace elapsed, even past its due time.
        val done = setOf(RepairStep.REBIND, RepairStep.SWITCH_PATH)
        assertNull(nextRepairStep(20_000, done, false,
            msSinceLastStep = 2_000,
            lastStep = RepairStep.SWITCH_PATH))
        assertEquals(RepairStep.SOFTWARE, nextRepairStep(
            20_000, done, false,
            msSinceLastStep = repairGraceMs(RepairStep.SWITCH_PATH),
            lastStep = RepairStep.SWITCH_PATH))
    }

    @Test fun frozenCapsAtSwitchPath() {
        val done = setOf(RepairStep.REBIND)
        assertEquals(RepairStep.SWITCH_PATH, nextRepairStep(
            6_000, done, false, Long.MAX_VALUE, null,
            frozenOnly = true))
        // Visible-but-frozen never reaches software/error.
        assertNull(nextRepairStep(120_000,
            done + RepairStep.SWITCH_PATH, false,
            Long.MAX_VALUE, null, frozenOnly = true))
    }

    @Test fun manualCyclesInOrderAndExhausts() {
        var done = emptySet<RepairStep>()
        val seen = mutableListOf<RepairStep>()
        while (true) {
            val step = manualRepairStep(done, softwareDone = false)
                ?: break
            seen += step; done = done + step
        }
        assertEquals(REPAIR_LADDER, seen)
        assertNull(manualRepairStep(done, softwareDone = false))
    }

    @Test fun trackerPathSwitchVoidsProofAndPixels() {
        val t = VisibleFrameTracker()
        t.onMedia("a")
        t.onSurfaceAttached(1920, 1080, 0)
        t.onFirstFrame("a")
        t.onPixelSample("a", t.attachSeq,
            PixelSampleStats(60f, 30f, 0.4f, 7),
            1_000, 5_000, true, 8_000)
        assertTrue(t.pixelProof)
        val epoch = t.attachSeq
        t.onRenderPath(RenderPath.TEXTURE_VIEW, 2_000)
        assertEquals(RenderPath.TEXTURE_VIEW, t.renderPath)
        assertFalse(t.attached); assertFalse(t.proof)
        assertFalse(t.pixelProof); assertFalse(t.pixelVisible)
        assertTrue(t.frameEver) // media rendered before
        assertTrue(t.attachSeq > epoch)
        // Stale sample from the old path/epoch is ignored.
        assertFalse(t.onPixelSample("a", epoch,
            PixelSampleStats(60f, 30f, 0.4f, 7),
            2_100, 6_000, true, 8_000))
        // New path attaches + pixels prove again.
        t.onSurfaceAttached(1920, 1080, 2_200)
        t.onPixelSample("a", t.attachSeq,
            PixelSampleStats(60f, 30f, 0.4f, 9),
            2_300, 6_200, true, 8_000)
        assertTrue(t.pixelProof)
        assertEquals(RenderPath.TEXTURE_VIEW,
            t.snapshot(2_300).renderPath)
    }

    @Test fun trackerSamePathRecreateFreshEpoch() {
        val t = VisibleFrameTracker()
        t.onMedia("a")
        t.onRenderPath(RenderPath.TEXTURE_VIEW, 0)
        t.onSurfaceAttached(1920, 1080, 0)
        t.onFirstFrame("a")
        assertTrue(t.proof)
        val epoch = t.attachSeq
        t.onRenderPath(RenderPath.TEXTURE_VIEW, 5_000)
        assertTrue(t.attachSeq > epoch)
        assertFalse(t.proof); assertFalse(t.pixelVisible)
    }

    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return candidates.firstOrNull { it.exists() }
            ?.readText() ?: error("source not found: $name")
    }

    @Test fun texturePathWiringGuards() {
        val pl = source("PlayerActivity.kt")
        // Texture variant inflated (surface_type is ctor-only).
        assertTrue(pl.contains("R.layout.player_view_texture"))
        assertTrue(pl.contains("key(renderPathSnapshot"))
        // Shutter transparent + artwork off: overlays never cover.
        assertTrue(pl.contains("setShutterBackgroundColor"))
        assertTrue(pl.contains("android.graphics.Color.TRANSPARENT"))
        assertTrue(pl.contains("setUseArtwork(false)"))
        // No media-overlay/on-top z-order (black suspect).
        assertFalse(pl.contains("setZOrderMediaOverlay(true)"))
        assertFalse(pl.contains("setZOrderOnTop(true)"))
        // Never overwrite TextureView's single-slot listener:
        // MediaController owns it and forwards the Surface.
        assertFalse(pl.contains(".surfaceTextureListener ="))
        assertFalse(pl.contains("setSurfaceTextureListener"))
        // Both rebind paths clear-then-set (same-view guard).
        assertTrue(pl.contains("p.clearVideoTextureView(tv)"))
        assertTrue(pl.contains("p.setVideoTextureView(tv)"))
        assertTrue(pl.contains("p.clearVideoSurfaceView(sv)"))
        // Texture pixel sampling + screenshot via getBitmap.
        assertTrue(pl.contains("tv.getBitmap(texBmp)"))
        assertTrue(pl.contains("tv.getBitmap(bmpT)"))
        // Manual repair entry points: banner + menu + error card.
        assertTrue(pl.contains("Repair picture"))
        assertTrue(pl.contains("manualRepairPicture()"))
        assertTrue(pl.contains("showRepairBanner"))
        // Diagnostics name path + repair steps.
        assertTrue(pl.contains("\"repair-step\""))
        assertTrue(pl.contains("\"render-path-initial\""))
        val svc = source("PlaybackService.kt")
        assertTrue(svc.contains("override fun setVideoTextureView"))
        assertTrue(svc.contains("override fun clearVideoTextureView"))
        val layout = listOf(
            File("app/src/main/res/layout/player_view_texture.xml"),
            File("src/main/res/layout/player_view_texture.xml"),
            File("../app/src/main/res/layout/player_view_texture.xml"))
            .firstOrNull { it.exists() }?.readText()
            ?: error("texture layout not found")
        assertTrue(layout.contains("surface_type=\"texture_view\""))
    }

    @Test fun errorRecoveryWalksLadderBounded() {
        // Foreground player-error after proof (Blue trial):
        // rebind -> switch path -> software -> recreate, then
        // honest error (null), never an unbounded loop.
        var done = emptySet<RepairStep>()
        val seen = mutableListOf<RepairStep>()
        for (attempt in 0 until 10) {
            val step = errorRecoveryStep(done, false, attempt)
                ?: break
            seen += step; done = done + step
        }
        assertEquals(listOf(RepairStep.REBIND,
            RepairStep.SWITCH_PATH, RepairStep.SOFTWARE,
            RepairStep.RECREATE), seen)
        assertNull(errorRecoveryStep(done, false,
            MAX_ERROR_RECOVERY_ATTEMPTS))
        // Attempts cap wins even if steps remain (e.g. software
        // was taken first for a decoder-format error).
        assertNull(errorRecoveryStep(emptySet(), false,
            MAX_ERROR_RECOVERY_ATTEMPTS))
        // Software already active: skipped, not repeated.
        assertEquals(RepairStep.RECREATE, errorRecoveryStep(
            setOf(RepairStep.REBIND, RepairStep.SWITCH_PATH),
            softwareDone = true, attempts = 2))
    }

    @Test fun errorRecoveryForegroundVideoOnly() {
        assertTrue(shouldAutoRecover(true, true, false))
        assertFalse(shouldAutoRecover(false, true, false))
        assertFalse(shouldAutoRecover(true, false, false))
        assertFalse(shouldAutoRecover(true, true, true))
    }

    @Test fun errorRecoveryWiringGuards() {
        val pl = source("PlayerActivity.kt")
        assertTrue(pl.contains("recoverFromPlayerError(error)"))
        assertTrue(pl.contains("\"player-error-recovery\""))
        assertTrue(pl.contains("\"player-error-final\""))
        assertTrue(pl.contains("error.errorCodeName"))
        // Re-prepare at saved position clears the error state.
        assertTrue(pl.contains("p.prepare()"))
        assertTrue(pl.contains("if (savedPos > 0) p.seekTo(savedPos)"))
        // Prominent, labelled, not only in the overflow menu.
        assertTrue(pl.contains("Reload / repair video"))
        assertTrue(pl.contains("manualRepairPicture()"))
    }
}

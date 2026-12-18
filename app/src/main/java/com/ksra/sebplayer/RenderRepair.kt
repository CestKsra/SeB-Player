package com.ksra.sebplayer

/**
 * Render-path fallback + picture-repair ladder (v2.7.3).
 *
 * Why two render paths: v2.7.2 on Shehab's Redmi A5 (Unisoc,
 * c2.avc.decoder) still showed a BLACK picture with audio and
 * subtitles advancing in landscape for Blue/Love, after the
 * surface-loss fixes. A SurfaceView composites through a separate
 * hole-punched layer whose z-order / media-overlay / shutter /
 * surface-lifecycle handling is OEM-fragile: the decoder can be
 * rendering real frames (firstFrame=true, PixelCopy of the surface
 * itself non-black) while the user sees black. A TextureView
 * composites inside the window through HWUI like every other view,
 * so that whole class of failure cannot happen; it costs one GPU
 * copy and HDR passthrough. Evidence therefore says: on Unisoc /
 * Spreadtrum, start on TextureView; everywhere else keep the
 * cheaper SurfaceView first. Either way the watchdog ladder can
 * switch paths mid-playback, preserving position and subtitles
 * (the player/queue never changes, only the video view).
 *
 * Ladder (auto watchdog and manual "Repair picture" share it):
 *   REBIND      clear+set the same video view (defeats the
 *               MediaController same-view guard), shutter forced
 *               transparent
 *   SWITCH_PATH SurfaceView <-> TextureView (fresh PlayerView)
 *   SOFTWARE    software-decoder rebuild in the service
 *   RECREATE    fresh PlayerView on the current path + seek to
 *               the same position (new surface, decoder nudged)
 *   ERROR       honest error card, playback paused
 *
 * Pure + unit-tested; PlayerActivity owns views/timing/prefs.
 */
enum class RenderPath(val label: String, val diag: String) {
    SURFACE_VIEW("SurfaceView", "surface"),
    TEXTURE_VIEW("TextureView", "texture");

    fun other(): RenderPath =
        if (this == SURFACE_VIEW) TEXTURE_VIEW else SURFACE_VIEW

    companion object {
        fun fromDiag(s: String?): RenderPath? =
            entries.firstOrNull { it.diag == s }
    }
}

enum class RepairStep(val plain: String) {
    REBIND("Reconnecting the picture…"),
    SWITCH_PATH("Switching how the picture is drawn…"),
    SOFTWARE("Trying the software decoder…"),
    RECREATE("Rebuilding the picture…"),
    ERROR("Picture could not be repaired")
}

/**
 * Unisoc/Spreadtrum detection from Build fields. Token-based so a
 * random substring in a fingerprint cannot false-positive: fields
 * are split on non-alphanumerics and matched whole. Known SoC
 * tokens cover the T606/T612/T616/T618/T700/T7250 family and the
 * UMS9230/UMS512 platform names Redmi/Realme report as board or
 * hardware on some ROMs where socManufacturer is blank.
 */
fun isUnisocLike(vararg buildFields: String?): Boolean {
    val tokens = buildFields.filterNotNull()
        .flatMap { it.lowercase().split(Regex("[^a-z0-9]+")) }
        .filter { it.isNotBlank() }.toSet()
    val markers = setOf(
        "unisoc", "spreadtrum", "sprd",
        "ums9230", "ums512", "ums312",
        "t7250", "t606", "t612", "t616", "t618",
        "t700", "t760", "t770", "t820")
    return tokens.any { it in markers }
}

/**
 * First render path for a fresh player screen.
 *
 * [rememberedBlackPath] is the path that last sustained-black on
 * THIS device (persisted; cleared when that path later proves a
 * picture). It outranks the SoC default in both directions: a
 * device where TextureView went black starts on SurfaceView even
 * if it is Unisoc, and vice versa. With no memory, Unisoc starts
 * on TextureView (the v2.7.2 evidence) and everything else on
 * SurfaceView (cheaper, HDR passthrough).
 */
fun initialRenderPath(unisocLike: Boolean,
                      rememberedBlackPath: RenderPath?): RenderPath =
    rememberedBlackPath?.other()
        ?: if (unisocLike) RenderPath.TEXTURE_VIEW
           else RenderPath.SURFACE_VIEW

/** How long a step gets to prove a picture before the next one. */
fun repairGraceMs(step: RepairStep): Long = when (step) {
    RepairStep.REBIND -> 3_500L
    RepairStep.SWITCH_PATH -> 5_000L
    RepairStep.SOFTWARE -> 12_000L
    RepairStep.RECREATE -> 7_000L
    RepairStep.ERROR -> 0L
}

/** Earliest no-proof time each step may fire (watchdog pacing). */
fun repairDueMs(step: RepairStep): Long = when (step) {
    RepairStep.REBIND -> 2_500L
    RepairStep.SWITCH_PATH -> 6_000L
    RepairStep.SOFTWARE -> 11_000L
    RepairStep.RECREATE -> 23_000L
    RepairStep.ERROR -> 30_000L
}

val REPAIR_LADDER: List<RepairStep> = listOf(
    RepairStep.REBIND, RepairStep.SWITCH_PATH,
    RepairStep.SOFTWARE, RepairStep.RECREATE, RepairStep.ERROR)

/**
 * Next watchdog step, or null to keep waiting.
 *
 * [done] steps already tried for this media/no-proof episode;
 * [softwareDone] means the software decoder is already active
 * (proactive start / decoder error), so SOFTWARE is skipped, not
 * repeated. A step only fires when BOTH its due time has passed
 * and the previous step's grace has elapsed — a manual step taken
 * early therefore cannot be instantly overrun by the watchdog.
 * [frozenOnly] caps the ladder at SWITCH_PATH: a visible but
 * frozen picture never reaches software/error on identity alone.
 */
fun nextRepairStep(noProofMs: Long, done: Set<RepairStep>,
                   softwareDone: Boolean,
                   msSinceLastStep: Long, lastStep: RepairStep?,
                   frozenOnly: Boolean = false): RepairStep? {
    if (lastStep != null &&
        msSinceLastStep < repairGraceMs(lastStep)) return null
    for (step in REPAIR_LADDER) {
        if (step in done) continue
        if (step == RepairStep.SOFTWARE && softwareDone) continue
        if (frozenOnly && step.ordinal >
            RepairStep.SWITCH_PATH.ordinal) return null
        return if (noProofMs >= repairDueMs(step)) step else null
    }
    return null
}

/**
 * Next step for a manual "Repair picture" tap: immediate, no due
 * times, same order, same skips. Null = ladder exhausted (the
 * caller shows the honest result instead of looping).
 */
fun manualRepairStep(done: Set<RepairStep>,
                     softwareDone: Boolean): RepairStep? =
    REPAIR_LADDER.firstOrNull { step ->
        step !in done &&
            !(step == RepairStep.SOFTWARE && softwareDone)
    }

/** Bounded auto-recovery for a foreground player-error (v2.7.3
 *  trial: Blue proof=true 1640x720, player-error ~2.7s later,
 *  surface destroyed, black — the old code showed the error card
 *  immediately unless it was a first decoder error). Recovery
 *  walks the same ladder as Repair picture (rebind+re-prepare ->
 *  switch SurfaceView<->TextureView -> software decoder ->
 *  recreate view), at most [MAX_ERROR_RECOVERY_ATTEMPTS] steps
 *  per media episode; only then is the honest error shown. */
const val MAX_ERROR_RECOVERY_ATTEMPTS = 4

fun errorRecoveryStep(done: Set<RepairStep>, softwareDone: Boolean,
                      attempts: Int): RepairStep? {
    if (attempts >= MAX_ERROR_RECOVERY_ATTEMPTS) return null
    val step = manualRepairStep(done, softwareDone)
    return if (step == RepairStep.ERROR) null else step
}

/** Foreground + a video picture at stake = auto-recover. In the
 *  background there is no surface to rebuild (audio path keeps
 *  the old decoder-fallback/error behaviour); a known audio-only
 *  item has no picture ladder to walk. */
fun shouldAutoRecover(foreground: Boolean, hasVideo: Boolean,
                      knownAudioOnly: Boolean): Boolean =
    foreground && hasVideo && !knownAudioOnly

package com.ksra.sebplayer

/**
 * Pure aspect sizing for the video surface container.
 * mode: 0 Fit (letterbox, whole picture), 1 Fill (crop, no bars),
 * 2 Stretch (distort to screen, explicit only).
 * Returns (width, height) in the same unit as the inputs.
 * The container is sized by this math and the inner view fills it
 * exactly — letting PlayerView also apply its own aspect logic on
 * top squeezed portrait playback (v2.5.3 glitch).
 */
object AspectMath {
    fun size(mode: Int, maxW: Float, maxH: Float,
             videoAspect: Float): Pair<Float, Float> {
        if (maxW <= 0f || maxH <= 0f) return maxW to maxH
        if (mode == 2 || videoAspect <= 0f || !videoAspect.isFinite())
            return maxW to maxH
        // code169 (Instinct review): clamp a bogus-metadata
        // aspect (e.g. 0.02) so requiredSize can never explode
        // to 720x36000dp and ANR the player measure pass.
        val a = videoAspect.coerceIn(0.2f, 5f)
        val fitW = minOf(maxW, maxH * a)
        var w = if (mode == 1) maxOf(maxW, maxH * a) else fitW
        var h = w / a
        // code171: the old 3x cap clamped width ALONE. Portrait
        // crop of a 1.85 film needs w=4.2*maxW; clamping to 3x
        // while h stayed full broke the container aspect and
        // the picture stretched tall instead of cropping.
        // Cap proportionally (8x) so aspect is never distorted.
        val scale = minOf(1f, (maxW * 8f) / w, (maxH * 8f) / h)
        w *= scale; h *= scale
        return w to h
    }

    /**
     * code176: TextureView cover transform scales. Diagnostics
     * prove the TextureView itself stays screen-size (720x1640)
     * despite requiredSize on the Compose container, so the
     * buffer was stretched to the portrait view instead of
     * cropped like VLC. FILL makes the frame full-view, then
     * this transform scales the buffer uniformly (cover):
     * one axis stays 1, the other grows, sides/top crop with
     * true proportions. Self-correcting: if the view already
     * has the video aspect, both scales are 1.
     */
    fun coverScales(viewW: Float, viewH: Float,
                    videoAspect: Float): Pair<Float, Float> {
        if (viewW <= 0f || viewH <= 0f || videoAspect <= 0f ||
            !videoAspect.isFinite()) return 1f to 1f
        val a = videoAspect.coerceIn(0.2f, 5f)
        val dispW = maxOf(viewW, viewH * a)
        val dispH = dispW / a
        return (dispW / viewW) to (dispH / viewH)
    }

    /** Video aspect from format size, pixel ratio and rotation. */
    fun videoAspect(width: Int, height: Int, pixelRatio: Float,
                    rotationDegrees: Int): Float {
        if (width <= 0 || height <= 0) return 0f
        var a = width.toFloat() *
            (if (pixelRatio > 0f) pixelRatio else 1f) / height
        if (rotationDegrees == 90 || rotationDegrees == 270) a = 1f / a
        return a
    }
}

/**
 * code176: ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE (2008) on a
 * timeline seek (Blue): the container index/cues map that time
 * to a byte offset past EOF (truncated file or bad cue table),
 * so re-preparing at the SAME position errors forever. Step
 * back progressively; lastGood is the floor once backoff passes
 * it. Pure + tested.
 */
object SeekRecovery {
    // code177: attempt 0 retries the SAME target (player is
    // CLOSEST_SYNC, so this probes the index around it);
    // then step back 30s/120s/600s, floored at lastGood.
    fun backoffTarget(posMs: Long, attempt: Int,
                      lastGoodMs: Long): Long {
        val back = when (attempt) {
            0 -> 0L
            1 -> 30_000L
            2 -> 120_000L
            else -> 600_000L
        }
        var target = (posMs - back).coerceAtLeast(0L)
        if (lastGoodMs in 0 until posMs && attempt >= 3)
            target = minOf(target, lastGoodMs)
        return target
    }
    // Still 2008 at (or before) the last position that
    // actually played, or attempts exhausted: the file is
    // truncated/corrupt — stop instead of looping.
    fun isTerminal(posMs: Long, attempt: Int,
                   lastGoodMs: Long): Boolean =
        attempt >= 4 ||
            (attempt >= 1 && lastGoodMs > 0 &&
                posMs <= lastGoodMs + 1_000L)
}

package com.ksra.sebplayer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * ONE owner for every animation in the app.
 *
 * Durations are derived from the same [SebMetrics] factor as every
 * size, but time is not space: the multiplier is
 * (0.88 + 0.12 * factor), so a 480dp phone animates 4% slower than
 * a 360dp one instead of 33% slower. That keeps the motion feeling
 * identical without making the big phone sluggish.
 *
 * Nothing else in the app may write a tween/slide/fade of its own:
 * ask this object. One table, one place, one review point.
 */
@Immutable
data class SebMotion(
    val factor: Float,
    /** Reduced motion: every duration becomes 0 and every slide
     *  collapses to a fade. Pass the app's own setting here. */
    val enabled: Boolean = true,
) {
    private val mult: Float = 0.88f + 0.12f * factor

    private fun d(base: Int): Int =
        if (!enabled) 0 else (base * mult).toInt().coerceAtLeast(1)

    // ---- durations (ms) ----
    val instant: Int get() = d(90)
    val fast: Int get() = d(140)
    val chipMs: Int get() = d(180)
    val normal: Int get() = d(220)
    val backMs: Int get() = d(260)
    val pageMs: Int get() = d(240)
    val sheetMs: Int get() = d(260)
    val detailMs: Int get() = d(300)
    val staggerMs: Int get() = d(24)
    val progressMs: Int get() = d(420)
    val loaderMs: Int get() = d(900)

    // ---- easings ----
    val standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val decelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val accelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    val springSoft: SpringSpec<Float> =
        spring(dampingRatio = 0.92f, stiffness = 520f)

    /** Default spec for anything that moves a float/dp. */
    fun spec(ms: Int): FiniteAnimationSpec<Float> =
        tween(ms, easing = standard)

    // ---- page transitions ----
    /** Home -> mode, users -> user, anything that goes deeper. */
    fun forward(): androidx.compose.animation.ContentTransform {
        if (!enabled) return fadeIn(tween(instant)).togetherWith(
            fadeOut(tween(instant)))
        val enter: EnterTransition =
            slideInHorizontally(tween<IntOffset>(pageMs,
                easing = decelerate)) { it / 4 } +
                fadeIn(tween<Float>(normal, easing = standard))
        val exit: ExitTransition =
            slideOutHorizontally(tween<IntOffset>(backMs,
                easing = decelerate)) { -it / 8 } +
                fadeOut(tween<Float>(fast, easing = standard))
        return enter.togetherWith(exit)
    }

    /** Back: the exact mirror, and slightly quicker. */
    fun backward(): androidx.compose.animation.ContentTransform {
        if (!enabled) return fadeIn(tween(instant)).togetherWith(
            fadeOut(tween(instant)))
        val enter: EnterTransition =
            slideInHorizontally(tween<IntOffset>(backMs,
                easing = decelerate)) { -it / 8 } +
                fadeIn(tween<Float>(fast, easing = standard))
        val exit: ExitTransition =
            slideOutHorizontally(tween<IntOffset>(pageMs,
                easing = accelerate)) { it / 4 } +
                fadeOut(tween<Float>(normal, easing = standard))
        return enter.togetherWith(exit)
    }

    /** Item detail (a sheet or a pushed page): rises from below. */
    fun detail(): androidx.compose.animation.ContentTransform {
        if (!enabled) return fadeIn(tween(instant)).togetherWith(
            fadeOut(tween(instant)))
        val enter: EnterTransition =
            slideInVertically(tween<IntOffset>(detailMs,
                easing = decelerate)) { it / 6 } +
                fadeIn(tween<Float>(normal, easing = standard))
        val exit: ExitTransition =
            slideOutVertically(tween<IntOffset>(backMs,
                easing = accelerate)) { it / 8 } +
                fadeOut(tween<Float>(fast, easing = standard))
        return enter.togetherWith(exit)
    }

    /** Chip / mode switch inside the same level. */
    fun chipSwitch(): androidx.compose.animation.ContentTransform {
        if (!enabled) return fadeIn(tween(instant)).togetherWith(
            fadeOut(tween(instant)))
        val enter: EnterTransition =
            fadeIn(tween<Float>(chipMs, easing = standard)) +
                slideInHorizontally(tween<IntOffset>(chipMs,
                    easing = decelerate)) { it / 14 }
        val exit: ExitTransition =
            fadeOut(tween<Float>(chipMs, easing = standard)) +
                slideOutHorizontally(tween<IntOffset>(chipMs,
                    easing = accelerate)) { -it / 14 }
        return enter.togetherWith(exit)
    }
}

@Composable
fun rememberSebMotion(enabled: Boolean = Settings.animations): SebMotion {
    val m = rememberSebMetrics()
    return remember(m.f, enabled) { SebMotion(m.f, enabled) }
}

/**
 * Press feedback: the element dips to 0.97 and comes back.
 * Used by every card, row and bubble, so the whole app feels the
 * same under the finger.
 */
@Composable
fun Modifier.sebPress(motion: SebMotion, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(
        targetValue = if (pressed && motion.enabled) 0.96f else 1f,
        animationSpec = motion.springSoft, label = "sebPress")
    // graphicsLayer: draw-phase only, no relayout/recomposition cascade.
    return this.graphicsLayer { scaleX = s; scaleY = s }.clickable(
        interactionSource = source, indication = null, onClick = onClick)
}

/**
 * List items appearing: fade + 6dp rise, staggered 40ms apart.
 * One helper so every list in the app enters the same way.
 */
@Composable
fun SebStagger(index: Int, motion: SebMotion,
               content: @Composable () -> Unit) {
    var shown by remember(motion.enabled) {
        mutableStateOf(!motion.enabled) }
    LaunchedEffect(Unit) {
        if (!motion.enabled) return@LaunchedEffect
        delay((index.coerceIn(0, 4) * motion.staggerMs).toLong())
        shown = true
    }
    AnimatedVisibility(
        visible = shown,
        enter = fadeIn(tween<Float>(motion.normal,
            easing = motion.standard)) +
            slideInVertically(tween<IntOffset>(motion.normal,
                easing = motion.decelerate)) { it / 6 },
        exit = fadeOut(tween<Float>(motion.fast,
            easing = motion.standard))) { content() }
}

/** A progress bar that fills instead of jumping. */
@Composable
fun SebProgressAnimated(fraction: Float, m: SebMetrics,
                        motion: SebMotion,
                        modifier: Modifier = Modifier) {
    val v by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = motion.spec(motion.progressMs),
        label = "sebProgress")
    SebProgress(v, m, modifier)
}

/**
 * The S loader, kept exactly as the app draws it (SebLoading).
 * This owns only WHEN it appears and how it leaves: fade + a 0.94
 * scale, never a hard cut.
 */
@Composable
fun SebLoader(visible: Boolean, motion: SebMotion,
              size: Dp = 28.dp) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween<Float>(motion.fast,
            easing = motion.standard)) +
            androidx.compose.animation.scaleIn(
                tween<Float>(motion.normal, easing = motion.decelerate),
                initialScale = 0.94f),
        exit = fadeOut(tween<Float>(motion.fast,
            easing = motion.standard))) {
        SebLoading(size = size)
    }
}

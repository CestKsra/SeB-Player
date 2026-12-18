package com.ksra.sebplayer

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier

/**
 * ONE set of transitions for the whole app, read from SebMotion.
 *
 * The player used to keep its own hardcoded durations while every
 * other screen used the motion set, so controls faded on one clock
 * and pages moved on another. This file is the only place a
 * transition is written from now on.
 */
object SebAnim {

    /** Controls appear: quick fade, tiny rise. */
    fun controlsEnter(motion: SebMotion): EnterTransition =
        fadeIn(tween(motion.fast, easing = motion.standard)) +
            slideInVertically(
                animationSpec = tween(
                    motion.fast, easing = motion.decelerate),
                initialOffsetY = { it / 12 })

    /** Controls leave: faster than they arrived. */
    fun controlsExit(motion: SebMotion): ExitTransition =
        fadeOut(tween(motion.instant, easing = motion.accelerate)) +
            slideOutVertically(
                animationSpec = tween(
                    motion.instant, easing = motion.accelerate),
                targetOffsetY = { it / 16 })

    /** Sheets: the same pair every sheet uses. */
    fun sheetEnter(motion: SebMotion): EnterTransition =
        slideInVertically(
            animationSpec = tween(
                motion.sheetMs, easing = motion.decelerate),
            initialOffsetY = { it }) +
            fadeIn(tween(motion.fast, easing = motion.standard))

    fun sheetExit(motion: SebMotion): ExitTransition =
        slideOutVertically(
            animationSpec = tween(
                motion.sheetMs, easing = motion.accelerate),
            targetOffsetY = { it }) +
            fadeOut(tween(motion.fast, easing = motion.accelerate))

    /** Press feedback: delegates to the one press helper. */
    @Composable
    fun Modifier.press(motion: SebMotion, onClick: () -> Unit): Modifier =
        this.sebPress(motion, onClick)

    /** Staggered entry for the nth row; timing from SebMotion. */
    @Composable
    fun stagger(index: Int, motion: SebMotion,
                content: @Composable () -> Unit) {
        SebStagger(index, motion) { content() }
    }

    /** One-shot pulses (ripple, chip pop). */
    fun pulse(motion: SebMotion): FiniteAnimationSpec<Float> =
        tween(motion.normal, easing = motion.standard)
}

/**
 * A pulse that fires once per [tick], with ONE Animatable that is
 * never re-allocated.
 *
 * The old pattern was remember(tick) { Animatable(0f) }, which
 * creates a new object and a new coroutine on every tick — GC churn
 * on exactly the phones that cannot afford it.
 */
@Composable
fun rememberTickAnim(
    tick: Int,
    durationMs: Int,
    motion: SebMotion,
): Animatable<Float, androidx.compose.animation.core.AnimationVector1D> {
    val anim = remember { Animatable(0f) }
    LaunchedEffect(tick) {
        if (tick == 0) return@LaunchedEffect
        anim.snapTo(0f)
        anim.animateTo(1f, tween(durationMs, easing = motion.standard))
    }
    return anim
}

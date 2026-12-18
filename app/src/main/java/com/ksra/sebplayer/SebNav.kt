package com.ksra.sebplayer

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow

/** Every destination in the approved UI. */
sealed interface SebRoute {
    data object Home : SebRoute
    data class Mode(val mode: SebMode) : SebRoute
    data object Search : SebRoute
    data object Settings : SebRoute
    data object Users : SebRoute
    data class User(val id: String) : SebRoute
}

/**
 * One stack, one direction flag. push = deeper, pop = back,
 * replace = same level (chips). The direction is what the
 * transition reads, so "back" always animates like back.
 */
class SebNavigator(start: SebRoute) {
    var stack by mutableStateOf(listOf(start))
        private set
    var direction by mutableStateOf(1)   // +1 forward, -1 back
        private set

    val current: SebRoute get() = stack.last()
    val depth: Int get() = stack.size

    fun push(route: SebRoute) {
        direction = 1
        stack = stack + route
    }

    fun pop(): Boolean {
        if (stack.size <= 1) return false
        direction = -1
        stack = stack.dropLast(1)
        return true
    }

    /** Chips: same level, forward feel, no history growth. */
    fun replace(route: SebRoute) {
        direction = 1
        stack = stack.dropLast(1) + route
    }

    fun home() {
        direction = -1
        stack = listOf(stack.first())
    }
}

/**
 * Shared-element origin.
 *
 * Compose's SharedTransitionLayout needs 1.7; this gives the same
 * result on any version: the card records its own rect, the detail
 * screen grows out of that exact rect and shrinks back into it.
 */
object SebShared {
    var fromRect by mutableStateOf<Rect?>(null)
        private set
    var key by mutableStateOf<String?>(null)
        private set

    fun capture(id: String, rect: Rect) {
        key = id
        fromRect = rect
    }

    fun clear() {
        key = null
        fromRect = null
    }
}

/** Put on a card: remembers where the card is, right now. */
fun Modifier.sebSharedSource(id: String): Modifier =
    this.onGloballyPositioned { coords ->
        SebShared.capture(id, coords.boundsInWindow())
    }

/**
 * Put on the detail screen: starts at the card's rect and grows to
 * full screen. A tap on a row without a recorded rect simply fades
 * in, so nothing ever jumps.
 */
@Composable
fun SebSharedTarget(motion: SebMotion,
                    content: @Composable () -> Unit) {
    val origin = SebShared.fromRect
    var p by remember { mutableFloatStateOf(if (origin == null) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (origin != null && motion.enabled) {
            animate(0f, 1f,
                animationSpec = tween(motion.detailMs,
                    easing = motion.decelerate)) { v, _ -> p = v }
        } else p = 1f
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val o = origin
        val s0 = if (o == null || w <= 0f) 1f
        else (o.width / w).coerceIn(0.18f, 1f)
        val h0 = if (o == null || h <= 0f) 1f
        else (o.height / h).coerceIn(0.10f, 1f)
        Box(Modifier.fillMaxSize().graphicsLayer {
            val grow = p
            scaleX = s0 + (1f - s0) * grow
            scaleY = h0 + (1f - h0) * grow
            if (o != null) {
                translationX = (o.center.x - w / 2f) * (1f - grow)
                translationY = (o.center.y - h / 2f) * (1f - grow)
            }
            alpha = 0.25f + 0.75f * grow
        }) { content() }
    }
}

/**
 * The host: renders the current route with the transition the
 * navigator asked for. Back is wired to the system gesture/button.
 */
@Composable
fun SebNavHost(
    nav: SebNavigator,
    motion: SebMotion,
    content: @Composable (SebRoute) -> Unit,
) {
    BackHandler(enabled = nav.depth > 1) { nav.pop() }
    AnimatedContent(
        targetState = nav.current,
        transitionSpec = {
            if (nav.direction >= 0) motion.forward() else motion.backward()
        },
        label = "sebNav") { route ->
        content(route)
    }
}

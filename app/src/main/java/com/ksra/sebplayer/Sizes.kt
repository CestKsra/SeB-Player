package com.ksra.sebplayer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.max

/**
 * ONE sizing scale, computed from the screen width.
 *
 * Every dimension in a screen comes from here: type, spacing, radii,
 * poster and row heights, touch targets, icon sizes. The base is a
 * 360dp-wide phone (Shehab's 720x1640 at density 2.0). A wider phone
 * scales up by the same factor, so a layout keeps its PROPORTIONS
 * instead of being "a bit bigger" on one device and "a bit smaller"
 * on another.
 *
 * The factor is clamped: below 0.85 the type stops being readable,
 * above 1.35 a phone starts looking like a stretched tablet.
 *
 * Sizes are exact, not approximate: [dp] and [sp] multiply the base
 * value by the same factor, and the base values are the ones listed
 * in the size table in the explanation document, so the table and
 * the code cannot drift apart.
 */
object UiScale {

    /** Reference width in dp: 720 px at density 2.0. */
    const val BASE_WIDTH_DP = 360f
    const val MIN_FACTOR = 0.85f
    const val MAX_FACTOR = 1.35f

    /** The one number every dimension is derived from. */
    fun factor(screenWidthDp: Int): Float =
        (screenWidthDp / BASE_WIDTH_DP)
            .coerceIn(MIN_FACTOR, MAX_FACTOR)

    /** Factor for the current window. */
    @Composable
    fun currentFactor(): Float {
        val w = LocalConfiguration.current.screenWidthDp
        return remember(w) { factor(w) }
    }
}

/** Every measurement a screen needs, all derived from one factor. */
@Immutable
data class SebSizes(val factor: Float) {

    fun dp(base: Float): Dp = (base * factor).dp
    fun sp(base: Float): TextUnit = (base * factor).sp

    // ---- type (base sp at 360dp) ----
    val display: TextUnit get() = sp(28f)
    val title: TextUnit get() = sp(22f)
    val section: TextUnit get() = sp(16f)
    val rowName: TextUnit get() = sp(15f)
    val body: TextUnit get() = sp(14f)
    val label: TextUnit get() = sp(13f)
    val caption: TextUnit get() = sp(12f)
    val micro: TextUnit get() = sp(11f)

    // ---- spacing (base dp at 360dp) ----
    val xs: Dp get() = dp(4f)
    val s: Dp get() = dp(8f)
    val m: Dp get() = dp(12f)
    val l: Dp get() = dp(16f)
    val xl: Dp get() = dp(24f)
    val gutter: Dp get() = dp(16f)

    // ---- radii ----
    val rSmall: Dp get() = dp(12f)
    val rMedium: Dp get() = dp(16f)
    val rLarge: Dp get() = dp(20f)
    val rXl: Dp get() = dp(24f)

    // ---- touch + icons ----
    /** Never below the 48dp accessibility floor, even at factor 0.85. */
    val touch: Dp get() = max(48f, 48f * factor).dp
    val icon: Dp get() = dp(22f)
    val iconSmall: Dp get() = dp(17f)

    // ---- media ----
    val posterW: Dp get() = dp(112f)
    val posterH: Dp get() = dp(168f)          // 2:3
    val rowHeight: Dp get() = dp(212f)        // poster + title block
    val heroHeight: Dp get() = dp(196f)
    val thumbW: Dp get() = dp(168f)
    val thumbH: Dp get() = dp(94f)            // 16:9

    // ---- controls ----
    val buttonHeight: Dp get() = max(48f, 50f * factor).dp
    val chipHeight: Dp get() = max(40f, 40f * factor).dp
    val hairline: Dp get() = 1.dp             // a hairline is a hairline
}

/** The scale for the current window, cheap to call in any screen. */
@Composable
fun rememberSebSizes(): SebSizes =
    SebSizes(UiScale.currentFactor())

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
 * ONE scale for the whole UI, derived from the screen width.
 *
 * factor = clamp(width / 360dp, 0.85, 1.35)
 *
 * Every dimension on every screen comes from [SebMetrics]: type,
 * spacing, radii, card heights, row heights, touch targets. No
 * component may hardcode a dp or an sp — that is the rule that
 * keeps two phones looking like the same app instead of "a bit
 * bigger" and "a bit smaller".
 *
 * Colours are NOT defined here: the app already owns them
 * (Bg / Card / TextMain / TextMuted / Amber / GoldBorder, all
 * following Settings.accentArgb). This file only measures.
 */
object SebScale {
    const val BASE_WIDTH_DP = 360f
    const val MIN_FACTOR = 0.85f
    const val MAX_FACTOR = 1.35f

    fun factor(screenWidthDp: Int): Float =
        (screenWidthDp / BASE_WIDTH_DP).coerceIn(MIN_FACTOR, MAX_FACTOR)
}

@Immutable
data class SebMetrics(val f: Float) {

    fun dp(base: Float): Dp = (base * f).dp
    fun sp(base: Float): TextUnit = (base * f).sp

    /** Never below the 48dp accessibility floor. */
    fun touchDp(): Dp = max(48f, 48f * f).dp

    // ---- type ----
    val wordmark: TextUnit get() = sp(24f)
    val display: TextUnit get() = sp(32f)
    val title: TextUnit get() = sp(22f)
    val cardTitle: TextUnit get() = sp(20f)
    val section: TextUnit get() = sp(16f)
    val body: TextUnit get() = sp(14f)
    val label: TextUnit get() = sp(13f)
    val caption: TextUnit get() = sp(12f)
    val micro: TextUnit get() = sp(11f)
    /** LetterSpacing for the small ALL-CAPS section labels. */
    val kicker: TextUnit get() = sp(1.4f)

    // ---- spacing ----
    val xs: Dp get() = dp(4f)
    val s: Dp get() = dp(8f)
    val m: Dp get() = dp(16f)
    val l: Dp get() = dp(24f)

    // ---- radii (app-wide shape setting scales every one) ----
    val rS: Dp get() = dp(12f * Settings.shapeFactor)
    val rM: Dp get() = dp(16f * Settings.shapeFactor)
    val rL: Dp get() = dp(20f * Settings.shapeFactor)
    val rXl: Dp get() = dp(24f * Settings.shapeFactor)

    // ---- controls ----
    val touch: Dp get() = touchDp()
    val chipH: Dp get() = max(36f, 36f * f).dp
    val buttonH: Dp get() = max(48f, 48f * f).dp
    val barH: Dp get() = dp(3f)
    val hairline: Dp get() = 1.dp

    // ---- blocks ----
    val continueH: Dp get() = dp(236f)
    val filmsH: Dp get() = dp(172f) // was 123: title+tile+padding overflowed
    val smallH: Dp get() = dp(175f)
    val heroH: Dp get() = dp(280f)
    val rowH: Dp get() = dp(72f)
    val rowThumb: Dp get() = dp(44f)
    val infoW: Dp get() = dp(120f)

    // ---- derived from width, never from a table ----
    /** Width of one of the four poster tiles in the Films card. */
    fun tileW(contentW: Dp): Dp =
        (contentW - s * 3) / 4

    /** Poster ratio 1 : 1.4 (close to 2:3, taller than square). */
    fun tileH(contentW: Dp): Dp = tileW(contentW) * 1.4f

    /** Width of one of three equal cards (small cards, Up next). */
    fun thirdW(contentW: Dp): Dp = (contentW - m * 2) / 3

    /** One card of the 2 x 2 mode grid on the approved home. */
    fun modeW(contentW: Dp): Dp = (contentW - m) / 2

    /** Mode card height follows its own width, never a fixed dp. */
    fun modeH(cellW: Dp): Dp = cellW * 0.86f

    /** 16:9 for a video thumb. */
    fun thumbH(w: Dp): Dp = w * 0.5625f
}

/**
 * HOME metrics, taken from the approved screen (mode_picker.png), which was
 * rendered at 720 px for a 360 dp screen: every value below is the approved
 * dp at 360, multiplied by the SAME width factor as [SebMetrics]. So at
 * 360 dp the home equals the mockup exactly, and at any other width it
 * scales with one factor like everything else. Corner radii
 * additionally multiply by Settings.shapeFactor, so the
 * Sharp/Rounded/Soft pick reshapes Home too.
 */
@Immutable
data class SebHomeMetrics(val f: Float) {
    fun dp(base: Float): Dp = (base * f).dp
    fun sp(base: Float): TextUnit = (base * f).sp

    // header
    val wordmark: TextUnit get() = sp(20f)
    val avatar: Dp get() = dp(30f)
    // eyebrow / kicker
    val eyebrow: TextUnit get() = sp(9.5f)
    val eyebrowTracking: TextUnit get() = sp(1.75f)
    // Continue card
    val continueH: Dp get() = dp(226f)
    val continueR: Dp get() = dp(11f * Settings.shapeFactor)
    val continueTitle: TextUnit get() = sp(17f)
    val continueMeta: TextUnit get() = sp(10.5f)
    val playCircle: Dp get() = dp(52f)
    val barH: Dp get() = dp(3.5f)
    // mode grid
    val gridGap: Dp get() = dp(9f)
    val cardH: Dp get() = dp(150f)
    val cardR: Dp get() = dp(11f * Settings.shapeFactor)
    val cardPadH: Dp get() = dp(14f)
    val cardPadV: Dp get() = dp(13f)
    val cardInnerGap: Dp get() = dp(15f)
    val icon: Dp get() = dp(28f)
    val modeName: TextUnit get() = sp(15f)
    val modeCount: TextUnit get() = sp(10f)
    // ---- bento home (06-home.png) ----
    // The approved home is five modes: a Films hero and four tiles.
    // Every value below is the approved dp at 360, scaled by the same
    // width factor as the rest of the app.
    /** Header: the app mark, the name beside it, the settings action. */
    val mark: Dp get() = dp(32f)
    val markR: Dp get() = dp(10f * Settings.shapeFactor)
    val name: TextUnit get() = sp(22f)
    val headAction: Dp get() = dp(48f)
    val headIcon: Dp get() = dp(22f)
    /** The one line under the header. */
    val strap: TextUnit get() = sp(13f)
    /** Films hero: 328 x 164 at 360, radius 16. */
    val heroH: Dp get() = dp(164f)
    val heroR: Dp get() = dp(16f * Settings.shapeFactor)
    val heroPad: Dp get() = dp(16f)
    val heroTitle: TextUnit get() = sp(24f)
    val heroMeta: TextUnit get() = sp(13f)
    val heroCircle: Dp get() = dp(44f)
    val heroIcon: Dp get() = dp(22f)
    /** The four tiles: 158 x 158, 12 apart. */
    val tileGap: Dp get() = dp(12f)
    val tileR: Dp get() = dp(16f * Settings.shapeFactor)
    val tileTitle: TextUnit get() = sp(17f)
    val tileCount: TextUnit get() = sp(12f)
    val footNote: TextUnit get() = sp(12f)
    /** The Films rail: poster width, its corner, its title. */
    val railW: Dp get() = dp(112f)
    val railR: Dp get() = dp(12f * Settings.shapeFactor)
    val railTitle: TextUnit get() = sp(13f)
    // footer
    val footer: TextUnit get() = sp(10f)
    val pillH: Dp get() = dp(30f)
    val pillR: Dp get() = dp(7f * Settings.shapeFactor)
    val pillPad: Dp get() = dp(3f)
    val pillFont: TextUnit get() = sp(10.5f)
}

@Composable
fun rememberSebHomeMetrics(): SebHomeMetrics {
    val w = LocalConfiguration.current.screenWidthDp
    return remember(w) { SebHomeMetrics(SebScale.factor(w)) }
}

@Composable
fun rememberSebMetrics(): SebMetrics {
    val w = LocalConfiguration.current.screenWidthDp
    return remember(w) { SebMetrics(SebScale.factor(w)) }
}

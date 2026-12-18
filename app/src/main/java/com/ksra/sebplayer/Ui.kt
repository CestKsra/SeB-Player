package com.ksra.sebplayer

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The one activity wrapper: app font scale, app language
 * direction (Arabic mirrors, English stays LTR) and the
 * app-wide corner-shape setting on Material shapes. MainActivity
 * grew this inline; Player / Documents / BookImport /
 * QuickDownload each hand-rolled a bare MaterialTheme and so
 * ignored font size, RTL and shape. Every secondary activity
 * wraps in this instead — player/render logic is untouched,
 * only the composition locals + theme around it change.
 */
@Composable
fun SebActivityTheme(
    background: Color = Bg,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(
            density.density,
            density.fontScale * Settings.fontScale),
        LocalLayoutDirection provides
            if (Settings.isArabic) LayoutDirection.Rtl
            else LayoutDirection.Ltr,
    ) {
        MaterialTheme(
            colorScheme = darkColorScheme(
                primary = Amber, onPrimary = Color.Black,
                secondary = Amber, onSecondary = Color.Black,
                background = background, surface = Card,
                onBackground = TextMain, onSurface = TextMain,
                onSurfaceVariant = TextMuted,
                surfaceVariant = Card, outline = GoldBorder,
                surfaceContainer = Card,
                surfaceContainerHigh = Card,
                surfaceContainerHighest = Card),
            typography = SebTypography,
            shapes = Shapes(
                extraSmall = RoundedCornerShape(
                    8.dp * Settings.shapeFactor),
                small = RoundedCornerShape(
                    12.dp * Settings.shapeFactor),
                medium = RoundedCornerShape(
                    16.dp * Settings.shapeFactor),
                large = RoundedCornerShape(
                    20.dp * Settings.shapeFactor),
                extraLarge = RoundedCornerShape(
                    24.dp * Settings.shapeFactor)),
        ) { content() }
    }
}

/** Deep link to this app's system settings page — the only way
 *  back once a permission is permanently denied (re-asking
 *  shows no dialog). Callers re-check on resume. */
fun openAppSettings(ctx: Context) {
    runCatching {
        ctx.startActivity(
            android.content.Intent(
                android.provider.Settings
                    .ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:" + ctx.packageName))
                .addFlags(
                    android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** Unwrap a Compose context to its hosting Activity, if any.
 *  One shared copy (was duplicated privately in Documents/Vault). */
internal fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

// ---------------------------------------------------------------------------
// Shared button / chip / pill text alignment (v2.6.8, Shehab:
// "زبطي الكلام في الزراير").
//
// Root cause of the off-center labels: a bare Text(fontSize = 12.sp)
// inherits the ambient style's lineHeight (bodyLarge = 23sp) plus the
// platform font padding, so small labels sat in a tall, asymmetric line
// box and never looked optically centered in their pill — worse for
// Arabic, whose glyphs are taller than Latin at the same sp.
//
// Every label that lives inside a button, chip, pill or tile should use
// SebLabel / SebChipLabel / SebPill below (or a Material3 component,
// which picks up the same treatment from SebTypography): explicit
// lineHeight proportional to the font size, the line box centered on
// the glyphs, extra leading trimmed, and no legacy font padding.
// lineHeight stays >= 1.3x so descenders and Arabic marks are never cut.
// ---------------------------------------------------------------------------

/**
 * Centered, trimmed text style with no legacy font padding.
 * Spec system (Vault §4 / picker §3): Inter only, weights
 * 400/500/600 — a heavier request is capped at SemiBold, so
 * SebTypography (MainActivity) and every SebLabel pick up the
 * spec face with no layout change. [trackingEm] is the spec's
 * em tracking, converted to sp.
 */
fun sebTextStyle(
    fontSize: TextUnit,
    fontWeight: FontWeight = FontWeight.Medium,
    lineHeight: TextUnit = (fontSize.value * 1.32f).sp,
    trackingEm: Float = 0f
): TextStyle = TextStyle(
    fontFamily = SebSpec.Inter,
    fontSize = if (fontSize.value < 12f) 12.sp else fontSize, // accessibility floor
    fontWeight = if (fontWeight.weight >
        FontWeight.SemiBold.weight) FontWeight.SemiBold
        else fontWeight,
    letterSpacing = if (trackingEm == 0f) TextUnit.Unspecified
        else (trackingEm * fontSize.value).sp,
    lineHeight = lineHeight,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.Both
    )
)

/**
 * One label inside a button / chip / pill / tile. Vertically and
 * horizontally centered by default, single line with ellipsis so long
 * labels shrink gracefully instead of pushing siblings off-screen.
 * Color defaults to Unspecified so Material3 components (chips,
 * buttons) keep applying their own content color.
 */
@Composable
fun SebLabel(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = 13.sp,
    fontWeight: FontWeight = FontWeight.SemiBold,
    textAlign: TextAlign = TextAlign.Center,
    maxLines: Int = 1
) {
    Text(
        text = text,
        modifier = modifier,
        color = color,
        style = sebTextStyle(fontSize, fontWeight),
        textAlign = textAlign,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis
    )
}

/** Label slot for Material3 FilterChip/AssistChip (inherits chip colors). */
@Composable
fun SebChipLabel(text: String, fontSize: TextUnit = 14.sp) {
    SebLabel(text, fontSize = fontSize, fontWeight = FontWeight.Medium)
}

/**
 * Long prose (film synopsis, podcast/book description) collapsed to
 * [collapsedLines] with a real Read more / Read less toggle, instead
 * of either the full wall of text or a dead ellipsis the user can
 * never expand. The toggle only appears when the collapsed text
 * actually overflows at the current width/font scale (measured via
 * onTextLayout, not guessed from character count), and expanding is
 * animated. State resets when the text itself changes, so opening a
 * different film never inherits the previous one's expanded state.
 */
@Composable
fun SebExpandableText(
    text: String,
    modifier: Modifier = Modifier,
    collapsedLines: Int = 3,
    color: Color = TextMuted,
    fontSize: TextUnit = 13.sp,
    lineHeight: TextUnit = 19.sp
) {
    var expanded by remember(text) { mutableStateOf(false) }
    var overflows by remember(text) { mutableStateOf(false) }
    Column(modifier.animateContentSize()) {
        Text(
            text = text,
            color = color,
            fontSize = fontSize,
            lineHeight = lineHeight,
            maxLines = if (expanded) Int.MAX_VALUE else collapsedLines,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow }
        )
        if (overflows || expanded) {
            Text(
                text = Settings.tr(
                    if (expanded) "Read less" else "Read more",
                    if (expanded) "اقرأ أقل" else "اقرأ أكتر"),
                color = Amber,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { expanded = !expanded }
                    // Generous touch target without a tall visual gap.
                    .padding(top = 6.dp, bottom = 6.dp, end = 12.dp)
            )
        }
    }
}

/**
 * Shared pill: fixed minimum height so every pill in a row matches,
 * icon and text on one optically centered line (real icon, never a
 * "▶"-style glyph whose baseline sits off the text baseline).
 * Pass [onClick] for a tappable pill; primary actions should use
 * minHeight = 48.dp.
 */
@Composable
fun SebPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    borderColor: Color? = null,
    fontSize: TextUnit = 12.5.sp,
    minHeight: Dp = 36.dp,
    onClick: (() -> Unit)? = null
) {
    val shape = RoundedCornerShape(999.dp)
    var m = modifier.heightIn(min = if (onClick != null) maxOf(minHeight, 48.dp) else minHeight).clip(shape)
        .background(containerColor)
    if (borderColor != null) m = m.border(1.dp, borderColor, shape)
    if (onClick != null) m = m.clickable { onClick() }
    Row(
        m.padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(icon, null, tint = contentColor,
                modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        SebLabel(text, color = contentColor, fontSize = fontSize)
    }
}

// ---------------------------------------------------------------------------
// S loading stroke (v2.7.1, Shehab's latest instruction: the S is
// drawn TOP to BOTTOM, in a loop — supersedes the v2.7.0
// bottom-to-top direction).
//
// THE one loading indicator app-wide: every screen uses SebLoading
// below; no circular spinners, skeletons or second styles anywhere.
// One gold stroke segment travels ALONG the S path from its top
// terminal down to its bottom terminal, then loops: the head draws
// downward while the tail erases downward behind it (path-trim via
// PathMeasure), wrapping seamlessly from the bottom back to the
// top. The whole S
// never rises, fades or pops in as one piece. A faint full-S track
// underneath keeps the letter readable while the segment travels.
//
// Cheap by construction: path + measure are cached per size, the
// segment path is reused, and the animation value is read inside the
// Canvas draw lambda only — frames invalidate draw, never recompose.
// ---------------------------------------------------------------------------

/** Fraction of the S path covered by the travelling gold segment. */
private const val SEB_LOADING_SEGMENT = 0.58f

/** The S spine, defined TOP terminal -> BOTTOM terminal so trim
 *  distance 0 is the top of the letter and length is the bottom:
 *  the travelling segment therefore draws top-to-bottom. */
private fun sebSPath(widthPx: Float, heightPx: Float, padPx: Float): Path {
    fun x(f: Float) = padPx + f * (widthPx - 2f * padPx)
    fun y(f: Float) = padPx + f * (heightPx - 2f * padPx)
    return Path().apply {
        // Top terminal (upper right), top bowl sweeping left.
        moveTo(x(0.76f), y(0.14f))
        cubicTo(x(0.50f), y(0.03f), x(0.16f), y(0.11f),
            x(0.16f), y(0.30f))
        // Down the left side into the middle crossing.
        cubicTo(x(0.16f), y(0.46f), x(0.36f), y(0.50f),
            x(0.50f), y(0.50f))
        // Across to the right side of the bottom bowl.
        cubicTo(x(0.64f), y(0.50f), x(0.84f), y(0.54f),
            x(0.84f), y(0.70f))
        // Bottom bowl sweeping left to the bottom terminal.
        cubicTo(x(0.84f), y(0.92f), x(0.42f), y(0.98f),
            x(0.24f), y(0.86f))
    }
}

/**
 * THE shared loading indicator: the S stroke drawing itself top->bottom
 * in a loop. [size] is the height of the S (width is 0.8x); stroke
 * width scales with it unless [strokeWidth] is given. Gold defaults
 * to the user's accent. [showTrack] draws the faint full S behind.
 *
 * Motion adapts: normal/strong devices loop in ~1.45s, weak
 * tiers slower at ~2.05s — gated on the user toggle only, so
 * weak phones visibly animate; toggle off rests static.
 */
@Composable
fun SebLoading(
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    color: Color = Settings.accent,
    strokeWidth: Dp? = null,
    showTrack: Boolean = true
) {
    val density = LocalDensity.current
    val width = size * 0.8f
    val stroke = strokeWidth
        ?: if (size * 0.105f < 1.8.dp) 1.8.dp else size * 0.105f
    val widthPx = with(density) { width.toPx() }
    val heightPx = with(density) { size.toPx() }
    val strokePx = with(density) { stroke.toPx() }

    val path = remember(widthPx, heightPx, strokePx) {
        sebSPath(widthPx, heightPx, strokePx / 2f + 0.5f)
    }
    val measure = remember(path) {
        PathMeasure().apply { setPath(path, false) }
    }
    val segment = remember { Path() }
    val strokeStyle = remember(strokePx) {
        Stroke(width = strokePx, cap = StrokeCap.Round,
            join = StrokeJoin.Round)
    }
    val trackColor = remember(color) { color.copy(alpha = 0.15f) }

    // Head position along the path, as a fraction of its length.
    // Animated: starts with the segment anchored at the top
    // (head at SEGMENT, tail at 0) and runs one full traversal, so
    // the loop point lands on the identical frame — no jump, and
    // LinearEasing keeps the head at constant speed along the S.
    // Static: head rests at 0.80, segment across the middle/bottom.
    val head: State<Float> = if (Settings.animations) {
        val transition = rememberInfiniteTransition(label = "sebLoading")
        transition.animateFloat(
            initialValue = SEB_LOADING_SEGMENT,
            targetValue = 1f + SEB_LOADING_SEGMENT,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = if (Perf.tier <= 1) 2050 else 1450,
                    easing = LinearEasing),
                repeatMode = RepeatMode.Restart),
            label = "sebLoadingHead")
    } else {
        remember { mutableFloatStateOf(0.80f) }
    }

    Canvas(modifier
        .size(width = width, height = size)
        .semantics {
            progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
        }) {
        if (showTrack) drawPath(path, trackColor, style = strokeStyle)
        // Read in the draw phase only: 60fps without recomposition.
        val raw = head.value
        val headFrac = if (raw >= 1f) raw - 1f else raw
        val tailFrac = headFrac - SEB_LOADING_SEGMENT
        val length = measure.length
        segment.reset()
        if (tailFrac >= 0f) {
            measure.getSegment(tailFrac * length, headFrac * length,
                segment, true)
        } else {
            // Wrapping: tail still finishing at the bottom while
            // the head has already re-entered at the top.
            measure.getSegment((tailFrac + 1f) * length, length,
                segment, true)
            if (headFrac > 0.001f) {
                measure.getSegment(0f, headFrac * length, segment, true)
            }
        }
        drawPath(segment, color, style = strokeStyle)
    }
}

/**
 * v2.7.1: chip/filter rows WRAP instead of scrolling sideways
 * (Shehab's hard rule: no scrolling tab rows anywhere). One
 * wrapper so every sheet uses the same spacing.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SebChipFlow(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    androidx.compose.foundation.layout.FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) { content() }
}

// ---------------------------------------------------------------------------
// Spec design system (2026-12-14): Vault rebuild spec
// seb-vault-rebuild-73e75d57 §3-5 + §16, picker/PIN spec
// picker-pin-spec-31ed0b90 §2-4. One token file for the whole
// app: a screen imports these and adds no new hue, radius or
// duration of its own (§16 "The tokens").
//
// Canvas note: both specs are written on a 720 x 1640 design
// canvas. Geometry below is halved to real phone dp (margin
// 40 -> 20, grid 40/160 -> 20/80, radii 38/28/26/24/22/20 ->
// 19/14/13/12/11/10), matching the shipped picker scaling in
// MainActivity. Two deliberate exceptions, because halving
// them would break the app Shehab uses:
//  - Touch targets stay literal (44/48 dp, never 22/24).
//  - Type keeps phone-readable sizes: row/meta/count/menu/
//    subtitle are the spec's literal sizes, while display/
//    title/empty keep the tuned SebTypography sizes (34/26/22)
//    with the spec's tracking and 400/500/600 weights. The
//    literal 40 sp header title would crowd a 360 dp screen
//    next to the §16 right cluster; the halved 20 sp would
//    sit below the 19 sp row name and flatten the hierarchy.
// ---------------------------------------------------------------------------

/** Colour, radius, spacing and motion tokens. The accent is
 *  the only chromatic colour; error is PIN-only. */
object SebSpec {
    // Background base stops (Vault §5 layer 1).
    val BgTop = Color(0xFF0C0C11)
    val BgMid = Color(0xFF0A0A0E)
    val BgLow = Color(0xFF09090C)
    val BgBottom = Color(0xFF070709)

    // Surfaces (Vault §3 + picker §2).
    val RowFill = Color(0xFF101014)
    val RowBorder = Color.White.copy(alpha = 0.065f)
    val MenuTop = Color(0xFF1A1A21)
    val MenuBottom = Color(0xFF111116)
    val SurfaceHi = Color(0xFF1C1C22)
    val SurfaceLo = Color(0xFF141419)
    val CardHi = Color(0xFF15151B)
    val CardLo = Color(0xFF0B0B0F)

    // The one accent, and its alpha family.
    val Accent: Color get() = Settings.accent
    val OnAccent = Color(0xFF0A0A0C)
    val AccentSoft: Color get() = Accent.copy(alpha = 0.09f)
    val AccentLine: Color get() = Accent.copy(alpha = 0.20f)
    val AccentDash: Color get() = Accent.copy(alpha = 0.22f)
    val AccentDashActive: Color get() = Accent.copy(alpha = 0.42f)
    val AccentActive: Color get() = Accent.copy(alpha = 0.55f)
    val MenuBorder: Color get() = Accent.copy(alpha = 0.17f)

    // Text + hairlines (white at spec alphas).
    val TextPrimary = Color.White
    val TextLabel = Color.White.copy(alpha = 0.92f)
    val TextBody = Color.White.copy(alpha = 0.44f)
    val TextMuted = Color.White.copy(alpha = 0.36f)
    val TextMicro = Color.White.copy(alpha = 0.30f)
    val Hairline = Color.White.copy(alpha = 0.075f)

    /** PIN sheet only, never a general error colour (§3). */
    val Error = Color(0xFFE0685A)

    /** Inter 400/500/600, bundled in res/font (SIL OFL 1.1,
     *  licence in res/raw/inter_license.txt). No 700 anywhere. */
    val Inter = FontFamily(
        Font(R.font.inter_regular, FontWeight.Normal),
        Font(R.font.inter_medium, FontWeight.Medium),
        Font(R.font.inter_semibold, FontWeight.SemiBold))

    // Radii, halved from the 720-wide canvas (see note above).
    // Getters, not vals: the app-wide shape setting
    // (Sharp/Rounded/Soft) scales every spec radius too, like
    // SebMetrics / SebType.cardRadius already did.
    val RadiusPanel: Dp get() = (19f * Settings.shapeFactor).dp
    val RadiusAction: Dp get() = (14f * Settings.shapeFactor).dp
    val RadiusRow: Dp get() = (13f * Settings.shapeFactor).dp
    val RadiusMenu: Dp get() = (12f * Settings.shapeFactor).dp
    val RadiusThumb: Dp get() = (11f * Settings.shapeFactor).dp
    val RadiusNotice: Dp get() = (10f * Settings.shapeFactor).dp

    /** Content margin (40 design units, halved). */
    val Margin = 22.dp
    /** Grid pitches (40/160 design units, halved). */
    val GridMinor = 20.dp
    val GridMajor = 80.dp

    // Motion (Vault §15): four curves, nothing else.
    val EaseStandard = androidx.compose.animation.core
        .CubicBezierEasing(0.22f, 0.61f, 0.36f, 1f)
    val EaseDecelerate = androidx.compose.animation.core
        .CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
    val EaseAccelerate = androidx.compose.animation.core
        .CubicBezierEasing(0.4f, 0f, 1f, 1f)
    // Picker §10 entrance/press curves, for picker-adjacent UI.
    val EaseOut = androidx.compose.animation.core
        .CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    val EaseStd = androidx.compose.animation.core
        .CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

    // Durations (Vault §15): enter 220 + 40 stagger, press 90,
    // menu open 160 / close 120, reduced-motion fade 120.
    const val EnterMs = 220
    const val EnterStaggerMs = 40
    const val PressMs = 90
    const val MenuOpenMs = 160
    const val MenuCloseMs = 120
    const val ReducedMs = 120
}

/**
 * Spec type scale (Vault §4 + picker §3) as ready TextStyles.
 * Sizes: see the canvas note above. Colours are baked in at
 * the spec alphas; pass an explicit Text color to override.
 */
object SebSpecType {
    val display = sebTextStyle(38.sp, FontWeight.SemiBold,
        (38f * 1.02f).sp, trackingEm = -0.035f)
        .copy(color = SebSpec.TextPrimary)
    val title = sebTextStyle(30.sp, FontWeight.SemiBold,
        trackingEm = -0.032f)
        .copy(color = SebSpec.TextPrimary)
    val subtitle = sebTextStyle(16.sp, FontWeight.Normal,
        trackingEm = 0.005f)
        .copy(color = Color.White.copy(alpha = 0.40f))
    val emptyTitle = sebTextStyle(25.sp, FontWeight.SemiBold,
        trackingEm = -0.03f)
        .copy(color = SebSpec.TextPrimary)
    val emptyBody = sebTextStyle(16.5.sp, FontWeight.Normal,
        (16.5f * 1.6f).sp)
        .copy(color = SebSpec.TextBody)
    val body = sebTextStyle(16.5.sp, FontWeight.Normal,
        (16.5f * 1.48f).sp, trackingEm = -0.004f)
        .copy(color = SebSpec.TextLabel)
    val rowName = sebTextStyle(20.5.sp, FontWeight.Medium,
        trackingEm = -0.014f)
        .copy(color = SebSpec.TextLabel)
    val rowMeta = sebTextStyle(14.5.sp, FontWeight.Normal)
        .copy(color = SebSpec.TextMuted)
    /** Count line: 11/500, .18em, uppercase (uppercase the
     *  string at the call site; Arabic has no case). */
    val count = sebTextStyle(12.sp, FontWeight.Medium,
        trackingEm = 0.18f)
        .copy(color = SebSpec.TextMicro)
    val menuLabel = sebTextStyle(16.5.sp, FontWeight.Medium)
        .copy(color = Color.White.copy(alpha = 0.88f))
    val menuValue = sebTextStyle(13.5.sp, FontWeight.Normal)
        .copy(color = Color.White.copy(alpha = 0.34f))
    val action = sebTextStyle(19.5.sp, FontWeight.SemiBold,
        trackingEm = -0.012f)
        .copy(color = SebSpec.OnAccent)
    val notice = sebTextStyle(13.5.sp, FontWeight.Normal)
        .copy(color = Color.White.copy(alpha = 0.52f))
    /** Role / section micro-label: 10.5/500, .18em, uppercase,
     *  accent at 82 percent (picker §3). */
    val microLabel = sebTextStyle(12.sp, FontWeight.Medium,
        trackingEm = 0.18f)
        .copy(color = SebSpec.Accent.copy(alpha = 0.82f))
}

/** One shared grain tile for the whole app (spec layer 5/6:
 *  tiled noise, opacity .30, blend overlay, static). Generated
 *  once, never per screen; it also dithers every gradient
 *  above it so they never band. */
private object SebGrain {
    const val TILE = 192
    val bitmap: androidx.compose.ui.graphics.ImageBitmap by lazy {
        val bmp = android.graphics.Bitmap.createBitmap(
            TILE, TILE, android.graphics.Bitmap.Config.ARGB_8888)
        val rnd = java.util.Random(0x5EB)
        val px = IntArray(TILE * TILE)
        for (i in px.indices) {
            val v = rnd.nextInt(256)
            px[i] = android.graphics.Color.argb(255, v, v, v)
        }
        bmp.setPixels(px, 0, TILE, 0, 0, TILE, TILE)
        bmp.asImageBitmap()
    }
}

/**
 * The spec background (Vault §5), painted behind the content
 * of whatever full-screen root it is applied to, bottom to
 * top: base gradient, masked grid, amber bloom, vignette,
 * grain. Never a flat fill, and none of it animates (§5/§18:
 * do not animate the background, the grid or the bloom).
 *
 * All layers live in one drawWithCache: redrawn only when the
 * size, accent or performance tier changes, so scrolling and
 * press frames never repaint grid+grain on weak GPUs.
 *
 * Weak-device adaptive (Perf.tier): tier 0 (very weak /
 * Performance mode) keeps base + major grid + softer bloom +
 * vignette and drops the minor grid and grain entirely;
 * tier 1 keeps both grids with grain at half opacity;
 * tier 2+ is the full spec stack.
 *
 * User choice still wins: a custom background image, Plain,
 * or one of the older named themes (Midnight/Cinema/...)
 * paints nothing here, so the root backdrop in MainActivity
 * shows through exactly as before. The bloom follows the
 * user's accent, which defaults to the spec amber #E8A458.
 */
@Composable
fun Modifier.sebSpecBackground(
    bloom: Boolean = true,
    grid: Boolean = true
): Modifier {
    val specStyle = Settings.bgStyle == "Spec" &&
        Settings.bgImagePath.isBlank()
    if (!specStyle) return this
    val accent = Settings.accent
    val tier = Perf.tier
    val minorDp = SebSpec.GridMinor
    val majorDp = SebSpec.GridMajor
    return this.then(remember(accent, tier, bloom, grid) {
        Modifier.drawWithCache {
            val minor = minorDp.toPx()
            val major = majorDp.toPx()
            onDrawBehind {
                val w = size.width
                val h = size.height
                // Layer 1: base gradient, four stops.
                drawRect(Brush.verticalGradient(
                    0f to SebSpec.BgTop, 0.38f to SebSpec.BgMid,
                    0.62f to SebSpec.BgLow, 1f to SebSpec.BgBottom))
                // Layer 2: grid, masked by a radial at 50/34
                // (opaque to 24%, 70% at 64%, clear at 100%).
                if (grid && tier >= 2) {
                    run<Unit> { val sebCanvas = drawContext.canvas
                        sebCanvas.saveLayer(
                            androidx.compose.ui.geometry.Rect(
                                0f, 0f, w, h),
                            androidx.compose.ui.graphics.Paint())
                        var x = 0f
                        while (x <= w) {
                            val isMajor = major > 0f &&
                                kotlin.math.abs(x % major) < 1f
                            if (isMajor || tier >= 1) drawLine(
                                Color.White.copy(alpha =
                                    if (isMajor) 0.030f else 0.018f),
                                Offset(x, 0f), Offset(x, h), 1f)
                            x += if (tier >= 1) minor else major
                        }
                        var y = 0f
                        while (y <= h) {
                            val isMajor = major > 0f &&
                                kotlin.math.abs(y % major) < 1f
                            if (isMajor || tier >= 1) drawLine(
                                Color.White.copy(alpha =
                                    if (isMajor) 0.030f else 0.018f),
                                Offset(0f, y), Offset(w, y), 1f)
                            y += if (tier >= 1) minor else major
                        }
                        val maskR = maxOf(w, h) * 0.5f
                        drawContext.transform.translate(
                            w * 0.5f, h * 0.34f)
                        drawCircle(Brush.radialGradient(
                            0f to Color.Black,
                            0.24f to Color.Black,
                            0.64f to Color.Black.copy(alpha = 0.70f),
                            1f to Color.Transparent,
                            center = Offset.Zero, radius = maskR),
                            radius = maskR, center = Offset.Zero,
                            blendMode = BlendMode.DstIn)
                        drawContext.transform.translate(
                            -w * 0.5f, -h * 0.34f)
                        sebCanvas.restore()
                    }
                }
                // Layer 3: amber bloom, ellipse 56% x 40% at
                // 50/34, stops .16/.085/.030/.008/0.
                if (bloom) {
                    val strength = if (tier <= 0) 0.7f else 1f
                    drawContext.transform.translate(
                        w * 0.5f, h * 0.34f)
                    drawContext.transform.scale(0.56f, 0.40f)
                    val r = maxOf(w, h)
                    drawCircle(Brush.radialGradient(
                        0f to accent.copy(
                            alpha = 0.16f * strength),
                        0.26f to accent.copy(
                            alpha = 0.085f * strength),
                        0.52f to accent.copy(
                            alpha = 0.030f * strength),
                        0.70f to accent.copy(
                            alpha = 0.008f * strength),
                        0.86f to Color.Transparent,
                        center = Offset.Zero, radius = r),
                        radius = r, center = Offset.Zero)
                    drawContext.transform.scale(
                        1f / 0.56f, 1f / 0.40f)
                    drawContext.transform.translate(
                        -w * 0.5f, -h * 0.34f)
                }
                // Layer 4: vignette, radial at 50/40, clear to
                // 34%, rgba(0,0,0,.30) at 70%, .64 at 100%.
                drawContext.transform.translate(
                    w * 0.5f, h * 0.40f)
                val vr = maxOf(w, h) * 0.5f
                drawCircle(Brush.radialGradient(
                    0f to Color.Transparent,
                    0.34f to Color.Transparent,
                    0.70f to Color.Black.copy(alpha = 0.30f),
                    1f to Color.Black.copy(alpha = 0.64f),
                    center = Offset.Zero, radius = vr),
                    radius = vr, center = Offset.Zero)
                drawContext.transform.translate(
                    -w * 0.5f, -h * 0.40f)
                // Layer 5: grain, tiled, overlay, static.
                // Dropped on the weakest tier, half opacity
                // on low-end; full .30 otherwise.
                if (tier >= 1) {
                    val tile = SebGrain.TILE
                    var gy = 0
                    while (gy < h) {
                        var gx = 0
                        while (gx < w) {
                            drawImage(SebGrain.bitmap,
                                dstOffset = IntOffset(gx, gy),
                                dstSize = IntSize(tile, tile),
                                alpha = if (tier == 1) 0.15f
                                    else 0.30f,
                                blendMode = BlendMode.Overlay)
                            gx += tile
                        }
                        gy += tile
                    }
                }
            }
        }
    })
}

/** Standalone spec background layer, for roots that are a Box
 *  and prefer a first child over the modifier form. */
@Composable
fun SebSpecBackground(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().sebSpecBackground())
}

/**
 * §16 header pattern: 48 dp back circle on the left, title
 * with a 14.5 subtitle under it, right cluster of 44 dp
 * controls with a 10 dp gap. The header is not a bar: it sits
 * on the background, no fill, no divider. Pass [onBack] null
 * for a root screen; [trailing] is the right cluster (two
 * actions at most, a third goes into the overflow, §16).
 */
@Composable
fun SebSpecHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    Row(modifier.fillMaxWidth()
        .padding(horizontal = SebSpec.Margin, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            Box(Modifier.size(48.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .border(1.dp, Color.White.copy(alpha = 0.14f),
                    androidx.compose.foundation.shape.CircleShape)
                .clickable { onBack() },
                contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(22.dp)) {
                    val sw = 1.8.dp.toPx()
                    val col = Color.White.copy(alpha = 0.62f)
                    drawLine(col,
                        Offset(size.width * 0.62f, size.height * 0.22f),
                        Offset(size.width * 0.36f, size.height * 0.5f),
                        strokeWidth = sw, cap = StrokeCap.Round)
                    drawLine(col,
                        Offset(size.width * 0.36f, size.height * 0.5f),
                        Offset(size.width * 0.62f, size.height * 0.78f),
                        strokeWidth = sw, cap = StrokeCap.Round)
                }
            }
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = SebSpecType.title, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(subtitle, style = SebSpecType.subtitle,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            trailing()
        }
    }
}

/** §8 count line ("6 FILES, 3.5 GB"): uppercase, .18em. */
@Composable
fun SebSpecCountLine(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = SebSpecType.count,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = modifier)
}

/**
 * §16 empty state: a dashed panel filling the space it is
 * given, centred disc with a glyph, title, one body line and
 * a counter pinned to the panel's bottom edge. The panel is
 * the tap target. Dashed border is drawn as a path effect so
 * the rounded corners dash correctly.
 */
@Composable
fun SebSpecEmptyState(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    counter: String? = null,
    icon: ImageVector? = null,
    onTap: (() -> Unit)? = null
) {
    var m = modifier.clip(
        RoundedCornerShape(SebSpec.RadiusPanel))
        .background(Color.White.copy(alpha = 0.016f))
    if (onTap != null) m = m.clickable { onTap() }
    Box(m.drawWithCache {
        val dash = androidx.compose.ui.graphics.PathEffect
            .dashPathEffect(floatArrayOf(6f, 4f))
        val radius = SebSpec.RadiusPanel.toPx()
        onDrawBehind {
            drawRoundRect(
                color = SebSpec.AccentDash,
                cornerRadius = androidx.compose.ui.geometry
                    .CornerRadius(radius, radius),
                style = Stroke(width = 1.5.dp.toPx(),
                    pathEffect = dash))
        }
    }.padding(horizontal = 24.dp, vertical = 28.dp),
        contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(72.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(SebSpec.AccentSoft)
                .border(1.dp, SebSpec.Accent.copy(alpha = 0.32f),
                    androidx.compose.foundation.shape.CircleShape),
                contentAlignment = Alignment.Center) {
                if (icon != null) Icon(icon, null,
                    tint = SebSpec.Accent,
                    modifier = Modifier.size(30.dp))
            }
            Spacer(Modifier.height(18.dp))
            Text(title, style = SebSpecType.emptyTitle,
                textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(body, style = SebSpecType.emptyBody,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(0.86f))
            if (!counter.isNullOrBlank()) {
                Spacer(Modifier.height(22.dp))
                SebSpecCountLine(counter)
            }
        }
    }
}

/**
 * §16 action: the one filled amber button on a screen. Label
 * is #0A0A0C, never white. Press scales to .97 over 90 ms
 * (M10); animations off = no scale. If a screen wants two
 * filled buttons, one of them is wrong.
 */
@Composable
fun SebSpecActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true
) {
    val interaction = remember {
        androidx.compose.foundation.interaction
            .MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by androidx.compose.animation.core
        .animateFloatAsState(
            targetValue = if (pressed && Settings.animations)
                0.97f else 1f,
            animationSpec = tween(SebSpec.PressMs,
                easing = SebSpec.EaseStandard),
            label = "sebSpecActionPress")
    Row(modifier.fillMaxWidth().height(52.dp)
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .clip(RoundedCornerShape(SebSpec.RadiusAction))
        .background(if (enabled) SebSpec.Accent
            else SebSpec.Accent.copy(alpha = 0.35f))
        .clickable(interactionSource = interaction,
            indication = null, enabled = enabled) { onClick() }
        .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center) {
        if (icon != null) {
            Icon(icon, null, tint = SebSpec.OnAccent,
                modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(text, style = SebSpecType.action, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

/**
 * §16 list row, the app's list unit (episodes, chapters,
 * tracks, files): leading image box, 19/500 name, 13.5 meta
 * under it, one more control at the right. Geometry halved
 * from 140 tall / 96 leading / radius 26.
 */
@Composable
fun SebSpecListRow(
    name: String,
    modifier: Modifier = Modifier,
    meta: String? = null,
    leading: @Composable () -> Unit = {},
    onClick: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null
) {
    var m = modifier.fillMaxWidth()
        .heightIn(min = 70.dp)
        .clip(RoundedCornerShape(SebSpec.RadiusRow))
        .background(SebSpec.RowFill)
        .border(1.dp, SebSpec.RowBorder,
            RoundedCornerShape(SebSpec.RadiusRow))
    if (onClick != null) m = m.clickable { onClick() }
    Row(m.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp)
            .clip(RoundedCornerShape(SebSpec.RadiusThumb)),
            contentAlignment = Alignment.Center) { leading() }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = SebSpecType.rowName, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            if (!meta.isNullOrBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(meta, style = SebSpecType.rowMeta,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (onMore != null) {
            Box(Modifier.size(48.dp).clickable { onMore() },
                contentAlignment = Alignment.Center) {
                Column(
                    verticalArrangement =
                        Arrangement.spacedBy(4.dp),
                    horizontalAlignment =
                        Alignment.CenterHorizontally) {
                    repeat(3) {
                        Box(Modifier.size(4.dp)
                            .clip(androidx.compose.foundation
                                .shape.CircleShape)
                            .background(Color.White
                                .copy(alpha = 0.24f)))
                    }
                }
            }
        }
    }
}

/**
 * §10/§16 overflow menu surface: the app's only secondary
 * surface. Vertical menu gradient, 1 dp amber-tinted border,
 * radius 12 (24 halved). Rows are 56 dp in the spec canvas;
 * kept literal here because they are touch targets.
 */
fun Modifier.sebSpecMenuSurface(): Modifier = this
    .clip(RoundedCornerShape(SebSpec.RadiusMenu))
    .background(Brush.verticalGradient(
        listOf(SebSpec.MenuTop, SebSpec.MenuBottom)))
    .border(1.dp, SebSpec.MenuBorder,
        RoundedCornerShape(SebSpec.RadiusMenu))

@Composable
fun SebSpecMenuRow(
    label: String,
    modifier: Modifier = Modifier,
    value: String? = null,
    icon: ImageVector? = null,
    onClick: (() -> Unit)? = null
) {
    var m = modifier.fillMaxWidth().heightIn(min = 56.dp)
    if (onClick != null) m = m.clickable { onClick() }
    Row(m.padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, null,
                tint = SebSpec.Accent.copy(alpha = 0.78f),
                modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(14.dp))
        }
        Text(label, style = SebSpecType.menuLabel, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        if (!value.isNullOrBlank()) {
            Spacer(Modifier.width(12.dp))
            Text(value, style = SebSpecType.menuValue,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * M1 screen enter: fade + 8 dp rise over 220 ms on
 * decelerate, staggered 40 ms by [index] in reading order.
 * Background layers never animate. Reduced motion (user
 * animations toggle off) = instant, no rise, no stagger;
 * weak tier = fade only with a shorter stagger. Alpha floor
 * 0.88 keeps the v2.7.2 no-ghost rule over the spec backdrop.
 */
@Composable
fun Modifier.sebSpecEnter(index: Int = 0): Modifier {
    if (!Settings.animations) return this
    val anim = remember(index) {
        androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(index) {
        val stagger = if (Perf.tier <= 0) 16L
            else SebSpec.EnterStaggerMs.toLong()
        if (index > 0) kotlinx.coroutines.delay(
            index.coerceIn(0, 6) * stagger)
        anim.animateTo(1f, tween(
            Motion.ms(SebSpec.EnterMs),
            easing = SebSpec.EaseDecelerate))
    }
    val fadeOnly = Perf.tier <= 0
    return this.then(Modifier.graphicsLayer {
        alpha = 0.88f + 0.12f * anim.value
        translationY = if (fadeOnly) 0f
            else (1f - anim.value) * 8.dp.toPx()
    })
}

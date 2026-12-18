package com.ksra.sebplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * THE SYSTEM — one file, the shared layer every converted screen uses.
 *
 * Three things live here and nothing else may re-declare them:
 *
 *  1. [SebSys]   — the scale and the measurements. It does NOT invent a
 *                  second scale: it reads the same width factor as
 *                  [SebScale]/[SebMetrics] and carries the numbers that
 *                  were approved on mode_picker.png (wordmark 20, avatar
 *                  30, eyebrow 9.5/1.75, Continue 226 r11, card 150 r11
 *                  pad 14x13, name 15, count 10, pill 30 r7 pad 3 font
 *                  10.5) plus the general tokens a list or a sheet needs.
 *  2. [SebAnim]  — press, stagger and item entry. Every duration comes
 *                  from [SebMotion]; this file adds no timings of its own,
 *                  so reduced motion keeps working.
 *  3. The components, with their measurements fixed here: section header,
 *                  card, list row, mode tile, segmented pill, sheet frame,
 *                  empty state, loading state, icon button.
 *
 * Rule for every converted screen: it uses these components and these
 * tokens; it does not write a dp, an sp or a tween of its own.
 */

// ---------------------------------------------------------------------------
// 1 · scale and measurements
// ---------------------------------------------------------------------------

object SebSys {
    /** The one factor. Same formula as SebScale — kept here so a screen can
     *  read it without importing three files. */
    fun factor(widthDp: Int): Float = SebScale.factor(widthDp)

    fun dp(base: Float, f: Float): Dp = (base * f).dp
    fun sp(base: Float, f: Float): TextUnit = (base * f).sp

    // ---- the approved home numbers (base at 360 dp) ----
    const val WORDMARK = 20f
    const val AVATAR = 30f
    const val EYEBROW = 9.5f
    const val EYEBROW_TRACK = 1.75f
    const val CONTINUE_H = 226f
    const val CONTINUE_R = 11f
    const val CONTINUE_TITLE = 17f
    const val CONTINUE_META = 10.5f
    const val PLAY = 52f
    const val BAR = 3.5f
    const val GRID_GAP = 9f
    const val CARD_H = 150f
    const val CARD_R = 11f
    const val CARD_PAD_H = 14f
    const val CARD_PAD_V = 13f
    const val CARD_INNER = 15f
    const val ICON = 28f
    const val MODE_NAME = 15f
    const val MODE_COUNT = 10f
    const val FOOTER = 10f
    const val PILL_H = 30f
    const val PILL_R = 7f
    const val PILL_PAD = 3f
    const val PILL_FONT = 10.5f

    // ---- general tokens (base at 360 dp) ----
    const val SECTION = 16f
    const val BODY = 14f
    const val LABEL = 13f
    const val MICRO = 11f
    const val ROW_H = 72f
    const val THUMB = 44f
    const val ROW_ICON = 22f
    const val CHEVRON = 18f
    const val TOUCH = 48f
    const val SHEET_R = 24f
    const val SHEET_HANDLE_W = 36f
    const val SHEET_HANDLE_H = 4f
    const val EMPTY_ICON = 48f
    const val GAP_S = 8f
    const val GAP_M = 16f
    const val GAP_L = 24f
}

@Composable
fun rememberSebSys(): SebSysMetrics =
    rememberSebSysMetricsFor(LocalConfiguration.current.screenWidthDp)

@Composable
fun rememberSebSysMetricsFor(widthDp: Int): SebSysMetrics =
    androidx.compose.runtime.remember(widthDp) {
        SebSysMetrics(SebSys.factor(widthDp)) }

/** Every measurement a converted screen needs, from the one factor. */
@androidx.compose.runtime.Immutable
data class SebSysMetrics(val f: Float) {
    fun dp(base: Float): Dp = SebSys.dp(base, f)
    fun sp(base: Float): TextUnit = SebSys.sp(base, f)

    val wordmark: TextUnit get() = sp(SebSys.WORDMARK)
    val avatar: Dp get() = dp(SebSys.AVATAR)
    val eyebrow: TextUnit get() = sp(SebSys.EYEBROW)
    val eyebrowTracking: TextUnit get() = sp(SebSys.EYEBROW_TRACK)

    val continueH: Dp get() = dp(SebSys.CONTINUE_H)
    val continueR: Dp get() = dp(SebSys.CONTINUE_R)
    val continueTitle: TextUnit get() = sp(SebSys.CONTINUE_TITLE)
    val continueMeta: TextUnit get() = sp(SebSys.CONTINUE_META)
    val playCircle: Dp get() = dp(SebSys.PLAY)
    val barH: Dp get() = dp(SebSys.BAR)

    val gridGap: Dp get() = dp(SebSys.GRID_GAP)
    val cardH: Dp get() = dp(SebSys.CARD_H)
    val cardR: Dp get() = dp(SebSys.CARD_R)
    val cardPadH: Dp get() = dp(SebSys.CARD_PAD_H)
    val cardPadV: Dp get() = dp(SebSys.CARD_PAD_V)
    val cardInnerGap: Dp get() = dp(SebSys.CARD_INNER)
    val icon: Dp get() = dp(SebSys.ICON)
    val modeName: TextUnit get() = sp(SebSys.MODE_NAME)
    val modeCount: TextUnit get() = sp(SebSys.MODE_COUNT)
    val footer: TextUnit get() = sp(SebSys.FOOTER)

    val pillH: Dp get() = dp(SebSys.PILL_H)
    val pillR: Dp get() = dp(SebSys.PILL_R)
    val pillPad: Dp get() = dp(SebSys.PILL_PAD)
    val pillFont: TextUnit get() = sp(SebSys.PILL_FONT)

    val section: TextUnit get() = sp(SebSys.SECTION)
    val body: TextUnit get() = sp(SebSys.BODY)
    val label: TextUnit get() = sp(SebSys.LABEL)
    val micro: TextUnit get() = sp(SebSys.MICRO)
    val rowH: Dp get() = dp(SebSys.ROW_H)
    val thumb: Dp get() = dp(SebSys.THUMB)
    val rowIcon: Dp get() = dp(SebSys.ROW_ICON)
    val chevron: Dp get() = dp(SebSys.CHEVRON)
    /** 48 dp at factor 1.0; never below the accessibility floor. */
    val touch: Dp get() = dp(SebSys.TOUCH)
    val sheetR: Dp get() = dp(SebSys.SHEET_R)
    val handleW: Dp get() = dp(SebSys.SHEET_HANDLE_W)
    val handleH: Dp get() = dp(SebSys.SHEET_HANDLE_H)
    val emptyIcon: Dp get() = dp(SebSys.EMPTY_ICON)
    val s: Dp get() = dp(SebSys.GAP_S)
    val m: Dp get() = dp(SebSys.GAP_M)
    val l: Dp get() = dp(SebSys.GAP_L)
}


// ---------------------------------------------------------------------------
// 2 · motion — every duration from SebMotion, nothing new
// ---------------------------------------------------------------------------

// SebAnim lives in SebAnim.kt (single declaration).

// ---------------------------------------------------------------------------
// 3 · the components
// ---------------------------------------------------------------------------

/** Section header: ALL-CAPS eyebrow, optional trailing label with chevron. */
@Composable
fun SebSectionHeader(
    title: String,
    m: SebSysMetrics,
    trailing: String? = null,
    onTrailing: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth().padding(top = m.m, bottom = m.s),
        verticalAlignment = Alignment.CenterVertically) {
        SebFitText(title.uppercase(), m.eyebrow, color = TextMuted,
            fontWeight = FontWeight.Medium, letterSpacing = m.eyebrowTracking,
            modifier = Modifier.weight(1f))
        if (trailing != null) {
            Row(Modifier.clip(RoundedCornerShape(m.pillR))
                .then(if (onTrailing != null)
                    Modifier.clickable(onClick = onTrailing) else Modifier)
                .padding(horizontal = m.s, vertical = m.pillPad),
                verticalAlignment = Alignment.CenterVertically) {
                SebFitText(trailing, m.label, color = Amber, maxLines = 1)
                Icon(Icons.Outlined.ChevronRight, null, tint = Amber,
                    modifier = Modifier.size(m.chevron))
            }
        }
    }
}

/** Content card: the approved surface. */
@Composable
fun SebSysCard(
    m: SebSysMetrics,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth()
        .clip(RoundedCornerShape(m.cardR))
        .background(Card)
        .then(if (onClick != null) Modifier.clickable(onClick = onClick)
              else Modifier)
        .padding(horizontal = m.cardPadH, vertical = m.cardPadV),
        content = content)
}

/** List row: glyph, title, one meta line, optional badge, chevron. */
@Composable
fun SebListRow(
    m: SebSysMetrics,
    icon: ImageVector,
    title: String,
    meta: String = "",
    badge: String? = null,
    onClick: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(m.rowH)
        .clip(RoundedCornerShape(m.cardR))
        .background(Card)
        .clickable(onClick = onClick)
        .padding(horizontal = m.cardPadH),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Amber, modifier = Modifier.size(m.rowIcon))
        Spacer(Modifier.width(m.cardInnerGap))
        Column(Modifier.weight(1f)) {
            SebFitText(title, m.body, color = TextMain, maxLines = 1)
            if (meta.isNotBlank()) {
                Spacer(Modifier.height(m.pillPad))
                SebFitText(meta, m.micro, color = TextMuted, maxLines = 1)
            }
        }
        if (badge != null) {
            Box(Modifier.clip(RoundedCornerShape(m.pillR))
                .background(Amber.copy(alpha = 0.16f))
                .padding(horizontal = m.s, vertical = m.pillPad)) {
                SebFitText(badge, m.micro, color = Amber, maxLines = 1,
                    fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.width(m.s))
        }
        Icon(Icons.Outlined.ChevronRight, null, tint = TextMuted,
            modifier = Modifier.size(m.chevron))
    }
}

/** Mode tile: the approved 2x2 card. Width comes from the caller's grid. */
@Composable
fun SebModeTile(
    m: SebSysMetrics,
    width: Dp,
    icon: ImageVector,
    name: String,
    count: String,
    onClick: () -> Unit,
) {
    Column(Modifier.width(width).height(m.cardH)
        .clip(RoundedCornerShape(m.cardR))
        .background(Card)
        .clickable(onClick = onClick)
        .padding(horizontal = m.cardPadH, vertical = m.cardPadV),
        verticalArrangement = Arrangement.Center) {
        Icon(icon, null, tint = Amber, modifier = Modifier.size(m.icon))
        Spacer(Modifier.height(m.cardInnerGap))
        SebFitText(name, m.modeName, color = TextMain,
            fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(m.pillPad))
        SebFitText(count, m.modeCount, color = TextMuted, maxLines = 1)
    }
}

/** Segmented pill: the Simple/Advanced control, reusable for any 2–3 way. */
@Composable
fun SebSegmented(
    m: SebSysMetrics,
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    Row(Modifier.height(m.pillH)
        .clip(RoundedCornerShape(m.pillR))
        .background(Card)
        .padding(m.pillPad),
        verticalAlignment = Alignment.CenterVertically) {
        options.forEachIndexed { i, label ->
            Box(Modifier.height(m.pillH - m.pillPad * 2)
                .clip(RoundedCornerShape(m.pillR))
                .background(if (i == selected) Amber else Color.Transparent)
                .clickable { onSelect(i) }
                .padding(horizontal = m.cardPadH),
                contentAlignment = Alignment.Center) {
                SebFitText(label, m.pillFont,
                    color = if (i == selected) Color.Black else TextMuted,
                    fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

/** Sheet frame: the approved handle, radius and padding. */
@Composable
fun SebSheetFrame(
    m: SebSysMetrics,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth()
        .clip(RoundedCornerShape(topStart = m.sheetR, topEnd = m.sheetR))
        .background(Card)
        .padding(horizontal = m.m, vertical = m.m)) {
        Box(Modifier.width(m.handleW).height(m.handleH)
            .clip(RoundedCornerShape(m.handleH))
            .background(TextMuted.copy(alpha = 0.35f))
            .align(Alignment.CenterHorizontally)
            .clickable(onClick = onDismiss))
        Spacer(Modifier.height(m.m))
        content()
    }
}

/** Empty state: glyph, one line, one sentence, one action. */
@Composable
fun SebSysEmptyState(
    m: SebSysMetrics,
    icon: ImageVector,
    title: String,
    body: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = m.l),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = TextMuted, modifier = Modifier.size(m.emptyIcon))
        Spacer(Modifier.height(m.s))
        SebFitText(title, m.section, color = TextMain, maxLines = 2)
        Spacer(Modifier.height(m.pillPad))
        SebFitText(body, m.micro, color = TextMuted, maxLines = 2)
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(m.m))
            Box(Modifier.clip(RoundedCornerShape(m.pillR)).background(Amber)
                .clickable(onClick = onAction)
                .padding(horizontal = m.m, vertical = m.s)) {
                SebFitText(actionLabel, m.pillFont, color = Color.Black,
                    fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Loading state: the app's own S loader, one line under it. */
@Composable
fun SebLoadingState(m: SebSysMetrics, label: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = m.l),
        horizontalAlignment = Alignment.CenterHorizontally) {
        SebLoading(size = m.emptyIcon)
        Spacer(Modifier.height(m.s))
        SebFitText(label, m.micro, color = TextMuted)
    }
}

/** Icon button: a 44 dp minimum target with the glyph centred. */
@Composable
fun SebIconButton(
    m: SebSysMetrics,
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    tint: Color = TextMain,
) {
    Box(Modifier.size(m.touch).clip(RoundedCornerShape(m.cardR))
        .clickable(onClick = onClick),
        contentAlignment = Alignment.Center) {
        Icon(icon, description, tint = tint, modifier = Modifier.size(m.rowIcon))
    }
}

/** Kept for callers that only need the text style of an eyebrow. */
@Composable
fun SebEyebrow(text: String, m: SebSysMetrics, modifier: Modifier = Modifier) {
    SebFitText(text.uppercase(), m.eyebrow, color = TextMuted,
        fontWeight = FontWeight.Medium, letterSpacing = m.eyebrowTracking,
        modifier = modifier)
}

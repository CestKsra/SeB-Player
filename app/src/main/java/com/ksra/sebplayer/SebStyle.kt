package com.ksra.sebplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign

/**
 * NEW STYLE (v2.10.5, Shehab 2026-12-16: "update EVERYTHING to
 * new style, all screens"). One shared kit every user-facing
 * screen adopts, modelled on YouSheet / SebSearch / HomePicker:
 * SebMetrics scale only (no raw dp/sp here), dark Card surface,
 * Amber accent, GoldBorder hairline, rL/rM rounded cards, amber
 * icon tiles, grouped rows, kicker section labels. Text goes
 * through SebFitText and details may wrap to two lines, so
 * nothing is clipped/eaten on narrow phones.
 */

/** Card surface: Card fill + GoldBorder hairline at rL. */
fun Modifier.sebCardSurface(m: SebMetrics): Modifier = this
    .clip(RoundedCornerShape(m.rL))
    .background(Card)
    .border(m.hairline, GoldBorder, RoundedCornerShape(m.rL))

/** Amber icon tile used at the start of every grouped row. */
@Composable
fun SebIconTile(icon: ImageVector, m: SebMetrics = rememberSebMetrics(),
                selected: Boolean = false) {
    Box(
        Modifier.size(m.dp(40f)).clip(RoundedCornerShape(m.rS))
            .background(if (selected) Amber else Amber.copy(alpha = 0.13f)),
        contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = if (selected) Bg else Amber,
            modifier = Modifier.size(m.dp(21f)))
    }
}

/** ALL-CAPS kicker label above a group ("YOURS", "APP"). */
@Composable
fun SebSectionLabel(text: String, modifier: Modifier = Modifier,
                    trailing: String? = null) {
    val m = rememberSebMetrics()
    Row(modifier.fillMaxWidth().padding(start = m.xs),
        verticalAlignment = Alignment.CenterVertically) {
        SebFitText(text.uppercase(), m.micro, color = TextMuted,
            fontWeight = FontWeight.Bold, letterSpacing = m.kicker,
            maxLines = 1, modifier = Modifier.weight(1f))
        if (!trailing.isNullOrBlank())
            SebFitText(trailing, m.caption, color = Amber,
                fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/**
 * Screen header in the new style: round back bubble (48dp
 * target), title over an optional subtitle that may wrap to
 * two lines instead of clipping, optional trailing actions.
 */
@Composable
fun SebScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val m = rememberSebMetrics()
    Row(modifier.fillMaxWidth()
        .padding(horizontal = m.m, vertical = m.s),
        verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            Box(Modifier.size(m.touch).clip(CircleShape)
                .background(Card)
                .border(m.hairline, GoldBorder, CircleShape)
                .clickable { onBack() },
                contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back",
                    tint = TextMain, modifier = Modifier.size(m.dp(22f)))
            }
            Spacer(Modifier.width(m.m))
        }
        Column(Modifier.weight(1f)) {
            SebFitText(title, m.title, color = TextMain,
                fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(m.xs))
                SebFitText(subtitle, m.caption, color = TextMuted,
                    maxLines = 2)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(m.s),
            verticalAlignment = Alignment.CenterVertically) { trailing() }
    }
}

/** One rounded card. [onClick] makes the whole card a target. */
@Composable
fun SebCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null,
            content: @Composable ColumnScope.() -> Unit) {
    val m = rememberSebMetrics()
    var mod = modifier.fillMaxWidth().sebCardSurface(m)
    if (onClick != null) mod = mod.clickable { onClick() }
    Column(mod.padding(m.m), content = content)
}

/** Grouped-rows card with an optional kicker label above it. */
@Composable
fun SebGroupCard(label: String? = null, modifier: Modifier = Modifier,
                 content: @Composable ColumnScope.() -> Unit) {
    val m = rememberSebMetrics()
    Column(modifier.fillMaxWidth()) {
        if (!label.isNullOrBlank()) {
            SebSectionLabel(label)
            Spacer(Modifier.height(m.s))
        }
        Column(Modifier.fillMaxWidth().sebCardSurface(m)
            .padding(vertical = m.xs), content = content)
    }
}

/** Hairline divider inset to align under row text (past the tile). */
@Composable
fun SebRowDivider() {
    val m = rememberSebMetrics()
    Box(Modifier.fillMaxWidth()
        .padding(start = m.dp(72f), end = m.m)
        .height(m.hairline)
        .background(TextMuted.copy(alpha = 0.14f)))
}

/**
 * The grouped row: icon tile, title over detail (detail wraps
 * to two lines, never clipped), optional badge pill, chevron
 * when tappable, or a custom [trailing] (switch, value...).
 */
@Composable
fun SebRow(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    detail: String? = null,
    badge: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    val m = rememberSebMetrics()
    var mod = modifier.fillMaxWidth().heightIn(min = m.touch)
    if (onClick != null) mod = mod.clickable { onClick() }
    Row(mod.padding(horizontal = m.m, vertical = m.dp(10f)),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            SebIconTile(icon, m)
            Spacer(Modifier.width(m.m))
        }
        Column(Modifier.weight(1f)) {
            SebFitText(title, m.body, color = TextMain,
                fontWeight = FontWeight.Medium, maxLines = 2)
            if (!detail.isNullOrBlank()) {
                Spacer(Modifier.height(m.dp(2f)))
                SebFitText(detail, m.caption, color = TextMuted,
                    maxLines = 2)
            }
        }
        if (!badge.isNullOrBlank()) {
            Spacer(Modifier.width(m.s))
            Box(Modifier.clip(RoundedCornerShape(m.dp(999f)))
                .background(Amber.copy(alpha = 0.16f))
                .padding(horizontal = m.dp(9f), vertical = m.dp(4f))) {
                SebFitText(badge, m.caption, color = Amber,
                    fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(m.s))
            trailing()
        } else if (onClick != null) {
            Spacer(Modifier.width(m.dp(6f)))
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null,
                tint = TextMuted, modifier = Modifier.size(m.dp(20f)))
        }
    }
}

/** The one filled amber primary button on a screen. */
@Composable
fun SebPrimaryButton(text: String, onClick: () -> Unit,
                     modifier: Modifier = Modifier,
                     icon: ImageVector? = null, enabled: Boolean = true) {
    val m = rememberSebMetrics()
    Row(modifier.fillMaxWidth().heightIn(min = m.buttonH)
        .clip(RoundedCornerShape(m.rM))
        .background(if (enabled) Amber else Amber.copy(alpha = 0.35f))
        .clickable(enabled = enabled) { onClick() }
        .padding(horizontal = m.m, vertical = m.dp(12f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center) {
        if (icon != null) {
            Icon(icon, null, tint = Bg, modifier = Modifier.size(m.dp(20f)))
            Spacer(Modifier.width(m.s))
        }
        SebFitText(text, m.body, color = Bg,
            fontWeight = FontWeight.Bold, maxLines = 2,
            textAlign = TextAlign.Center)
    }
}

/**
 * Honest empty state: icon tile, title, body that wraps fully,
 * optional action. A screen with nothing to show says so and
 * offers the next step — never a blank page.
 */
@Composable
fun SebEmptyState(title: String, body: String,
                  modifier: Modifier = Modifier,
                  icon: ImageVector? = null,
                  actionLabel: String? = null,
                  onAction: (() -> Unit)? = null) {
    val m = rememberSebMetrics()
    Column(modifier.fillMaxWidth().sebCardSurface(m).padding(m.l),
        horizontalAlignment = Alignment.CenterHorizontally) {
        if (icon != null) {
            Box(Modifier.size(m.dp(64f)).clip(CircleShape)
                .background(Amber.copy(alpha = 0.13f))
                .border(m.hairline, GoldBorder, CircleShape),
                contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = Amber,
                    modifier = Modifier.size(m.dp(30f)))
            }
            Spacer(Modifier.height(m.m))
        }
        SebFitText(title, m.section, color = TextMain,
            fontWeight = FontWeight.SemiBold, maxLines = 2,
            textAlign = TextAlign.Center)
        Spacer(Modifier.height(m.s))
        SebFitText(body, m.body, color = TextMuted, maxLines = 4,
            textAlign = TextAlign.Center)
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(m.m))
            SebPrimaryButton(actionLabel, onAction)
        }
    }
}

/** Small count/status pill ("3 downloading", "Locked"). */
@Composable
fun SebCountPill(text: String, modifier: Modifier = Modifier) {
    val m = rememberSebMetrics()
    Box(modifier.clip(RoundedCornerShape(m.dp(999f)))
        .background(Amber.copy(alpha = 0.16f))
        .border(m.hairline, GoldBorder, RoundedCornerShape(m.dp(999f)))
        .padding(horizontal = m.dp(10f), vertical = m.dp(5f))) {
        SebFitText(text, m.caption, color = Amber,
            fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

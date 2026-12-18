package com.ksra.sebplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * Text that is measured against its WIDEST string, not its average.
 *
 * Every label in this UI goes through here. If the string does not
 * fit at [maxSize] it steps down by 0.5sp until it does, down to
 * [minSize]; below that it reports a clip instead of ellipsising
 * silently. This is what stops "Continue watching" being cut on one
 * phone and fine on another.
 */
@Composable
fun SebFitText(
    text: String,
    maxSize: TextUnit,
    minSize: TextUnit = (maxSize.value * 0.78f).sp,
    color: Color = TextMain,
    fontWeight: FontWeight? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textAlign: TextAlign? = null,
    maxLines: Int = 1,
    modifier: Modifier = Modifier,
    onClipped: (() -> Unit)? = null,
) {
    var size by remember(text, maxSize) { mutableStateOf(maxSize) }
    Text(
        text = text,
        color = color,
        fontWeight = fontWeight,
        letterSpacing = letterSpacing,
        textAlign = textAlign,
        maxLines = maxLines,
        softWrap = maxLines > 1,
        overflow = TextOverflow.Clip,
        fontSize = size,
        modifier = modifier,
        onTextLayout = { r ->
            if (r.didOverflowWidth && size.value > minSize.value) {
                size = (size.value - 0.5f).coerceAtLeast(minSize.value).sp
            } else if (r.didOverflowWidth) {
                onClipped?.invoke()
            }
        })
}

/**
 * Equal boxes, to the pixel.
 *
 * `Modifier.weight(1f)` on every child is the only way to guarantee
 * that N boxes are exactly the same width at every screen width: no
 * rounding drift, no "the last one is 1px wider".
 */
@Composable
fun EqualRow(
    count: Int,
    gap: Dp,
    modifier: Modifier = Modifier,
    content: @Composable (index: Int, cell: Modifier) -> Unit,
) {
    Row(modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(gap)) {
        repeat(count) { i -> content(i, Modifier.weight(1f)) }
    }
}

/** Thin progress bar used by every card and row that has progress. */
@Composable
fun SebProgress(fraction: Float, m: SebMetrics,
                modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(m.barH)
        .clip(RoundedCornerShape(m.barH))
        .background(TextMuted.copy(alpha = 0.28f))) {
        val f = fraction.coerceIn(0f, 1f)
        if (f > 0f) Box(Modifier.fillMaxWidth(f).height(m.barH)
            .clip(RoundedCornerShape(m.barH)).background(Amber))
    }
}

/** ALL-CAPS kicker: "PICK UP WHERE YOU LEFT OFF". */
@Composable
fun SebKicker(text: String, m: SebMetrics, color: Color = TextMuted) {
    SebFitText(text.uppercase(), m.micro, color = color,
        fontWeight = FontWeight.Medium, letterSpacing = m.kicker)
}

/** Small pill: mode chips and the Simple/Advanced switch. */
@Composable
fun SebPill(text: String, m: SebMetrics, selected: Boolean,
            onClick: () -> Unit) {
    Box(Modifier.height(m.chipH)
        .clip(RoundedCornerShape(m.chipH))
        .background(if (selected) Amber else Card)
        .border(m.hairline, if (selected) Color.Transparent
            else TextMuted.copy(alpha = 0.22f), RoundedCornerShape(m.chipH))
        .clickable(onClick = onClick)
        .padding(horizontal = m.m),
        contentAlignment = Alignment.Center) {
        SebFitText(text, m.label,
            color = if (selected) Color.Black else TextMain,
            fontWeight = if (selected) FontWeight.SemiBold
            else FontWeight.Normal,
            textAlign = TextAlign.Center)
    }
}

/** Circular icon button: back, search, play. Always a 48dp target. */
@Composable
fun SebBubble(m: SebMetrics, filled: Boolean = false,
              onClick: () -> Unit,
              content: @Composable () -> Unit) {
    Box(Modifier.size(m.touch).clip(CircleShape)
        .background(if (filled) Amber else Card)
        .border(m.hairline, if (filled) Color.Transparent
            else TextMuted.copy(alpha = 0.22f), CircleShape)
        .clickable(onClick = onClick),
        contentAlignment = Alignment.Center) { content() }
}

/** Section title with an optional trailing label ("12 in progress ›"). */
@Composable
fun SebSectionTitle(title: String, m: SebMetrics,
                    trailing: String? = null,
                    onTrailing: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically) {
        SebFitText(title, m.section, color = TextMain,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f))
        if (trailing != null) SebFitText(trailing, m.label,
            color = TextMuted, textAlign = TextAlign.End,
            modifier = Modifier.clickable(enabled = onTrailing != null) {
                onTrailing?.invoke()
            })
    }
}

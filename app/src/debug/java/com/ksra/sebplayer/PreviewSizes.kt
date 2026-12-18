package com.ksra.sebplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

/**
 * The size table, rendered at the three phones Shehab tests on.
 *
 * This is the honest alternative to a render-and-fail unit test:
 * Compose cannot fail a build from a composable and this package
 * has no emulator, so the guard that DOES work is (a) these
 * previews, which Android Studio renders at exactly these three
 * sizes and shows any clipped string before a build, and (b)
 * FitText + TextGuard, which reports a clip on the device that has
 * it. Open this file in the IDE and switch between the three
 * previews: every row must read identically, only bigger.
 *
 * Widths are the dp widths of the real devices:
 *   720x1640  @2.0  -> 360 x 820 dp   (Redmi A5)
 *   1080x2400 @2.75 -> 393 x 873 dp
 *   1440x3200 @3.0  -> 480 x 1067 dp
 */
@Composable
private fun SizeSheet(sizes: SebSizes, widthDp: Int) {
    Column(Modifier.fillMaxSize()
        .background(Bg)
        .padding(sizes.gutter),
        verticalArrangement = Arrangement.spacedBy(sizes.s)) {
        Text("${widthDp}dp wide  ·  factor " +
            "%.3f".format(sizes.factor),
            color = Amber, fontSize = sizes.label,
            fontWeight = FontWeight.SemiBold, maxLines = 1)
        SizeLine("display", sizes.display, sizes)
        SizeLine("title", sizes.title, sizes)
        SizeLine("section", sizes.section, sizes)
        SizeLine("rowName", sizes.rowName, sizes)
        SizeLine("body", sizes.body, sizes)
        SizeLine("label", sizes.label, sizes)
        SizeLine("caption", sizes.caption, sizes)
        SizeLine("micro", sizes.micro, sizes)
        Spacer(Modifier.height(sizes.s))
        // A poster row at this scale: nothing may clip, nothing
        // may overlap, the touch target is always >= 48dp.
        Text("Poster row", color = TextMain,
            fontSize = sizes.section, maxLines = 1)
        Row(horizontalArrangement =
            Arrangement.spacedBy(sizes.m)) {
            repeat(3) {
                Column(Modifier.width(sizes.posterW)) {
                    Box(Modifier.width(sizes.posterW)
                        .height(sizes.posterH)
                        .clip(RoundedCornerShape(sizes.rMedium))
                        .background(Card))
                    Spacer(Modifier.height(sizes.xs))
                    FitText("Continue watching",
                        maxSize = sizes.caption,
                        color = TextMain,
                        modifier = Modifier.width(sizes.posterW))
                }
            }
        }
        Spacer(Modifier.height(sizes.s))
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(sizes.s)) {
            Box(Modifier.size(sizes.touch)
                .clip(RoundedCornerShape(sizes.rSmall))
                .background(Amber))
            Text("touch ${dpText(sizes.touch)} · icon " +
                dpText(sizes.icon),
                color = TextMuted, fontSize = sizes.caption,
                maxLines = 1)
        }
    }
}

@Composable
private fun SizeLine(name: String, size: TextUnit,
                     sizes: SebSizes) {
    Row(Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically) {
        Text(name, color = TextMuted,
            fontSize = sizes.micro, maxLines = 1,
            modifier = Modifier.width(sizes.dp(84f)))
        Text("%.1fsp".format(size.value), color = TextMain,
            fontSize = size, maxLines = 1)
    }
}

private fun dpText(d: Dp): String = "%.1fdp".format(d.value)

@Preview(name = "360x820 (720x1640 @2.0)", widthDp = 360,
    heightDp = 820, showBackground = true)
@Composable
private fun Sizes360() = SizeSheet(SebSizes(UiScale.factor(360)), 360)

@Preview(name = "393x873 (1080x2400 @2.75)", widthDp = 393,
    heightDp = 873, showBackground = true)
@Composable
private fun Sizes393() = SizeSheet(SebSizes(UiScale.factor(393)), 393)

@Preview(name = "480x1067 (1440x3200 @3.0)", widthDp = 480,
    heightDp = 1067, showBackground = true)
@Composable
private fun Sizes480() = SizeSheet(SebSizes(UiScale.factor(480)), 480)

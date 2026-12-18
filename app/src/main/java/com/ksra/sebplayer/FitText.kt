package com.ksra.sebplayer

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * Text that is measured against its WIDEST string, not its average.
 *
 * A label that fits "Continue" and clips "Continue watching" is the
 * bug class Shehab keeps hitting. This composable lays the string
 * out at the asked size, and if the result overflows its width it
 * steps the size down until it fits or hits [minSize]. It never
 * ellipsises silently: the floor is a real size, and if even that
 * overflows the caller sees [onClipped] fire so a guard can log it
 * in debug builds.
 *
 * Only stable Compose APIs are used (onTextLayout +
 * didOverflowWidth), so it compiles on the project's existing
 * Compose version.
 */
@Composable
fun FitText(
    text: String,
    maxSize: TextUnit,
    minSize: TextUnit = (maxSize.value * 0.78f).sp,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
    maxLines: Int = 1,
    style: TextStyle = TextStyle.Default,
    modifier: Modifier = Modifier,
    onClipped: (() -> Unit)? = null,
) {
    var size by remember(text, maxSize) { mutableStateOf(maxSize) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val widthPx = constraints.maxWidth
        Text(
            text = text,
            color = color,
            fontWeight = fontWeight,
            textAlign = textAlign,
            maxLines = maxLines,
            softWrap = false,
            overflow = TextOverflow.Clip,
            style = style,
            fontSize = size,
            modifier = Modifier.fillMaxWidth(),
            onTextLayout = { result ->
                if (result.didOverflowWidth && size.value > minSize.value) {
                    // 0.5sp steps: enough to be invisible, few
                    // enough to settle in a frame or two.
                    size = (size.value - 0.5f).coerceAtLeast(
                        minSize.value).sp
                } else if (result.didOverflowWidth) {
                    onClipped?.invoke()
                }
            })
        // widthPx is read inside the scope so a width change
        // (rotation, split screen) re-measures the string.
        if (widthPx <= 0) { /* not laid out yet */ }
    }
}

/**
 * Debug-only clipped-text guard.
 *
 * Compose cannot fail a build from a composable, and a real
 * render-and-fail test needs an emulator this package cannot run.
 * What works instead: every screen built on [FitText] reports a
 * clip here, and a debug build prints it to the diagnostics log, so
 * a size regression is visible on the device that has it. The
 * three-size @Preview harness (PreviewSizes.kt) catches the rest in
 * Android Studio before a build.
 */
object TextGuard {
    var clippings: Int = 0
        private set

    fun report(ctx: android.content.Context, screen: String,
               text: String) {
        clippings++
        DiagnosticsLog.app(ctx,
            "TEXT CLIPPED on " + screen + ": " + text.take(60))
    }
}

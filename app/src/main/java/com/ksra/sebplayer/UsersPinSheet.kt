package com.ksra.sebplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val SebMetrics.keySize: Dp get() = dp(64f)
private val SebMetrics.dot: Dp get() = dp(13f)

/**
 * The users PIN, in the new language.
 *
 * Same behaviour as the old pad (4-8 digits, auto-submit on the
 * 8th, shake on wrong; fingerprint only for the Vault, never
 * for a 4-digit profile PIN, with the PIN as fallback) with
 * three changes: no phone-keypad letters under the digits, the
 * warning text is never clipped, and every size comes from
 * [SebMetrics] while every animation comes from [SebMotion].
 *
 * This is a SHEET: it rises from the bottom over the profile you
 * tapped, so you never lose sight of who you are unlocking.
 */
@Composable
fun UsersPinSheet(
    userName: String,
    pin: String,
    error: String?,
    hint: String?,
    subtitle: String? = null,
    busy: Boolean,
    motion: SebMotion,
    maxLen: Int = 8,
    minLen: Int = 4,
    onPin: (String) -> Unit,
    onSubmit: () -> Unit,
    onFingerprint: (() -> Unit)? = null,
    onCancel: () -> Unit,
) {
    val m = rememberSebMetrics()
    var shake by remember { mutableStateOf(0) }
    LaunchedEffect(error) { if (error != null) shake++ }
    LaunchedEffect(pin) {
        if (pin.length == maxLen && !busy) onSubmit()
    }

    val shakeX by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (shake % 2 == 1) 10f else 0f,
        animationSpec = androidx.compose.animation.core.tween(70),
        label = "pinShake")
    // One page, no scroll: keys/spacing shrink with the height
    // actually available (short/landscape windows included).
    val screenH = androidx.compose.ui.platform.LocalConfiguration
        .current.screenHeightDp.dp
    val compact = screenH < 620.dp
    val veryCompact = screenH < 500.dp
    val keySize = when {
        veryCompact -> 48.dp
        compact -> 54.dp
        else -> m.keySize
    }
    // Profile PINs are exactly 4 digits and never get fingerprint,
    // even if a caller passes a callback by mistake.
    val fingerprint = if (maxLen > 4) onFingerprint else null
    Column(Modifier.fillMaxWidth()
        .offset(
            x = if (error != null) shakeX.dp else 0.dp)
        .clip(RoundedCornerShape(topStart = m.rXl, topEnd = m.rXl))
        .background(Card)
        .padding(if (compact) m.m else m.l),
        horizontalAlignment = Alignment.CenterHorizontally) {

        SebFitText("Unlock $userName", m.title, color = TextMain,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        if (subtitle != null) {
            Spacer(Modifier.height(m.xs))
            SebFitText(subtitle, m.label, color = TextMuted,
                maxLines = 3, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(if (compact) m.xs else m.s))

        // Full text, never clipped.
        val line = error ?: hint ?: "Enter the PIN for this user"
        SebFitText(line, m.label,
            color = if (error != null) Amber else TextMuted,
            maxLines = 3, textAlign = TextAlign.Center)

        Spacer(Modifier.height(if (compact) m.s else m.m))
        // dots
        Row(horizontalArrangement = Arrangement.spacedBy(m.s),
            modifier = Modifier.height(m.touch),
            verticalAlignment = Alignment.CenterVertically) {
            repeat(if (maxLen <= 4) maxLen else pin.length.coerceIn(minLen, maxLen)) { i ->
                Box(Modifier.size(m.dot).clip(CircleShape)
                    .background(if (i < pin.length) Amber
                    else TextMuted.copy(alpha = 0.30f)))
            }
        }
        Spacer(Modifier.height(if (compact) m.s else m.m))

        // 3x4 numeric pad, no letters.
        val rows = listOf(
            listOf("1", "2", "3"), listOf("4", "5", "6"),
            listOf("7", "8", "9"), listOf("", "0", "⌫"))
        rows.forEach { r ->
            Row(horizontalArrangement = Arrangement.spacedBy(m.m)) {
                r.forEach { k ->
                    when {
                        k.isEmpty() -> if (fingerprint != null)
                            Key(m, k, motion, keySize, filled = false,
                                onClick = { if (!busy) fingerprint() }) {
                                Icon(Icons.Filled.Fingerprint,
                                    "Fingerprint", tint = Amber,
                                    modifier = Modifier.size(keySize / 2))
                            } else Spacer(Modifier.size(keySize))
                        k == "⌫" -> Key(m, k, motion, keySize, filled = false,
                            onClick = {
                                if (!busy && pin.isNotEmpty())
                                    onPin(pin.dropLast(1))
                            }) {
                            Icon(Icons.AutoMirrored.Filled.Backspace,
                                "Delete", tint = TextMain,
                                modifier = Modifier.size(keySize / 2))
                        }
                        else -> Key(m, k, motion, keySize, filled = false,
                            onClick = {
                                if (!busy && pin.length < maxLen)
                                    onPin(pin + k)
                            }) {
                            SebFitText(k, m.title, color = TextMain,
                                fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            Spacer(Modifier.height(if (compact) m.xs else m.s))
        }

        Spacer(Modifier.height(if (compact) m.xs else m.s))
        // Submit only when it can succeed; the 8th digit is automatic.
        Box(Modifier.fillMaxWidth().height(m.buttonH)
            .clip(RoundedCornerShape(m.rS))
            .background(if (pin.length >= minLen && !busy) Amber
            else Card)
            .sebPress(motion) {
                if (pin.length >= minLen && !busy) onSubmit()
            },
            contentAlignment = Alignment.Center) {
            if (busy) SebLoading(size = m.touch / 2)
            else SebFitText("Unlock", m.section,
                color = if (pin.length >= minLen) Color.Black
                else TextMuted, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(m.s))
        Box(Modifier.heightIn(min = m.touch).fillMaxWidth()
            .sebPress(motion) { if (!busy) onCancel() },
            contentAlignment = Alignment.Center) {
            SebFitText("Not now", m.label, color = TextMuted)
        }
    }
}

@Composable
private fun Key(m: SebMetrics, label: String, motion: SebMotion,
                keySize: Dp, filled: Boolean, onClick: () -> Unit,
                content: @Composable () -> Unit) {
    Box(Modifier.size(keySize).clip(CircleShape)
        .background(if (filled) Amber else Bg)
        .sebPress(motion, onClick),
        contentAlignment = Alignment.Center) { content() }
}

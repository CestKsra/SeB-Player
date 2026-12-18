package com.ksra.sebplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.delay

/**
 * Auto Next up: ten seconds, then the next episode starts.
 *
 * This file is a countdown and nothing else. It does not touch the
 * player: the player's end-of-item callback (outside the frozen render
 * core) hands [item] in, and this overlay counts down, can be cancelled
 * at any second, and calls [onPlay] only when the count reaches zero.
 *
 * Cancelling is a real cancel: [onDismiss] stops the coroutine with the
 * composable, so nothing plays afterwards.
 */

const val SEB_AUTO_NEXT_SECONDS = 10

@Composable
fun SebAutoNextOverlay(
    item: SebNextUpItem?,
    m: SebMetrics,
    motion: SebMotion,
    onPlay: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (item == null) return
    var seconds by remember(item.episode.file.uri) {
        mutableIntStateOf(SEB_AUTO_NEXT_SECONDS)
    }
    LaunchedEffect(item.episode.file.uri) {
        for (left in SEB_AUTO_NEXT_SECONDS downTo 0) {
            seconds = left
            if (left == 0) { onPlay(); break }
            delay(1000L)
        }
    }
    Box(modifier.fillMaxWidth().padding(m.m), contentAlignment = Alignment.BottomCenter) {
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(m.rS))
                .background(Card)
                .border(m.hairline, TextMuted.copy(alpha = 0.18f), RoundedCornerShape(m.rS))
                .padding(m.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                SebKicker("NEXT UP IN $seconds", m)
                Spacer(Modifier.height(m.dp(2f)))
                SebFitText("${item.film.title} · ${item.episode.code}",
                    m.label, color = TextMain, fontWeight = FontWeight.Medium,
                    maxLines = 1, modifier = Modifier.fillMaxWidth())
                SebFitText(item.episode.name, m.micro, color = TextMuted,
                    maxLines = 1, modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.width(m.s))
            Box(
                Modifier.height(m.buttonH).clip(RoundedCornerShape(m.rS))
                    .background(Amber).sebPress(motion, onPlay)
                    .padding(horizontal = m.m),
                contentAlignment = Alignment.Center,
            ) {
                Text("Play", color = SebSpec.OnAccent, fontSize = m.label,
                    fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            Spacer(Modifier.width(m.s))
            Box(
                Modifier.height(m.buttonH).clip(RoundedCornerShape(m.rS))
                    .border(m.hairline, TextMuted.copy(alpha = 0.40f),
                        RoundedCornerShape(m.rS))
                    .sebPress(motion, onDismiss)
                    .padding(horizontal = m.m),
                contentAlignment = Alignment.Center,
            ) {
                Text("Cancel", color = TextMain, fontSize = m.label,
                    fontWeight = FontWeight.Medium, maxLines = 1)
            }
        }
    }
}

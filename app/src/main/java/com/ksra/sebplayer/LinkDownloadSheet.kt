package com.ksra.sebplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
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

/** What the quality sheet is doing right now. */
sealed interface DlSheetState {
    data object Reading : DlSheetState
    data class Ready(val info: DlInfo) : DlSheetState
    data class Failed(val reason: String) : DlSheetState
    data class Working(val progress: Float, val label: String) :
        DlSheetState
}

/**
 * LINK QUALITY — a sheet, not a page, and not inside the player.
 *
 * It is the download half of the "direct link" gap: the link is
 * already known (it is the item's source), so the sheet shows the
 * real formats with their real sizes and one Download button.
 *
 * The download itself is LinkDownloads.enqueue — the same call the
 * browser section makes. This file adds no downloader.
 */
@Composable
fun LinkDownloadSheet(
    url: String,
    state: DlSheetState,
    motion: SebMotion,
    onPick: (DlOption) -> Unit,
    onDownloadImages: (DlInfo) -> Unit = {},
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val m = rememberSebMetrics()
    var audioOnly by remember { mutableStateOf(false) }

    SebSheet(motion = motion, onDismiss = onDismiss) {
        SebKicker("Download", m)
        Spacer(Modifier.height(m.s))

        when (state) {
            DlSheetState.Reading -> {
                Row(
                    Modifier.fillMaxWidth().height(m.dp(64f)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SebFitText("Reading the link…", m.body,
                        color = TextMuted, maxLines = 1)
                }
                SebThinBar(-1f, m, motion)
            }

            is DlSheetState.Failed -> {
                SebFitText(state.reason, m.body, color = TextMain,
                    maxLines = 3)
                Spacer(Modifier.height(m.m))
                Box(
                    Modifier.fillMaxWidth().height(m.buttonH)
                        .clip(RoundedCornerShape(m.rS))
                        .background(Amber)
                        .sebPress(motion, onRetry),
                    contentAlignment = Alignment.Center,
                ) {
                    SebFitText("Try again", m.section,
                        color = Color.Black,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center, maxLines = 1)
                }
            }

            is DlSheetState.Working -> {
                SebFitText(state.label, m.body, color = TextMain,
                    maxLines = 1)
                Spacer(Modifier.height(m.s))
                SebThinBar(state.progress, m, motion)
            }

            is DlSheetState.Ready -> {
                val info = state.info
                SebFitText(info.title, m.section, color = TextMain,
                    fontWeight = FontWeight.SemiBold, maxLines = 2)
                if (info.uploader.isNotBlank()) {
                    Spacer(Modifier.height(m.xs))
                    SebFitText(info.uploader, m.micro, color = TextMuted,
                        maxLines = 1)
                }
                Spacer(Modifier.height(m.m))

                // Video / Audio switch: two pills, same as everywhere.
                Row(horizontalArrangement =
                    androidx.compose.foundation.layout.Arrangement
                        .spacedBy(m.s)) {
                    SebPill("Video", m, selected = !audioOnly) {
                        audioOnly = false
                    }
                    SebPill("Audio", m, selected = audioOnly) {
                        audioOnly = true
                    }
                }

                Spacer(Modifier.height(m.m))
                val options = if (audioOnly) info.audio else info.video
                if (options.isEmpty()) {
                    SebFitText("No formats for this link.", m.body,
                        color = TextMuted, maxLines = 2)
                } else {
                    options.forEach { o ->
                        Row(
                            Modifier.fillMaxWidth()
                                .height(m.dp(56f))
                                .clip(RoundedCornerShape(m.rM))
                                .background(Card)
                                .border(m.hairline,
                                    TextMuted.copy(alpha = 0.18f),
                                    RoundedCornerShape(m.rM))
                                .sebPress(motion) { onPick(o) }
                                .padding(horizontal = m.m),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                SebFitText(o.label, m.body,
                                    color = TextMain,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1)
                                if (o.detail.isNotBlank()) {
                                    Spacer(Modifier.height(m.xs))
                                    SebFitText(o.detail, m.micro,
                                        color = TextMuted, maxLines = 1)
                                }
                            }
                            Spacer(Modifier.width(m.s))
                            SebFitText(o.sizeLabel, m.micro, color = Amber,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1)
                        }
                        Spacer(Modifier.height(m.s))
                    }
                }

                // Images row: carousel slides download through
                // downloadImages (the sheet used to show no way
                // to get them at all from this entry point).
                if (info.images.isNotEmpty()) {
                    Spacer(Modifier.height(m.s))
                    Row(
                        Modifier.fillMaxWidth()
                            .height(m.dp(56f))
                            .clip(RoundedCornerShape(m.rM))
                            .background(Card)
                            .border(m.hairline,
                                TextMuted.copy(alpha = 0.18f),
                                RoundedCornerShape(m.rM))
                            .sebPress(motion) {
                                onDownloadImages(info) }
                            .padding(horizontal = m.m),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            SebFitText(
                                "Images · ${info.images.size}",
                                m.body, color = TextMain,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1)
                            Spacer(Modifier.height(m.xs))
                            SebFitText("Download all slides",
                                m.micro, color = TextMuted,
                                maxLines = 1)
                        }
                        Spacer(Modifier.width(m.s))
                        SebFitText(info.imagesTotalLabel(),
                            m.micro, color = Amber,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1)
                    }
                }

                if (info.subtitles.isNotEmpty()) {
                    Spacer(Modifier.height(m.xs))
                    SebFitText(
                        "Subtitles included · ${info.subtitles.size}",
                        m.micro, color = TextMuted, maxLines = 1)
                }
            }
        }

        Spacer(Modifier.height(m.xs))
        SebFitText(url, m.micro, color = TextMuted.copy(alpha = 0.7f),
            maxLines = 1)
    }
}

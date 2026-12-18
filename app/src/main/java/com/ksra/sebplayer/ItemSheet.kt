package com.ksra.sebplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign

/**
 * The detail sheet, exactly the approved look:
 *
 *   poster | title / meta / remaining / badges
 *   amber primary button
 *   description
 *   SOURCES      three equal cards
 *   SUBTITLES    one row, with Fix
 *   MORE LIKE THIS  three posters
 *
 * It owns no data and no Store call. Every tap goes out through one
 * of the callbacks, and the state it draws comes from above
 * (hoisted). No ViewModel, and nothing here reaches the player.
 */
@Composable
fun ItemSheet(
    item: SebItemDetail,
    motion: SebMotion,
    onPlay: (String) -> Unit,
    onAddSource: (SebSourceKind) -> Unit,
    onPickSubtitle: (String) -> Unit,
    onFixSubtitle: () -> Unit,
    onOpenItem: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val m = rememberSebMetrics()

    SebSheet(motion = motion, onDismiss = onDismiss) {

        // ---- poster + title + meta + badges ----------------------
        Row(Modifier.fillMaxWidth()) {
            Box(
                Modifier.width(m.dp(74f))
                    .aspectRatio(1f / 1.4f)
                    .clip(RoundedCornerShape(m.rS))
                    .background(Card),
            ) {
                Art(item.art, Modifier.fillMaxWidth()
                    .aspectRatio(1f / 1.4f))
            }
            Spacer(Modifier.width(m.m))
            Column(Modifier.weight(1f)) {
                SebFitText(
                    text = item.title,
                    maxSize = m.cardTitle,
                    color = TextMain,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                )
                val meta = item.metaLine
                if (meta != null) {
                    Spacer(Modifier.height(m.xs))
                    SebFitText(meta, m.label, color = TextMuted,
                        maxLines = 1)
                }
                val left = item.remaining
                if (left != null) {
                    Spacer(Modifier.height(m.xs))
                    SebFitText(left, m.label, color = Amber,
                        fontWeight = FontWeight.Medium, maxLines = 1)
                }
                if (item.badges.isNotEmpty()) {
                    Spacer(Modifier.height(m.s))
                    BadgeRow(item.badges, m)
                }
            }
        }

        // ---- the one amber button -------------------------------
        Spacer(Modifier.height(m.m))
        val primarySource =
            item.selected ?: SebSourceKind.DEVICE
        Row(
            Modifier.fillMaxWidth()
                .height(m.buttonH)
                .clip(RoundedCornerShape(m.rS))
                .background(Amber)
                .sebPress(motion) { onPlay(item.sourceId(primarySource)) }
                .padding(horizontal = m.m),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.PlayArrow, null,
                tint = Color.Black,
                modifier = Modifier.size(m.dp(20f)),
            )
            Spacer(Modifier.width(m.s))
            SebFitText(
                text = item.primaryLabel,
                maxSize = m.section,
                color = Color.Black,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
        }

        // ---- description ----------------------------------------
        if (item.description.isNotBlank()) {
            Spacer(Modifier.height(m.m))
            SebFitText(
                text = item.description,
                maxSize = m.body,
                color = TextMuted,
                maxLines = 6,
                textAlign = TextAlign.Start,
            )
        }

        // ---- SOURCES --------------------------------------------
        Spacer(Modifier.height(m.l))
        SebKicker("Sources", m)
        Spacer(Modifier.height(m.s))
        EqualRow(count = 3, gap = m.s) { i, cell ->
            val kind = SebSourceKind.values()[i]
            val state = item.sources[kind] ?: SebSourceState.None
            SourceCard(
                look = sourceLook(kind, state, item.selected == kind),
                m = m, motion = motion, cell = cell,
                onTap = {
                    if (state is SebSourceState.Found) {
                        onPlay(item.sourceId(kind))
                    } else {
                        onAddSource(kind)
                    }
                },
            )
        }

        // ---- SUBTITLES ------------------------------------------
        Spacer(Modifier.height(m.l))
        SebKicker("Subtitles", m)
        Spacer(Modifier.height(m.s))
        SubtitleRow(
            info = item.subtitle, m = m, motion = motion,
            onPick = onPickSubtitle, onFix = onFixSubtitle,
        )

        // ---- MORE LIKE THIS -------------------------------------
        if (item.more.isNotEmpty()) {
            Spacer(Modifier.height(m.l))
            SebKicker("More like this", m)
            Spacer(Modifier.height(m.s))
            EqualRow(count = 3, gap = m.s) { i, cell ->
                val rel = item.more.getOrNull(i)
                if (rel == null) {
                    Spacer(cell)
                } else {
                    SebStagger(i, motion) {
                        Column(cell.sebPress(motion) {
                            onOpenItem(rel.id)
                        }) {
                            Box(
                                Modifier.fillMaxWidth()
                                    .aspectRatio(1f / 1.4f)
                                    .clip(RoundedCornerShape(m.rS))
                                    .background(Card),
                            ) {
                                Art(rel.art, Modifier.fillMaxWidth()
                                    .aspectRatio(1f / 1.4f))
                            }
                            Spacer(Modifier.height(m.s))
                            SebFitText(rel.title, m.caption,
                                color = TextMain, maxLines = 1)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(m.s))
    }
}

/**
 * Badges. Natural width while they fit; when they do not, they share
 * what is left and the text steps down. Never a silent ellipsis.
 */
@Composable
private fun BadgeRow(badges: List<String>, m: SebMetrics) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(m.s),
    ) {
        badges.forEach { b ->
            Box(
                Modifier.weight(1f, fill = false)
                    .height(m.dp(28f))
                    .clip(RoundedCornerShape(m.dp(14f)))
                    .background(Card)
                    .padding(horizontal = m.s),
                contentAlignment = Alignment.Center,
            ) {
                SebFitText(b, m.caption, color = TextMuted, maxLines = 1)
            }
        }
    }
}

/** One of the three source cards. Same size in every state. */
@Composable
private fun SourceCard(
    look: SourceLook,
    m: SebMetrics,
    motion: SebMotion,
    cell: Modifier,
    onTap: () -> Unit,
) {
    Column(
        cell.height(m.dp(78f))
            .clip(RoundedCornerShape(m.rM))
            .background(look.tint)
            .border(m.hairline, look.borderColor,
                RoundedCornerShape(m.rM))
            .sebPress(motion, onTap)
            .padding(horizontal = m.s, vertical = m.s),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SebFitText(
            text = look.title,
            maxSize = m.label,
            color = look.titleColor,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(m.xs))
        SebFitText(
            text = look.sub,
            maxSize = m.micro,
            color = TextMuted,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
        if (look.bar != null) {
            Spacer(Modifier.height(m.xs))
            SebThinBar(look.bar, m, motion)
        }
    }
}

/** Subtitles: state on the left, the action in amber on the right. */
@Composable
private fun SubtitleRow(
    info: SebSubtitleInfo?,
    m: SebMetrics,
    motion: SebMotion,
    onPick: (String) -> Unit,
    onFix: () -> Unit,
) {
    val label = if (info == null) "No subtitles"
    else "${info.language} · ${info.state}"
    val action = if (info == null) "Add" else "Fix"

    Row(
        Modifier.fillMaxWidth()
            .height(m.dp(56f))
            .clip(RoundedCornerShape(m.rM))
            .background(Card)
            .sebPress(motion) { onFix() }
            .padding(horizontal = m.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SebFitText(label, m.body, color = TextMain,
            modifier = Modifier.weight(1f), maxLines = 1)
        Spacer(Modifier.width(m.s))
        SebFitText(action, m.label, color = Amber,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End)
        Spacer(Modifier.width(m.xs))
        Icon(
            Icons.Filled.PlayArrow, null,
            tint = Amber,
            modifier = Modifier.size(m.dp(14f)),
        )
    }
}

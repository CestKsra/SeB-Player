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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign

/**
 * Sources, in full.
 *
 * The detail sheet shows three cards: a glance. This sheet is where
 * a source is added, chosen, waited on and retried. Same models,
 * same look function, same motion.
 *
 * Callbacks: the four you fixed (onPlay, onAddSource, onPickSubtitle
 * is not used here, onFixSubtitle is not used here) plus three with
 * defaults, because the pasted text and cancel/retry have nowhere
 * else to go:
 *   onSubmitSource(kind, value)  the magnet or the URL leaves here
 *   onCancelAdd(kind)            stop what is running
 *   onRetry(kind)                try the same thing again
 */
@Composable
fun SourcesSheet(
    item: SebItemDetail,
    motion: SebMotion,
    focus: SebSourceKind? = null,
    onPlay: (String) -> Unit,
    onAddSource: (SebSourceKind) -> Unit,
    onSubmitSource: (SebSourceKind, String) -> Unit = { k, _ ->
        onAddSource(k)
    },
    onCancelAdd: (SebSourceKind) -> Unit = {},
    onRetry: (SebSourceKind) -> Unit = { onAddSource(it) },
    onDismiss: () -> Unit,
) {
    val m = rememberSebMetrics()
    var text by remember(focus) { mutableStateOf("") }
    var error by remember(focus) { mutableStateOf<String?>(null) }

    SebSheet(motion = motion, onDismiss = onDismiss) {

        // ---- which item are we adding to -------------------------
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.width(m.rowThumb)
                    .aspectRatio(1f / 1.4f)
                    .clip(RoundedCornerShape(m.rS))
                    .background(Card),
            ) {
                Art(item.art, Modifier.fillMaxWidth()
                    .aspectRatio(1f / 1.4f))
            }
            Spacer(Modifier.width(m.m))
            Column(Modifier.weight(1f)) {
                SebFitText(item.title, m.body, color = TextMain,
                    fontWeight = FontWeight.SemiBold, maxLines = 1)
                val meta = item.metaLine
                if (meta != null) {
                    Spacer(Modifier.height(m.xs))
                    SebFitText(meta, m.micro, color = TextMuted,
                        maxLines = 1)
                }
            }
        }

        // ---- the three sources, one row each ---------------------
        Spacer(Modifier.height(m.m))
        SebSourceKind.values().forEach { kind ->
            val state = item.sources[kind] ?: SebSourceState.None
            val look = sourceLook(kind, state, item.selected == kind)
            SourceRow(
                kind = kind,
                look = look,
                state = state,
                isSelected = item.selected == kind,
                m = m,
                motion = motion,
                onPlay = { onPlay(item.sourceId(kind)) },
                onAdd = { onAddSource(kind) },
                onCancel = { onCancelAdd(kind) },
                onRetry = { onRetry(kind) },
            )
            Spacer(Modifier.height(m.s))
        }

        // ---- add a source ---------------------------------------
        Spacer(Modifier.height(m.m))
        SebKicker("Add a source", m)
        Spacer(Modifier.height(m.s))
        EqualRow(count = 3, gap = m.s) { i, cell ->
            val kind = SebSourceKind.values()[i]
            val label = when (kind) {
                SebSourceKind.DEVICE -> "Pick a file"
                SebSourceKind.TORRENT -> "Magnet"
                SebSourceKind.LINK -> "Link"
            }
            Box(
                cell.height(m.buttonH)
                    .clip(RoundedCornerShape(m.rM))
                    .background(Card)
                    .border(
                        m.hairline,
                        if (focus == kind) Amber
                        else TextMuted.copy(alpha = 0.18f),
                        RoundedCornerShape(m.rM),
                    )
                    .sebPress(motion) { onAddSource(kind) },
                contentAlignment = Alignment.Center,
            ) {
                SebFitText(label, m.label, color = TextMain,
                    textAlign = TextAlign.Center, maxLines = 1)
            }
        }

        // ---- the paste field, only when a kind is focused --------
        if (focus != null && focus != SebSourceKind.DEVICE) {
            Spacer(Modifier.height(m.m))
            val hint = if (focus == SebSourceKind.TORRENT)
                "Paste a magnet link" else "Paste a link"
            Box(
                Modifier.fillMaxWidth()
                    .height(m.buttonH)
                    .clip(RoundedCornerShape(m.rM))
                    .background(Card)
                    .border(
                        m.hairline,
                        if (error != null) Amber.copy(alpha = 0.55f)
                        else TextMuted.copy(alpha = 0.22f),
                        RoundedCornerShape(m.rM),
                    )
                    .padding(horizontal = m.m),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (text.isEmpty()) {
                    SebFitText(hint, m.body,
                        color = TextMuted.copy(alpha = 0.70f),
                        maxLines = 1)
                }
                BasicTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        error = null
                    },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = TextMain,
                        fontSize = m.body,
                    ),
                    cursorBrush = SolidColor(Amber),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            val message = error
            if (message != null) {
                Spacer(Modifier.height(m.xs))
                SebFitText(message, m.micro, color = TextMuted,
                    maxLines = 2)
            }
            Spacer(Modifier.height(m.s))
            Box(
                Modifier.fillMaxWidth()
                    .height(m.buttonH)
                    .clip(RoundedCornerShape(m.rS))
                    .background(
                        if (text.isBlank()) Card else Amber,
                    )
                    .sebPress(motion) {
                        val v = text.trim()
                        val why = validateSource(focus, v)
                        if (why != null) {
                            error = why
                        } else {
                            onSubmitSource(focus, v)
                            text = ""
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                SebFitText(
                    text = if (text.isBlank()) "Waiting for the text"
                    else "Add",
                    maxSize = m.section,
                    color = if (text.isBlank()) TextMuted else Color.Black,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
            }
        }

        Spacer(Modifier.height(m.s))
    }
}

/** One source, in full: what it is, what it is doing, what you can do. */
@Composable
private fun SourceRow(
    kind: SebSourceKind,
    look: SourceLook,
    state: SebSourceState,
    isSelected: Boolean,
    m: SebMetrics,
    motion: SebMotion,
    onPlay: () -> Unit,
    onAdd: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
) {
    val detail = when (state) {
        is SebSourceState.Found -> state.detail
        SebSourceState.Searching -> "Looking for it…"
        SebSourceState.None -> "Nothing found"
        SebSourceState.NeedsMagnet -> "No magnet yet"
        SebSourceState.NeedsUrl -> "No link yet"
        is SebSourceState.Adding -> {
            val pct = (state.progress * 100).toInt()
            if (state.rate.isBlank()) "Adding… $pct%"
            else "Adding… $pct% · ${state.rate}"
        }
        is SebSourceState.Failed -> state.reason
    }

    val action = when (state) {
        is SebSourceState.Found ->
            if (isSelected) "Playing" else "Play"
        SebSourceState.Searching -> "Cancel"
        SebSourceState.None -> "Add"
        SebSourceState.NeedsMagnet -> "Add magnet"
        SebSourceState.NeedsUrl -> "Add link"
        is SebSourceState.Adding -> "Cancel"
        is SebSourceState.Failed -> "Retry"
    }

    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(m.rM))
            .background(look.tint)
            .border(m.hairline, look.borderColor,
                RoundedCornerShape(m.rM))
            .padding(horizontal = m.m, vertical = m.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            SebFitText(look.title, m.body, color = look.titleColor,
                fontWeight = FontWeight.Medium, maxLines = 1)
            Spacer(Modifier.height(m.xs))
            SebFitText(detail, m.micro, color = TextMuted,
                maxLines = 2)
            if (look.bar != null) {
                Spacer(Modifier.height(m.s))
                SebThinBar(look.bar, m, motion)
            }
        }
        Spacer(Modifier.width(m.m))
        Box(
            Modifier.height(m.chipH)
                .clip(RoundedCornerShape(m.chipH))
                .background(
                    if (isSelected && state is SebSourceState.Found)
                        Amber.copy(alpha = 0.14f) else Card,
                )
                .sebPress(motion) {
                    when (state) {
                        is SebSourceState.Found -> onPlay()
                        SebSourceState.Searching -> onCancel()
                        is SebSourceState.Adding -> onCancel()
                        is SebSourceState.Failed -> onRetry()
                        else -> onAdd()
                    }
                }
                .padding(horizontal = m.m),
            contentAlignment = Alignment.Center,
        ) {
            SebFitText(
                text = action,
                maxSize = m.label,
                color = if (state is SebSourceState.Found) Amber
                else TextMain,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

/** The only two things a person can paste, and what is wrong with it. */
private fun validateSource(kind: SebSourceKind, value: String): String? {
    if (value.isBlank()) return "Nothing pasted yet."
    return when (kind) {
        SebSourceKind.TORRENT ->
            if (!value.startsWith("magnet:?"))
                "That is not a magnet link." else null
        SebSourceKind.LINK ->
            if (!value.startsWith("http://") &&
                !value.startsWith("https://")
            ) "A link starts with http or https." else null
        SebSourceKind.DEVICE -> null
    }
}

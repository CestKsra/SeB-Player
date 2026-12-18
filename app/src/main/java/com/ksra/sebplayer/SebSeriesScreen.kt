package com.ksra.sebplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight

/**
 * One show, opened from its folder card.
 *
 * Header: poster, title, "2021 · 2 seasons · 12 episodes", the rating
 * when there is one, Play/Resume (same progress value as everywhere
 * else) and My list.
 *
 * Then the seasons, as chips, and the episodes of the selected season:
 * number, the episode's own title, its synopsis, its duration from the
 * local file, and its state. Every row here is playable, because a row
 * for an episode he does not have would be a dead tap.
 *
 * The series' own screen keeps the same one margin, one radius and one
 * amber rule as the mode it opens from.
 */
@Composable
fun SebSeriesScreen(
    film: SebFilm,
    listOn: Boolean,
    m: SebMetrics,
    motion: SebMotion,
    onPlay: (VideoItem) -> Unit,
    onInfo: () -> Unit,
    onToggleList: () -> Unit,
    onBack: () -> Unit,
    selectedMode: SebMode = SebMode.FILMS,
    onSelectMode: (SebMode) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val poster = sebArt(ctx, film.type, film.title, film.year, large = true)
    var season by remember(film.key) {
        mutableIntStateOf(
            film.seasons.firstOrNull { it.watched < it.episodes.size }?.number
                ?: film.seasons.firstOrNull()?.number ?: 1
        )
    }
    val current = film.seasons.firstOrNull { it.number == season }
        ?: film.seasons.firstOrNull()

    Column(modifier.fillMaxSize().background(Bg)) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            item(key = "head") {
                Column(Modifier.fillMaxWidth().padding(m.m)) {
                    Row {
                        Box(
                            Modifier.width(m.dp(88f)).height(m.dp(88f) * 1.4f)
                                .clip(RoundedCornerShape(m.rS))
                                .border(m.hairline, TextMuted.copy(alpha = 0.18f),
                                    RoundedCornerShape(m.rS))
                                .background(Card),
                        ) {
                            Art(poster, Modifier.fillMaxWidth().height(m.dp(88f) * 1.4f))
                        }
                        Spacer(Modifier.width(m.m))
                        Column(Modifier.weight(1f)) {
                            Text(film.title, color = TextMain, fontSize = m.cardTitle,
                                fontWeight = FontWeight.SemiBold, maxLines = 2)
                            Spacer(Modifier.height(m.xs))
                            Text(
                                buildString {
                                    film.year?.let { append(it) }
                                    if (film.seasons.size > 1) {
                                        if (isNotEmpty()) append(" · ")
                                        append(film.seasons.size).append(" seasons")
                                    }
                                    if (isNotEmpty()) append(" · ")
                                    append(film.episodeCount)
                                        .append(if (film.episodeCount == 1) " episode" else " episodes")
                                },
                                color = TextMuted, fontSize = m.micro, maxLines = 1,
                            )
                            if (film.hasRating) {
                                Spacer(Modifier.height(m.xs))
                                SebRatingPill(film.rating!!, m)
                            }
                        }
                    }
                    Spacer(Modifier.height(m.m))
                    Row(horizontalArrangement = Arrangement.spacedBy(m.s)) {
                        Box(
                            Modifier.weight(1f).height(m.buttonH)
                                .clip(RoundedCornerShape(m.rS)).background(Amber)
                                .sebPress(motion) {
                                    (film.resumeFile ?: film.files.firstOrNull())
                                        ?.let(onPlay)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (film.progress > 0.02f && film.progress < 0.95f) "Resume" else "Play",
                                color = SebSpec.OnAccent, fontSize = m.label,
                                fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                        SebPillButton(
                            label = if (listOn) "In My list" else "My list",
                            selected = listOn, m = m, motion = motion,
                            onClick = onToggleList)
                        SebPillButton(
                            label = "Info", selected = false, m = m, motion = motion,
                            onClick = onInfo)
                    }
                    if (film.seasons.size > 1) {
                        Spacer(Modifier.height(m.m))
                        Row(horizontalArrangement = Arrangement.spacedBy(m.s)) {
                            film.seasons.forEach { s ->
                                SebPillButton(
                                    label = s.label,
                                    selected = s.number == season,
                                    m = m, motion = motion,
                                    onClick = { season = s.number })
                            }
                        }
                    }
                    Spacer(Modifier.height(m.m))
                }
            }
            if (current != null) {
                items(current.episodes.size) { index ->
                    val ep = current.episodes[index]
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = m.m, vertical = m.xs)
                            .clip(RoundedCornerShape(m.rS))
                            .sebPress(motion) { onPlay(ep.file) }
                            .padding(m.s),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(ep.code, color = TextMuted, fontSize = m.micro,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.width(m.dp(40f)))
                        Spacer(Modifier.width(m.s))
                        Column(Modifier.weight(1f)) {
                            SebFitText(ep.name, m.label, color = TextMain,
                                fontWeight = FontWeight.Medium, maxLines = 1,
                                modifier = Modifier.fillMaxWidth())
                            ep.overview?.let { line ->
                                Spacer(Modifier.height(m.dp(2f)))
                                SebFitText(line, m.micro, color = TextMuted,
                                    maxLines = 2, modifier = Modifier.fillMaxWidth())
                            }
                            Spacer(Modifier.height(m.dp(3f)))
                            Text("${ep.runtimeMin} min · ${ep.stateLabel}",
                                color = TextMuted, fontSize = m.micro, maxLines = 1)
                            if (ep.fraction > 0.02f && !ep.watched) {
                                Spacer(Modifier.height(m.dp(4f)))
                                SebCardProgress(ep.fraction, m,
                                    Modifier.fillMaxWidth(0.6f))
                            }
                        }
                    }
                }
            }
            item(key = "tail") { Spacer(Modifier.height(m.l)) }
        }
        SebBottomBar(
            selected = selectedMode,
            onSelect = { mode ->
                if (mode == selectedMode) onBack() else onSelectMode(mode) },
            m = m, motion = motion,
        )
    }
}

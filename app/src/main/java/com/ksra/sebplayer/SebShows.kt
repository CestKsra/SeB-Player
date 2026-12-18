package com.ksra.sebplayer

import androidx.compose.foundation.background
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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign

/**
 * FILMS, ONE ROW PER SHOW.
 *
 * The library is not wrong: every file is a VideoItem and episodes
 * carry show / season / episode (Library.kt:9-25, isEpisode at 24,
 * parseEpisode at 129, Kind.Series at 782). The Films screen was
 * rendering the flat list, so eight Loki episodes became eight
 * "films", each "Not started".
 *
 * This file groups that same list by show. It reads nothing new and
 * changes no model: one function over the list the screen already
 * has, plus two composables (the show row and its episode list).
 */
data class SebShow(
    val key: String,
    val title: String,
    val year: Int?,
    val season: Int?,
    val episodes: List<VideoItem>,
    val watched: Int,
    val fraction: Float,
) {
    /** "S1 · 8 episodes" */
    val countLabel: String
        get() = buildString {
            append("S").append(season ?: 1)
            append(" · ").append(episodes.size)
            append(if (episodes.size == 1) " episode" else " episodes")
        }

    /** "Not started" / "3 of 8" / "Watched" */
    val stateLabel: String
        get() = when {
            watched <= 0 -> "Not started"
            watched >= episodes.size -> "Watched"
            else -> "$watched of ${episodes.size}"
        }
}

/**
 * Groups a flat library list into shows.
 *
 * A file with a show name joins that show; a plain film stays its
 * own single-episode entry. [watchedOf] returns 0f..1f per file and
 * defaults to 0 so the list still renders before progress is read.
 * Order is newest first, by the newest episode in each show.
 */
fun sebShows(
    videos: List<VideoItem>,
    watchedOf: (VideoItem) -> Float = { 0f },
): List<SebShow> {
    val groups = LinkedHashMap<String, MutableList<VideoItem>>()
    videos.forEach { v ->
        val key = if (v.isEpisode) (v.show ?: v.title) else v.title
        groups.getOrPut(key) { mutableListOf() }.add(v)
    }
    return groups.map { (key, list) ->
        val eps = list.sortedWith(
            compareBy({ it.season ?: 1 }, { it.episode ?: 0 }))
        val fracs = eps.map { watchedOf(it).coerceIn(0f, 1f) }
        val watched = fracs.count { it >= 0.9f }
        SebShow(
            key = key,
            title = key,
            year = eps.firstOrNull()?.year,
            season = eps.firstOrNull { it.season != null }?.season,
            episodes = eps,
            watched = watched,
            fraction = if (fracs.isEmpty()) 0f
            else fracs.sum() / fracs.size,
        )
    }.sortedByDescending { s ->
        s.episodes.maxOfOrNull { it.dateAdded } ?: 0L
    }
}

/** One show: poster, name, "S1 · 8 episodes", progress. */
@Composable
fun SebShowRow(
    show: SebShow,
    art: ImageBitmap?,
    m: SebMetrics,
    motion: SebMotion,
    onOpen: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(m.dp(80f))
            .clip(RoundedCornerShape(m.rM))
            .background(Card)
            .sebPress(motion, onOpen)
            .padding(horizontal = m.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.width(m.rowThumb)
                .aspectRatio(1f / 1.4f)
                .clip(RoundedCornerShape(m.rS))
                .background(Bg),
        ) {
            Art(art, Modifier.fillMaxWidth().aspectRatio(1f / 1.4f))
        }
        Spacer(Modifier.width(m.m))
        Column(Modifier.weight(1f)) {
            SebFitText(show.title, m.body, color = TextMain,
                fontWeight = FontWeight.SemiBold, maxLines = 1)
            Spacer(Modifier.height(m.xs))
            SebFitText(show.countLabel, m.micro, color = TextMuted,
                maxLines = 1)
            if (show.fraction > 0.02f) {
                Spacer(Modifier.height(m.xs))
                Box(
                    Modifier.fillMaxWidth(0.6f).height(m.barH)
                        .clip(RoundedCornerShape(m.barH))
                        .background(TextMuted.copy(alpha = 0.20f)),
                ) {
                    Box(
                        Modifier.fillMaxWidth(show.fraction)
                            .height(m.barH)
                            .clip(RoundedCornerShape(m.barH))
                            .background(Amber),
                    )
                }
            }
        }
        Spacer(Modifier.width(m.s))
        SebFitText(show.stateLabel, m.micro, color = TextMuted,
            textAlign = TextAlign.End, maxLines = 1)
    }
}

/** The episodes of one show, in season/episode order. */
@Composable
fun SebEpisodeList(
    show: SebShow,
    watchedOf: (VideoItem) -> Float,
    m: SebMetrics,
    motion: SebMotion,
    onPlay: (VideoItem) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        SebKicker("${show.title} · ${show.countLabel}", m)
        Spacer(Modifier.height(m.s))
        show.episodes.forEachIndexed { i, ep ->
            SebStagger(i, motion) {
                Row(
                    Modifier.fillMaxWidth().height(m.dp(56f))
                        .clip(RoundedCornerShape(m.rS))
                        .sebPress(motion) { onPlay(ep) }
                        .padding(horizontal = m.m),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SebFitText(
                        "S${ep.season ?: 1}E${ep.episode ?: (i + 1)}",
                        m.label, color = Amber,
                        fontWeight = FontWeight.Medium)
                    Spacer(Modifier.width(m.m))
                    SebFitText(ep.title, m.body, color = TextMain,
                        modifier = Modifier.weight(1f), maxLines = 1)
                    SebFitText(
                        if (watchedOf(ep) >= 0.9f) "Watched"
                        else if (watchedOf(ep) > 0.02f) "Watching"
                        else "Not started",
                        m.micro, color = TextMuted,
                        textAlign = TextAlign.End, maxLines = 1)
                }
            }
        }
    }
}

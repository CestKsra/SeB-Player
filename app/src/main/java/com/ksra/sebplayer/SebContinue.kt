package com.ksra.sebplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Continue watching and Next up.
 *
 * Both read the same numbers the player writes: Store.Progress per file,
 * and Store.watchedSet for anything finished. Neither invents progress,
 * and neither shows a card for something that has not been started.
 *
 * Continue watching: one entry per title, at its most recently played
 * file, newest first, only while it is between 2% and 95% (below that he
 * has not really started, above it the store has already marked it
 * watched and removed it).
 *
 * Next up: the episode after the last one he touched, and only when that
 * episode is actually on the device. A series whose episodes are all
 * watched has no Next up, and a series with no episode list has no Next
 * up either - it degrades to nothing rather than to a guess.
 */

data class SebContinueItem(
    val film: SebFilm,
    val file: VideoItem,
    val fraction: Float,
    val minutesLeft: Int,
    val updatedAt: Long,
) {
    val leftLabel: String
        get() = if (minutesLeft <= 0) "almost done" else "$minutesLeft min left"
}

data class SebNextUpItem(
    val film: SebFilm,
    val episode: SebEpisodeRow,
) {
    /** "Loki · S1E3" */
    val title: String get() = "${film.title} · ${episode.code}"
}

/** Newest first, one card per title. */
fun sebContinueWatching(
    films: List<SebFilm>,
    progress: Map<String, Store.Progress>,
    limit: Int = 12,
): List<SebContinueItem> {
    val out = ArrayList<SebContinueItem>()
    films.forEach { film ->
        var best: SebContinueItem? = null
        film.files.forEachIndexed { i, file ->
            val p = progress[file.uri.toString()] ?: return@forEachIndexed
            if (p.durMs <= 0L) return@forEachIndexed
            val f = (p.posMs.toFloat() / p.durMs.toFloat()).coerceIn(0f, 1f)
            if (f <= 0.02f || f >= 0.95f) return@forEachIndexed
            val left = (((1f - f) * p.durMs) / 60_000f).toInt().coerceAtLeast(1)
            if (best == null || p.updatedAt > best!!.updatedAt) {
                best = SebContinueItem(film, file, f, left, p.updatedAt)
            }
        }
        best?.let { out.add(it) }
    }
    return out.sortedByDescending { it.updatedAt }.take(limit)
}

/**
 * The episode to play next in a series, or null.
 *
 * "Last touched" is the furthest episode with any progress or a watched
 * mark; Next up is the first episode after it that is not watched. If he
 * watched out of order, the furthest one wins, which is what a viewer
 * means by "next".
 */
fun sebNextUp(film: SebFilm): SebNextUpItem? {
    if (!film.isSeries) return null
    val flat = film.seasons.flatMap { it.episodes }
    if (flat.isEmpty()) return null
    val lastTouched = flat.indexOfLast { it.fraction > 0.02f || it.watched }
    if (lastTouched < 0) return null
    val next = flat.drop(lastTouched + 1).firstOrNull { !it.watched } ?: return null
    return SebNextUpItem(film, next)
}

/** The best Next up across the library: the most recently watched show. */
fun sebNextUpOverall(films: List<SebFilm>): SebNextUpItem? =
    films.filter { it.isSeries }
        .sortedByDescending { it.lastPlayedAt }
        .firstNotNullOfOrNull { sebNextUp(it) }

/** The Next up row: a wide row with a play control, one tap to resume. */
@Composable
fun SebNextUpRow(
    item: SebNextUpItem,
    m: SebMetrics,
    motion: SebMotion,
    onPlay: () -> Unit,
) {
    val ctx = LocalContext.current
    val still = sebArt(ctx, item.film.type, item.film.title, item.film.year)
    Box(Modifier.padding(horizontal = m.m)) {
        SebWideRow(
            still = still,
            kicker = "NEXT UP",
            title = item.title,
            line1 = item.episode.name,
            line2 = buildString {
                append(item.episode.runtimeMin).append(" min")
                if (item.episode.overview != null) {
                    append(" · ")
                    append(item.episode.overview)
                }
            },
            m = m,
            motion = motion,
            onClick = onPlay,
            trailing = {
                Box(
                    Modifier.size(m.dp(40f)).clip(CircleShape)
                        .background(Amber).sebPress(motion, onPlay),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("\u25B6", color = SebSpec.OnAccent,
                        fontSize = m.label, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            },
        )
    }
}

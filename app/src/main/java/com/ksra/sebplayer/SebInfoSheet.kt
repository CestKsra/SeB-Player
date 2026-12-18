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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The info sheet: everything we honestly know about one title, and only
 * the actions that make sense for it.
 *
 * Two modes, one layout:
 *   LOCAL      - he has the file. Play/Resume, Download, My list,
 *                trailer, more-from, and his own rating once he has
 *                finished it.
 *   CATALOGUE  - a Discovery title he does not own. No Play, no
 *                Download, no Get it: a line says "Not on this device"
 *                where the actions would be, and what remains is the
 *                trailer (when Cinemeta has one), My list, the facts,
 *                and more-from.
 *
 * Nothing here guesses: a rating appears only when one exists, the
 * trailer button only when there is a YouTube id, and more-from only
 * when the metadata carries a director or cast.
 */

data class SebInfoItem(
    val key: String,
    val imdbId: String?,
    val type: String,
    val title: String,
    val year: Int?,
    val runtimeMin: Int?,
    val rating: String?,
    val genres: List<String>,
    val overview: String?,
    val cast: List<String>,
    val director: List<String>,
    val trailerYtId: String?,
    val localFilm: SebFilm?,
    val canRate: Boolean,
) {
    val isLocal: Boolean get() = localFilm != null
    val hasRating: Boolean get() = !rating.isNullOrBlank()
}

fun sebInfoOfLocal(film: SebFilm, trailerYtId: String?): SebInfoItem = SebInfoItem(
    key = film.key,
    imdbId = film.imdbId,
    type = film.type,
    title = film.title,
    year = film.year,
    runtimeMin = film.runtimeMin,
    rating = film.rating,
    genres = film.genres,
    overview = film.overview,
    cast = film.cast,
    director = film.director,
    trailerYtId = trailerYtId,
    localFilm = film,
    canRate = film.watchedCount > 0 || film.progress >= 0.95f,
)

fun sebInfoOfCatalogue(item: SebCatalogueItem): SebInfoItem = SebInfoItem(
    key = item.imdbId,
    imdbId = item.imdbId,
    type = item.type,
    title = item.title,
    year = item.year,
    runtimeMin = item.runtimeMin,
    rating = item.rating,
    genres = item.genres,
    overview = item.blurb,
    cast = item.cast,
    director = item.director,
    trailerYtId = null,
    localFilm = null,
    canRate = false,
)

/**
 * The sheet itself, inside the shared sheet surface so it slides and
 * dismisses exactly like every other sheet in the app.
 */
@Composable
fun SebInfoSheet(
    item: SebInfoItem,
    myListOn: Boolean,
    myRating: Int?,
    m: SebMetrics,
    motion: SebMotion,
    onDismiss: () -> Unit,
    onPlay: (() -> Unit)? = null,
    onDownload: (() -> Unit)? = null,
    onTrailer: ((String) -> Unit)? = null,
    onToggleList: () -> Unit = {},
    onRate: (Int?) -> Unit = {},
    onMoreFrom: (String) -> Unit = {},
) {
    val ctx = LocalContext.current
    // Fill what the row did not carry: the trailer id, cast and director
    // come from the cached meta, and from the network once if missing.
    var filled by remember(item.key) { mutableStateOf(item) }
    LaunchedEffect(item.key) {
        val id = item.imdbId ?: return@LaunchedEffect
        if (item.trailerYtId != null && item.cast.isNotEmpty()) return@LaunchedEffect
        val meta = withContext(Dispatchers.IO) {
            SebCinemeta.cachedMeta(ctx, item.type, id)
                ?: SebCinemeta.meta(ctx, item.type, id)
        } ?: return@LaunchedEffect
        filled = filled.copy(
            trailerYtId = filled.trailerYtId ?: meta.trailer?.ytId,
            cast = if (filled.cast.isEmpty()) meta.cast else filled.cast,
            director = if (filled.director.isEmpty()) meta.director else filled.director,
            overview = filled.overview ?: meta.description,
            genres = if (filled.genres.isEmpty()) meta.genres else filled.genres,
            runtimeMin = filled.runtimeMin ?: meta.runtimeMin,
            rating = filled.rating ?: meta.rating,
        )
    }

    SebSheet(motion = motion, onDismiss = onDismiss) {
        SebInfoBody(
            item = filled,
            myListOn = myListOn,
            myRating = myRating,
            m = m,
            motion = motion,
            onPlay = onPlay,
            onDownload = onDownload,
            onTrailer = onTrailer,
            onToggleList = onToggleList,
            onRate = onRate,
            onMoreFrom = onMoreFrom,
        )
    }
}

@Composable
fun SebInfoBody(
    item: SebInfoItem,
    myListOn: Boolean,
    myRating: Int?,
    m: SebMetrics,
    motion: SebMotion,
    onPlay: (() -> Unit)?,
    onDownload: (() -> Unit)?,
    onTrailer: ((String) -> Unit)?,
    onToggleList: () -> Unit,
    onRate: (Int?) -> Unit,
    onMoreFrom: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val poster = sebArt(ctx, item.type, item.title, item.year, large = true)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            Box(
                Modifier.width(m.dp(84f)).height(m.dp(84f) * 1.4f)
                    .clip(RoundedCornerShape(m.rS))
                    .border(m.hairline, TextMuted.copy(alpha = 0.18f),
                        RoundedCornerShape(m.rS))
                    .background(Card),
            ) {
                Art(poster, Modifier.fillMaxWidth().height(m.dp(84f) * 1.4f))
            }
            Spacer(Modifier.width(m.m))
            Column(Modifier.weight(1f)) {
                Text(item.title, color = TextMain, fontSize = m.cardTitle,
                    fontWeight = FontWeight.SemiBold, maxLines = 2)
                Spacer(Modifier.height(m.xs))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (item.hasRating) {
                        SebRatingPill(item.rating!!, m)
                        Spacer(Modifier.width(m.s))
                    }
                    Text(
                        buildString {
                            item.year?.let { append(it) }
                            item.runtimeMin?.let {
                                if (isNotEmpty()) append(" · ")
                                append("$it min")
                            }
                        },
                        color = TextMuted, fontSize = m.micro, maxLines = 1,
                    )
                }
                if (item.genres.isNotEmpty()) {
                    Spacer(Modifier.height(m.xs))
                    SebFitText(item.genres.take(3).joinToString(" · "), m.micro,
                        color = TextMuted, maxLines = 1,
                        modifier = Modifier.fillMaxWidth())
                }
            }
        }

        item.overview?.let { text ->
            Spacer(Modifier.height(m.m))
            Text(text, color = SebSpec.TextLabel, fontSize = m.body, maxLines = 6)
        }

        Spacer(Modifier.height(m.m))
        if (item.isLocal) {
            Row(horizontalArrangement = Arrangement.spacedBy(m.s)) {
                if (onPlay != null) {
                    Box(
                        Modifier.weight(1f).height(m.buttonH)
                            .clip(RoundedCornerShape(m.rS)).background(Amber)
                            .sebPress(motion, onPlay),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if ((item.localFilm?.progress ?: 0f) > 0.02f) "Resume" else "Play",
                            color = SebSpec.OnAccent, fontSize = m.label,
                            fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
                if (onDownload != null) {
                    Box(
                        Modifier.weight(1f).height(m.buttonH)
                            .clip(RoundedCornerShape(m.rS))
                            .border(m.hairline, TextMuted.copy(alpha = 0.40f),
                                RoundedCornerShape(m.rS))
                            .sebPress(motion, onDownload),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Download", color = TextMain, fontSize = m.label,
                            fontWeight = FontWeight.Medium, maxLines = 1)
                    }
                }
            }
        } else {
            Box(
                Modifier.fillMaxWidth().height(m.dp(44f))
                    .clip(RoundedCornerShape(m.rS))
                    .background(Card)
                    .border(m.hairline, TextMuted.copy(alpha = 0.16f),
                        RoundedCornerShape(m.rS))
                    .padding(horizontal = m.m),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text("Not on this device", color = TextMuted,
                    fontSize = m.micro, maxLines = 1)
            }
        }

        Spacer(Modifier.height(m.m))
        Row(horizontalArrangement = Arrangement.spacedBy(m.s)) {
            SebPillButton(
                label = if (myListOn) "In My list" else "My list",
                selected = myListOn, m = m, motion = motion,
                onClick = onToggleList, modifier = Modifier.weight(1f))
            if (item.trailerYtId != null && onTrailer != null) {
                val id = item.trailerYtId
                SebPillButton(
                    label = "Trailer", selected = false, m = m, motion = motion,
                    onClick = { onTrailer(id) }, modifier = Modifier.weight(1f))
            }
        }

        if (item.canRate) {
            Spacer(Modifier.height(m.m))
            SebKicker("YOUR RATING", m)
            Spacer(Modifier.height(m.s))
            Row(horizontalArrangement = Arrangement.spacedBy(m.xs)) {
                (1..5).forEach { star ->
                    val on = (myRating ?: 0) >= star
                    Text(
                        "\u2605",
                        color = if (on) Amber else TextMuted.copy(alpha = 0.45f),
                        fontSize = m.cardTitle,
                        modifier = Modifier.sebPress(motion) {
                            onRate(if (myRating == star) null else star)
                        },
                    )
                }
            }
        }

        val people = (item.director.take(1) + item.cast.take(3))
            .filter { it.isNotBlank() }
            .distinct()
        if (people.isNotEmpty()) {
            Spacer(Modifier.height(m.m))
            SebKicker("MORE FROM", m)
            Spacer(Modifier.height(m.s))
            Column(verticalArrangement = Arrangement.spacedBy(m.s)) {
                people.chunked(2).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(m.s)) {
                        row.forEach { person ->
                            Box(Modifier.weight(1f)) {
                                SebPillButton(
                                    label = person, selected = false,
                                    m = m, motion = motion,
                                    onClick = { onMoreFrom(person) })
                            }
                        }
                        repeat(2 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        Spacer(Modifier.height(m.l))
    }
}

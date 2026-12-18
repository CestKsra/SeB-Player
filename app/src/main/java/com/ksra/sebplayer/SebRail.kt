package com.ksra.sebplayer

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Cards and rails, one shape each.
 *
 * Two shapes on this screen and no third:
 *   - a POSTER card (1:1.4), for anything in a rail: library, Continue
 *     watching, My list, Downloaded;
 *   - a ROW (16:9 still + text), for anything editorial: Next up, the
 *     hero fallback, and Discovery in batch 3.
 *
 * Rules the audit fixed, enforced here so no call site can break them:
 *   - a rating pill is never replaced by the progress bar: the
 *     pill sits top-start, progress along the bottom, both show;
 *   - the rating pill only exists when there is a real rating;
 *   - one radius (m.rS), one hairline, no shadow anywhere;
 *   - amber is used for progress and for the primary action only;
 *   - every rail uses the same card width, the same gap and the same
 *     leading margin, so the left edge is one line down the page.
 */

/** Design constants, all in dp before the metrics scale. */
private const val CARD_W_DP = 59f          // ~5 cards across a 360dp screen
private const val CARD_RATIO = 1.4f
private const val PILL_H_DP = 23f
private const val STILL_W_DP = 96f
private const val ROW_H_DP = 72f
private const val RAIL_COUNT = 5

/** Width of one poster card, derived from the width it is given. */
fun sebRailCardW(m: SebMetrics, contentW: Dp): Dp =
    ((contentW - m.s * (RAIL_COUNT - 1)) / RAIL_COUNT).coerceAtLeast(m.dp(CARD_W_DP))

fun sebRailCardH(m: SebMetrics, contentW: Dp): Dp = sebRailCardW(m, contentW) * CARD_RATIO

/**
 * Press feedback that can also hold a long press.
 *
 * The sheet opens on long press, so the card needs both gestures on one
 * target. With no long press it falls back to the shared [sebPress], so
 * every card in the app still feels the same under the finger.
 */
@Composable
private fun Modifier.sebCardPress(
    motion: SebMotion,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
): Modifier {
    if (onLongClick == null) return this.sebPress(motion, onClick)
    val scale = remember { Animatable(1f) }
    return this
        .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
        .pointerInput(onClick, onLongClick) {
            detectTapGestures(
                onPress = {
                    scale.animateTo(0.97f, tween(motion.fast))
                    tryAwaitRelease()
                    scale.animateTo(1f, tween(motion.fast))
                },
                onTap = { onClick() },
                onLongPress = { onLongClick() },
            )
        }
}

/**
 * Poster or backdrop art for a title, cache first.
 *
 * Composition never blocks: the cached bitmap (if any) is the first
 * frame, and the network fill happens on IO behind a LaunchedEffect.
 * [large] asks for the hero-sized decode / the wide backdrop.
 */
@Composable
fun sebArt(
    ctx: Context,
    type: String,
    title: String,
    year: Int?,
    large: Boolean = false,
): ImageBitmap? {
    val key = "$type|$title|${year ?: 0}|$large"
    var bmp by remember(key) {
        mutableStateOf(
            runCatching {
                if (large) Poster.cachedBackdrop(ctx, type, title, year)
                    ?: Poster.cachedLarge(ctx, type, title, year)
                else Poster.cached(ctx, type, title, year)
            }.getOrNull()?.asImageBitmap()
        )
    }
    LaunchedEffect(key) {
        if (bmp != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                if (large) Poster.backdrop(ctx, type, title, year)
                    ?: Poster.fetch(ctx, type, title, year)
                else Poster.fetch(ctx, type, title, year)
            }.getOrNull()
        }
        if (loaded != null) bmp = loaded.asImageBitmap()
    }
    return bmp
}

/**
 * "★ 8.4" on a poster. Clearer/more visible (Shehab): the old
 * pill was micro type on a 0.18-alpha wash with a muted star —
 * invisible on bright posters. Now a near-opaque dark scrim,
 * amber star, white bold number at label size, hairline edge.
 * Still only rendered when a real rating exists.
 */
@Composable
fun SebRatingPill(rating: String, m: SebMetrics, modifier: Modifier = Modifier) {
    Row(
        modifier.height(m.dp(PILL_H_DP))
            .clip(RoundedCornerShape(m.dp(8f)))
            .background(Bg.copy(alpha = 0.86f))
            .border(m.hairline, Amber.copy(alpha = 0.45f),
                RoundedCornerShape(m.dp(8f)))
            .padding(horizontal = m.dp(7f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("\u2605", color = Amber, fontSize = m.label,
            fontWeight = FontWeight.Bold, maxLines = 1)
        Spacer(Modifier.width(m.dp(4f)))
        Text(rating, color = TextMain, fontSize = m.label,
            fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** The one progress bar. Amber fill, inset so it never cuts the radius. */
@Composable
fun SebCardProgress(fraction: Float, m: SebMetrics, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(horizontal = m.dp(4f)).height(m.barH)
        .clip(RoundedCornerShape(m.barH))
        .background(TextMuted.copy(alpha = 0.24f))) {
        val f = fraction.coerceIn(0f, 1f)
        if (f > 0f) {
            Box(Modifier.fillMaxWidth(f).height(m.barH)
                .clip(RoundedCornerShape(m.barH)).background(Amber))
        }
    }
}

/**
 * One poster card.
 *
 * [showProgress] only gates the progress bar. The rating pill is
 * independent of it (top-start, progress at the bottom), so
 * starting a film never makes its rating vanish from the card.
 */
@Composable
fun SebPosterCard(
    film: SebFilm,
    art: ImageBitmap?,
    cardW: Dp,
    cardH: Dp,
    m: SebMetrics,
    motion: SebMotion,
    showProgress: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    Column(Modifier.width(cardW)) {
        Box(
            Modifier.width(cardW).height(cardH)
                .clip(RoundedCornerShape(m.rS))
                .background(Card)
                .sebCardPress(motion, onClick, onLongClick),
        ) {
            Art(art, Modifier.fillMaxWidth().aspectRatio(1f / CARD_RATIO))
            film.rating?.let { r ->
                SebRatingPill(r, m, Modifier.align(Alignment.TopStart).padding(m.dp(5f)))
            }
            if (showProgress) {
                SebCardProgress(film.progress, m,
                    Modifier.align(Alignment.BottomCenter).padding(bottom = m.dp(3f)))
            }
        }
        Spacer(Modifier.height(m.dp(5f)))
        SebFitText(film.title, m.label, color = TextMain,
            fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.fillMaxWidth())
        SebFitText(film.metaLine, m.micro, color = TextMuted,
            maxLines = 1, modifier = Modifier.fillMaxWidth())
    }
}

/**
 * A rail: one section title, one horizontal line of poster cards.
 *
 * [onAll] draws the "All" action only when there is somewhere to go.
 */
@Composable
fun SebRail(
    title: String,
    films: List<SebFilm>,
    m: SebMetrics,
    motion: SebMotion,
    showProgress: Boolean,
    onOpen: (SebFilm) -> Unit,
    onLongPress: ((SebFilm) -> Unit)? = null,
    onAll: (() -> Unit)? = null,
) {
    if (films.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val contentW = maxWidth - m.m * 2
        val cardW = sebRailCardW(m, contentW)
        val cardH = sebRailCardH(m, contentW)
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = m.m),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, color = TextMain, fontSize = m.section,
                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                    modifier = Modifier.weight(1f))
                if (onAll != null) {
                    Text("All", color = TextMuted, fontSize = m.micro, maxLines = 1,
                        modifier = Modifier.sebPress(motion, onAll))
                }
            }
            Spacer(Modifier.height(m.s))
            LazyRow(
                contentPadding = PaddingValues(horizontal = m.m),
                horizontalArrangement = Arrangement.spacedBy(m.s),
            ) {
                items(films, key = { it.key }) { film ->
                    val ctx = LocalContext.current
                    val art = sebArt(ctx, film.type, film.title, film.year)
                    SebPosterCard(
                        film = film, art = art, cardW = cardW, cardH = cardH,
                        m = m, motion = motion, showProgress = showProgress,
                        onClick = { onOpen(film) },
                        onLongClick = onLongPress?.let { cb -> { cb(film) } },
                    )
                }
            }
        }
    }
}

/**
 * A row: 16:9 still on the left, text beside it, one tap target.
 * Used by Next up today and by Discovery in batch 3, so both read as the
 * same kind of content.
 */
@Composable
fun SebWideRow(
    still: ImageBitmap?,
    kicker: String,
    title: String,
    line1: String,
    line2: String?,
    m: SebMetrics,
    motion: SebMotion,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().height(m.dp(ROW_H_DP))
            .clip(RoundedCornerShape(m.rS))
            .background(Card)
            .border(m.hairline, TextMuted.copy(alpha = 0.12f), RoundedCornerShape(m.rS))
            .sebPress(motion, onClick)
            .padding(horizontal = m.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(m.dp(STILL_W_DP)).aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(m.dp(8f))).background(Bg)) {
            Art(still, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
        }
        Spacer(Modifier.width(m.s))
        Column(Modifier.weight(1f)) {
            Text(kicker, color = TextMuted, fontSize = m.micro,
                letterSpacing = m.kicker, maxLines = 1, overflow = TextOverflow.Clip)
            Spacer(Modifier.height(m.dp(2f)))
            SebFitText(title, m.label, color = TextMain,
                fontWeight = FontWeight.Medium, maxLines = 1,
                modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(m.dp(2f)))
            SebFitText(line1, m.micro, color = TextMuted, maxLines = 1,
                modifier = Modifier.fillMaxWidth())
            if (line2 != null) {
                SebFitText(line2, m.micro, color = TextMuted.copy(alpha = 0.8f),
                    maxLines = 1, modifier = Modifier.fillMaxWidth())
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(m.s))
            trailing()
        }
    }
}

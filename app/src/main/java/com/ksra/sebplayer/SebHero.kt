package com.ksra.sebplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The FEATURED hero, to the 2026-12-17 Films reference: a wide
 * backdrop card (2:1 at the reference width), FEATURED kicker,
 * bold title, "year · runtime · ★ rating" from real metadata
 * only, amber Play + outlined Info.
 *
 * Two variants, one selection rule.
 *
 *   Backdrop variant, when the chosen title has a wide backdrop.
 *
 *   Poster-led fallback, when nothing has a backdrop: the block is
 *   sized to its content — poster beside the same text and buttons
 *   on a card — so there is no dead band where a backdrop would be.
 *
 * Selection (2026-12-17, Shehab): random every time the page
 * opens — a trending catalogue title when online, a random library
 * title when offline. A rating prints only when a real one exists;
 * with none, the meta line simply ends earlier — no invented number.
 */

private const val HERO_POSTER_W_DP = 84f
private const val HERO_RATIO = 1.4f

/**
 * Picks the hero and loads its backdrop. Blocking (disk, then network):
 * IO dispatcher only. The rule, in order:
 *   1. the most recent title whose backdrop is already on disk,
 *   2. else the most recent title that has an IMDb id, asking for the
 *      backdrop once (it may still be missing, and then the hero is
 *      poster-led),
 *   3. else the most recent title at all.
 */
fun sebPickHero(
    ctx: android.content.Context,
    films: List<SebFilm>,
): Pair<SebFilm?, ImageBitmap?> {
    if (films.isEmpty()) return null to null
    val recent = films.sortedByDescending {
        maxOf(it.lastPlayedAt, it.dateAdded) }
    val window = recent.take(8)
    for (f in window) {
        if (!f.hasBackdrop) continue
        val bmp = runCatching {
            Poster.cachedBackdrop(ctx, f.type, f.title, f.year)
        }.getOrNull()
        if (bmp != null) return f to bmp.asImageBitmap()
    }
    val candidate = window.firstOrNull { it.hasBackdrop } ?: recent.first()
    if (candidate.hasBackdrop) {
        val bmp = runCatching {
            Poster.backdrop(ctx, candidate.type, candidate.title,
                candidate.year)
        }.getOrNull()
        if (bmp != null) return candidate to bmp.asImageBitmap()
    }
    return candidate to null
}

/** Stable index for a random seed, any sign, any pool size. */
fun sebFeaturedIndex(seed: Int, size: Int): Int =
    if (size <= 0) -1 else Math.floorMod(seed, size)

/**
 * Random library title for the offline Featured hero. Titles with a
 * backdrop form the pool when any exist, so the hero stays wide;
 * the seed is rolled once per page open by the caller.
 */
fun sebRandomLibraryPick(films: List<SebFilm>, seed: Int): SebFilm? {
    if (films.isEmpty()) return null
    val pool = films.filter { it.hasBackdrop }.ifEmpty { films }
    return pool[sebFeaturedIndex(seed, pool.size)]
}

/** The title the hero shows, when the backdrop question is not asked. */
fun sebHeroPick(films: List<SebFilm>): SebFilm? =
    sebRandomLibraryPick(films, kotlin.random.Random.nextInt())

/** Wide backdrop art for a local title, cache first, IO fill. */
@Composable
fun sebBackdropArt(film: SebFilm): ImageBitmap? {
    val ctx = LocalContext.current
    var bmp by remember(film.key) {
        mutableStateOf(
            runCatching {
                Poster.cachedBackdrop(ctx, film.type, film.title, film.year)
                    ?.asImageBitmap()
            }.getOrNull())
    }
    LaunchedEffect(film.key) {
        if (bmp != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                Poster.backdrop(ctx.applicationContext, film.type,
                    film.title, film.year)
            }.getOrNull()
        }
        if (loaded != null) bmp = loaded.asImageBitmap()
    }
    return bmp
}

/** Play when nothing has been watched, Resume when something has. */
fun sebHeroActionLabel(film: SebFilm): String =
    if (film.progress > 0.02f && film.progress < 0.95f)
        Settings.tr("Resume", "كمّل")
    else Settings.tr("Play", "تشغيل")

@Composable
fun SebHero(
    film: SebFilm,
    backdrop: ImageBitmap?,
    m: SebMetrics,
    motion: SebMotion,
    onPlay: (() -> Unit)?,
    onInfo: () -> Unit,
    kicker: String = Settings.tr("FEATURED", "مميز"),
) {
    if (backdrop != null) {
        SebHeroBackdrop(film, backdrop, m, motion, onPlay, onInfo, kicker)
    } else {
        SebHeroPoster(film, m, motion, onPlay, onInfo, kicker)
    }
}

@Composable
private fun SebHeroBackdrop(
    film: SebFilm,
    art: ImageBitmap,
    m: SebMetrics,
    motion: SebMotion,
    onPlay: (() -> Unit)?,
    onInfo: () -> Unit,
    kicker: String,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()
        .padding(horizontal = 18.dp)) {
        val w = maxWidth
        // Reference card is 2:1; the floor keeps title + meta +
        // buttons unclipped on narrow screens.
        val h = (w / 2f).coerceAtLeast(168.dp)
        Box(
            Modifier.width(w).height(h)
                .clip(RoundedCornerShape(18.dp))
                .border(1.dp, Color.White.copy(alpha = 0.08f),
                    RoundedCornerShape(18.dp)),
        ) {
            Art(art, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color.Transparent,
                    Bg.copy(alpha = 0.88f)))))
            Box(Modifier.fillMaxSize().background(
                Brush.horizontalGradient(listOf(
                    Bg.copy(alpha = 0.82f), Color.Transparent))))
            Column(
                Modifier.align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 16.dp),
            ) {
                Text(kicker,
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 2.2.sp, maxLines = 1)
                Spacer(Modifier.height(4.dp))
                Text(
                    film.title,
                    color = TextMain,
                    fontSize = 34.sp,
                    lineHeight = 38.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
                val meta = heroMetaLine(film)
                if (meta.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        meta,
                        color = Color.White.copy(alpha = 0.88f),
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (onPlay != null) SebPrimaryButton(
                        sebHeroActionLabel(film), motion, onPlay)
                    SebQuietButton(
                        Settings.tr("Info", "التفاصيل"), motion, onInfo)
                }
            }
        }
    }
}

@Composable
private fun SebHeroPoster(
    film: SebFilm,
    m: SebMetrics,
    motion: SebMotion,
    onPlay: (() -> Unit)?,
    onInfo: () -> Unit,
    kicker: String,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val poster = sebArt(ctx, film.type, film.title, film.year)
    val posterW: Dp = m.dp(HERO_POSTER_W_DP)
    val posterH: Dp = posterW * HERO_RATIO
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Card)
            .border(1.dp, Color.White.copy(alpha = 0.06f),
                RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.width(posterW).height(posterH)
                .clip(RoundedCornerShape(12.dp))
                .background(Bg),
        ) {
            Art(poster, Modifier.fillMaxSize())
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(kicker, color = TextMuted, fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 2.2.sp, maxLines = 1)
            Spacer(Modifier.height(4.dp))
            Text(
                film.title,
                color = TextMain,
                fontSize = 26.sp,
                lineHeight = 30.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            val meta = heroMetaLine(film)
            if (meta.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    meta,
                    color = TextMuted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (onPlay != null) SebPrimaryButton(
                    sebHeroActionLabel(film), motion, onPlay)
                SebQuietButton(
                    Settings.tr("Info", "التفاصيل"), motion, onInfo)
            }
        }
    }
}

/**
 * The hero's meta line: year · runtime (or episodes) · ★ rating,
 * each segment only when the real value exists.
 */
fun heroMetaLine(film: SebFilm): String = buildString {
    append(film.metaLine)
    if (film.hasRating) {
        if (isNotEmpty()) append(" · ")
        append("★ ").append(film.rating)
    }
}

@Composable
private fun SebPrimaryButton(
    label: String,
    motion: SebMotion,
    onClick: () -> Unit,
) {
    Box(
        Modifier.height(46.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Amber)
            .sebPress(motion, onClick)
            .padding(horizontal = 26.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = SebSpec.OnAccent, fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SebQuietButton(
    label: String,
    motion: SebMotion,
    onClick: () -> Unit,
) {
    Box(
        Modifier.height(46.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black.copy(alpha = 0.28f))
            .border(1.dp, Color.White.copy(alpha = 0.38f),
                RoundedCornerShape(14.dp))
            .sebPress(motion, onClick)
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = TextMain, fontSize = 16.sp,
            fontWeight = FontWeight.Medium, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

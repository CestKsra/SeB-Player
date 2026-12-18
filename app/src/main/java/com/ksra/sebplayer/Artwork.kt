package com.ksra.sebplayer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlinx.coroutines.async

/** Rich deterministic generated cover — every item always has artwork,
 *  even offline / unknown / no poster anywhere. Never a bare letter. */
@Composable
fun GeneratedCover(title: String, modifier: Modifier = Modifier,
                   subtitle: String? = null, textless: Boolean = false) {
    val clean = title.trim().ifBlank { "SeB Player" }
    val h = abs(clean.lowercase().hashCode())
    val palettes = listOf(
        Color(0xFF3A2410) to Color(0xFF17171B), Color(0xFF102A3A) to Color(0xFF0B0B0E),
        Color(0xFF2A2118) to Color(0xFF100D0A), Color(0xFF103A28) to Color(0xFF0B100E),
        Color(0xFF3A1020) to Color(0xFF140B0E), Color(0xFF33300F) to Color(0xFF12110B))
    val (a, b) = palettes[h % palettes.size]
    Box(modifier.background(Brush.linearGradient(listOf(a, b))),
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension
            drawCircle(Amber.copy(alpha = 0.16f), r * 0.42f,
                Offset(size.width * (0.25f + (h % 50) / 100f), size.height * 0.28f))
            drawCircle(Color.White.copy(alpha = 0.06f), r * 0.30f,
                Offset(size.width * 0.82f, size.height * 0.78f))
            drawCircle(Amber.copy(alpha = 0.10f), r * 0.18f,
                Offset(size.width * 0.18f, size.height * 0.86f))
        }
        Column(Modifier.fillMaxSize().padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            if (textless) {
                // Grid tiles already name the item below the cover;
                // repeating the title inside it is duplication.
                Text(clean.take(1).uppercase(), color = TextMain,
                    fontSize = 34.sp, fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center, maxLines = 1)
            } else Text(clean, color = TextMain, fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center, maxLines = 4,
                overflow = TextOverflow.Ellipsis)
            if (!textless && !subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(subtitle, color = TextMuted, fontSize = 12.sp, textAlign = TextAlign.Center,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * ONE artwork image, full-bleed in its box — v2.7.3 (Shehab,
 * screenshots 21061/21059: Continue Love/Book and the Music
 * continue/albums showed a small framed poster floating over a
 * blurred copy of itself; that picture-in-picture look is gone
 * everywhere). The single bitmap fills the whole banner/card with
 * [ContentScale.Crop]: never stretched, never letterboxed, never
 * duplicated. When a portrait poster / square cover lands in a
 * wide box the crop is biased to the upper third, where faces and
 * key art live, instead of centring on the baked title block;
 * wide art in a portrait card crops the sides around the centre.
 * Fades in smoothly when the bitmap lands/changes. Callers keep
 * their own fallback (generated cover / clean icon) for the
 * no-image case and their rating/label overlays on top.
 */
@Composable
fun FittedArtwork(bitmap: android.graphics.Bitmap,
                  modifier: Modifier = Modifier,
                  contentDescription: String? = null) {
    val fade = remember(bitmap) {
        androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(bitmap) {
        if (Settings.animations) fade.animateTo(1f,
            androidx.compose.animation.core.tween(Motion.screenMs,
                easing = androidx.compose.animation.core
                    .FastOutSlowInEasing))
        else fade.snapTo(1f)
    }
    BoxWithConstraints(modifier.background(Color(0xFF17171B))
        .graphicsLayer { alpha = fade.value }) {
        val boxRatio = if (maxHeight.value > 0f)
            maxWidth.value / maxHeight.value else 1f
        val bmpRatio = bitmap.width.toFloat() /
            bitmap.height.coerceAtLeast(1)
        // Vertical crop (art narrower than the box): bias up so
        // faces/key art survive — strongly for portrait posters,
        // gently for square album art. Horizontal crop: centred.
        val biasY = when {
            bmpRatio >= boxRatio -> 0f
            bmpRatio < 0.9f -> -0.38f
            else -> -0.18f
        }
        Image(bitmap.asImageBitmap(), contentDescription,
            Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
            alignment = androidx.compose.ui.BiasAlignment(0f, biasY),
            filterQuality = androidx.compose.ui.graphics.FilterQuality.High)
    }
}

/**
 * Home Continue hero art: real wide backdrop when one exists,
 * otherwise the poster itself — either way ONE image full-bleed
 * across the hero (v2.7.3: no framed poster over a blurred copy).
 * A cached video frame shows instantly while art loads;
 * the generated cover is only the last resort. Poster/backdrop decode
 * size adapts to the device tier ([Poster.cachedLarge]).
 */
@Composable
fun HeroPoster(video: VideoItem?, title: String, year: Int?,
               type: String, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val key = "$type|${Poster.normalize(title)}|${year ?: ""}"
    var bmp by remember(key) {
        mutableStateOf<android.graphics.Bitmap?>(
            video?.let { ThumbCache.cache.get(it.id) }) }
    LaunchedEffect(key) {
        // Cached art first (instant, offline-safe), then network:
        // backdrop preferred, fitted poster as the fallback. One
        // backdrop attempt per composition; poster retries a few
        // times so a prefetch landing late still replaces the frame.
        var attempt = 0
        while (attempt < 4) {
            val found = kotlinx.coroutines.withContext(
                kotlinx.coroutines.Dispatchers.IO) {
                try {
                    Poster.cachedBackdrop(ctx, type, title, year)
                        ?.let { return@withContext it }
                    // Retries are cache-only: re-running the full
                    // multi-source network fetch up to 4x held IO
                    // threads (and the image gate) for ~a minute.
                    if (attempt > 0) {
                        return@withContext Poster.cachedLarge(
                            ctx, type, title, year)
                    }
                    Poster.cachedLarge(ctx, type, title, year)?.let { poster ->
                        // Poster known: try upgrading to the wide
                        // backdrop in the same pass.
                        return@withContext Poster.backdrop(
                            ctx, type, title, year) ?: poster
                    }
                    // No cached art: fetch the poster first (also
                    // populates the match/backdrop URL), then try
                    // the backdrop once.
                    val poster = Poster.fetch(ctx, type, title, year)
                    Poster.backdrop(ctx, type, title, year)
                        ?: Poster.cachedLarge(ctx, type, title, year)
                        ?: poster
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) { null }
            }
            if (found != null) { bmp = found; break }
            attempt++
            if (attempt < 4)
                kotlinx.coroutines.delay(2500L * attempt)
        }
    }
    val b = bmp
    if (b != null) FittedArtwork(b, modifier, contentDescription = title)
    else GeneratedCover(title, modifier, subtitle = year?.toString())
}

/**
 * Artwork sized for the Android media-notification / lock-screen card.
 * Wide (film/series): full-bleed backdrop-style crop filling the whole
 * 16:9 card — poster scaled to cover, cropped with an upper bias so
 * faces/key art survive, slightly darkened with a left/bottom gradient
 * so the card's white title/controls stay readable. No centered
 * poster strip with blurred sides (rejected on phone 2026-12-12).
 * Square art (music/podcast) is center-cropped to a square.
 */
fun notificationArtwork(src: android.graphics.Bitmap,
                        wide: Boolean): android.graphics.Bitmap {
    return runCatching {
        if (!wide) {
            val side = minOf(src.width, src.height).coerceAtLeast(1)
            val x = (src.width - side) / 2
            // Portrait art: bias up so faces/key art survive the
            // square crop instead of centering on the title block.
            val y = ((src.height - side) * 0.35f).toInt()
            val cropped = android.graphics.Bitmap.createBitmap(
                src, x, y, side, side)
            // Tier-adaptive, and never upscale past the source —
            // a bigger bitmap of the same pixels only costs RAM.
            val target = minOf(
                listOf(320, 384, 512, 512)[Perf.tier.coerceIn(0, 3)], side)
            if (side == target) cropped
            else android.graphics.Bitmap.createScaledBitmap(
                cropped, target, target, true)
        } else {
            // 16:9 card, sized to the tier (was a flat 1280x720
            // upscale of a <=360px poster on every phone).
            val w = listOf(640, 800, 960, 960)[Perf.tier.coerceIn(0, 3)]
            val h = w * 9 / 16
            val out = android.graphics.Bitmap.createBitmap(
                w, h, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(out)
            canvas.drawColor(android.graphics.Color.rgb(16, 16, 20))
            // Full-bleed cover crop. Portrait poster: take a 16:9
            // slice biased to the upper third (faces/key art live
            // there; the baked title usually sits lower and is
            // cropped away instead of duplicating the card title).
            // Wide art: centered slice.
            val targetRatio = w.toFloat() / h
            val srcRatio = src.width.toFloat() /
                src.height.coerceAtLeast(1)
            val cropRect = if (srcRatio > targetRatio) {
                val cropW = (src.height * targetRatio).toInt()
                    .coerceIn(1, src.width)
                val x = (src.width - cropW) / 2
                android.graphics.Rect(x, 0, x + cropW, src.height)
            } else {
                val cropH = (src.width / targetRatio).toInt()
                    .coerceIn(1, src.height)
                val y = ((src.height - cropH) * 0.30f).toInt()
                android.graphics.Rect(0, y, src.width, y + cropH)
            }
            val paint = android.graphics.Paint(
                android.graphics.Paint.FILTER_BITMAP_FLAG or
                    android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                // Slight overall darkening for text legibility.
                colorFilter = android.graphics.ColorMatrixColorFilter(
                    android.graphics.ColorMatrix().apply {
                        setScale(0.88f, 0.88f, 0.90f, 1f) })
            }
            canvas.drawBitmap(src, cropRect,
                android.graphics.RectF(0f, 0f, w.toFloat(), h.toFloat()),
                paint)
            // Left-to-right gradient (title sits left on the card)
            // plus a bottom gradient (seek bar / controls).
            val gradPaint = android.graphics.Paint().apply {
                shader = android.graphics.LinearGradient(
                    0f, 0f, w.toFloat(), 0f,
                    intArrayOf(
                        android.graphics.Color.argb(165, 0, 0, 0),
                        android.graphics.Color.argb(70, 0, 0, 0),
                        android.graphics.Color.argb(25, 0, 0, 0)),
                    floatArrayOf(0f, 0.55f, 1f),
                    android.graphics.Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), gradPaint)
            val bottomPaint = android.graphics.Paint().apply {
                shader = android.graphics.LinearGradient(
                    0f, h * 0.55f, 0f, h.toFloat(),
                    android.graphics.Color.argb(0, 0, 0, 0),
                    android.graphics.Color.argb(140, 0, 0, 0),
                    android.graphics.Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bottomPaint)
            out
        }
    }.getOrDefault(src)
}

/**
 * Bounded video-thumbnail loader — THE replacement for any
 * per-card `contentResolver.loadThumbnail(...)` call.
 *
 * Why this exists (v2.6.9 severe): the Vault library picker fired
 * one unbounded loadThumbnail per composed item on Dispatchers.IO
 * (up to 64 concurrent), with no cache and no single-flight, so
 * scrolling re-fired them. loadThumbnail is synchronous IPC into
 * MediaProvider, which generates each thumbnail with a codec;
 * saturating its binder pool hangs the device-wide media system —
 * screenshots and photo picking fail in EVERY app until it drains.
 *
 * Guarantees here: at most [MediaGate.MAX_CONCURRENT] thumbnail
 * IPCs app-wide, one in-flight load per video id (scrolling back
 * reuses it), memory-cache hits never touch MediaProvider, a
 * bounded pending queue (excess cards get the fallback cover
 * instead of queueing minutes of codec work), failures negative-
 * cached for 10 min, tier-sized bitmaps (not a flat 360x540).
 * Poster disk cache is tried first (no IPC at all).
 */
object GatedThumbLoader {
    private const val MAX_PENDING = 24
    private const val FAIL_TTL_MS = 10 * 60_000L
    private val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() +
            kotlinx.coroutines.Dispatchers.IO)
    private val inFlight = java.util.concurrent.ConcurrentHashMap<
        Long, kotlinx.coroutines.Deferred<android.graphics.Bitmap?>>()
    private val failures = java.util.concurrent.ConcurrentHashMap<Long, Long>()

    suspend fun load(ctx: android.content.Context,
                     video: VideoItem): android.graphics.Bitmap? {
        ThumbCache.cache.get(video.id)?.let { return it }
        val failedAt = failures[video.id]
        if (failedAt != null &&
            System.currentTimeMillis() - failedAt < FAIL_TTL_MS)
            return null
        inFlight[video.id]?.let { return it.await() }
        if (inFlight.size >= MAX_PENDING) return null // shed load
        val appCtx = ctx.applicationContext
        val deferred = scope.async {
            try {
                // Disk poster first: zero MediaProvider IPC.
                val poster = runCatching {
                    Poster.cached(appCtx,
                        if (video.isEpisode) "series" else "movie",
                        video.show ?: video.title, video.year)
                }.getOrNull()
                val bmp = poster ?: if (
                    android.os.Build.VERSION.SDK_INT >= 29) {
                    // Blocking permit wait happens on this loader's
                    // IO thread; at most MAX_PENDING such waiters.
                    MediaGate.run {
                        runCatching {
                            appCtx.contentResolver.loadThumbnail(
                                video.uri,
                                android.util.Size(
                                    Perf.imageMaxPx * 2 / 3,
                                    Perf.imageMaxPx), null)
                        }.getOrNull()
                    }
                } else null
                if (bmp != null) {
                    ThumbCache.cache.put(video.id, bmp)
                    failures.remove(video.id)
                } else {
                    if (failures.size > 512) failures.clear()
                    failures[video.id] = System.currentTimeMillis()
                }
                bmp
            } finally {
                inFlight.remove(video.id)
            }
        }
        // Single-flight: if another card registered first, drop
        // ours (it has not started IPC yet — gate wait is first
        // thing after the disk check, and cancelling here is safe).
        val existing = inFlight.putIfAbsent(video.id, deferred)
        if (existing != null) {
            deferred.cancel()
            return existing.await()
        }
        return deferred.await()
    }
}

/**
 * Episode tile art (v2.7.1, Chernobyl trial: purple placeholder
 * tiles with no episode image). Fallback chain, best first:
 *   1. real episode still (Cinemeta/TVmaze, disk-cached)
 *   2. series backdrop (wide, fits the 16:9 tile)
 *   3. series poster (full-bleed crop, upper-third bias)
 *   4. a real frame/thumbnail from the episode file itself
 *   5. calm generated cover — warm neutrals only, never the
 *      old purple placeholder.
 * Cached art shows first, then the chain upgrades in place as
 * better art lands; while nothing is known yet the tile is a
 * quiet dark gradient with the S loading mark, not a colored
 * placeholder pretending to be artwork.
 */
@Composable
fun EpisodeArtwork(episode: VideoItem, showName: String,
                   modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val season = episode.season
    val epNum = episode.episode
    val key = "${episode.id}|$showName|${season ?: ""}|${epNum ?: ""}"
    var bmp by remember(key) {
        mutableStateOf<android.graphics.Bitmap?>(null) }
    var settled by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key) {
        // Rank: still 4 > backdrop 3 > poster 2 > frame 1.
        var rank = 0
        fun offer(candidate: android.graphics.Bitmap?,
                          candidateRank: Int) {
            if (candidate != null && candidateRank > rank) {
                rank = candidateRank; bmp = candidate
            }
        }
        try {
            // Instant cached chain (disk only).
            withContextIo {
                if (season != null && epNum != null) {
                    Poster.cachedEpisodeStill(ctx, showName,
                        episode.year, season, epNum)
                        ?.let { it to 4 }
                        ?: Poster.cachedBackdrop(ctx, "series",
                            showName, episode.year)?.let { it to 3 }
                        ?: Poster.cached(ctx, "series", showName,
                            episode.year)?.let { it to 2 }
                } else {
                    Poster.cachedBackdrop(ctx, "series", showName,
                        episode.year)?.let { it to 3 }
                        ?: Poster.cached(ctx, "series", showName,
                            episode.year)?.let { it to 2 }
                }
            }?.let { (b, r) -> offer(b, r) }
            ThumbCache.cache.get(episode.id)?.let { offer(it, 1) }
            // Network chain, best first; stop once we hold the
            // best possible (a real still). Bounded overall:
            // offline/flaky sources degrade to backdrop/poster/
            // frame/generated cover, never a hanging tile.
            // (Each Poster call also checks connectivity first
            // and returns instantly when offline.)
            kotlinx.coroutines.withTimeoutOrNull(14_000L) {
            if (rank < 4 && season != null && epNum != null) {
                offer(withContextIo {
                    Poster.episodeStill(ctx, showName,
                        episode.year, season, epNum) }, 4)
            }
            if (rank < 3) {
                offer(withContextIo {
                    Poster.backdrop(ctx, "series", showName,
                        episode.year) }, 3)
            }
            if (rank < 2) {
                offer(withContextIo {
                    Poster.fetch(ctx, "series", showName,
                        episode.year) }, 2)
            }
            }
            if (rank < 1) {
                offer(GatedThumbLoader.load(ctx, episode), 1)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Art is decoration: a failure leaves the calm
            // generated cover, never a crash or a stuck tile.
        }
        settled = true
    }
    Box(modifier.background(Brush.verticalGradient(
        listOf(Color(0xFF232027), Color(0xFF101013)))),
        contentAlignment = Alignment.Center) {
        val b = bmp
        when {
            b != null -> FittedArtwork(b, Modifier.fillMaxSize(),
                contentDescription = showName)
            settled -> GeneratedCover(showName,
                Modifier.fillMaxSize(),
                subtitle = if (season != null && epNum != null)
                    "S$season · E$epNum" else null)
            else -> SebLoading(size = 26.dp)
        }
    }
}

/** IO hop that never throws into composition (cancellation
 *  still propagates). */
private suspend fun <T> withContextIo(
    block: () -> T?): T? =
    kotlinx.coroutines.withContext(
        kotlinx.coroutines.Dispatchers.IO) {
        try { block() }
        catch (e: kotlinx.coroutines.CancellationException) {
            throw e }
        catch (e: Throwable) { null }
    }

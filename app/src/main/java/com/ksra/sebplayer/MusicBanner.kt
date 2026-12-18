package com.ksra.sebplayer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Icon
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Where the banner's cover is on screen right now.
 *
 * The expanded player grows out of the banner, so it has to start from
 * the cover's real rectangle. The banner publishes it here whenever it
 * is laid out; the player reads it once on open and animates its own
 * cover from that rectangle to the large one. When the value is null
 * (banner not shown) the player falls back to a plain fade and scale
 * from its own centre, so nothing ever jumps.
 */
object MusicMorph {
    var bannerCover: Rect? = null
    var bannerCard: Rect? = null
    /** Expanded Now Playing is open (set by MusicScreen): the
     *  shell hides the mini banner underneath it. */
    var expanded by mutableStateOf(false)
    fun clear() { bannerCover = null; bannerCard = null }
}

/**
 * Now-playing banner, pinned above the mode bar.
 *
 * Mini-player: 70 dp card above the bottom bar, square cover,
 * title, artist, like, the amber play circle, and a thin
 * gradient progress line along the bottom edge with a dot at
 * the playhead. Swipe left/right = next/previous track.
 */
@Composable
fun MusicBanner(
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val song = MusicPlayer.current
    // Retain the last song (and its progress) for the exit
    // slide: reading MusicPlayer.current inside used to blank
    // the card the instant playback stopped.
    var lastSong by remember { mutableStateOf<Song?>(null) }
    var lastFrac by remember { mutableStateOf(0f) }
    var lastPlaying by remember { mutableStateOf(false) }
    if (song != null) {
        lastSong = song
        lastPlaying = MusicPlayer.playing
        val d = maxOf(song.durationMs, MusicPlayer.durationMs)
        lastFrac = if (d > 0)
            (MusicPlayer.positionMs.toFloat() / d).coerceIn(0f, 1f)
            else 0f
    }
    // No song: the morph origin is stale, clear it so the next
    // expand does not animate from a dead rectangle.
    LaunchedEffect(song == null) {
        if (song == null) MusicMorph.clear()
    }
    AnimatedVisibility(
        visible = song != null,
        enter = slideInVertically(
            animationSpec = tween(Motion.ms(280)),
            initialOffsetY = { it + 24 },
        ) + fadeIn(tween(Motion.ms(200))),
        exit = slideOutVertically(
            animationSpec = tween(Motion.ms(200)),
            targetOffsetY = { it + 24 },
        ) + fadeOut(tween(Motion.ms(160))),
        modifier = modifier,
    ) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val s = lastSong ?: return@AnimatedVisibility
        val live = MusicPlayer.current?.id == s.id
        // Live position: 500 ms while playing so the dot tracks the audio.
        LaunchedEffect(s.id, MusicPlayer.playing) {
            while (MusicPlayer.playing) { MusicPlayer.syncPosition(); delay(500) }
        }
        // Real duration from the player (offline files scan as 0,
        // which used to pin this bar at full). Unknown = no fill.
        val dur = if (live && MusicPlayer.durationMs > 0)
            MusicPlayer.durationMs else s.durationMs
        val frac = if (live && dur > 0)
            (MusicPlayer.positionMs.toFloat() / dur).coerceIn(0f, 1f)
            else lastFrac

        Box(
            Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp)
                .height(70.dp)
                .onGloballyPositioned { MusicMorph.bannerCard = it.boundsInWindow() }
                .clip(RoundedCornerShape(18.dp))
                .background(SebSpec.SurfaceHi)
                .pointerInput(s.id) {
                    var dragX = 0f
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            // Swipe = next/previous (same queue
                            // infra as Now Playing artwork swipe).
                            if (dragX < -90f) MusicPlayer.next(ctx)
                            else if (dragX > 90f)
                                MusicPlayer.prev(ctx)
                            dragX = 0f
                        },
                        onDragCancel = { dragX = 0f },
                    ) { change, amount ->
                        change.consume(); dragX += amount }
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpen,
                ),
        ) {
            Row(
                Modifier.fillMaxSize().padding(start = 10.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(52.dp).clip(RoundedCornerShape(12.dp))
                        .onGloballyPositioned {
                            MusicMorph.bannerCover = it.boundsInWindow()
                        },
                ) {
                    MusicArt(s, Modifier.fillMaxSize(), ContentScale.Crop)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = s.title,
                        color = TextMain,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (live && MusicPlayer.lastError.isNotBlank())
                            MusicPlayer.lastError else s.artist,
                        color = if (live &&
                                MusicPlayer.lastError.isNotBlank()) Amber
                            else TextMuted,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                // Like in the mini-player, 48dp target; title
                // ellipsises before it can squeeze this out.
                val liked = remember(s.id, MusicStore.likedTick) {
                    s.id in MusicStore.liked(ctx) }
                Box(
                    Modifier.size(48.dp).clip(CircleShape)
                        .sebModePress {
                            MusicStore.toggleLiked(ctx, s.id) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (liked) Icons.Outlined.Favorite
                        else Icons.Outlined.FavoriteBorder,
                        Settings.tr("Favorite", "المفضلة"),
                        tint = if (liked) Amber else TextMuted,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.width(2.dp))
                Box(
                    Modifier.size(48.dp).clip(CircleShape).background(Amber)
                        .sebModePress { MusicPlayer.toggle() },
                    contentAlignment = Alignment.Center,
                ) {
                    // Preparing shows a spinner, never a lying Play
                    // icon for audio that is not ready (panel 2).
                    if (live && MusicPlayer.preparing)
                        SebLoading(
                            size = 22.dp,
                            color = SebSpec.OnAccent,
                            strokeWidth = 2.5.dp)
                    else Icon(
                        if (live && MusicPlayer.playing ||
                            !live && lastPlaying) Icons.Outlined.Pause
                        else Icons.Outlined.PlayArrow,
                        if (MusicPlayer.playing) "Pause" else "Play",
                        tint = SebSpec.OnAccent,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            // Gradient progress along the bottom edge, dot at the playhead.
            // BoxWithConstraints is what makes the dot land on the
            // playhead: its x is a fraction of the measured track width,
            // not a guess in dp.
            // Thin line inset inside the card's bottom edge,
            // reference panel 2 — not edge-to-edge.
            BoxWithConstraints(
                Modifier.fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .padding(bottom = 3.dp)
                    // 6dp tall so the playhead dot is not clipped
                    // away by the 2dp line container.
                    .height(6.dp).align(Alignment.BottomCenter),
            ) {
                val trackW = maxWidth
                Box(
                    Modifier.fillMaxWidth().height(2.dp)
                        .align(Alignment.CenterStart)
                        .clip(RoundedCornerShape(1.dp))
                        .background(Color.White.copy(alpha = 0.08f)))
                Box(
                    Modifier.fillMaxWidth(frac).height(2.dp)
                        .align(Alignment.CenterStart)
                        .clip(RoundedCornerShape(1.dp)).background(
                        Brush.horizontalGradient(
                            listOf(Amber.copy(alpha = 0.35f), Amber))
                    )
                )
                if (frac > 0f) {
                    Box(
                        Modifier.align(Alignment.CenterStart)
                            .offset(
                                x = (trackW * frac - 4.dp)
                                    .coerceIn(0.dp, trackW - 8.dp),
                                y = 0.dp)
                            .size(7.dp)
                            .background(Amber, CircleShape)
                    )
                }
            }
        }
    }
}

/** Cover art for a song from the shared cache, with a quiet fallback. */
@Composable
fun MusicArt(
    song: Song,
    modifier: Modifier = Modifier,
    scale: ContentScale = ContentScale.Crop,
) {
    val ctx = LocalContext.current
    var bmp by remember(song.id) { mutableStateOf(ArtCache.cache[ArtCache.key(song)]) }
    LaunchedEffect(song.id) {
        // ArtCache.load blocks (embedded art / network): never on main.
        if (bmp == null) bmp = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.IO) { ArtCache.load(ctx, song) }
    }
    val img = bmp
    if (img != null) {
        androidx.compose.foundation.Image(
            bitmap = img.asImageBitmap(),
            contentDescription = song.title,
            contentScale = scale,
            modifier = modifier,
        )
    } else {
        Box(modifier.background(SebSpec.SurfaceLo), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.MusicNote, null, tint = TextMuted,
                modifier = Modifier.size(22.dp))
        }
    }
}

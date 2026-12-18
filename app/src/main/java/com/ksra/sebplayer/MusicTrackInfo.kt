package com.ksra.sebplayer

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Star rating, 0-5, stored per song id. Local only, used for sorting. */
object MusicRatings {
    private fun p(ctx: Context) =
        ctx.getSharedPreferences("seb_music_ratings", Context.MODE_PRIVATE)

    fun of(ctx: Context, id: Long): Int = p(ctx).getInt("r_$id", 0)

    fun set(ctx: Context, id: Long, stars: Int) {
        p(ctx).edit().putInt("r_$id", stars.coerceIn(0, 5)).apply()
    }
}

/**
 * Track info: rating, SONG DNA and the details list.
 *
 * Every number here is measured or read, never invented. DNA bars only
 * appear once the file has actually been analysed; a streamed track
 * shows the tag tempo and a line saying the rest needs the file.
 */
@Composable
fun MusicTrackInfoScreen(
    song: Song,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    onQueue: () -> Unit,
    onDownload: () -> Unit,
    onShare: () -> Unit,
    onAddToPlaylist: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var rating by remember(song.id) { mutableStateOf(MusicRatings.of(ctx, song.id)) }
    var dna by remember(song.id) { mutableStateOf(MusicDna.cached(ctx, song.id)) }
    var analysing by remember(song.id) { mutableStateOf(dna == null) }

    LaunchedEffect(song.id) {
        if (dna == null) {
            val measured = withContext(Dispatchers.IO) { MusicDna.measure(ctx, song) }
            dna = measured
            analysing = false
        }
    }

    Column(
        modifier.fillMaxSize()
            .background(Bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        // Same reference header language as Music/Discovery:
        // round buttons in the corners, title below them. The
        // trailing circle is Share here (its old pill row slot).
        MusicReferenceHeader(
            title = "Track info",
            subtitle = song.artist.ifBlank { null },
            onHome = onBack,
            onMenu = onShare,
            menuIcon = Icons.Outlined.Share,
            menuLabel = Settings.tr("Share", "مشاركة"),
            horizontalPadding = 0.dp,
        )
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.size(120.dp).clip(RoundedCornerShape(18.dp))) {
                MusicArt(song, Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = song.title,
                    color = TextMain,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = song.artist,
                    color = TextMuted,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = metaLine(song),
                    color = TextMuted.copy(alpha = 0.8f),
                    fontSize = 13.5.sp,
                    maxLines = 1,
                )
                Spacer(Modifier.height(8.dp))
                StarRow(rating) { stars ->
                    rating = stars
                    MusicRatings.set(ctx, song.id, stars)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionPill(Settings.tr("Play", "شغّل"), filled = true, onClick = onPlay, modifier = Modifier.weight(1f))
            ActionPill(Settings.tr("Queue", "التالي"), filled = false, onClick = onQueue, modifier = Modifier.weight(1f))
            ActionPill(Settings.tr("Download", "نزّل"), filled = false, onClick = onDownload,
                modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            var favTick by remember(song.id) { mutableIntStateOf(0) }
            val isFav = remember(song.id, favTick, MusicStore.likedTick) {
                song.id in MusicStore.liked(ctx) }
            ActionPill(
                if (isFav) Settings.tr("Favorited", "في المفضلة")
                else Settings.tr("Favorite", "مفضلة"),
                filled = isFav,
                onClick = { MusicStore.toggleLiked(ctx, song.id); favTick++ },
                modifier = Modifier.weight(1f))
            ActionPill(Settings.tr("Add to playlist", "ضيف لقائمة"),
                filled = false, onClick = onAddToPlaylist,
                modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(26.dp))

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("SONG DNA", color = TextMuted, fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(
                text = when {
                    analysing -> "measuring…"
                    dna?.measured == true -> "measured from the file"
                    else -> "not measured"
                },
                color = TextMuted.copy(alpha = 0.7f),
                fontSize = 12.sp,
            )
        }
        Spacer(Modifier.height(14.dp))
        val d = dna
        if (d == null || !d.measured) {
            Text(
                text = if (analysing) "Reading the file. This runs once per song."
                else "This track is a stream, so only its tags are known. " +
                    "Download it and the DNA is measured from the audio.",
                color = TextMuted,
                fontSize = 14.sp,
            )
        } else {
            DnaBar("Tempo", d.tempoBpm?.let { "$it BPM" } ?: "—",
                d.tempoBpm?.let { (it / 200f).coerceIn(0f, 1f) } ?: 0f)
            DnaBar("Energy", d.energy?.let { "$it%" } ?: "—",
                (d.energy ?: 0) / 100f)
            DnaBar("Danceability", d.dance?.let { "$it%" } ?: "—",
                (d.dance ?: 0) / 100f)
            DnaBar("Mood", d.mood?.let { "$it%" } ?: "—", (d.mood ?: 0) / 100f)
            DnaBar("Acoustic", d.acoustic?.let { "$it%" } ?: "—",
                (d.acoustic ?: 0) / 100f)
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth()) {
                Text("Loudness", color = TextMuted, fontSize = 15.sp)
                Spacer(Modifier.weight(1f))
                Text(
                    d.loudnessDb?.let { String.format(Locale.US, "%.1f dBFS", it) } ?: "—",
                    color = TextMain, fontSize = 15.sp,
                )
            }
        }
        Spacer(Modifier.height(26.dp))
        Text("DETAILS", color = TextMuted, fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        DetailRow("Album", song.album.ifBlank { "—" })
        val format by produceState("—", song.id) {
            value = withContext(Dispatchers.IO) { formatLine(ctx, song) }
        }
        DetailRow("Format", format)
        DetailRow("File size", sizeLine(song))
        DetailRow("Plays", "${MusicStore.playCounts(ctx)[song.id] ?: 0}")
        DetailRow("Added", addedLine(song))
        DetailRow("Source", if (song.uri.scheme?.startsWith("http") == true)
            "Stream" else "Local file")
        Spacer(Modifier.height(30.dp))
    }
}

@Composable
private fun StarRow(rating: Int, onRate: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        for (i in 1..5) {
            Icon(
                if (i <= rating) Icons.Filled.Star else Icons.Outlined.StarBorder,
                "$i stars",
                tint = if (i <= rating) Amber else TextMuted.copy(alpha = 0.6f),
                modifier = Modifier.size(26.dp).clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { onRate(if (rating == i) 0 else i) },
                ),
            )
            Spacer(Modifier.width(2.dp))
        }
    }
}

@Composable
private fun DnaBar(label: String, value: String, fraction: Float) {
    val f by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = tween(Motion.ms(420)),
        label = "dna_$label",
    )
    Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, color = TextMain, fontSize = 16.sp)
            Spacer(Modifier.weight(1f))
            Text(value, color = TextMuted, fontSize = 15.sp)
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(Color.White.copy(alpha = 0.09f))) {
            Box(
                Modifier.fillMaxWidth(f).height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Brush.horizontalGradient(
                        listOf(Amber.copy(alpha = 0.75f), Amber)))
            )
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = TextMuted, fontSize = 15.sp)
        Spacer(Modifier.weight(1f))
        Text(
            text = value,
            color = TextMain,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(0.62f),
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
        )
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(SebSpec.Hairline))
}

@Composable
private fun ActionPill(
    label: String,
    filled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier.height(48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (filled) Amber else SebSpec.SurfaceHi)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (filled) SebSpec.OnAccent else TextMain,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

private fun metaLine(song: Song): String {
    val kind = if (song.kind == "preview") "Preview" else "Single"
    return "$kind · ${fmtTime(song.durationMs)}"
}

private fun formatLine(ctx: Context, song: Song): String {
    val ext = song.uri.lastPathSegment?.substringAfterLast('.', "")?.uppercase()
        ?.takeIf { it.length in 2..5 } ?: "—"
    return runCatching {
        val mmr = android.media.MediaMetadataRetriever()
        mmr.setDataSource(ctx, song.uri)
        val bits = mmr.extractMetadata(
            android.media.MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)
        val rate = mmr.extractMetadata(
            android.media.MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)
        mmr.release()
        val sr = rate?.toIntOrNull()?.let { "${it / 1000} kHz" } ?: ""
        listOf(ext, bits?.let { "$it-bit" } ?: "", sr)
            .filter { it.isNotBlank() }.joinToString(" / ")
    }.getOrDefault(ext)
}

private fun sizeLine(song: Song): String {
    val f = song.uri.path?.let { runCatching { File(it) }.getOrNull() } ?: return "—"
    if (!f.exists()) return "—"
    val mb = f.length() / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}

private fun addedLine(song: Song): String {
    val f = song.uri.path?.let { runCatching { File(it) }.getOrNull() } ?: return "—"
    if (!f.exists()) return "—"
    return SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(f.lastModified()))
}

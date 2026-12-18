package com.ksra.sebplayer

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Build
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import androidx.core.app.NotificationCompat
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.Canvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/* Music: independent clean section — device songs, downloads, podcasts
   and audiobooks are primary (no streaming-service account needed).
   Local playback (MediaPlayer), queue, liked, recent, playlists, sleep
   timer, equalizer, synced lyrics (LRCLIB), offline downloads, podcast
   RSS search/subscribe/download and audiobook chapters/resume/speed/
   bookmarks (Podcasts.kt). */

data class Song(val id: Long, val title: String, val artist: String, val album: String,
                val durationMs: Long, val uri: Uri, val kind: String = "song",
                val albumId: Long = 0, val artworkUrl: String = "",
                val downloaded: Boolean = false) {
    /** Alias used by the music catalogue / DNA screens. */
    val coverUrl: String get() = artworkUrl
    /** Official 30-second preview (iTunes/Deezer), never a full song. */
    val isPreview: Boolean get() = kind == "preview" ||
        (durationMs in 1..31_000 && uri.scheme?.startsWith("http") == true &&
            (uri.host?.contains("itunes") == true ||
             uri.host?.contains("dzcdn") == true ||
             uri.toString().contains("preview", true)))
    val isRadio: Boolean get() = uri.host?.contains("somafm") == true
    /** Song-like kinds advance through a queue; long-form does not wrap. */
    val isSongLike: Boolean get() = kind in
        setOf("song", "preview", "full-audius", "full-archive")
}

/** Small honest badge: previews and radio are never dressed as full songs. */
@Composable
fun TrackBadge(song: Song, hideLocal: Boolean = false) {
    // Local full songs need no badge in Now Playing (the duration is
    // already under the slider); previews/radio/remote-full always do.
    if (hideLocal && song.kind == "song" &&
        song.uri.scheme?.startsWith("http") != true) return
    val label = when {
        song.kind == "full-audius" -> "Full · Audius · " + fmtTime(song.durationMs)
        song.kind == "full-archive" -> "Full · Archive · " + fmtTime(song.durationMs)
        song.isPreview -> "30s preview"
        song.isRadio -> "radio · full stream"
        song.kind == "song" && song.durationMs > 0 ->
            "full · " + fmtTime(song.durationMs)
        else -> return
    }
    SebPill(label,
        containerColor = Color.White.copy(alpha = 0.07f),
        contentColor = if (song.isPreview) SebSpec.Accent else TextMuted,
        borderColor = musicHairline(), fontSize = 12.sp, minHeight = 22.dp)
}

/** Clear ⬇ button for lawful full songs (Audius / Archive). Previews
 *  and radio explain themselves instead of pretending to download. */
@Composable
fun DownloadSongButton(song: Song, onStatus: (String) -> Unit) {
    val ctx = LocalContext.current
    val downloadable = song.kind in setOf("full-audius", "full-archive")
    IconButton(onClick = {
        when {
            downloadable -> {
                LinkDownloads.downloadDirectAudio(ctx, song.uri.toString(),
                    song.title, song.artist)
                onStatus("Downloading full song — progress in Downloads")
            }
            song.isPreview -> onStatus(
                "30s preview only — no full download. Play full from " +
                    "your device files or YouTube inside SeB.")
            song.isRadio -> onStatus(
                "Live radio stream — plays full, nothing to download.")
            else -> onStatus("Already on your device — plays offline ✓")
        }
    }) {
        Icon(Icons.Outlined.Download, "Download full song",
            tint = if (downloadable) Amber else TextMuted)
    }
}

/** Neutral SeB "Full song" external-link button for preview
 *  tracks: opens the full song outside SeB (app deep link,
 *  browser fallback). Original SeB identity only — no
 *  third-party logo or brand colour (Shehab 2026-12-18:
 *  layout inspiration, never a copy). The preview itself stays
 *  honestly labelled "30s preview" beside this button. */
@Composable
fun FullSongButton(title: String, artist: String) {
    val ctx = LocalContext.current
    Row(Modifier.heightIn(min = 48.dp)
        .clip(RoundedCornerShape(999.dp))
        .background(Amber.copy(alpha = 0.14f))
        .border(1.dp, Amber.copy(alpha = 0.45f),
            RoundedCornerShape(999.dp))
        .clickable {
            val q = URLEncoder.encode("$title $artist", "UTF-8")
            val app = Intent(Intent.ACTION_VIEW,
                Uri.parse("spotify:search:$q"))
            runCatching { ctx.startActivity(app) }.onFailure {
                runCatching { ctx.startActivity(Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://open.spotify.com/search/$q"))) }
            }
        }
        .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.OpenInNew,
            Settings.tr("Full song", "الأغنية كاملة"),
            tint = Amber, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        SebLabel(Settings.tr("Full song", "الأغنية كاملة"),
            color = Amber, fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold)
    }
}

// ---- shared network / bitmap helpers (timeouts + caps everywhere) ----
fun netText(url: String, connectMs: Int = 4000, readMs: Int = 6000,
            userAgent: String = "SeBPlayer/2.3.3"): String {
    val c = URL(url).openConnection() as HttpURLConnection
    try {
        c.connectTimeout = connectMs; c.readTimeout = readMs
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", userAgent)
        val code = c.responseCode
        if (code !in 200..299) throw Exception("HTTP $code")
        return String(readCapped(c.inputStream, 4 * 1024 * 1024), Charsets.UTF_8)
    } finally { c.disconnect() }
}
fun readCapped(input: java.io.InputStream, maxBytes: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    while (true) {
        val n = input.read(buf); if (n < 0) break
        if (out.size() + n > maxBytes) throw Exception("too large")
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}
fun netBytesCapped(url: String, maxBytes: Int = 1_500_000,
                   connectMs: Int = 4000, readMs: Int = 8000): ByteArray {
    val c = URL(url).openConnection() as HttpURLConnection
    try {
        c.connectTimeout = connectMs; c.readTimeout = readMs
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "SeBPlayer/2.3.3")
        if (c.responseCode !in 200..299) throw Exception("HTTP " + c.responseCode)
        return c.inputStream.use { readCapped(it, maxBytes) }
    } finally { c.disconnect() }
}
fun scaleBitmap(raw: android.graphics.Bitmap, maxPx: Int = 360): android.graphics.Bitmap {
    val max = maxOf(raw.width, raw.height)
    return if (max > maxPx) android.graphics.Bitmap.createScaledBitmap(
        raw, (raw.width * maxPx / max).coerceAtLeast(1),
        (raw.height * maxPx / max).coerceAtLeast(1), true) else raw
}
fun decodeSampled(bytes: ByteArray, maxPx: Int = 360): android.graphics.Bitmap? {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
    val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
        android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
    return bmp?.let { scaleBitmap(it, maxPx) }
}
/** Download to .tmp then rename; tmp deleted on any failure. */
fun downloadUrlToFile(url: String, out: File,
                      connectMs: Int = 8000, readMs: Int = 30000) {
    out.parentFile?.mkdirs()
    val tmp = File(out.absolutePath + ".tmp")
    try {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = connectMs; c.readTimeout = readMs
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "SeBPlayer/2.3.3")
            if (c.responseCode !in 200..299) throw Exception("HTTP " + c.responseCode)
            c.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
        } finally { c.disconnect() }
        if (!tmp.renameTo(out)) { tmp.copyTo(out, overwrite = true); tmp.delete() }
    } catch (e: Exception) { tmp.delete(); throw e }
}
fun copyStreamToFileAtomic(input: java.io.InputStream, out: File) {
    out.parentFile?.mkdirs()
    val tmp = File(out.absolutePath + ".tmp")
    try {
        input.use { i -> tmp.outputStream().use { i.copyTo(it) } }
        if (!tmp.renameTo(out)) { tmp.copyTo(out, overwrite = true); tmp.delete() }
    } catch (e: Exception) { tmp.delete(); throw e }
}
private fun normTokens(s: String): Set<String> =
    java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .replace(Regex("\\([^)]*\\)|\\[[^]]*]"), " ")
        .split(Regex("[^a-z0-9\u0600-\u06FF]+")).filter { it.length > 2 }.toSet()
/** Loose title+artist verification for search fallbacks. */
fun looseTitleArtist(wantTitle: String, wantArtist: String,
                     gotTitle: String, gotArtist: String): Boolean {
    val wt = normTokens(wantTitle); val gt = normTokens(gotTitle)
    val titleOk = wt.isEmpty() || gt.isEmpty() || wt.intersect(gt).isNotEmpty()
    val wa = normTokens(wantArtist); val ga = normTokens(gotArtist)
    val artistOk = wa.isEmpty() || ga.isEmpty() || wa.intersect(ga).isNotEmpty()
    return titleOk && artistOk
}

/**
 * Full-song-first matching: find [title]/[artist] in the device
 * library (fuzzy: normalized tokens, feat./remix suffixes ignored).
 * Only real full files match — previews never match themselves.
 */
fun matchLocalSong(local: List<Song>, title: String, artist: String): Song? {
    val wt = normTokens(title); if (wt.isEmpty()) return null
    val wa = normTokens(artist)
    return local.filter { it.kind == "song" && !it.isPreview }
        .map { song ->
            val gt = normTokens(song.title); val ga = normTokens(song.artist)
            val titleScore = if (gt.isEmpty()) 0.0
                else wt.intersect(gt).size.toDouble() / maxOf(wt.size, gt.size)
            val artistScore = if (wa.isEmpty() || ga.isEmpty()) 0.5
                else wa.intersect(ga).size.toDouble() / maxOf(wa.size, ga.size)
            song to (titleScore * 2 + artistScore)
        }
        .filter { (song, score) ->
            val gt = normTokens(song.title)
            score >= 1.6 && wt.intersect(gt).size >=
                minOf(wt.size, 2).coerceAtLeast(1)
        }
        .maxByOrNull { it.second }?.first
}


object ArtCache {
    val cache = object : android.util.LruCache<String, android.graphics.Bitmap>(12 * 1024) {
        override fun sizeOf(k: String, v: android.graphics.Bitmap) = v.byteCount / 1024
    }
    val gate = kotlinx.coroutines.sync.Semaphore(2)
    private val failures = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** Single shared cache key: artist|album|title (uri dropped, so the
     *  same song from preview/local/radio shares one artwork entry). */
    fun key(song: Song): String = "v5|" + song.kind + "|" +
        song.artist.trim().lowercase() + "|" +
        song.album.trim().lowercase() + "|" + song.title.trim().lowercase() +
        // v2.7.1 (audit): live/remix/same-title versions shared art.
        "|" + (song.durationMs / 1000)

    fun load(ctx: Context, song: Song, localOnly: Boolean = false): android.graphics.Bitmap? {
        val key = key(song)
        cache.get(key)?.let { return it }
        val failedAt = failures[key]
        if (failedAt != null && System.currentTimeMillis() - failedAt < 10 * 60_000L)
            return null
        var bmp: android.graphics.Bitmap? = null
        // Weak phones decode/store smaller art; strong phones get
        // sharper Now Playing covers. One shared cache either way.
        val maxPx = listOf(480, 600, 720, 900)[Perf.tier.coerceIn(0, 3)]
        // 0) Known artwork URL first (Discover/curated/artist/podcast).
        if (!localOnly && song.artworkUrl.startsWith("http")) runCatching {
            bmp = decodeSampled(netBytesCapped(song.artworkUrl), maxPx)
        }
        // 1) Embedded picture — local files only, never for http(s).
        val scheme = song.uri.scheme?.lowercase()
        if (bmp == null && scheme != "http" && scheme != "https") {
            var r: android.media.MediaMetadataRetriever? = null
            try {
                r = android.media.MediaMetadataRetriever()
                r.setDataSource(ctx, song.uri)
                r.embeddedPicture?.let { bytes -> bmp = decodeSampled(bytes, maxPx) }
            } catch (e: Exception) { /* fall through */ }
            finally { runCatching { r?.release() } }
        }
        // 2) MediaStore album art (sampled decode).
        if (bmp == null && song.albumId > 0) runCatching {
            val uri = ContentUris.withAppendedId(
                Uri.parse("content://media/external/audio/albumart"), song.albumId)
            ctx.contentResolver.openInputStream(uri)?.use {
                bmp = decodeSampled(readCapped(it, 3_000_000), maxPx)
            }
        }
        // 3) Disk cache (survives relaunch, offline).
        val diskDir = java.io.File(ctx.filesDir, "artwork").apply { mkdirs() }
        val disk = java.io.File(diskDir,
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(key.toByteArray()).joinToString("") { "%02x".format(it) }.take(24) + ".jpg")
        if (bmp == null && disk.exists()) bmp = Avatar.load(disk, maxPx)
        // 4) iTunes (album/song/podcast/audiobook) + Deezer, free/key-free.
        if (bmp == null && !localOnly) {
            val queries = listOf(
                (song.artist + " " + song.album.ifBlank { song.title }).trim(),
                song.title, song.album).filter { it.isNotBlank() }.distinct()
            val media = when (song.kind) { "podcast" -> "podcast"; "audiobook" -> "audiobook"; else -> "music" }
            for (qq in queries) {
                if (bmp != null) break
                runCatching {
                    val json = netText("https://itunes.apple.com/search?term=" + enc2(qq) +
                        "&media=$media&limit=5")
                    val res = JSONObject(json).optJSONArray("results")
                    for (i in 0 until (res?.length() ?: 0)) {
                        val item = res?.optJSONObject(i) ?: continue
                        val hay = (item.optString("artistName") + " " +
                            item.optString("collectionName") + " " +
                            item.optString("trackName")).lowercase()
                        val want = (song.artist + " " + song.album + " " + song.title)
                            .lowercase().split(Regex("[^a-z0-9]+"))
                            .filter { it.length > 2 }
                        // v2.7.1 (audit): Arabic titles left want empty
                        // and the FIRST result was accepted as art.
                        if (want.isEmpty()) {
                            val t = song.title.trim().lowercase()
                            if (t.isBlank() || !hay.contains(t)) continue
                        } else if (want.none { hay.contains(it) }) continue
                        val art = item.optString("artworkUrl100")
                            ?.replace("100x100", "600x600")
                        if (!art.isNullOrBlank()) {
                            bmp = decodeSampled(netBytesCapped(art), maxPx)
                            if (bmp != null) break
                        }
                    }
                }
                if (bmp == null && song.kind == "song") runCatching {
                    val json = netText("https://api.deezer.com/search?q=" + enc2(qq) + "&limit=5")
                    val data = JSONObject(json).optJSONArray("data")
                    for (i in 0 until (data?.length() ?: 0)) {
                        // v2.7.1 (audit): Deezer art was accepted with
                        // zero title/artist verification.
                        val track = data?.optJSONObject(i) ?: continue
                        val hay = (track.optString("title") + " " +
                            (track.optJSONObject("artist")
                                ?.optString("name") ?: "")).lowercase()
                        val want = (song.artist + " " + song.title)
                            .lowercase().split(Regex("[^a-z0-9]+"))
                            .filter { it.length > 2 }
                        if (want.isNotEmpty() &&
                            want.none { hay.contains(it) }) continue
                        val album = track.optJSONObject("album")
                        val art = album?.optString("cover_xl")?.ifBlank {
                            album.optString("cover_big") }
                        if (!art.isNullOrBlank()) {
                            bmp = decodeSampled(netBytesCapped(art), maxPx)
                            if (bmp != null) break
                        }
                    }
                }
            }
        }
        val scaled = bmp?.let { scaleBitmap(it, maxPx) }
        if (scaled == null) {
            if (!localOnly) failures[key] = System.currentTimeMillis()
            return null
        }
        failures.remove(key)
        // Scale BEFORE the disk write so disk never holds a huge bitmap.
        if (!disk.exists()) runCatching {
            val tmp = java.io.File(disk.absolutePath + ".tmp")
            tmp.outputStream().use { scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, it) }
            if (!tmp.renameTo(disk)) tmp.delete()
        }
        cache.put(key, scaled)
        return scaled
    }
}

@Composable
fun SongArtwork(song: Song?, modifier: Modifier = Modifier, fallback: String = "♪") {
    val ctx = LocalContext.current
    val key = song?.let { ArtCache.key(it) }
    var bmp by remember(key) { mutableStateOf(key?.let { ArtCache.cache.get(it) }) }
    LaunchedEffect(key) {
        if (bmp == null && song != null) bmp = withContext(Dispatchers.IO) {
            ArtCache.gate.withPermit { runCatching { ArtCache.load(ctx, song) }.getOrNull() }
        }
    }
    Box(modifier.background(musicSurfaceHigh()), contentAlignment = Alignment.Center) {
        if (bmp != null) {
            // ONE cover image filling its tile/row/banner
            // (v2.7.3, screenshot 21059: no small framed cover
            // over a blurred copy of itself in Continue/albums).
            FittedArtwork(bmp!!, Modifier.fillMaxSize())
        }
        else GeneratedCover(song?.album?.ifBlank { song.title } ?: fallback,
            Modifier.fillMaxSize(), subtitle = song?.artist,
            textless = true)
    }
}


class MusicActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            "com.ksra.sebplayer.MUSIC_STOP" -> {
                // Stop action / paused-card swipe: full teardown,
                // card and session come down with it.
                MusicPlayer.stop(ctx)
                return
            }
            "com.ksra.sebplayer.MUSIC_TOGGLE" -> MusicPlayer.toggle()
            "com.ksra.sebplayer.MUSIC_NEXT" -> MusicPlayer.next(ctx)
            "com.ksra.sebplayer.MUSIC_PREV" -> MusicPlayer.prev(ctx)
        }
        MusicPlayer.current?.let { MusicNotify.show(ctx, it, MusicPlayer.playing) }
    }
}
object MusicNotify {
    // Single source of truth for the music card. MusicService
    // delegates its CHANNEL_ID/NOTIF_ID here; nothing else may
    // hard-code the channel id or notification id.
    // v3 channel: the v2 channel was created IMPORTANCE_DEFAULT
    // on-device and Android never re-importances an existing
    // channel from code, so a silent LOW card needs a fresh id.
    const val CHANNEL_ID = "seb_music_v3"
    const val NOTIF_ID = 7301
    // Distinct PendingIntent request-code block for this card.
    private const val REQ_OPEN = 730_100
    private const val REQ_PREV = 730_101
    private const val REQ_TOGGLE = 730_102
    private const val REQ_NEXT = 730_103
    private const val REQ_STOP = 730_104

    private var artAttemptedFor: String? = null
    // Dedupe: the service ticker calls refresh() every 500ms;
    // rebuilding + re-posting an unchanged card each pass churns
    // SystemUI. Key covers everything visible (position bucketed
    // to whole seconds, art identity so a late cover re-posts).
    private var lastPostedKey: String? = null
    private var session: android.support.v4.media.session.MediaSessionCompat? = null

    fun cancel(ctx: Context) {
        runCatching {
            ctx.applicationContext
                .getSystemService(NotificationManager::class.java)
                ?.cancel(NOTIF_ID)
        }
        // Release, don't just deactivate: a deactivated-but-kept
        // session was handed back by ensureSession forever, so
        // after the first stop the lock-screen card never came
        // back. Nulling forces a fresh, active session next play.
        runCatching { session?.isActive = false }
        runCatching { session?.release() }
        session = null
        artAttemptedFor = null
        lastPostedKey = null
    }

    private fun ensureChannel(ctx: Context) {
        runCatching {
            val nm = ctx.getSystemService(NotificationManager::class.java)
                ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(NotificationChannel(
                    CHANNEL_ID, "Music playback",
                    NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Music playback controls"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                })
            }
        }
    }

    private fun openIntent(ctx: Context): PendingIntent =
        PendingIntent.getActivity(ctx, REQ_OPEN,
            Intent(ctx, MainActivity::class.java)
                .putExtra("open_music", true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun ensureSession(ctx: Context):
            android.support.v4.media.session.MediaSessionCompat {
        // applicationContext only: the session outlives any
        // Activity that happened to start playback.
        val app = ctx.applicationContext
        session?.let { s ->
            if (!s.isActive) runCatching { s.isActive = true }
            return s
        }
        val s = android.support.v4.media.session.MediaSessionCompat(app, "SeB Player")
        s.setSessionActivity(openIntent(app))
        s.setCallback(object : android.support.v4.media.session.MediaSessionCompat.Callback() {
            override fun onPlay() { if (!MusicPlayer.playing) MusicPlayer.toggle()
                MusicPlayer.current?.let { show(app, it, MusicPlayer.playing) } }
            override fun onPause() { if (MusicPlayer.playing) MusicPlayer.toggle()
                MusicPlayer.current?.let { show(app, it, false) } }
            override fun onStop() { MusicPlayer.stop(app) }
            override fun onSkipToNext() { MusicPlayer.next(app)
                MusicPlayer.current?.let { show(app, it, MusicPlayer.playing) } }
            override fun onSkipToPrevious() { MusicPlayer.prev(app)
                MusicPlayer.current?.let { show(app, it, MusicPlayer.playing) } }
            override fun onSeekTo(pos: Long) { MusicPlayer.seek(pos)
                MusicPlayer.current?.let { show(app, it, MusicPlayer.playing) } }
        })
        s.isActive = true
        session = s
        return s
    }

    /** Build the notification without posting it: the foreground
     *  service needs it for startForeground. Falls back to a plain
     *  ongoing notification so startForeground never goes uncalled. */
    fun build(ctx: Context): android.app.Notification {
        val app = ctx.applicationContext
        val song = MusicPlayer.current
        // Not marked posted: build() alone does not post, and a
        // failed startForeground must not dedupe away the card.
        if (song != null) buildNotification(app, song, MusicPlayer.playing)
            ?.let { return it }
        ensureChannel(app)
        return NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("SeB Player")
            .setContentText("Music")
            .setContentIntent(openIntent(app))
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .build()
    }

    /** Light refresh on the service ticker; same path as show().
     *  Dedupe inside show() makes unchanged passes free. */
    fun refresh(ctx: Context) {
        MusicPlayer.current?.let { show(ctx, it, MusicPlayer.playing) }
    }

    private fun postedKey(song: Song, playing: Boolean): String {
        val art = ArtCache.cache.get(ArtCache.key(song))
        return listOf(song.id, song.title, song.artist, song.album,
            playing, maxOf(song.durationMs, MusicPlayer.durationMs),
            MusicPlayer.positionMs / 1000, MusicPlayer.speed,
            art?.let { System.identityHashCode(it) } ?: 0)
            .joinToString("|")
    }

    fun show(ctx: Context, song: Song, playing: Boolean) {
        val app = ctx.applicationContext
        if (playing) MusicPlayer.syncPosition()
        val key = postedKey(song, playing)
        if (key == lastPostedKey) return
        val n = buildNotification(app, song, playing) ?: return
        runCatching {
            app.getSystemService(NotificationManager::class.java)
                ?.notify(NOTIF_ID, n)
        }.onSuccess {
            // Recompute after build: syncPosition/art may have moved.
            lastPostedKey = postedKey(song, playing)
        }
    }

    private fun buildNotification(ctx: Context, song: Song,
                                  playing: Boolean): android.app.Notification? {
        var built: android.app.Notification? = null
        runCatching {
            ensureChannel(ctx)
            fun act(action: String, code: Int) = PendingIntent.getBroadcast(ctx, code,
                Intent(ctx, MusicActionReceiver::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val stop = act("com.ksra.sebplayer.MUSIC_STOP", REQ_STOP)
            val art = ArtCache.cache.get(ArtCache.key(song))
                ?.let { notificationArtwork(it, wide = false) }
            // Effective duration: offline files scan with
            // durationMs=0; the player's real duration wins.
            val effDur = maxOf(song.durationMs, MusicPlayer.durationMs)
            val b = NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(song.title + if (song.isPreview) " · 30s preview" else "")
                .setContentText(song.artist)
                .setSubText(song.album).setContentIntent(openIntent(ctx))
                // Paused: not ongoing + deleteIntent, so the card
                // can be swiped away (and Stop ends playback).
                .setOngoing(playing).setOnlyAlertOnce(true).setSilent(true)
                .setDeleteIntent(stop)
                .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setShowWhen(false).setColor(Settings.accentArgb)
                .addAction(android.R.drawable.ic_media_previous, "Previous",
                    act("com.ksra.sebplayer.MUSIC_PREV", REQ_PREV))
                .addAction(if (playing) android.R.drawable.ic_media_pause
                    else android.R.drawable.ic_media_play,
                    if (playing) "Pause" else "Play",
                    act("com.ksra.sebplayer.MUSIC_TOGGLE", REQ_TOGGLE))
                .addAction(android.R.drawable.ic_media_next, "Next",
                    act("com.ksra.sebplayer.MUSIC_NEXT", REQ_NEXT))
                .addAction(android.R.drawable.ic_menu_close_clear_cancel,
                    "Stop", stop)
            if (art != null) b.setLargeIcon(art)
            // Lock-screen media card: session metadata + state + MediaStyle.
            val ms = ensureSession(ctx)
            ms.setMetadata(android.support.v4.media.MediaMetadataCompat.Builder()
                .putString(android.support.v4.media.MediaMetadataCompat.METADATA_KEY_TITLE,
                    song.title + if (song.isPreview) " · 30s preview" else "")
                .putString(android.support.v4.media.MediaMetadataCompat.METADATA_KEY_ARTIST, song.artist)
                .putString(android.support.v4.media.MediaMetadataCompat.METADATA_KEY_ALBUM, song.album)
                .putLong(android.support.v4.media.MediaMetadataCompat.METADATA_KEY_DURATION, effDur)
                .apply { if (art != null) putBitmap(
                    android.support.v4.media.MediaMetadataCompat.METADATA_KEY_ALBUM_ART, art) }
                .build())
            ms.setPlaybackState(android.support.v4.media.session.PlaybackStateCompat.Builder()
                .setState(if (playing) android.support.v4.media.session.PlaybackStateCompat.STATE_PLAYING
                    else android.support.v4.media.session.PlaybackStateCompat.STATE_PAUSED,
                    MusicPlayer.positionMs,
                    // Real speed so the system extrapolates the
                    // scrubber correctly at 1.5x/2x long-form.
                    if (playing) MusicPlayer.speed else 0f)
                .setActions(android.support.v4.media.session.PlaybackStateCompat.ACTION_PLAY or
                    android.support.v4.media.session.PlaybackStateCompat.ACTION_PAUSE or
                    android.support.v4.media.session.PlaybackStateCompat.ACTION_STOP or
                    android.support.v4.media.session.PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                    android.support.v4.media.session.PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                    android.support.v4.media.session.PlaybackStateCompat.ACTION_SEEK_TO)
                .build())
            b.setStyle(androidx.media.app.NotificationCompat.MediaStyle()
                .setMediaSession(ms.sessionToken)
                .setShowActionsInCompactView(0, 1, 2))
            if (effDur > 0) b.setProgress(effDur.toInt(),
                MusicPlayer.positionMs.toInt().coerceIn(0, effDur.toInt()), false)
            built = b.build()
            // Attempt notification art once per song, not on every ticker.
            val attemptKey = song.id.toString() + "|" + ArtCache.key(song)
            if (art == null && artAttemptedFor != attemptKey) {
                artAttemptedFor = attemptKey
                MusicPlayer.scope.launch(Dispatchers.IO) {
                    ArtCache.load(ctx, song)?.let {
                        if (MusicPlayer.current?.id == song.id)
                            show(ctx, song, MusicPlayer.playing) }
                }
            }
        }
        return built
    }
}

object LyricsStore {
    private fun file(ctx: Context, song: Song): File {
        val hash = java.security.MessageDigest.getInstance("SHA-256")
            .digest((song.artist.trim().lowercase() + "|" +
                song.title.trim().lowercase()).toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(File(ctx.filesDir, "lyrics").apply { mkdirs() }, "$hash.json")
    }
    /** Cache read on IO. Non-null empty pair = fresh negative marker. */
    private suspend fun cached(ctx: Context, song: Song): Pair<List<LyricLine>, String>? =
        withContext(Dispatchers.IO) {
            runCatching {
                val f = file(ctx, song); if (!f.exists()) return@runCatching null
                val o = JSONObject(f.readText())
                if (o.optBoolean("none")) {
                    val age = System.currentTimeMillis() - o.optLong("ts")
                    if (age < 24 * 60 * 60_000L) emptyList<LyricLine>() to "" else null
                } else parseLrc(o.optString("synced")) to o.optString("plain")
            }.getOrNull()
        }
    suspend fun fetch(ctx: Context, song: Song): Pair<List<LyricLine>, String> {
        cached(ctx, song)?.let { return it }
        var synced = ""; var plain = ""
        // Negative-cache ONLY a definitive not-found (404 / 200 with
        // no match). A network failure, timeout or 5xx must never
        // become "no lyrics" for 24h (audit 2026-12-17 panel 4).
        var definitiveMiss = true
        // LRCLIB exact, then verified search (largest synced library).
        runCatching {
            val (code, body) = http2("https://lrclib.net/api/get?artist_name=" +
                enc2(song.artist) + "&track_name=" + enc2(song.title) +
                if (song.album.isNotBlank()) "&album_name=" + enc2(song.album) else "")
            if (code !in listOf(200, 404)) definitiveMiss = false
            val o = JSONObject(body); synced = o.optString("syncedLyrics")
            plain = o.optString("plainLyrics")
        }.onFailure { definitiveMiss = false }
        if (synced.isBlank()) runCatching {
            val (code, body) = http2("https://lrclib.net/api/search?track_name=" +
                enc2(song.title) + "&artist_name=" + enc2(song.artist))
            val arr = JSONArray(body)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (!looseTitleArtist(song.title, song.artist,
                        o.optString("trackName"), o.optString("artistName"))) continue
                if (o.optString("syncedLyrics").isNotBlank()) {
                    synced = o.optString("syncedLyrics")
                    if (plain.isBlank()) plain = o.optString("plainLyrics")
                    break
                }
                if (plain.isBlank()) plain = o.optString("plainLyrics")
            }
            if (code !in listOf(200, 404)) definitiveMiss = false
        }.onFailure { definitiveMiss = false }
        // lyrics.ovh plain fallback (%20 path encoding, not '+').
        if (plain.isBlank() && synced.isBlank()) runCatching {
            fun encPath(x: String) = URLEncoder.encode(x, "UTF-8").replace("+", "%20")
            val (code, body) = http2("https://api.lyrics.ovh/v1/" +
                encPath(song.artist) + "/" + encPath(song.title))
            if (code !in listOf(200, 404)) definitiveMiss = false
            plain = JSONObject(body).optString("lyrics")
        }.onFailure { definitiveMiss = false }
        withContext(Dispatchers.IO) {
            runCatching {
                file(ctx, song).writeText(
                    if (synced.isNotBlank() || plain.isNotBlank()) JSONObject()
                        .put("synced", synced).put("plain", plain).toString()
                    else if (definitiveMiss) JSONObject().put("none", true)
                        .put("ts", System.currentTimeMillis()).toString()
                    else return@runCatching)
            }
        }
        return parseLrc(synced) to plain
    }
}

object MusicPlayer {
    var current by mutableStateOf<Song?>(null)
    var playing by mutableStateOf(false)
    var positionMs by mutableLongStateOf(0L)
    /** Real duration of the current track from the player itself.
     *  Offline files scan with durationMs=0, so the banner and the
     *  seek bar read this instead of showing a full/empty bar. */
    var durationMs by mutableLongStateOf(0L)
    var queue by mutableStateOf<List<Song>>(emptyList())
    var queueIndex by mutableIntStateOf(-1)
    /** Truthful "Playing from X": set by the screen that started
     *  the queue, preserved across next/prev/queue taps. Never
     *  inferred from queue contents (audit 2026-12-17 panel 4). */
    var sourceLabel by mutableStateOf("")
    /** Buffering between play() and onPrepared, observable so the
     *  discs show loading instead of a lying Play icon. */
    var preparing by mutableStateOf(false)
    var lastError by mutableStateOf("")
    var speed by mutableFloatStateOf(1f)
    var shuffle by mutableStateOf(false)
    /** 0 = off, 1 = repeat all, 2 = repeat one (songs only). */
    var repeatMode by mutableIntStateOf(0)
    var sleepEndsAt by mutableLongStateOf(0L)
    /** Desired audio boost (loudness + bass); re-applied per track. */
    var boostOn by mutableStateOf(false)
    /** Crossfade length for song queues; 0 = off. */
    var crossfadeSec by mutableIntStateOf(0)
    /** Preload the next track so the join has no prepare gap. */
    var gaplessOn by mutableStateOf(true)
    /** Optional ambient visualizer (strong devices only, see UI). */
    var visualizerOn by mutableStateOf(false)
    var eqPreset by mutableIntStateOf(-1)
    private var prefsLoaded = false
    private var bassBoost: android.media.audiofx.BassBoost? = null
    private var loudness: android.media.audiofx.LoudnessEnhancer? = null
    // Gapless/crossfade: the next track, prepared ahead of time.
    private var nextPlayer: MediaPlayer? = null
    private var nextSong: Song? = null
    private var nextIndex = -1
    private var nextReady = false
    private var crossfading = false
    private var player: MediaPlayer? = null
    private var eq: Equalizer? = null
    private var generation = 0
    private var prepared = false
    private var pendingSeekMs: Long? = null
    private var cachedEqPresets: List<String>? = null
    private var sleepJob: Job? = null
    private var tickerJob: Job? = null
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    // Achievements listening credit: accumulate playing time, flush in
    // ~5s chunks (speed-aware) by kind; "Video audio" counts as watch.
    private var appCtx: Context? = null
    private var focusRequest: android.media.AudioFocusRequest? = null
    // Focus bookkeeping: a transient loss (call, alarm) resumes
    // on gain; a permanent loss never does; ducking is a volume
    // state every start/crossfade must honour, not a one-off.
    private var resumeOnFocusGain = false
    private var ducked = false
    private fun outVolume(): Float = if (ducked) 0.25f else 1f
    private fun pauseInternal() {
        runCatching { if (player?.isPlaying == true) player?.pause() }
        playing = false; flushListen()
        appCtx?.let { c -> current?.let { MusicNotify.show(c, it, false) } }
    }
    private val focusListener = android.media.AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            android.media.AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocusGain = false
                if (playing) pauseInternal()
            }
            android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (playing) { resumeOnFocusGain = true; pauseInternal() }
            }
            android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                ducked = true
                runCatching { player?.setVolume(outVolume(), outVolume()) }
            }
            android.media.AudioManager.AUDIOFOCUS_GAIN -> {
                if (ducked) {
                    ducked = false
                    runCatching { player?.setVolume(1f, 1f) }
                }
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    if (!playing && current != null) toggle()
                }
            }
        }
    }
    // Headphones unplugged / Bluetooth dropped: pause instead of
    // blasting the speaker. Registered while a track is loaded.
    private var noisyRegistered = false
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action ==
                android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY &&
                playing) {
                resumeOnFocusGain = false
                pauseInternal()
            }
        }
    }
    private fun registerNoisy(ctx: Context) {
        if (noisyRegistered) return
        runCatching {
            val filter = android.content.IntentFilter(
                android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(
                noisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else ctx.registerReceiver(noisyReceiver, filter)
            noisyRegistered = true
        }
    }
    private fun unregisterNoisy(ctx: Context) {
        if (!noisyRegistered) return
        noisyRegistered = false
        runCatching { ctx.unregisterReceiver(noisyReceiver) }
    }
    /** Exclusive audio focus: other apps pause when SeB music plays. */
    fun requestFocus(ctx: Context) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        if (Build.VERSION.SDK_INT >= 26) {
            val req = android.media.AudioFocusRequest.Builder(
                android.media.AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setOnAudioFocusChangeListener(focusListener)
                // We duck manually on CAN_DUCK; claiming
                // willPauseWhenDucked contradicted that.
                .setWillPauseWhenDucked(false).build()
            focusRequest = req; runCatching { am.requestAudioFocus(req) }
        } else @Suppress("DEPRECATION") runCatching {
            am.requestAudioFocus(focusListener, android.media.AudioManager.STREAM_MUSIC,
                android.media.AudioManager.AUDIOFOCUS_GAIN) }
    }
    private var pendingListenMs = 0L
    private fun flushListen() {
        val c = appCtx ?: return
        val song = current ?: return
        if (pendingListenMs <= 0) return
        val ms = pendingListenMs; pendingListenMs = 0
        if (song.artist == "Video audio") Achievements.recordWatchMs(c, ms)
        else Achievements.recordListenMs(c, song.kind, ms)
    }

    private fun loadPrefs(ctx: Context) {
        if (prefsLoaded) return; prefsLoaded = true
        val pr = ctx.getSharedPreferences("seb_music", Context.MODE_PRIVATE)
        crossfadeSec = pr.getInt("crossfade_sec", 0)
        gaplessOn = pr.getBoolean("gapless", true)
        visualizerOn = pr.getBoolean("visualizer", false)
        boostOn = pr.getBoolean("audio_boost", false)
        eqPreset = pr.getInt("eq_preset", -1)
    }
    private fun savePref(key: String, put: android.content.SharedPreferences.Editor.() -> Unit) {
        appCtx?.getSharedPreferences("seb_music", Context.MODE_PRIVATE)
            ?.edit()?.apply(put)?.apply()
    }
    fun setCrossfade(sec: Int) { crossfadeSec = sec
        savePref("crossfade_sec") { putInt("crossfade_sec", sec) }
        if (sec == 0 && !gaplessOn) clearNext() }
    fun setGapless(on: Boolean) { gaplessOn = on
        savePref("gapless") { putBoolean("gapless", on) }
        if (!on && crossfadeSec == 0) clearNext() }
    fun setVisualizer(on: Boolean) { visualizerOn = on
        savePref("visualizer") { putBoolean("visualizer", on) } }

    /** (Re)attach EQ/boost to a player's audio session. Desired state
     *  survives track changes; device refusals are silent here and
     *  reported by the explicit setters below. */
    private fun applyFx(mp: MediaPlayer) {
        runCatching { eq?.release() }; eq = null
        runCatching { bassBoost?.release() }; bassBoost = null
        runCatching { loudness?.release() }; loudness = null
        if (eqPreset >= 0) runCatching {
            eq = Equalizer(0, mp.audioSessionId).apply {
                enabled = true; usePreset(eqPreset.toShort()) } }
        if (boostOn) {
            runCatching { bassBoost =
                android.media.audiofx.BassBoost(0, mp.audioSessionId)
                    .apply { enabled = true; setStrength(650) } }
            runCatching { loudness =
                android.media.audiofx.LoudnessEnhancer(mp.audioSessionId)
                    .apply { setTargetGain(600); enabled = true } }
        }
    }
    private fun clearNext() {
        runCatching { nextPlayer?.release() }
        nextPlayer = null; nextSong = null; nextIndex = -1; nextReady = false
    }
    /** Index playback advances to after [finished], or null = stop.
     *  Mirrors advanceAfterCompletion exactly (repeat/shuffle/end). */
    private fun advanceTarget(finished: Song): Int? {
        if (!finished.isSongLike) return null
        if (repeatMode == 2) return queueIndex.takeIf { it in queue.indices }
        if (queue.isEmpty()) return null
        if (repeatMode == 0 && queueIndex >= queue.lastIndex && !shuffle)
            return null
        if (shuffle && queue.size > 1) {
            var r = queueIndex
            while (r == queueIndex) r = queue.indices.random()
            return r
        }
        return if (queueIndex < 0) 0 else (queueIndex + 1) % queue.size
    }
    /** Prepare the advance target ahead of time (gapless/crossfade).
     *  Any failure just clears it; completion falls back to play(). */
    private fun prepareNext(ctx: Context) {
        val cur = current ?: return
        if (!gaplessOn && crossfadeSec == 0) return
        // Shuffle picks once: keep the prepared track instead of
        // re-rolling (and re-preparing) on every ticker pass.
        if (shuffle && nextPlayer != null && nextIndex in queue.indices &&
            nextIndex != queueIndex) return
        val target = advanceTarget(cur)
        if (target == null || target == queueIndex) { clearNext(); return }
        if (nextIndex == target && nextPlayer != null) return
        clearNext()
        val song = queue.getOrNull(target) ?: return
        nextSong = song; nextIndex = target
        val mp = MediaPlayer(); nextPlayer = mp
        runCatching {
            mp.setAudioAttributes(android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                .build())
            mp.setOnPreparedListener { if (nextPlayer === mp) nextReady = true }
            mp.setOnErrorListener { _, _, _ ->
                if (nextPlayer === mp) clearNext(); true }
            mp.setDataSource(ctx, song.uri)
            mp.prepareAsync()
        }.onFailure { if (nextPlayer === mp) clearNext() }
    }
    /** Swap the prepared next track in as the live player. fadeMs > 0
     *  ramps old out / new in (crossfade); 0 = instant gapless join.
     *  Returns false when nothing usable is prepared. */
    private fun adoptNext(ctx: Context, fadeMs: Long): Boolean {
        val mp = nextPlayer ?: return false
        val song = nextSong ?: return false
        if (!nextReady || crossfading) return false
        val old = player
        val gen = ++generation
        nextPlayer = null; nextSong = null; nextReady = false
        player = mp; prepared = true; preparing = false
        crossfading = fadeMs > 0
        flushListen()
        current = song; queueIndex = nextIndex; nextIndex = -1
        positionMs = 0; playing = true; lastError = ""
        durationMs = runCatching { mp.duration.toLong() }
            .getOrDefault(0L).takeIf { it > 0 } ?: song.durationMs
        MusicStore.touchRecent(ctx, song)
        runCatching { mp.playbackParams = mp.playbackParams.setSpeed(speed) }
        mp.setOnCompletionListener {
            if (gen != generation) return@setOnCompletionListener
            prepared = false; playing = false; flushListen()
            if (!adoptNext(ctx, 0)) advanceAfterCompletion(ctx, song)
        }
        mp.setOnErrorListener { _, _, _ ->
            if (gen == generation) {
                prepared = false; playing = false
                lastError = "Could not play ${song.title} — check connection"
                MusicNotify.show(ctx, song, false)
            }
            true
        }
        applyFx(mp)
        if (fadeMs > 0) {
            runCatching { mp.setVolume(0f, 0f); mp.start() }
            scope.launch {
                val steps = (fadeMs / 100).coerceIn(1, 100).toInt()
                for (i in 1..steps) {
                    delay(fadeMs / steps)
                    val f = i.toFloat() / steps
                    runCatching { mp.setVolume(f * outVolume(), f * outVolume()) }
                    runCatching { old?.setVolume((1f - f) * outVolume(), (1f - f) * outVolume()) }
                }
                runCatching { old?.release() }
                crossfading = false
            }
        } else {
            runCatching { mp.setVolume(outVolume(), outVolume()); mp.start() }
            runCatching { old?.release() }
        }
        MusicNotify.show(ctx, song, true)
        return true
    }

    fun play(ctx: Context, song: Song, newQueue: List<Song> = listOf(song),
             source: String? = null, indexOverride: Int? = null,
             startMs: Long? = null) {
        loadPrefs(ctx)
        clearNext(); crossfading = false
        flushListen()
        val gen = ++generation
        prepared = false; preparing = true
        // A seek made after ended/error survives the replay tap:
        // toggle() passes it as startMs instead of losing it here.
        pendingSeekMs = startMs?.takeIf { it > 0 }
        if (source != null) sourceLabel = source
        else if (newQueue !== queue)
            sourceLabel = song.album.trim().ifBlank { "Your library" }
        resumeOnFocusGain = false
        appCtx = ctx.applicationContext
        registerNoisy(ctx.applicationContext)
        Achievements.ensureSeeded(ctx)
        queue = newQueue
        // Index identity first: duplicate queue entries must
        // highlight/advance from the tapped copy, not the first.
        queueIndex = indexOverride?.takeIf { it in newQueue.indices }
            ?: newQueue.indexOfFirst { it.id == song.id && it.uri == song.uri }
                .takeIf { it >= 0 } ?: newQueue.indexOf(song)
        runCatching { player?.release() }; player = null
        runCatching { eq?.release() }; eq = null
        runCatching { bassBoost?.release() }; bassBoost = null
        runCatching { loudness?.release() }; loudness = null
        // Long-form (podcast/audiobook) resumes where you left off.
        val resumeMs = if (!song.isSongLike) LongFormStore.resume(ctx, song.id) else 0L
        requestFocus(ctx)
        // UI responsive immediately; playing flips true only onPrepared.
        current = song; playing = false; lastError = ""
        durationMs = song.durationMs
        positionMs = startMs?.takeIf { it > 0 }
            ?: if (resumeMs > 5_000) resumeMs else 0
        MusicNotify.show(ctx, song, false)
        MusicStore.touchRecent(ctx, song)
        val mp = MediaPlayer()
        player = mp
        val started = runCatching {
            mp.setAudioAttributes(android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build())
            // All listeners registered BEFORE prepareAsync.
            mp.setOnPreparedListener { p ->
                if (gen != generation) return@setOnPreparedListener
                prepared = true; preparing = false
                runCatching { p.duration.toLong() }.getOrNull()
                    ?.takeIf { it > 0 }?.let { durationMs = it }
                val pending = pendingSeekMs; pendingSeekMs = null
                if (pending != null) runCatching { p.seekTo(pending.toInt()) }
                else if (resumeMs > 5_000 && (song.durationMs <= 0 || resumeMs < song.durationMs - 10_000))
                    runCatching { p.seekTo(resumeMs.toInt()) }
                runCatching { p.playbackParams = p.playbackParams.setSpeed(speed) }
                applyFx(p)
                runCatching { p.setVolume(outVolume(), outVolume()); p.start() }
                playing = true
                appCtx?.let { MusicNotify.show(it, song, true) }
            }
            mp.setOnErrorListener { _, _, _ ->
                if (gen != generation) return@setOnErrorListener true
                prepared = false; preparing = false; playing = false
                val u = song.uri.toString()
                val alt = when {
                    u.contains("ice1.somafm.com") -> u.replace("ice1.", "ice2.")
                    u.contains("ice2.somafm.com") -> u.replace("ice2.", "ice3.")
                    else -> null
                }
                if (alt != null && current?.id == song.id) {
                    play(ctx, song.copy(uri = Uri.parse(alt)), queue)
                } else {
                    lastError = "Could not play ${song.title} — check connection"
                    appCtx?.let { c -> MusicNotify.show(c, song, false) }
                }
                true
            }
            mp.setOnCompletionListener {
                if (gen != generation) return@setOnCompletionListener
                prepared = false; preparing = false
                playing = false; flushListen()
                if (!song.isSongLike) LongFormStore.clearResume(ctx, song.id)
                // Gapless join when the next track is already prepared.
                if (!adoptNext(ctx, 0)) advanceAfterCompletion(ctx, song)
            }
            mp.setDataSource(ctx, song.uri)
            mp.prepareAsync()
        }.isSuccess
        if (!started) {
            if (gen == generation) {
                prepared = false; playing = false
                preparing = false
                lastError = "Could not play ${song.title} — check connection"
                runCatching { mp.release() }
                if (player === mp) player = null
                MusicNotify.show(ctx, song, false)
            }
            return
        }
        // Foreground service keeps playback alive in background /
        // screen off; onTaskRemoved + stop() end it with the app.
        MusicService.start(ctx)
        if (tickerJob?.isActive != true) {
            tickerJob = scope.launch { var ticks = 0
                while (current != null) { delay(500); ticks++
                // One bad pass must never kill the ticker (that left
                // progress frozen at 0:00 while playing).
                runCatching {
                runCatching { if (player?.isPlaying == true) {
                    positionMs = player!!.currentPosition.toLong()
                    pendingListenMs += (500 * speed).toLong()
                    if (ticks % 10 == 0) flushListen()
                } }
                val c = current
                // Gapless/crossfade: prepare the next track inside the
                // last seconds, then fade into it when due. Shuffle or
                // repeat changes invalidate the prepared target.
                if (c != null && playing && c.isSongLike && c.durationMs > 0 &&
                    (gaplessOn || crossfadeSec > 0)) {
                    val remain = c.durationMs - positionMs
                    val window = maxOf(20_000L, (crossfadeSec + 15) * 1000L)
                    if (remain in 1..window) {
                        val target = advanceTarget(c)
                        if (target != null && target != nextIndex &&
                            nextPlayer != null && !shuffle) clearNext()
                        appCtx?.let { prepareNext(it) }
                        if (crossfadeSec > 0 && remain <= crossfadeSec * 1000L)
                            appCtx?.let { adoptNext(it, remain.coerceAtLeast(200)) }
                    }
                }
                // Notification at most every 15s from the ticker (state
                // changes notify immediately elsewhere).
                if (c != null && ticks % 30 == 0 && playing)
                    appCtx?.let { MusicNotify.show(it, c, true) }
                // Persist long-form resume position every ~5 seconds.
                if (c != null && !c.isSongLike && ticks % 10 == 0 && positionMs > 0)
                    appCtx?.let { LongFormStore.saveResume(it, c.id, positionMs) } }
                } } }
    }
    /** Full teardown for Activity onDestroy (coordinator wires it). */
    fun stop(ctx: Context) {
        generation++
        tickerJob?.cancel(); tickerJob = null
        flushListen()
        sleepJob?.cancel(); sleepJob = null
        clearNext(); crossfading = false
        runCatching { player?.release() }; player = null
        runCatching { eq?.release() }; eq = null
        runCatching { bassBoost?.release() }; bassBoost = null
        runCatching { loudness?.release() }; loudness = null
        sleepEndsAt = 0L
        prepared = false; preparing = false; pendingSeekMs = null
        resumeOnFocusGain = false; ducked = false
        unregisterNoisy(ctx.applicationContext)
        current = null; playing = false; positionMs = 0; sourceLabel = ""
        queue = emptyList(); queueIndex = -1
        MusicService.stopQuietly(ctx)
        MusicNotify.cancel(ctx)
        runCatching {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE)
                as android.media.AudioManager
            if (Build.VERSION.SDK_INT >= 26) focusRequest?.let { am.abandonAudioFocusRequest(it) }
            else @Suppress("DEPRECATION") am.abandonAudioFocus(focusListener)
        }
        focusRequest = null
        appCtx = null
    }
    fun pause() { if (playing) toggle() }
    /** Pull the live position into state (UI poll safety net so the
     *  progress can never sit at 0:00 while audio is playing). */
    fun syncPosition() {
        runCatching { if (player?.isPlaying == true)
            positionMs = player!!.currentPosition.toLong() }
    }
    fun toggle() {
        val p = player
        if (p == null || !prepared) {
            // Dead/finished/errored player with a track still
            // loaded: Play replays it instead of doing nothing
            // forever. Still-buffering is left alone.
            val song = current
            val ctx = appCtx
            if (!preparing && song != null && ctx != null)
                play(ctx, song, queue.ifEmpty { listOf(song) },
                    startMs = pendingSeekMs)
            return
        }
        runCatching {
            if (p.isPlaying) { p.pause(); playing = false; flushListen()
                resumeOnFocusGain = false }
            else { appCtx?.let { requestFocus(it); MusicService.start(it) }
                p.setVolume(outVolume(), outVolume())
                p.start(); playing = true }
        }
        appCtx?.let { c -> current?.let { MusicNotify.show(c, it, playing) } }
    }
    fun seek(ms: Long) {
        val target = if (durationMs > 0)
            ms.coerceIn(0, durationMs) else ms.coerceAtLeast(0)
        if (!prepared) { // e.g. chapter tap right after play(): apply onPrepared
            pendingSeekMs = target; positionMs = target
        } else {
            runCatching { player?.seekTo(target.toInt()); positionMs = target }
        }
        // Card + session scrubber follow the seek immediately,
        // not on the next ticker pass.
        appCtx?.let { c -> current?.let { MusicNotify.show(c, it, playing) } }
    }
    fun applySpeed(v: Float) {
        speed = v
        if (prepared) runCatching {
            player?.let { it.playbackParams = it.playbackParams.setSpeed(v) } }
        appCtx?.let { c -> current?.let { MusicNotify.show(c, it, playing) } }
    }
    fun skipBy(ms: Long) = seek((positionMs + ms).coerceAtLeast(0))
    private fun advanceAfterCompletion(ctx: Context, finished: Song) {
        if (finished.isSongLike && repeatMode == 2) {
            play(ctx, finished, queue); return
        }
        if (finished.isSongLike && repeatMode == 0 && queue.isNotEmpty() &&
            queueIndex >= queue.lastIndex && !shuffle) {
            playing = false
            if (durationMs > 0) positionMs = durationMs
            appCtx?.let { c -> current?.let { MusicNotify.show(c, it, false) } }
            return
        }
        // Never wrap-repeat a single non-song item, and stop at the end
        // of a non-song queue instead of wrapping to the first chapter.
        if (!finished.isSongLike &&
            (queue.size <= 1 || queueIndex >= queue.lastIndex)) {
            playing = false
            appCtx?.let { c -> current?.let { MusicNotify.show(c, it, false) } }
            return
        }
        next(ctx)
    }
    fun next(ctx: Context) {
        if (queue.isEmpty()) { playing = false; return }
        val i = if (queueIndex in queue.indices) queueIndex
            else queue.indexOfFirst { it.id == current?.id && it.uri == current?.uri }
        val n = if (shuffle && queue.size > 1 &&
            current?.isSongLike == true) {
            var r = i
            while (r == i) r = queue.indices.random()
            r
        } else if (i < 0) 0 else (i + 1) % queue.size
        play(ctx, queue[n], queue)
    }
    /** Swipe action: play this song right after the current one. */
    fun enqueueNext(song: Song): Boolean {
        if (current?.id == song.id) return false
        clearNext()
        val list = queue.toMutableList()
        list.removeAll { it.id == song.id && it.uri == song.uri }
        val at = if (queueIndex in list.indices) queueIndex + 1 else list.size
        list.add(at.coerceIn(0, list.size), song)
        queue = list
        if (current != null) queueIndex =
            list.indexOfFirst { it.id == current!!.id && it.uri == current!!.uri }
        return true
    }
    fun removeFromQueue(index: Int) {
        if (index !in queue.indices || index == queueIndex) return
        clearNext()
        val list = queue.toMutableList(); list.removeAt(index)
        queue = list
        if (index < queueIndex) queueIndex--
    }
    fun prev(ctx: Context) {
        if (queue.isEmpty()) return
        if (positionMs > 3000) { seek(0); return }
        val i = if (queueIndex in queue.indices) queueIndex
            else queue.indexOfFirst { it.id == current?.id && it.uri == current?.uri }
        val n = if (i <= 0) queue.lastIndex else i - 1
        play(ctx, queue[n], queue)
    }
    fun sleepTimer(minutes: Int) { sleepJob?.cancel()
        sleepEndsAt = if (minutes > 0)
            System.currentTimeMillis() + minutes * 60_000L else 0L
        if (minutes > 0) sleepJob = scope.launch { delay(minutes * 60_000L)
            runCatching { player?.pause() }; playing = false
            resumeOnFocusGain = false; sleepEndsAt = 0L
            appCtx?.let { c -> current?.let { MusicNotify.show(c, it, false) } } } }
    /** Audio boost = loudness enhancer + bass boost on the live
     *  session, remembered across tracks. False = device refused
     *  (or nothing is playing yet — it applies on the next track). */
    fun setBoost(on: Boolean): Boolean {
        boostOn = on
        savePref("audio_boost") { putBoolean("audio_boost", on) }
        val p = player ?: return true
        applyFx(p)
        return !on || bassBoost != null || loudness != null
    }
    fun setEqPreset(preset: Short): Boolean {
        eqPreset = preset.toInt()
        savePref("eq_preset") { putInt("eq_preset", eqPreset) }
        val p = player ?: return true
        applyFx(p)
        return eq != null
    }
    fun eqPresets(): List<String> {
        cachedEqPresets?.let { return it }
        val list = try {
            val e = Equalizer(0, 0)
            val names = (0 until e.numberOfPresets).map { e.getPresetName(it.toShort()) }
            e.release(); names
        } catch (ex: Exception) { emptyList() }
        cachedEqPresets = list
        return list
    }
}

object MusicStore {
    /** Observable mutation ticks: notification heart / playlist
     *  import write the store directly, and every composed screen
     *  must see it without waiting for a rescan. */
    var likedTick by mutableIntStateOf(0)
    var playlistsTick by mutableIntStateOf(0)
    private fun p(ctx: Context) = ctx.getSharedPreferences("seb_music", Context.MODE_PRIVATE)
    private fun ids(ctx: Context, k: String) =
        (p(ctx).getString(k, "") ?: "").split(',').mapNotNull { it.toLongOrNull() }
    fun liked(ctx: Context) = ids(ctx, "liked").toSet()
    fun toggleLiked(ctx: Context, id: Long) {
        val s = liked(ctx).toMutableSet(); if (!s.add(id)) s.remove(id)
        p(ctx).edit().putString("liked", s.joinToString(",")).apply()
        likedTick++ }
    fun recent(ctx: Context) = ids(ctx, "recent")
    fun touchRecent(ctx: Context, song: Song) {
        val list = (listOf(song.id) + recent(ctx)).distinct().take(50)
        val counts = playCounts(ctx).toMutableMap()
        counts[song.id] = (counts[song.id] ?: 0) + 1
        val o = JSONObject(); counts.forEach { (k, v) -> o.put(k.toString(), v) }
        p(ctx).edit().putString("recent", list.joinToString(","))
            .putString("play_counts", o.toString()).apply() }
    fun playCounts(ctx: Context): Map<Long, Int> = try {
        val o = JSONObject(p(ctx).getString("play_counts", "{}") ?: "{}")
        o.keys().asSequence().mapNotNull { k ->
            k.toLongOrNull()?.let { it to o.optInt(k) } }.toMap()
    } catch (e: Exception) { emptyMap() }
    fun densityCompact(ctx: Context) =
        p(ctx).getBoolean("density_compact", true)
    fun setDensityCompact(ctx: Context, compact: Boolean) =
        p(ctx).edit().putBoolean("density_compact", compact).apply()
    fun playlists(ctx: Context): Map<String, List<Long>> = try {
        val o = JSONObject(p(ctx).getString("playlists", "{}") ?: "{}")
        o.keys().asSequence().associateWith { k ->
            val a = o.getJSONArray(k); (0 until a.length())
                .map { a.getLong(it) }.distinct() }
    } catch (e: Exception) { emptyMap() }
    fun addToPlaylist(ctx: Context, name: String, id: Long) {
        val map = playlists(ctx).toMutableMap()
        map[name] = ((map[name] ?: emptyList()) + id).distinct()
        val o = JSONObject(); map.forEach { (k, v) -> o.put(k, JSONArray(v)) }
        p(ctx).edit().putString("playlists", o.toString()).apply()
        playlistsTick++ }
    /** Create an empty user playlist (Your Library "Create
     *  playlist"); songs are added later from Now Playing. */
    fun createPlaylist(ctx: Context, name: String): Boolean {
        val clean = name.trim()
        if (clean.isBlank() || playlists(ctx).containsKey(clean))
            return false
        val map = playlists(ctx).toMutableMap()
        map[clean] = emptyList()
        val o = JSONObject(); map.forEach { (k, v) ->
            o.put(k, JSONArray(v)) }
        p(ctx).edit().putString("playlists", o.toString()).apply()
        playlistsTick++; return true }
    /** Real offline-download count (files SeB saved), not a stale pref. */
    fun downloadCount(ctx: Context): Int =
        File(ctx.filesDir, "music_offline").listFiles()
            ?.count { it.isFile && isAudioFileName(it.name) }
            ?: p(ctx).getInt("downloads_count", 0)
    fun setDownloadCount(ctx: Context, n: Int) =
        p(ctx).edit().putInt("downloads_count", n).apply()
    fun qualityLabel(ctx: Context): String =
        p(ctx).getString("quality", "Very high") ?: "Very high"
    fun setQualityLabel(ctx: Context, label: String) =
        p(ctx).edit().putString("quality", label).apply()
    /** Audio quality is real: it sets the MP3 bitrate every
     *  link-download audio extraction uses (LinkDownloader reads
     *  this; the Downloads sheet label/estimate match it). */
    fun qualityBitrateKbps(ctx: Context): Int =
        when (qualityLabel(ctx)) {
            "Normal" -> 128; "High" -> 192; else -> 320 }
    /** Real bytes of SeB's offline music folder. */
    fun librarySizeLabel(ctx: Context): String {
        val b = listOf("music_offline", "podcasts").sumOf { dir ->
            File(ctx.filesDir, dir).walkTopDown()
                .filter { it.isFile }.sumOf { it.length() } }
        return when {
            b <= 0L -> "0 KB"
            b >= 1024L * 1024 * 1024 -> String.format(
                java.util.Locale.US, "%.1f GB", b / (1024.0 * 1024 * 1024))
            b >= 1024L * 1024 -> String.format(
                java.util.Locale.US, "%.1f MB", b / (1024.0 * 1024))
            else -> String.format(java.util.Locale.US, "%.0f KB", b / 1024.0)
        }
    }
    fun share(ctx: Context, song: Song) {
        runCatching {
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "audio/*"
                putExtra(Intent.EXTRA_STREAM, song.uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(Intent.createChooser(i, "Share").addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

fun isAudioFileName(name: String): Boolean =
    name.lowercase().substringAfterLast('.', "") in
        setOf("mp3", "m4a", "aac", "ogg", "opus", "flac", "wav")

fun scanSongs(ctx: Context): List<Song> {
    val out = mutableListOf<Song>()
    val proj = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE,
        MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.ALBUM_ID,
        MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.IS_MUSIC)
    ctx.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj,
        null, null,
        "${MediaStore.Audio.Media.TITLE} ASC")?.use { c ->
        while (c.moveToNext()) {
            val id = c.getLong(0)
            val album = c.getString(3) ?: ""; val dur = c.getLong(4)
            val title0 = c.getString(1) ?: ""
            val path0 = (c.getString(6) ?: "").lowercase()
            val isMusic = c.getInt(7) != 0
            // Classify by MediaStore flag + folder ONLY. Title-word
            // heuristics ("Call Me", "Voice of...") and a 20-minute
            // cap used to vanish real songs from Songs (panel 1 F5).
            val recFolder = listOf("whatsapp", "/recordings/",
                "/voice recorder/", "/call recordings/")
                .any { path0.contains(it) }
            val kind = when {
                album.contains("audiobook", true) -> "audiobook"
                !isMusic || recFolder -> "recording"
                else -> "song"
            }
            out += Song(id, c.getString(1) ?: "Unknown", c.getString(2) ?: "Unknown artist",
                album, dur,
                ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id), kind, c.getLong(5))
        }
    }
    // Offline-saved copies inside SeB (songs + downloaded podcast episodes)
    File(ctx.filesDir, "music_offline").listFiles()?.forEach { f ->
        // Completed audio only: partials/non-audio in this folder
        // used to pollute Songs as duration-0 "Saved in SeB" rows.
        if (f.isFile && isAudioFileName(f.name))
            out += Song(-f.name.hashCode().toLong(), f.nameWithoutExtension,
                "Saved in SeB", "", 0, Uri.fromFile(f),
                downloaded = true) }
    File(ctx.filesDir, "podcasts").walkTopDown().filter { it.isFile }.forEach { f ->
        out += Song(-f.absolutePath.hashCode().toLong(), f.nameWithoutExtension,
            f.parentFile?.name ?: "Podcast", "Podcast", 0, Uri.fromFile(f), "podcast") }
    return dedupeSongs(out)
}

/** Normalized identity for duplicate detection: case, punctuation,
 *  featuring/remaster tails and unknown-artist placeholders removed. */
fun songIdentityKey(title: String, artist: String): String {
    fun norm(x: String) = x.lowercase()
        .replace(Regex("\\(feat\\.?[^)]*\\)|\\[feat\\.?[^]]*]"), " ")
        .replace(Regex("\\((remaster|remastered|official|audio|lyrics?)[^)]*\\)"), " ")
        .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
        .replace(Regex("\\s+"), " ").trim()
    val a = norm(artist)
    val realArtist = a.isNotBlank() && a !in
        setOf("unknown artist", "unknown", "saved in seb", "podcast")
    return norm(title) + "|" + if (realArtist) a else ""
}

/** One card per song: the same track via MediaStore + an offline copy
 *  (unknown duration/artist), or repeated MediaStore rows, collapses
 *  to the richest entry. Different durations (>3s apart) are real
 *  different versions and both stay. Ids are made unique last, since
 *  list keys and playlists key on them. */
fun dedupeSongs(all: List<Song>): List<Song> {
    fun richness(x: Song) = (if (x.durationMs > 0) 2 else 0) +
        (if (x.albumId != 0L) 1 else 0) +
        (if (songIdentityKey(x.title, x.artist).endsWith("|")) 0 else 2) +
        (if (x.album.isNotBlank()) 1 else 0) +
        (if (x.uri.scheme == "content") 1 else 0)
    val kept = mutableListOf<Song>()
    for (song in all.distinctBy { it.uri.toString() + "|" + it.title + "|" + it.artist }) {
        val key = songIdentityKey(song.title, song.artist)
        val at = kept.indexOfFirst { other ->
            val otherKey = songIdentityKey(other.title, other.artist)
            val sameTitle = key.substringBefore('|') ==
                otherKey.substringBefore('|')
            val artistOk = key == otherKey || key.endsWith("|") ||
                otherKey.endsWith("|")
            val durOk = song.durationMs <= 0 || other.durationMs <= 0 ||
                kotlin.math.abs(song.durationMs - other.durationMs) <= 3_000
            val kindOk = song.kind == other.kind ||
                (song.isSongLike && other.isSongLike)
            sameTitle && artistOk && durOk && kindOk
        }
        if (at < 0) kept += song
        else {
            // Downloaded-ness survives collapsing into the richer
            // MediaStore copy, or the Downloads tab loses the song
            // while the drawer still counts its file (panel 1 F6).
            val dl = song.downloaded || kept[at].downloaded
            if (richness(song) > richness(kept[at]))
                kept[at] = song.copy(downloaded = dl)
            else if (dl && !kept[at].downloaded)
                kept[at] = kept[at].copy(downloaded = true)
        }
    }
    val seen = mutableSetOf<Long>()
    return kept.map { song ->
        if (seen.add(song.id)) song else {
            var id = -kotlin.math.abs(song.uri.toString().hashCode().toLong()) - 1
            while (!seen.add(id)) id--
            song.copy(id = id)
        }
    }
}

private fun enc2(s: String) = URLEncoder.encode(s, "UTF-8")
private suspend fun http2(url: String, method: String = "GET", body: String? = null,
                          headers: Map<String, String> = emptyMap()): Pair<Int, String> =
    withContext(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method; c.connectTimeout = 5000; c.readTimeout = 8000
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toByteArray()) } }
        val code = c.responseCode
        code to ((if (code in 200..299) c.inputStream else c.errorStream)
            ?.bufferedReader()?.use { it.readText() } ?: "")
    }


data class LyricLine(val ms: Long, val text: String)
fun parseLrc(lrc: String): List<LyricLine> {
    val re = Regex("""\[(\d+):(\d+(?:\.\d+)?)]\s*(.*)""")
    return lrc.lines().mapNotNull { line ->
        val m = re.find(line) ?: return@mapNotNull null
        val ms = m.groupValues[1].toLong() * 60000 + (m.groupValues[2].toDouble() * 1000).toLong()
        LyricLine(ms, m.groupValues[3].trim())
    }.filter { it.text.isNotBlank() }.sortedBy { it.ms }
}


/** Artist image: their album/track artwork first, then fetched artist
 *  image (Deezer artist picture / iTunes), generated cover last. */
@Composable
fun ArtistArtwork(artist: String, songs: List<Song>,
                  modifier: Modifier = Modifier,
                  allowNetwork: Boolean = true) {
    val ctx = LocalContext.current
    var bmp by remember(artist) { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(artist) {
        bmp = withContext(Dispatchers.IO) {
            ArtCache.gate.withPermit {
                var found: android.graphics.Bitmap? = null
                // At most one local-song attempt (was up to 4 network searches).
                songs.firstOrNull()?.let { song ->
                    found = runCatching { ArtCache.load(ctx, song) }.getOrNull()
                }
                if (found == null && allowNetwork) runCatching {
                    val json = netText("https://api.deezer.com/search/artist?q=" +
                        enc2(artist) + "&limit=1")
                    val first = JSONObject(json).optJSONArray("data")?.optJSONObject(0)
                    val pic = first?.optString("picture_big")?.ifBlank {
                        first.optString("picture_medium") }
                    if (!pic.isNullOrBlank())
                        found = decodeSampled(netBytesCapped(pic), 360)
                }
                found
            }
        }
    }
    Box(modifier.background(musicSurfaceHigh()), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) FittedArtwork(b, Modifier.fillMaxSize())
        else GeneratedCover(artist, Modifier.fillMaxSize(),
            textless = true)
    }
}

/** Animated equalizer bars shown on the currently playing item. */
@Composable
fun PlayingIndicator(modifier: Modifier = Modifier) {
    if (!Settings.animationsOn) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.Bottom) {
            listOf(7, 13, 9, 12).forEach { h ->
                Box(Modifier.width(3.dp).height(h.dp)
                    .clip(RoundedCornerShape(2.dp)).background(Amber))
            }
        }
        return
    }
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "eq")
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom) {
        listOf(420, 300, 520, 360).take(if (Perf.tier <= 1) 3 else 4).forEachIndexed { i, dur ->
            val h by transition.animateFloat(0.25f, 1f,
                androidx.compose.animation.core.infiniteRepeatable(
                    androidx.compose.animation.core.tween(dur,
                        easing = androidx.compose.animation.core.FastOutSlowInEasing),
                    androidx.compose.animation.core.RepeatMode.Reverse,
                    androidx.compose.animation.core.StartOffset(i * 90)), label = "eq$i")
            // Draw-layer scale, not animated layout height:
            // height animation relayouts the row every frame.
            Box(Modifier.width(3.dp).height(14.dp)
                .graphicsLayer {
                    scaleY = h.coerceIn(0.22f, 1f)
                    transformOrigin =
                        androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                }
                .clip(RoundedCornerShape(2.dp)).background(Amber))
        }
    }
}


// ---- Music design system (original SeB dark-amber identity) ----
// Root causes of the old ugliness, fixed here once for every surface:
//  * every card wore the same gradient + gold border, so nothing had
//    hierarchy and gold stopped meaning "selected / play";
//  * tiles were a different width/height in every section;
//  * every song row was a bordered card (heavy, unequal heights);
//  * four rows of chrome (header/search/segments/filters) sat above
//    the content; amber text was used for plain information.
// Now: flat charcoal surfaces lifted just enough to read as cards on
// the background, hairline white borders, gold reserved for play /
// selection / progress, ONE tile size, flat fixed-height song rows,
// and motion everywhere that adapts to the device (see musicEnter).
private fun musicSurface(): Color = lerp(Card, Color.White, 0.045f)
private fun musicSurfaceHigh(): Color = lerp(Card, Color.White, 0.085f)
private fun musicBorderColor(): Color = Amber.copy(alpha = 0.55f) // SebSpec.AccentActive alpha
private fun musicHairline(): Color = SebSpec.Hairline

/** Flat raised card: distinct from the background, no gradient, no
 *  gold unless [selected]. */
private fun Modifier.musicCard(radius: Int = 20, selected: Boolean = false): Modifier =
    // New style: rL card, Card surface, GoldBorder hairline.
    this.clip(RoundedCornerShape(radius.dp))
        .background(if (selected) musicSurfaceHigh() else Card)
        .border(1.dp, if (selected) Amber else GoldBorder,
            RoundedCornerShape(radius.dp))

/** Calm charcoal background with the faintest warm top light.
 *  Fallback for non-Spec themes only: with the Spec background
 *  style, sebSpecBackground (Ui.kt) paints the layered
 *  grid/bloom/vignette/grain over this brush. */
private fun musicBackgroundBrush() =
    androidx.compose.ui.graphics.Brush.verticalGradient(listOf(
        lerp(Bg, Amber, 0.035f), Bg, lerp(Bg, Color.Black, 0.40f)))

// -- Motion ------------------------------------------------------------
// One entrance language: fade + gentle scale, staggered by index.
// NO translation, ever: Tank's Artist grid (2026-12-18) showed
// rows overlapping each other, and a retained graphicsLayer
// offset is exactly the class of bug that draws an item over
// its neighbour. Alpha/scale cannot move an item out of its
// measured layout slot, finished or interrupted.
// Seen-keys are scoped to ONE Music entry (v2.7.2 audit): the
// old process-global set meant entrances never replayed after
// the first visit ever, leaked across profiles, and grew
// unbounded with every song row scrolled past. MusicScreen
// clears it on entry and on dispose; within an entry,
// scrolling back up / revisiting a tab does not replay.
// Weak tier: shorter fade only, never none (toggle decides).
// Alpha floor 0.88: the old 0.25 floor ghosted rows in.
private val musicSeenKeys = LinkedHashSet<String>()

/** Start/end one Music entry's entrance scope. */
internal fun musicEnterScopeReset() { musicSeenKeys.clear() }

@Composable
private fun Modifier.musicEnter(key: String, index: Int = 0): Modifier {
    if (!Settings.animationsOn) return this
    val first = remember(key) {
        if (key in musicSeenKeys) false
        else {
            musicSeenKeys.add(key)
            // Cap: drop oldest keys rather than grow forever
            // on a huge library scroll within one entry.
            while (musicSeenKeys.size > 600)
                musicSeenKeys.remove(musicSeenKeys.first())
            true
        }
    }
    if (!first) return this
    val anim = remember(key) {
        androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(key) {
        try {
            if (index > 0) delay(minOf(index, 8) *
                if (Motion.fadeOnly) 18L else 38L)
            anim.animateTo(1f, androidx.compose.animation.core.tween(
                Motion.ms(370),
                easing = androidx.compose.animation.core.FastOutSlowInEasing))
        } finally {
            // Interrupted (tab switch mid-entrance) must settle
            // fully visible, never freeze half-transformed.
            if (anim.value < 1f) anim.snapTo(1f)
        }
    }
    return this.then(Modifier.graphicsLayer {
        alpha = 0.88f + 0.12f * anim.value
        val s = if (Motion.fadeOnly) 1f
            else 0.985f + 0.015f * anim.value
        scaleX = s; scaleY = s
    })
}

/** Press feedback for cards/tiles: gentle scale while touched.
 *  Returns the interaction source to hand to clickable(). */
@Composable
private fun rememberMusicPress(): Pair<Modifier, androidx.compose.foundation.interaction.MutableInteractionSource> {
    val interaction = remember {
        androidx.compose.foundation.interaction.MutableInteractionSource() }
    return Modifier.pressScale(interaction) to interaction
}

/** The one gold play/pause disc. Icon crossfades and the disc gives a
 *  small spring pop on toggle; still on weak / reduced-motion. */
@Composable
private fun PlayDisc(size: Int, playing: Boolean, label: String,
                     preparing: Boolean = false,
                     onClick: () -> Unit) {
    val scale by androidx.compose.animation.core.animateFloatAsState(
        if (!Settings.animationsOn || playing) 1f else 0.96f,
        androidx.compose.animation.core.spring(
            dampingRatio = 0.55f, stiffness = 420f), label = "playDisc")
    val (press, interaction) = rememberMusicPress()
    Box(Modifier.size(size.dp).then(press)
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .clip(CircleShape).background(Amber)
        .clickable(interactionSource = interaction,
            indication = null) { onClick() },
        contentAlignment = Alignment.Center) {
        if (preparing) {
            // Buffering is visible, never a lying Play icon.
            SebLoading(size = (size * 0.52f).dp, color = Color.Black)
        } else androidx.compose.runtime.key(playing) {
            Icon(if (playing) Icons.Outlined.Pause
                else Icons.Outlined.PlayArrow, label,
                tint = Color.Black,
                modifier = Modifier.size((size * 0.52f).dp)
                    .sebEnter(0))
        }
    }
}

/** Equal selectable chip with optically centered label (replaces
 *  FilterChip, whose label sat off-center and widths varied). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MusicChip(label: String, selected: Boolean,
                      modifier: Modifier = Modifier,
                      small: Boolean = false,
                      onLongClick: (() -> Unit)? = null,
                      onClick: () -> Unit) {
    val bg by androidx.compose.animation.animateColorAsState(
        if (selected) Amber else musicSurfaceHigh(),
        androidx.compose.animation.core.tween(
            Motion.screenMs),
        label = "musicChip")
    val (press, interaction) = rememberMusicPress()
    Box(modifier.then(press).heightIn(min = if (small) 32.dp else 40.dp)
        .clip(RoundedCornerShape(999.dp))
        .background(bg)
        .border(1.dp, if (selected) Amber else musicHairline(),
            RoundedCornerShape(999.dp))
        .combinedClickable(interactionSource = interaction,
            indication = null, onClick = onClick,
            onLongClick = onLongClick)
        .padding(horizontal = if (small) 6.dp else 10.dp,
            vertical = if (small) 3.dp else 6.dp),
        contentAlignment = Alignment.Center) {
        Text(label, fontSize = if (small) 11.5.sp else 12.5.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontWeight = if (selected) FontWeight.SemiBold
                else FontWeight.Medium,
            color = if (selected) Color.Black else TextMain)
    }
}

/** Primary (gold) / secondary (outline) pill action, equal height,
 *  centered icon+label. Play and Shuffle everywhere use this pair. */
@Composable
private fun MusicActionPill(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
                            primary: Boolean, modifier: Modifier = Modifier,
                            onClick: () -> Unit) {
    val (press, interaction) = rememberMusicPress()
    Row(modifier.then(press).height(42.dp)
        .clip(RoundedCornerShape(999.dp))
        .background(if (primary) Amber else Color.Transparent)
        .border(1.dp, if (primary) Amber else musicHairline(),
            RoundedCornerShape(999.dp))
        .clickable(interactionSource = interaction, indication = null) {
            onClick() }
        .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center) {
        Icon(icon, null, tint = if (primary) Color.Black else TextMain,
            modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(7.dp))
        SebLabel(label, fontSize = 14.sp,
            color = if (primary) Color.Black else TextMain)
    }
}

/** Circular icon button on a quiet surface (header / player chrome). */
@Composable
private fun MusicIconCircle(icon: androidx.compose.ui.graphics.vector.ImageVector,
                            label: String, tint: Color = TextMain,
                            size: Int = 42, modifier: Modifier = Modifier,
                            onClick: () -> Unit) {
    val (press, interaction) = rememberMusicPress()
    Box(modifier.then(press).size(size.dp).clip(CircleShape)
        .background(SebSpec.SurfaceHi)
        .clickable(interactionSource = interaction, indication = null) {
            onClick() },
        contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = tint,
            modifier = Modifier.size((size * 0.52f).dp))
    }
}

/**
 * Playlist / album / artist detail header: warm accent-gradient
 * wash (app-wide accent, amber by default), large artwork, big
 * title, quiet meta, and an action row whose hero is the big
 * round amber play disc. Back pill keeps a 48dp target.
 */
@Composable
private fun MusicDetailHeader(
    title: String,
    subtitle: String,
    meta: String,
    backLabel: String,
    onBack: () -> Unit,
    onPlay: (() -> Unit)?,
    onShuffle: (() -> Unit)?,
    artwork: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth()
        .clip(RoundedCornerShape(24.dp))
        .background(androidx.compose.ui.graphics.Brush
            .verticalGradient(listOf(
                Amber.copy(alpha = 0.26f),
                Amber.copy(alpha = 0.07f),
                Color.Transparent)))
        .padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(Modifier.heightIn(min = 48.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(musicSurface())
            .border(1.dp, musicHairline(), RoundedCornerShape(999.dp))
            .sebModePress { onBack() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, null,
                tint = TextMain, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(7.dp))
            SebLabel(backLabel, color = TextMain, fontSize = 13.5.sp)
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth(0.52f).aspectRatio(1f)
                .clip(RoundedCornerShape(20.dp))) { artwork() }
            Spacer(Modifier.height(12.dp))
            Text(title, color = TextMain, fontSize = 23.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 2,
                overflow = TextOverflow.Ellipsis, lineHeight = 27.sp,
                textAlign = androidx.compose.ui.text.style
                    .TextAlign.Center,
                modifier = Modifier.fillMaxWidth())
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(subtitle, color = TextMuted, fontSize = 15.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style
                        .TextAlign.Center,
                    modifier = Modifier.fillMaxWidth())
            }
            if (meta.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(meta, color = TextMuted, fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style
                        .TextAlign.Center,
                    modifier = Modifier.fillMaxWidth())
            }
            if (onPlay != null) {
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (onShuffle != null) MusicIconCircle(
                        Icons.Outlined.Shuffle,
                        Settings.tr("Shuffle", "خلط"),
                        tint = if (MusicPlayer.shuffle) Amber
                            else TextMain, size = 46) { onShuffle() }
                    Spacer(Modifier.weight(1f))
                    PlayDisc(56, playing = false,
                        label = Settings.tr("Play", "شغّل")) {
                        onPlay() }
                }
            }
        }
    }
}

/** One row in the library-options sheet (long-press a tab). */
@Composable
private fun MusicOptionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String, value: String = "",
    onClick: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().height(54.dp)
        .clip(RoundedCornerShape(14.dp))
        .sebModePress(onClick)
        .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Amber, modifier = Modifier.size(21.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, color = TextMain, fontSize = 15.5.sp,
            fontWeight = FontWeight.Medium, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        if (value.isNotBlank()) Text(value, color = TextMuted,
            fontSize = 13.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

/** Clean list row (code141 Spotify-like own style): small art,
 *  title + subtitle, chevron. Albums/Artists/Library default. */
@Composable
private fun MusicListRow(title: String, subtitle: String,
    round: Boolean = false, onClick: () -> Unit,
    artwork: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
        .background(musicSurface()).sebModePress(onClick)
        .padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp)
            .clip(if (round) CircleShape else RoundedCornerShape(10.dp))) {
            artwork() }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = TextMain, fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Text(subtitle,
                color = TextMuted, fontSize = 12.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        Text("›", color = Amber, fontSize = 19.sp)
    }
}

/** ONE tile for every rail/grid (recent, albums, artists, playlists,
 *  curated): same width, same height, same text block, so cards line
 *  up across the whole of Music. [round] = artist portrait. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MusicTile(title: String, subtitle: String, meta: String?,
                      modifier: Modifier = Modifier, round: Boolean = false,
                      bare: Boolean = false,
                      titleColor: Color = TextMain,
                      enterKey: String? = null, enterIndex: Int = 0,
                      onLongClick: (() -> Unit)? = null,
                      onClick: () -> Unit,
                      artwork: @Composable () -> Unit) {
    val (press, interaction) = rememberMusicPress()
    var m = modifier
    if (enterKey != null) m = m.musicEnter(enterKey, enterIndex)
    // Square art + text block below, height measured from the
    // content in normal layout. The old BoxWithConstraints +
    // heightIn(min = maxWidth + 34dp) subcomposition could
    // measure a tile shorter than it drew (Artist rows drawn
    // over each other, 2026-12-18); with no subcomposition and
    // no forced min height, a row is exactly as tall as its
    // tiles and the next row can never overlap it.
    // Bare = cover edge-to-edge, title under it, no card shell.
    Column(m.then(press)
            .then(if (bare) Modifier else Modifier.musicCard(18))
            .combinedClickable(interactionSource = interaction,
                indication = null, onClick = onClick,
                onLongClick = onLongClick)
            .padding(if (bare) 0.dp else 10.dp),
            horizontalAlignment = if (round) Alignment.CenterHorizontally
                else Alignment.Start) {
            Box(Modifier.fillMaxWidth().aspectRatio(1f)
                .clip(if (round) CircleShape else RoundedCornerShape(12.dp))
                .then(if (bare) Modifier else Modifier.border(
                    1.dp, musicHairline(),
                    if (round) CircleShape
                    else RoundedCornerShape(12.dp)))) {
                artwork()
            }
            Spacer(Modifier.height(if (bare) 8.dp else 9.dp))
            Text(title, color = titleColor,
                fontSize = if (bare) 14.sp else 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = if (bare) 1 else 2,
                overflow = TextOverflow.Ellipsis, lineHeight = 17.sp,
                textAlign = if (round)
                    androidx.compose.ui.text.style.TextAlign.Center
                    else androidx.compose.ui.text.style.TextAlign.Start,
                modifier = Modifier.fillMaxWidth()
                    .heightIn(min = if (bare) 18.dp else 42.dp))
            if (bare && subtitle.isNotBlank()) Text(subtitle,
                color = TextMuted, fontSize = 13.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, lineHeight = 17.sp,
                modifier = Modifier.fillMaxWidth()
                    .heightIn(min = 18.dp))
            if (!bare) Text(subtitle, color = lerp(TextMuted, Color.White, 0.30f),
                fontSize = 12.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (round)
                    androidx.compose.ui.text.style.TextAlign.Center
                    else androidx.compose.ui.text.style.TextAlign.Start,
                modifier = Modifier.fillMaxWidth().heightIn(min = 17.dp))
            // Meta line always reserved so tiles match with/without it.
            if (!bare) Text(meta ?: "", color = lerp(TextMuted, Color.White, 0.15f),
                fontSize = 12.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (round)
                    androidx.compose.ui.text.style.TextAlign.Center
                    else androidx.compose.ui.text.style.TextAlign.Start,
                modifier = Modifier.fillMaxWidth().heightIn(min = 16.dp))
    }
}

/** Dominant artwork colour (cheap 20x20 sample, saturation-weighted),
 *  for the Now Playing / hero wash. Falls back to the accent. */
@Composable
private fun rememberArtColor(song: Song?): Color {
    val ctx = LocalContext.current
    var color by remember(song?.id) { mutableStateOf(Amber) }
    LaunchedEffect(song?.id) {
        if (song == null) { color = Amber; return@LaunchedEffect }
        color = withContext(Dispatchers.IO) {
            val bmp = ArtCache.cache.get(ArtCache.key(song)) ?:
                ArtCache.gate.withPermit {
                    runCatching { ArtCache.load(ctx, song) }.getOrNull() }
            if (bmp == null) Amber else runCatching {
                var r = 0.0; var g = 0.0; var b = 0.0; var w = 0.0
                val stepX = (bmp.width / 20).coerceAtLeast(1)
                val stepY = (bmp.height / 20).coerceAtLeast(1)
                var y = 0
                while (y < bmp.height) {
                    var x = 0
                    while (x < bmp.width) {
                        val px = bmp.getPixel(x, y)
                        val pr = android.graphics.Color.red(px) / 255.0
                        val pg = android.graphics.Color.green(px) / 255.0
                        val pb = android.graphics.Color.blue(px) / 255.0
                        val mx = maxOf(pr, pg, pb); val mn = minOf(pr, pg, pb)
                        val weight = 0.25 + (mx - mn) * 2.0
                        r += pr * weight; g += pg * weight; b += pb * weight
                        w += weight; x += stepX
                    }
                    y += stepY
                }
                if (w <= 0) Amber else Color(
                    (r / w).toFloat(), (g / w).toFloat(), (b / w).toFloat())
            }.getOrDefault(Amber)
        }
    }
    return color
}

@Composable
private fun SectionHeader(title: String, subtitle: String? = null,
                          action: String? = null,
                          onAction: (() -> Unit)? = null) {
    val m = rememberSebMetrics()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            SebFitText(title, m.section, color = TextMain,
                fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (!subtitle.isNullOrBlank())
                SebFitText(subtitle, m.caption, color = TextMuted,
                    maxLines = 2)
        }
        if (action != null && onAction != null)
            Row(Modifier.heightIn(min = 40.dp)
                .clip(RoundedCornerShape(999.dp))
                .sebModePress { onAction() }
                .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                SebLabel(action, color = TextMuted, fontSize = 12.5.sp)
                Icon(Icons.Outlined.ChevronRight, null, tint = TextMuted,
                    modifier = Modifier.size(16.dp))
            }
    }
}

/** 1 / 2 / 4-up artwork collage (playlists, favorites, mixes). */
@Composable
private fun CollageArtwork(songs: List<Song>, modifier: Modifier = Modifier,
                           fallbackTitle: String = "♪") {
    val picks = songs.distinctBy { ArtCache.key(it) }.take(4)
    Box(modifier.background(musicSurfaceHigh())) {
        when {
            picks.isEmpty() -> GeneratedCover(fallbackTitle, Modifier.fillMaxSize())
            picks.size == 1 -> SongArtwork(picks[0], Modifier.fillMaxSize())
            picks.size == 2 -> Row(Modifier.fillMaxSize()) {
                SongArtwork(picks[0], Modifier.weight(1f).fillMaxHeight())
                SongArtwork(picks[1], Modifier.weight(1f).fillMaxHeight())
            }
            else -> Column(Modifier.fillMaxSize()) {
                Row(Modifier.weight(1f)) {
                    SongArtwork(picks[0], Modifier.weight(1f).fillMaxHeight())
                    SongArtwork(picks[1], Modifier.weight(1f).fillMaxHeight())
                }
                Row(Modifier.weight(1f)) {
                    SongArtwork(picks[2], Modifier.weight(1f).fillMaxHeight())
                    if (picks.size > 3)
                        SongArtwork(picks[3], Modifier.weight(1f).fillMaxHeight())
                    else GeneratedCover(fallbackTitle,
                        Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
    }
}

/**
 * Flat fixed-height song row: per-track art,
 * one title line + one artist line so every row is the same height,
 * equalizer on the playing track, swipe one way to queue next, the
 * other to favorite. The row always snaps back; nothing is deleted.
 * Only the current track gets a surface, so the list stays calm.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun SongRow(song: Song, compact: Boolean, liked: Boolean,
                    onPlay: () -> Unit, onQueue: () -> Unit,
                    onFavorite: () -> Unit,
                    leading: String? = null,
                    onAddToPlaylist: (() -> Unit)? = null,
                    onInfo: (() -> Unit)? = null) {
    val isCurrent = MusicPlayer.current?.id == song.id
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            when (value) {
                SwipeToDismissBoxValue.StartToEnd -> onQueue()
                SwipeToDismissBoxValue.EndToStart -> onFavorite()
                SwipeToDismissBoxValue.Settled -> Unit
            }
            false
        })
    SwipeToDismissBox(
        state = dismissState,
        backgroundContent = {
            val dir = dismissState.dismissDirection
            Row(Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp))
                .background(when (dir) {
                    SwipeToDismissBoxValue.StartToEnd -> Amber
                    SwipeToDismissBoxValue.EndToStart -> Color(0xFF8E3B46)
                    else -> Color.Transparent
                }).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement =
                    if (dir == SwipeToDismissBoxValue.EndToStart)
                        Arrangement.End else Arrangement.Start) {
                if (dir == SwipeToDismissBoxValue.StartToEnd) {
                    Icon(Icons.Outlined.QueueMusic, null, tint = Color.Black)
                    Spacer(Modifier.width(8.dp))
                    SebLabel("Play next", color = Color.Black, fontSize = 13.sp)
                } else if (dir == SwipeToDismissBoxValue.EndToStart) {
                    SebLabel(if (liked) "Unfavorite" else "Favorite",
                        color = Color.White, fontSize = 13.sp)
                    Spacer(Modifier.width(8.dp))
                    Icon(if (liked) Icons.Outlined.FavoriteBorder
                        else Icons.Outlined.Favorite, null, tint = Color.White)
                }
            }
        },
        modifier = Modifier.fillMaxWidth()
    ) {
        val rowBg by androidx.compose.animation.animateColorAsState(
            if (isCurrent) musicSurfaceHigh() else Color.Transparent,
            androidx.compose.animation.core.tween(Motion.screenMs),
            label = "songRowBg")
        val (press, interaction) = rememberMusicPress()
        Row(Modifier.fillMaxWidth().then(press)
            .heightIn(min = if (compact) 58.dp else 68.dp)
            .clip(RoundedCornerShape(14.dp)).background(rowBg)
            .combinedClickable(interactionSource = interaction,
                indication = null, onClick = onPlay,
                onLongClick = { onInfo?.invoke() })
            .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (leading != null) {
                SebLabel(leading, color = TextMuted, fontSize = 13.sp,
                    modifier = Modifier.width(26.dp))
            }
            SongArtwork(song, Modifier.size(if (compact) 44.dp else 52.dp)
                .clip(RoundedCornerShape(10.dp))
                .border(1.dp, musicHairline(), RoundedCornerShape(10.dp)))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f),
                verticalArrangement = Arrangement.Center) {
                Text(song.title, style = SebSpecType.rowName,
                    color = if (isCurrent) Amber else TextMain,
                    fontSize = 15.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    lineHeight = 19.sp)
                Text(listOf(song.artist, song.album)
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    style = SebSpecType.rowMeta, color = TextMuted,
                    fontSize = 12.5.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, lineHeight = 16.sp)
            }
            if (liked) {
                Icon(Icons.Outlined.Favorite, "Favorite", tint = Amber,
                    modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(7.dp))
            }
            if (isCurrent && MusicPlayer.playing) {
                PlayingIndicator(); Spacer(Modifier.width(8.dp))
            }
            // Duration stays put while playing: swapping it for
            // the indicator shifted the row's right edge.
            if (song.durationMs > 0) {
                Text(fmtTime(song.durationMs), color = TextMuted,
                    fontSize = 12.sp, maxLines = 1)
                Spacer(Modifier.width(2.dp))
            }
            if (onAddToPlaylist != null) IconButton(
                onClick = onAddToPlaylist, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Outlined.Add, "Add to playlist", tint = TextMuted,
                    modifier = Modifier.size(21.dp)) }
        }
    }
}

/** Light ambient visualizer: art-coloured bars, no microphone and no
 *  FFT (that would need a record permission). Callers gate it to
 *  strong devices with animations on; weak tiers never compose it. */
@Composable
private fun MusicVisualizer(color: Color, playing: Boolean,
                            modifier: Modifier = Modifier) {
    val transition = androidx.compose.animation.core
        .rememberInfiniteTransition(label = "viz")
    val phase by transition.animateFloat(0f, (2 * Math.PI).toFloat(),
        androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(2600,
                easing = androidx.compose.animation.core.LinearEasing),
            androidx.compose.animation.core.RepeatMode.Restart), label = "vizPhase")
    Canvas(modifier) {
        val bars = if (Perf.tier >= 3) 28 else 18
        val gap = size.width / bars
        val w = gap * 0.52f
        for (i in 0 until bars) {
            val wave = if (playing)
                0.30f + 0.70f * kotlin.math.abs(
                    kotlin.math.sin(phase * (1f + (i % 5) * 0.37f) + i * 1.71f))
            else 0.16f
            val h = size.height * wave.coerceIn(0.08f, 1f)
            drawRoundRect(color = color.copy(alpha = 0.35f + 0.40f * wave),
                topLeft = androidx.compose.ui.geometry.Offset(
                    i * gap + (gap - w) / 2, size.height - h),
                size = androidx.compose.ui.geometry.Size(w, h),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(w / 2, w / 2))
        }
    }
}



/** Expanding panel under Now Playing controls (lyrics/queue/sound). */
@Composable
private fun MusicPanel(visible: Boolean, content: @Composable () -> Unit) {
    val ms = Motion.ms(350)
    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        enter = androidx.compose.animation.expandVertically(
            androidx.compose.animation.core.tween(ms)) +
            androidx.compose.animation.fadeIn(
                androidx.compose.animation.core.tween(ms)),
        exit = androidx.compose.animation.shrinkVertically(
            androidx.compose.animation.core.tween(ms)) +
            androidx.compose.animation.fadeOut(
                androidx.compose.animation.core.tween(ms))) {
        Column { Spacer(Modifier.height(12.dp)); content() }
    }
}

/** Fixed mini-player slot height (full + hidden handle):
 *  Scaffold content never shifts when it appears/hides. */
internal const val MINI_PLAYER_SLOT_DP = 68

@Composable
fun MiniPlayer(onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val song = MusicPlayer.current ?: return
    LaunchedEffect(song.id, MusicPlayer.playing) {
        while (MusicPlayer.playing) {
            MusicPlayer.syncPosition(); delay(500) } }
    val scope = rememberCoroutineScope()
    val animOn = Settings.animationsOn
    var hiddenFor by remember { mutableStateOf<Long?>(null) }
    val offsetX = remember { androidx.compose.animation.core.Animatable(0f) }
    val offsetY = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(song.id) {
        if (hiddenFor != song.id) { offsetX.snapTo(0f); offsetY.snapTo(0f) }
    }
    if (hiddenFor == song.id) {
        // Slim handle in the SAME fixed-height slot as the
        // full mini-player: hiding/showing must not change
        // the Scaffold bottom-bar height (content shift).
        Row(Modifier.fillMaxWidth().height(MINI_PLAYER_SLOT_DP.dp)
            .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.clip(RoundedCornerShape(999.dp))
                .background(musicSurfaceHigh())
                .border(1.dp, musicHairline(), RoundedCornerShape(999.dp))
                .clickable { hiddenFor = null }
                .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (MusicPlayer.playing) { PlayingIndicator(); Spacer(Modifier.width(7.dp)) }
                Text(song.title, color = TextMain, fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 150.dp))
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Outlined.KeyboardArrowUp, "Show player",
                    tint = Amber, modifier = Modifier.size(16.dp))
            }
        }
        return
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val dismissPx = with(density) { 110.dp.toPx() }
    val dismissDownPx = with(density) { 64.dp.toPx() }
    val widthPx = with(density) { 420.dp.toPx() }
    val frac = if (song.durationMs > 0)
        (MusicPlayer.positionMs.toFloat() / song.durationMs)
            .coerceIn(0f, 1f) else 0f
    val animatedFrac by androidx.compose.animation.core
        .animateFloatAsState(frac, label = "miniProgress",
            animationSpec = androidx.compose.animation.core.tween(
                if (animOn) 500 else 0))
    Column(Modifier.fillMaxWidth().height(MINI_PLAYER_SLOT_DP.dp)
        .padding(horizontal = 16.dp, vertical = 6.dp)
        .offset { androidx.compose.ui.unit.IntOffset(
            offsetX.value.toInt(), offsetY.value.toInt()) }
        .clip(RoundedCornerShape(18.dp))
        .background(musicSurfaceHigh())
        .border(1.dp, musicHairline(), RoundedCornerShape(18.dp))
        .pointerInput(song.id) {
            // Swipe down (or sideways) hides the mini-player; playback
            // continues and the slim handle brings it back.
            detectDragGestures(
                onDragEnd = {
                    scope.launch {
                        val hide = offsetY.value > dismissDownPx ||
                            kotlin.math.abs(offsetX.value) > dismissPx
                        if (hide) {
                            if (animOn) {
                                if (offsetY.value > dismissDownPx)
                                    offsetY.animateTo(dismissDownPx * 2.2f,
                                        androidx.compose.animation.core.tween(200))
                                else offsetX.animateTo(
                                    if (offsetX.value > 0) widthPx else -widthPx,
                                    androidx.compose.animation.core.tween(220))
                            }
                            hiddenFor = song.id
                            offsetX.snapTo(0f); offsetY.snapTo(0f)
                        } else if (animOn) {
                            launch { offsetX.animateTo(0f,
                                androidx.compose.animation.core.spring(
                                    dampingRatio = 0.72f, stiffness = 380f)) }
                            offsetY.animateTo(0f,
                                androidx.compose.animation.core.spring(
                                    dampingRatio = 0.72f, stiffness = 380f))
                        } else { offsetX.snapTo(0f); offsetY.snapTo(0f) }
                    }
                },
                onDragCancel = { scope.launch {
                    offsetX.animateTo(0f); offsetY.animateTo(0f) } }
            ) { change, drag ->
                change.consume()
                scope.launch {
                    offsetX.snapTo(offsetX.value + drag.x)
                    // Down only: up-drag belongs to opening/scrolling.
                    offsetY.snapTo((offsetY.value + drag.y).coerceAtLeast(0f))
                }
            }
        }
        .clickable { onOpen() }) {
        Row(Modifier.padding(start = 8.dp, end = 8.dp,
                top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            // Direct swap on track change (Crossfade ghosted
            // two covers/titles through each other).
            androidx.compose.runtime.key(song.id) {
                SongArtwork(song, Modifier.size(44.dp).sebEnter(0)
                    .clip(RoundedCornerShape(12.dp)))
            }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                androidx.compose.runtime.key(song.id) {
                    Text(song.title, color = TextMain, fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.screenEnter(song.id))
                }
                Text(song.artist,
                    color = TextMuted, fontSize = 13.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            // Reference mini player: cover, title/artist, amber
            // round play. Nothing else (next lives expanded).
            PlayDisc(40, MusicPlayer.playing, "Play/Pause") {
                MusicPlayer.toggle() }
        }
        // Thin progress line inset along the bottom (reference).
        Box(Modifier.fillMaxWidth()
            .padding(horizontal = 10.dp).padding(bottom = 5.dp)
            .height(2.dp).clip(RoundedCornerShape(1.dp))
            .background(Color.White.copy(alpha = 0.10f))) {
            Box(Modifier.fillMaxWidth(animatedFrac).height(2.dp)
                .background(Amber))
        }
    }
}

/** Display-only translation; sort keys stay English. */
private fun sortLabel(key: String): String = when (key) {
    "Artist" -> Settings.tr("Artist", "الفنان")
    "Album" -> Settings.tr("Album", "الألبوم")
    "Duration" -> Settings.tr("Duration", "المدة")
    "Recently played" -> Settings.tr("Recently played", "اتشغلت قريب")
    "Most played" -> Settings.tr("Most played", "الأكثر تشغيلًا")
    else -> Settings.tr("Title", "العنوان")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicScreen(
    onBack: () -> Unit,
    onHome: () -> Unit = onBack,
    onMenu: () -> Unit = {},
    onOpenTrackInfo: (Song) -> Unit = {},
    downloadRequest: Song? = null,
    onDownloadHandled: () -> Unit = {},
    screenRequest: Pair<String, Int>? = null,
    /** Drawer/settings/track-info open over this screen: Back
     *  must close the overlay first, not the player behind it. */
    overlayOpen: Boolean = false,
    /** Bottom-bar highlight truth: Songs = Music cell, every
     *  other library tab = Library cell (panel 1 F1). */
    onTabChanged: (String) -> Unit = {},
    playlistRequest: Song? = null,
    onPlaylistHandled: () -> Unit = {},
) {
    // Entrance seen-keys live for this entry only.
    DisposableEffect(Unit) {
        musicEnterScopeReset()
        onDispose { musicEnterScopeReset() }
    }
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var showSoundSheet by remember { mutableStateOf(false) }
    // IA (2026-12-18): bottom nav Home / Search / Your Library.
    // Home is its own destination (greeting, fixed chips,
    // shelves from real listening); Your Library owns the
    // Songs/Albums/Artists/Playlists/Downloads views behind
    // fixed chips. No destination duplicates another, and this
    // mode's library is never the Films library.
    var tab by remember { mutableStateOf("Home") }
    var homeFilter by remember { mutableStateOf("Music") }
    var showCreatePlaylist by remember { mutableStateOf(false) }
    var songs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var scanning by remember { mutableStateOf(true) }
    var tick by remember { mutableIntStateOf(0) }
    var lyrics by remember { mutableStateOf<List<LyricLine>>(emptyList()) }
    var plainLyrics by remember { mutableStateOf("") }
    var showLyrics by remember { mutableStateOf(false) }
    var lyricsLoading by remember { mutableStateOf(false) }
    var playerExpanded by remember { mutableStateOf(false) }
    // The shell hides the mini banner under the expanded player;
    // it can only know through this shared flag.
    LaunchedEffect(playerExpanded) {
        MusicMorph.expanded = playerExpanded }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { MusicMorph.expanded = false } }
    var playlistName by remember { mutableStateOf("") }
    var downloadUrl by remember { mutableStateOf("") }
    var showDownload by remember { mutableStateOf(false) }
    var showPlaylistSheet by remember { mutableStateOf(false) }
    var showLibraryOptions by remember { mutableStateOf(false) }
    // Track-info page sends a download request; this screen owns the sheet.
    LaunchedEffect(downloadRequest?.id) {
        val req = downloadRequest ?: return@LaunchedEffect
        downloadUrl = req.uri.toString()
        showDownload = true
        onDownloadHandled()
    }
    var playlistTarget by remember { mutableStateOf<Song?>(null) }
    LaunchedEffect(playlistRequest?.id) {
        val req = playlistRequest ?: return@LaunchedEffect
        playlistTarget = req; showPlaylistSheet = true
        onPlaylistHandled()
    }
    var openAlbum by remember { mutableStateOf<String?>(null) }
    var openArtist by remember { mutableStateOf<String?>(null) }
    var openPlaylist by remember { mutableStateOf<String?>(null) }
    var sortBy by remember { mutableStateOf("Title") }
    var songFilter by remember { mutableStateOf("All") }
    var compactRows by remember { mutableStateOf(MusicStore.densityCompact(ctx)) }
    var showQueue by remember { mutableStateOf(true) }
    var showSound by remember { mutableStateOf(false) }
    // Which half of the sound sheet/panel the drawer asked for.
    var soundSection by remember { mutableStateOf("sound") }
    // Drawer / banner one-shot requests from MusicShell.
    LaunchedEffect(screenRequest) {
        val req = screenRequest?.first ?: return@LaunchedEffect
        when {
            req == "home" -> {
                // Explicit collapse: tab may already be Home, so
                // the tab-change effect alone left the expanded
                // player covering Home (panel 3/4 P1).
                playerExpanded = false
                tab = "Home"
                openAlbum = null; openArtist = null
                openPlaylist = null
                query = ""; searchOpen = false; songFilter = "All"
            }
            req in listOf("songs", "library") -> {
                playerExpanded = false
                tab = "Songs"
                openAlbum = null; openArtist = null
                openPlaylist = null
                query = ""; searchOpen = false; songFilter = "All"
            }
            req.startsWith("tab:") -> {
                playerExpanded = false
                tab = req.removePrefix("tab:")
                openAlbum = null; openArtist = null
                openPlaylist = null
            }
            req == "download" -> showDownload = true
            req == "downloads" -> {
                playerExpanded = false
                tab = "Downloads"
                query = ""; searchOpen = false
                tick++ // downloads may have finished elsewhere
            }
            req == "expand" ->
                if (MusicPlayer.current != null) playerExpanded = true
            req == "sound" || req == "sleep" -> {
                soundSection = req
                if (MusicPlayer.current != null) {
                    playerExpanded = true
                    showSound = true
                    showLyrics = false; showQueue = false
                } else showSoundSheet = true
            }
        }
    }
    LaunchedEffect(tab) { onTabChanged(tab) }
    // Status is transient: never a permanent line pushing the
    // grid / sitting between Lyrics-Queue tabs and the queue.
    LaunchedEffect(status) {
        if (status.isNotBlank()) { delay(3500); status = "" }
    }
    var favTick by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var showMusicTutorial by remember { mutableStateOf(
        !ctx.getSharedPreferences("seb_music", Context.MODE_PRIVATE)
            .getBoolean("music_tutorial_seen", false)) }
    // Real element bounds for the coach-mark tutorial spotlight.
    val coachBounds = remember { mutableStateMapOf<String, androidx.compose.ui.geometry.Rect>() }
    val listState = rememberLazyListState()
    val eqPresets = remember { MusicPlayer.eqPresets() }

    val audioPerm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE
    var granted by remember { mutableStateOf(
        ContextCompat.checkSelfPermission(ctx, audioPerm) == PackageManager.PERMISSION_GRANTED) }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { granted = it }
    // Re-check permission when returning from system settings.
    val lifecycleOwner = ctx as? androidx.activity.ComponentActivity
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                granted = ContextCompat.checkSelfPermission(ctx, audioPerm) ==
                    PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(obs)
        onDispose { lifecycleOwner?.lifecycle?.removeObserver(obs) }
    }
    LaunchedEffect(granted, tick) {
        if (songs.isEmpty()) scanning = true
        songs = withContext(Dispatchers.IO) { if (granted) scanSongs(ctx) else emptyList() }
        scanning = false }

    val filtered = remember(songs, query) { songs.filter { query.isBlank() ||
        it.title.contains(query, true) || it.artist.contains(query, true) ||
        it.album.contains(query, true) } }
    val cur = MusicPlayer.current
    val likedIds = remember(favTick, songs, MusicStore.likedTick) { MusicStore.liked(ctx) }
    val shown = remember(tab, filtered, openPlaylist, tick, sortBy, songFilter) {
        val base = when (tab) {
            "Home", "Albums", "Artists" -> emptyList()
            "Songs" -> filtered.filter { it.kind == "song" }
            "Downloads" -> filtered.filter { it.kind == "song" &&
                (it.downloaded || it.uri.scheme == "file" ||
                    it.artist == "Saved in SeB") }
            "Recordings" -> filtered.filter { it.kind != "song" }
            "Recent" -> MusicStore.recent(ctx)
                .mapNotNull { id -> filtered.firstOrNull { it.id == id } }
            // Playlist detail rows render inside PlaylistsSection
            // directly under its header, not after the whole tab.
            "Playlists" -> emptyList()
            else -> filtered.filter { it.kind == "song" }
        }
        if (tab !in listOf("Songs", "Recordings", "Downloads")) base else {
            val liked = MusicStore.liked(ctx)
            val counts = MusicStore.playCounts(ctx)
            val recentOrder = MusicStore.recent(ctx)
                .withIndex().associate { (i, id) -> id to i }
            val filteredBy = when (songFilter) {
                "Favorites" -> base.filter { it.id in liked }
                "Downloaded" -> base.filter {
                    it.downloaded || it.uri.scheme == "file" ||
                        it.artist == "Saved in SeB" }
                else -> base
            }
            when (sortBy) {
                "Artist" -> filteredBy.sortedWith(
                    compareBy({ it.artist.lowercase() },
                        { it.title.lowercase() }))
                "Album" -> filteredBy.sortedWith(
                    compareBy({ it.album.lowercase() },
                        { it.title.lowercase() }))
                "Duration" -> filteredBy.sortedByDescending { it.durationMs }
                "Recently played" -> filteredBy.sortedBy {
                    recentOrder[it.id] ?: Int.MAX_VALUE }
                "Most played" -> filteredBy.sortedByDescending {
                    counts[it.id] ?: 0 }
                else -> filteredBy.sortedBy { it.title.lowercase() }
            }
        }
    }
    LaunchedEffect(tab) { playerExpanded = false }
    // Every tab/detail opens at its top (panel 1 F3).
    LaunchedEffect(tab, openAlbum, openArtist, openPlaylist) {
        runCatching { listState.scrollToItem(0) } }
    LaunchedEffect(cur?.id) { lyrics = emptyList(); plainLyrics = "" }
    LaunchedEffect(cur?.id, showLyrics, playerExpanded) {
        val song = cur ?: return@LaunchedEffect
        if ((showLyrics || playerExpanded) && lyrics.isEmpty() && plainLyrics.isBlank()) {
            lyricsLoading = true
            val (synced, plain) = runCatching { LyricsStore.fetch(ctx, song) }
                .getOrDefault(emptyList<LyricLine>() to "")
            if (MusicPlayer.current?.id == song.id) {
                lyrics = synced; plainLyrics = plain
                status = if (synced.isNotEmpty()) "Synced lyrics ✓ saved offline"
                    else if (plain.isNotBlank()) "Lyrics ✓ saved offline"
                    else "No lyrics found for this song."
            }
            lyricsLoading = false
        }
    }

    val artColor = rememberArtColor(cur)
    androidx.activity.compose.BackHandler(
        enabled = playerExpanded && !overlayOpen) {
        playerExpanded = false }
    // Back closes the innermost Music thing first (panel 1 F4):
    // search, then detail, then any library view back to Home.
    androidx.activity.compose.BackHandler(
        enabled = !playerExpanded && !overlayOpen &&
            (searchOpen || query.isNotEmpty() || openAlbum != null ||
                openArtist != null || openPlaylist != null ||
                tab != "Home")) {
        when {
            searchOpen || query.isNotEmpty() -> {
                query = ""; searchOpen = false }
            openPlaylist != null -> openPlaylist = null
            openArtist != null -> openArtist = null
            openAlbum != null -> openAlbum = null
            else -> tab = "Home"
        }
    }
    Box(Modifier.fillMaxSize().background(Bg).sebSpecBackground()) {
      Column(Modifier.fillMaxSize()) {
        // Header follows the destination: Home greets, Your
        // Library names itself with real counts. Search is the
        // shell-level destination with its own header.
        val playlistCount = remember(
            showPlaylistSheet, songs, openPlaylist, tick,
            MusicStore.playlistsTick) {
            val ids = songs.map { it.id }.toSet()
            MusicStore.playlists(ctx).values
                .count { list -> list.any { it in ids } } }
        val songCount = songs.count { it.kind == "song" }
        val countsSubtitle = if (scanning && songs.isEmpty())
            Settings.tr("Finding your songs…", "بدور على أغانيك…")
        else if (Settings.isArabic)
            "$playlistCount قائمة · $songCount أغنية"
        else (if (playlistCount == 1) "1 playlist"
              else "$playlistCount playlists") + " · " +
             (if (songCount == 1) "1 song"
              else "$songCount songs")
        if (tab == "Home") {
            MusicHomeHeader(
                userName = Profile.active.name,
                onHome = onHome, onMenu = onMenu)
        } else {
            MusicLibraryHeader(
                subtitle = countsSubtitle,
                onHome = onHome, onMenu = onMenu,
                onSearch = { searchOpen = true })
        }
        Column(Modifier.fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = 2.dp, bottom = 4.dp)) {
                // Status / error: one quiet banner, never loose amber text.
                val banner = MusicPlayer.lastError.ifBlank { status }
                androidx.compose.animation.AnimatedVisibility(
                    visible = banner.isNotBlank(),
                    enter = androidx.compose.animation.expandVertically(
                        androidx.compose.animation.core.tween(
                            Motion.screenMs)) +
                        androidx.compose.animation.fadeIn(
                            androidx.compose.animation.core.tween(
                                Motion.screenMs)),
                    exit = androidx.compose.animation.shrinkVertically(
                        androidx.compose.animation.core.tween(
                            Motion.screenMs)) +
                        androidx.compose.animation.fadeOut(
                            androidx.compose.animation.core.tween(
                                Motion.screenMs))) {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(musicSurface())
                        .border(1.dp, musicHairline(),
                            RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(7.dp).clip(CircleShape)
                            .background(Amber))
                        Spacer(Modifier.width(9.dp))
                        Text(banner, color = TextMain, fontSize = 12.5.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                // Fixed chips, never a scrolling tab row: Home
                // All/Music/Podcasts in one row; Your Library
                // wraps six chips over two rows so every label
                // fits 360dp whole. Long-press any chip for the
                // options sheet (search / favourites / sort /
                // view / recordings / download-from-link).
                Spacer(Modifier.height(12.dp))
                if (tab == "Home") {
                    Row(Modifier.fillMaxWidth()
                        .coachTarget(coachBounds, "tabs"),
                        horizontalArrangement =
                            Arrangement.spacedBy(8.dp)) {
                        SebMusicHomeChips.forEach { chip ->
                            MusicChip(
                                label = when (chip) {
                                    "Music" -> Settings.tr(
                                        "Music", "مزيكا")
                                    "Playlists" -> Settings.tr(
                                        "Playlists", "قوائم")
                                    "Songs" -> Settings.tr(
                                        "Songs", "أغاني")
                                    else -> Settings.tr(
                                        "Podcasts", "بودكاست")
                                },
                                selected = homeFilter == chip,
                                modifier = Modifier.weight(1f),
                                onLongClick = {
                                    showLibraryOptions = true },
                            ) { homeFilter = chip }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxWidth()
                        .coachTarget(coachBounds, "tabs"),
                        verticalArrangement =
                            Arrangement.spacedBy(6.dp)) {
                        SebMusicLibraryChips.chunked(3)
                            .forEach { rowChips ->
                            Row(horizontalArrangement =
                                    Arrangement.spacedBy(6.dp)) {
                                rowChips.forEach { chip ->
                                    val selected = when (chip) {
                                        "All" -> tab == "Songs" &&
                                            songFilter == "All"
                                        "Liked" -> tab == "Songs" &&
                                            songFilter == "Favorites"
                                        else -> tab == chip
                                    }
                                    MusicChip(
                                        label = when (chip) {
                                            "All" -> Settings.tr(
                                                "All", "الكل")
                                            "Playlists" -> Settings.tr(
                                                "Playlists", "القوائم")
                                            "Artists" -> Settings.tr(
                                                "Artists", "الفنانون")
                                            "Albums" -> Settings.tr(
                                                "Albums", "الألبومات")
                                            "Liked" -> Settings.tr(
                                                "Liked", "المفضلة")
                                            else -> Settings.tr(
                                                "Downloads", "التنزيلات")
                                        },
                                        selected = selected,
                                        small = true,
                                        modifier = Modifier.weight(1f),
                                        onLongClick = {
                                            showLibraryOptions = true },
                                    ) {
                                        when (chip) {
                                            "All" -> {
                                                tab = "Songs"
                                                songFilter = "All" }
                                            "Liked" -> {
                                                tab = "Songs"
                                                songFilter = "Favorites" }
                                            else -> tab = chip
                                        }
                                        openAlbum = null
                                        openArtist = null
                                        openPlaylist = null
                                    }
                                }
                            }
                        }
                        // Sort + view stay visible in the library
                        // (not buried): one quiet row on the
                        // list-shaped views.
                        if (tab in listOf("Songs", "Downloads",
                                "Recordings")) {
                            Row(Modifier.fillMaxWidth(),
                                verticalAlignment =
                                    Alignment.CenterVertically) {
                                MusicChip(
                                    label = Settings.tr(
                                        "Sort: ", "ترتيب: ") +
                                        sortLabel(sortBy),
                                    selected = sortBy != "Title",
                                    small = true,
                                    onLongClick = {
                                        showLibraryOptions = true },
                                ) { showLibraryOptions = true }
                                Spacer(Modifier.weight(1f))
                                MusicIconCircle(
                                    if (compactRows)
                                        Icons.Outlined.GridView
                                    else Icons.Outlined.ViewList,
                                    if (compactRows) Settings.tr(
                                        "Cover grid", "شبكة الأغلفة")
                                    else Settings.tr(
                                        "List rows", "قائمة"),
                                    size = 36) {
                                    compactRows = !compactRows
                                    MusicStore.setDensityCompact(
                                        ctx, compactRows) }
                            }
                        }
                    }
                }
                // Hidden state is never invisible: favourites /
                // sort / list view / Recordings / subset count
                // show one clearable line (panel 1 F8). Resting
                // reference layout has no such line.
                val activeBits = buildList {
                    if (tab == "Recordings") add(Settings.tr(
                        "Recordings & other audio", "التسجيلات وصوت تاني"))
                    if (songFilter == "Favorites") add(Settings.tr(
                        "Favorites only", "المفضلة بس"))
                    if (songFilter == "Downloaded") add(Settings.tr(
                        "Downloaded only", "المتحملة بس"))
                    if (sortBy != "Title") add(
                        Settings.tr("Sorted by ", "مرتبة حسب ") +
                            sortLabel(sortBy))
                    if (compactRows && tab in
                        listOf("Songs", "Downloads"))
                        add(Settings.tr("List view", "عرض قائمة"))
                    if (query.isNotBlank() && tab in
                        listOf("Songs", "Downloads", "Recordings"))
                        add("${shown.size} " + Settings.tr(
                            "shown", "ظاهرة"))
                }
                if (activeBits.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(999.dp))
                        .background(musicSurface())
                        .border(1.dp, musicHairline(),
                            RoundedCornerShape(999.dp))
                        .padding(start = 14.dp, end = 6.dp,
                            top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(activeBits.joinToString(" · "),
                            color = TextMain, fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f))
                        Text(Settings.tr("Clear", "امسح"),
                            color = Amber, fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable {
                                    songFilter = "All"
                                    sortBy = "Title"
                                    if (compactRows) {
                                        compactRows = false
                                        MusicStore.setDensityCompact(
                                            ctx, false)
                                    }
                                    query = ""; searchOpen = false
                                    if (tab == "Recordings")
                                        tab = "Songs"
                                }
                                .padding(horizontal = 10.dp,
                                    vertical = 8.dp))
                    }
                }
                if (searchOpen || query.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(query, { query = it }, singleLine = true,
                    placeholder = { Text(when (tab) {
                        "Songs" -> Settings.tr(
                            "Search songs…", "ابحث في الأغاني…")
                        "Recordings" -> Settings.tr(
                            "Search recordings…", "ابحث في التسجيلات…")
                        "Playlists" -> Settings.tr(
                            "Search playlists & songs…",
                            "ابحث في القوائم والأغاني…")
                        else -> Settings.tr(
                            "Search your library…", "ابحث في مكتبتك…")
                    }, color = TextMuted, maxLines = 1,
                        overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(Icons.Outlined.Search, null, tint = TextMuted) },
                    trailingIcon = {
                        IconButton(onClick = {
                            query = ""; searchOpen = false }) {
                            Icon(Icons.Outlined.Close, "Close search",
                                tint = TextMuted) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(999.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Amber,
                        unfocusedBorderColor = Color.Transparent,
                        focusedTextColor = TextMain,
                        unfocusedTextColor = TextMain,
                        focusedContainerColor = musicSurface(),
                        unfocusedContainerColor = musicSurface()))
                }
                if (!granted) {
                    Spacer(Modifier.height(14.dp))
                    Column(Modifier.fillMaxWidth().musicCard(20)
                        .padding(18.dp)) {
                        Icon(Icons.Outlined.LibraryMusic, null, tint = Amber,
                            modifier = Modifier.size(28.dp))
                        Spacer(Modifier.height(10.dp))
                        Text("Play your full songs", color = TextMain,
                            fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text("Allow audio access once and SeB scans this " +
                            "device: your songs and recordings appear " +
                            "here, separated and ready to play offline.",
                            color = TextMuted, fontSize = 13.sp,
                            lineHeight = 18.sp)
                        Spacer(Modifier.height(14.dp))
                        MusicActionPill("Allow audio access",
                            Icons.Outlined.Check, primary = true,
                            modifier = Modifier.fillMaxWidth()) {
                            permLauncher.launch(audioPerm) }
                    }
                }
        }
        // Home shelf data, remembered: prefs/JSON reads must not
        // run inside the LazyColumn DSL on every recomposition.
        val homeLocal = remember(songs) {
            songs.filter { it.kind == "song" } }
        val homeRecent = remember(songs, favTick) {
            val byId = homeLocal.associateBy { it.id }
            MusicStore.recent(ctx).mapNotNull { byId[it] }
                .distinctBy { it.id }.take(6) }
        val homeMost = remember(songs, favTick) {
            val counts = MusicStore.playCounts(ctx)
            homeLocal.filter { (counts[it.id] ?: 0) > 0 }
                .sortedByDescending { counts[it.id] ?: 0 }.take(5) }
        val homeLiked = remember(songs, likedIds) {
            homeLocal.filter { it.id in likedIds }.take(5) }
        val homePodcasts = remember(songs) {
            songs.filter { it.kind != "song" } }
        LazyColumn(state = listState,
            // No whole-list slide on chip/tab change: chips are
            // in-screen filters, and translating the list while
            // items re-measure is an overlap risk (2026-12-18).
            modifier = Modifier.weight(1f).fillMaxWidth()
                .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 14.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            if (scanning && songs.isEmpty() && granted) item("scanning") {
                Column(Modifier.fillMaxWidth()
                    .padding(vertical = 56.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    SebLoading(size = 44.dp)
                    Spacer(Modifier.height(14.dp))
                    Text("Finding your songs…", color = TextMuted,
                        fontSize = 13.5.sp)
                }
            }
            val contentReady = granted &&
                !(scanning && songs.isEmpty())
            // ---- Home shelves (real listening only) ----
            if (contentReady && tab == "Home") {
                val localSongs = homeLocal
                val recentSongs = homeRecent
                val mostSongs = homeMost
                val likedSongs = homeLiked
                val podcastSongs = homePodcasts
                if (homeFilter == "Music") {
                    if (localSongs.isEmpty()) item("home-empty") {
                        Column(Modifier.fillMaxWidth().musicCard(20)
                            .padding(horizontal = 22.dp,
                                vertical = 28.dp),
                            horizontalAlignment =
                                Alignment.CenterHorizontally) {
                            Icon(Icons.Outlined.MusicNote, null,
                                tint = TextMuted,
                                modifier = Modifier.size(32.dp))
                            Spacer(Modifier.height(12.dp))
                            Text(Settings.tr(
                                "Your music will live here",
                                "مزيكتك هتعيش هنا"),
                                color = TextMain, fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = androidx.compose.ui.text
                                    .style.TextAlign.Center)
                            Spacer(Modifier.height(6.dp))
                            Text(Settings.tr(
                                "Songs on this device, your liked " +
                                    "songs and what you play most — " +
                                    "all in one calm place.",
                                "أغاني الجهاز والمفضلة والأكثر " +
                                    "تشغيلًا — كلها في مكان واحد هادي."),
                                color = TextMuted, fontSize = 13.sp,
                                lineHeight = 18.sp,
                                textAlign = androidx.compose.ui.text
                                    .style.TextAlign.Center)
                            Spacer(Modifier.height(16.dp))
                            MusicActionPill(Settings.tr(
                                "Open your library", "افتح مكتبتك"),
                                Icons.Outlined.LibraryMusic,
                                primary = true) { tab = "Songs" }
                        }
                    }
                    if (recentSongs.isNotEmpty()) {
                        item("home-recent-head") {
                            SectionHeader(Settings.tr(
                                "Jump back in", "كمّل من حيث وقفت"),
                                Settings.tr("Recently played",
                                    "اتشغلت قريب"))
                        }
                        itemsIndexed(recentSongs.chunked(2),
                            key = { _, row -> "homeRecent:" +
                                row.joinToString(":") {
                                    it.id.toString() } }
                        ) { rowIndex, row ->
                            Row(horizontalArrangement =
                                    Arrangement.spacedBy(12.dp)) {
                                row.forEachIndexed { colIndex, song ->
                                    MusicTile(
                                        title = song.title,
                                        subtitle = song.artist,
                                        meta = null,
                                        titleColor =
                                            if (MusicPlayer.current?.id ==
                                                song.id) Amber
                                            else TextMain,
                                        modifier = Modifier.weight(1f),
                                        bare = true,
                                        enterKey =
                                            "homeRecent:${song.id}",
                                        enterIndex =
                                            rowIndex * 2 + colIndex,
                                        onLongClick = {
                                            onOpenTrackInfo(song) },
                                        onClick = {
                                            if (MusicPlayer.current?.id ==
                                                song.id)
                                                MusicPlayer.toggle()
                                            else MusicPlayer.play(ctx,
                                                song, recentSongs,
                                                source = "Jump back in")
                                        },
                                    ) {
                                        SongArtwork(song,
                                            Modifier.fillMaxSize())
                                    }
                                }
                                if (row.size == 1)
                                    Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                    if (mostSongs.isNotEmpty()) {
                        item("home-most-head") {
                            SectionHeader(Settings.tr(
                                "Most played", "الأكثر تشغيلًا"))
                        }
                        itemsIndexed(mostSongs,
                            key = { _, it -> "homeMost:${it.id}" }
                        ) { index, song ->
                            Box(Modifier.musicEnter(
                                "homeMost:${song.id}", index)) {
                                SongRow(song, compact = false,
                                    liked = song.id in likedIds,
                                    onPlay = {
                                        if (MusicPlayer.current?.id ==
                                            song.id) MusicPlayer.toggle()
                                        else MusicPlayer.play(ctx, song,
                                            mostSongs,
                                            source = "Most played") },
                                    onQueue = {
                                        MusicPlayer.enqueueNext(song) },
                                    onFavorite = {
                                        MusicStore.toggleLiked(ctx,
                                            song.id); favTick++ },
                                    onAddToPlaylist = {
                                        playlistTarget = song
                                        showPlaylistSheet = true },
                                    onInfo = { onOpenTrackInfo(song) })
                            }
                        }
                    }
                    if (likedSongs.isNotEmpty()) {
                        item("home-liked-head") {
                            SectionHeader(Settings.tr(
                                "Liked songs", "الأغاني المفضلة"),
                                action = Settings.tr(
                                    "See all", "شوف الكل"),
                                onAction = {
                                    tab = "Songs"
                                    songFilter = "Favorites" })
                        }
                        itemsIndexed(likedSongs,
                            key = { _, it -> "homeLiked:${it.id}" }
                        ) { index, song ->
                            Box(Modifier.musicEnter(
                                "homeLiked:${song.id}", index)) {
                                SongRow(song, compact = false,
                                    liked = true,
                                    onPlay = {
                                        if (MusicPlayer.current?.id ==
                                            song.id) MusicPlayer.toggle()
                                        else MusicPlayer.play(ctx, song,
                                            likedSongs,
                                            source = "Liked songs") },
                                    onQueue = {
                                        MusicPlayer.enqueueNext(song) },
                                    onFavorite = {
                                        MusicStore.toggleLiked(ctx,
                                            song.id); favTick++ },
                                    onAddToPlaylist = {
                                        playlistTarget = song
                                        showPlaylistSheet = true },
                                    onInfo = { onOpenTrackInfo(song) })
                            }
                        }
                    }
                    // Revived curated mixes (orphaned code): legal
                    // previews/full-on-device, honestly labelled.
                    if (localSongs.isNotEmpty()) item("home-curated") {
                        CuratedPlaylistsSection(
                            localSongs = localSongs,
                            onPlay = { list, idx ->
                                MusicPlayer.play(ctx, list[idx], list,
                                    source = "For you") })
                    }
                    item("home-music-discovery") {
                        DiscoverSection(localSongs = localSongs,
                            onPlay = { list, idx ->
                                MusicPlayer.play(ctx, list[idx], list,
                                    source = "Discover") })
                    }
                }
                if (homeFilter == "Playlists") {
                    item("home-playlists") {
                        PlaylistsSection(songs = songs, query = "",
                            openPlaylist = openPlaylist,
                            onOpenPlaylist = { openPlaylist = it },
                            onPlay = { list, idx, src ->
                                MusicPlayer.play(ctx, list[idx], list,
                                    source = src) })
                    }
                    item("home-artist-playlists") {
                        ArtistPlaylists(localSongs = localSongs,
                            onPlay = { list, idx ->
                                MusicPlayer.play(ctx, list[idx], list,
                                    source = "Artist essentials") })
                    }
                    item("home-playlists-discovery") {
                        DiscoverSection(localSongs = localSongs,
                            onPlay = { list, idx ->
                                MusicPlayer.play(ctx, list[idx], list,
                                    source = "Discover") })
                    }
                }
                if (homeFilter == "Songs") {
                    item("home-songs-head") {
                        SectionHeader(Settings.tr("Songs", "أغاني"),
                            Settings.tr("${localSongs.size} on this device",
                                "${localSongs.size} على الجهاز"))
                    }
                    itemsIndexed(localSongs,
                        key = { _, it -> "homeSong:${it.id}" }
                    ) { index, song ->
                        SongRow(song, compact = false,
                            liked = song.id in likedIds,
                            onPlay = {
                                if (MusicPlayer.current?.id == song.id)
                                    MusicPlayer.toggle()
                                else MusicPlayer.play(ctx, song,
                                    localSongs, source = "Songs") },
                            onQueue = { MusicPlayer.enqueueNext(song) },
                            onFavorite = {
                                MusicStore.toggleLiked(ctx, song.id)
                                favTick++ },
                            onAddToPlaylist = {
                                playlistTarget = song
                                showPlaylistSheet = true },
                            onInfo = { onOpenTrackInfo(song) })
                    }
                    item("home-songs-discovery") {
                        DiscoverSection(localSongs = localSongs,
                            onPlay = { list, idx ->
                                MusicPlayer.play(ctx, list[idx], list,
                                    source = "Discover") })
                    }
                }
                if (homeFilter == "Podcasts") {
                    item("home-podcasts-head") {
                        SectionHeader(Settings.tr(
                            "Podcasts & recordings",
                            "بودكاست وتسجيلات"),
                            if (podcastSongs.isEmpty()) null
                            else Settings.tr(
                                "On this device", "على الجهاز ده"))
                    }
                    if (podcastSongs.isEmpty())
                        item("home-podcasts-empty") {
                            Text(Settings.tr(
                                "No podcasts or recordings on this " +
                                    "device yet.",
                                "لسه مفيش بودكاست أو تسجيلات " +
                                    "على الجهاز ده."),
                                color = TextMuted, fontSize = 13.5.sp,
                                lineHeight = 19.sp)
                        }
                    val podShown = podcastSongs
                    itemsIndexed(podShown,
                        key = { _, it -> "homePod:${it.id}" }
                    ) { index, song ->
                        Box(Modifier.musicEnter(
                            "homePod:${song.id}", index)) {
                            SongRow(song, compact = false,
                                liked = song.id in likedIds,
                                onPlay = {
                                    if (MusicPlayer.current?.id ==
                                        song.id) MusicPlayer.toggle()
                                    else MusicPlayer.play(ctx, song,
                                        podShown,
                                        source = "Podcasts") },
                                onQueue = {
                                    MusicPlayer.enqueueNext(song) },
                                onFavorite = {
                                    MusicStore.toggleLiked(ctx,
                                        song.id); favTick++ },
                                onInfo = { onOpenTrackInfo(song) })
                        }
                    }
                    item("home-podcasts-discovery") {
                        Column(verticalArrangement =
                                Arrangement.spacedBy(12.dp)) {
                            SectionHeader(Settings.tr(
                                "Discover podcasts", "اكتشف بودكاست"),
                                Settings.tr("Free shows · subscribe in one tap",
                                    "برامج مجانية · اشترك بضغطة"))
                            PodcastsSection(query = "",
                                onStatus = { status = it })
                        }
                    }
                }
            }
            // ---- Your Library pinned rows ----
            if (contentReady && tab in listOf("Songs", "Playlists") &&
                openPlaylist == null && query.isBlank()) {
                item("library-pinned") {
                    Column(verticalArrangement =
                            Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(musicSurface())
                            .border(1.dp, musicHairline(),
                                RoundedCornerShape(16.dp))
                            .sebModePress {
                                tab = "Songs"
                                songFilter =
                                    if (songFilter == "Favorites")
                                        "All" else "Favorites" }
                            .padding(horizontal = 12.dp,
                                vertical = 8.dp),
                            verticalAlignment =
                                Alignment.CenterVertically) {
                            Box(Modifier.size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Amber),
                                contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Favorite, null,
                                    tint = Color.Black,
                                    modifier = Modifier.size(24.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(Settings.tr("Liked songs",
                                        "الأغاني المفضلة"),
                                    color = TextMain, fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                                Text(
                                    if (likedIds.isEmpty())
                                        Settings.tr("Nothing liked yet",
                                            "لسه مفيش مفضلة")
                                    else Settings.tr(
                                        "${likedIds.size} songs",
                                        "${likedIds.size} أغنية"),
                                    color = TextMuted, fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                            Icon(Icons.Outlined.ChevronRight, null,
                                tint = TextMuted,
                                modifier = Modifier.size(20.dp))
                        }
                        Row(Modifier.fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .border(1.dp, Amber.copy(alpha = 0.45f),
                                RoundedCornerShape(16.dp))
                            .sebModePress {
                                showCreatePlaylist = true }
                            .padding(horizontal = 12.dp,
                                vertical = 8.dp),
                            verticalAlignment =
                                Alignment.CenterVertically) {
                            Box(Modifier.size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Amber.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Add, null,
                                    tint = Amber,
                                    modifier = Modifier.size(24.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(Settings.tr("Create playlist",
                                    "اعمل قائمة جديدة"),
                                color = TextMain, fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
            if (contentReady && tab == "Artists") item("artists") {
                ArtistsSection(songs = filtered.filter { it.kind == "song" },
                    onPlay = { list, idx -> MusicPlayer.play(ctx,
                        list[idx], list,
                        source = openArtist ?: "Artists") },
                    openArtist = openArtist,
                    onOpenArtist = { openArtist = it },
                    searching = query.isNotBlank())
            }
            if (contentReady && tab == "Albums") item("albums") {
                AlbumsSection(
                    songs = filtered.filter { it.kind == "song" },
                    openAlbum = openAlbum,
                    onOpenAlbum = { openAlbum = it },
                    onPlay = { albumSongs, idx ->
                        MusicPlayer.play(ctx, albumSongs[idx],
                            albumSongs,
                            source = openAlbum ?: "Albums") },
                    searching = query.isNotBlank()
                )
            }
            if (contentReady && tab == "Playlists") item("playlists") {
                PlaylistsSection(
                    songs = filtered,
                    query = query,
                    openPlaylist = openPlaylist,
                    onOpenPlaylist = { openPlaylist = it },
                    onPlay = { list, idx, src -> MusicPlayer.play(
                        ctx, list[idx], list, source = src) }
                )
            }
            // Reference grid: two columns, square cover, title
            // (then artist · duration) under it. List rows remain
            // one toggle away and for every other tab.
            if (tab in listOf("Songs", "Downloads") && !compactRows) {
                itemsIndexed(shown.chunked(2),
                    key = { _, row ->
                        row.joinToString(":") { it.id.toString() } }
                ) { rowIndex, row ->
                    // No animateItem(): placement animation draws
                    // rows at animated offsets over neighbours
                    // when the grid re-chunks (filter/sort/tab).
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEachIndexed { colIndex, song ->
                            val isCurrent = MusicPlayer.current?.id == song.id
                            // Reference tile: square cover, title
                            // only under it. Current track's title
                            // turns amber (queue-row language).
                            MusicTile(
                                title = song.title,
                                subtitle = song.artist,
                                meta = null,
                                titleColor = if (isCurrent) Amber
                                    else TextMain,
                                modifier = Modifier.weight(1f),
                                bare = true,
                                enterKey = "grid:$tab:${song.id}",
                                enterIndex = rowIndex * 2 + colIndex,
                                onLongClick = { onOpenTrackInfo(song) },
                                onClick = {
                                    if (isCurrent) MusicPlayer.toggle()
                                    else {
                                        lyrics = emptyList()
                                        plainLyrics = ""
                                        MusicPlayer.play(ctx, song,
                                            shown, source = tab)
                                    } },
                            ) {
                                SongArtwork(song, Modifier.fillMaxSize())
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            } else itemsIndexed(shown, key = { _, it -> it.id }) { index, song ->
                Box(Modifier.musicEnter("row:$tab:${song.id}", index)) {
                    SongRow(song, compact = compactRows,
                        liked = song.id in likedIds,
                        onPlay = {
                            if (MusicPlayer.current?.id == song.id)
                                MusicPlayer.toggle()
                            else {
                                lyrics = emptyList(); plainLyrics = ""
                                MusicPlayer.play(ctx, song, shown,
                                    source = tab)
                            } },
                        onQueue = {
                            status = if (MusicPlayer.enqueueNext(song))
                                "Playing next: ${song.title}"
                            else "Already playing" },
                        onFavorite = {
                            val was = song.id in likedIds
                            MusicStore.toggleLiked(ctx, song.id); favTick++
                            status = if (was)
                                "Removed from favorites: ${song.title}"
                            else "Added to favorites: ${song.title}" },
                        onAddToPlaylist = { playlistTarget = song
                            showPlaylistSheet = true },
                        onInfo = { onOpenTrackInfo(song) })
                }
            }
            // Playlists with nothing opened already explains
            // itself in its section; a second "Open a playlist
            // above" card below it was a duplicate.
            if (contentReady && shown.isEmpty() && tab in
                listOf("Songs", "Downloads", "Recordings"))
                item("empty:$tab:$songFilter") {
                Column(Modifier.fillMaxWidth().musicCard(20)
                    .musicEnter("empty:$tab")
                    .padding(horizontal = 22.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.MusicNote, null, tint = TextMuted,
                        modifier = Modifier.size(32.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(when {
                        query.isNotBlank() -> "Nothing matches \"$query\""
                        tab == "Songs" && songFilter == "Favorites" ->
                            "No favorites yet"
                        tab == "Downloads" -> "No downloaded songs yet"
                        tab == "Songs" && songFilter == "Downloaded" ->
                            "No downloaded songs yet"
                        tab == "Recordings" -> "No other audio here"
                        tab == "Playlists" -> Settings.tr(
                            "This playlist is empty",
                            "القائمة دي فاضية")
                        else -> "No songs yet"
                    }, color = TextMain, fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Spacer(Modifier.height(6.dp))
                    Text(when {
                        tab == "Songs" && songFilter == "Favorites" ->
                            Settings.tr(
                                "Long-press a song and tap Favorite, " +
                                    "and it will live here.",
                                "دوس مطولًا على أغنية واختار المفضلة، " +
                                    "وهتعيش هنا.")
                        tab == "Downloads" ||
                            (tab == "Songs" && songFilter == "Downloaded") ->
                            Settings.tr(
                                "Save a song you own or that's freely " +
                                    "licensed, and it plays offline here.",
                                "نزّل أغنية بتاعتك أو مرخّصة مجانًا، " +
                                    "وهتشتغل هنا أوفلاين.")
                        tab == "Recordings" ->
                            "Voice notes and other audio on this phone " +
                                "appear here, separate from Songs."
                        else -> Settings.tr(
                            "Songs and recordings stay separated: " +
                                "music in Songs, voice notes in " +
                                "Recordings (long-press a tab).",
                            "الأغاني والتسجيلات منفصلة: المزيكا في " +
                                "Songs، والفويس في Recordings " +
                                "(دوس مطولًا على أي تاب).")
                    }, color = TextMuted, fontSize = 13.sp,
                        lineHeight = 18.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    if (tab == "Downloads") {
                        Spacer(Modifier.height(16.dp))
                        MusicActionPill(Settings.tr(
                            "Download from link", "نزّل من رابط"),
                            Icons.Outlined.Download, primary = true) {
                            showDownload = true }
                    }
                }
            }
            if (contentReady && tab == "Downloads" &&
                shown.isNotEmpty()) item("download-from-link") {
                MusicActionPill(Settings.tr(
                    "Download from link", "نزّل من رابط"),
                    Icons.Outlined.Download, primary = false,
                    modifier = Modifier.fillMaxWidth()) {
                    showDownload = true }
            }
            // The mini-player banner sits in MusicShell's
            // layout below this list (not over it), so only a
            // breathing gap is needed; the old 96dp reserve
            // was a dead hole at the end of every list.
            item("tail-gap") { Spacer(Modifier.height(16.dp)) }
        }


      }
        // Equalizer / Sleep timer from the drawer with nothing
        // playing: both are real stored settings (sleep counts
        // down, EQ preset applies to the next track), so they
        // open here instead of a dead-end banner.
        if (showSoundSheet) {
            androidx.compose.ui.window.Dialog(
                onDismissRequest = { showSoundSheet = false }) {
                Column(Modifier.fillMaxWidth().musicCard(24)
                    .padding(20.dp)
                    .verticalScroll(androidx.compose.foundation
                        .rememberScrollState())) {
                    // The row Shehab tapped comes first: Equalizer
                    // must not open with Sleep timer on top.
                    val sleepBlock: @Composable () -> Unit = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Bedtime, null, tint = Amber,
                            modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(9.dp))
                        Text(Settings.tr("Sleep timer", "مؤقت النوم"),
                            color = TextMain, fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f))
                        if (MusicPlayer.sleepEndsAt > 0) Text(
                            Settings.tr("On", "شغّال"), color = Amber,
                            fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(11.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        listOf(15, 30, 45, 60).forEach { m ->
                            MusicChip("${m}m", selected = false,
                                modifier = Modifier.weight(1f)) {
                                MusicPlayer.sleepTimer(m)
                                status = "Sleep timer: $m min" } }
                        MusicChip(Settings.tr("Off", "مقفول"),
                            selected = MusicPlayer.sleepEndsAt == 0L,
                            modifier = Modifier.weight(1f)) {
                            MusicPlayer.sleepTimer(0)
                            status = "Sleep timer off" }
                    }
                    }
                    val eqBlock: @Composable () -> Unit = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Tune, null, tint = Amber,
                            modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(9.dp))
                        Text(Settings.tr("Equalizer", "المعادل"),
                            color = TextMain, fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(Settings.tr(
                        "Applies to the next song you play.",
                        "بيتطبق على الأغنية الجاية."),
                        color = TextMuted, fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp))
                    if (eqPresets.isNotEmpty()) {
                        (listOf(Settings.tr("Off", "مقفول")) +
                            eqPresets).chunked(3).forEach { row ->
                            Row(horizontalArrangement =
                                    Arrangement.spacedBy(7.dp),
                                modifier = Modifier.padding(bottom = 7.dp)) {
                                row.forEach { name ->
                                    val idx = eqPresets.indexOf(name)
                                    MusicChip(name,
                                        selected =
                                            MusicPlayer.eqPreset == idx,
                                        modifier = Modifier.weight(1f)) {
                                        val ok = MusicPlayer
                                            .setEqPreset(idx.toShort())
                                        status = if (idx < 0)
                                            "Equalizer off"
                                        else if (ok || MusicPlayer
                                                .current == null)
                                            "Equalizer: $name"
                                        else "Equalizer needs " +
                                            "a playing song" }
                                }
                                repeat(3 - row.size) {
                                    Spacer(Modifier.weight(1f)) }
                            }
                        }
                    } else Text(Settings.tr(
                        "No equalizer presets on this device.",
                        "مفيش إعدادات معادل على الجهاز ده."),
                        color = TextMuted, fontSize = 12.sp)
                    }
                    if (soundSection == "sleep") {
                        sleepBlock()
                        Spacer(Modifier.height(20.dp))
                        eqBlock()
                    } else {
                        eqBlock()
                        Spacer(Modifier.height(20.dp))
                        sleepBlock()
                    }
                    Spacer(Modifier.height(8.dp))
                    MusicActionPill(Settings.tr("Done", "تمام"),
                        Icons.Outlined.Check, primary = true,
                        modifier = Modifier.fillMaxWidth()) {
                        showSoundSheet = false }
                }
            }
        }
        // Full Now Playing: one artwork (no duplicate blurred copy
        // behind it), art-colour gradient only, morphs up from the
        // mini-player (slide + scale from bottom-centre). Weak /
        // reduced-motion: instant. Lyrics / queue / sound panels
        // expand in place below the controls.
        // Full-height opaque slide (v2.7.2 audit): the old
        // 1/3 slide + scale + fade left the song list
        // ghosting through/above Now Playing for the whole
        // transition. No fade, no scale: the opaque sheet
        // simply covers. Weak tier: same slide, shorter.
        val npMs = Motion.ms(350)
        androidx.compose.animation.AnimatedVisibility(
            visible = cur != null && playerExpanded,
            enter = androidx.compose.animation.slideInVertically(
                animationSpec = androidx.compose.animation.core.tween(npMs,
                    easing = androidx.compose.animation.core.FastOutSlowInEasing)) { it },
            exit = androidx.compose.animation.slideOutVertically(
                animationSpec = androidx.compose.animation.core.tween(npMs,
                    easing = androidx.compose.animation.core.FastOutSlowInEasing)) { it },
            modifier = Modifier.fillMaxSize()) {
            if (cur != null) {
                LaunchedEffect(cur.id, MusicPlayer.playing) {
                    while (MusicPlayer.playing) {
                        MusicPlayer.syncPosition(); delay(500) } }
                // Reference panel 4 is flat near-black, and its
                // chrome stays LTR (chevron left, hamburger right,
                // elapsed left, queue bar left) even in Arabic UI;
                // text itself remains bidi-aware.
                // Art-tint wash: the artwork's dominant colour
                // warmed toward the accent, fading to the app
                // background — immersive, still original SeB.
                Box(Modifier.fillMaxSize().background(
                    androidx.compose.ui.graphics.Brush
                        .verticalGradient(listOf(
                            // code152: opaque blend over Bg —
                            // alpha here let "Your library"
                            // ghost through the header/artwork.
                            lerp(Bg, lerp(artColor, Amber, 0.35f),
                                0.42f),
                            Bg, Bg)))) {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalLayoutDirection
                        provides androidx.compose.ui.unit
                            .LayoutDirection.Ltr) {
                val npScroll = androidx.compose.foundation
                    .rememberScrollState()
                LaunchedEffect(showSound, soundSection) {
                    if (showSound) runCatching {
                        npScroll.animateScrollTo(npScroll.maxValue) }
                }
                Column(Modifier.fillMaxSize()
                    .verticalScroll(npScroll)
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    var headerDrag by remember(cur.id) { mutableFloatStateOf(0f) }
                    Row(Modifier.fillMaxWidth()
                        .pointerInput(cur.id) {
                            detectVerticalDragGestures(
                                onDragEnd = { headerDrag = 0f },
                                onDragCancel = { headerDrag = 0f }
                            ) { change, drag ->
                                change.consume(); headerDrag += drag
                                if (headerDrag > 90f) {
                                    headerDrag = 0f; playerExpanded = false }
                            }
                        },
                        verticalAlignment = Alignment.CenterVertically) {
                        MusicIconCircle(Icons.Outlined.KeyboardArrowDown,
                            "Close player") { playerExpanded = false }
                        // One centred muted line, reference sheet 4:
                        // "Playing from Velvet Hours". Real source of
                        // this queue, derived from the queue itself.
                        val from = MusicPlayer.sourceLabel
                            .ifBlank { "Your library" }
                        Column(Modifier.weight(1f)
                            .padding(horizontal = 10.dp),
                            horizontalAlignment =
                                Alignment.CenterHorizontally) {
                            Text(Settings.tr("Playing from",
                                "بيتشغل من"),
                                color = TextMuted, fontSize = 11.5.sp,
                                maxLines = 1)
                            Text(from, color = TextMain,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text
                                    .style.TextAlign.Center)
                        }
                        MusicIconCircle(Icons.Outlined.MoreVert,
                            "Music menu") { onMenu() }
                    }
                    Spacer(Modifier.height(18.dp))
                    // Artwork crossfades + settles on track change.
                    // Direct swap: Crossfade ghosted the old
                    // cover/title through the new track.
                    // Swipe the artwork: left = next, right =
                    // previous (existing queue infra, no new
                    // playback path). Vertical scroll of the
                    // sheet is untouched (horizontal drag only).
                    Box(Modifier.fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .pointerInput(cur.id) {
                            var dragX = 0f
                            detectHorizontalDragGestures(
                                    onDragEnd = {
                                        if (dragX < -90f)
                                            MusicPlayer.next(ctx)
                                        else if (dragX > 90f)
                                            MusicPlayer.prev(ctx)
                                        dragX = 0f
                                    },
                                    onDragCancel = { dragX = 0f },
                                ) { change, amount ->
                                    change.consume(); dragX += amount
                                }
                        }) {
                        androidx.compose.runtime.key(cur.id) {
                            SongArtwork(cur, Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f).sebEnter(0)
                                .clip(RoundedCornerShape(24.dp)),
                                cur.title)
                        }
                    }
                    // Elegant lyric line (code147): active synced
                    // line under the artwork, reserved height so
                    // nothing jumps; tap opens full Lyrics card.
                    val activeLyric = lyrics.lastOrNull {
                        it.ms <= MusicPlayer.positionMs }?.text
                    Box(Modifier.fillMaxWidth().heightIn(min = 30.dp)
                        .padding(top = 14.dp)
                        .clickable { showLyrics = true; showQueue = false },
                        contentAlignment = Alignment.CenterEnd) {
                        if (!activeLyric.isNullOrBlank()) Text(activeLyric,
                            color = TextMain, fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = androidx.compose.ui.text
                                .style.TextAlign.End,
                            modifier = Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(10.dp))
                    // Title + artist start-aligned, like beside
                    // the title (Nocturne direction).
                    val npFav = cur.id in likedIds
                    Row(Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            androidx.compose.runtime.key(cur.id) {
                                Text(cur.title, color = TextMain,
                                    fontSize = 26.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    lineHeight = 32.sp,
                                    modifier = Modifier
                                        .screenEnter(cur.id))
                            }
                            Spacer(Modifier.height(3.dp))
                            Text(cur.artist, color = TextMuted,
                                fontSize = 15.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth())
                        }
                        Spacer(Modifier.width(10.dp))
                        MusicIconCircle(
                            if (npFav) Icons.Outlined.Check
                            else Icons.Outlined.Add,
                            Settings.tr("Favorite", "المفضلة"),
                            tint = if (npFav) Amber else TextMuted,
                            size = 52) {
                            MusicStore.toggleLiked(ctx, cur.id)
                            favTick++
                            status = if (npFav)
                                "Removed from favorites"
                            else "Added to favorites" }
                    }
                    Column(Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        if (MusicPlayer.lastError.isNotBlank()) Text(
                            MusicPlayer.lastError, color = Amber,
                            fontSize = 12.5.sp, maxLines = 2,
                            textAlign = androidx.compose.ui.text
                                .style.TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                                .padding(top = 6.dp)
                                .clickable { MusicPlayer.toggle() })
                        // Reference: title, artist, then seek.
                        // Only a live sleep timer earns a line here.
                        if (MusicPlayer.sleepEndsAt > 0) Text(
                            Settings.tr("Sleep · stops in ",
                                "نوم · هيقف بعد ") +
                                (((MusicPlayer.sleepEndsAt -
                                    System.currentTimeMillis()) / 60000)
                                    .coerceAtLeast(0) + 1) +
                                Settings.tr(" min", " دقيقة"),
                            color = Amber, fontSize = 12.sp,
                            modifier = Modifier.padding(top = 6.dp))
                        if (cur.isPreview) Text(
                            "Official preview — the full song plays from your device files.",
                            color = TextMuted, fontSize = 12.sp,
                            modifier = Modifier.padding(top = 6.dp))
                    }
                    if (MusicPlayer.visualizerOn && Perf.tier >= 2 &&
                        Settings.animationsOn && cur.isSongLike) {
                        Spacer(Modifier.height(10.dp))
                        MusicVisualizer(lerp(artColor, Amber, 0.45f),
                            MusicPlayer.playing,
                            Modifier.fillMaxWidth().height(28.dp))
                    }
                    // Amber seek + times. Effective duration comes
                    // from the player, so offline files (scanned
                    // with duration 0) still get a real seek bar;
                    // live radio honestly gets none.
                    val effDur = if (!MusicPlayer.preparing &&
                        MusicPlayer.durationMs > 0)
                        MusicPlayer.durationMs
                    else maxOf(cur.durationMs, MusicPlayer.durationMs)
                    if (effDur > 0 && !cur.isRadio) {
                        Spacer(Modifier.height(10.dp))
                        var scrub by remember(cur.id) { mutableStateOf<Float?>(null) }
                        SebSlider(value = scrub ?: MusicPlayer.positionMs.toFloat()
                                .coerceIn(0f, effDur.toFloat()),
                            onValueChange = { scrub = it },
                            onValueChangeFinished = {
                                scrub?.let { MusicPlayer.seek(it.toLong()) }; scrub = null },
                            valueRange = 0f..effDur.toFloat())
                        Row(Modifier.fillMaxWidth()) {
                            Text(fmtTime((scrub?.toLong() ?: MusicPlayer.positionMs)),
                                color = TextMuted, fontSize = 12.sp)
                            Spacer(Modifier.weight(1f))
                            // Reference: remaining time, "-2:16".
                            Text("-" + fmtTime((effDur -
                                (scrub?.toLong()
                                    ?: MusicPlayer.positionMs))
                                .coerceAtLeast(0)),
                                color = TextMuted, fontSize = 12.sp)
                        }
                    }
                    if (effDur <= 0 || cur.isRadio) {
                        // Reserved seek space: no layout jump when
                        // duration lands; radio says Live honestly.
                        Spacer(Modifier.height(10.dp))
                        Box(Modifier.fillMaxWidth().height(48.dp),
                            contentAlignment = Alignment.Center) {
                            Text(if (cur.isRadio) Settings.tr(
                                    "Live radio", "راديو مباشر")
                                else Settings.tr(
                                    "Loading…", "بيحمّل…"),
                                color = TextMuted, fontSize = 12.5.sp)
                        }
                        Row(Modifier.fillMaxWidth()) {
                            Text("--:--", color = TextMuted,
                                fontSize = 12.sp)
                            Spacer(Modifier.weight(1f))
                            Text("--:--", color = TextMuted,
                                fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(onClick = {
                                    if (!cur.isSongLike) return@IconButton
                                    MusicPlayer.shuffle = !MusicPlayer.shuffle
                                    status = if (MusicPlayer.shuffle)
                                        "Shuffle on" else "Shuffle off"
                                }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Outlined.Shuffle, "Shuffle",
                                    tint = if (!cur.isSongLike)
                                        TextMuted.copy(alpha = 0.35f)
                                    else if (MusicPlayer.shuffle) Amber
                                        else TextMuted,
                                    modifier = Modifier.size(27.dp)) }
                            Box(Modifier.size(5.dp).clip(CircleShape)
                                .background(if (MusicPlayer.shuffle) Amber
                                    else Color.Transparent))
                        }
                        IconButton(onClick = { MusicPlayer.prev(ctx) },
                            modifier = Modifier.size(56.dp)) {
                            Icon(Icons.Outlined.SkipPrevious, "Previous",
                                tint = TextMain, modifier = Modifier.size(34.dp)) }
                        PlayDisc(76, MusicPlayer.playing, "Play/Pause",
                            preparing = MusicPlayer.preparing) {
                            MusicPlayer.toggle() }
                        IconButton(onClick = { MusicPlayer.next(ctx) },
                            modifier = Modifier.size(56.dp)) {
                            Icon(Icons.Outlined.SkipNext, "Next",
                                tint = TextMain, modifier = Modifier.size(34.dp)) }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(onClick = {
                                    if (!cur.isSongLike) return@IconButton
                                    MusicPlayer.repeatMode =
                                        (MusicPlayer.repeatMode + 1) % 3
                                    status = when (MusicPlayer.repeatMode) {
                                        1 -> "Repeat all"; 2 -> "Repeat one"
                                        else -> "Repeat off" }
                                }, modifier = Modifier.size(48.dp)) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Outlined.Repeat, "Repeat",
                                        tint = if (!cur.isSongLike)
                                            TextMuted.copy(alpha = 0.35f)
                                        else if (MusicPlayer.repeatMode > 0)
                                            Amber else TextMuted,
                                        modifier = Modifier.size(27.dp))
                                    if (MusicPlayer.repeatMode == 2) Text("1",
                                        color = Amber, fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.offset(x = 9.dp, y = (-8).dp))
                                } }
                            Box(Modifier.size(5.dp).clip(CircleShape)
                                .background(if (MusicPlayer.repeatMode > 0)
                                    Amber else Color.Transparent))
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    // Device / share / queue row (code147).
                    Row(Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Headphones, null,
                            tint = Amber, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(Settings.tr("This phone", "الموبايل ده"),
                            color = Amber, fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            modifier = Modifier.weight(1f))
                        IconButton(onClick = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT,
                                    cur.title + " — " + cur.artist) }
                            ctx.startActivity(Intent.createChooser(
                                send, "Share")) },
                            modifier = Modifier.size(44.dp)) {
                            Icon(Icons.Outlined.Share, "Share",
                                tint = TextMain,
                                modifier = Modifier.size(22.dp)) }
                        IconButton(onClick = {
                            showQueue = !showQueue; showLyrics = false },
                            modifier = Modifier.size(44.dp)) {
                            Icon(Icons.Outlined.QueueMusic, "Queue",
                                tint = if (showQueue) Amber else TextMain,
                                modifier = Modifier.size(24.dp)) }
                    }
                    Spacer(Modifier.height(14.dp))
                    // Lyrics card (code147): always-visible elegant
                    // card, preview lines + expand to full synced.
                    Column(Modifier.fillMaxWidth().musicCard(24)
                        .clickable { showLyrics = !showLyrics
                            showQueue = false }
                        .padding(18.dp)) {
                        Row(Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(Settings.tr("Lyrics", "الكلمات"),
                                color = TextMain, fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f))
                            Icon(if (showLyrics)
                                    Icons.Outlined.KeyboardArrowUp
                                else Icons.Outlined.OpenInFull,
                                "Expand lyrics", tint = TextMuted,
                                modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.height(8.dp))
                        val preview = when {
                            !activeLyric.isNullOrBlank() -> activeLyric
                            lyrics.isNotEmpty() -> lyrics.first().text
                            plainLyrics.isNotBlank() ->
                                plainLyrics.lineSequence().firstOrNull() ?: ""
                            lyricsLoading -> "Finding lyrics…"
                            else -> "No lyrics found for this song." }
                        Text(preview, color = TextMuted, fontSize = 15.sp,
                            lineHeight = 21.sp, maxLines = 2,
                            overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(6.dp))
                    // Reference tabs: Lyrics / Queue centred, amber
                    // underline under the chosen one. Favorite /
                    // add / sound sit on their own quiet centred
                    // line below so no function is lost.
                    Row(Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center) {
                        listOf("Lyrics" to showLyrics, "Queue" to showQueue)
                            .forEach { (label, on) ->
                            Column(
                                Modifier.width(IntrinsicSize.Max)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        if (label == "Lyrics") {
                                            showLyrics = true
                                            showQueue = false
                                        } else {
                                            showQueue = true
                                            showLyrics = false
                                        }
                                        showSound = false
                                    }
                                    .padding(horizontal = 14.dp,
                                        vertical = 8.dp),
                                horizontalAlignment =
                                    Alignment.CenterHorizontally) {
                                Text(if (label == "Lyrics")
                                        Settings.tr("Lyrics", "الكلمات")
                                    else Settings.tr("Queue", "القائمة"),
                                    color = if (on) TextMain else TextMuted,
                                    fontSize = 15.sp,
                                    fontWeight = if (on)
                                        FontWeight.SemiBold
                                        else FontWeight.Medium,
                                    maxLines = 1)
                                Spacer(Modifier.height(6.dp))
                                Box(Modifier.fillMaxWidth().height(2.dp)
                                    .clip(RoundedCornerShape(1.dp))
                                    .background(if (on) Amber
                                        else Color.Transparent))
                            }
                        }
                    }
                    MusicPanel(showLyrics) {
                        val lyricsScroll = androidx.compose.foundation
                            .rememberScrollState()
                        val activeLine = lyrics.indexOfLast {
                            it.ms <= MusicPlayer.positionMs }
                        val linePx = with(androidx.compose.ui.platform
                            .LocalDensity.current) { 30.dp.toPx() }
                        LaunchedEffect(activeLine, showLyrics) {
                            if (activeLine > 2) runCatching {
                                lyricsScroll.animateScrollTo(
                                    ((activeLine - 2) * linePx).toInt()) }
                        }
                        Column(Modifier.fillMaxWidth().musicCard(20)
                            .padding(18.dp)
                            .heightIn(max = 340.dp)
                            .verticalScroll(lyricsScroll)) {
                        if (lyrics.isNotEmpty()) {
                            lyrics.forEachIndexed { i, line ->
                                val active = i == activeLine
                                val lineColor by androidx.compose.animation
                                    .animateColorAsState(
                                        if (active) TextMain else TextMuted,
                                        androidx.compose.animation.core.tween(
                                            Motion.ms(260)),
                                        label = "lyricLine")
                                Text(line.text,
                                    fontSize = if (active) 17.sp else 14.5.sp,
                                    lineHeight = 24.sp, color = lineColor,
                                    fontWeight = if (active)
                                        FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (active)
                                            Amber.copy(alpha = 0.13f)
                                            else Color.Transparent)
                                        .clickable { MusicPlayer.seek(line.ms) }
                                        .padding(horizontal = 10.dp, vertical = 4.dp))
                            }
                        } else if (lyricsLoading) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SebLoading(size = 20.dp)
                                Spacer(Modifier.width(10.dp))
                                Text("Finding lyrics…", color = TextMuted,
                                    fontSize = 14.sp)
                            }
                        } else if (plainLyrics.isNotBlank())
                            Text(plainLyrics, color = TextMuted,
                                fontSize = 14.sp, lineHeight = 20.sp)
                        else Text("No lyrics found for this song.",
                            color = TextMuted, fontSize = 14.sp)
                        }
                    }
                    if (cur.kind != "song") {
                        Spacer(Modifier.height(14.dp))
                        Column(Modifier.fillMaxWidth().musicCard(20)
                            .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(7.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            MusicChip("-15s", selected = false) {
                                MusicPlayer.skipBy(-15_000) }
                            listOf(0.75f, 1f, 1.25f, 1.5f, 2f).forEach { v ->
                                MusicChip("${v}x",
                                    selected = MusicPlayer.speed == v,
                                    modifier = Modifier.weight(1f)) {
                                    MusicPlayer.applySpeed(v) } }
                            MusicChip("+30s", selected = false) {
                                MusicPlayer.skipBy(30_000) }
                        }
                        var bmTick by remember(cur.id) { mutableIntStateOf(0) }
                        val bookmarks = remember(cur.id, bmTick) {
                            LongFormStore.bookmarks(ctx, cur.id) }
                        SebChipFlow(Modifier.fillMaxWidth()) {
                            MusicChip("Bookmark", selected = false) {
                                LongFormStore.addBookmark(ctx, cur.id,
                                    MusicPlayer.positionMs)
                                bmTick++
                                status = "Bookmark saved at " +
                                    fmtTime(MusicPlayer.positionMs) }
                            bookmarks.forEach { bm ->
                                MusicChip(fmtTime(bm), selected = false) {
                                    MusicPlayer.seek(bm) } }
                            if (bookmarks.isNotEmpty())
                                MusicChip("Clear", selected = false) {
                                    LongFormStore.clearBookmarks(ctx, cur.id)
                                    bmTick++ }
                        }
                        val resumeAt = LongFormStore.resume(ctx, cur.id)
                        if (resumeAt > 5_000) Text(
                            "Resumes automatically at ${fmtTime(resumeAt)}",
                            color = TextMuted, fontSize = 12.sp)
                        // Embedded chapters (ID3 CHAP / MP4 chpl), when present.
                        var chapters by remember(cur.id) {
                            mutableStateOf(Chapters.cached(cur.uri)) }
                        var showChapters by remember(cur.id) {
                            mutableStateOf(false) }
                        LaunchedEffect(cur.id) {
                            if (chapters == null) chapters =
                                withContext(Dispatchers.IO) {
                                    Chapters.load(ctx, cur.uri) }
                        }
                        val chapterList = chapters
                        if (!chapterList.isNullOrEmpty()) {
                            val currentChapter = chapterList
                                .lastOrNull { it.startMs <= MusicPlayer.positionMs }
                            Row(Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { showChapters = !showChapters }
                                .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.List, null, tint = Amber,
                                    modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Chapters (${chapterList.size})" +
                                    (currentChapter?.let { " · ${it.title}" } ?: ""),
                                    color = TextMain, fontSize = 13.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f))
                                Icon(if (showChapters)
                                        Icons.Outlined.KeyboardArrowUp
                                    else Icons.Outlined.KeyboardArrowDown,
                                    null, tint = TextMuted,
                                    modifier = Modifier.size(18.dp))
                            }
                            if (showChapters) Column(
                                Modifier.fillMaxWidth()
                                    .heightIn(max = 220.dp)
                                    .verticalScroll(
                                        androidx.compose.foundation
                                            .rememberScrollState())
                            ) {
                                chapterList.forEachIndexed { ci, chapter ->
                                    Row(Modifier.fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (chapter == currentChapter)
                                            Amber.copy(alpha = 0.13f)
                                            else Color.Transparent)
                                        .clickable {
                                            MusicPlayer.seek(chapter.startMs) }
                                        .padding(horizontal = 10.dp),
                                        verticalAlignment =
                                            Alignment.CenterVertically) {
                                        Text("${ci + 1}. ${chapter.title}",
                                            color = if (chapter == currentChapter)
                                                TextMain else TextMuted,
                                            fontSize = 13.sp, maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f))
                                        Text(fmtTime(chapter.startMs),
                                            color = TextMuted, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                        }
                    }
                    MusicPanel(showQueue) {
                        // Reference queue: plain rows, no card shell,
                        // no count header; current row carries the
                        // amber bar + amber title.
                        Column(Modifier.fillMaxWidth()
                            .padding(top = 6.dp)) {
                            if (MusicPlayer.queue.isEmpty())
                                Text("Queue is empty — swipe a song row " +
                                    "to play it next.", color = TextMuted,
                                    fontSize = 13.sp)
                            val queueScroll = androidx.compose
                                .foundation.rememberScrollState()
                            val queueDensity = androidx.compose.ui
                                .platform.LocalDensity.current
                            LaunchedEffect(MusicPlayer.queueIndex,
                                showQueue) {
                                if (showQueue &&
                                    MusicPlayer.queueIndex > 2)
                                    runCatching {
                                        queueScroll.animateScrollTo(
                                            with(queueDensity) {
                                                ((MusicPlayer
                                                    .queueIndex - 2) *
                                                    64).dp.roundToPx() })
                                    }
                            }
                            Column(Modifier.heightIn(max = 320.dp)
                                .verticalScroll(queueScroll)) {
                                MusicPlayer.queue.forEachIndexed { qi, q ->
                                    val isQ = qi == MusicPlayer.queueIndex
                                    Row(Modifier.fillMaxWidth().height(64.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            if (isQ) MusicPlayer.toggle()
                                            else MusicPlayer.play(ctx, q,
                                                MusicPlayer.queue,
                                                indexOverride = qi) }
                                        .padding(horizontal = 4.dp),
                                        verticalAlignment =
                                            Alignment.CenterVertically) {
                                        Box(Modifier.width(3.dp)
                                            .height(40.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(if (isQ) Amber
                                                else Color.Transparent))
                                        Spacer(Modifier.width(10.dp))
                                        SongArtwork(q, Modifier.size(52.dp)
                                            .clip(RoundedCornerShape(8.dp)))
                                        Spacer(Modifier.width(11.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(q.title,
                                                color = if (isQ) Amber
                                                    else TextMain,
                                                fontSize = 14.sp, maxLines = 1,
                                                overflow =
                                                    TextOverflow.Ellipsis,
                                                fontWeight =
                                                    FontWeight.SemiBold,
                                                textAlign = androidx
                                                    .compose.ui.text.style
                                                    .TextAlign.Left,
                                                modifier = Modifier
                                                    .fillMaxWidth())
                                            Text(q.artist, color = TextMuted,
                                                fontSize = 12.sp, maxLines = 1,
                                                overflow =
                                                    TextOverflow.Ellipsis,
                                                textAlign = androidx
                                                    .compose.ui.text.style
                                                    .TextAlign.Left,
                                                modifier = Modifier
                                                    .fillMaxWidth())
                                        }
                                        if (isQ && MusicPlayer.playing)
                                            PlayingIndicator()
                                        if (!isQ) IconButton(onClick = {
                                                MusicPlayer
                                                    .removeFromQueue(qi) },
                                            modifier = Modifier.size(36.dp)) {
                                            Icon(Icons.Outlined.Close,
                                                "Remove from queue",
                                                tint = TextMuted,
                                                modifier = Modifier.size(17.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    MusicPanel(showSound) {
                        Column(Modifier.fillMaxWidth().musicCard(20)
                            .padding(18.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.DarkMode, null, tint = Amber,
                                    modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(9.dp))
                                Text("Sleep timer", color = TextMain,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f))
                                if (MusicPlayer.sleepEndsAt > 0) {
                                    val leftMin = ((MusicPlayer.sleepEndsAt -
                                        System.currentTimeMillis()) / 60000)
                                        .coerceAtLeast(0)
                                    Text("stops in ${leftMin + 1} min",
                                        color = Amber, fontSize = 12.sp)
                                }
                            }
                            Spacer(Modifier.height(11.dp))
                            Row(horizontalArrangement =
                                Arrangement.spacedBy(7.dp)) {
                                listOf(15, 30, 45, 60).forEach { m ->
                                    MusicChip("${m}m", selected = false,
                                        modifier = Modifier.weight(1f)) {
                                        MusicPlayer.sleepTimer(m)
                                        status = "Sleep timer: $m min" } }
                                MusicChip("Off",
                                    selected = MusicPlayer.sleepEndsAt == 0L,
                                    modifier = Modifier.weight(1f)) {
                                    MusicPlayer.sleepTimer(0)
                                    status = "Sleep timer off" }
                            }
                            Spacer(Modifier.height(20.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.GraphicEq, null,
                                    tint = Amber, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(9.dp))
                                Text("Equalizer & boost", color = TextMain,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f))
                                Text("Boost", color = TextMuted,
                                    fontSize = 13.sp)
                                Spacer(Modifier.width(6.dp))
                                Switch(checked = MusicPlayer.boostOn,
                                    onCheckedChange = { on ->
                                        status = if (MusicPlayer.setBoost(on))
                                            if (on) "Audio boost on"
                                            else "Audio boost off"
                                        else "This device refused audio boost" },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.Black,
                                        checkedTrackColor = Amber))
                            }
                            if (eqPresets.isNotEmpty()) {
                                Spacer(Modifier.height(10.dp))
                                // Equal 3-up grid, centered labels.
                                // Off first: a preset must be
                                // reversible to flat.
                                (listOf(Settings.tr("Off", "مقفول")) +
                                    eqPresets).chunked(3)
                                    .forEach { row ->
                                    Row(horizontalArrangement =
                                            Arrangement.spacedBy(7.dp),
                                        modifier = Modifier
                                            .padding(bottom = 7.dp)) {
                                        row.forEach { name ->
                                            val idx = eqPresets.indexOf(name)
                                            MusicChip(name,
                                                selected =
                                                    MusicPlayer.eqPreset == idx,
                                                modifier = Modifier.weight(1f)) {
                                                val ok = MusicPlayer
                                                    .setEqPreset(
                                                        idx.toShort())
                                                status = if (idx < 0)
                                                    "Equalizer off"
                                                else if (ok)
                                                    "Equalizer: $name"
                                                else "Equalizer needs " +
                                                    "a playing song" }
                                        }
                                        repeat(3 - row.size) {
                                            Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            } else Text("No equalizer presets on this device.",
                                color = TextMuted, fontSize = 12.sp)
                            Spacer(Modifier.height(14.dp))
                            Text("Crossfade", color = TextMain, fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold)
                            Text("Songs melt into each other; the next track " +
                                "is prepared ahead, so there is no gap.",
                                color = TextMuted, fontSize = 12.sp)
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                listOf(0, 3, 6, 10).forEach { sec ->
                                    MusicChip(
                                        if (sec == 0) "Off" else "${sec}s",
                                        selected =
                                            MusicPlayer.crossfadeSec == sec,
                                        modifier = Modifier.weight(1f)) {
                                        MusicPlayer.setCrossfade(sec)
                                        status = if (sec == 0)
                                            "Crossfade off"
                                            else "Crossfade ${sec}s" } }
                            }
                            Spacer(Modifier.height(12.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Gapless", color = TextMain,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold)
                                    Text("Preload the next song for a seamless join",
                                        color = TextMuted, fontSize = 12.sp)
                                }
                                Switch(checked = MusicPlayer.gaplessOn,
                                    onCheckedChange = { on ->
                                        MusicPlayer.setGapless(on)
                                        status = if (on) "Gapless on"
                                            else "Gapless off" },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.Black,
                                        checkedTrackColor = Amber))
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Visualizer", color = TextMain,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold)
                                    Text(if (Perf.tier >= 2)
                                            "Light art-coloured bars in Now Playing"
                                        else "Off on weak devices to stay smooth",
                                        color = TextMuted, fontSize = 12.sp)
                                }
                                Switch(checked = MusicPlayer.visualizerOn &&
                                        Perf.tier >= 2,
                                    enabled = Perf.tier >= 2,
                                    onCheckedChange = { on ->
                                        MusicPlayer.setVisualizer(on)
                                        status = if (on) "Visualizer on"
                                            else "Visualizer off" },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.Black,
                                        checkedTrackColor = Amber))
                            }
                        }
                    }
                    // Add / sound sit BELOW the Lyrics-Queue
                    // panels (favourite lives beside the title);
                    // tabs -> queue rows directly, nothing between.
                    Row(Modifier.fillMaxWidth().padding(top = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement =
                            Arrangement.spacedBy(6.dp,
                                Alignment.CenterHorizontally)) {
                        MusicIconCircle(Icons.Outlined.Add,
                            "Add to playlist", tint = TextMuted, size = 48) {
                            playlistTarget = cur; showPlaylistSheet = true }
                        Spacer(Modifier.width(10.dp))
                        MusicIconCircle(Icons.Outlined.GraphicEq, "Sound",
                            tint = if (showSound) Amber else TextMuted,
                            size = 48) {
                            showSound = !showSound
                            if (showSound) { showLyrics = false
                                showQueue = false }
                            // Never leave a blank panel: closing
                            // Sound restores the Queue tab.
                            else if (!showLyrics) showQueue = true }
                    }
                    Spacer(Modifier.height(16.dp))
                    // Kind-aware offline action: lawful full streams
                    // download; previews/radio explain, never fake it.
                    when {
                        cur.kind in setOf("full-audius", "full-archive") ->
                            MusicActionPill("Download song offline",
                                Icons.Outlined.Download, primary = true,
                                modifier = Modifier.fillMaxWidth()) {
                                LinkDownloads.downloadDirectAudio(ctx,
                                    cur.uri.toString(), cur.title, cur.artist)
                                status = "Downloading full song — " +
                                    "progress in Downloads" }
                        cur.uri.scheme?.startsWith("http") == true &&
                            !cur.isPreview && !cur.isRadio ->
                            MusicActionPill("Download offline",
                                Icons.Outlined.Download, primary = true,
                                modifier = Modifier.fillMaxWidth()) {
                                LinkDownloads.downloadDirectAudio(ctx,
                                    cur.uri.toString(), cur.title, cur.artist)
                                status = "Downloading — progress in Downloads" }
                        cur.isPreview || cur.isRadio ->
                            Row(Modifier.clip(RoundedCornerShape(999.dp))
                            .background(musicSurface())
                            .border(1.dp, musicHairline(),
                                RoundedCornerShape(999.dp))
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (cur.isPreview || cur.isRadio)
                                    Icons.Outlined.Info
                                else Icons.Outlined.CheckCircle,
                                null, tint = TextMuted,
                                modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(7.dp))
                            SebLabel(if (cur.isPreview)
                                    "Preview — full song from your files"
                                else "Live radio stream",
                                color = TextMuted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(28.dp))
                }
                }
                }
            }
        }

        // Library options (long-press any tab): everything the old
        // toolbar row did, off the resting reference layout.
        if (showLibraryOptions) {
            ModalBottomSheet(
                onDismissRequest = { showLibraryOptions = false },
                containerColor = musicSurfaceHigh(),
                shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)) {
                Column(Modifier.fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .verticalScroll(androidx.compose.foundation
                        .rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)) {
                    Text(Settings.tr("Library options", "خيارات المكتبة"),
                        color = TextMain, fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    MusicOptionRow(Icons.Outlined.Search,
                        Settings.tr("Search", "بحث"),
                        if (query.isNotBlank()) query else "") {
                        showLibraryOptions = false
                        // In-library search lives in Your Library;
                        // from Home it lands there, field open.
                        if (tab == "Home") tab = "Songs"
                        searchOpen = true }
                    if (tab in listOf("Home", "Songs")) MusicOptionRow(
                        if (songFilter == "Favorites")
                            Icons.Outlined.Favorite
                        else Icons.Outlined.FavoriteBorder,
                        Settings.tr("Favorites only", "المفضلة بس"),
                        if (songFilter == "Favorites")
                            Settings.tr("On", "شغّال") else "") {
                        songFilter = if (songFilter == "Favorites")
                            "All" else "Favorites"
                        if (songFilter == "Favorites") tab = "Songs"
                        showLibraryOptions = false }
                    if (tab in listOf("Songs", "Downloads"))
                        MusicOptionRow(
                            if (compactRows) Icons.Outlined.GridView
                            else Icons.Outlined.ViewList,
                            if (compactRows) Settings.tr(
                                "Cover grid", "شبكة الأغلفة")
                            else Settings.tr(
                                "List rows", "قائمة")) {
                            compactRows = !compactRows
                            MusicStore.setDensityCompact(ctx, compactRows)
                            showLibraryOptions = false }
                    MusicOptionRow(Icons.Outlined.Mic,
                        Settings.tr("Recordings & other audio",
                            "التسجيلات وصوت تاني")) {
                        tab = "Recordings"
                        showLibraryOptions = false }
                    MusicOptionRow(Icons.Outlined.Download,
                        Settings.tr("Download from link",
                            "نزّل من رابط")) {
                        showLibraryOptions = false
                        showDownload = true }
                    if (tab in listOf("Songs", "Recordings", "Downloads")) {
                        Spacer(Modifier.height(10.dp))
                        Text(Settings.tr("Sort by", "رتّب حسب"),
                            color = TextMuted, fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold)
                        listOf("Title", "Artist", "Album", "Duration",
                            "Recently played", "Most played")
                            .forEach { opt ->
                            MusicOptionRow(
                                if (sortBy == opt) Icons.Outlined.Check
                                else Icons.Outlined.Tune,
                                sortLabel(opt),
                                if (sortBy == opt) Settings.tr(
                                    "Current", "الحالي") else "") {
                                sortBy = opt
                                showLibraryOptions = false }
                        }
                    }
                }
            }
        }
        // Now-playing banner lives in MusicShell (above the mode
        // bar); tapping it requests "expand" into this screen.
        val sheetSong = playlistTarget ?: cur
        if (showPlaylistSheet && sheetSong != null) {
            ModalBottomSheet(onDismissRequest = { showPlaylistSheet = false },
                containerColor = musicSurfaceHigh(),
                shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)) {
                Column(Modifier.fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(Settings.tr("Add to playlist", "أضف لقائمة"),
                        color = TextMain, fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold)
                    Text(sheetSong.title, color = TextMuted, fontSize = 13.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    remember(showPlaylistSheet, tick) { MusicStore.playlists(ctx) }
                        .keys.sorted().forEach { name ->
                        Row(Modifier.fillMaxWidth().height(54.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(musicSurface())
                            .border(1.dp, musicHairline(),
                                RoundedCornerShape(14.dp))
                            .sebModePress {
                                MusicStore.addToPlaylist(ctx, name, sheetSong.id)
                                status = "Added to $name"
                                showPlaylistSheet = false; tick++ }
                            .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.QueueMusic, null, tint = Amber,
                                modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(name, color = TextMain, fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f))
                            Icon(Icons.Outlined.Add, null, tint = TextMuted,
                                modifier = Modifier.size(19.dp))
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        OutlinedTextField(playlistName, { playlistName = it },
                            singleLine = true, modifier = Modifier.weight(1f),
                            placeholder = { Text("New playlist", color = TextMuted) },
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Amber,
                                unfocusedBorderColor = musicHairline(),
                                focusedTextColor = TextMain,
                                unfocusedTextColor = TextMain,
                                focusedContainerColor = musicSurface(),
                                unfocusedContainerColor = musicSurface()))
                        MusicActionPill(Settings.tr("Add", "أضف"),
                            Icons.Outlined.Add,
                            primary = true) {
                            if (playlistName.isNotBlank()) {
                                MusicStore.addToPlaylist(ctx,
                                    playlistName.trim(), sheetSong.id)
                                status = "Added to ${playlistName.trim()}"
                                playlistName = ""
                                showPlaylistSheet = false; tick++ } }
                    }
                }
            }
        }
        if (showDownload) {
            ModalBottomSheet(onDismissRequest = { showDownload = false },
                containerColor = musicSurfaceHigh(),
                shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)) {
                Column(Modifier.fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(Settings.tr(
                        "Download for offline", "نزّل للاستماع أوفلاين"),
                        color = TextMain,
                        fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text("Paste a direct audio link you own or that's " +
                        "freely licensed. It saves inside SeB and " +
                        "plays offline.",
                        color = TextMuted, fontSize = 13.sp, lineHeight = 18.sp)
                    OutlinedTextField(downloadUrl, { downloadUrl = it },
                        singleLine = true,
                        placeholder = { Text("https://…/song.mp3",
                            color = TextMuted) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Amber,
                            unfocusedBorderColor = musicHairline(),
                            focusedTextColor = TextMain,
                            unfocusedTextColor = TextMain,
                            focusedContainerColor = musicSurface(),
                            unfocusedContainerColor = musicSurface()))
                    if (busy) Row(verticalAlignment = Alignment.CenterVertically) {
                        SebLoading(size = 20.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Downloading…", color = TextMuted, fontSize = 13.sp)
                    }
                    MusicActionPill(Settings.tr("Download", "نزّل"),
                        Icons.Outlined.Download,
                        primary = true, modifier = Modifier.fillMaxWidth()) {
                        if (!downloadUrl.startsWith("http")) {
                            status = Settings.tr(
                                "Paste a direct http audio link first",
                                "الصق رابط صوت مباشر الأول")
                        } else if (!busy) {
                            Achievements.ensureSeeded(ctx)
                            // Sheet stays open while downloading:
                            // closing it first hid the progress
                            // row inside it completely.
                            busy = true; scope.launch {
                                status = withContext(Dispatchers.IO) {
                                    try {
                                        val name = SafePaths.fileName(
                                            Uri.parse(downloadUrl).lastPathSegment
                                                ?.takeIf { it.contains('.') },
                                            "song-${System.currentTimeMillis()}.mp3")
                                        val dir = File(ctx.filesDir, "music_offline")
                                            .apply { mkdirs() }
                                        downloadUrlToFile(downloadUrl.trim(),
                                            SafePaths.child(dir, name, "song.mp3"))
                                        Achievements.recordDownload(ctx,
                                            "musicfile:$name")
                                        "Downloaded offline ✓"
                                    } catch (e: Exception) {
                                        "Download failed — check the direct link" } }
                                busy = false; downloadUrl = ""; tick++
                                if (status.startsWith("Downloaded"))
                                    showDownload = false
                            }
                        } }
                }
            }
        }
        // Create playlist (Your Library pinned row): name only,
        // songs are added later from Now Playing / track info.
        if (showCreatePlaylist) {
            ModalBottomSheet(
                onDismissRequest = { showCreatePlaylist = false },
                containerColor = musicSurfaceHigh(),
                shape = RoundedCornerShape(
                    topStart = 26.dp, topEnd = 26.dp)) {
                Column(Modifier.fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(Settings.tr("Create playlist",
                            "اعمل قائمة جديدة"),
                        color = TextMain, fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(playlistName,
                        { playlistName = it }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(Settings.tr(
                            "Playlist name", "اسم القائمة"),
                            color = TextMuted) },
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Amber,
                            unfocusedBorderColor = musicHairline(),
                            focusedTextColor = TextMain,
                            unfocusedTextColor = TextMain,
                            focusedContainerColor = musicSurface(),
                            unfocusedContainerColor = musicSurface()))
                    MusicActionPill(Settings.tr(
                        "Create", "اعملها"),
                        Icons.Outlined.Add, primary = true,
                        modifier = Modifier.fillMaxWidth()) {
                        val name = playlistName.trim()
                        if (name.isBlank()) {
                            status = Settings.tr(
                                "Give the playlist a name first",
                                "سمّي القائمة الأول")
                        } else if (MusicStore.createPlaylist(
                                ctx, name)) {
                            playlistName = ""
                            showCreatePlaylist = false
                            tick++
                            tab = "Playlists"
                            status = Settings.tr(
                                "Playlist created: $name",
                                "اتعملت القائمة: $name")
                        } else status = Settings.tr(
                            "A playlist with that name already exists",
                            "في قائمة بنفس الاسم أصلًا")
                    }
                }
            }
        }
        if (showMusicTutorial) {
            val steps = remember { listOf(
                CoachStep("Home, Search, Your Library",
                    "Home greets you with what you played last; " +
                    "Search finds your music and free legal " +
                    "sources; Your Library holds everything.", "tabs"),
                CoachStep("Chips, no scrolling",
                    "All, Music and Podcasts on Home; playlists, " +
                    "artists, albums, liked and downloads in " +
                    "Your Library — fixed rows, nothing slides " +
                    "sideways. Long-press a chip for sort and view.",
                    "tabs"),
                CoachStep("Songs vs audio",
                    "Songs stay clean; long-press any song for its info, " +
                    "rating and DNA.", "tabs"),
                CoachStep("Download a song",
                    "The Downloads tab saves a direct audio link into your library.", "tabs"),
                CoachStep("Your song stays with you",
                    "The mini-player above the bottom bar keeps " +
                    "the song with you; tap it for the full " +
                    "player, lyrics and queue.", "tabs")
            ) }
            CoachMarkTour(steps, coachBounds,
                introTitle = "Music",
                introBody = "Your local songs in one clean place — with downloads for offline listening.",
                onStepChanged = { _ -> }) {
                showMusicTutorial = false
                tab = "Home"
                scope.launch { listState.scrollToItem(0) }
                ctx.getSharedPreferences("seb_music", Context.MODE_PRIVATE).edit()
                    .putBoolean("music_tutorial_seen", true).apply()
            }
        }
    }
}

fun fmtTime(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
    else "%d:%02d".format(s / 60, s % 60)
}

/** Albums: equal cover grid; tapping one opens its album page. */
@Composable
fun AlbumsSection(
    songs: List<Song>, openAlbum: String?,
    onOpenAlbum: (String?) -> Unit,
    onPlay: (List<Song>, Int) -> Unit,
    searching: Boolean = false
) {
    val ctx = LocalContext.current
    var favTick by remember { mutableIntStateOf(0) }
    val liked = remember(songs, favTick, MusicStore.likedTick) { MusicStore.liked(ctx) }
    // Album identity is album + artist: same-named albums by
    // different artists never merge (panel 1 F12). The open key
    // carries both, display shows the album name only.
    val albums = remember(songs) {
        songs.groupBy {
            it.album.ifBlank { "Unknown album" } + "\u0001" +
                it.artist.ifBlank { "Unknown artist" } }
            .mapValues { (_, list) ->
                list.sortedBy { it.title.lowercase() } }
            .toList().sortedBy { it.first.lowercase() }
    }
    val open = albums.firstOrNull { it.first == openAlbum }
    if (open != null) {
        val (albumKey, list) = open
        val album = albumKey.substringBefore("\u0001")
        val totalMs = list.sumOf { it.durationMs }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.musicEnter("album:$album")) {
            MusicDetailHeader(
                title = album,
                subtitle = list.firstOrNull()?.artist ?: "",
                meta = (if (list.size == 1)
                        Settings.tr("1 song", "أغنية واحدة")
                    else Settings.tr("${list.size} songs",
                        "${list.size} أغنية")) +
                    if (totalMs > 0) " · ${fmtTime(totalMs)}" else "",
                backLabel = Settings.tr("Albums", "الألبومات"),
                onBack = { onOpenAlbum(null) },
                onPlay = if (list.isEmpty()) null else ({
                    MusicPlayer.shuffle = false; onPlay(list, 0) }),
                onShuffle = if (list.isEmpty()) null else ({
                    MusicPlayer.shuffle = true
                    onPlay(list, list.indices.random()) }),
            ) {
                SongArtwork(list.firstOrNull(),
                    Modifier.fillMaxSize(), album)
            }
            list.forEachIndexed { i, song ->
                Box(Modifier.musicEnter("albumRow:$album:${song.id}", i)) {
                    SongRow(song, compact = false, liked = song.id in liked,
                        leading = "${i + 1}",
                        onPlay = { onPlay(list, i) },
                        onQueue = { MusicPlayer.enqueueNext(song) },
                        onFavorite = {
                            MusicStore.toggleLiked(ctx, song.id); favTick++ })
                }
            }
        }
        return
    }
    // Clean list rows (code141), no 2-col cover grid.
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (albums.isEmpty())
            Text(if (searching) Settings.tr(
                    "No albums match your search.",
                    "مفيش ألبومات مطابقة لبحثك.")
                else Settings.tr(
                    "No albums yet — songs on your device will group here.",
                    "لسه مفيش ألبومات — أغاني جهازك هتتجمع هنا."),
                color = TextMuted, fontSize = 13.sp)
        albums.forEach { (albumKey, list) ->
            val album = albumKey.substringBefore("\u0001")
            androidx.compose.runtime.key(albumKey) {
                MusicListRow(album,
                    (list.firstOrNull()?.artist ?: "") + " · " +
                        if (list.size == 1) Settings.tr("1 song", "أغنية واحدة")
                        else Settings.tr("${list.size} songs", "${list.size} أغنية"),
                    onClick = { onOpenAlbum(albumKey) }) {
                    SongArtwork(list.firstOrNull(),
                        Modifier.fillMaxSize(), album)
                }
            }
        }
    }
}

data class RecommendedPlaylist(val name: String, val desc: String, val tracks: List<Song>)
fun recommendedPlaylists(): List<RecommendedPlaylist> {
    fun stream(id: Long, title: String, artist: String, url: String) =
        Song(id, title, artist, "Recommended", 0, Uri.parse(url), "song")
    return listOf(
        RecommendedPlaylist("Groove Salad", "Calm ambient radio for studying", listOf(
            stream(-9001, "Groove Salad", "SomaFM", "https://ice1.somafm.com/groovesalad-128-mp3"),
            stream(-9002, "Drone Zone", "SomaFM", "https://ice1.somafm.com/dronezone-128-mp3"),
            stream(-9003, "Lush", "SomaFM", "https://ice1.somafm.com/lush-128-mp3"),
            stream(-9004, "Fluid", "SomaFM", "https://ice1.somafm.com/fluid-128-mp3"),
            stream(-9005, "Groove Salad Classic", "SomaFM", "https://ice1.somafm.com/gsclassic-128-mp3"),
            stream(-9006, "Deep Space One", "SomaFM", "https://ice1.somafm.com/deepspaceone-128-mp3"),
            stream(-9007, "Mission Control", "SomaFM", "https://ice1.somafm.com/missioncontrol-128-mp3"),
            stream(-9008, "Sonic Universe", "SomaFM", "https://ice1.somafm.com/sonicuniverse-128-mp3"),
            stream(-9009, "Digitalis", "SomaFM", "https://ice1.somafm.com/digitalis-128-mp3"),
            stream(-9010, "ThistleRadio", "SomaFM", "https://ice1.somafm.com/thistle-128-mp3"))),
        RecommendedPlaylist("Secret Agent", "Mellow, cinematic radio", listOf(
            stream(-9011, "Secret Agent", "SomaFM", "https://ice1.somafm.com/secretagent-128-mp3"),
            stream(-9012, "Illinois Street Lounge", "SomaFM", "https://ice1.somafm.com/illstreet-128-mp3"),
            stream(-9013, "Seven Inch Soul", "SomaFM", "https://ice1.somafm.com/7soul-128-mp3"),
            stream(-9014, "Boot Liquor", "SomaFM", "https://ice1.somafm.com/bootliquor-128-mp3"),
            stream(-9015, "Suburbs of Goa", "SomaFM", "https://ice1.somafm.com/suburbsofgoa-128-mp3"),
            stream(-9016, "Folk Forward", "SomaFM", "https://ice1.somafm.com/folkfwd-128-mp3"),
            stream(-9017, "Left Coast 70s", "SomaFM", "https://ice1.somafm.com/seventies-128-mp3"),
            stream(-9018, "Lush", "SomaFM", "https://ice1.somafm.com/lush-128-mp3"),
            stream(-9019, "Groove Salad", "SomaFM", "https://ice1.somafm.com/groovesalad-128-mp3"),
            stream(-9020, "Secret Agent", "SomaFM", "https://ice1.somafm.com/secretagent-128-mp3"))),
        RecommendedPlaylist("Indie Pop Rocks", "Upbeat radio to wake up", listOf(
            stream(-9021, "Indie Pop Rocks", "SomaFM", "https://ice1.somafm.com/indiepop-128-mp3"),
            stream(-9022, "PopTron", "SomaFM", "https://ice1.somafm.com/poptron-128-mp3"),
            stream(-9023, "Left Coast 70s", "SomaFM", "https://ice1.somafm.com/seventies-128-mp3"),
            stream(-9024, "Metal Detector", "SomaFM", "https://ice1.somafm.com/metal-128-mp3"),
            stream(-9025, "BAGeL Radio", "SomaFM", "https://ice1.somafm.com/bagel-128-mp3"),
            stream(-9026, "The Trip", "SomaFM", "https://ice1.somafm.com/thetrip-128-mp3"),
            stream(-9027, "Dub Step Beyond", "SomaFM", "https://ice1.somafm.com/dubstep-128-mp3"),
            stream(-9028, "DEF CON Radio", "SomaFM", "https://ice1.somafm.com/defcon-128-mp3"),
            stream(-9029, "Cliqhop IDM", "SomaFM", "https://ice1.somafm.com/cliqhop-128-mp3"),
            stream(-9030, "Space Station Soma", "SomaFM", "https://ice1.somafm.com/spacestation-128-mp3"))),
        RecommendedPlaylist("Podcast Starter", "Arabic & world podcasts, free", emptyList())
    )
}


/** Discover: legal 30-second previews (iTunes Search API, key-free).
 *  Full songs play from device files; previews are labelled clearly. */
@Composable
fun DiscoverSection(localSongs: List<Song>, onPlay: (List<Song>, Int) -> Unit) {
    val ctx = LocalContext.current
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<ArtistTrack>>(emptyList()) }
    var fullResults by remember { mutableStateOf<List<Song>>(emptyList()) }
    var youtubeQuery by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var searchGen by remember { mutableIntStateOf(0) }
    var dlStatus by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun search(q: String) {
        if (q.isBlank()) return
        if (!Offline.isOnline(ctx)) {
            // Local library is unaffected; only Discover pauses.
            loading = false; searched = true
            dlStatus = "You are offline — Discover needs internet. " +
                "Your songs on this phone still play; reconnect " +
                "and tap Search to retry."
            return
        }
        val gen = ++searchGen
        loading = true; searched = true
        scope.launch {
            val found = withContext(Dispatchers.IO) {
                runCatching {
                    val enc = java.net.URLEncoder.encode(q, "UTF-8")
                    val body = netText("https://itunes.apple.com/search?term=$enc" +
                        "&media=music&entity=song&limit=12")
                    val arr = JSONObject(body).optJSONArray("results")
                    val out = mutableListOf<ArtistTrack>()
                    if (arr != null) for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val prev = o.optString("previewUrl")
                        if (prev.isBlank()) continue
                        out += ArtistTrack(o.optString("trackName"),
                            o.optString("artistName"), o.optString("collectionName"),
                            prev, o.optString("artworkUrl100")
                                .replace("100x100", "600x600"))
                    }
                    out.take(12)
                }.getOrDefault(emptyList())
            }
            if (gen == searchGen) { results = found; loading = false }
            val full = runCatching {
                coroutineScope {
                    val a = async(Dispatchers.IO) { FullSources.searchAudius(q) }
                    val b = async(Dispatchers.IO) { FullSources.searchArchive(q) }
                    a.await() + b.await()
                }
            }.getOrDefault(emptyList())
            if (gen == searchGen) {
                results = found; fullResults = full; loading = false
            }
        }
    }
    LaunchedEffect(Unit) { if (!searched) search("top hits 2026") }
    SectionHeader("Discover", "Full songs first — previews labelled")
    Text("Full songs: your device, Audius, Internet Archive and " +
        "YouTube's official player. Tap download on a Full row to save " +
        "it offline. iTunes results are 30s previews (no download).",
        color = TextMuted, fontSize = 12.5.sp, lineHeight = 17.sp)
    if (dlStatus.isNotBlank()) Text(dlStatus, color = TextMain,
        fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(10.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(value = query, onValueChange = { query = it },
            placeholder = { Text("Search songs & artists", color = TextMuted) },
            singleLine = true, modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(999.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = TextMain, unfocusedTextColor = TextMain,
                focusedBorderColor = Amber,
                unfocusedBorderColor = Color.Transparent,
                focusedContainerColor = musicSurface(),
                unfocusedContainerColor = musicSurface()))
        Spacer(Modifier.width(9.dp))
        MusicActionPill("Search", Icons.Outlined.Search, primary = true) {
            if (!loading) search(query) }
    }
    if (loading) { Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            SebLoading(size = 22.dp)
            Spacer(Modifier.width(10.dp))
            Text("Searching full songs & previews…", color = TextMuted,
                fontSize = 13.sp) } }
    fun localFor(tr: ArtistTrack) = matchLocalSong(localSongs, tr.title, tr.artist)
    if (searched && query.isNotBlank()) {
        Row(Modifier.fillMaxWidth().musicCard(16)
            .clickable { youtubeQuery = query }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.PlayCircle, null, tint = Amber,
                modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Play full on YouTube", color = TextMain,
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text("Official video inside SeB · play only, no download · $query",
                    color = TextMuted, fontSize = 12.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            SebPill("Full · play only",
                containerColor = musicSurfaceHigh(), contentColor = Amber,
                borderColor = musicHairline(), fontSize = 12.sp,
                minHeight = 28.dp)
        }
        Spacer(Modifier.height(6.dp))
    }
    fullResults.forEachIndexed { index, song ->
        Row(Modifier.fillMaxWidth().height(68.dp)
            .musicEnter("discoverFull:${song.id}", index)
            .clip(RoundedCornerShape(14.dp))
            .clickable { onPlay(fullResults, index) }
            .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            CoverArt(song.artworkUrl, song.title,
                Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(song.title, color = TextMain, fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(song.artist + " · full · " + fmtTime(song.durationMs),
                    color = TextMuted, fontSize = 12.5.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            DownloadSongButton(song) { dlStatus = it }
            Icon(Icons.Outlined.PlayArrow, "Play", tint = Amber)
        }
    }
    youtubeQuery?.let { q ->
        YouTubeEmbedDialog(q) { youtubeQuery = null }
    }
    val shownResults = results.take(12)
    shownResults.forEachIndexed { index, tr ->
        val local = localFor(tr)
        Row(Modifier.fillMaxWidth().height(68.dp)
            .musicEnter("discoverPrev:${tr.title}", index)
            .clip(RoundedCornerShape(14.dp))
            .clickable {
                scope.launch {
                    onPlay(FullSources.resolveQueue(shownResults, localSongs),
                        index)
                }
            }.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            CoverArt(tr.artwork, tr.title,
                Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(tr.title, color = TextMain, fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Text(tr.artist + if (local != null)
                        " · full on device · " + fmtTime(local.durationMs)
                     else " · 30s preview",
                    color = TextMuted, fontSize = 12.5.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            DownloadSongButton(local ?: Song(
                -(tr.preview.hashCode().toLong()), tr.title, tr.artist,
                tr.album, 30_000, Uri.parse(tr.preview), "preview",
                artworkUrl = tr.artwork)) { dlStatus = it }
            Icon(Icons.Outlined.PlayArrow, "Play", tint = Amber)
        }
    }
    if (searched && !loading && results.isEmpty() && fullResults.isEmpty())
        Text(if (Offline.isOnline(ctx))
            "No previews found — try another search."
            else "Offline — no Discover results yet. Your local " +
                "songs still play; reconnect and tap Search.",
            color = TextMuted, fontSize = 13.sp, lineHeight = 18.sp)
}

data class ArtistTrack(val title: String, val artist: String, val album: String,
                       val preview: String, val artwork: String) {
    /** Alias used by the music catalogue / DNA screens. */
    val coverUrl: String get() = artwork
}

suspend fun fetchArtistTop10(artist: String): List<ArtistTrack> =
    withContext(Dispatchers.IO) {
        runCatching {
            val search = JSONObject(netText(
                "https://api.deezer.com/search/artist?q=" + enc2(artist) + "&limit=1"))
            val id = search.optJSONArray("data")?.optJSONObject(0)?.optLong("id")
                ?: return@runCatching emptyList()
            val top = JSONObject(netText("https://api.deezer.com/artist/$id/top?limit=10"))
            val data = top.optJSONArray("data") ?: return@runCatching emptyList()
            (0 until data.length()).mapNotNull { i ->
                val t = data.optJSONObject(i) ?: return@mapNotNull null
                val preview = t.optString("preview")
                if (preview.isBlank()) null else ArtistTrack(
                    t.optString("title"), t.optJSONObject("artist")?.optString("name") ?: artist,
                    t.optJSONObject("album")?.optString("title") ?: "",
                    preview,
                    (t.optJSONObject("album")?.optString("cover_xl")?.ifBlank {
                        t.optJSONObject("album")?.optString("cover_medium") } ?: ""))
            }
        }.getOrDefault(emptyList())
    }


/** Approved curated playlists — 10 songs each (Shehab approved the
 *  names/taste first). Playback: full local file when matched on the
 *  device, otherwise the legal 30-second Deezer preview with artwork. */
val CuratedPlaylists = listOf(
    "Late Night Focus" to listOf(
        "Memories" to "Conan Gray", "Call Out My Name" to "The Weeknd",
        "I Wanna Be Yours" to "Arctic Monkeys", "Apocalypse" to "Cigarettes After Sex",
        "Sweater Weather" to "The Neighbourhood", "Sunsetz" to "Cigarettes After Sex",
        "Heather" to "Conan Gray", "Die For You" to "The Weeknd",
        "505" to "Arctic Monkeys", "Another Love" to "Tom Odell"),
    "Energy" to listOf(
        "God's Plan" to "Drake", "Without Me" to "Eminem",
        "Blinding Lights" to "The Weeknd", "Levitating" to "Dua Lipa",
        "Lose Yourself" to "Eminem", "SICKO MODE" to "Travis Scott",
        "As It Was" to "Harry Styles", "Stay" to "The Kid LAROI",
        "Industry Baby" to "Lil Nas X", "Uptown Funk" to "Mark Ronson"),
    "Chill & Cinema" to listOf(
        "Time" to "Hans Zimmer", "Cornfield Chase" to "Hans Zimmer",
        "Nuvole Bianche" to "Ludovico Einaudi", "River Flows in You" to "Yiruma",
        "Nassam Alayna El Hawa" to "Fairuz", "Yellow" to "Coldplay",
        "Experience" to "Ludovico Einaudi", "Comptine d'un autre été" to "Yann Tiersen",
        "Interstellar Main Theme" to "Hans Zimmer", "The Scientist" to "Coldplay")
)

/** Preview URLs cached on-device: once a track resolves it never
 *  shows "preview unavailable" again because of a flaky source. */
object PreviewCache {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences(
        "seb_preview_cache", Context.MODE_PRIVATE)
    fun get(ctx: Context, title: String, artist: String): ArtistTrack? =
        runCatching {
            val raw = prefs(ctx).getString(
                (artist + "|" + title).lowercase(), null) ?: return null
            val o = JSONObject(raw)
            ArtistTrack(o.optString("t", title), o.optString("a", artist),
                o.optString("al"), o.optString("p"), o.optString("art"))
                .takeIf { it.preview.isNotBlank() }
        }.getOrNull()
    fun put(ctx: Context, wantTitle: String, wantArtist: String,
            t: ArtistTrack) {
        if (t.preview.isBlank()) return
        runCatching { prefs(ctx).edit().putString(
            (wantArtist + "|" + wantTitle).lowercase(),
            JSONObject().put("t", t.title).put("a", t.artist)
                .put("al", t.album).put("p", t.preview)
                .put("art", t.artwork).toString()).apply() }
    }
}

suspend fun fetchTrackPreview(title: String, artist: String,
                              ctx: Context? = null): ArtistTrack? =
    withContext(Dispatchers.IO) {
        ctx?.let { PreviewCache.get(it, title, artist) }?.let { return@withContext it }
        // Deezer first, iTunes fallback: Deezer rate-limits/403s some
        // networks (all 30 curated tracks verified on iTunes), so a
        // single source left whole playlists "preview unavailable".
        val deezer = runCatching {
            val q = enc2("$artist $title")
            val data = JSONObject(netText(
                "https://api.deezer.com/search?q=$q&limit=5",
                connectMs = 4000, readMs = 6000))
                .optJSONArray("data") ?: return@runCatching null
            for (i in 0 until data.length()) {
                val t = data.optJSONObject(i) ?: continue
                val preview = t.optString("preview")
                if (preview.isBlank()) continue
                val gotTitle = t.optString("title")
                val gotArtist = t.optJSONObject("artist")?.optString("name") ?: artist
                if (!looseTitleArtist(title, artist, gotTitle, gotArtist)) continue
                return@runCatching ArtistTrack(gotTitle, gotArtist,
                    t.optJSONObject("album")?.optString("title") ?: "",
                    preview, (t.optJSONObject("album")?.optString("cover_xl")?.ifBlank {
                        t.optJSONObject("album")?.optString("cover_medium") } ?: ""))
            }
            null
        }.getOrNull()
        val hit = deezer ?: runCatching {
            val q = enc2("$artist $title")
            val data = JSONObject(netText(
                "https://itunes.apple.com/search?term=$q" +
                    "&media=music&entity=song&limit=5",
                connectMs = 4000, readMs = 6000))
                .optJSONArray("results") ?: return@runCatching null
            for (i in 0 until data.length()) {
                val t = data.optJSONObject(i) ?: continue
                val preview = t.optString("previewUrl")
                if (preview.isBlank()) continue
                val gotTitle = t.optString("trackName")
                val gotArtist = t.optString("artistName").ifBlank { artist }
                if (!looseTitleArtist(title, artist, gotTitle, gotArtist)) continue
                return@runCatching ArtistTrack(gotTitle, gotArtist,
                    t.optString("collectionName"), preview,
                    t.optString("artworkUrl100")
                        .replace("100x100", "600x600"))
            }
            null
        }.getOrNull()
        if (hit != null && ctx != null)
            PreviewCache.put(ctx, title, artist, hit)
        hit
    }

@Composable
fun CuratedPlaylistsSection(localSongs: List<Song>, onPlay: (List<Song>, Int) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf<String?>(null) }
    var tracks by remember { mutableStateOf<List<ArtistTrack>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var loadGen by remember { mutableIntStateOf(0) }
    var dlStatus by remember { mutableStateOf("") }
    // Full availability per playlist: device + Audius + Archive.
    // Cached counts show instantly; background refresh is bounded
    // (max 4 parallel, 6s/source, 45s overall) and a failure settles
    // the card to honest "N songs" — never stuck on "checking full…"
    // (v2.5.2 resolved 30 tracks sequentially with no overall cap).
    val prefs = remember {
        ctx.getSharedPreferences("curated_full", Context.MODE_PRIVATE) }
    var fullCounts by remember { mutableStateOf<Map<String, Int>>(
        CuratedPlaylists.mapNotNull { (name, _) ->
            prefs.getInt(name, -1).takeIf { it >= 0 }?.let { name to it }
        }.toMap()) }
    var countsSettled by remember {
        mutableStateOf(fullCounts.keys.toSet()) }
    LaunchedEffect(localSongs.size) {
        if (!Offline.isOnline(ctx)) {
            // Cached counts (if any) already show; settle instantly
            // offline instead of burning 12s on dead network checks.
            countsSettled = CuratedPlaylists.map { it.first }.toSet()
            return@LaunchedEffect
        }
        val gate = kotlinx.coroutines.sync.Semaphore(10)
        CuratedPlaylists.forEach { (name, songs) ->
            launch(Dispatchers.IO) {
                // Hard 12s settle: tracks not confirmed full by the
                // deadline count as previews (honest undercount),
                // never an endless "checking full…".
                val flags = java.util.concurrent.ConcurrentHashMap<Int, Boolean>()
                withTimeoutOrNull(12_000) {
                    coroutineScope {
                        songs.mapIndexed { idx, (t, a) ->
                            async {
                                gate.withPermit {
                                    val local = matchLocalSong(localSongs, t, a) != null
                                    val full = local || coroutineScope {
                                        val au = async { FullSources.audiusExact(t, a) }
                                        val ar = async { FullSources.archiveExact(t, a) }
                                        au.await() != null || ar.await() != null
                                    }
                                    flags[idx] = full
                                }
                            }
                        }.awaitAll()
                    }
                }
                val resolved = songs.indices.map { flags[it] ?: false }
                withContext(Dispatchers.Main) {
                    run {
                        val count = resolved.count { it }
                        fullCounts = fullCounts + (name to count)
                        prefs.edit().putInt(name, count).apply()
                    }
                    countsSettled = countsSettled + name
                }
            }
        }
    }
    val trackCache = remember { mutableMapOf<String, List<ArtistTrack>>() }
    // Playlist opens INSTANTLY with its track list; previews stream
    // in per-track in the background. Retry re-fetches only tracks
    // still missing a preview; one failure never blocks the list.
    fun load(name: String, songs: List<Pair<String, String>>, force: Boolean = false) {
        val gen = ++loadGen
        val cached = trackCache[name]
        val initial = songs.mapIndexed { i, (t, a) ->
            cached?.getOrNull(i)?.takeIf { it.preview.isNotBlank() }
                ?: ArtistTrack(t, a, "", "", "")
        }
        tracks = initial
        val missing = initial.indices.filter { initial[it].preview.isBlank() &&
            matchLocalSong(localSongs, initial[it].title, initial[it].artist) == null }
        if (missing.isEmpty()) { busy = false; loadFailed = false; return }
        if (!Offline.isOnline(ctx)) {
            // Track list stays visible; Retry row explains offline.
            busy = false; loadFailed = true; return
        }
        busy = true; loadFailed = false
        scope.launch {
            val gate = kotlinx.coroutines.sync.Semaphore(4)
            coroutineScope {
                missing.map { i ->
                    async(Dispatchers.IO) {
                        val fetched = gate.withPermit {
                            withTimeoutOrNull(8_000) {
                                fetchTrackPreview(songs[i].first, songs[i].second, ctx)
                            }
                        }
                        if (fetched != null) withContext(Dispatchers.Main) {
                            if (gen == loadGen && open == name) {
                                tracks = tracks.toMutableList()
                                    .also { if (i < it.size) it[i] = fetched }
                            }
                        }
                    }
                }.awaitAll()
            }
            if (gen != loadGen || open != name) return@launch
            busy = false
            if (tracks.any { it.preview.isNotBlank() }) trackCache[name] = tracks
            loadFailed = tracks.none { it.preview.isNotBlank() } &&
                tracks.none { matchLocalSong(localSongs, it.title, it.artist) != null }
        }
    }
    if (open == null) {
    SectionHeader("For you", "Curated mixes · full on device first")
    Spacer(Modifier.height(4.dp))
    CuratedPlaylists.chunked(3).forEachIndexed { rowIdx, row ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEachIndexed { colIdx, (name, songs) ->
                val fullCount = fullCounts[name]
                MusicTile(name, when {
                        fullCount != null -> "$fullCount full · " +
                            "${songs.size - fullCount} previews"
                        name in countsSettled -> "${songs.size} songs"
                        else -> "${songs.size} songs · checking…"
                    }, if (open == name) "Tap to close" else null,
                    modifier = Modifier.weight(1f), bare = true,
                    enterKey = "curatedTile:$name",
                    enterIndex = rowIdx * 3 + colIdx,
                    onClick = {
                        if (open == name) {
                            open = null; tracks = emptyList()
                            loadGen++; busy = false
                        } else {
                            open = name; tracks = emptyList()
                            load(name, songs)
                        }
                    }) {
                    val coverRes = when (name) {
                        "Late Night Focus" -> R.drawable.playlist_late_night
                        "Energy" -> R.drawable.playlist_energy
                        else -> R.drawable.playlist_chill_cinema
                    }
                    Image(painterResource(coverRes), contentDescription = name,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop)
                }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
    }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { open = null; tracks = emptyList()
                loadGen++; busy = false }) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back", tint = Amber)
            }
            Column(Modifier.weight(1f)) {
                Text(open ?: "", color = TextMain, fontSize = 22.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Text("${tracks.size} songs · full on device first",
                    color = TextMuted, fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
    if (dlStatus.isNotBlank()) Text(dlStatus, color = TextMain,
        fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
    if (busy) Row(verticalAlignment = Alignment.CenterVertically) {
        SebLoading(size = 20.dp)
        Spacer(Modifier.width(8.dp))
        Text("Loading previews…", color = TextMuted, fontSize = 13.sp)
    }
    val openName = open
    if (openName != null && !busy && loadFailed) {
        Row(Modifier.fillMaxWidth().musicCard(16)
            .padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (Offline.isOnline(ctx))
                "Previews could not load — check connection. " +
                    "The track list is still here."
                else "You are offline — previews need internet. " +
                    "The track list is still here, and songs on " +
                    "your device still play. Reconnect, then Retry.",
                color = TextMuted, fontSize = 13.sp, modifier = Modifier.weight(1f))
            MusicChip("Retry", selected = false) {
                CuratedPlaylists.firstOrNull { it.first == openName }
                    ?.let { load(it.first, it.second, force = true) } }
        }
    }
    if (open != null && tracks.isNotEmpty()) {
        tracks.forEachIndexed { i, t ->
            Row(Modifier.fillMaxWidth().height(64.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable {
                    val playable = tracks.filter { it.preview.isNotBlank() ||
                        matchLocalSong(localSongs, it.title, it.artist) != null }
                    val idx = playable.indexOf(t)
                    if (idx < 0) {
                        dlStatus = if (busy) "Preview still loading — " +
                            "give it a second."
                        else "Preview unavailable — " +
                            "or tap Retry above."
                        if (!busy) CuratedPlaylists.firstOrNull { it.first == open }
                            ?.let { load(it.first, it.second, force = true) }
                    } else scope.launch {
                        onPlay(FullSources.resolveQueue(playable, localSongs), idx)
                    }
                }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                CoverArt(t.artwork, t.title, Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("${i + 1}. ${t.title}", color = TextMain, fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val local = matchLocalSong(localSongs, t.title, t.artist)
                    Text(t.artist + when {
                            local != null -> " · full · " + fmtTime(local.durationMs)
                            t.preview.isNotBlank() ->
                                " · 30s preview"
                            busy -> " · loading preview…"
                            else -> " · preview unavailable"
                        },
                        color = TextMuted, fontSize = 12.5.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (matchLocalSong(localSongs, t.title, t.artist) != null) {
                    IconButton(onClick = {
                        dlStatus = "Already on your device — plays offline ✓"
                    }) {
                        Icon(Icons.Outlined.Download, "On device", tint = Amber)
                    }
                } else FullSongButton(t.title, t.artist)
                Icon(Icons.Outlined.PlayArrow, "Play", tint = Amber)
            }
        }
    }
}

@Composable
fun ArtistPlaylists(localSongs: List<Song>, onPlay: (List<Song>, Int) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf<String?>(null) }
    var tracks by remember { mutableStateOf<List<ArtistTrack>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var dlStatus by remember { mutableStateOf("") }
    SectionHeader("Artist essentials", "Top 10 · full on device first")
    Spacer(Modifier.height(4.dp))
    listOf("Abyusif", "Ziad Zaza", "TUL8TE").chunked(2)
        .forEachIndexed { rowIdx, row ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEachIndexed { colIdx, artist ->
                MusicTile(artist, "Top 10",
                    if (open == artist) "Tap to close" else null,
                    modifier = Modifier.weight(1f), bare = true,
                    enterKey = "essentialTile:$artist",
                    enterIndex = rowIdx * 2 + colIdx,
                    onClick = {
                        if (open == artist) { open = null; tracks = emptyList() }
                        else {
                            open = artist; tracks = emptyList()
                            if (!Offline.isOnline(ctx)) {
                                busy = false
                                dlStatus = "You are offline — top tracks " +
                                    "need internet. Songs by $artist on " +
                                    "your device still play from Songs; " +
                                    "reconnect and tap again to retry."
                            } else {
                                busy = true; dlStatus = ""
                                scope.launch {
                                    tracks = fetchArtistTop10(artist)
                                    busy = false
                                    if (tracks.isEmpty()) dlStatus =
                                        "Top tracks could not load — " +
                                            "check connection and tap " +
                                            "the artist again."
                                }
                            }
                        }
                    }) {
                    ArtistArtwork(artist, localSongs.filter {
                        it.artist.contains(artist.substringBefore(" "), true) },
                        Modifier.fillMaxSize())
                }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
    }
    if (dlStatus.isNotBlank()) Text(dlStatus, color = TextMain,
        fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
    if (busy) Row(verticalAlignment = Alignment.CenterVertically) {
        SebLoading(size = 20.dp)
        Spacer(Modifier.width(8.dp))
        Text("Loading top tracks…", color = TextMuted, fontSize = 13.sp)
    }
    if (open != null && tracks.isNotEmpty()) {
        tracks.forEachIndexed { i, t ->
            Row(Modifier.fillMaxWidth().height(64.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable {
                    // Device full -> Audius full -> labelled preview.
                    scope.launch {
                        onPlay(FullSources.resolveQueue(tracks, localSongs), i)
                    }
                }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                CoverArt(t.artwork, t.title, Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("${i + 1}. ${t.title}", color = TextMain, fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val local = matchLocalSong(localSongs, t.title, t.artist)
                    Text(t.album + if (local != null)
                            " · full · " + fmtTime(local.durationMs)
                        else " · 30s preview",
                        color = TextMuted, fontSize = 12.5.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (matchLocalSong(localSongs, t.title, t.artist) != null) {
                    IconButton(onClick = {
                        dlStatus = "Already on your device — plays offline ✓"
                    }) {
                        Icon(Icons.Outlined.Download, "On device", tint = Amber)
                    }
                } else FullSongButton(t.title, t.artist)
                Icon(Icons.Outlined.PlayArrow, "Play", tint = Amber)
            }
        }
    }
}

@Composable
fun PlaylistLinkImport(songs: List<Song>, onPlay: (List<Song>, Int) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var missing by remember { mutableStateOf<List<String>>(emptyList()) }
    var matched by remember { mutableStateOf<List<Song>>(emptyList()) }
    Column(Modifier.fillMaxWidth().musicCard(20)
        .musicEnter("playlistImport").padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(Settings.tr("Import a playlist link",
            "استورد قائمة من رابط"), color = TextMain, fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold)
        Text("Paste a public playlist link. SeB matches tracks with songs " +
            "already on your device — nothing is downloaded from the source.",
            color = TextMuted, fontSize = 12.5.sp, lineHeight = 17.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(link, { link = it }, singleLine = true,
                modifier = Modifier.weight(1f),
                placeholder = { Text("open.spotify.com/playlist/…", color = TextMuted) },
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Amber,
                    unfocusedBorderColor = musicHairline(),
                    focusedTextColor = TextMain, unfocusedTextColor = TextMain,
                    focusedContainerColor = musicSurfaceHigh(),
                    unfocusedContainerColor = musicSurfaceHigh()))
            Spacer(Modifier.width(9.dp))
            MusicActionPill("Import", Icons.Outlined.Download,
                primary = true) {
                if (!Offline.isOnline(ctx)) {
                    status = "You are offline — reading that " +
                        "playlist needs internet. Your local songs " +
                        "and playlists still work; reconnect and retry."
                    return@MusicActionPill
                }
                status = "Reading playlist…"; missing = emptyList(); matched = emptyList()
                scope.launch {
                    val result = withContext(Dispatchers.IO) { runCatching {
                        val id = Regex("playlist/([A-Za-z0-9]+)").find(link)
                            ?.groupValues?.get(1) ?: throw Exception("bad link")
                        val html = netText(
                            "https://open.spotify.com/embed/playlist/$id",
                            connectMs = 6000, readMs = 10000, userAgent = "Mozilla/5.0")
                        val json = Regex("""<script id="__NEXT_DATA__" type="application/json">(.*?)</script>""",
                            RegexOption.DOT_MATCHES_ALL).find(html)?.groupValues?.get(1)
                            ?: throw Exception("no data")
                        val tracks = mutableListOf<Pair<String, String>>()
                        fun walk(o: Any?) {
                            when (o) {
                                is JSONObject -> {
                                    val title = o.optString("title")
                                    val subtitle = o.optString("subtitle")
                                    if (title.isNotBlank() && subtitle.isNotBlank() &&
                                        o.has("uri") && o.optString("uri").contains("track"))
                                        tracks += title to subtitle
                                    o.keys().forEach { walk(o.opt(it)) }
                                }
                                is JSONArray -> for (i in 0 until o.length()) walk(o.opt(i))
                            }
                        }
                        walk(JSONObject(json))
                        tracks.distinct()
                    }.getOrDefault(emptyList()) }
                    if (result.isEmpty()) {
                        status = "Could not read that playlist — make sure it is public."
                    } else {
                        fun norm(x: String) = x.lowercase()
                            .replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
                        val found = mutableListOf<Song>(); val miss = mutableListOf<String>()
                        result.forEach { (title, artist) ->
                            val hit = matchLocalSong(songs, title, artist)
                            if (hit != null) found += hit else miss += "$title — $artist"
                        }
                        matched = found.distinctBy { it.id }; missing = miss.distinct()
                        matched.forEach { MusicStore.addToPlaylist(ctx, "Imported playlist", it.id) }
                        status = "Matched ${matched.size} of ${result.size} tracks on your device" +
                            if (matched.isNotEmpty()) " · saved as “Imported playlist”" else ""
                    }
                }
            }
        }
        if (status.isNotBlank()) Text(status, color = TextMain,
            fontSize = 13.sp)
        if (matched.isNotEmpty()) MusicActionPill(
            "Play matched (${matched.size})", Icons.Outlined.PlayArrow,
            primary = true, modifier = Modifier.fillMaxWidth()) {
            onPlay(matched, 0) }
        if (missing.isNotEmpty()) {
            Text("Not on your device (${missing.size}) — add them from legal " +
                "sources you own, then import again:", color = TextMuted, fontSize = 12.sp)
            missing.take(20).forEach {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.MusicNote, null, tint = TextMuted,
                        modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(it, color = TextMuted, fontSize = 12.5.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Playlists: user playlist tiles first (reference grid language),
 *  opened playlist is a real detail replacing the grid; smart
 *  mixes, stats and playlist-link import live below, never above the
 *  user's own playlists or between a tile and its songs. */
@Composable
fun PlaylistsSection(
    songs: List<Song>, openPlaylist: String?,
    onOpenPlaylist: (String?) -> Unit,
    onPlay: (List<Song>, Int, String) -> Unit = { _, _, _ -> },
    query: String = "",
) {
    val ctx = LocalContext.current
    val playlists = remember(songs, MusicStore.playlistsTick) {
        MusicStore.playlists(ctx) }
    var favTick by remember { mutableIntStateOf(0) }
    val liked = remember(songs, favTick, MusicStore.likedTick) {
        MusicStore.liked(ctx) }
    // Smart playlists: built from local songs only, never streamed.
    val local = remember(songs) { songs.filter { it.kind == "song" } }
    val smart = remember(songs) {
        val counts = MusicStore.playCounts(ctx)
        val most = local.filter { (counts[it.id] ?: 0) > 0 }
            .sortedByDescending { counts[it.id] ?: 0 }.take(25)
        val recent = MusicStore.recent(ctx)
            .mapNotNull { id -> local.firstOrNull { it.id == id } }
            .distinctBy { it.id }.take(25)
        val lateNight = CuratedPlaylists
            .firstOrNull { it.first == "Late Night Focus" }?.second
            ?.mapNotNull { (title, artist) ->
                matchLocalSong(local, title, artist) }
            ?.distinctBy { it.id } ?: emptyList()
        listOf(
            Triple("Most played", "Your heavy rotation", most),
            Triple("Recently played", "Pick up where you left off", recent),
            Triple("Late Night Focus", "Calm picks on your device",
                lateNight)
        ).filter { it.third.isNotEmpty() }
    }
    // Search filters playlist NAMES too, not only their songs.
    val q = query.trim()
    fun nameMatches(name: String, picks: List<Song>) =
        q.isBlank() || name.contains(q, true) ||
            picks.any { it.title.contains(q, true) ||
                it.artist.contains(q, true) }
    val userPlaylists = playlists.entries
        .sortedBy { it.key.lowercase() }
        .map { (name, ids) -> name to ids.mapNotNull { id ->
            songs.firstOrNull { it.id == id } } }
        .filter { (name, picks) -> nameMatches(name, picks) }
    val smartShown = smart.filter { (name, _, picks) ->
        nameMatches(name, picks) }

    // Opened playlist: detail replaces the grid, rows directly
    // under its header (panel 1 F2).
    val openPicks = openPlaylist?.let { name ->
        (playlists[name] ?: emptyList()).mapNotNull { id ->
            songs.firstOrNull { it.id == id } } }
    if (openPlaylist != null && openPicks != null) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.musicEnter("playlist:$openPlaylist")) {
            MusicDetailHeader(
                title = openPlaylist,
                subtitle = "",
                meta = if (openPicks.size == 1)
                        Settings.tr("1 song", "أغنية واحدة")
                    else Settings.tr("${openPicks.size} songs",
                        "${openPicks.size} أغنية"),
                backLabel = Settings.tr("Playlists", "القوائم"),
                onBack = { onOpenPlaylist(null) },
                onPlay = if (openPicks.isEmpty()) null else ({
                    MusicPlayer.shuffle = false
                    onPlay(openPicks, 0, openPlaylist) }),
                onShuffle = if (openPicks.isEmpty()) null else ({
                    MusicPlayer.shuffle = true
                    onPlay(openPicks,
                        openPicks.indices.random(), openPlaylist) }),
            ) {
                CollageArtwork(openPicks, Modifier.fillMaxSize(),
                    openPlaylist)
            }
            if (openPicks.isEmpty()) Text(Settings.tr(
                "This playlist is empty — add songs from Now Playing.",
                "القائمة دي فاضية — ضيف أغاني من المشغل."),
                color = TextMuted, fontSize = 13.sp)
            openPicks.forEachIndexed { i, song ->
                Box(Modifier.musicEnter(
                    "playlistRow:$openPlaylist:${song.id}", i)) {
                    SongRow(song, compact = false,
                        liked = song.id in liked,
                        leading = "${i + 1}",
                        onPlay = { onPlay(openPicks, i, openPlaylist) },
                        onQueue = { MusicPlayer.enqueueNext(song) },
                        onFavorite = {
                            MusicStore.toggleLiked(ctx, song.id)
                            favTick++ })
                }
            }
        }
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        // User playlists first, bare reference tiles, no badges.
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (userPlaylists.isEmpty()) {
                Column(Modifier.fillMaxWidth().musicCard(20)
                    .padding(horizontal = 22.dp, vertical = 26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.QueueMusic, null,
                        tint = TextMuted, modifier = Modifier.size(30.dp))
                    Spacer(Modifier.height(11.dp))
                    Text(when {
                        q.isNotBlank() -> Settings.tr(
                            "No playlist matches \"$q\"",
                            "مفيش قائمة مطابقة لـ \"$q\"")
                        songs.none { it.kind == "song" } ->
                            "No songs on this device yet — download " +
                                "a song from a link in the Downloads tab."
                        else -> "No playlists yet — while a song " +
                            "plays, tap + in Now Playing to start one."
                    }, color = TextMuted, fontSize = 13.sp,
                        lineHeight = 18.sp,
                        textAlign = androidx.compose.ui.text.style
                            .TextAlign.Center)
                }
            }
            userPlaylists.chunked(2).forEachIndexed { rowIdx, row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEachIndexed { colIdx, (name, picks) ->
                        MusicTile(name, "", null,
                            modifier = Modifier.weight(1f),
                            bare = true,
                            enterKey = "playlistTile:$name",
                            enterIndex = rowIdx * 2 + colIdx,
                            onClick = { onOpenPlaylist(name) }) {
                            CollageArtwork(picks,
                                Modifier.fillMaxSize(), name)
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        if (smartShown.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionHeader("Smart playlists",
                    "Made from your listening")
                smartShown.chunked(2).forEachIndexed { rowIdx, row ->
                    Row(horizontalArrangement =
                            Arrangement.spacedBy(10.dp)) {
                        row.forEachIndexed { colIdx, (name, _, picks) ->
                            MusicTile(name, "", null,
                                modifier = Modifier.weight(1f),
                                bare = true,
                                enterKey = "smartTile:$name",
                                enterIndex = rowIdx * 2 + colIdx,
                                onClick = { onPlay(picks, 0, name) }) {
                                CollageArtwork(picks,
                                    Modifier.fillMaxSize(), name)
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        // Listening stats below the playlists, local counters only.
        run {
            val counts = remember(songs) { MusicStore.playCounts(ctx) }
            val totalPlays = counts.values.sum()
            val listenMs = remember(songs) { runCatching {
                Achievements.snapshot(ctx).stats.musicMs }
                .getOrDefault(0L) }
            val topArtist = remember(songs) {
                local.groupBy { it.artist }
                    .maxByOrNull { (_, list) ->
                        list.sumOf { counts[it.id] ?: 0 } }
                    ?.takeIf { (_, list) ->
                        list.sumOf { counts[it.id] ?: 0 } > 0 }?.key }
            if (local.isNotEmpty() && q.isBlank()) Column(
                Modifier.fillMaxWidth().musicEnter("statsCard"),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeader(Settings.tr(
                    "Listening stats", "إحصائيات الاستماع"),
                    Settings.tr("On this device only",
                        "على الجهاز ده بس"))
                Row(Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(
                        local.size.toString() to "songs",
                        totalPlays.toString() to "plays",
                        (if (listenMs >= 3_600_000)
                            "%.1f h".format(listenMs / 3_600_000.0)
                        else "${listenMs / 60_000} min") to "listened"
                    ).forEach { (value, label) ->
                        Column(Modifier.weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(musicSurfaceHigh())
                            .padding(vertical = 12.dp),
                            horizontalAlignment =
                                Alignment.CenterHorizontally) {
                            SebLabel(value, color = TextMain,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold)
                            SebLabel(label, color = TextMuted,
                                fontSize = 12.sp)
                        }
                    }
                }
                if (topArtist != null) Text("Top artist: $topArtist",
                    color = TextMuted, fontSize = 12.5.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        // Legal import last: matches a public playlist link
        // against songs already on the device; missing tracks are
        // listed, never downloaded from the source.
        if (q.isBlank()) PlaylistLinkImport(songs) { list, idx ->
            onPlay(list, idx, "Imported playlist") }
    }
}

/** Artists: elegant list; tapping one opens their artist page. */
@Composable
fun ArtistsSection(songs: List<Song>, onPlay: (List<Song>, Int) -> Unit,
                   openArtist: String? = null,
                   onOpenArtist: ((String?) -> Unit)? = null,
                   searching: Boolean = false) {
    val ctx = LocalContext.current
    var internalOpen by remember { mutableStateOf<String?>(null) }
    var favTick by remember { mutableIntStateOf(0) }
    val liked = remember(songs, favTick, MusicStore.likedTick) { MusicStore.liked(ctx) }
    val open = if (onOpenArtist != null) openArtist else internalOpen
    fun setOpen(v: String?) {
        if (onOpenArtist != null) onOpenArtist(v) else internalOpen = v
    }
    // Case/whitespace variants of one artist are one artist;
    // display keeps the first original spelling (panel 1 F12).
    val artists = remember(songs) {
        songs.groupBy {
            it.artist.ifBlank { "Unknown artist" }
                .trim().lowercase() }
            .map { (_, list) ->
                list.first().artist.ifBlank { "Unknown artist" } to
                    list.sortedBy { it.title.lowercase() } }
            .sortedBy { it.first.lowercase() } }
    val openEntry = artists.firstOrNull { it.first == open }
    if (openEntry != null) {
        val (artist, list) = openEntry
        val albumCount = list.map { it.album }.distinct().size
        Column(verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.musicEnter("artist:$artist")) {
            MusicDetailHeader(
                title = artist,
                subtitle = "",
                meta = (if (list.size == 1)
                        Settings.tr("1 song", "أغنية واحدة")
                    else Settings.tr("${list.size} songs",
                        "${list.size} أغنية")) + " · " +
                    if (albumCount == 1)
                        Settings.tr("1 album", "ألبوم واحد")
                    else Settings.tr("$albumCount albums",
                        "$albumCount ألبوم"),
                backLabel = Settings.tr("Artists", "الفنانون"),
                onBack = { setOpen(null) },
                onPlay = if (list.isEmpty()) null else ({
                    MusicPlayer.shuffle = false; onPlay(list, 0) }),
                onShuffle = if (list.isEmpty()) null else ({
                    MusicPlayer.shuffle = true
                    onPlay(list, list.indices.random()) }),
            ) {
                ArtistArtwork(artist, list, Modifier.fillMaxSize())
            }
            list.forEachIndexed { i, song ->
                Box(Modifier.musicEnter("artistRow:$artist:${song.id}", i)) {
                    SongRow(song, compact = false, liked = song.id in liked,
                        leading = "${i + 1}",
                        onPlay = { onPlay(list, i) },
                        onQueue = { MusicPlayer.enqueueNext(song) },
                        onFavorite = {
                            MusicStore.toggleLiked(ctx, song.id); favTick++ })
                }
            }
        }
        return
    }
    // Clean list rows (code141), round artist art, local only.
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (artists.isEmpty()) Text(if (searching) Settings.tr(
                "No artists match your search.",
                "مفيش فنانين مطابقين لبحثك.")
            else Settings.tr("No artists yet.", "لسه مفيش فنانين."),
            color = TextMuted, fontSize = 13.sp)
        artists.forEach { (artist, list) ->
            androidx.compose.runtime.key(artist) {
                MusicListRow(artist,
                    if (list.size == 1)
                        Settings.tr("1 song", "أغنية واحدة")
                    else Settings.tr("${list.size} songs",
                        "${list.size} أغنية"),
                    round = true,
                    onClick = { setOpen(artist) }) {
                    ArtistArtwork(artist, list,
                        Modifier.fillMaxSize(),
                        allowNetwork = false)
                }
            }
        }
    }
}

/**
 * Lawful full-song sources (tested live 2026-12-12):
 *  - Audius public API: search + stream, no key, full tracks.
 *  - Internet Archive: advancedsearch + /download stream (CC/PD).
 *  - YouTube official embed (visible WebView player) for commercial
 *    tracks; videoId found via public metadata search only, never
 *    stream extraction. Jamendo needs a client id -> not wired.
 */
object FullSources {
    private fun enc(q: String) = java.net.URLEncoder.encode(q, "UTF-8")

    /** Parse an Audius track list (search and trending share the
     *  shape). Artist-uploaded, streamable-only, full tracks. */
    private fun parseAudius(body: String, limit: Int): List<Song> {
        val data = JSONObject(body).optJSONArray("data")
            ?: return emptyList()
        return (0 until minOf(data.length(), limit)).mapNotNull { i ->
            val t = data.optJSONObject(i) ?: return@mapNotNull null
            if (!t.optBoolean("is_streamable", true)) return@mapNotNull null
            val id = t.optString("id"); if (id.isBlank()) return@mapNotNull null
            val art = t.optJSONObject("artwork")
                ?.optString("480x480") ?: ""
            Song(-(id.hashCode().toLong()), t.optString("title"),
                t.optJSONObject("user")?.optString("name") ?: "Audius",
                t.optString("genre"), t.optLong("duration") * 1000,
                Uri.parse("https://discoveryprovider.audius.co" +
                    "/v1/tracks/$id/stream?app_name=SeBPlayer"),
                "full-audius", artworkUrl = art)
        }
    }

    suspend fun searchAudius(query: String, limit: Int = 8): List<Song> =
        withContext(Dispatchers.IO) {
            runCatching {
                parseAudius(netText(
                    "https://discoveryprovider.audius.co/v1/tracks/search" +
                        "?query=${enc(query)}&app_name=SeBPlayer"), limit)
            }.getOrDefault(emptyList())
        }

    // Trending cache: Discovery disposes on tab switch, so without
    // this every visit re-fetched and flashed empty.
    private val trendingCache =
        java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<Song>>>()

    /** Real Audius trending (free, artist-uploaded), optionally by
     *  genre. Empty on failure — the caller says so plainly. */
    suspend fun trendingAudius(genre: String = "",
                               limit: Int = 20): List<Song> {
        val key = genre.lowercase()
        trendingCache[key]?.takeIf {
            System.currentTimeMillis() - it.first < 15 * 60_000L &&
                it.second.isNotEmpty()
        }?.let { return it.second }
        val out = withContext(Dispatchers.IO) {
            runCatching {
                val g = if (genre.isBlank()) ""
                    else "&genre=${enc(genre)}"
                parseAudius(netText(
                    "https://discoveryprovider.audius.co" +
                        "/v1/tracks/trending?app_name=SeBPlayer$g",
                    connectMs = 6000, readMs = 10000), limit)
            }.getOrDefault(emptyList())
        }
        if (out.isNotEmpty())
            trendingCache[key] = System.currentTimeMillis() to out
        return out
    }

    suspend fun searchArchive(query: String, limit: Int = 6): List<Song> =
        withContext(Dispatchers.IO) {
            runCatching {
                val q = enc("title:($query) AND mediatype:audio")
                val body = netText(
                    "https://archive.org/advancedsearch.php?q=$q" +
                        "&fl[]=identifier&fl[]=title&fl[]=creator" +
                        "&rows=$limit&output=json")
                val docs = JSONObject(body).optJSONObject("response")
                    ?.optJSONArray("docs") ?: return@runCatching emptyList()
                val out = mutableListOf<Song>()
                for (i in 0 until docs.length()) {
                    val d = docs.optJSONObject(i) ?: continue
                    val id = d.optString("identifier"); if (id.isBlank()) continue
                    // Resolve a playable file from item metadata.
                    val meta = runCatching {
                        JSONObject(netText("https://archive.org/metadata/$id"))
                    }.getOrNull() ?: continue
                    val files = meta.optJSONArray("files") ?: continue
                    var best: JSONObject? = null
                    for (j in 0 until files.length()) {
                        val f = files.optJSONObject(j) ?: continue
                        val name = f.optString("name").lowercase()
                        if (name.endsWith(".mp3") || name.endsWith(".m4a") ||
                            name.endsWith(".ogg")) { best = f; break }
                    }
                    val f = best ?: continue
                    val lenRaw = f.optString("length")
                    val secs = lenRaw.toDoubleOrNull() ?: lenRaw.split(":")
                        .mapNotNull { it.toDoubleOrNull() }
                        .fold(0.0) { acc, v -> acc * 60 + v }
                    out += Song(-(id.hashCode().toLong()),
                        d.optString("title").ifBlank { id },
                        (d.opt("creator") as? JSONArray)?.let { a ->
                            (0 until a.length()).map { a.optString(it) }
                                .filter { it.isNotBlank() }.joinToString(" · ")
                        } ?: d.optString("creator").ifBlank { "Internet Archive" },
                        "Internet Archive", (secs * 1000).toLong(),
                        Uri.parse("https://archive.org/download/$id/" +
                            enc(f.optString("name")).replace("+", "%20")),
                        "full-archive")
                }
                out
            }.getOrDefault(emptyList())
        }

    /** Exact-ish Audius full track for a curated title/artist, if any.
     *  Hard 6s cap: a slow source must never hang a playlist. */
    private fun junkFull(title: String): Boolean {
        val t = title.lowercase()
        return listOf("parody", "cover", "remix", "instrumental",
            "karaoke", "lyric video", "sped up", "slowed", "nightcore",
            "8d audio", "reverb").any { it in t }
    }

    suspend fun audiusExact(title: String, artist: String): Song? =
        withTimeoutOrNull(6_000) {
            searchAudius("$artist $title", 8).firstOrNull {
                looseTitleArtist(title, artist, it.title, it.artist) &&
                    it.durationMs > 60_000 && !junkFull(it.title)
            }
        }

    /** Exact-ish Internet Archive full track (classical/CC/PD).
     *  Hard 6s cap (search + per-item metadata fetches inside). */
    suspend fun archiveExact(title: String, artist: String): Song? =
        withTimeoutOrNull(6_000) {
            searchArchive("$artist $title", 4).firstOrNull {
                looseTitleArtist(title, artist, it.title, it.artist) &&
                    it.durationMs > 60_000 && !junkFull(it.title)
            }
        }

    /**
     * Resolve a track list to best lawful source per track:
     * device full file -> Audius full -> 30s preview (labelled).
     */
    /** Instant queue (code142): tapping a preview must play now,
     *  never wait for network resolution of the whole list.
     *  Local full songs win; others use their labelled preview
     *  immediately. Full-source upgrade happens only for the
     *  tapped track in resolveOne, in parallel with playback. */
    suspend fun resolveQueue(
        tracks: List<ArtistTrack>, local: List<Song>
    ): List<Song> = tracks.map { tr ->
        matchLocalSong(local, tr.title, tr.artist)
            ?: Song(-(tr.preview.hashCode().toLong()), tr.title,
                tr.artist, tr.album, 30_000, Uri.parse(tr.preview),
                "preview", artworkUrl = tr.artwork)
    }

    suspend fun resolveOne(
        tr: ArtistTrack, local: List<Song>
    ): Song = matchLocalSong(local, tr.title, tr.artist)
        ?: audiusExact(tr.title, tr.artist)
        ?: archiveExact(tr.title, tr.artist)
        ?: Song(-(tr.preview.hashCode().toLong()), tr.title,
            tr.artist, tr.album, 30_000, Uri.parse(tr.preview),
            "preview", artworkUrl = tr.artwork)

    /** Metadata-only videoId lookup (public Invidious instances). */
    suspend fun youtubeVideoId(query: String): Pair<String, String>? =
        withContext(Dispatchers.IO) {
            val hosts = listOf("invidious.f5.si", "inv.nadeko.net",
                "invidious.nerdvpn.de", "yt.artemislena.eu")
            for (h in hosts) {
                val hit = runCatching {
                    val body = netText(
                        "https://$h/api/v1/search?q=${enc(query)}&type=video",
                        connectMs = 5000, readMs = 8000)
                    val arr = JSONArray(body)
                    for (i in 0 until arr.length()) {
                        val v = arr.optJSONObject(i) ?: continue
                        val id = v.optString("videoId")
                        if (id.isNotBlank())
                            return@runCatching id to v.optString("title")
                    }
                    null
                }.getOrNull()
                if (hit != null) return@withContext hit
            }
            null
        }
}

/**
 * Official YouTube embed in a visible WebView — full commercial
 * songs play inside SeB through YouTube's own player (no extraction,
 * no background audio). Closing the dialog stops playback.
 */
@Composable
fun YouTubeEmbedDialog(query: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var video by remember { mutableStateOf<Pair<String, String>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(query) {
        MusicPlayer.pause()
        if (!Offline.isOnline(ctx)) { failed = true; return@LaunchedEffect }
        video = FullSources.youtubeVideoId("$query official")
        if (video == null) failed = true
    }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)
            .musicCard(24).padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("FULL · YOUTUBE", color = Amber, fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold, letterSpacing = 1.3.sp)
                    Text(video?.second ?: query, color = TextMain,
                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Outlined.Close, "Close", tint = TextMain) }
            }
            Spacer(Modifier.height(10.dp))
            when {
                failed -> Text(
                    if (!Offline.isOnline(ctx))
                        "You are offline — YouTube needs internet. " +
                            "Your local songs still play; reconnect " +
                            "and try again."
                    else "Could not find this on YouTube right now. " +
                        "Try the Audius / Archive results or a preview.",
                    color = TextMuted, fontSize = 13.sp, lineHeight = 18.sp)
                video == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    SebLoading(size = 20.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Finding the official video…", color = TextMuted,
                        fontSize = 13.sp)
                }
                else -> androidx.compose.ui.viewinterop.AndroidView(
                    factory = { ctx ->
                        android.webkit.WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.mediaPlaybackRequiresUserGesture = false
                            webChromeClient = android.webkit.WebChromeClient()
                            loadUrl("https://www.youtube-nocookie.com/embed/" +
                                "${video!!.first}?autoplay=1&playsinline=1&rel=0")
                        }
                    },
                    onRelease = { wv ->
                        wv.loadUrl("about:blank"); wv.destroy() },
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(14.dp)))
            }
            Spacer(Modifier.height(8.dp))
            Text("Plays in YouTube's official player inside SeB. " +
                "Keep this open while it plays.",
                color = TextMuted, fontSize = 12.sp)
        }
    }
}

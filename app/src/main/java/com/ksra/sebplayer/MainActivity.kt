package com.ksra.sebplayer

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size as GeoSize
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.alpha as graphicsAlpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val Bg: Color get() = Settings.bg
val Card: Color get() = Settings.card
val Amber: Color get() = Settings.accent
val TextMain = Color(0xFFF4F1EA)
val TextMuted = Color(0xFFAAA49B)
/** Style C soft-gold hairline for glassy cards. */
val GoldBorder: Color get() = Amber.copy(alpha = 0.28f)

/** Medium/semibold, readable — not thin, not chunky.
 *  v2.6.8: every style goes through sebTextStyle (Ui.kt) — centered,
 *  trimmed line box, no legacy font padding — so button/chip labels
 *  (labelLarge etc.) and bare Text(fontSize=…) sit optically centered
 *  in their containers, Arabic included. Label lineHeights get a
 *  little extra room so descenders/Arabic marks are never cut. */
val SebTypography = Typography(
    displaySmall = sebTextStyle(34.sp, FontWeight.SemiBold, 42.sp),
    headlineMedium = sebTextStyle(26.sp, FontWeight.SemiBold, 33.sp),
    headlineSmall = sebTextStyle(22.sp, FontWeight.SemiBold, 29.sp),
    titleLarge = sebTextStyle(20.sp, FontWeight.SemiBold, 27.sp),
    titleMedium = sebTextStyle(16.sp, FontWeight.SemiBold, 22.sp),
    titleSmall = sebTextStyle(14.sp, FontWeight.SemiBold, 20.sp),
    bodyLarge = sebTextStyle(16.sp, FontWeight.Medium, 23.sp),
    bodyMedium = sebTextStyle(14.sp, FontWeight.Medium, 20.sp),
    bodySmall = sebTextStyle(13.sp, FontWeight.Medium, 18.sp),
    labelLarge = sebTextStyle(14.sp, FontWeight.SemiBold, 20.sp),
    labelMedium = sebTextStyle(13.sp, FontWeight.Medium, 18.sp),
    labelSmall = sebTextStyle(12.sp, FontWeight.Medium, 17.sp)
)

object IncomingBackup {
    var page by mutableStateOf<String?>(null)
    var seq by mutableIntStateOf(0)
    fun handle(intent: Intent?) {
        val d = intent?.data ?: return
        if (d.scheme == "seb" && d.host == "backup") {
            page = d.toString(); seq++
        }
    }
}

/** Open-with routing (pure, unit-tested): mime first, extension
 *  fallback when the sender gives a generic/absent type. */
enum class OpenWithKind { VIDEO, AUDIO, BOOK, DOCUMENT, TORRENT, UNKNOWN }
fun openWithKind(mime: String, name: String): OpenWithKind {
    val m = mime.lowercase()
    val ext = name.substringAfterLast('.', "").lowercase()
    return when {
        m == "application/x-bittorrent" || ext == "torrent" ->
            OpenWithKind.TORRENT
        m.startsWith("video/") || ext in setOf(
            "mp4","mkv","avi","mov","webm","m4v","ts","wmv","flv","3gp") ->
            OpenWithKind.VIDEO
        m.startsWith("audio/") || ext in setOf(
            "mp3","m4a","aac","flac","ogg","opus","wav","wma") ->
            OpenWithKind.AUDIO
        m == "application/epub+zip" || ext == "epub" ->
            OpenWithKind.BOOK
        m == "application/pdf" || m.startsWith("text/") ||
            m.contains("word") || m.contains("presentation") ||
            m.contains("powerpoint") || ext in setOf(
            "pdf","txt","md","doc","docx","ppt","pptx") ->
            OpenWithKind.DOCUMENT
        else -> OpenWithKind.UNKNOWN
    }
}

object IncomingTorrent {
    var magnet by mutableStateOf<String?>(null)
    var uri by mutableStateOf<android.net.Uri?>(null)
    var seq by mutableIntStateOf(0)
    var sharedUri by mutableStateOf<android.net.Uri?>(null)
    var sharedUris by mutableStateOf<List<android.net.Uri>>(emptyList())
    var sharedType by mutableStateOf("")
    var sharedUrl by mutableStateOf<String?>(null)
    fun handle(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND_MULTIPLE) {
            @Suppress("DEPRECATION")
            val streams = intent.getParcelableArrayListExtra<android.net.Uri>(
                Intent.EXTRA_STREAM)
            if (!streams.isNullOrEmpty()) {
                sharedUris = streams; sharedType = intent.type ?: ""
                seq++
            }
            return
        }
        if (intent?.action == Intent.ACTION_SEND) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
            @Suppress("DEPRECATION")
            val stream = intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)
            // extractSharedUrl FIRST: prefixed share text
            // ("Check this out vm.tiktok.com/…") and bare
            // vm./instagram.com links carry no http prefix, so
            // the old startsWith gate silently dropped them.
            val magnetText = text?.substringAfter("magnet:", "")
                ?.takeIf { it.isNotBlank() }
                ?.let { "magnet:" + it.substringBefore(' ').trim() }
            val extracted = extractSharedUrl(text)
            when {
                magnetText != null -> { magnet = magnetText; uri = null; seq++ }
                extracted != null -> {
                    sharedUrl = normalizeSharedUrl(extracted)
                        ?: extracted; seq++ }
                stream != null -> {
                    sharedUri = stream; sharedType = intent.type ?: ""
                    seq++ }
            }
            return
        }
        val data = intent?.data ?: return
        when {
            data.scheme == "magnet" -> { magnet = data.toString(); uri = null; seq++ }
            intent.action == Intent.ACTION_VIEW -> {
                val t = intent.type ?: ""
                val path = data.path ?: ""
                if (t == "application/x-bittorrent" ||
                    path.endsWith(".torrent", true)) {
                    uri = data; magnet = null; seq++
                } else if (data.scheme == "content" ||
                    data.scheme == "file") {
                    // Open-with video/audio/document: route by
                    // mime/extension in the consumer.
                    sharedUri = data; sharedType = t; seq++
                }
            }
        }
    }
}

// Intro shows on a fresh cold launch only (v2.6.9 warm
// return): never replayed when returning from chat/another
// app, on activity recreation in the same process, or on a
// process-death task restore (that reopen still goes Who's
// watching -> Home, v2.7.0, just without the intro). Tap skips.

/** Premium opening (v2.7.1 polish): media cards glide in with
 *  staggered smoothstep motion and merge into the gold logo,
 *  on the same halo/ring backdrop language as Who's watching.
 *  Fully offline (code-drawn, no assets to load), adaptive:
 *  weak devices get fewer cards and a shorter run, animations
 *  off gets a calm static logo. Tap skips (handled by caller);
 *  exit is fade + gentle scale-out. */
@Composable
fun SebSplash() {
    val weak = Perf.tier <= 0
    // User toggle only: weak devices get the shorter/fewer-
    // card montage, never a static logo (Shehab: no
    // animations anywhere). Reduced motion = toggle off.
    val animate = Settings.animations
    val enter = remember {
        androidx.compose.animation.core.Animatable(
            if (animate) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (animate) enter.animateTo(1f, tween(
            if (weak) 1500 else 1750,
            easing = androidx.compose.animation.core
                .FastOutSlowInEasing))
    }
    fun smooth(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }
    Box(Modifier.fillMaxSize().background(Bg),
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.verticalGradient(listOf(
                Bg, Color(0xFF2A1E10), Bg)))
            // Halo kept well inside the frame (v2.7.8 trial:
            // the old 0.92x-width radius read as a giant
            // clipped circle behind the logo, and the outer
            // ring touched both edges). Soft, centred glow
            // only — no visible circle boundary.
            drawCircle(Brush.radialGradient(
                0f to Amber.copy(alpha = 0.24f),
                0.55f to Amber.copy(alpha = 0.10f),
                1f to Color.Transparent),
                radius = size.minDimension * 0.64f,
                center = Offset(size.width * 0.5f,
                    size.height * 0.42f))
            // Faint framing rings, fully inside the screen —
            // same motif as Who's watching, never clipped art.
            drawCircle(color = Amber.copy(alpha = 0.09f),
                radius = size.minDimension * 0.40f,
                center = Offset(size.width * 0.5f,
                    size.height * 0.44f),
                style = Stroke(width = 1.5f))
            drawCircle(color = Amber.copy(alpha = 0.045f),
                radius = size.minDimension * 0.46f,
                center = Offset(size.width * 0.5f,
                    size.height * 0.44f),
                style = Stroke(width = 1f))
            val stars = if (weak) 12 else 30
            for (i in 0 until stars) {
                val sx = ((i * 137 + 41) % 100) / 100f * size.width
                val sy = ((i * 89 + 17) % 100) / 100f * size.height
                drawCircle(Color.White.copy(alpha =
                    0.04f + (i % 4) * 0.03f),
                    radius = 1.4f + (i % 3) * 0.7f,
                    center = Offset(sx, sy))
            }
            drawRect(Brush.radialGradient(listOf(
                Color.Transparent,
                Color.Black.copy(alpha = 0.48f)),
                center = Offset(size.width * 0.5f,
                    size.height * 0.46f),
                radius = size.maxDimension * 0.78f))
        }
        // Montage cards: poster-like gradient cards with a glyph
        // medallion and title lines, staggered flight from just
        // inside the edges toward centre, dissolving as they
        // merge into the logo. Travel is bounded so cards are
        // never half-clipped cheap decoration.
        val cards = listOf(
            Triple(Icons.Outlined.Movie, -1f, -1f),
            Triple(Icons.Outlined.MenuBook, 1f, -1f),
            Triple(Icons.Outlined.Headphones, -1f, 0.25f),
            Triple(Icons.Outlined.Tv, 1f, 0.25f),
            Triple(Icons.Outlined.LibraryMusic, -0.75f, 1f),
            Triple(Icons.Outlined.AutoStories, 0.75f, 1f),
            Triple(Icons.Outlined.SportsEsports, 0f, -1.15f),
            Triple(Icons.Outlined.Podcasts, 0f, 1.15f))
        val shown = if (weak) cards.take(6) else cards
        shown.forEachIndexed { i, (icon, sx, sy) ->
            val rawT = ((enter.value - i * 0.04f) / 0.55f)
                .coerceIn(0f, 1f)
            val t = smooth(rawT)
            if (rawT > 0f && rawT < 1f) {
                val hue = listOf(Amber, Color(0xFFD9A441),
                    Color(0xFF8A7A5C), Color(0xFFB08D4A),
                    Color(0xFFC98F2E), Color(0xFF8A7A5C),
                    Amber, Color(0xFFD9A441))[i % 8]
                Box(Modifier.offset(
                        x = (sx * 118f * (1f - t)).dp,
                        y = (sy * 190f * (1f - t) - 34f * t).dp)
                    .graphicsLayer {
                        alpha = when {
                            rawT < 0.16f -> rawT / 0.16f
                            rawT > 0.80f -> (1f - rawT) / 0.20f
                            else -> 0.92f
                        }.coerceIn(0f, 1f)
                        rotationZ = sx * 10f * (1f - t)
                        val sc = 0.62f + 0.55f * t
                        scaleX = sc; scaleY = sc
                        shadowElevation = 18f
                        shape = RoundedCornerShape(16.dp)
                        spotShadowColor = hue
                        ambientShadowColor = hue
                    }
                    .size(width = 104.dp, height = 148.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Brush.verticalGradient(listOf(
                        hue.copy(alpha = 0.50f), Card, Bg)))
                    .border(1.dp, hue.copy(alpha = 0.65f),
                        RoundedCornerShape(16.dp))
                    .padding(10.dp),
                    contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment =
                        Alignment.CenterHorizontally) {
                        Box(Modifier.size(46.dp)
                            .clip(androidx.compose.foundation.shape
                                .CircleShape)
                            .background(Color.Black
                                .copy(alpha = 0.30f))
                            .border(1.dp,
                                hue.copy(alpha = 0.70f),
                                androidx.compose.foundation.shape
                                    .CircleShape),
                            contentAlignment = Alignment.Center) {
                            Icon(icon, null, tint = Color.White,
                                modifier = Modifier.size(25.dp))
                        }
                        Spacer(Modifier.height(12.dp))
                        Box(Modifier.width(42.dp).height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White
                                .copy(alpha = 0.45f)))
                        Spacer(Modifier.height(6.dp))
                        Box(Modifier.width(28.dp).height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White
                                .copy(alpha = 0.25f)))
                    }
                }
            }
        }
        // Logo rises as cards merge (last half), gold glow ring,
        // then name, tagline and a slim gold progress line.
        val logoT = smooth((enter.value - 0.30f) / 0.55f)
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.graphicsLayer {
                alpha = logoT
                val s = 0.82f + 0.18f * logoT
                scaleX = s; scaleY = s
                translationY = (1f - logoT) * 26.dp.toPx()
            }) {
            Box(Modifier.size(122.dp)
                .graphicsLayer {
                    shadowElevation = 30f * logoT
                    shape = RoundedCornerShape(34.dp)
                    spotShadowColor = Amber
                    ambientShadowColor = Amber
                }
                .clip(RoundedCornerShape(34.dp))
                // Dark tile (code53 #7): gold logo on an
                // amber gradient was gold-on-gold.
                .background(Brush.linearGradient(listOf(
                    Color(0xFF1C1A17), Color(0xFF0D0D0F))))
                .border(1.dp, Amber.copy(alpha = 0.55f),
                    RoundedCornerShape(34.dp)),
                contentAlignment = Alignment.Center) {
                Image(androidx.compose.ui.res.painterResource(
                    R.drawable.ic_seb_logo), "SeB Player",
                    modifier = Modifier.size(84.dp))
            }
            Spacer(Modifier.height(20.dp))
            Text("SeB Player", color = TextMain, fontSize = 32.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1)
            Spacer(Modifier.height(5.dp))
            Text(Settings.tr("Your media, calmly",
                    "الميديا بتاعتك، بهدوء"),
                color = TextMuted, fontSize = 14.sp, maxLines = 1)
            Spacer(Modifier.height(22.dp))
            // Slim progress: gold fill over a faint track,
            // driven by the same clock as the montage.
            Box(Modifier.width(132.dp).height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color.White.copy(alpha = 0.12f))) {
                Box(Modifier.fillMaxWidth(
                        enter.value.coerceIn(0f, 1f))
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Amber))
            }
        }
        // Quiet skip hint, only once the logo has landed.
        if (animate && enter.value > 0.55f) {
            Text(Settings.tr("Tap to skip", "دوس للتخطي"),
                color = TextMuted.copy(alpha = 0.75f),
                fontSize = 12.sp, maxLines = 1,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = 42.dp)
                    .graphicsLayer {
                        alpha = smooth(
                            (enter.value - 0.55f) / 0.30f) })
        }
    }
}


/**
 * Film-entry loading (v2.7.2 restore, Shehab: it vanished):
 * tapping a film first shows its poster/backdrop with the
 * one S loading stroke drawing top-to-bottom, morphing into
 * a play mark, then the player opens. Tap skips straight to
 * the player; Back cancels.
 *
 * Safety (black-picture correction): this overlay lives in
 * MainActivity's window ONLY and is cleared BEFORE the
 * player activity is started, so it can never sit opaque
 * over the player surface. The poster itself is translucent
 * (0.55) over the app background. A main-looper failsafe
 * launches the player after 1.6s even if composition dies,
 * so entry can never hang. Vault playback never uses it
 * (no title/poster leak). Weak devices: shorter beat.
 */
object FilmEntry {
    class Pending(val id: Long, val title: String,
                  val video: VideoItem?,
                  val launch: () -> Unit)
    var pending by mutableStateOf<Pending?>(null)
        private set
    private var seq = 0L
    fun begin(title: String, video: VideoItem?,
              launch: () -> Unit) {
        if (pending != null) return // entry already showing
        val id = ++seq
        pending = Pending(id, title, video, launch)
        android.os.Handler(android.os.Looper.getMainLooper())
            .postDelayed({ launchNow(id) }, 1600L)
    }
    fun launchNow(id: Long) {
        val p = pending ?: return
        if (p.id != id) return
        pending = null // cleared BEFORE the player opens
        runCatching { p.launch() }
    }
    fun cancel(id: Long) {
        if (pending?.id == id) pending = null
    }
    fun cancelAll() { pending = null }
}

@Composable
fun FilmEntryHost() {
    val entry = FilmEntry.pending ?: return
    var morph by remember(entry.id) { mutableStateOf(false) }
    LaunchedEffect(entry.id) {
        kotlinx.coroutines.delay(when {
            !Settings.animations -> 140L
            Perf.tier <= 0 -> 480L
            else -> 720L })
        morph = true // S morphs into the play mark
        kotlinx.coroutines.delay(
            if (Settings.animations) 180L else 0L)
        FilmEntry.launchNow(entry.id)
    }
    androidx.activity.compose.BackHandler {
        FilmEntry.cancel(entry.id) }
    Box(Modifier.fillMaxSize().background(Bg)
        .clickable(interactionSource = remember {
            MutableInteractionSource() },
            indication = null) {
            FilmEntry.launchNow(entry.id) },
        contentAlignment = Alignment.Center) {
        entry.video?.let { v ->
            CardPoster(v,
                if (v.isEpisode) v.show ?: v.title else v.title,
                v.year, if (v.isEpisode) "series" else "movie",
                Modifier.fillMaxSize().graphicsAlpha(0.55f))
        }
        Box(Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(
                Color.Black.copy(alpha = 0.35f),
                Color.Transparent,
                Color.Black.copy(alpha = 0.80f)))))
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 32.dp)) {
            // Direct swap: AnimatedContent crossfaded the S
            // and the play disc through each other (ghost).
            androidx.compose.runtime.key(morph) {
                val showPlay = morph
                if (showPlay) Box(Modifier.size(76.dp).sebEnter(0)
                    .clip(androidx.compose.foundation.shape
                        .CircleShape)
                    .background(Amber),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.PlayArrow, "Play",
                        tint = Color.Black,
                        modifier = Modifier.size(42.dp))
                } else SebLoading(size = 76.dp,
                    modifier = Modifier.sebEnter(0))
            }
            Spacer(Modifier.height(18.dp))
            Text(entry.title, color = Color.White,
                fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style
                    .TextAlign.Center,
                modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(6.dp))
            Text(Settings.tr("Tap to skip", "دوس للتخطي"),
                color = TextMuted, fontSize = 12.sp, maxLines = 1)
        }
    }
}

/** Warm-return state (v2.6.9, Shehab: leaving to chat and coming
 *  back restarted SeB from the beginning).
 *
 *  Root causes fixed here + in App():
 *  1. MainActivity is singleTop, so tapping the launcher icon
 *     while Player/Document was on top pushed a SECOND MainActivity
 *     (fresh splash + Who's watching + Home) over the real one.
 *     A duplicate instance now forwards its intent to the process
 *     handlers and finishes, revealing exactly where he was.
 *  2. All navigation state was plain `remember`, so any activity
 *     recreation reset tab/screen/search. It is now
 *     rememberSaveable, seeded from a prefs snapshot (below) —
 *     but ONLY on a warm return (same process). v2.7.0
 *     (Shehab: closing the app and reopening must land on
 *     Home, not the last screen): a cold start — new process,
 *     incl. process-death task restore with a saved-instance
 *     bundle, or reopening after an explicit close — ignores
 *     both the bundle and the snapshot and starts at Home.
 *     Playback/book/music progress is untouched and still
 *     resumes via Continue; only navigation resets.
 *  3. Splash / Who's watching / app lock re-ran on every
 *     recreation. They are gated on process-level flags here:
 *     shown on cold start only, never on warm return. Who's
 *     watching additionally returns only via the opt-in
 *     profile auto-lock timeout or an explicit profile
 *     switch/lock.
 *  4. Profile auto-lock timed MainActivity's ON_STOP, so watching
 *     a movie (Main stopped under Player) counted as "away".
 *     Background time is now measured for the whole app: the
 *     clock starts only when NO SeB activity is started.
 *  Vault keeps its own separate auto-lock/PIN (Vault.kt) and is
 *  never written into the prefs snapshot. */
object WarmReturn : Application.ActivityLifecycleCallbacks {
    var splashDone = false
    var whoDone = false
    var appLockDone = false
    /** True until the first real MainActivity of this process
     *  consumes it, and again after an explicit close
     *  ([markClosed]) even if the process stays cached. That
     *  first activity is a COLD start: intro + Who's watching
     *  (if on/locked), then Home — never the last screen. Any
     *  later activity in the same process (return from chat,
     *  recreation) is WARM and resumes the exact place. A
     *  saved-instance bundle alone does not mean warm: after
     *  process death the bundle exists but this flag is back
     *  to true, so the bundle's navigation is ignored. */
    var coldStartPending = true
    fun consumeColdStart(): Boolean {
        val cold = coldStartPending
        coldStartPending = false
        return cold
    }
    /** Explicit close (Main finishing): the next open is cold
     *  even if Android keeps the process alive. */
    fun markClosed() {
        coldStartPending = true
        splashDone = false
        whoDone = false
        appLockDone = false
        autoLockPending = false
    }
    var liveMain: java.lang.ref.WeakReference<MainActivity>? = null
    private var startedActivities = 0
    private var backgroundedAt = 0L
    /** Set at foreground time when the opt-in profile auto-lock
     *  timeout elapsed while away; App() consumes it by showing
     *  Who's watching. Decided here (not on Main's resume) so a
     *  long movie after returning can't re-trigger a stale lock. */
    var autoLockPending by mutableStateOf(false)
    private var registered = false
    fun register(app: Application) {
        if (!registered) {
            registered = true
            app.registerActivityLifecycleCallbacks(this)
        }
    }
    override fun onActivityStarted(activity: Activity) {
        if (startedActivities == 0 && backgroundedAt > 0L) {
            val away = System.currentTimeMillis() - backgroundedAt
            backgroundedAt = 0L
            if (Profile.autoLock &&
                    away > Profile.autoLockMinutes * 60_000L) {
                whoDone = false
                autoLockPending = true
            }
        }
        startedActivities++
    }
    override fun onActivityStopped(activity: Activity) {
        startedActivities =
            (startedActivities - 1).coerceAtLeast(0)
        if (startedActivities == 0)
            backgroundedAt = System.currentTimeMillis()
    }
    override fun onActivityCreated(activity: Activity,
                                   savedInstanceState: Bundle?) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity,
                                             outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}

    /** Last navigation position, persisted so a WARM return
     *  whose activity was recreated without a saved-instance
     *  bundle still lands where he left off. Never read on a
     *  cold start (v2.7.0: reopening goes Home). Same profile
     *  only, max 12h old, and never the Vault screen. */
    data class NavSnapshot(
        val tab: String, val more: String?, val show: String?,
        val folder: String?, val settings: Boolean,
        val settingsTab: String, val query: String,
        val sort: String, val sortAsc: Boolean, val filter: String)
    private const val SNAP_PREFS = "seb_warm_return"
    private const val SNAP_MAX_AGE_MS = 12 * 3_600_000L
    private val KNOWN_MORE = setOf("vault", "torrent", "storage",
        "music", "browser", "services", "documents", "favorites",
        "lists", "history", "editprofile", "profiles", "backup",
        "terms", "about", "books", "arcade", "achievements",
        "tutorials", "files", "photos", "newhome", "films", "discovery",
        "booksLibrary")
    fun readSnapshot(ctx: android.content.Context): NavSnapshot? =
        runCatching {
            val p = ctx.getSharedPreferences(SNAP_PREFS,
                android.content.Context.MODE_PRIVATE)
            val ts = p.getLong("ts", 0L)
            if (ts <= 0L || System.currentTimeMillis() - ts >
                    SNAP_MAX_AGE_MS) return null
            if (p.getString("profile", "") != Profile.activeId)
                return null
            NavSnapshot(
                tab = p.getString("tab", "Home") ?: "Home",
                more = p.getString("more", null)
                    ?.takeIf { it in KNOWN_MORE && it != "vault" },
                show = p.getString("show", null),
                folder = p.getString("folder", null),
                settings = p.getBoolean("settings", false),
                settingsTab = p.getString("settingsTab", "Home")
                    ?: "Home",
                query = p.getString("query", "") ?: "",
                sort = p.getString("sort", "") ?: "",
                sortAsc = p.getBoolean("sortAsc", false),
                filter = p.getString("filter", "All") ?: "All")
        }.getOrNull()
    fun writeSnapshot(ctx: android.content.Context,
                      snap: NavSnapshot) {
        runCatching {
            ctx.getSharedPreferences(SNAP_PREFS,
                android.content.Context.MODE_PRIVATE).edit()
                .putLong("ts", System.currentTimeMillis())
                .putString("profile", Profile.activeId)
                .putString("tab", snap.tab)
                .putString("more",
                    snap.more?.takeIf { it != "vault" })
                .putString("show", snap.show)
                .putString("folder", snap.folder)
                .putBoolean("settings", snap.settings)
                .putString("settingsTab", snap.settingsTab)
                .putString("query", snap.query)
                .putString("sort", snap.sort)
                .putBoolean("sortAsc", snap.sortAsc)
                .putString("filter", snap.filter)
                .apply()
        }
    }
    fun clearSnapshot(ctx: android.content.Context) {
        runCatching {
            ctx.getSharedPreferences(SNAP_PREFS,
                android.content.Context.MODE_PRIVATE)
                .edit().clear().apply()
        }
    }
}

class MainActivity : ComponentActivity() {
    /** True for a duplicate instance pushed over the real one
     *  (launcher re-tap while Player/Document is on top): it
     *  finishes in onCreate and must not run exit cleanup. */
    private var duplicate = false
    override fun onDestroy() {
        if (WarmReturn.liveMain?.get() === this)
            WarmReturn.liveMain = null
        // Exiting the app wipes any decrypted Vault playback copies
        // and stops music playback + its notification. An explicit
        // exit also forgets the warm-return position and re-arms
        // the cold-start gates, so the next open starts fresh
        // (intro, Who's watching if locked, then Home) even if
        // the process stays cached. Progress/Continue untouched.
        if (!duplicate && isFinishing) {
            FilmEntry.cancelAll()
            WarmReturn.markClosed()
            WarmReturn.clearSnapshot(this)
            runCatching { Vault.clearPlaybackCache(this) }
            runCatching { MusicPlayer.stop(this) }
            runCatching { MusicService.stopQuietly(this) }
        }
        super.onDestroy()
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        IncomingTorrent.handle(intent)
        IncomingBackup.handle(intent)
        if (intent.getBooleanExtra("open_achievements", false))
            Achievements.requestOpen()
        if (intent.getBooleanExtra("open_music", false))
            MusicOpenRequest.request()
        if (intent.getBooleanExtra("open_downloads", false))
            DownloadsOpenRequest.request()
        if (intent.getBooleanExtra("open_update", false))
            UpdateOpenRequest.request()
        intent.getStringExtra("seb_shortcut")?.let {
            ShortcutOpenRequest.request(it) }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WarmReturn.register(application)
        val existing = WarmReturn.liveMain?.get()
        if (existing != null && existing !== this &&
                !existing.isFinishing && !existing.isDestroyed) {
            // Warm return via launcher icon while Player/Document
            // (or Main itself) is already in the task: singleTop
            // created this duplicate instead of resuming the real
            // stack. Forward any deep-link/share payload to the
            // process handlers (the real Main picks it up on
            // resume), then finish so he lands exactly where he
            // was — player position, book, game, music untouched.
            duplicate = true
            runCatching { IncomingTorrent.handle(intent) }
            runCatching { IncomingBackup.handle(intent) }
            if (intent.getBooleanExtra("open_achievements", false))
                Achievements.requestOpen()
            if (intent.getBooleanExtra("open_music", false))
                MusicOpenRequest.request()
            if (intent.getBooleanExtra("open_downloads", false))
                DownloadsOpenRequest.request()
            if (intent.getBooleanExtra("open_update", false))
                UpdateOpenRequest.request()
            intent.getStringExtra("seb_shortcut")?.let {
                ShortcutOpenRequest.request(it) }
            finish()
            return
        }
        WarmReturn.liveMain =
            java.lang.ref.WeakReference(this)
        // Cold vs warm is decided by the PROCESS, not the
        // bundle: a non-null savedInstanceState after process
        // death is still a cold reopen (Who's watching + Home,
        // last screen ignored), while recreation in this same
        // process is warm even with a bundle (exact place, no
        // intro/Who replay). The duplicate-instance path above
        // returns first, so a launcher re-tap over Player/
        // Document never consumes the cold start.
        // v2.7.2 (Shehab: intro disappeared): the intro was
        // gated on savedInstanceState == null, so a cold open
        // after an update / process-death task restore (bundle
        // present) silently skipped the montage. Cold is
        // decided by the process flag alone: every cold open
        // plays the intro (tap skips); warm return/recreation
        // in the same process never replays it.
        val coldStart = WarmReturn.consumeColdStart()
        val playIntro = coldStart
        // Smooth portrait<->landscape: crossfade instead of the
        // instant flip/glitch (configChanges already prevents
        // activity recreation).
        runCatching {
            val lp = window.attributes
            lp.rotationAnimation =
                android.view.WindowManager.LayoutParams.ROTATION_ANIMATION_SEAMLESS
            window.attributes = lp
        }
        CrashLog.install(this)
        SafeMode.onStart(this)
        runCatching { Troubleshooting.onAppStart(this) }
        runCatching { IncomingTorrent.handle(intent) }
        runCatching { IncomingBackup.handle(intent) }
        runCatching { Settings.init(this) }
            .onFailure { CrashLog.record(this, "Settings.init", it) }
        runCatching { UiMode.init(this) }
            .onFailure { CrashLog.record(this, "UiMode.init", it) }
        // Pre-migration safety net: if the on-disk store or the
        // export schema changed, snapshot everything encrypted
        // BEFORE anything reads or rewrites it. Off the main
        // thread; a failure is logged, never fatal.
        runCatching {
            Thread({
                runCatching { StoreMigration.ensureBackupBeforeUpgrade(
                    applicationContext) }
                    .onFailure { CrashLog.record(applicationContext,
                        "pre-migration backup", it) }
            }, "seb-pre-migration").start()
        }
        // Seed achievements baseline before any playback/reading, so
        // historical counts are never double-counted with new activity.
        runCatching { Achievements.ensureSeeded(this) }
            .onFailure { CrashLog.record(this, "Achievements", it) }
        if (intent.getBooleanExtra("open_achievements", false))
            Achievements.requestOpen()
        if (intent.getBooleanExtra("open_music", false))
            MusicOpenRequest.request()
        if (intent.getBooleanExtra("open_downloads", false))
            DownloadsOpenRequest.request()
        if (intent.getBooleanExtra("open_update", false))
            UpdateOpenRequest.request()
        intent.getStringExtra("seb_shortcut")?.let {
            ShortcutOpenRequest.request(it) }
        runCatching { PodcastAlerts.schedule(this) }
        // Android 15 (targetSdk 35) enforces edge-to-edge: transparent
        // system bars with light icons over our dark background, and the
        // root content below pads itself with safeDrawingPadding so
        // nothing hides under the status/navigation bars.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        // Screenshots allowed everywhere except inside the Vault
        // (VaultScreen sets FLAG_SECURE itself while visible).
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides
                    androidx.compose.ui.unit.Density(density.density, density.fontScale * Settings.fontScale),
                // App-wide language direction: English is LTR with
                // no Arabic labels, Arabic mirrors the whole UI.
                androidx.compose.ui.platform.LocalLayoutDirection provides
                    if (Settings.isArabic)
                        androidx.compose.ui.unit.LayoutDirection.Rtl
                    else androidx.compose.ui.unit.LayoutDirection.Ltr
            ) {
                MaterialTheme(colorScheme = darkColorScheme(
                    primary = Amber, onPrimary = Color.Black,
                    secondary = Amber, onSecondary = Color.Black,
                    background = Bg, surface = Card,
                    onBackground = TextMain, onSurface = TextMain,
                    onSurfaceVariant = TextMuted,
                    surfaceVariant = Card, outline = GoldBorder,
                    surfaceContainer = Card, surfaceContainerHigh = Card,
                    surfaceContainerHighest = Card
                ), typography = SebTypography,
                    shapes = androidx.compose.material3.Shapes(
                        extraSmall = RoundedCornerShape(8.dp * Settings.shapeFactor),
                        small = RoundedCornerShape(12.dp * Settings.shapeFactor),
                        medium = RoundedCornerShape(16.dp * Settings.shapeFactor),
                        large = RoundedCornerShape(20.dp * Settings.shapeFactor),
                        extraLarge = RoundedCornerShape(24.dp * Settings.shapeFactor))) {
                    Box(Modifier.fillMaxSize().background(Bg)) {
                        // Subtle background art (Style C): soft gold glow
                        // over a calm gradient; custom image if chosen.
                        // Weak devices: flat gradient only, no image decode
                        // at full size, no animation — never lags.
                        val bgPath = Settings.bgImagePath
                        var bgBmp by remember(bgPath) {
                            mutableStateOf<Bitmap?>(null) }
                        LaunchedEffect(bgPath) {
                            bgBmp = if (bgPath.isBlank()) null else
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        val f = java.io.File(bgPath)
                                        if (!f.isFile) null else {
                                            val maxPx = if (Perf.tier <= 0) 720 else 1280
                                            val opts = android.graphics.BitmapFactory.Options()
                                                .apply { inJustDecodeBounds = true }
                                            android.graphics.BitmapFactory
                                                .decodeFile(bgPath, opts)
                                            var sample = 1
                                            while (maxOf(opts.outWidth, opts.outHeight) /
                                                (sample * 2) >= maxPx) sample *= 2
                                            android.graphics.BitmapFactory.decodeFile(
                                                bgPath, android.graphics.BitmapFactory
                                                    .Options().apply {
                                                        inSampleSize = sample })
                                        }
                                    }.getOrNull()
                                }
                        }
                        val bmp = bgBmp
                        // Background art runs full-bleed under the
                        // system bars, like every screen background:
                        // clipping it to the safe area left the
                        // status/navigation strips on a different
                        // layer, which read as light bands at the
                        // top and bottom. Only App content below is
                        // safe-padded. (The first safeDrawingPadding
                        // also consumed the insets, so App's own
                        // padding silently did nothing.)
                        Box(Modifier.fillMaxSize()) {
                        if (bmp != null) {
                            Image(bmp.asImageBitmap(), null,
                                Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop)
                            Box(Modifier.fillMaxSize()
                                .background(Bg.copy(alpha = 0.82f)))
                        } else if (Settings.bgStyle != "Plain") {
                            // Designed background (default Cinematic
                            // Glow): layered gradient + two soft glows
                            // + faint diagonal sheen. Static Canvas =
                            // zero per-frame cost, smooth even weak.
                            val glow = when (Settings.bgStyle) {
                                "Midnight" -> Color(0xFF6E6E6E)
                                "Cinema" -> Color(0xFFD9A441)
                                "Music" -> Color(0xFF8A7A5C)
                                "Forest" -> Color(0xFFB08D4A)
                                "Sunset" -> Color(0xFFC98F2E)
                                else -> Amber
                            }
                            val mid = when (Settings.bgStyle) {
                                "Midnight" -> Color(0xFF141A26)
                                "Cinema" -> Color(0xFF2A1010)
                                "Music" -> Color(0xFF1E1232)
                                "Forest" -> Color(0xFF10241A)
                                "Sunset" -> Color(0xFF2E1A0E)
                                else -> Color(0xFF2A1E10)
                            }
                            Canvas(Modifier.fillMaxSize()) {
                                drawRect(Brush.verticalGradient(listOf(
                                    Bg, mid, Bg)))
                                drawCircle(
                                    Brush.radialGradient(listOf(
                                        glow.copy(alpha = 0.30f),
                                        Color.Transparent)),
                                    radius = size.minDimension * 0.85f,
                                    center = Offset(size.width * 0.88f,
                                        size.height * 0.04f))
                                drawCircle(
                                    Brush.radialGradient(listOf(
                                        glow.copy(alpha = 0.16f),
                                        Color.Transparent)),
                                    radius = size.minDimension * 0.7f,
                                    center = Offset(size.width * 0.02f,
                                        size.height * 0.98f))
                                drawRect(Brush.linearGradient(listOf(
                                    Color.Transparent,
                                    Color.White.copy(alpha = 0.045f),
                                    Color.Transparent),
                                    start = Offset(0f, size.height),
                                    end = Offset(size.width, 0f)))
                            }
                        }
                        }
                        Box(Modifier.fillMaxSize().safeDrawingPadding()) { App(coldStart) }
                        // Film-entry loading: Main window only,
                        // cleared before PlayerActivity starts.
                        FilmEntryHost()
                        // App-opening loading screen: chic logo
                        // splash over Home while it loads; fades
                        // out as soon as ready, simpler/shorter
                        // on weak devices. Fresh cold open ONLY
                        // (v2.6.9 rule kept): skipped on warm
                        // return, same-process recreation and
                        // process-death task restore. The saver
                        // stops a restored bundle from reviving
                        // it when it should skip, or killing it
                        // on a fresh cold open.
                        var splash by rememberSaveable(
                            stateSaver = coldOnlySaver(playIntro)) {
                            mutableStateOf(playIntro &&
                                !WarmReturn.splashDone) }
                        LaunchedEffect(splash) {
                            if (!splash) {
                                WarmReturn.splashDone = true
                                return@LaunchedEffect
                            }
                            kotlinx.coroutines.delay(when {
                                !Settings.animations -> 300L
                                Perf.tier <= 0 -> 1500L
                                else -> 1750L })
                            splash = false
                        }
                        // Opaque exit, no fade/scale ghost over
                        // the picker (v2.7.7): splash stays solid
                        // until it leaves in one clean swap.
                        AnimatedVisibility(visible = splash,
                            exit = fadeOut(tween(1))) {
                            Box(Modifier.fillMaxSize()
                                .clickable(
                                    interactionSource = remember {
                                        MutableInteractionSource() },
                                    indication = null,
                                    // Exit ghost must not swallow
                                    // the first Home/Who tap.
                                    enabled = splash) {
                                    splash = false }) {
                                SebSplash()
                            }
                        }
                    }
                }
            }
        }
    }
}

fun playVideos(ctx: android.content.Context, videos: List<VideoItem>, startIndex: Int) {
    // Central media-permission gate: every library play path
    // (Home, Media, search, lists) funnels through here.
    if (!Profile.can("media")) {
        android.widget.Toast.makeText(ctx,
            "Media is off for this profile",
            android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    val from = (startIndex - 50).coerceAtLeast(0)
    val window = videos.subList(from, (startIndex + 51).coerceAtMost(videos.size))
    videos.getOrNull(startIndex)?.let {
        Store.recordHistory(ctx, it.uri.toString(), it.title)
        DiagnosticsLog.player(ctx, "play " + it.title +
            (if (it.isEpisode) " " + (it.show ?: "") +
                " S${it.season}E${it.episode}" else ""))
    }
    val intent = Intent(ctx, PlayerActivity::class.java).apply {
        putStringArrayListExtra("uris", ArrayList(window.map { it.uri.toString() }))
        putStringArrayListExtra("titles", ArrayList(window.map {
            if (it.year != null && !it.isEpisode) "${it.title}  •  ${it.year}" else it.title }))
        // Exact achievement kind per item (library classification +
        // manual overrides), so finished items never rely on a guess.
        val overrides = Store.kindOverrides(ctx)
        putStringArrayListExtra("kinds", ArrayList(window.map { v ->
            when (overrides[v.uri.toString()]) {
                "library" -> if (v.isEpisode) "episode" else "movie"
                "videos" -> "video"
                else -> when (classify(v, Settings.movieMinMinutes)) {
                    Kind.Movie -> "movie"; Kind.Series -> "episode"; Kind.Video -> "video"
                }
            }
        }))
        putExtra("index", startIndex - from)
    }
    val entryVideo = videos.getOrNull(startIndex)
    FilmEntry.begin(entryVideo?.title ?: "SeB Player",
        entryVideo) { ctx.startActivity(intent) }
}

fun playStream(ctx: android.content.Context, url: String, title: String,
               vault: Boolean = false) {
    // Streams/downloads count as last-played too (hero/Continue
    // resolve them back to the library item by title when the
    // file lands in the library). Vault playback is never
    // recorded anywhere.
    if (!vault) {
        Store.recordHistory(ctx, url, title)
        DiagnosticsLog.player(ctx, "play stream " + title)
    }
    val intent = Intent(ctx, PlayerActivity::class.java).apply {
        putStringArrayListExtra("uris", arrayListOf(url))
        putStringArrayListExtra("titles", arrayListOf(title))
        putExtra("index", 0)
        putExtra("vault", vault)
    }
    if (vault) ctx.startActivity(intent)
    else FilmEntry.begin(title, null) {
        ctx.startActivity(intent) }
}

object ThumbCache {
    // Cap concurrent poster/frame work so scrolling doesn't spawn dozens
    // of network fetches + MediaMetadataRetrievers at once.
    val gate = kotlinx.coroutines.sync.Semaphore(Perf.imageConcurrency)
    // Sized by KB, not entry count, so 4K frames can't OOM the app.
    val cache = object : android.util.LruCache<Long, Bitmap>(Perf.imageCacheKb) {
        override fun sizeOf(k: Long, v: Bitmap) = v.byteCount / 1024
    }
    val posters = object : android.util.LruCache<String, Bitmap>(Perf.imageCacheKb) {
        override fun sizeOf(k: String, v: Bitmap) = v.byteCount / 1024
    }
}

/** One motion language (v2.6.4, Shehab: animations everywhere).
 *  Durations adapt: weak device/Performance = shorter + fade-only,
 *  strong = full slide+fade. User animations toggle still wins. */
object Motion {
    /** The one duration scaler: user toggle off = 0; weak tier
     *  = half (never 0 while the toggle is on), low-end = ~0.72x,
     *  normal/strong = full. Every hardcoded tween should go
     *  through here instead of inventing its own tier gate. */
    fun ms(normal: Int): Int = when {
        !Settings.animations -> 0
        // v2.8.0 trial: halving on weak tier read as
        // 'animation too fast' — keep near-full duration,
        // smoothness comes from fewer effects, not speed.
        Perf.tier <= 0 -> (normal * 85 / 100).coerceAtLeast(160)
        Perf.tier == 1 -> (normal * 92 / 100).coerceAtLeast(180)
        else -> normal
    }
    val screenMs: Int get() = ms(420)
    /** Weak tier: fade (high alpha floor) instead of slide/scale. */
    val fadeOnly: Boolean get() = Perf.tier <= 0
}

/** Entrance slide+fade whenever [key] changes (tab switches inside
 *  Books/Music etc.). Single composition: no ghosting/overlap. */
@Composable
fun Modifier.screenEnter(key: Any, direction: Int = 1): Modifier {
    if (!Settings.animations) return this
    val anim = remember(key) {
        androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(key) {
        anim.snapTo(0f)
        anim.animateTo(1f, tween(Motion.screenMs,
            easing = androidx.compose.animation.core.FastOutSlowInEasing))
    }
    return this.then(Modifier.graphicsLayer {
        // No ghost entrance (v2.7.2 audit): the old 0.55 alpha
        // floor + 44dp slide left the incoming screen washed
        // out over the background with a bare strip at the
        // edge. Alpha now stays >= 0.88 (weak: fade only from
        // 0.82), and a short 24dp slide carries the motion.
        // Single composition: the old screen is already gone,
        // so nothing can ghost through.
        // v2.7.4: fully opaque entrance. Any alpha < 1 let the
        // themed backdrop/previous content ghost through on the
        // weak GPU (Arcade/Home/Media transition overlap).
        // Visible entrance over the opaque Bg behind it: fade +
        // slide + slight scale. The old alpha=1/24dp (0 on weak
        // tier) read as "no animation at all" on the trial phone.
        alpha = 0.25f + 0.75f * anim.value
        val slide = if (Motion.fadeOnly) 14.dp else 44.dp
        translationX = (1f - anim.value) * slide.toPx() *
            if (direction < 0) -1f else 1f
        scaleX = 0.985f + 0.015f * anim.value
        scaleY = scaleX
    })
}

/** Staggered card entrance (v2.7.2 animations): fade + a
 *  short rise, delayed by [index] (capped). Single
 *  composition, draw-layer only — no ghost/overlap. Weak
 *  devices (Motion.fadeOnly) get fade only and a shorter
 *  stagger; animations off = instant (reduced motion). */
@Composable
fun Modifier.sebEnter(index: Int = 0): Modifier {
    if (!Settings.animations) return this
    val anim = remember(index) {
        androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(index) {
        val stagger = if (Motion.fadeOnly) 24L else 38L
        kotlinx.coroutines.delay(
            (index.coerceIn(0, 6) * stagger))
        anim.animateTo(1f, tween(
            Motion.ms(300),
            easing = androidx.compose.animation.core
                .FastOutSlowInEasing))
    }
    return this.then(Modifier.graphicsLayer {
        // Alpha floor 0.86: cards used to sit fully invisible
        // (alpha 0 + stagger delay = dead space that then
        // ghosted in). They now read from the first frame.
        alpha = anim.value
        translationY = (1f - anim.value) *
            (if (Motion.fadeOnly) 10.dp else 22.dp).toPx()
        scaleX = 0.97f + 0.03f * anim.value
        scaleY = scaleX
    })
}

/** Calm press feedback: gentle scale down while pressed (~180ms). */
@Composable
fun Modifier.pressScale(interaction: MutableInteractionSource): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && Settings.animations) 0.97f else 1f,
        animationSpec = tween(Motion.ms(180)), label = "pressScale")
    return this.scale(scale)
}

private fun isMostlyBlack(b: Bitmap): Boolean {
    var dark = 0; var total = 0
    val stepX = (b.width / 8).coerceAtLeast(1)
    val stepY = (b.height / 8).coerceAtLeast(1)
    var x = 0
    while (x < b.width) {
        var y = 0
        while (y < b.height) {
            val px = b.getPixel(x, y)
            val lum = (android.graphics.Color.red(px) +
                android.graphics.Color.green(px) +
                android.graphics.Color.blue(px)) / 3
            if (lum < 14) dark++
            total++; y += stepY
        }
        x += stepX
    }
    return total > 0 && dark * 100 / total >= 92
}

/** A frame from ~25% into the video (not the black first seconds). */
private fun frameAt25(ctx: android.content.Context, video: VideoItem): Bitmap? {
    val dir = java.io.File(ctx.filesDir, "frames").apply { mkdirs() }
    val disk = java.io.File(dir, "${video.id}.jpg")
    if (disk.exists() && disk.length() > 0) {
        Avatar.load(disk, Perf.imageMaxPx)?.let { return it }
        runCatching { disk.delete() }
    }
    fun scale(raw: Bitmap?): Bitmap? = raw?.let {
        val sc = Perf.imageMaxPx.toFloat() / maxOf(it.width, it.height)
        if (sc < 1f) Bitmap.createScaledBitmap(it,
            (it.width * sc).toInt().coerceAtLeast(1),
            (it.height * sc).toInt().coerceAtLeast(1), true) else it
    }
    var bmp: Bitmap? = null
    if (android.os.Build.VERSION.SDK_INT >= 29) bmp = scale(runCatching {
        ctx.contentResolver.loadThumbnail(video.uri,
            android.util.Size(Perf.imageMaxPx * 2 / 3, Perf.imageMaxPx), null)
    }.getOrNull())
    if (bmp == null && !Perf.frameExtraction) {
        // Weakest tier: disk/loadThumbnail only, no retriever frames
        // competing with scroll.
        return null
    }
    if (bmp == null) {
        val retriever = android.media.MediaMetadataRetriever()
        try {
            retriever.setDataSource(ctx, video.uri)
            retriever.embeddedPicture?.let { bytes ->
                bmp = scale(android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
            }
            if (bmp == null) {
                val durMs = retriever.extractMetadata(
                    android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    ?: video.durationMs
                for (pct in listOf(25L, 10L, 50L, 75L, 5L)) {
                    val atUs = if (durMs > 0) durMs * pct * 10 else 0L
                    bmp = scale(retriever.getFrameAtTime(atUs,
                        android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: retriever.getFrameAtTime(atUs,
                            android.media.MediaMetadataRetriever.OPTION_CLOSEST))
                    if (bmp != null && !isMostlyBlack(bmp)) break
                    if (bmp != null) bmp = null // black frame: try next %
                }
            }
        } catch (e: Exception) { } finally {
            try { retriever.release() } catch (e: Exception) { }
        }
    }
    bmp?.let { b -> runCatching {
        val tmp = java.io.File(disk.absolutePath + ".tmp")
        tmp.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        tmp.renameTo(disk)
    } }
    return bmp
}

@Composable
fun Thumb(video: VideoItem, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var bmp by remember(video.id) { mutableStateOf(ThumbCache.cache.get(video.id)) }
    LaunchedEffect(video.id) {
        if (bmp == null) {
            bmp = withContext(Dispatchers.IO) {
                try {
                    ThumbCache.gate.withPermit {
                        ((if (Build.VERSION.SDK_INT >= 29) {
                            runCatching { ctx.contentResolver.loadThumbnail(video.uri, Size(Perf.imageMaxPx * 2 / 3, Perf.imageMaxPx), null) }.getOrNull()
                        } else null) ?: frameAt25(ctx, video))
                            ?.also { ThumbCache.cache.put(video.id, it) }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; null }
            }
        }
    }
    Box(modifier.background(Color(0xFF17171B))) {
        bmp?.let {
            FittedArtwork(it, Modifier.fillMaxSize())
        } ?: GeneratedCover(video.title, Modifier.fillMaxSize())
    }
}

/**
 * Uniform 2:3 card cover: real poster when found (cached on-device, fetched
 * in background), otherwise a video frame, otherwise a calm generated cover
 * with the clean title. Same size in every state, so rows never jump.
 */
/** Cover collage from contents (folder/playlist/series without art). */
@Composable
fun CollageCover(videos: List<VideoItem>, title: String,
                 modifier: Modifier = Modifier) {
    val picks = videos.distinctBy { it.id }.take(4)
    Box(modifier.background(Color(0xFF17171B))) {
        when {
            picks.isEmpty() -> GeneratedCover(title, Modifier.fillMaxSize())
            picks.size == 1 -> Thumb(picks[0], Modifier.fillMaxSize())
            else -> Column(Modifier.fillMaxSize()) {
                Row(Modifier.weight(1f)) {
                    Thumb(picks[0], Modifier.weight(1f).fillMaxHeight())
                    if (picks.size > 1)
                        Thumb(picks[1], Modifier.weight(1f).fillMaxHeight())
                }
                if (picks.size > 2) Row(Modifier.weight(1f)) {
                    Thumb(picks[2], Modifier.weight(1f).fillMaxHeight())
                    if (picks.size > 3)
                        Thumb(picks[3], Modifier.weight(1f).fillMaxHeight())
                    else Box(Modifier.weight(1f).fillMaxHeight()
                        .background(Color(0xFF232027)))
                }
            }
        }
    }
}

@Composable
fun CardPoster(video: VideoItem?, title: String, year: Int?, type: String,
               modifier: Modifier = Modifier, fetchPoster: Boolean = true,
               collage: List<VideoItem> = emptyList()) {
    val ctx = LocalContext.current
    val key = "$type|${Poster.normalize(title)}|${year ?: ""}|${title.hashCode()}"
    var poster by remember(key) { mutableStateOf(ThumbCache.posters.get(key)) }
    var frame by remember(video?.id) {
        mutableStateOf(video?.let { ThumbCache.cache.get(it.id) })
    }
    LaunchedEffect(key) {
        // Retry: prefetch may land the poster after this card's first
        // attempt; initials must not stick for the whole session.
        var attempt = 0
        while (poster == null && attempt < 4) {
            poster = withContext(Dispatchers.IO) {
                try {
                    Poster.cached(ctx, type, title, year)
                        // No image gate held during the network search:
                        // Poster.fetch caps its own concurrency and the
                        // gate stays free for frame extraction.
                        ?: if (fetchPoster) Poster.fetch(ctx, type, title, year)
                        else null
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; null }
            }?.also { ThumbCache.posters.put(key, it) }
            if (poster == null) {
                attempt++
                kotlinx.coroutines.delay(2500L * attempt)
            }
        }
    }
    LaunchedEffect(video?.id, poster) {
        if (frame == null && video != null && poster == null) {
            // Frame in parallel with poster fetch: cards must show a
            // real frame thumbnail immediately, not letters for seconds.
            frame = withContext(Dispatchers.IO) {
                try {
                    ThumbCache.gate.withPermit {
                        frameAt25(ctx, video)?.also { ThumbCache.cache.put(video.id, it) }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; null }
            }
        }
    }
    Box(modifier.background(Brush.verticalGradient(
        listOf(Card, Bg)))) {
        val bmp = poster ?: frame
        if (bmp != null) {
            // Crossfade frame -> poster: no pop-in/flicker.
            androidx.compose.animation.Crossfade(
                targetState = bmp,
                animationSpec = tween(
                    Motion.ms(220)),
                label = "posterFade") { art ->
                FittedArtwork(art, Modifier.fillMaxSize())
            }
            if (poster == null) {
                // Frame fallback: soft gradient only. No title text here —
                // it overlapped the type badge; title sits below the card.
                Box(Modifier.fillMaxSize().background(
                    Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.35f)))))
            }
        } else if (collage.size >= 2) {
            CollageCover(collage, title, Modifier.fillMaxSize())
        } else {
            GeneratedCover(title, Modifier.fillMaxSize(),
                subtitle = year?.toString())
        }
    }
}

/** Rating on every card: cache first, then proactive fetch+cache in
 *  background. Retries the cache a few times so a rating landed by
 *  prefetch after this card composed still appears. Null until
 *  known — no fake ratings. Returns rating to its source label. */
@Composable
fun rememberCachedRatingInfo(type: String, title: String,
                             year: Int?): Pair<String, String>? {
    val ctx = LocalContext.current
    var info by remember(type, title, year) {
        mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(type, title, year) {
        var attempt = 0
        while (info == null && attempt < 4) {
            info = withContext(Dispatchers.IO) {
                runCatching {
                    val meta = Poster.cachedMeta(ctx, type, title, year)
                        ?.takeIf { !it.rating.isNullOrBlank() }
                        ?: if (attempt == 0)
                            Poster.meta(ctx, type, title, year) else null
                    meta?.rating
                        ?.takeIf { (it.toDoubleOrNull() ?: 0.0) > 0 }
                        ?.let { it to meta.ratingSource.ifBlank { "IMDb" } }
                }.getOrNull()
            }
            if (info == null) {
                attempt++
                kotlinx.coroutines.delay(2000L * attempt)
            }
        }
    }
    return info
}

/** Direct-on-card rating with its real source label, e.g. "★ 8.5 IMDb". */
@Composable
fun RatingBadge(rating: String, source: String = "IMDb",
                modifier: Modifier = Modifier) {
    Surface(color = Color.Black.copy(alpha = 0.68f),
        shape = RoundedCornerShape(8.dp), modifier = modifier) {
        Row(Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Star, null, tint = Amber,
                modifier = Modifier.size(11.dp))
            Spacer(Modifier.width(3.dp))
            Text("$rating $source", color = Color.White, fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun VideoCard(video: VideoItem, kind: Kind = Kind.Movie, onKindChanged: () -> Unit = {}, modifier: Modifier = Modifier, pinnedFooter: Boolean = false, onClick: () -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val prog = remember(video.uri, tick) { Store.progress(ctx, video.uri.toString()) }
    val isFav = remember(video.uri, tick) { Store.favorites(ctx).contains(video.uri.toString()) }
    val isWatched = remember(video.uri, tick) { Store.isWatched(ctx, video.uri.toString()) }
    val inWatchlist = remember(video.uri, tick) { Store.watchlist(ctx).contains(video.uri.toString()) }
    var menu by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    // modifier lets grid/row callers pass fillMaxHeight so every
    // card in a row shares one height; the meta line is pinned to
    // the bottom (Spacer weight) under a fixed 2-line title block,
    // so posters, titles and meta align across the whole row/rail
    // instead of each card ending at a different height.
    Column(modifier.pressScale(interaction)
        .combinedClickable(interactionSource = interaction, indication = null,
            onClick = onClick, onLongClick = { menu = true })) {
        Box(Modifier.fillMaxWidth()
            .aspectRatio(2f / 3f)
            .clip(RoundedCornerShape(16.dp))) {
            CardPoster(video, if (video.isEpisode) video.show ?: video.title
                    else video.title, video.year,
                if (video.isEpisode) "series" else "movie", Modifier.fillMaxSize(),
                fetchPoster = kind != Kind.Video)
            Surface(color = Color.Black.copy(alpha = 0.55f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp)) {
                Text(when (kind) { Kind.Movie -> "Movie"; Kind.Series -> "Series"; Kind.Video -> "Video" },
                    color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
            }
            Surface(color = Color.Black.copy(alpha = 0.45f), shape = RoundedCornerShape(8.dp),
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                    .clickable { menu = true }) {
                Icon(Icons.Outlined.MoreVert, "More options", tint = Color.White,
                    modifier = Modifier.padding(3.dp).size(15.dp))
            }
            Row(Modifier.align(Alignment.TopEnd).padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (kind != Kind.Video) {
                    rememberCachedRatingInfo(
                        if (video.isEpisode) "series" else "movie",
                        if (video.isEpisode) video.show ?: video.title
                        else video.title, video.year)?.let {
                        RatingBadge(it.first, it.second)
                    }
                }
                if (isFav) {
                    Surface(color = Color.Black.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(8.dp)) {
                        Icon(Icons.Outlined.Favorite, "Favorite", tint = Amber,
                            modifier = Modifier.padding(3.dp).size(14.dp))
                    }
                }
            }
            if (prog != null && prog.durMs > 0 &&
                prog.posMs > prog.durMs / 50 && prog.posMs < prog.durMs * 19 / 20) {
                Surface(color = Amber, shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)) {
                    Text("Resume", color = Color.Black, fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                }
            }
            if (prog != null && prog.durMs > 0) {
                LinearProgressIndicator(
                    progress = { (prog.posMs.toFloat() / prog.durMs).coerceIn(0f, 1f) },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(5.dp),
                    color = Amber, trackColor = Color.White.copy(alpha = 0.25f)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(video.title, color = TextMain, fontSize = 13.sp, lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis,
                style = androidx.compose.ui.text.TextStyle(
                    platformStyle = androidx.compose.ui.text.PlatformTextStyle(
                        includeFontPadding = false),
                    lineBreak = androidx.compose.ui.text.style.LineBreak.Heading),
                modifier = Modifier.fillMaxWidth().padding(end = 2.dp))
        }
        if (pinnedFooter) Spacer(Modifier.weight(1f))
        Box(Modifier.fillMaxWidth().heightIn(min = 18.dp),
            contentAlignment = Alignment.CenterStart) {
            Text(listOfNotNull(video.year?.toString(), fmtDuration(video.durationMs),
                fmtSize(video.sizeBytes)).joinToString(" • "),
                color = TextMuted, fontSize = 12.sp, lineHeight = 15.sp,
                maxLines = 1, minLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(end = 2.dp))
        }
    }
    if (menu) {
        val scope2 = androidx.compose.runtime.rememberCoroutineScope()
        var subResults by remember(video.id) { mutableStateOf<List<SubtitleResult>>(emptyList()) }
        var subStatus by remember(video.id) { mutableStateOf("") }
        var subLang by remember(video.id) { mutableStateOf(
            SubtitleMemory.code3For(Settings.prefSubLang,
                SubtitleMemory.selected(ctx, video.uri.toString())
                    ?.language)) }
        var showAllSubLangs by remember(video.id) { mutableStateOf(false) }
        var subLangQuery by remember(video.id) { mutableStateOf("") }
        fun searchSubs(code: String) {
            subLang = code
            // Searching one film in Arabic must not rewrite the
            // global English default (Settings choice row owns it).
            val name = SubtitleLanguages.firstOrNull { it.first == code }
                ?.third ?: code.uppercase()
            subStatus = "Searching $name subtitles…"; subResults = emptyList()
            scope2.launch {
                try { subResults = SubtitleDownloader.search(
                        ctx, video.uri.toString(), video.title, code)
                    subStatus = if (subResults.isEmpty())
                        "No $name subtitles found" else "" }
                catch (e: Exception) { subStatus = e.message ?: "Search failed" } }
        }
        var confirmDelete by remember { mutableStateOf(false) }
        ModalBottomSheet(onDismissRequest = { menu = false }, containerColor = Card) {
            Column(Modifier.fillMaxWidth().heightIn(max = 660.dp)
                .verticalScroll(androidx.compose.foundation.rememberScrollState())
                .padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                Text(video.title, color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                Text(listOfNotNull(video.year?.toString(), fmtDuration(video.durationMs), fmtSize(video.sizeBytes))
                    .joinToString(" • "), color = TextMuted, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                @Composable fun Group(t: String) {
                    Text(t, color = Amber, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)) }
                @Composable fun Row(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, act: () -> Unit) {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { act() }
                        .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, null, tint = Amber, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(12.dp)); Text(label, color = TextMain, fontSize = 15.sp) } }
                Spacer(Modifier.height(10.dp))
                // Quick actions (long-press a film card): four equal
                // cells — Resume/Play, Subtitles, Favorite, Vault.
                Row(Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    @Composable
                    fun RowScope.Quick(icon: androidx.compose.ui.graphics.vector.ImageVector,
                              label: String, filled: Boolean = false,
                              act: () -> Unit) {
                        Column(Modifier.weight(1f).height(68.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (filled) Amber else Bg)
                            .border(1.dp, GoldBorder, RoundedCornerShape(14.dp))
                            .clickable { act() }
                            .padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center) {
                            Icon(icon, label,
                                tint = if (filled) Color.Black else Amber,
                                modifier = Modifier.size(22.dp))
                            Spacer(Modifier.height(4.dp))
                            Text(label, maxLines = 1,
                                color = if (filled) Color.Black else TextMain,
                                fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Quick(Icons.Outlined.PlayArrow,
                        if (prog != null && prog.posMs > 0) "Resume" else "Play",
                        filled = true) { menu = false; onClick() }
                    Quick(Icons.Outlined.Subtitles, "Subtitles") {
                        searchSubs(subLang) }
                    Quick(if (isFav) Icons.Outlined.Favorite
                            else Icons.Outlined.FavoriteBorder,
                        if (isFav) "Favorited" else "Favorite") {
                        Store.toggleFavorite(ctx, video.uri.toString()); tick++ }
                    if (Profile.can("vault"))
                    Quick(Icons.Outlined.Lock, "Add to Vault") {
                        menu = false
                        VaultOpenRequest.request(video.uri, video.title) }
                }
                Group("Play")
                Row(Icons.Outlined.RestartAlt, "Play from start") {
                    Store.saveProgress(ctx, video.uri.toString(), 0, video.durationMs, video.title)
                    menu = false; onClick() }
                Row(Icons.Outlined.Headphones, "Play as audio") {
                    MusicPlayer.play(ctx, Song(video.id, video.title, "Video audio", "", video.durationMs, video.uri))
                    menu = false }
                Row(Icons.Outlined.QueueMusic, "Add to queue / play next") {
                    val prefs = ctx.getSharedPreferences("seb_queue", android.content.Context.MODE_PRIVATE)
                    val cur = prefs.getString("queue", "") ?: ""
                    prefs.edit().putString("queue", (cur.split(',') + video.uri.toString())
                        .filter { it.isNotBlank() }.distinct().joinToString(",")).apply()
                    subStatus = "Added to queue ✓" }
                Group("Subtitles — all languages")
                SebChipFlow(Modifier.fillMaxWidth()) {
                    (listOf("eng", "ara") + subLang).distinct().forEach { code ->
                        val label = SubtitleLanguages
                            .firstOrNull { it.first == code }?.third
                            ?: code.uppercase()
                        FilterChip(modifier = Modifier.heightIn(min = 48.dp), selected = subLang == code,
                            onClick = { searchSubs(code) },
                            label = { Text(label, maxLines = 1) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Amber,
                                selectedLabelColor = Color.Black,
                                labelColor = TextMain))
                    }
                    FilterChip(modifier = Modifier.heightIn(min = 48.dp), selected = showAllSubLangs,
                        onClick = { showAllSubLangs = !showAllSubLangs },
                        label = { Text("All languages", maxLines = 1) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Amber,
                            selectedLabelColor = Color.Black,
                            labelColor = TextMain))
                }
                if (showAllSubLangs) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = subLangQuery,
                        onValueChange = { subLangQuery = it },
                        singleLine = true,
                        placeholder = { Text("Search languages…",
                            color = TextMuted, maxLines = 1) },
                        leadingIcon = { Icon(Icons.Outlined.Search, null,
                            tint = TextMuted) },
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Amber,
                            unfocusedBorderColor = GoldBorder,
                            focusedTextColor = TextMain,
                            unfocusedTextColor = TextMain,
                            focusedContainerColor = Bg,
                            unfocusedContainerColor = Bg),
                        modifier = Modifier.fillMaxWidth())
                    SubtitleLanguages.filter {
                        subLangQuery.isBlank() ||
                            it.third.contains(subLangQuery, true) ||
                            it.first.contains(subLangQuery, true)
                    }.forEach { (code, _, label) ->
                        Row(if (subLang == code) Icons.Outlined.CheckCircle
                                else Icons.Outlined.Subtitles, label) {
                            showAllSubLangs = false; searchSubs(code) }
                    }
                }
                Row(Icons.Outlined.Download, "Download subtitles (" +
                    (SubtitleLanguages.firstOrNull { it.first == subLang }
                        ?.third ?: subLang.uppercase()) + ")") {
                    searchSubs(subLang) }
                if (subStatus.isNotBlank()) Text(subStatus, color = Amber, fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                subResults.take(8).forEach { r ->
                    Row(Icons.Outlined.Subtitles,
                        r.releaseName + "  •  %,d downloads".format(r.downloads) +
                        if (r.rating > 0) " • ★ %.1f".format(r.rating) else "") {
                        scope2.launch {
                            try { val f = SubtitleDownloader.download(ctx, r, video.uri.toString(), video.durationMs)
                                // Explicit library pick: persist it
                                // as this file's selection, or the
                                // English default/preference would
                                // override it on first play (an
                                // Arabic pick here used to survive
                                // only via the "latest" slot).
                                SubtitleMemory.rememberSelected(ctx,
                                    video.uri.toString(),
                                    SubtitleMemory.Selection(
                                        SubtitleMemory.SelectionKind
                                            .DOWNLOADED, r.languageId))
                                SubtitleMemory.remember(ctx,
                                    video.uri.toString(), f,
                                    r.languageId)
                                subStatus = "Subtitle saved for this file ✓" }
                            catch (e: Exception) { subStatus = "Download failed" } } } }
                Group("Library")
                Row(Icons.Outlined.Info, "Info") { menu = false; detail = true }
                Row(Icons.Outlined.PlaylistAdd, "Add to playlist") { menu = false; detail = true }
                Row(Icons.Outlined.Folder, "Video group: " + when (kind) {
                    Kind.Movie -> "Movies"; Kind.Series -> "Series"; Kind.Video -> "Videos" }) {
                    menu = false; detail = true }
                Group("Share & more")
                Row(Icons.Outlined.Share, "Share") {
                    runCatching { ctx.startActivity(android.content.Intent.createChooser(
                        android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "video/*"; putExtra(android.content.Intent.EXTRA_STREAM, video.uri)
                            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }, video.title)) }
                    menu = false }
                Row(Icons.Outlined.Delete, "Delete file") { confirmDelete = true }
                if (confirmDelete) {
                    Spacer(Modifier.height(8.dp))
                    Text("Delete this file from the device?", color = Color(0xFFFF8A80), fontSize = 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                            confirmDelete = false
                            subStatus = try {
                                if (ctx.contentResolver.delete(video.uri, null, null) > 0)
                                    "Deleted ✓" else "Android needs approval to delete — use Files app"
                            } catch (e: Exception) { "Android needs approval to delete — use Files app" }
                            onKindChanged()
                        }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF8A80),
                            contentColor = Color.Black)) { Text("Delete", fontWeight = FontWeight.SemiBold) }
                        OutlinedButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { confirmDelete = false }) { Text("Cancel", color = TextMain) }
                    }
                }
            }
        }
    }
    if (detail) {
        var meta by remember(video.id) { mutableStateOf<Poster.Meta?>(null) }
        var metaLoaded by remember(video.id) { mutableStateOf(false) }
        var fileInfo by remember(video.id) { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
        LaunchedEffect(video.id) {
            fileInfo = withContext(Dispatchers.IO) { probeFile(ctx, video) }
        }
        LaunchedEffect(video.id) {
            // Bounded wait: "Rating loading…" must always resolve to a
            // rating or an honest no-rating state, never hang forever
            // (e.g. a 2026 film the catalogs do not know yet).
            meta = kotlinx.coroutines.withTimeoutOrNull(25_000) {
                withContext(Dispatchers.IO) {
                    runCatching { Poster.meta(ctx,
                        if (video.isEpisode) "series" else "movie",
                        if (video.isEpisode) video.show ?: video.title
                        else video.title, video.year) }.getOrNull()
                }
            }
            metaLoaded = true
        }
        ModalBottomSheet(onDismissRequest = { detail = false }, containerColor = Card) {
            Column(Modifier.fillMaxWidth().heightIn(max = 640.dp)
                    .verticalScroll(androidx.compose.foundation.rememberScrollState())
                    .padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                Row {
                    Box(Modifier.width(84.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp))) {
                        CardPoster(video,
                            if (video.isEpisode) video.show ?: video.title
                            else video.title, video.year,
                            if (video.isEpisode) "series" else "movie", Modifier.fillMaxSize(),
                            fetchPoster = kind != Kind.Video)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(meta?.title?.ifBlank { null } ?: video.title.ifBlank { video.name },
                            color = TextMain, fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = 3,
                            overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(4.dp))
                        Text(listOfNotNull(
                            when (kind) { Kind.Movie -> "Movie"; Kind.Series -> "Series"; Kind.Video -> "Video" },
                            video.year?.toString(), fmtDuration(video.durationMs),
                            fmtSize(video.sizeBytes)).joinToString(" • "),
                            color = TextMuted, fontSize = 13.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (prog != null && prog.durMs > 0) {
                            Spacer(Modifier.height(4.dp))
                            Text("${(prog.posMs * 100 / prog.durMs)}% watched",
                                color = Amber, fontSize = 13.sp)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(cleanFolderName(video.folder), color = TextMuted, fontSize = 13.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Text(video.name, color = TextMuted, fontSize = 13.sp, maxLines = 2,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
                if (kind != Kind.Video && meta?.rating == null) {
                    Spacer(Modifier.height(12.dp))
                    Text(if (metaLoaded) "★ No rating found yet"
                         else "★ Rating loading…",
                        color = TextMuted, fontSize = 13.sp)
                }
                meta?.let { m ->
                    Spacer(Modifier.height(12.dp))
                    val bits = listOfNotNull(
                        m.rating?.let { "★ $it ${m.ratingSource}" },
                        m.genres.take(3).joinToString(", ").ifBlank { null })
                    if (bits.isNotEmpty()) Text(bits.joinToString("  •  "),
                        color = Amber, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    if (m.rating != null) Text(
                        "Rating source: ${m.ratingSource} (cached on this phone)",
                        color = TextMuted, fontSize = 12.sp)
                    m.overview?.takeIf { it.isNotBlank() }?.let {
                        Spacer(Modifier.height(6.dp))
                        // Synopsis collapsed (3 lines) + Read
                        // more/less: never the full wall of text,
                        // never a dead ellipsis (Shehab).
                        SebExpandableText(it, collapsedLines = 3)
                    }
                    if (m.cast.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        SebExpandableText(
                            "Cast: " + m.cast.joinToString(", "),
                            collapsedLines = 2)
                    }
                }
                if (kind != Kind.Video) {
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        meta?.imdbId?.takeIf { it.startsWith("tt") }?.let { id ->
                            OutlinedButton(onClick = {
                                runCatching { ctx.startActivity(android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse("https://www.imdb.com/title/$id/"))) }
                            }, modifier = Modifier.heightIn(min = 48.dp).weight(1f)
                                .heightIn(min = 48.dp)) {
                                Text("IMDb", color = Amber, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis) }
                        }
                        OutlinedButton(onClick = {
                            val q = android.net.Uri.encode(
                                "${video.title} ${video.year ?: ""} official trailer")
                            runCatching { ctx.startActivity(android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(
                                    "https://www.youtube.com/results?search_query=$q"))) }
                        }, modifier = Modifier.heightIn(min = 48.dp).weight(1f)
                            .heightIn(min = 48.dp)) {
                            Icon(Icons.Outlined.PlayCircle, null, tint = Amber,
                                modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Trailer", color = Amber, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (fileInfo.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    Text("File info", color = Amber, fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    fileInfo.forEach { (k, v) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            Text(k, color = TextMuted, fontSize = 13.sp,
                                modifier = Modifier.weight(0.38f))
                            Spacer(Modifier.width(10.dp))
                            Text(v, color = TextMain, fontSize = 13.sp,
                                modifier = Modifier.weight(0.62f))
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { detail = false; onClick() },
                        modifier = Modifier.heightIn(min = 48.dp).weight(1f)
                            .heightIn(min = 48.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Amber, contentColor = Color.Black)) {
                        Icon(Icons.Outlined.PlayArrow, null)
                        Text(if (prog != null && prog.posMs > 0) " Resume" else " Play",
                            fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(onClick = {
                        Store.toggleFavorite(ctx, video.uri.toString()); tick++
                    }, modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 56.dp)
                        .heightIn(min = 48.dp)) {
                        Icon(if (isFav) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                            "Favorite", tint = Amber)
                    }
                }
                Spacer(Modifier.height(10.dp))
                SebChipFlow(Modifier.fillMaxWidth()) {
                    FilterChip(selected = isWatched, onClick = {
                        Store.setWatched(ctx, video.uri.toString(), !isWatched)
                        if (!isWatched) Achievements.recordWatched(ctx,
                            video.uri.toString(), when (kind) {
                                Kind.Movie -> "movie"; Kind.Series -> "episode"
                                Kind.Video -> "video" })
                        tick++
                    }, label = { Text("Watched") },
                        leadingIcon = { Icon(Icons.Outlined.Visibility, null,
                            modifier = Modifier.heightIn(min = 48.dp).size(16.dp)) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Amber, selectedLabelColor = Color.Black,
                            selectedLeadingIconColor = Color.Black,
                            labelColor = TextMuted, containerColor = Bg))
                    FilterChip(selected = inWatchlist, onClick = {
                        Store.toggleWatchlist(ctx, video.uri.toString()); tick++
                    }, label = { Text("Watchlist") },
                        leadingIcon = { Icon(Icons.Outlined.Bookmark, null,
                            modifier = Modifier.heightIn(min = 48.dp).size(16.dp)) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Amber, selectedLabelColor = Color.Black,
                            selectedLeadingIconColor = Color.Black,
                            labelColor = TextMuted, containerColor = Bg))
                }
                val detailLists = Store.lists(ctx)
                if (detailLists.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("Add to list", color = TextMuted, fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    SebChipFlow {
                        detailLists.keys.forEach { listName ->
                            FilterChip(modifier = Modifier.heightIn(min = 48.dp), selected = detailLists[listName]?.contains(video.uri.toString()) == true,
                                onClick = {
                                    val cur = Store.lists(ctx).toMutableMap()
                                    val items = (cur[listName] ?: emptyList()).toMutableList()
                                    if (items.contains(video.uri.toString())) items.remove(video.uri.toString())
                                    else items.add(video.uri.toString())
                                    cur[listName] = items; Store.saveLists(ctx, cur); tick++
                                }, label = { Text(listName) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Amber, selectedLabelColor = Color.Black,
                                    labelColor = TextMuted, containerColor = Bg))
                        }
                    }
                }
                if (kind != Kind.Series) {
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = {
                        Store.setKindOverride(ctx, video.uri.toString(),
                            if (kind == Kind.Video) "library" else "videos")
                        detail = false; onKindChanged()
                    }, modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth()) {
                        Text(if (kind == Kind.Video) "Move to Movies" else "Move to Videos",
                            color = TextMuted)
                    }
                }
            }
        }
    }
}

/** Resolution/codec/tracks via MediaExtractor; best-effort, IO thread. */
fun probeFile(ctx: android.content.Context, video: VideoItem): List<Pair<String, String>> {
    val out = mutableListOf<Pair<String, String>>()
    out.add("Size" to fmtSize(video.sizeBytes))
    out.add("Duration" to fmtDuration(video.durationMs))
    if (video.isEpisode) out.add("Episode" to "Season ${video.season} • Episode ${video.episode}")
    try {
        val ex = android.media.MediaExtractor()
        ex.setDataSource(ctx, video.uri, null)
        var audio = 0; var subs = 0
        val audioLangs = mutableListOf<String>(); val subLangs = mutableListOf<String>()
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            val mime = f.getString(android.media.MediaFormat.KEY_MIME) ?: continue
            val lang = f.getString(android.media.MediaFormat.KEY_LANGUAGE)
            when {
                mime.startsWith("video/") -> {
                    val w = runCatching { f.getInteger(android.media.MediaFormat.KEY_WIDTH) }.getOrNull()
                    val h = runCatching { f.getInteger(android.media.MediaFormat.KEY_HEIGHT) }.getOrNull()
                    if (w != null && h != null) out.add("Resolution" to "${w}×${h}")
                    out.add("Video codec" to mime.removePrefix("video/").uppercase())
                }
                mime.startsWith("audio/") -> { audio++; lang?.let { audioLangs.add(it) } }
                mime.startsWith("text/") || mime.contains("subtitle") -> {
                    subs++; lang?.let { subLangs.add(it) }
                }
            }
        }
        ex.release()
        if (audio > 0) out.add("Audio tracks" to
            "$audio" + if (audioLangs.isNotEmpty()) " (${audioLangs.joinToString(", ")})" else "")
        if (subs > 0) out.add("Subtitle tracks" to
            "$subs" + if (subLangs.isNotEmpty()) " (${subLangs.joinToString(", ")})" else "")
    } catch (e: Exception) { }
    if (video.path.isNotBlank()) out.add("Folder" to video.path)
    out.add("File name" to video.name)
    if (video.dateAdded > 0) out.add("Added" to
        java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.ENGLISH)
            .format(java.util.Date(video.dateAdded * 1000)))
    return out
}

object ShortcutOpenRequest {
    var seq by mutableIntStateOf(0); private set
    var dest by mutableStateOf("newhome"); private set
    fun request(value: String) { dest = value; seq++ }
}

object MusicOpenRequest {
    var seq by mutableIntStateOf(0)
        private set
    fun request() { seq++ }
}

enum class Tab { Home, Media, Folders }
enum class Sort { Recent, Name, Duration, Size }

/** rememberSaveable saver for enums (stored by name). On a
 *  cold start the bundle value is ignored for [coldValue]
 *  (Home/default sort); warm recreation restores it exactly. */
internal fun <T : Enum<T>> enumSaver(values: Array<T>,
        cold: Boolean = false, coldValue: T = values[0]) =
    androidx.compose.runtime.saveable.Saver<T, String>(
        save = { it.name },
        restore = { name ->
            if (cold) coldValue
            else values.firstOrNull { it.name == name }
                ?: values[0] })

/** Navigation saver (v2.7.0): warm recreation restores the
 *  saved-instance value exactly; a cold start (new process /
 *  reopen after close, bundle or not) ignores it and starts
 *  from [coldValue] — Home, no sub-screen, empty search. */
internal fun <T : Any> coldSaver(cold: Boolean, coldValue: T) =
    androidx.compose.runtime.saveable.Saver<T, T>(
        save = { it },
        restore = { if (cold) coldValue else it })

/** Nullable navigation saver; "" is the saved form of null
 *  (screen/show/folder ids are never empty). */
internal fun coldNullableSaver(cold: Boolean,
    coldValue: String? = null) =
    androidx.compose.runtime.saveable.Saver<String?, String>(
        save = { it ?: "" },
        restore = { saved ->
            if (cold) coldValue
            else saved.takeIf { it.isNotEmpty() } ?: coldValue })

/** Splash saver: the bundle never decides — a fresh cold
 *  open plays the intro, every restore/recreation skips it
 *  even if it was mid-splash when the activity died. */
internal fun coldOnlySaver(playIntro: Boolean) =
    androidx.compose.runtime.saveable.Saver<Boolean, Boolean>(
        save = { it }, restore = { playIntro })

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(coldStart: Boolean = false) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var granted by remember { mutableStateOf(hasPermission(ctx)) }
    var videos by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var documents by remember { mutableStateOf<List<DocItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    // Navigation restore (v2.6.9 warm return; v2.7.0 cold
    // goes Home): WARM (same process — back from chat, or
    // activity recreation) restores the exact tab/screen/
    // search from the saved-instance bundle, seeded by the
    // prefs snapshot when there is no bundle. COLD (new
    // process incl. process-death restore, or reopen after
    // closing) ignores bundle AND snapshot: Home tab, no
    // sub-screen/show/folder/settings, empty search. The
    // cold-aware savers enforce that even when Android hands
    // back a bundle. Explicit deep links (music/downloads/
    // torrent share) still open their target below, and
    // player/book/music progress still resumes via Continue
    // — only the navigation position resets.
    val snap = remember {
        if (coldStart) null else WarmReturn.readSnapshot(ctx) }
    val homeSort = Sort.entries.firstOrNull {
        it.name == Settings.defaultSort } ?: Sort.Recent
    var tab by rememberSaveable(
        stateSaver = enumSaver(Tab.entries.toTypedArray(),
            coldStart, Tab.Home)) {
        mutableStateOf(Tab.entries.firstOrNull {
            it.name == snap?.tab } ?: Tab.Home) }
    var query by rememberSaveable(
        stateSaver = coldSaver(coldStart, "")) {
        mutableStateOf(snap?.query ?: "") }
    var sort by rememberSaveable(
        stateSaver = enumSaver(Sort.entries.toTypedArray(),
            coldStart, homeSort)) {
        mutableStateOf(Sort.entries.firstOrNull {
            it.name == (snap?.sort?.takeIf { s -> s.isNotBlank() }
                ?: Settings.defaultSort) } ?: Sort.Recent) }
    var openShow by rememberSaveable(
        stateSaver = coldNullableSaver(coldStart)) {
        mutableStateOf<String?>(snap?.show) }
    var openFolder by rememberSaveable(
        stateSaver = coldNullableSaver(coldStart)) {
        mutableStateOf<String?>(snap?.folder) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var showSettings by rememberSaveable(
        stateSaver = coldSaver(coldStart, false)) {
        mutableStateOf(snap?.settings ?: false) }
    var settingsInitialTab by rememberSaveable(
        stateSaver = coldSaver(coldStart, "Home")) {
        mutableStateOf(snap?.settingsTab ?: "Home") }
    var sortAsc by rememberSaveable(
        stateSaver = coldSaver(coldStart, false)) {
        mutableStateOf(snap?.sortAsc ?: false) }
    var libraryFilter by rememberSaveable(
        stateSaver = coldSaver(coldStart, "All")) {
        mutableStateOf(snap?.filter ?: "All") }
    var overrideTick by remember { mutableIntStateOf(0) }
    var showFilter by remember { mutableStateOf(false) }
    var showOnboarding by remember { mutableStateOf(!Settings.onboarded) }
    // New UI is THE home (trial 2026-12-16: "everything same"
    // because it was a hidden drawer tile over the old home).
    var moreScreen by rememberSaveable(
        stateSaver = coldNullableSaver(coldStart, "newhome")) {
        mutableStateOf<String?>(snap?.more ?: "newhome") }
    // Settings back stack (Tank trial 2026-12-18): entering a
    // section used to leave the mode for the old SettingsScreen
    // and system Back hard-coded "newhome", flipping the whole
    // UI. Now Settings is one host (SebSettingsHost) with an
    // explicit stack; leaving it returns to the exact mode
    // route it was opened from, and destinations opened from
    // inside Settings (cloud/backup/profiles/about/storage/
    // tutorials/editprofile) return to the host, not Home.
    var settingsOrigin by rememberSaveable(
        stateSaver = coldSaver(coldStart, "newhome")) {
        mutableStateOf("newhome") }
    var settingsStack by rememberSaveable(
        stateSaver = coldSaver(coldStart, "general")) {
        mutableStateOf("general") }
    var settingsReturnDest by rememberSaveable(
        stateSaver = coldSaver(coldStart, "")) {
        mutableStateOf("") }
    fun openSettings(dest: String, origin: String?) {
        val tab = if (dest.startsWith("settings:"))
            dest.removePrefix("settings:").ifBlank { null }
            else null
        settingsOrigin = origin?.takeIf { it.isNotBlank() }
            ?: "newhome"
        settingsInitialTab = tab ?: "Home"
        settingsStack = sebSettingsInitialStack(tab)
            .joinToString(",")
        settingsReturnDest = ""
        moreScreen = null; showSettings = true
    }
    fun exitSettings() {
        showSettings = false; settingsReturnDest = ""
        moreScreen = settingsOrigin.ifBlank { "newhome" }
    }
    fun openFromSettings(dest: String) {
        settingsReturnDest = dest
        showSettings = false; moreScreen = dest
    }
    fun backFromSettingsDest(): Boolean {
        if (settingsReturnDest.isBlank() ||
            moreScreen != settingsReturnDest) return false
        settingsReturnDest = ""
        moreScreen = null; showSettings = true
        return true
    }
    fun openExisting(dest: String, origin: String?) {
        if (dest == "settings" || dest.startsWith("settings:"))
            openSettings(dest, origin)
        else { settingsReturnDest = ""; moreScreen = dest }
    }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    // Drawer state is saveable inside rememberDrawerState, so
    // a cold bundle restore could reopen it over Home.
    LaunchedEffect(Unit) {
        if (coldStart) drawerState.snapTo(DrawerValue.Closed) }
    var showTour by remember { mutableStateOf(false) }
    // Fresh install: the tour is OFFERED once after onboarding,
    // never forced (declining leaves it in Menu/Settings).
    var offerTour by remember { mutableStateOf(
        ctx.getSharedPreferences("seb_tour", android.content.Context.MODE_PRIVATE)
            .getBoolean("offer_pending", false)) }
    fun setOfferTour(v: Boolean) {
        offerTour = v
        ctx.getSharedPreferences("seb_tour", android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("offer_pending", v).apply()
    }
    // Daily auto-backup check on app open (internally gated to
    // once a day; local copy + Drive folder when connected).
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            runCatching { SebCloud.load(ctx); SebCloud.maybeAutoBackup(ctx) } }
    }
    var explainNotif by remember { mutableStateOf(false) }
    // Home banner collapse is FRACTIONAL and finger-tracked
    // (v2.7.8 trial: the old boolean AnimatedVisibility
    // shrank on its own clock while the list scrolled under
    // it, so content jumped twice — once when the toggle
    // fired, once when the height landed). Now the banner
    // consumes exactly the scroll delta it uses, 1:1 with
    // the finger, and settles to open/closed on release.
    // collapsePx: 0 = fully open, bannerFullPx = closed.
    var bannerCollapsePx by remember { mutableFloatStateOf(0f) }
    var bannerFullPx by remember { mutableFloatStateOf(0f) }
    var bannerSettleJob by remember {
        mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    // Real on-screen bounds of main-tour targets (header icons, logo,
    // bottom tabs) so the spotlight hugs the exact element.
    val mainCoachBounds = remember {
        mutableStateMapOf<String, androidx.compose.ui.geometry.Rect>() }
    fun settleBanner(target: Float) {
        bannerSettleJob?.cancel()
        if (!Settings.animations) {
            bannerCollapsePx = target; return }
        bannerSettleJob = scope.launch {
            val anim = androidx.compose.animation.core
                .Animatable(bannerCollapsePx)
            anim.animateTo(target, tween(Motion.ms(220),
                easing = androidx.compose.animation.core
                    .FastOutSlowInEasing)) {
                bannerCollapsePx = value }
        }
    }
    val searchScroll = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset,
                    source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput ||
                    bannerFullPx <= 0f || query.isNotBlank() ||
                    // Main tabs only: a sub-screen scroll must
                    // never collapse the Home banner behind it.
                    showSettings || openShow != null ||
                    openFolder != null || moreScreen != null)
                    return Offset.Zero
                // Scrolling down (available.y < 0) collapses,
                // up expands; consume only the part the
                // banner actually moved, the rest scrolls
                // the list in the same frame — no jump.
                val wanted = (bannerCollapsePx - available.y)
                    .coerceIn(0f, bannerFullPx)
                val moved = wanted - bannerCollapsePx
                if (moved == 0f) return Offset.Zero
                bannerSettleJob?.cancel()
                bannerCollapsePx = wanted
                return Offset(0f, -moved)
            }
            override suspend fun onPreFling(
                    available: androidx.compose.ui.unit
                        .Velocity): androidx.compose.ui.unit
                        .Velocity {
                // Release mid-collapse: settle to the nearer
                // end (fling direction breaks the tie), then
                // let the list keep its fling untouched.
                if (bannerFullPx > 0f && query.isBlank() &&
                    bannerCollapsePx > 0f &&
                    bannerCollapsePx < bannerFullPx) {
                    val target = when {
                        available.y < -600f -> bannerFullPx
                        available.y > 600f -> 0f
                        bannerCollapsePx > bannerFullPx / 2f ->
                            bannerFullPx
                        else -> 0f
                    }
                    settleBanner(target)
                }
                return androidx.compose.ui.unit.Velocity.Zero
            }
        }
    }
    LaunchedEffect(tab) {
        bannerSettleJob?.cancel(); bannerCollapsePx = 0f }
    // A typed query pins the banner open (search stays put).
    LaunchedEffect(query.isNotBlank()) {
        if (query.isNotBlank()) {
            bannerSettleJob?.cancel(); bannerCollapsePx = 0f } }
    var scanJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var scanError by remember { mutableStateOf(false) }
    var lastScanAt by remember {
        mutableLongStateOf(Settings.lastScanAt) }
    // App lock: gates a cold start only (new process). Warm
    // return / activity recreation in the same process never
    // re-locks; enabling it in Settings during this session does
    // not lock the user out mid-use. Deliberately NOT saveable:
    // process death must re-ask.
    var appUnlocked by remember { mutableStateOf(
        !Settings.appLockEnabled || WarmReturn.appLockDone) }
    LaunchedEffect(appUnlocked) {
        if (appUnlocked) WarmReturn.appLockDone = true
    }
    if (!appUnlocked) {
        AppLockScreen(onUnlock = {
            WarmReturn.appLockDone = true; appUnlocked = true })
        return
    }
    // Who's watching (v2.6.8 default ON; v2.6.9 warm return):
    // asked on cold start (first launch / new process after
    // process death) or explicit profile switch/lock only —
    // never when returning from chat/another app, and never on
    // activity recreation/config change in the same process.
    // The one exception is the opt-in profile auto-lock below
    // (off by default; Profiles & users). Vault auto-lock is
    // separate and untouched.
    var showWho by remember { mutableStateOf(
        Profile.whoWatching && !WarmReturn.whoDone) }
    var whoProfileId by remember {
        mutableStateOf(Profile.activeId) }
    // Picker/PIN -> Home entrance (rebuilt): the gate and Home
    // are never composed together (the gate early-returns), so
    // the old swap was a hard cut and the PIN sheet's translucent
    // remnant ghosted over the reappearing picker before it.
    // Now the picker/PIN side exits to a solid near-black frame
    // first (PinSheet scrim / picker leave cover), then Home
    // composes under an identical solid cover that fades out
    // while Home rises a few dp: one continuous calm crossfade,
    // no panel/avatar/picker ever overlaps Home. Cover removal
    // is via finishedListener so the animated value is only read
    // in graphicsLayer (draw phase) — App never recomposes per
    // entrance frame on weak devices.
    val gateReducedMotion = specReducedMotion()
    var homeEnterArmed by remember { mutableStateOf(false) }
    var homeCover by remember { mutableStateOf(false) }
    val homeEnterT by animateFloatAsState(
        targetValue = if (homeEnterArmed) 1f else 0f,
        animationSpec = if (homeEnterArmed) tween(
            if (gateReducedMotion) 200 else Motion.ms(440),
            easing = SpecEOut)
        else androidx.compose.animation.core.snap(),
        label = "homeEnter",
        finishedListener = { homeCover = false })
    // Auto-lock: whole-app background time (WarmReturn), so time
    // in Player/Books/Music/Arcade never counts as "away".
    LaunchedEffect(WarmReturn.autoLockPending) {
        if (WarmReturn.autoLockPending) {
            WarmReturn.autoLockPending = false
            if (!showWho) {
                whoProfileId = Profile.activeId
                homeEnterArmed = false
                homeCover = false
                showWho = true
            }
        }
    }
    // Persist the exact position for WARM no-bundle returns
    // only — a cold start never reads it (snapshot never
    // includes the Vault screen). Writing it on cold start
    // also overwrites the pre-close position with Home.
    LaunchedEffect(tab, moreScreen, openShow, openFolder,
            showSettings, settingsInitialTab, query, sort, sortAsc,
            libraryFilter) {
        WarmReturn.writeSnapshot(ctx, WarmReturn.NavSnapshot(
            tab = tab.name, more = moreScreen, show = openShow,
            folder = openFolder, settings = showSettings,
            settingsTab = settingsInitialTab, query = query,
            sort = sort.name, sortAsc = sortAsc,
            filter = libraryFilter))
    }

    fun rescan() {
        scanJob?.cancel()
        loading = true
        ScanControl.paused = false
        runCatching { Troubleshooting.markScanStarted(ctx) }
        scanJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { scanVideos(ctx) }
            }
            result.onSuccess { videos = it; scanError = false; lastScanAt = System.currentTimeMillis(); Settings.lastScanAt = lastScanAt; Settings.save() }
                .onFailure { scanError = true; CrashLog.record(ctx, "scanVideos", it) }
            // Documents scan is heavy (whole Files collection) and
            // not needed for Home: defer it, guard it, skip in
            // safe mode. An unguarded throw here used to crash.
            if (!SafeMode.active) {
                kotlinx.coroutines.delay(1500)
                documents = withContext(Dispatchers.IO) {
                    runCatching { scanDocuments(ctx) }
                        .onFailure { CrashLog.record(ctx, "scanDocuments", it) }
                        .getOrDefault(documents)
                }
            }
            loading = false
            runCatching { Troubleshooting.markScanFinished(ctx) }
        }
        ScanControl.job = scanJob
    }
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        // Partial grant: audio/images alone must NOT count as
        // Films access (any-grant left an empty library with no
        // prompt). Re-check the specific video permission.
        granted = hasPermission(ctx)
    }
    androidx.lifecycle.compose.LifecycleEventEffect(
        androidx.lifecycle.Lifecycle.Event.ON_RESUME
    ) {
        val nowGranted = hasPermission(ctx)
        val changed = nowGranted != granted
        granted = nowGranted
        // New downloads appear automatically: rescan on resume
        // only per the auto-scan setting. "On open" means the
        // cold-open scan (initial composition), NOT every warm
        // return — rescanning the whole library after >60s in
        // chat made returning feel like a restart (v2.6.9).
        val interval = when (Settings.autoScan) {
            "Hourly" -> 3_600_000L
            "Daily" -> 86_400_000L
            else -> Long.MAX_VALUE
        }
        if (changed || System.currentTimeMillis() - lastScanAt > interval) refreshTick++
    }
    // Auto-detect new files while the app is open (downloads finishing etc.):
    // MediaStore observer -> debounced rescan -> classified + poster fetched.
    DisposableEffect(granted, Settings.autoScan) {
        if (!granted || Settings.autoScan == "Off") return@DisposableEffect onDispose { }
        var pending: kotlinx.coroutines.Job? = null
        val observer = object : android.database.ContentObserver(
            android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                pending?.cancel()
                pending = scope.launch {
                    kotlinx.coroutines.delay(4000)
                    if (!loading && !SafeMode.active &&
                        System.currentTimeMillis() - lastScanAt > 30_000L)
                        refreshTick++
                }
            }
        }
        // Video collection only: observing all Files meant our own
        // exports/downloads retriggered full rescans in a loop.
        ctx.contentResolver.registerContentObserver(
            android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, observer)
        onDispose {
            pending?.cancel()
            ctx.contentResolver.unregisterContentObserver(observer)
        }
    }
    androidx.activity.compose.BackHandler(
        enabled = openShow != null || openFolder != null || showSettings ||
            (moreScreen != null && moreScreen != "newhome")
    ) {
        when {
            moreScreen == "booksLibrary" -> moreScreen = "books"
            moreScreen == "documents" -> moreScreen = "files"
            // Destination opened from inside Settings: Back
            // returns to the settings host stack, not Home.
            settingsReturnDest.isNotBlank() &&
                moreScreen == settingsReturnDest ->
                backFromSettingsDest()
            // Settings host owns its inner Back (section ->
            // index); this is only the fallback if the host is
            // not composed. It exits to the origin mode, never
            // a hard-coded Home flip.
            showSettings -> exitSettings()
            moreScreen != null -> moreScreen = "newhome"
            openShow != null -> openShow = null
            else -> openFolder = null
        }
    }

    LaunchedEffect(granted, refreshTick) { if (granted) rescan() }
    // Achievements baseline refinement once the library is known
    // (seeded watched durations + exact kinds; credited once, silent).
    LaunchedEffect(videos) {
        if (videos.isNotEmpty() && !SafeMode.active) {
            kotlinx.coroutines.delay(3000)
            withContext(Dispatchers.IO) { runCatching {
            val overrides = Store.kindOverrides(ctx)
            Achievements.refineWithLibrary(ctx, videos) { v ->
                when (overrides[v.uri.toString()]) {
                    "library" -> if (v.isEpisode) Kind.Series else Kind.Movie
                    "videos" -> Kind.Video
                    else -> classify(v, Settings.movieMinMinutes)
                }
            } }.onFailure { CrashLog.record(ctx, "achievements-refine", it) } }
        }
    }
    // Reached stable Home: clear the crash-loop counter.
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(8000)
        SafeMode.markStable(ctx)
    }
    // v2.7.1 (audit): queued Contact messages only flushed when
    // About was opened. Flush on app start too.
    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { ContactQueue.flush(ctx) }
        }
    }
    LaunchedEffect(Achievements.openRequest) {
        if (Achievements.openRequest > 0) moreScreen = "achievements"
    }
    LaunchedEffect(ShortcutOpenRequest.seq) {
        if (ShortcutOpenRequest.seq > 0)
            moreScreen = ShortcutOpenRequest.dest
    }
    LaunchedEffect(MusicOpenRequest.seq) {
        if (MusicOpenRequest.seq > 0) moreScreen = "music"
        if (IncomingBackup.seq > 0) moreScreen = "backup"
    }
    LaunchedEffect(VaultOpenRequest.seq) {
        if (VaultOpenRequest.seq > 0) moreScreen = "vault"
    }
    LaunchedEffect(VaultOpenRequest.librarySeq) {
        if (VaultOpenRequest.librarySeq > 0) refreshTick++
    }
    LaunchedEffect(DownloadsOpenRequest.seq) {
        if (DownloadsOpenRequest.seq > 0) moreScreen = "torrent"
    }
    LaunchedEffect(IncomingTorrent.seq) {
        if (IncomingTorrent.seq > 0) {
            showOnboarding = false
            val sharedList = IncomingTorrent.sharedUris
            val shared = IncomingTorrent.sharedUri
            if (sharedList.isNotEmpty()) {
                IncomingTorrent.sharedUris = emptyList()
                sharedList.forEach { u -> runCatching {
                    ctx.contentResolver.takePersistableUriPermission(u,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
                val uris = ArrayList(sharedList.map { it.toString() })
                ctx.startActivity(Intent(ctx,
                    PlayerActivity::class.java).apply {
                    putStringArrayListExtra("uris", uris)
                    putStringArrayListExtra("titles",
                        ArrayList(uris.map { "Shared media" }))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            } else if (shared != null) {
                IncomingTorrent.sharedUri = null
                runCatching {
                    ctx.contentResolver.takePersistableUriPermission(
                        shared, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                val mime = runCatching {
                    ctx.contentResolver.getType(shared) }.getOrNull()
                    ?: IncomingTorrent.sharedType
                when (openWithKind(mime, shared.path ?: "")) {
                    OpenWithKind.TORRENT -> {
                        IncomingTorrent.uri = shared
                        moreScreen = "torrent" }
                    OpenWithKind.VIDEO, OpenWithKind.AUDIO ->
                        playStream(ctx, shared.toString(),
                            "Shared media")
                    OpenWithKind.BOOK, OpenWithKind.DOCUMENT ->
                        openDocument(ctx, shared, "", mime)
                    OpenWithKind.UNKNOWN -> android.widget.Toast
                        .makeText(ctx,
                            "SeB Player can't open this file type",
                            android.widget.Toast.LENGTH_LONG).show()
                }
            } else moreScreen = "torrent"
        }
    }
    LaunchedEffect(Settings.defaultSort) {
        Sort.entries.firstOrNull { it.name == Settings.defaultSort }?.let { sort = it; sortAsc = it == Sort.Name }
    }

    // First-launch language picker (also once for existing installs
    // that never chose): drives subtitle/audio defaults + toasts.
    if (Settings.appLanguage.isBlank()) {
        LanguagePickerScreen { lang -> Settings.applyAppLanguage(lang) }
        return
    }
    var termsAccepted by remember { mutableStateOf(TermsAcceptance.isAccepted(ctx)) }
    if (!termsAccepted) {
        TermsAcceptScreen(onAccept = { termsAccepted = true },
            onDecline = { (ctx as? ComponentActivity)?.finish() })
        return
    }
    if (showOnboarding) {
        Onboarding(
            onDone = {
                Settings.onboarded = true; Settings.save(); showOnboarding = false
                setOfferTour(true)
            },
            onRequestPermission = { launcher.launch(permissionNames()) },
            permissionGranted = granted
        )
        return
    }

    // Who's watching gate (state + auto-lock live above, before
    // the language/terms/onboarding gates, so they stay active
    // whichever gate is showing). Intro montage plays as an
    // overlay above this on cold start, then fades to reveal
    // the picker, so startup gains no extra wait. Explicit
    // opt-out lives in Profiles & users
    // (Profile.chooseWhoWatching). Home is NOT composed under
    // the gate (early return below): after picking on a cold
    // start it lands on Home (v2.7.0 — never the last screen);
    // on a warm auto-lock return it lands back on the exact
    // place, unless a DIFFERENT profile was picked, which
    // starts at Home instead of the previous profile's screen.
    // The entrance cover is armed in the same state batch as
    // the swap, so Home's first frame is already under the
    // opaque cover — no picker/PIN frame can overlap it.
    if (showWho) {
        WhoWatchingScreen {
            WarmReturn.whoDone = true
            homeCover = true
            homeEnterArmed = true
            showWho = false
            if (Profile.activeId != whoProfileId) {
                whoProfileId = Profile.activeId
                tab = Tab.Home; moreScreen = "newhome"
                openShow = null; openFolder = null
                showSettings = false; query = ""
            }
        }
        return
    }

    // In-app update popup: only once setup gates are done, so it
    // can never overlay language/terms/onboarding/profile picker
    // on a fresh install (offline first launch: check just fails).
    run {
        val pkg = remember {
            runCatching {
                val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
                (info.versionName ?: "?") to
                    if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode
                    else @Suppress("DEPRECATION") info.versionCode.toLong()
            }.getOrDefault("?" to 0L)
        }
        AutoUpdatePopup(pkg.first, pkg.second)
    }
    // Notifications: explained in plain words first, asked once,
    // one permission at a time (after media access in onboarding),
    // and only once the tour offer is settled. Saying no is final
    // here — never re-asked, nothing blocked.
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx,
                Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED) {
            val prefs = ctx.getSharedPreferences(
                "seb_permissions", android.content.Context.MODE_PRIVATE)
            if (!prefs.getBoolean("notif_asked", false))
                explainNotif = true
        }
    }
    fun settleNotif(allow: Boolean) {
        ctx.getSharedPreferences("seb_permissions",
            android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("notif_asked", true).apply()
        explainNotif = false
        if (allow && Build.VERSION.SDK_INT >= 33)
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    // First open: the tour starts by itself after onboarding
    // (skippable inside; cloud setup is one of its steps).
    LaunchedEffect(offerTour) {
        if (offerTour && !showTour &&
            TutorialProgress.firstLaunchTourPending(ctx)) {
            // Offer stays pending until Done/Skip settles it in
            // onDone below: clearing it here lost the tour forever
            // if the process died mid-tour.
            showTour = true
        } else if (offerTour && !showTour) setOfferTour(false)
    }
    if (explainNotif && !showTour) {
        AlertDialog(
            onDismissRequest = { settleNotif(false) },
            containerColor = Card,
            title = { Text(Settings.tr("Notifications?",
                "الإشعارات؟"), color = TextMain) },
            text = { Text(Settings.tr(
                "SeB uses notifications only for downloads, " +
                    "playback controls and updates — nothing else, " +
                    "no ads. You can say no; everything still works.",
                "SeB بيستخدم الإشعارات بس للتحميلات والتحكم في " +
                    "التشغيل والتحديثات — لا إعلانات ولا غيره. " +
                    "تقدر ترفض وكل حاجة هتفضل شغالة."),
                color = TextMuted) },
            confirmButton = {
                Button(modifier = Modifier.heightIn(min = 48.dp), onClick = { settleNotif(true) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Amber, contentColor = Color.Black)) {
                    Text(Settings.tr("Allow", "اسمح"),
                        fontWeight = FontWeight.SemiBold) } },
            dismissButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { settleNotif(false) }) {
                    Text(Settings.tr("Not now", "مش دلوقتي"),
                        color = TextMuted) } })
    }
    val filtered = remember(videos, query, sort, sortAsc, Settings.hideShortSec, Settings.excludedFolders, Settings.seriesGrouping, Settings.movieMinMinutes) {
        var list = videos.filter {
            (it.durationMs <= 0 || it.durationMs >= Settings.hideShortSec * 1000L) &&
            !Settings.excludedFolders.contains(it.folder)
        }
        if (!Settings.seriesGrouping) {
            list = list.map { it.copy(show = null, season = null, episode = null) }
        }
        if (query.isNotBlank()) {
            list = list.filter { it.title.contains(query, true) || (it.show?.contains(query, true) == true) }
        }
        // Searching: relevance first (exact/prefix title matches
        // ahead of adult/random files, which are demoted, never
        // first). Browsing (no query) keeps the chosen sort.
        if (query.isNotBlank()) {
            return@remember list.sortedWith(
                compareBy<VideoItem> { videoSearchRank(it, query) }
                    .thenBy { it.title.lowercase() })
        }
        list = when (sort) {
            Sort.Recent -> if (sortAsc) list.sortedBy { it.dateAdded }
                           else list.sortedByDescending { it.dateAdded }
            Sort.Name -> if (sortAsc) list.sortedBy { it.title.lowercase() }
                         else list.sortedByDescending { it.title.lowercase() }
            Sort.Duration -> if (sortAsc) list.sortedBy { it.durationMs }
                             else list.sortedByDescending { it.durationMs }
            Sort.Size -> if (sortAsc) list.sortedBy { it.sizeBytes }
                         else list.sortedByDescending { it.sizeBytes }
        }
        list
    }
    val overrides = remember(overrideTick, refreshTick) { Store.kindOverrides(ctx) }
    fun kindOf(v: VideoItem): Kind = when (overrides[v.uri.toString()]) {
        "library" -> if (v.isEpisode) Kind.Series else Kind.Movie
        "videos" -> Kind.Video
        else -> classify(v, Settings.movieMinMinutes)
    }
    val movies = remember(filtered, overrideTick) {
        filtered.filter { kindOf(it) == Kind.Movie } }
    val plainVideos = remember(filtered, overrideTick) {
        filtered.filter { kindOf(it) == Kind.Video } }
    val shows = remember(filtered, overrideTick) {
        filtered.filter { kindOf(it) == Kind.Series && it.isEpisode }.groupBy { it.show!! }
            .mapValues { (_, eps) -> eps.sortedWith(compareBy({ it.season ?: 0 }, { it.episode ?: 0 })) }
    }
    // Folders mirrors the raw scan (no library filtering), searched
    // by title/name/show/folder/path via folderGroups.
    val folders = remember(videos, query) { folderGroups(videos, query) }

    // Posters/metadata: fetched once, then served from the persistent
    // on-device cache (instant + offline on every later launch).
    LaunchedEffect(videos) {
        if (videos.isNotEmpty() && !SafeMode.active) {
            // Let Home paint + scan settle first; prefetch competing
            // with first frames was part of the startup pile-up.
            kotlinx.coroutines.delay(2500)
            runCatching { Poster.prefetchLibrary(ctx, videos, kindOf = { kindOf(it) }) }
                .onFailure { CrashLog.record(ctx, "poster-prefetch", it) }
        }
    }

    // Troubleshooting sheet host lives HERE, after the
    // language/terms/onboarding/Who's-watching gates: an
    // auto sheet must never overlay the picker (v2.7.1 trial:
    // Safe Mode sheet ghosting over Who's-watching cards).
    // A pending event simply waits until Home is reached.
    TroubleshootingHost(onRetryScan = { refreshTick++ })

    ModalNavigationDrawer(
        drawerState = drawerState,
        // Old AppDrawer edge-swipe is disabled entirely: the new
        // UI owns navigation (You sheet / mode bars), and an edge
        // swipe kept resurfacing the legacy drawer over new
        // surfaces. Programmatic open (coach tour) still works.
        gesturesEnabled = false,
        // Near-opaque scrim: Home hero must read as clearly
        // behind a modal drawer, never clipped/ghosting
        // through it (v2.7.1 trial).
        scrimColor = Color.Black.copy(alpha = 0.88f),
        drawerContent = {
            // Always composed (standard M3): conditionally composing
            // only while opening/open removed the sheet mid-transition
            // and ghosted header/rows over Home (v2.6.3 video).
            // Navigate only AFTER the drawer has fully closed:
            // setting moreScreen immediately slid Edit profile (and
            // every other destination) in underneath the still-
            // closing drawer sheet + scrim — the overlap in the
            // trial video. AppDrawer still calls onClose() first;
            // this second close() suspends until the sheet is gone.
            fun navFromDrawer(block: () -> Unit) {
                scope.launch { drawerState.close(); block() }
            }
            AppDrawer(
                open = drawerState.targetValue == DrawerValue.Open,
                onClose = { scope.launch { drawerState.close() } },
                onDownloads = { navFromDrawer { openExisting("torrent", moreScreen) } },
                onVault = { navFromDrawer { openExisting("vault", moreScreen) } },
                onServices = { navFromDrawer { openExisting("services", moreScreen) } },
                onSettings = { navFromDrawer { openSettings("settings", moreScreen) } },
                onTutorial = { navFromDrawer { openExisting("tutorials", moreScreen) } },
                onStorage = { navFromDrawer { openExisting("storage", moreScreen) } },
                videos = videos,
                onEditProfile = { navFromDrawer { openExisting("editprofile", moreScreen) } },
                onFavorites = { navFromDrawer { openExisting("favorites", moreScreen) } },
                onLists = { navFromDrawer { openExisting("lists", moreScreen) } },
                onHistory = { navFromDrawer { openExisting("history", moreScreen) } },
                onBackup = { navFromDrawer { openExisting("backup", moreScreen) } },
                onTerms = { navFromDrawer { openExisting("terms", moreScreen) } },
                onAbout = { navFromDrawer { openExisting("about", moreScreen) } },
                onMusic = { navFromDrawer { openExisting("music", moreScreen) } },
                onBrowser = { navFromDrawer { openExisting("browser", moreScreen) } },
                onAchievements = { navFromDrawer { openExisting("achievements", moreScreen) } },
                onArcade = { navFromDrawer { openExisting("arcade", moreScreen) } },
                onProfiles = { navFromDrawer { openExisting("profiles", moreScreen) } },
                onDiagnostics = { navFromDrawer { openExisting("diagnostics", moreScreen) } }
            )
        }
    ) {
    Box(Modifier.fillMaxSize().onSizeChanged { rootSize = it }) {
    Scaffold(
        // Entrance rise under the fading cover (see homeEnterT):
        // one layer translation, read in draw phase only. Weak
        // tier rises less, reduced motion not at all (fade only).
        modifier = Modifier.graphicsLayer {
            translationY = when {
                !homeCover || gateReducedMotion -> 0f
                Motion.fadeOnly -> (1f - homeEnterT) * 8.dp.toPx()
                else -> (1f - homeEnterT) * 14.dp.toPx()
            }
        },
        containerColor = Color.Transparent,
        bottomBar = {
            // Placement rules (audit 2026-12-12): bottom nav ONLY on
            // main tabs; mini-player on main tabs + list/download/
            // detail screens; neither on About/Contact/Terms/
            // Settings/EditProfile/Vault/Browser/Music (own player)
            // or while the keyboard is open. Scaffold padding keeps
            // content clear — nothing is ever covered.
            val imeOpen = androidx.compose.foundation.layout
                .WindowInsets.ime.getBottom(
                    androidx.compose.ui.platform.LocalDensity.current) > 0
            val mainTabs = false // new UI owns chrome; legacy tabs never surface
            // Books and Downloads own their bottom surfaces
            // (BooksHomeShell bar / Films-hosted SebBottomBar):
            // the music mini-player stacked on top of both, so
            // neither route gets it. Same for booksLibrary.
            val miniScreens = setOf("favorites", "lists",
                "history", "documents", "storage", "services",
                "achievements", "backup")
            val showMini = !imeOpen && !TutorialState.active && (mainTabs ||
                openShow != null || openFolder != null ||
                moreScreen in miniScreens)
            val showNav = !imeOpen && !TutorialState.active && mainTabs
            // No slide AnimatedVisibility here: Scaffold
            // measures the bottom bar at full height on the
            // first frame, so content padding jumped instantly
            // while the bar was still sliding in (and jumped
            // again when the mini-player appeared inside an
            // already-visible bar). animateContentSize grows/
            // shrinks the bar's real height, so Scaffold
            // padding and content move together, smoothly.
            AnimatedVisibility(visible = showMini || showNav,
                enter = androidx.compose.animation.fadeIn(
                    androidx.compose.animation.core.tween(
                        Motion.ms(180))),
                exit = androidx.compose.animation.fadeOut(
                    androidx.compose.animation.core.tween(
                        Motion.ms(140)))) {
            Column(Modifier.animateContentSize(
                androidx.compose.animation.core.tween(
                    Motion.ms(240),
                    easing = androidx.compose.animation.core
                        .FastOutSlowInEasing))) {
                if (showMini) MiniPlayer { moreScreen = "music" }
                if (showNav) NavigationBar(containerColor = Card) {
                listOfNotNull(
                    Tab.Home to Icons.Outlined.Home, Tab.Media to Icons.Outlined.VideoLibrary,
                    Tab.Folders to Icons.Outlined.Folder
                ).forEach { (t, icon) ->
                    NavigationBarItem(
                        modifier = Modifier.coachTarget(mainCoachBounds, "tab:${t.name}"),
                        selected = tab == t && !showSettings && openShow == null && openFolder == null && moreScreen == null,
                        onClick = { tab = t; openShow = null; openFolder = null; showSettings = false; moreScreen = if (t == Tab.Home) "newhome" else null },
                        icon = { Icon(icon, t.name) }, label = { Text(t.name) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Amber, selectedTextColor = Amber,
                            indicatorColor = Amber.copy(alpha = 0.15f),
                            unselectedIconColor = TextMuted, unselectedTextColor = TextMuted)
                    )
                }
                }
            }
            }
        }
    ) { pad ->
        // imePadding: edge-to-edge + adjustResize does not shrink
        // this Column by itself, so the keyboard covered Folders/
        // Media/Home search results (bottom rows unreachable
        // behind the IME). Padding by the IME inset keeps every
        // list's viewport — and its scrollable end — above the
        // keyboard on all tabs and sub-screens.
        Column(Modifier.padding(pad).fillMaxSize().imePadding()
            .nestedScroll(searchScroll)) {
          val inSubScreen = showSettings || openShow != null || openFolder != null || moreScreen != null ||
              (moreScreen == null)
          if (!inSubScreen) {
            Row(Modifier.fillMaxWidth().padding(16.dp, 12.dp, 16.dp, 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                // Logo/title is identity only, never a button:
                // it used to open Browser and got tapped by
                // accident constantly (trial 2026-12-15).
                // Browser now lives on its own globe icon in
                // the header actions, far from the logo, plus
                // its labelled tile in the drawer.
                Row(Modifier.coachTarget(mainCoachBounds, "logo")
                    .padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Image(androidx.compose.ui.res.painterResource(R.drawable.ic_seb_logo), null, modifier = Modifier.size(30.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(when (tab) { Tab.Home -> "SeB Player"; Tab.Media -> "Media"; Tab.Folders -> "Folders" }, color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                Spacer(Modifier.weight(1f))
                if (Profile.can("browser")) IconButton(onClick = { moreScreen = "browser" },
                    modifier = Modifier.size(44.dp).coachTarget(mainCoachBounds, "browser")) {
                    Icon(Icons.Outlined.Language, "Browser", tint = TextMain)
                }
                if (Profile.can("music")) IconButton(onClick = { moreScreen = "music" },
                    modifier = Modifier.size(44.dp).coachTarget(mainCoachBounds, "music")) {
                    Icon(Icons.Outlined.Headphones, "Music", tint = Amber)
                }
                if (Profile.can("downloads")) IconButton(onClick = { moreScreen = "torrent" },
                    modifier = Modifier.size(44.dp).coachTarget(mainCoachBounds, "downloads")) {
                    val activeDl2 = remember { TorrentManager.peekActiveCount(ctx) }
                    BadgedBox(badge = {
                        if (activeDl2 > 0) Badge(containerColor = Amber, contentColor = Color.Black) {
                            Text("$activeDl2", fontSize = 12.sp) }
                    }) {
                        Icon(Icons.Outlined.Download, "Downloads", tint = TextMain)
                    }
                }
                IconButton(onClick = { scope.launch { drawerState.open() } },
                    modifier = Modifier.size(44.dp).coachTarget(mainCoachBounds, "menu")) {
                    val activeDl = remember { TorrentManager.peekActiveCount(ctx) }
                    BadgedBox(badge = {
                        if (activeDl > 0) Badge(containerColor = Amber, contentColor = Color.Black) {
                            Text("$activeDl", fontSize = 12.sp) }
                    }) {
                        Icon(Icons.Outlined.Menu, "Menu", tint = TextMain)
                    }
                }
            }
            // Update status in layout flow: below header, above
            // search — never overlapping (v2.6.5 banner fix).
            run {
                val pkg2 = remember {
                    runCatching {
                        val info = ctx.packageManager
                            .getPackageInfo(ctx.packageName, 0)
                        if (android.os.Build.VERSION.SDK_INT >= 28)
                            info.longVersionCode
                        else @Suppress("DEPRECATION")
                            info.versionCode.toLong()
                    }.getOrDefault(0L)
                }
                UpdateStatusBanner(pkg2)
            }
            if (!granted) {
                Column(Modifier.fillMaxSize().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Outlined.VideoLibrary, null, tint = Amber, modifier = Modifier.size(64.dp))
                    Spacer(Modifier.height(16.dp))
                    Text(Settings.tr("Your movies, on your phone.",
                        "أفلامك، على موبايلك."), color = TextMain,
                        fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Spacer(Modifier.height(8.dp))
                    Text(Settings.tr(
                        "Allow video access and SeB scans this phone " +
                            "only for your movies and episodes — nothing " +
                            "is uploaded, no account, works offline. " +
                            "Saying no is fine: Music, Books and " +
                            "Downloads below still work.",
                        "اسمح بالوصول للفيديو وSeB هيدور في موبايلك بس " +
                            "على أفلامك وحلقاتك — مفيش حاجة بتترفع، " +
                            "من غير حساب، وبيشتغل أوفلاين. الرفض عادي: " +
                            "الموسيقى والكتب والتحميلات تحت شغالة برضه."),
                        color = TextMuted, fontSize = 15.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Spacer(Modifier.height(20.dp))
                    Button(modifier = Modifier.heightIn(min = 48.dp), onClick = { launcher.launch(permissionNames()) },
                        colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color.Black)) {
                        Text(Settings.tr("Allow video access",
                            "اسمح بالوصول للفيديو"), fontWeight = FontWeight.SemiBold)
                    }
                    // Permanently denied: the system sheet no
                    // longer appears, so offer the settings page.
                    // ON_RESUME above re-checks on return.
                    TextButton(modifier = Modifier.heightIn(min = 48.dp),
                        onClick = { openAppSettings(ctx) }) {
                        Text(Settings.tr("Open app settings",
                            "افتح إعدادات البرنامج"), color = Amber)
                    }
                    EmptyShortcuts(
                        onMusic = { moreScreen = "music" },
                        onBooks = { moreScreen = "books" },
                        onDownloads = { moreScreen = "torrent" })
                }
                return@Column
            }
            // Collapsing top banner: search + sort line track
            // the scroll finger 1:1 (see searchScroll above) —
            // the visible height is full-minus-collapse, the
            // inner column keeps its natural height and is
            // clipped from the BOTTOM, so the sort line goes
            // first and the search field last. Opaque Bg, no
            // fade, never ghosts over Home sections, and a
            // typed query pins it open. Weak devices pay one
            // relayout of banner+viewport per scroll frame,
            // exactly what the list already pays.
            val bannerDensity = androidx.compose.ui.platform
                .LocalDensity.current
            val bannerVisiblePx = if (bannerFullPx <= 0f)
                Float.MAX_VALUE
                else (bannerFullPx - bannerCollapsePx)
                    .coerceAtLeast(0f)
            Box(Modifier.fillMaxWidth()
                .then(if (bannerFullPx > 0f) Modifier.height(
                    with(bannerDensity) {
                        bannerVisiblePx.toDp() })
                    else Modifier)
                .clipToBounds().background(Bg).zIndex(1f)) {
            Column(Modifier.fillMaxWidth()
                .wrapContentHeight(
                    align = Alignment.Top, unbounded = true)
                .onSizeChanged {
                    if (it.height > 0) {
                        bannerFullPx = it.height.toFloat()
                        if (bannerCollapsePx > bannerFullPx)
                            bannerCollapsePx = bannerFullPx
                    } }
                .background(Bg)
                .clip(androidx.compose.ui.graphics.RectangleShape)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    placeholder = { Text(when (tab) {
                        Tab.Folders -> "Search folders"
                        Tab.Media -> "Search movies, series & videos"
                        else -> "Search your library"
                    }, color = TextMuted) },
                    leadingIcon = { Icon(Icons.Outlined.Search, null, tint = TextMuted) },
                    trailingIcon = if (query.isNotEmpty()) {
                        { IconButton(onClick = { query = "" }) {
                            Icon(Icons.Outlined.Close, "Clear search", tint = TextMuted) } }
                    } else null,
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                        // Tapping a half-collapsed search opens
                        // the banner fully instead of typing
                        // into a clipped field.
                        .onFocusChanged {
                            if (it.isFocused) settleBanner(0f) },
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Amber, unfocusedBorderColor = Color(0xFF3A3428),
                        focusedTextColor = TextMain, unfocusedTextColor = TextMain,
                        focusedContainerColor = Card, unfocusedContainerColor = Card)
                )
                Spacer(Modifier.width(8.dp))
                Box {
                    IconButton(onClick = { showFilter = true },
                        modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(Card).border(1.dp, GoldBorder, RoundedCornerShape(14.dp))) {
                        Icon(Icons.Outlined.Tune, "Filter & sort", tint = Amber)
                    }
                    if (sort != Sort.Recent || sortAsc || libraryFilter != "All") {
                        Box(Modifier.size(9.dp).clip(androidx.compose.foundation.shape.CircleShape)
                            .background(Amber).align(Alignment.TopEnd))
                    }
                }
            }
            Text("Sorted by ${sort.name}${if (sortAsc) " ↑" else " ↓"}" +
                if (tab == Tab.Media && libraryFilter != "All") " • $libraryFilter" else "",
                color = TextMuted, fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 18.dp))
            if (Build.VERSION.SDK_INT >= 34 &&
                ContextCompat.checkSelfPermission(ctx,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) ==
                    PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(ctx,
                    Manifest.permission.READ_MEDIA_VIDEO) !=
                    PackageManager.PERMISSION_GRANTED) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("Limited access: only selected videos are shown.",
                        color = TextMuted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { launcher.launch(permissionNames()) }) {
                        Text("Select more", color = Amber)
                    }
                }
            }
            }
            } // collapsing banner
          }
            if (loading && videos.isEmpty() && !inSubScreen) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        // S stroke drawing itself bottom->top (Ui.kt).
                        SebLoading(size = 64.dp)
                        Spacer(Modifier.height(14.dp))
                        Text(Settings.tr("Scanning your device…",
                            "بندور في موبايلك…"), color = TextMain,
                            fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text(Settings.tr(
                            "First scan can take a little while — " +
                                "posters and series are sorted for you.",
                            "أول مرة ممكن تاخد شوية وقت — البوسترات " +
                                "والمسلسلات بتترتب لوحدها."),
                            color = TextMuted, fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 32.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
                return@Column
            }
            if (videos.isEmpty() && !inSubScreen) {
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Outlined.Movie, null, tint = Amber,
                            modifier = Modifier.size(56.dp))
                        Spacer(Modifier.height(14.dp))
                        Text(Settings.tr(
                            if (scanError) "Scan hit a problem"
                            else "No videos yet",
                            if (scanError) "حصلت مشكلة في البحث"
                            else "لسه مفيش فيديوهات"),
                            color = TextMain, fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        Spacer(Modifier.height(8.dp))
                        Text(Settings.tr(
                            if (scanError)
                                "SeB could not read your videos. Check " +
                                    "the video permission, then rescan."
                            else
                                "Movies and episodes already on this " +
                                    "phone appear here automatically. " +
                                    "Download or copy one, then rescan — " +
                                    "or start with Music, Books or " +
                                    "Downloads below.",
                            if (scanError)
                                "SeB معرفش يقرأ فيديوهاتك. اتأكد من " +
                                    "إذن الفيديو وبعدين دور تاني."
                            else
                                "الأفلام والحلقات اللي على موبايلك " +
                                    "بتظهر هنا لوحدها. نزّل أو انسخ واحد " +
                                    "وبعدين دور تاني — أو ابدأ بالموسيقى " +
                                    "أو الكتب أو التحميلات تحت."),
                            color = TextMuted, fontSize = 15.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        Spacer(Modifier.height(18.dp))
                        Button(modifier = Modifier.heightIn(min = 48.dp), onClick = { refreshTick++ },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Amber, contentColor = Color.Black)) {
                            Text(Settings.tr(
                                if (scanError) "Try again" else "Rescan",
                                if (scanError) "حاول تاني" else "دور تاني"),
                                fontWeight = FontWeight.SemiBold)
                        }
                        EmptyShortcuts(
                            onMusic = { moreScreen = "music" },
                            onBooks = { moreScreen = "books" },
                            onDownloads = { moreScreen = "torrent" })
                    }
                }
                return@Column
            }
            // v2.7.1 (audit): profile permissions were UI-hiding
            // only — deep links, tutorials, mini-player and warm
            // snapshots could open denied areas. Enforce once at
            // dispatch, whatever path set the screen.
            // Synchronous gate: a LaunchedEffect alone let the
            // denied screen compose (and start work) for a frame.
            val dispatchArea = when (moreScreen) {
                "vault" -> "vault"; "torrent" -> "downloads"
                "browser" -> "browser"; "services" -> "services"
                "storage" -> "storage"; "backup", "cloud" -> "backup"
                "arcade" -> "arcade"; "music" -> "music"
                "books", "booksLibrary" -> "books"
                "documents", "files" -> "media"
                "films", "discovery" -> "media"
                "photos" -> "media"
                "profiles", "diagnostics" -> "settings"
                "favorites", "lists", "history" -> "media"
                else -> null
            }
            val effectiveMoreScreen =
                if (dispatchArea != null && !Profile.can(dispatchArea))
                    null else moreScreen
            val effectiveSettings =
                showSettings && Profile.can("settings")
            LaunchedEffect(moreScreen, showSettings, Profile.activeId) {
                if (effectiveMoreScreen == null && moreScreen != null)
                    moreScreen = "newhome"
                if (!effectiveSettings && showSettings)
                    showSettings = false
            }
            // Settings wins over a stale moreScreen: the old
            // priority made drawer/warm-restore Settings dead
            // whenever a mode route was still set.
            val screenKey = when {
                effectiveSettings -> "settings"
                effectiveMoreScreen != null -> "more:$effectiveMoreScreen"
                openShow != null -> "show:$openShow"
                openFolder != null -> "folder:$openFolder"
                else -> "tab:$tab"
            }
            // Direction-aware screen transition (v2.7.2 audit):
            // DIRECT SWAP, not AnimatedContent. The old
            // quarter-slide kept both opaque screens composed
            // and offset by only 1/4 width, so 75% overlapped:
            // a visible split/ghost strip, double composition
            // (two lists/scans alive) and the outgoing screen
            // still receiving layout. Now the old screen leaves
            // instantly and the new one enters alone via
            // screenEnter (short slide, alpha >= 0.82; weak tier
            // short fade). Direction: forward into a sub-screen
            // / later tab, back reverses.
            val prevScreenKey = remember { mutableStateOf(screenKey) }
            // Captured before screenDir updates prevScreenKey:
            // entering/leaving Settings must not run the
            // full-screen slide+scale entrance (Tank: "whole UI
            // flips; a nice animation is enough"). The settings
            // host fades its own stages; the origin mode simply
            // reappears.
            val prevKeyBefore = remember(screenKey) {
                prevScreenKey.value }
            // Frozen per screenKey: recomputing after prev
            // updates would flip the slide sign mid-animation.
            val screenDir = remember(screenKey) {
                fun depth(k: String) =
                    if (k.startsWith("tab:")) 0 else 1
                fun order(k: String) = when (k) {
                    "tab:Home" -> 0; "tab:Media" -> 1
                    "tab:Folders" -> 2; else -> 0
                }
                val prev = prevScreenKey.value
                prevScreenKey.value = screenKey
                when {
                    depth(screenKey) != depth(prev) ->
                        if (depth(screenKey) > depth(prev)) 1 else -1
                    else -> if (order(screenKey) >= order(prev)) 1
                        else -1
                }
            }
            val key = screenKey
            Box(Modifier.weight(1f).fillMaxWidth()
                .clipToBounds().background(Bg)) {
            androidx.compose.runtime.key(screenKey) {
            Box(Modifier.fillMaxSize().background(Bg)
                .clip(androidx.compose.ui.graphics.RectangleShape)
                .then(if (key == "settings" ||
                        prevKeyBefore == "settings") Modifier
                    else Modifier.screenEnter(screenKey, screenDir))) {
            if (!Profile.can("media") &&
                (key.startsWith("tab:") || key.startsWith("show:") ||
                    key.startsWith("folder:"))) {
                // "media" denied: library tabs never compose.
                Column(Modifier.fillMaxSize().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Outlined.Lock, null, tint = Amber,
                        modifier = Modifier.size(34.dp))
                    Spacer(Modifier.height(12.dp))
                    Text("Media is off for this profile",
                        color = TextMain, fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold)
                    Text("The admin can turn it on in " +
                        "Profiles & users → permissions.",
                        color = TextMuted, fontSize = 13.sp)
                }
            } else when {
                key == "more:vault" -> VaultScreen(
                    library = videos,
                    onBack = { moreScreen = "newhome" },
                    onPlay = { file, name -> playStream(ctx, android.net.Uri.fromFile(file).toString(), name, vault = true) }
                )
                // Every Downloads route lands on the same
                // Films-hosted surface SebAdapters uses for
                // SebMode.DOWNLOADS: TorrentScreen over the
                // Library/Discovery/Downloads SebBottomBar. The
                // legacy back/title/browser header is gone, so
                // drawer/shortcut/share/deep-link entries no
                // longer show a different, bar-less page.
                key == "more:torrent" -> Column(Modifier.fillMaxSize()) {
                    // Consume the shared magnet/.torrent ONCE: clear
                    // after handing over so revisiting Downloads
                    // doesn't re-trigger the codec warning / re-add.
                    val initMagnet = remember { IncomingTorrent.magnet }
                    val initUri = remember { IncomingTorrent.uri }
                    LaunchedEffect(Unit) {
                        IncomingTorrent.magnet = null
                        IncomingTorrent.uri = null
                    }
                    Box(Modifier.weight(1f)) {
                        TorrentScreen(onPlay = { url, title -> playStream(ctx, url, title) },
                            initialMagnet = initMagnet,
                            initialTorrentUri = initUri)
                    }
                    SebBottomBar(selected = SebMode.DOWNLOADS,
                        onSelect = { m ->
                            when (m) {
                                SebMode.FILMS, SebMode.SERIES ->
                                    moreScreen = "films"
                                SebMode.DISCOVERY ->
                                    moreScreen = "discovery"
                                SebMode.HOME -> moreScreen = "newhome"
                                else -> Unit
                            } },
                        m = rememberSebMetrics(),
                        motion = rememberSebMotion())
                }
                key == "more:storage" -> StorageScreen(
                    videos = videos, documents = documents,
                    onBack = { if (!backFromSettingsDest()) moreScreen = "newhome" },
                    onChanged = { refreshTick++ }
                )
                key == "more:music" -> MusicShell(
                    onHome = { moreScreen = "newhome" },
                    // Music keeps its own settings entry, same
                    // new style; Back returns here, not Home.
                    onOpenExisting = { dest ->
                        openExisting(dest, "music") },
                )
                key == "more:browser" -> BrowserScreen(
                    onBack = { moreScreen = "newhome" },
                    onOpenDownloads = { moreScreen = "torrent" })
                key == "more:services" -> ServicesScreen(
                    library = videos,
                    onBack = { moreScreen = "newhome" }
                )
                // One settings host in the new UI: general ->
                // index -> section, Back walks that stack and
                // finally returns to settingsOrigin (the mode
                // it was opened from). Section bodies are the
                // existing SettingsScreen tabs; its old "Home"
                // category list is never a landing page here
                // (initialTab is always a real section).
                key == "settings" -> SebSettingsHost(
                    motion = rememberSebMotion(),
                    versionLabel = "v" + appVersionLabel(ctx),
                    stack = settingsStack.split(",")
                        .filter { it.isNotBlank() },
                    onStackChange = {
                        settingsStack = it.joinToString(",") },
                    onExit = { exitSettings() },
                    onOpenDestination = { dest ->
                        openFromSettings(dest) },
                    onEditProfile = {
                        openFromSettings("editprofile") },
                    sectionContent = { tab, onBack ->
                        SettingsScreen(
                            folders = videos.map { it.folder }
                                .distinct().sorted(),
                            onBack = onBack,
                            onReplayTutorial = {
                                openFromSettings("tutorials") },
                            onManualScan = { refreshTick++ },
                            scanning = loading,
                            scanResult = if (scanError)
                                "Scan failed — check video permission."
                                else if (lastScanAt > 0)
                                    "Library: ${videos.size} videos • ${documents.size} documents"
                                else null,
                            initialTab = tab,
                            videos = videos, documents = documents,
                            onOpenStorage = {
                                openFromSettings("storage") })
                    })
                // Legacy restored show/folder positions land in the
                // new systems, never the old detail screens.
                key.startsWith("show:") -> NewHomeHost(ctx, videos, documents, initialMode = SebMode.SERIES, onOpenExisting = { dest -> openExisting(dest, "films") })
                // Home tab IS the bento home: never fall back to the
                // legacy HomeTab when navigation state is null/restored.
                key == "tab:Home" -> NewHomeHost(ctx, videos, documents, onOpenExisting = { dest -> openExisting(dest, "newhome") })
                key == "tab:Media" -> NewHomeHost(ctx, videos, documents, initialMode = SebMode.FILMS, onOpenExisting = { dest -> openExisting(dest, "films") })
                key == "more:films" -> NewHomeHost(ctx, videos, documents, initialMode = SebMode.FILMS, onOpenExisting = { dest -> openExisting(dest, "films") })
                key == "more:discovery" -> NewHomeHost(ctx, videos, documents, initialMode = SebMode.DISCOVERY, onOpenExisting = { dest -> openExisting(dest, "discovery") })
                key == "more:files" || key == "tab:Folders" ||
                    key.startsWith("folder:") -> {
                    val files = remember(videos, documents) {
                        FilesData.rails(videos, documents) }
                    val storage = remember(videos, documents) {
                        FilesData.storage(ctx, videos, documents) }
                    FilesHomeScreen(
                        rails = files, storage = storage,
                        download = null,
                        onHome = { moreScreen = "newhome" },
                        onOpenExisting = { dest ->
                            openExisting(dest, "files") },
                        onOpenFile = { row -> row.uri?.let { uri ->
                            when (row.kind) {
                                FileKind.VIDEO -> {
                                    val i = videos.indexOfFirst {
                                        it.uri.toString() ==
                                            uri.toString() }
                                    if (i >= 0) playVideos(ctx, videos, i)
                                    else playStream(ctx, uri.toString(),
                                        row.displayName)
                                }
                                FileKind.AUDIO ->
                                    moreScreen = "music"
                                FileKind.APP -> runCatching {
                                    ctx.startActivity(
                                        android.content.Intent(
                                            android.content.Intent
                                                .ACTION_VIEW, uri)
                                            .addFlags(android.content
                                                .Intent
                                                .FLAG_GRANT_READ_URI_PERMISSION))
                                }
                                FileKind.DOCUMENT ->
                                    openDocument(ctx, uri, row.name, "")
                            }
                        } },
                        onOpenDownloads = { moreScreen = "torrent" },
                        // Rail detail + Folders/Space live inside
                        // FilesHomeScreen under its persistent bar;
                        // routing out lost the bar and the state.
                        onRailMore = {},
                        onModeSelect = {},
                    )
                }
                key == "more:photos" -> PhotosShell(onHome = { moreScreen = "newhome" })
                key == "more:documents" -> DocumentsListScreen(documents) { moreScreen = "files" }
                key == "more:favorites" -> VideoListScreen("Favorites",
                    videos.filter { Store.favorites(ctx).contains(it.uri.toString()) }) { moreScreen = "newhome" }
                key == "more:lists" -> VideoListScreen("Watchlist",
                    videos.filter { Store.watchlist(ctx).contains(it.uri.toString()) }) { moreScreen = "newhome" }
                key == "more:history" -> VideoListScreen("Watch history",
                    Store.history(ctx).mapNotNull { h -> videos.firstOrNull { it.uri.toString() == h.uri } }
                        .distinctBy { it.id }) { moreScreen = "newhome" }
                key == "more:editprofile" -> EditProfileScreen(
                    onBack = { if (!backFromSettingsDest()) moreScreen = "newhome" },
                    onOpenSettings = { openSettings("settings", "editprofile") },
                    onOpenTerms = { openExisting("terms", moreScreen) },
                    onReplayTutorial = { openExisting("tutorials", moreScreen) },
                    onOpenProfiles = { openExisting("profiles", moreScreen) },
                    onOpenDiagnostics = { openExisting("diagnostics", moreScreen) }
                )
                key == "more:profiles" -> ProfilesScreen(
                    onBack = { if (!backFromSettingsDest()) moreScreen = "newhome" })
                key == "more:backup" -> BackupScreen(onBack = { if (!backFromSettingsDest()) moreScreen = "newhome" })
                key == "more:cloud" -> SebCloudScreen(
                    motion = rememberSebMotion(),
                    onBack = { if (!backFromSettingsDest()) moreScreen = "newhome" },
                    onPlay = { uri, title ->
                        playStream(ctx, uri.toString(), title) })
                key == "more:terms" -> TermsScreen(onBack = { if (!backFromSettingsDest()) moreScreen = "newhome" })
                key == "more:about" -> AboutScreen(onBack = { if (!backFromSettingsDest()) moreScreen = "newhome" })
                key == "more:diagnostics" -> DiagnosticsScreen(onBack = { if (!backFromSettingsDest()) moreScreen = "newhome" })
                key == "more:books" -> BooksHomeShell(
                    onHome = { moreScreen = "newhome" },
                    onOpenExisting = { dest ->
                        openExisting(dest, "books") },
                    onOpenBook = { book ->
                        BooksOpenRequest.request(book.id)
                        moreScreen = "books"
                    },
                    onOpenLibrary = { moreScreen = "books" },
                )
                // Legacy route name aliases the Books shell (Home /
                // Reviews / reader). It must never resurrect the
                // duplicated standalone Library list.
                key == "more:booksLibrary" -> BooksHomeShell(
                    onHome = { moreScreen = "newhome" },
                    onOpenBook = { book ->
                        BooksOpenRequest.request(book.id)
                        moreScreen = "books" },
                    onOpenLibrary = { moreScreen = "books" })
                key == "more:newhome" -> NewHomeHost(ctx, videos, documents, onOpenExisting = { dest -> openExisting(dest, "newhome") })
                key == "more:arcade" -> ArcadeScreen { moreScreen = "newhome" }
                key == "more:achievements" -> AchievementsScreen { moreScreen = "newhome" }
                key == "more:tutorials" -> TutorialsHubScreen(
                    onBack = { if (!backFromSettingsDest()) moreScreen = "newhome" },
                    onReplayMainTour = { moreScreen = "newhome"; showTour = true },
                    onOpenDestination = { dest -> when (dest) {
                        "tour" -> { moreScreen = "newhome"; showTour = true }
                        "settings" -> openSettings("settings", "tutorials")
                        "media" -> moreScreen = "films"
                        "books" -> moreScreen = "books"
                        "music" -> moreScreen = "music"
                        "arcade" -> moreScreen = "arcade"
                        "downloads" -> moreScreen = "torrent"
                        "backup" -> moreScreen = "backup"
                        "cloud" -> moreScreen = "cloud"
                        "home", "search" -> moreScreen = "newhome"
                        "photos" -> moreScreen = "photos"
                        "files" -> moreScreen = "files"
                        "browser" -> moreScreen = "browser"
                        "services" -> moreScreen = "services"
                        else -> moreScreen = "newhome"
                    } })
                else -> NewHomeHost(ctx, videos, documents, onOpenExisting = { dest -> openExisting(dest, "newhome") })
            }
            }
            }
            }

            if (loading && videos.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(50)).background(Card)
                    .border(1.dp, GoldBorder, RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    SebLoading(size = 22.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Scanning for new files…", color = TextMain,
                        fontSize = 13.sp, modifier = Modifier.weight(1f))
                    TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                        ScanControl.paused = true
                        scanJob?.cancel(); loading = false
                        runCatching { Troubleshooting.markScanFinished(ctx) }
                    }) { Text("Cancel", color = Amber, fontSize = 13.sp) }
                }
            }
            if (showFilter) {
                ModalBottomSheet(onDismissRequest = { showFilter = false },
                    containerColor = Card) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)
                        .padding(bottom = 28.dp)) {
                        Text("Filter & sort", color = TextMain, fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold)
                        if (tab == Tab.Media) {
                            Spacer(Modifier.height(14.dp))
                            Text("Show", color = TextMuted, fontSize = 13.sp)
                            Spacer(Modifier.height(6.dp))
                            SebChipFlow {
                                listOf("All", "Movies", "Series", "Videos").forEach { f ->
                                    FilterChip(modifier = Modifier.heightIn(min = 48.dp), selected = libraryFilter == f,
                                        onClick = { libraryFilter = f },
                                        label = { Text(f) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = Amber,
                                            selectedLabelColor = Color.Black,
                                            labelColor = TextMuted, containerColor = Bg))
                                }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Text("Sort by", color = TextMuted, fontSize = 13.sp)
                        Spacer(Modifier.height(6.dp))
                        SebChipFlow {
                            Sort.entries.forEach { srt ->
                                FilterChip(modifier = Modifier.heightIn(min = 48.dp), selected = sort == srt,
                                    onClick = { sort = srt },
                                    label = { Text(srt.name) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Amber,
                                        selectedLabelColor = Color.Black,
                                        labelColor = TextMuted, containerColor = Bg))
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Ascending order", color = TextMain,
                                modifier = Modifier.weight(1f), fontSize = 15.sp)
                            Switch(checked = sortAsc, onCheckedChange = { sortAsc = it },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.Black, checkedTrackColor = Amber))
                        }
                        Spacer(Modifier.height(10.dp))
                        Button(onClick = { showFilter = false },
                            modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Amber, contentColor = Color.Black)) {
                            Text("Done", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
    // Eye night mode: warm dim overlay above SeB screens. No
    // clickable, so touches pass through; dialogs/player are
    // separate windows and keep their own brightness (honest limit).
    if (Settings.eyeNightMode) {
        Box(Modifier.fillMaxSize()
            .background(Color(0xFF2A1400).copy(alpha = 0.28f)))
        Box(Modifier.fillMaxSize()
            .background(Color(0xFFFF9A3C).copy(alpha = 0.06f)))
    }
    if (showTour) {
        CoachMarkTour(
            steps = firstLaunchTourSteps(),
            bounds = emptyMap(),
            introTitle = Settings.tr("Welcome to SeB Player",
                "أهلًا بيك في SeB Player"),
            introBody = Settings.tr(
                "A one-minute tour — Home, Settings, cloud setup and every mode.",
                "جولة دقيقة: الهوم والإعدادات وإعداد السحابة وكل الأقسام."),
            onFinished = { TutorialProgress.setDone(ctx, "intro") },
            onDone = { showTour = false; setOfferTour(false)
                TutorialProgress.markFirstLaunchTourSeen(ctx)
                tab = Tab.Home; moreScreen = "newhome" })
    }
    // Picker/PIN -> Home entrance cover: solid scrim colour,
    // identical to the frame the PIN sheet / picker faded to,
    // fading out over the rising Home. Consumes touches so a
    // tap mid-entrance cannot land on Home underneath; removed
    // by the animation's finishedListener (homeCover = false),
    // so it never lingers as a translucent ghost layer.
    if (homeCover) {
        Box(Modifier.fillMaxSize()
            .graphicsLayer { alpha = 1f - homeEnterT }
            .background(Color(0xFF060608))
            .clickable(
                interactionSource = remember {
                    MutableInteractionSource() },
                indication = null) {})
    }
    }
    }
}


@Composable
fun VideoListScreen(title: String, list: List<VideoItem>, onBack: () -> Unit) {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().background(Bg)) {
        SebScreenHeader(title = title, onBack = onBack,
            subtitle = if (list.isEmpty()) "Nothing here yet"
                else "${list.size} videos")
        if (list.isEmpty()) Box(Modifier.fillMaxSize().padding(16.dp),
            contentAlignment = Alignment.TopCenter) {
            SebEmptyState(title = "Nothing here yet",
                body = "Videos you add here will show up on this page.",
                icon = Icons.Outlined.VideoLibrary) }
        else LazyColumn(Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(list, key = { it.id }, contentType = { "row" }) { v ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card)
                    .border(1.dp, GoldBorder, RoundedCornerShape(16.dp))
                    .clickable { playVideos(ctx, list, list.indexOf(v)) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(96.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))) {
                        Thumb(v, Modifier.fillMaxSize()) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(v.title, color = TextMain, fontWeight = FontWeight.SemiBold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(fmtDuration(v.durationMs), color = TextMuted, fontSize = 13.sp)
                    }
                    Icon(Icons.Outlined.PlayArrow, "Play", tint = Amber)
                }
            }
        }
    }
}

@Composable
fun DocumentsListScreen(documents: List<DocItem>, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // v2.10.5 blank-page fix: this screen used to render only
    // the list handed in from App, which is empty until the
    // deferred documents scan finishes — and on Android 13+
    // (video/audio media permission only) MediaStore.Files
    // exposes no PDFs at all, so the page was a header over a
    // blank list forever. Now the screen scans itself on
    // entry, shows loading, then real documents or an honest
    // empty state with working next steps. Never blank.
    var own by remember { mutableStateOf<List<DocItem>?>(null) }
    var scanning by remember { mutableStateOf(true) }
    fun rescan() {
        scanning = true
        scope.launch {
            own = withContext(Dispatchers.IO) {
                runCatching { scanDocuments(ctx) }
                    .onFailure { CrashLog.record(ctx, "scanDocuments", it) }
                    .getOrDefault(emptyList())
            }
            scanning = false
        }
    }
    LaunchedEffect(Unit) { rescan() }
    val shown = (own ?: documents)
        .distinctBy { it.uri.toString() }
        .sortedByDescending { it.dateAdded }
    val pickFile = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(
                    uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val name = uri.lastPathSegment?.substringAfterLast('/') ?: "Document"
            openDocument(ctx, uri, name,
                ctx.contentResolver.getType(uri) ?: "")
        }
    }
    val allFiles = android.os.Build.VERSION.SDK_INT < 30 ||
        android.os.Environment.isExternalStorageManager()
    Column(Modifier.fillMaxSize().background(Bg)) {
        SebScreenHeader(title = "Files", onBack = onBack,
            subtitle = when {
                scanning && shown.isEmpty() -> "Looking for your documents…"
                shown.isEmpty() -> "PDF, PPTX, DOCX & text on this phone"
                else -> "${shown.size} documents · PDF, PPTX, DOCX & text"
            }) {
            IconButton(onClick = { rescan() }) {
                Icon(Icons.Outlined.Refresh, "Rescan documents",
                    tint = if (scanning) TextMuted else Amber)
            }
        }
        when {
            scanning && shown.isEmpty() -> Box(
                Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    SebLoading(size = 44.dp)
                    Spacer(Modifier.height(14.dp))
                    Text("Finding your documents…", color = TextMuted,
                        fontSize = 14.sp)
                }
            }
            shown.isEmpty() -> LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(vertical = 12.dp)) {
                item {
                    SebEmptyState(
                        title = "No documents found yet",
                        body = if (allFiles)
                            "SeB looked in Download, Documents and " +
                            "the media library and found no PDF, " +
                            "PPTX, DOCX or text files. Open one " +
                            "directly, or add files and rescan."
                        else
                            "Android only lets SeB see videos and " +
                            "music with the current permission, so " +
                            "PDFs stay hidden. Allow all-files " +
                            "access, or open a document directly — " +
                            "either way this page will list it.",
                        icon = Icons.Outlined.Description,
                        actionLabel = if (allFiles) "Open a document"
                            else "Allow all-files access",
                        onAction = {
                            if (allFiles) pickFile.launch(arrayOf("*/*"))
                            else runCatching {
                                ctx.startActivity(android.content.Intent(
                                    android.provider.Settings
                                        .ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                    android.net.Uri.parse(
                                        "package:" + ctx.packageName)))
                            }.onFailure {
                                runCatching { ctx.startActivity(
                                    android.content.Intent(android.provider
                                        .Settings
                                        .ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                            }
                        })
                }
                item {
                    SebGroupCard(label = "More ways in") {
                        SebRow(title = "Open a document",
                            detail = "Pick any PDF, PPTX, DOCX or text file",
                            icon = Icons.Outlined.FolderOpen,
                            onClick = { pickFile.launch(arrayOf("*/*")) })
                        SebRowDivider()
                        SebRow(title = "Rescan",
                            detail = "Look again after adding files",
                            icon = Icons.Outlined.Refresh,
                            onClick = { rescan() })
                    }
                }
            }
            else -> LazyColumn(Modifier.fillMaxSize()
                .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 104.dp)) {
                items(shown, key = { it.uri.toString() },
                    contentType = { "doc" }) { doc ->
                    SebCard(onClick = {
                        openDocument(ctx, doc.uri, doc.name, doc.mime) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SebIconTile(Icons.Outlined.Description)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                SebFitText(cleanTitle(doc.name), 15.sp,
                                    color = TextMain,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2)
                                Spacer(Modifier.height(3.dp))
                                SebFitText(
                                    "${doc.kind} • ${fmtSize(doc.sizeBytes)}" +
                                    if (doc.folder.isNotBlank())
                                        " • ${doc.folder}" else "",
                                    12.sp, color = TextMuted, maxLines = 2)
                            }
                            SebCountPill(doc.kind)
                        }
                    }
                }
                item {
                    SebRow(title = "Open another document",
                        detail = "Pick a file SeB has not listed",
                        icon = Icons.Outlined.FolderOpen,
                        onClick = { pickFile.launch(arrayOf("*/*")) })
                }
            }
        }
    }
}

/* ============================================================
 * Profile picker + PIN sheet + registration.
 *
 * Picker/PIN: picker-pin-spec-31ed0b90 (2026-12-14), which
 * supersedes the picker/PIN parts of SeB-Player-spec_1_opdo.
 * Registration: SeB-Player-spec_1_opdo sections 14 + 16 (the
 * new PDF covers picker+PIN only).
 *
 * Both specs are written on a 720 x 1640 design canvas. Every
 * number below is a design unit; the canvas is scaled by
 * s = min(screenW/720, screenH/1640) and centred, so all
 * geometry, type and gaps keep exact spec proportions on any
 * phone and always fit. One deliberate deviation, ordered by
 * Shehab: the deck cards are scaled x1.15 (240x350 -> 276x403
 * design units, fan translate 112 -> 129, deck centre kept at
 * (360,915)) so they read slightly bigger than the 21160
 * screenshot; page dots move 1163 -> 1206 to clear the taller
 * fan. Type inside the card keeps spec sizes.
 *
 * Inter (400/500/600) is bundled in res/font (SIL OFL 1.1,
 * licence in res/raw/inter_license.txt).
 * ============================================================ */

private val SpecAccent: Color get() = Settings.accent
private val SpecError = Color(0xFFE0685A)
private val SpecEOut = androidx.compose.animation.core
    .CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val SpecEStd = androidx.compose.animation.core
    .CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
private val SpecEIn = androidx.compose.animation.core
    .CubicBezierEasing(0.4f, 0f, 1f, 1f)
private val SpecESpring = androidx.compose.animation.core
    .CubicBezierEasing(0.34f, 1.4f, 0.64f, 1f)

private val SpecInter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold))

/** Reduced motion: user animations toggle off, or the system
 *  animator duration scale is 0. Spec section 20 then applies:
 *  crossfades only, nothing translates/scales/rotates. */
@Composable
private fun specReducedMotion(): Boolean {
    val ctx = LocalContext.current
    val systemOff = remember {
        runCatching {
            android.provider.Settings.Global.getFloat(
                ctx.contentResolver,
                android.provider.Settings.Global
                    .ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
    return !Settings.animations || systemOff
}

/** One spec entrance: 0 -> 1 over [dur]ms after [delay]ms.
 *  Reduced motion collapses to a plain 200ms fade. */
@Composable
private fun specProgress(delay: Int, dur: Int,
    easing: androidx.compose.animation.core.Easing = SpecEOut,
    reduced: Boolean): Float {
    val anim = remember {
        androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) {
        if (reduced) {
            anim.animateTo(1f, tween(200, easing = SpecEStd))
        } else {
            if (delay > 0) kotlinx.coroutines.delay(delay.toLong())
            anim.animateTo(1f, tween(dur, easing = easing))
        }
    }
    return anim.value
}

/** Spec text: size/tracking are design units (tracking in em,
 *  converted to sp). Font scale is honoured up to 1.3x so the
 *  fixed canvas geometry never breaks. */
@Composable
private fun SpecText(text: String, s: Float, size: Float,
    weight: FontWeight = FontWeight.Normal,
    trackingEm: Float = 0f, color: Color = Color.White,
    lineHeight: Float = 0f,
    textAlign: androidx.compose.ui.text.style.TextAlign? = null,
    maxLines: Int = 1, modifier: Modifier = Modifier,
    floor: Float = 12f) {
    val fontScale = androidx.compose.ui.platform
        .LocalDensity.current.fontScale.coerceIn(1f, 1.3f)
    Text(text, color = color, maxLines = maxLines,
        overflow = TextOverflow.Ellipsis, textAlign = textAlign,
        modifier = modifier,
        style = TextStyle(
            fontFamily = SpecInter,
            fontSize = maxOf(floor, size * s).sp,
            fontWeight = weight,
            letterSpacing = (trackingEm * size * s /
                fontScale).sp,
            lineHeight = if (lineHeight > 0f)
                (lineHeight * size * s / fontScale).sp
                else androidx.compose.ui.unit.TextUnit.Unspecified,
            platformStyle = androidx.compose.ui.text
                .PlatformTextStyle(includeFontPadding = false),
            lineHeightStyle = androidx.compose.ui.text
                .style.LineHeightStyle(
                    alignment = androidx.compose.ui.text.style
                        .LineHeightStyle.Alignment.Center,
                    trim = androidx.compose.ui.text.style
                        .LineHeightStyle.Trim.Both)))
}

/** Grayscale + contrast + brightness photo filter (spec 7/9:
 *  grayscale(1) contrast(1.08) brightness(.94) on cards,
 *  contrast(1.06) on the PIN avatar). */
private fun specPhotoFilter(contrast: Float,
    brightness: Float): androidx.compose.ui.graphics.ColorFilter {
    val f = contrast * brightness
    val off = (1f - contrast) * 127.5f * brightness
    val r = 0.213f * f; val g = 0.715f * f; val b = 0.072f * f
    return androidx.compose.ui.graphics.ColorFilter.colorMatrix(
        androidx.compose.ui.graphics.ColorMatrix(floatArrayOf(
            r, g, b, 0f, off,
            r, g, b, 0f, off,
            r, g, b, 0f, off,
            0f, 0f, 0f, 1f, 0f)))
}

/** Tiled film grain (spec layer 6: opacity .30, blend overlay).
 *  One small pre-generated noise tile, drawn tiled; it also
 *  dithers every gradient so they never band. */
@Composable
private fun rememberSpecGrain():
        androidx.compose.ui.graphics.ImageBitmap {
    return remember {
        val n = 160
        val bmp = Bitmap.createBitmap(n, n,
            Bitmap.Config.ARGB_8888)
        val rnd = java.util.Random(0x5EB)
        val px = IntArray(n * n)
        for (i in px.indices) {
            val v = rnd.nextInt(256)
            px[i] = android.graphics.Color.argb(255, v, v, v)
        }
        bmp.setPixels(px, 0, n, 0, 0, n, n)
        bmp.asImageBitmap()
    }
}

/** Spec section 4 background, painted bottom to top:
 *  base gradient, masked grid, amber bloom, orbit rings,
 *  vignette, grain. [lightT] drives PC6 LightIn (bloom and
 *  rings come up after the cards land). Coordinates are
 *  design units scaled by [s]; the canvas is centred by the
 *  caller, this fills the whole screen. */
@Composable
private fun SpecBackdrop(s: Float, originX: Float,
    originY: Float, lightT: Float) {
    val grain = rememberSpecGrain()
    // [s]/[originX]/[originY] are dp; every draw call below
    // is in px. The old code fed dp numbers straight into
    // the canvas, so on a density-2 phone the orbit rings
    // landed at quarter-width/upper-third as a stray giant
    // circle (v2.7.8 trial) and the grid was half-pitch.
    // Convert once here, like VaultBackdrop does.
    val density = androidx.compose.ui.platform
        .LocalDensity.current.density
    val u = s * density // px per design unit
    val oxPx = originX * density
    val oyPx = originY * density
    Box(Modifier.fillMaxSize()) {
    // Static layers cached: redrawn only on size change, so
    // drag/swap frames never repaint grid+grain on weak GPUs.
    Box(Modifier.fillMaxSize().drawWithCache {
        onDrawBehind {
        val w = size.width; val h = size.height
        // Layer 1: base, four stops, never a solid.
        drawRect(Brush.verticalGradient(
            0f to Color(0xFF0C0C11), 0.38f to Color(0xFF0A0A0E),
            0.62f to Color(0xFF09090C), 1f to Color(0xFF070709)))
        // Layer 2: grid, minor 40 / major 160, radial mask
        // (120% x 92% at 50% 40%: opaque to 22%, .72 at 62%,
        // transparent at 100%). True ellipse radii — the old
        // max(w,h) radius made the falloff a giant circle
        // whose edge showed during the entrance.
        val minor = 40f * u; val major = 160f * u
        run<Unit> { val sebCanvas = drawContext.canvas
            sebCanvas.saveLayer(
                androidx.compose.ui.geometry.Rect(0f, 0f, w, h),
                androidx.compose.ui.graphics.Paint())
            var x = oxPx % minor
            while (x < w) {
                val isMajor = kotlin.math.abs(
                    ((x - oxPx) % major + major) % major) < 1f
                drawLine(Color.White.copy(alpha =
                    if (isMajor) 0.045f else 0.028f),
                    Offset(x, 0f), Offset(x, h), 1f)
                x += minor
            }
            var y = oyPx % minor
            while (y < h) {
                val isMajor = kotlin.math.abs(
                    ((y - oyPx) % major + major) % major) < 1f
                drawLine(Color.White.copy(alpha =
                    if (isMajor) 0.045f else 0.028f),
                    Offset(0f, y), Offset(w, y), 1f)
                y += minor
            }
            // Mask: keep grid only inside the radial falloff.
            // Radius = half-diagonal x1.06 centred (code53
            // #6): the old ellipse (0.60w x 0.46h) ended
            // inside the frame, so its edge showed as a
            // giant dark oval. This edge never lands on
            // screen; falloff stays subtle across it.
            val maskR = kotlin.math.hypot(w, h) / 2f * 1.06f
            val maskC = Offset(w * 0.5f, h * 0.5f)
            drawCircle(Brush.radialGradient(
                0f to Color.Black, 0.22f to Color.Black,
                0.62f to Color.Black.copy(alpha = 0.72f),
                1f to Color.Transparent,
                center = maskC, radius = maskR),
                radius = maskR, center = maskC,
                blendMode = androidx.compose.ui.graphics
                    .BlendMode.DstIn)
            sebCanvas.restore()
        }
        // Layer 5: vignette. Same half-diagonal x1.06
        // centred radius as the grid mask (code53 #6), so
        // the darkening has no visible oval edge in frame.
        val vigR = kotlin.math.hypot(w, h) / 2f * 1.06f
        val vigC = Offset(w * 0.5f, h * 0.5f)
        drawCircle(Brush.radialGradient(
            0f to Color.Transparent, 0.36f to Color.Transparent,
            0.70f to Color.Black.copy(alpha = 0.28f),
            1f to Color.Black.copy(alpha = 0.62f),
            center = vigC, radius = vigR),
            radius = vigR, center = vigC)
    } })
    // Layers 3+4 (bloom, orbit rings) animate in (PC6), so
    // they live on their own canvas above the cached stack
    // and below the vignette/grain feel of the static layer.
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width; val h = size.height
        if (lightT > 0f) {
            // Layer 3: amber bloom, ellipse 58% x 40% of the
            // design canvas at (360, 46% of 1640), stops
            // .22/.13/.06/.02/0 at 0/22/44/62/84%. Radii in
            // design units (209 x 328): the old radius was
            // max(w,h) px, an ellipse wider than the screen
            // with a visible boundary — the entrance giant
            // circle. Now it ends fully transparent inside
            // the frame, centred on the deck.
            val bloomCx = oxPx + 360f * u
            val bloomCy = oyPx + 1640f * 0.46f * u
            val bloomRx = 209f * u; val bloomRy = 328f * u
            drawContext.transform.translate(bloomCx, bloomCy)
            drawContext.transform.scale(bloomRx / bloomRy, 1f)
            drawCircle(Brush.radialGradient(
                0f to SpecAccent.copy(alpha = 0.22f * lightT),
                0.22f to SpecAccent.copy(alpha = 0.13f * lightT),
                0.44f to SpecAccent.copy(alpha = 0.06f * lightT),
                0.62f to SpecAccent.copy(alpha = 0.02f * lightT),
                0.84f to Color.Transparent,
                1f to Color.Transparent,
                center = Offset.Zero, radius = bloomRy),
                radius = bloomRy, center = Offset.Zero)
            drawContext.transform.scale(bloomRy / bloomRx, 1f)
            drawContext.transform.translate(-bloomCx, -bloomCy)
            // Layer 4: orbit rings on the deck centre
            // (360,875), diameters 470 and 640 design units,
            // alpha .06 / .045 (PC6 takes them to .6 of that,
            // hence the pre-scaled alphas). Density-correct
            // now, so they ring the deck instead of floating
            // off-centre; kept faint so they read as orbit,
            // not a giant circle artifact.
            val cx = oxPx + 360f * u
            val cy = oyPx + 875f * u
            drawCircle(SpecAccent.copy(alpha = 0.030f * lightT),
                radius = 235f * u, center = Offset(cx, cy),
                style = Stroke(width = 1f))
            drawCircle(SpecAccent.copy(alpha = 0.022f * lightT),
                radius = 320f * u, center = Offset(cx, cy),
                style = Stroke(width = 1f))
        }
    }
    // Layer 6: grain, cached, above bloom so it dithers it.
    Box(Modifier.fillMaxSize().drawWithCache {
        onDrawBehind {
            val tile = 160
            var gy = 0
            while (gy < size.height) {
                var gx = 0
                while (gx < size.width) {
                    drawImage(grain,
                        dstOffset = androidx.compose.ui.unit
                            .IntOffset(gx, gy),
                        dstSize = IntSize(tile, tile),
                        alpha = 0.30f,
                        blendMode = androidx.compose.ui.graphics
                            .BlendMode.Overlay)
                    gx += tile
                }
                gy += tile
            }
        }
    })
    }
}

/** Canvas metrics: design-unit scale + centred origin (dp). */
private data class SpecCanvas(val s: Float, val ox: Float,
    val oy: Float) {
    fun x(v: Float) = (ox + v * s).dp
    fun y(v: Float) = (oy + v * s).dp
    fun d(v: Float) = (v * s).dp
}

@Composable
private fun specCanvas(maxW: androidx.compose.ui.unit.Dp,
    maxH: androidx.compose.ui.unit.Dp): SpecCanvas {
    val s = minOf(maxW.value / 720f, maxH.value / 1640f)
    return SpecCanvas(s, (maxW.value - 720f * s) / 2f,
        (maxH.value - 1640f * s) / 2f)
}

/** Privacy pill (spec 5.6): 404x56 at (158,1486), radius 28.
 *  Not a button. Stays visible and undimmed under the PIN
 *  sheet, so the picker draws it above the scrim. */
@Composable
private fun SpecPrivacyPill(c: SpecCanvas, alpha: Float,
    translateY: Float, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = Modifier
            .offset(x = c.x(90f), y = c.y(1470f))
            .size(c.d(540f), c.d(76f))
            .graphicsLayer {
                this.alpha = alpha
                translationY = translateY
            }
            .clip(RoundedCornerShape(c.d(38f)))
            .background(Color(0xFF101014).copy(alpha = 0.55f))
            .border(1.dp, SpecAccent.copy(alpha = 0.28f),
                RoundedCornerShape(c.d(38f)))
            .padding(horizontal = c.d(20f))) {
        Icon(Icons.Outlined.Lock, null,
            tint = SpecAccent.copy(alpha = 0.82f),
            modifier = Modifier.size(c.d(22f)))
        Spacer(Modifier.width(c.d(13f)))
        SpecText(text, c.s, 17.5f,
            color = Color.White.copy(alpha = 0.62f))
    }
}

/** Per-profile PIN lockout (spec 18): 5 failures lock, waits
 *  double 30/60/120 capped 300s, correct PIN clears. Kept in
 *  memory here (not in the sheet) so cancelling and reopening
 *  cannot reset it. */
private object PinLockout {
    // id -> (failures since lock, lockedUntilMs, lockCount)
    private val state = mutableMapOf<String, Triple<Int, Long, Int>>()
    fun lockedUntil(id: String): Long =
        state[id]?.second ?: 0L
    fun failures(id: String): Int = state[id]?.first ?: 0
    /** Records a failure; returns locked-until ms (0 = open). */
    fun recordFailure(id: String): Long {
        val (fails, _, locks) = state[id] ?: Triple(0, 0L, 0)
        val n = fails + 1
        return if (n >= 5) {
            val wait = minOf(30L shl locks, 300L) * 1000L
            val until = System.currentTimeMillis() + wait
            state[id] = Triple(0, until, locks + 1)
            until
        } else {
            state[id] = Triple(n, 0L, locks)
            0L
        }
    }
    fun recordSuccess(id: String) { state.remove(id) }
}

/** PIN sheet (spec 8/9, motion PC12-PC25). A sheet over the
 *  picker: scrim + 640x1112 panel at (40,288), avatar 150,
 *  dots 16 gap 40, keys 125 pitch 156, Cancel. Also used in
 *  create mode from registration (enter + confirm).
 *  [verify] runs on IO; return true to unlock. In create mode
 *  [onCreatePin] receives the confirmed PIN instead.
 *  The caller draws the privacy pill above this (undimmed). */
@Composable
private fun PinSheet(c: SpecCanvas, name: String,
    role: String?, avatar: Bitmap?, lockId: String?,
    createMode: Boolean,
    verify: suspend (String) -> Boolean,
    onCreatePin: (String) -> Unit,
    onDismiss: () -> Unit, onSuccess: () -> Unit) {
    val reduced = specReducedMotion()
    val scope = rememberCoroutineScope()
    val haptics = androidx.compose.ui.platform
        .LocalHapticFeedback.current
    var pin by remember { mutableStateOf("") }
    var firstPin by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var success by remember { mutableStateOf(false) }
    var exiting by remember { mutableStateOf(false) }
    var inputReady by remember { mutableStateOf(reduced) }
    var flash by remember { mutableStateOf(false) }
    var keysDim by remember { mutableFloatStateOf(1f) }
    var lockedUntil by remember {
        mutableLongStateOf(lockId?.let {
            PinLockout.lockedUntil(it) } ?: 0L) }
    var nowMs by remember {
        mutableLongStateOf(System.currentTimeMillis()) }
    val locked = lockedUntil > nowMs
    val shakeX = remember {
        androidx.compose.animation.core.Animatable(0f) }
    val reject = remember {
        androidx.compose.animation.core.Animatable(1f) }
    val exitT = remember {
        androidx.compose.animation.core.Animatable(0f) }
    val unlockT = remember {
        androidx.compose.animation.core.Animatable(0f) }
    val sheetIn = specProgress(120, 420, SpecEOut, reduced)
    val scrimIn = specProgress(100, 260, SpecEStd, reduced)
    LaunchedEffect(Unit) {
        // Keypad accepts input from 480ms (spec 15).
        if (!reduced) kotlinx.coroutines.delay(480)
        inputReady = true
    }
    LaunchedEffect(lockedUntil) {
        while (System.currentTimeMillis() < lockedUntil) {
            nowMs = System.currentTimeMillis()
            kotlinx.coroutines.delay(250)
        }
        nowMs = System.currentTimeMillis()
    }
    fun close() {
        if (exiting || success) return
        exiting = true
        pin = "" // dots clear on first exit frame (PC23)
        scope.launch {
            if (reduced) exitT.animateTo(1f,
                tween(200, easing = SpecEStd))
            else exitT.animateTo(1f,
                tween(320, easing = SpecEIn))
            onDismiss()
        }
    }
    fun rejectPin(msg: String) {
        status = msg
        flash = true
        keysDim = 0.55f
        haptics.performHapticFeedback(androidx.compose.ui
            .hapticfeedback.HapticFeedbackType.LongPress)
        scope.launch {
            // PC18: dots empty right-to-left, 30ms stagger.
            reject.snapTo(0f)
            reject.animateTo(1f, tween(160, easing = SpecEStd))
            pin = ""
        }
        scope.launch {
            // PC19 shake (colour flash only if reduced).
            if (!reduced) {
                val steps = listOf(-10f to 60, 8f to 60,
                    -5f to 60, 3f to 60, 0f to 80)
                for ((target, ms) in steps)
                    shakeX.animateTo(target * c.s,
                        tween(ms, easing = SpecEStd))
            }
            kotlinx.coroutines.delay(200)
            flash = false
            keysDim = 1f
        }
    }
    fun submit(attempt: String) {
        if (createMode) {
            val first = firstPin
            if (first == null) {
                firstPin = attempt; pin = ""; status = ""
            } else if (first == attempt) {
                success = true
                scope.launch {
                    if (!reduced) unlockT.animateTo(1f,
                        tween(300, easing = SpecEStd))
                    onCreatePin(attempt)
                }
            } else {
                firstPin = null
                rejectPin("PINs don't match. Start again.")
            }
            return
        }
        busy = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                verify(attempt) }
            busy = false
            if (ok) {
                lockId?.let { PinLockout.recordSuccess(it) }
                status = ""; success = true
                haptics.performHapticFeedback(androidx.compose
                    .ui.hapticfeedback.HapticFeedbackType
                    .LongPress)
                // Unlock exit: panel + avatar fade fully to
                // zero over the scrim, which stays opaque, so
                // the last PIN frame is solid near-black and
                // the picker never reappears underneath. Home
                // then enters under a cover of the same colour
                // (App homeEnterT) — sequential, never overlap.
                // The old fade stopped the panel at 15% alpha,
                // grew the avatar and faded the scrim out,
                // ghosting panel + avatar over the picker
                // before a hard cut to Home (trial ~9s).
                if (reduced) unlockT.animateTo(1f,
                    tween(200, easing = SpecEStd))
                else unlockT.animateTo(1f,
                    tween(340, easing = SpecEStd))
                onSuccess()
            } else {
                val until = lockId?.let {
                    PinLockout.recordFailure(it) } ?: 0L
                if (until > 0L) {
                    lockedUntil = until
                    nowMs = System.currentTimeMillis()
                    rejectPin("")
                } else {
                    val left = 5 - (lockId?.let {
                        PinLockout.failures(it) } ?: 1)
                    rejectPin("Wrong PIN. $left " +
                        if (left == 1) "try left" else "tries left")
                }
            }
        }
    }
    fun press(d: String) {
        if (!inputReady || busy || success || exiting ||
            locked) return
        haptics.performHapticFeedback(androidx.compose.ui
            .hapticfeedback.HapticFeedbackType.TextHandleMove)
        if (d == "⌫") { pin = pin.dropLast(1); return }
        if (pin.length >= PIN_LENGTH) return
        if (status.isNotEmpty()) status = "" // PC20 clear
        pin += d
        if (pin.length == PIN_LENGTH) submit(pin)
    }
    androidx.activity.compose.BackHandler(
        enabled = !success && !exiting) { close() }
    val remainSec = if (locked)
        ((lockedUntil - nowMs + 999) / 1000).toInt() else 0
    val statusText = when {
        locked -> "Too many tries. Try again in " +
            "${remainSec / 60}:" +
            (remainSec % 60).toString().padStart(2, '0')
        else -> status
    }
    Box(Modifier.fillMaxSize()) {
        // Scrim (spec 8). Not tap-dismissable (spec 21).
        // Fades only on Cancel/drag exit; on unlock it stays
        // opaque so the picker cannot ghost back through
        // while the panel fades out over it.
        Box(Modifier.fillMaxSize().graphicsLayer {
            alpha = scrimIn * (1f - exitT.value)
        }.background(Color(0xFF060608)))
        // Panel 640x1112 at (40,288), radius 32. Downward drag
        // past 80 dismisses (PC23); Cancel is the other exit.
        var dragY by remember { mutableFloatStateOf(0f) }
        Box(Modifier.offset(x = c.x(20f), y = c.y(240f))
            .size(c.d(680f), c.d(1160f))
            .graphicsLayer {
                val enter = sheetIn
                // Full fade to zero on unlock (panel layer
                // alpha carries avatar/keys with it): no
                // translucent panel remnant frame.
                alpha = enter * (1f - exitT.value) *
                    (1f - unlockT.value)
                translationY = (if (reduced) 0f else
                    (1f - enter) * 80f * c.s +
                    exitT.value * 60f * c.s +
                    unlockT.value * 18f * c.s) + dragY
                val sc = if (reduced) 1f else
                    0.98f + 0.02f * enter - 0.02f * exitT.value
                scaleX = sc; scaleY = sc
                shadowElevation = 40f
                shape = RoundedCornerShape(c.d(32f))
                spotShadowColor = SpecAccent.copy(alpha = 0.5f)
                ambientShadowColor = SpecAccent.copy(alpha = 0.5f)
            }
            .background(Brush.verticalGradient(listOf(
                Color(0xFF1C1C22), Color(0xFF141419))),
                RoundedCornerShape(c.d(32f)))
            .border(1.dp, SpecAccent.copy(alpha = 0.30f),
                RoundedCornerShape(c.d(32f)))
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (dragY > 80f * c.s) close()
                        dragY = 0f
                    },
                    onDragCancel = { dragY = 0f }
                ) { change, amount ->
                    if (amount > 0f || dragY > 0f) {
                        change.consume()
                        dragY = (dragY + amount)
                            .coerceAtLeast(0f)
                    }
                }
            }) {
            // Avatar 150, centred, top 320 (panel-relative 32).
            val avatarIn = specProgress(220, 320, SpecEOut,
                reduced)
            Box(Modifier.offset(x = c.d(230f), y = c.d(36f))
                .size(c.d(220f))
                .graphicsLayer {
                    alpha = avatarIn
                    // No unlock growth: the old +14% avatar
                    // blow-up was the ghost circle remnant.
                    // It fades with the panel layer instead.
                    val sc = if (reduced) 1f else
                        0.90f + 0.10f * avatarIn
                    scaleX = sc; scaleY = sc
                    // No shadowElevation here (code53 #8):
                    // the 50f circle shadow layer clipped/
                    // haloed the lock badge at the ring.
                }) {
                Box(Modifier.fillMaxSize()
                    .clip(androidx.compose.foundation.shape
                        .CircleShape)
                    .background(Color(0xFF232027))
                    .border(c.d(2f),
                        when {
                            flash -> SpecError.copy(alpha = 0.55f)
                            success -> SpecAccent
                            else -> SpecAccent
                        },
                        androidx.compose.foundation.shape
                            .CircleShape),
                    contentAlignment = Alignment.Center) {
                    if (avatar != null) Image(
                        avatar.asImageBitmap(), name,
                        Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        alignment = androidx.compose.ui
                            .BiasAlignment(0f, -0.48f),
                        colorFilter = specPhotoFilter(1.06f, 1f))
                    else SpecText(name.take(1).uppercase(), c.s,
                        56f, FontWeight.SemiBold,
                        color = SpecAccent)
                }
                // Lockout arc over the ring (PC21): depletes
                // clockwise from the top, linear.
                if (locked) {
                    Canvas(Modifier.fillMaxSize()) {
                        // Fraction of the current wait left;
                        // wait tiers double 30/60/120/300s.
                        val remainMs = (lockedUntil - nowMs)
                            .coerceAtLeast(0L)
                        val tier = listOf(30_000L, 60_000L,
                            120_000L, 300_000L)
                            .firstOrNull { remainMs <= it }
                            ?: 300_000L
                        val frac = (remainMs.toFloat() / tier)
                            .coerceIn(0f, 1f)
                        drawArc(SpecError.copy(alpha = 0.8f),
                            startAngle = -90f,
                            sweepAngle = 360f * frac,
                            useCenter = false,
                            style = Stroke(width = 2f * c.s *
                                density))
                    }
                }
                // Lock badge 64 at 45 degrees, fully inside
                // the avatar ring (code53 #8): avatar r=120,
                // badge r=32, centre 88 from avatar centre
                // along the diagonal => -26 from BottomEnd.
                // It used to sit in the square corner,
                // outside the circular ring.
                Box(Modifier.align(Alignment.BottomEnd)
                    .offset(x = c.d(-22f), y = c.d(-22f))
                    .size(c.d(58f))
                    .clip(androidx.compose.foundation.shape
                        .CircleShape)
                    .background(Color(0xFF14141A))
                    .border(1.dp,
                        SpecAccent.copy(alpha = 0.55f),
                        androidx.compose.foundation.shape
                            .CircleShape),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Lock, "PIN locked",
                        tint = SpecAccent,
                        modifier = Modifier.size(c.d(32f)))
                }
            }
            // Name (title 30/600) top 470 -> panel y 182.
            val nameIn = specProgress(260, 260, SpecEOut, reduced)
            SpecText(name, c.s, 38f, FontWeight.SemiBold,
                trackingEm = -0.028f,
                textAlign = androidx.compose.ui.text.style
                    .TextAlign.Center,
                modifier = Modifier.offset(y = c.d(272f))
                    .fillMaxWidth()
                    .graphicsLayer {
                        alpha = nameIn * (1f - unlockT.value)
                        translationY = if (reduced) 0f else
                            (1f - nameIn) * 8f * c.s
                    })
            // Prompt top 512 -> panel y 224.
            val promptIn = specProgress(300, 220, SpecEOut,
                reduced)
            SpecText(when {
                    createMode && firstPin == null ->
                        "Choose a 4-digit PIN"
                    createMode -> "Enter the PIN again"
                    else -> "Enter your 4-digit PIN"
                }, c.s, 18.5f,
                color = Color.White.copy(alpha = 0.52f),
                textAlign = androidx.compose.ui.text.style
                    .TextAlign.Center,
                modifier = Modifier.offset(y = c.d(330f))
                    .fillMaxWidth()
                    .graphicsLayer {
                        alpha = promptIn * (1f - unlockT.value)
                    })
            // Status line top 660 -> panel y 372.
            AnimatedVisibility(visible = statusText.isNotEmpty(),
                enter = fadeIn(tween(200, easing = SpecEOut)),
                exit = fadeOut(tween(160, easing = SpecEStd)),
                modifier = Modifier.offset(y = c.d(430f))
                    .fillMaxWidth()) {
                SpecText(statusText, c.s, 15.5f, color = SpecError,
                    textAlign = androidx.compose.ui.text.style
                        .TextAlign.Center,
                    modifier = Modifier.fillMaxWidth())
            }
            // Dots: four 16 circles, gap 40, top 578 -> y 290.
            Row(horizontalArrangement =
                    Arrangement.spacedBy(c.d(44f)),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.offset(
                        x = c.d(230f), y = c.d(386f))
                    .graphicsLayer {
                        translationX = shakeX.value
                        alpha = 1f - unlockT.value
                    }) {
                repeat(PIN_LENGTH) { i ->
                    val dotIn = specProgress(340 + i * 40, 200,
                        SpecEOut, reduced)
                    // PC18: empty right-to-left with stagger.
                    val rejecting = reject.value < 1f &&
                        reject.value * 160f < (3 - i) * 30f + 40f
                    val filled = (i < pin.length && !rejecting) ||
                        success
                    val pop by animateFloatAsState(
                        targetValue = if (filled && !success)
                            1.18f else 1f,
                        animationSpec = tween(90,
                            easing = SpecEOut),
                        label = "dotPop")
                    val dotColor by androidx.compose.animation
                        .animateColorAsState(
                            targetValue = when {
                                flash -> SpecError
                                success -> Color.White
                                filled -> SpecAccent
                                else -> Color.Transparent
                            },
                            animationSpec = tween(120,
                                easing = SpecEStd),
                            label = "dotColor")
                    Box(Modifier.size(c.d(22f))
                        .graphicsLayer {
                            alpha = dotIn
                            val sc = (if (reduced) 1f else
                                0.8f + 0.2f * dotIn) *
                                if (reduced) 1f else pop
                            scaleX = sc; scaleY = sc
                        }
                        .clip(androidx.compose.foundation.shape
                            .CircleShape)
                        .background(dotColor)
                        .border(1.dp,
                            if (flash) SpecError
                            else SpecAccent.copy(alpha = 0.55f),
                            androidx.compose.foundation.shape
                                .CircleShape))
                }
            }
            // Keypad: keys 140, pitch 148 (code53 #8, was
            // 162: last row crowded Cancel against the
            // panel edge). Rows y 500/648/796/944, bottom
            // 1084; x centred: (680-484)/2 = 98.
            val rows = listOf(listOf("1", "2", "3"),
                listOf("4", "5", "6"), listOf("7", "8", "9"),
                listOf("", "0", "⌫"))
            rows.forEachIndexed { r, row ->
                val rowIn = specProgress(380 + r * 18, 300,
                    SpecEOut, reduced)
                Row(horizontalArrangement =
                        Arrangement.spacedBy(c.d(28f)),
                    modifier = Modifier
                        .offset(x = c.d(126f),
                            y = c.d(486f + r * 140f))
                        .graphicsLayer {
                            alpha = rowIn * (1f - unlockT.value) *
                                (if (locked) 0.35f else keysDim)
                        }) {
                    row.forEach { d ->
                        if (d.isEmpty()) {
                            Spacer(Modifier.size(c.d(124f)))
                        } else key(d) {
                            val interaction = remember {
                                MutableInteractionSource() }
                            val pressed by interaction
                                .collectIsPressedAsState()
                            val keyScale by animateFloatAsState(
                                targetValue = if (pressed &&
                                    !reduced) 0.96f else 1f,
                                animationSpec = tween(
                                    if (pressed) 90 else 180,
                                    easing = if (pressed)
                                        SpecEStd else SpecEOut),
                                label = "pinKeyScale")
                            Box(Modifier.size(c.d(124f))
                                .graphicsLayer {
                                    val sc = keyScale *
                                        (if (reduced) 1f else
                                            0.92f + 0.08f * rowIn)
                                    scaleX = sc; scaleY = sc
                                }
                                .clip(androidx.compose.foundation
                                    .shape.CircleShape)
                                .background(if (pressed)
                                    SpecAccent.copy(alpha = 0.12f)
                                    else Color.Transparent)
                                .border(1.dp, SpecAccent.copy(
                                    alpha = if (pressed) 0.55f
                                        else 0.22f),
                                    androidx.compose.foundation
                                        .shape.CircleShape)
                                .then(if (d == "⌫")
                                    Modifier.pointerInput(Unit) {
                                        detectTapGestures(
                                            onPress = {
                                                press(d)
                                                // Hold-repeat:
                                                // 400ms, then 90ms.
                                                val job = scope.launch {
                                                    kotlinx.coroutines
                                                        .delay(400)
                                                    while (true) {
                                                        press(d)
                                                        kotlinx
                                                            .coroutines
                                                            .delay(90)
                                                    }
                                                }
                                                tryAwaitRelease()
                                                job.cancel()
                                            })
                                    } else Modifier.clickable(
                                        interactionSource =
                                            interaction,
                                        indication = null,
                                        enabled = inputReady &&
                                            !busy && !success &&
                                            !locked) { press(d) }),
                                contentAlignment =
                                    Alignment.Center) {
                                if (d == "⌫") Icon(
                                    Icons.Outlined.Backspace,
                                    "Delete digit",
                                    tint = Color.White
                                        .copy(alpha = 0.62f),
                                    modifier = Modifier
                                        .size(c.d(36f)))
                                else SpecText(d, c.s, 40f,
                                    trackingEm = 0.02f,
                                    color = if (pressed)
                                        Color.White else Color.White
                                        .copy(alpha = 0.86f))
                            }
                        }
                    }
                }
            }
            // Cancel centred (x 180 + w 320 => centre 340 =
            // panel centre), hit 320x88, clear of both the
            // keypad (bottom 1084) and the panel edge
            // (1230) — code53 #8.
            val cancelIn = specProgress(460, 200, SpecEOut,
                reduced)
            Box(Modifier.offset(x = c.d(180f), y = c.d(1058f))
                .size(c.d(320f), c.d(64f))
                .graphicsLayer {
                    alpha = cancelIn * (1f - unlockT.value)
                }
                .clickable(
                    interactionSource = remember {
                        MutableInteractionSource() },
                    indication = null,
                    enabled = !success && !exiting) { close() },
                contentAlignment = Alignment.Center) {
                SpecText("Cancel", c.s, 22f, FontWeight.Medium,
                    color = SpecAccent.copy(alpha = 0.80f))
            }
        }
    }
}

/** Profile PIN sheet as a dialog (drawer / settings entry).
 *  Same sheet as the picker, over the spec backdrop with the
 *  privacy pill undimmed. No window animation: the platform
 *  Dialog fade ghosted the sheet over Home after unlock —
 *  dismissal is an instant swap (existing fix, kept). */
@Composable
fun ProfilePinDialog(profile: LocalProfile, onDismiss: () -> Unit,
                     onSuccess: () -> Unit) {
    val avatar = remember(profile.id) {
        Avatar.load(Profile.avatarFileFor(profile.id)) }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = {}, // spec 21: no scrim dismiss
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false)) {
        val dialogWindow = (androidx.compose.ui.platform
            .LocalView.current.parent as?
            androidx.compose.ui.window.DialogWindowProvider)?.window
        SideEffect { dialogWindow?.setWindowAnimations(0) }
        BoxWithConstraints(Modifier.fillMaxSize()
            .background(Color(0xFF070709))) {
            val c = specCanvas(maxWidth, maxHeight)
            SpecBackdrop(c.s, c.ox, c.oy, 1f)
            PinSheet(c, profile.name,
                if (Profile.isAdmin(profile)) "ADMIN" else null,
                avatar, profile.id, createMode = false,
                verify = { Profile.checkPin(profile, it) },
                onCreatePin = {},
                onDismiss = onDismiss, onSuccess = onSuccess)
            SpecPrivacyPill(c, 1f, 0f,
                "Profiles & PINs stay on this phone")
        }
    }
}

/** Who's watching? — the approved entry screen.
 *
 *  A real clip plays full bleed with the SEB / PLAYER wordmark and a
 *  thin progress line, then the profiles arrive as cards over the same
 *  clip, with the home screen settings behind the gear. Profile rules
 *  are unchanged: max 3 profiles, 4-digit PIN, guest limits, Admin PIN
 *  required. */
@Composable
fun WhoWatchingScreen(onPicked: () -> Unit) {
    val reduced = specReducedMotion()
    val motion = rememberSebMotion(!reduced)
    val scope = rememberCoroutineScope()
    var pinFor by remember { mutableStateOf<LocalProfile?>(null) }
    var registering by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    // Profile.profiles is a plain list, not Compose state: bump this
    // after a profile is created or a guest is added, so the cards
    // rebuild (the deck used the same trick).
    var tick by remember { mutableIntStateOf(0) }
    val guestTile = Profile.profiles.none { it.guest } &&
        Profile.canAddProfile

    val cards = remember(tick, guestTile) {
        buildList {
            Profile.profiles.forEach { prof ->
                add(SebEntryCard(
                    key = prof.id,
                    name = prof.name,
                    subtitle = when {
                        Profile.isAdmin(prof) ->
                            Settings.tr("ADMIN", "أدمن")
                        prof.guest -> Settings.tr("GUEST", "ضيف")
                        else -> Settings.tr("STANDARD", "عادي")
                    },
                    coverArgb = prof.coverArgb,
                    avatar = Avatar.load(Profile.avatarFileFor(prof.id))
                        ?.asImageBitmap(),
                    locked = prof.hasPin,
                ))
            }
            if (guestTile) add(SebEntryCard(
                key = "guest",
                name = Settings.tr("Guest", "ضيف"),
                subtitle = Settings.tr("Limited access", "صلاحيات محدودة"),
                coverArgb = 0xFF7F8CA8.toInt(),
            ))
        }
    }

    fun open(card: SebEntryCard) {
        if (leaving || pinFor != null || registering) return
        if (card.key == "guest") {
            leaving = true
            scope.launch {
                if (!reduced) kotlinx.coroutines.delay(320)
                val g = Profile.addGuest()
                if (g != null) {
                    Profile.switchTo(g.id)
                    onPicked()
                } else {
                    leaving = false
                    tick++
                }
            }
            return
        }
        val prof = Profile.profiles.firstOrNull { it.id == card.key }
            ?: return
        if (prof.hasPin) {
            pinFor = prof
            return
        }
        leaving = true
        scope.launch {
            if (!reduced) kotlinx.coroutines.delay(320)
            Profile.switchTo(prof.id)
            onPicked()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()
        .background(Color(0xFF050607))) {
        val c = specCanvas(maxWidth, maxHeight)
        SebEntryScreen(
            cards = cards,
            motion = motion,
            leaving = leaving,
            onOpen = { open(it) },
            onAdd = {
                if (!leaving && pinFor == null &&
                    Profile.canAddProfile) registering = true
            },
            showAdd = Profile.canAddProfile,
        )
        // PIN sheet over the entry screen (flow unchanged): the screen
        // stays mounted behind it.
        pinFor?.let { prof ->
            val avatar = remember(prof.id) {
                Avatar.load(Profile.avatarFileFor(prof.id)) }
            PinSheet(c, prof.name,
                if (Profile.isAdmin(prof)) Settings.tr("ADMIN", "أدمن") else null,
                avatar, prof.id, createMode = false,
                verify = { Profile.checkPin(prof, it) },
                onCreatePin = {},
                onDismiss = { pinFor = null },
                onSuccess = {
                    Profile.switchTo(prof.id)
                    onPicked()
                    pinFor = null
                })
        }
        // Registration over the entry screen (flow unchanged).
        if (registering) {
            RegistrationScreen(c,
                onBack = { registering = false },
                onCreated = {
                    registering = false
                    tick++
                })
        }
    }
}

/** Registration — creating a profile (old spec 14 + 16; the
 *  picker/PIN PDF does not cover it). One screen: avatar, name
 *  (1-24, unique case-insensitively, validated on blur and
 *  after 400ms idle duplicate check), role, optional PIN
 *  (required for Admin), one primary action. Role has no
 *  stored field in the profile model, so it maps to access:
 *  Admin = full access, Standard = the existing creation
 *  permissions (denied areas while an admin PIN exists). */
@Composable
private fun RegistrationScreen(c: SpecCanvas,
    onBack: () -> Unit, onCreated: (LocalProfile) -> Unit) {
    val s = c.s
    val reduced = specReducedMotion()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = androidx.compose.ui.platform
        .LocalSoftwareKeyboardController.current
    var name by remember { mutableStateOf("") }
    var focused by remember { mutableStateOf(false) }
    var touched by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var showCheck by remember { mutableStateOf(false) }
    var roleAdmin by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf<String?>(null) }
    var pinSheet by remember { mutableStateOf(false) }
    var photoUri by remember {
        mutableStateOf<android.net.Uri?>(null) }
    var photoBmp by remember { mutableStateOf<Bitmap?>(null) }
    var saving by remember { mutableStateOf(false) }
    val shakeX = remember {
        androidx.compose.animation.core.Animatable(0f) }
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            photoUri = uri
            scope.launch {
                photoBmp = withContext(Dispatchers.IO) {
                    runCatching {
                        val bounds = android.graphics
                            .BitmapFactory.Options().apply {
                                inJustDecodeBounds = true }
                        ctx.contentResolver.openInputStream(uri)
                            ?.use { android.graphics.BitmapFactory
                                .decodeStream(it, null, bounds) }
                        var sample = 1
                        while (bounds.outWidth / sample > 512 ||
                            bounds.outHeight / sample > 512)
                            sample *= 2
                        ctx.contentResolver.openInputStream(uri)
                            ?.use { android.graphics.BitmapFactory
                                .decodeStream(it, null,
                                    android.graphics.BitmapFactory
                                        .Options().apply {
                                            inSampleSize = sample }) }
                    }.getOrNull()
                }
            }
        }
    }
    fun validate(report: Boolean): Boolean {
        val trimmed = name.trim()
        val msg = when {
            trimmed.isEmpty() -> Settings.tr(
                "Give the profile a name.", "ادّي البروفايل اسم.")
            trimmed.length > 24 -> Settings.tr(
                "24 characters at most.", "24 حرف بالكتير.")
            Profile.profiles.any {
                it.name.equals(trimmed, ignoreCase = true) } ->
                Settings.tr("That name is already used.",
                    "الاسم ده مستخدم قبل كده.")
            else -> ""
        }
        if (report) {
            val wasError = error.isNotEmpty()
            error = msg
            if (msg.isNotEmpty() && !wasError && !reduced) {
                scope.launch {
                    // FL2 shake, once per failed validation.
                    for ((target, ms) in listOf(-6f to 65,
                        5f to 65, -3f to 65, 0f to 65))
                        shakeX.animateTo(target * s,
                            tween(ms, easing = SpecEStd))
                }
            }
            if (msg.isEmpty() && trimmed.isNotEmpty()) {
                showCheck = true
                scope.launch {
                    kotlinx.coroutines.delay(1200)
                    showCheck = false
                }
            }
        }
        return msg.isEmpty()
    }
    // Duplicate check after 400ms idle, only if filled+changed.
    var lastChecked by remember { mutableStateOf("") }
    LaunchedEffect(name) {
        if (name.isBlank() || name == lastChecked)
            return@LaunchedEffect
        kotlinx.coroutines.delay(400)
        if (touched) validate(report = true)
        lastChecked = name
    }
    val nameValid = name.trim().let {
        it.isNotEmpty() && it.length <= 24 &&
            Profile.profiles.none { p ->
                p.name.equals(it, ignoreCase = true) } }
    val formValid = nameValid && (!roleAdmin || pin != null) &&
        Profile.canAddProfile
    val imeVisible = WindowInsets.ime
        .getBottom(androidx.compose.ui.platform
            .LocalDensity.current) > 0
    val kbT by animateFloatAsState(
        targetValue = if (imeVisible) 1f else 0f,
        animationSpec = tween(if (reduced) 0 else 260,
            easing = SpecEOut), label = "kbLift")
    fun create() {
        if (!formValid || saving) return
        saving = true
        keyboard?.hide()
        scope.launch {
            // RG8 submit beat, then create for real.
            if (!reduced) kotlinx.coroutines.delay(420)
            val prof = LocalProfile(
                "p" + System.currentTimeMillis(),
                name.trim(), 0xFF232027.toInt(),
                denied = if (roleAdmin) emptySet()
                    else Profile.creationDenied())
            val added = Profile.add(prof)
            if (!added) {
                saving = false
                error = Profile.limitMessage()
                return@launch
            }
            pin?.let { Profile.setPin(prof, it) }
            photoUri?.let { uri ->
                // The result used to be thrown away: a photo that
                // failed to save still created the profile, and the
                // user was told nothing (2026-12-15). Stay on this
                // step and say why instead.
                val why = withContext(Dispatchers.IO) {
                    Avatar.saveFromUriReason(ctx, uri,
                        Profile.avatarFileFor(prof.id))
                }
                if (why != null) {
                    saving = false
                    error = why
                    return@launch
                }
            }
            onCreated(prof)
        }
    }
    Box(Modifier.sebFullBleed().fillMaxSize()
        .background(Color(0xFF0A0A0E))) {
        SpecBackdrop(s, c.ox, c.oy, 1f)
        Column(Modifier.fillMaxSize()
            .safeDrawingPadding()
            .imePadding()
            .verticalScroll(androidx.compose.foundation
                .rememberScrollState())
            .padding(horizontal = 24.dp)
            .graphicsLayer {
                alpha = if (saving) 0.45f else 1f
            }) {
            Spacer(Modifier.height(18.dp))
            // Back chevron 24, hit 48 (14.2).
            Box(Modifier.size(c.d(48f))
                .clickable(
                    interactionSource = remember {
                        MutableInteractionSource() },
                    indication = null,
                    enabled = !saving) { onBack() },
                contentAlignment = Alignment.CenterStart) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack,
                    "Back",
                    tint = Color.White.copy(alpha = 0.60f),
                    modifier = Modifier.size(c.d(24f)))
            }
            // Title 40/600 (shrinks to 24 with keyboard, 14.4).
            val titleIn = specProgress(0, 420, SpecEOut, reduced)
            SpecText(Settings.tr("New profile", "بروفايل جديد"), s,
                64f - 20f * kbT, FontWeight.SemiBold,
                trackingEm = -0.038f,
                modifier = Modifier.graphicsLayer {
                    alpha = titleIn
                    translationY = if (reduced) 0f else
                        (1f - titleIn) * 10f * s
                })
            if (kbT < 0.5f) {
                Spacer(Modifier.height(c.d(10f)))
                SpecText(Settings.tr("Name it, pick a face, choose what it can do",
                    "سمّيه، اختار صورة، وحدّد يقدر يعمل إيه"),
                    s, 23f, lineHeight = 1.45f,
                    color = Color.White.copy(alpha = 0.44f),
                    maxLines = 2)
            }
            Spacer(Modifier.height(c.d(28f)))
            // Avatar 132 circle, dashed empty / ring filled.
            val avatarIn = specProgress(100, 460, SpecEOut,
                reduced)
            Column(horizontalAlignment =
                    Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
                    .graphicsLayer {
                        alpha = avatarIn
                        val sc = (if (reduced) 1f else
                            0.94f + 0.06f * avatarIn) *
                            (1f - 0.14f * kbT)
                        scaleX = sc; scaleY = sc
                        translationY = -40f * s * kbT
                    }) {
                Box(Modifier.size(c.d(236f))
                    .clip(androidx.compose.foundation.shape
                        .CircleShape)
                    .background(Color(0xFF101015))
                    .border(1.dp,
                        if (photoBmp != null)
                            SpecAccent.copy(alpha = 0.45f)
                        else Color.White.copy(alpha = 0.18f),
                        androidx.compose.foundation.shape
                            .CircleShape)
                    .clickable(enabled = !saving) {
                        picker.launch("image/*") },
                    contentAlignment = Alignment.Center) {
                    if (photoBmp != null) Image(
                        photoBmp!!.asImageBitmap(), "Profile photo",
                        Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        alignment = androidx.compose.ui
                            .BiasAlignment(0f, -0.4f))
                    else Icon(Icons.Outlined.Add,
                        Settings.tr("Add photo", "ضيف صورة"),
                        tint = Color.White.copy(alpha = 0.40f),
                        modifier = Modifier.size(c.d(52f)))
                    if (photoBmp != null) Box(
                        Modifier.align(Alignment.BottomEnd)
                            .size(c.d(44f))
                            .clip(androidx.compose.foundation
                                .shape.CircleShape)
                            .background(Color(0x9E0A0A0C))
                            .border(1.dp, Color.White
                                .copy(alpha = 0.20f),
                                androidx.compose.foundation
                                    .shape.CircleShape),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.PhotoCamera, null,
                            tint = SpecAccent,
                            modifier = Modifier.size(c.d(14f)))
                    }
                }
                Spacer(Modifier.height(c.d(14f)))
                SpecText(if (photoBmp != null)
                        Settings.tr("Change photo", "غيّر الصورة")
                    else Settings.tr("Add photo", "ضيف صورة"), s, 19f,
                    color = Color.White.copy(alpha = 0.44f),
                    modifier = Modifier.graphicsLayer {
                        alpha = 1f - kbT })
            }
            Spacer(Modifier.height(c.d(30f)))
            // Name field (14.2/14.3/16): floating micro label,
            // rule, amber underline growing with the word,
            // counter, inline error under the rule.
            val labelLift by animateFloatAsState(
                targetValue = if (focused || name.isNotEmpty())
                    1f else 0f,
                animationSpec = tween(if (reduced) 0 else 200,
                    easing = SpecEOut), label = "labelLift")
            Box(Modifier.fillMaxWidth().height(c.d(108f))
                .graphicsLayer { translationX = shakeX.value }) {
                SpecText(Settings.tr("NAME", "الاسم"), s, 16f, FontWeight.Medium,
                    trackingEm = 0.2f,
                    color = when {
                        error.isNotEmpty() ->
                            SpecError.copy(alpha = 0.70f)
                        focused -> Color.White.copy(alpha = 0.44f)
                        else -> Color.White.copy(alpha = 0.32f)
                    },
                    modifier = Modifier.offset(y =
                        c.d(36f - 36f * labelLift)))
                androidx.compose.foundation.text.BasicTextField(
                    value = name,
                    onValueChange = {
                        if (it.length <= 32) {
                            name = it
                            if (error.isNotEmpty() &&
                                it.trim().isNotEmpty())
                                validate(report = true)
                        }
                    },
                    singleLine = true,
                    enabled = !saving,
                    textStyle = TextStyle(
                        fontFamily = SpecInter,
                        fontSize = maxOf(17f, 27f * s).sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White),
                    cursorBrush = androidx.compose.ui.graphics
                        .SolidColor(
                            if (error.isNotEmpty()) SpecError
                            else SpecAccent),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            imeAction = androidx.compose.ui.text
                                .input.ImeAction.Done),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                            onDone = {
                                keyboard?.hide()
                                touched = true
                                validate(report = true)
                            }),
                    modifier = Modifier.fillMaxWidth()
                        .offset(y = c.d(34f))
                        .height(c.d(44f))
                        .onFocusChanged {
                            if (focused && !it.isFocused) {
                                touched = true
                                validate(report = true)
                            }
                            focused = it.isFocused
                        })
                // Rule + typing underline (16.2).
                Box(Modifier.fillMaxWidth()
                    .offset(y = c.d(82f)).height(1.dp)
                    .background(when {
                        error.isNotEmpty() ->
                            SpecError.copy(alpha = 0.65f)
                        focused -> SpecAccent
                        else -> Color.White.copy(alpha = 0.14f)
                    }))
                Box(Modifier.fillMaxWidth()
                    .offset(y = c.d(82f)).height(1.dp)
                    .graphicsLayer {
                        scaleX = (name.length / 24f)
                            .coerceIn(0f, 1f)
                        transformOrigin = androidx.compose.ui
                            .graphics.TransformOrigin(0f, 0.5f)
                    }
                    .background(if (error.isNotEmpty())
                        SpecError else SpecAccent))
                if (focused || name.isNotEmpty()) {
                    SpecText("${name.trim().length}/24", s, 14f,
                        FontWeight.Medium,
                        color = Color.White.copy(alpha =
                            if (focused) 0.32f else 0.24f),
                        modifier = Modifier.align(
                            Alignment.TopEnd)
                            .offset(y = c.d(90f)))
                }
                if (showCheck && error.isEmpty()) {
                    Icon(Icons.Outlined.Check, null,
                        tint = SpecAccent,
                        modifier = Modifier.align(
                            Alignment.TopEnd)
                            .offset(y = c.d(48f))
                            .size(c.d(20f)))
                }
            }
            // Error row (16.4): 8 below rule, glyph + 12.5.
            AnimatedVisibility(visible = error.isNotEmpty(),
                enter = fadeIn(tween(220, easing = SpecEOut)),
                exit = fadeOut(tween(140, easing = SpecEStd))) {
                Row(verticalAlignment =
                        Alignment.CenterVertically,
                    modifier = Modifier.padding(top = c.d(8f))
                        .semantics {
                            liveRegion = androidx.compose.ui
                                .semantics.LiveRegionMode.Polite
                        }) {
                    Icon(Icons.Outlined.ErrorOutline, null,
                        tint = SpecError,
                        modifier = Modifier.size(c.d(12f)))
                    Spacer(Modifier.width(c.d(6f)))
                    SpecText(error, s, 17f, color = SpecError)
                }
            }
            Spacer(Modifier.height(c.d(30f)))
            // Role (14.2): micro label + two 308x56 options.
            SpecText(Settings.tr("ROLE", "الدور"), s, 16f, FontWeight.Medium,
                trackingEm = 0.2f,
                color = Color.White.copy(alpha = 0.32f))
            Spacer(Modifier.height(c.d(12f)))
            Row(horizontalArrangement =
                    Arrangement.spacedBy(c.d(16f)),
                modifier = Modifier.fillMaxWidth()) {
                listOf(true to Settings.tr("Admin", "أدمن"),
                    false to Settings.tr("Standard", "عادي"))
                    .forEach { (isAdmin, label) ->
                        val selected = roleAdmin == isAdmin
                        val selT by animateFloatAsState(
                            targetValue = if (selected) 1f else 0f,
                            animationSpec = tween(200,
                                easing = SpecEOut),
                            label = "roleSel")
                        Box(Modifier.weight(1f).height(c.d(100f))
                            .clip(RoundedCornerShape(c.d(20f * Settings.shapeFactor)))
                            .background(
                                androidx.compose.ui.graphics.lerp(
                                    Color(0xFF101015),
                                    SpecAccent.copy(alpha = 0.07f),
                                    selT))
                            .border(1.dp, SpecAccent.copy(
                                alpha = 0.11f + 0.41f * selT),
                                RoundedCornerShape(c.d(20f * Settings.shapeFactor)))
                            .clickable(enabled = !saving) {
                                roleAdmin = isAdmin },
                            contentAlignment = Alignment.Center) {
                            SpecText(label, s, 23f,
                                FontWeight.Medium,
                                color = androidx.compose.ui
                                    .graphics.lerp(
                                        Color.White
                                            .copy(alpha = 0.60f),
                                        Color.White, selT))
                        }
                    }
            }
            Spacer(Modifier.height(c.d(12f)))
            SpecText(Settings.tr("Admins can add profiles and change PINs",
                "الأدمن يقدر يضيف بروفايلات ويغيّر الأرقام السرية"),
                s, 18f,
                color = Color.White.copy(alpha = 0.40f))
            Spacer(Modifier.height(c.d(24f)))
            // PIN row 640x64 r16 (14.2).
            Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
                    .height(c.d(104f))
                    .clip(RoundedCornerShape(c.d(20f * Settings.shapeFactor)))
                    .background(Card)
                    .border(1.dp,
                        SpecAccent.copy(alpha = 0.11f),
                        RoundedCornerShape(c.d(20f * Settings.shapeFactor)))
                    .clickable(enabled = !saving) {
                        pinSheet = true }
                    .padding(horizontal = c.d(22f))) {
                SpecText(Settings.tr("PIN", "الرقم السري"), s, 23f, FontWeight.Medium,
                    modifier = Modifier.weight(1f))
                if (pin != null) {
                    Box(Modifier.size(c.d(6f))
                        .clip(androidx.compose.foundation.shape
                            .CircleShape)
                        .background(SpecAccent))
                    Spacer(Modifier.width(c.d(10f)))
                }
                SpecText(when {
                        pin != null -> Settings.tr("Set", "اتعيّن")
                        roleAdmin -> Settings.tr("Required for Admin", "لازم للأدمن")
                        else -> Settings.tr("Not set", "مش متعيّن")
                    }, s, 19f,
                    color = if (roleAdmin && pin == null)
                        SpecError
                    else Color.White.copy(alpha = 0.34f))
                Spacer(Modifier.width(c.d(10f)))
                Icon(Icons.Outlined.ChevronRight, null,
                    tint = Color.White.copy(alpha = 0.30f),
                    modifier = Modifier.size(c.d(14f)))
            }
            Spacer(Modifier.height(c.d(36f)))
            // Primary 640x60 r18 (14.2).
            val press = remember { MutableInteractionSource() }
            val pressed by press.collectIsPressedAsState()
            Box(Modifier.fillMaxWidth().height(c.d(100f))
                .graphicsLayer {
                    val sc = if (pressed && !reduced)
                        0.985f else 1f
                    scaleX = sc; scaleY = sc
                }
                .clip(RoundedCornerShape(c.d(22f * Settings.shapeFactor)))
                .background(when {
                    !formValid ->
                        SpecAccent.copy(alpha = 0.16f)
                    // Pressed = the user's accent, darkened — not a
                    // hardcoded amber that ignores the accent pick.
                    pressed -> androidx.compose.ui.graphics.lerp(
                        SpecAccent, Color.Black, 0.18f)
                    else -> SpecAccent
                })
                .clickable(interactionSource = press,
                    indication = null,
                    enabled = formValid && !saving) { create() },
                contentAlignment = Alignment.Center) {
                if (saving) {
                    val spin = rememberInfiniteTransition(
                        label = "saveSpin")
                    val angle by spin.animateFloat(0f, 360f,
                        infiniteRepeatable(tween(900,
                            easing = androidx.compose.animation
                                .core.LinearEasing),
                            RepeatMode.Restart),
                        label = "saveAngle")
                    Canvas(Modifier.size(c.d(20f))) {
                        drawArc(Color(0xFF0A0A0C),
                            startAngle = angle, sweepAngle = 270f,
                            useCenter = false,
                            style = Stroke(width = 2f * s *
                                density))
                    }
                } else {
                    SpecText(Settings.tr("Create profile", "اعمل البروفايل"), s, 23f,
                        FontWeight.SemiBold,
                        color = if (formValid)
                            Color(0xFF0A0A0C)
                        else Color(0xFF0A0A0C)
                            .copy(alpha = 0.55f))
                }
            }
            Spacer(Modifier.height(c.d(16f)))
            SpecText(Settings.tr(
                "${Profile.profiles.size} OF ${Profile.MAX_PROFILES} PROFILES",
                "${Profile.profiles.size} من ${Profile.MAX_PROFILES} بروفايلات"), s, 15f,
                FontWeight.Medium, trackingEm = 0.2f,
                color = Color.White.copy(alpha = 0.32f),
                textAlign = androidx.compose.ui.text.style
                    .TextAlign.Center,
                modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(c.d(40f)))
        }
        // PIN create sheet (14.2: opens PIN screen, create mode).
        if (pinSheet) {
            PinSheet(c, name.trim().ifEmpty { "New profile" },
                if (roleAdmin) "ADMIN" else null,
                photoBmp, lockId = null, createMode = true,
                verify = { true },
                onCreatePin = { pin = it; pinSheet = false },
                onDismiss = { pinSheet = false },
                onSuccess = {})
            SpecPrivacyPill(c, 1f, 0f,
                "Profiles & PINs stay on this phone")
        }
    }
}


@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppDrawer(open: Boolean = false, onClose: () -> Unit, onDownloads: () -> Unit, onVault: () -> Unit, onMusic: () -> Unit = {},
              onServices: () -> Unit, onSettings: () -> Unit, onTutorial: () -> Unit,
              onStorage: () -> Unit = {}, videos: List<VideoItem> = emptyList(),
              onEditProfile: () -> Unit = {}, onFavorites: () -> Unit = {},
              onLists: () -> Unit = {}, onHistory: () -> Unit = {},
              onBackup: () -> Unit = {}, onTerms: () -> Unit = {}, onAbout: () -> Unit = {},
              onBrowser: () -> Unit = {}, onAchievements: () -> Unit = {},
              onArcade: () -> Unit = {}, onProfiles: () -> Unit = {},
              onDiagnostics: () -> Unit = {}) {
    val ctx = LocalContext.current
    var avatarTick by remember { mutableIntStateOf(0) }
    val avatar = remember(Profile.activeId, avatarTick) { Avatar.load(Profile.avatarFile()) }
    val activeDl = remember { TorrentManager.peekActiveCount(ctx) }
    // "Watched" = finished + anything actually played
    // (history), so it never reads 0 after playback that
    // simply hasn't finished a film yet.
    val watched = remember(videos) {
        maxOf(Store.watchedSet(ctx).size,
            Store.history(ctx).map { it.uri }.distinct().size) }
    val favs = remember(videos) { Store.favorites(ctx).size }
    val watchMinutes = remember(videos) {
        Store.allProgress(ctx).values.sumOf { it.posMs } / 60000 }
    val watchLabel = when {
        watchMinutes < 60 -> "${watchMinutes}m"
        watchMinutes % 60 == 0L -> "${watchMinutes / 60}h"
        else -> "${watchMinutes / 60}h ${watchMinutes % 60}m" }
    var pinFor by remember { mutableStateOf<LocalProfile?>(null) }
    pinFor?.let { prof ->
        ProfilePinDialog(prof, onDismiss = { pinFor = null }) {
            Profile.switchTo(prof.id); pinFor = null; avatarTick++
        }
    }
    // Width: at most 304dp and at most 84% of the screen, so
    // on a narrow phone the drawer is a clean modal panel
    // with a real scrim strip beside it — never a sheet
    // swallowing/clipping the Home hero edge-to-edge.
    val drawerWidth = minOf(304,
        (androidx.compose.ui.platform.LocalConfiguration.current
            .screenWidthDp * 0.84f).toInt()).dp
    ModalDrawerSheet(
        drawerContainerColor = Bg,
        drawerShape = RoundedCornerShape(
            topEnd = 24.dp, bottomEnd = 24.dp),
        modifier = Modifier.width(drawerWidth)) {
        // Full-UI update start (2026-12-15): drawer adopts the
        // Music design system Shehab approved — flat charcoal
        // surfaces, hairline borders, accent reserved for
        // selection/play, one tile size, flat rows. The old
        // gradient + gold border on every surface is deleted.
        val drawerSurface = androidx.compose.ui.graphics.lerp(Card, Color.White, 0.045f)
        val drawerSurfaceHigh = androidx.compose.ui.graphics.lerp(Card, Color.White, 0.085f)
        val drawerHairline = Color.White.copy(alpha = 0.08f)
        Column(Modifier.fillMaxHeight()
            // Fully opaque stops (no alpha): nothing behind
            // the drawer may bleed through its surface.
            .background(Brush.verticalGradient(listOf(
                androidx.compose.ui.graphics.lerp(Bg, Amber, 0.035f),
                Bg, androidx.compose.ui.graphics.lerp(Bg, Color.Black, 0.40f))))
            .padding(horizontal = 14.dp, vertical = 16.dp).verticalScroll(
            androidx.compose.foundation.rememberScrollState())) {
            // Premium compact header: gold-ring avatar, level chip,
            // slim inline stats (no big empty boxes).
            // Compact, content-height card only (v2.6.8: the old
            // non-wrapping chip Row overflowed the 304dp drawer at
            // 3 profiles — "+ Profile" was pushed off-card leaving
            // an empty capsule outline and dead space). Chips now
            // wrap, the card hugs its content and animates size.
            Column(Modifier.fillMaxWidth().wrapContentHeight()
                .animateContentSize(tween(Motion.screenMs))
                .clip(RoundedCornerShape(22.dp))
                .background(drawerSurface)
                .border(1.dp, drawerHairline, RoundedCornerShape(22.dp))
                .padding(horizontal = 14.dp, vertical = 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        Box(Modifier.size(56.dp)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .border(2.dp, Amber,
                                androidx.compose.foundation.shape.CircleShape)
                            .background(Amber.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center) {
                            if (avatar != null) Image(avatar.asImageBitmap(), null,
                                Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            else Text(Profile.active.name.take(1).uppercase(),
                                color = Amber, fontSize = 24.sp,
                                fontWeight = FontWeight.SemiBold)
                        }
                        // 48dp touch target, 22dp visual badge
                        // pinned to the same corner.
                        Box(Modifier.align(Alignment.BottomEnd)
                            .size(48.dp)
                            .clickable { onClose(); onEditProfile() },
                            contentAlignment = Alignment.BottomEnd) {
                            Box(Modifier.size(22.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(Amber),
                                contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Edit, "Edit profile",
                                    tint = Color.Black,
                                    modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(Profile.active.name, color = TextMain, fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        val achH = remember(Achievements.tick) {
                            Achievements.snapshot(ctx) }
                        Text("Level ${achH.level} · ${achH.stats.currentStreak}-day streak",
                            color = Amber, fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                    // Vault's ONLY entry: this discreet lock
                    // (v2.6.7 — tile removed, it must stay secret).
                    if (Profile.can("vault")) IconButton(
                        onClick = { onClose(); onVault() },
                        // 48dp touch target; 38dp visual circle.
                        modifier = Modifier.size(48.dp)) {
                        Box(Modifier.size(38.dp)
                            .clip(androidx.compose.foundation.shape.CircleShape)
                            .background(Color.Black.copy(alpha = 0.22f))
                            .border(1.dp, GoldBorder,
                                androidx.compose.foundation.shape.CircleShape),
                            contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.Lock, "Locked area",
                                tint = TextMuted,
                                modifier = Modifier.size(20.dp))
                        }
                    }
                }
                // Local profile switcher (no account): tap to switch,
                // + adds a profile (max 3 — Profile.add enforces).
                // FlowRow wraps to a second line instead of pushing
                // chips off the card; long names ellipsize in-chip.
                Spacer(Modifier.height(10.dp))
                FlowRow(Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Profile.profiles.forEach { prof ->
                        val active = prof.id == Profile.activeId
                        Row(verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .widthIn(min = 48.dp, max = 168.dp)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(50))
                                .background(if (active) Amber
                                    else Color.Black.copy(alpha = 0.3f))
                                .border(1.dp, GoldBorder, RoundedCornerShape(50))
                                .clickable {
                                    if (prof.hasPin &&
                                        prof.id != Profile.activeId)
                                        pinFor = prof
                                    else {
                                        Profile.switchTo(prof.id)
                                        avatarTick++
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp)) {
                            Text(prof.name,
                                color = if (active) Color.Black else TextMain,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false))
                            if (prof.hasPin) {
                                Spacer(Modifier.width(5.dp))
                                Icon(Icons.Outlined.Lock, null,
                                    tint = if (active) Color.Black else TextMuted,
                                    modifier = Modifier.size(12.dp))
                            }
                        }
                    }
                    // "+ Profile" only until the 3-profile cap.
                    if (Profile.canAddProfile) {
                        Text(Settings.tr("+ Profile", "+ حساب"),
                            color = Amber, fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = 1,
                            modifier = Modifier
                                .widthIn(min = 48.dp)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(50))
                                .border(1.dp, GoldBorder, RoundedCornerShape(50))
                                .clickable {
                                    val prof = LocalProfile(
                                        "p" + System.currentTimeMillis(),
                                        Profile.nextProfileName(),
                                        0xFF232027.toInt(),
                                        denied = Profile.creationDenied())
                                    if (Profile.add(prof)) {
                                        Profile.switchTo(prof.id)
                                        avatarTick++
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                                .wrapContentHeight(
                                    Alignment.CenterVertically))
                    }
                }
                if (!Profile.canAddProfile) {
                    Spacer(Modifier.height(6.dp))
                    Text(Profile.limitMessage(), color = TextMuted,
                        fontSize = 12.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
                // v2.6.8 obvious entry to the dedicated page —
                // PIN/password lives there (Shehab couldn't find
                // it). One slim row in the profile card; Vault
                // lock-only entry above is unchanged.
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Amber.copy(alpha = 0.16f))
                        .border(1.dp, Amber.copy(alpha = 0.65f),
                            RoundedCornerShape(14.dp))
                        .clickable { onClose(); onProfiles() }
                        .padding(horizontal = 12.dp,
                            vertical = 10.dp)) {
                    Icon(Icons.Outlined.People, null, tint = Amber,
                        modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Profiles & users", color = TextMain,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Text("Set PIN · permissions · who's watching",
                            color = TextMuted, fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                    Icon(Icons.Outlined.ChevronRight, null,
                        tint = Amber, modifier = Modifier.size(18.dp))
                }
                // Stats directly under the chips, on their own
                // slim inset surface — never pushed to the bottom.
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(drawerSurfaceHigh)
                    .border(1.dp, drawerHairline,
                        RoundedCornerShape(14.dp))
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    listOf("$watched" to "Watched", "${videos.size}" to "Videos",
                        watchLabel to "Watch time").forEach { (v, l) ->
                        Column(Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(v, color = TextMain, fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            Text(l, color = TextMuted, fontSize = 12.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            var rowIndex = 0
            @Composable
            fun EnterBox(idx: Int, content: @Composable () -> Unit) {
                val enter = remember { androidx.compose.animation.core
                    .Animatable(0f) }
                LaunchedEffect(open) {
                    if (open && Settings.animations) {
                        enter.snapTo(0f)
                        kotlinx.coroutines.delay((idx * 24L).coerceAtMost(240L))
                        enter.animateTo(1f, tween(Motion.screenMs,
                            easing = androidx.compose.animation.core
                                .FastOutSlowInEasing))
                    } else enter.snapTo(1f)
                }
                Box(Modifier.graphicsLayer {
                    alpha = 0.88f + 0.12f * enter.value
                    translationX = if (Motion.fadeOnly) 0f
                        else (1f - enter.value) * 14.dp.toPx()
                }) { content() }
            }
            // Compact shortcut tile (v2.6.6 drawer: items felt too
            // big/uncomfortable — grid tiles + slim rows instead).
            @Composable
            fun Tile(icon: androidx.compose.ui.graphics.vector.ImageVector,
                     label: String, badge: Int = 0, action: () -> Unit) {
                val idx = rowIndex++
                EnterBox(idx) {
                    Box(Modifier.fillMaxWidth().height(78.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(drawerSurface)
                        .border(1.dp, drawerHairline, RoundedCornerShape(18.dp))
                        .clickable { onClose(); action() }
                        .padding(horizontal = 10.dp, vertical = 10.dp)) {
                        Column {
                            Box(Modifier.size(34.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(drawerSurfaceHigh),
                                contentAlignment = Alignment.Center) {
                                Icon(icon, label, tint = Amber,
                                    modifier = Modifier.size(19.dp))
                            }
                            Spacer(Modifier.height(7.dp))
                            Text(label, color = TextMain, fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis)
                        }
                        if (badge > 0) Badge(containerColor = Amber,
                            contentColor = Color.Black,
                            modifier = Modifier.align(Alignment.TopEnd)) {
                            Text("$badge") }
                    }
                }
            }
            @Composable
            fun RowItem(icon: androidx.compose.ui.graphics.vector.ImageVector,
                        label: String, sub: String = "", badge: Int = 0,
                        action: () -> Unit) {
                val idx = rowIndex++
                EnterBox(idx) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onClose(); action() }
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(36.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(drawerSurface),
                            contentAlignment = Alignment.Center) {
                            Icon(icon, label, tint = Amber,
                                modifier = Modifier.size(19.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(label, color = TextMain, fontSize = 15.sp,
                            fontWeight = FontWeight.Medium, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f))
                        if (sub.isNotBlank()) Text(sub, color = TextMuted,
                            fontSize = 12.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        if (badge > 0) {
                            Spacer(Modifier.width(6.dp))
                            Badge(containerColor = Amber,
                                contentColor = Color.Black) { Text("$badge") }
                        } else Icon(Icons.Outlined.ChevronRight, null,
                            tint = TextMuted.copy(alpha = 0.6f),
                            modifier = Modifier.size(17.dp))
                    }
                }
            }
            @Composable
            fun Section(t: String) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 8.dp, top = 18.dp, bottom = 8.dp)) {
                    Box(Modifier.size(5.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(Amber))
                    Spacer(Modifier.width(7.dp))
                    Text(t, color = TextMuted, fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.6.sp)
                }
            }
            Section("LIBRARY")
            // Permission-gated tiles; NO Vault tile (secret — lock
            // icon in the profile header is its only entry).
            val tiles = listOfNotNull(
                if (Profile.can("downloads")) Triple(
                    Icons.Outlined.CloudDownload, "Downloads", onDownloads) else null,
                if (Profile.can("music")) Triple(
                    Icons.Outlined.Headphones, "Music", onMusic) else null,
                if (Profile.can("browser")) Triple(
                    Icons.Outlined.Language, "Browser", onBrowser) else null,
                if (Profile.can("services")) Triple(
                    Icons.Outlined.Extension, "Services", onServices) else null,
                if (Profile.can("storage")) Triple(
                    Icons.Outlined.Storage, "Storage", onStorage) else null,
                if (Profile.can("arcade")) Triple(
                    Icons.Outlined.SportsEsports, "Arcade", onArcade) else null)
            tiles.chunked(3).forEach { rowTiles ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    rowTiles.forEach { (icon, label, action) ->
                        Box(Modifier.weight(1f)) {
                            Tile(icon, label,
                                badge = if (label == "Downloads") activeDl else 0) {
                                action() } }
                    }
                    repeat(3 - rowTiles.size) { Spacer(Modifier.weight(1f)) }
                }
                Spacer(Modifier.height(10.dp))
            }
            Section("YOURS")
            val ach = remember(Achievements.tick) { Achievements.snapshot(ctx) }
            RowItem(Icons.Outlined.EmojiEvents, "Achievements",
                "Lv ${ach.level}") { onAchievements() }
            RowItem(Icons.Outlined.FavoriteBorder, "Favorites",
                "$favs") { onFavorites() }
            RowItem(Icons.Outlined.PlaylistPlay, "My lists") { onLists() }
            RowItem(Icons.Outlined.History, "Watch history") { onHistory() }
            if (Profile.can("backup")) RowItem(Icons.Outlined.Backup, "Backup") { onBackup() }
            Section("APP")
            // Simple / Advanced: a presentation filter, saved per
            // profile. Simple hides the keys listed in UiMode;
            // nothing is disabled, only not shown.
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp)
                .clip(RoundedCornerShape(18.dp))
                .clickable {
                    UiMode.setAdvanced(ctx, !UiMode.isAdvanced())
                }.padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(Settings.tr("Advanced controls",
                        "إعدادات متقدمة"), color = TextMain,
                        fontSize = rememberSebSizes().body,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1)
                    Text(if (UiMode.isAdvanced())
                        Settings.tr("Everything is visible",
                            "كل حاجة ظاهرة")
                        else Settings.tr("Only the basics are visible",
                            "الأساسي بس ظاهر"),
                        color = TextMuted,
                        fontSize = rememberSebSizes().caption,
                        maxLines = 2)
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = UiMode.isAdvanced(),
                    onCheckedChange = {
                        UiMode.setAdvanced(ctx, it)
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.Black,
                        checkedTrackColor = Amber,
                        uncheckedThumbColor = TextMuted,
                        uncheckedTrackColor = Card,
                        uncheckedBorderColor = TextMuted))
            }
            if (Profile.can("settings")) RowItem(Icons.Outlined.Settings, "Settings") { onSettings() }
            // Read the store's change counter so finishing a topic
            // updates this row without reopening the app.
            val tutDone = TutorialProgress.version.intValue.let {
                TutorialProgress.doneCount(ctx) }
            RowItem(Icons.Outlined.School,
                Settings.tr("Tutorials", "الشروحات"),
                "$tutDone/${tutorialTopics.size}") { onTutorial() }
            RowItem(Icons.Outlined.Description, "Terms & Privacy") { onTerms() }
            if (UiMode.shows("diagnostics.entry"))
                RowItem(Icons.Outlined.BugReport,
                    "Diagnostics & logs") { onDiagnostics() }
            RowItem(Icons.Outlined.Info, "About & contact") { onAbout() }
            Spacer(Modifier.height(18.dp))
            Text("Offline-first • no account • no server", color = TextMuted, fontSize = 13.sp)
        }
    }
}

/** Coach-mark tour over the real screens: dim + ring hugging the
 * real target bounds + slim curved arrow from the label bubble,
 * which sits adjacent to the target (never a floating chevron over
 * content). Targets register real bounds via coachTarget; computed
 * dp positions are only a fallback. Each step wears its topic's
 * PointerStyle. */
@Composable
fun CoachTour(rootSize: IntSize, onTab: (Tab) -> Unit, onDone: () -> Unit,
              onDrawer: (Boolean) -> Unit = {},
              bounds: Map<String, Rect> = emptyMap()) {
    // Replica-drawer targets register their real bounds here.
    val replicaBounds = remember {
        mutableStateMapOf<String, Rect>() }
    var rootOffset by remember {
        mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var bubbleH by remember { mutableFloatStateOf(0f) }
    // target: 0 menu, 1 download, 2 home tab, 3 media tab, 4 folders tab, 5 vault lock
    data class Step(val tab: Tab, val target: Int, val title: String, val body: String)
    val steps = remember { listOf(
        Step(Tab.Home, 0, "Everything important lives here",
            "Tap ☰ for profile, Downloads, Services and Settings — 🎧 opens Music."),
        Step(Tab.Home, 0, "Profiles & users — set your PIN",
            "☰ menu → Profiles & users: tap Set PIN on your profile and choose a 4-digit PIN. Every time SeB opens, Who's watching asks who you are and locked profiles need their PIN. Maximum 3 profiles; Guest is limited. You can turn the picker off on that same page."),
        Step(Tab.Home, 1, "Downloads",
            "Magnet, .torrent or shared link — sizes in MB, photos too, progress here."),
        Step(Tab.Home, 2, "Home",
            "Your library: Films, Music, Books and Files around Photos — tap a mode to open it."),
        Step(Tab.Media, 3, "Media",
            "Movies, Series and Videos in their own sections, shown only when you have them."),
        Step(Tab.Folders, 4, "Folders",
            "Every video on your device, folder by folder — movies, series, screen recordings, documents."),
        Step(Tab.Home, 6, "Music, rebuilt",
            "Tap 🎧 for local songs with fixed Home/Songs/Audio/Lists segments — no scrolling tabs, Download song from a link, lyrics inside."),
        Step(Tab.Home, 7, "A hidden browser",
            "Tap the globe icon at the top (or Browser in the ☰ menu) to open YouTube and the web inside SeB. On a video page, the gold download button at the bottom-right saves it through Downloads."),
        Step(Tab.Home, 8, "Achievements",
            "In the ☰ menu under Yours: badges, levels, XP and daily streaks for watching, listening, reading and downloads — counted on this phone only."),
        Step(Tab.Home, 0, "Settings & backup",
            "In ☰: Settings is now categories — Appearance (theme, accent, background) has its own page. Backup QR: scan it with a camera and SeB opens and imports by itself."),
        Step(Tab.Home, 2, "SeB Arcade",
            "The little controller at the top of Home opens SeB Arcade — twelve offline games with rising levels and streaks. Your friend when the internet goes down."),
        Step(Tab.Home, 5, "Private, between you and SeB",
            "The small lock opens your Vault: the file itself moves in and disappears from your gallery — one copy. Restore puts it back.")
    ) }
    var showIntro by remember { mutableStateOf(true) }
    var step by remember { mutableIntStateOf(0) }
    val cur = steps[step]
    // Each step wears its topic's pointer style (profiles red,
    // downloads blue, equalizer pink, owl teal, QR gold, discreet
    // lock); the rest cinematic gold / user accent.
    val stepStyle = when (step) {
        1 -> PointerStyle.NETFLIX
        2, 7 -> PointerStyle.DOWNLOADS
        6 -> PointerStyle.EQUALIZER
        8, 10 -> PointerStyle.OWL
        9 -> PointerStyle.QR
        11 -> PointerStyle.LOCK
        else -> PointerStyle.CINEMATIC
    }
    val stepAccent = stepStyle.resolvedAccent()
    val accentAnim by androidx.compose.animation.animateColorAsState(
        stepAccent,
        tween(Motion.ms(400)),
        label = "coachAccent")
    LaunchedEffect(step, showIntro) {
        if (!showIntro) {
            onTab(cur.tab)
            onDrawer(false) // tour draws its own drawer replica so spotlight sits above it
        }
    }
    if (showIntro) {
        TutorialIntroBubble("Welcome to SeB Player",
            "Your movies, series, music and documents — calm, offline and private. This quick tour shows you where everything lives.",
            onStart = { showIntro = false },
            onSkip = { onDrawer(false); onDone() })
        return
    }
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val w = rootSize.width.toFloat().coerceAtLeast(1f)
    val h = rootSize.height.toFloat().coerceAtLeast(1f)
    fun dp(v: Float) = v * density
    // Real element centers (dp): header row pad 16 + 48dp buttons at top (~36dp center);
    // bottom bar 3 tabs, ~80dp tall incl. labels (center ~40dp from bottom);
    // drawer 308dp wide, lock button center 308-20-19=269dp x, ~48dp y.
    // Adaptive spotlight rects matching the real elements: circles for
    // small header icons, rounded rects for tabs / logo / drawer rows.
    fun centered(cx: Float, cy: Float, wDp: Float, hDp: Float): Rect =
        Rect(cx - dp(wDp) / 2f, cy - dp(hDp) / 2f,
            cx + dp(wDp) / 2f, cy + dp(hDp) / 2f)
    val measuredKey = when (cur.target) {
        0 -> "menu"; 1 -> "downloads"; 2 -> "tab:Home"; 3 -> "tab:Media"
        4 -> "tab:Folders"; 5 -> "lock"; 6 -> "music"; 7 -> "logo"
        8 -> "achievements"; else -> null
    }
    val measured = measuredKey?.let { replicaBounds[it] ?: bounds[it] }
    val (spotRect, spotCorner) = if (measured != null) {
        // Exact element bounds (root coords -> overlay coords) + pad:
        // rounded rect hugging the element, icons included.
        val local = Rect(measured.left - rootOffset.x, measured.top - rootOffset.y,
            measured.right - rootOffset.x, measured.bottom - rootOffset.y)
        val pad = dp(4f)
        Rect(local.left - pad, local.top - pad,
            local.right + pad, local.bottom + pad) to
            minOf(dp(18f), (local.height + pad * 2f) / 2f)
    } else when (cur.target) {
        7 -> centered(dp(88f), dp(38f), 152f, 52f) to dp(16f)   // logo + title
        0 -> centered(w - dp(40f), dp(38f), 52f, 52f) to dp(26f) // menu icon
        1 -> centered(w - dp(88f), dp(38f), 52f, 52f) to dp(26f) // downloads icon
        6 -> centered(w - dp(136f), dp(38f), 52f, 52f) to dp(26f) // music icon
        2 -> centered(w / 6f, h - dp(42f), 104f, 68f) to dp(20f) // Home tab
        3 -> centered(w / 2f, h - dp(42f), 104f, 68f) to dp(20f) // Media tab
        4 -> centered(w * 5f / 6f, h - dp(42f), 104f, 68f) to dp(20f) // Folders tab
        8 -> centered(dp(154f), dp(314f), 256f, 44f) to dp(14f)  // Achievements row
        else -> centered(dp(269f), dp(44f), 48f, 48f) to dp(24f) // vault lock
    }
    // Exact target bounds + 4dp pad, intersected with screen
    // (never shifted, never huge/clipped).
    val clampedSpot = Rect(
        spotRect.left.coerceAtLeast(dp(4f)),
        spotRect.top.coerceAtLeast(dp(4f)),
        spotRect.right.coerceAtMost(w - dp(4f)),
        spotRect.bottom.coerceAtMost(h - dp(4f)))
    val estBubbleH = if (bubbleH > 0f) bubbleH else dp(210f)
    val placement = placeBubble(h, clampedSpot, estBubbleH, density,
        bottomReservePx = dp(84f))
    val bubbleTop by animateFloatAsState(placement.topPx,
        tween(Motion.ms(420),
            easing = androidx.compose.animation.core.FastOutSlowInEasing),
        label = "coachBubbleTop")
    val anchor = Offset(
        clampedSpot.center.x.coerceIn(dp(48f),
            (w - dp(48f)).coerceAtLeast(dp(48f))),
        if (placement.aboveTarget) bubbleTop + estBubbleH + dp(2f)
        else bubbleTop - dp(2f))
    Box(Modifier.fillMaxSize()
        .onGloballyPositioned {
            rootOffset = it.positionInRoot()
        }
        .pointerInput(step) { detectTapGestures { } }) {
        if (cur.target == 5 || cur.target == 8) {
            // Replica of the real drawer header (308dp) drawn ABOVE the dim,
            // so the spotlight marks the actual lock position, not Downloads.
            Column(Modifier.align(Alignment.TopStart).width(308.dp).fillMaxHeight()
                .background(Card).padding(horizontal = 20.dp, vertical = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(52.dp).clip(androidx.compose.foundation.shape.CircleShape)
                        .background(Bg).border(1.dp, GoldBorder, androidx.compose.foundation.shape.CircleShape),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Person, null, tint = Amber) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Your profile", color = TextMain, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        Text("SeB Player", color = TextMuted, fontSize = 13.sp)
                    }
                    Box(Modifier.size(38.dp)
                        .coachTarget(replicaBounds, "lock"),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Lock, "Open Vault", tint = PointerStyle.LOCK.accent, modifier = Modifier.size(20.dp)) }
                }
                Spacer(Modifier.height(22.dp))
                listOf("Downloads", "Music", "Services", "Storage", "Achievements", "Settings").forEach { label ->
                    Box(Modifier.fillMaxWidth()
                        .then(if (label == "Achievements")
                            Modifier.coachTarget(replicaBounds, "achievements")
                            else Modifier)
                        .padding(vertical = 11.dp)) {
                        Text(label, color = TextMuted, fontSize = 15.sp)
                    }
                }
            }
        }
        AnimatedSpotlight(clampedSpot, spotCorner, accent = stepAccent,
            style = stepStyle, anchor = anchor,
            arrowFromAbove = placement.aboveTarget, stepKey = step)
        Column(Modifier.align(Alignment.TopCenter)
            .offset { androidx.compose.ui.unit.IntOffset(0,
                bubbleTop.toInt()) }
            .padding(horizontal = 22.dp)
            .onGloballyPositioned { bubbleH = it.size.height.toFloat() }
            .clip(RoundedCornerShape(20.dp)).background(Card)
            .border(1.dp, accentAnim.copy(alpha = 0.45f), RoundedCornerShape(20.dp)).padding(20.dp)) {
            // Direct swap (was AnimatedContent: both step texts
            // overlapped/ghosted mid-slide).
            androidx.compose.runtime.key(step) {
                val st = step
                Column(Modifier.screenEnter(step,
                    if (Settings.isArabic) -1 else 1)) {
                    Text(steps[st].title, color = TextMain, fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(steps[st].body, color = TextMuted, fontSize = 14.sp, lineHeight = 20.sp)
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                steps.indices.take(12).forEach { i ->
                    val sel = i == step
                    val dotW by animateDpAsState(if (sel) 16.dp else 6.dp, tween(250), label = "dot")
                    Box(Modifier.padding(end = 4.dp).size(width = dotW, height = 6.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(if (sel) accentAnim else Color.White.copy(alpha = 0.25f)))
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { onDrawer(false); onDone() }) {
                    Text("Skip", color = TextMuted, maxLines = 1, softWrap = false) }
                Spacer(Modifier.weight(1f))
                if (step > 0) TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { step-- }) {
                    Text("Back", color = accentAnim, maxLines = 1, softWrap = false) }
                Button(onClick = {
                    if (step >= steps.lastIndex) { onDrawer(false); onDone() } else step++
                }, colors = ButtonDefaults.buttonColors(
                    containerColor = accentAnim, contentColor = Color.Black),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 88.dp).height(44.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)) {
                    Text(if (step >= steps.lastIndex) "Done" else "Next",
                        fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

fun permissionNames(): Array<String> = when {
    // Ask for every media type the modes need in one system
    // sheet (Films=video, Photos=images, Music=audio) so a
    // fresh install is not re-prompted mode by mode. Modes
    // still re-check their own permission on entry, so a
    // partial grant here degrades gracefully.
    Build.VERSION.SDK_INT >= 34 -> arrayOf(
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_AUDIO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> arrayOf(
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_AUDIO)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

/**
 * Films access specifically: READ_MEDIA_VIDEO (or, on 34+, the
 * selected-visual grant, which does expose picked videos).
 * Granting only photos/audio in the combined sheet is a partial
 * grant — Music/Photos work, Films must keep asking. Pure
 * (sdk + checker) so the partial-grant table is unit-tested.
 */
internal fun videoAccessGranted(
    sdkInt: Int, isGranted: (String) -> Boolean): Boolean = when {
    sdkInt >= 34 -> isGranted(Manifest.permission.READ_MEDIA_VIDEO) ||
        isGranted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    sdkInt >= 33 -> isGranted(Manifest.permission.READ_MEDIA_VIDEO)
    else -> isGranted(Manifest.permission.READ_EXTERNAL_STORAGE)
}

fun hasPermission(ctx: android.content.Context): Boolean =
    videoAccessGranted(Build.VERSION.SDK_INT) {
        ContextCompat.checkSelfPermission(ctx, it) ==
            PackageManager.PERMISSION_GRANTED
    }


/** ---- Hero / featured / search safety (v2.6.9 trial: searching
 *  "ali" put an adult-titled file in the Home FEATURED hero).
 *  Root causes: the hero took movies.firstOrNull()/all.firstOrNull()
 *  with no real-film gate, and search kept raw scan/sort order, so
 *  an adult/random file matching the query surfaced first.
 *  Arcade.kt's arcadeFilm() is private to that file, so this is the
 *  equivalent gate for MainActivity, plus an adult-title check the
 *  arcade filter never had. Pure string logic (unit-testable):
 *  adult keywords are whole-token matches, so "Analysis",
 *  "Sex Education" and "Young Adult" stay eligible. Adult/junk
 *  files are never deleted or hidden from Media/Folders/explicit
 *  search — they are only kept out of hero/featured/Home rails and
 *  demoted in search ranking. */
private val adultTokens = setOf(
    "porn", "porno", "pornography", "xxx", "xvideos", "pornhub",
    "brazzers", "onlyfans", "hentai", "anal", "blowjob",
    "handjob", "creampie", "milf", "threesome", "orgy", "fetish",
    "bdsm", "nsfw", "camgirl", "dildo", "pussy", "cumshot",
    "deepthroat", "gangbang", "masturbation", "erotica", "nude",
    "nudes", "striptease", "fuck", "fucking",
    "سكس", "اباحي", "إباحي", "بورن")
private val adultPhrases = listOf(
    "sex tape", "sex scene", "sex video", "sex clip",
    "adult film", "adult movie", "adult video", "only fans",
    "hardcore porn", "hardcore sex")

internal fun sebTokens(text: String): List<String> =
    text.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
        .filter { it.isNotBlank() }

internal fun isAdultTitled(vararg fields: String?): Boolean {
    val joined = fields.filterNotNull().joinToString(" ")
    if (joined.isBlank()) return false
    val tokens = sebTokens(joined)
    if (tokens.any { it in adultTokens }) return true
    val spaced = " " + tokens.joinToString(" ") + " "
    return adultPhrases.any { spaced.contains(" $it ") }
}

/** Camera/chat/recorder/random filename shapes (mirrors the junk
 *  half of Arcade.kt arcadeFilm): never a featured film. */
internal fun isJunkVideoName(name: String, path: String,
                             folder: String): Boolean {
    val base = name.substringBeforeLast('.').trim()
    val low = base.lowercase()
    val where = (path + "/" + folder).lowercase()
    val junkPath = listOf("dcim", "camera", "screenshots",
        "screenrecord", "screen record", "screen-record",
        "screen_recording", "screen recordings", "whatsapp",
        "telegram", "instagram", "tiktok", "snapchat",
        "downloaded videos", "video captures", "screen captures")
    if (junkPath.any { where.contains(it) }) return true
    val junkName = listOf(
        Regex("^screen([ _.-]*\\d|record|capture|cast|" +
            "[ _.-](recording|capture|cast))"),
        Regex("^(vid|img|pxl|mov|dsc|dscn|gopr|scr|cam)([ _.-]|\\d)"),
        Regex("^vid-\\d{8}-wa\\d+"),
        Regex("^(whatsapp|telegram|instagram|tiktok|snapchat)"),
        Regex("^(camera|recording|record|capture)([ _.-]*\\d|$)"),
        Regex("^screencast"),
        Regex("^wa\\d{4,}"),
        Regex("^\\d{4}[-_]\\d{2}[-_]\\d{2}"),
        Regex("^\\d{8}[-_]\\d{6}"),
        Regex("^\\d{12,}"),
        Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-" +
            "[0-9a-f]{4}-[0-9a-f]{12}$"),
        Regex("^[0-9a-f]{16,}$"),
        Regex("^(video|movie|film|clip|download|file|untitled)" +
            "([ _.-]*\\d*)?$"))
    if (junkName.any { it.containsMatchIn(low) }) return true
    if (low.contains("screenrecord") || low.contains("whatsapp") ||
        low.contains("screen recording")) return true
    // One long spaceless alphanumeric token mixing letters+digits
    // is a hash/random download name, not a film title.
    if (!base.contains(' ') && base.length >= 16 &&
        base.all { it.isLetterOrDigit() || it == '-' || it == '_' } &&
        base.any { it.isDigit() } && base.any { it.isLetter() })
        return true
    return false
}

/** THE hero/featured gate: a real film/series episode only —
 *  proper title, no adult keywords, no junk name/path, and a
 *  real duration (movies ≥20 min, episodes ≥5 min; unknown
 *  duration is not evidence enough for the hero). */
internal fun isRealFilmForHero(
    name: String, title: String, show: String?, path: String,
    folder: String, durationMs: Long, year: Int?,
    isEpisode: Boolean, season: Int?, episode: Int?): Boolean {
    if (isAdultTitled(title, show, name, folder, path)) return false
    if (isJunkVideoName(name, path, folder)) return false
    val episodeOk = isEpisode && season != null && episode != null &&
        !show.isNullOrBlank()
    val display = (if (episodeOk) show!! else title).trim()
        .replace(Regex("\\s+"), " ")
    if (display.length < 2) return false
    if (display.none { it.isLetter() }) {
        val asYear = display.toIntOrNull()
        if (asYear == null || year == null || year == asYear)
            return false
    }
    val letters = display.count { it.isLetter() }
    val digits = display.count { it.isDigit() }
    if (digits > 0 && letters > 0 && digits > letters) return false
    val minMs = if (episodeOk) 5 * 60_000L else 20 * 60_000L
    return durationMs >= minMs
}

internal fun adultTitled(v: VideoItem): Boolean =
    isAdultTitled(v.title, v.show, v.name, v.folder, v.path)

/** Safe for Home rails (featured/recommendations): no adult
 *  titles, no camera/chat/random files. */
internal fun homeSafe(v: VideoItem): Boolean =
    !adultTitled(v) && !isJunkVideoName(v.name, v.path, v.folder)

internal fun heroEligible(v: VideoItem): Boolean =
    isRealFilmForHero(v.name, v.title, v.show, v.path, v.folder,
        v.durationMs, v.year, v.isEpisode, v.season, v.episode)

/** One last-played hero candidate: [playedAt] is the newest of the
 *  saved-progress timestamp and the watch-history timestamp for the
 *  item; [resumable] means a saved position exists to resume. */
internal data class HeroCandidate<T>(val item: T, val playedAt: Long,
                                    val resumable: Boolean)

internal data class HeroPick<T>(val item: T?, val isContinue: Boolean,
                               val fromHistory: Boolean)

/** Home hero order (Shehab: "خليه يجيب اخر حاجة اشتغلت" — bring the
 *  last thing that played): the most recently played eligible
 *  film/episode first, whether it is resumable or already finished.
 *  An ineligible recent item (adult/junk/short — the gate is kept)
 *  is skipped for the next most recent eligible one, never for a
 *  featured film. Featured is ONLY the no-history fallback. */
internal fun <T> pickHomeHero(candidates: List<HeroCandidate<T>>,
                              featured: List<T>,
                              eligible: (T) -> Boolean,
                              lastPlayedEligible: (T) -> Boolean =
                                  eligible): HeroPick<T> {
    // v2.7.1 (Backrooms vs The Prestige): the last-played path
    // uses ONLY the safety gate (adult titles). The featured
    // gate's duration/junk rules must never demote the film the
    // user actually just played — unknown duration, a short
    // runtime or an odd folder made Backrooms "ineligible" and
    // an older featured film took the hero.
    val last = candidates
        .sortedWith(compareByDescending<HeroCandidate<T>> {
                it.playedAt }
            .thenByDescending { it.resumable })
        .firstOrNull { lastPlayedEligible(it.item) }
    if (last != null)
        return HeroPick(last.item, last.resumable, fromHistory = true)
    return HeroPick(featured.firstOrNull { eligible(it) },
        isContinue = false, fromHistory = false)
}

/** One played reference from progress/history, before it is
 *  resolved to a library item. */
internal data class PlayedRef(val uri: String, val title: String,
                              val at: Long, val resumable: Boolean)

internal fun playedTitleKey(title: String): String =
    title.substringBefore("  •  ").substringBefore(" • ")
        .lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
        .filter { it.isNotBlank() }.joinToString(" ")

/** Resolve one progress/history entry to a library item: exact
 *  URI first; otherwise a UNIQUE normalized-title match (the
 *  same film played as a download/stream/file URI, then found
 *  in the library under a MediaStore URI). Ambiguous titles
 *  never guess. */
internal fun <T> matchPlayedItem(
    items: List<T>, ref: PlayedRef,
    uriOf: (T) -> String, titleOf: (T) -> String,
    showOf: (T) -> String?): T? {
    items.firstOrNull { uriOf(it) == ref.uri }?.let { return it }
    val want = playedTitleKey(ref.title)
    if (want.isBlank()) return null
    val titleMatches = items.filter {
        playedTitleKey(titleOf(it)) == want }
    // Same film in two folders: either copy is the last-played
    // film for hero/Continue purposes — never drop it as
    // "ambiguous". Show-only matches stay single-or-none
    // (which episode would be a guess).
    if (titleMatches.isNotEmpty()) return titleMatches.first()
    val showMatches = items.filter {
        showOf(it)?.let { sh -> playedTitleKey(sh) == want } == true }
    return showMatches.singleOrNull()
}

/** Merge progress + history into last-played candidates,
 *  newest first, one per item (resumable if any progress
 *  entry resolved to it). */
internal fun <T> resolveHeroCandidates(
    items: List<T>, refs: List<PlayedRef>,
    uriOf: (T) -> String, titleOf: (T) -> String,
    showOf: (T) -> String?,
    idOf: (T) -> Long): List<HeroCandidate<T>> {
    val byId = LinkedHashMap<Long, HeroCandidate<T>>()
    for (ref in refs) {
        val item = matchPlayedItem(items, ref, uriOf, titleOf,
            showOf) ?: continue
        val id = idOf(item)
        val prev = byId[id]
        byId[id] = HeroCandidate(item,
            maxOf(prev?.playedAt ?: 0L, ref.at),
            (prev?.resumable ?: false) || ref.resumable)
    }
    return byId.values.sortedWith(
        compareByDescending<HeroCandidate<T>> { it.playedAt }
            .thenByDescending { it.resumable })
}

/** Home hero art. Same sources as Artwork.kt HeroPoster (wide
 *  backdrop preferred, otherwise the poster — ONE image full-bleed
 *  across the hero either way, v2.7.3; no framed poster over a
 *  blurred copy), but deliberately NOT seeded with the cached
 *  video frame: that
 *  thumbnail is a portrait centre-crop of a wide frame, and showing
 *  it full-size was the absurd blue-hair crop on Home. While art
 *  loads the hero sits on a calm opaque gradient; the generated
 *  cover is only the last resort. Any proper poster/backdrop is
 *  fine — the point is a sane fit, not a specific image. */
@Composable
fun HomeHeroArt(video: VideoItem, title: String, year: Int?,
                type: String, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val key = "${video.id}|$type|${Poster.normalize(title)}|${year ?: ""}"
    var bmp by remember(key) { mutableStateOf<Bitmap?>(null) }
    var settled by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key) {
        var attempt = 0
        while (attempt < 4) {
            val found = withContext(Dispatchers.IO) {
                try {
                    Poster.cachedBackdrop(ctx, type, title, year)
                        ?.let { return@withContext it }
                    if (attempt > 0) {
                        return@withContext Poster.cachedLarge(
                            ctx, type, title, year)
                    }
                    Poster.cachedLarge(ctx, type, title, year)
                        ?.let { poster ->
                            return@withContext Poster.backdrop(
                                ctx, type, title, year) ?: poster
                        }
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
        settled = true
    }
    val b = bmp
    Box(modifier.background(Brush.verticalGradient(
        listOf(Card, Bg)))) {
        when {
            // One image, full-bleed: backdrop when we have it,
            // poster cropped with the upper-third bias otherwise
            // (FittedArtwork). No inner framed poster, no blurred
            // duplicate behind it (v2.7.3, screenshot 21061).
            b != null -> FittedArtwork(b, Modifier.fillMaxSize(),
                contentDescription = title)
            settled -> GeneratedCover(title, Modifier.fillMaxSize(),
                subtitle = year?.toString())
            // Loading: the one S indicator, centred in the
            // upper area clear of the title block. The hero
            // used to sit as a blank gradient for seconds
            // while art fetched (looked broken, no S).
            else -> Box(Modifier.fillMaxSize()
                .padding(bottom = 72.dp),
                contentAlignment = Alignment.Center) {
                SebLoading(size = 44.dp)
            }
        }
    }
}

/** Search relevance (lower = first): exact title, title prefix,
 *  word prefix, title contains, show matches, filename only.
 *  [penalty] demotes adult (+100), junk (+50) and short clips
 *  (+25) below every real match, whatever the query. */
internal fun searchRank(title: String, show: String?,
                        name: String, query: String,
                        penalty: Int = 0): Int {
    val q = query.trim().lowercase()
    if (q.isBlank()) return penalty
    val t = title.lowercase()
    val sh = show?.lowercase() ?: ""
    val base = when {
        t == q -> 0
        t.startsWith(q) -> 1
        sebTokens(t).any { it.startsWith(q) } -> 2
        t.contains(q) -> 3
        sh == q || sh.startsWith(q) -> 4
        sh.contains(q) -> 5
        name.lowercase().contains(q) -> 6
        else -> 7
    }
    return base + penalty
}

internal fun videoSearchRank(v: VideoItem, query: String): Int =
    searchRank(v.title, v.show, v.name, query, penalty = when {
        adultTitled(v) -> 100
        isJunkVideoName(v.name, v.path, v.folder) -> 50
        v.durationMs in 1 until 5 * 60_000L -> 25
        else -> 0
    })

@Composable
fun HomeTab(all: List<VideoItem>, movies: List<VideoItem>,
            shows: Map<String, List<VideoItem>>, kindOf: (VideoItem) -> Kind,
            library: List<VideoItem> = all,
            onKindChanged: () -> Unit, onShow: (String) -> Unit,
            onBooks: () -> Unit = {}, onDownloads: () -> Unit = {},
            onBrowser: () -> Unit = {}, onMusic: () -> Unit = {},
            onArcade: () -> Unit = {},
            scanning: Boolean = false,
            permissionGranted: Boolean = true,
            onRescan: () -> Unit = {}) {
    val ctx = LocalContext.current
    // Returning from the player must refresh last-played/progress:
    // the library list itself does not change on a warm return, so
    // remember(all) alone kept showing the previous hero.
    var resumeTick by remember { mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleEventEffect(
        androidx.lifecycle.Lifecycle.Event.ON_RESUME) { resumeTick++ }
    val favSet = remember(all) { Store.favorites(ctx) }
    val watchlistSet = remember(all) { Store.watchlist(ctx) }
    val watchedSet = remember(all) { Store.watchedSet(ctx) }
    // Home is a featured/recommendation surface: adult-titled
    // files never appear here (hero, Continue, rails) even if
    // they were played/favourited — they stay in Media, Folders
    // and History, just never on the home screen.
    val progressMap = remember(all, resumeTick) {
        Store.allProgress(ctx) }
    val historyList = remember(all, resumeTick) { Store.history(ctx) }
    // Last played, truly (v2.7.1): progress + history merged by
    // newest timestamp and resolved against the UNFILTERED
    // library — hide-short / excluded-folder / search filters
    // must never hide the film that just played from the hero
    // (Backrooms lost to The Prestige that way), and a film
    // played as a download/stream URI resolves back to its
    // library item by unique title. Adult titles stay off Home.
    val playedRefs = remember(progressMap, historyList) {
        progressMap.map { (uri, prog) ->
            PlayedRef(uri, prog.title, prog.updatedAt,
                // Finished / barely-started progress is
                // last-played, not resumable.
                resumable = prog.durMs > 0 &&
                    prog.posMs > 5_000 &&
                    prog.posMs < prog.durMs * 95 / 100) } +
            historyList.map { h ->
                PlayedRef(h.uri, h.title, h.at,
                    resumable = false) }
    }
    val heroCandidates = remember(library, playedRefs) {
        resolveHeroCandidates(library.distinctBy { it.id },
            playedRefs,
            uriOf = { it.uri.toString() },
            titleOf = { it.title },
            showOf = { it.show },
            idOf = { it.id })
    }
    // Continue = resumable last-played, most recent first.
    val continueWatching = remember(heroCandidates) {
        heroCandidates.filter {
            it.resumable && !adultTitled(it.item) }
            .map { it.item }
    }
    // Progress by library id (title-resolved entries included),
    // so hero/Continue percentages work even when the saved
    // progress URI is not the library URI.
    val progressById = remember(library, progressMap) {
        val out = mutableMapOf<Long, Store.Progress>()
        for ((uri, prog) in progressMap) {
            val item = matchPlayedItem(
                library.distinctBy { it.id },
                PlayedRef(uri, prog.title, prog.updatedAt, true),
                uriOf = { it.uri.toString() },
                titleOf = { it.title },
                showOf = { it.show }) ?: continue
            val prev = out[item.id]
            if (prev == null || prog.updatedAt > prev.updatedAt)
                out[item.id] = prog
        }
        out
    }
    val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    val greeting = when (hour) {
        in 5..11 -> "Good morning"
        in 12..16 -> "Good afternoon"
        in 17..22 -> "Good evening"
        else -> "Late night cinema"
    }
    @Composable
    fun CardRow(list: List<VideoItem>, width: Int = 128) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(end = 20.dp)) {
            items(list, key = { it.id }, contentType = { "card" }) { v ->
                Box(Modifier.animateItem().width(width.dp)) {
                    VideoCard(v, kindOf(v), onKindChanged) { playVideos(ctx, list, list.indexOf(v)) }
                }
            }
        }
    }
    val watchlist = remember(all, watchlistSet) { all.filter {
        watchlistSet.contains(it.uri.toString()) && !adultTitled(it) } }
    val recentlyAdded = remember(all) {
        val cutoff = System.currentTimeMillis() / 1000 - 30L * 24 * 3600
        all.filter { kindOf(it) != Kind.Video && homeSafe(it) &&
                it.dateAdded >= cutoff }
            .sortedByDescending { it.dateAdded }.take(15) }
    val favorites = remember(all, favSet) { all.filter {
        favSet.contains(it.uri.toString()) && !adultTitled(it) } }
    val showEntries = remember(shows) { shows.entries.filter {
        !isAdultTitled(it.key) &&
            it.value.none { ep -> adultTitled(ep) } } }
    val movieCols = Settings.columns.coerceIn(2, 5)
    // Hero = last thing that played (most recent
    // continue-watching/history film or episode); featured ONLY
    // when there is no played history. Last-played keeps only
    // the adult safety gate; the full heroEligible gate guards
    // the featured fallback.
    val heroPick = remember(movies, heroCandidates) {
        pickHomeHero(heroCandidates, movies,
            eligible = { heroEligible(it) },
            lastPlayedEligible = { !adultTitled(it) }) }
    val heroVideo = heroPick.item
    val heroFromHistory = heroPick.fromHistory
    // Continue-everywhere film cell: the resumable head, unless
    // the hero already is that exact item (no duplicate).
    // Film cell is ALWAYS present (v2.7.2): omitting it when
    // the hero was the resumable film left 3 cells + an empty
    // slot. It shows the resumable head, else the hero film.
    val contFilm = continueWatching.firstOrNull() ?: heroVideo
    val moreContinue = continueWatching.filter {
        it.id != heroVideo?.id && it.id != contFilm?.id }
    // Home Movies rail is featured too: adult/junk files out
    // (they remain in Media/Folders).
    val homeMovies = remember(movies) { movies.filter { homeSafe(it) } }
    // Playback queue from Home never auto-advances into an
    // adult-titled file either.
    val homePlaylist = remember(all) { all.filter { !adultTitled(it) } }
    val movieRows = remember(homeMovies, movieCols, heroVideo) {
        homeMovies.filter { it.id != heroVideo?.id }
            .take(30).chunked(movieCols) }
    val watched = remember(all, watchedSet) { all.filter {
        watchedSet.contains(it.uri.toString()) && !adultTitled(it) } }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp),
        contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically) {
              Column(Modifier.weight(1f)) {
                Text(greeting, color = TextMain, fontSize = 29.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(when {
                    heroFromHistory || continueWatching.isNotEmpty() ->
                        "Pick up right where you left off."
                    homeMovies.isNotEmpty() -> "What are we watching today?"
                    else -> "Your library, calm and ready."
                }, color = TextMuted, fontSize = 14.sp)
              }
              // Toggle-gated (was an ungated infinite loop even
              // with animations off); weak tier bobs slower.
              val bob = if (Settings.animations)
                  rememberInfiniteTransition(label = "mascot")
                      .animateFloat(0f, -4f, infiniteRepeatable(
                          tween(if (Perf.tier <= 0) 1600 else 900),
                          RepeatMode.Reverse), label = "bob")
                  else remember { mutableFloatStateOf(0f) }
              if (Profile.can("arcade")) Box(Modifier.offset(y = bob.value.dp).size(44.dp)
                  .clip(RoundedCornerShape(16.dp))
                  .background(Brush.linearGradient(listOf(
                      Amber.copy(alpha = 0.45f), Card)))
                  .border(1.dp, GoldBorder, RoundedCornerShape(16.dp))
                  .clickable { onArcade() },
                  contentAlignment = Alignment.Center) {
                  Icon(Icons.Outlined.SportsEsports, "SeB Arcade minigames",
                      tint = Amber, modifier = Modifier.size(23.dp))
              }
            }
        }
        // ===== Home v2.6.6: structural redesign (Shehab: "غيري
        // layout الهوم كله"). Continue hero first, then slim
        // Music/Books rows, then library rails. =====
        if (heroVideo != null) item {
            val prog = progressById[heroVideo.id]
                ?: remember(heroVideo.uri, resumeTick) {
                    Store.progress(ctx, heroVideo.uri.toString()) }
            val heroInteraction = remember { MutableInteractionSource() }
            // Font-scale-aware height (v2.7.2 audit): a fixed
            // 16:9 box clipped the title/meta/progress at
            // large font scales. Height is now the 16:9
            // height, but never less than the text block
            // needs at the current font scale, and never
            // more than the landscape cap (which itself
            // grows with font scale so text still fits).
            BoxWithConstraints(Modifier.padding(top = 14.dp)
                .fillMaxWidth()) {
            val heroFontScale = androidx.compose.ui.platform
                .LocalDensity.current.fontScale
            val heroTextMin = (168f *
                heroFontScale.coerceIn(1f, 1.7f)).dp
            val heroH = maxOf(maxWidth * 9f / 16f, heroTextMin)
                .coerceAtMost(maxOf(330.dp, heroTextMin))
            Box(Modifier.fillMaxWidth()
                .sebEnter(0)
                .height(heroH)
                .pressScale(heroInteraction)
                .clip(RoundedCornerShape(26.dp)).background(Card)
                .border(1.dp, GoldBorder, RoundedCornerShape(26.dp))
                .clickable(interactionSource = heroInteraction,
                    indication = androidx.compose.foundation
                        .LocalIndication.current) {
                    playVideos(ctx, homePlaylist,
                        homePlaylist.indexOf(heroVideo)
                            .coerceAtLeast(0)) }) {
                HomeHeroArt(heroVideo,
                    if (heroVideo.isEpisode) heroVideo.show
                        ?: heroVideo.title else heroVideo.title,
                    heroVideo.year,
                    if (heroVideo.isEpisode) "series" else "movie",
                    Modifier.fillMaxSize())
                // Scrims hug the text side and fade out across the
                // full-bleed art, so the hero title stays readable
                // without burying the picture (v2.7.3).
                Box(Modifier.fillMaxSize().background(
                    Brush.horizontalGradient(
                        0f to Color.Black.copy(alpha = 0.85f),
                        0.45f to Color.Black.copy(alpha = 0.35f),
                        0.75f to Color.Transparent)))
                Box(Modifier.fillMaxSize().background(
                    Brush.verticalGradient(listOf(
                        Color.Transparent,
                        Color.Black.copy(alpha = 0.55f)))))
                Column(Modifier.align(Alignment.BottomStart)
                    .padding(18.dp).fillMaxWidth(0.74f)) {
                    Text(when {
                        heroPick.isContinue -> "CONTINUE WATCHING"
                        heroFromHistory -> "LAST PLAYED"
                        else -> "FEATURED" },
                        color = Amber, fontSize = 12.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text(heroVideo.title, color = Color.White,
                        fontSize = 23.sp, fontWeight = FontWeight.Bold,
                        maxLines = 2, minLines = 2, softWrap = true,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 27.sp,
                        style = androidx.compose.ui.text.TextStyle(
                            lineBreak = androidx.compose.ui.text
                                .style.LineBreak.Heading))
                    // Meta and Resume/% on separate lines: joined
                    // into one ellipsizing line, a long show name
                    // pushed "Resume · 52%" past maxLines and it
                    // truncated away. Its own short line always
                    // shows in full.
                    val heroMeta = listOfNotNull(
                        if (heroVideo.isEpisode) heroVideo.show
                            else null,
                        if (heroVideo.season != null &&
                            heroVideo.episode != null)
                            "S${heroVideo.season}E${heroVideo.episode}"
                            else null,
                        heroVideo.year?.toString(),
                        fmtDuration(heroVideo.durationMs))
                        .joinToString(" • ")
                    if (heroMeta.isNotBlank()) Text(heroMeta,
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 13.sp, maxLines = 2,
                        softWrap = true,
                        overflow = TextOverflow.Ellipsis)
                    if (prog != null && prog.durMs > 0) Text(
                        "Resume · " +
                            "${(prog.posMs * 100 / prog.durMs)
                                .coerceIn(0, 100)}%",
                        color = Amber, fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1, softWrap = false,
                        overflow = TextOverflow.Visible,
                        modifier = Modifier.fillMaxWidth())
                    if (prog != null && prog.durMs > 0) {
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = { (prog.posMs.toFloat() /
                                prog.durMs).coerceIn(0f, 1f) },
                            color = Amber,
                            trackColor = Color.White.copy(alpha = 0.3f),
                            modifier = Modifier.fillMaxWidth(0.85f)
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp)))
                    }
                }
                Box(Modifier.align(Alignment.BottomEnd).padding(18.dp)
                    .size(54.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(Amber)
                    .border(2.dp, Color.White.copy(alpha = 0.85f),
                        androidx.compose.foundation.shape.CircleShape),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.PlayArrow, "Play",
                        tint = Color.Black, modifier = Modifier.size(30.dp))
                }
            }
            }
        }
        item {
            var homeSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
            var homeBooks by remember { mutableStateOf<List<BookItem>>(emptyList()) }
            LaunchedEffect(resumeTick) {
                homeSongs = withContext(Dispatchers.IO) {
                    runCatching { scanSongs(ctx) }.getOrDefault(emptyList()) }
                homeBooks = withContext(Dispatchers.IO) {
                    runCatching { scanBooks(ctx).filter { isBookItem(it) } }
                        .getOrDefault(emptyList()) }
            }
            // ---- Continue everywhere: ONE card, equal cells for
            // last film / book / song / game. Real resume data only;
            // a type with nothing to resume becomes its entry cell
            // (Books/Music/Arcade stay reachable from Home). ----
            val contBook = remember(homeBooks) {
                homeBooks.filter { BooksStore.lastAt(ctx, it.id) > 0 }
                    .maxByOrNull { BooksStore.lastAt(ctx, it.id) } }
            val recentSongIds = remember(homeSongs) { MusicStore.recent(ctx) }
            val contSong = MusicPlayer.current?.takeIf { c ->
                    homeSongs.any { it.id == c.id } }
                ?: recentSongIds.firstNotNullOfOrNull { id ->
                    homeSongs.firstOrNull { it.id == id } }
            val gameNames = listOf(
                "runner" to "SeB Runner", "memory" to "Memory Match",
                "merge" to "Reel Merge", "snake" to "Book Snake",
                "catch" to "Reel Catch", "puzzle" to "Poster Puzzle",
                "quiz" to "Cine Quiz", "stack" to "Moon Stack",
                "glide" to "Owl Glide", "bookworm" to "Bookworm",
                "breakout" to "Owl Breakout", "sort" to "Lantern Sort")
            // v2.7.1 (audit): Continue shows the LAST played game,
            // not the most-played; keyed on profile so it refreshes.
            val contGame = remember(Profile.activeId) {
                val last = ArcadeScores.lastGame(ctx)
                gameNames.firstOrNull { it.first == last }
                    ?.let { (k, n) -> Triple(k, n,
                        ArcadeScores.rounds(ctx, k)) }
                    ?: gameNames.map { (k, n) -> Triple(k, n,
                        ArcadeScores.rounds(ctx, k)) }
                        .filter { it.third > 0 }
                        .maxByOrNull { it.third } }
            // Equal cells by construction: every slot (cover, type,
            // two title lines, two label lines, progress track) is
            // the same fixed height in all four cells, the row is
            // IntrinsicSize.Max and cells fill it, and the progress
            // bar is pinned to the bottom — so heights, baselines
            // and bars align and no cell carries empty bottom space
            // (the old fixed 172.dp cell left ~25.dp dead under the
            // song/game cells, which had no progress bar at all).
            // Labels are two short lines ("Resume" / "52%",
            // "Best 4" / "1 round") because one line at this cell
            // width truncated them ("Resume · 5…", "Best 4 · 1 r…").
            @Composable
            fun ContCell(type: String, title: String,
                         subTop: String, subBottom: String,
                         frac: Float, action: () -> Unit,
                         cellModifier: Modifier = Modifier,
                         cover: @Composable () -> Unit) {
                val interaction = remember { MutableInteractionSource() }
                val shownFrac by animateFloatAsState(
                    frac.coerceIn(0f, 1f),
                    tween(Motion.ms(600)),
                    label = "contFrac")
                // No fixed min height: 218dp left ~15dp dead
                // space absorbed above the progress bar at
                // font scale 1. Every slot below is fixed, so
                // the cell height IS the content at any scale.
                Column(cellModifier.heightIn(min = 228.dp) // measured: cover88+texts+bar+padding, Resume never clipped
                    .pressScale(interaction)
                    .clip(RoundedCornerShape(20.dp)).background(Bg)
                    .border(1.dp, GoldBorder, RoundedCornerShape(20.dp))
                    .clickable(interactionSource = interaction,
                        indication = androidx.compose.foundation
                            .LocalIndication.current) { action() }
                    .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 12.dp)) {
                    // v2.7.1: 2x2 grid, so the cover is a real
                    // poster-sized surface (was 60.dp in a
                    // four-across row of tiny cells).
                    Box(Modifier.fillMaxWidth().height(88.dp)
                        .clip(RoundedCornerShape(14.dp))) { cover() }
                    Spacer(Modifier.height(8.dp))
                    Text(type.uppercase(), color = Amber, fontSize = 12.sp,
                        lineHeight = 13.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1,
                        minLines = 1, softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(2.dp))
                    // Heading line-break + slightly smaller type so
                    // a one-word title ("Backrooms") fits the cell
                    // whole instead of breaking mid-word
                    // ("Backroom s"); longer titles wrap at spaces
                    // over the reserved two lines, then ellipsize.
                    Text(title, color = TextMain, fontSize = 14.sp,
                        lineHeight = 19.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, minLines = 2, softWrap = true,
                        overflow = TextOverflow.Ellipsis,
                        style = androidx.compose.ui.text.TextStyle(
                            lineBreak = androidx.compose.ui.text
                                .style.LineBreak.Heading,
                            hyphens = androidx.compose.ui.text
                                .style.Hyphens.None),
                        modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(3.dp))
                    // One reserved line each: maxLines=2 let a
                    // wrapping label make its ROW taller than
                    // the other row (unequal rows + dead space
                    // in the sibling cell).
                    Text(subTop, color = TextMuted, fontSize = 12.sp,
                        lineHeight = 17.sp, maxLines = 1, minLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth())
                    Text(subBottom, color = TextMuted, fontSize = 12.sp,
                        lineHeight = 17.sp, maxLines = 1, minLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(5.dp))
                    // Track always rendered — empty for song/game —
                    // so all four bars sit on one line.
                    LinearProgressIndicator(
                        progress = { shownFrac },
                        color = Amber,
                        trackColor = Color.White.copy(alpha = 0.18f),
                        modifier = Modifier.fillMaxWidth().height(4.dp)
                            .clip(RoundedCornerShape(2.dp)))
                }
            }
            // Clean generated cover for this small cell: seeded
            // gradient + icon only, never the title/artist text
            // blob GeneratedCover draws (unreadable at 60.dp —
            // the "SWVGLY" block Shehab circled).
            @Composable
            fun CleanCover(icon: androidx.compose.ui.graphics.vector.ImageVector,
                           seed: String, ring: Boolean = false) {
                // Code53 #9: decorative circles deleted
                // (vinyl rings / amber blobs) — gradient +
                // icon only, nothing to clip or distract
                // at this small size. [ring] kept for the
                // existing call sites.
                val h = kotlin.math.abs(seed.lowercase().hashCode())
                val palettes = listOf(
                    Color(0xFF3A2410) to Color(0xFF17171B),
                    Color(0xFF102A3A) to Color(0xFF0B0B0E),
                    Color(0xFF2A2118) to Color(0xFF100D0A),
                    Color(0xFF103A28) to Color(0xFF0B100E),
                    Color(0xFF3A1020) to Color(0xFF140B0E),
                    Color(0xFF33300F) to Color(0xFF12110B))
                val (a, b) = palettes[h % palettes.size]
                Box(Modifier.fillMaxSize().background(
                    Brush.linearGradient(listOf(a, b))),
                    contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = Amber,
                        modifier = Modifier.size(26.dp))
                }
            }
            // Song cover: the real artwork through the same
            // ArtCache path as everywhere else (known URL, embedded
            // picture, MediaStore album art, disk, online), one
            // image filling the cover slot; while it loads or if
            // none exists anywhere, the
            // clean icon cover above — never a text blob.
            @Composable
            fun ContinueSongCover(song: Song?) {
                if (song == null) {
                    CleanCover(Icons.Outlined.MusicNote, "music",
                        ring = true)
                    return
                }
                val key = ArtCache.key(song)
                var bmp by remember(key) {
                    mutableStateOf(ArtCache.cache.get(key)) }
                LaunchedEffect(key) {
                    if (bmp == null) bmp = withContext(Dispatchers.IO) {
                        ArtCache.gate.withPermit {
                            runCatching { ArtCache.load(ctx, song) }
                                .getOrNull() } }
                }
                val b = bmp
                if (b != null) FittedArtwork(b, Modifier.fillMaxSize(),
                    contentDescription = song.title)
                else CleanCover(Icons.Outlined.MusicNote,
                    song.title + song.artist, ring = true)
            }
            // Game cover: the hooded barn owl (Arcade's drawOwl is
            // private to Arcade.kt), redrawn small here — dark hood
            // and cloak, ivory heart face, gold play clasp — with a
            // slow breath when animations are on. No gamepad icon.
            @Composable
            fun HoodedOwlCover() {
                val breath = remember {
                    androidx.compose.animation.core.Animatable(0f) }
                LaunchedEffect(Settings.animationsOn) {
                    if (Settings.animationsOn) {
                        while (true) {
                            breath.animateTo(1f, tween(2200))
                            breath.animateTo(0f, tween(2200))
                        }
                    } else breath.snapTo(0f)
                }
                Box(Modifier.fillMaxSize().background(
                    Brush.linearGradient(listOf(
                        Color(0xFF2A2118), Color(0xFF100D0A))))) {
                    Canvas(Modifier.fillMaxSize()) {
                        val s = size.minDimension
                        val cx = size.width / 2f
                        val cy = size.height / 2f -
                            breath.value * s * 0.015f
                        fun pt(x: Float, y: Float) =
                            Offset(cx + x * s, cy + y * s)
                        // Ground shadow only (code53 #9:
                        // decorative moon circle deleted,
                        // owl kept as-is).
                        drawOval(Color.Black.copy(alpha = 0.45f),
                            topLeft = pt(-0.30f, 0.40f),
                            size = GeoSize(s * 0.60f, s * 0.10f))
                        // Hood + cloak silhouette.
                        val cloak = Path().apply {
                            moveTo(cx - 0.33f * s, cy + 0.44f * s)
                            cubicTo(cx - 0.36f * s, cy + 0.05f * s,
                                cx - 0.30f * s, cy - 0.38f * s,
                                cx, cy - 0.46f * s)
                            cubicTo(cx + 0.30f * s, cy - 0.38f * s,
                                cx + 0.36f * s, cy + 0.05f * s,
                                cx + 0.33f * s, cy + 0.44f * s)
                            quadraticTo(cx + 0.16f * s, cy + 0.38f * s,
                                cx, cy + 0.44f * s)
                            quadraticTo(cx - 0.16f * s, cy + 0.38f * s,
                                cx - 0.33f * s, cy + 0.44f * s)
                            close()
                        }
                        drawPath(cloak, Brush.verticalGradient(listOf(
                            Color(0xFF42362A), Color(0xFF130F0C))))
                        drawPath(cloak,
                            Color(0xFFFFE3B0).copy(alpha = 0.30f),
                            style = Stroke(s * 0.018f))
                        // Folded wings.
                        for (side in listOf(-1f, 1f)) {
                            val wing = Path().apply {
                                moveTo(cx + side * 0.20f * s,
                                    cy + 0.02f * s)
                                quadraticTo(cx + side * 0.33f * s,
                                    cy + 0.18f * s,
                                    cx + side * 0.26f * s,
                                    cy + 0.40f * s)
                                quadraticTo(cx + side * 0.16f * s,
                                    cy + 0.24f * s,
                                    cx + side * 0.20f * s,
                                    cy + 0.02f * s)
                                close()
                            }
                            drawPath(wing,
                                Color(0xFF4D3D2D).copy(alpha = 0.75f))
                        }
                        // Hood opening, then ivory heart face.
                        drawOval(Color(0xFF1E1712),
                            topLeft = pt(-0.26f, -0.40f),
                            size = GeoSize(s * 0.52f, s * 0.60f))
                        val face = Path().apply {
                            moveTo(cx, cy - 0.30f * s)
                            cubicTo(cx - 0.10f * s, cy - 0.42f * s,
                                cx - 0.26f * s, cy - 0.34f * s,
                                cx - 0.25f * s, cy - 0.16f * s)
                            cubicTo(cx - 0.24f * s, cy + 0.02f * s,
                                cx - 0.10f * s, cy + 0.12f * s,
                                cx, cy + 0.17f * s)
                            cubicTo(cx + 0.10f * s, cy + 0.12f * s,
                                cx + 0.24f * s, cy + 0.02f * s,
                                cx + 0.25f * s, cy - 0.16f * s)
                            cubicTo(cx + 0.26f * s, cy - 0.34f * s,
                                cx + 0.10f * s, cy - 0.42f * s,
                                cx, cy - 0.30f * s)
                            close()
                        }
                        drawPath(face, Brush.verticalGradient(listOf(
                            Color(0xFFFFFBF1), Color(0xFFD8C3A4))))
                        // Almond eyes + highlights, small beak.
                        for (side in listOf(-1f, 1f)) {
                            drawOval(Color(0xFF120D0A),
                                topLeft = pt(side * 0.11f - 0.045f, -0.19f),
                                size = GeoSize(s * 0.09f, s * 0.12f))
                            drawCircle(Color.White.copy(alpha = 0.85f),
                                s * 0.014f, pt(side * 0.095f, -0.155f))
                        }
                        val beak = Path().apply {
                            moveTo(cx - 0.035f * s, cy - 0.03f * s)
                            lineTo(cx + 0.035f * s, cy - 0.03f * s)
                            lineTo(cx, cy + 0.045f * s)
                            close()
                        }
                        drawPath(beak, Color(0xFFB98A4A))
                        // Gold play-button clasp.
                        drawCircle(Color(0xFFF0C25E), s * 0.075f,
                            pt(0f, 0.27f))
                        val play = Path().apply {
                            moveTo(cx - 0.025f * s, cy + 0.235f * s)
                            lineTo(cx - 0.025f * s, cy + 0.305f * s)
                            lineTo(cx + 0.04f * s, cy + 0.27f * s)
                            close()
                        }
                        drawPath(play, Color(0xFF1E1712))
                    }
                }
            }
            Column(Modifier.fillMaxWidth().padding(top = 14.dp)
                .clip(RoundedCornerShape(22.dp)).background(Card)
                .border(1.dp, GoldBorder, RoundedCornerShape(22.dp))
                .padding(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Continue everywhere", color = TextMain,
                        fontSize = 17.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f))
                    Text("Tap to resume", color = TextMuted, fontSize = 12.sp, maxLines = 1, softWrap = false)
                }
                Spacer(Modifier.height(8.dp))
                // v2.7.1: equal LARGER cells in a 2x2 grid
                // (four-across made ~70.dp tiny cards). Each row
                // is IntrinsicSize.Max + fillMaxHeight cells:
                // exactly as tall as the tallest, whatever the
                // font scale; content slots are fixed-height, so
                // that height is the content itself, no dead
                // space. Real artwork in every cover slot.
                val contCells =
                    mutableListOf<@Composable (Modifier) -> Unit>()
                    contFilm?.let { film -> contCells += { cellModifier ->
                        val fp = progressById[film.id]
                            ?: Store.progress(ctx,
                                film.uri.toString())
                        val pct = if (fp != null && fp.durMs > 0)
                            (fp.posMs * 100 / fp.durMs).toInt()
                                .coerceIn(0, 100) else 0
                        ContCell("Film", film.title,
                            "Resume", "$pct%",
                            if (fp != null && fp.durMs > 0)
                                fp.posMs.toFloat() / fp.durMs else 0f,
                            { playVideos(ctx, homePlaylist,
                                homePlaylist.indexOf(film)
                                    .coerceAtLeast(0)) },
                            cellModifier) {
                            CardPoster(film,
                                if (film.isEpisode)
                                    film.show ?: film.title
                                else film.title, film.year,
                                if (film.isEpisode) "series" else "movie",
                                Modifier.fillMaxSize())
                        }
                    } }
                    // Film cell always present: honest empty
                    // state + scan trigger, never an empty hole.
                    if (contFilm == null) contCells += { cellModifier ->
                        LaunchedEffect(Unit) {
                            if (!scanning && permissionGranted) onRescan()
                        }
                        ContCell("Film", "No films yet",
                            if (scanning) "Scanning…" else "Tap to scan",
                            if (permissionGranted) "for your films"
                            else "allow video access",
                            0f, onRescan, cellModifier) {
                            CleanCover(Icons.Outlined.Movie, "films")
                        }
                    }
if (Profile.can("books")) contCells += { cellModifier ->
                        val bp = contBook?.let {
                            BooksStore.progress(ctx, it.id) } ?: 0
                        val (bookTop, bookBottom) = when {
                            contBook != null && bp in 1..99 ->
                                "Resume" to "$bp%"
                            contBook != null -> "Continue" to "reading"
                            homeBooks.isEmpty() -> "Free" to "classics"
                            else -> "Library" to "${homeBooks.size} books"
                        }
                        ContCell("Book", contBook?.title ?: "Books",
                            bookTop, bookBottom,
                            bp / 100f, onBooks, cellModifier) {
                            if (contBook == null)
                                CleanCover(Icons.Outlined.MenuBook, "books")
                            else {
                                var bmp by remember(contBook.id) {
                                    mutableStateOf<Bitmap?>(null) }
                                LaunchedEffect(contBook.id) {
                                    bmp = bookCover(ctx, contBook) }
                                val b = bmp
                                if (b != null) FittedArtwork(b,
                                    Modifier.fillMaxSize(),
                                    contentDescription = contBook.title)
                                else CleanCover(Icons.Outlined.MenuBook,
                                    contBook.title + contBook.author)
                            }
                        }
                    }
                    if (Profile.can("music")) contCells += { cellModifier ->
                        // Real bar when this song is the one playing;
                        // percent-quantised derived state so the
                        // 500ms position ticker recomposes this cell
                        // only when the percent actually changes.
                        val songPct by remember(contSong?.id) {
                            derivedStateOf {
                                val c = MusicPlayer.current
                                if (c != null && contSong != null &&
                                    c.id == contSong.id &&
                                    c.durationMs > 0)
                                    (MusicPlayer.positionMs * 100 /
                                        c.durationMs).toInt()
                                        .coerceIn(0, 100)
                                else 0
                            }
                        }
                        ContCell("Song", contSong?.title ?: "Music",
                            contSong?.artist?.ifBlank { "Song" }
                                ?: "Songs",
                            when {
                                contSong == null -> "on device"
                                MusicPlayer.current?.id == contSong.id &&
                                    MusicPlayer.playing -> "Playing"
                                else -> "Resume"
                            },
                            songPct / 100f,
                            {
                                if (contSong != null &&
                                    MusicPlayer.current?.id != contSong.id)
                                    MusicPlayer.play(ctx, contSong,
                                        homeSongs.filter {
                                            it.kind == contSong.kind }
                                            .ifEmpty { listOf(contSong) })
                                onMusic()
                            }, cellModifier) {
                            ContinueSongCover(contSong)
                        }
                    }
                    if (Profile.can("arcade")) contCells += { cellModifier ->
                        ContCell("Game", contGame?.second ?: "Arcade",
                            if (contGame != null)
                                "Best ${ArcadeScores.best(ctx, contGame.first)}"
                            else "${ArcadeScores.gameCount} mini",
                            if (contGame != null)
                                "${contGame.third} round" +
                                    if (contGame.third == 1) "" else "s"
                            else "games",
                            0f, onArcade, cellModifier) {
                            HoodedOwlCover()
                        }
                    }
                contCells.chunked(2)
                    .forEachIndexed { rowIndex, rowCells ->
                        if (rowIndex > 0)
                            Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth()
                            .height(IntrinsicSize.Max),
                            horizontalArrangement =
                                Arrangement.spacedBy(8.dp)) {
                            rowCells.forEachIndexed { ci, cell ->
                                cell(Modifier.weight(1f)
                                    .fillMaxHeight()
                                    ) // no enter translation: clipped bottom text
                            }
                            repeat(2 - rowCells.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
            }
            if (SafeMode.active) {
                Text("Safe mode is on after repeated crashes — heavy " +
                    "background work is paused. See Settings → Health Check.",
                    color = Amber, fontSize = 12.sp,
                    modifier = Modifier.padding(top = 10.dp))
            }
        }
        if (moreContinue.isNotEmpty()) {
            item { SectionTitle("More to continue") }
            item { CardRow(moreContinue, 148) }
        }
        if (watchlist.isNotEmpty()) {
            item { SectionTitle("Watchlist") }
            item { CardRow(watchlist) }
        }
        if (shows.isNotEmpty()) {
            item { SectionTitle("Your Series") }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(end = 4.dp)) {
                    items(showEntries, key = { it.key }, contentType = { "show" }) { (name, eps) ->
                        Box(Modifier.width(128.dp)) { ShowCard(name, eps) { onShow(name) } }
                    }
                }
            }
        }
        if (favorites.isNotEmpty()) {
            item { SectionTitle("Favorites") }
            item { CardRow(favorites) }
        }
        if (watched.isNotEmpty()) {
            item { SectionTitle("Watched") }
            item { CardRow(watched) }
        }
        if (homeMovies.isNotEmpty()) {
            item { SectionTitle("Movies") }
            // Each row is its own lazy item: previously all 30 cards were
            // composed at once inside a single item, janking Home scroll.
            // IntrinsicSize.Max + fillMaxHeight: every card in the
            // row is exactly as tall as the tallest (no uneven
            // posters/titles/meta across the row).
            val cols = movieCols
            items(movieRows, key = { it.first().id }, contentType = { "movieRow" }) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(bottom = 16.dp)
                        .height(IntrinsicSize.Max)) {
                    row.forEach { v ->
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            VideoCard(v, Kind.Movie, onKindChanged,
                                Modifier.fillMaxHeight(),
                                pinnedFooter = true) {
                                playVideos(ctx, homeMovies,
                                    homeMovies.indexOf(v))
                            }
                        }
                    }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        } else if (all.isEmpty()) {
            item {
                Text("No movies found yet. Everything else is in Media.",
                    color = TextMuted, modifier = Modifier.padding(top = 16.dp))
            }
        }
        val recentFresh = recentlyAdded.filter {
            it.id != heroVideo?.id }
        if (recentFresh.isNotEmpty() &&
            recentFresh.size < homeMovies.size) {
            item { SectionTitle("Recently Added") }
            item { CardRow(recentFresh) }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
fun SectionTitle(t: String) {
    Row(Modifier.padding(top = 26.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(4.dp).height(20.dp)
            .clip(RoundedCornerShape(2.dp)).background(Amber))
        Spacer(Modifier.width(10.dp))
        Text(t, color = TextMain, fontSize = 19.sp,
            fontWeight = FontWeight.Bold)
    }
}

@Composable
fun VideoGrid(videos: List<VideoItem>, kindOf: (VideoItem) -> Kind = { Kind.Video }, onKindChanged: () -> Unit = {}) {
    val ctx = LocalContext.current
    if (videos.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Nothing here.", color = TextMuted)
        }
        return
    }
    if (!Settings.gridView) {
        LazyColumn(Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(videos, key = { it.id }, contentType = { "card" }) { v ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card).border(1.dp, GoldBorder, RoundedCornerShape(16.dp))
                    .clickable { playVideos(ctx, videos, videos.indexOf(v)) }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(110.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))) {
                        Thumb(v, Modifier.fillMaxSize())
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(v.title, color = TextMain, fontWeight = FontWeight.SemiBold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(v.year?.toString(), fmtDuration(v.durationMs), fmtSize(v.sizeBytes), v.folder).joinToString(" • "),
                            color = TextMuted, fontSize = 13.sp)
                    }
                    Icon(Icons.Outlined.PlayArrow, "Play", tint = Amber)
                }
            }
        }
        return
    }
    LazyVerticalGrid(GridCells.Fixed(Settings.columns.coerceIn(2, 5)),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        items(videos, key = { it.id }, contentType = { "card" }) { v ->
            VideoCard(v, kindOf(v), onKindChanged,
                Modifier.fillMaxHeight(), pinnedFooter = true) {
                playVideos(ctx, videos, videos.indexOf(v)) } }
    }
}

@Composable
fun ShowCard(name: String, eps: List<VideoItem>, modifier: Modifier = Modifier, pinnedFooter: Boolean = false, onClick: () -> Unit) {
    val seasons = eps.mapNotNull { it.season }.distinct().size
    val interaction = remember { MutableInteractionSource() }
    Column(modifier.pressScale(interaction)
        .clickable(interactionSource = interaction, indication = null) { onClick() }) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(16.dp))) {
            CardPoster(eps.firstOrNull(), name,
                eps.firstOrNull()?.year, "series", Modifier.fillMaxSize(),
                collage = eps)
            Surface(color = Amber, shape = RoundedCornerShape(8.dp),
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                Text("${eps.size} ep", color = Color.Black, fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
            }
            rememberCachedRatingInfo("series", name, eps.firstOrNull()?.year)?.let {
                RatingBadge(it.first, it.second,
                    Modifier.align(Alignment.BottomStart).padding(6.dp))
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(name, color = TextMain, fontSize = 13.sp, lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis,
                style = androidx.compose.ui.text.TextStyle(
                    platformStyle = androidx.compose.ui.text.PlatformTextStyle(
                        includeFontPadding = false),
                    lineBreak = androidx.compose.ui.text.style.LineBreak.Heading),
                modifier = Modifier.fillMaxWidth().padding(end = 2.dp))
        }
        if (pinnedFooter) Spacer(Modifier.weight(1f))
        Box(Modifier.fillMaxWidth().heightIn(min = 18.dp),
            contentAlignment = Alignment.CenterStart) {
            Text("$seasons season${if (seasons == 1) "" else "s"} • ${eps.size} episodes",
                color = TextMuted, fontSize = 12.sp, lineHeight = 15.sp,
                maxLines = 1, minLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(end = 2.dp))
        }
    }
}


/**
 * Media tab: three calm mini-sections — Movies, Series, Videos — each
 * shown ONLY when that type exists on the device. Series are never mixed
 * into the movie/video grids; they sit in their own strip and live in
 * Folders. A small lock beside the sections opens the Vault (PIN entry).
 */
@Composable
fun MediaGrid(movies: List<VideoItem>, shows: Map<String, List<VideoItem>>,
              plainVideos: List<VideoItem>, filter: String,
              sort: Sort = Sort.Recent, sortAsc: Boolean = false,
              onKindChanged: () -> Unit, onShow: (String) -> Unit,
              onOpenFolders: () -> Unit = {},
              documents: List<DocItem> = emptyList()) {
    val ctx = LocalContext.current
    val showMovies = (filter == "All" || filter == "Movies") && movies.isNotEmpty()
    val showSeries = (filter == "All" || filter == "Series") && shows.isNotEmpty()
    val showVideos = (filter == "All" || filter == "Videos") && plainVideos.isNotEmpty()
    val showDocs = filter == "All" && documents.isNotEmpty()
    val showEntries = remember(shows) { shows.entries.toList() }
    if (!showMovies && !showSeries && !showVideos && !showDocs) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text("Nothing here yet.", color = TextMuted)
        }
        return
    }
    @Composable
    fun SectionHeader(title: String, count: Int, onTap: (() -> Unit)? = null) {
        Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            Text("$count", color = TextMuted, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            if (onTap != null) {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = onTap) {
                    Text("Folders", color = Amber, fontSize = 13.sp)
                    Icon(Icons.Outlined.ChevronRight, null, tint = Amber,
                        modifier = Modifier.size(18.dp))
                }
            }
        }
    }
    fun androidx.compose.foundation.lazy.LazyListScope.cardRows(list: List<VideoItem>, kind: Kind) {
        if (!Settings.gridView) {
            items(list, key = { it.id }, contentType = { "listRow" }) { v ->
                run {
                    Row(Modifier.fillMaxWidth().heightIn(min = 113.dp)
                        .clip(RoundedCornerShape(16.dp)).background(Card).border(1.dp, GoldBorder, RoundedCornerShape(16.dp))
                        .clickable { playVideos(ctx, list, list.indexOf(v)) }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(62.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp))) {
                            CardPoster(v,
                                if (v.isEpisode) v.show ?: v.title else v.title,
                                v.year,
                                if (v.isEpisode) "series" else "movie",
                                Modifier.fillMaxSize(),
                                fetchPoster = kind != Kind.Video)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(v.title, color = TextMain, fontWeight = FontWeight.SemiBold,
                                maxLines = 2, minLines = 2,
                                overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(v.year?.toString(), fmtDuration(v.durationMs),
                                fmtSize(v.sizeBytes)).joinToString(" • "),
                                color = TextMuted, fontSize = 13.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Icon(Icons.Outlined.PlayArrow, "Play", tint = Amber)
                    }
                }
            }
            return
        }
        val cols = Settings.columns.coerceIn(2, 5)
        items(list.chunked(cols), key = { it.first().id }, contentType = { "cardRow" }) { row ->
            run {
                // IntrinsicSize.Max + fillMaxHeight + pinned meta:
                // one shared height per row, aligned footers.
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(bottom = 16.dp)
                        .height(IntrinsicSize.Max)) {
                    row.forEach { v ->
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            VideoCard(v, kind, onKindChanged,
                                Modifier.fillMaxHeight(),
                                pinnedFooter = true) {
                                playVideos(ctx, list, list.indexOf(v))
                            }
                        }
                    }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Library", color = TextMuted, fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                // v2.7.1: no Vault lock here — the drawer-header
                // lock is Vault's only entry (hard rule).
            }
        }
        if (showMovies) {
            item { SectionHeader("Movies", movies.size) }
            cardRows(movies, Kind.Movie)
        }
        if (showSeries) {
            item { SectionHeader("Series", shows.size, onTap = onOpenFolders) }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(end = 4.dp)) {
                    items(showEntries, key = { it.key }, contentType = { "show" }) { (name, eps) ->
                        Box(Modifier.width(128.dp)) { ShowCard(name, eps) { onShow(name) } }
                    }
                }
            }
        }
        if (showVideos) {
            item { SectionHeader("Videos", plainVideos.size) }
            cardRows(plainVideos, Kind.Video)
        }
        if (showDocs) {
            item { SectionHeader("Documents", documents.size) }
            items(documents, key = { it.uri.toString() }, contentType = { "doc" }) { doc ->
                run {
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card).border(1.dp, GoldBorder, RoundedCornerShape(16.dp))
                            .clickable { openDocument(ctx, doc.uri, doc.name, doc.mime) }
                            .padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(when (doc.kind) {
                                "PDF" -> Icons.Outlined.PictureAsPdf
                                "PPTX" -> Icons.Outlined.Slideshow
                                else -> Icons.Outlined.Description
                            }, doc.kind, tint = Amber, modifier = Modifier.size(28.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(cleanTitle(doc.name), color = TextMain,
                                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                                Text("${doc.kind} • ${fmtSize(doc.sizeBytes)}",
                                    color = TextMuted, fontSize = 13.sp)
                            }
                            Icon(Icons.Outlined.ChevronRight, null, tint = TextMuted)
                        }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
fun ShowDetail(name: String, eps: List<VideoItem>, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val seasons = eps.groupBy { it.season ?: 1 }.toSortedMap()
    var season by remember(name) { mutableIntStateOf(seasons.keys.firstOrNull() ?: 1) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back", tint = TextMain)
            }
            Column(Modifier.weight(1f)) {
                Text(name, color = TextMain, fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                rememberCachedRatingInfo("series", name, eps.firstOrNull()?.year)?.let {
                    Text("★ ${it.first} ${it.second}", color = Amber, fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold)
                }
            }
        }
        SebChipFlow(Modifier.padding(horizontal = 16.dp)) {
            seasons.keys.forEach { s ->
                FilterChip(modifier = Modifier.heightIn(min = 48.dp), selected = season == s, onClick = { season = s },
                    label = { Text("Season $s") },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Amber, selectedLabelColor = Color.Black,
                        labelColor = TextMuted, containerColor = Card))
            }
        }
        LazyColumn(Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(seasons[season] ?: emptyList(), key = { it.id }, contentType = { "ep" }) { ep ->
                val watched = Store.isWatched(ctx, ep.uri.toString())
                val prog = Store.progress(ctx, ep.uri.toString())
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(Card).clickable { playVideos(ctx, eps, eps.indexOf(ep)) }
                    .padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(118.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp))) {
                        // Episode still -> series backdrop ->
                        // poster -> frame; never a purple
                        // placeholder tile (Chernobyl trial).
                        EpisodeArtwork(ep, name,
                            Modifier.fillMaxSize())
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("S${ep.season} • E${ep.episode}", color = Amber,
                            fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(ep.title, color = TextMain, fontSize = 14.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(fmtDuration(ep.durationMs) +
                            if (prog != null && prog.durMs > 0)
                                " • ${(prog.posMs * 100 / prog.durMs)}% watched" else "",
                            color = TextMuted, fontSize = 13.sp)
                    }
                    if (watched) Icon(Icons.Outlined.CheckCircle, "Watched", tint = Amber)
                    else Icon(Icons.Outlined.PlayArrow, "Play", tint = TextMuted)
                }
            }
        }
    }
}

/**
 * Folders tab: mirrors real device folders as downloaded. A series is
 * collected into ONE folder card with the show poster (seasons/episodes
 * inside); every other folder keeps its files as-is. Uniform cards.
 */
@Composable
fun FolderList(folders: Map<String, List<VideoItem>>, onShow: (String) -> Unit,
               documents: List<DocItem> = emptyList(),
               onDocuments: () -> Unit = {}, query: String = "",
               onFolder: (String) -> Unit) {
    data class Entry(val key: String, val title: String, val count: Int, val size: Long,
                     val showName: String?, val eps: List<VideoItem>, val first: VideoItem?)
    // Derived once per folders/documents change, not per recomposition.
    val sorted = remember(folders, documents, query) {
        val all = folders.values.flatten()
        val seriesEps = all.filter { it.isEpisode }.groupBy { it.show!! }
            .mapValues { (_, eps) -> eps.sortedWith(
                compareBy({ it.season ?: 0 }, { it.episode ?: 0 })) }
        val entries = mutableListOf<Entry>()
        seriesEps.forEach { (name, eps) ->
            entries.add(Entry("show:$name", name, eps.size,
                eps.sumOf { it.sizeBytes }, name, eps, eps.firstOrNull()))
        }
        folders.forEach { (path, vids) ->
            val rest = vids.filter { !it.isEpisode }
            if (rest.isNotEmpty()) {
                entries.add(Entry(path, cleanFolderName(rest.first().folder),
                    rest.size, rest.sumOf { it.sizeBytes }, null,
                    rest, rest.first()))
            }
        }
        if (documents.isNotEmpty()) entries.add(Entry("documents", "Documents",
            documents.size, documents.sumOf { it.sizeBytes }, null,
            emptyList(), null))
        // Browsing: alphabetical. Searching: relevance first with
        // adult/junk entries demoted below real matches (Folders
        // still mirrors the device — nothing is hidden, the
        // adult-titled folder just never leads the results).
        if (query.isBlank()) entries.sortedBy { it.title.lowercase() }
        else entries.sortedWith(
            compareBy<Entry> { e ->
                val first = e.first
                searchRank(e.title, e.showName,
                    first?.name ?: e.title, query, penalty = when {
                        isAdultTitled(e.title, first?.title,
                            first?.name, first?.folder,
                            first?.path) -> 100
                        first != null && isJunkVideoName(first.name,
                            first.path, first.folder) -> 50
                        else -> 0
                    }) }
                .thenBy { it.title.lowercase() })
    }
    if (sorted.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text("No folders yet.", color = TextMuted)
        }
        return
    }
    LazyVerticalGrid(GridCells.Fixed(Settings.columns.coerceIn(2, 5)),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp,
            top = 16.dp, bottom = 96.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        items(sorted, key = { it.key }) { e ->
            val interaction = remember { MutableInteractionSource() }
            // fillMaxHeight + pinned meta: equal card heights per
            // grid row, aligned footers.
            Column(Modifier.fillMaxHeight().pressScale(interaction).clickable(
                interactionSource = interaction, indication = null) {
                when {
                    e.key == "documents" -> onDocuments()
                    e.showName != null -> onShow(e.showName)
                    else -> onFolder(e.key)
                }
            }) {
                Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(16.dp))) {
                    if (e.showName != null) {
                        CardPoster(e.first, e.showName, e.first?.year, "series",
                            Modifier.fillMaxSize(), collage = e.eps)
                    } else if (e.count == 1 && e.first != null) {
                        // Single-movie folder: show the movie poster, not a folder icon.
                        CardPoster(e.first, e.first.title, e.first.year, "movie", Modifier.fillMaxSize())
                    } else if (e.eps.isNotEmpty()) {
                        CollageCover(e.eps, e.title, Modifier.fillMaxSize())
                    } else {
                        Box(Modifier.fillMaxSize().background(
                            Brush.verticalGradient(listOf(Color(0xFF232027), Color(0xFF101013)))),
                            contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.Folder, null, tint = Amber, modifier = Modifier.size(52.dp))
                        }
                    }
                    Surface(color = Color.Black.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.align(Alignment.BottomStart).padding(6.dp)) {
                        Text(when { e.key == "documents" -> "Documents"
                            e.showName != null -> "Series folder"; else -> "Folder" },
                            color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                    when {
                        e.showName != null ->
                            rememberCachedRatingInfo("series", e.showName, e.first?.year)
                        e.count == 1 && e.first != null ->
                            rememberCachedRatingInfo("movie", e.first.title, e.first.year)
                        else -> null
                    }?.let {
                        RatingBadge(it.first, it.second,
                            Modifier.align(Alignment.TopStart).padding(6.dp))
                    }
                    Surface(color = Amber, shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                        Text("${e.count}", color = Color.Black, fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                }
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(e.title, color = TextMain, fontSize = 13.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2, minLines = 2,
                        overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.weight(1f))
                Box(Modifier.fillMaxWidth().heightIn(min = 18.dp),
                    contentAlignment = Alignment.CenterStart) {
                    Text(if (e.key == "documents") "${e.count} files • ${fmtSize(e.size)}"
                        else "${e.count} video${if (e.count == 1) "" else "s"} • ${fmtSize(e.size)}",
                        color = TextMuted, fontSize = 12.sp,
                        lineHeight = 17.sp, maxLines = 1, minLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
fun FolderDetail(name: String, vids: List<VideoItem>,
                 kindOf: (VideoItem) -> Kind = { Kind.Video },
                 onKindChanged: () -> Unit = {}, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back", tint = TextMain)
            }
            Text(cleanFolderName(name), color = TextMain, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // v2.7.1 (audit): episodes in a mixed folder silently
        // vanished. A folder shows everything inside it.
        VideoGrid(vids, kindOf, onKindChanged)
    }
}

/** Library scan control: notification Pause cancels the scan job. */
object ScanControl {
    @Volatile var job: kotlinx.coroutines.Job? = null
    @Volatile var paused: Boolean = false
}
/** Empty-state shortcuts: a fresh/denied library is never a
 *  dead end — Music, Books and Downloads work without videos. */
@Composable
fun EmptyShortcuts(onMusic: () -> Unit, onBooks: () -> Unit,
                   onDownloads: () -> Unit) {
    Spacer(Modifier.height(22.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (Profile.can("music")) OutlinedButton(modifier = Modifier.heightIn(min = 48.dp), onClick = onMusic,
            shape = RoundedCornerShape(14.dp)) {
            Icon(Icons.Outlined.Headphones, null, tint = Amber,
                modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(Settings.tr("Music", "موسيقى"), color = TextMain) }
        if (Profile.can("books")) OutlinedButton(modifier = Modifier.heightIn(min = 48.dp), onClick = onBooks,
            shape = RoundedCornerShape(14.dp)) {
            Icon(Icons.Outlined.MenuBook, null, tint = Amber,
                modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(Settings.tr("Books", "كتب"), color = TextMain) }
        if (Profile.can("downloads")) OutlinedButton(modifier = Modifier.heightIn(min = 48.dp), onClick = onDownloads,
            shape = RoundedCornerShape(14.dp)) {
            Icon(Icons.Outlined.Download, null, tint = Amber,
                modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(Settings.tr("Downloads", "تحميلات"), color = TextMain) }
    }
}

@Composable
fun LanguagePickerScreen(onPick: (String) -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    Box(Modifier.fillMaxSize().background(Bg)) {
        AnimatedVisibility(visible = shown,
            enter = fadeIn(tween(420, easing = SpecEOut))) {
            Column(Modifier.fillMaxSize()
                .padding(horizontal = 36.dp, vertical = 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.weight(1.15f))
                Text("SeB Player", color = Amber, fontSize = 34.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1)
                Spacer(Modifier.height(14.dp))
                Text("Choose your language", color = TextMain,
                    fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    maxLines = 1)
                Spacer(Modifier.height(4.dp))
                Text("اختر لغتك", color = TextMain, fontSize = 17.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    maxLines = 1)
                Spacer(Modifier.height(16.dp))
                Text("Subtitles default to English. Audio and notifications follow your choice.",
                    color = TextMuted, fontSize = 13.5.sp, lineHeight = 19.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Spacer(Modifier.height(6.dp))
                Text("الترجمة بالإنجليزية افتراضيًا، والصوت والإشعارات حسب اختيارك. تقدر تغيّر أي وقت من الإعدادات.",
                    color = TextMuted, fontSize = 13.5.sp, lineHeight = 20.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Spacer(Modifier.weight(0.85f))
                Button(onClick = { onPick("en") },
                    colors = ButtonDefaults.buttonColors(containerColor = Amber,
                        contentColor = Color.Black),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.widthIn(max = 340.dp).fillMaxWidth()
                        .height(54.dp)) {
                    SebLabel("English", fontSize = 17.sp)
                }
                Spacer(Modifier.height(12.dp))
                Button(onClick = { onPick("ar") },
                    colors = ButtonDefaults.buttonColors(containerColor = Card,
                        contentColor = TextMain),
                    shape = RoundedCornerShape(16.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, GoldBorder),
                    modifier = Modifier.widthIn(max = 340.dp).fillMaxWidth()
                        .height(54.dp)) {
                    SebLabel("العربية", fontSize = 17.sp)
                }
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

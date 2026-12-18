package com.ksra.sebplayer

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * ENTRY — the approved screen (seb-approved-loading / cards / settings).
 *
 * One clip playing full bleed, the SEB / PLAYER wordmark and a thin
 * progress line, then the profiles as cards over the same clip, with a
 * settings button that opens the home screen panel.
 *
 * Geometry is the approved 720 x 1640 render divided by 2 (360dp
 * canvas), routed through [SebMetrics] like every other screen, so it
 * scales with the same factor as the rest of the app.
 */

/**
 * The wordmark face: Syne Medium, the font the approved render used.
 * res/font/syne_medium.ttf ships in this patch.
 */
private val SebEntryDisplay = FontFamily(
    listOf(Font(R.font.syne_medium, FontWeight.Medium)),
)

// ---------------------------------------------------------------- prefs

/**
 * The backdrop clips.
 *
 * [raw] is the order the clips are looked up in res/raw: the names the
 * user's own files are expected to arrive under, one entry per clip, so
 * dropping entry_cinema.mp4 / entry_vinyl.mp4 / entry_shelves.mp4 (or the
 * bare cinema.mp4 / vinyl.mp4 / shelves.mp4) into res/raw is enough — no
 * code change. [asset] is the packaged fallback that already shipped.
 * With neither present the screen sits on its static backdrop instead of
 * a black hole, and nothing else on it changes.
 */
enum class EntryClip(val label: String, val asset: String,
                     val raw: List<String>) {
    Cinema("Cinema", "entry/cinema.mp4",
        listOf("entry_cinema", "cinema", "seb_entry_cinema")),
    Vinyl("Vinyl", "entry/vinyl.mp4",
        listOf("entry_vinyl", "vinyl", "entry_vinyl_shelves",
            "vinyl_shelves", "seb_entry_vinyl")),
    Shelves("Shelves", "entry/shelves.mp4",
        listOf("entry_shelves", "shelves", "entry_books", "books",
            "seb_entry_shelves")),
    Rain("Rain", "entry/rain.mp4",
        listOf("entry_rain", "rain", "seb_entry_rain")),
    Sea("Sea", "entry/sea.mp4",
        listOf("entry_sea", "sea", "seb_entry_sea")),
    Desert("Desert", "entry/desert.mp4",
        listOf("entry_desert", "desert", "seb_entry_desert")),
    Garden("Garden", "entry/garden.mp4",
        listOf("entry_garden", "garden", "seb_entry_garden")),
    Moon("Moon", "entry/moon.mp4",
        listOf("entry_moon", "moon", "seb_entry_moon")),
}

/**
 * One launch scene: its OWN backdrop video, tint and original
 * generated music (chord + melody + tempo) all belong together.
 * No sampled or copyrighted music is bundled; tones are
 * synthesized on device. No procedural shapes are drawn over the
 * video — the scene IS the video.
 */
enum class EntryScene(
    val label: String, val clip: EntryClip, val tintArgb: Int,
    val deepArgb: Int, val notes: List<Double>,
    val melody: List<Double>, val beatSeconds: Double,
    val brightness: Double,
) {
    Library("Warm library", EntryClip.Shelves, 0xFF8A5A2B.toInt(),
        0xFF17100A.toInt(), listOf(146.83, 220.0, 293.66, 369.99),
        listOf(293.66, 369.99, 440.0, 369.99, 329.63, 293.66), 1.15, 0.45),
    Cinema("Late cinema", EntryClip.Cinema, 0xFF7A3B2E.toInt(),
        0xFF120B0D.toInt(), listOf(130.81, 196.0, 261.63, 329.63),
        listOf(261.63, 329.63, 392.0, 329.63, 293.66, 261.63), 1.35, 0.35),
    Vinyl("Vinyl room", EntryClip.Vinyl, 0xFF6B4A7A.toInt(),
        0xFF100C16.toInt(), listOf(174.61, 261.63, 349.23, 440.0),
        listOf(349.23, 440.0, 523.25, 440.0, 392.0, 349.23), 0.95, 0.65),
    Rain("Rain window", EntryClip.Rain, 0xFF35586B.toInt(),
        0xFF081116.toInt(), listOf(164.81, 246.94, 329.63, 493.88),
        listOf(329.63, 493.88, 440.0, 392.0, 329.63, 293.66), 0.80, 0.55),
    Sea("Quiet sea", EntryClip.Sea, 0xFF2E6B66.toInt(),
        0xFF071312.toInt(), listOf(196.0, 293.66, 392.0, 587.33),
        listOf(392.0, 587.33, 523.25, 493.88, 392.0, 329.63), 1.50, 0.40),
    Desert("Desert dusk", EntryClip.Desert, 0xFFA66A35.toInt(),
        0xFF180E07.toInt(), listOf(146.83, 220.0, 349.23, 440.0),
        listOf(349.23, 440.0, 523.25, 466.16, 349.23, 293.66), 1.25, 0.50),
    Garden("Night garden", EntryClip.Garden, 0xFF3F6B45.toInt(),
        0xFF08120B.toInt(), listOf(174.61, 261.63, 392.0, 523.25),
        listOf(523.25, 659.25, 587.33, 523.25, 440.0, 392.0), 0.90, 0.70),
    Moon("Moonlit shelves", EntryClip.Moon, 0xFF53658F.toInt(),
        0xFF090D18.toInt(), listOf(196.0, 246.94, 392.0, 493.88),
        listOf(493.88, 587.33, 659.25, 587.33, 493.88, 392.0), 1.45, 0.38),
}

internal fun EntryScene.localizedLabel(): String = Settings.tr(label, when (this) {
    EntryScene.Library -> "مكتبة دافية"
    EntryScene.Cinema -> "سينما متأخرة"
    EntryScene.Vinyl -> "أوضة الفينيل"
    EntryScene.Rain -> "شباك المطر"
    EntryScene.Sea -> "بحر هادي"
    EntryScene.Desert -> "غروب الصحرا"
    EntryScene.Garden -> "جنينة الليل"
    EntryScene.Moon -> "رفوف القمر"
})

/**
 * Home screen settings, in their own prefs file: nothing here touches
 * Settings.kt, so the rest of the app's settings are untouched.
 */
internal object EntryHome {
    private const val FILE = "seb_entry_home"
    private const val K_CLIP = "clip"
    private const val K_URL = "url"
    private const val K_PIN = "pinned"
    private const val K_MUSIC = "music"
    private const val K_DIM = "dim"
    private const val K_SCENE = "scene"
    private const val K_LAST_SCENE = "last_scene"

    private fun sp(ctx: Context) =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun clip(ctx: Context): EntryClip {
        val key = sp(ctx).getString(K_CLIP, EntryClip.Cinema.name)
        return EntryClip.entries.firstOrNull { it.name == key }
            ?: EntryClip.Cinema
    }

    fun setClip(ctx: Context, clip: EntryClip) {
        sp(ctx).edit().putString(K_CLIP, clip.name).apply()
    }

    fun scene(ctx: Context): EntryScene {
        val key = sp(ctx).getString(K_SCENE, EntryScene.Library.name)
        return EntryScene.entries.firstOrNull { it.name == key }
            ?: EntryScene.Library
    }

    fun setScene(ctx: Context, scene: EntryScene) {
        sp(ctx).edit().putString(K_SCENE, scene.name)
            .putString(K_LAST_SCENE, scene.name).apply()
    }

    /** New scene each cold launch unless pinned; never repeats last. */
    fun launchScene(ctx: Context): EntryScene {
        if (pinned(ctx)) return scene(ctx)
        val last = sp(ctx).getString(K_LAST_SCENE, null)
        val pool = EntryScene.entries.filter { it.name != last }
        val picked = pool[Random.nextInt(pool.size)]
        setScene(ctx, picked)
        return picked
    }

    fun url(ctx: Context): String = sp(ctx).getString(K_URL, "") ?: ""

    fun setUrl(ctx: Context, url: String) {
        sp(ctx).edit().putString(K_URL, url).apply()
    }

    fun pinned(ctx: Context): Boolean = sp(ctx).getBoolean(K_PIN, false)

    fun setPinned(ctx: Context, value: Boolean) {
        sp(ctx).edit().putBoolean(K_PIN, value).apply()
    }

    fun music(ctx: Context): Boolean = sp(ctx).getBoolean(K_MUSIC, true)

    fun setMusic(ctx: Context, value: Boolean) {
        sp(ctx).edit().putBoolean(K_MUSIC, value).apply()
    }

    /** 0 = full brightness, 0.85 = nearly black. */
    fun dim(ctx: Context): Float =
        sp(ctx).getFloat(K_DIM, 0.42f).coerceIn(0f, 0.85f)

    fun setDim(ctx: Context, value: Float) {
        sp(ctx).edit().putFloat(K_DIM, value.coerceIn(0f, 0.85f)).apply()
    }
}

// ---------------------------------------------------------------- model

/**
 * One card on the entry screen. [avatar] is the profile's photo when it
 * has one; otherwise the initial sits on [coverArgb].
 */
internal data class SebEntryCard(
    val key: String,
    val name: String,
    val subtitle: String,
    val coverArgb: Int = 0xFFE8A458.toInt(),
    val avatar: ImageBitmap? = null,
    val locked: Boolean = false,
    val add: Boolean = false,
)


/**
 * Expand to the physical screen edges, escaping the root
 * safe-drawing padding: entry video / profile background must
 * run under the status and navigation bars, otherwise the
 * strips outside the safe area show a different (light) layer
 * as bands at the top and bottom. Content inside pads with the
 * raw inset values (sebRawSafeTop/Bottom), so nothing tappable
 * hides under the bars.
 */
@Composable
internal fun Modifier.sebFullBleed(): Modifier {
    val density = LocalDensity.current
    val insets = WindowInsets.safeDrawing
    val left = insets.getLeft(density, androidx.compose.ui.unit.LayoutDirection.Ltr)
    val top = insets.getTop(density)
    val right = insets.getRight(density, androidx.compose.ui.unit.LayoutDirection.Ltr)
    val bottom = insets.getBottom(density)
    return this.layout { measurable, constraints ->
        val placeable = measurable.measure(
            constraints.copy(
                minWidth = constraints.maxWidth + left + right,
                maxWidth = constraints.maxWidth + left + right,
                minHeight = constraints.maxHeight + top + bottom,
                maxHeight = constraints.maxHeight + top + bottom,
            ))
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable.place(-left, -top)
        }
    }
}

/**
 * Raw safe-area padding for content inside [sebFullBleed]. The root
 * safeDrawingPadding() consumes the insets, so statusBarsPadding()
 * and friends resolve to 0 in here and tappable chrome would sit
 * under the system bars. Reading the raw WindowInsets values (the
 * same way the expansion does) bypasses that consumption.
 */
@Composable
internal fun sebRawSafeTop(): androidx.compose.ui.unit.Dp {
    val density = LocalDensity.current
    return with(density) {
        WindowInsets.safeDrawing.getTop(density).toDp() }
}

@Composable
internal fun sebRawSafeBottom(): androidx.compose.ui.unit.Dp {
    val density = LocalDensity.current
    return with(density) {
        WindowInsets.safeDrawing.getBottom(density).toDp() }
}

// ------------------------------------------------------------- screen

/**
 * @param cards profile cards, in order. The "new profile" card is drawn
 *              after them automatically.
 * @param leaving true while the picker fades out to solid before Home.
 */
@Composable
internal fun SebEntryScreen(
    cards: List<SebEntryCard>,
    motion: SebMotion,
    leaving: Boolean,
    onOpen: (SebEntryCard) -> Unit,
    onAdd: () -> Unit,
    showAdd: Boolean = true,
) {
    val ctx = LocalContext.current
    val m = rememberSebMetrics()
    val enabled = motion.enabled

    var scene by remember { mutableStateOf(EntryHome.launchScene(ctx)) }
    var clip by remember { mutableStateOf(
        if (EntryHome.pinned(ctx)) EntryHome.clip(ctx) else scene.clip) }
    var url by remember { mutableStateOf(EntryHome.url(ctx)) }
    var pinned by remember { mutableStateOf(EntryHome.pinned(ctx)) }
    var music by remember { mutableStateOf(EntryHome.music(ctx)) }
    var dim by remember { mutableStateOf(EntryHome.dim(ctx)) }

    var loaded by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var panelOpen by remember { mutableStateOf(false) }

    // A pasted link is a live preview; it only survives a relaunch when
    // it was pinned.
    LaunchedEffect(scene) {
        Settings.launchSceneTintArgb = scene.tintArgb
    }
    LaunchedEffect(Unit) {
        if (!pinned && url.isNotEmpty()) {
            url = ""
            EntryHome.setUrl(ctx, "")
        }
        if (!enabled) {
            progress = 1f
            loaded = true
            return@LaunchedEffect
        }
        val a = Animatable(0f)
        a.animateTo(1f, tween(7000, easing = LinearEasing)) {
            progress = value
        }
        loaded = true
    }

    // res/raw first, then the packaged asset, then nothing: the
    // screen must never end up on an ExoPlayer pointed at a file that
    // is not there.
    // Remembered: entrySource probes resources/assets and must not
    // run on the main thread on every progress-animation frame.
    val source: Uri? = remember(clip, url) {
        entrySource(ctx, clip, url) }
    val rawTop = sebRawSafeTop()
    val rawBottom = sebRawSafeBottom()

    val leaveT by animateFloatAsState(
        targetValue = if (leaving) 1f else 0f,
        animationSpec = motion.spec(if (enabled) 300 else 0),
        label = "entryLeave",
    )

    BoxWithConstraints(
        Modifier
            .sebFullBleed()
            .fillMaxSize()
            .background(Bg)
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - leaveT }) {
            EntryVideo(source = source)
            if (dim > 0.001f) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = dim))
                )
            }
            // No shapes over the video: each scene has its own clip.
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.62f to Color.Transparent,
                            1f to Color(0xD9050607),
                        )
                    )
            )

            // ---- loading: wordmark + line ----
            val loadA by animateFloatAsState(
                targetValue = if (loaded) 0f else 1f,
                animationSpec = motion.spec(if (enabled) 420 else 0),
                label = "entryLoad",
            )
            if (loadA > 0.01f) {
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = m.dp(30f) + rawBottom)
                        .graphicsLayer { alpha = loadA },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    EntryWordmark(m)
                    Spacer(Modifier.height(m.dp(8f)))
                    Text(scene.localizedLabel(), color = TextMuted,
                        fontSize = m.sp(10f),
                        letterSpacing = if (Settings.isArabic) m.sp(0f)
                            else m.sp(2f),
                        maxLines = 1)
                    Spacer(Modifier.height(m.dp(12f)))
                    EntryProgressLine(progress, m)
                    Spacer(Modifier.height(m.dp(10f)))
                    Text(Settings.tr("Tap to skip", "دوس عشان تعدّي"),
                        color = TextMuted.copy(alpha = 0.75f),
                        fontSize = m.sp(10f), maxLines = 1)
                }
            }

            // ---- profile cards ----
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = m.dp(20f)),
                verticalArrangement = Arrangement.spacedBy(m.dp(14f)),
            ) {
                val headA by animateFloatAsState(
                    targetValue = if (loaded) 1f else 0f,
                    animationSpec = motion.spec(if (enabled) 600 else 0),
                    label = "entryHead",
                )
                if (headA > 0.01f) Column(
                    Modifier.graphicsLayer { alpha = headA }
                        .padding(bottom = m.dp(6f))) {
                    Text(
                        Settings.tr("Who's watching?", "مين بيتفرج؟"),
                        color = TextMain, fontSize = m.sp(30f),
                        fontWeight = FontWeight.Bold, maxLines = 1)
                    Spacer(Modifier.height(m.dp(4f)))
                    Text(
                        Settings.tr("Pick your profile to continue",
                            "اختار بروفايلك عشان تكمل"),
                        color = TextMuted, fontSize = m.sp(14f),
                        maxLines = 1)
                }
                cards.forEachIndexed { index, card ->
                    val appear by animateFloatAsState(
                        targetValue = if (loaded) 1f else 0f,
                        animationSpec = tween(
                            durationMillis = if (enabled) 700 else 0,
                            delayMillis = if (enabled) index * 70 else 0,
                            easing = motion.decelerate,
                        ),
                        label = "entryCard$index",
                    )
                    EntryProfileCard(
                        card = card,
                        appear = appear,
                        enabled = loaded,
                        m = m,
                        motion = motion,
                        onClick = { onOpen(card) },
                    )
                }
                val addAppear by animateFloatAsState(
                    targetValue = if (loaded) 1f else 0f,
                    animationSpec = tween(
                        durationMillis = if (enabled) 700 else 0,
                        delayMillis = if (enabled) cards.size * 70 else 0,
                        easing = motion.decelerate,
                    ),
                    label = "entryCardAdd",
                )
                if (showAdd) EntryNewCard(
                    appear = addAppear,
                    enabled = loaded,
                    m = m,
                    motion = motion,
                    onClick = onAdd,
                )
            }

            if (!loaded) Box(Modifier.fillMaxSize().clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null) { progress = 1f; loaded = true })

            // ---- settings ----
            val chrome by animateFloatAsState(
                targetValue = if (loaded) 1f else 0f,
                animationSpec = motion.spec(if (enabled) 500 else 0),
                label = "entryChrome",
            )
            if (chrome > 0.01f) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = m.dp(14f) + rawTop,
                            end = m.dp(14f))
                ) {
                    EntryGear(
                        alpha = chrome,
                        m = m,
                        onClick = { panelOpen = !panelOpen },
                    )
                }
            }

            val panelT by animateFloatAsState(
                targetValue = if (panelOpen) 1f else 0f,
                animationSpec = motion.spec(if (enabled) 550 else 0),
                label = "entryPanel",
            )
            if (panelOpen) Box(Modifier.fillMaxSize().clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null) { panelOpen = false })
            if (panelT > 0.01f) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = m.dp(50f) + rawTop,
                            end = m.dp(34f))
                        .graphicsLayer {
                            alpha = panelT
                            translationY = (1f - panelT) * -12.dp.toPx()
                        }
                ) {
                    EntrySettingsPanel(
                        m = m,
                        scene = scene,
                        url = url,
                        pinned = pinned,
                        music = music,
                        dim = dim,
                        onScene = {
                            scene = it; clip = it.clip
                            EntryHome.setScene(ctx, it)
                            EntryHome.setClip(ctx, it.clip)
                            // A deliberate pick must survive relaunch:
                            // unpinned launches pick a random scene.
                            pinned = true
                            EntryHome.setPinned(ctx, true)
                            url = ""; EntryHome.setUrl(ctx, "")
                        },
                        onUrl = {
                            url = it
                            EntryHome.setUrl(ctx, it)
                        },
                        onPinned = {
                            pinned = it
                            EntryHome.setPinned(ctx, it)
                            // Pinning must pin THIS scene's clip and
                            // label/music together, never a stale
                            // stored clip under another scene.
                            if (it) {
                                clip = scene.clip
                                EntryHome.setScene(ctx, scene)
                                EntryHome.setClip(ctx, scene.clip)
                            }
                        },
                        onMusic = {
                            music = it
                            EntryHome.setMusic(ctx, it)
                        },
                        onDim = {
                            dim = it
                            EntryHome.setDim(ctx, it)
                        },
                    )
                }
            }

            EntryMusic(scene = scene, music = music)
        }

        // Leave cover: the same solid the PIN scrim ends on, so Home can
        // enter under it without a picker frame flashing.
        if (leaveT > 0f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = leaveT }
                    .background(Color(0xFF060608))
                    .clickable(
                        interactionSource = remember {
                            MutableInteractionSource()
                        },
                        indication = null,
                    ) {}
            )
        }
    }
}

// ------------------------------------------------------------ backdrop

/**
 * Where the backdrop comes from: the pinned link, then res/raw, then the
 * packaged asset. Null means there is nothing to play, and the screen
 * keeps its static backdrop.
 */
private fun entrySource(ctx: Context, clip: EntryClip, url: String): Uri? {
    if (url.isNotBlank())
        return runCatching { Uri.parse(url.trim()) }.getOrNull()
    val id = clip.raw.firstNotNullOfOrNull { name ->
        ctx.resources.getIdentifier(name, "raw", ctx.packageName)
            .takeIf { it != 0 }
    }
    if (id != null)
        return Uri.parse("android.resource://${ctx.packageName}/$id")
    val asset = runCatching {
        ctx.assets.open(clip.asset).use { true }
    }.getOrDefault(false)
    return if (asset) Uri.parse("asset:///${clip.asset}") else null
}

/**
 * Full-bleed clip. RESIZE_MODE_ZOOM crops to fill and keeps the aspect
 * ratio, so the picture is never stretched. Muted: the only sound on
 * this screen is the ambient track.
 *
 * [source] null (no link, no res/raw clip, no packaged asset) draws the
 * static backdrop the screen already had: the same near-black fill, with
 * the cards, wordmark and settings untouched on top of it.
 */
@Composable
private fun EntryVideo(source: Uri?) {
    val ctx = LocalContext.current

    Box(Modifier.fillMaxSize().background(Color(0xFF050607))) {
        if (source == null) {
            // No clip packaged: a warm static backdrop in the app's own
            // language, never a plain near-black screen.
            Box(Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(
                    Color(0xFF241A10), Color(0xFF120D09),
                    Color(0xFF050607)))))
            Box(Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    listOf(Amber.copy(alpha = 0.16f), Color.Transparent))))
            return@Box
        }
        var failed by remember(source) { mutableStateOf(false) }
        if (failed) {
            // Undecodable clip / bad pinned link: warm static
            // backdrop instead of a permanent black shutter.
            Box(Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(
                    Color(0xFF241A10), Color(0xFF120D09),
                    Color(0xFF050607)))))
            return@Box
        }
        val player = remember(source) {
            runCatching {
                ExoPlayer.Builder(ctx.applicationContext).build().apply {
                    setRepeatMode(Player.REPEAT_MODE_ONE)
                    volume = 0f
                    playWhenReady = true
                }
            }.getOrNull()
        } ?: return@Box

        DisposableEffect(player, source) {
            runCatching {
                player.addListener(object : Player.Listener {
                    override fun onPlayerError(
                        error: androidx.media3.common.PlaybackException
                    ) { failed = true }
                })
                player.setMediaItem(MediaItem.fromUri(source))
                player.prepare()
            }.onFailure { failed = true }
            onDispose { runCatching { player.release() } }
        }

        androidx.compose.ui.viewinterop.AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                PlayerView(c).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    this.player = player
                }
            },
            update = { view -> view.player = player },
        )
    }
}

/** Original synthesized music matched to the launch scene: every
 *  scene has its own chord, melody, tempo and brightness. */
@Composable
private fun EntryMusic(scene: EntryScene, music: Boolean) {
    DisposableEffect(scene, music) {
        var track: AudioTrack? = null
        var worker: Thread? = null
        // @Volatile is not applicable to a local variable; an
        // AtomicBoolean gives the worker thread the same visibility.
        val alive = java.util.concurrent.atomic.AtomicBoolean(true)
        if (music) {
            worker = Thread {
                runCatching {
                    val rate = 22050
                    val min = AudioTrack.getMinBufferSize(rate,
                        AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT)
                    val at = AudioTrack.Builder()
                        .setAudioAttributes(AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(
                                AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                        .setAudioFormat(AudioFormat.Builder()
                            .setSampleRate(rate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(
                                AudioFormat.CHANNEL_OUT_MONO).build())
                        .setBufferSizeInBytes(maxOf(min, rate))
                        .setTransferMode(AudioTrack.MODE_STREAM).build()
                    track = at
                    at.setVolume(0.16f); at.play()
                    val buffer = ShortArray(1024)
                    var sample = 0L
                    while (alive.get()) {
                        for (i in buffer.indices) {
                            val t = (sample + i).toDouble() / rate
                            val breathe = 0.72 + 0.28 *
                                sin(2.0 * PI * 0.07 * t)
                            var v = 0.0
                            // Chord pad for this scene.
                            scene.notes.forEachIndexed { n, f ->
                                v += sin(2.0 * PI * f * t + n * 0.7) /
                                    (n + 2.0)
                                // Harmonic sheen, per-scene brightness.
                                v += scene.brightness * 0.22 *
                                    sin(2.0 * PI * f * 2.0 * t + n) /
                                    (n + 2.0)
                            }
                            // This scene's own slow melody: one soft
                            // note per beat, fading in and out so it
                            // never clicks, at the scene's tempo.
                            val beat = (t / scene.beatSeconds).toLong()
                            val phase = (t / scene.beatSeconds) - beat
                            val note = scene.melody[
                                (beat % scene.melody.size).toInt()]
                            val env = sin(PI * phase.coerceIn(0.0, 1.0))
                            v += 0.55 * env * env *
                                sin(2.0 * PI * note * t)
                            buffer[i] = (v * breathe * 4600.0)
                                .toInt().coerceIn(-32767, 32767)
                                .toShort()
                        }
                        sample += buffer.size
                        if (at.write(buffer, 0, buffer.size) < 0) break
                    }
                }
            }.apply { isDaemon = true; start() }
        }
        onDispose {
            alive.set(false)
            runCatching { track?.pause(); track?.flush() }
            runCatching { track?.release() }
            worker?.interrupt()
        }
    }
}

// ------------------------------------------------------------- pieces

@Composable
private fun EntryWordmark(m: SebMetrics) {
    val sebTrack = m.sp(5.5f)
    val playerTrack = m.sp(3.5f)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = "SEB",
            color = TextMain,
            fontFamily = SebEntryDisplay,
            fontWeight = FontWeight.Medium,
            fontSize = m.sp(13f),
            letterSpacing = sebTrack,
            maxLines = 1,
            modifier = Modifier.graphicsLayer {
                translationX = m.dp(5.5f).toPx() / 2f
            },
        )
        Spacer(Modifier.height(m.dp(6f)))
        Text(
            text = "PLAYER",
            color = Amber,
            fontFamily = SebEntryDisplay,
            fontWeight = FontWeight.Medium,
            fontSize = m.sp(6f),
            letterSpacing = playerTrack,
            maxLines = 1,
            modifier = Modifier.graphicsLayer {
                translationX = m.dp(3.5f).toPx() / 2f
            },
        )
    }
}

@Composable
private fun EntryProgressLine(progress: Float, m: SebMetrics) {
    Box(
        Modifier
            .width(m.dp(90f))
            .height(m.hairline)
            .background(Color.White.copy(alpha = 0.15f))
    ) {
        Box(
            Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(m.hairline)
                .background(Amber)
        )
    }
}

@Composable
private fun EntryProfileCard(
    card: SebEntryCard,
    appear: Float,
    enabled: Boolean,
    m: SebMetrics,
    motion: SebMotion,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(m.dp(20f * Settings.shapeFactor))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(m.dp(112f))
            .graphicsLayer {
                alpha = appear
                translationY = (1f - appear) * m.dp(24f).toPx()
            }
            .clip(shape)
            .background(Color(0xB80B0B0F))
            .border(1.dp, Color.White.copy(alpha = 0.12f), shape)
            .sebPress(motion) { if (enabled) onClick() }
            .padding(start = m.dp(18f), end = m.dp(20f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EntryAvatar(card, m)
        Spacer(Modifier.width(m.dp(16f)))
        Column(Modifier.weight(1f)) {
            SebFitText(
                text = card.name,
                maxSize = m.sp(20f),
                color = TextMain,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = if (Settings.isArabic) m.sp(0f) else m.sp(0.1f),
            )
            if (card.subtitle.isNotEmpty()) {
                Spacer(Modifier.height(m.dp(3f)))
                SebFitText(
                    text = card.subtitle,
                    maxSize = m.sp(13f),
                    color = Color.White.copy(alpha = 0.50f),
                    letterSpacing = if (Settings.isArabic) m.sp(0f) else m.sp(0.3f),
                )
            }
        }
        if (card.locked) {
            Spacer(Modifier.width(m.dp(10f)))
            EntryLock(m)
        }
        Spacer(Modifier.width(m.dp(10f)))
        EntryChevron(m)
    }
}

@Composable
private fun EntryAvatar(card: SebEntryCard, m: SebMetrics) {
    val size = m.dp(64f)
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(Color(card.coverArgb)),
        contentAlignment = Alignment.Center,
    ) {
        val avatar = card.avatar
        if (avatar != null) {
            androidx.compose.foundation.Image(
                bitmap = avatar,
                contentDescription = card.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = card.name.trim().take(1).uppercase(),
                color = Color(0xFF1A1108),
                fontWeight = FontWeight.Bold,
                fontSize = m.sp(24f),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun EntryNewCard(
    appear: Float,
    enabled: Boolean,
    m: SebMetrics,
    motion: SebMotion,
    onClick: () -> Unit,
) {
    val radius = m.dp(20f * Settings.shapeFactor)
    Box(
        Modifier
            .fillMaxWidth()
            .height(m.dp(112f))
            .graphicsLayer {
                alpha = appear
                translationY = (1f - appear) * m.dp(24f).toPx()
            }
            .clip(RoundedCornerShape(radius))
            .drawBehind {
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.22f),
                    cornerRadius = CornerRadius(
                        radius.toPx(), radius.toPx()),
                    style = Stroke(
                        width = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(
                            floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                    ),
                )
            }
            .sebPress(motion) { if (enabled) onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(m.dp(18f))) {
                val stroke = 1.2.dp.toPx()
                val c = TextMain.copy(alpha = 0.9f)
                drawLine(c, Offset(0f, size.height / 2f),
                    Offset(size.width, size.height / 2f), stroke,
                    StrokeCap.Round)
                drawLine(c, Offset(size.width / 2f, 0f),
                    Offset(size.width / 2f, size.height), stroke,
                    StrokeCap.Round)
            }
            Spacer(Modifier.width(m.dp(14f)))
            Text(
                text = Settings.tr("NEW PROFILE", "بروفايل جديد"),
                color = TextMain.copy(alpha = 0.88f),
                fontWeight = FontWeight.Medium,
                fontSize = m.sp(13f),
                letterSpacing = if (Settings.isArabic) m.sp(0f)
                    else m.sp(2.2f),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun EntryChevron(m: SebMetrics) {
    Canvas(Modifier.size(m.dp(14f))) {
        val stroke = 1.8.dp.toPx()
        val c = TextMain.copy(alpha = 0.65f)
        val w = size.width
        val h = size.height
        val tipX = if (Settings.isArabic) w * 0.15f else w * 0.85f
        val tailX = if (Settings.isArabic) w * 0.75f else w * 0.25f
        drawLine(c, Offset(tailX, h * 0.15f),
            Offset(tipX, h * 0.5f), stroke, StrokeCap.Round)
        drawLine(c, Offset(tipX, h * 0.5f),
            Offset(tailX, h * 0.85f), stroke, StrokeCap.Round)
    }
}

@Composable
private fun EntryLock(m: SebMetrics) {
    Canvas(Modifier.size(m.dp(18f))) {
        val stroke = 1.2.dp.toPx()
        val c = Amber.copy(alpha = 0.9f)
        val bodyTop = size.height * 0.45f
        drawRoundRect(
            color = c,
            topLeft = Offset(size.width * 0.12f, bodyTop),
            size = androidx.compose.ui.geometry.Size(
                size.width * 0.76f, size.height * 0.48f),
            cornerRadius = CornerRadius(1.5.dp.toPx()),
            style = Stroke(width = stroke),
        )
        drawArc(
            color = c,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(size.width * 0.26f,
                size.height * 0.10f),
            size = androidx.compose.ui.geometry.Size(
                size.width * 0.48f, size.height * 0.60f),
            style = Stroke(width = stroke),
        )
    }
}

@Composable
private fun EntryGear(alpha: Float, m: SebMetrics, onClick: () -> Unit) {
    Box(
        Modifier
            .size(m.dp(48f))
            .graphicsLayer { this.alpha = alpha }
            .sebModePress(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(m.dp(21f))) {
            val radius = size.minDimension / 2f
            drawCircle(color = Color(0x800A0A0A), radius = radius)
            drawCircle(
                color = Color.White.copy(alpha = 0.12f),
                radius = radius,
                style = Stroke(width = 1.dp.toPx()),
            )
            val ring = radius * 0.40f
            val c = TextMain.copy(alpha = 0.92f)
            drawCircle(color = c, radius = ring,
                style = Stroke(width = 1.3.dp.toPx()))
            for (i in 0 until 8) {
                val a = (i * 45f) * (Math.PI / 180f)
                val cx = kotlin.math.cos(a).toFloat()
                val sy = kotlin.math.sin(a).toFloat()
                drawLine(
                    color = c,
                    start = Offset(center.x + cx * ring * 1.25f,
                        center.y + sy * ring * 1.25f),
                    end = Offset(center.x + cx * ring * 1.85f,
                        center.y + sy * ring * 1.85f),
                    strokeWidth = 1.3.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

// ------------------------------------------------------------ settings

@Composable
private fun EntrySettingsPanel(
    m: SebMetrics,
    scene: EntryScene,
    url: String,
    pinned: Boolean,
    music: Boolean,
    dim: Float,
    onScene: (EntryScene) -> Unit,
    onUrl: (String) -> Unit,
    onPinned: (Boolean) -> Unit,
    onMusic: (Boolean) -> Unit,
    onDim: (Float) -> Unit,
) {
    var pickerOpen by remember { mutableStateOf(false) }
    var link by remember(url) { mutableStateOf(url) }

    // Commit the pasted link after a short pause, so the player is not
    // rebuilt on every keystroke.
    LaunchedEffect(link) {
        if (link != url) {
            delay(800)
            onUrl(link)
        }
    }

    Column(
        Modifier
            .width(m.dp(296f))
            .heightIn(max = m.dp(620f))
            .verticalScroll(rememberScrollState())
            .clip(RoundedCornerShape(m.dp(17f)))
            .background(Color(0xF00C0C10))
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.12f),
                shape = RoundedCornerShape(m.dp(17f)),
            )
            .padding(horizontal = m.dp(18f), vertical = m.dp(16f))
    ) {
        Text(
            text = Settings.tr("HOME SCREEN", "الشاشة الرئيسية"),
            color = TextMain.copy(alpha = 0.72f),
            fontWeight = FontWeight.Medium,
            fontSize = m.sp(10f),
            letterSpacing = if (Settings.isArabic) m.sp(0f) else m.sp(3.2f),
            maxLines = 1,
        )
        Spacer(Modifier.height(m.dp(10f)))
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Color.White.copy(alpha = 0.12f))
        )
        Spacer(Modifier.height(m.dp(8f)))

        EntryPanelRow(label = Settings.tr("Background scene", "مشهد الخلفية"), m = m) {
            Row(
                Modifier
                    .height(m.dp(36f))
                    .clip(RoundedCornerShape(m.dp(8f)))
                    .background(Amber.copy(alpha = 0.30f))
                    .sebModePress { pickerOpen = !pickerOpen }
                    .padding(horizontal = m.dp(9f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = scene.localizedLabel(),
                    color = TextMain,
                    fontSize = m.sp(11f),
                    maxLines = 1,
                )
                Spacer(Modifier.width(m.dp(7f)))
                EntryPanelChevron(up = pickerOpen, m = m)
            }
        }

        if (pickerOpen) {
            EntryScene.entries.forEach { option ->
                val selected = option == scene
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(m.dp(40f))
                        .clip(RoundedCornerShape(m.dp(8f)))
                        .sebModePress {
                            pickerOpen = false
                            link = ""
                            onScene(option)
                        }
                        .padding(horizontal = m.dp(6f)),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = option.localizedLabel(),
                        color = if (selected) Amber
                        else TextMain.copy(alpha = 0.72f),
                        fontSize = m.sp(12f),
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.height(m.dp(4f)))
        }

        EntryPanelRow(label = Settings.tr("Video link", "لينك فيديو"), m = m) { Spacer(Modifier.width(1.dp)) }
        Box(
            Modifier
                .fillMaxWidth()
                .height(m.dp(34f))
                .clip(RoundedCornerShape(m.dp(8f)))
                .background(Color.White.copy(alpha = 0.06f))
                .padding(horizontal = m.dp(10f)),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (link.isEmpty()) {
                Text(
                    text = Settings.tr("Paste a link...", "الصق لينك..."),
                    color = Color.White.copy(alpha = 0.40f),
                    fontSize = m.sp(11f),
                    maxLines = 1,
                )
            }
            BasicTextField(
                value = link,
                onValueChange = { link = it },
                singleLine = true,
                textStyle = TextStyle(
                    color = TextMain,
                    fontSize = m.sp(11f),
                ),
                cursorBrush = SolidColor(Amber),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        EntryPanelRow(label = Settings.tr("Pin this scene", "ثبّت المشهد ده"),
            sub = Settings.tr("Keeps it on every launch",
                "يفضل ثابت كل مرة تفتح"), m = m) {
            EntryToggle(checked = pinned, m = m, onChange = onPinned)
        }

        EntryPanelRow(label = Settings.tr("Music", "الموسيقى"),
            sub = Settings.tr("Ambient, low volume", "هادية، صوت واطي"),
            m = m) {
            EntryToggle(checked = music, m = m, onChange = onMusic)
        }

        EntryPanelRow(label = Settings.tr("Dim", "التعتيم"), m = m) {
            EntrySlider(
                value = (dim / 0.85f).coerceIn(0f, 1f),
                m = m,
                onChange = { onDim(it * 0.85f) },
                modifier = Modifier.width(m.dp(150f)),
            )
        }
    }
}

@Composable
private fun EntryPanelRow(
    label: String,
    m: SebMetrics,
    sub: String? = null,
    trailing: @Composable () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(m.dp(44f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                color = TextMain,
                fontSize = m.sp(13f),
                maxLines = 1,
            )
            if (sub != null) {
                Spacer(Modifier.height(m.dp(2f)))
                Text(
                    text = sub,
                    color = TextMuted.copy(alpha = 0.70f),
                    fontSize = m.sp(9f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing()
    }
}

@Composable
private fun EntryToggle(
    checked: Boolean,
    m: SebMetrics,
    onChange: (Boolean) -> Unit,
) {
    val t by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = tween(180),
        label = "entryToggle",
    )
    val width = m.dp(34f)
    val height = m.dp(20f)
    val thumb = m.dp(16f)
    Box(
        Modifier
            .width(m.dp(48f))
            .height(m.dp(40f))
            .sebModePress { onChange(!checked) },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .width(width)
                .height(height)
                .clip(RoundedCornerShape(height / 2))
                .background(Color.White.copy(alpha = 0.15f)
                    .let { base ->
                        androidx.compose.ui.graphics.lerp(base, Amber, t)
                    })
        ) {
            Box(
                Modifier
                    .offset(x = m.dp(2f) + (width - thumb - m.dp(4f)) * t,
                        y = m.dp(2f))
                    .size(thumb)
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}

@Composable
private fun EntrySlider(
    value: Float,
    m: SebMetrics,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.height(m.dp(24f))) {
        val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        Box(
            Modifier
                .fillMaxWidth()
                .height(m.dp(24f))
                .pointerInput(widthPx) {
                    detectTapGestures { pos ->
                        onChange((pos.x / widthPx).coerceIn(0f, 1f))
                    }
                }
                .pointerInput(widthPx) {
                    detectHorizontalDragGestures { change, _ ->
                        onChange((change.position.x / widthPx)
                            .coerceIn(0f, 1f))
                    }
                }
        ) {
            Canvas(Modifier.fillMaxWidth().height(m.dp(24f))) {
                val y = size.height / 2f
                val stroke = 1.2.dp.toPx()
                val v = value.coerceIn(0f, 1f)
                drawLine(
                    color = Color.White.copy(alpha = 0.18f),
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = Amber,
                    start = Offset(0f, y),
                    end = Offset(size.width * v, y),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
                drawCircle(
                    color = Color.White,
                    radius = 4.dp.toPx(),
                    center = Offset(size.width * v, y),
                )
            }
        }
    }
}

@Composable
private fun EntryPanelChevron(up: Boolean, m: SebMetrics) {
    Canvas(Modifier.size(m.dp(9f))) {
        val stroke = 1.3.dp.toPx()
        val c = TextMain.copy(alpha = 0.8f)
        val w = size.width
        val h = size.height
        if (up) {
            drawLine(c, Offset(w * 0.1f, h * 0.72f),
                Offset(w * 0.5f, h * 0.3f), stroke, StrokeCap.Round)
            drawLine(c, Offset(w * 0.5f, h * 0.3f),
                Offset(w * 0.9f, h * 0.72f), stroke, StrokeCap.Round)
        } else {
            drawLine(c, Offset(w * 0.1f, h * 0.28f),
                Offset(w * 0.5f, h * 0.7f), stroke, StrokeCap.Round)
            drawLine(c, Offset(w * 0.5f, h * 0.7f),
                Offset(w * 0.9f, h * 0.28f), stroke, StrokeCap.Round)
        }
    }
}

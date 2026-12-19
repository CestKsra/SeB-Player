package com.ksra.sebplayer

import android.app.PictureInPictureParams
import android.app.PendingIntent
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.widget.Toast
import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.ui.graphics.Brush
import kotlin.math.sin
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

class PlayerActivity : ComponentActivity() {
    private var controllerFuture: ListenableFuture<MediaController>? = null
    var controller: MediaController? = null
    private val pipState = mutableStateOf(false)
    // Queue as state so onNewIntent (new video tapped while this
    // activity is in PiP / backgrounded, singleTop) actually loads
    // instead of showing the old video.
    private val queueUris = mutableStateOf<List<String>>(emptyList())
    private val queueTitles = mutableStateOf<List<String>>(emptyList())
    private val queueKinds = mutableStateOf<List<String>>(emptyList())
    private val queueIndex = mutableIntStateOf(0)
    private val queueSeq = mutableIntStateOf(0)
    private val vaultPlayback = mutableStateOf(false)
    // Custom rotation transition (v2.5.6): OEM ROMs ignore
    // ROTATION_ANIMATION_SEAMLESS, so we animate it ourselves —
    // a half-res PixelCopy snapshot of the window rotates/scales/
    // fades over the already-relayouted live content.
    private var lastOrientation = android.content.res.Configuration.ORIENTATION_UNDEFINED
    private val rotationSnapshot = mutableStateOf<android.graphics.Bitmap?>(null)
    private val rotationDir = mutableIntStateOf(1)
    private val rotationTick = mutableIntStateOf(0)

    private fun readQueue(intent: Intent) {
        queueUris.value = intent.getStringArrayListExtra("uris") ?: arrayListOf()
        queueTitles.value = intent.getStringArrayListExtra("titles") ?: arrayListOf()
        queueKinds.value = intent.getStringArrayListExtra("kinds") ?: arrayListOf()
        queueIndex.intValue = intent.getIntExtra("index", 0)
        // Vault item: explicit flag, or a path inside Vault storage.
        vaultPlayback.value = intent.getBooleanExtra("vault", false) ||
            queueUris.value.any { it.contains("/vault/") || it.contains("/vault_play/") }
        queueSeq.intValue++
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasExtra("uris")) {
            readQueue(intent)
            if (vaultPlayback.value)
                window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            else
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching {
            val lp = window.attributes
            lp.rotationAnimation =
                WindowManager.LayoutParams.ROTATION_ANIMATION_SEAMLESS
            window.attributes = lp
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        CrashLog.install(this)
        runCatching { Settings.init(this) }
            .onFailure { CrashLog.record(this, "player-settings", it) }
        runCatching { Achievements.ensureSeeded(this) }
            .onFailure { CrashLog.record(this, "player-achievements", it) }
        readQueue(intent)
        onBackPressedDispatcher.addCallback(this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() { exitToHome() }
            })
        // Screenshots blocked during Vault playback only.
        if (vaultPlayback.value)
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        lastOrientation = resources.configuration.orientation
        setContent {
            // RTL/font-scale/shape wrapper around the player UI
            // only; playback/render path below is untouched.
            SebActivityTheme(background = Color.Black) {
                Box(Modifier.fillMaxSize()) {
                    PlayerScreen(queueUris.value, queueTitles.value, queueIndex.intValue,
                        pipState.value, kinds = queueKinds.value, queueSeq = queueSeq.intValue,
                        vault = vaultPlayback.value,
                        onController = { controller = it },
                        onBack = { exitToHome() },
                        onPip = { enterPip() }, onRefreshPip = { refreshPipParams() },
                        pipSupported = pipSupported())
                    RotationOverlay(rotationSnapshot.value, rotationDir.intValue,
                        rotationTick.intValue) {
                        rotationSnapshot.value?.recycle()
                        rotationSnapshot.value = null
                    }
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val newOrientation = newConfig.orientation
        val changed = newOrientation != lastOrientation &&
            newOrientation != android.content.res.Configuration.ORIENTATION_UNDEFINED &&
            lastOrientation != android.content.res.Configuration.ORIENTATION_UNDEFINED
        lastOrientation = newOrientation
        // Rotation feedback is cheap and always shown (weak-device
        // animation reduction must not make rotation look broken).
        if (!changed || isInPictureInPictureMode) return
        @Suppress("DEPRECATION")
        rotationDir.intValue = when (windowManager.defaultDisplay.rotation) {
            android.view.Surface.ROTATION_90 -> 1
            android.view.Surface.ROTATION_270 -> -1
            else -> if (newOrientation ==
                android.content.res.Configuration.ORIENTATION_LANDSCAPE) 1 else -1
        }
        // v2.5.7: NO PixelCopy. Window PixelCopy misses the
        // SurfaceView video layer (black snapshot) and ran after
        // relayout, so the v2.5.6 overlay was invisible/black.
        // The overlay below is a visible gold sweep + rotating
        // mark that never covers the video with a black veil.
        rotationSnapshot.value = null
        rotationTick.intValue++
    }

    companion object {
        var activeController: MediaController? = null
        /** True while the player UI is foreground. PlaybackService
         *  holds achievement credit back while this is set so an
         *  unlock toast never lands over the video. */
        @Volatile var foreground: Boolean = false
        // Watched-credit deferred until exit (same reason).
        private val pendingWatched =
            mutableListOf<Triple<String, String?, String>>()
        fun deferWatched(mediaId: String, kind: String?, title: String) {
            synchronized(pendingWatched) {
                pendingWatched += Triple(mediaId, kind, title) }
        }
        fun flushWatched(ctx: Context) {
            val items = synchronized(pendingWatched) {
                pendingWatched.toList().also { pendingWatched.clear() } }
            for ((id, kind, title) in items) {
                if (kind != null) Achievements.recordWatched(ctx, id, kind)
                else Achievements.recordWatchedGuess(ctx, id, title, 0)
            }
        }
    }

    override fun onResume() { super.onResume(); foreground = true }
    override fun onPause() { foreground = false; super.onPause() }

    /** Exiting the player to any in-app page stops playback fully.
     *  Background playback is only for leaving the app / screen off /
     *  PiP (see onStop), never for navigating inside SeB. */
    /**
     * Exit to Home without the squashed middle-band / 90-degree
     * Home: MainActivity is locked portrait in the manifest, so
     * Home is measured/laid out in portrait from its first frame
     * regardless of the player's orientation. Do NOT request
     * PORTRAIT here then finish() immediately — that raced the
     * finish and Home could still inherit the player's landscape
     * bounds for a frame. Just finish; the fade hides the
     * player's own rotation back.
     */
    fun exitToHome() {
        // Achievement credit lands now, on Home — never over video.
        flushWatched(this)
        // Drop the video surface BEFORE finish():
        // a live landscape SurfaceView layer was the strip ghost
        // left over Home during the transition.
        runCatching { (controller ?: activeController)
            ?.clearVideoSurface() }
        stopPlayback()
        finish()
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                overrideActivityTransition(
                    android.app.Activity.OVERRIDE_TRANSITION_CLOSE,
                    android.R.anim.fade_in, android.R.anim.fade_out)
            } else {
                @Suppress("DEPRECATION")
                overridePendingTransition(
                    android.R.anim.fade_in, android.R.anim.fade_out)
            }
        }
    }

    fun stopPlayback() {
        (controller ?: activeController)?.let {
            saveNow(this, it)
            it.pause()
            it.stop()
            it.clearMediaItems()
        }
    }

    fun pipSupported(): Boolean {
        if (Build.VERSION.SDK_INT < 26) return false
        if (!packageManager.hasSystemFeature(
                android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) return false
        return try {
            val appOps = getSystemService(android.app.AppOpsManager::class.java)
            val mode = if (Build.VERSION.SDK_INT >= 29)
                appOps.unsafeCheckOpNoThrow(
                    android.app.AppOpsManager.OPSTR_PICTURE_IN_PICTURE,
                    android.os.Process.myUid(), packageName)
            else @Suppress("DEPRECATION") appOps.checkOpNoThrow(
                android.app.AppOpsManager.OPSTR_PICTURE_IN_PICTURE,
                android.os.Process.myUid(), packageName)
            mode == android.app.AppOpsManager.MODE_ALLOWED
        } catch (e: Exception) { false }
    }

    override fun onDestroy() {
        if (isFinishing && !isInPictureInPictureMode) stopPlayback()
        super.onDestroy()
    }

    private fun pipParams(): PictureInPictureParams {
        val vs = controller?.videoSize
        var w = vs?.width ?: 16; var h = vs?.height ?: 9
        if (w <= 0 || h <= 0) { w = 16; h = 9 }
        // Android PiP aspect limits: 0.418 .. 2.39
        val ratio = (w.toFloat() / h).coerceIn(0.42f, 2.38f)
        val b = PictureInPictureParams.Builder()
            .setAspectRatio(Rational((ratio * 100).toInt(), 100))
        if (Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(Settings.pipOn)
        val playing = controller?.isPlaying == true
        val intent = Intent(this, PipReceiver::class.java).setAction("com.ksra.sebplayer.PIP_TOGGLE")
        val pi = PendingIntent.getBroadcast(this, 1, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        b.setActions(listOf(RemoteAction(
            Icon.createWithResource(this,
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play),
            if (playing) "Pause" else "Play", if (playing) "Pause" else "Play", pi)))
        return b.build()
    }

    fun refreshPipParams() {
        try { setPictureInPictureParams(pipParams()) } catch (e: Exception) { }
    }

    private fun enterPip() {
        if (!Settings.pipOn) {
            Toast.makeText(this,
                "Mini mode is off. Turn on Picture in picture in Settings.",
                Toast.LENGTH_LONG).show()
            return
        }
        try {
            val ok = enterPictureInPictureMode(pipParams())
            if (!ok) Toast.makeText(this,
                "Mini mode was blocked. Allow Picture-in-picture for SeB Player in phone Settings > Apps.",
                Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this,
                "Mini mode is not available on this phone, or Picture-in-picture is turned off for SeB Player in phone Settings > Apps.",
                Toast.LENGTH_LONG).show()
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // API 31+ auto-enter handles this; manual only below, and never toast here.
        if (controller?.isPlaying == true && Settings.pipOn &&
            Build.VERSION.SDK_INT < 31) {
            try { enterPictureInPictureMode(pipParams()) } catch (e: Exception) { }
        }
    }

    override fun onPictureInPictureModeChanged(inPip: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(inPip, newConfig)
        pipState.value = inPip
    }

    override fun onStop() {
        super.onStop()
        if (isInPictureInPictureMode) return // mini window keeps playing
        if (isFinishing) {
            // Back / close button -> back to an in-app page: stop fully.
            stopPlayback()
            return
        }
        // Home button, recents, or screen off: background playback
        // (Settings > Background play, on by default) with notification.
        (controller ?: activeController)?.let {
            saveNow(this, it)
            if (!Settings.backgroundPlay) it.pause()
        }
    }
}

/**
 * Visible rotation transition: the pre-rotation window snapshot
 * rotates into place while scaling down and fading out over the
 * live (already relayouted) player. Falls back to a black
 * rotate/fade veil if PixelCopy failed. Weak-device safe: one
 * half-res bitmap, one 420ms tween, no per-frame allocation.
 */
@Composable
fun RotationOverlay(
    snapshot: android.graphics.Bitmap?, dir: Int, tick: Int,
    onDone: () -> Unit
) {
    if (tick == 0) return
    val progress = remember(tick) { Animatable(0f) }
    LaunchedEffect(tick) {
        progress.snapTo(0f)
        progress.animateTo(1f, tween(
            if (Settings.animationsOn) 420 else 0,
            easing = androidx.compose.animation.core.FastOutSlowInEasing))
        onDone()
    }
    val p = progress.value
    if (p >= 1f) return
    // Visible on every phone: a translucent gold sweep travels in
    // the rotation direction while a ring + play mark rotates into
    // place and fades. Video stays visible underneath (no black
    // veil, no snapshot), pointer input is never blocked.
    // v2.6.6: NO rotated full-screen layer — the rotated gold
    // gradient looked like the video itself was skewed into a
    // trapezoid in landscape (Shehab's v2.6.5 video). Only the
    // small center ring animates; picture stays rectangular.
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.align(Alignment.Center).graphicsLayer {
            rotationZ = dir * 90f * (1f - p)
            val sc = 0.8f + 0.2f * p
            scaleX = sc; scaleY = sc
            alpha = (1f - p).coerceIn(0f, 1f)
        }.size(96.dp).clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.45f))
            .border(2.dp, Amber.copy(alpha = 0.9f), CircleShape),
            contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.PlayArrow, null, tint = Amber,
                modifier = Modifier.size(40.dp))
        }
    }
}

fun saveNow(ctx: Context, player: Player) {
    val item = player.currentMediaItem ?: return
    val uri = item.mediaId
    Store.saveProgress(ctx, uri, player.currentPosition, player.duration,
        item.mediaMetadata.title?.toString() ?: "")
}

/**
 * Caption size migration v2 (v2.7.0): 15sp was the old persisted
 * default, too small. The v1 one-time flag was set unconditionally
 * on first player open, so a stored 15 could survive it forever
 * (Shehab still saw 15sp in the v2.6.9 trial). V2 ignores the old
 * flag: an exact-15 with no explicit user-choice marker is the
 * untouched old default and becomes 18; any other value, and a
 * 15 the user deliberately picked (marker written when the size
 * slider is released), is respected. Pure + unit-tested.
 */
fun migratedCaptionSize(storedSp: Float, userChosen: Boolean,
                        alreadyMigratedV2: Boolean): Float =
    if (!userChosen && !alreadyMigratedV2 &&
        storedSp == SubtitleSizeDefault.OLD_DEFAULT_SP)
        SubtitleSizeDefault.NEW_DEFAULT_SP else storedSp


/**
 * Visible-frame proof (v2.7.2, black-picture root cause).
 *
 * v2.7.1 diagnostics said firstFrame=true, surface=false while
 * Shehab saw black with audio: a frame had rendered to an EARLIER
 * surface, the surface was then lost (rotation / background / PiP /
 * decoder-rebuild rebind while the surface was invalid — the
 * MediaController then believes the same SurfaceView is already
 * set and never re-sends it to the session), and every guard kept
 * trusting the stale first-frame flag forever. Poster gone,
 * watchdog satisfied, black forever.
 *
 * Proof of a VISIBLE picture is therefore a conjunction, never a
 * single flag: surface attached + valid non-zero size + a frame
 * rendered AFTER that attach — or, after a rebind (ExoPlayer does
 * not re-fire onRenderedFirstFrame for the same item), attached +
 * valid + position advancing sustained while a frame has rendered
 * for this media before. Surface loss voids proof immediately.
 *
 * That conjunction is only PROVISIONAL ([VisibleFrameTracker.proof]):
 * it still cannot see a decoder presenting uniform black frames, or
 * a zoom/filter layer blanking the surface on a weak ROM, with the
 * surface attached and firstFrame long since fired. Definitive
 * proof ([VisibleFrameTracker.pixelProof]) additionally needs a
 * PixelCopy sample of the SurfaceView centre that is not uniform
 * black. Sustained uniform-black or bit-identical (frozen) samples
 * while position advances declare a suspect and void provisional
 * proof, feeding the same watchdog ladder (rebind -> recreate ->
 * software -> honest error). A single black sample never does: dark
 * scenes, fades and black frames are legitimate pictures, so black
 * must be near-uniform AND sustained (8s, 16s HDR, 3s while a
 * zoom/filter layer that can blank the surface is active), and a
 * non-black frozen frame is capped at rebind/recreate then accepted
 * as a static scene — never software/error for a visible picture.
 * PixelCopy unavailable (Vault FLAG_SECURE, repeated copy errors)
 * falls back to provisional proof, logged, never silently claimed
 * as pixel proof. Pure + unit-tested; the composable owns
 * callbacks/timing/sampling.
 */
enum class PixelVerdict { UNKNOWN, VISIBLE, BLACK, UNAVAILABLE }
enum class VisibleSuspect { NONE, BLACK, FROZEN }

data class PixelSampleStats(
    val meanLuma: Float, val stdLuma: Float,
    val brightFraction: Float, val hash: Long)

/** Centre-region sample statistics. [pixels] is a small downscaled
 *  PixelCopy (48x27), so this is ~1.3k pixels at most every 900ms. */
fun pixelSampleStats(pixels: IntArray): PixelSampleStats {
    if (pixels.isEmpty()) return PixelSampleStats(0f, 0f, 0f, 0L)
    var sum = 0L; var sumSq = 0L; var bright = 0
    var hash = -3750763034362895579L // FNV-1a 64 offset basis
    for (px in pixels) {
        val luma = (299 * ((px shr 16) and 0xFF) +
            587 * ((px shr 8) and 0xFF) +
            114 * (px and 0xFF)) / 1000
        sum += luma; sumSq += luma.toLong() * luma
        if (luma > 48) bright++
        hash = (hash xor (luma shr 3).toLong()) * 1099511628211L
    }
    val n = pixels.size.toDouble()
    val mean = sum / n
    val variance = (sumSq / n - mean * mean).coerceAtLeast(0.0)
    return PixelSampleStats(mean.toFloat(),
        kotlin.math.sqrt(variance).toFloat(),
        bright.toFloat() / pixels.size, hash)
}

/** Uniform black only: a dim scene with any structure, a small
 *  bright logo on black, or HDR tone values with variance all read
 *  VISIBLE. Only a flat, near-zero field is BLACK. */
fun classifyPixelSample(s: PixelSampleStats): PixelVerdict =
    if (s.meanLuma <= 12f && s.stdLuma <= 6f &&
        s.brightFraction < 0.002f) PixelVerdict.BLACK
    else PixelVerdict.VISIBLE
class VisibleFrameTracker {
    var mediaId: String = ""; private set
    /** Which view type is drawing: proof/pixels from the other
     *  path prove nothing after a switch. */
    var renderPath: RenderPath = RenderPath.SURFACE_VIEW; private set
    var attached: Boolean = false; private set
    var width: Int = 0; private set
    var height: Int = 0; private set
    var attachSeq: Int = 0; private set
    var frameAfterAttach: Boolean = false; private set
    var frameEver: Boolean = false; private set
    var proof: Boolean = false; private set
    var rebinds: Int = 0; private set
    // PixelCopy tier (see class doc). pixelVisible = a non-black
    // sample in the CURRENT attach epoch; suspect = sustained
    // black/frozen samples voiding provisional proof.
    var pixelVerdict: PixelVerdict = PixelVerdict.UNKNOWN; private set
    var pixelVisible: Boolean = false; private set
    var pixelUnavailable: Boolean = false; private set
    var suspect: VisibleSuspect = VisibleSuspect.NONE; private set
    var suspectSinceMs: Long = 0L; private set
    var pixelSamples: Int = 0; private set
    var pixelErrors: Int = 0; private set
    var lastPixelMean: Float = -1f; private set
    var lastPixelStd: Float = -1f; private set
    private var lostAtMs: Long = 0L
    private var attachedAtMs: Long = 0L
    private var advancingSinceMs: Long = 0L
    private var lastPosMs: Long = -1L
    private var blackSinceMs: Long = -1L
    private var blackStartPosMs: Long = 0L
    private var frozenHash: Long = 0L
    private var frozenSinceMs: Long = -1L
    private var frozenStartPosMs: Long = 0L
    private var staticAcceptedHash: Long? = null
    private var lastSampleAtMs: Long = 0L
    private var lastSamplePosMs: Long = -1L
    private var consecutivePixelErrors: Int = 0

    val validSize: Boolean get() = width > 0 && height > 0
    /** Definitive: provisional proof + non-black pixels this epoch. */
    val pixelProof: Boolean get() = proof && pixelVisible
    /** What the watchdog trusts: provisional proof not voided by a
     *  sustained black/frozen suspect. */
    val effectiveProof: Boolean get() = proof && suspect ==
        VisibleSuspect.NONE
    /** Black samples are accumulating but not yet sustained. */
    val blackPending: Boolean get() = blackSinceMs >= 0L

    /** New epoch/media: old pixels prove nothing. Unavailable is a
     *  device/window property, so it survives epochs (slow retry in
     *  the sampler clears it on the first successful copy). */
    private fun resetPixelEpoch() {
        pixelVisible = false; suspect = VisibleSuspect.NONE
        suspectSinceMs = 0L; blackSinceMs = -1L; frozenSinceMs = -1L
        frozenHash = 0L; staticAcceptedHash = null
        lastSampleAtMs = 0L; lastSamplePosMs = -1L
        if (!pixelUnavailable) pixelVerdict = PixelVerdict.UNKNOWN
    }

    fun onMedia(id: String) {
        if (id.isBlank() || id == mediaId) return
        mediaId = id
        frameEver = false; frameAfterAttach = false; proof = false
        rebinds = 0; advancingSinceMs = 0L; lastPosMs = -1L
        resetPixelEpoch()
        // A surface already attached stays attached for the new
        // item, but its old frames prove nothing for this one.
        if (attached && validSize) attachSeq++
    }

    /** surfaceCreated/surfaceChanged. A resize of a live surface
     *  keeps proof; a (re)created surface starts a new epoch. */
    fun onSurfaceAttached(w: Int, h: Int, nowMs: Long) {
        val wasUsable = attached && validSize
        attached = true; width = w; height = h
        if (validSize && !wasUsable) {
            attachSeq++; attachedAtMs = nowMs
            frameAfterAttach = false; proof = false
            advancingSinceMs = 0L; lastPosMs = -1L
            resetPixelEpoch()
        }
    }

    fun onSurfaceLost(nowMs: Long) {
        attached = false; width = 0; height = 0
        frameAfterAttach = false; proof = false
        lostAtMs = nowMs; advancingSinceMs = 0L; lastPosMs = -1L
        resetPixelEpoch()
    }

    /** Decoder rebuilt: old decoder frames prove nothing, and the
     *  surface must be re-bound to the new player instance. */
    fun onDecoderRebuild(nowMs: Long) {
        frameEver = false; frameAfterAttach = false; proof = false
        advancingSinceMs = 0L; lastPosMs = -1L
        resetPixelEpoch()
        if (attached && validSize) { attachSeq++; attachedAtMs = nowMs }
    }

    fun onFirstFrame(id: String,
                     serviceSurfaceAttached: Boolean = true) {
        if (id.isBlank() || id != mediaId) return
        frameEver = true
        // The frame may have rendered to an EARLIER surface while
        // the service currently has none (the v2.7.1 black case:
        // firstFrame=true, surface=false). UI-side attachment
        // alone must not turn that into proof.
        if (attached && validSize && serviceSurfaceAttached) {
            frameAfterAttach = true
            // A frame rendered into sustained black pixels is not
            // proof of a picture, whatever the decoder claims.
            if (suspect != VisibleSuspect.BLACK) proof = true
        }
    }

    fun noteRebind() { rebinds++ }

    /** Render-path switch: a brand-new view/surface epoch. Old
     *  frames and pixels are void; frameEver survives (the media
     *  has rendered before, so advancing position on the new path
     *  can re-prove provisionally while pixels are sampled). */
    fun onRenderPath(path: RenderPath, nowMs: Long) {
        if (path == renderPath && attached) {
            // Same-path recreate still starts a fresh epoch.
            attachSeq++; attachedAtMs = nowMs
        } else {
            renderPath = path
            attached = false; width = 0; height = 0
            attachSeq++; attachedAtMs = nowMs; lostAtMs = nowMs
        }
        frameAfterAttach = false; proof = false
        advancingSinceMs = 0L; lastPosMs = -1L
        resetPixelEpoch()
    }

    /** Rebind proof: live surface + advancing position sustained
     *  700ms after attach, for a media that has rendered before. */
    fun onTick(nowMs: Long, playing: Boolean, posMs: Long,
               serviceSurfaceAttached: Boolean = true) {
        // Advancing audio over sustained black pixels must not
        // re-grant the proof the pixel tier just voided.
        if (suspect == VisibleSuspect.BLACK) {
            lastPosMs = posMs; return
        }
        if (proof) { lastPosMs = posMs; return }
        val frozen = lastPosMs >= 0 && posMs <= lastPosMs
        lastPosMs = posMs
        // Advancing position is audio-clock evidence, never
        // picture evidence: without the service confirming a
        // surface is attached to the real decoder, this must
        // not manufacture proof over a black screen.
        // Vault (FLAG_SECURE) / PixelCopy-unavailable: sampling
        // can never grant proof, and a missed first-frame
        // callback (known controller lag) left frameEver false
        // forever — poster title + centre S stuck over a playing
        // Vault film. Sustained advancing position on an attached
        // surface is the only evidence available there, so it
        // grants provisional proof after a longer sustain (the
        // repair ladder gets its first rebind chance meanwhile).
        if (!(attached && validSize &&
                (frameEver || pixelUnavailable) && playing &&
                serviceSurfaceAttached) || frozen) {
            advancingSinceMs = 0L
            return
        }
        if (advancingSinceMs == 0L) advancingSinceMs = nowMs
        val sustainMs = if (frameEver) 700L else 4_000L
        if (nowMs - advancingSinceMs >= sustainMs) proof = true
    }

    /**
     * One PixelCopy centre sample. [epoch] is the attachSeq captured
     * when the copy was requested: a result landing after rotation /
     * media change / rebuild is stale and ignored. Returns false
     * when ignored. Caller samples foreground-only, READY +
     * playWhenReady + has-video, throttled, one copy in flight.
     * [blackSustainMs] is the caller's uniform-black tolerance
     * (shorter while a zoom/filter layer is the prime suspect,
     * longer for HDR whose copied values read dark).
     */
    fun onPixelSample(id: String, epoch: Int, stats: PixelSampleStats,
                      nowMs: Long, posMs: Long,
                      serviceSurfaceAttached: Boolean,
                      blackSustainMs: Long): Boolean {
        if (id.isBlank() || id != mediaId || epoch != attachSeq ||
            !attached || !validSize) return false
        pixelSamples++; consecutivePixelErrors = 0
        pixelUnavailable = false
        lastPixelMean = stats.meanLuma; lastPixelStd = stats.stdLuma
        // A seek discontinuity restarts black/frozen baselines: the
        // user moved to a different scene, old samples judge nothing.
        if (lastSampleAtMs > 0L && lastSamplePosMs >= 0L &&
            kotlin.math.abs((posMs - lastSamplePosMs) -
                (nowMs - lastSampleAtMs)) > 3_000L) {
            blackSinceMs = -1L; frozenSinceMs = -1L; frozenHash = 0L
            if (suspect != VisibleSuspect.NONE) {
                suspect = VisibleSuspect.NONE; suspectSinceMs = 0L
                if (frameEver && attached && validSize) proof = true
            }
        }
        lastSampleAtMs = nowMs; lastSamplePosMs = posMs
        when (classifyPixelSample(stats)) {
            PixelVerdict.VISIBLE -> {
                pixelVerdict = PixelVerdict.VISIBLE
                pixelVisible = true; blackSinceMs = -1L
                if (suspect == VisibleSuspect.BLACK) {
                    suspect = VisibleSuspect.NONE; suspectSinceMs = 0L
                }
                // Definitive grant, even if onRenderedFirstFrame
                // was missed after a rebind — but only when the
                // service confirms the decoder owns this surface.
                if (serviceSurfaceAttached) {
                    frameEver = true; frameAfterAttach = true
                    proof = true
                }
                // Frozen: bit-identical centre while position
                // advances. Static scenes exist, so this needs a
                // long span and the watchdog caps its escalation.
                if (stats.hash != frozenHash) {
                    frozenHash = stats.hash; frozenSinceMs = nowMs
                    frozenStartPosMs = posMs
                    if (staticAcceptedHash != stats.hash)
                        staticAcceptedHash = null
                    if (suspect == VisibleSuspect.FROZEN) {
                        suspect = VisibleSuspect.NONE
                        suspectSinceMs = 0L
                    }
                } else if (suspect == VisibleSuspect.NONE &&
                    staticAcceptedHash != stats.hash &&
                    frozenSinceMs >= 0L &&
                    nowMs - frozenSinceMs >= 10_000L &&
                    posMs - frozenStartPosMs >= 8_000L) {
                    suspect = VisibleSuspect.FROZEN
                    suspectSinceMs = nowMs
                }
            }
            PixelVerdict.BLACK -> {
                pixelVerdict = PixelVerdict.BLACK
                frozenSinceMs = -1L; frozenHash = 0L
                if (blackSinceMs < 0L) {
                    blackSinceMs = nowMs; blackStartPosMs = posMs
                } else if (posMs - blackStartPosMs <
                    (nowMs - blackSinceMs) / 2) {
                    // Position barely advancing (buffering/stall):
                    // black here is not yet a picture verdict.
                    blackSinceMs = nowMs; blackStartPosMs = posMs
                }
                if (suspect == VisibleSuspect.NONE &&
                    nowMs - blackSinceMs >= blackSustainMs &&
                    posMs - blackStartPosMs >= blackSustainMs * 7 / 10) {
                    suspect = VisibleSuspect.BLACK
                    suspectSinceMs = nowMs
                    // Void provisional proof: poster/centre/watchdog
                    // must stop trusting firstFrame over black.
                    proof = false; frameAfterAttach = false
                }
            }
            else -> Unit
        }
        return true
    }

    /** PixelCopy refused. Three in a row = unavailable on this
     *  device/window: fall back to provisional proof and clear any
     *  suspect we can no longer verify, rather than error-carding
     *  a picture we cannot measure. Slow retry still runs. */
    fun onPixelError(id: String, epoch: Int): Boolean {
        if (id.isBlank() || id != mediaId || epoch != attachSeq)
            return false
        pixelErrors++; consecutivePixelErrors++
        if (consecutivePixelErrors >= 3) onPixelUnavailable()
        return true
    }

    /** Sampling impossible here (Vault FLAG_SECURE, or repeated
     *  copy errors). Provisional proof stands; pixelProof stays
     *  false so nothing claims pixel evidence it does not have. */
    fun onPixelUnavailable() {
        if (pixelUnavailable) return
        pixelUnavailable = true
        pixelVerdict = PixelVerdict.UNAVAILABLE
        suspect = VisibleSuspect.NONE; suspectSinceMs = 0L
        blackSinceMs = -1L; frozenSinceMs = -1L
        if (frameEver && attached && validSize) proof = true
    }

    /** Watchdog dropped the zoom/filter layer that may have
     *  blanked the surface: clear the suspect and require fresh
     *  pixel proof, with provisional proof restored meanwhile. */
    fun onLayerDropped() {
        suspect = VisibleSuspect.NONE; suspectSinceMs = 0L
        blackSinceMs = -1L; frozenSinceMs = -1L; frozenHash = 0L
        pixelVisible = false
        if (!pixelUnavailable) pixelVerdict = PixelVerdict.UNKNOWN
        if (frameEver && attached && validSize) proof = true
    }

    /** Frozen suspect survived rebind+recreate with a visible
     *  non-black picture: accept it as a static scene. The same
     *  hash never re-suspects; a changed scene re-arms detection. */
    fun acceptStaticFrame(nowMs: Long) {
        staticAcceptedHash = frozenHash
        suspect = VisibleSuspect.NONE; suspectSinceMs = 0L
        frozenSinceMs = nowMs
        pixelVisible = true
        if (attached && validSize) proof = true
    }

    /** Poster only while unproven; a brief rotation surface loss
     *  (<700ms) never flashes it over a returning picture. */
    fun posterVisible(nowMs: Long): Boolean {
        if (suspect == VisibleSuspect.BLACK) return true
        if (proof) return false
        if (!frameEver) return true
        return if (attached) nowMs - attachedAtMs > 700L
        else nowMs - lostAtMs > 700L
    }

    // Snapshot carries transitions only (no per-sample mean/count):
    // publishVisible logs exactly when one of these flips.
    data class Snapshot(
        val mediaId: String, val renderPath: RenderPath,
        val attached: Boolean,
        val width: Int, val height: Int, val attachSeq: Int,
        val frameAfterAttach: Boolean, val frameEver: Boolean,
        val proof: Boolean, val rebinds: Int,
        val posterVisible: Boolean,
        val pixelVerdict: PixelVerdict, val pixelVisible: Boolean,
        val pixelProof: Boolean, val pixelUnavailable: Boolean,
        val suspect: VisibleSuspect)

    fun snapshot(nowMs: Long): Snapshot = Snapshot(
        mediaId, renderPath, attached, width, height, attachSeq,
        frameAfterAttach, frameEver, proof, rebinds,
        posterVisible(nowMs), pixelVerdict, pixelVisible,
        pixelProof, pixelUnavailable, suspect)
}

// The escalation ladder itself (rebind -> switch render path ->
// software decoder -> recreate -> honest error) lives in
// RenderRepair.kt: nextRepairStep / manualRepairStep, shared by
// the watchdog below and the manual "Repair picture" action.

/** Centre mark truth: playWhenReady is the user's intent (a
 *  buffering/black-but-playing file must not read as paused). */
/** v2.7.4 centre-button truth for the UI: ONE source — the
 *  player's own intent/playing state. Pixel proof no longer
 *  gates Pause: on the Redmi A5 the picture was visible while
 *  proof lagged, so the mark sat on the loading S during real
 *  playback and taps looked broken. Loading only while the
 *  player is absent or sustained-buffering before playing. */
fun centreUiState(playerNull: Boolean, bufferingSustained: Boolean,
                  isPlaying: Boolean,
                  playWhenReady: Boolean,
                  ended: Boolean = false): CenterMarkState = when {
    playerNull -> CenterMarkState.Loading
    ended -> CenterMarkState.Play
    playWhenReady && bufferingSustained && !isPlaying ->
        CenterMarkState.Loading
    playWhenReady -> CenterMarkState.Pause
    else -> CenterMarkState.Play
}

/** Poster title/duration is an OPENING label only (code140):
 *  proof can lag/void mid-film (dark scene, surface rebind,
 *  Vault sampling refused) while the picture plays, and the
 *  centred title then sat over the film at 1:04:10 with no way
 *  to dismiss it. Past the opening window the translucent
 *  poster art may stay until proof, the title may not. */
fun posterTitleVisible(showPoster: Boolean,
                       positionMs: Long): Boolean =
    showPoster && positionMs < 20_000L

/** Seek-jump freeze verdict (code140, Blue): READY +
 *  playWhenReady + position frozen is a decoder-flush hang
 *  whether or not isPlaying ever flipped back — the old
 *  watchdog required isPlaying (READY branch) or BUFFERING
 *  state, so this exact hang recovered never. A user pause
 *  (playWhenReady=false) and the credits zone never count. */
fun seekStallExpired(playWhenReady: Boolean, ready: Boolean,
                     frozenMs: Long, nearEnd: Boolean,
                     thresholdMs: Long = 6_000L): Boolean =
    playWhenReady && ready && !nearEnd && frozenMs >= thresholdMs

/** Post-seek freeze threshold (code155, restored code169):
 *  2.5s frozen after a seek. code166 shortened this and the
 *  grace to 1.5s; Instinct review: the Unisoc flush itself
 *  takes 0.5-2s, so 1.5s fires INSIDE a normal flush and the
 *  recovery seek restarts it — the second freeze. Mid-play
 *  stall with no recent seek keeps the patient 6s. */
fun seekStallThresholdMs(sinceSeekMs: Long): Long =
    if (sinceSeekMs in 0..15_000L) 2_500L else 6_000L

/** Recovery re-seek target (code155): seeking to the exact
 *  frozen position is a no-op under CLOSEST_SYNC (same
 *  keyframe, same flush hang). Step back 1.5s so the decoder
 *  must decode a fresh keyframe into the target. */
fun stallReseekTarget(posMs: Long, durationMs: Long): Long {
    val back = (posMs - 1_500L).coerceAtLeast(0L)
    return if (durationMs > 2_000L)
        back.coerceAtMost(durationMs - 2_000L) else back
}

/** Post-seek grace (code157, Instinct): a seek is followed by a
 *  real decoder flush - isPlaying drops and currentPosition sits
 *  still 0.5-2s while frames re-decode. The stall watchdog must
 *  not count that window: its recovery seek lands inside the
 *  flush and restarts it, which is the freeze the user sees
 *  (position advanced 2:12 after the stall in his video). */
const val SEEK_GRACE_MS = 2_500L
fun seekGraceActive(sinceSeekMs: Long): Boolean =
    sinceSeekMs in 0 until SEEK_GRACE_MS

/** Recovery base (code157): never the frozen controller value
 *  alone - the UI position holds the seek target and cannot lag
 *  behind a stale controller report. */
fun stallRecoveryBase(controllerMs: Long, uiMs: Long): Long =
    maxOf(controllerMs, uiMs).coerceAtLeast(0L)

/** Anything under this is not a duration: while probing or
 *  reconnecting the controller reports a few hundred ms
 *  instead of TIME_UNSET, and seek math on it clamped every
 *  target to ~0 (the 0:00 / 0:00 bubble, then a jump back to
 *  the first frame). */
private const val MIN_SEEK_DURATION_MS = 1_000L

/** A duration counts as known only when it is long enough to be
 *  a real one; 0 = not known yet. */
private fun plausibleSeekDuration(ms: Long): Long =
    if (ms >= MIN_SEEK_DURATION_MS && ms < Long.MAX_VALUE / 4) ms
    else 0L

/** Known duration for seek math (code144): MediaController
 *  duration is TIME_UNSET (<=0) while probing/reconnecting, and
 *  on a reconnect a sub-second placeholder instead, so only a
 *  plausible duration is trusted, and a controller value far
 *  below the one the UI already shows is the placeholder, not
 *  the film. 0 = genuinely unknown, callers must not seek or
 *  show a bubble then. */
fun knownSeekDuration(controllerMs: Long,
                      uiMs: Long): Long {
    val c = plausibleSeekDuration(controllerMs)
    val u = plausibleSeekDuration(uiMs)
    if (c > 0L && u > 0L) return if (c < u / 2L) u else c
    return if (c > 0L) c else u
}

/** Seek bubble text, or null when duration is unknown —
 *  never "0:00 / 0:00" (code144). */
fun seekBubbleText(targetMs: Long,
                   durationMs: Long): String? {
    val dur = plausibleSeekDuration(durationMs)
    if (dur <= 0L) return null
    return fmtDuration(targetMs.coerceIn(0L, dur)) +
        " / " + fmtDuration(dur)
}

/** Poster title is opening-only in WALL time too (code144):
 *  seeking back under 20s mid-film brought the centred
 *  title back over the picture. */
fun posterTitleVisible(showPoster: Boolean,
                       positionMs: Long,
                       openedAgoMs: Long): Boolean =
    posterTitleVisible(showPoster, positionMs) &&
        openedAgoMs < 30_000L

/**
 * Player-anchored position clock (subtitle + seek-bar truth).
 *
 * Trial evidence (Love, 2026-12-14): scene and audio kept
 * playing while the seek-bar time froze at 1:06:01 and the
 * subtitle stuck on one line for 10s+. Both read
 * MediaController.currentPosition, which stops advancing when
 * the session stops reporting a playing state even though the
 * decoder keeps playing. This clock is anchored to the
 * player's own position: whenever the controller position
 * moves (normal advance, seek, discontinuity) it is trusted
 * verbatim and re-anchored; only while it is frozen AND the
 * player says playWhenReady + STATE_READY does the clock
 * extrapolate from the anchor at playback speed, so cues keep
 * landing on the dialogue. Paused/buffering/ended never
 * extrapolate. Pure logic, elapsed time injected.
 */
class PlayerPositionClock {
    // Anchored extrapolation (v2.8.0, trial-proven root cause):
    // MediaController.currentPosition FREEZES at the resume
    // point on Shehab's Redmi A5 while the decoder plays on
    // (diagnostics pos=1:12:21 == resume, active=false, no
    // line ever renders; seek bar frozen too). VLC/MX/Media3
    // avoid this by reading the player directly; across a
    // MediaSession the platform itself extrapolates
    // PlaybackState position by elapsed*speed. Do the same:
    // anchor (rawPos, elapsed) whenever the reported position
    // MOVES (normal advance/seek/discontinuity trusted
    // verbatim); only while it is frozen AND playWhenReady +
    // STATE_READY extrapolate from the anchor. Pause/buffer/
    // ended never extrapolate. A raw jump >2.5s from the
    // extrapolated value re-anchors (seek landing).
    private var anchorPos = -1L
    private var anchorElapsed = 0L
    private var lastRaw = -1L
    fun now(rawPos: Long, advancing: Boolean, speed: Float,
            elapsedMs: Long, durationMs: Long = 0L): Long {
        val raw = rawPos.coerceAtLeast(0L)
        if (anchorPos < 0L || raw != lastRaw) {
            // Reported position moved: trust + re-anchor, but
            // never step BACKWARD from a sane extrapolation by
            // a stale small report (session lag after seek).
            val extrapolated = if (anchorPos >= 0L && advancing)
                anchorPos + ((elapsedMs - anchorElapsed) *
                    speed.coerceIn(0.25f, 3f)).toLong()
            else raw
            if (kotlin.math.abs(raw - extrapolated) > 2_500L ||
                !advancing) {
                // Seek/discontinuity landing: trust verbatim.
                anchorPos = raw; anchorElapsed = elapsedMs
                lastRaw = raw
                return raw
            }
            anchorPos = raw; anchorElapsed = elapsedMs
            lastRaw = raw
            return maxOf(raw, extrapolated)
        }
        if (!advancing) {
            anchorPos = raw; anchorElapsed = elapsedMs
            return raw
        }
        val out = anchorPos + ((elapsedMs - anchorElapsed) *
            speed.coerceIn(0.25f, 3f)).toLong()
        return if (durationMs > 0) out.coerceIn(0L, durationMs)
            else out.coerceAtLeast(0L)
    }
}

private val DISPLAY_MONTHS = arrayOf("Jan", "Feb", "Mar", "Apr",
    "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** Human title for raw filenames (screen-20261214… recordings,
 *  VID_20261214_123456, release names); clean library titles and
 *  "Title  •  Year" pass through untouched. Pure + unit-tested. */
fun displayTitle(raw: String?): String {
    val t = raw?.trim().orEmpty()
    if (t.isBlank()) return "Video"
    if (t.contains("•")) return t
    val stamp = Regex(
        "(?i)(screen|vid|video|rec|record)[-_ ]?(\\d{4})(\\d{2})(\\d{2})" +
            "(?:[-_ ](\\d{2})(\\d{2})(\\d{2})?)?").find(t)
    if (stamp != null) {
        val g = stamp.groupValues
        val month = g[3].toIntOrNull()?.takeIf { it in 1..12 }
        if (month != null) {
            val kind = if (g[1].equals("screen", true) ||
                g[1].equals("rec", true) ||
                g[1].equals("record", true))
                "Screen recording" else "Video"
            val time = if (g[5].isNotBlank() && g[6].isNotBlank())
                " · ${g[5]}:${g[6]}" else ""
            return "$kind · ${g[4].toInt()} " +
                "${DISPLAY_MONTHS[month - 1]} ${g[2]}$time"
        }
    }
    val noExt = t.replace(
        Regex("(?i)\\.(mkv|mp4|avi|mov|webm|m4v|ts|wmv|flv|mpg|mpeg)$"),
        "")
    val filenameLike = noExt != t || !noExt.contains(' ')
    if (!filenameLike) return t
    return noExt.replace(Regex("[._]+"), " ")
        .replace(Regex("\\s+"), " ").trim()
        .ifBlank { "Video" }
}

private fun findSurfaceView(v: android.view.View?):
        android.view.SurfaceView? = when (v) {
    is android.view.SurfaceView -> v
    is android.view.ViewGroup -> (0 until v.childCount)
        .firstNotNullOfOrNull { findSurfaceView(v.getChildAt(it)) }
    else -> null
}

private fun findTextureView(v: android.view.View?):
        android.view.TextureView? = when (v) {
    is android.view.TextureView -> v
    is android.view.ViewGroup -> (0 until v.childCount)
        .firstNotNullOfOrNull { findTextureView(v.getChildAt(it)) }
    else -> null
}

/** The actual video view inside PlayerView, either render path. */
private fun findVideoView(v: android.view.View?): android.view.View? =
    findSurfaceView(v) ?: findTextureView(v)

/**
 * code182: live crop/zoom arguments, read by the layout listener
 * so a relayout can never re-apply a stale composition value.
 * Plain fields on purpose: writing Compose state from inside a
 * layout pass would recompose from layout.
 */
private class CoverArgs {
    /** Composition fallback aspect (code184 effAspect: listener
     *  state or service snapshot). */
    var aspect = 0f
    /** code185 (Instinct): written straight from the callbacks /
     *  poll that learn the real size. Volatile, not Compose
     *  state: the crop must not depend on a recomposition that
     *  may never happen (code182: a=0.000 for a whole session).
     *  Tagged with its media id so a stale aspect from the
     *  previous item can never crop the next one. */
    @Volatile var liveAspect = 0f
    @Volatile var liveAspectFor = ""
    var mediaId = ""
    /** aspectMode (0 Fit, 1 Fill, 2 Stretch) + screen portrait,
     *  fed by composition; the crop decision itself is made in
     *  applyVideoTransform from the live aspect. */
    var mode = 0
    var portrait = false
    var reason = "update"
    var zoom = 1f
    var panX = 0f
    var panY = 0f
    var lastLog = ""
    val identity = android.graphics.Matrix()
    val matrixCleared = java.util.Collections.newSetFromMap(
        java.util.WeakHashMap<android.view.View, Boolean>())
}

/**
 * code182: the single crop/zoom authority for the video view.
 *
 * TextureView: resizeMode is FILL, so the buffer is stretched to
 * the view; one uniform view scale then restores true proportions
 * and the parent clips the overflow — a VLC-style portrait crop.
 * SurfaceView: ARFL's ZOOM already crops, so only pinch zoom is
 * applied here.
 *
 * Everything is computed from the view's LIVE size, so the result
 * is right on the first pass, after every relayout and after a
 * surface recreation. Cover is the identity when the box already
 * has the video aspect, which is the only self-correction kept.
 * Never called from onDraw; never triggers layout (scale, pivot
 * and translation do not invalidate layout), so the layout
 * listener cannot loop.
 */
private fun applyVideoTransform(root: android.view.View?,
                                a: CoverArgs,
                                ctx: android.content.Context) {
    val pv = root as? androidx.media3.ui.PlayerView
    val tv = findTextureView(root)
    val target: android.view.View = tv ?: findSurfaceView(root) ?: return
    val w = target.width
    val h = target.height
    if (w <= 0 || h <= 0) return
    // code185 (Instinct): aspect + crop decision made HERE, from
    // the live size, so neither depends on a recomposition
    // having happened. Live value wins when tagged to this
    // item; composition effAspect (code184 service snapshot)
    // is the fallback. Resize mode belongs to the same
    // decision and is written BEFORE the scale: ARFL
    // relayouts on resizeMode change, invalidating any crop
    // computed against the pre-change size.
    val aspect = if (a.liveAspect > 0f &&
            (a.liveAspectFor.isEmpty() ||
                a.liveAspectFor == a.mediaId)) a.liveAspect
        else a.aspect
    val crop = a.mode == 1 ||
        (a.mode == 0 && a.portrait && aspect > 1f)
    val wantResize = when {
        a.mode == 2 ->
            androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL
        crop && tv != null ->
            androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL
        crop ->
            androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        else ->
            androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
    }
    if (pv != null && pv.resizeMode != wantResize)
        pv.resizeMode = wantResize
    val (cx, cy) = if (tv != null && crop && aspect > 0f)
        AspectMath.coverScales(w.toFloat(), h.toFloat(), aspect)
    else 1f to 1f
    val wantX = a.zoom * cx
    val wantY = a.zoom * cy
    val px = w / 2f
    val py = h / 2f
    if (target.pivotX != px || target.pivotY != py ||
        target.scaleX != wantX || target.scaleY != wantY ||
        target.translationX != a.panX ||
        target.translationY != a.panY) {
        target.pivotX = px
        target.pivotY = py
        target.scaleX = wantX
        target.scaleY = wantY
        target.translationX = a.panX
        target.translationY = a.panY
    }
    // Clear any stale buffer matrix once per view: the view-scale
    // path must never compose with a leftover setTransform.
    if (tv != null && a.matrixCleared.add(tv)) runCatching {
        tv.setTransform(a.identity) }
    // Post-layout truth: the size the crop was computed from, the
    // scales chosen, and the scale the view actually carries now.
    // A live value that differs from sx*zoom means something
    // overwrote it after this call.
    val line = "view=" + w + "x" + h +
        " a=" + String.format(java.util.Locale.US, "%.3f", aspect) +
        " sx=" + String.format(java.util.Locale.US, "%.3f", cx) +
        " sy=" + String.format(java.util.Locale.US, "%.3f", cy) +
        " zoom=" + String.format(java.util.Locale.US, "%.3f", a.zoom) +
        " live=" + String.format(java.util.Locale.US, "%.3f", target.scaleX) +
        " pivot=" + px.toInt() + "," + py.toInt() +
        " crop=" + (if (crop) 1 else 0) +
        " tv=" + (if (tv != null) 1 else 0) +
        " why=" + a.reason
    if (line != a.lastLog) {
        a.lastLog = line
        PlayerDiagnostics.record(ctx, "aspect-apply", line)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    uris: List<String>, titles: List<String>, startIndex: Int, inPip: Boolean,
    kinds: List<String> = emptyList(), queueSeq: Int = 0, vault: Boolean = false,
    onController: (MediaController) -> Unit, onBack: () -> Unit, onPip: () -> Unit,
    onRefreshPip: () -> Unit = {}, pipSupported: Boolean = true
) {
    val ctx = LocalContext.current
    val activity = ctx as ComponentActivity
    var player by remember { mutableStateOf<MediaController?>(null) }
    var showControls by remember { mutableStateOf(true) }
    val playerOpenedAt = remember { System.currentTimeMillis() }
    // Item whose opening label is over: the centred title is an
    // opening label, so seeking back to 0:00 mid-film must not
    // draw it over the picture again (a wall-clock window alone
    // reopened after a recreate). Set once position passes the
    // opening.
    var openingDoneFor by remember(queueSeq) {
        mutableStateOf<String?>(null) }
    var seekDragging by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf(Settings.lockByDefault) }
    // While locked the lock icon stays hidden during playback; a tap
    // reveals it briefly (see the auto-hide effect below).
    var lockRevealed by remember { mutableStateOf(false) }
    var lockRevealTick by remember { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(false) }
    // User intent, distinct from isPlaying (false while buffering):
    // the centre mark and watchdog judge from this, so a stalled /
    // black-but-playing file never reads as "paused".
    var playWhenReadyState by remember { mutableStateOf(false) }
    var lastScrubAt by remember { mutableLongStateOf(0L) }
    var surfaceRecreateTick by remember { mutableIntStateOf(0) }
    var centreStalled by remember { mutableStateOf(false) }
    var centreBuffering by remember { mutableStateOf(false) }
    var lastPositionAdvanceMs by remember {
        mutableLongStateOf(System.currentTimeMillis()) }
    var lastPolledRawPos by remember { mutableLongStateOf(-1L) }
    // Any control tap bumps this: auto-hide restarts instead of
    // vanishing mid-interaction (buttons looked broken).
    var controlsTick by remember { mutableIntStateOf(0) }
    var lastToggleAt by remember { mutableLongStateOf(0L) }
    // Seed position/duration from the saved progress record so the
    // first frame of chrome already shows a real time instead of
    // --:-- while the controller connects / the file probes.
    val seedProgress = remember {
        uris.getOrNull(startIndex)?.let { Store.progress(ctx, it) } }
    var position by remember { mutableLongStateOf(
        seedProgress?.posMs?.takeIf { it in 1 until 12 * 3_600_000L } ?: 0L) }
    var duration by remember { mutableLongStateOf(
        seedProgress?.durMs?.takeIf { it >= MIN_SEEK_DURATION_MS &&
            it < Long.MAX_VALUE / 4 } ?: 0L) }
    // Shared by the position poll and the subtitle clock so the
    // seek bar and the cue line can never disagree (see
    // PlayerPositionClock: frozen controller position).
    val positionClock = remember { PlayerPositionClock() }
    var posterBmp by remember {
        mutableStateOf<android.graphics.Bitmap?>(null) }
    var manualOrientation by remember { mutableStateOf(false) }
    var showStats by remember { mutableStateOf(false) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var zoomPanX by remember { mutableFloatStateOf(0f) }
    var zoomPanY by remember { mutableFloatStateOf(0f) }
    var pinchActive by remember { mutableStateOf(false) }
    var currentIndex by remember { mutableIntStateOf(startIndex) }
    var speed by remember { mutableFloatStateOf(
        Settings.defaultSpeed.coerceIn(0.25f, 3f)) }
    var overlayText by remember { mutableStateOf<String?>(null) }
    var showSpeed by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(0) } // 0 off, 1 all, 2 one
    var shuffleOn by remember { mutableStateOf(false) }
    var showTracks by remember { mutableStateOf(false) }
    var seekPreview by remember { mutableStateOf<Long?>(null) }
    var buffered by remember { mutableLongStateOf(0L) }
    var sleepMinutes by remember { mutableIntStateOf(0) }
    var sleepTick by remember { mutableIntStateOf(0) } // re-selecting same minutes restarts
    var sleepAtEnd by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var decoderFallbackFor by remember { mutableStateOf<String?>(null) }
    var decoderSwitchAt by remember { mutableLongStateOf(0L) }
    var retryTick by remember { mutableIntStateOf(0) }
    var scrubbing by remember { mutableStateOf(false) }
    var subDelayMs by remember { mutableLongStateOf(0L) }
    var externalSubUri by remember { mutableStateOf<Uri?>(null) }
    // VLC-style subtitle engine state: parsed cues rendered by our
    // own overlay, attached to the playing media immediately.
    var extCues by remember {
        mutableStateOf<List<SubtitleEngine.Cue>>(emptyList()) }
    var extSubLabel by remember { mutableStateOf<String?>(null) }
    // FPS scale + candidate release of the showing subtitle, for
    // Captions diagnostics (a drifting subtitle must be visible).
    var extSubScale by remember { mutableDoubleStateOf(1.0) }
    var extSubRelease by remember { mutableStateOf<String?>(null) }
    var extSubFps by remember { mutableDoubleStateOf(0.0) }
    // Load-time fit verdict for the showing external subtitle
    // (code53): set only on a CLEAR mismatch (see
    // loadExternalSubtitle), shown in the Captions sheet with
    // the Try-next action. Null = fits / not yet judged.
    var extSubFitWarning by remember { mutableStateOf<String?>(null) }
    var subPosition by remember { mutableLongStateOf(0L) }
    // Active external cue text, updated by the subtitle clock
    // ONLY when the line changes (v2.7.1): the old 40ms
    // subPosition state was read by the whole screen, so the
    // entire player recomposed 25x/sec while subtitles showed.
    var extActiveText by remember { mutableStateOf("") }
    // Subtitle-loop generation (Instinct): bumped on every
    // applied switch so the ticker restarts clean.
    var subGen by remember { mutableIntStateOf(0) }
    // "mediaId|subtitlePath" last attached, so auto-applying a
    // remembered subtitle never loops on the playlist-change
    // transition that attaching it causes, and never overrides a
    // subtitle the user just picked/downloaded by hand.
    var appliedSubKey by remember { mutableStateOf<String?>(null) }
    // Media whose subtitle was fitted before duration/fps were
    // known; re-fitted once READY (audit H5).
    var subRefitFor by remember { mutableStateOf<String?>(null) }
    // Bounded auto-fallback: at most 2 candidate swaps per media.
    var subFallbackAttempts by remember { mutableIntStateOf(0) }
    var subFallbackFor by remember { mutableStateOf<String?>(null) }
    // v2.2: YouTube-style polish, all behind sheets / transient overlays.
    var buffering by remember { mutableStateOf(false) }
    var lastSeekAt by remember { mutableLongStateOf(0L) }
    // code176: last position that actually played (2008 seek
    // recovery floor) + one-shot re-prepare target override.
    var lastGoodPosition by remember(queueSeq, currentIndex) {
        mutableLongStateOf(0L) }
    var recoverySeekTarget by remember {
        mutableStateOf<Long?>(null) }
    var playerViewRef by remember {
        mutableStateOf<androidx.media3.ui.PlayerView?>(null) }
    var showMenu by remember { mutableStateOf(false) }
    // Watch Party (sync + chat + reactions). Own session, own
    // listener; nothing here touches the render path.
    var showWatchParty by remember { mutableStateOf(false) }
    val watchParty = remember { WatchPartySession(Settings.watchPartyEndpoint) }
    DisposableEffect(Unit) { onDispose { watchParty.dispose() } }
    LaunchedEffect(player) { player?.let { watchParty.attachController(it) } }
    var showQueue by remember { mutableStateOf(false) }
    var showAudio by remember { mutableStateOf(false) }
    var showBookmarks by remember { mutableStateOf(false) }
    var showFilters by remember { mutableStateOf(false) }
    var bookmarkTick by remember { mutableIntStateOf(0) }
    var abA by remember { mutableLongStateOf(-1L) }
    var abB by remember { mutableLongStateOf(-1L) }
    var vidBrightness by remember { mutableFloatStateOf(1f) }
    var vidContrast by remember { mutableFloatStateOf(1f) }
    var vidSaturation by remember { mutableFloatStateOf(1f) }
    // Media whose filter layer was dropped by the pixel watchdog
    // for blanking the picture: filters stay off for that item
    // (values kept) instead of re-blanking in a loop.
    var filterLayerSuppressedFor by remember {
        mutableStateOf<String?>(null) }
    // 0 Fit (letterbox, default) 1 Fill/Crop 2 Stretch. Fit is the
    // default for every new video/session — never persisted (a stored
    // Stretch squeezed portrait playback across sessions, v2.5.3).
    var aspectMode by remember(queueSeq, currentIndex) { mutableIntStateOf(0) } // v2.7.1 audit M7: new queue same index = Fit again
    // code181 ROOT CAUSE (portrait stretch, codes 166-178): this
    // was remember(queueSeq, currentIndex). The Player.Listener
    // lives in LaunchedEffect(player) and captures the state
    // holder from THAT composition; when queueSeq/currentIndex
    // changed, composition read a NEW holder (0f) while the
    // listener kept writing the OLD one. videoAspect stayed 0,
    // portraitFill/cropFill stayed false, resize stayed FIT and
    // the TextureView stretched the whole frame tall — every
    // crop mechanism (container, matrix, view scale) was gated
    // off before it could apply. Stable holder + media tag:
    // stale aspect from another item is ignored, never wiped
    // by a reset effect racing the size callback.
    val videoAspectState = remember { mutableFloatStateOf(0f) }
    var videoAspect by videoAspectState
    var videoAspectFor by remember { mutableStateOf("") }
    // code182 (Instinct, reconciled with code181): live crop/zoom
    // args for the layout listener, and the views that already
    // have one (weak, so a recreated PlayerView is never kept
    // alive by it). The stable videoAspectState above stays:
    // Instinct's file was based on code180 and would have
    // reverted it to the keyed remember that split the listener
    // closure from composition.
    val coverArgs = remember { CoverArgs() }
    val coverListened = remember {
        java.util.Collections.newSetFromMap(
            java.util.WeakHashMap<android.view.View, Boolean>()) }
    // code185 (Instinct): re-apply from the callbacks that know
    // the real size (size / tracks / first frame) and from the
    // code184 poll when the service snapshot lands. Not a
    // Compose effect, not a recomposition: the view ref is
    // already held, so this runs even when composition never
    // sees the aspect change. why= in the log names the trigger.
    fun reapplyCover(reason: String) {
        val v = playerViewRef ?: return
        coverArgs.reason = reason
        applyVideoTransform(v, coverArgs, ctx)
    }
    LaunchedEffect(Unit) {
        // Re-entry starts at Fit: Stretch is never inherited.
        aspectMode = 0
        // Migrate/reset any stored Stretch from older versions.
        ctx.getSharedPreferences("sebplayer_settings",
            android.content.Context.MODE_PRIVATE).edit()
            .remove("aspectMode").apply()
    }
    fun cycleAspect() {
        aspectMode = (aspectMode + 1) % 3
        // Aspect change invalidates zoom/pan framing.
        zoomScale = 1f; zoomPanX = 0f; zoomPanY = 0f
        overlayText = "Aspect: " +
            listOf("Fit — whole picture", "Fill — crop the edges",
                "Stretch — fills, distorts")[aspectMode]
    }
    /** Speed with pitch correction: voices stay natural at any rate
     *  (PlaybackParameters(speed) alone also scales pitch). */
    fun applySpeed(s: Float, persist: Boolean = true) {
        val v = s.coerceIn(0.25f, 3f)
        speed = v
        if (persist) { Settings.defaultSpeed = v; Settings.save() }
        player?.playbackParameters = PlaybackParameters(v, 1f)
    }
    /** Video stream fps from the selected track (0 = undeclared).
     *  Feeds subtitle fps-fit ranking/scaling: a 25fps-timed file
     *  with 23.976-timed cues drifts minutes by the credits. */
    fun currentVideoFps(): Double {
        val p = player ?: return 0.0
        val fmt = p.currentTracks.groups
            .filter { it.type == C.TRACK_TYPE_VIDEO }
            .firstNotNullOfOrNull { g ->
                (0 until g.length).firstOrNull { g.isTrackSelected(it) }
                    ?.let { g.getTrackFormat(it) } }
        return SubtitleDownloader.normalizeFps(
            fmt?.frameRate?.takeIf { it > 1f }?.toDouble() ?: 0.0)
    }

    /** Frame step (paused): one frame at the stream's fps
     *  (24fps fallback when the format does not declare one). */
    fun frameStep(dir: Int) {
        val p = player ?: return
        p.pause()
        val fps = currentVideoFps().takeIf { it > 1.0 }?.toFloat() ?: 24f
        val stepMs = (1000f / fps).toLong().coerceIn(16, 50)
        val target = (p.currentPosition + dir * stepMs).coerceAtLeast(0)
        p.seekTo(target)
        position = target; subPosition = target
        overlayText = "Frame ${if (dir > 0) "+" else "−"}1  •  ${fmtDuration(target)}"
    }
    var dualLines by remember { mutableStateOf<List<Triple<Long, Long, String>>>(emptyList()) }
    var dualActiveText by remember { mutableStateOf("") }
    var translatedLine by remember { mutableStateOf<String?>(null) }
    var currentCue by remember { mutableStateOf("") }
    var liveTranslate by remember { mutableStateOf(false) }
    // Translation cache persisted on-device: translate once
    // (needs internet), reuse offline forever after.
    val translateCache = remember {
        val map = mutableMapOf<String, String>()
        runCatching {
            val raw = ctx.getSharedPreferences("seb_sub_translate",
                android.content.Context.MODE_PRIVATE)
                .getString("cache", null)
            if (raw != null) {
                val obj = org.json.JSONObject(raw)
                obj.keys().forEach { k -> map[k] = obj.optString(k) }
            }
        }
        map
    }
    val dualScope = androidx.compose.runtime.rememberCoroutineScope()
    val dualLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) dualScope.launch {
            // Guard like loadExternalSubtitle: a slow parse must
            // not land dual cues on the next film.
            val forMedia = player?.currentMediaItem?.mediaId
            val parsed = withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { SubtitleEngine.parse(ctx.contentResolver.openInputStream(uri)
                    ?.use { input -> SafePaths.readCapped(input, 10 * 1024 * 1024)
                        ?.let { SubtitleDownloader.decodeSubtitleText(it) } }
                    ?: "").map { Triple(it.startMs, it.endMs, it.text) }
                    }.getOrDefault(emptyList()) }
            if (player?.currentMediaItem?.mediaId != forMedia)
                return@launch
            dualLines = parsed
            // Remember the dual pick for this file (code52): a
            // transition/reopen restores it instead of silently
            // dropping the second language.
            if (forMedia != null && dualLines.isNotEmpty()) {
                runCatching { ctx.contentResolver
                    .takePersistableUriPermission(uri,
                        android.content.Intent
                            .FLAG_GRANT_READ_URI_PERMISSION) }
                SubtitleMemory.rememberDual(ctx, forMedia,
                    uri.toString())
            }
            overlayText = if (dualLines.isEmpty()) "Dual subtitle not readable" else "Dual subtitles on"
        }
    }
    var rippleSide by remember { mutableIntStateOf(0) } // -1 back, +1 fwd
    var rippleSec by remember { mutableIntStateOf(0) }
    var rippleTick by remember { mutableIntStateOf(0) }
    var lastDoubleTapMs by remember { mutableLongStateOf(0L) }
    // Coalesced +/-10s seeks: repeated taps accumulate ONE target
    // seek instead of a seek+rebuffer per tap (v2.5.7).
    var pendingSeekTarget by remember { mutableStateOf<Long?>(null) }
    var pendingSeekJob by remember { mutableStateOf<Job?>(null) }
    // The auto-download launched by applyRememberedSubtitle. It
    // had no handle, so nothing could cancel it: a language tap
    // then queued behind up to five English candidates on the
    // app-wide download mutex while its row said "Downloading…"
    // (v2.8.6). One owner at a time, cancellable.
    var autoSubJob by remember { mutableStateOf<Job?>(null) }
    var holdSpeed by remember { mutableStateOf(false) }
    // Small auto-hiding zoom indicator (code52): zoom used to
    // reuse the big 18sp overlay pill; a slim chip that shows
    // while pinching and ~900ms after is enough.
    var zoomChipTick by remember { mutableIntStateOf(0) }
    var zoomChipText by remember { mutableStateOf<String?>(null) }
    var gestureKind by remember { mutableIntStateOf(0) } // 1 brightness, 2 volume
    var gestureFrac by remember { mutableFloatStateOf(0f) }
    var gestureTick by remember { mutableIntStateOf(0) }
    var upNextDismissedFor by remember { mutableIntStateOf(-1) }
    var upNextCancelledFor by remember { mutableIntStateOf(-1) }
    var upNextCancelledDuration by remember { mutableLongStateOf(0L) }
    var lastItemDuration by remember { mutableLongStateOf(0L) }
    var firstFrameFor by remember { mutableStateOf<String?>(null) }
    // Ever rendered a frame for this item (never reset by the
    // return-from-background rebind): drives the opening poster,
    // so a black-with-audio file keeps the poster + spinner
    // instead of a black screen until fallback/error, while a
    // resumed picture is never covered again.
    var frameEverFor by remember { mutableStateOf<String?>(null) }
    var loadedQueueSeq by remember { mutableIntStateOf(-1) }
    var queueLoadedTick by remember { mutableIntStateOf(0) }
    var delayAttachJob by remember { mutableStateOf<Job?>(null) }
    var introStart by remember { mutableLongStateOf(-1L) }
    var introEnd by remember { mutableLongStateOf(-1L) }
    // Skip-intro / next-episode (v2.6.9): resolved per item from the
    // queue + the in-memory library index only (LibraryIndex.peek,
    // never a scan from the player — weak-device safe). Null target
    // simply means no pill; nothing is guessed or faked.
    var episodeRef by remember { mutableStateOf<EpisodeRef?>(null) }
    var nextEpisode by remember { mutableStateOf<NextEpisodeTarget?>(null) }
    var playbackEnded by remember { mutableStateOf(false) }
    // Autoplay-off hold: pause once just before the end so the
    // "Next episode" pill, not a forced advance, decides.
    var nextEpHoldFor by remember { mutableIntStateOf(-1) }
    // Explicit Next-episode play starts at 0: suppress the
    // resume-saved-position seek for that one transition.
    var suppressResumeOnce by remember { mutableStateOf(false) }
    // 15sp was the old persisted default and too small; untouched
    // users get 18sp (v2 migration, see migratedCaptionSize —
    // the v1 flag alone let a stored 15 survive). A size the
    // user picks in the Captions sheet writes the choice marker
    // and is respected from then on, 15 included.
    var capSize by remember { mutableFloatStateOf(run {
        val prefs = ctx.getSharedPreferences("sebplayer_subtitle_ui",
            Context.MODE_PRIVATE)
        val stored = if (Settings.subtitleSize.isFinite())
            Settings.subtitleSize else SubtitleSizeDefault.NEW_DEFAULT_SP
        // V3 (v2.7.1): one-time unconditional floor under 16sp.
        // V2's exact-15.0f + no-marker conditions never fired on
        // Shehab's phone (slider touch stores ~15.x + marker),
        // so the sheet still showed 15sp in the v2.7.0 trial.
        val migrated = SubtitleSizeDefault.migratedV3(stored,
            alreadyMigratedV3 =
                prefs.getBoolean("size18MigratedV3", false))
        if (migrated != stored) {
            Settings.subtitleSize = migrated; Settings.save()
            PlayerDiagnostics.record(ctx, "caption-size-migrated",
                "$stored->$migrated")
        }
        prefs.edit().putBoolean("size18MigratedV3", true).apply()
        migrated.coerceIn(12f, 32f)
    }) }
    var capBgAlpha by remember { mutableFloatStateOf(Settings.subtitleBgAlpha) }
    var capColor by remember { mutableIntStateOf(Settings.subtitleColorArgb) }
    val audioPrefs = remember {
        ctx.getSharedPreferences("sebplayer_audiofx", Context.MODE_PRIVATE) }
    var audioPreset by remember {
        mutableStateOf(audioPrefs.getString("preset", "Flat") ?: "Flat") }
    var boostDb by remember { mutableFloatStateOf(audioPrefs.getFloat("boostDb", 0f)) }
    var audioFxOk by remember { mutableStateOf<Boolean?>(null) }
    // Audio delay / lip-sync (v2.7.1): remembered per file.
    var audioDelayMs by remember { mutableLongStateOf(0L) }
    fun applyAudioDelay(ms: Long, persist: Boolean = true) {
        audioDelayMs = ms.coerceIn(-2_000L, 2_000L)
        if (persist) {
            val mid = player?.currentMediaItem?.mediaId
                ?: uris.getOrNull(currentIndex) ?: ""
            if (mid.isNotBlank()) audioPrefs.edit()
                .putLong("delay:" + mid.hashCode(), audioDelayMs).apply()
        }
        player?.let { p ->
            runCatching {
                p.sendCustomCommand(
                    SessionCommand("seb.audio_delay", Bundle.EMPTY),
                    Bundle().apply { putLong("ms", audioDelayMs) })
            }
        }
    }
    fun restoreAudioDelay() {
        val mid = player?.currentMediaItem?.mediaId
            ?: uris.getOrNull(currentIndex) ?: ""
        val saved = if (mid.isBlank()) 0L else
            audioPrefs.getLong("delay:" + mid.hashCode(), 0L)
        applyAudioDelay(saved, persist = false)
    }
    val audioFx = remember { AudioFx() }

    fun currentTitle(): String =
        titles.getOrNull(currentIndex)
            ?: player?.currentMediaItem?.mediaMetadata?.title?.toString() ?: "Video"
    fun currentMediaId(): String =
        player?.currentMediaItem?.mediaId ?: uris.getOrNull(currentIndex) ?: ""
    fun queueCount(): Int = player?.mediaItemCount ?: uris.size
    fun queueTitle(i: Int): String =
        titles.getOrNull(i)
            ?: player?.takeIf { i in 0 until it.mediaItemCount }
                ?.getMediaItemAt(i)?.mediaMetadata?.title?.toString()
            ?: "Video ${i + 1}"
    var audioSessionId by remember { mutableIntStateOf(0) }
    fun applyAudioFx(sessionId: Int = audioSessionId) {
        audioPrefs.edit().putString("preset", audioPreset)
            .putFloat("boostDb", boostDb).apply()
        if (sessionId > 0) {
            audioSessionId = sessionId
            audioFxOk = audioFx.apply(audioPreset, (boostDb * 100).toInt(), sessionId)
            return
        }
        // Ask the service for the player's real audio session id;
        // never attach to global session 0 and pretend it worked.
        val p = player
        if (p == null) { audioFxOk = null; return }
        runCatching {
            val future = p.sendCustomCommand(
                SessionCommand("seb.audio_session", Bundle.EMPTY), Bundle.EMPTY)
            future.addListener({
                val sid = runCatching {
                    future.get().extras.getInt("audioSessionId", 0)
                }.getOrDefault(0)
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (sid > 0) {
                        audioSessionId = sid
                        audioFxOk = audioFx.apply(
                            audioPreset, (boostDb * 100).toInt(), sid)
                    } else audioFxOk = false
                }
            }, MoreExecutors.directExecutor())
        }.onFailure { audioFxOk = false }
    }
    /** Decoder fallback via service; re-attach boost/EQ to the new
     *  session. [onDone] runs on the main thread after the service
     *  ack (proactive software start loads the queue only then, so
     *  the risky file never starts on the hardware decoder). */
    fun sendDecoderFallback(controller: MediaController? = player,
                            reason: String = "manual",
                            onDone: (() -> Unit)? = null) {
        val p = controller ?: run { onDone?.invoke(); return }
        // code173: request + ack lines with generation before/
        // after; landed=0 = switch never rebuilt.
        SebLastSwitchAt = System.currentTimeMillis()
        val genBefore = PlayerCoreState.snapshot.decoderGeneration
        PlayerDiagnostics.record(ctx, "decoder-switch-request",
            "gen=$genBefore dec=" +
                PlayerCoreState.snapshot.decoderName.ifBlank { "?" } +
                " surface=${PlayerCoreState.snapshot.surfaceAttached} " +
                "reason=$reason phase=switch-request")
        // Remember this file needs software; the codec CLASS is
        // recorded only on a decoder rejection (code169), never
        // from manual Repair / watchdog / surface errors.
        runCatching { DecoderMemory.record(ctx,
            p.currentMediaItem?.mediaId,
            p.currentTracks.groups.firstOrNull {
                it.type == C.TRACK_TYPE_VIDEO }?.let { g ->
                (0 until g.length).firstOrNull {
                    g.isTrackSelected(it) }?.let { g.getTrackFormat(it) } },
            DecoderMemory.classRecordAllowed(reason)) }
        // Bounded ack (code140, Backrooms hang): the proactive
        // software start loads the queue ONLY from onDone, so a
        // service rebuild that never acks sat on "Preparing
        // software decoder…" forever. onDone fires exactly once:
        // on ack, on send failure, or after 8s — the load then
        // proceeds and the watchdog judges the result honestly.
        var doneFired = false
        fun fireDone() {
            if (doneFired) return
            doneFired = true
            onDone?.invoke()
        }
        if (onDone != null) dualScope.launch {
            delay(8_000)
            if (!doneFired) {
                PlayerDiagnostics.record(ctx,
                    "decoder-fallback-ack-timeout",
                    PlayerDiagnostics.snapshotLine())
                fireDone()
            }
        }
        val sent = runCatching {
            val future = p.sendCustomCommand(
                SessionCommand("seb.decoder_fallback", Bundle.EMPTY), Bundle.EMPTY)
            future.addListener({
                val sid = runCatching {
                    future.get().extras.getInt("audioSessionId", 0)
                }.getOrDefault(0)
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (sid > 0) audioSessionId = sid
                    if (audioPreset != "Flat" || boostDb > 0f) applyAudioFx(sid)
                    val genAfter =
                        PlayerCoreState.snapshot.decoderGeneration
                    PlayerDiagnostics.record(ctx, "decoder-switch-ack",
                        "gen=$genBefore->$genAfter dec=" +
                            PlayerCoreState.snapshot.decoderName
                                .ifBlank { "?" } +
                            " landed=${if (genAfter != genBefore) 1 else 0} " +
                            "phase=switch-ack")
                    fireDone()
                }
            }, MoreExecutors.directExecutor())
            true
        }.getOrDefault(false)
        if (!sent) fireDone()
    }
    /** Real video-track format (selected, else first video track —
     *  a black-screen track may be present but unrenderable). */
    fun currentVideoFormat(): androidx.media3.common.Format? {
        val groups = player?.currentTracks?.groups
            ?.filter { it.type == C.TRACK_TYPE_VIDEO } ?: return null
        return groups.firstNotNullOfOrNull { g ->
            (0 until g.length).firstOrNull { g.isTrackSelected(it) }
                ?.let { g.getTrackFormat(it) } }
            ?: groups.firstOrNull()?.takeIf { it.length > 0 }
                ?.getTrackFormat(0)
    }
    /** Plain diagnostics: real codec/profile/res/fps/bitrate +
     *  which decoder path is in use. The exact decoder name is
     *  not exposed by MediaController, so none is invented —
     *  "software fallback" only after we requested it. */
    fun videoDiagnostics(): String {
        val fmt = currentVideoFormat()
        val video = fmt?.let { CodecCompat.describeVideo(
            it.codecs, it.sampleMimeType, it.width, it.height,
            it.frameRate, it.bitrate) } ?: ""
        val core = PlayerCoreState.snapshot
        val decoder = when {
            core.decoderName.isNotBlank() ->
                "Decoder: " + core.decoderName +
                    if (core.softwareDecoder) " (software)" else ""
            decoderFallbackFor != null &&
                decoderFallbackFor == currentMediaId() ->
                "Decoder: software fallback"
            else -> "Decoder: standard (hardware first)"
        }
        val picture = "Picture: " +
            (RenderPath.fromDiag(core.renderPath)?.label
                ?: "not attached yet") +
            if (core.pixelState.isNotBlank())
                " • pixels " + core.pixelState else ""
        return listOf(video, decoder, picture)
            .filter { it.isNotBlank() }.joinToString("\n")
    }
    /** Honest error text naming the real codec cause when known.
     *  The real track format decides (a file named H.264 can be
     *  HEVC Main10 — Backrooms); the release name is only a hint
     *  when no track format is available yet. */
    fun codecErrorMessage(): String {
        val fmt = currentVideoFormat()
        val label = CodecCompat.codecLabelFor(
            fmt?.codecs, fmt?.sampleMimeType)
        val a = CodecCompat.assessName(titles.getOrNull(currentIndex) ?: "")
        val cause = when {
            label.contains("Main10") ->
                "This is HEVC Main10 (10-bit) video, which this " +
                "phone's hardware cannot decode — the file is fine, " +
                "it is the codec. SeB tried software decoding too."
            label == "HEVC" ->
                "This is HEVC video, which this phone's hardware " +
                "cannot decode — the file is fine, it is the codec. " +
                "SeB tried software decoding too."
            label == "AV1" ->
                "This is AV1 video, which this phone cannot decode " +
                "smoothly. SeB tried software decoding too."
            a.risky -> a.warning
            else -> "This file could not be played on this phone, " +
                "even with the software decoder. It may use a codec " +
                "this phone does not support."
        }
        val guidance = "Repair the download or re-download an " +
            "x264 version — that plays smoothly on this phone."
        val diag = videoDiagnostics()
        return listOf(cause, guidance, diag)
            .filter { it.isNotBlank() }.joinToString("\n")
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // ---- Visible-frame proof wiring (v2.7.2) ----
    // We own a SurfaceHolder.Callback on PlayerView's SurfaceView:
    // PlayerView/MediaController callback interplay can leave the
    // controller believing the same SurfaceView is already set
    // after a rebind-while-invalid, so the surface is never sent
    // to the session (firstFrame=true, surface=false, black).
    // Our callback runs the final clear+set on every created/
    // changed-to-valid, which cannot be swallowed by that guard.
    val visibleTracker = remember { VisibleFrameTracker() }
    var visibleSnap by remember { mutableStateOf(
        visibleTracker.snapshot(System.currentTimeMillis())) }
    fun publishVisible(reason: String) {
        val snap = visibleTracker.snapshot(
            System.currentTimeMillis())
        if (snap == visibleSnap) return
        visibleSnap = snap
        PlayerCoreState.update { it.copy(
            renderPath = snap.renderPath.diag,
            pixelState = "${snap.pixelVerdict}/${snap.suspect} " +
                "proof=${snap.proof} " +
                "pixelProof=${snap.pixelProof}") }
        PlayerDiagnostics.record(ctx, "visible",
            "$reason render=${snap.renderPath.diag} " +
                "attached=${snap.attached} " +
                "size=${snap.width}x${snap.height} " +
                "seq=${snap.attachSeq} " +
                "frameAfterAttach=${snap.frameAfterAttach} " +
                "frameEver=${snap.frameEver} proof=${snap.proof} " +
                "pixel=${snap.pixelVerdict} " +
                "pixelProof=${snap.pixelProof} " +
                "pixelUnavailable=${snap.pixelUnavailable} " +
                "suspect=${snap.suspect} " +
                "mean=${"%.1f".format(visibleTracker.lastPixelMean)} " +
                "std=${"%.1f".format(visibleTracker.lastPixelStd)} " +
                "samples=${visibleTracker.pixelSamples} " +
                "pixelErrors=${visibleTracker.pixelErrors} " +
                "poster=${snap.posterVisible} " +
                "rebinds=${snap.rebinds} media=" +
                PlayerDiagnostics.hashId(snap.mediaId))
    }
    class SurfaceHook {
        var view: PlayerView? = null
        var controller: MediaController? = null
        var surfaceView: android.view.SurfaceView? = null
        var textureView: android.view.TextureView? = null
        var mediaId: String = ""
    }
    val surfaceHook = remember { SurfaceHook() }
    // ---- Render path + picture repair (v2.7.3) ----
    // Unisoc starts on TextureView (SurfaceView went black with
    // audio+subs on the Redmi A5 through v2.7.2); a remembered
    // black path on this device outranks the SoC default.
    val renderPrefs = remember {
        ctx.getSharedPreferences("seb_render", Context.MODE_PRIVATE) }
    var renderPath by remember { mutableStateOf(run {
        val unisoc = isUnisocLike(
            Build.HARDWARE, Build.BOARD, Build.DEVICE,
            if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER
            else null,
            if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL
            else null)
        val remembered = RenderPath.fromDiag(
            renderPrefs.getString("blackPath", null))
        val initial = initialRenderPath(unisoc, remembered)
        PlayerDiagnostics.record(ctx, "render-path-initial",
            "path=${initial.diag} unisoc=$unisoc " +
                "rememberedBlack=${remembered?.diag ?: "-"} " +
                "hardware=${Build.HARDWARE} board=${Build.BOARD}")
        if (visibleTracker.renderPath != initial) {
            visibleTracker.onRenderPath(
                initial, System.currentTimeMillis())
            publishVisible("render-initial")
        }
        initial
    }) }
    // Repair ladder state, shared by watchdog + manual action.
    // done survives proof flicker; it clears on media change, on
    // the user confirming the picture is back, or when a manual
    // tap cycles past an exhausted ladder.
    var repairDone by remember {
        mutableStateOf<Set<RepairStep>>(emptySet()) }
    var repairStatus by remember { mutableStateOf<String?>(null) }
    var repairActive by remember { mutableStateOf(false) }
    var repairAwaitingVerdict by remember { mutableStateOf(false) }
    var repairDismissedFor by remember { mutableStateOf<String?>(null) }
    var lastRepairAtMs by remember { mutableLongStateOf(0L) }
    var lastRepairStep by remember {
        mutableStateOf<RepairStep?>(null) }
    var noProofSinceMs by remember { mutableLongStateOf(0L) }
    // Foreground player-error auto-recovery (bounded): attempts
    // for THIS media episode; resets on media change and when a
    // picture is proven again after recovery.
    var errorRecoveryAttempts by remember { mutableIntStateOf(0) }
    var errorRecoveryFor by remember { mutableStateOf<String?>(null) }
    fun rememberBlackPath(path: RenderPath) {
        renderPrefs.edit().putString("blackPath", path.diag).apply()
    }
    fun clearRememberedBlackPath(path: RenderPath) {
        if (renderPrefs.getString("blackPath", null) == path.diag)
            renderPrefs.edit().remove("blackPath").apply()
    }
    /** Clear+set the current video view on the controller.
     *  Clear first defeats the MediaController same-view guard
     *  (verified in media3-session 1.7.1 bytecode for BOTH
     *  setVideoSurfaceHolder and setVideoTextureView: same view
     *  returns early and the surface is never re-sent). Also
     *  forces PlayerView's shutter transparent: the shutter is an
     *  opaque black view that only hides when the CONTROLLER
     *  receives onRenderedFirstFrame, so a view created/reattached
     *  after the first frame (recreate, PiP return, reattach to a
     *  playing queue) can sit black over a rendering surface with
     *  audio+subtitles — exactly the reported picture. We have
     *  our own poster/spinner; the shutter must never cover. */
    fun forceVideoRebind(reason: String) {
        val view = surfaceHook.view ?: playerViewRef
        val p = surfaceHook.controller ?: player
        if (view == null || p == null) return
        visibleTracker.noteRebind()
        runCatching {
            view.setShutterBackgroundColor(
                android.graphics.Color.TRANSPARENT) }
        val valid: Boolean
        val w: Int; val h: Int
        if (renderPath == RenderPath.TEXTURE_VIEW) {
            val tv = surfaceHook.textureView
                ?: findTextureView(view)
            valid = tv?.isAvailable == true &&
                tv.surfaceTexture != null
            w = tv?.width ?: 0; h = tv?.height ?: 0
            if (tv != null && valid) {
                runCatching { p.clearVideoTextureView(tv) }
                runCatching { p.setVideoTextureView(tv) }
            } else {
                runCatching { view.player = null; view.player = p }
            }
        } else {
            val sv = surfaceHook.surfaceView
                ?: findSurfaceView(view)
            valid = sv?.holder?.surface?.isValid == true
            w = sv?.width ?: 0; h = sv?.height ?: 0
            if (sv != null && valid) {
                runCatching { p.clearVideoSurfaceView(sv) }
                runCatching { p.setVideoSurfaceView(sv) }
            } else {
                runCatching { view.player = null; view.player = p }
            }
        }
        view.requestLayout()
        PlayerDiagnostics.record(ctx, "video-force-rebind",
            "$reason render=${renderPath.diag} valid=$valid " +
                "size=${w}x$h " +
                PlayerDiagnostics.snapshotLine())
        publishVisible("rebind-$reason")
    }
    val surfaceCallback = remember {
        object : android.view.SurfaceHolder.Callback {
            override fun surfaceCreated(
                holder: android.view.SurfaceHolder) {
                val sv = surfaceHook.surfaceView
                visibleTracker.onMedia(surfaceHook.mediaId)
                visibleTracker.onSurfaceAttached(
                    sv?.width ?: 0, sv?.height ?: 0,
                    System.currentTimeMillis())
                publishVisible("surface-created")
                // Final word after PlayerView/controller callbacks.
                forceVideoRebind("created")
                scope.launch {
                    delay(750); publishVisible("poster-grace") }
            }
            override fun surfaceChanged(
                holder: android.view.SurfaceHolder,
                format: Int, w: Int, h: Int) {
                val wasUsable = visibleTracker.attached &&
                    visibleTracker.validSize
                visibleTracker.onMedia(surfaceHook.mediaId)
                visibleTracker.onSurfaceAttached(
                    w, h, System.currentTimeMillis())
                publishVisible("surface-changed")
                if (!wasUsable && w > 0 && h > 0)
                    forceVideoRebind("changed-valid")
            }
            override fun surfaceDestroyed(
                holder: android.view.SurfaceHolder) {
                visibleTracker.onSurfaceLost(
                    System.currentTimeMillis())
                publishVisible("surface-destroyed")
                scope.launch {
                    delay(750); publishVisible("poster-grace") }
            }
        }
    }
    /**
     * Poll-sync tracker attachment from the real video view.
     * TextureView has a single-slot SurfaceTextureListener and
     * MediaController owns it (verified 1.7.1 bytecode: it installs
     * its own listener to forward the Surface), so we must never
     * overwrite it; polling isAvailable/size is the safe truth.
     * The same poll backstops SurfaceView callbacks a weak ROM
     * may drop. Called from the 500ms watchdog tick.
     */
    fun syncVideoViewTruth() {
        val view = surfaceHook.view ?: playerViewRef ?: return
        val now = System.currentTimeMillis()
        if (renderPath == RenderPath.TEXTURE_VIEW) {
            val tv = surfaceHook.textureView
                ?: findTextureView(view) ?: return
            surfaceHook.textureView = tv
            if (tv.isAvailable && tv.surfaceTexture != null &&
                tv.width > 0 && tv.height > 0) {
                if (!visibleTracker.attached ||
                    visibleTracker.width != tv.width ||
                    visibleTracker.height != tv.height) {
                    visibleTracker.onMedia(surfaceHook.mediaId)
                    visibleTracker.onSurfaceAttached(
                        tv.width, tv.height, now)
                    publishVisible("texture-available")
                }
            } else if (visibleTracker.attached) {
                visibleTracker.onSurfaceLost(now)
                publishVisible("texture-lost")
            }
        } else {
            val sv = surfaceHook.surfaceView
                ?: findSurfaceView(view) ?: return
            val valid = sv.holder?.surface?.isValid == true
            if (valid && sv.width > 0 && sv.height > 0) {
                if (!visibleTracker.attached) {
                    visibleTracker.onMedia(surfaceHook.mediaId)
                    visibleTracker.onSurfaceAttached(
                        sv.width, sv.height, now)
                    publishVisible("surface-poll-attached")
                    forceVideoRebind("poll-attached")
                }
            } else if (visibleTracker.attached &&
                sv.isAttachedToWindow) {
                // Attached view, invalid surface: the surface was
                // destroyed under us without a callback we saw.
                visibleTracker.onSurfaceLost(now)
                publishVisible("surface-poll-lost")
            }
        }
    }

    /**
     * Execute one repair-ladder step. Position, queue, subtitles,
     * speed and pause state are preserved by construction: REBIND
     * and SWITCH_PATH/RECREATE only change the video VIEW (the
     * player never stops), SOFTWARE rebuilds the decoder in the
     * service keeping queue/position/playWhenReady. A same-position
     * seek nudges a paused decoder to draw into the new surface.
     */
    fun executeRepairStep(step: RepairStep, reason: String) {
        val p = player ?: return
        val mediaId = p.currentMediaItem?.mediaId
            ?: currentMediaId()
        repairDone = repairDone + step
        lastRepairStep = step
        lastRepairAtMs = System.currentTimeMillis()
        // A watchdog REBIND on a merely slow start stays silent;
        // manual steps, escalation past rebind, and confirmed
        // black suspects show progress in the banner.
        repairActive = reason == "manual" ||
            reason.startsWith("error-recovery") ||
            step != RepairStep.REBIND ||
            visibleTracker.suspect == VisibleSuspect.BLACK
        repairAwaitingVerdict = false
        repairDismissedFor = null
        val stepNo = REPAIR_LADDER.indexOf(step) + 1
        repairStatus = "Repairing picture — ${step.plain} " +
            "(step $stepNo of ${REPAIR_LADDER.size - 1})"
        PlayerCoreState.update { it.copy(repairState =
            "done=${repairDone.joinToString(",")} last=$step") }
        PlayerDiagnostics.record(ctx, "repair-step",
            "step=$step reason=$reason render=${renderPath.diag} " +
                "done=${repairDone.joinToString(",")} " +
                "pos=${p.currentPosition} " +
                "suspect=${visibleTracker.suspect} " +
                "pixel=${visibleTracker.pixelVerdict} " +
                "mean=${"%.1f".format(visibleTracker.lastPixelMean)} " +
                PlayerDiagnostics.snapshotLine())
        // A player-error leaves ExoPlayer IDLE with playerError
        // set: rebind/seek alone never clears it. Re-prepare at
        // the saved position (queue, external cues, track
        // selection parameters and speed are untouched, so
        // subtitles survive) and restore the play intent.
        val inError = runCatching { p.playerError != null }
            .getOrDefault(false)
        val savedPos = (recoverySeekTarget
            ?: p.currentPosition).coerceAtLeast(0)
        recoverySeekTarget = null
        val savedPlay = p.playWhenReady
        fun reprepare() {
            if (!inError) return
            runCatching {
                p.prepare()
                if (savedPos > 0) p.seekTo(savedPos)
                p.playWhenReady = savedPlay
            }
            PlayerDiagnostics.record(ctx, "error-recovery-prepare",
                "step=$step reason=$reason pos=$savedPos " +
                    "play=$savedPlay " +
                    PlayerDiagnostics.snapshotLine())
        }
        when (step) {
            RepairStep.REBIND -> {
                forceVideoRebind("repair-$reason")
                reprepare()
                if (!inError && !p.playWhenReady) runCatching {
                    p.seekTo(p.currentPosition) }
            }
            RepairStep.SWITCH_PATH -> {
                val from = renderPath
                val to = from.other()
                // This path sustained black / was judged broken:
                // remember it so the next player screen starts on
                // the other path. Cleared if it later proves.
                rememberBlackPath(from)
                visibleTracker.onRenderPath(
                    to, System.currentTimeMillis())
                renderPath = to
                PlayerCoreState.update {
                    it.copy(renderPath = to.diag,
                        surfaceAttached = false) }
                publishVisible("repair-switch-$reason")
                repairStatus = "Repairing picture — switched to " +
                    "${to.label}, checking… " +
                    "(step $stepNo of ${REPAIR_LADDER.size - 1})"
                scope.launch {
                    delay(600)
                    forceVideoRebind("repair-switch-$reason")
                    reprepare()
                    if (!inError && !p.playWhenReady) runCatching {
                        p.seekTo(p.currentPosition) }
                }
            }
            RepairStep.SOFTWARE -> {
                decoderFallbackFor = mediaId
                decoderSwitchAt = System.currentTimeMillis()
                firstFrameFor = null
                sendDecoderFallback(reason = reason)
            }
            RepairStep.RECREATE -> {
                visibleTracker.onRenderPath(
                    renderPath, System.currentTimeMillis())
                surfaceRecreateTick++
                publishVisible("repair-recreate-$reason")
                scope.launch {
                    delay(600)
                    forceVideoRebind("repair-recreate")
                    reprepare()
                    if (!inError) runCatching {
                        p.seekTo(p.currentPosition) }
                }
            }
            RepairStep.ERROR -> {
                repairStatus = "Picture could not be repaired " +
                    "on this phone for this file."
                p.pause()
                errorText = codecErrorMessage()
            }
        }
    }

    /** Manual "Repair picture": next ladder step now, cycling
     *  back to REBIND when the ladder is exhausted so a user who
     *  still sees black (whatever our pixels claim) can always
     *  run it again. Never a dead button. */
    fun manualRepairPicture() {
        val p = player ?: run {
            overlayText = "Nothing playing to repair"; return }
        if (p.currentTracks.groups.none {
                it.type == C.TRACK_TYPE_VIDEO }) {
            overlayText = "No video picture in this file"; return
        }
        errorText = null
        val softwareDone =
            decoderFallbackFor == p.currentMediaItem?.mediaId
        var step = manualRepairStep(repairDone, softwareDone)
        if (step == null || step == RepairStep.ERROR) {
            // Exhausted (or only the error card left): cycle.
            repairDone = if (softwareDone)
                setOf(RepairStep.SOFTWARE) else emptySet()
            step = RepairStep.REBIND
            PlayerDiagnostics.record(ctx, "repair-cycle",
                "manual restart render=${renderPath.diag} " +
                    PlayerDiagnostics.snapshotLine())
        }
        executeRepairStep(step, "manual")
    }


    /**
     * Foreground player-error auto-recovery. Trial evidence
     * (v2.7.2 Blue): proof=true at 1640x720, player-error ~2.7s
     * later, surface destroyed, black — and the old handler went
     * straight to the error card (only a FIRST decoder error got
     * the software switch). Now a foreground error walks the
     * Repair ladder (rebind+re-prepare -> switch path ->
     * software -> recreate), preserving position/subtitles,
     * bounded by MAX_ERROR_RECOVERY_ATTEMPTS per media episode.
     * Returns true when a recovery step was started; false =
     * ladder exhausted / not applicable, caller shows the honest
     * error. Diagnostics log code, cause chain and recovery.
     */
    fun recoverFromPlayerError(
            error: androidx.media3.common.PlaybackException): Boolean {
        val p = player ?: return false
        val mediaId = p.currentMediaItem?.mediaId ?: return false
        val groups = p.currentTracks.groups
        val hasVideo = groups.any { it.type == C.TRACK_TYPE_VIDEO } ||
            frameEverFor == mediaId || visibleTracker.frameEver
        val knownAudioOnly = groups.isNotEmpty() &&
            groups.none { it.type == C.TRACK_TYPE_VIDEO }
        // Facts, not message text (code169): Media3 messages
        // carry the URI, so the diagnostics sanitizer ate the
        // whole line as [uri]/[redacted] and Blue's error code
        // never reached us. Class names + numbers survive.
        val cause = generateSequence(error.cause) { it.cause }
            .take(3).joinToString(">") { it.javaClass.simpleName }
        val codecEx = generateSequence(error.cause) { it.cause }
            .filterIsInstance<android.media.MediaCodec
                .CodecException>().firstOrNull()
        if (errorRecoveryFor != mediaId) {
            errorRecoveryFor = mediaId
            errorRecoveryAttempts = 0
        }
        val softwareDone = decoderFallbackFor == mediaId
        // The Unisoc c2 decoder rejects HEVC Main10 with
        // ERROR_CODE_DECODING_FAILED (4003) at INIT - twice in a
        // row, before a single frame - not with 4001/4002/4004.
        // 4003 was not in this set, so the ladder started at REBIND
        // and the file sat black until the ladder ran out. Count it
        // as a codec rejection only when nothing has been rendered
        // for this item yet, or the format is a known-risky one, so
        // a mid-playback glitch on a healthy file keeps the old
        // order (REBIND first).
        val videoFormat = groups.firstOrNull {
            it.type == C.TRACK_TYPE_VIDEO }?.let { g ->
            (0 until g.length).firstOrNull { g.isTrackSelected(it) }
                ?.let { g.getTrackFormat(it) } }
        // Per-media only (code167): visibleTracker.frameEver can
        // still hold the PREVIOUS film's frame (core-first-frame
        // replay on screen open, diagnostics 17:55:28), which
        // made Backrooms 4003 look mid-playback and blocked the
        // software switch. frameEverFor is reset per load.
        val noFrameYet = frameEverFor != mediaId
        val decodingFailed =
            SebCodecGate.decodingFailedIsCodecRejection(
                error.errorCode, noFrameYet,
                SebCodecGate.isRisky(videoFormat))
        // code173: codec-operation timeout is a rejection too,
        // under its own guards; 4002 query-failed was missing.
        val timeoutRejection =
            SebCodecGate.timeoutIsCodecRejection(error, noFrameYet)
        val decoderError = decodingFailed || timeoutRejection ||
            error.errorCode in setOf(
            androidx.media3.common.PlaybackException
                .ERROR_CODE_DECODER_INIT_FAILED,
            androidx.media3.common.PlaybackException
                .ERROR_CODE_DECODER_QUERY_FAILED,
            androidx.media3.common.PlaybackException
                .ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            androidx.media3.common.PlaybackException
                .ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)
        // Software timed out too: stop with words, no ladder
        // loop. Only when software is really live — softwareDone
        // alone could mean a switch that never landed.
        if (timeoutRejection && softwareDone &&
                PlayerCoreState.snapshot.softwareDecoder) {
            PlayerDiagnostics.record(ctx, "decoder-timeout-terminal",
                "code=${error.errorCode} ex=$cause dec=" +
                    PlayerCoreState.snapshot.decoderName.ifBlank { "?" } +
                    " gen=${PlayerCoreState.snapshot.decoderGeneration} " +
                    "phase=terminal " +
                    PlayerDiagnostics.snapshotLine())
            errorText = null
            repairActive = true
            repairStatus = "This file cannot be decoded on this " +
                "phone — the software decoder timed out too."
            showControls = true
            return true
        }
        // Codec error with no attached surface is a surface
        // fault first: REBIND before condemning the decoder
        // (bounded, so a surface that never attaches cannot
        // loop REBIND forever).
        // code176/177: seek landed past EOF per container
        // index (2008, Blue). Decide auto-recovery FIRST
        // (code177): a background error must not move the
        // screen position. First step retries the SAME target
        // under CLOSEST_SYNC (set in PlaybackService) — that
        // tells whether the index around the target is bad —
        // then steps back toward lastGood; still 2008 at
        // lastGood = file truncated/corrupt, stop, no loop.
        val ioOutOfRange = error.errorCode ==
            androidx.media3.common.PlaybackException
                .ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
        val autoRecover = shouldAutoRecover(
            PlayerActivity.foreground, hasVideo, knownAudioOnly)
        if (ioOutOfRange && autoRecover) {
            val pos = p.currentPosition.coerceAtLeast(0)
            val uriStr = uris.getOrNull(currentIndex) ?: ""
            val fileLen = runCatching {
                java.io.File(uriStr).takeIf { it.isFile }
                    ?.length() ?: -1L }.getOrDefault(-1L)
            val container = uriStr.substringAfterLast('.', "")
                .take(8).lowercase()
                .filter { it.isLetterOrDigit() }
                .ifBlank { "?" }
            PlayerDiagnostics.record(ctx, "seek-recovery-2008",
                "pos=$pos dur=${p.duration} fileLen=$fileLen " +
                    "container=$container " +
                    "lastGood=$lastGoodPosition " +
                    "attempt=${errorRecoveryAttempts + 1} " +
                    PlayerDiagnostics.snapshotLine())
            if (SeekRecovery.isTerminal(pos,
                    errorRecoveryAttempts, lastGoodPosition)) {
                errorText = null
                repairActive = true
                repairStatus = "This file looks truncated or " +
                    "damaged — playback cannot continue past " +
                    "this point."
                showControls = true
                return true
            }
            val target = SeekRecovery.backoffTarget(
                pos, errorRecoveryAttempts, lastGoodPosition)
            recoverySeekTarget = target
            position = target; subPosition = target
            lastSeekAt = System.currentTimeMillis()
        }
        val surfaceOk = PlayerCoreState.snapshot.surfaceAttached
        val step = if (!autoRecover)
            null
            else if (ioOutOfRange &&
                errorRecoveryAttempts <
                    MAX_ERROR_RECOVERY_ATTEMPTS)
                RepairStep.REBIND
            else if (decoderError && !surfaceOk &&
                errorRecoveryAttempts <
                    MAX_ERROR_RECOVERY_ATTEMPTS)
                RepairStep.REBIND
            else if (decoderError && !softwareDone &&
                errorRecoveryAttempts <
                    MAX_ERROR_RECOVERY_ATTEMPTS)
                // Codec/profile rejection: rebind and view-switch
                // cannot help, go straight to software decoder.
                RepairStep.SOFTWARE
            else errorRecoveryStep(repairDone, softwareDone,
                errorRecoveryAttempts)
        val sinceSwitch = if (SebLastSwitchAt > 0L)
            System.currentTimeMillis() - SebLastSwitchAt else -1L
        PlayerDiagnostics.record(ctx, "player-error-recovery",
            "code=${error.errorCode} name=${error.errorCodeName} " +
                "type=${(error as? androidx.media3.exoplayer
                    .ExoPlaybackException)?.type ?: -1} " +
                "ex=$cause dec=" +
                PlayerCoreState.snapshot.decoderName.ifBlank { "?" } +
                "${if (PlayerCoreState.snapshot.softwareDecoder)
                    "(sw)" else "(hw)"} " +
                "gen=${PlayerCoreState.snapshot.decoderGeneration} " +
                "msSinceSwitch=$sinceSwitch phase=error " +
                "surfaceOk=$surfaceOk " +
                "rejection=${if (decoderError) 1 else 0} " +
                "timeout=${if (timeoutRejection) 1 else 0} " +
                "frames=${if (noFrameYet) 0 else 1} " +
                "fmt=${videoFormat?.sampleMimeType}/" +
                "${videoFormat?.codecs}@" +
                "${videoFormat?.width}x${videoFormat?.height} " +
                "codecEx=" + (codecEx?.let {
                    "err=${it.errorCode} rec=${it.isRecoverable} " +
                        "trans=${it.isTransient} " +
                        "diagLen=${it.diagnosticInfo?.length ?: 0}"
                } ?: "-") + " foreground=" +
                "${PlayerActivity.foreground} hasVideo=$hasVideo " +
                "audioOnly=$knownAudioOnly render=" +
                "${renderPath.diag} pos=${p.currentPosition} " +
                "attempt=${errorRecoveryAttempts + 1}/" +
                "$MAX_ERROR_RECOVERY_ATTEMPTS step=$step " +
                "done=${repairDone.joinToString(",")} " +
                PlayerDiagnostics.snapshotLine())
        if (step == null) return false
        errorRecoveryAttempts++
        errorText = null
        showControls = true
        // The banner that renders repairStatus (5565) only shows
        // when repairActive is set, and a player-error recovery
        // never set it: the user saw a black picture and a spinning
        // ring with no words. Raise the flag for the whole episode.
        repairActive = true
        executeRepairStep(step,
            "error-recovery-${error.errorCodeName}")
        repairStatus = "Video stopped — reloading picture " +
            "(try $errorRecoveryAttempts of " +
            "$MAX_ERROR_RECOVERY_ATTEMPTS): ${step.plain}"
        return true
    }

    // Repair verdict: after a step's grace, judge by PIXELS (or
    // provisional proof where copying is unavailable), never by
    // firstFrame. Success is reported honestly with a "still
    // black" escape, because surface pixels can be fine while an
    // overlay/shutter hid them from the user. Failure keeps the
    // banner up with the next fix one tap away; the watchdog
    // meanwhile continues the same ladder on its own pacing.
    LaunchedEffect(lastRepairAtMs) {
        val step = lastRepairStep ?: return@LaunchedEffect
        if (lastRepairAtMs == 0L || step == RepairStep.ERROR)
            return@LaunchedEffect
        val at = lastRepairAtMs
        val mediaAt = player?.currentMediaItem?.mediaId
        val deadline = at + repairGraceMs(step)
        var proven = false
        while (System.currentTimeMillis() < deadline) {
            delay(500)
            if (lastRepairAtMs != at) return@LaunchedEffect
            if (player?.currentMediaItem?.mediaId != mediaAt)
                return@LaunchedEffect
            proven = visibleTracker.pixelProof ||
                (visibleTracker.pixelUnavailable &&
                    visibleTracker.proof)
            if (proven &&
                System.currentTimeMillis() - at >= 1_500L) break
        }
        if (lastRepairAtMs != at) return@LaunchedEffect
        proven = visibleTracker.pixelProof ||
            (visibleTracker.pixelUnavailable && visibleTracker.proof)
        PlayerDiagnostics.record(ctx, "repair-result",
            "step=$step proven=$proven render=${renderPath.diag} " +
                "pixel=${visibleTracker.pixelVerdict} " +
                "suspect=${visibleTracker.suspect} " +
                PlayerDiagnostics.snapshotLine())
        if (proven) {
            clearRememberedBlackPath(renderPath)
            repairStatus = "Picture is back ✓ — using " +
                "${renderPath.label}."
            repairAwaitingVerdict = true
            delay(6_000)
            if (lastRepairAtMs == at && repairAwaitingVerdict) {
                repairActive = false
                repairAwaitingVerdict = false
                repairDone = emptySet()
                repairStatus = null
            }
        } else if (player?.playWhenReady != true) {
            // Paused: the sampler does not judge a paused frame,
            // so do not claim failure — ask the user instead.
            repairActive = true
            repairAwaitingVerdict = true
            repairStatus = "Repair step done — press play, " +
                "then tell me if the picture is back."
        } else {
            repairAwaitingVerdict = false
            repairStatus = "Still no picture — tap Repair " +
                "picture to try the next fix."
        }
    }
    // Fresh item/queue: the ladder starts over (render path is a
    // device property and deliberately survives).
    LaunchedEffect(queueLoadedTick, currentIndex) {
        repairDone = emptySet()
        repairActive = false
        repairAwaitingVerdict = false
        repairStatus = null
        repairDismissedFor = null
        lastRepairStep = null
        noProofSinceMs = 0L
        errorRecoveryAttempts = 0
        errorRecoveryFor = null
    }

    /** Coalesced relative seek for -10/+10 and double-tap. */
    fun seekBy(deltaMs: Long) {
        val p = player ?: return
        // Base on the clock-driven position state, not raw
        // controller position: when the controller position is
        // frozen (see PlayerPositionClock) +/-10s would seek
        // from the stale frozen time, minutes behind the scene.
        val base = pendingSeekTarget ?: position
        val dur = knownSeekDuration(p.duration, duration)
        val target = (base + deltaMs).coerceIn(0,
            if (dur > 0) (dur - 1000).coerceAtLeast(0) else Long.MAX_VALUE)
        lastSeekAt = System.currentTimeMillis()
        pendingSeekTarget = target
        position = target; subPosition = target
        // Never leave the pre-seek line frozen on screen. The
        // render loop is the ONLY producer of the drawn line
        // (v2.8.6): bump the generation and let it republish for
        // the new position, instead of a second lookup here that
        // can disagree with it (activeText scans every cue with no
        // hold; the loop uses activeTextFast with a 900ms hold, so
        // the same position could give two different lines).
        currentCue = ""
        subGen++
        pendingSeekJob?.cancel()
        pendingSeekJob = scope.launch {
            delay(320)
            val t = pendingSeekTarget ?: return@launch
            pendingSeekTarget = null
            player?.seekTo(t)
        }
    }
    /**
     * Screenshot of the exact displayed frame: PixelCopy of the
     * video SurfaceView (no pause, no blanking), falling back to a
     * MediaMetadataRetriever frame grab when PixelCopy is refused.
     * Saved to Pictures/SeB. Blocked in Vault (FLAG_SECURE).
     */
    fun saveScreenshot() {
        if (vault) {
            overlayText = "Screenshots are blocked in Vault"
            return
        }
        val id = currentMediaId(); val atMs = position
        suspend fun saveBmp(bmp: android.graphics.Bitmap): Boolean =
            withContext(Dispatchers.IO) {
                runCatching {
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Images.Media
                            .DISPLAY_NAME,
                            "SeB-" + System.currentTimeMillis() + ".jpg")
                        put(android.provider.MediaStore.Images.Media
                            .MIME_TYPE, "image/jpeg")
                        if (Build.VERSION.SDK_INT >= 29)
                            put(android.provider.MediaStore.Images.Media
                                .RELATIVE_PATH, "Pictures/SeB")
                    }
                    val uri = ctx.contentResolver.insert(
                        android.provider.MediaStore.Images.Media
                            .EXTERNAL_CONTENT_URI, values)
                        ?: return@runCatching false
                    ctx.contentResolver.openOutputStream(uri)?.use { out ->
                        bmp.compress(
                            android.graphics.Bitmap.CompressFormat.JPEG,
                            92, out)
                    } ?: return@runCatching false
                    true
                }.getOrDefault(false)
            }
        fun announce(ok: Boolean) {
            Toast.makeText(ctx,
                if (ok) "Screenshot saved to Pictures/SeB"
                else "Screenshot not available for this file",
                Toast.LENGTH_SHORT).show()
        }
        fun retrieverFallback() {
            scope.launch {
                val bmp = withContext(Dispatchers.IO) {
                    runCatching {
                        val r = android.media.MediaMetadataRetriever()
                        try {
                            r.setDataSource(ctx, Uri.parse(id))
                            r.getFrameAtTime(atMs * 1000,
                                android.media.MediaMetadataRetriever
                                    .OPTION_CLOSEST)
                        } finally { runCatching { r.release() } }
                    }.getOrNull()
                }
                announce(bmp != null && saveBmp(bmp))
            }
        }
        fun findSurface(v: android.view.View?): android.view.SurfaceView? =
            when (v) {
                is android.view.SurfaceView -> v
                is android.view.ViewGroup -> (0 until v.childCount)
                    .firstNotNullOfOrNull { findSurface(v.getChildAt(it)) }
                else -> null
            }
        // TextureView path: getBitmap is the exact displayed
        // frame (no PixelCopy needed); SurfaceView path below.
        val tv = findTextureView(playerViewRef)
        if (tv != null && tv.width > 0 && tv.height > 0 &&
            tv.isAvailable) {
            val scaleT = minOf(1f, 1920f / maxOf(tv.width, tv.height))
            val bmpT = android.graphics.Bitmap.createBitmap(
                (tv.width * scaleT).toInt().coerceAtLeast(1),
                (tv.height * scaleT).toInt().coerceAtLeast(1),
                android.graphics.Bitmap.Config.ARGB_8888)
            val ok = runCatching { tv.getBitmap(bmpT) != null }
                .getOrDefault(false)
            if (ok) scope.launch { announce(saveBmp(bmpT)) }
            else retrieverFallback()
            return
        }
        val sv = findSurface(playerViewRef)
        if (sv == null || sv.width <= 0 || sv.height <= 0 ||
            Build.VERSION.SDK_INT < 24) {
            retrieverFallback(); return
        }
        val scale = minOf(1f, 1920f / maxOf(sv.width, sv.height))
        val bmp = android.graphics.Bitmap.createBitmap(
            (sv.width * scale).toInt().coerceAtLeast(1),
            (sv.height * scale).toInt().coerceAtLeast(1),
            android.graphics.Bitmap.Config.ARGB_8888)
        runCatching {
            android.view.PixelCopy.request(sv, bmp, { result ->
                if (result == android.view.PixelCopy.SUCCESS)
                    scope.launch { announce(saveBmp(bmp)) }
                else retrieverFallback()
            }, android.os.Handler(android.os.Looper.getMainLooper()))
        }.onFailure { retrieverFallback() }
    }

    /** True when the current item is a series episode: parsed
     *  SxxEyy (library index / filename) or the exact kind the
     *  library handed the player. */
    fun isEpisodeItem(): Boolean =
        episodeRef != null || kinds.getOrNull(currentIndex) == "episode"

    /**
     * Remember this show's intro end from a manual forward seek in
     * the first 2 minutes (honest, user-taught — there is no intro
     * detection of any kind). Later episodes' "Skip intro" then
     * seeks to the remembered point instead of the fixed +85s.
     * Small +10s taps do not teach (see [shouldRememberIntroEnd]);
     * the Skip Intro button itself never calls this, so it cannot
     * push the remembered point further every episode.
     */
    fun noteManualSeek(fromMs: Long, toMs: Long) {
        if (player == null) return
        if (!shouldRememberIntroEnd(fromMs, toMs, isEpisodeItem())) return
        if (duration in 1..600_000) return // only long-form / episodes
        val key = showKeyFor(currentMediaId(), currentTitle())
        val changed = introEnd <= 0 || abs(toMs - introEnd) > 3_000
        IntroStore.setEnd(ctx, key, toMs)
        if (introStart < 0) {
            introStart = fromMs
            IntroStore.setStart(ctx, key, fromMs)
        }
        introEnd = toMs
        if (changed) overlayText = "Intro end remembered for this show"
    }

    /**
     * Play the resolved next episode from its start. Queue target:
     * seek inside the queue. Library-only target: append it to the
     * queue first (so the following episode resolves the same way),
     * then seek. Returns false when there is nothing to play.
     */
    fun playNextEpisode(): Boolean {
        val p = player ?: return false
        val target = nextEpisode ?: return false
        // Finished episode counts as watched, same as Play-now did.
        p.currentMediaItem?.let { cur ->
            Store.saveProgress(ctx, cur.mediaId,
                Long.MAX_VALUE / 2, Long.MAX_VALUE / 2,
                cur.mediaMetadata.title?.toString() ?: "")
        }
        upNextDismissedFor = -1
        upNextCancelledFor = -1
        nextEpHoldFor = -1
        playbackEnded = false
        suppressResumeOnce = true
        val queueIdx = target.queueIndex
        if (queueIdx in 0 until p.mediaItemCount) {
            p.seekTo(queueIdx, 0L)
        } else {
            val uri = target.uri ?: return false
            // Already appended by an earlier tap/auto-advance?
            val existing = (0 until p.mediaItemCount)
                .firstOrNull { p.getMediaItemAt(it).mediaId == uri }
            if (existing != null) {
                p.seekTo(existing, 0L)
            } else {
                p.addMediaItem(MediaItem.Builder()
                    .setUri(uri).setMediaId(uri)
                    .setMediaMetadata(
                        androidx.media3.common.MediaMetadata.Builder()
                            .setTitle(target.title)
                            .setDisplayTitle(target.title)
                            .build())
                    .build())
                p.seekTo(p.mediaItemCount - 1, 0L)
            }
        }
        p.play()
        return true
    }

    val audio = remember { ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    /**
     * ONE switch for embedded text (v2.8.6). Six places used to
     * build trackSelectionParameters by hand - apply, clear,
     * auto-download failure, the off-flag branch, onTracksChanged
     * and the render loop - and any one of them could resurrect
     * embedded English over an external Arabic track. Every
     * caller goes through here; writing the state it already has
     * is a no-op, so calling it per tick is safe.
     */
    fun setEmbeddedText(pl: MediaController, on: Boolean) {
        val disabled = C.TRACK_TYPE_TEXT in
            pl.trackSelectionParameters.disabledTrackTypes
        if (on != disabled) return
        pl.trackSelectionParameters =
            pl.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !on)
                .build()
    }

    /**
     * Attach an external/downloaded subtitle to the playing media
     * (VLC slave style): parse it ourselves and render cues in our
     * overlay. No media-item replacement, no track-selection race —
     * visible immediately, playback uninterrupted.
     */
    fun loadExternalSubtitle(uri: Uri, label: String?, mediaId: String,
                             announce: Boolean = true) {
        externalSubUri = uri
        appliedSubKey = "$mediaId|${uri.path}"
        // ONE swap (v2.8.6): the drawn state changes with the
        // identity, not a parse later. The old code cleared
        // extCues / extActiveText / currentCue at the END of the
        // read+parse, so for that whole window the PREVIOUS track
        // was still on screen (the "English text while Arabic is
        // selected" symptom) and embedded English was still
        // enabled underneath the incoming Arabic. The screen goes
        // blank for the length of the parse instead of wrong.
        subGen++
        extActiveText = ""
        currentCue = ""
        if (extCues.isNotEmpty()) extCues = emptyList()
        player?.let { setEmbeddedText(it, false) }
        playerViewRef?.subtitleView?.apply {
            setCues(emptyList()); visibility = android.view.View.GONE }
        // Clamp absurd saved delays: a stuck offset made applied
        // subtitles invisible while another language worked.
        subDelayMs = SubDelay.get(ctx, mediaId).coerceIn(-30_000, 30_000)
        if (announce) overlayText = "Applying subtitle…"
        scope.launch {
            val cues = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.openInputStream(uri)?.use { input ->
                        SafePaths.readCapped(input, 10 * 1024 * 1024)?.let {
                            SubtitleEngine.parse(
                                SubtitleDownloader.decodeSubtitleText(it)) }
                    }
                }.getOrNull() ?: emptyList()
            }
            if (player?.currentMediaItem?.mediaId != mediaId &&
                uris.getOrNull(currentIndex) != mediaId) return@launch
            // A slower parse of a previous pick must not overwrite
            // the subtitle chosen after it (same media, new file).
            if (externalSubUri != uri) return@launch
            // Whole-hour offset judged against the real film length,
            // then fps time-scale: 23.976-timed cues on a 25fps-
            // timed file (Love: last cue 2:12:25 on a 2:09:22 film)
            // are scaled by 23.976/25 instead of drifting ~3 min
            // past the dialogue. The remembered choice for this
            // exact file supplies candidate fps/scale; the span
            // check inside cueFit re-verifies it every load, so a
            // stale choice can never double-scale or break a fit.
            val durMs = player?.duration?.takeIf { it > 0 } ?: duration
            val choice = SubtitleChoice.forFile(ctx, mediaId, uri.path)
            val subFps = choice?.subFps?.takeIf { it > 0 }
                ?: SubtitleDownloader.fpsHint(
                    (label ?: "") + " " + (uri.path ?: ""))
            val vidFps = currentVideoFps()
            subRefitFor = if (durMs <= 0) mediaId else null
            val fit = withContext(Dispatchers.IO) {
                SubtitleEngine.cueFit(cues, durMs, subFps, vidFps) }
            // Native cue timing ALWAYS (code52): the durMs<=0 path
            // used to apply the stored choice scale, so a legacy
            // 0.959 (23.976/25) scale silently shrank every cue
            // whenever the file was attached before duration was
            // known, then the READY refit un-shrank them — lines
            // drifted, then jumped. No fps scaling, no invented
            // clock: cues land on the player's own position.
            val fitted = fit.scaledCues
            // Fit verdict (code53): cueFit's score/span used to be
            // computed here and thrown away, so a saved file for
            // the wrong cut mounted silently ("1514 lines, no
            // line showing"). Judge it now and log the evidence.
            // CLEAR mismatch only: validate() failing on a long
            // film (span/duration mismatch, ends before halfway,
            // runs past the end, signs-only, most lines outside)
            // or no line overlapping the film at all. The ~45
            // score line is corroboration, never a sole trigger:
            // density/gap/coverage penalties can push a correct
            // sparse-dialogue file under it, so score alone must
            // not reject or flag a good file. Cues stay mounted
            // even when flagged — unmounting would leave no
            // subtitles at all if the verdict is wrong, and the
            // sheet warning + Try next is the fix path. Unknown
            // duration defers judgement to the READY refit,
            // which reloads through here with a real duration.
            val verdict = SubtitleEngine.validate(fitted, durMs)
            val clearMismatch = fitted.isNotEmpty() && !verdict.ok &&
                (durMs >= 20 * 60_000L || verdict.overlapping == 0)
            extSubFitWarning = if (clearMismatch)
                "This subtitle doesn't match this film: " +
                    verdict.reason + ". Tap \u201cTry next\u201d below."
                else null
            DiagnosticsLog.subtitle(ctx,
                "external fit label=${label ?: "?"} " +
                "cues=${fitted.size} " +
                "score=${"%.1f".format(fit.score)} " +
                "first=${fit.firstMs} last=${fit.lastMs} " +
                "dur=$durMs spanMismatch=${fit.spanMismatch} " +
                "ok=${verdict.ok} clearMismatch=$clearMismatch " +
                "reason=${verdict.reason}")
            if (fitted.isEmpty()) {
                extCues = emptyList(); extSubLabel = null
                extSubFitWarning = null
                extSubScale = 1.0; extSubRelease = null; extSubFps = 0.0
                // v2.7.1 (audit H6): unreadable external file must not
                // leave the embedded text track disabled = no subs.
                player?.let { setEmbeddedText(it, true) }
                if (announce) overlayText = "Subtitle file not readable"
            } else {
                extCues = fitted; extActiveText = ""; currentCue = ""; subGen++
                // Single source: external cues own screen. Kill embedded
                // text/bitmap rendering immediately (English PGS over Arabic).
                playerViewRef?.subtitleView?.apply {
                    setCues(emptyList()); visibility = android.view.View.GONE }
                extSubScale = fit.scale
                extSubRelease = choice?.releaseName
                    ?.takeIf { it.isNotBlank() }
                extSubFps = subFps
                subPosition = player?.currentPosition ?: subPosition
                extSubLabel = label ?: "Downloaded subtitle"
                DiagnosticsLog.subtitle(ctx,
                    "external applied label=$extSubLabel cues=${fitted.size} scale=$extSubScale delay=$subDelayMs")
                // Embedded text off so lines never double up:
                // drop the language overrides first, then the ONE
                // switch (no second copy of the parameter build).
                player?.let { pl ->
                    pl.trackSelectionParameters =
                        pl.trackSelectionParameters.buildUpon()
                            .clearOverridesOfType(C.TRACK_TYPE_TEXT).build()
                    setEmbeddedText(pl, false)
                }
                if (announce) overlayText = if (clearMismatch)
                    "Subtitle doesn't match this film — " +
                        "Captions \u2192 Try next"
                    else cleanSubtitleSource(extSubLabel ?: "")
                        .substringBefore(" ·") + " subtitles on ✓"
            }
        }
    }

    /** Embedded text override. Order: the user's explicit
     *  embedded pick for this file first (Arabic stays Arabic —
     *  code52), else English default, saved preference, Arabic.
     *  Preferred languages alone let a forced/default track win,
     *  and the frozen service also prefers English, so an
     *  explicit override is the only thing that holds a pick.
     *  Idempotent: re-asserting the already-selected language
     *  is a no-op, so onTracksChanged can call this safely
     *  without an override loop. Returns true when a track of
     *  the winning language is selected after the call. */
    fun selectEmbedded(pl: MediaController,
                       explicitLang: String? = null,
                       explicitOrdinal: Int = 0): Boolean {
        val groups = pl.currentTracks.groups
            .filter { it.type == C.TRACK_TYPE_TEXT }
        if (groups.isEmpty()) return false
        val prefs = SubtitleMemory.embeddedLangOrder(
            Settings.prefSubLang, explicitLang)
        for (lang in prefs) {
            var seen = -1
            for (g in groups) for (i in 0 until g.length) {
                if (SubtitleMemory.normalizeLang(
                        g.getTrackFormat(i).language) == lang) {
                    seen++
                    if (lang == explicitLang && seen < explicitOrdinal)
                        continue
                    if (g.isTrackSelected(i) &&
                        C.TRACK_TYPE_TEXT !in
                        pl.trackSelectionParameters.disabledTrackTypes)
                        return true // already holding; no churn
                    pl.trackSelectionParameters =
                        pl.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(
                                C.TRACK_TYPE_TEXT, false)
                            .setOverrideForType(
                                TrackSelectionOverride(
                                    g.mediaTrackGroup, i))
                            .build()
                    DiagnosticsLog.subtitle(ctx,
                        "embedded selected lang=$lang")
                    return true
                }
            }
        }
        return false
    }

    fun clearExternalSubtitle(mediaId: String?, rememberOff: Boolean) {
        DiagnosticsLog.subtitle(ctx, "external cleared off=$rememberOff")
        extCues = emptyList(); extSubLabel = null
        extSubFitWarning = null
        extSubScale = 1.0; extSubRelease = null; extSubFps = 0.0
        externalSubUri = null; appliedSubKey = null
        currentCue = ""
        // Dual is an independent second track (code52): switching
        // or clearing the primary must not drop it. It is cleared
        // only by its own toggle / a new item (then restored from
        // the remembered pick for that item).
        extActiveText = ""
        // v2.7.1 (audit H6): embedded text back on after clearing.
        player?.let { setEmbeddedText(it, true) }
        if (mediaId != null && rememberOff)
            SubtitleMemory.setOff(ctx, mediaId, true)
    }

    /** Restore the remembered dual track for [mediaId] once. */
    var dualRestoredFor by remember { mutableStateOf<String?>(null) }
    fun restoreDualSubtitle(mediaId: String) {
        if (dualLines.isNotEmpty() || dualRestoredFor == mediaId)
            return
        val uri = SubtitleMemory.dualUri(ctx, mediaId)
            ?.let { runCatching { Uri.parse(it) }.getOrNull() }
            ?: return
        dualRestoredFor = mediaId
        scope.launch {
            val parsed = withContext(Dispatchers.IO) {
                runCatching { SubtitleEngine.parse(
                    ctx.contentResolver.openInputStream(uri)
                        ?.use { input -> SafePaths.readCapped(
                            input, 10 * 1024 * 1024)?.let {
                            SubtitleDownloader
                                .decodeSubtitleText(it) } }
                        ?: "").map {
                        Triple(it.startMs, it.endMs, it.text) }
                }.getOrDefault(emptyList()) }
            // Land only on the film it was picked for, and never
            // over a dual track picked by hand meanwhile.
            if (player?.currentMediaItem?.mediaId == mediaId &&
                dualLines.isEmpty()) dualLines = parsed
        }
    }

    /**
     * Auto-apply for [mediaId] (code52 order): the user's
     * explicit per-file pick first — embedded track, picked
     * external file, or downloaded language (Arabic stays
     * Arabic) — then the English-default downloaded file, then
     * a sidecar, then embedded English-default. Respects an
     * explicit subtitles-off choice. Safe to re-run on seek /
     * resume / repair / reattach: it re-asserts the same pick,
     * it never re-decides the language.
     */
    fun applyRememberedSubtitle(p: MediaController, mediaId: String) {
        if (SubtitleMemory.isOff(ctx, mediaId)) {
            // Re-assert OFF on embedded text too (audit A):
            // reopen/transition must not resurrect embedded subs.
            setEmbeddedText(p, false)
            extCues = emptyList(); extSubLabel = null
            externalSubUri = null; dualLines = emptyList()
            dualActiveText = ""
            return
        }
        restoreDualSubtitle(mediaId)
        val sel = SubtitleMemory.selected(ctx, mediaId)
        when (sel?.kind) {
            SubtitleMemory.SelectionKind.EMBEDDED -> {
                // Embedded pick owns the screen: no downloaded
                // English file, sidecar or auto-download may
                // override it. Tracks may not be known yet —
                // onTracksChanged re-asserts the override, and
                // the preferred-language order set at load puts
                // this language first until then.
                if (appliedSubKey?.startsWith("$mediaId|") == true &&
                    extCues.isNotEmpty()) {
                    extCues = emptyList(); extSubLabel = null
                    externalSubUri = null; appliedSubKey = null
                    extActiveText = ""
                }
                selectEmbedded(p, sel.language, sel.trackOrdinal)
                return
            }
            SubtitleMemory.SelectionKind.EXTERNAL -> {
                val uri = sel.uri?.let {
                    runCatching { Uri.parse(it) }.getOrNull() }
                if (uri != null) {
                    if (appliedSubKey != "$mediaId|${uri.path}" ||
                        extCues.isEmpty())
                        loadExternalSubtitle(uri, "Subtitle file",
                            mediaId, announce = false)
                    return
                }
            }
            else -> Unit
        }
        val remembered = SubtitleMemory.autoApply(
            ctx, mediaId, Settings.prefSubLang.ifBlank { "en" })
        // Sidecar only with no explicit pick: an English sidecar
        // must not replace a chosen Arabic download that is
        // temporarily unreadable.
        val file = remembered?.first
            ?: if (sel == null) SubtitleEngine.findSidecar(
                        mediaId, Settings.prefSubLang)
               else null
        // Vault: never auto-download subtitles — the search
        // sends the film title + file hash to OpenSubtitles,
        // which a Vault film must never leak. Embedded /
        // remembered / manually picked subtitles still work.
        if (file == null && !vault &&
            Settings.subtitleAutoDownload &&
            appliedSubKey != "$mediaId|auto") {
            appliedSubKey = "$mediaId|auto"
            autoSubJob?.cancel()
            autoSubJob = scope.launch {
                runCatching {
                    // Explicit pick > saved preference > English
                    // default: auto-download must never fetch
                    // English over a saved Arabic preference.
                    val autoLang = SubtitleMemory.autoLangOrder(
                        Settings.prefSubLang, sel?.language).first()
                    // Unmapped picked language: search it as-is,
                    // never substitute English.
                    val code3 = SubtitleLanguages.firstOrNull {
                        SubtitleMemory.normalizeLang(it.second) ==
                            autoLang }?.first ?: autoLang
                    // A pick made after this attempt was queued
                    // wins outright: re-read the selection (the
                    // captured one may predate an Arabic tap) and
                    // abort instead of downloading English over it.
                    fun stillAutoIntent(): Boolean {
                        if (appliedSubKey != "$mediaId|auto")
                            return false
                        if (SubtitleMemory.isOff(ctx, mediaId))
                            return false
                        val nowSel = SubtitleMemory.selected(
                            ctx, mediaId)
                        return nowSel == null ||
                            SubtitleMemory.normalizeLang(
                                nowSel.language) == autoLang
                    }
                    if (!stillAutoIntent()) return@runCatching
                    // Ranked by sync (release + duration + fps),
                    // then best measured cue fit among the top
                    // candidates — never first-that-parses and
                    // never re-sorted by downloads (Love).
                    val durMs = player?.duration?.takeIf { it > 0 }
                        ?: duration
                    val found = SubtitleDownloader.search(
                        ctx, mediaId, currentTitle(), code3,
                        durMs, currentVideoFps())
                    if (!stillAutoIntent()) return@runCatching
                    val dl = runCatching {
                        SubtitleDownloader.downloadBestFit(
                            ctx, found, mediaId, durMs,
                            currentVideoFps(), maxTry = 5,
                            // Stop between candidates the moment
                            // this attempt stops being the intent.
                            shouldStop = { !stillAutoIntent() })
                    }.getOrNull()
                    // A pick made while searching wins: only
                    // apply when this auto attempt is still the
                    // current intent for the same film.
                    if (dl != null && stillAutoIntent() &&
                        player?.currentMediaItem?.mediaId == mediaId) {
                        subDelayMs = SubDelay.activateLanguage(
                            ctx, mediaId, autoLang,
                            sel?.language ?: SubtitleMemory
                                .language(ctx, mediaId))
                        loadExternalSubtitle(
                            Uri.fromFile(dl.file),
                            (languageName(autoLang)
                                ?: "English") +
                                " · Auto • ${dl.result.releaseName}",
                            mediaId, announce = false)
                    } else if (stillAutoIntent()) player?.let { pl ->
                        // Auto-download failed: embedded text
                        // must come back, never silent no-subs.
                        // Only while still the current intent —
                        // re-enabling text after a user pick would
                        // resurrect embedded English over it.
                        setEmbeddedText(pl, true)
                    }
                }
            }
        }
        if (file == null) {
            if (appliedSubKey?.startsWith("$mediaId|") != true) {
                extCues = emptyList(); extSubLabel = null
                externalSubUri = null
                // No external sub: embedded, explicit language
                // first, else English default.
                selectEmbedded(p, sel?.language,
                    sel?.trackOrdinal ?: 0)
            }
            return
        }
        val key = "$mediaId|${file.absolutePath}"
        if (appliedSubKey == key && extCues.isNotEmpty()) return
        val lang = remembered?.second
            ?: SubtitleMemory.language(ctx, mediaId)
        // This language's own delay, not the previous language's.
        if (lang != null) subDelayMs = SubDelay.activateLanguage(
            ctx, mediaId, lang,
            sel?.language ?: SubtitleMemory.language(ctx, mediaId))
        loadExternalSubtitle(Uri.fromFile(file),
            (languageName(lang) ?: "Subtitle") + " • ${file.name}",
            mediaId, announce = false)
    }

    val subLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val p = player
        if (uri != null && p != null) {
            try {
                ctx.contentResolver.takePersistableUriPermission(
                    uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) { }
            val cur = p.currentMediaItem
            if (cur != null) {
                // Explicit pick: remembered for this file, so a
                // reopen/transition restores it instead of the
                // English default taking over (code52).
                SubtitleMemory.rememberSelected(ctx, cur.mediaId,
                    SubtitleMemory.Selection(
                        SubtitleMemory.SelectionKind.EXTERNAL,
                        uri = uri.toString()))
                loadExternalSubtitle(uri, "Subtitle file", cur.mediaId)
            }
        }
    }

    /**
     * Load [uris] as the queue. Used on first connect and again when
     * onNewIntent delivers a new video while PiP/backgrounded
     * (queueSeq changes). Tells the service first so a sticky
     * software-decoder fallback resets to hardware for a new queue.
     */
    fun loadQueue(controller: MediaController) {
        if (uris.isEmpty()) {
            // Reattach from notification: keep the existing queue untouched.
            currentIndex = controller.currentMediaItemIndex.coerceAtLeast(0)
            controller.currentMediaItem?.let {
                applyRememberedSubtitle(controller, it.mediaId)
            }
            queueLoadedTick++
            return
        }
        loadedQueueSeq = queueSeq
        // v2.7.1 (audit H3/M7): capture the queue generation; an
        // async ack for an older queue must never resurrect it
        // after exit or after a newer video was tapped.
        val seqAtLoad = queueSeq
        manualOrientation = false
        zoomScale = 1f; zoomPanX = 0f; zoomPanY = 0f
        abA = -1L; abB = -1L
        extCues = emptyList(); extSubLabel = null
        currentCue = ""; dualLines = emptyList()
        dualRestoredFor = null; dualActiveText = ""
        errorText = null
        decoderFallbackFor = null
        firstFrameFor = null
        frameEverFor = null
        // code171: reset synchronously, not only in the
        // queueLoadedTick LaunchedEffect (which can run after
        // the first error and leave attempts exhausted).
        errorRecoveryAttempts = 0
        errorRecoveryFor = null
        repairDone = emptySet()
        // Next/new item must never inherit the previous item's
        // duration, position, poster or visible-frame proof.
        duration = 0L; position = 0L; subPosition = 0L
        posterBmp = null; centreStalled = false
        uris.getOrNull(startIndex)?.let {
            visibleTracker.onMedia(it); publishVisible("load") }
        upNextDismissedFor = -1
        upNextCancelledFor = -1
        playbackEnded = false
        nextEpHoldFor = -1
        episodeRef = null
        nextEpisode = null
        var proactiveSoftwareSent = false
        fun doLoad() {
            if (queueSeq != seqAtLoad) return
            val start = startIndex.coerceIn(0, uris.lastIndex)
            // Proactive software start (v2.7.0): when the name
            // already says HEVC 10-bit/AV1 and this phone has no
            // hardware decoder for it, starting on hardware only
            // buys a black screen + watchdog delay. Switch first,
            // load on the service ack. A misnamed file (H.264 in
            // the name, HEVC Main10 inside) is still caught by
            // the black-video watchdog. Once per queue load.
            if (!proactiveSoftwareSent) {
                proactiveSoftwareSent = true
                // Vault files are hashed/renamed: the filename
                // says nothing about the codec (and must not be
                // treated as a release name). Title hint only;
                // the real decision is SebCodecGate on the track
                // format in onTracksChanged.
                val hint = (titles.getOrNull(start) ?: "") +
                    if (vault) "" else " " +
                    runCatching { java.net.URLDecoder.decode(
                        uris[start].substringBefore('?')
                            .substringAfterLast('/'), "UTF-8") }
                        .getOrDefault(uris[start])
                val assessment = CodecCompat.assessName(hint)
                if (assessment.risky ||
                    DecoderMemory.rememberedFile(ctx, uris[start])) {
                    decoderFallbackFor = uris[start]
                    decoderSwitchAt = System.currentTimeMillis()
                    overlayText = "Preparing software decoder…"
                    sendDecoderFallback(controller) { doLoad() }
                    return
                }
            }
            currentIndex = start
            val savedProgress = Store.progress(ctx, uris.getOrElse(start) { "" })
            val saved = savedProgress?.posMs ?: 0L
            // A corrupt/near-end resume position makes local MKVs sit
            // black + buffering with unknown duration forever. Only
            // resume sane positions well inside the stored duration.
            val resume = if (Settings.resumeOn &&
                saved > Settings.resumeThresholdSec * 1000L &&
                saved < 12 * 3_600_000L &&
                (savedProgress == null || savedProgress.durMs <= 0 ||
                    saved < savedProgress.durMs * 95 / 100)) saved else 0L
            // Set items + prepare IMMEDIATELY; only the start item gets
            // a fast cached-poster lookup, no thumbnail extraction here.
            val items = uris.mapIndexed { i, u ->
                val rawTitle = titles.getOrNull(i) ?: ""
                val parsed = SubtitleDownloader.parse(u, rawTitle)
                val year = parsed.year
                    ?: Regex("(19|20)\\d{2}").find(rawTitle)
                        ?.value?.toIntOrNull()
                // Full real title for the notification/QS tile —
                // never a placeholder. Parsed title (with year /
                // episode) beats a raw release filename; a clean
                // library title beats both when it is not junk.
                val clean = rawTitle.substringBefore("  •").trim()
                val fullTitle = when {
                    clean.isNotBlank() &&
                        !clean.equals("Video", true) &&
                        clean.length <= 80 &&
                        !clean.contains(Regex(
                            "(?i)1080p|720p|2160p|web-?dl|bluray|x26[45]")) ->
                        clean
                    parsed.title.isNotBlank() -> parsed.describe()
                    clean.isNotBlank() -> clean
                    else -> "SeB Player"
                }
                // Artwork is attached asynchronously by
                // PlaybackService (poster -> frame -> app logo);
                // no decode on the main thread at play time.
                // Vault: the item itself must carry only the
                // generic card. The real title in metadata leaked
                // to the lock-screen/QS card whenever the mediaId
                // did not contain a vault path (playStream vault
                // flag) — PlaybackService also keys off the
                // seb_vault extras flag below.
                MediaItem.Builder()
                    .setUri(u)
                    .setMediaId(u)
                    .setMediaMetadata(
                        androidx.media3.common.MediaMetadata.Builder()
                            .setTitle(if (vault) "SeB Player" else fullTitle)
                            .setDisplayTitle(
                                if (vault) "SeB Player" else fullTitle)
                            .setArtist(if (vault) "SeB Player"
                                else year?.toString() ?: "SeB Player")
                            .setAlbumTitle("SeB Player")
                            .apply { if (vault) setExtras(
                                android.os.Bundle().apply {
                                    putBoolean("seb_vault", true) }) }
                            .build())
                    .build()
            }
            if (savedProgress != null &&
                savedProgress.durMs >= MIN_SEEK_DURATION_MS &&
                savedProgress.durMs < Long.MAX_VALUE / 4)
                duration = savedProgress.durMs
            if (resume > 0) { position = resume; subPosition = resume }
            controller.setMediaItems(items, start, resume)
            controller.playbackParameters =
                PlaybackParameters(Settings.defaultSpeed.coerceIn(0.25f, 3f), 1f)
            controller.trackSelectionParameters = controller.trackSelectionParameters.buildUpon()
                .setPreferredAudioLanguage(Settings.prefAudioLang.ifBlank { null })
                // Explicit per-file pick first (code52), else
                // English default, saved preference, Arabic.
                // Preferred order only guides Media3 until the
                // explicit override / external cues land; it must
                // never argue against the user's Arabic pick.
                .setPreferredTextLanguages(
                    *SubtitleMemory.embeddedLangOrder(
                        Settings.prefSubLang,
                        SubtitleMemory.selected(ctx, uris[start])
                            ?.language)
                        .toTypedArray())
                .setSelectUndeterminedTextLanguage(true)
                .build()
            PlayerDiagnostics.record(ctx, "load-queue",
                "media=" + PlayerDiagnostics.hashId(uris[start]) +
                    " resume=" + resume + " " +
                    PlayerDiagnostics.snapshotLine())
            controller.prepare()
            controller.play()
            // Professional media notification: attach cached poster
            // artwork asynchronously (never decode on main thread).
            if (!vault) scope.launch {
                // Cache key includes year: looking up with year=null
                // missed every poster cached with a year (no artwork
                // in the QS tile). PlaybackService also guarantees
                // artwork with frame/logo fallbacks.
                val parsed = SubtitleDownloader.parse(uris[start],
                    titles.getOrNull(start))
                val bmp = withContext(Dispatchers.IO) {
                    runCatching {
                        Poster.cached(ctx, "movie", parsed.title,
                            parsed.year)
                            ?: Poster.cached(ctx, "series",
                                parsed.title, parsed.year)
                            ?: Poster.cached(ctx, "movie",
                                parsed.title, null)
                    }.getOrNull()
                }
                if (bmp != null) runCatching {
                    val out = java.io.ByteArrayOutputStream()
                    // Wide full-bleed card crop, same as
                    // PlaybackService — no fitted portrait poster
                    // inside the media card.
                    notificationArtwork(bmp, wide = true)
                        .compress(android.graphics.Bitmap.CompressFormat.JPEG,
                        80, out)
                    val cur = controller.currentMediaItem
                    // Only the item this poster belongs to.
                    if (cur != null && cur.mediaId == uris[start] &&
                        cur.mediaMetadata.artworkData == null) {
                        controller.replaceMediaItem(start, cur.buildUpon()
                            .setMediaMetadata(cur.mediaMetadata.buildUpon()
                                .setArtworkData(out.toByteArray(),
                                    androidx.media3.common.MediaMetadata
                                        .PICTURE_TYPE_FRONT_COVER)
                                .build()).build())
                    }
                }
            }
            if (audioPreset != "Flat" || boostDb > 0f) applyAudioFx(0)
            queueLoadedTick++ // watchdog starts from the loaded item
            restoreAudioDelay()
            applyRememberedSubtitle(controller, uris[start])
        }
        // Reset sticky software decoder for a genuinely new queue
        // BEFORE setting items, so hardware is tried first again.
        // Bounded ack (code140): doLoad ran ONLY from the ack
        // listener, so a service that never acks (busy/hung
        // decoder rebuild) left the player processing forever
        // with nothing loaded. Load exactly once: on ack, on
        // send failure, or after 8s.
        var loadFired = false
        fun fireLoad() {
            if (loadFired) return
            loadFired = true
            doLoad()
        }
        dualScope.launch {
            delay(8_000)
            if (!loadFired) {
                PlayerDiagnostics.record(ctx,
                    "new-queue-ack-timeout",
                    PlayerDiagnostics.snapshotLine())
                fireLoad()
            }
        }
        val sent = runCatching {
            val args = Bundle().apply {
                putStringArrayList("ids", ArrayList(uris))
            }
            val future = controller.sendCustomCommand(
                SessionCommand("seb.new_queue", Bundle.EMPTY), args)
            future.addListener({
                android.os.Handler(android.os.Looper.getMainLooper())
                    .post { fireLoad() }
            }, MoreExecutors.directExecutor())
            true
        }.getOrDefault(false)
        if (!sent) fireLoad()
    }

    DisposableEffect(Unit) {
        val token = SessionToken(ctx, ComponentName(ctx, PlaybackService::class.java))
        val future = MediaController.Builder(ctx, token).buildAsync()
        future.addListener({
            val controller = runCatching { future.get() }.getOrNull()
                ?: return@addListener
            player = controller
            playWhenReadyState = controller.playWhenReady
            isPlaying = controller.isPlaying
            PlayerActivity.activeController = controller
            onController(controller)
            loadQueue(controller)
        }, MoreExecutors.directExecutor())
        onDispose {
            player?.let { saveNow(ctx, it) }
            MediaController.releaseFuture(future)
        }
    }
    // Bounded connect (code140): a service bind that never
    // completes left player=null, poster + centre S forever.
    // Honest error card (Back works) instead of infinite load.
    LaunchedEffect(Unit) {
        delay(15_000)
        if (player == null && errorText == null) {
            PlayerDiagnostics.record(ctx, "controller-timeout",
                PlayerDiagnostics.snapshotLine())
            errorText = "The player service did not start. " +
                "Go back and tap the film again."
        }
    }
    // New video delivered to the running (PiP/backgrounded) activity.
    LaunchedEffect(queueSeq, player) {
        val p = player ?: return@LaunchedEffect
        if (queueSeq != loadedQueueSeq && uris.isNotEmpty()) loadQueue(p)
    }

    LaunchedEffect(player) {
        val p = player ?: return@LaunchedEffect
        var prevIndex = p.currentMediaItemIndex
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(
                    playWhenReady: Boolean, reason: Int) {
                playWhenReadyState = playWhenReady }
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                playWhenReadyState = p.playWhenReady
                // Playing audio/subtitles over a black screen must
                // NOT clear a codec error (Backrooms): only a
                // rendered frame, or an audio-only item, does.
                if (playing && (firstFrameFor ==
                        p.currentMediaItem?.mediaId ||
                        (p.playbackState == Player.STATE_READY &&
                            p.currentTracks.groups.isNotEmpty() &&
                            p.currentTracks.groups.none {
                                it.type == C.TRACK_TYPE_VIDEO })))
                    errorText = null
                onRefreshPip() }
            override fun onRenderedFirstFrame() {
                errorText = null // frame on screen: any codec card is stale
                p.currentMediaItem?.mediaId?.let {
                    firstFrameFor = it; frameEverFor = it
                    visibleTracker.onMedia(it)
                    visibleTracker.onFirstFrame(it,
                        PlayerCoreState.snapshot.surfaceAttached)
                    publishVisible("first-frame") }
                reapplyCover("first-frame")
            }
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                // NOTE: videoSize is known from the format even when the
                // decoder renders nothing (HEVC Main10 black screen on
                // weak phones). Only onRenderedFirstFrame proves a
                // picture, so it alone feeds the watchdog. It does
                // drive surface aspect (incl. rotation metadata and
                // the NextLib software-fallback path, same callback).
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val asp = AspectMath.videoAspect(
                        videoSize.width, videoSize.height,
                        videoSize.pixelWidthHeightRatio,
                        videoSize.unappliedRotationDegrees)
                    videoAspect = asp
                    videoAspectFor =
                        p.currentMediaItem?.mediaId ?: ""
                    coverArgs.liveAspect = asp
                    coverArgs.liveAspectFor = videoAspectFor
                    reapplyCover("size")
                    // Rotate as soon as the real size is known —
                    // waiting for the track poll left landscape films
                    // sitting portrait/black for seconds. A manual
                    // rotate-button choice is never overridden.
                    if (!manualOrientation) {
                        val rot = videoSize.unappliedRotationDegrees % 180 != 0
                        val w = if (rot) videoSize.height else videoSize.width
                        val h = if (rot) videoSize.width else videoSize.height
                        // Portrait-open fills portrait (VLC style);
                        // rotating the phone goes landscape normally.
                        val target = android.content.pm.ActivityInfo
                            .SCREEN_ORIENTATION_SENSOR
                        val act = ctx as? android.app.Activity
                        if (act != null && act.requestedOrientation != target)
                            runCatching { act.requestedOrientation = target }
                    }
                }
            }
            override fun onRepeatModeChanged(mode: Int) {
                // Media3: OFF=0, ONE=1, ALL=2 -> UI: 0 off, 1 all, 2 one.
                repeatMode = when (mode) {
                    Player.REPEAT_MODE_ALL -> 1
                    Player.REPEAT_MODE_ONE -> 2
                    else -> 0
                }
            }
            override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) {
                // External downloaded cues are the single source;
                // embedded English must never render over Arabic.
                currentCue = if (extCues.isNotEmpty()) ""
                    else SubtitleEngine.embeddedCueText(cueGroup.cues.map { it.text?.toString() })
            }
            override fun onTracksChanged(
                    tracks: androidx.media3.common.Tracks) {
                // Tracks arrive after prepare / decoder rebuild
                // (repair SOFTWARE step, resume): the service's
                // English preference can select English before
                // our override lands — the mid-film flip. Re-
                // assert the SAME decision, never a new one:
                // external cues showing -> embedded stays off;
                // explicit embedded pick -> that language;
                // explicit downloaded/external -> leave tracks
                // alone (external load disables text itself).
                // selectEmbedded is idempotent, so the override
                // this triggers cannot loop.
                val mediaId = p.currentMediaItem?.mediaId ?: return
                // Codec gate from TRACK format (hashed names hide HEVC
                // Main10 from assessName): switch once, no watchdog wait.
                // code171: an unrenderable track may be present
                // but NOT selected; selected-only lookup returned
                // null, isRisky(null)=false, gate never fired.
                val videoFormat = tracks.groups.firstOrNull {
                    it.type == C.TRACK_TYPE_VIDEO }?.let { g ->
                    (0 until g.length).firstOrNull {
                        g.isTrackSelected(it) }?.let { g.getTrackFormat(it) }
                        ?: if (g.length > 0) g.getTrackFormat(0)
                           else null }
                // code171: aspect from track format too —
                // onVideoSizeChanged may never fire when the
                // decoder errors, leaving videoAspect=0 and the
                // portrait view full-screen stretched.
                // code177: format aspect is FALLBACK only — it
                // overwrote the real onVideoSizeChanged size
                // (Love stretched 29%).
                videoFormat?.let { f ->
                    if ((videoAspect <= 0f ||
                            videoAspectFor != mediaId) &&
                            f.width > 0 && f.height > 0) {
                        val asp = AspectMath.videoAspect(
                            f.width, f.height,
                            f.pixelWidthHeightRatio, f.rotationDegrees)
                        videoAspect = asp
                        videoAspectFor = mediaId
                        if (coverArgs.liveAspect <= 0f ||
                                coverArgs.liveAspectFor != mediaId) {
                            coverArgs.liveAspect = asp
                            coverArgs.liveAspectFor = mediaId
                        }
                    }
                }
                reapplyCover("tracks")
                val anyVideoSupported = tracks.groups
                    .filter { it.type == C.TRACK_TYPE_VIDEO }
                    .any { g -> (0 until g.length).any {
                        g.isTrackSupported(it) } }
                val hasVideoGroup = tracks.groups.any {
                    it.type == C.TRACK_TYPE_VIDEO }
                if ((DecoderMemory.rememberedClass(ctx, videoFormat) ||
                        SebCodecGate.isRisky(videoFormat) ||
                        SebCodecGate.needsSoftwareFallback(
                            hasVideoGroup, anyVideoSupported,
                            decoderFallbackFor == mediaId)) &&
                    decoderFallbackFor != mediaId) {
                    decoderFallbackFor = mediaId
                    decoderSwitchAt = System.currentTimeMillis()
                    firstFrameFor = null; errorText = null
                    overlayText = "Switching decoder…"
                    sendDecoderFallback(reason = "codec-gate")
                    return
                }
                if (SubtitleMemory.isOff(ctx, mediaId)) {
                    setEmbeddedText(p, false)
                    return
                }
                if (extCues.isNotEmpty()) {
                    setEmbeddedText(p, false)
                    return
                }
                val sel = SubtitleMemory.selected(ctx, mediaId)
                if (sel?.kind ==
                        SubtitleMemory.SelectionKind.EMBEDDED)
                    selectEmbedded(p, sel.language, sel.trackOrdinal)
            }
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                // v2.7.1 (audit H5): subtitle fitted with unknown
                // duration/fps gets re-judged now that both are known
                // (wrong-release span check actually runs).
                if (state == Player.STATE_READY && p.duration > 0 &&
                    subRefitFor != null &&
                    subRefitFor == p.currentMediaItem?.mediaId) {
                    val uri = externalSubUri
                    val label = extSubLabel
                    subRefitFor = null
                    if (uri != null) loadExternalSubtitle(
                        uri, label, p.currentMediaItem!!.mediaId,
                        announce = false)
                }
                // READY+playing alone is not a picture (black video
                // with audio is READY too): clear only with a frame
                // or for audio-only items.
                if (state == Player.STATE_READY && p.isPlaying &&
                    (firstFrameFor == p.currentMediaItem?.mediaId ||
                        (p.currentTracks.groups.isNotEmpty() &&
                            p.currentTracks.groups.none {
                                it.type == C.TRACK_TYPE_VIDEO })))
                    errorText = null
                if (state != Player.STATE_ENDED) playbackEnded = false
                if (state == Player.STATE_ENDED) {
                    playbackEnded = true
                    // Last item finished: count it once, exact kind when known.
                    val item = p.currentMediaItem
                    if (item != null) {
                        val k = kinds.getOrNull(p.currentMediaItemIndex)
                        PlayerActivity.deferWatched(item.mediaId, k,
                            item.mediaMetadata.title?.toString() ?: "")
                    }
                    // Next episode exists only in the library (not the
                    // queue): the player cannot auto-advance to it by
                    // itself. Do so ONLY when the existing Autoplay
                    // next setting allows; otherwise the ended screen
                    // keeps the "Next episode" pill and waits. Queue
                    // targets auto-advance in the player as before.
                    val target = nextEpisode
                    if (target != null && target.queueIndex < 0 &&
                        Settings.autoplayNext && !sleepAtEnd &&
                        upNextCancelledFor != p.currentMediaItemIndex &&
                        upNextDismissedFor != p.currentMediaItemIndex) {
                        playNextEpisode()
                    }
                }
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                // Foreground: auto-rebuild decoder/surface via
                // the Repair ladder first (bounded); the honest
                // error card only after the ladder is exhausted.
                if (recoverFromPlayerError(error)) return
                val decoderError = error.errorCode in setOf(
                    androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                    androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED,
                    androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
                    androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)
                val mediaId = p.currentMediaItem?.mediaId
                if (!PlayerActivity.foreground && decoderError &&
                    mediaId != null &&
                    decoderFallbackFor != mediaId) {
                    // Background audio path: hardware decoder
                    // rejected this codec/profile (e.g. x265
                    // Main10): switch to software once, same pos.
                    decoderFallbackFor = mediaId
                    decoderSwitchAt = System.currentTimeMillis()
                    firstFrameFor = null
                    errorText = null
                    overlayText = "Switching decoder…"
                    sendDecoderFallback(
                        reason = "error-recovery-" +
                            error.errorCodeName)
                } else {
                    PlayerDiagnostics.record(ctx,
                        "player-error-final",
                        "code=${error.errorCode} " +
                            "name=${error.errorCodeName} " +
                            "attempts=$errorRecoveryAttempts " +
                            PlayerDiagnostics.snapshotLine())
                    repairActive = false
                    errorText = codecErrorMessage()
                }
            }
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                currentCue = "" // never carry a cue into the next item
                extActiveText = ""; dualActiveText = ""
                val newIndex = p.currentMediaItemIndex
                val finishedIndex = prevIndex
                val autoAdvance = reason ==
                    Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                    prevIndex in 0 until p.mediaItemCount && prevIndex != newIndex
                if (autoAdvance && finishedIndex == upNextCancelledFor) {
                    // Cancel was pressed: do NOT mark watched, do NOT
                    // stay on the next episode. Back to just before
                    // the end of the cancelled-from item, paused.
                    upNextCancelledFor = -1
                    prevIndex = finishedIndex
                    currentIndex = finishedIndex
                    p.pause()
                    p.seekTo(finishedIndex,
                        (maxOf(upNextCancelledDuration, lastItemDuration) - 2_000).coerceAtLeast(0))
                    return
                }
                if (autoAdvance && sleepAtEnd) {
                    // Sleep at end: pause at the end of the finished
                    // video, not at the start of the next one.
                    sleepAtEnd = false
                    prevIndex = finishedIndex
                    currentIndex = finishedIndex
                    p.pause()
                    p.seekTo(finishedIndex,
                        (maxOf(upNextCancelledDuration, lastItemDuration) - 1_000).coerceAtLeast(0))
                    overlayText = "Sleep timer: paused"
                    return
                }
                // Mark the finished item watched on auto-advance.
                if (autoAdvance) {
                    val prev = p.getMediaItemAt(prevIndex)
                    Store.saveProgress(ctx, prev.mediaId, Long.MAX_VALUE / 2,
                        Long.MAX_VALUE / 2, prev.mediaMetadata.title?.toString() ?: "")
                    val k = kinds.getOrNull(prevIndex)
                    PlayerActivity.deferWatched(prev.mediaId, k,
                        prev.mediaMetadata.title?.toString() ?: "")
                }
                prevIndex = newIndex
                currentIndex = newIndex
                playbackEnded = false
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                    // v2.7.1 (audit H2/H6): a replayed/returned item is
                    // a NEW playback instance — the watchdog must judge
                    // its frames again, and the previous item's
                    // external cues must never render on this one.
                    firstFrameFor = null
                    extCues = emptyList(); extSubLabel = null
                    dualLines = emptyList(); dualRestoredFor = null
                    // v2.7.2: Next showed the previous item's
                    // duration/poster/proof while the new file
                    // probed. Reset all per-item truth now; the
                    // poll refills duration only from THIS item.
                    duration = 0L; position = 0L; subPosition = 0L
                    posterBmp = null; centreStalled = false
                    item?.mediaId?.let {
                        visibleTracker.onMedia(it)
                        publishVisible("transition") }
                }
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                    // Episode/next-episode resolution re-runs for the
                    // new item; never show the old item's pill on it.
                    episodeRef = null
                    nextEpisode = null
                    nextEpHoldFor = -1
                }
                if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                    // v2.7.1 (audit M1): artwork attach fires a
                    // playlist-change transition seconds in; it must
                    // not un-rotate, drop zoom/A-B or clear an error.
                    manualOrientation = false
                    zoomScale = 1f; zoomPanX = 0f; zoomPanY = 0f
                    abA = -1L; abB = -1L // A-B belongs to the old item
                    errorText = null
                }
                if (item != null) {
                    val range = IntroStore.get(ctx, showKeyFor(item.mediaId,
                        item.mediaMetadata.title?.toString()
                            ?: titles.getOrNull(newIndex) ?: ""))
                    introStart = range?.first ?: -1L
                    introEnd = range?.second ?: -1L
                }
                subDelayMs = item?.let { SubDelay.get(ctx, it.mediaId) } ?: 0L
                // Auto-apply this item's remembered downloaded subtitle.
                // Playlist-change transitions are skipped: attaching a
                // subtitle causes one, and it must not re-trigger (or
                // override a subtitle just picked by hand).
                if (item != null &&
                    reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                    applyRememberedSubtitle(p, item.mediaId)
                }
                // Resume saved position when moving to another item
                // (never after an explicit Next-episode tap: that
                // plays the episode from its start).
                val suppressResume = suppressResumeOnce &&
                    reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED
                if (suppressResume) suppressResumeOnce = false
                if (!suppressResume &&
                    reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED &&
                    Settings.resumeOn && item != null && p.currentPosition < 1000) {
                    val saved = Store.progress(ctx, item.mediaId)?.posMs ?: 0L
                    val dur = Store.progress(ctx, item.mediaId)?.durMs ?: 0L
                    if (saved > Settings.resumeThresholdSec * 1000L &&
                        saved < Long.MAX_VALUE / 4 &&
                        (dur <= 0 || saved < dur * 95 / 100)) {
                        p.seekTo(newIndex, saved)
                    }
                }
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                    !Settings.autoplayNext) {
                    p.pause()
                    p.seekTo(0)
                }
            }
        }
        p.addListener(listener)
        while (true) {
            // A scrub whose finish event was lost (controls faded /
            // sheet opened mid-drag) froze the time display forever:
            // the poll skipped position while scrubbing stuck true.
            if (scrubbing && System.currentTimeMillis() -
                    lastScrubAt > 2_500L) {
                scrubbing = false; seekPreview = null }
            // Seek guard: don't let the poll snap position back
            // to the pre-seek value for 700ms after a seek.
            // Anchored clock: a frozen controller position while
            // READY+playing must not freeze the seek bar (trial:
            // 1:06:01 stuck while the film played on).
            val clockPos = positionClock.now(
                if (PlaybackClock.fresh()) PlaybackClock.nowMs()
                    else position,
                advancing = p.playWhenReady &&
                    p.playbackState != Player.STATE_ENDED &&
                    p.playbackState != Player.STATE_IDLE,
                speed = p.playbackParameters.speed,
                elapsedMs = android.os.SystemClock.elapsedRealtime(),
                durationMs = PlaybackClock.durationMs
                    .takeIf { it > 0 } ?: duration)
            if (!scrubbing && pendingSeekTarget == null &&
                position != clockPos &&
                System.currentTimeMillis() - lastSeekAt > 1_500L)
                position = clockPos
            if (playWhenReadyState != p.playWhenReady &&
                System.currentTimeMillis() - lastToggleAt > 700L)
                playWhenReadyState = p.playWhenReady
            if (p.isPlaying &&
                p.playbackState == Player.STATE_READY &&
                System.currentTimeMillis() - lastSeekAt > 1_500L)
                lastGoodPosition = clockPos
            if (p.currentPosition != lastPolledRawPos) {
                lastPolledRawPos = p.currentPosition
                lastPositionAdvanceMs = System.currentTimeMillis()
            }
            val bufNow = p.bufferedPosition.coerceAtLeast(0)
            if (buffered != bufNow) buffered = bufNow
            // Keep the seeded/known duration while the file probes
            // (p.duration <= 0) instead of flashing --:--.
            val svcDur = if (PlaybackClock.fresh())
                PlaybackClock.durationMs else 0L
            // Plausible only (see knownSeekDuration): a probe /
            // reconnect placeholder must never overwrite 3:00:08
            // and leave the bar row reading 0:00 / 0:00.
            val nextDur = knownSeekDuration(p.duration, svcDur)
            if (nextDur > 0) duration = nextDur
            else if (duration >= 1L && duration < MIN_SEEK_DURATION_MS)
                duration = 0L
            if (duration > 0) lastItemDuration = duration
            // Opening label is one-shot per item.
            val openedId = p.currentMediaItem?.mediaId
            if (position > 20_000L && openedId != null &&
                openingDoneFor != openedId) openingDoneFor = openedId
            if (isPlaying != p.isPlaying) isPlaying = p.isPlaying
            // Waiting truth from the service player, not the
            // lagging proxy: closes at STATE_READY.
            val bufState = PlaybackClock.fresh() &&
                PlaybackClock.state == Player.STATE_BUFFERING &&
                !PlaybackClock.playing
            if (buffering != bufState) buffering = bufState
            // code184: sync aspect from service truth (see
            // effAspect): controller listener never receives
            // video size, so poll the snapshot + track format.
            val pollMediaId = p.currentMediaItem?.mediaId
            if (pollMediaId != null) {
                val snap = PlayerCoreState.snapshot
                val fmt = p.currentTracks.groups.firstOrNull {
                    it.type == C.TRACK_TYPE_VIDEO }?.let { g ->
                    (0 until g.length).firstOrNull {
                        g.isTrackSelected(it) }
                        ?.let { g.getTrackFormat(it) }
                        ?: if (g.length > 0) g.getTrackFormat(0)
                           else null }
                val (pollAspect, pollSrc) = when {
                    snap.width > 0 && snap.height > 0 &&
                        (snap.mediaId.isEmpty() ||
                            snap.mediaId == pollMediaId) ->
                        AspectMath.videoAspect(snap.width,
                            snap.height, 1f, 0) to "core"
                    fmt != null && fmt.width > 0 &&
                        fmt.height > 0 ->
                        AspectMath.videoAspect(fmt.width,
                            fmt.height, fmt.pixelWidthHeightRatio,
                            fmt.rotationDegrees) to "format"
                    else -> 0f to "-"
                }
                if (pollAspect > 0f &&
                        (videoAspectFor != pollMediaId ||
                            kotlin.math.abs(videoAspect -
                                pollAspect) > 0.001f ||
                            coverArgs.liveAspectFor != pollMediaId ||
                            kotlin.math.abs(coverArgs.liveAspect -
                                pollAspect) > 0.001f)) {
                    videoAspect = pollAspect
                    videoAspectFor = pollMediaId
                    // code185: feed the applier directly and
                    // re-apply now — this poll is the trigger
                    // that fires when the service size lands,
                    // no recomposition needed.
                    coverArgs.liveAspect = pollAspect
                    coverArgs.liveAspectFor = pollMediaId
                    coverArgs.mediaId = pollMediaId
                    PlayerDiagnostics.record(ctx, "aspect-source",
                        "src=$pollSrc a=" +
                            "%.3f".format(pollAspect) +
                            " core=${snap.width}x${snap.height}" +
                            " fmt=${fmt?.width}x${fmt?.height}")
                    reapplyCover(pollSrc)
                }
            }
            delay(250)
        }
    }
    LaunchedEffect(player) {
        val p = player ?: return@LaunchedEffect
        while (true) { delay(5000); saveNow(ctx, p) }
    }
    // Say why the picture is black, once tracks are known: a file
    // with no video group (audio only), or a video group this phone
    // cannot decode at all (Backrooms HEVC Main10), otherwise sits
    // black with only the manual Repair button explaining. Audio
    // keeps playing; render path untouched. (Instinct patch 04,
    // extended to the unsupported-codec case it would not catch.)
    LaunchedEffect(player, currentIndex, queueLoadedTick, retryTick) {
        val p = player ?: return@LaunchedEffect
        val mediaId = uris.getOrNull(currentIndex)
            ?: p.currentMediaItem?.mediaId ?: return@LaunchedEffect
        while (true) {
            delay(700)
            if (p.currentMediaItem?.mediaId != mediaId) return@LaunchedEffect
            if (p.playbackState == Player.STATE_IDLE) continue
            val groups = p.currentTracks.groups
            if (groups.isEmpty()) continue
            val video = groups.filter { it.type == C.TRACK_TYPE_VIDEO }
            if (video.isEmpty()) {
                overlayText = "This file has audio only - no video picture"
                return@LaunchedEffect
            }
            val anySupported = video.any { g ->
                (0 until g.length).any { g.isTrackSupported(it) } }
            if (SebCodecGate.needsSoftwareFallback(
                    hasVideo = true, anySupported = anySupported,
                    softwareDone = decoderFallbackFor == mediaId)) {
                // Unsupported on hardware renderers = switch to
                // FFmpeg software decoding like VLC, not a verdict.
                decoderFallbackFor = mediaId
                decoderSwitchAt = System.currentTimeMillis()
                firstFrameFor = null; errorText = null
                overlayText = "Switching decoder…"
                sendDecoderFallback(reason = "unsupported-track")
                return@LaunchedEffect
            }
            if (!anySupported) {
                overlayText =
                    "This phone cannot decode this video format - audio only"
                return@LaunchedEffect
            }
            return@LaunchedEffect
        }
    }
    // Per-item playback watchdog: never sit black/buffering forever.
    // READY+playing with a video track but NO rendered first frame
    // is a black-video failure even when position advances and
    // audio/subtitles play (Backrooms HEVC Main10: the old
    // position>1.5s exemption meant fallback/error never fired).
    // Only onRenderedFirstFrame proves a picture (BlackVideoGuard).
    // Time only counts while playWhenReady — a user pause is never
    // overridden and never triggers the fallback. Audio-only
    // items are unaffected.
    LaunchedEffect(player, currentIndex, queueLoadedTick, retryTick) {
        val p = player ?: return@LaunchedEffect
        val mediaId = uris.getOrNull(currentIndex)
            ?: p.currentMediaItem?.mediaId ?: return@LaunchedEffect
        fun frameSeen(): Boolean = firstFrameFor == mediaId ||
            PlayerCoreState.frameRenderedFor(mediaId)
        fun hasVideo(): Boolean = p.currentTracks.groups.any {
            it.type == C.TRACK_TYPE_VIDEO }
        fun failing(): Boolean {
            if (p.currentMediaItem?.mediaId != mediaId) return false
            return BlackVideoGuard.isFailing(
                ready = p.playbackState == Player.STATE_READY,
                ended = p.playbackState == Player.STATE_ENDED,
                tracksKnown = p.currentTracks.groups.isNotEmpty(),
                hasVideoTrack = hasVideo(),
                frameRendered = frameSeen())
        }
        fun blackVideo(): Boolean =
            p.currentMediaItem?.mediaId == mediaId &&
                BlackVideoGuard.isBlackVideo(
                    ready = p.playbackState == Player.STATE_READY,
                    playWhenReady = p.playWhenReady,
                    hasVideoTrack = hasVideo(),
                    frameRendered = frameSeen())
        // Count only playWhenReady seconds. A READY black screen
        // gets the shorter [blackSeconds] grace (audio already
        // playing, picture missing = decoder verdict, not a slow
        // start); buffering keeps the full [seconds].
        suspend fun waitFailing(seconds: Int,
                                blackSeconds: Int = seconds): Boolean {
            var counted = 0
            var blackCounted = 0
            while (counted < seconds && blackCounted < blackSeconds) {
                delay(1000)
                if (p.currentMediaItem?.mediaId != mediaId) return false
                if (!failing()) return false
                if (p.playWhenReady) {
                    counted++
                    if (blackVideo()) blackCounted++
                }
            }
            return failing()
        }
        fun switchToSoftware() {
            PlayerDiagnostics.record(ctx, "watchdog-software",
                PlayerDiagnostics.snapshotLine())
            decoderFallbackFor = mediaId
            decoderSwitchAt = System.currentTimeMillis()
            firstFrameFor = null
            overlayText = "Switching decoder…"
            sendDecoderFallback()
        }
        // Stage 3: honest error card. Pause first so audio does
        // not keep playing over black behind the card; Retry /
        // Back / Skip on the card are the user's choice.
        fun showCodecError() {
            if (p.currentMediaItem?.mediaId != mediaId) return
            PlayerDiagnostics.record(ctx, "watchdog-error",
                PlayerDiagnostics.snapshotLine())
            p.pause()
            errorText = codecErrorMessage()
        }
        if (waitFailing(8, blackSeconds = 5)) {
            // Stage 1: re-prepare in place (keep position + pause
            // state). Pointless when already READY-black: that is
            // a decoder verdict, go straight to software.
            if (p.playbackState != Player.STATE_READY) {
                val wasReady = p.playWhenReady
                p.prepare()
                p.playWhenReady = wasReady
                if (!waitFailing(10, blackSeconds = 5))
                    return@LaunchedEffect
            }
            // Stage 2: software-decoder fallback, once per item.
            // Clear firstFrameFor so stage 3 judges the NEW
            // decoder's frames (switchToSoftware does).
            if (decoderFallbackFor != mediaId) {
                switchToSoftware()
                if (!waitFailing(25, blackSeconds = 20))
                    return@LaunchedEffect
            } else {
                // Fallback already active (decoder error, proactive
                // start, or Retry): grant a FRESH first-frame
                // window from the switch, not whatever was left.
                val elapsed = (System.currentTimeMillis() -
                    decoderSwitchAt) / 1000
                val remain = (25 - elapsed).toInt()
                if (remain > 0 && !waitFailing(remain,
                        blackSeconds = remain))
                    return@LaunchedEffect
            }
            if (failing()) showCodecError()
            return@LaunchedEffect
        }
        // Frame rendered (or audio-only): also catch a decoder
        // that stalls mid-play (READY + playing but position
        // frozen, e.g. 10-bit HEVC choking a weak hardware
        // decoder after the first frames).
        var lastPos = -1L
        var frozenSec = 0
        var bufferStallSec = 0
        var readyStallSec = 0
        var silentSec = 0
        var watchedSec = 0
        // Re-seeks used by the CURRENT stall episode. Re-arms as
        // soon as the picture moves again, so every stall gets one
        // cheap recovery before any decoder rebuild.
        var stallReseeks = 0
        while (true) {
            delay(1000)
            if (p.currentMediaItem?.mediaId != mediaId) return@LaunchedEffect
            if (p.playbackState == Player.STATE_ENDED) return@LaunchedEffect
            watchedSec++
            // Silent-audio guard (first 30s only, so a deliberate
            // audio-track-off choice later is respected): an audio
            // track exists but none could be selected/decoded
            // (AAC 5.1 on weak decoders) -> software fallback.
            val audioGroups = p.currentTracks.groups.filter {
                it.type == C.TRACK_TYPE_AUDIO }
            if (watchedSec <= 30 && p.isPlaying && audioGroups.isNotEmpty() &&
                audioGroups.none { g -> (0 until g.length).any { g.isTrackSelected(it) } }) {
                if (++silentSec >= 5) break
            } else silentSec = 0
            // Seek in flight / just landed (code157): position
            // legitimately stands still during the decoder
            // flush. Counting it as a stall made the recovery
            // seek into the flush and restart it. Ignore the
            // window, then count fresh.
            if (seekGraceActive(
                    System.currentTimeMillis() - lastSeekAt)) {
                frozenSec = 0; bufferStallSec = 0
                readyStallSec = 0; lastPos = -1L
                continue
            }
            val pos = p.currentPosition
            // Duration for the near-end exemption must be a real
            // one: a sub-second placeholder made every position
            // "near the end", which switched stall recovery off.
            val stallDur = knownSeekDuration(p.duration, duration)
            val nearEnd = stallDur > 0 && stallDur - pos < 5_000
            // Picture moving again: the stall episode is over.
            if (lastPos >= 0 && pos - lastPos >= 200) stallReseeks = 0
            if (p.isPlaying && p.playbackState == Player.STATE_READY &&
                !nearEnd && lastPos >= 0 && pos - lastPos < 200) {
                frozenSec++
            } else frozenSec = 0
            // Stuck BUFFERING after first frame (v54 trial:
            // resume seek, pos frozen 1:12:21, loading S forever):
            // frameSeen made failing() false and the READY-only
            // frozen check never fired, so nothing recovered.
            if (p.playWhenReady &&
                p.playbackState == Player.STATE_BUFFERING &&
                !nearEnd && lastPos >= 0 && pos - lastPos < 200) {
                bufferStallSec++
            } else bufferStallSec = 0
            // Seek-jump freeze (code140, Blue): READY +
            // playWhenReady + frozen position, isPlaying never
            // flipping back after the decoder flush. Neither
            // branch above fires (not isPlaying, not BUFFERING),
            // so the freeze was permanent. Same recovery below:
            // software decoder once, then honest error.
            if (p.playWhenReady &&
                p.playbackState == Player.STATE_READY &&
                !nearEnd && lastPos >= 0 && pos - lastPos < 200) {
                readyStallSec++
            } else readyStallSec = 0
            lastPos = pos
            val stallNeedMs = seekStallThresholdMs(
                    System.currentTimeMillis() - lastSeekAt)
            if (frozenSec * 1_000L >= stallNeedMs + 4_000L ||
                bufferStallSec * 1_000L >= stallNeedMs + 2_000L ||
                seekStallExpired(p.playWhenReady,
                    p.playbackState == Player.STATE_READY,
                    readyStallSec * 1_000L, nearEnd, stallNeedMs)) {
                // First stall of an episode is a plain re-seek +
                // play (code144): a decoder rebuild blacks the
                // picture for seconds, and is only owed to a stall
                // a re-seek did not fix. One re-seek per episode,
                // the second stall falls through to the decoder
                // switch below.
                // Never re-seek into a flush already running
                // (code157): a debounced seek is armed and will
                // land on its own, so only resume playback. Do
                // not consume the episode's re-seek or record a
                // seek-stall-reseek that never happened.
                if (pendingSeekTarget != null) {
                    p.play()
                    frozenSec = 0; bufferStallSec = 0
                    readyStallSec = 0; lastPos = -1L
                    continue
                }
                if (stallReseeks < 1) {
                    stallReseeks++
                    PlayerDiagnostics.record(ctx,
                        "seek-stall-reseek",
                        PlayerDiagnostics.snapshotLine())
                    val at = stallRecoveryBase(pos, position)
                    // Offset target + keep the baseline
                    // (code155): same-position re-seek was a
                    // no-op and lastPos=-1 blinded the
                    // watchdog for another full cycle, so
                    // the freeze lasted 12-20s.
                    lastSeekAt = System.currentTimeMillis()
                    p.seekTo(stallReseekTarget(at, stallDur))
                    p.play()
                    frozenSec = 0; bufferStallSec = 0
                    readyStallSec = 0; lastPos = pos
                    continue
                }
                break
            }
        }
        if (decoderFallbackFor != mediaId) {
            // Judge the NEW attempt's frames/buffering, not the
            // stalled attempt's first frame.
            firstFrameFor = null
            switchToSoftware()
            if (!waitFailing(25, blackSeconds = 20))
                return@LaunchedEffect
        } else {
            // Stall/silence even on the software decoder: judge
            // it as failing instead of sitting frozen forever
            // (frameSeen from the hardware attempt must not
            // suppress the error card).
            firstFrameFor = null
        }
        if (failing()) showCodecError()
    }
    // Visible-black watchdog (v2.7.2, ladder v2.7.3): counts
    // READY + playWhenReady + has-video + NO visible proof and
    // escalates the shared repair ladder — rebind -> switch
    // SurfaceView<->TextureView -> software decoder -> recreate
    // -> honest error (RenderRepair.kt). A user pause, buffering,
    // audio-only and an open error card never count. Pixel
    // suspects (sustained uniform black / frozen centre, sampled
    // below) void provisional proof into this same ladder: black
    // first drops any zoom/filter layer that can blank the
    // picture, frozen is capped at rebind/switch then accepted
    // as a static scene. Manual "Repair picture" runs the same
    // steps through executeRepairStep, so done/grace state is
    // shared and the two can never double-fire a step.
    val inPipNow = rememberUpdatedState(inPip)
    LaunchedEffect(player, currentIndex, queueLoadedTick, retryTick) {
        val p = player ?: return@LaunchedEffect
        var noProofSince = 0L
        var lastPos = -1L
        var frozenSince = 0L
        while (true) {
            delay(500)
            val mediaId = p.currentMediaItem?.mediaId ?: continue
            if (mediaId != visibleTracker.mediaId) {
                visibleTracker.onMedia(mediaId)
                publishVisible("watchdog-media")
                noProofSince = 0L; noProofSinceMs = 0L
            }
            val now = System.currentTimeMillis()
            val pos = p.currentPosition
            // Attachment truth from the real view (TextureView
            // listener is MediaController's; see syncVideoViewTruth).
            if (PlayerActivity.foreground || inPipNow.value)
                syncVideoViewTruth()
            visibleTracker.onTick(now, p.isPlaying, pos,
                PlayerCoreState.snapshot.surfaceAttached)
            publishVisible("tick")
            val hasVideo = p.currentTracks.groups.any {
                it.type == C.TRACK_TYPE_VIDEO }
            // Foreground/PiP only: in background the surface is
            // legitimately destroyed and audio-only play must
            // never be seeked/software-switched/paused by this.
            // code159: sustained BUFFERING with no picture also
            // counts — trial sat black at 0:00/0:02 never reaching
            // READY, so the ladder never fired. Ladder due times
            // (2.5s+) still protect a normal start.
            val counting = p.playWhenReady && hasVideo &&
                errorText == null &&
                (PlayerActivity.foreground || inPipNow.value) &&
                (p.playbackState == Player.STATE_READY ||
                    p.playbackState == Player.STATE_BUFFERING)
            // Frozen-position stall truth for the centre mark.
            if (counting && lastPos >= 0 && pos <= lastPos + 50 &&
                    (p.duration <= 0 || p.duration - pos > 5_000)) {
                if (frozenSince == 0L) frozenSince = now
            } else frozenSince = 0L
            lastPos = pos
            centreStalled = frozenSince > 0 &&
                now - frozenSince > 4_000L
            // Pixel suspect first recovery: a zoom transform or
            // filter graphicsLayer over the video view is the
            // cheapest explanation for sustained black on a weak
            // ROM, so drop it (filters suppressed for this item,
            // zoom reset) and let fresh samples re-prove before
            // any path/decoder escalation.
            val filterLayerActive = Build.VERSION.SDK_INT >= 31 &&
                (vidSaturation != 1f || vidContrast != 1f ||
                    vidBrightness != 1f) &&
                filterLayerSuppressedFor != mediaId
            if (counting && PlayerActivity.foreground &&
                visibleTracker.suspect == VisibleSuspect.BLACK &&
                (filterLayerActive || zoomScale > 1.01f)) {
                PlayerDiagnostics.record(ctx, "visible-layer-drop",
                    "filter=$filterLayerActive zoom=$zoomScale " +
                        "render=${renderPath.diag} " +
                        PlayerDiagnostics.snapshotLine())
                if (filterLayerActive)
                    filterLayerSuppressedFor = mediaId
                zoomScale = 1f; zoomPanX = 0f; zoomPanY = 0f
                visibleTracker.onLayerDropped()
                publishVisible("layer-drop")
                overlayText =
                    "Zoom/filters paused — they blanked the picture"
                noProofSince = 0L; noProofSinceMs = 0L
                continue
            }
            // Frozen but visible: rebind + path switch get their
            // chance via the ladder; still identical after that
            // (or 12s of suspect) is a static scene, accepted —
            // never software/error for a visible picture.
            if (counting &&
                visibleTracker.suspect == VisibleSuspect.FROZEN &&
                (RepairStep.SWITCH_PATH in repairDone ||
                    now - visibleTracker.suspectSinceMs >=
                        12_000L)) {
                PlayerDiagnostics.record(ctx, "visible-static-accept",
                    "render=${renderPath.diag} " +
                        PlayerDiagnostics.snapshotLine())
                visibleTracker.acceptStaticFrame(now)
                publishVisible("static-accept")
                noProofSince = 0L; noProofSinceMs = 0L
                continue
            }
            if (visibleTracker.effectiveProof && !centreStalled) {
                noProofSince = 0L; noProofSinceMs = 0L
                continue
            }
            if (!counting) {
                noProofSince = 0L; noProofSinceMs = 0L; continue
            }
            if (noProofSince == 0L) {
                // Frozen already waited 10s of identical samples:
                // rebind immediately. Black already waited its
                // sustain, but keep the ladder's 2.5s rebind grace
                // so a fade-in at the threshold is not disturbed.
                noProofSince = if (visibleTracker.suspect ==
                    VisibleSuspect.FROZEN) now - 2_500L else now
                noProofSinceMs = noProofSince
            }
            val step = nextRepairStep(
                noProofMs = now - noProofSince,
                done = repairDone,
                softwareDone = decoderFallbackFor == mediaId,
                msSinceLastStep =
                    if (lastRepairAtMs == 0L) Long.MAX_VALUE
                    else now - lastRepairAtMs,
                lastStep = lastRepairStep,
                frozenOnly = visibleTracker.suspect ==
                    VisibleSuspect.FROZEN) ?: continue
            PlayerDiagnostics.record(ctx, "visible-watchdog",
                "step=$step noProofMs=${now - noProofSince} " +
                    "render=${renderPath.diag} " +
                    "suspect=${visibleTracker.suspect} " +
                    "pixel=${visibleTracker.pixelVerdict} " +
                    "attached=${visibleTracker.attached} " +
                    "size=${visibleTracker.width}x" +
                    "${visibleTracker.height} " +
                    PlayerDiagnostics.snapshotLine())
            executeRepairStep(step, "watchdog")
        }
    }
    // Visible-frame pixel sampler: the only evidence that
    // pixels, not just decoder flags, reached the screen. Centre
    // 50% of the video view (avoids letterbox bars and subtitle
    // overlay) downscaled to 48x27, foreground only (never
    // PiP/background: the surface is legitimately gone or shrunk
    // there), READY + playWhenReady + has-video only (a paused
    // black frame is the user's frame). SurfaceView path uses
    // PixelCopy of the surface; TextureView path uses
    // TextureView.getBitmap into a reused 96x54 bitmap and reads
    // its centre 48x27 — the same stats, epoch and verdicts, so
    // proof/suspect/ladder behave identically on both paths.
    // Cadence: 900ms while unproven/black-pending/suspect, 4s
    // once pixel-proven, 15s retry while unavailable. Vault is
    // FLAG_SECURE: copying is refused/black there, so sampling
    // is skipped and the tracker falls back to provisional
    // proof, logged once.
    LaunchedEffect(player, currentIndex, queueLoadedTick, retryTick) {
        val p = player ?: return@LaunchedEffect
        if (Build.VERSION.SDK_INT < 24 &&
            renderPath == RenderPath.SURFACE_VIEW) {
            visibleTracker.onPixelUnavailable()
            publishVisible("pixel-api")
            return@LaunchedEffect
        }
        val bmp = android.graphics.Bitmap.createBitmap(
            48, 27, android.graphics.Bitmap.Config.ARGB_8888)
        val texBmp = android.graphics.Bitmap.createBitmap(
            96, 54, android.graphics.Bitmap.Config.ARGB_8888)
        val pixels = IntArray(48 * 27)
        val handler = android.os.Handler(
            android.os.Looper.getMainLooper())
        var inFlight = false
        while (true) {
            delay(when {
                !PlayerActivity.foreground || inPipNow.value -> 1_000L
                visibleTracker.pixelUnavailable -> 15_000L
                visibleTracker.pixelVisible &&
                    visibleTracker.suspect == VisibleSuspect.NONE &&
                    !visibleTracker.blackPending -> 4_000L
                else -> 900L
            })
            if (vault) {
                visibleTracker.onPixelUnavailable()
                publishVisible("pixel-secure")
                continue
            }
            if (!PlayerActivity.foreground || inPipNow.value ||
                inFlight || errorText != null || !p.playWhenReady ||
                p.playbackState != Player.STATE_READY) continue
            val mediaId = p.currentMediaItem?.mediaId ?: continue
            val videoGroup = p.currentTracks.groups.firstOrNull {
                it.type == C.TRACK_TYPE_VIDEO } ?: continue
            if (mediaId != visibleTracker.mediaId) {
                visibleTracker.onMedia(mediaId)
                publishVisible("pixel-media")
            }
            if (!visibleTracker.attached ||
                !visibleTracker.validSize) continue
            val epoch = visibleTracker.attachSeq
            val posMs = p.currentPosition
            val layerActive = zoomScale > 1.01f ||
                (Build.VERSION.SDK_INT >= 31 &&
                    (vidSaturation != 1f || vidContrast != 1f ||
                        vidBrightness != 1f) &&
                    filterLayerSuppressedFor != mediaId)
            // HDR copied values read dark: demand a longer uniform
            // black before suspecting the picture. (TextureView
            // tone-maps HDR, so this is conservative there.)
            val hdr = (0 until videoGroup.length).any { i ->
                videoGroup.isTrackSelected(i) &&
                    videoGroup.getTrackFormat(i).colorInfo
                        ?.colorTransfer in listOf(
                            C.COLOR_TRANSFER_ST2084,
                            C.COLOR_TRANSFER_HLG) }
            val blackSustainMs = when {
                layerActive -> 3_000L
                hdr -> 16_000L
                else -> 8_000L
            }
            fun acceptSample() {
                val accepted = visibleTracker.onPixelSample(
                    mediaId, epoch, pixelSampleStats(pixels),
                    System.currentTimeMillis(), posMs,
                    PlayerCoreState.snapshot.surfaceAttached,
                    blackSustainMs)
                if (accepted) publishVisible("pixel-sample")
            }
            if (renderPath == RenderPath.TEXTURE_VIEW) {
                val tv = surfaceHook.textureView
                    ?: findTextureView(playerViewRef) ?: continue
                if (!tv.isAttachedToWindow ||
                    tv.visibility != android.view.View.VISIBLE ||
                    tv.width < 16 || tv.height < 16 ||
                    !tv.isAvailable || tv.surfaceTexture == null)
                    continue
                // Synchronous GPU readback of a 96x54 bitmap:
                // tiny, reused, no allocation per sample.
                val ok = runCatching {
                    tv.getBitmap(texBmp) != null
                }.getOrDefault(false)
                if (!ok) {
                    if (visibleTracker.onPixelError(mediaId, epoch))
                        publishVisible("pixel-texture-failed")
                    continue
                }
                texBmp.getPixels(pixels, 0, 48, 24, 13, 48, 27)
                acceptSample()
                continue
            }
            val sv = surfaceHook.surfaceView
                ?: findSurfaceView(playerViewRef) ?: continue
            if (!sv.isAttachedToWindow ||
                sv.visibility != android.view.View.VISIBLE ||
                sv.width < 16 || sv.height < 16 ||
                sv.holder.surface?.isValid != true) continue
            val src = android.graphics.Rect(
                sv.width / 4, sv.height / 4,
                sv.width * 3 / 4, sv.height * 3 / 4)
            inFlight = true
            val requested = runCatching {
                android.view.PixelCopy.request(sv, src, bmp,
                    { result ->
                        inFlight = false
                        if (result ==
                            android.view.PixelCopy.SUCCESS) {
                            bmp.getPixels(pixels, 0, 48, 0, 0, 48, 27)
                            acceptSample()
                        } else if (visibleTracker.onPixelError(
                                mediaId, epoch)) {
                            publishVisible("pixel-error-$result")
                        }
                    }, handler)
            }.isSuccess
            if (!requested) {
                inFlight = false
                if (visibleTracker.onPixelError(mediaId, epoch))
                    publishVisible("pixel-request-failed")
            }
        }
    }
    // Core-state truth -> local poster/watchdog state, and
    // surface rebind after a decoder rebuild (the session player
    // was swapped under the same MediaController; a surface left
    // bound to the released player renders black with audio).
    val coreSnap = PlayerCoreState.snapshot
    LaunchedEffect(coreSnap.firstFrameMediaId) {
        val id = coreSnap.firstFrameMediaId
        // Never credit a previous film's first frame to this
        // screen (code167): snapshot survives across items.
        if (id.isNotEmpty() && id == currentMediaId()) {
            firstFrameFor = id; frameEverFor = id
            visibleTracker.onMedia(id)
            visibleTracker.onFirstFrame(id,
                PlayerCoreState.snapshot.surfaceAttached)
            publishVisible("core-first-frame") }
    }
    var seenDecoderGen by remember {
        mutableIntStateOf(coreSnap.decoderGeneration) }
    LaunchedEffect(coreSnap.decoderGeneration, player) {
        val gen = coreSnap.decoderGeneration
        if (gen == seenDecoderGen) return@LaunchedEffect
        seenDecoderGen = gen
        visibleTracker.onDecoderRebuild(System.currentTimeMillis())
        publishVisible("decoder-rebuild")
        if (playerViewRef != null && player != null) {
            forceVideoRebind("decoder-gen-$gen")
            PlayerDiagnostics.record(ctx, "surface-rebind",
                "gen=$gen " + PlayerDiagnostics.snapshotLine())
        }
    }
    // Buffering flicker must not churn the centre morph S<->pause:
    // Loading only when buffering is sustained.
    // isPlaying is a key (code52): without it, buffering that
    // started before playback left centreBuffering=true for the
    // whole buffering episode and the centre mark sat on the
    // loading S over a playing film — taps looked hung.
    LaunchedEffect(buffering, player, isPlaying) {
        if (buffering && player != null && !isPlaying) {
            delay(500)
            if (player?.isPlaying != true) centreBuffering = true
        } else centreBuffering = false
    }
    // Zoom chip auto-hide.
    LaunchedEffect(zoomChipTick) {
        if (zoomChipText != null) { delay(900); zoomChipText = null }
    }
    // Never while a seek is being dragged (code144): the bubble
    // lives in the controls layer, so hiding the controls mid-drag
    // wiped the bubble and the swipe looked hung.
    LaunchedEffect(showControls, isPlaying, scrubbing, seekDragging,
            controlsTick) {
        if (showControls && isPlaying && !scrubbing && !seekDragging) {
            delay(3500)
            if (!seekDragging) showControls = false
        }
    }
    // Revealed lock icon hides itself again after ~2.5s; each tap
    // bumps lockRevealTick, restarting the countdown.
    LaunchedEffect(locked, lockRevealed, lockRevealTick) {
        if (locked && lockRevealed) { delay(2500); lockRevealed = false }
    }
    LaunchedEffect(sleepMinutes, sleepTick) {
        if (sleepMinutes > 0) {
            val total = sleepMinutes * 60_000L
            if (total > 35_000L) delay(total - 30_000L)
            // Gradual fade over the last 30s, then pause + restore.
            val p = player
            if (p != null) {
                val startVol = p.volume
                for (i in 1..30) {
                    delay(1_000L)
                    p.volume = startVol * (1f - i / 30f)
                }
                p.pause(); p.volume = startVol
            }
            overlayText = "Sleep timer: paused"; sleepMinutes = 0
        }
    }
    // Up-Next Cancel / sleep-at-end: pause just before the end so
    // auto-advance never fires (transition handler is the backstop).
    // Same hold for episodes when Autoplay next is OFF: completion
    // must not force the next episode — pause at the end once and
    // let the "Next episode" pill decide (pressing play again lets
    // it finish into the existing autoplay-off paused-next state).
    LaunchedEffect(position, duration, currentIndex, sleepAtEnd,
            upNextCancelledFor, nextEpisode, Settings.autoplayNext) {
        val p = player ?: return@LaunchedEffect
        if (duration <= 4_000 || !p.isPlaying) return@LaunchedEffect
        val remaining = duration - position
        if (remaining !in 1..1_500) return@LaunchedEffect
        when {
            upNextCancelledFor == currentIndex -> {
                p.pause(); p.seekTo((duration - 2_000).coerceAtLeast(0))
                overlayText = "Up next cancelled"
            }
            sleepAtEnd -> {
                sleepAtEnd = false
                p.pause(); p.seekTo((duration - 1_000).coerceAtLeast(0))
                overlayText = "Sleep timer: paused"
            }
            nextEpisode != null && !Settings.autoplayNext &&
                    nextEpHoldFor != currentIndex -> {
                nextEpHoldFor = currentIndex
                p.pause(); p.seekTo((duration - 1_000).coerceAtLeast(0))
            }
        }
    }
    LaunchedEffect(overlayText, seekDragging) {
        // Never auto-hide the seek bubble mid-drag (code144):
        // a slow swipe whose target second did not change lost
        // its bubble after 1.2s and looked hung.
        if (overlayText != null && !seekDragging) {
            delay(1200); if (!seekDragging) overlayText = null }
    }
    LaunchedEffect(gestureTick) {
        if (gestureKind != 0) { delay(900); gestureKind = 0 }
    }
    // Load this show's learned/manual intro range per item.
    LaunchedEffect(currentIndex, player) {
        if (player == null) return@LaunchedEffect
        val range = IntroStore.get(ctx, showKeyFor(currentMediaId(), currentTitle()))
        introStart = range?.first ?: -1L
        introEnd = range?.second ?: -1L
    }
    // Resolve episode + next episode per item. Queue first; the
    // library fallback reads ONLY the in-memory index peek (no scan
    // is ever triggered from the player, so playback on weak
    // devices never pays for it). Queue titles are clean show names
    // and queue URIs are content ids, so SxxEyy usually comes from
    // the index entry for the URI; filename/title parsing covers
    // file/stream items. Runs off the main thread: the index can
    // hold thousands of rows.
    LaunchedEffect(currentIndex, player, queueLoadedTick, uris, titles, kinds) {
        val p = player ?: return@LaunchedEffect
        val indexAtStart = currentIndex
        // The player's items are authoritative: a library next
        // episode appended by playNextEpisode() is not in the
        // intent's uri list, and the following episode must still
        // resolve from it. queueLoadedTick re-runs this after a
        // fresh queue actually loads.
        val playerIds = (0 until p.mediaItemCount)
            .map { p.getMediaItemAt(it).mediaId }
        val queueIds = playerIds.ifEmpty { uris }
        val queueNames = queueIds.indices.map { queueTitle(it) }
        val kindAtStart = kinds.getOrNull(indexAtStart)
        val resolved = withContext(Dispatchers.Default) {
            val library = LibraryIndex.peek().orEmpty()
                .mapNotNull { v ->
                    val show = v.show ?: return@mapNotNull null
                    val season = v.season ?: return@mapNotNull null
                    val ep = v.episode ?: return@mapNotNull null
                    LibraryEpisode(v.uri.toString(),
                        EpisodeRef(show, season, ep), v.title)
                }
            val byUri = library.associateBy { it.uri }
            fun refFor(i: Int): EpisodeRef? =
                byUri[queueIds.getOrNull(i)]?.ref
                    ?: episodeRefFromText(queueNames.getOrNull(i) ?: "",
                        queueIds.getOrNull(i) ?: "")
            val current = refFor(indexAtStart)
            val queueRefs = queueIds.indices.map { refFor(it) }
            current to resolveNextEpisode(
                current = current,
                currentIndex = indexAtStart,
                currentUri = queueIds.getOrNull(indexAtStart) ?: "",
                queueRefs = queueRefs,
                queueTitles = queueNames,
                queueKindIsEpisode = kindAtStart == "episode",
                library = library)
        }
        if (currentIndex == indexAtStart) {
            episodeRef = resolved.first
            nextEpisode = resolved.second
        }
    }
    // Restore saved boost/EQ once the player exists.
    LaunchedEffect(player) {
        if (player != null && (audioPreset != "Flat" || boostDb > 0f)) applyAudioFx()
    }
    LaunchedEffect(position) {
        if (abA >= 0 && abB > abA && position >= abB) player?.seekTo(abA)
    }
    // Fast ticker so subtitle cues land on time (main UI polls
    // 500ms). While the Captions sheet is open it drops to 500ms:
    // subPosition is read by the whole screen, so 25fps ticks
    // recomposed the entire sheet while it animated/scrolled —
    // the ghost/overlapping duplicated text on weak phones. The
    // sheet reads the live position through a provider instead.
    // A-B repeat keeps the fast tick (loop precision).
    // Subtitle clock = the player's own position clock (linked
    // system): cues were fps/duration-normalized at load
    // (scaleCues), delay applied here, line published only on
    // change so composition stays still between cues.
    // v2.7.4: the clock publishes ONLY on cue change and never
    // writes subPosition per tick (that state churn starved the
    // whole player composition on weak phones: frozen cues,
    // dead-feeling buttons, stale centre morph). Dual lines ride
    // the same clock instead of the 250ms position poll. The
    // sheet being open no longer slows the clock — cues keep
    // advancing behind it and are correct on close.
    LaunchedEffect(player, extCues, dualLines, subDelayMs, subGen) {
        val p = player ?: return@LaunchedEffect
        val sortedExtCues = extCues.sortedBy { it.startMs }
        while (true) {
          try {
            // Same anchored clock as the seek bar. During a
            // coalesced/just-issued seek the controller still
            // reports the pre-seek position for a few hundred
            // ms; publishing from it flipped the line back to
            // the old scene (stuck/late line after +/-10s), so
            // hold the optimistic target until the controller
            // lands near it.
            val rawPos = if (PlaybackClock.fresh())
                PlaybackClock.nowMs() else position
            // pendingSeekTarget honoured ONLY 1.2s after a seek
            // (Instinct): pinning it forever froze the clock if
            // its clearing coroutine was cancelled.
            val pos = if (System.currentTimeMillis() - lastSeekAt <
                        1_200L && pendingSeekTarget != null)
                    pendingSeekTarget!!
                else if (System.currentTimeMillis() - lastSeekAt <
                        1_200L &&
                    kotlin.math.abs(rawPos - position) > 2_000L)
                    position
                else positionClock.now(
                    rawPos,
                    advancing = p.playWhenReady &&
                        p.playbackState != Player.STATE_ENDED &&
                        p.playbackState != Player.STATE_IDLE,
                    speed = p.playbackParameters.speed,
                    elapsedMs =
                        android.os.SystemClock.elapsedRealtime(),
                    durationMs = if (p.duration > 0) p.duration
                        else duration)
            if (extCues.isNotEmpty()) {
                if (currentCue.isNotEmpty()) currentCue = ""
                setEmbeddedText(p, false)
                val line = SubtitleEngine.activeTextFast(
                    sortedExtCues, pos, subDelayMs)
                if (line != extActiveText) extActiveText = line
            } else if (extActiveText.isNotEmpty()) extActiveText = ""
            if (extCues.isEmpty()) {
                // Embedded delivery fallback: onCues can miss
                // after playlist-change/seek; poll currentCues.
                val emb = SubtitleEngine.embeddedCueText(
                    p.currentCues.cues.map { it.text?.toString() })
                if (emb != currentCue) currentCue = emb
            }
            if (dualLines.isNotEmpty()) {
                // Same clock AND same per-file delay as the
                // primary track: with delay 0 the dual line
                // drifted from the primary by exactly the delay
                // the user had tuned in.
                val d = SubtitleEngine.dualActiveText(
                    dualLines, pos, subDelayMs)
                if (d != dualActiveText) dualActiveText = d
            } else if (dualActiveText.isNotEmpty()) dualActiveText = ""
            SubtitleDiagState.update(
                label = extSubLabel, cues = extCues,
                positionMs = pos, delayMs = subDelayMs,
                scale = extSubScale, subFps = extSubFps,
                videoFps = currentVideoFps(),
                embeddedText = currentCue,
                dualCount = dualLines.size,
                decoderGen =
                    PlayerCoreState.snapshot.decoderGeneration,
                proxyPosMs = p.currentPosition,
                proxyPlaying = p.isPlaying)
            if (abA >= 0 && abB > abA && pos >= abB)
                p.seekTo(abA)
          } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
          } catch (t: Throwable) {
            // Loop never dies on a switch exception (Instinct):
            // log and continue; delay below still runs.
            DiagnosticsLog.error(ctx, "subtitle loop", t)
          }
            delay(if (extCues.isEmpty() && dualLines.isEmpty() &&
                    abB < 0) 500
                else if (PlaybackClock.state ==
                    Player.STATE_READY) 60 else 120)
        }
    }
    // Auto-fallback (bounded, no loop): a downloaded subtitle with
    // no cue anywhere near the playhead, sustained while playing,
    // is the wrong release — swap to the next release-ranked
    // candidate that validates near this position. Max 2 tries
    // per media; offline failure just stops (Repair stays manual).
    LaunchedEffect(player, extCues, currentIndex) {
        val p = player ?: return@LaunchedEffect
        if (extCues.isEmpty()) return@LaunchedEffect
        while (true) {
            delay(25_000)
            val mediaId = p.currentMediaItem?.mediaId ?: return@LaunchedEffect
            if (subFallbackFor != mediaId) {
                subFallbackFor = mediaId; subFallbackAttempts = 0
            }
            if (!p.isPlaying) continue
            val pos = p.currentPosition
            val durMs = p.duration.takeIf { it > 0 } ?: duration
            if (!SubtitleEngine.shouldFallback(extCues, pos, durMs,
                    subFallbackAttempts, subDelayMs)) continue
            // Sustained check: still nothing near 15s later.
            delay(15_000)
            if (!p.isPlaying ||
                p.currentMediaItem?.mediaId != mediaId) continue
            if (!SubtitleEngine.shouldFallback(extCues,
                    p.currentPosition, durMs,
                    subFallbackAttempts, subDelayMs)) continue
            subFallbackAttempts++
            // Language from the explicit pick / showing label /
            // latest apply — never a guessed English. An
            // unparseable label used to default to "eng" and
            // this swap downloaded/applied English over Arabic.
            val label = extSubLabel?.let {
                cleanSubtitleSource(it).substringBefore(" ·") }
            val showingIso = SubtitleLanguages.firstOrNull {
                it.third.equals(label, true) }?.second
            val intentUri = externalSubUri
            val intentSelLang = SubtitleMemory.selected(
                ctx, mediaId)?.language
            val fallbackIso = SubtitleMemory.fallbackLang(
                SubtitleMemory.selected(ctx, mediaId), showingIso,
                SubtitleMemory.language(ctx, mediaId))
            val code3 = fallbackIso?.let { iso ->
                SubtitleLanguages.firstOrNull {
                    SubtitleMemory.normalizeLang(it.second) == iso
                }?.first }
            if (code3 == null) continue
            val langLabel = SubtitleLanguages.firstOrNull {
                it.first == code3 }?.third ?: "English"
            var swapped = false
            runCatching {
                val found = SubtitleDownloader.search(
                    ctx, mediaId, currentTitle(), code3,
                    durMs, currentVideoFps())
                // Best measured cue fit, excluding the candidate
                // already showing; only the winner is remembered,
                // so a failed swap never clobbers the current slot
                // (the old loop remembered every rejected file).
                val currentId = SubtitleChoice.forFile(
                    ctx, mediaId, externalSubUri?.path)?.candidateId
                    ?: SubtitleChoice.latest(ctx, mediaId)?.candidateId
                val dl = SubtitleDownloader.downloadBestFit(
                    ctx, found, mediaId, durMs, currentVideoFps(),
                    maxTry = 6,
                    excludeIds = setOfNotNull(currentId),
                    positionMs = p.currentPosition)
                // A language pick made while searching wins:
                // only swap when the showing subtitle and the
                // explicit selection are still the ones this
                // fallback started from, on the same film.
                val stillIntent =
                    p.currentMediaItem?.mediaId == mediaId &&
                    externalSubUri == intentUri &&
                    SubtitleMemory.selected(ctx, mediaId)
                        ?.language == intentSelLang &&
                    !SubtitleMemory.isOff(ctx, mediaId)
                if (stillIntent &&
                    SubtitleEngine.hasCueNear(dl.fit.scaledCues,
                        p.currentPosition, 180_000L)) {
                    overlayText = "That subtitle didn't match — " +
                        "switched to another $langLabel one ✓"
                    loadExternalSubtitle(Uri.fromFile(dl.file),
                        "$langLabel · Downloaded", mediaId,
                        announce = false)
                    swapped = true
                }
            }
            // Swapped: extCues change restarts the watch with the
            // new cues. Not swapped: loop for the second bounded
            // try (e.g. first search was offline).
            if (swapped) return@LaunchedEffect
        }
    }
    val activeSubText = if (extCues.isNotEmpty()) extActiveText
        else currentCue
    // Live translation of the actual on-screen cue (embedded, external
    // or downloaded) into Arabic, cached per line.
    LaunchedEffect(activeSubText, liveTranslate) {
        val cue = activeSubText
        if (!liveTranslate || cue.isBlank()) {
            translatedLine = null
            return@LaunchedEffect
        }
        translateCache[cue]?.let { translatedLine = it; return@LaunchedEffect }
        val target = "ar" // chip promises Arabic; prefSubLang=en
        // used to translate English cues into English
        val out = withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val u = "https://api.mymemory.translated.net/get?q=" +
                    java.net.URLEncoder.encode(cue, "UTF-8") +
                    "&langpair=autodetect|$target"
                val conn = (java.net.URL(u).openConnection()
                    as java.net.HttpURLConnection).apply {
                    connectTimeout = 5_000
                    readTimeout = 5_000
                    setRequestProperty("User-Agent", "SeBPlayer/2.0 (Android)")
                }
                try {
                    if (conn.responseCode !in 200..299) null
                    else {
                        val body = conn.inputStream.use { input ->
                            val buf = ByteArray(64 * 1024)
                            var total = 0
                            while (total < buf.size) {
                                val n = input.read(buf, total, buf.size - total)
                                if (n < 0) break
                                total += n
                            }
                            String(buf, 0, total, Charsets.UTF_8)
                        }
                        org.json.JSONObject(body)
                            .getJSONObject("responseData")
                            .getString("translatedText")
                    }
                } finally { conn.disconnect() }
            }.getOrNull()
        }
        // Stale result for a cue that already changed: drop it.
        if (!liveTranslate) return@LaunchedEffect
        if (out.isNullOrBlank()) {
            translatedLine = null // failure never leaves the old line up
        } else {
            if (translateCache.size >= 200) {
                translateCache.keys.firstOrNull()?.let { translateCache.remove(it) }
            }
            translateCache[cue] = out
            runCatching {
                val obj = org.json.JSONObject()
                translateCache.entries.toList().takeLast(400).forEach {
                    obj.put(it.key, it.value) }
                ctx.getSharedPreferences("seb_sub_translate",
                    android.content.Context.MODE_PRIVATE).edit()
                    .putString("cache", obj.toString()).apply()
            }
            translatedLine = out
        }
    }
    DisposableEffect(Unit) { onDispose { audioFx.release() } }
    // Return-from-background picture recovery: rebind surface and,
    // if no frame renders shortly after, nudge the decoder with a
    // same-position seek. Paused state/position preserved.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, player) {
        // v2.7.1 (audit H1): adding an observer to an already-RESUMED
        // lifecycle dispatches ON_RESUME immediately, so this used to
        // rebind the surface + clear firstFrameFor on first connect
        // and seek 1.2s later — the self-inflicted black open. Only
        // a real stop -> resume transition recovers the picture.
        var wasStopped = false
        var recoverJob: kotlinx.coroutines.Job? = null
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                wasStopped = true
                recoverJob?.cancel()
            }
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME &&
                wasStopped) {
                wasStopped = false
                val p = player
                if (playerViewRef != null && p != null) {
                    // Proof is void until a frame/advancing picture
                    // is seen on the recreated surface; frameEver
                    // alone must not suppress recovery (v2.7.2).
                    forceVideoRebind("resume")
                    recoverJob?.cancel()
                    recoverJob = scope.launch {
                        delay(1200)
                        if (!visibleTracker.proof &&
                            p.playbackState == Player.STATE_READY &&
                            p.currentMediaItem != null) {
                            forceVideoRebind("resume-retry")
                            if (p.playWhenReady) runCatching {
                                p.seekTo(p.currentPosition) }
                        }
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            recoverJob?.cancel()
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    // PiP exit recreates/resizes the surface without an ON_STOP:
    // rebind once the window is full-size again.
    LaunchedEffect(inPip) {
        if (!inPip && player != null) {
            delay(350); forceVideoRebind("pip-exit") }
    }
    // HDR: Media3/SurfaceView handles HDR video itself. NEVER touch
    // window color mode here: it is a suspect in playback crashes on
    // weak ROMs and does not affect SurfaceView anyway (v2.6.1).
    // PlayerGuardTest forbids colorMode anywhere in main sources.
    val hdrActivity = ctx as? android.app.Activity
    DisposableEffect(Unit) {
        onDispose {
            // Finishing -> Home is portrait; UNSPECIFIED here let
            // Home inherit landscape and squash into a middle band.
            hdrActivity?.requestedOrientation = if (
                hdrActivity.isFinishing)
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else android.content.pm.ActivityInfo
                .SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    // Poster/backdrop for the opening seconds (cached only, IO
    // thread): the player must never open on a black void.
    LaunchedEffect(currentIndex) {
        val raw = titles.getOrNull(currentIndex)
            ?.substringBefore("  •")?.trim().orEmpty()
        posterBmp = if (raw.isBlank()) null else withContext(Dispatchers.IO) {
            runCatching {
                Poster.cached(ctx, "movie", raw, null)
                    ?: Poster.cached(ctx, "series", raw, null)
            }.getOrNull()
        }
    }
    LaunchedEffect(player, currentIndex, queueLoadedTick) {
        val p = player ?: return@LaunchedEffect
        // Orientation follows the video: landscape stays landscape,
        // portrait stays portrait (sensor variants allow flipping
        // to the opposite side). Manual rotate button overrides.
        // Tracks may arrive a moment after prepare; poll briefly.
        if (manualOrientation) return@LaunchedEffect
        // Any video track counts, selected or not: an unsupported
        // HEVC track is present but unselected, and waiting only
        // for a selected format left landscape films portrait
        // (v2.7.0 trial). Poll up to ~20s (slow probes / software
        // fallback), with the service-side video size as evidence.
        var vw = 0; var vh = 0
        // Entry strip (code52): the service may already know this
        // film's size (re-entry / queue reattach) — rotate from
        // that BEFORE the first poll tick instead of sitting in
        // a portrait strip while tracks probe. Poll at 100ms so
        // a first entry rotates as soon as the format lands.
        val core0 = PlayerCoreState.snapshot
        if (core0.width > 0 && core0.height > 0 &&
            core0.mediaId == p.currentMediaItem?.mediaId) {
            vw = core0.width; vh = core0.height
        }
        for (attempt in 0 until 200) {
            if (vw > 0 && vh > 0) break
            val fmt = p.currentTracks.groups
                .filter { it.type == C.TRACK_TYPE_VIDEO }
                .firstNotNullOfOrNull { g ->
                    (0 until g.length).firstOrNull { g.isTrackSelected(it) }
                        ?.let { g.getTrackFormat(it) } }
                ?: p.currentTracks.groups
                    .firstOrNull { it.type == C.TRACK_TYPE_VIDEO &&
                        it.length > 0 }?.getTrackFormat(0)
            if (fmt != null && fmt.width > 0 && fmt.height > 0) {
                val rot = fmt.rotationDegrees % 180 != 0
                vw = if (rot) fmt.height else fmt.width
                vh = if (rot) fmt.width else fmt.height
                break
            }
            val core = PlayerCoreState.snapshot
            if (core.width > 0 && core.height > 0 &&
                core.mediaId == p.currentMediaItem?.mediaId) {
                vw = core.width; vh = core.height; break
            }
            delay(100)
        }
        if (vw > 0 && vh > 0) {
            val w = vw; val h = vh
            val target = android.content.pm.ActivityInfo
                .SCREEN_ORIENTATION_SENSOR
            // Only reconfigure the window when it actually changes:
            // unconditional assignment at play start churns the surface.
            hdrActivity?.let { act ->
                if (act.requestedOrientation != target)
                    runCatching { act.requestedOrientation = target }
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        player?.let { p ->
          BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(),
              contentAlignment = Alignment.Center) {
            // Surface sized from the real video aspect: Fit letterboxes,
            // Fill/Crop overflows and is clipped by the screen, Stretch
            // fills. PlayerView alone stretched landscape films to
            // portrait height on Shehab's phone.
            // Canonical Media3 sizing: full-screen view, resizeMode
            // does the aspect work. Compose Modifier.size() is coerced
            // by parent constraints, which broke Fill overflow and
            // squeezed Fit on device despite correct math.
            val modeSnapshot = aspectMode // read in composition so mode changes recompose
            // code181: ignore a stale aspect tagged to another item.
            // code184 ROOT CAUSE (a=0.000 in code182 diagnostics):
            // the UI player is a MediaController; Media3 session
            // state does not deliver onVideoSizeChanged (nor a
            // usable track-format size) to controllers, so the
            // listener writes above never fire and videoAspect
            // stayed 0 through every crop mechanism. The service
            // publishes the real size in PlayerCoreState.snapshot
            // (mutableStateOf, rotation already applied) — read
            // it here so composition recomposes when it lands.
            val coreSnap = PlayerCoreState.snapshot
            val coreAspect = if (coreSnap.width > 0 &&
                    coreSnap.height > 0 &&
                    (coreSnap.mediaId.isEmpty() ||
                        coreSnap.mediaId == currentMediaId()))
                AspectMath.videoAspect(coreSnap.width,
                    coreSnap.height, 1f, 0) else 0f
            val effAspect = when {
                videoAspect > 0f && (videoAspectFor.isEmpty() ||
                    videoAspectFor == currentMediaId()) -> videoAspect
                else -> coreAspect
            }
            // code185 (Instinct): the crop decision is NOT made
            // here any more. It lives in applyVideoTransform,
            // from the live aspect, because a composition that
            // never re-runs was exactly how six attempts
            // produced no crop at all (a=0.000, crop=0).
            // code182: ONE sizing authority (Instinct). The
            // container stays exactly the screen and the crop is
            // a scale on the video view. requiredSize is gone:
            // PlayerView IS an AspectRatioFrameLayout and ARFL
            // overrides the measured size it is given
            // (setMeasuredDimension in onMeasure whenever the
            // aspect is known and resizeMode != FILL), so the
            // Compose container was never the authority; while
            // it was present the view already had the video
            // aspect, coverScales returned 1/1, and every crop
            // after it was a no-op. Code181's LayoutParams
            // cover box is likewise replaced: one mechanism.
            val surfaceMod = Modifier.fillMaxSize()
            // Zoom/filter snapshots read in composition: AndroidView
            // update{} reads do not subscribe, so capture here.
            val videoAspectSnapshot = effAspect
            val portraitSnapshot = maxHeight > maxWidth
            val mediaIdSnapshot = currentMediaId()
            val zoomSnapshot = zoomScale
            val zoomPanXSnapshot = zoomPanX
            val zoomPanYSnapshot = zoomPanY
            val filtersActive = vidSaturation != 1f ||
                vidContrast != 1f || vidBrightness != 1f
            // Filter graphicsLayer gate: a hardware layer +
            // renderEffect over SurfaceView blanks video on weak
            // ROMs, so it may only wrap a picture PixelCopy has
            // actually seen this epoch (or where copying is
            // unavailable and provisional proof stands), never
            // during a suspect, and never again for an item whose
            // layer the watchdog already dropped for blanking.
            val filterLayerAllowed = filtersActive &&
                Build.VERSION.SDK_INT >= 31 &&
                filterLayerSuppressedFor != currentMediaId() &&
                visibleSnap.suspect == VisibleSuspect.NONE &&
                (visibleSnap.pixelVisible ||
                    visibleSnap.pixelUnavailable)
            // NO key(modeSnapshot): recreating PlayerView on aspect
            // change can black-screen/crash weak ROMs; update{}
            // sets resizeMode on the same view. key() changes only
            // on a render-path switch or the ladder's RECREATE
            // step: a fresh PlayerView then, never per-recomposition
            // churn. Render path (v2.7.3): Unisoc starts on
            // TextureView (in-window compositing, immune to the
            // SurfaceView hole-punch/z-order/shutter failures that
            // stayed black through v2.7.2); other devices keep
            // SurfaceView (cheaper, HDR passthrough). The repair
            // ladder switches paths mid-playback either way.
            val renderPathSnapshot = renderPath
            key(renderPathSnapshot, surfaceRecreateTick) {
            AndroidView(
                factory = { c ->
                    // PlayerView picks SurfaceView vs TextureView
                    // ONLY from the surface_type constructor attr
                    // (no setter in Media3 1.7.1), so the texture
                    // variant is inflated from XML.
                    val pv = if (renderPathSnapshot ==
                        RenderPath.TEXTURE_VIEW) {
                        android.view.LayoutInflater.from(c).inflate(
                            R.layout.player_view_texture, null)
                            as PlayerView
                    } else PlayerView(c)
                    pv.apply {
                        setBackgroundColor(android.graphics.Color.BLACK)
                        useController = false
                        setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER) // own spinner below
                        // Shutter must NEVER cover the picture: it
                        // is opaque black until the controller gets
                        // onRenderedFirstFrame, so a view created
                        // after the first frame sits black over a
                        // rendering surface (audio+subs playing).
                        // Our poster/spinner own the opening.
                        setShutterBackgroundColor(
                            android.graphics.Color.TRANSPARENT)
                        // Own poster owns artwork; PlayerView
                        // artwork is another overlay that can cover.
                        setUseArtwork(false)
                        // NO setZOrderMediaOverlay / setZOrderOnTop:
                        // default z-order (below the window, so
                        // controls/subtitles/poster stay on top) is
                        // the only ordering weak OEM compositors
                        // handle reliably; media-overlay ordering
                        // is a black-picture suspect on Unisoc.
                        findSurfaceView(this)?.let { sv ->
                            // A recreated view must not leave our
                            // callback on the OLD SurfaceView: its
                            // destroyed/changed events would drive
                            // the tracker for the new surface.
                            surfaceHook.surfaceView
                                ?.takeIf { it !== sv }?.holder
                                ?.removeCallback(surfaceCallback)
                            surfaceHook.surfaceView = sv
                            surfaceHook.textureView = null
                            sv.holder.addCallback(surfaceCallback)
                        }
                        findTextureView(this)?.let { tv ->
                            // Never set tv.surfaceTextureListener:
                            // MediaController owns that single slot
                            // and forwards the Surface to the
                            // session. Availability is poll-synced.
                            surfaceHook.textureView = tv
                            surfaceHook.surfaceView = null
                        }
                        PlayerCoreState.update {
                            it.copy(renderPath =
                                renderPathSnapshot.diag) }
                        PlayerDiagnostics.record(ctx, "render-view",
                            "path=${renderPathSnapshot.diag} " +
                                "recreate=$surfaceRecreateTick " +
                                PlayerDiagnostics.snapshotLine())
                    }
                },
                onRelease = { view ->
                    // Remove from THIS view's surface only: on a
                    // recreate the hook may already point at the
                    // new view, and removing there would strip
                    // the live callback while the stale one
                    // keeps voiding proof.
                    findSurfaceView(view)?.apply {
                        holder.removeCallback(surfaceCallback)
                    }
                    // Never leak a zoom transform into a recreated
                    // view, either render path.
                    findVideoView(view)?.apply {
                        scaleX = 1f; scaleY = 1f
                        translationX = 0f; translationY = 0f
                    }
                    // Detach the controller from THIS view only.
                    // Identity-safe in MediaController: clearing
                    // the old path's view after the new path is
                    // set cannot detach the new surface.
                    runCatching { view.player = null }
                    if (surfaceHook.view === view) {
                        surfaceHook.view = null
                        surfaceHook.surfaceView = null
                        surfaceHook.textureView = null
                        visibleTracker.onSurfaceLost(
                            System.currentTimeMillis())
                        publishVisible("view-released")
                    }
                },
                update = { view ->
                    if (view.player !== p) view.player = p
                    // v2.6.6 black-audio-only fix: after backgrounding,
                    // SurfaceView is destroyed while the service keeps
                    // audio; on return the same view never rebinds.
                    // Tag the view and force a rebind when resumed
                    // (see lifecycle effect below).
                    playerViewRef = view
                    surfaceHook.view = view
                    surfaceHook.controller = p
                    surfaceHook.mediaId =
                        p.currentMediaItem?.mediaId ?: currentMediaId()
                    findSurfaceView(view)?.let { sv ->
                        if (surfaceHook.surfaceView !== sv) {
                            surfaceHook.surfaceView?.holder
                                ?.removeCallback(surfaceCallback)
                            surfaceHook.surfaceView = sv
                            sv.holder.addCallback(surfaceCallback)
                        }
                    }
                    // code185: no resize/aspect decision here.
                    // applyVideoTransform owns resizeMode, the
                    // crop decision and the scale, from the
                    // live aspect; this block only feeds it.
                    findTextureView(view)?.let { tv ->
                        if (surfaceHook.textureView !== tv)
                            surfaceHook.textureView = tv
                        // Reconcile with code181: if its
                        // LayoutParams cover box ever ran in this
                        // process, restore match-parent so the
                        // scale below is the only crop authority
                        // (a cover-sized view would make
                        // coverScales return 1/1 again).
                        val lp = tv.layoutParams
                        if (lp != null &&
                                (lp.width != android.view.ViewGroup
                                    .LayoutParams.MATCH_PARENT ||
                                 lp.height != android.view.ViewGroup
                                    .LayoutParams.MATCH_PARENT)) {
                            tv.layoutParams =
                                android.widget.FrameLayout
                                    .LayoutParams(
                                        android.view.ViewGroup
                                            .LayoutParams.MATCH_PARENT,
                                        android.view.ViewGroup
                                            .LayoutParams.MATCH_PARENT)
                        }
                    }
                    // code182: one authority. The container is the
                    // screen; the crop and pinch zoom are one
                    // uniform scale on the video view, applied
                    // here and again after every layout from the
                    // live size. Zoom is a view transform, NOT a
                    // Compose graphicsLayer: no hardware
                    // layer/renderEffect wraps the surface for
                    // pinch zoom (that blanked video on weak
                    // ROMs), subtitles/controls stay unzoomed.
                    coverArgs.mode = modeSnapshot
                    coverArgs.portrait = portraitSnapshot
                    coverArgs.mediaId = mediaIdSnapshot
                    coverArgs.aspect = videoAspectSnapshot
                    coverArgs.zoom = zoomSnapshot
                    coverArgs.panX = zoomPanXSnapshot
                    coverArgs.panY = zoomPanYSnapshot
                    coverArgs.reason = "update"
                    applyVideoTransform(view, coverArgs, ctx)
                    if (coverListened.add(view)) {
                        view.addOnLayoutChangeListener {
                            v, _, _, _, _, _, _, _, _ ->
                            coverArgs.reason = "layout"
                            applyVideoTransform(v, coverArgs, ctx)
                        }
                    }
                    // REGRESSION GUARD (v2.5.7): do NOT touch the
                    // window color mode, preferred display mode, or
                    // surface frame rate here. v2.5.6 did that in
                    // this update block (every recomposition) and
                    // playback went black + codec-error + buffering
                    // on Shehab's phone. PlayerGuardTest fails the
                    // build if those calls return to this file.
                    // PGS/DVB/VobSub are bitmap cues: only Media3's
                    // SubtitleView can render them. Text cues stay on
                    // SeB's own overlay (subtitleView hidden then).
                    val selTextMime = p.currentTracks.groups
                        .filter { it.type == C.TRACK_TYPE_TEXT }
                        .firstNotNullOfOrNull { g ->
                            (0 until g.length).firstOrNull { g.isTrackSelected(it) }
                                ?.let { g.getTrackFormat(it).sampleMimeType } }
                    val bitmapSubs = selTextMime != null && listOf(
                        "pgs", "dvbsub", "vobsub", "x-subrip-image")
                        .any { selTextMime.contains(it, true) }
                    view.subtitleView?.apply {
                        val showBitmap = bitmapSubs && extCues.isEmpty()
                        if (visibility != if (showBitmap)
                                android.view.View.VISIBLE
                                else android.view.View.GONE)
                            visibility = if (showBitmap)
                                android.view.View.VISIBLE
                                else android.view.View.GONE
                        if (!showBitmap) return@apply
                        // Style only when it actually changed: this
                        // update runs on every subtitle tick and
                        // re-styling SubtitleView each time janked/
                        // crashed weak ROMs.
                        val styleKey = "$capSize|$capColor|$capBgAlpha|" +
                            Settings.subtitleBottom
                        if (tag == styleKey) return@apply
                        tag = styleKey
                        setApplyEmbeddedStyles(false)
                        setApplyEmbeddedFontSizes(false)
                        setFixedTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, capSize)
                        setBottomPaddingFraction(Settings.subtitleBottom.coerceIn(0.02f, 0.4f))
                        setStyle(androidx.media3.ui.CaptionStyleCompat(
                            capColor,
                            android.graphics.Color.argb(
                                (capBgAlpha * 255).toInt(), 0, 0, 0),
                            android.graphics.Color.TRANSPARENT,
                            androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_NONE,
                            android.graphics.Color.TRANSPARENT, null))
                    }
                },
                // graphicsLayer ONLY for an allowed filter (see
                // filterLayerAllowed gate above): zoom no longer
                // wraps the surface in a layer at all, neutral
                // filters never do, pre-31 never does (renderEffect
                // does not exist there, so the layer was pure
                // blanking risk), and a suspect/suppressed item
                // drops the layer in composition immediately.
                modifier = if (!filterLayerAllowed) surfaceMod
                else surfaceMod.graphicsLayer {
                    val m = androidx.compose.ui.graphics.ColorMatrix()
                    val sat = androidx.compose.ui.graphics.ColorMatrix()
                        .apply { setToSaturation(vidSaturation) }
                    val bc = androidx.compose.ui.graphics.ColorMatrix(floatArrayOf(
                        vidContrast * vidBrightness, 0f, 0f, 0f, (1f - vidContrast) * 127f,
                        0f, vidContrast * vidBrightness, 0f, 0f, (1f - vidContrast) * 127f,
                        0f, 0f, vidContrast * vidBrightness, 0f, (1f - vidContrast) * 127f,
                        0f, 0f, 0f, 1f, 0f))
                    m.timesAssign(sat); m.timesAssign(bc)
                    renderEffect =
                        android.graphics.RenderEffect.createColorFilterEffect(
                            android.graphics.ColorMatrixColorFilter(m.values))
                            .asComposeRenderEffect()
                }
            )
            }
          }
        } ?: Box(Modifier.fillMaxSize())
        // Opening backdrop: cached poster + title + spinner until
        // the first frame renders, instead of black. It stays
        // while a black-with-audio file falls back (position
        // advancing is NOT a picture — Backrooms sat black for
        // 15 minutes behind this exemption) and yields to the
        // error card. frameEverFor is not reset on resume, so a
        // returning picture is never covered again.
        val audioOnlyKnown = player?.currentTracks?.groups
            ?.let { it.isNotEmpty() &&
                it.none { g -> g.type == C.TRACK_TYPE_VIDEO } } == true
        // Proof-based (v2.7.2): stale firstFrame/frameEver no
        // longer hides the poster over a lost surface, and a
        // proven picture is never covered again.
        val showPoster = !visibleSnap.proof &&
            visibleSnap.posterVisible &&
            (visibleSnap.mediaId.isBlank() ||
                visibleSnap.mediaId == currentMediaId()) &&
            errorText == null && !audioOnlyKnown
        if (showPoster && !inPip) {
            // NEVER opaque (v2.7.1): SurfaceView composites BELOW
            // the window, so an opaque poster box covers a video
            // that is actually rendering underneath — one whole
            // class of "black screen, audio playing". Poster art
            // is translucent over the surface; the moment a frame
            // is confirmed this layer leaves entirely.
            Box(Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center) {
                posterBmp?.let { bmp ->
                    // code159: bounded Fit, not full-screen Crop —
                    // disc/ring poster art cropped to fill became a
                    // huge grey ring over the centre controls.
                    Image(bmp.asImageBitmap(), null,
                        contentScale = androidx.compose.ui.layout
                            .ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth(0.62f)
                            .fillMaxHeight(0.62f).alpha(0.40f))
                    Box(Modifier.fillMaxSize().background(
                        Brush.verticalGradient(listOf(
                            Color.Black.copy(alpha = 0.35f),
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.75f)))))
                }
                // No duplicate centre S / title while controls are
                // up: the centre morph mark + top bar already own
                // those (the overlapping poster S was the ghost
                // behind Play). Poster art stays translucent.
                if (!showControls && openingDoneFor != currentMediaId() &&
                    posterTitleVisible(showPoster, position,
                        System.currentTimeMillis() - playerOpenedAt)) Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(32.dp)) {
                    Spacer(Modifier.height(92.dp))
                    Text(displayTitle(currentTitle()),
                        color = Color.White,
                        fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        textAlign = androidx.compose.ui.text.style
                            .TextAlign.Center)
                    if (duration > 0) {
                        Spacer(Modifier.height(4.dp))
                        Text(fmtDuration(duration), color = TextMuted,
                            fontSize = 13.sp)
                    }
                }
            }
        }

        if (inPip && activeSubText.isNotBlank()) {
            Box(Modifier.align(Alignment.BottomCenter)
                .padding(bottom = 10.dp, start = 12.dp, end = 12.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(Settings.subtitleBgColorArgb)
                    .copy(alpha = capBgAlpha))
                .padding(horizontal = 8.dp, vertical = 3.dp)) {
                CaptionPreviewText(activeSubText, maxOf(12f, capSize * 0.75f), capColor)
            }
        }
        if (!inPip) {
            // Gesture layer: ONE pointerInput, tap/drag/pinch as
            // concurrent detectors (code140). Three chained
            // pointerInput modifiers let the tap detector's
            // down-consumption starve the drag detector in the
            // Initial pass — swipes were dead while taps worked.
            Box(Modifier.fillMaxSize()
                .pointerInput(locked) {
                  coroutineScope {
                   launch {
                    if (locked) {
                        // Locked: the only gesture left is tap-to-reveal
                        // the lock icon. No seek/speed/controls.
                        detectTapGestures(onTap = {
                            lockRevealed = true
                            lockRevealTick++
                        })
                        return@launch
                    }
                    detectTapGestures(
                        onTap = { showControls = !showControls },
                        onDoubleTap = { offset ->
                            if (zoomScale > 1.01f) {
                                zoomScale = 1f; zoomPanX = 0f; zoomPanY = 0f
                                zoomChipText = "Zoom reset"; zoomChipTick++
                                return@detectTapGestures
                            }
                            val p = player ?: return@detectTapGestures
                            val side = if (offset.x < size.width / 2) -1 else 1
                            val from = p.currentPosition
                            val knownDur = knownSeekDuration(
                                p.duration, duration)
                            val to = if (side < 0)
                                (from - Settings.doubleTapSec * 1000L).coerceAtLeast(0)
                            else if (knownDur > 0)
                                (from + Settings.doubleTapSec * 1000L)
                                    .coerceAtMost((knownDur - 1000).coerceAtLeast(0))
                            else from + Settings.doubleTapSec * 1000L
                            seekBy(if (side < 0) -Settings.doubleTapSec * 1000L
                                else Settings.doubleTapSec * 1000L)
                            if (side > 0) noteManualSeek(from, to)
                            // YouTube-style accumulating ripple.
                            val now = System.currentTimeMillis()
                            rippleSec = if (side == rippleSide &&
                                now - lastDoubleTapMs < 900)
                                rippleSec + Settings.doubleTapSec
                            else Settings.doubleTapSec
                            lastDoubleTapMs = now
                            rippleSide = side
                            rippleTick++
                        },
                        onLongPress = {
                            player?.playbackParameters =
                                PlaybackParameters(Settings.longPressSpeed, 1f)
                            holdSpeed = true
                        },
                        onPress = {
                            tryAwaitRelease()
                            holdSpeed = false
                            player?.playbackParameters = PlaybackParameters(speed, 1f)
                        }
                    )
                   }
                   launch {
                    if (locked) {
                        // Consume every drag: locked means locked —
                        // no seek/brightness/volume, and nothing
                        // falls through to anything underneath.
                        detectDragGestures { change, _ -> change.consume() }
                        return@launch
                    }
                    var startX = 0f; var mode = 0; var seekAccum = 0f
                    var seekTargetLocal = -1L
                    var volumeAccum = 0f
                    // Direction accumulator: the axis is chosen ONCE,
                    // after real travel. Picking it from the first
                    // drag event (a few px) locked a vertical swipe
                    // into seek whenever the first delta happened to
                    // lean sideways - the "swipe jumps" feel.
                    var dirX = 0f; var dirY = 0f
                    val dirSlop = 12.dp.toPx()
                    // Baselines captured ONCE when the mode is chosen
                    // (player batch 2026-12-16): seek target must not
                    // drift with live position, brightness/volume
                    // must not jump on the first frame.
                    var seekBase = 0L
                    var brightBase = 0f
                    var volBase = 0
                    var volMax = 1
                    // Swipe-hang guard (code52): a drag fires dozens
                    // of events/sec; writing gesture state + tick +
                    // overlay text on EVERY event recomposed the
                    // player continuously on weak phones and the
                    // swipe felt stuck. Publish only real changes:
                    // indicator tick at most every 400ms, seek
                    // label once per second of target.
                    var lastTickAt = 0L; var lastSeekSec = -1L
                    fun publishGesture(kind: Int, frac: Float) {
                        if (gestureKind != kind ||
                            kotlin.math.abs(gestureFrac - frac) >=
                                0.005f) {
                            gestureKind = kind; gestureFrac = frac
                        }
                        val now = System.currentTimeMillis()
                        if (now - lastTickAt >= 400L) {
                            lastTickAt = now; gestureTick++
                        }
                    }
                    detectDragGestures(
                        onDragStart = { offset ->
                            startX = offset.x; mode = 0; seekAccum = 0f
                            seekTargetLocal = -1L
                            volumeAccum = 0f; dirX = 0f; dirY = 0f
                        },
                        onDragEnd = {
                            val p = player
                            seekDragging = false
                            if (mode == 3 && p != null &&
                                seekTargetLocal >= 0) {
                                seekPreview = seekTargetLocal
                                val from = p.currentPosition
                                // Same seek bookkeeping as slider/
                                // seekBy: poll guard + spinner gate
                                // key off lastSeekAt.
                                lastSeekAt =
                                    System.currentTimeMillis()
                                position = seekPreview!!
                                currentCue = ""; subGen++
                                p.seekTo(seekPreview!!)
                                if (seekPreview!! > from) noteManualSeek(from, seekPreview!!)
                            }
                            seekPreview = null; overlayText = null
                            lastSeekSec = -1L; gestureTick++; mode = 0
                        },
                        onDragCancel = {
                            seekDragging = false
                            // A cancelled drag (system back gesture, a
                            // parent stealing the pointer) used to
                            // leave the seek chip on screen and the
                            // preview armed, so the swipe looked hung
                            // until the next touch. Clear it exactly
                            // like onDragEnd, but never seek.
                            seekPreview = null; overlayText = null
                            lastSeekSec = -1L; gestureTick++; mode = 0
                        },
                        onDrag = { change, drag ->
                            // Brightness/volume need no player
                            // (code140): gating the whole drag on
                            // player!=null killed every swipe
                            // while the controller was connecting
                            // or reconnecting. Only seek needs it.
                            val p = player
                            if (pinchActive) {
                                // Two-finger pinch owns the gesture;
                                // never seek/brightness/volume under it.
                                seekPreview = null
                                change.consume()
                                return@detectDragGestures
                            }
                            if (mode == 0) {
                                dirX += drag.x; dirY += drag.y
                                if (maxOf(abs(dirX), abs(dirY)) <
                                        dirSlop) {
                                    // Too early to know the axis:
                                    // consume and wait for real travel.
                                    change.consume()
                                    return@detectDragGestures
                                }
                                mode = when {
                                    zoomScale > 1.01f -> 4 // pan zoomed picture
                                    abs(dirX) > abs(dirY) ->
                                        if (Settings.gestureSeek &&
                                            p != null &&
                                            knownSeekDuration(
                                                p.duration,
                                                duration) > 0) 3 else 0
                                    startX < size.width / 2 ->
                                        if (Settings.gestureBrightness) 1 else 0
                                    else -> if (Settings.gestureVolume) 2 else 0
                                }
                                when (mode) {
                                    1 -> {
                                        val lp = activity.window.attributes
                                        brightBase =
                                            if (lp.screenBrightness in 0f..1f)
                                                lp.screenBrightness
                                            else runCatching {
                                                android.provider.Settings.System.getInt(
                                                    ctx.contentResolver,
                                                    android.provider.Settings.System
                                                        .SCREEN_BRIGHTNESS) / 255f
                                            }.getOrDefault(0.5f)
                                    }
                                    2 -> {
                                        volMax = audio.getStreamMaxVolume(
                                            AudioManager.STREAM_MUSIC)
                                            .coerceAtLeast(1)
                                        volBase = audio.getStreamVolume(
                                            AudioManager.STREAM_MUSIC)
                                        volumeAccum = 0f
                                    }
                                    3 -> {
                                        // Base on the clock-driven
                                        // position, like seekBy: the raw
                                        // controller position is frozen
                                        // on this device and a swipe
                                        // from it landed minutes off.
                                        seekBase = pendingSeekTarget
                                            ?: position
                                        // A seek drag always shows its
                                        // bubble: the bubble is part of
                                        // the controls layer, so it must
                                        // be up for the drag to read.
                                        showControls = true
                                    }
                                }
                                // Slop already spent counts as movement,
                                // so the first applied frame does not jump.
                                seekAccum = dirX
                                change.consume()
                                return@detectDragGestures
                            }
                            when (mode) {
                                1 -> { // brightness from captured base
                                    dirY += drag.y
                                    val lp = activity.window.attributes
                                    val next = (brightBase -
                                        dirY / size.height)
                                        .coerceIn(0.01f, 1f)
                                    if (lp.screenBrightness != next) {
                                        lp.screenBrightness = next
                                        activity.window.attributes = lp
                                    }
                                    publishGesture(1, next)
                                }
                                2 -> { // volume from captured base
                                    dirY += drag.y
                                    val want = (volBase +
                                        (-dirY / size.height) * volMax)
                                        .toInt().coerceIn(0, volMax)
                                    if (want != audio.getStreamVolume(
                                            AudioManager.STREAM_MUSIC)) {
                                        audio.setStreamVolume(
                                            AudioManager.STREAM_MUSIC,
                                            want, 0)
                                    }
                                    publishGesture(2,
                                        want.toFloat() / volMax)
                                }
                                4 -> { // pan (zoomed only)
                                    val maxX = (zoomScale - 1f) * size.width / 2f
                                    val maxY = (zoomScale - 1f) * size.height / 2f
                                    zoomPanX = (zoomPanX + drag.x)
                                        .coerceIn(-maxX, maxX)
                                    zoomPanY = (zoomPanY + drag.y)
                                        .coerceIn(-maxY, maxY)
                                }
                                3 -> { // seek (mode 3 needs player)
                                    seekDragging = true
                                    seekAccum += drag.x
                                    val dur = knownSeekDuration(
                                        p?.duration ?: 0L, duration)
                                    if (dur <= 0) {
                                        change.consume()
                                        return@detectDragGestures
                                    }
                                    // Span follows the file (30s..10min
                                    // for full width); fixed 120s
                                    // saturated short clips. Target from
                                    // the captured base, never live
                                    // position, so preview cannot drift.
                                    val span = dur.coerceIn(30_000L, 600_000L)
                                    val deltaMs = (seekAccum / size.width * span).toLong()
                                    val target = (seekBase + deltaMs).coerceIn(0, dur)
                                    seekTargetLocal = target
                                    // Publish state once per
                                    // target second (code144):
                                    // per-event seekPreview writes
                                    // recomposed the whole player
                                    // dozens of times/sec and the
                                    // swipe stuttered on weak phones.
                                    if (target / 1000L != lastSeekSec) {
                                        lastSeekSec = target / 1000L
                                        seekPreview = target
                                        overlayText =
                                            seekBubbleText(target, dur)
                                    }
                                }
                            }
                            change.consume()
                        }
                    )
                   }
                   launch {
                // Pinch zoom/pan: only ever acts with 2+ fingers, so
                // it cannot steal taps, double-tap seek, or the
                // brightness/volume/seek drags. Consumes its events
                // so nothing else (drawer/system gesture inside the
                // player) can trigger from the same touch.
                    if (locked) return@launch
                    awaitPointerEventScope {
                        var prevDist = 0f
                        var prevCx = 0f; var prevCy = 0f
                        var wasPinching = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.size >= 2) {
                                pinchActive = true; wasPinching = true
                                val a = pressed[0].position
                                val b = pressed[1].position
                                val dist = kotlin.math.hypot(
                                    a.x - b.x, a.y - b.y)
                                val cx = (a.x + b.x) / 2f
                                val cy = (a.y + b.y) / 2f
                                if (prevDist > 0f && dist > 0f) {
                                    val nextScale = (zoomScale *
                                        dist / prevDist)
                                        .coerceIn(1f, 4f)
                                    // Publish only meaningful
                                    // changes (code52): per-event
                                    // zoom writes recomposed the
                                    // whole player and pinch felt
                                    // like it hung mid-gesture.
                                    if (kotlin.math.abs(
                                            nextScale - zoomScale) >=
                                            0.002f ||
                                        kotlin.math.abs(cx - prevCx) >=
                                            1.5f ||
                                        kotlin.math.abs(cy - prevCy) >=
                                            1.5f) {
                                        zoomScale = nextScale
                                        if (zoomScale <= 1.01f) {
                                            zoomScale = 1f
                                            zoomPanX = 0f
                                            zoomPanY = 0f
                                        } else {
                                            val maxX = (zoomScale -
                                                1f) * size.width / 2f
                                            val maxY = (zoomScale -
                                                1f) * size.height / 2f
                                            zoomPanX = (zoomPanX + cx -
                                                prevCx)
                                                .coerceIn(-maxX, maxX)
                                            zoomPanY = (zoomPanY + cy -
                                                prevCy)
                                                .coerceIn(-maxY, maxY)
                                        }
                                    }
                                }
                                prevDist = dist; prevCx = cx; prevCy = cy
                                pressed.forEach { it.consume() }
                            } else {
                                if (wasPinching && zoomScale > 1.01f) {
                                    zoomChipText = "Zoom " +
                                        "%.2fx".format(zoomScale)
                                    zoomChipTick++
                                }
                                wasPinching = false
                                pinchActive = false
                                prevDist = 0f
                            }
                        }
                    }
                   }
                  }
                }
            )

            // Seek arrows (v2.6.6): chevrons travel in the seek
            // direction and fade out along the way — forward
            // left-to-right, backward mirrored. No pop in/out.
            if (rippleSide != 0) {
                val rippleAnim = remember { Animatable(0f) }
                LaunchedEffect(rippleTick) {
                    rippleAnim.snapTo(0f)
                    rippleAnim.animateTo(1f, tween(720,
                        easing = FastOutSlowInEasing))
                    delay(120)
                    rippleSide = 0; rippleSec = 0
                }
                val a = rippleAnim.value
                Box(Modifier.fillMaxHeight().fillMaxWidth(0.5f)
                    .align(if (rippleSide < 0) Alignment.CenterStart
                           else Alignment.CenterEnd),
                    contentAlignment = Alignment.Center) {
                    Row(horizontalArrangement = Arrangement.spacedBy((-16).dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        val order = if (rippleSide > 0) listOf(0, 1, 2)
                            else listOf(2, 1, 0)
                        order.forEach { i ->
                            val local = ((a * 1.6f) - i * 0.22f)
                                .coerceIn(0f, 1f)
                            val alpha = (sin(local * Math.PI)
                                .toFloat()).coerceIn(0f, 1f)
                            Icon(if (rippleSide < 0)
                                    Icons.Outlined.ChevronLeft
                                 else Icons.Outlined.ChevronRight,
                                null, tint = Amber.copy(alpha = alpha),
                                modifier = Modifier.size(66.dp)
                                    .offset(x = (rippleSide *
                                        (local * 46f - 23f)).dp))
                        }
                    }
                    Text("${if (rippleSide < 0) "-" else "+"}${rippleSec}s",
                        color = Color.White.copy(
                            alpha = (1f - a).coerceIn(0f, 1f)),
                        fontWeight = FontWeight.Bold, fontSize = 21.sp,
                        modifier = Modifier.offset(y = 58.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.Black.copy(
                                alpha = 0.45f * (1f - a)))
                            .padding(horizontal = 12.dp, vertical = 3.dp))
                }
            }
            // Hold-to-speed pill, visible only while holding.
            if (holdSpeed) {
                Surface(color = Color.Black.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.align(Alignment.TopCenter)
                        .padding(top = 28.dp)) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("${Settings.longPressSpeed}x", color = Color.White,
                            fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Outlined.FastForward, null, tint = Amber,
                            modifier = Modifier.size(20.dp))
                    }
                }
            }
            // A-B repeat indicator: always visible while armed/on,
            // tap clears. Elegant slim pill, top-start.
            if (abA >= 0) {
                Surface(color = Color.Black.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(999.dp),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp, Amber.copy(alpha = 0.7f)),
                    modifier = Modifier.align(Alignment.TopStart)
                        .padding(top = 64.dp, start = 14.dp)
                        .clickable {
                            abA = -1L; abB = -1L
                            overlayText = "A–B repeat off"
                        }) {
                    Text(if (abB > abA)
                            "A–B  ${fmtDuration(abA)} – ${fmtDuration(abB)}  ✕"
                        else "A set ${fmtDuration(abA)} — set B in More  ✕",
                        color = Amber, fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(
                            horizontal = 12.dp, vertical = 6.dp))
                }
            }
            // Stats overlay (opt-in, hidden by default): real format
            // data from the selected tracks, refreshed by the 500ms
            // position poll. No invented decoder name — MediaController
            // does not expose which decoder the service picked.
            if (showStats) {
                val aFmt = player?.currentTracks?.groups
                    ?.filter { it.type == C.TRACK_TYPE_AUDIO }
                    ?.firstNotNullOfOrNull { g ->
                        (0 until g.length).firstOrNull { g.isTrackSelected(it) }
                            ?.let { g.getTrackFormat(it) } }
                Column(Modifier.align(Alignment.TopStart)
                    .padding(top = if (abA >= 0) 104.dp else 64.dp,
                        start = 14.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black.copy(alpha = 0.68f))
                    .padding(horizontal = 12.dp, vertical = 8.dp)) {
                    val lines = listOfNotNull(
                        videoDiagnostics().takeIf { it.isNotBlank() },
                        aFmt?.let { "Audio  " + (it.codecs ?: it.sampleMimeType ?: "?") +
                            (if (it.sampleRate > 0) "  ${it.sampleRate} Hz" else "") +
                            (if (it.channelCount > 0) "  ${it.channelCount} ch" else "") +
                            (if (it.bitrate > 0) "  ${it.bitrate / 1000} kbps" else "") },
                        "Speed  ${speed}x (pitch corrected)",
                        "Buffer  +${((buffered - position).coerceAtLeast(0)) / 1000}s ahead",
                        if (zoomScale > 1.01f) "Zoom  ${"%.2fx".format(zoomScale)}" else null,
                        if (repairDone.isNotEmpty())
                            "Repair  ${repairDone.joinToString(",")}" else null
                    )
                    lines.forEach {
                        Text(it, color = Color.White, fontSize = 12.sp,
                            fontFamily = androidx.compose.ui.text.font
                                .FontFamily.Monospace)
                    }
                }
            }
            // Brightness / volume side indicator.
            if (gestureKind != 0) {
                Column(Modifier.align(
                        if (gestureKind == 1) Alignment.CenterStart
                        else Alignment.CenterEnd)
                    .padding(horizontal = 22.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(vertical = 14.dp, horizontal = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(if (gestureKind == 1) Icons.Outlined.LightMode
                         else if (gestureFrac <= 0f) Icons.Outlined.VolumeOff
                         else Icons.Outlined.VolumeUp, null,
                        tint = Color.White, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.width(4.dp).height(120.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color.White.copy(alpha = 0.25f)),
                        contentAlignment = Alignment.BottomCenter) {
                        Box(Modifier.fillMaxWidth()
                            .fillMaxHeight(gestureFrac.coerceIn(0f, 1f))
                            .background(Amber))
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("${(gestureFrac * 100).toInt()}%", color = Color.White,
                        fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            // Buffering spinner only while controls are hidden; with
            // controls up it becomes a ring around the play button, so
            // it never overlaps the centre controls.
            if (centreBuffering && !isPlaying &&
                errorText == null && !showControls &&
                System.currentTimeMillis() - lastSeekAt > 1100 &&
                System.currentTimeMillis() -
                    lastPositionAdvanceMs > 1200) {
                // ONE loading: the centre button itself morphs
                // to the S (SebCenterMark), no second spinner.
                Box(Modifier.align(Alignment.Center).size(64.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.35f)),
                    contentAlignment = Alignment.Center) {
                    SebCenterMark(state = CenterMarkState.Loading,
                        size = 40.dp) }
            }

            overlayText?.let {
                Surface(color = Color.Black.copy(alpha = 0.78f),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(999.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Amber.copy(alpha = 0.7f)),
                    modifier = Modifier.align(Alignment.TopCenter)
                        .padding(top = 72.dp)) {
                    Text(it, color = Color.White, fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
                }
            }

            // Small zoom chip (code52): slim, bottom-centre,
            // auto-hides ~900ms after the pinch ends; live value
            // while pinching. Never the big overlay pill.
            val zoomChip = zoomChipText
                ?: if (pinchActive && zoomScale > 1.01f)
                    "Zoom " + "%.2fx".format(zoomScale) else null
            if (zoomChip != null) {
                Surface(color = Color.Black.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(bottom = 96.dp)) {
                    Text(zoomChip, color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(
                            horizontal = 10.dp, vertical = 4.dp))
                }
            }

            // Repair-picture banner: auto-prompt when pixels say
            // sustained black (or no proof while playing), progress
            // + result while the ladder runs, one tap to the next
            // fix. Visible with controls hidden; dismissible, and
            // the overflow menu always offers Repair picture too.
            val showRepairBanner = errorText == null && !inPip &&
                (repairActive ||
                    (repairDismissedFor != currentMediaId() &&
                        playWhenReadyState &&
                        (visibleSnap.suspect == VisibleSuspect.BLACK ||
                            (noProofSinceMs > 0L &&
                                System.currentTimeMillis() -
                                    noProofSinceMs > 8_000L))))
            if (showRepairBanner) {
                Surface(color = Color.Black.copy(alpha = 0.85f),
                    shape = RoundedCornerShape(16.dp),
                    border = androidx.compose.foundation
                        .BorderStroke(1.dp,
                            Amber.copy(alpha = 0.7f)),
                    modifier = Modifier.align(Alignment.TopCenter)
                        .padding(top = 88.dp, start = 16.dp,
                            end = 16.dp)
                        .widthIn(max = 520.dp)) {
                    Column(Modifier.padding(
                        horizontal = 14.dp, vertical = 10.dp)) {
                        Row(verticalAlignment =
                                Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Build, null,
                                tint = Amber,
                                modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(repairStatus
                                ?: "Picture looks black — " +
                                    "sound is playing.",
                                color = Color.White, fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f))
                            IconButton(onClick = {
                                if (repairAwaitingVerdict)
                                    repairDone = emptySet()
                                repairActive = false
                                repairAwaitingVerdict = false
                                repairStatus = null
                                repairDismissedFor =
                                    currentMediaId()
                            }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Outlined.Close,
                                    "Dismiss", tint = TextMuted,
                                    modifier = Modifier.size(18.dp))
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement =
                                Arrangement.spacedBy(10.dp)) {
                            if (repairAwaitingVerdict) {
                                Button(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                        repairActive = false
                                        repairAwaitingVerdict =
                                            false
                                        repairDone = emptySet()
                                        repairStatus = null
                                    },
                                    colors = ButtonDefaults
                                        .buttonColors(
                                            containerColor = Amber,
                                            contentColor =
                                                Color.Black)) {
                                    Text("Picture is back",
                                        fontWeight =
                                            FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false)
                                }
                                OutlinedButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                        manualRepairPicture() }) {
                                    Text("Still black — next fix",
                                        color = Color.White,
                                        maxLines = 1,
                                        softWrap = false)
                                }
                            } else {
                                Button(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                        manualRepairPicture() },
                                    colors = ButtonDefaults
                                        .buttonColors(
                                            containerColor = Amber,
                                            contentColor =
                                                Color.Black)) {
                                    Icon(Icons.Outlined.Build, null,
                                        modifier =
                                            Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (repairDone.isEmpty())
                                            "Repair picture"
                                         else "Try next fix",
                                        fontWeight =
                                            FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false)
                                }
                            }
                        }
                    }
                }
            }

            // Not gated on !isPlaying: black-with-audio is playing,
            // and its error card must still show (watchdog pauses
            // before setting it; a decoder error may not have).
            errorText?.let { msg ->
                Column(Modifier.align(Alignment.Center).padding(32.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.ErrorOutline, null, tint = Amber,
                        modifier = Modifier.size(40.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(msg, color = Color.White, fontSize = 16.sp)
                    Spacer(Modifier.height(16.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Button(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                errorText = null
                                retryTick++
                                val mid = player?.currentMediaItem?.mediaId
                                if (mid != null && decoderFallbackFor != mid) {
                                    decoderFallbackFor = mid
                                    decoderSwitchAt = System.currentTimeMillis()
                                    firstFrameFor = null
                                    overlayText = "Switching decoder…"
                                    // v2.7.1 (audit M3): the error card
                                    // paused playback and the rebuild
                                    // preserved playWhenReady=false, so
                                    // Retry could sit paused forever.
                                    player?.play()
                                    sendDecoderFallback()
                                } else {
                                    // Fresh first-frame window for
                                    // the retry, judged by the
                                    // relaunched watchdog.
                                    decoderSwitchAt =
                                        System.currentTimeMillis()
                                    firstFrameFor = null
                                    player?.prepare(); player?.play()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Amber, contentColor = Color.Black)) {
                            Icon(Icons.Outlined.Refresh, null,
                                modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (decoderFallbackFor !=
                                    player?.currentMediaItem?.mediaId)
                                    "Try software decoding" else "Retry",
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                errorText = null
                                manualRepairPicture()
                            }) {
                            Icon(Icons.Outlined.Build, null,
                                tint = Amber,
                                modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Reload / repair video", color = Color.White,
                                maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(modifier = Modifier.heightIn(min = 48.dp), onClick = onBack) {
                            Text("Back", color = Color.White, maxLines = 1, softWrap = false)
                        }
                        if ((player?.mediaItemCount ?: 0) > 1) {
                            OutlinedButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                errorText = null; player?.seekToNextMediaItem(); player?.play()
                            }) { Text("Skip to next", color = Color.White, maxLines = 1, softWrap = false) }
                        }
                    }
                }
            }

            if (locked) {
                // Hidden during playback until tapped; always shown
                // while paused so the way out is never a mystery.
                val lockVisible = lockRevealed || !isPlaying
                val lockAnimMs = if (Settings.animationsOn) 220 else 0
                val lockAlpha by animateFloatAsState(
                    targetValue = if (lockVisible) 1f else 0f,
                    animationSpec = tween(lockAnimMs), label = "lockAlpha")
                val lockScale by animateFloatAsState(
                    targetValue = if (lockVisible) 1f else 0.7f,
                    animationSpec = tween(lockAnimMs), label = "lockScale")
                if (lockAlpha > 0.01f) IconButton(
                    onClick = {
                        locked = false
                        lockRevealed = false
                        showControls = true
                    },
                    enabled = lockVisible,
                    modifier = Modifier.align(Alignment.CenterStart).padding(12.dp)
                        .graphicsLayer {
                            alpha = lockAlpha
                            scaleX = lockScale
                            scaleY = lockScale
                        }
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f))) {
                    Icon(Icons.Outlined.Lock, "Unlock", tint = Amber,
                        modifier = Modifier.size(26.dp))
                }
            } else {
                val controlsAnim = animateFloatAsState(
                    targetValue = if (showControls) 1f else 0f,
                    animationSpec = tween(
                        if (Settings.animationsOn) 240 else 0),
                    label = "controlsAlpha")
                val controlsComposed by remember {
                    derivedStateOf { controlsAnim.value > 0.01f } }
                // Landscape letterbox controls read tiny
                // (code144 trial): scale centre/side/tool
                // targets up on wide screens. 600dp left a phone
                // in landscape just under the gate, so a phone
                // only ever got the small sizes.
                val bigControls = androidx.compose.ui.platform
                    .LocalConfiguration.current.screenWidthDp >= 480
                if (controlsComposed && errorText == null) Box(
                    Modifier.fillMaxSize()
                        .graphicsLayer {
                            alpha = controlsAnim.value
                            translationY =
                                (1f - controlsAnim.value) * 28f
                        }
                        // Fading-out controls must NOT consume
                        // touches (code140): the old Initial-pass
                        // consume-all ate the down of any swipe
                        // that started during the fade, so the
                        // whole brightness/volume/seek drag was
                        // dead. Taps fall through to the gesture
                        // layer, which toggles controls back on.
                        .then(if (showControls) Modifier else
                            Modifier.clearAndSetSemantics {})) {
                  // Legibility gradients at the edges only — never
                  // a full-screen black layer over the picture.
                  Box(Modifier.fillMaxWidth().height(110.dp)
                      .align(Alignment.TopCenter)
                      .background(Brush.verticalGradient(listOf(
                          Color.Black.copy(alpha = 0.45f),
                          Color.Transparent))))
                  Box(Modifier.fillMaxWidth().height(150.dp)
                      .align(Alignment.BottomCenter)
                      .background(Brush.verticalGradient(listOf(
                          Color.Transparent,
                          Color.Black.copy(alpha = 0.50f)))))
                  Column(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back", tint = Color.White)
                        }
                        Text(displayTitle(
                            titles.getOrNull(currentIndex)
                                ?: player?.currentMediaItem
                                    ?.mediaMetadata?.title?.toString()),
                            color = Color.White,
                            fontSize = 15.sp, fontWeight = FontWeight.Medium,
                            maxLines = 1, modifier = Modifier.weight(1f))
                        // Chromecast: NO MediaRouteButton here — its
                        // constructor crashed playback (translucent
                        // background #0). Cast icon below opens a
                        // guarded chooser dialog on tap only.
                        if (!vault) IconButton(onClick = {
                            val uriStr = uris.getOrNull(currentIndex)
                                ?: player?.currentMediaItem?.mediaId
                            if (uriStr == null) {
                                overlayText = "Nothing to cast yet"
                            } else {
                                val mime = ctx.contentResolver
                                    .getType(Uri.parse(uriStr))
                                    ?: "video/mp4"
                                val castUrl = if (uriStr.startsWith("http"))
                                    uriStr else CastServer.start(
                                        ctx, Uri.parse(uriStr), mime)
                                overlayText = when {
                                    castUrl == null ->
                                        "Cast needs Wi-Fi (same network as TV)"
                                    CastServer.castUrl(ctx, castUrl,
                                        currentTitle(), mime, position) ->
                                        "Casting to TV ✓"
                                    CastServer.showChooser(ctx) ->
                                        "Pick a TV, then tap Cast again"
                                    else -> "Cast unavailable on this device"
                                }
                            }
                        }) {
                            Icon(Icons.Outlined.Cast, "Cast to TV",
                                tint = Color.White)
                        }
                        IconButton(onClick = { showMenu = true }) {
                            Icon(Icons.Outlined.MoreVert, "More", tint = Color.White)
                        }
                        IconButton(onClick = {
                            locked = true; lockRevealed = false; showControls = false
                        }) {
                            Icon(Icons.Outlined.LockOpen, "Lock", tint = Color.White)
                        }
                        if (pipSupported && Settings.pipOn && !vault) {
                            IconButton(onClick = onPip) {
                                Icon(Icons.Outlined.PictureInPictureAlt, "PiP", tint = Color.White)
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    // Prominent Reload/Repair: visible with the
                    // controls, one tap, never buried in the
                    // overflow menu (black picture = user must
                    // find this instantly).
                    Row(Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp),
                        horizontalArrangement =
                            Arrangement.End) {
                        val repairUrgent = repairActive ||
                            visibleSnap.suspect ==
                                VisibleSuspect.BLACK ||
                            (noProofSinceMs > 0L &&
                                System.currentTimeMillis() -
                                    noProofSinceMs > 8_000L)
                        if (!repairUrgent) {
                            // Healthy picture: compact icon only,
                            // never a permanent banner pill.
                            Surface(color = Color.Black.copy(alpha = 0.45f),
                                shape = CircleShape,
                                modifier = Modifier.size(40.dp)
                                    .clickable {
                                        manualRepairPicture() }) {
                                Box(contentAlignment =
                                        Alignment.Center) {
                                    Icon(Icons.Outlined.Refresh,
                                        "Reload / repair video",
                                        tint = Amber,
                                        modifier = Modifier.size(19.dp))
                                }
                            }
                        } else Surface(color = Amber,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.clickable {
                                manualRepairPicture() }) {
                            Row(Modifier.padding(
                                    horizontal = 14.dp,
                                    vertical = 8.dp),
                                verticalAlignment =
                                    Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Refresh,
                                    "Reload / repair video",
                                    tint = Color.Black,
                                    modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Reload / repair video",
                                    color = Color.Black,
                                    fontSize = 13.sp,
                                    fontWeight =
                                        FontWeight.SemiBold,
                                    maxLines = 1, softWrap = false)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 2.dp)) {
                        // Interpolated between 250ms polls so the
                        // thumb glides instead of jumping; exactly
                        // one thumb, buffered is a flat segment
                        // (no second dot).
                        val sliderFrac by animateFloatAsState(
                            targetValue = if (duration > 0)
                                (position.toFloat() / duration)
                                    .coerceIn(0f, 1f) else 0f,
                            animationSpec = tween(
                                if (scrubbing ||
                                    !Settings.animationsOn) 0 else 240,
                                easing = LinearEasing),
                            label = "seekFrac")
                        Slider(
                            modifier = Modifier.fillMaxWidth()
                                .height(if (bigControls) 40.dp else 26.dp),
                            enabled = duration > 0,
                            value = sliderFrac,
                            onValueChange = { v ->
                                scrubbing = true
                                seekDragging = true
                                lastScrubAt =
                                    System.currentTimeMillis()
                                val t = (v * duration).toLong()
                                // Per-second publish (code144):
                                // writing position on every
                                // slider event recomposed the
                                // whole player and the bar
                                // jumped/stuttered. Exact target
                                // is kept for release below.
                                if (kotlin.math.abs(t -
                                        (seekPreview ?: -10_000L)) >=
                                        1_000L) {
                                    seekPreview = t; position = t
                                } else seekPreview = t
                            },
                            onValueChangeFinished = {
                                seekPreview?.let { rawTarget ->
                                    val target = rawTarget.coerceIn(0L,
                                        if (duration > 1000) duration - 1000
                                            else rawTarget)
                                    val from = player?.currentPosition ?: 0
                                    // Seek guard + immediate cue
                                    // recompute: without these the
                                    // poll snapped the time back to
                                    // pre-seek and the old line
                                    // stayed stuck after scrubbing.
                                    lastSeekAt =
                                        System.currentTimeMillis()
                                    position = target
                                    subPosition = target
                                    // One producer (see seekBy).
                                    currentCue = ""
                                    subGen++
                                    val wasPlaying =
                                        player?.playWhenReady == true
                                    player?.seekTo(target)
                                    if (wasPlaying) {
                                        player?.playWhenReady = true
                                        player?.play()
                                    }
                                    if (target > from)
                                        noteManualSeek(from, target)
                                }
                                seekPreview = null
                                scrubbing = false
                                seekDragging = false
                            },
                            thumb = {
                                Box(Modifier.size(11.dp).clip(CircleShape)
                                    .background(Amber)
                                    .border(1.5.dp, Color.White.copy(alpha = 0.9f), CircleShape))
                            },
                            track = { state ->
                                val frac = state.value.coerceIn(0f, 1f)
                                val bufFrac = if (duration > 0)
                                    (buffered.toFloat() / duration).coerceIn(0f, 1f) else 0f
                                Box(Modifier.fillMaxWidth().height(3.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(Color.White.copy(alpha = 0.22f))) {
                                    Box(Modifier.fillMaxWidth(bufFrac).fillMaxHeight()
                                        .background(Color.White.copy(alpha = 0.35f)))
                                    Box(Modifier.fillMaxWidth(frac).fillMaxHeight()
                                        .background(Amber))
                                }
                            }
                        )
                        Row(Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically) {
                            // Clear position / duration: 0:00 at
                            // the start (fmtDuration(0) is --:--),
                            // position clamped to duration, and
                            // remaining time on the right. While
                            // scrubbing the position itself is the
                            // preview (amber), not a duplicated
                            // second time next to it.
                            val shownPos = if (duration > 0)
                                position.coerceIn(0L, duration)
                                else position.coerceAtLeast(0L)
                            Text(
                                (if (shownPos <= 0L) "0:00"
                                    else fmtDuration(shownPos)) +
                                " / " +
                                if (duration > 0)
                                    fmtDuration(duration) else "--:--",
                                color = if (scrubbing) Amber
                                    else Color.White,
                                fontSize = 13.sp,
                                fontWeight = if (scrubbing)
                                    FontWeight.SemiBold
                                    else FontWeight.Normal)
                            Spacer(Modifier.weight(1f))
                            if (duration > 0) Text(
                                "-" + fmtDuration(
                                    (duration - shownPos)
                                        .coerceAtLeast(0L)),
                                color = Color.White.copy(alpha = 0.75f),
                                fontSize = 13.sp)
                        }
                        Row(Modifier.fillMaxWidth()
                            .navigationBarsPadding(),
                            verticalAlignment = Alignment.CenterVertically) {
                            val aspectIcon = when (aspectMode) {
                                1 -> Icons.Outlined.Crop
                                2 -> Icons.Outlined.AspectRatio
                                else -> Icons.Outlined.FitScreen
                            }
                            PlayerToolCell(aspectIcon,
                                listOf("Fit", "Fill", "Stretch")[aspectMode],
                                tint = if (aspectMode == 2) Amber
                                       else Color.White,
                                modifier = Modifier.weight(1f), big = bigControls) {
                                controlsTick++; cycleAspect() }
                            PlayerToolCell(
                                Icons.Outlined.ScreenRotation, "Rotate",
                                modifier = Modifier.weight(1f), big = bigControls) {
                                controlsTick++; manualOrientation = true
                                val act = ctx as? android.app.Activity
                                val land = act?.requestedOrientation ==
                                    android.content.pm.ActivityInfo
                                        .SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                act?.requestedOrientation = if (land)
                                    android.content.pm.ActivityInfo
                                        .SCREEN_ORIENTATION_SENSOR_PORTRAIT
                                else android.content.pm.ActivityInfo
                                    .SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            }
                            PlayerToolCell(Icons.Outlined.Bedtime,
                                "Sleep",
                                tint = if (sleepMinutes > 0 ||
                                    sleepAtEnd) Amber else Color.White,
                                modifier = Modifier.weight(1f), big = bigControls) {
                                controlsTick++; showSleep = true }
                            PlayerToolCell(Icons.Outlined.Speed,
                                "${speed}x", tint = Amber,
                                modifier = Modifier.weight(1f), big = bigControls) {
                                controlsTick++; showSpeed = true }
                            PlayerToolCell(Icons.Outlined.Subtitles,
                                "Subtitles",
                                modifier = Modifier.weight(1f), big = bigControls) {
                                controlsTick++; showTracks = true }
                            PlayerToolCell(Icons.Outlined.NoteAdd,
                                "Add sub",
                                modifier = Modifier.weight(1f), big = bigControls) {
                                controlsTick++; subLauncher.launch(arrayOf("*/*")) }
                        }
                    }
                  }
                  // Exact screen centre, independent of top/bottom
                  // bar heights. Large, VLC-slim (v2.7.1): 34dp
                  // side icons in 56dp targets, 76dp centre mark
                  // that morphs loading-S / play / pause.
                  Row(Modifier.align(Alignment.Center),
                      horizontalArrangement =
                          Arrangement.spacedBy(10.dp),
                      verticalAlignment = Alignment.CenterVertically) {
                    if (queueCount() > 1) IconButton(onClick = { player?.seekToPreviousMediaItem() },
                        enabled = currentIndex > 0,
                        modifier = Modifier.size(
                            if (bigControls) 68.dp else 56.dp)) {
                        Icon(Icons.Outlined.SkipPrevious, "Previous",
                            tint = Color.White.copy(
                                alpha = if (currentIndex > 0) 1f else 0.35f),
                            modifier = Modifier.size(
                                if (bigControls) 42.dp else 34.dp))
                    }
                    IconButton(onClick = { seekBy(-10_000) },
                        modifier = Modifier.size(
                            if (bigControls) 68.dp else 56.dp)) {
                        Icon(Icons.Outlined.Replay10, "-10s",
                            tint = Color.White,
                            modifier = Modifier.size(
                                if (bigControls) 42.dp else 34.dp))
                    }
                    // Magnet not yet saved: centre IS the download
                    // (same morph, no second button / separate S).
                    val playingUri = currentMediaId()
                    val canSave = playingUri.startsWith(
                        "magnet:?", ignoreCase = true)
                    var dlActive by remember(playingUri) {
                        mutableStateOf(false) }
                    var dlFrac by remember(playingUri) {
                        mutableFloatStateOf(-1f) }
                    LaunchedEffect(dlActive, playingUri) {
                        if (!dlActive) return@LaunchedEffect
                        while (true) {
                            val agg = TorrentManager.shared(ctx)
                                .aggregate()
                            dlFrac = agg.progress
                            if (agg.activeCount == 0) {
                                dlActive = false; break
                            }
                            delay(1000)
                        }
                    }
                    val centreState = if (canSave && !dlActive &&
                        !playWhenReadyState && position <= 0L &&
                        !playbackEnded) {
                        CenterMarkState.Download
                    } else centreUiState(
                        // NOT showPoster (code140): proof lagging
                        // mid-film pinned the centre on the loading
                        // S (and disabled its tap) over a playing
                        // picture — centreUiState's own contract is
                        // that pixel proof never gates Pause.
                        playerNull = player == null,
                        bufferingSustained = centreBuffering &&
                            System.currentTimeMillis() -
                                lastPositionAdvanceMs > 1_200L,
                        isPlaying = isPlaying,
                        playWhenReady = playWhenReadyState,
                        ended = playbackEnded)
                    Box(Modifier.size(if (bigControls) 72.dp else 64.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.35f))
                        .semantics {
                            contentDescription = when (centreState) {
                                CenterMarkState.Pause -> "Pause"
                                CenterMarkState.Play ->
                                    if (playbackEnded) "Replay"
                                        else "Play"
                                CenterMarkState.Loading -> "Loading"
                                CenterMarkState.Download -> "Download"
                            }
                        }
                        .clickable(enabled =
                            centreState != CenterMarkState.Loading) {
                            if (centreState ==
                                    CenterMarkState.Download) {
                                TorrentManager.shared(ctx)
                                    .addMagnet(playingUri)
                                dlActive = true; dlFrac = -1f
                                overlayText = "Downloading…"
                                controlsTick++
                                return@clickable
                            }
                            val p = player ?: return@clickable
                            // Ended shows Play: tapping must
                            // replay from the start, not toggle
                            // the still-true playWhenReady to
                            // pause (dead button at the credits).
                            if (playbackEnded) {
                                playbackEnded = false
                                playWhenReadyState = true
                                lastSeekAt =
                                    System.currentTimeMillis()
                                position = 0L; subPosition = 0L
                                // One producer (see seekBy).
                                currentCue = ""
                                subGen++
                                p.seekTo(0L); p.play()
                                controlsTick++
                                return@clickable
                            }
                            // Toggle INTENT: while buffering
                            // isPlaying=false, so the old check
                            // called play() again and the button
                            // looked dead. Optimistic state so
                            // the morph flips on the tap itself.
                            // Toggle from the optimistic state,
                            // not the controller (its value lags
                            // a poll behind on weak phones).
                            lastToggleAt = System.currentTimeMillis()
                            if (playWhenReadyState) {
                                playWhenReadyState = false; p.pause()
                            } else {
                                playWhenReadyState = true; p.play()
                            }
                            controlsTick++
                        },
                        contentAlignment = Alignment.Center) {
                        if (dlActive && dlFrac >= 0f) {
                            Canvas(Modifier.size(76.dp)) {
                                drawArc(
                                    color = Amber,
                                    startAngle = -90f,
                                    sweepAngle = 360f *
                                        dlFrac.coerceIn(0f, 1f),
                                    useCenter = false,
                                    style = androidx.compose.ui.graphics
                                        .drawscope.Stroke(
                                            width = 3.dp.toPx(),
                                            cap = androidx.compose.ui.graphics
                                                .StrokeCap.Round))
                            }
                        }
                        SebCenterMark(
                            state = centreState,
                            size = if (bigControls) 44.dp else 40.dp)
                    }
                    IconButton(onClick = {
                        val from = player?.currentPosition ?: 0
                        seekBy(10_000); noteManualSeek(from, from + 10_000)
                    }, modifier = Modifier.size(
                        if (bigControls) 68.dp else 56.dp)) {
                        Icon(Icons.Outlined.Forward10, "+10s",
                            tint = Color.White,
                            modifier = Modifier.size(
                                if (bigControls) 42.dp else 34.dp))
                    }
                    if (queueCount() > 1) IconButton(onClick = {
                        upNextCancelledFor = -1; upNextDismissedFor = -1
                        player?.seekToNextMediaItem()
                    }, enabled = currentIndex + 1 < queueCount(),
                        modifier = Modifier.size(
                            if (bigControls) 68.dp else 56.dp)) {
                        Icon(Icons.Outlined.SkipNext, "Next",
                            tint = Color.White.copy(alpha =
                                if (currentIndex + 1 < queueCount()) 1f else 0.35f),
                            modifier = Modifier.size(
                                if (bigControls) 42.dp else 34.dp))
                    }
                  }
                }
            }
            // Hidden while the Captions sheet is open: the sheet
            // has the ONE preview; the live line behind it was the
            // duplicate "Caption preview" block (v2.7.0 trial).
            if (activeSubText.isNotBlank() && !showTracks) {
                // Precise position: one mapping for preview + render.
                // Smart placement: letterbox/controls/cue-aware zone,
                // moves only between cues (activeSubText key).
                val screenH = androidx.compose.ui.platform
                    .LocalConfiguration.current.screenHeightDp
                val densityPx = androidx.compose.ui.platform
                    .LocalDensity.current.density
                val smartPos = remember(activeSubText, showControls) {
                    if (!Settings.subtitleSmart) Settings.subtitlePos
                    else when {
                        showControls -> 0.18f
                        activeSubText.length > 90 -> 0.10f
                        else -> 0.02f // lowest: letterbox bar if present
                    }
                }
                val effPos = SubtitlePosMath.effectivePos(
                    smartPos, showControls)
                val subBottom by animateDpAsState(
                    maxOf(
                        (SubtitlePosMath.bottomFraction(effPos) *
                            screenH).dp,
                        // Clear of seek bar + toolbar while controls
                        // are up (subtitle sat ON the seek bar).
                        if (showControls) 100.dp else 24.dp),
                    tween(if (Settings.animationsOn) 420 else 0,
                        easing = FastOutSlowInEasing),
                    label = "subPos")
                Box(Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = subBottom, start = 20.dp, end = 20.dp)
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onDragEnd = { Settings.save() },
                            onDragCancel = { Settings.save() }
                        ) { change, drag ->
                            change.consume()
                            // Drag the subtitle itself: most accurate.
                            // Persist on release — without the save
                            // the dragged position reset next launch.
                            Settings.subtitlePos = (Settings.subtitlePos -
                                drag / (screenH * densityPx) * 0.9f).coerceIn(0f, 1f)
                            Settings.subtitleLayout = "Custom"
                            Settings.subtitleSmart = false
                        }
                    }
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(Settings.subtitleBgColorArgb)
                        .copy(alpha = capBgAlpha)) // honour user bg, incl. 0
                    .padding(horizontal = 10.dp, vertical = 4.dp)) {
                    // VTT cue settings + stacking: each active
                    // external cue renders with its own align /
                    // size / vertical; line% shifts it up.
                    // Single source: render loop text (PlaybackClock),
                    // never a second position-based cue lookup.
                    val cueList = emptyList<SubtitleEngine.Cue>()
                    if (cueList.isEmpty()) CaptionPreviewText(activeSubText,
                        capSize,
                        if ((capColor ushr 24) == 0) 0xFFFFFFFF.toInt() else capColor)
                    else Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        cueList.forEach { cue ->
                            Box(Modifier.fillMaxWidth(cue.sizePct / 100f)
                                .padding(bottom = cue.linePct?.let {
                                    ((100f - it) / 100f * screenH * 0.5f).dp
                                } ?: 0.dp)
                                .graphicsLayer {
                                    rotationZ = when (cue.vertical) {
                                        "rl" -> 90f; "lr" -> -90f; else -> 0f }
                                },
                                contentAlignment = when {
                                    cue.positionPct != null &&
                                        cue.positionPct < 40f ->
                                        Alignment.CenterStart
                                    cue.positionPct != null &&
                                        cue.positionPct > 60f ->
                                        Alignment.CenterEnd
                                    cue.align == "start" ->
                                        Alignment.CenterStart
                                    cue.align == "end" ->
                                        Alignment.CenterEnd
                                    else -> Alignment.Center }) {
                                CaptionPreviewText(cue.text, capSize,
                                    if ((capColor ushr 24) == 0)
                                        0xFFFFFFFF.toInt() else capColor,
                                    cue.align)
                            }
                        }
                    }
                }
            }
            val dualText = dualActiveText
            if (!showTracks && (!dualText.isNullOrBlank() ||
                    !translatedLine.isNullOrBlank())) {
                Column(Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = if (showControls) 148.dp else 72.dp, start = 24.dp, end = 24.dp)
                    .clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    if (!dualText.isNullOrBlank()) Text(dualText, color = Color(0xFFFFE082),
                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    if (!translatedLine.isNullOrBlank()) Text(translatedLine!!,
                        color = Color.White, fontSize = 15.sp)
                }
            }
            // Skip intro (episodes): first ~90s. Honest fixed jump
            // (+85s) when this show has no remembered intro end, or
            // a seek to the point the user taught by manually
            // seeking forward in the first 2 minutes of an earlier
            // episode. No detection is claimed or attempted.
            val skipTarget = skipIntroTargetMs(position, duration,
                isEpisodeItem(), introEnd)
            AnimatedVisibility(
                visible = !locked && skipTarget != null,
                enter = fadeIn(tween(220)) +
                    slideInVertically(tween(220)) { it / 3 },
                exit = fadeOut(tween(160)),
                modifier = Modifier.align(Alignment.BottomEnd)
                    .padding(end = 20.dp,
                        bottom = if (showControls) 92.dp else 32.dp)) {
                Button(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                        skipTarget?.let { player?.seekTo(it) }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Amber,
                        contentColor = Color.Black),
                    shape = RoundedCornerShape(999.dp)) {
                    Text("Skip intro", fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Outlined.SkipNext, null, modifier = Modifier.size(20.dp))
                }
            }
            // Next episode card in the last ~60s (credits zone) or
            // on completion when a real next episode exists in the
            // queue/library. Generic (non-episode) queue items keep
            // the old last-15s Up Next card unchanged.
            val epTarget = nextEpisode
            val hasNext = currentIndex + 1 < queueCount()
            val remainingMs = if (duration > 0) duration - position else Long.MAX_VALUE
            val showNextCard = !locked && errorText == null &&
                upNextDismissedFor != currentIndex && duration > 30_000 &&
                if (epTarget != null)
                    playbackEnded || remainingMs in 1..NEXT_EPISODE_WINDOW_MS
                else hasNext && remainingMs in 1..15_000
            AnimatedVisibility(
                visible = showNextCard,
                enter = fadeIn(tween(220)) +
                    slideInVertically(tween(220)) { it / 3 },
                exit = fadeOut(tween(160)),
                modifier = Modifier.align(Alignment.BottomEnd)
                    .padding(end = 16.dp,
                        bottom = if (showControls) 92.dp else 32.dp)
                    .widthIn(max = 320.dp)) {
                val secs = ((remainingMs.coerceAtLeast(0) + 999) / 1000).toInt()
                Surface(color = Color.Black.copy(alpha = 0.82f),
                    shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(14.dp)) {
                        Text(if (epTarget != null) "NEXT EPISODE" else "UP NEXT",
                            color = Amber, fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text(epTarget?.label ?: queueTitle(currentIndex + 1),
                            color = Color.White,
                            fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 2)
                        Spacer(Modifier.height(4.dp))
                        Text(when {
                                playbackEnded -> "Finished"
                                Settings.autoplayNext &&
                                    remainingMs in 1..15_000 ->
                                    "Playing in ${secs}s"
                                Settings.autoplayNext -> "Autoplay is on"
                                else -> "Autoplay is off"
                            },
                            color = TextMuted, fontSize = 13.sp)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                    if (epTarget != null) {
                                        playNextEpisode()
                                    } else {
                                        val p = player
                                        if (p != null) {
                                            p.currentMediaItem?.let { cur ->
                                                Store.saveProgress(ctx, cur.mediaId,
                                                    Long.MAX_VALUE / 2, Long.MAX_VALUE / 2,
                                                    cur.mediaMetadata.title?.toString() ?: "")
                                            }
                                            upNextDismissedFor = -1
                                            upNextCancelledFor = -1
                                            p.seekToNextMediaItem(); p.play()
                                        }
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Amber,
                                    contentColor = Color.Black)) {
                                Icon(Icons.Outlined.PlayArrow, null,
                                    modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (epTarget != null) "Next episode"
                                     else "Play now",
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                upNextDismissedFor = currentIndex
                                upNextCancelledFor = currentIndex
                                upNextCancelledDuration = duration
                                overlayText = if (epTarget != null)
                                    "Next episode cancelled"
                                else "Up next cancelled"
                            }) { Text("Cancel", color = Color.White) }
                        }
                    }
                }
            }
        }
    }

    if (showMenu) {
        PlayerSheet("More", onClose = { showMenu = false }) {
            // Grouped PotPlayer-style menu; slim chrome stays slim —
            // power features live here, not on the player face.
            @Composable fun header(t: String) {
                Text(t, color = Amber, fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 10.dp, top = 10.dp,
                        bottom = 2.dp))
            }
            header("PLAYBACK")
            if (queueCount() > 1) MenuRow(Icons.Outlined.QueueMusic,
                "Queue  •  ${currentIndex + 1} of ${queueCount()}") {
                showMenu = false; showQueue = true
            }
            MenuRow(Icons.Outlined.Speed, "Speed  •  ${speed}x") {
                showMenu = false; showSpeed = true
            }
            // Frame step: sheet stays open for repeated stepping.
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp))
                    .background(Amber.copy(alpha = 0.13f)),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Movie, null, tint = Amber,
                        modifier = Modifier.size(19.dp))
                }
                Spacer(Modifier.width(12.dp))
                Text("Frame step (pauses)", color = TextMain,
                    fontSize = 15.sp, modifier = Modifier.weight(1f))
                IconButton(onClick = { frameStep(-1) }) {
                    Icon(Icons.Outlined.ChevronLeft, "Previous frame",
                        tint = Amber, modifier = Modifier.size(28.dp))
                }
                IconButton(onClick = { frameStep(1) }) {
                    Icon(Icons.Outlined.ChevronRight, "Next frame",
                        tint = Amber, modifier = Modifier.size(28.dp))
                }
            }
            // A-B repeat, explicit: Set A -> Set B -> looping -> clear.
            MenuRow(Icons.Outlined.RepeatOne, "A–B repeat: " + when {
                abA >= 0 && abB > abA ->
                    "${fmtDuration(abA)} – ${fmtDuration(abB)}  •  tap to clear"
                abA >= 0 -> "A = ${fmtDuration(abA)}  •  tap to set B"
                else -> "off  •  tap to set A" }) {
                when {
                    abA >= 0 && abB > abA -> {
                        abA = -1L; abB = -1L
                        overlayText = "A–B repeat off"
                    }
                    abA >= 0 -> {
                        if (position > abA) {
                            abB = position
                            overlayText = "A–B repeat on"
                            showMenu = false
                        } else overlayText = "B must be after A"
                    }
                    else -> {
                        abA = position
                        overlayText = "A set — tap A–B again at B"
                        showMenu = false
                    }
                }
            }
            MenuRow(Icons.Outlined.Repeat, "Repeat: " +
                listOf("off", "all", "one")[repeatMode]) {
                repeatMode = (repeatMode + 1) % 3
                player?.setRepeatMode(when (repeatMode) {
                    1 -> Player.REPEAT_MODE_ALL
                    2 -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                })
                overlayText = "Repeat " +
                    listOf("off", "all", "one")[repeatMode]
            }
            if (queueCount() > 1) MenuRow(Icons.Outlined.Shuffle,
                "Shuffle queue: " + if (shuffleOn) "on" else "off") {
                shuffleOn = !shuffleOn
                player?.shuffleModeEnabled = shuffleOn
                overlayText = "Shuffle " + if (shuffleOn) "on" else "off"
            }
            MenuRow(Icons.Outlined.Bedtime, "Sleep timer" +
                if (sleepMinutes > 0) "  •  $sleepMinutes min"
                else if (sleepAtEnd) "  •  end of video" else "") {
                showMenu = false; showSleep = true
            }
            header("VIDEO & AUDIO")
            MenuRow(Icons.Outlined.ClosedCaption, "Captions & audio") {
                showMenu = false; showTracks = true
            }
            MenuRow(Icons.Outlined.GraphicEq, "Audio boost & equalizer") {
                showMenu = false; showAudio = true
            }
            MenuRow(Icons.Outlined.Tune, "Video filters") {
                showMenu = false; showFilters = true
            }
            // Always available, even when our pixels think the
            // picture is fine: the user seeing black outranks us.
            MenuRow(Icons.Outlined.Build,
                "Repair picture  •  ${renderPath.label}") {
                showMenu = false
                manualRepairPicture()
            }
            if (zoomScale > 1.01f) MenuRow(Icons.Outlined.ZoomOutMap,
                "Reset zoom (${"%.2fx".format(zoomScale)})") {
                zoomScale = 1f; zoomPanX = 0f; zoomPanY = 0f
                zoomChipText = "Zoom reset"; zoomChipTick++
            }
            MenuRow(Icons.Outlined.PhotoCamera, "Save screenshot") {
                showMenu = false
                saveScreenshot()
            }
            header("MORE")
            if (!vault) MenuRow(Icons.Outlined.Groups,
                "Watch Party" + if (watchParty.phase == WpPhase.IN_ROOM)
                    "  \u2022  ${watchParty.roomCode}" else "") {
                showMenu = false; showWatchParty = true
            }
            MenuRow(Icons.Outlined.Bookmark, "Bookmarks & chapters") {
                showMenu = false; showBookmarks = true
            }
            MenuRow(Icons.Outlined.Info,
                "Stats overlay: " + if (showStats) "on" else "off") {
                showStats = !showStats
            }
            MenuRow(Icons.Outlined.Lock, "Lock controls") {
                showMenu = false
                locked = true; lockRevealed = false; showControls = false
            }
        }
    }
    if (showWatchParty && !vault) WatchPartySheet(watchParty,
        currentUri = currentMediaId(), currentTitle = currentTitle(),
        onClose = { showWatchParty = false })
    if (showBookmarks) {
        PlayerSheet("Bookmarks & chapters", onClose = { showBookmarks = false }) {
            val marks = remember(currentMediaId(), bookmarkTick) {
                BookmarkStore.list(ctx, currentMediaId()) }
            MenuRow(Icons.Outlined.BookmarkAdd, "Bookmark here (${fmtDuration(position)})") {
                BookmarkStore.add(ctx, currentMediaId(), position); bookmarkTick++
                overlayText = "Bookmarked ${fmtDuration(position)}"
            }
            if (introStart >= 0) MenuRow(Icons.Outlined.SkipNext,
                "Chapter: Intro (${fmtDuration(introStart)})") {
                player?.seekTo(introStart); showBookmarks = false }
            var chapters by remember(currentMediaId()) {
                mutableStateOf<List<Chapter>>(emptyList()) }
            LaunchedEffect(currentMediaId()) {
                chapters = withContext(Dispatchers.IO) {
                    runCatching {
                        Chapters.load(ctx, Uri.parse(currentMediaId()))
                    }.getOrDefault(emptyList())
                }
            }
            chapters.forEach { ch ->
                MenuRow(Icons.Outlined.List,
                    "${ch.title}  •  ${fmtDuration(ch.startMs)}") {
                    player?.seekTo(ch.startMs); showBookmarks = false }
            }
            if (marks.isEmpty() && chapters.isEmpty()) Text("No bookmarks yet. Embedded chapters appear here when the file has them; bookmarks work for every file.",
                color = TextMuted, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
            marks.forEach { ms ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { MenuRow(Icons.Outlined.Bookmark, fmtDuration(ms)) {
                        player?.seekTo(ms); showBookmarks = false } }
                    IconButton(onClick = { BookmarkStore.remove(ctx, currentMediaId(), ms); bookmarkTick++ }) {
                        Icon(Icons.Outlined.Delete, "Delete bookmark", tint = TextMuted) }
                }
            }
        }
    }
    if (showFilters) {
        PlayerSheet("Video filters", onClose = { showFilters = false }) {
            listOf("Brightness" to vidBrightness, "Contrast" to vidContrast,
                "Saturation" to vidSaturation).forEach { (label, value) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, color = TextMain, fontSize = 14.sp, modifier = Modifier.width(96.dp))
                    SebSlider(value = value, valueRange = 0.5f..1.5f, onValueChange = {
                        when (label) { "Brightness" -> vidBrightness = it
                            "Contrast" -> vidContrast = it; else -> vidSaturation = it } },
                        modifier = Modifier.weight(1f))
                    Text("${(value * 100).toInt()}%", color = TextMuted, fontSize = 13.sp)
                }
            }
            TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { vidBrightness = 1f; vidContrast = 1f; vidSaturation = 1f }) {
                Text("Reset filters", color = Amber) }
        }
    }
    if (showQueue) {
        PlayerSheet("Queue", onClose = { showQueue = false }) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Autoplay next", color = TextMain, fontSize = 15.sp,
                    modifier = Modifier.weight(1f))
                Switch(checked = Settings.autoplayNext, onCheckedChange = {
                    Settings.autoplayNext = it; Settings.save()
                }, colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.Black,
                    checkedTrackColor = Amber))
            }
            Spacer(Modifier.height(6.dp))
            for (i in 0 until queueCount()) {
                val isCurrent = i == currentIndex
                Row(Modifier.fillMaxWidth().heightIn(min = 50.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isCurrent) Amber.copy(alpha = 0.14f)
                                else Color.Transparent)
                    .clickable {
                        val p = player
                        if (p != null && !isCurrent) {
                            upNextDismissedFor = -1
                            upNextCancelledFor = -1
                            val saved = if (Settings.resumeOn)
                                Store.progress(ctx,
                                    p.getMediaItemAt(i).mediaId)?.posMs ?: 0L
                                else 0L
                            p.seekTo(i, if (saved >
                                Settings.resumeThresholdSec * 1000L) saved else 0L)
                            p.play()
                        }
                        showQueue = false
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (isCurrent) Icon(
                        if (isPlaying) Icons.Outlined.GraphicEq
                        else Icons.Outlined.Pause, null, tint = Amber,
                        modifier = Modifier.size(20.dp))
                    else Text("${i + 1}", color = TextMuted, fontSize = 14.sp,
                        modifier = Modifier.width(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(queueTitle(i),
                            color = if (isCurrent) Amber else TextMain,
                            fontSize = 15.sp, maxLines = 1,
                            fontWeight = if (isCurrent) FontWeight.SemiBold
                                         else FontWeight.Normal)
                        if (i == currentIndex + 1) Text("Up next",
                            color = TextMuted, fontSize = 13.sp)
                    }
                }
            }
        }
    }
    if (showAudio) {
        PlayerSheet("Audio boost & equalizer", onClose = { showAudio = false }) {
            Text("Equalizer preset", color = Amber, fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            SebChipFlow {
                listOf("Flat", "Bass", "Vocal", "Treble", "Night").forEach { preset ->
                    FilterChip(modifier = Modifier.heightIn(min = 48.dp), selected = audioPreset == preset,
                        onClick = { audioPreset = preset; applyAudioFx() },
                        label = { Text(preset) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Amber,
                            selectedLabelColor = Color.Black,
                            labelColor = TextMain))
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Volume boost", color = Amber, fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(if (boostDb <= 0f) "Off"
                     else "+${"%.1f".format(boostDb)} dB",
                    color = TextMain, fontWeight = FontWeight.SemiBold)
            }
            SebSlider(value = boostDb, valueRange = 0f..10f,
                onValueChange = { boostDb = it },
                onValueChangeFinished = { applyAudioFx() })
            if (audioFxOk == false) Text(
                "Boost/EQ couldn't attach to SeB's audio session on " +
                    "this phone, so it is not applied.",
                color = Color(0xFFFF8A80), fontSize = 13.sp)
            else Text(
                "Applies to the phone's media output while SeB plays. " +
                    "High boost can distort — raise it slowly. " +
                    "Night softens bass and lifts dialogue for quiet " +
                    "listening (EQ only, not a compressor).",
                color = TextMuted, fontSize = 13.sp)
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = TextMuted.copy(alpha = 0.25f))
            Spacer(Modifier.height(10.dp))
            // Audio delay (v2.7.1): real engine support in the
            // service audio sink; remembered per file.
            Text("Audio delay (lip-sync)", color = Amber,
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically) {
                SebSlider(
                    value = audioDelayMs.toFloat(),
                    valueRange = -2000f..2000f,
                    onValueChange = {
                        applyAudioDelay(
                            (it / 50f).toInt() * 50L, persist = false) },
                    onValueChangeFinished = {
                        applyAudioDelay(audioDelayMs) },
                    modifier = Modifier.weight(1f))
                Spacer(Modifier.width(10.dp))
                Text(if (audioDelayMs == 0L) "0 ms"
                    else "${if (audioDelayMs > 0) "+" else ""}$audioDelayMs ms",
                    color = TextMain, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.widthIn(min = 72.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(-500L, -100L, 0L, 100L, 500L).forEach { step ->
                    FilterChip(
                        selected = audioDelayMs == step,
                        onClick = { applyAudioDelay(step) },
                        label = { Text(when {
                            step == 0L -> "Reset"
                            step > 0 -> "+$step"
                            else -> "$step" }) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Amber,
                            selectedLabelColor = Color.Black,
                            labelColor = TextMain))
                }
            }
            Spacer(Modifier.height(4.dp))
            Text("Positive holds audio back, negative plays it " +
                "earlier. Saved for this file. External audio files " +
                "are not supported yet.",
                color = TextMuted, fontSize = 13.sp)
        }
    }

    if (showSpeed) {
        PlayerSheet("Playback speed", onClose = { showSpeed = false }) {
            Text("Pitch stays natural at every speed.",
                color = TextMuted, fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 12.dp))
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                SebSlider(value = speed, valueRange = 0.25f..3f,
                    onValueChange = {
                        // Snap to 0.05 so the label is exact.
                        applySpeed((it * 20).toInt() / 20f, persist = false)
                    },
                    onValueChangeFinished = { applySpeed(speed) },
                    modifier = Modifier.weight(1f))
                Spacer(Modifier.width(10.dp))
                Text("${"%.2f".format(speed).trimEnd('0').trimEnd('.')}x",
                    color = Amber, fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.widthIn(min = 52.dp))
            }
            Spacer(Modifier.height(4.dp))
            // Keyed, de-duplicated rows: unkeyed rows in the scrolling
            // sheet could ghost/duplicate during the open animation.
            listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f,
                2.5f, 3f).distinct().forEach { sp ->
                key(sp) {
                    OptionRow("${sp}x", selected = speed == sp) {
                        applySpeed(sp)
                        showSpeed = false
                    }
                }
            }
        }
    }
    if (showSleep) {
        PlayerSheet("Sleep timer", onClose = { showSleep = false }) {
            OptionRow("Off", selected = sleepMinutes == 0 && !sleepAtEnd) {
                sleepMinutes = 0; sleepAtEnd = false; sleepTick++; showSleep = false
                overlayText = "Sleep timer off"
            }
            listOf(15, 30, 45, 60).forEach { m ->
                OptionRow("$m minutes", selected = sleepMinutes == m && !sleepAtEnd) {
                    sleepMinutes = m; sleepAtEnd = false; sleepTick++; showSleep = false
                    overlayText = "Sleep in $m min"
                }
            }
            OptionRow("End of this video", selected = sleepAtEnd) {
                sleepAtEnd = true; sleepMinutes = 0; sleepTick++; showSleep = false
                overlayText = "Pause at end"
            }
        }
    }
    if (showTracks) {
        TracksDialog(
            player = player,
            subDelayMs = subDelayMs,
            hasExternalSub = externalSubUri != null,
            mediaId = player?.currentMediaItem?.mediaId
                ?: uris.getOrNull(currentIndex),
            titleHint = titles.getOrNull(currentIndex),
            onDelayChange = { delta ->
                val p = player
                if (p != null) {
                    // Instant: delay is just an offset in our engine.
                    subDelayMs = (subDelayMs + delta).coerceIn(-30_000, 30_000)
                    val mediaId = p.currentMediaItem?.mediaId
                    val delayNow = subDelayMs
                    overlayText = "Subtitle delay ${delayNow / 1000.0}s"
                    delayAttachJob?.cancel()
                    delayAttachJob = scope.launch {
                        delay(300)
                        if (mediaId != null) withContext(Dispatchers.IO) {
                            SubDelay.set(ctx, mediaId, delayNow)
                        }
                    }
                }
            },
            capSize = capSize, capBgAlpha = capBgAlpha, capColor = capColor,
            onCapStyle = { size, bg, color, persist ->
                capSize = size; capBgAlpha = bg; capColor = color
                if (persist) {
                    // A deliberate size change is a user choice
                    // (respected by the 15->18 migration, even
                    // choosing 15). Background/color persists pass
                    // the unchanged size and must not mark it.
                    if (size != Settings.subtitleSize)
                        ctx.getSharedPreferences(
                            "sebplayer_subtitle_ui",
                            Context.MODE_PRIVATE).edit()
                            .putBoolean("sizeUserChosen", true).apply()
                    Settings.subtitleSize = size
                    Settings.subtitleBgAlpha = bg
                    Settings.subtitleColorArgb = color
                    Settings.save()
                }
            },
            extSubLabel = extSubLabel,
            extCues = extCues,
            extSubFileName = externalSubUri?.path
                ?.substringAfterLast('/'),
            extSubScale = extSubScale,
            extSubRelease = extSubRelease,
            extSubFps = extSubFps,
            videoFps = currentVideoFps(),
            // Provider, not the ticking subPosition value: passing
            // the live value recomposed the whole sheet 25x/sec
            // (ghost/overlap). Read on demand for diagnostics and
            // try-next previews, always current at tap time.
            subPositionProvider = {
                // Service clock, never the frozen proxy position
                // (trial: proxy 2:07 vs player 3:01 in the sheet).
                if (PlaybackClock.fresh()) PlaybackClock.nowMs()
                else position },
            extSubFitWarning = extSubFitWarning,
            durationMs = duration,
            liveLine = activeSubText,
            onClearExternal = { off ->
                clearExternalSubtitle(
                    player?.currentMediaItem?.mediaId, off)
            },
            onCancelAutoDownload = { autoSubJob?.cancel() },
            onSubtitleDownloaded = { uri, langLabel, keepOpen ->
                val cur = player?.currentMediaItem
                if (cur != null) {
                    loadExternalSubtitle(uri, "$langLabel · Downloaded",
                        cur.mediaId)
                    // Try-next keeps the sheet open: preview line +
                    // candidate name show there, one more tap cycles
                    // again if this one is still wrong.
                    if (!keepOpen) showTracks = false
                }
            },
            liveTranslate = liveTranslate,
            onToggleTranslate = {
                liveTranslate = !liveTranslate
                if (!liveTranslate) translatedLine = null
                overlayText = if (liveTranslate) "Translation on — saved for offline"
                    else "Live translation off"
            },
            dualOn = dualLines.isNotEmpty(),
            onDual = { showTracks = false; dualLauncher.launch(arrayOf("*/*")) },
            onDualOff = {
                dualLines = emptyList(); dualActiveText = ""
                player?.currentMediaItem?.mediaId?.let {
                    SubtitleMemory.rememberDual(ctx, it, null) }
                overlayText = "Dual subtitles off" },
            onClose = { showTracks = false }
        )
    }
}

/** One equal bottom-toolbar cell: same width/height/icon/label
 *  metrics for every tool (the old mixed TextButton/IconButton row
 *  crowded, clipped the moon and underlined speed). */
@Composable
private fun PlayerToolCell(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String, tint: Color = Color.White,
    modifier: Modifier = Modifier, big: Boolean = false,
    onClick: () -> Unit) {
    Column(modifier.height(if (big) 74.dp else 56.dp)
        .clip(RoundedCornerShape(12.dp))
        .clickable { onClick() }
        .padding(horizontal = 2.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(if (big) 30.dp else 22.dp))
        Spacer(Modifier.height(3.dp))
        Text(label, color = tint, fontSize = if (big) 15.sp else 12.sp, lineHeight = if (big) 16.sp else 12.sp,
            maxLines = 1, softWrap = false,
            overflow = androidx.compose.ui.text.style
                .TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style
                .TextAlign.Center,
            modifier = Modifier.fillMaxWidth())
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerSheet(title: String, onClose: () -> Unit, tall: Boolean = false,
                content: @Composable ColumnScope.() -> Unit) {
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true)
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val screenH = config.screenHeightDp
    val landscape = config.orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val sheetScope = androidx.compose.runtime.rememberCoroutineScope()
    // Content fade-in (~140ms) as the sheet rises, so rows do
    // not pop in fully opaque mid-slide.
    var contentVisible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { contentVisible = true }
    val contentAlpha by animateFloatAsState(
        if (contentVisible) 1f else 0f, tween(140),
        label = "sheetContentFade")
    val scrollState = androidx.compose.foundation.rememberScrollState()
    // Content cap must leave room for the drag handle + sheet
    // window insets. The old fixed 0.97*screenH column PLUS the
    // handle exceeded the screen in landscape, so the scroll
    // viewport ran off the bottom: last rows were clipped and
    // unreachable, and the top rows slid under the handle
    // (overlap/ghost rows in the Captions trial).
    val maxContentH = when {
        landscape -> (screenH - 64).coerceAtLeast(200)
        tall -> (screenH * 0.90f).toInt()
        else -> (screenH * 0.85f).toInt()
    }
    ModalBottomSheet(onDismissRequest = onClose,
        containerColor = Card.copy(alpha = 1f),
        scrimColor = Color.Black.copy(alpha = 0.60f),
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = { BottomSheetDefaults.DragHandle(color = TextMuted) }) {
        Column(Modifier.fillMaxWidth()
            .alpha(contentAlpha)
            .heightIn(max = maxContentH.dp)
            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
            // Fully opaque sheet surface: transparent rows over
            // the moving video/animating sheet layer left
            // ghost/duplicated text while scrolling on weak GPUs.
            .background(Card.copy(alpha = 1f))
            .padding(horizontal = 16.dp)) {
            // Title + close stay pinned; only the body scrolls,
            // so they never overlap scrolled rows.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = TextMain, fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f))
                IconButton(onClick = {
                    // Animate out, then remove: instant removal left
                    // a ghost frame of the sheet over the video.
                    sheetScope.launch {
                        runCatching { sheetState.hide() }; onClose() }
                }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.Close, "Close", tint = TextMuted,
                        modifier = Modifier.size(20.dp))
                }
            }
            Spacer(Modifier.height(4.dp))
            // weight(fill=false): short sheets wrap their content,
            // tall sheets (Captions) scroll fully inside the cap.
            // Bottom padding is inside the scroll so the last row
            // clears the sheet edge; ModalBottomSheet already
            // applies navigation-bar insets (the old extra
            // navigationBarsPadding inside the scroll added dead,
            // clipped scroll space).
            Column(Modifier.fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(scrollState)
                .padding(bottom = 20.dp)) {
                content()
            }
        }
    }
}

@Composable
fun OptionRow(label: String, selected: Boolean, busy: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .clip(RoundedCornerShape(12.dp))
        .background(if (selected) Amber.copy(alpha = 0.16f)
            else Card.copy(alpha = 1f))
        .clickable { onClick() }
        .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(if (selected) Icons.Outlined.RadioButtonChecked
             else Icons.Outlined.RadioButtonUnchecked, null,
            tint = if (selected) Amber else TextMuted, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, color = if (selected) Amber else TextMain, fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1, softWrap = false,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        if (busy) SebLoading(size = 20.dp)
    }
}

/** Clean subtitle source label: never show hash filenames/paths. */
fun cleanSubtitleSource(label: String): String {
    // Whole-token match on the label HEAD only (code52): the old
    // substring search read "Arabic • Love.eng.srt" as English
    // ("eng" inside the filename, English checked first), so
    // diagnostics/auto-fallback thought Arabic was English and
    // swapped it for an English candidate — a literal flip.
    val head = label.substringBefore("•").substringBefore("·")
        .trim()
    val tokens = head.lowercase()
        .split(Regex("[^a-z]+")).filter { it.isNotBlank() }.toSet()
    val lang = SubtitleLanguages.firstOrNull {
        it.third.lowercase() in tokens || it.first in tokens ||
            it.second in tokens
    }?.third
    val auto = label.contains("auto", true)
    return when {
        lang != null && auto -> "$lang · Downloaded (auto)"
        lang != null -> "$lang · Downloaded"
        label.contains("embedded", true) -> "Embedded subtitle"
        else -> "Downloaded subtitle"
    }
}

private fun languageName(code: String?): String? {
    if (code.isNullOrBlank() || code == "und") return null
    val name = java.util.Locale.forLanguageTag(code).getDisplayLanguage(java.util.Locale.ENGLISH)
    return name.takeIf { it.isNotBlank() && !it.equals(code, true) }
        ?.replaceFirstChar { it.uppercase() } ?: code.uppercase()
}

/** OpenSubtitles language id / ISO code / display name. */
val SubtitleLanguages = listOf(
    Triple("eng", "en", "English"), Triple("ara", "ar", "Arabic"),
    Triple("fre", "fr", "French"), Triple("ger", "de", "German"),
    Triple("spa", "es", "Spanish"), Triple("ita", "it", "Italian"),
    Triple("por", "pt", "Portuguese"), Triple("pob", "pt-BR", "Portuguese (Brazil)"),
    Triple("rus", "ru", "Russian"), Triple("tur", "tr", "Turkish"),
    Triple("per", "fa", "Persian"), Triple("urd", "ur", "Urdu"),
    Triple("hin", "hi", "Hindi"), Triple("chi", "zh", "Chinese"),
    Triple("jpn", "ja", "Japanese"), Triple("kor", "ko", "Korean"),
    Triple("dut", "nl", "Dutch"), Triple("pol", "pl", "Polish"),
    Triple("swe", "sv", "Swedish"), Triple("dan", "da", "Danish"),
    Triple("nor", "no", "Norwegian"), Triple("fin", "fi", "Finnish"),
    Triple("cze", "cs", "Czech"), Triple("gre", "el", "Greek"),
    Triple("heb", "he", "Hebrew"), Triple("ind", "id", "Indonesian"),
    Triple("tha", "th", "Thai"), Triple("vie", "vi", "Vietnamese"),
    Triple("ukr", "uk", "Ukrainian"), Triple("rum", "ro", "Romanian"),
    Triple("hun", "hu", "Hungarian"), Triple("bul", "bg", "Bulgarian"),
    Triple("hrv", "hr", "Croatian"), Triple("srp", "sr", "Serbian"),
    Triple("slo", "sk", "Slovak"), Triple("slv", "sl", "Slovenian"),
    Triple("lav", "lv", "Latvian"), Triple("lit", "lt", "Lithuanian"),
    Triple("est", "et", "Estonian"), Triple("cat", "ca", "Catalan"),
    Triple("alb", "sq", "Albanian"), Triple("bos", "bs", "Bosnian"),
    Triple("mac", "mk", "Macedonian"), Triple("may", "ms", "Malay"),
    Triple("ben", "bn", "Bengali"), Triple("tam", "ta", "Tamil"),
    Triple("tel", "te", "Telugu"), Triple("mal", "ml", "Malayalam"),
    Triple("kan", "kn", "Kannada"), Triple("mar", "mr", "Marathi"),
    Triple("geo", "ka", "Georgian"), Triple("arm", "hy", "Armenian"),
    Triple("aze", "az", "Azerbaijani"), Triple("kaz", "kk", "Kazakh"),
    Triple("mon", "mn", "Mongolian"), Triple("pus", "ps", "Pashto"),
    Triple("kur", "ku", "Kurdish"), Triple("swa", "sw", "Swahili")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TracksDialog(player: MediaController?, subDelayMs: Long = 0L,
                 hasExternalSub: Boolean = false,
                 mediaId: String? = null, titleHint: String? = null,
                 capSize: Float = 18f, capBgAlpha: Float = 0.5f,
                 capColor: Int = 0xFFFFFFFF.toInt(),
                 onCapStyle: (Float, Float, Int, Boolean) -> Unit =
                     { _, _, _, _ -> },
                 onDelayChange: (Long) -> Unit = {},
                 extSubLabel: String? = null,
                 extCues: List<SubtitleEngine.Cue> = emptyList(),
                 extSubFileName: String? = null,
                 extSubScale: Double = 1.0,
                 extSubRelease: String? = null,
                 extSubFps: Double = 0.0,
                 videoFps: Double = 0.0,
                 subPositionProvider: () -> Long = { 0L },
                 extSubFitWarning: String? = null,
                 durationMs: Long = 0L,
                 /** The line the player is drawing right now, as
                  *  published by the render loop. The sheet is the
                  *  ONLY place a line is visible while it is open
                  *  (the player overlay hides behind it), so it
                  *  shows this string - never a second lookup and
                  *  never a fixed placeholder (v2.8.6). */
                 liveLine: String = "",
                 onClearExternal: (Boolean) -> Unit = {},
                 onSubtitleDownloaded: (Uri, String, Boolean) -> Unit =
                     { _, _, _ -> },
                 /** Cancel any subtitle download the player itself
                  *  started (auto-download / auto-fallback) so a
                  *  tap in this sheet never waits behind it. */
                 onCancelAutoDownload: () -> Unit = {},
                 liveTranslate: Boolean = false,
                 onToggleTranslate: () -> Unit = {},
                 dualOn: Boolean = false,
                 onDual: () -> Unit = {},
                 onDualOff: () -> Unit = {},
                 onClose: () -> Unit) {
    val p = player
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // All state hoisted before the sheet so hook order never depends
    // on player readiness.
    var query by remember(mediaId) { mutableStateOf("") }
    var busyLang by remember(mediaId) { mutableStateOf<String?>(null) }
    var busyAction by remember(mediaId) { mutableStateOf<String?>(null) }
    // Which request owns the "Downloading…" row. A cancelled job
    // used to clear busyLang in its finally AFTER the next job had
    // set it, so the row could go blank mid-download, or a dead
    // job's state could stick (v2.8.6).
    var busyGen by remember(mediaId) { mutableIntStateOf(0) }
    var subJob by remember(mediaId) { mutableStateOf<Job?>(null) }
    var status by remember(mediaId) { mutableStateOf<String?>(null) }
    // "Other subtitles" picker: ranked alternatives for one language.
    var alternatives by remember(mediaId) {
        mutableStateOf<List<SubtitleResult>>(emptyList()) }
    var alternativesLang by remember(mediaId) {
        mutableStateOf<Pair<String, String>?>(null) } // code3 to label
    var capPos by remember { mutableFloatStateOf(Settings.subtitlePos) }
    // Hoisted: this was remembered inside the sheet content
    // after the player-null early return, so hook order depended
    // on player readiness (slot mismatch = ghost/duplicated rows
    // when the player arrived while the sheet was open).
    var showDiagDetails by remember { mutableStateOf(false) }
    // Downloaded state comes from the ONE authoritative map
    // (SubtitleMemory.downloaded: per-language slots, with a
    // one-time migration of the old sheet index/disk files).
    // The sheet used to keep a parallel by-language index +
    // disk scan that auto-apply could not see, so a language
    // shown here as "Downloaded" could vanish on reopen and
    // English/default took over. Read synchronously so the
    // first frame already knows Arabic is downloaded — a tap
    // during an async load used to re-download it.
    fun downloadedByCode3(): Map<String, java.io.File> {
        val id = mediaId ?: return emptyMap()
        val out = mutableMapOf<String, java.io.File>()
        SubtitleMemory.downloaded(ctx, id).forEach { (iso, file) ->
            SubtitleLanguages.firstOrNull {
                SubtitleMemory.normalizeLang(it.second) == iso ||
                    it.first.equals(iso, true) }?.first
                ?.let { code3 -> out[code3] = file }
        }
        return out
    }
    var downloaded by remember(mediaId) {
        mutableStateOf(downloadedByCode3()) }
    fun rememberDownloaded(code3: String, file: java.io.File) {
        // Local row state only; persistence is SubtitleMemory's
        // per-language slot (written by applyDownloaded).
        downloaded = downloaded + (code3 to file)
    }
    // Embedded text tracks mapped to language codes.
    data class Emb(val group: androidx.media3.common.Tracks.Group,
                   val index: Int, val label: String, val selected: Boolean,
                   val code3: String = "", val ordinal: Int = 0,
                   val kind: String = "Full")
    val embedded = mutableMapOf<String, Emb>()
    val embeddedAll = mutableListOf<Emb>()
    p?.currentTracks?.groups?.filter { it.type == C.TRACK_TYPE_TEXT }
        ?.forEach { group ->
            for (i in 0 until group.length) {
                val format = group.getTrackFormat(i)
                val code = (format.language ?: "").lowercase()
                val key = SubtitleLanguages.firstOrNull {
                    it.second.equals(code, true) || it.first.equals(code, true) ||
                        code.startsWith(it.second + "-")
                }?.first ?: code.ifBlank { "und" }
                val kind = when {
                    format.selectionFlags and
                        androidx.media3.common.C.SELECTION_FLAG_FORCED != 0 ->
                        "Forced"
                    format.roleFlags and
                        androidx.media3.common.C.ROLE_FLAG_CAPTION != 0 ||
                        (format.label?.contains("SDH", true) == true) ||
                        (format.label?.contains("hearing", true) == true) ->
                        "SDH"
                    else -> "Full" }
                val emb = Emb(group, i,
                    format.label?.takeIf { it.isNotBlank() } ?: kind,
                    group.isTrackSelected(i) && extSubLabel == null,
                    key, embeddedAll.count { it.code3 == key }, kind)
                embeddedAll += emb
                if (key !in embedded) embedded[key] = emb
            }
        }
    val extLang = extSubLabel?.let {
        cleanSubtitleSource(it).substringBefore(" ·") }
    // ONE current-subtitle state: header, off-row and language
    // rows all derive from this, never separate conditions.
    val currentCode3 = extLang?.let { lang ->
        SubtitleLanguages.firstOrNull {
            it.third.equals(lang, true) }?.first }
        ?: embedded.entries.firstOrNull { it.value.selected }?.key
    val currentLabel = when {
        extSubLabel != null -> cleanSubtitleSource(extSubLabel)
        else -> embedded.entries.firstOrNull { it.value.selected }?.let {
            (SubtitleLanguages.firstOrNull { l -> l.first == it.key }
                ?.third ?: "Embedded") + " · Embedded"
        } ?: "Subtitles off"
    }
    // Validate a subtitle file against this film before trusting
    // it: parse + fit (signs-only / wrong-cut files parse fine yet
    // show nothing). Returns plain-language verdict.
    suspend fun validateFile(file: java.io.File,
                             code3: String): Pair<Boolean, String> {
        val cues = withContext(Dispatchers.IO) {
            runCatching { SubtitleEngine.parse(
                SubtitleDownloader.decodeSubtitleText(
                    file.readBytes())) }.getOrDefault(emptyList()) }
        // A file already on disk must pass the SAME language gate
        // as a fresh download (v2.8.6): the Arabic slot can still
        // hold an English file from before the gate existed, and
        // fitting the film is not evidence of the language.
        SubtitleEngine.languageRejection(cues, code3)?.let {
            return false to it
        }
        val dur = p?.duration?.takeIf { it > 0 } ?: durationMs
        val choice = mediaId?.let {
            SubtitleChoice.forFile(ctx, it, file.absolutePath) }
        val subFps = choice?.subFps?.takeIf { it > 0 }
            ?: SubtitleDownloader.fpsHint(file.name)
        val fitted = SubtitleEngine.cueFit(
            cues, dur, subFps, videoFps).scaledCues
        val v = SubtitleEngine.validate(fitted, dur)
        return v.ok to v.reason
    }

    /** Preview line at the current position from a subtitle file
     *  (fps-scaled), so try-next/repair show what will be read. */
    suspend fun previewLine(file: java.io.File): String {
        val cues = withContext(Dispatchers.IO) {
            runCatching { SubtitleEngine.parse(
                SubtitleDownloader.decodeSubtitleText(
                    file.readBytes())) }.getOrDefault(emptyList()) }
        val dur = p?.duration?.takeIf { it > 0 } ?: durationMs
        val choice = mediaId?.let {
            SubtitleChoice.forFile(ctx, it, file.absolutePath) }
        val fitted = SubtitleEngine.cueFit(cues, dur,
            choice?.subFps ?: 0.0, videoFps).scaledCues
        return SubtitleEngine.previewAt(fitted, subPositionProvider())
    }

    fun applyDownloaded(code3: String, label: String,
                        file: java.io.File,
                        keepOpen: Boolean = false) {
        val id = mediaId ?: return
        val iso = SubtitleLanguages.firstOrNull {
            it.first == code3 }?.second
        val previousLang = SubtitleMemory.selected(ctx, id)
            ?.language ?: SubtitleMemory.language(ctx, id)
        // Explicit per-file pick: this tap is the ONLY thing
        // that writes the selection, and it is what every later
        // re-apply honours — Arabic stays Arabic.
        if (iso != null) SubtitleMemory.rememberSelected(ctx, id,
            SubtitleMemory.Selection(
                SubtitleMemory.SelectionKind.DOWNLOADED, iso))
        else SubtitleMemory.setOff(ctx, id, false)
        // This language's own delay (dedupe path used to keep the
        // previous language's offset applied to this one).
        SubDelay.activateLanguage(ctx, id, iso, previousLang)
        SubtitleMemory.remember(ctx, id, file, iso)
        // Promote this file's recorded choice to latest so
        // diagnostics/try-next describe the showing candidate.
        SubtitleChoice.forFile(ctx, id, file.absolutePath)?.let {
            SubtitleChoice.remember(ctx, id, it) }
        rememberDownloaded(code3, file)
        status = "$label subtitles ready ✓"
        onSubtitleDownloaded(Uri.fromFile(file), label, keepOpen)
    }

    /**
     * Repair / language pick: download the top ranked candidates
     * and keep the one whose actual cues fit this film best
     * (duration span, fps, density), not the first that parses.
     * [only] downloads one specific alternative from the picker.
     * The saved slot is only overwritten by a validated winner —
     * clearing it first (old Repair) lost the current subtitle
     * whenever the repair download failed offline.
     */
    fun downloadBest(code3: String, label: String,
                     force: Boolean = false,
                     only: SubtitleResult? = null) {
        val id = mediaId ?: run { status = "Player not ready yet."; return }
        // This tap owns the download now: cancel the auto-download
        // that would otherwise hold the app-wide mutex for up to
        // five candidates while this row sits on "Downloading…".
        onCancelAutoDownload()
        subJob?.cancel()
        val gen = ++busyGen
        busyLang = code3; busyAction = if (force) "repair" else "download"
        subJob = scope.launch {
            try {
                if (!force && only == null) {
                    // Dedupe only when the saved file still fits
                    // this film (fps-scaled); a bad slot falls
                    // through to a fresh ranked download.
                    // Authoritative slot, not just row state: a
                    // downloaded Arabic file must never be
                    // re-downloaded because the sheet map was stale.
                    val saved = (downloaded[code3]
                        ?: SubtitleMemory.getForLanguage(
                            ctx, id, SubtitleLanguages.firstOrNull {
                                it.first == code3 }?.second))
                        ?.takeIf { it.isFile && it.length() > 0 }
                    if (saved != null) {
                        val (ok, why) = validateFile(saved, code3)
                        if (ok) { applyDownloaded(code3, label, saved)
                            return@launch }
                        status = "Saved $label subtitle doesn't fit " +
                            "this film — downloading a better one…"
                    }
                }
                val dur = p?.duration?.takeIf { it > 0 } ?: durationMs
                status = "Searching $label subtitles…"
                // Ranking is sync-first (exact hash, right film,
                // release + duration + fps fit); downloads only
                // break ties. Never re-sort by downloads (Love).
                val found = if (only != null) listOf(only)
                    else SubtitleDownloader.search(
                        ctx, id, titleHint, code3, dur, videoFps)
                if (found.isEmpty()) {
                    status = "No $label subtitle found. " +
                        "Check your connection and try Repair."
                } else {
                    status = "Downloading $label subtitle…"
                    val dl = SubtitleDownloader.downloadBestFit(
                        ctx, found, id, dur, videoFps,
                        maxTry = if (only != null) 1 else 6)
                    // Per-file pick only (SubtitleMemory in
                    // applyDownloaded): never rewrite the global
                    // English default from one film's Arabic pick.
                    // The language is enforced INSIDE the download
                    // (SubtitleEngine.qualityRejection ->
                    // languageRejection) before the file is written
                    // or remembered, so nothing is re-checked here.
                    // The old check ran after downloadBestFit had
                    // already remembered the file, so "That file is
                    // not Arabic. Nothing changed." was a lie: the
                    // English file stayed in the Arabic slot and the
                    // next Arabic tap applied it (v2.8.6).
                    val preview = previewLine(dl.file)
                    applyDownloaded(code3, label, dl.file)
                    status = "$label subtitles fixed ✓ " +
                        "(${dl.result.releaseName})" +
                        if (preview.isNotBlank())
                            " • “$preview”" else ""
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                status = (e.message
                    ?: "Subtitle search failed. Try again.") +
                    " Your current subtitle was kept."
            } finally {
                if (gen == busyGen) { busyLang = null; busyAction = null }
            }
        }
    }

    /**
     * One-tap "Wrong subtitles? Try next": cycle the ranked
     * candidates after the one currently showing, download and
     * apply the next that fits, and show its name + the preview
     * line at the current position. The sheet stays open so one
     * more tap cycles again. The choice is remembered per file +
     * language (SubtitleChoice), so reopening keeps this pick
     * and the next tap continues from it. Offline/failure keeps
     * the current subtitle and says so plainly.
     */
    fun tryNextSubtitle(code3: String, label: String) {
        val id = mediaId ?: run { status = "Player not ready yet."; return }
        onCancelAutoDownload()
        subJob?.cancel()
        val gen = ++busyGen
        busyLang = code3; busyAction = "next"
        subJob = scope.launch {
            try {
                val dur = p?.duration?.takeIf { it > 0 } ?: durationMs
                status = "Searching $label subtitles…"
                val ranked = SubtitleDownloader.search(
                    ctx, id, titleHint, code3, dur, videoFps)
                if (ranked.isEmpty()) {
                    status = "No $label subtitle found. " +
                        "Your current subtitle was kept."
                    return@launch
                }
                val iso = SubtitleLanguages.firstOrNull {
                    it.first == code3 }?.second
                val current = SubtitleChoice.get(ctx, id, iso)
                val order = SubtitleDownloader.tryNextOrder(
                    ranked, current?.candidateId,
                    current?.releaseName ?: extSubRelease ?: "",
                    dur, videoFps)
                var lastReason = ""
                var applied = false
                for (cand in order.take(6)) {
                    val rank = ranked.indexOf(cand) + 1
                    status = "Trying $label subtitle $rank of " +
                        "${ranked.size}…"
                    val file = try {
                        SubtitleDownloader.download(
                            ctx, cand, id, dur, videoFps)
                    } catch (e: Exception) {
                        lastReason = e.message ?: ""; continue
                    }
                    // Per-file pick only; global default untouched.
                    val preview = previewLine(file)
                    applyDownloaded(code3, label, file,
                        keepOpen = true)
                    status = "Trying $rank of ${ranked.size}: " +
                        cand.releaseName +
                        if (preview.isNotBlank())
                            " • now: “$preview”" else
                            " • no line at this point"
                    applied = true
                    break
                }
                if (!applied) status =
                    "No other $label subtitle fit this film. " +
                        lastReason.ifBlank { "" } +
                        " Your current subtitle was kept."
            } catch (e: Exception) {
                status = (e.message
                    ?: "Could not search. Check your connection.") +
                    " Your current subtitle was kept."
            } finally {
                if (gen == busyGen) { busyLang = null; busyAction = null }
            }
        }
    }

    /** Load ranked alternatives for the picker (no download yet). */
    fun loadAlternatives(code3: String, label: String) {
        val id = mediaId ?: run { status = "Player not ready yet."; return }
        onCancelAutoDownload()
        subJob?.cancel()
        val gen = ++busyGen
        busyLang = code3; status = "Searching other $label subtitles…"
        subJob = scope.launch {
            try {
                val dur = p?.duration?.takeIf { it > 0 } ?: durationMs
                val found = SubtitleDownloader.search(
                    ctx, id, titleHint, code3, dur, videoFps)
                alternatives = found.take(12)
                alternativesLang = code3 to label
                status = if (found.isEmpty())
                    "No other $label subtitles found."
                    else "Tap one to swap — best match first."
            } catch (e: Exception) {
                status = e.message
                    ?: "Could not search. Check your connection."
            } finally { if (gen == busyGen) busyLang = null }
        }
    }

    PlayerSheet("Captions & audio", onClose, tall = true) {
        if (p == null) { Text("Player not ready", color = TextMuted); return@PlayerSheet }
        // Order (v2.6.7): current subtitle, timing, style and
        // layout/position/Smart FIRST — the things adjusted while
        // watching — then the searchable language list, then audio.
        // Nothing important is buried under 50 languages.
        Text("Now showing", fontWeight = FontWeight.SemiBold,
            color = Amber, fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(Amber.copy(alpha = 0.12f))
            .border(1.dp, GoldBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.ClosedCaption, null, tint = Amber,
                modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text(currentLabel, color = TextMain, fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f))
            if (extSubLabel != null || embedded.values.any { it.selected })
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                    onClearExternal(true)
                    p.trackSelectionParameters =
                        p.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                            .build()
                    onClose()
                }) { Text("Turn off", color = Amber, fontSize = 13.sp) }
        }
        // Diagnostics + Repair: a selected-but-silent subtitle is
        // visible and fixable here, not a mystery. Target the
        // showing language, else the explicit pick, else the
        // saved preference — Repair/Try-next must never default
        // to English over a chosen Arabic subtitle just because
        // the showing label did not parse.
        val diagIso = SubtitleMemory.fallbackLang(
            mediaId?.let { SubtitleMemory.selected(ctx, it) },
            SubtitleLanguages.firstOrNull {
                it.third.equals(extLang, true) }?.second,
            Settings.prefSubLang)
        val diagCode3 = SubtitleMemory.code3For(
            Settings.prefSubLang, diagIso)
        val diagLabel = SubtitleLanguages.firstOrNull {
            it.first == diagCode3 }?.third
            ?: languageName(diagIso) ?: "English"
        Spacer(Modifier.height(8.dp))
        // Next-line time when no cue is active: "no line at this
        // moment" alone read as broken ("1514 lines, no line
        // showing"); naming when the next line lands (or that
        // none remain) makes a gap vs a wrong file obvious.
        val sheetPos = subPositionProvider()
        val nextCue = if (extCues.isEmpty()) null else
            SubtitleEngine.nextCue(extCues, sheetPos, subDelayMs)
        Text(if (extCues.isEmpty())
                "No subtitle lines loaded yet."
            else "${extCues.size} subtitle lines loaded" +
                when {
                    SubtitleEngine.activeText(extCues,
                            sheetPos, subDelayMs)
                            .isNotBlank() -> " · line showing ✓"
                    nextCue != null -> {
                        val gapMs = nextCue.startMs -
                            (sheetPos - subDelayMs)
                        if (gapMs in 0L..2_000L)
                            " · next line in " +
                                "%.1fs".format(gapMs / 1000.0)
                        else " · no line at this moment" +
                            " · next line at " +
                            SubtitleEngine.formatClock(
                                nextCue.startMs + subDelayMs)
                    }
                    else -> " · no lines after this point"
                },
            color = TextMuted, fontSize = 12.sp, maxLines = 2)
        TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { showDiagDetails = !showDiagDetails },
            contentPadding = PaddingValues(horizontal = 4.dp,
                vertical = 0.dp)) {
            Text(if (showDiagDetails) "Hide details" else "Details",
                color = Amber, fontSize = 12.sp)
        }
        if (showDiagDetails) Text(
            SubtitleEngine.diagnostics(extSubFileName, extCues,
                subPositionProvider(), subDelayMs, durationMs,
                extSubScale, extSubRelease, extSubFps, videoFps),
            color = TextMuted, fontSize = 12.sp, maxLines = 4)
        // No decoder/TextureView technical lines here (code53):
        // they belong in diagnostics / Health Check (and the
        // opt-in stats overlay), not the Captions sheet. The
        // subtitle diagnostics above (language/file/cues/now/
        // next) stay.
        // Mismatch warning: prefer the load-time verdict; fall
        // back to judging the showing cues here (duration may
        // only have become known after load). Span mismatches
        // warn too — they used to be suppressed on the theory
        // diagnostics() mentions them, but that text hides
        // behind the Details toggle, so the wrong-cut file
        // looked fine. Try-next button is directly below.
        val sheetFitWarning = extSubFitWarning
            ?: if (extCues.isNotEmpty() && durationMs > 0) {
                // extCues are already native-timing at load.
                val fit = remember(extCues, durationMs) {
                    SubtitleEngine.validate(extCues, durationMs) }
                if (!fit.ok && (durationMs >= 20 * 60_000L ||
                        fit.overlapping == 0))
                    "This subtitle doesn't match this film: " +
                        fit.reason + ". Tap \u201cTry next\u201d below."
                else null
            } else null
        if (extCues.isNotEmpty() && sheetFitWarning != null) Text(
            "⚠ " + sheetFitWarning,
            color = Color(0xFFFF8A80), fontSize = 12.sp, maxLines = 3)
        Spacer(Modifier.height(6.dp))
        // One tap when the lines don't match the dialogue: cycle
        // to the next ranked candidate (sheet stays open with a
        // preview). Repair re-picks the best-fitting candidate;
        // Other lists them all.
        Button(onClick = { tryNextSubtitle(diagCode3, diagLabel) },
            enabled = busyLang == null,
            colors = ButtonDefaults.buttonColors(
                containerColor = Amber, contentColor = Color.Black),
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth()) {
            Text(if (busyAction == "next") "Trying next…"
                else "Wrong subtitles? Try next",
                fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                    downloadBest(diagCode3, diagLabel, force = true) },
                enabled = busyLang == null,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.heightIn(min = 48.dp).weight(1f)) {
                Text(if (busyAction == "repair") "Repairing…"
                    else "Repair $diagLabel subtitles",
                    color = Amber, maxLines = 1)
            }
            OutlinedButton(onClick = {
                    loadAlternatives(diagCode3, diagLabel) },
                enabled = busyLang == null,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.heightIn(min = 48.dp).weight(1f)) {
                Text("Other $diagLabel subtitles",
                    color = Amber, maxLines = 1)
            }
        }
        if (alternatives.isNotEmpty() &&
            alternativesLang?.first == diagCode3) {
            Spacer(Modifier.height(6.dp))
            Text("Other $diagLabel subtitles — best match first",
                color = TextMuted, fontSize = 12.sp)
            alternatives.forEach { cand ->
                key(cand.id + cand.downloadLink) {
                    Row(Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = busyLang == null) {
                            downloadBest(diagCode3, diagLabel,
                                force = true, only = cand)
                        }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(cand.releaseName, color = TextMain,
                                fontSize = 13.sp, maxLines = 2)
                            Text(buildString {
                                val fps = SubtitleDownloader
                                    .effectiveFps(cand)
                                if (fps > 0) append(
                                    SubtitleEngine.trimFps(fps))
                                    .append(" fps • ")
                                if (cand.movieTimeMs > 0) append(
                                    SubtitleEngine.formatClock(
                                        cand.movieTimeMs))
                                    .append(" • ")
                                if (cand.hearingImpaired)
                                    append("hearing-impaired • ")
                                append("%,d downloads"
                                    .format(cand.downloads))
                                if (cand.exactSync) append(
                                    " • exact match for this file")
                            }, color = TextMuted, fontSize = 12.sp)
                        }
                        Text("Use", color = Amber, fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        status?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, color = Amber, fontSize = 13.sp, maxLines = 3)
        }
        Spacer(Modifier.height(14.dp))
        if (extSubLabel == null) {
            // Embedded cues follow file timing; offering an offset
            // that cannot apply was an audit FAIL.
            Text("Subtitle timing offset applies to downloaded / " +
                "external subtitles. Embedded tracks follow the " +
                "file timing.", color = TextMuted, fontSize = 12.sp)
            Spacer(Modifier.height(14.dp))
        }
        if (extSubLabel != null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Subtitle timing", fontWeight = FontWeight.SemiBold,
                    color = Amber, fontSize = 14.sp)
                Text(when {
                    subDelayMs == 0L -> "In sync • saved for this file"
                    subDelayMs > 0 -> "Subtitles later • saved for this file"
                    else -> "Subtitles earlier • saved for this file"
                }, color = TextMuted, fontSize = 12.sp)
            }
            if (subDelayMs != 0L) TextButton(
                onClick = { onDelayChange(-subDelayMs) }) {
                SebLabel("Reset", color = Amber, fontSize = 13.sp) }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))
            .background(Bg).border(1.dp, GoldBorder, RoundedCornerShape(999.dp))
            .padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(-500L to "−.5", -100L to "−.1", -50L to "−.05").forEach { (d, label) ->
                Box(Modifier.size(48.dp).clip(CircleShape)
                    .background(Card).border(1.dp, GoldBorder, CircleShape)
                    .clickable { onDelayChange(d) },
                    contentAlignment = Alignment.Center) {
                    SebLabel(label, color = Amber, fontSize = 13.sp)
                }
            }
            SebLabel(if (subDelayMs == 0L) "0.00s"
                else "%+.2fs".format(subDelayMs / 1000.0),
                color = TextMain, fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.widthIn(min = 68.dp))
            listOf(50L to "+.05", 100L to "+.1", 500L to "+.5").forEach { (d, label) ->
                Box(Modifier.size(48.dp).clip(CircleShape)
                    .background(Card).border(1.dp, GoldBorder, CircleShape)
                    .clickable { onDelayChange(d) },
                    contentAlignment = Alignment.Center) {
                    SebLabel(label, color = Amber, fontSize = 13.sp)
                }
            }
        }
        }
        Spacer(Modifier.height(14.dp))
        Text("Caption style", fontWeight = FontWeight.SemiBold,
            color = Amber, fontSize = 14.sp)
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(92.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(Color(0xFF2A3444), Color(0xFF14100A), Color.Black)))
            .border(1.dp, GoldBorder, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.padding(bottom = (SubtitlePosMath.bottomFraction(capPos) * 92).dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(Settings.subtitleBgColorArgb)
                    .copy(alpha = capBgAlpha))
                .padding(horizontal = 8.dp, vertical = 2.dp)) {
                // The live line, in the user's own caption style:
                // this box was a fixed "Caption preview" sample,
                // so the sheet could never show what was actually
                // on screen (the "preview is empty" report). Same
                // string the player draws, one source, no lookup.
                CaptionPreviewText(
                    liveLine.ifBlank { "Caption preview" },
                    capSize, capColor)
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Size", color = TextMain, fontSize = 14.sp, modifier = Modifier.width(78.dp))
            SebSlider(value = capSize, valueRange = 12f..32f,
                onValueChange = { onCapStyle(it, capBgAlpha, capColor, false) },
                onValueChangeFinished = { onCapStyle(capSize, capBgAlpha, capColor, true) },
                modifier = Modifier.weight(1f))
            Text("${capSize.toInt()}sp", color = TextMuted, fontSize = 13.sp)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Background", color = TextMain, fontSize = 14.sp, modifier = Modifier.width(78.dp))
            SebSlider(value = capBgAlpha, valueRange = 0f..1f,
                onValueChange = { onCapStyle(capSize, it, capColor, false) },
                onValueChangeFinished = { onCapStyle(capSize, capBgAlpha, capColor, true) },
                modifier = Modifier.weight(1f))
            Text("${(capBgAlpha * 100).toInt()}%", color = TextMuted, fontSize = 13.sp)
        }
        Text("Layout", color = TextMain, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Cinema pos 0 = very bottom (SubtitlePosMath min inset).
            listOf("Classic" to 0.04f, "Cinema" to 0.0f,
                "Raised" to 0.20f, "Top" to 0.92f).forEach { (name, pos) ->
                val sel = Settings.subtitleLayout == name
                Column(Modifier.weight(1f).height(58.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (sel) Amber.copy(alpha = 0.22f) else Bg)
                    .border(if (sel) 2.dp else 1.dp,
                        if (sel) Amber else GoldBorder, RoundedCornerShape(12.dp))
                    .clickable {
                        Settings.subtitleLayout = name
                        Settings.subtitleSmart = false
                        Settings.subtitlePos = pos; capPos = pos
                        Settings.save()
                    }.padding(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom) {
                    Box(Modifier.fillMaxWidth(0.7f).height(5.dp)
                        .clip(RoundedCornerShape(3.dp)).background(Amber))
                    Spacer(Modifier.height((pos * 22).dp + 3.dp))
                    SebLabel(name, color = if (sel) Amber else TextMain,
                        fontSize = 12.sp)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Smart placement", color = TextMain, fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold)
                Text("Moves between lines to the calmest zone (letterbox, controls). On-device.",
                    color = TextMuted, fontSize = 12.sp)
            }
            Switch(checked = Settings.subtitleSmart, onCheckedChange = {
                Settings.subtitleSmart = it
                if (it) Settings.subtitleLayout = "Smart"
                Settings.save()
            }, colors = SwitchDefaults.colors(
                checkedThumbColor = Color.Black, checkedTrackColor = Amber))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Position", color = TextMain, fontSize = 14.sp, modifier = Modifier.width(78.dp))
            SebSlider(value = capPos, valueRange = 0f..1f,
                onValueChange = { capPos = it; Settings.subtitlePos = it
                    Settings.subtitleLayout = "Custom"
                    Settings.subtitleSmart = false },
                onValueChangeFinished = { Settings.save() },
                modifier = Modifier.weight(1f))
            Text("${(capPos * 100).toInt()}%", color = TextMuted,
                fontSize = 13.sp, modifier = Modifier.width(42.dp))
        }
        Text("Tip: drag the subtitle itself in the player to place it exactly. " +
            "More style (font, bold, outline, colors) is in Settings → Subtitles.",
            color = TextMuted, fontSize = 12.sp)
        Spacer(Modifier.height(10.dp))
        SebChipFlow {
            FilterChip(selected = liveTranslate, onClick = onToggleTranslate,
                modifier = Modifier.heightIn(min = 48.dp).heightIn(min = 48.dp),
                label = { SebChipLabel("Translate → Arabic") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Amber, selectedLabelColor = Color.Black,
                    labelColor = TextMain))
            FilterChip(selected = dualOn,
                onClick = { if (dualOn) onDualOff() else onDual() },
                modifier = Modifier.heightIn(min = 48.dp).heightIn(min = 48.dp),
                label = { SebChipLabel(
                    if (dualOn) "Dual subtitles on — tap to turn off"
                    else "Dual subtitles") },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Amber, selectedLabelColor = Color.Black,
                    labelColor = TextMain))
        }
        Spacer(Modifier.height(14.dp))
        HorizontalDivider(color = TextMuted.copy(alpha = 0.25f))
        Spacer(Modifier.height(12.dp))
        // --- Searchable language list: English pinned first (the
        // default), Arabic second, then A-Z. Downloaded state is
        // per language and persists (see index above). ---
        Text("Subtitle language", fontWeight = FontWeight.SemiBold,
            color = Amber, fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            placeholder = { Text("Search languages…", color = TextMuted,
                maxLines = 1, softWrap = false) },
            leadingIcon = { Icon(Icons.Outlined.Search, null, tint = TextMuted) },
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Amber, unfocusedBorderColor = GoldBorder,
                focusedTextColor = TextMain, unfocusedTextColor = TextMain,
                focusedContainerColor = Bg, unfocusedContainerColor = Bg),
            modifier = Modifier.fillMaxWidth())
        val pinned = listOf("eng", "ara")
        val ordered = SubtitleLanguages.sortedWith(compareBy(
            { if (it.first in pinned) pinned.indexOf(it.first) else 2 },
            { it.third }))
        val filtered = ordered.filter {
            query.isBlank() || it.third.contains(query, true) ||
                it.first.contains(query, true) || it.second.contains(query, true)
        }
        // No nested scroll: the tall sheet scrolls as one surface.
        // Pinned + first matches show; search narrows the rest.
        Column(Modifier.fillMaxWidth()) {
            OptionRow("Subtitles off",
                selected = currentCode3 == null) {
                onClearExternal(true)
                p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                onClose()
            }
            filtered.take(12).forEach { (code3, _, label) ->
                key(code3) {
                    val emb = embedded[code3]
                    val isDownloaded = downloaded.containsKey(code3)
                    val isCurrent = currentCode3 == code3
                    val suffix = when {
                        busyLang == code3 -> "  •  Downloading…"
                        isCurrent && extSubLabel != null ->
                            "  •  Downloaded ✓"
                        emb != null && isDownloaded ->
                            "  •  Embedded + Downloaded ✓"
                        emb != null -> "  •  Embedded"
                        isDownloaded -> "  •  Downloaded ✓"
                        else -> "  •  Download"
                    }
                    OptionRow(label + suffix, selected = isCurrent,
                        busy = busyLang == code3) {
                        // ONE tap decision (SubtitleMemory.tapAction):
                        // a downloaded language applies its local
                        // file and persists the pick — instantly,
                        // offline, no search/re-download, and even
                        // when it is already showing. The old code
                        // closed the sheet and recorded nothing for
                        // the current language, so an Arabic choice
                        // made here was lost and English/default
                        // won on reopen; and it routed downloaded
                        // taps through downloadBest, whose fit
                        // check could re-download instead of
                        // applying the file already on disk.
                        when (SubtitleMemory.tapAction(
                            hasDownloaded = isDownloaded,
                            hasEmbedded = emb != null,
                            isCurrentExternal =
                                label == extLang &&
                                    extSubLabel != null)) {
                            SubtitleMemory.TapAction
                                .APPLY_DOWNLOADED -> {
                                val file = downloaded[code3]
                                    ?: mediaId?.let { id ->
                                        SubtitleMemory
                                            .getForLanguage(ctx, id,
                                                SubtitleLanguages
                                                    .firstOrNull {
                                                        it.first == code3 }
                                                    ?.second) }
                                if (file == null) {
                                    downloadBest(code3, label)
                                } else scope.launch {
                                    // Instant when the file is good;
                                    // the gate runs on the apply path
                                    // too, so a wrong-language file
                                    // left in this slot by an older
                                    // build is replaced instead of
                                    // re-applied (v2.8.6).
                                    val (ok, why) = validateFile(
                                        file, code3)
                                    if (ok) {
                                        applyDownloaded(
                                            code3, label, file)
                                    } else {
                                        status = "Saved $label subtitle " +
                                            "rejected ($why) — " +
                                            "downloading another…"
                                        downloadBest(code3, label)
                                    }
                                }
                            }
                            SubtitleMemory.TapAction
                                .KEEP_CURRENT -> onClose()
                            SubtitleMemory.TapAction
                                .APPLY_EMBEDDED -> {
                                if (emb == null) {
                                    downloadBest(code3, label)
                                } else {
                                    onClearExternal(false)
                                    // Explicit embedded pick,
                                    // persisted per file: without
                                    // this the English-first
                                    // override flipped embedded
                                    // Arabic back on reopen /
                                    // repair / transition.
                                    mediaId?.let { id ->
                                        SubtitleMemory
                                            .rememberSelected(
                                                ctx, id,
                                                SubtitleMemory.Selection(
                                                    SubtitleMemory
                                                        .SelectionKind
                                                        .EMBEDDED,
                                                    SubtitleLanguages
                                                        .firstOrNull {
                                                            it.first ==
                                                                code3 }
                                                        ?.second
                                                        ?: code3)) }
                                    p.trackSelectionParameters =
                                        p.trackSelectionParameters
                                            .buildUpon()
                                            .setOverrideForType(
                                                TrackSelectionOverride(
                                                    emb.group
                                                        .mediaTrackGroup,
                                                    emb.index))
                                            .setTrackTypeDisabled(
                                                C.TRACK_TYPE_TEXT,
                                                false).build()
                                    onClose()
                                }
                            }
                            SubtitleMemory.TapAction.DOWNLOAD ->
                                downloadBest(code3, label)
                        }
                    }
                }
            }
            if (filtered.isEmpty()) Text("No language matches.",
                color = TextMuted, fontSize = 13.sp,
                modifier = Modifier.padding(12.dp))
            if (filtered.size > 12) Text(
                "Search to see ${filtered.size - 12} more languages",
                color = TextMuted, fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        }
        // --- Every embedded track, same-language included ---
        if (embeddedAll.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("Embedded tracks", fontWeight = FontWeight.SemiBold,
                color = Amber, fontSize = 14.sp)
            embeddedAll.forEach { emb ->
                val langLabel = SubtitleLanguages.firstOrNull {
                    it.first == emb.code3 }?.third ?: emb.code3
                key("emb-${emb.code3}-${emb.ordinal}-${emb.label}") {
                    OptionRow(
                        "$langLabel · ${emb.kind}" +
                            if (emb.label != emb.kind)
                                " · ${emb.label}" else "",
                        selected = emb.selected) {
                        onClearExternal(false)
                        mediaId?.let { id ->
                            SubtitleMemory.rememberSelected(ctx, id,
                                SubtitleMemory.Selection(
                                    SubtitleMemory.SelectionKind.EMBEDDED,
                                    SubtitleLanguages.firstOrNull {
                                        it.first == emb.code3 }?.second
                                        ?: emb.code3,
                                    trackOrdinal = emb.ordinal)) }
                        p.trackSelectionParameters =
                            p.trackSelectionParameters.buildUpon()
                                .setOverrideForType(TrackSelectionOverride(
                                    emb.group.mediaTrackGroup, emb.index))
                                .setTrackTypeDisabled(
                                    C.TRACK_TYPE_TEXT, false).build()
                        onClose()
                    }
                }
            }
        }
        // --- Audio tracks last (compact, only when present) ---
        val audioGroups = p.currentTracks.groups
            .filter { it.type == C.TRACK_TYPE_AUDIO }
        if (audioGroups.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = TextMuted.copy(alpha = 0.25f))
            Spacer(Modifier.height(10.dp))
            Text("Audio track", fontWeight = FontWeight.SemiBold,
                color = Amber, fontSize = 14.sp,
                modifier = Modifier.padding(bottom = 2.dp))
            audioGroups.forEachIndexed { gi, group ->
                for (i in 0 until group.length) {
                    val format = group.getTrackFormat(i)
                    val lang = languageName(format.language)
                    val base = format.label?.takeIf { it.isNotBlank() }
                        ?: lang ?: "Track ${i + 1}"
                    // Keyed rows: unkeyed rows in the scrolling
                    // sheet could ghost/duplicate (speed rows
                    // already keyed for the same reason).
                    key("audio-$gi-$i-$base") {
                    OptionRow(if (lang != null && !base.contains(lang, true))
                        "$base • $lang" else base,
                        selected = group.isTrackSelected(i)) {
                        p.trackSelectionParameters =
                            p.trackSelectionParameters.buildUpon()
                                .setOverrideForType(TrackSelectionOverride(
                                    group.mediaTrackGroup, i))
                                .setTrackTypeDisabled(
                                    C.TRACK_TYPE_AUDIO, false).build()
                        onClose()
                    }
                    }
                }
            }
        }
    }
}

@Composable
fun MenuRow(icon: androidx.compose.ui.graphics.vector.ImageVector,
            label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .clip(RoundedCornerShape(14.dp))
        .background(Card.copy(alpha = 1f))
        .clickable { onClick() }
        .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp))
            .background(Amber.copy(alpha = 0.13f)),
            contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Amber, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(label, color = TextMain, fontSize = 15.sp,
            modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Outlined.ArrowForward, null,
            tint = TextMuted.copy(alpha = 0.6f), modifier = Modifier.size(16.dp))
    }
}

/**
 * Skip-intro / next-episode policy (v2.6.9), pure and unit-tested.
 *
 * Skip intro is deliberately NOT detection: there is no audio or
 * video analysis. An episode shows "Skip intro" in its first
 * [SKIP_INTRO_WINDOW_MS]; tapping seeks +[SKIP_INTRO_JUMP_MS], or
 * to the per-show intro end the user taught by manually seeking
 * forward during the first 2 minutes of an episode (stored in
 * [IntroStore]). Next episode is resolved only from real files:
 * the queue first, then the already-scanned library index.
 */
const val SKIP_INTRO_WINDOW_MS = 90_000L
const val SKIP_INTRO_JUMP_MS = 85_000L
const val INTRO_LEARN_WINDOW_MS = 120_000L
const val NEXT_EPISODE_WINDOW_MS = 60_000L

/** One parsed series episode: show + season + episode number. */
data class EpisodeRef(val show: String, val season: Int, val episode: Int) {
    val label: String get() =
        "S%02dE%02d".format(season, episode)
    /** Comparable (season, episode) ordering key. */
    val order: Int get() = season * 1000 + episode
}

/** A library episode file, as the player needs it (no scan). */
data class LibraryEpisode(
    val uri: String, val ref: EpisodeRef, val title: String)

/**
 * Where "Next episode" goes: [queueIndex] >= 0 plays that queue
 * item; otherwise [uri] is a library file appended to the queue.
 */
data class NextEpisodeTarget(
    val queueIndex: Int = -1,
    val uri: String? = null,
    val title: String,
    val ref: EpisodeRef? = null
) {
    val label: String get() =
        if (ref != null) "${ref.label}  •  $title" else title
}

/** Show-name comparison key: case/punctuation-insensitive. */
fun normalizeShowName(show: String): String =
    show.lowercase().filter { it.isLetterOrDigit() }

/**
 * Parse SxxEyy (or 1x02) out of a title / filename / path. Returns
 * null when no episode marker exists — never guesses an episode
 * from a bare number. The show may be blank ("S01E02.mkv"); such a
 * ref still counts as an episode for skip-intro but cannot match
 * a next episode by show.
 */
fun episodeRefFromText(title: String, mediaId: String): EpisodeRef? {
    val fileName = mediaId.substringBefore('?').trimEnd('/')
        .substringAfterLast('/').let {
            runCatching { java.net.URLDecoder.decode(it, "UTF-8") }
                .getOrDefault(it)
        }
    val parsed = parseEpisode(fileName, mediaId)
        ?: parseEpisode(title, mediaId)
        ?: return null
    val show = parsed.first.trim()
        .takeUnless { it.equals("Unknown Show", true) } ?: ""
    return EpisodeRef(show, parsed.second, parsed.third)
}

/**
 * Resolve the next episode after [current]. Queue first: the
 * earliest later queue item that is the same show with a greater
 * (season, episode) — a different show sitting next in a mixed
 * queue is never labelled the next episode. Then the library:
 * the smallest greater episode of the same show that exists as a
 * file. When [current] could not be parsed but the library kind
 * says this is an episode, the immediate queue item is used (the
 * series page queues episodes in order). Null = no next episode
 * file exists; the pill simply does not show.
 */
fun resolveNextEpisode(
    current: EpisodeRef?,
    currentIndex: Int,
    currentUri: String,
    queueRefs: List<EpisodeRef?>,
    queueTitles: List<String>,
    queueKindIsEpisode: Boolean,
    library: List<LibraryEpisode>
): NextEpisodeTarget? {
    if (current != null && normalizeShowName(current.show).isNotBlank()) {
        val showKey = normalizeShowName(current.show)
        val inQueue = queueRefs.withIndex()
            .filter { (i, ref) ->
                i != currentIndex && ref != null &&
                    normalizeShowName(ref.show) == showKey &&
                    ref.order > current.order
            }
            .minByOrNull { it.value!!.order }
        if (inQueue != null) {
            val ref = inQueue.value!!
            return NextEpisodeTarget(
                queueIndex = inQueue.index,
                title = queueTitles.getOrNull(inQueue.index)
                    ?.takeIf { it.isNotBlank() } ?: ref.show,
                ref = ref)
        }
        val inLibrary = library
            .filter {
                it.uri != currentUri &&
                    normalizeShowName(it.ref.show) == showKey &&
                    it.ref.order > current.order
            }
            .minByOrNull { it.ref.order }
        if (inLibrary != null) {
            return NextEpisodeTarget(
                uri = inLibrary.uri,
                title = inLibrary.title.takeIf { it.isNotBlank() }
                    ?: inLibrary.ref.show,
                ref = inLibrary.ref)
        }
        return null
    }
    if (queueKindIsEpisode && currentIndex + 1 in queueTitles.indices) {
        return NextEpisodeTarget(
            queueIndex = currentIndex + 1,
            title = queueTitles[currentIndex + 1]
                .takeIf { it.isNotBlank() } ?: "Next episode")
    }
    return null
}

/**
 * Where "Skip intro" seeks, or null to hide it. A remembered
 * per-show intro end wins while the playhead is before it;
 * otherwise episodes get the fixed +85s jump in the first 90s.
 * Long-form only, and never so close to the end that the jump
 * would land in the credits.
 */
fun skipIntroTargetMs(
    positionMs: Long,
    durationMs: Long,
    isEpisode: Boolean,
    rememberedEndMs: Long
): Long? {
    if (durationMs <= 180_000) return null
    if (rememberedEndMs in 5_000..300_000 &&
        positionMs < rememberedEndMs - 2_000 &&
        (isEpisode || positionMs <= SKIP_INTRO_WINDOW_MS)) {
        return rememberedEndMs
    }
    if (!isEpisode) return null
    if (positionMs !in 0..SKIP_INTRO_WINDOW_MS) return null
    val target = positionMs + SKIP_INTRO_JUMP_MS
    return if (target < durationMs - 30_000) target else null
}

/**
 * A manual forward seek teaches the show's intro end only when it
 * starts in the first 2 minutes, jumps at least 20s (a +10s tap
 * is not skipping an intro), and lands within the first 5 minutes
 * (landing at 10:00 is skipping content, not an intro).
 */
fun shouldRememberIntroEnd(
    fromMs: Long, toMs: Long, isEpisode: Boolean
): Boolean =
    isEpisode &&
        fromMs in 0..INTRO_LEARN_WINDOW_MS &&
        toMs - fromMs >= 20_000 &&
        toMs <= 300_000

/** Stable per-show key: parsed series title, episode/year stripped. */
fun showKeyFor(mediaId: String, title: String): String {
    val parsed = SubtitleDownloader.parse(mediaId, title).title
    val base = parsed.ifBlank { title }.lowercase().trim()
    return base.ifBlank { mediaId }
}

/**
 * Per-show intro end (Skip intro), on-device only, keyed by show
 * title. User-taught: a manual forward seek in the first 2 minutes
 * of an episode stores its landing point here, and later episodes
 * of the same show seek to it. No intro detection is involved.
 */
object IntroStore {
    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("sebplayer_intro", Context.MODE_PRIVATE)
    private fun k(key: String, suffix: String) =
        SecureStore.sha256Hex(key) + suffix

    fun get(ctx: Context, key: String): Pair<Long, Long>? {
        val p = prefs(ctx)
        val start = p.getLong(k(key, "_start"), -1L)
        val end = p.getLong(k(key, "_end"), -1L)
        return if (start >= 0 || end >= 0) start to end else null
    }
    fun setStart(ctx: Context, key: String, ms: Long) {
        prefs(ctx).edit().putLong(k(key, "_start"), ms).apply()
    }
    fun setEnd(ctx: Context, key: String, ms: Long) {
        prefs(ctx).edit().putLong(k(key, "_end"), ms)
            .remove(k(key, "_learn")).apply()
    }
    fun clear(ctx: Context, key: String) {
        prefs(ctx).edit().remove(k(key, "_start")).remove(k(key, "_end"))
            .remove(k(key, "_learn")).apply()
    }
}

/**
 * Volume boost + equalizer, attached to the ExoPlayer's real audio
 * session id (PlaybackService reports it via the seb.audio_session /
 * seb.decoder_fallback custom commands). Some phones reject effects;
 * [apply] then returns false and the sheet says so instead of faking it.
 */
class AudioFx {
    private var enhancer: LoudnessEnhancer? = null
    private var equalizer: Equalizer? = null
    private var sessionId: Int = 0

    /**
     * Attach to the player's real audio [session] (from the service).
     * Session 0 (global mix) is never used: when no real session is
     * obtainable this returns false and the UI says so honestly.
     * A new session (decoder switch) recreates the effects.
     */
    fun apply(preset: String, boostMb: Int, session: Int): Boolean {
        if (session <= 0) return false
        return try {
            if (session != sessionId) {
                runCatching { enhancer?.release() }
                runCatching { equalizer?.release() }
                enhancer = null; equalizer = null
                sessionId = session
            }
            if (boostMb > 0) {
                val e = enhancer ?: LoudnessEnhancer(session).also { enhancer = it }
                e.setTargetGain(boostMb.coerceIn(0, 1000))
                e.enabled = true
            } else enhancer?.enabled = false
            if (preset != "Flat") {
                val eq = equalizer ?: Equalizer(0, session).also { equalizer = it }
                val range = eq.bandLevelRange // [min, max] millibels
                for (band in 0 until eq.numberOfBands.toInt()) {
                    val hz = eq.getCenterFreq(band.toShort()) / 1000
                    val frac = when (preset) {
                        "Bass" -> when {
                            hz <= 250 -> 0.8f; hz <= 1000 -> 0.3f
                            hz >= 6000 -> -0.2f; else -> 0f }
                        "Vocal" -> when {
                            hz in 300..3400 -> 0.6f; hz < 150 -> -0.3f
                            hz > 8000 -> -0.1f; else -> 0f }
                        "Treble" -> when {
                            hz >= 4000 -> 0.8f; hz >= 1000 -> 0.3f
                            hz <= 250 -> -0.2f; else -> 0f }
                        // Night: cut rumble, lift dialogue band.
                        "Night" -> when {
                            hz <= 250 -> -0.7f
                            hz in 300..3400 -> 0.5f
                            hz >= 8000 -> -0.3f; else -> 0f }
                        else -> 0f
                    }
                    val level = (frac * range[1]).toInt()
                        .coerceIn(range[0].toInt(), range[1].toInt())
                    eq.setBandLevel(band.toShort(), level.toShort())
                }
                eq.enabled = true
            } else equalizer?.enabled = false
            true
        } catch (e: Exception) {
            false
        }
    }

    fun release() {
        runCatching { enhancer?.release() }
        runCatching { equalizer?.release() }
        enhancer = null; equalizer = null; sessionId = 0
    }
}


object BookmarkStore {
    private fun prefs(ctx: android.content.Context) =
        ctx.getSharedPreferences("seb_bookmarks", android.content.Context.MODE_PRIVATE)
    private fun key(id: String) = SecureStore.sha256Hex(id)
    fun list(ctx: android.content.Context, id: String): List<Long> =
        (prefs(ctx).getString(key(id), "") ?: "").split(',')
            .mapNotNull { it.toLongOrNull() }.sorted()
    fun add(ctx: android.content.Context, id: String, ms: Long) {
        val list = (list(ctx, id) + ms).distinct().sorted()
        prefs(ctx).edit().putString(key(id), list.joinToString(",")).apply() }
    fun remove(ctx: android.content.Context, id: String, ms: Long) {
        prefs(ctx).edit().putString(key(id),
            list(ctx, id).filter { it != ms }.joinToString(",")).apply() }
}

/** PiP play/pause RemoteAction target. */
class PipReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(ctx: android.content.Context,
                           intent: android.content.Intent?) {
        val c = PlayerActivity.activeController ?: return
        if (c.isPlaying) c.pause() else c.play()
    }
}

enum class CenterMarkState { Loading, Play, Pause, Download }

/**
 * Centre control mark (v2.7.1): one mark, three states, morphing
 * between them. Loading = the S stroke drawing itself
 * TOP-to-BOTTOM in a loop (matching SebLoading); Play = filled
 * triangle; Pause = twin bars. State changes animate a morph
 * progress: the outgoing shape shrinks/fades while the incoming
 * shape grows in with a slight overshoot, so loading -> pause
 * (playback starts) and play <-> pause read as one object
 * transforming, never a hard icon swap. Draw-phase only: no
 * recomposition per frame.
 */
@Composable
fun SebCenterMark(state: CenterMarkState,
                  size: androidx.compose.ui.unit.Dp) {
    val morph = remember { Animatable(1f) }
    var shown by remember { mutableStateOf(state) }
    var previous by remember { mutableStateOf(state) }
    LaunchedEffect(state) {
        if (state != shown) {
            previous = shown
            shown = state
            morph.snapTo(0f)
            morph.animateTo(1f, tween(
                if (Settings.animationsOn) 260 else 0,
                easing = FastOutSlowInEasing))
            // Only clear the ghost if no newer state arrived
            // mid-morph (fast play/pause taps left a stale S).
            if (shown == state) previous = shown
        } else if (previous != shown) {
            previous = shown
        }
    }
    // Loading loop head: 0 -> 1+segment, segment = 0.42 of path.
    val loop = remember { Animatable(0f) }
    LaunchedEffect(shown) {
        if (shown == CenterMarkState.Loading &&
                Settings.animationsOn) {
            while (true) {
                loop.snapTo(0f)
                loop.animateTo(1.42f, tween(1250,
                    easing = LinearEasing))
            }
        }
    }
    Canvas(Modifier.size(size)) {
        val m = morph.value.coerceIn(0f, 1f)
        // Overshoot on the incoming shape.
        val inScale = 0.72f + 0.34f * m - 0.06f * m * m
        if (m < 1f && previous != shown) {
            // Outgoing shape leaves fast (squared fade): a slow
            // crossfade read as an S ghost behind Play.
            val out = (1f - m) * (1f - m)
            drawCenterShape(previous, loop.value,
                alpha = out * 0.55f, scale = 1f - 0.38f * m)
        }
        drawCenterShape(shown, loop.value,
            alpha = if (previous == shown) 1f else m,
            scale = if (previous == shown) 1f else inScale)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope
    .drawCenterShape(state: CenterMarkState, loopHead: Float,
                     alpha: Float, scale: Float) {
    if (alpha <= 0.01f) return
    val w = size.width; val h = size.height
    val cx = w / 2f; val cy = h / 2f
    val gold = Amber.copy(alpha = alpha)
    when (state) {
        CenterMarkState.Play -> {
            val tw = w * 0.52f * scale; val th = h * 0.62f * scale
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(cx - tw * 0.38f, cy - th / 2f)
                lineTo(cx + tw * 0.62f, cy)
                lineTo(cx - tw * 0.38f, cy + th / 2f)
                close()
            }
            drawPath(path, gold)
        }
        CenterMarkState.Pause -> {
            val barW = w * 0.17f * scale; val barH = h * 0.58f * scale
            val gap = w * 0.13f * scale
            val r = androidx.compose.ui.geometry.CornerRadius(
                barW * 0.35f, barW * 0.35f)
            drawRoundRect(gold,
                topLeft = androidx.compose.ui.geometry.Offset(
                    cx - gap - barW, cy - barH / 2f),
                size = androidx.compose.ui.geometry.Size(barW, barH),
                cornerRadius = r)
            drawRoundRect(gold,
                topLeft = androidx.compose.ui.geometry.Offset(
                    cx + gap, cy - barH / 2f),
                size = androidx.compose.ui.geometry.Size(barW, barH),
                cornerRadius = r)
        }
        CenterMarkState.Download -> {
            val sw = w * 0.10f * scale
            val top = h * 0.26f; val bot = h * 0.62f
            val arrow = androidx.compose.ui.graphics.Path().apply {
                moveTo(cx, top)
                lineTo(cx, bot)
                moveTo(cx - w * 0.14f * scale, bot - h * 0.12f * scale)
                lineTo(cx, bot)
                lineTo(cx + w * 0.14f * scale, bot - h * 0.12f * scale)
            }
            val strokeStyle = androidx.compose.ui.graphics.drawscope
                .Stroke(width = sw,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    join = androidx.compose.ui.graphics.StrokeJoin.Round)
            drawPath(arrow, gold, style = strokeStyle)
            val tray = androidx.compose.ui.graphics.Path().apply {
                moveTo(cx - w * 0.24f * scale, h * 0.70f)
                lineTo(cx - w * 0.24f * scale, h * 0.80f)
                lineTo(cx + w * 0.24f * scale, h * 0.80f)
                lineTo(cx + w * 0.24f * scale, h * 0.70f)
            }
            drawPath(tray, gold, style = strokeStyle)
        }
        CenterMarkState.Loading -> {
            // S path, top terminal first: the stroke draws
            // TOP-to-BOTTOM, segment head chasing its tail.
            val padX = w * 0.22f; val padY = h * 0.08f
            val iw = w - 2f * padX; val ih = h - 2f * padY
            fun x(f: Float) = padX + f * iw
            fun y(f: Float) = padY + f * ih
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(x(0.78f), y(0.10f))
                cubicTo(x(0.55f), y(0.0f), x(0.14f), y(0.08f),
                    x(0.14f), y(0.30f))
                cubicTo(x(0.14f), y(0.47f), x(0.36f), y(0.50f),
                    x(0.50f), y(0.50f))
                cubicTo(x(0.64f), y(0.50f), x(0.86f), y(0.53f),
                    x(0.86f), y(0.70f))
                cubicTo(x(0.86f), y(0.92f), x(0.45f), y(1.0f),
                    x(0.22f), y(0.90f))
            }
            val stroke = androidx.compose.ui.graphics.drawscope.Stroke(
                width = w * 0.11f * scale,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
                join = androidx.compose.ui.graphics.StrokeJoin.Round)
            drawPath(path, Amber.copy(alpha = 0.16f * alpha),
                style = stroke)
            val measure = androidx.compose.ui.graphics.PathMeasure()
                .apply { setPath(path, false) }
            val seg = 0.42f
            val head = if (Settings.animationsOn) loopHead else 0.62f
            val tail = head - seg
            val length = measure.length
            val segment = androidx.compose.ui.graphics.Path()
            val from = tail.coerceIn(0f, 1f) * length
            val to = head.coerceIn(0f, 1f) * length
            if (to > from) {
                measure.getSegment(from, to, segment, true)
                drawPath(segment, gold, style = stroke)
            }
        }
    }
}

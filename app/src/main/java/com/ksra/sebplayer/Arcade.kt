package com.ksra.sebplayer

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.random.Random

/** SeB Arcade: twelve light offline games, each truly
 *  full-screen on its own routed page (never an overlay over
 *  Home — taps can never fall through to a film, and every
 *  directional swipe is consumed by the game itself, edges
 *  included). High scores/streak local only, per profile,
 *  code-drawn art only (size-neutral), particle counts adapt
 *  to Perf.tier so weak phones stay smooth. */
object ArcadeScores {
    // v-next lineup: Gold Rush + Beat Tap (the two thinnest
    // one-note tap games) retired for Reel Merge + Moon Stack,
    // plus Owl Breakout + Lantern Sort added — twelve games.
    // Retired keys drop out of totals/stats on purpose: their
    // scores belonged to different games.
    private val GAME_KEYS = listOf("runner", "memory", "merge", "snake", "catch",
        "puzzle", "quiz", "stack", "glide", "bookworm", "breakout", "sort")
    /** Single source for every "N games" label app-wide. */
    val gameCount: Int get() = GAME_KEYS.size
    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("seb_arcade", Context.MODE_PRIVATE)
    // Per-profile high scores/streak (local profiles, no account).
    private fun key(game: String) = Profile.activeId + ":" + game

    fun best(ctx: Context, game: String): Int {
        val p = prefs(ctx)
        if (!p.contains(key(game))) {
            // Pre-profile builds stored scores under the bare game
            // key. Migrate that score into the active profile once
            // so BEST and the profile stats agree.
            val legacy = p.getInt(game, 0)
            if (legacy > 0) {
                // v2.7.1 (audit): delete the legacy key so a second
                // profile cannot migrate the same score again.
                p.edit().putInt(key(game), legacy).remove(game).apply()
            }
            return legacy
        }
        return p.getInt(key(game), 0)
    }

    fun total(ctx: Context): Int = GAME_KEYS.sumOf { best(ctx, it) }

    /** Practice rounds (tutorial / ? button) never touch best
     *  scores, streak or Bookworm progress — no score penalty,
     *  no farming either. Set by ArcadeScreen only. */
    var practiceMode: Boolean = false

    /** Most recently played game (Continue card), per profile. */
    fun lastGame(ctx: Context): String? =
        prefs(ctx).getString(key("last_game"), null)
            ?.takeIf { it in GAME_KEYS }

    fun submit(ctx: Context, game: String, score: Int): Boolean {
        if (practiceMode) return false
        prefs(ctx).edit().putString(key("last_game"), game).apply()
        notePlayed(ctx) // scoring always counts toward streak/days
        // Stats page counters (per profile): a finished round and
        // its points count even when it does not beat the best.
        val p = prefs(ctx)
        p.edit()
            .putInt(key("rounds_$game"), rounds(ctx, game) + 1)
            .putLong(key("points_$game"),
                points(ctx, game) + score.coerceAtLeast(0))
            .apply()
        if (score <= best(ctx, game)) return false
        prefs(ctx).edit().putInt(key(game), score).apply(); return true
    }

    // ---- Stats page data, all per profile. Rounds/points/time
    // only exist from v2.6.9 on; a legacy best with no counters
    // reads as at least 1 round / that many points (never a
    // fabricated time — 0 stays 0 and the UI shows a dash). ----
    fun rounds(ctx: Context, game: String): Int {
        val n = prefs(ctx).getInt(key("rounds_$game"), 0)
        return if (n == 0 && best(ctx, game) > 0) 1 else n
    }
    fun points(ctx: Context, game: String): Long {
        val n = prefs(ctx).getLong(key("points_$game"), 0L)
        return max(n, best(ctx, game).toLong())
    }
    fun timeMs(ctx: Context, game: String): Long =
        prefs(ctx).getLong(key("timems_$game"), 0L)
    fun addTime(ctx: Context, game: String, ms: Long) {
        if (ms <= 0) return
        prefs(ctx).edit()
            .putLong(key("timems_$game"), timeMs(ctx, game) + ms)
            .apply()
    }
    fun totalRounds(ctx: Context): Int = GAME_KEYS.sumOf { rounds(ctx, it) }
    fun totalPoints(ctx: Context): Long = GAME_KEYS.sumOf { points(ctx, it) }
    fun totalTimeMs(ctx: Context): Long = GAME_KEYS.sumOf { timeMs(ctx, it) }
    fun gamesTried(ctx: Context): Int =
        GAME_KEYS.count { rounds(ctx, it) > 0 || best(ctx, it) > 0 }

    // ---- background-music mute, persisted per profile ----
    fun musicMuted(ctx: Context): Boolean =
        prefs(ctx).getBoolean(key("music_muted"), false)
    fun setMusicMuted(ctx: Context, muted: Boolean) {
        prefs(ctx).edit().putBoolean(key("music_muted"), muted).apply()
    }

    /** Local calendar day (not UTC — evenings in Cairo count right). */
    private fun day(): Long {
        val now = System.currentTimeMillis()
        return (now + java.util.TimeZone.getDefault().getOffset(now)) / 86_400_000L
    }

    /** Repair pass: profiles that already have scores (e.g. legacy
     *  BEST total) but no streak record — because streak/days were
     *  never seeded for them — get streak=1, days=1, last=today
     *  instead of the impossible "BEST 32 · streak 0 · 0 days". */
    private fun seedIfNeeded(ctx: Context) {
        val p = prefs(ctx)
        if (p.contains(key("last_day"))) return
        if (GAME_KEYS.none { best(ctx, it) > 0 }) return
        p.edit().putLong(key("last_day"), day())
            .putInt(key("streak"), max(1, p.getInt(key("streak"), 0)))
            .putInt(key("plays"), max(1, p.getInt(key("plays"), 0)))
            .apply()
    }

    /** Call whenever a game is opened or started (idempotent per
     *  day): first play of a day advances days-played and either
     *  extends the streak (played yesterday) or restarts it at 1. */
    fun notePlayed(ctx: Context) {
        if (practiceMode) return
        seedIfNeeded(ctx)
        val p = prefs(ctx); val today = day()
        val last = p.getLong(key("last_day"), 0L)
        if (last == today) return
        if (last > today) { // clock moved backwards: keep the streak
            p.edit().putLong(key("last_day"), today).apply(); return
        }
        val streak = if (last == today - 1)
            p.getInt(key("streak"), 0) + 1 else 1
        p.edit().putLong(key("last_day"), today)
            .putInt(key("streak"), streak)
            .putInt(key("plays"), p.getInt(key("plays"), 0) + 1)
            .apply()
    }

    fun streak(ctx: Context): Int {
        seedIfNeeded(ctx)
        val p = prefs(ctx)
        val last = p.getLong(key("last_day"), 0L)
        return if (last >= day() - 1) p.getInt(key("streak"), 0) else 0
    }

    // ---- how-to tutorials: shown once per profile per game,
    // replayable any time from the ? button in each game. ----
    fun tutorialSeen(ctx: Context, game: String): Boolean =
        prefs(ctx).getBoolean(key("howto_$game"), false)
    fun markTutorialSeen(ctx: Context, game: String) {
        prefs(ctx).edit().putBoolean(key("howto_$game"), true).apply()
    }

    // ---- Bookworm level progression, per profile: highest
    // unlocked level + best stars (0..3) earned per level. ----
    fun wormUnlocked(ctx: Context): Int =
        prefs(ctx).getInt(key("worm_unlocked"), 1).coerceAtLeast(1)
    fun wormStars(ctx: Context, level: Int): Int =
        prefs(ctx).getInt(key("worm_stars_$level"), 0).coerceIn(0, 3)
    fun saveWormLevel(ctx: Context, level: Int, stars: Int) {
        if (practiceMode) return
        val p = prefs(ctx)
        p.edit()
            .putInt(key("worm_unlocked"),
                max(wormUnlocked(ctx), level + 1))
            .putInt(key("worm_stars_$level"),
                max(wormStars(ctx, level), stars.coerceIn(1, 3)))
            .apply()
    }

    /** Distinct days played (the "plays" key has always counted days). */
    fun plays(ctx: Context): Int {
        seedIfNeeded(ctx)
        return prefs(ctx).getInt(key("plays"), 0)
    }
}

internal data class GameInfo(val id: Int, val key: String,
    val title: String, val sub: String, val icon: ImageVector,
    /** Warm-neutral card/scene ground, top then bottom. Games
     *  differ by scene and icon, never by a rainbow hue: the old
     *  per-game violet/blue/navy grounds fought the app accent
     *  and Shehab's dark, warm identity. */
    val c1: Color, val c2: Color,
    /** Optical icon size inside the uniform 48dp chip: narrow
     *  glyphs (bolt, note) sit smaller, wide ones (runner,
     *  spellcheck) larger, so all twelve symbols carry the same
     *  visual weight. */
    val iconDp: Int) {
    /** The ONE accent, live: SebSpec.Accent is Settings.accent
     *  (amber #E8A458 by default), the same mechanism Music and
     *  Books read, so changing the app accent re-skins Games
     *  with everything else. A getter, never a frozen value. */
    val accent: Color get() = SebSpec.Accent
}

internal val GAMES = listOf(
    GameInfo(1, "runner", "SeB Runner", "Run & jump the owl over reels",
        Icons.Outlined.DirectionsRun, Color(0xFF241A0E), Color(0xFF120D07), 26),
    GameInfo(2, "memory", "Memory Match", "Match the media pairs",
        Icons.Outlined.GridView, Color(0xFF201812), Color(0xFF100C09), 24),
    GameInfo(3, "merge", "Reel Merge", "Swipe & merge tiles up to 2048",
        Icons.Outlined.CallMerge, Color(0xFF261D0E), Color(0xFF130E07), 24),
    GameInfo(4, "snake", "Book Snake", "Eat pages, don't bite yourself",
        Icons.Outlined.MenuBook, Color(0xFF1C1A10), Color(0xFF0E0D08), 25),
    GameInfo(5, "catch", "Reel Catch", "Catch reels & books, dodge bombs",
        Icons.Outlined.Movie, Color(0xFF221910), Color(0xFF110C08), 25),
    GameInfo(6, "puzzle", "Poster Puzzle", "Slide your own poster back together",
        Icons.Outlined.Extension, Color(0xFF241611), Color(0xFF120B08), 24),
    GameInfo(7, "quiz", "Cine Quiz", "Guess the film from the blurred poster",
        Icons.Outlined.Quiz, Color(0xFF1E1B12), Color(0xFF0F0D09), 24),
    GameInfo(8, "stack", "Moon Stack", "Drop each slab true, climb to the moon",
        Icons.Outlined.Layers, Color(0xFF211711), Color(0xFF100B08), 24),
    GameInfo(9, "glide", "Owl Glide", "Flap through the film-reel gates",
        Icons.Outlined.FlightTakeoff, Color(0xFF201A0F), Color(0xFF100D07), 25),
    GameInfo(10, "bookworm", "Bookworm", "Hunt hidden words in the letter grid",
        Icons.Outlined.Spellcheck, Color(0xFF1D1C10), Color(0xFF0E0D08), 26),
    GameInfo(11, "breakout", "Owl Breakout", "Bounce the moon-ball, smash the bricks",
        Icons.Outlined.SportsTennis, Color(0xFF25180F), Color(0xFF120C07), 24),
    GameInfo(12, "sort", "Lantern Sort", "Pour the colours, one lantern each",
        Icons.Outlined.Science, Color(0xFF1E1B11), Color(0xFF0F0D08), 24))

/**
 * Games style tokens (code140 redesign): the hub, stats, shared
 * chrome and every card read from here, and here reads from
 * SebSpec — the same token set Music/Books use. Accent is the
 * user's (amber by default), surfaces are the spec dark neutrals,
 * radii follow the app-wide shape setting, motion follows the
 * spec durations. No per-game hues, no cold navy/cyan-violet
 * grounds, no procedural-shape clutter: scenes stay, chrome calms.
 */
internal object GamesStyle {
    val accent: Color get() = SebSpec.Accent
    val onAccent: Color get() = SebSpec.OnAccent
    val accentSoft: Color get() = SebSpec.AccentSoft
    val accentLine: Color get() = SebSpec.AccentLine
    val accentActive: Color get() = SebSpec.AccentActive
    val cardTop: Color get() = SebSpec.CardHi
    val cardBottom: Color get() = SebSpec.CardLo
    val surface: Color get() = SebSpec.SurfaceLo
    val surfaceHi: Color get() = SebSpec.SurfaceHi
    val hairline: Color get() = SebSpec.Hairline
    val margin: Dp get() = SebSpec.Margin
    val radiusPanel: Dp get() = SebSpec.RadiusPanel
    val radiusAction: Dp get() = SebSpec.RadiusAction
    val radiusRow: Dp get() = SebSpec.RadiusRow
    val radiusThumb: Dp get() = SebSpec.RadiusThumb
}

/** Calm card surface: spec neutrals, accent hairline, panel radius. */
private fun Modifier.gamesCard(
    borderAlpha: Float = 0.35f
): Modifier = this
    .shadow(10.dp, RoundedCornerShape(GamesStyle.radiusPanel))
    .clip(RoundedCornerShape(GamesStyle.radiusPanel))
    .background(Brush.verticalGradient(listOf(
        GamesStyle.cardTop, GamesStyle.cardBottom)))
    .border(1.dp, GamesStyle.accent.copy(alpha = borderAlpha),
        RoundedCornerShape(GamesStyle.radiusPanel))

/** Floating glass for back/mute/help/HUD/hint over game art. */
private fun Modifier.gamesGlass(
    shape: androidx.compose.ui.graphics.Shape
): Modifier = this
    .shadow(10.dp, shape)
    .clip(shape)
    .background(Brush.verticalGradient(listOf(
        GamesStyle.surfaceHi.copy(alpha = 0.94f),
        GamesStyle.surface.copy(alpha = 0.94f))))
    .border(1.dp, GamesStyle.accentActive, shape)

// ---- background music: original synthesized loops ------------------
// Every game gets its own tiny loop, generated sample-by-sample
// into an AudioTrack at runtime — no audio files, nothing
// copyrighted, fully offline, ~zero APK size. Calm games get slow
// sine/triangle arpeggios with a soft pad; hype games get faster,
// denser plucks. Patterns below
// are scale degrees (-1 = rest); bass plays under the melody.

private data class LoopSpec(
    val stepMs: Int, val rootMidi: Int, val scale: IntArray,
    val melody: IntArray, val bass: IntArray,
    /** 0 sine, 1 triangle, 2 soft square. */ val wave: Int,
    val gain: Float, val pad: Boolean)

private val PENT_MAJ = intArrayOf(0, 2, 4, 7, 9)
private val PENT_MIN = intArrayOf(0, 3, 5, 7, 10)
private val DORIAN = intArrayOf(0, 2, 3, 5, 7, 9, 10)
private val MAJOR = intArrayOf(0, 2, 4, 5, 7, 9, 11)

private fun loopFor(gameId: Int): LoopSpec = when (gameId) {
    // SeB Runner — hype, bright pentatonic gallop
    1 -> LoopSpec(150, 57, PENT_MAJ,
        intArrayOf(0, -1, 2, 4, 5, -1, 4, 2, 0, -1, 2, 4, 7, 5, 4, 2),
        intArrayOf(0, -1, -1, -1, 3, -1, -1, -1, 0, -1, -1, -1, 4, -1, 3, -1),
        wave = 2, gain = 0.15f, pad = false)
    // Memory Match — calm, sparse music-box arpeggio + pad
    2 -> LoopSpec(430, 60, MAJOR,
        intArrayOf(0, -1, 2, -1, 4, -1, 2, -1, 5, -1, 4, -1, 2, -1, 1, -1),
        intArrayOf(0, -1, -1, -1, -1, -1, -1, -1, 3, -1, -1, -1, -1, -1, -1, -1),
        wave = 0, gain = 0.13f, pad = true)
    // Reel Merge — calm-mid, thoughtful dorian tile-planning
    3 -> LoopSpec(320, 57, DORIAN,
        intArrayOf(0, -1, 2, -1, 3, -1, 2, -1, 4, -1, 3, -1, 2, -1, 1, -1),
        intArrayOf(0, -1, -1, -1, -1, -1, 3, -1, 0, -1, -1, -1, 4, -1, -1, -1),
        wave = 1, gain = 0.12f, pad = true)
    // Book Snake — calm-mid, slinky dorian crawl
    4 -> LoopSpec(265, 55, DORIAN,
        intArrayOf(0, -1, 2, 3, -1, 2, 0, -1, -1, 0, 2, 4, 3, 2, -1, -1),
        intArrayOf(0, -1, -1, -1, -1, -1, 3, -1, 0, -1, -1, -1, 4, -1, -1, -1),
        wave = 1, gain = 0.13f, pad = false)
    // Reel Catch — hype, bouncy major-pentatonic
    5 -> LoopSpec(165, 59, PENT_MAJ,
        intArrayOf(4, -1, 2, 0, 2, -1, 4, 5, 4, -1, 2, 0, 2, 4, -1, -1),
        intArrayOf(0, -1, -1, 0, -1, -1, 3, -1, 0, -1, -1, 0, 4, -1, 3, -1),
        wave = 2, gain = 0.14f, pad = false)
    // Poster Puzzle — calmest, slow sine + pad
    6 -> LoopSpec(540, 57, MAJOR,
        intArrayOf(0, -1, -1, 2, -1, -1, 4, -1, -1, -1, 2, -1, 1, -1, -1, -1),
        intArrayOf(0, -1, -1, -1, -1, -1, -1, -1, 3, -1, -1, -1, -1, -1, -1, -1),
        wave = 0, gain = 0.12f, pad = true)
    // Cine Quiz — calm-mid, thoughtful dorian
    7 -> LoopSpec(305, 58, DORIAN,
        intArrayOf(0, -1, 3, -1, 2, -1, 0, -1, 4, -1, 3, 2, -1, 1, -1, -1),
        intArrayOf(0, -1, -1, -1, 3, -1, -1, -1, 0, -1, -1, -1, 4, -1, -1, -1),
        wave = 1, gain = 0.12f, pad = true)
    // Moon Stack — calm, slow rising arpeggio as she climbs
    8 -> LoopSpec(400, 55, PENT_MAJ,
        intArrayOf(0, -1, 2, -1, 4, -1, 5, -1, 4, -1, 2, -1, 1, -1, 0, -1),
        intArrayOf(0, -1, -1, -1, -1, -1, -1, -1, 3, -1, -1, -1, -1, -1, -1, -1),
        wave = 0, gain = 0.12f, pad = true)
    // Owl Glide — calm-mid, airy high pentatonic
    9 -> LoopSpec(345, 62, PENT_MAJ,
        intArrayOf(5, -1, 4, -1, 2, -1, 4, -1, 5, -1, 7, -1, 5, 4, 2, -1),
        intArrayOf(0, -1, -1, -1, -1, -1, -1, -1, 3, -1, -1, -1, -1, -1, -1, -1),
        wave = 0, gain = 0.12f, pad = true)
    // Bookworm — calm, bookish dorian triangle
    10 -> LoopSpec(385, 57, DORIAN,
        intArrayOf(0, 2, -1, 3, -1, 2, 0, -1, -1, 1, 2, -1, 0, -1, -1, -1),
        intArrayOf(0, -1, -1, -1, 3, -1, -1, -1, 0, -1, -1, -1, 4, -1, -1, -1),
        wave = 1, gain = 0.12f, pad = true)
    // Owl Breakout — hype, bouncy pentatonic brick-smashing
    11 -> LoopSpec(145, 60, PENT_MAJ,
        intArrayOf(0, 2, 4, -1, 5, 4, 2, -1, 0, 2, 4, 7, 5, 4, 2, -1),
        intArrayOf(0, -1, 0, -1, 3, -1, 3, -1, 0, -1, 0, -1, 4, -1, 3, -1),
        wave = 2, gain = 0.14f, pad = false)
    // Lantern Sort — calmest, glassy sine pours + pad
    else -> LoopSpec(470, 62, MAJOR,
        intArrayOf(4, -1, -1, 2, -1, -1, 0, -1, -1, 1, -1, -1, 2, -1, -1, -1),
        intArrayOf(0, -1, -1, -1, -1, -1, -1, -1, 3, -1, -1, -1, -1, -1, -1, -1),
        wave = 0, gain = 0.11f, pad = true)
}

/** One synthesized loop at a time. Streaming AudioTrack fed by a
 *  single low-priority thread; start/stop are cheap and safe to
 *  call repeatedly. Audio focus is owned by ArcadeScreen. */
private object ArcadeMusic {
    @Volatile var playingGame: Int = 0
        private set
    @Volatile private var ducked = false
    /** Per-loop stop flag: switching games can never resurrect
     *  the previous loop's thread. */
    private class Session { @Volatile var stop = false
        @Volatile var stopNow = false }
    private var session: Session? = null
    private var thread: Thread? = null
    private var track: android.media.AudioTrack? = null

    fun setDucked(d: Boolean) { ducked = d }

    @Synchronized
    fun start(gameId: Int) {
        if (playingGame == gameId && thread?.isAlive == true) return
        stopLocked(immediate = true)
        val spec = loopFor(gameId)
        val sr = 22050
        val minBuf = android.media.AudioTrack.getMinBufferSize(sr,
            android.media.AudioFormat.CHANNEL_OUT_MONO,
            android.media.AudioFormat.ENCODING_PCM_16BIT)
        val t = runCatching {
            android.media.AudioTrack.Builder()
                .setAudioAttributes(android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_GAME)
                    .setContentType(
                        android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build())
                .setAudioFormat(android.media.AudioFormat.Builder()
                    .setSampleRate(sr)
                    .setEncoding(
                        android.media.AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(
                        android.media.AudioFormat.CHANNEL_OUT_MONO)
                    .build())
                .setBufferSizeInBytes(max(minBuf, sr / 4))
                .setTransferMode(android.media.AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return
        track = t; ducked = false
        playingGame = gameId
        val sess = Session(); session = sess
        thread = Thread({ render(spec, sr, t, sess) }, "seb-arcade-music")
            .apply { isDaemon = true
                priority = Thread.MIN_PRIORITY + 1; start() }
    }

    /** Fade out (~150ms) unless [immediate] (focus loss / switch). */
    @Synchronized
    fun stop(immediate: Boolean = false) = stopLocked(immediate)

    private fun stopLocked(immediate: Boolean) {
        if (playingGame == 0 && thread == null) return
        playingGame = 0
        session?.stop = true
        if (immediate) {
            session?.stopNow = true
            runCatching { track?.pause(); track?.flush() }
        }
        session = null
        // The render thread releases its own track when it ends;
        // dropping our refs here never blocks the UI thread.
        thread = null; track = null
    }

    private fun freq(midi: Int): Double =
        440.0 * Math.pow(2.0, (midi - 69) / 12.0)
    private fun noteMidi(spec: LoopSpec, degree: Int, octave: Int): Int {
        val n = spec.scale.size
        return spec.rootMidi + octave * 12 +
            spec.scale[((degree % n) + n) % n] + 12 * (degree / n)
    }
    private fun wave(kind: Int, phase: Double): Double {
        val s = sin(phase)
        return when (kind) {
            1 -> 2.0 / PI * kotlin.math.asin(s.coerceIn(-1.0, 1.0))
            2 -> kotlin.math.tanh(1.6 * s) * 0.8
            else -> s
        }
    }

    private fun render(spec: LoopSpec, sr: Int,
        t: android.media.AudioTrack, sess: Session) {
        val stepSamples = sr * spec.stepMs / 1000
        val buf = ShortArray(stepSamples)
        var step = 0
        var gainNow = 0f
        var padPhase = DoubleArray(3)
        try {
            t.play()
            while (true) {
                val fading = sess.stop
                val target = when {
                    fading -> 0f
                    ducked -> spec.gain * 0.3f
                    else -> spec.gain
                }
                val mel = spec.melody[step % spec.melody.size]
                val bas = spec.bass[step % spec.bass.size]
                val melF = if (mel >= 0) freq(noteMidi(spec, mel, 1)) else 0.0
                val basF = if (bas >= 0) freq(noteMidi(spec, bas, 0)) else 0.0
                // Pad chord root drifts by bar (original progression).
                val barRoot = spec.rootMidi +
                    intArrayOf(0, -2, 3, -4)[(step / 16) % 4]
                val padF = doubleArrayOf(freq(barRoot), freq(barRoot + 7),
                    freq(barRoot + spec.scale[2]))
                for (i in 0 until stepSamples) {
                    val frac = i.toFloat() / stepSamples
                    // Smooth gain (fade in/out, duck) — no clicks.
                    gainNow += (target - gainNow) * 0.0006f
                    var v = 0.0
                    if (melF > 0) {
                        // Pluck: fast attack, exponential decay.
                        val env = min(1f, frac * 24f) *
                            kotlin.math.exp(-3.2f * frac)
                        v += wave(spec.wave,
                            2 * PI * melF * i / sr) * env * 0.85
                    }
                    if (basF > 0) {
                        val env = min(1f, frac * 16f) *
                            kotlin.math.exp(-1.7f * frac)
                        v += sin(2 * PI * basF * i / sr) * env * 0.9
                    }
                    if (spec.pad) {
                        var pad = 0.0
                        for (k in 0..2) {
                            padPhase[k] += 2 * PI * padF[k] / sr
                            pad += sin(padPhase[k])
                        }
                        v += pad / 3.0 * 0.42
                    }
                    val out = (v * gainNow).coerceIn(-0.9, 0.9)
                    buf[i] = (out * 32767).toInt().toShort()
                }
                // Non-blocking writes + stop polling: a paused /
                // superseded track can never wedge this thread.
                var off = 0
                while (off < buf.size) {
                    if (sess.stopNow) return
                    val wrote = t.write(buf, off, buf.size - off,
                        android.media.AudioTrack.WRITE_NON_BLOCKING)
                    if (wrote < 0) return
                    if (wrote == 0) Thread.sleep(12) else off += wrote
                }
                if (fading && gainNow < 0.002f) {
                    // Let the faded tail actually play out.
                    Thread.sleep(spec.stepMs.toLong()); return
                }
                step++
            }
        } catch (_: Exception) {
            // Audio device gone (route change etc.) — stay silent.
        } finally {
            runCatching { t.pause(); t.flush(); t.stop() }
            runCatching { t.release() }
        }
    }
}

/** Particle/star budget by device tier (0 = very weak). */
private fun particleBudget(weak: Int, normal: Int): Int =
    if (Perf.tier <= 0) weak else if (Perf.tier == 1) (weak + normal) / 2 else normal

/**
 * Consumes every directional swipe that starts anywhere on the
 * game — including at the screen edges — so a Snake swipe-right
 * can never leak to the app drawer / pager underneath. Moves are
 * consumed as soon as they pass a few px (well below the system
 * touch slop), while plain taps are left unconsumed so buttons
 * and cards layered above still receive their clicks; the tap /
 * down callbacks fire alongside for tap-to-jump style games.
 * Callbacks receive positions/deltas normalized to 0..1.
 * pointerInput(Unit): the lambdas close over snapshot-state
 * delegates, so they always read/write current values.
 */
private fun Modifier.consumeGameGestures(
    horizontalOnly: Boolean = false,
    onDown: ((Offset) -> Unit)? = null,
    onTap: ((Offset) -> Unit)? = null,
    onDrag: ((Offset) -> Unit)? = null
): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val down = awaitFirstDown(requireUnconsumed = false)
            onDown?.invoke(Offset(down.position.x / size.width,
                down.position.y / size.height))
            var prev = down.position
            var total = Offset.Zero
            var dragging = false
            var upPos = down.position
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id }
                    ?: break
                if (!change.pressed) { upPos = change.position; break }
                val delta = change.position - prev
                prev = change.position
                total += delta
                if (!dragging) {
                    dragging = if (horizontalOnly)
                        abs(total.x) > 10f && abs(total.x) > abs(total.y)
                    else total.getDistance() > 10f
                }
                if (dragging) {
                    change.consume()
                    onDrag?.invoke(Offset(delta.x / size.width,
                        delta.y / size.height))
                }
            }
            if (!dragging) onTap?.invoke(Offset(upPos.x / size.width,
                upPos.y / size.height))
        }
    }
}

/** The one consistent back button: floating slim glass/gold
 *  circle, top-left, safe-inset aware. Games keep their HUD
 *  clear of it (76dp start inset), so it never overlaps score. */
@Composable
private fun BoxScope.ArcadeBackButton(onClick: () -> Unit) {
    IconButton(onClick = onClick,
        modifier = Modifier.align(Alignment.TopStart)
            .statusBarsPadding().absolutePadding(left = 14.dp, top = 12.dp)
            .size(48.dp)
            .gamesGlass(CircleShape)) {
        Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back",
            tint = TextMain, modifier = Modifier.size(22.dp))
    }
}

/** Visible music mute, bottom-right in every game. Held =
 *  another playback owns the
 *  audio right now, so the loop is politely waiting. */
@Composable
private fun BoxScope.ArcadeMuteButton(muted: Boolean, held: Boolean,
    onToggle: () -> Unit) {
    IconButton(onClick = onToggle,
        modifier = Modifier.align(Alignment.BottomEnd)
            .navigationBarsPadding().absolutePadding(right = 14.dp, bottom = 14.dp)
            .size(48.dp)
            .gamesGlass(CircleShape)) {
        Icon(if (muted || held) Icons.Outlined.VolumeOff
            else Icons.Outlined.VolumeUp,
            if (muted) "Unmute music" else "Mute music",
            tint = if (muted || held) TextMuted else GamesStyle.accent,
            modifier = Modifier.size(22.dp))
    }
}

/** Elegant in-game HUD: title + detail left (clear of the back
 *  button), score in a floating glass/gold pill right. */
@Composable
private fun BoxScope.GameHud(title: String, detail: String, pill: String) {
    Row(Modifier.align(Alignment.TopStart).fillMaxWidth()
        .statusBarsPadding()
        .absolutePadding(left = 76.dp, right = 14.dp, top = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = TextMain, fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Text(detail, color = TextMuted, fontSize = 12.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        Box(Modifier.gamesGlass(RoundedCornerShape(50))
            .padding(horizontal = 15.dp, vertical = 8.dp)) {
            SebLabel(pill, color = GamesStyle.accent, fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun BoxScope.HintPill(text: String) {
    // Footer pill is width-capped with side clearance for the
    // help/mute buttons: long hints ellipsise inside instead of
    // overflowing both screen edges.
    Box(Modifier.align(Alignment.BottomCenter)
        .navigationBarsPadding()
        .padding(start = 72.dp, end = 72.dp, bottom = 16.dp)
        .widthIn(max = 420.dp)
        .gamesGlass(RoundedCornerShape(50))
        .padding(horizontal = 16.dp, vertical = 8.dp)) {
        // Longest real hint ("Tap to launch · drag to aim") wraps
        // to a second line on a 360dp screen, never clipped.
        SebLabel(text, color = TextMain, fontSize = 12.5.sp, maxLines = 2)
    }
}

/** Progressive difficulty, one shared language: every game is
 *  built from LEVELS that get harder as you climb (faster,
 *  tighter, more to juggle) — the HUD always names the level
 *  and this banner celebrates each step up, so the ramp is
 *  felt AND seen, never a silent speed creep. */
private fun stageFor(score: Int, perLevel: Int): Int =
    1 + score.coerceAtLeast(0) / perLevel

@Composable
private fun BoxScope.LevelBanner(level: Int, note: String) {
    var show by remember(level) { mutableStateOf(true) }
    LaunchedEffect(level) {
        show = true; delay(1500); show = false
    }
    AnimatedVisibility(show,
        modifier = Modifier.align(Alignment.TopCenter)
            .statusBarsPadding().padding(top = 84.dp),
        enter = fadeIn(tween(SebSpec.EnterMs,
                easing = SebSpec.EaseDecelerate)) +
            slideInVertically(tween(SebSpec.EnterMs,
                easing = SebSpec.EaseDecelerate)) { -it / 2 },
        exit = fadeOut(tween(SebSpec.MenuCloseMs))) {
        Box(Modifier.gamesGlass(RoundedCornerShape(50))
            .padding(horizontal = 20.dp, vertical = 9.dp)) {
            SebLabel("LEVEL $level · $note", color = GamesStyle.accent,
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun GameOverCard(title: String, sub: String,
    button: String = "Play again", onAgain: () -> Unit) {
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (Settings.animationsOn)
            enter.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 320f))
        else enter.snapTo(1f)
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.graphicsLayer {
                alpha = 0.88f + 0.12f * enter.value.coerceIn(0f, 1f)
                val s = 0.88f + 0.12f * enter.value
                scaleX = s; scaleY = s
            }
            .gamesCard(borderAlpha = 0.45f)
            .padding(horizontal = 28.dp, vertical = 22.dp)) {
        Icon(Icons.Outlined.EmojiEvents, null, tint = GamesStyle.accent,
            modifier = Modifier.size(34.dp))
        Spacer(Modifier.height(8.dp))
        Text(title, color = TextMain, fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text(sub, color = TextMuted, fontSize = 14.sp, lineHeight = 20.sp,
            textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Button(modifier = Modifier.heightIn(min = 48.dp), onClick = onAgain,
            colors = ButtonDefaults.buttonColors(
                containerColor = GamesStyle.accent,
                contentColor = GamesStyle.onAccent),
            shape = RoundedCornerShape(GamesStyle.radiusAction),
            contentPadding = PaddingValues(horizontal = 26.dp, vertical = 12.dp)) {
            SebLabel(button, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun StartCard(icon: ImageVector, title: String, sub: String,
    button: String, loading: Boolean = false,
    onStart: () -> Unit) {
    // Weak tier: slower, shallower pulse — never none while
    // the user toggle is on.
    val pulse = if (Settings.animationsOn)
        rememberInfiniteTransition(label = "startPulse")
            .animateFloat(
                if (Perf.tier <= 0) 0.98f else 0.96f,
                if (Perf.tier <= 0) 1.02f else 1.04f,
                infiniteRepeatable(
                    tween(if (Perf.tier <= 0) 1500 else 900,
                        easing = FastOutSlowInEasing),
                    RepeatMode.Reverse),
                label = "pulse")
        else remember { mutableFloatStateOf(1f) }
    Column(horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.gamesCard(borderAlpha = 0.45f)
            .padding(horizontal = 28.dp, vertical = 22.dp)) {
        Box(Modifier.size(58.dp)
            .graphicsLayer {
                val s = pulse.value
                scaleX = s; scaleY = s
            }
            .clip(CircleShape)
            .background(GamesStyle.accentSoft)
            .border(1.dp, GamesStyle.accentActive, CircleShape),
            contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = GamesStyle.accent,
                modifier = Modifier.size(29.dp))
        }
        Spacer(Modifier.height(10.dp))
        Text(title, color = TextMain, fontSize = 21.sp,
            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text(sub, color = TextMuted, fontSize = 13.5.sp, lineHeight = 19.sp,
            textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Button(modifier = Modifier.heightIn(min = 48.dp),
            onClick = onStart, enabled = !loading,
            colors = ButtonDefaults.buttonColors(
                containerColor = GamesStyle.accent,
                contentColor = GamesStyle.onAccent,
                disabledContainerColor =
                    GamesStyle.accent.copy(alpha = 0.35f),
                disabledContentColor = GamesStyle.onAccent),
            shape = RoundedCornerShape(GamesStyle.radiusAction),
            contentPadding = PaddingValues(horizontal = 30.dp, vertical = 12.dp)) {
            if (loading) {
                SebLoading(size = 22.dp, color = GamesStyle.onAccent)
                Spacer(Modifier.width(9.dp))
            }
            SebLabel(button, fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold) }
    }
}

// ---- shared code-drawn scenery helpers ---------------------------

private fun hash01(n: Int): Float {
    var x = n * 1103515245 + 12345
    x = x xor (x ushr 13); x *= 1274126177
    return ((x ushr 8) and 0xFFFF) / 65535f
}

private fun DrawScope.drawStars(count: Int, seed: Int,
    maxYFrac: Float = 0.6f, t: Float = 0f, alpha: Float = 0.6f) {
    for (i in 0 until count) {
        val x = hash01(seed + i * 3) * size.width
        val y = hash01(seed + i * 3 + 1) * size.height * maxYFrac
        val r = 1.1f + hash01(seed + i * 3 + 2) * 2.1f
        val tw = 0.55f + 0.45f * sin(t * 2.2f + i * 1.7f)
        drawCircle(Color.White.copy(alpha = alpha * tw), r, Offset(x, y))
        if (i % 9 == 0) { // occasional sparkle cross
            val a = alpha * 0.5f * tw
            drawLine(Color.White.copy(alpha = a),
                Offset(x - r * 3.2f, y), Offset(x + r * 3.2f, y), 1.4f)
            drawLine(Color.White.copy(alpha = a),
                Offset(x, y - r * 3.2f), Offset(x, y + r * 3.2f), 1.4f)
        }
    }
}

private fun DrawScope.drawGlow(center: Offset, radius: Float,
    color: Color, alpha: Float) {
    drawCircle(Brush.radialGradient(listOf(
        color.copy(alpha = alpha), Color.Transparent),
        center = center, radius = radius), radius, center)
}

private fun DrawScope.drawVignette(strength: Float = 0.42f) {
    drawRect(Brush.radialGradient(listOf(
        Color.Transparent, Color.Black.copy(alpha = strength)),
        center = Offset(size.width / 2, size.height * 0.46f),
        radius = size.maxDimension * 0.78f))
}

private fun DrawScope.drawMoon(center: Offset, r: Float) {
    drawGlow(center, r * 3.4f, Color(0xFFF3E7CF), 0.30f)
    drawCircle(Brush.radialGradient(listOf(
        Color(0xFFFFF8E7), Color(0xFFE8D9B8)),
        center = center - Offset(r * 0.3f, r * 0.3f), radius = r * 1.5f),
        r, center)
    // craters
    listOf(-0.32f to -0.18f, 0.24f to 0.3f, 0.42f to -0.34f,
        -0.05f to 0.52f).forEach { (dx, dy) ->
        drawCircle(Color(0xFFD9C69C).copy(alpha = 0.55f), r * 0.16f,
            center + Offset(dx * r, dy * r))
    }
}


// ---- how-to tutorials + practice (every game) ---------------------
// First visit to a game shows its how-to overlay; the ? button
// (bottom-left, in every game) replays it any time. From the
// overlay you can start a practice round — same game, but
// ArcadeScores.practiceMode blocks best-score, streak and
// Bookworm-progress writes, so there is no score penalty — or
// play for score. The card is a solid opaque surface over a dark
// scrim (the old translucent explanation cards blended into the
// game art behind them).

private data class HowTo(val steps: List<String>, val tip: String)

private val HOW_TO = mapOf(
    1 to HowTo(listOf(
        "Tap anywhere (or swipe up) to jump.",
        "Clear the film reels, book stacks and clapperboards.",
        "Every 6 jumps is a new level: faster, tighter gaps, new obstacles. One hit ends the run."),
        "Jump late, not early: the owl's arc is generous."),
    2 to HowTo(listOf(
        "Tap two cards to flip them over.",
        "Matching media pairs stay face-up; misses flip back.",
        "Clear the board to level up: more pairs, shorter peek, quicker flip-back."),
        "Say each card's place out loud — it sticks."),
    3 to HowTo(listOf(
        "Swipe anywhere — every tile slides that way.",
        "Two equal tiles merge into one worth double: 2+2=4, 4+4=8…",
        "Reach 2048 to win the reel. Each bigger tile is a new level, and 4-tiles spawn more often as you climb."),
        "Keep your biggest tile in one corner and build toward it."),
    4 to HowTo(listOf(
        "Swipe anywhere to steer the snake.",
        "Eat the glowing book pages to grow longer.",
        "Every 5 pages is a new level: faster, and stone blocks appear from level 3. Don't bite yourself, the walls or the stones."),
        "Plan two turns ahead once you get long."),
    5 to HowTo(listOf(
        "Drag anywhere to slide the basket.",
        "Catch film reels and books as they fall.",
        "Every 8 catches is a new level: faster falls, more bombs. Three misses end the show."),
        "Stay near the centre; small moves beat big lunges."),
    6 to HowTo(listOf(
        "Your own poster, cut into nine sliding tiles.",
        "Tap a tile next to the empty moon slot to slide it.",
        "Rebuild the poster in few moves, then level up: deeper shuffle, fewer hints. Hints cost stars."),
        "Solve the top row first, then work down."),
    7 to HowTo(listOf(
        "A blurred poster from your real library appears.",
        "Pick the film's title from the choices.",
        "Every two films the level rises: blurrier poster, less time, no year hint. Fast answers and streaks earn bonus points."),
        "Colours and shapes give it away before details do."),
    8 to HowTo(listOf(
        "A slab swings above your tower — tap anywhere to drop it.",
        "The overhang is sliced off, so every sloppy drop makes the next slab narrower.",
        "Land it dead-on for a PERFECT: bonus points and a wider slab. Every 5 floors the swing gets faster."),
        "Watch the slab's edge, not its middle — drop on the pass, not the pause."),
    9 to HowTo(listOf(
        "Tap anywhere to flap the owl upward.",
        "Glide through the gaps in the film-reel gates.",
        "Every 5 gates is a new level: faster flight, narrower gaps. Clipping a gate or the ground ends it."),
        "Small, steady taps — never panic-flap."),
    10 to HowTo(listOf(
        "Words hide across or down — sometimes backwards.",
        "Tap a word's first letter, then its last letter.",
        "Clear the level before the timer ends to earn stars and unlock the next: more words, less time, fewer hints — diagonals join from level 6. Found words teach you their meaning!"),
        "Stuck? The hint button lights a word's first letter."),
    11 to HowTo(listOf(
        "Drag anywhere to slide the paddle. Tap to launch the moon-ball.",
        "Smash every brick to clear the level — cracked bricks need another hit.",
        "Each level: faster ball, more brick rows, tougher bricks, narrower paddle. Three balls per run."),
        "Hit with the paddle's edge to angle the ball where you want it."),
    12 to HowTo(listOf(
        "Tap a lantern to pick it up, tap another to pour its top colour in.",
        "You can only pour onto the same colour, or into an empty lantern.",
        "One pure colour per lantern clears the level. Higher levels add colours and tangled layers."),
        "Keep one lantern empty as your workspace — never fill it with a mix."))

@Composable
private fun HowToOverlay(gameId: Int, practice: Boolean,
    onPractice: () -> Unit, onReal: () -> Unit, onClose: () -> Unit) {
    val info = GAMES.firstOrNull { it.id == gameId } ?: return
    val how = HOW_TO[gameId] ?: return
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.80f))
        .clickable(interactionSource = remember { MutableInteractionSource() },
            indication = null) { /* scrim swallows taps */ }
        .padding(horizontal = 22.dp),
        contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().widthIn(max = 380.dp)
                .gamesCard(borderAlpha = 0.5f)
                .padding(horizontal = 24.dp, vertical = 22.dp)) {
            Box(Modifier.size(56.dp).clip(CircleShape)
                .background(GamesStyle.accentSoft)
                .border(1.dp, GamesStyle.accentActive, CircleShape),
                contentAlignment = Alignment.Center) {
                Icon(info.icon, null, tint = info.accent,
                    modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.height(10.dp))
            Text("How to play · ${info.title}", color = TextMain,
                fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center)
            Spacer(Modifier.height(14.dp))
            how.steps.forEachIndexed { i, step ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.Top) {
                    Box(Modifier.size(24.dp).clip(CircleShape)
                        .background(GamesStyle.accent),
                        contentAlignment = Alignment.Center) {
                        SebLabel("${i + 1}", color = GamesStyle.onAccent,
                            fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(step, color = TextMain,
                        fontSize = 14.5.sp, lineHeight = 20.sp,
                        modifier = Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Lightbulb, null,
                    tint = GamesStyle.accent,
                    modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(7.dp))
                Text(how.tip, color = GamesStyle.accent, fontSize = 13.5.sp,
                    lineHeight = 19.sp, modifier = Modifier.weight(1f))
            }
            if (practice) {
                Spacer(Modifier.height(8.dp))
                Text("You're in a practice round — no score is saved.",
                    color = GamesStyle.accent, fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(18.dp))
            Button(onClick = onReal,
                colors = ButtonDefaults.buttonColors(
                    containerColor = GamesStyle.accent,
                    contentColor = GamesStyle.onAccent),
                shape = RoundedCornerShape(GamesStyle.radiusAction),
                modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth().height(50.dp),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp)) {
                Icon(Icons.Outlined.PlayArrow, null,
                    modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(7.dp))
                SebLabel("Play for score", fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold) }
            Spacer(Modifier.height(9.dp))
            OutlinedButton(onClick = onPractice,
                shape = RoundedCornerShape(GamesStyle.radiusAction),
                border = BorderStroke(1.5.dp, GamesStyle.accentActive),
                modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth().height(50.dp),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp)) {
                Icon(Icons.Outlined.School, null,
                    tint = GamesStyle.accent,
                    modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(7.dp))
                SebLabel("Practice round (no score penalty)",
                    color = GamesStyle.accent, fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 2) }
            TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = onClose) {
                Text("Close", color = TextMuted) }
        }
    }
}

// ---- screen + hub -------------------------------------------------

@Composable
fun ArcadeScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    // game: 0 hub, 1..12 games, -1 stats page.
    var game by remember { mutableIntStateOf(0) }
    var tick by remember { mutableIntStateOf(0) }
    // v2.7.1 (audit): system Back inside a game returns to the
    // Arcade hub, not all the way Home.
    androidx.activity.compose.BackHandler(enabled = game != 0) {
        game = 0; tick++
    }
    var practice by remember { mutableStateOf(false) }
    var session by remember { mutableIntStateOf(0) } // remount = fresh round
    var showHow by remember { mutableStateOf(false) }
    // Unified-search deep link: open the exact tapped game.
    LaunchedEffect(Unit) {
        val key = ArcadeOpenRequest.peek() ?: return@LaunchedEffect
        val id = GAMES.firstOrNull { it.key == key }?.id
            ?: return@LaunchedEffect
        ArcadeOpenRequest.clear()
        tick++; practice = false; session++
        showHow = !ArcadeScores.tutorialSeen(ctx, key)
        game = id
    }
    var muted by remember(Profile.activeId) {
        mutableStateOf(ArcadeScores.musicMuted(ctx)) }
    val heldState = remember { mutableStateOf(false) }
    var musicHeld by heldState
    val am = remember { ctx.getSystemService(Context.AUDIO_SERVICE)
        as android.media.AudioManager }
    val focusHolder = remember { object {
        var req: android.media.AudioFocusRequest? = null } }
    fun abandonFocus() {
        focusHolder.req?.let { runCatching { am.abandonAudioFocusRequest(it) } }
        focusHolder.req = null
    }
    fun requestFocus(): Boolean {
        val req = focusHolder.req ?: android.media.AudioFocusRequest
            .Builder(android.media.AudioManager
                .AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_GAME)
                .setContentType(
                    android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                .build())
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    // Film/music/a call took over: stop at once,
                    // the poll below restarts us when it ends.
                    android.media.AudioManager.AUDIOFOCUS_LOSS,
                    android.media.AudioManager
                        .AUDIOFOCUS_LOSS_TRANSIENT -> {
                        ArcadeMusic.stop(immediate = true)
                        heldState.value = true
                    }
                    android.media.AudioManager
                        .AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                        ArcadeMusic.setDucked(true)
                    android.media.AudioManager.AUDIOFOCUS_GAIN ->
                        ArcadeMusic.setDucked(false)
                }
            }
            .setWillPauseWhenDucked(false)
            .build().also { focusHolder.req = it }
        return runCatching { am.requestAudioFocus(req) }.getOrDefault(
            android.media.AudioManager.AUDIOFOCUS_REQUEST_FAILED) ==
            android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }
    // Music runs only inside a game (not hub/stats/tutorial),
    // only unmuted, and never over film/music playback: if SeB
    // music or any other audio is already playing we hold off
    // instead of stealing focus and pausing/ducking it.
    fun syncMusic() {
        val eligible = game in 1..12 && !showHow && !muted
        if (!eligible) {
            ArcadeMusic.stop(immediate = muted || game !in 1..10)
            abandonFocus(); musicHeld = false; return
        }
        if (ArcadeMusic.playingGame == game) { musicHeld = false; return }
        if (ArcadeMusic.playingGame != 0) ArcadeMusic.stop(immediate = true)
        if (MusicPlayer.playing || am.isMusicActive) {
            musicHeld = true; return
        }
        if (!requestFocus()) { musicHeld = true; return }
        musicHeld = false; ArcadeMusic.start(game)
    }
    // Per-game time for the Stats page: foreground segments only,
    // never practice, never the tutorial overlay.
    var segStart by remember { mutableLongStateOf(0L) }
    var segKey by remember { mutableStateOf<String?>(null) }
    fun flushSeg() {
        val k = segKey
        if (k != null && segStart > 0) ArcadeScores.addTime(ctx, k,
            android.os.SystemClock.elapsedRealtime() - segStart)
        segStart = 0L
    }
    // Practice gate lives in ArcadeScores so every game's submit /
    // notePlayed is covered without touching each game.
    LaunchedEffect(practice, game) {
        ArcadeScores.practiceMode = practice && game > 0
    }
    LaunchedEffect(game, practice, showHow) {
        flushSeg()
        segKey = if (game in 1..12 && !practice && !showHow)
            GAMES.first { it.id == game }.key else null
        if (segKey != null)
            segStart = android.os.SystemClock.elapsedRealtime()
    }
    LaunchedEffect(game, muted, showHow) { syncMusic() }
    // While held by other playback, retry quietly so the loop
    // starts by itself once the film/song ends.
    LaunchedEffect(game, muted, showHow) {
        while (game in 1..12 && !muted && !showHow) {
            delay(1200)
            if (ArcadeMusic.playingGame != game) syncMusic()
        }
    }
    val lifecycleOwner = androidx.lifecycle.compose
        .LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> {
                    flushSeg()
                    ArcadeMusic.stop(immediate = true); abandonFocus()
                }
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                    if (segKey != null && segStart == 0L)
                        segStart = android.os.SystemClock.elapsedRealtime()
                    syncMusic()
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    DisposableEffect(Unit) {
        onDispose {
            flushSeg()
            ArcadeMusic.stop(immediate = true); abandonFocus()
            ArcadeScores.practiceMode = false
        }
    }
    LaunchedEffect(game) {
        if (game > 0) {
            val key = GAMES.first { it.id == game }.key
            if (!ArcadeScores.tutorialSeen(ctx, key)) showHow = true
        } else { practice = false; showHow = false }
    }
    // Own full-screen page: opaque, and every game consumes its
    // own swipes/taps, so nothing beneath (Home cards, drawer,
    // mini-player) can ever receive a game gesture.
    Box(Modifier.fillMaxSize().background(Bg).sebSpecBackground()) {
        // Direct swap: AnimatedContent kept hub+game (or two
        // games) composed and overlapping mid-slide — ghost
        // split-screen and double game loops.
        Box(Modifier.fillMaxSize()
            .screenEnter(game, if (game == 0) -1 else 1)) {
            val g = game
            key(session) {
            when (g) {
                1 -> RunnerGame { tick++ }
                2 -> MemoryGame { tick++ }
                3 -> MergeGame { tick++ }
                4 -> SnakeGame { tick++ }
                5 -> CatchGame { tick++ }
                6 -> PuzzleGame { tick++ }
                7 -> QuizGame { tick++ }
                8 -> StackGame { tick++ }
                9 -> GlideGame { tick++ }
                10 -> BookwormGame { tick++ }
                11 -> BreakoutGame { tick++ }
                12 -> SortGame { tick++ }
                -1 -> ArcadeStats(tick)
                else -> ArcadeHub(tick,
                    onPlay = { id ->
                        tick++; practice = false; session++
                        // Set before entering so music/time never
                        // start under a first-visit tutorial.
                        showHow = !ArcadeScores.tutorialSeen(ctx,
                            GAMES.first { it.id == id }.key)
                        game = id
                    },
                    onStats = { tick++; game = -1 })
            }
            }
        }
        // One back button for hub and games alike, always on top:
        // in a game it returns to the hub, in the hub it leaves.
        ArcadeBackButton { if (game == 0) onClose() else game = 0 }
        if (game > 0 && !showHow) {
            // ? replays the how-to in every game; practice badge
            // sits beside it so the mode is never a surprise.
            Column(Modifier.align(Alignment.BottomStart)
                .navigationBarsPadding()
                .absolutePadding(left = 14.dp, bottom = 14.dp)) {
                if (practice) {
                    SebPill("PRACTICE · no score",
                        containerColor = Color(0xE60A0A0E),
                        contentColor = SebSpec.Accent,
                        borderColor = SebSpec.AccentActive,
                        icon = Icons.Outlined.School,
                        fontSize = 12.sp, minHeight = 36.dp,
                        onClick = { showHow = true })
                    Spacer(Modifier.height(9.dp))
                }
                Box(Modifier.size(48.dp)
                    .gamesGlass(CircleShape)
                    .clickable { showHow = true },
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.HelpOutline, "How to play",
                        tint = GamesStyle.accent,
                        modifier = Modifier.size(24.dp))
                }
            }
        }
        if (game in 1..12 && !showHow) ArcadeMuteButton(
            muted = muted, held = musicHeld) {
            muted = !muted
            ArcadeScores.setMusicMuted(ctx, muted)
        }
        if (game > 0 && showHow) HowToOverlay(game, practice,
            onPractice = {
                ArcadeScores.markTutorialSeen(ctx,
                    GAMES.first { it.id == game }.key)
                practice = true; session++; showHow = false
            },
            onReal = {
                ArcadeScores.markTutorialSeen(ctx,
                    GAMES.first { it.id == game }.key)
                practice = false; session++; showHow = false
            },
            onClose = {
                ArcadeScores.markTutorialSeen(ctx,
                    GAMES.first { it.id == game }.key)
                showHow = false
            })
    }
}

/** v2.7.0 hub-card artwork: a real little scene from each game,
 *  drawn on Canvas (offline, no image files) instead of a plain
 *  icon chip — Shehab: "حطي صورة من كل لعبة في الكارت". Static
 *  by design: twelve cards cost one draw each, never a per-frame
 *  animation; detail (stars, sparkles, trails) follows Perf.tier
 * like the games. */
@Composable
private fun GameSceneArt(info: GameInfo) {
    Box(Modifier.fillMaxSize()
        .clip(RoundedCornerShape(GamesStyle.radiusThumb))
        .border(1.dp, GamesStyle.accentLine,
            RoundedCornerShape(GamesStyle.radiusThumb))) {
        Canvas(Modifier.fillMaxSize()) { drawGameScene(info) }
        when (info.key) {
            // Letter grid as real text — crisp at card size,
            // SEB + OWL highlighted like a found word.
            "bookworm" -> Column(
                Modifier.align(Alignment.CenterStart)
                    .padding(start = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)) {
                listOf("SEBW", "OWLO", "RDPA").forEachIndexed { r, row ->
                    Row(horizontalArrangement =
                        Arrangement.spacedBy(3.dp)) {
                        row.forEachIndexed { c, ch ->
                            val hot = r < 2 && c < 3
                            Box(Modifier.size(18.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(if (hot) info.accent
                                    .copy(alpha = 0.42f)
                                    else Color.White
                                        .copy(alpha = 0.07f))
                                .border(1.dp, if (hot) info.accent
                                    .copy(alpha = 0.8f)
                                    else Color.White
                                        .copy(alpha = 0.14f),
                                    RoundedCornerShape(5.dp)),
                                contentAlignment = Alignment.Center) {
                                Text("$ch", color = if (hot)
                                    Color.White else TextMuted,
                                    fontSize = 12.sp, lineHeight = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1)
                            }
                        }
                    }
                }
            }
            // The quiz badge: one bold "?" over the blurred poster.
            "quiz" -> Box(Modifier.align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 8.dp)
                .size(34.dp).clip(CircleShape)
                .background(info.accent)
                .border(2.dp, Color.White.copy(alpha = 0.65f),
                    CircleShape),
                contentAlignment = Alignment.Center) {
                Text("?", color = Color(0xFF14210F), fontSize = 20.sp,
                    lineHeight = 22.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1)
            }
        }
    }
}

private fun DrawScope.drawGameScene(info: GameInfo) {
    val w = size.width; val h = size.height
    val detail = if (Perf.tier <= 0) 0 else if (Perf.tier == 1) 1 else 2
    val accent = info.accent
    val cream = Color(0xFFF7EFDB)
    val gold = Color(0xFFF0C25E)
    drawRect(Brush.verticalGradient(listOf(info.c1, info.c2,
        GamesStyle.cardBottom)))
    if (detail >= 1) drawGlow(Offset(w * 0.30f, h * 0.34f),
        w * 0.48f, accent, 0.20f)
    drawStars(particleBudget(5, 15), seed = info.id * 17 + 3,
        maxYFrac = 0.7f, alpha = 0.5f)

    val sparkle = { cx: Float, cy: Float, r: Float, col: Color ->
        drawLine(col, Offset(cx - r, cy), Offset(cx + r, cy),
            h * 0.022f, cap = StrokeCap.Round)
        drawLine(col, Offset(cx, cy - r), Offset(cx, cy + r),
            h * 0.022f, cap = StrokeCap.Round)
        drawCircle(col, r * 0.22f, Offset(cx, cy))
    }
    val coin = { cx: Float, cy: Float, r: Float ->
        if (detail >= 1) drawGlow(Offset(cx, cy), r * 1.9f, gold, 0.35f)
        drawCircle(Brush.radialGradient(listOf(
            Color(0xFFFFE3B0), gold, Color(0xFF9A7226)),
            center = Offset(cx - r * 0.35f, cy - r * 0.35f),
            radius = r * 1.5f), r, Offset(cx, cy))
        drawCircle(Color(0xFF8A6A2F).copy(alpha = 0.85f), r * 0.72f,
            Offset(cx, cy), style = Stroke(width = r * 0.13f))
        drawPath(Path().apply {
            moveTo(cx - r * 0.20f, cy - r * 0.34f)
            lineTo(cx - r * 0.20f, cy + r * 0.34f)
            lineTo(cx + r * 0.38f, cy); close()
        }, Color(0xFF7A5A1E))
        drawArc(Color.White.copy(alpha = 0.75f), 190f, 80f, false,
            Offset(cx - r * 0.82f, cy - r * 0.82f),
            Size(r * 1.64f, r * 1.64f),
            style = Stroke(width = r * 0.14f, cap = StrokeCap.Round))
    }
    val bomb = { cx: Float, cy: Float, r: Float ->
        drawCircle(Brush.radialGradient(listOf(
            Color(0xFF5A5248), Color(0xFF211C16), Color(0xFF0C0A08)),
            center = Offset(cx - r * 0.4f, cy - r * 0.4f),
            radius = r * 1.6f), r, Offset(cx, cy))
        drawRoundRect(Color(0xFF8A6A2F),
            Offset(cx - r * 0.28f, cy - r * 1.22f),
            Size(r * 0.56f, r * 0.34f), CornerRadius(r * 0.1f, r * 0.1f))
        drawPath(Path().apply {
            moveTo(cx, cy - r * 1.2f)
            quadraticBezierTo(cx + r * 0.55f, cy - r * 1.55f,
                cx + r * 0.85f, cy - r * 1.25f)
        }, Color(0xFFC9A86B), style = Stroke(width = r * 0.13f,
            cap = StrokeCap.Round))
        sparkle(cx + r * 0.92f, cy - r * 1.22f, r * 0.34f,
            Color(0xFFFFB74D))
        drawCircle(Color.White.copy(alpha = 0.55f), r * 0.20f,
            Offset(cx - r * 0.42f, cy - r * 0.45f))
        // red warning band
        drawArc(Color(0xFFE05252).copy(alpha = 0.9f), 25f, 130f,
            false, Offset(cx - r * 0.8f, cy - r * 0.8f),
            Size(r * 1.6f, r * 1.6f),
            style = Stroke(width = r * 0.20f, cap = StrokeCap.Round))
    }
    val page = { cx: Float, cy: Float, pw: Float, ph: Float,
            rot: Float ->
        rotate(rot, Offset(cx, cy)) {
            drawRoundRect(Brush.verticalGradient(listOf(
                cream, Color(0xFFE3D3B4))),
                Offset(cx - pw / 2, cy - ph / 2), Size(pw, ph),
                CornerRadius(pw * 0.12f, pw * 0.12f))
            for (i in 0..2) drawLine(Color(0xFF9A8A6B),
                Offset(cx - pw * 0.32f, cy - ph * 0.26f + i * ph * 0.26f),
                Offset(cx + pw * (0.32f - i * 0.10f),
                    cy - ph * 0.26f + i * ph * 0.26f),
                ph * 0.055f, cap = StrokeCap.Round)
            drawPath(Path().apply {
                moveTo(cx + pw * 0.5f, cy - ph * 0.5f)
                lineTo(cx + pw * 0.24f, cy - ph * 0.5f)
                lineTo(cx + pw * 0.5f, cy - ph * 0.24f); close()
            }, Color(0xFFC9B48A))
        }
    }
    val miniReel = { cx: Float, cy: Float, r: Float ->
        drawCircle(Brush.radialGradient(listOf(
            Color(0xFFE3BC63), Color(0xFF8A6A2F)),
            center = Offset(cx - r * 0.3f, cy - r * 0.3f),
            radius = r * 1.5f), r, Offset(cx, cy))
        drawCircle(Color(0xFF241B10), r * 0.80f, Offset(cx, cy))
        for (i in 0 until 5) {
            val a = i * (2 * PI / 5).toFloat() + 0.5f
            drawCircle(Color(0xFFF3E7CF).copy(alpha = 0.85f),
                r * 0.20f, Offset(cx + cos(a) * r * 0.48f,
                    cy + sin(a) * r * 0.48f))
        }
        drawCircle(gold, r * 0.17f, Offset(cx, cy))
    }
    val ground = { yFrac: Float ->
        drawRect(Brush.verticalGradient(listOf(
            Color(0xFF3A2A14), Color(0xFF171008))),
            Offset(0f, h * yFrac), Size(w, h * (1f - yFrac)))
        drawLine(accent.copy(alpha = 0.8f), Offset(0f, h * yFrac),
            Offset(w, h * yFrac), h * 0.035f)
    }

    when (info.key) {
        "runner" -> {
            drawMoon(Offset(w * 0.13f, h * 0.22f), h * 0.15f)
            // rolling hill silhouette
            drawPath(Path().apply {
                moveTo(0f, h * 0.86f)
                quadraticBezierTo(w * 0.25f, h * 0.62f,
                    w * 0.52f, h * 0.80f)
                quadraticBezierTo(w * 0.78f, h * 0.94f, w, h * 0.78f)
                lineTo(w, h); lineTo(0f, h); close()
            }, Color.Black.copy(alpha = 0.35f))
            ground(0.86f)
            if (detail >= 1) for (i in 0..2) drawLine(
                accent.copy(alpha = 0.45f - i * 0.12f),
                Offset(w * (0.06f + i * 0.03f), h * (0.44f + i * 0.13f)),
                Offset(w * (0.20f + i * 0.03f), h * (0.44f + i * 0.13f)),
                h * 0.035f, cap = StrokeCap.Round)
            drawBookStack(w * 0.14f, h * 0.87f, h * 0.30f)
            drawOwl(center = Offset(w * 0.42f, h * 0.50f),
                s = h * 0.33f, flap = 0f, blink = 0f,
                look = Offset(0.85f, 0.1f), squash = -0.18f,
                airborne = true, t = 0.6f, pose = OwlPose.RUN,
                gait = 2.2f)
            drawFilmReel(w * 0.82f, h * 0.87f, h * 0.46f, 0.6f)
        }
        "memory" -> {
            val cw = w * 0.175f; val chh = h * 0.34f
            val gap = w * 0.035f
            // 0 back · 1 play · 2 moon — the play pair is matched
            val faces = listOf(1, 0, 2, 0, 1, 0)
            faces.forEachIndexed { i, face ->
                val x = w * 0.09f + (i % 3) * (cw + gap)
                val y = h * 0.13f + (i / 3) * (chh + h * 0.07f)
                val matched = face == 1
                if (matched && detail >= 1) drawGlow(
                    Offset(x + cw / 2, y + chh / 2), cw * 0.95f,
                    accent, 0.45f)
                drawRoundRect(Brush.verticalGradient(listOf(
                    if (face == 0) accent.copy(alpha = 0.34f)
                    else cream,
                    if (face == 0) accent.copy(alpha = 0.14f)
                    else Color(0xFFE3D3B4))),
                    Offset(x, y), Size(cw, chh),
                    CornerRadius(cw * 0.18f, cw * 0.18f))
                drawRoundRect(if (matched) accent
                    else Color.White.copy(alpha = 0.35f),
                    Offset(x, y), Size(cw, chh),
                    CornerRadius(cw * 0.18f, cw * 0.18f),
                    style = Stroke(width = if (matched) h * 0.04f
                        else h * 0.02f))
                val cc = Offset(x + cw / 2, y + chh / 2)
                when (face) {
                    1 -> drawPath(Path().apply {
                        moveTo(cc.x - cw * 0.16f, cc.y - chh * 0.24f)
                        lineTo(cc.x - cw * 0.16f, cc.y + chh * 0.24f)
                        lineTo(cc.x + cw * 0.26f, cc.y); close()
                    }, Color(0xFF5B4A8A))
                    2 -> {
                        drawCircle(gold, cw * 0.26f, cc)
                        drawCircle(cream, cw * 0.22f,
                            cc + Offset(cw * 0.14f, -cw * 0.08f))
                    }
                    else -> {
                        drawPath(Path().apply {
                            moveTo(cc.x, cc.y - chh * 0.26f)
                            lineTo(cc.x + cw * 0.24f, cc.y)
                            lineTo(cc.x, cc.y + chh * 0.26f)
                            lineTo(cc.x - cw * 0.24f, cc.y); close()
                        }, accent.copy(alpha = 0.75f),
                            style = Stroke(width = h * 0.028f,
                                join = StrokeJoin.Round))
                        drawCircle(accent, h * 0.035f, cc)
                    }
                }
            }
            if (detail >= 1) sparkle(w * 0.86f, h * 0.60f,
                h * 0.10f, accent.copy(alpha = 0.8f))
        }
        "merge" -> {
            // Four tiles mid-merge: 2 + 2 sliding into a glowing 4,
            // a fat 8 waiting its turn (dots = tile value tiers).
            val tile = { cx: Float, cy: Float, sz: Float,
                    col: Color, dots: Int ->
                if (detail >= 1) drawGlow(Offset(cx, cy), sz * 0.85f,
                    col, 0.35f)
                drawRoundRect(Brush.verticalGradient(listOf(
                    col, col.copy(alpha = 0.55f)),
                    startY = cy - sz / 2, endY = cy + sz / 2),
                    Offset(cx - sz / 2, cy - sz / 2), Size(sz, sz),
                    CornerRadius(sz * 0.20f, sz * 0.20f))
                drawRoundRect(Color.White.copy(alpha = 0.45f),
                    Offset(cx - sz / 2, cy - sz / 2), Size(sz, sz),
                    CornerRadius(sz * 0.20f, sz * 0.20f),
                    style = Stroke(width = h * 0.022f))
                for (d in 0 until dots) drawCircle(cream,
                    sz * 0.075f, Offset(
                        cx + (d - (dots - 1) / 2f) * sz * 0.24f, cy))
            }
            tile(w * 0.20f, h * 0.36f, h * 0.42f, Color(0xFF8A6BC4), 1)
            tile(w * 0.20f, h * 0.82f, h * 0.42f, Color(0xFF8A6BC4), 1)
            // merge arrows converging on the golden tile
            if (detail >= 1) listOf(0.40f, 0.78f).forEach { fy ->
                drawLine(gold.copy(alpha = 0.85f),
                    Offset(w * 0.36f, h * fy),
                    Offset(w * 0.50f, h * 0.58f), h * 0.04f,
                    cap = StrokeCap.Round)
                drawCircle(gold, h * 0.045f,
                    Offset(w * 0.50f, h * 0.58f))
            }
            tile(w * 0.66f, h * 0.58f, h * 0.58f, gold, 2)
            tile(w * 0.90f, h * 0.24f, h * 0.34f, Color(0xFFB84A39), 3)
            if (detail >= 2) sparkle(w * 0.66f, h * 0.14f,
                h * 0.08f, Color(0xFFFFE3B0))
        }
        "snake" -> {
            if (detail >= 1) {
                for (i in 1..7) drawLine(
                    Color.White.copy(alpha = 0.06f),
                    Offset(w * i / 8f, 0f), Offset(w * i / 8f, h),
                    1.5f)
                for (i in 1..3) drawLine(
                    Color.White.copy(alpha = 0.06f),
                    Offset(0f, h * i / 4f), Offset(w, h * i / 4f),
                    1.5f)
            }
            val body = Path().apply {
                moveTo(w * 0.10f, h * 0.74f)
                lineTo(w * 0.34f, h * 0.74f)
                quadraticBezierTo(w * 0.42f, h * 0.74f,
                    w * 0.42f, h * 0.62f)
                lineTo(w * 0.42f, h * 0.44f)
                quadraticBezierTo(w * 0.42f, h * 0.34f,
                    w * 0.52f, h * 0.34f)
                lineTo(w * 0.60f, h * 0.34f)
                quadraticBezierTo(w * 0.68f, h * 0.34f,
                    w * 0.68f, h * 0.46f)
                lineTo(w * 0.68f, h * 0.60f)
            }
            drawPath(body, Color(0xFF1E5C42),
                style = Stroke(width = h * 0.20f,
                    cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(body, accent,
                style = Stroke(width = h * 0.155f,
                    cap = StrokeCap.Round, join = StrokeJoin.Round))
            // segment stripes riding the body
            drawPath(body, Color(0xFF0E3A28).copy(alpha = 0.55f),
                style = Stroke(width = h * 0.155f,
                    cap = StrokeCap.Butt,
                    pathEffect = PathEffect.dashPathEffect(
                        floatArrayOf(h * 0.035f, h * 0.11f))))
            // head, eye, tongue — reaching for the page
            val head = Offset(w * 0.68f, h * 0.66f)
            drawCircle(accent, h * 0.115f, head)
            drawCircle(Color.White, h * 0.045f,
                head + Offset(h * 0.035f, -h * 0.04f))
            drawCircle(Color(0xFF0E241A), h * 0.026f,
                head + Offset(h * 0.045f, -h * 0.04f))
            drawLine(Color(0xFFE05252),
                head + Offset(h * 0.10f, h * 0.03f),
                head + Offset(h * 0.20f, h * 0.03f),
                h * 0.028f, cap = StrokeCap.Round)
            page(w * 0.87f, h * 0.62f, w * 0.13f, h * 0.34f, 8f)
        }
        "catch" -> {
            val trail = { cx: Float, cy: Float, col: Color ->
                if (detail >= 1) drawLine(col.copy(alpha = 0.4f),
                    Offset(cx, cy - h * 0.34f), Offset(cx, cy - h * 0.16f),
                    h * 0.03f, cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(
                        floatArrayOf(h * 0.05f, h * 0.045f)))
            }
            trail(w * 0.26f, h * 0.36f, gold)
            trail(w * 0.52f, h * 0.28f, cream)
            trail(w * 0.78f, h * 0.44f, Color(0xFFE05252))
            miniReel(w * 0.26f, h * 0.40f, h * 0.19f)
            page(w * 0.52f, h * 0.32f, w * 0.13f, h * 0.32f, -10f)
            bomb(w * 0.78f, h * 0.50f, h * 0.16f)
            // the catch basket, waiting under the reel
            val bx = w * 0.40f; val by = h * 0.74f
            if (detail >= 1) drawGlow(Offset(bx, by + h * 0.1f),
                w * 0.30f, accent, 0.30f)
            drawPath(Path().apply {
                moveTo(bx - w * 0.20f, by)
                lineTo(bx + w * 0.20f, by)
                lineTo(bx + w * 0.14f, by + h * 0.20f)
                quadraticBezierTo(bx, by + h * 0.26f,
                    bx - w * 0.14f, by + h * 0.20f)
                close()
            }, Brush.verticalGradient(listOf(
                Color(0xFF6B5320), Color(0xFF3A2C16)),
                startY = by, endY = by + h * 0.24f))
            drawRoundRect(gold, Offset(bx - w * 0.22f, by - h * 0.035f),
                Size(w * 0.44f, h * 0.07f),
                CornerRadius(h * 0.035f, h * 0.035f))
            if (detail >= 1) for (i in -2..2) drawLine(
                Color.Black.copy(alpha = 0.35f),
                Offset(bx + i * w * 0.07f, by + h * 0.05f),
                Offset(bx + i * w * 0.055f, by + h * 0.19f),
                h * 0.022f, cap = StrokeCap.Round)
        }
        "puzzle" -> {
            val px0 = w * 0.08f; val py0 = h * 0.09f
            val pw = w * 0.50f; val ph = h * 0.82f
            val poster = Path().apply {
                addRoundRect(androidx.compose.ui.geometry.RoundRect(
                    px0, py0, px0 + pw, py0 + ph,
                    CornerRadius(h * 0.07f, h * 0.07f)))
            }
            clipPath(poster) {
                withTransform({ translate(px0, py0) }) {
                    drawPosterArt(5, pw, ph)
                }
                // the missing tile, bottom-right of the grid
                drawRect(Color(0xFF120C10).copy(alpha = 0.88f),
                    Offset(px0 + pw * 2 / 3, py0 + ph * 2 / 3),
                    Size(pw / 3, ph / 3))
                for (i in 1..2) {
                    drawLine(Color.White.copy(alpha = 0.55f),
                        Offset(px0 + pw * i / 3, py0),
                        Offset(px0 + pw * i / 3, py0 + ph),
                        h * 0.025f)
                    drawLine(Color.White.copy(alpha = 0.55f),
                        Offset(px0, py0 + ph * i / 3),
                        Offset(px0 + pw, py0 + ph * i / 3),
                        h * 0.025f)
                }
            }
            drawPath(poster, accent.copy(alpha = 0.7f),
                style = Stroke(width = h * 0.028f))
            // the loose tile, slid out beside the poster
            val tx = w * 0.68f; val ty = h * 0.52f
            val tw = pw / 3; val th = ph / 3
            rotate(7f, Offset(tx + tw / 2, ty + th / 2)) {
                drawRoundRect(Brush.verticalGradient(listOf(
                    Color(0xFF2E1E0E), Color(0xFFB84A39)
                        .copy(alpha = 0.75f))),
                    Offset(tx, ty), Size(tw, th),
                    CornerRadius(h * 0.05f, h * 0.05f))
                drawCircle(cream, th * 0.20f,
                    Offset(tx + tw * 0.5f, ty + th * 0.38f))
                drawPath(Path().apply {
                    moveTo(tx, ty + th)
                    quadraticBezierTo(tx + tw * 0.5f, ty + th * 0.55f,
                        tx + tw, ty + th); close()
                }, Color.Black.copy(alpha = 0.45f))
                drawRoundRect(accent, Offset(tx, ty), Size(tw, th),
                    CornerRadius(h * 0.05f, h * 0.05f),
                    style = Stroke(width = h * 0.032f))
                // puzzle knob on the tile's top edge
                drawCircle(accent, h * 0.055f,
                    Offset(tx + tw / 2, ty))
                drawCircle(Color(0xFF2E1E0E), h * 0.032f,
                    Offset(tx + tw / 2, ty))
            }
            if (detail >= 2) sparkle(w * 0.66f, h * 0.34f,
                h * 0.08f, accent.copy(alpha = 0.85f))
        }
        "quiz" -> {
            val px0 = w * 0.10f; val py0 = h * 0.10f
            val pw = w * 0.42f; val ph = h * 0.80f
            rotate(-5f, Offset(px0 + pw / 2, py0 + ph / 2)) {
                val poster = Path().apply {
                    addRoundRect(
                        androidx.compose.ui.geometry.RoundRect(
                            px0, py0, px0 + pw, py0 + ph,
                            CornerRadius(h * 0.07f, h * 0.07f)))
                }
                clipPath(poster) {
                    withTransform({ translate(px0, py0) }) {
                        drawPosterArt(2, pw, ph)
                    }
                    // the blur veil — shapes, no readable film
                    drawRect(Color(0xFF1E1B12).copy(alpha = 0.42f),
                        Offset(px0, py0), Size(pw, ph))
                    if (detail >= 1) for (i in 0..4) drawCircle(
                        Color.White.copy(alpha = 0.10f),
                        pw * (0.16f + hash01(i * 7) * 0.14f),
                        Offset(px0 + pw * (0.2f + hash01(i * 3) * 0.6f),
                            py0 + ph * (0.15f + hash01(i * 5) * 0.6f)))
                }
                drawPath(poster, accent.copy(alpha = 0.75f),
                    style = Stroke(width = h * 0.028f))
            }
            // film-strip sprockets trailing off the poster
            if (detail >= 1) for (i in 0..3) drawRoundRect(
                cream.copy(alpha = 0.5f - i * 0.1f),
                Offset(w * (0.58f + i * 0.085f), h * 0.80f),
                Size(w * 0.05f, h * 0.09f),
                CornerRadius(h * 0.02f, h * 0.02f))
        }
        "stack" -> {
            // The moon tower: slabs narrowing as they climb, the
            // next one swinging in on its rope, owl riding the top.
            drawMoon(Offset(w * 0.85f, h * 0.20f), h * 0.14f)
            val slabs = listOf(
                0.46f to 0.62f, 0.48f to 0.54f, 0.45f to 0.46f,
                0.47f to 0.38f, 0.44f to 0.31f)
            val cols = listOf(Color(0xFF5B4A8A), Color(0xFF7A5FA8),
                Color(0xFF9A6BC4), Color(0xFFB57EDC), gold)
            slabs.forEachIndexed { i, (cxF, widF) ->
                val y = h * (0.88f - i * 0.155f)
                if (detail >= 1) drawGlow(
                    Offset(w * cxF, y), w * widF * 0.55f,
                    cols[i], 0.22f)
                drawRoundRect(Brush.verticalGradient(listOf(
                    cols[i], cols[i].copy(alpha = 0.55f)),
                    startY = y - h * 0.065f, endY = y + h * 0.065f),
                    Offset(w * (cxF - widF / 2), y - h * 0.065f),
                    Size(w * widF, h * 0.13f),
                    CornerRadius(h * 0.035f, h * 0.035f))
                drawRoundRect(Color.White.copy(alpha = 0.35f),
                    Offset(w * (cxF - widF / 2), y - h * 0.065f),
                    Size(w * widF, h * 0.13f),
                    CornerRadius(h * 0.035f, h * 0.035f),
                    style = Stroke(width = h * 0.018f))
            }
            // swinging slab on a dashed rope, about to drop
            if (detail >= 1) drawLine(
                cream.copy(alpha = 0.55f), Offset(w * 0.70f, 0f),
                Offset(w * 0.62f, h * 0.13f), h * 0.022f,
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(
                    floatArrayOf(h * 0.05f, h * 0.04f)))
            drawRoundRect(gold.copy(alpha = 0.92f),
                Offset(w * 0.50f, h * 0.13f),
                Size(w * 0.25f, h * 0.11f),
                CornerRadius(h * 0.03f, h * 0.03f))
            drawOwl(center = Offset(w * 0.20f, h * 0.52f),
                s = h * 0.20f, flap = 0f, blink = 0f,
                look = Offset(0.8f, -0.5f), squash = 0f,
                airborne = true, t = 0.6f, pose = OwlPose.GLIDE,
                gait = 1.1f, airVel = -0.2f)
        }
        "glide" -> {
            drawMoon(Offset(w * 0.12f, h * 0.20f), h * 0.13f)
            if (detail >= 1) for (i in 0..2) drawLine(
                accent.copy(alpha = 0.4f - i * 0.11f),
                Offset(w * 0.04f, h * (0.52f + i * 0.14f)),
                Offset(w * 0.16f, h * (0.52f + i * 0.14f)),
                h * 0.032f, cap = StrokeCap.Round)
            drawOwl(center = Offset(w * 0.36f, h * 0.52f),
                s = h * 0.30f, flap = 0.55f, blink = 0f,
                look = Offset(0.8f, -0.1f), squash = 0f,
                airborne = true, t = 0.8f, pose = OwlPose.GLIDE,
                gait = 0.9f, airVel = -0.15f)
            // film-reel gate: two strips, one gap to thread
            val gx = w * 0.74f; val gw = w * 0.20f
            listOf(0f to 0.30f, 0.70f to 1f).forEach { (y0, y1) ->
                drawRect(Brush.verticalGradient(listOf(
                    Color(0xFF2A2118), Color(0xFF14100B)),
                    startY = h * y0, endY = h * y1),
                    Offset(gx, h * y0), Size(gw, h * (y1 - y0)))
                if (detail >= 1) {
                    var sy = y0 + 0.05f
                    while (sy < y1 - 0.04f) {
                        drawRoundRect(cream.copy(alpha = 0.75f),
                            Offset(gx + gw * 0.10f, h * sy),
                            Size(gw * 0.20f, h * 0.055f),
                            CornerRadius(2f, 2f))
                        drawRoundRect(cream.copy(alpha = 0.75f),
                            Offset(gx + gw * 0.70f, h * sy),
                            Size(gw * 0.20f, h * 0.055f),
                            CornerRadius(2f, 2f))
                        sy += 0.11f
                    }
                }
            }
            drawLine(gold, Offset(gx, h * 0.30f),
                Offset(gx + gw, h * 0.30f), h * 0.04f,
                cap = StrokeCap.Round)
            drawLine(gold, Offset(gx, h * 0.70f),
                Offset(gx + gw, h * 0.70f), h * 0.04f,
                cap = StrokeCap.Round)
            miniReel(gx + gw / 2, h * 0.50f, h * 0.11f)
        }
        "bookworm" -> {
            if (detail >= 1) {
                for (i in 1..7) drawLine(
                    Color.White.copy(alpha = 0.05f),
                    Offset(w * i / 8f, 0f), Offset(w * i / 8f, h), 1.5f)
                for (i in 1..3) drawLine(
                    Color.White.copy(alpha = 0.05f),
                    Offset(0f, h * i / 4f), Offset(w, h * i / 4f), 1.5f)
            }
            // open book the worm is reading, bottom-right
            val bx = w * 0.80f; val by = h * 0.78f
            drawPath(Path().apply {
                moveTo(bx, by - h * 0.16f)
                quadraticBezierTo(bx - w * 0.11f, by - h * 0.26f,
                    bx - w * 0.17f, by - h * 0.18f)
                lineTo(bx - w * 0.17f, by + h * 0.10f)
                quadraticBezierTo(bx - w * 0.08f, by + h * 0.02f,
                    bx, by + h * 0.10f)
                quadraticBezierTo(bx + w * 0.08f, by + h * 0.02f,
                    bx + w * 0.17f, by + h * 0.10f)
                lineTo(bx + w * 0.17f, by - h * 0.18f)
                quadraticBezierTo(bx + w * 0.11f, by - h * 0.26f,
                    bx, by - h * 0.16f)
                close()
            }, Brush.verticalGradient(listOf(
                cream, Color(0xFFD8C3A4)),
                startY = by - h * 0.26f, endY = by + h * 0.10f))
            drawLine(Color(0xFF9A8A6B),
                Offset(bx, by - h * 0.16f), Offset(bx, by + h * 0.10f),
                h * 0.025f, cap = StrokeCap.Round)
            if (detail >= 1) for (side in listOf(-1f, 1f))
                for (i in 0..1) drawLine(Color(0xFF9A8A6B),
                    Offset(bx + side * w * 0.03f,
                        by - h * (0.10f - i * 0.09f)),
                    Offset(bx + side * w * 0.13f,
                        by - h * (0.13f - i * 0.09f)),
                    h * 0.022f, cap = StrokeCap.Round)
            // the worm herself, peeking over the page
            val worm = Offset(bx - w * 0.02f, by - h * 0.30f)
            drawPath(Path().apply {
                moveTo(worm.x - w * 0.10f, by - h * 0.12f)
                quadraticBezierTo(worm.x - w * 0.09f, worm.y,
                    worm.x, worm.y)
                quadraticBezierTo(worm.x + w * 0.07f, worm.y,
                    worm.x + w * 0.06f, by - h * 0.12f)
            }, Color(0xFF8AB86B), style = Stroke(width = h * 0.11f,
                cap = StrokeCap.Round))
            drawCircle(Color(0xFFAED581), h * 0.085f,
                worm + Offset(w * 0.045f, -h * 0.01f))
            drawCircle(Color(0xFF1E2E12), h * 0.028f,
                worm + Offset(w * 0.065f, -h * 0.03f))
            drawCircle(Color.White.copy(alpha = 0.8f), h * 0.012f,
                worm + Offset(w * 0.075f, -h * 0.045f))
            if (detail >= 2) sparkle(w * 0.66f, h * 0.24f,
                h * 0.07f, accent.copy(alpha = 0.8f))
        }
        "breakout" -> {
            // Brick wall up top (one cracked, one already smashed),
            // moon-ball trailing down to the golden paddle.
            val brickCols = listOf(Color(0xFFB84A39),
                Color(0xFFE08A3C), gold, Color(0xFF4FD1A5),
                Color(0xFF6EC1E4))
            for (r in 0..2) for (c in 0..4) {
                if (r == 1 && c == 2) continue // smashed through
                val bx = w * (0.07f + c * 0.185f)
                val by = h * (0.10f + r * 0.17f)
                drawRoundRect(Brush.verticalGradient(listOf(
                    brickCols[(r + c) % brickCols.size],
                    brickCols[(r + c) % brickCols.size]
                        .copy(alpha = 0.55f)),
                    startY = by, endY = by + h * 0.13f),
                    Offset(bx, by), Size(w * 0.16f, h * 0.13f),
                    CornerRadius(h * 0.03f, h * 0.03f))
                drawRoundRect(Color.White.copy(alpha = 0.30f),
                    Offset(bx, by), Size(w * 0.16f, h * 0.13f),
                    CornerRadius(h * 0.03f, h * 0.03f),
                    style = Stroke(width = h * 0.016f))
                if (r == 0 && c == 3 && detail >= 1) {
                    // crack on a tough brick
                    drawLine(Color.Black.copy(alpha = 0.55f),
                        Offset(bx + w * 0.03f, by + h * 0.02f),
                        Offset(bx + w * 0.08f, by + h * 0.07f),
                        h * 0.018f, cap = StrokeCap.Round)
                    drawLine(Color.Black.copy(alpha = 0.55f),
                        Offset(bx + w * 0.08f, by + h * 0.07f),
                        Offset(bx + w * 0.06f, by + h * 0.11f),
                        h * 0.018f, cap = StrokeCap.Round)
                }
            }
            // ball + dotted trail through the gap
            if (detail >= 1) for (i in 1..4) drawCircle(
                gold.copy(alpha = 0.55f - i * 0.11f), h * 0.028f,
                Offset(w * (0.47f - i * 0.035f),
                    h * (0.52f - i * 0.055f)))
            drawGlow(Offset(w * 0.47f, h * 0.56f), h * 0.22f,
                gold, 0.45f)
            drawCircle(Brush.radialGradient(listOf(
                Color(0xFFFFF8E7), gold),
                center = Offset(w * 0.44f, h * 0.53f),
                radius = h * 0.14f), h * 0.085f,
                Offset(w * 0.47f, h * 0.56f))
            // paddle, owl eyes peeking over it
            drawRoundRect(Brush.horizontalGradient(listOf(
                Color(0xFFB8862B), gold, Color(0xFFB8862B))),
                Offset(w * 0.28f, h * 0.84f), Size(w * 0.40f, h * 0.09f),
                CornerRadius(h * 0.045f, h * 0.045f))
            drawOwl(center = Offset(w * 0.86f, h * 0.74f),
                s = h * 0.17f, flap = 0f, blink = 0f,
                look = Offset(-0.8f, -0.4f), squash = 0f,
                airborne = true, t = 0.9f, pose = OwlPose.GLIDE,
                gait = 1.4f, airVel = 0.2f)
        }
        "sort" -> {
            // Three glass lanterns: one pure gold (done, glowing),
            // two still tangled — the whole game in one glance.
            val lantern = { cx: Float, layers: List<Color>,
                    done: Boolean ->
                val lw = w * 0.20f; val lh = h * 0.72f
                val top = h * 0.16f
                if (done && detail >= 1) drawGlow(
                    Offset(cx, top + lh / 2), lw * 1.15f, gold, 0.5f)
                layers.forEachIndexed { i, col ->
                    val segH = lh / 4f
                    val y = top + lh - (i + 1) * segH
                    drawRoundRect(Brush.verticalGradient(listOf(
                        col, col.copy(alpha = 0.65f)),
                        startY = y, endY = y + segH),
                        Offset(cx - lw / 2 + 3f, y + 2f),
                        Size(lw - 6f, segH - 4f),
                        CornerRadius(h * 0.025f, h * 0.025f))
                }
                drawRoundRect(
                    if (done) gold else cream.copy(alpha = 0.65f),
                    Offset(cx - lw / 2, top), Size(lw, lh),
                    CornerRadius(h * 0.05f, h * 0.05f),
                    style = Stroke(width = h * 0.026f))
                // lantern cap + hanging ring
                drawRoundRect(gold.copy(alpha = 0.9f),
                    Offset(cx - lw * 0.34f, top - h * 0.055f),
                    Size(lw * 0.68f, h * 0.055f),
                    CornerRadius(h * 0.02f, h * 0.02f))
                if (detail >= 1) drawCircle(
                    cream.copy(alpha = 0.6f), h * 0.035f,
                    Offset(cx, top - h * 0.10f),
                    style = Stroke(width = h * 0.018f))
            }
            lantern(w * 0.22f, listOf(gold, gold, gold, gold), true)
            lantern(w * 0.52f, listOf(Color(0xFF6EC1E4),
                Color(0xFFD96C8A), Color(0xFF6EC1E4),
                Color(0xFFD96C8A)), false)
            lantern(w * 0.82f, listOf(Color(0xFFD96C8A),
                Color(0xFF6EC1E4), Color(0xFFD96C8A)), false)
            if (detail >= 2) sparkle(w * 0.22f, h * 0.10f,
                h * 0.07f, Color(0xFFFFE3B0))
        }
        else -> miniReel(w * 0.4f, h * 0.5f, h * 0.3f)
    }
    // soft floor shade so every scene sits in its card
    drawRect(Brush.verticalGradient(listOf(
        Color.Transparent, Color.Black.copy(alpha = 0.28f)),
        startY = h * 0.55f, endY = h))
}

@Composable
private fun ArcadeHub(tick: Int, onPlay: (Int) -> Unit,
    onStats: () -> Unit) {
    val ctx = LocalContext.current
    // tick changes after every game (score or not), recomposing
    // this hub so the stats below are always fresh.
    val streak = ArcadeScores.streak(ctx)
    val days = ArcadeScores.plays(ctx)
    val total = ArcadeScores.total(ctx)
    val roundsTotal = ArcadeScores.totalRounds(ctx)
    val timeTotal = ArcadeScores.totalTimeMs(ctx)
    Box(Modifier.fillMaxSize()) {
        // Spec theme: the root spec background (grid/bloom/
        // vignette/grain) is the hub backdrop. Older themes
        // keep the arcade sky canvas.
        if (Settings.bgStyle != "Spec" ||
            Settings.bgImagePath.isNotBlank())
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.verticalGradient(listOf(
                Color(0xFF171208), Color(0xFF241A0E), Bg)))
            drawGlow(Offset(size.width * 0.5f, size.height * 0.16f),
                size.minDimension * 0.8f, GamesStyle.accent, 0.22f)
            drawGlow(Offset(size.width * 0.08f, size.height * 0.78f),
                size.minDimension * 0.55f, GamesStyle.accent, 0.10f)
            drawStars(particleBudget(26, 64), seed = 99, maxYFrac = 0.55f)
            drawMoon(Offset(size.width * 0.86f, size.height * 0.09f),
                size.minDimension * 0.045f)
            drawVignette(0.34f)
        }
        // Horizontal swipes on the hub are consumed too (vertical
        // scrolling still works — only horizontal moves are eaten).
        Box(Modifier.fillMaxSize().consumeGameGestures(horizontalOnly = true))
        // Pinned header (Shehab's screenshot: the floating back
        // arrow sat over Reel Catch card text once the hub was
        // scrolled): the 58dp header band is now OUTSIDE the
        // scroll area with its own opaque background, aligned
        // with the 46dp back button, title inset by a physical
        // left padding (RTL-proof) clearing the button by 12dp.
        // Cards scroll underneath the band, never under the arrow.
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(58.dp)
                .background(Brush.verticalGradient(listOf(
                    SebSpec.BgMid.copy(alpha = 0.95f),
                    SebSpec.BgMid.copy(alpha = 0.90f))))
                .absolutePadding(left = 72.dp, right = 20.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    SebFitText("SeB Arcade", 22.sp, color = TextMain,
                        fontWeight = FontWeight.SemiBold, maxLines = 1)
                    SebFitText("${ArcadeScores.gameCount} games · " +
                        "offline · high scores",
                        12.sp, color = TextMuted, maxLines = 1)
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp)
                .background(SebSpec.Hairline))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())
                .padding(horizontal = GamesStyle.margin)) {
            Spacer(Modifier.height(16.dp))
            Column(Modifier.fillMaxWidth()
                .gamesCard(borderAlpha = 0.4f)
                .background(Brush.horizontalGradient(listOf(
                    GamesStyle.accent.copy(alpha = 0.16f),
                    Color.Transparent)))
                .padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Your friend when the internet goes down",
                            color = TextMain, fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold, lineHeight = 24.sp)
                        Spacer(Modifier.height(4.dp))
                        Text("${ArcadeScores.gameCount} light games, " +
                            "zero internet — every level harder than " +
                            "the last, high scores saved on your phone.",
                            color = TextMuted, fontSize = 13.sp,
                            lineHeight = 18.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    // The hooded owl herself, hero pose, static
                    // here so the hub costs weak phones nothing.
                    Canvas(Modifier.size(width = 62.dp, height = 74.dp)) {
                        val owlS = size.minDimension * 0.50f
                        drawOwl(center = Offset(size.width / 2f,
                                size.height / 2f + owlS * 0.04f),
                            s = owlS,
                            flap = 0f, blink = 0f,
                            look = Offset(0.45f, 0.05f), squash = 0f,
                            airborne = false, t = 0f,
                            pose = OwlPose.HERO)
                    }
                }
                Spacer(Modifier.height(14.dp))
                // Equal stat pills: same width/height/baseline,
                // text ellipsises inside its slot.
                Row(Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        Icons.Outlined.LocalFireDepartment to "Streak $streak",
                        Icons.Outlined.SportsEsports to "Days $days",
                        Icons.Outlined.EmojiEvents to "Total $total"
                    ).forEach { (chipIcon, chip) ->
                        Box(Modifier.weight(1f).height(32.dp)
                            .clip(RoundedCornerShape(50))
                            .background(GamesStyle.accentSoft)
                            .border(1.dp, GamesStyle.accentLine,
                                RoundedCornerShape(50))
                            .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.Center) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(chipIcon, null,
                                    tint = GamesStyle.accent,
                                    modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(5.dp))
                                SebLabel(chip, color = GamesStyle.accent,
                                    fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            SebSectionLabel("All games",
                trailing = "${GAMES.size}")
            Spacer(Modifier.height(10.dp))
            // Every game in a calm 2-column grid — no tab rows,
            // everything visible with one gentle scroll.
            // v2.6.9: all twelve cards ONE fixed height with a
            // reserved slot per element, so titles/scores/pills
            // align across every row and a short subtitle never
            // makes its card shorter. v2.7.0 (Shehab: "حطي صورة
            // من كل لعبة في الكارت"): the plain icon chip became
            // a full-width drawn scene from each game itself
            // (GameSceneArt — Canvas only, offline, static so
            // weak phones pay once, not per frame); BEST moved
            // into the Play row so no scene is ever covered.
            GAMES.chunked(2).forEachIndexed { rowIdx, pair ->
                Row(Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEachIndexed { colIdx, info ->
                        val i = rowIdx * 2 + colIdx
                        key(info.id) {
                            val enter = remember { Animatable(0f) }
                            val motion = rememberSebMotion()
                            LaunchedEffect(Unit) {
                                if (!Settings.animationsOn) {
                                    enter.snapTo(1f); return@LaunchedEffect }
                                delay((i * SebSpec.EnterStaggerMs)
                                    .coerceAtMost(280).toLong())
                                enter.animateTo(1f, tween(
                                    SebSpec.EnterMs + 120,
                                    easing = SebSpec.EaseDecelerate))
                            }
                            // 218dp min: scene 72 + title 20 +
                            // 3-line subtitle reserve 48 + play
                            // row 28 + padding/gaps. The longest
                            // real subtitles ("Drop each slab
                            // true, climb to the moon") need the
                            // third line at 360dp wide — reserved,
                            // never ellipsised away.
                            Column(Modifier.weight(1f).heightIn(min = 218.dp)
                                .graphicsLayer {
                                    alpha = 0.86f + 0.14f * enter.value
                                    translationY = if (Motion.fadeOnly) 0f else (1f - enter.value) * 14f
                                }
                                .shadow(8.dp, RoundedCornerShape(
                                    GamesStyle.radiusPanel))
                                .clip(RoundedCornerShape(
                                    GamesStyle.radiusPanel))
                                .background(Brush.verticalGradient(
                                    listOf(info.c1, info.c2)))
                                .border(1.dp, GamesStyle.accentLine,
                                    RoundedCornerShape(
                                        GamesStyle.radiusPanel))
                                .sebPress(motion) {
                                    // Opening a game counts as playing.
                                    ArcadeScores.notePlayed(ctx)
                                    onPlay(info.id)
                                }
                                .padding(14.dp)) {
                                // The game's own scene, drawn —
                                // owl over reels, memory cards,
                                // coins + bomb, snake + page…
                                Box(Modifier.fillMaxWidth()
                                    .height(72.dp)) {
                                    GameSceneArt(info)
                                }
                                Spacer(Modifier.height(10.dp))
                                Text(info.title, color = TextMain,
                                    fontSize = 16.sp, lineHeight = 20.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth()
                                        .height(20.dp))
                                Spacer(Modifier.height(4.dp))
                                Text(info.sub, color = TextMuted,
                                    fontSize = 12.sp, lineHeight = 16.sp,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth()
                                        .height(48.dp))
                                Spacer(Modifier.weight(1f))
                                Row(Modifier.fillMaxWidth().height(28.dp),
                                    verticalAlignment =
                                        Alignment.CenterVertically) {
                                    Row(Modifier.height(28.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(GamesStyle.accentSoft)
                                        .border(1.dp,
                                            GamesStyle.accentActive,
                                            RoundedCornerShape(50))
                                        .padding(horizontal = 11.dp),
                                        verticalAlignment =
                                            Alignment.CenterVertically) {
                                        Icon(Icons.Outlined.PlayArrow,
                                            null, tint = GamesStyle.accent,
                                            modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(4.dp))
                                        SebLabel("Play",
                                            color = GamesStyle.accent,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold)
                                    }
                                    Spacer(Modifier.weight(1f))
                                    // BEST lives here, not over the
                                    // scene, so the artwork stays
                                    // fully visible and the score
                                    // reads on the calm card ground.
                                    Text("BEST", color = TextMuted,
                                        fontSize = 12.sp,
                                        lineHeight = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1)
                                    Spacer(Modifier.width(5.dp))
                                    Text("${ArcadeScores.best(ctx, info.key)}",
                                        color = GamesStyle.accent,
                                        fontSize = 16.sp,
                                        lineHeight = 19.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f, fill = false))
                                    Spacer(Modifier.width(6.dp))
                                    Icon(Icons.AutoMirrored.Outlined
                                        .ArrowForward, null,
                                        tint = GamesStyle.accent
                                            .copy(alpha = 0.8f),
                                        modifier = Modifier.size(17.dp))
                                }
                            }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
            }
            // Stats entry (replaces the old leaderboard: one
            // player, so honest per-game stats beat fake ranks).
            val hubMotion = rememberSebMotion()
            Column(Modifier.fillMaxWidth()
                .gamesCard()
                .sebPress(hubMotion) { onStats() }
                .padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp)
                        .clip(RoundedCornerShape(GamesStyle.radiusRow))
                        .background(GamesStyle.accentSoft)
                        .border(1.dp, GamesStyle.accentActive,
                            RoundedCornerShape(GamesStyle.radiusRow)),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.BarChart, null,
                            tint = GamesStyle.accent,
                            modifier = Modifier.size(24.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Your Stats", color = TextMain,
                            fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text("Best, rounds & time for every game",
                            color = TextMuted, fontSize = 12.5.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("$total", color = GamesStyle.accent,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text("BEST TOTAL", color = TextMuted, fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.AutoMirrored.Outlined.ArrowForward, null,
                        tint = GamesStyle.accent.copy(alpha = 0.85f),
                        modifier = Modifier.size(19.dp))
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        Icons.Outlined.LocalFireDepartment to
                            "$streak-day streak",
                        Icons.Outlined.SportsEsports to "$roundsTotal rounds",
                        Icons.Outlined.Schedule to
                            "${fmtArcadeTime(timeTotal)} played"
                    ).forEach { (chipIcon, chip) ->
                        Box(Modifier.weight(1f).height(32.dp)
                            .clip(RoundedCornerShape(50))
                            .background(GamesStyle.accentSoft)
                            .border(1.dp, GamesStyle.accentLine,
                                RoundedCornerShape(50))
                            .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.Center) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(chipIcon, null,
                                    tint = GamesStyle.accent,
                                    modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(5.dp))
                                SebLabel(chip, color = GamesStyle.accent,
                                    fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(28.dp))
            Spacer(Modifier.navigationBarsPadding())
            }
        }
    }
}

// ---- Stats page (replaces the old leaderboard) ---------------------
// One player on one phone, so no ranks/medals/bars pretending to
// be a competition: clear hierarchy — hero totals, equal tiles,
// achievements summary, then every game with its own best /
// total points / rounds played / time. All per profile.

private fun fmtArcadeTime(ms: Long): String {
    if (ms <= 0) return "—"
    val sec = ms / 1000
    return when {
        sec < 60 -> "${sec}s"
        sec < 3600 -> "${sec / 60}m"
        else -> "${sec / 3600}h ${(sec % 3600) / 60}m"
    }
}

private fun fmtArcadeNum(n: Long): String =
    "%,d".format(java.util.Locale.US, n)

@Composable
private fun StatsSectionTitle(text: String) {
    Box(Modifier.padding(top = 20.dp, bottom = 10.dp)) {
        SebSectionLabel(text)
    }
}

@Composable
private fun ArcadeStats(tick: Int) {
    val ctx = LocalContext.current
    // tick + profile key: fresh numbers after every game and
    // never another profile's stats.
    val streak = remember(tick, Profile.activeId) { ArcadeScores.streak(ctx) }
    val days = remember(tick, Profile.activeId) { ArcadeScores.plays(ctx) }
    val bestTotal = remember(tick, Profile.activeId) { ArcadeScores.total(ctx) }
    val points = remember(tick, Profile.activeId) {
        ArcadeScores.totalPoints(ctx) }
    val rounds = remember(tick, Profile.activeId) {
        ArcadeScores.totalRounds(ctx) }
    val timeMs = remember(tick, Profile.activeId) {
        ArcadeScores.totalTimeMs(ctx) }
    val tried = remember(tick, Profile.activeId) {
        ArcadeScores.gamesTried(ctx) }
    val favourite = remember(tick, Profile.activeId) {
        GAMES.filter { ArcadeScores.rounds(ctx, it.key) > 0 }
            .maxWithOrNull(compareBy(
                { ArcadeScores.rounds(ctx, it.key) },
                { ArcadeScores.timeMs(ctx, it.key) }))
    }
    val ach = remember(tick, Profile.activeId) {
        runCatching { Achievements.snapshot(ctx) }.getOrNull() }
    Box(Modifier.fillMaxSize()) {
        if (Settings.bgStyle != "Spec" ||
            Settings.bgImagePath.isNotBlank())
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.verticalGradient(listOf(
                Color(0xFF171208), Color(0xFF241A0E), Bg)))
            drawGlow(Offset(size.width * 0.5f, size.height * 0.14f),
                size.minDimension * 0.8f, GamesStyle.accent, 0.20f)
            drawStars(particleBudget(26, 64), seed = 77, maxYFrac = 0.5f)
            drawMoon(Offset(size.width * 0.86f, size.height * 0.09f),
                size.minDimension * 0.045f)
            drawVignette(0.34f)
        }
        Box(Modifier.fillMaxSize().consumeGameGestures(horizontalOnly = true))
        // Same pinned header as the hub: back arrow can never sit
        // over scrolled card text.
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(58.dp)
                .background(Brush.verticalGradient(listOf(
                    SebSpec.BgMid.copy(alpha = 0.95f),
                    SebSpec.BgMid.copy(alpha = 0.90f))))
                .absolutePadding(left = 72.dp, right = 20.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Your Stats", style = SebSpecType.title,
                        lineHeight = 30.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${Profile.active.name} · on this phone only",
                        style = SebSpecType.subtitle, fontSize = 12.5.sp,
                        lineHeight = 16.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp)
                .background(SebSpec.Hairline))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())
                .padding(horizontal = GamesStyle.margin)) {
                Spacer(Modifier.height(16.dp))
                // Hero: the two headline numbers, labelled plainly.
                Row(Modifier.fillMaxWidth()
                    .gamesCard(borderAlpha = 0.4f)
                    .background(Brush.horizontalGradient(listOf(
                        GamesStyle.accent.copy(alpha = 0.16f),
                        Color.Transparent)))
                    .padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("POINTS EARNED",
                            style = SebSpecType.microLabel)
                        Text(fmtArcadeNum(points), color = TextMain,
                            fontSize = 36.sp, lineHeight = 40.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text("Best-score total $bestTotal · " +
                            "$tried of ${GAMES.size} games tried",
                            color = TextMuted, fontSize = 12.5.sp,
                            lineHeight = 17.sp)
                    }
                    Canvas(Modifier.size(width = 54.dp, height = 64.dp)) {
                        val owlS = size.minDimension * 0.50f
                        drawOwl(center = Offset(size.width / 2f,
                                size.height / 2f + owlS * 0.04f),
                            s = owlS, flap = 0f, blink = 0f,
                            look = Offset(0.45f, 0.05f), squash = 0f,
                            airborne = false, t = 0f, pose = OwlPose.HERO)
                    }
                }
                // Equal tiles, two per row, one baseline grid.
                StatsSectionTitle("Overview")
                val tiles = listOf(
                    Triple(Icons.Outlined.LocalFireDepartment, "$streak", "day streak"),
                    Triple(Icons.Outlined.CalendarMonth, "$days", "days played"),
                    Triple(Icons.Outlined.SportsEsports, "$rounds", "rounds played"),
                    Triple(Icons.Outlined.Schedule, fmtArcadeTime(timeMs), "time in games"),
                    Triple(Icons.Outlined.EmojiEvents, "$bestTotal", "best-score total"),
                    Triple(Icons.Outlined.Star, favourite?.title ?: "—", "favourite game"))
                tiles.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        pair.forEach { (tileIcon, value, label) ->
                            Column(Modifier.weight(1f).height(78.dp)
                                .clip(RoundedCornerShape(
                                    GamesStyle.radiusPanel))
                                .background(Brush.verticalGradient(listOf(
                                    GamesStyle.cardTop,
                                    GamesStyle.cardBottom)))
                                .border(1.dp, GamesStyle.hairline,
                                    RoundedCornerShape(
                                        GamesStyle.radiusPanel))
                                .padding(horizontal = 14.dp, vertical = 11.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(tileIcon, null,
                                        tint = GamesStyle.accent,
                                        modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(7.dp))
                                    Text(value, color = TextMain,
                                        fontSize = 19.sp, lineHeight = 23.sp,
                                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis)
                                }
                                Text(label, color = TextMuted, fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(12.dp))
                }
                // Achievements summary (full list lives in the
                // Achievements screen; this is the honest teaser).
                if (ach != null) {
                    StatsSectionTitle("Achievements")
                    Column(Modifier.fillMaxWidth()
                        .gamesCard()
                        .padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.EmojiEvents, null,
                                tint = GamesStyle.accent,
                                modifier = Modifier.size(26.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Level ${ach.level}", color = TextMain,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text("${fmtArcadeNum(ach.totalXp)} XP · " +
                                    "${ach.unlocked.size} of " +
                                    "${Achievements.badges.size} badges",
                                    color = TextMuted, fontSize = 12.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.EmojiEvents, null,
                                    tint = GamesStyle.accent,
                                    modifier = Modifier.size(19.dp))
                                Spacer(Modifier.width(5.dp))
                                SebLabel("${ach.unlocked.size}",
                                    color = GamesStyle.accent,
                                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        // Real XP progress to the next level.
                        val span = (ach.nextLevelXp - ach.levelStartXp)
                            .coerceAtLeast(1)
                        val frac = ((ach.totalXp - ach.levelStartXp)
                            .toFloat() / span).coerceIn(0f, 1f)
                        Box(Modifier.fillMaxWidth().height(5.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(TextMuted.copy(alpha = 0.2f))) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth(frac)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Brush.horizontalGradient(
                                    listOf(GamesStyle.accent
                                        .copy(alpha = 0.55f),
                                        GamesStyle.accent))))
                        }
                        Spacer(Modifier.height(7.dp))
                        Text("${fmtArcadeNum(ach.nextLevelXp - ach.totalXp)}" +
                            " XP to level ${ach.level + 1}",
                            color = TextMuted, fontSize = 12.sp)
                        val recent = ach.unlocked.entries
                            .sortedByDescending { it.value }.take(3)
                            .mapNotNull { e -> Achievements.badges
                                .firstOrNull { it.id == e.key }?.title }
                        if (recent.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Text("Latest: " + recent.joinToString(" · "),
                                color = TextMain, fontSize = 13.sp,
                                lineHeight = 18.sp)
                        }
                        val next = Achievements.badges
                            .filter { it.id !in ach.unlocked && it.target > 0 }
                            .maxByOrNull {
                                it.value(ach.stats).toFloat() / it.target }
                        if (next != null) {
                            Spacer(Modifier.height(4.dp))
                            Text("Next up: ${next.title} — " +
                                Achievements.badgeProgress(next, ach.stats),
                                color = TextMuted, fontSize = 12.5.sp,
                                lineHeight = 17.sp)
                        }
                    }
                }
                StatsSectionTitle("By game")
                if (rounds == 0 && bestTotal == 0) {
                    SebEmptyState(
                        title = "No games played yet",
                        body = "No games played yet on this profile — " +
                            "your bests, rounds and time will land here.",
                        icon = Icons.Outlined.SportsEsports,
                        modifier = Modifier.padding(bottom = 12.dp))
                }
                GAMES.forEach { info ->
                    val best = ArcadeScores.best(ctx, info.key)
                    val gamePoints = ArcadeScores.points(ctx, info.key)
                    val gameRounds = ArcadeScores.rounds(ctx, info.key)
                    val gameTime = ArcadeScores.timeMs(ctx, info.key)
                    Column(Modifier.fillMaxWidth()
                        .gamesCard()
                        .padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(42.dp)
                                .clip(RoundedCornerShape(
                                    GamesStyle.radiusRow))
                                .background(GamesStyle.accentSoft)
                                .border(1.dp, GamesStyle.accentActive,
                                    RoundedCornerShape(
                                        GamesStyle.radiusRow)),
                                contentAlignment = Alignment.Center) {
                                Icon(info.icon, null,
                                    tint = GamesStyle.accent,
                                    modifier = Modifier
                                        .size((info.iconDp - 4).dp))
                            }
                            Spacer(Modifier.width(11.dp))
                            Column(Modifier.weight(1f)) {
                                Text(info.title, color = TextMain,
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                                if (info.key == "bookworm") {
                                    val unlocked = ArcadeScores
                                        .wormUnlocked(ctx)
                                    val stars = (1 until unlocked)
                                        .sumOf { ArcadeScores
                                            .wormStars(ctx, it) }
                                    Text("Level $unlocked · $stars stars",
                                        color = TextMuted, fontSize = 12.sp,
                                        maxLines = 1)
                                }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("$best", color = GamesStyle.accent,
                                    fontSize = 21.sp, lineHeight = 24.sp,
                                    fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text("BEST", color = TextMuted, fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                        }
                        Spacer(Modifier.height(11.dp))
                        Box(Modifier.fillMaxWidth().height(1.dp)
                            .background(GamesStyle.hairline))
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth()) {
                            listOf(
                                fmtArcadeNum(gamePoints) to "total points",
                                "$gameRounds" to
                                    if (gameRounds == 1) "round played"
                                    else "rounds played",
                                fmtArcadeTime(gameTime) to "time"
                            ).forEach { (value, label) ->
                                Column(Modifier.weight(1f)) {
                                    Text(value, color = TextMain,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis)
                                    Text(label, color = TextMuted,
                                        fontSize = 12.sp, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                Text("Rounds, points and time count from this update; " +
                    "earlier best scores were carried over. " +
                    "Everything stays on this phone, per profile.",
                    color = TextMuted, fontSize = 12.sp, lineHeight = 16.sp)
                Spacer(Modifier.height(28.dp))
            }
        }
    }
}

// ---- 1 · SeB Runner: the owl --------------------------------------

@Composable
private fun RunnerGame(onScore: () -> Unit) {
    val ctx = LocalContext.current
    var running by remember { mutableStateOf(false) }
    var over by remember { mutableStateOf(false) }
    var score by remember { mutableIntStateOf(0) }
    var best by remember { mutableIntStateOf(ArcadeScores.best(ctx, "runner")) }
    var jump by remember { mutableFloatStateOf(0f) }
    var vy by remember { mutableFloatStateOf(0f) }
    var obsX by remember { mutableFloatStateOf(1.2f) }
    var obsKind by remember { mutableIntStateOf(0) }
    var world by remember { mutableFloatStateOf(0f) }
    var t by remember { mutableFloatStateOf(0f) }
    var squash by remember { mutableFloatStateOf(0f) }
    // Owl animation phases: stride cycle, seconds since the
    // jump tap (crouch -> stretch) and since touchdown (squash).
    var gait by remember { mutableFloatStateOf(0f) }
    var jumpAge by remember { mutableFloatStateOf(9f) }
    var landAge by remember { mutableFloatStateOf(9f) }
    // particles: x, y (fractions), vx, vy, life, maxLife, kind(0 dust,1 spark)
    var particles by remember { mutableStateOf<List<FloatArray>>(emptyList()) }
    val cap = particleBudget(26, 72)

    fun burst(x: Float, y: Float, n: Int, kind: Float, spread: Float) {
        val add = List(n) {
            floatArrayOf(x, y,
                -0.10f - Random.nextFloat() * spread,
                (Random.nextFloat() - 0.72f) * spread,
                0f, 0.45f + Random.nextFloat() * 0.5f, kind)
        }
        particles = (particles + add).takeLast(cap)
    }
    fun start() {
        score = 0; obsX = 1.18f; obsKind = Random.nextInt(3)
        jump = 0f; vy = 0f; over = false; running = true
        jumpAge = 9f; landAge = 9f; squash = 0f
        ArcadeScores.notePlayed(ctx)
    }
    fun jumpNow() {
        if (!running) { start(); return }
        if (jump == 0f) {
            vy = 1.52f; jump = 0.001f; squash = 0.9f; jumpAge = 0f
            burst(0.22f, 0.80f, particleBudget(4, 9), 0f, 0.16f)
        }
    }

    LaunchedEffect(Unit) {
        var last = System.nanoTime(); var dustTimer = 0f
        while (true) {
            delay(if (Perf.tier <= 0) 33 else 16)
            val now = System.nanoTime()
            val dt = ((now - last) / 1e9f).coerceAtMost(0.05f); last = now
            t += dt; jumpAge += dt; landAge += dt
            squash += (0f - squash) * min(1f, dt * 9f)
            // Stride cycle speeds up with the world; the legs,
            // bob, wing-swing and cloak all read this one phase.
            if (running && jump == 0f)
                gait += dt * (10.5f + min(score, 40) * 0.12f)
            if (running) {
                world += dt * (0.34f + min(score, 40) * 0.006f)
                if (jump > 0f || vy > 0f) {
                    jump += vy * dt; vy -= 2.9f * dt
                    if (jump <= 0f) {
                        jump = 0f; vy = 0f; squash = 1f; landAge = 0f
                        burst(0.24f, 0.805f, particleBudget(6, 14), 0f, 0.22f)
                    } else if (vy > 0.3f && Random.nextFloat() < 0.5f) {
                        burst(0.20f, 0.80f - jump * 0.5f, 1, 1f, 0.05f)
                    }
                } else {
                    dustTimer -= dt
                    if (dustTimer <= 0f) {
                        dustTimer = 0.09f
                        burst(0.20f, 0.80f, 1, 0f, 0.10f)
                    }
                }
                val level = stageFor(score, 6)
                obsX -= dt * (0.52f + (level - 1) * 0.045f +
                    (score % 6) * 0.006f).coerceAtMost(0.95f)
                if (obsX < -0.20f) {
                    // Higher level: shorter breathing gap and a
                    // wider obstacle cast (reels, then books,
                    // then clapperboards join the chase).
                    obsX = 1.04f + Random.nextFloat() *
                        (0.42f - (level - 1) * 0.035f)
                            .coerceAtLeast(0.10f)
                    obsKind = Random.nextInt(min(level + 1, 3))
                    score++
                }
                if (obsX in 0.15f..0.29f && jump < 0.22f) {
                    running = false; over = true; squash = 0.7f
                    ArcadeScores.submit(ctx, "runner", score)
                    best = ArcadeScores.best(ctx, "runner"); onScore()
                }
            } else {
                world += dt * 0.055f // gentle idle drift behind the card
            }
            if (particles.isNotEmpty()) {
                particles = particles.mapNotNull { p ->
                    val q = p.copyOf(); q[4] += dt
                    if (q[4] >= q[5]) null else {
                        q[0] += q[2] * dt; q[1] += q[3] * dt
                        q[3] += (if (q[6] == 0f) 0.12f else -0.05f) * dt
                        q
                    }
                }
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF14100B))) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            val ground = h * 0.80f
            drawRect(Brush.verticalGradient(listOf(
                Color(0xFF0B1220), Color(0xFF1D1B36),
                Color(0xFF3A2A12), Color(0xFF171208))))
            drawStars(particleBudget(30, 80), seed = 7, maxYFrac = 0.5f, t = t)
            drawMoon(Offset(w * 0.81f, h * 0.145f), size.minDimension * 0.058f)
            // aurora ribbons filling the upper sky
            for (band in 0..1) {
                val ay = h * (0.06f + band * 0.075f)
                val path = Path().apply {
                    moveTo(0f, ay)
                    var x = 0f
                    while (x <= w) {
                        lineTo(x, ay + sin(x / w * 4.4f + t * 0.35f +
                            band * 1.7f) * h * 0.022f)
                        x += w / 20f
                    }
                    lineTo(w, ay + h * 0.10f); lineTo(0f, ay + h * 0.10f)
                    close()
                }
                drawPath(path, Brush.verticalGradient(listOf(
                    (if (band == 0) Color(0xFF3E8A6B) else Color(0xFF8A6BC4))
                        .copy(alpha = 0.16f), Color.Transparent)))
            }
            // far mountain ridge (very slow parallax)
            val mOff = (world * 0.05f % 0.25f) * w
            for (i in -1..5) {
                val mx = i * w * 0.25f - mOff
                val mh = h * (0.20f + hash01(900 + i +
                    (world * 0.05f / 0.25f).toInt() * 3) * 0.10f)
                drawPath(Path().apply {
                    moveTo(mx, ground); lineTo(mx + w * 0.13f, ground - mh)
                    lineTo(mx + w * 0.27f, ground); close()
                }, Color(0xFF191430).copy(alpha = 0.85f))
                drawPath(Path().apply {
                    moveTo(mx + w * 0.105f, ground - mh * 0.82f)
                    lineTo(mx + w * 0.13f, ground - mh)
                    lineTo(mx + w * 0.155f, ground - mh * 0.82f)
                    lineTo(mx + w * 0.13f, ground - mh * 0.74f); close()
                }, Color(0xFFF3E7CF).copy(alpha = 0.5f))
            }
            // drifting clouds
            for (i in 0 until 4) {
                val cx = ((hash01(300 + i) - world * 0.018f) % 1.25f + 1.25f) %
                    1.25f * w - w * 0.12f
                val cy = h * (0.10f + hash01(310 + i) * 0.16f)
                val cw = w * (0.16f + hash01(320 + i) * 0.12f)
                val col = Color(0xFF2A3350).copy(alpha = 0.55f)
                drawOval(col, Offset(cx - cw / 2, cy), Size(cw, cw * 0.30f))
                drawOval(col, Offset(cx - cw * 0.32f, cy - cw * 0.13f),
                    Size(cw * 0.62f, cw * 0.34f))
            }
            // far skyline with lit windows (slow parallax)
            val bw = w * 0.11f
            val skyOff = (world * 0.16f % 0.11f) * w
            for (i in -1..10) {
                val bx = i * bw - skyOff
                val idx = i + (world * 0.16f / 0.11f).toInt()
                val bh = h * (0.14f + hash01(400 + idx * 7) * 0.20f)
                drawRect(Color(0xFF141126).copy(alpha = 0.9f),
                    Offset(bx, ground - bh), Size(bw * 0.86f, bh))
                for (wy in 0 until 5) for (wx in 0 until 3) {
                    if (hash01(500 + idx * 31 + wy * 3 + wx) > 0.55f)
                        drawRect(Amber.copy(alpha = 0.5f),
                            Offset(bx + bw * (0.14f + wx * 0.26f),
                                ground - bh + h * 0.018f + wy * bh * 0.17f),
                            Size(bw * 0.11f, bh * 0.08f))
                }
            }
            // rolling hills, two parallax layers
            for (layer in 0..1) {
                val base = h * (0.055f - layer * 0.022f)
                val amp = h * (0.030f - layer * 0.010f)
                val speed = world * (0.5f + layer * 0.8f)
                val path = Path().apply {
                    moveTo(0f, ground)
                    var x = 0f
                    while (x <= w) {
                        lineTo(x, ground - base -
                            (sin(x / w * 5.2f + speed * 6.28f + layer * 2.1f) *
                                0.5f + 0.5f) * amp)
                        x += w / 24f
                    }
                    lineTo(w, ground); close()
                }
                drawPath(path, if (layer == 0) Color(0xFF241A2E)
                    else Color(0xFF33240F))
            }
            // pine silhouettes rushing past
            val spacing = w * 0.17f
            val pineOff = (world * 1.15f % 0.17f) * w
            for (i in -1..7) {
                val px = i * spacing - pineOff + spacing * 0.4f
                val idx = i + (world * 1.15f / 0.17f).toInt()
                val ph = h * (0.07f + hash01(600 + idx * 13) * 0.05f)
                val col = Color(0xFF1C2A1A)
                drawRect(Color(0xFF2E2113), Offset(px - 3f, ground - ph * 0.18f),
                    Size(6f, ph * 0.18f))
                for (tier in 0..2) {
                    val tw = ph * (0.62f - tier * 0.15f)
                    val ty = ground - ph * (0.14f + tier * 0.27f)
                    drawPath(Path().apply {
                        moveTo(px - tw / 2, ty); lineTo(px, ty - ph * 0.38f)
                        lineTo(px + tw / 2, ty); close()
                    }, col)
                }
            }
            // ground
            drawRect(Brush.verticalGradient(listOf(
                Color(0xFF3A2A14), Color(0xFF171008))),
                Offset(0f, ground), Size(w, h - ground))
            drawGlow(Offset(w / 2, ground), w * 0.55f, Amber, 0.16f)
            drawLine(Amber.copy(alpha = 0.85f), Offset(0f, ground),
                Offset(w, ground), 3.5f)
            val dashOff = (world * 2.4f % 0.13f) * w
            for (i in 0..9) {
                val x = i * w * 0.13f - dashOff
                drawLine(Amber.copy(alpha = 0.32f),
                    Offset(x, ground + h * 0.035f),
                    Offset(x + w * 0.055f, ground + h * 0.035f), 5f,
                    cap = StrokeCap.Round)
                drawLine(Amber.copy(alpha = 0.14f),
                    Offset(x + w * 0.04f, ground + h * 0.085f),
                    Offset(x + w * 0.10f, ground + h * 0.085f), 5f,
                    cap = StrokeCap.Round)
            }
            // foreground grass blades rushing by (fastest layer)
            val gOff = (world * 3.4f % 0.07f) * w
            for (i in -1..16) {
                val gx = i * w * 0.07f - gOff
                val gh = h * (0.025f + hash01(1000 + i +
                    (world * 3.4f / 0.07f).toInt() * 7) * 0.03f)
                drawPath(Path().apply {
                    moveTo(gx, h); quadraticBezierTo(gx + w * 0.008f,
                        h - gh * 0.6f, gx + w * 0.02f, h - gh)
                    quadraticBezierTo(gx + w * 0.012f, h - gh * 0.5f,
                        gx + w * 0.016f, h); close()
                }, Color(0xFF0E0A06).copy(alpha = 0.9f))
            }
            // fireflies
            for (i in 0 until particleBudget(6, 16)) {
                val fx = (hash01(700 + i * 3) +
                    sin(t * 0.6f + i * 2.3f) * 0.02f) * w
                val fy = h * (0.45f + hash01(701 + i * 3) * 0.32f) +
                    sin(t * 1.3f + i * 1.9f) * h * 0.012f
                val a = 0.25f + 0.55f * (sin(t * 2.4f + i * 2.7f) * 0.5f + 0.5f)
                drawCircle(Amber.copy(alpha = a * 0.35f), 7f, Offset(fx, fy))
                drawCircle(Color(0xFFFFE9A8).copy(alpha = a), 2.4f, Offset(fx, fy))
            }
            // speed lines once it gets quick
            if (running && score >= 4) {
                for (i in 0 until 6) {
                    val ly = h * (0.30f + hash01(800 + i) * 0.42f)
                    val lx = w - ((world * 3.2f + hash01(810 + i)) % 1.2f) * w
                    drawLine(Color.White.copy(alpha = 0.13f),
                        Offset(lx, ly), Offset(lx + w * 0.09f, ly), 3f,
                        cap = StrokeCap.Round)
                }
            }
            // obstacle (big and unmistakable)
            val oh = h * 0.108f
            val ocx = obsX * w + oh * 0.48f
            when (obsKind) {
                0 -> drawFilmReel(ocx, ground, oh, rot = -world * 9f)
                1 -> drawBookStack(ocx, ground, oh)
                else -> drawClapper(ocx, ground, oh)
            }
            // particles
            particles.forEach { p ->
                val fade = 1f - p[4] / p[5]
                if (p[6] == 0f)
                    drawCircle(Color(0xFFD9C69C).copy(alpha = 0.30f * fade),
                        4f + (1f - fade) * 9f, Offset(p[0] * w, p[1] * h))
                else
                    drawCircle(Amber.copy(alpha = 0.85f * fade), 3.2f,
                        Offset(p[0] * w, p[1] * h))
            }
            // ---- the hooded owl ----
            val s = size.minDimension * 0.084f
            val bx = w * 0.24f
            val airborne = jump > 0f
            val feetY = ground - jump * h * 0.50f
            // soft shadow that shrinks as she climbs
            val shScale = 1f - jump * 1.1f
            drawOval(Color.Black.copy(alpha = 0.38f * shScale.coerceIn(0.3f, 1f)),
                Offset(bx - s * 0.72f * shScale, ground + h * 0.008f),
                Size(s * 1.44f * shScale, s * 0.24f * shScale))
            val blinkPhase = t % 3.6f
            var blink = if (blinkPhase < 0.18f)
                sin(blinkPhase / 0.18f * PI.toFloat()) else 0f
            if (landAge < 0.16f) blink = max(blink, 0.85f)
            // Jump acting, in order: crouch squash on the tap,
            // stretch through the rise, slight gather as she
            // falls, then landing squash with a small rebound.
            val visualSquash = when {
                airborne && jumpAge < 0.10f ->
                    0.85f * (1f - jumpAge / 0.10f)
                airborne && jumpAge < 0.38f ->
                    -0.62f * sin((jumpAge - 0.10f) / 0.28f *
                        PI.toFloat())
                airborne -> (-vy * 0.18f).coerceIn(-0.35f, 0.45f)
                landAge < 0.34f -> 0.95f *
                    (1f - landAge / 0.34f) *
                    cos(landAge / 0.34f * PI.toFloat() * 1.5f)
                else -> squash * 0.3f
            }
            drawOwl(
                center = Offset(bx, feetY - s * 1.08f),
                s = s,
                flap = when {
                    airborne -> sin(t * 18f)
                    running -> sin(gait)
                    else -> sin(t * 2f) * 0.15f
                },
                blink = blink.coerceIn(0f, 1f),
                look = Offset(0.85f, if (airborne) -0.55f else 0.25f),
                squash = visualSquash.coerceIn(-1f, 1f),
                airborne = airborne, t = t,
                pose = when {
                    airborne -> OwlPose.JUMP
                    running -> OwlPose.RUN
                    else -> OwlPose.HERO
                },
                gait = gait, airVel = vy)
            drawVignette(0.36f)
        }
        Box(Modifier.fillMaxSize().consumeGameGestures(
            onTap = { jumpNow() },
            onDrag = { d -> if (d.y < -0.015f) jumpNow() }))
        GameHud("SeB Runner",
            "Level ${stageFor(score, 6)} · Best $best · tap to jump",
            "★ $score")
        if (running) LevelBanner(stageFor(score, 6),
            "faster, tighter gaps")
        if (!running) Box(Modifier.fillMaxSize()
            .padding(start = 56.dp, end = 20.dp),
            contentAlignment = Alignment.Center) {
            if (over) GameOverCard("Game over — $score",
                "Best $best · the owl believes in you") { start() }
            else StartCard(Icons.Outlined.DarkMode, "SeB Runner",
                "Tap anywhere to run. Jump the film reels, book " +
                    "stacks and clapperboards. Every 6 jumps the " +
                    "level rises — faster, tighter, new obstacles!",
                "Start running") { start() }
        }
        if (running && score == 0) HintPill("Tap to jump 🦉")
    }
}

/** Poses for the one SeB owl, shared by the hub hero, Runner
 *  and Owl Glide so she is the same character everywhere. */
private enum class OwlPose { HERO, RUN, JUMP, GLIDE }

/**
 * The SeB owl, redesigned from Shehab's reference (v2.6.9,
 * third rejection — "شكل البومه زفت" + a hooded barn-owl
 * warrior, "حاجة زي كدا مثلا"): an ORIGINAL hooded barn owl in
 * that spirit, not a copy of the picture and with no sword —
 * a gold play-button clasp is her SeB insignia instead.
 *
 * Design, drawn as layered vector shapes (no bitmap, so she
 * stays crisp and size-neutral): white heart-shaped facial
 * disc with a centre ridge and fine feather chevrons, deep
 * dark almond eyes (calm and confident — no worried brows, no
 * blush, no huge cheeks, no scarf, no ear tufts), a small
 * pale beak, and a tall dark hood + cloak with folded panels,
 * warm taupe rim light and a fluttering hem/trail. Sleek
 * proportions (~2.24s tall, face ~1.0s wide) so she reads as
 * a mysterious little guardian, never a cartoon baby, and the
 * big pale face + dark hood silhouette stays readable at
 * sprite size while the folds/feathers reward hub size.
 *
 * Animation is pose-driven: RUN strides the legs/talons in
 * opposite phase with body bob, forward tilt, counter-swinging
 * folded wings and a fluttering cloak trail; JUMP tucks then
 * prepares the legs, spreads the folded wings for balance and
 * streams the cloak behind (the caller feeds crouch-squash ->
 * stretch-rise -> landing-squash through [squash]); GLIDE
 * spreads both layered wings and flaps them from the shoulder
 * with a velocity tilt; HERO stands calm with a slow breath.
 * Detail adapts to Perf.tier and sprite size: weak phones get
 * the same silhouette/face/clasp with feather/fold linework
 * dropped, so the per-frame cost stays a handful of paths.
 *
 * v2.7.0 detail pass (Shehab approved her — "البومة تمام بس
 * زوديلها تفاصيل شوية"): same proportions/silhouette/poses,
 * richer surface only — layered feather strokes on hood, face
 * disc, wings and thighs; paired shadow+highlight cloak folds
 * with a gold-trimmed hem and wrap edge; a chained, studded
 * gold clasp; iris ring + double catchlight + rim shine in the
 * eyes; segmented toes, a rear toe and curved highlighted
 * talons. Everything new is tier-gated (detail >= 1, finest
 * strokes detail == 2) except the eye catchlight and talon
 * curve, which stay at every size so she reads alive small.
 */
private fun DrawScope.drawOwl(center: Offset, s: Float, flap: Float,
    blink: Float, look: Offset, squash: Float, airborne: Boolean,
    t: Float, pose: OwlPose = OwlPose.HERO, gait: Float = 0f,
    airVel: Float = 0f) {
    val cx = center.x; val cy = center.y
    fun px(x: Float) = cx + x * s
    fun py(y: Float) = cy + y * s
    fun pt(x: Float, y: Float) = Offset(px(x), py(y))
    val detail = when {
        Perf.tier <= 0 || s < 38f -> 0
        Perf.tier == 1 || s < 58f -> 1
        else -> 2
    }
    val running = pose == OwlPose.RUN
    val gliding = pose == OwlPose.GLIDE
    val jumping = pose == OwlPose.JUMP || (airborne && !gliding)
    // Palette: warm taupe hood over a near-black cloak, ivory
    // face, SeB gold only where it earns its place (rim/clasp).
    val hoodHi = Color(0xFF6E5C48)
    val hoodMid = Color(0xFF42362A)
    val hoodDeep = Color(0xFF1E1712)
    val cloakHi = Color(0xFF4D3D2D)
    val cloakMid = Color(0xFF2D231B)
    val cloakDeep = Color(0xFF130F0C)
    val faceHi = Color(0xFFFFFBF1)
    val faceMid = Color(0xFFF4EAD8)
    val faceShade = Color(0xFFD8C3A4)
    val gold = Color(0xFFF0C25E)
    val rimCream = Color(0xFFFFE3B0)
    val eyeCol = Color(0xFF120D0A)

    val bobY = when {
        running -> sin(gait * 2f) * s * 0.030f
        gliding -> flap * s * 0.022f
        jumping -> 0f
        else -> sin(t * 1.6f) * s * 0.008f // calm hero breath
    }
    val tilt = when {
        running -> 4.5f + sin(gait) * 2.0f
        gliding -> (airVel * 15f).coerceIn(-9f, 13f)
        jumping -> (5f - airVel * 6f).coerceIn(-7f, 11f)
        else -> sin(t * 0.8f) * 0.8f
    }
    val anchor = pt(0f, if (gliding) 0.45f else 1.08f)
    withTransform({
        translate(0f, bobY)
        scale(1f + 0.14f * squash, 1f - 0.17f * squash, anchor)
        rotate(tilt, pt(0f, 0.1f))
    }) {
        // ---- cloak trail streaming behind her ----
        val trail = when {
            jumping -> 0.34f
            gliding -> 0.27f
            running -> 0.20f
            else -> 0.07f
        }
        val flutter = sin(t * 9f + gait * 1.7f) * 0.045f *
            (if (detail == 0) 0.5f else 1f)
        val flutter2 = sin(t * 7.3f + gait * 2.3f + 1.4f) * 0.055f *
            (if (detail == 0) 0.5f else 1f)
        val trailPath = Path().apply {
            moveTo(px(-0.40f), py(-0.20f))
            cubicTo(px(-0.62f - trail), py(-0.06f + flutter),
                px(-0.72f - trail), py(0.34f + flutter2),
                px(-0.58f - trail * 0.72f), py(0.70f + flutter))
            quadraticBezierTo(px(-0.40f - trail * 0.3f), py(0.86f),
                px(-0.24f), py(0.80f))
            quadraticBezierTo(px(-0.36f), py(0.30f),
                px(-0.40f), py(-0.20f))
            close()
        }
        drawPath(trailPath, Brush.linearGradient(
            listOf(cloakMid, cloakDeep),
            start = pt(-0.4f, -0.2f), end = pt(-0.9f, 0.8f)))
        drawPath(trailPath, gold.copy(alpha = 0.16f),
            style = Stroke(width = s * 0.020f))
        if (detail >= 1) {
            // two fold lines riding the flutter, each with a
            // lit edge beside its shadow so the cloth has depth
            for (i in 0..1) {
                val fx = -0.46f - i * 0.13f - trail * 0.45f
                drawPath(Path().apply {
                    moveTo(px(fx + 0.10f), py(0.02f))
                    quadraticBezierTo(px(fx), py(0.36f + flutter),
                        px(fx + 0.08f), py(0.68f + flutter2))
                }, Color.Black.copy(alpha = 0.34f),
                    style = Stroke(width = s * 0.026f,
                        cap = StrokeCap.Round))
                drawPath(Path().apply {
                    moveTo(px(fx + 0.145f), py(0.04f))
                    quadraticBezierTo(px(fx + 0.045f),
                        py(0.36f + flutter),
                        px(fx + 0.125f), py(0.66f + flutter2))
                }, rimCream.copy(alpha = 0.14f),
                    style = Stroke(width = s * 0.020f,
                        cap = StrokeCap.Round))
            }
            if (detail == 2) {
                // gold stitch ticks along the trail's hem
                for (i in 0..2) {
                    val tx = -0.52f - trail * (0.55f - i * 0.16f)
                    drawLine(gold.copy(alpha = 0.45f),
                        pt(tx, 0.62f + flutter + i * 0.055f),
                        pt(tx + 0.055f, 0.665f + flutter + i * 0.055f),
                        s * 0.018f, cap = StrokeCap.Round)
                }
            }
        }

        // ---- spread wings (Glide only; folded otherwise) ----
        if (gliding) {
            listOf(-1f, 1f).forEach { side ->
                val shoulder = pt(side * 0.36f, -0.10f)
                rotate(-side * flap * 30f, shoulder) {
                    val wing = Path().apply {
                        moveTo(shoulder.x, shoulder.y - s * 0.16f)
                        cubicTo(px(side * 0.74f), py(-0.52f),
                            px(side * 1.06f), py(-0.48f),
                            px(side * 1.16f), py(-0.12f))
                        quadraticBezierTo(px(side * 0.96f), py(-0.02f),
                            px(side * 0.92f), py(0.18f))
                        quadraticBezierTo(px(side * 0.72f), py(0.08f),
                            px(side * 0.66f), py(0.30f))
                        quadraticBezierTo(px(side * 0.48f), py(0.20f),
                            px(side * 0.38f), py(0.32f))
                        quadraticBezierTo(px(side * 0.30f), py(0.06f),
                            shoulder.x, shoulder.y - s * 0.16f)
                        close()
                    }
                    drawPath(wing, Brush.linearGradient(
                        listOf(cloakHi, cloakDeep),
                        start = shoulder, end = pt(side * 1.1f, 0.1f)))
                    drawPath(wing, rimCream.copy(alpha = 0.20f),
                        style = Stroke(width = s * 0.020f))
                    if (detail >= 1) {
                        // primary-feather separations
                        val feathers = if (detail == 2) 3 else 2
                        for (i in 0 until feathers) {
                            val fx = side * (0.58f + i * 0.17f)
                            drawPath(Path().apply {
                                moveTo(px(side * 0.42f), py(-0.08f))
                                quadraticBezierTo(px(fx), py(-0.16f),
                                    px(fx + side * 0.10f),
                                    py(0.10f + i * 0.02f))
                            }, Color.Black.copy(alpha = 0.36f),
                                style = Stroke(width = s * 0.024f,
                                    cap = StrokeCap.Round))
                            // lit barb edge beside each separation
                            drawPath(Path().apply {
                                moveTo(px(side * 0.44f), py(-0.13f))
                                quadraticBezierTo(
                                    px(fx - side * 0.03f), py(-0.20f),
                                    px(fx + side * 0.06f),
                                    py(0.05f + i * 0.02f))
                            }, rimCream.copy(alpha = 0.15f),
                                style = Stroke(width = s * 0.018f,
                                    cap = StrokeCap.Round))
                        }
                        // layered covert scallops near the shoulder
                        val rows = if (detail == 2) 2 else 1
                        for (row in 0 until rows) {
                            for (i in 0..2) {
                                val cx0 = side * (0.48f + i * 0.15f +
                                    row * 0.07f)
                                val cy0 = -0.20f + row * 0.15f +
                                    i * 0.035f
                                drawArc(
                                    Color.Black.copy(alpha = 0.30f),
                                    if (side > 0f) 15f else 105f, 60f,
                                    false,
                                    pt(cx0 - 0.085f, cy0 - 0.085f),
                                    Size(s * 0.17f, s * 0.17f),
                                    style = Stroke(
                                        width = s * 0.020f,
                                        cap = StrokeCap.Round))
                            }
                        }
                    }
                }
            }
        }

        // ---- legs + talons (stride / tuck / planted) ----
        for (leg in 0..1) {
            val near = leg == 1
            val phase = gait + leg * PI.toFloat()
            val hipX = if (near) 0.17f else -0.17f
            val foot: Offset
            val knee: Offset
            when {
                running -> {
                    val swing = sin(phase)
                    val lift = max(0f, cos(phase)) * 0.20f
                    foot = pt(hipX + swing * 0.34f, 1.08f - lift)
                    knee = pt(hipX + swing * 0.16f + 0.07f + lift * 0.35f,
                        0.90f - lift * 0.45f)
                }
                jumping -> {
                    // Rising: legs trail back. Falling: feet swing
                    // forward/down, ready for the landing squash.
                    val prep = (-airVel).coerceIn(0f, 1f)
                    val back = if (near) -0.06f else -0.30f
                    foot = pt(back + prep * 0.34f +
                        (if (near) 0.10f else 0f),
                        0.99f + prep * 0.09f + (if (near) 0.05f else 0f))
                    knee = pt(hipX - 0.10f + prep * 0.16f, 0.86f)
                }
                gliding -> {
                    foot = pt(hipX * 0.9f, 0.94f)
                    knee = pt(hipX, 0.84f)
                }
                else -> {
                    foot = pt(if (near) 0.21f else -0.21f, 1.08f)
                    knee = pt(hipX, 0.89f)
                }
            }
            val hip = pt(hipX, 0.66f)
            val legAlpha = if (near) 1f else 0.72f
            // feathered thigh, then a slim pale shin
            drawLine(cloakDeep.copy(alpha = legAlpha), hip, knee,
                s * 0.125f, cap = StrokeCap.Round)
            if (detail >= 1) {
                // layered feather scallops down the thigh
                for (i in 0..1) {
                    val f0 = 0.30f + i * 0.34f
                    val c0 = Offset(
                        hip.x + (knee.x - hip.x) * f0,
                        hip.y + (knee.y - hip.y) * f0)
                    drawArc(rimCream.copy(alpha = 0.20f * legAlpha),
                        20f, 140f, false,
                        Offset(c0.x - s * 0.055f, c0.y - s * 0.055f),
                        Size(s * 0.11f, s * 0.11f),
                        style = Stroke(width = s * 0.018f,
                            cap = StrokeCap.Round))
                }
            }
            drawLine(Color(0xFFB98A5E).copy(alpha = legAlpha),
                knee, foot, s * 0.068f, cap = StrokeCap.Round)
            if (detail == 2) {
                // scale rings on the shin
                for (i in 1..2) {
                    val f0 = i / 3f
                    val c0 = Offset(
                        knee.x + (foot.x - knee.x) * f0,
                        knee.y + (foot.y - knee.y) * f0)
                    drawLine(Color(0xFF8A6238)
                        .copy(alpha = 0.55f * legAlpha),
                        c0 + Offset(-s * 0.030f, s * 0.012f),
                        c0 + Offset(s * 0.030f, -s * 0.012f),
                        s * 0.016f, cap = StrokeCap.Round)
                }
            }
            // three toes forward + one small rear toe, each with
            // a curved dark talon (curve stays at every tier so
            // the feet read as talons even at sprite size)
            val reach = if (running || jumping) 1f else 0.8f
            for (toe in -1..1) {
                val tip = foot + Offset(
                    (0.075f + toe * 0.045f) * reach * s,
                    (0.038f + abs(toe) * 0.018f) * s)
                drawLine(Color(0xFFC79A6B).copy(alpha = legAlpha),
                    foot, tip, s * 0.042f, cap = StrokeCap.Round)
                if (detail >= 1) {
                    // toe joint knuckle
                    val mid = Offset((foot.x + tip.x) / 2,
                        (foot.y + tip.y) / 2)
                    drawCircle(Color(0xFFA87C4E)
                        .copy(alpha = 0.8f * legAlpha),
                        s * 0.020f, mid)
                }
                val talonTip = tip + Offset(0.048f * reach * s,
                    0.034f * s)
                drawPath(Path().apply {
                    moveTo(tip.x, tip.y)
                    quadraticBezierTo(
                        tip.x + 0.040f * reach * s,
                        tip.y + 0.006f * s, talonTip.x, talonTip.y)
                }, eyeCol.copy(alpha = legAlpha),
                    style = Stroke(width = s * 0.030f,
                        cap = StrokeCap.Round))
                if (detail == 2) drawLine(
                    rimCream.copy(alpha = 0.55f * legAlpha),
                    tip + Offset(0.008f * s, -0.006f * s),
                    tip + Offset(0.034f * reach * s, 0.004f * s),
                    s * 0.011f, cap = StrokeCap.Round)
            }
            if (detail >= 1) {
                // rear toe + talon, balancing the foot
                val rTip = foot + Offset(-0.055f * reach * s,
                    0.040f * s)
                drawLine(Color(0xFFC79A6B).copy(alpha = legAlpha),
                    foot, rTip, s * 0.038f, cap = StrokeCap.Round)
                drawPath(Path().apply {
                    moveTo(rTip.x, rTip.y)
                    quadraticBezierTo(rTip.x - 0.032f * s,
                        rTip.y + 0.004f * s,
                        rTip.x - 0.038f * s, rTip.y + 0.028f * s)
                }, eyeCol.copy(alpha = legAlpha),
                    style = Stroke(width = s * 0.026f,
                        cap = StrokeCap.Round))
            }
        }

        // ---- cloak torso with a fluttering pointed hem ----
        val hemWave = when {
            running -> sin(gait * 2f) * 0.030f
            jumping || gliding -> flutter
            else -> 0f
        }
        val torso = Path().apply {
            moveTo(px(-0.50f), py(-0.24f))
            cubicTo(px(-0.62f), py(0.08f), px(-0.64f), py(0.42f),
                px(-0.70f), py(0.72f + hemWave))
            lineTo(px(-0.43f), py(0.85f - hemWave))
            lineTo(px(-0.15f), py(0.76f + hemWave * 0.6f))
            lineTo(px(0.15f), py(0.86f + hemWave))
            lineTo(px(0.43f), py(0.77f - hemWave))
            lineTo(px(0.68f), py(0.71f - hemWave))
            cubicTo(px(0.62f), py(0.40f), px(0.60f), py(0.06f),
                px(0.50f), py(-0.24f))
            quadraticBezierTo(px(0f), py(-0.38f),
                px(-0.50f), py(-0.24f))
            close()
        }
        drawPath(torso, Brush.linearGradient(
            listOf(cloakHi, cloakMid, cloakDeep),
            start = pt(-0.55f, -0.3f), end = pt(0.6f, 0.85f)))
        drawPath(torso, gold.copy(alpha = 0.15f),
            style = Stroke(width = s * 0.020f))
        // crossed wrap panel under the clasp (original tailoring,
        // echoing the reference's wrap without copying it)
        drawPath(Path().apply {
            moveTo(px(-0.36f), py(-0.20f))
            lineTo(px(0.32f), py(0.36f))
            lineTo(px(0.26f), py(0.72f))
            lineTo(px(-0.24f), py(0.72f))
            lineTo(px(-0.38f), py(0.06f))
            close()
        }, Color.Black.copy(alpha = 0.15f))
        drawLine(cloakHi.copy(alpha = 0.85f), pt(-0.37f, -0.17f),
            pt(0.33f, 0.38f), s * 0.065f, cap = StrokeCap.Round)
        if (detail >= 1) {
            drawLine(Color.Black.copy(alpha = 0.40f),
                pt(-0.35f, -0.08f), pt(0.34f, 0.46f),
                s * 0.030f, cap = StrokeCap.Round)
            // gold trim riding the wrap's diagonal edge
            drawLine(gold.copy(alpha = 0.38f),
                pt(-0.345f, -0.135f), pt(0.335f, 0.415f),
                s * 0.016f, cap = StrokeCap.Round)
            // vertical cloak folds: shadow groove + lit ridge
            listOf(-0.52f, 0.54f).forEach { fx ->
                drawPath(Path().apply {
                    moveTo(px(fx - 0.045f), py(-0.02f))
                    quadraticBezierTo(px(fx * 1.08f - 0.045f),
                        py(0.34f), px(fx * 1.12f - 0.045f), py(0.68f))
                }, Color.Black.copy(alpha = 0.36f),
                    style = Stroke(width = s * 0.030f,
                        cap = StrokeCap.Round))
                drawPath(Path().apply {
                    moveTo(px(fx), py(-0.05f))
                    quadraticBezierTo(px(fx * 1.08f), py(0.34f),
                        px(fx * 1.12f), py(0.68f))
                }, rimCream.copy(alpha = 0.15f),
                    style = Stroke(width = s * 0.028f,
                        cap = StrokeCap.Round))
            }
            if (detail == 2) {
                // centre fold below the clasp + chest feather
                // scallops peeking above the waist band
                drawPath(Path().apply {
                    moveTo(px(0.02f), py(0.54f))
                    quadraticBezierTo(px(-0.01f), py(0.68f),
                        px(0.03f), py(0.80f))
                }, Color.Black.copy(alpha = 0.32f),
                    style = Stroke(width = s * 0.024f,
                        cap = StrokeCap.Round))
                for (i in 0..2) {
                    val cx0 = -0.26f + i * 0.26f
                    drawArc(Color.Black.copy(alpha = 0.28f),
                        15f, 150f, false,
                        pt(cx0 - 0.10f, 0.20f), Size(s * 0.20f,
                            s * 0.20f),
                        style = Stroke(width = s * 0.020f,
                            cap = StrokeCap.Round))
                }
            }
            // gold trim along the pointed hem, following its wave
            drawPath(Path().apply {
                moveTo(px(-0.66f), py(0.695f + hemWave))
                lineTo(px(-0.43f), py(0.825f - hemWave))
                lineTo(px(-0.15f), py(0.735f + hemWave * 0.6f))
                lineTo(px(0.15f), py(0.835f + hemWave))
                lineTo(px(0.43f), py(0.745f - hemWave))
                lineTo(px(0.64f), py(0.685f - hemWave))
            }, gold.copy(alpha = 0.42f),
                style = Stroke(width = s * 0.018f,
                    cap = StrokeCap.Round, join = StrokeJoin.Round))
            if (detail == 2) {
                // tiny diamond studs at the hem points
                listOf(-0.43f to 0.815f - hemWave,
                    0.15f to 0.825f + hemWave).forEach { (sx, sy) ->
                    drawPath(Path().apply {
                        moveTo(px(sx), py(sy - 0.035f))
                        lineTo(px(sx + 0.028f), py(sy))
                        lineTo(px(sx), py(sy + 0.035f))
                        lineTo(px(sx - 0.028f), py(sy)); close()
                    }, gold.copy(alpha = 0.85f))
                }
            }
        }
        // waist band + gold play clasp (her SeB insignia)
        drawPath(Path().apply {
            moveTo(px(-0.47f), py(0.40f))
            quadraticBezierTo(px(0f), py(0.50f), px(0.47f), py(0.40f))
        }, cloakDeep, style = Stroke(width = s * 0.095f,
            cap = StrokeCap.Round))
        if (detail >= 1) {
            // stitched gold edges on the waist band
            listOf(0.365f, 0.475f).forEach { wy ->
                drawPath(Path().apply {
                    moveTo(px(-0.45f), py(wy))
                    quadraticBezierTo(px(0f), py(wy + 0.10f),
                        px(0.45f), py(wy))
                }, gold.copy(alpha = 0.35f),
                    style = Stroke(width = s * 0.014f,
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(
                            floatArrayOf(s * 0.045f, s * 0.035f))))
            }
            // fine chain links sweeping from the clasp up
            // toward the wrap collar, both sides
            listOf(-1f, 1f).forEach { side ->
                for (i in 1..3) {
                    val f0 = i / 4f
                    val lx = 0.02f + side * 0.34f * f0
                    val ly = 0.42f - 0.34f * f0 * f0 -
                        0.10f * f0
                    drawCircle(gold.copy(alpha = 0.75f),
                        s * 0.020f, pt(lx, ly),
                        style = Stroke(width = s * 0.011f))
                }
            }
        }
        val clasp = pt(0.02f, 0.45f)
        if (detail == 2) drawGlow(clasp, s * 0.24f, gold, 0.30f)
        drawCircle(Brush.radialGradient(listOf(
            Color(0xFFFFE3B0), gold, Color(0xFF9A7226)),
            center = clasp - Offset(s * 0.04f, s * 0.04f),
            radius = s * 0.16f), s * 0.118f, clasp)
        drawCircle(cloakDeep, s * 0.084f, clasp)
        if (detail >= 1) {
            // engraved inner ring + four studs on the gold rim
            drawCircle(gold.copy(alpha = 0.55f), s * 0.072f, clasp,
                style = Stroke(width = s * 0.010f))
            if (detail == 2) for (i in 0 until 4) {
                val a = i * (PI / 2).toFloat() + 0.78f
                drawCircle(Color(0xFFFFE3B0), s * 0.014f,
                    clasp + Offset(cos(a) * s * 0.101f,
                        sin(a) * s * 0.101f))
            }
        }
        drawPath(Path().apply {
            moveTo(clasp.x - s * 0.032f, clasp.y - s * 0.052f)
            lineTo(clasp.x - s * 0.032f, clasp.y + s * 0.052f)
            lineTo(clasp.x + s * 0.062f, clasp.y)
            close()
        }, gold)
        if (detail >= 1) drawLine(
            Color(0xFFFFF3D0).copy(alpha = 0.85f),
            clasp + Offset(-s * 0.020f, -s * 0.038f),
            clasp + Offset(-s * 0.020f, s * 0.010f),
            s * 0.012f, cap = StrokeCap.Round)

        // ---- folded wing-sleeves (run / jump / hero) ----
        if (!gliding) {
            val swing = when {
                running -> sin(gait) * 11f
                jumping -> -14f + flap * 16f
                else -> 0f
            }
            // far sleeve, tucked along her right side
            val rShoulder = pt(0.43f, -0.12f)
            rotate(-swing * 0.7f, rShoulder) {
                drawPath(Path().apply {
                    moveTo(rShoulder.x, rShoulder.y)
                    quadraticBezierTo(px(0.68f), py(0.10f),
                        px(0.65f), py(0.52f))
                    quadraticBezierTo(px(0.50f), py(0.44f),
                        px(0.44f), py(0.58f))
                    quadraticBezierTo(px(0.34f), py(0.24f),
                        rShoulder.x, rShoulder.y)
                    close()
                }, Brush.linearGradient(listOf(cloakMid, cloakDeep),
                    start = rShoulder, end = pt(0.65f, 0.55f)))
                if (detail >= 1) {
                    // feather separations on the far sleeve too
                    for (i in 0..1) {
                        drawPath(Path().apply {
                            moveTo(px(0.47f), py(0.02f + i * 0.06f))
                            quadraticBezierTo(px(0.62f),
                                py(0.16f + i * 0.13f),
                                px(0.60f - i * 0.06f),
                                py(0.44f + i * 0.06f))
                        }, Color.Black.copy(alpha = 0.34f),
                            style = Stroke(width = s * 0.022f,
                                cap = StrokeCap.Round))
                    }
                }
            }
            // near wing sweeping back, counter to the stride
            val lShoulder = pt(-0.42f, -0.12f)
            rotate(swing, lShoulder) {
                val wing = Path().apply {
                    moveTo(lShoulder.x, lShoulder.y - s * 0.10f)
                    cubicTo(px(-0.66f), py(-0.16f), px(-0.78f), py(0.16f),
                        px(-0.74f), py(0.54f))
                    quadraticBezierTo(px(-0.60f), py(0.46f),
                        px(-0.57f), py(0.64f))
                    quadraticBezierTo(px(-0.46f), py(0.52f),
                        px(-0.36f), py(0.60f))
                    quadraticBezierTo(px(-0.30f), py(0.20f),
                        lShoulder.x, lShoulder.y - s * 0.10f)
                    close()
                }
                drawPath(wing, Brush.linearGradient(
                    listOf(cloakHi, cloakDeep),
                    start = lShoulder, end = pt(-0.8f, 0.55f)))
                drawPath(wing, rimCream.copy(alpha = 0.18f),
                    style = Stroke(width = s * 0.020f))
                if (detail >= 1) {
                    val feathers = if (detail == 2) 3 else 2
                    for (i in 0 until feathers) {
                        drawPath(Path().apply {
                            moveTo(px(-0.44f), py(-0.02f + i * 0.05f))
                            quadraticBezierTo(px(-0.66f),
                                py(0.12f + i * 0.14f),
                                px(-0.72f + i * 0.07f),
                                py(0.44f + i * 0.07f))
                        }, Color.Black.copy(alpha = 0.34f),
                            style = Stroke(width = s * 0.024f,
                                cap = StrokeCap.Round))
                        // lit barb edge beside each separation
                        drawPath(Path().apply {
                            moveTo(px(-0.46f), py(-0.06f + i * 0.05f))
                            quadraticBezierTo(px(-0.68f),
                                py(0.08f + i * 0.14f),
                                px(-0.74f + i * 0.07f),
                                py(0.40f + i * 0.07f))
                        }, rimCream.copy(alpha = 0.14f),
                            style = Stroke(width = s * 0.017f,
                                cap = StrokeCap.Round))
                    }
                    // covert scallop rows over the wing shoulder
                    val rows = if (detail == 2) 2 else 1
                    for (row in 0 until rows) {
                        for (i in 0..1) {
                            val cx0 = -0.52f - i * 0.13f -
                                row * 0.05f
                            val cy0 = 0.02f + row * 0.16f + i * 0.05f
                            drawArc(Color.Black.copy(alpha = 0.28f),
                                25f, 130f, false,
                                pt(cx0 - 0.075f, cy0 - 0.075f),
                                Size(s * 0.15f, s * 0.15f),
                                style = Stroke(width = s * 0.018f,
                                    cap = StrokeCap.Round))
                        }
                    }
                    // gold trim along the wing's pointed tip
                    drawPath(Path().apply {
                        moveTo(px(-0.74f), py(0.50f))
                        quadraticBezierTo(px(-0.63f), py(0.45f),
                            px(-0.58f), py(0.60f))
                    }, gold.copy(alpha = 0.40f),
                        style = Stroke(width = s * 0.016f,
                            cap = StrokeCap.Round))
                }
            }
        }

        // ---- hood: tall, soft-peaked, framing the face ----
        val hood = Path().apply {
            moveTo(px(-0.10f), py(-1.16f))
            cubicTo(px(0.26f), py(-1.14f), px(0.54f), py(-0.96f),
                px(0.62f), py(-0.58f))
            cubicTo(px(0.65f), py(-0.28f), px(0.56f), py(-0.02f),
                px(0.45f), py(0.11f))
            quadraticBezierTo(px(0f), py(-0.02f), px(-0.45f), py(0.11f))
            cubicTo(px(-0.59f), py(-0.08f), px(-0.63f), py(-0.40f),
                px(-0.57f), py(-0.74f))
            cubicTo(px(-0.50f), py(-1.00f), px(-0.32f), py(-1.12f),
                px(-0.10f), py(-1.16f))
            close()
        }
        drawPath(hood, Brush.linearGradient(
            listOf(hoodHi, hoodMid, hoodDeep),
            start = pt(-0.55f, -1.1f), end = pt(0.6f, 0.1f)))
        // shadowed hood opening the face sits inside
        drawOval(Color(0xFF0D0A08), pt(-0.50f, -1.00f),
            Size(s * 1.00f, s * 0.98f))
        if (detail >= 1) {
            // hood fold seams falling from the peak, gold
            // stitching dashed just inside each seam
            listOf(-0.38f, 0.42f).forEach { fx ->
                drawPath(Path().apply {
                    moveTo(px(fx * 0.45f), py(-1.08f))
                    quadraticBezierTo(px(fx * 1.25f), py(-0.72f),
                        px(fx * 1.18f), py(-0.18f))
                }, Color.Black.copy(alpha = 0.38f),
                    style = Stroke(width = s * 0.030f,
                        cap = StrokeCap.Round))
                drawPath(Path().apply {
                    moveTo(px(fx * 0.45f - fx.sign * 0.045f),
                        py(-1.06f))
                    quadraticBezierTo(
                        px(fx * 1.25f - fx.sign * 0.045f),
                        py(-0.72f),
                        px(fx * 1.18f - fx.sign * 0.045f),
                        py(-0.20f))
                }, gold.copy(alpha = 0.32f),
                    style = Stroke(width = s * 0.013f,
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(
                            floatArrayOf(s * 0.040f, s * 0.032f))))
            }
            if (detail == 2) {
                // fine feather strokes layered over the hood
                // crown, following its curve — texture, not fuzz
                listOf(-0.30f, -0.16f, 0.18f, 0.32f).forEach { fx ->
                    drawPath(Path().apply {
                        moveTo(px(fx), py(-1.10f + abs(fx) * 0.22f))
                        quadraticBezierTo(px(fx * 1.35f), py(-0.96f),
                            px(fx * 1.45f), py(-0.82f))
                    }, rimCream.copy(alpha = 0.16f),
                        style = Stroke(width = s * 0.016f,
                            cap = StrokeCap.Round))
                }
                listOf(-0.52f, 0.54f).forEach { fx ->
                    for (i in 0..2) {
                        drawPath(Path().apply {
                            moveTo(px(fx), py(-0.72f + i * 0.20f))
                            quadraticBezierTo(
                                px(fx + fx.sign * 0.035f),
                                py(-0.62f + i * 0.20f),
                                px(fx - fx.sign * 0.01f),
                                py(-0.54f + i * 0.20f))
                        }, Color.Black.copy(alpha = 0.30f),
                            style = Stroke(width = s * 0.018f,
                                cap = StrokeCap.Round))
                    }
                }
            }
        }
        // cinematic rim light along the hood's lit edge
        drawPath(Path().apply {
            moveTo(px(-0.47f), py(-0.88f))
            cubicTo(px(-0.34f), py(-1.04f), px(-0.12f), py(-1.10f),
                px(0.12f), py(-1.08f))
        }, rimCream.copy(alpha = 0.50f),
            style = Stroke(width = s * 0.036f, cap = StrokeCap.Round))
        drawPath(Path().apply {
            moveTo(px(0.55f), py(-0.86f))
            quadraticBezierTo(px(0.63f), py(-0.52f), px(0.55f), py(-0.14f))
        }, gold.copy(alpha = 0.22f),
            style = Stroke(width = s * 0.032f, cap = StrokeCap.Round))

        // ---- white heart-shaped barn-owl face ----
        // Slight turn toward travel in Runner, straight-on hero.
        val faceX = when {
            running || jumping -> 0.05f
            gliding -> 0.02f
            else -> 0f
        }
        fun fx(x: Float) = px(faceX + x)
        val face = Path().apply {
            moveTo(fx(0f), py(-0.87f))
            cubicTo(fx(-0.15f), py(-1.00f), fx(-0.37f), py(-1.00f),
                fx(-0.47f), py(-0.80f))
            cubicTo(fx(-0.53f), py(-0.52f), fx(-0.36f), py(-0.22f),
                fx(0f), py(-0.05f))
            cubicTo(fx(0.36f), py(-0.22f), fx(0.53f), py(-0.52f),
                fx(0.47f), py(-0.80f))
            cubicTo(fx(0.37f), py(-1.00f), fx(0.15f), py(-1.00f),
                fx(0f), py(-0.87f))
            close()
        }
        drawPath(face, Brush.verticalGradient(
            listOf(faceHi, faceMid, faceShade),
            startY = py(-1.0f), endY = py(-0.05f)))
        drawPath(face, Color(0xFFB99B72).copy(alpha = 0.70f),
            style = Stroke(width = s * 0.028f))
        if (detail >= 1) {
            // centre ridge + fine feather chevrons on the disc
            drawLine(faceShade.copy(alpha = 0.55f),
                Offset(fx(0f), py(-0.84f)), Offset(fx(0f), py(-0.46f)),
                s * 0.022f, cap = StrokeCap.Round)
            val rows = if (detail == 2) 3 else 2
            for (row in 0 until rows) {
                val ry = -0.34f + row * 0.11f
                val half = 0.30f - row * 0.07f
                listOf(-1f, 1f).forEach { side ->
                    drawPath(Path().apply {
                        moveTo(fx(side * half), py(ry))
                        quadraticBezierTo(fx(side * half * 0.55f),
                            py(ry + 0.055f), fx(side * 0.06f),
                            py(ry + 0.02f))
                    }, faceShade.copy(alpha = 0.50f),
                        style = Stroke(width = s * 0.020f,
                            cap = StrokeCap.Round))
                }
            }
            // soft cheek feather arcs sweeping toward the beak
            listOf(-1f, 1f).forEach { side ->
                drawPath(Path().apply {
                    moveTo(fx(side * 0.40f), py(-0.52f))
                    quadraticBezierTo(fx(side * 0.34f), py(-0.34f),
                        fx(side * 0.16f), py(-0.26f))
                }, faceShade.copy(alpha = 0.42f),
                    style = Stroke(width = s * 0.018f,
                        cap = StrokeCap.Round))
            }
            if (detail == 2) {
                // fine radial feather ticks just inside the
                // disc rim — the barn owl's fringed edge
                for (i in 0 until 9) {
                    val a = (0.35f + i * 0.29f) // lower 2/3 of rim
                    val ex = cos(a) * 0.44f
                    val ey = -0.55f + sin(a) * 0.40f
                    drawLine(faceShade.copy(alpha = 0.55f),
                        Offset(fx(ex * 0.90f), py(-0.55f +
                            (ey + 0.55f) * 0.90f)),
                        Offset(fx(ex), py(ey)),
                        s * 0.014f, cap = StrokeCap.Round)
                }
                // forehead feather chevrons above the ridge
                listOf(-1f, 1f).forEach { side ->
                    drawPath(Path().apply {
                        moveTo(fx(side * 0.26f), py(-0.90f))
                        quadraticBezierTo(fx(side * 0.14f),
                            py(-0.84f), fx(side * 0.05f), py(-0.86f))
                    }, faceShade.copy(alpha = 0.45f),
                        style = Stroke(width = s * 0.017f,
                            cap = StrokeCap.Round))
                }
            }
        }
        // deep dark almond eyes — calm, confident, no brows
        listOf(-1f, 1f).forEach { side ->
            val eye = Offset(fx(side * 0.20f), py(-0.62f))
            val open = (1f - blink.coerceIn(0f, 1f) * 0.90f)
            rotate(side * -7f, eye) {
                if (detail >= 1 && blink < 0.75f) {
                    // warm brown iris ring around the pupil
                    drawOval(Color(0xFF4A2E18),
                        Offset(eye.x - s * 0.085f,
                            eye.y - s * 0.060f * open),
                        Size(s * 0.17f, s * 0.12f * open))
                    drawOval(eyeCol,
                        Offset(eye.x - s * 0.064f,
                            eye.y - s * 0.046f * open),
                        Size(s * 0.128f, s * 0.092f * open))
                } else {
                    drawOval(eyeCol,
                        Offset(eye.x - s * 0.085f,
                            eye.y - s * 0.060f * open),
                        Size(s * 0.17f, s * 0.12f * open))
                }
            }
            if (blink < 0.75f) {
                // main catchlight, following her gaze — kept at
                // every tier, it is what makes her alive small
                drawCircle(rimCream.copy(alpha = 0.95f), s * 0.020f,
                    eye + Offset((look.x * 0.035f - 0.028f) * s,
                        (look.y * 0.028f - 0.032f) * s))
                if (detail >= 1) {
                    // secondary spark + golden rim shine along
                    // the eye's lower edge
                    drawCircle(Color.White.copy(alpha = 0.85f),
                        s * 0.009f,
                        eye + Offset((look.x * 0.035f - 0.012f) * s,
                            (look.y * 0.028f - 0.048f) * s))
                    drawArc(gold.copy(alpha = 0.50f), 35f, 110f,
                        false,
                        Offset(eye.x - s * 0.078f,
                            eye.y - s * 0.054f),
                        Size(s * 0.156f, s * 0.108f),
                        style = Stroke(width = s * 0.013f,
                            cap = StrokeCap.Round))
                }
                if (detail == 2) drawCircle(
                    gold.copy(alpha = 0.55f), s * 0.013f,
                    eye + Offset(s * 0.038f, s * 0.030f))
            }
            // serene upper lid line (an eyelid, never a brow)
            drawArc(Color(0xFF8A6F4D).copy(alpha = 0.55f),
                200f, 140f, false,
                Offset(eye.x - s * 0.115f, eye.y - s * 0.095f),
                Size(s * 0.23f, s * 0.17f),
                style = Stroke(width = s * 0.022f,
                    cap = StrokeCap.Round))
            if (detail >= 1) {
                // faint lower lid + three tiny lash ticks on the
                // outer corner, soft — never cartoon lashes
                drawArc(faceShade.copy(alpha = 0.65f), 25f, 130f,
                    false, Offset(eye.x - s * 0.105f,
                        eye.y - s * 0.080f),
                    Size(s * 0.21f, s * 0.155f),
                    style = Stroke(width = s * 0.016f,
                        cap = StrokeCap.Round))
                if (detail == 2) for (i in 0..2) {
                    val lx = eye.x + side * s * (0.082f + i * 0.012f)
                    val ly = eye.y - s * (0.038f - i * 0.020f)
                    drawLine(Color(0xFF8A6F4D).copy(alpha = 0.6f),
                        Offset(lx, ly),
                        Offset(lx + side * s * 0.026f,
                            ly - s * 0.014f),
                        s * 0.012f, cap = StrokeCap.Round)
                }
            }
        }
        // small pale beak, tucked into the heart's point
        drawPath(Path().apply {
            moveTo(fx(-0.055f), py(-0.42f))
            quadraticBezierTo(fx(0f), py(-0.38f), fx(0.055f), py(-0.42f))
            quadraticBezierTo(fx(0.030f), py(-0.32f), fx(0f), py(-0.27f))
            quadraticBezierTo(fx(-0.030f), py(-0.32f),
                fx(-0.055f), py(-0.42f))
            close()
        }, Brush.verticalGradient(listOf(
            Color(0xFFDCBBA2), Color(0xFF9A7260)),
            startY = py(-0.42f), endY = py(-0.27f)))
        if (detail >= 1) {
            // centre ridge, nostril dots, lit tip
            drawLine(Color(0xFF7A5744).copy(alpha = 0.65f),
                Offset(fx(0f), py(-0.40f)), Offset(fx(0f), py(-0.30f)),
                s * 0.014f, cap = StrokeCap.Round)
            listOf(-1f, 1f).forEach { side ->
                drawCircle(Color(0xFF7A5744).copy(alpha = 0.7f),
                    s * 0.010f, Offset(fx(side * 0.026f), py(-0.395f)))
            }
            drawCircle(rimCream.copy(alpha = 0.7f), s * 0.012f,
                Offset(fx(-0.014f), py(-0.315f)))
        }

        // ---- hood front flaps + overhang, over the face edges ----
        listOf(-1f, 1f).forEach { side ->
            val inner = if (side < 0f) 0.37f else 0.41f
            val flapPath = Path().apply {
                moveTo(px(side * 0.59f), py(-0.78f))
                quadraticBezierTo(px(side * inner), py(-0.88f),
                    px(side * (inner + 0.03f)), py(-0.52f))
                quadraticBezierTo(px(side * (inner + 0.05f)), py(-0.18f),
                    px(side * 0.46f), py(0.10f))
                quadraticBezierTo(px(side * 0.56f), py(-0.06f),
                    px(side * 0.62f), py(-0.40f))
                quadraticBezierTo(px(side * 0.63f), py(-0.64f),
                    px(side * 0.59f), py(-0.78f))
                close()
            }
            drawPath(flapPath, Brush.linearGradient(
                listOf(hoodMid, hoodDeep),
                start = pt(side * 0.4f, -0.85f),
                end = pt(side * 0.65f, 0.1f)))
            drawPath(Path().apply {
                moveTo(px(side * (inner + 0.02f)), py(-0.80f))
                quadraticBezierTo(px(side * (inner + 0.05f)), py(-0.45f),
                    px(side * 0.47f), py(0.04f))
            }, rimCream.copy(alpha = if (side < 0f) 0.38f else 0.18f),
                style = Stroke(width = s * 0.026f,
                    cap = StrokeCap.Round))
            if (detail == 2) {
                // feather strokes down the flap + gold studs
                // tracing its inner edge
                for (i in 0..2) {
                    drawPath(Path().apply {
                        moveTo(px(side * (inner + 0.10f)),
                            py(-0.62f + i * 0.24f))
                        quadraticBezierTo(
                            px(side * (inner + 0.14f)),
                            py(-0.52f + i * 0.24f),
                            px(side * (inner + 0.09f)),
                            py(-0.44f + i * 0.24f))
                    }, Color.Black.copy(alpha = 0.32f),
                        style = Stroke(width = s * 0.017f,
                            cap = StrokeCap.Round))
                }
                for (i in 0..2) {
                    drawCircle(gold.copy(alpha = 0.65f),
                        s * 0.013f,
                        pt(side * (inner + 0.045f),
                            -0.58f + i * 0.26f))
                }
            }
        }
        // soft hood shadow just inside the top of the disc —
        // a thin arc only, so the heart lobes stay visible
        drawPath(Path().apply {
            moveTo(px(-0.42f), py(-0.82f))
            quadraticBezierTo(px(0f), py(-1.00f), px(0.42f), py(-0.82f))
        }, hoodDeep.copy(alpha = 0.45f),
            style = Stroke(width = s * 0.045f, cap = StrokeCap.Round))
    }
}

/** Standing film reel: metallic rim, five cut-outs, hub, and a
 *  strip of film unrolling behind it on the ground. */
private fun DrawScope.drawFilmReel(cx: Float, ground: Float,
    h: Float, rot: Float) {
    val r = h / 2f; val cy = ground - r
    drawOval(Color.Black.copy(alpha = 0.35f),
        Offset(cx - r * 1.05f, ground - h * 0.035f),
        Size(r * 2.1f, h * 0.09f))
    // unrolled film strip trailing left
    val strip = Path().apply {
        moveTo(cx - r * 0.55f, ground - h * 0.10f)
        quadraticBezierTo(cx - r * 1.7f, ground - h * 0.16f,
            cx - r * 2.7f, ground - h * 0.045f)
        lineTo(cx - r * 2.7f, ground - h * 0.005f)
        quadraticBezierTo(cx - r * 1.7f, ground - h * 0.02f,
            cx - r * 0.55f, ground - h * 0.01f)
        close()
    }
    drawPath(strip, Color(0xFF1B1712))
    for (i in 0..4) {
        val fx = cx - r * (0.95f + i * 0.42f)
        drawRoundRect(Color(0xFFF3E7CF).copy(alpha = 0.75f),
            Offset(fx, ground - h * 0.085f + i * h * 0.008f),
            Size(r * 0.26f, h * 0.055f), CornerRadius(3f, 3f))
    }
    drawCircle(Brush.radialGradient(listOf(
        Color(0xFFE3BC63), Color(0xFFB8862B), Color(0xFF6B5320)),
        center = Offset(cx - r * 0.35f, cy - r * 0.35f), radius = r * 1.6f),
        r, Offset(cx, cy))
    drawCircle(Color(0xFF241B10), r * 0.84f, Offset(cx, cy))
    drawCircle(Color(0xFF3A2C16), r * 0.84f, Offset(cx, cy),
        style = Stroke(width = r * 0.05f))
    for (i in 0 until 5) {
        val ang = rot + i * (2 * PI / 5).toFloat()
        val hx = cx + cos(ang) * r * 0.50f
        val hy = cy + sin(ang) * r * 0.50f
        drawCircle(Color(0xFF0F0C08), r * 0.225f, Offset(hx, hy))
        drawCircle(Color(0xFFF3E7CF).copy(alpha = 0.16f), r * 0.225f,
            Offset(hx, hy), style = Stroke(width = r * 0.035f))
        drawLine(Color(0xFF8A6A2F).copy(alpha = 0.7f),
            Offset(cx + cos(ang) * r * 0.18f, cy + sin(ang) * r * 0.18f),
            Offset(cx + cos(ang) * r * 0.80f, cy + sin(ang) * r * 0.80f),
            r * 0.045f)
    }
    drawCircle(Brush.radialGradient(listOf(
        Color(0xFFF0C25E), Color(0xFF8A6A2F)),
        center = Offset(cx, cy), radius = r * 0.2f), r * 0.17f, Offset(cx, cy))
    drawCircle(Color(0xFF241B10), r * 0.07f, Offset(cx, cy))
    drawArc(Color.White.copy(alpha = 0.35f), 200f, 70f, false,
        Offset(cx - r * 0.92f, cy - r * 0.92f), Size(r * 1.84f, r * 1.84f),
        style = Stroke(width = r * 0.05f, cap = StrokeCap.Round))
}

/** Chunky stack of three books: spines, page blocks, gold bands,
 *  title lines and a bookmark ribbon. */
private fun DrawScope.drawBookStack(cx: Float, ground: Float, h: Float) {
    drawOval(Color.Black.copy(alpha = 0.35f),
        Offset(cx - h * 0.55f, ground - h * 0.035f),
        Size(h * 1.1f, h * 0.09f))
    val books = listOf(
        Triple(Color(0xFF7A2E2E), 1.00f, -1.6f),
        Triple(Color(0xFF2E5A6B), 0.90f, 1.4f),
        Triple(Color(0xFF3E6B3A), 0.80f, -2.4f))
    val bh = h * 0.315f
    books.forEachIndexed { i, (col, wf, tilt) ->
        val bw = h * 1.02f * wf
        val top = ground - bh * (i + 1) + i * h * 0.012f
        val left = cx - bw / 2 + (i - 1) * h * 0.02f
        rotate(tilt, Offset(cx, top + bh / 2)) {
            drawRoundRect(Brush.verticalGradient(listOf(
                col, col.copy(alpha = 0.82f))),
                Offset(left, top), Size(bw, bh),
                CornerRadius(h * 0.045f, h * 0.045f))
            // page block on top edge
            drawRoundRect(Color(0xFFF3E7CF),
                Offset(left + bw * 0.06f, top + bh * 0.06f),
                Size(bw * 0.88f, bh * 0.20f), CornerRadius(3f, 3f))
            for (ln in 0..2) drawLine(Color(0xFFC9B48A),
                Offset(left + bw * 0.10f, top + bh * (0.11f + ln * 0.055f)),
                Offset(left + bw * 0.90f, top + bh * (0.11f + ln * 0.055f)),
                1.6f)
            // spine bands + title lines on the front
            listOf(0.10f, 0.90f).forEach { fx ->
                drawLine(Amber.copy(alpha = 0.85f),
                    Offset(left + bw * fx, top + bh * 0.34f),
                    Offset(left + bw * fx, top + bh * 0.92f), h * 0.022f)
            }
            drawRoundRect(Color(0xFFF7EFDB).copy(alpha = 0.85f),
                Offset(left + bw * 0.30f, top + bh * 0.48f),
                Size(bw * 0.40f, bh * 0.13f), CornerRadius(3f, 3f))
            drawRoundRect(Color(0xFFF7EFDB).copy(alpha = 0.5f),
                Offset(left + bw * 0.38f, top + bh * 0.70f),
                Size(bw * 0.24f, bh * 0.10f), CornerRadius(3f, 3f))
            drawRoundRect(Color.Black.copy(alpha = 0.25f),
                Offset(left, top), Size(bw, bh),
                CornerRadius(h * 0.045f, h * 0.045f),
                style = Stroke(width = 2f))
        }
    }
    // bookmark ribbon spilling from the top book
    val topY = ground - bh * 3 + h * 0.024f
    drawPath(Path().apply {
        moveTo(cx + h * 0.16f, topY + bh * 0.10f)
        lineTo(cx + h * 0.27f, topY + bh * 0.10f)
        lineTo(cx + h * 0.27f, topY + bh * 1.05f)
        lineTo(cx + h * 0.215f, topY + bh * 0.88f)
        lineTo(cx + h * 0.16f, topY + bh * 1.05f)
        close()
    }, Color(0xFFB84A39))
}

/** Clapperboard: striped hinged stick held open, slate with
 *  production rows, screws and a gold hinge. */
private fun DrawScope.drawClapper(cx: Float, ground: Float, h: Float) {
    val w = h * 1.08f
    val boardH = h * 0.74f
    val barH = h * 0.15f
    val left = cx - w / 2
    val boardTop = ground - boardH
    drawOval(Color.Black.copy(alpha = 0.35f),
        Offset(cx - w * 0.55f, ground - h * 0.035f),
        Size(w * 1.1f, h * 0.09f))
    // slate body
    drawRoundRect(Brush.verticalGradient(listOf(
        Color(0xFF2E2A24), Color(0xFF171410))),
        Offset(left, boardTop), Size(w, boardH),
        CornerRadius(h * 0.05f, h * 0.05f))
    drawRoundRect(Color(0xFFF7EFDB).copy(alpha = 0.35f),
        Offset(left, boardTop), Size(w, boardH),
        CornerRadius(h * 0.05f, h * 0.05f), style = Stroke(width = 2f))
    // production rows: label block + writing lines
    for (row in 0..2) {
        val ry = boardTop + boardH * (0.16f + row * 0.28f)
        drawRoundRect(if (row == 0) Amber else Color(0xFF8A8578),
            Offset(left + w * 0.07f, ry), Size(w * 0.20f, boardH * 0.15f),
            CornerRadius(3f, 3f))
        drawRoundRect(Color(0xFFF7EFDB).copy(alpha = 0.8f),
            Offset(left + w * 0.34f, ry + boardH * 0.015f),
            Size(w * (0.52f - row * 0.10f), boardH * 0.07f),
            CornerRadius(3f, 3f))
        drawRoundRect(Color(0xFFF7EFDB).copy(alpha = 0.45f),
            Offset(left + w * 0.34f, ry + boardH * 0.10f),
            Size(w * (0.38f - row * 0.06f), boardH * 0.055f),
            CornerRadius(3f, 3f))
        if (row < 2) drawLine(Color.White.copy(alpha = 0.16f),
            Offset(left + w * 0.06f, ry + boardH * 0.24f),
            Offset(left + w * 0.94f, ry + boardH * 0.24f), 2f)
    }
    // screws
    listOf(0.06f to 0.08f, 0.94f to 0.08f, 0.06f to 0.92f,
        0.94f to 0.92f).forEach { (fx, fy) ->
        drawCircle(Color(0xFFB8B2A4), h * 0.022f,
            Offset(left + w * fx, boardTop + boardH * fy))
    }
    // striped top bar (fixed) + hinged stick (open)
    fun stripedBar(x: Float, y: Float) {
        val rect = Path().apply {
            moveTo(x, y); lineTo(x + w, y); lineTo(x + w, y + barH)
            lineTo(x, y + barH); close()
        }
        drawPath(rect, Color(0xFF171410))
        clipPath(rect) {
            var sx = x - barH
            var flip = false
            while (sx < x + w + barH) {
                if (flip) drawLine(Color(0xFFF7EFDB),
                    Offset(sx, y + barH), Offset(sx + barH * 0.9f, y),
                    barH * 0.62f)
                sx += barH * 0.62f; flip = !flip
            }
        }
        drawPath(rect, Color.Black.copy(alpha = 0.4f),
            style = Stroke(width = 2f))
    }
    stripedBar(left, boardTop - barH)
    rotate(-17f, Offset(left, boardTop - barH)) {
        stripedBar(left, boardTop - barH * 2)
    }
    drawCircle(Brush.radialGradient(listOf(
        Color(0xFFF0C25E), Color(0xFF8A6A2F)),
        center = Offset(left, boardTop - barH), radius = h * 0.07f),
        h * 0.055f, Offset(left, boardTop - barH))
    drawCircle(Color(0xFF241B10), h * 0.022f,
        Offset(left, boardTop - barH))
}

// ---- 2 · Memory Match ---------------------------------------------

@Composable
private fun MemoryGame(onScore: () -> Unit) {
    val ctx = LocalContext.current
    val faces = remember {
        listOf(
            Icons.Outlined.Movie to Color(0xFFB84A39),
            Icons.Outlined.MenuBook to Color(0xFF4A7FA5),
            Icons.Outlined.Headphones to Color(0xFF8A6BC4),
            Icons.Outlined.Tv to Color(0xFF3E6B3A),
            Icons.Outlined.LibraryMusic to Color(0xFFE08A3C),
            Icons.Outlined.AutoStories to Color(0xFFD96C8A),
            Icons.Outlined.PhotoCamera to Color(0xFF4FD1A5),
            Icons.Outlined.Mic to Color(0xFFE05252),
            Icons.Outlined.Palette to Color(0xFFF0C25E),
            Icons.Outlined.SportsEsports to Color(0xFF6EC1E4),
            Icons.Outlined.EmojiEvents to Color(0xFFFFAB91),
            Icons.Outlined.Bedtime to Color(0xFF80CBC4))
    }
    var seed by remember { mutableIntStateOf(1) }
    // Level ladder: 6 pairs -> 8 -> 10 -> 12, with a shorter
    // opening peek and quicker flip-back every level after.
    var level by remember { mutableIntStateOf(1) }
    var totalScore by remember { mutableIntStateOf(0) }
    val pairs = min(4 + level * 2, 12)
    val cols = if (pairs <= 6) 3 else 4
    val peekMs = (1950 - level * 230).coerceAtLeast(750)
    val deck = remember(seed, level) {
        val chosen = faces.take(pairs)
        (chosen + chosen).shuffled(Random(seed * 31 + 7)) }
    var open by remember(seed) { mutableStateOf<Set<Int>>(emptySet<Int>()) }
    var matched by remember(seed) { mutableStateOf<Set<Int>>(emptySet<Int>()) }
    var moves by remember(seed) { mutableIntStateOf(0) }
    var best by remember { mutableIntStateOf(ArcadeScores.best(ctx, "memory")) }
    val done = matched.size == deck.size
    val finalScore = (pairs * 40 - moves * 6 +
        (level - 1) * 60).coerceAtLeast(20)
    var preview by remember(seed) { mutableStateOf(true) }
    LaunchedEffect(seed) {
        preview = true; delay(peekMs.toLong()); preview = false
    }
    LaunchedEffect(done, seed) {
        if (done) {
            ArcadeScores.submit(ctx, "memory",
                totalScore + finalScore)
            best = ArcadeScores.best(ctx, "memory"); onScore()
        }
    }
    LaunchedEffect(open) {
        if (open.size == 2) {
            delay((680 - (level - 1) * 70).coerceAtLeast(380)
                .toLong())
            open = emptySet()
        }
    }
    val confetti = rememberInfiniteTransition(label = "confetti")
        .animateFloat(0f, 1f, infiniteRepeatable(
            tween(2800, easing = LinearEasing)), label = "fall")

    Box(Modifier.fillMaxSize().background(Color(0xFF100C09))) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.verticalGradient(listOf(
                Color(0xFF201812), Color(0xFF100C09), Color(0xFF241407))))
            drawGlow(Offset(size.width * 0.5f, size.height * 0.30f),
                size.minDimension * 0.85f, GamesStyle.accent, 0.16f)
            drawGlow(Offset(size.width * 0.9f, size.height * 0.92f),
                size.minDimension * 0.6f, Amber, 0.14f)
            drawStars(particleBudget(24, 60), seed = 41, maxYFrac = 0.7f,
                alpha = 0.45f)
            // faint concentric rings behind the grid
            val rc = Offset(size.width / 2, size.height * 0.52f)
            for (i in 1..3) drawCircle(
                Amber.copy(alpha = 0.10f - i * 0.022f),
                size.minDimension * (0.30f + i * 0.17f), rc,
                style = Stroke(width = 2f, pathEffect =
                    PathEffect.dashPathEffect(floatArrayOf(14f, 18f), i * 7f)))
            if (done) {
                val cols = listOf(Amber, Color(0xFFD96C8A),
                    Color(0xFF4A7FA5), Color(0xFF3E6B3A), Color(0xFFF7EFDB))
                for (i in 0 until particleBudget(26, 72)) {
                    val fx = hash01(900 + i * 3) * size.width
                    val fy = ((hash01(901 + i * 3) + confetti.value *
                        (0.7f + hash01(902 + i * 3) * 0.6f)) % 1.1f) *
                        size.height
                    rotate(confetti.value * 540f + i * 47f, Offset(fx, fy)) {
                        drawRoundRect(cols[i % cols.size],
                            Offset(fx - 7f, fy - 4f), Size(14f, 8f),
                            CornerRadius(2f, 2f))
                    }
                }
            }
            drawVignette(0.36f)
        }
        Box(Modifier.fillMaxSize().consumeGameGestures())
        Column(Modifier.fillMaxSize().statusBarsPadding()
            .padding(start = 18.dp, end = 18.dp, top = 74.dp, bottom = 14.dp)
            .navigationBarsPadding()) {
            Column(Modifier.weight(1f)) {
                deck.indices.chunked(cols).forEachIndexed { rowIdx, row ->
                    if (rowIdx > 0) Spacer(Modifier.height(10.dp))
                    Row(Modifier.weight(1f)) {
                        row.forEachIndexed { colIdx, idx ->
                            if (colIdx > 0) Spacer(Modifier.width(10.dp))
                            val (icon, col) = deck[idx]
                            val shown = preview || idx in open ||
                                idx in matched
                            val flip by animateFloatAsState(
                                if (shown) 1f else 0f,
                                tween(380, easing = FastOutSlowInEasing),
                                label = "flip$idx")
                            val pop by animateFloatAsState(
                                if (idx in matched) 1.035f else 1f,
                                spring(dampingRatio = 0.55f, stiffness = 380f),
                                label = "pop$idx")
                            Box(Modifier.weight(1f).fillMaxHeight()
                                .graphicsLayer {
                                    rotationY = flip * 180f
                                    cameraDistance = 14f * density
                                    scaleX = pop; scaleY = pop
                                    shadowElevation =
                                        if (idx in matched) 22f else 9f
                                    shape = RoundedCornerShape(18.dp)
                                    clip = true
                                }
                                .background(Brush.verticalGradient(
                                    if (flip > 0.5f) listOf(
                                        col.copy(alpha = 0.95f),
                                        col.copy(alpha = 0.55f))
                                    else listOf(Color(0xFF32234A),
                                        Color(0xFF1B1229))))
                                .border(
                                    if (idx in matched) 3.dp else 1.dp,
                                    if (idx in matched) Amber
                                    else if (flip > 0.5f)
                                        Color.White.copy(alpha = 0.45f)
                                    else Amber.copy(alpha = 0.4f),
                                    RoundedCornerShape(18.dp))
                                .clickable {
                                    if (preview || shown ||
                                        open.size >= 2)
                                        return@clickable
                                    val next = open + idx
                                    if (next.size == 2) {
                                        moves++
                                        val a = next.first()
                                        val b = next.last()
                                        if (deck[a].first === deck[b].first) {
                                            matched = matched + next
                                            open = emptySet()
                                        } else open = next
                                    } else open = next
                                }) {
                                if (flip > 0.5f) {
                                    // Face: art/icon only — no text label.
                                    Box(Modifier.fillMaxSize()
                                        .graphicsLayer { rotationY = 180f }) {
                                        Canvas(Modifier.fillMaxSize()) {
                                            drawGlow(center,
                                                size.minDimension * 0.62f,
                                                Color.White, 0.22f)
                                            drawCircle(
                                                Color.White.copy(alpha = 0.35f),
                                                size.minDimension * 0.36f,
                                                center, style = Stroke(
                                                    width = 2f, pathEffect =
                                                    PathEffect.dashPathEffect(
                                                        floatArrayOf(10f, 12f))))
                                            for (i in 0 until 8) {
                                                val ang = i * PI.toFloat() / 4f
                                                drawCircle(
                                                    Color.White.copy(alpha = 0.5f),
                                                    3f, center + Offset(
                                                        cos(ang) *
                                                            size.minDimension * 0.44f,
                                                        sin(ang) *
                                                            size.minDimension * 0.44f))
                                            }
                                        }
                                        Box(Modifier.align(Alignment.Center)
                                            .size(74.dp).clip(CircleShape)
                                            .background(Color.White
                                                .copy(alpha = 0.18f))
                                            .border(1.dp, Color.White
                                                .copy(alpha = 0.4f), CircleShape),
                                            contentAlignment = Alignment.Center) {
                                            Icon(icon, null, tint = Color.White,
                                                modifier = Modifier.size(42.dp))
                                        }
                                        if (idx in matched) {
                                            Box(Modifier.align(Alignment.TopEnd)
                                                .padding(8.dp).size(27.dp)
                                                .shadow(6.dp, CircleShape)
                                                .clip(CircleShape)
                                                .background(Amber),
                                                contentAlignment =
                                                    Alignment.Center) {
                                                Icon(Icons.Outlined.Check,
                                                    "Matched",
                                                    tint = Color.Black,
                                                    modifier =
                                                        Modifier.size(17.dp))
                                            }
                                        }
                                    }
                                } else {
                                    // Back: crescent moon + diamond, no text.
                                    Canvas(Modifier.fillMaxSize()) {
                                        val inset = size.minDimension * 0.07f
                                        drawRoundRect(
                                            Amber.copy(alpha = 0.45f),
                                            Offset(inset, inset),
                                            Size(size.width - inset * 2,
                                                size.height - inset * 2),
                                            CornerRadius(14f, 14f),
                                            style = Stroke(width = 1.6f))
                                        val c = center
                                        val r = size.minDimension * 0.30f
                                        drawPath(Path().apply {
                                            moveTo(c.x, c.y - r * 1.25f)
                                            lineTo(c.x + r * 1.25f, c.y)
                                            lineTo(c.x, c.y + r * 1.25f)
                                            lineTo(c.x - r * 1.25f, c.y)
                                            close()
                                        }, Amber.copy(alpha = 0.30f),
                                            style = Stroke(width = 1.8f))
                                        drawCircle(Amber.copy(alpha = 0.92f),
                                            r * 0.62f, c)
                                        drawCircle(Color(0xFF251A3D),
                                            r * 0.54f,
                                            c + Offset(r * 0.34f, -r * 0.20f))
                                        listOf(
                                            Offset(c.x + r * 0.72f,
                                                c.y - r * 0.55f),
                                            Offset(c.x - r * 0.80f,
                                                c.y + r * 0.45f),
                                            Offset(c.x + r * 0.55f,
                                                c.y + r * 0.78f)).forEach { p ->
                                            drawCircle(Amber.copy(alpha = 0.8f),
                                                3.4f, p)
                                            drawLine(Amber.copy(alpha = 0.55f),
                                                p - Offset(9f, 0f),
                                                p + Offset(9f, 0f), 1.6f)
                                            drawLine(Amber.copy(alpha = 0.55f),
                                                p - Offset(0f, 9f),
                                                p + Offset(0f, 9f), 1.6f)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Button(onClick = {
                    ArcadeScores.notePlayed(ctx)
                    level = 1; totalScore = 0; seed++
                },
                modifier = Modifier.heightIn(min = 48.dp).align(Alignment.CenterHorizontally),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Amber, contentColor = Color.Black),
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 28.dp,
                    vertical = 11.dp)) {
                Text("Restart run · Level 1",
                    fontWeight = FontWeight.SemiBold) }
        }
        GameHud("Memory Match",
            "Level $level · Moves $moves · Best $best",
            if (done) "★ ${totalScore + finalScore}"
            else "${matched.size / 2}/$pairs pairs")
        if (!done) LevelBanner(level,
            "$pairs pairs · quick peek first")
        if (done) Box(Modifier.fillMaxSize(), contentAlignment =
            Alignment.Center) {
            GameOverCard("Level $level clear! 🎉",
                "★ $finalScore · $moves moves · " +
                    "run total ★ ${totalScore + finalScore} · Best $best",
                button = "Level ${level + 1} →") {
                ArcadeScores.notePlayed(ctx)
                totalScore += finalScore; level++; seed++
            }
        }
    }
}

// ---- 3 · Reel Merge (replaces Gold Rush) ---------------------------
// Swipe-to-merge 2048 in SeB dress: every bigger tile is a new
// level, 4-tiles spawn more often as the board climbs, one-step
// undo, and the run ends only when no swipe can move anything.

private fun mergeLine(line: List<Int>): Pair<List<Int>, Int> {
    val tiles = line.filter { it > 0 }.toMutableList()
    var gained = 0; var i = 0
    while (i < tiles.size - 1) {
        if (tiles[i] == tiles[i + 1]) {
            tiles[i] *= 2; gained += tiles[i]
            tiles.removeAt(i + 1)
        }
        i++
    }
    while (tiles.size < 4) tiles.add(0)
    return tiles to gained
}

private fun mergeMove(board: List<Int>, dx: Int, dy: Int):
    Pair<List<Int>, Int> {
    val out = board.toMutableList(); var gained = 0
    for (line in 0..3) {
        val idx = (0..3).map { k ->
            when {
                dx < 0 -> line * 4 + k
                dx > 0 -> line * 4 + (3 - k)
                dy < 0 -> k * 4 + line
                else -> (3 - k) * 4 + line
            }
        }
        val (merged, g) = mergeLine(idx.map { board[it] })
        gained += g
        idx.forEachIndexed { k, cell -> out[cell] = merged[k] }
    }
    return out to gained
}

private fun mergeCanMove(board: List<Int>): Boolean {
    if (board.any { it == 0 }) return true
    for (r in 0..3) for (c in 0..3) {
        val v = board[r * 4 + c]
        if (c < 3 && board[r * 4 + c + 1] == v) return true
        if (r < 3 && board[(r + 1) * 4 + c] == v) return true
    }
    return false
}

private fun mergeTileColor(v: Int): Color = when (v) {
    2 -> Color(0xFF3E4A6B); 4 -> Color(0xFF4A7FA5)
    8 -> Color(0xFF4FD1A5); 16 -> Color(0xFF7BC96F)
    32 -> Color(0xFFF0C25E); 64 -> Color(0xFFE08A3C)
    128 -> Color(0xFFD96C4A); 256 -> Color(0xFFB84A39)
    512 -> Color(0xFFD96C8A); 1024 -> Color(0xFF9A6BC4)
    else -> Amber
}

@Composable
private fun MergeGame(onScore: () -> Unit) {
    val ctx = LocalContext.current
    var board by remember { mutableStateOf(List(16) { 0 }) }
    var score by remember { mutableIntStateOf(0) }
    var best by remember {
        mutableIntStateOf(ArcadeScores.best(ctx, "merge")) }
    var moves by remember { mutableIntStateOf(0) }
    var over by remember { mutableStateOf(false) }
    var undoBoard by remember { mutableStateOf<List<Int>?>(null) }
    var undoScore by remember { mutableIntStateOf(0) }
    var t by remember { mutableFloatStateOf(0f) }
    val swipeAcc = remember { floatArrayOf(0f, 0f) }
    val maxTile = board.maxOrNull() ?: 0
    // Level = tile tier: 16 is level 2, 32 level 3 … 2048 level 9.
    var exp = 0; var tmp = maxTile
    while (tmp > 1) { tmp /= 2; exp++ }
    val level = (exp - 2).coerceAtLeast(1)
    val nextTarget = if (maxTile < 16) 16 else maxTile * 2

    fun spawn(b: List<Int>): List<Int> {
        val empty = b.indices.filter { b[it] == 0 }
        if (empty.isEmpty()) return b
        val out = b.toMutableList()
        // Difficulty: fresh 4-tiles get likelier every level.
        var e = 0; var m = b.maxOrNull() ?: 0
        while (m > 1) { m /= 2; e++ }
        val fourChance = (0.10f +
            (e - 2).coerceAtLeast(1) * 0.02f).coerceAtMost(0.30f)
        out[empty.random()] =
            if (Random.nextFloat() < fourChance) 4 else 2
        return out
    }
    fun start() {
        score = 0; moves = 0; over = false; undoBoard = null
        board = spawn(spawn(List(16) { 0 }))
        ArcadeScores.notePlayed(ctx)
    }
    fun move(dx: Int, dy: Int) {
        if (over) return
        val (next, gained) = mergeMove(board, dx, dy)
        if (next == board) return
        undoBoard = board; undoScore = score
        score += gained; moves++
        board = spawn(next)
        if (!mergeCanMove(board)) {
            over = true
            ArcadeScores.submit(ctx, "merge", score)
            best = ArcadeScores.best(ctx, "merge"); onScore()
        }
    }
    LaunchedEffect(Unit) {
        if (board.all { it == 0 }) start()
        var last = System.nanoTime()
        while (true) {
            delay(if (Perf.tier <= 0) 50 else 33)
            val now = System.nanoTime()
            t += ((now - last) / 1e9f).coerceAtMost(0.05f); last = now
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF171408))) {
        Canvas(Modifier.fillMaxSize()) {
            drawArcadeBackdrop(Color(0xFF3A3012),
                Color(0xFF1E1808), t, 37)
        }
        // Swipe anywhere — edges included — steers the tiles.
        Box(Modifier.fillMaxSize().consumeGameGestures(
            onDrag = { d ->
                swipeAcc[0] += d.x; swipeAcc[1] += d.y
                if (abs(swipeAcc[0]) > 0.065f ||
                    abs(swipeAcc[1]) > 0.065f) {
                    if (abs(swipeAcc[0]) > abs(swipeAcc[1]))
                        move(if (swipeAcc[0] > 0) 1 else -1, 0)
                    else move(0, if (swipeAcc[1] > 0) 1 else -1)
                    swipeAcc[0] = 0f; swipeAcc[1] = 0f
                }
            }))
        Column(Modifier.fillMaxSize().statusBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 78.dp,
                bottom = 76.dp)
            .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Next tile: $nextTarget" +
                if (maxTile >= 2048) " · 2048 reached! 🎬" else "",
                color = Amber, fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().aspectRatio(1f)
                .shadow(16.dp, RoundedCornerShape(22.dp))
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xFF241B0E))
                .border(1.5.dp, Amber.copy(alpha = 0.45f),
                    RoundedCornerShape(22.dp))
                .padding(10.dp)) {
                Column(Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    for (row in 0..3) {
                        Row(Modifier.fillMaxWidth().weight(1f),
                            horizontalArrangement =
                                Arrangement.spacedBy(9.dp)) {
                            for (col in 0..3) {
                                val v = board[row * 4 + col]
                                val pop by animateFloatAsState(
                                    if (v > 0) 1f else 0.92f,
                                    spring(dampingRatio = 0.55f,
                                        stiffness = 420f),
                                    label = "tile${row * 4 + col}")
                                Box(Modifier.weight(1f).fillMaxHeight()
                                    .graphicsLayer {
                                        scaleX = pop; scaleY = pop }
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (v == 0)
                                        androidx.compose.ui.graphics.SolidColor(Color.White.copy(alpha = 0.05f))
                                    else Brush.verticalGradient(listOf(
                                        mergeTileColor(v),
                                        mergeTileColor(v)
                                            .copy(alpha = 0.55f))))
                                    .border(1.dp,
                                        if (v >= 512) Amber
                                        else Color.White
                                            .copy(alpha = 0.14f),
                                        RoundedCornerShape(14.dp)),
                                    contentAlignment =
                                        Alignment.Center) {
                                    if (v > 0) Text("$v",
                                        color = if (v >= 32)
                                            Color(0xFF241B10)
                                        else Color.White,
                                        fontSize = when {
                                            v >= 1000 -> 21.sp
                                            v >= 100 -> 25.sp
                                            else -> 29.sp },
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SebPill("Undo",
                    containerColor = GamesStyle.surface.copy(alpha = 0.9f),
                    contentColor = if (undoBoard != null) Amber
                        else Color(0xFF8A8274),
                    borderColor = if (undoBoard != null) Amber
                        else Color(0xFF5A5348),
                    icon = Icons.Outlined.Replay,
                    fontSize = 13.5.sp, minHeight = 40.dp,
                    onClick = if (undoBoard != null && !over) ({
                        board = undoBoard!!; score = undoScore
                        undoBoard = null
                    }) else null)
                SebPill("New run",
                    containerColor = GamesStyle.surface.copy(alpha = 0.9f),
                    contentColor = Amber,
                    borderColor = Amber.copy(alpha = 0.6f),
                    icon = Icons.Outlined.Refresh,
                    fontSize = 13.5.sp, minHeight = 40.dp,
                    onClick = { start() })
            }
            Spacer(Modifier.height(10.dp))
            Text("Moves $moves · biggest tile " +
                (if (maxTile > 0) "$maxTile" else "—"),
                color = TextMuted, fontSize = 12.5.sp)
        }
        GameHud("Reel Merge",
            "Level $level · Best $best · swipe to merge",
            "★ $score")
        if (!over) LevelBanner(level, "reach $nextTarget")
        if (over) Box(Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center) {
            GameOverCard("No moves left — ★ $score",
                "Biggest tile $maxTile · $moves moves · Best $best") {
                start()
            }
        }
        if (moves == 0 && !over) HintPill("Swipe anywhere to merge")
    }
}


// ---- 4 · Book Snake ------------------------------------------------

@Composable
private fun SnakeGame(onScore: () -> Unit) {
    val ctx = LocalContext.current
    val cols = 14; val rows = 23
    var snake by remember { mutableStateOf(listOf(7 to 11, 6 to 11, 5 to 11)) }
    // Smooth motion: body lerps from prevSnake to snake between
    // grid steps (0..1), so she glides instead of teleporting
    // cell to cell — the old stepped squares read as pixelated.
    var prevSnake by remember { mutableStateOf(snake) }
    var stepProg by remember { mutableFloatStateOf(1f) }
    var dir by remember { mutableStateOf(1 to 0) }
    var queue by remember { mutableStateOf<List<Pair<Int, Int>>>(emptyList()) }
    var food by remember { mutableStateOf(11 to 11) }
    var score by remember { mutableIntStateOf(0) }
    var best by remember { mutableIntStateOf(ArcadeScores.best(ctx, "snake")) }
    var running by remember { mutableStateOf(false) }
    var over by remember { mutableStateOf(false) }
    var t by remember { mutableFloatStateOf(0f) }
    // bursts: x, y (cells), vx, vy, life, maxLife
    var bursts by remember { mutableStateOf<List<FloatArray>>(emptyList()) }
    val swipeAcc = remember { floatArrayOf(0f, 0f) }
    val level = stageFor(score, 5)
    // Stone blocks join from level 3, two more per level —
    // fixed garden layout, never on the start row or first page.
    fun stonesFor(lv: Int) = listOf(3 to 5, 10 to 5, 3 to 17,
        10 to 17, 6 to 8, 7 to 14, 2 to 11, 11 to 11, 6 to 20, 7 to 2)
        .take(((lv - 2) * 2).coerceIn(0, 10)).toSet()
    val stones = remember(level) { stonesFor(level) }
    // Read score live: the step loop outlives recompositions.
    fun stepMs(): Int {
        val lv = stageFor(score, 5)
        return (175 - (lv - 1) * 14 - (score % 5) * 2)
            .coerceAtLeast(72)
    }

    fun reset() {
        snake = listOf(7 to 11, 6 to 11, 5 to 11)
        prevSnake = snake; stepProg = 1f; dir = 1 to 0
        queue = emptyList(); food = 11 to 11; score = 0
        over = false; running = true
        ArcadeScores.notePlayed(ctx)
    }
    LaunchedEffect(Unit) {
        var last = System.nanoTime()
        while (true) {
            delay(if (Perf.tier <= 0) 33 else 16)
            val now = System.nanoTime()
            val dt = ((now - last) / 1e9f).coerceAtMost(0.05f); last = now
            t += dt
            if (stepProg < 1f) {
                val stepMs = stepMs()
                stepProg = (stepProg + dt * 1000f / stepMs)
                    .coerceAtMost(1f)
            }
            if (bursts.isNotEmpty()) bursts = bursts.mapNotNull { p ->
                val q = p.copyOf(); q[4] += dt
                if (q[4] >= q[5]) null else {
                    q[0] += q[2] * dt; q[1] += q[3] * dt
                    q[3] += 2.2f * dt; q
                }
            }
        }
    }
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        while (running) {
            delay(stepMs().toLong())
            if (queue.isNotEmpty()) {
                val next = queue.first(); queue = queue.drop(1)
                if (next.first != -dir.first || next.second != -dir.second)
                    dir = next
            }
            val head = (snake.first().first + dir.first) to
                (snake.first().second + dir.second)
            prevSnake = snake; stepProg = 0f
            if (head.first !in 0 until cols || head.second !in 0 until rows ||
                head in snake || head in stonesFor(stageFor(score, 5))) {
                running = false; over = true
                bursts = List(particleBudget(8, 18)) {
                    floatArrayOf(snake.first().first + 0.5f,
                        snake.first().second + 0.5f,
                        (Random.nextFloat() - 0.5f) * 5f,
                        (Random.nextFloat() - 0.8f) * 5f,
                        0f, 0.5f + Random.nextFloat() * 0.4f)
                }
                ArcadeScores.submit(ctx, "snake", score)
                best = ArcadeScores.best(ctx, "snake"); onScore()
                break
            }
            if (head == food) {
                score++
                snake = listOf(head) + snake
                bursts = List(particleBudget(7, 16)) {
                    floatArrayOf(food.first + 0.5f, food.second + 0.5f,
                        (Random.nextFloat() - 0.5f) * 4.4f,
                        (Random.nextFloat() - 0.85f) * 4.4f,
                        0f, 0.45f + Random.nextFloat() * 0.4f)
                }
                var f: Pair<Int, Int>
                do { f = Random.nextInt(cols) to Random.nextInt(rows) }
                while (f in snake || f in stonesFor(stageFor(score, 5)))
                food = f
            } else snake = listOf(head) + snake.dropLast(1)
        }
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF081712))) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.verticalGradient(listOf(
                Color(0xFF0E2A1E), Color(0xFF081712), Color(0xFF120E08))))
            drawGlow(Offset(size.width / 2, size.height * 0.46f),
                size.minDimension * 0.85f, Color(0xFF3E6B3A), 0.22f)
            drawStars(particleBudget(16, 40), seed = 67, maxYFrac = 0.4f,
                alpha = 0.35f)
            // leaves framing the edges
            for (i in 0 until particleBudget(10, 20)) {
                val side = if (i % 2 == 0) 0f else size.width
                val ly = hash01(1300 + i * 3) * size.height
                val lr = size.minDimension *
                    (0.05f + hash01(1301 + i * 3) * 0.06f)
                rotate((if (side == 0f) -38f else 38f) +
                    sin(t * 0.9f + i) * 5f, Offset(side, ly)) {
                    drawOval(Color(0xFF1E4A2E).copy(alpha = 0.55f),
                        Offset(side - lr * 0.35f, ly - lr),
                        Size(lr * 0.7f, lr * 2f))
                    drawLine(Color(0xFF3E6B3A).copy(alpha = 0.6f),
                        Offset(side, ly - lr), Offset(side, ly + lr), 2.5f)
                }
            }
            for (i in 0 until particleBudget(5, 12)) {
                val fx = (hash01(1400 + i * 3) +
                    sin(t * 0.7f + i * 2.1f) * 0.025f) * size.width
                val fy = size.height * (0.2f + hash01(1401 + i * 3) * 0.65f)
                val a = 0.2f + 0.5f * (sin(t * 2.6f + i * 2.9f) * 0.5f + 0.5f)
                drawCircle(Amber.copy(alpha = a * 0.3f), 6.5f, Offset(fx, fy))
                drawCircle(Color(0xFFFFE9A8).copy(alpha = a), 2.2f,
                    Offset(fx, fy))
            }
            drawVignette(0.38f)
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val cell = ((maxWidth - 28.dp) / cols)
                .coerceAtMost((maxHeight - 180.dp) / rows)
            Canvas(Modifier.size(cell * cols, cell * rows)
                .align(Alignment.Center).offset(y = 20.dp)
                .shadow(18.dp, RoundedCornerShape(22.dp))
                .clip(RoundedCornerShape(22.dp))) {
                val cw = size.width / cols; val ch = size.height / rows
                // Soft book-page board: radial pool of light,
                // faint ruled lines + dot grid (no hard checker
                // squares — those read as pixels), all vector/AA.
                drawRect(Brush.radialGradient(listOf(
                    Color(0xFF163D26), Color(0xFF0A2013),
                    Color(0xFF06150C)),
                    center = Offset(size.width / 2, size.height * 0.42f),
                    radius = size.maxDimension * 0.72f))
                for (y in 1 until rows) drawLine(
                    Color(0xFF9FD8B4).copy(alpha = 0.05f),
                    Offset(cw * 0.4f, y * ch),
                    Offset(size.width - cw * 0.4f, y * ch), 1.2f,
                    cap = StrokeCap.Round)
                for (x in 0 until cols) for (y in 0 until rows)
                    drawCircle(Color.White.copy(alpha = 0.05f), 1.6f,
                        Offset((x + 0.5f) * cw, (y + 0.5f) * ch))
                drawRoundRect(Amber.copy(alpha = 0.55f),
                    Offset(1.5f, 1.5f), Size(size.width - 3f, size.height - 3f),
                    CornerRadius(22f, 22f), style = Stroke(width = 3f))
                drawRoundRect(Color.White.copy(alpha = 0.09f),
                    Offset(8f, 8f), Size(size.width - 16f, size.height - 16f),
                    CornerRadius(17f, 17f), style = Stroke(width = 1.6f))
                // stone blocks (level 3+): mossy garden stones
                stones.forEach { (sx, sy) ->
                    val sc = Offset((sx + 0.5f) * cw, (sy + 0.5f) * ch)
                    drawRoundRect(Brush.verticalGradient(listOf(
                        Color(0xFF5A6B5E), Color(0xFF33413A))),
                        Offset(sc.x - cw * 0.42f, sc.y - ch * 0.42f),
                        Size(cw * 0.84f, ch * 0.84f),
                        CornerRadius(cw * 0.22f, cw * 0.22f))
                    drawRoundRect(Color.White.copy(alpha = 0.18f),
                        Offset(sc.x - cw * 0.42f, sc.y - ch * 0.42f),
                        Size(cw * 0.84f, ch * 0.84f),
                        CornerRadius(cw * 0.22f, cw * 0.22f),
                        style = Stroke(width = 1.6f))
                    drawCircle(Color(0xFF7BC96F).copy(alpha = 0.55f),
                        cw * 0.13f,
                        sc + Offset(-cw * 0.18f, -ch * 0.20f))
                    drawCircle(Color(0xFF7BC96F).copy(alpha = 0.35f),
                        cw * 0.09f,
                        sc + Offset(cw * 0.20f, ch * 0.14f))
                }
                // glowing page to eat
                val fc = Offset((food.first + 0.5f) * cw,
                    (food.second + 0.5f) * ch)
                drawGlow(fc, cw * (0.95f + sin(t * 5f) * 0.16f), Amber, 0.5f)
                rotate(sin(t * 2.2f) * 7f, fc) {
                    drawRoundRect(Color.Black.copy(alpha = 0.35f),
                        Offset(fc.x - cw * 0.30f, fc.y - ch * 0.36f),
                        Size(cw * 0.68f, ch * 0.84f), CornerRadius(5f, 5f))
                    drawRoundRect(Brush.verticalGradient(listOf(
                        Color(0xFFFFF8E7), Color(0xFFE8D9B8))),
                        Offset(fc.x - cw * 0.34f, fc.y - ch * 0.42f),
                        Size(cw * 0.68f, ch * 0.84f), CornerRadius(4f, 4f))
                    drawPath(Path().apply {
                        moveTo(fc.x + cw * 0.14f, fc.y - ch * 0.42f)
                        lineTo(fc.x + cw * 0.34f, fc.y - ch * 0.22f)
                        lineTo(fc.x + cw * 0.14f, fc.y - ch * 0.22f)
                        close()
                    }, Color(0xFFC9B48A))
                    // red bookmark ribbon over the page edge
                    drawPath(Path().apply {
                        moveTo(fc.x - cw * 0.34f, fc.y - ch * 0.42f)
                        lineTo(fc.x - cw * 0.16f, fc.y - ch * 0.42f)
                        lineTo(fc.x - cw * 0.16f, fc.y + ch * 0.05f)
                        lineTo(fc.x - cw * 0.25f, fc.y - ch * 0.04f)
                        lineTo(fc.x - cw * 0.34f, fc.y + ch * 0.05f)
                        close()
                    }, Color(0xFFC0392B))
                    for (ln in 0..2) drawLine(
                        if (ln == 0) Amber else Color(0xFF9A8A6A),
                        Offset(fc.x - cw * 0.22f,
                            fc.y - ch * (0.12f - ln * 0.17f)),
                        Offset(fc.x + cw * 0.22f,
                            fc.y - ch * (0.12f - ln * 0.17f)), 3f,
                        cap = StrokeCap.Round)
                }
                // bursts
                bursts.forEach { p ->
                    val fade = 1f - p[4] / p[5]
                    drawCircle(Amber.copy(alpha = 0.9f * fade),
                        3.6f * fade + 1f, Offset(p[0] * cw, p[1] * ch))
                }
                // Interpolated centres: each segment glides from
                // its previous cell to its new one (ease-out), so
                // motion is continuous, never cell-hopping.
                val ease = 1f - (1f - stepProg) * (1f - stepProg)
                val centres = snake.indices.map { i ->
                    val cur = snake[i]
                    val prev = prevSnake.getOrNull(i)
                        ?: prevSnake.lastOrNull() ?: cur
                    Offset(
                        (prev.first + (cur.first - prev.first) * ease
                            + 0.5f) * cw,
                        (prev.second + (cur.second - prev.second) * ease
                            + 0.5f) * ch)
                }
                if (centres.size > 1) {
                    // Smooth ribbon through midpoints (quadratic
                    // beziers) — no angular joints at turns.
                    val ribbon = Path().apply {
                        moveTo(centres.first().x, centres.first().y)
                        for (i in 1 until centres.size - 1) {
                            val mid = Offset(
                                (centres[i].x + centres[i + 1].x) / 2,
                                (centres[i].y + centres[i + 1].y) / 2)
                            quadraticBezierTo(centres[i].x,
                                centres[i].y, mid.x, mid.y)
                        }
                        lineTo(centres.last().x, centres.last().y)
                    }
                    // glow underlay + soft trail behind the tail
                    drawPath(ribbon, Color(0xFF4FD1A5)
                        .copy(alpha = 0.20f),
                        style = Stroke(width = cw * 1.02f,
                            cap = StrokeCap.Round, join = StrokeJoin.Round))
                    centres.indices.reversed().forEach { i ->
                        val f = i.toFloat() / centres.size
                        if (i > centres.size / 2) drawCircle(
                            Color(0xFF4FD1A5)
                                .copy(alpha = 0.10f * (1f - f)),
                            cw * (0.30f + 0.35f * f), centres[i])
                    }
                    drawPath(ribbon, Brush.verticalGradient(listOf(
                        Color(0xFF7BC96F), Color(0xFF2E5A34))),
                        style = Stroke(width = cw * 0.72f,
                            cap = StrokeCap.Round, join = StrokeJoin.Round))
                    // glossy spine highlight, offset toward light
                    drawPath(ribbon, Color.White.copy(alpha = 0.20f),
                        style = Stroke(width = cw * 0.26f,
                            cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                snake.indices.reversed().forEach { i ->
                    val c = centres[i]
                    val f = 1f - i.toFloat() / (snake.size + 3)
                    val r = cw * (0.15f + 0.21f * f)
                    if (i > 0) {
                        // scale spots, alternating, soft-edged
                        drawCircle(
                            Color(0xFF8FD07E)
                                .copy(alpha = 0.35f + 0.40f * f),
                            r, c)
                        if (i % 2 == 0) drawCircle(
                            Color.White.copy(alpha = 0.22f), r * 0.36f,
                            c + Offset(-r * 0.3f, -r * 0.35f))
                        if (i % 3 == 0) drawCircle(
                            Color(0xFF1E4A2E).copy(alpha = 0.35f),
                            r * 0.42f, c + Offset(r * 0.25f, r * 0.3f))
                    }
                }
                // head: gold, eyes look where she steers, tongue flicks
                val hc = centres.first()
                val hr = cw * 0.47f
                drawGlow(hc, hr * 2.1f, Amber, 0.28f)
                drawCircle(Brush.radialGradient(listOf(
                    Color(0xFFF0C25E), Color(0xFFB8862B)),
                    center = hc - Offset(hr * 0.3f, hr * 0.3f),
                    radius = hr * 1.7f), hr, hc)
                drawOval(Color(0xFFE8C97A),
                    Offset(hc.x + dir.first * hr * 0.45f - hr * 0.42f,
                        hc.y + dir.second * hr * 0.45f - hr * 0.30f),
                    Size(hr * 0.84f, hr * 0.60f))
                if ((t % 1.7f) < 0.28f && running) {
                    val tip = hc + Offset(dir.first * hr * 1.55f,
                        dir.second * hr * 1.55f)
                    val base = hc + Offset(dir.first * hr * 0.95f,
                        dir.second * hr * 0.95f)
                    drawLine(Color(0xFFD96C8A), base, tip, 3.4f,
                        cap = StrokeCap.Round)
                    drawLine(Color(0xFFD96C8A), tip,
                        tip + Offset(dir.first * hr * 0.3f -
                            dir.second * hr * 0.22f,
                            dir.second * hr * 0.3f +
                                dir.first * hr * 0.22f), 2.6f,
                        cap = StrokeCap.Round)
                    drawLine(Color(0xFFD96C8A), tip,
                        tip + Offset(dir.first * hr * 0.3f +
                            dir.second * hr * 0.22f,
                            dir.second * hr * 0.3f -
                                dir.first * hr * 0.22f), 2.6f,
                        cap = StrokeCap.Round)
                }
                listOf(-1f, 1f).forEach { side ->
                    val eye = hc + Offset(
                        dir.first * hr * 0.28f - dir.second * side * hr * 0.42f,
                        dir.second * hr * 0.28f + dir.first * side * hr * 0.42f -
                            hr * 0.14f)
                    drawCircle(Color.White, hr * 0.26f, eye)
                    drawCircle(Color(0xFF171008), hr * 0.15f,
                        eye + Offset(dir.first * hr * 0.08f,
                            dir.second * hr * 0.08f))
                    drawCircle(Color.White, hr * 0.06f,
                        eye + Offset(-hr * 0.07f, -hr * 0.09f))
                }
            }
        }
        // Swipe anywhere — edges included — is consumed here, so
        // steering can never open the app drawer.
        Box(Modifier.fillMaxSize().consumeGameGestures(
            onTap = { if (!running) reset() },
            onDrag = { d ->
                swipeAcc[0] += d.x; swipeAcc[1] += d.y
                if (abs(swipeAcc[0]) > 0.038f ||
                    abs(swipeAcc[1]) > 0.038f) {
                    val cand = if (abs(swipeAcc[0]) > abs(swipeAcc[1]))
                        (if (swipeAcc[0] > 0) 1 else -1) to 0
                    else 0 to (if (swipeAcc[1] > 0) 1 else -1)
                    swipeAcc[0] = 0f; swipeAcc[1] = 0f
                    val last = queue.lastOrNull() ?: dir
                    if (running && queue.size < 2 &&
                        cand != last &&
                        (cand.first != -last.first ||
                            cand.second != -last.second))
                        queue = queue + cand
                }
            }))
        GameHud("Book Snake",
            "Level $level · Best $best · swipe to steer", "★ $score")
        if (running) LevelBanner(level,
            if (level >= 3) "faster · mind the stones" else "faster")
        if (!running) Box(Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center) {
            if (over) GameOverCard("Game over — $score pages",
                "Best $best · the book closes… for now") { reset() }
            else StartCard(Icons.Outlined.MenuBook, "Book Snake",
                "Swipe anywhere to steer. Eat the glowing pages — " +
                    "every 5 pages the level rises: faster, and " +
                    "stone blocks from level 3!",
                "Start") { reset() }
        }
        if (running && score == 0) HintPill("Swipe anywhere to steer 🐍")
    }
}

// ---- 5 · Reel Catch ------------------------------------------------

@Composable
private fun CatchGame(onScore: () -> Unit) {
    val ctx = LocalContext.current
    var running by remember { mutableStateOf(false) }
    var over by remember { mutableStateOf(false) }
    var score by remember { mutableIntStateOf(0) }
    var best by remember { mutableIntStateOf(ArcadeScores.best(ctx, "catch")) }
    var lives by remember { mutableIntStateOf(3) }
    var basketX by remember { mutableFloatStateOf(0.5f) }
    var tilt by remember { mutableFloatStateOf(0f) }
    var flashGold by remember { mutableFloatStateOf(0f) }
    var flashRed by remember { mutableFloatStateOf(0f) }
    var shake by remember { mutableFloatStateOf(0f) }
    var t by remember { mutableFloatStateOf(0f) }
    // items: x, y, kind (0 reel, 1 book, 2 bomb), speed, phase
    var items by remember { mutableStateOf<List<FloatArray>>(emptyList()) }
    // particles: x, y, vx, vy, life, maxLife, kind (0 gold, 1 red)
    var particles by remember { mutableStateOf<List<FloatArray>>(emptyList()) }
    val cap = particleBudget(26, 72)

    fun burst(x: Float, y: Float, n: Int, kind: Float) {
        val add = List(n) {
            floatArrayOf(x, y, (Random.nextFloat() - 0.5f) * 0.34f,
                -0.10f - Random.nextFloat() * 0.30f,
                0f, 0.45f + Random.nextFloat() * 0.45f, kind)
        }
        particles = (particles + add).takeLast(cap)
    }
    fun start() {
        score = 0; lives = 3; items = emptyList(); particles = emptyList()
        basketX = 0.5f; over = false; running = true
        ArcadeScores.notePlayed(ctx)
    }
    fun loseLife(x: Float, y: Float) {
        lives--; flashRed = 1f; shake = 15f
        burst(x, y, particleBudget(7, 15), 1f)
        if (lives <= 0) {
            running = false; over = true
            ArcadeScores.submit(ctx, "catch", score)
            best = ArcadeScores.best(ctx, "catch"); onScore()
        }
    }

    LaunchedEffect(Unit) {
        var last = System.nanoTime(); var spawn = 0f
        while (true) {
            delay(if (Perf.tier <= 0) 33 else 16)
            val now = System.nanoTime()
            val dt = ((now - last) / 1e9f).coerceAtMost(0.05f); last = now
            t += dt
            flashGold = (flashGold - dt * 3.2f).coerceAtLeast(0f)
            flashRed = (flashRed - dt * 2.4f).coerceAtLeast(0f)
            shake = (shake - dt * 60f).coerceAtLeast(0f)
            tilt += (0f - tilt) * min(1f, dt * 8f)
            if (particles.isNotEmpty()) particles =
                particles.mapNotNull { p ->
                    val q = p.copyOf(); q[4] += dt
                    if (q[4] >= q[5]) null else {
                        q[0] += q[2] * dt; q[1] += q[3] * dt
                        q[3] += 0.55f * dt; q
                    }
                }
            if (!running) continue
            spawn -= dt
            var list = items.map { it.copyOf() }
            if (spawn <= 0f) {
                val level = stageFor(score, 8)
                spawn = (0.74f - (level - 1) * 0.055f -
                    (score % 8) * 0.006f).coerceAtLeast(0.34f)
                // Level 4+: sometimes two fall at once.
                val drops = if (level >= 4 &&
                    Random.nextFloat() < 0.30f) 2 else 1
                repeat(drops) {
                    val kind = if (Random.nextFloat() <
                        (0.16f + level * 0.022f).coerceAtMost(0.34f)) 2f
                        else Random.nextInt(2).toFloat()
                    list = list + floatArrayOf(
                        0.17f + Random.nextFloat() * 0.66f, -0.05f, kind,
                        (0.31f + Random.nextFloat() * 0.17f +
                            (level - 1) * 0.035f).coerceAtMost(0.66f),
                        Random.nextFloat() * 6.28f)
                }
            }
            val kept = mutableListOf<FloatArray>()
            for (it in list) {
                it[1] += it[3] * dt
                val caught = it[1] in 0.845f..0.935f &&
                    abs(it[0] - basketX) < 0.145f
                when {
                    caught && it[2] == 2f -> loseLife(it[0], it[1])
                    caught -> {
                        score++; flashGold = 1f
                        burst(it[0], 0.885f, particleBudget(6, 13), 0f)
                    }
                    it[1] > 1.03f -> {
                        if (it[2] != 2f) loseLife(it[0], 0.97f)
                    }
                    else -> kept += it
                }
                if (!running) break
            }
            items = kept
        }
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF110C08))) {
        Canvas(Modifier.fillMaxSize().graphicsLayer {
            translationX = shake * sin(t * 72f)
        }) {
            val w = size.width; val h = size.height
            drawRect(Brush.verticalGradient(listOf(
                Color(0xFF12242E), Color(0xFF0C1A24), Color(0xFF081014))))
            drawStars(particleBudget(22, 52), seed = 3, maxYFrac = 0.55f,
                t = t, alpha = 0.5f)
            drawMoon(Offset(w * 0.5f, h * 0.14f), size.minDimension * 0.038f)
            // spotlight beams converging on the stage
            listOf(0.06f, 0.94f).forEach { fx ->
                drawPath(Path().apply {
                    moveTo(w * fx, -h * 0.02f)
                    lineTo(w * (fx + if (fx < 0.5f) 0.05f else -0.05f),
                        -h * 0.02f)
                    lineTo(w * 0.68f, h * 0.92f)
                    lineTo(w * 0.32f, h * 0.92f)
                    close()
                }, Amber.copy(alpha = 0.055f))
            }
            drawGlow(Offset(basketX * w, h * 0.90f), w * 0.34f, Amber,
                0.13f + flashGold * 0.30f)
            // stage floor
            drawRect(Brush.verticalGradient(listOf(
                Color(0xFF3A2A14), Color(0xFF1B1208))),
                Offset(0f, h * 0.925f), Size(w, h * 0.075f))
            drawLine(Amber.copy(alpha = 0.7f), Offset(0f, h * 0.925f),
                Offset(w, h * 0.925f), 3f)
            for (i in 0..8) drawLine(Color.Black.copy(alpha = 0.35f),
                Offset(w * (0.5f + (i - 4) * 0.07f), h * 0.925f),
                Offset(w * (0.5f + (i - 4) * 0.16f), h), 2.5f)
            // falling treasures
            val ir = size.minDimension * 0.046f
            items.forEach { it ->
                val cx = it[0] * w; val cy = it[1] * h
                drawGlow(Offset(cx, cy), ir * 2.1f,
                    if (it[2] == 2f) Color(0xFFB84A39) else Amber, 0.22f)
                when (it[2].toInt()) {
                    0 -> { // film reel, spinning as it falls
                        drawCircle(Brush.radialGradient(listOf(
                            Color(0xFFE3BC63), Color(0xFF8A6A2F)),
                            center = Offset(cx - ir * 0.3f, cy - ir * 0.3f),
                            radius = ir * 1.6f), ir, Offset(cx, cy))
                        drawCircle(Color(0xFF241B10), ir * 0.82f,
                            Offset(cx, cy))
                        for (a in 0 until 5) {
                            val ang = it[4] + cy / 46f +
                                a * (2 * PI / 5).toFloat()
                            drawCircle(Color(0xFF0F0C08), ir * 0.21f,
                                Offset(cx + cos(ang) * ir * 0.48f,
                                    cy + sin(ang) * ir * 0.48f))
                        }
                        drawCircle(Amber, ir * 0.16f, Offset(cx, cy))
                        drawCircle(Color(0xFF241B10), ir * 0.07f,
                            Offset(cx, cy))
                    }
                    1 -> { // book with pages + bookmark
                        rotate(sin(t * 2.4f + it[4]) * 9f, Offset(cx, cy)) {
                            drawRoundRect(Brush.verticalGradient(listOf(
                                Color(0xFF4A7FA5), Color(0xFF2E5A6B))),
                                Offset(cx - ir * 0.78f, cy - ir * 1.02f),
                                Size(ir * 1.56f, ir * 2.04f),
                                CornerRadius(ir * 0.16f, ir * 0.16f))
                            drawRoundRect(Color(0xFFF3E7CF),
                                Offset(cx + ir * 0.34f, cy - ir * 0.88f),
                                Size(ir * 0.34f, ir * 1.76f),
                                CornerRadius(3f, 3f))
                            for (ln in 0..3) drawLine(Color(0xFFC9B48A),
                                Offset(cx + ir * 0.40f,
                                    cy - ir * (0.62f - ln * 0.4f)),
                                Offset(cx + ir * 0.62f,
                                    cy - ir * (0.62f - ln * 0.4f)), 2f)
                            drawLine(Color(0xFF23404E),
                                Offset(cx - ir * 0.58f, cy - ir * 1.02f),
                                Offset(cx - ir * 0.58f, cy + ir * 1.02f),
                                ir * 0.10f)
                            drawRoundRect(Amber.copy(alpha = 0.9f),
                                Offset(cx - ir * 0.42f, cy - ir * 0.55f),
                                Size(ir * 0.62f, ir * 0.16f),
                                CornerRadius(3f, 3f))
                            drawRoundRect(Color(0xFFF7EFDB).copy(alpha = 0.75f),
                                Offset(cx - ir * 0.42f, cy - ir * 0.22f),
                                Size(ir * 0.48f, ir * 0.12f),
                                CornerRadius(3f, 3f))
                            drawPath(Path().apply {
                                moveTo(cx - ir * 0.06f, cy + ir * 0.55f)
                                lineTo(cx + ir * 0.14f, cy + ir * 0.55f)
                                lineTo(cx + ir * 0.14f, cy + ir * 1.22f)
                                lineTo(cx + ir * 0.04f, cy + ir * 1.08f)
                                lineTo(cx - ir * 0.06f, cy + ir * 1.22f)
                                close()
                            }, Color(0xFFB84A39))
                        }
                    }
                    else -> { // bomb with a sputtering fuse
                        drawCircle(Brush.radialGradient(listOf(
                            Color(0xFF4A463E), Color(0xFF171410)),
                            center = Offset(cx - ir * 0.35f, cy - ir * 0.35f),
                            radius = ir * 1.7f), ir * 0.96f, Offset(cx, cy))
                        drawCircle(Color.White.copy(alpha = 0.4f), ir * 0.24f,
                            Offset(cx - ir * 0.36f, cy - ir * 0.40f))
                        drawRoundRect(Color(0xFF6B5320),
                            Offset(cx - ir * 0.20f, cy - ir * 1.18f),
                            Size(ir * 0.40f, ir * 0.34f),
                            CornerRadius(4f, 4f))
                        val fuseTip = Offset(cx + ir * 0.42f, cy - ir * 1.42f)
                        drawPath(Path().apply {
                            moveTo(cx, cy - ir * 1.14f)
                            quadraticBezierTo(cx + ir * 0.30f, cy - ir * 1.34f,
                                fuseTip.x, fuseTip.y)
                        }, Amber, style = Stroke(width = 4f,
                            cap = StrokeCap.Round))
                        val spark = 0.7f + 0.5f * sin(t * 34f + it[4] * 7f)
                        drawGlow(fuseTip, ir * 0.55f * spark,
                            Color(0xFFE08A3C), 0.65f)
                        drawCircle(Color(0xFFFFE9A8), ir * 0.13f * spark,
                            fuseTip)
                        for (a in 0 until 6) {
                            val ang = a * PI.toFloat() / 3f + t * 9f
                            drawLine(Color(0xFFE08A3C).copy(alpha = 0.85f),
                                fuseTip, fuseTip + Offset(
                                    cos(ang) * ir * 0.34f * spark,
                                    sin(ang) * ir * 0.34f * spark), 2.6f,
                                cap = StrokeCap.Round)
                        }
                        // warning skull-ish mark
                        drawCircle(Color(0xFFF7EFDB).copy(alpha = 0.85f),
                            ir * 0.30f, Offset(cx, cy + ir * 0.08f))
                        drawCircle(Color(0xFF171410), ir * 0.10f,
                            Offset(cx - ir * 0.12f, cy))
                        drawCircle(Color(0xFF171410), ir * 0.10f,
                            Offset(cx + ir * 0.12f, cy))
                        drawRect(Color(0xFFF7EFDB).copy(alpha = 0.85f),
                            Offset(cx - ir * 0.16f, cy + ir * 0.26f),
                            Size(ir * 0.32f, ir * 0.16f))
                    }
                }
            }
            // woven basket, tilting with your drag
            val bx = basketX * w; val by = h * 0.892f
            val half = size.minDimension * 0.140f
            val bh = half * 0.82f
            drawOval(Color.Black.copy(alpha = 0.4f),
                Offset(bx - half * 1.05f, h * 0.925f),
                Size(half * 2.1f, bh * 0.34f))
            rotate(tilt, Offset(bx, by + bh * 0.4f)) {
                // handles
                listOf(-1f, 1f).forEach { side ->
                    drawArc(Color(0xFF8A6A2F), if (side < 0) 90f else 270f,
                        180f, false,
                        Offset(bx + side * half - half * 0.30f, by - bh * 0.34f),
                        Size(half * 0.60f, bh * 0.85f),
                        style = Stroke(width = half * 0.09f,
                            cap = StrokeCap.Round))
                }
                val body = Path().apply {
                    moveTo(bx - half, by)
                    lineTo(bx + half, by)
                    quadraticBezierTo(bx + half * 0.92f, by + bh * 0.8f,
                        bx + half * 0.72f, by + bh)
                    lineTo(bx - half * 0.72f, by + bh)
                    quadraticBezierTo(bx - half * 0.92f, by + bh * 0.8f,
                        bx - half, by)
                    close()
                }
                drawPath(body, Brush.verticalGradient(listOf(
                    Color(0xFFC49A4A), Color(0xFF8A6238), Color(0xFF5E4020))))
                clipPath(body) {
                    for (row in 0..3) {
                        val ry = by + bh * (0.22f + row * 0.22f)
                        drawLine(Color.Black.copy(alpha = 0.28f),
                            Offset(bx - half, ry), Offset(bx + half, ry),
                            half * 0.055f)
                        drawLine(Color(0xFFF0C25E).copy(alpha = 0.35f),
                            Offset(bx - half, ry + half * 0.05f),
                            Offset(bx + half, ry + half * 0.05f),
                            half * 0.03f)
                    }
                    for (i in -3..3) drawLine(
                        Color.Black.copy(alpha = 0.30f),
                        Offset(bx + i * half * 0.27f, by),
                        Offset(bx + i * half * 0.20f, by + bh),
                        half * 0.05f)
                }
                drawPath(body, Color.Black.copy(alpha = 0.3f),
                    style = Stroke(width = 2.5f))
                // dark opening + golden rim
                drawOval(Color(0xFF241708),
                    Offset(bx - half * 0.96f, by - bh * 0.16f),
                    Size(half * 1.92f, bh * 0.34f))
                drawRoundRect(Brush.horizontalGradient(listOf(
                    Color(0xFFB8862B), Amber, Color(0xFFB8862B))),
                    Offset(bx - half * 1.05f, by - bh * 0.13f),
                    Size(half * 2.1f, bh * 0.20f),
                    CornerRadius(bh * 0.10f, bh * 0.10f))
                if (flashGold > 0.05f)
                    drawGlow(Offset(bx, by), half * 1.7f, Amber,
                        flashGold * 0.45f)
            }
            // particles
            particles.forEach { p ->
                val fade = 1f - p[4] / p[5]
                drawCircle(
                    (if (p[6] == 0f) Amber else Color(0xFFE08A3C))
                        .copy(alpha = 0.9f * fade),
                    3.8f * fade + 1.2f, Offset(p[0] * w, p[1] * h))
            }
            // theatre curtains framing the stage
            listOf(0f, 1f).forEach { side ->
                val edgeX = side * w
                val inner = if (side == 0f) w * 0.135f else w * 0.865f
                val curtain = Path().apply {
                    moveTo(edgeX, 0f); lineTo(inner, 0f)
                    quadraticBezierTo(
                        if (side == 0f) w * 0.055f else w * 0.945f, h * 0.42f,
                        if (side == 0f) w * 0.10f else w * 0.90f, h * 0.78f)
                    quadraticBezierTo(
                        if (side == 0f) w * 0.13f else w * 0.87f, h * 0.94f,
                        inner, h)
                    lineTo(edgeX, h); close()
                }
                drawPath(curtain, Brush.horizontalGradient(listOf(
                    Color(0xFF4A1414), Color(0xFF7A2222), Color(0xFF4A1414)),
                    startX = min(edgeX, inner), endX = max(edgeX, inner)))
                for (i in 1..3) {
                    val fx = edgeX + (inner - edgeX) * i / 4f
                    drawPath(Path().apply {
                        moveTo(fx, 0f)
                        quadraticBezierTo(fx + (inner - edgeX) * 0.08f,
                            h * 0.5f, fx, h)
                    }, Color.Black.copy(alpha = 0.30f),
                        style = Stroke(width = w * 0.012f))
                }
                drawPath(Path().apply {
                    moveTo(inner, 0f)
                    quadraticBezierTo(
                        if (side == 0f) w * 0.055f else w * 0.945f, h * 0.42f,
                        if (side == 0f) w * 0.10f else w * 0.90f, h * 0.78f)
                    quadraticBezierTo(
                        if (side == 0f) w * 0.13f else w * 0.87f, h * 0.94f,
                        inner, h)
                }, Amber.copy(alpha = 0.65f),
                    style = Stroke(width = 3.5f))
            }
            // scalloped valance across the top
            val scallops = 7
            for (i in 0 until scallops) {
                val sx = i * w / scallops
                drawOval(Brush.verticalGradient(listOf(
                    Color(0xFF7A2222), Color(0xFF4A1414))),
                    Offset(sx - w * 0.01f, -h * 0.045f),
                    Size(w / scallops + w * 0.02f, h * 0.105f))
                drawArc(Amber.copy(alpha = 0.6f), 15f, 150f, false,
                    Offset(sx - w * 0.01f, -h * 0.045f),
                    Size(w / scallops + w * 0.02f, h * 0.105f),
                    style = Stroke(width = 3f))
            }
            if (flashRed > 0.02f)
                drawRect(Color(0xFFB84A39).copy(alpha = flashRed * 0.20f))
            drawVignette(0.34f)
        }
        Box(Modifier.fillMaxSize().consumeGameGestures(
            onDown = { p -> basketX = p.x.coerceIn(0.14f, 0.86f) },
            onDrag = { d ->
                basketX = (basketX + d.x).coerceIn(0.14f, 0.86f)
                tilt = (d.x * 900f).coerceIn(-15f, 15f)
            }))
        GameHud("Reel Catch",
            "Level ${stageFor(score, 8)} · " +
                "${"♥".repeat(lives.coerceAtLeast(0))} · Best $best",
            "★ $score")
        if (running) LevelBanner(stageFor(score, 8),
            "faster falls, more bombs")
        if (!running) Box(Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center) {
            if (over) GameOverCard("Game over — $score",
                "Best $best · curtain call! 🎬") { start() }
            else StartCard(Icons.Outlined.Movie, "Reel Catch",
                "Drag anywhere to move the basket. Catch reels " +
                    "and books, dodge bombs — every 8 catches the " +
                    "level rises: faster, more bombs!",
                "Start") { start() }
        }
        if (running && score == 0) HintPill("Drag anywhere to move 🧺")
    }
}

// ---- shared helpers for games 6–10 --------------------------------

/** A library title + its already-cached poster (disk/memory only,
 *  never network — Poster.cached cannot touch the internet). */
private data class PosterPick(val title: String, val year: Int?,
    val bmp: Bitmap?, val classic: Boolean = false)

/** Curated real classics, fully offline (code-drawn studio art).
 *  Used to top up Puzzle/Quiz when the filtered library is thin,
 *  so a game never has to reach for a random device clip. */
private val ARCADE_CLASSICS = listOf(
    "Casablanca" to 1942, "Citizen Kane" to 1941,
    "Seven Samurai" to 1954, "Vertigo" to 1958,
    "The Godfather" to 1972, "Alien" to 1979,
    "The Shawshank Redemption" to 1994, "Pulp Fiction" to 1994,
    "Spirited Away" to 2001, "Amelie" to 2001,
    "Oldboy" to 2003, "The Dark Knight" to 2008,
    "Inception" to 2010, "Whiplash" to 2014,
    "Coco" to 2017, "Parasite" to 2019)

/** A library video that passed the arcade film filter.
 *  [needsPoster] = duration unknown, so a cached poster is the
 *  only metadata evidence strong enough to let it in. */
private data class ArcadeFilm(val title: String, val year: Int?,
    val type: String, val needsPoster: Boolean)

/**
 * THE arcade film filter — the only gate between the raw device
 * scan and every game that picks library films (Poster Puzzle,
 * Cine Quiz; no other game reads the library). scanVideos is
 * deliberately unfiltered, so screen recordings
 * ("screen-20261213-200702"), camera/chat clips and hash-named
 * downloads used to surface as quiz answers. They never can now:
 * a pick must be a real film/series with a proper cleaned title
 * AND a duration/metadata threshold —
 *  · junk names/paths (screen*, VID_/IMG_/PXL_/camera/WhatsApp/
 *    Telegram/TikTok…, date-stamps, UUID/hash filenames) rejected
 *    outright, whatever their duration or poster;
 *  · movies: ≥20 min (short clips/trailers out); unknown duration
 *    only with a cached poster as metadata evidence;
 *  · series episodes (parsed SxxE with a proper show title) may
 *    run under 20 min, but not under 5 (clips are not episodes);
 *  · the cleaned title itself must read like a title: letters,
 *    not digits/date/hash soup ("1917" survives only with a
 *    different release year proving it is a title, not a stamp).
 */
private fun arcadeFilm(v: VideoItem): ArcadeFilm? {
    val base = v.name.substringBeforeLast('.').trim()
    val low = base.lowercase()
    val where = (v.path + "/" + v.folder).lowercase()
    // Camera / chat / recorder folders are never a film library.
    val junkPath = listOf("dcim", "camera", "screenshots",
        "screenrecord", "screen record", "screen-record",
        "screen_recording", "screen recordings", "whatsapp",
        "telegram", "instagram", "tiktok", "snapchat",
        "downloaded videos", "video captures", "screen captures")
    if (junkPath.any { where.contains(it) }) return null
    // Recorder / camera / chat filename shapes, prefix or token.
    val junkName = listOf(
        // screen-20261213-200702, screenrecord_…, Screen Recording…
        // (separator+digit, so a real "Screen Test" title survives)
        Regex("^screen([ _.-]*\\d|record|capture|cast|" +
            "[ _.-](recording|capture|cast))"),
        Regex("^(vid|img|pxl|mov|dsc|dscn|gopr|scr|cam)([ _.-]|\\d)"),
        Regex("^vid-\\d{8}-wa\\d+"),          // WhatsApp video
        Regex("^(whatsapp|telegram|instagram|tiktok|snapchat)"),
        // Camera_01 / Recording 12, but not "Camera Obscura"
        Regex("^(camera|recording|record|capture)([ _.-]*\\d|$)"),
        Regex("^screencast"),
        Regex("^wa\\d{4,}"),                   // WhatsApp media id
        Regex("^\\d{4}[-_]\\d{2}[-_]\\d{2}"),  // 2026-12-13_…
        Regex("^\\d{8}[-_]\\d{6}"),            // 20261213_200702
        Regex("^\\d{12,}"),                    // bare timestamp
        Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-" +
            "[0-9a-f]{4}-[0-9a-f]{12}$"),      // UUID
        Regex("^[0-9a-f]{16,}$"),              // hex hash
        Regex("^(video|movie|film|clip|download|file|untitled)" +
            "([ _.-]*\\d*)?$"))
    if (junkName.any { it.containsMatchIn(low) }) return null
    if (low.contains("screenrecord") || low.contains("whatsapp") ||
        low.contains("screen recording")) return null
    // Random-hash filename: one long spaceless alphanumeric token
    // mixing letters+digits ("a3f9k2…x7") is not a film title.
    if (!base.contains(' ') && base.length >= 16 &&
        base.all { it.isLetterOrDigit() || it == '-' || it == '_' } &&
        base.any { it.isDigit() } && base.any { it.isLetter() } &&
        v.year == null) return null

    val episode = v.isEpisode && v.season != null && v.episode != null
    val title = (if (episode) v.show!! else v.title).trim()
        .replace(Regex("\\s+"), " ")
    if (title.length < 2) return null
    if (title.none { it.isLetter() }) {
        // Pure-number titles exist ("1917") but only a different
        // release year proves this is one, not a date stamp.
        val asYear = title.toIntOrNull()
        if (asYear == null || v.year == null || v.year == asYear)
            return null
    }
    // Digit/date soup after cleaning ("20261213 200702") is junk;
    // real titles are mostly letters.
    val letters = title.count { it.isLetter() }
    val digits = title.count { it.isDigit() }
    if (digits > 0 && letters > 0 && digits > letters) return null
    if (Regex("(?i)^((screen|vid|img|camera|recording)" +
            "[ _.-]*\\d|whatsapp)").containsMatchIn(title)) return null

    val minMs = if (episode) 5 * 60_000L else 20 * 60_000L
    val needsPoster = when {
        v.durationMs >= minMs -> false
        // Unknown duration (some MKVs): a cached poster for this
        // exact cleaned title is enough metadata evidence;
        // checked in loadPosterPicks, dropped without one.
        v.durationMs <= 0L -> true
        else -> return null // known short clip: never a game film
    }
    return ArcadeFilm(title, v.year,
        if (episode) "series" else "movie", needsPoster)
}

/** Own-library posters for Puzzle/Quiz, fully offline. Only
 *  [arcadeFilm]-approved titles can appear; cached-poster picks
 *  fill the game first, poster-less real films only top it up,
 *  and callers pad any remaining slots from [ARCADE_CLASSICS]. */
private suspend fun loadPosterPicks(ctx: Context,
    max: Int): List<PosterPick> = withContext(Dispatchers.IO) {
    runCatching {
        val seen = HashSet<String>()
        val films = ArrayList<ArcadeFilm>()
        for (v in scanVideos(ctx)) {
            val film = arcadeFilm(v) ?: continue
            if (!seen.add(film.title.lowercase())) continue
            films.add(film)
        }
        // Shuffle first so poster checks sample the whole library,
        // not just the newest downloads; cap the disk lookups so
        // weak phones stay snappy.
        val withPoster = ArrayList<PosterPick>()
        val without = ArrayList<PosterPick>()
        var checks = 0
        for (film in films.shuffled()) {
            if (withPoster.size >= max) break
            if (checks >= 80) break
            checks++
            val bmp = runCatching {
                Poster.cached(ctx, film.type, film.title, film.year)
            }.getOrNull()
            when {
                bmp != null -> withPoster.add(
                    PosterPick(film.title, film.year, bmp))
                // Unknown-duration films without a poster have no
                // metadata evidence left: drop, never guess.
                !film.needsPoster -> without.add(
                    PosterPick(film.title, film.year, null))
            }
        }
        (withPoster + without).take(max)
    }.getOrDefault(emptyList())
}

/** Rich code-drawn "studio poster" (2:3-ish art in a w×h box at
 *  origin): gradient sky, moon/sun, layered mountains or skyline,
 *  a lone figure silhouette, gold frame + title bars. Used when
 *  no cached library poster exists — no network, no SeB labels. */
private fun DrawScope.drawPosterArt(seed: Int, w: Float, h: Float) {
    val palettes = listOf(
        Color(0xFF1D1B36) to Color(0xFFB84A39),
        Color(0xFF0E2A2E) to Color(0xFFF0C25E),
        Color(0xFF2A1230) to Color(0xFFD96C8A),
        Color(0xFF12203A) to Color(0xFF4A7FA5),
        Color(0xFF2E1E0E) to Color(0xFFE08A3C),
        Color(0xFF14261A) to Color(0xFF8AB86B))
    val (sky, accent) = palettes[((seed % palettes.size) +
        palettes.size) % palettes.size]
    drawRect(Brush.verticalGradient(listOf(sky,
        accent.copy(alpha = 0.55f), Color(0xFF120E08))),
        Offset.Zero, Size(w, h))
    for (i in 0 until 26) {
        drawCircle(Color.White.copy(alpha =
            0.25f + hash01(seed * 31 + i) * 0.45f),
            1.2f + hash01(seed * 31 + i + 50) * 1.8f,
            Offset(hash01(seed * 31 + i + 100) * w,
                hash01(seed * 31 + i + 150) * h * 0.5f))
    }
    // moon / sun disc with halo
    val mx = w * (0.28f + hash01(seed * 7) * 0.44f)
    val my = h * (0.20f + hash01(seed * 7 + 1) * 0.14f)
    val mr = w * (0.13f + hash01(seed * 7 + 2) * 0.07f)
    drawGlow(Offset(mx, my), mr * 3.2f, accent, 0.4f)
    drawCircle(Brush.radialGradient(listOf(
        Color(0xFFFFF8E7), accent), center = Offset(mx, my),
        radius = mr * 1.4f), mr, Offset(mx, my))
    if (seed % 3 == 0) // crescent bite
        drawCircle(sky.copy(alpha = 0.92f), mr * 0.82f,
            Offset(mx + mr * 0.45f, my - mr * 0.25f))
    // layered ridges / skyline
    for (layer in 0..2) {
        val base = h * (0.58f + layer * 0.11f)
        val col = Color.Black.copy(alpha = 0.28f + layer * 0.22f)
        if (seed % 2 == 0) {
            val path = Path().apply {
                moveTo(0f, h); lineTo(0f, base)
                var x = 0f
                while (x <= w) {
                    lineTo(x, base - (sin(x / w * (4f + layer) +
                        seed + layer * 2.2f) * 0.5f + 0.5f) * h * 0.13f)
                    x += w / 16f
                }
                lineTo(w, h); close()
            }
            drawPath(path, col)
        } else {
            var x = 0f; var i = 0
            while (x < w) {
                val bw = w * (0.10f + hash01(seed + layer * 40 + i) * 0.09f)
                val bh = h * (0.10f + hash01(seed + layer * 40 + i + 9) *
                    (0.16f - layer * 0.03f))
                drawRect(col, Offset(x, base + h * 0.14f - bh),
                    Size(bw * 0.88f, bh + h * 0.2f))
                if (layer == 2) for (wy in 0..3) {
                    if (hash01(seed + i * 13 + wy) > 0.5f)
                        drawRect(Amber.copy(alpha = 0.75f),
                            Offset(x + bw * 0.2f, base - bh +
                                h * (0.03f + wy * 0.035f)),
                            Size(bw * 0.16f, h * 0.014f))
                }
                x += bw; i++
            }
        }
    }
    // lone figure silhouette on the ridge (cape + head)
    val fx = w * (0.34f + hash01(seed * 11) * 0.32f)
    val fy = h * 0.72f; val fh = h * 0.17f
    drawPath(Path().apply {
        moveTo(fx, fy - fh)
        quadraticBezierTo(fx + fh * 0.30f, fy - fh * 0.55f,
            fx + fh * 0.34f, fy)
        lineTo(fx - fh * 0.34f, fy)
        quadraticBezierTo(fx - fh * 0.30f, fy - fh * 0.55f, fx, fy - fh)
        close()
    }, Color(0xFF0A0806))
    drawCircle(Color(0xFF0A0806), fh * 0.13f, Offset(fx, fy - fh * 1.08f))
    drawGlow(Offset(fx, fy - fh * 0.5f), fh * 0.9f, accent, 0.18f)
    // title bars + gold frame (poster furniture, no text needed)
    drawRoundRect(Color(0xFFF7EFDB).copy(alpha = 0.92f),
        Offset(w * 0.16f, h * 0.855f), Size(w * 0.68f, h * 0.030f),
        CornerRadius(h * 0.015f, h * 0.015f))
    drawRoundRect(accent.copy(alpha = 0.9f),
        Offset(w * 0.30f, h * 0.905f), Size(w * 0.40f, h * 0.018f),
        CornerRadius(h * 0.009f, h * 0.009f))
    drawRect(Amber.copy(alpha = 0.65f), Offset(w * 0.03f, h * 0.02f),
        Size(w * 0.94f, h * 0.96f), style = Stroke(width = w * 0.008f))
}

/** Designed backdrop shared by the new games: deep gradient,
 *  twin glows, twinkling stars, vignette. */
private fun DrawScope.drawArcadeBackdrop(c1: Color, c2: Color,
    t: Float, seed: Int) {
    drawRect(Brush.verticalGradient(listOf(c1, c2,
        GamesStyle.cardBottom)))
    drawGlow(Offset(size.width * 0.82f, size.height * 0.12f),
        size.minDimension * 0.65f, GamesStyle.accent, 0.20f)
    drawGlow(Offset(size.width * 0.10f, size.height * 0.84f),
        size.minDimension * 0.55f, c1, 0.35f)
    drawStars(particleBudget(24, 60), seed = seed, maxYFrac = 0.62f, t = t)
    drawVignette(0.36f)
}

/** Draw a poster bitmap centre-cropped into the current canvas. */
private fun DrawScope.drawPosterBitmap(bmp: Bitmap, alpha: Float = 1f) {
    val target = size.width / size.height
    val srcRatio = bmp.width.toFloat() / bmp.height
    var sw = bmp.width; var sh = bmp.height
    if (srcRatio > target) sw = (bmp.height * target).toInt()
        .coerceIn(1, bmp.width)
    else sh = (bmp.width / target).toInt().coerceIn(1, bmp.height)
    drawImage(bmp.asImageBitmap(),
        srcOffset = IntOffset((bmp.width - sw) / 2, (bmp.height - sh) / 2),
        srcSize = IntSize(sw, sh),
        dstOffset = IntOffset.Zero,
        dstSize = IntSize(size.width.toInt().coerceAtLeast(1),
            size.height.toInt().coerceAtLeast(1)),
        alpha = alpha)
}

// ---- 6 · Poster Puzzle: sliding puzzle from your own posters ------

/** Hints per puzzle game and the points each one costs. */
private const val PUZZLE_HINT_COST = 30

/** Puzzle score: the old 20-point floor applies to play alone,
 *  then hint costs come off the top — a hint always deducts,
 *  it can never hide inside the floor. */
private fun puzzleScore(moves: Int, seconds: Int, hintsUsed: Int): Int =
    max(0, max(20, 320 - moves * 4 - seconds * 2) -
        hintsUsed * PUZZLE_HINT_COST)

/** One 3×3 slice of the puzzle poster (cached bitmap centre-
 *  cropped to the board's 0.72 ratio, else studio art), drawn
 *  into the current canvas. [alpha] < 1 renders the hint ghost. */
private fun DrawScope.drawPosterTile(pick: PosterPick?, artSeed: Int,
    tile: Int, alpha: Float = 1f) {
    val tc = tile % 3; val tr = tile / 3
    val bmp = pick?.bmp
    if (bmp != null) {
        val target = 0.72f
        val sr = bmp.width.toFloat() / bmp.height
        var sw = bmp.width; var sh = bmp.height
        if (sr > target) sw = (bmp.height * target)
            .toInt().coerceIn(1, bmp.width)
        else sh = (bmp.width / target)
            .toInt().coerceIn(1, bmp.height)
        drawImage(bmp.asImageBitmap(),
            srcOffset = IntOffset((bmp.width - sw) / 2 + sw * tc / 3,
                (bmp.height - sh) / 2 + sh * tr / 3),
            srcSize = IntSize((sw / 3).coerceAtLeast(1),
                (sh / 3).coerceAtLeast(1)),
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(size.width.toInt().coerceAtLeast(1),
                size.height.toInt().coerceAtLeast(1)),
            alpha = alpha)
    } else {
        withTransform({
            translate(-tc * size.width, -tr * size.height)
        }) {
            // Studio art has no alpha knob: fade via a veil after.
            drawPosterArt(artSeed, size.width * 3, size.height * 3)
        }
        if (alpha < 1f) drawRect(
            Color(0xFF120C10).copy(alpha = 1f - alpha))
    }
}

@Composable
private fun PuzzleGame(onScore: () -> Unit) {
    val ctx = LocalContext.current
    var seed by remember { mutableIntStateOf(0) }
    // Level ladder: deeper legal shuffle, fewer hints, richer
    // score — clearing a poster climbs instead of resetting.
    var level by remember { mutableIntStateOf(1) }
    var totalScore by remember { mutableIntStateOf(0) }
    val maxHints = (4 - level).coerceIn(1, 3)
    var pick by remember { mutableStateOf<PosterPick?>(null) }
    var loading by remember { mutableStateOf(true) }
    var started by remember { mutableStateOf(false) }
    var tiles by remember { mutableStateOf((0..8).toList()) }
    var moves by remember { mutableIntStateOf(0) }
    var seconds by remember { mutableIntStateOf(0) }
    var done by remember { mutableStateOf(false) }
    var best by remember { mutableIntStateOf(ArcadeScores.best(ctx, "puzzle")) }
    var t by remember { mutableFloatStateOf(0f) }
    // Hints: max 3 per game, each -30 (see puzzleScore). A hint
    // marks one misplaced tile and ghosts it at its home cell
    // for a couple of seconds; hintKey restarts that peek and
    // the floating "-30" animation on every use.
    var hintsUsed by remember { mutableIntStateOf(0) }
    var hintTile by remember { mutableStateOf<Int?>(null) }
    var hintFrom by remember { mutableStateOf<Int?>(null) }
    var hintKey by remember { mutableIntStateOf(0) }
    val hintCostAnim = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val artSeed = remember(seed) { Random.nextInt(10000) }
    val hintsLeft = maxHints - hintsUsed
    val finalScore = puzzleScore(moves, seconds, hintsUsed) +
        (level - 1) * 80

    LaunchedEffect(seed) {
        loading = true; done = false; started = false
        moves = 0; seconds = 0
        hintsUsed = 0; hintTile = null; hintFrom = null
        hintCostAnim.snapTo(1f)
        // Filtered library first; a curated classic (studio art)
        // when the library has no real film to offer.
        pick = loadPosterPicks(ctx, 1).firstOrNull()
            ?: ARCADE_CLASSICS.random().let { (title, year) ->
                PosterPick(title, year, null, classic = true) }
        // Shuffle by legal slides from solved => always solvable.
        val board = (0..8).toMutableList(); var blank = 8
        repeat(35 + level * 35) {
            val opts = listOf(blank - 3, blank + 3, blank - 1, blank + 1)
                .filter { it in 0..8 && (it / 3 == blank / 3 || it % 3 == blank % 3) }
            val next = opts.random()
            board[blank] = board[next]; board[next] = 8; blank = next
        }
        if (board == (0..8).toList()) { board[7] = 8; board[8] = 7 }
        tiles = board; loading = false
    }
    LaunchedEffect(started, done) {
        while (started && !done) { delay(1000); seconds++ }
    }
    LaunchedEffect(Unit) {
        var last = System.nanoTime()
        while (true) {
            delay(if (Perf.tier <= 0) 50 else 33)
            val now = System.nanoTime()
            t += ((now - last) / 1e9f).coerceAtMost(0.05f); last = now
        }
    }
    // The hint ghost fades on its own; a newer hint (hintKey++)
    // or any slide supersedes the old peek.
    LaunchedEffect(hintKey) {
        if (hintKey == 0) return@LaunchedEffect
        delay(2400)
        hintTile = null; hintFrom = null
    }
    fun useHint() {
        if (!started || done || loading) return
        if (hintsUsed >= maxHints || hintTile != null) return
        val blank = tiles.indexOf(8)
        val misplaced = (0..7).filter { tiles.indexOf(it) != it }
        if (misplaced.isEmpty()) return
        // Most useful tile first: one that can slide straight
        // home into the moon, else one that can move right now,
        // else the earliest misplaced tile.
        fun movable(tile: Int): Boolean {
            val at = tiles.indexOf(tile)
            return (at / 3 == blank / 3 && abs(at - blank) == 1) ||
                (at % 3 == blank % 3 && abs(at - blank) == 3)
        }
        val tile = misplaced.firstOrNull { it == blank && movable(it) }
            ?: misplaced.firstOrNull { movable(it) }
            ?: misplaced.first()
        hintsUsed++
        hintTile = tile; hintFrom = tiles.indexOf(tile); hintKey++
        scope.launch {
            hintCostAnim.snapTo(0f)
            hintCostAnim.animateTo(1f, tween(1400,
                easing = FastOutSlowInEasing))
        }
    }
    fun tapTile(i: Int) {
        if (!started || done || loading) return
        val blank = tiles.indexOf(8)
        val adjacent = (i / 3 == blank / 3 && abs(i - blank) == 1) ||
            (i % 3 == blank % 3 && abs(i - blank) == 3)
        if (!adjacent) return
        val board = tiles.toMutableList()
        board[blank] = board[i]; board[i] = 8
        tiles = board; moves++
        // Positions changed: the hint peek would point at stale
        // cells, so it ends with the slide it guided.
        hintTile = null; hintFrom = null
        if (board == (0..8).toList()) {
            done = true
            ArcadeScores.submit(ctx, "puzzle",
                totalScore + puzzleScore(moves, seconds,
                    hintsUsed) + (level - 1) * 80)
            best = ArcadeScores.best(ctx, "puzzle"); onScore()
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF120B08))) {
        Canvas(Modifier.fillMaxSize()) {
            drawArcadeBackdrop(Color(0xFF241611), Color(0xFF160F0B), t, 61)
        }
        Box(Modifier.fillMaxSize().consumeGameGestures())
        Column(Modifier.fillMaxSize().statusBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 74.dp, bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment =
                Alignment.CenterVertically) {
                // tiny target preview
                Box(Modifier.width(46.dp).aspectRatio(0.72f)
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.dp, Amber.copy(alpha = 0.6f),
                        RoundedCornerShape(8.dp))) {
                    Canvas(Modifier.fillMaxSize()) {
                        val bmp = pick?.bmp
                        if (bmp != null) drawPosterBitmap(bmp)
                        else drawPosterArt(artSeed, size.width, size.height)
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(pick?.title ?: "Studio poster",
                        color = TextMain, fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text(when {
                        loading -> "Finding a poster from your library…"
                        pick?.bmp != null -> "From your library" +
                            (pick?.year?.let { " · $it" } ?: "")
                        pick?.classic == true -> "Classic pick" +
                            (pick?.year?.let { " · $it" } ?: "") +
                            " · studio art"
                        pick != null -> "From your library" +
                            (pick?.year?.let { " · $it" } ?: "") +
                            " · studio art"
                        else -> "Studio art · add films for your posters"
                    }, color = TextMuted, fontSize = 12.sp, maxLines = 1)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Schedule, null, tint = Amber,
                        modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(5.dp))
                    SebLabel("$seconds s", color = Amber, fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.height(14.dp))
            // the board
            Box(Modifier.fillMaxWidth(0.92f).weight(1f, fill = false)
                .aspectRatio(0.72f)
                .shadow(16.dp, RoundedCornerShape(18.dp))
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF120C10))
                .border(1.dp,
                    if (done) Amber else GoldBorder, RoundedCornerShape(18.dp))
                .padding(6.dp)) {
                Column(Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    for (row in 0..2) {
                        Row(Modifier.fillMaxWidth().weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            for (col in 0..2) {
                                val idx = row * 3 + col
                                val tile = tiles[idx]
                                val home = tile == idx
                                // Hint peek: this cell holds the
                                // hinted tile, or is its home.
                                val hintSource = hintTile != null &&
                                    idx == hintFrom
                                val hintHome = hintTile != null &&
                                    idx == hintTile
                                val pulse = 0.55f + 0.45f *
                                    sin(t * 6f).toFloat()
                                Box(Modifier.weight(1f).fillMaxHeight()
                                    .clip(RoundedCornerShape(10.dp))
                                    .border(
                                        if (hintSource || hintHome) 2.5.dp
                                        else 1.dp,
                                        when {
                                            hintSource -> Color(0xFFE58BB1)
                                                .copy(alpha = pulse)
                                            hintHome -> Amber
                                                .copy(alpha = pulse)
                                            home && tile != 8 -> Amber
                                                .copy(alpha = 0.55f)
                                            else -> Color.White
                                                .copy(alpha = 0.10f)
                                        },
                                        RoundedCornerShape(10.dp))
                                    .clickable { tapTile(idx) }) {
                                    Canvas(Modifier.fillMaxSize()) {
                                        if (tile == 8) {
                                            drawRect(Color(0xFF1E161C))
                                            drawMoon(Offset(size.width / 2,
                                                size.height / 2),
                                                size.minDimension * 0.16f)
                                        } else {
                                            drawPosterTile(pick, artSeed,
                                                tile)
                                            if (home) drawRect(
                                                Amber.copy(alpha = 0.10f))
                                        }
                                        if (hintHome) {
                                            // Ghost peek: the correct
                                            // slice, translucent, in
                                            // the cell it belongs to.
                                            drawPosterTile(pick, artSeed,
                                                idx, alpha = 0.55f)
                                            drawRect(Amber.copy(
                                                alpha = 0.16f * pulse))
                                        }
                                        if (hintSource) drawRect(
                                            Color(0xFFE58BB1).copy(
                                                alpha = 0.20f * pulse))
                                    }
                                    if (hintSource) Icon(
                                        Icons.Outlined.Lightbulb, null,
                                        tint = Amber,
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(3.dp).size(17.dp))
                                    if (hintHome) SebLabel("here",
                                        color = Amber, fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .clip(RoundedCornerShape(50))
                                            .background(Color.Black
                                                .copy(alpha = 0.55f))
                                            .padding(horizontal = 7.dp,
                                                vertical = 2.dp))
                                }
                            }
                        }
                    }
                }
                if (done) Canvas(Modifier.fillMaxSize()) {
                    // celebratory gold sparks
                    for (i in 0 until particleBudget(18, 44)) {
                        val px = hash01(i * 3 + seed) * size.width
                        val py = ((hash01(i * 3 + 1) +
                            t * 0.12f * (0.5f + hash01(i))) % 1f) * size.height
                        drawCircle(Amber.copy(alpha = 0.75f),
                            2.5f + hash01(i * 7) * 3f, Offset(px, py))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Moves $moves · ★ $finalScore",
                        color = TextMain, fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text("Fewer moves + faster = more points",
                        color = TextMuted, fontSize = 12.sp,
                        maxLines = 1)
                }
                // Hint button: cost + remaining count always
                // visible, dots mirror the counter.
                val hintEnabled = started && !done &&
                    hintsLeft > 0 && hintTile == null
                Column(horizontalAlignment =
                    Alignment.CenterHorizontally) {
                    Box(Modifier.clip(RoundedCornerShape(50))
                        .background(if (hintEnabled)
                            Amber.copy(alpha = 0.20f)
                            else Color.White.copy(alpha = 0.06f))
                        .border(1.dp, if (hintEnabled)
                            Amber.copy(alpha = 0.75f)
                            else Color.White.copy(alpha = 0.14f),
                            RoundedCornerShape(50))
                        .clickable(enabled = hintEnabled) { useHint() }
                        .padding(horizontal = 15.dp, vertical = 9.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Lightbulb, null,
                                tint = if (hintEnabled) Amber else TextMuted,
                                modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            SebLabel(when {
                                hintsLeft <= 0 -> "No hints left"
                                hintTile != null -> "Hint showing…"
                                else -> "Hint · −$PUZZLE_HINT_COST ★"
                            }, color = if (hintEnabled) Amber else TextMuted,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("●".repeat(hintsLeft) +
                        "○".repeat(hintsUsed) +
                        "  $hintsLeft/$maxHints hints left",
                        color = TextMuted, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
        // Animated hint cost: a big "-30 ★" pops, floats up and
        // fades over the board every time a hint is bought.
        if (hintCostAnim.value < 1f) {
            val p = hintCostAnim.value
            Text("−$PUZZLE_HINT_COST ★", color = Color(0xFFE58BB1),
                fontSize = 34.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.Center)
                    .graphicsLayer {
                        alpha = (1f - p).coerceIn(0f, 1f)
                        translationY = -90f * p
                        val s = 0.7f + 0.5f * sin(
                            (p * PI).toFloat()).coerceAtLeast(0f)
                        scaleX = s; scaleY = s
                    }
                    .shadow(10.dp, RoundedCornerShape(50))
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xF0140F08))
                    .border(1.dp, Color(0xFFE58BB1).copy(alpha = 0.7f),
                        RoundedCornerShape(50))
                    .padding(horizontal = 18.dp, vertical = 8.dp))
        }
        GameHud("Poster Puzzle",
            "Level $level · Best $best · 💡 $hintsLeft/$maxHints hints",
            if (done) "★ ${totalScore + finalScore}"
            else "🧩 $moves")
        if (started && !done) LevelBanner(level,
            "deeper shuffle · $maxHints hints")
        if (!started || done) Box(Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center) {
            if (done) GameOverCard(
                "Level $level complete! ★ $finalScore",
                "$moves moves · $seconds s" +
                    (if (hintsUsed > 0) " · $hintsUsed hint" +
                        (if (hintsUsed > 1) "s" else "") +
                        " (−${hintsUsed * PUZZLE_HINT_COST} ★)" else "") +
                    " · run ★ ${totalScore + finalScore} · Best $best",
                button = "Level ${level + 1} →") {
                totalScore += finalScore; level++; seed++
            }
            else StartCard(Icons.Outlined.Extension, "Poster Puzzle",
                "Your own library poster in nine sliding tiles. " +
                    "Clear it to level up — deeper shuffle, fewer " +
                    "hints ($maxHints now, −$PUZZLE_HINT_COST ★ each).",
                if (loading) "Loading…" else "Start",
                loading = loading) {
                if (!loading) {
                    started = true; ArcadeScores.notePlayed(ctx)
                }
            }
        }
    }
}

// ---- 7 · Cine Quiz: guess the blurred poster -----------------------
// Rounds/distractors come only from loadPosterPicks (arcadeFilm-
// filtered library films) topped up with ARCADE_CLASSICS — a
// screen recording or camera clip can never be an answer.

@Composable
private fun QuizGame(onScore: () -> Unit) {
    val ctx = LocalContext.current
    var seed by remember { mutableIntStateOf(0) }
    var rounds by remember { mutableStateOf<List<PosterPick>>(emptyList()) }
    var pool by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var started by remember { mutableStateOf(false) }
    var round by remember { mutableIntStateOf(0) }
    var score by remember { mutableIntStateOf(0) }
    var streak by remember { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf<String?>(null) }
    var timeLeft by remember { mutableIntStateOf(20) }
    var done by remember { mutableStateOf(false) }
    var best by remember { mutableIntStateOf(ArcadeScores.best(ctx, "quiz")) }
    var t by remember { mutableFloatStateOf(0f) }
    val totalRounds = 8
    // Level rises every two films: blurrier, less time, and
    // the year hint retires after level 2.
    val level = stageFor(round, 2)
    val roundSeconds = (20 - (level - 1) * 4).coerceAtLeast(8)
    val current = rounds.getOrNull(round)
    val choices = remember(round, seed, rounds) {
        val cur = rounds.getOrNull(round) ?: return@remember emptyList()
        val others = (pool + ARCADE_CLASSICS.map { it.first })
            .distinctBy { it.lowercase() }
            .filter { !it.equals(cur.title, ignoreCase = true) }
            .shuffled().take(3)
        (others + cur.title).shuffled()
    }
    // pixelated (blurred) copy of the current poster
    val blurred = remember(current?.title, round, level) {
        current?.bmp?.let { bmp ->
            runCatching {
                val px = (18 - level * 3).coerceAtLeast(6)
                Bitmap.createScaledBitmap(bmp, px,
                    (px * bmp.height / bmp.width).coerceIn(4, 28),
                    true)
            }.getOrNull()
        }
    }
    LaunchedEffect(seed) {
        loading = true; done = false; started = false
        round = 0; score = 0; streak = 0; picked = null
        // Extra picks beyond the rounds feed the distractor pool.
        val picks = loadPosterPicks(ctx, totalRounds * 3)
        pool = picks.map { it.title }
        // A round needs a REAL poster: the answer is a blurred
        // image, and a curated classic with no poster drew abstract
        // art plus "?" - unguessable, and Shehab called it exactly
        // that ("خليه ميهبدش"). No padding, ever: fewer honest
        // rounds beat invented ones.
        rounds = picks.filter { it.bmp != null }
            .take(totalRounds)
            .shuffled()
        loading = false
    }
    LaunchedEffect(Unit) {
        var last = System.nanoTime()
        while (true) {
            delay(if (Perf.tier <= 0) 50 else 33)
            val now = System.nanoTime()
            t += ((now - last) / 1e9f).coerceAtMost(0.05f); last = now
        }
    }
    fun answer(choice: String?) {
        if (picked != null || current == null || done) return
        picked = choice ?: ""
        if (choice == current.title) {
            streak++
            score += 100 + timeLeft * 5 + (streak - 1) * 20 +
                (level - 1) * 40 // level bonus
        } else streak = 0
    }
    fun next() {
        if (round + 1 >= rounds.size) {
            done = true
            ArcadeScores.submit(ctx, "quiz", score)
            best = ArcadeScores.best(ctx, "quiz"); onScore()
        } else {
            round++; picked = null
            timeLeft = (20 - (stageFor(round, 2) - 1) * 4)
                .coerceAtLeast(8)
        }
    }
    LaunchedEffect(started, round, picked, done) {
        if (!started || done || picked != null) return@LaunchedEffect
        timeLeft = roundSeconds
        while (timeLeft > 0 && picked == null) {
            delay(1000); if (picked == null) timeLeft--
        }
        if (picked == null && started && !done) answer(null)
    }
    // Honest empty state (Shehab 2026-12-16): three real posters
    // minimum, or no game at all. Nothing is invented.
    if (!loading && rounds.size < 3) {
        Box(Modifier.fillMaxSize().background(SebSpec.BgTop),
            contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                drawArcadeBackdrop(SebSpec.SurfaceHi,
                    SebSpec.BgMid, t, 71)
            }
            SebEmptyState(
                title = "Cine Quiz needs posters",
                body = "It needs at least 3 films with posters in your " +
                    "library. Scan your library, then come back.",
                icon = Icons.Outlined.Quiz,
                modifier = Modifier.padding(horizontal = GamesStyle.margin))
        }
        return
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF0F0D09))) {
        Canvas(Modifier.fillMaxSize()) {
            drawArcadeBackdrop(Color(0xFF1E1B12), Color(0xFF14110C), t, 71)
        }
        Box(Modifier.fillMaxSize().consumeGameGestures())
        Column(Modifier.fillMaxSize().statusBarsPadding()
            .padding(start = 22.dp, end = 22.dp, top = 76.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            // poster card: blurred -> sharp reveal on answer
            Box(Modifier.fillMaxWidth(0.54f).aspectRatio(0.72f)
                .shadow(16.dp, RoundedCornerShape(18.dp))
                .clip(RoundedCornerShape(18.dp))
                .border(1.dp, Amber.copy(alpha = 0.55f),
                    RoundedCornerShape(18.dp))) {
                Canvas(Modifier.fillMaxSize()) {
                    val bmp = current?.bmp
                    when {
                        bmp != null && picked == null && blurred != null ->
                            drawPosterBitmap(blurred)
                        bmp != null -> drawPosterBitmap(bmp)
                        else -> {
                            drawPosterArt((current?.title?.hashCode() ?: 7),
                                size.width, size.height)
                            if (picked == null) {
                                // frosted veil over studio art
                                drawRect(Brush.verticalGradient(listOf(
                                    Color(0xFF101820).copy(alpha = 0.72f),
                                    Color(0xFF101820).copy(alpha = 0.45f))))
                                for (i in 0 until 5)
                                    drawCircle(Color.White.copy(alpha = 0.10f),
                                        size.width * (0.16f + i * 0.05f),
                                        Offset(size.width *
                                            (0.2f + hash01(i * 3 + round) * 0.6f),
                                            size.height *
                                            (0.2f + hash01(i * 5) * 0.55f)))
                            }
                        }
                    }
                    if (picked == null) drawVignette(0.3f)
                }
                if (picked == null && started) Text("?",
                    color = Color.White.copy(alpha = 0.9f), fontSize = 54.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.align(Alignment.Center))
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "Level $level · Round " +
                    "${min(round + 1, totalRounds)}/$totalRounds" +
                    (if (level <= 2)
                        current?.year?.let { " · $it" } ?: ""
                    else "") +
                    (if (streak >= 2) " · 🔥 $streak streak" else "") +
                    (if (picked == null && started) " · ${timeLeft}s left" else ""),
                color = TextMuted, fontSize = 13.sp)
            Spacer(Modifier.height(10.dp))
            choices.forEach { choice ->
                val isCorrect = choice == current?.title
                val bg = when {
                    picked == null -> Card
                    isCorrect -> Color(0xFF2E5A34)
                    choice == picked -> Color(0xFF6B2A24)
                    else -> Card.copy(alpha = 0.55f)
                }
                Row(Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(GamesStyle.radiusRow))
                    .background(bg)
                    .border(1.dp,
                        if (picked != null && isCorrect)
                            GamesStyle.accent else GamesStyle.accentLine,
                        RoundedCornerShape(GamesStyle.radiusRow))
                    .clickable(enabled = picked == null && started) {
                        answer(choice)
                    }
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(choice, color = TextMain, fontSize = 15.5.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f), maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    if (picked != null && isCorrect)
                        Icon(Icons.Outlined.CheckCircle, null, tint = Amber,
                            modifier = Modifier.size(20.dp))
                    else if (picked == choice)
                        Icon(Icons.Outlined.Cancel, null,
                            tint = Color(0xFFE08A7A),
                            modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.height(9.dp))
            }
            if (picked != null && !done) {
                Text(if (picked == current?.title) "Correct!"
                    else if (picked == "") "Time! It was ${current?.title}"
                    else "It was ${current?.title}",
                    color = Amber, fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                Button(modifier = Modifier.heightIn(min = 48.dp), onClick = { next() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GamesStyle.accent,
                        contentColor = GamesStyle.onAccent),
                    shape = RoundedCornerShape(GamesStyle.radiusAction),
                    contentPadding = PaddingValues(
                        horizontal = 28.dp, vertical = 11.dp)) {
                    SebLabel(if (round + 1 >= rounds.size) "See score"
                        else "Next film", fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold)
                }
            }
        }
        GameHud("Cine Quiz",
            "Level $level · Best $best · name that film", "★ $score")
        if (started && !done) LevelBanner(level,
            "blurrier · ${roundSeconds}s per film")
        if (!started || done) Box(Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center) {
            if (done) GameOverCard("Score ★ $score",
                "Best $best · true cinephile energy 🎬") { seed++ }
            else StartCard(Icons.Outlined.Quiz, "Cine Quiz",
                "Eight blurred posters from your library. Every " +
                    "two films the level rises — blurrier, less " +
                    "time, no year hint. Streaks earn bonus!",
                if (loading) "Loading…" else "Start quiz",
                loading = loading) {
                if (!loading) {
                    started = true; ArcadeScores.notePlayed(ctx)
                }
            }
        }
    }
}

// ---- 8 · Moon Stack (replaces Beat Tap) ----------------------------
// Tap to drop the swinging slab; overhang slices away, PERFECT
// drops widen the slab back, and every 5 floors the swing speeds
// up a level. The owl rides the tower toward the moon.

private data class Slab(val cx: Float, val w: Float)

@Composable
private fun StackGame(onScore: () -> Unit) {
    val ctx = LocalContext.current
    var running by remember { mutableStateOf(false) }
    var over by remember { mutableStateOf(false) }
    var slabs by remember {
        mutableStateOf(listOf(Slab(0.5f, 0.56f))) }
    var score by remember { mutableIntStateOf(0) }
    var best by remember {
        mutableIntStateOf(ArcadeScores.best(ctx, "stack")) }
    var perfects by remember { mutableIntStateOf(0) }
    var streak by remember { mutableIntStateOf(0) }
    var phase by remember { mutableFloatStateOf(0f) }
    var t by remember { mutableFloatStateOf(0f) }
    var flash by remember { mutableFloatStateOf(0f) }
    var judge by remember { mutableStateOf("") }
    var judgeAge by remember { mutableFloatStateOf(9f) }
    // Sliced-off piece tumbling away: cx, w, y, vy, rot, side
    var falling by remember { mutableStateOf<FloatArray?>(null) }
    val floors = slabs.size - 1
    val level = stageFor(floors, 5)
    val top = slabs.last()
    // Swinging slab centre: smooth sine, faster every level.
    val swingAmp = (0.30f - top.w * 0.18f).coerceAtLeast(0.10f)
    val swingCx = 0.5f + sin(phase) * swingAmp

    fun start() {
        slabs = listOf(Slab(0.5f, 0.56f))
        score = 0; perfects = 0; streak = 0; phase = 0f
        falling = null; judge = ""; over = false; running = true
        ArcadeScores.notePlayed(ctx)
    }
    fun drop() {
        if (!running) { start(); return }
        // Live reads: the gesture lambda outlives recompositions,
        // so never trust composed snapshots here.
        val top = slabs.last()
        val swingCx = 0.5f + sin(phase) *
            (0.30f - top.w * 0.18f).coerceAtLeast(0.10f)
        val left = max(swingCx - top.w / 2, top.cx - top.w / 2)
        val right = min(swingCx + top.w / 2, top.cx + top.w / 2)
        val overlap = right - left
        if (overlap <= 0.012f) {
            falling = floatArrayOf(swingCx, top.w, 0f, 0f, 0f,
                if (swingCx < top.cx) -1f else 1f)
            running = false; over = true
            ArcadeScores.submit(ctx, "stack", score)
            best = ArcadeScores.best(ctx, "stack"); onScore()
            return
        }
        val offset = abs(swingCx - top.cx)
        if (offset <= 0.016f) {
            // PERFECT: snap true, grow a little, streak bonus.
            perfects++; streak++
            val grown = (top.w + 0.018f).coerceAtMost(0.56f)
            slabs = slabs + Slab(top.cx, grown)
            score += 25 + streak * 5
            judge = "PERFECT ✨ ×$streak"; flash = 1f
        } else {
            streak = 0
            val cutW = top.w - overlap
            val cutCx = if (swingCx > top.cx)
                right + cutW / 2 else left - cutW / 2
            falling = floatArrayOf(cutCx, cutW, 0f, 0f, 0f,
                if (swingCx > top.cx) 1f else -1f)
            slabs = slabs + Slab((left + right) / 2, overlap)
            score += 10
            judge = if (overlap > top.w * 0.8f) "Nice!" else ""
        }
        judgeAge = 0f
    }
    LaunchedEffect(Unit) {
        var last = System.nanoTime()
        while (true) {
            delay(if (Perf.tier <= 0) 33 else 16)
            val now = System.nanoTime()
            val dt = ((now - last) / 1e9f).coerceAtMost(0.05f)
            last = now; t += dt; judgeAge += dt
            flash = (flash - dt * 2.6f).coerceAtLeast(0f)
            if (running) {
                val fl = slabs.size - 1
                phase += dt * (1.55f +
                    (stageFor(fl, 5) - 1) * 0.34f +
                    (fl % 5) * 0.05f).coerceAtMost(3.6f)
            }
            falling?.let { f ->
                val q = f.copyOf()
                q[3] += 2.4f * dt; q[2] += q[3] * dt
                q[0] += q[5] * 0.14f * dt; q[4] += q[5] * 140f * dt
                falling = if (q[2] > 1.2f) null else q
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF100B08))) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            drawRect(Brush.verticalGradient(listOf(
                Color(0xFF1A130C), Color(0xFF211711),
                Color(0xFF241407))))
            drawStars(particleBudget(30, 78), seed = 83,
                maxYFrac = 0.85f, t = t)
            drawMoon(Offset(w * 0.84f, h * 0.12f),
                size.minDimension * 0.055f)
            if (flash > 0f) drawGlow(
                Offset(w * top.cx, h * 0.40f), w * 0.55f,
                Amber, 0.30f * flash)
            // Camera: tower top sits at 42% height, older floors
            // slide away below as she climbs.
            val slabH = h * 0.052f
            val topY = h * 0.42f
            val cols = listOf(Color(0xFF5B4A8A), Color(0xFF7A5FA8),
                Color(0xFF9A6BC4), Color(0xFFCE93D8),
                Color(0xFFE58BB1), Color(0xFFF0C25E))
            slabs.forEachIndexed { i, slab ->
                val y = topY + (slabs.size - 1 - i) * slabH
                if (y > h + slabH) return@forEachIndexed
                val col = cols[i % cols.size]
                drawRoundRect(Brush.verticalGradient(listOf(
                    col, col.copy(alpha = 0.55f)),
                    startY = y, endY = y + slabH),
                    Offset((slab.cx - slab.w / 2) * w, y),
                    Size(slab.w * w, slabH * 0.92f),
                    CornerRadius(slabH * 0.22f, slabH * 0.22f))
                drawRoundRect(Color.White.copy(alpha = 0.30f),
                    Offset((slab.cx - slab.w / 2) * w, y),
                    Size(slab.w * w, slabH * 0.92f),
                    CornerRadius(slabH * 0.22f, slabH * 0.22f),
                    style = Stroke(width = 1.6f))
                // lit windows on the tower floors
                if (i > 0 && Perf.tier > 0) {
                    val n = (slab.w * 9).toInt().coerceIn(1, 5)
                    for (k in 0 until n) {
                        if (hash01(i * 17 + k * 3) > 0.45f)
                            drawRoundRect(
                                Amber.copy(alpha = 0.75f),
                                Offset((slab.cx - slab.w / 2 +
                                    slab.w * (k + 0.5f) / n) * w -
                                    slabH * 0.09f,
                                    y + slabH * 0.30f),
                                Size(slabH * 0.18f, slabH * 0.34f),
                                CornerRadius(2f, 2f))
                    }
                }
            }
            // ground shadow far below once the tower is tall
            if (slabs.size < 9) drawRect(
                Brush.verticalGradient(listOf(
                    Color(0xFF3A2A14), Color(0xFF171008))),
                Offset(0f, topY + slabs.size * slabH),
                Size(w, h))
            // swinging slab on its rope + drop guide
            if (running) {
                val sy = topY - slabH * 2.6f
                drawLine(Color(0xFFF3E7CF).copy(alpha = 0.5f),
                    Offset(w * (0.5f + sin(phase) * swingAmp * 0.4f),
                        h * 0.06f),
                    Offset(swingCx * w, sy), 2.2f,
                    cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(
                        floatArrayOf(9f, 8f)))
                drawLine(Amber.copy(alpha = 0.35f),
                    Offset((swingCx - top.w / 2) * w, sy + slabH),
                    Offset((swingCx - top.w / 2) * w, topY), 1.8f,
                    pathEffect = PathEffect.dashPathEffect(
                        floatArrayOf(6f, 9f)))
                drawLine(Amber.copy(alpha = 0.35f),
                    Offset((swingCx + top.w / 2) * w, sy + slabH),
                    Offset((swingCx + top.w / 2) * w, topY), 1.8f,
                    pathEffect = PathEffect.dashPathEffect(
                        floatArrayOf(6f, 9f)))
                val col = cols[slabs.size % cols.size]
                drawGlow(Offset(swingCx * w, sy + slabH / 2),
                    top.w * w * 0.55f, col, 0.35f)
                drawRoundRect(Brush.verticalGradient(listOf(
                    col, col.copy(alpha = 0.6f)),
                    startY = sy, endY = sy + slabH),
                    Offset((swingCx - top.w / 2) * w, sy),
                    Size(top.w * w, slabH * 0.92f),
                    CornerRadius(slabH * 0.22f, slabH * 0.22f))
                drawRoundRect(Amber.copy(alpha = 0.8f),
                    Offset((swingCx - top.w / 2) * w, sy),
                    Size(top.w * w, slabH * 0.92f),
                    CornerRadius(slabH * 0.22f, slabH * 0.22f),
                    style = Stroke(width = 2f))
            }
            // sliced piece tumbling into the night
            falling?.let { f ->
                val fy = topY + f[2] * h
                rotate(f[4], Offset(f[0] * w, fy)) {
                    drawRoundRect(Color(0xFF8A6BC4)
                        .copy(alpha = (1f - f[2]).coerceIn(0f, 1f)),
                        Offset((f[0] - f[1] / 2) * w, fy),
                        Size(f[1] * w, slabH * 0.92f),
                        CornerRadius(slabH * 0.22f, slabH * 0.22f))
                }
            }
            // the owl rides the newest floor
            drawOwl(center = Offset(top.cx * w,
                    topY - size.minDimension * 0.045f),
                s = size.minDimension * 0.042f,
                flap = if (running) sin(t * 3.2f) * 0.35f else 0f,
                blink = 0f, look = Offset(
                    ((swingCx - top.cx) * 3f).coerceIn(-0.9f, 0.9f),
                    -0.45f),
                squash = flash * 0.5f, airborne = true, t = t,
                pose = OwlPose.GLIDE, gait = t * 3f, airVel = -0.1f)
            drawVignette(0.34f)
        }
        Box(Modifier.fillMaxSize().consumeGameGestures(
            onTap = { drop() }))
        if (judge.isNotEmpty() && judgeAge < 0.95f) {
            val fade = 1f - judgeAge / 0.95f
            Text(judge, color = Amber.copy(alpha = fade),
                fontSize = 26.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.Center)
                    .offset(y = (-150).dp))
        }
        GameHud("Moon Stack",
            "Level $level · Floor $floors · Best $best",
            "★ $score")
        if (running) LevelBanner(level, "the swing quickens")
        if (!running) Box(Modifier.fillMaxSize()
            .padding(start = 56.dp, end = 20.dp),
            contentAlignment = Alignment.Center) {
            if (over) GameOverCard("Tower down — $floors floors",
                "★ $score · $perfects perfect drops · Best $best") {
                start()
            } else StartCard(Icons.Outlined.Layers, "Moon Stack",
                "Tap to drop each swinging slab onto the tower. " +
                    "Overhang slices away — PERFECT drops grow it " +
                    "back. Every 5 floors, a faster level!",
                "Start stacking") { start() }
        }
        if (running && floors == 0) HintPill("Tap to drop the slab")
    }
}


// ---- 9 · Owl Glide: flap through film-reel gates -------------------

@Composable
private fun GlideGame(onScore: () -> Unit) {
    val ctx = LocalContext.current
    var running by remember { mutableStateOf(false) }
    var over by remember { mutableStateOf(false) }
    var score by remember { mutableIntStateOf(0) }
    var best by remember { mutableIntStateOf(ArcadeScores.best(ctx, "glide")) }
    var owlY by remember { mutableFloatStateOf(0.45f) }
    var vy by remember { mutableFloatStateOf(0f) }
    // gates: x fraction, gap centre fraction, scored flag
    var gates by remember { mutableStateOf<List<FloatArray>>(emptyList()) }
    var world by remember { mutableFloatStateOf(0f) }
    var t by remember { mutableFloatStateOf(0f) }
    // Wingbeat phase, advanced continuously so the flap never
    // snaps when she switches from climbing to gliding.
    var flapPhase by remember { mutableFloatStateOf(0f) }
    var trail by remember { mutableStateOf<List<FloatArray>>(emptyList()) }
    fun start() {
        score = 0; owlY = 0.45f; vy = -0.25f
        gates = listOf(
            floatArrayOf(1.15f, 0.42f, 0f),
            floatArrayOf(1.75f, 0.58f, 0f),
            floatArrayOf(2.35f, 0.38f, 0f))
        trail = emptyList(); over = false; running = true
        ArcadeScores.notePlayed(ctx)
    }
    fun flap() {
        if (!running) { start(); return }
        vy = -0.58f
    }
    LaunchedEffect(Unit) {
        var last = System.nanoTime()
        while (true) {
            delay(if (Perf.tier <= 0) 33 else 16)
            val now = System.nanoTime()
            val dt = ((now - last) / 1e9f).coerceAtMost(0.05f); last = now
            t += dt
            // Hard wingbeats climbing, slow held glide falling.
            flapPhase += dt * when {
                !running -> 7f
                vy < 0f -> 24f
                else -> 11f
            }
            if (running) {
                val level = stageFor(score, 5)
                world += dt * (0.30f + (level - 1) * 0.028f)
                vy += 1.55f * dt
                owlY += vy * dt
                val speed = (0.34f + (level - 1) * 0.032f +
                    (score % 5) * 0.004f).coerceAtMost(0.62f)
                var died = owlY < 0.05f || owlY > 0.94f
                gates = gates.map { g ->
                    val ng = g.copyOf(); ng[0] -= speed * dt
                    if (ng[2] == 0f && ng[0] < 0.22f) {
                        ng[2] = 1f; score++
                    }
                    // collision: owl x≈0.26, gate half-width≈0.055;
                    // the gap itself narrows every level
                    val gapHalf = (0.165f - (level - 1) * 0.009f)
                        .coerceAtLeast(0.112f)
                    if (ng[0] in 0.185f..0.335f &&
                        (owlY < ng[1] - gapHalf + 0.028f ||
                            owlY > ng[1] + gapHalf - 0.028f)) died = true
                    ng
                }.filter { it[0] > -0.25f }
                if (gates.isEmpty() || gates.last()[0] < 1.05f) {
                    val lastX = gates.lastOrNull()?.get(0) ?: 1.1f
                    val spread = (0.36f + level * 0.02f)
                        .coerceAtMost(0.52f)
                    gates = gates + floatArrayOf(
                        lastX + (0.60f - (level - 1) * 0.018f)
                            .coerceAtLeast(0.47f),
                        0.5f + (Random.nextFloat() - 0.5f) * spread,
                        0f)
                }
                trail = (trail + floatArrayOf(0.225f, owlY + 0.02f, 0f))
                    .mapNotNull { p ->
                        val q = p.copyOf(); q[2] += dt
                        q[0] -= speed * dt * 0.85f
                        if (q[2] > 0.55f) null else q
                    }.takeLast(particleBudget(14, 30))
                if (died) {
                    running = false; over = true
                    ArcadeScores.submit(ctx, "glide", score)
                    best = ArcadeScores.best(ctx, "glide"); onScore()
                }
            } else {
                world += dt * 0.05f
                owlY = 0.45f + sin(t * 2.2f) * 0.025f // idle hover
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF100D07))) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            drawRect(Brush.verticalGradient(listOf(
                Color(0xFF0B1626), Color(0xFF1D2440),
                Color(0xFF2E2412), Color(0xFF14100A))))
            drawStars(particleBudget(30, 76), seed = 91,
                maxYFrac = 0.72f, t = t)
            drawMoon(Offset(w * 0.84f, h * 0.13f),
                size.minDimension * 0.055f)
            // clouds, two parallax speeds
            for (i in 0 until 5) {
                val cx = ((hash01(400 + i) -
                    world * (0.02f + (i % 2) * 0.025f)) % 1.3f + 1.3f) %
                    1.3f * w - w * 0.15f
                val cy = h * (0.10f + hash01(410 + i) * 0.5f)
                val cw = w * (0.20f + hash01(420 + i) * 0.14f)
                val col = Color(0xFF2A3350).copy(alpha = 0.5f)
                drawOval(col, Offset(cx - cw / 2, cy), Size(cw, cw * 0.28f))
                drawOval(col, Offset(cx - cw * 0.3f, cy - cw * 0.12f),
                    Size(cw * 0.6f, cw * 0.32f))
            }
            // distant skyline along the bottom
            val bw = w * 0.12f
            val skyOff = (world * 0.35f % 0.12f) * w
            for (i in -1..9) {
                val bx = i * bw - skyOff
                val idx = i + (world * 0.35f / 0.12f).toInt()
                val bh = h * (0.08f + hash01(500 + idx * 7) * 0.13f)
                drawRect(Color(0xFF12101F).copy(alpha = 0.92f),
                    Offset(bx, h - bh), Size(bw * 0.86f, bh))
                for (wy in 0 until 4) for (wx in 0 until 3) {
                    if (hash01(600 + idx * 31 + wy * 3 + wx) > 0.55f)
                        drawRect(Amber.copy(alpha = 0.5f),
                            Offset(bx + bw * (0.14f + wx * 0.26f),
                                h - bh + h * 0.016f + wy * bh * 0.2f),
                            Size(bw * 0.11f, bh * 0.09f))
                }
            }
            // film-strip gates with golden reels at the gap lips
            val gapHalf = h * (0.165f -
                (stageFor(score, 5) - 1) * 0.009f)
                .coerceAtLeast(0.112f)
            val gateW = w * 0.11f
            val reelH = h * 0.085f
            gates.forEach { g ->
                val gx = g[0] * w
                val gapTop = g[1] * h - gapHalf
                val gapBottom = g[1] * h + gapHalf
                listOf(0f to gapTop, gapBottom to h).forEach { (top, bottom) ->
                    if (bottom - top < 4f) return@forEach
                    drawRect(Brush.horizontalGradient(listOf(
                        Color(0xFF241C12), Color(0xFF171208),
                        Color(0xFF241C12))),
                        Offset(gx - gateW / 2, top),
                        Size(gateW, bottom - top))
                    // sprocket holes
                    var sy = top + h * 0.018f
                    while (sy < bottom - h * 0.02f) {
                        listOf(-0.36f, 0.36f).forEach { fx ->
                            drawRoundRect(
                                Color(0xFFF3E7CF).copy(alpha = 0.65f),
                                Offset(gx + fx * gateW - gateW * 0.07f, sy),
                                Size(gateW * 0.14f, h * 0.016f),
                                CornerRadius(3f, 3f))
                        }
                        sy += h * 0.042f
                    }
                    drawRect(Amber.copy(alpha = 0.35f),
                        Offset(gx - gateW / 2, top),
                        Size(gateW, bottom - top),
                        style = Stroke(width = 2f))
                }
                drawFilmReel(gx, gapTop + reelH * 0.12f, reelH,
                    rot = world * 7f)
                drawFilmReel(gx, gapBottom + reelH * 0.88f, reelH,
                    rot = -world * 7f)
                drawGlow(Offset(gx, g[1] * h), gapHalf * 0.9f, Amber, 0.10f)
            }
            // golden trail
            trail.forEach { p ->
                val fade = 1f - p[2] / 0.55f
                drawCircle(Amber.copy(alpha = 0.5f * fade),
                    3.5f * fade + 1f, Offset(p[0] * w, p[1] * h))
            }
            // the hooded owl herself, wings spread
            val s = size.minDimension * 0.068f
            val blinkPhase = t % 3.8f
            val blink = if (blinkPhase < 0.18f)
                sin(blinkPhase / 0.18f * PI.toFloat()) else 0f
            drawOwl(
                center = Offset(w * 0.26f, owlY * h),
                s = s,
                // Full flap climbing, shallower held glide falling.
                flap = sin(flapPhase) *
                    (if (running && vy >= 0f) 0.55f else 1f),
                blink = blink.coerceIn(0f, 1f),
                look = Offset(0.8f, (vy * 0.9f).coerceIn(-0.7f, 0.7f)),
                squash = (-vy * 0.22f).coerceIn(-0.5f, 0.5f),
                airborne = true, t = t,
                pose = OwlPose.GLIDE,
                gait = flapPhase, airVel = vy)
            drawVignette(0.34f)
        }
        Box(Modifier.fillMaxSize().consumeGameGestures(
            onTap = { flap() },
            onDrag = { d -> if (d.y < -0.015f) flap() }))
        GameHud("Owl Glide",
            "Level ${stageFor(score, 5)} · Best $best · thread the gates",
            "★ $score")
        if (running) LevelBanner(stageFor(score, 5),
            "faster · narrower gaps")
        if (!running) Box(Modifier.fillMaxSize()
            .padding(start = 56.dp, end = 20.dp),
            contentAlignment = Alignment.Center) {
            if (over) GameOverCard("Game over — $score",
                "Best $best · the owl shakes it off 🦉") { start() }
            else StartCard(Icons.Outlined.FlightTakeoff, "Owl Glide",
                "Tap to flap through the golden film-reel gates. " +
                    "Every 5 gates the level rises — faster flight, " +
                    "narrower gaps!",
                "Take off") { start() }
        }
        if (running && score == 0) HintPill("Tap to flap 🦉")
    }
}

// ---- 10 · Bookworm: word hunt in a letter grid ---------------------
// Shehab's favourite — treated with care: themed levels (cinema /
// books / music / night, every 5th mixed), a large offline word
// bank where every word carries a definition shown when found,
// stars + unlocks persisted per profile, combo bonuses, 3 hints
// per level, parchment letter tiles with pop/pulse animation.

private data class WormWord(val word: String, val theme: String,
    val definition: String)

private fun wormWords(theme: String, vararg pairs: Pair<String, String>) =
    pairs.map { WormWord(it.first, theme, it.second) }

private val BOOKWORM_BANK: List<WormWord> =
    wormWords("🎬 Cinema",
        "CINEMA" to "A theatre where films are shown",
        "REEL" to "The spool film winds around",
        "FILM" to "A movie; also the strip it was shot on",
        "HERO" to "The main character we root for",
        "SCENE" to "One piece of a film in one place",
        "ACTOR" to "A person who performs in a film",
        "DRAMA" to "A serious story full of feeling",
        "COMEDY" to "A film made to make you laugh",
        "SCRIPT" to "The written words of a film",
        "CAMERA" to "It captures every shot",
        "OSCAR" to "Cinema's golden statuette prize",
        "GENRE" to "A kind of film, like horror or romance",
        "PLOT" to "What happens in the story",
        "SEQUEL" to "The film that continues the story",
        "TICKET" to "Your pass into the screening",
        "SNACK" to "Popcorn, ideally — the cinema bite",
        "SCREEN" to "The big surface the film plays on",
        "DIRECT" to "To guide how a film is made",
        "STUDIO" to "The company that makes films",
        "RIVAL" to "The one standing in the hero's way",
        "ENDING" to "How the story finally closes",
        "TEASER" to "A short preview of a coming film",
        "DUBBED" to "Voices replaced in another language",
        "DEBUT" to "A film's very first showing") +
    wormWords("📚 Books",
        "BOOK" to "Pages bound together to read",
        "PAGE" to "One leaf of a book",
        "STORY" to "A tale, real or imagined",
        "POET" to "A writer of poems",
        "NOVEL" to "A long work of fiction",
        "VOLUME" to "One book in a set of books",
        "ATLAS" to "A book of maps of the world",
        "AUTHOR" to "The person who wrote the book",
        "READER" to "Someone lost in a book",
        "FABLE" to "A short tale with a moral",
        "MAGIC" to "Wonder beyond the ordinary",
        "QUEST" to "A long search for something precious",
        "CASTLE" to "A king's fortified home",
        "DRAGON" to "A fire-breathing creature of legend",
        "WIZARD" to "A man who works magic",
        "LETTER" to "A written message; also A, B, C…",
        "VERSE" to "A line or stanza of poetry",
        "PROSE" to "Ordinary written language, not verse",
        "INK" to "The dark fluid pens write with",
        "QUILL" to "A feather used as a pen",
        "TALE" to "A story, often of adventure",
        "MYTH" to "An ancient story explaining the world",
        "LEGEND" to "A famous story, or its hero",
        "SHELF" to "Where books stand in a row") +
    wormWords("🎵 Music",
        "SONG" to "Words set to a melody",
        "MELODY" to "The tune you hum afterwards",
        "RHYTHM" to "The beat that carries a song",
        "PIANO" to "Keys, strings and hammers",
        "GUITAR" to "Six strings you strum or pick",
        "VIOLIN" to "Four strings played with a bow",
        "CHORUS" to "The part everyone sings along to",
        "LYRICS" to "The words of a song",
        "TEMPO" to "How fast the music moves",
        "ALBUM" to "A collection of songs together",
        "SINGER" to "The voice at the front",
        "DRUM" to "You hit it to keep the beat",
        "FLUTE" to "A slender wind instrument",
        "CHORD" to "Notes sounded sweetly together",
        "BALLAD" to "A slow song that tells a story",
        "JAZZ" to "Improvised music born in New Orleans",
        "OPERA" to "A drama sung from start to finish",
        "BANJO" to "A round-bodied string instrument",
        "CELLO" to "A deep-voiced bowed instrument",
        "HARP" to "Tall strings plucked like rain",
        "TUNE" to "A melody; also to adjust pitch",
        "BEAT" to "The pulse under the music",
        "VOICE" to "The oldest instrument of all",
        "ENCORE" to "One more song, demanded by applause") +
    wormWords("🌙 Night",
        "NIGHT" to "The dark hours after sunset",
        "MOON" to "Earth's companion in the night sky",
        "STAR" to "A distant sun, a point of light",
        "DREAM" to "The stories sleep shows you",
        "OWL" to "The wise bird of the night",
        "WOLF" to "It howls at the moon",
        "VELVET" to "Soft, deep fabric — like night itself",
        "AMBER" to "Golden fossil resin; SeB's colour",
        "ORBIT" to "The path a moon circles on",
        "COMET" to "An icy visitor with a glowing tail",
        "UMBRA" to "The darkest part of a shadow",
        "DUSK" to "The soft light just after sunset",
        "LAMP" to "A small light against the dark",
        "SHADOW" to "Darkness cast where light is blocked",
        "SLEEP" to "The body's nightly repair",
        "GALAXY" to "Billions of stars in one island",
        "METEOR" to "A shooting star burning up",
        "CANDLE" to "A small flame on wax",
        "HARBOR" to "Where ships rest for the night",
        "SILVER" to "The moon's colour; a precious metal",
        "ZENITH" to "The highest point in the sky",
        "EMBER" to "A glowing coal in the dark",
        "GLOW" to "A soft, steady light",
        "COSMOS" to "The universe as an ordered whole")

private data class WormBoard(val grid: List<Char>,
    val words: List<WormWord>,
    val cells: Map<String, List<Int>>) // word -> cell indices

private fun wormTheme(level: Int): String = when {
    level % 5 == 0 -> "✨ Mixed"
    else -> listOf("🎬 Cinema", "📚 Books", "🎵 Music",
        "🌙 Night")[(level - 1) % 4]
}
private fun wormWordCount(level: Int) = min(4 + level, 8)
private fun wormHints(level: Int) =
    (4 - (level - 1) / 3).coerceIn(1, 3)
private fun wormTime(level: Int) = (110 - level * 6).coerceAtLeast(50)

private fun makeWormBoard(level: Int): WormBoard {
    val size = 6
    val count = wormWordCount(level)
    val theme = wormTheme(level)
    // Theme words first (longer first as levels rise), topped up
    // from the whole bank; words longer than the grid sit out.
    val pool = (BOOKWORM_BANK.filter { it.theme == theme } +
        BOOKWORM_BANK.filter { it.theme != theme })
        .filter { it.word.length in 3..size }
    var best: WormBoard? = null
    repeat(24) {
        val grid = CharArray(size * size) { ' ' }
        val placed = ArrayList<WormWord>()
        val cells = HashMap<String, List<Int>>()
        val themed = pool.filter { it.theme == theme }.shuffled()
        val rest = pool.filter { it.theme != theme }.shuffled()
        val candidates = (if (theme == "✨ Mixed")
            pool.shuffled() else themed + rest)
            .sortedByDescending {
                if (level >= 3) it.word.length else 0 }
        for (entry in candidates) {
            if (placed.size >= count) break
            val word = entry.word
            var done = false
            repeat(90) {
                if (done) return@repeat
                // Diagonals join the hunt from level 6.
                val dirs = if (level >= 6) listOf(
                    0 to 1, 1 to 0, 1 to 1, 1 to -1)
                else listOf(0 to 1, 1 to 0)
                val (dr, dc) = dirs.random()
                val reversed = Random.nextBoolean()
                val text = if (reversed) word.reversed() else word
                val spanR = dr * (text.length - 1)
                val spanC = dc * (text.length - 1)
                val r0 = Random.nextInt(size - spanR)
                val cLo = if (spanC < 0) -spanC else 0
                val c0 = cLo + Random.nextInt(size - abs(spanC))
                val idx = text.indices.map { i ->
                    (r0 + dr * i) * size + (c0 + dc * i)
                }
                if (idx.indices.all { grid[idx[it]] == ' ' ||
                        grid[idx[it]] == text[it] }) {
                    idx.indices.forEach { grid[idx[it]] = text[it] }
                    placed.add(entry); cells[word] = idx; done = true
                }
            }
        }
        val filler = "AEIOUAEIOURSTLNBCDFGHMPWYKV"
        for (i in grid.indices)
            if (grid[i] == ' ') grid[i] = filler.random()
        val board = WormBoard(grid.toList(), placed, cells)
        if (best == null || placed.size > best!!.words.size)
            best = board
        if (placed.size >= count) return board
    }
    return best!!
}

@Composable
private fun BookwormGame(onScore: () -> Unit) {
    val ctx = LocalContext.current
    var started by remember { mutableStateOf(false) }
    var over by remember { mutableStateOf(false) }
    var unlocked by remember {
        mutableIntStateOf(ArcadeScores.wormUnlocked(ctx)) }
    var level by remember { mutableIntStateOf(unlocked) }
    var score by remember { mutableIntStateOf(0) }
    var best by remember {
        mutableIntStateOf(ArcadeScores.best(ctx, "bookworm")) }
    var board by remember { mutableStateOf(makeWormBoard(level)) }
    var found by remember { mutableStateOf<Set<String>>(emptySet()) }
    var anchor by remember { mutableStateOf<Int?>(null) }
    var timeLeft by remember { mutableIntStateOf(wormTime(level)) }
    var message by remember { mutableStateOf("") }
    var lastFound by remember { mutableStateOf<WormWord?>(null) }
    var foundAtT by remember { mutableFloatStateOf(-10f) }
    var combo by remember { mutableIntStateOf(0) }
    var bestCombo by remember { mutableIntStateOf(0) }
    var hintsLeft by remember { mutableIntStateOf(wormHints(level)) }
    var hintCell by remember { mutableStateOf<Int?>(null) }
    var t by remember { mutableFloatStateOf(0f) }
    val foundCells = remember(found, board) {
        found.flatMap { board.cells[it] ?: emptyList() }.toSet()
    }
    val lastCells = remember(lastFound, board) {
        lastFound?.let { board.cells[it.word] }?.toSet()
            ?: emptySet<Int>()
    }
    fun newLevel(lv: Int) {
        board = makeWormBoard(lv)
        found = emptySet(); anchor = null
        timeLeft = wormTime(lv); message = ""
        lastFound = null; combo = 0
        hintsLeft = wormHints(lv); hintCell = null
    }
    fun start(fromLevel: Int) {
        score = 0; bestCombo = 0; level = fromLevel
        over = false; started = true
        newLevel(fromLevel); ArcadeScores.notePlayed(ctx)
    }
    fun useHint() {
        if (!started || over || hintsLeft <= 0) return
        val target = board.words.firstOrNull { it.word !in found }
            ?: return
        hintsLeft--
        hintCell = board.cells[target.word]?.firstOrNull()
        score = (score - 15).coerceAtLeast(0)
        message = "💡 ${target.word} starts on the glowing tile (−15)"
    }
    fun tapCell(i: Int) {
        if (!started || over) return
        val a = anchor
        if (a == null) { anchor = i; message = ""; return }
        if (a == i) { anchor = null; return }
        val size = 6
        val r1 = a / size; val c1 = a % size
        val r2 = i / size; val c2 = i % size
        val diag = abs(r2 - r1) == abs(c2 - c1) && r1 != r2
        if (r1 != r2 && c1 != c2 && !diag) {
            anchor = i
            message = if (level >= 6)
                "Words run straight or diagonal ↔ ↕ ↘"
            else "Words run straight ↔ ↕"
            return
        }
        val line = when {
            r1 == r2 -> (min(c1, c2)..max(c1, c2))
                .map { r1 * size + it }
            c1 == c2 -> (min(r1, r2)..max(r1, r2))
                .map { it * size + c1 }
            else -> {
                val steps = abs(r2 - r1)
                val sr = if (r2 > r1) 1 else -1
                val sc = if (c2 > c1) 1 else -1
                (0..steps).map { (r1 + sr * it) * size + c1 + sc * it }
            }
        }
        val text = line.map { board.grid[it] }.joinToString("")
        val hit = board.words.firstOrNull { w ->
            w.word !in found &&
                (text == w.word || text == w.word.reversed()) &&
                line.toSet() ==
                    (board.cells[w.word]?.toSet() ?: emptySet<Int>())
        }
        anchor = null
        if (hit != null) {
            val newFound = found + hit.word
            found = newFound
            combo++; bestCombo = max(bestCombo, combo)
            val pts = hit.word.length * 20 + (combo - 1) * 10
            score += pts
            lastFound = hit; foundAtT = t; hintCell = null
            message = "Found ${hit.word}! +$pts" +
                if (combo >= 2) " · combo ×$combo" else ""
            if (newFound.size >= board.words.size) {
                val total = wormTime(level)
                val stars = when {
                    timeLeft >= total / 2 &&
                        hintsLeft == wormHints(level) -> 3
                    timeLeft >= total / 4 -> 2
                    else -> 1
                }
                ArcadeScores.saveWormLevel(ctx, level, stars)
                unlocked = ArcadeScores.wormUnlocked(ctx)
                val bonus = timeLeft * 2
                score += bonus
                val cleared = level
                val next = level + 1
                level = next; newLevel(next)
                message = "Level $cleared clear! " +
                    "★".repeat(stars) + "☆".repeat(3 - stars) +
                    "  time bonus +$bonus" +
                    " · ${wormTheme(next)} next 🎉"
            }
        } else {
            combo = 0
            message = "\"$text\" isn't hidden here"
        }
    }
    LaunchedEffect(started, over, level) {
        if (!started || over) return@LaunchedEffect
        while (timeLeft > 0 && started && !over) {
            delay(1000); if (started && !over) timeLeft--
        }
        if (started && !over && timeLeft <= 0) {
            over = true; started = false
            ArcadeScores.submit(ctx, "bookworm", score)
            best = ArcadeScores.best(ctx, "bookworm"); onScore()
        }
    }
    LaunchedEffect(Unit) {
        var last = System.nanoTime()
        while (true) {
            delay(if (Perf.tier <= 0) 50 else 33)
            val now = System.nanoTime()
            t += ((now - last) / 1e9f).coerceAtMost(0.05f); last = now
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF121A08))) {
        Canvas(Modifier.fillMaxSize()) {
            drawArcadeBackdrop(Color(0xFF2A3A12), Color(0xFF18220C), t, 101)
        }
        Box(Modifier.fillMaxSize().consumeGameGestures())
        Column(Modifier.fillMaxSize().statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = 76.dp, bottom = 70.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text("Level $level · ${wormTheme(level)}",
                    color = TextMain, fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold)
                Text("Found ${found.size}/${board.words.size}",
                    color = Color(0xFFE3D9C4), fontSize = 13.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Schedule, null,
                        tint = if (timeLeft <= 15) Color(0xFFE08A7A)
                            else Amber,
                        modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(5.dp))
                    SebLabel("$timeLeft s",
                        color = if (timeLeft <= 15) Color(0xFFE08A7A)
                            else Amber,
                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.height(8.dp))
            // timer bar
            Box(Modifier.fillMaxWidth().height(7.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.Black.copy(alpha = 0.55f))) {
                Box(Modifier.fillMaxHeight()
                    .fillMaxWidth((timeLeft.toFloat() /
                        wormTime(level)).coerceIn(0f, 1f))
                    .clip(RoundedCornerShape(50))
                    .background(Brush.horizontalGradient(listOf(
                        Color(0xFF7CB342), Amber))))
            }
            Spacer(Modifier.height(10.dp))
            // letter grid: parchment tiles on a dark board
            Box(Modifier.fillMaxWidth(0.96f).aspectRatio(1f)
                .shadow(16.dp, RoundedCornerShape(22.dp))
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.verticalGradient(listOf(
                    Color(0xFF2A3A16), Color(0xFF141C0A))))
                .border(1.5.dp, Amber.copy(alpha = 0.55f),
                    RoundedCornerShape(22.dp))
                .padding(10.dp)) {
                Column(Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (row in 0..5) {
                        Row(Modifier.fillMaxWidth().weight(1f),
                            horizontalArrangement =
                                Arrangement.spacedBy(6.dp)) {
                            for (col in 0..5) {
                                val idx = row * 6 + col
                                val isFound = idx in foundCells
                                val isAnchor = idx == anchor
                                val isHint = idx == hintCell
                                val pop = if (idx in lastCells &&
                                    t - foundAtT < 0.45f)
                                    1f + sin((t - foundAtT) / 0.45f *
                                        PI.toFloat()) * 0.13f else 1f
                                val pulse = when {
                                    isAnchor -> 1.06f + sin(t * 6f) * 0.04f
                                    isHint -> 1.05f + sin(t * 7f) * 0.06f
                                    else -> 1f
                                }
                                // per-tile parchment shade
                                val shade = hash01(idx * 7 + level)
                                Box(Modifier.weight(1f).fillMaxHeight()
                                    .graphicsLayer {
                                        val sc = pop * pulse
                                        scaleX = sc; scaleY = sc
                                    }
                                    .shadow(if (isAnchor || isHint) 8.dp
                                        else 3.dp, RoundedCornerShape(12.dp))
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(when {
                                        isFound -> Brush.verticalGradient(
                                            listOf(Color(0xFFF0C25E),
                                                Color(0xFFC9962E)))
                                        isAnchor -> Brush.verticalGradient(
                                            listOf(Color(0xFFFFF3D6),
                                                Color(0xFFE8C97A)))
                                        isHint -> Brush.verticalGradient(
                                            listOf(Color(0xFFE8F5C8),
                                                Color(0xFFB9D97A)))
                                        else -> Brush.verticalGradient(
                                            listOf(
                                                Color(0xFFF7ECD2),
                                                Color(0xFFE9D9B4)
                                                    .copy(alpha =
                                                        0.92f + shade * 0.08f)))
                                    })
                                    .border(when {
                                        isAnchor -> 2.5.dp
                                        isHint -> 2.5.dp
                                        else -> 1.dp
                                    }, when {
                                        isFound -> Color(0xFF8A6420)
                                        isAnchor -> Amber
                                        isHint -> Color(0xFF7CB342)
                                        else -> Color(0xFFC9B48A)
                                    }, RoundedCornerShape(12.dp))
                                    .clickable { tapCell(idx) },
                                    contentAlignment = Alignment.Center) {
                                    Text("${board.grid[idx]}",
                                        color = Color(0xFF3A2A12),
                                        fontSize = 20.sp,
                                        fontFamily = FontFamily.Serif,
                                        fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            // hidden-word chips
            board.words.chunked(4).forEach { chunk ->
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    chunk.forEach { entry ->
                        val isFound = entry.word in found
                        Text((if (isFound) "✓ " else "") + entry.word,
                            color = if (isFound) GamesStyle.onAccent
                                else TextMain,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (isFound) GamesStyle.accent
                                    else GamesStyle.surface
                                        .copy(alpha = 0.9f))
                                .border(1.dp,
                                    if (isFound) GamesStyle.accent
                                        else GamesStyle.accentLine,
                                    RoundedCornerShape(50))
                                .padding(horizontal = 11.dp,
                                    vertical = 6.dp))
                    }
                }
                Spacer(Modifier.height(7.dp))
            }
            // definition card for the word just found
            AnimatedVisibility(lastFound != null,
                enter = fadeIn(tween(220)) +
                    slideInVertically(tween(260)) { it / 3 },
                exit = fadeOut(tween(150))) {
                lastFound?.let { w ->
                    Column(Modifier.fillMaxWidth(0.96f)
                        .gamesCard(borderAlpha = 0.45f)
                        .padding(horizontal = 16.dp, vertical = 11.dp)) {
                        Text("${w.theme} · ${w.word}",
                            color = GamesStyle.accent, fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Serif)
                        Text(w.definition,
                            color = TextMain, fontSize = 13.5.sp,
                            lineHeight = 18.sp)
                    }
                }
            }
            if (message.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(message, color = Amber, fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center)
            }
            if (started) {
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (combo >= 2) SebPill("combo ×$combo",
                        containerColor = GamesStyle.surface.copy(alpha = 0.9f),
                        contentColor = Color(0xFFFFB74D),
                        borderColor = Color(0xFFFFB74D),
                        icon = Icons.Outlined.LocalFireDepartment,
                        fontSize = 13.sp, minHeight = 38.dp)
                    SebPill("Hint ($hintsLeft left · −15)",
                        containerColor = GamesStyle.surface.copy(alpha = 0.9f),
                        contentColor = if (hintsLeft > 0) Amber
                            else Color(0xFF8A8274),
                        borderColor = if (hintsLeft > 0) Amber
                            else Color(0xFF5A5348),
                        icon = Icons.Outlined.Lightbulb,
                        fontSize = 13.sp, minHeight = 38.dp,
                        onClick = if (hintsLeft > 0)
                            ({ useHint() }) else null)
                }
            }
        }
        GameHud("Bookworm",
            "Level $level · Best $best · tap first & last letter",
            "★ $score")
        if (started) LevelBanner(level,
            "${wormWordCount(level)} words · ${wormTime(level)}s" +
                if (level >= 6) " · diagonals!" else "")
        if (!started) Box(Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 20.dp),
            contentAlignment = Alignment.Center) {
            if (over) GameOverCard("Time! Score ★ $score",
                "Best $best · level $level reached" +
                    if (bestCombo >= 2) " · best combo ×$bestCombo"
                    else "") { start(level) }
            else Column(horizontalAlignment =
                    Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth().widthIn(max = 380.dp)
                    .gamesCard(borderAlpha = 0.5f)
                    .padding(horizontal = 22.dp, vertical = 20.dp)) {
                Icon(Icons.Outlined.Spellcheck, null,
                    tint = GamesStyle.accent,
                    modifier = Modifier.size(34.dp))
                Spacer(Modifier.height(8.dp))
                Text("Bookworm", color = TextMain, fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold)
                Text("Words hide across or down, sometimes " +
                    "backwards. Tap the first letter, then the " +
                    "last. Every word you find teaches its meaning!",
                    color = TextMuted, fontSize = 13.5.sp,
                    lineHeight = 19.sp, textAlign = TextAlign.Center)
                Spacer(Modifier.height(14.dp))
                Text("LEVELS · unlocked up to $unlocked",
                    color = Amber, fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                SebChipFlow {
                    for (lv in 1..(unlocked + 2)) {
                        val locked = lv > unlocked
                        val stars = ArcadeScores.wormStars(ctx, lv)
                        Column(horizontalAlignment =
                                Alignment.CenterHorizontally,
                            modifier = Modifier.width(58.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (lv == level)
                                    Amber else Color(0xFF1E180E))
                                .border(1.dp,
                                    if (lv == level) Amber
                                        else Amber.copy(alpha = 0.45f),
                                    RoundedCornerShape(14.dp))
                                .clickable(enabled = !locked) {
                                    level = lv; newLevel(lv) }
                                .padding(vertical = 8.dp)) {
                            if (locked) Icon(Icons.Outlined.Lock, null,
                                tint = TextMuted,
                                modifier = Modifier.size(19.dp))
                            else SebLabel("$lv",
                                color = if (lv == level) Color.Black
                                    else TextMain,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold)
                            Text(if (locked) wormTheme(lv)
                                    .substringBefore(' ')
                                else "★".repeat(stars) +
                                    "☆".repeat(3 - stars),
                                color = if (lv == level) Color.Black
                                    else Amber,
                                fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Level $level · ${wormTheme(level)} · " +
                    "${wormWordCount(level)} words · " +
                    "${wormTime(level)}s",
                    color = Color(0xFFE3D9C4), fontSize = 13.sp)
                Spacer(Modifier.height(14.dp))
                Button(onClick = { start(level) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Amber,
                        contentColor = Color.Black),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth().height(50.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp)) {
                    SebLabel("Start level $level", fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold) }
            }
        }
        if (started && anchor == null && found.isEmpty())
            HintPill("Tap a word's first letter")
    }
}

// ---- 11 · Owl Breakout (new) ---------------------------------------
// Drag the paddle, bounce the moon-ball, smash the brick wall.
// Every cleared wall is a new level: faster ball, more rows,
// tougher bricks, narrower paddle. Three balls per run.

private fun breakoutLayout(level: Int): Pair<Int, List<Int>> {
    val cols = 6
    val rows = min(3 + level, 7)
    val bricks = List(cols * rows) { i ->
        val r = i / cols; val c = i % cols
        when {
            level >= 3 && (r * cols + c + level) % 7 == 0 -> 0
            r == 0 && level >= 4 -> 3
            level >= 2 && (r + c + level) % 4 == 0 -> 2
            else -> 1
        }
    }
    return rows to bricks
}

@Composable
private fun BreakoutGame(onScore: () -> Unit) {
    val ctx = LocalContext.current
    var running by remember { mutableStateOf(false) }
    var over by remember { mutableStateOf(false) }
    var level by remember { mutableIntStateOf(1) }
    var score by remember { mutableIntStateOf(0) }
    var best by remember {
        mutableIntStateOf(ArcadeScores.best(ctx, "breakout")) }
    var lives by remember { mutableIntStateOf(3) }
    var paddleX by remember { mutableFloatStateOf(0.5f) }
    var ballX by remember { mutableFloatStateOf(0.5f) }
    var ballY by remember { mutableFloatStateOf(0.86f) }
    var velX by remember { mutableFloatStateOf(0.22f) }
    var velY by remember { mutableFloatStateOf(-0.55f) }
    var stuck by remember { mutableStateOf(true) }
    var rows by remember { mutableIntStateOf(4) }
    var bricks by remember { mutableStateOf<List<Int>>(emptyList()) }
    var t by remember { mutableFloatStateOf(0f) }
    var trail by remember {
        mutableStateOf<List<FloatArray>>(emptyList()) }
    var bursts by remember {
        mutableStateOf<List<FloatArray>>(emptyList()) }
    val paddleHalf = (0.118f - (level - 1) * 0.008f)
        .coerceAtLeast(0.072f)
    val ballSpeed = (0.58f + (level - 1) * 0.055f)
        .coerceAtMost(1.02f)

    fun resetBall() {
        stuck = true; ballX = paddleX; ballY = 0.855f
    }
    fun loadLevel(lv: Int) {
        val (r, b) = breakoutLayout(lv)
        rows = r; bricks = b; resetBall()
    }
    fun start() {
        level = 1; score = 0; lives = 3; paddleX = 0.5f
        over = false; running = true; loadLevel(1)
        ArcadeScores.notePlayed(ctx)
    }
    fun tap() {
        if (!running) { start(); return }
        if (stuck) {
            stuck = false
            val ang = (Random.nextFloat() - 0.5f) * 0.7f
            val sp = (0.58f + (level - 1) * 0.055f)
                .coerceAtMost(1.02f)
            velX = sin(ang) * sp
            velY = -cos(ang) * sp
        }
    }
    LaunchedEffect(Unit) {
        var last = System.nanoTime()
        while (true) {
            delay(if (Perf.tier <= 0) 33 else 16)
            val now = System.nanoTime()
            val dt = ((now - last) / 1e9f).coerceAtMost(0.05f)
            last = now; t += dt
            if (bursts.isNotEmpty()) bursts = bursts.mapNotNull { p ->
                val q = p.copyOf(); q[4] += dt
                if (q[4] > 0.5f) null else {
                    q[0] += q[2] * dt; q[1] += q[3] * dt
                    q[3] += 0.9f * dt; q
                }
            }
            if (!running) continue
            if (stuck) { ballX = paddleX; ballY = 0.855f; continue }
            val half = (0.118f - (level - 1) * 0.008f)
                .coerceAtLeast(0.072f)
            // Substeps so a fast ball can never tunnel a brick.
            repeat(3) {
                if (!running || stuck) return@repeat
                val sdt = dt / 3f
                ballX += velX * sdt; ballY += velY * sdt
                if (ballX < 0.025f) { ballX = 0.025f; velX = abs(velX) }
                if (ballX > 0.975f) {
                    ballX = 0.975f; velX = -abs(velX) }
                if (ballY < 0.105f) {
                    ballY = 0.105f; velY = abs(velY) }
                // paddle bounce: edge hits angle the ball
                if (velY > 0f && ballY in 0.865f..0.915f &&
                    abs(ballX - paddleX) < half + 0.02f) {
                    val off = ((ballX - paddleX) / half)
                        .coerceIn(-1f, 1f)
                    val sp = (0.58f + (level - 1) * 0.055f)
                        .coerceAtMost(1.02f)
                    velX = off * sp * 0.82f
                    velY = -kotlin.math.sqrt(
                        max(0.05f, sp * sp - velX * velX))
                    ballY = 0.864f
                }
                // bricks
                val top = 0.145f; val bh = 0.042f
                val bw = 0.92f / 6f
                if (ballY in top..(top + rows * bh) &&
                    ballX in 0.04f..0.96f) {
                    val c = ((ballX - 0.04f) / bw).toInt()
                        .coerceIn(0, 5)
                    val r = ((ballY - top) / bh).toInt()
                        .coerceIn(0, rows - 1)
                    val idx = r * 6 + c
                    val hp = bricks.getOrElse(idx) { 0 }
                    if (hp > 0) {
                        val nb = bricks.toMutableList()
                        nb[idx] = hp - 1; bricks = nb
                        score += if (hp == 1) 20 else 10
                        velY = -velY
                        bursts = (bursts + List(
                            particleBudget(4, 9)) {
                            floatArrayOf(ballX, ballY,
                                (Random.nextFloat() - 0.5f) * 0.5f,
                                (Random.nextFloat() - 0.7f) * 0.5f,
                                0f)
                        }).takeLast(particleBudget(24, 60))
                        if (nb.all { it == 0 }) {
                            score += 100 * level
                            level++
                            if (level % 3 == 0)
                                lives = min(lives + 1, 5)
                            loadLevel(level)
                        }
                    }
                }
                if (ballY > 1.02f) {
                    lives--
                    if (lives <= 0) {
                        running = false; over = true
                        ArcadeScores.submit(ctx, "breakout", score)
                        best = ArcadeScores.best(ctx, "breakout")
                        onScore()
                    } else resetBall()
                }
            }
            trail = (trail + floatArrayOf(ballX, ballY, 0f))
                .mapNotNull { p ->
                    val q = p.copyOf(); q[2] += dt
                    if (q[2] > 0.32f) null else q
                }.takeLast(particleBudget(10, 20))
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF180E08))) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            drawRect(Brush.verticalGradient(listOf(
                Color(0xFF241207), Color(0xFF180E08),
                Color(0xFF120A14))))
            drawStars(particleBudget(22, 54), seed = 107,
                maxYFrac = 0.9f, t = t, alpha = 0.4f)
            drawMoon(Offset(w * 0.88f, h * 0.07f),
                size.minDimension * 0.038f)
            // brick wall
            val cols = listOf(Color(0xFFB84A39),
                Color(0xFFE08A3C), Color(0xFFF0C25E),
                Color(0xFF4FD1A5), Color(0xFF6EC1E4),
                Color(0xFF9A6BC4))
            val bw = w * 0.92f / 6f; val bh = h * 0.042f
            bricks.forEachIndexed { i, hp ->
                if (hp == 0) return@forEachIndexed
                val r = i / 6; val c = i % 6
                val x = w * 0.04f + c * bw + 3f
                val y = h * 0.145f + r * bh + 2.5f
                val col = cols[(r + c) % cols.size]
                drawRoundRect(Brush.verticalGradient(listOf(
                    col.copy(alpha = 0.55f + hp * 0.15f),
                    col.copy(alpha = 0.35f + hp * 0.12f)),
                    startY = y, endY = y + bh),
                    Offset(x, y), Size(bw - 6f, bh - 5f),
                    CornerRadius(bh * 0.22f, bh * 0.22f))
                drawRoundRect(
                    if (hp >= 3) Amber
                    else Color.White.copy(alpha = 0.30f),
                    Offset(x, y), Size(bw - 6f, bh - 5f),
                    CornerRadius(bh * 0.22f, bh * 0.22f),
                    style = Stroke(
                        width = if (hp >= 3) 2.4f else 1.4f))
                if (hp == 2 && Perf.tier > 0) drawLine(
                    Color.Black.copy(alpha = 0.5f),
                    Offset(x + bw * 0.25f, y + bh * 0.2f),
                    Offset(x + bw * 0.5f, y + bh * 0.55f), 2f,
                    cap = StrokeCap.Round)
                if (hp >= 3) drawCircle(Amber, bh * 0.13f,
                    Offset(x + bw / 2 - 3f, y + bh / 2 - 2.5f))
            }
            // bursts + ball trail
            bursts.forEach { p ->
                drawCircle(Amber.copy(
                    alpha = (1f - p[4] / 0.5f).coerceIn(0f, 1f)),
                    3.2f, Offset(p[0] * w, p[1] * h))
            }
            trail.forEach { p ->
                val fade = 1f - p[2] / 0.32f
                drawCircle(Amber.copy(alpha = 0.35f * fade),
                    size.minDimension * 0.014f * fade + 1f,
                    Offset(p[0] * w, p[1] * h))
            }
            // moon-ball
            if (running || over) {
                val bc = Offset(ballX * w, ballY * h)
                drawGlow(bc, size.minDimension * 0.07f, Amber, 0.5f)
                drawCircle(Brush.radialGradient(listOf(
                    Color(0xFFFFF8E7), Color(0xFFF0C25E)),
                    center = bc - Offset(4f, 4f),
                    radius = size.minDimension * 0.045f),
                    size.minDimension * 0.021f, bc)
            }
            // paddle with owl eyes
            val py = h * 0.888f
            drawGlow(Offset(paddleX * w, py), paddleHalf * w * 1.4f,
                Amber, 0.28f)
            drawRoundRect(Brush.horizontalGradient(listOf(
                Color(0xFFB8862B), Amber, Color(0xFFB8862B))),
                Offset((paddleX - paddleHalf) * w, py),
                Size(paddleHalf * 2 * w, h * 0.024f),
                CornerRadius(h * 0.012f, h * 0.012f))
            listOf(-0.35f, 0.35f).forEach { fx ->
                val eye = Offset(
                    (paddleX + fx * paddleHalf) * w, py + h * 0.012f)
                drawCircle(Color(0xFF241B10), h * 0.0075f, eye)
                drawCircle(Color.White, h * 0.0028f,
                    eye + Offset(-1.5f, -1.5f))
            }
            drawVignette(0.32f)
        }
        Box(Modifier.fillMaxSize().consumeGameGestures(
            onDown = { pos ->
                if (running) paddleX = pos.x.coerceIn(0.06f, 0.94f)
            },
            onTap = { tap() },
            onDrag = { d ->
                if (running) paddleX = (paddleX + d.x * 1.2f)
                    .coerceIn(0.06f, 0.94f)
            }))
        GameHud("Owl Breakout",
            "Level $level · ${"♥".repeat(lives.coerceAtLeast(0))} · Best $best",
            "★ $score")
        if (running) LevelBanner(level,
            "faster ball · tougher bricks")
        if (!running) Box(Modifier.fillMaxSize()
            .padding(start = 56.dp, end = 20.dp),
            contentAlignment = Alignment.Center) {
            if (over) GameOverCard("Out of balls — ★ $score",
                "Reached level $level · Best $best") { start() }
            else StartCard(Icons.Outlined.SportsTennis,
                "Owl Breakout",
                "Drag to slide the paddle, tap to launch the " +
                    "moon-ball. Smash the wall to level up — " +
                    "faster ball, tougher bricks, narrower paddle!",
                "Start smashing") { start() }
        }
        if (running && stuck)
            HintPill("Tap to launch · drag to aim 🎾")
    }
}

// ---- 12 · Lantern Sort (new) ---------------------------------------
// Pour colours between glass lanterns until each holds one pure
// colour. Levels add colours and tangled top layers; generation
// is a cascade pattern that is always solvable (never a dead
// board), with colour/order shuffled every attempt.

private val SORT_COLORS = listOf(
    Color(0xFFF0C25E), Color(0xFF6EC1E4), Color(0xFFD96C8A),
    Color(0xFF4FD1A5), Color(0xFF9A6BC4), Color(0xFFE08A3C),
    Color(0xFFE05252), Color(0xFF80CBC4))

private fun sortShape(level: Int): Pair<Int, Int> = when (level) {
    1 -> 3 to 1; 2 -> 4 to 1; 3 -> 4 to 2; 4 -> 5 to 2
    5 -> 6 to 2; 6 -> 6 to 3; 7 -> 7 to 3; else -> 8 to 3
}

private fun sortBoard(level: Int): List<List<Int>> {
    val (colors, layers) = sortShape(level)
    val perm = (0 until colors).shuffled()
    val tubes = (0 until colors).map { i ->
        List(4 - layers) { perm[i] } +
            (1..layers).map { perm[(i + it) % colors] }
    } + listOf(emptyList(), emptyList())
    return tubes.shuffled()
}

@Composable
private fun SortGame(onScore: () -> Unit) {
    val ctx = LocalContext.current
    var level by remember { mutableIntStateOf(1) }
    var tubes by remember { mutableStateOf(sortBoard(1)) }
    var selected by remember { mutableStateOf<Int?>(null) }
    var moves by remember { mutableIntStateOf(0) }
    var totalScore by remember { mutableIntStateOf(0) }
    var best by remember {
        mutableIntStateOf(ArcadeScores.best(ctx, "sort")) }
    var cleared by remember { mutableStateOf(false) }
    var history by remember {
        mutableStateOf<List<List<List<Int>>>>(emptyList()) }
    var t by remember { mutableFloatStateOf(0f) }
    val (colorCount, _) = sortShape(level)
    val levelScore = max(50, level * 120 - moves * 5)

    fun loadLevel(lv: Int) {
        tubes = sortBoard(lv); selected = null; moves = 0
        history = emptyList(); cleared = false
        ArcadeScores.notePlayed(ctx)
    }
    fun isPure(tube: List<Int>) =
        tube.size == 4 && tube.all { it == tube.first() }
    fun tapTube(i: Int) {
        if (cleared) return
        val from = selected
        if (from == null) {
            if (tubes[i].isNotEmpty() && !isPure(tubes[i]))
                selected = i
            return
        }
        if (from == i) { selected = null; return }
        val src = tubes[from]; val dst = tubes[i]
        val color = src.lastOrNull() ?: run {
            selected = null; return }
        val run = src.asReversed().takeWhile { it == color }.size
        val space = 4 - dst.size
        val canPour = space > 0 &&
            (dst.isEmpty() || dst.last() == color)
        if (!canPour) {
            // Switch grip to the tapped lantern instead.
            selected = if (dst.isNotEmpty() && !isPure(dst)) i
                else null
            return
        }
        val amount = min(run, space)
        history = (history + listOf(tubes)).takeLast(60)
        tubes = tubes.mapIndexed { idx, tube ->
            when (idx) {
                from -> tube.dropLast(amount)
                i -> tube + List(amount) { color }
                else -> tube
            }
        }
        moves++; selected = null
        if (tubes.all { it.isEmpty() || isPure(it) }) {
            cleared = true
            ArcadeScores.submit(ctx, "sort", totalScore +
                max(50, level * 120 - moves * 5))
            best = ArcadeScores.best(ctx, "sort"); onScore()
        }
    }
    LaunchedEffect(Unit) {
        var last = System.nanoTime()
        while (true) {
            delay(if (Perf.tier <= 0) 50 else 33)
            val now = System.nanoTime()
            t += ((now - last) / 1e9f).coerceAtMost(0.05f)
            last = now
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0xFF0F0D08))) {
        Canvas(Modifier.fillMaxSize()) {
            drawArcadeBackdrop(Color(0xFF1E1B11),
                Color(0xFF14110C), t, 113)
        }
        Box(Modifier.fillMaxSize().consumeGameGestures())
        Column(Modifier.fillMaxSize().statusBarsPadding()
            .padding(start = 18.dp, end = 18.dp, top = 80.dp,
                bottom = 74.dp)
            .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$colorCount colours · $moves pours" +
                if (selected != null) " · now tap where to pour"
                else " · tap a lantern to pick it up",
                color = Color(0xFFBFE8E0), fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(18.dp))
            // Lanterns in equal rows (spacers keep widths equal).
            tubes.indices.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { i ->
                        val tube = tubes[i]
                        val pure = isPure(tube)
                        val lift by animateFloatAsState(
                            if (selected == i) -16f else 0f,
                            spring(dampingRatio = 0.6f,
                                stiffness = 380f), label = "lift$i")
                        Column(Modifier.weight(1f)
                            .graphicsLayer { translationY = lift }
                            .clickable { tapTube(i) },
                            horizontalAlignment =
                                Alignment.CenterHorizontally) {
                            // cap + ring
                            Box(Modifier.width(30.dp).height(7.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (pure) Amber
                                    else Color(0xFF8A7A52)))
                            Spacer(Modifier.height(3.dp))
                            Box(Modifier.fillMaxWidth()
                                .height(148.dp)
                                .shadow(if (pure) 16.dp else 6.dp,
                                    RoundedCornerShape(
                                        bottomStart = 18.dp,
                                        bottomEnd = 18.dp,
                                        topStart = 8.dp,
                                        topEnd = 8.dp))
                                .clip(RoundedCornerShape(
                                    bottomStart = 18.dp,
                                    bottomEnd = 18.dp,
                                    topStart = 8.dp, topEnd = 8.dp))
                                .background(Color.White
                                    .copy(alpha = 0.05f))
                                .border(
                                    if (selected == i) 2.5.dp
                                    else 1.5.dp,
                                    when {
                                        selected == i -> Amber
                                        pure -> Amber
                                            .copy(alpha = 0.85f)
                                        else -> Color(0xFFBFE8E0)
                                            .copy(alpha = 0.45f)
                                    },
                                    RoundedCornerShape(
                                        bottomStart = 18.dp,
                                        bottomEnd = 18.dp,
                                        topStart = 8.dp,
                                        topEnd = 8.dp))
                                .padding(5.dp)) {
                                Column(Modifier.fillMaxSize(),
                                    verticalArrangement =
                                        Arrangement.Bottom) {
                                    tube.asReversed().forEach { c ->
                                        Box(Modifier.fillMaxWidth()
                                            .height(31.dp)
                                            .clip(RoundedCornerShape(
                                                7.dp))
                                            .background(Brush
                                                .verticalGradient(
                                                    listOf(
                                                        SORT_COLORS[c],
                                                        SORT_COLORS[c]
                                                            .copy(
                                                                alpha =
                                                                0.6f))))) {
                                            Box(Modifier
                                                .align(Alignment.TopStart)
                                                .padding(start = 5.dp,
                                                    top = 3.dp)
                                                .width(7.dp)
                                                .height(22.dp)
                                                .clip(
                                                    RoundedCornerShape(
                                                        4.dp))
                                                .background(Color.White
                                                    .copy(alpha = 0.35f)))
                                        }
                                        Spacer(Modifier.height(2.dp))
                                    }
                                }
                                if (pure) Box(
                                    Modifier.align(Alignment.TopEnd)
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(Amber),
                                    contentAlignment =
                                        Alignment.Center) {
                                    Icon(Icons.Outlined.Check, "Pure",
                                        tint = Color.Black,
                                        modifier = Modifier.size(15.dp))
                                }
                            }
                        }
                    }
                    repeat(4 - row.size) {
                        Spacer(Modifier.weight(1f)) }
                }
                Spacer(Modifier.height(20.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SebPill("Undo",
                    containerColor = GamesStyle.surface.copy(alpha = 0.9f),
                    contentColor = if (history.isNotEmpty()) Amber
                        else Color(0xFF8A8274),
                    borderColor = if (history.isNotEmpty()) Amber
                        else Color(0xFF5A5348),
                    icon = Icons.Outlined.Replay,
                    fontSize = 13.5.sp, minHeight = 40.dp,
                    onClick = if (history.isNotEmpty() &&
                        !cleared) ({
                        tubes = history.last()
                        history = history.dropLast(1)
                        moves = max(0, moves - 1); selected = null
                    }) else null)
                SebPill("Shuffle level",
                    containerColor = GamesStyle.surface.copy(alpha = 0.9f),
                    contentColor = Amber,
                    borderColor = Amber.copy(alpha = 0.6f),
                    icon = Icons.Outlined.Refresh,
                    fontSize = 13.5.sp, minHeight = 40.dp,
                    onClick = { loadLevel(level) })
            }
        }
        GameHud("Lantern Sort",
            "Level $level · Best $best · one colour each",
            "★ ${totalScore + if (cleared) levelScore else 0}")
        if (!cleared) LevelBanner(level,
            "$colorCount colours to untangle")
        if (cleared) Box(Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center) {
            GameOverCard("Level $level lit! 🏮 ★ $levelScore",
                "$moves pours · run ★ ${totalScore + levelScore} · Best $best",
                button = "Level ${level + 1} →") {
                totalScore += levelScore; level++
                loadLevel(level)
            }
        }
    }
}

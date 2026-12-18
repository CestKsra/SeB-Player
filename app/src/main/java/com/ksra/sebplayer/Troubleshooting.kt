package com.ksra.sebplayer

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.ManageSearch
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.system.exitProcess

// ---------------------------------------------------------------------------
// Troubleshooting menu (v2.6.9, Shehab): a calm bottom sheet that appears by
// itself when SeB detects trouble — main-thread stall (watchdog heartbeat),
// a library scan running far too long, low memory, or repeated crashes
// (Safe Mode) — and is also reachable manually from Settings.
//
// Safety contract, absolute: every action here is non-destructive. Nothing
// in this file ever deletes user media, the Vault, books, profiles,
// settings or history. "Clear cache only" touches cacheDir,
// externalCacheDir and filesDir/posters — the same set Storage Doctor
// already clears — and nothing else. Diagnostics contain device/app facts
// and the crash-log tail only: no file names, no library, no Vault data.
//
// No spam: one sheet at a time (first cause wins), auto-shows are at most
// one per 30 minutes, dismissing starts the cooldown, and a pending event
// survives process death for up to 24h so a hang-then-kill still explains
// itself on the next launch.
//
// Hooks the parent wires (see report): Troubleshooting.onAppStart(ctx) in
// MainActivity.onCreate after SafeMode.onStart, TroubleshootingHost(...) once
// at the root of the Compose tree, and markScanStarted/markScanFinished
// around the library scan. Everything else is self-contained.
// ---------------------------------------------------------------------------

enum class TroubleCause {
    MANUAL, MAIN_THREAD_STALL, SCAN_TIMEOUT, LOW_MEMORY, REPEATED_CRASH
}

/** [detail] is language-neutral (e.g. "6s", "180 MB"); the sheet words it. */
data class TroubleEvent(
    val cause: TroubleCause,
    val detail: String = "",
    val atMs: Long = System.currentTimeMillis()
)

object Troubleshooting {
    private const val PREFS = "seb_troubleshooting"
    /** Auto-show at most once per this window; manual entry ignores it. */
    const val AUTO_COOLDOWN_MS = 30L * 60_000
    /** A scan flag older than this (with no progress note) is "too long". */
    const val SCAN_TIMEOUT_MS = 120_000L
    private const val PENDING_MAX_AGE_MS = 24L * 3_600_000

    private val lock = Any()
    private var restored = false

    /** The event waiting to be shown; observed by [TroubleshootingHost]. */
    var pending by mutableStateOf<TroubleEvent?>(null)
        private set

    /** True while the manual Settings sheet is open: auto reports are
     *  dropped then (the user already has the menu; never stack sheets). */
    @Volatile var manualSheetOpen = false

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Call once per process start (MainActivity.onCreate, after
     * SafeMode.onStart — SafeMode.active is cleared ~8s after a stable
     * Home, so reading it late would miss the repeated-crash signal).
     * Restores a persisted pending event, checks the crash flag, and
     * starts the watchdog. Safe to call again; later calls are no-ops
     * except for the (idempotent) watchdog start.
     */
    fun onAppStart(ctx: Context) {
        val app = ctx.applicationContext
        synchronized(lock) {
            if (!restored) {
                restored = true
                runCatching {
                    val p = prefs(app)
                    val name = p.getString("pending_cause", null)
                    val at = p.getLong("pending_at", 0L)
                    // v2.7.2: a pending event from an older
                    // versionCode (or the legacy unversioned
                    // scheme) is stale — never accuse this
                    // build with it. A REPEATED_CRASH event is
                    // only real while SafeMode is genuinely
                    // armed by current-version crashes.
                    val pendingVersion =
                        p.getLong("pending_version", Long.MIN_VALUE)
                    val staleVersion =
                        pendingVersion != sebVersionCode(app)
                    val cause = name?.let {
                        runCatching { TroubleCause.valueOf(it) }.getOrNull()
                    }
                    if (cause != null && cause != TroubleCause.MANUAL &&
                        !staleVersion &&
                        (cause != TroubleCause.REPEATED_CRASH ||
                            SafeMode.active) &&
                        System.currentTimeMillis() - at in 0..PENDING_MAX_AGE_MS
                    ) {
                        pending = TroubleEvent(
                            cause, p.getString("pending_detail", "") ?: "", at)
                    } else if (name != null) {
                        clearPersistedLocked(app)
                    }
                    // A scan flag from a dead process is stale, not a
                    // live timeout: drop it silently (a watchdog report
                    // before the kill would already be persisted above).
                    val scanAt = p.getLong("scan_started_at", 0L)
                    if (scanAt > 0 &&
                        System.currentTimeMillis() - scanAt > SCAN_TIMEOUT_MS
                    ) p.edit().remove("scan_started_at").apply()
                }
            }
        }
        checkRepeatedCrash(app)
        TroubleshootingWatchdog.start(app)
    }

    /**
     * Queue an auto-detected problem. Returns false (silently) when a
     * sheet is already pending or the cooldown is still running — the
     * watchdog may call this every second during a stall; only the
     * first accepted report ever shows.
     */
    fun report(ctx: Context, cause: TroubleCause, detail: String = ""): Boolean {
        val app = ctx.applicationContext
        // Never claim repeated crashes unless Safe Mode is
        // genuinely armed (current version, inside window).
        if (cause == TroubleCause.REPEATED_CRASH &&
            !SafeMode.active) return false
        synchronized(lock) {
            if (pending != null || manualSheetOpen) return false
            val now = System.currentTimeMillis()
            val last = runCatching {
                prefs(app).getLong("last_auto_shown_at", 0L)
            }.getOrDefault(0L)
            if (now - last < AUTO_COOLDOWN_MS) return false
            val event = TroubleEvent(cause, detail, now)
            pending = event
            runCatching {
                prefs(app).edit()
                    .putLong("last_auto_shown_at", now)
                    .putString("pending_cause", cause.name)
                    .putString("pending_detail", detail)
                    .putLong("pending_version", sebVersionCode(app))
                    .putLong("pending_at", now)
                    .apply()
            }
            return true
        }
    }

    /** Manual open (bypasses cooldown). The Settings row keeps its own
     *  local sheet state instead; this is for any other entry point. */
    fun showManual() {
        synchronized(lock) {
            if (pending == null)
                pending = TroubleEvent(TroubleCause.MANUAL)
        }
    }

    /** Dismiss the pending sheet and start the no-spam cooldown. */
    fun dismiss(ctx: Context) {
        synchronized(lock) {
            pending = null
            runCatching {
                prefs(ctx).edit()
                    .putLong("last_auto_shown_at", System.currentTimeMillis())
                    .remove("pending_cause").remove("pending_detail")
                    .remove("pending_version")
                    .remove("pending_at")
                    .apply()
            }
        }
    }

    private fun clearPersistedLocked(ctx: Context) {
        runCatching {
            prefs(ctx).edit()
                .remove("pending_cause").remove("pending_detail")
                .remove("pending_version")
                .remove("pending_at").apply()
        }
    }

    // ---- scan timeout flag -------------------------------------------
    // Parent hooks: markScanStarted when a library scan begins,
    // markScanFinished when it ends (success, failure or cancel).
    // Optional noteScanProgress from scan progress callbacks re-arms the
    // clock, so a genuinely huge library that is still making progress
    // never trips the timeout; without it, >2 min reads as "taking
    // longer than usual" (worded that way, never "failed").

    fun markScanStarted(ctx: Context) = noteScanProgress(ctx)

    fun noteScanProgress(ctx: Context) {
        runCatching {
            prefs(ctx).edit()
                .putLong("scan_started_at", System.currentTimeMillis())
                .apply()
        }
    }

    fun markScanFinished(ctx: Context) {
        runCatching {
            prefs(ctx).edit().remove("scan_started_at").apply()
        }
    }

    /** Watchdog tick: report once per over-long scan, then disarm. */
    fun checkScanTimeout(ctx: Context) {
        val started = runCatching {
            prefs(ctx).getLong("scan_started_at", 0L)
        }.getOrDefault(0L)
        if (started <= 0) return
        val age = System.currentTimeMillis() - started
        if (age < SCAN_TIMEOUT_MS) return
        // Disarm first: one report per scan even if the cooldown or an
        // already-pending sheet swallows this one.
        markScanFinished(ctx)
        report(ctx, TroubleCause.SCAN_TIMEOUT, "${age / 60_000} min")
    }

    // ---- low memory ---------------------------------------------------

    /** Cheap enough for the watchdog's 15s tick. */
    fun checkLowMemory(ctx: Context) {
        runCatching {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE)
                as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            val floor = maxOf(mi.threshold, 120L * 1024 * 1024)
            val rt = Runtime.getRuntime()
            val heapFree = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())
            val heapTight = heapFree < 24L * 1024 * 1024 &&
                (rt.totalMemory() - rt.freeMemory()) >
                    rt.maxMemory() * 0.88
            if (mi.lowMemory || mi.availMem < floor || heapTight) {
                report(ctx, TroubleCause.LOW_MEMORY,
                    "${mi.availMem / (1024 * 1024)} MB")
            }
        }
    }

    /** Optional hook for Activity/Application.onTrimMemory. */
    fun onTrimMemory(ctx: Context, level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
            checkLowMemory(ctx)
    }

    // ---- repeated crash ------------------------------------------------

    /** Safe Mode = >=2 genuine uncaught crashes in this
     *  version inside the window (CrashLog.kt). Nothing else
     *  may raise the repeated-crash sheet. */
    fun checkRepeatedCrash(ctx: Context) {
        if (SafeMode.active)
            report(ctx, TroubleCause.REPEATED_CRASH, "Safe mode on")
    }

    // ---- safe actions --------------------------------------------------

    /**
     * Cache ONLY: cacheDir, externalCacheDir, filesDir/posters (the
     * Storage Doctor set). Roots themselves are kept; children are
     * deleted. Canonical-path guard so a symlinked/odd root can never
     * widen the blast radius. Blocking — call from IO. Returns bytes
     * freed (bounded measurement, so "about" on a huge cache).
     * NEVER touches media, Vault, books, profiles or settings.
     */
    fun clearCacheOnly(ctx: Context): Long {
        val app = ctx.applicationContext
        val roots = listOfNotNull(
            app.cacheDir, app.externalCacheDir,
            File(app.filesDir, "posters")
        )
        var freed = 0L
        for (root in roots) {
            runCatching {
                if (!root.isDirectory) return@runCatching
                val canon = root.canonicalPath
                val allowed = listOfNotNull(
                    app.cacheDir?.canonicalPath,
                    app.externalCacheDir?.canonicalPath,
                    File(app.filesDir, "posters").canonicalPath
                )
                if (canon !in allowed) return@runCatching
                val before = boundedBytes(root)
                root.listFiles()?.forEach { child ->
                    runCatching {
                        if (child.canonicalPath.startsWith(canon + File.separator))
                            child.deleteRecursively()
                    }
                }
                freed += (before - boundedBytes(root)).coerceAtLeast(0)
            }
        }
        return freed
    }

    /** Directory size with an entry budget so measuring a bloated cache
     *  can never itself hang the sheet. */
    private fun boundedBytes(root: File, budget: IntArray = intArrayOf(4000)): Long {
        if (budget[0]-- <= 0) return 0
        if (!root.exists()) return 0
        if (!root.isDirectory) return root.length()
        return root.listFiles()?.sumOf { boundedBytes(it, budget) } ?: 0
    }

    /**
     * Restart SeB cleanly. Playback/downloads stop (the sheet warns and
     * asks for a second tap); all data, Vault and profiles are untouched
     * — this is a process restart, not a reset.
     */
    fun restartApp(ctx: Context) {
        val app = ctx.applicationContext
        runCatching {
            val intent = app.packageManager
                .getLaunchIntentForPackage(app.packageName)
                ?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TASK)
                }
            if (intent != null) app.startActivity(intent)
        }
        runCatching { (ctx as? Activity)?.finishAffinity() }
        exitProcess(0)
    }

    // ---- diagnostics / report -----------------------------------------

    /**
     * Plain-text diagnostics for Share / Send report. Device and app
     * facts + crash-log tail only — no file names, titles, paths,
     * library, Vault or profile data. Blocking (bounded file reads) —
     * call from IO.
     */
    fun diagnostics(ctx: Context, event: TroubleEvent): String {
        val app = ctx.applicationContext
        val version = runCatching {
            val i = app.packageManager.getPackageInfo(app.packageName, 0)
            "${i.versionName} (${if (Build.VERSION.SDK_INT >= 28)
                i.longVersionCode else @Suppress("DEPRECATION") i.versionCode})"
        }.getOrDefault("?")
        val mem = runCatching {
            val am = app.getSystemService(Context.ACTIVITY_SERVICE)
                as ActivityManager
            val mi = ActivityManager.MemoryInfo(); am.getMemoryInfo(mi)
            "${mi.availMem / (1024 * 1024)} MB free of " +
                "${mi.totalMem / (1024 * 1024)} MB" +
                (if (mi.lowMemory) " (low)" else "")
        }.getOrDefault("?")
        val freeStorage = runCatching {
            android.os.StatFs(app.filesDir.absolutePath)
                .availableBytes / (1024 * 1024)
        }.getOrDefault(-1)
        val cacheMb = runCatching {
            boundedBytes(app.cacheDir) / (1024 * 1024)
        }.getOrDefault(-1)
        val crash = runCatching { CrashLog.read(app) }.getOrDefault("")
        return buildString {
            appendLine("SeB Player troubleshooting report")
            appendLine("Problem: ${event.cause.name}" +
                (if (event.detail.isNotBlank()) " (${event.detail})" else ""))
            appendLine("When: ${java.util.Date(event.atMs)}")
            appendLine("App: SeB Player $version")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} · " +
                "Android ${Build.VERSION.RELEASE}")
            appendLine("Performance: ${Perf.tierLabel} · " +
                "${"%.1f".format(Perf.ramGb)} GB RAM · " +
                "mode ${Settings.performanceMode}")
            appendLine("Memory: $mem")
            appendLine("Free storage: $freeStorage MB · cache about $cacheMb MB")
            appendLine("Safe mode: ${if (SafeMode.active) "ON" else "off"}")
            appendLine("Language: ${Settings.appLanguage.ifBlank { "not chosen" }}")
            appendLine("Player now: " + runCatching {
                sanitizeDiagnostic(
                    PlayerDiagnostics.snapshotLine())
            }.getOrDefault("?"))
            appendLine("No media, Vault, book or profile data is included.")
            val checks = runCatching {
                SebDiagnosticsAll.formatReport(
                    "--- problem diagnostics ---",
                    SebDiagnosticsAll.run(app))
            }.getOrDefault("")
            if (checks.isNotBlank()) {
                appendLine()
                appendLine(checks)
            }
            val diag = runCatching {
                DiagnosticsLog.read(app, maxLines = 60)
            }.getOrDefault("")
            if (diag.isNotBlank()) {
                appendLine()
                appendLine("--- recent logs ---")
                appendLine(diag)
            }
            if (crash.isNotBlank()) {
                appendLine()
                appendLine("--- crash log (tail) ---")
                append(crash.takeLast(4000))
            }
        }
    }

    enum class ReportResult { SENT, QUEUED }

    /**
     * Send via the existing Contact flow (same endpoint, payload shape
     * and honest sent/queued semantics as About → Contact Me): SENT only
     * on the worker's {ok:true}, otherwise queued encrypted on-device
     * for automatic retry. Only ever called from the user's explicit
     * tap. Blocking — call from IO.
     */
    fun sendReport(ctx: Context, event: TroubleEvent): ReportResult {
        val app = ctx.applicationContext
        DiagnosticsLog.error(app,
            "troubleshooting report ${event.cause.name} " +
                event.detail)
        val version = runCatching {
            app.packageManager.getPackageInfo(app.packageName, 0).versionName
        }.getOrNull() ?: "?"
        val payload = JSONObject()
            .put("kind", "Problem")
            .put("title", "Troubleshooting: ${event.cause.name}")
            .put("email", "")
            .put("message", diagnostics(app, event).take(7000))
            .put("appVersion", version)
            .put("android", Build.VERSION.RELEASE)
            .put("device", Build.MANUFACTURER + " " + Build.MODEL)
            .put("performance", Settings.performanceMode +
                " (" + Perf.tierLabel + ")")
            .put("website", "")
            .toString()
        return if (ContactQueue.post(payload)) ReportResult.SENT
        else {
            ContactQueue.enqueue(app, payload)
            ReportResult.QUEUED
        }
    }
}

/**
 * Main-thread watchdog: a heartbeat runnable re-posts itself on the main
 * looper every second; a low-priority daemon thread watches the beat.
 * If the beat is stale for >=5s across several nominal watchdog ticks,
 * the UI was frozen and a stall is reported (the sheet can only appear
 * once the main thread recovers — or on next launch, via the persisted
 * pending event, if the user kills SeB first).
 *
 * False-positive guards:
 * - 8s startup grace (cold start legitimately blocks the main thread).
 * - If the watchdog's own tick gap is large, the whole process was
 *   frozen/dozing — the baseline resets instead of blaming the UI.
 * - One report per stall episode; the 30-min cooldown caps the rest.
 * - Optional onForeground/onBackground hooks pause reporting while
 *   backgrounded (without them, a backgrounded main thread still runs
 *   the heartbeat, so this is belt-and-braces, not a requirement).
 * Every 15s the same thread also runs the scan-timeout and low-memory
 * checks. All checks are runCatching-wrapped: the watchdog must never
 * be the thing that crashes SeB.
 */
object TroubleshootingWatchdog {
    private const val HEARTBEAT_MS = 1_000L
    private const val STALL_MS = 5_000L
    private const val STARTUP_GRACE_MS = 8_000L
    private const val PERIODIC_MS = 15_000L

    @Volatile private var started = false
    @Volatile private var foreground = true
    @Volatile private var lastBeatMs = 0L
    @Volatile private var graceUntilMs = 0L

    fun start(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        val now = SystemClock.elapsedRealtime()
        lastBeatMs = now
        graceUntilMs = now + STARTUP_GRACE_MS
        val handler = Handler(Looper.getMainLooper())
        val beat = object : Runnable {
            override fun run() {
                lastBeatMs = SystemClock.elapsedRealtime()
                handler.postDelayed(this, HEARTBEAT_MS)
            }
        }
        handler.post(beat)
        Thread({
            var lastTick = SystemClock.elapsedRealtime()
            var reportedBeat = -1L
            var lastPeriodic = 0L
            while (true) {
                runCatching { Thread.sleep(HEARTBEAT_MS) }
                runCatching {
                    val tick = SystemClock.elapsedRealtime()
                    val tickGap = tick - lastTick
                    lastTick = tick
                    if (tickGap > 2_500) {
                        // Process was frozen/dozing: not a UI stall.
                        lastBeatMs = tick
                        reportedBeat = -1L
                    } else if (foreground && tick >= graceUntilMs) {
                        val beatAt = lastBeatMs
                        val stale = tick - beatAt
                        if (stale >= STALL_MS && beatAt != reportedBeat) {
                            reportedBeat = beatAt
                            Troubleshooting.report(
                                app, TroubleCause.MAIN_THREAD_STALL,
                                "${stale / 1000}s")
                        }
                    }
                    if (tick - lastPeriodic >= PERIODIC_MS) {
                        lastPeriodic = tick
                        Troubleshooting.checkScanTimeout(app)
                        if (foreground) Troubleshooting.checkLowMemory(app)
                    }
                }
            }
        }, "seb-troubleshooting-watchdog").apply {
            isDaemon = true
            priority = (Thread.NORM_PRIORITY - 2).coerceAtLeast(Thread.MIN_PRIORITY)
            start()
        }
    }

    /** Optional lifecycle hooks (e.g. ON_RESUME / ON_PAUSE). */
    fun onForeground() {
        foreground = true
        val now = SystemClock.elapsedRealtime()
        lastBeatMs = now
        graceUntilMs = maxOf(graceUntilMs, now + 3_000)
    }

    fun onBackground() {
        foreground = false
    }
}

// ---------------------------------------------------------------------------
// UI
// ---------------------------------------------------------------------------

/**
 * Root host: place ONCE near the top of MainActivity's Compose tree
 * (inside the theme). Shows the sheet automatically when the watchdog /
 * checks queue an event. [onRetryScan] should trigger a library rescan
 * (e.g. `{ refreshTick++ }`); [onOpenHealthCheck] may navigate to
 * Settings → Privacy instead of the sheet's inline Health Check.
 */
@Composable
fun TroubleshootingHost(
    onRetryScan: (() -> Unit)? = null,
    onOpenHealthCheck: (() -> Unit)? = null
) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { Troubleshooting.onAppStart(ctx) }
    val event = Troubleshooting.pending
    if (event != null) {
        TroubleshootingSheet(
            event = event,
            onDismiss = { Troubleshooting.dismiss(ctx) },
            onRetryScan = onRetryScan,
            onOpenHealthCheck = onOpenHealthCheck
        )
    }
}

/**
 * Manual Settings entry: a row matching the Settings cards that opens
 * the same sheet locally (no cooldown side effects). One-line hook in
 * Screens.kt, e.g. inside the Health Check card:
 * `TroubleshootingEntryRow(onRetryScan = onManualScan)`.
 */
@Composable
fun TroubleshootingEntryRow(onRetryScan: (() -> Unit)? = null) {
    var show by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(Card)
            .border(1.dp, GoldBorder, RoundedCornerShape(18.dp))
            .clickable { show = true }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(13.dp))
                .background(Amber.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Outlined.Build,
                Settings.tr("Troubleshooting", "حل المشاكل"),
                tint = Amber, modifier = Modifier.size(23.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(Settings.tr("Troubleshooting", "حل المشاكل"),
                color = TextMain, fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold)
            Text(
                Settings.tr(
                    "Safe fixes if SeB hangs or slows down",
                    "حلول آمنة لو SeB علّق أو بقى بطيء"),
                color = TextMuted, fontSize = 13.sp, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Outlined.ArrowForward, null,
            tint = TextMuted, modifier = Modifier.size(19.dp))
    }
    if (show) {
        DisposableEffect(Unit) {
            Troubleshooting.manualSheetOpen = true
            onDispose { Troubleshooting.manualSheetOpen = false }
        }
        TroubleshootingSheet(
            event = remember { TroubleEvent(TroubleCause.MANUAL) },
            onDismiss = { show = false },
            onRetryScan = onRetryScan
        )
    }
}

private fun causeIcon(cause: TroubleCause): ImageVector = when (cause) {
    TroubleCause.MANUAL -> Icons.Outlined.Build
    TroubleCause.MAIN_THREAD_STALL -> Icons.Outlined.HourglassEmpty
    TroubleCause.SCAN_TIMEOUT -> Icons.Outlined.ManageSearch
    TroubleCause.LOW_MEMORY -> Icons.Outlined.Memory
    TroubleCause.REPEATED_CRASH -> Icons.Outlined.BugReport
}

private fun causeTitle(cause: TroubleCause): String = when (cause) {
    TroubleCause.MANUAL -> Settings.tr(
        "Something not working?", "في حاجة مش شغالة؟")
    TroubleCause.MAIN_THREAD_STALL -> Settings.tr(
        "SeB froze for a moment", "SeB علّق لحظة")
    TroubleCause.SCAN_TIMEOUT -> Settings.tr(
        "Library scan is taking long", "مسح المكتبة واخد وقت طويل")
    TroubleCause.LOW_MEMORY -> Settings.tr(
        "Phone memory (RAM) is almost full",
        "ذاكرة التشغيل (RAM) قربت تتملي")
    TroubleCause.REPEATED_CRASH -> Settings.tr(
        "SeB closed unexpectedly a few times", "SeB قفل فجأة كذا مرة")
}

private fun causeBody(event: TroubleEvent): String {
    val d = event.detail
    return when (event.cause) {
        TroubleCause.MANUAL -> Settings.tr(
            "Pick a safe fix below. Start with Health Check if you're " +
                "not sure what's wrong.",
            "اختار حل آمن من تحت. لو مش عارف المشكلة فين، ابدأ بفحص الصحة.")
        TroubleCause.MAIN_THREAD_STALL -> Settings.tr(
            "The screen stopped responding" +
                (if (d.isNotBlank()) " for about $d" else "") +
                ". This can happen on heavy screens or weak phones. " +
                "Restarting SeB usually clears it.",
            "الشاشة وقفت عن الاستجابة" +
                (if (d.isNotBlank()) " حوالي $d" else "") +
                ". ده بيحصل أحياناً في الشاشات التقيلة أو الموبايلات " +
                "الضعيفة. إعادة تشغيل SeB غالباً بتحلها.")
        TroubleCause.SCAN_TIMEOUT -> Settings.tr(
            "Scanning your library is taking longer than usual" +
                (if (d.isNotBlank()) " (over $d)" else "") +
                ". A very large library or a slow storage card can do " +
                "this. You can retry the scan, or just wait — nothing " +
                "is broken.",
            "مسح المكتبة واخد وقت أطول من المعتاد" +
                (if (d.isNotBlank()) " (أكتر من $d)" else "") +
                ". مكتبة كبيرة أو كارت ذاكرة بطيء ممكن يعمل كده. " +
                "ممكن تعيد المسح، أو تستنى عادي — مفيش حاجة بايظة.")
        TroubleCause.LOW_MEMORY -> Settings.tr(
            "Your phone is running low on memory" +
                (if (d.isNotBlank()) " (about $d free)" else "") +
                ", so SeB may stutter or close. Clearing the cache or " +
                "restarting SeB frees memory safely.",
            "ذاكرة موبايلك قربت تتملي" +
                (if (d.isNotBlank()) " (فاضل حوالي $d)" else "") +
                "، فممكن SeB يهنّج أو يقفل. مسح الكاش أو إعادة تشغيل " +
                "SeB بيحرر ذاكرة بأمان.")
        TroubleCause.REPEATED_CRASH -> Settings.tr(
            "SeB closed unexpectedly more than once, so Safe Mode paused " +
                "heavy background work to keep it opening. Run Health " +
                "Check, or send a report so it can be fixed.",
            "SeB قفل فجأة أكتر من مرة، فالوضع الآمن وقّف الشغل التقيل " +
                "في الخلفية عشان البرنامج يفضل يفتح. شغّل فحص الصحة، " +
                "أو ابعت تقرير عشان المشكلة تتصلح.")
    }
}

/** Which action gets the filled amber button for each cause. */
private fun primaryAction(cause: TroubleCause): String = when (cause) {
    TroubleCause.SCAN_TIMEOUT -> "scan"
    TroubleCause.MANUAL -> "health"
    else -> "restart"
}

@Composable
private fun RowScope.TroubleAction(
    label: String,
    icon: ImageVector,
    primary: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val content: @Composable () -> Unit = {
        Icon(icon, null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(7.dp))
        SebLabel(label, fontSize = 13.5.sp, maxLines = 1)
    }
    if (primary) {
        Button(
            onClick = onClick, enabled = enabled,
            colors = ButtonDefaults.buttonColors(
                containerColor = Amber, contentColor = Color.Black),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f).height(54.dp),
            contentPadding = androidx.compose.foundation.layout
                .PaddingValues(horizontal = 8.dp)
        ) { content() }
    } else {
        OutlinedButton(
            onClick = onClick, enabled = enabled,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f).height(54.dp),
            contentPadding = androidx.compose.foundation.layout
                .PaddingValues(horizontal = 8.dp)
        ) {
            // OutlinedButton content color follows the theme primary
            // (Amber); SebLabel inherits it by design.
            content()
        }
    }
}

/**
 * The sheet itself: plain cause, reassurance, safe actions only.
 * Dismissible by swipe, backdrop, ✕ or "Not now". Smooth Material
 * sheet animation + animated status/health expansion; no decorative
 * motion, so weak devices stay smooth.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TroubleshootingSheet(
    event: TroubleEvent,
    onDismiss: () -> Unit,
    onRetryScan: (() -> Unit)? = null,
    onOpenHealthCheck: (() -> Unit)? = null
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember(event) { mutableStateOf<String?>(null) }
    var busy by remember(event) { mutableStateOf<String?>(null) }
    var health by remember(event) {
        mutableStateOf<List<Pair<String, String>>?>(null)
    }
    var confirmRestart by remember(event) { mutableStateOf(false) }
    val primary = primaryAction(event.cause)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    // Every dismissal animates the sheet down first — the
    // old direct onDismiss made it vanish abruptly.
    fun animatedDismiss() {
        scope.launch {
            runCatching { sheetState.hide() }
            onDismiss()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        // Opaque sheet on a near-opaque scrim (v2.7.2): the
        // default translucent scrim let Who's-watching text/
        // cards ghost through behind this sheet.
        containerColor = Card,
        scrimColor = Color.Black.copy(alpha = 0.82f)
    ) {
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
                .animateContentSize(tween(280)),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(46.dp).clip(CircleShape)
                        .background(Amber.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(causeIcon(event.cause), null, tint = Amber,
                        modifier = Modifier.size(24.dp))
                }
                Spacer(Modifier.width(12.dp))
                Text(causeTitle(event.cause), color = TextMain,
                    fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f))
                IconButton(onClick = { animatedDismiss() }) {
                    Icon(Icons.Outlined.Close,
                        Settings.tr("Close", "إغلاق"), tint = TextMuted)
                }
            }
            Text(causeBody(event), color = TextMuted, fontSize = 14.sp,
                lineHeight = 20.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Lock, null, tint = Amber,
                    modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    Settings.tr(
                        "Nothing here deletes your videos, Vault, " +
                            "books or profiles.",
                        "مفيش حاجة هنا بتمسح فيديوهاتك أو الخزنة أو " +
                            "الكتب أو البروفايلات."),
                    color = TextMain, fontSize = 12.5.sp)
            }

            // Safe actions, two per row, primary first for the cause.
            val actions = mutableListOf<String>()
            if (onRetryScan != null) actions += "scan"
            actions += listOf("cache", "health", "restart")
            actions.sortByDescending { it == primary }
            actions.chunked(2).forEach { rowActions ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    rowActions.forEach { action ->
                        when (action) {
                            "scan" -> TroubleAction(
                                Settings.tr("Retry scan", "إعادة المسح"),
                                Icons.Outlined.Refresh,
                                primary = action == primary,
                                enabled = busy == null
                            ) {
                                onRetryScan?.invoke()
                                animatedDismiss()
                            }
                            "cache" -> TroubleAction(
                                Settings.tr("Clear cache only",
                                    "مسح الكاش بس"),
                                Icons.Outlined.CleaningServices,
                                primary = action == primary,
                                enabled = busy == null
                            ) {
                                busy = "cache"; status = null
                                scope.launch {
                                    val freed = withContext(Dispatchers.IO) {
                                        runCatching {
                                            Troubleshooting.clearCacheOnly(ctx)
                                        }.getOrDefault(0L)
                                    }
                                    busy = null
                                    val mb = freed / (1024 * 1024)
                                    status = Settings.tr(
                                        "Cache cleared (about $mb MB). " +
                                            "Posters re-download when " +
                                            "needed; your media is untouched.",
                                        "اتمسح الكاش (حوالي $mb ميجا). " +
                                            "البوسترات هتنزل تاني عند " +
                                            "الحاجة، وملفاتك زي ما هي.")
                                }
                            }
                            "health" -> TroubleAction(
                                if (busy == "health") Settings.tr(
                                    "Checking…", "بيفحص…")
                                else Settings.tr(
                                    "Health check", "فحص الصحة"),
                                Icons.Outlined.HealthAndSafety,
                                primary = action == primary,
                                enabled = busy == null
                            ) {
                                if (onOpenHealthCheck != null) {
                                    animatedDismiss(); onOpenHealthCheck()
                                } else {
                                    busy = "health"; status = null
                                    scope.launch {
                                        health = withContext(Dispatchers.IO) {
                                            // All-systems problem
                                            // diagnostics first
                                            // (PASS/FAIL/UNKNOWN per
                                            // system), then the
                                            // legacy health facts.
                                            val checks = runCatching {
                                                SebDiagnosticsAll
                                                    .run(ctx)
                                            }.getOrDefault(
                                                emptyList())
                                            val rows = checks.map {
                                                "${it.system} · " +
                                                    it.name to
                                                    "[${it.status}] " +
                                                    it.detail }
                                            val legacy =
                                                runCatching {
                                                    HealthCheck
                                                        .run(ctx)
                                                }.getOrDefault(
                                                    emptyList())
                                            rows + legacy
                                        }
                                        busy = null
                                    }
                                }
                            }
                            else -> TroubleAction(
                                if (confirmRestart) Settings.tr(
                                    "Tap again to restart",
                                    "دوس تاني للإعادة")
                                else Settings.tr(
                                    "Restart SeB", "إعادة تشغيل SeB"),
                                Icons.Outlined.RestartAlt,
                                primary = action == primary,
                                enabled = busy == null
                            ) {
                                if (!confirmRestart) {
                                    confirmRestart = true
                                    status = Settings.tr(
                                        "Restarting stops playback and " +
                                            "downloads. Your library, Vault " +
                                            "and profiles stay as they are.",
                                        "الإعادة هتوقف التشغيل والتنزيلات. " +
                                            "مكتبتك والخزنة والبروفايلات " +
                                            "هيفضلوا زي ما هما.")
                                } else {
                                    Troubleshooting.restartApp(ctx)
                                }
                            }
                        }
                    }
                    if (rowActions.size == 1) Spacer(Modifier.weight(1f))
                }
            }

            AnimatedVisibility(
                visible = status != null || !health.isNullOrEmpty(),
                enter = fadeIn(tween(240)) + expandVertically(tween(280)),
                exit = fadeOut(tween(180)) + shrinkVertically(tween(220))
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    status?.let {
                        Text(it, color = Amber, fontSize = 13.sp,
                            lineHeight = 18.sp)
                    }
                    health?.forEach { (k, v) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text(k, color = TextMuted, fontSize = 13.sp,
                                modifier = Modifier.weight(1f))
                            Text(v, color = TextMain, fontSize = 13.sp,
                                modifier = Modifier.weight(1.4f))
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    modifier = Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    onClick = {
                        busy = "share"
                        scope.launch {
                            val text = withContext(Dispatchers.IO) {
                                runCatching {
                                    Troubleshooting.diagnostics(ctx, event)
                                }.getOrDefault("")
                            }
                            busy = null
                            if (text.isNotBlank()) runCatching {
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT,
                                        "SeB Player troubleshooting report")
                                    putExtra(Intent.EXTRA_TEXT, text)
                                }
                                ctx.startActivity(Intent.createChooser(
                                    send, Settings.tr(
                                        "Share diagnostics",
                                        "مشاركة التشخيص")))
                            }
                        }
                    },
                    enabled = busy == null
                ) {
                    Icon(Icons.Outlined.Share, null, tint = Amber,
                        modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    SebLabel(
                        Settings.tr("Share", "مشاركة"),
                        color = Amber, fontSize = 14.sp, maxLines = 1)
                }
                OutlinedButton(
                    modifier = Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    onClick = {
                        busy = "send"; status = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    Troubleshooting.sendReport(ctx, event)
                                }.getOrNull()
                            }
                            busy = null
                            status = when (result) {
                                Troubleshooting.ReportResult.SENT ->
                                    Settings.tr(
                                        "Report sent. Thank you 💛",
                                        "اتبعت التقرير. شكراً 💛")
                                else -> Settings.tr(
                                    "Couldn't send yet — queued on this " +
                                        "phone and will send automatically.",
                                    "لسه ما اتبعتش — محفوظ على الموبايل " +
                                        "وهيتبعت تلقائياً.")
                            }
                        }
                    },
                    enabled = busy == null
                ) {
                    Icon(Icons.Outlined.Send, null, tint = Amber,
                        modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    SebLabel(
                        if (busy == "send") Settings.tr(
                            "Sending…", "بيبعت…")
                        else Settings.tr("Send report", "إرسال تقرير"),
                        color = Amber, fontSize = 13.5.sp)
                }
            }
            Text(
                Settings.tr(
                    "Share / Send include only device and app " +
                        "diagnostics — never your files or library.",
                    "المشاركة والإرسال فيهم تشخيص الجهاز والبرنامج بس — " +
                        "مش ملفاتك ولا مكتبتك أبداً."),
                color = TextMuted, fontSize = 12.sp)
        }
    }
}

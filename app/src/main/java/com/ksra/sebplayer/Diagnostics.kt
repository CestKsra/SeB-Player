package com.ksra.sebplayer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Diagnostics log store (v2.7.1): one bounded on-device log that
 * every subsystem can append to, shown under
 * Profile -> Diagnostics & logs with Copy / Share / Send to
 * developer. Nothing leaves the phone until the user taps Send
 * (or Share) on that page.
 *
 * API for other workers (all safe from any thread, never throw):
 *   DiagnosticsLog.player(ctx, "started S01E02")
 *   DiagnosticsLog.subtitle(ctx, "no Arabic track found")
 *   DiagnosticsLog.download(ctx, "queued 1080p")
 *   DiagnosticsLog.error(ctx, "poster fetch failed", throwable)
 *   DiagnosticsLog.append(ctx, DiagnosticsLog.Category.APP, "…")
 *   DiagnosticsLog.read(ctx)                    // recent, all
 *   DiagnosticsLog.read(ctx, Category.PLAYER)   // one category
 *   DiagnosticsLog.report(ctx)                  // device/app + logs
 *   DiagnosticsLog.clear(ctx)
 *
 * Entries are single lines, sanitized on write: file paths, URIs,
 * URLs, emails and token-looking values are redacted, so a log
 * line can never carry the user's library paths or credentials
 * into a shared report. Titles the caller passes stay (that is
 * what makes a playback log useful); callers must not pass PINs,
 * passwords or Vault contents.
 */
object DiagnosticsLog {
    enum class Category { PLAYER, SUBTITLE, DOWNLOAD, ERROR, APP }

    enum class SendResult { SENT, QUEUED }

    private const val FILE = "diagnostics-log.txt"
    private const val MAX_BYTES = 128 * 1024
    private const val KEEP_BYTES = 96 * 1024
    private const val MAX_PENDING = 500

    // Async append (TASK C): append() used to read+rewrite the
    // whole 128 KB log synchronously under a lock on the CALLER's
    // thread — MainActivity logs on the main thread, so every
    // play tap paid full file IO there, and any caller queued
    // behind it. Now append() only enqueues; one daemon worker
    // formats (sanitize regexes included), batches consecutive
    // lines into ONE append-mode write, and trims only when the
    // file outgrows MAX_BYTES. Clear/barrier items ride the same
    // FIFO queue, so ordering is exact: a clear can never delete
    // a line queued after it, nor resurrect one queued before it.
    private sealed interface Item {
        class Line(val app: Context, val category: Category,
                   val message: String, val error: Throwable?,
                   val atMs: Long) : Item
        class Clear(val app: Context,
                    val done: CountDownLatch) : Item
        class Barrier(val done: CountDownLatch) : Item
    }
    private val queueLock = Any()
    private val queue = ArrayDeque<Item>()
    private var workerOn = false
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "seb-diagnostics").apply { isDaemon = true }
    }

    private fun enqueue(item: Item) {
        var start = false
        synchronized(queueLock) {
            if (item is Item.Line) {
                // Spam bound: drop the OLDEST queued lines, never
                // grow without limit behind a stuck disk.
                var lines = queue.count { it is Item.Line }
                while (lines >= MAX_PENDING) {
                    val idx = queue.indexOfFirst { it is Item.Line }
                    if (idx < 0) break
                    queue.removeAt(idx); lines--
                }
            }
            queue.addLast(item)
            if (!workerOn) { workerOn = true; start = true }
        }
        if (start) runCatching { worker.execute { drain() } }
            .onFailure {
                synchronized(queueLock) { workerOn = false }
            }
    }

    private fun drain() {
        while (true) {
            val batch = ArrayList<Item>()
            synchronized(queueLock) {
                if (queue.isEmpty()) { workerOn = false; return }
                // Batch consecutive lines; stop at Clear/Barrier
                // so their ordering against lines stays exact.
                while (queue.isNotEmpty()) {
                    val head = queue.first()
                    if (head is Item.Line) {
                        batch += queue.removeFirst()
                    } else {
                        if (batch.isEmpty()) batch += queue.removeFirst()
                        break
                    }
                }
            }
            runCatching { process(batch) }
            // A failed batch must never wedge the queue: latches
            // in it still count down in process()'s finally paths
            // or here as a backstop.
            batch.forEach {
                when (it) {
                    is Item.Clear -> it.done.countDown()
                    is Item.Barrier -> it.done.countDown()
                    is Item.Line -> Unit
                }
            }
        }
    }

    private fun process(batch: List<Item>) {
        val first = batch.firstOrNull() ?: return
        when (first) {
            is Item.Clear -> {
                runCatching {
                    File(first.app.filesDir, FILE).delete() }
                first.done.countDown()
            }
            is Item.Barrier -> first.done.countDown()
            is Item.Line -> {
                val lines = batch.filterIsInstance<Item.Line>()
                val text = buildString {
                    lines.forEach { formatLine(it)?.let { l ->
                        append(l) } }
                }
                if (text.isEmpty()) return
                val f = File(first.app.filesDir, FILE)
                runCatching {
                    java.io.FileOutputStream(f, true).use {
                        it.write(text.toByteArray(Charsets.UTF_8)) }
                    trimIfNeeded(f)
                }
            }
        }
    }

    private fun trimIfNeeded(f: File) {
        if (!f.exists() || f.length() <= MAX_BYTES) return
        val tail = runCatching {
            RandomAccessFile(f, "r").use { raf ->
                raf.seek(raf.length() - KEEP_BYTES)
                val buf = ByteArray(KEEP_BYTES)
                raf.readFully(buf)
                // Drop the partial first line.
                String(buf, Charsets.UTF_8)
                    .substringAfter('\n', "")
            }
        }.getOrDefault("")
        // Write-then-rename so a kill mid-trim cannot leave a
        // truncated/empty log behind.
        val tmp = File(f.parentFile, "$FILE.trim")
        runCatching {
            tmp.writeText(tail)
            if (!tmp.renameTo(f)) { f.writeText(tail); tmp.delete() }
        }.onFailure { runCatching { tmp.delete() } }
    }

    private fun formatLine(item: Item.Line): String? {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
            Locale.US).format(Date(item.atMs))
        val detail = buildString {
            append(sanitizeDiagnostic(item.message).take(600))
            item.error?.let { error ->
                append(" | ")
                append(error.javaClass.simpleName)
                error.message?.let {
                    append(": ")
                    append(sanitizeDiagnostic(it).take(240))
                }
                // Top frames only: enough to locate the fault,
                // never a whole stack dump per line.
                error.stackTrace.take(3).forEach { fr ->
                    append(" @")
                    append(fr.className.substringAfterLast('.'))
                    append('.').append(fr.methodName)
                    append(':').append(fr.lineNumber)
                }
            }
        }.replace('\n', ' ').trim()
        if (detail.isBlank()) return null
        return "$stamp [${item.category.name}] $detail\n"
    }

    /** Queue a line; returns immediately, safe from any thread
     *  (including main). Never throws. */
    fun append(ctx: Context, category: Category, message: String,
               error: Throwable? = null) {
        runCatching {
            enqueue(Item.Line(ctx.applicationContext, category,
                message, error, System.currentTimeMillis()))
        }
    }

    /** Wait until every line queued so far is on disk. Bounded;
     *  false on timeout (log still readable, tail may lag).
     *  Callers that must not lose a line to process death
     *  (crash path) or must read their own line back
     *  (troubleshooting send) go through here / read(). */
    fun flush(timeoutMs: Long = 3_000L): Boolean {
        if (Thread.currentThread().name == "seb-diagnostics")
            return true // never deadlock the worker on itself
        val latch = CountDownLatch(1)
        enqueue(Item.Barrier(latch))
        return runCatching {
            latch.await(timeoutMs.coerceAtLeast(1L),
                TimeUnit.MILLISECONDS)
        }.getOrDefault(false)
    }

    /** Append and wait for it to land — crash path only. */
    fun appendBlocking(ctx: Context, category: Category,
                       message: String, error: Throwable? = null) {
        append(ctx, category, message, error)
        flush(2_000L)
    }

    fun player(ctx: Context, message: String) =
        append(ctx, Category.PLAYER, message)
    fun subtitle(ctx: Context, message: String) =
        append(ctx, Category.SUBTITLE, message)
    fun download(ctx: Context, message: String) =
        append(ctx, Category.DOWNLOAD, message)
    fun app(ctx: Context, message: String) =
        append(ctx, Category.APP, message)
    fun error(ctx: Context, message: String,
              error: Throwable? = null) =
        append(ctx, Category.ERROR, message, error)

    /** Player-core diagnostics (CodecCompat.PlayerDiagnostics):
     *  in-memory last-200 merged with the on-disk tail, so the
     *  page still shows the last session after a restart.
     *  Sanitized like every other line shown/shared. */
    fun playerLines(ctx: Context): List<String> = runCatching {
        val app = ctx.applicationContext
        val fromFile = runCatching {
            val f = PlayerDiagnostics.logFile(app)
            if (!f.exists()) emptyList()
            else f.inputStream().use {
                SafePaths.readCapped(it, 256 * 1024)
                    ?.let { b -> String(b, Charsets.UTF_8) } ?: ""
            }.lineSequence().filter { it.isNotBlank() }.toList()
        }.getOrDefault(emptyList())
        val merged = (fromFile + PlayerDiagnostics.logLines())
            .distinct().takeLast(200)
        merged.map { sanitizeDiagnostic(it) }
    }.getOrDefault(emptyList())

    /** Recent log lines, newest last. [category] null = all.
     *  Player-core lines join All/Player, interleaved by their
     *  shared timestamp prefix. */
    fun read(ctx: Context, category: Category? = null,
             maxLines: Int = 300): String = runCatching {
        // Own queued lines must be in the report (a send that
        // logs then immediately reads would otherwise miss its
        // own line). Bounded wait; UI callers read from IO.
        flush()
        val f = File(ctx.applicationContext.filesDir, FILE)
        val text = if (!f.exists()) "" else f.inputStream().use {
            SafePaths.readCapped(it, MAX_BYTES)
                ?.let { b -> String(b, Charsets.UTF_8) } ?: ""
        }
        val lines = text.lineSequence().filter { it.isNotBlank() }
            .filter { category == null ||
                it.contains("[${category.name}]") }
            .toMutableList()
        if (category == null ||
            category == Category.PLAYER) {
            lines += playerLines(ctx).map {
                if (it.length > 23)
                    it.take(23) + " [PLAYER] " + it.drop(24)
                else "[PLAYER] $it" }
            lines.sort()
        }
        lines.takeLast(maxLines.coerceAtLeast(1))
            .joinToString("\n")
    }.getOrDefault("")

    /**
     * One-tap export: the whole report (device/app header + every
     * log category + the player core tail) written to ONE text
     * file, ready to share. Hand-copying long dumps into chat has
     * already cost a diagnosis round; a file cannot be pasted
     * wrongly.
     */
    fun exportFile(ctx: Context, problem: String = ""): File? = runCatching {
        val body = report(ctx, maxChars = 200_000)
        val head = if (problem.isBlank()) ""
            else "Problem: " + problem.trim().take(1000) + "\n\n"
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss",
            java.util.Locale.US).format(java.util.Date())
        val dir = File(ctx.applicationContext.cacheDir, "reports")
            .apply { mkdirs() }
        val f = File(dir, "seb-diagnostics-$stamp.txt")
        f.writeText(head + body, Charsets.UTF_8)
        f.takeIf { it.length() > 0L }
    }.getOrNull()

    fun clear(ctx: Context) {
        // Through the same FIFO queue: lines queued before the
        // clear die with it, lines queued after it survive.
        val latch = CountDownLatch(1)
        enqueue(Item.Clear(ctx.applicationContext, latch))
        if (Thread.currentThread().name != "seb-diagnostics")
            runCatching { latch.await(3_000L, TimeUnit.MILLISECONDS) }
        // "Logs cleared" must clear ALL of them: the player log
        // and crash tail are merged back into read()/report(),
        // so deleting only this file left them fully visible.
        PlayerDiagnostics.clear(ctx)
        CrashLog.clear(ctx)
    }

    /** Device/app facts + recent logs + crash tail. No profile
     *  name, no email, no library/Vault data. [maxChars] bounds
     *  the whole report (header kept, oldest log lines dropped)
     *  so it fits the contact endpoint's message field. */
    fun report(ctx: Context, maxChars: Int = 6500): String {
        val app = ctx.applicationContext
        val version = runCatching {
            val i = app.packageManager
                .getPackageInfo(app.packageName, 0)
            "${i.versionName} (${if (Build.VERSION.SDK_INT >= 28)
                i.longVersionCode
                else @Suppress("DEPRECATION") i.versionCode})"
        }.getOrDefault("?")
        val freeMb = runCatching {
            android.os.StatFs(app.filesDir.absolutePath)
                .availableBytes / (1024 * 1024)
        }.getOrDefault(-1)
        val header = buildString {
            appendLine("SeB Player diagnostics")
            appendLine("When: ${Date()}")
            appendLine("App: SeB Player $version")
            appendLine("Device: ${Build.MANUFACTURER} " +
                "${Build.MODEL} · Android " +
                "${Build.VERSION.RELEASE} (SDK " +
                "${Build.VERSION.SDK_INT})")
            appendLine("Performance: ${Perf.tierLabel} · " +
                "${"%.1f".format(Perf.ramGb)} GB RAM · mode " +
                Settings.performanceMode)
            appendLine("Free storage: $freeMb MB")
            appendLine("Safe mode: " +
                if (SafeMode.active) "ON" else "off")
            appendLine("Player now: " + runCatching {
                sanitizeDiagnostic(
                    PlayerDiagnostics.snapshotLine())
            }.getOrDefault("?"))
            appendLine(SubtitleDiagState.snapshot())
            appendLine("Language: " +
                Settings.appLanguage.ifBlank { "not chosen" })
            appendLine("No media, Vault, book or profile data " +
                "is included.")
        }
        // Problem diagnostics (all systems) ride every report:
        // a log dump without the per-system verdicts made the
        // reader guess which system was actually broken.
        val checkList = runCatching {
            SebDiagnosticsAll.run(app)
        }.getOrDefault(emptyList())
        val checks = runCatching {
            SebDiagnosticsAll.formatReport(
                "--- problem diagnostics ---", checkList)
        }.getOrDefault("")
        val logs = read(app, maxLines = 220)
        val crash = runCatching { CrashLog.read(app) }
            .getOrDefault("")
        val body = buildString {
            // code172: detailed summary first — verdicts and
            // last errors up top, full code/logs below it.
            appendLine()
            appendLine(diagnosticsSummary(checkList, logs))
            if (checks.isNotBlank()) {
                appendLine()
                appendLine(checks)
            }
            appendLine()
            appendLine("--- recent logs ---")
            appendLine(logs.ifBlank { "(no logs yet)" })
            if (crash.isNotBlank()) {
                appendLine()
                appendLine("--- crash log (tail) ---")
                // Same redaction as every other log line: stack
                // traces carry file paths/URIs in messages.
                append(sanitizeDiagnostic(crash.takeLast(2500)))
            }
        }
        val room = (maxChars - header.length).coerceAtLeast(0)
        // Keep the marker even when truncating: the Device card
        // splits the report on it, and dropping it made that card
        // render header + all logs + crash as one giant wall that
        // buried the filters/buttons (Shehab's 2026-12-14 video).
        return header + if (body.length <= room) body
            else "\n--- recent logs ---\n" + body.takeLast(room)
                .substringAfter('\n', body.takeLast(room))
    }

    /**
     * Send [report] through the existing contact queue (same
     * endpoint/payload/honest sent-vs-queued semantics as
     * About -> Contact Me). Only ever called from the user's
     * explicit tap. Blocking — call from IO.
     */
    fun sendToDeveloper(ctx: Context,
                        problem: String = ""): SendResult {
        val app = ctx.applicationContext
        val version = runCatching {
            app.packageManager.getPackageInfo(app.packageName, 0)
                .versionName
        }.getOrNull() ?: "?"
        val payload = JSONObject()
            .put("kind", "Problem")
            .put("title", "Diagnostics & logs")
            .put("email", "")
            .put("message",
                if (problem.isBlank()) report(app)
                else "Problem: " + problem.trim()
                    .take(1000) + "\n\n" + report(app))
            .put("appVersion", version)
            .put("android", Build.VERSION.RELEASE)
            .put("device",
                Build.MANUFACTURER + " " + Build.MODEL)
            .put("performance", Settings.performanceMode +
                " (" + Perf.tierLabel + ")")
            .put("website", "")
            .toString()
        return if (ContactQueue.post(payload)) SendResult.SENT
        else {
            ContactQueue.enqueue(app, payload)
            SendResult.QUEUED
        }
    }
}

/** Live subtitle state for diagnostics (never zero-info). */
object SubtitleDiagState {
    @Volatile private var line: String =
        "subtitle: none applied yet this session"
    @Volatile private var lastMs = 0L
    fun update(label: String?, cues: List<SubtitleEngine.Cue>,
               positionMs: Long, delayMs: Long, scale: Double,
               subFps: Double, videoFps: Double,
               embeddedText: String, dualCount: Int,
               decoderGen: Int = -1, proxyPosMs: Long = -1L,
               proxyPlaying: Boolean = false) {
        val now = System.currentTimeMillis()
        if (now - lastMs < 1000L) return
        lastMs = now
        val next = SubtitleEngine.nextCue(cues, positionMs, delayMs)
        val prev = cues.filter { it.endMs <= positionMs - delayMs }
            .maxByOrNull { it.endMs }
        line = buildString {
            append("subtitle: source=")
            append(label ?: if (embeddedText.isNotBlank())
                "embedded" else "none")
            append(" cues=").append(cues.size)
            if (cues.isNotEmpty()) {
                append(" first=").append(
                    SubtitleEngine.formatClock(cues.first().startMs))
                append(" last=").append(SubtitleEngine.formatClock(
                    cues.maxOf { it.endMs }))
            }
            append(" pos=").append(
                SubtitleEngine.formatClock(positionMs))
            append(" active=").append(
                SubtitleEngine.activeText(cues, positionMs, delayMs)
                    .isNotBlank() || embeddedText.isNotBlank())
            append(" next=").append(next?.let {
                SubtitleEngine.formatClock(it.startMs + delayMs) }
                ?: "none")
            append(" posMs=").append(positionMs)
            append(" nextMs=").append(next?.let {
                it.startMs + delayMs } ?: -1L)
            append(" prevEndMs=").append(prev?.let {
                it.endMs + delayMs } ?: -1L)
            append(" gapMs=").append(next?.let {
                it.startMs - (positionMs - delayMs) } ?: -1L)
            append(" order=unsorted(").append(
                SubtitleEngine.unsortedCount(cues)).append(")")
            append(" delayMs=").append(delayMs)
            append(" scale=").append("%.4f".format(scale))
            append(" fps=").append(subFps).append("->")
                .append(videoFps)
            append(" dual=").append(dualCount)
            append(" gen=").append(decoderGen)
            // Proof line: proxy (MediaController) vs real player.
            append(" proxyMs=").append(proxyPosMs)
            append(" playerMs=").append(PlaybackClock.positionMs)
            append(" proxyPlaying=").append(proxyPlaying)
            append(" playerPlaying=").append(PlaybackClock.playing)
        }
    }
    fun snapshot(): String = line
}

/** code172: detailed summary at the top of every report —
 *  counts, every FAIL/UNKNOWN with its detail, and the last
 *  player/update error lines, so the reader sees the verdict
 *  before the full log wall. Pure — unit-tested. */
internal fun diagnosticsSummary(
    checks: List<DiagCheck>, logs: String): String {
    val (pass, fail, unknown) =
        SebDiagnosticsAll.summarize(checks)
    return buildString {
        appendLine("--- summary ---")
        appendLine("Checks: $pass pass · $fail fail · " +
            "$unknown unknown")
        checks.filter { it.status != DiagStatus.PASS }
            .forEach { c ->
                appendLine("[${c.status.name}] " +
                    "${c.system} / ${c.name}: ${c.detail}")
            }
        if (fail == 0 && unknown == 0)
            appendLine("All systems pass.")
        val lines = logs.lineSequence().toList()
        lines.lastOrNull { "player-error" in it }?.let {
            appendLine("Last player error: " +
                it.take(300)) }
        lines.lastOrNull { "service-software-switch" in it }
            ?.let { appendLine("Last software switch: " +
                it.take(300)) }
        lines.lastOrNull { "update" in it.lowercase() &&
            ("fail" in it.lowercase() ||
                "error" in it.lowercase()) }?.let {
            appendLine("Last update error: " + it.take(300)) }
        append("Full details below (read more).")
    }
}

/** Redact paths/URIs/URLs/emails/token values from a log line.
 *  Pure — unit-tested. Titles and plain words pass through. */
internal fun sanitizeDiagnostic(text: String): String {
    var s = text
    s = s.replace(Regex("""(?i)\b(content|file|https?|ftp)://\S+"""),
        "[uri]")
    s = s.replace(Regex("""(?i)(/storage|/data|/sdcard|/mnt)/\S*"""),
        "[path]")
    s = s.replace(Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"""),
        "[email]")
    s = s.replace(Regex(
        """(?i)\b(token|password|passwd|secret|api[_-]?key|auth)\b\s*[:=]\s*\S+"""),
        "$1=[redacted]")
    s = s.replace(Regex("""(?i)\bBearer\s+\S+"""), "Bearer [redacted]")
    s = s.replace(Regex("""\b[A-Za-z]:\\[^\s]+"""), "[path]")
    // code169: whitelisted key=value facts survive the 32-char
    // rule (decoder names, error codes); everything else long
    // is still redacted and URIs above stay covered.
    val keep = Regex(
        "\\b(code|name|ex|dec|fmt|surface|frames|state|pwr|" +
        "playing|gen|frameOffset|codecEx|err|rec|trans|" +
        "diagLen|decoder|codec|media|render|pixel|repair|" +
        "firstFrame|error|attempt|step|done|foreground|" +
        "hasVideo|audioOnly|pos)=[^\\s]+")
    val saved = mutableListOf<String>()
    s = keep.replace(s) { m ->
        saved += m.value; "\u0001${saved.size - 1}\u0001" }
    s = s.replace(Regex("""\b[A-Za-z0-9_-]{32,}\b"""), "[redacted]")
    saved.forEachIndexed { i, v ->
        s = s.replace("\u0001$i\u0001", v) }
    return s.trim()
}

/** Profile -> Diagnostics & logs. Recent player/subtitle/
 *  download/error logs, device/app info, Copy, Share, and
 *  Send to developer (existing contact queue, tap-only). */
@Composable
fun DiagnosticsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    var filter by remember {
        mutableStateOf<DiagnosticsLog.Category?>(null) }
    var logs by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf("") }
    var deviceMore by remember { mutableStateOf(false) }
    var logsMore by remember { mutableStateOf(false) }
    val fullReport = if (problem.isBlank()) report
        else "Problem: " + problem.trim().take(1000) +
            "\n\n" + report
    // Offline is a normal state here: logs, Copy and Share
    // work fully on-device; Send queues and retries itself.
    val online = remember(tick) {
        runCatching {
            val cm = ctx.getSystemService(
                Context.CONNECTIVITY_SERVICE)
                as android.net.ConnectivityManager
            cm.getNetworkCapabilities(cm.activeNetwork)
                ?.hasCapability(android.net.NetworkCapabilities
                    .NET_CAPABILITY_INTERNET) == true
        }.getOrDefault(false)
    }
    androidx.lifecycle.compose.LifecycleEventEffect(
        androidx.lifecycle.Lifecycle.Event.ON_RESUME) { tick++ }
    LaunchedEffect(tick, filter) {
        val (l, r) = withContext(Dispatchers.IO) {
            DiagnosticsLog.read(ctx, filter) to
                DiagnosticsLog.report(ctx)
        }
        logs = l; report = r
    }
    Column(Modifier.fillMaxSize().background(Bg)) {
        SebScreenHeader(title = "Diagnostics & logs", onBack = onBack,
            subtitle = "Recent player, subtitle, download and " +
                "error logs — only on this phone until you send them.") {
            IconButton(onClick = { tick++; status = null }) {
                Icon(Icons.Outlined.Refresh, "Refresh logs",
                    tint = Amber)
            }
        }
        LazyColumn(Modifier.fillMaxSize()
            .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(bottom = 32.dp)) {
            if (!online) item {
                Text("You're offline — logs, Copy and Share " +
                    "still work. Send will queue on this " +
                    "phone and go out by itself when you're " +
                    "back online.",
                    color = Amber, fontSize = 13.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Amber.copy(alpha = 0.12f))
                        .border(1.dp, GoldBorder,
                            RoundedCornerShape(16.dp))
                        .padding(14.dp))
            }
            item { ProblemDiagnosticsSection() }
            item {
                Column(Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Card)
                    .border(1.dp, GoldBorder,
                        RoundedCornerShape(20.dp))
                    .padding(16.dp)) {
                    Row(verticalAlignment =
                        Alignment.CenterVertically) {
                        Icon(Icons.Outlined.BugReport, null,
                            tint = Amber,
                            modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Device & app", color = TextMain,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(10.dp))
                    // code172: summary visible, code collapsed
                    // behind Read more.
                    val deviceLines = report
                        .substringBefore("--- recent logs ---")
                        .lineSequence()
                        .takeWhile { !it.startsWith("20") }
                        .toList()
                    SelectionContainer {
                        Text((if (deviceMore) deviceLines
                            else deviceLines.take(8))
                            .joinToString("\n").trim()
                            .ifBlank { "Loading…" },
                            color = TextMuted, fontSize = 13.sp,
                            lineHeight = 19.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier
                                .animateContentSize())
                    }
                    if (deviceLines.size > 8) ReadMoreButton(
                        deviceMore) { deviceMore = !deviceMore }
                }
            }
            item {
                // Equal grid rows (3 + 2), never a sideways-
                // scrolling tab row and no orphan chip.
                Column(verticalArrangement =
                    Arrangement.spacedBy(8.dp)) {
                    val options: List<Pair<String,
                        DiagnosticsLog.Category?>> = listOf(
                        "All" to null,
                        "Player" to
                            DiagnosticsLog.Category.PLAYER,
                        "Subtitles" to
                            DiagnosticsLog.Category.SUBTITLE,
                        "Downloads" to
                            DiagnosticsLog.Category.DOWNLOAD,
                        "Errors" to
                            DiagnosticsLog.Category.ERROR)
                    options.chunked(3).forEach { rowOpts ->
                    Row(horizontalArrangement =
                        Arrangement.spacedBy(8.dp)) {
                    rowOpts.forEach { (label, cat) ->
                        FilterChip(selected = filter == cat,
                            modifier = Modifier.heightIn(min = 48.dp).weight(1f),
                            onClick = { filter = cat },
                            label = { Text(label, maxLines = 1,
                                softWrap = false,
                                textAlign = androidx.compose.ui
                                    .text.style.TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()) },
                            colors = FilterChipDefaults
                                .filterChipColors(
                                    selectedContainerColor = Amber,
                                    selectedLabelColor = Color.Black,
                                    labelColor = TextMuted,
                                    containerColor = Card))
                    }
                    repeat(3 - rowOpts.size) {
                        Spacer(Modifier.weight(1f)) }
                    }
                    }
                }
            }
            // Copy / Share / Clear up top: always visible,
            // never buried under the whole log.
            item {
                    Row(horizontalArrangement =
                        Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = {
                            val cm = ctx.getSystemService(
                                Context.CLIPBOARD_SERVICE)
                                as? ClipboardManager
                            cm?.setPrimaryClip(ClipData
                                .newPlainText(
                                    "SeB diagnostics", fullReport))
                            status = "Copied ✓"
                        }, modifier = Modifier.heightIn(min = 48.dp).weight(1f)
                            .height(52.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
                            shape = RoundedCornerShape(14.dp)) {
                            Icon(Icons.Outlined.ContentCopy, null,
                                tint = Amber,
                                modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(7.dp))
                            Text("Copy", color = Amber,
                                maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(onClick = {
                          scope.launch {
                            // One file, everything in it. The text
                            // is still attached as a fallback for
                            // targets that cannot take a stream.
                            // IO: the report now runs the
                            // all-systems checks (library scans).
                            val f = withContext(Dispatchers.IO) {
                                DiagnosticsLog.exportFile(
                                    ctx, problem) }
                            if (f == null) {
                                status = "Could not write the report file."
                                return@launch
                            }
                            val send = Intent(
                                Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT,
                                    "SeB Player diagnostics")
                                putExtra(Intent.EXTRA_TEXT, fullReport)
                                putExtra(Intent.EXTRA_STREAM,
                                    androidx.core.content
                                        .FileProvider.getUriForFile(
                                            ctx, ctx.packageName +
                                                ".files", f))
                                addFlags(Intent
                                    .FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching {
                                ctx.startActivity(Intent
                                    .createChooser(send,
                                        "Share diagnostics file"))
                                status = "Report file ready: " +
                                    f.name
                            }.onFailure {
                                status = "No app to share with."
                            }
                          }
                        }, modifier = Modifier.heightIn(min = 48.dp).weight(1f)
                            .height(52.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
                            shape = RoundedCornerShape(14.dp)) {
                            Icon(Icons.Outlined.Share, null,
                                tint = Amber,
                                modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(7.dp))
                            Text("Share", color = Amber,
                                maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    DiagnosticsLog.clear(ctx) }
                                tick++
                                status = "Logs cleared."
                            }
                        }, modifier = Modifier.heightIn(min = 48.dp).weight(1f)
                            .height(52.dp),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
                            shape = RoundedCornerShape(14.dp)) {
                            Icon(Icons.Outlined.Delete, null,
                                tint = TextMuted,
                                modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(7.dp))
                            Text("Clear", color = TextMuted,
                                maxLines = 1, softWrap = false)
                        }
                    }
            }
            item {
                Column(Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Card)
                    .border(1.dp, GoldBorder,
                        RoundedCornerShape(20.dp))
                    .padding(16.dp)) {
                    Text("Recent logs", color = TextMain,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.fillMaxWidth()
                        .heightIn(min = 120.dp)) {
                        when {
                            logs == null -> Box(
                                Modifier.fillMaxWidth()
                                    .padding(vertical = 24.dp),
                                contentAlignment =
                                    Alignment.Center) {
                                SebLoading(size = 36.dp)
                            }
                            logs.isNullOrBlank() -> Text(
                                "No logs yet. Play something, " +
                                    "download, or hit an error " +
                                    "and it will show here.",
                                color = TextMuted,
                                fontSize = 13.sp,
                                lineHeight = 19.sp)
                            else -> Column {
                                val logLines = logs!!
                                    .lineSequence().toList()
                                SelectionContainer {
                                Text((if (logsMore) logLines
                                    else logLines.takeLast(10))
                                    .joinToString("\n"),
                                    color = TextMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    softWrap = true,
                                    fontFamily =
                                        FontFamily.Monospace,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .animateContentSize())
                                }
                                if (logLines.size > 10)
                                    ReadMoreButton(logsMore) {
                                        logsMore = !logsMore }
                            }
                        }
                    }
                }
            }
            item {
                Column(verticalArrangement =
                    Arrangement.spacedBy(10.dp)) {
                    // Optional: what went wrong, in the user's
                    // own words — sent/copied/shared above the
                    // logs so the report is actionable.
                    OutlinedTextField(
                        value = problem,
                        onValueChange = { problem = it },
                        label = { Text("What went wrong? " +
                            "(optional)") },
                        placeholder = { Text("e.g. film plays " +
                            "with no picture") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2, maxLines = 4)
                    Button(onClick = {
                        if (sending) return@Button
                        sending = true; status = null
                        scope.launch {
                            val result = withContext(
                                Dispatchers.IO) {
                                DiagnosticsLog
                                    .sendToDeveloper(ctx, problem) }
                            sending = false; tick++
                            status = when (result) {
                                DiagnosticsLog.SendResult.SENT ->
                                    "Sent to the developer ✓"
                                DiagnosticsLog.SendResult.QUEUED ->
                                    "Queued on this phone — " +
                                        "it will send itself " +
                                        "when the inbox is " +
                                        "reachable."
                            }
                        }
                    }, enabled = !sending,
                        modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth()
                            .height(52.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Amber,
                            contentColor = Color.Black,
                            disabledContainerColor = Amber
                                .copy(alpha = 0.45f),
                            disabledContentColor = Color.Black)) {
                        if (sending) {
                            SebLoading(size = 20.dp,
                                color = Color.Black)
                            Spacer(Modifier.width(10.dp))
                            Text("Sending…",
                                fontWeight = FontWeight.SemiBold)
                        } else {
                            Icon(Icons.Outlined.Send, null,
                                modifier = Modifier.size(19.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Send to developer",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 16.sp)
                        }
                    }
                    status?.let {
                        Text(it, color = Amber, fontSize = 13.sp)
                    }
                    Text("Sending includes only the device/app " +
                        "facts and logs above — no media, " +
                        "Vault, books or profile data. File " +
                        "paths and links are removed from " +
                        "log lines automatically.",
                        color = TextMuted, fontSize = 12.sp,
                        lineHeight = 17.sp)
                }
            }
        }
    }
}

/** code172: collapsed-code toggle, 48dp touch target. */
@Composable
internal fun ReadMoreButton(expanded: Boolean,
                            onToggle: () -> Unit) {
    OutlinedButton(onClick = onToggle,
        modifier = Modifier.heightIn(min = 48.dp)
            .fillMaxWidth(),
        shape = RoundedCornerShape(12.dp)) {
        Text(if (expanded) "Show less" else "Read more",
            color = Amber, maxLines = 1, softWrap = false)
    }
}

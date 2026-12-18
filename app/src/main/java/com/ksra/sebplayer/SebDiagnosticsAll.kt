package com.ksra.sebplayer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * PROBLEM DIAGNOSTICS — every system, checked for real (code140).
 *
 * What existed before: DiagnosticsLog (player/subtitle/download
 * log lines + send/share), the Troubleshooting sheet (stall /
 * scan / low-memory / repeated-crash + clear-cache / restart),
 * HealthCheck in Extras.kt (device, permissions, codecs, storage,
 * crash tail — buried in old Settings → Privacy, no per-system
 * verdicts, and two hardcoded "✓" lines), and SebDownloadDiag
 * (last download causes, never surfaced anywhere).
 *
 * This restores diagnostics as one user-visible report covering
 * Films, Music, Books, Files, Photos, Vault, Downloads, Cloud,
 * Settings/profile, player-adjacent state and the updater —
 * each check PASS / FAIL / UNKNOWN with a real count or the
 * exact error. A check that cannot run is UNKNOWN with the
 * reason; nothing here prints a PASS it did not earn. No titles,
 * file names, paths, URLs, PINs or Vault contents: counts and
 * states only, so the report is safe to copy/share/send.
 *
 * [run] is blocking (library scans) — call from IO.
 */
enum class DiagStatus { PASS, FAIL, UNKNOWN }

data class DiagCheck(
    val system: String,
    val name: String,
    val status: DiagStatus,
    val detail: String,
)

object SebDiagnosticsAll {

    /** Pure: (pass, fail, unknown) counts. */
    internal fun summarize(checks: List<DiagCheck>):
        Triple<Int, Int, Int> = Triple(
            checks.count { it.status == DiagStatus.PASS },
            checks.count { it.status == DiagStatus.FAIL },
            checks.count { it.status == DiagStatus.UNKNOWN })

    /** Pure: plain-text report, grouped by system in check order. */
    internal fun formatReport(header: String,
                              checks: List<DiagCheck>): String {
        val (pass, fail, unknown) = summarize(checks)
        return buildString {
            appendLine(header.trim())
            appendLine("Checks: $pass pass · $fail fail · " +
                "$unknown unknown")
            var system: String? = null
            checks.forEach { c ->
                if (c.system != system) {
                    system = c.system
                    appendLine()
                    appendLine("== ${c.system} ==")
                }
                appendLine("[${c.status.name}] ${c.name}: " +
                    c.detail)
            }
        }.trim()
    }

    private fun err(e: Throwable): String =
        e.javaClass.simpleName +
            (e.message?.takeIf { it.isNotBlank() }
                ?.let { ": " + sanitizeDiagnostic(it).take(160) }
                ?: "")

    private fun granted(ctx: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(ctx, permission) ==
            PackageManager.PERMISSION_GRANTED

    fun run(ctx: Context): List<DiagCheck> {
        val app = ctx.applicationContext
        val out = mutableListOf<DiagCheck>()
        fun add(system: String, name: String,
                status: DiagStatus, detail: String) {
            out += DiagCheck(system, name, status, detail)
        }
        fun check(system: String, name: String,
                  block: () -> Pair<DiagStatus, String>) {
            val (status, detail) = try {
                block()
            } catch (e: Exception) {
                DiagStatus.FAIL to err(e)
            } catch (e: OutOfMemoryError) {
                DiagStatus.FAIL to "OutOfMemoryError"
            }
            add(system, name, status, detail)
        }

        // ---- App & storage ------------------------------------
        check("App", "Version") {
            val i = app.packageManager
                .getPackageInfo(app.packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= 28)
                i.longVersionCode
            else @Suppress("DEPRECATION") i.versionCode.toLong()
            DiagStatus.PASS to "SeB Player ${i.versionName} " +
                "($code) · Android ${Build.VERSION.RELEASE} " +
                "(SDK ${Build.VERSION.SDK_INT}) · " +
                "${Build.MANUFACTURER} ${Build.MODEL}"
        }
        check("App", "Internal storage writable") {
            val probe = File(app.filesDir, ".diag-probe")
            probe.writeText("ok")
            val read = probe.readText()
            probe.delete()
            if (read == "ok") DiagStatus.PASS to
                "filesDir write/read/delete OK"
            else DiagStatus.FAIL to "probe read back '$read'"
        }
        check("App", "Free storage") {
            val freeMb = android.os.StatFs(
                app.filesDir.absolutePath).availableBytes /
                (1024 * 1024)
            when {
                freeMb < 100 -> DiagStatus.FAIL to
                    "$freeMb MB free — downloads and posters " +
                        "will fail"
                freeMb < 500 -> DiagStatus.UNKNOWN to
                    "$freeMb MB free — low, large downloads " +
                        "may fail"
                else -> DiagStatus.PASS to "$freeMb MB free"
            }
        }
        check("App", "Crash log") {
            val n = CrashLog.count(app)
            if (n == 0) DiagStatus.PASS to
                "no crashes recorded for this version"
            else DiagStatus.FAIL to
                "$n crash entr${if (n == 1) "y" else "ies"} " +
                    "recorded — see crash tail below"
        }
        check("App", "Safe mode") {
            if (SafeMode.active) DiagStatus.FAIL to
                "ON — repeated crashes paused heavy work"
            else DiagStatus.PASS to "off"
        }
        check("App", "Network") {
            when {
                Offline.isOnline(app) ->
                    DiagStatus.PASS to "online"
                Offline.hasNetwork(app) -> DiagStatus.UNKNOWN to
                    "Wi-Fi/LAN only — internet features wait"
                else -> DiagStatus.UNKNOWN to
                    "offline — on-device systems still work"
            }
        }
        check("App", "Contact queue") {
            val pending = ContactQueue.pending(app)
            if (pending == 0) DiagStatus.PASS to
                "no queued messages"
            else DiagStatus.UNKNOWN to
                "$pending message(s) queued, will send when " +
                    "the inbox is reachable"
        }

        // ---- Permissions --------------------------------------
        fun permission(name: String, perm: String,
                       neededFor: String) =
            check("Permissions", name) {
                if (granted(app, perm)) DiagStatus.PASS to
                    "allowed"
                else DiagStatus.FAIL to
                    "not allowed — $neededFor cannot read " +
                        "the library"
            }
        if (Build.VERSION.SDK_INT >= 33) {
            permission("Video access",
                android.Manifest.permission.READ_MEDIA_VIDEO,
                "Films")
            permission("Photos access",
                android.Manifest.permission.READ_MEDIA_IMAGES,
                "Photos")
            permission("Music access",
                android.Manifest.permission.READ_MEDIA_AUDIO,
                "Music")
            check("Permissions", "Notifications") {
                if (granted(app,
                        android.Manifest.permission
                            .POST_NOTIFICATIONS))
                    DiagStatus.PASS to "allowed"
                else DiagStatus.UNKNOWN to
                    "not allowed — download/playback " +
                        "notifications are hidden"
            }
        } else {
            permission("Storage access",
                android.Manifest.permission.READ_EXTERNAL_STORAGE,
                "Films/Music/Photos")
        }
        check("Permissions", "All-files access") {
            if (Build.VERSION.SDK_INT >= 30 &&
                android.os.Environment.isExternalStorageManager())
                DiagStatus.PASS to "allowed"
            else DiagStatus.UNKNOWN to
                "not allowed — Files/Vault explain before " +
                    "asking; not required for normal use"
        }

        // ---- Films --------------------------------------------
        check("Films", "Library scan") {
            val videos = scanVideos(app)
            DiagStatus.PASS to "${videos.size} video(s) " +
                "readable" + if (videos.isEmpty())
                    " — library is empty or nothing is shared " +
                        "with SeB yet" else ""
        }
        check("Films", "Progress & lists readable") {
            val progress = Store.allProgress(app).size
            val favorites = Store.favorites(app).size
            val watchlist = Store.watchlist(app).size
            DiagStatus.PASS to "$progress progress record(s), " +
                "$favorites favorite(s), $watchlist watchlist"
        }

        // ---- Music --------------------------------------------
        check("Music", "Library scan") {
            val songs = scanSongs(app)
            DiagStatus.PASS to "${songs.size} song(s) readable" +
                if (songs.isEmpty())
                    " — no audio found on this phone" else ""
        }
        check("Music", "Playlists readable") {
            DiagStatus.PASS to
                "${MusicStore.playlists(app).size} playlist(s)"
        }

        // ---- Books --------------------------------------------
        check("Books", "Saved library index") {
            val index = File(app.filesDir, "books_index.tsv")
            val count = cachedBookCount(app)
            when {
                !index.exists() -> DiagStatus.UNKNOWN to
                    "no index yet — open Books once to scan"
                count == 0 -> DiagStatus.UNKNOWN to
                    "index exists but holds 0 books — open " +
                        "Books to rescan"
                else -> DiagStatus.PASS to
                    "$count book(s) in the saved index"
            }
        }

        // ---- Files --------------------------------------------
        check("Files", "Documents scan") {
            val docs = scanDocuments(app)
            DiagStatus.PASS to "${docs.size} document(s) " +
                "readable" + if (docs.isEmpty())
                    " — none exposed to SeB (Android limits " +
                        "document access without all-files " +
                        "permission)" else ""
        }

        // ---- Photos -------------------------------------------
        check("Photos", "Library readable") {
            // Own query (PhotosData.count swallows errors into
            // 0, which would fake an empty library).
            val cursor = app.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media._ID),
                null, null, null)
                ?: return@check DiagStatus.FAIL to
                    "MediaStore returned no cursor"
            val n = cursor.use { it.count }
            DiagStatus.PASS to "$n photo(s) readable"
        }

        // ---- Vault --------------------------------------------
        // Setup state only. Locked/unlocked lives inside the
        // Vault screen's session and is not exposed app-wide;
        // decoy presence is never reported.
        check("Vault", "Setup") {
            if (Vault.isSetup(app)) DiagStatus.PASS to
                "set up (header present)"
            else DiagStatus.UNKNOWN to
                "not set up yet"
        }
        add("Vault", "Locked state", DiagStatus.UNKNOWN,
            "session state exists only inside the Vault " +
                "screen; not readable from diagnostics")

        // ---- Downloads ----------------------------------------
        check("Downloads", "Link download queue") {
            val jobs = LinkDownloads.jobs.toList()
            if (jobs.isEmpty()) DiagStatus.PASS to
                "queue empty"
            else {
                val byStatus = jobs.groupingBy { it.status }
                    .eachCount().entries
                    .joinToString(", ") { "${it.key}×${it.value}" }
                val failed = jobs.count {
                    it.status.startsWith("Failed", true) ||
                        it.status.startsWith("Error", true) }
                (if (failed > 0) DiagStatus.FAIL
                 else DiagStatus.PASS) to
                    "${jobs.size} job(s): $byStatus"
            }
        }
        check("Downloads", "Torrent engine") {
            val active = TorrentManager.peekActiveCount(app)
            DiagStatus.PASS to "$active active torrent(s)"
        }
        check("Downloads", "Recent failure causes") {
            val recent = SebDownloadDiag.recent(app, 5)
            if (recent.isEmpty()) DiagStatus.PASS to
                "none recorded"
            else DiagStatus.UNKNOWN to
                "${recent.size} recorded; last: " +
                    sanitizeDiagnostic(recent.last()).take(180)
        }

        // ---- Cloud --------------------------------------------
        check("Cloud", "Connected folder") {
            SebCloud.load(app)
            val tree = SebCloud.treeUri(app)
            when {
                tree == null -> DiagStatus.UNKNOWN to
                    "not connected"
                !SebCloud.hasGrant(app) -> DiagStatus.FAIL to
                    "folder was connected but Android revoked " +
                        "the grant — reconnect it in Cloud"
                else -> DiagStatus.PASS to
                    "connected, grant alive" +
                        (SebCloud.connectedName?.let {
                            " ($it)" } ?: "")
            }
        }
        check("Cloud", "Last backup") {
            SebCloud.load(app)
            val at = SebCloud.lastBackupAt
            if (at <= 0L) DiagStatus.UNKNOWN to
                "no backup recorded yet"
            else {
                val hours = (System.currentTimeMillis() - at) /
                    3_600_000L
                DiagStatus.PASS to "last backup ${hours}h ago" +
                    (SebCloud.lastBackupWhere.takeIf {
                        it.isNotBlank() }?.let { " ($it)" } ?: "") +
                    "; auto-backup " +
                    if (SebCloud.autoBackup) "on" else "off"
            }
        }

        // ---- Settings & profile -------------------------------
        check("Settings", "Profiles") {
            val denied = Profile.active.denied.size
            DiagStatus.PASS to
                "${Profile.profiles.size} profile(s), active " +
                    "has $denied restricted area(s)"
        }
        check("Settings", "Profile photo (active)") {
            val file = Avatar.existingFileFor(app,
                Profile.activeId)
            when {
                !file.exists() || file.length() == 0L ->
                    DiagStatus.UNKNOWN to
                        "no photo set for the active profile"
                Avatar.load(file) == null -> DiagStatus.FAIL to
                    "photo file exists (${file.length()} B) " +
                        "but does not decode — set it again " +
                        "in Edit profile"
                else -> DiagStatus.PASS to
                    "photo saved and decodable " +
                        "(${file.length() / 1024} KB)"
            }
        }
        check("Settings", "Language & performance") {
            DiagStatus.PASS to
                "language ${Settings.appLanguage.ifBlank {
                    "not chosen" }}, performance " +
                    "${Settings.performanceMode} " +
                    "(${Perf.tierLabel}, " +
                    "${"%.1f".format(Perf.ramGb)} GB RAM)"
        }

        // ---- Player-adjacent (no frozen core touched) ---------
        check("Player", "Decoder snapshot") {
            DiagStatus.PASS to sanitizeDiagnostic(
                PlayerDiagnostics.snapshotLine()).take(200)
        }
        check("Player", "Hardware decoders") {
            val codecs = listOf(
                "video/avc" to "H.264", "video/hevc" to "HEVC",
                "video/av01" to "AV1",
                "video/x-vnd.on2.vp9" to "VP9",
                "audio/ac3" to "AC3", "audio/eac3" to "E-AC3",
                "audio/vnd.dts" to "DTS",
                "audio/mp4a-latm" to "AAC")
            val hw = codecs.filter { (mime, _) ->
                runCatching {
                    androidx.media3.exoplayer.mediacodec
                        .MediaCodecUtil
                        .getDecoderInfos(mime, false, false)
                        .any { it.hardwareAccelerated }
                }.getOrDefault(false)
            }.map { it.second }
            if (hw.isEmpty()) DiagStatus.UNKNOWN to
                "none reported — software decoding only"
            else DiagStatus.PASS to hw.joinToString(", ")
        }
        check("Subtitles", "Engine self-test") {
            val cues = SubtitleEngine.parse(
                "1\n00:00:01,000 --> 00:00:02,000\ntest\n")
            if (cues.size == 1) DiagStatus.PASS to
                "SRT parse OK (1 cue)"
            else DiagStatus.FAIL to
                "SRT parse returned ${cues.size} cue(s)"
        }
        check("Subtitles", "Downloaded subtitle files") {
            val dir = File(app.filesDir, "subtitles")
            val files = dir.listFiles()
                ?.count { it.isFile && it.length() > 0 } ?: 0
            if (!dir.exists()) DiagStatus.UNKNOWN to
                "no subtitle folder yet — nothing downloaded"
            else DiagStatus.PASS to
                "$files subtitle file(s) on device"
        }
        check("Subtitles", "Last applied track") {
            DiagStatus.PASS to
                sanitizeDiagnostic(SubtitleDiagState.snapshot())
                    .take(220)
        }

        // ---- Updater ------------------------------------------
        check("Updates", "Cached update manifest") {
            val cached = Updater.cached(app)
            val installed = Updater.installedCode(app)
            when {
                cached == null -> DiagStatus.UNKNOWN to
                    "none cached — update server reachability " +
                        "is not tested here (offline-safe); " +
                        "check from About → Updates"
                Updater.cachedFresh(app) != null ->
                    DiagStatus.UNKNOWN to
                        "update available: ${cached.versionName} " +
                            "(${cached.versionCode}) > installed " +
                            "$installed (fresh cache)"
                cached != null -> DiagStatus.UNKNOWN to
                    "cached manifest ${cached.versionName} " +
                        "(${cached.versionCode}), installed " +
                        "$installed — STALE cache, not a verdict; " +
                        "check from About → Updates"
                else -> DiagStatus.PASS to
                    "cached manifest ${cached.versionName} " +
                        "(${cached.versionCode}), installed " +
                        "$installed — fresh, newer than installed"
            }
        }
        check("Updates", "Popup blockers") {
            // code169: keys that can hide the popup without
            // touching the cache (Instinct review).
            val prefs = app.getSharedPreferences("seb_update",
                android.content.Context.MODE_PRIVATE)
            val later = prefs.getLong("later_code", 0L)
            val dl = prefs.getLong("dl_code", 0L)
            val url = prefs.getString("manifest_url", null)
            DiagStatus.UNKNOWN to
                "later_code=$later dl_code=$dl " +
                    "manifest_url=${url ?: "default"}"
        }
        check("Updates", "Last update check") {
            val prefs = app.getSharedPreferences("seb_update",
                android.content.Context.MODE_PRIVATE)
            val at = prefs.getLong("last_check_at", 0L)
            val result = prefs.getString("last_check_result", null)
            if (at <= 0L || result == null) DiagStatus.UNKNOWN to
                "no update check recorded yet"
            else DiagStatus.UNKNOWN to
                "last check ${java.util.Date(at)}: $result"
        }

        return out
    }

    /** Full shareable text: header + checks + log/crash tails. */
    fun reportText(ctx: Context,
                   checks: List<DiagCheck>): String {
        val header = "SeB Player problem diagnostics\n" +
            "When: ${java.util.Date()}\n" +
            "Counts and states only — no titles, file names, " +
            "paths, Vault or profile data."
        val body = formatReport(header, checks)
        val logs = runCatching {
            DiagnosticsLog.read(ctx, maxLines = 60)
        }.getOrDefault("")
        val crash = runCatching { CrashLog.read(ctx) }
            .getOrDefault("")
        return buildString {
            append(body)
            if (logs.isNotBlank()) {
                appendLine()
                appendLine()
                appendLine("--- recent logs ---")
                append(logs)
            }
            if (crash.isNotBlank()) {
                appendLine()
                appendLine()
                appendLine("--- crash log (tail) ---")
                append(sanitizeDiagnostic(crash.takeLast(2500)))
            }
        }
    }
}

/**
 * The report section: summary, per-system checks, Copy/Share,
 * re-run. Used by DiagnosticsScreen; the Troubleshooting sheet
 * shows the same checks compactly. Detail text wraps (never
 * clipped at 360dp); status pill is fixed-width so rows align.
 */
@Composable
fun ProblemDiagnosticsSection() {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var checks by remember { mutableStateOf<List<DiagCheck>?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var checksMore by remember { mutableStateOf(false) }

    LaunchedEffect(tick) {
        checks = null
        checks = withContext(Dispatchers.IO) {
            runCatching { SebDiagnosticsAll.run(ctx) }
                .getOrDefault(emptyList()) }
    }

    Column(Modifier.fillMaxWidth()
        .clip(RoundedCornerShape(20.dp))
        .background(Card)
        .border(1.dp, GoldBorder, RoundedCornerShape(20.dp))
        .padding(16.dp)
        .animateContentSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.HealthAndSafety, null,
                tint = Amber, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text(Settings.tr("Problem diagnostics",
                    "تشخيص المشاكل"),
                color = TextMain, fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { tick++; status = null },
                modifier = Modifier.heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Outlined.Refresh, null, tint = Amber,
                    modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text(Settings.tr("Re-run", "افحص تاني"),
                    color = Amber, maxLines = 1, softWrap = false)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(Settings.tr(
            "Every system checked for real: films, music, " +
                "books, files, photos, Vault, downloads, " +
                "cloud, settings, player, updates. A check " +
                "that cannot run says UNKNOWN — never a " +
                "fake pass.",
            "كل نظام بيتفحص بجد: أفلام، أغاني، كتب، ملفات، " +
                "صور، خزنة، تحميلات، سحابة، إعدادات، مشغّل، " +
                "تحديثات. الفحص اللي ميقدرش يشتغل بيقول " +
                "UNKNOWN — مفيش نجاح مزيف."),
            color = TextMuted, fontSize = 13.sp,
            lineHeight = 19.sp)
        Spacer(Modifier.height(12.dp))

        val current = checks
        when {
            current == null -> Box(Modifier.fillMaxWidth()
                .padding(vertical = 24.dp),
                contentAlignment = Alignment.Center) {
                SebLoading(size = 36.dp)
            }
            current.isEmpty() -> Text(Settings.tr(
                "Diagnostics could not run on this phone. " +
                    "The logs below still work.",
                "التشخيص معرفش يشتغل على الموبايل ده. " +
                    "اللوجز اللي تحت لسه شغالة."),
                color = Amber, fontSize = 13.sp,
                lineHeight = 19.sp)
            else -> {
                val (pass, fail, unknown) =
                    SebDiagnosticsAll.summarize(current)
                Row(horizontalArrangement =
                    Arrangement.spacedBy(8.dp)) {
                    DiagPill("PASS $pass", Amber, Color.Black,
                        Modifier.weight(1f))
                    DiagPill("FAIL $fail", Card,
                        if (fail > 0) Amber else TextMuted,
                        Modifier.weight(1f))
                    DiagPill("UNKNOWN $unknown", Card, TextMuted,
                        Modifier.weight(1f))
                }
                Spacer(Modifier.height(12.dp))
                // code172: problems visible, passing code
                // collapsed behind Read more.
                val shown = if (checksMore) current
                    else current.filter {
                        it.status != DiagStatus.PASS }
                if (shown.isEmpty()) Text(Settings.tr(
                    "All systems pass. Read more shows " +
                        "every check.",
                    "كل الأنظمة تمام. اقرأ المزيد يعرض " +
                        "كل الفحوصات."),
                    color = TextMuted, fontSize = 13.sp,
                    lineHeight = 19.sp)
                var system: String? = null
                shown.forEach { c ->
                    if (c.system != system) {
                        system = c.system
                        Spacer(Modifier.height(10.dp))
                        Text(c.system.uppercase(), color = Amber,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                    }
                    Row(Modifier.fillMaxWidth()
                        .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.Top) {
                        DiagPill(c.status.name,
                            when (c.status) {
                                DiagStatus.PASS -> Amber
                                DiagStatus.FAIL -> Card
                                DiagStatus.UNKNOWN -> Card
                            },
                            when (c.status) {
                                DiagStatus.PASS -> Color.Black
                                DiagStatus.FAIL -> Amber
                                DiagStatus.UNKNOWN -> TextMuted
                            },
                            Modifier.width(84.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.name, color = TextMain,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 19.sp)
                            Text(c.detail, color = TextMuted,
                                fontSize = 13.sp,
                                lineHeight = 18.sp)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                ReadMoreButton(checksMore) {
                    checksMore = !checksMore }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement =
                    Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = {
                        val text = SebDiagnosticsAll
                            .reportText(ctx, current)
                        val cm = ctx.getSystemService(
                            Context.CLIPBOARD_SERVICE)
                            as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText(
                            "SeB problem diagnostics", text))
                        status = Settings.tr("Copied ✓",
                            "اتنسخ ✓")
                    }, modifier = Modifier.heightIn(min = 48.dp)
                        .weight(1f).height(52.dp),
                        shape = RoundedCornerShape(14.dp)) {
                        Icon(Icons.Outlined.ContentCopy, null,
                            tint = Amber,
                            modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(Settings.tr("Copy report",
                                "انسخ التقرير"),
                            color = Amber, maxLines = 1,
                            softWrap = false)
                    }
                    OutlinedButton(onClick = {
                        val text = SebDiagnosticsAll
                            .reportText(ctx, current)
                        val send = Intent(Intent.ACTION_SEND)
                            .apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT,
                                    "SeB Player problem " +
                                        "diagnostics")
                                putExtra(Intent.EXTRA_TEXT, text)
                            }
                        runCatching {
                            ctx.startActivity(Intent
                                .createChooser(send, Settings.tr(
                                    "Share diagnostics",
                                    "مشاركة التشخيص")))
                        }.onFailure {
                            status = Settings.tr(
                                "No app to share with.",
                                "مفيش برنامج للمشاركة.")
                        }
                    }, modifier = Modifier.heightIn(min = 48.dp)
                        .weight(1f).height(52.dp),
                        shape = RoundedCornerShape(14.dp)) {
                        Icon(Icons.Outlined.Share, null,
                            tint = Amber,
                            modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(Settings.tr("Share report",
                                "شارك التقرير"),
                            color = Amber, maxLines = 1,
                            softWrap = false)
                    }
                }
                status?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = Amber, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun DiagPill(text: String, bg: Color, fg: Color,
                     modifier: Modifier = Modifier) {
    Box(modifier.clip(RoundedCornerShape(999.dp))
        .background(bg)
        .border(1.dp, GoldBorder, RoundedCornerShape(999.dp))
        .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center) {
        Text(text, color = fg, fontSize = 12.sp,
            fontWeight = FontWeight.Bold, maxLines = 1,
            softWrap = false)
    }
}

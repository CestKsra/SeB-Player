package com.ksra.sebplayer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.app.NotificationCompat
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Real in-app updates from a JSON manifest:
 *   { "versionCode": 15, "versionName": "2.2.9",
 *     "apkUrl": "https://…/SeBPlayer.apk",
 *     "notes": "…", "sha256": "…" }
 * Default manifest lives on Shehab's domain; the URL is editable in
 * the dialog (stored on-device) so a release can point anywhere.
 * Flow: check -> compare versionCode -> download APK with progress
 * -> verify SHA-256 when provided -> system installer (installs
 * over, data kept, same signing key required by Android itself).
 */
object Updater {
    const val DEFAULT_MANIFEST = "https://seb-updates.ksracave.workers.dev/update.json"
    // Mirror hosts queried in parallel with the saved/default URL;
    // highest versionCode wins and a dead mirror can't block/delay
    // the answer (see check()). No other live mirror exists in
    // update-host/ — do not invent one here.
    // v2.8.0: dead Vercel mirror removed (DEPLOYMENT_NOT_FOUND
    // poisoned the error message). workers.dev can be blocked
    // on some networks — the check error now says so plainly
    // and points at the manual download link instead of
    // pretending the server sent nothing. No website/domain
    // changes (Shehab order 2026-12-15).
    // code149: Vercel mirror is STALE (serves code116) and answers
    // fast; with the grace window it beat the slower Worker
    // (code148) and the popup concluded "up to date". Removed.
    val FALLBACK_MANIFESTS = listOf(
        "https://seb-updates.ksracave.workers.dev/update.json")

    /** code149 pure decision: may the mirror race stop early?
     *  Only when an arrived manifest is NEWER than installed (then
     *  a short grace lets a higher one beat it). An arrived
     *  manifest <= installed must never end the race while other
     *  mirrors are pending — a stale fast mirror hid code148. */
    fun mirrorRaceMayStop(bestArrivedCode: Long, installedCode: Long,
                          anyPending: Boolean,
                          graceElapsed: Boolean): Boolean =
        !anyPending || (bestArrivedCode > installedCode && graceElapsed)

    data class Manifest(val versionCode: Long, val versionName: String,
                        val apkUrl: String, val notes: String,
                        val sha256: String, val sizeBytes: Long = 0,
                        val patches: List<Patch> = emptyList())

    /** Delta/patch update (phase 1): a VCDIFF patch against the
     *  exact installed APK bytes. [fromSha256] is mandatory — the
     *  patch is only attempted when the installed APK file hashes
     *  to it; any failure falls back to the full APK download.
     *  Manifest shape, inside a per-ABI entry (or top-level for
     *  the legacy single-APK shape):
     *    "patches": [{ "fromVersionCode": 139,
     *                  "fromSha256": "<installed apk sha256>",
     *                  "patchUrl": "https://…/patch.vcdiff",
     *                  "patchSizeBytes": 8000000,
     *                  "patchSha256": "<patch file sha256>" }] */
    data class Patch(val fromVersionCode: Long, val fromSha256: String,
                     val patchUrl: String, val patchSizeBytes: Long,
                     val patchSha256: String)

    /** The patch usable from [installedCode] (and, when known,
     *  [installedSha256]), or null. A patch no smaller than the
     *  full APK is never chosen. Pure: unit-tested. */
    fun Manifest.patchFor(installedCode: Long,
                          installedSha256: String? = null): Patch? =
        patches.filter {
            it.fromVersionCode == installedCode &&
                (installedSha256 == null ||
                    it.fromSha256 == installedSha256.lowercase()) &&
                it.patchSizeBytes > 0 &&
                (sizeBytes <= 0 || it.patchSizeBytes < sizeBytes)
        }.minByOrNull { it.patchSizeBytes }

    /** Parse + validate a patches[] array. Invalid entries are
     *  dropped, never fatal: a broken patch entry must not block
     *  the full-APK update. Pure: unit-tested. */
    fun parsePatches(arr: org.json.JSONArray?): List<Patch> {
        if (arr == null) return emptyList()
        val hex64 = Regex("[0-9a-f]{64}")
        val out = mutableListOf<Patch>()
        for (i in 0 until minOf(arr.length(), 16)) {
            val o = arr.optJSONObject(i) ?: continue
            val p = Patch(
                o.optLong("fromVersionCode"),
                o.optString("fromSha256").lowercase(),
                o.optString("patchUrl"),
                o.optLong("patchSizeBytes"),
                o.optString("patchSha256").lowercase())
            if (p.fromVersionCode <= 0) continue
            if (!p.fromSha256.matches(hex64)) continue
            if (!p.patchSha256.matches(hex64)) continue
            if (!p.patchUrl.startsWith("https://")) continue
            if (p.patchSizeBytes <= 0 ||
                p.patchSizeBytes > 512L * 1024 * 1024) continue
            out.add(p)
        }
        // One patch per from-version: the smallest.
        return out.groupBy { it.fromVersionCode }
            .values.map { group -> group.minByOrNull { it.patchSizeBytes }!! }
    }

    fun patchesToJson(patches: List<Patch>): org.json.JSONArray {
        val arr = org.json.JSONArray()
        patches.forEach { p ->
            arr.put(JSONObject()
                .put("fromVersionCode", p.fromVersionCode)
                .put("fromSha256", p.fromSha256)
                .put("patchUrl", p.patchUrl)
                .put("patchSizeBytes", p.patchSizeBytes)
                .put("patchSha256", p.patchSha256))
        }
        return arr
    }

    /** Manifest JSON -> Manifest. Per-ABI "apks" entry wins for
     *  apkUrl/sha256/sizeBytes/patches; top-level fields are the
     *  legacy single-APK fallback. Pure: unit-tested. */
    fun parseManifestJson(json: JSONObject,
                          supportedAbis: List<String>): Manifest {
        val apks = json.optJSONObject("apks")
        val abiEntry = apks?.let { obj ->
            supportedAbis.firstNotNullOfOrNull { abi ->
                obj.optJSONObject(abi) } }
        return Manifest(
            json.optLong("versionCode"),
            json.optString("versionName"),
            abiEntry?.optString("apkUrl")?.takeIf { it.isNotBlank() }
                ?: json.optString("apkUrl"),
            json.optString("notes"),
            (abiEntry?.optString("sha256")?.takeIf { it.isNotBlank() }
                ?: json.optString("sha256")).lowercase(),
            abiEntry?.optLong("sizeBytes")?.takeIf { it > 0 }
                ?: json.optLong("sizeBytes"),
            parsePatches(abiEntry?.optJSONArray("patches")
                ?: json.optJSONArray("patches"))
        ).also { requireValid(it) }
    }

    fun manifestUrl(ctx: Context): String {
        val saved = ctx.getSharedPreferences("seb_update",
            Context.MODE_PRIVATE)
            .getString("manifest_url", DEFAULT_MANIFEST)
            ?: DEFAULT_MANIFEST
        // code149: a saved stale Vercel address must not keep
        // hiding releases; migrate it to the live Worker.
        return if (saved.contains("seb-updates-ksracave.vercel.app"))
            DEFAULT_MANIFEST else saved
    }

    fun setManifestUrl(ctx: Context, url: String) {
        ctx.getSharedPreferences("seb_update", Context.MODE_PRIVATE)
            .edit().putString("manifest_url", url.trim()).apply()
    }

    /** Plain-language reason a *check* (not a download) failed.
     *  Never leak raw socket text ("Software caused connection
     *  abort") or the download-resume wording into a check result. */
    fun plainCheckError(e: Throwable): String {
        val m = e.message ?: ""
        return when {
            m.contains("offline", true) || m.contains("غير متصل") -> m
            m.contains("must start with https", true) -> com.ksra.sebplayer.Settings.tr(
                "The saved update address isn't a secure (https) " +
                    "address, so the check was refused.",
                "عنوان التحديث المحفوظ مش آمن (https)، فاترفض الفحص.")
            m.contains("not secure", true) || m.contains("no size", true) ||
                m.contains("no checksum", true) ||
                m.contains("incomplete", true) ||
                m.contains("unreadable", true) ||
                m.contains("too large", true) -> com.ksra.sebplayer.Settings.tr(
                "The update info that came back wasn't complete or " +
                    "trustworthy, so it was refused. Try again later.",
                "معلومات التحديث اللي رجعت مش كاملة أو مش موثوقة، " +
                    "فاترفضت. جرّب تاني بعد شوية.")
            m.contains("didn't return update info", true) ||
                m.contains("server", true) -> com.ksra.sebplayer.Settings.tr(
                "Couldn't reach the update server — it may be " +
                    "blocked on this network. Try again on another " +
                    "connection, or use the download link Stella sent.",
                "مقدرناش نوصل لسيرفر التحديث، ممكن يكون محجوب " +
                    "على الشبكة دي. جرّب على اتصال تاني أو استخدم " +
                    "لينك التحميل اللي ستيلا بعتته.")
            else -> com.ksra.sebplayer.Settings.tr(
                "Couldn't reach the update server. Check your " +
                    "internet connection and try again.",
                "مقدرناش نوصل لسيرفر التحديث. اتأكد من النت " +
                    "وجرّب تاني.")
        }
    }

    suspend fun check(ctx: Context): Manifest {
        if (!Offline.isOnline(ctx)) throw Exception(Offline.msg(ctx))
        // Query every mirror in parallel and take the highest
        // versionCode. A dead/slow mirror must neither hide nor
        // DELAY a newer release: the old code awaited ALL mirrors,
        // and withTimeout can't interrupt a blocking socket read,
        // so one hung host held the popup hostage past its timeout
        // (v2.6.6 popup never appeared). Now: mirrors run detached,
        // we stop at an overall deadline, and once one mirror has
        // answered we only give the rest a short grace window to
        // beat it with a higher version before returning.
        val urls = (listOf(manifestUrl(ctx)) + FALLBACK_MANIFESTS).distinct()
        val mirrorScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val arrived = java.util.concurrent.ConcurrentLinkedQueue<Result<Manifest>>()
        val pending = urls.map { url ->
            mirrorScope.launch { arrived.add(runCatching { checkUrl(url) }) }
        }
        val deadline = System.currentTimeMillis() + 8_000
        var firstSuccessAt = 0L
        while (true) {
            if (pending.all { it.isCompleted }) break
            val now = System.currentTimeMillis()
            if (firstSuccessAt == 0L && arrived.any { it.isSuccess })
                firstSuccessAt = now
            if (now >= deadline) break
            val bestArrived = arrived.mapNotNull { it.getOrNull() }
                .maxOfOrNull { it.versionCode } ?: 0L
            if (firstSuccessAt != 0L && mirrorRaceMayStop(
                    bestArrived, installedCode(ctx),
                    pending.any { !it.isCompleted },
                    now - firstSuccessAt >= 2_500)) break
            kotlinx.coroutines.delay(50)
        }
        // Don't await stragglers: cancel is fire-and-forget here;
        // their short socket timeouts end them in the background.
        pending.forEach { if (!it.isCompleted) it.cancel() }
        val results = arrived.toList()
        // v2.7.1 (audit): on equal version, prefer the mirror whose
        // APK host is NOT workers.dev (it truncates on Shehab's
        // network) instead of whichever answered first.
        val best = results.mapNotNull { it.getOrNull() }
            .maxWithOrNull(compareBy<Manifest> { it.versionCode }
                .thenBy { if (it.patches.isNotEmpty()) 1 else 0 }
                .thenBy { if (it.apkUrl.contains("workers.dev")) 0 else 1 })
        if (best != null) {
            // Cache the last verified manifest so the popup can
            // still appear on a later launch even if workers.dev
            // AND the mirror are unreachable that time.
            if (best.versionCode > (cached(ctx)?.versionCode ?: 0L))
            runCatching {
                // Stamp the fetch: cachedFresh() refuses to answer
                // from a manifest with no timestamp or an old one.
                ctx.getSharedPreferences("seb_update",
                    Context.MODE_PRIVATE).edit()
                    .putLong("cached_at", System.currentTimeMillis())
                    .apply()
                ctx.getSharedPreferences("seb_update",
                    Context.MODE_PRIVATE).edit().putString(
                    "cached_manifest", JSONObject()
                        .put("versionCode", best.versionCode)
                        .put("versionName", best.versionName)
                        .put("apkUrl", best.apkUrl)
                        .put("notes", best.notes)
                        .put("sha256", best.sha256)
                        .put("sizeBytes", best.sizeBytes)
                        .put("patches", patchesToJson(best.patches))
                        .toString()).apply()
            }
            recordCheck(ctx, "ok versionCode=${best.versionCode}")
            return best
        }
        val firstError = results.firstNotNullOfOrNull { it.exceptionOrNull() }
        recordCheck(ctx, "failed " +
            (firstError?.let {
                it.javaClass.simpleName + ": " +
                    (it.message ?: "").take(100) }
                ?: "timeout"))
        throw Exception(firstError?.let { plainCheckError(it) }
            ?: plainCheckError(Exception("timeout")))
    }

    /** How long a cached manifest may be used as an answer. */
    const val CACHE_TTL_MS = 6L * 60L * 60L * 1000L

    /**
     * A cached manifest is only an answer while it is NEWER than the
     * installed build and young enough to trust. A cache older than
     * the installed build (2.69/116 cached, 160 installed) used to
     * read as "up to date per cache" and nothing ever refetched.
     * Callers that need a verdict call this; when it returns null the
     * only honest move is a network check.
     */
    /** Pure freshness decision: newer than installed, stamped,
     *  and within TTL. Unit-tested. */
    fun cacheIsFresh(cachedCode: Long, installedCode: Long,
                     cachedAtMs: Long, nowMs: Long,
                     ttlMs: Long = CACHE_TTL_MS): Boolean =
        cachedCode > installedCode && cachedAtMs > 0L &&
            nowMs - cachedAtMs in 0..ttlMs

    fun cachedFresh(ctx: Context,
                    ttlMs: Long = CACHE_TTL_MS): Manifest? {
        val c = cached(ctx) ?: return null
        val at = runCatching {
            ctx.getSharedPreferences("seb_update",
                Context.MODE_PRIVATE).getLong("cached_at", 0L)
        }.getOrDefault(0L)
        return if (cacheIsFresh(c.versionCode, installedCode(ctx),
                at, System.currentTimeMillis(), ttlMs)) c else null
    }

    /** Record every check outcome so diagnostics can say WHY no
     *  popup appeared (code160: cache stuck at 116, check result
     *  was swallowed silently). */
    fun recordCheck(ctx: Context, result: String) {
        runCatching {
            ctx.getSharedPreferences("seb_update",
                Context.MODE_PRIVATE).edit()
                .putLong("last_check_at", System.currentTimeMillis())
                .putString("last_check_result", result.take(160))
                .apply()
        }
    }

    fun cached(ctx: Context): Manifest? = runCatching {
        val raw = ctx.getSharedPreferences("seb_update",
            Context.MODE_PRIVATE).getString("cached_manifest", null)
            ?: return null
        parseManifestJson(JSONObject(raw), emptyList())
    }.getOrNull()

    /** Mandatory manifest contract (v2.6.0 audit): HTTPS manifest +
     *  HTTPS APK + exact size + full SHA-256. No hash/size, no update. */
    fun requireValid(m: Manifest) {
        require(m.versionCode > 0) { "Update info was incomplete. Try again later." }
        require(m.versionName.isNotBlank()) { "Update info was incomplete. Try again later." }
        require(m.apkUrl.startsWith("https://")) { "Update link was not secure — refused." }
        require(m.sizeBytes > 0) { "Update info had no size — refused." }
        require(m.sizeBytes <= 1024L * 1024 * 1024) {
            "Update info was too large — refused." }
        require(m.sha256.matches(Regex("[0-9a-f]{64}"))) {
            "Update info had no checksum — refused." }
    }

    private suspend fun checkUrl(manifest: String): Manifest = withContext(Dispatchers.IO) {
        require(manifest.startsWith("https://")) {
            "Update address must start with https://" }
        val bust = manifest + (if (manifest.contains('?')) "&" else "?") +
            "t=" + System.currentTimeMillis()
        val c = URL(bust).openConnection() as HttpURLConnection
        // Short timeouts: the manifest is tiny; a mirror that
        // can't answer in seconds is treated as dead, not waited on.
        c.connectTimeout = 4_000; c.readTimeout = 5_000
        c.useCaches = false
        c.setRequestProperty("Cache-Control", "no-cache")
        c.setRequestProperty("Pragma", "no-cache")
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("User-Agent", "SeBPlayer")
        val bodyBytes = try {
            if (c.responseCode !in 200..299)
                throw Exception("Update check unavailable (server " +
                    "${c.responseCode}) — try again later.")
            c.inputStream.use { SafePaths.readCapped(it, 64 * 1024) }
                ?: throw Exception("Update info was too large — refused.")
        } finally { runCatching { c.disconnect() } }
        val body = String(bodyBytes, Charsets.UTF_8).trim()
        // An HTML page (parked domain / error page) is NOT "up to date".
        if (!body.startsWith("{") ||
            (c.contentType?.contains("text/html", true) == true))
            throw Exception("Update check unavailable — the update " +
                "address didn't return update info. Try again later.")
        val json = try { JSONObject(body) } catch (e: Exception) {
            throw Exception("Update info was unreadable. Try again later.")
        }
        // Per-ABI manifest: "apks": {"arm64-v8a": {apkUrl,
        // sha256, sizeBytes, patches}, ...} — pick the first ABI
        // this device supports; top-level fields remain the
        // legacy single-APK fallback.
        parseManifestJson(json, Build.SUPPORTED_ABIS.toList())
    }

    fun fmtMB(bytes: Long): String =
        if (bytes <= 0) "" else "%.1f MB".format(bytes / 1_048_576.0)

    fun installedCode(ctx: Context): Long = runCatching {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode
        else @Suppress("DEPRECATION") pi.versionCode.toLong()
    }.getOrDefault(0)

    /** Unique per version+hash: a stale cached APK from an older
     *  release can never be mistaken for the new one (v2.5.7 loop:
     *  Install kept reinstalling cached v2.5.6). */
    fun apkFile(ctx: Context, m: Manifest): File {
        val safe = m.versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(24).ifBlank { m.versionCode.toString() }
        val tag = m.sha256.take(8).ifBlank { "nosha" }
        return File(File(ctx.cacheDir, "updates").apply { mkdirs() },
            "SeBPlayer-v$safe-c${m.versionCode}-$tag.apk")
    }
    fun partFile(ctx: Context, m: Manifest): File =
        File(apkFile(ctx, m).absolutePath + ".part")

    /** Downloaded VCDIFF patch for [p] (resumable .part beside it)
     *  and the reconstructed-APK staging file. Names derive from
     *  the target APK name so cleanupStale can tell versions apart. */
    fun patchFile(ctx: Context, m: Manifest, p: Patch): File =
        File(apkFile(ctx, m).absolutePath +
            ".from${p.fromVersionCode}.patch")
    fun patchPartFile(ctx: Context, m: Manifest, p: Patch): File =
        File(patchFile(ctx, m, p).absolutePath + ".part")
    fun reconFile(ctx: Context, m: Manifest): File =
        File(apkFile(ctx, m).absolutePath + ".recon")

    /** The installed base APK file, or null. A patch is only ever
     *  applied against these exact bytes (sha256-checked first);
     *  split installs simply won't match and fall back to full. */
    fun installedApkFile(ctx: Context): File? =
        listOfNotNull(ctx.applicationInfo?.sourceDir, ctx.packageCodePath)
            .map { File(it) }.firstOrNull { it.isFile }

    /** Delete every other update APK/.part/patch so only the
     *  target version can ever be installed. */
    fun cleanupStale(ctx: Context, keep: Manifest? = null) {
        runCatching {
            val dir = File(ctx.cacheDir, "updates")
            val keepNames = keep?.let { m ->
                setOf(apkFile(ctx, m).name, partFile(ctx, m).name,
                    reconFile(ctx, m).name) +
                    m.patches.flatMap { p ->
                        listOf(patchFile(ctx, m, p).name,
                            patchPartFile(ctx, m, p).name) }
            } ?: emptySet()
            dir.listFiles()?.forEach { f ->
                if ((f.name.endsWith(".apk") ||
                        f.name.endsWith(".part") ||
                        f.name.endsWith(".patch") ||
                        f.name.endsWith(".recon")) &&
                    f.name !in keepNames) f.delete()
            }
        }
    }

    /** Full pre-install verification: exact size, SHA-256, and the
     *  APK's own package name + versionCode (+versionName) must
     *  match the manifest. Anything else is deleted, never
     *  installed. This is the loop breaker. */
    fun verifyApk(ctx: Context, file: File, m: Manifest): Boolean {
        if (!file.exists() || file.length() == 0L) return false
        if (runCatching { requireValid(m) }.isFailure) return false
        if (m.versionCode <= installedCode(ctx)) return false
        if (file.length() != m.sizeBytes) return false
        if (!shaOk(file, m.sha256)) return false
        val info = runCatching {
            @Suppress("DEPRECATION")
            ctx.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
        }.getOrNull() ?: return false
        if (info.packageName != ctx.packageName) return false
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode
            else @Suppress("DEPRECATION") info.versionCode.toLong()
        if (code != m.versionCode) return false
        if (m.versionName.isNotBlank() &&
            info.versionName != m.versionName) return false
        // ABI: a wrong-ABI split must fail here, not after a
        // 70MB download at the installer.
        val abisInApk = runCatching {
            java.util.zip.ZipFile(file).use { zip ->
                zip.entries().asSequence().map { it.name }
                    .filter { it.startsWith("lib/") }
                    .map { it.removePrefix("lib/")
                        .substringBefore('/') }.toSet() }
        }.getOrDefault(emptySet())
        if (abisInApk.isNotEmpty() &&
            Build.SUPPORTED_ABIS.none { it in abisInApk })
            return false
        // Signing certificate must match the installed app.
        if (Build.VERSION.SDK_INT >= 28) {
            val archive = runCatching {
                ctx.packageManager.getPackageArchiveInfo(
                    file.absolutePath,
                    PackageManager.GET_SIGNING_CERTIFICATES)
                    ?.signingInfo?.apkContentsSigners
                    ?.map { it.toByteArray().contentHashCode() }
                    ?.toSet() }.getOrNull()
            val installed = runCatching {
                ctx.packageManager.getPackageInfo(ctx.packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES)
                    .signingInfo?.apkContentsSigners
                    ?.map { it.toByteArray().contentHashCode() }
                    ?.toSet() }.getOrNull()
            if (archive.isNullOrEmpty() || installed.isNullOrEmpty() ||
                archive.intersect(installed).isEmpty()) return false
        }
        return true
    }

    /** Deterministic cache-bust (same URL across Range resumes,
     *  different per version+hash so no CDN/proxy stale copy). */
    fun cacheBust(url: String, m: Manifest): String =
        url + (if (url.contains('?')) "&" else "?") +
            "v=" + m.versionCode + "&h=" + m.sha256.take(12)

    private fun actionIntent(ctx: Context, action: String, req: Int) =
        android.app.PendingIntent.getBroadcast(ctx, req,
            Intent(ctx, UpdateActionReceiver::class.java).setAction(action),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                android.app.PendingIntent.FLAG_IMMUTABLE)

    /** True when update notifications can actually be seen.
     *  v2.6.4 bug: channel was IMPORTANCE_LOW and a denied
     *  POST_NOTIFICATIONS permission made notify() a silent no-op,
     *  so tapping Download update vanished with no notification. */
    fun notificationsVisible(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx,
                android.Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED) return false
        val nm = ctx.getSystemService(
            android.app.NotificationManager::class.java) ?: return false
        if (!nm.areNotificationsEnabled()) return false
        val ch = nm.getNotificationChannel("seb_updates_v2")
        return ch == null ||
            ch.importance != android.app.NotificationManager.IMPORTANCE_NONE
    }

    internal fun notifyUpdate(ctx: Context, title: String, text: String,
                             pct: Int, apk: File? = null,
                             paused: Boolean = false): Boolean {
        if (!notificationsVisible(ctx)) {
            UpdateDownload.notifBlocked = true
            return false
        }
        return runCatching {
            val nm = ctx.getSystemService(
                android.app.NotificationManager::class.java)
                ?: return false
            // New channel id: the old seb_updates channel was created
            // IMPORTANCE_LOW on-device and Android never upgrades an
            // existing channel's importance from code.
            nm.createNotificationChannel(android.app.NotificationChannel(
                "seb_updates_v2", "App updates",
                android.app.NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null); enableVibration(false)
                description = "SeB Player update download progress"
            })
            val b = NotificationCompat.Builder(ctx, "seb_updates_v2")
                .setSmallIcon(if (apk != null)
                    android.R.drawable.stat_sys_download_done
                    else android.R.drawable.stat_sys_download)
                .setContentTitle(title).setContentText(text)
                .setOngoing(pct in 0..99 && !paused)
                .setAutoCancel(apk != null)
                .setOnlyAlertOnce(true)
            if (pct in 0..99) b.setProgress(100, pct, false)
            if (apk != null) {
                val uri = FileProvider.getUriForFile(
                    ctx, ctx.packageName + ".files", apk)
                val install = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri,
                        "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                b.setContentIntent(android.app.PendingIntent.getActivity(
                    ctx, 7401, install,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                        android.app.PendingIntent.FLAG_IMMUTABLE))
                b.addAction(0, "Install",
                    android.app.PendingIntent.getActivity(ctx, 7405, install,
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                            android.app.PendingIntent.FLAG_IMMUTABLE))
            } else {
                // Tap opens the app on the Downloads page.
                val open = Intent(ctx, MainActivity::class.java).apply {
                    putExtra("open_update", true)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                b.setContentIntent(android.app.PendingIntent.getActivity(
                    ctx, 7402, open,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                        android.app.PendingIntent.FLAG_IMMUTABLE))
                if (paused) {
                    b.addAction(0, "Resume",
                        actionIntent(ctx, UpdateDownload.ACTION_RESUME, 7403))
                    b.addAction(0, "Cancel",
                        actionIntent(ctx, UpdateDownload.ACTION_CANCEL, 7404))
                } else if (pct in 0..99) {
                    b.addAction(0, "Pause",
                        actionIntent(ctx, UpdateDownload.ACTION_PAUSE, 7403))
                    b.addAction(0, "Cancel",
                        actionIntent(ctx, UpdateDownload.ACTION_CANCEL, 7404))
                }
            }
            nm.notify(7401, b.build())
            UpdateDownload.notifBlocked = false
            true
        }.getOrDefault(false)
    }

    internal fun clearUpdateNotification(ctx: Context) {
        runCatching {
            ctx.getSystemService(android.app.NotificationManager::class.java)
                ?.cancel(7401)
        }
    }

    /** Raw socket errors ("Software caused connection abort") mean
     *  nothing to the user — translate to a friendly Arabic line. */
    fun friendlyError(e: Throwable): String {
        val m = e.message ?: ""
        return when {
            e is OfflineException || m.contains("offline", true) ||
                m.contains("غير متصل") ->
                com.ksra.sebplayer.Settings.tr(
                    "You are offline — the update is saved and " +
                        "continues from where it stopped when you " +
                        "reconnect.",
                    "أنت غير متصل — التحديث محفوظ وهيكمل من مكان " +
                        "ما وقف لما النت يرجع.")
            isStorageErrorText(m) -> com.ksra.sebplayer.Settings.tr(
                "Not enough storage for the update — free some " +
                    "space, then tap Resume; it continues from " +
                    "where it stopped.",
                "مفيش مساحة كفاية للتحديث — فضّي مساحة ودوس " +
                    "Resume؛ هيكمل من مكان ما وقف.")
            m.contains("checksum", true) ->
                "الملف اللي نزل مش سليم، جرّب تاني"
            m.contains("abort", true) || m.contains("reset", true) ||
                m.contains("timed out", true) || m.contains("timeout", true) ||
                m.contains("Unable to resolve", true) ||
                m.contains("failed to connect", true) ||
                e is java.io.IOException ->
                "الاتصال قطع أثناء التحميل — دوس Download update تاني وهيكمل من مكان ما وقف"
            m.isNotBlank() && m.length < 140 -> m
            else -> "حصلت مشكلة في التحميل — جرّب تاني"
        }
    }

    /** Thrown instead of retrying into a dead network: the caller
     *  parks the job as Paused (progress kept in the .part file)
     *  with a plain offline message. Before this, going offline
     *  mid-download burned all 40 attempts (~15 min of backoff)
     *  behind a frozen "Downloading" progress bar. */
    class OfflineException(message: String) : Exception(message)

    suspend fun download(ctx: Context, m: Manifest,
                         onProgress: (Int, Long, Long) -> Unit): File =
        withContext(Dispatchers.IO) {
            requireValid(m)
            require(m.versionCode > installedCode(ctx)) {
                "That update is not newer than the installed app — refused." }
            cleanupStale(ctx, keep = m)
            val out = apkFile(ctx, m)
            val part = partFile(ctx, m)
            // Already fully downloaded earlier? Reuse ONLY if it
            // fully verifies as this exact version; else delete.
            // Verify once: each verifyApk is a full SHA-256 pass
            // over ~60 MB on a weak phone.
            if (out.exists() && !verifyApk(ctx, out, m)) out.delete()
            if (out.exists()) {
                notifyUpdate(ctx, "SeB Player update v${m.versionName}",
                    "Update ready — tap to install", 100, out)
                return@withContext out
            }
            // Delta/patch path first when the manifest offers a
            // patch from the installed version. ANY patch failure
            // (installed-APK hash mismatch, download, decode,
            // verify) falls through to the full download below —
            // never a dead end, never an unverified install. Only
            // cancellation (pause) and offline park the job, with
            // the patch .part kept for resume.
            m.patchFor(installedCode(ctx))?.let { patch ->
                val viaPatch = tryPatchDownload(ctx, m, patch, onProgress)
                if (viaPatch != null) return@withContext viaPatch
                // Back to full-size progress reporting.
                val have = if (part.isFile)
                    part.length().coerceAtMost(m.sizeBytes) else 0L
                withContext(Dispatchers.Main) {
                    onProgress(
                        if (m.sizeBytes > 0)
                            (have * 100 / m.sizeBytes).toInt()
                                .coerceIn(0, 100) else 0,
                        have, m.sizeBytes)
                }
            }
            var lastError: Throwable? = null
            // Up to 20 attempts, resuming from the .part file with a
            // Range request (mirror supports it) instead of restarting
            // a 59 MB download on a flaky connection.
            for (attempt in 1..20) {
                // Offline (at start or dropped mid-download): park
                // as Paused/resumable immediately. A verified APK
                // already on disk returned above, so installing a
                // downloaded update still works fully offline.
                if (!Offline.isOnline(ctx))
                    throw OfflineException(Offline.waitingMsg(ctx))
                // Storage-full must fail plainly at once, not burn
                // 20 retries behind a frozen progress bar.
                val havePart = if (part.isFile) part.length() else 0L
                if (!storageFits(ctx.cacheDir.usableSpace,
                        (m.sizeBytes - havePart).coerceAtLeast(0)))
                    throw Exception("no space left on device")
                try {
                    downloadOnce(ctx, m, part, onProgress)
                    if (!verifyApk(ctx, part, m)) {
                        part.delete(); out.delete()
                        throw Exception("checksum mismatch — " +
                            "downloaded file was not v${m.versionName}")
                    }
                    if (out.exists()) out.delete()
                    if (!part.renameTo(out)) {
                        part.copyTo(out, overwrite = true); part.delete()
                    }
                    notifyUpdate(ctx, "SeB Player update v${m.versionName}",
                        "Update ready — tap to install", 100, out)
                    return@withContext out
                } catch (t: CancellationException) {
                    throw t
                } catch (t: Throwable) {
                    lastError = t
                    if (t.message?.contains("checksum") == true) break
                    if (isStorageErrorText(t.message ?: "")) break
                    // Fatal answers (4xx, HTML page, not a package,
                    // oversized) never fix themselves by retrying
                    // 40 times; only I/O drops resume-and-retry.
                    if (t !is java.io.IOException) break
                    if (attempt < 20) kotlinx.coroutines.delay(
                        minOf(20_000L, 1500L * attempt))
                }
            }
            clearUpdateNotification(ctx)
            throw Exception(friendlyError(lastError
                ?: Exception("download failed")))
        }

    /**
     * Attempt the delta/patch path. Returns the verified,
     * reconstructed APK file, or null to fall back to the full
     * download. Throws only [CancellationException] (pause) and
     * [OfflineException] (park resumable); every other failure —
     * installed-APK hash mismatch, patch download/hash/decode
     * failure, reconstructed APK failing [verifyApk] — returns
     * null. The reconstructed APK goes through the exact same
     * sha256+certificate verification as a full download.
     */
    private suspend fun tryPatchDownload(
        ctx: Context, m: Manifest, patch: Patch,
        onProgress: (Int, Long, Long) -> Unit): File? {
        val out = apkFile(ctx, m)
        val patchPart = patchPartFile(ctx, m, patch)
        val recon = reconFile(ctx, m)
        // Need room for the patch remainder AND the reconstructed
        // APK. If only the full APK would fit, let the full path
        // judge storage (and report it plainly) instead.
        val havePatch = if (patchPart.isFile)
            patchPart.length().coerceAtMost(patch.patchSizeBytes) else 0L
        if (!storageFits(ctx.cacheDir.usableSpace,
                (patch.patchSizeBytes - havePatch) + m.sizeBytes))
            return null
        if (!Offline.isOnline(ctx))
            throw OfflineException(Offline.waitingMsg(ctx))
        // The patch is valid only against these exact bytes.
        val installed = installedApkFile(ctx) ?: return null
        val installedSha = runCatching { sha256Hex(installed) }
            .getOrNull() ?: return null
        if (m.patchFor(installedCode(ctx), installedSha) == null)
            return null
        // Download the patch (resumable .part, Range). Fewer
        // attempts than the full path: if the patch route is
        // sick, the full download is the remedy, not more retries.
        var downloaded = patchPart.isFile &&
            patchPart.length() == patch.patchSizeBytes &&
            shaOk(patchPart, patch.patchSha256)
        if (!downloaded) {
            for (attempt in 1..5) {
                if (!Offline.isOnline(ctx))
                    throw OfflineException(Offline.waitingMsg(ctx))
                try {
                    downloadFileOnce(ctx,
                        cacheBustPatch(patch, m), patchPart,
                        patch.patchSizeBytes,
                        byteArrayOf(0xD6.toByte(), 0xC3.toByte(),
                            0xC4.toByte()),
                        "SeB Player update v${m.versionName}",
                        { f -> f.length() == patch.patchSizeBytes &&
                            shaOk(f, patch.patchSha256) },
                        onProgress)
                    downloaded = true
                    break
                } catch (t: CancellationException) {
                    throw t
                } catch (t: Throwable) {
                    if (t !is java.io.IOException) break
                    if (attempt < 5) kotlinx.coroutines.delay(
                        minOf(10_000L, 1500L * attempt))
                }
            }
            if (!downloaded) return null   // .part kept for resume
        }
        if (patchPart.length() != patch.patchSizeBytes ||
            !shaOk(patchPart, patch.patchSha256)) {
            // Corrupt patch bytes: drop them so a later resume
            // can't loop on the same bad file, then fall back.
            patchPart.delete()
            return null
        }
        // Reconstruct the exact new APK, then verify it exactly
        // like a full download (size + sha256 + package/version +
        // ABI + signing certificate) before it can be installed.
        val job = kotlinx.coroutines.currentCoroutineContext()[
            kotlinx.coroutines.Job]
        try {
            if (recon.exists()) recon.delete()
            Vcdiff.apply(installed, patchPart, recon, m.sizeBytes) {
                job?.isActive == false
            }
        } catch (t: CancellationException) {
            recon.delete()
            throw t                        // patch kept for resume
        } catch (t: Throwable) {
            recon.delete(); patchPart.delete()
            return null
        }
        if (!verifyApk(ctx, recon, m)) {
            recon.delete(); patchPart.delete()
            return null
        }
        if (out.exists()) out.delete()
        if (!recon.renameTo(out)) {
            recon.copyTo(out, overwrite = true); recon.delete()
        }
        patchPart.delete()
        patchFile(ctx, m, patch).delete()
        notifyUpdate(ctx, "SeB Player update v${m.versionName}",
            "Update ready — tap to install", 100, out)
        return out
    }

    /** Deterministic cache-bust for patch URLs (stable across
     *  Range resumes, unique per target version + patch hash). */
    fun cacheBustPatch(p: Patch, m: Manifest): String =
        p.patchUrl + (if (p.patchUrl.contains('?')) "&" else "?") +
            "v=" + m.versionCode + "&h=" + p.patchSha256.take(12)

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf); if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun shaOk(file: File, expected: String): Boolean {
        if (!expected.matches(Regex("[0-9a-fA-F]{64}"))) return false
        if (!file.exists() || file.length() == 0L) return false
        return runCatching { sha256Hex(file) }.getOrNull() ==
            expected.lowercase()
    }

    private suspend fun downloadOnce(ctx: Context, m: Manifest, part: File,
                                     onProgress: (Int, Long, Long) -> Unit) =
        downloadFileOnce(ctx, cacheBust(m.apkUrl, m), part, m.sizeBytes,
            byteArrayOf('P'.code.toByte(), 'K'.code.toByte()),
            "SeB Player update v${m.versionName}",
            { f -> verifyApk(ctx, f, m) }, onProgress)

    /** One resumable download attempt (Range from the .part file)
     *  for the full APK or a patch: [expectedSize] is exact,
     *  [expectPrefix] sanity-checks the first bytes, and
     *  [completePartOk] decides whether an already-complete .part
     *  can be reused instead of re-downloaded. */
    private suspend fun downloadFileOnce(
        ctx: Context, url: String, part: File, expectedSize: Long,
        expectPrefix: ByteArray, notifTitle: String,
        completePartOk: (File) -> Boolean,
        onProgress: (Int, Long, Long) -> Unit) {
        // v2.7.1 (audit): a complete/oversized .part used to send
        // Range: bytes=<size>- forever (HTTP 416 loop, 40 retries).
        if (part.exists() && expectedSize > 0 &&
            part.length() >= expectedSize) {
            if (part.length() == expectedSize && completePartOk(part)) {
                onProgress(100, part.length(), expectedSize); return
            }
            part.delete()
        }
        val have = if (part.exists()) part.length() else 0L
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20000; c.readTimeout = 60000
        c.useCaches = false
        c.setRequestProperty("Cache-Control", "no-cache")
        c.setRequestProperty("Pragma", "no-cache")
        c.setRequestProperty("Accept-Encoding", "identity")
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "SeBPlayer")
        if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
        val code = c.responseCode
        if (code == 416) {
            // Range unsatisfiable: part is complete or stale.
            if (part.exists() && expectedSize > 0 &&
                part.length() == expectedSize && completePartOk(part)) {
                runCatching { c.disconnect() }
                onProgress(100, part.length(), expectedSize); return
            }
            part.delete()
            runCatching { c.disconnect() }
            throw java.io.IOException("range reset, retrying")
        }
        if (code !in 200..299) {
            // Server-side / throttling answers may recover: retry
            // with resume. Other 4xx are fatal (see download()).
            if (code >= 500 || code == 408 || code == 429)
                throw java.io.IOException("Download failed ($code)")
            throw Exception("Download failed ($code)")
        }
        if (c.contentType?.contains("text/html", true) == true)
            throw Exception("Download failed — the server sent a " +
                "web page, not the update file.")
        val (crStart, crTotal) =
            parseContentRange(c.getHeaderField("Content-Range"))
        // A 206 without a matching Content-Range start/total would
        // splice bytes from the wrong offset into the .part file.
        if (code == 206 && have > 0 &&
            (crStart == null || crStart != have ||
                (crTotal != null && crTotal > 0 &&
                    crTotal != expectedSize))) {
            if (crTotal != null && crTotal > 0 &&
                crTotal != expectedSize) part.delete()
            throw java.io.IOException("range mismatch, retrying")
        }
        val resumed = code == 206 && have > 0
        val total = when {
            expectedSize > 0 -> expectedSize
            c.contentLengthLong > 0 ->
                c.contentLengthLong + if (resumed) have else 0
            else -> 0L
        }
        var done = if (resumed) have else 0L
        var lastPct = -1
        try {
        c.inputStream.use { input ->
            java.io.FileOutputStream(part, resumed).use { output ->
                val buf = ByteArray(64 * 1024)
                var first = done == 0L
                while (true) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val n = input.read(buf); if (n < 0) break
                    if (first) {
                        first = false
                        val check = minOf(n, expectPrefix.size)
                        if (check == 0 || !(0 until check).all {
                                buf[it] == expectPrefix[it] })
                            throw Exception("Download failed — " +
                                "that file isn't an update package.")
                    }
                    output.write(buf, 0, n); done += n
                    if (done % (1024*1024) < n) {
                        output.flush()
                        // Durable progress: a kill/power loss must
                        // not roll the .part back behind the
                        // progress the user already saw.
                        runCatching { output.fd.sync() }
                    }
                    if (total > 0 && done > total + 1_048_576L)
                        throw Exception("Download larger than expected — stopped")
                    if (total > 0) {
                        val pct = (done * 100 / total).toInt()
                            .coerceIn(0, 100)
                        if (pct != lastPct) {
                            lastPct = pct
                            withContext(Dispatchers.Main) {
                                onProgress(pct, done, total) }
                            notifyUpdate(ctx,
                                notifTitle,
                                "Downloading in background… $pct% · " +
                                    "${fmtMB(done)} / ${fmtMB(total)}", pct)
                        }
                    }
                }
            }
        }
        } finally {
            runCatching { c.disconnect() }
        }
        if (done == 0L) throw Exception("Download failed — empty file.")
        if (total > 0 && done < total)
            throw java.io.IOException("connection closed early")
        if (total > 0 && done > total) {
            // Server sent more than the manifest promised: the
            // .part can never verify — drop it and retry fresh
            // instead of failing the checksum at 100%.
            part.delete()
            throw java.io.IOException("range reset, retrying")
        }
    }

    fun install(ctx: Context, apk: File, m: Manifest? = null) {
        if (m == null || !verifyApk(ctx, apk, m)) {
            apk.delete(); cleanupStale(ctx)
            throw Exception("That update file was stale and was " +
                "deleted — tap Download update again.")
        }
        if (Build.VERSION.SDK_INT >= 26 &&
            !ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + ctx.packageName)))
            throw Exception("Allow SeB to install updates, then tap Install again")
        }
        val uri = FileProvider.getUriForFile(
            ctx, ctx.packageName + ".files", apk)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }
}


/**
 * Background update download (v2.5.4): tapping Download update
 * dismisses the dialog immediately; the download runs in a
 * foreground service with a determinate progress notification
 * (Pause/Cancel), shows as a job in Downloads, and only asks to
 * install at the end. Resume uses the .part file.
 */
object UpdateDownload {
    const val ACTION_PAUSE = "com.ksra.sebplayer.UPDATE_PAUSE"
    const val ACTION_CANCEL = "com.ksra.sebplayer.UPDATE_CANCEL"
    const val ACTION_RESUME = "com.ksra.sebplayer.UPDATE_RESUME"

    var manifest by mutableStateOf<Updater.Manifest?>(null)
    var status by mutableStateOf("")   // Downloading/Paused/Ready/Failed…
    var progress by mutableIntStateOf(0)
    var doneBytes by mutableLongStateOf(0L)
    var totalBytes by mutableLongStateOf(0L)
    var apk by mutableStateOf<File?>(null)
    /** Notification permission/channel blocked: in-app progress is
     *  the source of truth and the UI explains it (never silent). */
    var notifBlocked by mutableStateOf(false)
    var fgsFailed by mutableStateOf(false)
    private var job: Job? = null
    private var pauseRequested = false
    /** Bumped on every start/pause/cancel so a stale cancelled
     *  job can never overwrite a newer job's status/notification. */
    @Volatile private var generation = 0
    /** True only for interrupted/offline pauses — a user Pause
     *  must never auto-resume behind their back. */
    @Volatile var autoResumeWanted = false
        private set
    @Volatile private var netCallbackOn = false
    internal fun ensureNetworkCallback(ctx: Context) {
        if (netCallbackOn) return
        netCallbackOn = true
        val app = ctx.applicationContext
        runCatching {
            val cm = app.getSystemService(
                android.net.ConnectivityManager::class.java) ?: return
            cm.registerDefaultNetworkCallback(
                object : android.net.ConnectivityManager
                    .NetworkCallback() {
                    override fun onAvailable(
                        network: android.net.Network) {
                        if (autoResumeWanted &&
                            status.startsWith("Paused"))
                            resume(app)
                    }
                })
        }.onFailure { netCallbackOn = false }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    val active: Boolean get() = status == "Downloading"
    val hasJob: Boolean get() = manifest != null && status.isNotEmpty()

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("seb_update", Context.MODE_PRIVATE)

    private fun persist(ctx: Context) {
        val m = manifest ?: return
        prefs(ctx).edit()
            .putLong("dl_code", m.versionCode)
            .putString("dl_name", m.versionName)
            .putString("dl_url", m.apkUrl)
            .putString("dl_sha", m.sha256)
            .putLong("dl_size", m.sizeBytes)
            .putString("dl_patches",
                Updater.patchesToJson(m.patches).toString())
            .putString("dl_status", status)
            .putBoolean("dl_auto", autoResumeWanted)
            .putString("dl_apk", apk?.absolutePath ?: "")
            .apply()
    }

    /** Restore a ready/paused update after process death. */
    fun restore(ctx: Context) {
        ensureNetworkCallback(ctx)
        if (manifest != null) return
        runCatching {
            val p = prefs(ctx)
            val code = p.getLong("dl_code", 0)
            if (code <= 0) return
            val m = Updater.Manifest(code,
                p.getString("dl_name", "") ?: "",
                p.getString("dl_url", "") ?: "", "",
                p.getString("dl_sha", "") ?: "",
                p.getLong("dl_size", 0),
                Updater.parsePatches(runCatching {
                    org.json.JSONArray(
                        p.getString("dl_patches", "[]") ?: "[]")
                }.getOrNull()))
            if (m.apkUrl.isBlank()) return
            // Already on/after this version: purge everything so
            // no install prompt can loop.
            if (m.versionCode <= Updater.installedCode(ctx)) {
                Updater.cleanupStale(ctx)
                // v2.7.1 (audit): clear only download keys — a full
                // clear() wiped the custom manifest URL + snooze.
                val e = p.edit()
                p.all.keys.filter { it.startsWith("dl_") }
                    .forEach { e.remove(it) }
                e.apply()
                return
            }
            val f = Updater.apkFile(ctx, m)
            manifest = m; totalBytes = m.sizeBytes
            if (f.exists() && Updater.verifyApk(ctx, f, m)) {
                apk = f; status = "Ready"; progress = 100
                doneBytes = f.length()
                Updater.cleanupStale(ctx, keep = m)
            } else {
                // Stale/wrong APK (the v2.5.6 loop): delete it and
                // forget the job so a fresh download happens.
                if (f.exists()) f.delete()
                val saved = File(p.getString("dl_apk", "") ?: "")
                if (saved.exists() && saved != f &&
                    SafePaths.isInside(saved, ctx.cacheDir)) saved.delete()
                Updater.cleanupStale(ctx, keep = m)
                if ((p.getString("dl_status", "") ?: "").let {
                        it == "Downloading" ||
                            it.startsWith("Paused") ||
                            it.startsWith("Failed") }) {
                    // Interrupted by process death: keep the job
                    // visible/resumable (.part resumes, or restarts
                    // cleanly) instead of forgetting it silently.
                    status = "Paused"
                    // Interrupted (was Downloading) auto-resumes;
                    // a saved user pause / failure does not.
                    autoResumeWanted =
                        (p.getString("dl_status", "") ?: "") ==
                            "Downloading" ||
                            p.getBoolean("dl_auto", false)
                    val patch = with(Updater) {
                        m.patchFor(Updater.installedCode(ctx)) }
                    val part = if (patch != null)
                        Updater.patchPartFile(ctx, m, patch)
                        else Updater.partFile(ctx, m)
                    totalBytes = patch?.patchSizeBytes ?: m.sizeBytes
                    if (part.exists() && totalBytes > 0) {
                        doneBytes = part.length()
                            .coerceAtMost(totalBytes)
                        progress = (doneBytes * 100 / totalBytes)
                            .toInt().coerceIn(0, 100)
                    }
                } else {
                    manifest = null; status = ""; apk = null
                    p.edit().remove("dl_code").remove("dl_status")
                        .remove("dl_apk").apply()
                }
            }
        }
    }

    fun start(ctx: Context, m: Updater.Manifest) {
        val app = ctx.applicationContext
        if (active && manifest?.versionCode == m.versionCode) return
        ensureNetworkCallback(app)
        val gen = ++generation
        job?.cancel()
        manifest = m; apk = null; pauseRequested = false
        autoResumeWanted = true
        status = "Downloading"
        // Resume truthfully: progress starts at the .part size
        // already on disk, not 0% (offline-at-start used to report
        // "Paused at 0%" with half the APK downloaded). When a
        // patch from the installed version exists, progress is
        // against the patch size (the download() flow switches
        // back to full size if the patch path falls back).
        val patch = with(Updater) {
            m.patchFor(Updater.installedCode(app)) }
        val part = if (patch != null)
            Updater.patchPartFile(app, m, patch)
            else Updater.partFile(app, m)
        totalBytes = patch?.patchSizeBytes ?: m.sizeBytes
        doneBytes = if (part.isFile)
            part.length().coerceAtMost(totalBytes) else 0L
        progress = if (totalBytes > 0)
            (doneBytes * 100 / totalBytes).toInt().coerceIn(0, 100)
            else 0
        persist(app)
        fgsFailed = false
        runCatching {
            val svc = Intent(app, UpdateDownloadService::class.java)
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(svc)
            else app.startService(svc)
        }.onFailure {
            // Never swallow: download still runs in-process and the
            // UI says background protection could not start.
            fgsFailed = true
            CrashLog.record(app, "update-fgs-start", it)
        }
        notifBlocked = !Updater.notifyUpdate(app,
            "SeB Player update v${m.versionName}",
            "Downloading in background… $progress%", progress)
        job = scope.launch {
            try {
                val f = Updater.download(app, m) { pct, done, total ->
                    if (gen == generation) {
                        progress = pct; doneBytes = done
                        if (total > 0) totalBytes = total
                    }
                }
                if (gen != generation) return@launch
                apk = f; status = "Ready"; progress = 100
                doneBytes = f.length()
                autoResumeWanted = false
                persist(app); stopService(app)
            } catch (e: CancellationException) {
                if (gen == generation && pauseRequested) {
                    status = "Paused"; persist(app)
                    Updater.notifyUpdate(app,
                        "SeB Player update v${m.versionName}",
                        "Paused at $progress% · " +
                            "${Updater.fmtMB(doneBytes)} / " +
                            Updater.fmtMB(totalBytes), progress,
                        paused = true)
                }
            } catch (e: Updater.OfflineException) {
                if (gen != generation) return@launch
                // Queued, not failed: .part progress is kept and
                // the network callback resumes it on reconnect.
                autoResumeWanted = true
                status = "Paused — " + com.ksra.sebplayer.Settings.tr(
                    "offline. It continues from $progress% when " +
                        "you reconnect.",
                    "مفيش نت. هيكمل من $progress% لما النت يرجع.")
                persist(app); stopService(app)
                Updater.notifyUpdate(app,
                    "SeB Player update v${m.versionName}",
                    status, progress, paused = true)
            } catch (t: Throwable) {
                if (gen != generation) return@launch
                autoResumeWanted = false
                status = "Failed: " + Updater.friendlyError(t)
                persist(app); stopService(app)
                Updater.notifyUpdate(app,
                    "SeB Player update v${m.versionName}",
                    status, progress, paused = true)
            }
        }
    }

    fun pause(ctx: Context) {
        if (!active) return
        pauseRequested = true
        autoResumeWanted = false
        generation++
        job?.cancel()
        // Immediate, truthful state (was: stayed "Downloading"
        // until the blocking read noticed the cancellation).
        status = "Paused"
        persist(ctx.applicationContext)
        manifest?.let { m ->
            Updater.notifyUpdate(ctx.applicationContext,
                "SeB Player update v${m.versionName}",
                "Paused at $progress% · " +
                    "${Updater.fmtMB(doneBytes)} / " +
                    Updater.fmtMB(totalBytes), progress,
                paused = true)
        }
        stopService(ctx.applicationContext)
    }

    private fun stopService(app: Context) {
        runCatching {
            app.startService(Intent(app,
                UpdateDownloadService::class.java)
                .setAction(ACTION_STOP_SERVICE))
        }
    }

    /** Called by the foreground service (incl. START_STICKY restart
     *  after process death): if a download was interrupted, resume
     *  it automatically from the .part file. */
    fun ensureRunning(ctx: Context) {
        restore(ctx)
        val m = manifest ?: return
        if (job?.isActive == true) return
        if (status == "Downloading" ||
            (status.startsWith("Paused") && autoResumeWanted))
            start(ctx, m)
    }

    const val ACTION_STOP_SERVICE =
        "com.ksra.sebplayer.UPDATE_STOP_SERVICE"

    fun resume(ctx: Context) {
        manifest?.let { start(ctx, it) }
    }

    /** FGS budget exhausted: keep .part, mark resumable. */
    internal fun onServiceTimeout(ctx: Context) {
        if (!active) return
        autoResumeWanted = true
        generation++
        job?.cancel()
        status = "Paused"
        persist(ctx.applicationContext)
        manifest?.let { m ->
            Updater.notifyUpdate(ctx.applicationContext,
                "SeB Player update v${m.versionName}",
                "Paused at $progress% — tap Resume to continue",
                progress, paused = true)
        }
    }

    fun cancel(ctx: Context) {
        val app = ctx.applicationContext
        pauseRequested = false
        autoResumeWanted = false
        val gen = ++generation
        job?.cancel(); job = null
        val m = manifest
        if (m != null) runCatching {
            Updater.partFile(app, m).delete()
            Updater.apkFile(app, m).delete()
            Updater.reconFile(app, m).delete()
            m.patches.forEach { p ->
                Updater.patchPartFile(app, m, p).delete()
                Updater.patchFile(app, m, p).delete()
            }
        }
        Updater.cleanupStale(app)
        manifest = null; status = ""; progress = 0
        doneBytes = 0; totalBytes = 0; apk = null
        prefs(app).edit().remove("dl_code").remove("dl_status")
            .remove("dl_apk").remove("dl_auto").apply()
        stopService(app)
        Updater.clearUpdateNotification(app)
        if (m != null) {
            // The cancelled job may still be inside a blocking
            // read and recreate the .part after the delete above;
            // sweep once more unless a new job has started.
            scope.launch {
                kotlinx.coroutines.delay(2_000)
                if (gen == generation && manifest == null) {
                    runCatching { Updater.partFile(app, m).delete() }
                    runCatching { Updater.apkFile(app, m).delete() }
                }
            }
        }
    }
}

class UpdateActionReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        UpdateDownload.restore(ctx)
        when (intent.action) {
            UpdateDownload.ACTION_PAUSE -> UpdateDownload.pause(ctx)
            UpdateDownload.ACTION_CANCEL -> UpdateDownload.cancel(ctx)
            UpdateDownload.ACTION_RESUME -> UpdateDownload.resume(ctx)
        }
    }
}

/** Keeps the background update download alive while UI is closed;
    the progress notification (id 7401) is the foreground one. */
class UpdateDownloadService : android.app.Service() {
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var startedAt = 0L
    private val tick = object : Runnable {
        override fun run() {
            if (!UpdateDownload.active &&
                System.currentTimeMillis() - startedAt > 5_000) {
                // Detach: Ready/Paused/Failed notification stays.
                stopForeground(STOP_FOREGROUND_DETACH); stopSelf(); return
            }
            handler.postDelayed(this, 1000)
        }
    }
    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int,
                                startId: Int): Int {
        if (intent?.action == UpdateDownload.ACTION_STOP_SERVICE) {
            stopForeground(STOP_FOREGROUND_DETACH); stopSelf()
            return START_NOT_STICKY
        }
        try {
            startedAt = System.currentTimeMillis()
            val nm = getSystemService(android.app.NotificationManager::class.java)
            nm?.createNotificationChannel(android.app.NotificationChannel(
                "seb_updates_v2", "App updates",
                android.app.NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null); enableVibration(false)
            })
            val notif = NotificationCompat.Builder(this, "seb_updates_v2")
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("SeB Player update")
                .setContentText("Downloading in background…")
                .setOngoing(true).setProgress(100, 0, true).build()
            if (Build.VERSION.SDK_INT >= 29) startForeground(7401, notif,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(7401, notif)
            runCatching {
                val pm = getSystemService(android.os.PowerManager::class.java)
                wakeLock = pm?.newWakeLock(
                    android.os.PowerManager.PARTIAL_WAKE_LOCK,
                    "seb:update-download")?.apply {
                    setReferenceCounted(false); acquire(60*60*1000L) }
            }
            runCatching {
                if (wifiLock?.isHeld != true) {
                    val wm = applicationContext.getSystemService(
                        android.net.wifi.WifiManager::class.java)
                    @Suppress("DEPRECATION")
                    wifiLock = wm?.createWifiLock(
                        android.net.wifi.WifiManager.WIFI_MODE_FULL,
                        "seb:update-download")?.apply {
                        setReferenceCounted(false); acquire() }
                }
            }
            handler.removeCallbacks(tick); handler.postDelayed(tick, 1000)
            // START_STICKY restart after process death (intent null)
            // or a fresh start: make sure the download job itself is
            // running, resuming from the .part file. Before v2.6.5
            // the service only ticked and the job died silently.
            UpdateDownload.ensureRunning(this)
        } catch (t: Throwable) {
            CrashLog.record(this, "update-fgs", t)
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            runCatching { stopSelf() }
        }
        return START_STICKY
    }
    override fun onTimeout(startId: Int, fgsType: Int) {
        super.onTimeout(startId, fgsType)
        // Park as resumable (auto-resume on next start/reconnect)
        // instead of leaving a phantom "Downloading" job.
        runCatching { UpdateDownload.onServiceTimeout(this) }
        stopSelf()
    }
    private var wakeLock: android.os.PowerManager.WakeLock? = null
    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null
    override fun onDestroy() {
        handler.removeCallbacks(tick)
        runCatching { wakeLock?.release() }
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        super.onDestroy()
    }
}

@Composable
fun UpdateDialog(currentName: String, currentCode: Long,
                 prefetched: Updater.Manifest? = null,
                 onDismiss: () -> Unit,
                 onHide: () -> Unit = onDismiss,
                 // Explicit "Later" tap only. Outside-tap/back goes
                 // to onDismiss and must NOT snooze for 12h.
                 onLater: () -> Unit = onDismiss) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var manifest by remember { mutableStateOf(prefetched) }
    var status by remember { mutableStateOf(
        if (prefetched != null && prefetched.versionCode > currentCode)
            "Update available: v${prefetched.versionName} " +
                "(${prefetched.versionCode})" +
                if (prefetched.notes.isNotBlank())
                    "\n\n${prefetched.notes}" else ""
        else "Checking for updates…") }
    var progress by remember { mutableStateOf(-1) }
    var checking by remember { mutableStateOf(false) }
    var apk by remember { mutableStateOf<File?>(null) }
    var urlText by remember { mutableStateOf(Updater.manifestUrl(ctx)) }
    var showUrl by remember { mutableStateOf(false) }

    fun check() {
        if (checking) return
        checking = true
        status = "Checking for updates…"; manifest = null; apk = null
        scope.launch {
            try {
                val m = Updater.check(ctx); manifest = m
                status = when {
                    m.versionCode > currentCode ->
                        "Update available: v${m.versionName} (${m.versionCode})" +
                            if (m.notes.isNotBlank()) "\n\n${m.notes}" else ""
                    else -> "You're on the latest version (v$currentName)."
                }
            } catch (e: Exception) {
                status = com.ksra.sebplayer.Settings.tr("Couldn't check for updates. ",
                    "مقدرناش ندور على تحديثات. ") +
                    Updater.plainCheckError(e)
                // Offline is not a wrong-address problem: don't
                // pop the address field open for it.
                if (Offline.isOnline(ctx)) showUrl = true
            } finally { checking = false }
        }
    }
    // Ask for notification permission at Download tap time so the
    // background progress notification can actually appear; the
    // download + in-app progress run either way.
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { granted ->
        UpdateDownload.notifBlocked = !granted &&
            !Updater.notificationsVisible(ctx)
        if (granted) UpdateDownload.manifest?.let { m ->
            Updater.notifyUpdate(ctx,
                "SeB Player update v${m.versionName}",
                "Downloading in background… ${UpdateDownload.progress}%",
                UpdateDownload.progress,
                paused = UpdateDownload.status.startsWith("Paused"))
        }
    }
    LaunchedEffect(Unit) {
        // No artificial delay: the auto popup passes a prefetched
        // manifest, so the old 6s wait only made a MANUAL check
        // look broken/silent. Check immediately.
        runCatching { UpdateDownload.restore(ctx) }
        if (UpdateDownload.status == "Ready" &&
            (UpdateDownload.manifest?.versionCode ?: 0) > currentCode)
            apk = UpdateDownload.apk
        if (prefetched == null) check()
        else if (prefetched.versionCode <= currentCode)
            status = com.ksra.sebplayer.Settings.tr(
                "You're on the latest version (v$currentName).",
                "إنت على أحدث نسخة (v$currentName).")
    }

    val mNow = manifest
    val hasUpdate = mNow != null && mNow.versionCode > currentCode
    AlertDialog(
        onDismissRequest = { if (UpdateDownload.hasJob) onHide()
            else onDismiss() }, containerColor = Card,
        shape = RoundedCornerShape(26.dp),
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.size(64.dp).clip(RoundedCornerShape(18.dp))
                    .background(Brush.linearGradient(listOf(
                        Amber.copy(alpha = 0.35f), Card)))
                    .border(1.dp, GoldBorder, RoundedCornerShape(18.dp)),
                    contentAlignment = Alignment.Center) {
                    Image(androidx.compose.ui.res.painterResource(
                        R.drawable.ic_seb_logo), "SeB Player",
                        modifier = Modifier.size(44.dp))
                }
                Spacer(Modifier.height(10.dp))
                Text(if (hasUpdate)
                        com.ksra.sebplayer.Settings.tr("Update available", "تحديث جديد")
                    else com.ksra.sebplayer.Settings.tr("Updates", "التحديثات"),
                    color = TextMain, fontSize = 21.sp,
                    fontWeight = FontWeight.SemiBold)
                Text("v$currentName" + if (hasUpdate)
                        "  →  v${mNow!!.versionName}" else "",
                    color = Amber, fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold)
            }
        },
        text = {
            Column {
                if (hasUpdate) {
                    val notes = mNow!!.notes.split(";", "•", "\n")
                        .map { it.trim() }.filter { it.isNotBlank() }
                    if (notes.isNotEmpty()) {
                        Text(com.ksra.sebplayer.Settings.tr("What's new", "إيه الجديد"),
                            color = TextMain, fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(8.dp))
                        Column(Modifier.clip(RoundedCornerShape(16.dp))
                            .background(Bg)
                            .border(1.dp, GoldBorder, RoundedCornerShape(16.dp))
                            .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            notes.take(8).forEach { note ->
                                Row {
                                    Text("✦", color = Amber, fontSize = 13.sp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(note.replaceFirstChar {
                                        it.uppercase() },
                                        color = TextMuted, fontSize = 13.sp,
                                        lineHeight = 18.sp)
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    if (mNow.sizeBytes > 0) {
                        // Honest sizes: patch size when a patch from
                        // the installed version exists, with the
                        // full-size fallback stated up front.
                        val patch = with(Updater) {
                            mNow.patchFor(currentCode) }
                        Text(
                            if (patch != null)
                                com.ksra.sebplayer.Settings.tr(
                                    "Download size: " +
                                        Updater.fmtMB(patch.patchSizeBytes) +
                                        " (patch) instead of " +
                                        Updater.fmtMB(mNow.sizeBytes) +
                                        " · installs over your app, " +
                                        "data stays. If the patch " +
                                        "doesn't fit your installed " +
                                        "copy, the full " +
                                        Updater.fmtMB(mNow.sizeBytes) +
                                        " downloads instead.",
                                    "حجم التحميل: " +
                                        Updater.fmtMB(patch.patchSizeBytes) +
                                        " (باتش) بدل " +
                                        Updater.fmtMB(mNow.sizeBytes) +
                                        " · بيتثبت فوق البرنامج " +
                                        "وبياناتك زي ما هي. لو الباتش " +
                                        "مناسبش النسخة اللي عندك، " +
                                        "هينزل الحجم الكامل " +
                                        Updater.fmtMB(mNow.sizeBytes) +
                                        " بدلها.")
                            else
                                com.ksra.sebplayer.Settings.tr(
                                    "Download size", "حجم التحميل") +
                                    ": " + Updater.fmtMB(mNow.sizeBytes) +
                                    com.ksra.sebplayer.Settings.tr(
                                        " · installs over your app, " +
                                            "data stays",
                                        " · بيتثبت فوق البرنامج " +
                                            "وبياناتك زي ما هي"),
                            color = TextMuted, fontSize = 13.sp)
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (checking) {
                            SebLoading(size = 22.dp)
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(status, color = TextMain, fontSize = 14.sp,
                            lineHeight = 20.sp)
                    }
                }
                if (UpdateDownload.hasJob &&
                    UpdateDownload.status != "Ready") {
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(
                        progress = { UpdateDownload.progress / 100f },
                        color = Amber,
                        trackColor = TextMuted.copy(alpha = 0.25f),
                        modifier = Modifier.fillMaxWidth().height(7.dp)
                            .clip(RoundedCornerShape(4.dp)))
                    Text("${UpdateDownload.status} · " +
                        "${UpdateDownload.progress}% · " +
                        "${Updater.fmtMB(UpdateDownload.doneBytes)} / " +
                        Updater.fmtMB(UpdateDownload.totalBytes),
                        color = Amber, fontSize = 13.sp,
                        modifier = Modifier.padding(top = 6.dp))
                    if (UpdateDownload.notifBlocked) Text(
                        com.ksra.sebplayer.Settings.tr(
                            "Notifications are off for SeB, so no " +
                                "progress notification can show. The " +
                                "download still runs — follow it here " +
                                "or in Downloads, or allow notifications " +
                                "in Android Settings.",
                            "إشعارات SeB مقفولة، فمش هيظهر إشعار " +
                                "بالتقدّم. التحميل شغال برضه — تابعه " +
                                "هنا أو في Downloads، أو فعّل الإشعارات " +
                                "من إعدادات أندرويد."),
                        color = TextMuted, fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(top = 6.dp))
                    if (UpdateDownload.fgsFailed) Text(
                        com.ksra.sebplayer.Settings.tr(
                            "Background protection couldn't start; " +
                                "keep SeB open until it finishes.",
                            "حماية الخلفية مشتغلتش؛ خلي SeB مفتوح " +
                                "لحد ما يخلص."),
                        color = TextMuted, fontSize = 12.sp,
                        modifier = Modifier.padding(top = 6.dp))
                }
                if (progress in 0..100) {
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        color = Amber,
                        trackColor = TextMuted.copy(alpha = 0.25f),
                        modifier = Modifier.fillMaxWidth().height(7.dp)
                            .clip(RoundedCornerShape(4.dp)))
                    Text("Downloading… $progress%", color = TextMuted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 6.dp))
                }
                if (showUrl) {
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = urlText, onValueChange = { urlText = it },
                        singleLine = true,
                        label = { Text("Update list address") },
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Amber,
                            unfocusedBorderColor = GoldBorder,
                            focusedTextColor = TextMain,
                            unfocusedTextColor = TextMain,
                            focusedContainerColor = Bg,
                            unfocusedContainerColor = Bg),
                        modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            val m = manifest
            when {
                apk != null -> Button(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                    try { Updater.install(ctx, apk!!,
                        UpdateDownload.manifest ?: manifest) }
                    catch (e: Exception) { status = e.message ?: "Install failed" }
                }, shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Amber, contentColor = Color.Black)) {
                    Text(com.ksra.sebplayer.Settings.tr("Install update", "ثبّت التحديث"),
                        fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                // Downloading: dialog STAYS as the progress view
                // (v2.6.4 vanished + snoozed 12h — Shehab's report).
                UpdateDownload.status == "Downloading" ->
                    Button(modifier = Modifier.heightIn(min = 48.dp), onClick = { UpdateDownload.pause(ctx) },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Amber, contentColor = Color.Black)) {
                        Text(com.ksra.sebplayer.Settings.tr("Pause", "إيقاف مؤقت"),
                            fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                UpdateDownload.hasJob &&
                    (UpdateDownload.status.startsWith("Paused") ||
                        UpdateDownload.status.startsWith("Failed")) ->
                    Button(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                        if (Build.VERSION.SDK_INT >= 33 &&
                            !Updater.notificationsVisible(ctx))
                            notifLauncher.launch(
                                android.Manifest.permission.POST_NOTIFICATIONS)
                        UpdateDownload.resume(ctx)
                    }, shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Amber, contentColor = Color.Black)) {
                        Text(com.ksra.sebplayer.Settings.tr("Resume download", "كمّل التحميل"),
                            fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                m != null && m.versionCode > currentCode && progress < 0 ->
                    Button(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                        if (Build.VERSION.SDK_INT >= 33 &&
                            !Updater.notificationsVisible(ctx))
                            notifLauncher.launch(
                                android.Manifest.permission.POST_NOTIFICATIONS)
                        UpdateDownload.start(ctx, m)
                        // Dialog transforms to progress above; it
                        // does NOT dismiss or snooze the update.
                    }, shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Amber, contentColor = Color.Black)) {
                        Text(com.ksra.sebplayer.Settings.tr("Download update", "نزّل التحديث"),
                            fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                showUrl -> TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                    Updater.setManifestUrl(ctx, urlText); check()
                }) { Text("Save & check", color = Amber) }
                else -> TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { check() }) {
                    Text(com.ksra.sebplayer.Settings.tr("Check again", "دور تاني"), color = Amber) }
            }
        },
        dismissButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!showUrl) TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { showUrl = true }) {
                    Text("Address", color = TextMuted)
                }
                if (UpdateDownload.hasJob &&
                    UpdateDownload.status != "Ready")
                    TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = onHide) {
                        Text(com.ksra.sebplayer.Settings.tr("Hide — keep downloading",
                            "اخفي — كمّل في الخلفية"), color = Amber)
                    }
                else TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = onLater) {
                    Text(com.ksra.sebplayer.Settings.tr("Later", "بعدين"), color = TextMuted)
                }
            }
        })
}

/** Auto update popup: checks on launch with retries (a single
 *  silent failure on flaky data hid v2.5.0 — manual check then hit
 *  "connection abort"). Shows only if a newer version exists. */

/** In-flow update banner (v2.6.5): sits in Home layout below the
 *  header and above search, pushing content — never a Popup
 *  overlapping search with ghost layers (Shehab screenshot).
 *  Covers downloading/paused/failed progress AND ready-to-install. */
@Composable
fun UpdateStatusBanner(currentCode: Long) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { UpdateDownload.restore(ctx) }
    val m = UpdateDownload.manifest
    if (!UpdateDownload.hasJob || m == null ||
        m.versionCode <= currentCode) return
    val prefs = remember { ctx.getSharedPreferences(
        "seb_update", Context.MODE_PRIVATE) }
    var snoozed by remember(m.versionCode) { mutableStateOf(
        prefs.getLong("banner_code", 0) == m.versionCode &&
            System.currentTimeMillis() -
                prefs.getLong("banner_at", 0) < 12 * 60 * 60 * 1000L) }
    if (snoozed && UpdateDownload.status == "Ready") return
    val ready = UpdateDownload.status == "Ready"
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    androidx.compose.animation.AnimatedVisibility(visible = shown,
        enter = androidx.compose.animation.expandVertically(
            androidx.compose.animation.core.tween(Motion.screenMs)) +
            androidx.compose.animation.fadeIn(
                androidx.compose.animation.core.tween(Motion.screenMs))) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
        .fillMaxWidth().clip(RoundedCornerShape(18.dp))
        .background(Brush.linearGradient(listOf(
            Amber.copy(alpha = 0.22f), Card)))
        .border(1.dp, GoldBorder, RoundedCornerShape(18.dp))
        .clickable { if (!ready) UpdateOpenRequest.request() }
        .padding(horizontal = 14.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(androidx.compose.ui.res.painterResource(
                R.drawable.ic_seb_logo), "SeB Player",
                modifier = Modifier.size(34.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(if (ready) com.ksra.sebplayer.Settings.tr(
                        "Update v${m.versionName} ready",
                        "تحديث v${m.versionName} جاهز")
                    else "Update v${m.versionName} · " +
                        "${UpdateDownload.status} " +
                        "${UpdateDownload.progress}%",
                    color = TextMain, fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold)
                Text(if (ready) com.ksra.sebplayer.Settings.tr(
                        "Downloaded · ${Updater.fmtMB(m.sizeBytes)} · " +
                            "installs over, data stays",
                        "نزل خلاص · ${Updater.fmtMB(m.sizeBytes)} · " +
                            "بيتثبت فوق وبياناتك زي ما هي")
                    else "${Updater.fmtMB(UpdateDownload.doneBytes)} / " +
                        Updater.fmtMB(UpdateDownload.totalBytes) +
                        if (UpdateDownload.notifBlocked)
                            com.ksra.sebplayer.Settings.tr(" · notifications off",
                                " · الإشعارات مقفولة") else "",
                    color = TextMuted, fontSize = 12.sp)
            }
            if (ready) {
                Button(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                    runCatching { Updater.install(ctx,
                        UpdateDownload.apk!!, m) }
                        .onFailure {
                            Toast.makeText(ctx, it.message
                                ?: "Install failed",
                                Toast.LENGTH_LONG).show() }
                }, shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Amber,
                        contentColor = Color.Black)) {
                    Text(com.ksra.sebplayer.Settings.tr("Install", "ثبّت"),
                        fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                    prefs.edit().putLong("banner_code", m.versionCode)
                        .putLong("banner_at",
                            System.currentTimeMillis()).apply()
                    snoozed = true
                }) { Text(com.ksra.sebplayer.Settings.tr("Later", "بعدين"),
                    color = TextMuted) }
            } else if (UpdateDownload.status == "Downloading") {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { UpdateDownload.pause(ctx) }) {
                    Text(com.ksra.sebplayer.Settings.tr("Pause", "إيقاف"), color = Amber) }
            } else {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { UpdateDownload.resume(ctx) }) {
                    Text(com.ksra.sebplayer.Settings.tr("Resume", "كمّل"), color = Amber) }
            }
        }
        if (!ready) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { UpdateDownload.progress / 100f },
                color = Amber,
                trackColor = TextMuted.copy(alpha = 0.25f),
                modifier = Modifier.fillMaxWidth().height(5.dp)
                    .clip(RoundedCornerShape(3.dp)))
        }
    }
    }
}

/** Notification tap / external request to show update progress. */
object UpdateOpenRequest {
    var seq by mutableIntStateOf(0)
        private set
    fun request() { seq++ }
}

/**
 * Manual "Check for updates" row for Settings/About. Self-contained:
 * drop `CheckForUpdatesRow()` anywhere (it reads the installed
 * version itself). Never silent — it always shows checking /
 * up-to-date / update-found / a plain-language error, and an
 * update found opens the existing [UpdateDialog]. Tapping
 * "Later" in that dialog snoozes the auto popup 12h, exactly
 * like the auto popup; closing it any other way does not.
 */
@Composable
fun CheckForUpdatesRow(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentCode = remember { Updater.installedCode(ctx) }
    val currentName = remember {
        runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0)
                .versionName ?: "?"
        }.getOrDefault("?")
    }
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<Updater.Manifest?>(null) }
    var showDialog by remember { mutableStateOf(false) }

    fun runCheck() {
        if (checking) return
        checking = true; result = null; found = null
        scope.launch {
            try {
                val m = Updater.check(ctx)
                if (m.versionCode > currentCode) {
                    found = m
                    result = com.ksra.sebplayer.Settings.tr(
                        "Update found: v${m.versionName} — tap to see it.",
                        "لقينا تحديث: v${m.versionName} — دوس عشان تشوفه.")
                    showDialog = true
                } else {
                    result = com.ksra.sebplayer.Settings.tr(
                        "You're up to date — v$currentName is the latest.",
                        "إنت على أحدث نسخة — v$currentName هي الأخيرة.")
                }
            } catch (e: Exception) {
                result = com.ksra.sebplayer.Settings.tr("Couldn't check for updates. ",
                    "مقدرناش ندور على تحديثات. ") +
                    Updater.plainCheckError(e)
            } finally { checking = false }
        }
    }

    Column(modifier.fillMaxWidth()
        .clip(RoundedCornerShape(16.dp))
        .background(Card)
        .border(1.dp, GoldBorder, RoundedCornerShape(16.dp))
        .clickable(enabled = !checking) {
            val m = found
            if (m != null && m.versionCode > currentCode)
                showDialog = true else runCheck()
        }
        .padding(horizontal = 16.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(com.ksra.sebplayer.Settings.tr("Check for updates", "دور على تحديثات"),
                    color = TextMain, fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold)
                Text(result ?: com.ksra.sebplayer.Settings.tr(
                        "You're on v$currentName. Tap to check for a newer version.",
                        "إنت على v$currentName. دوس عشان تدور على نسخة أحدث."),
                    color = if (found != null) Amber else TextMuted,
                    fontSize = 13.sp, lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 3.dp))
            }
            Spacer(Modifier.width(12.dp))
            if (checking)
                SebLoading(size = 22.dp)
            else Text(if (found != null)
                    com.ksra.sebplayer.Settings.tr("View", "شوف") else
                    com.ksra.sebplayer.Settings.tr("Check", "دور"),
                color = Amber, fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold)
        }
    }
    val m = found
    if (showDialog && m != null) {
        UpdateDialog(currentName, currentCode, prefetched = m,
            onDismiss = { showDialog = false },
            onHide = { showDialog = false },
            onLater = {
                showDialog = false
                ctx.getSharedPreferences("seb_update",
                    Context.MODE_PRIVATE).edit()
                    .putLong("later_code", m.versionCode)
                    .putLong("later_at", System.currentTimeMillis())
                    .apply()
            })
    }
}

/**
 * Auto update popup. Rechecks (a) on first composition, (b) every
 * time the app returns to the foreground (ON_RESUME), and (c)
 * every 20 minutes while it stays open — a release published
 * while SeB was open, or a check that failed on flaky data at
 * launch, no longer stays invisible until a full restart.
 * Snooze is 12h and is written ONLY by an explicit "Later" tap
 * (later_code/later_at — new keys, so a pre-fix accidental
 * dismissal snooze can't keep hiding this release);
 * outside-tap/back merely hides it until the next foregrounding.
 */
@Composable
fun AutoUpdatePopup(currentName: String, currentCode: Long) {
    val ctx = LocalContext.current
    var found by remember { mutableStateOf<Updater.Manifest?>(null) }
    // Code hidden by outside-tap/back this foreground session.
    var sessionDismissedCode by remember { mutableLongStateOf(0L) }
    var showProgress by remember { mutableStateOf(false) }
    var checkTick by remember { mutableIntStateOf(0) }
    // Coalesce the initial composition + first ON_RESUME (and rapid
    // foreground flips) into one check; explicit resumes after
    // that always recheck.
    val lastCheckAt = remember { longArrayOf(0L) }

    LaunchedEffect(UpdateOpenRequest.seq) {
        if (UpdateOpenRequest.seq > 0) {
            UpdateDownload.restore(ctx)
            sessionDismissedCode = 0L
            showProgress = true
        }
    }
    androidx.lifecycle.compose.LifecycleEventEffect(
        androidx.lifecycle.Lifecycle.Event.ON_RESUME
    ) {
        // Foregrounding clears a swipe-away dismissal (only
        // "Later" snoozes) and rechecks for a newer release.
        sessionDismissedCode = 0L
        if (System.currentTimeMillis() - lastCheckAt[0] >= 30_000)
            checkTick++
    }
    LaunchedEffect(Unit) {
        // Periodic recheck while open (cheap: one tiny manifest).
        while (true) {
            kotlinx.coroutines.delay(5 * 60 * 1000L)
            checkTick++
        }
    }
    LaunchedEffect(checkTick) {
        UpdateDownload.restore(ctx)
        // Instant popup from the last verified manifest, then the
        // network round below confirms/updates it.
        // Only a fresh, newer manifest may paint the popup before the
        // network answers; a stale cache is refetched below.
        Updater.cachedFresh(ctx)?.takeIf { it.versionCode > currentCode }
            ?.let { c ->
                val p = ctx.getSharedPreferences("seb_update",
                    Context.MODE_PRIVATE)
                val snoozed = p.getLong("later_code", 0) ==
                    c.versionCode && System.currentTimeMillis() -
                    p.getLong("later_at", 0) < 2 * 60 * 60 * 1000L
                if (!snoozed) found = c
            }
        lastCheckAt[0] = System.currentTimeMillis()
        val prefs = ctx.getSharedPreferences("seb_update",
            Context.MODE_PRIVATE)
        // A failed check retries twice (flaky data at launch hid a
        // release before); a successful answer ends the round.
        for (attempt in 0..2) {
            if (!Offline.isOnline(ctx)) break
            if (attempt > 0) kotlinx.coroutines.delay(
                listOf(0L, 15_000L, 45_000L)[attempt])
            val m = runCatching { Updater.check(ctx) }.getOrNull()
                ?: continue
            if (m.versionCode > currentCode) {
                val snoozed =
                    prefs.getLong("later_code", 0) == m.versionCode &&
                    System.currentTimeMillis() -
                        prefs.getLong("later_at", 0) <
                        2 * 60 * 60 * 1000L
                if (!snoozed) {
                    found = m
                    // A 12h snooze for this code that has expired
                    // must not stay hidden by the session flag.
                    if (prefs.getLong("later_code", 0) ==
                        m.versionCode) sessionDismissedCode = 0L
                } else if (found?.versionCode == m.versionCode)
                    found = null
            } else if ((found?.versionCode ?: 0) <= currentCode) {
                found = null
            }
            break
        }
    }
    if (showProgress) {
        UpdateDialog(currentName, currentCode,
            prefetched = UpdateDownload.manifest ?: found,
            onDismiss = { showProgress = false },
            onHide = { showProgress = false },
            onLater = {
                showProgress = false
                (UpdateDownload.manifest ?: found)?.let { m ->
                    sessionDismissedCode = m.versionCode
                    ctx.getSharedPreferences("seb_update",
                        Context.MODE_PRIVATE).edit()
                        .putLong("later_code", m.versionCode)
                        .putLong("later_at",
                            System.currentTimeMillis()).apply()
                }
            })
        return
    }
    val m = found
    // Don't re-popup while that update is already downloading/paused.
    if (m != null && sessionDismissedCode != m.versionCode &&
        !(UpdateDownload.hasJob &&
            UpdateDownload.manifest?.versionCode == m.versionCode))
        UpdateDialog(currentName, currentCode, prefetched = m,
            // Outside-tap/back: hide for this foreground session
            // only — NO 12h snooze (that hid v2.6.6 after a stray
            // tap, even across close/reopen).
            onDismiss = { sessionDismissedCode = m.versionCode },
            // Hide (download started): no snooze, banner stays.
            onHide = { sessionDismissedCode = m.versionCode },
            // Explicit "Later": the one and only 12h snooze.
            onLater = {
                sessionDismissedCode = m.versionCode
                ctx.getSharedPreferences("seb_update", Context.MODE_PRIVATE)
                    .edit().putLong("later_code", m.versionCode)
                    .putLong("later_at", System.currentTimeMillis())
                    .apply()
            })
}

package com.ksra.sebplayer

/*
 * Torrent download manager + streaming — user-supplied magnet link or
 * .torrent file ONLY. No torrent search, no index sites, no bundled links.
 *
 * Engine: FrostWire jlibtorrent 2.1.3.3 (libtorrent 2.1.3), Android AAR
 * (FrostWire Maven repo; see build files). Requires API 26+ / Java 17.
 * Playback URL is http://127.0.0.1:<port>/stream — loopback is exempt from
 * Android's cleartext block, so no usesCleartextTraffic should be needed.
 *
 * Multiple torrents: adding a magnet/.torrent APPENDS to the downloads
 * list; each entry has its own handle, progress, pause/resume/delete and
 * per-file download selection (priorities). One localhost stream server
 * serves whichever entry the user pressed Play on.
 *
 * Storage: while downloading, files live in app-specific storage
 * getExternalFilesDir(DIRECTORY_DOWNLOADS)/SeB Player. As soon as a
 * torrent completes (and on restore of an already-completed one) its
 * wanted files are AUTOMATICALLY copied into public
 * Download/SeB Player via MediaStore (API 29+; videos go through the
 * Video collection so they enter the library and show on the device),
 * or media-scanned on older Android — no Export tap needed. The
 * private copy is kept either way, so streaming/resume keep working
 * even if the public copy is deleted.
 * (Pre-manager downloads in getExternalFilesDir/torrents are moved over
 * on first run.)
 *
 * Background: DownloadService (foreground, dataSync) runs while any
 * download is fetching/downloading/exporting (or seeding, if enabled),
 * with an aggregate-progress notification + wake/wifi locks, so downloads
 * survive app switch and screen off.
 *
 * Resume: the entry list (magnet URI and/or saved .torrent bytes in
 * internal storage, wanted files, paused/completed/exported flags) is
 * persisted in SharedPreferences and restored on TorrentManager init.
 * libtorrent re-verifies pieces already on disk, so downloads continue
 * where they left off. (libtorrent resume-data blobs are NOT saved yet —
 * re-adding re-checks pieces, which is slower on huge files but correct.)
 *
 * Peer discovery (v2.2): DHT (3 bootstrap routers) + LSD + UPnP/NAT-PMP,
 * announce to ALL trackers/tiers, aggressive announce/DHT/LSD intervals,
 * 400 connection slots, listen ports 6881-6884 (+IPv6 6881). Every magnet
 * and .torrent (unless marked private) also gets the well-known public
 * UDP trackers below, magnet ws= / .torrent url-list web seeds are added
 * via TorrentHandle.addUrlSeed, and while a torrent has 0 peers (or no
 * metadata yet) discovery is force-kicked (tracker reannounce + DHT
 * announce) every ~10-15s for the first 2 minutes, then every minute.
 *
 * Seeding is OFF by default: maxActiveSeeds(0) + pause on completion.
 * A persisted UI toggle can turn seeding on (maxActiveSeeds(10), completed
 * torrents stay running). NOTE: uploadRateLimit(0) means UNLIMITED in
 * this API, so it is deliberately not used as an "off" switch. Upload
 * while still downloading is normal BitTorrent protocol traffic and is
 * left alone — choking it to ~0 would also kill download speed.
 */

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.frostwire.jlibtorrent.AddTorrentParams
import com.frostwire.jlibtorrent.AlertListener
import com.frostwire.jlibtorrent.Priority
import com.frostwire.jlibtorrent.alerts.Alert
import com.frostwire.jlibtorrent.alerts.AlertType
import com.frostwire.jlibtorrent.alerts.SaveResumeDataAlert
import com.frostwire.jlibtorrent.SessionHandle
import com.frostwire.jlibtorrent.SessionManager
import com.frostwire.jlibtorrent.Sha1Hash
import com.frostwire.jlibtorrent.SettingsPack
import com.frostwire.jlibtorrent.swig.settings_pack
import com.frostwire.jlibtorrent.TorrentFlags
import com.frostwire.jlibtorrent.TorrentHandle
import com.frostwire.jlibtorrent.TorrentInfo
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

// ---------------------------------------------------------------- state ---

data class TorrentFileEntry(
    val index: Int,
    val name: String,        // file name only, for display
    val sizeBytes: Long,
    val offsetInTorrent: Long, // cumulative offset (v1 layout; see note below)
    val isVideo: Boolean
)

enum class TorrentEntryState { Fetching, Downloading, Paused, Completed, Error }

/** Immutable UI snapshot of one download in the list. */
data class TorrentItemUi(
    val id: String,
    val title: String = "",
    val state: TorrentEntryState = TorrentEntryState.Fetching,
    val files: List<TorrentFileEntry> = emptyList(),
    val wantedIndices: Set<Int> = emptySet(), // files actually downloading
    val selectedIndex: Int = -1,               // file Play will stream
    val progress: Float = 0f,                  // 0..1 of the wanted data
    val downloadRate: Long = 0,                // bytes/sec
    val uploadRate: Long = 0,                  // bytes/sec (seeding / protocol)
    val peers: Int = 0,
    val downloadedBytes: Long = 0,
    val totalWantedBytes: Long = 0,
    val etaSec: Long = -1,                     // -1 = unknown
    val message: String? = null,               // calm status / error line
    val fetchElapsedSec: Int = 0,              // seconds spent fetching metadata
    val dhtNodes: Long = 0,                    // DHT routing-table size
    val seeds: Int = 0,                        // connected seeds (subset of peers)
    val peersKnown: Int = 0,                   // peers in list (known, maybe not connected)
    val connecting: Int = 0,                   // connect candidates / half-open attempts
    val trackersWorking: Int = 0,              // trackers whose last announce worked
    val trackersTotal: Int = 0,
    val webSeedCount: Int = 0,
    val canRetry: Boolean = false,
    val exported: Boolean = false,   // user exported a public Downloads copy
    val exporting: Boolean = false,  // export copy in progress
    // Set only after the finished file was probed (CodecCompat
    // .assessFile): non-null means "downloaded, but may not play on
    // this phone" — shown instead of any playable claim.
    val codecWarning: String? = null
) {
    val paused: Boolean get() = state == TorrentEntryState.Paused
    val finished: Boolean get() = state == TorrentEntryState.Completed
}

/** Aggregate numbers for the foreground-service notification. */
data class DownloadAggregate(
    val activeCount: Int = 0,     // fetching + downloading (not paused)
    val seedingCount: Int = 0,
    val verifyingCount: Int = 0,  // completion integrity check running
    val progress: Float = -1f,    // weighted 0..1, -1 = indeterminate
    val downloadRate: Long = 0,
    val headline: String = "",
    val pausedCount: Int = 0,
    val exportingCount: Int = 0
)

/**
 * Back-compat single-torrent snapshot (the pre-manager API). New UI uses
 * [TorrentManager.items]; this mirrors the streaming/first entry.
 */
data class TorrentUiState(
    val phase: Phase = Phase.Idle,
    val title: String = "",
    val files: List<TorrentFileEntry> = emptyList(),
    val selectedIndex: Int = -1,
    val progress: Float = 0f,
    val downloadRate: Long = 0,
    val peers: Int = 0,
    val downloadedBytes: Long = 0,
    val paused: Boolean = false,
    val finished: Boolean = false,
    val streamUrl: String? = null,
    val message: String? = null,
    val fetchElapsedSec: Int = 0,
    val dhtNodes: Long = 0,
    val canRetry: Boolean = false
) {
    enum class Phase { Idle, FetchingMetadata, Ready, Downloading, Error }
}

private val VIDEO_EXT = setOf(
    "mp4", "mkv", "avi", "mov", "webm", "m4v", "mpg", "mpeg", "ts", "wmv", "flv", "3gp"
)

private fun mimeFor(name: String): String =
    when (name.substringAfterLast('.', "").lowercase(Locale.US)) {
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "avi" -> "video/x-msvideo"
        "ts" -> "video/mp2t"
        "mp3" -> "audio/mpeg"
        "srt" -> "application/x-subrip"
        else -> "application/octet-stream"
    }

// ------------------------------------------------------- magnet parsing ---

/**
 * Well-known public UDP trackers added to EVERY magnet/.torrent (unless
 * the .torrent is marked private), de-duplicated against its own list.
 * With announce_to_all_trackers/tiers on, each one is announced to, so a
 * dead/private tracker in the original list can't stall peer discovery.
 */
private val PUBLIC_TRACKERS = listOf(
    "udp://tracker.opentrackr.org:1337/announce",
    "udp://tracker.openbittorrent.com:6969/announce",
    "udp://tracker.coppersurfer.tk:6969/announce",
    "udp://tracker.leechers-paradise.org:6969/announce",
    "udp://explodie.org:6969/announce",
    "udp://tracker.torrent.eu.org:451/announce",
    "udp://open.stealth.si:80/announce",
    "udp://tracker.bittor.pw:1337/announce",
    "udp://public.popcorn-tracker.org:6969/announce",
    "udp://tracker.dler.org:6969/announce",
    "udp://exodus.desync.com:6969/announce",
    "udp://open.demonii.com:1337/announce",
    "udp://tracker.internetwarriors.net:1337/announce",
    "udp://tracker.tiny-vps.com:6969/announce",
    "udp://retracker.lanta-net.ru:2710/announce"
)

private data class ParsedMagnet(
    /** Magnet rebuilt for libtorrent: wss trackers stripped, public UDP trackers + ws= kept. */
    val normalized: String,
    /** http(s) exact-source (xs=) .torrent URLs, in order. */
    val exactSources: List<String>,
    val displayName: String?,
    /** v1 info-hash as lowercase hex, when the xt= is a btih hash. */
    val infoHashV1Hex: String?,
    /** http(s) web seeds from ws= (BEP 19), in order. */
    val webSeeds: List<String> = emptyList(),
    /** Stable de-duplication key: v1 hex, or "btmh:<hash>" for v2-only. */
    val dedupeKey: String? = null
)

private fun urlDecode(v: String): String =
    runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)

private fun urlEncode(v: String): String =
    URLEncoder.encode(v, "UTF-8").replace("+", "%20")

/** Base32 (RFC 4648, no padding) -> lowercase hex; null when not valid base32. */
private fun base32ToHex(v: String): String? {
    val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    var buffer = 0L
    var bits = 0
    val out = StringBuilder()
    for (c in v.uppercase(Locale.US)) {
        val idx = alphabet.indexOf(c)
        if (idx < 0) return null
        buffer = (buffer shl 5) or idx.toLong()
        bits += 5
        if (bits >= 8) {
            bits -= 8
            out.append("%02x".format(((buffer ushr bits) and 0xFF).toInt()))
        }
    }
    return out.toString()
}

/**
 * Parse + clean a user-supplied magnet link.
 *
 * Why: many magnets in the wild carry only wss:// (WebTorrent) trackers,
 * which libtorrent cannot use — metadata fetch then hangs until timeout
 * even though the swarm is healthy. Those are stripped, and when fewer
 * usable (udp/http/https) trackers are kept and the well-known public
 * UDP trackers are ALWAYS added on top, so tracker + DHT peer discovery
 * both have a chance even if the magnet's own trackers are dead. ws=
 * web seeds are kept (libtorrent understands them) and also returned so
 * they can be added explicitly via TorrentHandle.addUrlSeed.
 * xs= exact-source URLs are pulled out so the .torrent can be fetched
 * directly over HTTP(S) instead of waiting on peer metadata exchange.
 */
private fun parseMagnet(uri: String): ParsedMagnet? {
    val query = uri.substringAfter("magnet:?", "")
    if (query.isEmpty()) return null
    val params = query.split('&').mapNotNull { part ->
        val eq = part.indexOf('=')
        if (eq <= 0) null else part.substring(0, eq).lowercase(Locale.US) to
            urlDecode(part.substring(eq + 1))
    }
    val xts = params.filter { it.first == "xt" }.map { it.second }
    if (xts.none { it.startsWith("urn:btih:", true) || it.startsWith("urn:btmh:", true) }) {
        return null
    }
    val trackers = params.filter { it.first == "tr" }.map { it.second.trim() }
        .filter {
            it.startsWith("udp://", true) || it.startsWith("http://", true) ||
                it.startsWith("https://", true)
        }
        .distinctBy { it.lowercase(Locale.US) }
        .toMutableList()
    // v2.7.1 (audit): never inject public trackers into a magnet
    // that carries its own — it may be private (BEP-27 is only
    // known after metadata, by then the announce already leaked).
    // Trackerless magnets still get public help to find metadata.
    if (trackers.isEmpty()) {
        for (t in PUBLIC_TRACKERS) trackers.add(t)
    }
    val webSeeds = params.filter { it.first == "ws" }
        .map { it.second.trim() }
        .filter { it.startsWith("https://", true) || it.startsWith("http://", true) }
        .distinct()
    val exactSources = params.filter { it.first == "xs" || it.first == "as" }
        .map { it.second.trim() }
        .filter { it.startsWith("https://", true) || it.startsWith("http://", true) }
        .distinct()
    val displayName = params.firstOrNull { it.first == "dn" }?.second?.takeIf { it.isNotBlank() }
    val btih = xts.firstOrNull { it.startsWith("urn:btih:", true) }
        ?.substringAfterLast(':')?.trim()
    val infoHashV1Hex = when {
        btih == null -> null
        btih.length == 40 && btih.all { it in "0123456789abcdefABCDEF" } ->
            btih.lowercase(Locale.US)
        btih.length == 32 -> base32ToHex(btih)
        else -> null
    }
    val rebuilt = StringBuilder("magnet:?")
    val parts = mutableListOf<String>()
    xts.forEach { parts.add("xt=" + urlEncode(it)) }
    displayName?.let { parts.add("dn=" + urlEncode(it)) }
    // Keep peer hints (x.pe) and anything else libtorrent understands;
    // drop tr/xs/as (handled above) so nothing unusable is passed through.
    params.filter { it.first !in setOf("xt", "dn", "tr", "xs", "as", "ws") }
        .forEach { parts.add(it.first + "=" + urlEncode(it.second)) }
    trackers.forEach { parts.add("tr=" + urlEncode(it)) }
    webSeeds.forEach { parts.add("ws=" + urlEncode(it)) }
    rebuilt.append(parts.joinToString("&"))
    val btmh = xts.firstOrNull { it.startsWith("urn:btmh:", true) }
        ?.substringAfterLast(':')?.trim()?.lowercase(Locale.US)
    val dedupeKey = infoHashV1Hex ?: btmh?.let { "btmh:$it" }
    return ParsedMagnet(rebuilt.toString(), exactSources, displayName, infoHashV1Hex, webSeeds, dedupeKey)
}

/**
 * Web seeds from a .torrent's top-level "url-list" (BEP 19: one string or
 * a list of strings), parsed straight from the bencode so they can be
 * added via TorrentHandle.addUrlSeed even when the TorrentInfo came from
 * peer metadata (which carries no url-list). libtorrent also uses
 * url-list itself when the .torrent is added directly; addUrlSeed is a
 * no-op for duplicates, so doing both is safe.
 */
private fun parseUrlList(bytes: ByteArray): List<String> {
    // ISO-8859-1 keeps a 1:1 byte<->char mapping for the ASCII structure.
    val text = String(bytes, Charsets.ISO_8859_1)
    val key = text.indexOf("8:url-list")
    if (key < 0) return emptyList()
    var i = key + "8:url-list".length
    fun readString(): String? {
        var len = 0
        var digits = 0
        while (i < text.length && text[i].isDigit()) {
            len = len * 10 + (text[i] - '0'); i++; digits++
            if (len > 8192) return null
        }
        if (digits == 0 || i >= text.length || text[i] != ':') return null
        i++
        if (i + len > text.length) return null
        val v = text.substring(i, i + len); i += len
        return v
    }
    val out = mutableListOf<String>()
    if (i < text.length && text[i] == 'l') {
        i++
        while (i < text.length && text[i] != 'e') {
            out.add(readString() ?: break)
        }
    } else {
        readString()?.let { out.add(it) }
    }
    return out.map { it.trim() }
        .filter { it.startsWith("https://", true) || it.startsWith("http://", true) }
        .distinct()
}

/** True when the .torrent's info dict carries "private" = 1 (BEP 27). */
private fun isPrivateTorrent(bytes: ByteArray): Boolean =
    String(bytes, Charsets.ISO_8859_1).contains("7:privatei1e")

/**
 * Download a .torrent from an xs= exact-source URL. Blocking; call off-thread.
 * Returns null on any failure (caller falls back to peer metadata fetch).
 * Note: plain http:// sources are blocked by the app's network security
 * config (cleartext only for loopback), so in practice https:// works and
 * http:// quietly falls through to the magnet path.
 */
private fun downloadTorrentFile(url: String): ByteArray? {
    var current = url
    // Overall budget: per-read timeouts alone let a slow-drip host
    // (or a chain of redirects) hold the Fetching state for minutes
    // per source before peer metadata even starts.
    val deadlineMs = System.currentTimeMillis() + 30_000
    repeat(5) {
        if (System.currentTimeMillis() > deadlineMs) return null
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 10_000
                instanceFollowRedirects = false // handled manually (http->https)
                setRequestProperty("User-Agent", "SeBPlayer/2.1 (Android)")
                setRequestProperty("Accept", "application/x-bittorrent, */*")
            }
            when (conn.responseCode) {
                in 300..399 -> {
                    val loc = conn.getHeaderField("Location") ?: return null
                    current = URL(URL(current), loc).toString()
                    if (!current.startsWith("https://", true) &&
                        !current.startsWith("http://", true)) return null
                }
                in 200..299 -> {
                    val out = java.io.ByteArrayOutputStream()
                    conn.inputStream.use { input ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0
                        while (true) {
                            if (System.currentTimeMillis() > deadlineMs)
                                return null
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > 10 * 1024 * 1024) return null // .torrent files are small
                            out.write(buf, 0, n)
                        }
                    }
                    return out.toByteArray().takeIf { it.isNotEmpty() }
                }
                else -> return null
            }
        } catch (e: Exception) {
            return null
        } finally {
            conn?.disconnect()
        }
    }
    return null
}

/* ---- Torrent download pure helpers (unit-tested) ---- */

/**
 * The files an entry is really downloading. An empty persisted
 * wanted set used to mean "all" in verify/export but "none" in
 * file priorities — a restored entry could verify/export files it
 * never downloaded. Empty now consistently means the default pick
 * (largest video, else largest file), matching loadInfo().
 */
fun effectiveWantedIndices(files: List<TorrentFileEntry>,
                           wanted: Set<Int>): Set<Int> {
    val valid = wanted.filter { idx -> files.any { it.index == idx } }
        .toSet()
    if (valid.isNotEmpty()) return valid
    val pick = files.filter { it.isVideo }.maxByOrNull { it.sizeBytes }
        ?: files.maxByOrNull { it.sizeBytes }
    return pick?.let { setOf(it.index) } ?: emptySet()
}

/** Plain-language libtorrent error (disk full was the big one:
 *  the torrent pauses itself and the card sat at 0 B/s forever
 *  because status.errorCode() was never read). */
fun torrentErrorMessage(raw: String): String {
    val m = raw.lowercase()
    return when {
        isStorageErrorText(m) ->
            "Not enough storage — free some space, then tap " +
                "Try again. Progress so far is saved."
        m.contains("permission") || m.contains("access") ->
            "SeB can't write the download file (storage permission). " +
                "Tap Try again; if it repeats, delete and re-add it."
        m.contains("no such file") || m.contains("not found") ->
            "A download file went missing. Tap Try again — SeB " +
                "will recheck and repair it."
        else ->
            "The download stopped with an error. Tap Try again — " +
                "progress so far is saved."
    }
}

/** Bytes still needed on disk for [wantedTotal] given what is
 *  already allocated; export needs a second full copy. */
fun torrentSpaceNeeded(wantedTotal: Long, alreadyAllocated: Long,
                       exportCopy: Boolean): Long {
    val remaining = (wantedTotal - alreadyAllocated).coerceAtLeast(0)
    return remaining + if (exportCopy) wantedTotal else 0L
}

// ------------------------------------------------------------- manager ----

/** Mutable per-download bookkeeping; [ui] is the published snapshot. */
private class TorrentEntry(val id: String) {
    var ui: TorrentItemUi = TorrentItemUi(id = id)
    var magnet: String? = null            // original user magnet, if any
    var torrentFile: String? = null       // saved .torrent bytes (meta dir name)
    var infoHash: String? = null          // v1 hex, for de-duplication
    var info: TorrentInfo? = null
    var handle: TorrentHandle? = null
    /** Bumped when this entry's fetch is abandoned (delete/retry). */
    @Volatile var generation = 0
    var restorePaused = false             // persisted paused flag, applied on load
    var restoreError = false              // persisted error: wait for manual retry
    var exported = false                  // public Downloads copy done
    var wasCompleted = false              // sticky: once VERIFIED complete, never re-download
    @Volatile var exporting = false
    var completedHandled = false          // completion side-effects already ran
    // Completion integrity: a finished-looking file that fails the
    // size/probe check is NOT complete. verifyFailed blocks every
    // sticky-completed shortcut until a repair re-verifies it.
    @Volatile var verifying = false
    @Volatile var verifyFailed = false
    @Volatile var needsRecheck = false    // force libtorrent piece recheck on repair
    @Volatile var codecWarning: String? = null
    @Volatile var lastPublishAttemptMs = 0L // auto-save retry throttle
    var webSeeds: List<String> = emptyList() // ws= / url-list, applied to handle
    var privateTorrent = false            // BEP 27: don't inject public trackers
    var trackersInjected = false          // PUBLIC_TRACKERS added to TorrentInfo
    @Volatile var downloadStartedAtMs = 0L
    @Volatile var lastKickMs = 0L         // last force-reannounce/DHT kick
    @Volatile var lastTrackerCheckMs = 0L
    @Volatile var offlineWaiting = false // auto-retry on reconnect
    @Volatile var lastVerifiedAtMs = 0L // skip duplicate export probe
}

class TorrentManager private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val persistLock = Any()
    private var persistGen = 0L
    private var persistWrittenGen = 0L
    /** Serialises magnet adds so the new handle can be identified by diff. */
    private val magnetAddLock = Any()
    private val entries = mutableListOf<TorrentEntry>()

    /** App-specific external Downloads/SeB Player (no permission needed). */
    val saveDir: File = File(
        appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: appContext.filesDir,
        "SeB Player"
    ).apply { mkdirs() }

    /** Internal storage for persisted .torrent bytes. */
    private val metaDir: File = File(appContext.filesDir, "torrent-meta").apply { mkdirs() }
    private val prefs = appContext.getSharedPreferences("seb_torrents", Context.MODE_PRIVATE)

    private fun resumeFileFor(infoHash: String?, id: String?): File {
        val name = (infoHash?.lowercase(Locale.US)?.takeIf { it.length == 40 }
            ?: id ?: "unknown") + ".resume"
        return File(metaDir, name)
    }
    private fun resumeFile(entry: TorrentEntry): File =
        resumeFileFor(entry.infoHash, entry.id)
    /** Ask libtorrent to emit resume data (async alert writes the file). */
    private fun requestResumeSave(entry: TorrentEntry) {
        runCatching {
            val th = entry.handle ?: return
            if (th.needSaveResumeData()) th.saveResumeData()
            else th.saveResumeData()
        }
    }

    /** Ask every live torrent to persist resume data (service stop). */
    internal fun saveAllResumeData() {
        synchronized(lock) { entries.toList() }.forEach { requestResumeSave(it) }
    }

    /**
     * Verify every wanted file before anything may call this entry
     * complete or export it as playable: exact torrent size + a
     * MediaExtractor probe (video track, duration, readable sample)
     * via [DownloadVerification]. The private copy is probed when
     * present, else the public Downloads copy by Uri. On success the
     * real codec is assessed from the file itself and a risky codec
     * is stored as [TorrentEntry.codecWarning] — downloaded is not
     * the same as playable. Blocking (header probe only); call
     * off the main thread.
     */
    private fun verifyWantedFiles(
        entry: TorrentEntry
    ): DownloadVerification.Verdict {
        val wantedIdx = effectiveWantedIndices(
            entry.ui.files, entry.ui.wantedIndices)
        val wanted = entry.ui.files.filter { it.index in wantedIdx }
        if (wanted.isEmpty())
            return DownloadVerification.Verdict(
                DownloadVerification.Outcome.MISSING,
                "No downloaded file was found for this torrent.")
        entry.verifying = true
        try {
            for (file in wanted) {
                val onDisk = fileOnDisk(entry, file)
                val probe = when {
                    onDisk != null -> DownloadVerification.probeFile(
                        onDisk, file.sizeBytes)
                    else -> publicCopyUri(file)?.let { (uri, size) ->
                        DownloadVerification.probeUri(
                            appContext, uri, size, file.sizeBytes)
                    } ?: DownloadVerification.Probe(
                        exists = false, sizeBytes = 0L,
                        expectedBytes = file.sizeBytes, probeFailed = true)
                }
                val verdict = DownloadVerification.evaluate(
                    probe,
                    requireVideo = file.isVideo,
                    requireAudio = !file.isVideo &&
                        file.name.substringAfterLast('.', "")
                            .lowercase(Locale.US) in
                            setOf("mp3", "m4a", "aac", "ogg", "opus",
                                "flac", "wav"),
                    probeRequired =
                        DownloadVerification.probeRequiredFor(file.name))
                if (!verdict.ok) return verdict
            }
            // Codec verdict from the real file, not just its name:
            // release names often omit the x265/10-bit tag.
            val main = wanted.firstOrNull {
                it.index == entry.ui.selectedIndex && it.isVideo }
                ?: wanted.firstOrNull { it.isVideo }
            entry.codecWarning = main?.let { f ->
                val a = fileOnDisk(entry, f)?.takeIf { it.isFile }
                    ?.let { CodecCompat.assessFile(it) }
                    ?: CodecCompat.assessName(f.name)
                if (a.risky) a.warning.ifBlank {
                    "This is ${a.codecLabel} — your phone's hardware " +
                        "may not play it (black screen, audio only)."
                } else null
            }
            entry.lastVerifiedAtMs = System.currentTimeMillis()
            return DownloadVerification.Verdict(
                DownloadVerification.Outcome.OK)
        } finally {
            entry.verifying = false
        }
    }

    /** Mark an entry not-complete after a failed verification:
     *  plain error + Try again (piece recheck/repair), never a
     *  silent Completed and never exported as playable. */
    private fun failVerification(
        entry: TorrentEntry, verdict: DownloadVerification.Verdict
    ) {
        entry.verifyFailed = true
        entry.needsRecheck = true
        entry.wasCompleted = false
        entry.completedHandled = true
        entry.exported = false
        entry.codecWarning = null
        runCatching { entry.handle?.pause() } // never seed a bad file
        updateUi(entry) {
            it.copy(
                state = TorrentEntryState.Error, canRetry = true,
                progress = it.progress.coerceAtMost(0.99f),
                downloadRate = 0, uploadRate = 0, etaSec = -1,
                message = verdict.message.ifBlank {
                    "This download looks incomplete or corrupt."
                } + " Tap Try again — SeB will recheck the pieces " +
                    "and repair it."
            )
        }
        persist()
        notifyVerificationFailed(entry)
        updateService()
    }

    private fun notifyVerificationFailed(entry: TorrentEntry) {
        runCatching {
            val nm = appContext.getSystemService(NotificationManager::class.java)
                ?: return
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(
                NotificationChannel("seb_downloads_done", "Download complete",
                    NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(appContext,
                stableNotificationId(entry.id, base = 5_000_000),
                Intent(appContext, MainActivity::class.java)
                    .putExtra("open_downloads", true)
                    .putExtra("torrent_id", entry.id)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val text = entry.ui.message
                ?: "This download looks incomplete or corrupt."
            nm.notify(stableNotificationId(entry.id, base = 5_000_000),
                NotificationCompat.Builder(appContext, "seb_downloads_done")
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("Download needs repair")
                    .setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                    .setContentIntent(open)
                    .setAutoCancel(true).setOngoing(false)
                    .setColor(0xFFF5B53F.toInt()).build())
        }
    }

    /** Dismissible completion notification (separate from the FGS one).
     *  Only ever called after [verifyWantedFiles] passed. */
    private fun notifyCompleted(entry: TorrentEntry) {
        // If the probed codec is one this phone's hardware cannot
        // play, the notification says so plainly instead of a plain
        // "complete" (Backrooms lesson).
        val warning = entry.codecWarning
        val warningText = if (warning == null) "" else
            DownloadVerification.completedStatus(
                "Downloaded.", codecRisky = true, codecWarning = warning)
        runCatching {
            val nm = appContext.getSystemService(NotificationManager::class.java)
                ?: return
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(
                NotificationChannel("seb_downloads_done", "Download complete",
                    NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(appContext,
                stableNotificationId(entry.id, base = 5_000_000),
                Intent(appContext, MainActivity::class.java)
                    .putExtra("open_downloads", true)
                    .putExtra("torrent_id", entry.id)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            nm.notify(stableNotificationId(entry.id, base = 5_000_000),
                NotificationCompat.Builder(appContext, "seb_downloads_done")
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(
                        if (warning != null) "Downloaded — codec warning"
                        else "Download complete")
                    .setContentText(
                        if (warning != null) warningText
                        else entry.ui.title.ifBlank { "Torrent download" })
                    .setStyle(NotificationCompat.BigTextStyle().bigText(
                        if (warning != null) warningText
                        else entry.ui.title.ifBlank { "Torrent download" }))
                    .setContentIntent(open)
                    .setAutoCancel(true).setOngoing(false)
                    .setColor(0xFFF5B53F.toInt()).build())
        }
    }

    /** The downloads list, newest last. Observed by the UI. */
    var items by mutableStateOf<List<TorrentItemUi>>(emptyList())
        private set

    /** Transient calm notice (invalid link, duplicate, …); UI can dismiss. */
    var notice by mutableStateOf<String?>(null)
        private set

    /** Seeding toggle, persisted; off by default. */
    var seedingEnabled by mutableStateOf(prefs.getBoolean(KEY_SEEDING, false))
        private set

    /**
     * Upload / download caps in KB/s; 0 = unlimited (libtorrent's
     * own meaning, and the default so nothing changes until the
     * user asks). Applied to the live session through the same
     * settings_pack path the rest of the tuning uses, so a running
     * torrent feels it immediately - no restart, no reseed.
     */
    var uploadLimitKb by mutableStateOf(prefs.getInt(KEY_UPLOAD_KB, 0))
        private set
    var downloadLimitKb by mutableStateOf(prefs.getInt(KEY_DOWN_KB, 0))
        private set

    /** Back-compat snapshot of the streaming (or first) entry. */
    val state: TorrentUiState
        get() {
            val item = items.firstOrNull { it.id == streamEntryId } ?: items.firstOrNull()
                ?: return TorrentUiState(message = notice)
            return TorrentUiState(
                phase = when (item.state) {
                    TorrentEntryState.Fetching -> TorrentUiState.Phase.FetchingMetadata
                    TorrentEntryState.Error -> TorrentUiState.Phase.Error
                    TorrentEntryState.Completed -> TorrentUiState.Phase.Downloading
                    TorrentEntryState.Paused -> TorrentUiState.Phase.Downloading
                    TorrentEntryState.Downloading -> TorrentUiState.Phase.Downloading
                },
                title = item.title,
                files = item.files,
                selectedIndex = item.selectedIndex,
                progress = item.progress,
                downloadRate = item.downloadRate,
                peers = item.peers,
                downloadedBytes = item.downloadedBytes,
                paused = item.paused,
                finished = item.finished,
                streamUrl = if (item.id == streamEntryId) server?.url else null,
                message = item.message,
                fetchElapsedSec = item.fetchElapsedSec,
                dhtNodes = item.dhtNodes,
                canRetry = item.canRetry
            )
        }

    @Volatile private var session: SessionManager? = null
    private var server: LocalStreamServer? = null
    @Volatile private var streamEntryId: String? = null
    @Volatile private var polling = false
    @Volatile private var restoring = false
    @Volatile private var serviceWanted = false
    private var pollTicks = 0

    companion object {
        private const val METADATA_TIMEOUT_SEC = 120
        private const val KEY_ENTRIES = "entries_v1"
        private const val KEY_SEEDING = "seeding_enabled"
        private const val KEY_UPLOAD_KB = "upload_limit_kb"
        private const val KEY_DOWN_KB = "download_limit_kb"
        @Volatile private var instance: TorrentManager? = null
        fun shared(context: Context): TorrentManager =
            instance ?: synchronized(this) {
                instance ?: TorrentManager(context).also { instance = it }
            }

        /** Badge count WITHOUT constructing the manager/restoring. */
        fun peekActiveCount(context: Context): Int = runCatching {
            instance?.let { m ->
                return m.items.count {
                    it.state == TorrentEntryState.Downloading ||
                        it.state == TorrentEntryState.Fetching }
            }
            val prefs = context.applicationContext
                .getSharedPreferences("seb_torrents", Context.MODE_PRIVATE)
            val raw = SecureStore.getString(prefs, KEY_ENTRIES, null)
                ?: return 0
            val arr = JSONArray(raw)
            var n = 0
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (!o.optBoolean("completed", false) &&
                    !o.optBoolean("paused", false) &&
                    !o.optBoolean("error", false)) n++
            }
            n
        }.getOrDefault(0)
    }

    init {
        // LAZY (v2.5.9 root-cause fix): constructing the manager must
        // be free. Home/drawer only wanted a badge count, but init
        // used to restore torrents -> native libtorrent session +
        // completed-file export + FGS, seconds after Home opened,
        // on a weak phone already scanning + decoding posters.
        // Restore now happens in ensureRestored(), called only when
        // the user actually opens Downloads or adds a torrent.
    }

    @Volatile private var restored = false
    fun ensureRestored() {
        if (restored) return
        synchronized(this) {
            if (restored) return
            restored = true
        }
        ensureNetworkCallback()
        thread(name = "torrent-init") {
            runCatching { Achievements.ensureSeeded(appContext) }
            migrateLegacyDir()
            runCatching { restorePersisted() }
                .onFailure { CrashLog.record(appContext, "torrent-restore", it) }
        }
    }

    @Volatile private var netCallbackOn = false
    /** Offline queue: magnet fetches that failed offline retry
     *  by themselves when connectivity returns. */
    private fun ensureNetworkCallback() {
        if (netCallbackOn) return
        netCallbackOn = true
        runCatching {
            val cm = appContext.getSystemService(
                android.net.ConnectivityManager::class.java) ?: return
            cm.registerDefaultNetworkCallback(
                object : android.net.ConnectivityManager
                    .NetworkCallback() {
                    override fun onAvailable(
                        network: android.net.Network) {
                        synchronized(lock) { entries.toList() }
                            .filter { it.offlineWaiting &&
                                it.ui.state ==
                                    TorrentEntryState.Error }
                            .forEach { retry(it.id) }
                    }
                })
        }.onFailure { netCallbackOn = false }
    }

    /** Move pre-manager downloads (…/torrents) into the new save dir. */
    private fun migrateLegacyDir() {
        runCatching {
            val legacy = File(appContext.getExternalFilesDir(null) ?: return, "torrents")
            if (!legacy.isDirectory) return
            legacy.listFiles()?.forEach { child ->
                val dest = File(saveDir, child.name)
                if (!dest.exists()) runCatching { child.renameTo(dest) }
            }
        }
    }

    // ------------------------------------------------------------ helpers -

    private fun entryById(id: String?): TorrentEntry? =
        synchronized(lock) { entries.firstOrNull { it.id == id } }

    private fun publish() {
        val snapshot = synchronized(lock) {
            // Belt-and-braces: one row per torrent, keyed by info-hash.
            val seen = mutableSetOf<String>()
            entries.filter { e ->
                val key = e.infoHash?.lowercase(Locale.US) ?: e.id
                seen.add(key)
            }.map { it.ui.copy(exported = it.exported, exporting = it.exporting,
                codecWarning = it.codecWarning) }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) items = snapshot
        else main.post { items = snapshot }
    }

    private fun updateUi(entry: TorrentEntry, transform: (TorrentItemUi) -> TorrentItemUi) {
        synchronized(lock) { entry.ui = transform(entry.ui) }
        publish()
    }

    private fun showNotice(msg: String?) {
        if (Looper.myLooper() == Looper.getMainLooper()) notice = msg
        else main.post { notice = msg }
    }

    fun dismissNotice() = showNotice(null)

    @Synchronized
    private fun ensureSession(): SessionManager {
        session?.let { return it }
        val sm = SessionManager()
        sm.start()
        // Peer discovery must be fully on and aggressive, or magnet
        // metadata fetch / first peers can take ~1min: DHT + LSD + port
        // mapping, DHT not as fallback-only, announce to every tracker
        // and tier, several DHT bootstrap routers so the routing table
        // fills in seconds, short announce/timeout intervals, plenty of
        // connection slots and no queue limits pausing fresh torrents.
        // Each setting is set in its own runCatching so one unknown enum
        // on a future jlibtorrent can't drop the whole pack.
        val sp = SettingsPack()
        fun bool(name: settings_pack.bool_types, v: Boolean) =
            runCatching { sp.setBoolean(name.swigValue(), v) }
        fun int(name: settings_pack.int_types, v: Int) =
            runCatching { sp.setInteger(name.swigValue(), v) }
        fun str(name: settings_pack.string_types, v: String) =
            runCatching { sp.setString(name.swigValue(), v) }
        // Discovery channels: all on, both transports, both directions.
        bool(settings_pack.bool_types.enable_dht, true)
        bool(settings_pack.bool_types.enable_lsd, true)
        bool(settings_pack.bool_types.enable_upnp, true)
        bool(settings_pack.bool_types.enable_natpmp, true)
        bool(settings_pack.bool_types.use_dht_as_fallback, false)
        bool(settings_pack.bool_types.announce_to_all_trackers, true)
        bool(settings_pack.bool_types.announce_to_all_tiers, true)
        bool(settings_pack.bool_types.prefer_udp_trackers, true)
        bool(settings_pack.bool_types.enable_outgoing_utp, true)
        bool(settings_pack.bool_types.enable_incoming_utp, true)
        bool(settings_pack.bool_types.enable_outgoing_tcp, true)
        bool(settings_pack.bool_types.enable_incoming_tcp, true)
        bool(settings_pack.bool_types.listen_system_port_fallback, true)
        bool(settings_pack.bool_types.dht_restrict_routing_ips, false)
        bool(settings_pack.bool_types.dht_restrict_search_ips, false)
        // Bootstrap + listen port range (libtorrent has no range syntax;
        // listing ports opens one socket each, UPnP/NAT-PMP map them).
        str(
            settings_pack.string_types.dht_bootstrap_nodes,
            "router.bittorrent.com:6881,dht.transmissionbt.com:6881," +
                "router.utorrent.com:6881,dht.libtorrent.org:25401"
        )
        str(
            settings_pack.string_types.listen_interfaces,
            "0.0.0.0:6881,0.0.0.0:6882,0.0.0.0:6883,0.0.0.0:6884,[::]:6881"
        )
        // Slots: connections, unchoke, queue/active limits (defaults
        // active_downloads=3 / active_dht_limit=88 can queue a fresh
        // torrent behind others and delay its first announce).
        int(settings_pack.int_types.connections_limit, 200)
        int(settings_pack.int_types.unchoke_slots_limit, 16)
        int(settings_pack.int_types.active_downloads, 5)
        int(settings_pack.int_types.active_limit, 20)
        int(settings_pack.int_types.active_tracker_limit, 2000)
        int(settings_pack.int_types.active_dht_limit, 500)
        int(settings_pack.int_types.active_lsd_limit, 200)
        int(settings_pack.int_types.max_peerlist_size, 8000)
        int(settings_pack.int_types.max_paused_peerlist_size, 2000)
        // Aggressive timing: announce often, give up on dead trackers /
        // peers fast, reconnect sooner, open connections in bursts.
        int(settings_pack.int_types.min_announce_interval, 60)
        int(settings_pack.int_types.dht_announce_interval, 300)
        int(settings_pack.int_types.local_service_announce_interval, 60)
        int(settings_pack.int_types.auto_scrape_min_interval, 300)
        int(settings_pack.int_types.tracker_completion_timeout, 15)
        int(settings_pack.int_types.tracker_receive_timeout, 8)
        int(settings_pack.int_types.stop_tracker_timeout, 1)
        int(settings_pack.int_types.connection_speed, 50)
        int(settings_pack.int_types.peer_connect_timeout, 10)
        int(settings_pack.int_types.handshake_timeout, 10)
        int(settings_pack.int_types.min_reconnect_time, 15)
        int(settings_pack.int_types.dht_search_branching, 8)
        int(settings_pack.int_types.dht_max_peers_reply, 200)
        runCatching { sm.applySettings(sp) }
        runCatching { if (!sm.isDhtRunning()) sm.startDht() }
        sm.maxActiveSeeds(if (seedingEnabled) 10 else 0) // seeding off by default
        // Rate caps at session start. 0 keeps libtorrent's
        // "unlimited"; a saved cap survives restarts.
        runCatching { sm.uploadRateLimit(uploadLimitKb) }
        runCatching { sm.downloadRateLimit(downloadLimitKb) }
        // Persist libtorrent resume data (piece bitfield) so a completed
        // or partial torrent restores instantly instead of re-checking /
        // re-downloading pieces (the 88%-after-complete bug).
        runCatching {
            sm.addListener(object : AlertListener {
                override fun types(): IntArray =
                    intArrayOf(AlertType.SAVE_RESUME_DATA.swig())
                override fun alert(alert: Alert<*>) {
                    val a = alert as? SaveResumeDataAlert ?: return
                    runCatching {
                        val bytes = AddTorrentParams.writeResumeData(a.params()).bencode()
                        val hash = runCatching {
                            a.handle().infoHash().toString().lowercase(Locale.US)
                                .filter { it in "0123456789abcdef" }
                        }.getOrDefault("")
                        val entry = synchronized(lock) {
                            entries.firstOrNull {
                                it.infoHash?.lowercase(Locale.US) == hash ||
                                it.handle == a.handle()
                            }
                        }
                        // Always the name resumeFile(entry) will
                        // look for (v2/btmh entries key by id, not
                        // by the 64-char hash the alert reports).
                        val f = if (entry != null) resumeFile(entry)
                            else resumeFileFor(hash, null)
                        val tmp = File(f.absolutePath + ".tmp")
                        tmp.writeBytes(bytes)
                        if (!tmp.renameTo(f)) {
                            runCatching { f.delete() }
                            if (!tmp.renameTo(f)) {
                                runCatching {
                                    tmp.copyTo(f, overwrite = true) }
                                tmp.delete()
                            }
                        }
                    }
                }
            })
        }
        session = sm
        return sm
    }

    /**
     * Force peer discovery NOW: tracker reannounce (all trackers/tiers,
     * per session settings) + DHT announce. jlibtorrent has no
     * force-LSD-announce; LSD runs on the 60s interval set above.
     * Peer connection attempts themselves are driven by libtorrent once
     * peers are known (connection_speed=100/s, 400 slots); there is no
     * "connect to unknown peers" call, so reannounce/DHT is the lever.
     */
    private fun kickDiscovery(entry: TorrentEntry, th: TorrentHandle) {
        entry.lastKickMs = System.currentTimeMillis()
        runCatching { th.forceReannounce() }
        runCatching { th.forceDHTAnnounce() }
    }

    /** Add ws=/url-list web seeds to a live handle (duplicates no-op). */
    private fun applyWebSeeds(entry: TorrentEntry, th: TorrentHandle) {
        entry.webSeeds.forEach { url -> runCatching { th.addUrlSeed(url) } }
    }

    /**
     * Add the public UDP trackers to a .torrent's TorrentInfo before it
     * is added to the session (magnet path gets them in the magnet URI
     * itself). Tier 1 keeps the torrent's own trackers primary; with
     * announce_to_all_tiers they are all announced to anyway. Skipped
     * for private torrents (BEP 27) and done only once per entry.
     */
    private fun injectPublicTrackers(entry: TorrentEntry, ti: TorrentInfo) {
        if (entry.privateTorrent || entry.trackersInjected) return
        // Metadata came from peers (magnet, no .torrent bytes):
        // BEP-27 privacy is unknown, so never announce this
        // info-hash to public trackers on a resume re-add.
        if (entry.magnet != null && entry.torrentFile == null) return
        entry.trackersInjected = true
        PUBLIC_TRACKERS.forEach { url ->
            runCatching { ti.addTracker(url, 1) }
        }
    }

    /** (working, total) tracker counts for the UI; blocking, call rarely. */
    private fun trackerStats(th: TorrentHandle): Pair<Int, Int> =
        runCatching {
            val trackers = th.trackers()
            val working = trackers.count {
                runCatching { it.isWorking() }.getOrDefault(false)
            }
            working to trackers.size
        }.getOrDefault(0 to 0)

    // --------------------------------------------------------- persistence -

    private fun persist() {
        // Generation guard: a slow older snapshot can never overwrite
        // a newer one when persist() races on several threads.
        val gen = synchronized(persistLock) { ++persistGen }
        val arr = JSONArray()
        synchronized(lock) {
            val seenKeys = mutableSetOf<String>()
            for (e in entries) {
                val key = e.infoHash?.lowercase(Locale.US) ?: e.magnet?.trim() ?: e.id
                if (!seenKeys.add(key)) continue
                if (e.magnet == null && e.torrentFile == null) continue
                val o = JSONObject()
                o.put("id", e.id)
                e.magnet?.let { o.put("magnet", it) }
                e.torrentFile?.let { o.put("torrentFile", it) }
                e.infoHash?.let { o.put("infoHash", it) }
                o.put("title", e.ui.title)
                o.put("selected", e.ui.selectedIndex)
                o.put("wanted", JSONArray(e.ui.wantedIndices.toList()))
                o.put("paused", e.ui.state == TorrentEntryState.Paused || e.restorePaused)
                // A verification failure is never persisted as
                // completed/exported, however it got there.
                o.put("completed", !e.verifyFailed &&
                    (e.wasCompleted || e.exported ||
                        e.ui.state == TorrentEntryState.Completed))
                o.put("verifyFailed", e.verifyFailed)
                o.put("files", JSONArray().also { fa ->
                    e.ui.files.forEach { f -> fa.put(JSONObject()
                        .put("index", f.index).put("name", f.name)
                        .put("size", f.sizeBytes).put("offset", f.offsetInTorrent)
                        .put("video", f.isVideo)) }
                })
                o.put("totalWanted", e.ui.totalWantedBytes)
                o.put("progress", e.ui.progress.toDouble())
                o.put("downloaded", e.ui.downloadedBytes)
                o.put("error", e.ui.state == TorrentEntryState.Error)
                o.put("exported", e.exported && !e.verifyFailed)
                arr.put(o)
            }
        }
        // Magnet links / titles are sensitive: encrypted at rest
        // (SecureStore), plaintext fallback only if encryption fails.
        synchronized(persistLock) {
            if (gen < persistWrittenGen) return
            persistWrittenGen = gen
            val e = prefs.edit()
            SecureStore.putString(e, KEY_ENTRIES, arr.toString())
            e.apply()
        }
    }

    /** Re-add persisted downloads so they continue after an app restart. */
    private fun restorePersisted() {
        // Decrypts current format; migrates legacy plaintext on read.
        val raw = SecureStore.getString(prefs, KEY_ENTRIES, null) ?: return
        val restored = mutableListOf<TorrentEntry>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val magnet = o.optString("magnet").takeIf { it.isNotBlank() }
                val torrentFile = o.optString("torrentFile").takeIf { it.isNotBlank() }
                if (magnet == null && torrentFile == null) continue
                val e = TorrentEntry(o.optString("id").takeIf { it.isNotBlank() }
                    ?: UUID.randomUUID().toString())
                e.magnet = magnet
                e.torrentFile = torrentFile
                e.infoHash = o.optString("infoHash").takeIf { it.isNotBlank() }
                e.restorePaused = o.optBoolean("paused", false)
                e.verifyFailed = o.optBoolean("verifyFailed", false)
                e.needsRecheck = e.verifyFailed
                e.exported = o.optBoolean("exported", false) && !e.verifyFailed
                // Migration: exported implies it completed, even if an
                // older build overwrote completed=false during a recheck.
                // Either way it is only a claim: the restore thread
                // re-verifies the file before trusting it.
                e.wasCompleted = !e.verifyFailed &&
                    (o.optBoolean("completed", false) || e.exported)
                e.completedHandled = e.wasCompleted
                val wanted = mutableSetOf<Int>()
                o.optJSONArray("wanted")?.let { w ->
                    for (j in 0 until w.length()) wanted.add(w.optInt(j, -1))
                }
                wanted.remove(-1)
                val wasCompleted = e.wasCompleted
                e.restoreError = o.optBoolean("error", false) && !wasCompleted
                val restoredFiles = mutableListOf<TorrentFileEntry>()
                o.optJSONArray("files")?.let { fa ->
                    for (j in 0 until fa.length()) {
                        val fo = fa.optJSONObject(j) ?: continue
                        restoredFiles.add(TorrentFileEntry(
                            index = fo.optInt("index", j),
                            name = fo.optString("name"),
                            sizeBytes = fo.optLong("size", 0L),
                            offsetInTorrent = fo.optLong("offset", 0L),
                            isVideo = fo.optBoolean("video", false)))
                    }
                }
                e.ui = TorrentItemUi(
                    id = e.id,
                    title = o.optString("title"),
                    // Not Completed yet: the persisted flag is a
                    // claim the restore thread must re-verify first.
                    state = TorrentEntryState.Fetching,
                    progress = if (wasCompleted) 0.99f else
                        o.optDouble("progress", 0.0).toFloat()
                            .coerceIn(0f, 0.99f),
                    files = restoredFiles,
                    wantedIndices = wanted,
                    selectedIndex = o.optInt("selected", -1),
                    totalWantedBytes = o.optLong("totalWanted", 0L),
                    downloadedBytes = if (wasCompleted)
                        o.optLong("totalWanted", 0L)
                    else o.optLong("downloaded", 0L),
                    message = if (wasCompleted)
                        "Checking the downloaded file…"
                    else "Restoring download…"
                )
                restored.add(e)
            }
        }
        if (restored.isEmpty()) return
        // Drop persisted duplicates (same info-hash added twice in older
        // builds) so the list never shows one download twice.
        val deduped = restored.distinctBy { e ->
            e.infoHash?.lowercase(Locale.US) ?: e.magnet?.trim() ?: e.id
        }
        val hadDupes = deduped.size != restored.size
        if (hadDupes) { restored.clear(); restored.addAll(deduped) }
        synchronized(lock) { entries.addAll(restored) }
        if (hadDupes) persist()
        publish()
        restoring = true
        updateService()
        thread(name = "torrent-restore") {
            try {
                for (e in restored) {
                    if (entryById(e.id) == null) continue // deleted meanwhile
                    if (e.restoreError) {
                        // Don't burn battery re-fetching a dead swarm on
                        // every app start; the user can tap Try again.
                        updateUi(e) {
                            it.copy(
                                state = TorrentEntryState.Error, canRetry = true,
                                message = if (e.verifyFailed)
                                    "This download looks incomplete or " +
                                        "corrupt. Tap Try again — SeB will " +
                                        "recheck the pieces and repair it."
                                else
                                    "Couldn't fetch this torrent last time. " +
                                        "Tap Try again when you're ready."
                            )
                        }
                    } else if (!e.wasCompleted && e.ui.files.isNotEmpty() &&
                        e.ui.files.filter {
                            it.index in effectiveWantedIndices(
                                e.ui.files, e.ui.wantedIndices)
                        }.all { publicCopyExists(it) } &&
                        verifyWantedFiles(e).ok) {
                        // Per-file legacy check: every wanted file has
                        // an exact-size public copy AND probes playable
                        // (size/existence alone proved nothing).
                        e.wasCompleted = true; e.completedHandled = true
                        e.exported = true
                        updateUi(e) { it.copy(
                            state = TorrentEntryState.Completed, progress = 1f,
                            totalWantedBytes = it.files.filter { f ->
                                f.index in it.wantedIndices }
                                .sumOf { f -> f.sizeBytes }
                                .takeIf { v -> v > 0 } ?: it.totalWantedBytes,
                            downloadedBytes = it.totalWantedBytes,
                            downloadRate = 0, etaSec = 0,
                            message = completedMessage(e)) }
                        persist()
                    } else if (!e.wasCompleted && e.ui.files.isEmpty() &&
                        publicCopyByName(e.ui.title)?.let { (uri, size) ->
                            size > 0 && DownloadVerification.evaluate(
                                DownloadVerification.probeUri(
                                    appContext, uri, size, size),
                                requireVideo = true,
                                probeRequired = true).ok
                        } == true) {
                        // Legacy migration: a public copy that probes
                        // as a real playable video, even if the
                        // completed flag was overwritten by an older
                        // build's recheck. A same-name file that does
                        // not probe falls through to a real download.
                        val sz = publicCopySizeByName(e.ui.title)
                        e.wasCompleted = true; e.completedHandled = true
                        e.exported = true
                        updateUi(e) { it.copy(
                            state = TorrentEntryState.Completed, progress = 1f,
                            files = if (it.files.isEmpty()) listOf(
                                TorrentFileEntry(0, e.ui.title, sz, 0, true))
                                else it.files,
                            wantedIndices = if (it.wantedIndices.isEmpty())
                                setOf(0) else it.wantedIndices,
                            selectedIndex = if (it.selectedIndex < 0) 0
                                else it.selectedIndex,
                            totalWantedBytes = sz, downloadedBytes = sz,
                            downloadRate = 0, etaSec = 0,
                            message = completedMessage(e)) }
                        verifyWantedFiles(e) // sets codecWarning
                        updateUi(e) { it.copy(message = completedMessage(e)) }
                        persist()
                    } else if (e.wasCompleted) {
                        // Preserve a VERIFIED completed file across
                        // updates: do NOT re-add to libtorrent (that
                        // re-check can flip it to Downloading). But
                        // the persisted flag is only a claim — probe
                        // the file first; a corrupt/incomplete one
                        // becomes a plain repair error, not Completed.
                        if (e.ui.files.isEmpty()) {
                            // Metadata only, to learn file names/sizes;
                            // loadInfo() verifies and will not start a
                            // download for a verified entry.
                            val bytes = e.torrentFile?.let { fn ->
                                runCatching { File(metaDir, fn)
                                    .takeIf { it.isFile }?.readBytes() }.getOrNull()
                            }
                            if (bytes != null && bytes.isNotEmpty())
                                loadTorrentBytes(e, bytes)
                        }
                        if (!e.verifyFailed && e.ui.files.isNotEmpty()) {
                            val verdict = verifyWantedFiles(e)
                            if (!verdict.ok) {
                                failVerification(e, verdict)
                            } else {
                                if (!e.exported) exportCompleted(e)
                                updateUi(e) { it.copy(
                                    state = TorrentEntryState.Completed,
                                    progress = 1f,
                                    downloadRate = 0, etaSec = 0,
                                    message = completedMessage(e)) }
                                persist()
                            }
                        } else if (!e.verifyFailed && e.ui.files.isEmpty()) {
                            // No metadata and no file list: only a
                            // public copy that probes playable may
                            // keep the Completed claim.
                            val found = publicCopyByName(e.ui.title)
                            val verdict = if (found == null)
                                DownloadVerification.Verdict(
                                    DownloadVerification.Outcome.MISSING,
                                    "The downloaded file is missing.")
                            else DownloadVerification.evaluate(
                                DownloadVerification.probeUri(
                                    appContext, found.first,
                                    found.second, found.second),
                                requireVideo = true, probeRequired = true)
                            if (!verdict.ok) {
                                failVerification(e, verdict)
                            } else {
                                e.exported = true
                                e.codecWarning =
                                    CodecCompat.assessName(e.ui.title)
                                        .takeIf { it.risky }?.warning
                                updateUi(e) { it.copy(
                                    state = TorrentEntryState.Completed,
                                    progress = 1f,
                                    downloadRate = 0, etaSec = 0,
                                    message = completedMessage(e)) }
                                persist()
                            }
                        }
                    } else if (e.restorePaused) {
                        // Stay paused across restarts; metadata/files load
                        // when the user resumes.
                        updateUi(e) {
                            it.copy(state = TorrentEntryState.Paused, message = "Paused.")
                        }
                    } else {
                        startEntrySource(e)
                    }
                }
            } finally {
                restoring = false
                updateService()
            }
        }
    }

    /** Kick off metadata load for an entry from its saved source. */
    private fun startEntrySource(entry: TorrentEntry) {
        if ((entry.wasCompleted || entry.exported) && !entry.verifyFailed)
            return // verified complete: never re-download
        // Pause/resume/add spam must not stack parallel fetches for one
        // entry: bump generation so older fetch loops abandon, and reuse
        // the live handle when metadata is already known.
        if (entry.info != null && entry.handle != null) {
            runCatching { entry.handle?.unsetFlags(TorrentFlags.UPLOAD_MODE) }
            entry.handle?.let { maybeForceRecheck(entry, it) }
            runCatching { entry.handle?.resume() }
            updateUi(entry) { it.copy(state = TorrentEntryState.Downloading, message = null) }
            startPolling(); updateService(); return
        }
        val fileName = entry.torrentFile
        val bytes = fileName?.let {
            runCatching { File(metaDir, it).takeIf { f -> f.isFile }?.readBytes() }.getOrNull()
        }
        if (bytes != null && bytes.isNotEmpty()) {
            loadTorrentBytes(entry, bytes)
            return
        }
        val magnet = entry.magnet
        if (magnet != null) {
            fetchMagnet(entry, magnet)
        } else {
            updateUi(entry) {
                it.copy(
                    state = TorrentEntryState.Error, canRetry = false,
                    message = "Saved torrent data is missing. Delete it and add it again."
                )
            }
        }
    }

    private fun saveTorrentBytes(entry: TorrentEntry, bytes: ByteArray) {
        runCatching {
            val name = entry.id.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".torrent"
            File(metaDir, name).writeBytes(bytes)
            entry.torrentFile = name
        }
    }

    // -------------------------------------------------------------- adding -

    /**
     * Add a magnet link to the downloads list (never replaces others).
     * Attempts, in order: xs= exact-source .torrent download, then peer
     * metadata exchange on the cleaned magnet (wss trackers stripped, UDP
     * public UDP trackers added, DHT on) with a 120s retryable timeout.
     */
    fun addMagnet(magnetUri: String) {
        ensureRestored()
        val uri = magnetUri.trim()
        val parsed = if (uri.startsWith("magnet:?", ignoreCase = true)) parseMagnet(uri) else null
        if (parsed == null) {
            showNotice("That doesn't look like a magnet link (no info-hash found).")
            return
        }
        // De-duplicate by info-hash (v1 hex / base32 / v2 btmh), atomically
        // with the add so a double-tap or intent+manual race can't create
        // two entries for the same torrent.
        val entry = TorrentEntry(parsed.dedupeKey ?: UUID.randomUUID().toString())
        entry.magnet = uri
        entry.infoHash = parsed.dedupeKey
        entry.ui = TorrentItemUi(
            id = entry.id,
            title = parsed.displayName ?: "",
            state = TorrentEntryState.Fetching,
            message = "Fetching torrent info…"
        )
        val existing = synchronized(lock) {
            val found = entries.firstOrNull { e ->
                (parsed.dedupeKey != null && e.infoHash == parsed.dedupeKey) ||
                    e.magnet?.trim() == uri
            }
            if (found == null) entries.add(entry)
            found
        }
        if (existing != null) {
            showNotice("Already in your downloads.")
            when (existing.ui.state) {
                TorrentEntryState.Paused -> resume(existing.id)
                TorrentEntryState.Error -> retry(existing.id)
                else -> Unit
            }
            return
        }
        showNotice(null)
        publish()
        persist()
        updateService()
        thread(name = "torrent-magnet") { fetchMagnet(entry, uri) }
    }

    /** v1 info-hash hex of a live handle, or null (v2-only / invalid). */
    private fun handleHash(th: TorrentHandle): String? =
        runCatching { th.infoHash().toHex().lowercase(Locale.US) }.getOrNull()
            ?.takeIf { it.length == 40 && it.any { c -> c != '0' } }

    private fun fetchMagnet(entry: TorrentEntry, uri: String) {
        val parsed = parseMagnet(uri) ?: run {
            updateUi(entry) {
                it.copy(
                    state = TorrentEntryState.Error, canRetry = false,
                    message = "That doesn't look like a magnet link (no info-hash found)."
                )
            }
            updateService()
            return
        }
        val gen = ++entry.generation
        entry.webSeeds = parsed.webSeeds
        updateUi(entry) {
            it.copy(
                state = TorrentEntryState.Fetching,
                webSeedCount = parsed.webSeeds.size,
                title = it.title.ifBlank { parsed.displayName ?: "" },
                canRetry = false,
                fetchElapsedSec = 0,
                message = "Fetching torrent info…"
            )
        }
        updateService()
        if (!Offline.hasNetwork(appContext)) {
            // Queued in the list with its source saved — plain
            // message + Try again, not 120s of "Looking…" behind
            // a loading indicator. LAN peers can still serve
            // metadata on Wi-Fi without internet, hence hasNetwork
            // (any network) rather than isOnline here.
            entry.offlineWaiting = true
            updateUi(entry) {
                it.copy(
                    state = TorrentEntryState.Error, canRetry = true,
                    message = Offline.waitingMsg(appContext) +
                        " It will retry by itself when you reconnect."
                )
            }
            persist()
            updateService()
            return
        }
        try {
            val sm = ensureSession()
            // 1) Exact source: a direct .torrent download beats peer
            // exchange. Cap sources: each is a bounded download, but
            // an unbounded xs= list still stacks those bounds.
            for (xs in parsed.exactSources.take(3)) {
                if (gen != entry.generation || entryById(entry.id) == null) return
                updateUi(entry) { it.copy(message = "Downloading .torrent from its exact source…") }
                val bytes = downloadTorrentFile(xs) ?: continue
                val ti = runCatching { TorrentInfo(bytes) }.getOrNull() ?: continue
                if (!runCatching { ti.isValid() }.getOrDefault(false)) continue
                // The downloaded file must be the torrent the magnet names.
                val want = parsed.infoHashV1Hex
                if (want != null) {
                    val got = infoHashHex(ti)
                    if (got != null && got != want) continue
                }
                if (gen != entry.generation || entryById(entry.id) == null) return
                entry.webSeeds = (entry.webSeeds + parseUrlList(bytes)).distinct()
                entry.privateTorrent = isPrivateTorrent(bytes)
                saveTorrentBytes(entry, bytes) // faster, metadata-free restore
                loadInfo(entry, ti)
                return
            }
            if (gen != entry.generation || entryById(entry.id) == null) return

            // 2) Add the cleaned magnet and poll for metadata, so peers and
            // elapsed time are visible while we wait. Adds are serialised
            // and the new handle is found by diffing the handle list, so
            // concurrent downloads are never confused with each other.
            updateUi(entry) { it.copy(message = "Looking for the file…") }
            val th = synchronized(magnetAddLock) {
                // Identify the new handle by INFO-HASH, never by object
                // identity: jlibtorrent returns fresh Java wrappers on
                // every getTorrentHandles() call, so identity diffing
                // matched the first active torrent — the second magnet
                // then mirrored the first download and never started.
                val beforeHashes = runCatching { sm.getTorrentHandles().toList() }
                    .getOrDefault(emptyList<TorrentHandle>())
                    .mapNotNull { handleHash(it) }.toSet()
                // PAUSED + UPLOAD_MODE: no piece is ever requested before
                // loadInfo()'s completed-check. We resume below only so
                // metadata exchange can run; upload mode still blocks
                // downloading until startDownload applies priorities /
                // the resume file and clears it.
                sm.download(parsed.normalized, saveDir,
                    TorrentFlags.SEQUENTIAL_DOWNLOAD
                        .or_(TorrentFlags.PAUSED)
                        .or_(TorrentFlags.UPLOAD_MODE))
                var found: TorrentHandle? = null
                var tries = 0
                while (found == null && tries++ < 50) {
                    found = parsed.infoHashV1Hex?.let { hex ->
                        runCatching { sm.find(Sha1Hash(hex)) }.getOrNull()
                    } ?: runCatching { sm.getTorrentHandles().toList() }.getOrNull()
                        ?.firstOrNull { h ->
                            val hh = handleHash(h)
                            hh != null && hh !in beforeHashes &&
                                synchronized(lock) {
                                    entries.none { it !== entry && it.handle != null &&
                                        handleHash(it.handle!!) == hh }
                                }
                        }
                    if (found == null) Thread.sleep(200)
                }
                found
            }
            if (th == null) throw IllegalStateException("no handle for magnet")
            if (gen != entry.generation || entryById(entry.id) == null) {
                runCatching { sm.remove(th) }
                return
            }
            entry.handle = th
            // Manual control: auto-manage must not unpause / leave
            // upload mode before the completed-check in loadInfo().
            runCatching { th.unsetFlags(TorrentFlags.AUTO_MANAGED) }
            if (entry.ui.files.isNotEmpty())
                runCatching { th.prioritizeFiles(prioritiesFor(entry)) }
            runCatching { th.resume() } // metadata only (upload mode)
            applyWebSeeds(entry, th)
            kickDiscovery(entry, th) // don't wait for first announce timers
            val startedAt = System.currentTimeMillis()
            var peers = 0
            var seeds = 0
            var peersKnown = 0
            var connecting = 0
            while (gen == entry.generation && entryById(entry.id) != null) {
                if (!Offline.hasNetwork(appContext)) {
                    entry.handle = null
                    runCatching { sm.remove(th) }
                    entry.offlineWaiting = true
                    updateUi(entry) {
                        it.copy(
                            state = TorrentEntryState.Error,
                            canRetry = true,
                            message = Offline.waitingMsg(appContext) +
                                " It will retry by itself when you reconnect."
                        )
                    }
                    persist()
                    updateService()
                    return
                }
                val elapsedSec = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
                // Re-kick discovery every 10s while metadata/peers are
                // missing (first 2 min = the whole fetch window now).
                if (System.currentTimeMillis() - entry.lastKickMs >= 10_000) {
                    kickDiscovery(entry, th)
                }
                val status = runCatching { th.status() }.getOrNull()
                if (status != null) {
                    peers = runCatching { status.numPeers() }.getOrDefault(peers)
                    seeds = runCatching { status.numSeeds() }.getOrDefault(seeds)
                    peersKnown = runCatching {
                        status.listPeers() + status.listSeeds()
                    }.getOrDefault(peersKnown)
                    connecting = runCatching { status.connectCandidates() }
                        .getOrDefault(connecting)
                    val hasMeta = runCatching { status.hasMetadata() }.getOrDefault(false)
                    if (hasMeta) {
                        val ti = runCatching { th.torrentFile() }.getOrNull()
                        if (ti != null && runCatching { ti.isValid() }.getOrDefault(false)) {
                            if (gen != entry.generation) return
                            loadInfo(entry, ti)
                            return
                        }
                    }
                }
                if (elapsedSec >= METADATA_TIMEOUT_SEC) {
                    // Give up cleanly: remove the half-added torrent so a
                    // retry starts fresh instead of reusing a stuck handle.
                    entry.handle = null
                    runCatching { sm.remove(th) }
                    updateUi(entry) {
                        it.copy(
                            state = TorrentEntryState.Error,
                            peers = peers,
                            fetchElapsedSec = elapsedSec,
                            canRetry = true,
                            message = "Couldn't find this file right now " +
                                "(no peers answered). Check your connection, " +
                                "then tap Try again — it often works on a " +
                                "second attempt, or open a .torrent file instead."
                        )
                    }
                    persist()
                    updateService()
                    return
                }
                val dht = runCatching { sm.dhtNodes() }.getOrDefault(0L)
                val (trkWorking, trkTotal) =
                    if (System.currentTimeMillis() - entry.lastTrackerCheckMs >= 5_000) {
                        entry.lastTrackerCheckMs = System.currentTimeMillis()
                        trackerStats(th)
                    } else entry.ui.trackersWorking to entry.ui.trackersTotal
                updateUi(entry) {
                    it.copy(
                        peers = peers,
                        seeds = seeds,
                        peersKnown = peersKnown,
                        connecting = connecting,
                        trackersWorking = trkWorking,
                        trackersTotal = trkTotal,
                        webSeedCount = entry.webSeeds.size,
                        fetchElapsedSec = elapsedSec,
                        dhtNodes = dht,
                        message = when {
                            peers > 0 -> "Found it — getting the file info…"
                            elapsedSec >= 10 -> "Still looking…"
                            else -> "Looking for the file…"
                        }
                    )
                }
                Thread.sleep(500)
            }
        } catch (e: Exception) {
            if (gen == entry.generation && entryById(entry.id) != null) {
                updateUi(entry) {
                    it.copy(
                        state = TorrentEntryState.Error,
                        canRetry = true,
                        message = "Couldn't read that magnet link. " +
                            "Check the link and your connection, then try again."
                    )
                }
                persist()
                updateService()
            }
        }
    }

    /** Open-a-.torrent entry point (bytes read by the picker / intent). */
    fun addTorrentBytes(bytes: ByteArray) {
        ensureRestored()
        thread(name = "torrent-file") {
            val ti = runCatching { TorrentInfo(bytes) }.getOrNull()
            if (ti == null || !runCatching { ti.isValid() }.getOrDefault(false)) {
                showNotice("That file isn't a valid .torrent file.")
                return@thread
            }
            val hash = infoHashHex(ti)
            val entry = TorrentEntry(hash ?: UUID.randomUUID().toString())
            entry.infoHash = hash
            entry.webSeeds = parseUrlList(bytes)
            entry.privateTorrent = isPrivateTorrent(bytes)
            entry.ui = TorrentItemUi(
                id = entry.id,
                title = runCatching { ti.name() }.getOrNull() ?: "",
                state = TorrentEntryState.Fetching,
                message = "Reading torrent file…"
            )
            val existing = synchronized(lock) {
                val found = entries.firstOrNull { hash != null && it.infoHash == hash }
                if (found == null) entries.add(entry)
                found
            }
            if (existing != null) {
                showNotice("Already in your downloads.")
                when (existing.ui.state) {
                    TorrentEntryState.Paused -> resume(existing.id)
                    TorrentEntryState.Error -> retry(existing.id)
                    else -> Unit
                }
                return@thread
            }
            showNotice(null)
            publish()
            saveTorrentBytes(entry, bytes)
            persist()
            updateService()
            loadInfo(entry, ti)
        }
    }

    /** Open a .torrent behind a content/file Uri (intent or picker). */
    fun addTorrentUri(uri: Uri) {
        ensureRestored()
        thread(name = "torrent-read-uri") {
            val bytes = runCatching {
                appContext.contentResolver.openInputStream(uri)?.use { ins ->
                    // Cap: a mislabeled video shared as .torrent must
                    // not OOM the app (real .torrent files are KBs).
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = ins.read(buf); if (n < 0) break
                        if (out.size() + n > 10 * 1024 * 1024)
                            throw Exception("That file is too large to be a .torrent")
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                }
            }.getOrNull()
            if (bytes != null && bytes.isNotEmpty()) {
                addTorrentBytes(bytes)
            } else {
                showNotice("Couldn't open that .torrent file.")
            }
        }
    }

    private fun loadTorrentBytes(entry: TorrentEntry, bytes: ByteArray) {
        val ti = runCatching { TorrentInfo(bytes) }.getOrNull()
        if (ti == null || !runCatching { ti.isValid() }.getOrDefault(false)) {
            // Saved bytes are bad; fall back to the magnet if we have one.
            val magnet = entry.magnet
            if (magnet != null) fetchMagnet(entry, magnet)
            else updateUi(entry) {
                it.copy(
                    state = TorrentEntryState.Error, canRetry = false,
                    message = "Saved torrent data is damaged. Delete it and add it again."
                )
            }
            return
        }
        entry.webSeeds = (entry.webSeeds + parseUrlList(bytes)).distinct()
        entry.privateTorrent = isPrivateTorrent(bytes)
        loadInfo(entry, ti)
    }

    private fun infoHashHex(ti: TorrentInfo): String? {
        val hex = runCatching { ti.infoHashV1().toString() }.getOrDefault("")
            .lowercase(Locale.US).filter { it in "0123456789abcdef" }
        return hex.takeIf { it.length == 40 }
    }

    /** Metadata is known: build the file list and start downloading. */
    private fun loadInfo(entry: TorrentEntry, ti: TorrentInfo) {
        if (entry.exported && !entry.verifyFailed)
            entry.wasCompleted = true // verified: never re-download
        entry.info = ti
        infoHashHex(ti)?.let { entry.infoHash = it }
        val fs = ti.files()
        var offset = 0L
        val fileEntries = (0 until fs.numFiles()).map { i ->
            val rawName = fs.fileName(i) ?: "file-$i"
            val size = fs.fileSize(i)
            TorrentFileEntry(
                index = i,
                name = rawName.substringAfterLast('/'),
                sizeBytes = size,
                offsetInTorrent = offset,
                isVideo = rawName.substringAfterLast('.', "").lowercase(Locale.US) in VIDEO_EXT
            ).also { offset += size }
        }
        // NOTE: cumulative offsets assume the classic v1 layout. Pure v2
        // torrents insert pad files, which would shift piece mapping; the
        // file list still shows and downloads, but streaming ranges could
        // misalign. Hybrid/v1 (the overwhelming majority) is exact.
        val pick = fileEntries.filter { it.isVideo }.maxByOrNull { it.sizeBytes }
            ?: fileEntries.maxByOrNull { it.sizeBytes }
        // Keep the user's/restored file selection; default to the main video
        // only, so a big pack doesn't download everything unasked.
        val wanted = entry.ui.wantedIndices
            .filter { idx -> fileEntries.any { it.index == idx } }.toSet()
            .ifEmpty { pick?.let { setOf(it.index) } ?: emptySet() }
        val selected = entry.ui.selectedIndex
            .takeIf { idx -> fileEntries.any { it.index == idx } }
            ?: pick?.index ?: -1
        updateUi(entry) {
            it.copy(
                title = ti.name() ?: it.title.ifBlank { "Torrent" },
                files = fileEntries,
                wantedIndices = wanted,
                selectedIndex = selected,
                totalWantedBytes = fileEntries.filter { f -> f.index in wanted }
                    .sumOf { f -> f.sizeBytes },
                webSeedCount = entry.webSeeds.size,
                message = if (fileEntries.any { f -> f.isVideo }) null
                else "No video file found in this torrent."
            )
        }
        persist()
        // Legacy migration: a previous build could overwrite
        // completed=false while re-checking after an update, then
        // re-download a finished film. Full size + real allocated
        // blocks (not a sparse partial) or an exact-size public copy
        // makes it a completion CANDIDATE only — it still has to
        // probe as a playable file before anyone calls it complete.
        val legacyCandidate = !entry.wasCompleted && wanted.isNotEmpty() &&
            fileEntries.filter { it.index in wanted }.all { f ->
                val onDisk = fileOnDisk(entry, f)
                (onDisk != null && onDisk.length() == f.sizeBytes &&
                    allocatedBytes(onDisk) >= f.sizeBytes * 98 / 100) ||
                    publicCopyExists(f)
            }
        var verifiedHere = false
        if (legacyCandidate) {
            if (verifyWantedFiles(entry).ok) {
                verifiedHere = true
                entry.wasCompleted = true
                entry.completedHandled = true
                entry.verifyFailed = false
                if (fileEntries.filter { it.index in wanted }
                        .all { publicCopyExists(it) }) entry.exported = true
            } else {
                // Looks finished but does not probe playable: repair
                // it (piece recheck) instead of trusting the size.
                entry.needsRecheck = true
            }
        }
        if (entry.wasCompleted) {
            // Persisted/exported claim: verify before trusting it
            // (once — the legacy check above already probed it).
            val verdict = if (verifiedHere)
                DownloadVerification.Verdict(
                    DownloadVerification.Outcome.OK)
            else verifyWantedFiles(entry)
            if (!verdict.ok) {
                entry.handle?.let { th ->
                    runCatching { th.pause() }
                    runCatching { session?.remove(th) }
                    entry.handle = null
                }
                failVerification(entry, verdict)
                return
            }
            entry.completedHandled = true
            entry.verifyFailed = false
            entry.handle?.let { th ->
                runCatching { th.pause() }
                runCatching { session?.remove(th) }
                entry.handle = null
            }
            updateUi(entry) { it.copy(
                state = TorrentEntryState.Completed, progress = 1f,
                downloadedBytes = it.totalWantedBytes,
                downloadRate = 0, etaSec = 0,
                message = completedMessage(entry)) }
            persist()
            if (!entry.exported) exportCompleted(entry)
            updateService()
            return
        }
        // Storage precheck: fail plainly now (with the exact
        // shortfall) instead of libtorrent pausing mid-download
        // on ENOSPC behind a frozen 0 B/s card. Export later
        // needs a second copy, so warn via the same check there.
        val wantedTotal = fileEntries.filter { it.index in wanted }
            .sumOf { it.sizeBytes }
        val allocated = fileEntries.filter { it.index in wanted }
            .sumOf { f -> fileOnDisk(entry, f)?.let {
                minOf(allocatedBytes(it), f.sizeBytes) } ?: 0L }
        val needed = torrentSpaceNeeded(wantedTotal, allocated,
            exportCopy = false)
        if (!storageFits(saveDir.usableSpace, needed)) {
            entry.restorePaused = true
            updateUi(entry) {
                it.copy(
                    state = TorrentEntryState.Error, canRetry = true,
                    message = "Not enough storage: this download " +
                        "needs about ${fmtBytes(needed)} more free " +
                        "space. Free some space, then tap Try again."
                )
            }
            persist()
            updateService()
            return
        }
        startDownload(entry)
    }

    /** Real allocated bytes (sparse partial files report far less). */
    private fun allocatedBytes(f: File): Long = runCatching {
        android.system.Os.stat(f.absolutePath).st_blocks * 512L
    }.getOrDefault(f.length())

    /** Public SeB Player copy of [name] as (Uri, size), largest first
     *  choice; null when none. The Uri lets verification probe the
     *  actual public file instead of trusting its existence/size. */
    private fun publicCopyByName(name: String): Pair<Uri, Long>? {
        if (name.isBlank() || Build.VERSION.SDK_INT < 29) return null
        val resolver = appContext.contentResolver
        var best: Pair<Uri, Long>? = null
        for (collection in listOf(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Downloads.EXTERNAL_CONTENT_URI)) {
            runCatching {
                resolver.query(collection,
                    arrayOf(MediaStore.MediaColumns._ID,
                        MediaStore.MediaColumns.SIZE,
                        MediaStore.MediaColumns.RELATIVE_PATH),
                    "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
                    arrayOf(name), null)?.use { c ->
                    while (c.moveToNext()) {
                        if ((c.getString(2) ?: "").contains("SeB Player")) {
                            val size = c.getLong(1)
                            if (best == null || size > best!!.second) {
                                best = android.content.ContentUris
                                    .withAppendedId(collection, c.getLong(0)) to size
                            }
                        }
                    }
                }
            }
        }
        return best
    }

    private fun publicCopySizeByName(name: String): Long =
        publicCopyByName(name)?.second ?: 0L

    /** Public copy of a torrent file: exact-size match preferred,
     *  otherwise the largest same-name copy (so verification can
     *  report the size mismatch instead of "missing"). */
    private fun publicCopyUri(file: TorrentFileEntry): Pair<Uri, Long>? {
        val found = publicCopyByName(file.name) ?: return null
        return found
    }

    /** Exact-size public copy already in Download/Movies SeB Player.
     *  Existence/size alone never proves completion — callers must
     *  also pass [verifyWantedFiles]. */
    private fun publicCopyExists(file: TorrentFileEntry): Boolean =
        publicCopyUri(file)?.second == file.sizeBytes

    private fun prioritiesFor(entry: TorrentEntry): Array<Priority> {
        val wanted = effectiveWantedIndices(
            entry.ui.files, entry.ui.wantedIndices)
        return Array(entry.ui.files.size) { i ->
            if (i in wanted) Priority.NORMAL else Priority.IGNORE
        }
    }

    /** Repair: make libtorrent re-hash the pieces on disk instead of
     *  trusting resume data that claimed a corrupt file complete.
     *  Bad/missing pieces are then re-downloaded; good ones kept. */
    private fun maybeForceRecheck(entry: TorrentEntry, th: TorrentHandle) {
        if (!entry.needsRecheck) return
        entry.needsRecheck = false
        entry.verifyFailed = false
        entry.completedHandled = false
        runCatching { th.forceRecheck() }
    }

    private fun startDownload(entry: TorrentEntry) {
        if ((entry.wasCompleted || entry.exported) && !entry.verifyFailed)
            return // verified complete: never re-download
        val ti = entry.info ?: return
        thread(name = "torrent-start") {
            try {
                val sm = ensureSession()
                val priorities = prioritiesFor(entry)
                var existing = entry.handle ?: sm.find(ti)
                val resume = resumeFile(entry)
                    .takeIf { it.isFile && it.length() > 0 }
                if (existing != null && resume != null) {
                    // Magnet path added the handle without resume data
                    // (the magnet overload has no resume parameter).
                    // Re-add paused with resume file + priorities so
                    // verified pieces are never re-downloaded; resumed
                    // below, after the completed-check in loadInfo().
                    runCatching { sm.remove(existing) }
                    entry.handle = null
                    existing = null
                    // Wait for the removal to land so find() below
                    // can't hand back the dying handle.
                    var waitTries = 0
                    while (sm.find(ti) != null && waitTries++ < 25)
                        Thread.sleep(200)
                }
                if (existing == null) {
                    injectPublicTrackers(entry, ti)
                    // Paused + sequential; resumed below once the handle
                    // exists (priorities/resume already applied here).
                    sm.download(ti, saveDir, resume, priorities, null,
                        TorrentFlags.SEQUENTIAL_DOWNLOAD.or_(TorrentFlags.PAUSED))
                } else {
                    existing.prioritizeFiles(priorities)
                }
                // download() is async; wait briefly for the handle to appear.
                var th = existing ?: sm.find(ti)
                var tries = 0
                while (th == null && tries++ < 50) { Thread.sleep(200); th = sm.find(ti) }
                if (th == null) {
                    updateUi(entry) {
                        it.copy(
                            state = TorrentEntryState.Error, canRetry = true,
                            message = "Couldn't start the download."
                        )
                    }
                    persist()
                    updateService()
                    return@thread
                }
                if (entryById(entry.id) == null) { // deleted while starting
                    runCatching { sm.remove(th) }
                    return@thread
                }
                entry.handle = th
                val startPaused = entry.restorePaused
                entry.restorePaused = false
                runCatching { th.unsetFlags(TorrentFlags.AUTO_MANAGED) }
                runCatching { th.prioritizeFiles(prioritiesFor(entry)) }
                // Completed-check already passed in loadInfo(): now it
                // is safe to allow piece requests again.
                runCatching { th.unsetFlags(TorrentFlags.UPLOAD_MODE) }
                maybeForceRecheck(entry, th)
                if (startPaused) runCatching { th.pause() }
                else runCatching { th.resume() } // torrents can be added paused
                applyWebSeeds(entry, th)
                entry.downloadStartedAtMs = System.currentTimeMillis()
                if (!startPaused) kickDiscovery(entry, th)
                entry.ui.files.firstOrNull { it.index == entry.ui.selectedIndex }
                    ?.let { prioritiseHeadAndTail(entry, it) }
                updateUi(entry) {
                    it.copy(
                        state = if (startPaused) TorrentEntryState.Paused
                        else TorrentEntryState.Downloading,
                        canRetry = false,
                        message = if (startPaused) "Paused." else it.message
                    )
                }
                persist()
                startPolling()
                updateService()
            } catch (e: Exception) {
                updateUi(entry) {
                    it.copy(
                        state = TorrentEntryState.Error, canRetry = true,
                        message = "Couldn't start the download."
                    )
                }
                persist()
                updateService()
            }
        }
    }

    // ------------------------------------------------------------ controls -

    fun pause(id: String) {
        val entry = entryById(id) ?: return
        if (entry.ui.state != TorrentEntryState.Downloading &&
            entry.ui.state != TorrentEntryState.Fetching) return
        entry.restorePaused = true
        requestResumeSave(entry)
        if (entry.info != null) {
            runCatching { entry.handle?.pause() }
        } else {
            // Still fetching metadata: abandon the fetch (a paused torrent
            // may never receive metadata) and drop the half-added handle.
            // Resume re-runs the fetch from the persisted source.
            entry.generation++
            val th = entry.handle
            entry.handle = null
            if (th != null) thread(name = "torrent-pause-fetch") {
                runCatching { session?.remove(th) }
            }
        }
        updateUi(entry) {
            it.copy(state = TorrentEntryState.Paused, downloadRate = 0, etaSec = -1,
                message = "Paused.")
        }
        persist()
        updateService()
    }

    fun resume(id: String) {
        val entry = entryById(id) ?: return
        when (entry.ui.state) {
            TorrentEntryState.Error -> retry(id)
            TorrentEntryState.Completed -> {
                if (seedingEnabled) {
                    runCatching { entry.handle?.resume() }
                    updateService()
                }
            }
            TorrentEntryState.Paused -> {
                entry.restorePaused = false
                if (entry.handle != null && entry.info != null) {
                    runCatching { entry.handle?.unsetFlags(TorrentFlags.UPLOAD_MODE) }
                    entry.handle?.let { maybeForceRecheck(entry, it) }
                    runCatching { entry.handle?.resume() }
                    entry.handle?.let { th ->
                        applyWebSeeds(entry, th)
                        entry.downloadStartedAtMs = System.currentTimeMillis()
                        kickDiscovery(entry, th)
                    }
                    updateUi(entry) {
                        it.copy(state = TorrentEntryState.Downloading, message = null)
                    }
                    startPolling()
                } else if (entry.info != null) {
                    startDownload(entry)
                } else {
                    thread(name = "torrent-resume") { startEntrySource(entry) }
                }
                persist()
                updateService()
            }
            else -> Unit
        }
    }

    /** Retry one entry after a metadata timeout / error. */
    fun retry(id: String) {
        val entry = entryById(id) ?: return
        if ((entry.wasCompleted || entry.exported) && !entry.verifyFailed)
            return
        // Repair path: recheck pieces against the file on disk
        // instead of trusting resume data that claimed completion.
        if (entry.verifyFailed) entry.needsRecheck = true
        entry.offlineWaiting = false
        entry.restorePaused = false
        entry.completedHandled = false
        updateUi(entry) {
            it.copy(
                state = TorrentEntryState.Fetching, canRetry = false,
                fetchElapsedSec = 0, message = "Trying again…"
            )
        }
        updateService()
        thread(name = "torrent-retry") { startEntrySource(entry) }
    }

    /**
     * Remove one entry from the list. [deleteFiles] also deletes its
     * downloaded data (app-private copy; a public Downloads copy already
     * exported is left alone — delete that from Files/Library).
     */
    fun delete(id: String, deleteFiles: Boolean) {
        val entry = entryById(id) ?: return
        entry.generation++ // abandon any in-flight metadata fetch
        synchronized(lock) { entries.remove(entry) }
        if (streamEntryId == id) {
            streamEntryId = null
            server?.stop(); server = null
        }
        publish()
        persist()
        thread(name = "torrent-delete") {
            val th = entry.handle
            entry.handle = null
            if (!deleteFiles && th != null) {
                // Keep resume data so re-adding resumes where it left off.
                runCatching { th.saveResumeData() }
                Thread.sleep(400) // let the alert write the file
            }
            if (th != null) {
                runCatching {
                    if (deleteFiles) session?.remove(th, SessionHandle.DELETE_FILES)
                    else session?.remove(th)
                }
            } else if (deleteFiles) {
                // No handle (still fetching / error): remove matching files.
                entry.ui.files.forEach { f -> fileOnDisk(entry, f)?.delete() }
            }
            // Keep the .torrent bytes when keeping files: deleting
            // them orphaned the partial data (no metadata left to
            // resume a .torrent-only entry on re-add).
            if (deleteFiles) entry.torrentFile?.let {
                runCatching { File(metaDir, it).delete() } }
            if (deleteFiles) {
                // Deleting files must also delete resume data (both the
                // info-hash and id spellings), or a re-add would think
                // deleted pieces are still present.
                listOf(resumeFileFor(entry.infoHash, entry.id),
                    resumeFileFor(null, entry.id),
                    resumeFileFor(entry.infoHash, null)).distinct()
                    .forEach { f ->
                        runCatching { f.delete() }
                        runCatching { File(f.absolutePath + ".tmp").delete() }
                    }
            }
            updateService()
        }
        updateService()
    }

    /** Choose which file Play streams; also marks it wanted for download. */
    fun selectFile(id: String, fileIndex: Int) {
        val entry = entryById(id) ?: return
        val wanted = entry.ui.wantedIndices + fileIndex
        val changed = wanted != entry.ui.wantedIndices
        if (changed && entry.ui.state == TorrentEntryState.Completed) {
            entry.completedHandled = false
            entry.wasCompleted = false
            entry.verifyFailed = false
            entry.codecWarning = null
            entry.exported = false // new file not exported yet
        }
        updateUi(entry) {
            it.copy(
                selectedIndex = fileIndex,
                wantedIndices = wanted,
                totalWantedBytes = it.files.filter { f -> f.index in wanted }
                    .sumOf { f -> f.sizeBytes },
                state = if (changed && it.state == TorrentEntryState.Completed)
                    TorrentEntryState.Downloading else it.state
            )
        }
        if (changed) applyWanted(entry)
        entry.ui.files.firstOrNull { it.index == fileIndex }
            ?.let { prioritiseHeadAndTail(entry, it) }
        persist()
        updateService()
    }

    /** Toggle whether one file downloads (libtorrent file priorities). */
    fun setFileWanted(id: String, fileIndex: Int, wanted: Boolean) {
        val entry = entryById(id) ?: return
        val newWanted = if (wanted) entry.ui.wantedIndices + fileIndex
        else entry.ui.wantedIndices - fileIndex
        if (newWanted.isEmpty()) {
            showNotice("At least one file must stay selected.")
            return
        }
        if (newWanted == entry.ui.wantedIndices) return
        updateUi(entry) {
            it.copy(
                wantedIndices = newWanted,
                totalWantedBytes = it.files.filter { f -> f.index in newWanted }
                    .sumOf { f -> f.sizeBytes },
                // Selecting a new file after completion re-opens the entry.
                state = if (it.state == TorrentEntryState.Completed && wanted)
                    TorrentEntryState.Downloading else it.state,
                message = if (it.state == TorrentEntryState.Completed && wanted)
                    null else it.message
            )
        }
        if (wanted && entry.completedHandled) {
            entry.completedHandled = false
            entry.wasCompleted = false
            entry.verifyFailed = false
            entry.codecWarning = null
            entry.exported = false // new file not exported yet
        }
        applyWanted(entry)
        persist()
        updateService()
    }

    private fun applyWanted(entry: TorrentEntry) {
        val th = entry.handle
        if (th != null && entry.info != null) {
            thread(name = "torrent-priorities") {
                runCatching { th.prioritizeFiles(prioritiesFor(entry)) }
                if (entry.ui.state != TorrentEntryState.Paused) {
                    runCatching { th.unsetFlags(TorrentFlags.UPLOAD_MODE) }
                    runCatching { th.resume() }
                    startPolling()
                }
            }
        } else if (entry.info != null) {
            startDownload(entry)
        } else if (entry.ui.state != TorrentEntryState.Paused) {
            // Completed restored entry with no metadata loaded yet:
            // selecting a new file must actually start the source
            // (magnet/.torrent fetch -> loadInfo -> startDownload),
            // not sit in Downloading with only the FGS running.
            updateService()
            thread(name = "torrent-select-source") { startEntrySource(entry) }
        }
    }

    /** Notification actions: pause/resume every live download. */
    fun pauseAll() {
        synchronized(lock) { entries.toList() }
            .filter { it.ui.state == TorrentEntryState.Downloading ||
                it.ui.state == TorrentEntryState.Fetching }
            .forEach { pause(it.id) }
    }
    fun resumeAll() {
        synchronized(lock) { entries.toList() }
            .filter { it.ui.state == TorrentEntryState.Paused }
            .forEach { resume(it.id) }
    }

    /** Seeding on/off (persisted). Off pauses completed torrents at once. */
    fun updateSeeding(enabled: Boolean) {
        if (Looper.myLooper() == Looper.getMainLooper()) seedingEnabled = enabled
        else main.post { seedingEnabled = enabled }
        prefs.edit().putBoolean(KEY_SEEDING, enabled).apply()
        thread(name = "torrent-seeding") {
            runCatching { session?.maxActiveSeeds(if (enabled) 10 else 0) }
            synchronized(lock) { entries.toList() }.forEach { e ->
                if (e.ui.state == TorrentEntryState.Completed) {
                    if (enabled) runCatching { e.handle?.resume() }
                    else runCatching { e.handle?.pause() }
                    updateUi(e) {
                        it.copy(
                            uploadRate = if (enabled) it.uploadRate else 0,
                            message = completedMessage(e)
                        )
                    }
                }
            }
            if (enabled) startPolling()
            updateService()
        }
    }

    /**
     * Upload/download caps in KB/s (0 = unlimited). Persisted and
     * pushed into the live session at once: uploadRateLimit(0)
     * means unlimited in libtorrent, which is exactly why this
     * cannot be used as an off switch - seeding stays its own
     * toggle (see [updateSeeding]).
     */
    fun updateRateLimits(uploadKb: Int, downloadKb: Int) {
        val up = uploadKb.coerceIn(0, 100_000)
        val down = downloadKb.coerceIn(0, 100_000)
        if (Looper.myLooper() == Looper.getMainLooper()) {
            uploadLimitKb = up; downloadLimitKb = down
        } else main.post { uploadLimitKb = up; downloadLimitKb = down }
        prefs.edit().putInt(KEY_UPLOAD_KB, up)
            .putInt(KEY_DOWN_KB, down).apply()
        thread(name = "torrent-rate") {
            runCatching { session?.uploadRateLimit(up) }
            runCatching { session?.downloadRateLimit(down) }
        }
    }

    private fun completedMessage(entry: TorrentEntry): String {
        // Prefer the probed-file codec verdict (verifyWantedFiles);
        // the name-based assessment is only a pre-verification hint.
        val warning = entry.codecWarning ?: run {
            val selected = entry.ui.files.firstOrNull {
                it.index == entry.ui.selectedIndex }
                ?: entry.ui.files.firstOrNull()
            val a = selected?.let { CodecCompat.assessName(it.name) }
                ?: CodecCompat.assessName(entry.ui.title)
            if (a.risky) a.warning else null
        }
        return DownloadVerification.completedStatus(
            completedMessageBase(entry),
            codecRisky = warning != null,
            codecWarning = warning ?: "")
    }

    private fun completedMessageBase(entry: TorrentEntry): String = when {
        entry.exporting ->
            "Download complete — saving to Download/SeB Player…"
        entry.exported && seedingEnabled ->
            "Download complete. Saved to Download/SeB Player — it's in " +
                "your library. Seeding is on."
        entry.exported ->
            "Download complete. Saved to Download/SeB Player — it's in " +
                "your library."
        seedingEnabled ->
            "Download complete — saving to Download/SeB Player so it " +
                "appears in your library. Seeding is on."
        else ->
            "Download complete — saving to Download/SeB Player so it " +
                "appears in your library."
    }

    // ------------------------------------------- back-compat single-entry -

    fun retryLast() { items.lastOrNull { it.canRetry }?.let { retry(it.id) } }
    fun cancel() { items.firstOrNull()?.let { delete(it.id, deleteFiles = false) } }
    fun pause() { (entryById(streamEntryId) ?: synchronized(lock) { entries.firstOrNull() })
        ?.let { pause(it.id) } }
    fun resume() { (entryById(streamEntryId) ?: synchronized(lock) { entries.firstOrNull() })
        ?.let { resume(it.id) } }
    fun delete() { (entryById(streamEntryId) ?: synchronized(lock) { entries.firstOrNull() })
        ?.let { delete(it.id, deleteFiles = true) } }
    fun selectFile(fileIndex: Int) {
        (entryById(streamEntryId) ?: synchronized(lock) { entries.firstOrNull() })
            ?.let { selectFile(it.id, fileIndex) }
    }

    // ------------------------------------------------------------ streaming -

    /**
     * Point the localhost stream server at [id]'s selected file and return
     * its URL for the player. Also makes sure that file is downloading.
     */
    fun streamUrlFor(id: String): String? {
        val entry = entryById(id) ?: return null
        val selected = entry.ui.files.firstOrNull { it.index == entry.ui.selectedIndex }
            ?: return null
        if (selected.index !in entry.ui.wantedIndices) selectFile(id, selected.index)
        if (entry.ui.state == TorrentEntryState.Paused) resume(id)
        streamEntryId = id
        if (server == null) server = LocalStreamServer(this).also { it.start() }
        prioritiseHeadAndTail(entry, selected)
        prioritiseWindow(0)
        return server?.url
    }

    private fun streamEntry(): TorrentEntry? = entryById(streamEntryId)

    // MP4/MKV players need the head (headers) and often the tail (moov index)
    // before they can start, so deadline those pieces first.
    private fun prioritiseHeadAndTail(entry: TorrentEntry, file: TorrentFileEntry) {
        val ti = entry.info ?: return
        val th = entry.handle ?: return
        val pieceLen = ti.pieceLength().toLong().coerceAtLeast(1)
        val first = (file.offsetInTorrent / pieceLen).toInt()
        val last = ((file.offsetInTorrent + file.sizeBytes - 1) / pieceLen).toInt()
        runCatching {
            for (p in first..minOf(first + 3, last)) th.setPieceDeadline(p, (p - first) * 500)
            for (p in maxOf(last - 1, first)..last) th.setPieceDeadline(p, 0)
        }
    }

    /**
     * Sliding deadline window around a byte position in the streaming file.
     * Called by the HTTP server on every range request (i.e. on seek too),
     * so the swarm chases the playhead instead of the file start.
     */
    fun prioritiseWindow(fileBytePos: Long) {
        val entry = streamEntry() ?: return
        val ti = entry.info ?: return
        val th = entry.handle ?: return
        val file = entry.ui.files.firstOrNull { it.index == entry.ui.selectedIndex } ?: return
        val pieceLen = ti.pieceLength().toLong().coerceAtLeast(1)
        val startPiece = ((file.offsetInTorrent + fileBytePos) / pieceLen).toInt()
        val lastPiece = ((file.offsetInTorrent + file.sizeBytes - 1) / pieceLen).toInt()
        runCatching {
            // ~16 pieces ahead, deadlines staggered so nearer pieces win.
            for (i in 0 until 16) {
                val p = startPiece + i
                if (p > lastPiece) break
                th.setPieceDeadline(p, i * 1000)
            }
        }
    }

    /** True once the piece covering [fileBytePos] is downloaded & verified. */
    fun havePieceAt(fileBytePos: Long): Boolean {
        val entry = streamEntry() ?: return false
        if (entry.ui.state == TorrentEntryState.Completed) return true
        val ti = entry.info ?: return false
        val th = entry.handle ?: return false
        val file = entry.ui.files.firstOrNull { it.index == entry.ui.selectedIndex }
            ?: return false
        val pieceLen = ti.pieceLength().toLong().coerceAtLeast(1)
        val piece = ((file.offsetInTorrent + fileBytePos) / pieceLen).toInt()
        return runCatching { th.havePiece(piece) }.getOrDefault(false)
    }

    fun selectedEntry(): TorrentFileEntry? {
        val entry = streamEntry() ?: return null
        return entry.ui.files.firstOrNull { it.index == entry.ui.selectedIndex }
    }

    /** Locate a torrent file on disk (libtorrent creates it under
     *  saveDir). Same-name files from different torrents must not
     *  be confused: prefer the copy inside this torrent's own
     *  folder, then an exact-size match. */
    private fun fileOnDisk(entry: TorrentEntry?,
                           file: TorrentFileEntry): File? {
        val matches = saveDir.walkTopDown()
            .filter { it.isFile && it.name == file.name }.toList()
        if (matches.isEmpty()) return null
        val title = entry?.ui?.title?.takeIf { it.isNotBlank() }
        val inOwnFolder = if (title == null) emptyList()
            else matches.filter { it.parentFile?.name == title }
        val pool = inOwnFolder.ifEmpty { matches }
        return pool.firstOrNull { it.length() == file.sizeBytes }
            ?: pool.maxByOrNull { it.length() }
    }

    fun selectedFileOnDisk(): File? =
        selectedEntry()?.let { fileOnDisk(streamEntry(), it) }

    // -------------------------------------------------------------- polling -

    private fun startPolling() {
        synchronized(lock) {
            if (polling) return
            polling = true
        }
        thread(name = "torrent-poll") {
            try {
                while (true) {
                    val snapshot = synchronized(lock) { entries.toList() }
                    // Paused alone is not live work: including it
                    // kept this 1s poll thread (and its service
                    // force-starts) running forever behind a paused
                    // download. Resume/startDownload re-start polling.
                    val anyLive = snapshot.any {
                        it.handle != null && it.info != null &&
                            (it.ui.state == TorrentEntryState.Downloading ||
                                (it.ui.state == TorrentEntryState.Completed && seedingEnabled))
                    }
                    if (!anyLive && !restoring) break
                    snapshot.forEach { pollEntry(it) }
                    // Keep the foreground service alive even if a start was
                    // missed (e.g. it was killed and START_STICKY lagged).
                    if (++pollTicks % 15 == 0) updateService(forceStart = true)
                    Thread.sleep(1000)
                }
            } finally {
                synchronized(lock) { polling = false }
                updateService()
            }
        }
    }

    private fun pollEntry(entry: TorrentEntry) {
        val th = entry.handle ?: return
        if (entry.info == null) return
        val state = entry.ui.state
        if (state != TorrentEntryState.Downloading &&
            state != TorrentEntryState.Paused &&
            state != TorrentEntryState.Completed) return
        runCatching {
            val s = th.status()
            val done = s.isFinished
            // Payload rate + wanted-only bytes: totalDone counts
            // unwanted/pad pieces too, which inflated progress
            // and broke the ETA on multi-file torrents.
            val rate = runCatching { s.downloadPayloadRate().toLong() }
                .getOrDefault(s.downloadRate().toLong())
            val upRate = runCatching { s.uploadRate().toLong() }.getOrDefault(0L)
            val totalWanted = runCatching { s.totalWanted() }
                .getOrDefault(0L).takeIf { it > 0 }
                ?: entry.ui.totalWantedBytes
            val totalDone = runCatching { s.totalWantedDone() }
                .getOrDefault(s.totalDone())
                .coerceIn(0L, maxOf(totalWanted, 0L))
            val remaining = (totalWanted - totalDone).coerceAtLeast(0)
            // libtorrent pauses the torrent on disk errors and
            // records why in errorCode — never reading it left
            // storage-full downloads "Downloading" at 0 B/s forever.
            val statusError = runCatching {
                val ec = s.errorCode()
                if (ec != null && ec.isError()) ec.message() else null
            }.getOrNull()
            if (!done && statusError != null &&
                entry.ui.state == TorrentEntryState.Downloading) {
                runCatching { th.pause() }
                entry.restorePaused = true
                requestResumeSave(entry)
                updateUi(entry) {
                    it.copy(
                        state = TorrentEntryState.Error,
                        canRetry = true,
                        progress = if (totalWanted > 0)
                            (totalDone.toFloat() / totalWanted)
                                .coerceIn(0f, 0.99f) else it.progress,
                        downloadedBytes = totalDone,
                        totalWantedBytes = totalWanted,
                        downloadRate = 0, uploadRate = 0, etaSec = -1,
                        message = torrentErrorMessage(statusError)
                    )
                }
                persist()
                updateService()
                return
            }
            val eta = when {
                done -> 0L
                rate > 0 && remaining > 0 -> remaining / rate
                else -> -1L
            }
            if (done && !entry.completedHandled) {
                // libtorrent "finished" is not proof of a playable
                // file: verify exact size + probe before marking
                // complete, notifying, or exporting as playable.
                if (!seedingEnabled) runCatching { th.pause() } // seeding off
                val verdict = verifyWantedFiles(entry)
                if (!verdict.ok) {
                    failVerification(entry, verdict)
                    return
                }
                entry.completedHandled = true
                entry.wasCompleted = true
                entry.verifyFailed = false
                updateUi(entry) {
                    it.copy(
                        state = TorrentEntryState.Completed,
                        progress = 1f,
                        downloadRate = 0,
                        uploadRate = if (seedingEnabled) upRate else 0,
                        peers = s.numPeers(),
                        downloadedBytes = totalDone,
                        etaSec = 0,
                        message = completedMessage(entry)
                    )
                }
                // Achievements: unique by info-hash, so a restored or
                // re-checked torrent never counts twice.
                Achievements.recordDownload(appContext,
                    "torrent:" + (entry.infoHash?.lowercase(Locale.US) ?: entry.id))
                persist()
                notifyCompleted(entry)
                // Auto-save to public Download/SeB Player so the film
                // appears in the library / on the device by itself —
                // no Export tap. Also covers restored completed
                // torrents whose save never finished.
                requestResumeSave(entry)
                if (!entry.exported) exportCompleted(entry)
                updateService()
                return
            }
            // Discovery health for the UI + kick schedule: while 0 peers
            // (or stalled at 0 B/s), force reannounce/DHT every 15s for
            // the first 2 minutes of the download, then every minute.
            val nowMs = System.currentTimeMillis()
            val ageMs = if (entry.downloadStartedAtMs > 0)
                nowMs - entry.downloadStartedAtMs else Long.MAX_VALUE
            val kickEveryMs = if (ageMs < 120_000) 15_000L else 60_000L
            if (!done && entry.ui.state == TorrentEntryState.Downloading &&
                (s.numPeers() == 0 || rate == 0L) &&
                nowMs - entry.lastKickMs >= kickEveryMs
            ) {
                kickDiscovery(entry, th)
            }
            val (trkWorking, trkTotal) =
                if (nowMs - entry.lastTrackerCheckMs >= 5_000) {
                    entry.lastTrackerCheckMs = nowMs
                    trackerStats(th)
                } else entry.ui.trackersWorking to entry.ui.trackersTotal
            val dht = runCatching { session?.dhtNodes() ?: 0L }
                .getOrDefault(entry.ui.dhtNodes)
            // Offline mid-download: progress is saved (resume data
            // + pieces on disk) and libtorrent continues on
            // reconnect — say that instead of a silent 0 B/s card.
            // Only own the message slot when it is empty or ours, so
            // codec / no-video warnings are never clobbered.
            val offlineNow = !Offline.hasNetwork(appContext) &&
                entry.ui.state == TorrentEntryState.Downloading && !done
            fun isOfflineMsg(m: String?) = m != null &&
                (m.startsWith("You are offline") ||
                    m.startsWith("أنت غير متصل"))
            updateUi(entry) {
                it.copy(
                    // A completed entry that stops being finished (new file
                    // selected) flips back to downloading here.
                    state = when {
                        // A failed verification stays an error even
                        // though libtorrent still says "finished".
                        entry.verifyFailed -> TorrentEntryState.Error
                        done || entry.wasCompleted ->
                            TorrentEntryState.Completed
                        else -> it.state
                    },
                    progress = if (!entry.verifyFailed &&
                        (done || entry.wasCompleted)) 1f
                        else if (totalWanted > 0)
                            (totalDone.toFloat() / totalWanted)
                                .coerceIn(0f, 0.99f)
                        else s.progress().coerceIn(0f, 0.99f),
                    downloadRate = if (it.state == TorrentEntryState.Paused) 0 else rate,
                    uploadRate = upRate,
                    peers = s.numPeers(),
                    seeds = runCatching { s.numSeeds() }.getOrDefault(it.seeds),
                    peersKnown = runCatching { s.listPeers() + s.listSeeds() }
                        .getOrDefault(it.peersKnown),
                    connecting = runCatching { s.connectCandidates() }
                        .getOrDefault(it.connecting),
                    trackersWorking = trkWorking,
                    trackersTotal = trkTotal,
                    webSeedCount = entry.webSeeds.size,
                    dhtNodes = dht,
                    downloadedBytes = totalDone,
                    totalWantedBytes = totalWanted,
                    etaSec = eta,
                    message = when {
                        // Piece recheck after resume/repair: say so
                        // instead of a frozen-looking download card.
                        runCatching { s.state().name }
                            .getOrDefault("").contains("CHECKING") &&
                            !offlineNow -> "Checking downloaded pieces…"
                        offlineNow && (it.message == null ||
                            isOfflineMsg(it.message)) ->
                            Offline.waitingMsg(appContext)
                        !offlineNow && isOfflineMsg(it.message) -> null
                        else -> it.message
                    }
                )
            }
            if (pollTicks % 30 == 0) requestResumeSave(entry)
            if (entry.exported && !entry.verifyFailed)
                entry.wasCompleted = true
            if (!done && entry.wasCompleted && !seedingEnabled) {
                // A recheck must not resurrect a finished download.
                runCatching { th.pause() }
            }
            // Completed but not yet saved to Downloads (save failed or
            // app was killed mid-save): retry automatically, throttled.
            if (done && entry.completedHandled && !entry.exported &&
                !entry.verifyFailed && !entry.exporting &&
                System.currentTimeMillis() - entry.lastPublishAttemptMs > 60_000
            ) {
                exportCompleted(entry)
            }
        }
    }

    // ------------------------------------------------- completion / export -

    /**
     * User-tapped Export: copy a completed torrent's wanted files into
     * public Download/SeB Player so they enter the library / survive
     * uninstall. API 29+: MediaStore insert (Video collection for videos,
     * Downloads for the rest) with RELATIVE_PATH Download/SeB Player.
     * Older: media-scan the app-specific file (best effort; no public copy
     * without a storage permission this app doesn't hold). Safe to tap
     * again after deleting the public copy — MediaStore de-dupes by
     * name + size.
     */
    fun export(id: String) {
        val entry = entryById(id) ?: return
        if (entry.ui.state != TorrentEntryState.Completed) {
            showNotice("Saving starts automatically once the download completes.")
            return
        }
        exportCompleted(entry)
    }

    private fun exportCompleted(entry: TorrentEntry) {
        if (entry.exporting || entry.verifyFailed) return
        entry.exporting = true
        entry.lastPublishAttemptMs = System.currentTimeMillis()
        updateUi(entry) { it.copy(message = completedMessage(entry)) }
        publish()
        updateService()
        thread(name = "torrent-export") {
            var allOk = true
            var verificationFailed = false
            try {
                if (entryById(entry.id) == null) return@thread
                // Re-verify at export time (unless the completion
                // probe just passed seconds ago): only a file that
                // still probes playable may reach the library.
                val verdict = if (System.currentTimeMillis() -
                        entry.lastVerifiedAtMs < 60_000)
                    DownloadVerification.Verdict(
                        DownloadVerification.Outcome.OK)
                else verifyWantedFiles(entry)
                if (!verdict.ok) {
                    verificationFailed = true
                    entry.exporting = false
                    failVerification(entry, verdict)
                    return@thread
                }
                val wantedIdx = effectiveWantedIndices(
                    entry.ui.files, entry.ui.wantedIndices)
                val wanted = entry.ui.files.filter {
                    it.index in wantedIdx }
                if (wanted.isEmpty()) allOk = false
                // Export is a second full copy: check space first
                // instead of copying gigabytes into ENOSPC and
                // retrying the whole copy every minute.
                val exportBytes = wanted.sumOf { it.sizeBytes }
                if (wanted.isNotEmpty() &&
                    !storageFits(saveDir.usableSpace, exportBytes) &&
                    !wanted.all { publicCopyExists(it) }) {
                    allOk = false
                    updateUi(entry) {
                        it.copy(message = "Download complete, but " +
                            "there isn't enough free space to also " +
                            "save a copy to Download/SeB Player " +
                            "(needs about ${fmtBytes(exportBytes)}). " +
                            "The film is safe inside SeB — free " +
                            "space and tap Retry save.")
                    }
                    return@thread
                }
                for (file in wanted) {
                    val onDisk = fileOnDisk(entry, file)
                    if (onDisk == null ||
                        onDisk.length() != file.sizeBytes) {
                        // Private copy gone/short but a verified
                        // public copy exists: already exported.
                        if (!publicCopyExists(file)) allOk = false
                        continue
                    }
                    val ok = if (Build.VERSION.SDK_INT >= 29) exportViaMediaStore(file, onDisk)
                    else {
                        MediaScannerConnection.scanFile(
                            appContext, arrayOf(onDisk.absolutePath),
                            arrayOf(mimeFor(file.name)), null
                        )
                        true
                    }
                    if (!ok) allOk = false
                }
            } catch (e: Exception) {
                allOk = false
            } finally {
                entry.exporting = false
                if (verificationFailed) {
                    // failVerification already set the plain error.
                } else if (allOk) {
                    entry.exported = true
                    if (entryById(entry.id) != null) {
                        updateUi(entry) { it.copy(message = completedMessage(entry)) }
                        persist()
                    }
                } else if (entryById(entry.id) != null) {
                    updateUi(entry) {
                        it.copy(message = "Couldn't save to Downloads yet — " +
                            "the film is safe inside SeB and saving will " +
                            "retry automatically. Tap Retry save to try now.")
                    }
                }
                publish()
                updateService()
            }
        }
    }

    /** True if the file is (now or already) in public Download/SeB Player. */
    private fun exportViaMediaStore(file: TorrentFileEntry, onDisk: File): Boolean {
        val resolver = appContext.contentResolver
        // Videos must land in the Video collection to enter the library;
        // some ROMs reject Download/ as a video relative path, so fall
        // back to Movies/SeB Player, then the Downloads collection.
        val attempts: List<Pair<Uri, String>> = if (file.isVideo) listOf(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI to
                Environment.DIRECTORY_DOWNLOADS + "/SeB Player",
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI to
                Environment.DIRECTORY_MOVIES + "/SeB Player",
            MediaStore.Downloads.EXTERNAL_CONTENT_URI to
                Environment.DIRECTORY_DOWNLOADS + "/SeB Player"
        ) else listOf(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI to
                Environment.DIRECTORY_DOWNLOADS + "/SeB Player"
        )
        for ((collection, relativePath) in attempts) {
            // De-dupe: same name + exact size already there AND it
            // probes playable. An exact-size copy that does not
            // probe is the corrupt file this gate exists for:
            // remove it and publish the verified private copy.
            val existing = runCatching {
                var found: Uri? = null
                resolver.query(
                    collection,
                    arrayOf(MediaStore.MediaColumns._ID,
                        MediaStore.MediaColumns.SIZE),
                    "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND " +
                        "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                    arrayOf(file.name, "$relativePath%"), null
                )?.use { c ->
                    while (c.moveToNext()) {
                        if (c.getLong(1) == file.sizeBytes) {
                            found = android.content.ContentUris
                                .withAppendedId(collection, c.getLong(0))
                        }
                    }
                }
                found
            }.getOrNull()
            if (existing != null) {
                val verdict = DownloadVerification.evaluate(
                    DownloadVerification.probeUri(
                        appContext, existing, file.sizeBytes,
                        file.sizeBytes),
                    requireVideo = file.isVideo,
                    probeRequired =
                        DownloadVerification.probeRequiredFor(file.name))
                if (verdict.ok) return true
                runCatching { resolver.delete(existing, null, null) }
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeFor(file.name))
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = runCatching { resolver.insert(collection, values) }
                .getOrNull() ?: continue
            val copied = runCatching {
                var total = 0L
                resolver.openOutputStream(uri)?.use { out ->
                    onDisk.inputStream().use { input ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n); total += n
                        }
                    }
                    out.flush()
                } ?: throw IllegalStateException("no output stream")
                total
            }.getOrDefault(-1L)
            if (copied != file.sizeBytes) {
                runCatching { resolver.delete(uri, null, null) }
                continue
            }
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            val updated = runCatching {
                resolver.update(uri, values, null, null)
            }.getOrDefault(0)
            if (updated > 0) return true
            runCatching { resolver.delete(uri, null, null) }
        }
        return false
    }

    // ---------------------------------------------------- foreground service -

    /** True while the foreground service should be running. */
    fun hasActiveWork(): Boolean {
        if (restoring) return true
        return synchronized(lock) {
            entries.any { e ->
                e.exporting || e.verifying ||
                    e.ui.state == TorrentEntryState.Fetching ||
                    e.ui.state == TorrentEntryState.Downloading ||
                    // Paused keeps the service + its Resume action
                    // alive (locks are released while paused).
                    e.ui.state == TorrentEntryState.Paused ||
                    (seedingEnabled && e.ui.state == TorrentEntryState.Completed &&
                        e.handle != null)
            }
        }
    }

    fun aggregate(): DownloadAggregate {
        val snapshot = synchronized(lock) { entries.toList() }
        val active = snapshot.filter {
            it.ui.state == TorrentEntryState.Fetching ||
                it.ui.state == TorrentEntryState.Downloading
        }
        val seeding = if (seedingEnabled) snapshot.count {
            it.ui.state == TorrentEntryState.Completed && it.handle != null
        } else 0
        val verifying = snapshot.count { it.verifying }
        // Progress covers paused too, so the notification can
        // truthfully show "% saved" while paused.
        val downloading = snapshot.filter {
            it.ui.state == TorrentEntryState.Downloading ||
                it.ui.state == TorrentEntryState.Paused }
        val totalWanted = downloading.sumOf { it.ui.totalWantedBytes }
        val totalDone = downloading.sumOf {
            minOf(it.ui.downloadedBytes, it.ui.totalWantedBytes)
        }
        val progress = when {
            downloading.isEmpty() -> -1f
            totalWanted > 0 -> (totalDone.toFloat() / totalWanted).coerceIn(0f, 1f)
            else -> -1f
        }
        val rate = active.sumOf { it.ui.downloadRate }
        val headline = when {
            active.size == 1 && active[0].ui.title.isNotBlank() -> active[0].ui.title
            active.isNotEmpty() -> "${active.size} downloads"
            seeding > 0 -> "Seeding $seeding torrent${if (seeding == 1) "" else "s"}"
            verifying > 0 -> "Checking downloaded file…"
            snapshot.any { it.exporting } -> "Exporting to Download/SeB Player…"
            else -> "Downloads"
        }
        return DownloadAggregate(active.size, seeding, verifying,
            progress, rate, headline,
            pausedCount = snapshot.count {
                it.ui.state == TorrentEntryState.Paused },
            exportingCount = snapshot.count { it.exporting })
    }

    private fun updateService(forceStart: Boolean = false) {
        val wanted = hasActiveWork()
        try {
            if (wanted && (forceStart || !serviceWanted)) {
                val intent = Intent(appContext, DownloadService::class.java)
                if (Build.VERSION.SDK_INT >= 26) appContext.startForegroundService(intent)
                else appContext.startService(intent)
                serviceWanted = true
            } else if (!wanted && serviceWanted) {
                saveAllResumeData()
                appContext.stopService(Intent(appContext, DownloadService::class.java))
                serviceWanted = false
            }
        } catch (e: Exception) {
            // Background-start restrictions etc.: downloads still run while
            // the app process lives; the service retries on the next tick.
            if (wanted) serviceWanted = false
        }
    }

    /** Called by DownloadService so the manager's view stays truthful. */
    internal fun onServiceStopped() {
        serviceWanted = false
        saveAllResumeData()
    }
}

// ------------------------------------------------- local HTTP server -----

/**
 * Tiny localhost HTTP/1.1 server with Range support, so Media3 can stream
 * (and seek in) a file that is still downloading. Before sending each chunk
 * it waits until the covering piece is verified — the player just buffers.
 * Binds 127.0.0.1 only; nothing is exposed to the network. Serves whichever
 * entry [TorrentManager.streamUrlFor] last pointed it at.
 */
class LocalStreamServer(private val manager: TorrentManager) {

    private var socket: ServerSocket? = null
    @Volatile private var running = false
    private val active = java.util.concurrent.atomic.AtomicInteger(0)
    // Random per-server token path: other apps on the phone cannot
    // guess the stream URL and pull the downloading file.
    private val token: String = java.security.SecureRandom().let { r ->
        ByteArray(18).also { r.nextBytes(it) }
            .joinToString("") { "%02x".format(it) } }

    val url: String get() =
        "http://127.0.0.1:${socket?.localPort ?: 0}/$token/stream"

    fun start() {
        val ss = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        socket = ss
        running = true
        thread(name = "torrent-http", isDaemon = true) {
            while (running) {
                val client = try { ss.accept() } catch (e: Exception) { break }
                if (active.incrementAndGet() > 6) {
                    active.decrementAndGet()
                    runCatching { client.close() }; continue
                }
                thread(name = "torrent-http-conn", isDaemon = true) {
                    try { handle(client) }
                    finally { active.decrementAndGet() } }
            }
        }
    }

    fun stop() {
        running = false
        runCatching { socket?.close() }
        socket = null
    }

    private fun handle(client: Socket) {
        client.use { sock ->
            sock.soTimeout = 30_000
            val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
            val requestLine = reader.readLine()?.take(2048) ?: return
            var rangeHeader: String? = null
            var headers = 0
            while (true) {
                val line = reader.readLine()?.take(2048) ?: break
                if (line.isEmpty()) break
                if (++headers > 32) return
                if (line.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = line.substringAfter(':').trim().take(128)
                }
            }
            val out = sock.getOutputStream()
            val path = requestLine.split(' ').getOrNull(1)
                ?.substringBefore('?') ?: ""
            if (path != "/$token/stream") {
                respond(out, 404, "Not Found", null, 0, 0, 0); return
            }
            val entry = manager.selectedEntry()
            if (entry == null) { respond(out, 404, "Not Found", null, 0, 0, 0); return }

            val total = entry.sizeBytes
            var start = 0L
            var end = total - 1
            var partial = false
            // Range: bytes=<start>-<end> | bytes=<start>- | bytes=-<suffix>
            val m = rangeHeader?.let { Regex("""bytes=(\d*)-(\d*)""").find(it) }
            if (m != null) {
                val (a, b) = m.destructured
                when {
                    a.isNotEmpty() -> { start = a.toLong(); if (b.isNotEmpty()) end = b.toLong() }
                    b.isNotEmpty() -> start = (total - b.toLong()).coerceAtLeast(0)
                }
                end = end.coerceAtMost(total - 1)
                if (total <= 0 || start < 0 || start >= total || start > end) {
                    respond(out, 416, "Range Not Satisfiable", null, 0, 0, total); return }
                partial = true
            }

            manager.prioritiseWindow(start)
            val length = end - start + 1
            respond(
                out, if (partial) 206 else 200, if (partial) "Partial Content" else "OK",
                mimeFor(entry.name), start, end, total, length
            )
            if (requestLine.startsWith("HEAD")) return

            // Wait for libtorrent to create the file, then stream chunk by
            // chunk, waiting for each chunk's piece to be verified.
            var file: File? = null
            var waited = 0
            while (file == null && waited < 30_000) {
                file = manager.selectedFileOnDisk()
                if (file == null) { Thread.sleep(250); waited += 250 }
            }
            if (file == null) return

            RandomAccessFile(file, "r").use { raf ->
                var pos = start
                val buf = ByteArray(256 * 1024)
                var emptyReads = 0
                while (pos <= end) {
                    if (!waitForPiece(pos)) return // gave up / paused too long
                    val want = minOf(buf.size.toLong(), end - pos + 1).toInt()
                    raf.seek(pos)
                    val read = raf.read(buf, 0, want)
                    if (read <= 0) {
                        // Piece claims present but file reads EOF
                        // (truncated/being rewritten): bounded wait,
                        // then close so the player errors plainly
                        // instead of buffering forever.
                        if (++emptyReads > 150) return
                        Thread.sleep(200); continue
                    }
                    emptyReads = 0
                    try { out.write(buf, 0, read); out.flush() } catch (e: Exception) { return }
                    pos += read
                }
            }
        }
    }

    /** Block until the piece at [pos] is present (max ~2 min per chunk). */
    private fun waitForPiece(pos: Long): Boolean {
        var waited = 0
        while (!manager.havePieceAt(pos)) {
            if (waited >= 120_000) return false
            if (waited % 5000 == 0) manager.prioritiseWindow(pos)
            Thread.sleep(250); waited += 250
        }
        return true
    }

    private fun respond(
        out: OutputStream, code: Int, reason: String, mime: String?,
        start: Long, end: Long, total: Long, length: Long = 0
    ) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 $code $reason\r\n")
        sb.append("Accept-Ranges: bytes\r\n")
        if (mime != null) sb.append("Content-Type: $mime\r\n")
        if (code == 206) sb.append("Content-Range: bytes $start-$end/$total\r\n")
        if (code == 416) sb.append("Content-Range: bytes */$total\r\n")
        sb.append("Content-Length: $length\r\n")
        sb.append("Connection: close\r\n\r\n")
        out.write(sb.toString().toByteArray(Charsets.US_ASCII))
        out.flush()
    }
}

// ----------------------------------------------------------------- UI -----

internal fun fmtBytes(b: Long): String = when {
    b >= 1_000_000_000 -> String.format(Locale.US, "%.2f GB", b / 1e9)
    b >= 1_000_000 -> String.format(Locale.US, "%.1f MB", b / 1e6)
    b >= 1_000 -> String.format(Locale.US, "%.0f KB", b / 1e3)
    else -> "$b B"
}

private fun fmtEta(sec: Long): String = when {
    sec < 0 -> "ETA —"
    sec < 60 -> "ETA ${sec}s"
    sec < 3600 -> "ETA ${sec / 60}m ${sec % 60}s"
    else -> "ETA ${sec / 3600}h ${(sec % 3600) / 60}m"
}

/**
 * Torrent screen: add controls on top, downloads list below. Parent wires
 * it into navigation and passes [onPlay], which receives the localhost
 * stream URL + a title for the player.
 * Example: TorrentScreen { url, title -> openPlayer(url, title) }
 *
 * [initialMagnet] / [initialTorrentUri] come from VIEW intents (magnet:
 * link or .torrent file opened with SeB Player); each distinct value is
 * auto-loaded once. A new value arriving while the screen is open (via
 * onNewIntent) is added to the list as well.
 */
@Composable
fun TorrentScreen(
    onPlay: (url: String, title: String) -> Unit,
    initialMagnet: String? = null,
    initialTorrentUri: Uri? = null
) {
    val context = LocalContext.current
    val manager = remember { TorrentManager.shared(context).also { it.ensureRestored() } }
    val downloads = manager.items
    var magnet by remember { mutableStateOf(initialMagnet ?: "") }
    var expandedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deleteTarget by remember { mutableStateOf<TorrentItemUi?>(null) }

    var handledInitial by remember { mutableStateOf<String?>(null) }
    // Codec guard: a magnet whose name says HEVC 10-bit / AV1 on a
    // phone without that hardware decoder warns BEFORE downloading.
    var pendingMagnet by remember { mutableStateOf<String?>(null) }
    fun addMagnetChecked(m: String) {
        val a = CodecCompat.assessMagnet(m)
        if (a.risky) pendingMagnet = m else manager.addMagnet(m)
    }
    LaunchedEffect(initialMagnet, initialTorrentUri) {
        val key = initialMagnet?.let { "magnet:$it" }
            ?: initialTorrentUri?.let { "uri:$it" }
        if (key != null && key != handledInitial) {
            handledInitial = key
            when {
                initialMagnet != null -> {
                    magnet = initialMagnet
                    addMagnetChecked(initialMagnet)
                }
                initialTorrentUri != null -> manager.addTorrentUri(initialTorrentUri)
            }
        }
    }
    pendingMagnet?.let { pending ->
        val a = CodecCompat.assessMagnet(pending)
        AlertDialog(
            onDismissRequest = { pendingMagnet = null },
            containerColor = Card,
            title = { Text("⚠ This version may not play", color = TextMain) },
            text = { Text(a.warning + "\n\nDownload it anyway?",
                color = TextMuted) },
            confirmButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                    pendingMagnet = null
                    manager.addMagnet(pending)
                    magnet = ""
                }) { Text("Download anyway", color = Amber) }
            },
            dismissButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { pendingMagnet = null }) {
                    Text("Cancel — I'll find x264", color = TextMain) }
            }
        )
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) manager.addTorrentUri(uri)
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = Card,
            title = { Text("Remove download?", color = TextMain) },
            text = {
                Text(
                    "\"${target.title.ifBlank { "This torrent" }}\" will leave the " +
                        "list. Deleting files also removes its downloaded data " +
                        "from the app (a copy already saved to Download/SeB " +
                        "Player stays).",
                    color = TextMuted
                )
            },
            confirmButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                    manager.delete(target.id, deleteFiles = true)
                    deleteTarget = null
                }) { Text("Delete files too", color = Amber) }
            },
            dismissButton = {
                Row {
                    TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { deleteTarget = null }) {
                        Text("Cancel", color = TextMuted)
                    }
                    TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                        manager.delete(target.id, deleteFiles = false)
                        deleteTarget = null
                    }) { Text("Remove only", color = TextMain) }
                }
            }
        )
    }

    // Restore here too (idempotent) so the hub item below can be
    // omitted entirely — not just emptied — when nothing is queued.
    LaunchedEffect(Unit) {
        LinkDownloads.restore(context); UpdateDownload.restore(context)
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(vertical = 18.dp)
    ) {
        if (LinkDownloads.jobs.isNotEmpty() || UpdateDownload.hasJob) {
            item { DownloadsHubSection(onPlay) }
        }
        item { LinkDownloaderSection(IncomingTorrent.sharedUrl ?: "") }
        item {
            SebSectionLabel(Settings.tr("Torrent", "تورنت"),
                trailing = if (downloads.isEmpty()) null
                    else "${downloads.size}")
            Spacer(Modifier.height(6.dp))
            SebFitText(Settings.tr(
                "Magnet or .torrent file. Finished files save to " +
                    "Download/SeB Player.",
                "رابط مغناطيسي أو ملف تورنت. تُحفظ الملفات في " +
                    "Download/SeB Player."),
                13.sp, color = TextMuted, maxLines = 2)
        }

        item {
            SebCard {
                OutlinedTextField(
                    value = magnet,
                    onValueChange = { magnet = it },
                    placeholder = { Text("magnet:?xt=urn:btih:…", color = TextMuted) },
                    singleLine = false,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = TextMain, unfocusedTextColor = TextMain,
                        focusedBorderColor = Amber, unfocusedBorderColor = TextMuted,
                        cursorColor = Amber
                    )
                )
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        modifier = Modifier.weight(1f)
                            .height(52.dp),
                        onClick = {
                            val m = magnet
                            if (!CodecCompat.assessMagnet(m).risky) magnet = ""
                            addMagnetChecked(m)
                        },
                        enabled = magnet.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Amber, contentColor = Color.Black,
                            disabledContainerColor = Card, disabledContentColor = TextMuted
                        ),
                        shape = RoundedCornerShape(14.dp)
                    ) { Text(Settings.tr("Add magnet", "إضافة"),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1) }
                    OutlinedButton(
                        modifier = Modifier.weight(1f)
                            .height(52.dp),
                        onClick = { picker.launch(arrayOf("*/*")) },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Amber)
                    ) { Text(Settings.tr("Open .torrent",
                            "فتح ملف تورنت"), maxLines = 1) }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(Settings.tr("Seeding", "المشاركة"),
                            color = TextMain, fontSize = 14.sp,
                            maxLines = 1)
                        Text(
                            if (manager.seedingEnabled)
                                Settings.tr("Upload after finishing",
                                    "رفع بعد الانتهاء")
                            else Settings.tr("Off", "مقفول"),
                            color = TextMuted, fontSize = 13.sp
                        )
                    }
                    Switch(
                        checked = manager.seedingEnabled,
                        onCheckedChange = { manager.updateSeeding(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.Black,
                            checkedTrackColor = Amber,
                            uncheckedThumbColor = TextMuted,
                            uncheckedTrackColor = Card,
                            uncheckedBorderColor = TextMuted
                        )
                    )
                }
                if (manager.seedingEnabled &&
                    UiMode.shows("torrent.limits")) {
                    Spacer(Modifier.height(10.dp))
                    Text("Upload limit", color = TextMain,
                        fontSize = rememberSebSizes().body)
                    Text(
                        if (manager.uploadLimitKb == 0)
                            "Unlimited — peers can pull at your full " +
                                "upload speed"
                        else "Capped at ${manager.uploadLimitKb} KB/s",
                        color = TextMuted,
                        fontSize = rememberSebSizes().label)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement =
                        Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()) {
                        listOf(0 to "None", 50 to "50", 100 to "100",
                            250 to "250", 500 to "500").forEach {
                            (kb, label) ->
                            val sel = manager.uploadLimitKb == kb
                            OutlinedButton(
                                onClick = { manager.updateRateLimits(
                                    kb, manager.downloadLimitKb) },
                                modifier = Modifier.weight(1f)
                                    .heightIn(min = 44.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults
                                    .outlinedButtonColors(
                                        contentColor =
                                            if (sel) Color.Black
                                            else Amber,
                                        containerColor =
                                            if (sel) Amber
                                            else Color.Transparent),
                            ) { Text(label, maxLines = 1) }
                        }
                    }
                    Text(if (manager.uploadLimitKb == 0)
                        "None means unlimited, not stopped. Turn " +
                            "Seeding off above to stop uploading."
                        else "KB per second, applies now.",
                        color = TextMuted,
                        fontSize = rememberSebSizes().caption,
                        modifier = Modifier.padding(top = 4.dp))
                }
            }
        }

        manager.notice?.let { msg ->
            item {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(Amber.copy(alpha = 0.12f)).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(msg, color = TextMain, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { manager.dismissNotice() }) {
                        Text("OK", color = Amber)
                    }
                }
            }
        }

        items(downloads, key = { it.id }) { item ->
            DownloadCard(
                item = item,
                expanded = item.id in expandedIds,
                onToggleExpanded = {
                    expandedIds = if (item.id in expandedIds) expandedIds - item.id
                    else expandedIds + item.id
                },
                onPlay = {
                    val url = manager.streamUrlFor(item.id)
                    val file = item.files.firstOrNull { it.index == item.selectedIndex }
                    if (url != null && file != null) onPlay(url, file.name)
                },
                onPlayFile = { file ->
                    manager.selectFile(item.id, file.index)
                    val url = manager.streamUrlFor(item.id)
                    if (url != null) onPlay(url, file.name)
                },
                onPause = { manager.pause(item.id) },
                onResume = { manager.resume(item.id) },
                onRetry = { manager.retry(item.id) },
                onDelete = { deleteTarget = item },
                onToggleWanted = { file, wanted ->
                    manager.setFileWanted(item.id, file.index, wanted)
                },
                onExport = { manager.export(item.id) }
            )
        }
    }
}

@Composable
private fun DownloadCard(
    item: TorrentItemUi,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onPlay: () -> Unit,
    onPlayFile: (TorrentFileEntry) -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
    onToggleWanted: (TorrentFileEntry, Boolean) -> Unit,
    onExport: () -> Unit
) {
    val selected = item.files.firstOrNull { it.index == item.selectedIndex }
    val codec = remember(item.title, selected?.name) {
        CodecCompat.assessName(selected?.name ?: item.title) }
    val codecWarning = item.codecWarning
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(Card).padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                item.title.ifBlank { "Fetching torrent info…" },
                color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                when (item.state) {
                    TorrentEntryState.Fetching -> "Fetching"
                    TorrentEntryState.Downloading -> "Downloading"
                    TorrentEntryState.Paused -> "Paused"
                    TorrentEntryState.Completed ->
                        if (codecWarning != null) "Downloaded ⚠"
                        else "Completed"
                    TorrentEntryState.Error -> "Failed"
                },
                color = if (item.state == TorrentEntryState.Error) TextMuted else Amber,
                fontSize = 13.sp, fontWeight = FontWeight.SemiBold
            )
        }
        val badge = if (codecWarning != null)
            "⚠ May not play on this phone — an x264 version is safer"
        else codec.badge
        if (badge.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(badge,
                color = if (codecWarning != null || codec.risky)
                    Amber else TextMuted,
                fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }

        Spacer(Modifier.height(10.dp))
        when (item.state) {
            TorrentEntryState.Fetching -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SebLoading(size = 22.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Looking for the file…  ${item.fetchElapsedSec}s",
                        color = TextMuted, fontSize = 13.sp
                    )
                }
            }
            TorrentEntryState.Error -> Unit
            else -> {
                LinearProgressIndicator(
                    progress = { item.progress },
                    color = Amber, trackColor = TextMuted.copy(alpha = 0.25f),
                    modifier = Modifier.fillMaxWidth().height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "${(item.progress * 100).toInt()}%  •  " +
                        "${fmtBytes(item.downloadedBytes)} / ${fmtBytes(item.totalWantedBytes)}" +
                        if (item.state == TorrentEntryState.Downloading)
                            "  •  ${fmtBytes(item.downloadRate)}/s" +
                                "  •  ${fmtEta(item.etaSec)}"
                        else "",
                    color = TextMuted, fontSize = 13.sp
                )
            }
        }

        item.message?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = TextMuted, fontSize = 13.sp)
        }
        Spacer(Modifier.height(14.dp))
        // One row of equal buttons; labels stay short and plain.
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (selected?.isVideo == true &&
                item.state != TorrentEntryState.Fetching &&
                item.state != TorrentEntryState.Error) {
                Button(
                    modifier = Modifier.weight(1f).height(52.dp),
                    onClick = onPlay,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Amber, contentColor = Color.Black
                    ),
                    shape = RoundedCornerShape(14.dp)
                ) { Icon(Icons.Outlined.PlayArrow, null,
                        tint = Color.Black, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    SebLabel(Settings.tr("Play", "شغّل"), fontSize = 14.sp) }
            }
            when (item.state) {
                TorrentEntryState.Downloading, TorrentEntryState.Fetching ->
                    OutlinedButton(
                        modifier = Modifier.weight(1f)
                            .height(52.dp),
                        onClick = onPause,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TextMain)
                    ) { Text(Settings.tr("Pause", "إيقاف"), maxLines = 1) }
                TorrentEntryState.Paused ->
                    OutlinedButton(
                        modifier = Modifier.weight(1f)
                            .height(52.dp),
                        onClick = onResume,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TextMain)
                    ) { Text(Settings.tr("Resume", "كمّل"), maxLines = 1) }
                TorrentEntryState.Error -> if (item.canRetry) {
                    Button(
                        modifier = Modifier.weight(1f)
                            .height(52.dp),
                        onClick = onRetry,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Amber, contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(14.dp)
                    ) { Text(Settings.tr("Try again", "حاول تاني"), fontWeight = FontWeight.SemiBold, maxLines = 1) }
                }
                // Completed torrents save to Downloads automatically;
                // only offer a retry if that save hasn't landed yet.
                TorrentEntryState.Completed -> if (!item.exported) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f)
                            .height(52.dp),
                        onClick = onExport,
                        enabled = !item.exporting,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Amber)
                    ) {
                        Text(if (item.exporting)
                            Settings.tr("Saving…", "بيتحفظ…")
                            else Settings.tr("Retry save", "حفظ تاني"),
                            maxLines = 1)
                    }
                }
            }
            OutlinedButton(
                modifier = Modifier.weight(1f).height(52.dp),
                onClick = onDelete,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = TextMuted)
            ) { Text(Settings.tr("Delete", "احذف"), maxLines = 1) }
            if (item.files.size > 1) {
                OutlinedButton(
                    modifier = Modifier.weight(1f).height(52.dp),
                    onClick = onToggleExpanded,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Amber)
                ) {
                    Text(if (expanded)
                        Settings.tr("Files ▴", "ملفات ▴")
                        else Settings.tr("Files ▾", "ملفات ▾"),
                        color = Amber, maxLines = 1)
                }
            }
        }

        if (expanded && item.files.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                "Tick the files to download. Tap a video to play it.",
                color = TextMuted, fontSize = 13.sp
            )
            Spacer(Modifier.height(6.dp))
            item.files.forEach { file ->
                val isSelected = file.index == item.selectedIndex
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(if (isSelected) Amber.copy(alpha = 0.12f)
                        else Color.Transparent)
                        .clickable(enabled = file.isVideo) { onPlayFile(file) }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = file.index in item.wantedIndices,
                        onCheckedChange = { onToggleWanted(file, it) },
                        colors = CheckboxDefaults.colors(
                            checkedColor = Amber,
                            checkmarkColor = Color.Black,
                            uncheckedColor = TextMuted
                        )
                    )
                    Text(
                        file.name,
                        color = if (isSelected) Amber else TextMain,
                        fontSize = 13.sp, modifier = Modifier.weight(1f)
                    )
                    Text(fmtBytes(file.sizeBytes), color = TextMuted, fontSize = 13.sp)
                }
            }
        }
    }
}

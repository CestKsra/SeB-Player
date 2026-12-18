package com.ksra.sebplayer

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.Xml
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/* Podcasts + audiobooks: a real library — cover grid, show detail with
   artwork/description/author, seasons and episodes with date, duration,
   description, play/download/subscribe and resume progress.
   Discovery uses the free iTunes Search API (no key); episodes and show
   metadata come from each show's public RSS feed. Subscribe = save the
   feed on this phone + quiet new-episode checks (JobScheduler, ~6h,
   network permitting; first check seeds silently so subscribing never
   spams old episodes). Audiobooks are long audio already on the device
   (or downloaded episodes): parts of one album are chapters, and
   chapters embedded in the file itself are listed too (Chapters.kt). */

object LongFormStore {
    private fun p(ctx: Context) = ctx.getSharedPreferences("seb_music", Context.MODE_PRIVATE)
    fun resume(ctx: Context, id: Long) = p(ctx).getLong("resume_$id", 0L)
    fun saveResume(ctx: Context, id: Long, ms: Long) =
        p(ctx).edit().putLong("resume_$id", ms).apply()
    fun clearResume(ctx: Context, id: Long) = p(ctx).edit().remove("resume_$id").apply()
    fun bookmarks(ctx: Context, id: Long): List<Long> =
        (p(ctx).getString("bm_$id", "") ?: "").split(',')
            .mapNotNull { it.toLongOrNull() }.sorted()
    fun addBookmark(ctx: Context, id: Long, ms: Long) {
        val list = (bookmarks(ctx, id) + ms).distinct().sorted()
        p(ctx).edit().putString("bm_$id", list.joinToString(",")).apply()
    }
    fun clearBookmarks(ctx: Context, id: Long) = p(ctx).edit().remove("bm_$id").apply()
}

data class PodcastShow(
    val title: String, val author: String, val feedUrl: String,
    val genre: String = "", val episodes: Int = 0,
    val artwork: String = "", val description: String = ""
)

data class Episode(
    val title: String, val audioUrl: String, val date: String = "",
    val durationMs: Long = 0, val description: String = "",
    val season: Int? = null, val episodeNo: Int? = null,
    val image: String = ""
) {
    val id: Long get() = audioUrl.hashCode().toLong()
}

data class PodcastFeed(
    val title: String, val author: String, val description: String,
    val artwork: String, val episodes: List<Episode>
)

object PodcastStore {
    private fun p(ctx: Context) = ctx.getSharedPreferences("seb_music", Context.MODE_PRIVATE)
    fun subscriptions(ctx: Context): List<PodcastShow> = try {
        val a = JSONArray(p(ctx).getString("pod_subs", "[]") ?: "[]")
        (0 until a.length()).map { val o = a.getJSONObject(it)
            PodcastShow(o.getString("t"), o.optString("a"), o.getString("f"),
                o.optString("g"), o.optInt("n"), o.optString("art"), o.optString("d")) }
            .distinctBy { it.feedUrl }
    } catch (e: Exception) { emptyList() }
    private fun save(ctx: Context, list: List<PodcastShow>) {
        val a = JSONArray(); list.distinctBy { it.feedUrl }.forEach { a.put(JSONObject()
            .put("t", it.title).put("a", it.author).put("f", it.feedUrl)
            .put("g", it.genre).put("n", it.episodes)
            .put("art", it.artwork).put("d", it.description)) }
        p(ctx).edit().putString("pod_subs", a.toString()).apply()
    }
    fun isSubscribed(ctx: Context, feed: String) = subscriptions(ctx).any { it.feedUrl == feed }
    fun toggle(ctx: Context, show: PodcastShow): Boolean {
        val list = subscriptions(ctx)
        val now = if (list.any { it.feedUrl == show.feedUrl }) {
            save(ctx, list.filter { it.feedUrl != show.feedUrl }); false
        } else { save(ctx, listOf(show) + list); true }
        PodcastAlerts.schedule(ctx)
        return now
    }
    /** Refresh stored metadata (artwork/description/count) for a sub. */
    fun updateMeta(ctx: Context, show: PodcastShow) {
        val list = subscriptions(ctx)
        if (list.any { it.feedUrl == show.feedUrl })
            save(ctx, list.map { if (it.feedUrl == show.feedUrl) show else it })
    }
}

private fun enc3(s: String) = URLEncoder.encode(s, "UTF-8")

private fun httpText(url: String): String {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 12000; c.readTimeout = 20000
    c.setRequestProperty("User-Agent", "SeBPlayer/2.2.7")
    c.instanceFollowRedirects = true
    try {
        val code = c.responseCode
        if (code !in 200..299) throw Exception("HTTP $code")
        // Capped read: a huge/hostile RSS feed must not OOM the phone.
        return String(readCapped(c.inputStream, 8 * 1024 * 1024),
            Charsets.UTF_8)
    } finally { c.disconnect() }
}

/** Free podcast directory search (iTunes Search API, no key/account). */
suspend fun searchPodcasts(term: String, country: String): List<PodcastShow> =
    withContext(Dispatchers.IO) {
        val body = httpText("https://itunes.apple.com/search?media=podcast" +
            "&entity=podcast&limit=36&country=$country&term=${enc3(term)}")
        val results = JSONObject(body).optJSONArray("results") ?: JSONArray()
        (0 until results.length()).mapNotNull { i ->
            val o = results.getJSONObject(i)
            val feed = o.optString("feedUrl")
            if (feed.isBlank()) null else PodcastShow(
                title = o.optString("collectionName", "Podcast"),
                author = o.optString("artistName", ""),
                feedUrl = feed,
                genre = o.optString("primaryGenreName", ""),
                episodes = o.optInt("trackCount"),
                artwork = o.optString("artworkUrl100")
                    .replace("100x100", "600x600")
                    .ifBlank { o.optString("artworkUrl600")
                        .replace("600x600", "600x600") }
            )
        }.distinctBy { it.feedUrl }.take(36)
    }

private fun parseDuration(s: String): Long {
    val parts = s.trim().split(':').mapNotNull { it.toLongOrNull() }
    return when (parts.size) {
        3 -> (parts[0] * 3600 + parts[1] * 60 + parts[2]) * 1000
        2 -> (parts[0] * 60 + parts[1]) * 1000
        1 -> parts[0] * 1000
        else -> 0
    }
}

private fun stripHtml(s: String): String = s
    .replace(Regex("(?is)<br\\s*/?>"), "\n")
    .replace(Regex("(?is)</p>"), "\n\n")
    .replace(Regex("<[^>]+>"), "")
    .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
    .replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ")
    .replace(Regex("[ \t]+"), " ")
    .replace(Regex("\n{3,}"), "\n\n")
    .trim()

/** Parse a podcast RSS feed: show metadata + episodes (newest first). */
suspend fun fetchFeed(feedUrl: String): PodcastFeed = withContext(Dispatchers.IO) {
    val xml = httpText(feedUrl)
    val parser = Xml.newPullParser()
    parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    parser.setInput(xml.reader())
    val out = mutableListOf<Episode>()
    var showTitle = ""; var showAuthor = ""; var showDesc = ""; var showArt = ""
    var inItem = false; var inImage = false
    var title = ""; var audio = ""; var date = ""; var dur = 0L
    var desc = ""; var season: Int? = null; var epNo: Int? = null; var image = ""
    fun text() = runCatching { parser.nextText() }.getOrDefault("").trim()
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
        when (event) {
            XmlPullParser.START_TAG -> when (parser.name) {
                "item" -> {
                    inItem = true; title = ""; audio = ""; date = ""; dur = 0
                    desc = ""; season = null; epNo = null; image = ""
                }
                "image" -> if (!inItem) inImage = true
                "title" -> {
                    val v = text()
                    if (inItem) { if (title.isBlank()) title = v }
                    else if (!inImage && showTitle.isBlank()) showTitle = v
                }
                "itunes:author", "author", "managingEditor" -> {
                    val v = text()
                    if (!inItem && showAuthor.isBlank()) showAuthor = v
                }
                "description", "itunes:summary", "content:encoded" -> {
                    val v = stripHtml(text())
                    if (inItem) { if (desc.isBlank() || parser.name == "content:encoded") desc = v }
                    else if (showDesc.isBlank()) showDesc = v
                }
                "itunes:image" -> {
                    val href = parser.getAttributeValue(null, "href") ?: ""
                    if (inItem) { if (image.isBlank()) image = href }
                    else if (showArt.isBlank()) showArt = href
                }
                "url" -> if (inImage && showArt.isBlank()) showArt = text()
                "enclosure" -> if (inItem)
                    audio = parser.getAttributeValue(null, "url") ?: audio
                "pubDate" -> if (inItem) date = text().take(16)
                "itunes:duration", "duration" -> if (inItem) dur = parseDuration(text())
                "itunes:season" -> if (inItem) season = text().toIntOrNull()
                "itunes:episode" -> if (inItem) epNo = text().toIntOrNull()
            }
            XmlPullParser.END_TAG -> when (parser.name) {
                "image" -> inImage = false
                "item" -> {
                    if (audio.isNotBlank()) out += Episode(
                        title.ifBlank { "Episode" }, audio, date, dur,
                        desc, season, epNo, image)
                    inItem = false
                }
            }
        }
        event = parser.next()
    }
    PodcastFeed(showTitle, showAuthor, showDesc, showArt,
        out.distinctBy { it.audioUrl }.take(200))
}

suspend fun fetchEpisodes(feedUrl: String): List<Episode> = fetchFeed(feedUrl).episodes

private fun sanitize(name: String) = SafePaths.fileName(name, "episode", 80)
    .replace('.', '_').trim('_').ifBlank { "episode" }

// ------------------------------------------------------- new-episode alerts --

/**
 * Quiet new-episode notifications for subscribed shows. A persisted
 * JobScheduler job (~every 6h, any network) plus a catch-up check when
 * the Podcasts tab opens. The first sight of a feed seeds silently, so
 * subscribing never notifies about old episodes. Honest limit: Android
 * decides exact job timing; alerts can lag by hours when the phone is
 * idle/offline, and need notification permission to be seen.
 */
object PodcastAlerts {
    private const val JOB_ID = 7202
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun schedule(ctx: Context) {
        runCatching {
            val js = ctx.getSystemService(JobScheduler::class.java) ?: return
            if (PodcastStore.subscriptions(ctx).isEmpty()) {
                js.cancel(JOB_ID); return
            }
            val job = JobInfo.Builder(JOB_ID,
                ComponentName(ctx, PodcastCheckJobService::class.java))
                .setPeriodic(6 * 60 * 60_000L, 60 * 60_000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build()
            js.schedule(job)
        }
    }

    fun checkNow(ctx: Context) {
        val app = ctx.applicationContext
        scope.launch { runCatching { check(app) } }
    }

    suspend fun check(ctx: Context) {
        val prefs = ctx.getSharedPreferences("seb_music", Context.MODE_PRIVATE)
        val seen = runCatching {
            JSONObject(prefs.getString("pod_seen", "{}") ?: "{}")
        }.getOrDefault(JSONObject())
        var changed = false
        for (show in PodcastStore.subscriptions(ctx)) {
            val feed = runCatching { fetchFeed(show.feedUrl) }.getOrNull() ?: continue
            val latest = feed.episodes.firstOrNull() ?: continue
            val known = seen.optString(show.feedUrl, "")
            if (known.isBlank()) {
                seen.put(show.feedUrl, latest.audioUrl); changed = true
            } else if (known != latest.audioUrl) {
                seen.put(show.feedUrl, latest.audioUrl); changed = true
                notify(ctx, show, latest)
            }
            // Keep stored artwork/description/count fresh.
            PodcastStore.updateMeta(ctx, show.copy(
                title = feed.title.ifBlank { show.title },
                author = feed.author.ifBlank { show.author },
                artwork = feed.artwork.ifBlank { show.artwork },
                description = feed.description.ifBlank { show.description },
                episodes = feed.episodes.size))
        }
        if (changed) prefs.edit().putString("pod_seen", seen.toString()).apply()
    }

    private fun notify(ctx: Context, show: PodcastShow, ep: Episode) {
        runCatching {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel(
                    "seb_podcasts", "New podcast episodes",
                    NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "New episodes from shows you subscribe to"
                })
            }
            val intent = Intent(ctx, MainActivity::class.java)
                .putExtra("open_music", true)
                .putExtra("podcast_feed", show.feedUrl)
                .putExtra("podcast_episode", ep.audioUrl)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            // Stable per-show id in its own range: hashCode()
            // could be negative or alias another card's id /
            // PendingIntent request code.
            val notifId = stableNotificationId(show.feedUrl,
                base = 6_000_000)
            val pi = PendingIntent.getActivity(ctx, notifId, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            nm.notify(notifId,
                NotificationCompat.Builder(ctx, "seb_podcasts")
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("New episode · ${show.title}")
                    .setContentText(ep.title)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(ep.title))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build())
        }
    }
}

class PodcastCheckJobService : JobService() {
    // v2.7.1 (audit): jobFinished ran before the async check, so
    // the system could kill the process before feeds were read.
    override fun onStartJob(params: JobParameters?): Boolean {
        Thread {
            runCatching {
                kotlinx.coroutines.runBlocking {
                    PodcastAlerts.check(applicationContext)
                }
            }
            jobFinished(params, false)
        }.start()
        return true
    }
    override fun onStopJob(params: JobParameters?): Boolean = false
}

// ---------------------------------------------------------------- artwork --

private object CoverCache {
    val cache = object : android.util.LruCache<String, Bitmap>(4 * 1024) {
        override fun sizeOf(k: String, v: Bitmap) = v.byteCount / 1024
    }
    val gate = Semaphore(3)
    val failures = java.util.concurrent.ConcurrentHashMap<String, Long>()
}

/** iTunes-search text fetch with hard timeouts (connect 4s / read 6s). */
private fun httpTextTimeout(url: String, connectMs: Int = 4000,
                            readMs: Int = 6000): String {
    val c = URL(url).openConnection() as HttpURLConnection
    try {
        c.connectTimeout = connectMs; c.readTimeout = readMs
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "SeBPlayer/2.3.3")
        if (c.responseCode !in 200..299) throw Exception("HTTP ${c.responseCode}")
        return c.inputStream.bufferedReader().use { it.readText() }
    } finally { c.disconnect() }
}

/** Download capped at 1.5MB, sampled-decode to <=360px. */
private fun downloadCover(url: String): Bitmap? = runCatching {
    val c = URL(url).openConnection() as HttpURLConnection
    try {
        c.connectTimeout = 4000; c.readTimeout = 8000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "SeBPlayer/2.3.3")
        if (c.responseCode !in 200..299) return@runCatching null
        val bytes = c.inputStream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf); if (n < 0) break
                if (out.size() + n > 1_500_000) throw Exception("cover too large")
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
        decodeSampled(bytes, 360)
    } finally { c.disconnect() }
}.getOrNull()

/** Download a media file: timeouts, .tmp then rename, tmp deleted on failure. */
private fun downloadFileAtomic(url: String, out: File) {
    out.parentFile?.mkdirs()
    val tmp = File(out.absolutePath + ".tmp")
    try {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000; c.readTimeout = 30000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "SeBPlayer/2.3.3")
            if (c.responseCode !in 200..299) throw Exception("HTTP ${c.responseCode}")
            c.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
        } finally { c.disconnect() }
        if (!tmp.renameTo(out)) { tmp.copyTo(out, overwrite = true); tmp.delete() }
    } catch (e: Exception) { tmp.delete(); throw e }
}

@Composable
fun CoverArt(url: String, title: String, modifier: Modifier = Modifier,
             exactOnly: Boolean = false) {
    val ctx = LocalContext.current
    // v2.5.0 poisoned the artwork cache: searching iTunes for the
    // fallback title "Download" cached a blue-arrow app icon under
    // that key, and v2.5.1 kept serving it from disk. Versioned keys
    // abandon every poisoned entry; exactOnly also rejects iTunes
    // (mzstatic) artwork outright — it can only be a substitute.
    val effectiveUrl = if (exactOnly && url.contains("mzstatic.com"))
        "" else url
    val cacheKey = "v2|" + effectiveUrl.ifBlank { title }
    var bmp by remember(url, title) { mutableStateOf(CoverCache.cache.get(cacheKey)) }
    LaunchedEffect(url, title) {
        if (bmp == null) {
            val failedAt = CoverCache.failures[cacheKey]
            if (failedAt != null &&
                System.currentTimeMillis() - failedAt < 10 * 60_000L) return@LaunchedEffect
            bmp = withContext(Dispatchers.IO) {
                CoverCache.gate.withPermit {
                    runCatching {
                        val dir = java.io.File(ctx.filesDir, "artwork").apply { mkdirs() }
                        val disk = java.io.File(dir, java.security.MessageDigest.getInstance("SHA-256")
                            .digest(("v2|" + effectiveUrl + "|" + title).toByteArray())
                            .joinToString("") { "%02x".format(it) }.take(24) + ".jpg")
                        if (effectiveUrl.startsWith("http") && disk.exists())
                            Avatar.load(disk, 360)?.let {
                                CoverCache.cache.put(cacheKey, it)
                                CoverCache.failures.remove(cacheKey)
                                return@runCatching it }
                        // 1) Given URL FIRST.
                        var found: Bitmap? = if (effectiveUrl.startsWith("http"))
                            downloadCover(effectiveUrl) else null
                        // 2) iTunes search only if URL blank/failed.
                        // exactOnly (download sheet): never substitute
                        // unrelated artwork — searching the fallback
                        // title "Download" returned a blue-arrow app
                        // icon instead of the video thumbnail.
                        if (found == null && !exactOnly) {
                            for (media in listOf("podcast", "audiobook", "music")) {
                                val candidates = runCatching {
                                    val q = URLEncoder.encode(title, "UTF-8")
                                    val json = httpTextTimeout(
                                        "https://itunes.apple.com/search?term=$q&media=$media&limit=3")
                                    val res = JSONObject(json).optJSONArray("results")
                                    (0 until (res?.length() ?: 0)).mapNotNull { i ->
                                        res?.optJSONObject(i)?.optString("artworkUrl100")
                                            ?.replace("100x100", "600x600")
                                            ?.takeIf { it.startsWith("http") }
                                    }
                                }.getOrDefault(emptyList())
                                for (candidate in candidates.distinct()) {
                                    found = downloadCover(candidate)
                                    if (found != null) break
                                }
                                if (found != null) break
                            }
                        }
                        val foundBmp = found
                        if (foundBmp == null) {
                            CoverCache.failures[cacheKey] = System.currentTimeMillis()
                        } else {
                            CoverCache.failures.remove(cacheKey)
                            CoverCache.cache.put(cacheKey, foundBmp)
                            runCatching {
                                val tmp = java.io.File(disk.absolutePath + ".tmp")
                                tmp.outputStream().use {
                                    foundBmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }
                                if (!tmp.renameTo(disk)) tmp.delete()
                            }
                        }
                        found
                    }.getOrNull()
                }
            }
        }
    }
    Box(modifier.background(Amber.copy(alpha = 0.13f)), contentAlignment = Alignment.Center) {
        val b = bmp
        when {
            b != null -> Image(b.asImageBitmap(), null, Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop)
            // Download sheet with truly no thumbnail: clean SeB
            // placeholder (gold on dark), never a substitute icon.
            exactOnly -> Box(Modifier.fillMaxSize()
                .background(Color(0xFF17171B)),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.PlayCircle, null, tint = Amber,
                    modifier = Modifier.size(34.dp))
            }
            else -> GeneratedCover(title, Modifier.fillMaxSize())
        }
    }
}

// ------------------------------------------------------------------- UI --

@Composable
fun PodcastsSection(query: String, onStatus: (String) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf<List<PodcastShow>>(emptyList()) }
    var subs by remember { mutableStateOf(PodcastStore.subscriptions(ctx)) }
    var openShow by remember { mutableStateOf<PodcastShow?>(null) }
    var feed by remember { mutableStateOf<PodcastFeed?>(null) }
    var busy by remember { mutableStateOf(false) }
    var showRss by remember { mutableStateOf(false) }
    var feedInput by remember { mutableStateOf("") }
    var seasonFilter by remember { mutableStateOf<Int?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var showAllCats by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        PodcastAlerts.schedule(ctx)
        PodcastAlerts.checkNow(ctx)
        // Recent & popular first: load Arabic + world picks immediately.
        // Offline: skip the fetch entirely (no spinner hang) —
        // subscriptions below still show and downloaded episodes play.
        if (!Offline.isOnline(ctx)) {
            onStatus("You are offline. Your subscriptions are below; " +
                "downloaded episodes still play. Search needs internet.")
        } else if (results.isEmpty()) {
            busy = true
            scope.launch {
                val found = mutableListOf<PodcastShow>()
                for ((term, country) in listOf("بودكاست" to "EG", "الدحيح" to "EG",
                        "podcast" to "US")) {
                    runCatching { found += searchPodcasts(term, country) }
                }
                results = found.distinctBy { it.feedUrl }.take(36)
                busy = false
            }
        }
    }

    fun search(term: String, country: String) {
        if (term.isBlank()) return
        if (!Offline.isOnline(ctx)) {
            onStatus("You are offline — podcast search needs internet. " +
                "Your subscriptions and downloads still work.")
            return
        }
        busy = true; openShow = null; feed = null
        scope.launch {
            try {
                results = searchPodcasts(term, country).take(36)
                onStatus(if (results.isEmpty()) "No podcasts found for \"$term\""
                         else "${results.size} podcasts found")
            } catch (e: Exception) { onStatus("Podcast search failed — check connection") }
            busy = false
        }
    }
    fun open(show: PodcastShow) {
        openShow = show; feed = null; seasonFilter = null
        if (!Offline.isOnline(ctx)) {
            busy = false
            onStatus("You are offline — episodes need internet to load. " +
                "Downloaded episodes still play from Audiobooks.")
            return
        }
        busy = true
        scope.launch {
            try {
                val f = fetchFeed(show.feedUrl)
                feed = f
                val merged = show.copy(
                    title = f.title.ifBlank { show.title },
                    author = f.author.ifBlank { show.author },
                    artwork = f.artwork.ifBlank { show.artwork },
                    description = f.description.ifBlank { show.description },
                    episodes = f.episodes.size)
                openShow = merged
                PodcastStore.updateMeta(ctx, merged)
                subs = PodcastStore.subscriptions(ctx)
                onStatus("${merged.title}: ${f.episodes.size} episodes")
            } catch (e: Exception) { onStatus("Could not load this podcast feed") }
            busy = false
        }
    }
    fun toggleSub(show: PodcastShow) {
        val now = PodcastStore.toggle(ctx, show)
        subs = PodcastStore.subscriptions(ctx)
        onStatus(if (now) "Subscribed — new episodes will notify you"
                 else "Unsubscribed from ${show.title}")
        if (now) PodcastAlerts.checkNow(ctx) // seeds silently
    }

    val show = openShow
    if (show != null) {
        PodcastDetail(
            show = show, feed = feed, busy = busy,
            subscribed = PodcastStore.isSubscribed(ctx, show.feedUrl),
            seasonFilter = seasonFilter,
            onSeason = { seasonFilter = it },
            onBack = { openShow = null; feed = null },
            onToggleSub = { toggleSub(show) },
            onStatus = onStatus,
            tick = tick, onTick = { tick++ }
        )
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                SebFitText("Podcasts", 17.sp, color = TextMain,
                    fontWeight = FontWeight.SemiBold, maxLines = 1)
                SebFitText(
                    if (subs.isEmpty()) "Search or paste an RSS link"
                    else "${subs.size} subscriptions",
                    12.sp, color = TextMuted, maxLines = 1)
            }
            if (busy) SebLoading(size = 20.dp)
            IconButton(onClick = { showRss = !showRss }) {
                Icon(Icons.Outlined.RssFeed, "Paste RSS link", tint = Amber)
            }
        }
        val cats = listOf(
            "الدحيح" to "EG", "بودكاست عربي" to "EG", "قصص" to "EG",
            "تاريخ" to "EG", "دين" to "EG", "رياضة" to "EG", "سينما" to "EG",
            "Comedy" to "US", "Science" to "US", "History" to "US",
            "True Crime" to "US", "Business" to "US", "Technology" to "US",
            "Kids stories" to "US", "News" to "US", "Health" to "US",
            "Education" to "US", "Fiction" to "US", "Sports" to "US",
            "Music" to "US", "Society" to "US")
        // code150: calm discovery — 8 small categories first,
        // the rest behind Show more (was 21 huge chips / 6 rows).
        SebChipFlow {
            (if (showAllCats) cats else cats.take(8)).forEach { (label, country) ->
                FilterChip(selected = false, onClick = { search(label, country) },
                    modifier = Modifier.height(36.dp),
                    label = { SebChipLabel(label, 12.5.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        labelColor = Amber, containerColor = Card))
            }
            FilterChip(selected = showAllCats,
                onClick = { showAllCats = !showAllCats },
                modifier = Modifier.height(36.dp),
                label = { SebChipLabel(
                    if (showAllCats) "Show less" else "Show more", 12.5.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    labelColor = TextMain, containerColor = Card,
                    selectedContainerColor = Amber,
                    selectedLabelColor = Color.Black))
        }
        if (query.isNotBlank()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { search(query, "EG") }, enabled = !busy,
                modifier = Modifier.heightIn(min = 48.dp).weight(1f).height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color.Black)) {
                SebLabel("Search Arabic", fontSize = 13.5.sp) }
            Button(onClick = { search(query, "US") }, enabled = query.isNotBlank() && !busy,
                modifier = Modifier.heightIn(min = 48.dp).weight(1f).height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color.Black)) {
                SebLabel("Search world", fontSize = 13.5.sp) }
        }
        if (showRss) Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(feedInput, { feedInput = it }, singleLine = true,
                placeholder = { Text("Paste podcast RSS link…", color = TextMuted) },
                modifier = Modifier.weight(1f),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Amber,
                    unfocusedBorderColor = TextMuted, focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain))
            Button(onClick = {
                open(PodcastShow("Podcast feed", "", feedInput.trim()))
                feedInput = ""; showRss = false
            }, enabled = feedInput.startsWith("http"),
                modifier = Modifier.heightIn(min = 48.dp).height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color.Black)) {
                SebLabel("Open", fontSize = 13.5.sp) }
        }
        if (subs.isNotEmpty()) {
            Text("Your subscriptions", color = Amber, fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold)
            ShowGrid(subs) { open(it) }
        }
        if (results.isNotEmpty()) {
            Text("Recent & popular", color = Amber, fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold)
            ShowGrid(results) { open(it) }
        }
        if (subs.isEmpty() && results.isEmpty() && !busy) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(Card).border(1.dp, GoldBorder, RoundedCornerShape(18.dp))
                .padding(16.dp)) {
                Icon(if (Offline.isOnline(ctx)) Icons.Outlined.Podcasts
                    else Icons.Outlined.CloudOff, null, tint = Amber,
                    modifier = Modifier.size(26.dp))
                Spacer(Modifier.height(8.dp))
                Text(if (Offline.isOnline(ctx))
                    "Pick a category above, or search by name. Subscribe " +
                        "to a show and SeB will notify you about new episodes."
                    else "You are offline, so podcast search is paused. " +
                        "Reconnect and pick a category — downloaded " +
                        "episodes still play from Audiobooks.",
                    color = TextMuted, fontSize = 13.sp, lineHeight = 18.sp)
            }
        }
    }
}

@Composable
private fun ShowGrid(shows: List<PodcastShow>, onOpen: (PodcastShow) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        shows.chunked(3).forEach { row ->
            Row(Modifier.height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { show ->
                    Column(Modifier.weight(1f).fillMaxHeight()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onOpen(show) }) {
                        CoverArt(show.artwork, show.title,
                            Modifier.fillMaxWidth().aspectRatio(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .border(1.dp, GoldBorder, RoundedCornerShape(16.dp)))
                        Spacer(Modifier.height(6.dp))
                        Text(show.title, color = TextMain, fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = 2,
                            overflow = TextOverflow.Ellipsis, lineHeight = 16.sp,
                            modifier = Modifier.fillMaxWidth().height(32.dp))
                        Text(listOf(show.author,
                            if (show.episodes > 0) "${show.episodes} ep." else "")
                            .filter { it.isNotBlank() }.joinToString(" · "),
                            color = TextMuted, fontSize = 12.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun PodcastDetail(
    show: PodcastShow, feed: PodcastFeed?, busy: Boolean, subscribed: Boolean,
    seasonFilter: Int?, onSeason: (Int?) -> Unit, onBack: () -> Unit,
    onToggleSub: () -> Unit, onStatus: (String) -> Unit,
    tick: Int, onTick: () -> Unit
) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val episodes = feed?.episodes ?: emptyList()
    val seasons = episodes.mapNotNull { it.season }.distinct().sorted()
    val shown = if (seasonFilter == null) episodes
        else episodes.filter { it.season == seasonFilter }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back to podcasts", tint = TextMain) }
            Text("Podcast", color = TextMuted, fontSize = 13.sp)
        }
        Row {
            CoverArt(show.artwork, show.title,
                Modifier.size(112.dp).clip(RoundedCornerShape(18.dp))
                    .border(1.dp, GoldBorder, RoundedCornerShape(18.dp)))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(show.title, style = SebSpecType.rowName,
                    color = TextMain, lineHeight = 24.sp,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (show.author.isNotBlank()) Text(show.author, color = Amber,
                    fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOf(show.genre,
                    if (episodes.isNotEmpty()) "${episodes.size} episodes"
                    else if (show.episodes > 0) "${show.episodes} episodes" else "",
                    if (seasons.isNotEmpty()) "${seasons.size} season" +
                        if (seasons.size == 1) "" else "s" else "")
                    .filter { it.isNotBlank() }.joinToString(" · "),
                    color = TextMuted, fontSize = 12.sp)
                Spacer(Modifier.height(10.dp))
                Button(onClick = onToggleSub,
                    modifier = Modifier.heightIn(min = 48.dp).height(44.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (subscribed) Card else Amber,
                        contentColor = if (subscribed) Amber else Color.Black),
                    shape = RoundedCornerShape(12.dp)) {
                    Icon(if (subscribed) Icons.Outlined.Check else Icons.Outlined.Add,
                        null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(5.dp))
                    SebLabel(if (subscribed) "Subscribed" else "Subscribe",
                        fontSize = 13.sp)
                }
            }
        }
        if (show.description.isNotBlank()) {
            // Shared collapsed prose: toggle only when it really
            // overflows (old block always showed "More", even for
            // one-line descriptions, with a tiny label target).
            SebExpandableText(show.description,
                Modifier.fillMaxWidth(), collapsedLines = 3,
                lineHeight = 18.sp)
        }
        if (busy) Row(verticalAlignment = Alignment.CenterVertically) {
            SebLoading(size = 20.dp)
            Spacer(Modifier.width(10.dp))
            Text("Loading episodes…", color = TextMuted, fontSize = 13.sp)
        }
        if (seasons.size > 1) SebChipFlow {
            FilterChip(modifier = Modifier.heightIn(min = 48.dp), selected = seasonFilter == null, onClick = { onSeason(null) },
                label = { SebChipLabel("All seasons", 13.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Amber, selectedLabelColor = Color.Black,
                    labelColor = TextMuted, containerColor = Card))
            seasons.forEach { s ->
                FilterChip(modifier = Modifier.heightIn(min = 48.dp), selected = seasonFilter == s, onClick = { onSeason(s) },
                    label = { SebChipLabel("Season $s", 13.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Amber, selectedLabelColor = Color.Black,
                        labelColor = TextMuted, containerColor = Card))
            }
        }
        shown.take(100).forEach { ep ->
            EpisodeRow(show, ep, tick, onStatus, onTick)
        }
        if (shown.size > 100) Text(
            "Showing first 100 of ${shown.size} episodes",
            color = TextMuted, fontSize = 12.sp)
        if (!busy && feed != null && shown.isEmpty())
            Text("No episodes in this feed.", color = TextMuted, fontSize = 13.sp)
    }
}

@Composable
private fun EpisodeRow(
    show: PodcastShow, ep: Episode, tick: Int,
    onStatus: (String) -> Unit, onTick: () -> Unit
) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var busy by remember(ep.audioUrl) { mutableStateOf(false) }
    val downloaded = remember(ep.audioUrl, tick) {
        // v2.7.1 (audit): same-title episodes overwrote each other.
        File(ctx.filesDir, "podcasts/${sanitize(show.title)}/" +
            "${sanitize(ep.title)}-" +
            "${Integer.toHexString(ep.audioUrl.hashCode())}.mp3")
    }
    val isDownloaded = downloaded.exists()
    val resumeAt = remember(ep.audioUrl, tick) { LongFormStore.resume(ctx, ep.id) }
    val progress = if (ep.durationMs > 0 && resumeAt > 0)
        (resumeAt.toFloat() / ep.durationMs).coerceIn(0f, 1f) else 0f
    val isCurrent = MusicPlayer.current?.id == ep.id

    Column(Modifier.fillMaxWidth()
        .clip(RoundedCornerShape(SebSpec.RadiusRow))
        .background(SebSpec.RowFill)
        .border(1.dp, if (isCurrent) SebSpec.AccentActive
            else SebSpec.RowBorder,
            RoundedCornerShape(SebSpec.RadiusRow))
        .padding(horizontal = 12.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(Amber)
                .border(1.dp, Color.Black.copy(alpha = 0.35f), CircleShape)
                .clickable {
                    if (!isDownloaded && !Offline.isOnline(ctx)) {
                        onStatus("You are offline — this episode is not " +
                            "downloaded yet. Downloaded episodes still play.")
                        return@clickable
                    }
                    val uri = if (isDownloaded) Uri.fromFile(downloaded)
                              else Uri.parse(ep.audioUrl)
                    MusicPlayer.play(ctx, Song(ep.id, ep.title, show.title,
                        "Podcast", ep.durationMs, uri, "podcast",
                        artworkUrl = ep.image.ifBlank { show.artwork }))
                    onStatus(if (isDownloaded) "Playing downloaded episode"
                             else "Streaming episode…")
                }, contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.PlayArrow, "Play episode",
                    tint = SebSpec.OnAccent, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(ep.title, style = SebSpecType.rowName,
                    color = TextMain, fontSize = 15.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, lineHeight = 19.sp)
                Text(listOf(
                    if (ep.season != null && ep.episodeNo != null)
                        "S${ep.season} E${ep.episodeNo}" else "",
                    ep.date,
                    if (ep.durationMs > 0) fmtTime(ep.durationMs) else "",
                    if (isDownloaded) "Downloaded ✓" else "",
                    if (resumeAt > 5_000) "Resume ${fmtTime(resumeAt)}" else "")
                    .filter { it.isNotBlank() }.joinToString(" · "),
                    style = SebSpecType.rowMeta, color = TextMuted,
                    fontSize = 12.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            if (busy) SebLoading(size = 20.dp)
            else if (!isDownloaded) IconButton(onClick = {
                if (!Offline.isOnline(ctx)) {
                    onStatus("You are offline — reconnect to download " +
                        "this episode, then tap download again.")
                    return@IconButton
                }
                Achievements.ensureSeeded(ctx)
                busy = true
                scope.launch {
                    onStatus(withContext(Dispatchers.IO) {
                        try {
                            downloadFileAtomic(ep.audioUrl, downloaded)
                            Achievements.recordDownload(ctx,
                                "podfile:" + downloaded.absolutePath)
                            "Episode downloaded ✓ offline in Audiobooks"
                        } catch (e: Exception) { "Episode download failed" }
                    })
                    busy = false; onTick()
                }
            }) { Icon(Icons.Outlined.Download, "Download episode", tint = Amber) }
            else Icon(Icons.Outlined.DownloadDone, "Downloaded", tint = Amber,
                modifier = Modifier.size(20.dp))
        }
        if (ep.description.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            SebExpandableText(ep.description,
                Modifier.padding(start = 53.dp), collapsedLines = 2,
                fontSize = 12.sp, lineHeight = 16.sp)
        }
        if (progress > 0f) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(progress = { progress },
                modifier = Modifier.fillMaxWidth().height(4.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = Amber, trackColor = Bg)
        }
    }
}

// -------------------------------------------------------------- audiobooks --

data class OnlineBook(val id: String, val title: String, val author: String,
                      val desc: String, val language: String)
data class OnlineChapter(val name: String, val url: String, val length: String)

@Composable
fun OnlineAudiobooks(query: String, onStatus: (String) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var lang by remember { mutableStateOf("Arabic") }
    var category by remember { mutableStateOf("All") }
    var recentFirst by remember { mutableStateOf(false) }
    var books by remember { mutableStateOf<List<OnlineBook>>(emptyList()) }
    var total by remember { mutableIntStateOf(0) }
    var page by remember { mutableIntStateOf(1) }
    var busy by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<OnlineBook?>(null) }
    var chapters by remember { mutableStateOf<List<OnlineChapter>>(emptyList()) }
    val languages = listOf("Arabic", "English", "French", "Spanish",
        "German", "Italian", "Portuguese", "Russian", "All")
    val genres = listOf("All", "Stories", "Novels", "Mystery",
        "Science fiction", "History", "Children", "Poetry", "Adventure",
        "Romance", "Philosophy", "Religion", "Biography", "Fantasy",
        "Horror", "Comedy", "Drama", "Classics")

    fun creatorText(d: JSONObject): String {
        val raw = d.opt("creator") ?: return ""
        return when (raw) {
            is JSONArray -> (0 until raw.length())
                .map { raw.optString(it).trim() }
                .filter { it.isNotBlank() }.distinct()
                .joinToString(" · ")
            else -> raw.toString().trim()
                .removeSurrounding("[", "]").replace("\"", "")
        }
    }

    var searchGen by remember { mutableIntStateOf(0) }
    fun search(loadPage: Int, append: Boolean) {
        if (!Offline.isOnline(ctx)) {
            busy = false
            onStatus("You are offline — the online library needs " +
                "internet. Your audiobooks below still play.")
            return
        }
        val gen = ++searchGen
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching {
                val code = when (lang) {
                    "Arabic" -> "ara"; "English" -> "eng"; "French" -> "fre"
                    "Spanish" -> "spa"; "German" -> "ger"; "Italian" -> "ita"
                    "Portuguese" -> "por"; "Russian" -> "rus"; else -> ""
                }
                // LibriVox alone has only 4 Arabic books; widen to the
                // Archive's audio-book/poetry (+ religion for Arabic)
                // collections so the catalog is actually large.
                val collections = if (lang == "Arabic")
                    "(collection:librivoxaudio OR collection:audio_bookspoetry" +
                        " OR collection:audio_religion)"
                else "(collection:librivoxaudio OR collection:audio_bookspoetry)"
                val q = buildString {
                    append("$collections AND mediatype:audio")
                    if (code.isNotBlank()) append(" AND language:$code")
                    if (category != "All")
                        append(" AND subject:(${category.lowercase()})")
                    if (query.isNotBlank())
                        append(" AND (title:($query) OR creator:($query)" +
                            " OR description:($query))")
                }
                val url = "https://archive.org/advancedsearch.php?q=" +
                    URLEncoder.encode(q, "UTF-8") +
                    "&fl[]=identifier&fl[]=title&fl[]=creator" +
                    "&fl[]=description&fl[]=language" +
                    "&sort[]=" + (if (recentFirst) "publicdate+desc"
                                  else "downloads+desc") +
                    "&rows=36&page=$loadPage&output=json"
                val resp = JSONObject(httpText(url)).optJSONObject("response")
                val docs = resp?.optJSONArray("docs") ?: JSONArray()
                val found = (0 until docs.length()).mapNotNull { i ->
                    val d = docs.optJSONObject(i) ?: return@mapNotNull null
                    OnlineBook(d.optString("identifier"), d.optString("title"),
                        creatorText(d), d.optString("description")
                            .replace(Regex("<[^>]+>"), " ").trim(),
                        d.optString("language"))
                }.filter { it.id.isNotBlank() && it.title.isNotBlank() }
                found to (resp?.optInt("numFound") ?: found.size)
            }.getOrDefault(emptyList<OnlineBook>() to 0) }
            if (gen != searchGen) return@launch
            if (result.first.isNotEmpty() || !append) {
                books = if (append)
                    (books + result.first).distinctBy { it.id } else result.first
                if (result.second > 0) total = result.second
                page = loadPage
            }
            busy = false
            if (books.isEmpty())
                onStatus("No online audiobooks found — check connection")
        }
    }
    LaunchedEffect(lang, category, recentFirst, query) { search(1, false) }
    Text("Online library — free & legal",
        style = SebSpecType.rowName, color = TextMain, fontSize = 17.sp)
    Text("LibriVox + Internet Archive audiobooks. " +
        if (total > 0) "%,d books in this view — load more below.".format(total)
        else "Search above, pick a language, stream or download chapters.",
        color = TextMuted, fontSize = 13.sp)
    // ONE elegant filter row: Language / Genre / Sort dropdown pills.
    var langMenu by remember { mutableStateOf(false) }
    var genreMenu by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box {
            FilterChip(selected = true, onClick = { langMenu = true },
                modifier = Modifier.heightIn(min = 48.dp).heightIn(min = 48.dp),
                label = { Row(verticalAlignment = Alignment.CenterVertically) {
                    SebChipLabel(lang, 13.sp)
                    Icon(Icons.Outlined.ExpandMore, null,
                        modifier = Modifier.size(16.dp)) } },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Amber,
                    selectedLabelColor = Color.Black))
            DropdownMenu(expanded = langMenu,
                onDismissRequest = { langMenu = false }) {
                languages.forEach { l ->
                    DropdownMenuItem(text = { Text(l) }, onClick = {
                        lang = l; langMenu = false })
                }
            }
        }
        Box {
            FilterChip(selected = category != "All",
                onClick = { genreMenu = true },
                modifier = Modifier.heightIn(min = 48.dp).heightIn(min = 48.dp),
                label = { Row(verticalAlignment = Alignment.CenterVertically) {
                    SebChipLabel(if (category == "All") "Genre"
                        else category, 13.sp)
                    Icon(Icons.Outlined.ExpandMore, null,
                        modifier = Modifier.size(16.dp)) } },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = Amber,
                    selectedLabelColor = Color.Black,
                    labelColor = TextMuted, containerColor = Card))
            DropdownMenu(expanded = genreMenu,
                onDismissRequest = { genreMenu = false }) {
                genres.forEach { c ->
                    DropdownMenuItem(text = { Text(c) }, onClick = {
                        category = c; genreMenu = false })
                }
            }
        }
        FilterChip(selected = recentFirst,
            onClick = { recentFirst = !recentFirst },
            modifier = Modifier.heightIn(min = 48.dp).heightIn(min = 48.dp),
            label = { SebChipLabel(if (recentFirst) "Recent"
                else "Popular", 13.sp) },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = Amber,
                selectedLabelColor = Color.Black,
                labelColor = TextMuted, containerColor = Card))
        if (busy) SebLoading(size = 20.dp)
    }
    if (books.isEmpty() && !busy) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(Card).border(1.dp, GoldBorder, RoundedCornerShape(18.dp))
            .padding(16.dp)) {
            Icon(if (Offline.isOnline(ctx)) Icons.Outlined.MenuBook
                else Icons.Outlined.CloudOff, null, tint = Amber,
                modifier = Modifier.size(26.dp))
            Spacer(Modifier.height(8.dp))
            Text(if (Offline.isOnline(ctx))
                "No online audiobooks in this view — try another " +
                    "language or genre, or search above."
                else "You are offline, so the online library is paused. " +
                    "Your audiobooks below still play — reconnect " +
                    "and tap Retry.",
                color = TextMuted, fontSize = 13.sp, lineHeight = 18.sp)
            Spacer(Modifier.height(10.dp))
            Button(onClick = { search(1, false) },
                modifier = Modifier.heightIn(min = 48.dp).height(44.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Amber, contentColor = Color.Black)) {
                Icon(Icons.Outlined.Refresh, null,
                    modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(7.dp))
                SebLabel("Retry", fontSize = 13.5.sp)
            }
        }
    }
    books.chunked(3).forEach { row ->
        Row(Modifier.height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { book ->
                Column(Modifier.weight(1f).fillMaxHeight()
                    .clip(RoundedCornerShape(16.dp)).clickable {
                    open = if (open?.id == book.id) null else book
                    chapters = emptyList()
                    if (open != null) scope.launch {
                        chapters = withContext(Dispatchers.IO) { runCatching {
                            val meta = JSONObject(httpText(
                                "https://archive.org/metadata/${book.id}"))
                            val files = meta.optJSONArray("files") ?: JSONArray()
                            (0 until files.length()).mapNotNull { i ->
                                val f = files.optJSONObject(i)
                                    ?: return@mapNotNull null
                                val name = f.optString("name")
                                if (!name.endsWith(".mp3", true) &&
                                    !name.endsWith(".m4a", true) &&
                                    !name.endsWith(".ogg", true)) null
                                else OnlineChapter(
                                    name.substringBeforeLast('.')
                                        .replace('_', ' '),
                                    "https://archive.org/download/${book.id}/" +
                                        URLEncoder.encode(name, "UTF-8")
                                            .replace("+", "%20"),
                                    f.optString("length"))
                            }
                        }.getOrDefault(emptyList()) }
                    }
                }) {
                    Box(Modifier.fillMaxWidth().aspectRatio(1f)
                        .clip(RoundedCornerShape(16.dp)).background(Card)
                        .border(1.dp, if (open?.id == book.id) Amber
                            else GoldBorder, RoundedCornerShape(16.dp))) {
                        CoverArt("https://archive.org/services/img/${book.id}",
                            book.title, Modifier.fillMaxSize())
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(book.title, color = TextMain, fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, lineHeight = 16.sp,
                        modifier = Modifier.fillMaxWidth().height(32.dp))
                    if (book.author.isNotBlank()) Text(book.author,
                        color = TextMuted, fontSize = 12.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    if (books.isNotEmpty() && books.size < total) {
        Button(onClick = { search(page + 1, true) }, enabled = !busy,
            modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Amber, contentColor = Color.Black)) {
            if (busy) SebLoading(size = 18.dp,
                color = Color.Black, showTrack = false)
            else SebLabel(
                "Load more books (${books.size} of %,d)".format(total),
                fontSize = 13.5.sp)
        }
    }
    open?.let { book ->
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Card)
            .border(1.dp, GoldBorder, RoundedCornerShape(18.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(book.title, color = TextMain, fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold)
            Text(book.author + if (book.language.isNotBlank()) " · ${book.language}" else "",
                color = TextMuted, fontSize = 12.sp)
            if (book.desc.isNotBlank()) SebExpandableText(book.desc,
                collapsedLines = 3)
            if (chapters.isEmpty()) Row(
                verticalAlignment = Alignment.CenterVertically) {
                if (Offline.isOnline(ctx)) {
                    SebLoading(size = 18.dp); Spacer(Modifier.width(9.dp))
                    Text("Loading chapters…", color = TextMuted, fontSize = 13.sp)
                } else Text("You are offline — chapters need internet. " +
                    "Reconnect and tap the book again.",
                    color = Amber, fontSize = 13.sp, lineHeight = 18.sp)
            }
            chapters.forEachIndexed { i, ch ->
                val song = Song(-(book.id + ch.url).hashCode().toLong(),
                    ch.name, book.author.ifBlank { "LibriVox" }, book.title, 0,
                    Uri.parse(ch.url), "audiobook",
                    artworkUrl = "https://archive.org/services/img/${book.id}")
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        if (!Offline.isOnline(ctx)) {
                            onStatus("You are offline — this chapter " +
                                "streams online. Downloaded chapters " +
                                "in Your audiobooks still play.")
                            return@IconButton
                        }
                        val queue = chapters.map { c -> Song(
                            -(book.id + c.url).hashCode().toLong(), c.name,
                            book.author.ifBlank { "LibriVox" }, book.title, 0,
                            Uri.parse(c.url), "audiobook",
                            artworkUrl = "https://archive.org/services/img/${book.id}") }
                        MusicPlayer.play(ctx, queue[i], queue)
                        onStatus("Playing chapter ${i + 1}")
                    }) { Icon(Icons.Outlined.PlayArrow, "Play chapter", tint = Amber) }
                    Column(Modifier.weight(1f)) {
                        Text("${i + 1}. ${ch.name}", color = TextMain, fontSize = 13.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (ch.length.isNotBlank()) Text(ch.length, color = TextMuted,
                            fontSize = 12.sp)
                    }
                    IconButton(onClick = {
                        if (!Offline.isOnline(ctx)) {
                            onStatus("You are offline — reconnect to " +
                                "download this chapter, then tap again.")
                            return@IconButton
                        }
                        scope.launch { onStatus(withContext(Dispatchers.IO) {
                            runCatching {
                                val dir = File(ctx.filesDir,
                                    "podcasts/" + SafePaths.fileName(book.title, "audiobook", 60))
                                    .apply { mkdirs() }
                                val out = SafePaths.child(dir,
                                    SafePaths.fileName(ch.name, "chapter", 80) + ".mp3",
                                    "chapter.mp3")
                                downloadFileAtomic(ch.url, out)
                                Achievements.recordDownload(ctx, "book:" + out.absolutePath)
                                "Chapter downloaded ✓ in Your audiobooks"
                            }.getOrDefault("Chapter download failed")
                        }) }
                    }) { Icon(Icons.Outlined.Download, "Download chapter", tint = Amber) }
                }
            }
        }
    }
}



@Composable
fun AudiobooksSection(songs: List<Song>, query: String = "", onStatus: (String) -> Unit) {
    val ctx = LocalContext.current
    val books = remember(songs) {
        songs.filter { it.kind == "audiobook" || it.kind == "podcast" }
            .distinctBy { it.uri.toString() }
            .groupBy { it.album.ifBlank { it.artist } }
            .mapValues { (_, parts) -> parts.sortedBy { it.title } }
            .toList().sortedBy { it.first.lowercase() }
    }
    var openBook by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OnlineAudiobooks(query, onStatus)
        Text("Your audiobooks", style = SebSpecType.rowName,
            color = TextMain, fontSize = 17.sp)
        if (books.isEmpty())
            SebSpecEmptyState(
                title = "No audiobooks yet",
                body = "Long audio files (20+ min) on your device, " +
                    "or podcast episodes you download, will appear here.",
                counter = "0 audiobooks",
                icon = Icons.Outlined.Headphones,
                modifier = Modifier.fillMaxWidth())
        // Cover grid
        books.take(24).chunked(3).forEach { row ->
            Row(Modifier.height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { (book, parts) ->
                    val totalMs = parts.sumOf { it.durationMs }
                    val listenedMs = parts.sumOf {
                        LongFormStore.resume(ctx, it.id).coerceAtMost(it.durationMs) }
                    Column(Modifier.weight(1f).fillMaxHeight()
                        .clip(RoundedCornerShape(16.dp)).clickable {
                        openBook = if (openBook == book) null else book
                    }) {
                        Box(Modifier.fillMaxWidth().aspectRatio(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Amber.copy(alpha = 0.13f))
                            .border(1.dp,
                                if (openBook == book) Amber else GoldBorder,
                                RoundedCornerShape(16.dp)),
                            contentAlignment = Alignment.Center) {
                            SongArtwork(parts.firstOrNull(), Modifier.fillMaxSize(), book)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(book, color = TextMain, fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = 2,
                            overflow = TextOverflow.Ellipsis, lineHeight = 16.sp,
                            modifier = Modifier.fillMaxWidth().height(32.dp))
                        Text("${parts.size} part${if (parts.size == 1) "" else "s"}" +
                            if (totalMs > 0) " · ${fmtTime(totalMs)}" else "",
                            color = TextMuted, fontSize = 12.sp, maxLines = 1)
                        if (totalMs > 0 && listenedMs > 0) {
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(
                                progress = { (listenedMs.toFloat() / totalMs)
                                    .coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(4.dp)
                                    .clip(RoundedCornerShape(2.dp)),
                                color = Amber, trackColor = Card)
                        }
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        // Detail for the open book
        val open = books.firstOrNull { it.first == openBook }
        if (open != null) {
            val (book, parts) = open
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(Card).border(1.dp, GoldBorder, RoundedCornerShape(18.dp))
                .padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(book, color = TextMain, fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold)
                Text(listOf(parts.firstOrNull()?.artist ?: "",
                    "${parts.size} parts",
                    if (parts.sumOf { it.durationMs } > 0)
                        fmtTime(parts.sumOf { it.durationMs }) + " total" else "")
                    .filter { it.isNotBlank() }.joinToString(" · "),
                    color = TextMuted, fontSize = 12.sp)
                parts.forEachIndexed { i, part ->
                    AudiobookPartRow(part, parts, i, onStatus)
                }
            }
        }
    }
}

@Composable
private fun AudiobookPartRow(
    part: Song, parts: List<Song>, index: Int, onStatus: (String) -> Unit
) {
    val ctx = LocalContext.current
    val resumeAt = remember(part.id) { LongFormStore.resume(ctx, part.id) }
    var chapters by remember(part.id) { mutableStateOf(Chapters.cached(part.uri)) }
    var showChapters by remember(part.id) { mutableStateOf(false) }
    LaunchedEffect(part.id) {
        if (chapters == null) chapters = withContext(Dispatchers.IO) {
            Chapters.load(ctx, part.uri) }
    }
    val progress = if (part.durationMs > 0 && resumeAt > 0)
        (resumeAt.toFloat() / part.durationMs).coerceIn(0f, 1f) else 0f

    Column {
        Row(Modifier.fillMaxWidth().clickable {
            MusicPlayer.play(ctx, part, parts)
            onStatus(if (resumeAt > 5_000)
                "Resuming part ${index + 1} at ${fmtTime(resumeAt)}"
                else "Playing part ${index + 1}")
        }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.PlayArrow, "Play part", tint = Amber,
                modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("${index + 1}. ${part.title}",
                    style = SebSpecType.rowName, color = TextMain,
                    fontSize = 15.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Text(listOf(
                    if (resumeAt > 5_000) "Resume at ${fmtTime(resumeAt)}" else "",
                    if (!chapters.isNullOrEmpty()) "${chapters!!.size} chapters" else "")
                    .filter { it.isNotBlank() }.joinToString(" · "),
                    color = Amber, fontSize = 12.sp, maxLines = 1)
            }
            if (part.durationMs > 0) Text(fmtTime(part.durationMs),
                color = TextMuted, fontSize = 12.sp)
            if (!chapters.isNullOrEmpty()) IconButton(onClick = {
                showChapters = !showChapters
            }, modifier = Modifier.size(36.dp)) {
                Icon(if (showChapters) Icons.Outlined.ExpandLess
                     else Icons.Outlined.List, "Chapters", tint = Amber,
                    modifier = Modifier.size(19.dp))
            }
        }
        if (progress > 0f) LinearProgressIndicator(progress = { progress },
            modifier = Modifier.fillMaxWidth().height(4.dp)
                .clip(RoundedCornerShape(2.dp)),
            color = Amber, trackColor = Bg)
        if (showChapters) {
            chapters?.forEachIndexed { ci, chapter ->
                Row(Modifier.fillMaxWidth().clickable {
                    MusicPlayer.play(ctx, part, parts)
                    MusicPlayer.seek(chapter.startMs)
                    onStatus("Chapter ${ci + 1}: ${chapter.title}")
                }.padding(start = 27.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("${ci + 1}. ${chapter.title}", color = TextMuted,
                        fontSize = 13.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f))
                    Text(fmtTime(chapter.startMs), color = Amber, fontSize = 12.sp)
                }
            }
        }
    }
}

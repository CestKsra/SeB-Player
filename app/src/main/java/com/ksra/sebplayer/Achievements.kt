package com.ksra.sebplayer

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/*
 * Achievements (v2.2.7): lifetime counters, badges, levels/XP and daily
 * streaks, all on-device in one encrypted JSON blob ("seb_achievements").
 *
 * Counting rules (no double counting):
 *  - Watched movies/videos/episodes: unique by file uri, forever. Marking
 *    unwatched and re-marking never counts twice; a later exact kind
 *    (from the library classification) corrects an earlier guess.
 *  - Watch / listening time: actual playing time credited in small
 *    chunks by the players (speed-aware), so seeking never inflates it
 *    and rewatching legitimately counts again.
 *  - Downloads: unique by download id (torrent info-hash, link job,
 *    podcast/music source), so restarts and re-exports never recount.
 *  - Reading: unique pages/slides per document, counted once the page
 *    has been on screen ~1.5s (fast flipping through does not count).
 *  - Streak: a day counts when any watch/listen/read/download activity
 *    happens that day (local date).
 *
 * Seeding: first run silently derives a baseline from what SeB already
 * knows — watched set, resume progress, watch history, completed
 * torrents, downloaded files, reader bookmarks/notes/resume pages and
 * long-form listening resume positions. Seeded badges unlock silently
 * (no toast storm); only badges earned after that notify. When the
 * library scan finishes, refineWithLibrary() adds the full duration of
 * seeded watched items (unknown before the scan) exactly once and
 * corrects seeded kinds from the real classification.
 */

data class AchStats(
    val watchMs: Long = 0,
    val movies: Long = 0,
    val videos: Long = 0,
    val episodes: Long = 0,
    val downloads: Long = 0,
    val pages: Long = 0,
    val slides: Long = 0,
    val musicMs: Long = 0,
    val podcastMs: Long = 0,
    val audiobookMs: Long = 0,
    val earlierListenMs: Long = 0,
    val currentStreak: Long = 0,
    val bestStreak: Long = 0,
    val activeDays: Long = 0
) {
    val listenMs: Long get() = musicMs + podcastMs + audiobookMs + earlierListenMs
    val reading: Long get() = pages + slides
    val watchedTotal: Long get() = movies + videos + episodes
}

data class Badge(
    val id: String, val category: String, val title: String,
    val desc: String, val target: Long, val xp: Int,
    val value: (AchStats) -> Long
)

data class AchSnapshot(
    val stats: AchStats,
    val unlocked: Map<String, Long>,
    val totalXp: Long,
    val level: Int,
    val levelStartXp: Long,
    val nextLevelXp: Long
) {
    val badgeXp: Long get() = Achievements.badges.filter { it.id in unlocked }
        .sumOf { it.xp.toLong() }
}

object Achievements {
    private const val PREFS = "seb_achievements"
    private const val KEY = "state_v1"
    private val lock = Any()
    private val main = Handler(Looper.getMainLooper())

    /** Bumped on every change so Compose screens recompose. */
    var tick by mutableIntStateOf(0)
        private set

    /** Notification tap -> open the Achievements screen (consumed by App). */
    var openRequest by mutableIntStateOf(0)
        private set
    fun requestOpen() { openRequest++ }

    // ------------------------------------------------------------- badges --
    private fun tier(
        category: String, unit: String, targets: List<Long>,
        names: List<String>, value: (AchStats) -> Long
    ): List<Badge> {
        val xps = listOf(50, 100, 150, 250, 400, 600)
        return targets.mapIndexed { i, t ->
            Badge(
                id = category.lowercase().replace(' ', '_') + "_" + t,
                category = category, title = names[i],
                desc = "$unit $t", target = t, xp = xps[i], value = value
            )
        }
    }

    private val hour = 3_600_000L
    val badges: List<Badge> =
        tier("Watch time", "Watch", listOf(1, 10, 25, 50, 100, 250).map { it * hour },
            listOf("First Hour", "Weekend Viewer", "Screen Time", "Cinephile",
                "Century Club", "Living Legend")) { it.watchMs } +
        tier("Movies", "Watch", listOf(1, 5, 10, 25, 50, 100),
            listOf("First Movie", "Film Fan", "Movie Buff", "Cinema Regular",
                "Film Library", "Movie Master")) { it.movies } +
        tier("Videos", "Watch", listOf(1, 10, 25, 50, 100, 250),
            listOf("First Video", "Clip Collector", "Video Explorer", "Video Vault",
                "Hundred Videos", "Video Archivist")) { it.videos } +
        tier("Episodes", "Watch", listOf(1, 10, 25, 50, 100, 200),
            listOf("First Episode", "Series Starter", "Binge Watcher", "Season Finisher",
                "Episode Expert", "Series Legend")) { it.episodes } +
        tier("Downloads", "Complete", listOf(1, 5, 10, 25, 50, 100),
            listOf("First Download", "Offline Ready", "Download Collector", "Library Builder",
                "Offline Vault", "Download Master")) { it.downloads } +
        tier("Reading", "Read", listOf(10, 50, 100, 250, 500, 1000),
            listOf("First Pages", "Page Turner", "Bookworm", "Study Session",
                "Scholar", "Reading Master")) { it.reading } +
        tier("Listening", "Listen", listOf(1, 5, 10, 25, 50, 100).map { it * hour },
            listOf("First Listen", "Music Lover", "Soundtrack", "Audiophile",
                "Listening Legend", "Century of Sound")) { it.listenMs } +
        tier("Streak", "Reach a", listOf(3, 7, 14, 30, 60, 100),
            listOf("Warming Up", "One Week", "Two Weeks", "Month Streak",
                "Unstoppable", "Century Streak")) { it.bestStreak }

    fun badgeDesc(b: Badge): String = when (b.category) {
        "Watch time" -> "Watch ${b.target / hour} hour${if (b.target == hour) "" else "s"} in total"
        "Listening" -> "Listen ${b.target / hour} hour${if (b.target == hour) "" else "s"} in total"
        "Movies" -> "Watch ${b.target} movie${if (b.target == 1L) "" else "s"}"
        "Videos" -> "Watch ${b.target} video${if (b.target == 1L) "" else "s"}"
        "Episodes" -> "Watch ${b.target} episode${if (b.target == 1L) "" else "s"}"
        "Downloads" -> "Complete ${b.target} download${if (b.target == 1L) "" else "s"}"
        "Reading" -> "Read ${b.target} pages & slides"
        "Streak" -> "Reach a ${b.target}-day streak"
        else -> b.desc
    }

    fun badgeProgress(b: Badge, s: AchStats): String = when (b.category) {
        "Watch time" -> "${fmtHoursShort(s.watchMs)} / ${b.target / hour}h"
        "Listening" -> "${fmtHoursShort(s.listenMs)} / ${b.target / hour}h"
        else -> "${b.value(s)} / ${b.target}"
    }

    // -------------------------------------------------------------- state --
    private class State {
        var seeded = false
        var watchMs = 0L
        var musicMs = 0L; var podcastMs = 0L; var audiobookMs = 0L
        var earlierListenMs = 0L
        var activityXpMilli = 0L
        val countedWatched = mutableMapOf<String, String>() // uri -> movie|video|episode
        val seedWatchedUris = mutableSetOf<String>()
        val seedWatchCredited = mutableSetOf<String>()
        val countedDownloads = mutableSetOf<String>()
        val readSet = mutableSetOf<String>()                // page|slide:docKey:page
        val activeDays = mutableSetOf<Long>()               // epoch days (local)
        val unlocked = mutableMapOf<String, Long>()         // badge id -> at ms
    }

    @Volatile private var cached: State? = null
    @Volatile private var cachedProfile: String = ""
    /** Per-profile achievements (v2.6.7): admin keeps legacy key. */
    private fun key(): String =
        if (Profile.activeId == Profile.profiles.firstOrNull()?.id) KEY
        else KEY + "@" + Profile.activeId

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun load(ctx: Context): State {
        if (cachedProfile == Profile.activeId) cached?.let { return it }
        val st = State()
        runCatching {
            val raw = SecureStore.getString(prefs(ctx), key(), null)
            if (raw != null) {
                val o = JSONObject(raw)
                st.seeded = o.optBoolean("seeded", false)
                st.watchMs = o.optLong("watchMs"); st.musicMs = o.optLong("musicMs")
                st.podcastMs = o.optLong("podcastMs"); st.audiobookMs = o.optLong("audiobookMs")
                st.earlierListenMs = o.optLong("earlierListenMs")
                st.activityXpMilli = o.optLong("activityXpMilli")
                o.optJSONObject("countedWatched")?.let { m ->
                    m.keys().forEach { k -> st.countedWatched[k] = m.optString(k, "video") }
                }
                fun strSet(name: String, into: MutableSet<String>) {
                    val a = o.optJSONArray(name) ?: return
                    for (i in 0 until a.length()) into.add(a.optString(i))
                }
                strSet("seedWatchedUris", st.seedWatchedUris)
                strSet("seedWatchCredited", st.seedWatchCredited)
                strSet("countedDownloads", st.countedDownloads)
                strSet("readSet", st.readSet)
                o.optJSONArray("activeDays")?.let { a ->
                    for (i in 0 until a.length()) st.activeDays.add(a.optLong(i))
                }
                o.optJSONObject("unlocked")?.let { m ->
                    m.keys().forEach { k -> st.unlocked[k] = m.optLong(k) }
                }
            }
        }
        cached = st; cachedProfile = Profile.activeId
        return st
    }

    private fun save(ctx: Context, st: State) {
        runCatching {
            val o = JSONObject()
            o.put("seeded", st.seeded)
            o.put("watchMs", st.watchMs); o.put("musicMs", st.musicMs)
            o.put("podcastMs", st.podcastMs); o.put("audiobookMs", st.audiobookMs)
            o.put("earlierListenMs", st.earlierListenMs)
            o.put("activityXpMilli", st.activityXpMilli)
            o.put("countedWatched", JSONObject(st.countedWatched as Map<*, *>))
            o.put("seedWatchedUris", JSONArray(st.seedWatchedUris.toList()))
            o.put("seedWatchCredited", JSONArray(st.seedWatchCredited.toList()))
            o.put("countedDownloads", JSONArray(st.countedDownloads.toList()))
            o.put("readSet", JSONArray(st.readSet.toList()))
            o.put("activeDays", JSONArray(st.activeDays.toList()))
            o.put("unlocked", JSONObject(st.unlocked as Map<*, *>))
            val e = prefs(ctx).edit()
            SecureStore.putString(e, key(), o.toString())
            e.apply()
        }
        tick++
    }

    private fun statsOf(st: State): AchStats {
        val today = LocalDate.now().toEpochDay()
        var current = 0L
        var d = if (today in st.activeDays) today else today - 1
        while (d in st.activeDays) { current++; d-- }
        var best = 0L; var run = 0L; var prev = Long.MIN_VALUE
        for (day in st.activeDays.sorted()) {
            run = if (day == prev + 1) run + 1 else 1
            if (run > best) best = run
            prev = day
        }
        return AchStats(
            watchMs = st.watchMs,
            movies = st.countedWatched.values.count { it == "movie" }.toLong(),
            videos = st.countedWatched.values.count { it == "video" }.toLong(),
            episodes = st.countedWatched.values.count { it == "episode" }.toLong(),
            downloads = st.countedDownloads.size.toLong(),
            pages = st.readSet.count { it.startsWith("page:") }.toLong(),
            slides = st.readSet.count { it.startsWith("slide:") }.toLong(),
            musicMs = st.musicMs, podcastMs = st.podcastMs,
            audiobookMs = st.audiobookMs, earlierListenMs = st.earlierListenMs,
            currentStreak = current, bestStreak = best,
            activeDays = st.activeDays.size.toLong()
        )
    }

    /** Cumulative XP needed to reach [level] (level 1 = 0). */
    fun xpForLevel(level: Int): Long = 75L * level * (level - 1)

    private fun snapshotOf(st: State): AchSnapshot {
        val badgeXp = badges.filter { it.id in st.unlocked }.sumOf { it.xp.toLong() }
        val total = badgeXp + st.activityXpMilli / 1000
        var level = 1
        while (xpForLevel(level + 1) <= total) level++
        return AchSnapshot(statsOf(st), st.unlocked.toMap(), total, level,
            xpForLevel(level), xpForLevel(level + 1))
    }

    fun snapshot(ctx: Context): AchSnapshot = synchronized(lock) {
        ensureSeededLocked(ctx)
        snapshotOf(load(ctx))
    }

    // ------------------------------------------------------------ seeding --
    fun ensureSeeded(ctx: Context) = synchronized(lock) { ensureSeededLocked(ctx) }

    private fun dayOf(ms: Long): Long =
        java.time.Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
            .toLocalDate().toEpochDay()

    private fun guessKind(uri: String, title: String, durMs: Long): String = when {
        parseEpisode(title, uri) != null -> "episode"
        durMs >= Settings.movieMinMinutes.coerceIn(5, 180) * 60_000L -> "movie"
        else -> "video"
    }

    /** Silent baseline from existing SeB data. Runs once, ever. */
    private fun ensureSeededLocked(ctx: Context) {
        val st = load(ctx)
        if (st.seeded) return
        val app = ctx.applicationContext
        // Watched + progress + history (Store).
        runCatching {
            val progress = Store.allProgress(app)
            val watched = Store.watchedSet(app)
            for (uri in watched) {
                val p = progress[uri]
                st.countedWatched.putIfAbsent(uri,
                    guessKind(uri, p?.title ?: "", p?.durMs ?: 0))
                st.seedWatchedUris.add(uri)
            }
            // Watch time: resume positions for unfinished items. Finished
            // items get their full duration in refineWithLibrary(), once
            // the scan knows it (credited once via seedWatchCredited).
            var watch = 0L
            for ((uri, p) in progress) {
                if (uri !in watched) watch += p.posMs.coerceIn(0, p.durMs.coerceAtLeast(0))
                if (p.updatedAt > 0) st.activeDays.add(dayOf(p.updatedAt))
            }
            st.watchMs += watch
            for (h in Store.history(app)) if (h.at > 0) st.activeDays.add(dayOf(h.at))
        }
        // Completed torrents (persisted entries) — same ids the live
        // completion hook uses, so a restored torrent never recounts.
        runCatching {
            val raw = SecureStore.getString(
                app.getSharedPreferences("seb_torrents", Context.MODE_PRIVATE),
                "entries_v1", null)
            if (raw != null) {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    if (o.optBoolean("completed", false)) {
                        val id = o.optString("infoHash").ifBlank { o.optString("id") }
                        if (id.isNotBlank()) st.countedDownloads.add("torrent:" + id.lowercase())
                    }
                }
            }
        }
        // Downloaded files already on disk.
        runCatching {
            File(app.getExternalFilesDir(null), "link_downloads").listFiles()
                ?.filter { it.isFile }?.forEach {
                    st.countedDownloads.add("linkfile:" + it.name) }
            File(app.filesDir, "music_offline").listFiles()
                ?.filter { it.isFile }?.forEach {
                    st.countedDownloads.add("musicfile:" + it.name) }
            File(app.filesDir, "podcasts").walkTopDown()
                .filter { it.isFile }.forEach {
                    st.countedDownloads.add("podfile:" + it.absolutePath) }
        }
        // Reader: resume page + bookmarked/noted/annotated pages are the
        // pages we can prove were opened (kind unknown -> counted as
        // pages; going forward pages and slides are tracked separately).
        runCatching {
            val docPrefs = app.getSharedPreferences("seb_docs", Context.MODE_PRIVATE)
            for ((k, v) in docPrefs.all) {
                when {
                    k.startsWith("resume:") -> (v as? Int)?.let { page ->
                        st.readSet.add("page:" + k.removePrefix("resume:") + ":" + page) }
                    k.startsWith("bookmarks:") -> (v as? String)?.split(',')
                        ?.mapNotNull { it.toIntOrNull() }?.forEach { page ->
                            st.readSet.add("page:" + k.removePrefix("bookmarks:") + ":" + page) }
                    k.startsWith("note:") || k.startsWith("strokes:") -> {
                        val rest = k.substringAfter(':')
                        val page = rest.substringAfterLast(':').toIntOrNull()
                        val doc = rest.substringBeforeLast(':')
                        if (page != null && doc.isNotBlank())
                            st.readSet.add("page:$doc:$page")
                    }
                }
            }
        }
        // Long-form listening: saved resume positions (podcast/audiobook
        // split unknown for the past, kept as "earlier listening").
        runCatching {
            val musicPrefs = app.getSharedPreferences("seb_music", Context.MODE_PRIVATE)
            var listen = 0L
            for ((k, v) in musicPrefs.all) {
                if (k.startsWith("resume_") && v is Long && v > 0) listen += v
            }
            st.earlierListenMs += listen
        }
        // Activity XP for the seeded baseline (same rates as live events:
        // 1 XP/min watched or listened, 2/page, 10/download, 20/watched).
        val s = statsOf(st)
        st.activityXpMilli += (s.watchMs + s.listenMs) / 60 +
            s.reading * 2_000 + s.downloads * 10_000 + s.watchedTotal * 20_000
        st.seeded = true
        unlockEligible(st, silent = true)
        save(app, st)
    }

    /**
     * After a library scan: credit the full duration of seeded watched
     * items exactly once, and correct seeded kinds from the real
     * classification. Silent — this is baseline correction, not a new
     * achievement moment.
     */
    fun refineWithLibrary(ctx: Context, videos: List<VideoItem>, kindOf: (VideoItem) -> Kind) {
        synchronized(lock) {
            ensureSeededLocked(ctx)
            val st = load(ctx)
            var changed = false
            for (v in videos) {
                val uri = v.uri.toString()
                if (uri in st.seedWatchedUris) {
                    val exact = when (kindOf(v)) {
                        Kind.Movie -> "movie"; Kind.Series -> "episode"; Kind.Video -> "video"
                    }
                    if (st.countedWatched[uri] != exact) {
                        st.countedWatched[uri] = exact; changed = true
                    }
                    if (uri !in st.seedWatchCredited && v.durationMs > 0) {
                        st.seedWatchCredited.add(uri)
                        st.watchMs += v.durationMs
                        st.activityXpMilli += v.durationMs / 60
                        changed = true
                    }
                }
            }
            if (changed) {
                unlockEligible(st, silent = true)
                save(ctx, st)
            }
        }
    }

    // -------------------------------------------------------------- events --
    private fun touchDay(st: State) {
        st.activeDays.add(LocalDate.now().toEpochDay())
    }

    /** Returns newly unlocked badges. */
    private fun unlockEligible(st: State, silent: Boolean): List<Badge> {
        val s = statsOf(st)
        val now = System.currentTimeMillis()
        val fresh = badges.filter { it.id !in st.unlocked && it.value(s) >= it.target }
        for (b in fresh) st.unlocked[b.id] = now
        return if (silent) emptyList() else fresh
    }

    private fun mutate(ctx: Context, change: (State) -> Unit) {
        val fresh: List<Badge>
        val levelBefore: Int
        val levelAfter: Int
        synchronized(lock) {
            ensureSeededLocked(ctx)
            val st = load(ctx)
            levelBefore = snapshotOf(st).level
            change(st)
            touchDay(st)
            fresh = unlockEligible(st, silent = false)
            levelAfter = snapshotOf(st).level
            save(ctx, st)
        }
        if (fresh.isNotEmpty() || levelAfter > levelBefore)
            announce(ctx.applicationContext, fresh, levelBefore, levelAfter)
    }

    /** Actual playing time (already speed-adjusted by the caller). */
    fun recordWatchMs(ctx: Context, ms: Long) {
        if (ms <= 0) return
        val capped = ms.coerceAtMost(60_000)
        mutate(ctx) { it.watchMs += capped; it.activityXpMilli += capped / 60 }
    }

    /** kind: song | podcast | audiobook (anything else counts as music). */
    fun recordListenMs(ctx: Context, kind: String, ms: Long) {
        if (ms <= 0) return
        val capped = ms.coerceAtMost(60_000)
        mutate(ctx) {
            when (kind) {
                "podcast" -> it.podcastMs += capped
                "audiobook" -> it.audiobookMs += capped
                else -> it.musicMs += capped
            }
            it.activityXpMilli += capped / 60
        }
    }

    /** kind: movie | video | episode. Unique per uri, forever. */
    fun recordWatched(ctx: Context, uri: String, kind: String) {
        if (uri.isBlank()) return
        mutate(ctx) { st ->
            val prev = st.countedWatched[uri]
            if (prev == null) {
                st.countedWatched[uri] = kind
                st.activityXpMilli += 20_000
            } else if (prev != kind) {
                st.countedWatched[uri] = kind // exact kind corrects a guess
            }
        }
    }

    fun recordWatchedGuess(ctx: Context, uri: String, title: String, durMs: Long) =
        recordWatched(ctx, uri, guessKind(uri, title, durMs))

    /** Unique per download id, forever. */
    fun recordDownload(ctx: Context, id: String) {
        if (id.isBlank()) return
        mutate(ctx) { st ->
            if (st.countedDownloads.add(id)) st.activityXpMilli += 10_000
        }
    }

    /** Unique page/slide per document, forever. */
    fun recordRead(ctx: Context, docKey: String, page: Int, slide: Boolean) {
        if (docKey.isBlank() || page < 0) return
        val key = (if (slide) "slide:" else "page:") + docKey + ":" + page
        mutate(ctx) { st ->
            if (st.readSet.add(key)) st.activityXpMilli += 2_000
        }
    }

    // -------------------------------------------------------- backup i/o --
    fun exportJson(ctx: Context): JSONObject = synchronized(lock) {
        ensureSeededLocked(ctx)
        val raw = SecureStore.getString(prefs(ctx), key(), null)
        runCatching { JSONObject(raw ?: "{}") }.getOrElse { JSONObject() }
    }

    fun importJson(ctx: Context, o: JSONObject): Boolean = synchronized(lock) {
        runCatching {
            val e = prefs(ctx).edit()
            SecureStore.putString(e, key(), o.toString())
            e.apply()
            cached = null
            load(ctx) // re-parse; a malformed blob just yields defaults
            tick++
            true
        }.getOrDefault(false)
    }

    // ------------------------------------------------------------ announce --
    private fun announce(ctx: Context, fresh: List<Badge>, levelBefore: Int, levelAfter: Int) {
        val title = when {
            fresh.size == 1 -> "🏆 Achievement unlocked: ${fresh[0].title}"
            fresh.size > 1 -> "🏆 ${fresh.size} achievements unlocked!"
            else -> "⭐ Level $levelAfter reached!"
        }
        val body = buildString {
            if (fresh.isNotEmpty()) append(fresh.joinToString(" · ") {
                "${it.title} (+${it.xp} XP)" })
            if (levelAfter > levelBefore) {
                if (isNotEmpty()) append(" · ")
                append("Level $levelAfter!")
            }
        }
        main.post {
            runCatching { Toast.makeText(ctx, title, Toast.LENGTH_LONG).show() }
        }
        runCatching {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel(
                    "seb_achievements", "Achievements",
                    NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Badge and level unlocks"
                })
            }
            val intent = Intent(ctx, MainActivity::class.java)
                .putExtra("open_achievements", true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            // 7204: 7201 is LibraryScan's ongoing notification;
            // sharing it let an achievement replace the scan
            // notification (and its tap target).
            val pi = PendingIntent.getActivity(ctx, 7204, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notif = NotificationCompat.Builder(ctx, "seb_achievements")
                .setSmallIcon(android.R.drawable.btn_star_big_on)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            nm.notify(7204, notif)
        }
    }
}

fun fmtHoursShort(ms: Long): String {
    val mins = ms / 60_000
    return when {
        mins < 60 -> "${mins}m"
        mins % 60 == 0L -> "${mins / 60}h"
        else -> "${mins / 60}h ${mins % 60}m"
    }
}

// ------------------------------------------------------------------- UI --

private fun categoryIcon(category: String): ImageVector = when (category) {
    "Watch time" -> Icons.Outlined.Schedule
    "Movies" -> Icons.Outlined.Movie
    "Videos" -> Icons.Outlined.VideoLibrary
    "Episodes" -> Icons.Outlined.Tv
    "Downloads" -> Icons.Outlined.Download
    "Reading" -> Icons.Outlined.MenuBook
    "Listening" -> Icons.Outlined.Headphones
    "Streak" -> Icons.Outlined.LocalFireDepartment
    else -> Icons.Outlined.EmojiEvents
}

@Composable
fun AchievementsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val tick = Achievements.tick
    val snap = remember(tick) { Achievements.snapshot(ctx) }
    val s = snap.stats
    val unlockedCount = snap.unlocked.size
    val nextBadge = Achievements.badges
        .filter { it.id !in snap.unlocked }
        .maxByOrNull { it.value(s).toFloat() / it.target }
    val coachBounds = remember {
        mutableStateMapOf<String, androidx.compose.ui.geometry.Rect>() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showTutorial by remember { mutableStateOf(
        !ctx.getSharedPreferences("seb_tutorials", Context.MODE_PRIVATE)
            .getBoolean("achievements_seen", false)) }
    val levelSpan = (snap.nextLevelXp - snap.levelStartXp).coerceAtLeast(1)
    val levelFracRaw = ((snap.totalXp - snap.levelStartXp).toFloat() / levelSpan)
        .coerceIn(0f, 1f)
    val levelFrac by androidx.compose.animation.core.animateFloatAsState(
        levelFracRaw,
        androidx.compose.animation.core.tween(
            Motion.ms(600)),
        label = "achLevel")

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        SebScreenHeader(title = "Achievements", onBack = onBack,
            subtitle = "$unlockedCount of ${Achievements.badges.size} badges unlocked") {
            IconButton(onClick = { showTutorial = true },
                modifier = Modifier.coachTarget(coachBounds, "help")) {
                Icon(Icons.Outlined.HelpOutline, "Achievements tutorial", tint = TextMuted)
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                        .background(Card).border(1.dp, GoldBorder, RoundedCornerShape(24.dp))
                        .coachTarget(coachBounds, "level").padding(18.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(64.dp).clip(CircleShape)
                                .background(Amber.copy(alpha = 0.14f))
                                .border(1.5.dp, Amber, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                SebLabel("${snap.level}", color = Amber,
                                    fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                SebLabel("LEVEL", color = TextMuted, fontSize = 12.sp)
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text("${snap.totalXp} XP", color = TextMain, fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold)
                            Text(
                                "$unlockedCount of ${Achievements.badges.size} badges · " +
                                    "${snap.badgeXp} XP from badges",
                                color = TextMuted, fontSize = 13.sp)
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { levelFrac },
                                modifier = Modifier.fillMaxWidth().height(5.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = Amber,
                                trackColor = Color.White.copy(alpha = 0.12f))
                            Spacer(Modifier.height(5.dp))
                            Text(
                                "${snap.nextLevelXp - snap.totalXp} XP to level ${snap.level + 1}",
                                color = TextMuted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AchPill(Icons.Outlined.LocalFireDepartment,
                            "${s.currentStreak}-day streak", Modifier.weight(1f))
                        AchPill(Icons.Outlined.EmojiEvents,
                            "Best ${s.bestStreak} days", Modifier.weight(1f))
                        AchPill(Icons.Outlined.CalendarMonth,
                            "${s.activeDays} active days", Modifier.weight(1f))
                    }
                    if (nextBadge != null) {
                        Spacer(Modifier.height(14.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(categoryIcon(nextBadge.category), null, tint = Amber,
                                modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Next up: ${nextBadge.title}", color = TextMain,
                                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    "${Achievements.badgeDesc(nextBadge)} · " +
                                        Achievements.badgeProgress(nextBadge, s) +
                                        " · +${nextBadge.xp} XP",
                                    color = TextMuted, fontSize = 12.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            item {
                Text("Your totals", color = TextMain, fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.coachTarget(coachBounds, "totals"))
                Spacer(Modifier.height(8.dp))
                val totals = listOf(
                    Triple(Icons.Outlined.Schedule, fmtHoursShort(s.watchMs), "Watch time"),
                    Triple(Icons.Outlined.Movie, "${s.movies}", "Movies watched"),
                    Triple(Icons.Outlined.Tv, "${s.episodes}", "Episodes watched"),
                    Triple(Icons.Outlined.VideoLibrary, "${s.videos}", "Videos watched"),
                    Triple(Icons.Outlined.Download, "${s.downloads}", "Downloads done"),
                    Triple(Icons.Outlined.MenuBook, "${s.pages}", "Pages read"),
                    Triple(Icons.Outlined.Slideshow, "${s.slides}", "Slides read"),
                    Triple(Icons.Outlined.Headphones, fmtHoursShort(s.musicMs), "Music"),
                    Triple(Icons.Outlined.Podcasts, fmtHoursShort(s.podcastMs), "Podcasts"),
                    Triple(Icons.Outlined.AutoStories, fmtHoursShort(s.audiobookMs), "Audiobooks")
                ) + if (s.earlierListenMs > 0) listOf(
                    Triple(Icons.Outlined.History, fmtHoursShort(s.earlierListenMs),
                        "Earlier listening")
                ) else emptyList()
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    totals.chunked(2).forEach { row ->
                        Row(Modifier.height(IntrinsicSize.Max),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { (icon, value, label) ->
                                AchStat(icon, value, label,
                                    Modifier.weight(1f).fillMaxHeight())
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Counts are lifetime and unique per file, page and download — " +
                        "rewatching adds time, never a second count. Everything " +
                        "stays on this phone.",
                    color = TextMuted, fontSize = 12.sp, lineHeight = 16.sp)
            }
            val byCategory = Achievements.badges.groupBy { it.category }
            byCategory.forEach { (category, list) ->
                item {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        modifier = if (category == "Watch time")
                            Modifier.coachTarget(coachBounds, "badges") else Modifier) {
                        Icon(categoryIcon(category), null, tint = Amber,
                            modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(category, color = TextMain, fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text(
                            "${list.count { it.id in snap.unlocked }}/${list.size}",
                            color = TextMuted, fontSize = 13.sp)
                    }
                }
                items(list, key = { it.id }) { badge ->
                    BadgeRow(badge, s, snap.unlocked[badge.id])
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
    if (showTutorial) {
        val steps = remember { listOf(
            CoachStep("Level & XP",
                "Watching, listening, reading and downloading earn XP. " +
                "Badges give bonus XP — the bar shows how close the next " +
                "level is, and your streak counts active days.", "level"),
            CoachStep("Your totals",
                "Lifetime totals: watch hours, movies, episodes, videos, " +
                "downloads, pages and slides, and music, podcast and " +
                "audiobook hours. Each file, page and download counts once.", "totals"),
            CoachStep("Badges",
                "Eight badge families, six tiers each. Gold means unlocked; " +
                "the bar shows progress to the next tier. Unlocks toast " +
                "and notify you the moment you earn them.", "badges"),
            CoachStep("Replay anytime",
                "Tap ? to see this tour again. Everything is counted on " +
                "this phone only — no account, no server.", "help")
        ) }
        CoachMarkTour(steps, coachBounds,
            introTitle = "Achievements",
            introBody = "Badges, levels and streaks for watching, listening, reading and downloading — counted on this phone only.",
            onStepChanged = { st ->
            scope.launch {
                when (st) {
                    1 -> listState.animateScrollToItem(1)
                    2 -> listState.animateScrollToItem(2)
                    else -> listState.scrollToItem(0)
                }
            }
        }) {
            showTutorial = false
            scope.launch { listState.scrollToItem(0) }
            ctx.getSharedPreferences("seb_tutorials", Context.MODE_PRIVATE).edit()
                .putBoolean("achievements_seen", true).apply()
        }
    }
    }
}

@Composable
private fun AchPill(icon: ImageVector, label: String, modifier: Modifier = Modifier) {
    Row(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .border(1.dp, GoldBorder, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(icon, null, tint = Amber, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        SebLabel(label, color = TextMain, fontSize = 12.sp,
            modifier = Modifier.weight(1f, fill = false))
    }
}

@Composable
private fun AchStat(icon: ImageVector, value: String, label: String,
                    modifier: Modifier = Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(16.dp)).background(Card)
            .border(1.dp, GoldBorder, RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp))
            .background(Amber.copy(alpha = 0.14f))
            .border(1.dp, Amber.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Amber, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(value, color = TextMain, fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Text(label, color = TextMuted, fontSize = 12.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun BadgeRow(badge: Badge, s: AchStats, unlockedAt: Long?) {
    val unlocked = unlockedAt != null
    val frac = (badge.value(s).toFloat() / badge.target).coerceIn(0f, 1f)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 76.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Card)
            .border(1.dp, if (unlocked) Amber.copy(alpha = 0.55f) else GoldBorder,
                RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape)
                .background(if (unlocked) Amber else Color.White.copy(alpha = 0.06f))
                .border(1.dp, if (unlocked) Amber else GoldBorder, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (unlocked) Icons.Outlined.EmojiEvents else categoryIcon(badge.category),
                null, tint = if (unlocked) Color.Black else TextMuted,
                modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(badge.title, color = if (unlocked) TextMain else TextMuted,
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Text(Achievements.badgeDesc(badge), color = TextMuted, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { frac },
                modifier = Modifier.fillMaxWidth().height(5.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = Amber, trackColor = Color.White.copy(alpha = 0.12f))
        }
        Spacer(Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text("+${badge.xp} XP", color = Amber, fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(
                if (unlocked) "Unlocked" else Achievements.badgeProgress(badge, s),
                color = TextMuted, fontSize = 12.sp, maxLines = 1)
            if (unlocked && unlockedAt > 0) {
                Text(
                    java.time.Instant.ofEpochMilli(unlockedAt)
                        .atZone(ZoneId.systemDefault()).toLocalDate()
                        .format(DateTimeFormatter.ofPattern("d MMM yyyy")),
                    color = TextMuted, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}

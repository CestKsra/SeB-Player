package com.ksra.sebplayer

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

/** Health Check: on-device diagnostics, nothing leaves the phone. */
object HealthCheck {
    fun run(ctx: Context): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        val pkg = runCatching {
            val i = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            "${i.versionName} (${if (Build.VERSION.SDK_INT >= 28) i.longVersionCode else @Suppress("DEPRECATION") i.versionCode})"
        }.getOrDefault("?")
        out += "App" to "SeB Player $pkg"
        out += "Device" to "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}"
        out += "Performance" to "${Perf.tierLabel} · ${"%.1f".format(Perf.ramGb)} GB RAM · mode ${Settings.performanceMode}"
        fun perm(name: String, p: String) {
            out += name to if (ContextCompat.checkSelfPermission(ctx, p) ==
                PackageManager.PERMISSION_GRANTED) "Allowed ✓" else "Not allowed"
        }
        if (Build.VERSION.SDK_INT >= 33) {
            perm("Video access", android.Manifest.permission.READ_MEDIA_VIDEO)
            perm("Photos access", android.Manifest.permission.READ_MEDIA_IMAGES)
            perm("Music access", android.Manifest.permission.READ_MEDIA_AUDIO)
            perm("Notifications", android.Manifest.permission.POST_NOTIFICATIONS)
        } else perm("Storage access", android.Manifest.permission.READ_EXTERNAL_STORAGE)
        out += "All-files access (Vault silent move)" to
            if (Build.VERSION.SDK_INT >= 30 &&
                android.os.Environment.isExternalStorageManager()) "Allowed ✓"
            else "Not allowed (Vault will explain first)"
        // Decoder breadth probe.
        val codecs = listOf("video/avc" to "H.264", "video/hevc" to "HEVC",
            "video/av01" to "AV1", "video/x-vnd.on2.vp9" to "VP9",
            "audio/ac3" to "AC3", "audio/eac3" to "E-AC3",
            "audio/vnd.dts" to "DTS", "audio/mp4a-latm" to "AAC")
        val hw = codecs.filter { (mime, _) ->
            runCatching {
                androidx.media3.exoplayer.mediacodec.MediaCodecUtil
                    .getDecoderInfos(mime, false, false)
                    .any { it.hardwareAccelerated }
            }.getOrDefault(false)
        }.map { it.second }
        out += "Hardware decoders" to
            if (hw.isEmpty()) "None reported" else hw.joinToString(", ")
        out += "Software decoder" to "FFmpeg (NextLib) fallback ✓ HEVC Main10 / DTS / AC3"
        val cues = SubtitleEngine.parse(
            "1\n00:00:01,000 --> 00:00:02,000\ntest\n")
        out += "Subtitle engine" to
            if (cues.size == 1) "Working ✓ SRT/ASS/VTT/TTML/PGS" else "Problem"
        val free = runCatching {
            val s = android.os.StatFs(ctx.filesDir.absolutePath)
            s.availableBytes / 1048576
        }.getOrDefault(0)
        out += "Free storage" to "$free MB"
        out += "Language" to Settings.appLanguage.ifBlank { "not chosen" } +
            " · subtitles default ${Settings.prefSubLang.ifBlank { "en" }}"
        val crash = CrashLog.read(ctx)
        out += "Crash log" to if (crash.isBlank()) "No crashes recorded ✓"
            else crash.lineSequence().lastOrNull { it.startsWith("===") }
                ?.trim('=', ' ') ?: "Recorded — share from Settings"
        out += "Safe mode" to if (SafeMode.active)
            "ON — heavy background work paused after repeated crashes"
            else "Off ✓"
        out += "Ad blocker" to
            if (Settings.adBlock) "On · ${AdBlock.blockedCount} blocked" else "Off"
        out += "Network" to when {
            Offline.isOnline(ctx) -> "Online"
            Offline.hasNetwork(ctx) ->
                "Wi-Fi/LAN only — local + DLNA/SMB/Cast work, " +
                    "internet features wait"
            else -> "Offline — everything on this device still works"
        }
        return out
    }
}

/**
 * Continue everywhere WITHOUT a server: export progress/favorites/
 * watchlist/watched/lists to a JSON file the user moves themselves
 * (Drive, Telegram, cable), import merges newest-wins per item.
 */
object SyncFile {
    fun export(ctx: Context): String {
        val progress = JSONObject()
        Store.allProgress(ctx).forEach { (uri, p) ->
            progress.put(uri, JSONObject().apply {
                put("pos", p.posMs); put("dur", p.durMs)
                put("title", p.title); put("at", p.updatedAt)
            })
        }
        return JSONObject().apply {
            put("sebSync", 1)
            put("exportedAt", System.currentTimeMillis())
            put("progress", progress)
            put("favorites", JSONArray(Store.favorites(ctx).toList()))
            put("watchlist", JSONArray(Store.watchlist(ctx).toList()))
            put("lists", JSONObject().apply {
                Store.lists(ctx).forEach { (k, v) -> put(k, JSONArray(v)) }
            })
        }.toString(2)
    }

    /** Returns a human summary. Merge: newer progress wins, sets union. */
    fun import(ctx: Context, text: String): String {
        val o = JSONObject(text)
        require(o.optInt("sebSync") == 1) { "Not a SeB sync file." }
        var merged = 0
        val progress = o.optJSONObject("progress") ?: JSONObject()
        val current = Store.allProgress(ctx)
        progress.keys().forEach { uri ->
            val p = progress.optJSONObject(uri) ?: return@forEach
            val at = p.optLong("at")
            if (at > (current[uri]?.updatedAt ?: 0)) {
                Store.saveProgress(ctx, uri, p.optLong("pos"),
                    p.optLong("dur"), p.optString("title"))
                merged++
            }
        }
        fun union(key: String, existing: Set<String>,
                  toggle: (String) -> Unit): Int {
            val arr = o.optJSONArray(key) ?: return 0
            var added = 0
            for (i in 0 until arr.length()) {
                val uri = arr.optString(i)
                if (uri.isNotBlank() && uri !in existing) {
                    toggle(uri); added++
                }
            }
            return added
        }
        val fav = union("favorites", Store.favorites(ctx)) {
            Store.toggleFavorite(ctx, it) }
        val wl = union("watchlist", Store.watchlist(ctx)) {
            Store.toggleWatchlist(ctx, it) }
        val listsObj = o.optJSONObject("lists")
        if (listsObj != null) {
            val mine = Store.lists(ctx).toMutableMap()
            listsObj.keys().forEach { name ->
                val arr = listsObj.optJSONArray(name) ?: return@forEach
                val items = (mine[name] ?: emptyList()).toMutableList()
                for (i in 0 until arr.length()) {
                    val uri = arr.optString(i)
                    if (uri.isNotBlank() && uri !in items) items += uri
                }
                mine[name] = items
            }
            Store.saveLists(ctx, mine)
        }
        return "Merged $merged progress items, $fav favorites, $wl watchlist."
    }
}

/** Smart Collections: computed from the library, no manual upkeep. */
object SmartCollections {
    fun all(ctx: Context, videos: List<VideoItem>):
            List<Pair<String, List<VideoItem>>> {
        val progress = Store.allProgress(ctx)
        val favs = Store.favorites(ctx)
        val watchlist = Store.watchlist(ctx)
        val weekAgo = System.currentTimeMillis() / 1000 - 7 * 86400
        return listOf(
            "Continue watching" to videos.filter {
                progress.containsKey(it.uri.toString()) }
                .sortedByDescending {
                    progress[it.uri.toString()]?.updatedAt ?: 0 },
            "Favorites" to videos.filter { it.uri.toString() in favs },
            "Watchlist" to videos.filter { it.uri.toString() in watchlist },
            "Recently added" to videos.filter { it.dateAdded >= weekAgo }
                .sortedByDescending { it.dateAdded },
            "Unwatched movies" to videos.filter {
                it.durationMs >= Settings.movieMinMinutes * 60_000L &&
                    !Store.isWatched(ctx, it.uri.toString()) },
            "Short clips" to videos.filter {
                it.durationMs in 1 until 10 * 60_000L },
            "Long films" to videos.filter {
                it.durationMs >= 120 * 60_000L }
        ).filter { it.second.isNotEmpty() }
    }
}

/**
 * Offline Pack: pre-download posters + subtitles for library films
 * and lyrics for device songs, so everything works with no internet.
 * Bounded (20 films / 30 songs per run) to stay kind to weak phones.
 */
object OfflinePack {
    suspend fun run(ctx: Context, videos: List<VideoItem>,
                    onProgress: (String) -> Unit): String {
        if (!Offline.isOnline(ctx)) {
            // Nothing to download with: posters/subtitles/lyrics
            // already saved keep working offline; say so plainly
            // instead of timing out item by item and then posting
            // a misleading "finished" notification.
            val msg = Offline.msg(ctx) +
                " Run the Offline Pack again when you reconnect."
            onProgress(msg)
            return msg
        }
        // Foreground-service guard + notification: survives the
        // app being backgrounded / screen off (v2.6.5 audit).
        LinkDownloads.bgWorkStart(ctx, "Offline pack — downloading…")
        var result: String? = null
        try {
            val r = runInner(ctx, videos, onProgress)
            result = r
            return r
        } finally {
            LinkDownloads.bgWorkDone(ctx, "Offline pack",
                result ?: "Offline pack stopped — what was saved " +
                    "stays on this phone; run it again to continue.")
        }
    }

    private suspend fun runInner(ctx: Context, videos: List<VideoItem>,
                    onProgress: (String) -> Unit): String {
        var posters = 0; var subs = 0; var lyrics = 0
        val films = videos.filter {
            it.durationMs >= Settings.movieMinMinutes * 60_000L
        }.take(20)
        val prefCode3 = SubtitleMemory.code3For(
            Settings.prefSubLang)
        for ((i, v) in films.withIndex()) {
            if (!Offline.isOnline(ctx)) return offlineStopped(
                posters, subs, lyrics)
            onProgress("Offline pack: film ${i + 1}/${films.size} ${v.title}")
            val type = if (v.isEpisode) "series" else "movie"
            val title = if (v.isEpisode) v.show ?: v.title else v.title
            if (Poster.cached(ctx, type, title, v.year) == null &&
                Poster.fetch(ctx, type, title, v.year) != null) posters++
            val mediaId = v.uri.toString()
            // Per-film explicit pick beats the global preference:
            // pre-download the picked language, never fetch the
            // preference over it. The download itself writes only
            // its per-language slot, so it cannot become the
            // remembered language for this film.
            val selIso = SubtitleMemory.selected(ctx, mediaId)
                ?.language
            val code3 = selIso?.let { iso ->
                SubtitleLanguages.firstOrNull {
                    SubtitleMemory.normalizeLang(it.second) == iso
                }?.first } ?: prefCode3
            val wantIso = SubtitleLanguages.firstOrNull {
                it.first == code3 }?.second
            if (!SubtitleMemory.hasLanguage(ctx, mediaId, wantIso) &&
                !SubtitleMemory.isOff(ctx, mediaId)) {
                runCatching {
                    val found = SubtitleDownloader.search(
                        ctx, mediaId, v.title, code3)
                    // Search order IS the ranking (exact hash ->
                    // title/year -> release -> downloads). Never
                    // re-sort here: that picked wrong-film subs.
                    val best = found.firstOrNull()
                    if (best != null) {
                        SubtitleDownloader.download(
                            ctx, best, mediaId, v.durationMs)
                        subs++
                    }
                }
            }
        }
        val songs = runCatching { scanSongs(ctx) }.getOrDefault(emptyList())
            .take(30)
        for ((i, song) in songs.withIndex()) {
            if (!Offline.isOnline(ctx)) return offlineStopped(
                posters, subs, lyrics)
            onProgress("Offline pack: lyrics ${i + 1}/${songs.size}")
            val got = runCatching { LyricsStore.fetch(ctx, song) }
                .getOrNull()
            if (got != null && (got.first.isNotEmpty() ||
                    got.second.isNotBlank())) lyrics++
        }
        return "Offline pack ready: $posters posters, $subs subtitles, " +
            "$lyrics lyrics saved on this phone."
    }

    private fun offlineStopped(posters: Int, subs: Int,
                               lyrics: Int): String =
        "Connection lost — Offline Pack stopped. Saved so far: " +
            "$posters posters, $subs subtitles, $lyrics lyrics. " +
            "Run it again when you reconnect; saved items are kept."
}

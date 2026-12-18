package com.ksra.sebplayer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaNotification
import kotlinx.coroutines.launch
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.ConnectionResult
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure title/subtitle logic for the play card (media notification +
 * QS tile). Unit-tested without Android.
 *
 * Why this exists (v2.6.8 root cause): ExoPlayer merges EMBEDDED
 * file metadata into player.mediaMetadata
 * (ExoPlayerImpl.populateFromMetadata), overriding the clean item
 * title PlayerActivity set. A file tagged e.g. "This..." therefore
 * showed exactly that in the QS tile for "Love (2015)", with no
 * poster. The card must be built from the item metadata, sanitized
 * here, never from embedded tags.
 */
object PlayCardMetadata {
    private val junkRx = Regex(
        """(?i)\b(2160p|1080p|720p|576p|480p|4k|uhd|hdr10\+?|hdr|""" +
            """web[ ._-]?dl|webrip|bluray|blu[ ._-]?ray|bdrip|brrip|""" +
            """hdrip|dvdrip|hdtv|x26[45]|h[ ._-]?26[45]|hevc|avc|""" +
            """10bit|aac|ac3|dts|atmos|proper|repack|extended|""" +
            """remastered|uncut|amzn|nf|dsnp|hmax|atvp)\b""")
    private val extRx = Regex(
        """(?i)\.(mkv|mp4|avi|mov|webm|m4v|ts|wmv|flv|mpg|mpeg|""" +
            """mp3|m4a|flac|ogg|opus)$""")
    private val episodeRx = Regex("""(?i)\bS(\d{1,2})[ ._-]?E(\d{1,3})\b""")
    private val yearRx = Regex("""\b(19|20)\d{2}\b""")
    private val placeholders = setOf(
        "", "video", "this video", "this", "unknown", "unknown title",
        "untitled", "null", "seb player", "movie", "media")

    /** True for blank / placeholder / truncated-junk titles. A real
     *  title that merely starts with "This" ("This Is Us") is NOT a
     *  placeholder. */
    fun isPlaceholder(raw: String?): Boolean {
        val t = raw?.trim().orEmpty()
            .trimEnd('…', '.', ' ').trim().lowercase()
        return t in placeholders
    }

    private fun tidy(t: String): String {
        var s = t.replace(Regex("""\s+"""), " ").trim()
        // Library titles arrive as "Love  •  2015"; the year belongs
        // in the subtitle, not glued into the card title.
        val bullet = s.indexOf("•")
        if (bullet > 0 && yearRx.containsMatchIn(s.substring(bullet)))
            s = s.substring(0, bullet).trim()
        s = s.trimEnd('…').trim()
        if (s.endsWith("...")) s = s.dropLast(3).trim()
        return s
    }

    private fun isClean(t: String): Boolean =
        t.isNotBlank() && !isPlaceholder(t) &&
            !junkRx.containsMatchIn(t) && !extRx.containsMatchIn(t) &&
            !t.contains("://") && t.length <= 120

    /** "Love.2015.1080p.WEB-DL.x264.mkv" -> "Love (2015)";
     *  "Show.S01E02.720p.mkv" -> "Show S01E02". */
    fun titleFromFilename(name: String?): String {
        var s = name?.trim().orEmpty().substringBefore('?')
        if (s.isBlank()) return ""
        s = s.replace(extRx, "")
        val ep = episodeRx.find(s)
        val year = yearRx.findAll(s).lastOrNull { it.range.first > 0 }
        var cut = s.length
        listOfNotNull(ep?.range?.first, year?.range?.first,
            junkRx.find(s)?.range?.first)
            .forEach { if (it in 1 until cut) cut = it }
        var title = s.substring(0, cut)
            .replace(Regex("""[\[\](){}]"""), " ")
            .replace('.', ' ').replace('_', ' ')
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '-', '–', ':', ',')
        if (title.isBlank()) title = year?.value ?: ""
        // Bare MediaStore ids ("12345") are not titles, but a
        // numeric film title with a year ("1917 (2019)") is.
        if (title.isBlank() || isPlaceholder(title) ||
            (title.all { it.isDigit() } && year == null &&
                ep == null)) return ""
        return buildString {
            append(title)
            if (ep != null) append(" S%02dE%02d".format(
                ep.groupValues[1].toIntOrNull() ?: 0,
                ep.groupValues[2].toIntOrNull() ?: 0))
            else if (year != null && title != year.value)
                append(" (${year.value})")
        }
    }

    private fun titleFromMediaId(mediaId: String?): String {
        val id = mediaId?.trim().orEmpty()
        if (id.isBlank()) return ""
        val segment = id.substringBefore('?').substringAfterLast('/')
        val decoded = runCatching {
            java.net.URLDecoder.decode(
                segment.replace("+", "%2B"), "UTF-8")
        }.getOrDefault(segment)
        return titleFromFilename(decoded)
    }

    /** Full clean card title: clean item title wins, then the
     *  filename parsed out of the media id, then the raw title
     *  parsed as a filename, else the app name. Never a
     *  placeholder, never release-filename junk. */
    fun cleanTitle(rawTitle: String?, mediaId: String?): String {
        val raw = tidy(rawTitle.orEmpty())
        if (isClean(raw)) return raw
        val fromFile = titleFromMediaId(mediaId)
        if (fromFile.isNotBlank()) return fromFile
        val fromRaw = titleFromFilename(raw)
        if (fromRaw.isNotBlank()) return fromRaw
        return "SeB Player"
    }

    /** Card subtitle: "2015 • SeB Player", "Artist • SeB Player",
     *  or just "SeB Player". Never duplicates a year already in
     *  the title, never shows placeholder/junk artist tags. */
    fun cleanSubtitle(artist: String?, album: String?,
                      title: String?): String {
        val a = tidy(artist.orEmpty())
        // Already sanitized ("Artist • SeB Player"): idempotent,
        // never "Artist • SeB Player • SeB Player" (that also
        // made sanitize checks loop on every metadata event).
        if (a.endsWith("• SeB Player") &&
            !isPlaceholder(a.removeSuffix("• SeB Player").trim()) &&
            !junkRx.containsMatchIn(
                a.removeSuffix("• SeB Player")))
            return a
        val year = yearRx.find(a)?.value
            ?: yearRx.find(album.orEmpty())?.value
        return when {
            a.isNotBlank() && !isPlaceholder(a) && year == null &&
                !junkRx.containsMatchIn(a) ->
                "${a.take(60)} • SeB Player"
            year != null && title?.contains(year) != true ->
                "$year • SeB Player"
            else -> "SeB Player"
        }
    }

    fun card(rawTitle: String?, artist: String?, album: String?,
             mediaId: String?): Pair<String, String> {
        val title = cleanTitle(rawTitle, mediaId)
        return title to cleanSubtitle(artist, album, title)
    }

    /** Subtitle for a field that may already be sanitized
     *  ("2026 • SeB Player"): never suffix it twice. */
    fun displaySubtitle(artist: String?, album: String?,
                        title: String?): String {
        val a = tidy(artist.orEmpty())
        if (a.endsWith("• SeB Player") && !isPlaceholder(a) &&
            !junkRx.containsMatchIn(a.removeSuffix("• SeB Player")))
            return a
        return cleanSubtitle(artist, album, title)
    }

    // ---- artwork quality / retry (pure, unit-tested) ----
    // Logo and frame are PROVISIONAL: stamping either as final
    // artwork is how the S logo permanently won over the real
    // poster for a downloaded film (needsArt went false forever).
    const val ART_NONE = -1
    const val ART_LOGO = 0
    const val ART_FRAME = 1
    const val ART_POSTER = 2

    /** Backoff between poster retries; never "attempted forever".
     *  A poster cached/fetched minutes later still upgrades. */
    fun artworkRetryDelayMs(attempt: Int): Long = when {
        attempt <= 1 -> 15_000L
        attempt == 2 -> 45_000L
        attempt == 3 -> 120_000L
        else -> 300_000L
    }

    /** Frame extraction is the expensive/HEVC-fragile step: retry
     *  it only while we still have nothing better than the logo,
     *  and only every other attempt. Poster lookup retries always. */
    fun shouldRetryFrame(attempt: Int, quality: Int): Boolean =
        quality < ART_FRAME && attempt % 2 == 0

    /** Extras a sanitized card may carry: nothing at all, or
     *  ONLY the seb_vault flag on a vault item. The flag must
     *  survive sanitizing or the next pass sees a plain item
     *  whose mediaId may carry no vault path, and the real
     *  title/artwork leak to the lock screen (P0). A vault item
     *  detected by path alone must GAIN the flag. */
    fun extrasNeedSanitize(hasExtras: Boolean,
                           onlyVaultFlag: Boolean,
                           vault: Boolean): Boolean =
        if (vault) !onlyVaultFlag else hasExtras

    fun isNearBlack(avgLuminance: Double): Boolean =
        avgLuminance < 12.0

    fun hasEpisodeMarker(title: String?, mediaId: String?): Boolean =
        episodeRx.containsMatchIn(title.orEmpty()) ||
            episodeRx.containsMatchIn(mediaId.orEmpty())

    private fun stripYearEpisode(t: String): String = tidy(t)
        .replace(Regex("""\s*\(\d{4}\)\s*$"""), "")
        .replace(Regex("""(?i)\s+S\d{1,2}E\d{1,3}\s*$"""), "")
        .trim()

    /** Poster cache-key title variants. Poster.key() hashes the
     *  RAW title, so "Backrooms", "Backrooms (2026)" and
     *  "Backrooms  •  2026" are different cache files; the library
     *  may have cached any of them. Try them all (bounded). */
    fun posterTitleVariants(title: String?, parsedTitle: String?,
                            mediaId: String?): List<String> {
        val out = linkedSetOf<String>()
        fun add(raw: String?) {
            val t = stripYearEpisode(raw.orEmpty())
            if (t.isNotBlank() && !isPlaceholder(t)) out += t
        }
        add(title); add(parsedTitle)
        add(titleFromMediaId(mediaId))
        // Article variants hash differently too.
        out.toList().forEach { t ->
            val noArticle = t.replace(
                Regex("""(?i)^(the|a|an)\s+"""), "")
            if (noArticle != t) add(noArticle)
        }
        return out.take(6)
    }

    fun posterYears(title: String?, artist: String?,
                    parsedYear: Int?): List<Int?> {
        val years = linkedSetOf<Int?>()
        parsedYear?.let { years += it }
        yearRx.find(artist.orEmpty())?.value?.toIntOrNull()
            ?.let { years += it }
        yearRx.find(title.orEmpty())?.value?.toIntOrNull()
            ?.let { years += it }
        years += null
        return years.toList()
    }

    /** Ordered (type, title, year) cache keys: the exact primary
     *  key first, then every variant. Cheap disk/memory hits only;
     *  network fetch uses just the primary key. */
    fun posterLookupKeys(title: String?, parsedTitle: String?,
                         mediaId: String?, artist: String?,
                         parsedYear: Int?,
                         episode: Boolean): List<Triple<String, String, Int?>> {
        val types = if (episode) listOf("series", "movie")
            else listOf("movie", "series")
        val keys = linkedSetOf<Triple<String, String, Int?>>()
        for (t in posterTitleVariants(title, parsedTitle, mediaId))
            for (y in posterYears(title, artist, parsedYear))
                for (type in types) keys += Triple(type, t, y)
        return keys.toList()
    }

    /** Network poster fetch only for recognisable films/episodes
     *  (year or SxxEyy): a camera clip must not burn data or get a
     *  random movie poster. Cached/frame/logo still apply. */
    fun shouldFetchPoster(title: String?, year: Int?,
                          episode: Boolean): Boolean =
        !title.isNullOrBlank() && !isPlaceholder(title) &&
            (year != null || episode)

    // ---- decoder ordering (pure, unit-tested) ----

    /** Lower is preferred, VIDEO only. Platform software decoders
     *  (c2.android.*, OMX.google.*) first, then any softwareOnly,
     *  hardware last. Audio returns 0 for all (original order
     *  kept): reordering audio put weak c2 audio decoders ahead
     *  of the platform E-AC-3/Atmos path and could break an
     *  Atmos/DDP track that hardware/FFmpeg would have played. */
    fun decoderRank(mimeType: String?, name: String,
                    softwareOnly: Boolean,
                    hardwareAccelerated: Boolean): Int {
        if (mimeType?.startsWith("video/") != true) return 0
        val platformSoftware = name.startsWith("c2.android.") ||
            name.startsWith("OMX.google.", ignoreCase = true)
        return when {
            platformSoftware && softwareOnly &&
                !hardwareAccelerated -> 0
            softwareOnly && !hardwareAccelerated -> 1
            softwareOnly -> 2
            !hardwareAccelerated -> 3
            else -> 4
        }
    }

    fun sortDecoderNames(
        mimeType: String?,
        infos: List<Triple<String, Boolean, Boolean>>
    ): List<String> = infos.sortedBy {
        decoderRank(mimeType, it.first, it.second, it.third)
    }.map { it.first }
}

class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    // The real ExoPlayer. session.player is a CardPlayer wrapper
    // around it (see below), so internal code must never cast
    // session.player to ExoPlayer.
    private var realPlayer: ExoPlayer? = null
        set(value) { field = value; currentRealPlayer = value; currentPlayer = value }
    @Volatile private var preferSoftwareDecoder = false
    // Media ids with an artwork lookup already running (no dupes,
    // no replaceMediaItem loop).
    private val artworkInFlight = ConcurrentHashMap.newKeySet<String>()
    // Artwork state per media id (main thread only). Logo/frame
    // are provisional qualities, never "attempted forever": the
    // old attempted-set + logo stamped as final artwork is why a
    // downloaded film kept the S logo even after its poster was
    // cached. Retries back off but never stop while it plays.
    private val artworkQuality = LinkedHashMap<String, Int>()
    private val artworkAttempts = HashMap<String, Int>()
    private val artworkRetryAt = HashMap<String, Long>()
    private val artworkRetryScheduled = HashSet<String>()
    // Last sanitize stamp per media id: if replaceMediaItem ever
    // failed persistently, sanitize+repost must not loop.
    private val sanitizeStamp = HashMap<String, String>()
    private val mainHandler =
        android.os.Handler(android.os.Looper.getMainLooper())
    // Last video Surface the controller sent through the session.
    // MediaSession.setPlayer(new) does NOT re-apply it to the new
    // player, so a decoder rebuild could leave the fresh decoder
    // rendering to nowhere (black + audio, firstFrame from the old
    // decoder). Stashed here and re-attached after every rebuild
    // if still valid; the UI's own rebind remains as backstop.
    @Volatile private var lastVideoSurface: android.view.Surface? = null
    @Volatile private var lastSurfaceViewRef:
        java.lang.ref.WeakReference<android.view.SurfaceView>? = null
    @Volatile private var lastTextureViewRef:
        java.lang.ref.WeakReference<android.view.TextureView>? = null
    private var repostScheduled = false
    // Media3's own "notification changed" callback, captured in
    // createNotification: the only supported way to make the
    // service re-post the shade card after an async attach.
    @Volatile private var notificationCallback:
        MediaNotification.Provider.Callback? = null
    @Volatile private var fallbackArtwork: ByteArray? = null
    private var cachedArtKey: String? = null
    private var cachedArtBitmap: Bitmap? = null

    /** Fresh metadata with EVERY text field sanitized. Never
     *  buildUpon() the item/embedded metadata: that carried
     *  description/subtitle/genre/writer/extras junk straight to
     *  SystemUI (the "This..." chip). */
    private fun buildCardMetadata(title: String, subtitle: String,
                                  artwork: ByteArray?,
                                  artworkUri: Uri?,
                                  mediaType: Int?,
                                  vault: Boolean = false): MediaMetadata =
        MediaMetadata.Builder()
            .setTitle(title)
            .setDisplayTitle(title)
            .setSubtitle(subtitle)
            .setDescription(subtitle)
            .setArtist(subtitle)
            .setAlbumTitle("SeB Player")
            .setAlbumArtist("SeB Player")
            .setGenre(null)
            .setComposer(null)
            .setConductor(null)
            .setWriter(null)
            .setStation(null)
            .setCompilation(null)
            // Every embedded extra is dropped EXCEPT the vault
            // flag, re-stamped fresh: stripping it made the
            // sanitized item indistinguishable from a normal one
            // and the next ensure pass leaked title + frame.
            .setExtras(if (vault) Bundle().apply {
                putBoolean("seb_vault", true) } else null)
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .apply {
                mediaType?.let { setMediaType(it) }
                if (artwork != null) setArtworkData(artwork,
                    MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                else if (artworkUri != null) setArtworkUri(artworkUri)
            }.build()

    /** v2.7.1 (audit H7): Vault playback must not leak its title
     *  or a frame to the public lock-screen/QS card. FLAG_SECURE
     *  does not cover SystemUI surfaces. */
    private fun isVaultItem(item: MediaItem?): Boolean {
        if (item == null) return false
        // Explicit flag first: playStream(vault=true) can carry a
        // URI with no vault path in it at all.
        if (item.mediaMetadata.extras?.getBoolean("seb_vault") == true)
            return true
        val id = item.mediaId
        return id.contains("/vault/") || id.contains("vault_play") ||
            id.contains("/files/vault")
    }

    private fun sanitizedMetadata(item: MediaItem?): MediaMetadata {
        if (isVaultItem(item)) return buildCardMetadata(
            "SeB Player", "SeB Player", fallbackArtworkBytes(),
            null, item?.mediaMetadata?.mediaType, vault = true)
        if (item == null) return buildCardMetadata(
            "SeB Player", "SeB Player", fallbackArtworkBytes(),
            null, null)
        val meta = item.mediaMetadata
        val (title, subtitle) = PlayCardMetadata.card(
            (meta.displayTitle ?: meta.title)?.toString(),
            meta.artist?.toString(), meta.albumTitle?.toString(),
            item.mediaId)
        val art = meta.artworkData
            ?: if (meta.artworkUri == null) fallbackArtworkBytes()
               else null
        return buildCardMetadata(title, subtitle, art,
            meta.artworkUri, meta.mediaType)
    }

    /**
     * Player wrapper handed to the MediaSession. Overrides
     * getMediaMetadata() so the notification, QS tile, lock screen
     * and Bluetooth all see the sanitized ITEM metadata instead of
     * ExoPlayer's embedded-tag merge (the "This..." bug), with
     * artwork guaranteed (item poster, else the SeB logo) even
     * before the async poster attach lands.
     *
     * CRITICAL (verified in media3-session 1.7.1 bytecode):
     * MediaSessionImpl.PlayerListener.onMediaMetadataChanged
     * copies the EVENT ARGUMENT into the session/platform
     * metadata; it does not re-read getMediaMetadata(). The old
     * wrapper only overrode the getter, so the embedded-tag
     * merge (description/subtitle/artist = "This...") still
     * reached SystemUI as the chip even while our notification
     * title was clean. Listeners are therefore wrapped here and
     * the event argument is replaced with sanitized metadata.
     * Also guarantees play/pause + seek +/-10s commands.
     */
    private inner class CardPlayer(player: ExoPlayer) :
        ForwardingPlayer(player) {
        private var lastKey: String? = null
        private var lastMeta: MediaMetadata? = null
        private val wrappedListeners =
            HashMap<Player.Listener, Player.Listener>()

        override fun addListener(listener: Player.Listener) {
            val wrapped = wrappedListeners.getOrPut(listener) {
                object : Player.Listener by listener {
                    override fun onMediaMetadataChanged(
                        mediaMetadata: MediaMetadata) {
                        listener.onMediaMetadataChanged(
                            this@CardPlayer.mediaMetadata)
                    }
                    override fun onPlaylistMetadataChanged(
                        mediaMetadata: MediaMetadata) {
                        listener.onPlaylistMetadataChanged(
                            this@CardPlayer.playlistMetadata)
                    }
                    override fun onEvents(player: Player,
                                          events: Player.Events) {
                        // Never hand listeners the raw player:
                        // reading its mediaMetadata re-leaks the
                        // embedded-tag merge.
                        listener.onEvents(this@CardPlayer, events)
                    }
                }
            }
            super.addListener(wrapped)
        }

        override fun removeListener(listener: Player.Listener) {
            val wrapped = wrappedListeners.remove(listener)
            super.removeListener(wrapped ?: listener)
        }

        override fun getAvailableCommands(): Player.Commands =
            super.getAvailableCommands().buildUpon()
                .add(Player.COMMAND_PLAY_PAUSE)
                .add(Player.COMMAND_SEEK_BACK)
                .add(Player.COMMAND_SEEK_FORWARD)
                .add(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
                .build()

        override fun getMediaMetadata(): MediaMetadata {
            val item = currentMediaItem
                ?: return sanitizedMetadata(null)
            val meta = item.mediaMetadata
            val key = item.mediaId + "|" + meta.title + "|" +
                meta.displayTitle + "|" + meta.artist + "|" +
                meta.albumTitle + "|" + meta.description + "|" +
                meta.subtitle + "|" + meta.mediaType + "|" +
                (meta.extras?.getBoolean("seb_vault") == true) + "|" +
                (meta.artworkData?.let {
                    it.size.toString() + ":" +
                        System.identityHashCode(it)
                } ?: meta.artworkUri?.toString() ?: "none")
            if (key == lastKey) lastMeta?.let { return it }
            val built = sanitizedMetadata(item)
            lastKey = key
            lastMeta = built
            return built
        }

        override fun getPlaylistMetadata(): MediaMetadata =
            mediaMetadata

        // Surface truth (v2.7.1): record whether a video surface
        // is actually attached to the real player. A black screen
        // with surfaceAttached=false is an attach bug; with true
        // and no first frame it is a decoder verdict. The two
        // were indistinguishable before.
        override fun setVideoSurfaceView(
            surfaceView: android.view.SurfaceView?) {
            super.setVideoSurfaceView(surfaceView)
            if (surfaceView != null) {
                lastSurfaceViewRef =
                    java.lang.ref.WeakReference(surfaceView)
                lastTextureViewRef = null
                surfaceView.holder?.surface?.takeIf { it.isValid }
                    ?.let { lastVideoSurface = it }
            }
            onSurface(surfaceView != null, "surfaceView",
                surfaceView?.width ?: 0, surfaceView?.height ?: 0,
                surfaceView?.holder?.surface?.isValid == true)
        }
        override fun setVideoSurface(surface: android.view.Surface?) {
            super.setVideoSurface(surface)
            // The session forwards the controller's Surface here;
            // stash it so a decoder rebuild can re-attach it to
            // the fresh player (setPlayer does not).
            if (surface != null && surface.isValid)
                lastVideoSurface = surface
            onSurface(surface != null, "surface", 0, 0,
                surface?.isValid == true)
        }
        override fun clearVideoSurface() {
            super.clearVideoSurface()
            lastVideoSurface = null
            onSurface(false, "clear", 0, 0, false)
        }
        override fun clearVideoSurfaceView(
            surfaceView: android.view.SurfaceView?) {
            super.clearVideoSurfaceView(surfaceView)
            // Identity-safe: a stale clear from an old view must
            // not mark a newer attached surface detached (that
            // made surface=false lie in both directions).
            val current = lastSurfaceViewRef?.get()
            if (surfaceView == null || current == null ||
                    current === surfaceView) {
                lastSurfaceViewRef = null
                lastVideoSurface = null
                onSurface(false, "clearView",
                    surfaceView?.width ?: 0,
                    surfaceView?.height ?: 0, false)
            } else {
                PlayerDiagnostics.record(this@PlaybackService,
                    "surface", "clearView-stale-ignored " +
                        PlayerDiagnostics.snapshotLine())
            }
        }
        // TextureView render path (v2.7.3): MediaController
        // extracts a Surface from the view's SurfaceTexture and
        // forwards THAT through the session, so it lands in
        // setVideoSurface below; these overrides exist for the
        // direct (same-process) call path and to keep the stash /
        // render-path truth identical for both paths. The stash
        // is what a decoder rebuild re-attaches, so a software
        // switch on the texture path keeps its picture target.
        override fun setVideoTextureView(
            textureView: android.view.TextureView?) {
            super.setVideoTextureView(textureView)
            if (textureView != null) {
                lastTextureViewRef =
                    java.lang.ref.WeakReference(textureView)
                lastSurfaceViewRef = null
                textureView.surfaceTexture?.let { st ->
                    runCatching { android.view.Surface(st) }
                        .getOrNull()?.takeIf { it.isValid }
                        ?.let { lastVideoSurface = it }
                }
            }
            onSurface(textureView != null, "textureView",
                textureView?.width ?: 0, textureView?.height ?: 0,
                textureView?.isAvailable == true)
        }
        override fun clearVideoTextureView(
            textureView: android.view.TextureView?) {
            super.clearVideoTextureView(textureView)
            // Identity-safe, same as clearVideoSurfaceView: a
            // stale clear from the old path's view must not mark
            // the new path's surface detached mid-switch.
            val current = lastTextureViewRef?.get()
            if (textureView == null || current == null ||
                    current === textureView) {
                lastTextureViewRef = null
                lastVideoSurface = null
                onSurface(false, "clearTexture",
                    textureView?.width ?: 0,
                    textureView?.height ?: 0, false)
            } else {
                PlayerDiagnostics.record(this@PlaybackService,
                    "surface", "clearTexture-stale-ignored " +
                        PlayerDiagnostics.snapshotLine())
            }
        }
        private fun onSurface(attached: Boolean, how: String,
                              w: Int, h: Int, valid: Boolean) {
            // Render-path truth for diagnostics: which view type
            // the decoder is currently drawing into. A bare
            // setVideoSurface from the controller carries no view
            // type, so it keeps the last known path (the UI sets
            // it explicitly on every path switch via the view
            // calls above); clears keep it too, so a black report
            // still names the path that went black.
            val path = when (how) {
                "textureView" -> "texture"
                "surfaceView" -> "surface"
                else -> PlayerCoreState.snapshot.renderPath
            }
            PlayerCoreState.update { it.copy(
                surfaceAttached = attached, renderPath = path) }
            PlayerDiagnostics.record(this@PlaybackService,
                "surface", "$how attached=$attached size=${w}x$h " +
                    "valid=$valid " +
                    PlayerDiagnostics.snapshotLine())
        }
    }

    /** Quality of the artwork an item already carries. Externally
     *  attached data (PlayerActivity poster, embedded cover) is
     *  assumed real; our own logo is recognised by content and
     *  our frame/logo stamps are tracked in [artworkQuality]. */
    private fun existingArtQuality(item: MediaItem): Int {
        val data = item.mediaMetadata.artworkData
            ?: return if (item.mediaMetadata.artworkUri != null)
                PlayCardMetadata.ART_FRAME // uri-only: upgrade to data
            else PlayCardMetadata.ART_NONE
        val logo = fallbackArtworkBytes()
        if (logo != null && data.contentEquals(logo))
            return PlayCardMetadata.ART_LOGO
        return artworkQuality[item.mediaId]
            ?: PlayCardMetadata.ART_POSTER
    }

    private fun needsSanitize(meta: MediaMetadata, title: String,
                              subtitle: String,
                              vault: Boolean = false): Boolean =
        meta.title?.toString() != title ||
            meta.displayTitle?.toString() != title ||
            meta.artist?.toString() != subtitle ||
            meta.albumTitle?.toString() != "SeB Player" ||
            meta.albumArtist?.toString() != "SeB Player" ||
            meta.description?.toString() != subtitle ||
            meta.subtitle?.toString() != subtitle ||
            meta.genre != null || meta.composer != null ||
            meta.conductor != null || meta.writer != null ||
            meta.station != null || meta.compilation != null ||
            PlayCardMetadata.extrasNeedSanitize(
                meta.extras != null,
                meta.extras?.let { it.size() == 1 &&
                    it.getBoolean("seb_vault") } == true,
                vault)

    private fun scheduleArtworkRetry(mediaId: String, delayMs: Long) {
        if (!artworkRetryScheduled.add(mediaId)) return
        mainHandler.postDelayed({
            artworkRetryScheduled.remove(mediaId)
            val pl = realPlayer ?: return@postDelayed
            if (pl.currentMediaItem?.mediaId == mediaId)
                ensureNotificationMetadata(pl, force = true)
        }, delayMs.coerceAtLeast(1_000L))
    }

    /** Re-post the shade card after an async attach. Coalesced
     *  and delayed so it can never recurse into the provider
     *  build that triggered the attach. */
    private fun scheduleNotificationRepost() {
        if (repostScheduled) return
        repostScheduled = true
        mainHandler.postDelayed({
            repostScheduled = false
            val s = session ?: return@postDelayed
            // Nothing playing/queued: no card to refresh, and
            // re-posting would resurrect one after stop.
            s.player.currentMediaItem ?: return@postDelayed
            // A paused card the user swiped away must stay gone:
            // only refresh a card that is still showing (or one
            // for actively playing media, which is ongoing).
            if (!s.player.isPlaying && !isCardNotificationActive())
                return@postDelayed
            val notification = MediaNotification(
                MediaCard.NOTIFICATION_ID,
                MediaCard.build(this, s))
            val callback = notificationCallback
            if (callback != null) runCatching {
                callback.onNotificationChanged(notification) }
            else runCatching {
                getSystemService(NotificationManager::class.java)
                    ?.notify(MediaCard.NOTIFICATION_ID,
                        notification.notification) }
        }, 120L)
    }

    private fun isCardNotificationActive(): Boolean = runCatching {
        getSystemService(NotificationManager::class.java)
            ?.activeNotifications
            ?.any { it.id == MediaCard.NOTIFICATION_ID } == true
    }.getOrDefault(false)

    private fun trimArtworkState(keepId: String) {
        while (artworkQuality.size > 64) {
            val eldest = artworkQuality.keys.firstOrNull {
                it != keepId } ?: break
            artworkQuality.remove(eldest)
            artworkAttempts.remove(eldest)
            artworkRetryAt.remove(eldest)
        }
    }

    /**
     * Guarantee the current item itself carries the clean title +
     * artwork (cached poster variants -> fetched poster ->
     * embedded cover -> extracted frame -> SeB logo), resolved
     * off the main thread and attached to that exact item.
     * Logo/frame are provisional: poster lookup retries with
     * backoff (never permanently attempted) and upgrades the
     * item + re-posts the notification when a poster lands.
     * The async path re-reads the live item before replacing so
     * a queue change mid-lookup can never stamp wrong art.
     */
    private fun ensureNotificationMetadata(player: Player,
                                           force: Boolean = false) {
        val item = player.currentMediaItem ?: return
        val meta = item.mediaMetadata
        if (isVaultItem(item)) {
            // Generic card only; never fetch poster/extract frame.
            // Full sanitize check (not just title): a frame or a
            // description stamped before the flag existed must go,
            // and a path-detected vault item must gain the flag so
            // every later pass still treats it as vault.
            val fallback = fallbackArtworkBytes()
            val artIsFallback = fallback != null &&
                meta.artworkData?.contentEquals(fallback) == true
            if (needsSanitize(meta, "SeB Player", "SeB Player",
                    vault = true) || !artIsFallback) {
                val stamp = "vault|" + meta.title + "|" +
                    meta.description + "|" +
                    (meta.artworkData?.size ?: -1) + "|" +
                    (meta.extras?.keySet()?.joinToString(",") ?: "")
                if (sanitizeStamp[item.mediaId] != stamp) {
                    sanitizeStamp[item.mediaId] = stamp
                    replaceCurrentMetadata(player, item,
                        "SeB Player", "SeB Player", fallback,
                        vault = true)
                    scheduleNotificationRepost()
                }
            }
            return
        }
        val (title, subtitle) = PlayCardMetadata.card(
            (meta.displayTitle ?: meta.title)?.toString(),
            meta.artist?.toString(), meta.albumTitle?.toString(),
            item.mediaId)
        val quality = existingArtQuality(item)
        if (needsSanitize(meta, title, subtitle)) {
            val stamp = title + "|" + subtitle + "|" + meta.title +
                "|" + meta.artist + "|" + meta.description + "|" +
                meta.genre + "|" + meta.extras
            if (sanitizeStamp[item.mediaId] != stamp) {
                sanitizeStamp[item.mediaId] = stamp
                // Fix every text field now, preserving current
                // art; artwork lookup below still runs if art
                // is provisional.
                replaceCurrentMetadata(player, item, title,
                    subtitle, meta.artworkData)
                scheduleNotificationRepost()
            }
        }
        if (quality >= PlayCardMetadata.ART_POSTER) return
        val now = System.currentTimeMillis()
        val retryAt = artworkRetryAt[item.mediaId] ?: 0L
        if (!force && now < retryAt) {
            scheduleArtworkRetry(item.mediaId, retryAt - now)
            return
        }
        if (!artworkInFlight.add(item.mediaId)) return
        val attempt = (artworkAttempts[item.mediaId] ?: 0) + 1
        val includeFrame = quality < PlayCardMetadata.ART_FRAME ||
            PlayCardMetadata.shouldRetryFrame(attempt, quality)
        Thread {
            val result = runCatching {
                artworkBytes(item, title, subtitle, includeFrame)
            }.onFailure {
                CrashLog.record(this, "notification-artwork", it)
            }.getOrNull()
                ?: (null to PlayCardMetadata.ART_NONE)
            mainHandler.post {
                artworkInFlight.remove(item.mediaId)
                artworkAttempts[item.mediaId] = attempt
                val delay = PlayCardMetadata
                    .artworkRetryDelayMs(attempt)
                artworkRetryAt[item.mediaId] =
                    System.currentTimeMillis() + delay
                trimArtworkState(item.mediaId)
                val pl = realPlayer ?: return@post
                val cur = pl.currentMediaItem ?: return@post
                if (cur.mediaId != item.mediaId) {
                    // Queue moved on while loading: guarantee the
                    // item that is actually playing now.
                    ensureNotificationMetadata(pl)
                    return@post
                }
                val curMeta = cur.mediaMetadata
                val (curTitle, curSubtitle) = PlayCardMetadata.card(
                    (curMeta.displayTitle ?: curMeta.title)?.toString(),
                    curMeta.artist?.toString(),
                    curMeta.albumTitle?.toString(), cur.mediaId)
                val curQuality = existingArtQuality(cur)
                val (bytes, newQuality) = result
                if (bytes != null && newQuality > curQuality) {
                    artworkQuality[cur.mediaId] = newQuality
                    replaceCurrentMetadata(pl, cur, curTitle,
                        curSubtitle, bytes)
                    // Async attach must re-post: the shade does
                    // not reliably rebuild on timeline change.
                    scheduleNotificationRepost()
                } else if (needsSanitize(curMeta, curTitle,
                        curSubtitle)) {
                    replaceCurrentMetadata(pl, cur, curTitle,
                        curSubtitle, curMeta.artworkData)
                    scheduleNotificationRepost()
                }
                val finalQuality = maxOf(curQuality,
                    artworkQuality[cur.mediaId]
                        ?: PlayCardMetadata.ART_NONE)
                if (finalQuality < PlayCardMetadata.ART_POSTER)
                    scheduleArtworkRetry(cur.mediaId, delay)
            }
        }.apply { isDaemon = true; name = "seb-artwork" }.start()
    }

    private fun replaceCurrentMetadata(player: Player, item: MediaItem,
                                       title: String, subtitle: String,
                                       artwork: ByteArray?,
                                       vault: Boolean =
                                           isVaultItem(item)) {
        val index = player.currentMediaItemIndex
        if (index < 0) return
        if (player.getMediaItemAt(index).mediaId != item.mediaId) return
        runCatching {
            player.replaceMediaItem(index, item.buildUpon()
                .setMediaMetadata(buildCardMetadata(title, subtitle,
                    artwork,
                    if (artwork == null && !vault)
                        item.mediaMetadata.artworkUri else null,
                    item.mediaMetadata.mediaType,
                    vault = vault)).build())
        }.onFailure { CrashLog.record(this, "notification-metadata", it) }
    }

    /** SeB logo on charcoal, generated once. The card is never
     *  artwork-less, even for streams/vault files with no frame. */
    private fun fallbackArtworkBytes(): ByteArray? {
        fallbackArtwork?.let { return it }
        val bytes = runCatching {
            val drawable = getDrawable(R.drawable.ic_seb_logo)
                ?: getDrawable(R.mipmap.ic_launcher)
            drawable?.let { d ->
                val out = Bitmap.createBitmap(512, 512,
                    Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                canvas.drawColor(0xFF141311.toInt())
                // Small centred mark only — never a giant S filling
                // the card (Love play-card evidence 2026-12-14).
                d.setBounds(156, 156, 356, 356)
                d.draw(canvas)
                encodeArtwork(out)
            }
        }.getOrNull()
        if (bytes != null) fallbackArtwork = bytes
        return bytes
    }

    /** Cap artwork for weak devices and binder limits: max 512px,
     *  JPEG stepped down until <= ~140KB. Oversized artworkData
     *  silently fails the SystemUI transaction (no poster, stale
     *  title), which is part of how the old card broke. */
    private fun encodeArtwork(bitmap: Bitmap): ByteArray? {
        val maxDim = maxOf(bitmap.width, bitmap.height)
        val scaled = if (maxDim > 512) {
            val scale = 512f / maxDim
            Bitmap.createScaledBitmap(bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1), true)
        } else bitmap
        for (quality in intArrayOf(82, 68, 54, 42)) {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            val bytes = out.toByteArray()
            if (bytes.isNotEmpty() && bytes.size <= 140_000)
                return bytes
            if (quality == 42)
                return bytes.takeIf { it.isNotEmpty() }
        }
        return null
    }

    /** Poster -> embedded/frame -> logo, with the quality of
     *  Poster/frame art goes through notificationArtwork(wide):
     *  one 16:9 full-bleed crop for the media card, never a
     *  portrait poster fitted inside the wide card.
     *  what was found so provisional art keeps retrying for a
     *  real poster. Blocking; background thread only. */
    private fun artworkBytes(item: MediaItem, title: String,
                             subtitle: String,
                             includeFrame: Boolean): Pair<ByteArray?, Int> {
        val parsed = SubtitleDownloader.parse(item.mediaId, title)
        val episode = parsed.season != null ||
            parsed.episode != null ||
            PlayCardMetadata.hasEpisodeMarker(title, item.mediaId)
        val keys = PlayCardMetadata.posterLookupKeys(
            title, parsed.title, item.mediaId, subtitle,
            parsed.year, episode)
        // 1) Cached poster under ANY title/year/type key variant
        //    (raw-title hash in Poster.key made these distinct).
        for ((type, t, y) in keys) {
            val bmp = runCatching { Poster.cached(this, type, t, y) }
                .getOrNull() ?: continue
            encodeArtwork(notificationArtwork(bmp, wide = true))?.let {
                return it to PlayCardMetadata.ART_POSTER }
        }
        // 2) Fetch the poster (the old code only ever checked the
        //    cache, so a just-downloaded film whose library card
        //    had not fetched yet could never get its poster here).
        //    Poster.fetch negative-caches misses, so retries do
        //    not hammer the network.
        val primary = keys.firstOrNull()
        val primaryYear = keys.firstNotNullOfOrNull { it.third }
        if (primary != null && PlayCardMetadata.shouldFetchPoster(
                primary.second, primaryYear, episode)) {
            val bmp = runCatching {
                Poster.fetch(this, primary.first, primary.second,
                    primaryYear)
            }.onFailure {
                CrashLog.record(this, "notification-poster-fetch", it)
            }.getOrNull()
            if (bmp != null) encodeArtwork(notificationArtwork(bmp, wide = true))?.let {
                return it to PlayCardMetadata.ART_POSTER }
        }
        // 3) Embedded cover, else an extracted frame.
        if (includeFrame) {
            val bmp = runCatching { extractArtworkBitmap(item) }
                .getOrNull()
            if (bmp != null) encodeArtwork(notificationArtwork(bmp, wide = true))?.let {
                return it to PlayCardMetadata.ART_FRAME }
        }
        // 4) App logo — provisional, never final.
        val logo = fallbackArtworkBytes()
        return logo to if (logo != null) PlayCardMetadata.ART_LOGO
            else PlayCardMetadata.ART_NONE
    }

    private fun avgLuminance(bmp: Bitmap): Double {
        val stepX = maxOf(1, bmp.width / 32)
        val stepY = maxOf(1, bmp.height / 32)
        var sum = 0.0
        var n = 0
        var y = stepY / 2
        while (y < bmp.height) {
            var x = stepX / 2
            while (x < bmp.width) {
                val px = bmp.getPixel(x, y)
                sum += 0.299 * android.graphics.Color.red(px) +
                    0.587 * android.graphics.Color.green(px) +
                    0.114 * android.graphics.Color.blue(px)
                n++
                x += stepX
            }
            y += stepY
        }
        return if (n == 0) 0.0 else sum / n
    }

    /** Embedded cover, else a frame. HEVC Main10 files often
     *  return a black sync frame (fade/logo/opening) or null at
     *  one timestamp: try several positions and both seek modes,
     *  reject near-black, keep the brightest usable frame. */
    private fun extractArtworkBitmap(item: MediaItem): Bitmap? {
        val retriever = MediaMetadataRetriever()
        try {
            val uri = item.localConfiguration?.uri
                ?: Uri.parse(item.mediaId)
            when (uri.scheme?.lowercase()) {
                "http", "https" -> retriever.setDataSource(
                    uri.toString(), HashMap())
                else -> retriever.setDataSource(this, uri)
            }
            retriever.embeddedPicture?.let { pic ->
                BitmapFactory.decodeByteArray(pic, 0, pic.size)
                    ?.takeIf {
                        !PlayCardMetadata.isNearBlack(avgLuminance(it))
                    }?.let { return it }
            }
            val durMs = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val atUs = if (durMs > 0) listOf(0.25, 0.5, 0.1, 0.75)
                .map { (durMs * 1000 * it).toLong() }
            else listOf(5_000_000L, 15_000_000L, 30_000_000L)
            var brightest: Bitmap? = null
            var brightestLum = 0.0
            for (t in atUs) {
                val frame = runCatching {
                    retriever.getFrameAtTime(t,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }.getOrNull() ?: runCatching {
                    retriever.getFrameAtTime(t,
                        MediaMetadataRetriever.OPTION_CLOSEST)
                }.getOrNull() ?: continue
                val lum = avgLuminance(frame)
                if (lum > brightestLum) {
                    brightest = frame
                    brightestLum = lum
                }
                // Clearly usable: stop, do not decode more HEVC.
                if (lum >= 24.0) return frame
            }
            return brightest?.takeIf {
                !PlayCardMetadata.isNearBlack(brightestLum) }
        } finally { runCatching { retriever.release() } }
    }

    @Synchronized
    private fun artworkBitmap(mediaId: String?,
                              data: ByteArray?): Bitmap? {
        if (data == null || data.isEmpty()) return null
        val key = (mediaId ?: "") + ":" + data.size + ":" +
            data.contentHashCode()
        if (key == cachedArtKey) return cachedArtBitmap
        val bmp = runCatching {
            BitmapFactory.decodeByteArray(data, 0, data.size)
        }.getOrNull()
        cachedArtKey = key
        cachedArtBitmap = bmp
        return bmp
    }

    private val metadataListener = object : Player.Listener {
        override fun onMediaItemTransition(item: MediaItem?,
                                           reason: Int) {
            // Single artwork system: ensureNotificationMetadata
            // (poster -> embedded -> frame -> logo, sanitized,
            // vault-generic). MediaCard only renders the card
            // from that metadata; no second artwork path.
            realPlayer?.let { ensureNotificationMetadata(it) }
        }
        override fun onMediaMetadataChanged(
            mediaMetadata: MediaMetadata) {
            realPlayer?.let { ensureNotificationMetadata(it) }
        }
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY)
                realPlayer?.let { ensureNotificationMetadata(it) }
        }
    }

    /**
     * Decoder fallback: hardware decoder first (fast, low battery);
     * enableDecoderFallback lets ExoPlayer try the next decoder when
     * one fails to initialise (e.g. HEVC Main10 / AAC 5.1 on weak
     * phones). If playback still errors, the UI sends
     * seb.decoder_fallback and we rebuild preferring software.
     *
     * Verified against nextlib-media3ext 0.9.0 bytecode:
     * NextRenderersFactory inserts FfmpegVideoRenderer /
     * FfmpegAudioRenderer at out.size()-1 under
     * EXTENSION_RENDERER_MODE_PREFER, i.e. immediately BEFORE the
     * core MediaCodec renderer of the same type. So in fallback
     * FFmpeg is genuinely tried first for video and audio; the
     * MediaCodecSelector below only orders the MediaCodec
     * renderers behind it. That ordering is VIDEO-only (see
     * PlayCardMetadata.decoderRank): the old sort also reordered
     * audio, putting weak c2 audio decoders ahead of the
     * platform E-AC-3/Atmos (audio/eac3, audio/eac3-joc) path.
     */
    private fun buildPlayer(preferSoftware: Boolean): ExoPlayer {
        val selector = MediaCodecSelector { mimeType, requiresSecure, requiresTunneling ->
            val infos = MediaCodecUtil.getDecoderInfos(
                mimeType, requiresSecure, requiresTunneling)
            if (preferSoftware && mimeType.startsWith("video/"))
                infos.sortedBy {
                    PlayCardMetadata.decoderRank(mimeType, it.name,
                        it.softwareOnly, it.hardwareAccelerated)
                }
            else infos
        }
        // v2.6.1 crash guard: normal playback is hardware-only via
        // Media3 DefaultRenderersFactory. NextLib FFmpeg native code
        // is loaded ONLY on explicit software fallback (decoder
        // error / black-frame watchdog), never on every video start,
        // so a native FFmpeg fault cannot crash ordinary playback.
        // v2.7.1: audio-delay processor in the sink (exact
        // passthrough at 0ms). Both factories share the sink.
        fun sebAudioSink(
            context: android.content.Context,
            enableFloatOutput: Boolean,
            enableAudioTrackPlaybackParams: Boolean
        ): androidx.media3.exoplayer.audio.AudioSink =
            androidx.media3.exoplayer.audio.DefaultAudioSink
                .Builder(context)
                .setAudioProcessors(arrayOf(AudioDelayProcessor()))
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(
                    enableAudioTrackPlaybackParams)
                .build()
        val renderers: DefaultRenderersFactory = if (preferSoftware) {
            runCatching {
                object : io.github.anilbeesetti.nextlib.media3ext
                    .ffdecoder.NextRenderersFactory(this@PlaybackService) {
                    override fun buildAudioSink(
                        context: android.content.Context,
                        enableFloatOutput: Boolean,
                        enableAudioTrackPlaybackParams: Boolean
                    ) = sebAudioSink(context, enableFloatOutput,
                        enableAudioTrackPlaybackParams)
                }
                    .setEnableDecoderFallback(true)
                    .setExtensionRendererMode(
                        DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
                    .setMediaCodecSelector(selector)
            }.onFailure { CrashLog.record(this, "nextlib-init", it) }
                .getOrElse {
                    object : DefaultRenderersFactory(this) {
                        override fun buildAudioSink(
                            context: android.content.Context,
                            enableFloatOutput: Boolean,
                            enableAudioTrackPlaybackParams: Boolean
                        ) = sebAudioSink(context, enableFloatOutput,
                            enableAudioTrackPlaybackParams)
                    }
                        .setEnableDecoderFallback(true)
                        .setMediaCodecSelector(selector)
                }
        } else {
            object : DefaultRenderersFactory(this) {
                override fun buildAudioSink(
                    context: android.content.Context,
                    enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParams: Boolean
                ) = sebAudioSink(context, enableFloatOutput,
                    enableAudioTrackPlaybackParams)
            }
                .setEnableDecoderFallback(true)
                .setExtensionRendererMode(
                    DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
                .setMediaCodecSelector(selector)
        }
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(10_000, 30_000, 1_000, 2_000)
            .setPrioritizeTimeOverSizeThresholds(false)
            .setTargetBufferBytes(24 * 1024 * 1024)
            // 20s behind playhead for repeated -10s, capped bytes
            // above so weak phones do not OOM on big MKVs.
            .setBackBuffer(20_000, true)
            .build()
        val player = ExoPlayer.Builder(this, renderers)
            .setLoadControl(loadControl)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(), true
            )
            // Keyframe-snapped seeks: exact seeks in MKV/HEVC force
            // decode-from-keyframe and long buffering on weak phones.
            .setSeekParameters(
                androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC)
            // QS tile / lock-screen rewind & fast-forward = ±10s,
            // matching the card buttons (defaults are 5s/15s).
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK) // v2.7.1 audit M9: http/torrent screen-off must hold Wi-Fi
            .build()
        Settings.init(this)
        attachCoreListener(player, preferSoftware)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            // Saved preference first (v2.8.0, Shehab authorised
            // this line): English-first here flipped Arabic
            // picks back to English at player creation.
            .setPreferredTextLanguages(
                Settings.prefSubLang.ifBlank { "en" }, "en", "ar")
            .setSelectUndeterminedTextLanguage(true)
            .build()
        return player
    }

    /**
     * Authoritative player-core facts from the REAL ExoPlayer
     * (v2.7.1): first rendered frame, decoder name, video size,
     * track format, errors -> PlayerCoreState + diagnostics log.
     * The activity's MediaController callbacks are session
     * forwards and must not be the only evidence for poster /
     * watchdog / orientation decisions (v2.7.0 all-black trial).
     * Callbacks from a replaced player are ignored by identity.
     */
    private fun attachCoreListener(player: ExoPlayer,
                                   software: Boolean) {
        player.addAnalyticsListener(object : AnalyticsListener {
            private fun current(): Boolean = realPlayer === player ||
                realPlayer == null
            override fun onRenderedFirstFrame(
                eventTime: AnalyticsListener.EventTime,
                output: Any, renderTimeMs: Long) {
                if (!current()) return
                val id = player.currentMediaItem?.mediaId ?: ""
                PlayerCoreState.update { it.copy(
                    mediaId = id, firstFrameMediaId = id,
                    firstFrameAtElapsedMs =
                        android.os.SystemClock.elapsedRealtime(),
                    lastError = "") }
                PlayerDiagnostics.record(this@PlaybackService,
                    "first-frame",
                    (if (PlayerCoreState.snapshot.surfaceAttached)
                        "" else "WARN no-surface ") +
                        PlayerDiagnostics.snapshotLine())
            }
            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long) {
                if (!current()) return
                PlayerCoreState.update { it.copy(
                    decoderName = decoderName,
                    softwareDecoder = software ||
                        decoderName.contains("ffmpeg", true) ||
                        decoderName.startsWith("c2.android", true) ||
                        decoderName.startsWith("OMX.google", true),
                    mediaId = player.currentMediaItem?.mediaId
                        ?: it.mediaId) }
                // code173: name + init ms; hung c2.unisoc repeats
                // same name, slow software init shows large ms.
                PlayerDiagnostics.record(this@PlaybackService,
                    "decoder-init",
                    "dec=$decoderName ms=$initializationDurationMs " +
                        "sw=${if (software) 1 else 0} " +
                        "gen=${PlayerCoreState.snapshot.decoderGeneration} " +
                        PlayerDiagnostics.snapshotLine())
            }
            override fun onVideoSizeChanged(
                eventTime: AnalyticsListener.EventTime,
                videoSize: androidx.media3.common.VideoSize) {
                if (!current()) return
                val rot = videoSize.unappliedRotationDegrees % 180 != 0
                PlayerCoreState.update { it.copy(
                    width = if (rot) videoSize.height else videoSize.width,
                    height = if (rot) videoSize.width else videoSize.height,
                    mediaId = player.currentMediaItem?.mediaId
                        ?: it.mediaId) }
            }
            override fun onTracksChanged(
                eventTime: AnalyticsListener.EventTime,
                tracks: Tracks) {
                if (!current()) return
                val fmt = tracks.groups
                    .filter { it.type == C.TRACK_TYPE_VIDEO }
                    .firstNotNullOfOrNull { g ->
                        (0 until g.length)
                            .firstOrNull { g.isTrackSelected(it) }
                            ?.let { g.getTrackFormat(it) } }
                    ?: tracks.groups
                        .firstOrNull { it.type == C.TRACK_TYPE_VIDEO &&
                            it.length > 0 }?.getTrackFormat(0)
                if (fmt != null) PlayerCoreState.update { it.copy(
                    codecLabel = CodecCompat.codecLabelFor(
                        fmt.codecs, fmt.sampleMimeType),
                    fps = fmt.frameRate, bitrate = fmt.bitrate,
                    width = if (it.width > 0) it.width else fmt.width,
                    height = if (it.height > 0) it.height else fmt.height,
                    mediaId = player.currentMediaItem?.mediaId
                        ?: it.mediaId) }
            }
            override fun onVideoFrameProcessingOffset(
                eventTime: AnalyticsListener.EventTime,
                totalProcessingOffsetUs: Long,
                frameCount: Int) {
                if (!current()) return
                // code170: the count lives on DecoderCounters,
                // reported here — ExoPlayer has no such property.
                PlayerCoreState.update { it.copy(
                    frameOffsetCount =
                        it.frameOffsetCount + frameCount) }
            }
            override fun onPlayerError(
                eventTime: AnalyticsListener.EventTime,
                error: androidx.media3.common.PlaybackException) {
                if (!current()) return
                PlayerCoreState.update { it.copy(
                    lastError = error.errorCodeName) }
                // code169: short facts only — the exception
                // message carries the URI and the sanitizer
                // turned the whole line into [redacted].
                val exChain = generateSequence(error.cause) {
                    it.cause }.take(3)
                    .joinToString(">") { it.javaClass.simpleName }
                PlayerDiagnostics.record(this@PlaybackService,
                    "player-error",
                    "code=${error.errorCode} " +
                        "name=${error.errorCodeName} ex=$exChain " +
                        "state=${player.playbackState} " +
                        "pwr=${player.playWhenReady} " +
                        PlayerDiagnostics.snapshotLine())
                // code171 root cause: software switch depended
                // solely on the UI MediaController listener +
                // foreground/attempt state. Code170 diagnostics:
                // hardware HEVC Main10 4003 repeated, gen=0, no
                // player-error-recovery/repair-step log at all.
                // The service owns the real player: switch here.
                val mediaId = player.currentMediaItem?.mediaId
                val fmt = player.currentTracks.groups
                    .filter { it.type == C.TRACK_TYPE_VIDEO }
                    .firstNotNullOfOrNull { g ->
                        (0 until g.length).firstOrNull {
                            g.isTrackSelected(it) }
                            ?.let { g.getTrackFormat(it) } }
                    ?: player.currentTracks.groups.firstOrNull {
                        it.type == C.TRACK_TYPE_VIDEO && it.length > 0
                    }?.getTrackFormat(0)
                val noFrameYet = mediaId == null ||
                    PlayerCoreState.snapshot.firstFrameMediaId != mediaId
                if (SebCodecGate.serviceShouldSwitchToSoftware(
                        error, software, noFrameYet,
                        SebCodecGate.isRisky(fmt))) {
                    PlayerDiagnostics.record(this@PlaybackService,
                        "service-software-switch",
                        "code=${error.errorCode} " +
                            PlayerDiagnostics.snapshotLine())
                    // Timeout remembers FILE only, not codec
                    // class (code173): a hang is weaker evidence
                    // than a rejection.
                    runCatching { DecoderMemory.record(
                        this@PlaybackService, mediaId, fmt,
                        error.errorCode != 1003) }
                    mainHandler.post { switchToSoftwareDecoder() }
                }
            }
        })
    }

    /**
     * Rebuild the player with the requested decoder preference, keeping
     * queue/position/playWhenReady. Track overrides from the old player
     * reference its track groups, so they are stripped and rebuilt by
     * type+language once the new player reports its tracks (cleared
     * safely when no language match exists).
     */
    private fun rebuildPlayer(preferSoftware: Boolean,
                              force: Boolean = false) {
        if (!force && preferSoftwareDecoder == preferSoftware) return
        val old = realPlayer ?: return
        val items = (0 until old.mediaItemCount).map { old.getMediaItemAt(it) }
        val index = old.currentMediaItemIndex.coerceAtLeast(0)
        val position = old.currentPosition.coerceAtLeast(0)
        val playWhenReady = old.playWhenReady
        val speed = old.playbackParameters
        // Remember manual audio/text choices by language, not group id.
        val selected = mutableListOf<Triple<Int, String?, String?>>()
        for (group in old.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_AUDIO &&
                group.type != C.TRACK_TYPE_TEXT) continue
            for (i in 0 until group.length) if (group.isTrackSelected(i)) {
                val f = group.getTrackFormat(i)
                selected += Triple(group.type, f.language, f.label)
            }
        }
        val trackParams = old.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .build()
        val repeat = old.getRepeatMode()
        val shuffle = old.shuffleModeEnabled
        val volume = old.volume
        var builtSoftware = preferSoftware
        val fresh = runCatching { buildPlayer(preferSoftware = preferSoftware) }
            .onFailure { CrashLog.record(this, "rebuild-player", it) }
            .getOrElse {
                // v2.7.1 (audit H4): a failed software build must not
                // latch the flag — that killed every later fallback.
                builtSoftware = false
                buildPlayer(preferSoftware = false)
            }
        preferSoftwareDecoder = builtSoftware
        fresh.trackSelectionParameters = trackParams
        fresh.setRepeatMode(repeat)
        fresh.shuffleModeEnabled = shuffle
        fresh.volume = volume
        if (items.isNotEmpty()) fresh.setMediaItems(items, index, position)
        fresh.playbackParameters = speed
        if (selected.isNotEmpty()) {
            fresh.addListener(object : Player.Listener {
                override fun onTracksChanged(tracks: Tracks) {
                    fresh.removeListener(this)
                    var builder = fresh.trackSelectionParameters.buildUpon()
                    for ((type, lang, label) in selected) {
                        // Only restore a manual audio/text choice
                        // the NEW player can actually render.
                        // Forcing an unsupported Atmos/DDP track
                        // back on used to error the whole player
                        // (video included); leaving it unforced
                        // lets track selection pick a supported
                        // track, and in software fallback FFmpeg
                        // makes eac3/eac3-joc supported again.
                        val match = tracks.groups.firstOrNull { g ->
                            g.type == type && (0 until g.length).any { i ->
                                val f = g.getTrackFormat(i)
                                g.isTrackSupported(i) &&
                                    ((lang != null && f.language == lang) ||
                                        (label != null && f.label == label))
                            }
                        } ?: continue
                        val idx = (0 until match.length).firstOrNull { i ->
                            val f = match.getTrackFormat(i)
                            match.isTrackSupported(i) &&
                                ((lang != null && f.language == lang) ||
                                    (label != null && f.label == label))
                        } ?: continue
                        builder = builder
                            .setOverrideForType(
                                TrackSelectionOverride(match.mediaTrackGroup, idx))
                            .setTrackTypeDisabled(type, false)
                    }
                    fresh.trackSelectionParameters = builder.build()
                }
            })
        }
        // v2.7.1 (audit H4): stop the old decoder before the new
        // one prepares — two live decoders = double audio +
        // decoder contention on weak phones.
        old.pause()
        fresh.addListener(metadataListener)
        realPlayer = fresh
        // New decoder generation: first-frame evidence from the
        // old decoder is void, and the UI rebinds its surface to
        // the swapped session player on seeing the bump (a
        // surface left pointing at the released player is a
        // classic black-with-audio after fallback).
        PlayerCoreState.update { it.copy(
            decoderGeneration = it.decoderGeneration + 1,
            firstFrameMediaId = "", decoderName = "",
            softwareDecoder = preferSoftwareDecoder,
            mediaId = items.getOrNull(index)?.mediaId ?: it.mediaId) }
        PlayerDiagnostics.record(this, "decoder-rebuild",
            "software=$preferSoftwareDecoder " +
                PlayerDiagnostics.snapshotLine())
        session?.setPlayer(CardPlayer(fresh))
        // Release the old decoder BEFORE the fresh one prepares:
        // pause alone keeps the hardware codec instance alive,
        // and weak SoCs may refuse a second instance of the
        // same codec (fresh init fails / renders nothing).
        old.release()
        // Re-attach the controller's surface to the fresh decoder
        // BEFORE prepare/playWhenReady, so the first frame has
        // somewhere to go: setPlayer does not carry it over, and
        // the UI rebind can race a destroyed/invalid surface
        // (black + audio after fallback). Only a still-valid
        // surface is re-attached; the UI callback force-rebinds
        // on surfaceCreated anyway.
        val stash = lastVideoSurface
        if (stash != null && stash.isValid) {
            runCatching { fresh.setVideoSurface(stash) }
                .onSuccess {
                    PlayerCoreState.update {
                        it.copy(surfaceAttached = true) }
                    PlayerDiagnostics.record(this,
                        "surface-reattach-service",
                        PlayerDiagnostics.snapshotLine())
                }
                .onFailure {
                    CrashLog.record(this, "surface-reattach", it) }
        } else {
            PlayerCoreState.update {
                it.copy(surfaceAttached = false) }
            PlayerDiagnostics.record(this,
                "surface-reattach-service",
                "no valid stashed surface; UI rebind required " +
                    PlayerDiagnostics.snapshotLine())
        }
        fresh.prepare()
        // Respect the user's pause: never force play() over it.
        fresh.playWhenReady = playWhenReady
        ensureNotificationMetadata(fresh)
    }

    private fun switchToSoftwareDecoder() {
        // Stale-flag guard (code171): flag can say software while
        // the live decoder is hardware (FFmpeg renderer fell back
        // inside the same player, or a reset raced). Trust the
        // decoder name, not the flag: force the rebuild then.
        val live = PlayerCoreState.snapshot.decoderName
        val liveHardware = live.isNotBlank() &&
            !live.contains("ffmpeg", true) &&
            !live.startsWith("c2.android", true) &&
            !live.startsWith("OMX.google", true)
        rebuildPlayer(preferSoftware = true, force = liveHardware)
    }

    /**
     * Software-decoder preference is per-queue, not sticky for the
     * whole session: a genuinely new queue from the UI goes back to
     * the hardware decoder first. Same-queue re-sets (subtitle attach
     * replace, resume) keep the fallback that made this file play.
     */
    private fun resetDecoderForNewQueue(newIds: List<String>) {
        if (!preferSoftwareDecoder || newIds.isEmpty()) return
        val currentIds = realPlayer?.let { pl ->
            (0 until pl.mediaItemCount).map { pl.getMediaItemAt(it).mediaId }
        } ?: emptyList()
        if (newIds != currentIds) rebuildPlayer(preferSoftware = false)
    }

    private fun audioSessionId(): Int = realPlayer?.audioSessionId ?: 0

    private val ticker = android.os.Handler(android.os.Looper.getMainLooper())
    private var lastTickMs = 0L
    // Watch-time credit held back while PlayerActivity is in the
    // foreground: recordWatchMs can unlock a badge and its toast
    // must never land over the playing video (v2.7.0 trial).
    // Flushed as soon as the player leaves the foreground or
    // playback pauses; credit is delayed, never lost (except a
    // process kill inside one viewing session).
    private var pendingWatchMs = 0L
    private fun flushPendingWatch() {
        if (pendingWatchMs > 0) {
            Achievements.recordWatchMs(this, pendingWatchMs)
            pendingWatchMs = 0L
        }
    }
    // Achievements watch time: credit actual playing time in 5s chunks
    // (speed-aware, capped), including background/PiP playback. Seeking
    // never inflates it; paused time is never credited.
    private val tick = object : Runnable {
        override fun run() {
            val player = realPlayer
            val now = System.currentTimeMillis()
            if (player != null && player.isPlaying && lastTickMs > 0) {
                val elapsed = (now - lastTickMs).coerceIn(0, 8_000)
                val speed = runCatching { player.playbackParameters.speed }
                    .getOrDefault(1f).coerceIn(0.25f, 4f)
                if (elapsed > 0) {
                    val credit = (elapsed * speed).toLong()
                    if (PlayerActivity.foreground) {
                        pendingWatchMs += credit
                    } else {
                        flushPendingWatch()
                        Achievements.recordWatchMs(
                            this@PlaybackService, credit)
                    }
                }
            }
            // Only flush once the player UI is gone: a paused but
            // still-foreground player must not get the toast either.
            if (!PlayerActivity.foreground) flushPendingWatch()
            lastTickMs = now
            ticker.postDelayed(this, 5_000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        MediaCard.ensureChannel(this)
        CrashLog.install(this)
        val player = buildPlayer(preferSoftware = false)
        realPlayer = player
        // PlaybackClock tick: sample the REAL player 4x/s on main.
        // Reads realPlayer (not the captured first instance) so a
        // decoder rebuild keeps feeding the same clock.
        mainHandler.post(object : Runnable {
            override fun run() {
                realPlayer?.let { PlaybackClock.update(it) }
                mainHandler.postDelayed(this, 250L)
            }
        })
        // Tap on the card opens the player. No "uris" extra:
        // PlayerActivity reattaches to the live queue/position
        // (existing activity gets onNewIntent and just comes
        // forward; a fresh one keeps the service queue untouched).
        val sessionActivity = PendingIntent.getActivity(
            this, MediaCard.REQ_SESSION_ACTIVITY,
            Intent(this, PlayerActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("open_player", true)
            },
            PendingIntent.FLAG_IMMUTABLE or
                PendingIntent.FLAG_UPDATE_CURRENT)
        val back10 = SessionCommand("seb.seek_back_10", Bundle.EMPTY)
        val fwd10 = SessionCommand("seb.seek_fwd_10", Bundle.EMPTY)
        val decoderFallback = SessionCommand("seb.decoder_fallback", Bundle.EMPTY)
        val newQueue = SessionCommand("seb.new_queue", Bundle.EMPTY)
        val audioSession = SessionCommand("seb.audio_session", Bundle.EMPTY)
        val audioDelay = SessionCommand("seb.audio_delay", Bundle.EMPTY)
        session = MediaSession.Builder(this, CardPlayer(player))
            .setSessionActivity(sessionActivity)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(session: MediaSession,
                                       controller: MediaSession.ControllerInfo): ConnectionResult {
                    // Only SeB itself may send seb.* custom
                    // commands (decoder switch, new queue). System
                    // UI / Bluetooth / Android Auto / OEM QS tiles
                    // get the standard player commands plus ±10s
                    // as player-command buttons in the secondary
                    // slots, so the tile controls always work
                    // without exposing internal commands.
                    val own = controller.packageName == packageName
                    val layout = if (own) listOf(
                        CommandButton.Builder(CommandButton.ICON_SKIP_BACK_10)
                            .setSessionCommand(back10)
                            .setDisplayName("Back 10 seconds")
                            .setSlots(CommandButton.SLOT_BACK_SECONDARY)
                            .build(),
                        CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD_10)
                            .setSessionCommand(fwd10)
                            .setDisplayName("Forward 10 seconds")
                            .setSlots(CommandButton.SLOT_FORWARD_SECONDARY)
                            .build()
                    ) else listOf(
                        CommandButton.Builder(CommandButton.ICON_SKIP_BACK_10)
                            .setPlayerCommand(Player.COMMAND_SEEK_BACK)
                            .setDisplayName("Back 10 seconds")
                            .setSlots(CommandButton.SLOT_BACK_SECONDARY)
                            .build(),
                        CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD_10)
                            .setPlayerCommand(Player.COMMAND_SEEK_FORWARD)
                            .setDisplayName("Forward 10 seconds")
                            .setSlots(CommandButton.SLOT_FORWARD_SECONDARY)
                            .build()
                    )
                    val builder = ConnectionResult
                        .AcceptedResultBuilder(session)
                        .setCustomLayout(layout)
                        .setMediaButtonPreferences(layout)
                    if (!own) {
                        // External controllers (SystemUI, Bluetooth,
                        // Auto, OEM tiles) get transport + the
                        // read-only commands the tile needs to
                        // render — never queue edits, track
                        // selection, speed, volume or repeat/shuffle.
                        builder.setAvailablePlayerCommands(
                            Player.Commands.Builder()
                                .add(Player.COMMAND_PLAY_PAUSE)
                                .add(Player.COMMAND_STOP)
                                .add(Player.COMMAND_SEEK_BACK)
                                .add(Player.COMMAND_SEEK_FORWARD)
                                .add(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
                                .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                                .add(Player.COMMAND_SEEK_TO_NEXT)
                                .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                                .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                                .add(Player.COMMAND_GET_CURRENT_MEDIA_ITEM)
                                .add(Player.COMMAND_GET_METADATA)
                                .add(Player.COMMAND_GET_TIMELINE)
                                .add(Player.COMMAND_GET_AUDIO_ATTRIBUTES)
                                .build())
                    }
                    if (own) {
                        builder.setAvailableSessionCommands(
                            ConnectionResult.DEFAULT_SESSION_COMMANDS
                                .buildUpon()
                                .add(back10).add(fwd10)
                                .add(decoderFallback).add(newQueue)
                                .add(audioSession).add(audioDelay).build())
                    }
                    return builder.build()
                }
                override fun onCustomCommand(session: MediaSession,
                                             controller: MediaSession.ControllerInfo,
                                             customCommand: SessionCommand,
                                             args: Bundle): ListenableFuture<SessionResult> {
                    if (controller.packageName != packageName)
                        return Futures.immediateFuture(SessionResult(
                            SessionResult.RESULT_ERROR_NOT_SUPPORTED))
                    val pl = realPlayer ?: session.player
                    when (customCommand.customAction) {
                        "seb.seek_back_10" -> pl.seekBack()
                        "seb.decoder_fallback" -> switchToSoftwareDecoder()
                        "seb.new_queue" -> resetDecoderForNewQueue(
                            args.getStringArrayList("ids") ?: emptyList())
                        "seb.audio_session" -> Unit // answered via extras below
                        "seb.audio_delay" ->
                            AudioDelay.delayMs = args.getLong("ms", 0L)
                        // seekForward() honours the 10s increment
                        // and clamps itself; a manual seekTo against
                        // an unknown duration (live/stream, duration
                        // == TIME_UNSET) clamped to 0 and restarted.
                        "seb.seek_fwd_10" -> pl.seekForward()
                    }
                    // Real audio session id so boost/EQ attach to SeB's
                    // own output (and can re-attach after a decoder
                    // switch, which creates a new session).
                    val extras = Bundle().apply {
                        putInt("audioSessionId", audioSessionId())
                    }
                    return Futures.immediateFuture(
                        SessionResult(SessionResult.RESULT_SUCCESS, extras))
                }
            }).build()
        player.addListener(metadataListener)
        // Our own provider (title/artwork/actions guaranteed
        // above). MediaSessionService owns startForeground with
        // type mediaPlayback (manifest) using this notification.
        runCatching {
            // media3 1.7.1 Provider is a 2-method Java interface
            // (no SAM lambda): implement both methods.
            setMediaNotificationProvider(object : MediaNotification.Provider {
                override fun createNotification(
                    session: MediaSession,
                    customLayout: ImmutableList<CommandButton>,
                    actionFactory: MediaNotification.ActionFactory,
                    onNotificationChangedCallback: MediaNotification.Provider.Callback
                ): MediaNotification {
                    notificationCallback = onNotificationChangedCallback
                    return MediaNotification(MediaCard.NOTIFICATION_ID,
                        MediaCard.build(this@PlaybackService, session))
                }

                override fun handleCustomCommand(
                    session: MediaSession, action: String, extras: Bundle
                ): Boolean = false
            })
        }.onFailure { CrashLog.record(this, "notification-provider", it) }
        lastTickMs = System.currentTimeMillis()
        ticker.postDelayed(tick, 5_000)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        // Every controller gets the session. The old package
        // whitelist (systemui/bluetooth/projection only) silently
        // refused OEM QS/lock-screen controllers (Xiaomi, Samsung,
        // Transsion...) — a dead tile with suspect controls.
        // Internal seb.* commands stay own-package-only in
        // onConnect/onCustomCommand above.
        return session
    }

    override fun onTaskRemoved(rootIntent: android.content.Intent?) {
        // Swiping SeB away from Recents means close it fully: stop
        // playback and remove the media notification. Background play
        // still works while the task exists (Home / screen off / PiP).
        realPlayer?.run { pause(); stop(); clearMediaItems() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        flushPendingWatch()
        ticker.removeCallbacks(tick)
        mainHandler.removeCallbacksAndMessages(null)
        artworkRetryScheduled.clear()
        repostScheduled = false
        session?.release()
        session = null
        realPlayer?.release()
        realPlayer = null
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 1001
        // Single source of truth for the clock (v2.8.1): the UI
        // MediaController computes currentPosition from the last
        // session state update; when those updates stop, picture
        // keeps rendering direct from this player while the
        // controller number freezes at resume (trial 1:12:21 for
        // 60s, subtitle line stuck). Same process, so subtitle +
        // seek-bar clocks read the REAL player position here;
        // controller stays for commands/surface/session only.
        @Volatile var currentRealPlayer: ExoPlayer? = null
            private set
        @Volatile var currentPlayer: Player? = null
        fun realPositionMs(): Long? =
            currentRealPlayer?.let {
                runCatching { it.currentPosition }.getOrNull() }
    }
}

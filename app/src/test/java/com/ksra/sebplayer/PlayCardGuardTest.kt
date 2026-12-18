package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Play card (media notification / QS tile) guards, v2.6.9.
 * Regression: "Love (2015)" showed truncated "This..." with no
 * poster because ExoPlayer's embedded-tag metadata overrode the
 * clean item title and artwork attachment was racy/oversized.
 */
class PlayCardGuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        val f = candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")
        return f.readText()
    }

    // ---- title sanitizer ----

    @Test fun embeddedPlaceholderTitleFallsBackToFilename() {
        assertEquals("Love (2015)", PlayCardMetadata.cleanTitle(
            "This...",
            "content://media/external/video/media/" +
                "Love.2015.1080p.WEB-DL.x264.mkv"))
        assertEquals("Love (2015)", PlayCardMetadata.cleanTitle(
            "This…", "/storage/emulated/0/Movies/Love.2015.720p.mp4"))
    }

    @Test fun cleanTitleWinsAndKeepsFullLength() {
        assertEquals("Love", PlayCardMetadata.cleanTitle(
            "Love", "content://x/Love.2015.1080p.mkv"))
        assertEquals("This Is Us", PlayCardMetadata.cleanTitle(
            "This Is Us", "content://x/whatever.mkv"))
        assertEquals(
            "The Lord of the Rings: The Fellowship of the Ring",
            PlayCardMetadata.cleanTitle(
                "The Lord of the Rings: The Fellowship of the Ring",
                "content://x/lotr.mkv"))
    }

    @Test fun libraryBulletYearMovesOutOfTitle() {
        assertEquals("Love", PlayCardMetadata.cleanTitle(
            "Love  •  2015", "content://x/love.mkv"))
    }

    @Test fun placeholderAndJunkTitlesNeverShown() {
        for (bad in listOf("", "  ", "Video", "this video", "Unknown",
            "Untitled", null)) {
            val title = PlayCardMetadata.cleanTitle(
                bad, "content://x/1917.2019.1080p.BluRay.x265.mkv")
            assertEquals("1917 (2019)", title)
        }
        assertEquals("SeB Player", PlayCardMetadata.cleanTitle(
            "Video", "content://media/external/video/media/12345"))
        assertEquals("Dune Part Two (2024)",
            PlayCardMetadata.cleanTitle(
                "Dune.Part.Two.2024.2160p.WEB-DL.HDR.mkv", null))
    }

    @Test fun episodeFilenameTitle() {
        assertEquals("Dark S01E02", PlayCardMetadata.cleanTitle(
            "", "content://x/Dark.S01E02.720p.WEBRip.mkv"))
        assertEquals("Dark S01E02",
            PlayCardMetadata.titleFromFilename(
                "Dark.S01E02.German.1080p.mkv"))
    }

    @Test fun percentEncodedFilenameTitle() {
        assertEquals("My Movie (2020)", PlayCardMetadata.cleanTitle(
            null,
            "content://x/My%20Movie%202020%201080p.mkv"))
    }

    @Test fun placeholderDetection() {
        assertTrue(PlayCardMetadata.isPlaceholder("This..."))
        assertTrue(PlayCardMetadata.isPlaceholder("Video"))
        assertTrue(PlayCardMetadata.isPlaceholder(""))
        assertTrue(PlayCardMetadata.isPlaceholder(null))
        assertFalse(PlayCardMetadata.isPlaceholder("This Is Us"))
        assertFalse(PlayCardMetadata.isPlaceholder("Love"))
    }

    // ---- subtitle / card builder ----

    @Test fun cardSubtitleYearAndArtist() {
        assertEquals("Love" to "2015 • SeB Player",
            PlayCardMetadata.card("Love", "2015", "SeB Player",
                "content://x/Love.2015.mkv"))
        // Year already in the title: not duplicated.
        assertEquals("Love (2015)" to "SeB Player",
            PlayCardMetadata.card("This...", "2015", "SeB Player",
                "content://x/Love.2015.1080p.mkv"))
        assertEquals("Song" to "Some Artist • SeB Player",
            PlayCardMetadata.card("Song", "Some Artist", "Album",
                "content://x/song.mp3"))
        assertEquals("SeB Player" to "SeB Player",
            PlayCardMetadata.card("Video", "Unknown", null,
                "content://x/12345"))
    }

    // ---- service wiring guards ----

    @Test fun sessionMetadataIsSanitizedItemMetadata() {
        val s = source("PlaybackService.kt")
        // Wrapper overrides the embedded-tag merge.
        assertTrue(s.contains("ForwardingPlayer"))
        assertTrue(s.contains("override fun getMediaMetadata()"))
        assertTrue(s.contains("PlayCardMetadata.card("))
        // Fresh builder, every text field sanitized: no
        // buildUpon() carrying embedded description/genre/extras.
        assertTrue(s.contains(".setDescription(subtitle)"))
        assertTrue(s.contains(".setSubtitle(subtitle)"))
        assertTrue(s.contains(".setGenre(null)"))
        // Extras are rebuilt fresh: only the seb_vault flag may
        // survive (dropping it leaked vault title/artwork on the
        // next sanitize pass).
        assertFalse(s.contains(".setExtras(null)"))
        assertTrue(s.contains("putBoolean(\"seb_vault\", true)"))
        assertTrue(s.contains("vault = true"))
        assertTrue(s.contains("extrasNeedSanitize("))
        assertFalse(s.contains("meta.buildUpon()"))
        assertFalse(s.contains("item.mediaMetadata.buildUpon()"))
        // MediaSessionImpl copies the onMediaMetadataChanged
        // EVENT ARGUMENT into platform metadata, so listeners
        // must be wrapped and the argument sanitized.
        assertTrue(s.contains("override fun addListener"))
        assertTrue(s.contains("override fun onMediaMetadataChanged"))
        assertTrue(s.contains("override fun onPlaylistMetadataChanged"))
        assertTrue(s.contains("override fun getPlaylistMetadata()"))
        // Session is built around the wrapper, and rebuild swaps
        // in a fresh wrapper (never casts session.player).
        assertTrue(s.contains("MediaSession.Builder(this, CardPlayer(player))"))
        assertTrue(s.contains("session?.setPlayer(CardPlayer(fresh))"))
        assertFalse(s.contains("session?.player as? ExoPlayer"))
    }

    @Test fun customNotificationProviderWithControls() {
        val s = source("PlaybackService.kt")
        val card = source("MediaCard.kt")
        // v2.8.1: MediaCard renders the single MediaStyle
        // notification; the service registers it as the
        // MediaNotification.Provider (2-method interface in
        // media3 1.7.1, no SAM lambda). Old custom provider
        // deleted, no dual notification systems.
        assertTrue(s.contains("object : MediaNotification.Provider"))
        assertTrue(s.contains("MediaCard.build(this@PlaybackService, session)"))
        assertTrue(s.contains("MediaCard.ensureChannel(this)"))
        assertFalse(s.contains("CardNotificationProvider"))
        assertFalse(card.contains(".setSubText("))
        assertFalse(card.contains(".setTicker("))
        assertFalse(s.contains("DefaultMediaNotificationProvider"))
        // MediaStyle + session token = shade controls + QS tile.
        assertTrue(card.contains(
            "MediaStyleNotificationHelper.MediaStyle(session)"))
        // Compact slots are computed from the actions the
        // player can actually perform (prev/next/seekable).
        assertTrue(card.contains("setShowActionsInCompactView(*compactIdx)"))
        assertTrue(card.contains("hasPreviousMediaItem()"))
        assertTrue(card.contains("hasNextMediaItem()"))
        assertTrue(card.contains("isCurrentMediaItemSeekable"))
        assertTrue(card.contains("availableCommands"))
        // ±10s, play/pause, prev/next actions on the card;
        // ±10s session commands stay for controllers.
        assertTrue(card.contains("Player.COMMAND_SEEK_BACK"))
        assertTrue(card.contains("Player.COMMAND_SEEK_FORWARD"))
        assertTrue(card.contains("Player.COMMAND_SEEK_TO_PREVIOUS"))
        assertTrue(card.contains("Player.COMMAND_SEEK_TO_NEXT"))
        assertTrue(s.contains("seb.seek_back_10"))
        assertTrue(s.contains("seb.seek_fwd_10"))
        assertTrue(s.contains("Player.COMMAND_PLAY_PAUSE"))
        // Tap opens player via the session activity; poster
        // large icon; immediate foreground behaviour.
        assertTrue(card.contains("setContentIntent(session.sessionActivity)"))
        assertTrue(card.contains(".setLargeIcon(art)"))
        assertTrue(card.contains("FOREGROUND_SERVICE_IMMEDIATE"))
        // Vault privacy: generic title, no artwork, secret.
        assertTrue(card.contains("VISIBILITY_SECRET"))
    }

    @Test fun channelNotSuppressedAndArtworkCapped() {
        val s = source("PlaybackService.kt")
        val card = source("MediaCard.kt")
        // v2.8.1 single channel (MediaCard), low importance so
        // it never heads-up over the film; old seb_playback
        // channel/provider deleted.
        assertTrue(card.contains("\"seb_media_card\""))
        assertTrue(card.contains("NotificationManager.IMPORTANCE_LOW"))
        assertFalse(s.contains("ensureNotificationChannel"))
        // Artwork capped for binder limits, logo fallback exists.
        assertTrue(s.contains("140_000"))
        assertTrue(s.contains("fallbackArtworkBytes()"))
        assertTrue(s.contains("embeddedPicture"))
        // Poster is fetched, not cache-only; logo/frame are
        // provisional and retry, never permanently attempted.
        assertTrue(s.contains("Poster.fetch("))
        assertTrue(s.contains("posterLookupKeys("))
        assertTrue(s.contains("ART_POSTER"))
        assertTrue(s.contains("scheduleArtworkRetry("))
        assertFalse(s.contains("artworkAttempted"))
        // Near-black HEVC sync frames are rejected, several
        // timestamps tried.
        assertTrue(s.contains("isNearBlack("))
        assertTrue(s.contains("OPTION_CLOSEST)"))
        // Single artwork system: no second MediaCard artwork
        // path fighting ensureNotificationMetadata.
        assertFalse(card.contains("artworkFor"))
        assertFalse(s.contains("MediaCard.artworkFor"))
    }

    @Test fun systemControllersNotWhitelistedOut() {
        val s = source("PlaybackService.kt")
        val onGet = s.substringAfter("override fun onGetSession")
            .substringBefore("override fun onTaskRemoved")
        assertTrue(onGet.contains("return session"))
        assertFalse(onGet.contains("com.android.systemui"))
        // ±10s in secondary slots for QS/lock screen, seek
        // increments match the buttons.
        assertTrue(s.contains("SLOT_BACK_SECONDARY"))
        assertTrue(s.contains("SLOT_FORWARD_SECONDARY"))
        assertTrue(s.contains("setSeekBackIncrementMs(10_000)"))
        assertTrue(s.contains("setSeekForwardIncrementMs(10_000)"))
        assertTrue(s.contains("setMediaButtonPreferences(layout)"))
    }

    // ---- v2.7.0: Backrooms poster + "This..." chip + decoder ----

    @Test fun backroomsCardAndSubtitleIdempotent() {
        assertEquals("Backrooms" to "2026 • SeB Player",
            PlayCardMetadata.card("Backrooms", "2026", "SeB Player",
                "content://x/Backrooms.2026.1080p.WEBRip.x265.mkv"))
        // Sanitizing an already-sanitized subtitle must not
        // suffix it again (looped sanitize checks before).
        assertEquals("2026 • SeB Player",
            PlayCardMetadata.cleanSubtitle(
                "2026 • SeB Player", "SeB Player", "Backrooms"))
        assertEquals("Some Artist • SeB Player",
            PlayCardMetadata.cleanSubtitle(
                "Some Artist • SeB Player", "Album", "Song"))
        assertEquals("2026 • SeB Player",
            PlayCardMetadata.displaySubtitle(
                "2026 • SeB Player", "SeB Player", "Backrooms"))
        assertEquals("SeB Player",
            PlayCardMetadata.displaySubtitle(
                "This...", "This...", "Backrooms"))
    }

    @Test fun posterLookupKeyVariantsCoverCacheHashMisses() {
        val keys = PlayCardMetadata.posterLookupKeys(
            "Backrooms", "Backrooms",
            "content://x/Backrooms.2026.1080p.WEBRip.x265.mkv",
            "2026 • SeB Player", 2026, episode = false)
        assertEquals(Triple("movie", "Backrooms", 2026), keys.first())
        assertTrue(keys.contains(Triple("series", "Backrooms", 2026)))
        assertTrue(keys.contains(Triple("movie", "Backrooms", null)))
        // Title variants strip year/episode/article for the
        // raw-title hash in Poster.key.
        assertEquals(listOf("Backrooms"),
            PlayCardMetadata.posterTitleVariants(
                "Backrooms (2026)", "Backrooms  •  2026", null))
        assertTrue(PlayCardMetadata.posterTitleVariants(
            "The Dark Knight", null, null)
            .containsAll(listOf("The Dark Knight", "Dark Knight")))
        assertEquals(listOf("Dark"),
            PlayCardMetadata.posterTitleVariants(
                "Dark S01E02", null, null))
        // Episodes look up series first.
        assertEquals("series", PlayCardMetadata.posterLookupKeys(
            "Dark", "Dark", "content://x/Dark.S01E02.mkv",
            "SeB Player", null, episode = true).first().first)
    }

    @Test fun posterFetchGateAndRetryBackoff() {
        assertTrue(PlayCardMetadata.shouldFetchPoster(
            "Backrooms", 2026, episode = false))
        assertTrue(PlayCardMetadata.shouldFetchPoster(
            "Dark", null, episode = true))
        // Camera clip / placeholder: no network fetch.
        assertFalse(PlayCardMetadata.shouldFetchPoster(
            "VID 20240101", null, episode = false))
        assertFalse(PlayCardMetadata.shouldFetchPoster(
            "This...", 2026, episode = false))
        // Backoff grows, caps, and never becomes "give up".
        val delays = (1..8).map {
            PlayCardMetadata.artworkRetryDelayMs(it) }
        assertEquals(delays.sorted(), delays)
        assertTrue(delays.all { it in 1_000L..300_000L })
        assertTrue(PlayCardMetadata.ART_LOGO <
            PlayCardMetadata.ART_FRAME)
        assertTrue(PlayCardMetadata.ART_FRAME <
            PlayCardMetadata.ART_POSTER)
        // Frame retry only while stuck at logo/none.
        assertTrue(PlayCardMetadata.shouldRetryFrame(
            2, PlayCardMetadata.ART_LOGO))
        assertFalse(PlayCardMetadata.shouldRetryFrame(
            2, PlayCardMetadata.ART_FRAME))
        assertFalse(PlayCardMetadata.shouldRetryFrame(
            2, PlayCardMetadata.ART_POSTER))
        assertTrue(PlayCardMetadata.isNearBlack(0.0))
        assertTrue(PlayCardMetadata.isNearBlack(11.9))
        assertFalse(PlayCardMetadata.isNearBlack(40.0))
    }

    @Test fun decoderOrderVideoSoftwareFirstAudioUntouched() {
        val video = listOf(
            Triple("c2.qti.hevc.decoder", false, true),
            Triple("c2.android.hevc.decoder", true, false),
            Triple("OMX.google.h264.decoder", true, false),
            Triple("c2.vendor.sw.decoder", true, true))
        assertEquals(
            listOf("c2.android.hevc.decoder",
                "OMX.google.h264.decoder",
                "c2.vendor.sw.decoder",
                "c2.qti.hevc.decoder"),
            PlayCardMetadata.sortDecoderNames("video/hevc", video))
        // Atmos/DDP audio order is NOT reordered: platform
        // E-AC-3 path keeps its place ahead of weak c2 audio.
        val audio = listOf(
            Triple("c2.qti.eac3.decoder", false, true),
            Triple("c2.android.eac3.decoder", true, false))
        assertEquals(audio.map { it.first },
            PlayCardMetadata.sortDecoderNames("audio/eac3-joc", audio))
        assertEquals(audio.map { it.first },
            PlayCardMetadata.sortDecoderNames("audio/eac3", audio))
    }

    @Test fun decoderFallbackWiringGuards() {
        val s = source("PlaybackService.kt")
        // FFmpeg extension renderers preferred in fallback,
        // off in normal playback.
        assertTrue(s.contains("EXTENSION_RENDERER_MODE_PREFER"))
        assertTrue(s.contains("EXTENSION_RENDERER_MODE_OFF"))
        assertTrue(s.contains("NextRenderersFactory(this@PlaybackService)"))
        // Selector reorders video only.
        assertTrue(s.contains("mimeType.startsWith(\"video/\")"))
        assertTrue(s.contains("PlayCardMetadata.decoderRank("))
        assertTrue(s.contains("setEnableDecoderFallback(true)"))
        // Manual audio/text restore only when supported by the
        // new player (unsupported Atmos must not kill video).
        assertTrue(s.contains("g.isTrackSupported(i)"))
        assertTrue(s.contains("match.isTrackSupported(i)"))
    }
}

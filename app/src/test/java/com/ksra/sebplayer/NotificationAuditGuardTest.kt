package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Notification/session audit guards.
 * P0: sanitizing a vault item stripped its seb_vault extra, so
 * the next pass treated it as a normal item and leaked the real
 * title/frame to the lock screen. P1s: dead music session after
 * cancel, no-op notification repost, undismissable paused cards,
 * dead toggle, forward-seek-to-0 on unknown duration, stale
 * music channel/duration/speed, aliased PendingIntents.
 */
class NotificationAuditGuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        val f = candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")
        return f.readText()
    }

    // ---- pure: vault extras rule ----

    @Test fun vaultExtrasRule() {
        // Vault item: only-flag extras are exactly right.
        assertFalse(PlayCardMetadata.extrasNeedSanitize(
            hasExtras = true, onlyVaultFlag = true, vault = true))
        // Vault item with no extras (path-detected) must gain flag.
        assertTrue(PlayCardMetadata.extrasNeedSanitize(
            hasExtras = false, onlyVaultFlag = false, vault = true))
        // Vault item with embedded extras must be rebuilt.
        assertTrue(PlayCardMetadata.extrasNeedSanitize(
            hasExtras = true, onlyVaultFlag = false, vault = true))
        // Normal item: any extras are junk, none is clean.
        assertTrue(PlayCardMetadata.extrasNeedSanitize(
            hasExtras = true, onlyVaultFlag = true, vault = false))
        assertFalse(PlayCardMetadata.extrasNeedSanitize(
            hasExtras = false, onlyVaultFlag = false, vault = false))
    }

    // ---- P0 vault threading ----

    @Test fun vaultFlagThreadedThroughSanitize() {
        val s = source("PlaybackService.kt")
        assertTrue(s.contains("vault: Boolean = false"))
        assertTrue(s.contains("putBoolean(\"seb_vault\", true)"))
        assertFalse(s.contains(".setExtras(null)"))
        // sanitized + replace paths both carry the flag.
        assertTrue(s.contains("item?.mediaMetadata?.mediaType, vault = true)"))
        assertTrue(s.contains("vault = vault)).build()"))
        assertTrue(s.contains("vault: Boolean =\n                                           isVaultItem(item)"))
        // needsSanitize accepts only-flag extras on vault items.
        assertTrue(s.contains("it.size() == 1"))
        assertTrue(s.contains("needsSanitize(meta, \"SeB Player\", \"SeB Player\","))
    }

    // ---- repost actually reposts, dismiss-safe ----

    @Test fun scheduleNotificationRepostReposts() {
        val s = source("PlaybackService.kt")
        val body = s.substringAfter("private fun scheduleNotificationRepost()")
            .substringBefore("private fun isCardNotificationActive")
        assertTrue(body.contains("notificationCallback"))
        assertTrue(body.contains("onNotificationChanged(notification)"))
        assertTrue(body.contains("currentMediaItem ?: return@postDelayed"))
        // Paused + dismissed card is not resurrected.
        assertTrue(body.contains("isCardNotificationActive()"))
        assertTrue(s.contains(
            "notificationCallback = onNotificationChangedCallback"))
    }

    // ---- paused dismiss + stop, both cards ----

    @Test fun pausedCardsDismissibleWithStop() {
        val card = source("MediaCard.kt")
        assertTrue(card.contains(".setDeleteIntent(stopAction(ctx))"))
        assertTrue(card.contains("\"Stop\", stopAction(ctx)"))
        assertTrue(card.contains("EXTRA_STOP"))
        assertTrue(card.contains("p.clearMediaItems()"))
        val music = source("Music.kt")
        assertTrue(music.contains(".setDeleteIntent(stop)"))
        assertTrue(music.contains("MUSIC_STOP"))
        assertTrue(music.contains("\"Stop\", stop)"))
    }

    // ---- seek forward on unknown duration ----

    @Test fun seekForwardUsesPlayerIncrement() {
        val s = source("PlaybackService.kt")
        assertTrue(s.contains("\"seb.seek_fwd_10\" -> pl.seekForward()"))
        assertTrue(s.contains("\"seb.seek_back_10\" -> pl.seekBack()"))
        val card = source("MediaCard.kt")
        assertTrue(card.contains("Player.COMMAND_SEEK_FORWARD -> p.seekForward()"))
        assertTrue(card.contains("Player.COMMAND_SEEK_BACK -> p.seekBack()"))
        assertFalse(card.contains("p.duration - 1_000"))
    }

    // ---- external controllers transport-only ----

    @Test fun externalControllersTransportOnly() {
        val s = source("PlaybackService.kt")
        assertTrue(s.contains("setAvailablePlayerCommands("))
        assertTrue(s.contains("Player.COMMAND_PLAY_PAUSE"))
        assertTrue(s.contains("Player.COMMAND_GET_METADATA"))
        val external = s.substringAfter("if (!own) {")
            .substringBefore("if (own) {")
        assertFalse(external.contains("COMMAND_SET_SHUFFLE_MODE"))
        assertFalse(external.contains("COMMAND_SET_REPEAT_MODE"))
        assertFalse(external.contains("COMMAND_SET_VOLUME"))
        assertFalse(external.contains("COMMAND_CHANGE_MEDIA_ITEMS"))
    }

    // ---- music session lifecycle ----

    @Test fun musicSessionReleasedAndRecreated() {
        val music = source("Music.kt")
        val cancel = music.substringAfter("fun cancel(ctx: Context)")
            .substringBefore("private fun ensureChannel")
        assertTrue(cancel.contains("session?.release()"))
        assertTrue(cancel.contains("session = null"))
        assertTrue(music.contains("ctx.applicationContext"))
        assertTrue(music.contains("setSessionActivity(openIntent(app))"))
        assertTrue(music.contains("if (!s.isActive)"))
        // Show after seek / prev-restart (via seek) / skip.
        assertTrue(music.contains("override fun onSeekTo"))
        val seek = music.substringAfter("fun seek(ms: Long)")
            .substringBefore("fun applySpeed")
        assertTrue(seek.contains("MusicNotify.show(c, it, playing)"))
        val prev = music.substringAfter("fun prev(ctx: Context)")
            .substringBefore("fun sleepTimer")
        assertTrue(prev.contains("seek(0)"))
    }

    // ---- music notification correctness ----

    @Test fun musicNotificationChannelDurationSpeedDedupe() {
        val music = source("Music.kt")
        assertTrue(music.contains("\"seb_music_v3\""))
        assertFalse(music.contains("seb_music_v2"))
        assertTrue(music.contains("NotificationManager.IMPORTANCE_LOW"))
        assertTrue(music.contains("setSound(null, null)"))
        assertTrue(music.contains(
            "val effDur = maxOf(song.durationMs, MusicPlayer.durationMs)"))
        assertTrue(music.contains("METADATA_KEY_DURATION, effDur"))
        assertTrue(music.contains("if (playing) MusicPlayer.speed else 0f"))
        assertTrue(music.contains("lastPostedKey"))
        assertTrue(music.contains("if (key == lastPostedKey) return"))
        // Dead style/colorized removed (MediaStyle overwrote them).
        assertFalse(music.contains("setColorized(true)"))
        val notify = music.substringAfter("object MusicNotify")
            .substringBefore("object LyricsStore")
        assertFalse(notify.contains("BigTextStyle"))
        // Constants unified: service delegates, no hard-coded id.
        val svc = source("MusicService.kt")
        assertTrue(svc.contains("const val CHANNEL_ID = MusicNotify.CHANNEL_ID"))
        assertTrue(svc.contains("const val NOTIF_ID = MusicNotify.NOTIF_ID"))
        assertFalse(notify.contains("cancel(7301)"))
        assertFalse(notify.contains("notify(7301"))
    }

    // ---- ticker: no paused repost, grace shutdown ----

    @Test fun musicTickerPausedBehaviour() {
        val svc = source("MusicService.kt")
        assertTrue(svc.contains("PAUSED_GRACE_MS"))
        assertTrue(svc.contains("shutdown(stopPlayback = false)"))
        assertTrue(svc.contains("key != lastTickerKey"))
    }

    // ---- toggle replay + focus/noisy/duck ----

    @Test fun toggleReplaysDeadPlayer() {
        val music = source("Music.kt")
        val toggle = music.substringAfter("fun toggle()")
            .substringBefore("fun seek(ms: Long)")
        assertTrue(toggle.contains("!preparing && song != null"))
        assertTrue(toggle.contains("startMs = pendingSeekMs)"))
    }

    @Test fun audioFocusNoisyDuck() {
        val music = source("Music.kt")
        assertTrue(music.contains("ACTION_AUDIO_BECOMING_NOISY"))
        assertTrue(music.contains("resumeOnFocusGain"))
        assertTrue(music.contains("AUDIOFOCUS_LOSS_TRANSIENT ->"))
        assertTrue(music.contains("setWillPauseWhenDucked(false)"))
        assertTrue(music.contains("outVolume()"))
    }

    // ---- PendingIntent identity ----

    @Test fun pendingIntentRequestCodesDistinct() {
        val music = source("Music.kt")
        val card = source("MediaCard.kt")
        val dl = source("DownloadService.kt")
        val pod = source("Podcasts.kt")
        val tor = source("Torrent.kt")
        // One distinct block per card.
        assertTrue(music.contains("730_100"))
        assertTrue(card.contains("471_100"))
        assertTrue(dl.contains("420_100"))
        assertTrue(pod.contains("stableNotificationId(show.feedUrl,"))
        assertTrue(pod.contains("base = 6_000_000"))
        assertFalse(pod.contains("show.feedUrl.hashCode()"))
        assertTrue(tor.contains("stableNotificationId(entry.id, base = 5_000_000)"))
        // Open extras route to the right place.
        assertTrue(music.contains("putExtra(\"open_music\", true)"))
        assertTrue(dl.contains("putExtra(\"open_downloads\", true)"))
        assertTrue(tor.contains("putExtra(\"open_downloads\", true)"))
        assertTrue(pod.contains("putExtra(\"podcast_feed\", show.feedUrl)"))
        assertEquals(4, listOf(471_100, 730_100, 420_100, 6_000_000)
            .distinct().size)
    }

    // ---- banner retain / morph / hide under expanded ----

    @Test fun bannerRetainClearMorphHideExpanded() {
        val banner = source("MusicBanner.kt")
        assertTrue(banner.contains("var lastSong"))
        assertTrue(banner.contains("MusicMorph.clear()"))
        assertTrue(banner.contains("var expanded by mutableStateOf(false)"))
        val shell = source("MusicShell.kt")
        assertTrue(shell.contains("visible = !MusicMorph.expanded"))
        val music = source("Music.kt")
        assertTrue(music.contains("MusicMorph.expanded = playerExpanded"))
    }
}

package com.ksra.sebplayer

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.core.app.NotificationCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaStyleNotificationHelper

/**
 * The Android media card (notification shade + Android 13+ quick settings).
 *
 * The app does not draw this card. The system draws it from the
 * MediaSession: artwork, title, subtitle, play/pause, prev/next and the
 * seek bar all come from the session's metadata and its transport
 * commands. What the app owns is three things:
 *
 *   1. a MediaSession with a real Player behind it (PlaybackService
 *      already has one: MediaSession.Builder(this, CardPlayer(player))),
 *   2. metadata on the current media item: title, artist, artworkData,
 *   3. a MediaStyle notification posted from a foreground service,
 *      linked to that session token.
 *
 * Artwork/title come from the item metadata maintained by
 * PlaybackService.ensureNotificationMetadata (single artwork system:
 * poster -> embedded -> frame -> logo, sanitized, vault-generic).
 * This file only renders the card; no second artwork path.
 */
object MediaCard {

    const val CHANNEL_ID = "seb_media_card"
    const val NOTIFICATION_ID = 4711
    // PendingIntent request codes: one distinct block per card so
    // music/download/torrent/podcast intents can never alias.
    const val REQ_SESSION_ACTIVITY = 471_100
    private const val REQ_ACTION_BASE = 471_110
    private const val REQ_TOGGLE = 471_199
    private const val REQ_STOP = 471_198

    /** Channel: created once, low importance so it never makes a sound
     *  and never heads-up over the film. */
    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
            ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(android.app.NotificationChannel(
                CHANNEL_ID, "Now playing",
                android.app.NotificationManager.IMPORTANCE_LOW).apply {
                description = "Playback controls for videos and songs"
                setShowBadge(false)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            })
        }
    }

    /**
     * The notification itself. MediaStyle + the session token is what
     * gives play/pause, prev/next and the scrub handle; the system adds
     * the output chip and the quick-settings player on Android 13+.
     */
    fun build(ctx: Context, session: MediaSession): android.app.Notification {
        ensureChannel(ctx)
        val md = session.player.mediaMetadata
        // Vault privacy (standing rule): never leak title/artwork.
        val item = session.player.currentMediaItem
        val vault = item?.mediaMetadata?.extras
            ?.getBoolean("seb_vault") == true ||
            item?.mediaId?.let { it.contains("/vault/") ||
                it.contains("vault_play") ||
                it.contains("/files/vault") } == true
        val title = if (vault) "SeB Player" else
            md.title?.toString()?.takeIf { it.isNotBlank() }
                ?: "SeB Player"
        val subtitle = if (vault) "SeB Player" else
            md.artist?.toString()?.takeIf { it.isNotBlank() }
                ?: md.albumTitle?.toString().orEmpty()
        val art = if (vault) null else md.artworkData?.let {
            BitmapFactory.decodeByteArray(it, 0, it.size)
        }
        val player = session.player
        val commands = player.availableCommands
        // Actions follow what the player can actually do: no dead
        // Previous on a single film, no ±10s on an unseekable live
        // stream. Play/pause and Stop always apply.
        data class CardAction(val icon: Int, val title: String,
                              val intent: PendingIntent,
                              val compact: Boolean)
        val actions = mutableListOf<CardAction>()
        if (player.hasPreviousMediaItem() &&
            commands.contains(Player.COMMAND_SEEK_TO_PREVIOUS))
            actions += CardAction(android.R.drawable.ic_media_previous,
                "Previous", action(ctx, Player.COMMAND_SEEK_TO_PREVIOUS),
                compact = false)
        val seekable = player.isCurrentMediaItemSeekable
        if (seekable && commands.contains(Player.COMMAND_SEEK_BACK))
            actions += CardAction(android.R.drawable.ic_media_rew,
                "Back 10 seconds", action(ctx, Player.COMMAND_SEEK_BACK),
                compact = true)
        if (commands.contains(Player.COMMAND_PLAY_PAUSE))
            actions += CardAction(
                if (player.isPlaying) android.R.drawable.ic_media_pause
                else android.R.drawable.ic_media_play,
                if (player.isPlaying) "Pause" else "Play",
                toggleAction(ctx), compact = true)
        if (seekable && commands.contains(Player.COMMAND_SEEK_FORWARD))
            actions += CardAction(android.R.drawable.ic_media_ff,
                "Forward 10 seconds",
                action(ctx, Player.COMMAND_SEEK_FORWARD), compact = true)
        if (player.hasNextMediaItem() &&
            commands.contains(Player.COMMAND_SEEK_TO_NEXT))
            actions += CardAction(android.R.drawable.ic_media_next,
                "Next", action(ctx, Player.COMMAND_SEEK_TO_NEXT),
                compact = false)
        // Stop + deleteIntent: a paused card can be swiped away or
        // stopped outright instead of lingering forever.
        actions += CardAction(android.R.drawable.ic_menu_close_clear_cancel,
            "Stop", stopAction(ctx), compact = false)
        val compactIdx = actions.indices
            .filter { actions[it].compact }.take(3).toIntArray()
        val builder = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_seb_logo)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setLargeIcon(art)
            .setContentIntent(session.sessionActivity)
            .setDeleteIntent(stopAction(ctx))
            .setOngoing(player.isPlaying)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(if (vault)
                    NotificationCompat.VISIBILITY_SECRET
                    else NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setForegroundServiceBehavior(
                NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        actions.forEach { builder.addAction(it.icon, it.title, it.intent) }
        return builder
            .setStyle(MediaStyleNotificationHelper.MediaStyle(session)
                .setShowActionsInCompactView(*compactIdx))
            .build()
    }

    private fun action(ctx: Context, command: Int): PendingIntent =
        PendingIntent.getBroadcast(ctx, REQ_ACTION_BASE + command,
            Intent(ctx, MediaCardReceiver::class.java)
                .setAction(MediaCardReceiver.ACTION)
                .putExtra(MediaCardReceiver.EXTRA_COMMAND, command),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun toggleAction(ctx: Context): PendingIntent =
        PendingIntent.getBroadcast(ctx, REQ_TOGGLE,
            Intent(ctx, MediaCardReceiver::class.java)
                .setAction(MediaCardReceiver.ACTION)
                .putExtra(MediaCardReceiver.EXTRA_TOGGLE, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun stopAction(ctx: Context): PendingIntent =
        PendingIntent.getBroadcast(ctx, REQ_STOP,
            Intent(ctx, MediaCardReceiver::class.java)
                .setAction(MediaCardReceiver.ACTION)
                .putExtra(MediaCardReceiver.EXTRA_STOP, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

/** Receives the card's buttons and drives the session. */
class MediaCardReceiver : android.content.BroadcastReceiver() {
    companion object {
        const val ACTION = "com.ksra.sebplayer.MEDIA_CARD"
        const val EXTRA_COMMAND = "command"
        const val EXTRA_TOGGLE = "toggle"
        const val EXTRA_STOP = "stop"
    }
    override fun onReceive(ctx: Context, intent: Intent) {
        val p = PlaybackService.currentPlayer ?: return
        if (intent.getBooleanExtra(EXTRA_STOP, false)) {
            // Stop action / paused-card swipe: end playback and
            // clear the queue so the session card comes down.
            runCatching { p.pause(); p.stop(); p.clearMediaItems() }
            return
        }
        if (intent.getBooleanExtra(EXTRA_TOGGLE, false)) {
            if (p.isPlaying) p.pause() else p.play()
            return
        }
        when (intent.getIntExtra(EXTRA_COMMAND, -1)) {
            Player.COMMAND_SEEK_TO_PREVIOUS -> p.seekToPrevious()
            Player.COMMAND_SEEK_TO_NEXT -> p.seekToNext()
            // seekBack/seekForward use the player's 10s increments
            // and clamp internally; manual maths against an unknown
            // duration (TIME_UNSET) used to clamp forward to 0.
            Player.COMMAND_SEEK_BACK -> p.seekBack()
            Player.COMMAND_SEEK_FORWARD -> p.seekForward()
        }
    }
}

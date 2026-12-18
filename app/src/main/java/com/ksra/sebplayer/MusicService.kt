package com.ksra.sebplayer

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps music alive while the app is in the background or the screen is
 * off, and guarantees it ends when the app is swiped away.
 *
 * Why a service and not just the singleton: MusicPlayer already owns the
 * MediaPlayer, the audio focus and the notification, but a process with
 * no foreground service may be killed the moment the Activity is gone.
 * The service is what makes the app's own promise true — "keeps playing
 * in the background, stops when I close it".
 *
 * Started by MusicPlayer.play() the first time playback starts, stopped
 * by MusicPlayer.stop() and by onTaskRemoved. It owns no playback state:
 * MusicPlayer stays the single source of truth, so the notification, the
 * in-app banner and the player screen cannot drift apart.
 */
class MusicService : Service() {

    companion object {
        // Delegated: MusicNotify owns the card's identity.
        const val CHANNEL_ID = MusicNotify.CHANNEL_ID
        const val NOTIF_ID = MusicNotify.NOTIF_ID
        /** Paused this long with no state change: service (and
         *  card) shut down; the track stays loaded in-app and
         *  Play restarts everything. */
        const val PAUSED_GRACE_MS = 5 * 60_000L

        const val ACTION_START = "com.ksra.sebplayer.music.START"
        const val ACTION_STOP = "com.ksra.sebplayer.music.STOP"
        const val ACTION_TOGGLE = "com.ksra.sebplayer.music.TOGGLE"
        const val ACTION_NEXT = "com.ksra.sebplayer.music.NEXT"
        const val ACTION_PREV = "com.ksra.sebplayer.music.PREV"
        const val ACTION_SHUFFLE = "com.ksra.sebplayer.music.SHUFFLE"
        const val ACTION_HEART = "com.ksra.sebplayer.music.HEART"
        const val ACTION_SEEK = "com.ksra.sebplayer.music.SEEK"
        const val EXTRA_SEEK_MS = "seek_ms"

        @Volatile private var running = false

        fun isRunning(): Boolean = running

        /** Start (or keep) the foreground service. Safe to call twice. */
        fun start(ctx: Context) {
            val i = Intent(ctx, MusicService::class.java).setAction(ACTION_START)
            runCatching {
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i)
                else ctx.startService(i)
            }
        }

        /** Ask the service to go away; playback is stopped by the caller. */
        fun stop(ctx: Context) {
            runCatching { ctx.startService(
                Intent(ctx, MusicService::class.java).setAction(ACTION_STOP)) }
        }

        /** One-line helper used by MusicPlayer when playback ends. */
        fun stopQuietly(ctx: Context?) {
            if (ctx != null) runCatching { ctx.stopService(
                Intent(ctx, MusicService::class.java)) }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var ticker: Job? = null
    private var lastTickerKey: String? = null
    private var pausedSinceMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        startForegroundSafely()
        startTicker()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { shutdown(stopPlayback = true); return START_NOT_STICKY }
            ACTION_TOGGLE -> { MusicPlayer.toggle(); push() }
            ACTION_NEXT -> { MusicPlayer.next(this); push() }
            ACTION_PREV -> { MusicPlayer.prev(this); push() }
            ACTION_SHUFFLE -> {
                MusicPlayer.shuffle = !MusicPlayer.shuffle
                push()
            }
            ACTION_HEART -> {
                MusicPlayer.current?.let { MusicStore.toggleLiked(this, it.id) }
                push()
            }
            ACTION_SEEK -> {
                MusicPlayer.seek(intent.getLongExtra(EXTRA_SEEK_MS, 0L))
                push()
            }
            else -> { /* ACTION_START and a null intent both mean "keep going" */ }
        }
        // The service must never outlive playback. If the player is idle
        // by the time we get here (user closed the app, track finished),
        // take the notification down with it.
        if (MusicPlayer.current == null || (!MusicPlayer.playing && !hasPendingWork())) {
            shutdown(stopPlayback = false)
            return START_NOT_STICKY
        }
        startForegroundSafely()
        push()
        return START_NOT_STICKY
    }

    /** Nothing queued and not playing: there is no reason to stay up. */
    private fun hasPendingWork(): Boolean = MusicPlayer.queue.isNotEmpty() &&
        MusicPlayer.queueIndex >= 0

    private fun startForegroundSafely() {
        val n = buildNotification() ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIF_ID, n)
            }
        }
    }

    private fun buildNotification(): Notification? = MusicNotify.build(this)

    /** Push the current state into the notification (and the session). */
    private fun push() {
        runCatching { MusicNotify.refresh(this) }
    }

    /**
     * 500 ms while playing so the progress line moves with the audio,
     * 2 s while paused so a paused app costs nothing. Same cadence the
     * in-app banner uses, so the two never disagree on screen.
     */
    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                val playing = MusicPlayer.playing
                if (playing) {
                    pausedSinceMs = 0L
                    MusicPlayer.syncPosition()
                    push()
                    lastTickerKey = tickerKey()
                } else {
                    // Paused: repost only on a real state change
                    // (track, seek, speed), never on a timer —
                    // a paused card the user dismissed must not
                    // be resurrected by the ticker. After the
                    // grace period the service shuts down.
                    val key = tickerKey()
                    if (key != lastTickerKey) {
                        lastTickerKey = key
                        pausedSinceMs = System.currentTimeMillis()
                        push()
                    } else if (pausedSinceMs > 0L &&
                        System.currentTimeMillis() - pausedSinceMs >
                            PAUSED_GRACE_MS) {
                        shutdown(stopPlayback = false)
                        break
                    }
                }
                delay(if (playing) 500L else 2000L)
            }
        }
    }

    private fun tickerKey(): String =
        "${MusicPlayer.current?.id}|${MusicPlayer.playing}|" +
            "${MusicPlayer.positionMs / 1000}|${MusicPlayer.speed}"

    private fun shutdown(stopPlayback: Boolean) {
        ticker?.cancel(); ticker = null
        if (stopPlayback) {
            runCatching { MusicPlayer.stop(this) }
        }
        runCatching { MusicNotify.cancel(this) }
        runCatching {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
            else @Suppress("DEPRECATION") stopForeground(true)
        }
        running = false
        stopSelf()
    }

    /**
     * Swiping the app away ends playback. This is the half of the
     * promise the singleton cannot make on its own: without it a
     * foreground service would keep playing after the app is gone.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        runCatching { MusicPlayer.stop(this) }
        shutdown(stopPlayback = false)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        ticker?.cancel()
        scope.cancel()
        running = false
        super.onDestroy()
    }
}

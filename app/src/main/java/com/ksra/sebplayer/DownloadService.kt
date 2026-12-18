package com.ksra.sebplayer

/*
 * Foreground service that keeps torrent downloads alive while the app is
 * backgrounded / the screen is off. TorrentManager starts it whenever any
 * download is fetching/downloading/exporting (or seeding, if enabled) and
 * stops it when none are; the service also stops itself as a backstop.
 *
 * Type dataSync (manifest: foregroundServiceType="dataSync" +
 * FOREGROUND_SERVICE_DATA_SYNC permission). START_STICKY: if the system
 * kills the process, the service restarts, TorrentManager.shared()
 * restores the persisted download list, and downloads continue.
 *
 * Holds a partial wake lock + wifi lock while running so pieces keep
 * flowing with the screen off; both are released on destroy.
 */

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat

class DownloadService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var startedAt = 0L
    private var ticking = false
    private var lastNotifKey = "" 

    private val tick = object : Runnable {
        override fun run() {
            val manager = TorrentManager.shared(this@DownloadService)
            if (!manager.hasActiveWork() &&
                System.currentTimeMillis() - startedAt > GRACE_MS) {
                stopSelf()
                return
            }
            // Locks only while bytes actually move — a paused
            // download keeps the Resume action, not the CPU awake.
            val aggNow = manager.aggregate()
            if (aggNow.activeCount > 0 || aggNow.exportingCount > 0 ||
                aggNow.verifyingCount > 0 || aggNow.seedingCount > 0)
                acquireLocks()
            else {
                runCatching {
                    if (wakeLock?.isHeld == true) wakeLock?.release() }
                runCatching {
                    if (wifiLock?.isHeld == true) wifiLock?.release() }
            }
            notifyAggregate(manager)
            handler.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startedAt = System.currentTimeMillis()
        createChannel()
        // Creating the manager restores persisted downloads (restart case).
        val manager = TorrentManager.shared(this).also { it.ensureRestored() }
        startForegroundWith(buildNotification(manager))
        acquireLocks()
        if (!ticking) {
            ticking = true
            handler.postDelayed(tick, 1000)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Notification controls (Pause all / Resume).
        when (intent?.action) {
            ACTION_PAUSE_ALL ->
                runCatching { TorrentManager.shared(this).pauseAll() }
            ACTION_RESUME_ALL ->
                runCatching { TorrentManager.shared(this).resumeAll() }
        }
        // Re-post promptly: startForegroundService() requires a timely
        // startForeground() on every start request.
        val manager = TorrentManager.shared(this).also { it.ensureRestored() }
        startForegroundWith(buildNotification(manager))
        acquireLocks()
        if (!ticking) {
            ticking = true
            handler.postDelayed(tick, 1000)
        }
        return START_STICKY
    }

    /**
     * Android 15 caps dataSync foreground services at ~6h per 24h and
     * calls this when the budget runs out; the service must stop itself
     * promptly or the system crashes the app. Downloads are persisted
     * by TorrentManager, so stopping here just pauses background work —
     * reopening the app (or a new download) restarts the service.
     * Only invoked on API 35+; harmless on older versions.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        super.onTimeout(startId, fgsType)
        runCatching { TorrentManager.shared(this).saveAllResumeData() }
        stopSelf()
    }

    override fun onDestroy() {
        runCatching { TorrentManager.shared(this).saveAllResumeData() }
        ticking = false
        handler.removeCallbacks(tick)
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
        wakeLock = null
        wifiLock = null
        runCatching { TorrentManager.shared(this).onServiceStopped() }
        super.onDestroy()
    }

    private fun startForegroundWith(notification: Notification) {
      // FGS quota/background-start rejection must not crash the
      // process (audit D): log + stopSelf.
      try {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
      } catch (e: Exception) {
        runCatching { CrashLog.record(this, "torrent-fgs", e) }
        stopSelf()
      }
    }

    private fun notifyAggregate(manager: TorrentManager) {
        val agg = manager.aggregate()
        // Re-posting an identical notification every second wastes
        // battery/CPU on weak devices; only post on real change.
        val key = listOf(agg.headline, agg.activeCount,
            agg.pausedCount, agg.exportingCount, agg.verifyingCount,
            agg.seedingCount,
            if (agg.progress >= 0f) (agg.progress * 100).toInt() else -1,
            agg.downloadRate / 65536).joinToString("|")
        if (key == lastNotifKey) return
        lastNotifKey = key
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.notify(NOTIFICATION_ID, buildNotification(manager)) }
    }

    private fun actionIntent(action: String, code: Int): PendingIntent =
        PendingIntent.getService(
            this, code,
            Intent(this, DownloadService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )

    private fun buildNotification(manager: TorrentManager): Notification {
        val agg = manager.aggregate()
        val openIntent = PendingIntent.getActivity(
            this, REQ_OPEN,
            Intent(this, MainActivity::class.java)
                .putExtra("open_downloads", true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = buildString {
            when {
                // Completion integrity probe running: the download
                // is not "done" until the file verifies playable.
                agg.verifyingCount > 0 && agg.activeCount == 0 ->
                    append("Checking the downloaded file…")
                agg.activeCount > 0 && !Offline.hasNetwork(this@DownloadService) -> {
                    append("Offline — waiting to reconnect")
                    if (agg.progress >= 0f)
                        append("  •  ${(agg.progress * 100).toInt()}% saved")
                    append("  •  continues automatically")
                }
                agg.activeCount > 0 -> {
                    if (agg.progress >= 0f) {
                        append("${(agg.progress * 100).toInt()}%")
                        if (agg.downloadRate > 0) {
                            append("  •  ${fmtBytes(agg.downloadRate)}/s")
                        }
                    } else {
                        append("Looking for peers…")
                    }
                    if (agg.activeCount > 1) append("  •  ${agg.activeCount} active")
                }
                agg.activeCount == 0 && agg.pausedCount > 0 -> {
                    append("Paused")
                    if (agg.progress >= 0f)
                        append("  •  ${(agg.progress * 100).toInt()}% saved")
                    append("  •  tap Resume to continue")
                }
                agg.exportingCount > 0 ->
                    append("Saving to Download/SeB Player…")
                agg.seedingCount > 0 -> append("Seeding — tap to open SeB Player")
                else -> append("Tap to open SeB Player")
            }
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(agg.headline.ifBlank { "SeB Player downloads" })
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            // Headline is the torrent name: keep it off the lock screen.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setColor(0xFFF5B53F.toInt())
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setProgress(
                100,
                if (agg.progress >= 0f) (agg.progress * 100).toInt() else 0,
                agg.progress < 0f &&
                    (agg.activeCount > 0 || agg.verifyingCount > 0 ||
                        agg.exportingCount > 0)
            )
        if (agg.activeCount > 0) {
            builder.addAction(
                android.R.drawable.ic_media_pause, "Pause",
                actionIntent(ACTION_PAUSE_ALL, REQ_PAUSE_ALL))
        }
        if (agg.pausedCount > 0) {
            builder.addAction(
                android.R.drawable.ic_media_play, "Resume",
                actionIntent(ACTION_RESUME_ALL, REQ_RESUME_ALL))
        }
        return builder.build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            // v2 id: old channel was IMPORTANCE_LOW on-device and
            // Android never upgrades an existing channel from code.
            NotificationChannel(
                CHANNEL_ID, "Torrent downloads",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Torrent download progress"
                setShowBadge(false)
                setSound(null, null); enableVibration(false)
            }
        )
    }

    private fun acquireLocks() {
        runCatching {
            if (wakeLock?.isHeld != true) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK, "SeBPlayer:downloads"
                ).apply {
                    setReferenceCounted(false)
                    acquire(6 * 60 * 60 * 1000L)
                }
            }
        }
        runCatching {
            if (wifiLock?.isHeld != true) {
                val wm = applicationContext
                    .getSystemService(Context.WIFI_SERVICE) as WifiManager
                @Suppress("DEPRECATION")
                wifiLock = wm.createWifiLock(
                    WifiManager.WIFI_MODE_FULL, "SeBPlayer:downloads"
                ).apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }
    }

    companion object {
        private const val CHANNEL_ID = "seb_downloads_v2"
        private const val NOTIFICATION_ID = 4201
        // Distinct PendingIntent request-code block for this card.
        private const val REQ_OPEN = 420_100
        private const val REQ_PAUSE_ALL = 420_101
        private const val REQ_RESUME_ALL = 420_102
        /** Don't self-stop immediately if restore hasn't flagged work yet. */
        private const val GRACE_MS = 5_000L
        const val ACTION_PAUSE_ALL =
            "com.ksra.sebplayer.TORRENT_PAUSE_ALL"
        const val ACTION_RESUME_ALL =
            "com.ksra.sebplayer.TORRENT_RESUME_ALL"
    }
}

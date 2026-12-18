package com.ksra.sebplayer

import androidx.media3.common.Player

/**
 * One clock, read from the player that is actually playing.
 *
 * Why it exists: the app's clock used to be the MediaController proxy's
 * currentPosition. That value is not a live read from the decoder — it is
 * extrapolated from the last PlayerInfo the session sent. When that info
 * stopped refreshing, the picture kept rendering (the surface is fed by
 * the service's own ExoPlayer) while the number on screen, the seek bar
 * and the subtitle lookup all froze at the resume point. A stuck caption
 * line was a symptom of the same frozen clock.
 *
 * So the clock now comes from the service player, sampled on its own main
 * thread, and the UI reads it. The proxy stays for what it is good at:
 * the surface, the session token and the media card.
 *
 * Cost on a weak device: one long read and one post every 250ms. No
 * allocation, no polling of the proxy, no recomposition by itself.
 */
object PlaybackClock {

    @Volatile var positionMs: Long = 0L
        private set
    @Volatile var playing: Boolean = false
        private set
    @Volatile var state: Int = Player.STATE_IDLE
        private set
    @Volatile var durationMs: Long = 0L
        private set

    @Volatile private var updatedAtElapsed: Long = 0L

    /** Called from the service main thread, ~4x/second. */
    fun update(player: Player) {
        positionMs = runCatching { player.currentPosition }.getOrDefault(positionMs)
        playing = runCatching { player.isPlaying }.getOrDefault(false)
        state = runCatching { player.playbackState }.getOrDefault(Player.STATE_IDLE)
        // Service player's real duration: the proxy reports
        // TIME_UNSET (0:00 / --:--) long after the film knows.
        runCatching { player.duration }.getOrNull()
            ?.takeIf { it > 0 }?.let { durationMs = it }
        updatedAtElapsed = android.os.SystemClock.elapsedRealtime()
    }

    /**
     * Position now. Between samples the elapsed time is added while
     * playing, capped at 1s so a stalled service cannot invent a jump.
     */
    fun nowMs(): Long {
        if (!playing) return positionMs
        val drift = android.os.SystemClock.elapsedRealtime() - updatedAtElapsed
        return positionMs + drift.coerceIn(0L, 1_000L)
    }

    /** True when the service has reported recently (2s). */
    fun fresh(): Boolean = updatedAtElapsed > 0L &&
        android.os.SystemClock.elapsedRealtime() - updatedAtElapsed < 2_000L
}

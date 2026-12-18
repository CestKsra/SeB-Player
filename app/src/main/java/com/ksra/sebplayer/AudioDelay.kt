package com.ksra.sebplayer

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer

/**
 * Audio delay / lip-sync (v2.7.1, PotPlayer-stage gap).
 *
 * [delayMs] > 0 holds audio back by that many milliseconds;
 * [delayMs] < 0 drops that much audio so the rest plays earlier.
 * Range is clamped to ±2000ms by callers. At 0 the processor is an
 * exact passthrough (no buffering), so ordinary playback is
 * untouched. Only PCM-16 is processed; other encodings (passthrough
 * bitstreams) report NOT_SET and Media3 bypasses the processor.
 */
object AudioDelay {
    @Volatile var delayMs: Long = 0L
        set(value) { field = value.coerceIn(-2_000L, 2_000L) }
}

class AudioDelayProcessor : BaseAudioProcessor() {
    private var held = ByteArray(0)
    private var dropRemaining = 0
    private var lastDelayMs = 0L

    override fun onConfigure(
        inputAudioFormat: AudioProcessor.AudioFormat
    ): AudioProcessor.AudioFormat {
        return if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT)
            inputAudioFormat
        else AudioProcessor.AudioFormat.NOT_SET
    }

    private fun frameBytes(): Int =
        inputAudioFormat.bytesPerFrame.coerceAtLeast(1)

    private fun delayBytes(ms: Long): Int {
        val bytesPerSecond = inputAudioFormat.sampleRate *
            frameBytes()
        val raw = (bytesPerSecond * ms / 1000L).toInt()
        // Whole frames only, never split a sample frame.
        return raw / frameBytes() * frameBytes()
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val delay = AudioDelay.delayMs
        if (delay != lastDelayMs) {
            // Moving further negative drops the difference now;
            // moving positive is handled by holding more below.
            if (delay < lastDelayMs) {
                dropRemaining += delayBytes(lastDelayMs - delay)
                    .coerceAtLeast(0)
            }
            lastDelayMs = delay
        }
        var incoming = ByteArray(inputBuffer.remaining())
        inputBuffer.get(incoming)
        if (dropRemaining > 0) {
            val drop = minOf(dropRemaining, incoming.size)
            dropRemaining -= drop
            incoming = incoming.copyOfRange(drop, incoming.size)
        }
        val target = if (delay > 0) delayBytes(delay) else 0
        if (target == 0 && held.isEmpty()) {
            if (incoming.isNotEmpty()) {
                val out = replaceOutputBuffer(incoming.size)
                out.put(incoming); out.flip()
            }
            return
        }
        held += incoming
        val emit = held.size - target
        if (emit > 0) {
            val out = replaceOutputBuffer(emit)
            out.put(held, 0, emit); out.flip()
            held = held.copyOfRange(emit, held.size)
        }
    }

    override fun onQueueEndOfStream() {
        if (held.isNotEmpty()) {
            val out = replaceOutputBuffer(held.size)
            out.put(held); out.flip()
            held = ByteArray(0)
        }
    }

    override fun onFlush() {
        held = ByteArray(0)
        lastDelayMs = AudioDelay.delayMs
        dropRemaining = if (lastDelayMs < 0)
            delayBytes(-lastDelayMs).coerceAtLeast(0) else 0
    }

    override fun onReset() {
        held = ByteArray(0)
        dropRemaining = 0
        lastDelayMs = 0L
    }
}

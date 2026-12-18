package com.ksra.sebplayer

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Song DNA: measured from the file, never guessed.
 *
 * What is real here: tempo (from an energy-envelope autocorrelation over
 * the first 30 seconds of decoded PCM), loudness in dBFS, energy (RMS), brightness (zero-crossing
 * rate), dynamics (crest factor), and an acoustic estimate from the
 * brightness/dynamics pair. Danceability and mood are derived from tempo
 * plus energy, and they are labelled as derived on screen.
 *
 * What is deliberately absent: any value for a song that is not a local
 * file. A streamed track has metadata and nothing else, and the screen
 * says "not measured" instead of drawing a bar.
 */
data class SongDna(
    val tempoBpm: Int? = null,
    val energy: Int? = null,
    val dance: Int? = null,
    val mood: Int? = null,
    val acoustic: Int? = null,
    val brightness: Int? = null,
    val loudnessDb: Float? = null,
    val keyLabel: String? = null,
    val measured: Boolean = false,
)

object MusicDna {
    private const val PREFS = "seb_music_dna"
    private const val SAMPLE_RATE = 22050
    private const val MAX_SECONDS = 30

    fun cached(ctx: Context, songId: Long): SongDna? {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("dna_$songId", null) ?: return null
        return runCatching {
            val o = JSONObject(raw)
            SongDna(
                tempoBpm = o.optInt("tempo", -1).takeIf { it > 0 },
                energy = o.optInt("energy", -1).takeIf { it >= 0 },
                dance = o.optInt("dance", -1).takeIf { it >= 0 },
                mood = o.optInt("mood", -1).takeIf { it >= 0 },
                acoustic = o.optInt("acoustic", -1).takeIf { it >= 0 },
                brightness = o.optInt("bright", -1).takeIf { it >= 0 },
                loudnessDb = o.optDouble("loud", Double.NaN)
                    .takeIf { !it.isNaN() }?.toFloat(),
                keyLabel = o.optString("key", "").ifBlank { null },
                measured = true,
            )
        }.getOrNull()
    }

    private fun save(ctx: Context, songId: Long, dna: SongDna) {
        val o = JSONObject()
        dna.tempoBpm?.let { o.put("tempo", it) }
        dna.energy?.let { o.put("energy", it) }
        dna.dance?.let { o.put("dance", it) }
        dna.mood?.let { o.put("mood", it) }
        dna.acoustic?.let { o.put("acoustic", it) }
        dna.brightness?.let { o.put("bright", it) }
        dna.loudnessDb?.let { o.put("loud", it.toDouble()) }
        dna.keyLabel?.let { o.put("key", it) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString("dna_$songId", o.toString()).apply()
    }

    /** Tag-only DNA: unknown. Android's MediaMetadataRetriever has no
     *  beat-rate/BPM metadata key, so there is no tag tempo to read;
     *  tempo comes from the full PCM measurement in [measure] only.
     *  Returning an empty DNA keeps the screen honest ("not measured")
     *  instead of guessing. */
    fun fromTags(ctx: Context, song: Song): SongDna = SongDna()

    /**
     * Full measurement. Runs off the main thread; call it from a
     * coroutine on Dispatchers.IO and cache the result.
     */
    fun measure(ctx: Context, song: Song): SongDna {
        cached(ctx, song.id)?.let { return it }
        if (song.uri.scheme?.startsWith("http") == true) {
            return fromTags(ctx, song)
        }
        val pcm = runCatching { decodeMono(ctx, song.uri) }.getOrNull()
            ?: return fromTags(ctx, song)
        if (pcm.size < SAMPLE_RATE / 2) return fromTags(ctx, song)

        var sumSq = 0.0
        var peak = 0.0
        var zc = 0
        var prev = 0f
        for (v in pcm) {
            val a = v.toDouble()
            sumSq += a * a
            if (abs(a) > peak) peak = abs(a)
            if ((v >= 0f) != (prev >= 0f)) zc++
            prev = v
        }
        val rms = sqrt(sumSq / pcm.size)
        val loudDb = if (rms > 0.00001) (20.0 * kotlin.math.log10(rms)).toFloat()
        else -60f
        val crest = if (rms > 0.00001) (peak / rms) else 0.0
        val zcr = zc.toDouble() / pcm.size

        // Energy: RMS mapped to 0..100 across a -40..-6 dBFS window.
        val energy = (((loudDb + 40f) / 34f) * 100f).coerceIn(0f, 100f).toInt()
        // Brightness: zero-crossing rate mapped across 0..0.25.
        val brightness = ((zcr / 0.25) * 100).coerceIn(0.0, 100.0).toInt()
        // Acoustic: quiet, wide-crest, low-brightness material reads
        // acoustic; loud, dense, bright material does not.
        val acoustic = ((100 - energy) * 0.55 + (100 - brightness) * 0.30 +
            (crest.coerceIn(1.0, 12.0) / 12.0 * 100) * 0.15)
            .coerceIn(0.0, 100.0).toInt()
        val tempo = runCatching { estimateTempo(pcm) }.getOrNull()
        val dance = tempo?.let {
            ((it.coerceIn(60, 180) - 60) / 120.0 * 40 + energy * 0.6)
                .coerceIn(0.0, 100.0).toInt()
        }
        val mood = ((energy * 0.6 + (100 - acoustic) * 0.4))
            .coerceIn(0.0, 100.0).toInt()

        val dna = SongDna(
            tempoBpm = tempo,
            energy = energy,
            dance = dance,
            mood = mood,
            acoustic = acoustic,
            brightness = brightness,
            loudnessDb = loudDb,
            keyLabel = null,
            measured = true,
        )
        save(ctx, song.id, dna)
        return dna
    }

    /** Decode the first MAX_SECONDS of audio to mono float PCM. */
    private fun decodeMono(ctx: Context, uri: Uri): FloatArray {
        val ex = MediaExtractor()
        ex.setDataSource(ctx, uri, null)
        var track = -1
        var format: MediaFormat? = null
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) { track = i; format = f; break }
        }
        if (track < 0 || format == null) { ex.release(); return FloatArray(0) }
        ex.selectTrack(track)
        val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
        val codec = android.media.MediaCodec.createDecoderByType(mime)
        codec.configure(format, null, null, 0)
        codec.start()
        val out = ArrayList<Float>(SAMPLE_RATE * 4)
        val info = android.media.MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var frames = 0
        val limit = SAMPLE_RATE.toLong() * MAX_SECONDS
        while (!outputDone && frames < limit) {
            if (!inputDone) {
                val idx = codec.dequeueInputBuffer(10_000)
                if (idx >= 0) {
                    val buf = codec.getInputBuffer(idx)!!
                    val n = ex.readSampleData(buf, 0)
                    if (n < 0) {
                        codec.queueInputBuffer(idx, 0, 0, 0,
                            android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(idx, 0, n, ex.sampleTime, 0)
                        ex.advance()
                    }
                }
            }
            val outIdx = codec.dequeueOutputBuffer(info, 10_000)
            if (outIdx >= 0) {
                val b = codec.getOutputBuffer(outIdx)!!
                b.position(info.offset)
                b.limit(info.offset + info.size)
                val shorts = java.nio.ShortBuffer.allocate(info.size / 2)
                b.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
                    .get(shorts.array())
                // Downmix to mono; keep every second sample to halve work.
                var i = 0
                while (i < shorts.capacity()) {
                    var acc = 0f
                    var n = 0
                    var c = 0
                    while (c < 2 && i + c < shorts.capacity()) {
                        acc += shorts.get(i + c) / 32768f; c++; n++
                    }
                    out.add(acc / n.coerceAtLeast(1))
                    i += 2
                    frames++
                    if (frames >= limit) break
                }
                codec.releaseOutputBuffer(outIdx, false)
                if (info.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0)
                    outputDone = true
            } else if (outIdx == android.media.MediaCodec.INFO_TRY_AGAIN_LATER && inputDone) {
                outputDone = true
            }
        }
        runCatching { codec.stop(); codec.release() }
        runCatching { ex.release() }
        return out.toFloatArray()
    }

    /**
     * Tempo from the energy envelope: 20 ms frames, autocorrelated over
     * the 60-180 BPM lag range, best lag wins. Returns null when the
     * signal has no clear periodicity, which is honest for speech,
     * ambient and anything without a beat.
     */
    private fun estimateTempo(pcm: FloatArray): Int? {
        val hop = SAMPLE_RATE / 50          // 20 ms
        val frames = pcm.size / hop
        if (frames < 50) return null
        val env = FloatArray(frames)
        for (f in 0 until frames) {
            var s = 0.0
            val start = f * hop
            val end = (start + hop).coerceAtMost(pcm.size)
            for (i in start until end) s += (pcm[i] * pcm[i]).toDouble()
            env[f] = sqrt(s / (end - start).coerceAtLeast(1)).toFloat()
        }
        val mean = env.average().toFloat()
        for (i in env.indices) env[i] -= mean
        val minLag = (50 * 60 / 180)          // 180 BPM
        val maxLag = (50 * 60 / 60)           // 60 BPM
        var bestLag = -1
        var best = -1.0
        for (lag in minLag..maxLag) {
            var acc = 0.0
            var i = 0
            while (i + lag < frames) { acc += env[i] * env[i + lag]; i++ }
            acc /= (frames - lag)
            if (acc > best) { best = acc; bestLag = lag }
        }
        if (bestLag <= 0 || best <= 0.0) return null
        val bpm = (50.0 * 60.0 / bestLag)
        val folded = if (bpm < 70) bpm * 2 else bpm
        return Math.round(folded).toInt().coerceIn(40, 220)
    }
}

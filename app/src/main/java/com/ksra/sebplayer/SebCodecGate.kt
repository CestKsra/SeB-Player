package com.ksra.sebplayer

import android.content.Context
import androidx.media3.common.Format

/** Wall-clock of last software-switch REQUEST (code173,
 *  Instinct): logged on next error so a timeout says how long
 *  after the switch it arrived; unchanged generation = switch
 *  never landed. */
internal var SebLastSwitchAt = 0L

/** Decide from real track format, never hashed file name. */
object SebCodecGate {
    fun isRisky(format: Format?): Boolean {
        if (format == null) return false
        val mime = (format.sampleMimeType ?: "").lowercase()
        val codecs = (format.codecs ?: "").lowercase()
        val hevc = mime.contains("hevc") || codecs.startsWith("hvc1") ||
            codecs.startsWith("hev1")
        val av1 = mime.contains("av01") || codecs.startsWith("av01")
        // hvc1.2 / hev1.2 = HEVC Main10 profile.
        // Media3 Format has NO profile field (code163 compile
        // break on media3 1.7.1). profile_idc is recovered from
        // the codecs string or the hvcC init data (byte1 low
        // 5 bits) when codecs is empty (MKV). Main10 = 2. The
        // Unisoc c2 decoder advertises HEVC, accepts the format
        // and fails init on Main10, so this is the honest
        // signal available before a decoder has been opened.
        val main10Profile = isMain10Profile(hevcProfileIdc(format))
        val main10 = codecs.startsWith("hvc1.2") ||
            codecs.startsWith("hev1.2") ||
            main10Profile ||
            // MKV extractors often leave codecs/colorRange unset;
            // BT.2020 (9) on HEVC is the Main10/HDR signal left.
            format.colorInfo?.colorSpace == 9
        return av1 || (hevc && main10)
    }

    /** HEVC Main10 profiles: Main10=2, Main10HDR10=4096,
     *  Main10HDR10Plus=4097. Pure: unit-tested. */
    fun isMain10Profile(profile: Int): Boolean =
        profile == 2 || profile == 4096 || profile == 4097

    /** profile_idc from RFC6381 HEVC codecs string
     *  (hvc1.2.4.L153.B0), -1 if absent. Pure. */
    fun profileIdcFromCodecs(codecs: String?): Int {
        val c = (codecs ?: "").lowercase()
        if (!c.startsWith("hvc1.") && !c.startsWith("hev1."))
            return -1
        return c.split(".").getOrNull(1)?.toIntOrNull() ?: -1
    }

    /** profile_idc from hvcC config: byte1 low 5 bits. Pure. */
    fun profileIdcFromHvcC(data: ByteArray?): Int =
        if (data == null || data.size < 2) -1
        else data[1].toInt() and 0x1F

    /** Codecs string first, then hvcC init data. */
    fun hevcProfileIdc(format: Format): Int {
        val fromCodecs = profileIdcFromCodecs(format.codecs)
        if (fromCodecs >= 0) return fromCodecs
        for (data in format.initializationData) {
            val idc = profileIdcFromHvcC(data)
            if (idc > 0) return idc
        }
        return -1
    }

    /** ERROR_CODE_DECODING_FAILED (4003) counts as a codec
     *  rejection (straight to software) only before any frame
     *  rendered or on a known-risky format; a mid-playback
     *  glitch on a healthy file keeps REBIND first. Pure. */
    fun decodingFailedIsCodecRejection(errorCode: Int,
                                       noFrameYet: Boolean,
                                       risky: Boolean): Boolean =
        errorCode == 4003 && (noFrameYet || risky)

    /**
     * VLC rule: a video track no current renderer supports is not
     * a verdict, it is the trigger to rebuild on the FFmpeg
     * software decoder. Only after that rebuild may the UI say
     * the format cannot be decoded. (Backrooms HEVC Main10 sat
     * black because code160 announced "cannot decode" instead
     * of switching.)
     */
    /** Service-side switch (code171): the service owns the real
     *  player, so a decoder rejection before any frame must switch
     *  there directly — UI recovery alone never fired on code170
     *  (no player-error-recovery log, hardware 4003 repeated).
     *  Pure: unit-tested. */
    fun serviceShouldSwitchToSoftware(errorCode: Int,
                                      softwareActive: Boolean,
                                      noFrameYet: Boolean,
                                      risky: Boolean): Boolean =
        !softwareActive && noFrameYet &&
            (decodingFailedIsCodecRejection(errorCode, noFrameYet,
                risky) || errorCode in setOf(4001, 4002, 4004))

    /** Service switch incl. codec timeout (code173). Pure-ish:
     *  delegates to timeoutIsCodecRejection guards. */
    fun serviceShouldSwitchToSoftware(
        error: androidx.media3.common.PlaybackException,
        softwareActive: Boolean, noFrameYet: Boolean,
        risky: Boolean): Boolean =
        serviceShouldSwitchToSoftware(error.errorCode,
            softwareActive, noFrameYet, risky) ||
            (!softwareActive &&
                timeoutIsCodecRejection(error, noFrameYet))

    /** ERROR_CODE_TIMEOUT (1003) is generic, not a codec verdict.
     *  Counts as codec rejection only when (code173, Instinct):
     *  renderer type (when known), MediaCodec-layer cause, and
     *  no frame yet for this item — a network/file timeout can
     *  never swap decoders. Backrooms: c2.unisoc.hevc hung at
     *  init, code not in switch set, ladder never reached
     *  software, retry picked same decoder and hung again.
     *  NOTE: type/rendererName live on ExoPlaybackException,
     *  NOT PlaybackException (Instinct's error.type would not
     *  compile); via MediaController the type is lost, so an
     *  unknown type passes on the codec-cause guard alone. */
    fun timeoutIsCodecRejection(
        error: androidx.media3.common.PlaybackException,
        noFrameYet: Boolean): Boolean {
        val type = (error as?
            androidx.media3.exoplayer.ExoPlaybackException)?.type
        return timeoutIsCodecRejection(error.errorCode, type,
            noFrameYet, causeHasCodecException(error))
    }

    /** Pure core: type null = unknown (remote/controller). */
    fun timeoutIsCodecRejection(errorCode: Int, type: Int?,
                                noFrameYet: Boolean,
                                codecCause: Boolean): Boolean =
        errorCode == 1003 && noFrameYet && codecCause &&
            (type == null || type == 1) // TYPE_RENDERER

    /** Any cause is MediaCodec-layer, matched by class name so
     *  a moved media3 class cannot break the build. Pure. */
    fun causeHasCodecException(error: Throwable?): Boolean =
        generateSequence(error) { it.cause }.take(8).any {
            val n = it.javaClass.simpleName
            n.contains("DecoderInit") || n.contains("MediaCodec") ||
                n.contains("CodecException")
        }

    fun needsSoftwareFallback(hasVideo: Boolean,
                              anySupported: Boolean,
                              softwareDone: Boolean): Boolean =
        hasVideo && !anySupported && !softwareDone
}

/** Remember software-decoder wins (code168, hardened code169
 *  after Instinct review): Backrooms played on FFmpeg once,
 *  then next open started hardware again and failed. Persist
 *  per file, and per codec class ONLY for classes hardware
 *  genuinely cannot do (hevc-main10, av1) and ONLY when the
 *  switch was a codec rejection — never the generic "hevc"
 *  class, never from a manual Repair tap, or one tap on a
 *  healthy 8-bit file would put the whole library on software
 *  forever. Entries expire after 30 days or on version change
 *  (a new build may decode differently), capped at 20, and
 *  Settings -> Playback can clear them. */
object DecoderMemory {
    const val MAX_ENTRIES = 20
    const val TTL_MS = 30L * 24 * 60 * 60 * 1000
    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("seb_decoder", Context.MODE_PRIVATE)

    /** Only risky classes; generic HEVC returns "" (code169). */
    fun codecClass(format: Format?): String {
        if (format == null) return ""
        val mime = (format.sampleMimeType ?: "").lowercase()
        val codecs = (format.codecs ?: "").lowercase()
        return when {
            mime.contains("av01") || codecs.startsWith("av01") -> "av1"
            (mime.contains("hevc") || codecs.startsWith("hvc1") ||
                codecs.startsWith("hev1")) &&
                SebCodecGate.isRisky(format) -> "hevc-main10"
            else -> ""
        }
    }

    /** Class memory only on a decoder-rejection reason, never
     *  manual/watchdog/surface. Pure: unit-tested. */
    fun classRecordAllowed(reason: String): Boolean =
        reason.contains("DECODER", true) ||
            reason.contains("DECODING", true) ||
            reason == "codec-gate" || reason == "unsupported-track"

    /** Entry "key@savedAtMs@versionCode" still valid? Legacy
     *  unstamped entries and the old generic codec:hevc are
     *  dropped. Pure: unit-tested. */
    fun entryValid(entry: String, nowMs: Long,
                   versionCode: Long): Boolean {
        if (entry == "codec:hevc" ||
            entry.startsWith("codec:hevc@")) return false
        val parts = entry.split("@")
        if (parts.size != 3) return false
        val at = parts[1].toLongOrNull() ?: return false
        val ver = parts[2].toLongOrNull() ?: return false
        return ver == versionCode && nowMs - at in 0..TTL_MS
    }

    private fun live(ctx: Context): MutableSet<String> {
        val now = System.currentTimeMillis()
        val ver = Updater.installedCode(ctx)
        val raw = prefs(ctx).getStringSet("software", emptySet())
            ?: emptySet()
        val kept = raw.filter { entryValid(it, now, ver) }
            .toMutableSet()
        if (kept.size != raw.size) prefs(ctx).edit()
            .putStringSet("software", kept).apply()
        return kept
    }

    fun record(ctx: Context, mediaId: String?, format: Format?,
               recordClass: Boolean = false) {
        val now = System.currentTimeMillis()
        val ver = Updater.installedCode(ctx)
        val set = live(ctx)
        fun add(key: String) {
            set.removeAll { it.substringBefore('@') == key }
            set.add("$key@$now@$ver")
        }
        if (!mediaId.isNullOrBlank()) add("file:$mediaId")
        if (recordClass) {
            val cls = codecClass(format)
            if (cls.isNotEmpty()) add("codec:$cls")
        }
        // Cap: oldest entries go first.
        val capped = set.sortedByDescending {
            it.split("@").getOrNull(1)?.toLongOrNull() ?: 0L
        }.take(MAX_ENTRIES).toSet()
        prefs(ctx).edit().putStringSet("software", capped).apply()
    }

    fun rememberedFile(ctx: Context, mediaId: String?): Boolean =
        !mediaId.isNullOrBlank() && live(ctx).any {
            it.substringBefore('@') == "file:$mediaId" }

    fun rememberedClass(ctx: Context, format: Format?): Boolean {
        val cls = codecClass(format)
        return cls.isNotEmpty() && live(ctx).any {
            it.substringBefore('@') == "codec:$cls" }
    }

    fun clear(ctx: Context) {
        prefs(ctx).edit().remove("software").apply()
    }
}

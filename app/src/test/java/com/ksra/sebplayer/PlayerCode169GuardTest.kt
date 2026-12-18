package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** code169: Instinct code168 review fixes. */
class PlayerCode169GuardTest {
    @Test fun decoderMemoryNeverGenericHevc() {
        val s = File("src/main/java/com/ksra/sebplayer/" +
            "SebCodecGate.kt").readText()
        assertFalse(s.contains("-> \"hevc\""))
        assertTrue(s.contains("MAX_ENTRIES = 20"))
        assertTrue(s.contains("fun clear(ctx: Context)"))
        // Class only on codec rejection, never manual repair.
        assertTrue(DecoderMemory.classRecordAllowed(
            "error-recovery-ERROR_CODE_DECODING_FAILED"))
        assertTrue(DecoderMemory.classRecordAllowed("codec-gate"))
        assertFalse(DecoderMemory.classRecordAllowed("manual"))
        assertFalse(DecoderMemory.classRecordAllowed("watchdog"))
        // Legacy generic + unstamped + old-version + expired drop.
        val now = 1_000_000_000_000L
        assertFalse(DecoderMemory.entryValid("codec:hevc", now, 169))
        assertFalse(DecoderMemory.entryValid(
            "codec:hevc@$now@169", now, 169))
        assertFalse(DecoderMemory.entryValid(
            "file:x@$now@168", now, 169))
        assertFalse(DecoderMemory.entryValid(
            "file:x@${now - DecoderMemory.TTL_MS - 1}@169",
            now, 169))
        assertTrue(DecoderMemory.entryValid(
            "codec:hevc-main10@$now@169", now, 169))
        val p = File("src/main/java/com/ksra/sebplayer/" +
            "PlayerActivity.kt").readText()
        assertTrue(p.contains(
            "DecoderMemory.classRecordAllowed(reason)"))
        val ui = File("src/main/java/com/ksra/sebplayer/" +
            "Screens.kt").readText()
        assertTrue(ui.contains("Clear decoder memory"))
        assertTrue(ui.contains("DecoderMemory.clear(ctx)"))
    }

    @Test fun aspectClampedAgainstBogusMetadata() {
        // code171/183: cap is proportional 8x (the old 3x
        // width-only cap broke aspect and stretched portrait);
        // bogus metadata still bounded, aspect never distorted.
        val (w, h) = AspectMath.size(1, 720f, 1640f, 0.02f)
        assertTrue(w <= 720f * 8f)
        assertTrue(h <= 1640f * 8f)
        assertEquals(0.2f, w / h, 0.001f)
        val (w2, h2) = AspectMath.size(1, 720f, 1640f, 50f)
        assertTrue(w2 <= 720f * 8f)
        assertTrue(h2 <= 1640f * 8f)
        assertEquals(5f, w2 / h2, 0.001f)
        // Normal crop unchanged.
        val (w3, h3) = AspectMath.size(1, 720f, 1640f, 2.4f)
        assertEquals(1640f, h3, 0.01f)
        assertEquals(2.4f, w3 / h3, 0.001f)
    }

    @Test fun seekWindowsBackToFlushLength() {
        assertEquals(2_500L, SEEK_GRACE_MS)
        assertEquals(2_500L, seekStallThresholdMs(1_000L))
        assertTrue(seekGraceActive(2_499L))
        assertFalse(seekGraceActive(2_500L))
    }

    @Test fun errorFactsSurviveSanitizer() {
        val line = "player-error code=4003 " +
            "name=ERROR_CODE_DECODING_FAILED " +
            "ex=DecoderInitializationException>CodecException " +
            "decoder=c2.unisoc.hevc.decoder frameOffset=12 " +
            "content://media/external/video/12345 " +
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val out = sanitizeDiagnostic(line)
        assertTrue(out.contains("code=4003"))
        assertTrue(out.contains(
            "name=ERROR_CODE_DECODING_FAILED"))
        assertTrue(out.contains("decoder=c2.unisoc.hevc.decoder"))
        assertTrue(out.contains("frameOffset=12"))
        assertFalse(out.contains("content://"))
        assertFalse(out.contains("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"))
    }

    @Test fun popupBlockersInDiagnostics() {
        val s = File("src/main/java/com/ksra/sebplayer/" +
            "SebDiagnosticsAll.kt").readText()
        assertTrue(s.contains("Popup blockers"))
        assertTrue(s.contains("later_code="))
        assertTrue(s.contains("dl_code="))
        assertTrue(s.contains("manifest_url="))
    }
}

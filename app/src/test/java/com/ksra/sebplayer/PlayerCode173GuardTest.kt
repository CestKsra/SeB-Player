package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode173GuardTest {
    @Test fun timeoutGuards() {
        // renderer(1)+codec cause+no frame = rejection
        assertTrue(SebCodecGate.timeoutIsCodecRejection(1003,1,true,true))
        // unknown type (controller) passes on codec cause alone
        assertTrue(SebCodecGate.timeoutIsCodecRejection(1003,null,true,true))
        // source(0) network timeout never swaps
        assertFalse(SebCodecGate.timeoutIsCodecRejection(1003,0,true,true))
        // no codec cause / frame rendered / other code: no
        assertFalse(SebCodecGate.timeoutIsCodecRejection(1003,1,true,false))
        assertFalse(SebCodecGate.timeoutIsCodecRejection(1003,1,false,true))
        assertFalse(SebCodecGate.timeoutIsCodecRejection(4003,1,true,true))
    }
    @Test fun causeChain() {
        class MediaCodecFake : Exception()
        assertTrue(SebCodecGate.causeHasCodecException(
            RuntimeException(MediaCodecFake())))
        assertFalse(SebCodecGate.causeHasCodecException(
            RuntimeException(java.io.IOException())))
    }
    @Test fun timeoutRemembersFileOnly() {
        // UI reason for timeout must not record codec class
        assertFalse(DecoderMemory.classRecordAllowed(
            "error-recovery-ERROR_CODE_TIMEOUT"))
        assertTrue(DecoderMemory.classRecordAllowed(
            "error-recovery-ERROR_CODE_DECODING_FAILED"))
    }
    @Test fun anchorsAndNoReverts() {
        val pa=File("src/main/java/com/ksra/sebplayer/PlayerActivity.kt").readText()
        assertTrue(pa.contains("decoder-switch-ack"))
        assertTrue(pa.contains("landed="))
        assertTrue(pa.contains("decoder-timeout-terminal"))
        assertTrue(pa.contains("ERROR_CODE_DECODER_QUERY_FAILED"))
        // code169/171 kept, not Instinct's code168 base
        assertTrue(pa.contains("SEEK_GRACE_MS = 2_500L"))
        assertTrue(pa.contains("duration - 1000"))
        assertTrue(pa.contains("errorRecoveryAttempts = 0"))
        val svc=File("src/main/java/com/ksra/sebplayer/PlaybackService.kt").readText()
        assertTrue(svc.contains("service-software-switch"))
        assertTrue(svc.contains("force = liveHardware"))
        assertTrue(svc.contains("onVideoFrameProcessingOffset"))
        assertTrue(svc.contains("error.errorCode != 1003"))
        val gate=File("src/main/java/com/ksra/sebplayer/SebCodecGate.kt").readText()
        assertTrue(gate.contains("ExoPlaybackException"))
        assertFalse(gate.contains("mime.contains(\"hevc\") -> \"hevc\""))
        assertTrue(gate.contains("MAX_ENTRIES = 20"))
    }
}

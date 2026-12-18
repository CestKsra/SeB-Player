package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v2.7.1 player-core pure logic. */
class PlayerCoreTest {
    @Test fun captionV3Floor() {
        // Slider-touch stored value displays 15sp but is not 15.0f.
        assertEquals(18f, SubtitleSizeDefault.migratedV3(15.4f, false))
        assertEquals(18f, SubtitleSizeDefault.migratedV3(15f, false))
        assertEquals(18f, SubtitleSizeDefault.migratedV3(12f, false))
        // After V3 ran once, a deliberate small size is respected.
        assertEquals(15f, SubtitleSizeDefault.migratedV3(15f, true))
        assertEquals(22f, SubtitleSizeDefault.migratedV3(22f, false))
        assertEquals(18f, SubtitleSizeDefault.migratedV3(18f, false))
    }

    @Test fun diagnosticsHashNeverRaw() {
        val id = "/vault/secret-title.mkv"
        val h = PlayerDiagnostics.hashId(id)
        assertFalse(h.contains("vault"))
        assertFalse(h.contains("secret"))
        assertEquals("-", PlayerDiagnostics.hashId(null))
        assertEquals("-", PlayerDiagnostics.hashId(""))
    }

    @Test fun coreStateFrameTruth() {
        PlayerCoreState.update {
            it.copy(mediaId = "a", firstFrameMediaId = "a") }
        assertTrue(PlayerCoreState.frameRenderedFor("a"))
        assertFalse(PlayerCoreState.frameRenderedFor("b"))
        assertFalse(PlayerCoreState.frameRenderedFor(""))
        // Decoder rebuild voids first-frame evidence.
        PlayerCoreState.update {
            it.copy(firstFrameMediaId = "",
                decoderGeneration = it.decoderGeneration + 1) }
        assertFalse(PlayerCoreState.frameRenderedFor("a"))
        assertTrue(PlayerDiagnostics.snapshotLine()
            .contains("firstFrame=false"))
    }
}

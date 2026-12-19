package com.ksra.sebplayer

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

/**
 * Watch Party pure-logic tests (prototype). Mirrors
 * relay/protocol.js semantics: same thresholds, same verdicts.
 * Drop into app/src/test/java/com/ksra/sebplayer/ with the feature.
 */
class WatchPartyTest {

    @Test fun roomCodeNormalize() {
        assertEquals("ABCD2345", WpRoomCode.normalize("abcd-2345"))
        assertEquals("ABCD2345", WpRoomCode.normalize(" ABCD 2345 "))
        assertNull(WpRoomCode.normalize("ABCD234"))   // too short
        assertNull(WpRoomCode.normalize("ABCD234O"))  // O never issued
        assertNull(WpRoomCode.normalize("ABCD2341"))  // 1 never issued
        assertNull(WpRoomCode.normalize(null))
    }

    @Test fun identityJsonMatchesRelayShape() {
        val id = WpFileIdentity("a".repeat(64), 1_500_000_000L, 5400.0)
        assertTrue(id.isValid)
        val o = JSONObject(WpProtocol.createRoom("Shehab", id))
        assertEquals("create_room", o.getString("type"))
        val f = o.getJSONObject("file")
        assertEquals("a".repeat(64), f.getString("sha256"))
        assertEquals(1_500_000_000L, f.getLong("sizeBytes"))
        assertEquals(5400.0, f.getDouble("durationSec"), 0.001)
    }

    @Test fun fullHashKnownVectorAndCancel() {
        val data = "abc".toByteArray()
        val hash = WpHash.fullSha256(
            open = { ByteArrayInputStream(data) }, sizeBytes = 3)
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            hash)
        assertNull(WpHash.fullSha256(
            open = { ByteArrayInputStream(data) }, sizeBytes = 3,
            isCancelled = { true }))
    }

    @Test fun parseSyncAndGarbage() {
        val m = WpProtocol.parse(
            """{"type":"sync","state":{"playing":true,""" +
            """"positionSec":61.5,"rate":1.0,"serverTimeMs":10000,"epoch":3}}""")
        assertTrue(m is WpMessage.Sync)
        assertEquals(3L, (m as WpMessage.Sync).state.epoch)
        assertNull(WpProtocol.parse("not json"))
        assertNull(WpProtocol.parse("""{"type":"signal","data":{}}"""))
        // Reaction allowlist: arbitrary emoji from wire is dropped.
        assertNull(WpProtocol.parse(
            """{"type":"reaction","from":"x","emoji":"💣"}"""))
    }

    @Test fun clockOffsetMedianOfFastest() {
        val clock = WpClock()
        // Server 5000ms ahead, 100ms RTT, no server processing time.
        clock.onPong(t0 = 0, t1 = 5050, t2 = 5050, t3 = 100)
        assertEquals(5000L, clock.offsetMs)
        assertEquals(6000L, clock.serverNowMs(1000))
    }

    private fun state(playing: Boolean, posSec: Double,
                      serverTimeMs: Long, rate: Float = 1f) =
        WpState(playing, posSec, rate, serverTimeMs, epoch = 1)

    @Test fun scheduledStartWaits() {
        // Play scheduled at server t=11500, now t=10000, at 60s.
        val a = WpSync.decide(state(true, 60.0, 11_500),
            myPositionMs = 60_000, myPlaying = true, serverNowMs = 10_000)
        assertTrue(a is WpSync.Action.WaitThenPlay)
        assertEquals(1_500L, (a as WpSync.Action.WaitThenPlay).waitMs)
        assertEquals(60_000L, a.positionMs)
    }

    @Test fun driftThresholdsMatchRelay() {
        val s = state(true, 60.0, 10_000) // expected 62s at t=12000
        assertTrue(WpSync.decide(s, 62_050, true, 12_000)
            is WpSync.Action.None)                       // <80ms
        val nudge = WpSync.decide(s, 62_300, true, 12_000)
        assertTrue(nudge is WpSync.Action.RateNudge)     // ahead: slow
        assertEquals(0.95f, (nudge as WpSync.Action.RateNudge).rate)
        assertTrue(WpSync.decide(s, 63_000, true, 12_000)
            is WpSync.Action.SeekTo)                     // >400ms
        assertTrue(WpSync.decide(s, 62_000, false, 12_000)
            is WpSync.Action.Play)
    }

    @Test fun pausedStatePausesAndAligns() {
        val s = state(false, 60.0, 10_000)
        assertTrue(WpSync.decide(s, 60_100, true, 12_000)
            is WpSync.Action.Pause)
        val seek = WpSync.decide(s, 55_000, false, 12_000)
        assertTrue(seek is WpSync.Action.SeekTo)
        assertEquals(60_000L, (seek as WpSync.Action.SeekTo).positionMs)
        assertEquals(false, seek.thenPlay)
    }

    @Test fun verdictMapping() {
        assertEquals(WpVerdict.EXACT, wpVerdictOf("exact"))
        assertEquals(WpVerdict.SAME_DURATION_DIFFERENT_FILE,
            wpVerdictOf("same-duration-different-file"))
        assertEquals(WpVerdict.UNKNOWN, wpVerdictOf("whatever"))
    }

    @Test fun reconnectBackoffCaps() {
        assertEquals(1_000L, wpReconnectDelayMs(0))
        assertEquals(30_000L, wpReconnectDelayMs(7))
        assertNull(wpReconnectDelayMs(8))
    }
}

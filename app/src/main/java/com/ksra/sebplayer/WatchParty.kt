package com.ksra.sebplayer

import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.security.MessageDigest
import kotlin.math.abs

/**
 * WATCH PARTY core (prototype, 2026-12-19) — pure logic, no Android,
 * no player, no render path. JVM unit-testable (org.json is already
 * a testImplementation in app/build.gradle.kts).
 *
 * Wire contract = ../relay/protocol.js + server.js + ../DESIGN.md,
 * copied exactly (message names, fields, drift thresholds) so the
 * Android client, relay prototype and desktop/web client agree.
 * Host-authoritative: only the host sends sync; epoch kills stale
 * commands; play/seek are scheduled in server time (+1500/+1200ms)
 * so every device starts together.
 *
 * NOT here: transport (WatchPartyTransportOkHttp.kt), player glue
 * (WatchPartyPlayerHook.kt), UI (WatchPartyUi.kt). Endpoint is not
 * hardcoded — no relay is deployed (see PATCH-PLAN.md blockers).
 */

// Room code: server-generated, 8 chars, alphabet without 0/O/1/I/L.
object WpRoomCode {
    const val LENGTH = 8
    private const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"

    /** Accept "abcd-2345" / spaces / lowercase. Ambiguous chars are
     *  rejected, never guessed — a guessed code joins a wrong room. */
    fun normalize(raw: String?): String? =
        raw.orEmpty().uppercase().filter { it.isLetterOrDigit() }
            .takeIf { it.length == LENGTH && it.all { c -> c in ALPHABET } }
}

// ------------------------------------------------------------------
// File identity (relay fileIdentityValid): full SHA-256 + size +
// durationSec are required; chunkRoot optional (transfer modes B/C).
// Full hash of a multi-GB film on a weak phone takes tens of
// seconds: compute once, cache by (uri,size,mtime) — glue layer.
// Sample hash below is only a fast pre-check / cache key, it is
// NOT sent as identity (relay would reject it as bad_file_identity
// if it were not the full hash — and it must never pretend to be).
// ------------------------------------------------------------------
data class WpFileIdentity(
    val sha256: String,        // full-file, hex64
    val sizeBytes: Long,
    val durationSec: Double,
    val chunkRoot: String? = null,
    val title: String = ""     // local display only; relay ignores it
) {
    val isValid: Boolean get() =
        sha256.matches(Regex("[0-9a-f]{64}")) && sizeBytes > 0 &&
            durationSec > 0

    fun toJson(): JSONObject = JSONObject()
        .put("sha256", sha256).put("sizeBytes", sizeBytes)
        .put("durationSec", durationSec)
        .apply { chunkRoot?.let { put("chunkRoot", it) } }

    companion object {
        fun fromJson(o: JSONObject?): WpFileIdentity? = o?.let {
            WpFileIdentity(
                sha256 = it.optString("sha256"),
                sizeBytes = it.optLong("sizeBytes", -1L),
                durationSec = it.optDouble("durationSec", -1.0),
                chunkRoot = it.optString("chunkRoot")
                    .takeIf { s -> s.isNotEmpty() })
        }
    }
}

enum class WpVerdict { EXACT, SAME_DURATION_DIFFERENT_FILE, DIFFERENT, INVALID, UNKNOWN }

fun wpVerdictOf(relayVerdict: String?): WpVerdict = when (relayVerdict) {
    "exact" -> WpVerdict.EXACT
    "same-duration-different-file" -> WpVerdict.SAME_DURATION_DIFFERENT_FILE
    "different" -> WpVerdict.DIFFERENT
    "invalid" -> WpVerdict.INVALID
    else -> WpVerdict.UNKNOWN
}

object WpHash {
    private fun hex(digest: ByteArray): String =
        digest.joinToString("") { "%02x".format(it) }

    /** Full-file SHA-256, streamed (never loads the file). Call on
     *  Dispatchers.IO; [onProgress] 0f..1f for the "checking file"
     *  UI. Null on read failure / cancellation via [isCancelled]. */
    fun fullSha256(open: () -> InputStream?, sizeBytes: Long,
                   isCancelled: () -> Boolean = { false },
                   onProgress: (Float) -> Unit = {}): String? = try {
        val md = MessageDigest.getInstance("SHA-256")
        val input = open() ?: return null
        input.use { stream ->
            val buf = ByteArray(256 * 1024)
            var done = 0L
            while (true) {
                if (isCancelled()) return null
                val n = stream.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n); done += n
                if (sizeBytes > 0)
                    onProgress((done.toFloat() / sizeBytes).coerceIn(0f, 1f))
            }
        }
        hex(md.digest())
    } catch (e: Exception) { null }

    /** Fast pre-check fingerprint (head/mid/tail 1MiB + size).
     *  Local use only: cache key + "probably same file" hint while
     *  the full hash runs. [openAt] returns a stream at an offset. */
    fun sampleFingerprint(sizeBytes: Long,
                          openAt: (Long) -> InputStream?): String {
        if (sizeBytes <= 0) return ""
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            md.update(sizeBytes.toString().toByteArray(Charsets.UTF_8))
            val chunk = 1024 * 1024
            val offsets = listOf(0L, maxOf(0L, sizeBytes / 2 - chunk / 2),
                maxOf(0L, sizeBytes - chunk)).distinct()
            val buf = ByteArray(64 * 1024)
            for (off in offsets) {
                val input = openAt(off) ?: return ""
                input.use { stream ->
                    var left = chunk
                    while (left > 0) {
                        val n = stream.read(buf, 0, minOf(buf.size, left))
                        if (n <= 0) break
                        md.update(buf, 0, n); left -= n
                    }
                }
            }
            hex(md.digest())
        } catch (e: Exception) { "" }
    }
}

// ------------------------------------------------------------------
// Wire protocol — mirrors relay/server.js exactly.
// ------------------------------------------------------------------
data class WpState(
    val playing: Boolean,
    val positionSec: Double,
    val rate: Float,
    val serverTimeMs: Long, // may be FUTURE: scheduled start
    val epoch: Long
) {
    companion object {
        fun fromJson(o: JSONObject?) = WpState(
            playing = o?.optBoolean("playing") ?: false,
            positionSec = o?.optDouble("positionSec", 0.0) ?: 0.0,
            rate = (o?.optDouble("rate", 1.0) ?: 1.0).toFloat()
                .coerceIn(0.25f, 2f),
            serverTimeMs = o?.optLong("serverTimeMs") ?: 0L,
            epoch = o?.optLong("epoch") ?: 0L)
    }
}

data class WpMember(val id: String, val name: String, val role: String,
                    val verdict: WpVerdict, val ready: Boolean)

sealed class WpMessage {
    data class RoomCreated(val code: String, val hostToken: String,
                           val memberId: String, val state: WpState,
                           val roster: List<WpMember>) : WpMessage()
    data class Joined(val code: String, val memberId: String,
                      val hostFile: WpFileIdentity?, val state: WpState,
                      val roster: List<WpMember>) : WpMessage()
    data class Roster(val roster: List<WpMember>) : WpMessage()
    data class FileVerdict(val verdict: WpVerdict) : WpMessage()
    data class Sync(val state: WpState) : WpMessage()
    data class Chat(val fromId: String, val name: String,
                    val text: String) : WpMessage()
    data class Reaction(val fromId: String, val emoji: String,
                        val positionSec: Double) : WpMessage()
    /** WebRTC SDP/ICE + transfer handshake (WatchPartyTransfer.kt),
     *  addressed peer-to-peer inside the room by the relay. */
    data class Signal(val fromId: String, val data: JSONObject) : WpMessage()
    /** Encrypted relay-fallback chunk part (base64, part header
     *  inside the payload — see WpRelayChunkFrames). */
    data class Chunk(val fromId: String, val index: Int,
                     val dataB64: String) : WpMessage()
    data class RoomLocked(val locked: Boolean) : WpMessage()
    data class RoomClosed(val reason: String) : WpMessage()
    data class TimePong(val t0: Long, val t1: Long, val t2: Long) : WpMessage()
    data class Error(val code: String) : WpMessage()
}

object WpProtocol {
    val REACTIONS = listOf("❤️", "😂", "😮", "😢", "🔥", "👏")
    const val MAX_CHAT_CHARS = 500 // relay LIMITS.maxChatChars

    fun createRoom(name: String, file: WpFileIdentity): String =
        JSONObject().put("type", "create_room")
            .put("name", name.take(40)).put("file", file.toJson()).toString()

    fun joinRoom(code: String, name: String): String =
        JSONObject().put("type", "join_room").put("code", code)
            .put("name", name.take(40)).toString()

    fun announceFile(file: WpFileIdentity): String =
        JSONObject().put("type", "announce_file")
            .put("file", file.toJson()).toString()

    fun ready(ready: Boolean): String = JSONObject()
        .put("type", "ready").put("ready", ready).toString()

    /** Host only. action: play | pause | seek | rate. */
    fun sync(action: String, positionSec: Double, rate: Float): String =
        JSONObject().put("type", "sync").put("action", action)
            .put("positionSec", positionSec)
            .put("rate", rate.toDouble()).toString()

    fun heartbeat(positionSec: Double, epoch: Long): String =
        JSONObject().put("type", "heartbeat")
            .put("positionSec", positionSec).put("epoch", epoch).toString()

    fun chat(text: String): String = JSONObject().put("type", "chat")
        .put("text", text.trim().take(MAX_CHAT_CHARS)).toString()

    fun reaction(emoji: String): String = JSONObject()
        .put("type", "reaction").put("emoji", emoji).toString()

    fun lockRoom(locked: Boolean): String = JSONObject()
        .put("type", "lock_room").put("locked", locked).toString()

    fun timePing(t0: Long): String = JSONObject()
        .put("type", "time_ping").put("t0", t0).toString()

    /** Addressed signaling; [dataJson] is a WpTransferSignal payload
     *  or an SDP/ICE envelope from the WebRTC implementation. */
    fun signal(toMemberId: String, dataJson: String): String =
        JSONObject().put("type", "signal").put("to", toMemberId)
            .put("data", JSONObject(dataJson)).toString()

    /** Host-only on the relay; ciphertext part, never plaintext. */
    fun chunkRelay(toMemberId: String, index: Int,
                   dataB64: String): String =
        JSONObject().put("type", "chunk_relay").put("to", toMemberId)
            .put("index", index).put("dataB64", dataB64).toString()

    private fun rosterOf(arr: JSONArray?): List<WpMember> {
        if (arr == null) return emptyList()
        return (0 until minOf(arr.length(), 16)).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            WpMember(id = o.optString("id"),
                name = o.optString("name").take(40),
                role = o.optString("role"),
                verdict = wpVerdictOf(o.optString("fileVerdict")),
                ready = o.optBoolean("ready"))
        }
    }

    /** Null = ignore frame. Never throws. */
    fun parse(frame: String): WpMessage? = try {
        val o = JSONObject(frame)
        when (o.optString("type")) {
            "room_created" -> WpMessage.RoomCreated(
                code = o.optString("code"),
                hostToken = o.optString("hostToken"),
                memberId = o.optString("memberId"),
                state = WpState.fromJson(o.optJSONObject("state")),
                roster = rosterOf(o.optJSONArray("roster")))
            "joined" -> WpMessage.Joined(
                code = o.optString("code"),
                memberId = o.optString("memberId"),
                hostFile = WpFileIdentity.fromJson(
                    o.optJSONObject("hostFile")),
                state = WpState.fromJson(o.optJSONObject("state")),
                roster = rosterOf(o.optJSONArray("roster")))
            "roster" -> WpMessage.Roster(rosterOf(o.optJSONArray("roster")))
            "file_verdict" -> WpMessage.FileVerdict(
                wpVerdictOf(o.optString("verdict")))
            "sync" -> WpMessage.Sync(
                WpState.fromJson(o.optJSONObject("state")))
            "chat" -> WpMessage.Chat(fromId = o.optString("from"),
                name = o.optString("name").take(40),
                text = o.optString("text").take(MAX_CHAT_CHARS))
            "reaction" -> o.optString("emoji")
                .takeIf { it in REACTIONS }?.let {
                    WpMessage.Reaction(o.optString("from"), it,
                        o.optDouble("positionSec", 0.0)) }
            "room_locked" -> WpMessage.RoomLocked(o.optBoolean("locked"))
            "room_closed" -> WpMessage.RoomClosed(o.optString("reason"))
            "time_pong" -> WpMessage.TimePong(o.optLong("t0"),
                o.optLong("t1"), o.optLong("t2"))
            "signal" -> o.optJSONObject("data")?.let {
                WpMessage.Signal(o.optString("from"), it) }
            "chunk" -> WpMessage.Chunk(o.optString("from"),
                o.optInt("index", -1), o.optString("dataB64"))
            "error" -> WpMessage.Error(o.optString("code"))
            else -> null
        }
    } catch (e: Exception) { null }
}

// ------------------------------------------------------------------
// Clock sync + drift — thresholds copied from relay/protocol.js
// (estimateOffset / expectedPosition / decideCorrection).
// ------------------------------------------------------------------
class WpClock {
    private data class Sample(val rtt: Long, val offset: Long)
    private val samples = mutableListOf<Sample>()
    @Volatile var offsetMs: Long = 0L; private set // server - mine
    @Volatile var hasSample: Boolean = false; private set

    fun onPong(t0: Long, t1: Long, t2: Long, t3: Long) {
        val rtt = (t3 - t0) - (t2 - t1)
        if (rtt < 0 || rtt > 10_000) return
        samples += Sample(rtt, ((t1 - t0) + (t2 - t3)) / 2)
        while (samples.size > 8) samples.removeAt(0)
        val best = samples.sortedBy { it.rtt }
            .take(maxOf(1, (samples.size + 1) / 2))
            .map { it.offset }.sorted()
        offsetMs = best[best.size / 2]
        hasSample = true
    }

    fun serverNowMs(myNowMs: Long): Long = myNowMs + offsetMs
}

object WpSync {
    /** Host playhead (sec) at server time [serverNowMs]. Before a
     *  scheduled start (serverTimeMs in future) it is positionSec. */
    fun expectedPositionSec(s: WpState, serverNowMs: Long): Double =
        if (!s.playing || serverNowMs <= s.serverTimeMs) s.positionSec
        else s.positionSec + s.rate * (serverNowMs - s.serverTimeMs) / 1000.0

    sealed class Action {
        object None : Action()
        /** Drift 80–400ms: temporary speed nudge, restore after. */
        data class RateNudge(val rate: Float) : Action()
        data class SeekTo(val positionMs: Long,
                          val thenPlay: Boolean) : Action()
        /** Scheduled start in future: hold paused at position,
         *  play when server time arrives (glue delays [waitMs]). */
        data class WaitThenPlay(val positionMs: Long,
                                val waitMs: Long) : Action()
        object Pause : Action()
        object Play : Action()
    }

    fun decide(s: WpState, myPositionMs: Long, myPlaying: Boolean,
               serverNowMs: Long): Action {
        val targetMs = (expectedPositionSec(s, serverNowMs) * 1000).toLong()
        val driftMs = myPositionMs - targetMs // local - expected
        if (!s.playing) {
            return when {
                abs(driftMs) > 500 ->
                    Action.SeekTo(targetMs, thenPlay = false)
                myPlaying -> Action.Pause
                else -> Action.None
            }
        }
        if (serverNowMs < s.serverTimeMs)
            return Action.WaitThenPlay(
                targetMs, s.serverTimeMs - serverNowMs)
        return when {
            abs(driftMs) < 80 -> if (myPlaying) Action.None else Action.Play
            abs(driftMs) <= 400 ->
                if (myPlaying) Action.RateNudge(
                    s.rate * if (driftMs > 0) 0.95f else 1.05f)
                else Action.SeekTo(targetMs, thenPlay = true)
            else -> Action.SeekTo(targetMs, thenPlay = true)
        }
    }
}

// ------------------------------------------------------------------
// Transport seam + shared UI state shapes.
// ------------------------------------------------------------------
interface WpTransport {
    fun connect(url: String, onFrame: (String) -> Unit,
                onClosed: (String?) -> Unit)
    fun send(frame: String): Boolean
    fun close()
}

enum class WpPhase { IDLE, HASHING, CONNECTING, IN_ROOM, RECONNECTING, FAILED }

data class WpChatLine(val name: String, val text: String,
                      val mine: Boolean = false)

/** Reconnect backoff: 1s,2s,4s,... cap 30s, give up after 8.
 *  NOTE: relay rooms die when the host socket drops and guests are
 *  dropped on disconnect (no resume token in prototype) — reconnect
 *  = re-join with same code (guest) / room is gone (host). See
 *  PATCH-PLAN.md "needed from relay/Instinct". */
fun wpReconnectDelayMs(attempt: Int): Long? =
    if (attempt >= 8) null
    else minOf(30_000L, 1_000L shl attempt.coerceAtMost(5))

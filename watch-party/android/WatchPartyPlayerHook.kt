package com.ksra.sebplayer

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.InputStream

/**
 * WATCH PARTY player glue (prototype) — the ONLY file that talks to
 * the player, and it does so exclusively through the public
 * MediaController surface PlayerActivity already uses:
 * play() / pause() / seekTo() / playbackParameters + a separate
 * Player.Listener. It never touches PlayerView, surfaces,
 * RenderRepair, PlaybackService or the decoder. Position comes
 * from PlaybackClock.nowMs() (the service player's real clock),
 * never MediaController.currentPosition (known-frozen proxy).
 *
 * Host-authoritative (relay enforces host-only sync). The host also
 * applies the relay's scheduled-start state it gets echoed back, so
 * host and guests start on the same server instant.
 */
class WatchPartySession(
    private val endpoint: String, // wss://… — NO default exists yet
    private val transport: WpTransport = WpOkHttpTransport()
) {
    var phase by mutableStateOf(WpPhase.IDLE); private set
    var roomCode by mutableStateOf(""); private set
    var isHost by mutableStateOf(false); private set
    var roster by mutableStateOf<List<WpMember>>(emptyList()); private set
    var verdict by mutableStateOf(WpVerdict.UNKNOWN); private set
    var chat by mutableStateOf<List<WpChatLine>>(emptyList()); private set
    var lastReaction by mutableStateOf<Pair<String, Long>?>(null); private set
    var errorText by mutableStateOf<String?>(null); private set
    var outOfSync by mutableStateOf(false); private set
    var hashProgress by mutableStateOf(0f); private set
    var locked by mutableStateOf(false); private set
    /** Host's announced file (guest side): drives the transfer
     *  offer when verdict is DIFFERENT / no local file yet. */
    var hostFile by mutableStateOf<WpFileIdentity?>(null); private set
    var myIdentity by mutableStateOf<WpFileIdentity?>(null); private set

    /** Transfer glue hooks (WatchPartyTransfer.kt engines live in
     *  the manager, PATCH-PLAN Phase 2/3). Set by UI/manager;
     *  null = transfer not wired, frames are dropped honestly. */
    var onSignal: ((fromId: String, data: org.json.JSONObject) -> Unit)? = null
    var onChunk: ((fromId: String, index: Int, dataB64: String) -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val clock = WpClock()
    private var controller: MediaController? = null
    private var listener: Player.Listener? = null
    private var lastState: WpState? = null
    private var myMemberId = ""
    private var myName = ""
    private var applyingRemoteUntilMs = 0L // echo suppression window
    private var scheduledJob: Job? = null
    private var loopsJob: Job? = null
    private var hashJob: Job? = null
    private var nudged = false
    @Volatile private var closed = false

    // --------------------------------------------------------------
    // Lifecycle
    // --------------------------------------------------------------
    fun attachController(c: MediaController) {
        if (controller === c) return
        detachController()
        controller = c
        val l = object : Player.Listener {
            override fun onPlayWhenReadyChanged(
                    playWhenReady: Boolean, reason: Int) {
                if (phase != WpPhase.IN_ROOM || applying()) return
                if (isHost) {
                    // Relay schedules play +1500ms; hold locally and
                    // let the echoed sync state start everyone (incl.
                    // host) together. Pause is immediate on relay.
                    if (playWhenReady) {
                        controller?.pause()
                        sendSync("play")
                    } else sendSync("pause")
                } else if (!playWhenReady) {
                    outOfSync = true // guest paused: don't fight them
                }
            }
            override fun onPositionDiscontinuity(
                    old: Player.PositionInfo, new: Player.PositionInfo,
                    reason: Int) {
                if (phase != WpPhase.IN_ROOM || applying()) return
                if (reason != Player.DISCONTINUITY_REASON_SEEK &&
                    reason != Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT)
                    return
                if (isHost) sendSync("seek") else outOfSync = true
            }
            override fun onPlaybackParametersChanged(
                    params: PlaybackParameters) {
                if (phase != WpPhase.IN_ROOM || applying() || nudged)
                    return
                if (isHost) sendSync("rate")
            }
        }
        listener = l
        c.addListener(l)
    }

    fun detachController() {
        val c = controller; val l = listener
        if (c != null && l != null) runCatching { c.removeListener(l) }
        controller = null; listener = null
    }

    private fun applying(): Boolean =
        System.currentTimeMillis() < applyingRemoteUntilMs

    private fun suppressEcho(ms: Long = 1_500) {
        applyingRemoteUntilMs = System.currentTimeMillis() + ms
    }

    // --------------------------------------------------------------
    // Create / join: hash file first (cached), then connect.
    // [uriString] is the queue uri / mediaId PlayerActivity holds.
    // NEVER call for Vault playback (UI hides the entry, like Cast).
    // --------------------------------------------------------------
    fun startHost(ctx: Context, uriString: String, title: String,
                  name: String) = begin(ctx, uriString, title, name, null)

    fun join(ctx: Context, code: String, uriString: String,
             title: String, name: String) {
        val normalized = WpRoomCode.normalize(code)
        if (normalized == null) {
            phase = WpPhase.FAILED
            errorText = "That code doesn't look right — 8 letters/numbers."
            return
        }
        begin(ctx, uriString, title, name, normalized)
    }

    private fun begin(ctx: Context, uriString: String, title: String,
                      name: String, joinCode: String?) {
        if (phase == WpPhase.HASHING || phase == WpPhase.CONNECTING ||
            phase == WpPhase.IN_ROOM) return
        if (endpoint.isBlank() || !endpoint.startsWith("wss://")) {
            phase = WpPhase.FAILED
            errorText = "Watch Party server is not set up yet."
            return
        }
        if (joinCode == null && phase == WpPhase.FAILED) { /* host retry ok */ }
        myName = name.ifBlank { "Guest" }.take(40)
        errorText = null; outOfSync = false; chat = emptyList()
        phase = WpPhase.HASHING; hashProgress = 0f
        val appCtx = ctx.applicationContext
        hashJob = scope.launch {
            val identity = withContext(Dispatchers.IO) {
                identityFor(appCtx, uriString, title) { p ->
                    main.post { hashProgress = p } }
            }
            if (identity == null || !identity.isValid) {
                phase = WpPhase.FAILED
                errorText = "Could not check this file " +
                    "(size/duration unknown or unreadable). " +
                    "Watch Party needs a local file."
                return@launch
            }
            phase = WpPhase.CONNECTING
            connect(joinCode, identity)
        }
    }

    /** Guest with NO local file: join for chat + transfer offer.
     *  After the download verifies, call [announceDownloaded] and
     *  sync starts driving the player. */
    fun joinForTransfer(code: String, name: String) {
        val normalized = WpRoomCode.normalize(code)
        if (normalized == null) {
            phase = WpPhase.FAILED
            errorText = "That code doesn't look right — 8 letters/numbers."
            return
        }
        if (endpoint.isBlank() || !endpoint.startsWith("wss://")) {
            phase = WpPhase.FAILED
            errorText = "Watch Party server is not set up yet."
            return
        }
        if (phase == WpPhase.IN_ROOM || phase == WpPhase.CONNECTING)
            return
        myName = name.ifBlank { "Guest" }.take(40)
        errorText = null; outOfSync = false; chat = emptyList()
        myIdentity = null; verdict = WpVerdict.UNKNOWN
        phase = WpPhase.CONNECTING
        closed = false
        transport.connect(endpoint, onFrame = { frame ->
            main.post { onFrame(frame, normalized, null) }
        }, onClosed = { why ->
            main.post {
                if (closed) return@post
                phase = WpPhase.FAILED
                errorText = "Connection lost — join again with the " +
                    "same code; the download resumes from its bitmap."
                if (why != null) errorText = "$errorText ($why)"
                stopLoops()
            }
        })
        transport.send(WpProtocol.joinRoom(normalized, myName))
        startLoops()
    }

    /** Transfer finished + full-file SHA verified by glue: announce
     *  identity, relay answers verdict, then resync to host state. */
    fun announceDownloaded(identity: WpFileIdentity) {
        myIdentity = identity
        transport.send(WpProtocol.announceFile(identity))
        transport.send(WpProtocol.ready(true))
        lastState?.let { applyState(it) }
    }

    fun sendSignal(toMemberId: String, dataJson: String): Boolean =
        phase == WpPhase.IN_ROOM &&
            transport.send(WpProtocol.signal(toMemberId, dataJson))

    fun sendChunkRelay(toMemberId: String, index: Int,
                       dataB64: String): Boolean =
        isHost && phase == WpPhase.IN_ROOM &&
            transport.send(WpProtocol.chunkRelay(
                toMemberId, index, dataB64))

    private fun connect(joinCode: String?, identity: WpFileIdentity) {
        closed = false
        myIdentity = identity
        transport.connect(endpoint, onFrame = { frame ->
            main.post { onFrame(frame, joinCode, identity) }
        }, onClosed = { why ->
            main.post {
                if (closed) return@post
                // Relay prototype has no resume: host drop = room
                // gone, guest drop = must re-join. Say so honestly.
                phase = WpPhase.FAILED
                errorText = if (isHost)
                    "Connection lost — the room closed for everyone."
                else "Connection lost — join again with the same code."
                if (why != null) errorText = "$errorText ($why)"
                stopLoops()
            }
        })
        // First frame after socket opens: OkHttp queues sends until
        // open; create/join is idempotent-safe because relay errors
        // already_in_room on a duplicate.
        val first = if (joinCode == null)
            WpProtocol.createRoom(myName, identity)
        else WpProtocol.joinRoom(joinCode, myName)
        transport.send(first)
        if (joinCode != null) {
            // Guest announces its file right after join; relay
            // answers file_verdict. (If join failed, relay errors
            // not_in_room and we surface the join error first.)
            transport.send(WpProtocol.announceFile(identity))
        }
        startLoops()
    }

    fun leave() {
        closed = true
        hashJob?.cancel(); scheduledJob?.cancel(); stopLoops()
        runCatching { transport.close() }
        phase = WpPhase.IDLE; roomCode = ""; roster = emptyList()
        verdict = WpVerdict.UNKNOWN; outOfSync = false
        lastState = null; restoreRate()
    }

    fun dispose() { leave(); detachController(); scope.cancel() }

    // --------------------------------------------------------------
    // Incoming
    // --------------------------------------------------------------
    private fun onFrame(frame: String, joinCode: String?,
                        identity: WpFileIdentity?) {
        when (val m = WpProtocol.parse(frame)) {
            is WpMessage.RoomCreated -> {
                isHost = true; roomCode = m.code
                myMemberId = m.memberId; roster = m.roster
                verdict = WpVerdict.EXACT; phase = WpPhase.IN_ROOM
                lastState = m.state
            }
            is WpMessage.Joined -> {
                isHost = false; roomCode = m.code
                myMemberId = m.memberId; roster = m.roster
                hostFile = m.hostFile
                phase = WpPhase.IN_ROOM; lastState = m.state
                // No local file yet (transfer guest): do not drive
                // the player until the download lands + verdict is
                // exact; chat/reactions already work.
                if (myIdentity != null) applyState(m.state)
            }
            is WpMessage.Signal -> onSignal?.invoke(m.fromId, m.data)
            is WpMessage.Chunk -> onChunk?.invoke(
                m.fromId, m.index, m.dataB64)
            is WpMessage.Roster -> roster = m.roster
            is WpMessage.FileVerdict -> {
                verdict = m.verdict
                if (m.verdict == WpVerdict.DIFFERENT ||
                    m.verdict == WpVerdict.INVALID)
                    errorText = "This is not the host's file — " +
                        "sync will drift. Get the same file to watch together."
                else if (m.verdict ==
                        WpVerdict.SAME_DURATION_DIFFERENT_FILE)
                    errorText = "Same length, different file — " +
                        "sync may drift a little."
                else errorText = null
            }
            is WpMessage.Sync -> {
                if (lastState != null &&
                    m.state.epoch < (lastState?.epoch ?: 0L)) return
                lastState = m.state
                if ((!outOfSync || isHost) &&
                    (isHost || myIdentity != null)) applyState(m.state)
            }
            is WpMessage.Chat -> chat =
                (chat + WpChatLine(m.name, m.text)).takeLast(100)
            is WpMessage.Reaction ->
                lastReaction = m.emoji to System.currentTimeMillis()
            is WpMessage.RoomLocked -> locked = m.locked
            is WpMessage.RoomClosed -> {
                phase = WpPhase.FAILED
                errorText = "The host left — room closed."
                stopLoops()
            }
            is WpMessage.TimePong ->
                clock.onPong(m.t0, m.t1, m.t2, System.currentTimeMillis())
            is WpMessage.Error -> {
                errorText = wpErrorText(m.code)
                if (phase == WpPhase.CONNECTING &&
                    m.code != "not_in_room") {
                    phase = WpPhase.FAILED; stopLoops()
                    runCatching { transport.close() }
                }
            }
            null -> Unit
        }
    }

    private fun wpErrorText(code: String): String = when (code) {
        "room_not_found" -> "Room not found — check the code."
        "room_locked" -> "This room is locked."
        "room_full" -> "This room is full (8 people max)."
        "join_rate_limited" -> "Too many tries — wait a minute."
        "bad_file_identity" -> "File check failed — try again."
        "rate_limited" -> "Slow down a little."
        else -> "Watch Party error ($code)."
    }

    // --------------------------------------------------------------
    // Applying remote state — controller only, echo-suppressed.
    // --------------------------------------------------------------
    private fun applyState(s: WpState) {
        val c = controller ?: return
        val serverNow = clock.serverNowMs(System.currentTimeMillis())
        val myPos = PlaybackClock.nowMs()
        when (val a = WpSync.decide(s, myPos, c.playWhenReady, serverNow)) {
            is WpSync.Action.None -> restoreRate()
            is WpSync.Action.Play -> { suppressEcho(); c.play() }
            is WpSync.Action.Pause -> { suppressEcho(); c.pause() }
            is WpSync.Action.RateNudge -> {
                suppressEcho(3_500); nudged = true
                runCatching { c.playbackParameters =
                    PlaybackParameters(a.rate,
                        c.playbackParameters.pitch) }
                scheduledJob?.cancel()
                scheduledJob = scope.launch {
                    delay(3_000); restoreRate() }
            }
            is WpSync.Action.SeekTo -> {
                suppressEcho(); restoreRate()
                c.seekTo(a.positionMs)
                if (a.thenPlay) c.play() else c.pause()
            }
            is WpSync.Action.WaitThenPlay -> {
                suppressEcho(a.waitMs + 1_500); restoreRate()
                c.pause()
                if (abs(PlaybackClock.nowMs() - a.positionMs) > 500)
                    c.seekTo(a.positionMs)
                scheduledJob?.cancel()
                scheduledJob = scope.launch {
                    delay(a.waitMs.coerceIn(0L, 5_000L))
                    suppressEcho(); controller?.play()
                }
            }
        }
    }

    private fun restoreRate() {
        if (!nudged) return
        nudged = false
        val rate = lastState?.rate ?: 1f
        suppressEcho(800)
        runCatching { controller?.let { c ->
            c.playbackParameters = PlaybackParameters(rate,
                c.playbackParameters.pitch) } }
    }

    fun resync() {
        outOfSync = false
        lastState?.let { applyState(it) }
    }

    // --------------------------------------------------------------
    // Outgoing
    // --------------------------------------------------------------
    private fun sendSync(action: String) {
        val posSec = PlaybackClock.nowMs() / 1000.0
        val rate = controller?.playbackParameters?.speed ?: 1f
        transport.send(WpProtocol.sync(action, posSec, rate))
    }

    fun sendChat(text: String) {
        val clean = text.trim().take(WpProtocol.MAX_CHAT_CHARS)
        if (clean.isEmpty() || phase != WpPhase.IN_ROOM) return
        if (transport.send(WpProtocol.chat(clean)))
            chat = (chat + WpChatLine(myName, clean, mine = true))
                .takeLast(100) // relay broadcasts to others only
    }

    fun sendReaction(emoji: String) {
        if (emoji !in WpProtocol.REACTIONS ||
            phase != WpPhase.IN_ROOM) return
        transport.send(WpProtocol.reaction(emoji))
        lastReaction = emoji to System.currentTimeMillis()
    }

    fun setLocked(value: Boolean) {
        if (isHost) transport.send(WpProtocol.lockRoom(value))
    }

    private fun startLoops() {
        stopLoops()
        loopsJob = scope.launch {
            var tick = 0
            while (isActive) {
                transport.send(WpProtocol.timePing(
                    System.currentTimeMillis()))
                if (isHost && phase == WpPhase.IN_ROOM) {
                    lastState?.let { st ->
                        transport.send(WpProtocol.heartbeat(
                            PlaybackClock.nowMs() / 1000.0, st.epoch)) }
                }
                tick++
                delay(if (tick < 4) 1_000 else 5_000)
            }
        }
    }

    private fun stopLoops() { loopsJob?.cancel(); loopsJob = null }

    // --------------------------------------------------------------
    // Identity: size + duration + full SHA-256 (cached).
    // Streams (http) return null: relay identity requires a local
    // file; stream parties are out of v1 scope (DESIGN mode A).
    // --------------------------------------------------------------
    private fun identityFor(ctx: Context, uriString: String,
                            title: String,
                            onProgress: (Float) -> Unit):
            WpFileIdentity? {
        if (uriString.startsWith("http://") ||
            uriString.startsWith("https://")) return null
        val uri = Uri.parse(uriString)
        val file = when {
            uri.scheme == "file" -> uri.path?.let { File(it) }
            uri.scheme == null && uriString.startsWith("/") ->
                File(uriString)
            else -> null
        }
        val size = file?.takeIf { it.exists() }?.length()
            ?: querySize(ctx, uri)
        if (size <= 0) return null
        val durationSec = (PlaybackClock.durationMs
            .takeIf { it > 0 } ?: controller?.duration ?: 0L) / 1000.0
        if (durationSec <= 0) return null

        val prefs = ctx.getSharedPreferences(
            "seb_watchparty_hash", Context.MODE_PRIVATE)
        val cacheKey = SecureStore.sha256Hex("$uriString|$size")
        val cached = prefs.getString(cacheKey, null)
        val hash = cached ?: WpHash.fullSha256(
            open = { openStream(ctx, uri, file) },
            sizeBytes = size,
            isCancelled = { closed },
            onProgress = onProgress)?.also {
            prefs.edit().putString(cacheKey, it).apply()
        } ?: return null
        return WpFileIdentity(sha256 = hash, sizeBytes = size,
            durationSec = durationSec, title = title)
    }

    private fun querySize(ctx: Context, uri: Uri): Long = try {
        ctx.contentResolver.query(uri,
            arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { c -> if (c.moveToFirst() && !c.isNull(0))
                c.getLong(0) else -1L } ?: -1L
    } catch (e: Exception) { -1L }

    private fun openStream(ctx: Context, uri: Uri,
                           file: File?): InputStream? = try {
        if (file != null) FileInputStream(file)
        else ctx.contentResolver.openInputStream(uri)
    } catch (e: Exception) { null }

    private fun abs(v: Long): Long = if (v < 0) -v else v
}

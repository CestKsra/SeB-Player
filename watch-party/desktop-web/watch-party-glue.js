'use strict'
/*
 * SeB Watch Party — app.js glue (desktop/watch-party-glue.js, loaded
 * AFTER app.js). Keeps app.js itself almost untouched: this file mounts
 * the panel, owns party/transfer sessions, watches host player state and
 * broadcasts changes, and locks guest playback controls. The only app.js
 * change is a guest-lock guard in seekTo/setSpeed/playpause (see
 * patches/app.js.patch) — sync itself bypasses those via seb.cmd.
 *
 * CONFIG: set relayUrl/inviteBase once the relay domain exists, and add
 * the same host to index.html CSP connect-src. TURN credentials must come
 * from a config endpoint at runtime, never be committed here.
 */
;(function (root, factory) {
  const api = factory()
  if (typeof module !== 'undefined' && module.exports) module.exports = api
  root.SeBWatchPartyGlue = api
  if (typeof document !== 'undefined' && root.SeBWatchParty &&
      document.getElementById('partyHost')) {
    api.init()
  }
})(typeof self !== 'undefined' ? self : this, function () {
  const CONFIG = {
    relayUrl: 'wss://RELAY_HOST_PLACEHOLDER',
    inviteBase: 'https://RELAY_HOST_PLACEHOLDER',
    iceServers: null // null = STUN default in watch-party.js; inject TURN here
  }
  function configReady (cfg) {
    return !!(cfg && /^wss:\/\//.test(cfg.relayUrl) &&
      !/PLACEHOLDER/.test(cfg.relayUrl))
  }

  function init (deps) {
    const d = deps || {}
    const WP = d.WP || (typeof SeBWatchParty !== 'undefined' ? SeBWatchParty : null)
    const UI = d.UI || (typeof SeBWatchPartyUI !== 'undefined' ? SeBWatchPartyUI : null)
    const doc = d.document || document
    const win = d.window || window
    const appState = d.state || (typeof state !== 'undefined' ? state : null)
    const $ = d.$ || (typeof $ !== 'undefined' ? $ : (id) => doc.getElementById(id))
    const playItem = d.play || (typeof play !== 'undefined' ? play : null)
    const cfg = { ...CONFIG, ...(d.config || {}),
      ...(win.SEB_WATCH_PARTY_CONFIG || {}) }
    if (!WP || !UI || !appState) return null

    let party = null
    let stopLoops = null
    let hostManifest = null
    let hostSource = null
    let transferKey = null
    let inviteLink = ''
    let senderSessions = new Map()
    let receiverSession = null
    let hostWatcher = null
    let lastHostState = null

    const panel = UI.createPanel(doc, {
      onHost: () => hostRoom().catch(showError),
      onJoin: (text) => joinRoom(text).catch(showError),
      onReady: (ready) => party && party.setReady(ready),
      onLock: (locked) => party && party.lockRoom(locked),
      onChat: (text) => party ? party.chat(text) : false,
      onReact: (emoji) => party && party.react(emoji),
      onPickLocal: () => pickLocalCopy().catch(showError),
      onTransfer: (action) => transferAction(action).catch(showError),
      onCopyInvite: () => {
        if (inviteLink && win.navigator && win.navigator.clipboard) {
          win.navigator.clipboard.writeText(inviteLink)
          panel.setStatus('Invite link copied. It carries the transfer key — share it privately.')
        }
      },
      onLeave: () => leave()
    }, WP.REACTIONS)
    $('partyHost').appendChild(panel.root)
    const partyBtn = $('partybtn')
    if (partyBtn) partyBtn.onclick = () => panel.toggle()
    if (!configReady(cfg)) {
      panel.setStatus('Watch together needs the relay address configured first.')
    }

    function showError (e) {
      panel.setStatus('Watch together: ' + (e && e.message ? e.message : e))
    }
    function playerName () {
      return (appState.profile && appState.profile.name) || 'Shehab'
    }
    function ensureParty () {
      if (party) return party
      if (!configReady(cfg)) throw new Error('relay_not_configured')
      party = WP.createParty({
        transport: WP.webSocketTransport(cfg.relayUrl, { reconnect: true }),
        player: WP.sebPlayerAdapter(win.seb, () => appState),
        name: playerName()
      })
      party.on('room', (r) => {
        panel.setCode(r.code)
        inviteLink = WP.buildInviteLink(cfg.inviteBase, r.code, transferKey)
        panel.setStatus('Room open. Send the invite link; playback stays on each device.')
      })
      party.on('joined', (r) => {
        panel.setCode(r.code)
        panel.setRoster(r.roster)
        panel.setGuestControlsLocked(true)
        win.__sebPartyGuestLocked = true
        lockGuestControls(true)
        panel.setStatus('Joined. Pick your copy of the film, or download the host copy.')
      })
      party.on('roster', (roster) => panel.setRoster(roster))
      party.on('file_verdict', (v) => panel.setVerdict(v))
      party.on('chat', (m) => panel.addChat(m))
      party.on('reaction', (m) => panel.addReaction(m.emoji))
      party.on('error', (code) => panel.setStatus('Room error: ' + code))
      party.on('room_closed', () => {
        panel.setStatus('The room closed.')
        lockGuestControls(false)
        win.__sebPartyGuestLocked = false
      })
      party.on('signal', (m) => {
        if (m.data && m.data.wp === 1 && m.data.kind === 'xfer-request' &&
            party.role === 'host') {
          startSender(m.from).catch(showError)
        }
      })
      stopLoops = party.startLoops()
      return party
    }
    function lockGuestControls (locked) {
      for (const id of ['playpause', 'speedbtn', 'track']) {
        const n = $(id)
        if (n) {
          n.disabled = !!locked
          n.title = locked ? 'Host controls playback' : ''
        }
      }
      panel.setGuestControlsLocked(locked)
    }
    async function hashCurrentFile () {
      const current = appState.current
      if (!current) throw new Error('open_a_film_first')
      const durationSec = appState.duration / 1000
      if (!(durationSec > 0)) throw new Error('duration_unknown_yet')
      const container = String(current.name || '').split('.').pop().toLowerCase()
      panel.setStatus('Identifying this file (streamed hash)…')
      if (win.seb && win.seb.partyHashFile && typeof current.file === 'string') {
        const hashed = await win.seb.partyHashFile(current.file)
        hostSource = WP.electronSource(win.seb, current.file, hashed.sizeBytes)
        hostManifest = { v: 1, durationSec, container, ...hashed }
      } else if (current.file && typeof current.file.slice === 'function') {
        hostSource = WP.blobSource(current.file)
        hostManifest = await WP.buildManifest({ source: hostSource,
          durationSec, container,
          onProgress: (p) => panel.setStatus(
            `Identifying this file… ${Math.round(p.hashedBytes / p.sizeBytes * 100)}%`) })
      } else {
        throw new Error('file_not_hashable_here')
      }
      return hostManifest
    }
    async function hostRoom () {
      const manifest = await hashCurrentFile()
      transferKey = WP.generateTransferKey()
      ensureParty().createRoom(WP.identityFromManifest(manifest))
      startHostWatcher()
    }
    function startHostWatcher () {
      // Broadcast host play/pause/seek/rate without editing every app.js
      // handler: watch the same state mpv/<video> already maintains.
      lastHostState = snapshot()
      if (hostWatcher) clearInterval(hostWatcher)
      hostWatcher = setInterval(() => {
        if (!party || party.role !== 'host') return
        const cur = snapshot()
        const prev = lastHostState
        lastHostState = cur
        if (!prev) return
        if (cur.paused !== prev.paused) {
          party.sync(cur.paused ? 'pause' : 'play', cur.position, cur.rate)
        } else if (Math.abs(cur.rate - prev.rate) > 0.001) {
          party.sync('rate', cur.position, cur.rate)
        } else {
          const expected = prev.paused ? prev.position
            : prev.position + prev.rate * 0.5
          if (Math.abs(cur.position - expected) > 2) {
            party.sync('seek', cur.position, cur.rate)
          }
        }
      }, 500)
    }
    function snapshot () {
      return { position: appState.pos / 1000, paused: !!appState.paused,
        rate: appState.speed || 1 }
    }
    async function joinRoom (text) {
      const invite = WP.parseInvite(text)
      if (!invite) throw new Error('bad_room_code')
      transferKey = invite.keyBytes
      ensureParty().joinRoom(text)
    }
    function cipherFor (rootHash) {
      if (!transferKey) return null
      return WP.createAesGcmCipher({ keyBytes: transferKey,
        context: (party.code || '') + '|' + rootHash })
    }
    async function startSender (guestId) {
      if (!hostManifest || !hostSource) throw new Error('host_file_not_ready')
      if (senderSessions.has(guestId)) return
      const connected = await WP.connectTransferChannel({
        party, peerId: guestId, initiator: true,
        iceServers: cfg.iceServers || undefined,
        // Relay fallback without the invite key would expose file bytes
        // to the relay. Never do that silently.
        allowRelayFallback: !!transferKey,
        timeoutMs: 20000
      })
      const session = WP.createTransferSender({
        channel: connected.channel, source: hostSource,
        manifest: hostManifest, cipher: cipherFor(hostManifest.chunkRoot),
        onEvent: (ev, data) => {
          if (ev === 'progress') panel.setTransfer(data, connected.mode)
          if (ev === 'complete') {
            panel.setStatus('Guest download complete — same local file, ready to sync.')
            senderSessions.delete(guestId)
          }
          if (ev === 'error') senderSessions.delete(guestId)
        }
      })
      senderSessions.set(guestId, session)
      session.start()
    }
    async function pickGuestStore (header) {
      const id = header.chunkRoot.slice(0, 32)
      if (win.seb && win.seb.partyStoreOpen) {
        return WP.electronStore(win.seb, id)
      }
      const support = WP.detectStorageSupport(win)
      if (support.opfs) {
        const space = await WP.ensureStorageSpace(header.sizeBytes)
        if (!space.ok) throw new Error('not_enough_browser_storage')
        return WP.openOpfsStore(id + '.' + (header.container || 'mkv'))
      }
      if (support.fileSystemAccess) {
        return WP.pickSaveFileStore({
          suggestedName: 'film.' + (header.container || 'mkv'), metaKey: id })
      }
      panel.setStatus('This browser cannot store a download. Pick your own copy instead.')
      throw new Error('download_storage_unavailable')
    }
    async function downloadFromHost () {
      if (!party || party.role !== 'guest' || !party.hostFile) {
        throw new Error('join_a_room_first')
      }
      const host = party.roster.find((m) => m.role === 'host')
      if (!host) throw new Error('host_not_in_room')
      const header = { chunkRoot: party.hostFile.chunkRoot,
        sha256: party.hostFile.sha256, sizeBytes: party.hostFile.sizeBytes,
        container: 'mkv' }
      const store = await pickGuestStore(header)
      // Ask first, then listen for the offer: host creates its sender
      // session on xfer-request (see ensureParty signal handler).
      party.signal(host.id, { wp: 1, kind: 'xfer-request' })
      const connected = await WP.connectTransferChannel({
        party, peerId: host.id, initiator: false,
        iceServers: cfg.iceServers || undefined,
        allowRelayFallback: !!transferKey,
        timeoutMs: 20000
      })
      panel.setStatus(connected.mode === 'webrtc'
        ? 'Downloading directly from the host…'
        : 'Direct connection failed — encrypted relay fallback (slower, quota’d).')
      receiverSession = WP.createTransferReceiver({
        channel: connected.channel, store,
        expectedHeader: party.hostFile,
        cipher: cipherFor(party.hostFile.chunkRoot),
        onEvent: (ev, data) => {
          if (ev === 'progress' || ev === 'manifest') {
            panel.setTransfer(data.progress || data, connected.mode)
          }
          if (ev === 'resuming') {
            panel.setStatus(`Resuming download: ${data.haveChunks}/${data.totalChunks} chunks already verified.`)
          }
        }
      })
      receiverSession.start()
      const result = await receiverSession.done
      const fin = await receiverSession.finalize()
      const item = fin.path
        ? { file: fin.path, name: fin.path.split(/[\\/]/).pop(),
            size: fin.size, kind: 'video' }
        : { file: fin.file, name: fin.name || 'film', size: fin.size, kind: 'video' }
      if (playItem) await playItem(item)
      party.announceFile(WP.identityFromManifest(result.header))
      party.setReady(true)
      panel.setVerdict('exact')
      panel.setStatus('Download verified. Same local file — ready when the host plays.')
    }
    async function pickLocalCopy () {
      if (!party || party.role !== 'guest') throw new Error('join_a_room_first')
      const input = doc.createElement('input')
      input.type = 'file'
      input.accept = 'video/*,.mkv,.mp4,.webm,.mov,.avi,.m4v,.ts'
      const file = await new Promise((resolve) => {
        input.onchange = () => resolve(input.files && input.files[0])
        input.click()
      })
      if (!file) return
      panel.setStatus('Identifying your copy (streamed hash)…')
      let manifest
      const path = win.seb && win.seb.pathForFile ? win.seb.pathForFile(file) : ''
      if (path && win.seb.partyHashFile) {
        const hashed = await win.seb.partyHashFile(path)
        manifest = { v: 1, durationSec: party.hostFile.durationSec, ...hashed }
      } else {
        // Duration comes from a probe element; host duration is only a
        // fallback for the verdict, hash+size decide exactness.
        manifest = await WP.buildManifest({ source: WP.blobSource(file),
          durationSec: party.hostFile.durationSec,
          container: String(file.name || '').split('.').pop().toLowerCase(),
          onProgress: (pr) => panel.setStatus(
            `Identifying your copy… ${Math.round(pr.hashedBytes / pr.sizeBytes * 100)}%`) })
      }
      const identity = WP.identityFromManifest(manifest)
      const verdict = WP.matchVerdict(party.hostFile, identity)
      party.announceFile(identity)
      panel.setVerdict(verdict)
      if (verdict === 'exact' || verdict === 'same-duration-different-file') {
        const item = path
          ? { file: path, name: file.name, size: file.size, kind: 'video' }
          : { file, name: file.name, size: file.size, kind: 'video' }
        if (playItem) await playItem(item)
        if (verdict === 'exact') party.setReady(true)
      }
    }
    async function transferAction (action) {
      if (action === 'download') return downloadFromHost()
      if (!receiverSession) return
      if (action === 'pause') receiverSession.pause()
      if (action === 'resume') receiverSession.resume()
      if (action === 'cancel') receiverSession.cancel()
    }
    function leave () {
      if (stopLoops) stopLoops()
      if (hostWatcher) clearInterval(hostWatcher)
      for (const s of senderSessions.values()) s.cancel()
      senderSessions.clear()
      if (receiverSession) receiverSession.cancel()
      if (party) party.leave()
      party = null
      lockGuestControls(false)
      win.__sebPartyGuestLocked = false
      panel.setStatus('Left the room. Your local file stays on this device.')
    }
    return { panel, leave,
      get party () { return party } }
  }

  return { CONFIG, configReady, init }
})

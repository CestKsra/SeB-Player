'use strict'
/*
 * SeB Watch Party — app.js glue (desktop/watch-party-glue.js, loaded
 * AFTER app.js). Keeps app.js itself almost untouched: this file mounts
 * the panel, owns party + host-file transfer sessions (sync + chat +
 * reactions + host-only file download, guest plays the local copy;
 * canonical transfer_offer/accept/binary frames, WebRTC first,
 * encrypted relay fallback), watches host player state and
 * broadcasts changes, and locks guest playback controls. The only app.js
 * change is a guest-lock guard in seekTo/setSpeed/playpause (see
 * patches/app.js.patch) — sync itself bypasses those via seb.cmd.
 *
 * CONFIG: relayUrl is the sync/transfer relay; inviteBase is the WEB
 * APP origin guests open (NOT the relay — its /party/<code> path 404s
 * as JSON). Invite links are <inviteBase>/?party=<code>#k=<key>; on
 * load the glue spots ?party= in the URL, opens the panel standalone
 * (the player screen may be hidden) with the invite prefilled. Pin the
 * same host in index.html CSP connect-src when it exists (both wss://
 * and https:// — canonical entry is POST /rooms + ws /rooms/:code/ws,
 * see ../PROTOCOL.md). relayUrl is the BASE (wss://host, no path).
 * Runtime override: window.SEB_WATCH_PARTY_CONFIG = {relayUrl, inviteBase}.
 * Resume credentials (host/member tokens) persist in localStorage so a
 * dropped socket or app restart can rejoin/host_attach; leave() clears.
 * The invite link carries the AES-256 transfer key in its #fragment
 * (never sent to a server); relay fallback is refused without it.
 * TURN credentials are injected via SEB_WATCH_PARTY_CONFIG.iceServers,
 * never committed. Transfer needs the relay deployed with
 * ENABLE_TRANSFER=1 — /health features.transfer is checked first and
 * a sync-only relay is surfaced, not silently hung on.
 */
;(function (root, factory) {
  const api = factory()
  if (typeof module !== 'undefined' && module.exports) module.exports = api
  root.SeBWatchPartyGlue = api
  if (typeof document !== 'undefined' && root.SeBWatchParty &&
      document.getElementById('partyHost')) {
    root.SeBWatchPartyLive = api.init()
  }
})(typeof self !== 'undefined' ? self : this, function () {
  const CONFIG = {
    relayUrl: 'wss://seb-watch-party-relay.ksracave.workers.dev',
    inviteBase: 'https://seb-player-web.ksracave.workers.dev',
    iceServers: null // null = STUN default; inject TURN at runtime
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
    const $ = d.$ || ((id) => doc.getElementById(id))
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
    const senderSessions = new Map() // guestId -> sender session
    const offeredTo = new Set() // guestIds with a live transfer_offer
    let receiverSession = null
    let pendingOffer = null // {from, manifest} guest side
    let transferEnabled = null // /health features.transfer cache
    let downloadedStore = null // for keepFile=false cleanup on leave
    let downloadedItem = null // library item for the downloaded copy
    let pendingLocalItem = null // different-file pick awaiting offset continue
    let autoAcceptTriedFor = null
    let wasInRoom = false // joined/hosted at least once this session
    let connectionDown = false // socket dropped while in a room
    // Settings (mirrors Android name + desktop fields). Persisted in
    // localStorage (web + Electron renderer) and, on Electron, in
    // userData/watch-party/settings.json via party-ipc.
    const SETTINGS_KEY = 'seb-watch-party-settings'
    const KEPT_KEY = 'seb-watch-party-kept' // kept-download registry
    const settings = { name: '', relayUrl: '', defaultMode: 'same-file',
      controlPermission: 'shared', autoAccept: false, keepFile: true,
      chat: true, reactions: true }
    function cleanSettings (raw) {
      const r = raw || {}
      return { name: String(r.name || '').slice(0, 40),
        relayUrl: String(r.relayUrl || '').slice(0, 200),
        defaultMode: r.defaultMode === 'host-transfer'
          ? 'host-transfer' : 'same-file',
        controlPermission: r.controlPermission === 'host-only'
          ? 'host-only' : 'shared',
        autoAccept: !!r.autoAccept, keepFile: r.keepFile !== false,
        chat: r.chat !== false, reactions: r.reactions !== false }
    }
    function loadSettingsLocal () {
      try {
        return cleanSettings(JSON.parse(
          win.localStorage.getItem(SETTINGS_KEY) || 'null'))
      } catch (_) { return cleanSettings(null) }
    }
    function saveSettings () {
      try {
        win.localStorage.setItem(SETTINGS_KEY, JSON.stringify(settings))
      } catch (_) {}
      if (win.seb && win.seb.partySettingsSet) {
        win.seb.partySettingsSet({ ...settings }).catch(() => {})
      }
    }
    Object.assign(settings, loadSettingsLocal())
    function applySettings (next, opts) {
      const prevRelay = settings.relayUrl
      Object.assign(settings, cleanSettings(next))
      if (settings.relayUrl && /^wss?:\/\//.test(settings.relayUrl)) {
        cfg.relayUrl = settings.relayUrl.replace(/\/+$/, '')
        // inviteBase stays the web app: deriving it from the relay
        // produced invite links that land on relay 404 JSON.
        if (settings.relayUrl !== prevRelay) transferEnabled = null
      }
      panel.setSettings(settings)
      panel.setGuestChoice(settings.defaultMode)
      if (party && party.role === 'host') {
        party.setHostOnlyControl(settings.controlPermission === 'host-only')
      }
      if (!(opts && opts.skipSave)) saveSettings()
    }
    let controlWatcher = null
    let lastLocalState = null

    const panel = UI.createPanel(doc, {
      onHost: () => hostRoom().catch(showError),
      onJoin: (text) => joinRoom(text).catch(showError),
      onReady: (ready) => party && party.setReady(ready),
      onContinueOffset: (sec) => continueWithOffset(sec).catch(showError),
      onLock: (locked) => party && party.lockRoom(locked),
      // Host-only control toggle (default OFF = shared control).
      // UI toggle wiring is the panel/animation agent's; callback ready.
      onHostOnlyControl: (locked) =>
        party && party.setHostOnlyControl(locked),
      onChat: (text) => (settings.chat && party) ? party.chat(text) : false,
      onReact: (emoji) => settings.reactions && party && party.react(emoji),
      onGuestChoice: (choice) => {
        panel.setStatus(choice === 'host-transfer'
          ? 'Download from host: the file saves to this device, then plays locally.'
          : 'Same file: pick your copy — only playback syncs.')
      },
      onSettings: (next) => {
        applySettings(next)
        panel.setStatus(party
          ? 'Watch Party settings saved. Name/relay apply to the next room.'
          : 'Watch Party settings saved.')
      },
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
    applySettings(settings, { skipSave: true })
    // Invite-link landing: ?party=<code>#k=<key> on the web app root.
    // The panel normally lives inside the (hidden) player screen, so
    // mount it standalone on <body> until joined, prefilled with the
    // full invite (key included) — one tap on Join. No auto-join: the
    // guest chooses their profile/name first.
    let inviteLanding = null
    try {
      const href = win.location && win.location.href
      const inv = href && WP.parseInvite(href)
      // Only a real invite URL, not a bare code that happens to be the
      // whole href (impossible) — require the party=/party/ marker.
      if (inv && /(?:party|join)[\/=]/i.test(href)) inviteLanding = inv
      if (inviteLanding && doc.body) {
        if (panel.root.classList) panel.root.classList.add('wp-standalone')
        doc.body.appendChild(panel.root)
        panel.setInvite(href, inviteLanding.code)
        panel.show()
      }
    } catch (_) {}
    function dockPanel () {
      // Back into the player screen once in a room / playing.
      try {
        if (panel.root.classList) {
          panel.root.classList.remove('wp-standalone')
        }
        $('partyHost').appendChild(panel.root)
      } catch (_) {}
    }
    restoreKeptDownloads()
    if (win.seb && win.seb.partySettingsGet) {
      win.seb.partySettingsGet().then((stored) => {
        if (stored) applySettings(stored, { skipSave: true })
      }).catch(() => {})
    }
    const partyBtn = $('partybtn')
    if (partyBtn) partyBtn.onclick = () => panel.toggle()
    if (!configReady(cfg)) {
      panel.setStatus('Watch together needs the relay address configured first.')
    }

    function showError (e) {
      panel.setStatus('Watch together: ' + (e && e.message ? e.message : e))
    }
    function playerName () {
      return settings.name ||
        (appState.profile && appState.profile.name) || 'Shehab'
    }
    // localStorage-backed resume store for createParty (tokens rotate;
    // the party saves the newest on every joined/room_created).
    function resumeStorage (w) {
      const KEY = 'seb-watch-party-resume'
      let ls = null
      try { ls = w.localStorage } catch (_) {}
      if (!ls) return null
      return {
        load () {
          try { return JSON.parse(ls.getItem(KEY) || 'null') }
          catch (_) { return null }
        },
        save (obj) { try { ls.setItem(KEY, JSON.stringify(obj)) } catch (_) {} },
        clear () { try { ls.removeItem(KEY) } catch (_) {} }
      }
    }
    function ensureParty () {
      if (party) return party
      if (!configReady(cfg)) throw new Error('relay_not_configured')
      party = WP.createParty({
        relayUrl: cfg.relayUrl,
        storage: resumeStorage(win),
        player: WP.sebPlayerAdapter(win.seb, () => appState),
        name: playerName()
      })
      party.on('room', (r) => {
        wasInRoom = true
        panel.setCode(r.code)
        panel.setRole(true)
        dockPanel()
        inviteLink = WP.buildInviteLink(cfg.inviteBase, r.code, transferKey)
        panel.setStatus(r.rejoined
          ? 'Reconnected — room is back in sync.'
          : 'Room open. Send the invite link; guests without the film can download your copy, then everyone plays locally.')
        if (settings.controlPermission === 'host-only') {
          party.setHostOnlyControl(true)
        }
        maybeOfferToGuests(r.roster)
      })
      party.on('joined', (r) => {
        wasInRoom = true
        panel.setCode(r.code)
        panel.setRole(false)
        panel.setRoster(r.roster)
        dockPanel()
        // Shared control default: guests control playback too. Lock
        // only if the host turned host-only control on.
        applyControlLock()
        startControlWatcher()
        if (r.rejoined) {
          // Core already re-applied the room state (position/play) on
          // 'joined'; just say so — do not reset choice/verdict/ready.
          panel.setStatus('Reconnected — resynced to the room position.')
        } else {
          panel.setGuestChoice(settings.defaultMode)
          panel.setStatus('Joined. Pick your copy of the film, or download the host copy. ' +
            'Anyone can pause/play/seek for everyone.')
        }
      })
      // Disconnect: clear unsynced banner + pause locally so this
      // device does not drift ahead alone; core drops volatile sync
      // frames while down, and 'joined'/'room' on reconnect resyncs.
      party.on('transport', (s) => {
        if (s === 'closed' && wasInRoom && party && party.role) {
          if (connectionDown) return
          connectionDown = true
          panel.setConnection('reconnecting')
          panel.setStatus('Connection lost — you are unsynced. Playback paused here; reconnecting…')
          panel.showToast('⚠ Watch Party disconnected — unsynced, reconnecting…')
          panel.addChat({ name: 'Watch Party', system: true,
            text: 'Connection lost — unsynced. Reconnecting…' })
          if (appState && !appState.paused && win.seb && win.seb.cmd) {
            win.seb.cmd('set_property', 'pause', true)
          }
          lastLocalState = snapshot() // watcher must not broadcast this
        } else if (s === 'open' && connectionDown) {
          connectionDown = false
          panel.setConnection('connected')
          panel.setStatus('Reconnected — resyncing to the room…')
        }
      })
      // Countdown wiring: relay schedules play ~1.5s out; core emits
      // 'scheduled' with the real delay, panel counts it down.
      party.on('scheduled', (ev) => {
        const sec = (ev.startsInMs || 0) / 1000
        if (sec >= 0.4 && sec <= 10) panel.startCountdown(sec)
      })
      party.on('control', (c) => {
        const who = (c.origin && c.origin.name) || 'Someone'
        const text = c.action === 'play' ? `${who} pressed play`
          : c.action === 'pause' ? `${who} paused`
          : c.action === 'skip'
            ? `${who} skipped ${c.deltaSec > 0 ? '+' : ''}${c.deltaSec}s`
            : c.action === 'seek' ? `${who} jumped to a new spot`
            : `${who} changed the speed`
        panel.setStatus(text) // toast/status line
        panel.addChat({ name: 'Watch Party', text, system: true })
      })
      party.on('policy', () => {
        panel.setHostOnlyControl(!!party.policy.hostOnlyControl)
        applyControlLock()
        panel.setStatus(party.policy.hostOnlyControl
          ? 'Host locked playback control (host only).'
          : 'Playback control is shared — anyone can pause/play/seek.')
      })
      party.on('roster', (roster) => {
        panel.setRoster(roster)
        maybeOfferToGuests(roster)
      })
      party.on('transfer_offer', (m) => {
        if (party.role !== 'guest') return
        pendingOffer = m
        panel.setTransfer(null, null, 'offered')
        panel.setStatus('Host file offered. Download it to this device, or pick your own copy.')
        if (settings.autoAccept && !receiverSession &&
            autoAcceptTriedFor !== m.manifest.merkleRoot) {
          autoAcceptTriedFor = m.manifest.merkleRoot
          panel.setGuestChoice('host-transfer')
          panel.setStatus('Auto-accept on: downloading the host file…')
          downloadFromHost().catch(showError)
        }
      })
      party.on('transfer_accept', (m) => {
        // Guest clicked Download and accepted with its resume bitmap:
        // only now start the sender + WebRTC initiator (guest is
        // already waiting on the other side).
        if (party.role === 'host') startSender(m.from).catch(showError)
      })
      party.on('transfer_progress', (m) => {
        if (party.role === 'host' && m.total) {
          panel.setStatus(`Guest download: ${Math.round(m.haveCount / m.total * 100)}%`)
        }
      })
      party.on('file_verdict', (v) => panel.setVerdict(v))
      party.on('chat', (m) => { if (settings.chat) panel.addChat(m) })
      party.on('reaction', (m) => {
        if (settings.reactions) panel.addReaction(m.emoji, m.from)
      })
      party.on('error', (code) => panel.setStatus(code === 'entry_timeout'
        ? 'Could not reach that room — check the code and try again.'
        : code === 'control_locked'
          ? 'Playback is host-only right now.'
          : code === 'transfer_disabled'
            ? 'File download is not enabled on this relay yet (sync/chat still work). Pick your own copy for now.'
            : code === 'quota_exceeded'
              ? 'Relay download quota for this room is used up. Try again on a direct connection, or share the file another way.'
              : 'Room error: ' + code))
      party.on('room_closed', () => {
        wasInRoom = false; connectionDown = false
        panel.setConnection(null)
        panel.setStatus('The room closed.')
        lockGuestControls(false)
        win.__sebPartyGuestLocked = false
      })
      stopLoops = party.startLoops()
      return party
    }
    function applyControlLock () {
      const locked = !!(party && party.role === 'guest' &&
        party.policy.hostOnlyControl)
      win.__sebPartyGuestLocked = locked
      lockGuestControls(locked)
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
      await ensureParty().createRoom(WP.identityFromManifest(manifest))
      startControlWatcher()
    }
    // /health features.transfer gate: a sync-only relay rejects every
    // transfer frame, so say so up front instead of hanging. Fail-open
    // if health is unreachable (local prototype relays vary).
    async function checkTransferEnabled () {
      if (transferEnabled !== null) return transferEnabled
      try {
        const base = cfg.relayUrl.replace(/^wss:/, 'https:')
          .replace(/^ws:/, 'http:')
        const res = await (win.fetch || fetch)(base + '/health')
        const data = await res.json()
        transferEnabled = !(data && data.features &&
          data.features.transfer === false)
      } catch (_) { transferEnabled = true }
      return transferEnabled
    }
    function cipherFor (rootHash) {
      if (!transferKey) return null
      return WP.createAesGcmCipher({ keyBytes: transferKey,
        context: (party.code || '') + '|' + rootHash })
    }
    // Host: offer the file to guests who do not have it yet. The guest
    // still chooses: nothing downloads until they click Download and
    // transfer_accept comes back.
    function maybeOfferToGuests (roster) {
      if (!party || party.role !== 'host' || !hostManifest) return
      for (const m of roster || []) {
        if (m.role !== 'guest' || !m.connected) continue
        if (m.fileVerdict === 'exact') continue
        if (offeredTo.has(m.id) || senderSessions.has(m.id)) continue
        if (m.transfer && m.transfer !== 'none') continue
        offeredTo.add(m.id)
        checkTransferEnabled().then((enabled) => {
          if (!enabled) {
            offeredTo.delete(m.id)
            panel.setStatus('Room open (sync/chat). File download is not enabled on this relay yet — guests need their own copy.')
            return
          }
          party.transferOffer(m.id, WP.coreManifestFromHeader(
            WP.manifestHeader(hostManifest)))
        }).catch(() => offeredTo.delete(m.id))
      }
    }
    async function startSender (guestId) {
      if (!hostManifest || !hostSource) throw new Error('host_file_not_ready')
      if (senderSessions.has(guestId)) return
      const guest = (party.roster || []).find((m) => m.id === guestId)
      const connected = await WP.connectTransferChannel({
        party, peerId: guestId, peerSlot: guest ? guest.slot : 0,
        manifest: hostManifest, initiator: true,
        iceServers: cfg.iceServers || undefined,
        // Relay fallback without the invite key would expose file
        // bytes to the relay. Never do that silently.
        allowRelayFallback: !!transferKey,
        timeoutMs: 20000
      })
      const session = WP.createTransferSender({
        channel: connected.channel, source: hostSource,
        manifest: hostManifest, cipher: cipherFor(hostManifest.chunkRoot),
        // Relay chunk bucket is 120 frames/s in core; pace under it.
        // Long ack timeout: guest pause is ack flow-control on relay.
        rateBytesPerSec: connected.mode === 'relay'
          ? Math.floor(5.5 * 1024 * 1024) : undefined,
        ackTimeoutMs: connected.mode === 'relay' ? 60000 : 30000,
        onEvent: (ev, data) => {
          if (ev === 'progress') panel.setTransfer(data, connected.mode)
          if (ev === 'complete') {
            panel.setTransfer(data.progress, connected.mode, 'complete')
            panel.setStatus('Guest download complete — same local file, ready to sync.')
            senderSessions.delete(guestId)
          }
          if (ev === 'error') {
            senderSessions.delete(guestId)
            offeredTo.delete(guestId) // allow a fresh offer/retry
            panel.setTransfer(null, connected.mode, 'error')
          }
        }
      })
      senderSessions.set(guestId, session)
      session.start()
    }
    // --- downloaded-file keep / library -----------------------------
    // keepFile ON: the verified copy is added to the library now and
    // registered (localStorage) so it is restored into the library on
    // the next launch — desktop by path, web by reopening its OPFS
    // file. keepFile OFF: no registry entry, leave() deletes the copy
    // and drops it from the library.
    function loadKept () {
      try {
        const v = JSON.parse(win.localStorage.getItem(KEPT_KEY) || '[]')
        return Array.isArray(v) ? v : []
      } catch (_) { return [] }
    }
    function saveKept (list) {
      try {
        win.localStorage.setItem(KEPT_KEY,
          JSON.stringify(list.slice(0, 20)))
      } catch (_) {}
    }
    function addToLibrary (item) {
      if (!item || !Array.isArray(appState.items)) return item
      const dup = appState.items.find((x) =>
        x.name === item.name && x.size === item.size)
      if (dup) return dup
      appState.items.unshift(item)
      try {
        if (typeof renderLibrary !== 'undefined') renderLibrary()
        if (typeof renderRecent !== 'undefined') renderRecent()
      } catch (_) {}
      return item
    }
    function removeFromLibrary (item) {
      if (!item || !Array.isArray(appState.items)) return
      appState.items = appState.items.filter((x) => x !== item &&
        !(x.name === item.name && x.size === item.size &&
          x.partyDownload))
      try {
        if (typeof renderLibrary !== 'undefined') renderLibrary()
        if (typeof renderRecent !== 'undefined') renderRecent()
      } catch (_) {}
    }
    function registerKept (entry) {
      const list = loadKept().filter((e) =>
        e.chunkRoot !== entry.chunkRoot)
      list.unshift(entry)
      saveKept(list)
    }
    function unregisterKept (chunkRoot) {
      saveKept(loadKept().filter((e) => e.chunkRoot !== chunkRoot))
    }
    async function restoreKeptDownloads () {
      // Best-effort, never blocks init. The app's own library load may
      // replace state.items after we run, so re-add once shortly after.
      const entries = loadKept()
      if (!entries.length) return
      const items = []
      for (const e of entries) {
        try {
          if (e.path) {
            items.push({ file: e.path, name: e.name, size: e.size,
              kind: 'video', mtime: e.keptAt || 0, partyDownload: true })
          } else if (e.opfsName && WP.openOpfsStore) {
            const store = await WP.openOpfsStore(e.opfsName)
            await store.open(e.size)
            const fin = await store.finalize()
            if (fin.file && fin.size === e.size) {
              items.push({ file: fin.file, name: e.name, size: e.size,
                kind: 'video', mtime: e.keptAt || 0,
                partyDownload: true })
            }
          }
        } catch (_) { /* copy gone: skip, registry pruned on next keep */ }
      }
      const addAll = () => items.forEach((it) => addToLibrary(it))
      addAll()
      if (win.setTimeout) win.setTimeout(addAll, 2500)
    }
    async function pickGuestStore (header) {
      const id = header.chunkRoot.slice(0, 32)
      if (win.seb && win.seb.partyStoreOpen) {
        return WP.electronStore(win.seb, id) // userData/watch-party/
      }
      const support = WP.detectStorageSupport(win)
      if (support.opfs) {
        const space = await WP.ensureStorageSpace(header.sizeBytes)
        if (!space.ok) throw new Error('not_enough_browser_storage')
        return WP.openOpfsStore(id + '.' + (header.container || 'mkv'))
      }
      if (support.fileSystemAccess) {
        return WP.pickSaveFileStore({
          suggestedName: 'film.' + (header.container || 'mkv'),
          metaKey: id })
      }
      panel.setStatus('This browser cannot store a download. Pick your own copy instead.')
      throw new Error('download_storage_unavailable')
    }
    async function downloadFromHost () {
      if (!party || party.role !== 'guest' || !party.hostFile) {
        throw new Error('join_a_room_first')
      }
      if (!await checkTransferEnabled()) {
        panel.setStatus('File download is not enabled on this relay yet (sync/chat still work). Pick your own copy for now.')
        throw new Error('transfer_disabled')
      }
      const host = party.roster.find((m) => m.role === 'host')
      if (!host) throw new Error('host_not_in_room')
      if (!pendingOffer) {
        panel.setStatus('Waiting for the host to offer the file… ask them to keep the room open.')
        throw new Error('no_transfer_offer_yet')
      }
      const header = WP.headerFromCoreManifest(pendingOffer.manifest, {
        durationSec: party.hostFile.durationSec, container: 'mkv' })
      const store = await pickGuestStore(header)
      // Accept with the resume bitmap from any earlier partial download
      // (empty bitmap first time). This is the guest's consent click;
      // the host starts its sender on transfer_accept.
      let bitmap = WP.createBitmap(header.chunkCount)
      try {
        const meta = await store.loadMeta()
        if (meta && meta.chunkRoot === header.chunkRoot && meta.bitmap) {
          bitmap = WP.decodeBitmap(header.chunkCount, meta.bitmap)
        }
      } catch (_) {}
      party.transferAccept(WP.bytesToBase64Url(bitmap.bytes))
      panel.setTransfer(null, null, 'downloading')
      panel.setStatus('Connecting to the host for the download…')
      let connected
      try {
        connected = await WP.connectTransferChannel({
          party, peerId: host.id, peerSlot: host.slot,
          offer: pendingOffer.manifest, header, initiator: false,
          iceServers: cfg.iceServers || undefined,
          allowRelayFallback: !!transferKey,
          timeoutMs: 20000
        })
      } catch (e) {
        panel.setTransfer(null, null, 'error')
        panel.setStatus(transferKey
          ? 'Could not connect to the host for the download. Try again, or pick your own copy.'
          : 'Direct download failed and relay fallback needs the invite link (with its key). Rejoin from the invite link, or pick your own copy.')
        throw e
      }
      panel.setStatus(connected.mode === 'webrtc'
        ? 'Downloading directly from the host…'
        : 'Direct connection failed — encrypted relay fallback (slower, quota’d).')
      receiverSession = WP.createTransferReceiver({
        channel: connected.channel, store,
        expectedHeader: party.hostFile,
        cipher: cipherFor(party.hostFile.chunkRoot),
        onEvent: (ev, data) => {
          if (ev === 'progress' || ev === 'manifest') {
            panel.setTransfer(data.progress || data, connected.mode,
              'downloading')
          }
          if (ev === 'resuming') {
            panel.setStatus(`Resuming download: ${data.haveChunks}/${data.totalChunks} chunks already verified.`)
          }
          if (ev === 'error') panel.setTransfer(null, connected.mode, 'error')
        }
      })
      receiverSession.start()
      let result
      try {
        result = await receiverSession.done
      } catch (e) {
        panel.setTransfer(null, connected.mode, 'error')
        panel.setStatus('Download stopped (' + (e.message || e) +
          '). Verified chunks are kept — Download again to resume.')
        throw e
      }
      const fin = await receiverSession.finalize()
      downloadedStore = store
      receiverSession = null
      // Display name is ours (host filename is never shared); the
      // store filename is a hash, unusable in the library.
      const displayName = 'Watch Party film.' +
        (header.container || 'mkv')
      const item = fin.path
        ? { file: fin.path, name: displayName,
            size: fin.size, kind: 'video', mtime: Date.now(),
            partyDownload: true, partyChunkRoot: header.chunkRoot }
        : { file: fin.file, name: displayName, size: fin.size,
            kind: 'video', mtime: Date.now(), partyDownload: true,
            partyChunkRoot: header.chunkRoot }
      downloadedItem = addToLibrary(item)
      if (settings.keepFile) {
        registerKept({ chunkRoot: header.chunkRoot, name: displayName,
          size: fin.size, container: header.container || 'mkv',
          keptAt: Date.now(),
          path: fin.path || null,
          opfsName: store.kind === 'opfs'
            ? header.chunkRoot.slice(0, 32) + '.' +
              (header.container || 'mkv') : null })
      }
      if (playItem) await playItem(downloadedItem) // auto-load local copy
      party.announceFile(WP.identityFromManifest(result.header))
      party.setReady(true)
      panel.setReady(true)
      panel.setVerdict('exact')
      panel.setTransfer(result.progress, connected.mode, 'complete')
      panel.setStatus(settings.keepFile
        ? 'Download verified and kept in your library. Same local file — ready when the host plays.'
        : 'Download verified. Same local file — ready when the host plays. (Keep-file is off: this copy is deleted when you leave.)')
    }
    async function transferAction (action) {
      if (action === 'download') return downloadFromHost()
      if (!receiverSession) return
      if (action === 'pause') {
        receiverSession.pause()
        panel.setTransfer(receiverSession.progress(), null, 'paused')
      }
      if (action === 'resume') {
        receiverSession.resume()
        panel.setTransfer(receiverSession.progress(), null, 'downloading')
      }
      if (action === 'cancel') {
        receiverSession.cancel()
        receiverSession = null
        panel.setTransfer(null, null, 'idle')
        panel.setStatus('Download cancelled. Verified chunks are kept for resume.')
      }
    }
    function startControlWatcher () {
      // SHARED control: watch local play/pause/seek/rate for ANY member
      // and broadcast it; the scheduled echo aligns everyone. Remote-
      // applied changes are suppressed by matching the authoritative
      // state (anti-echo), so applying a command never re-broadcasts it.
      lastLocalState = snapshot()
      if (controlWatcher) clearInterval(controlWatcher)
      controlWatcher = setInterval(() => {
        if (!party || !party.role || !party.canControl()) return
        if (connectionDown) { lastLocalState = snapshot(); return }
        const cur = snapshot()
        const prev = lastLocalState
        lastLocalState = cur
        if (!prev) return
        if (matchesRemote(cur)) return // echo of a remote command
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
    function matchesRemote (cur) {
      const st = party && party.state
      if (!st) return false
      if (cur.paused === !!st.playing) return false
      const want = WP.expectedPosition(st, party.serverNow())
      if (Math.abs(cur.position - want) > 2.5) return false
      // Drift nudge rates (0.95/1.05x) count as remote-applied.
      return Math.abs(cur.rate - (st.rate || 1)) <= 0.06 * (st.rate || 1)
    }
    function snapshot () {
      return { position: appState.pos / 1000, paused: !!appState.paused,
        rate: appState.speed || 1 }
    }
    async function joinRoom (text) {
      const invite = WP.parseInvite(text)
      if (!invite) throw new Error('bad_room_code')
      transferKey = invite.keyBytes // #k= fragment; null on bare code
      ensureParty().joinRoom(text)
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
      const item = path
        ? { file: path, name: file.name, size: file.size, kind: 'video' }
        : { file, name: file.name, size: file.size, kind: 'video' }
      if (verdict === 'exact' || verdict === 'same-duration-different-file') {
        pendingLocalItem = item
        if (playItem) await playItem(item)
        if (verdict === 'exact') {
          party.setReady(true)
          panel.setReady(true)
        } else {
          panel.setStatus('Same length, different file. Continue with an offset below to mark ready, or download the host copy.')
        }
      } else if (verdict === 'different') {
        // Not loaded yet: loading a wrong-length file unasked would
        // yank the player; the offset-continue button loads it.
        pendingLocalItem = item
        panel.setStatus('Different file. Download the host copy, or continue with this copy + an offset below.')
      }
    }
    // Different-file continue: existing core offset (setLocalOffsetSec
    // is applied in applyState seek/drift) + explicit ready. This is
    // the honest alternative to downloading the host copy.
    async function continueWithOffset (sec) {
      if (!party || party.role !== 'guest') {
        throw new Error('join_a_room_first')
      }
      party.setLocalOffsetSec(sec)
      if (pendingLocalItem && appState.current !== pendingLocalItem &&
          playItem) {
        await playItem(pendingLocalItem)
      }
      party.setReady(true)
      panel.setReady(true)
      panel.setStatus('Continuing with your copy at ' +
        (sec > 0 ? '+' : '') + sec +
        's offset — marked ready. Sync follows room position + offset; tell the host if scenes drift.')
    }
    function leave () {
      wasInRoom = false; connectionDown = false
      panel.setConnection(null)
      panel.setReady(false)
      pendingLocalItem = null
      if (!settings.keepFile && downloadedStore) {
        const store = downloadedStore; downloadedStore = null
        const remove = store.remove || store.clear
        if (remove) remove.call(store).catch(() => {})
        if (downloadedItem) {
          removeFromLibrary(downloadedItem)
          if (downloadedItem.partyChunkRoot) {
            unregisterKept(downloadedItem.partyChunkRoot)
          }
        }
        downloadedItem = null
      }
      if (stopLoops) stopLoops()
      if (controlWatcher) clearInterval(controlWatcher)
      for (const s of senderSessions.values()) s.cancel()
      senderSessions.clear()
      offeredTo.clear()
      if (receiverSession) receiverSession.cancel()
      receiverSession = null
      pendingOffer = null
      if (party) party.leave()
      party = null
      lockGuestControls(false)
      win.__sebPartyGuestLocked = false
      panel.setStatus(downloadedItem && settings.keepFile
        ? 'Left the room. The downloaded film stays in your library.'
        : 'Left the room. Your local file stays on this device.')
    }
    return { panel, leave, applySettings,
      get settings () { return { ...settings } },
      get party () { return party } }
  }

  return { CONFIG, configReady, init }
})

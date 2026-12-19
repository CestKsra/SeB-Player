'use strict'
/*
 * SeB Watch Party — renderer panel (desktop/watch-party-ui.js).
 * Pure DOM construction, textContent only (chat/names are never HTML).
 * Host-only file transfer: guest can download the host copy (progress
 * bar + pause/resume/cancel below), then plays the local file. Glue
 * creates the party/transfer sessions with watch-party.js and feeds
 * this panel
 * state; the panel only renders and calls handlers. Style hooks are
 * .wp-* classes in watch-party.css (SeB dark/gold, drawer over the
 * player, balanced portrait/landscape, prefers-reduced-motion).
 *
 * Motion (Syncplay-style lobby): panel entry slide+fade+scale spring,
 * loading shimmer/pulse while hashing/connecting, roster avatar
 * stagger, ready pop, file-match gate banner, reaction bar pinned
 * bottom (tap burst, floating popups rising from the bottom with the
 * sender's name, auto-fade, rate-limit cooldown visual), chat send
 * micro-animation, 3-2-1 countdown overlay component.
 *
 * Handlers: onHost(), onJoin(codeText), onReady(ready), onLock(locked),
 * onHostOnlyControl(locked) — shared-control toggle, default OFF
 * (anyone can pause/skip/seek and it syncs everyone; host may lock
 * playback to host-only), onChat(text), onReact(emoji),
 * onPickLocal(), onTransfer(action) where action is
 * 'download'|'pause'|'resume'|'cancel', onLeave(), onCopyInvite().
 * setTransfer(progress, mode, state) renders download progress;
 * state: 'idle'|'offered'|'downloading'|'paused'|'complete'|'error'.
 * Guest choice (all kept): 'same-file' = pick my copy + sync only;
 * 'host-transfer' = download host copy, then play the local file;
 * 'host-stream' = stream from the host, play after a small buffer
 * (MSE), download completes in the background. Mode picker labels
 * follow setLanguage('ar'|'en'); buffer indicator via
 * setStreamBuffer({bufferedAheadSec, percent, state}).
 * setGuestChoice(choice) / onGuestChoice(choice).
 * Settings menu (mirrors Android name + desktop fields):
 * onSettings(settings) / setSettings(settings) with
 * {name, relayUrl, defaultMode, controlPermission, autoAccept,
 *  keepFile, chat, reactions}. Glue persists (localStorage/Electron).
 *
 * Panel API (glue may use the extra hooks; all optional):
 *   show/hide/toggle, setStatus, setCode, setVerdict, setRoster,
 *   addChat, addReaction(emoji[, fromIdOrName] | {emoji, from, name}),
 *   setGuestControlsLocked,
 *   setLoading(active[, label[, progress01]]) — also auto-detected
 *     from setStatus text ("Identifying… 42%", "Connecting…") so the
 *     current glue gets the shimmer without changes,
 *   setInRoom(bool) — also inferred from setCode/setRoster/status,
 *   setHostOnlyControl(locked) / setRole(isHost) / showToast(text)
 *     — also synced from glue status lines (policy/control notices
 *     toast over the video while the panel is closed),
 *   setCountdown(n) / startCountdown(seconds) — glue forwards the
 *     core 'scheduled' event (relay play +1500ms) into startCountdown.
 *   setInvite(text, code) — prefill the join box (invite-link landing).
 *   setReady(bool) — reflect auto-ready (exact file / download / offset
 *     continue) on the ready button.
 *   setConnection('connected'|'reconnecting'|null) — unsynced banner
 *     over the video, visible even with the drawer closed.
 *   onContinueOffset(seconds) — different-file guest continues with a
 *     manual offset (core setLocalOffsetSec) instead of downloading.
 */
;(function (root, factory) {
  const api = factory()
  if (typeof module !== 'undefined' && module.exports) module.exports = api
  root.SeBWatchPartyUI = api
})(typeof self !== 'undefined' ? self : this, function () {
  function formatBytes (n) {
    if (!Number.isFinite(n) || n < 0) return '—'
    const u = ['B', 'KB', 'MB', 'GB', 'TB']
    let i = 0; let v = n
    while (v >= 1024 && i < u.length - 1) { v /= 1024; i++ }
    return `${v.toFixed(v < 10 && i > 0 ? 1 : 0)} ${u[i]}`
  }
  function formatEta (sec) {
    if (!Number.isFinite(sec) || sec == null) return ''
    if (sec < 60) return `${Math.ceil(sec)}s left`
    if (sec < 3600) return `${Math.ceil(sec / 60)} min left`
    return `${(sec / 3600).toFixed(1)} h left`
  }
  function verdictText (verdict) {
    switch (verdict) {
      case 'exact': return 'Same file — ready to watch together.'
      case 'same-duration-different-file':
        return 'Same length, different file (likely another encode). Continue below with an offset if scenes line up, or download the host copy.'
      case 'different':
        return 'Different file. Download the host copy, pick the matching file, or continue below with an offset if it is the same film.'
      case 'invalid': return 'That file could not be identified.'
      default: return 'Pick your copy of the film, or download the host copy.'
    }
  }
  function transferStatusText (p, mode) {
    if (!p) return ''
    const via = mode === 'relay' ? ' via relay fallback'
      : mode === 'webrtc' ? ' direct (peer-to-peer)' : ''
    return `${formatBytes(p.haveBytes)} / ${formatBytes(p.totalBytes)}` +
      ` · ${p.percent.toFixed(1)}%${via}` +
      (p.bytesPerSec ? ` · ${formatBytes(p.bytesPerSec)}/s` : '') +
      (p.etaSec ? ` · ${formatEta(p.etaSec)}` : '')
  }
  function rosterText (member) {
    const bits = [member.name || 'Guest']
    if (member.role === 'host') bits.push('host')
    if (member.fileVerdict === 'exact') bits.push('same file')
    else if (member.fileVerdict === 'different') bits.push('different file')
    else if (member.fileVerdict === 'same-duration-different-file') bits.push('check offset')
    if (member.transferTotal > 0 && member.transfer &&
        member.transfer !== 'none' && member.transfer !== 'complete') {
      bits.push('downloading ' + Math.round(
        (member.transferHave || 0) / member.transferTotal * 100) + '%')
    }
    if (member.connected === false) bits.push('disconnected — unsynced')
    bits.push(member.ready ? 'ready' : 'not ready')
    return bits.join(' · ')
  }
  // Reaction rate limit mirrors watch-party.js/relay: bucket 10, +2/s.
  const REACT_CAP = 10
  const REACT_REFILL_PER_SEC = 2
  const POPUP_MS = 2600
  const MAX_POPUPS = 12

  function createPanel (doc, handlers, reactions) {
    const h = handlers || {}
    const el = (tag, cls, text) => {
      const n = doc.createElement(tag)
      if (cls) n.className = cls
      if (text != null) n.textContent = text
      return n
    }
    const hasCls = (n, c) => (' ' + (n.className || '') + ' ').includes(' ' + c + ' ')
    const addCls = (n, c) => { if (!hasCls(n, c)) n.className = ((n.className || '') + ' ' + c).trim() }
    const delCls = (n, c) => {
      n.className = (' ' + (n.className || '') + ' ').split(' ' + c + ' ').join(' ').trim()
    }
    // Re-trigger a CSS animation class on an element that stays in DOM.
    const retrigger = (n, c, ms) => {
      delCls(n, c)
      if (n.offsetWidth != null) void n.offsetWidth // reflow restart
      addCls(n, c)
      setTimeout(() => delCls(n, c), ms)
    }
    const reducedMotion = () => {
      try {
        const w = doc.defaultView
        return !!(w && w.matchMedia &&
          w.matchMedia('(prefers-reduced-motion: reduce)').matches)
      } catch (_) { return false }
    }

    const root = el('div', 'wp-panel')
    root.hidden = true

    const head = el('div', 'wp-head')
    head.appendChild(el('div', 'wp-title', 'Watch together'))
    const settingsBtn = el('button', 'wp-ghost', 'Settings')
    const leaveBtn = el('button', 'wp-ghost', 'Leave')
    leaveBtn.onclick = () => h.onLeave && h.onLeave()
    head.appendChild(settingsBtn)
    head.appendChild(leaveBtn)
    root.appendChild(head)

    const status = el('div', 'wp-status', 'Host a room from this film, or join with a code.')
    root.appendChild(status)

    // Loading shimmer/pulse (hashing / connecting).
    const loading = el('div', 'wp-loading')
    loading.hidden = true
    const loadLabel = el('div', 'wp-loadlabel', '')
    const loadTrack = el('div', 'wp-loadtrack')
    const loadFill = el('div', 'wp-loadfill')
    loadTrack.appendChild(loadFill)
    loading.appendChild(loadLabel); loading.appendChild(loadTrack)
    root.appendChild(loading)

    // --- Watch Party settings (persisted by glue) -------------------
    const settingsBox = el('div', 'wp-settings')
    settingsBox.hidden = true
    settingsBtn.onclick = () => {
      settingsBox.hidden = !settingsBox.hidden
      retrigger(settingsBtn, 'wp-pop', 350)
    }
    const settings = { name: '', relayUrl: '', defaultMode: 'same-file',
      controlPermission: 'shared', autoAccept: false, keepFile: true,
      chat: true, reactions: true }
    const emitSettings = () => h.onSettings && h.onSettings({ ...settings })
    function settingRow (label, control) {
      const row = el('label', 'wp-setting')
      row.appendChild(el('span', 'wp-setting-label', label))
      row.appendChild(control)
      settingsBox.appendChild(row)
      return control
    }
    const nameInput = settingRow('Display name', el('input', 'wp-code'))
    nameInput.placeholder = 'Your name in the room'
    nameInput.maxLength = 40
    nameInput.onchange = () => {
      settings.name = nameInput.value.trim().slice(0, 40); emitSettings()
    }
    const relayInput = settingRow('Relay', el('input', 'wp-code'))
    relayInput.placeholder = 'wss://relay.example (blank = default)'
    relayInput.maxLength = 200
    relayInput.onchange = () => {
      settings.relayUrl = relayInput.value.trim(); emitSettings()
    }
    function segSetting (label, options, key) {
      const seg = el('div', 'wp-seg')
      const btns = options.map(([value, text]) => {
        const b = el('button', 'wp-segbtn', text)
        b.onclick = () => {
          settings[key] = value; renderSettings(); emitSettings()
          retrigger(b, 'wp-pop', 350)
        }
        seg.appendChild(b)
        return [value, b]
      })
      settingRow(label, seg)
      return btns
    }
    const modeBtns = segSetting('Default guest mode',
      [['same-file', 'Same file'], ['host-transfer', 'Host transfer'],
       ['host-stream', 'Host stream']],
      'defaultMode')
    const controlBtns = segSetting('Control permission',
      [['shared', 'Shared'], ['host-only', 'Host only']],
      'controlPermission')
    function toggleSetting (label, key) {
      const b = el('button', 'wp-ghost wp-toggle', '')
      b.onclick = () => {
        settings[key] = !settings[key]; renderSettings(); emitSettings()
        retrigger(b, 'wp-pop', 350)
      }
      settingRow(label, b)
      return [key, b]
    }
    const toggleBtns = [
      toggleSetting('Auto-accept host file', 'autoAccept'),
      toggleSetting('Keep downloaded file', 'keepFile'),
      toggleSetting('Chat', 'chat'),
      toggleSetting('Reactions', 'reactions')
    ]
    function renderSettings () {
      nameInput.value = settings.name || ''
      relayInput.value = settings.relayUrl || ''
      for (const [v, b] of modeBtns) {
        if (settings.defaultMode === v) addCls(b, 'wp-seg-on')
        else delCls(b, 'wp-seg-on')
      }
      for (const [v, b] of controlBtns) {
        if (settings.controlPermission === v) addCls(b, 'wp-seg-on')
        else delCls(b, 'wp-seg-on')
      }
      for (const [key, b] of toggleBtns) {
        b.textContent = settings[key] ? 'On' : 'Off'
        if (settings[key]) addCls(b, 'wp-ready-on')
        else delCls(b, 'wp-ready-on')
      }
    }
    renderSettings()
    root.appendChild(settingsBox)

    const joinRow = el('div', 'wp-row')
    const hostBtn = el('button', 'wp-primary', 'Host this film')
    hostBtn.onclick = () => h.onHost && h.onHost()
    const codeInput = el('input', 'wp-code')
    codeInput.placeholder = 'Room code or invite link'
    codeInput.maxLength = 300
    const joinBtn = el('button', 'wp-ghost', 'Join')
    joinBtn.onclick = () => h.onJoin && h.onJoin(codeInput.value)
    joinRow.appendChild(hostBtn); joinRow.appendChild(codeInput); joinRow.appendChild(joinBtn)
    root.appendChild(joinRow)

    const roomRow = el('div', 'wp-row wp-roomrow')
    const codeLabel = el('span', 'wp-codelabel', '')
    const copyBtn = el('button', 'wp-ghost', 'Copy invite')
    copyBtn.onclick = () => h.onCopyInvite && h.onCopyInvite()
    const lockBtn = el('button', 'wp-ghost', 'Lock room')
    let locked = false
    lockBtn.onclick = () => {
      locked = !locked
      lockBtn.textContent = locked ? 'Unlock room' : 'Lock room'
      retrigger(lockBtn, 'wp-pop', 350)
      h.onLock && h.onLock(locked)
    }
    const readyBtn = el('button', 'wp-ghost', 'I am ready')
    let ready = false
    readyBtn.onclick = () => {
      ready = !ready
      readyBtn.textContent = ready ? 'Ready ✓' : 'I am ready'
      if (ready) addCls(readyBtn, 'wp-ready-on'); else delCls(readyBtn, 'wp-ready-on')
      retrigger(readyBtn, 'wp-pop', 450)
      h.onReady && h.onReady(ready)
    }
    roomRow.appendChild(codeLabel); roomRow.appendChild(copyBtn)
    roomRow.appendChild(lockBtn); roomRow.appendChild(readyBtn)
    root.appendChild(roomRow)

    // Shared control toggle (default OFF = shared): anyone's
    // pause/skip/seek syncs everyone; host may lock to host-only.
    // Guests see the state but cannot change it (relay: host_only).
    const controlRow = el('div', 'wp-control')
    controlRow.appendChild(el('span', 'wp-control-label', 'Playback control'))
    const seg = el('div', 'wp-seg')
    const sharedBtn = el('button', 'wp-segbtn wp-seg-on', 'Shared')
    const hostOnlyBtn = el('button', 'wp-segbtn', 'Host only')
    seg.appendChild(sharedBtn); seg.appendChild(hostOnlyBtn)
    controlRow.appendChild(seg)
    root.appendChild(controlRow)
    const controlHint = el('div', 'wp-control-hint',
      'Anyone can pause, skip or seek — it syncs everyone.')
    root.appendChild(controlHint)
    let hostOnlyControl = false
    let isHostRole = null // null = unknown yet; glue may setRole()
    function renderControl () {
      if (hostOnlyControl) {
        delCls(sharedBtn, 'wp-seg-on'); addCls(hostOnlyBtn, 'wp-seg-on')
      } else {
        addCls(sharedBtn, 'wp-seg-on'); delCls(hostOnlyBtn, 'wp-seg-on')
      }
      const guest = isHostRole === false
      sharedBtn.disabled = guest
      hostOnlyBtn.disabled = guest
      controlHint.textContent = hostOnlyControl
        ? (guest
          ? 'Host-only control is on — the host drives playback.'
          : 'Only you can pause, skip or seek for everyone.')
        : 'Anyone can pause, skip or seek — it syncs everyone.'
    }
    function pickControl (locked, btn) {
      if (isHostRole === false) {
        retrigger(controlRow, 'wp-shake', 350)
        return
      }
      if (locked === hostOnlyControl) return
      hostOnlyControl = locked
      renderControl()
      retrigger(btn, 'wp-pop', 450)
      if (h.onHostOnlyControl) h.onHostOnlyControl(locked)
    }
    sharedBtn.onclick = () => pickControl(false, sharedBtn)
    hostOnlyBtn.onclick = () => pickControl(true, hostOnlyBtn)
    renderControl()

    // Ready-check banner. Advisory ONLY — nothing in the relay/core
    // blocks play until everyone is ready, so the text must not claim
    // it does; it reports the roster state honestly.
    const gate = el('div', 'wp-gate')
    gate.hidden = true
    root.appendChild(gate)
    const roster = el('div', 'wp-roster')
    root.appendChild(roster)
    const verdict = el('div', 'wp-verdict', verdictText(null))
    root.appendChild(verdict)

    // Guest choice: BOTH paths stay available, guest picks.
    const choiceBox = el('div', 'wp-choice')
    choiceBox.hidden = true // shown for guests (setRole(false))
    const choiceLabel = el('div', 'wp-control-label', 'How will you watch?')
    choiceBox.appendChild(choiceLabel)
    const choiceSeg = el('div', 'wp-seg wp-choice-seg')
    const sameFileBtn = el('button', 'wp-segbtn', 'I have the film')
    const hostTransferBtn = el('button', 'wp-segbtn', 'Download from host')
    const hostStreamBtn = el('button', 'wp-segbtn', 'Stream from host')
    choiceSeg.appendChild(sameFileBtn)
    choiceSeg.appendChild(hostTransferBtn)
    choiceSeg.appendChild(hostStreamBtn)
    choiceBox.appendChild(choiceSeg)
    const choiceHint = el('div', 'wp-control-hint', '')
    choiceBox.appendChild(choiceHint)
    root.appendChild(choiceBox)
    let guestChoice = 'same-file'
    let lang = 'en'
    const MODE_TEXT = {
      en: { label: 'How will you watch?', same: 'I have the film',
        transfer: 'Download from host', stream: 'Stream from host',
        pick: 'Pick my copy', download: 'Download host copy',
        streamBtn: 'Stream from host',
        hintSame: 'Pick your copy — only play/pause/seek sync, no file download.',
        hintTransfer: 'The host file downloads to this device, then plays locally in sync.',
        hintStream: 'Starts playing after a small buffer while the rest downloads in the background. No screen share.' },
      ar: { label: 'هتتفرج إزاي؟', same: 'معايا الفيلم',
        transfer: 'نزّل من الهوست', stream: 'شغّل من الهوست',
        pick: 'اختار نسختي', download: 'نزّل نسخة الهوست',
        streamBtn: 'شغّل بث من الهوست',
        hintSame: 'اختار نسختك — بس التشغيل والإيقاف والتقديم بيتزامنوا، من غير تنزيل.',
        hintTransfer: 'ملف الهوست بيتنزّل على الجهاز ده، وبعدين بيشتغل محلياً بالتزامن.',
        hintStream: 'بيبدأ التشغيل بعد بافر صغير وباقي الملف بيتنزّل في الخلفية. من غير مشاركة شاشة.' }
    }
    function renderGuestChoice () {
      const t = MODE_TEXT[lang] || MODE_TEXT.en
      choiceLabel.textContent = t.label
      sameFileBtn.textContent = t.same
      hostTransferBtn.textContent = t.transfer
      hostStreamBtn.textContent = t.stream
      pickBtn.textContent = t.pick
      downloadBtn.textContent = t.download
      streamBtn.textContent = t.streamBtn
      const btns = { 'same-file': sameFileBtn,
        'host-transfer': hostTransferBtn, 'host-stream': hostStreamBtn }
      for (const [mode, b] of Object.entries(btns)) {
        if (guestChoice === mode) addCls(b, 'wp-seg-on')
        else delCls(b, 'wp-seg-on')
      }
      choiceHint.textContent = guestChoice === 'host-transfer'
        ? t.hintTransfer
        : guestChoice === 'host-stream' ? t.hintStream : t.hintSame
      pickBtn.hidden = guestChoice !== 'same-file'
      downloadBtn.hidden = guestChoice !== 'host-transfer'
      streamBtn.hidden = guestChoice !== 'host-stream'
    }
    function pickGuestChoice (choice, btn) {
      guestChoice = ['host-transfer', 'host-stream'].includes(choice)
        ? choice : 'same-file'
      renderGuestChoice()
      if (btn) retrigger(btn, 'wp-pop', 350)
      if (h.onGuestChoice) h.onGuestChoice(guestChoice)
    }
    sameFileBtn.onclick = () => pickGuestChoice('same-file', sameFileBtn)
    hostTransferBtn.onclick = () =>
      pickGuestChoice('host-transfer', hostTransferBtn)
    hostStreamBtn.onclick = () =>
      pickGuestChoice('host-stream', hostStreamBtn)

    const pickRow = el('div', 'wp-row')
    const pickBtn = el('button', 'wp-ghost', 'Pick my copy')
    pickBtn.onclick = () => h.onPickLocal && h.onPickLocal()
    const downloadBtn = el('button', 'wp-primary', 'Download host copy')
    downloadBtn.onclick = () => {
      retrigger(downloadBtn, 'wp-pop', 450)
      h.onTransfer && h.onTransfer('download')
    }
    const streamBtn = el('button', 'wp-primary', 'Stream from host')
    streamBtn.onclick = () => {
      retrigger(streamBtn, 'wp-pop', 450)
      h.onTransfer && h.onTransfer('stream')
    }
    pickRow.appendChild(pickBtn)
    pickRow.appendChild(downloadBtn)
    pickRow.appendChild(streamBtn)
    root.appendChild(pickRow)

    // Different-file continue path: shown by setVerdict for
    // same-duration-different-file / different. Offset = seconds to ADD
    // to the room position for this copy (intro/logo length difference);
    // glue wires it to core setLocalOffsetSec + ready. Honest label:
    // sync then follows position+offset, drift is still possible.
    const offsetBox = el('div', 'wp-offset')
    offsetBox.hidden = true
    offsetBox.appendChild(el('div', 'wp-control-label',
      'Continue with this copy anyway'))
    const offsetRow = el('div', 'wp-row')
    const offsetInput = el('input', 'wp-code wp-offset-input')
    offsetInput.type = 'number'
    offsetInput.step = '0.5'
    offsetInput.value = '0'
    offsetInput.title = 'Offset in seconds added to the room position'
    const offsetBtn = el('button', 'wp-primary', 'Continue + mark ready')
    offsetBtn.onclick = () => {
      const sec = Number(offsetInput.value)
      if (!Number.isFinite(sec) || Math.abs(sec) > 3600) {
        retrigger(offsetInput, 'wp-shake', 350); return
      }
      retrigger(offsetBtn, 'wp-pop', 450)
      h.onContinueOffset && h.onContinueOffset(sec)
    }
    offsetRow.appendChild(offsetInput)
    offsetRow.appendChild(el('span', 'wp-control-hint', 's offset'))
    offsetRow.appendChild(offsetBtn)
    offsetBox.appendChild(offsetRow)
    offsetBox.appendChild(el('div', 'wp-control-hint',
      'Use +/− seconds if your copy starts earlier/later (logos, intros). Playback syncs to room position + offset; a different encode can still drift.'))
    root.appendChild(offsetBox)

    // Host-file download progress (guest) / upload progress (host).
    const transferBox = el('div', 'wp-transfer')
    transferBox.hidden = true
    const barOuter = el('div', 'wp-bar')
    const barFill = el('i', 'wp-barfill')
    barOuter.appendChild(barFill)
    const transferText = el('div', 'wp-transfertext', '')
    const transferRow = el('div', 'wp-row')
    const pauseBtn = el('button', 'wp-ghost', 'Pause')
    pauseBtn.onclick = () => h.onTransfer && h.onTransfer('pause')
    const resumeBtn = el('button', 'wp-ghost', 'Resume')
    resumeBtn.onclick = () => h.onTransfer && h.onTransfer('resume')
    const cancelBtn = el('button', 'wp-ghost', 'Cancel')
    cancelBtn.onclick = () => h.onTransfer && h.onTransfer('cancel')
    transferRow.appendChild(pauseBtn)
    transferRow.appendChild(resumeBtn)
    transferRow.appendChild(cancelBtn)
    const bufferRow = el('div', 'wp-buffer')
    bufferRow.hidden = true
    const bufferLabel = el('span', 'wp-buffer-label', '')
    const bufferTrack = el('div', 'wp-buffertrack')
    const bufferFill = el('i', 'wp-bufferfill')
    bufferTrack.appendChild(bufferFill)
    bufferRow.appendChild(bufferLabel)
    bufferRow.appendChild(bufferTrack)
    transferBox.appendChild(barOuter)
    transferBox.appendChild(transferText)
    transferBox.appendChild(bufferRow)
    transferBox.appendChild(transferRow)
    root.appendChild(transferBox)
    let transferState = 'idle'
    function renderTransferButtons () {
      const active = transferState === 'downloading' ||
        transferState === 'paused' || transferState === 'streaming' ||
        transferState === 'buffering'
      downloadBtn.disabled = active || transferState === 'complete'
      streamBtn.disabled = active
      pauseBtn.disabled = transferState !== 'downloading'
      resumeBtn.disabled = transferState !== 'paused'
      cancelBtn.disabled = !active
    }
    renderTransferButtons()
    renderGuestChoice()

    const chatLog = el('div', 'wp-chatlog')
    root.appendChild(chatLog)
    const chatRow = el('div', 'wp-row wp-chatrow')
    const chatInput = el('input', 'wp-chatinput')
    chatInput.placeholder = 'Message…'
    chatInput.maxLength = 500
    const sendBtn = el('button', 'wp-ghost wp-send', 'Send')
    const sendChat = () => {
      const text = chatInput.value.trim()
      if (!text) { retrigger(chatInput, 'wp-shake', 350); return }
      if (h.onChat && h.onChat(text) !== false) {
        chatInput.value = ''
        retrigger(sendBtn, 'wp-send-fly', 500)
        retrigger(chatInput, 'wp-sent', 500)
      } else {
        retrigger(sendBtn, 'wp-shake', 350)
      }
    }
    sendBtn.onclick = sendChat
    chatInput.onkeydown = (e) => { if (e.key === 'Enter') sendChat() }
    chatRow.appendChild(chatInput); chatRow.appendChild(sendBtn)
    root.appendChild(chatRow)

    // --- Reaction bar pinned bottom + floating popups -----------------
    // Lives outside the panel so it stays reachable over the video
    // while the drawer is closed; mounted next to the panel on show.
    const bottomBar = el('div', 'wp-bottombar')
    bottomBar.hidden = true
    const reactRow = el('div', 'wp-reactions')
    const cooldown = el('div', 'wp-cooldown')
    const cooldownFill = el('div', 'wp-cooldownfill')
    cooldown.appendChild(cooldownFill)
    bottomBar.appendChild(reactRow)
    bottomBar.appendChild(cooldown)

    const floatLayer = el('div', 'wp-floatlayer')
    const toast = el('div', 'wp-toast')
    toast.hidden = true
    let toastTimer = null
    function showToast (text) {
      mountOverlays()
      toast.textContent = text
      toast.hidden = false
      retrigger(toast, 'wp-toast-in', 450)
      if (toastTimer) clearTimeout(toastTimer)
      toastTimer = setTimeout(() => { toast.hidden = true }, 2600)
    }
    // Unsynced/reconnecting banner: over the video, drawer or not.
    const banner = el('div', 'wp-banner')
    banner.hidden = true
    banner.setAttribute && banner.setAttribute('role', 'status')
    banner.setAttribute && banner.setAttribute('aria-live', 'polite')
    const countdown = el('div', 'wp-countdown')
    countdown.hidden = true
    const countdownNum = el('div', 'wp-countdown-num', '')
    const countdownLabel = el('div', 'wp-countdown-label', 'Starting together')
    countdown.appendChild(countdownNum)
    countdown.appendChild(countdownLabel)

    let mounted = false
    function mountOverlays () {
      if (mounted) return
      const host = root.parentNode || doc.body
      if (!host || !host.appendChild) return
      host.appendChild(floatLayer)
      host.appendChild(banner)
      host.appendChild(toast)
      host.appendChild(bottomBar)
      host.appendChild(countdown)
      mounted = true
    }

    let inRoom = false
    let panelOpen = false
    let reactionsEnabled = true
    function refreshBar () {
      mountOverlays()
      bottomBar.hidden = !reactionsEnabled || !(panelOpen || inRoom)
    }

    // Token bucket visual mirror (10 cap, +2/s — same as protocol).
    let tokens = REACT_CAP
    let lastRefill = Date.now()
    function refill () {
      const now = Date.now()
      tokens = Math.min(REACT_CAP,
        tokens + (now - lastRefill) / 1000 * REACT_REFILL_PER_SEC)
      lastRefill = now
      const frac = tokens / REACT_CAP
      if (cooldownFill.style) cooldownFill.style.width = (frac * 100).toFixed(1) + '%'
      if (tokens < REACT_CAP - 0.01) addCls(bottomBar, 'wp-cooling')
      else delCls(bottomBar, 'wp-cooling')
      if (tokens < 1) addCls(bottomBar, 'wp-limited')
      else delCls(bottomBar, 'wp-limited')
      return tokens
    }
    let refillTimer = null
    function kickRefill () {
      refill()
      if (refillTimer || tokens >= REACT_CAP) return
      refillTimer = setInterval(() => {
        if (refill() >= REACT_CAP) { clearInterval(refillTimer); refillTimer = null }
      }, 120)
    }

    let popupSeq = 0
    function spawnPopup (emoji, name) {
      mountOverlays()
      while (floatLayer.children && floatLayer.children.length >= MAX_POPUPS) {
        floatLayer.removeChild(floatLayer.children[0])
      }
      const pop = el('div', 'wp-popup')
      pop.appendChild(el('span', 'wp-popup-emoji', emoji))
      if (name) pop.appendChild(el('span', 'wp-popup-name', name))
      // Deterministic sideways drift so bursts fan out, not stack.
      const drift = ((popupSeq++ * 37) % 5 - 2) * 26
      if (pop.style) pop.style.setProperty('--wp-drift', drift + 'px')
      floatLayer.appendChild(pop)
      setTimeout(() => {
        if (pop.parentNode) pop.parentNode.removeChild(pop)
      }, reducedMotion() ? 1400 : POPUP_MS)
    }

    for (const emoji of reactions || []) {
      const b = el('button', 'wp-react', emoji)
      b.onclick = () => {
        if (!inRoom) {
          retrigger(bottomBar, 'wp-shake', 350)
          status.textContent = 'Join or host a room first — then reactions fly.'
          return
        }
        if (refill() < 1) {
          retrigger(bottomBar, 'wp-shake', 350)
          kickRefill()
          return
        }
        tokens -= 1
        kickRefill()
        retrigger(b, 'wp-burst', 550)
        spawnPopup(emoji, 'You')
        const sent = h.onReact && h.onReact(emoji)
        if (sent === false) retrigger(bottomBar, 'wp-shake', 350)
      }
      reactRow.appendChild(b)
    }

    // Roster memory: stagger only newcomers, pop only fresh ready.
    const prevMembers = new Map()
    const nameById = new Map()
    function renderGate (members) {
      if (!members.length) { gate.hidden = true; return }
      const allExact = members.every((m) => m.fileVerdict === 'exact')
      const anyWrong = members.some((m) =>
        m.fileVerdict === 'different' || m.fileVerdict === 'invalid')
      const anyOffset = members.some((m) =>
        m.fileVerdict === 'same-duration-different-file')
      const anyDown = members.some((m) => m.connected === false)
      const allReady = members.every((m) => m.ready)
      gate.hidden = false
      delCls(gate, 'wp-gate-ok'); delCls(gate, 'wp-gate-warn')
      if (anyDown) {
        gate.textContent = 'Someone is disconnected and unsynced — they rejoin and resync automatically when their connection returns.'
        addCls(gate, 'wp-gate-warn')
      } else if (allExact && allReady) {
        gate.textContent = 'Ready check ✓ everyone has the same file and is ready. Press play — a short countdown syncs the start.'
        addCls(gate, 'wp-gate-ok')
        retrigger(gate, 'wp-pop', 500)
      } else if (anyWrong && !allReady) {
        gate.textContent = 'Someone has a different file and is not ready — they can download the host copy, or continue with an offset. Play is not blocked, but they may be out of sync.'
        addCls(gate, 'wp-gate-warn')
      } else if (allReady && anyOffset) {
        gate.textContent = 'Everyone is ready; at least one copy differs and is continuing with an offset — watch for drift.'
        addCls(gate, 'wp-gate-ok')
      } else if (allExact) {
        gate.textContent = 'Same file everywhere — ready check: waiting for everyone to mark ready (play is not blocked).'
        addCls(gate, 'wp-gate-ok')
      } else {
        gate.textContent = 'Ready check: waiting for everyone to pick/download their copy and mark ready (play is not blocked).'
      }
    }

    let closeTimer = null
    let countdownTimer = null
    let countdownHideTimer = null

    const panel = {
      root,
      show () {
        if (closeTimer) { clearTimeout(closeTimer); closeTimer = null }
        panelOpen = true
        root.hidden = false
        delCls(root, 'wp-closing')
        retrigger(root, 'wp-enter', 600)
        refreshBar()
      },
      hide () {
        panelOpen = false
        refreshBar()
        if (root.hidden) return
        if (reducedMotion()) { root.hidden = true; return }
        addCls(root, 'wp-closing')
        if (closeTimer) clearTimeout(closeTimer)
        closeTimer = setTimeout(() => {
          root.hidden = true
          delCls(root, 'wp-closing')
          closeTimer = null
        }, 190)
      },
      toggle () {
        if (panelOpen) { panel.hide(); return false }
        panel.show(); return true
      },
      setInRoom (v) { inRoom = !!v; refreshBar() },
      setLoading (active, label, progress) {
        loading.hidden = !active
        if (!active) return
        if (label != null) loadLabel.textContent = label
        const determinate = Number.isFinite(progress)
        if (determinate) addCls(loading, 'wp-load-det')
        else delCls(loading, 'wp-load-det')
        if (loadFill.style) {
          loadFill.style.width = determinate
            ? Math.max(0, Math.min(1, progress)) * 100 + '%' : ''
        }
      },
      setStatus (text) {
        status.textContent = text
        const t = String(text || '')
        // Auto loading shimmer for the current glue's status lines.
        const pct = t.match(/(\d{1,3})\s*%/)
        if (/identifying|hashing|checking your file/i.test(t)) {
          panel.setLoading(true, t, pct ? Number(pct[1]) / 100 : null)
        } else if (/connecting|joining|creating room|reconnecting/i.test(t)) {
          panel.setLoading(true, t, null)
        } else {
          panel.setLoading(false)
        }
        if (/left the room|room closed/i.test(t)) panel.setInRoom(false)
        // Shared-control state + role, synced from glue status lines
        // (setHostOnlyControl/setRole below are the explicit hooks).
        if (/^room open\./i.test(t) && isHostRole === null) {
          isHostRole = true; renderControl(); choiceBox.hidden = true
        }
        if (/^joined\./i.test(t) && isHostRole === null) {
          isHostRole = false; renderControl(); choiceBox.hidden = false
        }
        if (/host locked playback control/i.test(t)) {
          hostOnlyControl = true; renderControl()
        } else if (/playback control is shared/i.test(t)) {
          hostOnlyControl = false; renderControl()
        }
        // Remote-control notices toast over the video when the
        // drawer is closed (status line covers it while open).
        if (!panelOpen && /(pressed play|\bpaused\b|skipped|jumped to a new spot|changed the speed|host locked playback|playback control is shared)/i.test(t)) {
          showToast(t)
        }
      },
      setHostOnlyControl (locked) {
        hostOnlyControl = !!locked
        renderControl()
      },
      setRole (host) {
        isHostRole = !!host; renderControl()
        choiceBox.hidden = !!host // guest-only choice; host has the file
      },
      setGuestChoice (choice) {
        guestChoice = ['host-transfer', 'host-stream'].includes(choice)
          ? choice : 'same-file'
        renderGuestChoice()
      },
      setLanguage (next) {
        lang = next === 'ar' ? 'ar' : 'en'
        renderGuestChoice()
      },
      // Host-stream buffer indicator: seconds buffered ahead of the
      // playhead + overall download percent. state: 'buffering' |
      // 'streaming' | 'fallback' | null (hide).
      setStreamBuffer (info) {
        if (!info) { bufferRow.hidden = true; return }
        transferBox.hidden = false
        bufferRow.hidden = false
        const ahead = Math.max(0, Number(info.bufferedAheadSec) || 0)
        const pct = Math.min(100, Math.max(0, Number(info.percent) || 0))
        const ar = lang === 'ar'
        bufferLabel.textContent = info.state === 'fallback'
          ? (ar ? 'البث مش مدعوم هنا — بيتنزّل الأول وبعدين يشتغل'
                : 'Streaming unsupported here — downloading first, then playing')
          : info.state === 'buffering' || ahead < 1
            ? (ar ? `بيحمّل بافر… ${pct.toFixed(0)}٪ من الملف`
                  : `Buffering… ${pct.toFixed(0)}% of the file`)
            : (ar ? `بافر ${ahead.toFixed(0)} ثانية قدام · ${pct.toFixed(0)}٪ من الملف`
                  : `Buffer ${ahead.toFixed(0)}s ahead · ${pct.toFixed(0)}% of the file`)
        // Fill = buffer health against a 30s target, not file percent.
        if (bufferFill.style) {
          bufferFill.style.width =
            Math.min(100, ahead / 30 * 100).toFixed(1) + '%'
        }
        if (info.state === 'buffering') addCls(bufferRow, 'wp-buffering')
        else delCls(bufferRow, 'wp-buffering')
      },
      getGuestChoice () { return guestChoice },
      setSettings (next) {
        Object.assign(settings, next || {})
        renderSettings()
        panel.setChatEnabled(settings.chat !== false)
        panel.setReactionsEnabled(settings.reactions !== false)
      },
      getSettings () { return { ...settings } },
      setChatEnabled (enabled) {
        chatLog.hidden = !enabled
        chatRow.hidden = !enabled
      },
      setReactionsEnabled (enabled) {
        reactionsEnabled = !!enabled
        refreshBar()
      },
      showToast,
      setInvite (text, code) {
        if (text) codeInput.value = text
        if (code) {
          status.textContent = 'Invite received for room ' + code +
            ' — tap Join, then pick your copy or download the host copy.'
        }
      },
      setReady (v) {
        ready = !!v
        readyBtn.textContent = ready ? 'Ready ✓' : 'I am ready'
        if (ready) addCls(readyBtn, 'wp-ready-on')
        else delCls(readyBtn, 'wp-ready-on')
      },
      setConnection (state) {
        mountOverlays()
        if (state === 'reconnecting') {
          banner.textContent = '⚠ Connection lost — you are unsynced. ' +
            'Playback is paused here; reconnecting automatically…'
          banner.hidden = false
          retrigger(banner, 'wp-toast-in', 450)
        } else if (state === 'connected') {
          banner.hidden = true
        } else {
          banner.hidden = true
        }
      },
      setCode (code) {
        codeLabel.textContent = code ? 'Room ' + code : ''
        if (code) panel.setInRoom(true)
      },
      setVerdict (v) {
        verdict.textContent = verdictText(v)
        retrigger(verdict, 'wp-pop', 450)
        // Different file: nudge toward host-transfer, never force it —
        // same-file choice stays available.
        if (v === 'different') retrigger(hostTransferBtn, 'wp-pop', 600)
        if (v === 'exact') panel.setGuestChoice('same-file')
        offsetBox.hidden = !(v === 'same-duration-different-file' ||
          v === 'different')
      },
      setRoster (members) {
        const list = members || []
        if (list.length) panel.setInRoom(true)
        roster.textContent = ''
        const seen = new Set()
        list.forEach((m, i) => {
          const key = m.id || m.name || String(i)
          seen.add(key)
          if (m.id && m.name) nameById.set(m.id, m.name)
          const prev = prevMembers.get(key)
          const row = el('div', 'wp-member')
          const initial = (m.name || 'G').trim().charAt(0).toUpperCase() || 'G'
          row.appendChild(el('span', 'wp-avatar', initial))
          row.appendChild(el('span', 'wp-member-text', rosterText(m)))
          if (m.ready) addCls(row, 'wp-member-ready')
          if (!prev) {
            addCls(row, 'wp-member-in')
            if (row.style) {
              row.style.animationDelay =
                Math.min(i, 7) * 45 + 'ms'
            }
          } else if (m.ready && !prev.ready) {
            addCls(row, 'wp-ready-pop')
          }
          prevMembers.set(key, { ready: !!m.ready })
          roster.appendChild(row)
        })
        for (const key of [...prevMembers.keys()]) {
          if (!seen.has(key)) prevMembers.delete(key)
        }
        renderGate(list)
      },
      addChat (msg) {
        if (msg.system) {
          // Control/policy notices: centred system pill, no name.
          const sys = el('div', 'wp-chatline wp-chatline-system wp-chatline-in',
            msg.text || '')
          chatLog.appendChild(sys)
          while (chatLog.children && chatLog.children.length > 100) {
            chatLog.removeChild(chatLog.children[0])
          }
          chatLog.scrollTop = chatLog.scrollHeight
          return
        }
        const line = el('div', 'wp-chatline wp-chatline-in')
        const who = el('span', 'wp-chatname', (msg.name || 'Guest') + ': ')
        const body = el('span', 'wp-chatbody', msg.text || '')
        line.appendChild(who); line.appendChild(body)
        chatLog.appendChild(line)
        while (chatLog.children && chatLog.children.length > 100) {
          chatLog.removeChild(chatLog.children[0])
        }
        chatLog.scrollTop = chatLog.scrollHeight
      },
      // addReaction(emoji) | (emoji, fromId) | (emoji, name) |
      // ({emoji, from, name}) — glue currently passes only emoji;
      // passing m.from resolves the sender name from the roster.
      addReaction (emoji, from) {
        let name = null
        if (emoji && typeof emoji === 'object') {
          name = emoji.name || (emoji.from && nameById.get(emoji.from)) || null
          emoji = emoji.emoji
        } else if (from) {
          name = nameById.get(from) || from
        }
        if (!emoji) return
        spawnPopup(emoji, name)
      },
      // Countdown component: glue forwards core 'scheduled' startsInMs.
      setCountdown (n) {
        mountOverlays()
        if (countdownHideTimer) { clearTimeout(countdownHideTimer); countdownHideTimer = null }
        if (n == null || n < 0) { countdown.hidden = true; return }
        countdown.hidden = false
        countdownNum.textContent = n === 0 ? '▶' : String(n)
        countdownLabel.textContent = n === 0 ? 'Enjoy together' : 'Starting together'
        retrigger(countdownNum, 'wp-count-pop', 950)
        if (n === 0) {
          countdownHideTimer = setTimeout(() => { countdown.hidden = true }, 700)
        }
      },
      startCountdown (seconds) {
        // Fractional seconds allowed: ticks align to the real deadline
        // (relay play is ~1.5s out, so 2 -> 1 -> ▶ lands on the start,
        // not half a second after it).
        const total = Math.max(0, Number(seconds) || 3)
        let n = Math.ceil(total)
        panel.setCountdown(n)
        if (countdownTimer) clearTimeout(countdownTimer)
        const tick = () => {
          n -= 1
          panel.setCountdown(n)
          if (n > 0) countdownTimer = setTimeout(tick, 1000)
          else countdownTimer = null
        }
        if (n > 0) {
          countdownTimer = setTimeout(tick,
            Math.max(50, (total - Math.floor(total)) * 1000 || 1000))
        }
      },
      setTransfer (progress, mode, state) {
        if (state) transferState = state
        else if (progress) transferState = 'downloading'
        if (!progress && transferState === 'idle') {
          transferBox.hidden = true
          renderTransferButtons()
          return
        }
        transferBox.hidden = false
        if (progress) {
          const pct = Math.min(100, Math.max(0, progress.percent || 0))
          if (barFill.style) barFill.style.width = pct.toFixed(1) + '%'
          transferText.textContent = transferStatusText(progress, mode) +
            (transferState === 'paused' ? ' · paused' : '') +
            (transferState === 'streaming' ? ' · streaming' : '') +
            (transferState === 'complete' ? ' · verified ✓' : '')
          if (transferState === 'complete') retrigger(transferBox, 'wp-pop', 500)
        } else if (transferState === 'offered') {
          transferText.textContent =
            'Host file offered — stream it, or download it to this device to watch together.'
        } else if (transferState === 'buffering') {
          transferText.textContent = lang === 'ar'
            ? 'بيجهّز البث من الهوست…'
            : 'Preparing the stream from the host…'
        }
        renderTransferButtons()
      },
      setGuestControlsLocked (lockedControls) {
        // app.js disables play/pause/seek/speed for guests only when
        // the host locked control; shared (default) leaves them live.
        if (lockedControls) {
          isHostRole = false
          hostOnlyControl = true
          renderControl()
        }
        status.textContent = lockedControls
          ? 'The host controls playback. Chat and reactions are yours.'
          : status.textContent
      }
    }
    return panel
  }

  return { formatBytes, formatEta, verdictText, transferStatusText,
    rosterText, createPanel }
})

'use strict'
/*
 * SeB Watch Party — renderer panel (desktop/watch-party-ui.js).
 * Pure DOM construction, textContent only (chat/names are never HTML).
 * app.js owns wiring: it creates the party + transfer sessions with
 * watch-party.js and feeds this panel state; the panel only renders and
 * calls handlers. Style hooks are .wp-* classes; INTEGRATION.md carries
 * the CSS snippet in SeB's dark/gold language (drawer over the player,
 * no scrolling tabs, balanced at phone and desktop widths).
 *
 * Handlers: onHost(), onJoin(codeText), onReady(ready), onLock(locked),
 * onChat(text), onReact(emoji), onPickLocal(), onTransfer(action) where action is
 * 'download'|'pause'|'resume'|'cancel', onLeave(), onCopyInvite().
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
        return 'Same length, different file. Sync may drift; check the offset before starting.'
      case 'different':
        return 'Different file. Download the host copy or pick the matching file.'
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
    bits.push(member.ready ? 'ready' : 'not ready')
    return bits.join(' · ')
  }

  function createPanel (doc, handlers, reactions) {
    const h = handlers || {}
    const el = (tag, cls, text) => {
      const n = doc.createElement(tag)
      if (cls) n.className = cls
      if (text != null) n.textContent = text
      return n
    }
    const root = el('div', 'wp-panel')
    root.hidden = true

    const head = el('div', 'wp-head')
    head.appendChild(el('div', 'wp-title', 'Watch together'))
    const leaveBtn = el('button', 'wp-ghost', 'Leave')
    leaveBtn.onclick = () => h.onLeave && h.onLeave()
    head.appendChild(leaveBtn)
    root.appendChild(head)

    const status = el('div', 'wp-status', 'Host a room from this film, or join with a code.')
    root.appendChild(status)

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
    lockBtn.onclick = () => { locked = !locked; h.onLock && h.onLock(locked) }
    const readyBtn = el('button', 'wp-ghost', 'I am ready')
    let ready = false
    readyBtn.onclick = () => {
      ready = !ready
      readyBtn.textContent = ready ? 'Ready ✓' : 'I am ready'
      h.onReady && h.onReady(ready)
    }
    roomRow.appendChild(codeLabel); roomRow.appendChild(copyBtn)
    roomRow.appendChild(lockBtn); roomRow.appendChild(readyBtn)
    root.appendChild(roomRow)

    const roster = el('div', 'wp-roster')
    root.appendChild(roster)
    const verdict = el('div', 'wp-verdict', verdictText(null))
    root.appendChild(verdict)

    const transfer = el('div', 'wp-transfer')
    const barOuter = el('div', 'wp-bar')
    const barFill = el('i', 'wp-barfill')
    barOuter.appendChild(barFill)
    const transferText = el('div', 'wp-transfertext', '')
    const transferRow = el('div', 'wp-row')
    const pickBtn = el('button', 'wp-ghost', 'Pick my copy')
    pickBtn.onclick = () => h.onPickLocal && h.onPickLocal()
    const downloadBtn = el('button', 'wp-primary', 'Download host copy')
    downloadBtn.onclick = () => h.onTransfer && h.onTransfer('download')
    const pauseBtn = el('button', 'wp-ghost', 'Pause')
    pauseBtn.onclick = () => h.onTransfer && h.onTransfer('pause')
    const resumeBtn = el('button', 'wp-ghost', 'Resume')
    resumeBtn.onclick = () => h.onTransfer && h.onTransfer('resume')
    transferRow.appendChild(pickBtn)
    transferRow.appendChild(downloadBtn)
    transferRow.appendChild(pauseBtn)
    transferRow.appendChild(resumeBtn)
    transfer.appendChild(barOuter)
    transfer.appendChild(transferText)
    transfer.appendChild(transferRow)
    root.appendChild(transfer)

    const chatLog = el('div', 'wp-chatlog')
    root.appendChild(chatLog)
    const reactRow = el('div', 'wp-reactions')
    for (const emoji of reactions || []) {
      const b = el('button', 'wp-react', emoji)
      b.onclick = () => h.onReact && h.onReact(emoji)
      reactRow.appendChild(b)
    }
    root.appendChild(reactRow)
    const chatRow = el('div', 'wp-row')
    const chatInput = el('input', 'wp-chatinput')
    chatInput.placeholder = 'Message…'
    chatInput.maxLength = 500
    const sendBtn = el('button', 'wp-ghost', 'Send')
    const sendChat = () => {
      const text = chatInput.value.trim()
      if (text && h.onChat && h.onChat(text) !== false) chatInput.value = ''
    }
    sendBtn.onclick = sendChat
    chatInput.onkeydown = (e) => { if (e.key === 'Enter') sendChat() }
    chatRow.appendChild(chatInput); chatRow.appendChild(sendBtn)
    root.appendChild(chatRow)

    return {
      root,
      show () { root.hidden = false },
      hide () { root.hidden = true },
      toggle () { root.hidden = !root.hidden; return !root.hidden },
      setStatus (text) { status.textContent = text },
      setCode (code) {
        codeLabel.textContent = code ? 'Room ' + code : ''
      },
      setVerdict (v) { verdict.textContent = verdictText(v) },
      setRoster (members) {
        roster.textContent = ''
        for (const m of members || []) {
          roster.appendChild(el('div', 'wp-member', rosterText(m)))
        }
      },
      setTransfer (progress, mode) {
        if (!progress) {
          barFill.style.width = '0%'
          transferText.textContent = ''
          return
        }
        barFill.style.width = Math.min(100, progress.percent).toFixed(1) + '%'
        transferText.textContent = transferStatusText(progress, mode)
      },
      addChat (msg) {
        const line = el('div', 'wp-chatline')
        const who = el('span', 'wp-chatname', (msg.name || 'Guest') + ': ')
        const body = el('span', 'wp-chatbody', msg.text || '')
        line.appendChild(who); line.appendChild(body)
        chatLog.appendChild(line)
        while (chatLog.children && chatLog.children.length > 100) {
          chatLog.removeChild(chatLog.children[0])
        }
        chatLog.scrollTop = chatLog.scrollHeight
      },
      addReaction (emoji) {
        const line = el('div', 'wp-chatline wp-reactionline', emoji)
        chatLog.appendChild(line)
        chatLog.scrollTop = chatLog.scrollHeight
      },
      setGuestControlsLocked (lockedControls) {
        // app.js disables play/pause/seek/speed for guests; the panel
        // explains why instead of letting taps fail silently.
        status.textContent = lockedControls
          ? 'The host controls playback. Chat and reactions are yours.'
          : status.textContent
      }
    }
  }

  return { formatBytes, formatEta, verdictText, transferStatusText,
    rosterText, createPanel }
})

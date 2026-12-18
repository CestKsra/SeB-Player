'use strict'
const $ = (id) => document.getElementById(id)

const MODES = [
  { key: 'video', name: 'Video', meta: 'Films and clips', color: 'var(--video)', icon: '▶' },
  { key: 'music', name: 'Music', meta: 'Songs and albums', color: 'var(--audio)', icon: '♪' },
  { key: 'books', name: 'Books', meta: 'Library and reader', color: 'var(--books)', icon: '▤' },
  { key: 'documents', name: 'Documents', meta: 'PDF and office', color: 'var(--docs)', icon: '▦' }
]

const SPEEDS = [0.5, 0.75, 1, 1.25, 1.5, 2]

const state = {
  screen: 'home',
  items: [],
  root: '',
  resume: {},
  query: '',
  sort: 'mtime',
  kind: 'video',
  queue: [],
  index: -1,
  audio: false,
  web: false,
  current: null,
  pos: 0,
  duration: 0,
  paused: true,
  volume: 100,
  mute: false,
  speed: 1,
  tracks: [],
  sid: null,
  aid: null,
  loaded: false,
  dragging: false,
  closing: false,
  errorShown: false,
  demo: ''
}

function fmt (ms) {
  if (!ms || ms < 0) return '0:00'
  const s = Math.floor(ms / 1000)
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), ss = s % 60
  return h ? `${h}:${String(m).padStart(2, '0')}:${String(ss).padStart(2, '0')}`
    : `${m}:${String(ss).padStart(2, '0')}`
}
function bytes (n) {
  if (!n) return ''
  const u = ['B', 'KB', 'MB', 'GB']
  let i = 0, v = n
  while (v >= 1024 && i < u.length - 1) { v /= 1024; i++ }
  return `${v.toFixed(v < 10 && i > 0 ? 1 : 0)} ${u[i]}`
}

// ---------------- screens ----------------

function show (name) {
  state.screen = name
  for (const s of ['home', 'library', 'player', 'soon']) $(s).hidden = s !== name
  $('back').hidden = name === 'home'
  $('brand').hidden = name !== 'home'
  $('title').hidden = name === 'home'
  if (name !== 'player') closePlayer()
}

function renderHome () {
  const g = $('modes')
  g.innerHTML = ''
  for (const m of MODES) {
    const b = document.createElement('button')
    b.className = 'mode'
    b.innerHTML = `<div class="dot dot-${m.key}">${m.icon}</div>
      <div><div class="name">${m.name}</div><div class="meta">${m.meta}</div></div>`
    b.onclick = () => openMode(m)
    g.appendChild(b)
  }
}

function rowItem (it, onClick) {
  const d = document.createElement('div')
  d.className = 'row-item'
  const r = state.resume[resumeKey(it)]
  const pct = r && r.dur ? Math.min(100, (r.pos / r.dur) * 100) : 0
  d.innerHTML = `<div class="thumb">▶</div>
    <div class="rowbody"><div class="t"></div><div class="m"></div></div><div class="row-spacer"></div>`
  d.querySelector('.t').textContent = it.name
  const partial = r && r.pos > 5 && (!r.dur || r.pos < r.dur * 0.95)
  d.querySelector('.m').textContent = [bytes(it.size), partial ? 'resume at ' + fmt(r.pos * 1000) : '']
    .filter(Boolean).join(' · ')
  if (partial) {
    const bar = document.createElement('div')
    bar.className = 'rowbar'
    bar.innerHTML = '<i></i>'
    bar.querySelector('i').style.width = pct + '%'
    d.appendChild(bar)
  }
  d.onclick = onClick
  return d
}

function resumeKey (it) {
  if (!it) return ''
  if (it.url) return 'url:' + it.url
  if (state.web) return 'file:' + it.name + ':' + (it.size || 0)
  return it.file
}

function isAudio (it) {
  return it && (it.kind === 'audio' || /\.(mp3|m4a|aac|flac|wav|ogg|opus|wma|aiff)$/i.test(it.name || ''))
}

function libraryView () {
  const q = state.query.trim().toLowerCase()
  const items = state.items.filter((i) => (state.kind === 'audio' ? isAudio(i) : !isAudio(i)))
    .filter((i) => !q || i.name.toLowerCase().includes(q))
  const sort = state.sort
  items.sort((a, b) => {
    if (sort === 'name') return a.name.localeCompare(b.name)
    if (sort === 'size') return (b.size || 0) - (a.size || 0)
    return (b.mtime || 0) - (a.mtime || 0)
  })
  return items
}

function renderLibrary () {
  const items = libraryView()
  const l = $('liblist')
  l.innerHTML = ''
  $('libcount').textContent = items.length
    ? items.length + ' of ' + state.items.length + ' files'
    : (state.items.length ? 'Nothing matches “' + state.query + '”' : '')
  if (!items.length) {
    l.innerHTML = '<div class="empty">' +
      (state.items.length ? 'No file in this folder matches that search.' :
        (state.web ? 'No folder yet. Press “Choose folder” to give the browser a folder, or “Open file…”.' :
          'No video files in that folder. Use “Open file…”.')) + '</div>'
    return
  }
  state.view = items
  for (const it of items) l.appendChild(rowItem(it, () => play(it)))
}

async function openMode (m) {
  if (m.key === 'video' || m.key === 'music') {
    state.kind = m.key === 'music' ? 'audio' : 'video'
    const lib = await window.seb.listLibrary()
    state.items = lib.items; state.root = lib.root
    $('libtitle').textContent = (m.key === 'music' ? 'MUSIC — ' : 'VIDEO — ') + lib.root
    renderLibrary()
    show('library')
    $('title').textContent = m.key === 'music' ? 'Music' : 'Video'
    return
  }
  if (m.key !== 'video') {
    $('soonTitle').textContent = m.name
    show('soon')
    $('title').textContent = m.name
    return
  }
  const lib = await window.seb.listLibrary()
  state.items = lib.items; state.root = lib.root
  $('libtitle').textContent = 'VIDEO — ' + lib.root
  renderLibrary()
  show('library')
  $('title').textContent = 'Video'
}

// ---------------- player ----------------

function reportRect () {
  const r = $('picture').getBoundingClientRect()
  window.seb.setVideoRect({ x: r.x, y: r.y, width: r.width, height: r.height })
}

function mpvSet (name, value) { window.seb.cmd('set_property', name, value) }
function seekTo (sec) { window.seb.cmd('seek', Math.max(0, sec), 'absolute') }
function seekBy (delta) { window.seb.cmd('seek', delta, 'relative') }

function closePlayer () {
  state.closing = true
  window.seb.closeVideo()
  state.closing = false
  state.loaded = false
}

async function play (it) {
  const audio = isAudio(it)
  state.audio = audio
  state.queue = (state.view && state.view.length ? state.view : state.items).filter((x) => isAudio(x) === audio)
  state.index = state.queue.findIndex((x) => x.name === it.name)
  state.current = it
  state.loaded = false
  state.errorShown = false
  state.duration = 0
  state.pos = 0
  state.tracks = []
  state.sid = null
  state.aid = null
  state.resumedAt = 0
  $('title').textContent = it.name
  $('card').hidden = true
  $('picture').hidden = false
  $('nowplaying').hidden = !audio
  $('prev').hidden = !audio
  $('next').hidden = !audio
  $('npTitle').textContent = it.name
  $('npMeta').textContent = audio ? 'audio · ' + bytes(it.size) : ''
  if (window.seb.setVideoVisible) window.seb.setVideoVisible(!audio)
  $('shortcuts').hidden = true
  hideToast()
  closeMenus()
  show('player')
  requestAnimationFrame(() => {
    reportRect()
    window.seb.openVideo(it.file)
    // Audio has no picture: the video window is hidden again after the
    // engine starts, because starting mpv re-shows it.
    if (audio) {
      setTimeout(() => window.seb.setVideoVisible(false), 300)
      setTimeout(() => window.seb.setVideoVisible(false), 1200)
    }
    // Layout can settle a frame or two later (scrollbars, header).
    setTimeout(reportRect, 150)
    setTimeout(reportRect, 600)
  })
  tick()
}

function tick () {
  const pct = state.duration ? Math.min(100, (state.pos / state.duration) * 100) : 0
  $('fill').style.width = pct + '%'
  $('knob').style.left = pct + '%'
  $('time').textContent = `${fmt(state.pos)} / ${fmt(state.duration)}`
  $('playpause').textContent = state.paused ? '▶' : '❚❚'
  $('volume').value = String(state.volume)
  $('vollabel').textContent = String(state.mute ? 0 : state.volume)
  $('volmute').textContent = state.mute || state.volume === 0 ? '⊘' : '◍'
  $('speedbtn').textContent = state.speed.toFixed(2).replace(/0$/, '') + '×'
  $('speedbtn').classList.toggle('on', state.speed !== 1)
  const sub = state.tracks.find((t) => t.type === 'sub' && t.id === state.sid)
  $('subbtn').classList.toggle('on', !!sub)
  $('subbtn').textContent = sub ? 'SUB ' + (sub.lang ? sub.lang.toUpperCase() : 'ON') : 'SUB'
  $('audbtn').textContent = 'AUD ' + (state.tracks.filter((t) => t.type === 'audio').length || 1)
}

// ---------------- tracks, menus ----------------

function tracksOf (type) { return state.tracks.filter((t) => t.type === type) }
function trackName (t) {
  if (t.title) return t.title
  if (t.lang) return t.lang.toUpperCase()
  return (t.external ? 'External' : 'Track ') + (t.external ? '' : t.id)
}
function trackMeta (t) {
  return [t.codec, t.channels ? t.channels + ' ch' : '', t.external ? 'external file' : '']
    .filter(Boolean).join(' · ')
}
function menuItem (title, meta, on, onClick) {
  const b = document.createElement('button')
  b.className = 'menu-item' + (on ? ' on' : '')
  b.innerHTML = '<span class="mi-name"></span><span class="mi-meta"></span>'
  b.querySelector('.mi-name').textContent = title
  b.querySelector('.mi-meta').textContent = meta || ''
  b.onclick = onClick
  return b
}
function closeMenus () {
  $('submenu').hidden = true
  $('audmenu').hidden = true
  $('menuHost').hidden = true
}

function openAudioMenu () {
  closeMenus()
  const m = $('audmenu')
  m.innerHTML = ''
  const list = tracksOf('audio')
  if (!list.length) m.innerHTML = '<div class="menu-empty">No audio tracks reported by mpv</div>'
  for (const t of list) {
    m.appendChild(menuItem(trackName(t), trackMeta(t), t.id === state.aid, () => {
      mpvSet('aid', t.id)
      state.aid = t.id
      closeMenus()
      tick()
    }))
  }
  m.hidden = false
  $('menuHost').hidden = false
}

function openSubMenu () {
  closeMenus()
  const m = $('submenu')
  m.innerHTML = ''
  m.appendChild(menuItem('Off', '', !state.sid, () => {
    mpvSet('sid', 'no'); state.sid = null; closeMenus(); tick()
  }))
  for (const t of tracksOf('sub')) {
    m.appendChild(menuItem(trackName(t), trackMeta(t), t.id === state.sid, () => {
      mpvSet('sid', t.id); state.sid = t.id; closeMenus(); tick()
    }))
  }
  const add = document.createElement('button')
  add.className = 'menu-item add'
  add.textContent = 'Add subtitle file…'
  add.onclick = async () => {
    const f = await window.seb.pickSubtitle()
    closeMenus()
    if (!f) return
    const r = await window.seb.request('sub-add', f, 'select')
    if (r && r.error) { toast('Subtitle failed: ' + r.error); return }
    toast('Subtitle added: ' + f.split(/[\\/]/).pop())
  }
  m.appendChild(add)
  m.hidden = false
  $('menuHost').hidden = false
}

// ---------------- volume, speed ----------------

function setVolume (v) {
  const val = Math.max(0, Math.min(130, Math.round(v)))
  state.volume = val
  if (val > 0 && state.mute) { state.mute = false; mpvSet('mute', false) }
  mpvSet('volume', val)
  tick()
}
function setSpeed (v) {
  const val = Math.max(0.25, Math.min(4, v))
  state.speed = val
  mpvSet('speed', val)
  tick()
}

// ---------------- resume ----------------

async function maybeResume (file) {
  if (!file) return
  const r = await window.seb.resumeGet(file)
  if (!r || !r.pos || r.pos < 5) return
  const tail = r.dur ? Math.min(10, r.dur * 0.1) : 10
  if (r.dur && r.pos > r.dur - tail) return
  seekTo(r.pos)
  state.resumedAt = r.pos
  toast('Resumed at ' + fmt(r.pos * 1000), 'Start over', () => {
    seekTo(0)
    window.seb.resumeClear(file)
    hideToast()
  })
}

let saveTimer = null
function saveResume () {
  if (!state.current || !state.duration) return
  clearTimeout(saveTimer)
  saveTimer = setTimeout(() => {
    window.seb.resumeSet(state.current.file, state.pos / 1000, state.duration / 1000)
  }, 400)
}

// ---------------- toast ----------------

let toastTimer = null
function toast (text, actionLabel, action) {
  $('toastText').textContent = text
  const b = $('toastAct')
  if (actionLabel) { b.hidden = false; b.textContent = actionLabel; b.onclick = action } else { b.hidden = true; b.onclick = null }
  $('toast').hidden = false
  clearTimeout(toastTimer)
  toastTimer = setTimeout(hideToast, 9000)
}
function hideToast () { $('toast').hidden = true }

// ---------------- error card ----------------

const ERROR_MAP = [
  { re: /recognize|unrecognized|file format/i, title: 'mpv could not recognise this file', hint: 'The container or codec is not one this build can open, or the file is truncated.' },
  { re: /failed to open|cannot open|no such file|not found|does not exist|permission/i, title: 'The file could not be opened', hint: 'It may have been moved, renamed, or the process cannot read it.' },
  { re: /video output|vo_|gpu|opengl|vulkan/i, title: 'The video output failed', hint: 'mpv started but could not create a draw surface for the window.' },
  { re: /audio output|ao_/i, title: 'The audio output failed', hint: 'mpv could not open an audio device.' },
  { re: /decod|codec|unsupported|unsupported/i, title: 'A decoder rejected the stream', hint: 'The codec is present but the decoder could not start on this machine.' }
]

function showError (raw) {
  if (state.errorShown) return
  state.errorShown = true
  const detail = String(raw || 'mpv ended the file without a reason').trim()
  const m = ERROR_MAP.find((x) => x.re.test(detail)) || { title: 'Playback stopped', hint: 'mpv ended this file with an error.' }
  $('errTitle').textContent = m.title
  $('errHint').textContent = m.hint
  $('errFile').textContent = state.current ? state.current.name : ''
  $('errDetail').textContent = detail
  $('card').hidden = false
  $('picture').hidden = true
  closePlayer()
  state.loaded = false
  tick()
}

// ---------------- keyboard ----------------

const KEYS = [
  ['Space / K', 'Play / pause'],
  ['← / →', 'Back / forward 5 seconds'],
  ['Shift + ← / →', 'Back / forward 30 seconds'],
  ['0 – 9', 'Jump to 0% – 90%'],
  ['↑ / ↓', 'Volume up / down'],
  ['M', 'Mute'],
  ['[ / ]', 'Speed down / up'],
  ['S', 'Next subtitle track'],
  ['A', 'Next audio track'],
  ['F', 'Fullscreen'],
  ['?', 'This panel'],
  ['Esc', 'Close panel / back']
]

function buildKeys () {
  const g = $('scGrid')
  g.innerHTML = ''
  for (const [k, what] of KEYS) {
    const row = document.createElement('div')
    row.className = 'sc-row'
    row.innerHTML = '<kbd></kbd><span></span>'
    row.querySelector('kbd').textContent = k
    row.querySelector('span').textContent = what
    g.appendChild(row)
  }
}
function toggleKeys (force) {
  const open = force === undefined ? $('shortcuts').hidden : force
  $('shortcuts').hidden = !open
  $('keysbtn').classList.toggle('on', open)
  if (state.screen === 'player') setTimeout(reportRect, 60)
}

window.addEventListener('keydown', (e) => {
  if (state.screen !== 'player') return
  const tag = (e.target && e.target.tagName) || ''
  if (/input|textarea/i.test(tag)) return
  const k = e.key
  if (k === ' ' || k === 'k' || k === 'K') { window.seb.cmd('cycle', 'pause'); e.preventDefault(); return }
  if (k === 'ArrowLeft') { seekBy(e.shiftKey ? -30 : -5); e.preventDefault(); return }
  if (k === 'ArrowRight') { seekBy(e.shiftKey ? 30 : 5); e.preventDefault(); return }
  if (k === 'ArrowUp') { setVolume(state.volume + 5); e.preventDefault(); return }
  if (k === 'ArrowDown') { setVolume(state.volume - 5); e.preventDefault(); return }
  if (k === 'm' || k === 'M') { window.seb.cmd('cycle', 'mute'); return }
  if (k === '[') { setSpeed(state.speed - 0.25); return }
  if (k === ']') { setSpeed(state.speed + 0.25); return }
  if (k === 's' || k === 'S') { window.seb.cmd('cycle', 'sid'); return }
  if (k === 'a' || k === 'A') { window.seb.cmd('cycle', 'aid'); return }
  if (k === 'n' || k === 'N') { step(1); return }
  if (k === 'p' || k === 'P') { step(-1); return }
  if (k === 'f' || k === 'F') { window.seb.setFullscreen(); return }
  if (k === '?') { toggleKeys(); return }
  if (k === 'Escape') { if (!$('shortcuts').hidden) toggleKeys(false); return }
  if (/^[0-9]$/.test(k) && state.duration) { seekTo((state.duration / 1000) * (Number(k) / 10)); return }
})

// ---------------- wiring ----------------

$('back').onclick = () => {
  if (state.screen === 'player' || state.screen === 'library') {
    saveResume()
    closePlayer()
    if (window.seb.setVideoVisible) window.seb.setVideoVisible(true)
    show('home'); $('title').textContent = ''
    setTimeout(async () => {
      try { state.resume = (await window.seb.resumeAll()) || {} } catch (_) {}
      renderRecent()
    }, 500)
  }
}
$('playpause').onclick = () => window.seb.cmd('cycle', 'pause')
function step (dir) {
  if (!state.queue.length) return
  const i = state.index < 0 ? 0 : (state.index + dir + state.queue.length) % state.queue.length
  play(state.queue[i])
}
$('prev').onclick = () => step(-1)
$('next').onclick = () => step(1)
$('picklib').onclick = async () => {
  const f = await window.seb.pickVideo()
  if (!f) return
  if (typeof f === 'string') play({ file: f, name: f.split(/[\\/]/).pop(), size: 0 })
  else play({ file: f, name: f.name, size: f.size })
}
$('pickfolder').onclick = async () => {
  const r = await window.seb.chooseFolder()
  if (!r || !r.ok) { toast((r && r.reason) || 'No folder chosen'); return }
  await openMode(MODES[0])
}
$('search').oninput = (e) => { state.query = e.target.value; renderLibrary() }
$('sort').onchange = (e) => { state.sort = e.target.value; renderLibrary() }
$('openlink').onclick = () => {
  const raw = $('linkurl').value.trim()
  if (!raw) return
  let name = raw
  try { name = decodeURIComponent(new URL(raw).pathname.split('/').filter(Boolean).pop() || raw) } catch (_) {}
  play({ file: raw, url: raw, name, size: 0 })
}
$('volmute').onclick = () => { window.seb.cmd('cycle', 'mute') }
$('volume').oninput = (e) => setVolume(Number(e.target.value))
$('speedbtn').onclick = () => {
  const i = SPEEDS.findIndex((s) => Math.abs(s - state.speed) < 0.01)
  setSpeed(SPEEDS[(i + 1) % SPEEDS.length])
}
$('subbtn').onclick = () => { $('submenu').hidden ? openSubMenu() : closeMenus() }
$('audbtn').onclick = () => { $('audmenu').hidden ? openAudioMenu() : closeMenus() }
$('keysbtn').onclick = () => toggleKeys()
$('fsbtn').onclick = () => window.seb.setFullscreen()
$('toastX').onclick = () => hideToast()
$('errRetry').onclick = () => { if (state.current) play(state.current) }
$('errBack').onclick = () => { show('library'); $('title').textContent = 'Video' }
$('soonBack').onclick = () => { show('home'); $('title').textContent = '' }

// seek bar: click, drag, release
const trackEl = $('track')
function seekFraction (e) {
  const r = trackEl.getBoundingClientRect()
  return Math.max(0, Math.min(1, (e.clientX - r.left) / r.width))
}
trackEl.addEventListener('pointerdown', (e) => {
  if (!state.duration) return
  state.dragging = true
  trackEl.setPointerCapture(e.pointerId)
  const f = seekFraction(e)
  $('seekhint').hidden = false
  $('seekhint').textContent = fmt(f * state.duration)
  $('fill').style.width = (f * 100) + '%'
  $('knob').style.left = (f * 100) + '%'
})
trackEl.addEventListener('pointermove', (e) => {
  if (!state.dragging || !state.duration) return
  const f = seekFraction(e)
  $('seekhint').hidden = false
  $('seekhint').textContent = fmt(f * state.duration)
  $('seekhint').style.left = (f * 100) + '%'
  $('fill').style.width = (f * 100) + '%'
  $('knob').style.left = (f * 100) + '%'
})
trackEl.addEventListener('pointerup', (e) => {
  if (!state.dragging) return
  state.dragging = false
  const f = seekFraction(e)
  $('seekhint').hidden = true
  seekTo((f * state.duration) / 1000)
  saveResume()
})

window.seb.onRelayout(() => { if (state.screen === 'player') reportRect() })

window.seb.onMpv((ev) => {
  if (ev.type === 'prop') {
    if (ev.name === 'time-pos') { const v = Number(ev.value); if (isFinite(v) && v >= 0) state.pos = v * 1000 } else if (ev.name === 'duration') { const v = Number(ev.value); if (isFinite(v) && v > 0) state.duration = v * 1000 }
    else if (ev.name === 'pause') { state.paused = !!ev.value; if (state.paused) saveResume() }
    else if (ev.name === 'volume') state.volume = Math.round(ev.value || 0)
    else if (ev.name === 'mute') state.mute = !!ev.value
    else if (ev.name === 'speed') state.speed = Number(ev.value || 1)
    else if (ev.name === 'track-list') state.tracks = Array.isArray(ev.value) ? ev.value : []
    else if (ev.name === 'sid') state.sid = typeof ev.value === 'number' ? ev.value : null
    else if (ev.name === 'aid') state.aid = typeof ev.value === 'number' ? ev.value : null
    tick()
  }
  if (ev.type === 'mpv' && ev.event === 'file-loaded') {
    state.loaded = true
    if (state.current) maybeResume(state.current.file)
    tick()
  }
  if (ev.type === 'end-file') {
    if (ev.reason === 'error') showError(ev.error || 'mpv reported an error while opening the file')
    else if (ev.reason === 'eof') saveResume()
  }
  if (ev.type === 'exit' && !state.closing && state.screen === 'player' && !state.errorShown) {
    showError('mpv exited unexpectedly (code ' + ev.code + ')')
  }
  if (ev.type === 'stderr' && ev.text) console.log('[mpv]', ev.text)
})

window.addEventListener('resize', () => { if (state.screen === 'player') reportRect() })
new ResizeObserver(() => { if (state.screen === 'player') reportRect() }).observe($('picture'))

// ---------------- demo harness (proof runs only) ----------------

const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
function waitLoaded (ms) {
  return new Promise((res) => {
    if (state.loaded) return res(true)
    const t0 = Date.now()
    const iv = setInterval(() => {
      if (state.loaded) { clearInterval(iv); res(true) } else if (Date.now() - t0 > (ms || 12000)) { clearInterval(iv); res(false) }
    }, 100)
  })
}

async function demoRun () {
  const d = state.demo
  if (!d) return
  const find = (needle) => state.items.find((i) => i.name.toLowerCase().includes(needle.toLowerCase()))
  if (d === 'controls') {
    const it = find('two tracks')
    if (!it) return console.log('DEMO: no hevc file')
    await play(it)
    await waitLoaded()
    await sleep(500)
    seekTo(6)
    await sleep(500)
    setVolume(65)
    setSpeed(1.5)
    console.log('DEMO: controls ready')
  } else if (d === 'subs') {
    const it = find('hevc')
    if (!it) return console.log('DEMO: no hevc file')
    await play(it)
    await waitLoaded()
    await sleep(800)
    seekTo(6)
    await sleep(600)
    const sub = tracksOf('sub').find((t) => t.id === state.sid)
    if (sub) toast('Subtitle: ' + trackName(sub) + ' · ' + trackMeta(sub))
    console.log('DEMO: subs ready')
  } else if (d === 'audio') {
    const it = find('two tracks')
    if (!it) return console.log('DEMO: no two-track file')
    await play(it)
    await waitLoaded()
    await sleep(700)
    const ar = tracksOf('audio').find((t) => /ara/i.test((t.lang || '') + (t.title || '')))
    if (ar) { mpvSet('aid', ar.id); state.aid = ar.id }
    await sleep(500)
    openAudioMenu()
    console.log('DEMO: audio ready tracks=' + JSON.stringify(tracksOf('audio').map((t) => [t.id, t.lang, t.title, t.selected])))
    const mr = $('audmenu').getBoundingClientRect()
    const ir = [...$('audmenu').children].map((c) => { const r = c.getBoundingClientRect(); return [Math.round(r.top), Math.round(r.height)] })
    const cr = $('controls').getBoundingClientRect()
    console.log('DEMO: menurect=' + JSON.stringify([Math.round(mr.top), Math.round(mr.height), Math.round(mr.left), Math.round(mr.width)]) + ' items=' + JSON.stringify(ir) + ' controls=' + JSON.stringify([Math.round(cr.top), Math.round(cr.height)]))
  } else if (d === 'resume') {
    const it = find('two tracks')
    if (!it) return console.log('DEMO: no two-track file')
    await play(it)
    await waitLoaded()
    await sleep(600)
    seekTo(12)
    await sleep(1400)
    saveResume()
    await sleep(700)
    closePlayer()
    await sleep(1200)
    await play(it)
    await waitLoaded()
    await sleep(1200)
    console.log('DEMO: resume ready')
  } else if (d === 'error') {
    const it = find('corrupt')
    if (!it) return console.log('DEMO: no corrupt file')
    await play(it)
    await sleep(2500)
    console.log('DEMO: error card ready')
  } else if (d === 'musicplay') {
    await openMode(MODES[1])
    await sleep(400)
    const first = (state.view || [])[0]
    if (!first) return console.log('DEMO: no audio file')
    await play(first)
    await waitLoaded()
    await sleep(600)
    seekTo(6)
    await sleep(500)
    setVolume(80)
    console.log('DEMO: musicplay ready queue=' + state.queue.length + ' index=' + state.index)
  } else if (d === 'webplay') {
    const url = window.seb.demoUrl
    if (!url) return console.log('DEMO: no url')
    await play({ file: url, url, name: 'flower.mp4', size: 0 })
    await sleep(3500)
    seekTo(4)
    await sleep(500)
    setVolume(70)
    setSpeed(1.25)
    console.log('DEMO: webplay ready')
  } else if (d === 'shortcuts') {
    const it = find('hevc')
    if (!it) return console.log('DEMO: no hevc file')
    await play(it)
    await waitLoaded()
    await sleep(600)
    seekTo(8)
    await sleep(400)
    toggleKeys(true)
    console.log('DEMO: shortcuts ready')
  }
}

async function boot () {
  state.demo = window.seb.demo || ''
  state.web = window.seb.platform === 'web'
  try { state.resume = (await window.seb.resumeAll()) || {} } catch (_) { state.resume = {} }
  if (state.web) {
    $('webvideo').hidden = false
    if (window.seb.capabilities && window.seb.capabilities.folderPicker) $('pickfolder').hidden = false
  } else {
    $('webvideo').hidden = true
  }
  renderHome()
  buildKeys()
  const recent = await window.seb.listLibrary()
  state.items = recent.items; state.root = recent.root
  renderRecent()
  tick()
  if (state.demo === 'library') { await openMode(MODES[0]) }
  else if (state.demo) { await demoRun() }
}

function renderRecent () {
  const r = $('recent')
  r.innerHTML = ''
  if (!state.items.length) {
    r.innerHTML = '<div class="empty">' +
      (state.web ? 'No folder yet. Open Video and press “Choose folder”.' :
        'Nothing yet. Video opens the folder scan; “Open file…” takes any file.') + '</div>'
  }
  for (const it of state.items.slice(0, 5)) r.appendChild(rowItem(it, () => play(it)))

  const watching = state.items
    .map((it) => ({ it, r: state.resume[resumeKey(it)] }))
    .filter((x) => x.r && x.r.pos > 5 && (!x.r.dur || x.r.pos < x.r.dur * 0.95))
    .sort((a, b) => (b.r.at || 0) - (a.r.at || 0))
    .slice(0, 5)
  const head = $('continueHead')
  const box = $('continue')
  box.innerHTML = ''
  head.hidden = !watching.length
  for (const w of watching) box.appendChild(rowItem(w.it, () => play(w.it)))
}
boot()

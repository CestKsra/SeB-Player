'use strict'
const $ = (id) => document.getElementById(id)

const MODES = [
  { key: 'video', name: 'Video', meta: 'Films and clips', color: 'var(--video)', icon: '▶' },
  { key: 'music', name: 'Music', meta: 'Songs and albums', color: 'var(--audio)', icon: '♪' },
  { key: 'books', name: 'Books', meta: 'Library and reader', color: 'var(--books)', icon: '▤' },
  { key: 'documents', name: 'Documents', meta: 'PDF and office', color: 'var(--docs)', icon: '▦' }
]

let state = { screen: 'home', items: [], root: '', current: null, duration: 0, paused: true }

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

function show (name) {
  state.screen = name
  for (const s of ['home', 'library', 'player', 'soon']) $(s).hidden = s !== name
  $('back').hidden = name === 'home'
  $('brand').hidden = name !== 'home'
  $('title').hidden = name === 'home'
  if (name !== 'player') window.seb.closeVideo()
}

function renderHome () {
  const g = $('modes')
  g.innerHTML = ''
  for (const m of MODES) {
    const b = document.createElement('button')
    b.className = 'mode'
    b.innerHTML = `<div class="dot" style="background:${m.color}22;color:${m.color}">${m.icon}</div>
      <div><div class="name">${m.name}</div><div class="meta">${m.meta}</div></div>`
    b.onclick = () => openMode(m)
    g.appendChild(b)
  }
}

function rowItem (it, onClick) {
  const d = document.createElement('div')
  d.className = 'row-item'
  d.innerHTML = `<div class="thumb">▶</div>
    <div><div class="t"></div><div class="m">${bytes(it.size)}</div></div>`
  d.querySelector('.t').textContent = it.name
  d.onclick = onClick
  return d
}

async function openMode (m) {
  if (m.key !== 'video') {
    $('soonTitle').textContent = m.name
    show('soon')
    $('title').textContent = m.name
    return
  }
  const lib = await window.seb.listLibrary()
  state.items = lib.items; state.root = lib.root
  $('libtitle').textContent = 'VIDEO — ' + lib.root
  const l = $('liblist')
  l.innerHTML = ''
  if (!lib.items.length) l.innerHTML = '<div class="empty">No video files in that folder. Use “Open file…”.</div>'
  for (const it of lib.items) l.appendChild(rowItem(it, () => play(it)))
  show('library')
  $('title').textContent = 'Video'
}

function reportRect () {
  const r = $('picture').getBoundingClientRect()
  window.seb.setVideoRect({ x: r.x, y: r.y, width: r.width, height: r.height })
}

async function play (it) {
  state.current = it
  state.duration = 0
  $('title').textContent = it.name
  show('player')
  requestAnimationFrame(() => {
    reportRect()
    window.seb.openVideo(it.file)
    // Layout can settle a frame or two later (scrollbars, header).
    setTimeout(reportRect, 150)
    setTimeout(reportRect, 600)
  })
}

function tick () {
  const pos = state.pos || 0
  $('fill').style.width = state.duration ? Math.min(100, (pos / state.duration) * 100) + '%' : '0%'
  $('time').textContent = `${fmt(pos)} / ${fmt(state.duration)}`
  $('playpause').textContent = state.paused ? '▶' : '❚❚'
}

window.seb.onRelayout(() => { if (state.screen === 'player') reportRect() })

window.seb.onMpv((ev) => {
  if (ev.type === 'prop') {
    if (ev.name === 'time-pos') state.pos = (ev.value || 0) * 1000
    if (ev.name === 'duration') state.duration = (ev.value || 0) * 1000
    if (ev.name === 'pause') state.paused = !!ev.value
    tick()
  }
  if (ev.type === 'stderr' && ev.text) console.log('[mpv]', ev.text)
})

$('back').onclick = () => {
  if (state.screen === 'player' || state.screen === 'library') {
    window.seb.closeVideo()
    show('home'); $('title').textContent = ''
  }
}
$('playpause').onclick = () => window.seb.cmd('cycle', 'pause')
$('pick').onclick = async () => {
  const f = await window.seb.pickVideo()
  if (f) play({ file: f, name: f.split(/[\\/]/).pop(), size: 0 })
}
$('track').onclick = (e) => {
  const r = $('track').getBoundingClientRect()
  const frac = (e.clientX - r.left) / r.width
  if (state.duration) window.seb.cmd('seek', Math.max(0, Math.min(1, frac)) * state.duration / 1000, 'absolute')
}
$('soonBack').onclick = () => { show('home'); $('title').textContent = '' }
window.addEventListener('resize', () => { if (state.screen === 'player') reportRect() })
new ResizeObserver(() => { if (state.screen === 'player') reportRect() }).observe($('picture'))

async function boot () {
  renderHome()
  const recent = await window.seb.listLibrary()
  state.items = recent.items; state.root = recent.root
  const r = $('recent')
  r.innerHTML = ''
  if (!recent.items.length) r.innerHTML = '<div class="empty">Nothing yet. Video opens the folder scan; “Open file…” takes any file.</div>'
  for (const it of recent.items.slice(0, 5)) r.appendChild(rowItem(it, () => play(it)))
  tick()
  if (window.seb.demo === 'library') { await openMode(MODES[0]) }
  if (window.seb.demo === 'player' && recent.items.length) { await play(recent.items[0]) }
  if (window.seb.demo === 'music') { await openMode(MODES[1]) }
}
boot()

'use strict'
const { app, BrowserWindow, ipcMain, dialog, desktopCapturer, shell } = require('electron')
const path = require('path')
const fs = require('fs')
const Mpv = require('./mpv')
const Dl = require('./downloads')
const { registerPartyIpc, isPathInside } = require('./party-ipc')

const VIDEO_EXT = ['.mp4', '.mkv', '.webm', '.avi', '.mov', '.m4v', '.ts', '.m2ts', '.flv']
const SUB_EXT = ['.srt', '.ass', '.ssa', '.vtt', '.sub']
const DOC_EXT = ['.pdf', '.txt', '.md', '.markdown', '.rtf']
const BOOK_EXT = ['.epub']
const AUDIO_EXT = ['.mp3', '.m4a', '.aac', '.flac', '.wav', '.ogg', '.opus', '.wma', '.aiff']
let uiWin = null
let videoWin = null
let mpv = null
let videoVisible = false
let lastRect = null

let libraryOverride = ''
function libraryRoot () {
  if (libraryOverride) return libraryOverride
  if (process.env.SEB_LIBRARY) return process.env.SEB_LIBRARY
  const v = app.getPath('videos')
  return fs.existsSync(v) ? v : app.getPath('home')
}

function mpvBin () {
  if (process.env.SEB_MPV) return process.env.SEB_MPV
  const name = process.platform === 'win32' ? 'mpv.exe' : 'mpv'
  const bundled = path.join(process.resourcesPath || path.join(__dirname, '..'), 'mpv', name)
  return fs.existsSync(bundled) ? bundled : name
}

function handleOf (win) {
  const buf = win.getNativeWindowHandle()
  return buf.length >= 8 ? Number(buf.readBigUInt64LE(0)) : buf.readUInt32LE(0)
}

function scan (dir, depth) {
  const out = []
  let entries = []
  try { entries = fs.readdirSync(dir, { withFileTypes: true }) } catch (_) { return out }
  for (const e of entries) {
    if (e.name.startsWith('.')) continue
    const full = path.join(dir, e.name)
    if (e.isDirectory() && depth > 0) out.push(...scan(full, depth - 1))
    else if (e.isFile()) {
      const ext = path.extname(e.name).toLowerCase()
      let kind = ''
      if (VIDEO_EXT.includes(ext)) kind = 'video'
      else if (AUDIO_EXT.includes(ext)) kind = 'audio'
      else if (DOC_EXT.includes(ext)) kind = 'doc'
      else if (BOOK_EXT.includes(ext)) kind = 'book'
      if (!kind) continue
      let size = 0, mtime = 0
      try { const st = fs.statSync(full); size = st.size; mtime = st.mtimeMs } catch (_) {}
      out.push({ file: full, name: e.name, size, mtime, kind })
    }
  }
  return out
}

// ---------- resume positions ----------
// Stored in the app's own user-data folder, never in the repo.
let resumePath = null
function resumeFile () {
  if (!resumePath) resumePath = path.join(app.getPath('userData'), 'resume.json')
  return resumePath
}
function readResume () {
  try { return JSON.parse(fs.readFileSync(resumeFile(), 'utf8')) } catch (_) { return {} }
}
function writeResume (data) {
  try {
    fs.mkdirSync(path.dirname(resumeFile()), { recursive: true })
    const tmp = resumeFile() + '.tmp'; fs.writeFileSync(tmp, JSON.stringify(data)); fs.renameSync(tmp, resumeFile())
  } catch (e) { console.log('[seb] resume write failed: ' + e.message) }
}

function ensureVideoWindow () {
  if (videoWin) return videoWin
  videoWin = new BrowserWindow({
    show: false,
    frame: false,
    backgroundColor: '#000000',
    parent: uiWin,
    skipTaskbar: true,
    focusable: false,
    webPreferences: { sandbox: true }
  })
  videoWin.setMenuBarVisibility(false)
  videoWin.setTitle('')
  videoWin.setIgnoreMouseEvents(true)
  return videoWin
}

function placeVideo (rect) {
  if (!videoWin || !rect) return
  const b = uiWin.getContentBounds()
  videoWin.setBounds({
    x: Math.round(b.x + rect.x),
    y: Math.round(b.y + rect.y),
    width: Math.max(1, Math.round(rect.width)),
    height: Math.max(1, Math.round(rect.height))
  })
  if (videoVisible && videoWin.isVisible()) videoWin.moveTop()
}

function startMpv () {
  if (mpv && mpv.proc) return mpv
  mpv = null
  ensureVideoWindow()
  // A window that was hidden needs a beat to be mapped again before mpv
  // attaches its video output to it, or the first frames draw nowhere.
  const wasHidden = !videoWin.isVisible()
  if (wasHidden) videoWin.showInactive()
  videoVisible = true
  mpv = new Mpv({
    bin: mpvBin(),
    wid: handleOf(videoWin),
    logFile: path.join(app.getPath('userData'), 'mpv.log'),
    onEvent: (ev) => {
      if (ev.type === 'stderr' || ev.type === 'exit' || ev.type === 'ready') {
        console.log('[mpv] ' + JSON.stringify(ev).slice(0, 300))
      }
      if (process.env.SEB_EVT_DEBUG) console.log('[evt] ' + ev.type + ' ' + (ev.name || ev.event || '') + ' ' + JSON.stringify(ev.value === undefined ? '' : ev.value).slice(0, 40))
      if (ev.type === 'exit') mpv = null
      if (ev.type === 'mpv' && ev.event === 'file-loaded') { clearTimeout(global.__sebVoWatchdog); placeVideo(lastRect) }
      if (uiWin && !uiWin.isDestroyed()) uiWin.webContents.send('mpv:event', ev)
    }
  })
  console.log('[seb] mpv bin=' + mpvBin() + ' wid=' + handleOf(videoWin) +
    ' vwin=' + JSON.stringify(videoWin.getBounds()) + ' visible=' + videoWin.isVisible())
  if (wasHidden) setTimeout(() => { if (mpv) mpv.start() }, 250)
  else mpv.start()
  return mpv
}

const demoArg = (() => {
  const a = process.argv.find((x) => x.startsWith('--seb-demo='))
  return a ? a.split('=')[1] : ''
})()

// --seb-web runs the UI with no Electron bridge, so platform.js builds the
// browser implementation on top of <video>. It is how the web shell's code
// path is exercised locally; the shipped web build is plain static files.
const webMode = process.argv.includes('--seb-web')
const demoUrlArg = (() => {
  const a = process.argv.find((x) => x.startsWith('--seb-demo-url='))
  return a ? a.split('=').slice(1).join('=') : ''
})()

function createUi () {
  // Proof runs only: a phone-sized window, so the narrow layout can be shot.
  const winW = Number(process.env.SEB_WIN_W || 0)
  const winH = Number(process.env.SEB_WIN_H || 0)
  uiWin = new BrowserWindow({
    width: winW || 1280,
    height: winH || 800,
    minWidth: winW ? 300 : 900,
    minHeight: winH ? 400 : 620,
    backgroundColor: '#0D0D0F',
    title: 'SeB',
    webPreferences: {
      preload: webMode ? undefined : path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      // The intro's ambience starts with the window, before any click.
      autoplayPolicy: 'no-user-gesture-required',
      additionalArguments: demoArg && !webMode ? ['--seb-demo=' + demoArg] : []
    }
  })
  uiWin.setMenuBarVisibility(false)
  uiWin.webContents.on('console-message', (_e, lvl, msg) => console.log('[renderer] ' + msg))
  if (webMode) {
    const q = 'demo=' + encodeURIComponent(demoArg) + '&url=' + encodeURIComponent(demoUrlArg)
    // Proof runs can serve the same static files over http so the web shell
    // sees a normal origin (a folder of files, a local manifest) like a real host.
    if (process.env.SEB_WEB_BASE) uiWin.loadURL(process.env.SEB_WEB_BASE + '?' + q)
    else uiWin.loadFile(path.join(__dirname, 'index.html'), { search: q })
  } else {
    uiWin.loadFile(path.join(__dirname, 'index.html'))
  }
  uiWin.on('resize', () => { if (videoVisible && videoWin) uiWin.webContents.send('ui:relayout') })
  // The video window is a separate native window: it must follow the
  // UI window when it moves, or it stays where the screen used to be.
  uiWin.on('move', () => { if (videoVisible) placeVideo(lastRect) })
  uiWin.on('maximize', () => { if (videoVisible) setTimeout(() => placeVideo(lastRect), 60) })
  uiWin.on('unmaximize', () => { if (videoVisible) setTimeout(() => placeVideo(lastRect), 60) })
  uiWin.on('enter-full-screen', () => { if (videoVisible) setTimeout(() => placeVideo(lastRect), 60) })
  uiWin.on('leave-full-screen', () => { if (videoVisible) setTimeout(() => placeVideo(lastRect), 60) })
  uiWin.webContents.on('will-navigate', (e, url) => { if (!url.startsWith('file:')) e.preventDefault() })
  uiWin.webContents.setWindowOpenHandler(({ url }) => { if (/^https?:\/\//i.test(url)) shell.openExternal(url); return { action: 'deny' } })
  uiWin.on('closed', () => { if (mpv) mpv.stop(); uiWin = null })
}

let partyIpc = null
try { partyIpc = registerPartyIpc({ ipcMain, userDataDir: app.getPath('userData'), allowedRoots: [libraryRoot()], isPathAllowed: (f) => isPathInside(libraryRoot(), f) }) } catch (e) { console.log('[party] ' + e.message) }
ipcMain.handle('app:version', () => app.getVersion())
ipcMain.handle('app:open-external', (_e, url) => { const u=String(url); if (/^https?:\/\//i.test(u)) return shell.openExternal(u); return false })

ipcMain.handle('ui:list-library', () => {
  const root = libraryRoot()
  const items = scan(root, 2)
    .sort((a, b) => b.mtime - a.mtime)
    .slice(0, 500)
  return { root, items }
})

// A poster frame per file, cached on disk. A poster wall is only a wall if
// each frame is the film's own; ffmpeg is optional, so a build without it
// gets the plain treatment rather than an empty box.
const crypto = require('crypto')
const { pathToFileURL } = require('url')
const thumbJobs = new Map(); let thumbActive = 0
ipcMain.handle('ui:thumb', async (_e, file) => {
  if (!VIDEO_EXT.includes(path.extname(String(file||'')).toLowerCase())) return ''
  if (thumbJobs.has(file)) return thumbJobs.get(file)
  const job = (async () => {
  const ff = Dl.ffmpegPath(app)
  if (!ff) return ''
  let st
  try { st = fs.statSync(file) } catch (_) { return '' }
  const dir = path.join(app.getPath('userData'), 'thumbs')
  try { fs.mkdirSync(dir, { recursive: true }) } catch (_) {}
  const key = crypto.createHash('sha1').update(file + ':' + st.mtimeMs + ':' + st.size).digest('hex')
  const out = path.join(dir, key + '.jpg')
  const good = () => { try { return fs.statSync(out).size > 2000 } catch (_) { return false } }
  if (good()) return pathToFileURL(out).href
  const grab = (ss) => new Promise((resolve) => {
    const p = require('child_process').spawn(ff, ['-v', 'error', '-ss', String(ss), '-i', file,
      '-frames:v', '1', '-vf', 'scale=560:-2', '-y', out])
    const to = setTimeout(() => { try{p.kill()}catch(_){} resolve(false) }, 8000)
    p.on('exit', (code) => { clearTimeout(to); resolve(code === 0 && good()) })
    p.on('error', () => resolve(false))
  })
  while (thumbActive >= 3) await new Promise(r => setTimeout(r, 120))
  thumbActive++
  try {
    if (await grab(6)) return pathToFileURL(out).href
    if (await grab(0)) return pathToFileURL(out).href
    return ''
  } finally { thumbActive-- }
  })()
  thumbJobs.set(file, job); job.finally(() => setTimeout(() => thumbJobs.delete(file), 30000))
  return job
})

ipcMain.handle('ui:save-backup', async (_e, text) => {
  const stamp = new Date().toISOString().slice(0, 10)
  const r = await dialog.showSaveDialog(uiWin, {
    defaultPath: path.join(app.getPath('downloads'), 'seb-backup-' + stamp + '.json'),
    filters: [{ name: 'SeB backup', extensions: ['json'] }]
  })
  if (r.canceled || !r.filePath) return ''
  try { fs.writeFileSync(r.filePath, String(text || ''), 'utf8'); return r.filePath } catch (_) { return '' }
})

ipcMain.handle('net:fetch-text', (_e, url) => new Promise((resolve) => {
  let done = false
  const finish = (v) => { if (!done) { done = true; resolve(v) } }
  try {
    if (!/^https?:\/\//i.test(String(url))) return finish({ error: 'only http(s) addresses' })
    const host = new URL(url).hostname
    if (/^(localhost|127\.|10\.|192\.168\.|169\.254\.|\[?::1)/.test(host)) return finish({ error: 'local addresses are not fetched' })
    const lib = url.startsWith('https:') ? require('https') : require('http')
    const req = lib.get(url, { timeout: 12000, headers: { 'user-agent': 'SeB Player/desktop' } }, (res) => {
      if (res.statusCode && res.statusCode >= 400) { res.resume(); return finish({ error: 'HTTP ' + res.statusCode }) }
      let body = ''
      res.setEncoding('utf8')
      res.on('data', (c) => { body += c; if (body.length > 16 * 1024 * 1024) { res.destroy(); finish({ error: 'feed too large' }) } })
      res.on('end', () => finish({ text: body }))
    })
    req.on('timeout', () => { req.destroy(); finish({ error: 'timed out' }) })
    req.on('error', (err) => finish({ error: String(err.message || err) }))
  } catch (err) { finish({ error: String(err.message || err) }) }
}))

ipcMain.handle('ui:read-text', (_e, file) => {
  try { if (fs.statSync(file).size > 32*1024*1024) return ''; return fs.readFileSync(file, 'utf8') } catch (_) { return '' }
})

ipcMain.handle('ui:pick-any', async () => {
  const r = await dialog.showOpenDialog(uiWin, { properties: ['openFile'] })
  if (r.canceled || !r.filePaths[0]) return ''
  return r.filePaths[0]
})

ipcMain.handle('ui:pick-folder', async () => {
  const r = await dialog.showOpenDialog(uiWin, { properties: ['openDirectory'] })
  if (r.canceled || !r.filePaths[0]) return { ok: false, reason: 'No folder chosen' }
  libraryOverride = r.filePaths[0]
  const root = libraryRoot()
  const items = scan(root, 2).sort((a, b) => b.mtime - a.mtime).slice(0, 60)
  return { ok: true, root, items }
})

const PICK_FILTERS = {
  video: [{ name: 'Video', extensions: VIDEO_EXT.map((e) => e.slice(1)) }, { name: 'All files', extensions: ['*'] }],
  audio: [{ name: 'Music', extensions: AUDIO_EXT.map((e) => e.slice(1)) }, { name: 'All files', extensions: ['*'] }],
  doc: [{ name: 'Documents', extensions: DOC_EXT.map((e) => e.slice(1)) }, { name: 'All files', extensions: ['*'] }],
  book: [{ name: 'Books', extensions: ['epub','pdf'] }, { name: 'All files', extensions: ['*'] }]
}
async function pickKind (kind) {
  const r = await dialog.showOpenDialog(uiWin, { properties: ['openFile'], filters: PICK_FILTERS[kind] || PICK_FILTERS.video })
  if (r.canceled || !r.filePaths[0]) return null
  if (partyIpc && partyIpc.allowPath) partyIpc.allowPath(r.filePaths[0])
  return r.filePaths[0]
}
ipcMain.handle('ui:pick-video', () => pickKind('video'))
ipcMain.handle('ui:pick-file', (_e, kind) => pickKind(kind))

ipcMain.handle('ui:pick-subtitle', async () => {
  const r = await dialog.showOpenDialog(uiWin, {
    properties: ['openFile'],
    filters: [{ name: 'Subtitles', extensions: SUB_EXT.map((e) => e.slice(1)) }]
  })
  return r.canceled ? null : r.filePaths[0]
})

ipcMain.handle('ui:fullscreen', () => {
  if (!uiWin) return false
  uiWin.setFullScreen(!uiWin.isFullScreen())
  return uiWin.isFullScreen()
})

ipcMain.handle('video:rect', (_e, rect) => {
  lastRect = rect
  placeVideo(rect)
  return true
})

ipcMain.handle('video:open', (_e, file) => {
  if (partyIpc && partyIpc.allowPath && typeof file === 'string' && !/^https?:/i.test(file)) partyIpc.allowPath(file)
  const m = startMpv()
  if (videoWin) { videoWin.showInactive(); videoWin.moveTop() }
  placeVideo(lastRect)
  setTimeout(() => placeVideo(lastRect), 120)
  setTimeout(() => placeVideo(lastRect), 600)
  m.load(file)
  clearTimeout(global.__sebVoWatchdog)
  global.__sebVoWatchdog = setTimeout(() => {
    if (uiWin && !uiWin.isDestroyed()) uiWin.webContents.send('mpv:event', { type:'stderr', text:'no picture yet — check mpv.log in the app data folder; try SEB_MPV_VO=gpu-next' })
    placeVideo(lastRect)
  }, 5000)
  return true
})

// Music and other audio-only playback reuse the mpv instance but do not
// want the video window on top of the UI.
// Documents: hand the bytes to the renderer so the same Blob + iframe path
// works in both shells (the browser's own PDF viewer draws it).
ipcMain.handle('doc:bytes', (_e, file) => {
  try { if (fs.statSync(file).size > 256*1024*1024) return { ok:false, error:'file too large to open here' }; return { ok: true, base64: fs.readFileSync(file).toString('base64') } }
  catch (e) { return { ok: false, error: e.message } }
})

ipcMain.handle('video:visible', (_e, on) => {
  if (!videoWin) return false
  if (on) { videoWin.showInactive(); videoWin.moveTop(); videoVisible = true; placeVideo(lastRect) } else { videoWin.hide(); videoVisible = false }
  return !!on
})

ipcMain.handle('video:close', () => {
  if (mpv) { mpv.stop(); mpv = null }
  if (videoWin) { videoWin.hide() }
  videoVisible = false
  return true
})

// Proof and desktop extras: a screenshot path the user can find, a keep-on-top
// toggle, and a folder scan for files dropped onto the window.
ipcMain.handle('ui:shot-path', () => {
  const dir = app.getPath('pictures')
  const stamp = new Date().toISOString().replace(/[:.]/g, '-').slice(0, 19)
  return path.join(dir, 'SeB ' + stamp + '.png')
})
ipcMain.handle('ui:pin', () => {
  if (!uiWin) return false
  const next = !uiWin.isAlwaysOnTop()
  uiWin.setAlwaysOnTop(next, 'floating')
  return next
})
ipcMain.handle('ui:list-dir', (_e, dir) => {
  try {
    const items = scan(String(dir), 2).sort((a, b) => b.mtime - a.mtime).slice(0, 500)
    return { root: String(dir), items }
  } catch (e) { return { root: String(dir), items: [], error: e.message } }
})

const MPV_CMDS = new Set(['cycle','seek','set_property','frame-back-step','frame-step','sub-add','loadfile','stop','quit','screenshot-to-file','observe_property'])
ipcMain.handle('video:cmd', (_e, args) => {
  if (!Array.isArray(args) || !MPV_CMDS.has(String(args[0]))) return false
  if (mpv && mpv.ready) mpv.cmd(...args)
  return true
})

ipcMain.handle('video:request', (_e, args) => {
  if (!Array.isArray(args) || !MPV_CMDS.has(String(args[0]))) return Promise.resolve({ error: 'command not allowed' })
  if (!mpv || !mpv.ready) return Promise.resolve({ error: 'mpv not ready' })
  return mpv.request(...args)
})

ipcMain.handle('resume:get', (_e, file) => {
  const d = readResume()
  return d[file] || null
})
ipcMain.handle('resume:set', (_e, file, pos, dur) => {
  if (!file) return false
  const d = readResume()
  d[file] = { pos: Math.round(pos || 0), dur: Math.round(dur || 0), at: Date.now() }
  writeResume(d)
  return true
})
ipcMain.handle('resume:clear', (_e, file) => {
  const d = readResume()
  delete d[file]
  writeResume(d)
  return true
})
ipcMain.handle('resume:all', () => readResume())

// ---------- downloads (yt-dlp sidecar) ----------
// The sidecar writes into a Downloads folder inside the library root, so a
// finished file is in the library on the next scan instead of somewhere the
// person has to go looking for it.
function dlDir () {
  const dir = path.join(libraryRoot(), 'Downloads')
  try { fs.mkdirSync(dir, { recursive: true }) } catch (_) {}
  return dir
}

const dlJobs = new Map()
let dlSeq = 0

function dlSend (ev) {
  if (uiWin && !uiWin.isDestroyed()) uiWin.webContents.send('dl:event', ev)
}

ipcMain.handle('dl:status', () => ({
  available: !!Dl.binPath(app),
  platform: process.platform,
  dir: dlDir(),
  merged: !!Dl.ffmpegPath(app),
  downloader: Dl.binPath(app)
}))

ipcMain.handle('dl:install', async () => {
  const bin = await Dl.install(app, (got, total) => dlSend({ type: 'install', got, total }))
  dlSend({ type: 'installed', downloader: bin })
  return { downloader: bin }
})

ipcMain.handle('dl:probe', async (_e, url) => {
  const info = await Dl.probe(app, url)
  return info
})

ipcMain.handle('dl:start', async (_e, opts) => {
  const job = {
    id: 'd' + (++dlSeq),
    url: opts.url,
    quality: opts.quality || 'best',
    title: opts.title || opts.url,
    dir: dlDir(),
    percent: 0,
    state: 'running',
    file: ''
  }
  dlJobs.set(job.id, job)
  Dl.start(app, job, (ev) => {
    const j = dlJobs.get(ev.id)
    if (j) {
      if (ev.type === 'progress') j.percent = ev.percent
      if (ev.type === 'file') j.file = ev.file
      if (ev.type === 'done') { j.state = 'done'; j.percent = 100; j.file = ev.file || j.file }
      if (ev.type === 'error') j.state = 'error'
    }
    dlSend(ev)
  })
  return { id: job.id, dir: job.dir }
})

ipcMain.handle('dl:cancel', (_e, id) => {
  const j = dlJobs.get(id)
  if (j && j.child) { try { j.child.kill() } catch (_) {} }
  if (j) j.state = 'canceled'
  return true
})

ipcMain.handle('dl:reveal', async () => {
  const dir = dlDir()
  const err = await shell.openPath(dir)
  return err || dir
})

ipcMain.handle('dl:list', () => [...dlJobs.values()].map((j) => ({
  id: j.id, url: j.url, title: j.title, quality: j.quality, percent: j.percent, state: j.state, file: j.file
})))

app.whenReady().then(createUi)

// Screenshot harness (proof runs only): --seb-shot=<png> captures the
// whole X screen through Chromium's capturer, so the mpv child window
// is included. Not part of the shipped UI.
const shotArg = process.argv.find((a) => a.startsWith('--seb-shot='))
if (shotArg) {
  const out = shotArg.split('=')[1]
  const dArg = process.argv.find((a) => a.startsWith('--seb-shot-delay='))
  const delay = dArg ? Number(dArg.split('=')[1]) : 6000
  setTimeout(async () => {
    try {
      // SEB_SHOT_CONTENT captures the window content 1:1 (no screen scaling),
      // which is what a phone-width shot needs to be honest about its size.
      if (process.env.SEB_SHOT_CONTENT === '1' && uiWin && !uiWin.isDestroyed()) {
        const img = await uiWin.webContents.capturePage()
        fs.writeFileSync(out, img.toPNG())
        console.log('SHOT: ' + out + ' ' + JSON.stringify(img.getSize()))
        return
      }
      const sources = await desktopCapturer.getSources({
        types: ['screen'], thumbnailSize: { width: 1280, height: 800 }
      })
      if (!sources.length) { console.log('SHOT: no screen source'); return }
      fs.writeFileSync(out, sources[0].thumbnail.toPNG())
      console.log('SHOT: ' + out)
    } catch (e) { console.log('SHOT FAILED: ' + e.message) }
  }, delay)
}
// Frame harness (proof runs only): --seb-frames=<dir> captures this window on
// a fixed cadence with a wall-clock name per frame, so an animation can be
// replayed frame by frame and each frame matched to the moment it shows.
// Not part of the shipped UI.
const framesArg = process.argv.find((a) => a.startsWith('--seb-frames='))
if (framesArg) {
  const dir = framesArg.split('=')[1]
  const num = (flag, dflt) => {
    const a = process.argv.find((x) => x.startsWith(flag + '='))
    return a ? Number(a.split('=')[1]) : dflt
  }
  const every = num('--seb-frames-every', 40)
  const total = num('--seb-frames-ms', 4000)
  const start = num('--seb-frames-start', 1200)
  try { fs.mkdirSync(dir, { recursive: true }) } catch (_) {}
  let n = 0
  let stopAt = 0
  const tick = async () => {
    if (!uiWin || uiWin.isDestroyed()) { if (Date.now() < stopAt) setTimeout(tick, every); return }
    try {
      const shot = await uiWin.webContents.capturePage()
      const img = shot.getSize().width > 640 ? shot.resize({ width: 640 }) : shot
      const ts = Date.now()
      fs.writeFileSync(dir + '/' + String(ts) + '.png', img.toPNG())
      fs.appendFileSync(dir + '/index.txt', ts + ' ' + n + '\n')
      n++
    } catch (e) { console.log('FRAME FAILED: ' + e.message) }
    if (Date.now() < stopAt) setTimeout(tick, every)
    else console.log('FRAMES: ' + n + ' in ' + dir)
  }
  setTimeout(() => { stopAt = Date.now() + total; tick() }, start)
}
app.on('window-all-closed', () => { if (mpv) mpv.stop(); app.quit() })
'use strict'
const { app, BrowserWindow, ipcMain, dialog, desktopCapturer } = require('electron')
const path = require('path')
const fs = require('fs')
const Mpv = require('./mpv')

const VIDEO_EXT = ['.mp4', '.mkv', '.webm', '.avi', '.mov', '.m4v', '.ts', '.m2ts', '.flv']
let uiWin = null
let videoWin = null
let mpv = null
let videoVisible = false
let lastRect = null

function libraryRoot () {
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
    else if (e.isFile() && VIDEO_EXT.includes(path.extname(e.name).toLowerCase())) {
      let size = 0, mtime = 0
      try { const st = fs.statSync(full); size = st.size; mtime = st.mtimeMs } catch (_) {}
      out.push({ file: full, name: e.name, size, mtime })
    }
  }
  return out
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
  videoWin.loadURL('data:text/html,<body style="margin:0;background:%23000"></body>')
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
}

function startMpv () {
  if (mpv) return mpv
  ensureVideoWindow()
  if (!videoWin.isVisible()) videoWin.showInactive()
  videoVisible = true
  mpv = new Mpv({
    bin: mpvBin(),
    wid: handleOf(videoWin),
    onEvent: (ev) => {
      if (ev.type === 'stderr' || ev.type === 'exit' || ev.type === 'ready') {
        console.log('[mpv] ' + JSON.stringify(ev).slice(0, 300))
      }
      if (uiWin && !uiWin.isDestroyed()) uiWin.webContents.send('mpv:event', ev)
    }
  })
  console.log('[seb] mpv bin=' + mpvBin() + ' wid=' + handleOf(videoWin) +
    ' vwin=' + JSON.stringify(videoWin.getBounds()) + ' visible=' + videoWin.isVisible())
  mpv.start()
  return mpv
}

const demoArg = (() => {
  const a = process.argv.find((x) => x.startsWith('--seb-demo='))
  return a ? a.split('=')[1] : ''
})()

function createUi () {
  uiWin = new BrowserWindow({
    width: 1280,
    height: 800,
    minWidth: 900,
    minHeight: 620,
    backgroundColor: '#0D0D0F',
    title: 'SeB',
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      additionalArguments: demoArg ? ['--seb-demo=' + demoArg] : []
    }
  })
  uiWin.setMenuBarVisibility(false)
  uiWin.loadFile(path.join(__dirname, 'renderer', 'index.html'))
  uiWin.on('resize', () => { if (videoVisible && videoWin) uiWin.webContents.send('ui:relayout') })
  // The video window is a separate native window: it must follow the
  // UI window when it moves, or it stays where the screen used to be.
  uiWin.on('move', () => { if (videoVisible) placeVideo(lastRect) })
  uiWin.on('maximize', () => { if (videoVisible) setTimeout(() => placeVideo(lastRect), 60) })
  uiWin.on('unmaximize', () => { if (videoVisible) setTimeout(() => placeVideo(lastRect), 60) })
  uiWin.on('enter-full-screen', () => { if (videoVisible) setTimeout(() => placeVideo(lastRect), 60) })
  uiWin.on('closed', () => { if (mpv) mpv.stop(); uiWin = null })
}

ipcMain.handle('ui:list-library', () => {
  const root = libraryRoot()
  const items = scan(root, 2)
    .sort((a, b) => b.mtime - a.mtime)
    .slice(0, 60)
  return { root, items }
})

ipcMain.handle('ui:pick-video', async () => {
  const r = await dialog.showOpenDialog(uiWin, {
    properties: ['openFile'],
    filters: [{ name: 'Video', extensions: VIDEO_EXT.map((e) => e.slice(1)) }]
  })
  return r.canceled ? null : r.filePaths[0]
})

ipcMain.handle('video:rect', (_e, rect) => {
  lastRect = rect
  placeVideo(rect)
  return true
})

ipcMain.handle('video:open', (_e, file) => {
  const m = startMpv()
  placeVideo(lastRect)
  setTimeout(() => placeVideo(lastRect), 120)
  m.load(file) // queued inside Mpv until the IPC is up
  return true
})

ipcMain.handle('video:close', () => {
  if (mpv) { mpv.stop(); mpv = null }
  if (videoWin) { videoWin.hide() }
  videoVisible = false
  return true
})

ipcMain.handle('video:cmd', (_e, args) => {
  if (mpv && mpv.ready) mpv.cmd(...args)
  return true
})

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
      const sources = await desktopCapturer.getSources({
        types: ['screen'], thumbnailSize: { width: 1280, height: 800 }
      })
      if (!sources.length) { console.log('SHOT: no screen source'); return }
      fs.writeFileSync(out, sources[0].thumbnail.toPNG())
      console.log('SHOT: ' + out)
    } catch (e) { console.log('SHOT FAILED: ' + e.message) }
  }, delay)
}
app.on('window-all-closed', () => { if (mpv) mpv.stop(); app.quit() })

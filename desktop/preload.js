'use strict'
const { contextBridge, ipcRenderer, webUtils } = require('electron')

const demoArg = process.argv.find((a) => a.startsWith('--seb-demo='))

contextBridge.exposeInMainWorld('seb', {
  demo: demoArg ? demoArg.split('=')[1] : '',
  platform: process.platform,
  // Real answers, not placeholders: each one names something this shell can do.
  capabilities: {
    hevc: true,
    audioTracks: true,
    embeddedSubs: true,
    subtitleFiles: true,
    folderPicker: true,
    downloads: true,
    resume: true,
    sync: true,
    windowPin: true,
    torrent: false
  },
  version: () => ipcRenderer.invoke('app:version'),
  openExternal: (url) => ipcRenderer.invoke('app:open-external', url),
  pickVideo: () => ipcRenderer.invoke('ui:pick-video'),
  pickFolder: () => ipcRenderer.invoke('ui:pick-folder'),
  pickAny: () => ipcRenderer.invoke('ui:pick-any'),
  saveBackup: (text) => ipcRenderer.invoke('ui:save-backup', text),
  readText: (file) => ipcRenderer.invoke('ui:read-text', file),
  fetchText: (url) => ipcRenderer.invoke('net:fetch-text', url),
  pickSubtitle: () => ipcRenderer.invoke('ui:pick-subtitle'),
  setFullscreen: () => ipcRenderer.invoke('ui:fullscreen'),
  listLibrary: () => ipcRenderer.invoke('ui:list-library'),
  thumb: (file) => ipcRenderer.invoke('ui:thumb', file),
  openVideo: (file) => ipcRenderer.invoke('video:open', file),
  closeVideo: () => ipcRenderer.invoke('video:close'),
  setVideoRect: (rect) => ipcRenderer.invoke('video:rect', rect),
  setVideoVisible: (on) => ipcRenderer.invoke('video:visible', on),
  docBytes: (file) => ipcRenderer.invoke('doc:bytes', file),
  dlStatus: () => ipcRenderer.invoke('dl:status'),
  dlInstall: () => ipcRenderer.invoke('dl:install'),
  dlProbe: (url) => ipcRenderer.invoke('dl:probe', url),
  dlStart: (opts) => ipcRenderer.invoke('dl:start', opts),
  dlCancel: (id) => ipcRenderer.invoke('dl:cancel', id),
  dlList: () => ipcRenderer.invoke('dl:list'),
  dlReveal: () => ipcRenderer.invoke('dl:reveal'),
  onDl: (cb) => ipcRenderer.on('dl:event', (_e, ev) => cb(ev)),
  shotPath: () => ipcRenderer.invoke('ui:shot-path'),
  pin: () => ipcRenderer.invoke('ui:pin'),
  listDir: (dir) => ipcRenderer.invoke('ui:list-dir', dir),
  pathForFile: (f) => { try { return webUtils.getPathForFile(f) } catch (_) { return '' } },
  cmd: (...args) => ipcRenderer.invoke('video:cmd', args),
  request: (...args) => ipcRenderer.invoke('video:request', args),
  resumeGet: (file) => ipcRenderer.invoke('resume:get', file),
  resumeSet: (file, pos, dur) => ipcRenderer.invoke('resume:set', file, pos, dur),
  resumeClear: (file) => ipcRenderer.invoke('resume:clear', file),
  resumeAll: () => ipcRenderer.invoke('resume:all'),
  onMpv: (cb) => ipcRenderer.on('mpv:event', (_e, ev) => cb(ev)),
  onRelayout: (cb) => ipcRenderer.on('ui:relayout', () => cb())
})

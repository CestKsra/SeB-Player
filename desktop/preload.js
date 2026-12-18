'use strict'
const { contextBridge, ipcRenderer } = require('electron')

const demoArg = process.argv.find((a) => a.startsWith('--seb-demo='))

contextBridge.exposeInMainWorld('seb', {
  demo: demoArg ? demoArg.split('=')[1] : '',
  platform: process.platform,
  pickVideo: () => ipcRenderer.invoke('ui:pick-video'),
  pickSubtitle: () => ipcRenderer.invoke('ui:pick-subtitle'),
  setFullscreen: () => ipcRenderer.invoke('ui:fullscreen'),
  listLibrary: () => ipcRenderer.invoke('ui:list-library'),
  openVideo: (file) => ipcRenderer.invoke('video:open', file),
  closeVideo: () => ipcRenderer.invoke('video:close'),
  setVideoRect: (rect) => ipcRenderer.invoke('video:rect', rect),
  setVideoVisible: (on) => ipcRenderer.invoke('video:visible', on),
  docBytes: (file) => ipcRenderer.invoke('doc:bytes', file),
  cmd: (...args) => ipcRenderer.invoke('video:cmd', args),
  request: (...args) => ipcRenderer.invoke('video:request', args),
  resumeGet: (file) => ipcRenderer.invoke('resume:get', file),
  resumeSet: (file, pos, dur) => ipcRenderer.invoke('resume:set', file, pos, dur),
  resumeClear: (file) => ipcRenderer.invoke('resume:clear', file),
  resumeAll: () => ipcRenderer.invoke('resume:all'),
  onMpv: (cb) => ipcRenderer.on('mpv:event', (_e, ev) => cb(ev)),
  onRelayout: (cb) => ipcRenderer.on('ui:relayout', () => cb())
})

'use strict'
const { contextBridge, ipcRenderer } = require('electron')

const demoArg = process.argv.find((a) => a.startsWith('--seb-demo='))

contextBridge.exposeInMainWorld('seb', {
  demo: demoArg ? demoArg.split('=')[1] : '',
  platform: process.platform,
  pickVideo: () => ipcRenderer.invoke('ui:pick-video'),
  listLibrary: () => ipcRenderer.invoke('ui:list-library'),
  openVideo: (file) => ipcRenderer.invoke('video:open', file),
  closeVideo: () => ipcRenderer.invoke('video:close'),
  setVideoRect: (rect) => ipcRenderer.invoke('video:rect', rect),
  cmd: (...args) => ipcRenderer.invoke('video:cmd', args),
  onMpv: (cb) => ipcRenderer.on('mpv:event', (_e, ev) => cb(ev)),
  onRelayout: (cb) => ipcRenderer.on('ui:relayout', () => cb())
})

'use strict'
// mpv engine: one mpv process per playback session, video drawn into the
// handle of the video window, control over mpv's JSON IPC.
//
// PLATFORM DELTA, kept in one place on purpose: the IPC endpoint is a named
// pipe on Windows and a unix socket everywhere else (see socketPath below).
// That is the only platform-specific code in the engine.
// UNTESTED ON WINDOWS: this build has only been executed on Linux. The pipe
// name form is the one mpv documents for Windows; it has not been measured
// here, so treat "works on Windows" as unproven until someone runs it there.
const { spawn } = require('child_process')
const net = require('net')
const os = require('os')
const path = require('path')
const fs = require('fs')

const PROPS = [
  [1, 'time-pos'],
  [2, 'duration'],
  [3, 'pause'],
  [4, 'volume'],
  [5, 'mute'],
  [6, 'speed'],
  [7, 'track-list'],
  [8, 'sid'],
  [9, 'aid'],
  [10, 'sub-visibility'],
  [11, 'eof-reached']
]

class Mpv {
  constructor (opts) {
    this.bin = opts.bin
    this.logFile = opts.logFile || ''
    this.wid = opts.wid
    this.onEvent = opts.onEvent || (() => {})
    this.proc = null
    this.sock = null
    this.ready = false
    this.seq = 0
    this.pending = new Map()
    this.observed = new Map()
    this.queuedLoad = null
    // Unique per instance: a restart inside one app run must not reuse the
    // socket that the dying mpv process still holds.
    Mpv.instances = (Mpv.instances || 0) + 1
    const tag = process.pid + '-' + Mpv.instances
    this.socketPath = process.platform === 'win32'
      ? '\\\\.\\pipe\\seb-mpv-' + tag
      : path.join(os.tmpdir(), 'seb-mpv-' + tag + '.sock')
  }

  start () {
    if (this.proc) return
    if (process.platform !== 'win32' && fs.existsSync(this.socketPath)) {
      try { fs.unlinkSync(this.socketPath) } catch (_) {}
    }
    const args = [
      '--idle=yes',
      '--no-terminal',
      '--msg-level=all=warn',
      '--input-ipc-server=' + this.socketPath,
      '--vo=' + (process.env.SEB_MPV_VO || (process.platform==='win32' ? 'gpu-next,gpu' : 'gpu')),
      '--hwdec=' + (process.env.SEB_MPV_HWDEC || 'auto-safe'),
      '--keep-open=no',
      '--no-osc',
      '--title=SeB',
      '--no-input-default-bindings',
      '--osd-level=0',
      '--osd-duration=0',
      '--no-osd-bar',
      '--osd-playing-msg=',
      '--volume=100',
      '--volume-max=130',
      '--aid=auto',
      '--sid=auto',
      '--sub-auto=exact',
      // Arabic first, then English: the phone build learned this the hard way
      // (a file whose first track was English silently won), so the desktop
      // states the preference instead of trusting track order.
      '--slang=ar,ara,en,eng',
      '--sub-font-size=30',
      '--sub-border-size=3.2',
      '--sub-shadow-offset=2.6',
      '--sub-blur=0.3',
      // The cue sits on the picture, never in the black bars and never on a
      // filled plate: a thin edge plus a soft shadow is what keeps it readable
      // on a bright sky. sub-use-margins=no is the option that moves it out of
      // the letterbox and over the video.
      '--sub-use-margins=no',
      '--sub-align-y=bottom',
      '--sub-margin-y=30',
      '--sub-margin-x=72',
      '--sub-line-spacing=3',
      '--sub-back-color=#00000000'
    ]
    // One family for every script. Noto Sans and its Arabic, Hebrew, Thai and
    // Devanagari siblings are drawn to sit together at the same weight, so a
    // Hebrew cue and a Latin cue do not look like two different apps. CJK falls
    // through fontconfig to the platform's own CJK sans, which matches in weight.
    const fontDirs = [
      path.join(process.resourcesPath || '', 'fonts'),
      path.join(__dirname, 'resources', 'fonts')
    ]
    const fontDir = fontDirs.find((d) => { try { return fs.statSync(d).isDirectory() } catch (_) { return false } })
    if (fontDir) {
      args.push('--sub-fonts-dir=' + fontDir)
      args.push('--sub-font=Noto Sans')
    }
    if (this.wid) args.push('--wid=' + this.wid)
    if (process.env.SEB_MPV_CTX) args.push('--gpu-context=' + process.env.SEB_MPV_CTX)
    else if (process.platform === 'win32') args.push('--gpu-api=d3d11', '--gpu-context=d3d11')
    if (this.logFile) args.push('--log-file=' + this.logFile)
    this.proc = spawn(this.bin, args, { stdio: ['ignore', 'ignore', 'pipe'] })
    this.proc.stderr.on('data', (d) => this.onEvent({ type: 'stderr', text: String(d).slice(0, 400) }))
    this.proc.on('error', (e) => { this.proc = null; this.ready = false; this.onEvent({ type: 'exit', code: 'spawn failed: ' + (e.code || e.message) }) })
    this.proc.on('exit', (code) => {
      this.proc = null; this.ready = false
      this.onEvent({ type: 'exit', code })
    })
    this._connect(0)
  }

  _connect (attempt) {
    const s = net.connect(this.socketPath)
    s.on('connect', () => {
      this.sock = s; this.ready = true
      for (const [id, name] of PROPS) this._observe(name, id)
      if (this.queuedLoad) { const f = this.queuedLoad; this.queuedLoad = null; this.load(f) }
      this.onEvent({ type: 'ready' })
    })
    s.on('data', (buf) => this._onData(buf))
    s.on('error', () => {
      if (attempt < 60) setTimeout(() => this._connect(attempt + 1), 100)
      else if (!this.ready) this.onEvent({ type: 'exit', code: 'mpv did not answer on its control pipe' })
    })
  }

  _onData (buf) {
    this._buf = (this._buf || '') + String(buf)
    const lines = this._buf.split('\n'); this._buf = lines.pop()
    for (const line of lines) {
      if (!line.trim()) continue
      let msg
      try { msg = JSON.parse(line) } catch (_) { continue }
      if (process.env.SEB_IPC_DEBUG) console.log('[ipc] ' + line.slice(0, 240))
      if (msg.event === 'property-change') {
        const name = this.observed.get(msg.id)
        if (name) this.onEvent({ type: 'prop', name, value: msg.data })
      } else if (msg.event === 'end-file') {
        // reason: eof | stop | quit | error | redirect
        this.onEvent({ type: 'end-file', reason: msg.reason, error: msg.file_error || msg.error || '' })
      } else if (msg.event) {
        this.onEvent({ type: 'mpv', event: msg.event })
      } else if (msg.request_id && this.pending.has(msg.request_id)) {
        const cb = this.pending.get(msg.request_id)
        this.pending.delete(msg.request_id)
        cb(msg)
      }
    }
  }

  _observe (name, id) {
    this.observed.set(id, name)
    this.cmd('observe_property', id, name)
  }

  cmd (...args) {
    if (!this.ready || !this.sock) return null
    const requestId = ++this.seq
    this.sock.write(JSON.stringify({ command: args, request_id: requestId }) + '\n')
    return requestId
  }

  // Promise form, for commands whose answer matters (track lists, errors).
  request (...args) {
    return new Promise((resolve) => {
      if (!this.ready || !this.sock) return resolve({ error: 'mpv not ready' })
      const requestId = ++this.seq
      let done = false
      this.pending.set(requestId, (msg) => { done = true; resolve(msg) })
      this.sock.write(JSON.stringify({ command: args, request_id: requestId }) + '\n')
      setTimeout(() => {
        if (done) return
        this.pending.delete(requestId)
        resolve({ error: 'timeout' })
      }, 5000)
    })
  }

  load (file) {
    // Never drop a load because mpv was still starting: queue it and
    // flush on ready. A 600ms guess was the old behaviour and it lost
    // the file whenever mpv took longer.
    if (!this.ready) { this.queuedLoad = file; return }
    console.log('[mpv] loadfile ' + file)
    this.request('loadfile', file, 'replace').then((r) => console.log('[mpv] loadfile reply ' + JSON.stringify(r).slice(0, 300)))
    this.cmd('set_property', 'pause', false)
  }

  stop () {
    if (!this.proc) return
    try { this.cmd('quit') } catch (_) {}
    setTimeout(() => { if (this.proc) { try { this.proc.kill() } catch (_) {} } }, 400)
  }
}

module.exports = Mpv

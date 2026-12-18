'use strict'
// mpv engine: one mpv process per playback session, video drawn into
// the handle of the video window, control over mpv's JSON IPC.
const { spawn } = require('child_process')
const net = require('net')
const os = require('os')
const path = require('path')
const fs = require('fs')

class Mpv {
  constructor (opts) {
    this.bin = opts.bin
    this.wid = opts.wid
    this.onEvent = opts.onEvent || (() => {})
    this.proc = null
    this.sock = null
    this.ready = false
    this.seq = 0
    this.pending = new Map()
    this.observed = new Map()
    this.queuedLoad = null
    this.socketPath = process.platform === 'win32'
      ? '\\\\.\\pipe\\seb-mpv-' + process.pid
      : path.join(os.tmpdir(), 'seb-mpv-' + process.pid + '.sock')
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
      '--vo=' + (process.env.SEB_MPV_VO || 'gpu'),
      '--hwdec=no',
      '--keep-open=no',
      '--no-osc',
      '--title=SeB',
      '--no-input-default-bindings',
      '--osd-level=0',
      '--osd-duration=0',
      '--no-osd-bar',
      '--osd-playing-msg=',
      '--volume=100'
    ]
    if (this.wid) args.push('--wid=' + this.wid)
    if (process.env.SEB_MPV_CTX) args.push('--gpu-context=' + process.env.SEB_MPV_CTX)
    this.proc = spawn(this.bin, args, { stdio: ['ignore', 'ignore', 'pipe'] })
    this.proc.stderr.on('data', (d) => this.onEvent({ type: 'stderr', text: String(d).slice(0, 400) }))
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
      this._observe('time-pos', 1)
      this._observe('duration', 2)
      this._observe('pause', 3)
      if (this.queuedLoad) { const f = this.queuedLoad; this.queuedLoad = null; this.load(f) }
      this.onEvent({ type: 'ready' })
    })
    s.on('data', (buf) => this._onData(buf))
    s.on('error', () => {
      if (attempt < 40) setTimeout(() => this._connect(attempt + 1), 100)
    })
  }

  _onData (buf) {
    for (const line of String(buf).split('\n')) {
      if (!line.trim()) continue
      let msg
      try { msg = JSON.parse(line) } catch (_) { continue }
      if (msg.event === 'property-change') {
        const name = this.observed.get(msg.id)
        if (name) this.onEvent({ type: 'prop', name, value: msg.data })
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
    if (!this.ready || !this.sock) return
    const requestId = ++this.seq
    this.sock.write(JSON.stringify({ command: args, request_id: requestId }) + '\n')
    return requestId
  }

  load (file) {
    // Never drop a load because mpv was still starting: queue it and
    // flush on ready. A 600ms guess was the old behaviour and it lost
    // the file whenever mpv took longer.
    if (!this.ready) { this.queuedLoad = file; return }
    this.cmd('loadfile', file, 'replace')
    this.cmd('set', 'pause', false)
  }

  stop () {
    if (!this.proc) return
    try { this.cmd('quit') } catch (_) {}
    setTimeout(() => { if (this.proc) { try { this.proc.kill() } catch (_) {} } }, 400)
  }
}

module.exports = Mpv

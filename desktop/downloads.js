'use strict'
// Downloads sidecar.
//
// yt-dlp is a separate program, not a native module: the app looks for it
// beside itself, in its own data folder, or fetches the official release on
// request. Nothing here compiles, so the Windows zip still builds on Linux CI.
const { spawn } = require('child_process')
const path = require('path')
const fs = require('fs')

const RELEASE = {
  win32: 'https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp.exe',
  linux: 'https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp_linux',
  darwin: 'https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp_macos'
}

let binCache = ''
let ffmpegCache

function binName () {
  return process.platform === 'win32' ? 'yt-dlp.exe' : 'yt-dlp'
}

function ffmpegName () {
  return process.platform === 'win32' ? 'ffmpeg.exe' : 'ffmpeg'
}

function resourcesBin (app) {
  return path.join(process.resourcesPath || path.join(__dirname, '..'), 'bin')
}

function binPath (app) {
  if (binCache) return binCache
  const env = process.env.SEB_YTDLP
  if (env && fs.existsSync(env)) return (binCache = env)
  const spots = [
    path.join(resourcesBin(app), binName()),
    path.join(app.getPath('userData'), 'bin', binName())
  ]
  for (const p of spots) if (fs.existsSync(p)) return (binCache = p)
  return ''
}

// ffmpeg is optional: with it, separate video and audio tracks can be merged
// into one file. Without it, downloads stay single-file. We never bundle it.
function ffmpegPath (app) {
  if (ffmpegCache !== undefined) return ffmpegCache
  const env = process.env.SEB_FFMPEG
  if (env && fs.existsSync(env)) return (ffmpegCache = env)
  const spots = [
    path.join(resourcesBin(app), ffmpegName()),
    path.join(app.getPath('userData'), 'bin', ffmpegName()),
    path.join(process.resourcesPath || '', 'mpv', ffmpegName())
  ]
  for (const p of spots) if (fs.existsSync(p)) return (ffmpegCache = p)
  for (const dir of String(process.env.PATH || '').split(path.delimiter)) {
    if (!dir) continue
    const p = path.join(dir, ffmpegName())
    if (fs.existsSync(p)) return (ffmpegCache = p)
  }
  return (ffmpegCache = '')
}

async function install (app, onProgress) {
  const url = RELEASE[process.platform]
  if (!url) throw new Error('no downloader build for ' + process.platform)
  const dir = path.join(app.getPath('userData'), 'bin')
  fs.mkdirSync(dir, { recursive: true })
  const dest = path.join(dir, binName())
  const tmp = dest + '.part'
  const res = await fetch(url, { redirect: 'follow' })
  if (!res.ok) throw new Error('the downloader could not be fetched (HTTP ' + res.status + ')')
  const total = Number(res.headers.get('content-length') || 0)
  const chunks = []
  let got = 0
  for await (const c of res.body) {
    chunks.push(c)
    got += c.length
    if (onProgress) onProgress(got, total)
  }
  fs.writeFileSync(tmp, Buffer.concat(chunks))
  if (process.platform !== 'win32') fs.chmodSync(tmp, 0o755)
  fs.renameSync(tmp, dest)
  binCache = ''
  return dest
}

function run (bin, args, onLine) {
  return new Promise((resolve, reject) => {
    const p = spawn(bin, args, { windowsHide: true })
    let out = ''
    let err = ''
    const feed = (buf, isErr) => {
      const s = buf.toString()
      if (isErr) err += s
      else out += s
      if (onLine) for (const line of s.split(/\r?\n/)) if (line) onLine(line)
    }
    p.stdout.on('data', (b) => feed(b, false))
    p.stderr.on('data', (b) => feed(b, true))
    p.on('error', reject)
    p.on('close', (code) => resolve({ code, out, err }))
    run.last = p
  })
}

// A link the downloader can read, with the facts a person needs before
// committing to a file: what it is, how long, who made it, how big.
async function probe (app, url) {
  if (!/^https?:\/\//i.test(String(url||''))) throw new Error('only http(s) links can be downloaded')
  const bin = binPath(app)
  if (!bin) throw new Error('the downloader is not installed yet')
  const r = await run(bin, ['-J', '--no-playlist', '--no-warnings', '--no-call-home', '--', url])
  if (r.code !== 0) {
    const msg = (r.err.split('\n').filter(Boolean).pop() || 'this link could not be read').replace(/^ERROR:\s*/, '')
    throw new Error(msg)
  }
  let j
  try { j = JSON.parse(r.out) } catch (_) { throw new Error('the downloader sent back something unreadable') }
  const formats = Array.isArray(j.formats) ? j.formats : []
  const heights = [...new Set(formats.map((f) => f.height).filter(Boolean))].sort((a, b) => b - a)
  return {
    url,
    title: j.title || j.id || url,
    uploader: j.uploader || j.channel || '',
    duration: j.duration || 0,
    thumbnail: j.thumbnail || '',
    extractor: j.extractor_key || j.extractor || '',
    live: !!j.is_live,
    heights: heights.slice(0, 6),
    merged: !!ffmpegPath(app)
  }
}

// MP4 first, never MP4 only: prefer an MP4 video track + M4A audio (merged
// into an .mp4 by --merge-output-format in start()), then a single-file MP4,
// then any merged pair / any single file. The any-codec fallback matters
// because 2K/4K is often only offered as WebM/VP9/AV1; caging the selector
// to MP4 would silently cap those downloads at 1080p. Height variants keep
// the same preference order inside the height cap. Without ffmpeg there is
// nothing to merge with, so those stay single-file (MP4 preferred).
function selector (quality, merged) {
  const h = Number(quality)
  if (quality === 'audio') return 'ba[ext=m4a]/ba'
  if (h && merged) return `bv*[ext=mp4][height<=${h}]+ba[ext=m4a]/b[ext=mp4][height<=${h}]/bv*[height<=${h}]+ba/b[height<=${h}]/b`
  if (h) return `b[ext=mp4][height<=${h}]/b[height<=${h}]/b`
  if (merged) return 'bv*[ext=mp4]+ba[ext=m4a]/b[ext=mp4]/bv*+ba/b'
  return 'b[ext=mp4]/b'
}

const PROGRESS = /^\[download\]\s+([\d.]+)%\s+of\s+~?\s*(\S+)(?:\s+at\s+(\S+))?(?:\s+ETA\s+(\S+))?/

function start (app, job, onEvent) {
  if (!/^https?:\/\//i.test(String(job.url||''))) return onEvent({ type: 'error', id: job.id, message: 'only http(s) links can be downloaded' })
  const bin = binPath(app)
  if (!bin) return onEvent({ type: 'error', id: job.id, message: 'the downloader is not installed yet' })
  const merged = !!ffmpegPath(app)
  const dir = job.dir
  fs.mkdirSync(dir, { recursive: true })
  const args = [
    '--no-playlist', '--newline', '--no-warnings', '--no-call-home',
    '--restrict-filenames',
    '-f', selector(job.quality, merged)
  ]
  if (merged) args.push('--ffmpeg-location', ffmpegPath(app))
  if (merged && job.quality !== 'audio') args.push('--merge-output-format', 'mp4')
  args.push('-o', path.join(dir, '%(title).120B [%(id)s].%(ext)s'), '--', job.url)
  onEvent({ type: 'start', id: job.id })
  const child = spawn(bin, args, { windowsHide: true })
  job.child = child
  let file = ''
  let already = false
  const line = (raw) => {
    const l = raw.trim()
    // A file that is already in the folder is the same good outcome, said
    // plainly, not a failure.
    const dup = /^\[download\]\s+(.+?)\s+has already been downloaded/.exec(l)
    if (dup) {
      already = true
      file = dup[1]
      onEvent({ type: 'file', id: job.id, file })
      return
    }
    const p = PROGRESS.exec(l)
    if (p) return onEvent({ type: 'progress', id: job.id, percent: Number(p[1]), size: p[2], speed: p[3] || '', eta: p[4] || '' })
    if (/^\[download\] Destination:/.test(l)) { file = l.replace(/^\[download\] Destination:\s*/, ''); onEvent({ type: 'file', id: job.id, file }) }
    if (/^\[Merger\] Merging formats into/.test(l)) { file = l.replace(/^\[Merger\] Merging formats into\s*"?/, '').replace(/"$/, ''); onEvent({ type: 'file', id: job.id, file }) }
    if (/^\[download\] 100% of/.test(l)) onEvent({ type: 'progress', id: job.id, percent: 100, size: '', speed: '', eta: '' })
  }
  child.stdout.on('data', (b) => b.toString().split(/\r?\n/).forEach(line))
  child.stderr.on('data', (b) => b.toString().split(/\r?\n/).forEach(line))
  child.on('error', (e) => onEvent({ type: 'error', id: job.id, message: e.message }))
  child.on('close', (code) => {
    job.child = null
    if (code === 0 || already) onEvent({ type: 'done', id: job.id, file, already })
    else onEvent({ type: 'error', id: job.id, message: 'the download stopped (exit ' + code + ')' })
  })
  return child
}

module.exports = { binPath, ffmpegPath, install, probe, start, binName, selector }

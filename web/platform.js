'use strict';
// One platform object, two shells.
//
// The desktop shell injects window.seb from preload.js (mpv over JSON IPC).
// In a browser there is no preload, so this file builds the same object on
// top of an HTML5 <video> element. app.js never knows which one it got.
//
// What the browser cannot do, and says so instead of hiding it:
//   - HEVC / Main10: no decoder in Chrome or Firefox. The player reports it.
//   - Audio track selection: no API in Chrome/Firefox (Safari has one).
//   - Embedded subtitle tracks: same limitation.
//   - .ass / .ssa subtitles: only WebVTT renders, so .srt is converted and
//     .ass is refused with a message.
//   - Folder scan: needs one click (File System Access API), or a multi-file
//     picker where that API does not exist.
//   - Downloads: yt-dlp is a desktop sidecar, so the web build says so.
;(function () {
  if (window.seb) return // desktop shell already provided it

  const listeners = []
  const emit = (ev) => { for (const cb of listeners) { try { cb(ev) } catch (e) { console.error(e) } } }

  let video = document.getElementById('webvideo')
  const supported = {
    hevc: false,
    audioTracks: false,
    embeddedSubs: false,
    folderPicker: typeof window.showDirectoryPicker === 'function',
    downloads: false
  }
  // HEVC capability probe: Chrome answers "probably"/"maybe" only when the
  // platform has a hardware decoder for it.
  try {
    const v = document.createElement('video')
    supported.hevc = !!(v.canPlayType('video/mp4; codecs="hvc1.1.6.L93.B0"') ||
      v.canPlayType('video/mp4; codecs="hev1.1.6.L93.B0"'))
  } catch (_) {}

  const RESUME_KEY = 'seb.resume.v1'
  const readResume = () => {
    try { return JSON.parse(localStorage.getItem(RESUME_KEY) || '{}') } catch (_) { return {} }
  }
  const writeResume = (d) => {
    try { localStorage.setItem(RESUME_KEY, JSON.stringify(d)) } catch (_) {}
  }

  const current = { key: '', url: '', name: '', duration: 0, subs: [] }

  function prop (name, value) { emit({ type: 'prop', name, value }) }

  // A <video> element that ever failed to load keeps Chromium's broken-media
  // badge painted inside its own box for the rest of its life, even after a
  // good source starts playing. Open every file on a brand-new element, so no
  // failed state can survive into a playing picture.
  function rebuildVideo (url) {
    if (!video) return null
    const n = document.createElement('video')
    n.id = 'webvideo'
    n.setAttribute('playsinline', '')
    n.setAttribute('preload', 'metadata')
    n.volume = video.volume
    n.muted = video.muted
    n.playbackRate = video.playbackRate
    n.className = 'seb-ready'
    n.style.cssText = video.style.cssText
    // A <video> that is ever inserted with no source paints Chromium's
    // broken-media placeholder and keeps it for the rest of its life. Give the
    // new element its source before it goes into the document.
    if (url) { n.src = url; n.load() }
    // A subtitle file attached before a rebuild belongs to the file, not to the
    // element that happened to hold it: carry the tracks over and keep the
    // visible one showing, or a track switch would silently drop the cue.
    const wasShowing = video.textTracks && [...video.textTracks].some((t) => t.mode === 'showing')
    for (const tr of [...video.querySelectorAll('track')]) n.appendChild(tr.cloneNode(true))
    video.replaceWith(n)
    if (wasShowing && n.textTracks && n.textTracks[0]) n.textTracks[0].mode = 'showing'
    video = n
    wireVideo()
    return n
  }

  function wireVideo () {
    if (!video) return
    // Chromium paints its own placeholder inside a <video> that has no poster
    // and no painted frame. Keep the surface invisible until a real frame
    // exists, and never leave a black player behind if the file cannot start.
    const hasFrame = () => video.videoWidth > 0 && video.readyState >= 2
    const markReady = () => { if (hasFrame()) video.classList.add('seb-ready') }
    let startTimer = 0
    const armTimer = () => {
      clearTimeout(startTimer)
      startTimer = setTimeout(() => {
        if (hasFrame()) { video.classList.add('seb-ready'); return }
        if (!video.classList.contains('seb-ready') && video.readyState < 2) {
          emit({ type: 'end-file', reason: 'error', error: 'this file did not start playing in the browser' })
        }
      }, 4000)
    }
    video.addEventListener('loadstart', () => { video.classList.remove('seb-ready'); armTimer() })
    video.addEventListener('loadeddata', markReady)
    video.addEventListener('playing', markReady)
    video.addEventListener('timeupdate', markReady)
    video.addEventListener('error', () => { clearTimeout(startTimer); video.classList.remove('seb-ready') })
    video.addEventListener('emptied', () => video.classList.remove('seb-ready'))
    video.addEventListener('loadedmetadata', () => {
      current.duration = video.duration || 0
      prop('duration', current.duration)
      prop('pause', video.paused)
      prop('volume', video.volume * 100)
      prop('mute', video.muted)
      prop('speed', video.playbackRate)
      prop('track-list', trackList())
      prop('sid', current.subs.length ? current.subs[current.subs.length - 1].id : null)
      emit({ type: 'mpv', event: 'file-loaded' })
    })
    video.addEventListener('timeupdate', () => prop('time-pos', video.currentTime))
    video.addEventListener('seeked', () => prop('time-pos', video.currentTime))
    video.addEventListener('play', () => prop('pause', false))
    video.addEventListener('pause', () => prop('pause', true))
    video.addEventListener('volumechange', () => { prop('volume', video.volume * 100); prop('mute', video.muted) })
    video.addEventListener('ratechange', () => prop('speed', video.playbackRate))
    video.addEventListener('ended', () => emit({ type: 'end-file', reason: 'eof', error: '' }))
    video.addEventListener('error', () => {
      const e = video.error
      const map = {
        1: 'the file was aborted',
        2: 'a network error stopped the file',
        3: 'the browser could not decode this file',
        4: 'the file format is not supported by this browser'
      }
      let msg = map[e && e.code] || 'the browser could not play this file'
      if (current.name && /\.(mkv|ts|m2ts|avi|mov)$/i.test(current.name)) {
        msg += ' (this container is often HEVC or a codec the browser has no decoder for)'
      }
      emit({ type: 'end-file', reason: 'error', error: msg })
    })
  }

  function trackList () {
    const list = []
    if (video && video.videoWidth) list.push({ id: 1, type: 'video', codec: '', selected: true })
    if (video && (video.mozHasAudio || video.webkitAudioDecodedByteCount || video.audioTracks)) {
      list.push({ id: 1, type: 'audio', codec: '', selected: true })
    }
    for (const s of current.subs) list.push({ id: s.id, type: 'sub', codec: 'webvtt', external: true, title: s.label, selected: true })
    return list
  }

  function toVtt (text, name) {
    const body = text.replace(/\r/g, '').replace(/^\uFEFF/, '')
    if (/^WEBVTT/.test(body)) return body
    if (/\.(ass|ssa)$/i.test(name || '') || /^\[Script Info\]/m.test(body)) {
      const tc = (t) => { const m=/^(\d+):(\d\d):(\d\d)[.,](\d\d)$/.exec(t.trim()); return m ? m[1].padStart(2,'0')+':'+m[2]+':'+m[3]+'.'+m[4]+'0' : t }
      const out = ['WEBVTT','']
      for (const line of body.split('\n')) {
        if (!/^Dialogue:/i.test(line)) continue
        const parts = line.slice(9).split(',')
        if (parts.length < 10) continue
        const txt = parts.slice(9).join(',').replace(/\{[^}]*\}/g,'').replace(/\\N/g,'\n').replace(/\\h/g,' ').trim()
        if (txt) out.push(tc(parts[1])+' --> '+tc(parts[2]), txt, '')
      }
      return out.join('\n')
    }
    const converted = body.replace(/(\d{1,2}:\d{2}:\d{2}),(\d{3})/g, '$1.$2').replace(/^\d+\s*\n/gm,'')
    return 'WEBVTT\n\n' + converted
  }

  function addSubtitle (name, text) {
    const id = current.subs.length + 1
    const blob = new Blob([toVtt(text, name)], { type: 'text/vtt' })
    const url = URL.createObjectURL(blob)
    const track = document.createElement('track')
    track.kind = 'subtitles'
    track.label = name
    track.src = url
    track.default = true
    track.srclang = /\bar\b|arabic|\.ar\./i.test(name) ? 'ar' : 'en'
    video.appendChild(track)
    // A track appended after playback starts stays hidden until its mode is
    // set explicitly — this was the web subtitles-never-show bug.
    const show = () => { try { track.track.mode = 'showing' } catch (_) {} }
    track.addEventListener('load', show); show(); setTimeout(show, 60)
    current.subs.push({ id, label: name, url, el: track })
    prop('track-list', trackList())
    prop('sid', id)
    return { id, label: name }
  }

  function pickFiles (accept, multiple) {
    return new Promise((resolve) => {
      const input = document.createElement('input')
      input.type = 'file'
      if (accept) input.accept = accept
      input.multiple = !!multiple
      input.onchange = () => resolve([...(input.files || [])])
      input.click()
    })
  }

  const VIDEO_RE = /\.(mp4|m4v|webm|mkv|mov|ogv|avi|ts|m2ts)$/i

  const api = {
    demo: (/^(localhost|127\.|\[::1\])/.test(location.hostname) || location.protocol==='file:') ? (new URLSearchParams(location.search).get('demo') || '') : '',
    demoUrl: (/^(localhost|127\.|\[::1\])/.test(location.hostname) || location.protocol==='file:') ? (new URLSearchParams(location.search).get('url') || '') : '',
    platform: 'web',
    capabilities: supported,

    async listLibrary () {
      // The browser needs one gesture to grant a folder; after that the
      // handle can be reused for the session.
      if (!api._dir) return { root: 'No folder chosen yet — press “Choose folder”', items: [] }
      const items = []
      const kindOf = (n) => /\.(mp3|m4a|aac|flac|wav|ogg|opus|wma|aiff)$/i.test(n) ? 'audio'
        : /\.epub$/i.test(n) ? 'book' : /\.(pdf|txt|md|markdown|rtf)$/i.test(n) ? 'doc'
        : /\.(srt|vtt|ass|ssa|lrc)$/i.test(n) ? 'sub' : VIDEO_RE.test(n) ? 'video' : ''
      const walk = async (dir, depth) => {
        for await (const entry of dir.values()) {
          if (entry.name.startsWith('.')) continue
          if (entry.kind === 'directory' && depth > 0) { await walk(entry, depth-1); continue }
          if (entry.kind !== 'file') continue
          const kind = kindOf(entry.name); if (!kind) continue
          const file = await entry.getFile()
          items.push({ file, name: entry.name, size: file.size, mtime: file.lastModified, kind })
          if (items.length >= 500) return
        }
      }
      await walk(api._dir, 2)
      items.sort((a, b) => b.mtime - a.mtime)
      return { root: api._dir.name, items }
    },

    async chooseFolder () {
      if (!supported.folderPicker) return { ok: false, reason: 'This browser has no folder picker. Use “Open file…” instead.' }
      try {
        api._dir = await window.showDirectoryPicker({ mode: 'read' })
        return { ok: true, name: api._dir.name }
      } catch (e) { return { ok: false, reason: 'Folder not chosen' } }
    },

    async pickVideo () { return api.pickFile('video') },
    async pickFile (kind) {
      const accept = { video:'video/*,.mkv,.ts,.m2ts,.avi,.mov', audio:'audio/*,.mp3,.m4a,.flac,.wav,.ogg,.opus,.aac,.wma,.aiff',
        doc:'.pdf,.txt,.md,.markdown,.rtf', book:'.epub' }[kind] || ''
      const files = await pickFiles(accept, false)
      return files.length ? files[0] : null
    },

    async pickSubtitle () {
      const files = await pickFiles('.srt,.vtt,.ass,.ssa', false)
      return files.length ? files[0] : null
    },

    async setFullscreen () {
      if (document.fullscreenElement) await document.exitFullscreen()
      else await document.documentElement.requestFullscreen()
      return !!document.fullscreenElement
    },

    setVideoRect () { return true }, // the <video> is laid out by the page
    async setVideoVisible (on) { if (video) video.style.visibility = on ? 'visible' : 'hidden'; return !!on },

    async openVideo (file) {
      let url, name, key
      if (typeof file === 'string') {
        url = file
        name = file.split('/').pop().split('?')[0]
        key = 'url:' + file
      } else {
        url = URL.createObjectURL(file)
        name = file.name
        key = 'file:' + file.name + ':' + file.size
      }
      if (current.url) URL.revokeObjectURL(current.url)
      for (const s of current.subs) URL.revokeObjectURL(s.url)
      current.url = url.startsWith('blob:') ? url : ''
      current.name = name
      current.key = key
      current.subs = []
      rebuildVideo(url)
      video.querySelectorAll('track').forEach((t) => t.remove())
      video.play().catch(() => {})
      return true
    },

    async closeVideo () {
      if (!video) return true
      video.pause()
      video.removeAttribute('src')
      video.load()
      return true
    },

    async cmd (...args) {
      if (!video) return true
      const [verb, a, b] = args
      if (verb === 'cycle') {
        if (a === 'pause') video.paused ? video.play() : video.pause()
        else if (a === 'mute') video.muted = !video.muted
        else if (a === 'sid') { const trs=[...video.querySelectorAll('track')]; const cur=trs.findIndex(t=>t.track.mode==='showing'); trs.forEach((t,i)=>{ t.track.mode = i===((cur+1)%(trs.length+1)) ? 'showing' : 'disabled' }) }
        else if (a === 'aid') emit({ type: 'notice', text: 'Audio track switching needs the desktop app' })
        return true
      }
      if (verb === 'seek') {
        const target = a === undefined ? video.currentTime : (args[2] === 'relative' ? video.currentTime + a : a)
        video.currentTime = Math.max(0, Math.min(video.duration || 0, target))
        return true
      }
      if (verb === 'set_property') {
        if (a === 'pause') b ? video.pause() : video.play().catch(() => {})
        else if (a === 'volume') video.volume = Math.max(0, Math.min(1, Number(b) / 100))
        else if (a === 'mute') video.muted = !!b
        else if (a === 'speed') video.playbackRate = Number(b)
        else if (a === 'sid') { [...video.querySelectorAll('track')].forEach((t,i)=>{ t.track.mode = (b==='no'||b==null) ? 'disabled' : (current.subs[i] && current.subs[i].id===b ? 'showing' : 'disabled') }) }
        else if (a === 'aid') emit({ type: 'notice', text: 'Audio track switching needs the desktop app' })
        return true
      }
      return true
    },

    async request (...args) {
      if (args[0] === 'sub-add') {
        const file = args[1]
        if (!file) return { error: 'no file' }

        const text = await file.text()
        const added = addSubtitle(file.name, text)
        return { data: added }
      }
      return { error: 'not supported in the browser' }
    },

    // Podcast feeds: the desktop shell fetches these in its main process
    // (preload fetchText -> net:fetch-text). The browser can only fetch
    // directly, and only feeds that send CORS headers answer; the sync
    // worker in this build exposes /v1/profile only, so there is no feed
    // proxy to fall back to. Say that plainly instead of failing silently.
    // Same contract and limits as desktop: { text } or { error },
    // http(s) only, no local addresses, 12s timeout, 16 MB cap.
    async fetchText (url) {
      let u
      try { u = new URL(String(url || '')) } catch (_) { return { error: 'that does not look like an address' } }
      if (u.protocol !== 'https:' && u.protocol !== 'http:') return { error: 'only http(s) addresses' }
      if (u.protocol === 'http:') {
        return { error: 'plain http feeds are blocked in the browser build — try the https version of that address, or the desktop app' }
      }
      const host = u.hostname.toLowerCase()
      if (host === 'localhost' || host.endsWith('.local') ||
          /^(127\.|10\.|192\.168\.|169\.254\.|0\.)/.test(host) ||
          /^172\.(1[6-9]|2\d|3[01])\./.test(host) || host === '::1' || host === '[::1]') {
        return { error: 'local addresses are not fetched' }
      }
      const CAP = 16 * 1024 * 1024
      const ctrl = typeof AbortController === 'function' ? new AbortController() : null
      const timer = ctrl ? setTimeout(() => ctrl.abort(), 12000) : 0
      try {
        const res = await fetch(u.href, {
          method: 'GET',
          credentials: 'omit',
          redirect: 'follow',
          signal: ctrl ? ctrl.signal : undefined,
          headers: { accept: 'application/rss+xml, application/atom+xml, application/xml, text/xml, */*' }
        })
        if (!res.ok) return { error: 'HTTP ' + res.status }
        const declared = Number(res.headers.get('content-length') || 0)
        if (declared > CAP) return { error: 'feed too large' }
        if (res.body && typeof res.body.getReader === 'function') {
          const reader = res.body.getReader()
          const chunks = []
          let total = 0
          for (;;) {
            const { done, value } = await reader.read()
            if (done) break
            total += value.byteLength
            if (total > CAP) { try { await reader.cancel() } catch (_) {} return { error: 'feed too large' } }
            chunks.push(value)
          }
          const buf = new Uint8Array(total)
          let off = 0
          for (const c of chunks) { buf.set(c, off); off += c.byteLength }
          return { text: new TextDecoder('utf-8').decode(buf) }
        }
        const text = await res.text()
        if (text.length > CAP) return { error: 'feed too large' }
        return { text }
      } catch (e) {
        if (e && e.name === 'AbortError') return { error: 'timed out' }
        // A CORS refusal and a dead host look identical to fetch (TypeError,
        // no status). Name the likely cause and the missing piece.
        return { error: 'the browser could not read it — that feed does not allow cross-origin reads (CORS), or it is unreachable. No feed proxy is configured in this build, so such feeds need the desktop app' }
      } finally {
        if (timer) clearTimeout(timer)
      }
    },

    async resumeGet (file) { const d = readResume(); return d[keyOf(file)] || null },
    async resumeSet (file, pos, dur) {
      const d = readResume(); d[keyOf(file)] = { pos: Math.round(pos || 0), dur: Math.round(dur || 0), at: Date.now() }
      writeResume(d); return true
    },
    async resumeClear (file) { const d = readResume(); delete d[keyOf(file)]; writeResume(d); return true },
    async resumeAll () { return readResume() },

    onMpv (cb) { listeners.push(cb) },
    onRelayout () {},

    // Downloads: yt-dlp runs beside the desktop app. A static page cannot
    // start a program, so the web shell says that in the UI instead of
    // offering a button that quietly does nothing.
    async dlStatus () { return { available: false, platform: 'web', dir: '', merged: false, downloader: '' } },
    async dlInstall () { throw new Error('downloads need the desktop app') },
    async dlProbe () { throw new Error('downloads need the desktop app') },
    async dlStart () { throw new Error('downloads need the desktop app') },
    async dlCancel () { return false },
    async dlList () { return [] },
    async dlReveal () { return '' },
    onDl () {},

    // Web-only extras the shared UI uses when they exist.
    addSubtitleText: (name, text) => addSubtitle(name, text)
  }

  function keyOf (file) {
    if (!file) return ''
    if (typeof file === 'string') return 'url:' + file
    return 'file:' + file.name + ':' + file.size
  }

  wireVideo()
  window.seb = api
})()

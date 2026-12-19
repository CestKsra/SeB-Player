'use strict'
/*
 * SeB Watch Party — Electron MAIN-process helpers (desktop/party-ipc.js).
 * Renderer never gets fs. This module is the only new main-process surface:
 *
 *   party:hash-file     streamed SHA-256 + 256 KiB chunk hashes + Merkle
 *                       root for a host file, with progress + cancel and
 *                       a path+size+mtime cache. Node crypto streams, so
 *                       a multi-GB film is never held in RAM.
 *   party:read-chunk    host transfer source slices (<= 1 MiB per call).
 *   party:store-*       guest download store under userData/watch-party/:
 *                       positional writes into a .part file + bitmap meta
 *                       JSON, finalize renames to a playable path for mpv.
 *
 * Security posture:
 *  - Hash/read only for paths the app already knows: inside an allowed
 *    root (library) or explicitly allowPath()'d by a picker/open handler.
 *    Realpath-checked, so symlinks cannot escape an allowed root.
 *  - Store ids are sanitised; all store files live under one directory;
 *    writes are bounds-checked against the declared size; a finalized
 *    file must match the declared size exactly.
 *  - Nothing here touches mpv.js / the player core. Registration is one
 *    call in main.js (see INTEGRATION.md); preload exposes narrow wrappers.
 *
 * Plain CommonJS so Node tests can drive it with a fake ipcMain.
 */
const fs = require('fs')
const path = require('path')
const crypto = require('crypto')

const CHUNK_BYTES = 256 * 1024
const MAX_READ_BYTES = 1024 * 1024
const MAX_TRANSFER_BYTES = 64 * 1024 * 1024 * 1024

const sha256 = (buf) => crypto.createHash('sha256').update(buf).digest()
function merkleRootHex (chunkHashesHex) {
  if (!chunkHashesHex.length) return sha256(Buffer.alloc(0)).toString('hex')
  let level = chunkHashesHex.map((h) => Buffer.from(h, 'hex'))
  while (level.length > 1) {
    const next = []
    for (let i = 0; i < level.length; i += 2) {
      next.push(sha256(Buffer.concat([level[i], level[i + 1] || level[i]])))
    }
    level = next
  }
  return level[0].toString('hex')
}
function sanitizeId (id) {
  const clean = String(id || '').replace(/[^A-Za-z0-9._-]/g, '_').slice(0, 80)
  if (!clean || clean === '.' || clean === '..') throw new Error('bad_store_id')
  return clean
}
function isPathInside (root, file) {
  const r = path.resolve(root)
  const f = path.resolve(file)
  return f === r || f.startsWith(r + path.sep)
}

// Streamed one-pass hash. fs read chunks do not align to logical chunks,
// so bytes are accumulated into exact chunkBytes pieces before hashing.
async function hashFileStreaming (file, opts) {
  const o = opts || {}
  const chunkBytes = o.chunkBytes || CHUNK_BYTES
  const st = fs.statSync(file)
  if (!st.isFile()) throw new Error('not_a_file')
  const full = crypto.createHash('sha256')
  const chunkHashes = []
  let pending = Buffer.alloc(0)
  let hashed = 0
  const stream = fs.createReadStream(file, { highWaterMark: chunkBytes })
  for await (const data of stream) {
    if (o.signal && o.signal.aborted) {
      stream.destroy()
      throw new Error('aborted')
    }
    pending = pending.length ? Buffer.concat([pending, data]) : data
    while (pending.length >= chunkBytes) {
      const chunk = pending.subarray(0, chunkBytes)
      pending = pending.subarray(chunkBytes)
      full.update(chunk)
      chunkHashes.push(sha256(chunk).toString('hex'))
      hashed += chunk.length
      if (o.onProgress) o.onProgress({ hashedBytes: hashed, sizeBytes: st.size })
    }
  }
  if (pending.length) {
    full.update(pending)
    chunkHashes.push(sha256(pending).toString('hex'))
    hashed += pending.length
    if (o.onProgress) o.onProgress({ hashedBytes: hashed, sizeBytes: st.size })
  }
  if (hashed !== st.size) throw new Error('file_changed_during_hash')
  return { sha256: full.digest('hex'), sizeBytes: st.size,
    mtimeMs: st.mtimeMs, chunkBytes, chunkCount: chunkHashes.length,
    chunkRoot: merkleRootHex(chunkHashes), chunkHashes }
}

function registerPartyIpc (deps) {
  const d = deps || {}
  if (!d.ipcMain || !d.userDataDir) throw new Error('ipcMain and userDataDir required')
  const ipcMain = d.ipcMain
  const storeRoot = path.join(d.userDataDir, 'watch-party')
  const allowedRoots = (d.allowedRoots || []).filter(Boolean)
  const allowedPaths = new Set()
  const hashCache = new Map() // path -> {sizeBytes,mtimeMs,result}
  const hashJobs = new Map()  // id -> AbortController
  const stores = new Map()    // id -> {sizeBytes, partPath, metaPath, finalPath}

  function allowPath (file) {
    try { allowedPaths.add(fs.realpathSync(String(file))) } catch (_) {
      allowedPaths.add(path.resolve(String(file)))
    }
  }
  function assertAllowed (file) {
    const real = fs.realpathSync(String(file)) // throws if missing
    if (allowedPaths.has(real)) return real
    for (const root of allowedRoots) {
      let realRoot
      try { realRoot = fs.realpathSync(root) } catch (_) { continue }
      if (isPathInside(realRoot, real)) return real
    }
    if (d.isPathAllowed && d.isPathAllowed(real)) return real
    throw new Error('path_not_allowed')
  }
  function storePaths (id) {
    const clean = sanitizeId(id)
    return { id: clean,
      partPath: path.join(storeRoot, clean + '.part'),
      metaPath: path.join(storeRoot, clean + '.wp.json'),
      finalPath: path.join(storeRoot, clean + '.film') }
  }
  function loadStore (id) {
    const p = storePaths(id)
    if (stores.has(p.id)) return stores.get(p.id)
    let declared = 0
    try {
      const meta = JSON.parse(fs.readFileSync(p.metaPath, 'utf8'))
      declared = meta.declaredSizeBytes || meta.sizeBytes || 0
    } catch (_) {}
    const rec = { ...p, sizeBytes: declared }
    stores.set(p.id, rec)
    return rec
  }
  function checkSender (event) {
    if (d.isTrustedSender && !d.isTrustedSender(event)) {
      throw new Error('untrusted_sender')
    }
  }

  ipcMain.handle('party:hash-file', async (event, req) => {
    checkSender(event)
    const r = req || {}
    const file = assertAllowed(r.file)
    const st = fs.statSync(file)
    if (!st.isFile()) throw new Error('not_a_file')
    const cached = hashCache.get(file)
    if (cached && cached.sizeBytes === st.size && cached.mtimeMs === st.mtimeMs &&
        cached.chunkBytes === (r.chunkBytes || CHUNK_BYTES)) {
      return { ...cached.result, cached: true }
    }
    const id = sanitizeId(r.id || 'hash')
    const controller = new AbortController()
    hashJobs.set(id, controller)
    try {
      const result = await hashFileStreaming(file, {
        chunkBytes: r.chunkBytes || CHUNK_BYTES,
        signal: controller.signal,
        onProgress: (p) => {
          if (event && event.sender && event.sender.send) {
            event.sender.send('party:hash-progress', { id, ...p })
          }
        }
      })
      hashCache.set(file, { sizeBytes: st.size, mtimeMs: st.mtimeMs,
        chunkBytes: result.chunkBytes, result })
      return { ...result, cached: false }
    } finally { hashJobs.delete(id) }
  })
  ipcMain.handle('party:hash-cancel', (_e, id) => {
    const job = hashJobs.get(sanitizeId(id || 'hash'))
    if (job) job.abort()
    return !!job
  })
  ipcMain.handle('party:read-chunk', async (event, req) => {
    checkSender(event)
    const r = req || {}
    const file = assertAllowed(r.file)
    const offset = Number(r.offset); const length = Number(r.length)
    if (!Number.isSafeInteger(offset) || offset < 0 ||
        !Number.isSafeInteger(length) || length <= 0 || length > MAX_READ_BYTES) {
      throw new Error('bad_read_range')
    }
    const fh = await fs.promises.open(file, 'r')
    try {
      const buf = Buffer.alloc(length)
      const { bytesRead } = await fh.read(buf, 0, length, offset)
      return new Uint8Array(buf.subarray(0, bytesRead))
    } finally { await fh.close() }
  })

  ipcMain.handle('party:store-open', async (event, req) => {
    checkSender(event)
    const r = req || {}
    const sizeBytes = Number(r.sizeBytes)
    if (!Number.isSafeInteger(sizeBytes) || sizeBytes <= 0 ||
        sizeBytes > MAX_TRANSFER_BYTES) throw new Error('bad_size')
    fs.mkdirSync(storeRoot, { recursive: true })
    const rec = loadStore(r.id)
    rec.sizeBytes = sizeBytes
    if (!fs.existsSync(rec.partPath)) {
      // Sparse preallocation: positional writes land at chunk offsets and
      // the bitmap (not file size) says what is actually present.
      const fh = await fs.promises.open(rec.partPath, 'w')
      try { await fh.truncate(sizeBytes) } finally { await fh.close() }
    }
    return { id: rec.id, sizeBytes, existingBytes: fs.statSync(rec.partPath).size }
  })
  ipcMain.handle('party:store-write', async (event, req) => {
    checkSender(event)
    const r = req || {}
    const rec = loadStore(r.id)
    const offset = Number(r.offset)
    const data = Buffer.from(r.data instanceof Uint8Array ? r.data : [])
    if (!rec.sizeBytes) throw new Error('store_not_open')
    if (!Number.isSafeInteger(offset) || offset < 0 ||
        data.length === 0 || data.length > MAX_READ_BYTES ||
        offset + data.length > rec.sizeBytes) throw new Error('bad_write_range')
    const fh = await fs.promises.open(rec.partPath, 'r+')
    try { await fh.write(data, 0, data.length, offset) } finally { await fh.close() }
    return { ok: true }
  })
  ipcMain.handle('party:store-read', async (event, req) => {
    checkSender(event)
    const r = req || {}
    const rec = loadStore(r.id)
    const offset = Number(r.offset); const length = Number(r.length)
    if (!Number.isSafeInteger(offset) || offset < 0 ||
        !Number.isSafeInteger(length) || length <= 0 || length > MAX_READ_BYTES) {
      throw new Error('bad_read_range')
    }
    const fh = await fs.promises.open(rec.partPath, 'r')
    try {
      const buf = Buffer.alloc(length)
      const { bytesRead } = await fh.read(buf, 0, length, offset)
      return new Uint8Array(buf.subarray(0, bytesRead))
    } finally { await fh.close() }
  })
  ipcMain.handle('party:store-meta-get', async (event, id) => {
    checkSender(event)
    const rec = loadStore(id)
    try { return JSON.parse(fs.readFileSync(rec.metaPath, 'utf8')) } catch (_) { return null }
  })
  ipcMain.handle('party:store-meta-set', async (event, req) => {
    checkSender(event)
    const r = req || {}
    const rec = loadStore(r.id)
    fs.mkdirSync(storeRoot, { recursive: true })
    const meta = { ...(r.meta || {}), declaredSizeBytes: rec.sizeBytes }
    const tmp = rec.metaPath + '.tmp'
    fs.writeFileSync(tmp, JSON.stringify(meta))
    fs.renameSync(tmp, rec.metaPath) // atomic-ish: crash never half-writes meta
    return { ok: true }
  })
  ipcMain.handle('party:store-finalize', async (event, id) => {
    checkSender(event)
    const rec = loadStore(id)
    const size = fs.statSync(rec.partPath).size
    if (!rec.sizeBytes || size !== rec.sizeBytes) {
      throw new Error('size_mismatch:' + size + '!=' + rec.sizeBytes)
    }
    // Keep a real container extension so the library scan / mpv treat the
    // finished download like any other film. Whitelist, never raw meta.
    let ext = '.film'
    try {
      const meta = JSON.parse(fs.readFileSync(rec.metaPath, 'utf8'))
      const c = String(meta.container || '').toLowerCase()
      if (['mkv', 'mp4', 'webm', 'mov', 'avi', 'm4v', 'ts'].includes(c)) ext = '.' + c
    } catch (_) {}
    const finalPath = path.join(storeRoot, rec.id + ext)
    fs.renameSync(rec.partPath, finalPath)
    allowPath(finalPath) // mpv / re-hash may open it like any library file
    return { path: finalPath, size }
  })
  ipcMain.handle('party:store-remove', async (event, id) => {
    checkSender(event)
    const rec = loadStore(id)
    for (const p of [rec.partPath, rec.metaPath, rec.finalPath]) {
      try { fs.unlinkSync(p) } catch (_) {}
    }
    try {
      for (const n of fs.readdirSync(storeRoot)) {
        if (n.startsWith(rec.id + '.')) {
          try { fs.unlinkSync(path.join(storeRoot, n)) } catch (_) {}
        }
      }
    } catch (_) {}
    stores.delete(rec.id)
    return { ok: true }
  })
  ipcMain.handle('party:store-list', async (event) => {
    checkSender(event)
    fs.mkdirSync(storeRoot, { recursive: true })
    return fs.readdirSync(storeRoot)
      .filter((n) => n.endsWith('.wp.json'))
      .map((n) => {
        const id = n.slice(0, -'.wp.json'.length)
        let meta = null
        try { meta = JSON.parse(fs.readFileSync(path.join(storeRoot, n), 'utf8')) } catch (_) {}
        return { id, meta }
      })
  })

  // Watch Party settings (Electron): userData/watch-party/settings.json.
  // Whitelisted fields only; renderer never supplies a path.
  const settingsPath = path.join(storeRoot, 'settings.json')
  const SETTING_KEYS = ['name', 'relayUrl', 'defaultMode',
    'controlPermission', 'autoAccept', 'keepFile', 'chat', 'reactions']
  ipcMain.handle('party:settings-get', async (event) => {
    checkSender(event)
    try { return JSON.parse(fs.readFileSync(settingsPath, 'utf8')) }
    catch (_) { return null }
  })
  ipcMain.handle('party:settings-set', async (event, req) => {
    checkSender(event)
    const clean = {}
    for (const k of SETTING_KEYS) {
      if (req && req[k] !== undefined) clean[k] = req[k]
    }
    clean.name = String(clean.name || '').slice(0, 40)
    clean.relayUrl = String(clean.relayUrl || '').slice(0, 200)
    if (!['same-file', 'host-transfer'].includes(clean.defaultMode)) {
      clean.defaultMode = 'same-file'
    }
    if (!['shared', 'host-only'].includes(clean.controlPermission)) {
      clean.controlPermission = 'shared'
    }
    for (const k of ['autoAccept', 'keepFile', 'chat', 'reactions']) {
      clean[k] = !!clean[k]
    }
    fs.mkdirSync(storeRoot, { recursive: true })
    const tmp = settingsPath + '.tmp'
    fs.writeFileSync(tmp, JSON.stringify(clean))
    fs.renameSync(tmp, settingsPath)
    return clean
  })

  return { allowPath, assertAllowed, storeRoot }
}

module.exports = { registerPartyIpc, hashFileStreaming, merkleRootHex,
  sanitizeId, isPathInside, CHUNK_BYTES, MAX_READ_BYTES }

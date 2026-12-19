'use strict'
/*
 * SeB Watch Party — desktop (Electron Windows/Linux) + Web client core.
 *
 * Shehab's chosen shape: sync + transfer, NO screen share. Playback is
 * always a local file on each device. Three ways a guest gets that file:
 *   A. already has it (SHA-256 exact match)  -> only sync/chat travels
 *   B. host-only -> WebRTC DataChannel P2P pre-download (primary)
 *   C. P2P blocked -> encrypted chunk-relay fallback (quota'd, last resort)
 *   D. host-stream -> same encrypted chunks, playhead-priority order,
 *      guest plays after a small buffer via MSE (mp4/webm) instead of
 *      waiting for the whole file; unsupported codec/container falls
 *      back honestly to B/C download-then-play. Still no screen share.
 * Phone can be host or guest too: this module speaks the ONE canonical
 * wire protocol (../PROTOCOL.md) shared by worker/, relay/ and Android:
 * POST /rooms {file} -> {code, hostToken, wsPath}, then
 * ws /rooms/:code/ws + host_attach / join_room / rejoin, then in-room
 * announce_file / ready / sync / heartbeat / chat / reaction /
 * lock_room / time_ping / signal / transfer_offer / transfer_accept /
 * transfer_request / transfer_progress / transfer_complete /
 * transfer_decline + binary chunk frames (core/room.mjs canonical
 * transfer; the legacy bare-ws create_room and JSON chunk_relay frames
 * are gone). Transfer needs the relay deployed with ENABLE_TRANSFER=1;
 * a sync-only relay answers transfer_disabled and the glue surfaces it.
 * Resume: hostToken is persisted from the POST response (room_created
 * cannot echo it — server keeps only its hash), memberToken from every
 * 'joined' (it rotates on rejoin). On socket reconnect the party
 * re-sends host_attach (host) or rejoin (guest) with the newest token.
 * Host-only file: the host offers its file (transfer_offer, core
 * manifest without chunk hashes); the guest accepts with its resume
 * bitmap (transfer_accept) only when it clicks Download. Bytes then
 * travel WebRTC DataChannel first (signaling = canonical signal
 * kind offer/answer/ice; manifest hash pages + subframes on the DC),
 * else the encrypted relay: session control on signal
 * {wp:1,kind:'xfer'}, subframes on chunk_relay, handshake/progress
 * on transfer_accept/transfer_progress/transfer_complete. Core
 * binary chunk frames (Merkle proof header) are also accepted.
 *
 * Transfer invariants (do not weaken):
 *  - 256 KiB logical chunks, SHA-256 per chunk, Merkle root announced in
 *    the room (hostFile.chunkRoot) AND in the transfer manifest header.
 *    A chunk is verified BEFORE it is written; bad chunks are nacked and
 *    re-requested, never written.
 *  - Logical chunks travel as <=64 KiB subframes (SCTP message limits and
 *    the relay's 64 KiB chunk cap both demand it).
 *  - Resume is a chunk bitmap persisted next to the partial file
 *    (OPFS / File System Access / Electron main-process store). On resume
 *    existing chunks can be re-verified; corrupt ones are re-requested.
 *  - Relay fallback is end-to-end AES-256-GCM (key in the invite link
 *    fragment, never sent to the relay). DataChannel is DTLS already;
 *    the same cipher can be layered on if wanted.
 *  - Nothing here touches the player core/render path: playback goes
 *    through sebPlayerAdapter() (mpv on Electron, <video> on Web).
 *
 * Loads as a plain <script> (window.SeBWatchParty) and as CommonJS in
 * Node tests. No dependencies. See INTEGRATION.md for app.js / index.html
 * / main.js / preload / CSP / PWA-bundle wiring, party-ipc.js for the
 * Electron main-process streamed-hash + file-store IPC.
 */
;(function (root, factory) {
  const api = factory()
  if (typeof module !== 'undefined' && module.exports) module.exports = api
  root.SeBWatchParty = api
})(typeof self !== 'undefined' ? self : this, function () {
  const REACTIONS = ['❤️', '😂', '😮', '😢', '🔥', '👏', '🍿', '👍']
  const MAX_CHAT = 500
  const CHUNK_BYTES = 256 * 1024          // logical, hash-verified chunk
  const SUBFRAME_BYTES = 64 * 1024        // max payload per transport frame
  const RELAY_FRAME_CAP = 64 * 1024       // relay chunk_relay decoded cap
  const FRAME_HEADER_BYTES = 20
  const MAX_TRANSFER_BYTES = 64 * 1024 * 1024 * 1024
  const MAX_CHUNKS = 262144               // 64 GiB at 256 KiB
  const HASH_PAGE = 512                   // chunk hashes per manifest page
  const DEFAULT_ICE_SERVERS = [{ urls: 'stun:stun.l.google.com:19302' }]
  const num = (v, d) => (Number.isFinite(Number(v)) ? Number(v) : d)
  const clampStr = (s, n) => String(s == null ? '' : s).slice(0, n)
  const isHex64 = (s) => typeof s === 'string' && /^[0-9a-f]{64}$/.test(s)
  const sleepDefault = (ms) => new Promise((r) => setTimeout(r, ms))

  // ---------- byte helpers (no Buffer / atob assumptions) ----------
  function toBytes (x) {
    if (x instanceof Uint8Array) return x
    if (x instanceof ArrayBuffer) return new Uint8Array(x)
    if (ArrayBuffer.isView(x)) return new Uint8Array(x.buffer, x.byteOffset, x.byteLength)
    if (Array.isArray(x)) return Uint8Array.from(x)
    throw new Error('expected bytes')
  }
  const B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/'
  function bytesToBase64 (bytes) {
    const b = toBytes(bytes); let out = ''
    for (let i = 0; i < b.length; i += 3) {
      const n = (b[i] << 16) | ((b[i + 1] || 0) << 8) | (b[i + 2] || 0)
      out += B64[(n >> 18) & 63] + B64[(n >> 12) & 63] +
        (i + 1 < b.length ? B64[(n >> 6) & 63] : '=') +
        (i + 2 < b.length ? B64[n & 63] : '=')
    }
    return out
  }
  function base64ToBytes (s) {
    const clean = String(s || '').replace(/[^A-Za-z0-9+/=]/g, '')
    const out = []
    for (let i = 0; i < clean.length; i += 4) {
      const a = B64.indexOf(clean[i]); const b = B64.indexOf(clean[i + 1])
      const c = clean[i + 2] === '=' ? -1 : B64.indexOf(clean[i + 2])
      const d = clean[i + 3] === '=' ? -1 : B64.indexOf(clean[i + 3])
      if (a < 0 || b < 0) break
      out.push(((a << 2) | (b >> 4)) & 255)
      if (c >= 0) out.push((((b & 15) << 4) | (c >> 2)) & 255)
      if (d >= 0) out.push((((c & 3) << 6) | d) & 255)
    }
    return Uint8Array.from(out)
  }
  const bytesToBase64Url = (b) => bytesToBase64(b).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
  const base64UrlToBytes = (s) => base64ToBytes(String(s || '').replace(/-/g, '+').replace(/_/g, '/'))
  function bytesToHex (bytes) {
    let out = ''
    for (const b of toBytes(bytes)) out += b.toString(16).padStart(2, '0')
    return out
  }
  function hexToBytes (hex) {
    const out = new Uint8Array(hex.length / 2)
    for (let i = 0; i < out.length; i++) out[i] = parseInt(hex.slice(i * 2, i * 2 + 2), 16)
    return out
  }
  function concatBytes (parts) {
    const list = parts.map(toBytes)
    const out = new Uint8Array(list.reduce((n, p) => n + p.length, 0))
    let off = 0
    for (const p of list) { out.set(p, off); off += p.length }
    return out
  }
  function timingSafeEqualBytes (a, b) {
    const x = toBytes(a); const y = toBytes(b)
    if (x.length !== y.length) return false
    let diff = 0
    for (let i = 0; i < x.length; i++) diff |= x[i] ^ y[i]
    return diff === 0
  }

  // ---------- incremental SHA-256 (pure JS) ----------
  // crypto.subtle.digest is one-shot: hashing a 2 GB film with it means
  // holding the film in RAM. This streams. Desktop should prefer the
  // main-process IPC hash (party-ipc.js, Node crypto); Web uses this via
  // file.stream()/slice reads. Correctness is pinned by test vectors.
  const SHA_K = [
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
    0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
    0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
    0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
    0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
    0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
    0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
    0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2]
  class Sha256 {
    constructor () {
      this.h = [0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a,
        0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19]
      this.buf = new Uint8Array(64); this.bufLen = 0; this.total = 0
      this.w = new Uint32Array(64)
    }
    update (data) {
      const bytes = toBytes(data)
      this.total += bytes.length
      let off = 0
      if (this.bufLen) {
        const take = Math.min(64 - this.bufLen, bytes.length)
        this.buf.set(bytes.subarray(0, take), this.bufLen)
        this.bufLen += take; off = take
        if (this.bufLen === 64) { this._block(this.buf, 0); this.bufLen = 0 }
      }
      while (off + 64 <= bytes.length) { this._block(bytes, off); off += 64 }
      if (off < bytes.length) {
        this.buf.set(bytes.subarray(off), 0); this.bufLen = bytes.length - off
      }
      return this
    }
    _block (b, off) {
      const w = this.w
      for (let i = 0; i < 16; i++) {
        w[i] = (b[off + i * 4] << 24) | (b[off + i * 4 + 1] << 16) |
          (b[off + i * 4 + 2] << 8) | b[off + i * 4 + 3]
      }
      for (let i = 16; i < 64; i++) {
        const x = w[i - 15]; const y = w[i - 2]
        const s0 = ((x >>> 7) | (x << 25)) ^ ((x >>> 18) | (x << 14)) ^ (x >>> 3)
        const s1 = ((y >>> 17) | (y << 15)) ^ ((y >>> 19) | (y << 13)) ^ (y >>> 10)
        w[i] = (w[i - 16] + s0 + w[i - 7] + s1) | 0
      }
      let [a, bb, c, d, e, f, g, h] = this.h
      for (let i = 0; i < 64; i++) {
        const S1 = ((e >>> 6) | (e << 26)) ^ ((e >>> 11) | (e << 21)) ^ ((e >>> 25) | (e << 7))
        const ch = (e & f) ^ (~e & g)
        const t1 = (h + S1 + ch + SHA_K[i] + w[i]) | 0
        const S0 = ((a >>> 2) | (a << 30)) ^ ((a >>> 13) | (a << 19)) ^ ((a >>> 22) | (a << 10))
        const maj = (a & bb) ^ (a & c) ^ (bb & c)
        const t2 = (S0 + maj) | 0
        h = g; g = f; f = e; e = (d + t1) | 0; d = c; c = bb; bb = a; a = (t1 + t2) | 0
      }
      this.h[0] = (this.h[0] + a) | 0; this.h[1] = (this.h[1] + bb) | 0
      this.h[2] = (this.h[2] + c) | 0; this.h[3] = (this.h[3] + d) | 0
      this.h[4] = (this.h[4] + e) | 0; this.h[5] = (this.h[5] + f) | 0
      this.h[6] = (this.h[6] + g) | 0; this.h[7] = (this.h[7] + h) | 0
    }
    digestBytes () {
      const clone = new Sha256()
      clone.h = this.h.slice(); clone.buf.set(this.buf)
      clone.bufLen = this.bufLen; clone.total = this.total
      const bitLenHi = Math.floor(clone.total / 0x20000000)
      const bitLenLo = (clone.total << 3) >>> 0
      const padLen = clone.bufLen < 56 ? 56 - clone.bufLen : 120 - clone.bufLen
      const pad = new Uint8Array(padLen + 8)
      pad[0] = 0x80
      const dv = new DataView(pad.buffer)
      dv.setUint32(padLen, bitLenHi >>> 0); dv.setUint32(padLen + 4, bitLenLo)
      clone.update(pad)
      const out = new Uint8Array(32)
      const odv = new DataView(out.buffer)
      clone.h.forEach((v, i) => odv.setUint32(i * 4, v >>> 0))
      return out
    }
    digestHex () { return bytesToHex(this.digestBytes()) }
  }
  const sha256HexSync = (bytes) => new Sha256().update(bytes).digestHex()
  async function sha256Hex (bytes, hashFn) {
    if (hashFn) return hashFn(toBytes(bytes))
    const subtle = typeof crypto !== 'undefined' && crypto.subtle
    if (subtle) {
      const digest = await subtle.digest('SHA-256', toBytes(bytes))
      return bytesToHex(new Uint8Array(digest))
    }
    return sha256HexSync(bytes)
  }
  // Merkle root over chunk-hash hex list. Same construction as
  // relay/protocol.js merkleRoot() (odd level duplicates its last node).
  function merkleRootSync (chunkHashesHex) {
    if (!chunkHashesHex.length) return sha256HexSync(new Uint8Array(0))
    let level = chunkHashesHex.map(hexToBytes)
    while (level.length > 1) {
      const next = []
      for (let i = 0; i < level.length; i += 2) {
        next.push(new Sha256().update(level[i]).update(level[i + 1] || level[i]).digestBytes())
      }
      level = next
    }
    return bytesToHex(level[0])
  }
  async function merkleRoot (chunkHashesHex, hashFn) {
    if (!hashFn) return merkleRootSync(chunkHashesHex)
    if (!chunkHashesHex.length) return hashFn(new Uint8Array(0))
    let level = chunkHashesHex.slice()
    while (level.length > 1) {
      const next = []
      for (let i = 0; i < level.length; i += 2) {
        next.push(await hashFn(concatBytes([hexToBytes(level[i]),
          hexToBytes(level[i + 1] || level[i])])))
      }
      level = next
    }
    return level[0]
  }

  // Merkle proof (core/transfer.mjs convention: odd node duplicated).
  // Relay-fallback chunks carry a proof instead of the full hash list,
  // which would exceed the 128 KiB control cap for a real film.
  function merkleProofSync (chunkHashesHex, index) {
    if (!Number.isSafeInteger(index) || index < 0 ||
        index >= chunkHashesHex.length) throw new Error('bad_index')
    const proof = []
    let level = chunkHashesHex.slice(); let idx = index
    const parent = (l, r) => bytesToHex(new Sha256()
      .update(hexToBytes(l)).update(hexToBytes(r)).digestBytes())
    while (level.length > 1) {
      const isRight = idx % 2 === 1
      const sib = isRight ? idx - 1 : idx + 1
      proof.push({ hash: level[sib] || level[idx], side: isRight ? 'L' : 'R' })
      const next = []
      for (let i = 0; i < level.length; i += 2) {
        next.push(parent(level[i], level[i + 1] || level[i]))
      }
      level = next; idx = Math.floor(idx / 2)
    }
    return proof
  }
  function verifyMerkleProofSync (leafHex, proof, rootHex) {
    if (!isHex64(leafHex) || !isHex64(rootHex) || !Array.isArray(proof)) return false
    let cur = leafHex
    for (const step of proof) {
      if (!step || !isHex64(step.hash) ||
          (step.side !== 'L' && step.side !== 'R')) return false
      const l = step.side === 'L' ? step.hash : cur
      const r = step.side === 'L' ? cur : step.hash
      cur = bytesToHex(new Sha256().update(hexToBytes(l))
        .update(hexToBytes(r)).digestBytes())
    }
    return timingSafeEqualBytes(hexToBytes(cur), hexToBytes(rootHex))
  }
  // Desktop header <-> core manifest (core/transfer.mjs validateManifest).
  function coreManifestFromHeader (header) {
    return { v: 1, fileSha256: header.sha256, sizeBytes: header.sizeBytes,
      chunkBytes: header.chunkBytes, chunkCount: header.chunkCount,
      merkleRoot: header.chunkRoot }
  }
  function headerFromCoreManifest (m, extra) {
    const e = extra || {}
    return { v: 1, sha256: m.fileSha256, sizeBytes: m.sizeBytes,
      durationSec: e.durationSec, chunkBytes: m.chunkBytes,
      chunkCount: m.chunkCount, chunkRoot: m.merkleRoot,
      container: e.container }
  }

  // ---------- file identity / manifest ----------
  function fileIdentityValid (f) {
    return !!(f && isHex64(f.sha256) && Number.isSafeInteger(f.sizeBytes) &&
      f.sizeBytes > 0 && typeof f.durationSec === 'number' && f.durationSec > 0 &&
      (f.chunkRoot === undefined || isHex64(f.chunkRoot)))
  }
  // Verdicts identical to relay/protocol.js matchVerdict().
  function matchVerdict (hostFile, guestFile) {
    if (!fileIdentityValid(hostFile) || !fileIdentityValid(guestFile)) return 'invalid'
    if (hostFile.sha256 === guestFile.sha256 &&
        hostFile.sizeBytes === guestFile.sizeBytes) return 'exact'
    if (Math.abs(hostFile.durationSec - guestFile.durationSec) <= 2) {
      return 'same-duration-different-file'
    }
    return 'different'
  }
  function chunkCountFor (sizeBytes, chunkBytes) {
    return Math.ceil(sizeBytes / (chunkBytes || CHUNK_BYTES))
  }
  function chunkLengthAt (header, index) {
    const start = index * header.chunkBytes
    return Math.min(header.chunkBytes, header.sizeBytes - start)
  }
  function validateManifestHeader (m, opts) {
    const o = opts || {}
    if (!m || m.v !== 1 || !isHex64(m.sha256) || !isHex64(m.chunkRoot)) return 'bad_manifest'
    if (!Number.isSafeInteger(m.sizeBytes) || m.sizeBytes <= 0 ||
        m.sizeBytes > (o.maxBytes || MAX_TRANSFER_BYTES)) return 'bad_size'
    if (!Number.isSafeInteger(m.chunkBytes) || m.chunkBytes < 1024 ||
        m.chunkBytes > 4 * 1024 * 1024) return 'bad_chunk_bytes'
    if (m.chunkCount !== chunkCountFor(m.sizeBytes, m.chunkBytes) ||
        m.chunkCount > MAX_CHUNKS) return 'bad_chunk_count'
    if (typeof m.durationSec !== 'number' || !(m.durationSec > 0)) return 'bad_duration'
    if (o.expectedRoot && m.chunkRoot !== o.expectedRoot) return 'root_mismatch'
    if (o.expectedSha256 && m.sha256 !== o.expectedSha256) return 'sha_mismatch'
    return null
  }
  function manifestHeader (m) {
    return { v: 1, sha256: m.sha256, sizeBytes: m.sizeBytes,
      durationSec: m.durationSec, chunkBytes: m.chunkBytes,
      chunkCount: m.chunkCount, chunkRoot: m.chunkRoot,
      container: clampStr(m.container || '', 16) || undefined }
  }
  function identityFromManifest (m) {
    return { sha256: m.sha256, sizeBytes: m.sizeBytes,
      durationSec: m.durationSec, chunkRoot: m.chunkRoot }
  }
  // One streaming pass: full-file SHA-256 + per-chunk hashes + Merkle root.
  // source: {size, readSlice(offset,length)->Promise<bytes>} (see sources).
  async function buildManifest (opts) {
    const o = opts || {}
    const source = normalizeSource(o.source)
    const chunkBytes = o.chunkBytes || CHUNK_BYTES
    const sizeBytes = source.size
    if (!Number.isSafeInteger(sizeBytes) || sizeBytes <= 0) throw new Error('bad_size')
    const full = new Sha256()
    const chunkHashes = []
    for (let off = 0; off < sizeBytes; off += chunkBytes) {
      if (o.signal && o.signal.aborted) throw new Error('aborted')
      const len = Math.min(chunkBytes, sizeBytes - off)
      const bytes = toBytes(await source.readSlice(off, len))
      if (bytes.length !== len) throw new Error('short_read')
      full.update(bytes)
      chunkHashes.push(o.hashFn ? await o.hashFn(bytes) : sha256HexSync(bytes))
      if (o.onProgress) o.onProgress({ hashedBytes: off + len, sizeBytes })
    }
    const manifest = { v: 1, sha256: full.digestHex(), sizeBytes,
      durationSec: o.durationSec, chunkBytes,
      chunkCount: chunkHashes.length,
      chunkRoot: await merkleRoot(chunkHashes, o.hashFn),
      container: o.container, chunkHashes }
    const bad = validateManifestHeader(manifest)
    if (bad) throw new Error(bad)
    return manifest
  }
  async function verifyChunk (bytes, expectedHex, hashFn) {
    if (!isHex64(expectedHex)) return false
    const got = hashFn ? await hashFn(toBytes(bytes)) : sha256HexSync(bytes)
    return timingSafeEqualBytes(hexToBytes(got), hexToBytes(expectedHex))
  }

  // ---------- chunk bitmap (resume state) ----------
  function createBitmap (count) {
    const bytes = new Uint8Array(Math.ceil(count / 8))
    const bm = {
      count, bytes,
      has (i) { return i >= 0 && i < count && !!(bytes[i >> 3] & (1 << (i & 7))) },
      set (i, v) {
        if (i < 0 || i >= count) return
        if (v === false) bytes[i >> 3] &= ~(1 << (i & 7))
        else bytes[i >> 3] |= (1 << (i & 7))
      },
      haveCount () {
        let n = 0
        for (let i = 0; i < count; i++) if (bm.has(i)) n++
        return n
      },
      isComplete () { return bm.haveCount() === count },
      missing () {
        const out = []
        for (let i = 0; i < count; i++) if (!bm.has(i)) out.push(i)
        return out
      },
      missingRanges () {
        const out = []; let start = -1
        for (let i = 0; i <= count; i++) {
          const missing = i < count && !bm.has(i)
          if (missing && start < 0) start = i
          if (!missing && start >= 0) { out.push([start, i - 1]); start = -1 }
        }
        return out
      },
      encode () { return bytesToBase64(bytes) },
      merge (other) {
        if (!other || other.count !== count) return false
        for (let i = 0; i < bytes.length; i++) bytes[i] |= other.bytes[i]
        return true
      }
    }
    return bm
  }
  function decodeBitmap (count, b64) {
    const bm = createBitmap(count)
    if (typeof b64 !== 'string' || b64.length > Math.ceil(count / 8) * 2 + 8) return bm
    const raw = base64ToBytes(b64)
    bm.bytes.set(raw.subarray(0, bm.bytes.length))
    // Mask spare bits past count so haveCount/isComplete stay honest.
    const spare = bm.bytes.length * 8 - count
    if (spare > 0) bm.bytes[bm.bytes.length - 1] &= (0xff >> spare)
    return bm
  }
  function haveBytes (header, bitmap) {
    let n = 0
    for (let i = 0; i < header.chunkCount; i++) {
      if (bitmap.has(i)) n += chunkLengthAt(header, i)
    }
    return n
  }

  // ---------- binary chunk frames ----------
  // 20-byte header: magic "WP1\0", ver, flags(bit0=encrypted), reserved16,
  // index u32, subIndex u16, subCount u16, chunkLen u32, then payload.
  function encodeChunkFrame (f) {
    const payload = toBytes(f.payload)
    const out = new Uint8Array(FRAME_HEADER_BYTES + payload.length)
    out.set([0x57, 0x50, 0x31, 0x00, 1, f.encrypted ? 1 : 0], 0)
    const dv = new DataView(out.buffer)
    dv.setUint32(8, f.index); dv.setUint16(12, f.subIndex)
    dv.setUint16(14, f.subCount); dv.setUint32(16, f.chunkLen)
    out.set(payload, FRAME_HEADER_BYTES)
    return out
  }
  function decodeChunkFrame (raw) {
    const b = toBytes(raw)
    if (b.length < FRAME_HEADER_BYTES) return null
    if (b[0] !== 0x57 || b[1] !== 0x50 || b[2] !== 0x31 || b[4] !== 1) return null
    const dv = new DataView(b.buffer, b.byteOffset, b.byteLength)
    const frame = { encrypted: !!(b[5] & 1), index: dv.getUint32(8),
      subIndex: dv.getUint16(12), subCount: dv.getUint16(14),
      chunkLen: dv.getUint32(16), payload: b.subarray(FRAME_HEADER_BYTES) }
    if (frame.subCount < 1 || frame.subCount > 1024 ||
        frame.subIndex >= frame.subCount || frame.chunkLen < 1) return null
    if (frame.payload.length > SUBFRAME_BYTES + 64) return null
    return frame
  }

  // ---------- E2E cipher for the relay fallback ----------
  function randomBytes (n, impl) {
    if (impl) return toBytes(impl(n))
    const out = new Uint8Array(n)
    if (typeof crypto !== 'undefined' && crypto.getRandomValues) {
      crypto.getRandomValues(out); return out
    }
    throw new Error('no secure random source')
  }
  const generateTransferKey = (impl) => randomBytes(32, impl)
  // AES-256-GCM per subframe: random 12-byte nonce prepended, AAD binds
  // room/transfer context + chunk coordinates so frames cannot be
  // replayed into another chunk, room, or file.
  function createAesGcmCipher (opts) {
    const o = opts || {}
    const subtle = o.subtle || (typeof crypto !== 'undefined' && crypto.subtle)
    if (!subtle) throw new Error('WebCrypto unavailable: relay fallback needs it')
    const context = clampStr(o.context || 'seb-watch-party', 128)
    let keyPromise = null
    const key = () => {
      if (!keyPromise) {
        keyPromise = o.cryptoKey ? Promise.resolve(o.cryptoKey)
          : subtle.importKey('raw', toBytes(o.keyBytes), 'AES-GCM', false,
            ['encrypt', 'decrypt'])
      }
      return keyPromise
    }
    const aad = (index, subIndex, chunkLen) =>
      new TextEncoder().encode(`${context}|${index}|${subIndex}|${chunkLen}`)
    return {
      async encryptPayload (plain, index, subIndex, chunkLen) {
        const nonce = randomBytes(12, o.randomBytes)
        const ct = await subtle.encrypt(
          { name: 'AES-GCM', iv: nonce, additionalData: aad(index, subIndex, chunkLen) },
          await key(), toBytes(plain))
        return concatBytes([nonce, new Uint8Array(ct)])
      },
      async decryptPayload (sealed, index, subIndex, chunkLen) {
        const b = toBytes(sealed)
        if (b.length < 12 + 16) throw new Error('sealed_too_short')
        const pt = await subtle.decrypt(
          { name: 'AES-GCM', iv: b.subarray(0, 12),
            additionalData: aad(index, subIndex, chunkLen) },
          await key(), b.subarray(12))
        return new Uint8Array(pt)
      }
    }
  }
  // Invite link: code in ?party= on the WEB APP root (the root always
  // serves the app; a /party/<code> path 404s on hosts without SPA
  // fallback — the relay domain did exactly that), E2E key in the
  // #fragment (never sent to a server). parseInvite still accepts the
  // old /party/<code> and /join/<code> shapes and bare codes, so links
  // minted by older builds / other clients keep working.
  function buildInviteLink (base, code, keyBytes) {
    const clean = String(base || '').replace(/\/+$/, '')
    const frag = keyBytes ? '#k=' + bytesToBase64Url(keyBytes) : ''
    return `${clean}/?party=${encodeURIComponent(code)}${frag}`
  }
  function parseInvite (text) {
    const s = String(text || '').trim()
    const bare = s.toUpperCase().replace(/[^23456789ABCDEFGHJKMNPQRSTUVWXYZ]/g, '')
    let code = null; let keyBytes = null
    const m = s.match(/(?:party|join)[\/=]([23456789ABCDEFGHJKMNPQRSTUVWXYZ]{8})/i)
    if (m) code = m[1].toUpperCase()
    else if (bare.length === 8) code = bare
    const k = s.match(/#k=([A-Za-z0-9_-]+)/)
    if (k) {
      const raw = base64UrlToBytes(k[1])
      if (raw.length === 32) keyBytes = raw
    }
    return code ? { code, keyBytes } : null
  }

  // ---------- sources (host side: where the file bytes come from) ----------
  function blobSource (blob) {
    return { kind: 'blob', size: blob.size,
      async readSlice (offset, length) {
        return new Uint8Array(await blob.slice(offset, offset + length).arrayBuffer())
      } }
  }
  function memorySource (bytes) {
    const b = toBytes(bytes)
    return { kind: 'memory', size: b.length,
      async readSlice (offset, length) { return b.slice(offset, offset + length) } }
  }
  // Electron host: bytes stay in main; renderer pulls slices over IPC
  // (party-ipc.js 'party:read-chunk', path allowlisted there).
  function electronSource (seb, file, size) {
    return { kind: 'electron-ipc', size, file,
      async readSlice (offset, length) {
        return toBytes(await seb.partyReadChunk(file, offset, length))
      } }
  }
  function normalizeSource (source) {
    if (!source) throw new Error('source required')
    if (typeof source.readSlice === 'function' && Number.isSafeInteger(source.size)) return source
    if (typeof source.slice === 'function' && Number.isSafeInteger(source.size)) return blobSource(source)
    if (source instanceof Uint8Array || source instanceof ArrayBuffer) return memorySource(source)
    throw new Error('bad_source')
  }

  // ---------- stores (guest side: where downloaded bytes land) ----------
  // Store contract (all async): writeAt(offset,bytes), readAt(offset,len),
  // saveMeta(obj), loadMeta(), finalize()->{file?,path?,size}, size(),
  // close(), clear(). Meta = {chunkRoot,sha256,sizeBytes,bitmap,updatedAt}.
  function memoryStore () {
    const parts = new Map(); let meta = null; let declared = 0
    return { kind: 'memory',
      async open (sizeBytes) { declared = sizeBytes || declared },
      async writeAt (offset, bytes) { parts.set(offset, toBytes(bytes).slice()) },
      async readAt (offset, length) {
        const out = new Uint8Array(length)
        for (const [off, part] of parts) {
          const start = Math.max(off, offset)
          const end = Math.min(off + part.length, offset + length)
          if (end > start) out.set(part.subarray(start - off, end - off), start - offset)
        }
        return out
      },
      async saveMeta (m) { meta = JSON.parse(JSON.stringify(m)) },
      async loadMeta () { return meta ? JSON.parse(JSON.stringify(meta)) : null },
      async size () { return declared },
      async finalize () {
        const bytes = await this.readAt(0, declared)
        const file = typeof Blob !== 'undefined'
          ? new Blob([bytes], { type: 'video/mp4' }) : null
        return { file, bytes, size: declared }
      },
      async close () {},
      async clear () { parts.clear(); meta = null }
    }
  }
  // Shared OPFS / File System Access store over a FileSystemFileHandle.
  // keepExistingData:true is what makes bitmap resume real: reopening the
  // partial file does not truncate chunks already verified+written.
  function writableHandleStore (handle, opts) {
    const o = opts || {}
    let writable = null; let declared = 0
    const metaStore = o.metaStore || null
    let memoryMeta = null
    async function ensureWritable () {
      if (!writable) writable = await handle.createWritable({ keepExistingData: true })
      return writable
    }
    return { kind: o.kind || 'file-handle', handle,
      async open (sizeBytes) { declared = sizeBytes || declared },
      async writeAt (offset, bytes) {
        const w = await ensureWritable()
        await w.write({ type: 'write', position: offset, data: toBytes(bytes) })
      },
      async readAt (offset, length) {
        if (writable) { await writable.close(); writable = null }
        const file = await handle.getFile()
        return new Uint8Array(await file.slice(offset, offset + length).arrayBuffer())
      },
      async saveMeta (m) {
        memoryMeta = m
        if (metaStore) await metaStore.set(m)
      },
      async loadMeta () {
        if (metaStore) return metaStore.get()
        return memoryMeta
      },
      async size () {
        try { return (await handle.getFile()).size } catch (_) { return declared }
      },
      async finalize () {
        if (writable) { await writable.close(); writable = null }
        const file = await handle.getFile()
        if (declared && file.size !== declared) {
          // Truncate/extend guard: a partial file must never be handed to
          // the player as if complete.
          throw new Error('size_mismatch:' + file.size + '!=' + declared)
        }
        return { file, size: file.size, name: handle.name }
      },
      async close () { if (writable) { await writable.close(); writable = null } },
      async clear () {
        await this.close()
        const w = await handle.createWritable({ keepExistingData: false })
        await w.close()
        if (metaStore) await metaStore.set(null)
        memoryMeta = null
      }
    }
  }
  function jsonMetaHandleStore (metaHandle) {
    return {
      async get () {
        try {
          const f = await metaHandle.getFile()
          return JSON.parse(await f.text())
        } catch (_) { return null }
      },
      async set (m) {
        const w = await metaHandle.createWritable({ keepExistingData: false })
        await w.write(JSON.stringify(m || null))
        await w.close()
      }
    }
  }
  function localStorageMetaStore (key, storage) {
    const ls = storage || (typeof localStorage !== 'undefined' ? localStorage : null)
    return {
      async get () { try { return ls ? JSON.parse(ls.getItem(key)) : null } catch (_) { return null } },
      async set (m) {
        try { if (ls) m ? ls.setItem(key, JSON.stringify(m)) : ls.removeItem(key) } catch (_) {}
      }
    }
  }
  // OPFS: private per-origin storage, no picker, survives reloads -> the
  // web guest's download home. Playback via finalize().file (a File).
  async function openOpfsStore (name, opts) {
    const o = opts || {}
    const root = o.root || (typeof navigator !== 'undefined' && navigator.storage &&
      navigator.storage.getDirectory && await navigator.storage.getDirectory())
    if (!root) throw new Error('opfs_unavailable')
    const safe = clampStr(name || 'watch-party.bin', 120).replace(/[^\w.\- ]/g, '_')
    const handle = await root.getFileHandle(safe, { create: true })
    const metaHandle = await root.getFileHandle(safe + '.wp.json', { create: true })
    const store = writableHandleStore(handle,
      { kind: 'opfs', metaStore: jsonMetaHandleStore(metaHandle) })
    store.remove = async () => {
      await store.close()
      await root.removeEntry(safe).catch(() => {})
      await root.removeEntry(safe + '.wp.json').catch(() => {})
    }
    return store
  }
  async function ensureHandlePermission (handle, mode) {
    if (!handle || typeof handle.queryPermission !== 'function') return true
    const opts = { mode: mode || 'readwrite' }
    if (await handle.queryPermission(opts) === 'granted') return true
    if (typeof handle.requestPermission === 'function') {
      return await handle.requestPermission(opts) === 'granted'
    }
    return false
  }
  // File System Access: user picks the destination (Chromium desktop/web).
  // Meta cannot sit beside an arbitrary user file, so it goes to
  // localStorage keyed by chunkRoot; the bitmap still resumes.
  async function openFileSystemAccessStore (handle, opts) {
    const o = opts || {}
    if (!await ensureHandlePermission(handle, 'readwrite')) {
      throw new Error('permission_denied')
    }
    return writableHandleStore(handle, { kind: 'file-system-access',
      metaStore: o.metaStore || localStorageMetaStore(
        'seb.wp.meta.' + clampStr(o.metaKey || handle.name || 'file', 80), o.storage) })
  }
  async function pickSaveFileStore (opts) {
    const o = opts || {}
    const picker = o.showSaveFilePicker ||
      (typeof window !== 'undefined' && window.showSaveFilePicker)
    if (!picker) throw new Error('file_system_access_unavailable')
    const handle = await picker({ suggestedName: o.suggestedName || 'film.mkv' })
    return openFileSystemAccessStore(handle, o)
  }
  // Electron guest: partial file lives under userData via party-ipc.js;
  // finalize returns a real path mpv can open. Preferred on desktop.
  function electronStore (seb, transferId) {
    let declared = 0
    return { kind: 'electron-ipc', transferId,
      async open (sizeBytes) {
        declared = sizeBytes || declared
        return seb.partyStoreOpen(transferId, declared)
      },
      async writeAt (offset, bytes) {
        await seb.partyStoreWrite(transferId, offset, toBytes(bytes))
      },
      async readAt (offset, length) {
        return toBytes(await seb.partyStoreRead(transferId, offset, length))
      },
      async saveMeta (m) { await seb.partyStoreMetaSet(transferId, m) },
      async loadMeta () { return seb.partyStoreMetaGet(transferId) },
      async size () { return declared },
      async finalize () {
        const r = await seb.partyStoreFinalize(transferId)
        return { path: r.path, size: r.size }
      },
      async close () {},
      async clear () { await seb.partyStoreRemove(transferId) }
    }
  }
  function detectStorageSupport (env) {
    const e = env || (typeof window !== 'undefined' ? window : {})
    const nav = e.navigator || (typeof navigator !== 'undefined' ? navigator : {})
    return {
      opfs: !!(nav.storage && nav.storage.getDirectory),
      fileSystemAccess: typeof e.showSaveFilePicker === 'function',
      webRtc: typeof (e.RTCPeerConnection ||
        (typeof RTCPeerConnection !== 'undefined' ? RTCPeerConnection : null)) === 'function',
      webCrypto: !!(typeof crypto !== 'undefined' && crypto.subtle)
    }
  }
  async function ensureStorageSpace (sizeBytes, opts) {
    const o = opts || {}
    const storage = o.storage ||
      (typeof navigator !== 'undefined' && navigator.storage)
    if (!storage || !storage.estimate) return { ok: true, unknown: true }
    try {
      if (storage.persist) await storage.persist().catch(() => false)
      const est = await storage.estimate()
      const free = (est.quota || 0) - (est.usage || 0)
      return { ok: free >= sizeBytes, freeBytes: free, quota: est.quota, usage: est.usage }
    } catch (_) { return { ok: true, unknown: true } }
  }

  // ---------- transfer channels (transport abstraction) ----------
  // Channel contract: sendControl(obj), sendBinary(Uint8Array),
  // onMessage(cb(kind,payload)) kind='control'|'binary',
  // bufferedAmount()->bytes, close(), kind. Sessions never see sockets.
  function memoryChannelPair () {
    const ends = [{ cb: null, closed: false }, { cb: null, closed: false }]
    const make = (me, peer) => ({
      kind: 'memory',
      sendControl (obj) {
        if (me.closed) throw new Error('channel_closed')
        const copy = JSON.parse(JSON.stringify(obj))
        queueMicrotask(() => { if (peer.cb && !peer.closed) peer.cb('control', copy) })
      },
      sendBinary (bytes) {
        if (me.closed) throw new Error('channel_closed')
        const copy = toBytes(bytes).slice()
        queueMicrotask(() => { if (peer.cb && !peer.closed) peer.cb('binary', copy) })
      },
      onMessage (cb) { me.cb = cb },
      bufferedAmount () { return 0 },
      close () { me.closed = true }
    })
    return [make(ends[0], ends[1]), make(ends[1], ends[0])]
  }
  function dataChannelAdapter (dc) {
    dc.binaryType = 'arraybuffer'
    try { dc.bufferedAmountLowThreshold = 1024 * 1024 } catch (_) {}
    let cb = null
    dc.onmessage = (e) => {
      if (!cb) return
      if (typeof e.data === 'string') {
        try { cb('control', JSON.parse(e.data)) } catch (_) {}
      } else if (e.data instanceof Blob) {
        e.data.arrayBuffer().then((b) => cb('binary', new Uint8Array(b))).catch(() => {})
      } else cb('binary', toBytes(e.data))
    }
    return { kind: 'webrtc', dataChannel: dc,
      sendControl (obj) { dc.send(JSON.stringify(obj)) },
      sendBinary (bytes) { dc.send(toBytes(bytes)) },
      onMessage (fn) { cb = fn },
      bufferedAmount () { return dc.bufferedAmount || 0 },
      waitDrain (maxBytes) {
        if ((dc.bufferedAmount || 0) <= maxBytes) return Promise.resolve()
        return new Promise((resolve) => {
          const done = () => { dc.removeEventListener('bufferedamountlow', done); resolve() }
          dc.addEventListener('bufferedamountlow', done)
          setTimeout(done, 5000) // never wedge forever on a silent channel
        })
      },
      close () { try { dc.close() } catch (_) {} }
    }
  }
  // Fallback channel over the relay. Canonical frames (core/room.mjs,
  // worker + relay prototype parity): handshake transfer_offer ->
  // transfer_accept (resume bitmap b64url) -> transfer_progress /
  // transfer_complete / transfer_decline, session control on addressed
  // `signal` {wp:1,kind:'xfer',msg} (hello/manifest/hashes/want/ack/
  // nack/pause/resume/complete), bytes host->guest on `chunk_relay`
  // {to,index,dataB64} (<=64 KiB decoded, AES-GCM sealed WP1 subframe,
  // quota'd). Guest also accepts core binary chunk frames
  // ([ver][slot][index][proof header][WP1]) from a binary-mode host:
  // if no signal manifest arrives after hello, the offer manifest is
  // synthesized in proof mode. Pause is signalled, not flow-control.
  // opts: {party, peerId, peerSlot, manifest (host full manifest),
  // offer (guest core manifest), header (guest desktop header)}
  function encodeCoreChunkFrame (slot, index, proof, payload) {
    const head = new TextEncoder().encode(JSON.stringify(
      proof ? { p: proof.map((x) => [x.hash, x.side]) } : {}))
    const out = new Uint8Array(8 + head.length + payload.length)
    const dv = new DataView(out.buffer)
    out[0] = 1; out[1] = slot & 0xff
    dv.setUint32(2, index); dv.setUint16(6, head.length)
    out.set(head, 8); out.set(payload, 8 + head.length)
    return out
  }
  function decodeCoreChunkFrame (raw) {
    const b = toBytes(raw)
    if (b.length < 8 || b[0] !== 1) return null
    const dv = new DataView(b.buffer, b.byteOffset, b.byteLength)
    const headLen = dv.getUint16(6)
    if (headLen > 4096 || b.length < 8 + headLen) return null
    let head = {}
    try {
      head = JSON.parse(new TextDecoder().decode(b.subarray(8, 8 + headLen)))
    } catch (_) { return null }
    return { slot: b[1], index: dv.getUint32(2),
      proof: Array.isArray(head.p)
        ? head.p.map(([hash, side]) => ({ hash, side })) : undefined,
      payload: b.subarray(8 + headLen) }
  }
  function relayChannelAdapter (opts) {
    const o = opts || {}
    if (!o.party || !o.peerId) throw new Error('party and peerId required')
    const party = o.party
    let cb = null; let closed = false
    let offerSent = false; let manifestSeen = false; let manifestSent = false
    let pendingWant = null; let pendingWantTimer = null
    let guestBitmap = null; let acksSinceAccept = 0; let lastAcceptAt = 0
    const emitControl = (msg) => { if (cb && !closed) cb('control', msg) }
    const signalXfer = (msg) =>
      party.signal(o.peerId, { wp: 1, kind: 'xfer', msg })
    function sendAccept (force) {
      if (!guestBitmap) return
      const nowMs = Date.now()
      if (!force && acksSinceAccept < 8 && nowMs - lastAcceptAt < 750) return
      acksSinceAccept = 0; lastAcceptAt = nowMs
      party.transferAccept(bytesToBase64Url(guestBitmap.bytes))
      party.transferProgress(guestBitmap.haveCount(), guestBitmap.count)
    }
    function flushPendingWant () {
      if (!pendingWant) return
      const want = pendingWant; pendingWant = null
      if (pendingWantTimer) { clearTimeout(pendingWantTimer); pendingWantTimer = null }
      emitControl(want)
    }
    const onSignal = (m) => {
      if (closed || m.from !== o.peerId || !m.data) return
      const d = m.data
      if (d.wp === 1 && d.kind === 'xfer' && d.msg) {
        if (d.msg.t === 'manifest') manifestSeen = true
        emitControl(d.msg)
      }
    }
    const onChunk = (m) => { // chunk_relay delivery: {from,index,dataB64}
      if (closed || !cb || m.from !== o.peerId) return
      cb('binary', base64ToBytes(m.dataB64))
    }
    const onAccept = (m) => { // host: guest bitmap (canonical handshake)
      if (closed || m.from !== o.peerId || !o.manifest) return
      const bm = decodeBitmap(o.manifest.chunkCount,
        String(m.bitmapB64 || '').replace(/-/g, '+').replace(/_/g, '/'))
      pendingWant = { t: 'want', bitmap: bm.encode(),
        haveCount: bm.haveCount() }
      // Signal-mode guests send their own want after the manifest;
      // flushing this one early would pump chunks before the guest
      // has a manifest. Flush on manifest-end, or after a grace
      // period for binary-mode guests that never signal want.
      if (manifestSent) flushPendingWant()
      else if (!pendingWantTimer) {
        pendingWantTimer = setTimeout(flushPendingWant, 4000)
        if (pendingWantTimer.unref) pendingWantTimer.unref()
      }
    }
    const onRequest = (m) => {
      if (closed || m.from !== o.peerId) return
      for (const r of m.ranges || []) {
        for (let i = r.start; i < r.start + r.count; i++) {
          emitControl({ t: 'nack', index: i, reason: 're_request' })
        }
      }
    }
    const onComplete = (m) => {
      if (!closed && m.from === o.peerId) emitControl({ t: 'complete' })
    }
    const onDecline = (m) => {
      if (!closed && m.from === o.peerId) emitControl({ t: 'cancel' })
    }
    const onOffer = (m) => {
      if (!closed && m.from === o.peerId) o.offer = m.manifest
    }
    const onBinary = (raw) => { // binary-mode host: proof + WP1 payload
      if (closed || !cb) return
      const frame = decodeCoreChunkFrame(raw)
      if (!frame) return
      if (frame.proof) {
        emitControl({ t: 'proof', index: frame.index, proof: frame.proof })
      }
      cb('binary', frame.payload.slice())
    }
    party.on('signal', onSignal)
    party.on('chunk', onChunk)
    party.on('transfer_accept', onAccept)
    party.on('transfer_request', onRequest)
    party.on('transfer_complete', onComplete)
    party.on('transfer_decline', onDecline)
    party.on('transfer_offer', onOffer)
    party.on('binary', onBinary)
    return { kind: 'relay',
      sendControl (obj) {
        if (!obj || typeof obj.t !== 'string') return
        switch (obj.t) {
          case 'manifest': // host session manifest -> offer + signal
            if (!offerSent && o.manifest) {
              offerSent = true
              party.transferOffer(o.peerId,
                coreManifestFromHeader(manifestHeader(o.manifest)))
            }
            signalXfer(obj)
            break
          case 'hashes': signalXfer(obj); break
          case 'manifest-end':
            signalXfer(obj); manifestSent = true; flushPendingWant()
            break
          case 'hello': {
            signalXfer(obj)
            // Binary-mode host fallback: no signal manifest -> proof
            // mode from the offer (checked after a short grace).
            if (o.offer && o.header && !manifestSeen) {
              const t = setTimeout(() => {
                if (closed || manifestSeen) return
                manifestSeen = true
                emitControl({ t: 'manifest', header: o.header,
                  proofMode: true })
                emitControl({ t: 'manifest-end',
                  chunkRoot: o.header.chunkRoot })
              }, 3000)
              if (t.unref) t.unref()
            }
            break
          }
          case 'want': {
            signalXfer(obj)
            const count = o.header ? o.header.chunkCount
              : (o.offer && o.offer.chunkCount)
            if (count) {
              guestBitmap = decodeBitmap(count, obj.bitmap)
              sendAccept(true)
            }
            break
          }
          case 'ack': {
            signalXfer(obj)
            if (guestBitmap) {
              for (const i of obj.indices || [obj.index]) {
                if (Number.isSafeInteger(i)) guestBitmap.set(i)
              }
              acksSinceAccept += (obj.indices || [obj.index]).length
              sendAccept(false)
            }
            break
          }
          case 'nack':
            signalXfer(obj)
            party.transferRequest([{ start: obj.index, count: 1 }])
            break
          case 'pause': case 'resume': signalXfer(obj); break
          case 'complete':
            signalXfer(obj); sendAccept(true); party.transferComplete()
            break
          case 'cancel': case 'error':
            signalXfer(obj)
            if (party.role === 'guest') party.transferDecline()
            break
          default: signalXfer(obj)
        }
      },
      sendBinary (bytes) { // host WP1 subframe -> chunk_relay
        const b = toBytes(bytes)
        if (b.length > RELAY_FRAME_CAP) throw new Error('relay_frame_too_large')
        const frame = decodeChunkFrame(b)
        party.sendChunkRelay(o.peerId, frame ? frame.index : 0,
          bytesToBase64(b))
      },
      onMessage (fn) {
        cb = fn
        // Host initiates the canonical handshake on session start
        // (re-offer after accept is safe: core keeps accepted state
        // for the same root, guest re-accepts with its bitmap).
        if (o.manifest && !offerSent) {
          offerSent = true
          party.transferOffer(o.peerId,
            coreManifestFromHeader(manifestHeader(o.manifest)))
        }
      },
      bufferedAmount () { return 0 },
      close () {
        closed = true
        if (pendingWantTimer) clearTimeout(pendingWantTimer)
        if (party.off) {
          party.off('signal', onSignal)
          party.off('chunk', onChunk)
          party.off('transfer_accept', onAccept)
          party.off('transfer_request', onRequest)
          party.off('transfer_complete', onComplete)
          party.off('transfer_decline', onDecline)
          party.off('transfer_offer', onOffer)
          party.off('binary', onBinary)
        }
      }
    }
  }

  // ---------- transfer sessions ----------
  function emitter (onEvent) {
    const listeners = {}
    return {
      on (ev, cb) { (listeners[ev] = listeners[ev] || []).push(cb); return this },
      emit (ev, data) {
        if (onEvent) { try { onEvent(ev, data) } catch (_) {} }
        for (const cb of listeners[ev] || []) { try { cb(data) } catch (_) {} }
      }
    }
  }
  function progressOf (header, bitmap, startedAt, now) {
    const done = haveBytes(header, bitmap)
    const elapsed = Math.max(1, now - startedAt) / 1000
    const rate = done / elapsed
    return { haveBytes: done, totalBytes: header.sizeBytes,
      haveChunks: bitmap.haveCount(), totalChunks: header.chunkCount,
      percent: header.sizeBytes ? (done / header.sizeBytes) * 100 : 100,
      bytesPerSec: rate,
      etaSec: rate > 0 ? (header.sizeBytes - done) / rate : null }
  }

  // ---------- host-only streaming (third guest mode) ----------
  // 'host-stream': only the host has the file; the guest starts playing
  // after a small buffer instead of waiting for the whole download.
  // Same encrypted chunk transfer underneath (WebRTC DataChannel first,
  // AES-256-GCM relay fallback — the relay only ever sees ciphertext);
  // what changes is ORDER and PLAYBACK:
  //   order   — init chunks first (head + tail, so an mp4 moov at the
  //             end is fetched up front), then chunks around the
  //             playhead, then the gap, then the rest of the file (the
  //             download still completes in the background, so keep-
  //             file / fallback / resume all keep working).
  //   seek    — guest sends {t:'priority', playheadSec, seek:true};
  //             the sender re-sorts its queue around the new playhead
  //             (in-flight chunks finish; nothing already acked is
  //             re-sent).
  //   playback— MediaSource Extensions appendBuffer (mp4/webm) fed
  //             contiguous verified chunks; see createMseStreamPlayer.
  //             Unsupported container/codec => honest fallback to
  //             download-then-play (same chunks, no restart).
  // No screen share anywhere: bytes are the file itself, decrypted
  // only on the guest device.
  const PARTY_MODES = ['same-file', 'host-transfer', 'host-stream']
  function normalizePartyMode (mode, fallback) {
    return PARTY_MODES.includes(mode) ? mode
      : (PARTY_MODES.includes(fallback) ? fallback : 'same-file')
  }
  const STREAM_HEAD_CHUNKS = 3
  const STREAM_TAIL_CHUNKS = 3
  const STREAM_AHEAD_CHUNKS = 24
  const STREAM_MIN_BUFFER_CHUNKS = 3
  function streamInitChunks (header, opts) {
    const o = opts || {}
    const count = header.chunkCount
    const headN = Math.min(count, o.headChunks || STREAM_HEAD_CHUNKS)
    const tailN = Math.min(Math.max(0, count - headN),
      o.tailChunks == null ? STREAM_TAIL_CHUNKS : o.tailChunks)
    const head = []
    const tail = []
    for (let i = 0; i < headN; i++) head.push(i)
    for (let i = count - tailN; i < count; i++) tail.push(i)
    return { head, tail, all: head.concat(tail) }
  }
  // Byte position of a playhead second, estimated from size/duration
  // (constant-bitrate approximation — exact for planning priority,
  // never used for correctness; chunk hashes decide that).
  function chunkIndexAtTime (header, sec) {
    if (!header || !header.chunkCount) return 0
    const dur = header.durationSec > 0 ? header.durationSec : 0
    const frac = dur ? Math.min(1, Math.max(0, num(sec, 0) / dur)) : 0
    return Math.min(header.chunkCount - 1,
      Math.floor(frac * header.sizeBytes / header.chunkBytes))
  }
  function timeAtChunk (header, index) {
    if (!header || !header.sizeBytes) return 0
    return (index * header.chunkBytes / header.sizeBytes) *
      (header.durationSec || 0)
  }
  // Priority order for missing chunks. have: bitmap or Set of indices.
  // opts: {playheadSec, appendCursorChunk, headChunks, tailChunks,
  //        aheadChunks, behindChunks}
  function streamChunkOrder (header, have, opts) {
    const o = opts || {}
    const has = have && typeof have.has === 'function'
      ? (i) => have.has(i) : () => false
    const seen = new Set()
    const out = []
    const push = (i) => {
      if (i >= 0 && i < header.chunkCount && !has(i) && !seen.has(i)) {
        seen.add(i); out.push(i)
      }
    }
    const init = streamInitChunks(header, o)
    init.head.forEach(push)
    init.tail.forEach(push)
    const play = chunkIndexAtTime(header, o.playheadSec || 0)
    const behind = o.behindChunks == null ? 2 : o.behindChunks
    const ahead = o.aheadChunks || STREAM_AHEAD_CHUNKS
    for (let i = play - behind; i <= play + ahead; i++) push(i)
    // Gap between the MSE append cursor and the playhead window: the
    // feeder appends contiguously, so filling the gap is what lets a
    // seek into unbuffered territory actually start decoding.
    const cursor = Number.isSafeInteger(o.appendCursorChunk)
      ? o.appendCursorChunk : 0
    for (let i = cursor; i < play - behind; i++) push(i)
    for (let i = 0; i < header.chunkCount; i++) push(i)
    return out
  }
  function streamBufferState (header, bitmap, opts) {
    const o = opts || {}
    const init = streamInitChunks(header, o)
    const initReady = init.all.every((i) => bitmap.has(i))
    const play = chunkIndexAtTime(header, o.playheadSec || 0)
    let ahead = 0
    while (play + ahead < header.chunkCount &&
        bitmap.has(play + ahead)) ahead++
    let contiguousFromStart = 0
    while (contiguousFromStart < header.chunkCount &&
        bitmap.has(contiguousFromStart)) contiguousFromStart++
    const remaining = header.chunkCount - play
    const need = Math.min(o.minBufferChunks || STREAM_MIN_BUFFER_CHUNKS,
      remaining)
    const aheadSec = Math.max(0,
      timeAtChunk(header, Math.min(header.chunkCount, play + ahead)) -
      num(o.playheadSec, 0))
    return { initReady, playheadChunk: play,
      bufferedAheadChunks: ahead, bufferedAheadSec: aheadSec,
      contiguousFromStart, haveChunks: bitmap.haveCount(),
      totalChunks: header.chunkCount,
      percent: header.chunkCount
        ? bitmap.haveCount() / header.chunkCount * 100 : 100,
      readyToPlay: initReady && ahead >= need }
  }

  // --- container / codec sniffing for MSE (head + tail bytes) -------
  function asciiAt (bytes, off, len) {
    let s = ''
    for (let i = 0; i < len && off + i < bytes.length; i++) {
      s += String.fromCharCode(bytes[off + i])
    }
    return s
  }
  function findAscii (bytes, text, from) {
    const start = from || 0
    outer: for (let i = start; i + text.length <= bytes.length; i++) {
      for (let j = 0; j < text.length; j++) {
        if (bytes[i + j] !== text.charCodeAt(j)) continue outer
      }
      return i
    }
    return -1
  }
  // Top-level mp4 box walk over the bytes we hold. Stops at the first
  // box that runs past the buffer (its header still tells us the type
  // and full size, which is how a moov-at-end file is recognised).
  function mp4Boxes (bytes) {
    const boxes = []
    let off = 0
    while (off + 8 <= bytes.length) {
      const dv = new DataView(bytes.buffer, bytes.byteOffset + off,
        Math.min(16, bytes.length - off))
      let size = dv.getUint32(0)
      const type = asciiAt(bytes, off + 4, 4)
      if (!/^[ -~]{4}$/.test(type)) break
      let headerLen = 8
      if (size === 1 && off + 16 <= bytes.length) {
        size = Number(dv.getBigUint64(8)); headerLen = 16
      } else if (size === 0) size = Infinity
      if (size < headerLen) break
      boxes.push({ type, offset: off, size, headerLen,
        complete: off + size <= bytes.length })
      if (!boxes[boxes.length - 1].complete) break
      off += size
    }
    return boxes
  }
  function extractBox (bytes, type) {
    // Search (not just walk): a tail slice starts mid-mdat, so the moov
    // box header is somewhere inside it, preceded by its size field.
    let at = findAscii(bytes, type)
    while (at >= 4) {
      const dv = new DataView(bytes.buffer, bytes.byteOffset + at - 4, 8)
      const size = dv.getUint32(0)
      if (size >= 8 && at - 4 + size <= bytes.length) {
        return bytes.subarray(at - 4, at - 4 + size)
      }
      if (size >= 8 && at - 4 + size > bytes.length) {
        return { incomplete: true, size, offset: at - 4 }
      }
      at = findAscii(bytes, type, at + 1)
    }
    return null
  }
  function sniffStreamContainer (header, headBytes, tailBytes) {
    const head = headBytes ? toBytes(headBytes) : new Uint8Array(0)
    const tail = tailBytes ? toBytes(tailBytes) : new Uint8Array(0)
    const ext = clampStr(header && header.container, 16).toLowerCase()
    const out = { container: 'unknown', mimeCandidates: [],
      fragmented: false, moovAt: 'unknown', needsTail: false,
      initBytes: null, codecs: [] }
    const isEbml = head.length >= 4 && head[0] === 0x1a &&
      head[1] === 0x45 && head[2] === 0xdf && head[3] === 0xa3
    if (isEbml || ext === 'webm' || ext === 'mkv') {
      const matroska = findAscii(head, 'matroska') >= 0
      const webm = findAscii(head, 'webm') >= 0
      out.container = matroska && !webm ? 'mkv' : 'webm'
      const v = findAscii(head, 'V_VP9') >= 0 ? 'vp09.00.10.08'
        : findAscii(head, 'V_AV1') >= 0 ? 'av01.0.05M.08'
        : findAscii(head, 'V_VP8') >= 0 ? 'vp8' : null
      const a = findAscii(head, 'A_OPUS') >= 0 ? 'opus'
        : findAscii(head, 'A_VORBIS') >= 0 ? 'vorbis' : null
      if (v) out.codecs.push(v)
      if (a) out.codecs.push(a)
      if (out.container === 'webm') {
        if (v && a) out.mimeCandidates.push(
          `video/webm; codecs="${v}, ${a}"`)
        if (v) out.mimeCandidates.push(`video/webm; codecs="${v}"`)
        out.mimeCandidates.push('video/webm')
      }
      return out
    }
    const isMp4 = head.length >= 8 && asciiAt(head, 4, 4) === 'ftyp'
    if (isMp4 || ['mp4', 'm4v', 'mov'].includes(ext)) {
      out.container = ext === 'mov' ? 'mov' : 'mp4'
      const boxes = mp4Boxes(head)
      const types = boxes.map((b) => b.type)
      out.fragmented = types.includes('moof') ||
        findAscii(head, 'moof') >= 0
      const moovHead = boxes.find((b) => b.type === 'moov')
      if (moovHead && !moovHead.complete) {
        // Faststart, but moov spans past the bytes held: wait for
        // more head chunks, do NOT fall into the tail path.
        out.moovAt = 'head'; out.needsHead = true
        out.moovEnd = moovHead.offset + moovHead.size
      } else if (moovHead && moovHead.complete) {
        out.moovAt = 'head'
        out.initBytes = head.subarray(0, moovHead.offset + moovHead.size)
      } else if (tail.length) {
        const moov = extractBox(tail, 'moov')
        if (moov && !moov.incomplete) {
          out.moovAt = 'tail'
          const ftyp = boxes.find((b) => b.type === 'ftyp')
          const ftypBytes = ftyp && ftyp.complete
            ? head.subarray(ftyp.offset, ftyp.offset + ftyp.size)
            : head.subarray(0, Math.min(32, head.length))
          out.initBytes = concatBytes([ftypBytes, moov])
        } else if (moov && moov.incomplete) {
          out.moovAt = 'tail'; out.needsTail = true
          out.moovSize = moov.size
        } else out.needsTail = true
      } else out.needsTail = true
      // Codec sniff inside moov (head or tail, wherever it lives).
      const moovBytes = out.moovAt === 'head' ? head : tail
      let v = null
      const avcAt = findAscii(moovBytes, 'avc1')
      if (avcAt >= 0) {
        const c = findAscii(moovBytes, 'avcC', avcAt)
        v = c >= 0 && c + 7 < moovBytes.length
          ? 'avc1.' + [moovBytes[c + 5], moovBytes[c + 6],
              moovBytes[c + 7]]
              .map((x) => x.toString(16).padStart(2, '0')).join('')
          : 'avc1.640028'
      } else if (findAscii(moovBytes, 'hvc1') >= 0 ||
          findAscii(moovBytes, 'hev1') >= 0) v = 'hvc1.1.6.L93.B0'
      else if (findAscii(moovBytes, 'av01') >= 0) v = 'av01.0.05M.08'
      else if (findAscii(moovBytes, 'vp09') >= 0) v = 'vp09.00.10.08'
      const a = findAscii(moovBytes, 'mp4a') >= 0 ? 'mp4a.40.2' : null
      if (v) out.codecs.push(v)
      if (a) out.codecs.push(a)
      if (v && a) out.mimeCandidates.push(
        `video/mp4; codecs="${v}, ${a}"`)
      if (v) out.mimeCandidates.push(`video/mp4; codecs="${v}"`)
      out.mimeCandidates.push('video/mp4')
      return out
    }
    out.container = ext || 'unknown'
    return out
  }
  // Honest MSE verdict. reason: null | 'no_mse' |
  // 'container_unsupported' | 'codec_unsupported' | 'waiting_for_moov'
  function mseStreamSupport (sniff, MediaSourceImpl) {
    const MS = MediaSourceImpl ||
      (typeof MediaSource !== 'undefined' ? MediaSource : null)
    if (!MS || typeof MS.isTypeSupported !== 'function') {
      return { supported: false, mime: null, reason: 'no_mse' }
    }
    if (!sniff || (sniff.container !== 'mp4' &&
        sniff.container !== 'webm')) {
      return { supported: false, mime: null,
        reason: 'container_unsupported' }
    }
    for (const mime of sniff.mimeCandidates || []) {
      try {
        if (MS.isTypeSupported(mime)) {
          return { supported: true, mime, reason: null }
        }
      } catch (_) {}
    }
    return { supported: false, mime: null, reason: 'codec_unsupported' }
  }

  // MSE feeder: appends verified chunks contiguously from an append
  // cursor (MSE is a byte-stream parser; arbitrary chunk splits of a
  // segment are fine, gaps are not). Out-of-order arrivals wait in the
  // store. A seek into unbuffered territory reprioritises requests
  // (receiver.setPlayhead) and, for fragmented mp4 / webm, tries a
  // segment append from the next moof/cluster boundary; plain mp4
  // resumes when the contiguous cursor reaches the seek point.
  // opts: {video, header, hasChunk(i), readChunk(i)->Promise<bytes>,
  //        MediaSourceImpl?, URLImpl?, onEvent?}
  function createMseStreamPlayer (opts) {
    const o = opts || {}
    if (!o.video || !o.header) throw new Error('video and header required')
    const ev = emitter(o.onEvent)
    const MS = o.MediaSourceImpl ||
      (typeof MediaSource !== 'undefined' ? MediaSource : null)
    const URLImpl = o.URLImpl ||
      (typeof URL !== 'undefined' ? URL : null)
    let ms = null; let sb = null; let objectUrl = null
    let appendCursor = 0 // next chunk index to append contiguously
    let initAppended = false
    let appendChain = Promise.resolve()
    let destroyed = false; let ended = false
    let segmentMode = false // appended a seek segment; cursor detached
    const hasChunk = o.hasChunk || (() => false)

    function waitUpdateEnd () {
      const buf = sb
      if (!buf || !buf.updating) return Promise.resolve()
      return new Promise((resolve) => {
        let timer = null
        const done = () => {
          if (timer) clearTimeout(timer)
          if (buf.removeEventListener) {
            buf.removeEventListener('updateend', done)
          }
          resolve()
        }
        if (buf.addEventListener) buf.addEventListener('updateend', done)
        else buf.onupdateend = done
        timer = setTimeout(done, 10000) // never wedge the feeder forever
        if (timer.unref) timer.unref()
      })
    }
    async function appendBytes (bytes, what) {
      await waitUpdateEnd()
      try {
        sb.appendBuffer(toBytes(bytes))
      } catch (e) {
        // Quota: drop media well behind the playhead, retry once.
        if (e && /quota/i.test(e.name + ' ' + e.message) &&
            sb.buffered && sb.buffered.length && sb.remove) {
          const t = o.video.currentTime || 0
          if (t > 30) {
            sb.remove(0, t - 30)
            await waitUpdateEnd()
            sb.appendBuffer(toBytes(bytes))
          } else throw e
        } else throw e
      }
      await waitUpdateEnd()
      ev.emit('appended', { what, bytes: bytes.length, appendCursor })
    }
    function queueAppend (fn) {
      appendChain = appendChain.then(fn).catch((e) => {
        ev.emit('error', { code: 'mse_append_failed',
          message: e && e.message })
      })
      return appendChain
    }
    async function drain () {
      if (!sb || !initAppended || destroyed || segmentMode) return
      while (appendCursor < o.header.chunkCount &&
          hasChunk(appendCursor)) {
        const index = appendCursor
        const bytes = await o.readChunk(index)
        if (destroyed || segmentMode) return
        await appendBytes(bytes, 'chunk:' + index)
        appendCursor = index + 1
        ev.emit('cursor', { appendCursor })
      }
      if (appendCursor >= o.header.chunkCount) endOfStream()
    }
    function endOfStream () {
      if (ended || !ms || ms.readyState !== 'open') return
      ended = true
      try { ms.endOfStream() } catch (_) {}
      ev.emit('ended', {})
    }
    // Find a moof (mp4) / Cluster (webm) boundary inside chunk bytes.
    function segmentStartIn (bytes) {
      const moof = findAscii(bytes, 'moof')
      if (moof >= 4) return moof - 4
      for (let i = 0; i + 4 <= bytes.length; i++) {
        if (bytes[i] === 0x1f && bytes[i + 1] === 0x43 &&
            bytes[i + 2] === 0xb6 && bytes[i + 3] === 0x75) return i
      }
      return -1
    }
    return {
      on: ev.on.bind(ev),
      get appendCursor () { return appendCursor },
      get initAppended () { return initAppended },
      get segmentMode () { return segmentMode },
      async attach (mime) {
        if (!MS) throw new Error('no_mse')
        ms = new MS()
        objectUrl = URLImpl.createObjectURL(ms)
        o.video.src = objectUrl
        await new Promise((resolve, reject) => {
          const to = setTimeout(() => reject(new Error('mse_open_timeout')),
            10000)
          if (to.unref) to.unref()
          const open = () => { clearTimeout(to); resolve() }
          if (ms.addEventListener) ms.addEventListener('sourceopen', open)
          else ms.onsourceopen = open
          if (ms.readyState === 'open') open()
        })
        try { ms.duration = o.header.durationSec } catch (_) {}
        sb = ms.addSourceBuffer(mime)
        try { sb.mode = 'segments' } catch (_) {}
        ev.emit('attached', { mime })
        return true
      },
      // Init segment (ftyp+moov, or the head chunk for webm/faststart
      // where init is simply the start of the contiguous stream).
      async appendInit (bytes, cursorAfter) {
        if (!sb) throw new Error('mse_not_attached')
        await queueAppend(async () => {
          await appendBytes(bytes, 'init')
          initAppended = true
          if (Number.isSafeInteger(cursorAfter)) {
            appendCursor = Math.max(appendCursor, cursorAfter)
          }
          await drain()
        })
        return initAppended
      },
      notifyChunk (index) {
        if (destroyed) return
        ev.emit('chunk', { index, appendCursor })
        if (sb && initAppended && !segmentMode &&
            index <= appendCursor) queueAppend(drain)
      },
      bufferedAheadSec () {
        try {
          const t = o.video.currentTime || 0
          const ranges = o.video.buffered
          if (!ranges) return 0
          for (let i = 0; i < ranges.length; i++) {
            if (t >= ranges.start(i) - 0.25 && t <= ranges.end(i)) {
              return Math.max(0, ranges.end(i) - t)
            }
          }
          // Playhead before the first range (seek segment pending).
          if (ranges.length && ranges.start(0) > t) return 0
        } catch (_) {}
        return 0
      },
      coversTime (sec) {
        try {
          const ranges = o.video.buffered
          if (!ranges) return false
          for (let i = 0; i < ranges.length; i++) {
            if (sec >= ranges.start(i) && sec < ranges.end(i)) return true
          }
        } catch (_) {}
        return false
      },
      // Seek: returns 'buffered' | 'segment' | 'waiting'. 'waiting'
      // means requests were reprioritised and playback resumes when
      // the contiguous append cursor reaches the target (plain mp4).
      async seekTo (sec) {
        const target = Math.max(0, num(sec, 0))
        o.video.currentTime = target
        if (!sb || !initAppended) return 'waiting'
        if (this.coversTime(target)) return 'buffered'
        const index = chunkIndexAtTime(o.header, target)
        if (hasChunk(index)) {
          const bytes = toBytes(await o.readChunk(index))
          const at = segmentStartIn(bytes)
          if (at >= 0) {
            await queueAppend(async () => {
              try { if (sb.abort) sb.abort() } catch (_) {}
              await waitUpdateEnd()
              try { sb.timestampOffset = target } catch (_) {}
              segmentMode = true
              await appendBytes(bytes.subarray(at), 'seek-segment')
              appendCursor = index + 1
              segmentMode = false
              await drain()
            })
            return 'segment'
          }
        }
        ev.emit('seek-waiting', { sec: target, chunk: index })
        return 'waiting'
      },
      endOfStream,
      destroy () {
        destroyed = true
        try { if (sb && ms && ms.removeSourceBuffer) {
          ms.removeSourceBuffer(sb)
        } } catch (_) {}
        sb = null
        if (objectUrl && URLImpl.revokeObjectURL) {
          try { URLImpl.revokeObjectURL(objectUrl) } catch (_) {}
        }
        objectUrl = null; ms = null
      }
    }
  }

  function createTransferSender (opts) {
    const o = opts || {}
    if (!o.channel || !o.manifest || !Array.isArray(o.manifest.chunkHashes)) {
      throw new Error('channel and full manifest (with chunkHashes) required')
    }
    const source = normalizeSource(o.source)
    const manifest = o.manifest
    const header = manifestHeader(manifest)
    const bad = validateManifestHeader(header)
    if (bad) throw new Error(bad)
    if (source.size !== header.sizeBytes) throw new Error('source_size_mismatch')
    const ev = emitter(o.onEvent)
    const now = o.now || (() => Date.now())
    const sleep = o.sleep || sleepDefault
    const windowChunks = o.windowChunks || (o.channel.kind === 'relay' ? 8 : 16)
    const maxBuffered = o.maxBufferedBytes || 4 * 1024 * 1024
    const subframeBytes = Math.min(o.subframeBytes || 60 * 1024, SUBFRAME_BYTES)
    const ackTimeoutMs = o.ackTimeoutMs || 30000
    const maxRetries = o.maxRetries == null ? 5 : o.maxRetries
    const acked = createBitmap(header.chunkCount)
    const inflight = new Map()
    let queue = []
    let streamMode = false; let streamPlayheadSec = 0
    let streamAppendCursor = 0
    let paused = false; let pumping = false; let started = false
    let manifestSent = false; let settled = false
    let startedAt = now(); let nextSendAt = 0; let timer = null
    let resolveDone; let rejectDone
    const done = new Promise((res, rej) => { resolveDone = res; rejectDone = rej })
    done.catch(() => {}) // callers may use events instead; avoid unhandled

    function fail (code) {
      if (settled) return
      settled = true; stopTimer()
      ev.emit('error', { code })
      try { o.channel.sendControl({ t: 'error', code }) } catch (_) {}
      rejectDone(new Error(code))
    }
    function stopTimer () { if (timer) { clearInterval(timer); timer = null } }
    function sendManifest () {
      if (manifestSent) return
      manifestSent = true
      o.channel.sendControl({ t: 'manifest', header })
      const pages = Math.ceil(manifest.chunkHashes.length / HASH_PAGE)
      for (let p = 0; p < pages; p++) {
        o.channel.sendControl({ t: 'hashes', page: p, pages,
          hashes: manifest.chunkHashes.slice(p * HASH_PAGE, (p + 1) * HASH_PAGE) })
      }
      o.channel.sendControl({ t: 'manifest-end', chunkRoot: header.chunkRoot })
      ev.emit('manifest-sent', { header })
    }
    async function sendChunk (index) {
      const chunkLen = chunkLengthAt(header, index)
      const bytes = toBytes(await source.readSlice(index * header.chunkBytes, chunkLen))
      if (bytes.length !== chunkLen) throw new Error('short_read')
      const subCount = Math.ceil(chunkLen / subframeBytes)
      for (let s = 0; s < subCount; s++) {
        if (settled) return
        while (!paused && o.channel.bufferedAmount() > maxBuffered) {
          if (o.channel.waitDrain) await o.channel.waitDrain(maxBuffered)
          else await sleep(25)
        }
        if (o.rateBytesPerSec) {
          const wait = nextSendAt - now()
          if (wait > 0) await sleep(wait)
          nextSendAt = Math.max(now(), nextSendAt) +
            (subframeBytes / o.rateBytesPerSec) * 1000
        }
        let payload = bytes.subarray(s * subframeBytes, (s + 1) * subframeBytes)
        let encrypted = false
        if (o.cipher) {
          payload = await o.cipher.encryptPayload(payload, index, s, chunkLen)
          encrypted = true
        }
        o.channel.sendBinary(encodeChunkFrame(
          { index, subIndex: s, subCount, chunkLen, payload, encrypted }))
      }
      ev.emit('chunk-sent', { index })
    }
    async function pump () {
      if (pumping || paused || settled) return
      pumping = true
      try {
        // Streaming keeps the in-flight window small so a seek
        // reprioritisation takes effect within a chunk or two.
        const effWindow = streamMode
          ? Math.min(windowChunks, 6) : windowChunks
        while (!paused && !settled && queue.length && inflight.size < effWindow) {
          const index = queue.shift()
          if (acked.has(index) || inflight.has(index)) continue
          inflight.set(index, { sentAt: now(), retries: 0 })
          await sendChunk(index)
        }
      } catch (e) { fail(e.message || 'send_failed') }
      pumping = false
    }
    function orderQueue (missing) {
      if (!streamMode) return missing
      const have = createBitmap(header.chunkCount)
      for (let i = 0; i < header.chunkCount; i++) {
        if (acked.has(i) || inflight.has(i)) have.set(i)
      }
      const order = streamChunkOrder(header, have, {
        playheadSec: streamPlayheadSec,
        appendCursorChunk: streamAppendCursor })
      const want = new Set(missing)
      return order.filter((i) => want.has(i))
    }
    function requeue (index, front) {
      if (acked.has(index) || queue.includes(index)) return
      front ? queue.unshift(index) : queue.push(index)
    }
    function onControl (m) {
      if (!m || typeof m.t !== 'string' || settled) return
      switch (m.t) {
        case 'hello':
          if (m.wantRoot && m.wantRoot !== header.chunkRoot) return fail('root_mismatch')
          startedAt = now(); sendManifest(); break
        case 'want': {
          const have = decodeBitmap(header.chunkCount, m.bitmap)
          acked.merge(have)
          if (m.mode === 'host-stream') {
            streamMode = true
            streamPlayheadSec = num(m.playheadSec, 0)
            if (Number.isSafeInteger(m.appendCursorChunk)) {
              streamAppendCursor = m.appendCursorChunk
            }
          }
          queue = orderQueue(have.missing().filter((i) => !inflight.has(i)))
          ev.emit('want', { missing: queue.length,
            haveChunks: have.haveCount(), stream: streamMode,
            head: queue.slice(0, 8) })
          pump(); break
        }
        case 'priority': {
          // Guest playhead moved (seek / steady playback): re-sort the
          // not-yet-sent queue around it. In-flight chunks finish.
          streamMode = true
          streamPlayheadSec = num(m.playheadSec, streamPlayheadSec)
          if (Number.isSafeInteger(m.appendCursorChunk)) {
            streamAppendCursor = m.appendCursorChunk
          }
          queue = orderQueue(queue)
          ev.emit('priority', { playheadSec: streamPlayheadSec,
            seek: !!m.seek, head: queue.slice(0, 8) })
          pump(); break
        }
        case 'ack': {
          const indices = Array.isArray(m.indices) ? m.indices : [m.index]
          for (const i of indices) {
            if (Number.isSafeInteger(i) && i >= 0 && i < header.chunkCount) {
              acked.set(i); inflight.delete(i)
            }
          }
          ev.emit('progress', progressOf(header, acked, startedAt, now()))
          pump(); break
        }
        case 'nack':
          if (Number.isSafeInteger(m.index)) {
            inflight.delete(m.index); requeue(m.index, true)
            ev.emit('nack', { index: m.index, reason: m.reason })
            pump()
          }
          break
        case 'pause': paused = true; ev.emit('paused', {}); break
        case 'resume': paused = false; ev.emit('resumed', {}); pump(); break
        case 'complete':
          settled = true; stopTimer()
          ev.emit('complete', { header,
            progress: progressOf(header, acked, startedAt, now()) })
          resolveDone({ header }); break
        case 'cancel': fail('cancelled_by_receiver'); break
        case 'error': fail('receiver_error:' + clampStr(m.code, 64)); break
      }
    }
    return {
      header, done,
      on: ev.on.bind(ev),
      start () {
        if (started) return done
        started = true
        o.channel.onMessage((kind, payload) => {
          if (kind === 'control') onControl(payload)
        })
        timer = setInterval(() => {
          const t = now()
          for (const [index, rec] of [...inflight]) {
            if (t - rec.sentAt > ackTimeoutMs) {
              inflight.delete(index)
              if (rec.retries >= maxRetries) return fail('ack_timeout')
              requeue(index, true)
              ev.emit('retry', { index, retries: rec.retries + 1 })
            }
          }
          pump()
        }, Math.min(1000, Math.max(50, ackTimeoutMs / 4)))
        if (timer.unref) timer.unref()
        return done
      },
      pause () { paused = true },
      resume () { paused = false; pump() },
      cancel () { fail('cancelled') },
      progress () { return progressOf(header, acked, startedAt, now()) },
      queueHead (n) { return queue.slice(0, n || 8) },
      get streamMode () { return streamMode }
    }
  }

  function createTransferReceiver (opts) {
    const o = opts || {}
    if (!o.channel || !o.store) throw new Error('channel and store required')
    const ev = emitter(o.onEvent)
    const now = o.now || (() => Date.now())
    const expected = o.expectedHeader || null // from room hostFile, if known
    const ackEvery = o.ackEveryChunks || (o.channel.kind === 'relay' ? 8 : 1)
    const metaEvery = o.metaEveryChunks || 1
    let header = null; let hashes = null; let pagesSeen = 0; let pagesTotal = 0
    let proofMode = false // relay fallback: per-chunk Merkle proofs, no hash list
    const proofs = new Map() // index -> [{hash,side}]
    const recordedHashes = {} // index -> leaf hex verified via proof (meta)
    let bitmap = null; let startedAt = now(); let settled = false
    let paused = false; let helloTimer = null; let ackPending = []
    let sinceMeta = 0; let writeChain = Promise.resolve()
    let finalHashChecked = false
    const stream = o.stream || null // {playheadSec, appendCursorChunk}
    let streamReadySent = false
    let lastPriorityAt = 0; let lastPriorityChunk = -1
    const assemblies = new Map()
    const stats = { badChunks: 0, duplicateChunks: 0, frames: 0 }
    let resolveDone; let rejectDone
    const done = new Promise((res, rej) => { resolveDone = res; rejectDone = rej })
    done.catch(() => {})

    function fail (code) {
      if (settled) return
      settled = true; stopHello()
      ev.emit('error', { code })
      try { o.channel.sendControl({ t: 'error', code }) } catch (_) {}
      rejectDone(new Error(code))
    }
    function stopHello () { if (helloTimer) { clearInterval(helloTimer); helloTimer = null } }
    async function saveMeta () {
      await o.store.saveMeta({ v: 1, chunkRoot: header.chunkRoot,
        sha256: header.sha256, sizeBytes: header.sizeBytes,
        chunkBytes: header.chunkBytes, container: header.container,
        bitmap: bitmap.encode(),
        // Proof mode only: leaf hashes already verified, so resume and
        // final repair can re-check held chunks without the hash list.
        ...(proofMode ? { chunkHashes: recordedHashes } : {}),
        updatedAt: now() })
    }
    function flushAcks () {
      if (!ackPending.length) return
      o.channel.sendControl({ t: 'ack', indices: ackPending.splice(0) })
    }
    function streamPlayhead () {
      if (!stream) return 0
      return typeof stream.playheadSec === 'function'
        ? num(stream.playheadSec(), 0) : num(stream.playheadSec, 0)
    }
    function streamCursor () {
      if (!stream) return 0
      return typeof stream.appendCursorChunk === 'function'
        ? stream.appendCursorChunk() : num(stream.appendCursorChunk, 0)
    }
    function sendWant () {
      flushAcks()
      o.channel.sendControl({ t: 'want', bitmap: bitmap.encode(),
        haveCount: bitmap.haveCount(),
        ...(stream ? { mode: 'host-stream',
          playheadSec: streamPlayhead(),
          appendCursorChunk: streamCursor() } : {}) })
      ev.emit('want-sent', { missing: bitmap.missing().length,
        stream: !!stream })
    }
    // Tell the host where the playhead is so chunk requests stay
    // prioritised around it. Seeks go immediately; steady playback
    // updates at most once a second and only when the chunk changed.
    function sendPriority (sec, seek) {
      if (!header || settled) return false
      const t = now()
      const chunk = chunkIndexAtTime(header, sec)
      if (!seek && chunk === lastPriorityChunk &&
          t - lastPriorityAt < 1000) return false
      if (!seek && t - lastPriorityAt < 250) return false
      lastPriorityAt = t; lastPriorityChunk = chunk
      try {
        o.channel.sendControl({ t: 'priority',
          playheadSec: Math.max(0, num(sec, 0)), seek: !!seek,
          appendCursorChunk: streamCursor() })
      } catch (_) { return false }
      ev.emit('priority-sent', { playheadSec: sec, seek: !!seek, chunk })
      return true
    }
    async function verifyExisting () {
      // Resume trust-but-verify: re-hash chunks the bitmap claims. A
      // truncated/corrupt partial file loses those bits and re-requests.
      if (o.verifyExisting === 'none' || !bitmap.haveCount()) return
      for (let i = 0; i < header.chunkCount; i++) {
        if (!bitmap.has(i)) continue
        const len = chunkLengthAt(header, i)
        let ok = false
        try {
          const bytes = toBytes(await o.store.readAt(i * header.chunkBytes, len))
          const want = (hashes && hashes[i]) || recordedHashes[i]
          ok = bytes.length === len && isHex64(want) &&
            await verifyChunk(bytes, want, o.hashFn)
        } catch (_) { ok = false }
        if (!ok) { bitmap.set(i, false); stats.badChunks++ }
      }
    }
    async function onManifestEnd () {
      if (!header) return fail('manifest_incomplete')
      if (!proofMode) {
        if (!hashes || hashes.some((h) => !isHex64(h))) {
          return fail('manifest_incomplete')
        }
        const root = await merkleRoot(hashes, o.hashFn)
        if (root !== header.chunkRoot) return fail('root_mismatch')
      }
      await o.store.open(header.sizeBytes)
      const meta = await o.store.loadMeta().catch(() => null)
      bitmap = createBitmap(header.chunkCount)
      if (meta && meta.chunkRoot === header.chunkRoot &&
          meta.sizeBytes === header.sizeBytes &&
          meta.chunkBytes === header.chunkBytes) {
        bitmap = decodeBitmap(header.chunkCount, meta.bitmap)
        if (meta.chunkHashes && typeof meta.chunkHashes === 'object') {
          for (const [k, v] of Object.entries(meta.chunkHashes)) {
            if (isHex64(v)) recordedHashes[k] = v
          }
        }
        ev.emit('resuming', { haveChunks: bitmap.haveCount(),
          totalChunks: header.chunkCount })
      }
      await verifyExisting()
      await saveMeta()
      ev.emit('manifest', { header, progress: progressOf(header, bitmap, startedAt, now()) })
      if (bitmap.isComplete()) return finalVerify()
      sendWant()
    }
    async function finalVerify () {
      flushAcks()
      if (o.finalHashCheck !== false && o.store.readAt) {
        const full = new Sha256(); const bad = []
        for (let i = 0; i < header.chunkCount; i++) {
          const len = chunkLengthAt(header, i)
          const bytes = toBytes(await o.store.readAt(i * header.chunkBytes, len))
          const want = (hashes && hashes[i]) || recordedHashes[i]
          if (bytes.length !== len || !isHex64(want) ||
              !await verifyChunk(bytes, want, o.hashFn)) bad.push(i)
          else full.update(bytes)
        }
        if (bad.length) {
          for (const i of bad) bitmap.set(i, false)
          stats.badChunks += bad.length
          await saveMeta()
          ev.emit('repair', { badChunks: bad })
          return sendWant()
        }
        if (full.digestHex() !== header.sha256) return fail('final_hash_mismatch')
        finalHashChecked = true
      }
      await saveMeta()
      settled = true; stopHello()
      o.channel.sendControl({ t: 'complete', sha256: header.sha256 })
      const result = { header, finalHashChecked, stats,
        progress: progressOf(header, bitmap, startedAt, now()) }
      ev.emit('complete', result)
      resolveDone(result)
    }
    async function handleChunk (index, chunkLen, bytes) {
      if (bitmap.has(index)) {
        stats.duplicateChunks++
        ackPending.push(index); flushAcks(); return
      }
      const leaf = o.hashFn ? await o.hashFn(bytes) : sha256HexSync(bytes)
      const want = (hashes && hashes[index]) || null
      const verified = want
        ? timingSafeEqualBytes(hexToBytes(leaf), hexToBytes(want))
        : verifyMerkleProofSync(leaf, proofs.get(index), header.chunkRoot)
      if (!verified) {
        stats.badChunks++
        ev.emit('bad-chunk', { index })
        o.channel.sendControl({ t: 'nack', index, reason: 'hash_mismatch' })
        return
      }
      recordedHashes[index] = leaf
      // Verified BEFORE writing — the core transfer invariant.
      await o.store.writeAt(index * header.chunkBytes, bytes)
      bitmap.set(index)
      if (++sinceMeta >= metaEvery) { sinceMeta = 0; await saveMeta() }
      ackPending.push(index)
      if (ackPending.length >= ackEvery) flushAcks()
      ev.emit('progress', progressOf(header, bitmap, startedAt, now()))
      ev.emit('chunk', { index, bytes })
      if (stream) {
        const buf = streamBufferState(header, bitmap,
          { playheadSec: streamPlayhead() })
        ev.emit('stream-buffer', buf)
        if (buf.readyToPlay && !streamReadySent) {
          streamReadySent = true
          ev.emit('stream-ready', buf)
        }
      }
      if (bitmap.isComplete()) await finalVerify()
    }
    async function onBinary (raw) {
      stats.frames++
      if (!header || !bitmap || settled) return
      const frame = decodeChunkFrame(raw)
      if (!frame || frame.index >= header.chunkCount) return
      const wantLen = chunkLengthAt(header, frame.index)
      if (frame.chunkLen !== wantLen) {
        o.channel.sendControl({ t: 'nack', index: frame.index, reason: 'bad_length' })
        return
      }
      let payload = frame.payload
      if (frame.encrypted) {
        if (!o.cipher) return fail('encrypted_without_key')
        try {
          payload = await o.cipher.decryptPayload(
            payload, frame.index, frame.subIndex, frame.chunkLen)
        } catch (_) {
          o.channel.sendControl({ t: 'nack', index: frame.index, reason: 'decrypt_failed' })
          return
        }
      }
      let asm = assemblies.get(frame.index)
      if (!asm || asm.subCount !== frame.subCount) {
        asm = { subCount: frame.subCount, parts: new Map() }
        assemblies.set(frame.index, asm)
      }
      asm.parts.set(frame.subIndex, toBytes(payload).slice())
      if (asm.parts.size < asm.subCount) return
      assemblies.delete(frame.index)
      const parts = []
      for (let s = 0; s < asm.subCount; s++) parts.push(asm.parts.get(s))
      const bytes = concatBytes(parts)
      if (bytes.length !== wantLen) {
        o.channel.sendControl({ t: 'nack', index: frame.index, reason: 'bad_length' })
        return
      }
      // Serialize writes: OPFS/FSA writables dislike concurrent writes.
      writeChain = writeChain.then(() => handleChunk(frame.index, wantLen, bytes))
        .catch((e) => fail(e.message || 'write_failed'))
      await writeChain
    }
    function onControl (m) {
      if (!m || typeof m.t !== 'string' || settled) return
      switch (m.t) {
        case 'manifest': {
          const bad = validateManifestHeader(m.header, {
            maxBytes: o.maxBytes,
            expectedRoot: expected && expected.chunkRoot,
            expectedSha256: expected && expected.sha256 })
          if (bad) return fail(bad)
          header = manifestHeader(m.header)
          proofMode = !!m.proofMode
          hashes = proofMode ? null
            : new Array(header.chunkCount).fill(null)
          pagesSeen = 0
          pagesTotal = proofMode ? 0
            : Math.ceil(header.chunkCount / HASH_PAGE)
          stopHello()
          break
        }
        case 'proof': // relay adapter: Merkle proof for one chunk
          if (Number.isSafeInteger(m.index) && Array.isArray(m.proof)) {
            proofs.set(m.index, m.proof)
          }
          break
        case 'hashes': {
          if (!header || !Array.isArray(m.hashes) ||
              m.page < 0 || m.page >= pagesTotal) return
          const start = m.page * HASH_PAGE
          const want = Math.min(HASH_PAGE, header.chunkCount - start)
          if (m.hashes.length !== want) return fail('bad_hash_page')
          m.hashes.forEach((h, i) => { hashes[start + i] = h })
          pagesSeen++
          break
        }
        case 'manifest-end':
          if (!proofMode && pagesSeen < pagesTotal) {
            return fail('manifest_incomplete')
          }
          onManifestEnd().catch((e) => fail(e.message || 'manifest_failed'))
          break
        case 'error': fail('sender_error:' + clampStr(m.code, 64)); break
        case 'cancel': fail('cancelled_by_sender'); break
      }
    }
    return {
      done, stats,
      on: ev.on.bind(ev),
      get header () { return header },
      start () {
        startedAt = now()
        o.channel.onMessage((kind, payload) => {
          if (kind === 'control') onControl(payload)
          else onBinary(payload).catch((e) => fail(e.message || 'chunk_failed'))
        })
        const hello = () => {
          try {
            o.channel.sendControl({ t: 'hello', v: 1,
              wantRoot: expected && expected.chunkRoot,
              channel: o.channel.kind })
          } catch (_) {}
        }
        hello()
        // Sender session / DataChannel may not exist yet on first hello.
        helloTimer = setInterval(() => { if (!header) hello() },
          o.helloRetryMs || 3000)
        if (helloTimer.unref) helloTimer.unref()
        return done
      },
      pause () { paused = true; o.channel.sendControl({ t: 'pause' }) },
      resume () {
        paused = false
        o.channel.sendControl({ t: 'resume' })
        if (bitmap && !bitmap.isComplete()) sendWant()
      },
      cancel () {
        try { o.channel.sendControl({ t: 'cancel' }) } catch (_) {}
        fail('cancelled')
      },
      progress () {
        return header && bitmap
          ? progressOf(header, bitmap, startedAt, now()) : null
      },
      bitmap () { return bitmap },
      setPlayhead (sec, opts) {
        return sendPriority(sec, opts && opts.seek)
      },
      streamBuffer () {
        return header && bitmap ? streamBufferState(header, bitmap,
          { playheadSec: streamPlayhead() }) : null
      },
      async finalize () {
        if (!settled || !bitmap || !bitmap.isComplete()) {
          throw new Error('transfer_not_complete')
        }
        return o.store.finalize()
      }
    }
  }

  // ---------- WebRTC DataChannel (primary transfer path) ----------
  // Signaling rides the relay `signal` message; media/file bytes never do.
  // TURN servers/credentials are injected (config endpoint), never baked
  // into the client. STUN-only default: symmetric NAT / CGNAT guests will
  // fail ICE and fall back to the encrypted relay (or need TURN budget).
  function createRtcTransferChannel (opts) {
    const o = opts || {}
    if (!o.party || !o.peerId) throw new Error('party and peerId required')
    const PC = o.RTCPeerConnectionImpl ||
      (typeof RTCPeerConnection !== 'undefined' ? RTCPeerConnection : null)
    if (!PC) throw new Error('webrtc_unavailable')
    const pc = new PC({ iceServers: o.iceServers || DEFAULT_ICE_SERVERS })
    const ev = emitter(o.onEvent)
    let dc = null; let channel = null; let closed = false
    let remoteSet = false; const pendingIce = []
    let resolveReady; let rejectReady
    const ready = new Promise((res, rej) => { resolveReady = res; rejectReady = rej })
    ready.catch(() => {})
    const timeout = setTimeout(() => {
      if (!channel) rejectReady(new Error('rtc_timeout'))
    }, o.timeoutMs || 20000)
    if (timeout.unref) timeout.unref()

    function signal (data) {
      // Canonical signal payload (core/room.mjs): kind offer|answer|ice.
      if (data.sdp) {
        o.party.signal(o.peerId, { kind: data.sdp.type, sdp: data.sdp })
      } else if (data.candidate) {
        o.party.signal(o.peerId, { kind: 'ice', candidate: data.candidate })
      }
    }
    function wireChannel (ch) {
      dc = ch
      dc.onopen = () => {
        clearTimeout(timeout)
        channel = dataChannelAdapter(dc)
        ev.emit('open', {})
        resolveReady(channel)
      }
      dc.onclose = () => ev.emit('channel-closed', {})
      dc.onerror = () => ev.emit('channel-error', {})
    }
    pc.onicecandidate = (e) => {
      if (e.candidate) signal({ candidate: e.candidate.toJSON ? e.candidate.toJSON() : e.candidate })
    }
    pc.onconnectionstatechange = () => {
      ev.emit('connection-state', { state: pc.connectionState })
      if (pc.connectionState === 'failed' && !channel) {
        clearTimeout(timeout); rejectReady(new Error('rtc_failed'))
      }
      if (pc.connectionState === 'disconnected' && o.initiator &&
          typeof pc.restartIce === 'function') {
        try { pc.restartIce() } catch (_) {}
      }
    }
    pc.ondatachannel = (e) => wireChannel(e.channel)
    async function flushIce () {
      while (pendingIce.length) {
        try { await pc.addIceCandidate(pendingIce.shift()) } catch (_) {}
      }
    }
    const onSignal = async (m) => {
      if (closed || m.from !== o.peerId || !m.data) return
      // Canonical {kind:'offer'|'answer',sdp} / {kind:'ice',candidate};
      // legacy {wp:1,kind:'rtc',sdp|candidate} still accepted inbound.
      const d = m.data
      const sdp = (d.kind === 'offer' || d.kind === 'answer' ||
        (d.wp === 1 && d.kind === 'rtc')) ? d.sdp : null
      const candidate = (d.kind === 'ice' ||
        (d.wp === 1 && d.kind === 'rtc')) ? d.candidate : null
      if (!sdp && !candidate) return
      try {
        if (sdp) { m = { ...m, data: { ...d, sdp, candidate } }
          await pc.setRemoteDescription(m.data.sdp)
          remoteSet = true; await flushIce()
          if (m.data.sdp.type === 'offer') {
            const answer = await pc.createAnswer()
            await pc.setLocalDescription(answer)
            signal({ sdp: pc.localDescription })
          }
        } else if (candidate) {
          if (remoteSet) await pc.addIceCandidate(candidate)
          else pendingIce.push(candidate)
        }
      } catch (e) {
        ev.emit('signaling-error', { message: e.message })
        if (!channel) rejectReady(e)
      }
    }
    o.party.on('signal', onSignal)
    if (o.initiator) {
      wireChannel(pc.createDataChannel(o.label || 'seb-watch-party',
        { ordered: true }))
      pc.createOffer()
        .then((offer) => pc.setLocalDescription(offer))
        .then(() => signal({ sdp: pc.localDescription }))
        .catch((e) => rejectReady(e))
    }
    return {
      ready, peerConnection: pc,
      get channel () { return channel },
      on: ev.on.bind(ev),
      async stats () {
        if (typeof pc.getStats !== 'function') return null
        const report = await pc.getStats()
        let pair = null
        report.forEach((r) => {
          if (r.type === 'candidate-pair' && r.state === 'succeeded') pair = r
        })
        return pair ? { bytesSent: pair.bytesSent, bytesReceived: pair.bytesReceived,
          currentRoundTripTime: pair.currentRoundTripTime } : null
      },
      close () {
        closed = true; clearTimeout(timeout)
        if (o.party.off) o.party.off('signal', onSignal)
        try { if (dc) dc.close() } catch (_) {}
        try { pc.close() } catch (_) {}
      }
    }
  }
  // Try P2P first; on ICE timeout/failure return the relay channel so the
  // same sender/receiver sessions (and bitmap resume) work unchanged.
  async function connectTransferChannel (opts) {
    const o = opts || {}
    if (o.prefer !== 'relay') {
      let rtc = null
      try {
        rtc = createRtcTransferChannel(o)
        const channel = await rtc.ready
        return { channel, mode: 'webrtc', rtc }
      } catch (e) {
        if (rtc) rtc.close()
        if (o.allowRelayFallback === false) throw e
        return { channel: relayChannelAdapter(o), mode: 'relay',
          rtcError: e.message }
      }
    }
    return { channel: relayChannelAdapter(o), mode: 'relay' }
  }

  // ---------- sync / chat / reactions (party core) ----------
  function decideCorrection (driftMs) { // drift = local - expected
    const a = Math.abs(driftMs)
    if (a < 80) return { action: 'none' }
    if (a <= 400) return { action: 'rate', rate: driftMs > 0 ? 0.95 : 1.05 }
    if (a <= 1500) return { action: 'seek' }
    return { action: 'seek-and-rebuffer' }
  }
  function expectedPosition (state, serverNowMs) {
    if (!state.playing || serverNowMs <= state.serverTimeMs) return state.positionSec
    return state.positionSec + state.rate * (serverNowMs - state.serverTimeMs) / 1000
  }
  // Clock offset identical to relay/protocol.js estimateOffset().
  function estimateOffset (samples) {
    const usable = samples.map((s) => ({
      rtt: (s.t3 - s.t0) - (s.t2 - s.t1),
      offset: ((s.t1 - s.t0) + (s.t2 - s.t3)) / 2
    })).filter((s) => s.rtt >= 0).sort((a, b) => a.rtt - b.rtt)
    if (!usable.length) return null
    const best = usable.slice(0, Math.max(1, Math.ceil(usable.length / 2)))
      .map((s) => s.offset).sort((a, b) => a - b)
    return { offsetMs: best[Math.floor(best.length / 2)], rttMs: usable[0].rtt }
  }
  function tokenBucket (capacity, refillPerSec, now) {
    let tokens = capacity; let last = now()
    return { take () {
      const t = now()
      tokens = Math.min(capacity, tokens + (t - last) / 1000 * refillPerSec)
      last = t
      if (tokens < 1) return false
      tokens -= 1; return true
    } }
  }

  /*
   * opts: { relayUrl (base, e.g. 'wss://relay.example' — no path),
   *         player:{getState,play,pause,seek,setRate}, name,
   *         fetchImpl?, WebSocketImpl?, storage? {load,save,clear},
   *         now?, setTimeout?, clearTimeout?, entryTimeoutMs? }
   * player positions are SECONDS. Host/guest is decided by create vs join
   * (role is server-side; guests' sync is rejected). The party owns its
   * socket: it connects to /rooms/:code/ws once the code is known and
   * re-sends the entry/resume frame on every reconnect.
   */
  function createParty (opts) {
    const o = opts || {}
    if (!o.player) throw new Error('player required')
    const relayUrl = o.relayUrl
      ? String(o.relayUrl).replace(/\/+$/, '') : null
    const fetchImpl = o.fetchImpl ||
      (typeof fetch !== 'undefined' ? fetch : null)
    const storage = o.storage || null
    const now = o.now || (() => Date.now())
    const schedule = o.setTimeout || ((fn, ms) => setTimeout(fn, ms))
    const unschedule = o.clearTimeout || ((h) => clearTimeout(h))
    const listeners = {}
    const samples = []
    const chatBucket = tokenBucket(5, 1, now)       // mirrors relay limits
    const reactionBucket = tokenBucket(10, 2, now)
    let offsetMs = 0
    let epoch = -1
    let pendingStart = null
    let rateRestore = null
    let nudging = false
    let localOffsetSec = 0 // same-duration-different-file calibration
    let transport = null
    let entryPending = false
    let entryTimer = null
    let resumeAttempted = false
    let dead = false // fatal entry/resume error: stop reconnecting
    let connected = false // socket open (transport status)

    // Persist the newest resume credentials. Tokens rotate (memberToken
    // on every rejoin), so this runs on POST /rooms, room_created and
    // every joined — always with the freshest values we hold.
    function persist () {
      if (!storage) return
      try {
        storage.save({ role: party.role, code: party.code,
          memberId: party.memberId, memberToken: party.memberToken,
          hostToken: party.hostToken })
      } catch (_) {}
    }
    function loadStored () {
      try { return storage ? storage.load() : null } catch (_) { return null }
    }
    function entryFrame () {
      if (party.role === 'host') {
        return { type: 'host_attach', code: party.code,
          hostToken: party.hostToken, name: party.name }
      }
      if (party.memberId && party.memberToken) {
        resumeAttempted = true
        return { type: 'rejoin', code: party.code,
          memberId: party.memberId, memberToken: party.memberToken }
      }
      resumeAttempted = false
      return { type: 'join_room', code: party.code, name: party.name }
    }
    function entryDone () {
      entryPending = false
      if (entryTimer) { unschedule(entryTimer); entryTimer = null }
    }
    function connectRoom () {
      if (transport) { transport.close(); transport = null }
      dead = false
      transport = webSocketTransport(
        relayUrl + '/rooms/' + party.code + '/ws', o.WebSocketImpl, {
          reconnect: true,
          initialBackoffMs: o.initialBackoffMs,
          maxBackoffMs: o.maxBackoffMs,
          onStatus: (s) => {
            connected = s === 'open'
            party.emit('transport', s)
          },
          // First frame on every (re)connect is the entry/resume frame,
          // sent before the transport flushes queued in-room frames.
          onOpen: () => { if (!dead) party.send(entryFrame()) }
        })
      transport.onMessage((raw) => party.receive(raw))
      // A wrong code 404s the upgrade, which the browser WS API hides;
      // without this the UI would hang forever with no error.
      entryPending = true
      entryTimer = schedule(() => {
        if (!entryPending) return
        entryPending = false; dead = true
        if (transport) { transport.close(); transport = null }
        party.emit('error', 'entry_timeout')
      }, o.entryTimeoutMs || 15000)
      if (entryTimer && entryTimer.unref) entryTimer.unref()
    }

    const party = {
      name: clampStr(o.name || 'Guest', 40),
      role: null, code: null, memberId: null, hostFile: null, state: null,
      roster: [], verdict: null, hostToken: null, memberToken: null,
      // Shared control default: hostOnlyControl OFF unless host locks it.
      policy: { hostOnlyControl: false },
      chatHistory: [],
      on (ev, cb) { (listeners[ev] = listeners[ev] || []).push(cb); return party },
      off (ev, cb) {
        if (listeners[ev]) listeners[ev] = listeners[ev].filter((f) => f !== cb)
        return party
      },
      emit (ev, d) { for (const cb of listeners[ev] || []) { try { cb(d) } catch (_) {} } },
      // Volatile frames are dropped while the socket is down instead of
      // queueing in the transport and flushing stale on reconnect (a
      // pause pressed during an outage must not land minutes later).
      // Entry/chat/transfer frames still queue; entry is re-sent on open.
      send (obj) {
        if (!transport) return
        if (!connected && obj && (obj.type === 'sync' ||
            obj.type === 'heartbeat' || obj.type === 'time_ping' ||
            obj.type === 'reaction')) return
        transport.send(JSON.stringify(obj))
      },
      get connected () { return connected },
      serverNow () { return now() + offsetMs },
      clockOffsetMs () { return offsetMs },
      setLocalOffsetSec (sec) { localOffsetSec = num(sec, 0) },
      localOffsetSec () { return localOffsetSec },

      // Canonical create: HTTP POST /rooms, persist hostToken, then
      // ws /rooms/:code/ws + host_attach. Resolves with the POST body;
      // 'room' fires on room_created.
      async createRoom (file) {
        if (!fileIdentityValid(file)) throw new Error('bad_file_identity')
        if (!relayUrl || !fetchImpl) throw new Error('relay_not_configured')
        const httpBase = relayUrl
          .replace(/^wss:/, 'https:').replace(/^ws:/, 'http:')
        const res = await fetchImpl(httpBase + '/rooms', {
          method: 'POST',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({ file })
        })
        const data = await res.json().catch(() => ({}))
        if (!res.ok || !data.code || !data.hostToken) {
          throw new Error(data.error || ('create_failed_' + res.status))
        }
        party.role = 'host'; party.hostFile = file; party.code = data.code
        party.hostToken = data.hostToken
        party.memberId = null; party.memberToken = null
        persist()
        connectRoom()
        return data
      },
      joinRoom (code) {
        if (!relayUrl) throw new Error('relay_not_configured')
        const invite = parseInvite(code)
        const roomCode = invite ? invite.code
          : clampStr(code, 16).toUpperCase()
        party.role = 'guest'; party.code = roomCode; party.hostToken = null
        // Stored resume for this exact room (app restart, re-join after
        // a drop): rejoin restores slot/verdict instead of a fresh join.
        const stored = loadStored()
        if (stored && stored.role === 'guest' && stored.code === roomCode &&
            stored.memberId && stored.memberToken) {
          party.memberId = stored.memberId
          party.memberToken = stored.memberToken
        } else {
          party.memberId = null; party.memberToken = null
        }
        connectRoom()
        return invite
      },
      announceFile (file) { party.send({ type: 'announce_file', file }) },
      setReady (ready) { party.send({ type: 'ready', ready: !!ready }) },
      // Guest buffering: drop ready so the host/roster see it; the relay
      // ready barrier is the honest signal (no invented message type).
      setBuffering (buffering) {
        party.setReady(!buffering)
        party.emit('buffering', !!buffering)
      },
      lockRoom (locked) { party.send({ type: 'lock_room', locked: !!locked }) },
      // Host-only toggle: when ON, guest sync is rejected control_locked.
      // Default OFF = anyone can pause/play/seek/skip for everyone.
      setHostOnlyControl (locked) {
        party.send({ type: 'set_policy', hostOnlyControl: !!locked })
      },
      canControl () {
        return party.role === 'host' || !party.policy.hostOnlyControl
      },
      pingTime () { party.send({ type: 'time_ping', t0: now() }) },
      // WebRTC signaling, addressed inside the room. Canonical payload:
      // {kind:'offer'|'answer', sdp} or {kind:'ice', candidate}.
      signal (to, data) { party.send({ type: 'signal', to, data }) },
      // Host-only file transfer handshake (core/room.mjs canonical).
      transferOffer (to, manifest) {
        party.send({ type: 'transfer_offer', to, manifest })
      },
      transferAccept (bitmapB64) {
        party.send({ type: 'transfer_accept', bitmapB64 })
      },
      transferRequest (ranges) {
        party.send({ type: 'transfer_request', ranges })
      },
      transferProgress (haveCount, total) {
        party.send({ type: 'transfer_progress', haveCount, total })
      },
      transferComplete () { party.send({ type: 'transfer_complete' }) },
      transferDecline () { party.send({ type: 'transfer_decline' }) },
      // Encrypted subframe relay (host -> guest, quota'd, capped).
      sendChunkRelay (to, index, dataB64) {
        party.send({ type: 'chunk_relay', to, index, dataB64 })
      },
      // Binary chunk frame (host -> accepted guest, relay fallback).
      sendBinary (bytes) {
        if (transport) transport.sendBinary(toBytes(bytes))
      },
      leave () {
        dead = true; entryDone()
        if (transport) { transport.close(); transport = null }
        party.role = null; party.code = null; party.memberId = null
        party.hostToken = null; party.memberToken = null
        party.policy = { hostOnlyControl: false }
        if (storage) { try { storage.clear() } catch (_) {} }
      },

      // SHARED control: any member's sync is accepted (server rejects
      // guest sync only when host enabled hostOnlyControl). Epoch is
      // the seq; origin in the broadcast suppresses self-echo notices.
      sync (action, positionSec, rate, extra) {
        const st = o.player.getState()
        party.send({ type: 'sync', action,
          positionSec: positionSec == null ? st.position : positionSec,
          rate: rate == null ? (st.rate || 1) : rate, ...(extra || {}) })
      },
      skip (deltaSec) { party.sync('skip', null, null, { deltaSec }) },
      // Convenience: apply locally AND broadcast; the scheduled echo
      // then aligns everyone (incl. originator) to the same instant.
      play () { o.player.play(); party.sync('play') },
      pause () { o.player.pause(); party.sync('pause') },
      seek (sec) { o.player.seek(sec); party.sync('seek', sec) },
      setRate (rate) { o.player.setRate(rate); party.sync('rate', null, rate) },
      hostPlay () { party.play() },
      hostPause () { party.pause() },
      hostSeek (sec) { party.seek(sec) },
      hostSetRate (rate) { party.setRate(rate) },
      heartbeat () {
        if (party.role !== 'host' || epoch < 0) return
        party.send({ type: 'heartbeat',
          positionSec: o.player.getState().position, epoch })
      },
      // Periodic drift check between heartbeats (1 s in the UI). Host
      // is the heartbeat anchor, so only guests drift-correct.
      checkDrift () {
        if (party.role !== 'guest' || !party.state || !party.state.playing) {
          return 'idle'
        }
        return party.applyState(party.state, { driftOnly: true })
      },
      startLoops (loopOpts) {
        const lo = loopOpts || {}
        const timers = []
        const every = (ms, fn) => {
          if (!ms) return
          const t = setInterval(fn, ms)
          if (t.unref) t.unref()
          timers.push(t)
        }
        party.pingTime()
        every(lo.clockMs == null ? 60000 : lo.clockMs, () => party.pingTime())
        every(lo.heartbeatMs == null ? 5000 : lo.heartbeatMs,
          () => party.heartbeat())
        every(lo.driftMs == null ? 1000 : lo.driftMs, () => party.checkDrift())
        return () => timers.forEach(clearInterval)
      },
      chat (text) {
        const t = clampStr(text, MAX_CHAT).trim()
        if (!t || !chatBucket.take()) return false
        party.send({ type: 'chat', text: t })
        return true
      },
      react (emoji) {
        if (!REACTIONS.includes(emoji) || !reactionBucket.take()) return false
        party.send({ type: 'reaction', emoji })
        return true
      },

      applyState (state, applyOpts) {
        if (!state || num(state.epoch, -1) < epoch) return 'stale-epoch'
        epoch = num(state.epoch, epoch)
        party.state = state
        // Shared control: host applies guest commands too. Own echo is
        // idempotent (same scheduled state); stale epochs dropped above.
        const serverNow = party.serverNow()
        const mine = o.player.getState()
        // Scheduled start: pre-seek, hold paused, play at the deadline so
        // every device begins together (relay: play +1500ms, seek +1200ms).
        if (state.playing && state.serverTimeMs > serverNow &&
            !(applyOpts && applyOpts.driftOnly)) {
          if (pendingStart) unschedule(pendingStart)
          if (rateRestore) { unschedule(rateRestore); rateRestore = null }
          o.player.pause()
          o.player.seek(state.positionSec + localOffsetSec)
          o.player.setRate(state.rate || 1)
          nudging = false
          pendingStart = schedule(() => { pendingStart = null; o.player.play() },
            state.serverTimeMs - serverNow)
          party.emit('scheduled', {
            startsInMs: state.serverTimeMs - serverNow,
            serverTimeMs: state.serverTimeMs,
            positionSec: state.positionSec })
          return 'scheduled'
        }
        if (pendingStart && !(applyOpts && applyOpts.driftOnly)) {
          unschedule(pendingStart); pendingStart = null
        }
        const want = expectedPosition(state, serverNow) + localOffsetSec
        if (!(applyOpts && applyOpts.driftOnly) &&
            state.playing === mine.paused) {
          state.playing ? o.player.play() : o.player.pause()
        }
        const driftMs = (mine.position - want) * 1000
        const fix = decideCorrection(driftMs)
        if (fix.action === 'rate' && state.playing) {
          o.player.setRate((state.rate || 1) * fix.rate); nudging = true
          // Restore the true rate once the nudge has eaten the drift,
          // even if the next heartbeat is seconds away.
          if (rateRestore) unschedule(rateRestore)
          const catchUpMs = Math.min(30000,
            Math.abs(driftMs) / Math.abs(1 - fix.rate))
          rateRestore = schedule(() => {
            rateRestore = null
            if (nudging) { o.player.setRate(state.rate || 1); nudging = false }
          }, catchUpMs)
        } else if (fix.action === 'seek' || fix.action === 'seek-and-rebuffer') {
          o.player.seek(Math.max(0, want))
          if (fix.action === 'seek-and-rebuffer') {
            party.emit('rebuffer', { driftMs, wantSec: want })
          }
          if (nudging) { o.player.setRate(state.rate || 1); nudging = false }
        } else if (nudging) {
          o.player.setRate(state.rate || 1); nudging = false
        }
        return fix.action
      },

      receive (raw) {
        if (raw instanceof ArrayBuffer || ArrayBuffer.isView(raw)) {
          party.emit('binary', toBytes(raw)); return null
        }
        if (typeof Blob !== 'undefined' && raw instanceof Blob) {
          raw.arrayBuffer()
            .then((b) => party.emit('binary', new Uint8Array(b)))
            .catch(() => {})
          return null
        }
        let m
        try { m = typeof raw === 'string' ? JSON.parse(raw) : raw } catch (_) { return null }
        if (!m || typeof m.type !== 'string') return null
        switch (m.type) {
          case 'room_created':
            party.code = m.code; party.memberId = m.memberId
            // Newest hostToken wins, but room_created normally carries
            // none (hash-only server storage) — never overwrite the
            // persisted POST /rooms token with an absent/empty field.
            if (typeof m.hostToken === 'string' && m.hostToken) {
              party.hostToken = m.hostToken
            }
            party.roster = m.roster || []
            if (m.policy) party.policy = { ...party.policy, ...m.policy }
            epoch = num(m.state && m.state.epoch, 0); party.state = m.state
            entryDone(); resumeAttempted = false; persist()
            party.emit('room', { code: m.code, hostToken: party.hostToken,
              roster: m.roster, rejoined: !!m.rejoined })
            break
          case 'joined':
            party.code = m.code; party.memberId = m.memberId
            // memberToken rotates on every rejoin: persist the newest
            // from EVERY joined or the next reconnect uses a dead token.
            if (typeof m.memberToken === 'string' && m.memberToken) {
              party.memberToken = m.memberToken
            }
            party.hostFile = m.hostFile; party.roster = m.roster || []
            if (m.policy) party.policy = { ...party.policy, ...m.policy }
            entryDone(); resumeAttempted = false; persist()
            party.emit('joined', { code: m.code, hostFile: m.hostFile,
              roster: m.roster, rejoined: !!m.rejoined })
            party.applyState(m.state) // late joiner lands at expected position
            break
          case 'roster':
            party.roster = m.roster || []; party.emit('roster', party.roster); break
          case 'file_verdict':
            party.verdict = m.verdict; party.emit('file_verdict', m.verdict); break
          case 'sync': {
            const how = party.applyState(m.state)
            party.emit('sync', { how, state: m.state,
              action: m.action, origin: m.origin })
            // Origin notice (toast + chat system line in glue), never
            // for own echo or heartbeat re-anchors.
            if (m.action && m.action !== 'heartbeat' && m.origin &&
                m.origin.memberId !== party.memberId) {
              party.emit('control', { action: m.action,
                deltaSec: m.deltaSec, origin: m.origin,
                positionSec: m.state && m.state.positionSec })
            }
            break
          }
          case 'policy':
            party.policy = { ...party.policy, ...(m.policy || {}) }
            party.emit('policy', party.policy)
            break
          case 'chat': {
            const msg = { from: m.from, name: clampStr(m.name, 40),
              text: clampStr(m.text, MAX_CHAT) } // render as TEXT, never HTML
            party.chatHistory.push(msg)
            if (party.chatHistory.length > 200) party.chatHistory.shift()
            party.emit('chat', msg)
            break
          }
          case 'reaction':
            if (REACTIONS.includes(m.emoji)) {
              party.emit('reaction', { from: m.from, emoji: m.emoji,
                positionSec: num(m.positionSec, 0) })
            }
            break
          case 'signal':
            party.emit('signal', { from: m.from, data: m.data }); break
          case 'chunk':
            party.emit('chunk', { from: m.from, index: m.index,
              dataB64: m.dataB64 }); break
          case 'transfer_offer':
            party.emit('transfer_offer',
              { from: m.from, manifest: m.manifest }); break
          case 'transfer_accept':
            party.emit('transfer_accept', { from: m.from,
              bitmapB64: m.bitmapB64, haveCount: m.haveCount }); break
          case 'transfer_request':
            party.emit('transfer_request',
              { from: m.from, ranges: m.ranges }); break
          case 'transfer_progress':
            party.emit('transfer_progress', { from: m.from,
              haveCount: m.haveCount, total: m.total }); break
          case 'transfer_complete':
            party.emit('transfer_complete', { from: m.from }); break
          case 'transfer_decline':
            party.emit('transfer_decline', { from: m.from }); break
          case 'room_locked': party.emit('room_locked', !!m.locked); break
          case 'room_closed':
          case 'kicked': {
            // Room/membership is gone: reconnecting would resend a
            // doomed entry frame forever. Stop, drop stored resume.
            entryDone(); dead = true
            if (transport) { transport.close(); transport = null }
            if (storage) { try { storage.clear() } catch (_) {} }
            party.emit(m.type, m.reason)
            break
          }
          case 'time_pong': {
            samples.push({ t0: m.t0, t1: m.t1, t2: m.t2, t3: now() })
            if (samples.length > 9) samples.shift()
            const est = estimateOffset(samples)
            if (est) offsetMs = est.offsetMs
            break
          }
          case 'error': {
            // Stored guest resume is dead (rotated elsewhere / grace
            // lapsed): fall back to a fresh join on the same socket
            // instead of failing the whole entry.
            if (resumeAttempted && party.role === 'guest' &&
                (m.code === 'bad_member_token' ||
                 m.code === 'resume_expired')) {
              resumeAttempted = false
              party.memberId = null; party.memberToken = null; persist()
              party.send({ type: 'join_room', code: party.code,
                name: party.name })
              break
            }
            // Fatal entry/resume errors: reconnecting would resend the
            // same doomed host_attach/join forever. Stop and surface.
            if (entryPending && (m.code === 'bad_host_token' ||
                m.code === 'room_closed' || m.code === 'room_full' ||
                m.code === 'room_locked')) {
              entryDone(); dead = true
              if (transport) { transport.close(); transport = null }
              if (storage) { try { storage.clear() } catch (_) {} }
            }
            party.emit('error', m.code)
            break
          }
          default: party.emit('unknown', m)
        }
        return m
      }
    }
    return party
  }

  // Adapter onto SeB's window.seb bridge — identical for mpv (Electron
  // Windows/Linux) and <video> (Web) because platform.js unifies them.
  // getState reads app.js `state` ({pos,duration} ms, paused, speed).
  // NOTE app.js seekTo() special-cases web; going through seb.cmd('seek')
  // is still correct on web: platform.js cmd() seeks the <video> itself.
  function sebPlayerAdapter (seb, getState) {
    return {
      getState () {
        const s = getState() || {}
        return { position: num(s.pos, 0) / 1000, duration: num(s.duration, 0) / 1000,
          paused: !!s.paused, rate: num(s.speed, 1) || 1 }
      },
      play () { seb.cmd('set_property', 'pause', false) },
      pause () { seb.cmd('set_property', 'pause', true) },
      seek (sec) { seb.cmd('seek', Math.max(0, sec), 'absolute') },
      setRate (r) { seb.cmd('set_property', 'speed', r) }
    }
  }

  function webSocketTransport (url, WebSocketImpl, opts) {
    const o = (WebSocketImpl && typeof WebSocketImpl === 'object')
      ? WebSocketImpl : (opts || {})
    const WS = (typeof WebSocketImpl === 'function' ? WebSocketImpl : null) ||
      o.WebSocketImpl ||
      (typeof WebSocket !== 'undefined' ? WebSocket : null)
    if (!WS) throw new Error('WebSocket unavailable')
    const queue = []
    let cb = null; let ws = null; let closedByUser = false
    let backoff = o.initialBackoffMs || 1000
    let reconnectTimer = null
    function connect () {
      ws = new WS(url)
      try { ws.binaryType = 'arraybuffer' } catch (_) {}
      ws.onopen = () => {
        backoff = o.initialBackoffMs || 1000
        // onOpen first: the party's entry/resume frame must precede any
        // queued in-room frames or the server sees them as not_in_room.
        if (o.onOpen) o.onOpen()
        for (const q of queue.splice(0)) ws.send(q)
        if (o.onStatus) o.onStatus('open')
      }
      ws.onmessage = (e) => { if (cb) cb(e.data) }
      ws.onclose = () => {
        if (o.onStatus) o.onStatus('closed')
        if (!closedByUser && o.reconnect) {
          reconnectTimer = setTimeout(connect, backoff)
          if (reconnectTimer.unref) reconnectTimer.unref()
          backoff = Math.min(o.maxBackoffMs || 30000, backoff * 2)
        }
      }
      ws.onerror = () => { if (o.onStatus) o.onStatus('error') }
    }
    connect()
    return {
      send (s) {
        if (ws && ws.readyState === 1) ws.send(s)
        else if (queue.length < 1000) queue.push(s)
      },
      sendBinary (bytes) {
        // Never queued across a reconnect: entry frame + transfer
        // handshake must be re-established first (bitmap resume).
        if (ws && ws.readyState === 1) ws.send(toBytes(bytes))
      },
      onMessage (fn) { cb = fn },
      close () {
        closedByUser = true
        if (reconnectTimer) clearTimeout(reconnectTimer)
        try { if (ws) ws.close() } catch (_) {}
      },
      get socket () { return ws }
    }
  }

  return { REACTIONS, MAX_CHAT, CHUNK_BYTES, SUBFRAME_BYTES, RELAY_FRAME_CAP,
    MAX_TRANSFER_BYTES, DEFAULT_ICE_SERVERS,
    Sha256, sha256Hex, sha256HexSync, merkleRoot, merkleRootSync,
    bytesToBase64, base64ToBytes, bytesToBase64Url, base64UrlToBytes,
    bytesToHex, hexToBytes, concatBytes,
    fileIdentityValid, matchVerdict, chunkCountFor, chunkLengthAt,
    validateManifestHeader, manifestHeader, identityFromManifest,
    buildManifest, verifyChunk,
    createBitmap, decodeBitmap, haveBytes,
    encodeChunkFrame, decodeChunkFrame,
    merkleProofSync, verifyMerkleProofSync,
    coreManifestFromHeader, headerFromCoreManifest,
    encodeCoreChunkFrame, decodeCoreChunkFrame,
    generateTransferKey, createAesGcmCipher, buildInviteLink, parseInvite,
    blobSource, memorySource, electronSource, normalizeSource,
    memoryStore, writableHandleStore, openOpfsStore,
    openFileSystemAccessStore, pickSaveFileStore, electronStore,
    ensureHandlePermission, detectStorageSupport, ensureStorageSpace,
    localStorageMetaStore,
    memoryChannelPair, dataChannelAdapter, relayChannelAdapter,
    createTransferSender, createTransferReceiver,
    PARTY_MODES, normalizePartyMode, streamInitChunks,
    chunkIndexAtTime, timeAtChunk, streamChunkOrder, streamBufferState,
    sniffStreamContainer, mseStreamSupport, createMseStreamPlayer,
    mp4Boxes, extractBox,
    createRtcTransferChannel, connectTransferChannel,
    decideCorrection, expectedPosition, estimateOffset,
    createParty, sebPlayerAdapter, webSocketTransport }
})

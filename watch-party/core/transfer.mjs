// SeB Watch Party — file-transfer core (platform-agnostic reference impl).
// Runs unchanged in Node >=18, Cloudflare Workers, and browsers: only
// WebCrypto (crypto.subtle) + standard JS. Android/Windows/Linux clients port
// this logic 1:1; the wire formats below are the contract.
//
// Model: host splits its local file into fixed-size chunks, SHA-256 per chunk,
// Merkle root over chunk hashes (odd node duplicated — same convention as
// relay/protocol.js). Guest verifies every chunk against a Merkle proof (or
// the manifest hash list) BEFORE writing it, tracks a have-bitmap, and resumes
// from that bitmap after any disconnect. Nothing here stores or sends a file;
// it produces/consumes chunk bytes the caller moves over P2P or the relay.

export const CHUNK_BYTES = 256 * 1024;
export const MIN_CHUNK_BYTES = 16 * 1024;
export const MAX_CHUNK_BYTES = 1024 * 1024;
export const MAX_FILE_BYTES = 64 * 1024 ** 3; // sanity cap, disk-fill guard

const subtle = globalThis.crypto.subtle;
const enc = new TextEncoder();

export const isHex64 = (s) => typeof s === 'string' && /^[0-9a-f]{64}$/.test(s);
export const toHex = (buf) =>
  [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, '0')).join('');
export const fromHex = (hex) => {
  const out = new Uint8Array(hex.length / 2);
  for (let i = 0; i < out.length; i++) out[i] = parseInt(hex.substr(i * 2, 2), 16);
  return out;
};

export async function sha256Hex(data) {
  const bytes = typeof data === 'string' ? enc.encode(data) : data;
  return toHex(await subtle.digest('SHA-256', bytes));
}

// ---- base64url (no Buffer / btoa dependency; safe for large inputs) --------
const B64 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_';
const B64_REV = Object.fromEntries([...B64].map((c, i) => [c, i]));
export function b64urlEncode(bytes) {
  let out = '';
  for (let i = 0; i < bytes.length; i += 3) {
    const a = bytes[i], b = bytes[i + 1], c = bytes[i + 2];
    out += B64[a >> 2] + B64[((a & 3) << 4) | ((b ?? 0) >> 4)];
    if (b !== undefined) out += B64[((b & 15) << 2) | ((c ?? 0) >> 6)];
    if (c !== undefined) out += B64[c & 63];
  }
  return out;
}
export function b64urlDecode(str) {
  if (typeof str !== 'string' || /[^A-Za-z0-9\-_]/.test(str)) throw new Error('bad_base64url');
  const out = [];
  let acc = 0, bits = 0;
  for (const ch of str) {
    acc = (acc << 6) | B64_REV[ch]; bits += 6;
    if (bits >= 8) { bits -= 8; out.push((acc >> bits) & 0xff); }
  }
  return new Uint8Array(out);
}

// ---- Merkle tree -----------------------------------------------------------
// Leaves are chunk SHA-256 hashes (hex). Parent = SHA-256(left || right);
// a lone odd node is paired with itself (matches relay/protocol.js).
async function parentHash(leftHex, rightHex) {
  const buf = new Uint8Array(64);
  buf.set(fromHex(leftHex), 0); buf.set(fromHex(rightHex), 32);
  return sha256Hex(buf);
}

export async function merkleRoot(chunkHashesHex) {
  if (!chunkHashesHex.length) return sha256Hex(new Uint8Array(0));
  let level = [...chunkHashesHex];
  while (level.length > 1) {
    const next = [];
    for (let i = 0; i < level.length; i += 2)
      next.push(await parentHash(level[i], level[i + 1] ?? level[i]));
    level = next;
  }
  return level[0];
}

// Proof = [{hash, side:'L'|'R'}] from leaf to root. Lets the guest verify a
// chunk against the announced root without receiving all chunk hashes
// (a 10 GB file has ~40k chunks; its proof is ~16 hashes).
export async function merkleProof(chunkHashesHex, index) {
  if (!Number.isSafeInteger(index) || index < 0 || index >= chunkHashesHex.length)
    throw new Error('bad_index');
  const proof = [];
  let level = [...chunkHashesHex], idx = index;
  while (level.length > 1) {
    const isRight = idx % 2 === 1;
    const sibIdx = isRight ? idx - 1 : idx + 1;
    proof.push({ hash: level[sibIdx] ?? level[idx], side: isRight ? 'L' : 'R' });
    const next = [];
    for (let i = 0; i < level.length; i += 2)
      next.push(await parentHash(level[i], level[i + 1] ?? level[i]));
    level = next; idx = Math.floor(idx / 2);
  }
  return proof;
}

export async function verifyMerkleProof(leafHashHex, proof, rootHex) {
  if (!isHex64(leafHashHex) || !isHex64(rootHex) || !Array.isArray(proof)) return false;
  let cur = leafHashHex;
  for (const step of proof) {
    if (!step || !isHex64(step.hash) || (step.side !== 'L' && step.side !== 'R')) return false;
    cur = step.side === 'L' ? await parentHash(step.hash, cur) : await parentHash(cur, step.hash);
  }
  return timingSafeEqualHex(cur, rootHex);
}

export function timingSafeEqualHex(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string' || a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}

// ---- Manifest --------------------------------------------------------------
// { v:1, fileSha256, sizeBytes, chunkBytes, chunkCount, merkleRoot,
//   chunkHashes? } — chunkHashes optional: include for small files / LAN,
//   omit for large files and send a Merkle proof with each chunk instead.
export function chunkCountFor(sizeBytes, chunkBytes) {
  return Math.ceil(sizeBytes / chunkBytes);
}
export function chunkLengthAt(manifest, index) {
  if (index < 0 || index >= manifest.chunkCount) return -1;
  return index === manifest.chunkCount - 1
    ? manifest.sizeBytes - index * manifest.chunkBytes
    : manifest.chunkBytes;
}

export function validateManifest(m, hostFile) {
  if (!m || m.v !== 1 || !isHex64(m.fileSha256) || !isHex64(m.merkleRoot)) return 'bad_manifest';
  if (!Number.isSafeInteger(m.sizeBytes) || m.sizeBytes <= 0 || m.sizeBytes > MAX_FILE_BYTES)
    return 'bad_size';
  if (!Number.isSafeInteger(m.chunkBytes) || m.chunkBytes < MIN_CHUNK_BYTES
      || m.chunkBytes > MAX_CHUNK_BYTES) return 'bad_chunk_bytes';
  if (m.chunkCount !== chunkCountFor(m.sizeBytes, m.chunkBytes)) return 'bad_chunk_count';
  if (m.chunkHashes !== undefined
      && (!Array.isArray(m.chunkHashes) || m.chunkHashes.length !== m.chunkCount
          || !m.chunkHashes.every(isHex64))) return 'bad_chunk_hashes';
  // Bind the transfer to the file the room was created for: a host cannot
  // quietly substitute a different file mid-room, a relay cannot either.
  if (hostFile && (m.fileSha256 !== hostFile.sha256 || m.sizeBytes !== hostFile.sizeBytes))
    return 'manifest_file_mismatch';
  if (hostFile?.chunkRoot && m.merkleRoot !== hostFile.chunkRoot) return 'manifest_root_mismatch';
  return null;
}

// Streaming builder: feed chunks in order (from disk), never holds the file.
export class ManifestBuilder {
  constructor({ sizeBytes, chunkBytes = CHUNK_BYTES, includeHashes = false } = {}) {
    this.sizeBytes = sizeBytes; this.chunkBytes = chunkBytes;
    this.includeHashes = includeHashes;
    this.hashes = []; this.seenBytes = 0;
    this.fileHashChunks = []; // caller supplies full-file hash separately for
    // multi-GB files (streamed by platform code); see finalize(fileSha256).
  }
  async push(chunk) {
    const expect = chunkLengthAt(
      { sizeBytes: this.sizeBytes, chunkBytes: this.chunkBytes,
        chunkCount: chunkCountFor(this.sizeBytes, this.chunkBytes) }, this.hashes.length);
    if (expect < 0 || chunk.length !== expect) throw new Error('bad_chunk_length');
    this.hashes.push(await sha256Hex(chunk));
    this.seenBytes += chunk.length;
    return this.hashes.length - 1;
  }
  async finalize(fileSha256) {
    if (this.seenBytes !== this.sizeBytes) throw new Error('incomplete_file');
    if (!isHex64(fileSha256)) throw new Error('bad_file_hash');
    const m = {
      v: 1, fileSha256, sizeBytes: this.sizeBytes, chunkBytes: this.chunkBytes,
      chunkCount: this.hashes.length, merkleRoot: await merkleRoot(this.hashes),
    };
    if (this.includeHashes) m.chunkHashes = [...this.hashes];
    return m;
  }
}

// Convenience for tests / small files already in memory.
export async function buildManifest(bytes, { chunkBytes = CHUNK_BYTES, includeHashes = false } = {}) {
  const b = new ManifestBuilder({ sizeBytes: bytes.length, chunkBytes, includeHashes });
  for (let off = 0; off < bytes.length; off += chunkBytes)
    await b.push(bytes.subarray(off, Math.min(off + chunkBytes, bytes.length)));
  return { manifest: await b.finalize(await sha256Hex(bytes)), chunkHashes: b.hashes };
}

// ---- Have-bitmap (resume state) --------------------------------------------
export class Bitmap {
  constructor(chunkCount, bytes) {
    if (!Number.isSafeInteger(chunkCount) || chunkCount <= 0) throw new Error('bad_chunk_count');
    this.chunkCount = chunkCount;
    this.bytes = bytes ? new Uint8Array(bytes) : new Uint8Array(Math.ceil(chunkCount / 8));
    if (this.bytes.length !== Math.ceil(chunkCount / 8)) throw new Error('bad_bitmap_length');
  }
  has(i) { return i >= 0 && i < this.chunkCount && !!(this.bytes[i >> 3] & (1 << (i & 7))); }
  set(i) { if (i < 0 || i >= this.chunkCount) throw new Error('bad_index'); this.bytes[i >> 3] |= 1 << (i & 7); }
  count() {
    let n = 0;
    for (let i = 0; i < this.chunkCount; i++) if (this.has(i)) n++;
    return n;
  }
  get complete() { return this.count() === this.chunkCount; }
  fraction() { return this.count() / this.chunkCount; }
  // Contiguous missing ranges, capped — the resume/request plan. Sequential
  // ranges also serve download-ahead playback (request from playhead first
  // by passing `fromIndex`).
  missingRanges({ fromIndex = 0, maxRanges = 64, maxChunks = Infinity } = {}) {
    const ranges = [];
    let budget = maxChunks;
    const scan = (start, end) => {
      let i = start;
      while (i < end && ranges.length < maxRanges && budget > 0) {
        if (this.has(i)) { i++; continue; }
        let j = i;
        while (j < end && !this.has(j) && j - i < budget) j++;
        ranges.push({ start: i, count: j - i });
        budget -= j - i; i = j;
      }
    };
    scan(Math.min(Math.max(0, fromIndex), this.chunkCount), this.chunkCount);
    if (fromIndex > 0) scan(0, Math.min(fromIndex, this.chunkCount));
    return ranges;
  }
  encode() { return b64urlEncode(this.bytes); }
  static decode(str, chunkCount) { return new Bitmap(chunkCount, b64urlDecode(str)); }
  clone() { return new Bitmap(this.chunkCount, this.bytes); }
}

// ---- Receiver / sender state machines --------------------------------------
// Receiver: verify-then-write. ingest() returns {offset, plaintext} for the
// caller to write at `offset`; throws coded errors and never marks a bad
// chunk as held. Duplicate chunks are harmless no-ops (idempotent resume).
export class TransferReceiver {
  constructor(manifest, { bitmap } = {}) {
    const err = validateManifest(manifest);
    if (err) throw new Error(err);
    this.manifest = manifest;
    this.bitmap = bitmap ?? new Bitmap(manifest.chunkCount);
    if (this.bitmap.chunkCount !== manifest.chunkCount) throw new Error('bad_bitmap_length');
  }
  resumeBitmapB64() { return this.bitmap.encode(); }
  requestPlan(opts) { return this.bitmap.missingRanges(opts); }
  get complete() { return this.bitmap.complete; }
  progress() {
    return { have: this.bitmap.count(), total: this.manifest.chunkCount,
             fraction: this.bitmap.fraction() };
  }
  async ingestPlaintext(index, plaintext, proof) {
    const m = this.manifest;
    if (!Number.isSafeInteger(index) || index < 0 || index >= m.chunkCount)
      throw new Error('bad_index');
    if (plaintext.length !== chunkLengthAt(m, index)) throw new Error('bad_chunk_length');
    if (this.bitmap.has(index)) return { index, duplicate: true };
    const leaf = await sha256Hex(plaintext);
    const ok = m.chunkHashes
      ? timingSafeEqualHex(leaf, m.chunkHashes[index])
      : await verifyMerkleProof(leaf, proof, m.merkleRoot);
    if (!ok) throw new Error('chunk_verify_failed');
    this.bitmap.set(index);
    return { index, offset: index * m.chunkBytes, plaintext, duplicate: false };
  }
}

// Sender: given the guest's bitmap, produce the next chunks to send (with
// proofs when the manifest omits hashes). readChunk(index) is platform code
// (disk read); encrypt() is injected from crypto.mjs for the relay path, or
// omitted on the P2P path where DTLS already encrypts in transit.
export class TransferSender {
  constructor(manifest, chunkHashes, readChunk) {
    const err = validateManifest(manifest);
    if (err) throw new Error(err);
    if (!Array.isArray(chunkHashes) || chunkHashes.length !== manifest.chunkCount)
      throw new Error('bad_chunk_hashes');
    this.manifest = manifest; this.chunkHashes = chunkHashes; this.readChunk = readChunk;
  }
  async nextBatch(guestBitmap, { maxChunks = 16, fromIndex = 0 } = {}) {
    const ranges = guestBitmap.missingRanges({ fromIndex, maxChunks });
    const out = [];
    for (const r of ranges)
      for (let i = r.start; i < r.start + r.count; i++) {
        const plaintext = await this.readChunk(i);
        if (plaintext.length !== chunkLengthAt(this.manifest, i))
          throw new Error('bad_chunk_length');
        out.push({
          index: i, plaintext,
          proof: this.manifest.chunkHashes ? undefined
            : await merkleProof(this.chunkHashes, i),
        });
      }
    return out;
  }
}

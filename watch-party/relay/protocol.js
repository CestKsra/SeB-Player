'use strict';
const crypto = require('crypto');

const LIMITS = {
  maxGuests: 8,               // incl. host; small private rooms by design
  maxMessageBytes: 16 * 1024, // control/chat plane
  maxChatChars: 500,
  maxChunkRelayBytes: 64 * 1024, // prototype cap; production relay is opt-in + quota'd
  roomTtlMs: 6 * 3600 * 1000,
  joinAttemptsPerMinute: 10,
};

// Crockford-ish alphabet (no 0/O/1/I/L confusion). 8 chars ~= 40 bits.
const ALPHABET = '23456789ABCDEFGHJKMNPQRSTUVWXYZ';
function roomCode() {
  const b = crypto.randomBytes(8);
  return [...b].map(x => ALPHABET[x % ALPHABET.length]).join('');
}
const secret = () => crypto.randomBytes(32).toString('base64url');
const isHex64 = s => typeof s === 'string' && /^[0-9a-f]{64}$/.test(s);

// File identity: full SHA-256 is authoritative. Sampled fingerprint is only a
// fast pre-check (first/middle/last 1 MiB) before hashing a multi-GB file.
function fileIdentityValid(f) {
  return f && isHex64(f.sha256) && Number.isSafeInteger(f.sizeBytes) && f.sizeBytes > 0
    && typeof f.durationSec === 'number' && f.durationSec > 0
    && (f.chunkRoot === undefined || isHex64(f.chunkRoot));
}
function matchVerdict(hostFile, guestFile) {
  if (!fileIdentityValid(hostFile) || !fileIdentityValid(guestFile)) return 'invalid';
  if (hostFile.sha256 === guestFile.sha256 && hostFile.sizeBytes === guestFile.sizeBytes) return 'exact';
  // Different encode of (probably) same cut: playable together only after
  // explicit user confirmation + manual offset calibration.
  if (Math.abs(hostFile.durationSec - guestFile.durationSec) <= 2) return 'same-duration-different-file';
  return 'different';
}

// Chunk manifest: 256 KiB chunks, SHA-256 per chunk, Merkle root over chunk
// hashes. Guest verifies every chunk before writing; root is announced in-room
// and (for E2E transfer) also bound into the invite, so a relay cannot swap files.
const CHUNK_BYTES = 256 * 1024;
const sha256 = buf => crypto.createHash('sha256').update(buf).digest();
function merkleRoot(chunkHashesHex) {
  if (!chunkHashesHex.length) return sha256(Buffer.alloc(0)).toString('hex');
  let level = chunkHashesHex.map(h => Buffer.from(h, 'hex'));
  while (level.length > 1) {
    const next = [];
    for (let i = 0; i < level.length; i += 2)
      next.push(sha256(Buffer.concat([level[i], level[i + 1] || level[i]])));
    level = next;
  }
  return level[0].toString('hex');
}
function verifyChunk(buf, expectedHex) {
  return isHex64(expectedHex) && crypto.timingSafeEqual(sha256(buf), Buffer.from(expectedHex, 'hex'));
}

// Clock sync: NTP-style samples {t0 client send, t1 server recv, t2 server send,
// t3 client recv}. Median of lowest-RTT half; offset = serverClock - clientClock.
function estimateOffset(samples) {
  const usable = samples.map(s => ({
    rtt: (s.t3 - s.t0) - (s.t2 - s.t1),
    offset: ((s.t1 - s.t0) + (s.t2 - s.t3)) / 2,
  })).filter(s => s.rtt >= 0).sort((a, b) => a.rtt - b.rtt);
  if (!usable.length) return null;
  const best = usable.slice(0, Math.max(1, Math.ceil(usable.length / 2)))
    .map(s => s.offset).sort((a, b) => a - b);
  return { offsetMs: best[Math.floor(best.length / 2)], rttMs: usable[0].rtt };
}

// Authoritative state extrapolation + drift policy.
// state: {playing, positionSec, rate, serverTimeMs, epoch}
function expectedPosition(state, serverNowMs) {
  if (!state.playing) return state.positionSec;
  return state.positionSec + state.rate * (serverNowMs - state.serverTimeMs) / 1000;
}
function decideCorrection(driftMs) { // drift = local - expected
  const a = Math.abs(driftMs);
  if (a < 80) return { action: 'none' };                       // imperceptible
  if (a <= 400) return { action: 'rate', rate: driftMs > 0 ? 0.95 : 1.05 }; // inaudible-ish nudge
  if (a <= 1500) return { action: 'seek' };                    // one visible jump beats long rate bend
  return { action: 'seek-and-rebuffer' };
}

// Token bucket rate limiter (per connection, per class).
class Bucket {
  constructor(capacity, refillPerSec) { this.cap = capacity; this.rate = refillPerSec; this.tokens = capacity; this.last = Date.now(); }
  take(now = Date.now()) {
    this.tokens = Math.min(this.cap, this.tokens + (now - this.last) / 1000 * this.rate);
    this.last = now;
    if (this.tokens < 1) return false;
    this.tokens -= 1; return true;
  }
}

module.exports = { LIMITS, roomCode, secret, isHex64, fileIdentityValid, matchVerdict,
  CHUNK_BYTES, merkleRoot, verifyChunk, estimateOffset, expectedPosition, decideCorrection, Bucket };

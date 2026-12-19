// SeB Watch Party — room state machine (transport-agnostic core).
//
// One RoomCore per room code. The Cloudflare Durable Object (worker/) wraps
// it with WebSocket Hibernation + storage; tests drive it directly. It never
// touches sockets: handle() returns effects [{kind:'send'|'broadcast'|'close',
// connId?, exceptConnId?, msg?|binary?}] for the transport to perform.
// snapshot()/restore() make the whole room hibernation-safe: after the DO is
// evicted and woken, state (members, epoch, quotas, transfer sessions) is
// exactly where it left off. Tokens are stored only as SHA-256 hashes.
//
// Authority model: host is the single playback authority (epoch-ordered,
// scheduled starts). Guests get chat/reactions/signaling/transfer requests,
// plus pause only if the host enables anyoneCanPause. File bytes never enter
// this state machine except as capped, quota'd, ciphertext pass-through
// frames (binary), and only to a guest who accepted a transfer offer.

import { Bitmap, b64urlEncode, isHex64, sha256Hex, timingSafeEqualHex,
         validateManifest, CHUNK_BYTES } from './transfer.mjs';
import { CHUNK_OVERHEAD } from './crypto.mjs';

export const LIMITS = {
  maxMembers: 8,                    // incl. host; small private rooms
  roomTtlMs: 6 * 3600 * 1000,
  hostGraceMs: 60 * 1000,           // host token can reclaim within this
  guestGraceMs: 10 * 60 * 1000,     // member token reconnect window / slot hold
  maxChatChars: 500,
  maxNameChars: 40,
  maxSignalBytes: 64 * 1024,        // SDP/ICE
  maxControlBytes: 128 * 1024,      // any JSON message (enforced by transport)
  // Encrypted-relay fallback quota per room. P2P transfer is not counted
  // (bytes never touch the server). Free-tier-first: conservative default,
  // raise via env when the bandwidth budget is known. See TRANSFER.md.
  chunkRelayQuotaBytes: 512 * 1024 * 1024,
  scheduledPlayDelayMs: 1500,
  scheduledSeekDelayMs: 1200,
};

export const REACTIONS = ['🔥', '❤️', '😂', '😮', '😢', '👏', '🎉', '🍿', '👍', '👎', '😍', '🤯'];
const REACTION_SET = new Set(REACTIONS.map((e) => e.replace(/\uFE0F/g, '')));

// ---- small shared helpers (ported from relay/protocol.js) ------------------
const ALPHABET = '23456789ABCDEFGHJKMNPQRSTUVWXYZ'; // no 0/O/1/I/L
export function roomCode() {
  const b = globalThis.crypto.getRandomValues(new Uint8Array(8));
  return [...b].map((x) => ALPHABET[x % ALPHABET.length]).join('');
}
export const isRoomCode = (s) => typeof s === 'string' && /^[23456789ABCDEFGHJKMNPQRSTUVWXYZ]{8}$/.test(s);
export const newSecret = () =>
  b64urlEncode(globalThis.crypto.getRandomValues(new Uint8Array(32)));

export function fileIdentityValid(f) {
  return !!f && isHex64(f.sha256) && Number.isSafeInteger(f.sizeBytes) && f.sizeBytes > 0
    && typeof f.durationSec === 'number' && f.durationSec > 0 && f.durationSec <= 24 * 3600
    && (f.chunkRoot === undefined || isHex64(f.chunkRoot));
}
export function matchVerdict(hostFile, guestFile) {
  if (!fileIdentityValid(hostFile) || !fileIdentityValid(guestFile)) return 'invalid';
  if (hostFile.sha256 === guestFile.sha256 && hostFile.sizeBytes === guestFile.sizeBytes) return 'exact';
  if (Math.abs(hostFile.durationSec - guestFile.durationSec) <= 2) return 'same-duration-different-file';
  return 'different';
}
export function expectedPosition(state, serverNowMs) {
  if (!state.playing) return state.positionSec;
  return state.positionSec + state.rate * (serverNowMs - state.serverTimeMs) / 1000;
}
export function decideCorrection(driftMs) {
  const a = Math.abs(driftMs);
  if (a < 80) return { action: 'none' };
  if (a <= 400) return { action: 'rate', rate: driftMs > 0 ? 0.95 : 1.05 };
  if (a <= 1500) return { action: 'seek' };
  return { action: 'seek-and-rebuffer' };
}
export function estimateOffset(samples) {
  const usable = samples.map((s) => ({
    rtt: (s.t3 - s.t0) - (s.t2 - s.t1),
    offset: ((s.t1 - s.t0) + (s.t2 - s.t3)) / 2,
  })).filter((s) => s.rtt >= 0).sort((a, b) => a.rtt - b.rtt);
  if (!usable.length) return null;
  const best = usable.slice(0, Math.max(1, Math.ceil(usable.length / 2)))
    .map((s) => s.offset).sort((a, b) => a - b);
  return { offsetMs: best[Math.floor(best.length / 2)], rttMs: usable[0].rtt };
}

export class Bucket {
  constructor(capacity, refillPerSec, state) {
    this.cap = capacity; this.rate = refillPerSec;
    this.tokens = state?.tokens ?? capacity; this.last = state?.last ?? 0;
  }
  take(now, cost = 1) {
    if (this.last) this.tokens = Math.min(this.cap,
      this.tokens + (now - this.last) / 1000 * this.rate);
    this.last = now;
    if (this.tokens < cost) return false;
    this.tokens -= cost; return true;
  }
  snapshot() { return { tokens: this.tokens, last: this.last }; }
}

// Per-IP join/create limiter (sliding window). The Worker runs one instance
// per hashed IP in a Durable Object; logic lives here so it is testable.
export class SlidingWindowLimiter {
  constructor(limit, windowMs, hits = []) {
    this.limit = limit; this.windowMs = windowMs; this.hits = hits;
  }
  allow(now) {
    this.hits = this.hits.filter((t) => now - t < this.windowMs);
    if (this.hits.length >= this.limit) return false;
    this.hits.push(now); return true;
  }
  snapshot() { return [...this.hits]; }
}

// ---- binary chunk frame ----------------------------------------------------
// [0]=version 1 · [1]=slot (target guest host->guest, host slot on delivery)
// [2..5]=chunk index u32 BE · [6..7]=header length u16 BE · header JSON
// {p:[[hashHex,'L'|'R'],...]} Merkle proof ({} when manifest has hashes) ·
// payload = nonce||AES-GCM ciphertext (relay) or plaintext (P2P DataChannel,
// where DTLS encrypts). Same frame both paths; only payload differs.
const FRAME_VERSION = 1;
export function encodeChunkFrame({ slot, index, proof, payload }) {
  const header = new TextEncoder().encode(JSON.stringify(
    proof ? { p: proof.map((s) => [s.hash, s.side]) } : {}));
  if (header.length > 4096) throw new Error('bad_frame_header');
  const out = new Uint8Array(8 + header.length + payload.length);
  const dv = new DataView(out.buffer);
  out[0] = FRAME_VERSION; out[1] = slot;
  dv.setUint32(2, index); dv.setUint16(6, header.length);
  out.set(header, 8); out.set(payload, 8 + header.length);
  return out;
}
export function decodeChunkFrame(bytes) {
  if (!bytes || bytes.length < 8 || bytes[0] !== FRAME_VERSION) throw new Error('bad_frame');
  const dv = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  const headerLen = dv.getUint16(6);
  if (headerLen > 4096 || bytes.length < 8 + headerLen) throw new Error('bad_frame');
  let header;
  try { header = JSON.parse(new TextDecoder().decode(bytes.subarray(8, 8 + headerLen))); }
  catch { throw new Error('bad_frame'); }
  const proof = Array.isArray(header.p)
    ? header.p.map(([hash, side]) => ({ hash, side })) : undefined;
  return { slot: bytes[1], index: dv.getUint32(2), proof,
           payload: bytes.subarray(8 + headerLen) };
}

// ---- RoomCore ---------------------------------------------------------------
const BUCKET_DEFS = { // [capacity, refill/sec] per member per class
  chat: [5, 1], reaction: [10, 2], control: [30, 10],
  signal: [60, 20], chunk: [240, 120], progress: [10, 2],
};
const cleanName = (n) =>
  String(n ?? 'guest').replace(/[\u0000-\u001f\u007f]/g, '').trim().slice(0, LIMITS.maxNameChars) || 'guest';

export class RoomCore {
  constructor(config = {}) {
    this.cfg = { ...LIMITS, ...config };
    this.initialized = false; this.closed = false;
    this.members = new Map(); // memberId -> member
  }

  // Host token plaintext is returned to the caller exactly once; only its
  // hash is kept. Call once per room code.
  static async create({ code, hostFile, now, config } = {}) {
    if (!isRoomCode(code)) throw new Error('bad_code');
    if (!fileIdentityValid(hostFile)) throw new Error('bad_file_identity');
    const core = new RoomCore(config);
    const hostToken = newSecret();
    Object.assign(core, {
      initialized: true, code, hostFile, createdAt: now,
      expiresAt: now + core.cfg.roomTtlMs,
      hostTokenHash: await sha256Hex(hostToken),
      locked: false, hostAwaySince: null, chunkRelayBytesUsed: 0,
      policy: { anyoneCanPause: false, autoPauseOnBuffer: false, slowModeSec: 0 },
      state: { playing: false, positionSec: 0, rate: 1, serverTimeMs: now, epoch: 0 },
    });
    return { core, hostToken };
  }

  roster() {
    return [...this.members.values()].map((m) => ({
      id: m.id, slot: m.slot, name: m.name, role: m.role, connected: m.connected,
      fileVerdict: m.fileVerdict, ready: m.ready, buffering: m.buffering, muted: m.muted,
      transfer: m.transfer.state, transferHave: m.transfer.haveCount,
      transferTotal: m.transfer.manifest?.chunkCount ?? null,
    }));
  }
  memberByConn(connId) { return [...this.members.values()].find((m) => m.connId === connId); }
  host() { return [...this.members.values()].find((m) => m.role === 'host'); }

  #send(connId, msg) { return { kind: 'send', connId, msg }; }
  #err(connId, code, extra = {}) { return this.#send(connId, { type: 'error', code, ...extra }); }
  #broadcast(msg, exceptConnId) { return { kind: 'broadcast', msg, exceptConnId }; }
  #rosterFx(exceptConnId) { return this.#broadcast({ type: 'roster', roster: this.roster() }, exceptConnId); }
  #closeRoom(reason) {
    this.closed = true;
    return [this.#broadcast({ type: 'room_closed', reason })];
  }

  #addMember(connId, name, role, now) {
    const used = new Set([...this.members.values()].map((m) => m.slot));
    let slot = 0; while (used.has(slot)) slot++;
    const member = {
      id: globalThis.crypto.randomUUID(), slot, name: cleanName(name), role,
      connId, connected: true, fileVerdict: role === 'host' ? 'exact' : 'unknown',
      ready: role === 'host', buffering: false, muted: false,
      memberTokenHash: null, lastSeenAt: now, lastChatAt: 0,
      buckets: Object.fromEntries(Object.entries(BUCKET_DEFS)
        .map(([k, [c, r]]) => [k, new Bucket(c, r)])),
      transfer: { state: 'none', manifest: null, haveCount: 0 },
    };
    this.members.set(member.id, member);
    return member;
  }

  async handle(connId, msg, now) {
    if (!this.initialized || this.closed) return [this.#err(connId, 'room_not_found')];
    if (now > this.expiresAt) return this.#closeRoom('expired');
    if (!msg || typeof msg.type !== 'string') return [this.#err(connId, 'bad_message')];
    const member = this.memberByConn(connId);

    switch (msg.type) {
      case 'time_ping':
        return [this.#send(connId, { type: 'time_pong', t0: msg.t0, t1: now, t2: now })];

      case 'host_attach': { // create-time host, or reclaim within grace
        if (member) return [this.#err(connId, 'already_in_room')];
        if (typeof msg.hostToken !== 'string'
            || !timingSafeEqualHex(await sha256Hex(msg.hostToken), this.hostTokenHash))
          return [this.#err(connId, 'bad_host_token')];
        let host = this.host();
        if (!host) host = this.#addMember(connId, msg.name, 'host', now);
        else { host.connId = connId; host.connected = true; host.lastSeenAt = now; }
        this.hostAwaySince = null;
        return [
          this.#send(connId, { type: 'room_created', code: this.code, memberId: host.id,
            slot: host.slot, hostFile: this.hostFile, state: this.state,
            roster: this.roster(), serverTimeMs: now, expiresAt: this.expiresAt }),
          this.#rosterFx(connId),
        ];
      }

      case 'join_room': { // code came from the URL; possession = invite
        if (member) return [this.#err(connId, 'already_in_room')];
        if (this.locked) return [this.#err(connId, 'room_locked')];
        if (this.members.size >= this.cfg.maxMembers) return [this.#err(connId, 'room_full')];
        const guest = this.#addMember(connId, msg.name, 'guest', now);
        const memberToken = newSecret();
        guest.memberTokenHash = await sha256Hex(memberToken);
        return [
          this.#send(connId, { type: 'joined', code: this.code, memberId: guest.id,
            memberToken, slot: guest.slot, hostFile: this.hostFile, state: this.state,
            roster: this.roster(), serverTimeMs: now, expiresAt: this.expiresAt }),
          this.#rosterFx(connId),
        ];
      }

      case 'rejoin': { // guest reconnect with member token (slot/verdict kept)
        if (member) return [this.#err(connId, 'already_in_room')];
        const guest = this.members.get(msg.memberId);
        if (!guest || guest.role !== 'guest' || typeof msg.memberToken !== 'string'
            || !timingSafeEqualHex(await sha256Hex(msg.memberToken), guest.memberTokenHash ?? ''))
          return [this.#err(connId, 'bad_member_token')];
        guest.connId = connId; guest.connected = true; guest.lastSeenAt = now;
        return [
          this.#send(connId, { type: 'joined', code: this.code, memberId: guest.id,
            slot: guest.slot, hostFile: this.hostFile, state: this.state,
            roster: this.roster(), serverTimeMs: now, expiresAt: this.expiresAt,
            rejoined: true }),
          this.#rosterFx(connId),
        ];
      }
    }

    if (!member) return [this.#err(connId, 'not_in_room')];
    member.lastSeenAt = now;
    const isHost = member.role === 'host';
    const clampPos = (x) => Math.min(Math.max(0, Number(x) || 0), this.hostFile.durationSec);
    const clampRate = (x) => Math.min(2, Math.max(0.25, Number(x) || 1));

    switch (msg.type) {
      case 'announce_file': {
        member.fileVerdict = matchVerdict(this.hostFile, msg.file);
        return [this.#send(connId, { type: 'file_verdict', verdict: member.fileVerdict }),
                this.#rosterFx()];
      }
      case 'ready':
        member.ready = !!msg.ready;
        return [this.#rosterFx()];
      case 'buffering': {
        member.buffering = !!msg.buffering;
        const fx = [this.#rosterFx()];
        if (member.buffering && this.policy.autoPauseOnBuffer && this.state.playing) {
          const s = this.state;
          s.positionSec = expectedPosition(s, now); s.playing = false;
          s.serverTimeMs = now; s.epoch++;
          fx.push(this.#broadcast({ type: 'sync', state: s, serverTimeMs: now }));
          fx.push(this.#broadcast({ type: 'auto_paused', memberId: member.id }));
        }
        return fx;
      }
      case 'sync': { // host authority; guest pause only if policy allows
        const guestPause = !isHost && msg.action === 'pause' && this.policy.anyoneCanPause;
        if (!isHost && !guestPause) return [this.#err(connId, 'host_only')];
        if (!member.buckets.control.take(now)) return [this.#err(connId, 'rate_limited')];
        const s = this.state;
        if (msg.action === 'play') {
          const unready = [...this.members.values()]
            .filter((m) => m.role !== 'host' && m.connected && !m.ready).length;
          if (unready && !msg.force) return [this.#err(connId, 'not_ready', { unready })];
          s.playing = true; s.positionSec = clampPos(msg.positionSec);
          s.rate = clampRate(msg.rate);
          s.serverTimeMs = now + this.cfg.scheduledPlayDelayMs; s.epoch++;
        } else if (msg.action === 'pause') {
          s.positionSec = clampPos(expectedPosition(s, now)); s.playing = false;
          s.serverTimeMs = now; s.epoch++;
        } else if (msg.action === 'seek') {
          s.positionSec = clampPos(msg.positionSec);
          s.serverTimeMs = now + (s.playing ? this.cfg.scheduledSeekDelayMs : 0); s.epoch++;
        } else if (msg.action === 'rate') {
          s.positionSec = clampPos(expectedPosition(s, now));
          s.rate = clampRate(msg.rate); s.serverTimeMs = now; s.epoch++;
        } else return [this.#err(connId, 'bad_action')];
        return [this.#broadcast({ type: 'sync', state: { ...s }, serverTimeMs: now })];
      }
      case 'heartbeat': { // host re-anchor; stale epoch ignored
        if (!isHost || msg.epoch !== this.state.epoch) return [];
        this.state.positionSec = clampPos(msg.positionSec);
        this.state.serverTimeMs = now;
        return [this.#broadcast(
          { type: 'sync', state: { ...this.state }, serverTimeMs: now }, connId)];
      }
      case 'chat': {
        if (member.muted) return [this.#err(connId, 'muted')];
        if (this.policy.slowModeSec
            && now - member.lastChatAt < this.policy.slowModeSec * 1000)
          return [this.#err(connId, 'slow_mode')];
        if (!member.buckets.chat.take(now)) return [this.#err(connId, 'rate_limited')];
        const text = String(msg.text ?? '').slice(0, this.cfg.maxChatChars).trim();
        if (!text) return [];
        member.lastChatAt = now;
        // Clients MUST render as plain text, never HTML.
        return [this.#broadcast({ type: 'chat', from: member.id, name: member.name,
                                  text, serverTimeMs: now })];
      }
      case 'reaction': {
        if (!member.buckets.reaction.take(now)) return [this.#err(connId, 'rate_limited')];
        const emoji = String(msg.emoji ?? '').replace(/\uFE0F/g, '');
        if (!REACTION_SET.has(emoji)) return [this.#err(connId, 'bad_reaction')];
        return [this.#broadcast({ type: 'reaction', from: member.id, emoji,
          positionSec: expectedPosition(this.state, now), serverTimeMs: now })];
      }
      case 'signal': { // WebRTC SDP/ICE, addressed, room members only
        if (!member.buckets.signal.take(now)) return [this.#err(connId, 'rate_limited')];
        const target = this.members.get(msg.to);
        if (!target || target.id === member.id) return [this.#err(connId, 'peer_not_found')];
        const data = msg.data;
        if (!data || !['offer', 'answer', 'ice'].includes(data.kind)
            || JSON.stringify(data).length > this.cfg.maxSignalBytes)
          return [this.#err(connId, 'bad_signal')];
        if (!target.connected) return [this.#err(connId, 'peer_offline')];
        return [this.#send(target.connId, { type: 'signal', from: member.id, data })];
      }
      case 'transfer_offer': { // host offers its file to one guest
        if (!isHost) return [this.#err(connId, 'host_only')];
        const target = this.members.get(msg.to);
        if (!target || target.role !== 'guest') return [this.#err(connId, 'peer_not_found')];
        const err = validateManifest(msg.manifest, this.hostFile);
        if (err) return [this.#err(connId, err)];
        target.transfer = { state: 'offered', manifest: msg.manifest, haveCount: 0 };
        const fx = [this.#rosterFx()];
        if (target.connected)
          fx.push(this.#send(target.connId,
            { type: 'transfer_offer', from: member.id, manifest: msg.manifest }));
        return fx;
      }
      case 'transfer_accept': { // guest replies with resume bitmap
        if (member.transfer.state !== 'offered' && member.transfer.state !== 'accepted')
          return [this.#err(connId, 'no_transfer_offer')];
        let bitmap;
        try { bitmap = Bitmap.decode(msg.bitmapB64, member.transfer.manifest.chunkCount); }
        catch { return [this.#err(connId, 'bad_bitmap')]; }
        member.transfer.state = 'accepted';
        member.transfer.haveCount = bitmap.count();
        const host = this.host();
        const fx = [this.#rosterFx()];
        if (host?.connected) fx.push(this.#send(host.connId,
          { type: 'transfer_accept', from: member.id, bitmapB64: msg.bitmapB64,
            haveCount: member.transfer.haveCount }));
        return fx;
      }
      case 'transfer_request': { // guest asks for (re-)send of missing ranges
        if (member.transfer.state !== 'accepted') return [this.#err(connId, 'no_transfer')];
        if (!member.buckets.control.take(now)) return [this.#err(connId, 'rate_limited')];
        const total = member.transfer.manifest.chunkCount;
        const ranges = Array.isArray(msg.ranges) ? msg.ranges.slice(0, 64) : null;
        if (!ranges || !ranges.every((r) => Number.isSafeInteger(r?.start)
            && Number.isSafeInteger(r?.count) && r.start >= 0 && r.count > 0
            && r.start + r.count <= total))
          return [this.#err(connId, 'bad_ranges')];
        const host = this.host();
        return host?.connected
          ? [this.#send(host.connId, { type: 'transfer_request', from: member.id, ranges })]
          : [this.#err(connId, 'peer_offline')];
      }
      case 'transfer_progress': {
        if (member.transfer.state !== 'accepted') return [];
        if (!member.buckets.progress.take(now)) return [];
        const total = member.transfer.manifest.chunkCount;
        member.transfer.haveCount = Math.min(total, Math.max(0, Number(msg.haveCount) || 0));
        const host = this.host();
        return host?.connected ? [this.#send(host.connId,
          { type: 'transfer_progress', from: member.id,
            haveCount: member.transfer.haveCount, total })] : [];
      }
      case 'transfer_complete': { // guest claims full bitmap + final hash OK;
        // server does not trust this for playback — announce_file must still
        // return 'exact' before the guest counts as same-file.
        if (member.transfer.state !== 'accepted') return [this.#err(connId, 'no_transfer')];
        member.transfer.state = 'complete';
        member.transfer.haveCount = member.transfer.manifest.chunkCount;
        return [this.#rosterFx()];
      }
      case 'transfer_decline': {
        member.transfer = { state: 'none', manifest: null, haveCount: 0 };
        const host = this.host();
        const fx = [this.#rosterFx()];
        if (host?.connected) fx.push(this.#send(host.connId,
          { type: 'transfer_decline', from: member.id }));
        return fx;
      }
      case 'lock_room': {
        if (!isHost) return [this.#err(connId, 'host_only')];
        this.locked = !!msg.locked;
        return [this.#broadcast({ type: 'room_locked', locked: this.locked })];
      }
      case 'kick': {
        if (!isHost) return [this.#err(connId, 'host_only')];
        const target = this.members.get(msg.memberId);
        if (!target || target.role === 'host') return [this.#err(connId, 'peer_not_found')];
        this.members.delete(target.id);
        const fx = [this.#rosterFx()];
        if (target.connected) fx.push(
          this.#send(target.connId, { type: 'kicked' }),
          { kind: 'close', connId: target.connId, code: 4001, reason: 'kicked' });
        return fx;
      }
      case 'mute': {
        if (!isHost) return [this.#err(connId, 'host_only')];
        const target = this.members.get(msg.memberId);
        if (!target) return [this.#err(connId, 'peer_not_found')];
        target.muted = !!msg.muted;
        return [this.#rosterFx()];
      }
      case 'set_policy': {
        if (!isHost) return [this.#err(connId, 'host_only')];
        if (msg.anyoneCanPause !== undefined) this.policy.anyoneCanPause = !!msg.anyoneCanPause;
        if (msg.autoPauseOnBuffer !== undefined)
          this.policy.autoPauseOnBuffer = !!msg.autoPauseOnBuffer;
        if (msg.slowModeSec !== undefined)
          this.policy.slowModeSec = Math.min(60, Math.max(0, Number(msg.slowModeSec) || 0));
        return [this.#broadcast({ type: 'policy', policy: { ...this.policy } })];
      }
      default:
        return [this.#err(connId, 'unknown_type')];
    }
  }

  // Encrypted chunk pass-through (fallback when P2P/TURN unavailable).
  // Ciphertext only, never stored, quota'd per room, host->accepted-guest only.
  handleBinary(connId, bytes, now) {
    if (!this.initialized || this.closed) return [this.#err(connId, 'room_not_found')];
    const member = this.memberByConn(connId);
    if (!member) return [this.#err(connId, 'not_in_room')];
    if (member.role !== 'host') return [this.#err(connId, 'host_only')];
    let frame;
    try { frame = decodeChunkFrame(bytes); } catch { return [this.#err(connId, 'bad_frame')]; }
    const target = [...this.members.values()].find((m) => m.slot === frame.slot);
    if (!target || target.transfer.state !== 'accepted')
      return [this.#err(connId, 'no_transfer')];
    const manifest = target.transfer.manifest;
    if (frame.index >= manifest.chunkCount) return [this.#err(connId, 'bad_index')];
    if (frame.payload.length === 0
        || frame.payload.length > manifest.chunkBytes + CHUNK_OVERHEAD)
      return [this.#err(connId, 'bad_chunk')];
    if (!member.buckets.chunk.take(now)) return [this.#err(connId, 'rate_limited')];
    if (this.chunkRelayBytesUsed + frame.payload.length > this.cfg.chunkRelayQuotaBytes)
      return [this.#err(connId, 'quota_exceeded',
        { quotaBytes: this.cfg.chunkRelayQuotaBytes, usedBytes: this.chunkRelayBytesUsed })];
    if (!target.connected) return [this.#err(connId, 'peer_offline')];
    this.chunkRelayBytesUsed += frame.payload.length;
    const out = encodeChunkFrame({ slot: member.slot, index: frame.index,
                                   proof: frame.proof, payload: frame.payload });
    return [{ kind: 'send', connId: target.connId, binary: out }];
  }

  disconnect(connId, now) {
    const member = this.memberByConn(connId);
    if (!member || !member.connected) return [];
    member.connected = false; member.lastSeenAt = now; member.buffering = false;
    if (member.role === 'host') this.hostAwaySince = now;
    return [this.#rosterFx()];
  }

  // Alarm-driven housekeeping: expiry, host-grace close, guest slot prune.
  tick(now) {
    if (!this.initialized || this.closed) return [];
    if (now > this.expiresAt) return this.#closeRoom('expired');
    if (this.hostAwaySince && now - this.hostAwaySince >= this.cfg.hostGraceMs)
      return this.#closeRoom('host_left');
    let pruned = false;
    for (const m of [...this.members.values()])
      if (m.role === 'guest' && !m.connected && now - m.lastSeenAt >= this.cfg.guestGraceMs) {
        this.members.delete(m.id); pruned = true;
      }
    return pruned ? [this.#rosterFx()] : [];
  }

  nextDeadline() {
    if (!this.initialized || this.closed) return null;
    const times = [this.expiresAt];
    if (this.hostAwaySince) times.push(this.hostAwaySince + this.cfg.hostGraceMs);
    for (const m of this.members.values())
      if (m.role === 'guest' && !m.connected) times.push(m.lastSeenAt + this.cfg.guestGraceMs);
    return Math.min(...times);
  }

  snapshot() {
    if (!this.initialized) return null;
    return {
      v: 1, code: this.code, hostFile: this.hostFile, createdAt: this.createdAt,
      expiresAt: this.expiresAt, hostTokenHash: this.hostTokenHash,
      locked: this.locked, hostAwaySince: this.hostAwaySince,
      chunkRelayBytesUsed: this.chunkRelayBytesUsed, policy: this.policy,
      state: this.state, closed: this.closed,
      members: [...this.members.values()].map((m) => ({
        ...m,
        buckets: Object.fromEntries(Object.entries(m.buckets)
          .map(([k, b]) => [k, b.snapshot()])),
      })),
    };
  }
  static restore(snap, config) {
    const core = new RoomCore(config);
    if (!snap || snap.v !== 1) return core; // uninitialized: rejects everything
    Object.assign(core, {
      initialized: true, code: snap.code, hostFile: snap.hostFile,
      createdAt: snap.createdAt, expiresAt: snap.expiresAt,
      hostTokenHash: snap.hostTokenHash, locked: snap.locked,
      hostAwaySince: snap.hostAwaySince,
      chunkRelayBytesUsed: snap.chunkRelayBytesUsed, policy: snap.policy,
      state: snap.state, closed: snap.closed,
    });
    for (const m of snap.members) {
      m.buckets = Object.fromEntries(Object.entries(BUCKET_DEFS)
        .map(([k, [c, r]]) => [k, new Bucket(c, r, m.buckets?.[k])]));
      core.members.set(m.id, m);
    }
    return core;
  }
}

export { CHUNK_BYTES };

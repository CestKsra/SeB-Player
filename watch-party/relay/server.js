'use strict';
/* SeB Watch Party relay prototype — zero dependencies, Node >= 18.
 * Control plane only: rooms, sync, chat, reactions, WebRTC signaling.
 * It NEVER stores files. Optional chunk_relay is a capped, in-memory,
 * pass-through fallback (ciphertext only in production; see DESIGN.md).
 * Production target: Cloudflare Worker + Durable Object per room (wss).
 */
const http = require('http');
const crypto = require('crypto');
const P = require('./protocol');

const rooms = new Map(); // code -> room
const joinAttempts = new Map(); // ip -> [timestamps]

function send(conn, obj) { if (!conn.closed) conn.wsSend(JSON.stringify(obj)); }
function broadcast(room, obj, exceptId) {
  for (const m of room.members.values()) if (m.id !== exceptId) send(m.conn, obj);
}
function roster(room) {
  return [...room.members.values()].map(m => ({ id: m.id, name: m.name, role: m.role, fileVerdict: m.fileVerdict, ready: m.ready }));
}

// ---- minimal RFC6455 server (text frames, fragmentation, ping/pong/close) ----
function attachWs(req, socket, onMessage, onClose) {
  const key = req.headers['sec-websocket-key'];
  if (!key) { socket.destroy(); return null; }
  const accept = crypto.createHash('sha1').update(key + '258EAFA5-E914-47DA-95CA-C5AB0DC85B11').digest('base64');
  socket.write('HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n'
    + `Sec-WebSocket-Accept: ${accept}\r\n\r\n`);
  let buf = Buffer.alloc(0), frags = [];
  const conn = { closed: false, wsSend(str) {
    const data = Buffer.from(str);
    let head;
    if (data.length < 126) head = Buffer.from([0x81, data.length]);
    else if (data.length < 65536) { head = Buffer.alloc(4); head[0] = 0x81; head[1] = 126; head.writeUInt16BE(data.length, 2); }
    else { head = Buffer.alloc(10); head[0] = 0x81; head[1] = 127; head.writeBigUInt64BE(BigInt(data.length), 2); }
    try { socket.write(Buffer.concat([head, data])); } catch { /* closed */ }
  } };
  socket.on('data', chunk => {
    buf = Buffer.concat([buf, chunk]);
    for (;;) {
      if (buf.length < 2) return;
      const fin = !!(buf[0] & 0x80), op = buf[0] & 0x0f, masked = !!(buf[1] & 0x80);
      let len = buf[1] & 0x7f, off = 2;
      if (len === 126) { if (buf.length < 4) return; len = buf.readUInt16BE(2); off = 4; }
      else if (len === 127) { if (buf.length < 10) return; len = Number(buf.readBigUInt64BE(2)); off = 10; }
      if (len > 1024 * 1024) { socket.destroy(); return; } // hard frame cap; per-type caps enforced in handlers
      const maskOff = off; if (masked) off += 4;
      if (buf.length < off + len) return;
      let payload = buf.subarray(off, off + len);
      if (masked) { const mask = buf.subarray(maskOff, maskOff + 4); payload = Buffer.from(payload.map((b, i) => b ^ mask[i % 4])); }
      buf = buf.subarray(off + len);
      if (op === 8) { conn.closed = true; socket.end(); onClose(); return; }
      if (op === 9) continue; // ping: prototype ignores (clients use time_ping)
      if (op === 0 || op === 1 || op === 2) {
        frags.push(payload);
        if (fin) { const full = Buffer.concat(frags); frags = []; onMessage(full.toString('utf8')); }
      }
    }
  });
  socket.on('close', () => { if (!conn.closed) { conn.closed = true; onClose(); } });
  socket.on('error', () => {});
  return conn;
}

function createServer() {
  const server = http.createServer((req, res) => {
    if (req.url === '/health') { res.writeHead(200, { 'content-type': 'application/json' }); res.end(JSON.stringify({ ok: true, rooms: rooms.size })); }
    else { res.writeHead(404); res.end(); }
  });

  server.on('upgrade', (req, socket) => {
    const ip = req.socket.remoteAddress || 'unknown';
    let member = null, room = null;
    const buckets = { chat: new P.Bucket(5, 1), reaction: new P.Bucket(10, 2), control: new P.Bucket(30, 10), chunk: new P.Bucket(20, 5) };
    const conn = attachWs(req, socket, raw => {
      let msg; try { msg = JSON.parse(raw); } catch { return send(conn, { type: 'error', code: 'bad_json' }); }
      const now = Date.now();
      try { handle(msg); } catch (e) { send(conn, { type: 'error', code: 'internal' }); }

      function handle(m) {
        switch (m.type) {
          case 'time_ping': // clock sync; t1/t2 stamped here
            return send(conn, { type: 'time_pong', t0: m.t0, t1: now, t2: Date.now() });
          case 'create_room': {
            if (room) return send(conn, { type: 'error', code: 'already_in_room' });
            if (!P.fileIdentityValid(m.file)) return send(conn, { type: 'error', code: 'bad_file_identity' });
            let code; do { code = P.roomCode(); } while (rooms.has(code));
            room = { code, createdAt: now, expiresAt: now + P.LIMITS.roomTtlMs, hostFile: m.file,
              hostToken: P.secret(), members: new Map(), locked: false,
              state: { playing: false, positionSec: 0, rate: 1, serverTimeMs: now, epoch: 0 } };
            rooms.set(code, room);
            member = addMember(m.name, 'host'); member.fileVerdict = 'exact';
            return send(conn, { type: 'room_created', code, hostToken: room.hostToken, memberId: member.id,
              state: room.state, roster: roster(room), serverTimeMs: now });
          }
          case 'join_room': {
            if (room) return send(conn, { type: 'error', code: 'already_in_room' });
            const attempts = (joinAttempts.get(ip) || []).filter(t => now - t < 60000);
            attempts.push(now); joinAttempts.set(ip, attempts);
            if (attempts.length > P.LIMITS.joinAttemptsPerMinute) return send(conn, { type: 'error', code: 'join_rate_limited' });
            const r = rooms.get(String(m.code || '').toUpperCase());
            if (!r || r.expiresAt < now) return send(conn, { type: 'error', code: 'room_not_found' });
            if (r.locked) return send(conn, { type: 'error', code: 'room_locked' });
            if (r.members.size >= P.LIMITS.maxGuests) return send(conn, { type: 'error', code: 'room_full' });
            room = r; member = addMember(m.name, 'guest');
            send(conn, { type: 'joined', code: room.code, memberId: member.id, hostFile: room.hostFile,
              state: room.state, roster: roster(room), serverTimeMs: now });
            return broadcast(room, { type: 'roster', roster: roster(room) }, member.id);
          }
          case 'announce_file': { // guest reports its local file identity
            if (!needMember()) return;
            member.fileVerdict = P.matchVerdict(room.hostFile, m.file);
            send(conn, { type: 'file_verdict', verdict: member.fileVerdict });
            return broadcast(room, { type: 'roster', roster: roster(room) });
          }
          case 'ready': {
            if (!needMember()) return;
            member.ready = !!m.ready;
            return broadcast(room, { type: 'roster', roster: roster(room) });
          }
          case 'sync': { // HOST ONLY: play / pause / seek / rate. Epoch kills stale commands.
            if (!needMember()) return;
            if (member.role !== 'host') return send(conn, { type: 'error', code: 'host_only' });
            if (!buckets.control.take()) return send(conn, { type: 'error', code: 'rate_limited' });
            const s = room.state;
            if (m.action === 'play') { // scheduled start so every device begins together
              s.playing = true; s.positionSec = clampPos(m.positionSec); s.rate = clampRate(m.rate);
              s.serverTimeMs = now + 1500; s.epoch++;
            } else if (m.action === 'pause') {
              s.positionSec = P.expectedPosition(s, now); s.playing = false; s.serverTimeMs = now; s.epoch++;
            } else if (m.action === 'seek') {
              s.positionSec = clampPos(m.positionSec); s.serverTimeMs = now + (s.playing ? 1200 : 0); s.epoch++;
            } else if (m.action === 'rate') {
              s.positionSec = P.expectedPosition(s, now); s.rate = clampRate(m.rate); s.serverTimeMs = now; s.epoch++;
            } else return send(conn, { type: 'error', code: 'bad_action' });
            return broadcast(room, { type: 'sync', state: s, serverTimeMs: now });
          }
          case 'heartbeat': { // host re-anchors position every ~5s; guests correct drift locally
            if (!needMember() || member.role !== 'host') return;
            if (m.epoch !== room.state.epoch) return; // stale
            room.state.positionSec = clampPos(m.positionSec); room.state.serverTimeMs = now;
            return broadcast(room, { type: 'sync', state: room.state, serverTimeMs: now }, member.id);
          }
          case 'chat': {
            if (!needMember()) return;
            if (!buckets.chat.take()) return send(conn, { type: 'error', code: 'rate_limited' });
            const text = String(m.text || '').slice(0, P.LIMITS.maxChatChars).trim();
            if (!text) return;
            return broadcast(room, { type: 'chat', from: member.id, name: member.name, text, serverTimeMs: now });
          }
          case 'reaction': {
            if (!needMember()) return;
            if (!buckets.reaction.take()) return send(conn, { type: 'error', code: 'rate_limited' });
            const emoji = String(m.emoji || '').slice(0, 8);
            if (!emoji) return;
            return broadcast(room, { type: 'reaction', from: member.id, emoji, positionSec: P.expectedPosition(room.state, now) });
          }
          case 'signal': { // WebRTC SDP/ICE relay, room members only, addressed
            if (!needMember()) return;
            if (!buckets.control.take()) return send(conn, { type: 'error', code: 'rate_limited' });
            const target = room.members.get(m.to);
            if (!target) return send(conn, { type: 'error', code: 'peer_not_found' });
            return send(target.conn, { type: 'signal', from: member.id, data: m.data });
          }
          case 'chunk_relay': { // LAST-RESORT fallback: ciphertext pass-through, never stored
            if (!needMember()) return;
            if (member.role !== 'host') return send(conn, { type: 'error', code: 'host_only' });
            if (!buckets.chunk.take()) return send(conn, { type: 'error', code: 'rate_limited' });
            const target = room.members.get(m.to);
            if (!target) return send(conn, { type: 'error', code: 'peer_not_found' });
            const bytes = Buffer.from(String(m.dataB64 || ''), 'base64').length;
            if (!Number.isSafeInteger(m.index) || m.index < 0 || bytes === 0 || bytes > P.LIMITS.maxChunkRelayBytes)
              return send(conn, { type: 'error', code: 'bad_chunk' });
            return send(target.conn, { type: 'chunk', from: member.id, index: m.index, dataB64: m.dataB64 });
          }
          case 'lock_room': {
            if (!needMember() || member.role !== 'host') return send(conn, { type: 'error', code: 'host_only' });
            room.locked = !!m.locked;
            return broadcast(room, { type: 'room_locked', locked: room.locked });
          }
          default: return send(conn, { type: 'error', code: 'unknown_type' });
        }
      }
      function addMember(name, role) {
        const mem = { id: crypto.randomUUID(), name: String(name || 'guest').slice(0, 40), role,
          conn, fileVerdict: 'unknown', ready: false };
        room.members.set(mem.id, mem); return mem;
      }
      function needMember() { if (!member || !room) { send(conn, { type: 'error', code: 'not_in_room' }); return false; } return true; }
      function clampPos(x) { return Math.min(Math.max(0, Number(x) || 0), room.hostFile.durationSec); }
      function clampRate(x) { const r = Number(x) || 1; return Math.min(2, Math.max(0.25, r)); }
    }, () => {
      if (room && member) {
        room.members.delete(member.id);
        if (member.role === 'host' || room.members.size === 0) {
          broadcast(room, { type: 'room_closed', reason: member.role === 'host' ? 'host_left' : 'empty' });
          rooms.delete(room.code);
        } else broadcast(room, { type: 'roster', roster: roster(room) });
      }
    });
  });
  return server;
}

if (require.main === module) {
  const port = Number(process.env.PORT || 8787);
  createServer().listen(port, () => console.log(`watch-party relay on ws://localhost:${port} (prototype, no TLS)`));
}
module.exports = { createServer, rooms };

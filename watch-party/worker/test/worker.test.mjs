// Worker/DO tests with mocked Cloudflare primitives (no wrangler, no deploy).
// The same src/ files run under wrangler dev / production unchanged.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import worker from '../src/index.mjs';
import { JoinLimiterDO, RoomDO } from '../src/room-do.mjs';
import { Bitmap, buildManifest, sha256Hex } from '../../core/transfer.mjs';
import { encodeChunkFrame } from '../../core/room.mjs';

// ---- Cloudflare primitive mocks --------------------------------------------
class FakeSocket {
  constructor() { this.sent = []; this.attachment = null; this.closed = null; }
  send(data) { this.sent.push(data); }
  close(code, reason) { this.closed = { code, reason }; }
  serializeAttachment(v) { this.attachment = v; }
  deserializeAttachment() { return this.attachment; }
  messages() {
    return this.sent.filter((s) => typeof s === 'string').map((s) => JSON.parse(s));
  }
  binary() { return this.sent.filter((s) => typeof s !== 'string'); }
}
class FakeCtx {
  constructor() {
    this.store = new Map(); this.sockets = []; this.alarmAt = null;
    this.storage = {
      get: async (k) => this.store.get(k),
      put: async (k, v) => { this.store.set(k, v); },
      deleteAll: async () => { this.store.clear(); this.alarmAt = null; },
      setAlarm: async (t) => { this.alarmAt = t; },
    };
  }
  acceptWebSocket(ws) { this.sockets.push(ws); }
  getWebSockets() { return this.sockets.filter((s) => !s.closed); }
  setWebSocketAutoResponse(pair) { this.autoResponse = pair; }
  blockConcurrencyWhile(fn) { return fn(); }
}
globalThis.WebSocketPair = class {
  constructor() { this[0] = new FakeSocket(); this[1] = new FakeSocket(); }
};
globalThis.WebSocketRequestResponsePair = class {
  constructor(req, res) { this.req = req; this.res = res; }
};

class FakeNamespace {
  constructor(cls, env) { this.cls = cls; this.env = env; this.instances = new Map(); }
  idFromName(name) { return name; }
  get(id) {
    if (!this.instances.has(id)) {
      const ctx = new FakeCtx();
      this.instances.set(id, { ctx, obj: new this.cls(ctx, this.env) });
    }
    const { obj } = this.instances.get(id);
    return { fetch: (req, init) => obj.fetch(
      typeof req === 'string' ? new Request(req, init) : req) };
  }
  entry(id) { return this.instances.get(id); }
}
function makeEnv(vars = {}) {
  const env = { ...vars };
  env.ROOMS = new FakeNamespace(RoomDO, env);
  env.JOIN_LIMITER = new FakeNamespace(JoinLimiterDO, env);
  return env;
}
const hostFile = async () => ({
  sha256: await sha256Hex('film-v1'), sizeBytes: 16 * 1024 * 4, durationSec: 5400,
});
async function createRoom(env) {
  const res = await worker.fetch(new Request('https://relay.example/rooms', {
    method: 'POST', headers: { 'content-type': 'application/json',
      'cf-connecting-ip': '203.0.113.7' },
    body: JSON.stringify({ file: await hostFile() }),
  }), env);
  assert.equal(res.status, 201);
  return res.json();
}
async function connectWs(env, code) {
  const res = await worker.fetch(new Request(`https://relay.example/rooms/${code}/ws`, {
    headers: { upgrade: 'websocket', 'cf-connecting-ip': '203.0.113.7' },
  }), env);
  return res;
}
// Server-side socket for the most recent connection to a room DO.
function serverSocket(env, code, idx = -1) {
  const { ctx } = env.ROOMS.entry(code);
  return ctx.sockets.at(idx);
}
function roomDO(env, code) { return env.ROOMS.entry(code).obj; }

test('health, CORS preflight, unknown route, bad file identity', async () => {
  const env = makeEnv();
  let res = await worker.fetch(new Request('https://relay.example/health'), env);
  assert.equal((await res.json()).ok, true);
  res = await worker.fetch(new Request('https://relay.example/rooms',
    { method: 'OPTIONS' }), env);
  assert.equal(res.status, 204);
  res = await worker.fetch(new Request('https://relay.example/nope'), env);
  assert.equal(res.status, 404);
  res = await worker.fetch(new Request('https://relay.example/rooms', {
    method: 'POST', body: JSON.stringify({ file: { sha256: 'x' } }),
  }), env);
  assert.equal(res.status, 400);
});

test('create room -> host attach -> guest join -> scheduled sync over DO sockets', async () => {
  const env = makeEnv();
  const { code, hostToken, wsPath } = await createRoom(env);
  assert.match(code, /^[23456789ABCDEFGHJKMNPQRSTUVWXYZ]{8}$/);
  assert.equal(wsPath, `/rooms/${code}/ws`);
  // Snapshot in DO storage must not contain the plaintext host token.
  assert.ok(!JSON.stringify([...env.ROOMS.entry(code).ctx.store.values()])
    .includes(hostToken));

  await connectWs(env, code);
  const hostSock = serverSocket(env, code);
  const do_ = roomDO(env, code);
  await do_.webSocketMessage(hostSock, JSON.stringify(
    { type: 'host_attach', hostToken, name: 'Host' }));
  assert.equal(hostSock.messages().at(-1).type, 'room_created');

  await connectWs(env, code);
  const guestSock = serverSocket(env, code);
  await do_.webSocketMessage(guestSock, JSON.stringify(
    { type: 'join_room', name: 'Guest' }));
  const joined = guestSock.messages().find((m) => m.type === 'joined');
  assert.ok(joined.memberToken);
  assert.equal(joined.hostFile.sizeBytes, 16 * 1024 * 4);

  await do_.webSocketMessage(guestSock, JSON.stringify({ type: 'ready', ready: true }));
  await do_.webSocketMessage(hostSock, JSON.stringify(
    { type: 'sync', action: 'play', positionSec: 42 }));
  const sync = guestSock.messages().find((m) => m.type === 'sync');
  assert.equal(sync.state.positionSec, 42);
  assert.ok(sync.state.serverTimeMs - sync.serverTimeMs >= 1400);
});

test('guessed room code: 404 and no persistent state written', async () => {
  const env = makeEnv();
  const res = await connectWs(env, 'ZZZZZZZZ');
  assert.equal(res.status, 404);
  assert.equal(env.ROOMS.entry('ZZZZZZZZ').ctx.store.size, 0);
});

test('hibernation: fresh DO instance over same storage/sockets keeps room', async () => {
  const env = makeEnv();
  const { code, hostToken } = await createRoom(env);
  await connectWs(env, code);
  const hostSock = serverSocket(env, code);
  await roomDO(env, code).webSocketMessage(hostSock, JSON.stringify(
    { type: 'host_attach', hostToken, name: 'Host' }));
  await connectWs(env, code);
  const guestSock = serverSocket(env, code);
  await roomDO(env, code).webSocketMessage(guestSock, JSON.stringify(
    { type: 'join_room', name: 'Guest' }));

  // Simulate eviction + wake: new instance, same ctx (storage + sockets).
  const { ctx } = env.ROOMS.entry(code);
  const woken = new RoomDO(ctx, env);
  await woken.ready;
  assert.equal(woken.core.members.size, 2);
  assert.ok(ctx.autoResponse); // ping/pong auto-response re-registered
  await woken.webSocketMessage(guestSock, JSON.stringify(
    { type: 'chat', text: 'after hibernation' }));
  assert.ok(hostSock.messages().some(
    (m) => m.type === 'chat' && m.text === 'after hibernation'));
});

test('transfer over DO: offer/accept then binary ciphertext frame relayed', async () => {
  const env = makeEnv();
  const { code, hostToken } = await createRoom(env);
  await connectWs(env, code);
  const hostSock = serverSocket(env, code);
  const do_ = roomDO(env, code);
  await do_.webSocketMessage(hostSock, JSON.stringify(
    { type: 'host_attach', hostToken, name: 'Host' }));
  await connectWs(env, code);
  const guestSock = serverSocket(env, code);
  await do_.webSocketMessage(guestSock, JSON.stringify(
    { type: 'join_room', name: 'Guest' }));
  const joined = guestSock.messages().find((m) => m.type === 'joined');

  const data = new Uint8Array(16 * 1024 * 4).map((_, i) => i % 253);
  const { manifest } = await buildManifest(data, { chunkBytes: 16 * 1024 });
  manifest.fileSha256 = (await hostFile()).sha256;
  await do_.webSocketMessage(hostSock, JSON.stringify(
    { type: 'transfer_offer', to: joined.memberId, manifest }));
  assert.ok(guestSock.messages().some((m) => m.type === 'transfer_offer'));
  await do_.webSocketMessage(guestSock, JSON.stringify(
    { type: 'transfer_accept', bitmapB64: new Bitmap(4).encode() }));

  const frame = encodeChunkFrame({ slot: joined.slot, index: 0,
    payload: new Uint8Array(16 * 1024 + 28).fill(7) });
  await do_.webSocketMessage(hostSock, frame.buffer);
  assert.equal(guestSock.binary().length, 1);
  assert.equal(guestSock.binary()[0].length, frame.length);
});

test('oversized control message and bad JSON rejected without closing room', async () => {
  const env = makeEnv();
  const { code, hostToken } = await createRoom(env);
  await connectWs(env, code);
  const hostSock = serverSocket(env, code);
  const do_ = roomDO(env, code);
  await do_.webSocketMessage(hostSock, 'not json');
  assert.equal(hostSock.messages().at(-1).code, 'bad_json');
  await do_.webSocketMessage(hostSock, 'x'.repeat(200 * 1024));
  assert.equal(hostSock.messages().at(-1).code, 'message_too_large');
  await do_.webSocketMessage(hostSock, JSON.stringify(
    { type: 'host_attach', hostToken, name: 'Host' }));
  assert.equal(hostSock.messages().at(-1).type, 'room_created');
});

test('alarm after host grace closes room and wipes DO storage', async () => {
  const env = makeEnv({ HOST_GRACE_MS: '1' });
  const { code, hostToken } = await createRoom(env);
  await connectWs(env, code);
  const hostSock = serverSocket(env, code);
  const do_ = roomDO(env, code);
  await do_.webSocketMessage(hostSock, JSON.stringify(
    { type: 'host_attach', hostToken, name: 'Host' }));
  await connectWs(env, code);
  const guestSock = serverSocket(env, code);
  await do_.webSocketMessage(guestSock, JSON.stringify(
    { type: 'join_room', name: 'Guest' }));
  await do_.webSocketClose(hostSock);
  await new Promise((r) => setTimeout(r, 5));
  await do_.alarm();
  assert.ok(guestSock.messages().some((m) => m.type === 'room_closed'));
  assert.equal(env.ROOMS.entry(code).ctx.store.size, 0);
  assert.ok(guestSock.closed);
});

test('join limiter DO enforces limit and self-cleans on alarm', async () => {
  const ctx = new FakeCtx();
  const limiter = new JoinLimiterDO(ctx, {});
  const check = async () => (await (await limiter.fetch(new Request(
    'https://limiter/check', { method: 'POST',
      body: JSON.stringify({ limit: 2, windowMs: 60000 }) }))).json()).allowed;
  assert.equal(await check(), true);
  assert.equal(await check(), true);
  assert.equal(await check(), false);
  await limiter.alarm();
  assert.equal(ctx.store.size, 0);
  assert.equal(await check(), true);
});

test('room creation rate limit trips per IP', async () => {
  const env = makeEnv();
  // Pre-fill the limiter for this IP via the entry's own limiter DO name:
  // create 20 rooms (limit), 21st must be 429.
  for (let i = 0; i < 20; i++) await createRoom(env);
  const res = await worker.fetch(new Request('https://relay.example/rooms', {
    method: 'POST', headers: { 'cf-connecting-ip': '203.0.113.7' },
    body: JSON.stringify({ file: await hostFile() }),
  }), env);
  assert.equal(res.status, 429);
});

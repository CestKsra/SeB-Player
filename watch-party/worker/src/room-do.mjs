// SeB Watch Party — Durable Objects: one RoomDO per room code, one
// JoinLimiterDO per hashed IP. WebSocket Hibernation API throughout: idle
// rooms are evicted from memory and cost ~nothing; state is restored from
// DO storage on wake (RoomCore.snapshot/restore). Chat/reactions are never
// persisted as content — only room/member/sync/quota state is.
//
// NOT DEPLOYED. See ../README.md for the deploy checklist and blockers.

import { LIMITS, RoomCore, SlidingWindowLimiter } from '../../core/room.mjs';

const MAX_BINARY_FRAME = 1024 * 1024 + 8192; // 1 MiB chunk + header/proof
const QUOTA_PERSIST_EVERY = 64; // chunk frames between quota snapshot writes

function configFromEnv(env = {}) {
  const cfg = {};
  const int = (name, key) => {
    const v = Number.parseInt(env[name], 10);
    if (Number.isSafeInteger(v) && v > 0) cfg[key] = v;
  };
  int('MAX_MEMBERS', 'maxMembers');
  int('ROOM_TTL_MS', 'roomTtlMs');
  int('HOST_GRACE_MS', 'hostGraceMs');
  int('CHUNK_RELAY_QUOTA_BYTES', 'chunkRelayQuotaBytes');
  return cfg;
}

const json = (obj, status = 200) => new Response(JSON.stringify(obj),
  { status, headers: { 'content-type': 'application/json', 'cache-control': 'no-store' } });

export class RoomDO {
  constructor(ctx, env) {
    this.ctx = ctx;
    this.env = env;
    this.cfg = configFromEnv(env);
    this.sockets = new Map(); // connId -> WebSocket
    this.unsavedChunks = 0;
    // Auto ping/pong without waking the DO (hibernation).
    if (typeof WebSocketRequestResponsePair !== 'undefined')
      ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair('ping', 'pong'));
    this.ready = ctx.blockConcurrencyWhile(async () => {
      const snap = await ctx.storage.get('room');
      this.core = RoomCore.restore(snap, this.cfg);
      for (const ws of ctx.getWebSockets()) {
        const att = ws.deserializeAttachment();
        if (att?.connId) this.sockets.set(att.connId, ws);
      }
    });
  }

  async fetch(request) {
    await this.ready;
    const url = new URL(request.url);

    if (request.method === 'POST' && url.pathname === '/init') {
      // Internal only: the Worker entry routes nothing here from outside.
      if (this.core.initialized && !this.core.closed) return json({ error: 'exists' }, 409);
      let body;
      try { body = await request.json(); } catch { return json({ error: 'bad_json' }, 400); }
      try {
        const { core, hostToken } = await RoomCore.create({
          code: body.code, hostFile: body.hostFile, now: Date.now(), config: this.cfg,
        });
        this.core = core;
        await this.#persist();
        return json({ code: core.code, hostToken, expiresAt: core.expiresAt }, 201);
      } catch (e) {
        return json({ error: e.message }, 400);
      }
    }

    if (request.headers.get('upgrade')?.toLowerCase() === 'websocket') {
      // Uninitialized (guessed/expired code): same answer either way, and no
      // storage is written, so guessing codes creates no persistent state.
      if (!this.core.initialized || this.core.closed)
        return json({ error: 'room_not_found' }, 404);
      const pair = new WebSocketPair();
      const [client, server] = [pair[0], pair[1]];
      const connId = crypto.randomUUID();
      this.ctx.acceptWebSocket(server); // hibernatable
      server.serializeAttachment({ connId });
      this.sockets.set(connId, server);
      return upgradeResponse(client);
    }

    return json({ error: 'not_found' }, 404);
  }

  async webSocketMessage(ws, message) {
    await this.ready;
    const connId = ws.deserializeAttachment()?.connId;
    if (!connId) return;
    const now = Date.now();
    let effects;
    let isChunk = false;
    if (typeof message !== 'string') {
      const bytes = new Uint8Array(message);
      if (bytes.length > MAX_BINARY_FRAME) {
        ws.send(JSON.stringify({ type: 'error', code: 'frame_too_large' }));
        return;
      }
      isChunk = true;
      effects = this.core.handleBinary(connId, bytes, now);
    } else {
      if (message.length > LIMITS.maxControlBytes) {
        ws.send(JSON.stringify({ type: 'error', code: 'message_too_large' }));
        return;
      }
      let msg;
      try { msg = JSON.parse(message); }
      catch { ws.send(JSON.stringify({ type: 'error', code: 'bad_json' })); return; }
      effects = await this.core.handle(connId, msg, now);
    }
    this.#apply(effects);
    // Quota snapshots are batched: a crash/eviction can roll back at most
    // QUOTA_PERSIST_EVERY chunks of relay accounting (~16 MiB at 256 KiB).
    if (isChunk && ++this.unsavedChunks < QUOTA_PERSIST_EVERY && !this.core.closed) return;
    this.unsavedChunks = 0;
    await this.#persist();
  }

  async webSocketClose(ws) { await this.#disconnect(ws); }
  async webSocketError(ws) { await this.#disconnect(ws); }

  async #disconnect(ws) {
    await this.ready;
    const connId = ws.deserializeAttachment()?.connId;
    if (!connId) return;
    this.sockets.delete(connId);
    this.#apply(this.core.disconnect(connId, Date.now()));
    await this.#persist();
  }

  async alarm() {
    await this.ready;
    this.#apply(this.core.tick(Date.now()));
    await this.#persist();
  }

  #apply(effects) {
    for (const fx of effects ?? []) {
      if (fx.kind === 'send') {
        const ws = this.sockets.get(fx.connId);
        if (ws) ws.send(fx.binary ?? JSON.stringify(fx.msg));
      } else if (fx.kind === 'broadcast') {
        const data = fx.binary ?? JSON.stringify(fx.msg);
        for (const [connId, ws] of this.sockets)
          if (connId !== fx.exceptConnId) ws.send(data);
      } else if (fx.kind === 'close') {
        const ws = this.sockets.get(fx.connId);
        this.sockets.delete(fx.connId);
        try { ws?.close(fx.code ?? 1000, fx.reason ?? ''); } catch { /* already gone */ }
      }
    }
  }

  async #persist() {
    if (this.core.closed) {
      // Room over: wipe state, close sockets, cancel alarm. Nothing about
      // the room (chat, file identity, members) survives.
      await this.ctx.storage.deleteAll();
      for (const ws of this.sockets.values()) {
        try { ws.close(1000, 'room_closed'); } catch { /* already gone */ }
      }
      this.sockets.clear();
      return;
    }
    const snap = this.core.snapshot();
    if (snap) await this.ctx.storage.put('room', snap);
    const deadline = this.core.nextDeadline();
    if (deadline) await this.ctx.storage.setAlarm(deadline);
  }
}

// Per-IP sliding-window limiter for room creation / join attempts. The Worker
// names instances by SHA-256(IP) so raw IPs are not stored as DO names.
export class JoinLimiterDO {
  constructor(ctx, env) { this.ctx = ctx; this.env = env; }

  async fetch(request) {
    if (request.method !== 'POST') return json({ error: 'not_found' }, 404);
    const { limit, windowMs } = await request.json().catch(() => ({}));
    if (!Number.isSafeInteger(limit) || !Number.isSafeInteger(windowMs))
      return json({ error: 'bad_request' }, 400);
    const now = Date.now();
    const hits = (await this.ctx.storage.get('hits')) ?? [];
    const limiter = new SlidingWindowLimiter(limit, windowMs, hits);
    const allowed = limiter.allow(now);
    await this.ctx.storage.put('hits', limiter.snapshot());
    await this.ctx.storage.setAlarm(now + windowMs); // self-clean when idle
    return json({ allowed });
  }

  async alarm() { await this.ctx.storage.deleteAll(); }
}

// Workers: Response with status 101 + webSocket. Node (tests) rejects 101,
// so fall back to attaching the socket to a 200 there — never hit in prod.
function upgradeResponse(client) {
  try {
    return new Response(null, { status: 101, webSocket: client });
  } catch {
    const res = new Response(null, { status: 200 });
    res.webSocket = client;
    return res;
  }
}

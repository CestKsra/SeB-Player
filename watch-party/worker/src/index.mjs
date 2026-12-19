// SeB Watch Party relay — Cloudflare Worker entry (control plane).
//
// Routes:
//   GET  /health              -> {ok:true}
//   POST /rooms               -> {code, hostToken, wsPath, expiresAt}
//        body {file:{sha256,sizeBytes,durationSec,chunkRoot?}}
//   GET  /rooms/:code/ws      -> WebSocket upgrade to that room's Durable Object
//
// Sync/chat/reactions/signaling/transfer-handshake ride the WebSocket;
// file bytes go P2P (WebRTC) or, as a quota'd fallback, as E2E-encrypted
// binary chunk frames through the room DO. The E2E key is never sent here:
// it lives in the invite link's #fragment, which clients don't transmit.
//
// NOT DEPLOYED. No account/domain/credentials are configured in this repo;
// see ../README.md before any `wrangler deploy`.

import { fileIdentityValid, isRoomCode, roomCode } from '../../core/room.mjs';
import { sha256Hex } from '../../core/transfer.mjs';
import { JoinLimiterDO, RoomDO } from './room-do.mjs';

export { JoinLimiterDO, RoomDO };

const CREATE_LIMIT = { limit: 20, windowMs: 3600 * 1000 };   // per IP per hour
const JOIN_LIMIT = { limit: 30, windowMs: 60 * 1000 };       // per IP per minute
// 8-char code ≈ 40 bits; with the join limit, online guessing is infeasible.

function json(obj, status = 200) {
  return new Response(JSON.stringify(obj), {
    status,
    headers: {
      'content-type': 'application/json',
      'cache-control': 'no-store',
      // No cookies/credentials are used; the room code + tokens are bearer
      // secrets in bodies/messages, so a wildcard origin is safe and lets
      // the web guest create/join rooms cross-origin.
      'access-control-allow-origin': '*',
    },
  });
}

async function rateAllowed(env, ip, kind, { limit, windowMs }) {
  if (!env.JOIN_LIMITER) return true; // local dev without binding
  const id = env.JOIN_LIMITER.idFromName(`${kind}:${await sha256Hex(ip)}`);
  const res = await env.JOIN_LIMITER.get(id).fetch('https://limiter/check', {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ limit, windowMs }),
  });
  const { allowed } = await res.json().catch(() => ({ allowed: false }));
  return !!allowed;
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const ip = request.headers.get('cf-connecting-ip') ?? 'unknown';

    if (request.method === 'OPTIONS') {
      return new Response(null, {
        status: 204,
        headers: {
          'access-control-allow-origin': '*',
          'access-control-allow-methods': 'GET, POST, OPTIONS',
          'access-control-allow-headers': 'content-type',
          'access-control-max-age': '86400',
        },
      });
    }

    if (request.method === 'GET' && url.pathname === '/health')
      return json({ ok: true, service: 'seb-watch-party-relay', v: 1 });

    if (request.method === 'POST' && url.pathname === '/rooms') {
      if (!(await rateAllowed(env, ip, 'create', CREATE_LIMIT)))
        return json({ error: 'rate_limited' }, 429);
      const text = await request.text();
      if (text.length > 16 * 1024) return json({ error: 'too_large' }, 413);
      let body;
      try { body = JSON.parse(text); } catch { return json({ error: 'bad_json' }, 400); }
      if (!fileIdentityValid(body?.file)) return json({ error: 'bad_file_identity' }, 400);
      // Retry on the (astronomically unlikely) live-code collision.
      for (let attempt = 0; attempt < 3; attempt++) {
        const code = roomCode();
        const stub = env.ROOMS.get(env.ROOMS.idFromName(code));
        const res = await stub.fetch('https://room/init', {
          method: 'POST',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({ code, hostFile: body.file }),
        });
        if (res.status === 409) continue;
        const data = await res.json().catch(() => ({}));
        if (!res.ok) return json({ error: data.error ?? 'internal' }, res.status);
        return json({
          code: data.code, hostToken: data.hostToken, expiresAt: data.expiresAt,
          wsPath: `/rooms/${data.code}/ws`,
        }, 201);
      }
      return json({ error: 'code_collision' }, 503);
    }

    const wsMatch = url.pathname.match(/^\/rooms\/([^/]+)\/ws$/);
    if (wsMatch && request.headers.get('upgrade')?.toLowerCase() === 'websocket') {
      const code = wsMatch[1].toUpperCase();
      if (!isRoomCode(code)) return json({ error: 'room_not_found' }, 404);
      if (!(await rateAllowed(env, ip, 'join', JOIN_LIMIT)))
        return json({ error: 'rate_limited' }, 429);
      const stub = env.ROOMS.get(env.ROOMS.idFromName(code));
      return stub.fetch(request);
    }

    return json({ error: 'not_found' }, 404);
  },
};

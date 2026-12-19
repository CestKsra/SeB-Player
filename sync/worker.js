// SeB profile sync: one small Worker, one KV namespace, no accounts.
//
// GET  /v1/profile   -> { rev, updatedAt, profile }
// PUT  /v1/profile   <- { baseRev, profile }
//
// The device key never reaches storage: the KV key is its SHA-256, so a dump
// of the namespace cannot be used to read anyone's profile. An unknown key
// and a wrong key answer exactly the same way, so the endpoint cannot be used
// to probe which keys exist.
const JSON_HEADERS = {
  'content-type': 'application/json; charset=utf-8',
  'cache-control': 'no-store',
  'access-control-allow-origin': '*',
  'access-control-allow-headers': 'x-seb-sync-key, content-type',
  'access-control-allow-methods': 'GET, PUT, OPTIONS'
}

function notFound () {
  return new Response(JSON.stringify({ error: 'not found' }), { status: 404, headers: JSON_HEADERS })
}

function json (body, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: JSON_HEADERS })
}

async function keyId (key) {
  const bytes = new TextEncoder().encode('seb-sync:' + key)
  const digest = await crypto.subtle.digest('SHA-256', bytes)
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, '0')).join('')
}

export default {
  async fetch (request, env) {
    const url = new URL(request.url)
    if (request.method === 'OPTIONS') return new Response(null, { status: 204, headers: JSON_HEADERS })
    if (url.pathname !== '/v1/profile') return notFound()

    const key = (request.headers.get('x-seb-sync-key') || '').trim()
    if (key.length < 16) return notFound()
    const id = await keyId(key)

    if (request.method === 'GET') {
      const raw = await env.SEB_KV.get(id)
      if (!raw) return notFound()
      const stored = JSON.parse(raw)
      return json({ rev: stored.rev, updatedAt: stored.updatedAt, profile: stored.profile })
    }

    if (request.method === 'PUT') {
      let body
      try { body = await request.json() } catch (_) { return json({ error: 'bad json' }, 400) }
      if (!body || typeof body.profile !== 'object' || body.profile === null) return json({ error: 'bad profile' }, 400)
      const raw = await env.SEB_KV.get(id)
      const stored = raw ? JSON.parse(raw) : null
      const rev = stored ? stored.rev : 0
      const baseRev = Number.isFinite(body.baseRev) ? body.baseRev : -1
      // The first write to a new key is allowed from baseRev 0 or -1.
      if (stored && baseRev !== rev) {
        return json({ error: 'conflict', rev, updatedAt: stored.updatedAt, profile: stored.profile }, 409)
      }
      const next = { rev: rev + 1, updatedAt: Date.now(), profile: body.profile }
      await env.SEB_KV.put(id, JSON.stringify(next))
      return json({ rev: next.rev, updatedAt: next.updatedAt })
    }

    return new Response(JSON.stringify({ error: 'method not allowed' }), { status: 405, headers: JSON_HEADERS })
  }
}

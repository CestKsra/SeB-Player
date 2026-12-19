# Watch Party relay prototype

Zero-dependency Node (>=18; tested on Node 24). Local only — plain `ws://`,
no TLS, in-memory rooms. **Do not expose to the internet; do not deploy as-is.**
Production target: Cloudflare Worker + Durable Object per room over `wss://`
(see `../DESIGN.md` §7). That implementation now lives in `../worker/` +
`../core/` (see `../TRANSFER.md`); this Node prototype is kept as the
zero-dependency local reference and its tests still run.

```bash
node test.js          # 18 integration/unit tests
PORT=8787 node server.js   # ws://localhost:8787, GET /health
```

Files: `protocol.js` (limits, room codes, file identity/verdicts, chunk
Merkle manifest, clock-offset + drift policy, rate-limit buckets),
`server.js` (minimal RFC6455 WebSocket server; rooms, host-only sync with
scheduled start + epoch, chat, reactions, WebRTC signaling relay, capped
chunk-relay pass-through), `test.js`.

Message types: `create_room`, `join_room`, `announce_file`, `ready`, `sync`
(host), `heartbeat` (host), `chat`, `reaction`, `signal`, `chunk_relay`
(host), `lock_room` (host), `time_ping` → `time_pong`.
Server emits: `room_created`, `joined`, `roster`, `file_verdict`, `sync`,
`chat`, `reaction`, `signal`, `chunk`, `room_locked`, `room_closed`, `error`.

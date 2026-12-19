# Watch Party relay — Cloudflare Worker + Durable Objects

Production-shaped relay: one `RoomDO` per room code (WebSocket Hibernation,
storage snapshot/restore, expiry + host-grace alarms), one `JoinLimiterDO`
per hashed IP. Room logic lives in `../core/room.mjs` and is unit-tested
without Cloudflare; this folder is the transport wrapper.

**Not deployed. No credentials in this repo.**

```bash
npm test            # mocked-primitive DO/Worker tests (node --test)
npm run check       # syntax check
npm run dev         # wrangler dev — needs wrangler installed + login
npm run deploy      # wrangler deploy — DO NOT run without Shehab's go-ahead
```

## Deploy checklist (when authorized)

1. Cloudflare account; decide `*.workers.dev` vs custom domain (`wss://`
   invite links need a stable host). Fill `wrangler.toml` TODOs.
2. Verify current Workers + Durable Objects free-tier limits/pricing
   (requests, DO duration/storage, WebSocket message size) — they change.
   Control traffic is tiny; the chunk-relay quota is the bandwidth risk.
3. `wrangler dev` smoke test: create room, host attach, guest join, sync,
   chat, signaling, one encrypted chunk; confirm `../../core` imports bundle
   and hibernation wake restores the room.
4. Set `CHUNK_RELAY_QUOTA_BYTES` to a budget you accept; consider Cloudflare
   WAF/rate-limit rules in front of `POST /rooms` and the WS route.
5. TURN decision (provider, short-lived credentials minted server-side,
   quota) — see `../TRANSFER.md` blockers. Never ship static TURN secrets
   in clients.
6. Legal/abuse posture per `../DESIGN.md` §9 before any public launch or
   store listing mentioning file transfer.

## Notes

- State snapshot is written after each control message; chunk-relay quota
  accounting is batched every 64 frames (a crash can roll back ≤64 chunks
  of quota usage). Chat content is never persisted.
- Guessed room codes return 404 and write no storage; join attempts are
  rate-limited per hashed IP in `JoinLimiterDO`.
- Host/member tokens are stored only as SHA-256 hashes; the E2E invite key
  never reaches this server (URL fragment only).

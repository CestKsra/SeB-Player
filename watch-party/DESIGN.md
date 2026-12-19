# SeB Watch Party — relay / protocol / security / file-transfer architecture

Status: design + implemented core, **nothing deployed or published.**
Update 2026-12-19 (Shehab chose sync + transfer, no screen share, local
playback each device, free first): transfer/relay core implemented in
`core/` + `worker/` (Cloudflare Worker + Durable Object, hibernation) —
see `TRANSFER.md` for the protocol, phases, and blockers (TURN, domain).
Prototype: `relay/` (zero-dependency Node, `node test.js` → 18 tests pass).
SeB constraint honoured: this sits *beside* the player and drives it only through
its existing play/pause/seek/rate/position surface — the frozen player
core/render path is not touched.

Goal: host has a downloaded film; guest on Android / Windows / Linux / web
watches the **same file locally** (no screen share, no transcoding, no server
copy), with synced play/pause/seek, live chat and reactions.

---

## 1. The three modes (in preference order)

| Mode | When | What crosses the network | Verdict |
|---|---|---|---|
| **A. Same file both sides** | Guest already has the file; SHA-256 matches | Only sync/chat/signaling (bytes/sec) | **Default. Cheapest, most stable, least legal exposure.** |
| **B. Host-only → pre-download P2P** | Guest doesn't have it | File once, peer-to-peer, *before* pressing play (or download-ahead) | Recommended transfer path |
| **C. Host-only → encrypted relay** | P2P blocked (strict NAT, no TURN) | File once through relay as ciphertext | Fallback only; bandwidth is the cost |

Never: screen share, server-side storage of the film, public room directory,
streaming/transcoding. Playback is always from a local file on each device,
so quality/stability equals normal SeB playback and a network hiccup pauses
sync/chat, not the picture.

### Why pre-download beats "stream from host"
- A film is 1–10 GB; a guest connection that can *download* it in 10 min may
  still stutter *streaming* it at a peak-bitrate scene. Local file = no
  rebuffering, instant seek, works if host's connection drops mid-film.
- Progressive play-while-downloading is possible later (start at ~15% +
  sequential chunks + enough buffer ahead of playhead) but container details
  bite: MP4 needs `moov` (often at end → host must send it first / remux
  faststart), MKV seeking needs cues. Ship complete-download first; add
  download-ahead as an optimisation with a hard "buffer ≥ 10 min ahead or
  pause-and-wait" rule. Web guest: File System Access / OPFS for the
  downloaded file; plain browser tab without it = mode A only (pick local file).

## 2. File identity & same-file matching

Announced by host at room creation, by guest on join:

```json
{ "sha256": "<full-file SHA-256, hex>", "sizeBytes": 1500000000,
  "durationSec": 5400, "chunkRoot": "<Merkle root of 256 KiB chunk hashes>",
  "container": "mkv", "subtitleSha256": "<optional>" }
```

- **Exact** — sha256 + size equal → play together, zero offset.
- **Same duration (±2 s), different hash** — probably a different encode of
  the same cut. Allowed only after explicit warning + a manual offset
  calibration (±ms slider, stored per pair of hashes). Subtitles may drift.
- **Different** — blocked from sync; offered mode B transfer instead.
- Fast pre-check before hashing multi-GB: sampled fingerprint
  (first/middle/last 1 MiB) to find candidate matches in the guest's library;
  full SHA-256 (streamed, background, cached by path+size+mtime) confirms.
  Hashing 2 GB ≈ seconds on phone flash; do it while the room fills, show progress.
- Title/filename is **not** sent by default (privacy); host may opt in to a
  display title. The hash itself can identify a known file to anyone in the
  room — acceptable inside a private room, another reason rooms are unlisted.

## 3. Sync protocol (the heart)

Transport: one WebSocket per client to the relay. JSON, versioned (`v:1`),
max 16 KiB per control message. Host is the single authority; guests never
send playback commands (prototype enforces `host_only`). Optional later:
"anyone can pause" toggle — still relayed *through* host authority to keep
one clock.

Authoritative state, broadcast on every change and re-anchored by host
heartbeat every 5 s:

```json
{ "type":"sync", "state": { "playing":true, "positionSec":120.0, "rate":1,
  "serverTimeMs": 1734600001500, "epoch": 7 } }
```

- **Clock sync:** NTP-style `time_ping/time_pong` (t0..t3), 5 samples on join
  then 1/min; offset = median of lowest-RTT half (implemented + tested).
  All scheduling is in *server time*; each client converts with its offset.
- **Scheduled start:** play/seek-while-playing take effect at
  `serverTime + 1500 ms` (seek 1200 ms) so every device starts together
  instead of "whenever the packet arrived". Clients pre-seek, hold paused,
  then play at the deadline. This is what makes sync feel exact.
- **Epoch:** every host command increments `epoch`; heartbeats/commands with
  an older epoch are ignored → a delayed packet can never undo a seek.
- **Expected position:** `position + rate × (serverNow − serverTime)`.
  Guest compares local position every 1 s and corrects by drift:
  `<80 ms` ignore · `80–400 ms` playback-rate nudge 0.95/1.05 ·
  `400–1500 ms` seek · `>1500 ms` seek + rebuffer state.
  (Rate nudges need a player rate API — see Instinct needs; without it,
  fall back to seek-only with a 250 ms deadband.)
- **Ready barrier:** host presses play → relay asks all `ready` members;
  anyone buffering/not-ready holds the scheduled start (max wait, then host
  chooses "start without them"). Guest buffering mid-film: guest shows
  "catching up", host optionally auto-pauses room (toggle, default off for
  >2 guests so one bad connection can't hold everyone).
- **Reconnect:** guest rejoins with room code + member token, receives
  current state, seeks to expected position, resumes. Host disconnect =
  room closes after 60 s grace (host token can reclaim the room within it).

## 4. Chat & reactions

Ephemeral, in-room only, never stored server-side (Durable Object memory /
hibernation state only; gone when room closes).

- Chat: ≤500 chars, token bucket 5 burst / 1 per s (prototype-tested),
  rendered as **plain text** on every client (never HTML), name ≤40 chars.
- Reactions: emoji from an allowlist (client-enforced set), bucket 10 / 2 per s,
  stamped with current film position so they can float over the scene and
  optionally replay on rewatch. No custom images/GIFs in v1 (abuse + size).
- Host controls: lock room, kick, mute chat, slow-mode. Report button if
  rooms ever become semi-public (they shouldn't in v1).

## 5. Room codes & access control

- Code: 8 chars, unambiguous alphabet (no 0/O/1/I/L) ≈ 40 bits, e.g.
  `K7QX-4MND` displayed grouped. Invite link: `seb://party/<code>` /
  `https://…/party/<code>#k=<e2e-key>` — the `#fragment` never reaches the server.
- Join attempts rate-limited per IP (10/min in prototype) + exponential
  backoff; code space + limit makes guessing infeasible. Rooms expire in 6 h,
  max 8 members (configurable), host can lock after friends join.
- Host token: 256-bit secret issued at creation (reclaim/control). Guest
  member tokens for reconnect. No accounts needed in v1 — possession of the
  code *is* the invite; optional room password (hashed server-side, Argon2/bcrypt
  on a real backend; on Workers use PBKDF2 via WebCrypto) for extra safety.
- No public listing, no search, no "rooms near you". Ever. (Abuse + legal.)

## 6. Host-only file transfer

### 6a. P2P WebRTC DataChannel (primary)
Relay only carries signaling (`signal` messages: SDP offer/answer, ICE
candidates — implemented in prototype, addressed peer-to-peer inside room).
Then host↔guest direct:

- Chunked: 256 KiB chunks, SHA-256 per chunk, Merkle root announced in-room
  (§2) — guest verifies **every chunk before writing**, rejects/re-requests
  bad ones, resumes from a chunk bitmap after disconnect. Multiple guests:
  host uploads once per guest (cap concurrent; guests who finished can
  re-seed to others — BitTorrent-style swarming is a v2 nicety, design the
  bitmap/manifest so it can be added).
- Backpressure: respect `bufferedAmount` (pause sending > 4 MiB buffered);
  ordered+reliable channel for simplicity in v1 (head-of-line blocking is
  fine for a file). SCTP message-size limits → 256 KiB chunks are safe.
- Encryption: WebRTC is DTLS-encrypted in transit by construction. The
  Merkle root from the room binds content identity; a malicious relay could
  still MITM signaling (swap SDP fingerprints) — mitigate by including the
  host's DTLS fingerprint hash in the invite fragment / verifying a short
  safety code shown on both screens for paranoid mode.
- NAT: STUN (public servers) solves most home NATs. Symmetric NAT / CGNAT
  (common on mobile data in Egypt) needs TURN — that *is* a relay for the
  file bytes, same cost problem as §6b. Options: Cloudflare TURN (Realtime),
  a small coturn on a cheap VPS, or metered TURN free tiers. **Verify current
  free quotas before committing** — they change; do not design assuming
  unlimited free TURN. Budget guardrail: TURN/relay transfer capped per room
  (e.g. 2 GB/day/IP) with a clear "ask host to share the file another way" message.
- Platform cost: Android needs a WebRTC native lib (adds MBs to APK);
  Windows/Linux/web get it from the platform/browser. Alternative for native:
  plain TCP/QUIC hole-punching is *more* work, not less. Decide per Instinct needs.

### 6b. Encrypted chunk relay (fallback)
When P2P fails and no TURN: host uploads chunks to relay, relay forwards to
guest, **stores nothing** (prototype: capped in-memory pass-through,
host-only, rate-limited, 64 KiB prototype cap → 256 KiB production).
Production must be end-to-end encrypted so the relay is blind:
AES-256-GCM per chunk, key in invite fragment, nonce = chunk index,
AAD = room code + index; guest decrypts then hash-verifies (§2). Relay sees
only ciphertext sizes/timing. Hard quotas (per-room bytes, per-IP/day,
concurrent relays) because this is the one path that costs real bandwidth —
on Cloudflare, Workers/DO egress pricing and message-size/CPU limits make
multi-GB relay through a Durable Object the wrong tool; if this path matters,
put chunk relay on a plain VPS/websocket service and keep Cloudflare for control.

### 6c. Pre-download UX
Guest sees: file size, ETA from measured throughput, progress, "start when
done" auto-ready. Host sees upload progress per guest and can cap upload
speed. Transfer pauses when host app backgrounds (Android) — warn host to
keep SeB open / use foreground service with notification.

## 7. Hosting (free-tier-first, control plane)

**Recommended: Cloudflare Workers + Durable Objects + WebSockets.**
One DO instance per room code = natural room state, single-threaded = no
locking, WebSocket Hibernation API = idle rooms cost ~nothing, global edge =
low latency for sync/chat. Control traffic is tiny (KB/min/room), so free
tier plausibly covers personal use; **verify current Workers/DO free limits
(requests, DO duration, message size) at build time** — and note DO free
availability has changed historically. Signaling + sync + chat fit easily;
file bytes must NOT go through the DO (§6b).

Alternatives if Cloudflare limits bite: Deno Deploy / Fly.io / Render /
Railway small websocket service (free tiers shrink/change — check), Oracle
Cloud Always Free VPS (coturn + relay + control on one box; most control,
most ops), or host's own device as relay on LAN (same-Wi-Fi party = zero
internet, mDNS discovery — lovely v2 for couch use).

Fallback ladder per session: same-file sync → P2P transfer → TURN →
encrypted relay (quota'd) → "share the file out-of-band, then mode A".
Control-plane fallback: if relay is down, LAN mode / manual countdown
("press play in 3…2…1" with shared clock offset displayed) still works.

## 8. Security & abuse summary

- `wss://` only in production (prototype is plain `ws://` localhost — do not expose).
- Server validates everything: message size, types, host-only commands,
  position/rate clamps, room membership for signaling/chunks (all in prototype).
- Rate limits: join attempts, chat, reactions, control, chunk relay
  (token buckets in prototype); plus per-IP room-creation cap and
  concurrent-connection cap in production; Cloudflare WAF/rate-limit rules in front.
- Privacy: no file storage, no chat logs, no titles by default, minimal
  metadata (room code, timestamps, member count), short retention, no analytics IDs.
- Client: render chat as text, verify chunk hashes, cap download size to
  announced size (disk-fill protection), ask before writing outside app storage.
- Abuse: private unlisted rooms + host kick/lock + quotas are the v1 answer;
  no public surface = no spam vector worth attacking.

## 9. Copyright / legal caution (not legal advice)

- Mode A (everyone plays their own copy, only sync signals shared) is the
  Teleparty model and carries the least exposure.
- Modes B/C **copy the host's file to the guest**. Even private, even
  encrypted, even unstored, that can be distribution of a copyrighted work
  depending on jurisdiction and the file's provenance. E2E encryption and
  "we store nothing" reduce platform liability/knowledge; they do not make
  the transfer lawful by themselves.
- Safer product posture: market as "watch together, each with your own copy";
  if transfer ships, keep it private/invite-only, no directory, no
  incentivising sharing, respect DRM (never strip/bypass), add a clear
  "only share files you have the right to share" notice, a takedown/abuse
  contact, and get real legal review before any public launch or store listing
  mentioning file sharing. App-store policies also scrutinise this feature.
- Subtitles: same caution; hash-match only by default.

## 10. Prototype evidence

`relay/server.js` + `relay/protocol.js` + `relay/test.js`, zero dependencies,
Node 24. Run: `cd relay && node test.js` → **18/18 pass**, covering:
drift thresholds, clock-offset estimation, chunk hash verify + Merkle root,
file-match verdicts (exact / same-duration / different / invalid), position
extrapolation, room creation (code format + host token), wrong-code
rejection, join + host-file announcement, exact-hash verdict, guest
playback-control rejection, scheduled play (+1.5 s, epoch bump), chat,
reaction, addressed WebRTC signaling, capped chunk-relay pass-through,
oversized-chunk rejection, chat rate limiting, time ping/pong.
Not prototyped: real WebRTC transfer, E2E chunk encryption, DO deployment,
client integration — by design (no deploy).

## 11. Decisions / needs from Instinct (and Shehab)

1. **Transfer in v1 or sync-only first?** Sync-only (mode A) is days of work
   and legally clean; transfer (B/C) is the big build. Recommend ship A,
   then B.
2. Player surface: does SeB expose rate control (0.95/1.05 nudges),
   precise seek, and position polling to a party module **without touching
   the frozen core**? If no rate API → seek-only correction.
3. Android WebRTC native lib acceptable (APK size, maintenance) or prefer
   transfer only on PC/web first?
4. TURN budget: free-tier-only with caps, cheap VPS coturn, or no TURN
   (some mobile-data guests then can't receive files)?
5. Max guests (8 proposed), anyone-can-pause toggle, auto-pause on guest buffer?
6. Accounts or anonymous room codes (proposed: anonymous v1)?
7. Web guest scope: mode A via local file picker only, or OPFS download too?
8. Legal posture sign-off on §9 before transfer is built, and store-listing wording.
9. Cloudflare account/Workers limits verification at build time; domain for
   `wss://` + invite links.
10. Subtitle sync: hash-match requirement, per-guest subtitle choice allowed?

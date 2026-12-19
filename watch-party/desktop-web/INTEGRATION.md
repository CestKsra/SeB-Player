# Watch Party desktop/web — integration guide for Instinct

Local only. Nothing pushed to `CestKsra/SeB-Player`, published, or deployed.
Built against the `src-snapshot/` copy of `desktop/` at **0.9.29** while the
PC version is being updated — reconcile, do not replace blindly. Player
core/render path (`mpv.js`, video window) is untouched throughout.

Shehab's chosen shape: **sync + transfer, no screen share, local file on
every device, Windows/Linux/Web + phone as host or guest.**

## Files to copy into `desktop/`

| File | Runs in | Purpose |
|---|---|---|
| `watch-party.js` | renderer (Electron + Web) | sync/chat/reactions, manifest/bitmap, transfer sender+receiver, WebRTC + relay-fallback channels, OPFS/FSA/Electron stores, streamed JS SHA-256 |
| `watch-party-ui.js` | renderer | panel DOM (text-only chat), roster/verdict/progress rendering |
| `watch-party-glue.js` | renderer, after `app.js` | mounts panel, host/guest flows, host state watcher, guest control lock, store choice |
| `party-ipc.js` | Electron main only | streamed hash (Node crypto), allowlisted chunk reads, guest download store under `userData/watch-party/` |

`party-ipc.js` must **not** ship in the web bundle (it requires `fs`).
electron-builder `files: ["*.js", …]` already picks all four up on
Windows/Linux.

## Patches (verified `git apply --check` against the snapshot)

`patches/watch-party-desktop.patch` (combined) or per-file patches:

1. `desktop-index.html.patch` — CSP `connect-src` pinned to the relay host
   (**replace `RELAY_HOST_PLACEHOLDER`**), `TOGETHER` button in the player
   controls, `#partyHost` panel mount, script order
   `platform → watch-party → watch-party-ui → app → watch-party-glue`.
2. `desktop-app.js.patch` — guest-lock guard in `seekTo`/`setSpeed`/
   `playpause` only. Party sync bypasses these via `seb.cmd`, so sync is
   never blocked by the guard; keyboard shortcuts funnel through the same
   functions and are covered.
3. `desktop-main.js.patch` — `registerPartyIpc(...)` beside the other IPC
   handlers + `allowPath()` in pick-any/pick-video/video:open. Library
   root is checked dynamically (folder picker can move it).
4. `desktop-preload.js.patch` — narrow `seb.party*` wrappers; main
   validates paths/ranges/ids, renderer never gets `fs`.
5. `desktop-sw.js.patch` — party scripts in the PWA shell, `VERSION` v3.
6. `github-workflows-desktop-windows.yml.patch` — **PWA bundle fix**: web
   job now copies `manifest.webmanifest sw.js icon-*.png
   apple-touch-icon.png` + party scripts, with a fail-loud existence check
   (the old bundle 404'd its own manifest/SW/icons).
7. `desktop-package.json.patch` — manifest/icons in electron-builder
   `files` so index.html references resolve in the desktop build too.

## CSS snippet (append to `styles.css`, SeB dark/gold)

```css
/* Watch Party drawer over the player: balanced, no scrolling tabs. */
#partyHost { position: absolute; inset-inline-end: 12px; bottom: 84px;
  width: min(360px, calc(100vw - 24px)); z-index: 40; }
.wp-panel { background: rgba(13,13,15,.94); border: 1px solid #2a2a2e;
  border-radius: 16px; padding: 14px; color: #f2ead9;
  box-shadow: 0 18px 50px rgba(0,0,0,.55); backdrop-filter: blur(10px); }
.wp-head { display: flex; justify-content: space-between; align-items: center; }
.wp-title { font-weight: 700; letter-spacing: .02em; }
.wp-status, .wp-verdict, .wp-transfertext { color: #cbbfa5; font-size: 13px;
  margin: 8px 0; line-height: 1.45; }
.wp-row { display: flex; gap: 8px; flex-wrap: wrap; margin: 8px 0; }
.wp-primary { background: #d9a441; color: #171207; border: 0;
  border-radius: 999px; padding: 8px 14px; font-weight: 700; }
.wp-ghost { background: transparent; color: #f2ead9; border: 1px solid #3a3a40;
  border-radius: 999px; padding: 8px 12px; }
.wp-code, .wp-chatinput { flex: 1 1 140px; min-width: 0; background: #17171a;
  color: #f2ead9; border: 1px solid #3a3a40; border-radius: 999px;
  padding: 8px 12px; }
.wp-codelabel { font-weight: 700; color: #d9a441; align-self: center; }
.wp-roster { display: grid; gap: 4px; font-size: 13px; color: #cbbfa5; }
.wp-bar { height: 8px; background: #26262b; border-radius: 999px; overflow: hidden; }
.wp-barfill { display: block; height: 100%; width: 0; background: #d9a441;
  transition: width .25s ease; }
.wp-chatlog { max-height: 180px; overflow-y: auto; display: grid; gap: 4px;
  font-size: 13px; margin: 8px 0; }
.wp-chatname { color: #d9a441; font-weight: 600; }
.wp-reactions { display: flex; gap: 4px; flex-wrap: wrap; }
.wp-react { background: transparent; border: 0; font-size: 18px; padding: 4px; }
@media (max-width: 640px) {
  #partyHost { inset-inline: 12px; width: auto; bottom: 76px; }
  .wp-chatlog { max-height: 120px; }
}
```

Placement/copy still needs Shehab's eye on a real build (button in player
controls vs library; drawer density) — the panel is one mount point, so
moving it is cheap.

## How the flows work

**Host (PC/web/phone):** open film → TOGETHER → Host. File is identified
by streamed hash (Electron: `party:hash-file` IPC with progress/cancel +
path+size+mtime cache; Web: incremental JS SHA-256 over `Blob.slice`
reads, never whole-file in RAM) producing full SHA-256 + 256 KiB chunk
hashes + Merkle root. Room announces only the identity. A random
AES-256 transfer key is generated; the invite link carries it in the
`#fragment` (never sent to any server).

**Guest with the file:** join → Pick my copy → hash → verdict
(exact / same-duration warning + offset calibration via
`party.setLocalOffsetSec()` / different = blocked from ready). Playback
controls lock; host play/pause/seek/rate sync with scheduled starts,
epoch stale-kill, NTP-style clock offset, drift policy
(<80 ms ignore, 80–400 ms rate nudge 0.95/1.05 with timed restore,
400–1500 ms seek, >1500 ms seek+rebuffer), 5 s host heartbeat, 1 s guest
drift check, chat (500 chars, text-only) + allowlisted reactions.

**Guest without the file:** Download host copy → `xfer-request` signal →
WebRTC DataChannel first (DTLS, backpressure via `bufferedAmount`,
60 KiB subframes). ICE failure/timeout → encrypted chunk-relay fallback
(AES-256-GCM per subframe, AAD binds room+root+chunk coordinates; relay
sees ciphertext only; **refused without the invite key** so file bytes
never cross the relay in clear). Chunks are hash-verified **before**
writing; bad chunks nack + re-request; bitmap meta persists beside the
partial file (Electron `userData` store / OPFS / File System Access with
`keepExistingData`), so resume re-verifies existing chunks and only
missing/corrupt chunks travel. Final pass re-hashes the whole file and
repairs any bad chunk before the file is handed to the player and
announced as exact.

**Phone host/guest:** same relay protocol; Android still needs its side
of `signal`/`chunk` handling + a WebRTC lib decision (DESIGN.md §11.3).
Desktop/web is ready for either role today.

## Relay reality check (prototype limits, measured in code)

The fallback works end-to-end against `../relay/server.js` in tests, but
the prototype relay is **not** a production file pipe:

- `chunk_relay` cap 64 KiB/frame (our subframes fit) but token bucket
  20 burst / 5 per s ≈ **300 KB/s ceiling** — a film would take hours.
- Control bucket 30 burst / 10 per s also caps `signal` acks (we batch
  acks 8-per-message on relay; manifest hash pages are 512 hashes each).
- Host-only binary direction: guest→guest seeding needs DataChannel.
- No member-token reconnect / host reclaim in the prototype relay yet.

Production needs (DESIGN.md §6b/§7): control plane on Workers+DO,
chunk relay (if kept) on a plain VPS/WebSocket service with per-room/IP
byte quotas, TURN decision for CGNAT guests, `wss://` domain to pin in
CSP + glue `CONFIG`. Do not raise prototype buckets and call it done —
bandwidth cost is the design constraint, not a constant.

## Security notes

- Chat/names rendered as text only; reactions allowlisted both sides.
- Manifest caps: ≤64 GiB, chunk count exact vs size, root must match the
  room-announced `chunkRoot` and full SHA-256 before any chunk is wanted.
- Disk-fill guard: writes bounds-checked against declared size (IPC store
  and receiver), OPFS quota checked before download, finalize refuses
  size mismatch.
- IPC hash/read allowlist: library root or explicitly picked/opened path,
  realpath-checked (symlink escape refused). Store ids sanitised, meta
  written via tmp+rename.
- No title/filename sent by default; hash can identify a known file to
  room members (private unlisted rooms only). Transfer copies the host's
  file — DESIGN.md §9 legal posture applies; keep invite-only, no
  directory, "only share files you have the right to share" copy.

## Verify (evidence standard: artefact or it didn't happen)

Local, already run 2026-12-19 (see PLAN.md for output):

```sh
node --check watch-party.js watch-party-ui.js watch-party-glue.js party-ipc.js
node watch-party.test.js            # sync/chat/reactions vs real relay
node watch-party-transfer.test.js   # transfer/storage/RTC-fake/IPC/UI
git apply --check patches/watch-party-desktop.patch  # vs snapshot layout
```

Still required before any "works" claim:

1. Relay domain + CSP/glue config pinned; two real windows (Electron +
   browser) same file → create/join → play/pause/seek/chat/reaction.
2. Host-only transfer on a real LAN + a CGNAT/mobile guest (TURN verdict).
3. **Windows runtime: launch `SeB.exe`** — still untested (mpv named-pipe
   IPC + `--wid`); Watch Party inherits that status, adds no native code.
4. Linux with system mpv; web bundle contains manifest/sw/icons and the
   PWA self-check passes; HEVC web notice still surfaces for guests.
5. Resume after killing the app mid-download (Electron + OPFS), wrong-file
   guest blocked, late joiner lands at expected position.

## Needs from Instinct / Shehab

1. Relay hosting + domain (CSP + `CONFIG.relayUrl`/`inviteBase` pinning),
   TURN budget decision, chunk-relay quota service or relay-fallback cut.
2. Reconcile patches with the in-flight PC update (snapshot is 0.9.29);
   confirm `downloads.js` coexistence and where the finished guest file
   should live (currently `userData/watch-party/`, playable in place).
3. Android transfer side: WebRTC lib + `signal`/`chunk` handling, or
   phone = sync-only guest/host until then.
4. UI placement/copy approval on a real build; legal posture sign-off
   (DESIGN.md §9) before transfer ships beyond private testing.
5. Windows launch test + screenshot (blocks every Windows claim).

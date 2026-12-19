# Watch Party — Android patch plan (prototype, 2026-12-19)

Status: **prototype code only, nothing applied to staging, nothing
pushed/published.** Staging inspected at code186 / v3.16
(`app/build.gradle.kts:25-26`). `RenderRepair.kt` untouched
(sha256 `1330c299…bde1b` before/after — this work never opened it
for writing). Player core/render path: not touched by design.

Why not applied directly: (1) no relay endpoint exists (prototype
relay is localhost `ws://`, app blocks cleartext), (2) no local
Java/Gradle/Android SDK on this machine — builds are CI-only, so a
staging edit could not be compile-verified here, (3) code186 is
mid trial-week unverified on phone; adding a network feature +
dependency to that line now risks the trial. Apply after trial +
endpoint decision, as its own code187+ change.

## Files (drop-in, package `com.ksra.sebplayer`)

| File | Lines | Role |
|---|---|---|
| `WatchParty.kt` | ~340 | Pure core: room-code normalize, file identity, full/sample SHA-256, wire protocol (mirrors `../relay/server.js` exactly), clock offset, drift decision (relay thresholds 80/400ms) |
| `WatchPartyTransportOkHttp.kt` | ~55 | `WpTransport` over OkHttp WebSocket, wss-only |
| `WatchPartyPlayerHook.kt` | ~430 | `WatchPartySession`: hash+cache, connect, host/guest sync via MediaController only, chat/reactions, heartbeat/ping loops |
| `WatchPartyUi.kt` | ~260 | Minimal sheet in existing `PlayerSheet`/tokens: create/join, code copy/share, roster+verdict, reactions, chat, lock, leave |
| `WatchPartyTest.kt` | ~110 | JVM unit tests for pure core → `app/src/test/...` |

Player contact surface (complete list): `MediaController.play()`,
`pause()`, `seekTo()`, `playbackParameters`, `addListener` (own
listener), `PlaybackClock.nowMs()/durationMs` (read-only).
No PlayerView, surface, RenderRepair, PlaybackService, decoder.

## Exact patch (5 small edits)

1. **Copy files** above into
   `app/src/main/java/com/ksra/sebplayer/` (test into `app/src/test/...`).
2. **`app/build.gradle.kts`** dependencies (near line 144):
   ```kotlin
   implementation("com.squareup.okhttp3:okhttp:4.12.0")
   ```
   Android has no built-in WebSocket client. ~800KB. Alternative is
   hand-rolled RFC6455+TLS — not recommended. **Decision needed.**
3. **`PlayerActivity.kt` PlayerScreen** (line refs = code186):
   - near `var showMenu` (L1386):
     ```kotlin
     var showWatchParty by remember { mutableStateOf(false) }
     val watchParty = remember { WatchPartySession(Settings.watchPartyEndpoint) }
     DisposableEffect(Unit) { onDispose { watchParty.dispose() } }
     LaunchedEffect(player) { player?.let { watchParty.attachController(it) } }
     ```
     (Separate effect/listener — do NOT merge into the existing
     `LaunchedEffect(player)` listener at ~L3445; that closure is
     render-critical, cf. code181 lesson.)
   - More sheet, under `header("MORE")` (L7087), Vault-hidden like Cast:
     ```kotlin
     if (!vault) MenuRow(Icons.Outlined.Groups,
         "Watch Party" + if (watchParty.phase == WpPhase.IN_ROOM)
             "  •  ${watchParty.roomCode}" else "") {
         showMenu = false; showWatchParty = true
     }
     ```
   - near `if (showBookmarks)` (L7101):
     ```kotlin
     if (showWatchParty && !vault) WatchPartySheet(watchParty,
         currentUri = currentMediaId(), currentTitle = currentTitle(),
         onClose = { showWatchParty = false })
     ```
   - Optional reaction burst overlay: read
     `watchParty.lastReaction` next to existing `overlayText`
     rendering; fade after ~2s. (Not in prototype UI file.)
4. **`Settings.kt`**: add `watchPartyEndpoint: String` (default `""`
   → feature honestly reports "server is not set up yet"). Set from
   build config / settings UI once relay is deployed. Never hardcode
   a guessed URL.
5. **Manifest: no change.** `INTERNET` already declared;
   `usesCleartextTraffic=false` already forces wss:// (correct).

## Behaviour summary

- Host: create → full-file SHA-256 (progress UI, cached in
  `seb_watchparty_hash` prefs by uri+size) → `create_room` →
  8-char code to copy/share. Host play/pause/seek/rate broadcast;
  play/seek use relay scheduled start (+1500/+1200ms server time),
  host holds and starts with everyone on the echoed state.
- Guest: join by code → hash own file → `announce_file` → verdict
  shown (exact / same-duration-different-file = warn / different =
  warn strongly). Follows sync; drift <80ms ignore, 80–400ms rate
  nudge 0.95/1.05 then restore, >400ms seek. Guest local
  pause/seek → "out of sync" + Resync, never fought.
- Chat (500 chars, relay rate-limited), 6 fixed reactions,
  roster with per-member file verdict, host lock room, host leave
  closes room. Heartbeat 5s (host), time_ping for clock offset.
- Vault playback: entry hidden, identity never computed/sent.
- Streams (http): rejected in v1 with honest message (relay
  identity is a local file; DESIGN mode A). No URL ever sent.

## Blockers / decisions needed

1. **Relay deployment + wss endpoint** (DESIGN §7: Cloudflare
   Worker + Durable Object recommended). Without it the feature
   cannot run at all. Account/domain/limits = Shehab/Instinct.
2. **OkHttp dependency** accept/reject (size vs hand-rolled WS).
3. **Full-hash wait**: multi-GB file = tens of seconds first time
   on Redmi A5-class phone (cached after). Accept, or relax relay
   to accept sampled fingerprint as provisional verdict + full
   hash verifying in background? (Relay change, protocol.js
   `fileIdentityValid`.) Prototype follows current relay.
4. **Reconnect/resume**: relay prototype drops guest on disconnect
   and kills room on host disconnect (no resume token; hostToken
   issued but unused). Mobile networks drop — production relay
   needs grace period + resume (hostToken for host, member token
   for guests) or parties will die on every tunnel/elevator.
5. **Guest control**: v1 host-only (relay-enforced). "Anyone can
   pause" needs relay + product decision.
6. **Name/profile**: no display-name in Settings found; sheet asks
   each time. Persist in prefs with the patch (small).
7. Verify `currentMediaId()` is always a resolvable uri/path for
   local files (it is the queue uri per `saveNow`/mediaId usage);
   SAF `content://` size via OpenableColumns, stream via
   ContentResolver — needs phone trial with Downloads + SAF files.

## Needed from Instinct

- Relay production shape + endpoint (or confirm Cloudflare DO port
  of `relay/server.js`), incl. resume/grace + hostToken use.
- OkHttp yes/no; if no, WS client ownership.
- Hash UX decision (3 above) + whether sampled-fingerprint
  provisional verdict is acceptable protocol-wise.
- Reconcile with desktop/web client (`../desktop-web/`) — same
  frames already; confirm reaction set + chat rendering-as-text.
- After patch: CI build + unit tests, then phone trial script:
  two devices same file (exact), different encode (warn), host
  play/pause/seek sync feel, guest pause+resync, chat/reaction,
  lock, host leave, airplane-mode drop behaviour, Vault hidden,
  portrait/landscape sheet, weak-network drift.

## Evidence (what was actually run)

- Relay suite: `node test.js` → **18/18 pass** (Node 24).
- Cross-check: Node script sending the Android client's exact
  frames to the real relay → `room_created` (8-char code),
  `time_pong{t0,t1,t2}`, guest `joined`+`file_verdict:exact`+
  `roster`, host `sync play` echoed to host+guest with epoch 1
  and future `serverTimeMs`, chat/reaction relayed. All shapes
  match `WpProtocol.parse`.
- `WatchPartyTest` expectations validated via a Python mirror of
  `WpSync.decide`/`WpClock` (all assertions hold). Kotlin itself
  **not compiled** — no Java/Gradle/SDK on this machine; CI must
  compile + run `testDebugUnitTest` before any claim.
- Staging untouched: no files in `seb-ci-staging` modified.

---

# UPDATE 2026-12-19 (later): Shehab chose FULL phased sync+transfer

Decision: best phased build — sync + chat/reactions + host-file
transfer to guest phone/PC/web, **no screen share**, local playback
each side. Still prototype-only in this folder: staging untouched,
no APK, nothing published. Apply as its own code187+ change after
the code186 trial, never inside the trial line.

## New/changed files in this folder

| File | Role |
|---|---|
| `WatchPartyTransfer.kt` (new) | Pure transfer core: 256KiB chunk manifest + Merkle root (identical algorithm to relay/protocol.js), paged manifest (128 hashes/page), one-pass full-hash+manifest builder, resume bitmap (state bound to file sha+size+chunk), verify-before-write receiver, want-bitmap sender w/ backpressure (pause >4MiB, resume <1MiB), AES-256-GCM chunk crypto (nonce=salt8‖index, AAD=file+index), ephemeral ECDH P-256 + HKDF key exchange via signal frames + 6-digit safety code, WebRTC seam interface (`WpPeerChannelFactory`, honest `WpNoWebRtcFactory` placeholder), encrypted-relay framing (≤48KiB parts, header inside base64 because relay drops extra fields), relay quota guard, fallback-ladder planner (same-file → WebRTC direct → TURN → encrypted relay → out-of-band), explicit-consent offer shape |
| `WatchPartyTransferService.kt` (new) | dataSync FGS mirroring DownloadService: progress notification + Cancel, wake/wifi locks only while active, FGS-start rejection caught, NOT sticky (bitmap resume restarts deliberately). Permissions already in code186 manifest (FOREGROUND_SERVICE, _DATA_SYNC, POST_NOTIFICATIONS) — only a `<service>` entry is needed |
| `WatchPartyTransferTest.kt` (new) | 10 JVM tests: merkle vs relay, manifest pages, bitmap binding, GCM tamper/index, ECDH agreement + room binding, loopback sender/receiver with resume (only missing sent), bad-chunk-never-written, relay split/reassemble out-of-order, quota/backpressure/planner ladder, frame garbage |
| `WatchParty.kt` (extended) | `signal`/`chunk` frames parsed + builders (were ignored) |
| `WatchPartyPlayerHook.kt` (extended) | `hostFile`/`myIdentity` state, `onSignal`/`onChunk` glue hooks, `sendSignal`/`sendChunkRelay`, `joinForTransfer` (guest with no file: chat/reactions work, player untouched until download verifies), `announceDownloaded` (announce + ready + resync) |

## Player surface — verified read-only in staging code186

External control exists WITHOUT touching frozen core:
`MediaController.play()/pause()/seekTo()` and rate via
`playbackParameters` (PlayerActivity.kt:1465 `applySpeed`, pitch
fixed 1f there; hook preserves current pitch), position from
`PlaybackClock.nowMs()` (service-player clock, 250ms sampling,
+≤1s extrapolation), duration `PlaybackClock.durationMs`.
`RenderRepair.kt` sha256 `1330c299…bde1b` unchanged before/after.
**Instinct to confirm:** rate nudges 0.95/1.05 through
MediaController on the service player behave on Redmi A5 (no
pitch artefacts / no render-path interaction), and that a second
Player.Listener is safe beside the existing render-critical one.

## Exact integration patch vs code186 (anchors verified 2026-12-19)

Phase 1 — sync+chat (same-file), code187 candidate:
1. Copy `WatchParty.kt`, `WatchPartyTransportOkHttp.kt`,
   `WatchPartyPlayerHook.kt`, `WatchPartyUi.kt` →
   `app/src/main/java/com/ksra/sebplayer/`; tests →
   `app/src/test/java/com/ksra/sebplayer/`.
2. `app/build.gradle.kts` (deps block ~L129-136, media3 1.7.1):
   `implementation("com.squareup.okhttp3:okhttp:4.12.0")` — decision.
3. `Settings.kt` (object Settings, L22): add persisted
   `watchPartyEndpoint` (default `""` = feature honestly off) +
   display name. Never hardcode a guessed relay URL.
4. `PlayerActivity.kt`: state beside `var showMenu` (L1386);
   separate `LaunchedEffect(player)` attach (do NOT merge into the
   render-critical listener); menu row inside `if (showMenu)`
   PlayerSheet (L6974, headers PLAYBACK…) Vault-hidden like Cast;
   sheet beside `if (showBookmarks)` (L1389 state). Reaction burst
   overlay optional next to existing overlayText rendering.
5. Manifest: no change for Phase 1 (INTERNET present, cleartext off).

Phase 2 — P2P transfer (host phone → guest phone/PC/web):
6. Copy `WatchPartyTransfer.kt` + test. Host identity gains
   `chunkRoot` via `WpManifestBuilder` (one pass, cached manifest
   beside hash cache). Guest `joinForTransfer` → offer sheet
   (host name, size, route, safety code) → explicit accept →
   manifest pages via signal → want-bitmap → chunks → verify →
   `announceDownloaded` → sync. Partial file in app storage
   (`filesDir/watchparty/<sha>.part` + `.bitmap` state file),
   preallocated, renamed only after full-file SHA matches; disk
   space checked against announced size before accept.
7. WebRTC implementation behind `WpPeerChannelFactory` — DECISION:
   native lib (e.g. org.webrtc) APK size/ABI splits (arm64 +
   armeabi-v7a) vs transfer-on-PC/web-first. ICE servers + TURN
   credentials fetched from relay at runtime, never hardcoded.
   ICE failure (15s) → planner next rung, shown to user.

Phase 3 — encrypted relay fallback + background:
8. Copy `WatchPartyTransferService.kt`; manifest add beside
   DownloadService (L207): `<service
   android:name=".WatchPartyTransferService" android:exported="false"
   android:foregroundServiceType="dataSync" />`. Manager glue
   registers `WatchPartyTransferManager.onCancel`, drives
   `update()` progress (throttled 1/s), stops service on
   complete/cancel. Android 15 dataSync ~6h/24h budget: pause +
   bitmap-resume, never fight the platform.
9. Relay production changes REQUIRED before Phase 3 is usable:
   raise `maxChunkRelayBytes` (64KiB prototype) and chunk bucket
   (20 burst/5s ≈ 240KB/s — a film would take hours), per-room/IP
   byte quotas, resume/grace + hostToken/member-token reconnect,
   wss endpoint + domain. Control plane on Cloudflare DO; chunk
   bytes NOT through DO (DESIGN §6b) — VPS/websocket relay or TURN.

Rollback: endpoint blank = feature off; removing menu row + files
reverts cleanly; no player-core diff to roll back.

## Trial script (phone + PC, after CI build)

Same-file exact sync feel (play/pause/seek/rate, drift), different
encode warning, guest pause+resync, chat/reaction, lock/kick,
host→guest transfer same Wi-Fi, mobile-data (CGNAT) transfer,
kill app mid-transfer → resume sends only missing, airplane-mode
drop, background host upload with screen off, safety-code match,
Vault entry hidden, portrait/landscape sheet, weak-network drift,
downloaded file plays + verdict exact + subtitles match.

## Evidence for this update (honest)

- Kotlin **NOT compiled**: no Java/Gradle/Android SDK/kotlinc on
  this machine (checked). Static checks only: brace/paren balance
  on all 8 .kt files, anchors/signatures verified against staging
  (CrashLog.record, PlayerActivity, manifest permissions,
  DownloadService pattern, Settings, gradle deps).
- Logic mirrored + exercised in Node: relay suite 18/18 pass;
  Merkle vectors (empty/1/3 hashes, odd-duplicate), AES-256-GCM
  nonce/AAD roundtrip + tag length, ECDH P-256 agreement + HKDF
  48B material, relay split (200KB → 5 parts ≤48KiB+header).
- CI must compile + run `testDebugUnitTest` (both test files)
  before any "works" claim; phone/PC trial is the judge.

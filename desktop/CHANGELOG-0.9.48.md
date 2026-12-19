# SeB 0.9.48 — Watch Party host-only streaming (Web + Desktop)

Third guest mode, **host-stream**, beside the existing same-file and
host-transfer (download-then-play) modes. Only the host has the film;
the guest joins by code/invite, accepts the stream, and starts
playing after a small buffer instead of waiting for the whole
download. No screen share — the bytes are the file itself, decrypted
only on the guest device.

## How it works
- Same encrypted chunk transfer underneath (256 KiB hash-verified
  chunks, WebRTC DataChannel first, AES-256-GCM relay fallback; the
  relay only ever sees ciphertext, and relay fallback is still
  refused without the invite-link key).
- Chunk order is now playhead-priority in stream mode: init chunks
  first (head + tail, so an mp4 `moov` at the end is fetched up
  front), then chunks around the playhead, then the gap, then the
  rest of the file — the download still completes in the background,
  so keep-file, resume and fallback keep working.
- Seek reprioritises: the guest sends its playhead (immediately on
  seek, throttled during playback) and the host re-sorts its send
  queue around it, with a small in-flight window so the change takes
  effect within a chunk or two.
- Playback is MediaSource Extensions `appendBuffer` fed contiguous
  verified chunks (mp4/webm). Faststart mp4 and webm start from
  chunk 0; moov-at-end mp4 starts once the tail chunks land
  (ftyp+moov init, then media). Fragmented mp4 / webm seeks append
  from the next moof/cluster boundary; plain mp4 seeks into
  unbuffered territory resume when the contiguous buffer reaches
  them, with requests already reprioritised there.
- Honest fallback: unsupported container (e.g. mkv), unsupported
  codec (e.g. HEVC with no decoder), no MSE, or an MSE append
  failure switches to download-then-play with a clear message,
  keeping every chunk already received — no restart.
- Pause/play/seek/rate sync, chat and reactions are unchanged; the
  sync adapter drives the stream `<video>` while streaming (desktop
  hides the mpv surface for it; local files still play in mpv).
  Buffering drops the guest's ready flag until the buffer recovers.
- UI: three-mode picker with Arabic/English labels (follows the app
  language), stream button, and a buffer indicator (seconds buffered
  ahead + percent of file) in the party panel; host-stream is also a
  default-mode choice in Settings (panel + app settings chips).

## Verification
- `node --check` on every JS file in both trees.
- Harness simulating chunk arrival / playhead priority / seek
  (30 checks): planner order (init head → tail/moov → playhead
  window → gap → rest), seek reprioritisation, stream-ready after a
  small buffer (not the full file), first arrivals = init chunks,
  playhead window before early gap chunks, seek chunk arriving
  promptly after a mid-transfer seek, pause halting arrivals and
  resume completing with final hash verified, every wire frame
  encrypted, MSE feeder appending contiguously in order and
  appending a moof seek segment, container/codec sniffing
  (faststart mp4, moov-at-end, webm VP9/Opus supported; mkv and
  unsupported codec falling back honestly), panel third mode +
  Arabic/English + buffer indicator.
- Shared files byte-identical between web/ and desktop/ (only the
  pre-existing shell differences remain: index.html theme/CSP,
  platform.js, sw.js shell list, desktop-only files).

## Known limits (real-device trial pending)
- Plain (non-fragmented) mp4 joined mid-film, or seeked far into
  unbuffered territory, must buffer contiguously up to that point;
  fragmented mp4/webm seek by segment instead.
- A `moov` larger than the fetched tail window falls back to
  download-then-play with a message.
- Desktop streaming plays in the renderer `<video>` (MSE), not mpv,
  so mkv/HEVC host files fall back to download-then-mpv there too.

Version bumped to 0.9.48 everywhere (version.txt, app, pro, modes,
layout, transitions, service-worker cache, desktop package.json).
Local build only — not published. Real-device trial pending.

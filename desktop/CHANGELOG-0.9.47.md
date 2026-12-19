# SeB 0.9.47 — PC/Web updater fix (Web + Desktop)

The desktop updater could never see an update. `fetchLatest()` in the
shared `seb-modes.js` read same-origin `version.txt` first — on desktop
that is the bundled copy of the running build itself, so the answer was
always "current". Its only fallback was the GitHub latest release,
which is the Android line (`android-v*` tags, rejected by the version
parser) and carries no desktop asset anyway; and "Update now" opened
that releases page, where there is nothing for PC to download.

## Remote truth first
- `fetchLatest()` now asks, in order, with `cache: 'no-store'` and a
  6-second timeout per source (a source that errors, times out or
  answers junk falls through to the next):
  1. `https://seb-player-web.ksracave.workers.dev/version.txt`
  2. `https://seb.ksra.me/version.txt`
  3. `https://raw.githubusercontent.com/CestKsra/SeB-Player/main/web/version.txt`
- Same-origin `version.txt` survives only as a last-resort fallback on
  **web**, where the origin is the deployment. Desktop never reads its
  own bundled copy as update truth.
- The GitHub releases API/page are no longer consulted at all.

## Update now goes somewhere real
- Desktop: opens
  `https://seb-downloads.ksracave.workers.dev/SeB-Desktop-<version>-src.zip`
  for the exact newer version (via the Electron `openExternal` bridge).
  If the popup is only announcing the build already running, it just
  closes — no pointless reload.
- Web: reloads, as before, to pick up the deployed build.

## Unchanged, on purpose
- Manual check stays honest: update / up to date / ahead of server /
  could-not-check, exactly as the fetch answered — never a fake
  "up to date".
- Arabic/English popup text, Later, and the seen-version logic
  (auto-check stays quiet for a version already seen; manual check
  always reports) are untouched.

## One-time catch
Builds up to 0.9.46 still carry the old updater, so they cannot
discover 0.9.47 by themselves — install 0.9.47 manually once, and
every later release will be found automatically.

Version bumped to 0.9.47 everywhere (version.txt, app, pro, modes,
layout, service-worker cache, desktop package.json). Shared files are
byte-identical in both trees. Local build only — not published.
Real-device trial pending.

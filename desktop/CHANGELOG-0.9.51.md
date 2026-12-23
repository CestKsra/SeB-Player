# SeB 0.9.51 — Player chrome reads fullscreen + update check takes the max (Web + Desktop)

## Player chrome auto-hide
- The controls bar now overlays the player bottom (gradient, no layout
  row) instead of sitting in flow under the picture.
- After the same 3s idle while playing, the top bar and the rail/tabbar
  hide together with the controls (`body.chrome-hidden`): rail column /
  web nav row / phone top bar collapse, tabbar slides away, and the
  picture goes full-bleed. Any mousemove / pointerdown / touchstart /
  keydown reveals the whole chrome and restarts the 3s, exactly as
  before. Leaving the player restores the chrome.
- While chrome is up the picture leaves a measured strip
  (`--controls-h`, plus `--tabbar-h` on phones) so the desktop native
  video window mirrored to `#picture` never paints over the bar; the
  existing ResizeObserver on `#picture` re-mirrors the rect as the
  strips collapse/expand.
- Menus, shortcuts, toast and the Watch Party host overlay above the
  bar instead of shrinking the stage.
- The Watch Party panel (`.wp-panel:not([hidden])`) now counts as an
  open menu in `controlsMenuOpen()`: chrome and cursor stay while the
  party panel/chat is open.

## Update check
- `seb-modes.js` queries every remote source and takes the MAX version;
  one lagging mirror can no longer mask a newer build.
- `seb.ksra.me` (stuck on 0.9.45, Pages project in another account) is
  dropped from the sources until it serves the current build again.
- The player error card's "Get the desktop build" button now opens
  https://seb-downloads.ksracave.workers.dev/ instead of the GitHub
  releases page (Android assets only there).

## Pre-publish audit fixes (2026-12-23, full local tour)
- Error card: the end-file handler pre-set `errorShown` and then called
  `showError()`, which early-returned — a file that failed to play left
  a black player with no card and no desktop-build offer. Fixed.
- Discovery/Photos are fixed overlays; navigating anywhere else now
  puts them away (they stacked and covered the destination screen,
  trapping navigation behind their own back button), and opening one
  closes the other.
- Phone More sheet stayed open after tapping a primary tab on a fresh
  load (addRail rewired tab clicks without the sheet close). Fixed.
- Escape threw a TypeError before any photo was viewed
  (`#proViewer` does not exist yet), and Escape now closes player
  menus as well as the shortcuts panel.
- The MENU tab hides with the rest of the chrome after the 3s idle,
  and the phone top bar actually collapses (theme CSS specificity
  left a 58px empty band above the picture).
- Light theme: Discovery/Photos/drawer follow it instead of staying
  dark. Service-worker shell cache bumped (wp4) for the changed shell.

## Privacy scrub before publish
- No default sync endpoint ships in the public build: profile sync
  now asks for your own sync worker URL + key in Settings. Existing
  saved sync settings on a device are kept unchanged.

## Verification
- `node --check` on every JS file in both trees.
- Shared files byte-identical between web/ and desktop/.
- Audited locally before publish (routes, player chrome/auto-hide,
  menus, subtitles drop, Watch Party panel, update-check max with
  stubbed sources, AR/RTL, phone tabs). Live version.txt to be
  verified after publish; playback/chrome behaviour NOT live-trialled
  — needs his eyes on phone/desktop. seb.ksra.me still serves 0.9.45
  (its Pages project is in a separate account; no DNS/account
  change attempted).

Version bumped to 0.9.51 everywhere (version.txt, app, pro, modes,
layout, transitions, service-worker cache, desktop package.json).

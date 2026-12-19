# SeB 0.9.50 — SeB Menu drawer opacity at source + Brightness legacy reset (Web + Desktop)

## Context
User screenshots (from seb.ksra.me, still serving 0.9.45): SeB Menu
drawer looked translucent with ghost text behind it, Brightness
slider at 40. The drawer ghost was already fixed in 0.9.46
(seb-transitions.css: opaque `#121114 !important`, no item stagger
inside the drawer) and the brightness default in code was already
100 — but two fragilities remained:

## Fixes
- Drawer opacity at source: `seb-pro.css` still defined
  `--pro-panel: rgba(18,17,20,.97)`; only the seb-transitions.css
  override made it opaque. A stale/mixed service-worker cache
  (old transitions + new pro, or vice versa) brought the ghost
  back. `--pro-panel` is now solid `#121114` in seb-pro.css itself
  (web + desktop, byte-identical).
- Brightness/contrast stuck at 40: persisted `img` values are now
  sanitized on load (clamped to slider ranges, non-finite → default)
  and a one-time legacy reset (`imgFix0950` flag) restores
  brightness+contrast to 100 when both sit exactly at the 40 slider
  minimum — the artifact old builds could persist, which then
  survived every update. A deliberate grade with only one of them
  at 40 is untouched.
- Player Pro gains a "↺ Reset image + EQ" chip (image back to
  100/100/100/0/0, EQ flat).

## Verification
- `node --check` on every JS file in both trees.
- Shared files byte-identical between web/ and desktop/
  (seb-pro.js, seb-pro.css diffed clean).
- NOT phone/browser-trialled; local build only, not published,
  not pushed. seb.ksra.me still serves 0.9.45 until the Pages
  project in the Shehabem60@gmail.com Cloudflare account is
  deployed to (connected connector account is iksra.me@gmail.com,
  which has no Pages projects).

Version bumped to 0.9.50 everywhere (version.txt, app, pro, modes,
layout, transitions, service-worker cache, desktop package.json).

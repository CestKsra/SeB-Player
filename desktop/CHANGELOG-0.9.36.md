# SeB 0.9.36 — Logo never reversed in RTL

Cause: the SeB wordmark is Latin text plus a trailing "." from CSS
`::after`. In Arabic (RTL) pages the bidi algorithm moved that neutral
dot to the left, so the logo read `.SeB` on the profile gate, the web
top nav, the phone top bar and the PC rail.

Fix (Web + PC, every page):
- `dir="ltr"` on the logo elements in `index.html` (`.rail-brand`,
  `#railVer`, `#brand`, `.gate-logo`) plus a shared CSS rule
  `#brand,.rail-logo,.gate-logo,.rail-brand,.rail-ver{direction:ltr;unicode-bidi:isolate}`
  so the wordmark always renders `SeB.` left-to-right.
- The gate logo's corner still follows the page (reading-start edge:
  top-right in Arabic, top-left in English) — only the wordmark itself
  is un-mirrored.
- Version bumped to 0.9.36 everywhere (version.txt, package.json,
  app.js, service-worker cache `seb-shell-v0.9.36`).

Verified in Electron with Arabic RTL: web gate, web home nav, web
phone top bar, PC gate pill and PC rail all show `SeB.` correctly,
zero console errors, `node --check` clean. Windows/mpv runtime still
needs a real Windows trial.

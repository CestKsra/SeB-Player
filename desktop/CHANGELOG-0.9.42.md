# SeB 0.9.42 — Instinct PDF (0.9.41) fixes

1. Web title/back overlap: #bar now floats below the nav on EVERY screen
   (was player-only via :has()); non-home screens get extra top padding.
2. Layout audit: visually-hidden live region (.seb-sr / data-audit="skip" /
   clipped 1px) is skipped in clipped-text and covered-controls checks —
   audit no longer FAILs 25/25 on its own screen-reader element.
3. Podcasts on a new profile: three one-tap suggestion chips (Hard Fork,
   The Daily, The Vergecast — all verified CORS-open) instead of a dead
   empty screen. Nothing subscribes until tapped.
4. Profile gate meta wraps to two lines; no more "★ Default · No PIN · A…".
5. Motion: 320ms durations -> 280ms; harness check allows 0 (no motion)
   and reports how many values are off scale instead of a bare FAIL.
6. CI workflow ships inside both source zips at
   .github/workflows/desktop-windows.yml, so the copy list is reviewable
   from the package itself.
7. Player never auto-advances after an mpv error, and a resume landing in
   the last seconds no longer jumps to the next file unasked.

Verified in Electron (web, 1400px, EN+AR): bar below nav with no
title/logo overlap on Settings/Podcasts/Downloads/Video/Music/Books/
Documents, auditLayout PASS, 3 podcast chips, gate meta wraps, no 0.32s
durations, zero console errors. Feed fetch inside this VM's Electron
fails on TLS; the three feeds' CORS headers were verified with curl
(Access-Control-Allow-Origin: *). Windows mpv picture still needs a real
Windows trial; seb.ksra.me deploy depends on hosting access.

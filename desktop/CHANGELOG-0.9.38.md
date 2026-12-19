# SeB 0.9.38 — Instinct PDF fixes (Windows/Linux/Web)

1. CI web bundle: workflow copy list covers every index/manifest/CSS/SW reference (36 files, verify step fails build on missing ref). Patch copy: ci/.github/workflows/desktop-windows.yml
2. Web player title/back no longer overlap nav (bar below nav on player, pill title).
3. Seek: stored drag fraction committed on release (no commit-0), RTL-mirrored, duration guards, pointercancel.
4. Podcast web: fetchText implemented (direct fetch, timeout/size/private-host guards, clear CORS error). Feeds without CORS (e.g. NPR) still need a feed-proxy endpoint — not invented.
5. Motion: screen/mode/menu = var(--slide) 240ms; cards/pops <=280ms; >300ms tokens 118->58, remaining intro/loading/reaction exceptions.
6. Downloads fresh install: Get-downloader row visible immediately, auto-install once with progress, Check queued with reason, humanLinkError names missing yt-dlp.
7. Watch Party auto-accept host file: default false verified everywhere (web/desktop).
8. Downloader format: mp4-preferred selector with any-codec merged fallback (2K/4K not capped), ffmpeg merge mp4 kept.

Not verified: real Windows mpv/HEVC picture, GitHub Actions run, phone trial, seb.ksra.me deploy (hosting unknown).

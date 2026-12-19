# SeB 0.9.39 — Final package: audit gaps closed (web + desktop)

## What 0.9.37 and 0.9.38 brought (summary; 0.9.37 has its own file)
- **0.9.37 "Everything"**: right slide menu in every mode, Discovery
  (Cinemeta films/series, iTunes music, Gutenberg books — browse-only),
  Photos gallery/editor, My List + ratings, smart playlists, voice search,
  Player Pro tools (image adjust, EQ + normalize, scene bookmarks, skip
  intro, stats overlay, clip strip), kids/auto-sync/update chips, remote
  arrow navigation. Logo stays LTR "SeB" in Arabic.
- **0.9.38 "Transitions"** (verified 26/26 in Electron): colour wave
  right→left with the swap mid-screen, whole-shell language flip (RTL swap
  edge-on, logo never mirrored), mode card flip with a frozen ghost of the
  leaving screen, press ripples, capped list staggers, gate logo sheen,
  drawer item stagger. Motion-off / reduced-motion = instant everywhere.

## Fixed in 0.9.39 (the audit list)
- **Update popup restored** (`seb-modes.js/css`, dropped in 0.9.38):
  fetches `version.txt` from the same origin (no-store), compares it with
  the running build and the seen-version; desktop/file origins fall back
  to the GitHub latest-release tag. Arabic/English popup, Update now /
  Later. Manual "Check update" (drawer + Settings → Diagnostics) reports
  exactly what the server said — update / up to date / your build is newer
  / could not check — never a fake "up to date". Desktop Update opens the
  releases page instead of reloading.
- **Auto-sync is real**: the sync payload now carries the resume/progress
  map (newest 300, per-entry timestamps) plus My List/ratings; pull and
  conflict-merge apply them (newest wins) and persist locally, so Continue
  Watching follows the profile across devices. With the toggle on and Sync
  set up, progress pushes itself on pause/end/back/seek (debounced, quiet,
  one at a time) and when the tab hides. Toggle on without endpoint+key
  says so honestly and sends nothing. `saveResume` also keeps the
  in-memory resume map fresh (it was stale until reload).
- **Kids mode is a gate**: enabling requires a profile PIN; exiting always
  asks that PIN. Discovery, Downloads and Settings are hidden in rail/tab
  bar/home/gear/drawer AND refused in code (`show()` + `openDiscovery()`),
  voice search and Player Pro leave the drawer while kids is on.
- **Phone tab bar**: 11 tabs now scroll horizontally with snap + edge fade,
  min-width tabs and 10.5px full labels (short forms: Docs/ملفات,
  تنزيلات, اكتشاف, صور) instead of truncating; the active tab scrolls
  itself into view.
- **Service worker shell complete**: `seb-pro.css/js`, `seb-modes.css/js`,
  transitions and the theme file are in the offline shell; cache bumped to
  `seb-shell-v0.9.39`.
- **Per-mode entrances are distinct again**: home rise, video cinematic
  zoom + letterbox clip, music slide + disc spin, books page flip (spine
  side follows RTL), documents blur-fade, downloads sweep, podcasts wave,
  discovery sparkle stagger, photos zoom, settings side sweep (RTL-aware).
  Reduced-motion / motion-off disables them all.
- **Arabic i18n**: drawer headings/buttons, Discovery title/shelves/genres/
  search/loading/error, Photos title/buttons, kids/auto-sync/update
  messages, rail labels (اكتشاف/صور) — all follow the profile language
  live, including mid-session language flips.
- **Watch Party settings in Settings**: party name, default mode (same
  file on both devices OR host-file transfer — both options), shared vs
  host-only control, chat, reactions, auto-accept, keep-file. They edit
  the same store as the party panel and apply live via the glue. Kids and
  auto-sync toggles also live in Settings now.
- Version 0.9.39 everywhere: `version.txt`, `package.json`, `app.js`,
  SebPro/SebModes, service-worker cache. Logo stays LTR "SeB", gate logo
  left + full width in Arabic web, Netflix-style web vs Studio PC themes,
  profile gate/language, subtitles, speed menu and Watch Party both
  modes unchanged.

## Verified / not verified
- `node --check` clean on every JS file in both trees; local HTTP serve +
  curl 200 on key files; Electron headless screenshots/checks (see the
  delivery report for the exact list).
- NOT verified here: Windows mpv playback (needs Shehab's real device),
  live Discovery API rendering in a real browser, the sync Worker round
  trip against the deployed endpoint, and seb.ksra.me hosting (unknown —
  nothing was published or deployed).

## Also merged into 0.9.39: the Instinct PDF fixes (0.9.38 PDF line)
Merged 2026-12-19 from the seb-0936 tree (3-way merge, base 0.9.37) on top
of the transitions + final-package line above; see CHANGELOG-0.9.38.md.
- CI web bundle: workflow copy list covers every index/manifest/CSS/SW
  reference, now including seb-transitions.css/js (38 files) with the
  verify step that fails the build on a missing reference
  (ci/.github/workflows/desktop-windows.yml, delivered beside the trees).
- Web player title/back no longer overlap the nav.
- Seek: stored drag fraction committed on release, RTL-mirrored, duration
  guards, pointercancel handled.
- Podcast web fetchText implemented in platform.js (timeout/size/private-
  host guards, clear CORS error; feeds without CORS still need a proxy).
- Motion tokens: screen/mode/menu = var(--slide) 240ms, cards/pops
  <=280ms; the distinct per-mode entrances above are kept but retimed to
  var(--slide)/var(--t3).
- Downloads fresh install: "Get the downloader" row visible immediately,
  auto-install once with progress, Check queued with a reason,
  humanLinkError names the missing yt-dlp.
- Watch Party auto-accept host file defaults to false everywhere.
- Downloader format: mp4-preferred selector with any-codec merged
  fallback (2K/4K not capped), ffmpeg merge to mp4 kept.

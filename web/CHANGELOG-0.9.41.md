# SeB 0.9.41 — Everything, officially (Web + Desktop Windows/Linux)

Official merge release: 0.9.40 profiles base + all-modes layout layer +
balanced motion, one version everywhere (package.json, version.txt,
service-worker cache `seb-shell-v0.9.41`, update popup, SebPro/SebModes/
SebApp/SebLayout version strings).

## Merged: all-modes layout layer (new seb-layout.css + seb-layout.js, both trees)
- One token scale + per-mode accent identity (headings, cards, focus ring,
  progress, chips, drawer edge, nav) across Home, Video, Music, Books,
  Documents, Downloads, Podcasts, Discovery, Photos, Settings, Player,
  Watch Party.
- Designed empty (dashed accent panel), loading (shimmer skeleton +
  aria-busy) and error states in every mode.
- Responsive full-width, no side cuts: phone 2-col video posters, clamped
  books/music art, discovery/photos shelves, downloads card stacks,
  settings/search wrap; 2K (≥1900) and 4K (≥3000) type/card scale.
- Keyboard/focus: rows/cards/photos are labelled focusable buttons,
  Enter/Space, arrows/Home/End (RTL-aware), "/" focuses search, mode-coloured
  focus-visible ring, live-region mode announcements AR/EN.
- Right slide menu in every mode: closed drawer is inert + aria-hidden,
  aria-expanded/controls, focus-in, Tab trap, focus-return.
- Performance: ambient hero/intro film respects OS reduced-motion,
  motion-off, data-saver, slow links, low battery (poster fallback);
  lazy async images.
- Arabic RTL: no letter-spacing on Arabic headings (desktop fixed), Arabic
  font stack, drawer stays physical right, LTR "SeB." logo dot completed.
- Touch ≥44px on coarse pointers, 16px phone inputs (no iOS zoom), player
  menus/controls fit small screens, Watch Party panel capped + scrollable.
- Reduced-motion / motion-off collapses all animation/transition durations.

## Merged: balanced motion (seb-transitions + seb-modes, both trees)
Animation everywhere, never over: press/feedback 120–220ms, screen/mode
240–340ms with flip ≤24°, colour wave 460ms translucent, language flip
~410ms with softer alpha dip, stagger ≤18ms/item capped ≤120ms total,
spring overshoot ≤1.08, one primary + one secondary motion at a time,
player picture never transforms, reduced-motion = instant.

## Retained from 0.9.38–0.9.40
Profiles overhaul (avatars, editor, kids, PIN, default, stats, gate
"مين بيتفرج؟" with greeting in the user's language, Web gate logo physical
LEFT in Arabic), Discovery/Photos/My List/Kids PIN/voice search/Player Pro,
right sliding menu all modes, per-mode styles, colour wave / language flip /
mode card flip, update popup Arabic/English, PDF fixes (CI bundle copy list
+ verify step, player title/back clear of nav, seek drag, podcast fetchText,
240ms motion tokens, Get-the-downloader fresh-install row, Watch Party
auto-accept default OFF, mp4-preferred downloader selector), hero-video lag
fix (hero only when Home visible), logo SeB LTR-correct.

## CI
ci/.github/workflows/desktop-windows.yml: web bundle copy list includes
seb-layout.css/js, node --check covers seb-layout.js, verify step fails the
build if index.html/manifest/CSS reference anything not copied. Windows +
Linux + Web jobs unchanged otherwise.

## Verified (this build, before packaging)
- node --check: 25/25 JS files (web + desktop).
- Static audit: web refs 37/37, desktop refs 36/36, SW shell 24/24 both
  trees, no duplicate ids, CSS braces balanced, shared files identical
  web↔desktop (platform.js differs by design).
- Local HTTP serve of web: 23/23 referenced files 200.
- Electron/Xvfb smoke (Arabic): main suite 30/31 — the one FAIL was the old
  harness expecting a PIN for the already-active profile; 0.9.40 by design
  only asks PIN for a locked non-active profile. Supplemental suite 8/8:
  clean gate, PIN ask/wrong/right for locked profile, profiles editor,
  drawer aria-expanded + inert open/closed, phone 390 no overflow.
  Zero renderer console errors in both suites. Gate logo left = 58px.
  Update popup Arabic + 0.9.41, manual check current/0.9.41/origin,
  SW shell seb-shell-v0.9.41 incl. layout files, per-mode animations,
  kids PIN gate, Watch Party settings, desktop gate/home/settings.
- Screenshots: web gate AR, web home AR, drawer AR, phone 390 AR,
  desktop home AR (with update popup), PIN gate AR.

## Not verified here (needs Shehab's trial)
- Windows real mpv/HEVC playback, Windows/Linux packaged installers
  (CI builds them; not built in this VM).
- Live Discovery APIs (network/TLS in sandbox), sync round trip on real
  hosting, seb.ksra.me deployment (hosting unknown — not deployed,
  no DNS changed; these packages + links are the release).

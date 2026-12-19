# SeB 0.9.35 — Who's watching? + Netflix-style web, studio PC

## Welcome / intro (web + PC)
- Every entry now opens a Netflix-style profile gate: animated SeB logo,
  "Who's watching?", coloured profile tiles (initial + colour per profile,
  lock badge on PIN profiles), Add profile (max 5) with inline name form,
  Manage profiles, language picker, and the tour. No click-anywhere skip;
  Enter picks the current profile, Escape only after the first visit.
  Turn it off in Settings → Intro.
- The welcome speaks the user's language: profile language → saved choice →
  browser/device language → English. Arabic (Egyptian wording), English,
  French, Spanish, German. Arabic flips the whole shell RTL.
- Language is per profile (Settings → Language, or pick it on the gate —
  it sticks to the profile you enter). Nav, home headings, hero, greeting
  (time-of-day) and library cards follow it.
- PIN profiles ask for the PIN from the gate and enter on success.

## Web — Netflix-like
- Translucent top nav, cinematic billboard hero (intro film, title from
  Continue/Recent, Play + Browse), horizontal snap rows for Continue /
  Recent with poster cards and hover zoom, library as poster row.
  Responsive phone (bottom tab bar) → PC → 2K/4K, RTL-safe.

## PC — Studio Console (deliberately different)
- Glass sidebar, inspector density, poster grid (not rows), calmer hero
  banner, same profile gate in studio styling. 1080p → 4K scaling,
  narrow window falls back to the phone shell, RTL-safe.

## Version
- Unified 0.9.35 (package.json, version.txt, SEB_VERSION, service worker;
  web shell cache now includes theme-web.css).

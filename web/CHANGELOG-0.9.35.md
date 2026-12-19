# SeB 0.9.35 — Full width + background lag fix

## Full width, no side cuts (Web + PC)
- Removed every centred max-width column (Web 1560/920px, PC `--pc-max`
  1680–2920px, base 1080px, settings caps). Every screen — Home, Library,
  Downloads, Podcasts, Docs, Settings, Player — now uses the whole window;
  only gutter padding remains, phone → 2K/4K.
- Web hero is full-bleed edge to edge (no radius/margin). PC hero stretches
  the full console content width beside the rail.
- Web top nav fits without cutting at 1024–1500px (smaller items/logo,
  space reserved for the settings gear).

## Background lag — cause found and fixed
Cause: the hero background film (`heroVid`) played forever once Home
painted — behind the profile gate, on every other screen, while a film
played, and in a hidden tab — a second video decoder plus full-screen
compositing, on top of heavy `backdrop-filter` blurs (16–24px nav/rail)
repainting over the moving film, animated 70px-blur orbs, and both
background videos preloading/decoding at startup.

Fixes:
- Hero film plays only while Home is visible, the gate is closed, the
  window/tab is visible, motion is on, and the hero is on screen
  (IntersectionObserver + visibilitychange + screen changes).
- Intro film/music `preload="none"`; intro decoder is released
  (src removed) when the gate closes. Hero gets a poster frame so the
  background is instant without decoding.
- Animated blur orbs removed; nav/rail/tab-bar/gate backdrop blurs
  capped at 6–10px; fixed glow layer promoted/contained so scrolling
  does not repaint it.

## Verified (Electron, Arabic, 2560px + 390px)
- Web: hero 2550/2560px (scrollbar), settings 2560/2560, phone hero
  380/390. Hero paused at gate and on Settings, playing on Home,
  intro decoder released after gate.
- PC: content 2230px beside 330px rail at 2560 (full content width),
  settings 2230, hero paused off Home.
- `node --check` clean both builds. Windows/mpv runtime still needs a
  real Windows trial.

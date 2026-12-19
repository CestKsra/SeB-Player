# SeB 0.9.46 — animation ghost-overlap fix (Web + Desktop)

Same ghosting Shehab filmed on the phone: the arriving screen faded
in from opacity 0 over a transparent background while its children
staggered in from opacity 0 on top of it, translucent sheets/drawers
showed the screen behind them, and the language swap dipped to
opacity .25 so the old text showed through the new. All fixed in the
shared `seb-transitions` / `seb-modes` CSS+JS (identical in both
trees):

## Opacity floor — nothing entrances below .82
- Screen glide: opacity .88 → 1 (was 0), slide 28px → 12px,
  scale .985 → .995, 300ms → 220ms (`--seb-screen` and `--slide`).
- Every entrance keyframe floored: fade .88, children .90,
  sheets/menus/toast/update-popup .92, reader page .88 (was .30),
  gate non-picked profiles .82 (was .50), toast exit .82 then hidden.
- Overrides for entrances that lived in other files: library rows
  (`rowIn` from 0), hero + hero children (`webHeroIn`/`pcScreen`
  from 0), profile gate (`gateIn`/`webGateIn`/`pcBeat` from 0),
  mini player (`miniIn`), profile editor (`profEdIn` from .4),
  Discovery/Photos viewer + skip button (`proZoom`/`proUp`).
  The accent ring and theme veil still fade fully out — they are
  disappearing overlays, not content entrances.

## Opaque screens, sheets, drawers
- Every screen paints `background:var(--bg)`; Discovery/Photos keep
  their opaque ground and now use the same floored glide instead of
  `proUp` from opacity 0.
- Drawer + tab: `--pro-panel` is solid `#121114`
  (was `rgba(18,17,20,.97)`).
- More sheet: solid `var(--card)` (was 96% color-mix fading from 0).
- Menu, shortcuts, mini player, tab bar, PIN/tutorial cards, toast:
  solid `var(--card)`; Watch Party panel solid `#0d0d0f`
  (was .94 alpha); photo viewer solid `#050507` (was .96).
  Scrims still dim — that is their job — but the sheet on top is solid.

## No child stagger during a screen transition
- CSS: while `.seb-glide-in` runs, mode cards, stats, hero, greeting,
  library rows and pro cards/items inside the arriving screen have
  `animation:none` — still and fully opaque.
- JS: `SebTrans.stagger()` now refuses during any screen transition
  (busy clock or a live glide class) and sets `animation:none`, not
  just a zero delay. Stagger outside a transition (first paint, a
  list rebuilt in place) is kept, capped at 90ms as before.
- Menu items, drawer buttons/items, Discovery/Photos cards/figures
  and the pro-screen header no longer stagger/fade inside their
  parent's entrance at all — the parent moves once.

## Language / profile dip
- Dip floor .25 → .88, slide 12px → 6px, scale .992 → .998,
  90ms out + 130ms back (220ms total). Old language no longer
  ghosts through the new one; latest tap still wins.

## Reduced motion / motion off
- Fully instant everywhere: `animation:none; transition:none` on all
  elements and pseudo-elements, including the drawer's visibility
  delay. JS swaps were already instant; CSS now matches.

Version bumped to 0.9.46 everywhere (version.txt, app, pro, modes,
layout, service-worker cache, desktop package.json). Local build
only — not published. Real-device trial pending.

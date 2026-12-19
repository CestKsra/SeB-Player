# SeB 0.9.49 — 3s controls auto-hide + profile gate layout (Web + Desktop)

## Player controls auto-hide: exactly 3s
- Auto-hide is now exactly 3000ms of no activity (was 2600ms), shared
  `app.js` byte-identical in web and desktop.
- Reveal + restart the 3s on `mousemove`, `pointerdown`, `touchstart`
  and `keydown` (pointer/touch are new; keyboard already worked).
- Hides only while actually playing (player screen, file loaded, not
  paused). Never hides while paused, while any player menu / shortcuts
  panel is open, or while scrubbing the seek bar — checked both when
  scheduling and again when the timer fires, so pausing / opening a
  menu / starting a scrub inside the 3s cancels the hide.
- Ending a keep-visible state restarts a fresh 3s from that moment:
  resume, file loaded (incl. next track), menu/shortcuts close, and
  scrub release/cancel all re-arm the timer instead of leaving the
  controls up until the next stray mouse move.
- The cursor hides with the controls (`#player.controls-hidden`,
  descendants included so pointer-cursor children cannot float over
  the picture) and comes back with the same activity that reveals them.

## Profile gate layout
- Logo reads "SeB." with the dot visible and unclipped, pinned to the
  physical top-left in every language including Arabic RTL (desktop
  pill included — it had no dot and spaced "S E B" before).
- Profile tiles are equal width and equal height, Add tile included:
  web Add is now a dashed avatar + label like every other tile instead
  of a tall dashed box; desktop cards are fixed-width (168px) so five
  tiles fit one row instead of Add wrapping alone to a second row.
  Balanced sizes: web 148px desktop / ~105px at 390px phone,
  desktop 168px / 104px narrow.
- Name, meta and last-active lines wrap (meta on two reserved lines)
  instead of truncating with ellipsis or clipping, at phone 390px and
  desktop widths; reserved line heights keep every tile the same
  height even when one name/meta wraps and another does not.
- Bottom actions (manage profiles / language / tour) are one grouped,
  centred, equal-height row that wraps as a group — no more auto-margin
  spread across the full width.
- The right MENU edge tab (and its drawer/scrim) never floats over the
  gate; the decorative intro dock ghost is gone from the gate too.
- No visible scrollbar and no horizontal ghost: the gate fits 390×844
  and 1440×900 with `scrollWidth/scrollHeight` equal to the viewport
  (overflow-x hidden, scrollbar hidden; still scrollable if eight
  profiles ever overflow a short window).

## Verification
- `node --check` on every JS file in both trees (25 files).
- Timer harness driving the real auto-hide block from `app.js` with
  fake timers (31 checks): exactly 3000ms, all four reveal events,
  hide + cursor-hide while playing, no scheduling while
  paused/menu/scrubbing/not-loaded/off-player, fire-time cancellation
  when any of those starts inside the 3s, fresh 3s after resume.
- Headless-Chromium Arabic gate screenshots + geometry at web
  390×844, web 1440×900, desktop 1440×900 and desktop 390×844
  (seeded profiles incl. default/kids/PIN/long name): logo dot left,
  all tiles equal (web 105×218 phone / 148×238 desktop; desktop
  104×201 narrow / 168×218), meta 2 lines everywhere, actions grouped
  centred equal-height, MENU tab `display:none`, no scroll overflow.
  Screenshots: `your_files/seb-0.9.49-gate/`.
- Shared files byte-identical between web/ and desktop/ (only the
  pre-existing shell differences remain: index.html theme/CSP,
  platform.js, sw.js shell list, desktop-only files).

Version bumped to 0.9.49 everywhere (version.txt, app, pro, modes,
layout, transitions, service-worker cache, desktop package.json).
Local build only — not published. Real-device trial pending.

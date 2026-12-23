# SeB 0.9.45 — dynamic glide motion (Web + Desktop)

Shehab filmed Settings lagging: the full-screen 3D flip and the colour
wave are gone, everywhere. New motion system, balanced and calm:

## Removed (the lag)
- Full-screen 3D card flip for mode/language (shell went edge-on at
  88deg, ~410ms) and the incoming screen's rotateY flip.
- Full-screen colour-wave overlay sweeping right→left (460ms) on
  accent/theme/reader changes.
- Frozen ghost clone of the leaving screen (a whole second DOM tree
  repainting over the new screen).
- Per-mode entrance keyframes stacked on top of the screen transition
  (clip-path sweeps, filter blur, rotateY page, sparkle, disc spin).
- Every backdrop-filter blur (tab bar, rail, drawer, menus, Watch
  Party, gate) — they repainted over scrolling/video every frame.
  Surfaces are solid/semi-opaque instead.
- Animated box-shadow/filter transitions, press ripple, gate sheen,
  blurred intro orbs, logo blur-zoom, stagger delays up to 800ms.

## New: dynamic glide
- Mode/screen: ONE directional shared-axis glide — 28px slide from the
  section's side in the order (RTL-mirrored), fade, scale .985→1,
  cubic-bezier(.22,1,.36,1), 300ms. Leaving screen hides instantly;
  rapid switching lands on the latest screen, no ghosts. Player
  picture never transforms (fade only, controls rise).
- Language/profile: crossfade + 12px directional slide, text/RTL swap
  at the midpoint, 280ms total. Latest tap wins, never half-swapped.
- Accent colour: instant variable swap; only accent-coloured elements
  transition colour (240ms); a small ring expands from the tapped
  swatch. No overlay crosses the screen.
- Theme: old background held as ONE solid layer fading by opacity
  (240ms) while the new theme swaps underneath in a single repaint —
  cheaper than transitioning colours on every element.
- Reader paper: same veil, clipped to the page rect only.
- Avatar shape: border-radius settles over 200ms.
- Presses 120–220ms, screens 240–340ms, staggered children only when
  no screen glide is running (delay capped 90ms), transform/opacity
  only, will-change only during an animation.
- Motion off / prefers-reduced-motion: everything instant.
- Hero background-video lag fix, 5-tab bar, scrollbar fix, LTR SeB
  logo (gate logo pinned left in Arabic too), update popup, profiles
  and Discovery unchanged functionally.

## Watch Party compact
- Reactions: ONE horizontal line only — never wraps into a grid/tray;
  scrolls sideways if it ever outgrows the screen (scrollbar hidden).
- Chat panel smaller: 320px desktop, 292px on phones (was 360px /
  full-width), tighter padding, smaller chat bubbles (fit-content,
  12.5px / 12px phone), shorter log (140px / 96px), smaller input and
  buttons. Phone input text stays 16px so iOS does not zoom the shell.

Local build only — not published. Real-device trial pending.

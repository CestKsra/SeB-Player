# SeB 0.9.40 — Profiles, properly (web + desktop)

Profiles went from "a name and a PIN" to a real Netflix-style system.
Everything below is functional, shared byte-identically between the web
and desktop trees, and works in Arabic (RTL) and English. Old profiles
migrate in place — nothing is dropped, PINs stay SHA-256 hashes.

## Avatars
- Three kinds per profile: **letter**, **emoji** (24 to pick from), or an
  **uploaded photo** (centre-cropped to a 256px square on-device, stored
  as a small JPEG data URL in the profile; never uploaded anywhere).
- **10 gradient colours** and **4 shapes** (rounded, circle, squircle,
  ring) per profile. The same avatar renders on the gate, in Settings
  cards and in the editor preview.
- Existing profiles keep the colour their tile already had.

## The gate ("Who's watching?")
- Tiles now carry badges (★ default, 🧒 kids, 🔒 PIN / no PIN, language)
  and a last-active line (today / yesterday / date).
- **Manage profiles** is a real mode on the gate, Netflix-style: tiles
  get a ✎ badge and a gentle wiggle, tapping one opens the editor, and a
  PIN-locked profile asks for its PIN before it can be edited.
- **Keyboard**: arrows move between tiles (RTL-aware, Up/Down jump rows),
  Home/End, number keys 1–8 pick a profile, Enter opens the default,
  Esc leaves manage mode. The default profile is focused on open.
- **Gate logo fixed in Arabic web**: it now sits pinned to the physical
  top-left (it used to float ~290px in, trapped inside the centred gate
  column). Logo stays LTR "SeB" in every language; desktop pill logo
  also moved to the top corner.

## Editor (create + edit, from gate and Settings)
- One editor for everything: name, avatar kind/emoji/photo, colour,
  shape, language, theme, accent, kids flag, default flag, skip-gate
  flag, PIN set/change/remove (removal asks for the current PIN),
  duplicate and delete (two-tap confirm). Create flow offers
  "Create & enter" or "Create only", with an optional PIN up front.
- Per-profile preferences (language/theme/accent) edit the profile they
  belong to, even when it is not the active one.

## Profile rules that are actually enforced
- **Kids profiles**: entering one turns Kids mode on; a kids flag cannot
  be set without a PIN (so there is always a way out), and leaving Kids
  mode for an adult profile always asks the current profile's PIN —
  wrong PIN is refused and Kids stays on.
- **Default profile**: exactly one, focused first on the gate, Enter
  opens it. **Skip the gate** opens SeB straight into the default
  profile (only honoured without a PIN).
- **Duplicate** copies settings/avatar/language but never the PIN or the
  stats. **Reorder** by drag-and-drop or ‹ › buttons. Limit is now
  8 profiles everywhere (existing extra profiles are kept).
- **Per-profile stats**: plays, watched time and last title are tracked
  per profile from real playback, plus created/last-active dates, shown
  on Settings cards and in the editor.
- Settings profiles are now cards (avatar, badges, stats, last title,
  Switch/Edit/★/duplicate/reorder/delete), drag to reorder.
- Backup already carried the whole profile list; profile sync now also
  carries name/avatar/kids (photo only when small enough).

## Motion
Balanced, not overdone: one short hover lift, a gentle manage wiggle,
editor fade/slide ≤280ms, capped gate stagger as before. Motion-off and
prefers-reduced-motion disable all of it, and the editor never depends
on an animation finishing to be visible.

## Verified / not verified
- Electron (Xvfb) functional run, 23/23: Arabic RTL gate + logo pinned
  left (58px), default focus, RTL keyboard, manage mode, PIN-guarded
  edit, avatar emoji/colour/shape save, create kids+PIN → Kids on,
  wrong/right PIN exit, duplicate (no PIN/stats copied), reorder,
  exactly-one-default, photo upload → cropped data URL, Settings cards,
  desktop gate/editor/settings. Zero console errors.
- `node --check` clean on every JS file in both trees; local HTTP serve
  200 + version.txt 0.9.40; shared files byte-identical web↔desktop.
- Screenshots: web gate/manage/editor/settings/phone + PC
  gate/manage/editor/settings (Arabic).
- NOT verified here: real Windows mpv playback, seb.ksra.me hosting
  (unknown — nothing deployed), Android (separate tree; see
  ANDROID-PROFILES-PARITY.md for the prep notes).

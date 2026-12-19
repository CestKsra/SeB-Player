# Android profiles — parity prep notes (from web+desktop 0.9.40)

Shehab wants profiles improved on ALL versions (phone, web, desktop).
Web+desktop shipped the system below in 0.9.40; Android staging was not
touched. This is the contract to mirror on Android so the three feel
like one product and backups/sync stay compatible.

## Data shape (keep identical)
Profile entry in the profile list (`seb.profiles.v1` on web/desktop):
```json
{
  "id": "p…", "name": "…", "pin": "<sha256 hex or ''>",
  "profile": { "name": "…", "theme": "dark|sepia|light",
               "accent": "amber|blue|green|rose", "language": "auto|ar|en|fr|es|de",
               "speed": 1, "resume": true, "volume": 100, "autoplay": true,
               "motion": true, "subShadow": true, "subBox": false, "introOn": true },
  "avatar": { "kind": "letter|emoji|photo", "emoji": "🦁",
              "color": "amber|ember|forest|violet|rose|ocean|teal|plum|lime|slate",
              "shape": "rounded|circle|squircle|ring",
              "photo": "data:image/jpeg;base64,… or ''" },
  "kids": false, "isDefault": true, "skipGate": false,
  "createdAt": 0, "lastActiveAt": 0,
  "stats": { "plays": 0, "seconds": 0, "lastTitle": "" }
}
```
- PIN hash: `SHA-256("seb:" + id + ":" + pin)`, 4–8 digits, never plaintext.
- Photo: centre-crop square, 256px JPEG (~≤120KB data URL), on-device only.
- Migration: old entries get defaults in place; exactly one `isDefault`
  (first flagged, else active/first); `skipGate` only on the default.
- Limit 8 profiles; never delete existing extras to enforce it.
- Emoji set (24): 🦁🐯🦊🐼🦉🐺🦄🐲🎬🍿🎧🎮⚽🚀🌙⭐🔥💎🎭📚🎸🏆🧒👑
- Colour gradients: amber #f0b84a→#b95d12, ember #e50914→#6d050b,
  forest #2f9e6e→#0d4d33, violet #7b5cd6→#2c1660, rose #d94f8a→#5c1030,
  ocean #3f8fd2→#123a63, teal #2bb3a3→#0b4f4a, plum #a34fd9→#3d1160,
  lime #9bc53d→#3f6212, slate #8b93a7→#2e3444 (145deg).
- Default colour for a legacy profile: hash of id mod 6 over
  [amber, ember, forest, violet, rose, ocean] (same as web/desktop).

## Behaviour rules (enforce, don't just paint)
1. Gate tiles: avatar + name + badges (★ default, 🧒 kids, 🔒 PIN/no PIN,
   language) + last-active (today/yesterday/date). Default focused first.
2. Manage mode on the gate: ✎ badge + gentle wiggle, tap = edit,
   PIN profile asks its PIN before editing (except the active profile).
3. Kids: entering a kids profile turns Kids mode ON. Kids flag cannot be
   set without a PIN. Leaving Kids for an adult profile always asks the
   current profile's PIN; wrong PIN refused, Kids stays on. Kids locks
   Discovery/Downloads/Settings (existing 0.9.39 rule) — keep it.
4. Default: exactly one; Enter/confirm opens it. Skip-gate opens straight
   into the default, honoured only when it has no PIN.
5. Duplicate copies settings/avatar/language/kids — never PIN, never
   stats, never default/skipGate. Name + " copy"/" نسخة".
6. Reorder: drag + ‹ › buttons; order persists and the gate follows it.
7. Delete: two-tap confirm; deleting the default promotes the first
   remaining; deleting the active switches to default/first; per-profile
   vault/feeds data for that id is removed.
8. Stats are real: plays/watched-seconds/last-title counted per active
   profile from playback; lastActiveAt stamped on enter/boot.
9. Editor edits a non-active profile's language/theme/accent without
   switching into it. PIN removal asks for the current PIN and clears
   the kids flag. Create flow: name/avatar/colour/shape/language/theme/
   accent/kids/default/skip-gate + optional PIN, "Create & enter" /
   "Create only".
10. Sync payload carries `profileMeta {name, kids, isDefault, avatar}`
    (photo omitted if >90KB); applying it must not enable kids without
    a local PIN. Backup carries the full profile list as-is.

## Look & motion
- Netflix-like gate, SeB logo LTR always; in Arabic the web gate logo is
  pinned physical top-left — on phone keep the logo LTR and unmirrored.
- Balanced motion: short hover/press lift, gentle manage wiggle, editor
  ≤280ms, capped stagger. Motion-off / reduced-motion = instant.
  Critical UI (editor, PIN) must never depend on an animation finishing
  to become visible.
- Arabic (Egyptian) + English strings for every new label; other
  languages fall back to English. RTL: arrows/keyboard direction flips,
  switch knobs flip, names use unicode-bidi plaintext.

## Android-specific prep
- Photo picker: use the system picker, crop square 256px, JPEG; do not
  request broad storage permission for this.
- Keep the player core/render path untouched (frozen) — profiles live in
  gate/settings/state only, like web/desktop.
- Verify on Shehab's Redmi A5 (arm64, install-over): gate RTL, manage,
  kids PIN exit, photo avatar, reorder persistence after restart.

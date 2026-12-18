# Changelog

All notable changes to SeB Player are documented here. Versions are
verified on a real phone before release; anything not yet verified is
labelled as such in the release notes.

## [3.15] — code185

### Fixed

- Portrait playback now crops landscape video to fill the screen,
  VLC-style, with true proportions; rotating returns to normal
  landscape. Root cause was the crop being calculated before the
  decoder reported the real video size and never re-applied.
- Software-decoder fallback: formats weak hardware cannot decode
  (for example HEVC Main10) rebuild on the FFmpeg decoder instead of
  failing.
- Update pop-up and delta patches verified end to end on device.

### Added

- Diagnostics summary with a collapsed detailed log (counts and
  states only — no titles, file names or paths).
- Per-ABI release builds: `arm64-v8a`, `armeabi-v7a`, `universal`.

### Notes

- Vault files remain hidden and PIN/fingerprint-locked, **not
  encrypted**.
- Subtitles remain Arabic + English only.

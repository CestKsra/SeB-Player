# Architecture

SeB Player is a single-module Kotlin Android app built with Jetpack
Compose and Media3.

## Layers

| Area | Responsibility |
|---|---|
| UI (Compose) | Home, Films, Music, Books, Photos, Downloads, Vault, Games, Files, Settings |
| Library | MediaStore scans, persisted index, grouping into movies/series/videos, posters and metadata |
| Playback service | Media3 session, background playback, notification controls, decoder selection |
| Player UI | Gestures, subtitles, portrait crop, picture-in-picture, bookmarks, chapters |
| Downloads | Link downloads (yt-dlp engine), user-supplied torrents, progress notifications |
| Vault | App-private hidden storage behind PIN/fingerprint. **Not encrypted** — see [Privacy](PRIVACY.md) |
| Updates | Manifest check, SHA-256/size verification, small delta patches |

## Playback pipeline

1. Hardware decoding first — it is faster and uses less battery.
2. If the hardware decoder fails (for example HEVC Main10 on a weak
   Unisoc chip), playback rebuilds on the FFmpeg software decoder
   instead of showing a black screen.
3. The render path is deliberately conservative and regression-guarded;
   visible picture on a real phone is the acceptance test, not a
   decoder log line.

## Portrait crop

When a landscape video is opened in portrait, SeB Player fills the
portrait screen with true proportions, cropping the sides — the same
behaviour as VLC. Rotating the phone returns to normal landscape.
The crop is computed from the decoder's real video size as soon as it
is known, and re-applied when the size, tracks or first frame arrive.

## Updates

The app checks a small JSON manifest, verifies the downloaded patch or
APK by size and SHA-256, and only then offers to install. Delta
patches mean most updates download a few megabytes instead of the
full APK. Updates always install over the previous version.

## Design principles

- **Offline-first:** the library works with no account and no server.
- **Weak-phone first:** performance is tested on low-RAM hardware.
- **Honest UI:** counts, empty states and feature limits say what is
  actually true (for example, the Vault is not called "encrypted").
- **Legal sources only:** user-supplied media and legally available
  previews, streams and feeds.

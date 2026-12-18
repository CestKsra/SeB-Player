<div align="center">

<img src="docs/assets/banner.svg" alt="SeB Player — Your library. One calm player." width="100%">

<br>

[![License: GPL-3.0-only](https://img.shields.io/badge/License-GPL--3.0--only-D9A441?style=for-the-badge&labelColor=141311)](LICENSE)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white&labelColor=141311)](#download)
[![Kotlin](https://img.shields.io/badge/Kotlin-Android-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white&labelColor=141311)](docs/ARCHITECTURE.md)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack-Compose-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white&labelColor=141311)](docs/ARCHITECTURE.md)
[![Build APK](https://img.shields.io/github/actions/workflow/status/CestKsra/SeB-Player/build.yml?branch=main&style=for-the-badge&label=Build&labelColor=141311)](https://github.com/CestKsra/SeB-Player/actions/workflows/build.yml)
[![Latest release](https://img.shields.io/github/v/release/CestKsra/SeB-Player?style=for-the-badge&label=Release&labelColor=141311&color=D9A441)](https://github.com/CestKsra/SeB-Player/releases/latest)

### A calm, offline-first home for your films, music, books and photos.

**No account. No SeB backend for your library. Built to stay smooth even on weak phones.**

[Download](#download) · [Features](#features) · [Screenshots](#screenshots) · [Build from source](#build-from-source) · [Privacy](docs/PRIVACY.md) · [FAQ](docs/FAQ.md)

</div>

---

## Why SeB Player?

Most media apps split your library across five different apps — and then
ask for an account. SeB Player keeps everything you already own on your
phone in one dark, quiet place: films and series, songs and podcasts,
books and documents, photos, downloads and a private Vault.

It is designed first for real, modest hardware: fast library scans,
hardware decoding when available, and a software-decoder fallback when
a weak chip cannot handle a format such as HEVC Main10.

> **Current version:** 3.15 (code185) · Android 8.0+ (API 26) ·
> English UI · Arabic + English subtitles

## Download

Get the APK for your phone from the
[**Releases**](https://github.com/CestKsra/SeB-Player/releases) page:

| Build | Who it is for | Size |
|---|---|---:|
| `arm64-v8a` | Most modern 64-bit phones — **start here** | ~80 MB |
| `armeabi-v7a` | Older 32-bit phones | ~68 MB |
| `universal` | Both ABIs in one file, if you are not sure | ~129 MB |

1. Download the APK that matches your phone.
2. Verify its SHA-256 checksum against the release notes.
3. Install it. Android will warn about installing outside the Play
   Store — only install builds from this repository's releases.

Updates install over the previous version; you never need to uninstall
first. SeB Player can also check for updates in-app and download a
small delta patch instead of the whole APK.

## Screenshots

<div align="center">
<img src="docs/screenshots/preview-home.svg" alt="SeB Player home preview" width="23%">
<img src="docs/screenshots/preview-films.svg" alt="SeB Player films preview" width="23%">
<img src="docs/screenshots/preview-music.svg" alt="SeB Player music preview" width="23%">
<img src="docs/screenshots/preview-books.svg" alt="SeB Player books preview" width="23%">
</div>

<p align="center"><sub>Interface previews with sample content. Final on-device screenshots are added before each public release.</sub></p>

## Features

### 🎬 Films & video

- Device library grouped into movies, series and videos, with posters,
  ratings, continue watching, watchlist and watched badges.
- Media3/ExoPlayer playback with a **software-decoder fallback** for
  formats weak hardware cannot decode (for example HEVC Main10).
- **Portrait crop, VLC-style:** a landscape film opened in portrait
  fills the screen with true proportions; rotate the phone and it
  returns to normal landscape.
- Gestures for brightness, volume and seek, double-tap ±10s,
  long-press speed, picture-in-picture, background playback with
  notification controls, resume, sleep timer, Skip Intro, audio boost,
  equalizer, bookmarks and chapters.

### 💬 Subtitles

- Arabic and English, with live switching, delay sync and styling.

### 🎵 Music

- Device songs, playlists, podcasts and audiobooks with real artwork.
- Legal 30-second previews and synced lyrics where available.

### 📚 Books

- PDF and document reader with continue reading, shelf folders,
  bookmarks, reviews and ratings.

### 🖼️ Photos

- Albums and a built-in editor, with the accent colour following your
  chosen theme.

### ⬇️ Downloads

- Link downloads and user-supplied magnet/.torrent downloads with
  progress notifications. Completed downloads join your library
  automatically.

### 🔐 Vault

- A private area locked with PIN and fingerprint for files you move
  into it.
- **Honest note:** Vault files are hidden in app-private storage; they
  are **not encrypted**. Treat the Vault as privacy from casual
  browsing, not as cryptographic protection.

### ✨ And more

- Small built-in games, a file browser, profiles, themes, tutorials,
  diagnostics, and an in-app update check with small delta patches.

SeB Player only plays and downloads media you supply or that is legally
available (official previews, free radio streams, public podcast and
audiobook feeds). It does not integrate with pirate sites.

## Privacy

No account and no analytics. Your files, history and settings stay on
your device. Online features (posters, subtitles, previews, podcast
feeds, update check) only fetch the public data needed for that
feature. Read the full [privacy notes](docs/PRIVACY.md).

## Build from source

Requirements: **JDK 17**, **Android SDK 35**, **Gradle 8.9**.

Binary assets (entry clips, fonts, covers, the vendored ZXing jar) are
stored base64-encoded as `*.b64` files. Decode them first:

```sh
find . -name '*.b64' | while read f; do
  base64 -d "$f" > "${f%.b64}" && rm "$f"
done
gradle assembleRelease
```

Release builds produce per-ABI APKs: `armeabi-v7a` and `arm64-v8a`.

Signing: put your keystore path in `local.properties`
(`seb.keystore=/path/to/your.keystore`, plus optional
`seb.keystore.password`, `seb.key.alias`, `seb.key.password`), or set
the `SEB_KEYSTORE` environment variable. **Never commit a keystore.**

More detail: [docs/BUILDING.md](docs/BUILDING.md) ·
[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)

## Documentation

| Document | What it covers |
|---|---|
| [Building](docs/BUILDING.md) | Toolchain, asset decoding, signing, release builds |
| [Architecture](docs/ARCHITECTURE.md) | Modules, playback pipeline, decoder fallback, updates |
| [Privacy](docs/PRIVACY.md) | What stays on-device, what goes online, Vault honesty |
| [FAQ](docs/FAQ.md) | Which APK, portrait crop, subtitles, Vault, updates |
| [Roadmap](docs/ROADMAP.md) | What is being verified and what comes next |
| [Changelog](CHANGELOG.md) | Release history |
| [Contributing](CONTRIBUTING.md) | How to report bugs and propose changes |
| [Security](SECURITY.md) | How to report a vulnerability responsibly |

## Contributing

Bug reports and focused pull requests are welcome. Please read
[CONTRIBUTING.md](CONTRIBUTING.md) first — especially the rule that a
fix is only "fixed" once it is verified on a real phone, not just in
code or logs.

## License

**GPL-3.0-only** — see [`LICENSE`](LICENSE) and
[`NOTICE.md`](NOTICE.md) for third-party components. No binary
distribution without the corresponding source for that build.

<div align="center">
<sub>SeB Player — your library, one calm player. 🖤💛</sub>
</div>

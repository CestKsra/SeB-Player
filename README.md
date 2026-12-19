<div align="center">

<img src="docs/assets/banner.svg" alt="SeB Player — Your library. One calm player." width="100%">

<br>

[![License: GPL-3.0-only](https://img.shields.io/badge/License-GPL--3.0--only-D9A441?style=for-the-badge&labelColor=141311)](LICENSE)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white&labelColor=141311)](#android)
[![Windows](https://img.shields.io/badge/Windows-x64-0078D4?style=for-the-badge&logo=windows&logoColor=white&labelColor=141311)](#windows--linux--web)
[![Linux](https://img.shields.io/badge/Linux-x64-FCC624?style=for-the-badge&logo=linux&logoColor=black&labelColor=141311)](#windows--linux--web)
[![Web](https://img.shields.io/badge/Web-PWA-D9A441?style=for-the-badge&logo=googlechrome&logoColor=white&labelColor=141311)](#windows--linux--web)
[![Desktop and Web CI](https://img.shields.io/badge/Desktop_%26_Web-CI-2EA44F?style=for-the-badge&logo=githubactions&logoColor=white&labelColor=141311)](https://github.com/CestKsra/SeB-Player/actions/workflows/desktop-windows.yml)
[![Downloads](https://img.shields.io/badge/Downloads-v0.9.30-D9A441?style=for-the-badge&logo=github&logoColor=white&labelColor=141311)](https://github.com/CestKsra/SeB-Player/releases/tag/v0.9.30)

### A calm, offline-first home for your films, music, books and photos.

**No account. No SeB backend for your library. Built to stay smooth even on weak phones.**

[Download](#download) · [Features](#features) · [Screenshots](#screenshots) · [Build from source](#build-from-source) · [Privacy](docs/PRIVACY.md) · [FAQ](docs/FAQ.md)

</div>

---

## Why SeB Player?

Most media apps split your library across five different apps — and then
ask for an account. SeB Player keeps everything you already own on your
devices in one dark, quiet place: films and series, songs and podcasts,
books and documents, photos, downloads and a private Vault.

It is designed first for real, modest hardware: fast library scans,
hardware decoding when available, and a software-decoder fallback when
a weak chip cannot handle a format such as HEVC Main10.

> **Current versions:** Android 3.15 (code185) in this repository ·
> Desktop/Web 0.9.30 · English UI · Arabic + English subtitles
>
> This repository is currently a **private preview**. Download links
> require access to the repository until the public release.

## Download

### Windows / Linux / Web

Desktop and Web **0.9.30** are attached to the
[**v0.9.30 release**](https://github.com/CestKsra/SeB-Player/releases/tag/v0.9.30):

| Platform | Download | Size | How to run |
|---|---|---:|---|
| Windows x64 | [**SeB-0.9.30-win64.zip**](https://github.com/CestKsra/SeB-Player/releases/download/v0.9.30/SeB-0.9.30-win64.zip) | 155.3 MiB | Unzip, then run `SeB.exe`. mpv is bundled. |
| Linux x64 | [**SeB-0.9.30-linux-x64.zip**](https://github.com/CestKsra/SeB-Player/releases/download/v0.9.30/SeB-0.9.30-linux-x64.zip) | 103.9 MiB | Install `mpv` from your distribution, unzip, then run the `seb-desktop` binary. |
| Web | [**SeB-web-0.9.30.zip**](https://github.com/CestKsra/SeB-Player/releases/download/v0.9.30/SeB-web-0.9.30.zip) | 65 KiB | Unzip and serve the folder from any static host, then open `index.html`. |

SHA-256 checksums for the 0.9.30 assets:

```text
9b3b0e376c3ec473584d275f0c21411bad5dff849bcbb6249cdff69b4d18f5d7  SeB-0.9.30-win64.zip
678d93651adbf85052f925a30cf06f1c7bc5a420c94d0c04e0a38a4551d30759  SeB-0.9.30-linux-x64.zip
e8fb1b544b40a9ce9d1b784d3e88089539d8cd2574ec84dc79fda5e43a5ab6ea  SeB-web-0.9.30.zip
```

Known Web limits: HEVC files do not play in the browser, audio-track
switching is unavailable, and downloads need the desktop app. The Web
player says so on screen instead of hiding the controls.

### Android

Android **3.15 (code185)** is in its private trial. The APKs are
attached to the
[**android-v3.15-code185 release**](https://github.com/CestKsra/SeB-Player/releases/tag/android-v3.15-code185)
in this private repository, so the links below need repository access
until the public release. Updates after that arrive through the in-app
updater as small delta patches and install over the previous version.
You never need to uninstall first.

| Build | Download | Who it is for | Size |
|---|---|---|---:|
| `arm64-v8a` | [**SeBPlayer-v3.15-code185-arm64-v8a.apk**](https://github.com/CestKsra/SeB-Player/releases/download/android-v3.15-code185/SeBPlayer-v3.15-code185-arm64-v8a.apk) | Most modern 64-bit phones — **start here** | 80.1 MiB |
| `armeabi-v7a` | [**SeBPlayer-v3.15-code185-armeabi-v7a.apk**](https://github.com/CestKsra/SeB-Player/releases/download/android-v3.15-code185/SeBPlayer-v3.15-code185-armeabi-v7a.apk) | Older 32-bit phones | 68.5 MiB |
| `universal` | [**SeBPlayer-v3.15-code185-universal.apk**](https://github.com/CestKsra/SeB-Player/releases/download/android-v3.15-code185/SeBPlayer-v3.15-code185-universal.apk) | Both ABIs in one file, if you are not sure | 129.1 MiB |

SHA-256 checksums for the code185 APKs:

```text
3524d829627fe5eee63d18eb13937e89b812a11f7a42221730b985e9ca4120b4  SeBPlayer-v3.15-code185-arm64-v8a.apk
c81b79f112a84d28b388a9bf0bca1a690a912ed1766ac8401fa878a8cdb027fb  SeBPlayer-v3.15-code185-armeabi-v7a.apk
e13f43e350faa9017e625d94f9dfdfdf54382d7f6e62e6bc1615b07570cfcfdc  SeBPlayer-v3.15-code185-universal.apk
```

Only install Android builds supplied by the maintainer or, after the
public release, from this repository's releases. Verify the SHA-256
checksum above before installing.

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

### Android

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

### Desktop and Web

The shared Desktop/Web source lives in [`desktop/`](desktop/). CI
builds Windows, Linux and Web in
[`.github/workflows/desktop-windows.yml`](.github/workflows/desktop-windows.yml).
See [`desktop/README.md`](desktop/README.md) for local development.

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

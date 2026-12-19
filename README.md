<div align="center">

<img src="docs/assets/banner.svg" alt="SeB Player — Your library. One calm player." width="100%">

<br>

[![License: GPL-3.0-only](https://img.shields.io/badge/License-GPL--3.0--only-D9A441?style=for-the-badge&labelColor=141311)](LICENSE)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white&labelColor=141311)](#android)
[![Windows](https://img.shields.io/badge/Windows-x64-0078D4?style=for-the-badge&logo=windows&logoColor=white&labelColor=141311)](#windows--linux--web)
[![Linux](https://img.shields.io/badge/Linux-x64-FCC624?style=for-the-badge&logo=linux&logoColor=black&labelColor=141311)](#windows--linux--web)
[![Web](https://img.shields.io/badge/Web-PWA-D9A441?style=for-the-badge&logo=googlechrome&logoColor=white&labelColor=141311)](#windows--linux--web)
[![Desktop and Web CI](https://img.shields.io/badge/Desktop_%26_Web-CI-2EA44F?style=for-the-badge&logo=githubactions&logoColor=white&labelColor=141311)](https://github.com/CestKsra/SeB-Player/actions/workflows/desktop-windows.yml)
[![Downloads](https://img.shields.io/badge/Downloads-Cloudflare-D9A441?style=for-the-badge&logo=cloudflare&logoColor=white&labelColor=141311)](https://seb-downloads.ksracave.workers.dev/)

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

> **Current versions:** Android 3.22 (code192) · Desktop/Web 0.9.43 ·
> English UI · Arabic + English subtitles
>
> Web version (live): **https://seb-player-web.ksracave.workers.dev**
> (the `seb.ksra.me` custom domain is being migrated to this build)

## Download

All current downloads are served from **Cloudflare** — no Vercel:

| Build | Download (Cloudflare) | Who it is for | Size |
|---|---|---|---:|
| Android `arm64-v8a` 3.22 (code192) | [**SeBPlayer-v3.22-code192-arm64-v8a.apk**](https://seb-downloads.ksracave.workers.dev/SeBPlayer-v3.22-code192-arm64-v8a.apk) | Most modern 64-bit phones — **start here** | 80.4 MiB |
| Android `armeabi-v7a` 3.22 (code192) | [**SeBPlayer-v3.22-code192-armeabi-v7a.apk**](https://seb-downloads.ksracave.workers.dev/SeBPlayer-v3.22-code192-armeabi-v7a.apk) | Older 32-bit phones | 68.7 MiB |
| Android patch 190 → 192 | [**SeBPlayer-patch-190-192.vcdiff**](https://seb-downloads.ksracave.workers.dev/SeBPlayer-patch-190-192.vcdiff) | Small delta update used by the in-app updater | 13.0 MiB |
| Web 0.9.43 source | [**SeB-Web-0.9.43-src.zip**](https://seb-downloads.ksracave.workers.dev/SeB-Web-0.9.43-src.zip) | Web/PWA build (also live at the link above) | 2.6 MiB |
| Desktop 0.9.43 source | [**SeB-Desktop-0.9.43-src.zip**](https://seb-downloads.ksracave.workers.dev/SeB-Desktop-0.9.43-src.zip) | Windows + Linux (Electron) | 2.6 MiB |

Download index: <https://seb-downloads.ksracave.workers.dev/> ·
In-app update manifest: <https://seb-updates.ksracave.workers.dev/update.json>

Newer Android builds arrive through the in-app updater as small delta
patches and install over the previous version. You never need to
uninstall first. The previous Android release (3.15, code185) remains
on the [GitHub releases page](https://github.com/CestKsra/SeB-Player/releases/tag/android-v3.15-code185).

SHA-256 checksums:

```text
6eb1484be1bdc6364f449ce149ec982657d716fb6c0a9d137d9140ceda2322e2  SeBPlayer-v3.22-code192-arm64-v8a.apk
6b277ca323188a0649f90b7e40f1f1708f705fd257157c346a6631bd57736dec  SeBPlayer-v3.22-code192-armeabi-v7a.apk
0638ec91bf1df110fb13f5bad53075758768286033b6744846fe51eb06f0a4b5  SeBPlayer-patch-190-192.vcdiff
3aa9adade1cbc84d5349acaffaff178dd4b637d7256bfc89883a94a92650b4f5  SeB-Web-0.9.43-src.zip
abcae8250a40e44df1233d07b8b3eae89ba7f5eb96793253d0a45513f8f7f37e  SeB-Desktop-0.9.43-src.zip
```

### Windows / Linux / Web

Desktop and Web **0.9.42** source is in [`desktop/`](desktop/) and
[`web/`](web/); CI builds Windows, Linux and Web bundles. The Web
version runs live at
[**seb-player-web.ksracave.workers.dev**](https://seb-player-web.ksracave.workers.dev).

Known Web limits: HEVC files do not play in the browser, audio-track
switching is unavailable, and downloads need the desktop app. The Web
player says so on screen instead of hiding the controls.

Only install Android builds supplied by the maintainer or from this
repository / the Cloudflare links above. Verify the SHA-256 checksum
before installing.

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

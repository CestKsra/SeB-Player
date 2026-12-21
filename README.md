<div align="center">

<img src="docs/assets/banner.svg" alt="SeB Player — Your library. One calm player." width="100%">

# SeB.

### Your library. One calm player.

Films, music, books and photos you already own — in one dark, quiet,
offline-first home. No account, no SeB backend for your library, and
built to stay smooth even on weak phones.

[![License: GPL-3.0-only](https://img.shields.io/badge/License-GPL--3.0--only-D9A441?style=for-the-badge&labelColor=141311)](LICENSE)
[![Android](https://img.shields.io/badge/Android-3.26_(code196)-3DDC84?style=for-the-badge&logo=android&logoColor=white&labelColor=141311)](#download)
[![Desktop & Web](https://img.shields.io/badge/Desktop_%26_Web-0.9.50-D9A441?style=for-the-badge&labelColor=141311)](#download)
[![Downloads](https://img.shields.io/badge/Downloads-Cloudflare-D9A441?style=for-the-badge&logo=cloudflare&logoColor=white&labelColor=141311)](https://seb-downloads.ksracave.workers.dev/)

**[▶ Open the live Web version](https://seb-player-web.ksracave.workers.dev)** ·
[Download](#download) · [Features](#features) · [Build from source](#build-from-source) ·
[Privacy](docs/PRIVACY.md) · [FAQ](docs/FAQ.md)

</div>

---

## Download

All downloads are served from **Cloudflare**:

| Build | Download | For | Size |
|---|---|---|---:|
| Android `arm64-v8a` 3.26 (code196) | [**SeBPlayer-v3.26-code196-arm64-v8a.apk**](https://seb-downloads.ksracave.workers.dev/SeBPlayer-v3.26-code196-arm64-v8a.apk) | Most modern 64-bit phones — **start here** | 80.4 MiB |
| Android `armeabi-v7a` 3.26 (code196) | [**SeBPlayer-v3.26-code196-armeabi-v7a.apk**](https://seb-downloads.ksracave.workers.dev/SeBPlayer-v3.26-code196-armeabi-v7a.apk) | Older 32-bit phones | 68.7 MiB |
| Android patch 195 → 196 | [**SeBPlayer-patch-195-196.vcdiff**](https://seb-downloads.ksracave.workers.dev/SeBPlayer-patch-195-196.vcdiff) | Small delta update used by the in-app updater | 14.4 MiB |
| Web 0.9.50 source | [**SeB-Web-0.9.50-src.zip**](https://seb-downloads.ksracave.workers.dev/SeB-Web-0.9.50-src.zip) | Web/PWA — also [live in your browser](https://seb-player-web.ksracave.workers.dev) | 2.6 MiB |
| Desktop 0.9.50 source | [**SeB-Desktop-0.9.50-src.zip**](https://seb-downloads.ksracave.workers.dev/SeB-Desktop-0.9.50-src.zip) | Windows + Linux (Electron) | 2.6 MiB |

Download index: <https://seb-downloads.ksracave.workers.dev/> ·
In-app update manifest: <https://seb-updates.ksracave.workers.dev/update.json>

Android updates arrive through the in-app updater as small delta
patches and install over the previous version — you never need to
uninstall first.

SHA-256 checksums:

```text
d92ff391840a95cb8256436d6e178c2b78735d129693db2a6c73d144a86f3b65  SeBPlayer-v3.26-code196-arm64-v8a.apk
54dd07ecc333bdb847e2fc38ce377ac10a95d53533eddfeefd6d29bd9fc9dde6  SeBPlayer-v3.26-code196-armeabi-v7a.apk
3ec98f37c9b0dcf64eda6ae6aed5899cda57b250a7d324c5c8c1e2ee1e6e563a  SeBPlayer-patch-195-196.vcdiff
5411d5ada4f6bcb65149a9a71b7b9126736099accac86c117030a2eb018d5097  SeB-Web-0.9.50-src.zip
0d3b2f9a169aee96616140bf67662fd351db89c2f2ed7a4ec8a2ac1004a1c303  SeB-Desktop-0.9.50-src.zip
```

> The custom domain `seb.ksra.me` is still being migrated to the
> current build; until that finishes, use the live Web link and the
> Cloudflare downloads above.

## Features

- **🎬 Films & Player Pro** — device library grouped into movies,
  series and videos with posters and continue-watching; hardware
  decoding with a software-decoder fallback for formats weak chips
  cannot handle (for example HEVC Main10), VLC-style portrait crop,
  gestures, picture-in-picture, background playback, sleep timer,
  Skip Intro, audio boost, equalizer, bookmarks and chapters.
- **💬 Subtitles** — Arabic and English, with live switching, delay
  sync and styling.
- **🎵 Music** — device songs, playlists, podcasts and audiobooks
  with real artwork, legal 30-second previews and synced lyrics
  where available.
- **📚 Books & 🖼️ Photos** — PDF/document reader with shelf,
  bookmarks and reviews; photo library with an editor and an accent
  colour that follows your theme.
- **👥 Profiles** — separate libraries, themes and settings per
  person, on the same device.
- **🍿 Watch Party** — watch the same file together across phone,
  desktop and web: the server only syncs play/pause/seek, with live
  chat and one-line reactions. No screen sharing — same file on each
  device, host transfer, or host-stream from the host's copy.
- **🧭 Discovery** — browse films, music and books to find what to
  watch, hear and read next.
- **⬇️ Downloads** — link and user-supplied magnet/.torrent
  downloads with progress notifications; finished downloads join
  your library automatically.
- **🔐 Vault** — a private area locked with PIN and fingerprint.
  Honest note: Vault files are hidden in app-private storage; they
  are **not encrypted**.
- **✨ Dynamic glide motion** — every screen change is one calm,
  directional glide (transform/opacity only): no full-screen flips,
  no colour waves, no lag on modest hardware. Motion can be turned
  off, and reduced-motion preferences are respected.

SeB Player only plays and downloads media you supply or that is
legally available (official previews, free radio streams, public
podcast and audiobook feeds). It does not integrate with pirate
sites.

## Platforms

| Platform | Version | Notes |
|---|---|---|
| Android 8.0+ | 3.26 (code196) | `arm64-v8a` and `armeabi-v7a` APKs above |
| Windows / Linux | Desktop 0.9.50 | Electron app, source in [`desktop/`](desktop/) |
| Web (PWA) | Web 0.9.50 | Source in [`web/`](web/), [live here](https://seb-player-web.ksracave.workers.dev) |

Known Web limits: HEVC files do not play in the browser, audio-track
switching is unavailable, and downloads need the desktop app. The
Web player says so on screen instead of hiding the controls.

## Privacy

No account and no analytics. Your files, history and settings stay
on your device. Online features (posters, subtitles, previews,
podcast feeds, update check) only fetch the public data needed for
that feature. Read the full [privacy notes](docs/PRIVACY.md).

## Build from source

### Android

Requirements: **JDK 17**, **Android SDK 35**, **Gradle 8.9**.
Binary assets (entry clips, fonts, covers, the vendored ZXing jar)
are stored base64-encoded as `*.b64` files. Decode them first:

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

### Desktop and Web

Source lives in [`desktop/`](desktop/) and [`web/`](web/); CI builds
Windows, Linux and Web bundles. See
[`desktop/README.md`](desktop/README.md) for local development.

More detail: [Building](docs/BUILDING.md) ·
[Architecture](docs/ARCHITECTURE.md) · [FAQ](docs/FAQ.md) ·
[Roadmap](docs/ROADMAP.md) · [Changelog](CHANGELOG.md) ·
[Contributing](CONTRIBUTING.md) · [Security](SECURITY.md)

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

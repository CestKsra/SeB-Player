# SeB Player — license and third-party notices

SeB Player is licensed under the **GNU General Public License,
version 3 only** (GPL-3.0-only). The full text is in `LICENSE`.

## Source-availability decision

No binary distribution without corresponding source. Before any
public release (GitHub, Play, or direct APK distribution beyond
the owner's own device trial), the complete corresponding source
for that exact build — app source, build scripts, and this notice
— must be published at the same time and linked from the release,
or a GPL-3.0 §6 written offer must accompany the binary. The
release is blocked until the owner confirms the public source
location. Nothing is published by this notice alone.

## Third-party components

| Component | License |
|---|---|
| AndroidX / Jetpack Compose / Media3 (ExoPlayer) | Apache-2.0 |
| NextLib Media3 FFmpeg extension + FFmpeg | LGPL-2.1-or-later / GPL-3.0 depending on enabled codecs; treated as GPL-3.0 for distribution |
| youtubedl-android (library + FFmpeg) | GPL-3.0 |
| yt-dlp (bundled by youtubedl-android) | Unlicense |
| jlibtorrent / libtorrent | MIT / BSD-3-Clause |
| SMBJ | Apache-2.0 |
| Bouncy Castle | MIT-style Bouncy Castle licence |
| ZXing core (vendored jar) | Apache-2.0 |
| Google Play services Cast framework | Google APIs Terms of Service (proprietary) |
| Inter font | SIL Open Font License 1.1 |
| Kotlin / kotlinx | Apache-2.0 |

Apache-2.0 and other permissive licence texts are available from
their projects; the GPL-3.0 text in `LICENSE` governs SeB Player
as a combined work. Verify each component's exact licence file in
its distributed artifact before a public release — this table is
the release checklist, not a substitute for that check.

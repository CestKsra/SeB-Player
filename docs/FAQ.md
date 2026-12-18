# FAQ

## Which APK should I download?

`arm64-v8a` for almost every modern phone. `armeabi-v7a` only for
older 32-bit phones. `universal` if you genuinely do not know — it is
bigger because it contains both.

## Why does Android warn me when installing?

SeB Player is distributed through GitHub Releases, not the Play Store,
so Android asks you to allow installs from your browser/file manager.
Only install builds from this repository's releases, and verify the
SHA-256 checksum in the release notes.

## A landscape film fills my portrait screen and the sides are cut. Bug?

No — that is the intended VLC-style portrait crop, with true
proportions and no stretching. Rotate the phone for normal landscape
with the whole frame.

## A video shows a black screen or will not play. What happens?

SeB Player tries hardware decoding first, then automatically rebuilds
playback on a software decoder for formats weak hardware cannot
handle (for example HEVC Main10). If a file is damaged or truncated,
SeB Player reports the error instead of crashing.

## Which subtitle languages are supported?

Arabic and English, with live switching, delay sync and styling.
English is the default unless you choose Arabic, and then your choice
sticks.

## Is the Vault encrypted?

No. Vault files are hidden in app-private storage and locked with PIN
and fingerprint, but they are not encrypted. See
[Privacy](PRIVACY.md#the-vault-honestly).

## Does SeB Player need an account or internet?

No account, ever. Your library, playback, books and photos work
offline. Internet is only used by online features you open: posters,
subtitles, previews, podcast feeds, downloads and update checks.

## How do updates work?

The app checks for a new version and can download a small delta patch
instead of the full APK. The download is verified by size and SHA-256
before installing, and updates install over the previous version — no
uninstall, no data loss.

## Where do I report a bug?

Open an issue with your phone model, Android version, SeB Player
version, and the in-app diagnostics summary if you can. Diagnostics
contain counts and states only — no titles, file names or paths.

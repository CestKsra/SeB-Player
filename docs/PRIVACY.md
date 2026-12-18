# Privacy

SeB Player is built so your library stays yours.

## What stays on your device

- Your media files, library index, watch/read history, playlists,
  bookmarks, profiles, themes and settings.
- Vault files, in app-private storage behind your PIN/fingerprint.
- Diagnostics, until you choose to copy and share them yourself.

There is no SeB account and no analytics.

## What goes online, and why

Only the feature you use makes its request:

| Feature | What is fetched |
|---|---|
| Posters & metadata | Public movie/series information for titles in your library |
| Subtitles | Arabic/English subtitle files you request |
| Music previews & lyrics | Legal 30-second previews and synced lyrics |
| Podcasts & audiobooks | Public feeds you subscribe to |
| Downloads | The link or torrent you supply |
| Update check | A small version manifest; then the patch/APK you approve |
| Optional cloud backup | Only to a Google Drive folder **you** pick; nothing is uploaded without that choice |

## The Vault, honestly

Vault files are hidden in app-private storage and locked with PIN and
fingerprint. They are **not encrypted**. The Vault protects against
casual browsing on an unlocked phone; it does not protect against a
forensic extraction or a compromised device. Plan accordingly.

## Permissions

SeB Player asks for media access to build your library, notifications
for playback/download controls, and all-files access only where a
feature needs it. Denying a permission disables that feature; it does
not break the rest of the app.

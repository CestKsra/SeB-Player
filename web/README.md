# SeB Desktop and Web

Windows and Linux desktop builds plus the static Web build of SeB. Electron shell on desktop, mpv video engine, no native modules.

## What it is

- `main.js` — windows, IPC, library scan.
- `mpv.js` — mpv process + JSON IPC. mpv draws into the handle of a
  frameless window placed over the player's picture area.
- `index.html`, `app.js`, `platform.js`, `styles.css` — the shared UI (plain HTML/CSS/JS, Arabic-first RTL). The same renderer runs on Web without the Electron shell.

## Build

CI builds Windows, Linux and Web on pushes to `main` that touch
`desktop/**` (`.github/workflows/desktop-windows.yml`). Tagged
`v*` builds publish `SeB-<version>-win64.zip`,
`SeB-<version>-linux-x64.zip` and `SeB-web-<version>.zip` to the
GitHub release. Downloads are linked from the repository README.

Locally:

```
npm ci
bash fetch-mpv-win.sh   # bundles mpv.exe into resources/mpv
npm start                        # dev run (needs mpv on PATH or SEB_MPV set)
```

`SEB_LIBRARY` points the library scan at a folder; `SEB_MPV` overrides the
mpv binary; `SEB_MPV_VO` / `SEB_MPV_CTX` exist for headless Linux testing.

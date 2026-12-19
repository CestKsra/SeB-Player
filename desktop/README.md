# SeB for Windows

Desktop build of SeB. Electron shell, mpv video engine, no native modules.

## What it is

- `main.js` — windows, IPC, library scan.
- `mpv.js` — mpv process + JSON IPC. mpv draws into the handle of a
  frameless window placed over the player's picture area.
- `` — the UI (plain HTML/CSS/JS, Arabic-first RTL).

## Build

CI builds the Windows artifact on every push to `main`
(`.github/workflows/build.yml`) and uploads `SeB-<version>-win64.zip`.

Locally:

```
npm ci
bash fetch-mpv-win.sh   # bundles mpv.exe into resources/mpv
npm start                        # dev run (needs mpv on PATH or SEB_MPV set)
```

`SEB_LIBRARY` points the library scan at a folder; `SEB_MPV` overrides the
mpv binary; `SEB_MPV_VO` / `SEB_MPV_CTX` exist for headless Linux testing.

# SeB for Windows (desktop)

The PC version of SeB. Electron shell, mpv video engine, no native modules.
The Android app lives at the repository root; everything in `desktop/` is the
Windows build and nothing else.

## Layout

- `main.js` — windows, IPC, library scan, resume positions.
- `mpv.js` — the mpv process and its JSON IPC; mpv draws into the handle of a
  frameless window placed over the player's picture area.
- `preload.js`, `index.html`, `app.js`, `styles.css` — the UI (plain HTML/CSS/JS).

## Build

CI lives at `.github/workflows/desktop-windows.yml` and only runs when
something under `desktop/` changes. It publishes the artifact
`SeB-windows-x64-<version>`, which contains `SeB-<version>-win64.zip`.

Locally:

```
npm ci
bash fetch-mpv-win.sh   # bundles mpv.exe into resources/mpv
npm start               # dev run (needs mpv on PATH, or SEB_MPV set)
```

`SEB_LIBRARY` points the library scan at a folder, `SEB_MPV` overrides the mpv
binary, and `SEB_MPV_VO` / `SEB_MPV_CTX` exist for headless Linux testing.

## What is proven, and what is not

Everything here was built and run on Linux. The Windows zip is produced by CI
on every push, but nobody has launched `SeB.exe` on Windows yet. The parts that
are platform-specific and therefore still unproven there are marked
`UNTESTED ON WINDOWS` in the source: the named-pipe branch of the mpv IPC
endpoint in `mpv.js`, and the window-handle handover to mpv via `--wid`.

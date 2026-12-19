# SeB 0.9.37 — Everything: Discovery, Photos, right slide menu, Player Pro

## Audit answer (phone vs web/PC before this release)
Phone (code190) has 10 modes: Home, Films, Series, Discovery, Music, Downloads,
Books, Files, Photos, Library + Arcade, tutorials, cast, DLNA/SMB, Letterboxd.
Web/PC 0.9.35 had Home/Video/Music/Books/Documents/Downloads/Podcasts/Settings.
Missing on web/PC: Discovery (0 mentions), Photos (0), Series shelves, My List,
ratings, smart playlists, kids mode (only a translated label), voice search,
scene bookmarks, EQ, image adjustment. Animation existed (19 keyframes +
Watch Party 22) but no slide drawer / staggered shelves like the phone.

## Added (web + PC, shared seb-pro.js/css)
- Right slide menu in ALL modes: edge MENU tab, spring slide, scrim, Esc,
  swipe-to-close, M key; details, quick actions, stats, tools.
- Discovery: Films/Series (Cinemeta), Music (iTunes), Books (Gutenberg),
  genre chips, search + voice search, detail in right drawer, My List, ★ ratings.
  Browse-only, no downloads inside Discovery.
- Photos: gallery, viewer, looks/filters, adjust sliders, rotate, save edited.
- Smart playlists from the local library; My List; stats summary.
- Kids mode (hides Downloads/Settings), auto-sync progress toggle,
  update check, remote/arrow focus navigation.
- Player Pro (PotPlayer-beating): brightness/contrast/saturation/hue/sharpen,
  5 EQ presets + loudness normalize (WebAudio web / mpv af PC),
  scene bookmarks, mark-intro + Skip intro button, stats overlay,
  GIF-style clip strip capture. Existing: A-B loop, frame step, speed menu,
  subtitles, chapters, queue, PiP, screenshot, shortcuts, Watch Party.
- Modern slide animations: spring drawer, staggered cards/rows, shelf hover
  lift, screen rise, viewer zoom; reduced-motion respected.
- Logo stays LTR "SeB." in Arabic (0.9.36 fix kept).

## Verified
- node --check clean (app.js, seb-pro.js both shells).
- Electron run web+PC: SebPro 0.9.37, MENU tab, drawer opens with tools,
  rail now home/video/music/books/documents/downloads/podcasts/discovery/
  photos/settings, zero console errors, screenshots in screenshots/*-pro-*.png.
- Discovery APIs verified by curl (Cinemeta/Gutendex return data); the sandbox
  Electron TLS stack cannot fetch https (NSS error), so cards could not render
  in the proof run — real browser/Windows trial is the judge.
- Windows mpv playback still needs Shehab's real-device trial.

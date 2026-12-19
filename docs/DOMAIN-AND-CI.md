# SeB Web domain + CI — status 2026-12-19

## Live now
- https://seb-player-web.ksracave.workers.dev — Worker serving `web/` from
  this repo's `main`, decoding `.b64` binaries on the fly. Every push to
  `web/` is live automatically. Verified: `/version.txt`, `/`, `/app.js`,
  `/icon-512.png`, `/seb-layout.css` all 200.

## seb.ksra.me (still old version)
The connected Cloudflare account (shehab.a.awad@gmail.com) has **no
`ksra.me` zone**, so DNS cannot be changed from here. One of:
1. Connect the Cloudflare account that owns the `ksra.me` zone, then point
   `seb` CNAME → `seb-player-web.ksracave.workers.dev` (proxied), or attach
   the custom domain to the `seb-player-web` Worker in that account.
2. Or in that account's dashboard: Workers → seb-player-web equivalent /
   Pages project serving seb.ksra.me → redeploy from this repo `web/` with
   build command decoding `.b64` files.

## CI workflow
`.github/workflows/desktop-windows.yml` in the repo still copies only 4
files for the web bundle (broken: missing theme/watch-party/seb-* files).
The fixed workflow is in `docs/desktop-windows.yml` in this repo: full web
bundle + verify step + `.b64` decode + seb-layout + Windows/Linux.
It could not be pushed to `.github/workflows/` from here: GitHub App
returns `403 Resource not accessible by integration` (no workflows
permission). To apply: open the file on GitHub, copy its contents over
`.github/workflows/desktop-windows.yml` (Edit → paste → Commit), or grant
the Muse GitHub App workflows permission and ask Stella to push it.

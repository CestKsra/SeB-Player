# SeB Web domain + CI — status 2026-12-19

## seb.ksra.me is live on 0.9.45 ✅
Verified from the domain itself (2026-12-19 ~21:54 Cairo):
`seb.ksra.me/version.txt` → `0.9.45`, and `/`, `/app.js`, `/styles.css`,
`/theme-web.css`, `/seb-layout.css`, `/seb-pro.js`, `/watch-party.js`,
`/sw.js`, `/manifest.webmanifest`, `/icon-512.png`,
`/assets/hero-poster.jpg`, `/assets/intro.mp4`, `/assets/intro.m4a`,
`/assets/intro-portrait.mp4` all return 200.

Account split (why this was confusing): the Pages project serving
`seb.ksra.me` is in Shehab's Cloudflare account
(Shehabem60@gmail.com's Account), but the `ksra.me` **zone/DNS is in
Tank's account (TANK49)**. The site works because the DNS points at the
Pages project; zone-level settings (WAF, Bot Fight) can only be changed
from Tank's account, and Pages deploys only from Shehab's account.

Fallback mirror (same `web/` tree, auto-updates on push):
https://seb-player-web.ksracave.workers.dev

## WAF: media challenge on /assets/* (needs Tank's zone account)
Cloudflare challenges some IPs on media files: `assets/intro.mp4` has
returned 403 from unclean IPs while the same file on `*.pages.dev`
works. A normal browser passes; a visitor behind a flagged IP may not
see the intro film.

Fix, in the **TANK49 account** → zone `ksra.me` → Security → WAF →
Custom rules → Create rule, placed **first**:

- Name: `SeB assets skip`
- Expression:
  `(http.host eq "seb.ksra.me" and starts_with(http.request.uri.path, "/assets/"))`
- Action: **Skip** → check all remaining custom rules, rate limiting
  rules, Super Bot Fight Mode / Bot Fight Mode components offered, and
  managed rules, then Deploy.

Note: on a Free plan, plain Bot Fight Mode cannot always be skipped by
a custom rule; if the challenge persists after this rule, check
Security → Bots in the zone account and either turn Bot Fight Mode off
for the zone or upgrade that zone so Super Bot Fight Mode can be
skipped per-path. Verify afterwards from a flagged IP:
`seb.ksra.me/assets/intro.mp4` should return 200/206, not 403.

This cannot be done from Shehab's account or from Stella's connector:
the zone is not in either.

## CI workflow: web bundle copy list (fixed file ready, one paste to apply)
`.github/workflows/desktop-windows.yml` on `main` still builds the web
artifact from `desktop/` copying only 4 files
(`index.html app.js platform.js styles.css`), so CI web artifacts are
missing theme/watch-party/seb-* CSS+JS, manifest, icons, intro media
and fonts, and would 404 at runtime.

The fixed workflow is `docs/desktop-windows.yml` in this repo: same
windows/linux/release jobs, but the web job builds from `web/`, decodes
the `.b64` binaries, copies the complete bundle (40 files), and runs a
verify step that fails the build if `index.html`, the manifest or any
CSS references a file the copy list missed. Simulated locally against
the 0.9.45 tree: all 37 referenced files present, zip builds clean.

It still cannot be pushed to `.github/workflows/` from Stella: the
Muse GitHub App has no workflows permission and GitHub returns
`403 Resource not accessible by integration` (retried 2026-12-19).
To apply, either:
1. On GitHub, open `docs/desktop-windows.yml`, copy its contents over
   `.github/workflows/desktop-windows.yml` (Edit → paste → Commit), or
2. Grant the Muse GitHub App the workflows permission, then ask Stella
   to push it.

Until one of those happens, deploy the web build from the repo `web/`
tree (as was done for 0.9.45), not from the CI web artifact.

# SeB profile sync

One Worker, one KV namespace. The app sends a device key in `X-Seb-Sync-Key`;
the Worker stores under the SHA-256 of that key, so the key itself is never
written down. An unknown key and a wrong key both answer `404`, which keeps the
endpoint from being used to probe for keys.

## Protocol

- `GET /v1/profile` with the key header → `{ rev, updatedAt, profile }`, or `404`.
- `PUT /v1/profile` with `{ baseRev, profile }` → `{ rev, updatedAt }`.
  If `baseRev` does not match the stored `rev`, the Worker answers `409` with
  the current copy so the app can merge instead of overwriting.

## Deploy (needs the owner's Cloudflare account)

```
npx wrangler kv namespace create SEB_KV   # copy the id into wrangler.toml
npx wrangler deploy
```

Then in the app: Settings → Sync → paste the Worker URL and a device key of at
least 16 characters. The same key on another device pulls the same profile.

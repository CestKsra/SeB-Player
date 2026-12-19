'use strict'
// Offline shell for the web build. Bump VERSION whenever a shell file
// changes: the old cache is dropped on activate, so a stale shell can never
// outlive its own version.
const VERSION = 'seb-shell-v0.9.50-wp3'
const SHELL = [
  './',
  'index.html',
  'styles.css','theme-web.css','watch-party.css','watch-party.js','watch-party-ui.js','watch-party-glue.js','version.txt',
  'app.js','seb-pro.css','seb-pro.js','seb-transitions.css','seb-transitions.js','seb-modes.css','seb-modes.js','seb-layout.css','seb-layout.js',
  'platform.js',
  'manifest.webmanifest',
  'icon-192.png',
  'icon-512.png',
  'icon-maskable-512.png',
  'apple-touch-icon.png'
]

self.addEventListener('install', (e) => {
  e.waitUntil(caches.open(VERSION).then((c) => c.addAll(SHELL)).then(() => self.skipWaiting()))
})

self.addEventListener('activate', (e) => {
  e.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== VERSION).map((k) => caches.delete(k))))
      .then(() => self.clients.claim())
  )
})

self.addEventListener('fetch', (e) => {
  const req = e.request
  if (req.method !== 'GET') return
  const url = new URL(req.url)
  if (url.origin !== self.location.origin) return
  // Media is never cached: a film would fill the quota and the browser
  // already streams it. Everything else is shell: cache first, then network.
  if (req.destination === 'video' || req.destination === 'audio' || url.pathname.indexOf('/media/') === 0) return
  // Network first, cache as the fallback: a deployed update must reach the
  // user on the next load, and the cache is what keeps the app usable offline.
  e.respondWith(
    fetch(req).then((res) => {
      if (res && res.ok && res.type === 'basic') {
        const copy = res.clone()
        caches.open(VERSION).then((c) => c.put(req, copy)).catch(() => {})
      }
      return res
    }).catch(() => caches.match(req).then((hit) => hit || (req.mode==='navigate' ? caches.match('index.html') : Response.error())))
  )
})

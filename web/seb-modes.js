'use strict'
/* SeB modes 0.9.51 — update popup + mode identity colours:
   (1) the real update popup: the REMOTE version.txt (deployed web build,
       no-store) compared with the running build AND the seen-version in
       localStorage. Remote first, always: on desktop the same-origin
       version.txt is the bundled copy of this very build, so reading it
       first always answered "current" and no update was ever seen; the
       GitHub latest release is the Android line (android-v* tags) and
       carries no desktop asset, so it is not consulted at all. Same-origin
       version.txt survives only as a last-resort fallback on web, where
       the origin IS the deployment. Manual check never fakes "up to
       date": it reports exactly what the fetch said, or that it could
       not check.
   Per-mode entrance keyframes were removed in 0.9.45, finished in 0.9.46: they stacked a
   second animation (clip-path/filter/rotateY) on top of the screen
   transition and read as lag. The one screen motion is now the
   directional glide in seb-transitions.css; modes keep their accent
   colour + shape language in seb-modes.css. */
;(function () {
  var CURRENT = '0.9.51'
  // Remote truth: the deployed web build (CORS *) and the repo copy the
  // deployment is built from. seb.ksra.me is deliberately NOT consulted
  // until it serves the current build again: it is stuck on 0.9.45 (Pages
  // project in another account), and a stale source must never answer
  // for the update check. All sources are queried and the MAX version
  // wins, so one lagging mirror cannot mask a newer build either.
  var REMOTE_VERSION_URLS = [
    'https://seb-player-web.ksracave.workers.dev/version.txt',
    'https://raw.githubusercontent.com/CestKsra/SeB-Player/main/web/version.txt'
  ]
  // Desktop updates by downloading the newer source zip, never by reload
  // and never via the GitHub releases page (Android assets only there).
  var DESKTOP_DOWNLOAD_BASE = 'https://seb-downloads.ksracave.workers.dev/SeB-Desktop-'

  function ar () {
    return document.documentElement.lang === 'ar' || document.documentElement.dir === 'rtl'
  }
  function toast (m) { if (window.SebApp && window.SebApp.toast) window.SebApp.toast(m) }
  function seen () { try { return localStorage.getItem('seb-seen-version') } catch (_) { return null } }
  function markSeen (v) { try { localStorage.setItem('seb-seen-version', v) } catch (_) {} }
  // -1 / 0 / 1 semver-ish compare on dotted numbers; NaN-safe.
  function cmp (a, b) {
    var pa = String(a).replace(/^v/i, '').split('.')
    var pb = String(b).replace(/^v/i, '').split('.')
    for (var i = 0; i < Math.max(pa.length, pb.length); i++) {
      var x = parseInt(pa[i], 10) || 0
      var y = parseInt(pb[i], 10) || 0
      if (x !== y) return x < y ? -1 : 1
    }
    return 0
  }
  function clean (v) {
    v = String(v || '').trim().replace(/^v/i, '')
    return /^\d+\.\d+\.\d+$/.test(v) ? v : ''
  }
  function isDesktop () {
    if (window.SebApp && window.SebApp.state) return !window.SebApp.state.web
    // App state not up yet: only the Electron preload bridge exposes
    // openExternal; the web platform shim does not.
    return !!(window.seb && window.seb.openExternal)
  }

  /* ---------- update popup ---------- */
  window.sebUpdatePopup = function (version) {
    version = clean(version) || version
    if (document.getElementById('sebUpdatePop')) return
    var isAr = ar()
    var wrap = document.createElement('div')
    wrap.id = 'sebUpdatePop'
    wrap.setAttribute('role', 'dialog')
    wrap.setAttribute('aria-modal', 'true')
    wrap.setAttribute('aria-label', isAr ? 'في تحديث جديد' : 'A new update is ready')
    wrap.innerHTML =
      '<div class="card" dir="' + (isAr ? 'rtl' : 'ltr') + '">' +
      '<div class="logo" dir="ltr">SeB</div>' +
      '<h2>' + (isAr ? 'في تحديث جديد ✨' : 'A new update is ready ✨') + '</h2>' +
      '<p><span dir="ltr">SeB ' + version + '</span> ' +
      (isAr
        ? 'وصل. حدّث دلوقتي عشان تاخد آخر ستايلات وأنيميشن وإصلاحات.'
        : 'is here. Update now for the latest styles, animations and fixes.') +
      '</p><div class="row">' +
      '<button data-later>' + (isAr ? 'بعدين' : 'Later') + '</button>' +
      '<button class="primary" data-now>' + (isAr ? 'حدّث دلوقتي' : 'Update now') + '</button>' +
      '</div></div>'
    document.body.appendChild(wrap)
    var later = wrap.querySelector('[data-later]')
    var now = wrap.querySelector('[data-now]')
    later.onclick = function () { markSeen(version); wrap.remove() }
    now.onclick = function () {
      markSeen(version)
      if (isDesktop()) {
        // Desktop updates by downloading the newer build's zip, never by
        // reload. Already running it (arrival announcement): just close.
        var v = clean(version)
        if (v && cmp(v, CURRENT) > 0) {
          var url = DESKTOP_DOWNLOAD_BASE + v + '-src.zip'
          if (window.seb && window.seb.openExternal) window.seb.openExternal(url)
          else window.open(url, '_blank')
        }
        wrap.remove()
      } else {
        location.reload()
      }
    }
    wrap.addEventListener('click', function (e) { if (e.target === wrap) wrap.remove() })
    wrap.addEventListener('keydown', function (e) { if (e.key === 'Escape') wrap.remove() })
    setTimeout(function () { try { now.focus() } catch (_) {} }, 60)
  }

  async function fetchVersion (url) {
    var ctrl = typeof AbortController !== 'undefined' ? new AbortController() : null
    var timer = ctrl ? setTimeout(function () { ctrl.abort() }, 6000) : null
    try {
      var opts = { cache: 'no-store' }
      if (ctrl) opts.signal = ctrl.signal
      var r = await fetch(url, opts)
      if (r.ok) return clean(await r.text())
    } catch (_) {} finally {
      if (timer) clearTimeout(timer)
    }
    return ''
  }

  async function fetchLatest () {
    // Remote truth first, on web AND desktop alike. Same-origin
    // version.txt on desktop is this build's own bundled copy — reading
    // it can only ever say "current", which is exactly the bug this
    // ordering fixes. A source that errors, times out or answers junk
    // (e.g. an HTML error page) falls through to the next one.
    var answers = await Promise.all(REMOTE_VERSION_URLS.map(async function (url) {
      return { version: await fetchVersion(url), source: url }
    }))
    var best = null
    for (var i = 0; i < answers.length; i++) {
      if (answers[i].version && (!best || cmp(answers[i].version, best.version) > 0)) best = answers[i]
    }
    if (best) return best
    // Web only, last resort: the origin is the deployment, so its
    // version.txt is still a real answer when every remote host is down.
    if (!isDesktop()) {
      var own = await fetchVersion('version.txt')
      if (own) return { version: own, source: 'origin' }
    }
    return null
  }

  /* Manual + automatic check. Returns a status object; never invents one.
     status: 'update' | 'current' | 'ahead' | 'error' */
  window.sebCheckUpdate = async function (manual) {
    var got = await fetchLatest()
    if (!got) {
      if (manual) toast(ar() ? 'معرفتش أتحقق من التحديثات دلوقتي — مفيش رد من السيرفر' : 'Could not check for updates — no answer from the server')
      return { status: 'error', current: CURRENT }
    }
    var rel = cmp(got.version, CURRENT)
    if (rel > 0) {
      if (manual || seen() !== got.version) window.sebUpdatePopup(got.version)
      return { status: 'update', current: CURRENT, latest: got.version, source: got.source }
    }
    if (rel === 0) {
      // Running the newest build. If the user last saw an older one, this
      // load IS the update arriving: announce it once, then remember.
      var s = seen()
      if (!manual && s && cmp(s, got.version) < 0) {
        setTimeout(function () { window.sebUpdatePopup(got.version) }, 900)
      } else if (!s) markSeen(got.version)
      if (manual) toast(ar() ? 'إنت على آخر نسخة · SeB ' + CURRENT : 'You are up to date · SeB ' + CURRENT)
      return { status: 'current', current: CURRENT, latest: got.version, source: got.source }
    }
    // Server/release is older than this build (dev or pre-release install).
    if (manual) toast(ar()
      ? 'نسختك SeB ' + CURRENT + ' أحدث من اللي على السيرفر (' + got.version + ')'
      : 'Your SeB ' + CURRENT + ' is newer than the server build (' + got.version + ')')
    return { status: 'ahead', current: CURRENT, latest: got.version, source: got.source }
  }

  window.SebModes = { version: CURRENT, checkUpdate: window.sebCheckUpdate, popup: window.sebUpdatePopup }
  // Automatic check shortly after load, silent unless a popup is due.
  setTimeout(function () { window.sebCheckUpdate(false) }, 1400)
})()

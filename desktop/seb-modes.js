'use strict'
/* SeB modes 0.9.43 — restored after the 0.9.38 transitions pass dropped it:
   (1) the real update popup: fetched version.txt (same origin, no-store)
       compared with the running build AND the seen-version in
       localStorage; desktop/file origins fall back to the GitHub latest
       release tag. Manual check never fakes "up to date": it reports
       exactly what the fetch said, or that it could not check.
   (2) per-mode entrance identity: body.mode-enter on every data-sec
       change, each mode with its own keyframes in seb-modes.css.
   Motion off / prefers-reduced-motion: no entrance animation (CSS). */
;(function () {
  var CURRENT = '0.9.43'
  var RELEASES_API = 'https://api.github.com/repos/CestKsra/SeB-Player/releases/latest'
  var RELEASES_PAGE = 'https://github.com/CestKsra/SeB-Player/releases'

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
      var desktop = window.SebApp && window.SebApp.state && !window.SebApp.state.web
      if (desktop && cmp(version, CURRENT) > 0) {
        // Desktop updates by installing a newer release, never by reload.
        if (window.seb && window.seb.openExternal) window.seb.openExternal(RELEASES_PAGE)
        else window.open(RELEASES_PAGE, '_blank')
        wrap.remove()
      } else {
        location.reload()
      }
    }
    wrap.addEventListener('click', function (e) { if (e.target === wrap) wrap.remove() })
    wrap.addEventListener('keydown', function (e) { if (e.key === 'Escape') wrap.remove() })
    setTimeout(function () { try { now.focus() } catch (_) {} }, 60)
  }

  async function fetchLatest () {
    // Same origin first: the deployed version.txt is the truth for web.
    try {
      var r = await fetch('version.txt', { cache: 'no-store' })
      if (r.ok) {
        var v = clean(await r.text())
        if (v) return { version: v, source: 'origin' }
      }
    } catch (_) {}
    // Desktop (file://) or a host without version.txt: GitHub releases.
    try {
      var g = await fetch(RELEASES_API, { cache: 'no-store', headers: { accept: 'application/vnd.github+json' } })
      if (g.ok) {
        var j = await g.json()
        var tag = clean(j && j.tag_name)
        if (tag) return { version: tag, source: 'releases' }
      }
    } catch (_) {}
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

  /* ---------- per-mode entrance ---------- */
  var last = document.body.dataset.sec || ''
  var enterTimer = null
  function enter () {
    document.body.classList.remove('mode-enter')
    void document.body.offsetWidth
    document.body.classList.add('mode-enter')
    clearTimeout(enterTimer)
    enterTimer = setTimeout(function () { document.body.classList.remove('mode-enter') }, 520)
  }
  new MutationObserver(function () {
    var s = document.body.dataset.sec || ''
    if (s !== last) { last = s; enter() }
  }).observe(document.body, { attributes: true, attributeFilter: ['data-sec'] })

  window.SebModes = { version: CURRENT, checkUpdate: window.sebCheckUpdate, popup: window.sebUpdatePopup }
  // Automatic check shortly after load, silent unless a popup is due.
  setTimeout(function () { window.sebCheckUpdate(false) }, 1400)
})()

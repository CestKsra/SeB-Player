/* SeB layout system — shared web + desktop, loaded last.
   Enhances what every mode already renders, changes no feature:
   keyboard access for click-only cards/rows, a right drawer that is not
   focusable while closed and returns focus when it closes, ambient hero /
   intro film that respects reduced-motion, data-saver, slow links and a
   low battery, lazy images, loading/empty semantics, "/" to search, and
   the LTR "SeB." logo dot on desktop surfaces that lacked it. */
(function () {
  'use strict'
  var $ = function (id) { return document.getElementById(id) }
  var reduced = window.matchMedia('(prefers-reduced-motion: reduce)')

  /* ---------- ambient film guard: poster is the fallback, never a
     second always-on decoder competing with playback or the battery --- */
  var lowBattery = false
  if (navigator.getBattery) {
    navigator.getBattery().then(function (b) {
      var upd = function () { lowBattery = !b.charging && b.level <= 0.2; guardAmbient() }
      b.addEventListener('levelchange', upd); b.addEventListener('chargingchange', upd); upd()
    }).catch(function () {})
  }
  function ambientAllowed () {
    if (reduced.matches) return false
    if (document.body.classList.contains('no-motion')) return false
    if (document.body.dataset.motion === 'off') return false
    var c = navigator.connection
    if (c && (c.saveData || /^(slow-)?2g$/.test(c.effectiveType || ''))) return false
    if (lowBattery) return false
    return true
  }
  function guardAmbient () {
    if (ambientAllowed()) return
    ;['heroVid', 'introVid'].forEach(function (id) {
      var v = $(id); if (v && !v.paused) { try { v.pause() } catch (_) {} }
    })
    var mus = $('introMusic')
    if (mus && !mus.paused && reduced.matches) { try { mus.pause() } catch (_) {} }
  }
  document.addEventListener('play', function (e) {
    if ((e.target.id === 'heroVid' || e.target.id === 'introVid') && !ambientAllowed()) {
      try { e.target.pause() } catch (_) {}
    }
  }, true)
  if (reduced.addEventListener) reduced.addEventListener('change', guardAmbient)
  document.addEventListener('visibilitychange', guardAmbient)

  /* ---------- logo: "SeB." LTR on desktop brand + gate (web theme and
     the PC rail already draw the dot in CSS; never double it) ---------- */
  function logoDots () {
    if (document.body.classList.contains('web')) return
    ;['brand'].forEach(function (id) {
      var el = $(id)
      if (el && !el.querySelector('.seb-dot') && /SeB\s*$/.test(el.textContent)) {
        var s = document.createElement('span'); s.className = 'seb-dot'; s.textContent = '.'
        el.appendChild(s)
      }
    })
    var gate = document.querySelector('.gate-logo')
    if (gate && !gate.querySelector('.seb-dot') && /SeB\s*$/.test(gate.textContent)) {
      var g = document.createElement('span'); g.className = 'seb-dot'; g.textContent = '.'
      gate.appendChild(g)
    }
  }

  /* ---------- click-only cards/rows become keyboard citizens ---------- */
  var CLICKABLE = '.row-item,.pro-card,.pro-item,.pro-photos figure'
  function labelOf (el) {
    var t = el.querySelector('.t,.np-title')
    var name = t ? t.textContent.trim() : (el.getAttribute('aria-label') || el.textContent.trim())
    return name.replace(/\s+/g, ' ').slice(0, 120)
  }
  function decorate (root) {
    ;(root || document).querySelectorAll(CLICKABLE).forEach(function (el) {
      if (el.dataset.sebKb) return
      el.dataset.sebKb = '1'
      if (!el.hasAttribute('tabindex')) el.tabIndex = 0
      if (!el.hasAttribute('role')) el.setAttribute('role', 'button')
      if (!el.hasAttribute('aria-label')) {
        var name = labelOf(el); if (name) el.setAttribute('aria-label', name)
      }
    })
    ;(root || document).querySelectorAll('img:not([loading])').forEach(function (img) {
      img.loading = 'lazy'; img.decoding = 'async'
      if (!img.hasAttribute('alt')) img.alt = ''
    })
    ;(root || document).querySelectorAll('.empty,.menu-empty').forEach(function (el) {
      if (!el.hasAttribute('role')) el.setAttribute('role', 'status')
    })
    /* A plain "Loading…" line becomes a shimmering skeleton region. */
    ;(root || document).querySelectorAll('.pro-note,#feedStatus').forEach(function (el) {
      var loading = /loading|بنحمّل|جاري التحميل/i.test(el.textContent || '')
      el.classList.toggle('seb-loading', loading)
      if (loading) el.setAttribute('aria-busy', 'true'); else el.removeAttribute('aria-busy')
    })
  }
  var queued = false
  function scheduleDecorate () {
    if (queued) return; queued = true
    requestAnimationFrame(function () { queued = false; decorate(); logoDots(); syncDrawer() })
  }
  new MutationObserver(scheduleDecorate)
    .observe(document.body, { childList: true, subtree: true })

  document.addEventListener('keydown', function (e) {
    var el = e.target
    var card = el && el.closest ? el.closest(CLICKABLE) : null
    if (card && (e.key === 'Enter' || e.key === ' ')) {
      if (e.target.closest('button,input,select,textarea,a')) return
      e.preventDefault(); card.click(); return
    }
    if (card && /^Arrow|Home|End/.test(e.key)) {
      var host = card.parentElement; if (!host) return
      var items = Array.prototype.filter.call(
        host.querySelectorAll(':scope > ' + CLICKABLE.split(',').join(',:scope > ')),
        function (n) { return n.offsetParent !== null })
      var i = items.indexOf(card); if (i < 0) return
      var rtl = document.documentElement.dir === 'rtl'
      var cols = 1
      if (items.length > 1 && items[1].offsetTop === items[0].offsetTop) {
        cols = items.filter(function (n) { return n.offsetTop === items[0].offsetTop }).length
      }
      var next = i
      if (e.key === 'ArrowDown') next = i + cols
      else if (e.key === 'ArrowUp') next = i - cols
      else if (e.key === 'ArrowRight') next = i + (rtl ? -1 : 1)
      else if (e.key === 'ArrowLeft') next = i + (rtl ? 1 : -1)
      else if (e.key === 'Home') next = 0
      else if (e.key === 'End') next = items.length - 1
      if (items[next]) { e.preventDefault(); items[next].focus() }
      return
    }
    /* "/" jumps to the visible search, like every modern library. */
    if (e.key === '/' && !e.ctrlKey && !e.metaKey && !e.altKey) {
      var tag = (e.target && e.target.tagName) || ''
      if (/input|textarea|select/i.test(tag) || e.target.isContentEditable) return
      if (document.body.dataset.sec === 'player') return
      var box = document.querySelector(
        '#proDiscover:not([hidden]) .pro-search,#library:not([hidden]) #search')
      if (box) { e.preventDefault(); box.focus(); box.select && box.select() }
    }
  })

  /* ---------- right drawer: aria state, focus in, focus back ---------- */
  var lastFocus = null, drawerWasOpen = false
  function syncDrawer () {
    var drawer = $('proDrawer'), tab = $('proTab')
    if (!drawer || !tab) return
    var open = drawer.classList.contains('on')
    tab.setAttribute('aria-expanded', String(open))
    tab.setAttribute('aria-controls', 'proDrawer')
    drawer.setAttribute('aria-hidden', String(!open))
    if ('inert' in drawer) drawer.inert = !open
    if (open && !drawerWasOpen) {
      lastFocus = document.activeElement
      var close = $('proClose'); if (close) close.focus()
    } else if (!open && drawerWasOpen) {
      if (lastFocus && document.contains(lastFocus)) lastFocus.focus()
      else tab.focus()
    }
    drawerWasOpen = open
  }
  /* Tab stays inside the open drawer. */
  document.addEventListener('keydown', function (e) {
    if (e.key !== 'Tab') return
    var drawer = $('proDrawer')
    if (!drawer || !drawer.classList.contains('on')) return
    var f = Array.prototype.filter.call(
      drawer.querySelectorAll('button,input,select,textarea,a[href],[tabindex="0"]'),
      function (n) { return !n.disabled && n.offsetParent !== null })
    if (!f.length) return
    var first = f[0], last = f[f.length - 1]
    if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus() }
    else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus() }
  }, true)

  /* ---------- polite mode announcements for screen readers ---------- */
  var live = document.createElement('div')
  live.className = 'seb-sr'; live.setAttribute('aria-live', 'polite'); live.setAttribute('data-audit', 'skip')
  document.body.appendChild(live)
  new MutationObserver(function () {
    var sec = document.body.dataset.sec; if (!sec) return
    var ar = document.documentElement.lang.indexOf('ar') === 0
    var names = ar
      ? { home: 'الرئيسية', video: 'فيديو', music: 'موسيقى', books: 'كتب',
          documents: 'مستندات', downloads: 'التنزيلات', podcasts: 'بودكاست',
          discovery: 'اكتشاف', photos: 'صور', settings: 'الإعدادات', player: 'المشغل' }
      : { home: 'Home', video: 'Video', music: 'Music', books: 'Books',
          documents: 'Documents', downloads: 'Downloads', podcasts: 'Podcasts',
          discovery: 'Discovery', photos: 'Photos', settings: 'Settings', player: 'Player' }
    live.textContent = names[sec] || sec
    guardAmbient()
  }).observe(document.body, { attributes: true, attributeFilter: ['data-sec'] })

  decorate(); logoDots(); syncDrawer(); guardAmbient()
  window.SebLayout = { version: '0.9.45-layout', decorate: decorate, ambientAllowed: ambientAllowed }
})()

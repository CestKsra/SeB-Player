'use strict'
/* SeB motion 0.9.48 — "dynamic glide", shared by web + desktop.
   0.9.46 ghost-overlap fix: the language/profile dip floors at
   opacity .88 (was .25 — the old text ghosted through the new),
   slides 6px instead of 12px, and stagger() refuses to animate
   children while any screen transition is running.
   The heavy 0.9.42 effects are gone: no full-screen 3D flip (the shell
   never goes edge-on), no colour-wave overlay sweeping the screen, no
   frozen ghost clone of the leaving screen. What replaced them:
   - mode/screen change: ONE directional shared-axis glide in
     seb-transitions.css (.seb-glide-in, 220ms, RTL-aware sign from
     show()); the leaving screen hides instantly, so rapid switching
     always lands on the latest screen with no ghost left behind.
   - language / profile change: shallow dip to opacity .88 + 6px
     directional slide of the visible screen, text/RTL swap at the
     midpoint. Never a deep fade: at .25 the outgoing language
     showed through the incoming one as a ghost.
   - accent colour: variables swap instantly and only accent-coloured
     elements transition their colour (240ms, CSS); a small ring
     expands from the tapped swatch. No overlay crosses the screen.
   - theme: the old background colour is held as ONE solid, static
     layer that only fades its opacity (180ms) while the new theme
     swaps underneath — a single composited layer, no repaint of the
     UI per frame, unlike transitioning colours on every element.
   Everything animates transform/opacity only (plus colour on small
   accent elements). will-change is set only while an animation runs
   and removed right after. Motion off (profile) or
   prefers-reduced-motion: every swap runs instantly. */
;(function () {
  var GLIDE = 'cubic-bezier(.22,1,.36,1)'
  function reduced () {
    try { return window.matchMedia('(prefers-reduced-motion: reduce)').matches } catch (_) { return false }
  }
  function motionOn () {
    if (reduced()) return false
    if (document.body && document.body.classList.contains('no-motion')) return false
    var st = window.SebApp && window.SebApp.state
    if (st && st.profile && st.profile.motion === false) return false
    if (!st) {
      try {
        var p = JSON.parse(localStorage.getItem('seb.profile.v1') || '{}')
        if (p && p.motion === false) return false
      } catch (_) {}
    }
    return true
  }
  function sleep (ms) { return new Promise(function (r) { setTimeout(r, ms) }) }
  function rtl () { return document.documentElement.dir === 'rtl' }

  /* Screen-transition clock: staggered children may only run when no
     screen glide is in flight (balanced-motion rule, no stacking). */
  var screenBusyUntil = 0
  function markScreen (ms) { screenBusyUntil = Date.now() + (ms || 220) }
  function screenBusy () { return Date.now() < screenBusyUntil }

  /* ---------- language / profile: shallow dip + 6px slide ----------
     Only the visible screen moves (never the player picture: if the
     player is up, dip only). Latest call wins: an interrupted swap
     is applied immediately before the new one starts, so text can
     never end up half-swapped. Total 220ms, opacity floor .88. */
  var glideState = null
  function glideTarget () {
    var intro = document.getElementById('intro')
    if (intro && !intro.hidden) return intro.querySelector('.intro-body') || intro
    return document.querySelector('#app .screen:not([hidden])')
  }
  async function glideSwap (swap) {
    var el = glideTarget()
    if (!motionOn() || !el || !el.animate) { if (swap) swap(); return }
    if (glideState) {
      var old = glideState; glideState = null
      old.anims.forEach(function (a) { try { a.cancel() } catch (_) {} })
      if (!old.swapped && old.swap) old.swap()
      if (old.el) { old.el.style.transform = ''; old.el.style.opacity = ''; old.el.style.willChange = '' }
      el = glideTarget() || el
    }
    var cur = { swap: swap, swapped: false, anims: [], el: el }
    glideState = cur
    markScreen(220)
    var sign = rtl() ? -1 : 1
    var isPlayer = el.id === 'player'
    el.style.willChange = 'transform, opacity'
    var out = el.animate([
      { transform: 'translateX(0) scale(1)', opacity: 1 },
      { transform: isPlayer ? 'none' : 'translateX(' + (-6 * sign) + 'px) scale(.998)', opacity: 0.88 }
    ], { duration: 90, easing: 'cubic-bezier(.4,0,.7,.2)', fill: 'forwards' })
    cur.anims.push(out)
    try { await Promise.race([out.finished, sleep(140)]) } catch (_) {}
    if (glideState !== cur) return
    cur.swapped = true
    if (swap) swap()
    /* The swap may have replaced the visible screen (profile enter);
       glide in whatever is visible now, from the opposite side. */
    var el2 = glideTarget() || el
    cur.el = el2
    el2.style.willChange = 'transform, opacity'
    var sign2 = rtl() ? -1 : 1
    var back = el2.animate([
      { transform: el2.id === 'player' ? 'none' : 'translateX(' + (6 * sign2) + 'px) scale(.998)', opacity: 0.88 },
      { transform: 'translateX(0) scale(1)', opacity: 1 }
    ], { duration: 130, easing: GLIDE, fill: 'forwards' })
    cur.anims.push(back)
    try { await Promise.race([back.finished, sleep(180)]) } catch (_) {}
    if (glideState !== cur) return
    glideState = null
    cur.anims.forEach(function (a) { try { a.cancel() } catch (_) {} })
    ;[el, el2].forEach(function (n) {
      if (n) { n.style.transform = ''; n.style.opacity = ''; n.style.willChange = '' }
    })
  }

  /* ---------- accent colour: instant swap + ring from the swatch ----
     The colour itself transitions in CSS on accent-coloured elements
     only. The ring is one small bordered circle, transform/opacity. */
  var ringEl = null
  function ring (sourceEl, color) {
    if (!motionOn() || !sourceEl || !sourceEl.getBoundingClientRect) return
    if (ringEl) { ringEl.remove(); ringEl = null }
    var r = sourceEl.getBoundingClientRect()
    if (!r.width || !r.height) return
    var d = Math.max(r.width, r.height)
    var el = document.createElement('span')
    el.className = 'seb-ring'
    el.setAttribute('aria-hidden', 'true')
    el.style.width = el.style.height = d + 'px'
    el.style.left = (r.left + r.width / 2 - d / 2) + 'px'
    el.style.top = (r.top + r.height / 2 - d / 2) + 'px'
    if (color) el.style.borderColor = color
    document.body.appendChild(el)
    ringEl = el
    var anim = el.animate([
      { transform: 'scale(.55)', opacity: 0.9 },
      { transform: 'scale(1.9)', opacity: 0 }
    ], { duration: 320, easing: GLIDE, fill: 'forwards' })
    var done = function () { if (ringEl === el) ringEl = null; el.remove() }
    anim.finished.then(done).catch(done)
    setTimeout(done, 400)
  }
  function accentChange (color, swap, sourceEl) {
    if (swap) swap()
    ring(sourceEl, color)
  }

  /* ---------- theme: solid-colour veil, opacity only ---------------
     Hold the OLD background as one static layer, swap the theme
     underneath in a single repaint, fade the layer out. Cheaper than
     transitioning background/colour on hundreds of elements (a full
     repaint every frame) and calmer than a colour wave. The reader
     passes its own paper colour + rect so only the page crossfades. */
  var veilEl = null
  function themeChange (swap, opts) {
    opts = opts || {}
    if (!motionOn()) { if (swap) swap(); return }
    if (veilEl) { veilEl.remove(); veilEl = null }
    var color = opts.color
    if (!color) {
      try { color = getComputedStyle(document.body).backgroundColor } catch (_) {}
    }
    if (!color || color === 'rgba(0, 0, 0, 0)' || color === 'transparent') {
      if (swap) swap(); return
    }
    var el = document.createElement('div')
    el.className = 'seb-veil'
    el.setAttribute('aria-hidden', 'true')
    el.style.background = color
    if (opts.rectEl && opts.rectEl.getBoundingClientRect) {
      var r = opts.rectEl.getBoundingClientRect()
      if (r.width > 40 && r.height > 40) {
        el.style.left = r.left + 'px'; el.style.top = r.top + 'px'
        el.style.right = 'auto'; el.style.bottom = 'auto'
        el.style.width = r.width + 'px'; el.style.height = r.height + 'px'
        el.style.borderRadius = '14px'
      }
    }
    document.body.appendChild(el)
    veilEl = el
    if (swap) swap()
    ring(opts.sourceEl, opts.ringColor)
    var anim = el.animate([
      { opacity: 1 }, { opacity: 0 }
    ], { duration: 180, easing: GLIDE, fill: 'forwards' })
    var done = function () { if (veilEl === el) veilEl = null; el.remove() }
    anim.finished.then(done).catch(done)
    setTimeout(done, 280)
  }

  /* ---------- small things ---------- */
  function pulse (el) {
    if (!motionOn() || !el || !el.animate) return
    if (el._sebPulse) { try { el._sebPulse.cancel() } catch (_) {} }
    el._sebPulse = el.animate([
      { transform: 'scale(1)' }, { transform: 'scale(1.035)' }, { transform: 'scale(1)' }
    ], { duration: 180, easing: GLIDE })
  }
  /* Capped stagger, and only when no screen transition is running:
     during a mode switch / language dip the glide is the one motion
     and children get NO entrance animation at all (not just a zero
     delay — a floored fade stacked on the glide still ghosts).
     The .seb-glide-in check covers a render that lands after show()
     started the glide but before markScreen's clock matters; the
     CSS kill rule in seb-transitions.css covers the reverse order. */
  function stagger (host, selector, cap) {
    if (!host) return
    var kids = host.querySelectorAll(selector)
    var run = motionOn() && !screenBusy() &&
      !document.querySelector('.screen.seb-glide-in')
    var n = Math.min(kids.length, cap || 7)
    kids.forEach(function (k, i) {
      k.style.animation = run ? '' : 'none'
      k.style.animationDelay = run && i < n ? Math.min(i * 15, 90) + 'ms' : '0ms'
    })
  }
  function busy () { return !!(glideState || veilEl || screenBusy()) }

  window.SebTrans = {
    motionOn: motionOn, glideSwap: glideSwap, accentChange: accentChange,
    themeChange: themeChange, ring: ring, pulse: pulse, stagger: stagger,
    markScreen: markScreen, busy: busy
  }
})()

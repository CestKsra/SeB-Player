'use strict'
/* SeB transitions 0.9.41 — one small helper for every animated change:
   the colour wave (right -> left, new colour, swap at the midpoint),
   the language flip (whole shell turns over, text/RTL swap edge-on),
   the mode card flip (outgoing screen flips away as a frozen ghost so
   the real DOM, playback and the native video rect never move), plus
   press ripples, value pulses and capped list staggers.
   Transform/opacity only. Motion off (profile) or prefers-reduced-motion
   means every swap below runs instantly with no animation at all. */
;(function () {
  const reduced = () => {
    try { return window.matchMedia('(prefers-reduced-motion: reduce)').matches } catch (_) { return false }
  }
  function motionOn () {
    if (reduced()) return false
    if (document.body && document.body.classList.contains('no-motion')) return false
    const st = window.SebApp && window.SebApp.state
    if (st && st.profile && st.profile.motion === false) return false
    if (!st) {
      try {
        const p = JSON.parse(localStorage.getItem('seb.profile.v1') || '{}')
        if (p && p.motion === false) return false
      } catch (_) {}
    }
    return true
  }
  const raf = () => new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(r)))
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

  /* ---------- colour wave: a feed of the new colour sweeping right -> left.
     The variables swap while the band is mid-screen, so the UI visibly
     changes colour as the wave passes over it. ---------- */
  let waveState = null
  async function wave (color, swap) {
    if (!motionOn() || !color) { if (swap) swap(); return }
    if (waveState) { // latest wins: finish the old swap, drop its band
      const old = waveState; waveState = null
      if (!old.swapped && old.swap) old.swap()
      if (old.el) old.el.remove()
    }
    const el = document.createElement('div')
    el.className = 'seb-wave'
    el.setAttribute('aria-hidden', 'true')
    el.style.setProperty('--seb-wave-color', color)
    document.body.appendChild(el)
    const cur = { el, swap, swapped: false }
    waveState = cur
    document.body.dataset.sebWave = 'on'
    const anim = el.animate([
      { transform: 'translateX(105vw)' },
      { transform: 'translateX(-75vw)' }
    ], { duration: 460, easing: 'cubic-bezier(.45,.05,.25,1)', fill: 'forwards' })
    await sleep(210) // band is mid-screen: change the colour underneath it
    if (waveState !== cur) return
    cur.swapped = true
    if (swap) swap()
    try { await anim.finished } catch (_) {}
    if (waveState === cur) waveState = null
    el.remove()
    if (!waveState) delete document.body.dataset.sebWave
  }

  /* ---------- language flip: the whole shell turns over like a card.
     First half edge-on, swap text/language/RTL there, second half back.
     The shell is never past 90deg, so text is never shown mirrored and
     the SeB logo (dir=ltr) stays correct in Arabic. ---------- */
  let flipState = null
  async function flip (swap) {
    const app = document.getElementById('app')
    if (!motionOn() || !app) { if (swap) swap(); return }
    if (flipState) {
      const old = flipState; flipState = null
      old.anims.forEach((a) => { try { a.cancel() } catch (_) {} })
      if (!old.swapped && old.swap) old.swap()
      app.style.transform = ''; app.style.opacity = ''
    }
    const cur = { swap, swapped: false, anims: [] }
    flipState = cur
    document.body.dataset.sebFlip = 'on'
    app.style.transformOrigin = '50% 50%'
    app.style.willChange = 'transform, opacity'
    const out = app.animate([
      { transform: 'perspective(1500px) rotateY(0deg) scale(1)', opacity: 1 },
      { transform: 'perspective(1500px) rotateY(88deg) scale(.99)', opacity: .55 }
    ], { duration: 190, easing: 'cubic-bezier(.55,.06,.68,.19)', fill: 'forwards' })
    cur.anims.push(out)
    try { await Promise.race([out.finished, sleep(260)]) } catch (_) {}
    if (flipState !== cur) return
    cur.swapped = true
    if (swap) swap()
    await Promise.race([raf(), sleep(90)]) // let the new direction lay out while still edge-on
    if (flipState !== cur) return
    const back = app.animate([
      { transform: 'perspective(1500px) rotateY(-88deg) scale(.99)', opacity: .55 },
      { transform: 'perspective(1500px) rotateY(0deg) scale(1)', opacity: 1 }
    ], { duration: 220, easing: 'cubic-bezier(.22,.9,.26,1)', fill: 'forwards' })
    cur.anims.push(back)
    try { await Promise.race([back.finished, sleep(300)]) } catch (_) {}
    if (flipState !== cur) return
    flipState = null
    cur.anims.forEach((a) => { try { a.cancel() } catch (_) {} })
    app.style.transform = ''; app.style.opacity = ''; app.style.willChange = ''
    delete document.body.dataset.sebFlip
  }

  /* ---------- mode card flip, outgoing half.
     A frozen clone of the leaving screen flips away over the new one.
     The real screen is hidden instantly by show(), so rapid switching,
     playback, the mini player and Watch Party are never disturbed.
     Videos/iframes/ids are stripped from the clone; huge screens skip
     the ghost and rely on the incoming flip alone. ---------- */
  let ghost = null
  function ghostFlipOut (el, sign) {
    if (ghost) { ghost.remove(); ghost = null }
    if (!motionOn() || !el || el.hidden) return
    const r = el.getBoundingClientRect()
    if (r.width < 40 || r.height < 40) return
    if (el.querySelectorAll('*').length > 900) return
    let clone
    try { clone = el.cloneNode(true) } catch (_) { return }
    clone.removeAttribute('id')
    clone.querySelectorAll('[id]').forEach((n) => n.removeAttribute('id'))
    clone.querySelectorAll('video').forEach((n) => {
      const poster = n.getAttribute('poster')
      if (poster) {
        const img = document.createElement('img')
        img.src = poster; img.alt = ''
        img.className = n.className
        img.style.cssText = 'position:absolute;inset:0;width:100%;height:100%;object-fit:cover;opacity:.72'
        n.replaceWith(img)
      } else n.remove()
    })
    clone.querySelectorAll('audio,iframe,script').forEach((n) => n.remove())
    clone.querySelectorAll('input,select,textarea,button,a').forEach((n) => {
      n.setAttribute('tabindex', '-1'); n.setAttribute('aria-hidden', 'true')
    })
    clone.classList.add('seb-ghost')
    clone.setAttribute('aria-hidden', 'true')
    clone.hidden = false
    Object.assign(clone.style, {
      position: 'fixed', left: r.left + 'px', top: r.top + 'px',
      width: r.width + 'px', height: r.height + 'px',
      margin: '0', zIndex: '65', pointerEvents: 'none', overflow: 'hidden'
    })
    document.body.appendChild(clone)
    ghost = clone
    const s = sign < 0 ? -1 : 1
    const anim = clone.animate([
      { transform: 'perspective(1500px) rotateY(0deg) translateX(0) scale(1)', opacity: 1 },
      { transform: `perspective(1500px) rotateY(${-24 * s}deg) translateX(${-16 * s}px) scale(.98)`, opacity: 0 }
    ], { duration: 220, easing: 'cubic-bezier(.5,.05,.3,1)', fill: 'forwards' })
    const done = () => { if (ghost === clone) ghost = null; clone.remove() }
    anim.finished.then(done).catch(done)
    setTimeout(done, 300) // belt and braces: a ghost must never linger
  }

  /* ---------- small things ---------- */
  function pulse (el) {
    if (!motionOn() || !el || !el.animate) return
    if (el._sebPulse) { try { el._sebPulse.cancel() } catch (_) {} }
    el._sebPulse = el.animate([
      { transform: 'scale(1)' }, { transform: 'scale(1.04)' }, { transform: 'scale(1)' }
    ], { duration: 220, easing: 'cubic-bezier(.22,1.08,.36,1)' })
  }
  function stagger (host, selector, cap) {
    if (!host) return
    const kids = host.querySelectorAll(selector)
    const n = Math.min(kids.length, cap || 8)
    kids.forEach((k, i) => { k.style.animationDelay = i < n ? (i * 18) + 'ms' : '0ms' })
  }
  function busy () { return !!(waveState || flipState || ghost) }

  /* Press ripple on the main tappable surfaces. One delegated listener,
     one span per press, removed after it plays. */
  const RIPPLE = '.chip,.ghost,.primary,.rail-item,#tabbar .tab,.mode,.pro-btn,.pro-chip,.linkbtn'
  document.addEventListener('pointerdown', (e) => {
    if (!motionOn() || e.button > 0) return
    const host = e.target && e.target.closest ? e.target.closest(RIPPLE) : null
    if (!host || host.disabled) return
    const r = host.getBoundingClientRect()
    if (!r.width || !r.height) return
    const d = Math.max(r.width, r.height) * 2.1
    const s = document.createElement('span')
    s.className = 'seb-ripple'
    s.setAttribute('aria-hidden', 'true')
    s.style.width = s.style.height = d + 'px'
    s.style.left = (e.clientX - r.left - d / 2) + 'px'
    s.style.top = (e.clientY - r.top - d / 2) + 'px'
    host.appendChild(s)
    setTimeout(() => s.remove(), 380)
  }, { passive: true })

  window.SebTrans = { motionOn, wave, flip, ghostFlipOut, pulse, stagger, busy }
})()

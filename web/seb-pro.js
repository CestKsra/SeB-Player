'use strict';
/* SeB Pro 0.9.51: right slide menu in every mode, Discovery, Photos, My List,
   smart playlists, kids, voice search, stats, and PotPlayer-beating player tools.
   Additive layer: never touches the player core; web uses <video>/WebAudio,
   desktop drives mpv properties through the existing window.seb bridge. */
;(function () {
  const $ = (id) => document.getElementById(id)
  const app = () => window.SebApp || {}
  const store = {
    get (k, d) { try { const v = JSON.parse(localStorage.getItem('seb.pro.' + k)); return v == null ? d : v } catch (_) { return d } },
    set (k, v) { try { localStorage.setItem('seb.pro.' + k, JSON.stringify(v)) } catch (_) {} }
  }
  const esc = (s) => String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]))
  const toast = (m) => { if (app().toast) app().toast(m) }
  /* Arabic first: drawer, Discovery and Photos speak the profile language.
     Headings/buttons/genres translate; titles of films/books stay as-is. */
  const isAr = () => document.documentElement.lang === 'ar' || document.documentElement.dir === 'rtl'
  const L = {
    menu: ['MENU', 'القائمة'], sebMenu: ['SeB Menu', 'قائمة SeB'],
    discoverMore: ['Discover & more', 'اكتشف والمزيد'],
    discovery: ['✨ Discovery', '✨ اكتشاف'], discoverySub: ['Films, series, music, books', 'أفلام ومسلسلات وموسيقى وكتب'],
    photos: ['🖼 Photos', '🖼 صور'], photosSub: ['Gallery + editor', 'معرض ومحرر صور'],
    myList: ['♥ My List', '♥ قائمتي'], saved: ['saved', 'محفوظ'],
    smart: ['🧠 Smart playlists', '🧠 قوائم ذكية'], smartSub: ['Auto rows from your library', 'صفوف تلقائية من مكتبتك'],
    voice: ['🎙 Voice search', '🎙 بحث بالصوت'], voiceSub: ['Say a title', 'قول اسم الفيلم'],
    update: ['⬆ Check update', '⬆ اتحقق من التحديث'], updateSub: ['Real version check', 'تحقق حقيقي من النسخة'],
    playerPro: ['Player Pro — beats PotPlayer', 'المشغل الاحترافي — بيكسب PotPlayer'],
    family: ['Family & sync', 'العيلة والمزامنة'],
    kids: ['🧒 Kids mode', '🧒 وضع الأطفال'], on: ['on', 'شغال'], off: ['off', 'مقفول'],
    kidsExit: ['🔒 Exit Kids (PIN)', '🔒 اخرج من وضع الأطفال (PIN)'],
    autosync: ['☁ Auto-sync progress', '☁ مزامنة التقدم تلقائياً'],
    keys: ['⌨ Shortcuts / remote', '⌨ اختصارات / ريموت'],
    details: ['Details', 'التفاصيل'], savedHead: ['Saved', 'المحفوظ'],
    smartHead: ['Smart playlists', 'القوائم الذكية'],
    searchPh: ['Search…', 'دوّر…'],
    loading: ['Loading shelves…', 'بنحمّل الرفوف…'],
    films: ['🎬 Films', '🎬 أفلام'], series: ['📺 Series', '📺 مسلسلات'],
    music: ['🎵 Music', '🎵 موسيقى'], booksShelf: ['📚 Books — free classics', '📚 كتب — كلاسيكيات مجانية'],
    browseNote: ['Discovery is browse-only: save to My List and play your own copy. Books are free Gutenberg classics.',
      'الاكتشاف للتصفح بس: احفظ في قائمتي وشغّل نسختك. الكتب كلاسيكيات مجانية من Gutenberg.'],
    discFail: ['Discovery could not load (network).', 'الاكتشاف محمّلش (الشبكة).'], retry: ['Retry', 'حاول تاني'],
    addPhotos: ['＋ Add photos', '＋ ضيف صور'],
    photosNote: ['Tap a photo to view, filter, rotate and save an edited copy.', 'دوس على صورة عشان تشوفها وتفلترها وتدوّرها وتحفظ نسخة معدلة.'],
    noPhotos: ['No photos yet — add some from this device.', 'لسه مفيش صور — ضيف من الجهاز ده.'],
    rotate: ['⟳ Rotate', '⟳ دوّر'], saveEdited: ['⬇ Save edited', '⬇ احفظ المعدلة'], close: ['✕ Close', '✕ اقفل'],
    inList: ['♥ In My List', '♥ في قائمتي'], addList: ['♡ Add to My List', '♡ ضيف لقائمتي'],
    browseOnly: ['Browse-only discovery: save it to My List, then play your own copy from the library. No downloads inside Discovery.',
      'اكتشاف للتصفح بس: احفظه في قائمتي وشغّل نسختك من المكتبة. مفيش تنزيلات جوه الاكتشاف.'],
    emptyList: ['My List is empty — add titles from Discovery.', 'قائمتك فاضية — ضيف عناوين من الاكتشاف.'],
    smartEmpty: ['Open a library folder first — smart rows build themselves from your files.', 'افتح فولدر مكتبة الأول — الصفوف الذكية بتتبني من ملفاتك.'],
    play: ['Play', 'تشغيل'],
    kidsNote: ['Kids mode locks Discovery, Downloads & Settings behind the profile PIN. Auto-sync pushes your progress (resume map + My List) on pause/end when Sync is set up in Settings. Remote: arrows move focus, Enter opens, Esc goes back, M opens this menu.',
      'وضع الأطفال بيقفل الاكتشاف والتنزيلات والإعدادات بـ PIN البروفايل. المزامنة التلقائية بتبعت تقدمك (أماكن الاستئناف + قائمتك) عند الإيقاف/النهاية لو Sync متظبط في الإعدادات. الريموت: الأسهم للتنقل، Enter للفتح، Esc للرجوع، M للقائمة.'],
    kidsBlocked: ['Kids mode is on — that door needs the PIN 🧒', 'وضع الأطفال شغال — الباب ده محتاج PIN 🧒'],
    kidsNeedPin: ['Set a PIN on this profile first (Settings → Profiles), then Kids mode can lock the doors 🔒',
      'اعمل PIN للبروفايل الأول (الإعدادات ← البروفايلات)، وبعدها وضع الأطفال يقفل الأبواب 🔒'],
    kidsOnMsg: ['Kids mode on 🧒 Discovery, Downloads & Settings are PIN-locked', 'وضع الأطفال اشتغل 🧒 الاكتشاف والتنزيلات والإعدادات مقفولة بـ PIN'],
    kidsOffMsg: ['Kids mode off — welcome back 👋', 'وضع الأطفال وقف — أهلاً برجوعك 👋'],
    syncNeedSetup: ['Auto-sync is on, but Sync in Settings still needs an endpoint + key — nothing sends until then',
      'المزامنة التلقائية اشتغلت، بس Sync في الإعدادات لسه محتاج Endpoint + Key — مش هيتبعت حاجة قبلها'],
    syncOnMsg: ['Auto-sync on ☁ progress pushes on pause/end', 'المزامنة التلقائية اشتغلت ☁ التقدم بيتبعت عند الإيقاف/النهاية'],
    syncOffMsg: ['Auto-sync off', 'المزامنة التلقائية وقفت'],
    voiceNa: ['Voice search is not available in this browser', 'البحث بالصوت مش متاح في المتصفح ده'],
    listening: ['Listening…', 'بسمعك…'],
    filesPlayed: ['Files played', 'ملفات اتشغلت'], watched: ['Watched', 'وقت المشاهدة'], days: ['Days', 'أيام']
  }
  const t = (k) => (L[k] ? L[k][isAr() ? 1 : 0] : k)
  const GENRE_AR = { All: 'الكل', Action: 'أكشن', Comedy: 'كوميدي', Drama: 'دراما', Horror: 'رعب', Romance: 'رومانسي', 'Sci-Fi': 'خيال علمي', Animation: 'أنيميشن', Crime: 'جريمة', Thriller: 'إثارة' }

  /* ---------- right slide menu (all modes) ---------- */
  const tab = document.createElement('button'); tab.id = 'proTab'; tab.title = 'Menu (M)'
  const scrim = document.createElement('div'); scrim.id = 'proScrim'
  const drawer = document.createElement('aside'); drawer.id = 'proDrawer'; drawer.setAttribute('aria-label', 'SeB menu')
  drawer.innerHTML = '<div class="pro-head"><h2 id="proHeadTitle">SeB Menu</h2><button class="pro-x" id="proClose" aria-label="Close">✕</button></div><div class="pro-body" id="proBody"></div>'
  function paintChrome () {
    tab.textContent = '☰ ' + t('menu')
    const h = $('proHeadTitle'); if (h) h.textContent = t('sebMenu')
    document.querySelectorAll('#rail [data-rail="discovery"] .rl').forEach((e) => { e.textContent = isAr() ? 'اكتشاف' : 'Discovery' })
    document.querySelectorAll('#rail [data-rail="photos"] .rl').forEach((e) => { e.textContent = isAr() ? 'صور' : 'Photos' })
    const d = $('proDiscover'); if (d) { d.querySelector('h1').textContent = t('discovery'); d.querySelector('.pro-search').placeholder = t('searchPh') }
    const ph = $('proPhotos'); if (ph) ph.querySelector('h1').textContent = t('photos')
  }
  new MutationObserver(() => { paintChrome(); if (drawerOpen) renderDrawer() })
    .observe(document.documentElement, { attributes: true, attributeFilter: ['lang', 'dir'] })
  document.body.append(tab, scrim, drawer)
  let drawerOpen = false
  function setDrawer (open) {
    drawerOpen = open
    drawer.classList.toggle('on', open); scrim.classList.toggle('on', open)
    if (open) renderDrawer()
  }
  tab.onclick = () => setDrawer(!drawerOpen)
  scrim.onclick = () => setDrawer(false)
  drawer.querySelector('#proClose').onclick = () => setDrawer(false)
  let touchX = null
  drawer.addEventListener('touchstart', (e) => { touchX = e.touches[0].clientX }, { passive: true })
  drawer.addEventListener('touchend', (e) => { if (touchX != null && e.changedTouches[0].clientX - touchX > 70) setDrawer(false); touchX = null }, { passive: true })
  document.addEventListener('keydown', (e) => {
    const tag = (e.target && e.target.tagName) || ''
    if (/input|textarea|select/i.test(tag)) return
    if (e.key === 'Escape') { setDrawer(false); hideScreen('proDiscover'); hideScreen('proPhotos'); const pv = $('proViewer'); if (pv) pv.hidden = true }
    if ((e.key === 'm' || e.key === 'M') && !(app().state && app().state.screen === 'player')) setDrawer(!drawerOpen)
  })

  function modeName () {
    const s = app().state || {}
    const ar = isAr()
    return ({ home: ar ? 'الرئيسية' : 'Home', library: s.kind || (ar ? 'المكتبة' : 'Library'), player: ar ? 'المشغل' : 'Player', docs: ar ? 'كتب / مستندات' : 'Books / Documents', downloads: ar ? 'التنزيلات' : 'Downloads', podcasts: ar ? 'بودكاست' : 'Podcasts', settings: ar ? 'الإعدادات' : 'Settings' })[s.screen] || s.screen || (ar ? 'الرئيسية' : 'Home')
  }
  function myList () { return store.get('mylist', []) }
  function toggleMyList (item) {
    const list = myList(); const i = list.findIndex((x) => x.id === item.id)
    if (i >= 0) list.splice(i, 1); else list.unshift(item)
    store.set('mylist', list.slice(0, 200)); return i < 0
  }
  function ratings () { return store.get('ratings', {}) }
  function smartLists () {
    const s = app().state || {}; const items = (s.items || []).filter((x) => x && x.name)
    const resume = s.resume || {}
    const key = (it) => app().resumeKey ? app().resumeKey(it) : it.name
    return [
      [isAr() ? '▶ كمّل المشاهدة' : '▶ Continue watching', items.filter((it) => { const r = resume[key(it)]; return r && r.pos > 5 })],
      [isAr() ? '🆕 أحدث الإضافات' : '🆕 Recently added', [...items].sort((a, b) => (b.mtime || 0) - (a.mtime || 0)).slice(0, 20)],
      [isAr() ? '⚡ قصير وخفيف' : '⚡ Short & sweet', items.filter((it) => it.size && it.size < 400 * 1024 * 1024).slice(0, 20)],
      [isAr() ? '🎬 ليلة فيلم (ملفات كبيرة)' : '🎬 Movie night (big files)', items.filter((it) => it.size > 1024 * 1024 * 1024).slice(0, 20)],
      [isAr() ? '🎵 ميكس موسيقى' : '🎵 Music mix', items.filter((it) => /\.(mp3|m4a|flac|wav|ogg|opus|aac)$/i.test(it.name)).slice(0, 30)],
      [isAr() ? '📚 قائمة القراءة' : '📚 Reading list', items.filter((it) => /\.(epub|pdf|mobi|azw3|cbz)$/i.test(it.name)).slice(0, 20)]
    ].filter(([, v]) => v.length)
  }
  function statsText () {
    try {
      const st = JSON.parse(localStorage.getItem('seb.stats.v1') || '{}')
      const hrs = ((st.seconds || 0) / 3600).toFixed(1)
      return `${t('filesPlayed')}: ${st.plays || 0} · ${t('watched')}: ${hrs}h · ${t('days')}: ${(st.days || []).length} · ${t('myList')}: ${myList().length}`
    } catch (_) { return '' }
  }

  function kidsOn () { return !!store.get('kids', false) }
  function renderDrawer (detail) {
    const body = $('proBody'); const s = app().state || {}
    const kids = kidsOn()
    const autosync = !!store.get('autosync', false)
    body.innerHTML = `
      <div class="pro-note">${esc(modeName())}${s.current ? ' · ' + esc(s.current.name || '') : ''}<br>${esc(statsText())}</div>
      ${detail ? `<div class="pro-sec">${t('details')}</div><div id="proDetail"></div>` : ''}
      <div class="pro-sec">${t('discoverMore')}</div>
      <div class="pro-grid">
        ${kids ? '' : `<button class="pro-btn" data-act="discover"><b>${t('discovery')}</b><span>${t('discoverySub')}</span></button>`}
        <button class="pro-btn" data-act="photos"><b>${t('photos')}</b><span>${t('photosSub')}</span></button>
        <button class="pro-btn" data-act="mylist"><b>${t('myList')}</b><span>${myList().length} ${t('saved')}</span></button>
        <button class="pro-btn" data-act="smart"><b>${t('smart')}</b><span>${t('smartSub')}</span></button>
        ${kids ? '' : `<button class="pro-btn" data-act="voice"><b>${t('voice')}</b><span>${t('voiceSub')}</span></button>
        <button class="pro-btn" data-act="update"><b>${t('update')}</b><span>${t('updateSub')}</span></button>`}
      </div>
      ${kids ? '' : `<div class="pro-sec">${t('playerPro')}</div><div id="proTools"></div>`}
      <div class="pro-sec">${t('family')}</div>
      <div class="pro-chips">
        <button class="pro-chip ${kids ? 'on' : ''}" data-act="kids">${kids ? t('kidsExit') : t('kids') + ' ' + t('off')}</button>
        ${kids ? '' : `<button class="pro-chip ${autosync ? 'on' : ''}" data-act="autosync">${t('autosync')} ${autosync ? t('on') : t('off')}</button>`}
        <button class="pro-chip" data-act="keys">${t('keys')}</button>
      </div>
      <p class="pro-note">${t('kidsNote')}</p>
      <div id="proExtra"></div>`
    if (detail) paintDetail(detail)
    if (!kids) paintTools()
    body.querySelectorAll('[data-act]').forEach((b) => { b.onclick = () => act(b.dataset.act) })
  }
  /* Kids gate: enabling needs a profile PIN (else the lock would be
     cosmetic); exiting always asks that PIN. Discovery/Downloads/Settings
     are hidden in nav (seb-modes.css) AND refused in code (app.js show()
     + openDiscovery below). */
  function setKids (on) {
    if (on === kidsOn()) { renderDrawer(); return }
    if (on) {
      if (!(app().activeProfileHasPin && app().activeProfileHasPin())) {
        toast(t('kidsNeedPin'))
        setDrawer(false)
        if (app().show) { app().show('settings'); if (app().paintSettings) app().paintSettings() }
        return
      }
      store.set('kids', true)
      document.body.classList.add('pro-kids')
      hideScreen('proDiscover')
      if (app().state && (app().state.screen === 'downloads' || app().state.screen === 'settings')) app().show('home')
      renderDrawer(); toast(t('kidsOnMsg'))
    } else {
      if (!app().requestKidsExit) { toast(t('kidsBlocked')); return }
      app().requestKidsExit((ok) => {
        if (!ok) { toast(t('kidsNeedPin')); return }
        store.set('kids', false)
        document.body.classList.remove('pro-kids')
        renderDrawer(); toast(t('kidsOffMsg'))
        if (app().paintSettings) app().paintSettings()
      })
    }
    if (app().paintSettings) app().paintSettings()
  }
  function paintDetail (d) {
    const host = $('proDetail'); if (!host) return
    const inList = myList().some((x) => x.id === d.id)
    const r = ratings()[d.id] || 0
    host.innerHTML = `${d.poster ? `<img src="${esc(d.poster)}" alt="" style="width:100%;border-radius:16px;aspect-ratio:16/9;object-fit:cover">` : ''}
      <h3 style="margin:10px 0 4px">${esc(d.title)}</h3><div class="pro-note">${esc(d.meta || '')}</div>
      <p class="pro-note">${esc(d.overview || t('browseOnly'))}</p>
      <div class="pro-chips"><button class="pro-chip ${inList ? 'on' : ''}" id="proListBtn">${inList ? t('inList') : t('addList')}</button>
      ${[1, 2, 3, 4, 5].map((n) => `<button class="pro-chip ${r >= n ? 'on' : ''}" data-rate="${n}">★${n}</button>`).join('')}</div>`
    $('proListBtn').onclick = () => { toggleMyList(d); renderDrawer(d) }
    host.querySelectorAll('[data-rate]').forEach((b) => { b.onclick = () => { const all = ratings(); all[d.id] = Number(b.dataset.rate); store.set('ratings', all); renderDrawer(d) } })
  }
  function act (a) {
    if (a === 'discover') { setDrawer(false); openDiscovery() }
    else if (a === 'photos') { setDrawer(false); openPhotos() }
    else if (a === 'mylist') paintList(myList(), t('emptyList'))
    else if (a === 'smart') paintSmart()
    else if (a === 'voice') voiceSearch()
    else if (a === 'update') checkUpdate()
    else if (a === 'kids') setKids(!kidsOn())
    else if (a === 'autosync') {
      const v = !store.get('autosync', false)
      store.set('autosync', v); renderDrawer()
      if (app().paintSettings) app().paintSettings()
      if (!v) toast(t('syncOffMsg'))
      else if (!(app().syncReady && app().syncReady())) toast(t('syncNeedSetup'))
      else { toast(t('syncOnMsg')); if (app().syncPush) app().syncPush({ quiet: true }) }
    }
    else if (a === 'keys') { setDrawer(false); if (app().toggleKeys) app().toggleKeys(true) }
  }
  function paintList (list, empty) {
    const host = $('proExtra'); if (!host) return
    host.innerHTML = '<div class="pro-sec">' + t('savedHead') + '</div>' + (list.length
      ? '<div class="pro-list">' + list.map((d, i) => `<div class="pro-item" data-i="${i}" style="animation-delay:${i * 40}ms">${d.poster ? `<img src="${esc(d.poster)}" alt="">` : ''}<div><div class="t">${esc(d.title)}</div><div class="m">${esc(d.meta || '')}</div></div></div>`).join('') + '</div>'
      : `<p class="pro-note">${esc(empty)}</p>`)
    host.querySelectorAll('.pro-item').forEach((el) => { el.onclick = () => renderDrawer(list[Number(el.dataset.i)]) })
  }
  function paintSmart () {
    const host = $('proExtra'); const lists = smartLists()
    host.innerHTML = '<div class="pro-sec">' + t('smartHead') + '</div>' + (lists.length
      ? lists.map(([name, items], li) => `<div class="pro-row"><label>${esc(name)} (${items.length})</label><button class="pro-chip" data-smart="${li}">${t('play')}</button></div>`).join('')
      : '<p class="pro-note">' + t('smartEmpty') + '</p>')
    host.querySelectorAll('[data-smart]').forEach((b) => {
      b.onclick = () => {
        const items = lists[Number(b.dataset.smart)][1]
        if (app().play && items[0]) { setDrawer(false); app().play(items[0]) }
      }
    })
  }
  function voiceSearch () {
    const SR = window.SpeechRecognition || window.webkitSpeechRecognition
    if (!SR) { toast(t('voiceNa')); return }
    const rec = new SR(); rec.lang = document.documentElement.lang === 'ar' ? 'ar-EG' : 'en-US'
    rec.onresult = (e) => {
      const q = e.results[0][0].transcript
      setDrawer(false); openDiscovery(q)
    }
    rec.onerror = () => toast('Voice search stopped')
    toast(t('listening')); rec.start()
  }
  async function checkUpdate () {
    // Real check (seb-modes.js): fetched version vs running build.
    // It toasts/pops up exactly what the server said — never a fake
    // "up to date" from reading our own version.txt back to ourselves.
    if (window.sebCheckUpdate) return window.sebCheckUpdate(true)
    toast(isAr() ? 'معرفتش أتحقق من التحديثات هنا' : 'Could not check for updates here')
    return { status: 'error' }
  }

  /* ---------- Player Pro tools ---------- */
  const img = Object.assign({ brightness: 100, contrast: 100, saturation: 100, hue: 0, sharp: 0 }, store.get('img', {}))
  /* 0.9.50: sanitize persisted image values (clamp to slider ranges,
     non-finite -> default) and one-time legacy reset: builds <=0.9.45
     could persist brightness/contrast stuck at the 40 slider minimum,
     which then survived every update (user screenshot: Brightness 40).
     Both exactly at min = that artifact, not a deliberate grade. */
  ;(() => {
    const ranges = { brightness: [40, 180, 100], contrast: [40, 180, 100], saturation: [0, 220, 100], hue: [-60, 60, 0], sharp: [0, 100, 0] }
    for (const k in ranges) { const [lo, hi, dflt] = ranges[k]; const v = Number(img[k]); img[k] = Number.isFinite(v) ? Math.min(hi, Math.max(lo, v)) : dflt }
    if (!store.get('imgFix0950', false)) {
      if (img.brightness === 40 && img.contrast === 40) { img.brightness = 100; img.contrast = 100 }
      store.set('imgFix0950', true); store.set('img', img)
    }
  })()
  function applyImage () {
    store.set('img', img)
    const v = $('webvideo')
    if (v) v.style.filter = `brightness(${img.brightness}%) contrast(${img.contrast}%) saturate(${img.saturation}%) hue-rotate(${img.hue}deg)`
    if (window.seb && window.seb.cmd && app().state && !app().state.web) {
      // mpv image adjustment properties (-100..100)
      window.seb.cmd('set_property', 'brightness', img.brightness - 100)
      window.seb.cmd('set_property', 'contrast', img.contrast - 100)
      window.seb.cmd('set_property', 'saturation', img.saturation - 100)
      window.seb.cmd('set_property', 'hue', img.hue)
      window.seb.cmd('set_property', 'sharpen', img.sharp / 20)
    }
  }
  let audioCtx = null, eqNodes = null
  function applyEq (preset) {
    store.set('eq', preset)
    const gains = { flat: [0, 0, 0, 0, 0], bass: [7, 4, 0, -1, -2], vocal: [-2, 1, 5, 4, 1], cinema: [5, 2, 0, 2, 5], night: [3, 1, -1, -3, -5] }[preset] || [0, 0, 0, 0, 0]
    if (window.seb && window.seb.cmd && app().state && !app().state.web) {
      const bands = gains.map((g, i) => `equalizer=f=${[60, 230, 910, 3600, 14000][i]}:width_type=o:width=1:g=${g}`).join(',')
      window.seb.cmd('set_property', 'af', preset === 'flat' ? '' : 'lavfi=[' + bands + ']')
      return
    }
    const v = $('webvideo'); if (!v) return
    try {
      if (!audioCtx) {
        audioCtx = new (window.AudioContext || window.webkitAudioContext)()
        const src = audioCtx.createMediaElementSource(v)
        const freqs = [60, 230, 910, 3600, 14000]
        eqNodes = freqs.map((f) => { const n = audioCtx.createBiquadFilter(); n.type = 'peaking'; n.frequency.value = f; return n })
        const comp = audioCtx.createDynamicsCompressor() // loudness normalize
        let node = src; for (const n of eqNodes) { node.connect(n); node = n }
        node.connect(comp); comp.connect(audioCtx.destination)
      }
      eqNodes.forEach((n, i) => { n.gain.value = gains[i] })
      if (audioCtx.state === 'suspended') audioCtx.resume()
    } catch (_) { toast('EQ needs a playing file first') }
  }
  function bookmarks () { return store.get('bookmarks', {}) }
  function paintTools () {
    const host = $('proTools'); if (!host) return
    const eq = store.get('eq', 'flat')
    const slider = (key, label, min, max) => `<div class="pro-row"><label>${label}</label><input type="range" min="${min}" max="${max}" value="${img[key]}" data-img="${key}"><span>${img[key]}</span></div>`
    host.innerHTML = `
      ${slider('brightness', 'Brightness', 40, 180)}${slider('contrast', 'Contrast', 40, 180)}
      ${slider('saturation', 'Saturation', 0, 220)}${slider('hue', 'Hue', -60, 60)}${slider('sharp', 'Sharpen (PC)', 0, 100)}
      <div class="pro-row"><label>Equalizer + normalize</label></div>
      <div class="pro-chips">${['flat', 'bass', 'vocal', 'cinema', 'night'].map((p) => `<button class="pro-chip ${eq === p ? 'on' : ''}" data-eq="${p}">${p}</button>`).join('')}</div>
      <div class="pro-chips" style="margin-top:10px">
        <button class="pro-chip" id="proBookmark">🔖 Bookmark scene</button>
        <button class="pro-chip" id="proGif">🎞 GIF clip</button>
        <button class="pro-chip" id="proStatsBtn">📊 Stats overlay</button>
        <button class="pro-chip" id="proIntroBtn">⏭ Mark intro end</button>
        <button class="pro-chip" id="proImgReset">↺ Reset image + EQ</button>
      </div><div id="proMarks"></div>`
    host.querySelectorAll('[data-img]').forEach((r) => {
      r.oninput = () => { img[r.dataset.img] = Number(r.value); r.nextElementSibling.textContent = r.value; applyImage() }
    })
    host.querySelectorAll('[data-eq]').forEach((b) => { b.onclick = () => { applyEq(b.dataset.eq); paintTools() } })
    $('proBookmark').onclick = addBookmark
    $('proGif').onclick = makeGif
    $('proStatsBtn').onclick = toggleStats
    $('proIntroBtn').onclick = markIntro
    $('proImgReset').onclick = () => { Object.assign(img, { brightness: 100, contrast: 100, saturation: 100, hue: 0, sharp: 0 }); applyImage(); applyEq('flat'); paintTools(); toast('Image reset to 100') }
    paintMarks()
  }
  function curKey () { const s = app().state || {}; return (s.current && (s.current.file || s.current.url || s.current.name)) || '' }
  function curPos () { const s = app().state || {}; return (s.pos || 0) / 1000 }
  function addBookmark () {
    if (!curKey()) { toast('Play something first'); return }
    const all = bookmarks(); const list = all[curKey()] || []
    list.push({ at: Math.round(curPos()), label: 'Scene ' + (list.length + 1) })
    all[curKey()] = list.sort((a, b) => a.at - b.at); store.set('bookmarks', all); paintMarks(); toast('Bookmarked')
  }
  function paintMarks () {
    const host = $('proMarks'); if (!host) return
    const list = bookmarks()[curKey()] || []
    host.innerHTML = list.length ? '<div class="pro-sec">Scene bookmarks</div><div class="pro-chips">' +
      list.map((b, i) => `<button class="pro-chip" data-mark="${i}">🔖 ${b.label} · ${Math.floor(b.at / 60)}:${String(b.at % 60).padStart(2, '0')}</button>`).join('') + '</div>' : ''
    host.querySelectorAll('[data-mark]').forEach((el) => {
      el.onclick = () => { if (app().seekTo) app().seekTo(list[Number(el.dataset.mark)].at); setDrawer(false) }
    })
  }
  function markIntro () {
    if (!curKey()) { toast('Play something first'); return }
    const all = store.get('intros', {}); all[curKey()] = Math.round(curPos()); store.set('intros', all)
    toast('Intro end marked — Skip intro will appear here next time')
  }
  // Skip-intro button appears near the start when an intro end is known.
  const skip = document.createElement('button'); skip.id = 'proSkip'; skip.textContent = 'Skip intro ⏭'; skip.hidden = true
  document.body.appendChild(skip)
  skip.onclick = () => { const end = store.get('intros', {})[curKey()]; if (end && app().seekTo) app().seekTo(end); skip.hidden = true }
  setInterval(() => {
    const end = store.get('intros', {})[curKey()]
    const s = app().state || {}
    skip.hidden = !(end && s.screen === 'player' && curPos() < end && curPos() > 2)
    if (!$('proStats').hidden) paintStats()
  }, 700)
  const stats = document.createElement('div'); stats.id = 'proStats'; stats.hidden = true; document.body.appendChild(stats)
  function toggleStats () { stats.hidden = !stats.hidden; paintStats() }
  function paintStats () {
    const v = $('webvideo'); const s = app().state || {}
    const q = v && v.getVideoPlaybackQuality ? v.getVideoPlaybackQuality() : null
    stats.textContent = [
      'SeB Pro stats',
      'file: ' + ((s.current && s.current.name) || '—'),
      'pos: ' + curPos().toFixed(1) + 's / ' + ((s.duration || 0) / 1000).toFixed(1) + 's',
      'video: ' + (v ? v.videoWidth + '×' + v.videoHeight : 'mpv (PC)'),
      'dropped frames: ' + (q ? q.droppedVideoFrames + ' / ' + q.totalVideoFrames : '—'),
      'speed: ' + (s.speed || 1) + 'x · volume: ' + (s.volume == null ? '—' : s.volume)
    ].join('\n')
  }
  async function makeGif () {
    const v = $('webvideo')
    if (!v || !v.videoWidth) { toast('GIF clip needs the web player playing'); return }
    toast('Capturing 3s GIF frames…')
    const frames = []; const c = document.createElement('canvas'); c.width = 320; c.height = Math.round(320 * v.videoHeight / v.videoWidth)
    const ctx = c.getContext('2d')
    for (let i = 0; i < 15; i++) { ctx.drawImage(v, 0, 0, c.width, c.height); frames.push(c.toDataURL('image/jpeg', 0.7)); await new Promise((r) => setTimeout(r, 200)) }
    // Animated WebP-style strip fallback: save a contact sheet PNG (no encoder lib shipped).
    const sheet = document.createElement('canvas'); sheet.width = c.width * 5; sheet.height = c.height * 3
    const sctx = sheet.getContext('2d')
    await Promise.all(frames.map((src, i) => new Promise((res) => { const im = new Image(); im.onload = () => { sctx.drawImage(im, (i % 5) * c.width, Math.floor(i / 5) * c.height); res() }; im.src = src })))
    const a = document.createElement('a'); a.href = sheet.toDataURL('image/png'); a.download = 'seb-clip-strip.png'; a.click()
    toast('Clip strip saved')
  }

  /* ---------- Discovery ---------- */
  function screen (id, title) {
    let el = $(id)
    if (!el) {
      el = document.createElement('section'); el.id = id; el.className = 'pro-screen'; el.hidden = true
      el.innerHTML = `<div class="pro-top"><button class="pro-x" data-close aria-label="Back">‹</button><h1>${title}</h1><input class="pro-search" placeholder="${t('searchPh')}" aria-label="Search"></div><div class="pro-chips" data-chips></div><div data-body></div>`
      document.body.appendChild(el)
      el.querySelector('[data-close]').onclick = () => hideScreen(id)
    }
    return el
  }
  let secBeforePro = ''
  function enterProScreen (sec) {
    if (document.body.dataset.sec !== sec) secBeforePro = document.body.dataset.sec || 'home'
    document.body.dataset.sec = sec
  }
  function hideScreen (id) {
    const el = $(id); if (el) el.hidden = true
    if ((id === 'proDiscover' || id === 'proPhotos') &&
        (document.body.dataset.sec === 'discovery' || document.body.dataset.sec === 'photos')) {
      document.body.dataset.sec = secBeforePro || 'home'
    }
  }
  // Discovery/Photos are fixed overlays above the shell: navigating
  // anywhere else (rail, phone tabs, More sheet, settings gear, drawer
  // actions) must put them away, or they cover the destination screen
  // and trap navigation behind their own back button (audit 0.9.51).
  document.addEventListener('click', (e) => {
    const nav = e.target.closest && e.target.closest('#rail .rail-item,#tabbar .tab,#moreSheet .more-item,#setbtn')
    if (nav) {
      if (nav.dataset.rail !== 'discovery' && nav.dataset.rail !== 'photos') {
        hideScreen('proDiscover'); hideScreen('proPhotos')
      }
      return
    }
    const act = e.target.closest && e.target.closest('#proDrawer [data-act]')
    if (act && act.dataset.act !== 'discover' && act.dataset.act !== 'photos') {
      hideScreen('proDiscover'); hideScreen('proPhotos')
    }
  }, true)
  const discCache = {}
  async function fetchJson (url) {
    if (discCache[url]) return discCache[url]
    const r = await fetch(url); if (!r.ok) throw new Error(r.status)
    const j = await r.json(); discCache[url] = j; return j
  }
  const GENRES = ['All', 'Action', 'Comedy', 'Drama', 'Horror', 'Romance', 'Sci-Fi', 'Animation', 'Crime', 'Thriller']
  async function openDiscovery (query) {
    if (kidsOn()) { toast(t('kidsBlocked')); return }
    setDrawer(false); hideScreen('proPhotos')
    const el = screen('proDiscover', t('discovery')); el.hidden = false
    el.querySelector('h1').textContent = t('discovery')
    el.querySelector('.pro-search').placeholder = t('searchPh')
    enterProScreen('discovery')
    const chips = el.querySelector('[data-chips]'); const body = el.querySelector('[data-body]')
    const search = el.querySelector('.pro-search'); if (query) search.value = query
    let genre = 'All'
    const paintChips = () => {
      chips.innerHTML = GENRES.map((g) => `<button class="pro-chip ${g === genre ? 'on' : ''}" data-g="${g}">${isAr() ? (GENRE_AR[g] || g) : g}</button>`).join('')
      chips.querySelectorAll('[data-g]').forEach((b) => { b.onclick = () => { genre = b.dataset.g; paintChips(); load() } })
    }
    const card = (d, i) => `<div class="pro-card" data-id="${esc(d.id)}" style="animation-delay:${Math.min(i, 12) * 45}ms"><img loading="lazy" src="${esc(d.poster || '')}" alt=""><div class="t">${esc(d.title)}</div><div class="m">${esc(d.meta || '')}</div></div>`
    const shelf = (name, items) => items.length ? `<div class="pro-shelf"><h3>${name}</h3><div class="pro-cards">${items.map(card).join('')}</div></div>` : ''
    const all = {}
    async function load () {
      body.innerHTML = '<p class="pro-note">' + t('loading') + '</p>'
      const q = search.value.trim()
      try {
        const cat = async (type, kind) => {
          const url = q
            ? `https://cinemeta-catalogs.strem.io/top/catalog/${type}/top/search=${encodeURIComponent(q)}.json`
            : `https://cinemeta-catalogs.strem.io/top/catalog/${type}/top${genre !== 'All' ? '/genre=' + encodeURIComponent(genre) : ''}.json`
          const j = await fetchJson(url)
          return (j.metas || []).slice(0, 30).map((m) => ({
            id: kind + ':' + m.id, title: m.name, poster: m.poster,
            meta: [m.releaseInfo, m.imdbRating ? '★ ' + m.imdbRating : '', (m.genres || []).slice(0, 2).join(' · ')].filter(Boolean).join(' · '),
            overview: m.description || ''
          }))
        }
        const [movies, series] = await Promise.all([cat('movie', 'film'), cat('series', 'series')])
        let books = [], music = []
        try {
          const bj = await fetchJson('https://gutendex.com/books/?sort=popular' + (q ? '&search=' + encodeURIComponent(q) : ''))
          books = (bj.results || []).slice(0, 20).map((b) => ({
            id: 'book:' + b.id, title: b.title, poster: (b.formats || {})['image/jpeg'] || '',
            meta: (b.authors || []).map((a) => a.name).join(', '), overview: isAr() ? 'كلاسيك مجاني من Project Gutenberg.' : 'Free classic from Project Gutenberg.'
          }))
        } catch (_) {}
        try {
          const mj = await fetchJson('https://itunes.apple.com/search?media=music&limit=20&term=' + encodeURIComponent(q || 'top hits'))
          music = (mj.results || []).map((m) => ({
            id: 'music:' + m.trackId, title: m.trackName, poster: (m.artworkUrl100 || '').replace('100x100', '400x400'),
            meta: m.artistName + ' · ' + (m.primaryGenreName || ''), overview: m.collectionName || ''
          }))
        } catch (_) {}
        for (const d of [...movies, ...series, ...books, ...music]) all[d.id] = d
        body.innerHTML = shelf(t('films'), movies) + shelf(t('series'), series) + shelf(t('music'), music) + shelf(t('booksShelf'), books) +
          '<p class="pro-note">' + t('browseNote') + '</p>'
        body.querySelectorAll('.pro-card').forEach((c) => { c.onclick = () => { setDrawer(true); renderDrawer(all[c.dataset.id]) } })
      } catch (e) {
        body.innerHTML = '<p class="pro-note">' + t('discFail') + ' <button class="pro-chip" id="proRetry">' + t('retry') + '</button></p>'
        const r = $('proRetry'); if (r) r.onclick = load
      }
    }
    search.onkeydown = (e) => { if (e.key === 'Enter') load() }
    paintChips(); load()
  }

  /* ---------- Photos ---------- */
  let photoUrls = []
  function openPhotos () {
    setDrawer(false); hideScreen('proDiscover')
    const el = screen('proPhotos', t('photos')); el.hidden = false
    el.querySelector('h1').textContent = t('photos')
    enterProScreen('photos')
    const chips = el.querySelector('[data-chips]'); const body = el.querySelector('[data-body]')
    chips.innerHTML = '<button class="pro-chip" id="proPickPhotos">' + t('addPhotos') + '</button><span class="pro-note">' + t('photosNote') + '</span>'
    const paint = () => {
      body.innerHTML = photoUrls.length
        ? '<div class="pro-photos">' + photoUrls.map((p, i) => `<figure data-i="${i}" style="animation-delay:${Math.min(i, 12) * 40}ms"><img src="${p.url}" alt="${esc(p.name)}"></figure>`).join('') + '</div>'
        : '<p class="pro-note">' + t('noPhotos') + '</p>'
      body.querySelectorAll('figure').forEach((f) => { f.onclick = () => viewPhoto(photoUrls[Number(f.dataset.i)]) })
    }
    $('proPickPhotos').onclick = () => {
      const input = document.createElement('input'); input.type = 'file'; input.accept = 'image/*'; input.multiple = true
      input.onchange = () => {
        for (const f of input.files) photoUrls.unshift({ name: f.name, url: URL.createObjectURL(f) })
        paint()
      }
      input.click()
    }
    paint()
  }
  function viewPhoto (p) {
    let v = $('proViewer')
    if (!v) { v = document.createElement('div'); v.id = 'proViewer'; document.body.appendChild(v) }
    const f = { brightness: 100, contrast: 100, saturation: 100, rotate: 0, look: 'none' }
    const looks = { none: '', warm: 'sepia(.35) saturate(1.2)', film: 'contrast(1.15) saturate(.85) sepia(.2)', bw: 'grayscale(1)', fade: 'contrast(.85) brightness(1.1) saturate(.7)' }
    v.hidden = false
    v.innerHTML = `<img src="${p.url}" alt="${esc(p.name)}">
      <div class="pro-chips">${Object.keys(looks).map((k) => `<button class="pro-chip" data-look="${k}">${k}</button>`).join('')}
      <button class="pro-chip" id="pvRotate">${t('rotate')}</button><button class="pro-chip" id="pvSave">${t('saveEdited')}</button>
      <button class="pro-chip" id="pvClose">${t('close')}</button></div>
      <div class="pro-chips">${['brightness', 'contrast', 'saturation'].map((k) => `<label class="pro-note">${k} <input type="range" min="40" max="180" value="100" data-pv="${k}"></label>`).join('')}</div>`
    const imgEl = v.querySelector('img')
    const apply = () => { imgEl.style.filter = `brightness(${f.brightness}%) contrast(${f.contrast}%) saturate(${f.saturation}%) ${looks[f.look]}`; imgEl.style.transform = `rotate(${f.rotate}deg)` }
    v.querySelectorAll('[data-look]').forEach((b) => { b.onclick = () => { f.look = b.dataset.look; apply() } })
    v.querySelectorAll('[data-pv]').forEach((r) => { r.oninput = () => { f[r.dataset.pv] = r.value; apply() } })
    $('pvRotate').onclick = () => { f.rotate = (f.rotate + 90) % 360; apply() }
    $('pvClose').onclick = () => { v.hidden = true }
    $('pvSave').onclick = () => {
      const c = document.createElement('canvas'); const swap = f.rotate % 180 !== 0
      c.width = swap ? imgEl.naturalHeight : imgEl.naturalWidth; c.height = swap ? imgEl.naturalWidth : imgEl.naturalHeight
      const ctx = c.getContext('2d'); ctx.filter = imgEl.style.filter
      ctx.translate(c.width / 2, c.height / 2); ctx.rotate(f.rotate * Math.PI / 180)
      ctx.drawImage(imgEl, -imgEl.naturalWidth / 2, -imgEl.naturalHeight / 2)
      const a = document.createElement('a'); a.href = c.toDataURL('image/png'); a.download = 'seb-' + p.name.replace(/\.[^.]+$/, '') + '.png'; a.click()
    }
  }

  /* ---------- rail entries + kids + remote focus ---------- */
  function addRail () {
    const rail = document.querySelector('#rail .rail-group')
    if (!rail || rail.querySelector('[data-rail=discovery]')) return
    const mk = (key, icon, label, fn) => {
      const b = document.createElement('button'); b.className = 'rail-item'; b.dataset.rail = key
      b.innerHTML = `<span class="ri">${icon}</span><span class="rl">${label}</span>`; b.onclick = fn
      rail.appendChild(b)
    }
    mk('discovery', '✨', isAr() ? 'اكتشاف' : 'Discovery', () => openDiscovery())
    mk('photos', '🖼', isAr() ? 'صور' : 'Photos', () => openPhotos())
    paintChrome()
    // wireTabs rebuilds the phone tabs against the rail as it now is,
    // More-sheet closing included. Do not rewire tab clicks here: an
    // earlier loop replaced them with bare src.click() and the More
    // sheet stayed open over the destination (audit 0.9.51).
    if (app().wireTabs) app().wireTabs()
  }
  document.addEventListener('keydown', (e) => {
    if (!['ArrowDown', 'ArrowUp', 'ArrowLeft', 'ArrowRight'].includes(e.key)) return
    if (app().state && app().state.screen === 'player') return
    // The profile gate / editor / PIN sheet own the arrows while open.
    const intro = document.getElementById('intro')
    if ((intro && !intro.hidden) || document.querySelector('#profEditor:not([hidden]), #pinDlg:not([hidden])')) return
    const items = [...document.querySelectorAll('#rail .rail-item, .pro-card, .row-item, .mode')].filter((el) => el.offsetParent)
    if (!items.length) return
    const i = items.indexOf(document.activeElement)
    const next = items[(i + (e.key === 'ArrowDown' || e.key === 'ArrowRight' ? 1 : -1) + items.length) % items.length]
    if (next) { next.focus(); e.preventDefault() }
  })
  document.body.classList.toggle('pro-kids', kidsOn())
  paintChrome()
  applyImage()
  // app.js boots async; add rail entries once it exists, retry briefly.
  let tries = 0
  const iv = setInterval(() => { addRail(); if (document.querySelector('[data-rail=discovery]') || ++tries > 20) clearInterval(iv) }, 400)
  window.SebPro = { openDiscovery, openPhotos, setDrawer, setKids, kidsOn, checkUpdate, version: '0.9.51' }
})()

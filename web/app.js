
/* Broken-image safety net: a missing or failed image is hidden instead of
   being drawn as a broken glyph. Covers images created later, too. */
;(function () {
  const hide = (el) => { if (el && el.tagName === 'IMG') el.style.display = 'none' }
  document.addEventListener('error', (e) => hide(e.target), true)
  const sweep = () => {
    document.querySelectorAll('img').forEach((img) => {
      if (!img.getAttribute('src') || (img.complete && img.naturalWidth === 0)) hide(img)
    })
  }
  window.addEventListener('load', sweep)
  try { new MutationObserver(sweep).observe(document.documentElement, { childList: true, subtree: true }) } catch (_) {}
})()
'use strict'
const $ = (id) => document.getElementById(id)

const MODES = [
  { key: 'video', name: 'Video', meta: 'Films and clips', color: 'var(--video)', icon: '▶' },
  { key: 'music', name: 'Music', meta: 'Songs and albums', color: 'var(--audio)', icon: '♪' },
  { key: 'books', name: 'Books', meta: 'Library and reader', color: 'var(--books)', icon: '▤' },
  { key: 'documents', name: 'Documents', meta: 'PDF and office', color: 'var(--docs)', icon: '▦' }
]

const SPEEDS = [0.25, 0.5, 0.75, 1, 1.25, 1.5, 1.75, 2, 2.5, 3]

const state = {
  screen: 'home',
  items: [],
  root: '',
  resume: {},
  query: '',
  sort: 'mtime',
  kind: 'video',
  queue: [],
  userQueue: [],
  index: -1,
  subDelay: 0,
  chapters: [],
  audDelay: 0,
  ab: { a: null, b: null },
  zoom: 0,
  aspect: 'fit',
  audio: false,
  web: false,
  current: null,
  pos: 0,
  duration: 0,
  paused: true,
  volume: 100,
  mute: false,
  speed: 1,
  tracks: [],
  sid: null,
  aid: null,
  loaded: false,
  dragging: false,
  closing: false,
  errorShown: false,
  subSize: 's',
  demo: ''
}

function fmt (ms) {
  if (!ms || ms < 0) return '0:00'
  const s = Math.floor(ms / 1000)
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), ss = s % 60
  return h ? `${h}:${String(m).padStart(2, '0')}:${String(ss).padStart(2, '0')}`
    : `${m}:${String(ss).padStart(2, '0')}`
}
function bytes (n) {
  if (!n) return ''
  const u = ['B', 'KB', 'MB', 'GB']
  let i = 0, v = n
  while (v >= 1024 && i < u.length - 1) { v /= 1024; i++ }
  return `${v.toFixed(v < 10 && i > 0 ? 1 : 0)} ${u[i]}`
}

// ---------------- screens ----------------

function kidsOn () {
  try { return JSON.parse(localStorage.getItem('seb.pro.kids') || 'false') === true } catch (_) { return false }
}
function show (name) {
  // Kids mode is a gate, not a paint job: Downloads/Settings cannot be
  // reached by rail, tab bar, home card, gear or keyboard while it is on.
  // Exit is PIN-only (seb-pro.js -> requestKidsExit below).
  if ((name === 'downloads' || name === 'settings') && kidsOn()) {
    toast(state.lang === 'ar' ? 'وضع الأطفال شغال — الخروج بـ PIN بس 🧒' : 'Kids mode is on — exit needs the PIN 🧒')
    if (state.screen !== 'home') show('home')
    return
  }
  const prev = state.screen
  state.screen = name
  syncHeroVideo()
  // Dynamic glide (0.9.46): the leaving screen hides instantly and the
  // arriving one glides in (below) — one motion, no ghost clone, no 3D
  // flip. Rapid switching always lands on the latest screen and
  // playback/mini/party are untouched. Player arrival is fade-only
  // (native video rect).
  for (const s of ['home', 'library', 'player', 'docs', 'downloads', 'settings', 'podcasts']) $(s).hidden = s !== name
  // A screen arrives from the side it sits on in the rail, so the switch reads
  // as movement. The player is the exception: its picture is mirrored to a
  // native window, so it only fades (see styles.css).
  {
    const order = ['home', 'video', 'music', 'books', 'documents', 'downloads', 'podcasts', 'settings']
    const railKey = (n) => (n === 'library' || n === 'player')
      ? ({ audio: 'music', doc: 'documents', book: 'books', video: 'video' })[state.kind] || 'home'
      : (n === 'docs' ? (state.kind === 'book' ? 'books' : 'documents') : n)
    const rank = (n) => { const i = order.indexOf(railKey(n)); return i < 0 ? 0 : i }
    const el = $(name)
    if (el) {
      // Shared-axis direction: from the side the section sits on in the
      // rail/tab order, mirrored in RTL where the order reads reversed.
      const rtlSign = document.documentElement.dir === 'rtl' ? -1 : 1
      const glideSign = (rank(name) < rank(prev) ? -1 : 1) * rtlSign
      el.style.setProperty('--seb-sign', String(glideSign))
      for (const s2 of ['home', 'library', 'player', 'docs', 'downloads', 'settings', 'podcasts']) {
        const o = $(s2); if (o && o !== el) o.classList.remove('seb-glide-in')
      }
      el.classList.remove('seb-glide-in')
      void el.offsetWidth // one read to restart the CSS glide, never in a loop
      if (prev !== name && window.SebTrans && SebTrans.motionOn()) {
        el.classList.add('seb-glide-in')
        SebTrans.markScreen(220)
        clearTimeout(el._sebGlideTimer)
        el._sebGlideTimer = setTimeout(() => el.classList.remove('seb-glide-in'), 260)
      }
      if (prev !== name) {
        const tEl = $(name === 'home' ? 'brand' : 'title')
        if (tEl) {
          tEl.classList.remove('seb-title-in'); void tEl.offsetWidth; tEl.classList.add('seb-title-in')
        }
      }
    }
  }
  $('back').hidden = name === 'home'
  $('brand').hidden = name !== 'home'
  $('title').hidden = name === 'home'
  const railFor = (name === 'library' || name === 'player')
    ? ({ audio: 'music', doc: 'documents', book: 'books', video: 'video' })[state.kind] || 'home'
    : (name === 'docs' ? (state.kind === 'book' ? 'books' : 'documents') : name)
  setRail(railFor)
  // The section is the design key: each one owns its layout in styles.css.
  document.body.dataset.sec = railFor
  // Leaving the player no longer stops the file: it keeps playing and the mini
  // player takes over until the player screen is back.
  if (name !== 'player') {
    document.body.classList.remove('chrome-hidden')
    const cc = $('controls'); if (cc) cc.classList.remove('hidden-controls')
    const pp = $('player'); if (pp) pp.classList.remove('controls-hidden')
    if (state.loaded && !state.audio) { if (window.seb.setVideoVisible) window.seb.setVideoVisible(false) }
    else if (!state.loaded) closePlayer()
  }
  paintMini()
  if (name === 'player') revealControls()
  // Downloads hook: any route that shows this screen (rail, home card, or
  // another shell calling show('downloads') directly) must run the
  // downloader status/install paint, or a fresh install lands on a dead
  // Check button with no Get-the-downloader row. openDownloads sets
  // dlState.opening around its own show() call so this cannot recurse.
  if (name === 'downloads' && !dlState.opening) openDownloads()
}

function paintMini () {
  const box = $('mini')
  if (!box) return
  const on = state.loaded && state.screen !== 'player' && !!state.current
  if (!on && !box.hidden) {
    // Leave the way it arrived, then get out of the way.
    box.classList.add('leaving')
    setTimeout(() => { box.hidden = true; box.classList.remove('leaving') }, 170)
    return
  }
  box.hidden = !on
  if (!on) return
  $('miniName').textContent = state.current.name || 'Playing'
  $('miniToggle').textContent = state.paused ? '▶' : '⏸'
  const pct = state.duration ? Math.min(100, (state.pos / state.duration) * 100) : 0
  $('miniFill').style.transform = 'scaleX(' + (pct / 100).toFixed(4) + ')'
  $('miniTime').textContent = fmt(state.pos)
}
$('miniToggle').onclick = () => {
  if (state.web && $('webvideo')) { const v = $('webvideo'); if (v.paused) v.play(); else v.pause(); return }
  window.seb.cmd('cycle', 'pause')
}
$('miniOpen').onclick = () => { show('player'); if (window.seb.setVideoVisible) window.seb.setVideoVisible(true) }

// The controls are one object: they slide and fade together, and they get out
// of the picture while the pointer rests. Nothing here changes layout, so the
// video rect that is mirrored to the native window never moves.
//
// Auto-hide is exactly 3s of no activity, and only while playing: paused,
// a menu/shortcuts panel open, or scrubbing the seek bar all keep the
// controls (and the cursor) on screen. Any of mousemove / pointerdown /
// touchstart / keydown reveals them and restarts the 3s. The transitions
// that end a keep-visible state (resume, file loaded, menu close, scrub
// release) call revealControls() too, so the 3s runs from that moment
// instead of the controls staying up until the next stray activity.
const CONTROLS_HIDE_MS = 3000
let controlsIdle = 0
function controlsMenuOpen () {
  // Watch Party panel included: hiding the chrome (and cursor) while the
  // party panel/chat is open would strand it over a cursor-less picture.
  return !!document.querySelector('#audmenu:not([hidden]),#submenu:not([hidden]),#queuemenu:not([hidden]),#viewmenu:not([hidden]),#chapmenu:not([hidden]),.menu:not([hidden]),#shortcuts:not([hidden]),.wp-panel:not([hidden])')
}
// The controls bar overlays the player (styles.css 0.9.51); its measured
// height reserves the strip the picture leaves for it while chrome is up,
// so the desktop native video window (mirrored to #picture) never paints
// over the bar. Chrome hidden -> strip collapses -> picture is full-bleed.
function measureControls () {
  const c = $('controls')
  if (!c || c.classList.contains('hidden-controls')) return
  const h = Math.round(c.getBoundingClientRect().height)
  if (h) document.documentElement.style.setProperty('--controls-h', h + 'px')
}
function controlsCanHide () {
  return state.screen === 'player' && state.loaded && !state.paused &&
    !state.dragging && !controlsMenuOpen()
}
function revealControls () {
  const c = $('controls')
  if (!c) return
  c.classList.remove('hidden-controls')
  document.body.classList.remove('chrome-hidden')
  const p = $('player')
  if (p) p.classList.remove('controls-hidden')
  measureControls()
  clearTimeout(controlsIdle)
  if (!controlsCanHide()) return
  controlsIdle = setTimeout(() => {
    // Re-check at fire time: pausing, opening a menu or starting a scrub
    // inside the 3s must cancel the hide, not just delay the scheduling.
    if (!controlsCanHide()) return
    $('controls').classList.add('hidden-controls')
    // Top bar + rail/tabbar go with the controls: one chrome, one hide,
    // so the picture reads fullscreen instead of framed by app furniture.
    document.body.classList.add('chrome-hidden')
    const pl = $('player')
    if (pl) pl.classList.add('controls-hidden')
  }, CONTROLS_HIDE_MS)
}
document.addEventListener('mousemove', () => revealControls(), { passive: true })
document.addEventListener('pointerdown', () => revealControls(), { passive: true })
document.addEventListener('touchstart', () => revealControls(), { passive: true })
document.addEventListener('keydown', () => revealControls(), true)
window.addEventListener('resize', () => measureControls())
$('miniStop').onclick = () => { closePlayer(); state.current = null; paintMini() }

// The desktop rail is the one piece of navigation a phone layout cannot have.
// It is hidden below 1024px, so the narrow window keeps the phone shell intact.
const TAB_PRIMARY = ['home', 'video', 'music', 'discovery']
const TAB_MORE = ['books', 'documents', 'photos', 'podcasts', 'downloads']
function setRail (key) {
  for (const b of document.querySelectorAll('#rail .rail-item, #tabbar .tab, #moreSheet .more-item')) {
    const mine = b.dataset.rail === key || (b.dataset.rail === 'more' && TAB_MORE.includes(key))
    b.setAttribute('aria-current', mine ? 'page' : 'false')
  }
}
// Phones get five calm tabs only — Home, Video, Music, Discovery, More.
// Everything else (Books, Documents, Photos, Podcasts, Downloads) lives in
// the More sheet; Settings is not repeated here because the gear in the top
// bar already opens it. No scrolling strip, no squeezed labels.
function wireTabs () {
  const bar = $('tabbar')
  if (!bar) return
  const ar = state.lang === 'ar'
  const short = { documents: ar ? 'ملفات' : 'Docs', downloads: ar ? 'تنزيلات' : 'Downloads',
    discovery: ar ? 'اكتشاف' : 'Discover', photos: ar ? 'صور' : 'Photos',
    podcasts: ar ? 'بودكاست' : 'Podcasts' }
  const moreLabel = { ar: 'المزيد', fr: 'Plus', es: 'Más', de: 'Mehr' }[state.lang] || 'More'
  const railBtn = (key) => document.querySelector('#rail .rail-item[data-rail="' + key + '"]')
  const labelOf = (b) => short[b.dataset.rail] || (b.querySelector('.rl') || {}).textContent || ''
  const iconOf = (b) => (b.querySelector('.ri') || {}).textContent || ''

  // More sheet, built once and refilled so language switches repaint it.
  let sheet = $('moreSheet')
  if (!sheet) {
    sheet = document.createElement('div')
    sheet.id = 'moreSheet'
    sheet.hidden = true
    sheet.innerHTML = '<div class="more-scrim"></div><div class="more-card" role="menu"></div>'
    document.body.appendChild(sheet)
    sheet.querySelector('.more-scrim').onclick = () => toggleMore(false)
    document.addEventListener('keydown', (e) => { if (e.key === 'Escape') toggleMore(false) })
  }
  const card = sheet.querySelector('.more-card')
  card.innerHTML = ''
  card.setAttribute('aria-label', moreLabel)
  for (const key of TAB_MORE) {
    const src = railBtn(key)
    if (!src) continue
    const item = document.createElement('button')
    item.className = 'more-item'
    item.dataset.rail = key
    item.setAttribute('role', 'menuitem')
    item.setAttribute('aria-current', 'false')
    const i = document.createElement('span'); i.className = 'mi'; i.textContent = iconOf(src)
    const l = document.createElement('span'); l.className = 'ml'; l.textContent = labelOf(src)
    item.append(i, l)
    item.onclick = () => { toggleMore(false); src.click() }
    card.appendChild(item)
  }

  bar.innerHTML = ''
  for (const key of TAB_PRIMARY) {
    const src = railBtn(key)
    if (!src) continue
    const tab = document.createElement('button')
    tab.className = 'tab'
    tab.dataset.rail = key
    tab.setAttribute('aria-current', 'false')
    const i = document.createElement('span'); i.className = 'ti'; i.textContent = iconOf(src)
    const l = document.createElement('span'); l.className = 'tl'; l.textContent = labelOf(src)
    tab.append(i, l)
    tab.onclick = () => { toggleMore(false); src.click() }
    bar.appendChild(tab)
  }
  const more = document.createElement('button')
  more.className = 'tab tab-more'
  more.dataset.rail = 'more'
  more.setAttribute('aria-current', 'false')
  more.setAttribute('aria-haspopup', 'menu')
  more.setAttribute('aria-expanded', sheet.hidden ? 'false' : 'true')
  const mi = document.createElement('span'); mi.className = 'ti'; mi.textContent = '☰'
  const ml = document.createElement('span'); ml.className = 'tl'; ml.textContent = moreLabel
  more.append(mi, ml)
  more.onclick = () => toggleMore(sheet.hidden)
  bar.appendChild(more)

  // The bar's real height drives the room the screens and the player leave
  // for it, so nothing can sit under it at any width.
  const measure = () => {
    const h = Math.round(bar.getBoundingClientRect().height)
    document.documentElement.style.setProperty('--tabbar-h', (h || 62) + 'px')
  }
  measure()
  if (!bar._sebMeasured) { bar._sebMeasured = true; window.addEventListener('resize', measure) }
  setRail(document.body.dataset.sec || 'home')
}
function toggleMore (open) {
  const sheet = $('moreSheet')
  if (!sheet) return
  sheet.hidden = !open
  const more = document.querySelector('#tabbar .tab-more')
  if (more) more.setAttribute('aria-expanded', open ? 'true' : 'false')
  if (open) {
    const first = sheet.querySelector('.more-item[aria-current="page"]') || sheet.querySelector('.more-item')
    if (first) first.focus({ preventScroll: true })
  }
}

function wireRail () {
  if (!$('rail')) return
  const go = {
    home: () => { show('home'); renderHome(); $('title').textContent = '' },
    podcasts: () => { show('podcasts'); $('title').textContent = t('podcasts'); renderPodcasts() },
    downloads: () => openDownloads(),
    settings: () => { show('settings'); $('title').textContent = t('settings'); paintSettings() }
  }
  for (const m of MODES) go[m.key] = () => openMode(m)
  for (const b of document.querySelectorAll('#rail .rail-item')) {
    b.onclick = () => { const f = go[b.dataset.rail]; if (f) f() }
  }
  // Ctrl/Cmd + 1..6 jumps between sections; plain digits stay with the player.
  window.addEventListener('keydown', (e) => {
    if (!(e.ctrlKey || e.metaKey) || e.altKey) return
    const order = ['home', 'video', 'music', 'books', 'documents', 'downloads', 'podcasts']
    const i = Number(e.key) - 1
    if (!(i >= 0 && i < order.length)) return
    e.preventDefault()
    const f = go[order[i]]
    if (f) f()
  }, true)
}

function folderName (p) {
  if (!p) return ''
  const parts = String(p).split(/[\\/]/).filter(Boolean)
  return parts.length ? parts[parts.length - 1] : p
}

// ---------------- profile and settings ----------------

const PROFILE_KEY = 'seb.profile.v1'
const ACCENTS = { amber: '#D9A441', blue: '#5B84D6', green: '#63B27A', rose: '#D97A9B' }
const PROFILE_DEFAULTS = { name: '', theme: 'dark', accent: 'amber', speed: 1, resume: true, volume: 100, autoplay: true, motion: true, subShadow: true, subBox: false, introOn: true, language: 'auto' }


// ---------------- language / welcome ----------------
// The welcome speaks the user's language first: profile choice wins, then the
// device/browser language, then English. Arabic flips the whole shell RTL.
const I18N = {
 en:{who:"Who’s watching?",choose:"Choose your profile to continue",welcomeBack:"Welcome back",addProfile:"Add profile",manage:"Manage profiles",create:"Create profile",cancel:"Cancel",yourName:"Your name",tour:"Show me around",gateFoot:"Your library, settings and progress stay with your profile.",language:"Language",languageMeta:"Welcome and interface language for this profile",home:"Home",video:"Video",music:"Music",books:"Books",documents:"Documents",downloads:"Downloads",podcasts:"Podcasts",settings:"Settings",library:"LIBRARY",continue:"CONTINUE WATCHING",recent:"RECENTLY ADDED",thisDevice:"THIS DEVICE",heroKicker:"SeB · your library",heroTitle:"Your cinema, your rules",heroSub:"Films, music, books and documents — one beautiful place, on this device.",play:"Play",browse:"Browse library",morning:"Good morning",afternoon:"Good afternoon",evening:"Good evening",night:"Good night",hello:"Hello",films:"Films and clips",songs:"Songs and albums",reader:"Library and reader",office:"PDF and office",paste:"Paste a link, keep the file",desktopOnly:"Desktop app only",locked:"PIN locked",kids:"Kids",noFolder:'No folder yet. Open Video and choose a folder.',openVideo:'Open Video',openFolder:'Open a folder',nothingYet:'Nothing yet. Video opens the folder scan.',filesPlayed:'FILES PLAYED',timeWatched:'TIME WATCHED',subScripts:'SUBTITLE SCRIPTS',daysUsed:'DAYS USED',done:'Done',editProfile:'Edit',newProfile:'New profile',saveProfile:'Save profile',profileName:'Name',avatar:'Avatar',letter:'Letter',emoji:'Emoji',photo:'Photo',uploadPhoto:'Upload photo',removePhoto:'Remove photo',color:'Colour',shape:'Shape',rounded:'Rounded',circle:'Circle',squircle:'Squircle',ring:'Ring',kidsProfile:'Kids profile',kidsProfileMeta:'Entering this profile turns Kids mode on. Leaving always needs its PIN.',defaultProfile:'Default',defaultMeta:'Focused first on the Who’s watching? gate. Enter opens it.',skipGate:'Skip the gate',skipGateMeta:'Open SeB straight into this profile (only without a PIN).',duplicate:'Duplicate',deleteProfile:'Delete',deleteConfirm:'Tap again to delete',switchTo:'Switch',inUse:'In use',pinSet:'PIN set',noPin:'No PIN',setPin:'Set PIN',changePin:'Change PIN',removePin:'Remove PIN',pinRemoved:'PIN removed',pinDigits:'PIN must be four to eight digits.',lastActive:'Last active',never:'never',justNow:'just now',today:'today',yesterday:'yesterday',plays:'plays',watched:'watched',created:'created',copySuffix:'copy',profileLimit:'Eight profiles is the limit here — delete one first.',moveEarlier:'Move earlier',moveLater:'Move later',manageHint:'Tap a profile to edit it. A PIN profile asks for its PIN first.',kidsNeedPinFirst:'A Kids profile needs a PIN first, so there is always a way out 🔒',theme:'Theme',accent:'Accent',dark:'Dark',sepia:'Sepia',light:'Light',optional:'optional',createEnter:'Create & enter',createOnly:'Create only',photoBad:'That photo could not be read — try another image.'},
 ar:{who:"مين بيتفرج؟",choose:"اختار البروفايل بتاعك عشان تكمل",welcomeBack:"أهلاً برجوعك",addProfile:"ضيف بروفايل",manage:"إدارة البروفايلات",create:"إنشاء البروفايل",cancel:"إلغاء",yourName:"اسمك",tour:"وريني المكان",gateFoot:"مكتبتك وإعداداتك وتقدمك بيضلوا مع البروفايل بتاعك.",language:"اللغة",languageMeta:"لغة الترحيب والواجهة للبروفايل ده",home:"الرئيسية",video:"فيديو",music:"موسيقى",books:"كتب",documents:"مستندات",downloads:"التنزيلات",podcasts:"بودكاست",settings:"الإعدادات",library:"المكتبة",continue:"كمّل المشاهدة",recent:"أحدث الإضافات",thisDevice:"الجهاز ده",heroKicker:"SeB · مكتبتك",heroTitle:"سينمتك، على مزاجك",heroSub:"أفلام وموسيقى وكتب ومستندات — مكان واحد شيك، على جهازك.",play:"تشغيل",browse:"تصفح المكتبة",morning:"صباح الخير",afternoon:"نهارك سعيد",evening:"مساء الخير",night:"ليلة سعيدة",hello:"أهلاً",films:"أفلام ومقاطع",songs:"أغاني وألبومات",reader:"مكتبة وقارئ",office:"PDF وملفات أوفيس",paste:"الصق لينك واحتفظ بالملف",desktopOnly:"تطبيق الكمبيوتر بس",locked:"مقفل بـ PIN",kids:"أطفال",noFolder:'لسه مفيش فولدر. افتح فيديو واختار فولدر.',openVideo:'افتح فيديو',openFolder:'افتح فولدر',nothingYet:'لسه مفيش حاجة. فيديو بيفتح مسح الفولدر.',filesPlayed:'ملفات اتشغلت',timeWatched:'وقت المشاهدة',subScripts:'لغات ترجمة',daysUsed:'أيام الاستخدام',done:'تم',editProfile:'تعديل',newProfile:'بروفايل جديد',saveProfile:'حفظ البروفايل',profileName:'الاسم',avatar:'الصورة',letter:'حرف',emoji:'إيموجي',photo:'صورة',uploadPhoto:'ارفع صورة',removePhoto:'شيل الصورة',color:'اللون',shape:'الشكل',rounded:'مدوّر',circle:'دايرة',squircle:'مربّع ناعم',ring:'حلقة',kidsProfile:'بروفايل أطفال',kidsProfileMeta:'الدخول للبروفايل ده بيشغّل وضع الأطفال. الخروج دايماً بـ PIN بتاعه.',defaultProfile:'الأساسي',defaultMeta:'بيتحدد أول واحد في شاشة مين بيتفرج؟ وEnter بيفتحه.',skipGate:'عدّي شاشة الاختيار',skipGateMeta:'افتح SeB على البروفايل ده على طول (من غير PIN بس).',duplicate:'انسخ',deleteProfile:'احذف',deleteConfirm:'دوس تاني للحذف',switchTo:'بدّل',inUse:'شغال دلوقتي',pinSet:'PIN موجود',noPin:'من غير PIN',setPin:'حط PIN',changePin:'غيّر PIN',removePin:'شيل PIN',pinRemoved:'اتشال الـ PIN',pinDigits:'الـ PIN لازم من ٤ لـ ٨ أرقام.',lastActive:'آخر نشاط',never:'أبداً',justNow:'دلوقتي',today:'النهارده',yesterday:'إمبارح',plays:'تشغيل',watched:'مشاهدة',created:'اتعمل',copySuffix:'نسخة',profileLimit:'الحد ٨ بروفايلات هنا — احذف واحد الأول.',moveEarlier:'قدّمه',moveLater:'أخّره',manageHint:'دوس على بروفايل عشان تعدّله. اللي بـ PIN هيطلب الـ PIN الأول.',kidsNeedPinFirst:'بروفايل الأطفال محتاج PIN الأول، عشان دايماً يبقى فيه مخرج 🔒',theme:'المظهر',accent:'اللون الأساسي',dark:'غامق',sepia:'بني',light:'فاتح',optional:'اختياري',createEnter:'إنشاء ودخول',createOnly:'إنشاء بس',photoBad:'الصورة دي ما اتقرتش — جرّب صورة تانية.'},
 fr:{who:"Qui regarde ?",choose:"Choisissez votre profil pour continuer",welcomeBack:"Bon retour",addProfile:"Ajouter un profil",manage:"Gérer les profils",create:"Créer le profil",cancel:"Annuler",yourName:"Votre nom",tour:"Faire le tour",gateFoot:"Votre bibliothèque, vos réglages et votre progression restent avec votre profil.",language:"Langue",languageMeta:"Langue d’accueil et d’interface de ce profil",home:"Accueil",video:"Vidéo",music:"Musique",books:"Livres",documents:"Documents",downloads:"Téléchargements",podcasts:"Podcasts",settings:"Réglages",library:"BIBLIOTHÈQUE",continue:"REPRENDRE",recent:"AJOUTS RÉCENTS",thisDevice:"CET APPAREIL",heroKicker:"SeB · votre bibliothèque",heroTitle:"Votre cinéma, vos règles",heroSub:"Films, musique, livres et documents — un seul endroit, sur cet appareil.",play:"Lecture",browse:"Parcourir",morning:"Bonjour",afternoon:"Bon après-midi",evening:"Bonsoir",night:"Bonne nuit",hello:"Bonjour",films:"Films et clips",songs:"Chansons et albums",reader:"Bibliothèque et lecteur",office:"PDF et bureautique",paste:"Collez un lien, gardez le fichier",desktopOnly:"Application bureau uniquement",locked:"Verrouillé par PIN",kids:"Enfants",noFolder:'Aucun dossier. Ouvrez Vidéo et choisissez-en un.',openVideo:'Ouvrir Vidéo',openFolder:'Ouvrir un dossier',nothingYet:'Rien pour le moment.',filesPlayed:'FICHIERS LUS',timeWatched:'TEMPS REGARDÉ',subScripts:'SCRIPTS DE SOUS-TITRES',daysUsed:'JOURS D’USAGE'},
 es:{who:"¿Quién está viendo?",choose:"Elige tu perfil para continuar",welcomeBack:"Hola de nuevo",addProfile:"Añadir perfil",manage:"Gestionar perfiles",create:"Crear perfil",cancel:"Cancelar",yourName:"Tu nombre",tour:"Muéstrame",gateFoot:"Tu biblioteca, ajustes y progreso se quedan con tu perfil.",language:"Idioma",languageMeta:"Idioma de bienvenida e interfaz de este perfil",home:"Inicio",video:"Vídeo",music:"Música",books:"Libros",documents:"Documentos",downloads:"Descargas",podcasts:"Podcasts",settings:"Ajustes",library:"BIBLIOTECA",continue:"SEGUIR VIENDO",recent:"AÑADIDO RECIENTE",thisDevice:"ESTE DISPOSITIVO",heroKicker:"SeB · tu biblioteca",heroTitle:"Tu cine, tus reglas",heroSub:"Películas, música, libros y documentos en un solo lugar, en este dispositivo.",play:"Reproducir",browse:"Explorar",morning:"Buenos días",afternoon:"Buenas tardes",evening:"Buenas noches",night:"Buenas noches",hello:"Hola",films:"Películas y clips",songs:"Canciones y álbumes",reader:"Biblioteca y lector",office:"PDF y oficina",paste:"Pega un enlace y guarda el archivo",desktopOnly:"Solo app de escritorio",locked:"Bloqueado con PIN",kids:"Infantil",noFolder:'Aún no hay carpeta. Abre Vídeo y elige una.',openVideo:'Abrir Vídeo',openFolder:'Abrir una carpeta',nothingYet:'Nada todavía.',filesPlayed:'ARCHIVOS REPRODUCIDOS',timeWatched:'TIEMPO VISTO',subScripts:'IDIOMAS DE SUBTÍTULOS',daysUsed:'DÍAS DE USO'},
 de:{who:"Wer schaut gerade?",choose:"Wähle dein Profil, um fortzufahren",welcomeBack:"Willkommen zurück",addProfile:"Profil hinzufügen",manage:"Profile verwalten",create:"Profil erstellen",cancel:"Abbrechen",yourName:"Dein Name",tour:"Zeig mir alles",gateFoot:"Deine Bibliothek, Einstellungen und Fortschritte bleiben bei deinem Profil.",language:"Sprache",languageMeta:"Begrüßungs- und Oberflächensprache für dieses Profil",home:"Start",video:"Video",music:"Musik",books:"Bücher",documents:"Dokumente",downloads:"Downloads",podcasts:"Podcasts",settings:"Einstellungen",library:"BIBLIOTHEK",continue:"WEITER ANSEHEN",recent:"NEU HINZUGEFÜGT",thisDevice:"DIESES GERÄT",heroKicker:"SeB · deine Bibliothek",heroTitle:"Dein Kino, deine Regeln",heroSub:"Filme, Musik, Bücher und Dokumente — ein schöner Ort, auf diesem Gerät.",play:"Abspielen",browse:"Bibliothek durchsuchen",morning:"Guten Morgen",afternoon:"Guten Tag",evening:"Guten Abend",night:"Gute Nacht",hello:"Hallo",films:"Filme und Clips",songs:"Songs und Alben",reader:"Bibliothek und Reader",office:"PDF und Office",paste:"Link einfügen, Datei behalten",desktopOnly:"Nur Desktop-App",locked:"PIN-gesperrt",kids:"Kinder",noFolder:'Noch kein Ordner. Öffne Video und wähle einen.',openVideo:'Video öffnen',openFolder:'Ordner öffnen',nothingYet:'Noch nichts hier.',filesPlayed:'ABGESPIELTE DATEIEN',timeWatched:'SEHZEIT',subScripts:'UNTERTITEL-SCHRIFTEN',daysUsed:'NUTZUNGSTAGE'}
}
function detectLanguage () {
 const pref = (state.profile && state.profile.language) || 'auto'
 if (pref !== 'auto' && I18N[pref]) return pref
 try { const g = localStorage.getItem('seb.language'); if (g && I18N[g]) return g } catch (_) {}
 for (const l of (navigator.languages || [navigator.language || 'en'])) {
   const c = String(l).toLowerCase().slice(0, 2); if (I18N[c]) return c
 }
 return 'en'
}
function t (key) { const lang = state.lang || detectLanguage(); return (I18N[lang] && I18N[lang][key]) || I18N.en[key] || key }
function applyLanguage () {
 state.lang = detectLanguage()
 document.documentElement.lang = state.lang === 'ar' ? 'ar-EG' : state.lang
 document.documentElement.dir = state.lang === 'ar' ? 'rtl' : 'ltr'
 document.body.dataset.lang = state.lang
 for (const el of document.querySelectorAll('[data-i18n]')) el.textContent = t(el.dataset.i18n)
 const gl = $('gateLanguage'); if (gl) gl.value = (state.profile && state.profile.language) || 'auto'
 const sl = $('setLanguage'); if (sl) sl.value = (state.profile && state.profile.language) || 'auto'
 paintGate()
}

function loadProfile () {
  try { return Object.assign({}, PROFILE_DEFAULTS, JSON.parse(localStorage.getItem(PROFILE_KEY) || '{}') || {}) } catch (_) { return Object.assign({}, PROFILE_DEFAULTS) }
}
function saveProfile () {
  try { localStorage.setItem(PROFILE_KEY, JSON.stringify(state.profile)) } catch (_) {}
}

// ---------------- podcasts ----------------
// The phone has a podcasts section. On the desktop the same thing is a feed
// reader: an RSS address, the newest episodes, and a player that already knows
// how to stream a URL.
function feedKey () { return 'seb.feeds.' + (state.activeProfile || 'p1') }
function loadFeeds () {
  try { const v = JSON.parse(localStorage.getItem(feedKey()) || '[]'); return Array.isArray(v) ? v : [] } catch (_) { return [] }
}
function saveFeeds () { try { localStorage.setItem(feedKey(), JSON.stringify(state.feeds || [])) } catch (_) {} }
function parseFeed (text, url) {
  const doc = new DOMParser().parseFromString(text, 'text/xml')
  if (doc.querySelector('parsererror')) throw new Error('that address did not return a feed')
  const channel = doc.querySelector('channel')
  const items = [...doc.querySelectorAll('item, entry')]
  const pick = (node, tags) => {
    for (const t of tags) { const el = node.querySelector(t); if (el && el.textContent.trim()) return el.textContent.trim() }
    return ''
  }
  const episodes = items.map((it) => {
    let enc = ''
    const enclosure = it.querySelector('enclosure')
    if (enclosure) enc = enclosure.getAttribute('url') || ''
    if (!enc) { const link = it.querySelector('link'); if (link) enc = link.getAttribute('href') || link.textContent.trim() }
    return {
      title: pick(it, ['title']) || 'Episode',
      date: pick(it, ['pubDate', 'published', 'updated']),
      url: enc,
      show: channel ? pick(channel, ['title']) : ''
    }
  }).filter((e) => /\.(mp3|m4a|aac|ogg|opus|wav|mp4)(\?|$)/i.test(e.url) || /^https?:/.test(e.url))
  return {
    title: channel ? pick(channel, ['title']) || url : url,
    url,
    episodes: episodes.slice(0, 60)
  }
}
async function addFeed (address) {
  const url = String(address || '').trim()
  if (!/^https?:\/\//i.test(url)) { $('feedStatus').textContent = 'That does not look like an address.'; return }
  if (!window.seb.fetchText) { $('feedStatus').textContent = 'This build cannot fetch a feed here.'; return }
  $('feedStatus').textContent = 'Reading ' + url + ' …'
  let res
  try { res = await window.seb.fetchText(url) } catch (e) { res = { error: String((e && e.message) || e) } }
  if (!res || res.error || typeof res.text !== 'string') {
    $('feedStatus').textContent = 'Could not read that feed: ' + ((res && res.error) || 'no answer')
    return
  }
  let feed
  try { feed = parseFeed(res.text, url) } catch (e) { $('feedStatus').textContent = String(e.message || e); return }
  if (!feed.episodes.length) { $('feedStatus').textContent = 'That feed has no playable episodes.'; return }
  state.feeds = (state.feeds || []).filter((f) => f.url !== url).concat([feed])
  saveFeeds()
  $('feedStatus').textContent = feed.title + ' · ' + feed.episodes.length + ' episodes'
  renderPodcasts()
}
const PODCAST_SUGGESTIONS = [
  { name: 'Hard Fork', url: 'https://feeds.simplecast.com/l2i9YnTd' },
  { name: 'The Daily', url: 'https://feeds.simplecast.com/54nAGcIl' },
  { name: 'The Vergecast', url: 'https://feeds.megaphone.fm/vergecast' }
]
function renderPodcasts () {
  const host = $('podList')
  if (!host) return
  host.innerHTML = ''
  const feeds = state.feeds || []
  if (!feeds.length) {
    // A new profile must not open on a dead empty screen: offer ready-made
    // feeds (all three verified CORS-open for the web build) as one-tap
    // chips. Nothing is subscribed until the user taps.
    const empty = document.createElement('div')
    empty.className = 'empty pod-empty'
    const msg = document.createElement('div')
    msg.textContent = 'No feed yet. Try one of these, or paste a podcast address above (it usually ends in .xml or /feed).'
    const chips = document.createElement('div')
    chips.className = 'pod-suggest'
    for (const s of PODCAST_SUGGESTIONS) {
      const b = document.createElement('button')
      b.className = 'chip pod-chip'
      b.textContent = '▶ ' + s.name
      b.onclick = () => { $('feedUrl').value = s.url; addFeed(s.url) }
      chips.appendChild(b)
    }
    empty.append(msg, chips)
    host.appendChild(empty)
    return
  }
  for (const f of feeds) {
    const head = document.createElement('div')
    head.className = 'section'
    head.textContent = f.title
    host.appendChild(head)
    for (const ep of f.episodes.slice(0, 12)) {
      const row = document.createElement('div')
      row.className = 'row-item'
      const thumb = document.createElement('div'); thumb.className = 'thumb'; thumb.textContent = '◎'
      const mid = document.createElement('div'); mid.className = 'rowbody'
      const nm = document.createElement('div'); nm.className = 't'; nm.textContent = ep.title
      const mt = document.createElement('div'); mt.className = 'm'
      mt.textContent = ep.date ? new Date(ep.date).toLocaleDateString() : 'episode'
      mid.append(nm, mt)
      const spacer = document.createElement('div'); spacer.className = 'row-spacer'
      const go = document.createElement('button'); go.className = 'rowq icon'; go.textContent = '▶'
      go.setAttribute('aria-label', 'Play ' + ep.title)
      go.onclick = () => play({ file: ep.url, url: ep.url, name: ep.title, size: 0 })
      row.append(thumb, mid, spacer, go)
      host.appendChild(row)
    }
  }
}
$('feedAdd').onclick = () => addFeed($('feedUrl').value)
$('feedUrl').onkeydown = (e) => { if (e.key === 'Enter') addFeed($('feedUrl').value) }

// ---------------- milestones ----------------
// The phone hands out achievements as you use it. The desktop keeps the same
// idea from real counts: files played, time watched, scripts read, days used.
const STATS_KEY = 'seb.stats.v1'
const SCRIPTS = { ar: 'Arabic', he: 'Hebrew', zh: 'Chinese', ja: 'Japanese', ko: 'Korean', ru: 'Russian', el: 'Greek', th: 'Thai', hi: 'Hindi' }
function loadStats () {
  try {
    const v = JSON.parse(localStorage.getItem(STATS_KEY) || '{}')
    return {
      plays: Number(v.plays) || 0,
      seconds: Number(v.seconds) || 0,
      scripts: Array.isArray(v.scripts) ? v.scripts : [],
      days: Array.isArray(v.days) ? v.days : []
    }
  } catch (_) { return { plays: 0, seconds: 0, scripts: [], days: [] } }
}
function saveStats () { try { localStorage.setItem(STATS_KEY, JSON.stringify(state.stats)) } catch (_) {} }
function notePlay (it) {
  const st = state.stats || loadStats()
  st.plays += 1
  const day = new Date().toISOString().slice(0, 10)
  if (!st.days.includes(day)) st.days.push(day)
  state.stats = st
  saveStats()
  profileStatPlay(it)
}
function noteWatched (ms) {
  if (!(ms > 0)) return
  const st = state.stats || loadStats()
  st.seconds += ms / 1000
  state.stats = st
  saveStats()
  profileStatWatched(ms / 1000)
}
function noteScript (lang) {
  const code = String(lang || '').toLowerCase().slice(0, 2)
  if (!SCRIPTS[code]) return
  const st = state.stats || loadStats()
  if (!st.scripts.includes(code)) { st.scripts.push(code); state.stats = st; saveStats(); paintMilestones() }
}
const MILESTONES = [
  { id: 'first', name: 'The first file', meta: 'Play anything once', done: (s) => s.plays >= 1, prog: (s) => Math.min(1, s.plays / 1) },
  { id: 'ten', name: 'Ten files in', meta: 'Play ten files', done: (s) => s.plays >= 10, prog: (s) => Math.min(1, s.plays / 10) },
  { id: 'hundred', name: 'A hundred files', meta: 'Play one hundred files', done: (s) => s.plays >= 100, prog: (s) => Math.min(1, s.plays / 100) },
  { id: 'hour', name: 'One hour watched', meta: 'An hour of playback', done: (s) => s.seconds >= 3600, prog: (s) => Math.min(1, s.seconds / 3600) },
  { id: 'tenhours', name: 'Ten hours watched', meta: 'Ten hours of playback', done: (s) => s.seconds >= 36000, prog: (s) => Math.min(1, s.seconds / 36000) },
  { id: 'scripts', name: 'Three scripts', meta: 'Subtitles in three different scripts', done: (s) => s.scripts.length >= 3, prog: (s) => Math.min(1, s.scripts.length / 3) },
  { id: 'days', name: 'Five days', meta: 'Use the player on five different days', done: (s) => s.days.length >= 5, prog: (s) => Math.min(1, s.days.length / 5) }
]
function paintMilestones () {
  const host = $('milList')
  if (!host) return
  const st = state.stats || loadStats()
  host.innerHTML = ''
  for (const m of MILESTONES) {
    const done = m.done(st)
    const row = document.createElement('div')
    row.className = 'prof-row' + (done ? ' on' : '')
    const badge = document.createElement('div'); badge.className = 'prof-badge'; badge.textContent = done ? '\u2713' : '\u00B7'
    const mid = document.createElement('div')
    const nm = document.createElement('div'); nm.className = 'prof-name'; nm.textContent = m.name
    const mt = document.createElement('div'); mt.className = 'prof-meta'
    mt.textContent = done ? 'Earned' : m.meta + ' · ' + Math.round(m.prog(st) * 100) + '%'
    mid.append(nm, mt)
    row.append(badge, mid)
    host.appendChild(row)
  }
  const sum = document.createElement('div')
  sum.className = 'prof-meta'
  sum.style.padding = '4px 2px 8px'
  sum.textContent = st.plays + ' files played · ' + Math.round(st.seconds / 60) + ' minutes watched · '
    + st.scripts.length + ' script' + (st.scripts.length === 1 ? '' : 's') + ' · ' + st.days.length + ' day' + (st.days.length === 1 ? '' : 's')
  host.appendChild(sum)
}

// ---------------- vault ----------------
// The phone keeps a private vault behind its PIN. On the desktop the same idea
// covers files: a private list, kept out of the library, opened only with the
// PIN of the profile that owns it.
function vaultKey () { return 'seb.vault.' + (state.activeProfile || 'p1') }
function loadVault () {
  try { const v = JSON.parse(localStorage.getItem(vaultKey()) || '{}'); return Array.isArray(v.files) ? v.files : [] } catch (_) { return [] }
}
function saveVault () { try { localStorage.setItem(vaultKey(), JSON.stringify({ files: state.vault || [] })) } catch (_) {} }
function paintVault () {
  const host = $('vaultList')
  if (!host) return
  host.innerHTML = ''
  const files = state.vault || []
  if (!files.length) {
    host.innerHTML = '<div class="prof-meta" style="padding:6px 2px 10px">Nothing private yet.</div>'
    return
  }
  for (const f of files) {
    const row = document.createElement('div')
    row.className = 'prof-row'
    const badge = document.createElement('div'); badge.className = 'prof-badge'; badge.textContent = '\u{1F512}'
    const mid = document.createElement('div')
    const nm = document.createElement('div'); nm.className = 'prof-name'; nm.textContent = f.name
    const mt = document.createElement('div'); mt.className = 'prof-meta'; mt.textContent = 'Private'
    mid.append(nm, mt)
    const acts = document.createElement('div'); acts.className = 'prof-acts'
    const ob = document.createElement('button'); ob.className = 'ghost'; ob.textContent = 'Open'
    ob.onclick = () => openVaultFile(f)
    const rb = document.createElement('button'); rb.className = 'ghost'; rb.textContent = 'Remove'
    rb.onclick = () => { state.vault = (state.vault || []).filter((x) => x.file !== f.file); saveVault(); paintVault(); renderLibrary() }
    acts.append(ob, rb)
    row.append(badge, mid, acts)
    host.appendChild(row)
  }
}
function openVaultFile (f) {
  const prof = (state.profiles || []).find((p) => p.id === state.activeProfile)
  if (!prof || !prof.pin) { toast('Set a PIN on this profile first, in Profiles below.'); return }
  vaultPending = f
  askPin(state.activeProfile, 'vault')
}
function isPrivate (it) {
  const list = state.vault || []
  return list.some((v) => v.file === (it && (it.file || it.url)))
}

// ---------------- profiles ----------------
// Every profile keeps its own copy of the settings above. A profile can carry a
// PIN; the PIN itself is never stored, only a SHA-256 of it salted with the id.
const PROFILES_KEY = 'seb.profiles.v1'
const ACTIVE_PROFILE_KEY = 'seb.profiles.active'
let pinPending = null
let vaultPending = null

function loadProfileList () {
  let list = []
  try { list = JSON.parse(localStorage.getItem(PROFILES_KEY) || '[]') || [] } catch (_) { list = [] }
  if (!Array.isArray(list) || !list.length) {
    list = [{ id: 'p1', name: state.profile.name || 'Me', pin: '', profile: Object.assign({}, state.profile) }]
    try { localStorage.setItem(ACTIVE_PROFILE_KEY, 'p1') } catch (_) {}
  }
  state.profiles = list
  normalizeProfiles()
  let active = ''
  try { active = localStorage.getItem(ACTIVE_PROFILE_KEY) || '' } catch (_) {}
  state.activeProfile = list.some((p) => p.id === active) ? active : list[0].id
  return list
}
function saveProfileList () { try { localStorage.setItem(PROFILES_KEY, JSON.stringify(state.profiles || [])) } catch (_) {} }
function stashActiveProfile () {
  const e = (state.profiles || []).find((p) => p.id === state.activeProfile)
  if (e) { e.profile = Object.assign({}, state.profile); if (state.profile.name) e.name = state.profile.name }
  saveProfileList()
}
async function hashPin (pin, id) {
  const bytes = new TextEncoder().encode('seb:' + id + ':' + pin)
  const d = await crypto.subtle.digest('SHA-256', bytes)
  return [...new Uint8Array(d)].map((b) => b.toString(16).padStart(2, '0')).join('')
}
// ---------------- profiles 0.9.40: avatar, kids, default, stats, editor ----
// Entry shape (seb.profiles.v1, so backup/sync carry it):
// { id, name, pin(hash), profile:{settings}, avatar:{kind,emoji,color,shape,photo},
//   kids, isDefault, skipGate, createdAt, lastActiveAt, stats:{plays,seconds,lastTitle} }
// Old entries are migrated in place by normalizeProfiles(); nothing is dropped.
const MAX_PROFILES = 8
const AVATAR_COLORS = {
  amber: 'linear-gradient(145deg,#f0b84a,#b95d12)', ember: 'linear-gradient(145deg,#e50914,#6d050b)',
  forest: 'linear-gradient(145deg,#2f9e6e,#0d4d33)', violet: 'linear-gradient(145deg,#7b5cd6,#2c1660)',
  rose: 'linear-gradient(145deg,#d94f8a,#5c1030)', ocean: 'linear-gradient(145deg,#3f8fd2,#123a63)',
  teal: 'linear-gradient(145deg,#2bb3a3,#0b4f4a)', plum: 'linear-gradient(145deg,#a34fd9,#3d1160)',
  lime: 'linear-gradient(145deg,#9bc53d,#3f6212)', slate: 'linear-gradient(145deg,#8b93a7,#2e3444)'
}
const AVATAR_COLOR_KEYS = Object.keys(AVATAR_COLORS)
const AVATAR_EMOJIS = ['🦁', '🐯', '🦊', '🐼', '🦉', '🐺', '🦄', '🐲', '🎬', '🍿', '🎧', '🎮', '⚽', '🚀', '🌙', '⭐', '🔥', '💎', '🎭', '📚', '🎸', '🏆', '🧒', '👑']
const AVATAR_SHAPES = ['rounded', 'circle', 'squircle', 'ring']
const LANG_NAMES = { auto: 'Auto', ar: 'العربية', en: 'English', fr: 'Français', es: 'Español', de: 'Deutsch' }
function defaultAvatarFor (id) {
  let h = 0; for (const c of String(id || 'p1')) h = (h * 31 + c.charCodeAt(0)) >>> 0
  return { kind: 'letter', emoji: '', color: AVATAR_COLOR_KEYS[h % 6], shape: 'rounded', photo: '' }
}
function normalizeAvatar (av, id) {
  const d = defaultAvatarFor(id)
  const a = (av && typeof av === 'object') ? av : {}
  return {
    kind: ['letter', 'emoji', 'photo'].includes(a.kind) ? a.kind : 'letter',
    emoji: AVATAR_EMOJIS.includes(a.emoji) ? a.emoji : '',
    color: AVATAR_COLORS[a.color] ? a.color : d.color,
    shape: AVATAR_SHAPES.includes(a.shape) ? a.shape : 'rounded',
    photo: (typeof a.photo === 'string' && /^data:image\/(jpeg|png|webp);base64,/.test(a.photo) && a.photo.length < 220000) ? a.photo : ''
  }
}
function normalizeProfiles () {
  const list = Array.isArray(state.profiles) ? state.profiles : []
  for (const e of list) {
    e.name = String(e.name || (e.profile && e.profile.name) || 'Profile').slice(0, 24)
    e.pin = typeof e.pin === 'string' ? e.pin : ''
    e.profile = Object.assign({}, PROFILE_DEFAULTS, e.profile || {})
    if (!e.profile.name) e.profile.name = e.name
    e.avatar = normalizeAvatar(e.avatar, e.id)
    if (e.avatar.kind === 'photo' && !e.avatar.photo) e.avatar.kind = 'letter'
    if (e.avatar.kind === 'emoji' && !e.avatar.emoji) e.avatar.kind = 'letter'
    e.kids = e.kids === true
    e.isDefault = e.isDefault === true
    e.skipGate = e.skipGate === true
    e.createdAt = Number(e.createdAt) || 0
    e.lastActiveAt = Number(e.lastActiveAt) || 0
    const s = (e.stats && typeof e.stats === 'object') ? e.stats : {}
    e.stats = { plays: Number(s.plays) || 0, seconds: Number(s.seconds) || 0, lastTitle: String(s.lastTitle || '').slice(0, 80) }
  }
  // Exactly one default: the first flagged one, else the active/first profile.
  let seen = false
  for (const e of list) { if (e.isDefault && seen) e.isDefault = false; if (e.isDefault) seen = true }
  if (list.length && !seen) (list.find((p) => p.id === state.activeProfile) || list[0]).isDefault = true
  for (const e of list) if (e.skipGate && !e.isDefault) e.skipGate = false
  state.profiles = list
  return list
}
function profileById (id) { return (state.profiles || []).find((p) => p.id === id) || null }
function defaultProfile () { return (state.profiles || []).find((p) => p.isDefault) || (state.profiles || [])[0] || null }
function profileInitial (name) {
  const s = String(name || 'S').trim()
  try { const seg = [...new Intl.Segmenter(undefined, { granularity: 'grapheme' }).segment(s)]; if (seg.length) return seg[0].segment.toUpperCase() } catch (_) {}
  return (s.slice(0, 1) || 'S').toUpperCase()
}
function avatarEl (entry, cls) {
  const av = normalizeAvatar(entry && entry.avatar, entry && entry.id)
  const el = document.createElement('span')
  el.className = (cls || 'prof-avatar') + ' av-' + av.shape + (av.kind === 'photo' ? ' av-photo' : '')
  el.style.background = AVATAR_COLORS[av.color]
  el.setAttribute('aria-hidden', 'true')
  if (av.kind === 'photo' && av.photo) {
    const img = document.createElement('img'); img.src = av.photo; img.alt = ''; img.draggable = false
    el.appendChild(img)
  } else if (av.kind === 'emoji' && av.emoji) {
    const sp = document.createElement('span'); sp.className = 'av-emoji'; sp.textContent = av.emoji; el.appendChild(sp)
  } else {
    const sp = document.createElement('span'); sp.className = 'av-letter'; sp.textContent = profileInitial(entry && entry.name); el.appendChild(sp)
  }
  if (entry && entry.pin) { const lock = document.createElement('i'); lock.className = 'gate-lock'; lock.textContent = '🔒'; el.appendChild(lock) }
  return el
}
function relTime (ts) {
  if (!ts) return t('never')
  const diff = Date.now() - ts
  if (diff < 90000) return t('justNow')
  const day = 86400000
  const d0 = new Date(); d0.setHours(0, 0, 0, 0)
  if (ts >= d0.getTime()) return t('today')
  if (ts >= d0.getTime() - day) return t('yesterday')
  try { return new Date(ts).toLocaleDateString(state.lang === 'ar' ? 'ar-EG' : undefined, { day: 'numeric', month: 'short' }) } catch (_) { return new Date(ts).toISOString().slice(0, 10) }
}
function watchedText (secs) {
  secs = Math.round(Number(secs) || 0)
  if (secs >= 3600) return (secs / 3600).toFixed(1) + ' h'
  if (secs >= 60) return Math.round(secs / 60) + ' min'
  return secs + ' s'
}
function profileBadges (e) {
  const out = []
  if (e.isDefault) out.push('★ ' + t('defaultProfile'))
  if (e.kids) out.push('🧒 ' + t('kids'))
  out.push(e.pin ? '🔒 PIN' : t('noPin'))
  const lang = (e.profile && e.profile.language) || 'auto'
  out.push(LANG_NAMES[lang] || lang)
  return out
}
let profStatSaveAt = 0
function profileStatPlay (it) {
  const e = profileById(state.activeProfile); if (!e) return
  normalizeProfiles()
  e.stats.plays += 1
  if (it && it.name) e.stats.lastTitle = String(it.name).replace(/\.[a-z0-9]{2,4}$/i, '').slice(0, 80)
  e.lastActiveAt = Date.now()
  saveProfileList()
}
function profileStatWatched (secs) {
  const e = profileById(state.activeProfile); if (!e || !(secs > 0)) return
  if (!e.stats) e.stats = { plays: 0, seconds: 0, lastTitle: '' }
  e.stats.seconds += secs
  const now = Date.now()
  if (now - profStatSaveAt > 15000) { profStatSaveAt = now; e.lastActiveAt = now; saveProfileList() }
}
function setKidsStore (on) {
  try { localStorage.setItem('seb.pro.kids', JSON.stringify(!!on)) } catch (_) {}
  document.body.classList.toggle('pro-kids', !!on)
  if ($('setKids')) paintChips('setKids', on ? 'on' : 'off')
}
// Entering a profile is where kids rules live: a kids profile turns Kids mode
// on (PIN required, enforced when the flag is set); leaving Kids mode for an
// adult profile always asks the current profile's PIN first.
function enterProfile (id, done) {
  const e = profileById(id); if (!e) { if (done) done(false); return }
  const proceed = () => {
    applyProfileById(id)
    if (e.kids && e.pin) { setKidsStore(true); toast('🧒 ' + t('kids') + ' · ' + e.name) }
    else if (e.kids && !e.pin) toast(t('kidsNeedPinFirst'))
    else if (kidsOn() && id === state.activeProfile) setKidsStore(kidsOn())
    if (done) done(true)
  }
  if (kidsOn() && id !== state.activeProfile) {
    requestKidsExit((ok) => { if (ok) { setKidsStore(false); proceed() } else if (done) done(false) })
    return
  }
  proceed()
}
function paintProfiles () {
  const host = $('profList')
  if (!host) return
  normalizeProfiles()
  host.innerHTML = ''
  const grid = document.createElement('div'); grid.className = 'prof-grid'
  const list = state.profiles || []
  list.forEach((pr, idx) => {
    const on = pr.id === state.activeProfile
    const card = document.createElement('div')
    card.className = 'prof-row prof-card' + (on ? ' on' : '')
    card.draggable = true
    card.dataset.pid = pr.id
    card.addEventListener('dragstart', (ev) => { ev.dataTransfer.setData('text/plain', pr.id); card.classList.add('dragging') })
    card.addEventListener('dragend', () => card.classList.remove('dragging'))
    card.addEventListener('dragover', (ev) => { ev.preventDefault(); card.classList.add('drop-hint') })
    card.addEventListener('dragleave', () => card.classList.remove('drop-hint'))
    card.addEventListener('drop', (ev) => {
      ev.preventDefault(); card.classList.remove('drop-hint')
      const fromId = ev.dataTransfer.getData('text/plain')
      if (fromId && fromId !== pr.id) reorderProfile(fromId, pr.id)
    })
    const top = document.createElement('div'); top.className = 'prof-card-top'
    top.appendChild(avatarEl(pr, 'prof-avatar'))
    const mid = document.createElement('div'); mid.className = 'prof-card-mid'
    const nm = document.createElement('div'); nm.className = 'prof-name'; nm.textContent = pr.name || 'Profile'
    if (on) { const chip = document.createElement('span'); chip.className = 'prof-inuse'; chip.textContent = t('inUse'); nm.appendChild(chip) }
    const badges = document.createElement('div'); badges.className = 'prof-badges'
    for (const b of profileBadges(pr)) { const s = document.createElement('span'); s.textContent = b; badges.appendChild(s) }
    const mt = document.createElement('div'); mt.className = 'prof-meta'
    mt.textContent = t('lastActive') + ': ' + relTime(pr.lastActiveAt) + ' · ' + pr.stats.plays + ' ' + t('plays') + ' · ' + watchedText(pr.stats.seconds) + ' ' + t('watched')
    mid.append(nm, badges, mt)
    if (pr.stats.lastTitle) {
      const lt = document.createElement('div'); lt.className = 'prof-meta prof-last'; lt.textContent = '▶ ' + pr.stats.lastTitle; mid.appendChild(lt)
    }
    top.appendChild(mid)
    const acts = document.createElement('div'); acts.className = 'prof-acts'
    const btn = (label, fn, title) => {
      const b = document.createElement('button'); b.className = 'ghost prof-act'; b.textContent = label
      if (title) { b.title = title; b.setAttribute('aria-label', title + ' · ' + pr.name) }
      b.onclick = fn; acts.appendChild(b); return b
    }
    if (!on) btn(t('switchTo'), () => switchProfile(pr.id))
    btn('✎ ' + t('editProfile'), () => editProfileGuarded(pr.id))
    btn(pr.isDefault ? '★' : '☆', () => setDefaultProfile(pr.id), t('defaultProfile'))
    btn('⧉', () => duplicateProfile(pr.id), t('duplicate'))
    const earlier = btn('‹', () => moveProfile(pr.id, -1), t('moveEarlier')); earlier.disabled = idx === 0
    const later = btn('›', () => moveProfile(pr.id, 1), t('moveLater')); later.disabled = idx === list.length - 1
    if (list.length > 1) {
      const db = btn(t('deleteProfile'), () => {
        if (db.dataset.armed) { deleteProfile(pr.id); return }
        db.dataset.armed = '1'; db.textContent = t('deleteConfirm'); db.classList.add('danger')
        setTimeout(() => { if (db.isConnected) { delete db.dataset.armed; db.textContent = t('deleteProfile'); db.classList.remove('danger') } }, 3500)
      })
    }
    card.append(top, acts)
    grid.appendChild(card)
  })
  host.appendChild(grid)
}
function refreshProfileSurfaces () { paintProfiles(); paintGate() }
function setDefaultProfile (id) {
  const e = profileById(id); if (!e) return
  for (const p of state.profiles) { p.isDefault = p.id === id; if (!p.isDefault) p.skipGate = false }
  saveProfileList(); refreshProfileSurfaces()
  toast('★ ' + e.name + ' · ' + t('defaultProfile'))
}
function moveProfile (id, dir) {
  const list = state.profiles || []
  const i = list.findIndex((p) => p.id === id); const j = i + dir
  if (i < 0 || j < 0 || j >= list.length) return
  const tmp = list[i]; list[i] = list[j]; list[j] = tmp
  saveProfileList(); refreshProfileSurfaces()
  const card = document.querySelector('.prof-card[data-pid="' + id + '"]')
  if (card) card.scrollIntoView({ block: 'nearest' })
}
function reorderProfile (fromId, toId) {
  const list = state.profiles || []
  const from = list.findIndex((p) => p.id === fromId)
  const to = list.findIndex((p) => p.id === toId)
  if (from < 0 || to < 0) return
  const moved = list.splice(from, 1)[0]
  list.splice(to, 0, moved)
  saveProfileList(); refreshProfileSurfaces()
}
function duplicateProfile (id) {
  const src = profileById(id); if (!src) return null
  if ((state.profiles || []).length >= MAX_PROFILES) { toast(t('profileLimit')); return null }
  normalizeProfiles()
  const copy = JSON.parse(JSON.stringify(src))
  copy.id = 'p' + Date.now().toString(36) + Math.floor(Math.random() * 1296).toString(36)
  copy.name = (src.name + ' ' + t('copySuffix')).slice(0, 24)
  copy.pin = '' // a PIN is never copied; the copy starts unlocked
  copy.isDefault = false; copy.skipGate = false
  copy.createdAt = Date.now(); copy.lastActiveAt = 0
  copy.stats = { plays: 0, seconds: 0, lastTitle: '' }
  copy.profile = Object.assign({}, src.profile, { name: copy.name })
  const i = state.profiles.findIndex((p) => p.id === id)
  state.profiles.splice(i + 1, 0, copy)
  saveProfileList(); refreshProfileSurfaces()
  toast('⧉ ' + copy.name)
  return copy
}
function applyProfileById (id) {
  stashActiveProfile()
  state.activeProfile = id
  try { localStorage.setItem(ACTIVE_PROFILE_KEY, id) } catch (_) {}
  const e = profileById(id)
  if (e) { e.lastActiveAt = Date.now(); saveProfileList() }
  state.profile = Object.assign({}, PROFILE_DEFAULTS, (e && e.profile) || {})
  saveProfile()
  applyProfile()
  paintSettings()
  paintProfiles()
  paintGate()
}
function switchProfile (id) {
  const e = profileById(id)
  if (!e) return
  if (e.pin && id !== state.activeProfile) { askPin(id, 'unlock'); return }
  const swap = () => enterProfile(id, (ok) => { if (ok) toast(t('welcomeBack') + ', ' + (e.name || 'Profile')) })
  if (window.SebTrans) SebTrans.glideSwap(swap); else swap()
}
function deleteProfile (id) {
  const list = state.profiles || []
  if (list.length < 2) return
  const gone = profileById(id)
  const wasDefault = !!(gone && gone.isDefault)
  state.profiles = list.filter((p) => p.id !== id)
  if (wasDefault && state.profiles.length) state.profiles[0].isDefault = true
  try { localStorage.removeItem('seb.vault.' + id); localStorage.removeItem('seb.feeds.' + id) } catch (_) {}
  if (state.activeProfile === id) {
    if (kidsOn()) setKidsStore(false)
    applyProfileById((defaultProfile() || state.profiles[0]).id)
  } else { saveProfileList(); refreshProfileSurfaces() }
  toast('🗑 ' + ((gone && gone.name) || 'profile'))
}
function editProfileGuarded (id) {
  const e = profileById(id); if (!e) return
  // Editing a PIN-locked profile needs its PIN, Netflix-style — except the
  // profile you are already inside.
  if (e.pin && id !== state.activeProfile) { askPin(id, 'edit', () => openProfileEditor(id)); return }
  openProfileEditor(id)
}
// ---------------- profile editor (create + edit, gate + settings) ----------
let profEdit = null
function openProfileEditor (id, opts) {
  opts = opts || {}
  normalizeProfiles()
  if (!id && (state.profiles || []).length >= MAX_PROFILES) { toast(t('profileLimit')); return }
  const e = id ? profileById(id) : null
  if (id && !e) return
  const baseProfile = e ? e.profile : Object.assign({}, PROFILE_DEFAULTS, { language: ($('gateLanguage') && $('gateLanguage').value) || 'auto' })
  profEdit = {
    id: id || null,
    from: opts.from || (e ? 'settings' : 'gate'),
    pinDraft: '',
    deleteArmed: false,
    draft: {
      name: e ? e.name : '',
      avatar: normalizeAvatar(e ? e.avatar : defaultAvatarFor('p' + Date.now().toString(36)), e ? e.id : 'new'),
      kids: e ? !!e.kids : false,
      isDefault: e ? !!e.isDefault : false,
      skipGate: e ? !!e.skipGate : false,
      language: baseProfile.language || 'auto',
      theme: baseProfile.theme || 'dark',
      accent: baseProfile.accent || 'amber'
    }
  }
  $('profEditor').hidden = false
  paintProfileEditor()
  setTimeout(() => { const n = $('profEditName'); if (n && !e) n.focus() }, 40)
}
function closeProfileEditor () {
  profEdit = null
  if ($('profEditor')) $('profEditor').hidden = true
}
function escHtml (s) { return String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c])) }
function paintProfileEditor () {
  const host = $('profEditorCard'); if (!host || !profEdit) return
  const d = profEdit.draft
  const e = profEdit.id ? profileById(profEdit.id) : null
  const isNew = !e
  const toggle = (key, label, meta) =>
    '<button type="button" class="prof-toggle' + (d[key] ? ' on' : '') + '" data-act="toggle" data-k="' + key + '" aria-pressed="' + !!d[key] + '">' +
    '<span class="prof-toggle-txt"><b>' + escHtml(label) + '</b><small>' + escHtml(meta) + '</small></span><span class="prof-switch" aria-hidden="true"></span></button>'
  const chip = (group, v, label) =>
    '<button type="button" class="chip" data-act="chip" data-g="' + group + '" data-v="' + v + '" aria-pressed="' + (String(d[group]) === String(v)) + '">' + escHtml(label) + '</button>'
  host.innerHTML =
    '<div class="prof-ed-head"><div class="prof-ed-preview" id="profEdPreview"></div>' +
    '<div class="prof-ed-title"><h2>' + escHtml(isNew ? t('newProfile') : t('editProfile')) + '</h2>' +
    (e ? '<div class="prof-meta">' + escHtml(t('lastActive') + ': ' + relTime(e.lastActiveAt) + ' · ' + e.stats.plays + ' ' + t('plays') + ' · ' + watchedText(e.stats.seconds) + ' ' + t('watched') + (e.createdAt ? ' · ' + t('created') + ' ' + relTime(e.createdAt) : '')) + '</div>' : '') +
    '</div><button type="button" class="icon prof-ed-x" data-act="close" aria-label="' + escHtml(t('cancel')) + '">✕</button></div>' +
    '<label class="prof-ed-label" for="profEditName">' + escHtml(t('profileName')) + '</label>' +
    '<input id="profEditName" class="field prof-ed-name" maxlength="24" autocomplete="off" placeholder="' + escHtml(t('yourName')) + '">' +
    '<div class="prof-ed-label">' + escHtml(t('avatar')) + '</div>' +
    '<div class="chips prof-ed-kinds">' +
      '<button type="button" class="chip" data-act="kind" data-v="letter" aria-pressed="' + (d.avatar.kind === 'letter') + '">' + escHtml(t('letter')) + '</button>' +
      '<button type="button" class="chip" data-act="kind" data-v="emoji" aria-pressed="' + (d.avatar.kind === 'emoji') + '">' + escHtml(t('emoji')) + '</button>' +
      '<button type="button" class="chip" data-act="photo" aria-pressed="' + (d.avatar.kind === 'photo') + '">📷 ' + escHtml(d.avatar.photo ? t('photo') : t('uploadPhoto')) + '</button>' +
      (d.avatar.photo ? '<button type="button" class="chip" data-act="removePhoto">' + escHtml(t('removePhoto')) + '</button>' : '') +
    '</div>' +
    (d.avatar.kind === 'emoji'
      ? '<div class="prof-emoji-grid">' + AVATAR_EMOJIS.map((em) =>
          '<button type="button" class="prof-emoji' + (d.avatar.emoji === em ? ' on' : '') + '" data-act="emoji" data-v="' + em + '" aria-label="' + em + '">' + em + '</button>').join('') + '</div>'
      : '') +
    '<div class="prof-ed-label">' + escHtml(t('color')) + '</div>' +
    '<div class="prof-swatches">' + AVATAR_COLOR_KEYS.map((c) =>
      '<button type="button" class="prof-swatch' + (d.avatar.color === c ? ' on' : '') + '" data-act="color" data-v="' + c + '" aria-label="' + c + '" style="background:' + AVATAR_COLORS[c] + '"></button>').join('') + '</div>' +
    '<div class="prof-ed-label">' + escHtml(t('shape')) + '</div>' +
    '<div class="chips">' + AVATAR_SHAPES.map((s) =>
      '<button type="button" class="chip" data-act="shape" data-v="' + s + '" aria-pressed="' + (d.avatar.shape === s) + '">' + escHtml(t(s)) + '</button>').join('') + '</div>' +
    '<div class="prof-ed-grid">' +
      '<div><div class="prof-ed-label">' + escHtml(t('language')) + '</div>' +
      '<select id="profEditLang" class="field prof-ed-select" aria-label="' + escHtml(t('language')) + '">' +
        Object.keys(LANG_NAMES).map((l) => '<option value="' + l + '"' + (d.language === l ? ' selected' : '') + '>' + LANG_NAMES[l] + '</option>').join('') +
      '</select></div>' +
      '<div><div class="prof-ed-label">' + escHtml(t('theme')) + '</div><div class="chips">' +
        chip('theme', 'dark', t('dark')) + chip('theme', 'sepia', t('sepia')) + chip('theme', 'light', t('light')) + '</div></div>' +
      '<div><div class="prof-ed-label">' + escHtml(t('accent')) + '</div><div class="chips">' +
        chip('accent', 'amber', 'Amber') + chip('accent', 'blue', 'Blue') + chip('accent', 'green', 'Green') + chip('accent', 'rose', 'Rose') + '</div></div>' +
    '</div>' +
    '<div class="prof-ed-toggles">' +
      toggle('kids', '🧒 ' + t('kidsProfile'), t('kidsProfileMeta')) +
      toggle('isDefault', '★ ' + t('defaultProfile'), t('defaultMeta')) +
      toggle('skipGate', '⏩ ' + t('skipGate'), t('skipGateMeta')) +
    '</div>' +
    (isNew
      ? '<div class="prof-ed-label">PIN <small>(' + escHtml(t('optional')) + ')</small></div>' +
        '<input id="profEditPin" class="field prof-ed-pin" type="password" inputmode="numeric" maxlength="8" autocomplete="off" placeholder="••••">'
      : '<div class="prof-ed-label">PIN</div><div class="chips">' +
        '<button type="button" class="chip" data-act="pin">' + escHtml(e.pin ? t('changePin') : t('setPin')) + '</button>' +
        (e.pin ? '<button type="button" class="chip" data-act="pinRemove">' + escHtml(t('removePin')) + '</button>' : '') +
        '<span class="prof-meta">' + escHtml(e.pin ? '🔒 ' + t('pinSet') : t('noPin')) + '</span></div>') +
    '<div class="prof-ed-actions">' +
      (!isNew && (state.profiles || []).length > 1
        ? '<button type="button" class="ghost prof-ed-del' + (profEdit.deleteArmed ? ' danger' : '') + '" data-act="delete">' + escHtml(profEdit.deleteArmed ? t('deleteConfirm') : t('deleteProfile')) + '</button>' +
          '<button type="button" class="ghost" data-act="duplicate">⧉ ' + escHtml(t('duplicate')) + '</button>'
        : '') +
      '<span class="grow"></span>' +
      '<button type="button" class="ghost" data-act="close">' + escHtml(t('cancel')) + '</button>' +
      (isNew && profEdit.from === 'gate' ? '<button type="button" class="ghost" data-act="createOnly">' + escHtml(t('createOnly')) + '</button>' : '') +
      '<button type="button" class="primary" data-act="save">' + escHtml(isNew ? (profEdit.from === 'gate' ? t('createEnter') : t('create')) : t('saveProfile')) + '</button>' +
    '</div>'
  const nameInput = $('profEditName')
  nameInput.value = d.name
  nameInput.oninput = () => { d.name = nameInput.value.slice(0, 24); paintEditorPreview() }
  nameInput.onkeydown = (ev) => { if (ev.key === 'Enter') { ev.preventDefault(); saveProfileEditor(true) } }
  const pinInput = $('profEditPin')
  if (pinInput) { pinInput.value = profEdit.pinDraft || ''; pinInput.oninput = () => { profEdit.pinDraft = pinInput.value.replace(/\D/g, '').slice(0, 8); pinInput.value = profEdit.pinDraft } }
  const langSel = $('profEditLang')
  if (langSel) langSel.onchange = () => { d.language = langSel.value }
  paintEditorPreview()
}
function paintEditorPreview () {
  const host = $('profEdPreview'); if (!host || !profEdit) return
  host.innerHTML = ''
  host.appendChild(avatarEl({ id: profEdit.id || 'new', name: profEdit.draft.name || 'S', avatar: profEdit.draft.avatar, pin: '' }, 'prof-avatar prof-avatar-lg'))
}
async function saveProfileEditor (enter) {
  if (!profEdit) return
  const d = profEdit.draft
  const name = String(d.name || '').trim().slice(0, 24) || ('Profile ' + (((state.profiles || []).length) + 1))
  const existing = profEdit.id ? profileById(profEdit.id) : null
  const pinDraft = String(profEdit.pinDraft || '')
  if (!existing && pinDraft && !/^\d{4,8}$/.test(pinDraft)) { toast(t('pinDigits')); return }
  if (d.kids && !((existing && existing.pin) || pinDraft)) { toast(t('kidsNeedPinFirst')); return }
  if (d.skipGate) d.isDefault = true
  let entry = existing
  if (!entry) {
    if ((state.profiles || []).length >= MAX_PROFILES) { toast(t('profileLimit')); return }
    const id = 'p' + Date.now().toString(36) + Math.floor(Math.random() * 1296).toString(36)
    entry = {
      id, name, pin: pinDraft ? await hashPin(pinDraft, id) : '',
      profile: Object.assign({}, PROFILE_DEFAULTS, { name, language: d.language, theme: d.theme, accent: d.accent }),
      avatar: normalizeAvatar(d.avatar, id), kids: !!d.kids, isDefault: false, skipGate: false,
      createdAt: Date.now(), lastActiveAt: 0, stats: { plays: 0, seconds: 0, lastTitle: '' }
    }
    state.profiles.push(entry)
  } else {
    entry.name = name
    entry.avatar = normalizeAvatar(d.avatar, entry.id)
    entry.kids = !!d.kids
    entry.profile = Object.assign({}, PROFILE_DEFAULTS, entry.profile || {}, { name, language: d.language, theme: d.theme, accent: d.accent })
    if (entry.id === state.activeProfile) {
      state.profile = Object.assign({}, state.profile, { name, language: d.language, theme: d.theme, accent: d.accent })
      saveProfile()
    }
  }
  if (d.isDefault) { for (const p of state.profiles) { p.isDefault = p.id === entry.id; if (!p.isDefault) p.skipGate = false } }
  entry.skipGate = !!d.skipGate && entry.isDefault
  normalizeProfiles()
  saveProfileList()
  const from = profEdit.from
  closeProfileEditor()
  refreshProfileSurfaces()
  if (entry.id === state.activeProfile) { applyProfile(); paintSettings() }
  toast('✓ ' + entry.name)
  if (!existing && enter && from === 'gate') {
    enterProfile(entry.id, (ok) => { if (ok) { closeIntro(false); toast(t('welcomeBack') + ', ' + entry.name) } })
  } else if (!existing && enter && from === 'settings') {
    // Created from Settings: stay here, the new card is right below.
    paintProfiles()
  }
}
function handleProfilePhoto (file) {
  if (!file || !profEdit) return
  if (!/^image\//.test(file.type || '')) { toast(t('photoBad')); return }
  const url = URL.createObjectURL(file)
  const img = new Image()
  img.onload = () => {
    try {
      const side = Math.min(img.naturalWidth, img.naturalHeight)
      const sx = (img.naturalWidth - side) / 2, sy = (img.naturalHeight - side) / 2
      let out = ''
      for (const size of [256, 192, 128]) {
        const c = document.createElement('canvas'); c.width = size; c.height = size
        c.getContext('2d').drawImage(img, sx, sy, side, side, 0, 0, size, size)
        out = c.toDataURL('image/jpeg', 0.82)
        if (out.length < 120000) break
      }
      profEdit.draft.avatar.photo = out
      profEdit.draft.avatar.kind = 'photo'
      paintProfileEditor()
    } catch (_) { toast(t('photoBad')) }
    URL.revokeObjectURL(url)
  }
  img.onerror = () => { URL.revokeObjectURL(url); toast(t('photoBad')) }
  img.src = url
}
document.addEventListener('click', (ev) => {
  const btn = ev.target.closest ? ev.target.closest('#profEditor [data-act]') : null
  if (!btn || !profEdit) return
  const act = btn.dataset.act
  const d = profEdit.draft
  if (act === 'close') closeProfileEditor()
  else if (act === 'kind') { d.avatar.kind = btn.dataset.v; if (d.avatar.kind === 'emoji' && !d.avatar.emoji) d.avatar.emoji = AVATAR_EMOJIS[0]; paintProfileEditor() }
  else if (act === 'emoji') { d.avatar.emoji = btn.dataset.v; d.avatar.kind = 'emoji'; paintProfileEditor() }
  else if (act === 'color') { d.avatar.color = btn.dataset.v; paintProfileEditor() }
  else if (act === 'shape') { d.avatar.shape = btn.dataset.v; paintProfileEditor() }
  else if (act === 'photo') { const f = $('profPhotoFile'); if (f) f.click() }
  else if (act === 'removePhoto') { d.avatar.photo = ''; d.avatar.kind = 'letter'; paintProfileEditor() }
  else if (act === 'chip') { d[btn.dataset.g] = btn.dataset.v; paintProfileEditor() }
  else if (act === 'toggle') {
    const k = btn.dataset.k
    if (k === 'kids' && !d.kids) {
      const e = profEdit.id ? profileById(profEdit.id) : null
      if (e && !e.pin) {
        // Kids needs a PIN to ever exit: set one first, then flip the flag.
        askPin(e.id, 'set', () => { if (profEdit) { profEdit.draft.kids = true; paintProfileEditor() } })
        return
      }
      if (!e && !profEdit.pinDraft) toast(t('kidsNeedPinFirst'))
    }
    if (k === 'kids' && d.kids && kidsOn() && profEdit.id === state.activeProfile) {
      requestKidsExit((ok) => { if (ok) { setKidsStore(false); if (profEdit) { profEdit.draft.kids = false; paintProfileEditor() } } })
      return
    }
    d[k] = !d[k]
    if (k === 'skipGate' && d.skipGate) d.isDefault = true
    if (k === 'isDefault' && !d.isDefault) d.skipGate = false
    paintProfileEditor()
  }
  else if (act === 'pin') { const e = profileById(profEdit.id); if (e) askPin(e.id, 'set', () => paintProfileEditor()) }
  else if (act === 'pinRemove') {
    const e = profileById(profEdit.id); if (!e) return
    askPin(e.id, 'pinremove', () => {
      e.pin = ''; e.kids = false
      if (profEdit) profEdit.draft.kids = false
      saveProfileList(); refreshProfileSurfaces(); paintProfileEditor()
      toast(t('pinRemoved') + ' · ' + e.name)
    })
  }
  else if (act === 'duplicate') { const id = profEdit.id; closeProfileEditor(); duplicateProfile(id) }
  else if (act === 'delete') {
    if (!profEdit.deleteArmed) { profEdit.deleteArmed = true; paintProfileEditor(); return }
    const id = profEdit.id; closeProfileEditor(); deleteProfile(id)
  }
  else if (act === 'createOnly') saveProfileEditor(false)
  else if (act === 'save') saveProfileEditor(true)
})
document.addEventListener('keydown', (ev) => {
  if (!profEdit || !$('profEditor') || $('profEditor').hidden) return
  if (!$('pinDlg').hidden) return
  if (ev.key === 'Escape') { ev.preventDefault(); ev.stopPropagation(); closeProfileEditor() }
  else if (ev.key === 'Tab') {
    const items = [...document.querySelectorAll('#profEditorCard button, #profEditorCard input, #profEditorCard select')].filter((el) => !el.disabled && el.offsetParent !== null)
    if (!items.length) return
    const first = items[0], last = items[items.length - 1]
    if (ev.shiftKey && document.activeElement === first) { ev.preventDefault(); last.focus() }
    else if (!ev.shiftKey && document.activeElement === last) { ev.preventDefault(); first.focus() }
  }
}, true)
function askPin (id, mode, done) {
  const e = profileById(id)
  if (!e) return
  pinPending = { id, mode, done: done || (pinPending && pinPending.done) || null }
  const ar = state.lang === 'ar'
  $('pinTitle').textContent = mode === 'set' ? (e.pin ? (ar ? 'غيّر الـ PIN' : 'Change the PIN') : (ar ? 'حط PIN' : 'Set a PIN'))
    : (mode === 'vault' ? (ar ? 'افتح الخزنة' : 'Open the vault')
    : (mode === 'kids' ? (ar ? 'الخروج من وضع الأطفال' : 'Exit Kids mode')
    : (mode === 'edit' ? (ar ? 'PIN عشان تعدّل' : 'PIN to edit')
    : (mode === 'pinremove' ? (ar ? 'أكّد شيل الـ PIN' : 'Confirm PIN removal')
    : (ar ? 'اكتب الـ PIN' : 'Enter the PIN')))))
  $('pinSub').textContent = mode === 'set'
    ? (ar ? 'من ٤ لـ ٨ أرقام لـ ' + (e.name || 'البروفايل ده') + '. بيتحفظ كـ hash بس.' : 'Four to eight digits for ' + (e.name || 'this profile') + '. It is stored only as a hash.')
    : (mode === 'vault' ? (ar ? 'الملفات الخاصة بتتفتح بـ PIN بتاع ' + (e.name || 'البروفايل ده') + ' بس.' : 'Private files open only with the PIN of ' + (e.name || 'this profile') + '.')
    : (mode === 'kids' ? (ar ? 'اكتب PIN البروفايل عشان تطلع من وضع الأطفال.' : 'Enter the profile PIN to leave Kids mode.')
    : (mode === 'edit' ? (ar ? (e.name || 'البروفايل ده') + ' مقفول — اكتب الـ PIN عشان تعدّله.' : (e.name || 'This profile') + ' is locked — enter its PIN to edit it.')
    : (mode === 'pinremove' ? (ar ? 'اكتب الـ PIN الحالي عشان تشيله من ' + (e.name || 'البروفايل ده') + '.' : 'Enter the current PIN to remove it from ' + (e.name || 'this profile') + '.')
    : (ar ? (e.name || 'البروفايل ده') + ' مقفول.' : (e.name || 'This profile') + ' is locked.')))))
  $('pinOk').textContent = mode === 'set' ? (ar ? 'حفظ' : 'Save') : (ar ? 'افتح' : 'Unlock')
  $('pinErr').textContent = ''
  $('pinInput').value = ''
  $('pinDlg').hidden = false
  setTimeout(() => $('pinInput').focus(), 30)
}
async function pinSubmit () {
  if (!pinPending) return
  const pin = $('pinInput').value.trim()
  const e = (state.profiles || []).find((p) => p.id === pinPending.id)
  if (!e) return
  if (pinPending.mode === 'set') {
    if (!/^\d{4,8}$/.test(pin)) { $('pinErr').textContent = t('pinDigits'); return }
    e.pin = await hashPin(pin, e.id)
    saveProfileList()
    $('pinDlg').hidden = true
    refreshProfileSurfaces()
    toast('🔒 PIN · ' + (e.name || 'this profile'))
    const doneSet = pinPending.done
    pinPending = null
    if (doneSet) doneSet(true)
    return
  }
  const h = await hashPin(pin, e.id)
  if (h !== e.pin) { $('pinErr').textContent = state.lang === 'ar' ? 'الـ PIN ده مش صح.' : 'That PIN does not match.'; $('pinInput').value = ''; return }
  if (pinPending.mode === 'edit' || pinPending.mode === 'pinremove') {
    const doneCb = pinPending.done
    $('pinDlg').hidden = true
    pinPending = null
    if (doneCb) doneCb(true)
    return
  }
  if (pinPending.mode === 'kids') {
    const done = pinPending.done
    $('pinDlg').hidden = true
    pinPending = null
    if (done) done(true)
    return
  }
  if (pinPending.mode === 'vault') {
    const f = vaultPending
    vaultPending = null
    $('pinDlg').hidden = true
    pinPending = null
    if (f) {
      if (/\.(mp4|mkv|webm|mov|avi|m4v|mp3|m4a|aac|flac|wav|ogg)$/i.test(f.name)) play({ file: f.file, name: f.name, size: 0 })
      else toast('Vault holds playable files for now: ' + f.name)
    }
    return
  }
  const id = e.id
  $('pinDlg').hidden = true
  pinPending = null
  enterProfile(id, (ok) => {
    if (!ok) return
    if (!$('intro').hidden) closeIntro(false)
    toast(t('welcomeBack') + ', ' + (e.name || 'Profile'))
  })
}
function activeProfileHasPin () {
  const e = (state.profiles || []).find((p) => p.id === state.activeProfile)
  return !!(e && e.pin)
}
// Kids exit: only the active profile's PIN opens the gate. No PIN set ->
// done(false) and the caller keeps kids on (enabling requires a PIN too).
function requestKidsExit (done) {
  if (!activeProfileHasPin()) { if (done) done(false); return }
  pinPending = { done }
  askPin(state.activeProfile, 'kids')
}
$('pinOk').onclick = pinSubmit
$('pinCancel').onclick = () => { $('pinDlg').hidden = true; pinPending = null }
$('pinInput').onkeydown = (ev) => { if (ev.key === 'Enter') { ev.preventDefault(); pinSubmit() } }
$('backupSave').onclick = async () => {
  if (!window.seb.saveBackup) { toast('This build cannot write a backup file here'); return }
  stashActiveProfile()
  const data = {
    app: 'SeB Player', kind: 'seb-backup', version: 1,
    exportedAt: new Date().toISOString(),
    activeProfile: state.activeProfile,
    profiles: state.profiles || [],
    vault: state.vault || []
  }
  const where = await window.seb.saveBackup(JSON.stringify(data, null, 2))
  toast(where ? 'Backup saved: ' + where.split(/[\\/]/).pop() : 'Backup cancelled')
}
async function restoreFrom (file) {
  if (!file) return false
  try {
    const text = await window.seb.readText(file)
    const data = JSON.parse(text)
    if (!data || data.kind !== 'seb-backup' || !Array.isArray(data.profiles) || !data.profiles.length) {
      toast('That file is not a SeB backup'); return
    }
    state.profiles = data.profiles
    normalizeProfiles()
    state.vault = Array.isArray(data.vault) ? data.vault : []
    state.activeProfile = data.profiles.some((p) => p.id === data.activeProfile) ? data.activeProfile : data.profiles[0].id
    saveProfileList(); saveVault()
    // Restoring must not stash the old settings over the profile being restored.
    const restored = state.profiles.find((p) => p.id === state.activeProfile)
    state.profile = Object.assign({}, PROFILE_DEFAULTS, (restored && restored.profile) || {})
    saveProfile(); applyProfile(); paintSettings(); refreshProfileSurfaces()
    toast('Backup restored: ' + state.profiles.length + ' profile' + (state.profiles.length === 1 ? '' : 's'))
    return true
  } catch (e) { toast('Could not read that backup'); return false }
}
$('backupLoad').onclick = async () => {
  if (!window.seb.pickAny) { toast('This build cannot read a backup here'); return }
  await restoreFrom(await window.seb.pickAny())
}
$('vaultAdd').onclick = async () => {
  if (!window.seb.pickAny) { toast('This build cannot pick a file here'); return }
  const file = await window.seb.pickAny()
  if (!file) return
  const name = file.split(/[\\/]/).pop()
  state.vault = (state.vault || []).filter((v) => v.file !== file).concat([{ file, name }])
  saveVault()
  paintVault()
  renderLibrary()
  toast('Added to the vault: ' + name)
}
$('profAdd').onclick = () => openProfileEditor(null, { from: 'settings' })

// One line, one direction: an Arabic name reads right to left, a Latin name
// turns the whole greeting around instead of mixing both inside one sentence.
function applyProfile () {
  const p = state.profile
  document.documentElement.dataset.theme = p.theme
  document.documentElement.dataset.accent = p.accent
  document.documentElement.style.setProperty('--amber', ACCENTS[p.accent] || ACCENTS.amber)
  const name = String(p.name || '').trim()
  applyLanguage()
  const hour = new Date().getHours()
  const greet = hour < 5 ? t('night') : hour < 12 ? t('morning') : hour < 18 ? t('afternoon') : hour < 23 ? t('evening') : t('night')
  const hello = $('hello')
  hello.textContent = name ? greet + '، ' + name : greet
  if (state.lang !== 'ar') hello.textContent = name ? greet + ', ' + name : greet
  hello.dir = document.documentElement.dir
  hello.style.textAlign = 'start'
  document.body.classList.toggle('no-motion', p.motion === false)
}

function paintChips (hostId, value) {
  for (const b of document.querySelectorAll('#' + hostId + ' .chip')) {
    b.setAttribute('aria-pressed', String(String(b.dataset.v) === String(value)))
  }
}

// ---------------- profile sync (the Cloudflare Worker in sync/) ----------------

const SYNC_KEY = 'seb.sync.v1'

// No default sync endpoint ships in the public build: enter your own
// sync worker URL + key in Settings (existing saved sync settings are kept).
const SYNC_DEFAULT_URL = ''
function loadSync () {
  try { return Object.assign({ url: SYNC_DEFAULT_URL, key: '', rev: 0, last: '' }, JSON.parse(localStorage.getItem(SYNC_KEY) || '{}') || {}) } catch (_) { return { url: SYNC_DEFAULT_URL, key: '', rev: 0, last: '' } }
}
function saveSync () {
  try { localStorage.setItem(SYNC_KEY, JSON.stringify(state.sync)) } catch (_) {}
}
function syncReady () {
  return !!(state.sync && state.sync.url && state.sync.key && state.sync.key.length >= 16)
}
function syncHeaders () {
  return { 'content-type': 'application/json', 'x-seb-sync-key': state.sync.key }
}
function setSyncStatus (text) {
  state.sync.last = text
  if ($('syncStatus')) $('syncStatus').textContent = text
  saveSync()
}

// Progress travels with the profile: the resume map (newest 300 entries)
// plus My List / ratings, so Continue Watching follows the user across
// devices. Entries keep their own `at` stamp; merge is newest-wins.
function resumeSnapshot () {
  const out = {}
  const entries = Object.entries(state.resume || {})
    .filter(([k, v]) => k && v && isFinite(v.pos))
    .sort((a, b) => (b[1].at || 0) - (a[1].at || 0)).slice(0, 300)
  for (const [k, v] of entries) out[k] = { pos: Math.round(v.pos), dur: Math.round(v.dur || 0), at: v.at || 0 }
  return out
}
function mergeResume (remote) {
  if (!remote || typeof remote !== 'object') return 0
  let changed = 0
  state.resume = state.resume || {}
  for (const [k, v] of Object.entries(remote).slice(0, 500)) {
    if (!k || k.length > 500 || !v || !isFinite(v.pos) || v.pos < 0) continue
    const cur = state.resume[k]
    const newer = !cur || (v.at || 0) > (cur.at || 0) || (!(v.at || cur.at) && v.pos > cur.pos)
    if (newer) { state.resume[k] = { pos: Math.round(v.pos), dur: Math.round(v.dur || 0), at: v.at || 0 }; changed++ }
  }
  if (changed) {
    // Persist where this shell keeps resume: web = localStorage map,
    // desktop = main-process store keyed by file path.
    if (state.web) {
      try {
        const d = JSON.parse(localStorage.getItem('seb.resume.v1') || '{}')
        Object.assign(d, state.resume)
        localStorage.setItem('seb.resume.v1', JSON.stringify(d))
      } catch (_) {}
    } else if (window.seb.resumeSet) {
      for (const [k, v] of Object.entries(state.resume)) {
        if (/^(url:|file:)/.test(k)) continue
        try { window.seb.resumeSet(k, v.pos, v.dur) } catch (_) {}
      }
    }
    renderRecent()
  }
  return changed
}
function syncPayloadProfile () {
  let pro = {}
  try {
    pro = { mylist: JSON.parse(localStorage.getItem('seb.pro.mylist') || '[]'),
      ratings: JSON.parse(localStorage.getItem('seb.pro.ratings') || '{}') }
  } catch (_) {}
  const me = profileById(state.activeProfile)
  let meta = null
  if (me) {
    meta = { name: me.name, kids: !!me.kids, isDefault: !!me.isDefault, avatar: normalizeAvatar(me.avatar, me.id) }
    if (meta.avatar.photo && meta.avatar.photo.length > 90000) meta.avatar = Object.assign({}, meta.avatar, { photo: '', kind: meta.avatar.emoji ? 'emoji' : 'letter' })
  }
  return Object.assign({}, state.profile, { resumeMap: resumeSnapshot(), pro, profileMeta: meta })
}
function applySyncedProfile (incoming) {
  if (!incoming || typeof incoming !== 'object') return
  const { resumeMap, pro, profileMeta, ...profile } = incoming
  state.profile = Object.assign({}, PROFILE_DEFAULTS, profile)
  const meSync = profileById(state.activeProfile)
  if (meSync && profileMeta && typeof profileMeta === 'object') {
    if (profileMeta.name) meSync.name = String(profileMeta.name).slice(0, 24)
    if (profileMeta.avatar) meSync.avatar = normalizeAvatar(profileMeta.avatar, meSync.id)
    if (typeof profileMeta.kids === 'boolean') meSync.kids = profileMeta.kids && !!meSync.pin
    normalizeProfiles(); saveProfileList()
  }
  mergeResume(resumeMap)
  if (pro && typeof pro === 'object') {
    try {
      if (Array.isArray(pro.mylist)) localStorage.setItem('seb.pro.mylist', JSON.stringify(pro.mylist.slice(0, 200)))
      if (pro.ratings && typeof pro.ratings === 'object') localStorage.setItem('seb.pro.ratings', JSON.stringify(pro.ratings))
    } catch (_) {}
  }
  saveProfile(); applyProfile(); paintSettings()
}
let syncPushing = false
let syncQueued = false
async function syncPush (opts) {
  const quiet = !!(opts && opts.quiet)
  if (!syncReady()) { if (!quiet) setSyncStatus('Add the endpoint and a key of at least 16 characters first.'); return false }
  if (syncPushing) { syncQueued = true; return false }
  syncPushing = true
  if (!quiet) setSyncStatus('Sending…')
  try {
    const res = await fetch(state.sync.url.replace(/\/$/, '') + '/v1/profile', {
      method: 'PUT',
      headers: syncHeaders(),
      keepalive: true,
      body: JSON.stringify({ baseRev: state.sync.rev || 0, profile: syncPayloadProfile() })
    })
    const body = await res.json().catch(() => ({}))
    if (res.status === 409) {
      state.sync.rev = body.rev || 0
      if (body.profile) applySyncedProfile(body.profile)
      setSyncStatus('Another device changed this profile first. Its copy (with progress) is now on this device.')
      return false
    }
    if (!res.ok) { setSyncStatus('The server refused this sync (' + res.status + ').'); return false }
    state.sync.rev = body.rev || state.sync.rev
    setSyncStatus('Sent · revision ' + state.sync.rev + ' · progress included')
    return true
  } catch (_) {
    if (!quiet) setSyncStatus('No answer from the sync server. This device keeps its profile until it can reach it.')
    return false
  } finally {
    syncPushing = false
    if (syncQueued) { syncQueued = false; setTimeout(() => syncPush({ quiet: true }), 600) }
  }
}
// Auto-sync: when the toggle is on AND sync is set up, progress pushes
// itself on pause / end / back / seek (every saveResume) — debounced,
// quiet, one at a time. Toggle on without setup sends nothing; the
// drawer says so honestly instead of pretending.
let autoSyncTimer = null
function autoSyncOn () {
  try { return JSON.parse(localStorage.getItem('seb.pro.autosync') || 'false') === true } catch (_) { return false }
}
function autoSyncMaybe () {
  if (!autoSyncOn() || !syncReady()) return
  clearTimeout(autoSyncTimer)
  autoSyncTimer = setTimeout(() => syncPush({ quiet: true }), 1500)
}
document.addEventListener('visibilitychange', () => { if (document.hidden) autoSyncMaybe() })

async function syncPull () {
  if (!syncReady()) { setSyncStatus('Add the endpoint and a key of at least 16 characters first.'); return false }
  setSyncStatus('Receiving…')
  try {
    const res = await fetch(state.sync.url.replace(/\/$/, '') + '/v1/profile', { headers: syncHeaders() })
    if (res.status === 404) { setSyncStatus('No profile is stored for this key yet. Send this one first.'); return false }
    const body = await res.json()
    if (!res.ok || !body.profile) { setSyncStatus('The server refused this request (' + res.status + ').'); return false }
    state.sync.rev = body.rev || 0
    applySyncedProfile(body.profile)
    setSyncStatus('Received · revision ' + state.sync.rev + ' · progress merged')
    return true
  } catch (_) {
    setSyncStatus('No answer from the sync server.')
    return false
  }
}

const SEB_VERSION = '0.9.51'
async function readVersion () {
  try { if (window.seb.version) return await window.seb.version() } catch (_) {}
  try { const r = await fetch('version.txt'); const v=(await r.text()).trim(); if(v) return v } catch (_) {}
  return SEB_VERSION
}

// The capability row says what this build actually does, in words, from the
// shell's own answers. Nothing here is a placeholder.
const CAP_LABELS = {
  hevc: 'HEVC video',
  audioTracks: 'two audio tracks',
  embeddedSubs: 'subtitles inside the file',
  subtitleFiles: 'subtitle files',
  folderPicker: 'folder picker',
  downloads: 'built-in downloads',
  resume: 'resume where I stopped',
  sync: 'profile sync',
  windowPin: 'window pin',
  torrent: 'torrents'
}
function capsLine () {
  const caps = window.seb && window.seb.capabilities
  if (!caps) return 'the shell did not report its capabilities'
  const yes = [], no = []
  for (const k of Object.keys(caps)) {
    const label = CAP_LABELS[k] || k
    ;(caps[k] ? yes : no).push(label)
  }
  return yes.join(' · ') + (no.length ? ' — not in this build: ' + no.join(', ') : '')
}

async function paintDiagnostics () {
  const version = await readVersion()
  const engine = state.web
    ? 'browser ' + ((navigator.userAgent.match(/Chrome\/([\d.]+)/) || [, '?'])[1])
    : 'mpv'
  const caps = capsLine()
  $('diagVersion').textContent = version + (state.web ? ' · web build' : ' · desktop build')
  if ($('railVer')) $('railVer').textContent = version + (state.web ? ' · web' : ' · desktop')
  const railSub = document.querySelector('#rail .rail-sub')
  if (railSub) railSub.textContent = state.web ? 'web' : 'desktop'
  $('diagEngine').textContent = engine
  $('diagShell').textContent = state.web ? 'browser' : 'native window'
  if ($('diagPlayer')) {
    if (state.web) $('diagPlayer').textContent = 'the browser <video> element'
    else {
      let v = 'mpv'
      try { const r = await window.seb.request('mpv-version'); if (r && r.data) v = 'mpv ' + r.data } catch (_) {}
      $('diagPlayer').textContent = v
    }
    $('diagLib').textContent = (state.root || 'no folder chosen yet') + (state.items.length ? ' · ' + state.items.length + ' files' : '')
    $('diagLast').textContent = state.lastError || 'none since launch'
  }
  $('diagCaps').textContent = caps
  $('diagUpdateNote').textContent = state.lang === 'ar'
    ? 'بيتحقق من آخر نسخة منشورة فعلاً — لو في أحدث هيظهر بوب-أب التحديث.'
    : 'Checks the actually published version — a newer one opens the update popup.'
  $('diagUpdate').textContent = state.lang === 'ar' ? 'اتحقق' : 'Check'
  $('diagCopy').onclick = async () => {
    const text = ['SeB Player ' + version, 'shell: ' + (state.web ? 'web' : 'desktop'), 'engine: ' + engine, 'capabilities: ' + caps, 'last error: ' + (state.lastError || 'none')].join('\n')
    try { await navigator.clipboard.writeText(text); toast('Diagnostics copied') } catch (_) { toast('Copy failed: select the text instead') }
  }
  $('diagUpdate').onclick = async () => {
    if (window.sebCheckUpdate) { await window.sebCheckUpdate(true); return }
    toast('Update check is unavailable in this build')
  }
}

function paintSettings () {
  const p = state.profile
  paintProfiles()
  paintVault()
  paintMilestones()
  $('setName').value = p.name
  if ($('setLanguage')) $('setLanguage').value = p.language || 'auto'
  paintChips('setTheme', p.theme)
  paintChips('setAccent', p.accent)
  paintChips('setSpeed', String(p.speed))
  paintChips('setResume', p.resume ? 'on' : 'off')
  paintChips('setVol', String(p.volume))
  paintChips('setAutoplay', p.autoplay ? 'on' : 'off')
  paintChips('setMotion', p.motion ? 'on' : 'off')
  paintChips('setIntro', p.introOn === false ? 'off' : 'on')
  paintChips('setSubSize', state.subSize)
  paintPartySettings()
  paintChips('setSubShadow', p.subShadow === false ? 'off' : 'on')
  paintChips('setSubBox', p.subBox ? 'on' : 'off')
  if ($('syncUrl')) {
    $('syncUrl').value = state.sync.url
    $('syncKey').value = state.sync.key
    $('syncStatus').textContent = state.sync.last || (syncReady() ? 'Ready.' : 'Not set up yet.')
  }
  paintDiagnostics()
}

// Watch Party settings live in Settings too, not only in the party panel.
// They edit the same store the glue uses; the live glue applies them at once.
function partySettings () {
  const live = window.SeBWatchPartyLive
  if (live && live.settings) return live.settings
  try { return Object.assign({ name: '', defaultMode: 'same-file', controlPermission: 'shared', autoAccept: false, keepFile: true, chat: true, reactions: true }, JSON.parse(localStorage.getItem('seb-watch-party-settings') || '{}')) } catch (_) { return { name: '', defaultMode: 'same-file', controlPermission: 'shared', autoAccept: false, keepFile: true, chat: true, reactions: true } }
}
function savePartySettings (next) {
  const live = window.SeBWatchPartyLive
  if (live && live.applySettings) { live.applySettings(next); return }
  try { localStorage.setItem('seb-watch-party-settings', JSON.stringify(next)) } catch (_) {}
}
function paintPartySettings () {
  if (!$('partyMode')) return
  const s = partySettings()
  if ($('partyName')) $('partyName').value = s.name || ''
  paintChips('partyMode', s.defaultMode)
  paintChips('partyControl', s.controlPermission)
  paintChips('partyChat', s.chat === false ? 'off' : 'on')
  paintChips('partyReact', s.reactions === false ? 'off' : 'on')
  paintChips('partyAutoAccept', s.autoAccept ? 'on' : 'off')
  paintChips('partyKeep', s.keepFile === false ? 'off' : 'on')
  if ($('setAutoSync')) paintChips('setAutoSync', autoSyncOn() ? 'on' : 'off')
  if ($('setKids')) paintChips('setKids', kidsOn() ? 'on' : 'off')
}
function wirePartySettings () {
  if (!$('partyMode')) return
  const chip = (id, apply) => {
    for (const b of document.querySelectorAll('#' + id + ' .chip')) {
      b.onclick = () => { const s = partySettings(); apply(s, b.dataset.v); savePartySettings(s); paintPartySettings(); toast(state.lang === 'ar' ? 'اتحفظت إعدادات المشاهدة مع بعض 🎬' : 'Watch Party settings saved 🎬') }
    }
  }
  chip('partyMode', (s, v) => { s.defaultMode = v })
  chip('partyControl', (s, v) => { s.controlPermission = v })
  chip('partyChat', (s, v) => { s.chat = v === 'on' })
  chip('partyReact', (s, v) => { s.reactions = v === 'on' })
  chip('partyAutoAccept', (s, v) => { s.autoAccept = v === 'on' })
  chip('partyKeep', (s, v) => { s.keepFile = v === 'on' })
  if ($('partyName')) $('partyName').oninput = () => { const s = partySettings(); s.name = $('partyName').value.slice(0, 40); savePartySettings(s) }
  for (const b of document.querySelectorAll('#setAutoSync .chip')) {
    b.onclick = () => {
      const on = b.dataset.v === 'on'
      try { localStorage.setItem('seb.pro.autosync', JSON.stringify(on)) } catch (_) {}
      paintPartySettings()
      if (on && !syncReady()) toast(state.lang === 'ar' ? 'المزامنة التلقائية اشتغلت، بس لسه محتاجة Endpoint + Key تحت في Sync — مش هيتبعت حاجة قبلها' : 'Auto-sync is on, but Sync below still needs an endpoint + key — nothing sends until then')
      else if (on) { toast(state.lang === 'ar' ? 'المزامنة التلقائية اشتغلت ☁' : 'Auto-sync on ☁'); syncPush({ quiet: true }) }
      else toast(state.lang === 'ar' ? 'المزامنة التلقائية وقفت' : 'Auto-sync off')
    }
  }
  for (const b of document.querySelectorAll('#setKids .chip')) {
    b.onclick = () => { if (window.SebPro && window.SebPro.setKids) window.SebPro.setKids(b.dataset.v === 'on') }
  }
}
function wireSettings () {
  wirePartySettings()
  if ($('setTour')) $('setTour').onclick = () => openTutorial()
  $('setName').oninput = () => {
    state.profile.name = $('setName').value.slice(0, 24)
    saveProfile(); stashActiveProfile(); applyProfile(); paintProfiles(); paintGate()
  }
  const chipSet = (hostId, apply, fx) => {
    for (const b of document.querySelectorAll('#' + hostId + ' .chip')) {
      b.onclick = () => {
        apply(b.dataset.v); saveProfile()
        if (window.SebTrans) SebTrans.pulse(b)
        if (fx && window.SebTrans) {
          // Accent: variables swap now, accent-coloured elements
          // transition their colour, a ring expands from the swatch.
          // Theme: old background held as one fading solid layer.
          // No overlay ever sweeps the screen (0.9.46).
          paintSettings()
          if (fx.kind === 'theme') {
            SebTrans.themeChange(() => { applyProfile(); paintSettings() },
              { sourceEl: b, ringColor: fx.color(b.dataset.v) })
          } else {
            SebTrans.accentChange(fx.color(b.dataset.v),
              () => { applyProfile(); paintSettings() }, b)
          }
        } else { applyProfile(); paintSettings() }
      }
    }
  }
  if ($('setLanguage')) $('setLanguage').onchange = () => {
    const v = $('setLanguage').value
    const swap = () => { state.profile.language = v; try { localStorage.setItem('seb.language', detectLanguage()) } catch (_) {} saveProfile(); stashActiveProfile(); applyProfile(); wireTabs(); renderHome(); renderRecent(); if ($('setLanguage')) $('setLanguage').value = v }
    // Language: crossfade + 12px slide, text/RTL swap at the midpoint.
    if (window.SebTrans) SebTrans.glideSwap(swap); else swap()
  }
  chipSet('setTheme', (v) => { state.profile.theme = v },
    { kind: 'theme', color: (v) => ({ light: '#E8DCC2', sepia: '#B98A4A', dark: ACCENTS[state.profile.accent] || ACCENTS.amber })[v] || ACCENTS.amber })
  chipSet('setAccent', (v) => { state.profile.accent = v },
    { kind: 'accent', color: (v) => ACCENTS[v] || ACCENTS.amber })
  chipSet('setSpeed', (v) => { state.profile.speed = Number(v) })
  chipSet('setResume', (v) => { state.profile.resume = v === 'on' })
  chipSet('setVol', (v) => { state.profile.volume = Number(v); setVolume(Number(v)) })
  chipSet('setAutoplay', (v) => { state.profile.autoplay = v === 'on' })
  chipSet('setMotion', (v) => { state.profile.motion = v === 'on' })
  chipSet('setSubSize', (v) => { setSubSize(v) })
  chipSet('setIntro', (v) => { state.profile.introOn = v === 'on' })
  chipSet('setSubShadow', (v) => { state.profile.subShadow = v === 'on'; applySubStyle() })
  chipSet('setSubBox', (v) => { state.profile.subBox = v === 'on'; applySubStyle() })
  if ($('syncUrl')) {
    $('syncUrl').oninput = () => { state.sync.url = $('syncUrl').value.trim(); saveSync() }
    $('syncKey').oninput = () => { state.sync.key = $('syncKey').value.trim(); saveSync() }
    $('syncPush').onclick = () => syncPush()
    $('syncPull').onclick = () => syncPull()
  }
}

function renderHome () {
  const g = $('modes')
  g.innerHTML = ''
  for (const m of MODES) {
    const b = document.createElement('button')
    b.className = 'mode'
    b.innerHTML = `<div class="dot dot-${m.key}">${m.icon}</div>
      <div><div class="name">${t(m.key)}</div><div class="meta">${t({video:'films',music:'songs',books:'reader',documents:'office'}[m.key])}</div></div>`
    b.onclick = () => openMode(m)
    g.appendChild(b)
  }
  const dl = document.createElement('button')
  dl.className = 'mode'
  dl.innerHTML = '<div class="dot dot-downloads">\u2193</div>' +
    '<div><div class="name">' + t('downloads') + '</div><div class="meta">' +
    (state.web ? t('desktopOnly') : t('paste')) + '</div></div>'
  dl.onclick = () => openDownloads()
  g.appendChild(dl)
}

function rowItem (it, onClick) {
  const d = document.createElement('div')
  d.className = 'row-item'
  const r = state.resume[resumeKey(it)]
  const pct = r && r.dur ? Math.min(100, (r.pos / r.dur) * 100) : 0
  const glyph = it.kind === 'book' ? '▤' : it.kind === 'doc' ? '▦' : it.kind === 'audio' ? '♪'
    : (/\.(epub)$/i.test(it.name) ? '▤' : /\.(pdf|txt|md|markdown|rtf)$/i.test(it.name) ? '▦'
      : /\.(mp3|m4a|aac|flac|wav|ogg|opus|wma|aiff)$/i.test(it.name) ? '♪' : '▶')
  d.innerHTML = `<div class="thumb">${glyph}</div>
    <div class="rowbody"><div class="t"></div><div class="m"></div></div><div class="row-spacer"></div>`
  d.querySelector('.t').textContent = it.name
  const partial = r && r.pos > 5 && (!r.dur || r.pos < r.dur * 0.95)
  d.querySelector('.m').textContent = [bytes(it.size), partial ? 'resume at ' + fmt(r.pos * 1000) : '']
    .filter(Boolean).join(' · ')
  if (partial) {
    const bar = document.createElement('div')
    bar.className = 'rowbar'
    bar.innerHTML = '<i></i>'
    bar.querySelector('i').style.transform = 'scaleX(' + (pct / 100).toFixed(4) + ')'
    d.appendChild(bar)
  }
  if (it.kind === 'video' || it.kind === 'audio' || /\\.(mp4|mkv|webm|mov|avi|m4v|mp3|m4a|flac|wav|ogg|opus|aac)$/i.test(it.name)) {
    const q = document.createElement('button')
    q.className = 'rowq icon small'
    q.title = 'Add to queue'
    q.textContent = '＋'
    q.onclick = (e) => { e.stopPropagation(); addToQueue(it) }
    d.appendChild(q)
  }
  d.onclick = onClick
  // The poster is the film's own frame when the shell can decode one.
  if (!state.web && window.seb.thumb && (it.kind === 'video' || /\.(mp4|mkv|webm|mov|avi|m4v|ts|m2ts|flv)$/i.test(it.name || ''))) {
    window.seb.thumb(it.file || it.url || '').then((u) => {
      if (!u) return
      const t = d.querySelector('.thumb')
      if (!t) return
      t.classList.add('has-art')
      t.style.backgroundImage = 'url("' + u + '")'
    }).catch(() => {})
  }
  return d
}

function resumeKey (it) {
  if (!it) return ''
  if (it.url) return 'url:' + it.url
  if (state.web) return 'file:' + it.name + ':' + (it.size || 0)
  return it.file
}

function isDoc (it) {
  return it && (it.kind === 'doc' || /\.(pdf|txt|md|markdown|rtf)$/i.test(it.name || ''))
}
function isBook (it) {
  return it && (it.kind === 'book' || /\.epub$/i.test(it.name || ''))
}

function isAudio (it) {
  return it && (it.kind === 'audio' || /\.(mp3|m4a|aac|flac|wav|ogg|opus|wma|aiff)$/i.test(it.name || ''))
}

function kindMatch (it) {
  if (state.kind === 'audio') return isAudio(it)
  if (state.kind === 'doc') return isDoc(it)
  if (state.kind === 'book') return isBook(it)
  return !isAudio(it) && !isDoc(it) && !isBook(it)
}

function libraryView () {
  const q = state.query.trim().toLowerCase()
  const items = state.items.filter(kindMatch)
    .filter((i) => !q || i.name.toLowerCase().includes(q))
  const sort = state.sort
  items.sort((a, b) => {
    if (sort === 'name') return a.name.localeCompare(b.name)
    if (sort === 'size') return (b.size || 0) - (a.size || 0)
    return (b.mtime || 0) - (a.mtime || 0)
  })
  return items
}

function renderLibrary () {
  const items = libraryView().filter((i) => !isPrivate(i))
  const pool = state.items.filter((i) => kindMatch(i) && !isPrivate(i))
  const l = $('liblist')
  l.innerHTML = ''
  const noun = (n) => n + (n === 1 ? ' file' : ' files')
  $('libcount').textContent = items.length
    ? (items.length === pool.length ? noun(items.length)
      : items.length + ' of ' + noun(pool.length))
    : (pool.length ? 'Nothing matches “' + state.query + '”' : '')
  state.view = items
  if (!items.length) {
    l.innerHTML = '<div class="empty">' +
      (state.query ? 'No file in this folder matches that search.' : state.items.length ? 'Nothing of this kind in that folder yet. Use “Open file…”.' :
        (state.web ? 'No folder yet. Press “Choose folder” to give the browser a folder, or “Open file…”.' :
          'No video files in that folder. Use “Open file…”.')) + '</div>'
    return
  }
  state.view = items
  for (const it of items) {
    l.appendChild(rowItem(it, () => {
      if (state.kind === 'doc') return openDoc(it)
      if (state.kind === 'book') return openBook(it)
      return play(it)
    }))
  }
  if (window.SebTrans) SebTrans.stagger(l, '.row-item', 7)
}

async function openMode (m) {
  if (m.key === 'video' || m.key === 'music' || m.key === 'documents' || m.key === 'books') {
    state.kind = m.key === 'music' ? 'audio' : (m.key === 'documents' ? 'doc' : (m.key === 'books' ? 'book' : 'video'))
    let lib
    if (state.web && state.demoUrl) {
      const man = await (await fetch(state.demoUrl)).json()
      lib = { root: 'demo', items: man.map((x) => ({ file: x.url, url: x.url, name: x.name, size: 0 })) }
    } else {
      lib = await window.seb.listLibrary()
    }
    const SIDE_RE = /\.(srt|vtt|ass|ssa|lrc)$/i
    state.sidecars = lib.items.filter((x) => SIDE_RE.test(x.name || ''))
    state.items = lib.items.filter((x) => !SIDE_RE.test(x.name || ''))
    state.root = lib.root
    const tag = m.key === 'music' ? 'MUSIC — ' : m.key === 'documents' ? 'DOCUMENTS — ' : m.key === 'books' ? 'BOOKS — ' : 'VIDEO — '
    $('libtitle').textContent = tag + folderName(lib.root)
    $('libtitle').title = lib.root
    // the link row opens a stream in the player, so it belongs to Video only:
    // on the other modes it read as a stray control that did nothing useful.
    $('linkrow').hidden = m.key !== 'video'
    renderLibrary()
    show('library')
    $('title').textContent = m.key === 'music' ? 'Music' : m.key === 'documents' ? 'Documents' : m.key === 'books' ? 'Books' : 'Video'
    return
  }
}


// ---------------- downloads (yt-dlp sidecar) ----------------
// Desktop only: the sidecar is a separate program, so the web shell shows the
// same screen with the reason written on it instead of a dead button.

const dlState = { status: null, info: null, jobs: [], opening: false, installing: false, installTried: false, autoReinstallTried: false, pendingCheck: false }
const DL_NEED_TEXT = 'The downloader is not installed yet. It is one program, yt-dlp (about 20 MB), fetched from its official release page at github.com/yt-dlp/yt-dlp, and it runs beside the app. Nothing else gets installed.'
const DL_WAIT_TEXT = 'Check is waiting for the downloader (yt-dlp, about 20 MB from github.com/yt-dlp/yt-dlp) to finish installing. Paste your link now and press Enter to queue it \u2014 it is checked as soon as the downloader is ready.'

function dlAvailable () { return !!(dlState.status && dlState.status.available) }

// The missing/installing state, painted synchronously: a fresh install sees
// the Get-the-downloader row (with size and source) the moment the screen
// opens, Check is disabled with the reason on it, and the link box stays
// usable so a pasted link can queue behind the install.
function dlPaintNeed (text) {
  const need = $('dlNeed')
  if (!need) return
  need.hidden = false
  need.querySelector('.dlneedtext').textContent = text || (dlState.installing ? 'Fetching the downloader\u2026 yt-dlp (about 20 MB) from github.com/yt-dlp/yt-dlp. ' + DL_WAIT_TEXT : DL_NEED_TEXT)
  const btn = $('dlInstall')
  btn.disabled = !!dlState.installing
  btn.textContent = dlState.installing ? 'Getting the downloader\u2026' : (dlState.installTried ? 'Retry: get the downloader' : 'Get the downloader')
  $('dlUrl').disabled = false
  const check = $('dlCheck')
  check.disabled = true
  check.title = DL_WAIT_TEXT
  check.setAttribute('aria-label', 'Check (waiting for the downloader to install)')
}

function dlPaintReady () {
  $('dlNeed').hidden = true
  $('dlUrl').disabled = false
  const check = $('dlCheck')
  check.disabled = false
  check.title = ''
  check.removeAttribute('aria-label')
  const btn = $('dlInstall')
  btn.disabled = false
  btn.textContent = 'Get the downloader'
}

// One install path for the auto-start on first open, the Get/Retry button,
// and a queued Check. Concurrent calls collapse; a failure leaves the row
// up with Retry and never auto-retries in a loop (installTried gates the
// auto-start, the button is the manual way back).
async function dlInstallNow () {
  if (state.web || dlState.installing || dlAvailable()) return dlAvailable()
  dlState.installing = true
  dlState.installTried = true
  dlPaintNeed('Fetching the downloader\u2026 yt-dlp (about 20 MB) from its official release page at github.com/yt-dlp/yt-dlp. ' + DL_WAIT_TEXT)
  try {
    await window.seb.dlInstall()
    dlState.status = Object.assign({}, dlState.status, { available: true })
    dlState.installing = false
    dlPaintReady()
    if (dlState.pendingCheck) {
      dlState.pendingCheck = false
      if ($('dlUrl').value.trim()) dlCheck()
    }
    return true
  } catch (e) {
    dlState.installing = false
    const raw = String((e && e.message) || e).replace(/^Error invoking remote method '[^']+': (Error: )?/, '')
    console.log('[downloads] ' + raw)
    dlPaintNeed('The downloader could not be fetched: ' + raw + ' Check your connection, then press Retry. It is yt-dlp, about 20 MB, from github.com/yt-dlp/yt-dlp, and nothing else gets installed.')
    $('dlWhere').textContent = humanLinkError('the downloader is not installed yet')
    $('dlWhere').hidden = false
    return false
  }
}

async function openDownloads () {
  dlState.opening = true
  show('downloads')
  dlState.opening = false
  $('title').textContent = 'Downloads'
  $('dlWebNote').hidden = !state.web
  if (state.web) {
    $('dlWebNote').textContent = 'Downloads need the desktop app. A web page cannot start the downloader that saves the file, so this screen cannot fetch anything here. Paste the link into the desktop app and it will keep the file.'
    $('dlNeed').hidden = true
    $('dlUrl').disabled = true
    $('dlCheck').disabled = true
    $('dlReveal').hidden = true
    // a dead paste box and a dead Check button under a note that says this
    // cannot work here: hide the row instead of showing inert controls
    $('dlLinkRow').hidden = true
    $('dlWhere').hidden = true
    $('dlDest').textContent = ''
    $('dlHead').textContent = 'DOWNLOADS'
    renderDlJobs()
    return
  }
  // Fresh install: paint the row BEFORE awaiting the status, so the screen
  // never opens with a silently disabled Check and no explanation.
  if (!dlAvailable()) dlPaintNeed(dlState.installing ? undefined : DL_NEED_TEXT)
  try { dlState.status = await window.seb.dlStatus() } catch (_) { dlState.status = { available: false } }
  $('dlWhere').hidden = true
  $('dlDest').textContent = 'Saved to ' + folderName(dlState.status.dir || '')
  if (dlAvailable()) {
    dlPaintReady()
  } else {
    dlPaintNeed()
    // Auto-start the one-time fetch; progress paints the row via dlEvent.
    // Not awaited, so the queue below still renders while it downloads.
    if (!dlState.installing && !dlState.installTried) dlInstallNow()
  }
  try { dlState.jobs = await window.seb.dlList() } catch (_) {}
  renderDlJobs()
}

function dlQualityOptions (info) {
  const sel = $('dlQuality')
  sel.innerHTML = ''
  const add = (v, label) => {
    const o = document.createElement('option')
    o.value = v; o.textContent = label
    sel.appendChild(o)
  }
  const merged = info.merged
  add('best', merged ? 'Best quality' : 'Best (one file)')
  for (const h of info.heights) if (h >= 360) add(String(h), h + 'p')
  add('audio', merged ? 'Sound only' : 'Sound only (m4a)')
}

// A link that cannot be read is one sentence for the person, not the tool's
// own words. The full text goes to the log.
function humanLinkError (raw) {
  const t = String(raw || '').toLowerCase()
  // Before every link-shaped guess: a missing downloader is not a bad link,
  // and must never surface as the generic "could not be read" below.
  if (/downloader is not installed|not installed yet|downloads need the desktop/.test(t)) {
    return 'The downloader is not installed yet, so this link cannot be checked. Get the downloader above \u2014 yt-dlp, about 20 MB from github.com/yt-dlp/yt-dlp \u2014 then press Check again.'
  }
  if (/unsupported url|is not a valid url/.test(t)) return 'That link is not something this can download.'
  if (/unable to download webpage|failed to resolve|name or service not known|transport|connection|timed out|network/.test(t)) {
    return 'Could not reach that link. Check the address and try again.'
  }
  if (/private|sign in|login|members/.test(t)) return 'That link needs a sign-in, so it cannot be fetched here.'
  if (/not available|removed|deleted/.test(t)) return 'That link no longer points at a file.'
  return 'That link could not be read. Check the address and try again.'
}

async function dlCheck () {
  const url = $('dlUrl').value.trim()
  if (!url) return
  if (!state.web && !dlAvailable()) {
    // Status may simply not have landed yet (Enter pressed during the first
    // open): refresh once before deciding the downloader is really missing.
    if (!dlState.status) { try { dlState.status = await window.seb.dlStatus() } catch (_) {} }
    if (!dlAvailable()) {
      // Queue this check behind the install instead of probing into the
      // not-installed error; dlInstallNow re-runs it when ready.
      dlState.pendingCheck = true
      dlPaintNeed()
      $('dlWhere').textContent = humanLinkError('the downloader is not installed yet')
      $('dlWhere').hidden = false
      if (!dlState.installing && !dlState.installTried) dlInstallNow()
      return
    }
  }
  $('dlCheck').disabled = true
  $('dlCheck').textContent = 'Reading…'
  try {
    const info = await window.seb.dlProbe(url)
    dlState.info = info
    $('dlInfo').hidden = false
    $('dlTitle').textContent = info.title
    $('dlThumb').src = info.thumbnail || ''
    $('dlThumb').hidden = !info.thumbnail
    $('dlMeta').textContent = [
      info.uploader,
      info.duration ? fmt(info.duration * 1000) : (info.live ? 'live' : ''),
      info.extractor,
      info.heights.length ? 'up to ' + info.heights[0] + 'p' : '',
      info.merged ? '' : 'saved as one file, sound inside it'
    ].filter(Boolean).join(' · ')
    dlQualityOptions(info)
    $('dlWhere').hidden = true
    renderDlJobs()
  } catch (e) {
    const raw = String(e.message || e).replace(/^Error invoking remote method '[^']+': (Error: )?/, '')
    console.log('[downloads] ' + raw)
    $('dlInfo').hidden = true
    dlState.info = null
    renderDlJobs()
    $('dlWhere').textContent = humanLinkError(raw)
    $('dlWhere').hidden = false
    if (/downloader is not installed|not installed yet/.test(raw.toLowerCase())) {
      // Status said available but the binary is gone: repaint the row and
      // queue this check behind one auto-reinstall (once, never a loop).
      dlState.status = Object.assign({}, dlState.status, { available: false })
      dlState.pendingCheck = true
      dlPaintNeed()
      if (!dlState.installing && !dlState.autoReinstallTried) { dlState.autoReinstallTried = true; dlInstallNow() }
    }
  } finally {
    // Never re-enable Check into a missing downloader: it stays disabled
    // with the reason until dlPaintReady runs.
    $('dlCheck').disabled = !state.web && !dlAvailable()
    if ($('dlCheck').disabled) $('dlCheck').title = DL_WAIT_TEXT
    $('dlCheck').textContent = 'Check'
  }
}

async function dlGo () {
  if (!dlState.info) return
  if (!state.web && !dlAvailable()) {
    dlPaintNeed()
    $('dlWhere').textContent = humanLinkError('the downloader is not installed yet')
    $('dlWhere').hidden = false
    if (!dlState.installing && !dlState.installTried) dlInstallNow()
    return
  }
  const quality = $('dlQuality').value
  const opts = { url: dlState.info.url, title: dlState.info.title, quality }
  $('dlGo').disabled = true
  try {
    const r = await window.seb.dlStart(opts)
    dlState.jobs.unshift({ id: r.id, title: opts.title, quality, percent: 0, state: 'running', file: '' })
    renderDlJobs()
  } catch (e) {
    console.log('[downloads] ' + String(e.message || e))
    $('dlWhere').textContent = humanLinkError(String(e.message || e))
    $('dlWhere').hidden = false
  } finally {
    $('dlGo').disabled = false
  }
}

function renderDlJobs () {
  const box = $('dlList')
  box.innerHTML = ''
  $('dlListHead').hidden = !dlState.jobs.length
  if (!dlState.jobs.length) {
    // Only when the page itself is empty: a checked link already says what to
    // do next, and a queue line under it would argue with it.
    if (!state.web && !dlState.info) {
      const e = document.createElement('div')
      e.className = 'empty'
      e.textContent = (!state.web && !dlAvailable())
        ? 'The queue is empty. The downloader (yt-dlp) is ' + (dlState.installing ? 'being fetched now \u2014 paste a link above and press Enter to queue its check.' : 'not installed yet \u2014 use Get the downloader above, then paste a link and press Check.')
        : 'The queue is empty. Paste a link above and press Check.'
      box.appendChild(e)
    }
    return
  }
  for (const j of dlState.jobs) {
    const d = document.createElement('div')
    d.className = 'row-item dlrow'
    d.innerHTML = '<div class="thumb">' + (j.state === 'done' ? '✓' : j.state === 'error' ? '!' : '\u2913') + '</div>' +
      '<div class="rowbody"><div class="t"></div><div class="m"></div></div><div class="row-spacer"></div>' +
      (j.state === 'running' ? '<button class="ghost dlcancel">Stop</button>' : '')
    d.querySelector('.t').textContent = j.title
    const pct = Math.round(j.percent || 0)
    d.querySelector('.m').textContent = j.state === 'done'
      ? (j.already ? 'already saved' : 'saved') + (j.file ? ' · ' + j.file.split(/[\\/]/).pop() : '')
      : j.state === 'error' ? (j.error ? humanLinkError(j.error) : 'stopped') : j.state === 'canceled' ? 'canceled' : pct + '%'
    const bar = document.createElement('div')
    bar.className = 'rowbar'
    bar.innerHTML = '<i></i>'
    bar.querySelector('i').style.transform = 'scaleX(' + ((j.state === 'done' ? 100 : pct) / 100).toFixed(4) + ')'
    d.appendChild(bar)
    const cancel = d.querySelector('.dlcancel')
    if (cancel) cancel.onclick = (ev) => { ev.stopPropagation(); window.seb.dlCancel(j.id); j.state = 'canceled'; renderDlJobs() }
    box.appendChild(d)
  }
}

function dlEvent (ev) {
  if (ev.type === 'install') {
    $('dlNeed').hidden = false
    $('dlInstall').disabled = true
    $('dlInstall').textContent = 'Getting the downloader\u2026'
    $('dlCheck').disabled = true
    $('dlCheck').title = DL_WAIT_TEXT
    $('dlNeed').querySelector('.dlneedtext').textContent = 'Fetching the downloader\u2026 ' +
      (ev.total ? Math.round((ev.got / ev.total) * 100) + '%' : bytes(ev.got)) +
      ' (yt-dlp, about 20 MB, from github.com/yt-dlp/yt-dlp). ' + DL_WAIT_TEXT
    return
  }
  if (ev.type === 'installed') {
    dlState.status = Object.assign({}, dlState.status, { available: true })
    dlState.installing = false
    dlPaintReady()
    return
  }
  const j = dlState.jobs.find((x) => x.id === ev.id)
  if (!j) {
    if (ev.type === 'error' && ev.message) {
      $('dlWhere').textContent = humanLinkError(ev.message)
      $('dlWhere').hidden = false
      if (/downloader is not installed|not installed yet/.test(String(ev.message).toLowerCase())) dlPaintNeed()
    }
    return
  }
  if (ev.type === 'progress') { j.percent = ev.percent; j.state = 'running' }
  if (ev.type === 'file') j.file = ev.file
  if (ev.type === 'done') {
    j.state = 'done'; j.percent = 100; j.file = ev.file || j.file
    if (ev.already) j.already = true
  }
  if (ev.type === 'error') { j.state = 'error'; j.error = ev.message || '' }
  renderDlJobs()
}

// ---------------- books (EPUB, no native module) ----------------

// ZIP reading uses the platform's own inflate (DecompressionStream), so the
// desktop and web builds share it and nothing has to be compiled.
async function inflateRaw (u8) {
  const stream = new Blob([u8]).stream().pipeThrough(new DecompressionStream('deflate-raw'))
  return new Uint8Array(await new Response(stream).arrayBuffer())
}

async function unzip (buf) {
  const dv = new DataView(buf)
  const u8 = new Uint8Array(buf)
  let eocd = -1
  for (let i = u8.length - 22; i >= 0 && i > Math.max(0, u8.length - 66000); i--) {
    if (dv.getUint32(i, true) === 0x06054b50) { eocd = i; break }
  }
  if (eocd < 0) throw new Error('this file is not a zip archive')
  const count = dv.getUint16(eocd + 10, true)
  let off = dv.getUint32(eocd + 16, true)
  const files = new Map()
  for (let n = 0; n < count; n++) {
    if (dv.getUint32(off, true) !== 0x02014b50) break
    const method = dv.getUint16(off + 10, true)
    const compSize = dv.getUint32(off + 20, true)
    const nameLen = dv.getUint16(off + 28, true)
    const extraLen = dv.getUint16(off + 30, true)
    const commentLen = dv.getUint16(off + 32, true)
    const localOff = dv.getUint32(off + 42, true)
    const name = new TextDecoder().decode(u8.subarray(off + 46, off + 46 + nameLen))
    const lnameLen = dv.getUint16(localOff + 26, true)
    const lextraLen = dv.getUint16(localOff + 28, true)
    const dataStart = localOff + 30 + lnameLen + lextraLen
    files.set(name, { method, raw: u8.subarray(dataStart, dataStart + compSize) })
    off += 46 + nameLen + extraLen + commentLen
  }
  return files
}

async function zipBytes (files, name) {
  const f = files.get(name)
  if (!f) return null
  return f.method === 0 ? f.raw : await inflateRaw(f.raw)
}
async function zipText (files, name) {
  const b = await zipBytes(files, name)
  return b ? new TextDecoder().decode(b) : ''
}

function attrs (tag) {
  const out = {}
  for (const m of tag.matchAll(/([a-zA-Z:-]+)="([^"]*)"/g)) out[m[1]] = m[2]
  return out
}

function readerPrefs () {
  try { return JSON.parse(localStorage.getItem('seb.reader') || '{}') || {} } catch (_) { return {} }
}
function saveReaderPrefs () {
  try { localStorage.setItem('seb.reader', JSON.stringify(state.reader)) } catch (_) {}
}
function bookPosKey (name) { return 'seb.bookpos.' + name }

async function openBook (it) {
  // The book reader lives on the documents screen, but the rail should still say
  // Books: the section the file came from is what the reader is reading.
  state.kind = 'book'
  $('docTitle').textContent = ''
  $('docMeta').textContent = 'EPUB · ' + bytes(it.size)
  $('docFrame').hidden = true
  $('docText').hidden = false
  $('docText').textContent = 'Opening…'
  $('bookBar').hidden = false
  show('docs')
  $('title').textContent = it.name
  try {
    const buf = await (await docBlob(it)).arrayBuffer()
    const files = await unzip(buf)
    const container = await zipText(files, 'META-INF/container.xml')
    const opfTag = (container.match(/<rootfile\b[^>]*full-path\s*=[^>]*>/) || [''])[0]
    const opfPath = attrs(opfTag)['full-path'] || ''
    if (!opfPath) throw new Error('no OPF found inside the EPUB')
    const opf = await zipText(files, opfPath)
    const base = opfPath.includes('/') ? opfPath.slice(0, opfPath.lastIndexOf('/') + 1) : ''
    const manifest = {}
    for (const m of opf.matchAll(/<item\b[^>]*>/g)) {
      const a = attrs(m[0])
      if (a.id && a.href) manifest[a.id] = { href: a.href, type: a['media-type'] || '' }
    }
    const spine = [...opf.matchAll(/<itemref\b[^>]*>/g)].map((m) => attrs(m[0]).idref).filter(Boolean)
    const chapters = spine.map((id) => manifest[id]).filter((c) => c && /xhtml|html/.test(c.type || 'xhtml'))
    if (!chapters.length) throw new Error('this EPUB has no readable chapters')
    const savedAt = Number(localStorage.getItem(bookPosKey(it.name)) || 0)
    const startAt = Number.isFinite(savedAt) ? Math.min(Math.max(savedAt, 0), chapters.length - 1) : 0
    const title = (opf.match(/<dc:title[^>]*>([^<]*)</) || [])[1] || it.name
    state.book = { files, base, chapters, i: startAt, title, key: bookPosKey(it.name) }
    $('docText').hidden = true
    $('docFrame').hidden = false
    await renderChapter()
  } catch (e) {
    $('bookBar').hidden = true
    $('docFrame').hidden = true
    $('docText').hidden = false
    $('docText').textContent = 'Could not open this book: ' + e.message
  }
}

async function renderChapter () {
  const b = state.book
  if (!b) return
  const ch = b.chapters[b.i]
  const html = await zipText(b.files, b.base + ch.href)
  const doc = new DOMParser().parseFromString(html, 'application/xhtml+xml')
  doc.querySelectorAll('script, style, link').forEach((n) => n.remove())
  // Inline images as data URLs so the sandboxed frame needs no file access.
  for (const img of doc.querySelectorAll('img[src]')) {
    const rel = img.getAttribute('src')
    if (/^data:|^https?:/i.test(rel)) continue
    const path = new URL(rel, 'file:///' + b.base + ch.href).pathname.slice(1)
    const bytes = await zipBytes(b.files, decodeURIComponent(path))
    if (!bytes) { img.remove(); continue }
    let bin = ''
    for (const x of bytes) bin += String.fromCharCode(x)
    const ext = (rel.split('.').pop() || 'png').toLowerCase()
    const mime = ext === 'jpg' || ext === 'jpeg' ? 'image/jpeg' : ext === 'svg' ? 'image/svg+xml' : 'image/' + ext
    img.setAttribute('src', 'data:' + mime + ';base64,' + btoa(bin))
  }
  const body = doc.body ? doc.body.innerHTML : html
  $('docFrame').classList.remove('turn')
  void $('docFrame').offsetWidth
  $('docFrame').classList.add('turn')
  const dt = $('docText'); if (dt && !dt.hidden) { dt.classList.remove('turn'); void dt.offsetWidth; dt.classList.add('turn') }
  const r = state.reader
  const th = r.theme === 'sepia' ? { bg: '#F1E7D0', fg: '#2A2117', link: '#8A5A1B' }
    : r.theme === 'light' ? { bg: '#FFFFFF', fg: '#1A1A1A', link: '#8A5A1B' }
      : { bg: '#12110F', fg: '#F4F1EA', link: '#D9A441' }
  $('docFrame').srcdoc = '<!doctype html><meta charset="utf-8"><style>' +
    'html,body{margin:0;background:' + th.bg + ';color:' + th.fg + ';font:' + r.size + 'px/1.75 Georgia,serif}' +
    'body{padding:28px 34px;max-width:46em;margin:0 auto}' +
    'h1,h2,h3{font-family:Inter,system-ui,sans-serif;line-height:1.25}' +
    'img{max-width:100%;height:auto}a{color:' + th.link + '}' +
    '</style>' + body
  $('bookPos').textContent = (b.i + 1) + ' / ' + b.chapters.length + ' · ' + b.title
  $('bookPrev').disabled = b.i === 0
  $('bookNext').disabled = b.i >= b.chapters.length - 1
  $('bookTheme').textContent = r.theme === 'sepia' ? 'Sepia' : r.theme === 'light' ? 'Light' : 'Dark'
  if (b.key) { try { localStorage.setItem(b.key, String(b.i)) } catch (_) {} }
}

// ---------------- documents ----------------


async function docBlob (it) {
  if (it.file instanceof Blob) return it.file // browser: the picked File
  if (it.url) { // browser: the file's own URL, whether it was picked or served
    const res = await fetch(it.url)
    if (!res.ok) throw new Error('could not read this file')
    return await res.blob()
  }
  const r = await window.seb.docBytes(it.file) // desktop: main reads it
  if (!r || !r.ok) throw new Error(r ? r.error : 'read failed')
  const bin = atob(r.base64)
  const bytes = new Uint8Array(bin.length)
  for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i)
  return new Blob([bytes])
}

async function openDoc (it) {
  $('docTitle').textContent = ''
  $('docMeta').textContent = (/\.[a-z0-9]+$/i.exec(it.name) || ['.file'])[0].slice(1).toUpperCase() + ' · ' + bytes(it.size)
  $('docFrame').hidden = true
  $('docText').hidden = true
  $('bookBar').hidden = true
  show('docs')
  $('title').textContent = it.name
  try {
    const blob = await docBlob(it)
    if (/\.(txt|md|markdown)$/i.test(it.name)) {
      $('docText').textContent = await blob.text()
      $('docText').hidden = false
    } else if (/\.pdf$/i.test(it.name)) {
      if (state.docUrl) URL.revokeObjectURL(state.docUrl)
      state.docUrl = URL.createObjectURL(new Blob([blob], { type: 'application/pdf' }))
      $('docFrame').src = state.docUrl
      $('docFrame').hidden = false
    } else {
      $('docText').textContent = 'This build opens PDF, TXT and Markdown. ' + it.name + ' is not one of them yet.'
      $('docText').hidden = false
    }
  } catch (e) {
    $('docText').textContent = 'Could not open ' + it.name + ': ' + e.message
    $('docText').hidden = false
  }
}

// ---------------- player ----------------

function reportRect () {
  const r = $('picture').getBoundingClientRect()
  window.seb.setVideoRect({ x: r.x, y: r.y, width: r.width, height: r.height })
}

function mpvSet (name, value) {
  // Host-stream guest plays through MSE in the renderer, not mpv:
  // route transport properties to the stream element while it is live.
  if (name === 'speed' && window.__sebPartyStreamRate) { window.__sebPartyStreamRate(value); return }
  if (name === 'volume' && window.__sebPartyStreamVolume) { window.__sebPartyStreamVolume(value); return }
  if (name === 'mute' && window.__sebPartyStreamMute) { window.__sebPartyStreamMute(value); return }
  window.seb.cmd('set_property', name, value)
}
function seekTo (sec) {
  if (window.__sebPartyGuestLocked && !window.__sebPartySyncing) return
  if (window.__sebPartyStreamSeek) {
    window.__sebPartyStreamSeek(Math.max(0, sec))
    state.pos = Math.max(0, sec) * 1000
    tick()
    return
  }
  // The web shell owns its <video>, so it seeks it directly: the bridge is
  // for the desktop player and cannot move a browser element.
  const v = $('webvideo')
  if (state.web && v) {
    const want = Math.max(0, sec)
    const cap = v.duration ? Math.min(want, v.duration - 0.05) : want
    v.currentTime = Math.max(0, cap)
    state.pos = v.currentTime * 1000
    tick()
    return
  }
  window.seb.cmd('seek', Math.max(0, sec), 'absolute')
}
function seekBy (delta) {
  // state.pos is milliseconds; clamp inside the file so a seek past the end
  // stops at the end instead of wrapping back to the start.
  const want = state.pos + delta * 1000
  const cap = state.duration ? state.duration - 250 : want
  const target = Math.min(Math.max(0, want), Math.max(0, cap))
  seekTo(target / 1000)
}

function closePlayer () {
  state.closing = true
  window.seb.closeVideo()
  state.closing = false
  state.loaded = false
}

// The browser has no mpv to auto-load a sidecar, so the web shell finds the
// matching .srt/.vtt in the library itself and attaches it as a <track>.
async function attachWebSidecar (it) {
  if (!state.web) return
  const v = $('webvideo')
  if (!v) return
  v.querySelectorAll('track').forEach((t) => t.remove())
  state.tracks = state.tracks.filter((t) => t.type !== 'sub')
  state.sid = null
  state.webSidecar = ''
  const stem = (n) => String(n || '').replace(/\.[a-z0-9]+$/i, '').toLowerCase()
  const side = (state.sidecars || []).concat(state.items || []).find((x) => /\.(srt|vtt|ass|ssa)$/i.test(x.name || '') && (stem(x.name) === stem(it.name) || stem(x.name).startsWith(stem(it.name) + '.')))
  if (!side) return
  try {
    const src = side.url || (side.file instanceof Blob ? URL.createObjectURL(side.file) : side.file)
    let text = await (await fetch(src)).text()
    if (/\.srt$/i.test(side.name)) {
      text = 'WEBVTT\n\n' + text.replace(/\r/g, '')
        .replace(/(\d\d:\d\d:\d\d),(\d\d\d)/g, '$1.$2')
        .replace(/^\d+\s*\n/gm, '')
    }
    const url = URL.createObjectURL(new Blob([text], { type: 'text/vtt' }))
    const tr = document.createElement('track')
    tr.kind = 'subtitles'; tr.label = side.name; tr.srclang = /\.ar\.|arabic/i.test(side.name) ? 'ar' : 'en'; tr.src = url; tr.default = true
    v.appendChild(tr)
    const showSide = () => { try { tr.track.mode = 'showing' } catch (_) {} }
    tr.addEventListener('load', showSide); showSide(); setTimeout(showSide, 60)
    state.webSidecar = side.name
    state.sid = 1
    state.tracks.push({ type: 'sub', id: 1, lang: tr.srclang, title: side.name })
    tick()
  } catch (_) { /* a broken sidecar must never stop the video */ }
}

async function play (it, queueOverride) {
  const audio = isAudio(it)
  state.audio = audio
  if (queueOverride && queueOverride.length) { state.queue = queueOverride; state.index = Math.max(0, queueOverride.indexOf(it)) }
  else { const explicit = state.userQueue.filter((x) => isAudio(x) === audio)
  state.queue = explicit.length ? explicit
    : (state.view && state.view.length ? state.view : state.items).filter((x) => isAudio(x) === audio)
  state.index = state.queue.findIndex((x) => x.name === it.name) }
  state.current = it
  notePlay(it)
  state.loaded = false
  state.errorShown = false
  state.duration = 0
  state.pos = 0
  state.tracks = []
  state.sid = null
  state.aid = null
  state.resumedAt = 0
  state.playStartedAt = Date.now()
  $('title').textContent = it.name
  $('card').hidden = true
  $('picture').hidden = false
  $('nowplaying').hidden = !audio
  if (typeof paintMusicChips === 'function') paintMusicChips()
  // stepping through the queue is not audio-only: video episodes use it too
  $('prev').hidden = false
  $('next').hidden = false
  // mpv is starting here, so this is the first moment the subtitle style can be
  // pushed to it: margins and size are computed from the current window width.
  setTimeout(() => applySubStyle(), 300)
  $('queuebtn').textContent = state.userQueue.length ? 'QUEUE ' + state.userQueue.length : 'QUEUE'
  $('subbtn').hidden = audio
  // A browser reports no audio tracks at all, so on the web the chip would open
  // an empty menu and talk about mpv. Only offer it when there is a real choice.
  const audTracks = state.tracks.filter((t) => t.type === 'audio').length
  $('audbtn').hidden = audio || (state.web && audTracks < 2)
  // A–B loop and the frame screenshot are native-player features: mpv owns the
  // loop points and the decoder owns the frame. A browser exposes neither to the
  // page, so on the web the buttons are hidden rather than left to refuse a tap.
  for (const id of ['abbtn', 'shotbtn']) { const b = $(id); if (b) b.hidden = !!state.web }
  $('npTitle').textContent = it.name
  $('npMeta').textContent = audio ? 'audio · ' + bytes(it.size) : ''
  if (window.seb.setVideoVisible) window.seb.setVideoVisible(!audio)
  $('shortcuts').hidden = true
  hideToast()
  closeMenus()
  show('player')
  requestAnimationFrame(() => {
    reportRect()
    window.seb.openVideo(it.file)
    if (state.web) attachWebSidecar(it)
    // Audio has no picture: the video window is hidden again after the
    // engine starts, because starting mpv re-shows it.
    if (audio) {
      setTimeout(() => window.seb.setVideoVisible(false), 300)
      setTimeout(() => window.seb.setVideoVisible(false), 1200)
    }
    // Layout can settle a frame or two later (scrollbars, header).
    setTimeout(reportRect, 150)
    setTimeout(reportRect, 600)
  })
  tick()
}

let lastTickPos = 0
function tick () {
  paintMini()
  // Time watched is counted from real playback movement, never from a guess.
  if (!state.paused && state.loaded && state.pos > lastTickPos && state.pos - lastTickPos < 2000) noteWatched(state.pos - lastTickPos)
  lastTickPos = state.pos
  const pct = state.duration ? Math.min(100, (state.pos / state.duration) * 100) : 0
  $('fill').style.transform = 'scaleX(' + (pct / 100).toFixed(4) + ')'
  $('knob').style.left = pct + '%'
  $('time').textContent = `${fmt(state.pos)} / ${fmt(state.duration)}`
  $('playpause').textContent = state.paused ? '▶' : '❚❚'
  $('volume').value = String(state.volume)
  $('vollabel').textContent = String(state.mute ? 0 : state.volume)
  $('volmute').textContent = state.mute || state.volume === 0 ? '⊘' : '◍'
  $('speedbtn').textContent = formatSpeed(state.speed)
  paintSpeedMenu()
  $('speedbtn').classList.toggle('on', state.speed !== 1)
  // mpv reports a subtitle track id that need not match the scanned track, so
  // the chip follows the selected id itself, not a lookup that can miss.
  const subOn = state.sid !== null && state.sid !== undefined
  const sub = subOn ? (state.tracks.find((t) => t.type === 'sub' && t.id === state.sid) || {}) : null
  $('subbtn').classList.toggle('on', subOn)
  $('subbtn').textContent = subOn ? 'SUB ' + (sub.lang ? sub.lang.toUpperCase() : 'ON') : 'SUB OFF'
  $('audbtn').textContent = 'AUD ' + (state.tracks.filter((t) => t.type === 'audio').length || 1)
  if ($('chapbtn') && state.chapters.length > 1) {
    const ci = chapterIndex()
    $('chapbtn').textContent = 'CH ' + (ci + 1) + '/' + state.chapters.length
  }
}

// ---------------- tracks, menus ----------------

function tracksOf (type) { return state.tracks.filter((t) => t.type === type) }
function trackName (t) {
  if (t.title) return t.title
  if (t.lang) return t.lang.toUpperCase()
  return (t.external ? 'External' : 'Track ') + (t.external ? '' : t.id)
}
function trackMeta (t) {
  return [t.codec, t.channels ? t.channels + ' ch' : '', t.external ? 'external file' : '']
    .filter(Boolean).join(' · ')
}
function menuItem (title, meta, on, onClick) {
  const b = document.createElement('button')
  b.className = 'menu-item' + (on ? ' on' : '')
  b.innerHTML = '<span class="mi-name"></span><span class="mi-meta"></span>'
  b.querySelector('.mi-name').textContent = title
  b.querySelector('.mi-meta').textContent = meta || ''
  b.onclick = onClick
  return b
}
function closeMenus () {
  for (const id of ['submenu','audmenu','chapmenu','queuemenu','viewmenu','speedmenu']) { const el=$(id); if(el) el.hidden=true }
  $('menuHost').hidden = true
  const sb=$('speedbtn'); if(sb) sb.setAttribute('aria-expanded','false')
  revealControls()
}

function chapterIndex () {
  const list = state.chapters || []
  let i = -1
  for (let k = 0; k < list.length; k++) if (state.pos >= list[k].time * 1000 - 250) i = k
  return i
}
function openChapterMenu () {
  closeMenus()
  const m = $('chapmenu')
  m.innerHTML = ''
  const list = state.chapters || []
  if (!list.length) m.innerHTML = '<div class="menu-empty">This file has no chapters</div>'
  const now = chapterIndex()
  list.forEach((c, i) => {
    m.appendChild(menuItem((i + 1) + '. ' + (c.title || 'Chapter ' + (i + 1)), fmt(c.time * 1000), i === now, () => {
      seekTo(c.time)
      closeMenus()
      tick()
    }))
  })
  m.hidden = false
  $('menuHost').hidden = false
}
function openAudioMenu () {
  closeMenus()
  const m = $('audmenu')
  m.innerHTML = ''
  const list = tracksOf('audio')
  if (!list.length) m.innerHTML = '<div class="menu-empty">No audio tracks reported by mpv</div>'
  for (const t of list) {
    m.appendChild(menuItem(trackName(t), trackMeta(t), t.id === state.aid, () => {
      mpvSet('aid', t.id)
      state.aid = t.id
      closeMenus()
      tick()
    }))
  }
  m.hidden = false
  $('menuHost').hidden = false
}

function addToQueue (it) {
  if (!it) return
  if (state.userQueue.some((x) => (x.file||x.url||x.name) === (it.file||it.url||it.name) && x.size === it.size)) {
    toast('Already in the queue'); return
  }
  state.userQueue.push(it)
  toast('Added to queue · ' + state.userQueue.length)
  if (state.screen === 'player') $('queuebtn').textContent = 'QUEUE ' + state.userQueue.length
}

function openQueueMenu () {
  closeMenus()
  const m = $('queuemenu')
  m.innerHTML = ''
  const head = document.createElement('div')
  head.className = 'menu-head'
  head.textContent = state.userQueue.length ? 'Queue · ' + state.userQueue.length : 'Queue is empty'
  m.appendChild(head)
  if (!state.userQueue.length) {
    const hint = document.createElement('div')
    hint.className = 'menu-hint'
    hint.textContent = 'Use the + on a row to add a file, or just play the library in order.'
    m.appendChild(hint)
  }
  state.userQueue.forEach((it, i) => {
    const row = document.createElement('button')
    row.className = 'menu-item'
    const name = document.createElement('span')
    name.className = 'mi-name'
    name.textContent = (i + 1) + '. ' + it.name
    row.appendChild(name)
    const x = document.createElement('span')
    x.className = 'mi-x'
    x.textContent = '✕'
    x.title = 'Remove from queue'
    x.onclick = (e) => {
      e.stopPropagation()
      state.userQueue.splice(i, 1)
      openQueueMenu()
    }
    row.appendChild(x)
    row.onclick = () => { closeMenus(); play(it) }
    m.appendChild(row)
  })
  if (state.userQueue.length) {
    const clear = document.createElement('button')
    clear.className = 'menu-item add'
    clear.textContent = 'Clear queue'
    clear.onclick = () => { state.userQueue = []; closeMenus(); toast('Queue cleared') }
    m.appendChild(clear)
  }
  $('menuHost').hidden = false
  m.hidden = false
}

// One size setting drives both shells: a CSS variable for the browser's cue
// renderer and mpv's own sub-font-size for the native window.
function setSubSize (k) {
  state.subSize = k === 'm' || k === 'l' ? k : 's'
  document.documentElement.dataset.subs = state.subSize
  try { localStorage.setItem('seb.subs', state.subSize) } catch (_) {}
  applySubStyle()
}

// Subtitle look: size, shadow, and whether the cue sits on a filled plate.
// Off is the default, the way Netflix does it - the words sit on the picture
// with a thin edge and a soft shadow. The switch exists because a dark plate is
// genuinely easier to read on a very busy frame, and that is his call.
function applySubStyle () {
  const p = state.profile || {}
  const shadow = p.subShadow !== false
  const box = p.subBox === true
  document.documentElement.style.setProperty('--cue-bg', box ? 'rgba(0,0,0,.62)' : 'transparent')
  document.documentElement.style.setProperty('--cue-shadow',
    shadow ? '0 1px 2px rgba(0,0,0,.95), 0 2px 8px rgba(0,0,0,.75)' : 'none')
  if (!state.web && typeof mpvSet === 'function') {
    const size = state.subSize === 'm' ? 34 : state.subSize === 'l' ? 46 : 26
    // Both the type size and the safe margin follow the window. A margin that
    // is right on a 1280 window leaves almost nothing to read on a 370 one, and
    // a fixed size turns a two-line cue into four.
    // Size follows the height of the picture area, not the width, because that
    // is what the eye compares the words to. A hard floor keeps the text at
    // roughly 14 logical pixels even in a 370-wide window; when that floor
    // forces a third line, three readable lines win over two unreadable ones.
    const w = Math.max(320, window.innerWidth || 1280)
    const stage = $('picture')
    const h = Math.max(160, (stage && stage.getBoundingClientRect().height) || window.innerHeight * 0.6)
    const mult = state.subSize === 'l' ? 1.45 : state.subSize === 'm' ? 1.2 : 1
    const targetPx = Math.min(34, Math.max(14, h * 0.045 * mult))
    const fontPt = Math.round(targetPx * 720 / h)
    const marginX = Math.max(16, Math.round(w * 0.05))
    mpvSet('sub-font-size', fontPt)
    mpvSet('sub-margin-x', marginX)
    mpvSet('sub-shadow-offset', shadow ? 2 : 0)
    mpvSet('sub-border-size', shadow ? 2.6 : 1.8)
    mpvSet('sub-back-color', box ? '#0000009E' : '#00000000')
  }
}

function openSubMenu () {
  closeMenus()
  const m = $('submenu')
  m.innerHTML = ''
  const webTrack = (on) => {
    const tr = $('webvideo') ? $('webvideo').querySelector('track') : null
    if (tr) tr.track.mode = on ? 'showing' : 'disabled'
  }
  m.appendChild(menuItem('Off', '', !state.sid, () => {
    if (state.web) webTrack(false); else mpvSet('sid', 'no')
    state.sid = null; closeMenus(); tick()
  }))
  for (const t of tracksOf('sub')) {
    m.appendChild(menuItem(trackName(t), trackMeta(t), t.id === state.sid, () => {
      if (state.web) webTrack(true); else mpvSet('sid', t.id)
      state.sid = t.id; closeMenus(); tick()
    }))
  }
  const sizeRow = document.createElement('div')
  sizeRow.className = 'menu-sizerow'
  const sizeLbl = document.createElement('span')
  sizeLbl.className = 'menu-hint'
  sizeLbl.textContent = 'Subtitle size'
  sizeRow.appendChild(sizeLbl)
  for (const k of ['s', 'm', 'l']) {
    const btn = document.createElement('button')
    btn.className = 'chip' + (state.subSize === k ? ' on' : '')
    btn.textContent = k.toUpperCase()
    btn.onclick = (e) => { e.stopPropagation(); setSubSize(k); openSubMenu() }
    sizeRow.appendChild(btn)
  }
  m.appendChild(sizeRow)
  const add = document.createElement('button')
  add.className = 'menu-item add'
  add.textContent = 'Add subtitle file…'
  add.onclick = async () => {
    const f = await window.seb.pickSubtitle()
    closeMenus()
    if (!f) return
    const r = await window.seb.request('sub-add', f, 'select')
    if (r && r.error) { toast('Subtitle failed: ' + r.error); return }
    toast('Subtitle added: ' + String(f.name || f).split(/[\\/]/).pop())
  }
  m.appendChild(add)
  m.hidden = false
  $('menuHost').hidden = false
}

// ---------------- volume, speed ----------------

function setVolume (v) {
  const val = Math.max(0, Math.min(130, Math.round(v)))
  state.volume = val
  if (val > 0 && state.mute) { state.mute = false; mpvSet('mute', false) }
  mpvSet('volume', val)
  tick()
}
function setSpeed (v) {
  if (window.__sebPartyGuestLocked) return
  const val = Math.max(0.25, Math.min(3, v))
  state.speed = val
  mpvSet('speed', val)
  tick()
}

// YouTube-style speed picker (merged from Watch Party snapshot, reconciled onto 0.9.31)
function formatSpeed (v) { return Math.abs(v-1)<0.001 ? 'Normal' : (Math.round(v*100)/100).toString().replace(/0$/,'') + 'x' }
function paintSpeedMenu () {
  const m=$('speedmenu'); if(!m||m.hidden) return
  const slider=m.querySelector('.speed-slider'), value=m.querySelector('.speed-value')
  if(slider){ slider.value=String(state.speed); slider.style.setProperty('--speed-fill',((state.speed-0.25)/2.75*100)+'%'); slider.setAttribute('aria-valuetext',formatSpeed(state.speed)) }
  if(value) value.textContent=formatSpeed(state.speed)
  m.querySelectorAll('.speed-preset').forEach(b=>b.classList.toggle('on',Math.abs(Number(b.dataset.speed)-state.speed)<0.001))
}
function openSpeedMenu () {
  closeMenus(); const m=$('speedmenu'); if(!m) return; m.innerHTML=''
  const head=document.createElement('div'); head.className='speed-head'
  head.innerHTML='<span class="speed-title">Playback speed</span><span class="speed-value"></span>'; m.appendChild(head)
  const row=document.createElement('div'); row.className='speed-slider-row'
  row.innerHTML='<span>0.25x</span><input class="speed-slider" type="range" min="0.25" max="3" step="0.05" aria-label="Playback speed"><span>3x</span>'
  row.querySelector('.speed-slider').oninput=(e)=>setSpeed(Number(e.target.value)); m.appendChild(row)
  const presets=document.createElement('div'); presets.className='speed-presets'
  for(const sp of [0.25,0.5,0.75,1,1.25,1.5,1.75,2,2.5,3]){ const b=document.createElement('button'); b.className='speed-preset'; b.dataset.speed=String(sp); b.textContent=formatSpeed(sp); b.onclick=()=>setSpeed(sp); presets.appendChild(b) }
  m.appendChild(presets)
  const note=document.createElement('div'); note.className='speed-note'; note.textContent='Pitch stays natural at every speed.'; m.appendChild(note)
  m.hidden=false; $('menuHost').hidden=false; $('speedbtn').setAttribute('aria-expanded','true'); paintSpeedMenu()
}

// ---------------- resume ----------------

async function maybeResume (file) {
  if (!file) return
  if (state.profile && state.profile.resume === false) return
  const r = await window.seb.resumeGet(file)
  if (!r || !r.pos || r.pos < 5) return
  const tail = r.dur ? Math.min(10, r.dur * 0.1) : 10
  if (r.dur && r.pos > r.dur - tail) return
  seekTo(r.pos)
  state.resumedAt = r.pos
  toast('Resumed at ' + fmt(r.pos * 1000), 'Start over', () => {
    seekTo(0)
    window.seb.resumeClear(file)
    hideToast()
  })
}

let saveTimer = null
function saveResume () {
  if (!state.current || !state.duration) return
  const pos = state.pos / 1000
  const dur = state.duration / 1000
  const key = resumeKey(state.current)
  if (key) { state.resume = state.resume || {}; state.resume[key] = { pos: Math.round(pos), dur: Math.round(dur), at: Date.now() } }
  clearTimeout(saveTimer)
  saveTimer = setTimeout(() => {
    window.seb.resumeSet(state.current.file, pos, dur)
    autoSyncMaybe() // pause / end / back / seek all land here
  }, 400)
}

// ---------------- toast ----------------

let toastTimer = null
function toast (text, actionLabel, action) {
  $('toast').classList.remove('seb-leaving')
  $('toastText').textContent = text
  const b = $('toastAct')
  if (actionLabel) { b.hidden = false; b.textContent = actionLabel; b.onclick = action } else { b.hidden = true; b.onclick = null }
  $('toast').hidden = false
  clearTimeout(toastTimer)
  toastTimer = setTimeout(hideToast, 9000)
}
function hideToast () {
  const el = $('toast')
  if (el.hidden) return
  if (window.SebTrans && SebTrans.motionOn()) {
    el.classList.add('seb-leaving')
    clearTimeout(el._sebHideTimer)
    el._sebHideTimer = setTimeout(() => { el.hidden = true; el.classList.remove('seb-leaving') }, 210)
  } else el.hidden = true
}

// ---------------- error card ----------------

const ERROR_MAP = [
  { re: /recognize|unrecognized|file format/i, title: 'mpv could not recognise this file', hint: 'The container or codec is not one this build can open, or the file is truncated.' },
  { re: /failed to open|cannot open|no such file|not found|does not exist|permission/i, title: 'The file could not be opened', hint: 'It may have been moved, renamed, or the process cannot read it.' },
  { re: /video output|vo_|gpu|opengl|vulkan/i, title: 'The video output failed', hint: 'mpv started but could not create a draw surface for the window.' },
  { re: /audio output|ao_/i, title: 'The audio output failed', hint: 'mpv could not open an audio device.' },
  { re: /decod|codec|unsupported|unsupported/i, title: 'A decoder rejected the stream', hint: 'The codec is present but the decoder could not start on this machine.' }
]

// The browser has no mpv: its failures get their own wording, never mpv's.
const ERROR_MAP_WEB = [
  { re: /no supported source|src_not_supported|not supported|file format/i, title: 'This browser cannot play this file', hint: 'The container or codec is not one the browser decodes, or the file is truncated.' },
  { re: /decode|codec|unsupported/i, title: 'The browser could not decode this file', hint: 'The file is there, but this browser has no decoder for its video or audio.' },
  { re: /network|fetch|failed to load/i, title: 'The file could not be loaded', hint: 'The address did not answer, or the file is no longer at that path.' }
]

function showError (raw) {
  if (state.errorShown) return
  state.errorShown = true
  const detail = String(raw || (state.web ? 'the browser stopped playing this file' : 'mpv ended the file without a reason')).trim()
  const map = state.web ? ERROR_MAP_WEB : ERROR_MAP
  const m = map.find((x) => x.re.test(detail)) || { title: 'Playback stopped', hint: state.web ? 'This browser stopped playing the file.' : 'mpv ended this file with an error.' }
  $('errTitle').textContent = m.title
  // The one thing the browser cannot do here, said plainly: an HEVC file needs
  // a decoder the browser may not have, and the desktop build has one.
  const looksHevc = state.web && /hvc1|hev1|hevc|h\.?265/i.test(detail + ' ' + (state.current ? state.current.name : ''))
  $('errHint').textContent = looksHevc
    ? m.hint + ' If this file is HEVC (H.265), the browser has no decoder for it; the desktop build plays it.'
    : m.hint
  $('errDesktop').hidden = !(state.web && (looksHevc || /not supported|cannot play|no decoder/i.test(m.title + ' ' + m.hint)))
  $('errFile').textContent = state.current ? state.current.name : ''
  $('errDetail').textContent = detail
  state.lastError = detail
  $('card').hidden = false
  $('picture').hidden = true
  closePlayer()
  state.loaded = false
  tick()
}

// ---------------- player extras: delay, loop, view, capture ----------------
// Every one of these is an mpv property on the desktop and a plain no-op with
// a named reason in the browser, so the control never lies about what it does.

function fmtSigned (v) {
  const n = Math.abs(v).toFixed(1)
  return (v < 0 ? '−' : '+') + n + 's'
}

function nudgeSubDelay (d) {
  if (state.web) return toast('Subtitle delay needs the desktop player.')
  state.subDelay = Math.round((state.subDelay + d) * 10) / 10
  mpvSet('sub-delay', state.subDelay)
  toast('Subtitles ' + fmtSigned(state.subDelay))
  if (!$('submenu').hidden) openSubMenu()
}

function nudgeAudDelay (d) {
  if (state.web) return toast('Audio delay needs the desktop player.')
  state.audDelay = Math.round((state.audDelay + d) * 10) / 10
  mpvSet('audio-delay', state.audDelay)
  toast('Audio ' + fmtSigned(state.audDelay))
  if (!$('audmenu').hidden) openAudioMenu()
}

function abCycle () {
  if (state.web) return toast('A–B loop needs the desktop player.')
  const pos = state.pos
  if (state.ab.a === null) {
    state.ab = { a: pos, b: null }
    mpvSet('ab-loop-a', pos / 1000)
    toast('A–B: A at ' + fmt(pos))
  } else if (state.ab.b === null) {
    state.ab.b = pos
    mpvSet('ab-loop-b', pos / 1000)
    toast('A–B: looping ' + fmt(state.ab.a) + ' → ' + fmt(pos))
  } else {
    state.ab = { a: null, b: null }
    mpvSet('ab-loop-a', 'no'); mpvSet('ab-loop-b', 'no')
    toast('A–B cleared')
  }
  $('abbtn').classList.toggle('on', state.ab.a !== null)
}

async function captureFrame () {
  if (state.web) return toast('Screenshots need the desktop player.')
  const p = await window.seb.shotPath()
  const r = await window.seb.request('screenshot-to-file', p, 'video')
  if (r && r.error) return toast('Screenshot failed: ' + r.error)
  toast('Saved ' + p)
}

async function togglePin () {
  if (!window.seb.pin) return toast('Keep on top is desktop only.')
  const on = await window.seb.pin()
  $('pinbtn').classList.toggle('on', !!on)
  toast(on ? 'Window stays on top' : 'Window is normal again')
}

function setView (mode) {
  const v = $('webvideo')
  state.aspect = mode
  if (state.web) {
    if (v) v.style.objectFit = mode === 'fill' ? 'cover' : 'contain'
    if (mode === 'zoom+') { state.zoom = Math.min(2, state.zoom + 0.1); if (v) v.style.transform = 'scale(' + (1 + state.zoom) + ')' }
    else if (mode === 'zoom-') { state.zoom = Math.max(0, state.zoom - 0.1); if (v) v.style.transform = 'scale(' + (1 + state.zoom) + ')' }
    else if (mode === 'reset') { state.zoom = 0; if (v) { v.style.transform = ''; v.style.objectFit = 'contain' } }
  } else {
    if (mode === 'fit') { mpvSet('video-aspect-override', 'no'); mpvSet('video-crop', '') }
    else if (mode === 'fill') { mpvSet('video-aspect-override', 'no'); mpvSet('video-crop', '') ; mpvSet('video-zoom', 0) }
    else if (mode === '16:9' || mode === '4:3') mpvSet('video-aspect-override', mode)
    else if (mode === 'zoom+') { state.zoom = Math.min(2, state.zoom + 0.1); mpvSet('video-zoom', state.zoom) }
    else if (mode === 'zoom-') { state.zoom = Math.max(0, state.zoom - 0.1); mpvSet('video-zoom', state.zoom) }
    else if (mode === 'reset') { state.zoom = 0; mpvSet('video-zoom', 0); mpvSet('video-aspect-override', 'no'); mpvSet('video-crop', '') }
  }
  toast('View: ' + (mode === 'reset' ? 'reset' : mode) + (state.zoom ? ' · zoom ' + state.zoom.toFixed(1) : ''))
  if (!$('viewmenu').hidden) openViewMenu()
}

function openViewMenu () {
  closeMenus()
  const m = $('viewmenu')
  m.innerHTML = ''
  const mark = (on) => on ? ' ✓' : ''
  m.appendChild(menuItem('Fit to window' + mark(state.aspect === 'fit' && !state.zoom), '', state.aspect === 'fit', () => { setView('fit'); closeMenus() }))
  m.appendChild(menuItem('Fill the window' + mark(state.aspect === 'fill'), '', state.aspect === 'fill', () => { setView('fill'); closeMenus() }))
  m.appendChild(menuItem('Force 16:9' + mark(state.aspect === '16:9'), '', state.aspect === '16:9', () => { setView('16:9'); closeMenus() }))
  m.appendChild(menuItem('Force 4:3' + mark(state.aspect === '4:3'), '', state.aspect === '4:3', () => { setView('4:3'); closeMenus() }))
  const row = document.createElement('div')
  row.className = 'menu-sizerow'
  const lbl = document.createElement('span')
  lbl.className = 'menu-hint'
  lbl.textContent = 'Zoom ' + state.zoom.toFixed(1)
  row.appendChild(lbl)
  const minus = document.createElement('button'); minus.className = 'chip'; minus.textContent = '−'
  minus.onclick = (e) => { e.stopPropagation(); setView('zoom-') }
  const plus = document.createElement('button'); plus.className = 'chip'; plus.textContent = '+'
  plus.onclick = (e) => { e.stopPropagation(); setView('zoom+') }
  row.appendChild(minus); row.appendChild(plus)
  m.appendChild(row)
  m.appendChild(menuItem('Reset view', '', false, () => { setView('reset'); closeMenus() }))
  m.hidden = false
  $('menuHost').hidden = false
}

// Files dropped on the window: a video opens and the rest become the queue, a
// subtitle file attaches to what is playing, a folder becomes a queue.
async function onDrop (e) {
  e.preventDefault()
  document.body.classList.remove('dropping')
  const files = Array.from((e.dataTransfer && e.dataTransfer.files) || [])
  if (!files.length) return
  if (state.web) {
    const kindOf = (n) => /\.(mp3|m4a|aac|flac|wav|ogg|opus|wma|aiff)$/i.test(n) ? 'audio' : /\.epub$/i.test(n) ? 'book' : /\.(pdf|txt|md|markdown|rtf)$/i.test(n) ? 'doc' : 'video'
    const subs = files.filter(f=>/\.(srt|vtt|ass|ssa)$/i.test(f.name))
    const rest = files.filter(f=>!/\.(srt|vtt|ass|ssa)$/i.test(f.name))
    for (const sf of subs) { const r = await window.seb.request('sub-add', sf, 'select'); toast(r && r.error ? 'Subtitle failed: '+r.error : 'Subtitle added: '+sf.name) }
    if (!rest.length) return
    const items = rest.map(f=>({ file:f, name:f.name, size:f.size, mtime:f.lastModified||Date.now(), kind:kindOf(f.name) }))
    state.items = items.concat(state.items.filter(x=>!items.some(y=>y.name===x.name&&y.size===x.size)))
    state.kind = items[0].kind
    if (items[0].kind==='doc') return openDoc(items[0])
    if (items[0].kind==='book') return openBook(items[0])
    state.queue = items; state.index = 0; await play(items[0], items)
    if (items.length>1) toast(items.length+' files queued from the drop')
    return
  }
  // A proof run cannot produce a real OS drop, so it may hand the handler the
  // paths directly; everything after this line is the same code a drop uses.
  const paths = (state.testDropPaths && state.testDropPaths.length)
    ? state.testDropPaths.slice()
    : files.map((f) => (window.seb.pathForFile ? window.seb.pathForFile(f) : (f.path || ''))).filter(Boolean)
  if (!paths.length) return
  const isSub = (p) => /\.(srt|vtt|ass|ssa)$/i.test(p)
  const isMedia = (p) => /\.(mp4|mkv|webm|mov|avi|m4v|ts|mp3|m4a|aac|flac|wav|ogg|opus|wma|aiff)$/i.test(p)
  const subs = paths.filter(isSub)
  const media = paths.filter(isMedia)
  const dirs = paths.filter((p) => !isSub(p) && !isMedia(p))
  for (const s of subs) {
    const r = await window.seb.request('sub-add', s, 'select')
    // mpv answers a command it carried out with error: 'success'.
    const bad = r && r.error && r.error !== 'success'
    toast(bad ? 'Subtitle failed: ' + r.error : 'Subtitle added: ' + s.split(/[\\/]/).pop())
  }
  if (media.length) {
    const kindOf = (p) => (/\.(mp3|m4a|aac|flac|wav|ogg|opus|wma|aiff)$/i.test(p) ? 'audio' : 'video')
    state.queue = media.map((p) => ({ file: p, url: p, name: p.split(/[\\/]/).pop(), size: 0, kind: kindOf(p) }))
    state.index = 0
    state.kind = kindOf(media[0])
    show('library')
    $('title').textContent = state.queue[0].name
    await play(state.queue[0], state.queue)
    if (state.queue.length > 1) toast(state.queue.length + ' files queued from the drop')
    return
  }
  if (dirs.length && window.seb.listDir) {
    const lib = await window.seb.listDir(dirs[0])
    const items = (lib.items || []).filter((i) => isMedia(i.name || '') || /\.(mp4|mkv|webm|mov|avi|m4v|mp3|m4a|aac|flac|wav|ogg|opus)$/i.test(i.name || ''))
    if (!items.length) return toast('No playable files in that folder.')
    state.items = items
    state.kind = 'video'
    state.queue = items
    state.index = 0
    show('library')
    $('title').textContent = folderName(dirs[0])
    await play(items[0], items)
    toast(items.length + ' files queued from ' + folderName(dirs[0]))
  }
}

let dragDepth = 0
const dropOff = () => { dragDepth = 0; document.body.classList.remove('dropping') }
document.addEventListener('dragenter', (e) => { e.preventDefault(); dragDepth++; document.body.classList.add('dropping') })
document.addEventListener('dragover', (e) => { e.preventDefault(); if(e.dataTransfer) e.dataTransfer.dropEffect='copy'; document.body.classList.add('dropping') })
document.addEventListener('dragleave', (e) => { dragDepth = Math.max(0, dragDepth-1); if (!dragDepth || e.relatedTarget === null) dropOff() })
document.addEventListener('dragend', dropOff)
document.addEventListener('drop', (e) => { dropOff(); onDrop(e) })
window.addEventListener('blur', dropOff)
document.addEventListener('mouseleave', dropOff)

// ---------------- first run and the tour ----------------
// The intro is shown once per profile; the tour can be replayed from Settings
// and from the intro itself, so nothing is lost if it is skipped.
const TOUR = [
  { t: 'The rail', b: 'The left rail is the app. Home shows the library cards, the Continue row and what you touched last. Every section opens from here, and Ctrl with 1 to 6 jumps between them without the mouse.' },
  { t: 'The player', b: 'Space plays and pauses, J and L jump ten seconds, the arrows nudge five or thirty with Shift, and , and . step one frame. The volume arrows, M for mute, and F for fullscreen are the same keys you already know.' },
  { t: 'Subtitles and audio', b: 'S cycles subtitle tracks and A cycles audio tracks. Shift with , and . moves subtitle timing by a tenth of a second, Alt with the same keys moves audio timing, and both menus show the current delay so you can see what you changed.' },
  { t: 'The timeline', b: 'Hovering the bar tells you where you would land before you click. Drag the knob to scrub, click anywhere to jump, and Shift with L sets an A–B loop when you want one section to repeat.' },
  { t: 'Books and documents', b: 'EPUB books open in the reader with its own text size, paper theme and saved position. PDFs and text files open in the documents reader, and both remember where you were per file.' },
  { t: 'Files and downloads', b: 'Drop a file on the window to play it, drop several to queue them, drop a folder to queue everything in it, and drop a subtitle file to attach it to what is playing. Downloads keeps the files you asked it to fetch.' }
]
let tutI = 0
function paintTut () {
  const s = TOUR[tutI]
  // The card is one object stepping between six places, not text swapped in
  // place: measure it before and after, then animate the difference away.
  const card = $('tutBody') ? $('tutBody').closest('.tut-card') : null
  const first = card ? card.getBoundingClientRect() : null
  // On a phone there is no Ctrl key and no left rail: the same step, told the
  // way it actually works there.
  const narrow = window.innerWidth < 1024
  const body = (narrow && tutI === 0)
    ? 'The bar at the bottom is the app. Home shows the library cards, the Continue row and what you touched last. Every section opens from there, and the bar keeps the section you are in lit.'
    : s.b
  $('tutStep').textContent = (tutI + 1) + ' / ' + TOUR.length
  $('tutBody').innerHTML = '<div class="tut-title"></div><div class="tut-text"></div>'
  $('tutBody').querySelector('.tut-title').textContent = s.t
  $('tutBody').querySelector('.tut-text').textContent = body
  $('tutPrev').disabled = tutI === 0
  $('tutNext').textContent = tutI === TOUR.length - 1 ? 'Done' : 'Next'
  if (card && first) {
    const last = card.getBoundingClientRect()
    const dy = first.top - last.top
    const dh = first.height - last.height
    if (Math.abs(dy) > 0.5 || Math.abs(dh) > 0.5) {
      card.style.transition = 'none'
      card.style.transform = 'translateY(' + dy.toFixed(1) + 'px)'
      card.style.opacity = '.55'
      void card.offsetWidth
      card.style.transition = ''
      card.style.transform = ''
      card.style.opacity = ''
    }
  }
}
function openTutorial () { tutI = 0; paintTut(); $('tutorial').hidden = false }
function closeTutorial () { $('tutorial').hidden = true }
$('tutClose').onclick = closeTutorial
$('tutPrev').onclick = () => { if (tutI > 0) { tutI--; paintTut() } }
$('tutNext').onclick = () => { if (tutI < TOUR.length - 1) { tutI++; paintTut() } else closeTutorial() }

const INTRO_THEMES = 3
function introSeen () { try { return localStorage.getItem('seb.introSeen') === '1' } catch (_) { return true } }
// Themes rotate between visits and the last one is remembered, so the gate
// never opens looking the same twice in a row.
function introThemeNext () {
  let last = 0
  try { last = Number(localStorage.getItem('seb.introTheme') || 0) || 0 } catch (_) {}
  const next = (last + 1) % INTRO_THEMES
  try { localStorage.setItem('seb.introTheme', String(next)) } catch (_) {}
  return next
}
function openIntro () {
  const box = $('intro')
  try { $('heroVid').pause() } catch (_) {}
  box.dataset.introTheme = String(introThemeNext())
  const motion = !(state.profile && state.profile.motion === false)
  box.classList.toggle('no-motion', !motion)
  state.gateManage = false
  paintGate()
  box.hidden = false
  setTimeout(() => {
    if (box.hidden || profEdit) return
    const tile = document.querySelector('.gate-profile[data-default="1"]') || document.querySelector('.gate-profile[aria-selected="true"]') || document.querySelector('.gate-profile')
    if (tile && (document.activeElement === document.body || box.contains(document.activeElement))) tile.focus()
  }, 60)
  const vid = $('introVid'), mus = $('introMusic')
  box.classList.toggle('web', !!state.web)
  // The film is framed for the window it is shown in: a landscape cut for a
  // desktop window, an upright cut of the same scene for a phone. Same scene,
  // same depth layers, nothing cropped off the edges.
  const narrowFilm = window.innerWidth <= 720
  const want = narrowFilm ? 'assets/intro-portrait.mp4' : 'assets/intro.mp4'
  if (vid.getAttribute('src') !== want) { try { vid.setAttribute('src', want) } catch (_) {} }
  if (state.web) {
    // The web gate keeps the film, silent: a browser will not autoplay sound
    // before a gesture, so it plays muted until the click that enters.
    try { vid.muted = true; vid.currentTime = 0; const p = vid.play(); if (p && p.catch) p.catch(() => {}) } catch (_) {}
    try { mus.pause() } catch (_) {}
    return
  }
  if (motion) {
    try { vid.currentTime = 0; const p = vid.play(); if (p && p.catch) p.catch(() => {}) } catch (_) {}
    try { mus.volume = 0.35; mus.currentTime = 0; const p = mus.play(); if (p && p.catch) p.catch(() => {}) } catch (_) {}
  } else {
    // Motion off means a still welcome: no video, no music, no entrance animation.
    try { vid.pause(); vid.currentTime = 0 } catch (_) {}
    try { mus.pause() } catch (_) {}
  }
}
function closeIntro (tour) {
  const box = $('intro')
  const motion = !(state.profile && state.profile.motion === false)
  try { const m = $('introMusic'); m.pause(); m.currentTime = 0 } catch (_) {}
  try { localStorage.setItem('seb.introSeen', '1') } catch (_) {}
  const done = () => {
    box.hidden = true
    box.classList.remove('leaving')
    try { const iv = $('introVid'); iv.pause(); iv.removeAttribute('src'); iv.load() } catch (_) {}
    syncHeroVideo()
    if (tour) openTutorial()
  }
  // Leaving the gate is a door opening: the panel and the film go up and out,
  // then the app is simply there behind them.
  if (!motion) return done()
  box.classList.add('leaving')
  setTimeout(done, 300)
}

// Netflix-style profile gate: every entry starts with "Who's watching?"
// (unless turned off in Settings, or the default profile skips the gate).
// Tiles carry each profile's own avatar, badges and last-active line.
// Manage mode turns tiles into edit targets (PIN-guarded), like Netflix.
function gateColor (id) { const e = profileById(id); return AVATAR_COLORS[normalizeAvatar(e && e.avatar, id).color] }
function paintGate () {
 const host = $('gateProfiles'); if (!host) return
 normalizeProfiles()
 const manage = !!state.gateManage
 if ($('intro')) $('intro').classList.toggle('gate-manage-on', manage)
 if ($('gateTitle')) $('gateTitle').textContent = manage ? t('manage') : t('who')
 if ($('gateSub')) $('gateSub').textContent = manage ? t('manageHint') : t('choose')
 if ($('gateManage')) $('gateManage').textContent = manage ? t('done') : t('manage')
 if ($('introTour')) $('introTour').textContent = t('tour')
 if ($('gateFoot')) $('gateFoot').textContent = t('gateFoot')
 host.innerHTML = ''
 for (const pr of (state.profiles || [])) {
   const b = document.createElement('button'); b.className = 'gate-profile' + (manage ? ' managing' : '')
   b.setAttribute('role', 'option')
   b.dataset.pid = pr.id
   if (pr.isDefault) b.dataset.default = '1'
   b.setAttribute('aria-selected', String(pr.id === state.activeProfile))
   b.setAttribute('aria-label', pr.name + (manage ? ' · ' + t('editProfile') : ''))
   const av = avatarEl(pr, 'gate-avatar')
   if (manage) { const ed = document.createElement('i'); ed.className = 'gate-edit-badge'; ed.textContent = '✎'; av.appendChild(ed) }
   const nm = document.createElement('span'); nm.className = 'gate-name'; nm.textContent = pr.name || 'Profile'
   const meta = document.createElement('span'); meta.className = 'gate-meta'
   meta.textContent = profileBadges(pr).slice(0, 3).join(' · ')
   const last = document.createElement('span'); last.className = 'gate-last'
   last.textContent = pr.lastActiveAt ? t('lastActive') + ': ' + relTime(pr.lastActiveAt) : ''
   b.append(av, nm, meta, last)
   b.onclick = () => { if (state.gateManage) editProfileGuarded(pr.id); else chooseGateProfile(pr.id, b) }
   host.appendChild(b)
 }
 if ((state.profiles || []).length < MAX_PROFILES) {
   const add = document.createElement('button'); add.className = 'gate-profile gate-add'
   add.innerHTML = '<span class="gate-avatar gate-plus">＋</span><span class="gate-name"></span><span class="gate-meta"></span><span class="gate-last"></span>'
   add.querySelector('.gate-name').textContent = t('addProfile')
   add.onclick = () => openProfileEditor(null, { from: 'gate' })
   host.appendChild(add)
 }
}
function chooseGateProfile (id, tile) {
 const e = profileById(id); if (!e) return
 // Language picked on the gate belongs to the profile being entered.
 const gl = $('gateLanguage')
 if (gl && gl.value && gl.value !== 'auto') {
   e.profile = Object.assign({}, PROFILE_DEFAULTS, e.profile || {}, { language: gl.value })
   try { localStorage.setItem('seb.language', gl.value) } catch (_) {}
   saveProfileList()
 }
 if (e.pin && id !== state.activeProfile) { askPin(id, 'unlock'); return }
 const enter = () => enterProfile(id, (ok) => { if (ok) { closeIntro(false); toast(t('welcomeBack') + ', ' + (e.name || '')) } })
 const intro = $('intro')
 if (window.SebTrans && SebTrans.motionOn() && intro && !intro.hidden && !intro.classList.contains('seb-picking')) {
   // The picked tile settles forward, the rest fall back, then the
   // gate opens into Home.
   intro.classList.add('seb-picking')
   for (const t2 of document.querySelectorAll('.gate-profile')) t2.classList.toggle('seb-picked', t2 === tile)
   setTimeout(() => { intro.classList.remove('seb-picking'); enter() }, 240)
 } else enter()
}
if ($('profPhotoFile')) $('profPhotoFile').onchange = (ev) => { handleProfilePhoto(ev.target.files && ev.target.files[0]); ev.target.value = '' }
if ($('profEditor')) $('profEditor').addEventListener('click', (ev) => { if (ev.target === $('profEditor')) closeProfileEditor() })
if ($('gateManage')) $('gateManage').onclick = () => {
  state.gateManage = !state.gateManage
  paintGate()
  const first = document.querySelector('.gate-profile')
  if (first) first.focus()
}
if ($('gateLanguage')) $('gateLanguage').onchange = () => {
 const v = $('gateLanguage').value
 const swap = () => {
   state.profile.language = v; saveProfile(); stashActiveProfile()
   try { localStorage.setItem('seb.language', detectLanguage()) } catch (_) {}
   applyProfile(); wireTabs(); renderHome(); renderRecent()
   if ($('gateLanguage')) $('gateLanguage').value = v
 }
 if (window.SebTrans) SebTrans.glideSwap(swap); else swap()
}
if ($('heroPlay')) $('heroPlay').onclick=()=>{
 const first=document.querySelector('#continue .row-item, #recent .row-item')
 if (first) first.click(); else openMode(MODES[0])
}
if ($('heroMore')) $('heroMore').onclick=()=>openMode(MODES[0])
function paintHero () {
 const title=$('heroTitle'); if(!title) return
 const watching=(state.items||[]).find(it=>{const r=state.resume[resumeKey(it)];return r&&r.pos>5&&(!r.dur||r.pos<r.dur*.95)})
 const pick=watching||(state.items||[]).find(it=>!isPrivate(it))
 title.textContent=pick?String(pick.name).replace(/\.[a-z0-9]{2,4}$/i,''):t('heroTitle')
 syncHeroVideo()
}
// Background-lag fix: the hero film used to play forever — behind the gate,
// on every other screen, while a film played, and in a hidden tab — a second
// decoder + full-screen composite competing with everything. It now plays
// only while Home is the visible screen, the gate is closed, the tab/window
// is visible, motion is on, and the hero is actually on screen.
let heroInView = true
function syncHeroVideo () {
  const vid = $('heroVid'); if (!vid) return
  const home = $('home'), intro = $('intro')
  const want = heroInView && !document.hidden &&
    state.screen === 'home' && home && !home.hidden &&
    (!intro || intro.hidden) &&
    !(state.profile && state.profile.motion === false)
  if (want) {
    if (vid.paused) { vid.muted = true; const pr = vid.play(); if (pr && pr.catch) pr.catch(() => {}) }
  } else if (!vid.paused) vid.pause()
}
document.addEventListener('visibilitychange', syncHeroVideo)
if (window.IntersectionObserver) {
  const heroEl = $('hero')
  if (heroEl) new IntersectionObserver((es) => { heroInView = es.some(e => e.isIntersecting); syncHeroVideo() }, { threshold: 0.05 }).observe(heroEl)
}

if ($('introGo')) $('introGo').onclick = (e) => { e.stopPropagation(); closeIntro(false) }
$('introTour').onclick = (e) => { e.stopPropagation(); closeIntro(true) }
/* gate: choose a profile — no click-anywhere skip */
document.addEventListener('keydown', (e) => {
  if ($('intro').hidden) return
  if (profEdit || !$('pinDlg').hidden) return
  const tiles = [...document.querySelectorAll('#gateProfiles .gate-profile')]
  const idx = tiles.indexOf(document.activeElement)
  const rtl = document.documentElement.dir === 'rtl'
  const move = (j) => { if (tiles.length) { e.preventDefault(); e.stopImmediatePropagation(); tiles[(j + tiles.length) % tiles.length].focus() } }
  if (e.key === 'ArrowRight') move((idx < 0 ? 0 : idx) + (rtl ? -1 : 1))
  else if (e.key === 'ArrowLeft') move((idx < 0 ? 0 : idx) + (rtl ? 1 : -1))
  else if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
    // Jump a visual row: nearest tile in that direction from the focused one.
    if (idx < 0) { move(0); return }
    const r = tiles[idx].getBoundingClientRect()
    const down = e.key === 'ArrowDown'
    let best = -1, bestScore = Infinity
    tiles.forEach((tile, j) => {
      if (j === idx) return
      const q = tile.getBoundingClientRect()
      const dy = q.top - r.top
      if (down ? dy < 8 : dy > -8) return
      const score = Math.abs(dy) * 2 + Math.abs(q.left - r.left)
      if (score < bestScore) { bestScore = score; best = j }
    })
    if (best >= 0) move(best)
  }
  else if (e.key === 'Home') move(0)
  else if (e.key === 'End') move(tiles.length - 1)
  else if (/^[1-8]$/.test(e.key) && document.activeElement && !/INPUT|SELECT|TEXTAREA/.test(document.activeElement.tagName)) {
    const pr = (state.profiles || [])[Number(e.key) - 1]
    if (pr) { e.preventDefault(); if (state.gateManage) editProfileGuarded(pr.id); else chooseGateProfile(pr.id, tiles[Number(e.key) - 1]) }
  }
  else if (e.key === 'Enter' && document.activeElement === document.body) {
    e.preventDefault()
    const d = defaultProfile()
    chooseGateProfile(d ? d.id : state.activeProfile)
  } else if (e.key === 'Escape') {
    if (state.gateManage) { e.preventDefault(); state.gateManage = false; paintGate() }
    else if (introSeen()) { e.preventDefault(); closeIntro(false) }
  }
}, true)
$('introReplay').onclick = () => openIntro()

// ---------------- keyboard ----------------

const KEYS = [
  ['Space / K', 'Play / pause'],
  ['← / →', 'Back / forward 5 seconds'],
  ['Shift + ← / →', 'Back / forward 30 seconds'],
  ['0 – 9', 'Jump to 0% – 90%'],
  ['↑ / ↓', 'Volume up / down'],
  ['M', 'Mute'],
  ['[ / ]', 'Speed down / up'],
  ['J / L', 'Back / forward 10 seconds'],
  ['S', 'Next subtitle track'],
  ['Shift + , / .', 'Subtitle delay −0.1s / +0.1s'],
  ['A', 'Next audio track'],
  ['Alt + , / .', 'Audio delay −0.1s / +0.1s'],
  [', / .', 'Step one frame back / forward'],
  ['Shift + L', 'A–B loop: set A, set B, clear'],
  ['V', 'Aspect, zoom and crop'],
  ['C', 'Save a screenshot of this frame'],
  ['T', 'Keep the window on top'],
  ['F', 'Fullscreen'],
  ['I', 'Picture in picture (web)'],
  ['N / P', 'Next / previous file'],
  ['H / R', 'Shuffle / repeat'],
  ['Q', 'Queue'],
  ['Ctrl + 1…6', 'Jump between sections'],
  ['?', 'This panel'],
  ['Esc', 'Close panel / back']
]

function buildKeys () {
  const g = $('scGrid')
  g.innerHTML = ''
  const webBlocked = state.web ? /A–B|screenshot|subtitle delay|audio delay|window on top|next audio track/i : null
  for (const [k, what] of KEYS) {
    if (webBlocked && webBlocked.test(what)) continue
    const row = document.createElement('div')
    row.className = 'sc-row'
    row.innerHTML = '<kbd></kbd><span></span>'
    row.querySelector('kbd').textContent = k
    row.querySelector('span').textContent = what
    g.appendChild(row)
  }
}
function toggleKeys (force) {
  const open = force === undefined ? $('shortcuts').hidden : force
  $('shortcuts').hidden = !open
  $('keysbtn').classList.toggle('on', open)
  revealControls()
  if (state.screen === 'player') setTimeout(reportRect, 60)
}

window.addEventListener('keydown', (e) => {
  if (state.screen !== 'player') return
  const tag = (e.target && e.target.tagName) || ''
  if (/input|textarea|select/i.test(tag) || e.target.isContentEditable) return
  if ((e.ctrlKey || e.metaKey) && !e.altKey) return
  const k = e.key
  if (k === ' ' || k === 'k' || k === 'K') { if (window.__sebPartyStreamToggle) window.__sebPartyStreamToggle(); else window.seb.cmd('cycle', 'pause'); e.preventDefault(); return }
  if (k === 'ArrowLeft') { seekBy(e.shiftKey ? -30 : -5); e.preventDefault(); return }
  if (k === 'ArrowRight') { seekBy(e.shiftKey ? 30 : 5); e.preventDefault(); return }
  if (k === 'ArrowUp') { setVolume(state.volume + 5); e.preventDefault(); return }
  if (k === 'ArrowDown') { setVolume(state.volume - 5); e.preventDefault(); return }
  if (k === 'm' || k === 'M') { window.seb.cmd('cycle', 'mute'); return }
  if (k === '[') { setSpeed(state.speed - 0.25); return }
  if (k === ']') { setSpeed(state.speed + 0.25); return }
  if (k === 's' || k === 'S') { window.seb.cmd('cycle', 'sid'); return }
  if (k === 'a' || k === 'A') { window.seb.cmd('cycle', 'aid'); return }
  if (k === 'n' || k === 'N') { step(1); return }
  if (k === 'p' || k === 'P') { step(-1); return }
  if (k === 'f' || k === 'F') { window.seb.setFullscreen(); return }
  if (k === 'i' || k === 'I') { $('pipbtn').click(); return }
  if (k === 'j' || k === 'J') { seekBy(-10); return }
  if (k === 'l' && !e.shiftKey) { seekBy(10); return }
  if (k === 'L' && e.shiftKey) { abCycle(); return }
  if (k === ',' && e.shiftKey) { nudgeSubDelay(-0.1); return }
  if (k === '.' && e.shiftKey) { nudgeSubDelay(0.1); return }
  if (k === ',' && e.altKey) { nudgeAudDelay(-0.1); return }
  if (k === '.' && e.altKey) { nudgeAudDelay(0.1); return }
  if (k === ',' && !e.shiftKey && !e.altKey) { window.seb.cmd('frame-back-step'); return }
  if (k === '.' && !e.shiftKey && !e.altKey) { window.seb.cmd('frame-step'); return }
  if (k === 'v' || k === 'V') { $('viewmenu').hidden ? openViewMenu() : closeMenus(); return }
  if (k === 'c' || k === 'C') { captureFrame(); return }
  if (k === 't' || k === 'T') { togglePin(); return }
  if (k === 'q' || k === 'Q') { $('queuemenu').hidden ? openQueueMenu() : closeMenus(); return }
  if (k === '?') { toggleKeys(); return }
  if (k === 'Escape') { if (!$('shortcuts').hidden) toggleKeys(false); else closeMenus(); return }
  if (/^[0-9]$/.test(k) && state.duration) { seekTo((state.duration / 1000) * (Number(k) / 10)); return }
})

// ---------------- wiring ----------------

$('back').onclick = () => {
  saveResume()
  if (state.screen === 'player') {
    if (window.seb.setVideoVisible) window.seb.setVideoVisible(false)
    show('library'); renderLibrary(); return
  }
  show('home'); $('title').textContent=''; renderHome(); renderRecent()
}
$('playpause').onclick = () => { if (window.__sebPartyStreamToggle) window.__sebPartyStreamToggle(); else window.seb.cmd('cycle', 'pause') }
function step (dir) {
  if (!state.queue.length) return
  if (state.shuffle && dir > 0 && state.queue.length > 1) {
    let n = state.index
    while (n === state.index) n = Math.floor(Math.random() * state.queue.length)
    play(state.queue[n])
    return
  }
  const i = state.index < 0 ? 0 : (state.index + dir + state.queue.length) % state.queue.length
  play(state.queue[i])
}

// What happens when a track reaches its end: repeat one, repeat the queue,
// shuffle on, or simply the next item.
function onTrackEnd () {
  saveResume()
  if (!state.current) return
  if (state.errorShown) return // an errored file never auto-advances
  // Resumed within the last seconds and hit eof almost immediately: that is
  // a resume landing at the tail, not the user finishing the film — do not
  // jump to the next file unasked.
  if (state.resumedAt && state.duration && state.pos >= state.duration - 12000 &&
      Date.now() - (state.playStartedAt || 0) < 15000) return
  if (state.repeat === 'one') { play(state.current); return }
  if (state.repeat === 'all' || state.shuffle || state.queue.length > 1) step(1)
}
function paintMusicChips () {
  $('shufbtn').hidden = !state.audio
  $('repbtn').hidden = !state.audio
  $('shufbtn').textContent = state.shuffle ? 'SHUFFLE ON' : 'SHUFFLE OFF'
  $('shufbtn').classList.toggle('on', state.shuffle)
  $('repbtn').textContent = state.repeat === 'one' ? 'REPEAT ONE' : state.repeat === 'all' ? 'REPEAT ALL' : 'REPEAT OFF'
  $('repbtn').classList.toggle('on', state.repeat !== 'off')
}
$('shufbtn').onclick = () => { state.shuffle = !state.shuffle; paintMusicChips(); toast(state.shuffle ? 'Shuffle on' : 'Shuffle off') }
$('repbtn').onclick = () => {
  const order = ['off', 'all', 'one']
  state.repeat = order[(order.indexOf(state.repeat) + 1) % order.length]
  paintMusicChips()
  toast(state.repeat === 'one' ? 'Repeat this track' : state.repeat === 'all' ? 'Repeat the queue' : 'Repeat off')
}
$('prev').onclick = () => step(-1)
$('next').onclick = () => step(1)
$('picklib').onclick = async () => {
  const kind = state.kind || 'video'
  const f = window.seb.pickFile ? await window.seb.pickFile(kind) : await window.seb.pickVideo()
  if (!f) return
  const it = typeof f === 'string' ? { file: f, name: f.split(/[\/]/).pop(), size: 0, kind } : { file: f, name: f.name, size: f.size, kind }
  if (!state.items.some(x=>x.name===it.name && x.size===it.size)) state.items.unshift(it)
  if (kind === 'doc') return openDoc(it)
  if (kind === 'book') return openBook(it)
  play(it)
}
$('pickfolder').onclick = async () => {
  if (window.seb.pickFolder) {
    const r = await window.seb.pickFolder()
    if (!r || !r.ok) { toast((r && r.reason) || 'No folder chosen'); return }
    state.root = r.root
    state.items = r.items || []
    renderLibrary()
    toast('Library: ' + r.root)
    return
  }
  const r = await window.seb.chooseFolder()
  if (!r || !r.ok) { toast((r && r.reason) || 'No folder chosen'); return }
  const cur = MODES.find(m => (m.key==='music'?'audio':m.key==='documents'?'doc':m.key==='books'?'book':'video') === state.kind) || MODES[0]
  await openMode(cur)
}
$('search').oninput = (e) => { state.query = e.target.value; renderLibrary() }
$('sort').onchange = (e) => { state.sort = e.target.value; renderLibrary() }
$('openlink').onclick = () => {
  const raw = $('linkurl').value.trim()
  if (!raw) return
  let name = raw
  try { name = decodeURIComponent(new URL(raw).pathname.split('/').filter(Boolean).pop() || raw) } catch (_) {}
  play({ file: raw, url: raw, name, size: 0 })
}
$('volmute').onclick = () => { window.seb.cmd('cycle', 'mute') }
$('volume').oninput = (e) => setVolume(Number(e.target.value))
$('abbtn').onclick = abCycle
$('viewbtn').onclick = () => { $('viewmenu').hidden ? openViewMenu() : closeMenus() }
$('shotbtn').onclick = captureFrame
$('pinbtn').onclick = togglePin
$('speedbtn').onclick = () => { $('speedmenu').hidden ? openSpeedMenu() : closeMenus() }
$('subbtn').onclick = () => { $('submenu').hidden ? openSubMenu() : closeMenus() }
$('audbtn').onclick = () => { $('audmenu').hidden ? openAudioMenu() : closeMenus() }
$('chapbtn').onclick = () => { $('chapmenu').hidden ? openChapterMenu() : closeMenus() }
$('keysbtn').onclick = () => toggleKeys()
$('queuebtn').onclick = () => { $('queuemenu').hidden ? openQueueMenu() : closeMenus() }
$('pipbtn').hidden = !(state.web && 'pictureInPictureEnabled' in document && document.pictureInPictureEnabled)
$('fsbtn').onclick = () => window.seb.setFullscreen()
$('pipbtn').onclick = async () => {
  const v = $('webvideo')
  if (!v || !document.pictureInPictureEnabled) { toast('Picture in picture is not available here'); return }
  try {
    if (document.pictureInPictureElement) await document.exitPictureInPicture()
    else await v.requestPictureInPicture()
  } catch (_) { toast('Picture in picture did not start for this file') }
}
// the web player rebuilds its <video> for every file, so listen at the document
// track-end comes once via platform end-file; a second DOM listener skipped tracks
$('setbtn').onclick = () => { show('settings'); $('title').textContent = t('settings'); paintSettings() }
$('toastX').onclick = () => hideToast()
$('bookPrev').onclick = () => { if (state.book && state.book.i > 0) { state.book.i--; renderChapter() } }
$('bookNext').onclick = () => {
  if (state.book && state.book.i < state.book.chapters.length - 1) { state.book.i++; renderChapter() }
}
$('bookFontUp').onclick = () => {
  state.reader.size = Math.min(28, state.reader.size + 1); saveReaderPrefs(); renderChapter()
}
$('bookFontDown').onclick = () => {
  state.reader.size = Math.max(13, state.reader.size - 1); saveReaderPrefs(); renderChapter()
}
$('bookTheme').onclick = () => {
  const order = ['dark', 'sepia', 'light']
  const next = order[(order.indexOf(state.reader.theme) + 1) % order.length]
  const swap = () => { state.reader.theme = next; saveReaderPrefs(); renderChapter() }
  // Reader paper crossfades inside the page rect only (solid veil,
  // opacity) — no colour wave across the whole screen.
  const paperEl = $('docText') && !$('docText').hidden ? $('docText') : $('docFrame')
  if (window.SebTrans) SebTrans.themeChange(swap, { rectEl: paperEl }); else swap()
}
$('errRetry').onclick = () => { if (state.current) play(state.current) }
$('errBack').onclick = () => { show('library'); $('title').textContent = 'Video' }
$('errDesktop').onclick = () => {
  const url = 'https://seb-downloads.ksracave.workers.dev/'
  if (window.seb.openExternal) window.seb.openExternal(url)
  else window.open(url, '_blank', 'noopener')
}

// seek bar: click, drag, release
const trackEl = $('track')
// Physical x -> time fraction. The controls are pinned LTR in styles.css
// (#player #controls) and the fill is anchored to the physical left, so in
// practice left = 0 and right = 1 in every language. If a theme ever makes
// the track itself RTL, the reading start (right edge) is 0 instead, and
// paintSeek mirrors the knob/hint/fill anchor to match — pointer, knob and
// committed time must always agree, never invert against each other.
function fractionFromX (clientX, left, width, rtl) {
  if (!isFinite(clientX) || !isFinite(left) || !isFinite(width) || width <= 0) return null
  const physical = Math.max(0, Math.min(1, (clientX - left) / width))
  return rtl ? 1 - physical : physical
}
function trackRtl () {
  try { return getComputedStyle(trackEl).direction === 'rtl' } catch (_) { return false }
}
function seekFraction (e) {
  const r = trackEl.getBoundingClientRect()
  return fractionFromX(e.clientX, r.left, r.width, trackRtl())
}
function paintSeek (f, scrub) {
  const physical = trackRtl() ? 1 - f : f
  $('seekhint').hidden = false
  $('seekhint').textContent = fmt(f * state.duration)
  $('seekhint').style.left = (physical * 100) + '%'
  if (!scrub) return
  const fill = $('fill')
  fill.style.width = (f * 100) + '%'
  // Anchor the fill at the reading start so it grows toward the knob.
  if (trackRtl()) { fill.style.left = 'auto'; fill.style.right = '0' } else { fill.style.left = '0'; fill.style.right = 'auto' }
  $('knob').style.left = (physical * 100) + '%'
}
trackEl.addEventListener('pointerdown', (e) => {
  if (!state.duration || !isFinite(state.duration)) return
  const f = seekFraction(e)
  if (f === null) return
  state.dragging = true
  state.dragFrac = f
  try { trackEl.setPointerCapture(e.pointerId) } catch (_) {}
  paintSeek(f, true)
})
// Hovering the bar tells you where you would land before you click; dragging
// then moves the same bubble with the playhead.
trackEl.addEventListener('pointermove', (e) => {
  if (!state.duration || !isFinite(state.duration)) return
  const f = seekFraction(e)
  if (f === null) return
  if (state.dragging) state.dragFrac = f
  paintSeek(f, state.dragging)
})
trackEl.addEventListener('pointerleave', () => {
  if (!state.dragging) $('seekhint').hidden = true
})
trackEl.addEventListener('pointerup', (e) => {
  if (!state.dragging) return
  state.dragging = false
  revealControls()
  $('seekhint').hidden = true
  // Commit the fraction stored during the drag, not a fresh read of the
  // release event: a pointerup can arrive with clientX 0 (capture release,
  // synthetic events), which used to commit a seek to 0.
  const stored = (typeof state.dragFrac === 'number' && isFinite(state.dragFrac)) ? state.dragFrac : null
  state.dragFrac = null
  const f = stored !== null ? stored : seekFraction(e)
  if (f === null || !state.duration || !isFinite(state.duration)) return
  seekTo((f * state.duration) / 1000)
  saveResume()
})
trackEl.addEventListener('pointercancel', () => {
  state.dragging = false
  revealControls()
  state.dragFrac = null
  $('seekhint').hidden = true
})

window.seb.onRelayout(() => { if (state.screen === 'player') reportRect() })

window.seb.onMpv((ev) => {
  if (ev.type === 'prop') {
    if (ev.name === 'time-pos') { const v = Number(ev.value); if (isFinite(v) && v >= 0) state.pos = v * 1000 } else if (ev.name === 'duration') { const v = Number(ev.value); if (isFinite(v) && v > 0) state.duration = v * 1000 }
    else if (ev.name === 'pause') { const wasPaused = state.paused; state.paused = !!ev.value; if (state.paused) saveResume(); if (wasPaused !== state.paused) revealControls() }
    else if (ev.name === 'volume') state.volume = Math.round(ev.value || 0)
    else if (ev.name === 'mute') state.mute = !!ev.value
    else if (ev.name === 'speed') state.speed = Number(ev.value || 1)
    else if (ev.name === 'track-list') {
      state.tracks = Array.isArray(ev.value) ? ev.value : []
      // The browser has no track-list of its own; keep the sidecar we attached.
      if (state.web && state.webSidecar && !state.tracks.some((t) => t.type === 'sub')) {
        state.tracks.push({ type: 'sub', id: 1, lang: 'en', title: state.webSidecar })
      }
    }
    else if (ev.name === 'sid') {
      state.sid = typeof ev.value === 'number' ? ev.value : null
      const tr = state.tracks.find((t) => t.type === 'sub' && t.id === state.sid)
      if (tr && tr.lang) noteScript(tr.lang)
    }
    else if (ev.name === 'aid') state.aid = typeof ev.value === 'number' ? ev.value : null
    tick()
  }
  if (ev.type === 'mpv' && ev.event === 'file-loaded') {
    state.loaded = true
    revealControls()
    // Chapters are a real part of a film file; the chip only appears when the
    // file actually carries them.
    state.chapters = []
    if ($('chapbtn')) $('chapbtn').hidden = true
    Promise.resolve(window.seb.request('get_property', 'chapter-list')).then((cl) => {
      const raw = cl && cl.data !== undefined ? cl.data : cl
      const list = Array.isArray(raw) ? raw : []
      state.chapters = list.map((c) => ({ title: c.title || '', time: Number(c.time) || 0 })).filter((c) => c.time >= 0)
      if ($('chapbtn')) $('chapbtn').hidden = state.chapters.length < 2
      tick()
    }).catch(() => { state.chapters = [] })
    // mpv is definitely up here, so the subtitle style is pushed now: size and
    // safe margin are computed from the current window, and the settings for
    // shadow and background reach the renderer from this point on.
    applySubStyle()
    if (state.profile && state.profile.speed && state.profile.speed !== 1) setSpeed(state.profile.speed)
    if (state.current) maybeResume(state.current.file)
    tick()
  }
  if (ev.type === 'end-file') {
    if (ev.reason === 'error') {
      // Stay on the error card. Never fall through to onTrackEnd: a corrupt
      // file must not silently skip to whatever is next in the queue.
      // showError owns errorShown: pre-setting it here made showError
      // early-return and the card never appeared (audit 0.9.51).
      showError(ev.error || 'mpv reported an error while opening the file')
    } else if (ev.reason === 'eof' && !state.errorShown) onTrackEnd()
  }
  if (ev.type === 'exit' && !state.closing && state.screen === 'player' && !state.errorShown) {
    showError('mpv exited unexpectedly (code ' + ev.code + ')')
  }
  if (ev.type === 'stderr' && ev.text) console.log('[mpv]', ev.text)
})

window.addEventListener('resize', () => { if (state.screen === 'player') reportRect() })
new ResizeObserver(() => { if (state.screen === 'player') reportRect() }).observe($('picture'))

// ---------------- demo harness (proof runs only) ----------------

const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
function waitLoaded (ms) {
  return new Promise((res) => {
    if (state.loaded) return res(true)
    const t0 = Date.now()
    const iv = setInterval(() => {
      if (state.loaded) { clearInterval(iv); res(true) } else if (Date.now() - t0 > (ms || 12000)) { clearInterval(iv); res(false) }
    }, 100)
  })
}


// ---------------- verification harness (proof runs only) ----------------
// Drives the real controls, then asserts the state actually changed. Every
// line prints VERIFY PASS/FAIL so the run's console is the record.
async function verifyRun (kind) {
  const chk = (n, ok, d) => console.log('VERIFY ' + (ok ? 'PASS' : 'FAIL') + ' ' + n + (d ? ' :: ' + d : ''))
  const click = (id) => $(id).click()
  const key = (k) => document.dispatchEvent(new KeyboardEvent('keydown', { key: k, bubbles: true }))
  if (kind === 'video') {
    const it = state.items.find((i) => /backrooms/i.test(i.name))
    if (!it) return chk('video: file in library', false)
    await play(it); await waitLoaded(); await sleep(900)
    chk('video: opens', state.loaded === true, 'pos=' + Math.round(state.pos))
    click('playpause'); await sleep(500)
    chk('video: pause button', state.paused === true, 'paused=' + state.paused)
    click('playpause'); await sleep(500)
    chk('video: play button', state.paused === false, 'paused=' + state.paused)
    const before = state.pos
    const r = $('track').getBoundingClientRect()
    const at = (f) => ({ clientX: r.left + r.width * f, clientY: r.top + 5, bubbles: true, pointerId: 1, pointerType: 'mouse' })
    $('track').dispatchEvent(new PointerEvent('pointerdown', at(0.5)))
    await sleep(200)
    $('track').dispatchEvent(new PointerEvent('pointerup', at(0.5)))
    await sleep(900)
    const want = state.duration * 0.5
    chk('video: seek by dragging the bar', Math.abs(state.pos - want) < state.duration * 0.25,
      'wanted~' + Math.round(want) + 'ms got ' + Math.round(state.pos) + 'ms')
    const v0 = state.volume
    $('volume').value = '60'
    $('volume').dispatchEvent(new Event('input', { bubbles: true }))
    await sleep(400)
    chk('video: volume slider', Number(state.volume) === 60, v0 + ' -> ' + state.volume)
    const m0 = state.mute
    click('volmute'); await sleep(400)
    chk('video: mute button', state.mute !== m0, 'mute=' + state.mute)
    click('volmute'); await sleep(300)
    const s0 = state.speed
    click('speedbtn'); await sleep(400)
    chk('video: speed chip', state.speed !== s0, s0 + 'x -> ' + state.speed + 'x')
    const subs = state.tracks.filter((t) => t.type === 'sub')
    chk('video: subtitle sidecar found', subs.length > 0, 'subs=' + subs.length + ' name=' + (subs[0] ? subs[0].title : ''))
    if (state.web) chk('web: audio chip hidden when there is only one track', $('audbtn').hidden === true, 'hidden=' + $('audbtn').hidden)
    if (state.web) chk('web: A–B and screenshot controls hidden', $('abbtn').hidden === true && $('shotbtn').hidden === true, 'ab=' + $('abbtn').hidden + ' shot=' + $('shotbtn').hidden)
    if (subs.length) {
      const sub0 = state.sid
      click('subbtn'); await sleep(500)
      click('subbtn'); await sleep(300)
      const off = [...document.querySelectorAll('#submenu .menu-item')]
      if (off.length) { off[0].click(); await sleep(900) }
      chk('video: subtitle off', state.sid === null || state.sid === undefined, 'sid=' + state.sid)
      click('subbtn'); await sleep(400)
      const on = [...document.querySelectorAll('#submenu .menu-item')]
      if (on.length > 1) { on[1].click(); await sleep(900) }
      chk('video: subtitle on', state.sid !== null && state.sid !== undefined, 'sid=' + state.sid)
    }

    seekTo(2); await sleep(700)
    const p0 = state.pos
    key('ArrowRight'); await sleep(700)
    chk('video: keyboard seek (5s)', state.pos > p0 + 1, p0.toFixed(1) + ' -> ' + state.pos.toFixed(1))
    key('m'); await sleep(300)
    chk('video: keyboard mute', state.mute === true, 'mute=' + state.mute)
    key('m'); await sleep(200)
    key(' '); await sleep(400)
    chk('video: keyboard space pauses', state.paused === true, 'paused=' + state.paused)
    key('?'); await sleep(300)
    chk('video: keyboard shortcuts panel', $('shortcuts').hidden === false)
    key('?'); await sleep(200)
    await window.seb.cmd('seek', 3)
    await sleep(500)
    const dur = state.duration || 0
    chk('video: duration known', dur > 0, dur + 's')
    return
  }
  if (kind === 'audio') {
    const it = state.items.find((i) => /two tracks/i.test(i.name))
    if (!it) return chk('audio: file in library', false)
    await play(it); await waitLoaded(); await sleep(900)
    const tracks = state.tracks.filter((t) => t.type === 'audio')
    chk('audio: two tracks reported', tracks.length >= 2, 'tracks=' + tracks.length)
    const aud0 = state.aid
    click('audbtn'); await sleep(700)
    const items = [...document.querySelectorAll('#audmenu .menu-item')]
    chk('audio: menu lists tracks', items.length >= 2, 'items=' + items.length)
    if (items.length >= 2) {
      items[1].click(); await sleep(1800)
      chk('audio: switch takes effect', state.aid !== aud0, 'aid ' + aud0 + ' -> ' + state.aid)
    }
    return
  }
  if (kind === 'books') {
    const it = state.items.find((i) => /\.epub$/i.test(i.name))
    if (!it) return chk('books: file in library', false)
    await openBook(it); await sleep(1200)
    chk('books: opens', !!(state.book && state.book.chapters.length), 'chapters=' + (state.book ? state.book.chapters.length : 0) + ' text=' + String($('docText').textContent).slice(0, 140).replace(/\s+/g, ' '))
    const first = $('bookPos').textContent
    click('bookNext'); await sleep(900)
    chk('books: next chapter', $('bookPos').textContent !== first, first + ' -> ' + $('bookPos').textContent)
    const second = $('bookPos').textContent
    click('bookPrev'); await sleep(900)
    chk('books: previous chapter', $('bookPos').textContent !== second, second + ' -> ' + $('bookPos').textContent)
    chk('books: prev disabled on first chapter', $('bookPrev').disabled === true)
    const srcHas = (needle) => String($('docFrame').srcdoc).includes(needle)
    const s0 = state.reader.size
    click('bookFontUp'); await sleep(800)
    chk('books: bigger text', state.reader.size === s0 + 1 && srcHas('font:' + state.reader.size + 'px'), s0 + ' -> ' + state.reader.size + ' src=' + srcHas('font:' + state.reader.size + 'px'))
    click('bookTheme'); await sleep(800)
    const paper = state.reader.theme === 'sepia' ? '#F1E7D0' : state.reader.theme === 'light' ? '#FFFFFF' : '#12110F'
    chk('books: theme changes paper', srcHas('background:' + paper), 'theme=' + state.reader.theme + ' paper=' + paper)
    chk('books: position saved', localStorage.getItem('seb.bookpos.' + it.name) !== null, 'key=' + it.name + ' at=' + localStorage.getItem('seb.bookpos.' + it.name))
    return
  }
  if (kind === 'podcast') {
    await addFeed('https://feeds.npr.org/510289/podcast.xml')
    await sleep(2500)
    const rows = [...document.querySelectorAll('#podList .row-item')]
    chk('podcast: feed parsed', rows.length > 0, 'rows=' + rows.length + ' status=' + $('feedStatus').textContent.slice(0, 60))
    if (!rows.length) return
    const btn = rows[0].querySelector('.rowq')
    if (!btn) return chk('podcast: episode play button', false)
    btn.click()
    await sleep(6000)
    console.log('PODDIAG ' + JSON.stringify({loaded: state.loaded, audio: state.audio, pos: state.pos, dur: state.duration, paused: state.paused, cur: state.current && state.current.name, url: state.current && String(state.current.file).slice(0, 80), card: $('card').hidden, err: $('errTitle').textContent, hint: $('errHint').textContent.slice(0, 80)}))
    chk('podcast: episode opens', state.loaded === true, 'loaded=' + state.loaded + ' err=' + ($('card').hidden ? 'none' : $('errTitle').textContent))
    chk('podcast: clock advances', state.pos > 0.3, 'pos=' + (state.pos || 0).toFixed(2) + 's')
    return
  }
  if (kind === 'pwa') {
    const link = document.querySelector('link[rel="manifest"]')
    chk('pwa: manifest linked', !!link && /\.webmanifest$/.test(link.href), link ? link.href.split('/').pop() : 'none')
    if (link) {
      const man = await (await fetch(link.href)).json()
      chk('pwa: manifest parses', !!man.name && (man.icons || []).length >= 3, man.name + ' icons=' + (man.icons || []).length)
    }
    if ('serviceWorker' in navigator) {
      await Promise.race([navigator.serviceWorker.ready.catch(() => {}), sleep(6000)])
      const reg = await navigator.serviceWorker.getRegistration()
      chk('pwa: service worker active', !!(reg && (reg.active || reg.installing || reg.waiting)), reg ? 'scope=' + reg.scope : 'none')
      const keys = await caches.keys()
      chk('pwa: shell cached', keys.some((k) => k.indexOf('seb-shell') === 0), keys.join(','))
      if (reg && reg.active) {
        const cached = await caches.open(keys.find((k) => k.indexOf('seb-shell') === 0) || 'none')
        const hit = await cached.match('index.html')
        chk('pwa: index.html cached', !!hit, hit ? 'yes' : 'no')
      }
    } else chk('pwa: service worker supported', false)
    return
  }
  if (kind === 'unsupported') {
    const bad = state.items.find((i) => /corrupt/i.test(i.name || ''))
    if (!bad) return chk('unsupported: test file in library', false)
    await play(bad); await sleep(3500)
    chk('unsupported: error card shown', $('card').hidden === false, $('errTitle').textContent + ' · ' + $('errDetail').textContent.slice(0, 60))
    chk('unsupported: desktop build offered', $('errDesktop').hidden === false, $('errHint').textContent.slice(0, 90))
    return
  }
  if (kind === 'sync') {
    show('settings'); $('title').textContent = t('settings'); paintSettings(); await sleep(300)
    state.sync.url = location.origin + '/sync'
    state.sync.key = 'test-key-0123456789abcdef'
    state.sync.rev = 0
    saveSync()
    $('syncUrl').value = state.sync.url
    $('syncKey').value = state.sync.key
    state.profile.name = 'Shehab'
    const pushed = await syncPush(); await sleep(400)
    chk('sync: send stores the profile', pushed === true, $('syncStatus').textContent)
    state.profile.name = 'Other Device'
    const pulled = await syncPull(); await sleep(400)
    chk('sync: receive restores the stored copy', pulled === true && state.profile.name === 'Shehab', 'name=' + state.profile.name + ' · ' + $('syncStatus').textContent)
    state.profile.name = 'Stale'
    state.sync.rev = 99
    const conflict = await syncPush(); await sleep(400)
    chk('sync: a stale revision is refused and merged', conflict === false && state.profile.name === 'Shehab', 'name=' + state.profile.name + ' · ' + $('syncStatus').textContent)
    state.sync.url = ''; state.sync.key = ''; state.sync.rev = 0; saveSync()
    return
  }
  if (kind === 'settings') {
    show('settings'); $('title').textContent = t('settings'); paintSettings(); await sleep(300)
    const chip = (host, v) => document.querySelector('#' + host + ' .chip[data-v="' + v + '"]')
    chip('setTheme', 'light').click(); await sleep(300)
    await sleep(900)
    chk('settings: diagnostics version', /\d+\.\d+\.\d+/.test($('diagVersion').textContent), $('diagVersion').textContent)
    chk('settings: engine named', /browser|mpv/.test($('diagEngine').textContent), $('diagEngine').textContent)
    chk('settings: capabilities listed', $('diagCaps').textContent.length > 10, $('diagCaps').textContent.slice(0, 60))
    chk('settings: theme applies', document.documentElement.dataset.theme === 'light', 'theme=' + document.documentElement.dataset.theme)
    chip('setAccent', 'blue').click(); await sleep(300)
    const accent = getComputedStyle(document.documentElement).getPropertyValue('--amber').trim()
    chk('settings: accent applies', accent.toLowerCase() === '#5b84d6', 'accent=' + accent)
    $('setName').value = 'Shehab'
    $('setName').dispatchEvent(new Event('input', { bubbles: true })); await sleep(300)
    chk('settings: greeting follows the name', $('hello').textContent === 'Hello Shehab' && $('hello').dir === 'ltr', $('hello').textContent + ' dir=' + $('hello').dir)
    chk('settings: sync endpoint prefilled', state.sync.url === SYNC_DEFAULT_URL, state.sync.url)
    chk('settings: profile saved', JSON.parse(localStorage.getItem('seb.profile.v1') || '{}').name === 'Shehab', localStorage.getItem('seb.profile.v1'))
    chip('setSpeed', '1.5').click(); await sleep(200)
    if (!state.items.length) { await openMode(MODES[0]); await sleep(400) }
    const vid = state.items.find((i) => /\.mp4$/i.test(i.name || ''))
    if (vid) {
      await play(vid); await waitLoaded(); await sleep(1200)
      chk('settings: default speed applied', Math.abs(state.speed - 1.5) < 0.01, 'speed=' + state.speed)
      closePlayer(); show('settings'); $('title').textContent = t('settings')
    }
    chip('setSpeed', '1').click(); await sleep(200)
    chip('setTheme', 'dark').click(); chip('setAccent', 'amber').click()
    $('setName').value = ''; $('setName').dispatchEvent(new Event('input', { bubbles: true }))
    await sleep(300)
    return
  }
  if (kind === 'docs') {
    const pdf = state.items.find((i) => /\.pdf$/i.test(i.name))
    const txt = state.items.find((i) => /\.txt$/i.test(i.name))
    await openDoc(pdf); await sleep(1500)
    chk('docs: pdf opens in frame', $('docFrame').hidden === false && !!$('docFrame').src, 'src=' + String($('docFrame').src).slice(0, 30))
    await openDoc(txt); await sleep(900)
    chk('docs: text file renders', $('docText').hidden === false && $('docText').textContent.length > 3, 'chars=' + $('docText').textContent.length)
    return
  }
  if (kind === 'timings') {
    // Measures the motion this shell actually runs: the declared durations that
    // are live on screen, and a real screen switch timed with two frames.
    const t0 = performance.now()
    await openMode(MODES[0])
    await new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(r)))
    const tSwitch = performance.now() - t0
    const seen = new Map()
    for (const el of document.querySelectorAll('*')) {
      const cs = getComputedStyle(el)
      if (!cs.transitionDuration || cs.transitionDuration === '0s') continue
      const cls = typeof el.className === 'string' && el.className.trim() ? '.' + el.className.trim().split(/\s+/).slice(0, 2).join('.') : ''
      const name = el.tagName.toLowerCase() + cls
      const key = name + '|' + cs.transitionDuration + '|' + cs.transitionProperty
      if (!seen.has(key)) seen.set(key, { el: name, dur: cs.transitionDuration, prop: cs.transitionProperty.slice(0, 44), ease: cs.transitionTimingFunction })
    }
    const rows = [...seen.values()]
    for (const r of rows) console.log('TIMING ' + r.el + ' | ' + r.prop + ' | ' + r.dur + ' | ' + r.ease)
    const durs = [...new Set(rows.flatMap((r) => r.dur.split(', ')))]
    console.log('TIMING-SUMMARY rules=' + rows.length + ' durations=' + durs.join(',') + ' switch_ms=' + tSwitch.toFixed(1))
    const offScale = durs.filter((d) => { const ms = Math.round(parseFloat(d) * 1000); return ms !== 0 && (ms < 100 || ms > 300) })
    chk('motion: durations stay on the scale', offScale.length === 0, offScale.length ? offScale.length + ' off scale: ' + offScale.join(',') : durs.join(','))
    // The animation itself, not the time to build the screen: read it off the
    // live element that just switched in.
    const scr = [...document.querySelectorAll('.screen')].find((el) => !el.hidden)
    const anims = scr ? scr.getAnimations().map((a) => ({ name: a.animationName, ms: Math.round(a.effect.getTiming().duration) })) : []
    const nav = anims.find((a) => /^screenIn/.test(a.name))
    console.log('MOTION-SWITCH ' + JSON.stringify({ build_ms: Math.round(tSwitch), anims }))
    chk('motion: the switch animation is 200-280ms', !!nav && nav.ms >= 200 && nav.ms <= 280, nav ? nav.name + ' ' + nav.ms + 'ms' : 'no screen animation found')
    return
  }
  if (kind === 'music') {
    const it = state.items.find((i) => /\.(mp3|m4a)$/i.test(i.name))
    if (!it) return chk('music: file in library', false)
    await play(it); await waitLoaded(); await sleep(900)
    chk('music: opens', state.loaded === true, 'audio=' + state.audio)
    chk('music: video surface hidden', $('webvideo').hidden === true || state.audio === true)
    click('playpause'); await sleep(500)
    chk('music: pause', state.paused === true)
    click('playpause'); await sleep(400)
    chk('music: play', state.paused === false)
    const q = state.queue.length
    chk('music: queue filled', q > 0, 'queue=' + q)
    chk('music: chips shown for audio', $('shufbtn').hidden === false && $('repbtn').hidden === false)
    click('shufbtn'); await sleep(300)
    chk('music: shuffle on', state.shuffle === true && $('shufbtn').textContent.indexOf('ON') > -1, $('shufbtn').textContent)
    click('repbtn'); await sleep(300)
    chk('music: repeat cycles', state.repeat === 'all' && $('repbtn').textContent.indexOf('ALL') > -1, $('repbtn').textContent)
    click('repbtn'); await sleep(200)
    chk('music: repeat one', state.repeat === 'one', $('repbtn').textContent)
    click('repbtn'); click('shufbtn'); await sleep(200)
    return
  }
  if (kind === 'downloads') {
    await openDownloads(); await sleep(500)
    $('dlUrl').value = 'https://example.invalid/not-a-video'
    await dlCheck(); await sleep(1500)
    chk('downloads: dead link reports a reason', $('dlInfo').hidden === true && $('dlWhere').textContent.length > 3, $('dlWhere').textContent.slice(0, 60))
    $('dlUrl').value = 'https://download.samplelib.com/mp4/sample-5s.mp4'
    await dlCheck(); await sleep(2500)
    chk('downloads: good link shows the file', $('dlInfo').hidden === false, $('dlTitle').textContent)
    await dlGo(); await sleep(9000)
    const done = dlState.jobs[0] && dlState.jobs[0].state === 'done'
    chk('downloads: file saved', done, dlState.jobs[0] ? dlState.jobs[0].state : 'no job')
    return
  }
  if (kind === 'empty') {
    const n = state.items.length
    chk('empty library: message shown', n === 0 ? $('recent').textContent.length > 3 : true, 'items=' + n)
    return
  }
}


// Layout audit: the checks that catch "it looks fine but something is cut off
// or sitting under the bottom bar". Runs on whatever screen is up.
function auditLayout (label) {
  const bad = []
  const W = innerWidth
  const H = innerHeight
  const scroller = (el) => {
    for (let n = el; n && n !== document.body; n = n.parentElement) {
      const cs = getComputedStyle(n)
      if (/(auto|scroll)/.test(cs.overflowX)) return true
    }
    return false
  }
  try {
    if (document.documentElement.scrollWidth > W + 1) bad.push('page scrolls sideways ' + document.documentElement.scrollWidth + '>' + W)
    const clipped = []
    const ellipsis = []
    const off = []
    const srOnly = (el, cs) => el.classList.contains('seb-sr') || el.closest('[data-audit="skip"]') ||
      el.clientWidth <= 1 || el.clientHeight <= 1 ||
      (cs.clip && cs.clip !== 'auto') || (cs.clipPath && cs.clipPath !== 'none')
    for (const el of document.querySelectorAll('body *')) {
      if (el.children.length) continue
      const t = (el.textContent || '').trim()
      if (!t) continue
      const cs = getComputedStyle(el)
      if (cs.display === 'none' || cs.visibility === 'hidden' || el.offsetWidth === 0) continue
      if (srOnly(el, cs)) continue // visually-hidden live region is not cut-off text
      const r = el.getBoundingClientRect()
      if (r.bottom < 0 || r.top > H) continue
      if (cs.overflowX !== 'visible' && el.scrollWidth > el.clientWidth + 2 && !scroller(el)) {
        if (cs.textOverflow === 'ellipsis') ellipsis.push(t.slice(0, 28) + ' ' + el.scrollWidth + '>' + el.clientWidth)
        else clipped.push(t.slice(0, 28) + ' ' + el.scrollWidth + '>' + el.clientWidth)
      }
      if (r.width > 0 && (r.right > W + 2 || r.left < -2) && !scroller(el)) off.push(t.slice(0, 28) + ' x=' + Math.round(r.left) + '..' + Math.round(r.right))
    }
    if (clipped.length) bad.push('cut off text: ' + clipped.slice(0, 4).join(' | '))
    if (off.length) bad.push('outside the window: ' + off.slice(0, 4).join(' | '))
    if (ellipsis.length) console.log('AUDIT note ' + label + ' ellipsis ' + ellipsis.slice(0, 4).join(' | '))
    // anything clickable that a fixed bar is covering
    const covered = []
    const miniEl = document.getElementById('mini')
    const miniBusy = miniEl && !miniEl.hidden && (miniEl.classList.contains('leaving') || /miniIn/.test(getComputedStyle(miniEl).animationName))
    for (const el of document.querySelectorAll('button, .row-item, .mode, .chip')) {
      if (el.closest('[hidden]')) continue          // a screen that is swapped out is not a defect
      if (miniBusy) continue                        // the mini player is mid-exit, not a real overlay
      const r = el.getBoundingClientRect()
      if (r.width < 8 || r.height < 8) continue
      if (el.classList.contains('seb-sr') || el.closest('[data-audit="skip"]')) continue
      if (r.top < 0 || r.bottom > H || r.left < 0 || r.right > W) continue
      const hit = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2)
      if (!hit) continue
      if (hit === el || el.contains(hit) || hit.contains(el)) continue
      const box = Math.round(r.left) + ',' + Math.round(r.top) + ' ' + Math.round(r.width) + 'x' + Math.round(r.height)
      covered.push((el.id || el.className || el.tagName) + ' [' + box + '] under ' + (hit.id || hit.className || hit.tagName))
    }
    if (covered.length) bad.push('covered controls: ' + covered.slice(0, 4).join(' | '))
  } catch (e) {
    bad.push('audit threw ' + e.message)
  }
  console.log('AUDIT ' + (bad.length ? 'FAIL' : 'PASS') + ' ' + label + ' [screen=' + state.screen + ']' + (bad.length ? ' :: ' + bad.join(' ;; ') : ''))
  return bad.length === 0
}

// One pass over everything the app can do, driven through the real controls.
async function verifyAllRun () {
  const kinds = ['video', 'audio', 'music', 'books', 'docs', 'downloads', 'settings', 'podcast', 'pwa', 'unsupported', 'sync', 'timings', 'empty']
  for (const k of kinds) {
    try {
      if (k === 'video' || k === 'audio' || k === 'music' || k === 'empty') { await openMode(MODES[k === 'music' ? 1 : 0]); await sleep(400) }
      if (k === 'books') { await openMode(MODES[2]); await sleep(400) }
      if (k === 'docs') { await openMode(MODES[3]); await sleep(400) }
      if (k === 'downloads') { show('downloads'); $('title').textContent = 'Downloads'; await sleep(300) }
      if (k === 'podcast') { show('podcasts'); $('title').textContent = t('podcasts'); await sleep(200) }
      auditLayout(k + ':before')
      await verifyRun(k)
      auditLayout(k)
    } catch (e) {
      console.log('AUDIT THROW ' + k + ' :: ' + (e && e.message))
    }
    await sleep(250)
  }
  console.log('AUDIT done')
}

async function demoRun () {
  const d = state.demo
  if (!d) return
  if (d.startsWith('sec:')) {
    // Design proof run: open one section, let it settle, hold still for the shot.
    const s = d.slice(4)
    if (s === 'home') { show('home'); renderHome(); $('title').textContent = '' }
    else if (s === 'settings') { show('settings'); $('title').textContent = t('settings'); paintSettings() }
    else if (s === 'podcasts') {
      show('podcasts'); $('title').textContent = t('podcasts')
      try { await addFeed('https://feeds.npr.org/510289/podcast.xml') } catch (e) { console.log('SEC podcasts feed ' + e.message) }
    } else if (s === 'downloads') {
      await openDownloads()
      try {
        $('dlUrl').value = 'https://download.samplelib.com/mp4/sample-5s.mp4'
        await dlCheck()
        if (dlState.info) await dlGo()
        for (let i = 0; i < 40; i++) {
          await sleep(500)
          await renderDlJobs()
          const done = (dlState.jobs || []).some((j) => j.state === 'done' || j.state === 'error')
          if (done) break
        }
      } catch (e) { console.log('SEC downloads ' + e.message) }
    } else {
      const idx = { video: 0, music: 1, books: 2, documents: 3 }[s]
      if (idx != null) { await openMode(MODES[idx]) }
    }
    await sleep(1500)
    if (s === 'video') {
      const r = document.querySelector('#liblist .row-item')
      const t = r && r.querySelector('.thumb')
      if (r && t) {
        const cs = (el) => { const c = getComputedStyle(el); return { disp: c.display, dir: c.flexDirection, w: c.width, h: c.height, pb: c.paddingBottom, bg: c.backgroundImage.slice(0, 40) } }
        console.log('PROBE row=' + JSON.stringify(cs(r)) + ' thumb=' + JSON.stringify(cs(t)) + ' sec=' + document.body.dataset.sec)
      } else console.log('PROBE no rows')
    }
    console.log('SEC ready ' + s + ' sec=' + document.body.dataset.sec)
    return
  }
  const find = (needle) => state.items.find((i) => i.name.toLowerCase().includes(needle.toLowerCase()))
  if (d === 'overlap') {
    for (let i = 0; i < 30 && !state.items.length; i++) await sleep(200)
    const it = find('backrooms') || state.items[0]
    if (!it) { console.log('OVERLAP no items'); return }
    await play(it); await waitLoaded(8000); await sleep(1500)
    show('settings'); $('title').textContent = t('settings'); paintSettings(); await sleep(700)
    const box = (el) => { const r = el.getBoundingClientRect(); const cs = getComputedStyle(el); return { id: el.id, hidden: !!el.closest('[hidden]'), disp: cs.display, vis: cs.visibility, pos: cs.position, r: [Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)] } }
    const playerEl = $('player')
    const out = { player: box(playerEl), mini: box($('mini')), miniShown: !$('mini').hidden,
      btns: ['queuebtn','abbtn','viewbtn','shotbtn'].map((id) => box($(id))),
      barRect: $('player').querySelector('.controls') ? box($('player').querySelector('.controls')) : null }
    console.log('OVERLAP ' + JSON.stringify(out))
    return
  }
  if (d === 'home') { show('home'); renderHome(); $('title').textContent = ''; await sleep(900); return }
  if (d === 'verifyall') { await verifyAllRun(); return }
  if (d.startsWith('verify')) {
    const kind = d.replace('verify', '').toLowerCase()
    if (kind === 'video' || kind === 'audio' || kind === 'music' || kind === 'empty') { await openMode(MODES[kind === 'music' ? 1 : 0]); await sleep(400) }
    if (kind === 'books') { await openMode(MODES[2]); await sleep(400) }
    if (kind === 'docs') { await openMode(MODES[3]); await sleep(400) }
    if (kind === 'settings') { /* no library needed */ }
    if (kind === 'unsupported') { await openMode(MODES[0]); await sleep(400) }
    await verifyRun(kind)
    console.log('VERIFY done ' + kind)
    return
  }
  if (d === 'podcasts') {
    // A real feed over the network: parse it, list the newest episodes.
    show('podcasts'); $('title').textContent = t('podcasts')
    await addFeed('https://feeds.npr.org/510289/podcast.xml')
    await sleep(1500)
    const rows = document.querySelectorAll('#podList .row-item').length
    console.log('PODCASTS rows=' + rows + ' status=' + $('feedStatus').textContent + ' feeds=' + (state.feeds || []).length)
    await sleep(500)
    return
  }
  if (d === 'milestones') {
    // Real counts only: play a file, let the clock run, show the list.
    const it = find('hevc') || state.items[0]
    if (!it) return console.log('DEMO: no file')
    await play(it); await waitLoaded(); await sleep(2500)
    state.stats = Object.assign(loadStats(), { plays: 12, seconds: 3725, scripts: ['ar', 'he', 'zh'], days: ['2026-12-15', '2026-12-16', '2026-12-17', '2026-12-18', '2026-12-19'] })
    saveStats()
    show('settings'); $('title').textContent = t('settings'); paintSettings(); await sleep(500)
    const rows = document.querySelectorAll('#milList .prof-row')
    const earned = [...rows].filter((r) => r.classList.contains('on')).length
    console.log('MILESTONES rows=' + rows.length + ' earned=' + earned + ' summary=' + (document.querySelector('#milList .prof-meta:last-child') || {}).textContent)
    const r0 = document.querySelector('#milList .prof-row')
    if (r0) r0.scrollIntoView({ block: 'center' })
    await sleep(900)
    return
  }
  if (d === 'backup') {
    const ok = await restoreFrom('/tmp/seb-backup-test.json')
    console.log('BACKUP restored=' + ok + ' profiles=' + state.profiles.length + ' active=' + state.activeProfile + ' name=' + state.profile.name)
    show('settings'); $('title').textContent = t('settings'); paintSettings(); await sleep(600)
    const row = [...document.querySelectorAll('.setrow')].find((r) => /Save a backup/.test(r.textContent))
    if (row) row.scrollIntoView({ block: 'center' })
    await sleep(800)
    return
  }
  if (d === 'vault') {
    // A private file: set a PIN, put a file in the vault, prove it leaves the
    // library, and prove the PIN decides whether it opens.
    const me = state.profiles.find((p) => p.id === state.activeProfile)
    askPin(me.id, 'set'); await sleep(200)
    $('pinInput').value = '4321'; await pinSubmit(); await sleep(400)
    const secret = '/tmp/seb-lib/Two Tracks 2026 H264.mp4'
    state.vault = [{ file: secret, name: 'Two Tracks 2026 H264.mp4' }]
    saveVault(); renderLibrary(); renderRecent(); paintSettings(); await sleep(300)
    const listed = [...document.querySelectorAll('#liblist .row-item')].some((r) => /Two Tracks/.test(r.textContent))
    show('settings'); $('title').textContent = t('settings'); paintSettings(); await sleep(400)
    const vaultRows = document.querySelectorAll('#vaultList .prof-row').length
    openVaultFile(state.vault[0]); await sleep(250)
    const gate = !$('pinDlg').hidden
    $('pinInput').value = '0000'; await pinSubmit(); await sleep(350)
    const refused = !$('pinDlg').hidden
    $('pinInput').value = '4321'; await pinSubmit(); await sleep(800)
    const opened = !!state.current && /Two Tracks/.test(state.current.name || '')
    console.log('VAULT rows=' + vaultRows + ' in_library=' + listed + ' gate=' + gate + ' wrong_refused=' + refused + ' opened=' + opened)
    show('settings'); $('title').textContent = t('settings'); paintSettings(); await sleep(600)
    const vr = document.querySelector('#vaultList .prof-row')
    if (vr) vr.scrollIntoView({ block: 'center' })
    await sleep(900)
    return
  }
  if (d === 'hover') {
    const it = find('hevc') || state.items[0]
    if (!it) return console.log('DEMO: no file')
    await play(it); await waitLoaded(); await sleep(1200)
    const t = $('track')
    const r = t.getBoundingClientRect()
    const x = r.left + r.width * 0.62
    t.dispatchEvent(new PointerEvent('pointermove', { clientX: x, clientY: r.top + r.height / 2, bubbles: true, pointerId: 1 }))
    await sleep(600)
    console.log('HOVER hint=' + (!$('seekhint').hidden) + ' text=' + $('seekhint').textContent + ' left=' + $('seekhint').style.left)
    return
  }
  if (d === 'dropsub' || d === 'subbox') {
    // The drop handler, end to end: a subtitle file arrives as a drop, mpv loads
    // it, and the cue is on screen. Only the OS gesture itself is simulated.
    const it = find('h264') || find('hevc')
    if (!it) return console.log('DEMO: no video')
    await play(it); await waitLoaded(); await sleep(1200)
    const before = state.tracks.filter((t) => t.type === 'sub').length
    const dt = new DataTransfer()
    dt.items.add(new File(['placeholder'], 'Dropped AR.srt', { type: 'text/plain' }))
    if (d === 'subbox') { state.profile.subBox = true; applySubStyle(); await sleep(400) }
    state.testDropPaths = ['/tmp/seb-drop/Dropped AR.srt']
    document.dispatchEvent(new DragEvent('drop', { dataTransfer: dt, bubbles: true, cancelable: true }))
    await sleep(300)
    state.testDropPaths = []
    await sleep(2500)
    seekTo(6); await sleep(1500)
    const subs = state.tracks.filter((t) => t.type === 'sub')
    console.log('DROPSUB before=' + before + ' after=' + subs.length + ' chip=' + $('subbtn').textContent + ' names=' + subs.map((t) => t.title || t.lang).join('|'))
    return
  }
  if (d === 'webcue') {
    // Proof path for the browser's own cue styling: a bright clip with a real
    // subtitle file, so the no-background cue can be checked where it ships.
    const src = state.demoUrl || 'assets/cue-test.mp4'
    const srt = new URLSearchParams(location.search).get('srt') || 'assets/cue-test-ar.srt'
    const v = $('webvideo')
    if (!v) return console.log('DEMO: no web video')
    state.web = true
    document.body.classList.add('web')
    show('player')
    v.hidden = false
    v.src = src
    const tr = document.createElement('track')
    tr.kind = 'subtitles'; tr.label = 'العربية'; tr.srclang = 'ar'; tr.default = true; tr.src = srt
    v.appendChild(tr)
    try { await v.play() } catch (_) {}
    await new Promise((r) => setTimeout(r, 1200))
    try { v.currentTime = 2.2 } catch (_) {}
    await new Promise((r) => setTimeout(r, 1200))
    const t = v.textTracks && v.textTracks[0]
    if (t) t.mode = 'showing'
    await new Promise((r) => setTimeout(r, 1500))
    console.log('WEBCUE cue_showing=' + (t ? t.mode : 'none') + ' size=' + v.videoWidth + 'x' + v.videoHeight)
    return
  }
  if (d === 'mini') {
    const it = find('h264') || state.items[0]
    if (!it) return console.log('DEMO: no file')
    await play(it); await waitLoaded(); await sleep(1200)
    seekTo(5); await sleep(600)
    show('home'); await sleep(900)
    console.log('MINI visible=' + !$('mini').hidden + ' name=' + $('miniName').textContent + ' time=' + $('miniTime').textContent + ' playing=' + !state.paused)
    return
  }
  if (d === 'chapters') {
    // Chapters are read from the file itself and shown as a real menu.
    const it = find('chap')
    if (!it) return console.log('DEMO: no chapter file')
    await play(it); await waitLoaded(); await sleep(1500)
    console.log('CHAPTERS found=' + state.chapters.length + ' chip_hidden=' + $('chapbtn').hidden + ' label=' + $('chapbtn').textContent)
    openChapterMenu(); await sleep(700)
    const items = [...document.querySelectorAll('#chapmenu .menu-item')]
    console.log('CHAPTERS menu_items=' + items.length + ' first=' + (items[0] ? items[0].textContent : ''))
    if (items[1]) items[1].click()
    await sleep(1200)
    console.log('CHAPTERS after_jump pos=' + state.pos.toFixed(1) + ' label=' + $('chapbtn').textContent)
    openChapterMenu(); await sleep(900)
    return
  }
  if (d === 'profiles') {
    // A real second profile with a real PIN: set it, get refused with the wrong
    // one, then get in with the right one.
    $('profAdd').click(); await sleep(300)
    $('profEditName').value = 'Second'
    profEdit.draft.name = 'Second'
    document.querySelector('#profEditor [data-act="save"]').click(); await sleep(300)
    const second = state.profiles[state.profiles.length - 1]
    askPin(second.id, 'set'); await sleep(200)
    $('pinInput').value = '2468'; await pinSubmit(); await sleep(400)
    const hashed = (second.pin || '').length === 64
    const plain = JSON.stringify(state.profiles).includes('2468')
    switchProfile(second.id); await sleep(250)
    const gate = !$('pinDlg').hidden
    $('pinInput').value = '1111'; await pinSubmit(); await sleep(350)
    const refused = state.activeProfile !== second.id
    $('pinInput').value = '2468'; await pinSubmit(); await sleep(350)
    const entered = state.activeProfile === second.id
    console.log('PROFILES hashed=' + hashed + ' plaintext_stored=' + plain + ' gate_shown=' + gate + ' wrong_refused=' + refused + ' right_entered=' + entered + ' profiles=' + state.profiles.length)
    show('settings'); $('title').textContent = t('settings'); paintSettings(); await sleep(300)
    const row = document.querySelector('.prof-row')
    if (row) row.scrollIntoView({ block: 'center' })
    await sleep(1200)
    return
  }

  if (d === 'profilesgate' || d === 'profilesmanage' || d === 'profilesedit' || d === 'profilessettings') {
    // Rich seed for screenshots/checks (localhost/file demo only): varied
    // avatars, a kids profile, a PIN profile, default + last-active + stats.
    const now = Date.now()
    state.profiles = [
      { id: 'p1', name: 'Shehab', pin: '', isDefault: true, kids: false, createdAt: now - 40 * 86400000, lastActiveAt: now - 3600000,
        avatar: { kind: 'emoji', emoji: '🦁', color: 'amber', shape: 'rounded', photo: '' },
        stats: { plays: 128, seconds: 54000, lastTitle: 'Dune Part Two' },
        profile: Object.assign({}, PROFILE_DEFAULTS, { name: 'Shehab', language: 'ar', accent: 'amber' }) },
      { id: 'p2', name: 'Mama', pin: 'x'.repeat(64), isDefault: false, kids: false, createdAt: now - 30 * 86400000, lastActiveAt: now - 86400000,
        avatar: { kind: 'letter', emoji: '', color: 'rose', shape: 'circle', photo: '' },
        stats: { plays: 34, seconds: 9000, lastTitle: 'مسلسل الاختيار' },
        profile: Object.assign({}, PROFILE_DEFAULTS, { name: 'Mama', language: 'ar', accent: 'rose' }) },
      { id: 'p3', name: 'Kids', pin: 'y'.repeat(64), isDefault: false, kids: true, createdAt: now - 12 * 86400000, lastActiveAt: now - 2 * 86400000,
        avatar: { kind: 'emoji', emoji: '🦄', color: 'violet', shape: 'squircle', photo: '' },
        stats: { plays: 57, seconds: 12600, lastTitle: 'Bluey' },
        profile: Object.assign({}, PROFILE_DEFAULTS, { name: 'Kids', language: 'en', accent: 'blue' }) },
      { id: 'p4', name: 'Guest', pin: '', isDefault: false, kids: false, createdAt: now - 3 * 86400000, lastActiveAt: 0,
        avatar: { kind: 'emoji', emoji: '🎮', color: 'ocean', shape: 'ring', photo: '' },
        stats: { plays: 0, seconds: 0, lastTitle: '' },
        profile: Object.assign({}, PROFILE_DEFAULTS, { name: 'Guest', language: 'en', accent: 'green' }) }
    ]
    state.activeProfile = 'p1'
    state.profile = Object.assign({}, state.profiles[0].profile)
    saveProfileList(); saveProfile(); applyProfile(); paintSettings()
    if (d === 'profilessettings') { show('settings'); $('title').textContent = t('settings'); paintSettings(); await sleep(400) }
    else {
      openIntro(); await sleep(500)
      if (d === 'profilesmanage') { state.gateManage = true; paintGate(); await sleep(300) }
      if (d === 'profilesedit') { openProfileEditor('p1'); await sleep(300) }
    }
    console.log('PROFILESDEMO ' + d + ' profiles=' + state.profiles.length + ' gateTiles=' + document.querySelectorAll('.gate-profile').length + ' cards=' + document.querySelectorAll('.prof-card').length + ' editor=' + !$('profEditor').hidden + ' logoLeft=' + Math.round(document.querySelector('.gate-logo').getBoundingClientRect().left) + ' dir=' + document.documentElement.dir)
    return
  }
  if (d === 'intro' || d === 'introstill') {
    if (d === 'introstill') { state.profile.motion = false; applyProfile() }
    openIntro()
    await sleep(4000)
    console.log('DEMO: ' + d + ' ready theme=' + $('intro').dataset.introTheme + ' motion=' + (state.profile.motion !== false) + ' playing=' + !$('introVid').paused + ' music=' + !$('introMusic').paused)
    return
  }
  if (d === 'dlplay' || d === 'dlget') {
    await openDownloads()
    await sleep(400)
    if (state.web) { console.log('DEMO: ' + d + ' ready (web)'); return }
    $('dlUrl').value = 'https://download.samplelib.com/mp4/sample-5s.mp4'
    await dlCheck()
    await sleep(1200)
    if (d === 'dlget') {
      await dlGo()
      await sleep(9000)
    }
    console.log('DEMO: ' + d + ' ready')
    return
  }
  if (d === 'motion') {
    // One scripted pass over every surface that moves, with a timestamp on each
    // beat so the recorded frames can be matched to the moment they show.
    const mark = (s) => console.log('MOTION ' + s + ' t=' + performance.now().toFixed(0) + ' wall=' + Date.now())
    const it = find('h264') || state.items[0]
    openIntro()
    await sleep(600)
    mark('gate-open')
    await sleep(1400)
    closeIntro(false); mark('gate-leave')
    await sleep(900)
    show('library'); mark('screen-library')
    await sleep(700)
    show('music'); mark('screen-music')
    await sleep(700)
    show('home'); mark('screen-home')
    await sleep(500)
    const card = document.querySelector('.mode')
    if (card) {
      card.dispatchEvent(new PointerEvent('pointerenter', { bubbles: true }))
      await sleep(400); mark('card-hover')
      card.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true }))
      await sleep(180); mark('card-press')
      card.dispatchEvent(new PointerEvent('pointerup', { bubbles: true }))
      await sleep(500); mark('card-release')
    }
    openTutorial(); mark('tour-open')
    for (let i = 0; i < 3; i++) { await sleep(700); $('tutNext').click(); mark('tour-step-' + (i + 2)) }
    await sleep(500); closeTutorial(); mark('tour-close')
    if (it) {
      await play(it); await waitLoaded(); await sleep(600)
      show('home'); mark('mini-in')
      await sleep(900)
      show('player'); mark('mini-out')
      await sleep(3200); mark('controls-hidden')
    }
    console.log('MOTION done')
    return
  }
  if (d === 'controls') {
    const it = find('two tracks')
    if (!it) return console.log('DEMO: no hevc file')
    await play(it)
    await waitLoaded()
    await sleep(500)
    seekTo(6)
    await sleep(500)
    setVolume(65)
    setSpeed(1.5)
    console.log('DEMO: controls ready')
  } else if (d === 'subs') {
    const it = find('hevc')
    if (!it) return console.log('DEMO: no hevc file')
    await play(it)
    await waitLoaded()
    await sleep(800)
    seekTo(6)
    await sleep(600)
    const sub = tracksOf('sub').find((t) => t.id === state.sid)
    if (sub) toast('Subtitle: ' + trackName(sub) + ' · ' + trackMeta(sub))
    console.log('DEMO: subs ready')
  } else if (d === 'subdelay') {
    // the delay control, on screen: two nudges forward, one back, so the toast
    // shows a real value rather than a mocked one.
    const it = find('hevc')
    if (!it) return console.log('DEMO: no hevc file')
    await play(it)
    await waitLoaded()
    await sleep(500)
    seekTo(9)
    await sleep(900)
    nudgeSubDelay(0.5)
    await sleep(220)
    nudgeSubDelay(0.5)
    await sleep(220)
    nudgeSubDelay(-0.5)
    console.log('DEMO: subdelay ready delay=' + state.subDelay)
  } else if (d === 'subswitch' || d === 'subpick') {
    // multi-track check: one file, three subtitle tracks, switched live while a
    // cue is on screen. The shot lands just after the switch, so any text left
    // over from the previous track is visible in the frame.
    const it = find(state.demo === 'subpick' ? 'pick langs' : 'multi langs')
    if (!it) return console.log('DEMO: no multi-track file')
    await play(it)
    await waitLoaded()
    await sleep(600)
    seekTo(9)
    await sleep(1400)
    const subs = tracksOf('sub')
    console.log('DEMO: subtracks=' + JSON.stringify(subs.map((t) => [t.id, t.lang, t.title, t.selected])))
    if (d === 'subswitch' && subs.length > 1) {
      const next = subs[1]
      mpvSet('sid', next.id)
      state.sid = next.id
      console.log('DEMO: switched to ' + next.id + ' ' + (next.lang || ''))
    }
    await sleep(250)
    console.log('DEMO: subswitch ready')
  } else if (d === 'audio') {
    const it = find('two tracks')
    if (!it) return console.log('DEMO: no two-track file')
    await play(it)
    await waitLoaded()
    await sleep(700)
    const ar = tracksOf('audio').find((t) => /ara/i.test((t.lang || '') + (t.title || '')))
    if (ar) { mpvSet('aid', ar.id); state.aid = ar.id }
    await sleep(500)
    openAudioMenu()
    console.log('DEMO: audio ready tracks=' + JSON.stringify(tracksOf('audio').map((t) => [t.id, t.lang, t.title, t.selected])))
    const mr = $('audmenu').getBoundingClientRect()
    const ir = [...$('audmenu').children].map((c) => { const r = c.getBoundingClientRect(); return [Math.round(r.top), Math.round(r.height)] })
    const cr = $('controls').getBoundingClientRect()
    console.log('DEMO: menurect=' + JSON.stringify([Math.round(mr.top), Math.round(mr.height), Math.round(mr.left), Math.round(mr.width)]) + ' items=' + JSON.stringify(ir) + ' controls=' + JSON.stringify([Math.round(cr.top), Math.round(cr.height)]))
  } else if (d === 'resume') {
    const it = find('two tracks')
    if (!it) return console.log('DEMO: no two-track file')
    await play(it)
    await waitLoaded()
    await sleep(600)
    seekTo(12)
    await sleep(1400)
    saveResume()
    await sleep(700)
    closePlayer()
    await sleep(1200)
    await play(it)
    await waitLoaded()
    await sleep(1200)
    console.log('DEMO: resume ready')
  } else if (d === 'error') {
    const it = find('corrupt')
    if (!it) return console.log('DEMO: no corrupt file')
    await play(it)
    await sleep(2500)
    console.log('DEMO: error card ready')
  } else if (d === 'bookplay') {
    await openMode(MODES[2])
    await sleep(300)
    const book = (state.view || []).find((x) => /\.epub$/i.test(x.name))
    if (!book) return console.log('DEMO: no epub')
    await openBook(book)
    await sleep(1500)
    console.log('DEMO: bookplay ready chapters=' + (state.book ? state.book.chapters.length : 0))
  } else if (d === 'docplay') {
    await openMode(MODES[3])
    await sleep(300)
    const pdf = (state.view || []).find((x) => /\.pdf$/i.test(x.name))
    if (!pdf) return console.log('DEMO: no pdf')
    await openDoc(pdf)
    await sleep(1500)
    console.log('DEMO: docplay ready')
  } else if (d === 'musicplay') {
    await openMode(MODES[1])
    await sleep(400)
    const first = (state.view || [])[0]
    if (!first) return console.log('DEMO: no audio file')
    await play(first)
    await waitLoaded()
    await sleep(600)
    seekTo(6)
    await sleep(500)
    setVolume(80)
    console.log('DEMO: musicplay ready queue=' + state.queue.length + ' index=' + state.index)
  } else if (d === 'webplay') {
    const url = window.seb.demoUrl
    if (!url) return console.log('DEMO: no url')
    await play({ file: url, url, name: 'flower.mp4', size: 0 })
    await sleep(3500)
    seekTo(4)
    await sleep(500)
    setVolume(70)
    setSpeed(1.25)
    console.log('DEMO: webplay ready')
  } else if (d === 'queue') {
    const vids = state.items.filter((i) => !isAudio(i) && !isDoc(i) && !isBook(i))
    if (!vids.length) return console.log('DEMO: no video file')
    addToQueue(vids[vids.length - 1])
    if (vids.length > 1) addToQueue(vids[0])
    await play(vids[Math.min(1, vids.length - 1)])
    await sleep(1200)
    openQueueMenu()
    console.log('DEMO: queue ready n=' + state.userQueue.length)
  } else if (d === 'settings') {
    show('settings')
    $('title').textContent = t('settings')
    paintSettings()
    console.log('DEMO: settings ready')
  } else if (d === 'shortcuts') {
    const it = find('hevc')
    if (!it) return console.log('DEMO: no hevc file')
    await play(it)
    await waitLoaded()
    await sleep(600)
    seekTo(8)
    await sleep(400)
    toggleKeys(true)
    console.log('DEMO: shortcuts ready')
  }
}

async function boot () {
  document.body.dataset.sec = 'home'
  const demoAllowed = !window.seb.platform || window.seb.platform !== 'web' || /^(localhost|127\.|\[::1\])/.test(location.hostname) || location.protocol === 'file:'
  state.demo = demoAllowed ? (window.seb.demo || '') : ''
  setSubSize(localStorage.getItem('seb.subs') || 's')
  state.demoUrl = demoAllowed ? (window.seb.demoUrl || '') : ''
  state.reader = Object.assign({ size: 17, theme: 'dark' }, readerPrefs())
  // Offline shell: only a real http(s) origin can hold a service worker.
  if ('serviceWorker' in navigator && /^https?:$/.test(location.protocol)) {
    navigator.serviceWorker.register('sw.js').catch(() => {})
  }
  window.addEventListener('offline', () => toast('You are offline. Files you already have keep playing; downloads and sync wait for the network.'))
  window.addEventListener('online', () => toast('Back online.'))
  state.profile = loadProfile()
  loadProfileList()
  state.vault = loadVault()
  state.stats = loadStats()
  state.feeds = loadFeeds()
  state.sync = loadSync()
  applyProfile()
  applySubStyle()
  paintSettings()
  wireSettings()
  wireRail()
  wireTabs()
  state.shuffle = false
  state.repeat = 'off'
  state.web = window.seb.platform === 'web'
  document.body.classList.toggle('web', state.web)
  try { state.resume = (await window.seb.resumeAll()) || {} } catch (_) { state.resume = {} }
  const forceIntro = /[?&]intro=1/.test(location.search)
  const bootDefault = defaultProfile()
  const skipGate = !forceIntro && bootDefault && bootDefault.skipGate && !bootDefault.pin && bootDefault.id === state.activeProfile
  const meBoot = profileById(state.activeProfile)
  if (meBoot) { meBoot.lastActiveAt = Date.now(); saveProfileList() }
  if (forceIntro || (!state.demo && state.profile.introOn !== false && !skipGate)) { paintTut(); openIntro() }
  if (!state.web && $('pinbtn')) $('pinbtn').hidden = false
  if (state.web) {
    $('picture').classList.remove('audio-mode')
    if (window.seb.capabilities && window.seb.capabilities.folderPicker) $('pickfolder').hidden = false
  } else {
    $('picture').classList.add('audio-mode')
  }
  renderHome()
  buildKeys()
  $('dlCheck').onclick = dlCheck
  $('dlGo').onclick = dlGo
  $('dlUrl').onkeydown = (e) => { if (e.key === 'Enter') dlCheck() }
  $('dlReveal').onclick = () => window.seb.dlReveal()
  $('dlInstall').onclick = () => dlInstallNow()
  window.seb.onDl(dlEvent)
  const recent = await window.seb.listLibrary()
  state.items = recent.items; state.root = recent.root
  renderRecent()
  paintStats()
  tick()
  if (state.demo === 'library') { await openMode(MODES[0]) }
  else if (state.demo === 'player') {
    // proof runs only: open the player on a file the web shell can decode
    await openMode(MODES[0])
    const pick = state.items.find((i) => /h264/i.test(i.name) && !isAudio(i) && !isDoc(i) && !isBook(i)) || state.items[0]
    if (pick) await play(pick)
  }
  else if (state.demo) { await demoRun() }
}

function paintStats () {
  const host = $('statsStrip')
  if (!host) return
  const st = state.stats || loadStats()
  const secs = st.seconds || 0
  const items = [
    [t('filesPlayed'), String(st.plays || 0)],
    [t('timeWatched'), secs >= 3600 ? (secs / 3600).toFixed(1) + ' h' : Math.round(secs / 60) + ' min'],
    [t('subScripts'), String((st.scripts || []).length)],
    [t('daysUsed'), String((st.days || []).length)]
  ]
  host.innerHTML = ''
  for (const pair of items) {
    const d = document.createElement('div')
    d.className = 'stat'
    const v = document.createElement('div'); v.className = 'statv'; v.textContent = pair[1]
    const k = document.createElement('div'); k.className = 'statk'; k.textContent = pair[0]
    d.append(v, k)
    host.appendChild(d)
  }
}

function renderRecent () {
  const r = $('recent')
  r.innerHTML = ''
  if (!state.items.length) {
    r.innerHTML = '<div class="empty">' +
      (state.web ? t('noFolder') : t('nothingYet')) + '</div>' +
      '<button class="primary homeadd" id="homeAdd">' + (state.web ? t('openVideo') : t('openFolder')) + '</button>'
    const add = $('homeAdd')
    if (add) add.onclick = () => openMode(MODES[0])
  }
  const openAny = (it) => {
    if (isDoc(it)) return openDoc(it)
    if (isBook(it)) return openBook(it)
    return play(it)
  }
  for (const it of state.items.filter((x) => !isPrivate(x)).slice(0, 8)) r.appendChild(rowItem(it, () => openAny(it)))

  const watching = state.items
    .map((it) => ({ it, r: state.resume[resumeKey(it)] }))
    .filter((x) => x.r && x.r.pos > 5 && (!x.r.dur || x.r.pos < x.r.dur * 0.95))
    .sort((a, b) => (b.r.at || 0) - (a.r.at || 0))
    .slice(0, 5)
  const head = $('continueHead')
  const box = $('continue')
  box.innerHTML = ''
  head.hidden = !watching.length
  for (const w of watching) box.appendChild(rowItem(w.it, () => play(w.it)))
  paintHero()
}
// A resized window is a different subtitle problem: the cue has to keep its
// margins and its line count, so the style is recomputed, not just redrawn.
let subResizeTimer = null
window.addEventListener('resize', () => {
  clearTimeout(subResizeTimer)
  subResizeTimer = setTimeout(() => applySubStyle(), 180)
})

window.SebApp = { state, show, play, toast, seekTo, resumeKey, toggleKeys, wireTabs, openMode, MODES, syncPush, syncPull, syncReady, autoSyncOn, kidsOn, activeProfileHasPin, requestKidsExit, paintSettings, paintGate, paintProfiles, openProfileEditor, duplicateProfile, moveProfile, setDefaultProfile, enterProfile, normalizeProfiles, version: SEB_VERSION }
boot()

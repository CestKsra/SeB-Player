'use strict'
/* Unit tests + live integration against ../relay/server.js (same protocol
 * the Android client speaks). Run: node watch-party.test.js */
const assert = require('assert')
const crypto = require('crypto')
const WP = require('./watch-party.js')
const { createServer } = require('../relay/server.js')

const sha = (s) => crypto.createHash('sha256').update(s).digest('hex')
const film = { sha256: sha('film-v1'), sizeBytes: 1500000000, durationSec: 5400 }

function fakePlayer (position, paused) {
  return {
    position, paused, rate: 1, duration: 5400, calls: [],
    getState () { return { position: this.position, paused: this.paused, rate: this.rate, duration: this.duration } },
    play () { this.paused = false; this.calls.push('play') },
    pause () { this.paused = true; this.calls.push('pause') },
    seek (s) { this.position = s; this.calls.push('seek:' + s) },
    setRate (r) { this.rate = r; this.calls.push('rate:' + r) }
  }
}
const waitFor = (party, ev) => new Promise((resolve, reject) => {
  const t = setTimeout(() => reject(new Error('timeout ' + ev)), 4000)
  party.on(ev, (d) => { clearTimeout(t); resolve(d) })
})

// ---- unit: verdicts / drift / offset match relay/protocol.js ----
assert.strictEqual(WP.matchVerdict(film, { ...film }), 'exact')
assert.strictEqual(WP.matchVerdict(film, { ...film, sha256: sha('x') }),
  'same-duration-different-file')
assert.strictEqual(WP.matchVerdict(film, { ...film, sha256: sha('x'), durationSec: 10 }), 'different')
assert.deepStrictEqual(WP.decideCorrection(-200), { action: 'rate', rate: 1.05 })
assert.strictEqual(WP.decideCorrection(50).action, 'none')
assert.strictEqual(WP.decideCorrection(5000).action, 'seek-and-rebuffer')

// seb adapter: ms state in, mpv-style commands out (same Electron + Web)
const cmds = []
const adapter = WP.sebPlayerAdapter({ cmd: (...a) => cmds.push(a) },
  () => ({ pos: 90500, duration: 5400000, paused: true, speed: 1.25 }))
assert.deepStrictEqual(adapter.getState(),
  { position: 90.5, duration: 5400, paused: true, rate: 1.25 })
adapter.seek(42); adapter.pause(); adapter.setRate(0.95)
assert.deepStrictEqual(cmds, [['seek', 42, 'absolute'],
  ['set_property', 'pause', true], ['set_property', 'speed', 0.95]])

// scheduled start: pre-seek + hold, play at deadline (fake timers)
{
  const sent = []
  let timer = null
  const p = fakePlayer(0, false)
  const guest = WP.createParty({
    transport: { send: (s) => sent.push(JSON.parse(s)), onMessage: () => {} },
    player: p, name: 'G', now: () => 10000,
    setTimeout: (fn, ms) => { timer = { fn, ms }; return 1 }, clearTimeout: () => {}
  })
  guest.role = 'guest'
  const how = guest.applyState({ playing: true, positionSec: 600, rate: 1,
    serverTimeMs: 11500, epoch: 3 })
  assert.strictEqual(how, 'scheduled')
  assert.strictEqual(p.position, 600); assert.strictEqual(p.paused, true)
  assert.strictEqual(timer.ms, 1500)
  timer.fn(); assert.strictEqual(p.paused, false)
  // stale epoch ignored
  assert.strictEqual(guest.applyState({ playing: false, positionSec: 0, rate: 1,
    serverTimeMs: 10000, epoch: 2 }), 'stale-epoch')
}

;(async () => {
  // ---- integration: real relay, host + guest desktop clients ----
  const server = createServer()
  await new Promise((r) => server.listen(0, '127.0.0.1', r))
  const url = 'ws://127.0.0.1:' + server.address().port
  const hostPlayer = fakePlayer(600, true)
  const guestPlayer = fakePlayer(0, true)
  const host = WP.createParty({ transport: WP.webSocketTransport(url),
    player: hostPlayer, name: 'HostPC' })
  const guest = WP.createParty({ transport: WP.webSocketTransport(url),
    player: guestPlayer, name: 'GuestWeb' })

  const roomP = waitFor(host, 'room')
  host.createRoom(film)
  const room = await roomP
  assert.match(room.code, /^[23456789ABCDEFGHJKMNPQRSTUVWXYZ]{8}$/)

  const verdictP = waitFor(guest, 'file_verdict')
  const joinedP = waitFor(guest, 'joined')
  guest.joinRoom(room.code)
  const joined = await joinedP
  assert.strictEqual(joined.hostFile.sha256, film.sha256)
  guest.announceFile({ ...film })
  assert.strictEqual(await verdictP, 'exact')
  guest.setReady(true)

  // host scheduled play -> guest pre-seeks to 600, then plays at deadline
  const syncP = waitFor(guest, 'sync')
  hostPlayer.paused = false
  host.sync('play', 600, 1)
  assert.strictEqual((await syncP).how, 'scheduled')
  assert.strictEqual(guestPlayer.position, 600)
  await new Promise((r) => setTimeout(r, 1700))
  assert.strictEqual(guestPlayer.paused, false, 'guest started at scheduled time')

  // host pause + seek propagate
  let p = waitFor(guest, 'sync'); host.sync('pause', 605, 1); await p
  assert.strictEqual(guestPlayer.paused, true)
  p = waitFor(guest, 'sync'); host.sync('seek', 1800, 1); await p
  assert.strictEqual(guestPlayer.position, 1800)

  // guest sync is rejected host_only; chat + reaction flow both ways
  const errP = waitFor(guest, 'error'); guest.sync('pause', 0, 1)
  assert.strictEqual(await errP, 'host_only')
  const chatP = waitFor(guest, 'chat'); host.chat('يلا نبدأ')
  assert.strictEqual((await chatP).text, 'يلا نبدأ')
  const reactP = waitFor(host, 'reaction'); assert.strictEqual(guest.react('🔥'), true)
  assert.strictEqual((await reactP).emoji, '🔥')
  assert.strictEqual(guest.react('💣'), false)

  // clock sync round-trip
  guest.pingTime()
  await new Promise((r) => setTimeout(r, 200))
  assert.ok(Math.abs(guest.clockOffsetMs()) < 1000, 'offset sane on localhost')

  server.close()
  console.log('watch-party desktop/web: unit + relay integration tests passed')
  process.exit(0)
})().catch((e) => { console.error(e); process.exit(1) })

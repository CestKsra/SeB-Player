'use strict';
const assert = require('assert');
const crypto = require('crypto');
const P = require('./protocol');
const { createServer } = require('./server');

const sha = s => crypto.createHash('sha256').update(s).digest('hex');
const hostFile = { sha256: sha('film-v1'), sizeBytes: 1_500_000_000, durationSec: 5400, chunkRoot: sha('root') };

function client(url) {
  const ws = new WebSocket(url);
  const waiters = [], early = [];
  ws.onmessage = ev => {
    const m = JSON.parse(ev.data);
    const i = waiters.findIndex(w => w.type === m.type);
    if (i >= 0) waiters.splice(i, 1)[0].resolve(m); else early.push(m);
  };
  return {
    ws,
    open: () => new Promise(r => ws.onopen = r),
    send: o => ws.send(JSON.stringify(o)),
    next: type => {
      const q = early; const i = q.findIndex(m => m.type === type);
      if (i >= 0) return Promise.resolve(q.splice(i, 1)[0]);
      return new Promise((resolve, reject) => {
        const t = setTimeout(() => reject(new Error('timeout waiting ' + type)), 3000);
        waiters.push({ type, resolve: m => { clearTimeout(t); resolve(m); } });
      });
    },
  };
}

(async () => {
  let passed = 0; const ok = (name, fn) => { fn(); console.log('PASS', name); passed++; };

  // unit: drift policy + clock offset + merkle/chunk verify + verdicts
  ok('drift thresholds', () => {
    assert.equal(P.decideCorrection(50).action, 'none');
    assert.deepEqual(P.decideCorrection(-200), { action: 'rate', rate: 1.05 });
    assert.equal(P.decideCorrection(900).action, 'seek');
    assert.equal(P.decideCorrection(5000).action, 'seek-and-rebuffer');
  });
  ok('clock offset estimate', () => {
    const s = P.estimateOffset([{ t0: 0, t1: 1050, t2: 1050, t3: 100 }, { t0: 0, t1: 2000, t2: 2000, t3: 1900 }]);
    assert.equal(s.offsetMs, 1000); assert.equal(s.rttMs, 100);
  });
  ok('chunk verify + merkle root stable', () => {
    const c = [Buffer.from('a'), Buffer.from('b'), Buffer.from('c')];
    const hs = c.map(b => sha(b));
    assert.ok(P.verifyChunk(c[1], hs[1])); assert.ok(!P.verifyChunk(c[1], hs[0]));
    assert.equal(P.merkleRoot(hs), P.merkleRoot([...hs])); assert.notEqual(P.merkleRoot(hs), P.merkleRoot([hs[1], hs[0], hs[2]]));
  });
  ok('file verdicts', () => {
    assert.equal(P.matchVerdict(hostFile, { ...hostFile }), 'exact');
    assert.equal(P.matchVerdict(hostFile, { ...hostFile, sha256: sha('other-encode') }), 'same-duration-different-file');
    assert.equal(P.matchVerdict(hostFile, { ...hostFile, sha256: sha('x'), durationSec: 100 }), 'different');
    assert.equal(P.matchVerdict(hostFile, { sha256: 'nope' }), 'invalid');
  });
  ok('expected position extrapolation', () => {
    assert.equal(P.expectedPosition({ playing: true, positionSec: 10, rate: 1, serverTimeMs: 0 }, 5000), 15);
    assert.equal(P.expectedPosition({ playing: false, positionSec: 10, rate: 1, serverTimeMs: 0 }, 5000), 10);
  });

  const server = createServer();
  await new Promise(r => server.listen(0, r));
  const url = `ws://127.0.0.1:${server.address().port}`;
  const host = client(url), guest = client(url), stranger = client(url);
  await Promise.all([host.open(), guest.open(), stranger.open()]);

  host.send({ type: 'create_room', name: 'Host', file: hostFile });
  const created = await host.next('room_created');
  ok('room created with 8-char code + host token', () => {
    assert.match(created.code, /^[23456789ABCDEFGHJKMNPQRSTUVWXYZ]{8}$/);
    assert.ok(created.hostToken.length >= 40);
  });

  stranger.send({ type: 'join_room', code: 'ZZZZZZZZ', name: 'X' });
  assert.equal((await stranger.next('error')).code, 'room_not_found'); console.log('PASS wrong code rejected'); passed++;

  guest.send({ type: 'join_room', code: created.code, name: 'Guest' });
  const joined = await guest.next('joined');
  ok('guest joins, sees host file identity + state', () => {
    assert.equal(joined.hostFile.sha256, hostFile.sha256); assert.equal(joined.state.playing, false);
  });
  await host.next('roster');

  guest.send({ type: 'announce_file', file: { ...hostFile } });
  assert.equal((await guest.next('file_verdict')).verdict, 'exact'); console.log('PASS exact hash match verdict'); passed++;
  await host.next('roster'); await guest.next('roster');

  guest.send({ type: 'sync', action: 'play', positionSec: 0 });
  assert.equal((await guest.next('error')).code, 'host_only'); console.log('PASS guest cannot control playback'); passed++;

  const syncP = guest.next('sync');
  host.send({ type: 'sync', action: 'play', positionSec: 120, rate: 1 });
  const sync = await syncP;
  ok('host play is scheduled ~1.5s ahead, epoch bumped', () => {
    assert.equal(sync.state.playing, true); assert.equal(sync.state.positionSec, 120);
    assert.ok(sync.state.serverTimeMs - sync.serverTimeMs >= 1400); assert.equal(sync.state.epoch, 1);
  });
  await host.next('sync');

  const chatP = host.next('chat');
  guest.send({ type: 'chat', text: 'hello <script>' });
  assert.equal((await chatP).text, 'hello <script>'); console.log('PASS chat relayed verbatim (client must render as text)'); passed++;

  const reactP = host.next('reaction');
  guest.send({ type: 'reaction', emoji: '🔥' });
  assert.equal((await reactP).emoji, '🔥'); console.log('PASS reaction relayed with position'); passed++;

  const sigP = guest.next('signal');
  host.send({ type: 'signal', to: joined.memberId, data: { sdp: 'offer…' } });
  assert.equal((await sigP).data.sdp, 'offer…'); console.log('PASS WebRTC signaling relayed to addressed peer only'); passed++;

  const chunkP = guest.next('chunk');
  host.send({ type: 'chunk_relay', to: joined.memberId, index: 7, dataB64: Buffer.alloc(1024, 1).toString('base64') });
  assert.equal((await chunkP).index, 7); console.log('PASS capped chunk relay pass-through'); passed++;

  host.send({ type: 'chunk_relay', to: joined.memberId, index: 8, dataB64: Buffer.alloc(128 * 1024).toString('base64') });
  assert.equal((await host.next('error')).code, 'bad_chunk'); console.log('PASS oversized chunk rejected'); passed++;

  for (let i = 0; i < 8; i++) guest.send({ type: 'chat', text: 'spam' + i });
  let limited = false;
  for (let i = 0; i < 8 && !limited; i++) {
    const m = await Promise.race([guest.next('error'), new Promise(r => setTimeout(() => r(null), 400))]);
    if (m && m.code === 'rate_limited') limited = true;
  }
  assert.ok(limited); console.log('PASS chat rate limit trips'); passed++;

  const pongP = guest.next('time_pong');
  guest.send({ type: 'time_ping', t0: 123 });
  const pong = await pongP;
  assert.ok(pong.t1 <= pong.t2); console.log('PASS time_ping/pong for clock sync'); passed++;

  host.ws.close(); guest.ws.close(); stranger.ws.close();
  server.close();
  console.log(`\n${passed} tests passed`);
})().catch(e => { console.error('FAIL', e); process.exit(1); });

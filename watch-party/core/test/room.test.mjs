import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  RoomCore, SlidingWindowLimiter, decodeChunkFrame, encodeChunkFrame,
} from '../room.mjs';
import { Bitmap, buildManifest, sha256Hex } from '../transfer.mjs';

const T0 = 1_700_000_000_000;
async function makeRoom(config) {
  const fileSha = await sha256Hex('film-v1');
  const hostFile = { sha256: fileSha, sizeBytes: 16 * 1024 * 4, durationSec: 5400 };
  const { core, hostToken } = await RoomCore.create(
    { code: 'K7QX4MND', hostFile, now: T0, config });
  const fx = await core.handle('host-conn',
    { type: 'host_attach', hostToken, name: 'Host' }, T0);
  assert.equal(fx[0].msg.type, 'room_created');
  return { core, hostToken, hostFile, hostId: fx[0].msg.memberId };
}
async function joinGuest(core, conn = 'guest-conn', name = 'Guest', now = T0) {
  const fx = await core.handle(conn, { type: 'join_room', name }, now);
  assert.equal(fx[0].msg.type, 'joined', JSON.stringify(fx));
  return fx[0].msg;
}
const errCode = (fx) => fx.find((e) => e.msg?.type === 'error')?.msg.code;

test('host attach requires the real token; token never stored in snapshot', async () => {
  const { core, hostToken } = await makeRoom();
  const fx = await core.handle('evil', { type: 'host_attach', hostToken: 'nope' }, T0);
  assert.equal(errCode(fx), 'bad_host_token');
  assert.ok(!JSON.stringify(core.snapshot()).includes(hostToken));
});

test('join issues member token; rejoin restores slot/verdict; bad token rejected', async () => {
  const { core, hostFile } = await makeRoom();
  const joined = await joinGuest(core);
  await core.handle('guest-conn', { type: 'announce_file', file: hostFile }, T0);
  core.disconnect('guest-conn', T0 + 1000);
  let fx = await core.handle('g2', { type: 'rejoin', memberId: joined.memberId,
    memberToken: 'wrong' }, T0 + 2000);
  assert.equal(errCode(fx), 'bad_member_token');
  fx = await core.handle('g2', { type: 'rejoin', memberId: joined.memberId,
    memberToken: joined.memberToken }, T0 + 2000);
  assert.equal(fx[0].msg.type, 'joined');
  assert.equal(fx[0].msg.slot, joined.slot);
  assert.equal(fx[0].msg.roster.find((m) => m.id === joined.memberId).fileVerdict, 'exact');
});

test('locked and full rooms reject joins', async () => {
  const { core } = await makeRoom({ maxMembers: 2 });
  await joinGuest(core);
  let fx = await core.handle('g2', { type: 'join_room', name: 'Late' }, T0);
  assert.equal(errCode(fx), 'room_full');
  const { core: core2 } = await makeRoom();
  await core2.handle('host-conn', { type: 'lock_room', locked: true }, T0);
  fx = await core2.handle('g', { type: 'join_room', name: 'X' }, T0);
  assert.equal(errCode(fx), 'room_locked');
});

test('host-only sync, scheduled play, epoch, ready barrier + force', async () => {
  const { core } = await makeRoom();
  await joinGuest(core);
  let fx = await core.handle('guest-conn', { type: 'sync', action: 'play', positionSec: 0 }, T0);
  assert.equal(errCode(fx), 'host_only');
  fx = await core.handle('host-conn', { type: 'sync', action: 'play', positionSec: 10 }, T0);
  assert.equal(errCode(fx), 'not_ready'); // guest not ready yet
  assert.equal(fx[0].msg.unready, 1);
  fx = await core.handle('host-conn',
    { type: 'sync', action: 'play', positionSec: 10, force: true }, T0);
  const sync = fx[0].msg;
  assert.equal(sync.state.playing, true);
  assert.equal(sync.state.serverTimeMs, T0 + 1500);
  assert.equal(sync.state.epoch, 1);
  // pause computes position from extrapolation, clamps seek to duration
  fx = await core.handle('host-conn', { type: 'sync', action: 'pause' }, T0 + 11500);
  assert.equal(fx[0].msg.state.positionSec, 20);
  fx = await core.handle('host-conn',
    { type: 'sync', action: 'seek', positionSec: 999999 }, T0 + 12000);
  assert.equal(fx[0].msg.state.positionSec, 5400);
});

test('anyone-can-pause policy: guest pause allowed, play still host-only', async () => {
  const { core } = await makeRoom();
  await joinGuest(core);
  await core.handle('guest-conn', { type: 'ready', ready: true }, T0);
  await core.handle('host-conn', { type: 'sync', action: 'play', positionSec: 0 }, T0);
  let fx = await core.handle('guest-conn', { type: 'sync', action: 'pause' }, T0 + 2000);
  assert.equal(errCode(fx), 'host_only');
  await core.handle('host-conn', { type: 'set_policy', anyoneCanPause: true }, T0);
  fx = await core.handle('guest-conn', { type: 'sync', action: 'pause' }, T0 + 3000);
  assert.equal(fx[0].msg.type, 'sync');
  assert.equal(fx[0].msg.state.playing, false);
  fx = await core.handle('guest-conn', { type: 'sync', action: 'play', positionSec: 0 }, T0 + 4000);
  assert.equal(errCode(fx), 'host_only');
});

test('auto-pause on guest buffering when policy enabled', async () => {
  const { core } = await makeRoom();
  await joinGuest(core);
  await core.handle('guest-conn', { type: 'ready', ready: true }, T0);
  await core.handle('host-conn', { type: 'set_policy', autoPauseOnBuffer: true }, T0);
  await core.handle('host-conn', { type: 'sync', action: 'play', positionSec: 100 }, T0);
  const fx = await core.handle('guest-conn', { type: 'buffering', buffering: true }, T0 + 11500);
  assert.ok(fx.some((e) => e.msg?.type === 'auto_paused'));
  const sync = fx.find((e) => e.msg?.type === 'sync').msg;
  assert.equal(sync.state.playing, false);
  assert.equal(sync.state.positionSec, 110);
});

test('chat: rate limit, mute, slow mode; reactions allowlisted', async () => {
  const { core } = await makeRoom();
  const guest = await joinGuest(core);
  let fx = await core.handle('guest-conn', { type: 'chat', text: 'hi <b>x</b>' }, T0);
  assert.equal(fx[0].msg.text, 'hi <b>x</b>'); // verbatim; client renders as text
  for (let i = 0; i < 6; i++)
    fx = await core.handle('guest-conn', { type: 'chat', text: 'spam' + i }, T0);
  assert.equal(errCode(fx), 'rate_limited');
  await core.handle('host-conn', { type: 'mute', memberId: guest.memberId, muted: true }, T0);
  fx = await core.handle('guest-conn', { type: 'chat', text: 'hello?' }, T0 + 10000);
  assert.equal(errCode(fx), 'muted');
  fx = await core.handle('guest-conn', { type: 'reaction', emoji: '🔥' }, T0);
  assert.equal(fx[0].msg.type, 'reaction');
  fx = await core.handle('guest-conn', { type: 'reaction', emoji: '💩' }, T0);
  assert.equal(errCode(fx), 'bad_reaction');
  fx = await core.handle('guest-conn', { type: 'reaction', emoji: '❤️' }, T0);
  assert.equal(fx[0].msg.type, 'reaction');
});

test('signaling: addressed only, kind/size validated, offline peer rejected', async () => {
  const { core } = await makeRoom();
  const guest = await joinGuest(core);
  let fx = await core.handle('host-conn',
    { type: 'signal', to: guest.memberId, data: { kind: 'offer', sdp: 'v=0…' } }, T0);
  assert.equal(fx[0].connId, 'guest-conn');
  assert.equal(fx[0].msg.data.kind, 'offer');
  fx = await core.handle('host-conn',
    { type: 'signal', to: guest.memberId, data: { kind: 'bogus' } }, T0);
  assert.equal(errCode(fx), 'bad_signal');
  fx = await core.handle('host-conn', { type: 'signal', to: guest.memberId,
    data: { kind: 'ice', candidate: 'x'.repeat(70000) } }, T0);
  assert.equal(errCode(fx), 'bad_signal');
  fx = await core.handle('host-conn',
    { type: 'signal', to: 'nobody', data: { kind: 'ice' } }, T0);
  assert.equal(errCode(fx), 'peer_not_found');
  core.disconnect('guest-conn', T0);
  fx = await core.handle('host-conn',
    { type: 'signal', to: guest.memberId, data: { kind: 'ice' } }, T0);
  assert.equal(errCode(fx), 'peer_offline');
});

async function offerTransfer(core, guestId) {
  const data = new Uint8Array(16 * 1024 * 4).map((_, i) => i % 253);
  const { manifest } = await buildManifest(data, { chunkBytes: 16 * 1024 });
  // Rebind manifest to the room's host file identity for this test room.
  manifest.fileSha256 = core.hostFile.sha256;
  manifest.sizeBytes = core.hostFile.sizeBytes;
  const fx = await core.handle('host-conn',
    { type: 'transfer_offer', to: guestId, manifest }, T0);
  assert.ok(fx.some((e) => e.msg?.type === 'transfer_offer'), JSON.stringify(fx));
  return manifest;
}

test('transfer handshake: offer/accept bitmap/request/progress/complete', async () => {
  const { core } = await makeRoom();
  const guest = await joinGuest(core);
  // Guest cannot offer; host cannot offer a different file.
  let fx = await core.handle('guest-conn',
    { type: 'transfer_offer', to: guest.memberId, manifest: {} }, T0);
  assert.equal(errCode(fx), 'host_only');
  const manifest = await offerTransfer(core, guest.memberId);
  const bad = { ...manifest, fileSha256: await sha256Hex('different-film') };
  fx = await core.handle('host-conn',
    { type: 'transfer_offer', to: guest.memberId, manifest: bad }, T0);
  assert.equal(errCode(fx), 'manifest_file_mismatch');
  await offerTransfer(core, guest.memberId); // restore good offer

  fx = await core.handle('guest-conn', { type: 'transfer_accept', bitmapB64: 'AAAA' }, T0);
  assert.equal(errCode(fx), 'bad_bitmap');
  const bm = new Bitmap(manifest.chunkCount); bm.set(0); bm.set(1);
  fx = await core.handle('guest-conn',
    { type: 'transfer_accept', bitmapB64: bm.encode() }, T0);
  const accept = fx.find((e) => e.msg?.type === 'transfer_accept');
  assert.equal(accept.connId, 'host-conn');
  assert.equal(accept.msg.haveCount, 2);

  fx = await core.handle('guest-conn',
    { type: 'transfer_request', ranges: [{ start: 2, count: 2 }] }, T0);
  assert.equal(fx[0].msg.type, 'transfer_request');
  fx = await core.handle('guest-conn',
    { type: 'transfer_request', ranges: [{ start: 3, count: 99 }] }, T0);
  assert.equal(errCode(fx), 'bad_ranges');

  fx = await core.handle('guest-conn', { type: 'transfer_progress', haveCount: 3 }, T0);
  assert.equal(fx[0].msg.haveCount, 3);
  fx = await core.handle('guest-conn', { type: 'transfer_complete' }, T0);
  assert.equal(fx[0].msg.roster.find((m) => m.id === guest.memberId).transfer, 'complete');
});

test('binary chunk relay: accepted-guest only, quota enforced, frame roundtrip', async () => {
  const { core } = await makeRoom({ chunkRelayQuotaBytes: 40000 });
  const guest = await joinGuest(core);
  const manifest = await offerTransfer(core, guest.memberId);
  const payload = new Uint8Array(16 * 1024 + 28); // chunk + nonce/tag overhead
  const frame = encodeChunkFrame({ slot: guest.slot, index: 0, payload });

  // Not accepted yet -> no relay. Guest sending binary -> host_only.
  assert.equal(errCode(core.handleBinary('host-conn', frame, T0)), 'no_transfer');
  assert.equal(errCode(core.handleBinary('guest-conn', frame, T0)), 'host_only');

  const bm = new Bitmap(manifest.chunkCount);
  await core.handle('guest-conn', { type: 'transfer_accept', bitmapB64: bm.encode() }, T0);
  let fx = core.handleBinary('host-conn', frame, T0);
  assert.equal(fx[0].connId, 'guest-conn');
  const decoded = decodeChunkFrame(fx[0].binary);
  assert.equal(decoded.index, 0);
  assert.deepEqual(decoded.payload, payload);

  // Oversized payload and bad index rejected; quota trips on third chunk.
  const big = encodeChunkFrame({ slot: guest.slot, index: 1,
    payload: new Uint8Array(16 * 1024 + 100) });
  assert.equal(errCode(core.handleBinary('host-conn', big, T0)), 'bad_chunk');
  const badIdx = encodeChunkFrame({ slot: guest.slot, index: 99, payload });
  assert.equal(errCode(core.handleBinary('host-conn', badIdx, T0)), 'bad_index');
  fx = core.handleBinary('host-conn',
    encodeChunkFrame({ slot: guest.slot, index: 1, payload }), T0);
  assert.ok(fx[0].binary);
  fx = core.handleBinary('host-conn',
    encodeChunkFrame({ slot: guest.slot, index: 2, payload }), T0);
  assert.equal(errCode(fx), 'quota_exceeded');
  assert.equal(core.chunkRelayBytesUsed, payload.length * 2);
});

test('chunk frame codec carries Merkle proof', () => {
  const proof = [{ hash: 'a'.repeat(64), side: 'L' }, { hash: 'b'.repeat(64), side: 'R' }];
  const frame = encodeChunkFrame({ slot: 3, index: 42, proof,
    payload: new Uint8Array([1, 2, 3]) });
  const back = decodeChunkFrame(frame);
  assert.equal(back.slot, 3); assert.equal(back.index, 42);
  assert.deepEqual(back.proof, proof);
  assert.deepEqual(back.payload, new Uint8Array([1, 2, 3]));
  assert.throws(() => decodeChunkFrame(new Uint8Array([9, 9])), /bad_frame/);
});

test('kick removes member and closes its connection; guest cannot kick', async () => {
  const { core } = await makeRoom();
  const guest = await joinGuest(core);
  let fx = await core.handle('guest-conn',
    { type: 'kick', memberId: guest.memberId }, T0);
  assert.equal(errCode(fx), 'host_only');
  fx = await core.handle('host-conn', { type: 'kick', memberId: guest.memberId }, T0);
  assert.ok(fx.some((e) => e.kind === 'close' && e.connId === 'guest-conn'));
  assert.equal(core.members.size, 1);
});

test('host grace: reclaim within 60s, room closes after; expiry closes', async () => {
  const { core, hostToken } = await makeRoom();
  await joinGuest(core);
  core.disconnect('host-conn', T0 + 1000);
  assert.deepEqual(core.tick(T0 + 30000), []);
  const fx = await core.handle('host-conn2',
    { type: 'host_attach', hostToken, name: 'Host' }, T0 + 40000);
  assert.equal(fx[0].msg.type, 'room_created');
  core.disconnect('host-conn2', T0 + 50000);
  const closed = core.tick(T0 + 50000 + 60000);
  assert.equal(closed[0].msg.type, 'room_closed');
  assert.equal(closed[0].msg.reason, 'host_left');

  const { core: core2 } = await makeRoom({ roomTtlMs: 1000 });
  assert.equal(core2.tick(T0 + 1001)[0].msg.reason, 'expired');
});

test('snapshot/restore preserves members, epoch, quota, transfer (hibernation)', async () => {
  const { core } = await makeRoom();
  const guest = await joinGuest(core);
  const manifest = await offerTransfer(core, guest.memberId);
  const bm = new Bitmap(manifest.chunkCount);
  await core.handle('guest-conn', { type: 'transfer_accept', bitmapB64: bm.encode() }, T0);
  await core.handle('host-conn',
    { type: 'sync', action: 'play', positionSec: 5, force: true }, T0);
  core.handleBinary('host-conn', encodeChunkFrame(
    { slot: guest.slot, index: 0, payload: new Uint8Array(1000) }), T0);

  const restored = RoomCore.restore(JSON.parse(JSON.stringify(core.snapshot())));
  assert.equal(restored.state.epoch, 1);
  assert.equal(restored.chunkRelayBytesUsed, 1000);
  assert.equal(restored.members.size, 2);
  const fx = await restored.handle('guest-conn', { type: 'chat', text: 'still here' }, T0);
  assert.equal(fx[0].msg.type, 'chat');
  // Uninitialized restore rejects everything (guessed room code).
  const empty = RoomCore.restore(null);
  assert.equal(errCode(await empty.handle('x', { type: 'join_room', name: 'X' }, T0)),
    'room_not_found');
});

test('sliding window limiter (join attempts per IP)', () => {
  const lim = new SlidingWindowLimiter(3, 60000);
  assert.ok(lim.allow(T0) && lim.allow(T0 + 1) && lim.allow(T0 + 2));
  assert.equal(lim.allow(T0 + 3), false);
  assert.ok(lim.allow(T0 + 60001));
});

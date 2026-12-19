import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  Bitmap, ManifestBuilder, TransferReceiver, TransferSender, b64urlDecode,
  b64urlEncode, buildManifest, chunkLengthAt, merkleProof, merkleRoot,
  sha256Hex, validateManifest, verifyMerkleProof,
} from '../transfer.mjs';

// Deterministic pseudo-file (no RNG: reproducible failures).
function fakeFile(n, seed = 7) {
  const out = new Uint8Array(n);
  let x = seed;
  for (let i = 0; i < n; i++) { x = (x * 1103515245 + 12345) & 0x7fffffff; out[i] = x >> 8; }
  return out;
}
const CH = 16 * 1024;

test('base64url roundtrip incl. empty and large bitmap-sized input', () => {
  for (const n of [0, 1, 2, 3, 100, 5000]) {
    const bytes = fakeFile(n, n + 1);
    assert.deepEqual(b64urlDecode(b64urlEncode(bytes)), bytes);
  }
  assert.throws(() => b64urlDecode('not+valid/b64'), /bad_base64url/);
});

test('manifest build: counts, last-chunk length, root binds order', async () => {
  const data = fakeFile(CH * 3 + 123);
  const { manifest, chunkHashes } = await buildManifest(data, { chunkBytes: CH });
  assert.equal(manifest.chunkCount, 4);
  assert.equal(chunkLengthAt(manifest, 3), 123);
  assert.equal(chunkLengthAt(manifest, 4), -1);
  assert.equal(manifest.fileSha256, await sha256Hex(data));
  assert.equal(manifest.merkleRoot, await merkleRoot(chunkHashes));
  const swapped = [chunkHashes[1], chunkHashes[0], chunkHashes[2], chunkHashes[3]];
  assert.notEqual(await merkleRoot(swapped), manifest.merkleRoot);
  assert.equal(validateManifest(manifest), null);
});

test('manifest validation rejects tampering and host-file mismatch', async () => {
  const { manifest } = await buildManifest(fakeFile(CH * 2), { chunkBytes: CH });
  const hostFile = { sha256: manifest.fileSha256, sizeBytes: manifest.sizeBytes,
                     durationSec: 60, chunkRoot: manifest.merkleRoot };
  assert.equal(validateManifest(manifest, hostFile), null);
  assert.equal(validateManifest({ ...manifest, chunkCount: 3 }), 'bad_chunk_count');
  assert.equal(validateManifest({ ...manifest, chunkBytes: 1024 }), 'bad_chunk_bytes');
  assert.equal(validateManifest(manifest, { ...hostFile, sizeBytes: 1 }),
    'manifest_file_mismatch');
  assert.equal(validateManifest(manifest,
    { ...hostFile, chunkRoot: await sha256Hex('other') }), 'manifest_root_mismatch');
  assert.equal(validateManifest({ ...manifest, chunkHashes: ['zz'] }), 'bad_chunk_hashes');
});

test('streaming ManifestBuilder enforces chunk lengths and completeness', async () => {
  const data = fakeFile(CH + 10);
  const b = new ManifestBuilder({ sizeBytes: data.length, chunkBytes: CH });
  await assert.rejects(() => b.push(data.subarray(0, 100)), /bad_chunk_length/);
  await b.push(data.subarray(0, CH));
  const fileHash = await sha256Hex(data);
  await assert.rejects(() => b.finalize(fileHash), /incomplete_file/);
  await b.push(data.subarray(CH));
  const m = await b.finalize(fileHash);
  assert.equal(m.chunkCount, 2);
});

test('merkle proofs verify for every index, fail for wrong leaf/root/index', async () => {
  const data = fakeFile(CH * 7 + 5); // odd leaf count exercises duplication
  const { manifest, chunkHashes } = await buildManifest(data, { chunkBytes: CH });
  for (let i = 0; i < manifest.chunkCount; i++) {
    const proof = await merkleProof(chunkHashes, i);
    assert.ok(await verifyMerkleProof(chunkHashes[i], proof, manifest.merkleRoot), `index ${i}`);
    assert.ok(!await verifyMerkleProof(chunkHashes[(i + 1) % 8], proof, manifest.merkleRoot));
  }
  const proof0 = await merkleProof(chunkHashes, 0);
  assert.ok(!await verifyMerkleProof(chunkHashes[0], proof0, await sha256Hex('root')));
  assert.ok(!await verifyMerkleProof(chunkHashes[0], [{ hash: 'zz', side: 'L' }],
    manifest.merkleRoot));
  await assert.rejects(() => merkleProof(chunkHashes, 99), /bad_index/);
});

test('bitmap: set/has/count, encode-decode, corrupt length rejected', () => {
  const bm = new Bitmap(20);
  bm.set(0); bm.set(7); bm.set(19);
  assert.equal(bm.count(), 3);
  assert.ok(bm.has(7) && !bm.has(8) && !bm.has(20));
  assert.equal(bm.complete, false);
  const back = Bitmap.decode(bm.encode(), 20);
  assert.equal(back.count(), 3); assert.ok(back.has(19));
  assert.throws(() => Bitmap.decode(bm.encode(), 100), /bad_bitmap_length/);
  assert.throws(() => bm.set(20), /bad_index/);
});

test('missingRanges: resume plan, caps, and download-ahead from playhead', () => {
  const bm = new Bitmap(10);
  [0, 1, 4, 9].forEach((i) => bm.set(i));
  assert.deepEqual(bm.missingRanges(), [
    { start: 2, count: 2 }, { start: 5, count: 4 }]);
  assert.deepEqual(bm.missingRanges({ maxChunks: 3 }), [
    { start: 2, count: 2 }, { start: 5, count: 1 }]);
  assert.deepEqual(bm.missingRanges({ fromIndex: 5 }), [
    { start: 5, count: 4 }, { start: 2, count: 2 }]);
  assert.deepEqual(bm.missingRanges({ maxRanges: 1 }), [{ start: 2, count: 2 }]);
});

test('receiver: verify-then-write, duplicates idempotent, corruption rejected', async () => {
  const data = fakeFile(CH * 4);
  const { manifest, chunkHashes } = await buildManifest(data, { chunkBytes: CH });
  const rx = new TransferReceiver(manifest);
  const chunk = (i) => data.subarray(i * CH, (i + 1) * CH);
  const got = await rx.ingestPlaintext(2, chunk(2), await merkleProof(chunkHashes, 2));
  assert.equal(got.offset, 2 * CH); assert.equal(got.duplicate, false);
  const dup = await rx.ingestPlaintext(2, chunk(2), await merkleProof(chunkHashes, 2));
  assert.equal(dup.duplicate, true); assert.equal(rx.progress().have, 1);
  const corrupt = new Uint8Array(chunk(1)); corrupt[0] ^= 0xff;
  const proof1 = await merkleProof(chunkHashes, 1);
  await assert.rejects(() => rx.ingestPlaintext(1, corrupt, proof1),
    /chunk_verify_failed/);
  assert.equal(rx.bitmap.has(1), false); // bad chunk never marked held
  await assert.rejects(() => rx.ingestPlaintext(1, chunk(1).subarray(0, 10), proof1),
    /bad_chunk_length/);
  await assert.rejects(() => rx.ingestPlaintext(9, chunk(1)), /bad_index/);
});

test('receiver with embedded chunk hashes needs no proofs', async () => {
  const data = fakeFile(CH * 2);
  const { manifest } = await buildManifest(data, { chunkBytes: CH, includeHashes: true });
  const rx = new TransferReceiver(manifest);
  await rx.ingestPlaintext(0, data.subarray(0, CH));
  await rx.ingestPlaintext(1, data.subarray(CH));
  assert.ok(rx.complete);
});

test('end-to-end resume: interrupted transfer completes from bitmap, hash matches', async () => {
  const data = fakeFile(CH * 12 + 999);
  const { manifest, chunkHashes } = await buildManifest(data, { chunkBytes: CH });
  const readChunk = async (i) =>
    data.subarray(i * CH, Math.min((i + 1) * CH, data.length));
  const sender = new TransferSender(manifest, chunkHashes, readChunk);
  const disk = new Uint8Array(data.length);

  // Session 1: only first batch arrives (out of order), then "disconnect".
  let rx = new TransferReceiver(manifest);
  let batch = await sender.nextBatch(rx.bitmap, { maxChunks: 5 });
  for (const c of [...batch].reverse()) {
    const r = await rx.ingestPlaintext(c.index, c.plaintext, c.proof);
    disk.set(r.plaintext, r.offset);
  }
  const resumeB64 = rx.resumeBitmapB64();

  // Session 2: fresh receiver restored from bitmap; sender sends only missing.
  rx = new TransferReceiver(manifest, { bitmap: Bitmap.decode(resumeB64, manifest.chunkCount) });
  assert.equal(rx.progress().have, 5);
  let sent = 0;
  while (!rx.complete) {
    batch = await sender.nextBatch(rx.bitmap, { maxChunks: 4 });
    assert.ok(batch.length > 0);
    for (const c of batch) {
      sent++;
      const r = await rx.ingestPlaintext(c.index, c.plaintext, c.proof);
      disk.set(r.plaintext, r.offset);
    }
  }
  assert.equal(sent, manifest.chunkCount - 5); // nothing re-sent
  assert.equal(await sha256Hex(disk), manifest.fileSha256);
});

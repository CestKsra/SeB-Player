import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  CHUNK_OVERHEAD, decryptChunk, encryptChunk, generateInviteKey,
  importInviteKey, ingestEncryptedChunk,
} from '../crypto.mjs';
import { TransferReceiver, buildManifest, merkleProof } from '../transfer.mjs';

const CTX = { roomCode: 'K7QX4MND', merkleRoot: 'a'.repeat(64), index: 3 };
const plain = new TextEncoder().encode('chunk-bytes-'.repeat(100));

test('invite key: 32 random bytes, base64url, importable, unique', async () => {
  const k1 = generateInviteKey(), k2 = generateInviteKey();
  assert.match(k1, /^[A-Za-z0-9\-_]{43}$/);
  assert.notEqual(k1, k2);
  assert.ok(await importInviteKey(k1));
  await assert.rejects(() => importInviteKey('AAAA'), /bad_key_length/);
});

test('AES-GCM roundtrip; overhead is nonce+tag; nonces differ per chunk', async () => {
  const key = await importInviteKey(generateInviteKey());
  const a = await encryptChunk(key, plain, CTX);
  const b = await encryptChunk(key, plain, CTX);
  assert.equal(a.length, plain.length + CHUNK_OVERHEAD);
  assert.notDeepEqual(a, b); // random nonce: same plaintext, different ciphertext
  assert.deepEqual(await decryptChunk(key, a, CTX), plain);
  assert.deepEqual(await decryptChunk(key, b, CTX), plain);
});

test('tampered ciphertext, wrong key, truncated payload all rejected', async () => {
  const key = await importInviteKey(generateInviteKey());
  const other = await importInviteKey(generateInviteKey());
  const ct = await encryptChunk(key, plain, CTX);
  const tampered = new Uint8Array(ct); tampered[20] ^= 1;
  await assert.rejects(() => decryptChunk(key, tampered, CTX), /decrypt_failed/);
  await assert.rejects(() => decryptChunk(other, ct, CTX), /decrypt_failed/);
  await assert.rejects(() => decryptChunk(key, ct.subarray(0, 10), CTX), /decrypt_failed/);
});

test('AAD binds room + file root + index: replay into another slot fails', async () => {
  const key = await importInviteKey(generateInviteKey());
  const ct = await encryptChunk(key, plain, CTX);
  await assert.rejects(() => decryptChunk(key, ct, { ...CTX, index: 4 }), /decrypt_failed/);
  await assert.rejects(() => decryptChunk(key, ct, { ...CTX, roomCode: 'ZZZZZZZZ' }),
    /decrypt_failed/);
  await assert.rejects(() => decryptChunk(key, ct, { ...CTX, merkleRoot: 'b'.repeat(64) }),
    /decrypt_failed/);
});

test('relay path composition: decrypt + Merkle verify before write', async () => {
  const CH = 16 * 1024;
  const data = new Uint8Array(CH * 3).map((_, i) => i % 251);
  const { manifest, chunkHashes } = await buildManifest(data, { chunkBytes: CH });
  const key = await importInviteKey(generateInviteKey());
  const ctx = { roomCode: 'K7QX4MND', merkleRoot: manifest.merkleRoot };
  const rx = new TransferReceiver(manifest);
  for (let i = 0; i < 3; i++) {
    const payload = await encryptChunk(key, data.subarray(i * CH, (i + 1) * CH),
      { ...ctx, index: i });
    const r = await ingestEncryptedChunk(rx, key, i, payload, ctx,
      await merkleProof(chunkHashes, i));
    assert.equal(r.offset, i * CH);
  }
  assert.ok(rx.complete);
  // Even with the right key, a chunk from a different file fails Merkle verify.
  const foreign = await buildManifest(new Uint8Array(CH).fill(9), { chunkBytes: CH });
  const rx2 = new TransferReceiver(manifest);
  const payload = await encryptChunk(key, new Uint8Array(CH).fill(9), { ...ctx, index: 0 });
  const foreignProof = await merkleProof(foreign.chunkHashes, 0);
  await assert.rejects(() => ingestEncryptedChunk(rx2, key, 0, payload, ctx,
    foreignProof), /chunk_verify_failed/);
  assert.equal(rx2.bitmap.has(0), false);
});

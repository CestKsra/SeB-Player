// SeB Watch Party — end-to-end chunk encryption (reference implementation).
//
// AES-256-GCM, one random 96-bit nonce per chunk (prepended to ciphertext).
// AAD binds every chunk to room code + manifest Merkle root + chunk index,
// so a relay (or another guest) cannot replay a chunk into a different room,
// file, or position without detection. The 256-bit key travels ONLY in the
// invite-link URL fragment (#k=...), which browsers never send to a server,
// or out-of-band between friends. The relay sees ciphertext sizes/timing
// only. Note: encryption hides content from the relay; it does not by itself
// make sharing a file lawful — see DESIGN.md §9.
//
// Why random nonces, not nonce=index (earlier design sketch): a deterministic
// nonce is safe only if the key is never reused for different plaintext at
// the same index. Random nonces remove that footgun for 12 bytes/chunk.

import { b64urlEncode, b64urlDecode, isHex64 } from './transfer.mjs';

const subtle = globalThis.crypto.subtle;
const enc = new TextEncoder();
export const NONCE_BYTES = 12;
export const TAG_BYTES = 16;
export const CHUNK_OVERHEAD = NONCE_BYTES + TAG_BYTES;

export function generateInviteKey() {
  const raw = globalThis.crypto.getRandomValues(new Uint8Array(32));
  return b64urlEncode(raw); // 43 chars; put after #k= in the invite link
}

export async function importInviteKey(keyB64) {
  const raw = b64urlDecode(keyB64);
  if (raw.length !== 32) throw new Error('bad_key_length');
  return subtle.importKey('raw', raw, { name: 'AES-GCM' }, false, ['encrypt', 'decrypt']);
}

function aad({ roomCode, merkleRoot, index }) {
  if (typeof roomCode !== 'string' || !roomCode) throw new Error('bad_room_code');
  if (!isHex64(merkleRoot)) throw new Error('bad_merkle_root');
  if (!Number.isSafeInteger(index) || index < 0) throw new Error('bad_index');
  return enc.encode(`seb-wp-v1|${roomCode}|${merkleRoot}|${index}`);
}

// Returns nonce || ciphertext||tag as one Uint8Array (the relay payload).
export async function encryptChunk(key, plaintext, context) {
  const nonce = globalThis.crypto.getRandomValues(new Uint8Array(NONCE_BYTES));
  const ct = new Uint8Array(await subtle.encrypt(
    { name: 'AES-GCM', iv: nonce, additionalData: aad(context) }, key, plaintext));
  const out = new Uint8Array(NONCE_BYTES + ct.length);
  out.set(nonce, 0); out.set(ct, NONCE_BYTES);
  return out;
}

// Throws 'decrypt_failed' on wrong key, tampering, or context mismatch
// (wrong room / file / index) — callers treat it like a failed hash verify:
// discard, re-request, never write.
export async function decryptChunk(key, payload, context) {
  if (!payload || payload.length <= CHUNK_OVERHEAD) throw new Error('decrypt_failed');
  try {
    const pt = await subtle.decrypt(
      { name: 'AES-GCM', iv: payload.subarray(0, NONCE_BYTES),
        additionalData: aad(context) },
      key, payload.subarray(NONCE_BYTES));
    return new Uint8Array(pt);
  } catch {
    throw new Error('decrypt_failed');
  }
}

// Convenience composition used by the relay path: decrypt then hand the
// plaintext to TransferReceiver.ingestPlaintext for hash/Merkle verification.
// Both checks must pass before anything is written to disk.
export async function ingestEncryptedChunk(receiver, key, index, payload, context, proof) {
  const plaintext = await decryptChunk(key, payload, { ...context, index });
  return receiver.ingestPlaintext(index, plaintext, proof);
}

package com.ksra.sebplayer

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import org.json.JSONArray

/**
 * At-rest encryption for app-private stores.
 *
 * AES-256-GCM with a key that never leaves the Android Keystore
 * (alias "seb_store_key"). Stored form: "enc1:" + Base64(IV || ciphertext).
 *
 * Migration contract (no data loss):
 *  - reading a plaintext (pre-encryption) value returns it as-is and
 *    re-saves it encrypted;
 *  - if encryption fails for any reason, the plaintext is saved instead;
 *  - if decryption fails, the stored value is left untouched and the
 *    caller gets its default (never overwritten with empty data).
 *
 * Honest limit: the Keystore key is bound to this app install on this
 * device. This protects data at rest (e.g. extracted prefs files); it is
 * not a password and does not protect against someone using the unlocked
 * app itself.
 */
object SecureStore {
    private const val PREFIX = "enc1:"
    private const val ALIAS = "seb_store_key"
    private const val GCM_TAG_BITS = 128

    @Volatile private var cachedKey: SecretKey? = null
    // Decrypted-value cache: cards read stores during composition; without
    // this every card re-loaded the Keystore + AES-decrypted on main thread.
    private val plainCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    @Synchronized
    private fun key(): SecretKey? = cachedKey ?: try {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey ?: run {
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            gen.init(
                KeyGenParameterSpec.Builder(
                    ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            gen.generateKey()
        }.also { cachedKey = it }
    } catch (e: Exception) {
        null
    }

    /** Returns "enc1:..." or null if encryption is unavailable/failed. */
    fun encrypt(plain: String): String? = try {
        val k = key() ?: return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, k)
        val iv = cipher.iv ?: return null
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        PREFIX + Base64.encodeToString(iv + ct, Base64.NO_WRAP)
    } catch (e: Exception) {
        null
    }

    /** Decrypts an "enc1:..." value; null on any failure. */
    fun decrypt(stored: String): String? {
        if (!stored.startsWith(PREFIX)) return null
        return try {
            val k = key() ?: return null
            val raw = Base64.decode(stored.removePrefix(PREFIX), Base64.NO_WRAP)
            if (raw.size <= 12) return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE, k,
                GCMParameterSpec(GCM_TAG_BITS, raw.copyOfRange(0, 12))
            )
            String(cipher.doFinal(raw.copyOfRange(12, raw.size)), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    fun isEncrypted(stored: String?): Boolean = stored?.startsWith(PREFIX) == true

    /** Encrypt if possible, else return the plaintext (never lose data). */
    fun encode(plain: String): String = encrypt(plain) ?: plain

    /**
     * Read a string pref transparently: decrypt "enc1:" values, migrate
     * plaintext values to encrypted on the spot. Returns [default] when
     * absent or undecryptable (stored bytes are preserved either way).
     */
    fun getString(prefs: SharedPreferences, key: String, default: String? = null): String? {
        val raw = try {
            prefs.getString(key, null)
        } catch (e: ClassCastException) {
            null // legacy value stored under another type; caller handles it
        } ?: return default
        if (isEncrypted(raw)) {
            plainCache[raw]?.let { return it }
            val dec = decrypt(raw) ?: return default
            if (plainCache.size > 64) plainCache.clear()
            plainCache[raw] = dec
            return dec
        }
        // Plaintext from before encryption: migrate, but return it regardless.
        encrypt(raw)?.let { prefs.edit().putString(key, it).apply() }
        return raw
    }

    fun putString(editor: SharedPreferences.Editor, key: String, plain: String) {
        editor.putString(key, encode(plain))
    }

    /**
     * Read a set stored either as a legacy StringSet or as an encrypted
     * JSON-array string. Migrates the legacy form on read.
     */
    fun getStringSet(prefs: SharedPreferences, key: String): Set<String> {
        val raw = try {
            prefs.getString(key, null)
        } catch (e: ClassCastException) {
            null
        }
        if (raw != null) {
            val plain = if (isEncrypted(raw)) {
                plainCache[raw] ?: (decrypt(raw) ?: return emptySet()).also {
                    if (plainCache.size > 64) plainCache.clear(); plainCache[raw] = it
                }
            } else raw
            val parsed = runCatching {
                val arr = JSONArray(plain)
                (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotEmpty() }.toSet()
            }.getOrNull()
            if (parsed != null) {
                if (!isEncrypted(raw)) putStringSet(prefs, key, parsed) // migrate
                return parsed
            }
            // Not JSON: fall through to legacy StringSet read below.
        }
        val legacy = try {
            prefs.getStringSet(key, emptySet()) ?: emptySet()
        } catch (e: ClassCastException) {
            emptySet()
        }
        if (legacy.isNotEmpty()) putStringSet(prefs, key, legacy) // migrate
        return legacy
    }

    fun putStringSet(prefs: SharedPreferences, key: String, values: Set<String>) {
        prefs.edit().putString(key, encode(JSONArray(values.toList()).toString())).apply()
    }

    fun putStringSet(editor: SharedPreferences.Editor, key: String, values: Set<String>) {
        editor.putString(key, encode(JSONArray(values.toList()).toString()))
    }

    /** SHA-256 hex, for turning sensitive pref keys (URIs) into opaque names. */
    fun sha256Hex(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    // ---- app-lock PIN (salted hash only; the PIN itself is never stored) --

    fun newSalt(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    /** PBKDF2-HmacSHA256, stored as "pbkdf2:<iterations>:<b64 hash>".
     *  Legacy stretched-SHA hashes still verify (and are upgraded by
     *  Settings.checkAppLockPin on first successful match). */
    fun pinHash(pin: String, saltB64: String): String {
        val salt = runCatching { Base64.decode(saltB64, Base64.NO_WRAP) }
            .getOrDefault(ByteArray(0))
        val iterations = 210_000
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, 256)
        try {
            val hash = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
            return "pbkdf2:$iterations:" +
                Base64.encodeToString(hash, Base64.NO_WRAP)
        } finally {
            spec.clearPassword()
        }
    }

    private fun legacyPinHash(pin: String, saltB64: String): String {
        val salt = runCatching { Base64.decode(saltB64, Base64.NO_WRAP) }
            .getOrDefault(ByteArray(0))
        var digest = MessageDigest.getInstance("SHA-256")
            .digest(salt + pin.toByteArray(Charsets.UTF_8))
        repeat(10_000) {
            digest = MessageDigest.getInstance("SHA-256").digest(digest + salt)
        }
        return Base64.encodeToString(digest, Base64.NO_WRAP)
    }

    fun pinMatches(pin: String, saltB64: String, expectedHashB64: String): Boolean {
        if (saltB64.isEmpty() || expectedHashB64.isEmpty()) return false
        val actual = if (expectedHashB64.startsWith("pbkdf2:"))
            pinHash(pin, saltB64) else legacyPinHash(pin, saltB64)
        return MessageDigest.isEqual(
            actual.toByteArray(Charsets.UTF_8),
            expectedHashB64.toByteArray(Charsets.UTF_8)
        )
    }

    /**
     * Screenshots are blocked inside the Vault only (VaultScreen sets
     * FLAG_SECURE itself while visible); everywhere else they are
     * allowed. There is deliberately no setting for this anymore.
     */
    fun applyFlagSecure(activity: android.app.Activity) {
        activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    }

}

/**
 * Path-traversal guards (v2.6.0 audit): every name that comes from a
 * server, a link, an archive, an SMB share or an imported backup is
 * reduced to ONE plain file name inside an app-owned directory, and
 * deletes of imported paths only happen inside app storage.
 */
object SafePaths {
    /** One safe path segment: no separators, no "." / "..", bounded. */
    fun fileName(raw: String?, fallback: String = "file", maxLen: Int = 90): String {
        var name = (raw ?: "").replace('\\', '/').substringAfterLast('/')
            .replace(Regex("[^A-Za-z0-9._ \u0600-\u06FF-]"), "_")
            .trim().trim('.').trim()
        if (name.isBlank() || name == "." || name == "..") name = fallback
        if (name.length > maxLen) {
            val ext = name.substringAfterLast('.', "")
                .takeIf { it.length in 1..8 && name.contains('.') }
            name = if (ext != null)
                name.substringBeforeLast('.').take(maxLen - ext.length - 1) + "." + ext
            else name.take(maxLen)
            name = name.trim().trim('.').ifBlank { fallback }
        }
        return name
    }

    /** Safe relative sub-directory (each segment sanitized, depth capped). */
    fun subDir(raw: String?, fallback: String = "downloads"): String {
        val parts = (raw ?: "").replace('\\', '/').split('/')
            .map { fileName(it, "", 60) }.filter { it.isNotBlank() }.take(4)
        return if (parts.isEmpty()) fallback else parts.joinToString("/")
    }

    /** File [rawName] directly inside [dir]; result is verified inside. */
    fun child(dir: java.io.File, rawName: String?, fallback: String = "file"): java.io.File {
        val f = java.io.File(dir, fileName(rawName, fallback))
        val parent = dir.canonicalPath
        return if (f.canonicalPath.startsWith(parent + java.io.File.separator)) f
        else java.io.File(dir, fallback)
    }

    fun isInside(file: java.io.File, dir: java.io.File): Boolean = runCatching {
        file.canonicalPath.startsWith(dir.canonicalPath + java.io.File.separator)
    }.getOrDefault(false)

    /** Delete only when [path] resolves inside one of [dirs] (imported
     *  settings must never delete arbitrary files). */
    fun deleteIfInside(path: String, vararg dirs: java.io.File): Boolean {
        if (path.isBlank()) return false
        val f = java.io.File(path)
        if (!dirs.any { isInside(f, it) }) return false
        return runCatching { f.delete() }.getOrDefault(false)
    }

    /** Bounded stream read: at most [maxBytes], null when over. */
    fun readCapped(input: java.io.InputStream, maxBytes: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(32 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf); if (n < 0) break
            total += n; if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}

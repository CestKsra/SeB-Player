package com.ksra.sebplayer

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.app.RecoverableSecurityException
import androidx.activity.result.IntentSenderRequest
import android.provider.OpenableColumns
import android.util.Base64
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.graphics.Bitmap
import android.os.Build
import android.util.Size
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.Canvas
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Backspace
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import org.json.JSONArray
import org.json.JSONObject

/**
 * Vault for SeB Player — fully on-device, no network, no new dependencies.
 * HONEST LABEL: files moved in since v2.5.3 are PLAINTEXT in hidden
 * app-private storage (not encrypted); only legacy entries are
 * encrypted blobs. The PIN gates the UI/index, not moved-file bytes.
 *
 * Crypto design
 * -------------
 * - Vault PIN is 4-8 digits (v2.7.0; profile / app-lock PINs stay
 *   exactly 4). An existing 4-digit Vault PIN keeps working, and a
 *   PIN longer than 8 set by an older build still unwraps via the
 *   legacy pad, then offers a reset into the 4-8 range.
 *   -> PBKDF2WithHmacSHA256, 600k iterations, 16-byte random salt
 *   -> 256-bit key-encryption key (KEK).
 * - A random 256-bit master key is wrapped (AES-256-GCM) with the KEK and stored in
 *   header.json. Changing the PIN only re-wraps the master key; files are untouched.
 * - Each file gets its own random 256-bit file key, wrapped with the master key.
 *   Deleting an entry destroys its wrapped key record (crypto-erase) and the blob.
 * - File data: AES-256-GCM in 1 MiB plaintext chunks. Nonce per chunk is
 *   8-byte random per-file base || 32-bit big-endian chunk counter (unique per chunk,
 *   never reused under the same file key). AAD binds each chunk to "<fileId>:<index>".
 *   Stored chunk framing: [4-byte BE ciphertext length][ciphertext + 16-byte GCM tag].
 *   Plaintext size + chunk count live in the encrypted index and are verified on decrypt,
 *   so truncation/reordering is detected.
 * - The index (names, sizes, dates, mimes, wrapped file keys) is itself AES-256-GCM
 *   encrypted with the master key, so file names are not visible at rest.
 * - Everything lives in internal storage only: filesDir/vault/main (and vault/decoy).
 *   Decrypted playback copies go to cacheDir/vault_play and are wiped on lock/unlock.
 *
 * Decoy PIN: a second, fully independent vault (own salt/master key/files) under
 * filesDir/vault/decoy. Unlock tries the main vault first, then the decoy; the UI is
 * identical either way. Note: the mere existence of the decoy directory/header is
 * visible to someone with filesystem access — it hides contents, not existence.
 *
 * Brute-force friction: failed unlocks are counted on disk; after 3 failures a
 * growing lockout (2s, 4s, 8s ... capped at 30s) is enforced before the next try.
 * The real defence is PBKDF2 cost + a non-trivial PIN; see [Vault.RECOVERY_WARNING].
 */

// ---------------------------------------------------------------------------
// Public types
// ---------------------------------------------------------------------------

/** One file stored in the vault. Moved entries are hidden, not encrypted;
 *  legacy entries are encrypted blobs. */
data class VaultEntry(
    val id: String,
    val name: String,
    val mime: String,
    val size: Long,
    val addedAt: Long,
    /** Original MediaStore relative path (e.g. Movies/) for one-tap restore. */
    val originalRelPath: String = "",
    /** True: the file ITSELF was moved into hidden storage (no copy,
     *  no encryption). False: legacy encrypted blob (pre-v2.5.3). */
    val moved: Boolean = false,
    val originalPath: String = "",
    val originalUri: String = "",
    /** SHA-256 (hex) of the file bytes, recorded at vault-in.
     *  Empty for legacy/recovered entries recorded before hashing. */
    val sha256: String = "",
    /** Folder inside the Vault (flat name, "" = unfiled). */
    val folder: String = "",
)

/** Progress of a Vault file operation (streaming, bounded chunks).
 *  [totalBytes] <= 0 means unknown size (indeterminate). */
data class VaultProgress(
    val label: String,
    val doneBytes: Long,
    val totalBytes: Long,
) {
    val fraction: Float? get() =
        if (totalBytes > 0) (doneBytes.toFloat() / totalBytes)
            .coerceIn(0f, 1f) else null
    val percent: Int? get() = fraction?.let { (it * 100).toInt() }
}

/** User cancelled: nothing was lost — the file stays where it was. */
class VaultCancelledException :
    VaultException("Cancelled — file kept where it was")

/** Result of [VaultSession.healthCheck]. */
data class VaultHealthReport(
    val fileCount: Int,
    val spaceUsedBytes: Long,
    val missingNames: List<String>,
    val orphanFiles: Int,
    val orphanBlobs: Int,
    val integrityFailures: List<String>,
    val unverifiedCount: Int,
) {
    val isHealthy: Boolean get() = missingNames.isEmpty() &&
        orphanFiles == 0 && orphanBlobs == 0 &&
        integrityFailures.isEmpty()
    fun describe(): String {
        val lines = mutableListOf(
            "$fileCount file(s) • ${formatVaultBytes(spaceUsedBytes)} used")
        if (isHealthy) lines += "All files present and verified."
        if (missingNames.isNotEmpty()) lines +=
            "Missing file data: ${missingNames.joinToString(", ")}"
        if (integrityFailures.isNotEmpty()) lines +=
            "Integrity check failed: ${integrityFailures.joinToString(", ")}"
        if (orphanFiles > 0) lines +=
            "$orphanFiles unrecorded file(s) in Vault storage " +
            "(recovery adopts them on next unlock)"
        if (orphanBlobs > 0) lines +=
            "$orphanBlobs old encrypted file(s) with no record " +
            "(cannot be opened, left untouched)"
        if (unverifiedCount > 0) lines +=
            "$unverifiedCount file(s) have no recorded fingerprint " +
            "to verify against (size checked only)"
        return lines.joinToString("\n")
    }
}

/** Search + folder filter for the Vault list (pure, unit-tested). */
internal fun filterVaultEntries(
    entries: List<VaultEntry>, query: String, folder: String?,
): List<VaultEntry> {
    val q = query.trim().lowercase(Locale.US)
    return entries.filter { e ->
        (folder == null || e.folder == folder) &&
            (q.isEmpty() || e.name.lowercase(Locale.US).contains(q) ||
                e.folder.lowercase(Locale.US).contains(q))
    }
}

/** How tapping a Vault entry opens it. Only video/audio go to
 *  the player; anything else needs a host file-opener callback,
 *  otherwise the UI must say so honestly instead of feeding a
 *  PDF/photo to the video player. */
internal enum class VaultOpenRoute { Play, External, Unsupported }

internal fun vaultOpenRoute(
    mime: String, name: String, hasExternalOpener: Boolean,
): VaultOpenRoute {
    val m = mime.lowercase(Locale.US)
    val ext = name.substringAfterLast('.', "")
        .lowercase(Locale.US)
    val playable = m.startsWith("video/") || m.startsWith("audio/") ||
        ext in setOf("mp4", "mkv", "webm", "mov", "avi", "m4v",
            "mp3", "m4a", "aac", "ogg", "opus", "flac", "wav")
    return when {
        playable -> VaultOpenRoute.Play
        hasExternalOpener -> VaultOpenRoute.External
        else -> VaultOpenRoute.Unsupported
    }
}

/** Stored auto-lock choice, normalised: 0 = immediately,
 *  -1 = on leave, positive = idle timeout (background lock
 *  still applies on top). Anything else migrates to on-leave,
 *  which is also the default for a fresh Vault. A stored
 *  positive idle choice is kept, not silently rewritten. */
internal fun normalizeVaultAutoLockMs(v: Long): Long =
    if (v == 0L || v == -1L || v in Vault.AUTO_LOCK_OPTIONS_MS) v
    else Vault.DEFAULT_AUTO_LOCK_MS

/** Flat Vault folder name: trimmed, no path separators, capped. */
internal fun sanitizeVaultFolder(raw: String): String =
    raw.trim().replace('/', ' ').replace('\\', ' ')
        .replace(Regex("\\s+"), " ").take(40).trim()

/** Intruder log (wrong-PIN times only, never photos): one epoch-ms
 *  per line, newest last, capped. Pure encode/decode for tests. */
internal object VaultIntruderLog {
    const val MAX_ENTRIES = 50
    fun parse(text: String): List<Long> =
        text.lineSequence().mapNotNull { it.trim().toLongOrNull() }
            .filter { it > 0 }.toList().takeLast(MAX_ENTRIES)
    fun append(existing: List<Long>, atMs: Long): List<Long> =
        (existing + atMs).takeLast(MAX_ENTRIES)
    fun encode(entries: List<Long>): String =
        entries.takeLast(MAX_ENTRIES).joinToString("\n")
}

open class VaultException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** PIN did not unlock either vault. */
class VaultWrongPinException : VaultException("Wrong PIN")

/** Too many failed attempts; retry after [remainingMs]. */
class VaultLockedOutException(val remainingMs: Long) :
    VaultException("Too many attempts. Try again in ${(remainingMs + 999) / 1000}s")

/**
 * A restore that did NOT happen: the file is still safe in the Vault.
 * [canFallback] true means the UI may offer the explicit alternative
 * "restore to Download/SeB instead" — never done silently.
 */
class VaultRestoreException(message: String, val canFallback: Boolean) :
    VaultException(message)

/** What the recovery scan found on Vault open (see VaultSession.list). */
data class VaultRecoveryReport(
    val recoveredNames: List<String> = emptyList(),
    val missingNames: List<String> = emptyList(),
    val undecryptableBlobs: Int = 0,
) {
    val isEmpty: Boolean
        get() = recoveredNames.isEmpty() && missingNames.isEmpty() &&
            undecryptableBlobs == 0
    fun describe(): String {
        val parts = mutableListOf<String>()
        if (recoveredNames.isNotEmpty()) parts +=
            "Recovered ${recoveredNames.size} file(s) into the Vault: " +
                recoveredNames.joinToString(", ")
        if (missingNames.isNotEmpty()) parts +=
            "${missingNames.size} Vault item(s) are missing their file " +
                "(${missingNames.joinToString(", ")}) — kept listed so " +
                "nothing vanishes silently"
        if (undecryptableBlobs > 0) parts +=
            "$undecryptableBlobs old encrypted file(s) have no record " +
                "and cannot be opened — left untouched"
        return parts.joinToString(". ")
    }
}

/**
 * Pure file-transaction core for Vault move-in / restore / recovery.
 * No Android dependencies, so it is unit-tested directly with temp
 * dirs (VaultRestoreTxnTest). The one rule everywhere: the only copy
 * is never deleted until its replacement exists AND verifies
 * (size, plus SHA-256 when one was recorded).
 */
internal object VaultFileTxn {
    /** Bounded streaming buffer: large files on low-RAM devices
     *  must never allocate MiB-scale buffers per operation. */
    const val BUFFER_BYTES = 128 * 1024
    private const val PROGRESS_STEP_BYTES = 256L * 1024

    fun sha256(
        file: File,
        onProgress: ((VaultProgress) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null,
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val total = file.length()
        var done = 0L
        var lastReport = 0L
        file.inputStream().buffered(BUFFER_BYTES).use { ins ->
            val buf = ByteArray(BUFFER_BYTES)
            while (true) {
                if (isCancelled?.invoke() == true)
                    throw VaultCancelledException()
                val n = ins.read(buf); if (n < 0) break
                digest.update(buf, 0, n); done += n
                if (onProgress != null &&
                    (done - lastReport >= PROGRESS_STEP_BYTES ||
                        done == total)) {
                    lastReport = done
                    onProgress(VaultProgress("Checking", done, total))
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Stream [ins] to [out] in bounded chunks with throttled
     *  progress and cooperative cancellation between chunks.
     *  Throws [VaultCancelledException]; caller owns cleanup. */
    fun copyStreaming(
        ins: InputStream,
        out: OutputStream,
        totalBytes: Long,
        label: String,
        onProgress: ((VaultProgress) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null,
    ): Long {
        val buf = ByteArray(BUFFER_BYTES)
        var done = 0L
        var lastReport = -PROGRESS_STEP_BYTES
        while (true) {
            if (isCancelled?.invoke() == true)
                throw VaultCancelledException()
            val n = ins.read(buf); if (n < 0) break
            out.write(buf, 0, n); done += n
            if (onProgress != null &&
                (done - lastReport >= PROGRESS_STEP_BYTES ||
                    done == totalBytes)) {
                lastReport = done
                onProgress(VaultProgress(label, done, totalBytes))
            }
        }
        onProgress?.invoke(VaultProgress(label, done, totalBytes))
        return done
    }

    /** Secure-delete overwrite: stream zeros over the whole file
     *  (bounded chunks, progress), fsync, truncate to 0 so a crash
     *  can never leave an adoptable orphan. Best-effort on flash
     *  storage — said honestly in the UI. Not cancellable once the
     *  user confirmed: a half-overwritten file must not survive. */
    fun secureOverwrite(
        file: File,
        onProgress: ((VaultProgress) -> Unit)? = null,
    ) {
        if (!file.isFile) return
        val total = file.length()
        if (total > 0) {
            val zeros = ByteArray(BUFFER_BYTES)
            var done = 0L
            var lastReport = -PROGRESS_STEP_BYTES
            java.io.RandomAccessFile(file, "rw").use { raf ->
                raf.seek(0)
                while (done < total) {
                    val n = minOf(BUFFER_BYTES.toLong(), total - done)
                        .toInt()
                    raf.write(zeros, 0, n); done += n
                    if (onProgress != null &&
                        (done - lastReport >= PROGRESS_STEP_BYTES ||
                            done == total)) {
                        lastReport = done
                        onProgress(VaultProgress(
                            "Erasing", done, total))
                    }
                }
                raf.fd.sync()
                raf.setLength(0)
                raf.fd.sync()
            }
        }
    }

    /** True when [file] exists with exactly [expectedSize]
     *  (zero-byte files included; negative = size unknown) and,
     *  when [expectedSha256] is known, exactly that hash. */
    fun matchesExpected(
        file: File, expectedSize: Long, expectedSha256: String,
        onProgress: ((VaultProgress) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null,
    ): Boolean {
        if (!file.isFile) return false
        if (expectedSize >= 0 && file.length() != expectedSize) return false
        if (expectedSha256.isNotBlank() &&
            sha256(file, onProgress, isCancelled) != expectedSha256)
            return false
        return true
    }

    /**
     * Transactionally place bytes at the EXACT [dest] path/name:
     * write `.seb-restore-<tempTag>.tmp` in the destination folder,
     * fsync, verify size+hash, rename to [dest], re-verify. Never
     * overwrites an existing [dest]. On ANY failure the temp is
     * removed and [dest] is left absent (or untouched if it already
     * existed); the caller's source copy is never touched here, so a
     * failed restore/move keeps the file where it was.
     */
    fun placeVerified(
        dest: File,
        expectedSize: Long,
        expectedSha256: String,
        tempTag: String,
        onProgress: ((VaultProgress) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null,
        writeTo: (OutputStream) -> Unit,
    ): File {
        if (dest.exists()) throw VaultRestoreException(
            "A file already exists at ${dest.absolutePath} — " +
                "nothing was overwritten and your file is still in the Vault",
            canFallback = true)
        val parent = dest.parentFile ?: throw VaultRestoreException(
            "That place has no folder — file kept in the Vault",
            canFallback = true)
        parent.mkdirs()
        if (!parent.isDirectory) throw VaultRestoreException(
            "Folder ${parent.absolutePath} is not available — " +
                "file kept in the Vault", canFallback = true)
        val tmp = File(parent, ".seb-restore-$tempTag.tmp")
        // A leftover temp from a crashed attempt is only ever a
        // partial duplicate: the Vault copy is deleted last, after a
        // verified destination, so the temp is never the only copy.
        tmp.delete()
        try {
            // Hash WHILE writing: re-reading the whole temp file to
            // hash it doubled the IO of every large restore (a
            // freeze culprit). The digest covers exactly the bytes
            // that landed in the temp file.
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            val fos = FileOutputStream(tmp)
            java.io.BufferedOutputStream(fos, BUFFER_BYTES).use { raw ->
                val out = object : OutputStream() {
                    override fun write(b: Int) {
                        raw.write(b); digest.update(b.toByte())
                        written++
                    }
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        if (isCancelled?.invoke() == true)
                            throw VaultCancelledException()
                        raw.write(b, off, len)
                        digest.update(b, off, len); written += len
                    }
                    override fun flush() = raw.flush()
                }
                writeTo(out)
                out.flush()
                fos.fd.sync()
            }
            if (isCancelled?.invoke() == true)
                throw VaultCancelledException()
            // Zero-byte files are real files: they verify by
            // exact size (0) + hash, like any other size.
            if (written != tmp.length() ||
                (expectedSize >= 0 && tmp.length() != expectedSize))
                throw VaultRestoreException(
                    "Copy did not verify (${tmp.length()} of " +
                        "$expectedSize bytes) — file kept in the Vault",
                    canFallback = false)
            if (expectedSha256.isNotBlank() &&
                digest.digest().joinToString("") { "%02x".format(it) } !=
                    expectedSha256)
                throw VaultRestoreException(
                    "Copy failed its integrity check — " +
                        "file kept in the Vault", canFallback = false)
            if (!tmp.renameTo(dest)) throw VaultRestoreException(
                "Could not place the file at ${dest.absolutePath} — " +
                    "file kept in the Vault", canFallback = true)
            if (!matchesExpected(dest, expectedSize, "")) {
                // We created dest (it did not exist above); removing
                // our own unverified copy cannot lose the original.
                dest.delete()
                throw VaultRestoreException(
                    "Placed file did not verify — file kept in the Vault",
                    canFallback = false)
            }
            return dest
        } catch (e: VaultCancelledException) {
            tmp.delete(); throw e
        } catch (e: VaultRestoreException) {
            tmp.delete(); throw e
        } catch (e: Exception) {
            tmp.delete()
            throw VaultRestoreException(
                "Could not write to ${parent.absolutePath} " +
                    "(${e.message ?: e.javaClass.simpleName}). Android " +
                    "may be blocking that folder — file kept in the Vault",
                canFallback = true)
        }
    }

    /** Restore collision name: `clip.mp4` -> `clip (1).mp4`,
     *  then `clip (2).mp4`... Never overwrites; the caller
     *  reports the actual restored path. */
    fun collisionFreeDest(
        dest: File, exists: (File) -> Boolean = { it.exists() },
    ): File {
        if (!exists(dest)) return dest
        val parent = dest.parentFile
        val name = dest.name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 1
        while (true) {
            val candidate = File(parent, "$base ($n)$ext")
            if (!exists(candidate)) return candidate
            n++
        }
    }

    data class Orphans(
        /** Moved files in Vault storage with no index record. */
        val orphanFiles: List<String>,
        /** Index records whose moved file / blob is gone. */
        val missingRecords: List<String>,
        /** Encrypted blobs with no record (key lost — unopenable). */
        val orphanBlobs: List<String>,
        /** Half-moved `.seb-restore-*.tmp` leftovers. */
        val halfMovedTemps: List<String>,
    )

    fun isRestoreTemp(name: String): Boolean =
        name.startsWith(".seb-restore-") && name.endsWith(".tmp")

    fun restoreTempId(name: String): String? =
        if (isRestoreTemp(name))
            name.removePrefix(".seb-restore-").removeSuffix(".tmp")
                .ifBlank { null }
        else null

    fun detectOrphans(
        recordIds: Set<String>,
        movedFileNames: List<String>,
        blobFileNames: List<String>,
        tempNames: List<String>,
    ): Orphans {
        val moved = movedFileNames.toSet()
        val blobs = blobFileNames.map { it.removeSuffix(".enc") }.toSet()
        return Orphans(
            orphanFiles = moved.filter { it !in recordIds }.sorted(),
            missingRecords = recordIds
                .filter { it !in moved && it !in blobs }.sorted(),
            orphanBlobs = blobs.filter { it !in recordIds }.sorted(),
            halfMovedTemps = tempNames.filter { isRestoreTemp(it) }.sorted(),
        )
    }

    /**
     * Real path behind a SAF document uri on primary storage, e.g.
     * content://com.android.externalstorage.documents/document/
     * primary%3AMovies%2Fclip.mp4 -> /storage/emulated/0/Movies/clip.mp4.
     * Null for other providers/volumes (never guess a place).
     */
    fun safPrimaryPath(uriString: String): String? {
        val decoded = runCatching {
            java.net.URLDecoder.decode(uriString, "UTF-8")
        }.getOrNull() ?: return null
        val doc = decoded.substringAfter("/document/", "")
            .substringBefore('?')
        if (!doc.startsWith("primary:")) return null
        val rel = doc.removePrefix("primary:").trim('/')
        if (rel.isBlank() || rel.split('/').any { it == ".." }) return null
        return "/storage/emulated/0/$rel"
    }

    /**
     * Exact restore destination from what was recorded at vault-in,
     * or null when the original place is genuinely unknown (the UI
     * then offers Download/SeB as an explicit choice — a guessed
     * folder is how a restored file "disappears").
     */
    fun resolveRestoreDest(
        originalPath: String,
        originalUri: String,
        originalRelPath: String,
        name: String,
        externalRootPath: String,
    ): String? {
        if (originalPath.isNotBlank()) return originalPath
        safPrimaryPath(originalUri)?.let { return it }
        if (originalRelPath.isNotBlank() && name.isNotBlank())
            return File(
                File(externalRootPath, originalRelPath.trim('/')),
                name).absolutePath
        return null
    }

    /** Extension+mime from magic bytes, for recovered files whose
     *  original name was lost. Without an extension Android's media
     *  scanner will not index the file and library search misses it. */
    fun sniffType(head: ByteArray): Pair<String, String> {
        fun starts(vararg bytes: Int): Boolean =
            head.size >= bytes.size &&
                bytes.indices.all { (head[it].toInt() and 0xFF) == bytes[it] }
        fun ascii(from: Int, text: String): Boolean =
            head.size >= from + text.length && text.indices.all {
                head[from + it].toInt().toChar() == text[it] }
        return when {
            ascii(4, "ftyp") -> "mp4" to "video/mp4"
            starts(0x1A, 0x45, 0xDF, 0xA3) -> "mkv" to "video/x-matroska"
            starts(0xFF, 0xD8, 0xFF) -> "jpg" to "image/jpeg"
            starts(0x89, 0x50, 0x4E, 0x47) -> "png" to "image/png"
            ascii(0, "%PDF") -> "pdf" to "application/pdf"
            ascii(0, "ID3") || starts(0xFF, 0xFB) -> "mp3" to "audio/mpeg"
            ascii(0, "OggS") -> "ogg" to "audio/ogg"
            ascii(0, "fLaC") -> "flac" to "audio/flac"
            else -> "" to "application/octet-stream"
        }
    }
}

// ---------------------------------------------------------------------------
// Vault entry points (setup / unlock / decoy / verify)
// ---------------------------------------------------------------------------

object Vault {
    /** Default: lock when the app leaves the foreground.
     *  0 = immediately (on pause), -1 = on leave (on stop).
     *  Positive choices are ADDITIONAL idle timeouts — leaving
     *  the app locks the Vault for every choice. */
    const val DEFAULT_AUTO_LOCK_MS = -1L
    /** Idle auto-lock choices offered in the Vault (ms). */
    val AUTO_LOCK_OPTIONS_MS = listOf(
        30_000L, 60_000L, 2 * 60_000L, 5 * 60_000L, 15 * 60_000L)
    /** Every choice the sheet offers / prefs may hold. */
    val AUTO_LOCK_CHOICES_MS = listOf(0L, -1L) + AUTO_LOCK_OPTIONS_MS

    const val RECOVERY_WARNING: String =
        "There is no recovery. If you forget this PIN, you cannot open the Vault " +
            "again — not even SeB Player can unlock it. Use a PIN you will " +
            "remember, and keep a copy of anything important somewhere else too."

    internal const val PBKDF2_ITERATIONS = 600_000
    internal const val CHUNK_SIZE = 4 * 1024 * 1024 // legacy blob chunk; decrypt streams chunk-by-chunk
    private const val GCM_TAG_BYTES = 16

    internal val random = SecureRandom()

    internal fun mainDir(ctx: Context) = File(ctx.filesDir, "vault/main")
    internal fun decoyDir(ctx: Context) = File(ctx.filesDir, "vault/decoy")
    internal fun playbackCacheDir(ctx: Context) = File(ctx.cacheDir, "vault_play")
    private fun attemptsFile(ctx: Context) = File(ctx.filesDir, "vault/.attempts")
    private fun intruderFile(ctx: Context) = File(ctx.filesDir, "vault/.intruder")
    private fun prefsFile(ctx: Context) = File(ctx.filesDir, "vault/prefs.json")

    /** Saved auto-lock timeout (small prefs file; read once when
     *  the Vault screen opens, written on Dispatchers.IO). */
    fun autoLockMs(ctx: Context): Long = runCatching {
        normalizeVaultAutoLockMs(
            JSONObject(prefsFile(ctx).readText())
                .optLong("autoLockMs", DEFAULT_AUTO_LOCK_MS))
    }.getOrDefault(DEFAULT_AUTO_LOCK_MS)

    suspend fun setAutoLockMs(ctx: Context, ms: Long) =
        withContext(Dispatchers.IO) {
            require(ms in AUTO_LOCK_CHOICES_MS) {
                "Unknown auto-lock time" }
            val f = prefsFile(ctx); f.parentFile?.mkdirs()
            atomicWrite(f, JSONObject().put("autoLockMs", ms)
                .toString().toByteArray(Charsets.UTF_8))
        }

    /** Wrong-PIN attempt times (newest last). Times only — no
     *  photos, no PINs. Shown only inside the main Vault. */
    suspend fun intruderAttempts(ctx: Context): List<Long> =
        withContext(Dispatchers.IO) {
            runCatching {
                VaultIntruderLog.parse(intruderFile(ctx).readText())
            }.getOrDefault(emptyList())
        }

    suspend fun clearIntruderLog(ctx: Context) =
        withContext(Dispatchers.IO) {
            runCatching { intruderFile(ctx).delete() }; Unit
        }

    /** The Vault PIN must be its own: never a profile PIN and
     *  never the app-lock PIN, so one leaked PIN opens one thing. */
    internal fun requireDistinctFromProfilePins(pin: String) {
        val clash = runCatching {
            Settings.checkAppLockPin(pin) ||
                Profile.profiles.any {
                    it.hasPin && Profile.checkPin(it, pin) }
        }.getOrDefault(false)
        if (clash) throw VaultException(
            "Use a different PIN for the Vault than your " +
                "profile / app-lock PIN")
    }

    fun isSetup(ctx: Context): Boolean = File(mainDir(ctx), "header.json").exists()
    fun hasDecoy(ctx: Context): Boolean = File(decoyDir(ctx), "header.json").exists()

    /** Vault PIN length range (v2.7.0). The profile / user PIN
     *  stays exactly 4 digits (Settings.isFourDigitPin) — this
     *  Vault-only rule deliberately does not delegate to it. */
    const val PIN_MIN_LENGTH = 4
    const val PIN_MAX_LENGTH = 8

    /** 4-8 digits. Only gates NEW pins (setup/change/decoy);
     *  unlock unwraps with whatever PIN was set, so an existing
     *  4-digit PIN and a legacy longer-than-8 PIN both still open
     *  the Vault (the latter via the legacy pad). */
    fun isValidPin(pin: String): Boolean =
        pin.length in PIN_MIN_LENGTH..PIN_MAX_LENGTH &&
            pin.all { it in '0'..'9' }

    /** Confirm/Unlock button state: enabled from 4 digits up. */
    fun canSubmitPin(pin: String): Boolean = isValidPin(pin)

    /** The pad auto-submits when the 8th digit lands. */
    fun shouldAutoSubmitPin(pin: String): Boolean =
        pin.length == PIN_MAX_LENGTH && isValidPin(pin)

    /** All-same-digit or simple ascending/descending runs. Allowed, but the UI warns. */
    fun isWeakPin(pin: String): Boolean {
        if (pin.isEmpty()) return true
        if (pin.all { it == pin[0] }) return true
        val asc = pin.zipWithNext().all { (a, b) -> b - a == 1 }
        val desc = pin.zipWithNext().all { (a, b) -> a - b == 1 }
        return asc || desc
    }

    /** Create the main vault and return an unlocked session. Fails if already set up. */
    suspend fun setup(ctx: Context, pin: String): VaultSession = withContext(Dispatchers.IO) {
        require(isValidPin(pin)) { "PIN must be $PIN_MIN_LENGTH to $PIN_MAX_LENGTH digits" }
        requireDistinctFromProfilePins(pin)
        check(!isSetup(ctx)) { "Vault is already set up" }
        createVault(ctx, mainDir(ctx), pin, isDecoy = false)
    }

    /**
     * Create the decoy vault. The decoy PIN must differ from the main PIN
     * (checked by confirming it does not unlock the main vault).
     */
    suspend fun setupDecoy(ctx: Context, pin: String): VaultSession = withContext(Dispatchers.IO) {
        require(isValidPin(pin)) { "PIN must be $PIN_MIN_LENGTH to $PIN_MAX_LENGTH digits" }
        requireDistinctFromProfilePins(pin)
        check(isSetup(ctx)) { "Set up the main vault first" }
        check(!hasDecoy(ctx)) { "A decoy PIN is already set" }
        val clash = tryUnwrap(mainDir(ctx), pin)
        if (clash != null) {
            clash.fill(0)
            throw VaultException("Decoy PIN must be different from your main PIN")
        }
        createVault(ctx, decoyDir(ctx), pin, isDecoy = true)
    }

    /**
     * Unlock with [pin]. Tries the main vault, then the decoy vault.
     * Throws [VaultWrongPinException] or [VaultLockedOutException].
     */
    suspend fun unlock(ctx: Context, pin: String): VaultSession = withContext(Dispatchers.IO) {
        check(isSetup(ctx)) { "Vault is not set up" }
        enforceLockout(ctx)
        clearPlaybackCacheBlocking(ctx) // wipe plaintext from a previous session (IO thread)
        val mainKey = tryUnwrap(mainDir(ctx), pin)
        if (mainKey != null) {
            resetAttempts(ctx)
            return@withContext VaultSession(ctx.applicationContext, mainDir(ctx), mainKey, isDecoy = false)
        }
        if (hasDecoy(ctx)) {
            val decoyKey = tryUnwrap(decoyDir(ctx), pin)
            if (decoyKey != null) {
                resetAttempts(ctx)
                return@withContext VaultSession(ctx.applicationContext, decoyDir(ctx), decoyKey, isDecoy = true)
            }
        }
        recordFailure(ctx)
        throw VaultWrongPinException()
    }

    /**
     * True if [pin] unlocks either vault. Does not count toward lockout and does
     * not keep the master key — intended for in-app confirmations only.
     */
    suspend fun verifyPin(ctx: Context, pin: String): Boolean = withContext(Dispatchers.IO) {
        if (!isSetup(ctx)) return@withContext false
        val main = tryUnwrap(mainDir(ctx), pin)
        if (main != null) { main.fill(0); return@withContext true }
        if (hasDecoy(ctx)) {
            val decoy = tryUnwrap(decoyDir(ctx), pin)
            if (decoy != null) { decoy.fill(0); return@withContext true }
        }
        false
    }

    /**
     * Open the main vault with an already-unwrapped master key (biometric
     * path). Validates the key against the encrypted index; a wrong key
     * throws instead of opening a broken session.
     */
    fun unlockWithMasterKey(ctx: Context, masterKey: ByteArray): VaultSession {
        check(isSetup(ctx)) { "Vault is not set up" }
        // Blocking, like the PIN path: the async wipe's
        // generation guard could skip it and leave a previous
        // session's decrypted copy alive into this session.
        clearPlaybackCacheBlocking(ctx)
        val session = VaultSession(ctx.applicationContext, mainDir(ctx), masterKey, isDecoy = false)
        try {
            session.validateBlocking()
        } catch (e: Exception) {
            session.lock()
            throw VaultException("Biometric unlock failed — use your PIN")
        }
        resetAttempts(ctx)
        return session
    }

    @Volatile internal var cacheGeneration = 0L
    private val cacheWipeExecutor =
        java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "vault-cache-wipe").apply { isDaemon = true } }

    /** Delete decrypted playback copies. Safe to call from ANY
     *  thread incl. main: the delete runs on a background thread
     *  (locking must never hang the UI). A generation guard stops
     *  a queued wipe deleting a cache file a new session just made;
     *  the next unlock wipes blocking before opening anyway. */
    fun clearPlaybackCache(ctx: Context) {
        val app = ctx.applicationContext
        val gen = cacheGeneration
        runCatching {
            cacheWipeExecutor.execute {
                if (gen == cacheGeneration)
                    clearPlaybackCacheBlocking(app)
            }
        }
    }

    /** Blocking wipe — Dispatchers.IO callers only. */
    internal fun clearPlaybackCacheBlocking(ctx: Context) {
        playbackCacheDir(ctx).listFiles()
            ?.forEach { runCatching { it.delete() } }
    }

    // -- internals ----------------------------------------------------------

    private fun createVault(ctx: Context, dir: File, pin: String, isDecoy: Boolean): VaultSession {
        dir.mkdirs()
        val masterKey = ByteArray(32).also { random.nextBytes(it) }
        writeHeader(dir, pin, masterKey)
        val session = VaultSession(ctx.applicationContext, dir, masterKey, isDecoy)
        session.persistIndexBlocking(emptyList())
        return session
    }

    internal fun writeHeader(dir: File, pin: String, masterKey: ByteArray) {
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val kek = deriveKek(pin, salt, PBKDF2_ITERATIONS)
        try {
            val (iv, wrapped) = aesGcmEncrypt(kek, masterKey, aad = MASTER_AAD)
            val header = JSONObject().apply {
                put("version", 1)
                put("kdf", "PBKDF2WithHmacSHA256")
                put("iterations", PBKDF2_ITERATIONS)
                put("salt", b64(salt))
                put("wrapIv", b64(iv))
                put("wrappedMaster", b64(wrapped))
                put("createdAt", System.currentTimeMillis())
            }
            atomicWrite(File(dir, "header.json"), header.toString().toByteArray(Charsets.UTF_8))
        } finally {
            kek.fill(0)
        }
    }

    /** True if [pin] unlocks the vault in [dir] (key zeroized here). */
    internal fun pinUnlocks(dir: File, pin: String): Boolean {
        val k = tryUnwrap(dir, pin) ?: return false
        k.fill(0); return true
    }

    /** Returns the master key if [pin] unwraps this vault, else null. Caller must zeroize. */
    internal fun tryUnwrap(dir: File, pin: String): ByteArray? {
        val headerFile = File(dir, "header.json")
        if (!headerFile.exists()) return null
        return try {
            val header = JSONObject(headerFile.readText())
            val salt = unb64(header.getString("salt"))
            val iterations = header.getInt("iterations")
            // v2.7.1 (audit): tampered header must not hang unlock
            // (huge iterations) or weaken the KDF.
            require(salt.size in 16..64) { "bad salt" }
            require(iterations in 100_000..2_000_000) { "bad iterations" }
            val kek = deriveKek(pin, salt, iterations)
            try {
                aesGcmDecrypt(
                    kek,
                    unb64(header.getString("wrapIv")),
                    unb64(header.getString("wrappedMaster")),
                    aad = MASTER_AAD,
                )
            } finally {
                kek.fill(0)
            }
        } catch (e: Exception) {
            null // wrong PIN (GCM tag mismatch) or corrupt header — indistinguishable on purpose
        }
    }

    private fun deriveKek(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, 256)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    // Failed-attempt lockout, persisted so restarting the app doesn't reset it.
    private fun enforceLockout(ctx: Context) {
        val f = attemptsFile(ctx)
        if (!f.exists()) return
        val o = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return
        val remaining = o.optLong("lockedUntil", 0L) - System.currentTimeMillis()
        if (remaining > 0) throw VaultLockedOutException(remaining)
    }

    private fun recordFailure(ctx: Context) {
        // Intruder log: time of the wrong attempt only.
        runCatching {
            val f = intruderFile(ctx); f.parentFile?.mkdirs()
            val prev = if (f.exists())
                VaultIntruderLog.parse(f.readText()) else emptyList()
            atomicWrite(f, VaultIntruderLog.encode(
                VaultIntruderLog.append(prev, System.currentTimeMillis()))
                .toByteArray(Charsets.UTF_8))
        }
        val f = attemptsFile(ctx)
        val fails = (runCatching { JSONObject(f.readText()).optInt("fails", 0) }.getOrDefault(0)) + 1
        val delayMs = if (fails < 3) 0L else minOf(30_000L, 1000L shl minOf(fails - 2, 5))
        f.parentFile?.mkdirs()
        runCatching {
            f.writeText(
                JSONObject()
                    .put("fails", fails)
                    .put("lockedUntil", System.currentTimeMillis() + delayMs)
                    .toString()
            )
        }
    }

    private fun resetAttempts(ctx: Context) {
        // Lockout counter resets on success; the intruder log is
        // history and stays until the user clears it in the Vault.
        runCatching { attemptsFile(ctx).delete() }
    }

    // -- shared crypto helpers (also used by VaultSession) -------------------

    private val MASTER_AAD = "seb-vault-master-v1".toByteArray(Charsets.UTF_8)
    internal val INDEX_AAD = "seb-vault-index-v1".toByteArray(Charsets.UTF_8)

    internal fun b64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
    internal fun unb64(text: String): ByteArray = Base64.decode(text, Base64.NO_WRAP)

    /** Returns (iv, ciphertext+tag). Random 12-byte IV — only for one-shot wraps/index. */
    internal fun aesGcmEncrypt(key: ByteArray, plaintext: ByteArray, aad: ByteArray): Pair<ByteArray, ByteArray> {
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad)
        return iv to cipher.doFinal(plaintext)
    }

    internal fun aesGcmDecrypt(key: ByteArray, iv: ByteArray, ciphertext: ByteArray, aad: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext)
    }

    internal fun chunkNonce(baseNonce: ByteArray, index: Int): ByteArray {
        val nonce = ByteArray(12)
        System.arraycopy(baseNonce, 0, nonce, 0, 8)
        nonce[8] = (index ushr 24).toByte()
        nonce[9] = (index ushr 16).toByte()
        nonce[10] = (index ushr 8).toByte()
        nonce[11] = index.toByte()
        return nonce
    }

    internal fun atomicWrite(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        // v2.7.1 (audit): unique temp (concurrent writers clobbered
        // the fixed name) and never truncate the destination in
        // place on rename failure — that tears header/index.
        val tmp = File(file.parentFile,
            file.name + "." + System.nanoTime() + ".tmp")
        try {
            FileOutputStream(tmp).use { it.write(bytes); it.fd.sync() }
            if (!tmp.renameTo(file)) {
                // Same-directory rename failing is rare; retry once
                // after removing a stale destination is NOT safe for
                // header/index, so surface the failure instead.
                throw java.io.IOException(
                    "atomic rename failed for ${file.name}")
            }
        } finally { tmp.delete() }
    }

    internal const val TAG_BYTES = GCM_TAG_BYTES
}

// ---------------------------------------------------------------------------
// Unlocked session
// ---------------------------------------------------------------------------

/**
 * An unlocked vault. Holds the master key in memory; call [lock] to zeroize it.
 * All file operations run on Dispatchers.IO. Not thread-safe for concurrent
 * mutations — the UI serializes calls; internal state is guarded by a lock anyway.
 */
class VaultSession internal constructor(
    private val appCtx: Context,
    private val dir: File,
    @Volatile private var masterKey: ByteArray?,
    /** True when this session was opened with the decoy PIN. UI must not reveal this. */
    val isDecoy: Boolean,
) {
    private val mutex = Any()
    /** Parsed-index cache: add/remove/list used to decrypt+parse the
     *  whole index on every call. Persist still happens per mutation. */
    @Volatile private var indexCache: MutableList<StoredEntry>? = null

    @Volatile var lastActiveAt: Long = System.currentTimeMillis()
        private set

    /** Result of the latest recovery scan (runs on every list()). */
    @Volatile var lastRecoveryReport: VaultRecoveryReport =
        VaultRecoveryReport()
        private set
    /** Recovery scan runs ONCE per unlock, not on every refresh:
     *  re-scanning external folders + hashing orphans on every
     *  list() was a freeze culprit with large files. */
    @Volatile private var recoveryDone = false

    val isLocked: Boolean get() = masterKey == null

    /** Mark user activity; resets the auto-lock clock. */
    fun touch() { lastActiveAt = System.currentTimeMillis() }

    /** True when idle longer than [timeoutMs] (auto-lock helper for the UI/host). */
    fun isExpired(timeoutMs: Long = Vault.DEFAULT_AUTO_LOCK_MS): Boolean =
        timeoutMs > 0 &&
            System.currentTimeMillis() - lastActiveAt >= timeoutMs

    /** Zeroize the master key and wipe decrypted playback copies. */
    fun lock() = lockInternal(wipeCache = true)

    internal fun lockInternal(wipeCache: Boolean) {
        // Deliberately not synchronized on mutex: locking from the UI must
        // never block behind a long encrypt/decrypt. Operations work on
        // their own COPY of the key (see requireKey), so zeroizing the
        // session key here cannot corrupt an in-flight operation; new
        // operations fail as locked.
        val k = masterKey
        masterKey = null
        indexCache = null
        k?.fill(0)
        if (wipeCache) Vault.clearPlaybackCache(appCtx)
    }

    /** A COPY of the master key; caller must zeroize it. Copying is
     *  what makes lock() safe against in-flight operations. */
    private fun requireKey(): ByteArray =
        masterKey?.copyOf() ?: throw VaultException("Vault is locked")

    /** Copy of the master key for biometric wrapping (caller zeroizes). */
    internal fun masterKeyCopy(): ByteArray = requireKey()

    /** Throws if the master key cannot decrypt the index. */
    internal fun validateBlocking() { loadIndexBlocking() }

    /** True if [pin] is THIS vault's PIN (change-PIN current
     *  check; the other vault's PIN does not pass here). */
    suspend fun verifyOwnPin(pin: String): Boolean =
        withContext(Dispatchers.IO) {
            val key = Vault.tryUnwrap(dir, pin)
            if (key != null) { key.fill(0); true } else false
        }

    /** Moved file on disk for a first-frame thumbnail, or null
     *  for legacy encrypted entries (no readable frame). */
    internal fun thumbSource(entry: VaultEntry): File? =
        if (entry.moved) movedFile(entry.id)
            .takeIf { it.isFile } else null

    /** Storage reachable check for the health sheet. */
    internal fun storageReachable(): Boolean =
        dir.isDirectory && File(dir, "header.json").isFile

    // -- index ---------------------------------------------------------------

    internal data class StoredEntry(
        val entry: VaultEntry,
        val chunkCount: Int,
        val baseNonce: ByteArray,
        val wrappedKeyIv: ByteArray,
        val wrappedKey: ByteArray,
    )

    private fun loadIndexBlocking(): MutableList<StoredEntry> {
        indexCache?.let { return ArrayList(it) }
        val key = requireKey()
        try {
            val indexFile = File(dir, "index.enc")
            if (!indexFile.exists()) {
                indexCache = mutableListOf()
                return mutableListOf()
            }
            val raw = indexFile.readBytes()
            require(raw.size > 12) { "Vault index is corrupt" }
            val iv = raw.copyOfRange(0, 12)
            val plain = Vault.aesGcmDecrypt(key, iv,
                raw.copyOfRange(12, raw.size), Vault.INDEX_AAD)
            val arr = JSONObject(String(plain, Charsets.UTF_8))
                .optJSONArray("entries") ?: JSONArray()
            val out = mutableListOf<StoredEntry>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out += StoredEntry(
                    entry = VaultEntry(
                        id = o.getString("id"),
                        name = o.getString("name"),
                        mime = o.optString("mime", "application/octet-stream"),
                        size = o.getLong("size"),
                        addedAt = o.getLong("addedAt"),
                        originalRelPath = o.optString("originalRelPath", ""),
                        moved = o.optBoolean("moved", false),
                        originalPath = o.optString("originalPath", ""),
                        originalUri = o.optString("originalUri", ""),
                        sha256 = o.optString("sha256", ""),
                        folder = o.optString("folder", ""),
                    ),
                    chunkCount = o.getInt("chunkCount"),
                    baseNonce = Vault.unb64(o.getString("baseNonce")),
                    wrappedKeyIv = Vault.unb64(o.getString("wrappedKeyIv")),
                    wrappedKey = Vault.unb64(o.getString("wrappedKey")),
                )
            }
            indexCache = ArrayList(out)
            return out
        } finally {
            key.fill(0)
        }
    }

    internal fun persistIndexBlocking(entries: List<StoredEntry>) {
        val key = requireKey()
        try {
            val arr = JSONArray()
            entries.forEach { s ->
                arr.put(JSONObject().apply {
                    put("id", s.entry.id)
                    put("name", s.entry.name)
                    put("mime", s.entry.mime)
                    put("size", s.entry.size)
                    put("addedAt", s.entry.addedAt)
                    put("originalRelPath", s.entry.originalRelPath)
                    put("moved", s.entry.moved)
                    put("originalPath", s.entry.originalPath)
                    put("originalUri", s.entry.originalUri)
                    put("sha256", s.entry.sha256)
                    put("folder", s.entry.folder)
                    put("chunkCount", s.chunkCount)
                    put("baseNonce", Vault.b64(s.baseNonce))
                    put("wrappedKeyIv", Vault.b64(s.wrappedKeyIv))
                    put("wrappedKey", Vault.b64(s.wrappedKey))
                })
            }
            val json = JSONObject().put("version", 1).put("entries", arr).toString()
            val (iv, cipher) = Vault.aesGcmEncrypt(
                key, json.toByteArray(Charsets.UTF_8), Vault.INDEX_AAD)
            Vault.atomicWrite(File(dir, "index.enc"), iv + cipher)
            indexCache = ArrayList(entries)
        } finally {
            key.fill(0)
        }
    }

    private fun blobFile(id: String) = File(dir, "$id.enc")
    private fun movedFile(id: String) =
        File(File(dir, "files").apply { mkdirs() }, id)

    /** Restore temps are tagged per-vault so the decoy session can
     *  never adopt/delete a main-vault half-moved file (or reverse). */
    private fun tempTag(id: String) = (if (isDecoy) "d-" else "m-") + id

    // -- operations ------------------------------------------------------------

    suspend fun list(): List<VaultEntry> = withContext(Dispatchers.IO) {
        synchronized(mutex) {
            touch()
            if (!recoveryDone) {
                recoveryDone = true
                recoverOrphansBlocking()
            }
            loadIndexBlocking().map { it.entry }.sortedByDescending { it.addedAt }
        }
    }

    /**
     * Recovery scan, run on every Vault open (list): orphaned moved
     * files, records without their file, half-moved restore temps
     * and trash leftovers (never vault_play playback copies)
     * are surfaced in
     * [lastRecoveryReport] and orphans are re-indexed as recovered
     * entries instead of staying invisible/lost. Recovered entries
     * get a sniffed extension+mime (an extension-less name is never
     * indexed by Android's media scanner, so library search would
     * miss the restored file) and NO guessed original place:
     * restore then asks first (Download/SeB only by explicit choice).
     * Nothing here deletes a user file: temps belonging to an entry
     * still in the Vault are partial duplicates of the kept Vault
     * copy; every other leftover is adopted, not removed.
     */
    private fun recoverOrphansBlocking() {
        runCatching {
            val entries = loadIndexBlocking()
            val known = entries.map { it.entry.id }.toHashSet()
            val recovered = mutableListOf<String>()
            var changed = false

            fun sniff(file: File): Pair<String, String> = runCatching {
                val head = ByteArray(16)
                val n = file.inputStream().use { it.read(head) }
                VaultFileTxn.sniffType(
                    if (n > 0) head.copyOf(n) else ByteArray(0))
            }.getOrDefault("" to "application/octet-stream")

            fun adoptInPlace(file: File, id: String) {
                val (ext, mime) = sniff(file)
                val display = "Recovered " +
                    when {
                        mime.startsWith("video/") -> "video "
                        mime.startsWith("audio/") -> "audio "
                        mime.startsWith("image/") -> "image "
                        else -> "file "
                    } + id.take(8) + if (ext.isNotBlank()) ".$ext" else ""
                // No whole-file hash here: hashing a multi-GB
                // orphan on Vault open froze the device. Size is
                // recorded; Health check can verify on demand.
                entries += StoredEntry(
                    VaultEntry(id, display, mime, file.length(),
                        file.lastModified(), moved = true),
                    0, ByteArray(0), ByteArray(0), ByteArray(0))
                known += id; changed = true; recovered += display
            }

            fun adopt(file: File, displayName: String) {
                val id = UUID.randomUUID().toString()
                val dest = movedFile(id)
                val srcSize = file.length()
                val srcHash = ""
                if (!file.renameTo(dest)) {
                    // Copy-verify-then-delete (size + fsync; no
                    // whole-file hash on the open path).
                    runCatching {
                        VaultFileTxn.placeVerified(
                            dest, srcSize, srcHash, tempTag(id)) { out ->
                            file.inputStream().buffered(
                                VaultFileTxn.BUFFER_BYTES).use { ins ->
                                VaultFileTxn.copyStreaming(
                                    ins, out, srcSize, "Recovering") } }
                    }.onFailure { return }
                    if (!VaultFileTxn.matchesExpected(
                            dest, srcSize, srcHash)) return
                    file.delete()
                }
                if (!VaultFileTxn.matchesExpected(dest, srcSize, srcHash))
                    return
                var name = displayName.ifBlank { "Recovered file" }
                var ext = name.substringAfterLast('.', "").lowercase()
                var mime = android.webkit.MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(ext)
                if (mime == null) {
                    val (sniffedExt, sniffedMime) = sniff(dest)
                    mime = sniffedMime
                    if (sniffedExt.isNotBlank() &&
                        !name.endsWith(".$sniffedExt", ignoreCase = true))
                        name = "$name.$sniffedExt"
                    ext = sniffedExt
                }
                entries += StoredEntry(
                    VaultEntry(id, name,
                        mime ?: "application/octet-stream", dest.length(),
                        System.currentTimeMillis(), moved = true,
                        sha256 = srcHash),
                    0, ByteArray(0), ByteArray(0), ByteArray(0))
                known += id; changed = true; recovered += name
            }

            val filesDir = File(dir, "files")
            val movedNames = filesDir.listFiles()
                ?.filter { it.isFile }?.map { it.name } ?: emptyList()
            val blobNames = dir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".enc") &&
                    it.name != "index.enc" }
                ?.map { it.name } ?: emptyList()
            // Half-moved temps can sit in any original folder; scan
            // the folders we know about plus the usual media roots.
            val tempDirs = linkedSetOf<File>()
            entries.forEach { e ->
                e.entry.originalPath.takeIf { it.isNotBlank() }
                    ?.let { File(it).parentFile }?.let { tempDirs += it }
            }
            if (!isDecoy) {
                val root = android.os.Environment
                    .getExternalStorageDirectory()
                listOf("Movies", "Download", "DCIM", "Pictures",
                    "Music").forEach { tempDirs += File(root, it) }
            }
            val ownTempPrefix = ".seb-restore-" +
                (if (isDecoy) "d-" else "m-")
            val tempFiles = tempDirs.flatMap { d ->
                d.listFiles()?.filter { f ->
                    if (!f.isFile ||
                        !VaultFileTxn.isRestoreTemp(f.name)) false
                    else if (f.name.startsWith(ownTempPrefix)) true
                    else !isDecoy && !f.name.startsWith(".seb-restore-d-")
                } ?: emptyList()
            }
            val orphans = VaultFileTxn.detectOrphans(
                known, movedNames, blobNames,
                tempFiles.map { it.name })

            // Orphan moved files already in this vault's files dir
            // (keep the file name as the entry id; file stays put).
            orphans.orphanFiles.forEach { name ->
                // Zero-byte orphans are real files too.
                adoptInPlace(File(filesDir, name), name)
            }
            // Half-moved restore temps: if the entry is still in the
            // Vault the temp is a partial duplicate — remove only
            // that temp. If no record exists it may be the only
            // copy left, so adopt it instead of deleting.
            tempFiles.forEach { f ->
                val id = VaultFileTxn.restoreTempId(f.name)
                    ?.removePrefix("m-")?.removePrefix("d-")
                when {
                    id != null && id in known -> f.delete()
                    else -> adopt(f, "Recovered file")
                }
            }
            if (!isDecoy) {
                // Trash leftovers only. vault_play is NEVER
                // adopted: it holds decrypted playback copies,
                // and adopting one duplicated the entry (or
                // resurrected a deleted legacy file). Unlock
                // wipes it blocking before the session opens.
                listOf(File(appCtx.filesDir, "trash"),
                    File(appCtx.cacheDir, "trash")).forEach { d ->
                    d.listFiles()?.filter { it.isFile }
                        ?.forEach { f ->
                            adopt(f, f.name.substringAfter('_', f.name))
                        }
                }
            }
            if (changed) persistIndexBlocking(entries)
            val missingNames = entries
                .filter { it.entry.id in orphans.missingRecords }
                .map { it.entry.name }
            lastRecoveryReport = VaultRecoveryReport(
                recoveredNames = recovered,
                missingNames = missingNames,
                undecryptableBlobs = orphans.orphanBlobs.size)
        }.onFailure { CrashLog.record(appCtx, "vault-recovery", it) }
    }

    /**
     * Move the file ITSELF into hidden app-private storage: rename
     * when the real path is reachable (same volume, instant), else
     * stream-move. No encrypted copy, no duplicate kept. Caller then
     * removes the MediaStore row (Android may ask Allow once); on
     * denial [rollbackAdd] puts the file back — never two copies.
     * Legacy encrypted entries still open/restore via decrypt paths.
     */
    suspend fun add(
        uri: Uri,
        folder: String = "",
        onProgress: ((VaultProgress) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null,
    ): VaultEntry = withContext(Dispatchers.IO) {
        synchronized(mutex) {
            touch()
            requireKey().fill(0)
            val resolver = appCtx.contentResolver
            var name = "file"
            var sourceSize = -1L
            resolver.query(uri, arrayOf(
                OpenableColumns.DISPLAY_NAME,
                OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    var idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) c.getString(idx)?.takeIf { it.isNotBlank() }?.let { name = it }
                    idx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !c.isNull(idx)) sourceSize = c.getLong(idx)
                }
            }
            val mime = resolver.getType(uri) ?: "application/octet-stream"
            // Record the EXACT original place for restore. Only real
            // values are stored — never a folder guessed from the
            // mime type (a guessed Movies/ is how a restored file
            // ends up "not in its place" and unfindable).
            var relPath = ""
            var realPath = ""
            runCatching {
                resolver.query(uri, arrayOf(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        var idx = c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                        if (idx >= 0) relPath = c.getString(idx) ?: ""
                        idx = c.getColumnIndex(MediaStore.MediaColumns.DATA)
                        if (idx >= 0) realPath = c.getString(idx) ?: ""
                    }
                }
            }
            if (realPath.isBlank())
                realPath = VaultFileTxn.safPrimaryPath(uri.toString()) ?: ""
            if (realPath.isBlank() && relPath.isNotBlank()) {
                // DATA redacted but RELATIVE_PATH is real: the exact
                // place on primary storage is root + relPath + name.
                realPath = File(
                    File(android.os.Environment
                        .getExternalStorageDirectory(),
                        relPath.trim('/')), name).absolutePath
            }
            val id = UUID.randomUUID().toString()
            val dest = movedFile(id)
            var size = 0L
            var sha256 = ""
            var renamed = false
            var persisted = false
            try {
                val src = realPath.takeIf { it.isNotBlank() }?.let { File(it) }
                val srcSize = src?.takeIf { it.exists() }?.length() ?: -1L
                if (src != null && src.exists() && src.renameTo(dest)) {
                    renamed = true
                    size = dest.length()
                    if (srcSize >= 0 && size != srcSize) {
                        // Move did not verify: put it straight back.
                        runCatching { dest.renameTo(src) }
                        throw VaultException(
                            "Move did not verify — file left where it was")
                    }
                    // Hash the moved file with progress; cancelling
                    // here puts it straight back (see catch below).
                    sha256 = VaultFileTxn.sha256(dest, onProgress,
                        isCancelled)
                } else {
                    // Stream copy (original untouched until the caller
                    // hides it after verify): hash while copying,
                    // fsync, then verify size against both the byte
                    // count and the provider-reported size.
                    val input = resolver.openInputStream(uri)
                        ?: throw VaultException("Could not open the selected file")
                    val digest = MessageDigest.getInstance("SHA-256")
                    input.use { ins ->
                        val fos = FileOutputStream(dest)
                        java.io.BufferedOutputStream(
                            fos, VaultFileTxn.BUFFER_BYTES).use { raw ->
                            val hashing = object : OutputStream() {
                                override fun write(b: Int) {
                                    raw.write(b)
                                    digest.update(b.toByte()); size++ }
                                override fun write(
                                    b: ByteArray, off: Int, len: Int) {
                                    raw.write(b, off, len)
                                    digest.update(b, off, len)
                                    size += len }
                                override fun flush() = raw.flush()
                            }
                            VaultFileTxn.copyStreaming(
                                ins.buffered(VaultFileTxn.BUFFER_BYTES),
                                hashing, sourceSize, "Hiding",
                                onProgress, isCancelled)
                            raw.flush(); fos.fd.sync()
                        }
                    }
                    sha256 = digest.digest()
                        .joinToString("") { "%02x".format(it) }
                    if (dest.length() != size ||
                        (sourceSize >= 0 && size != sourceSize))
                        throw VaultException(
                            "Move incomplete — file left visible")
                }
                if (isCancelled?.invoke() == true)
                    throw VaultCancelledException()
                val entry = VaultEntry(id, name, mime, size,
                    System.currentTimeMillis(), relPath,
                    moved = true, originalPath = realPath,
                    originalUri = uri.toString(), sha256 = sha256,
                    folder = sanitizeVaultFolder(folder))
                val entries = loadIndexBlocking()
                entries += StoredEntry(entry, 0, ByteArray(0),
                    ByteArray(0), ByteArray(0))
                try {
                    persistIndexBlocking(entries)
                    persisted = true
                } catch (e: Exception) {
                    // Never strand the only copy unindexed: a renamed
                    // file goes back to its exact place (if that also
                    // fails it stays in Vault storage and the recovery
                    // scan re-indexes it — it is not deleted); a
                    // stream copy is removed because the original is
                    // still visible and untouched.
                    if (renamed && realPath.isNotBlank() &&
                        !File(realPath).exists())
                        runCatching { dest.renameTo(File(realPath)) }
                    else if (!renamed) dest.delete()
                    throw e
                }
                entry
            } catch (e: Exception) {
                if (!persisted) {
                    if (renamed && realPath.isNotBlank() &&
                        !File(realPath).exists()) {
                        // Cancel/failure after the rename: put the
                        // file back at its exact place, never strand
                        // it unindexed in Vault storage.
                        if (!runCatching { dest.renameTo(File(realPath)) }
                                .getOrDefault(false) && dest.exists()) {
                            // Rename back failed (cross-volume): keep
                            // the Vault copy; recovery re-indexes it.
                        }
                    } else if (!renamed) dest.delete()
                }
                if (e is VaultException) throw e
                throw VaultException("Could not hide file: ${e.message}", e)
            }
        }
    }

    /**
     * Undo an add whose original could not be hidden (consent
     * denied). Transactional, one copy at the end: the Vault copy
     * is removed only after the file is verified back at its exact
     * original place — or verified already there identical (stream-
     * copy adds leave the original untouched). If the original
     * place now holds a DIFFERENT file, nothing is overwritten or
     * deleted: the entry stays in the Vault and this throws.
     */
    suspend fun rollbackAdd(
        entry: VaultEntry,
        onProgress: ((VaultProgress) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null,
    ) = withContext(Dispatchers.IO) {
        synchronized(mutex) {
            val stored = loadIndexBlocking()
                .firstOrNull { it.entry.id == entry.id }?.entry ?: entry
            val f = movedFile(stored.id)
            val orig = stored.originalPath.takeIf { it.isNotBlank() }
                ?.let { File(it) }
            if (f.exists()) {
                when {
                    orig == null -> throw VaultException(
                        "Could not put ${stored.name} back (original " +
                            "place unknown) — kept in Vault")
                    orig.exists() && VaultFileTxn.matchesExpected(
                        orig, stored.size, stored.sha256) -> Unit
                    orig.exists() -> throw VaultException(
                        "A different file is now at ${orig.absolutePath} " +
                            "— ${stored.name} kept in Vault, " +
                            "nothing overwritten")
                    else -> VaultFileTxn.placeVerified(
                        orig, stored.size, stored.sha256,
                        tempTag(stored.id), onProgress, isCancelled) { out ->
                        f.inputStream().buffered(
                            VaultFileTxn.BUFFER_BYTES).use { ins ->
                            VaultFileTxn.copyStreaming(ins, out,
                                stored.size, "Putting back",
                                onProgress, isCancelled) } }
                }
                // Verified back in place: now the Vault copy can go.
                val entries = loadIndexBlocking()
                entries.removeAll { it.entry.id == stored.id }
                persistIndexBlocking(entries)
                f.delete()
                if (orig != null) runCatching {
                    android.media.MediaScannerConnection.scanFile(
                        appCtx, arrayOf(orig.absolutePath),
                        arrayOf(stored.mime), null) }
            } else {
                // Vault copy already gone: only drop the record if
                // the file is verified at its original place.
                if (orig == null || !VaultFileTxn.matchesExpected(
                        orig, stored.size, stored.sha256))
                    throw VaultException(
                        "${stored.name} is missing from the Vault — " +
                            "record kept so it does not vanish silently")
                val entries = loadIndexBlocking()
                entries.removeAll { it.entry.id == stored.id }
                persistIndexBlocking(entries)
            }
        }
        Unit
    }

    /**
     * Decrypt [entry] to a cache file the caller can play/view. The plaintext copy
     * lives in cacheDir/vault_play until [lock], the next unlock, or
     * [Vault.clearPlaybackCache] — the caller must not keep it longer than needed.
     */
    /** Full decrypt-verify (discards plaintext) before original is deleted. */
    suspend fun verify(
        entry: VaultEntry,
        onProgress: ((VaultProgress) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        synchronized(mutex) {
            if (entry.moved) {
                // add() already hashed the Vault copy (during the
                // stream copy / right after the rename) and fsynced
                // it. Re-hashing the whole file here doubled every
                // large hide and froze the device; existence + exact
                // size is the check, Health check re-hashes on demand.
                val f = movedFile(entry.id)
                return@synchronized f.isFile && f.length() == entry.size
            }
            // Exact structural verify: chunk count must match the size
            // and the blob length must be exactly
            // size + chunks * (4-byte length + 16-byte GCM tag).
            // (Full GCM integrity is checked on every real decrypt;
            // re-decrypting here doubled import time on big files.)
            val stored = findStored(entry.id)
            val blob = blobFile(entry.id)
            val size = stored.entry.size
            val expectedChunks = if (size == 0L) 0
                else ((size + Vault.CHUNK_SIZE - 1) / Vault.CHUNK_SIZE).toInt()
            val expectedBlob = size +
                expectedChunks.toLong() * (4L + Vault.TAG_BYTES)
            if (!blob.exists() || stored.chunkCount != expectedChunks ||
                blob.length() != expectedBlob) return@synchronized false
            // Full GCM decrypt-verify (plaintext discarded): the
            // caller deletes/hides the ORIGINAL after this returns
            // true, so structural checks alone are not enough.
            runCatching {
                var total = 0L
                val sink = object : java.io.OutputStream() {
                    override fun write(b: Int) { total++ }
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        total += len }
                }
                decryptToStream(stored, sink, onProgress, isCancelled)
                total == size
            }.getOrDefault(false)
        }
    }

    suspend fun decryptToCache(
        entry: VaultEntry,
        onProgress: ((VaultProgress) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null,
    ): File = withContext(Dispatchers.IO) {
        synchronized(mutex) {
            touch()
            // Moved file plays as itself — no plaintext copy made.
            if (entry.moved) return@synchronized movedFile(entry.id)
            val stored = findStored(entry.id)
            val cacheDir = Vault.playbackCacheDir(appCtx).apply { mkdirs() }
            val safeName = entry.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                .ifBlank { "file" }
            val outFile = File(cacheDir, "${entry.id.take(8)}_$safeName")
            Vault.cacheGeneration++
            try {
                java.io.BufferedOutputStream(FileOutputStream(outFile),
                    VaultFileTxn.BUFFER_BYTES).use { out ->
                    decryptToStream(stored, out, onProgress, isCancelled) }
            } catch (e: Exception) {
                outFile.delete()
                throw e
            }
            outFile
        }
    }

    /**
     * TRANSACTIONAL restore to the EXACT original place/name
     * recorded at vault-in. No SAF picker, no SAVE dialog, no
     * MediaStore auto-rename, and no guessed folder: when the
     * original place is unknown (or blocked) this throws
     * [VaultRestoreException] with the file still in the Vault, and
     * the UI may offer Download/SeB as an EXPLICIT choice
     * ([fallbackToDownloads] = true) — never a silent fallback.
     *
     * Order: place+verify destination (size, plus SHA-256 when
     * recorded) -> await MediaStore scan so library search finds it
     * at once -> only then remove the Vault record, then the Vault
     * copy. Any failure before that keeps the Vault entry and copy
     * untouched. Retry is idempotent: a destination that already
     * holds the exact verified bytes (crash after placing, scan
     * that did not index) is recognised instead of dead-ending on
     * "already exists".
     */
    suspend fun restore(
        entry: VaultEntry,
        fallbackToDownloads: Boolean = false,
        onProgress: ((VaultProgress) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null,
    ): String {
        // Phase 1 (locked): resolve exact destination, place+verify.
        val (e, dest) = withContext(Dispatchers.IO) {
            synchronized(mutex) {
                touch()
                // The index is the truth, not the UI's snapshot.
                val stored = findStored(entry.id)
                val e = stored.entry
                val root = android.os.Environment
                    .getExternalStorageDirectory()
                val destPath = if (fallbackToDownloads) {
                    File(File(root, "Download/SeB"), e.name).absolutePath
                } else {
                    VaultFileTxn.resolveRestoreDest(
                        e.originalPath, e.originalUri, e.originalRelPath,
                        e.name, root.absolutePath)
                        ?: throw VaultRestoreException(
                            "SeB does not know ${e.name}'s original " +
                                "place (it was hidden before that was " +
                                "recorded, or picked from another " +
                                "app). It is still safe in the Vault.",
                            canFallback = true)
                }
                var dest = File(destPath)
                // v2.7.1 (audit): blank recorded hash must never
                // infer identity from size alone — a same-size
                // different file would destroy the Vault copy.
                val alreadyPlaced = dest.exists() &&
                    if (e.sha256.isNotBlank())
                        VaultFileTxn.matchesExpected(
                            dest, e.size, e.sha256, onProgress, isCancelled)
                    else if (e.moved && movedFile(e.id).exists())
                        dest.length() == e.size &&
                            VaultFileTxn.sha256(dest, onProgress, isCancelled) ==
                            VaultFileTxn.sha256(movedFile(e.id), onProgress, isCancelled)
                    else false
                if (!alreadyPlaced) {
                    // Collision with a DIFFERENT file: restore
                    // beside it as name (1).ext — never
                    // overwrite, never dead-end. The returned
                    // path (shown to the user) is the truth.
                    if (dest.exists())
                        dest = VaultFileTxn.collisionFreeDest(dest)
                    VaultFileTxn.placeVerified(
                        dest, e.size, e.sha256, tempTag(e.id),
                        onProgress, isCancelled) { out ->
                        if (e.moved) {
                            val f = movedFile(e.id)
                            if (!f.exists()) throw VaultRestoreException(
                                "Hidden file for ${e.name} is " +
                                    "missing — record kept in the Vault",
                                canFallback = false)
                            f.inputStream().buffered(
                                VaultFileTxn.BUFFER_BYTES).use { ins ->
                                VaultFileTxn.copyStreaming(ins, out,
                                    e.size, "Restoring",
                                    onProgress, isCancelled) }
                        } else decryptToStream(
                            stored, out, onProgress, isCancelled)
                    }
                }
                e to dest
            }
        }
        // Phase 2 (unlocked — scan is a suspension point): index the
        // verified destination BEFORE removing the Vault copy, and
        // wait for the scan. A fire-and-forget scan + no library
        // refresh is how a restored file stayed invisible to
        // library search. If Android refuses to index a media file,
        // keep the Vault copy and say so — retry recognises the
        // already-placed file instead of dead-ending.
        onProgress?.invoke(VaultProgress("Adding to library", 1, 1))
        val indexed = scanAndAwait(dest, e.mime)
        if (isCancelled?.invoke() == true) throw VaultRestoreException(
            "${e.name} is back at ${dest.absolutePath} and also " +
                "kept in the Vault (cancelled before cleanup) — " +
                "tap Restore again to finish", canFallback = false)
        val isMedia = e.mime.startsWith("video/") ||
            e.mime.startsWith("audio/") || e.mime.startsWith("image/")
        if (!indexed && isMedia) throw VaultRestoreException(
            "${e.name} is back at ${dest.absolutePath}, but Android " +
                "did not add it to the library yet. Kept in the " +
                "Vault too as a safety copy — tap Restore again in " +
                "a moment.", canFallback = false)
        // Phase 3 (locked): verified + indexed, NOW remove the
        // record, then the copy. If persisting the index fails the
        // Vault copy stays and retry is idempotent.
        withContext(Dispatchers.IO) {
            synchronized(mutex) {
                val entries = loadIndexBlocking()
                entries.removeAll { it.entry.id == e.id }
                try {
                    persistIndexBlocking(entries)
                } catch (ex: Exception) {
                    throw VaultRestoreException(
                        "${e.name} is back at ${dest.absolutePath}, " +
                            "but the Vault list could not be " +
                            "updated, so it also stays in the " +
                            "Vault — tap Restore again to finish",
                        canFallback = false)
                }
                movedFile(e.id).delete()
                blobFile(e.id).delete()
            }
        }
        return dest.absolutePath
    }

    /** MediaStore scan that actually waits for completion. */
    private suspend fun scanAndAwait(file: File, mime: String): Boolean {
        val uri = withTimeoutOrNull(10_000) {
            suspendCancellableCoroutine<Uri?> { cont ->
                runCatching {
                    android.media.MediaScannerConnection.scanFile(
                        appCtx, arrayOf(file.absolutePath),
                        arrayOf(mime)) { _, scannedUri ->
                        if (cont.isActive) cont.resume(scannedUri)
                    }
                }.onFailure { if (cont.isActive) cont.resume(null) }
            }
        }
        return uri != null
    }

    /** Secure delete (overwrite + delete) — see body. */
    suspend fun delete(
        entry: VaultEntry,
        onProgress: ((VaultProgress) -> Unit)? = null,
    ) = withContext(Dispatchers.IO) {
        synchronized(mutex) {
            touch()
            requireKey().fill(0)
            // Secure delete: overwrite the Vault copy first (while
            // its record still exists, so a crash cannot leave an
            // adoptable orphan), truncate to 0, then remove the
            // record, then delete the empty file. For legacy blobs
            // destroying the wrapped key is also crypto-erasure.
            // Overwrite is best-effort on flash storage.
            VaultFileTxn.secureOverwrite(movedFile(entry.id), onProgress)
            VaultFileTxn.secureOverwrite(blobFile(entry.id), onProgress)
            // v2.7.1 (audit): the decrypted playback cache copy must
            // not survive a secure delete until next lock.
            runCatching {
                Vault.playbackCacheDir(appCtx).listFiles()
                    ?.filter { it.name.startsWith(entry.id.take(8) + "_") }
                    ?.forEach { VaultFileTxn.secureOverwrite(it, null)
                        it.delete() }
            }
            // Erased files go first: if persisting the list
            // then fails, the record may still show but no
            // adoptable orphan is left, and Delete again
            // retries the list update.
            movedFile(entry.id).delete()
            blobFile(entry.id).delete()
            if (movedFile(entry.id).exists() ||
                blobFile(entry.id).exists())
                throw VaultException(
                    "Erased ${entry.name}, but its empty " +
                        "placeholder could not be removed — " +
                        "tap Delete again to finish.")
            val entries = loadIndexBlocking()
            entries.removeAll { it.entry.id == entry.id }
            try {
                persistIndexBlocking(entries)
            } catch (ex: Exception) {
                throw VaultException(
                    "Erased ${entry.name}, but the Vault list " +
                        "could not be updated — it may still " +
                        "show in the list. Tap Delete again to " +
                        "finish removing it.")
            }
        }
        Unit
    }

    /** Move an entry to a Vault folder ("" = unfiled). */
    suspend fun setFolder(entry: VaultEntry, folder: String) =
        withContext(Dispatchers.IO) {
            synchronized(mutex) {
                touch()
                val clean = sanitizeVaultFolder(folder)
                val entries = loadIndexBlocking()
                val i = entries.indexOfFirst { it.entry.id == entry.id }
                if (i < 0) throw VaultException(
                    "File no longer exists in the vault")
                entries[i] = entries[i].copy(
                    entry = entries[i].entry.copy(folder = clean))
                persistIndexBlocking(entries)
            }
            Unit
        }

    /**
     * Health check: space used, missing data, orphans and (for
     * moved files with a recorded fingerprint) a streaming
     * integrity re-hash with progress + cancellation. Legacy
     * blobs get a structural check. Read-only: nothing is
     * deleted or adopted here.
     */
    suspend fun healthCheck(
        onProgress: ((VaultProgress) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null,
    ): VaultHealthReport = withContext(Dispatchers.IO) {
        synchronized(mutex) {
            touch()
            val entries = loadIndexBlocking()
            val known = entries.map { it.entry.id }.toSet()
            val filesDir = File(dir, "files")
            val movedNames = filesDir.listFiles()
                ?.filter { it.isFile }?.map { it.name } ?: emptyList()
            val blobNames = dir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".enc") &&
                    it.name != "index.enc" }?.map { it.name }
                ?: emptyList()
            val orphans = VaultFileTxn.detectOrphans(
                known, movedNames, blobNames, emptyList())
            var space = 0L
            movedNames.forEach {
                space += File(filesDir, it).length() }
            blobNames.forEach { space += File(dir, it).length() }
            val missing = mutableListOf<String>()
            val failures = mutableListOf<String>()
            var unverified = 0
            val totalBytes = entries.sumOf { it.entry.size }
                .coerceAtLeast(1)
            var checked = 0L
            entries.forEach { stored ->
                if (isCancelled?.invoke() == true)
                    throw VaultCancelledException()
                val e = stored.entry
                if (e.moved) {
                    val f = movedFile(e.id)
                    when {
                        !f.isFile || f.length() != e.size ->
                            missing += e.name
                        e.sha256.isBlank() -> unverified++
                        else -> {
                            val ok = VaultFileTxn.matchesExpected(
                                f, e.size, e.sha256,
                                { p -> onProgress?.invoke(VaultProgress(
                                    "Checking ${e.name}",
                                    checked + p.doneBytes, totalBytes)) },
                                isCancelled)
                            if (!ok) failures += e.name
                        }
                    }
                } else {
                    val blob = blobFile(e.id)
                    val expectedChunks = if (e.size == 0L) 0 else
                        ((e.size + Vault.CHUNK_SIZE - 1) /
                            Vault.CHUNK_SIZE).toInt()
                    val expectedBlob = e.size +
                        expectedChunks.toLong() * (4L + Vault.TAG_BYTES)
                    if (!blob.isFile || blob.length() != expectedBlob)
                        missing += e.name
                }
                checked += e.size
                onProgress?.invoke(VaultProgress(
                    "Checking", checked, totalBytes))
            }
            VaultHealthReport(
                fileCount = entries.size,
                spaceUsedBytes = space,
                missingNames = missing,
                orphanFiles = orphans.orphanFiles.size,
                orphanBlobs = orphans.orphanBlobs.size,
                integrityFailures = failures,
                unverifiedCount = unverified)
        }
    }

    /** Re-wrap the master key under a new PIN (fresh salt). Files are not re-encrypted. */
    suspend fun changePin(newPin: String) = withContext(Dispatchers.IO) {
        require(Vault.isValidPin(newPin)) { "PIN must be ${Vault.PIN_MIN_LENGTH} to ${Vault.PIN_MAX_LENGTH} digits" }
        Vault.requireDistinctFromProfilePins(newPin)
        synchronized(mutex) {
            touch()
            // The new PIN must not collide with the OTHER vault's PIN,
            // or unlock would open the wrong vault.
            val otherDir = if (isDecoy) Vault.mainDir(appCtx)
                else Vault.decoyDir(appCtx)
            if (File(otherDir, "header.json").exists() &&
                Vault.pinUnlocks(otherDir, newPin)) {
                throw VaultException(
                    "That PIN is already in use — pick a different one")
            }
            val key = requireKey()
            try {
                Vault.writeHeader(dir, newPin, key)
            } finally {
                key.fill(0)
            }
        }
        Unit
    }

    // -- decrypt core ------------------------------------------------------------

    private fun findStored(id: String): StoredEntry {
        requireKey().fill(0)
        return loadIndexBlocking().firstOrNull { it.entry.id == id }
            ?: throw VaultException("File no longer exists in the vault")
    }

    private fun decryptToStream(
        stored: StoredEntry,
        out: OutputStream,
        onProgress: ((VaultProgress) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null,
    ) {
        val key = requireKey()
        val fileKey = try {
            Vault.aesGcmDecrypt(
                key, stored.wrappedKeyIv, stored.wrappedKey,
                aad = "seb-vault-filekey:${stored.entry.id}".toByteArray(Charsets.UTF_8),
            )
        } finally {
            key.fill(0)
        }
        try {
            val blob = blobFile(stored.entry.id)
            if (!blob.exists()) throw VaultException("Vault file is missing")
            var total = 0L
            java.io.BufferedInputStream(FileInputStream(blob), VaultFileTxn.BUFFER_BYTES).use { ins ->
                for (index in 0 until stored.chunkCount) {
                    if (isCancelled?.invoke() == true)
                        throw VaultCancelledException()
                    val len = readIntBE(ins)
                        ?: throw VaultException("Vault file is truncated")
                    if (len < Vault.TAG_BYTES || len > 8 * 1024 * 1024 + Vault.TAG_BYTES) {
                        throw VaultException("Vault file is corrupt")
                    }
                    val encrypted = ByteArray(len)
                    if (!fillExact(ins, encrypted)) throw VaultException("Vault file is truncated")
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(
                        Cipher.DECRYPT_MODE,
                        SecretKeySpec(fileKey, "AES"),
                        GCMParameterSpec(128, Vault.chunkNonce(stored.baseNonce, index)),
                    )
                    cipher.updateAAD("${stored.entry.id}:$index".toByteArray(Charsets.UTF_8))
                    val plain = try {
                        cipher.doFinal(encrypted)
                    } catch (e: Exception) {
                        throw VaultException("Vault file failed its integrity check", e)
                    }
                    out.write(plain)
                    total += plain.size
                    onProgress?.invoke(VaultProgress(
                        "Decrypting", total, stored.entry.size))
                }
            }
            if (total != stored.entry.size) throw VaultException("Vault file size mismatch")
            out.flush()
        } finally {
            fileKey.fill(0)
        }
    }

    private fun fillBuffer(ins: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val n = ins.read(buffer, total, buffer.size - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    private fun fillExact(ins: InputStream, buffer: ByteArray): Boolean {
        var total = 0
        while (total < buffer.size) {
            val n = ins.read(buffer, total, buffer.size - total)
            if (n < 0) return false
            total += n
        }
        return true
    }

    private fun writeIntBE(out: OutputStream, value: Int) {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun readIntBE(ins: InputStream): Int? {
        val b = ByteArray(4)
        if (!fillExact(ins, b)) return null
        return ((b[0].toInt() and 0xFF) shl 24) or
            ((b[1].toInt() and 0xFF) shl 16) or
            ((b[2].toInt() and 0xFF) shl 8) or
            (b[3].toInt() and 0xFF)
    }
}

// ---------------------------------------------------------------------------
// FLAG_SECURE helper
// ---------------------------------------------------------------------------

object VaultWindow {
    /**
     * FLAG_SECURE helper. Screenshots are ALLOWED in the Vault
     * (Shehab's decision), so the Vault screen only ever calls
     * setSecure(false) to clear any stale flag — copy must never
     * claim screenshots are blocked here.
     */
    fun setSecure(activity: Activity, secure: Boolean) {
        if (secure) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}

// ---------------------------------------------------------------------------
// Compose UI
// ---------------------------------------------------------------------------

// ---------------------------------------------------------------------------
// Vault design tokens — seb-vault-rebuild spec sections 3-5, 14, 15.
// The canvas is 720 x 1640 design units (spec section 2), scaled to
// the real window exactly like the profile picker canvas: every
// number below is a design unit, multiplied by VaultCanvas.s.
// The accent is the only chromatic colour on this screen; the
// error colour belongs to the PIN sheet only, never the vault.
// ---------------------------------------------------------------------------

private val VaultAccent: Color get() = Settings.accent
private val VaultOnAccent = Color(0xFF0A0A0C)
private val VaultBgTop = Color(0xFF0C0C11)
private val VaultBgMid = Color(0xFF0A0A0E)
private val VaultBgBottom = Color(0xFF070709)
private val VaultRowFill = Color(0xFF101014)
private val VaultRowBorder = Color.White.copy(alpha = 0.065f)
private val VaultMenuTop = Color(0xFF1A1A21)
private val VaultMenuBottom = Color(0xFF111116)
private val VaultMenuBorder = VaultAccent.copy(alpha = 0.17f)
private val VaultAccentDash = VaultAccent.copy(alpha = 0.22f)
private val VaultAccentDashActive = VaultAccent.copy(alpha = 0.42f)
private val VaultAccentLine = VaultAccent.copy(alpha = 0.20f)
private val VaultAccentSoft = VaultAccent.copy(alpha = 0.09f)
private val VaultLabel = Color.White.copy(alpha = 0.92f)
private val VaultBody = Color.White.copy(alpha = 0.44f)
private val VaultMuted = Color.White.copy(alpha = 0.36f)
private val VaultMicro = Color.White.copy(alpha = 0.30f)
private val VaultHairline = Color.White.copy(alpha = 0.075f)
private val VaultError = Color(0xFFE0685A)

// Compatibility aliases for the PIN pad / picker / dialogs, all
// re-pointed at the spec palette (no second hue anywhere).
private val VaultSurfaceTop = VaultBgTop
private val VaultSurfaceMid = VaultMenuBottom
private val VaultSurfaceBottom = VaultBgBottom
private val VaultCardTop = VaultMenuTop
private val VaultCardBottom = VaultMenuBottom
private val VaultCardSurface = VaultRowFill
private val VaultKeyTop = VaultMenuTop
private val VaultKeyBottom = VaultMenuBottom
private val VaultGoldDeep = Color(0xFF241A10)
private val VaultOnGold = VaultOnAccent
private val VaultDangerSurface = Color(0xFF2A1714)
private val VaultDanger = VaultError
private val VaultBorderAccent = VaultAccentLine

private fun vaultSurfaceBrush(): Brush = Brush.verticalGradient(
    listOf(VaultBgTop, VaultBgMid, VaultBgBottom))

private fun vaultCardBrush(): Brush = Brush.verticalGradient(
    listOf(VaultMenuTop, VaultMenuBottom))

private fun vaultKeyBrush(): Brush = Brush.verticalGradient(
    listOf(VaultKeyTop, VaultKeyBottom))

/** Canvas metrics: design-unit scale + centred origin (dp). */
private data class VaultCanvas(val s: Float, val ox: Float,
    val oy: Float) {
    fun x(v: Float) = (ox + v * s).dp
    fun y(v: Float) = (oy + v * s).dp
    fun d(v: Float) = (v * s).dp
}

private fun vaultCanvas(maxW: Dp, maxH: Dp): VaultCanvas {
    val s = minOf(maxW.value / 720f, maxH.value / 1640f)
    return VaultCanvas(s, (maxW.value - 720f * s) / 2f,
        (maxH.value - 1640f * s) / 2f)
}

private val VaultInter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold))

/** Spec type (section 4): size/tracking are design units,
 *  tracking in em. Font scale honoured to 1.3x so the fixed
 *  canvas geometry never breaks. Weights 400/500/600 only. */
@Composable
private fun VaultText(
    text: String, c: VaultCanvas, size: Float,
    weight: FontWeight = FontWeight.Normal,
    trackingEm: Float = 0f, color: Color = Color.White,
    lineHeightEm: Float = 0f,
    textAlign: TextAlign? = null, maxLines: Int = 1,
    modifier: Modifier = Modifier,
) {
    val fontScale = androidx.compose.ui.platform
        .LocalDensity.current.fontScale.coerceIn(1f, 1.3f)
    Text(text, color = color, maxLines = maxLines,
        overflow = TextOverflow.Ellipsis, textAlign = textAlign,
        modifier = modifier,
        style = TextStyle(
            fontFamily = VaultInter,
            fontSize = maxOf(12f, size * c.s * 1.5f).sp,
            fontWeight = weight,
            letterSpacing = (trackingEm * size * c.s * 1.5f /
                fontScale).sp,
            lineHeight = if (lineHeightEm > 0f)
                (lineHeightEm * size * c.s * 1.5f / fontScale).sp
                else androidx.compose.ui.unit.TextUnit.Unspecified,
            platformStyle = androidx.compose.ui.text
                .PlatformTextStyle(includeFontPadding = false),
            lineHeightStyle = androidx.compose.ui.text
                .style.LineHeightStyle(
                    alignment = androidx.compose.ui.text.style
                        .LineHeightStyle.Alignment.Center,
                    trim = androidx.compose.ui.text.style
                        .LineHeightStyle.Trim.Both)))
}

// Motion (spec section 15): four curves, nothing else.
private val VaultEStandard = CubicBezierEasing(0.22f, 0.61f, 0.36f, 1f)
private val VaultEDecelerate = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
private val VaultEAccelerate = CubicBezierEasing(0.4f, 0f, 1f, 1f)

/** Reduced motion (M18): user toggle off, or system animator
 *  scale 0. Every transition becomes a 120ms fade. */
@Composable
private fun vaultReducedMotion(): Boolean {
    val ctx = LocalContext.current
    val systemOff = remember {
        runCatching {
            android.provider.Settings.Global.getFloat(
                ctx.contentResolver,
                android.provider.Settings.Global
                    .ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
    return !Settings.animations || systemOff
}

/** Vault motion durations: spec values, shortened only by the
 *  app-wide weak-tier scaler; reduced motion is handled by the
 *  callers (fade-only), never by zeroing here. */
private fun vaultAnimMs(normal: Int): Int = Motion.ms(normal)

/** M1 screen enter: fade + 8-unit rise, 220ms decelerate,
 *  staggered 40ms in reading order. Reduced: fade 120ms. */
@Composable
private fun Modifier.vaultEnter(c: VaultCanvas, index: Int,
    reduced: Boolean): Modifier {
    val anim = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (reduced) {
            anim.animateTo(1f, tween(120, easing = VaultEStandard))
        } else {
            delay((index.coerceIn(0, 6) * 40).toLong())
            anim.animateTo(1f, tween(vaultAnimMs(220),
                easing = VaultEDecelerate))
        }
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val risePx = with(density) { c.d(8f).toPx() }
    return this.graphicsLayer {
        alpha = anim.value
        translationY = if (reduced) 0f else (1f - anim.value) * risePx
    }
}

/**
 * Dynamic PIN dots: 4 dots at rest, growing one per extra digit up
 * to 8. Legacy (longer-than-8) entry grows past 8, capped for width.
 */
internal fun vaultPinDotCount(pinLength: Int, legacy: Boolean): Int =
    if (legacy) maxOf(Vault.PIN_MAX_LENGTH, minOf(pinLength, 16))
    else maxOf(Vault.PIN_MIN_LENGTH,
        minOf(pinLength, Vault.PIN_MAX_LENGTH))

/** Background (spec section 5): five static layers, bottom to
 *  top — base gradient, masked grid, amber bloom, vignette,
 *  grain. Never a flat fill, none of them animate. Cached in
 *  drawWithCache so scroll frames never repaint it. */
@Composable
private fun VaultBackdrop(c: VaultCanvas) {
    val grain = remember {
        val n = 256
        val bmp = Bitmap.createBitmap(n, n,
            Bitmap.Config.ARGB_8888)
        val rnd = java.util.Random(0x5EB)
        val px = IntArray(n * n)
        for (i in px.indices) {
            val v = rnd.nextInt(256)
            px[i] = android.graphics.Color.argb(255, v, v, v)
        }
        bmp.setPixels(px, 0, n, 0, 0, n, n)
        bmp.asImageBitmap()
    }
    Box(Modifier.fillMaxSize().drawWithCache {
        onDrawBehind {
            val w = size.width; val h = size.height
            val u = c.s * density // px per design unit
            val oxPx = c.ox * density
            val oyPx = c.oy * density
            // 1. Base gradient, four stops.
            drawRect(Brush.verticalGradient(
                0f to VaultBgTop, 0.38f to VaultBgMid,
                0.62f to Color(0xFF09090C), 1f to VaultBgBottom))
            // 2. Grid: 160 major / 40 minor, radial mask at
            //    50/34% (opaque to 24%, .70 at 64%, out at 100%).
            val minor = 40f * u; val major = 160f * u
            run<Unit> { val sebCanvas = drawContext.canvas
                sebCanvas.saveLayer(
                    androidx.compose.ui.geometry.Rect(0f, 0f, w, h),
                    androidx.compose.ui.graphics.Paint())
                var x = oxPx % minor
                while (x < w) {
                    val isMajor = kotlin.math.abs(
                        ((x - oxPx) % major + major) % major) < 1f
                    drawLine(Color.White.copy(alpha =
                        if (isMajor) 0.030f else 0.018f),
                        Offset(x, 0f), Offset(x, h), 1f)
                    x += minor
                }
                var y = oyPx % minor
                while (y < h) {
                    val isMajor = kotlin.math.abs(
                        ((y - oyPx) % major + major) % major) < 1f
                    drawLine(Color.White.copy(alpha =
                        if (isMajor) 0.030f else 0.018f),
                        Offset(0f, y), Offset(w, y), 1f)
                    y += minor
                }
                val maskCx = oxPx + 360f * u
                val maskCy = oyPx + 1640f * 0.34f * u
                val maskR = 950f * u
                drawCircle(Brush.radialGradient(
                    0f to Color.Black, 0.24f to Color.Black,
                    0.64f to Color.Black.copy(alpha = 0.70f),
                    1f to Color.Transparent,
                    center = Offset(maskCx, maskCy), radius = maskR),
                    radius = maskR, center = Offset(maskCx, maskCy),
                    blendMode = androidx.compose.ui.graphics
                        .BlendMode.DstIn)
                sebCanvas.restore()
            }
            // 3. Amber bloom: ellipse 56% x 40% at 50/34%.
            val bloomCx = oxPx + 360f * u
            val bloomCy = oyPx + 1640f * 0.34f * u
            val bloomRy = 1640f * 0.20f * u
            drawContext.transform.translate(bloomCx, bloomCy)
            drawContext.transform.scale(0.615f, 1f)
            drawCircle(Brush.radialGradient(
                0f to VaultAccent.copy(alpha = 0.16f),
                0.26f to VaultAccent.copy(alpha = 0.085f),
                0.52f to VaultAccent.copy(alpha = 0.030f),
                0.70f to VaultAccent.copy(alpha = 0.008f),
                0.86f to Color.Transparent,
                1f to Color.Transparent,
                center = Offset.Zero, radius = bloomRy),
                radius = bloomRy, center = Offset.Zero)
            drawContext.transform.scale(1f / 0.615f, 1f)
            drawContext.transform.translate(-bloomCx, -bloomCy)
            // 4. Vignette at 50/40%.
            val vigCx = oxPx + 360f * u
            val vigCy = oyPx + 1640f * 0.40f * u
            val vigR = 950f * u
            drawContext.transform.translate(vigCx, vigCy)
            drawContext.transform.scale(0.8f, 1.15f)
            drawCircle(Brush.radialGradient(
                0f to Color.Transparent, 0.34f to Color.Transparent,
                0.70f to Color.Black.copy(alpha = 0.30f),
                1f to Color.Black.copy(alpha = 0.64f),
                center = Offset.Zero, radius = vigR),
                radius = vigR, center = Offset.Zero)
            drawContext.transform.scale(1f / 0.8f, 1f / 1.15f)
            drawContext.transform.translate(-vigCx, -vigCy)
            // 5. Grain tile, overlay, static.
            val tile = 256
            var gy = 0
            while (gy < h) {
                var gx = 0
                while (gx < w) {
                    drawImage(grain,
                        dstOffset = IntOffset(gx, gy),
                        dstSize = IntSize(tile, tile),
                        alpha = 0.30f,
                        blendMode = androidx.compose.ui.graphics
                            .BlendMode.Overlay)
                    gx += tile
                }
                gy += tile
            }
        }
    })
}

private enum class VaultPhase { Setup, Unlock, Open }
private enum class VaultSheetKind { AutoLock, WrongLog, Health, RowActions }

/**
 * Vault screen, rebuilt from seb-vault-rebuild (sections 2-11).
 * PIN setup / unlock / file list. The five settings live only
 * in the overflow menu (section 10); Lock now stays in the
 * header, one tap away, and returns to the host (M6).
 *
 * @param onPlay called with a decrypted cache file + display name when an entry is
 *   tapped. The host plays it (e.g. PlayerActivity with a file:// uri). The cache
 *   copy is wiped on lock / next unlock, so don't keep it beyond playback.
 * @param onBack optional back action; when null no back arrow is shown.
 * @param autoLockMs idle time before the vault locks itself back to the PIN screen.
 * @param library the app's scanned videos, offered first in the add-file
 *   picker (posters, multi-select). The system file picker stays available
 *   as a secondary option, and is the fallback when [library] is empty.
 */
private fun vaultEntryMeta(e: VaultEntry): String {
    val size = when {
        e.size >= 1_000_000_000L ->
            "%.1f GB".format(e.size / 1e9)
        e.size >= 1_000_000L -> "%.1f MB".format(e.size / 1e6)
        e.size >= 1_000L -> "%.0f KB".format(e.size / 1e3)
        else -> "${e.size} B"
    }
    val kind = e.name.substringAfterLast('.', "")
        .uppercase().ifBlank { "FILE" }
    return "$size · $kind"
}

@Composable
fun VaultScreen(
    onPlay: (File, String) -> Unit,
    // Optional host opener for non-media entries (photo/PDF/…):
    // file, display name, mime. Without it those entries say
    // honestly that they must be restored to open.
    onOpenFile: ((File, String, String) -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    autoLockMs: Long = Vault.DEFAULT_AUTO_LOCK_MS,
    library: List<VideoItem> = emptyList(),
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val reduced = vaultReducedMotion()

    var phase by remember {
        mutableStateOf(if (Vault.isSetup(ctx)) VaultPhase.Unlock else VaultPhase.Setup)
    }
    var session by remember { mutableStateOf<VaultSession?>(null) }
    var entries by remember { mutableStateOf<List<VaultEntry>>(emptyList()) }
    // True while the first list load after unlock is in flight, so
    // the Open phase shows a designed loading state — never a
    // blank/black frame and never a false "Nothing here yet".
    var entriesLoading by remember { mutableStateOf(false) }
    // Phase enter (M1/M8): fade + short rise over the always-
    // opaque backdrop; locking removes entries instantly.
    val phaseEnter = remember { Animatable(0f) }
    LaunchedEffect(phase) {
        if (reduced) {
            phaseEnter.snapTo(0f)
            phaseEnter.animateTo(1f,
                tween(120, easing = VaultEStandard))
        } else {
            phaseEnter.snapTo(0f)
            phaseEnter.animateTo(1f,
                tween(vaultAnimMs(220), easing = VaultEDecelerate))
        }
    }
    var busy by remember { mutableStateOf(false) }
    // Open-phase banner text only. PIN setup/unlock messages live
    // in pinStatus/pinInfo so a file operation finishing after an
    // instant lock can never surface as a fake PIN error.
    var status by remember { mutableStateOf<String?>(null) }
    var pinStatus by remember { mutableStateOf<String?>(null) }
    var pinInfo by remember { mutableStateOf<String?>(null) }
    // Observable mirror of cancelRequested for the Cancel action.
    var cancelUi by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<VaultEntry?>(null) }
    var restoreFallback by remember {
        mutableStateOf<Pair<VaultEntry, String>?>(null) }
    var showChangePin by remember { mutableStateOf(false) }
    var showDecoySetup by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var pendingOriginalDelete by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var pendingHideEntries by remember { mutableStateOf<List<VaultEntry>>(emptyList()) }
    var explainHide by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var showLegacyPinReset by remember { mutableStateOf(false) }
    var legacyResetStatus by remember { mutableStateOf<String?>(null) }
    var showAllFilesGate by remember { mutableStateOf(false) }
    // Overflow menu + section 11 sheets. The menu is the only
    // route to the five settings; nothing settings-shaped is
    // drawn on the screen itself.
    var menuOpen by remember { mutableStateOf(false) }
    var sheetKind by remember { mutableStateOf<VaultSheetKind?>(null) }
    var sheetOpen by remember { mutableStateOf(false) }
    var rowActionsFor by remember { mutableStateOf<VaultEntry?>(null) }
    var folderFor by remember { mutableStateOf<VaultEntry?>(null) }
    // Menu values, kept truthful (section 10/11).
    var wrongLogTimes by remember { mutableStateOf<List<Long>>(emptyList()) }
    var healthValue by remember { mutableStateOf("Checking") }
    var healthDetail by remember { mutableStateOf<String?>(null) }
    var healthChecks by remember {
        mutableStateOf<List<Pair<String, Boolean>>>(emptyList()) }
    var healthChecking by remember { mutableStateOf(false) }
    val healthSpin = remember { Animatable(0f) }
    // Progress + cooperative cancellation for file operations.
    var progress by remember { mutableStateOf<VaultProgress?>(null) }
    var cancellable by remember { mutableStateOf(false) }
    val cancelRequested = remember {
        java.util.concurrent.atomic.AtomicBoolean(false) }
    var operatingId by remember { mutableStateOf<String?>(null) }
    var autoLockChoice by remember {
        mutableStateOf(Vault.autoLockMs(ctx)) }
    var hasDecoy by remember { mutableStateOf(Vault.hasDecoy(ctx)) }
    // NewVaultScreen (opening + file list) host state. Create /
    // change PIN and decoy setup stay on the old VaultScreen
    // dialogs below until migrated (Instinct decision 2026-12-16).
    val sebMotion = rememberSebMotion()
    var newPin by remember { mutableStateOf("") }
    var newPinSubmitted by remember { mutableStateOf(false) }
    var legacyPin by remember { mutableStateOf(false) }
    var vaultQuery by remember { mutableStateOf("") }
    var selectedFolder by remember {
        mutableStateOf<String?>(null) }
    var fingerprintBusy by remember { mutableStateOf(false) }
    var gateWasPending by remember { mutableStateOf(false) }
    val thumbMap = remember {
        mutableStateMapOf<String,
            androidx.compose.ui.graphics.ImageBitmap>() }
    LaunchedEffect(busy, pinStatus) {
        if (newPinSubmitted && !busy && pinStatus != null) {
            newPinSubmitted = false; newPin = ""
        }
    }
    val effectiveAutoLockMs =
        if (autoLockMs == Vault.DEFAULT_AUTO_LOCK_MS) autoLockChoice
        else autoLockMs
    // Set before handing over to a system activity (file picker,
    // delete request, settings, player) so the leave-the-app
    // auto-lock does not fire on our own hand-off.
    var externalHandoff by remember { mutableStateOf(false) }
    fun beginOp(id: String? = null, canCancel: Boolean = true) {
        busy = true; cancellable = canCancel
        cancelRequested.set(false); cancelUi = false
        operatingId = id
        progress = null
    }
    fun endOp() {
        busy = false; cancellable = false; cancelUi = false
        operatingId = null; progress = null
    }
    val onProgress: (VaultProgress) -> Unit = { progress = it }
    val isCancelled: () -> Boolean = { cancelRequested.get() }
    // Truthful rollback: true only when every file is verified
    // back in place. Callers must not claim "put back" on false.
    suspend fun rollbackEntries(
        s: VaultSession, back: List<VaultEntry>,
    ): Boolean {
        var ok = true
        back.forEach {
            if (runCatching { s.rollbackAdd(it) }.isFailure)
                ok = false
        }
        return ok
    }
    fun rollbackStatus(ok: Boolean): String = if (ok)
        "Not hidden — file put back where it was"
    else "Could not put the file back — it stays in the " +
        "Vault and may still be visible outside. Check both."
    // Add + verify as one step; a verify failure rolls back and
    // the error says truthfully whether the rollback worked.
    suspend fun addAndVerify(
        s: VaultSession, uri: Uri,
    ): VaultEntry {
        val e = s.add(uri, onProgress = onProgress,
            isCancelled = isCancelled)
        if (!s.verify(e)) {
            val ok = rollbackEntries(s, listOf(e))
            error(if (ok)
                "Verify failed — file left where it was"
            else "Verify failed and the file could not be put " +
                "back — it stays in the Vault and may still " +
                "be visible outside. Check both.")
        }
        return e
    }
    fun openSheet(kind: VaultSheetKind) {
        sheetKind = kind; sheetOpen = true
    }
    fun closeSheet() {
        sheetOpen = false
        scope.launch {
            delay(if (reduced) 120 else 260)
            if (!sheetOpen) { sheetKind = null; rowActionsFor = null }
        }
    }
    // Every overlay that can reveal entry names or act on the
    // session. Locking (manual or auto) must clear ALL of them:
    // a dialog left standing over the PIN pad after auto-lock
    // would leak names and offer actions on a locked Vault.
    fun clearVaultDialogs() {
        pendingDelete = null
        restoreFallback = null
        showChangePin = false
        showDecoySetup = false
        folderFor = null
        rowActionsFor = null
        menuOpen = false
        sheetOpen = false
        sheetKind = null
        showLegacyPinReset = false
        legacyResetStatus = null
        showAllFilesGate = false
        showPicker = false
    }
    // Screenshots are allowed in the Vault (Shehab's decision);
    // clear any stale FLAG_SECURE. Lock the session when leaving.
    // (Playback cache is intentionally NOT wiped here: onPlay may have just
    // handed the cache file to the player. Lock button / auto-lock wipe it.)
    DisposableEffect(Unit) {
        val activity = ctx.findActivity()
        activity?.let { VaultWindow.setSecure(it, false) } // screenshots allowed per Shehab v2.7.7
        onDispose {
            // FLAG_SECURE is Vault-only: always clear it on the way out
            // so screenshots work everywhere else in the app.
            activity?.let { VaultWindow.setSecure(it, false) }
            session?.let { s ->
                // Zeroize key without wiping a possibly-playing cache file.
                if (!s.isLocked) s.lockKeepingCache()
            }
        }
    }

    fun refresh() {
        val s = session ?: return
        scope.launch {
            entries = runCatching { s.list() }.getOrElse {
                status = it.message ?: "Could not load vault"
                emptyList()
            }
            entriesLoading = false
        }
    }

    // Populate NewVaultScreen thumbnails from the moved files
    // (bounded cache in loadVaultThumb/VaultThumbCache), and
    // drop a folder filter whose folder no longer exists.
    LaunchedEffect(entries, session) {
        val s = session ?: return@LaunchedEffect
        if (!entriesLoading && selectedFolder != null &&
            selectedFolder != "" &&
            entries.none { it.folder == selectedFolder })
            selectedFolder = null
        entries.forEach { e ->
            if (e.moved && e.id !in thumbMap) {
                val f = s.thumbSource(e) ?: return@forEach
                val loaded = VaultThumbCache.get(e.id)
                    ?: withContext(Dispatchers.IO) {
                        loadVaultThumb(f, e.mime) }
                        .also { VaultThumbCache.put(e.id, it) }
                if (session == s) loaded.first?.let {
                    thumbMap[e.id] = it.asImageBitmap() }
            }
        }
    }

    // Quick section 11 checks (storage reachable, PIN set,
    // auto-lock on, log readable) — no hashing, safe on open.
    fun runQuickHealth(s: VaultSession) {
        scope.launch {
            // Decoy sees an empty wrong-PIN log, always: the real
            // log belongs to the main Vault and must not leak.
            val log = if (s.isDecoy)
                Result.success(emptyList())
            else runCatching { Vault.intruderAttempts(ctx) }
            wrongLogTimes = log.getOrDefault(emptyList())
            val checks = listOf(
                "Storage reachable" to s.storageReachable(),
                "PIN set" to Vault.isSetup(ctx),
                "Auto-lock on" to true,
                "Log readable" to log.isSuccess,
            )
            healthChecks = checks
            if (!healthChecking) {
                val problems = checks.count { !it.second }
                healthValue = when (problems) {
                    0 -> "All clear"
                    1 -> "1 problem"
                    else -> "$problems problems"
                }
            }
        }
    }

    fun openSession(s: VaultSession) {
        session = s
        entriesLoading = true
        phase = VaultPhase.Open
        status = null; pinStatus = null; pinInfo = null
        legacyPin = false; vaultQuery = ""
        selectedFolder = null; fingerprintBusy = false
        // In the decoy, nothing may reveal the main Vault:
        // decoy/fingerprint/wrong-log all read as off/empty.
        hasDecoy = if (s.isDecoy) false else Vault.hasDecoy(ctx)
        if (s.isDecoy) wrongLogTimes = emptyList()
        scope.launch {
            entries = runCatching { s.list() }.getOrDefault(emptyList())
            entriesLoading = false
            // Recovery scan results are never silent.
            val report = s.lastRecoveryReport
            if (!report.isEmpty) status = report.describe()
        }
        runQuickHealth(s)
        // Fingerprint (Vault only, PIN fallback) is offered on
        // the unlock pad when enabled; profile PINs never get it.
    }

    fun lockNow(auto: Boolean = false, returnToHost: Boolean = false) {
        // Instant lock: zeroizes the key now; cache wipe is async.
        // An in-flight transfer is cancelled first so it cannot
        // complete into (or report over) the locked Vault; its
        // late status write lands in the Open-phase banner state,
        // which openSession clears, never on the PIN pad.
        cancelRequested.set(true)
        // A pending "hide original" explanation must roll back
        // exactly like its Cancel button, or locking here would
        // leave a Vault copy plus the visible original.
        var deferredLock: VaultSession? = null
        if (explainHide.isNotEmpty()) {
            explainHide = emptyList()
            val back = pendingHideEntries
            pendingHideEntries = emptyList()
            val s = session
            if (s != null && back.isNotEmpty()) {
                // UI locks instantly below; this session object
                // stays alive only until the rollback finishes,
                // then zeroizes — locking it first would make
                // rollback fail and leave two copies.
                deferredLock = s
                scope.launch {
                    try {
                        if (!rollbackEntries(s, back))
                            pinInfo = "Could not put a file " +
                                "back — it stays in the Vault " +
                                "and may still be visible " +
                                "outside. Check both."
                    } finally { s.lock() }
                }
            }
        }
        val wasBusy = busy
        clearVaultDialogs()
        if (session !== deferredLock) session?.lock()
        session = null
        entries = emptyList(); entriesLoading = false
        // Nothing typed/filtered survives a lock.
        legacyPin = false; vaultQuery = ""; newPin = ""
        newPinSubmitted = false; selectedFolder = null
        fingerprintBusy = false; thumbMap.clear()
        VaultOpenRequest.clearPending()
        endOp()
        status = null; pinStatus = null
        pinInfo = if (auto) "Locked after inactivity — " +
            "enter your PIN" else null
        // M6: Lock now ends the session and returns to the host.
        // Staying on the PIN pad only when there is no host, or
        // while a rollback/cancel still needs this composition's
        // scope alive to finish without leaving two copies.
        if (returnToHost && onBack != null &&
            deferredLock == null && !wasBusy) {
            phase = VaultPhase.Unlock
            onBack()
        } else {
            phase = VaultPhase.Unlock
        }
    }

    // M6 lock exit: fade to 0 scaling to .99 over 160ms
    // accelerate, then lock + return. Reduced: fade 120ms.
    val lockExit = remember { Animatable(1f) }
    fun lockWithExit() {
        scope.launch {
            if (reduced) lockExit.animateTo(0f,
                tween(120, easing = VaultEStandard))
            else lockExit.animateTo(0f,
                tween(vaultAnimMs(160), easing = VaultEAccelerate))
            lockNow(returnToHost = true)
            lockExit.snapTo(1f)
        }
    }

    // Auto-lock watcher (after lockNow so it shares the exact
    // same dialog-clearing, cancelling lock path as Lock now).
    // Immediately / On leave (<= 0) have no idle expiry; they
    // lock on leaving, below. Positive choices are idle-only
    // ON TOP of the always-on background lock. Busy work, our
    // own system hand-offs and a health check are not idleness.
    LaunchedEffect(phase, session, effectiveAutoLockMs,
        busy, externalHandoff, healthChecking) {
        if (phase != VaultPhase.Open) return@LaunchedEffect
        if (effectiveAutoLockMs <= 0) return@LaunchedEffect
        while (true) {
            delay(2_000)
            val s = session ?: break
            if (busy || externalHandoff || healthChecking) {
                s.touch(); continue }
            if (s.isLocked || s.isExpired(effectiveAutoLockMs)) {
                lockNow(auto = true)
                break
            }
        }
    }
    // Leave-the-app auto-lock: Immediately locks on pause;
    // EVERY choice locks on stop (background), positive idle
    // choices included. Our own system hand-offs (picker,
    // delete request, player) are guarded, never a lock.
    // externalHandoff/session are effect keys so the observer
    // never reads stale captures.
    val lifecycleOwner = androidx.lifecycle.compose
        .LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, phase, autoLockChoice,
        externalHandoff, session) {
        val observer = androidx.lifecycle.LifecycleEventObserver {
            _, event ->
            if (phase == VaultPhase.Open && !externalHandoff) {
                when {
                    event == androidx.lifecycle.Lifecycle.Event
                        .ON_PAUSE && autoLockChoice == 0L ->
                        lockNow(auto = true)
                    event == androidx.lifecycle.Lifecycle.Event
                        .ON_STOP -> lockNow(auto = true)
                    event == androidx.lifecycle.Lifecycle.Event
                        .ON_RESUME -> {
                        externalHandoff = false
                        session?.touch()
                    }
                }
            } else if (event == androidx.lifecycle.Lifecycle
                .Event.ON_RESUME) {
                externalHandoff = false
                session?.touch()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val deleteOriginalLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()) { res ->
        externalHandoff = false
        if (res.resultCode == Activity.RESULT_OK) {
            status = "Hidden in Vault — the file itself moved, no copy"
            VaultOpenRequest.librarySeq++
        } else {
            // Denied: put the file back. Never a silent
            // duplicate, and never claim it worked unchecked.
            val back = pendingHideEntries
            val s = session
            if (s != null && back.isNotEmpty()) {
                status = "Putting the file back…"
                scope.launch {
                    status = rollbackStatus(
                        rollbackEntries(s, back))
                    refresh()
                }
            } else status = rollbackStatus(true)
        }
        pendingOriginalDelete = emptyList()
        pendingHideEntries = emptyList()
    }
    fun hideOriginals(uris: List<Uri>, added: List<VaultEntry> = emptyList()) {
        pendingHideEntries = added
        if (uris.isEmpty()) return
        // MediaStore deletes run on Dispatchers.IO: doing them here
        // on the main thread froze the device (each delete can
        // block on the media provider / trigger a scan).
        scope.launch {
            val remainingIdx = withContext(Dispatchers.IO) {
                uris.indices.filter { i ->
                    val uri = uris[i]
                    val rows = try {
                        ctx.contentResolver.delete(uri, null, null)
                    } catch (e: RecoverableSecurityException) { -1 }
                      catch (e: Exception) { -1 }
                    if (rows > 0) false
                    else {
                        val e = added.getOrNull(i)
                        !(rows == 0 && e != null && e.moved &&
                            e.originalPath.isNotBlank() &&
                            !File(e.originalPath).exists())
                    }
                }
            }
            val remaining = remainingIdx.map { uris[it] }
            pendingHideEntries =
                remainingIdx.mapNotNull { added.getOrNull(it) }
            if (remaining.isEmpty()) {
                pendingHideEntries = emptyList()
                VaultOpenRequest.librarySeq++
                status = "Hidden in Vault — the file itself moved, no copy"
                return@launch
            }
            if (Build.VERSION.SDK_INT >= 30) {
                explainHide = remaining
                return@launch
            }
            val back = pendingHideEntries; pendingHideEntries = emptyList()
            val s = session
            val ok = if (s != null && back.isNotEmpty())
                rollbackEntries(s, back) else true
            refresh()
            status = if (ok) "Android would not hide it — " +
                "file put back, no copy kept."
            else rollbackStatus(false)
        }
    }
    // Transactional restore. On success the library MUST rescan at
    // once (librarySeq) — restore() already awaited the MediaStore
    // scan, so search finds the file immediately. On failure the
    // file stays in the Vault; when the exact place is unknown or
    // blocked, Download/SeB is offered as an explicit choice only.
    fun restoreEntry(entry: VaultEntry, fallback: Boolean) {
        val s = session ?: return
        s.touch()
        beginOp(entry.id)
        status = if (fallback) "Restoring to Download/SeB…"
            else "Restoring to original place…"
        scope.launch {
            runCatching { s.restore(entry,
                fallbackToDownloads = fallback,
                onProgress = onProgress, isCancelled = isCancelled) }
                .onSuccess {
                    status = "Restored to $it — Vault copy removed"
                    VaultOpenRequest.librarySeq++
                    // OEM scanners can lag the callback; rescan again
                    // shortly so the library/search cannot stay stale.
                    scope.launch {
                        delay(2_000); VaultOpenRequest.librarySeq++ }
                    refresh()
                }
                .onFailure {
                    val msg = it.message ?: "Restore failed"
                    if (!fallback && it is VaultRestoreException &&
                        it.canFallback) {
                        restoreFallback = entry to msg
                        status = msg
                    } else {
                        status = msg + " — file kept in Vault, " +
                            "tap Restore to retry"
                    }
                    refresh()
                }
            endOp()
        }
    }
    val addLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        externalHandoff = false
        val s = session
        if (uri != null && s != null) {
            beginOp()
            status = "Hiding…"
            scope.launch {
                runCatching { addAndVerify(s, uri) }
                    .onSuccess { status = "Hiding ${it.name}…"; refresh()
                        hideOriginals(listOf(uri), listOf(it)) }
                    .onFailure { status = it.message ?: "Could not add file" }
                endOp()
            }
        }
    }

    // File-menu "Add to Vault": hide the pending file once
    // unlocked. The request expires, and is cleared on lock,
    // on the all-files gate, and in the decoy (silently there:
    // a pending main-Vault file must never surface in decoy).
    LaunchedEffect(session) {
        val s = session ?: return@LaunchedEffect
        val uri = VaultOpenRequest.pendingUri
            ?: return@LaunchedEffect
        when {
            s.isDecoy -> VaultOpenRequest.clearPending()
            VaultOpenRequest.pendingExpired() -> {
                VaultOpenRequest.clearPending()
                status = "That Add request expired — tap " +
                    "Add file to pick the file again"
            }
            android.os.Build.VERSION.SDK_INT >= 30 &&
                !android.os.Environment
                    .isExternalStorageManager() -> {
                VaultOpenRequest.clearPending()
                gateWasPending = true
                showAllFilesGate = true
            }
            else -> {
                val title = VaultOpenRequest.pendingTitle
                VaultOpenRequest.clearPending()
                beginOp()
                status = "Hiding $title…"
                runCatching { addAndVerify(s, uri) }
                    .onSuccess { refresh()
                        hideOriginals(listOf(uri), listOf(it)) }
                    .onFailure {
                        status = it.message ?:
                            "Could not add file" }
                endOp()
            }
        }
    }
    fun addFromLibrary(items: List<VideoItem>) {
        val s = session ?: return
        if (items.isEmpty()) return
        showPicker = false
        s.touch()
        beginOp()
        scope.launch {
            var added = 0
            var failed = 0
            val movedUris = mutableListOf<Uri>()
            val addedEntries = mutableListOf<VaultEntry>()
            for ((index, item) in items.withIndex()) {
                if (cancelRequested.get()) break
                status = "Hiding ${item.title} (${index + 1}/${items.size})…"
                runCatching { addAndVerify(s, item.uri) }
                    .onSuccess { added++; movedUris += item.uri; addedEntries += it }
                    .onFailure {
                        if (it !is VaultCancelledException) failed++ }
            }
            status = when {
                failed == 0 -> "Added $added file(s) to the Vault"
                added == 0 -> "Could not add those files"
                else -> "Added $added file(s), $failed failed"
            }
            refresh()
            endOp()
            if (movedUris.isNotEmpty()) hideOriginals(movedUris, addedEntries)
        }
    }
    fun requestAdd() {
        if (busy) return
        session?.touch()
        if (android.os.Build.VERSION.SDK_INT >= 30 &&
            !android.os.Environment.isExternalStorageManager())
            showAllFilesGate = true
        else showPicker = true
    }
    fun openEntry(entry: VaultEntry) {
        val s = session ?: return
        s.touch()
        if (entry.size == 0L) {
            status = "${entry.name} is an empty file — " +
                "Restore or Delete it from the ⋯ menu"
            return
        }
        val route = vaultOpenRoute(entry.mime, entry.name,
            hasExternalOpener = onOpenFile != null)
        if (route == VaultOpenRoute.Unsupported) {
            // No host opener for this type: say so instead of
            // feeding it to the video player.
            status = "SeB can't open ${entry.name} inside " +
                "the Vault yet — Restore it to open it outside"
            return
        }
        beginOp(entry.id)
        status = if (entry.moved) "Opening…" else "Decrypting…"
        scope.launch {
            runCatching { s.decryptToCache(
                entry, onProgress, isCancelled) }
                .onSuccess { file ->
                    status = null
                    externalHandoff = true
                    if (route == VaultOpenRoute.Play)
                        onPlay(file, entry.name)
                    else onOpenFile?.invoke(
                        file, entry.name, entry.mime)
                }
                .onFailure {
                    status = it.message ?: "Could not open file"
                }
            endOp()
        }
    }
    fun runHealthCheck() {
        val s = session ?: return
        if (healthChecking) return
        if (busy) {
            menuOpen = false
            status = "Wait for the current file operation to finish"
            return
        }
        s.touch()
        healthChecking = true
        healthValue = "Checking"
        // M17: pulse glyph rotates once, 600ms linear.
        scope.launch {
            if (!reduced) {
                healthSpin.snapTo(0f)
                healthSpin.animateTo(360f, tween(600,
                    easing = androidx.compose.animation.core
                        .LinearEasing))
            }
        }
        scope.launch {
            runCatching { s.healthCheck(onProgress, isCancelled) }
                .onSuccess { report ->
                    healthDetail = report.describe()
                    val quick = healthChecks.count { !it.second }
                    val problems = quick +
                        report.missingNames.size +
                        report.integrityFailures.size +
                        report.orphanFiles + report.orphanBlobs
                    healthValue = when (problems) {
                        0 -> "All clear"
                        1 -> "1 problem"
                        else -> "$problems problems"
                    }
                }
                .onFailure {
                    healthDetail = it.message ?: "Health check failed"
                    healthValue = "1 problem"
                }
            healthChecking = false
            menuOpen = false
            if (session == s && phase == VaultPhase.Open)
                openSheet(VaultSheetKind.Health)
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val c = vaultCanvas(maxWidth, maxHeight)
        VaultBackdrop(c)
        Box(Modifier.fillMaxSize().graphicsLayer {
            alpha = lockExit.value
            if (!reduced) {
                val sc = 0.99f + 0.01f * lockExit.value
                scaleX = sc; scaleY = sc
            }
        }) {
        // Unlock is a full-screen state: it replaces the locked
        // layout instead of living inside the old padded column.
        if (phase == VaultPhase.Unlock && !legacyPin) {
            val act = ctx as? Activity
            val fingerprintReady = act != null &&
                VaultBiometric.isEnabled(act) &&
                VaultBiometric.isAvailable(act)
            NewVaultScreen(
                locked = true,
                items = emptyList(),
                pin = newPin,
                pinError = pinStatus ?: pinInfo,
                busy = busy || fingerprintBusy,
                motion = sebMotion,
                onBack = { if (!busy) onBack?.invoke() },
                onPin = { newPin = it },
                onSubmitPin = {
                    if (!busy && Vault.isValidPin(newPin)) {
                        val pin = newPin
                        newPinSubmitted = true
                        busy = true
                        pinStatus = null; pinInfo = null
                        scope.launch {
                            runCatching { Vault.unlock(ctx, pin) }
                                .onSuccess {
                                    newPin = ""
                                    openSession(it)
                                }
                                .onFailure {
                                    pinStatus = when (it) {
                                        is VaultWrongPinException -> "Wrong PIN"
                                        else -> it.message ?: "Could not unlock"
                                    }
                                }
                            busy = false
                        }
                    }
                },
                onFingerprint = if (fingerprintReady) ({
                    if (!busy && !fingerprintBusy) {
                        fingerprintBusy = true
                        pinStatus = null; pinInfo = null
                        VaultBiometric.unlock(act!!,
                            onSession = {
                                fingerprintBusy = false
                                openSession(it) },
                            onError = {
                                fingerprintBusy = false
                                pinStatus = it })
                    }
                }) else null,
                onAdd = {}, onSearch = {}, onOpen = {}, onLock = {},
            )
            if (!busy && !fingerprintBusy) VaultTextButton(
                onClick = { legacyPin = true; newPin = "" },
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 16.dp, top = 16.dp)
                    .heightIn(min = 48.dp)) {
                SebLabel("My PIN is longer than 8 digits",
                    color = VaultBody, fontSize = 13.5.sp)
            }
        } else when (phase) {
            VaultPhase.Unlock -> {
                // Legacy (>8 digit) PIN: old pad in the old
                // column. Reachable only via the top-start
                // button on the full-screen Unlock sheet.
                VaultHeader(c, reduced, showCluster = false,
                    menuOpen = false, scrolled = false,
                    onBack = onBack?.let { back -> { if (!busy) back() } },
                    onLock = {}, onMenu = {})
                Column(
                    modifier = Modifier
                        .offset(x = c.x(40f), y = c.y(196f))
                        .width(c.d(640f))
                        .graphicsLayer {
                            alpha = phaseEnter.value
                            translationY = if (reduced) 0f else
                                (1f - phaseEnter.value) *
                                    c.d(8f).toPx()
                        },
                    horizontalAlignment =
                        Alignment.CenterHorizontally,
                ) {
                        VaultPinUnlock(
                            busy = busy,
                            status = pinStatus,
                            info = pinInfo,
                            onBiometric = { openSession(it) },
                            onBiometricError = {
                                pinStatus = it },
                            onUnlock = { pin ->
                                busy = true
                                pinStatus = null; pinInfo = null
                                scope.launch {
                                    runCatching {
                                        Vault.unlock(ctx, pin) }
                                        .onSuccess {
                                            openSession(it)
                                            if (pin.length >
                                                Vault.PIN_MAX_LENGTH) {
                                                legacyResetStatus = null
                                                showLegacyPinReset = true
                                            }
                                        }
                                        .onFailure {
                                            pinStatus = when (it) {
                                                is VaultWrongPinException ->
                                                    "Wrong PIN"
                                                else -> it.message ?:
                                                    "Could not unlock"
                                            }
                                        }
                                    busy = false
                                }
                            },
                        )
                }
            }
            VaultPhase.Setup -> {
                // Locked: header geometry only, no cluster, no
                // count, no file name (section 18).
                VaultHeader(c, reduced, showCluster = false,
                    menuOpen = false, scrolled = false,
                    onBack = onBack?.let { back -> { if (!busy) back() } },
                    onLock = {}, onMenu = {})
                Column(
                    modifier = Modifier
                        .offset(x = c.x(40f), y = c.y(196f))
                        .width(c.d(640f))
                        .graphicsLayer {
                            alpha = phaseEnter.value
                            translationY = if (reduced) 0f else
                                (1f - phaseEnter.value) *
                                    c.d(8f).toPx()
                        },
                    horizontalAlignment =
                        Alignment.CenterHorizontally,
                ) {
                    if (phase == VaultPhase.Setup) {
                        VaultPinSetup(
                            busy = busy,
                            status = pinStatus,
                            onCreate = { pin ->
                                busy = true
                                pinStatus = null; pinInfo = null
                                scope.launch {
                                    runCatching {
                                        Vault.setup(ctx, pin) }
                                        .onSuccess { openSession(it) }
                                        .onFailure {
                                            pinStatus = it.message ?:
                                                "Could not create vault" }
                                    busy = false
                                }
                            },
                        )

                    }
                }
            }

            VaultPhase.Open -> {
                val listState = rememberLazyListState()
                val scrolled = listState.firstVisibleItemIndex > 0 ||
                    listState.firstVisibleItemScrollOffset > 0
                if (showPicker) {
                    VaultLibraryPicker(
                        c = c, reduced = reduced,
                        library = library,
                        busy = busy,
                        onInteract = { session?.touch() },
                        onClose = { session?.touch()
                            showPicker = false },
                        onAddSelected = { addFromLibrary(it) },
                        onPickFromDevice = {
                            showPicker = false
                            session?.touch()
                            externalHandoff = true
                            addLauncher.launch(arrayOf("*/*"))
                        },
                    )
                } else {
                    // File list is NewVaultScreen's now. The old
                    // host still owns: picker/add, open/decrypt,
                    // row actions, overflow menu (change PIN,
                    // decoy setup, auto-lock, fingerprint,
                    // health), status/progress card and dialogs.
                    val shown = filterVaultEntries(
                        entries, vaultQuery, selectedFolder)
                    NewVaultScreen(
                        locked = false,
                        items = shown.map { e ->
                            SebVaultItem(
                                id = e.id,
                                name = e.name,
                                meta = vaultEntryMeta(e),
                                thumb = thumbMap[e.id],
                                folder = e.folder,
                                mime = e.mime,
                            )
                        },
                        pin = "", pinError = null,
                        busy = false,
                        motion = sebMotion,
                        onBack = { if (!busy) onBack?.invoke() },
                        onPin = {}, onSubmitPin = {},
                        onFingerprint = null,
                        onAdd = { requestAdd() },
                        onSearch = { session?.touch() },
                        onOpen = { item ->
                            entries.firstOrNull { it.id == item.id }
                                ?.let { if (!busy) openEntry(it) }
                        },
                        onLock = { lockWithExit() },
                        onMenu = { session?.touch()
                            menuOpen = !menuOpen },
                        onMore = { item ->
                            entries.firstOrNull { it.id == item.id }
                                ?.let {
                                    session?.touch()
                                    rowActionsFor = it
                                    openSheet(
                                        VaultSheetKind.RowActions)
                                }
                        },
                        loading = entriesLoading,
                        query = vaultQuery,
                        onQuery = { session?.touch()
                            vaultQuery = it },
                        folders = entries.map { it.folder }
                            .filter { it.isNotBlank() }
                            .distinct().sorted(),
                        selectedFolder = selectedFolder,
                        onFolder = { session?.touch()
                            selectedFolder = it },
                        onInteract = { session?.touch() },
                    )
                }
                // Transfer / status card: transient, above the
                // pinned button, never takes layout height.
                AnimatedVisibility(
                    visible = phase == VaultPhase.Open &&
                        (busy || status != null),
                    enter = fadeIn(tween(
                        if (reduced) 120 else vaultAnimMs(200),
                        easing = VaultEDecelerate)),
                    exit = fadeOut(tween(
                        if (reduced) 120 else vaultAnimMs(260),
                        easing = VaultEAccelerate)),
                    modifier = Modifier
                        .offset(x = c.x(40f), y = c.y(1196f))
                        .width(c.d(640f)),
                ) {
                    Column(Modifier.fillMaxWidth()
                        .shadow(elevation = c.d(18f),
                            shape = RoundedCornerShape(c.d(20f)),
                            ambientColor =
                                Color.Black.copy(alpha = 0.55f),
                            spotColor =
                                Color.Black.copy(alpha = 0.55f))
                        .clip(RoundedCornerShape(c.d(20f)))
                        .background(Brush.verticalGradient(
                            listOf(VaultMenuTop, VaultMenuBottom)))
                        .border(1.dp, VaultMenuBorder,
                            RoundedCornerShape(c.d(20f)))
                        .padding(horizontal = c.d(28f),
                            vertical = c.d(22f))) {
                        Row(verticalAlignment =
                            Alignment.CenterVertically) {
                            if (busy) {
                                SebLoading(size = c.d(34f),
                                    color = VaultAccent)
                                Spacer(Modifier.width(c.d(18f)))
                            } else {
                                Icon(Icons.Outlined.Shield, null,
                                    tint = VaultAccent.copy(
                                        alpha = 0.78f),
                                    modifier = Modifier
                                        .size(c.d(30f)))
                                Spacer(Modifier.width(c.d(16f)))
                            }
                            VaultText(
                                (status ?: progress?.label
                                    ?: "Working…") +
                                    (progress?.percent?.let {
                                        "  $it%" } ?: ""),
                                c, 25f, lineHeightEm = 1.35f,
                                color = VaultLabel, maxLines = 3,
                                modifier = Modifier.weight(1f))
                            if (busy && cancellable) {
                                VaultTextButton(onClick = {
                                    cancelRequested.set(true)
                                    cancelUi = true
                                    status = "Cancelling…"
                                }, enabled = !cancelUi) {
                                    SebLabel(
                                        if (cancelUi) "Cancelling…"
                                        else "Cancel",
                                        color = VaultAccent,
                                        fontSize = 14.sp)
                                }
                            } else if (!busy) {
                                Box(contentAlignment =
                                    Alignment.Center,
                                    modifier = Modifier
                                        .size(c.d(68f))
                                        .semantics {
                                            contentDescription =
                                                "Dismiss message"
                                            role = Role.Button
                                        }
                                        .clickable(
                                            interactionSource =
                                                remember {
                                                    MutableInteractionSource() },
                                            indication = null) {
                                            status = null }) {
                                    Icon(Icons.Outlined.Close, null,
                                        tint = VaultBody,
                                        modifier = Modifier
                                            .size(c.d(26f)))
                                }
                            }
                        }
                        val frac = progress?.fraction
                        if (busy && frac != null) {
                            val animatedFrac by animateFloatAsState(
                                targetValue = frac,
                                animationSpec = tween(
                                    vaultAnimMs(260),
                                    easing = VaultEStandard),
                                label = "vaultProgress")
                            Spacer(Modifier.height(c.d(18f)))
                            LinearProgressIndicator(
                                progress = { animatedFrac },
                                color = VaultAccent,
                                trackColor = VaultBgBottom,
                                modifier = Modifier.fillMaxWidth()
                                    .height(c.d(6f))
                                    .clip(RoundedCornerShape(
                                        c.d(999f))))
                        }
                    }
                }
                // The five settings, only here (section 10).
                // Lock now is deliberately not in the menu.
                VaultOverflowMenu(c, reduced, open = menuOpen,
                    onClose = { menuOpen = false },
                    items = listOf(
                        VaultMenuItem("Change PIN", "4 to 8 digits",
                            Icons.Outlined.Lock) {
                            menuOpen = false
                            session?.touch()
                            if (busy) status =
                                "Wait for the current file " +
                                    "operation to finish"
                            else showChangePin = true
                        },
                        VaultMenuItem("Auto-lock",
                            vaultAutoLockValue(autoLockChoice),
                            Icons.Outlined.Timer) {
                            menuOpen = false
                            session?.touch()
                            openSheet(VaultSheetKind.AutoLock)
                        },
                        VaultMenuItem("Decoy PIN",
                            if (hasDecoy &&
                                session?.isDecoy != true)
                                "On" else "Off",
                            Icons.Outlined.VisibilityOff) {
                            menuOpen = false
                            session?.touch()
                            if (session?.isDecoy == true)
                                status = "Decoy PIN setup is " +
                                    "unavailable right now"
                            else if (hasDecoy) status =
                                "Decoy PIN is already set"
                            else if (busy) status =
                                "Wait for the current file " +
                                    "operation to finish"
                            else showDecoySetup = true
                        },
                        VaultMenuItem("Wrong-PIN log",
                            if (session?.isDecoy == true ||
                                wrongLogTimes.isEmpty()) "None yet"
                            else if (wrongLogTimes.size == 1)
                                "1 attempt"
                            else "${wrongLogTimes.size} attempts",
                            Icons.Outlined.History) {
                            menuOpen = false
                            session?.touch()
                            scope.launch {
                                wrongLogTimes =
                                    if (session?.isDecoy == true)
                                        emptyList()
                                    else Vault
                                        .intruderAttempts(ctx)
                                openSheet(VaultSheetKind.WrongLog)
                            }
                        },
                        VaultMenuItem("Fingerprint",
                            if (session?.isDecoy != true &&
                                VaultBiometric.isEnabled(ctx))
                                "On" else "Off",
                            Icons.Outlined.Lock) {
                            menuOpen = false
                            session?.touch()
                            val act = ctx as? Activity
                            val sess = session
                            if (sess?.isDecoy == true) {
                                // Never disable (or reveal) the
                                // main Vault's fingerprint here.
                                status = "Fingerprint is " +
                                    "unavailable right now"
                            } else if (VaultBiometric
                                .isEnabled(ctx)) {
                                VaultBiometric.disable(ctx)
                                status = "Fingerprint off"
                            } else if (act != null &&
                                sess != null) {
                                VaultBiometric.enable(act, sess) {
                                    _, msg -> status = msg }
                            } else status =
                                "Open the Vault first"
                        },
                        VaultMenuItem("Health check", healthValue,
                            Icons.Outlined.GraphicEq,
                            iconRotation = healthSpin.value) {
                            // M17: stays open while checking,
                            // then the detail sheet opens.
                            runHealthCheck()
                        },
                    ))
                // Section 11 sheets.
                when (sheetKind) {
                    VaultSheetKind.AutoLock -> VaultBottomSheet(
                        c, reduced, open = sheetOpen,
                        title = "Auto-lock",
                        onClose = { closeSheet() }) {
                        listOf(
                            0L to "Immediately",
                            -1L to "When you leave the app",
                            30_000L to "After 30 seconds idle",
                            60_000L to "After 1 minute idle",
                            2 * 60_000L to "After 2 minutes idle",
                            5 * 60_000L to "After 5 minutes idle",
                            15 * 60_000L to
                                "After 15 minutes idle",
                        ).forEach { (ms, label) ->
                            VaultSheetRow(c, label,
                                sublabel = if (ms > 0)
                                    "Also locks when you " +
                                        "leave the app" else null,
                                icon = Icons.Outlined.Timer,
                                checked = autoLockChoice == ms) {
                                autoLockChoice = ms
                                session?.touch()
                                scope.launch {
                                    runCatching {
                                        Vault.setAutoLockMs(ctx, ms) }
                                }
                                closeSheet()
                            }
                        }
                    }
                    VaultSheetKind.WrongLog -> VaultBottomSheet(
                        c, reduced, open = sheetOpen,
                        title = "Wrong-PIN log",
                        onClose = { closeSheet() }) {
                        if (wrongLogTimes.isEmpty()) {
                            VaultText("No attempts", c, 25f,
                                color = VaultBody)
                        } else {
                            wrongLogTimes.asReversed()
                                .forEach { t ->
                                    VaultSheetRow(c,
                                        SimpleDateFormat(
                                            "d MMM yyyy, HH:mm",
                                            Locale.getDefault())
                                            .format(Date(t)),
                                        value = "Wrong PIN",
                                        icon = Icons.Outlined.History,
                                        enabled = false) {}
                                }
                        }
                        Spacer(Modifier.height(c.d(16f)))
                        VaultText(
                            "Entries are never deleted.", c, 22f,
                            color = VaultMuted)
                    }
                    VaultSheetKind.Health -> VaultBottomSheet(
                        c, reduced, open = sheetOpen,
                        title = "Health check",
                        onClose = { closeSheet() }) {
                        healthChecks.forEach { (label, ok) ->
                            VaultSheetRow(c, label,
                                icon = if (ok)
                                    Icons.Outlined.CheckCircle
                                    else Icons.Outlined.ErrorOutline,
                                value = if (ok) "All clear"
                                    else "Problem",
                                enabled = false) {}
                        }
                        healthDetail?.let { detail ->
                            Spacer(Modifier.height(c.d(20f)))
                            VaultText(detail, c, 24f,
                                lineHeightEm = 1.5f,
                                color = VaultBody, maxLines = 12)
                        }
                    }
                    VaultSheetKind.RowActions -> {
                        val entry = rowActionsFor
                        if (entry != null) VaultBottomSheet(
                            c, reduced, open = sheetOpen,
                            title = entry.name,
                            onClose = { closeSheet() }) {
                            val restorePlace = entry.originalPath
                                .substringBeforeLast('/', "")
                                .substringAfter(
                                    "/storage/emulated/0/", "")
                                .ifBlank {
                                    entry.originalRelPath.trim('/') }
                            VaultSheetRow(c, "Restore",
                                sublabel = if (restorePlace
                                    .isNotBlank())
                                    "Back to $restorePlace/"
                                    else "Original place unknown — " +
                                        "Restore asks first",
                                icon = Icons.Outlined.IosShare,
                                enabled = !busy) {
                                closeSheet()
                                restoreEntry(entry, fallback = false)
                            }
                            VaultSheetRow(c, "Folder",
                                sublabel = entry.folder
                                    .ifBlank { "Unfiled" },
                                icon = Icons.Outlined.Folder,
                                enabled = !busy) {
                                closeSheet()
                                session?.touch()
                                folderFor = entry
                            }
                            VaultSheetRow(c, "Delete",
                                sublabel = "Overwritten, then " +
                                    "deleted. This cannot be undone.",
                                icon = Icons.Outlined.Delete,
                                enabled = !busy) {
                                closeSheet()
                                session?.touch()
                                pendingDelete = entry
                            }
                        }
                    }
                    null -> Unit
                }
            }
        }
        }
    }

    if (showAllFilesGate) {
        AlertDialog(
            onDismissRequest = {
                showAllFilesGate = false
                if (gateWasPending) {
                    gateWasPending = false
                    status = "Add cancelled — tap Add file " +
                        "to pick the file again"
                }
            },
            containerColor = VaultMenuBottom,
            shape = RoundedCornerShape(24.dp),
            title = { Text("One-time permission", color = Color.White,
                fontSize = 18.sp, lineHeight = 23.sp,
                fontWeight = FontWeight.SemiBold) },
            text = { Text("To move the file itself into the Vault — " +
                "no copy, no Android delete dialog every time — SeB " +
                "needs one-time \u201Call files access\u201D. Android " +
                "forces the delete dialog for apps without it. " +
                "Grant it once and hiding is silent from then " +
                "on — or continue without it and Android may " +
                "ask Allow each time.",
                color = VaultBody, fontSize = 14.sp,
                lineHeight = 20.sp) },
            confirmButton = { VaultTextButton(onClick = {
                showAllFilesGate = false
                externalHandoff = true
                runCatching {
                    ctx.startActivity(android.content.Intent(
                        android.provider.Settings
                            .ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + ctx.packageName)))
                }.onFailure {
                    runCatching { ctx.startActivity(android.content.Intent(
                        android.provider.Settings
                            .ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                }
                status = "Grant all-files access, come back, tap Add file."
            }) { SebLabel("Grant once", color = VaultAccent, fontSize = 14.sp) } },
            dismissButton = { VaultTextButton(onClick = {
                // Add works without all-files access: straight
                // to the picker; hiding then goes through
                // Android's Allow dialog instead.
                showAllFilesGate = false
                gateWasPending = false
                session?.touch()
                status = "Continuing without all-files " +
                    "access — Android may ask Allow to hide " +
                    "the original"
                if (session != null) showPicker = true
            }) { SebLabel("Continue without it",
                color = VaultBody, fontSize = 14.sp) } })
    }
    if (explainHide.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { explainHide = emptyList()
                val back = pendingHideEntries
                pendingHideEntries = emptyList()
                val s = session
                if (s != null && back.isNotEmpty()) {
                    status = "Putting the file back…"
                    scope.launch {
                        status = rollbackStatus(
                            rollbackEntries(s, back))
                        refresh()
                    }
                } else status = rollbackStatus(true) },
            containerColor = VaultMenuBottom,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Hide in Vault", color = Color.White,
                fontSize = 18.sp, lineHeight = 23.sp,
                fontWeight = FontWeight.SemiBold) },
            text = { Text("The file itself moves into the Vault — no copy. " +
                "Android will ask Allow once to remove it from the gallery; " +
                "restore brings it back to the same place.",
                color = VaultBody, fontSize = 14.sp,
                lineHeight = 20.sp) },
            confirmButton = { VaultTextButton(onClick = {
                val remaining = explainHide; explainHide = emptyList()
                runCatching {
                    val pi = MediaStore.createDeleteRequest(ctx.contentResolver, remaining)
                    pendingOriginalDelete = remaining
                    externalHandoff = true
                    deleteOriginalLauncher.launch(
                        IntentSenderRequest.Builder(pi.intentSender).build())
                }.onFailure {
                    val back = pendingHideEntries
                    pendingHideEntries = emptyList()
                    val s = session
                    if (s != null && back.isNotEmpty()) {
                        status = "Putting the file back…"
                        scope.launch {
                            status = if (rollbackEntries(s, back))
                                "Android would not hide it — " +
                                    "file put back."
                            else rollbackStatus(false)
                            refresh()
                        }
                    } else status =
                        "Android would not hide it — file put back."
                }
            }) { SebLabel("Hide it", color = VaultAccent, fontSize = 14.sp) } },
            dismissButton = { VaultTextButton(onClick = { explainHide = emptyList()
                val back = pendingHideEntries
                pendingHideEntries = emptyList()
                val s = session
                if (s != null && back.isNotEmpty()) {
                    status = "Putting the file back…"
                    scope.launch {
                        status = rollbackStatus(
                            rollbackEntries(s, back))
                        refresh()
                    }
                } else status = rollbackStatus(true) }) {
                SebLabel("Cancel", color = VaultBody, fontSize = 14.sp) } }
        )
    }
    // Restore fallback: explicit choice only, never silent. The
    // file stays in the Vault unless the user picks Download/SeB.
    restoreFallback?.let { (entry, reason) ->
        AlertDialog(
            onDismissRequest = { restoreFallback = null },
            containerColor = VaultMenuBottom,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Restore ${entry.name}?", color = Color.White,
                fontSize = 18.sp, lineHeight = 23.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Text(
                    reason + "\n\nRestore it to Download/SeB instead? " +
                        "Nothing is overwritten, and the Vault copy is " +
                        "removed only after the restored file verifies.",
                    color = VaultBody, fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            },
            confirmButton = {
                VaultTextButton(onClick = {
                    restoreFallback = null
                    restoreEntry(entry, fallback = true)
                }) { SebLabel("Restore to Download/SeB", color = VaultAccent, fontSize = 14.sp) }
            },
            dismissButton = {
                VaultTextButton(onClick = { restoreFallback = null }) {
                    SebLabel("Keep in Vault", color = VaultBody, fontSize = 14.sp)
                }
            },
        )
    }
    // Delete confirmation
    pendingDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = VaultMenuBottom,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Delete from Vault?", color = Color.White,
                fontSize = 18.sp, lineHeight = 23.sp,
                fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "\"${entry.name}\" will be overwritten, then " +
                        "deleted. This cannot be undone. Overwriting " +
                        "is best-effort on flash storage.",
                    color = VaultBody, fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            },
            confirmButton = {
                VaultTextButton(onClick = {
                    pendingDelete = null
                    val s = session ?: return@VaultTextButton
                    beginOp(entry.id, canCancel = false)
                    status = "Erasing ${entry.name}…"
                    scope.launch {
                        runCatching { s.delete(entry, onProgress) }
                            .onSuccess { status = "Deleted ${entry.name}"; refresh() }
                            .onFailure { status = it.message ?: "Delete failed" }
                        endOp()
                    }
                }) { SebLabel("Delete", color = VaultAccent, fontSize = 14.sp) }
            },
            dismissButton = {
                VaultTextButton(onClick = { pendingDelete = null }) {
                    SebLabel("Cancel", color = VaultBody, fontSize = 14.sp)
                }
            },
        )
    }

    folderFor?.let { entry ->
        var newFolder by remember(entry.id) {
            mutableStateOf(entry.folder) }
        val existing = remember(entries) {
            entries.map { it.folder }.filter { it.isNotBlank() }
                .distinct().sorted() }
        AlertDialog(
            onDismissRequest = { folderFor = null },
            containerColor = VaultMenuBottom,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Folder for ${entry.name}",
                color = Color.White, fontSize = 18.sp,
                lineHeight = 23.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 2,
                overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    existing.forEach { f ->
                        VaultTextButton(
                            onClick = { newFolder = f },
                            modifier = Modifier.fillMaxWidth()) {
                            SebLabel(f,
                                color = if (newFolder == f)
                                    VaultAccent else VaultBody,
                                fontSize = 14.sp)
                        }
                    }
                    if (existing.isNotEmpty())
                        Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = newFolder,
                        onValueChange = { newFolder = it },
                        placeholder = {
                            Text("New folder name (empty = unfiled)",
                                color = VaultBody, maxLines = 1,
                                overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedContainerColor = VaultRowFill,
                            unfocusedContainerColor = VaultRowFill,
                            focusedBorderColor = VaultAccent,
                            unfocusedBorderColor = VaultRowBorder,
                            cursorColor = VaultAccent),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                            .heightIn(min = 52.dp))
                }
            },
            confirmButton = {
                VaultTextButton(onClick = {
                    val target = sanitizeVaultFolder(newFolder)
                    folderFor = null
                    val s = session ?: return@VaultTextButton
                    scope.launch {
                        runCatching { s.setFolder(entry, target) }
                            .onSuccess {
                                status = if (target.isBlank())
                                    "Removed from folder"
                                else "Moved to folder $target"
                                refresh() }
                            .onFailure {
                                status = it.message ?:
                                    "Could not set folder" }
                    }
                }) { SebLabel("Save", color = VaultAccent, fontSize = 14.sp) }
            },
            dismissButton = {
                VaultTextButton(onClick = { folderFor = null }) {
                    SebLabel("Cancel", color = VaultBody, fontSize = 14.sp)
                }
            })
    }

    if (showChangePin) {
        // Section 11: current PIN first, then the new PIN twice.
        VaultPinDialog(
            title = "Change PIN",
            body = "Enter your current PIN, then choose a new " +
                "PIN of 4 to 8 digits. Only the PIN changes. " +
                "Moved files stay in hidden app storage; older " +
                "encrypted items stay encrypted.",
            onVerifyCurrent = { pin ->
                session?.verifyOwnPin(pin) ?: false },
            onDismiss = { showChangePin = false },
            onConfirm = { newPin ->
                showChangePin = false
                val s = session ?: return@VaultPinDialog
                busy = true
                scope.launch {
                    runCatching { s.changePin(newPin) }
                        .onSuccess { status = "PIN changed" }
                        .onFailure { status = it.message ?: "Could not change PIN" }
                    busy = false
                }
            },
        )
    }

    if (showLegacyPinReset) {
        // Old longer-than-8 PIN just unlocked the Vault: offer a
        // reset into 4-8 digits. Skipping keeps the old PIN
        // working (legacy mode) and prompts again next unlock.
        VaultPinDialog(
            title = "Set a new PIN (4-8 digits)",
            body = "Vault PINs are now 4 to 8 digits. Your old " +
                "PIN still worked — set a new PIN now, or keep " +
                "the old PIN for now.",
            dismissLabel = "Keep old PIN for now",
            busy = busy,
            status = legacyResetStatus,
            onDismiss = { showLegacyPinReset = false
                legacyResetStatus = null },
            onConfirm = { newPin ->
                val sess = session ?: return@VaultPinDialog
                busy = true
                legacyResetStatus = null
                scope.launch {
                    runCatching { sess.changePin(newPin) }
                        .onSuccess {
                            showLegacyPinReset = false
                            status = "PIN changed"
                        }
                        .onFailure {
                            legacyResetStatus = it.message ?:
                                "Could not change PIN"
                        }
                    busy = false
                }
            },
        )
    }

    if (showDecoySetup) {
        VaultPinDialog(
            title = "Decoy PIN",
            body = "This PIN opens a separate, empty vault. " +
                "Choose 4 to 8 digits, different from your " +
                "main PIN.",
            onDismiss = { showDecoySetup = false },
            onConfirm = { decoyPin ->
                showDecoySetup = false
                busy = true
                scope.launch {
                    runCatching { Vault.setupDecoy(ctx, decoyPin) }
                        .onSuccess { decoy ->
                            decoy.lockKeepingCache() // stay in main vault; decoy is for later
                            hasDecoy = true
                            status = "Decoy PIN set"
                        }
                        .onFailure { status = it.message ?: "Could not set decoy PIN" }
                    busy = false
                }
            },
        )
    }
}

/** Zeroize the key but leave any decrypted playback cache file in place. */
private fun VaultSession.lockKeepingCache() = lockInternal(wipeCache = false)

// ---------------------------------------------------------------------------
// PIN pad UI (Vault PIN 4-8 digits v2.7.0; crypto above is untouched)
// ---------------------------------------------------------------------------

/**
 * Modern PIN entry: dynamic dots + numeric keypad, shake on error.
 *
 * v2.7.0 (Shehab: Vault PIN up to 8 digits, user PIN stays 4):
 * 4-8 digits everywhere in the Vault — setup, unlock, change and
 * decoy. Dots start at 4 and grow per extra digit; the
 * Confirm/Unlock button enables at 4 digits (so an existing
 * 4-digit PIN works by tapping Unlock) and the pad auto-submits
 * on the 8th digit. Fingerprint (Vault only, when enabled)
 * sits in the empty pad slot; the PIN is always the fallback.
 * Profile PINs never get fingerprint.
 * The only exception is [legacy] mode for a Vault PIN longer
 * than 8 digits set by an older build: its length is unknown so
 * it can't auto-submit; it gets growing dots and one explicit
 * "Unlock with old PIN" button, and a successful legacy unlock
 * offers a reset into 4-8 digits. Nobody is ever locked out.
 */
@Composable
private fun VaultPinPad(
    title: String,
    subtitle: String?,
    pin: String,
    onPinChange: (String) -> Unit,
    busy: Boolean,
    error: String?,
    shakeKey: Int,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    keySize: Dp = 68.dp,
    hint: String? = null,
    legacy: Boolean = false,
    submitLabel: String = "Unlock",
    // Compact card on the full-screen pad; the PIN dialog already
    // provides the card, so it passes false (no nested cards).
    inCard: Boolean = true,
    onFingerprint: (() -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    val shakeX = remember { Animatable(0f) }
    var dotFlash by remember { mutableStateOf(false) }
    val shakePx = with(androidx.compose.ui.platform
        .LocalDensity.current) { 6.dp.toPx() }
    LaunchedEffect(shakeKey) {
        if (shakeKey > 0) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            dotFlash = true
            if (Settings.animations) {
                for (target in listOf(-1f, 1f, -0.66f, 0.66f,
                    -0.33f, 0f)) {
                    shakeX.animateTo(target * shakePx,
                        tween(durationMillis = 53,
                            easing = VaultEStandard))
                }
            }
            delay(200)
            dotFlash = false
        }
    }
    // Enter settle: rise + soften in, alpha never near 0 so the
    // pad is never a blank frame. Keyed on title/legacy so the
    // enter->confirm stage change (and old-PIN toggle) visibly
    // settles too, from a shallower offset than first entry.
    val enter = remember { Animatable(0f) }
    var enterSeen by remember { mutableStateOf(false) }
    LaunchedEffect(title, legacy) {
        if (Settings.animations) {
            enter.snapTo(if (enterSeen) 0.45f else 0f)
            enterSeen = true
            enter.animateTo(1f,
                tween(durationMillis = vaultAnimMs(360),
                    easing = androidx.compose.animation.core
                        .FastOutSlowInEasing))
        } else enter.snapTo(1f)
    }
    // Auto-submit on the 8th digit (brief beat so the last dot
    // visibly fills). Deleting before the beat cancels it.
    LaunchedEffect(pin, legacy) {
        if (!legacy && Vault.shouldAutoSubmitPin(pin) && !busy) {
            kotlinx.coroutines.delay(
                if (Settings.animations) 170L else 0L)
            onSubmit()
        }
    }
    // One page, no scroll: compact mode shrinks
    // medallion/keys/spacers (keys stay >= 52dp) so setup,
    // legacy unlock and the PIN dialog fit short windows.
    val pinScreenH = androidx.compose.ui.platform
        .LocalConfiguration.current.screenHeightDp
    val pinCompact = pinScreenH < 720
    val effKeySize = when {
        pinScreenH < 500 -> minOf(keySize, 44.dp)
        pinCompact -> minOf(keySize, 52.dp)
        else -> minOf(keySize, 64.dp)
    } // 3*64+2*14=220dp fits, no overlap
    val canSubmit = !busy &&
        if (legacy) pin.isNotEmpty() else Vault.canSubmitPin(pin)
    val medallionScale by animateFloatAsState(
        targetValue = if (canSubmit && Settings.animations)
            1.05f else 1f,
        animationSpec = tween(durationMillis = vaultAnimMs(220)),
        label = "vaultMedallion")
    val submitColor by animateColorAsState(
        targetValue = if (canSubmit) VaultAccent else VaultCardSurface,
        animationSpec = tween(
            durationMillis = vaultAnimMs(220)),
        label = "vaultSubmit")

    Column(
        modifier = modifier.fillMaxWidth()
            .graphicsLayer {
                alpha = 0.97f + 0.03f * enter.value
                translationY = (1f - enter.value) * 12.dp.toPx()
            }
            .then(
                if (inCard) Modifier
                    .clip(RoundedCornerShape(26.dp))
                    .background(VaultRowFill)
                    .border(1.dp, VaultHairline,
                        RoundedCornerShape(26.dp))
                    .padding(horizontal = 18.dp,
                        vertical = if (pinCompact) 12.dp else 20.dp)
                else Modifier.padding(horizontal = 4.dp)
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Lock medallion: true circle (size + aspectRatio), double
        // gold ring, opaque gradient core, NO shadow layer — the
        // shadow+graphicsLayer combo rendered as a clipped
        // octagon on weak GPUs. Lock stays put while verifying;
        // the S + "Checking…" live on the submit button below.
        Box(contentAlignment = Alignment.Center,
            modifier = Modifier.size(if (pinCompact) 48.dp else 76.dp).aspectRatio(1f)
                .graphicsLayer {
                    scaleX = medallionScale; scaleY = medallionScale }
                .clip(CircleShape)
                .background(VaultAccentSoft)
                .border(1.dp, VaultAccent.copy(alpha = 0.32f),
                    CircleShape)) {
            Box(contentAlignment = Alignment.Center,
                modifier = Modifier.size(if (pinCompact) 38.dp else 60.dp).aspectRatio(1f)
                    .clip(CircleShape)
                    .border(1.dp, VaultBorderAccent, CircleShape)) {
                Icon(Icons.Outlined.Lock, null, tint = VaultAccent,
                    modifier = Modifier.size(if (pinCompact) 20.dp else 28.dp))
            }
        }
        Spacer(Modifier.height(if (pinCompact) 8.dp else 14.dp))
        Text(
            title, color = Color.White, fontSize = 22.sp,
            lineHeight = 28.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        if (subtitle != null) {
            Spacer(Modifier.height(6.dp))
            // Full text, wrapped, never ellipsised (same rule as
            // the hint above). minLines keeps the pad from jumping
            // between the short confirm line and this one.
            Text(
                subtitle, color = VaultBody, fontSize = 13.5.sp,
                lineHeight = 19.sp,
                textAlign = TextAlign.Center,
                minLines = if (pinCompact) 1 else 2,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
        Spacer(Modifier.height(if (pinCompact) 10.dp else 18.dp))

        // Dynamic dots in a quiet pill: 4 at rest, growing to 8
        // (legacy grows past 8). Empty dots stay clearly visible
        // (light charcoal fill + gold ring, near-full size — the
        // old near-black empties vanished on the card). Past 8
        // dots the size/spacing shrink smoothly so 16 legacy dots
        // still fit a 320dp screen. Pop + color as they fill,
        // shake together on a wrong PIN.
        val dotCount = vaultPinDotCount(pin.length, legacy)
        val dotSize by animateDpAsState(
            targetValue = if (dotCount > 8) 9.dp else 14.dp,
            animationSpec = tween(durationMillis = vaultAnimMs(180)),
            label = "pinDotSize")
        val dotSpacing by animateDpAsState(
            targetValue = if (dotCount > 8) 6.dp else 11.dp,
            animationSpec = tween(durationMillis = vaultAnimMs(180)),
            label = "pinDotSpacing")
        Row(
            horizontalArrangement = Arrangement.spacedBy(dotSpacing),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .offset { IntOffset(shakeX.value.toInt(), 0) }
                .clip(RoundedCornerShape(999.dp))
                .background(Brush.verticalGradient(
                    listOf(VaultSurfaceMid, VaultSurfaceBottom)))
                .border(1.dp, VaultBorderAccent, RoundedCornerShape(999.dp))
                // Fixed height: shrinking dots past 8 used
                // to shrink the pill and shift the pad up.
                .height(36.dp)
                .padding(
                    horizontal = if (dotCount > 8) 16.dp else 18.dp),
        ) {
            repeat(dotCount) { index ->
                val filled = index < pin.length
                val scale by animateFloatAsState(
                    targetValue = if (filled) 1f else 0.78f,
                    animationSpec = tween(
                        durationMillis = vaultAnimMs(150)),
                    label = "pinDot",
                )
                val dotColor by animateColorAsState(
                    targetValue = if (dotFlash) VaultError
                        else if (filled) VaultAccent else VaultKeyTop,
                    animationSpec = tween(
                        durationMillis = vaultAnimMs(150)),
                    label = "pinDotColor",
                )
                Box(
                    modifier = Modifier
                        .size(dotSize).aspectRatio(1f)
                        .graphicsLayer { scaleX = scale; scaleY = scale }
                        .clip(CircleShape)
                        .background(dotColor)
                        .border(1.5.dp,
                            if (dotFlash) VaultError
                            else if (filled) VaultAccent
                            else VaultAccent.copy(alpha = 0.55f),
                            CircleShape),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        // Reserve the line so the pad never jumps when a hint/error
        // appears; long hints wrap to 2 lines instead of clipping.
        // Reserve BOTH hint lines (font-scale aware): a
        // 2-line hint/error used to grow the box and jump
        // the keypad down.
        Box(modifier = Modifier.heightIn(min =
                (36f * androidx.compose.ui.platform
                    .LocalDensity.current.fontScale
                    .coerceIn(1f, 1.6f)).dp)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center) {
            val defaultHint = when {
                legacy -> "Tap $submitLabel when you are done."
                pin.length < Vault.PIN_MIN_LENGTH ->
                    "4 to 8 digits"
                pin.length < Vault.PIN_MAX_LENGTH ->
                    "Tap $submitLabel, or keep typing (up to 8)"
                else -> null
            }
            // Never truncate: a clipped warning is a warning the
            // user was not allowed to read (Shehab 2026-12-16).
            // The box reserves its minimum and grows to fit; the
            // pad below moves down instead of the text being cut.
            when {
                busy -> Unit // S + "Checking…" on the button below
                error != null -> Text(error,
                    color = VaultDanger, fontSize = 13.sp,
                    lineHeight = 17.sp,
                    textAlign = TextAlign.Center)
                hint != null -> Text(hint, color = VaultBody,
                    fontSize = 13.sp, lineHeight = 17.sp,
                    textAlign = TextAlign.Center)
                defaultHint != null -> Text(defaultHint,
                    color = VaultBody, fontSize = 13.sp,
                    lineHeight = 17.sp,
                    textAlign = TextAlign.Center)
            }
        }
        Spacer(Modifier.height(12.dp))

        // A clean numeric pad: the phone-keypad letters under the
        // digits are gone for good (Shehab 2026-12-16). This is a
        // PIN, not a dialler.
        val rows = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf("", "0", "⌫"),
        )
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                row.forEach { key ->
                    when {
                        // Empty bottom-left slot: fingerprint
                        // key (Vault unlock only, same circle
                        // size/balance as every other key).
                        key.isEmpty() -> if (onFingerprint != null)
                            VaultPinKey(
                                label = "", subLabel = null,
                                size = effKeySize, enabled = !busy,
                                contentColor = VaultAccent,
                                icon = Icons.Outlined.Fingerprint,
                                description = "Use fingerprint",
                            ) { onFingerprint() }
                        else Spacer(Modifier.size(effKeySize)
                            .aspectRatio(1f))
                        key == "⌫" -> VaultPinKey(
                            label = key, subLabel = null, size = effKeySize,
                            enabled = !busy && pin.isNotEmpty(),
                            contentColor = VaultBody,
                            icon = Icons.Outlined.Backspace,
                            description = "Delete digit",
                        ) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onPinChange(pin.dropLast(1))
                        }
                        else -> VaultPinKey(
                            label = key, subLabel = null,
                            size = effKeySize,
                            description = "Digit $key",
                            // Stay lit at max length; the click
                            // guard below caps entry at 8 (32 legacy).
                            enabled = !busy,
                            contentColor = Color.White,
                        ) {
                            val maxLen = if (legacy) 32
                                else Vault.PIN_MAX_LENGTH
                            if (pin.length < maxLen) {
                                haptics.performHapticFeedback(
                                    HapticFeedbackType.TextHandleMove)
                                onPinChange(pin + key)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(if (pinCompact) 7.dp else 10.dp))
        }

        // Confirm/Unlock: enabled from 4 digits; at 8 the pad
        // auto-submits, so this is for 4-7 digit PINs (and the
        // legacy old-PIN path).
        Spacer(Modifier.height(2.dp))
        Button(
            onClick = onSubmit,
            enabled = canSubmit,
            colors = ButtonDefaults.buttonColors(
                containerColor = submitColor,
                contentColor = VaultOnGold,
                // Verifying reads active (amber), not disabled-gray.
                disabledContainerColor = if (busy)
                    VaultAccent.copy(alpha = 0.82f) else VaultCardSurface,
                disabledContentColor = if (busy) VaultOnGold
                    else VaultBody,
            ),
            shape = RoundedCornerShape(18.dp),
            contentPadding = PaddingValues(
                horizontal = 16.dp, vertical = 10.dp),
            modifier = Modifier
                .width(effKeySize * 3 + 28.dp)
                .heightIn(min = 56.dp),
        ) {
            // Icon slot crossfades lock <-> verifying S, fixed
            // 20dp box so the label never shifts sideways.
            // Direct swap: crossfading lock/S ghosted both.
            androidx.compose.runtime.key(busy) {
                val verifying = busy
                Box(contentAlignment = Alignment.Center,
                    modifier = Modifier.size(20.dp)) {
                    if (verifying) SebLoading(size = 19.dp)
                    else Icon(Icons.Outlined.Lock, null,
                        modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.size(8.dp))
            SebLabel(
                if (busy) "Checking…" else submitLabel,
                modifier = Modifier.weight(1f, fill = false),
                fontSize = 15.5.sp,
                fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun VaultPinKey(
    label: String,
    subLabel: String?,
    size: Dp,
    enabled: Boolean,
    contentColor: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    description: String = label,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled &&
            Settings.animations) 0.94f else 1f,
        animationSpec = tween(durationMillis = vaultAnimMs(90)),
        label = "pinKey",
    )
    // True circle: size + aspectRatio(1f) + CircleShape, border
    // defines the edge, no shadow layer (weak-GPU octagon fix).
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size).aspectRatio(1f)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(
                if (pressed && enabled) Brush.verticalGradient(
                    listOf(VaultGoldDeep, VaultCardBottom))
                else vaultKeyBrush())
            .border(1.dp,
                if (pressed && enabled) VaultAccent else VaultBorderAccent,
                CircleShape)
            .semantics {
                contentDescription = description
                role = Role.Button
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            ),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (icon != null) {
                Icon(icon, null,
                    tint = if (enabled) contentColor
                        else VaultBody.copy(alpha = 0.4f),
                    modifier = Modifier.size(25.dp))
            } else Text(
                label,
                color = if (enabled) contentColor
                    else VaultBody.copy(alpha = 0.4f),
                style = sebTextStyle(25.sp, FontWeight.SemiBold),
                textAlign = TextAlign.Center,
            )
            if (subLabel != null) {
                Spacer(Modifier.height(1.dp))
                Text(
                    subLabel,
                    color = VaultBody.copy(alpha = 0.75f),
                    style = sebTextStyle(12.sp, FontWeight.SemiBold),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/**
 * Two-stage PIN creation (enter -> confirm) shared by setup,
 * change-PIN, decoy-PIN and the legacy reset prompt. 4-8 digits
 * per stage: Continue/Confirm enables at 4, the 8th digit
 * auto-advances. Mismatch shakes and restarts; weak PINs warn
 * but are allowed (same policy as before).
 */
@Composable
private fun VaultPinCreate(
    title: String,
    subtitle: String?,
    confirmTitle: String,
    busy: Boolean,
    status: String?,
    onCreate: (String) -> Unit,
    keySize: Dp = 68.dp,
    inCard: Boolean = true,
) {
    var stage by remember { mutableStateOf(0) }
    var firstPin by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    var shakeKey by remember { mutableStateOf(0) }
    var submitted by remember { mutableStateOf(false) }

    // A failed create (parent status) shakes and clears, like a wrong PIN.
    LaunchedEffect(busy, status) {
        if (submitted && !busy && status != null) {
            submitted = false
            shakeKey++
            pin = ""
            firstPin = ""
            stage = 0
        }
    }

    val weakHint = if (stage == 1 && Vault.isWeakPin(firstPin)) {
        "That PIN is easy to guess — keep it, or go back and " +
            "pick another."
    } else null

    VaultPinPad(
        title = if (stage == 0) title else confirmTitle,
        subtitle = if (stage == 0) subtitle
            else "Enter the same PIN again to confirm.",
        pin = pin,
        onPinChange = { pin = it; localError = null },
        busy = busy,
        error = localError ?: status,
        shakeKey = shakeKey,
        hint = weakHint,
        keySize = keySize,
        inCard = inCard,
        submitLabel = if (stage == 0) "Continue" else "Confirm",
        onSubmit = {
            if (!Vault.isValidPin(pin)) return@VaultPinPad
            if (stage == 0) {
                firstPin = pin
                pin = ""
                stage = 1
            } else if (pin == firstPin) {
                submitted = true
                onCreate(firstPin)
            } else {
                localError = "PINs don't match — start again."
                shakeKey++
                pin = ""
                firstPin = ""
                stage = 0
            }
        },
    )
    if (stage == 1 && !busy) {
        Spacer(Modifier.height(12.dp))
        Box(modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center) {
            VaultTextButton(onClick = {
                stage = 0; pin = ""; firstPin = "" },
                modifier = Modifier.heightIn(min = 48.dp)) {
                SebLabel("Use a different PIN", color = VaultBody,
                    fontSize = 13.5.sp)
            }
        }
    }
}

@Composable
private fun VaultPinSetup(busy: Boolean, status: String?,
                          onCreate: (String) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        VaultPinCreate(
            title = "Create your Vault PIN",
            // Recovery warning lives in the subtitle so the
            // whole setup fits one page with no scroll.
            subtitle = "4 to 8 digits. Moved files are " +
                "hidden, not encrypted. " +
                Vault.RECOVERY_WARNING,
            confirmTitle = "Confirm your PIN",
            busy = busy,
            status = status,
            onCreate = onCreate,
            keySize = 56.dp,
        )
    }
}

@Composable
private fun VaultPinUnlock(busy: Boolean, status: String?,
                           info: String? = null,
                           onBiometric: (VaultSession) -> Unit = {},
                           onBiometricError: (String) -> Unit = {},
                           onUnlock: (String) -> Unit) {
    var pin by remember { mutableStateOf("") }
    var legacy by remember { mutableStateOf(false) }
    var shakeKey by remember { mutableStateOf(0) }
    var submitted by remember { mutableStateOf(false) }
    var fingerprintBusy by remember { mutableStateOf(false) }
    val act = androidx.compose.ui.platform.LocalContext
        .current as? android.app.Activity
    val fingerprintReady = act != null &&
        VaultBiometric.isEnabled(act) &&
        VaultBiometric.isAvailable(act)

    // Wrong PIN / lockout: shake + clear once the attempt finishes.
    LaunchedEffect(busy, status) {
        if (submitted && !busy && status != null) {
            submitted = false
            shakeKey++
            pin = ""
        }
    }

    VaultPinPad(
        title = "Vault locked",
        subtitle = if (legacy)
            "Enter your old PIN to open the Vault."
            else "Enter your PIN (4 to 8 digits) to open the Vault.",
        pin = pin,
        onPinChange = { pin = it },
        busy = busy || fingerprintBusy,
        error = status,
        hint = info,
        shakeKey = shakeKey,
        legacy = legacy,
        submitLabel = if (legacy) "Unlock with old PIN"
            else "Unlock",
        onSubmit = {
            if (!legacy && !Vault.isValidPin(pin))
                return@VaultPinPad
            if (legacy && pin.isEmpty()) return@VaultPinPad
            submitted = true
            onUnlock(pin)
        },
        onFingerprint = if (fingerprintReady) ({
            if (!busy && !fingerprintBusy) {
                fingerprintBusy = true
                VaultBiometric.unlock(act!!,
                    onSession = {
                        fingerprintBusy = false
                        onBiometric(it) },
                    onError = {
                        fingerprintBusy = false
                        onBiometricError(it) })
            }
        }) else null,
    )
    Spacer(Modifier.height(12.dp))
    Box(modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center) {
        VaultTextButton(onClick = { legacy = !legacy; pin = "" },
            enabled = !busy && !fingerprintBusy,
            modifier = Modifier.heightIn(min = 48.dp)) {
            SebLabel(if (legacy) "Use my 4-8 digit PIN"
                else "My PIN is longer than 8 digits",
                color = VaultBody, fontSize = 13.5.sp)
        }
    }
}

/**
 * PIN sheet (sections 11, 16; motion M7-M9): rises from the
 * bottom over the dimmed vault, Cancel exits without a change.
 * Change mode asks the current PIN first ([onVerifyCurrent]),
 * then the new PIN twice, on the same keys as the picker.
 * Create mode (decoy / legacy reset) goes straight to the
 * two-stage create, with [body] as the explaining line.
 */
@Composable
private fun VaultPinDialog(
    title: String,
    body: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    dismissLabel: String = "Cancel",
    busy: Boolean = false,
    status: String? = null,
    onVerifyCurrent: (suspend (String) -> Boolean)? = null,
) {
    Dialog(
        // Mid-operation (change/decoy/reset hashing on IO) the
        // sheet stays until it finishes — dismissing used to
        // orphan the result with nowhere to report it.
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val reduced = vaultReducedMotion()
        val scope = rememberCoroutineScope()
        var currentVerified by remember {
            mutableStateOf(onVerifyCurrent == null) }
        var currentPin by remember { mutableStateOf("") }
        var currentError by remember { mutableStateOf<String?>(null) }
        var currentBusy by remember { mutableStateOf(false) }
        var shakeKey by remember { mutableStateOf(0) }
        // M7: sheet rises 340ms decelerate; reduced fades 120ms.
        val sheetEnter = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            if (reduced) sheetEnter.animateTo(1f,
                tween(120, easing = VaultEStandard))
            else sheetEnter.animateTo(1f,
                tween(vaultAnimMs(340), easing = VaultEDecelerate))
        }
        val dialogH = androidx.compose.ui.platform
            .LocalConfiguration.current.screenHeightDp
        val dialogKeySize = when {
            dialogH < 560 -> 48.dp
            dialogH < 720 -> 56.dp
            else -> 64.dp
        }
        Box(Modifier.fillMaxSize()
            .background(Color.Black.copy(
                alpha = 0.55f * sheetEnter.value)),
            contentAlignment = Alignment.BottomCenter) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp)
                .widthIn(max = 440.dp)
                .graphicsLayer {
                    alpha = sheetEnter.value
                    if (!reduced) translationY =
                        (1f - sheetEnter.value) * 240.dp.toPx()
                }
                .shadow(elevation = 28.dp,
                    shape = RoundedCornerShape(28.dp),
                    ambientColor = Color.Black.copy(alpha = 0.66f),
                    spotColor = Color.Black.copy(alpha = 0.66f))
                .clip(RoundedCornerShape(28.dp))
                .background(Brush.verticalGradient(
                    listOf(VaultMenuTop, VaultMenuBottom)))
                .border(1.dp, VaultMenuBorder,
                    RoundedCornerShape(28.dp))
                .padding(horizontal = 18.dp,
                    vertical = if (dialogH < 720) 12.dp else 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!currentVerified && onVerifyCurrent != null) {
                VaultPinPad(
                    title = title,
                    subtitle = "Enter your current PIN. $body",
                    pin = currentPin,
                    onPinChange = { currentPin = it
                        currentError = null },
                    busy = currentBusy,
                    error = currentError,
                    shakeKey = shakeKey,
                    keySize = dialogKeySize,
                    inCard = false,
                    submitLabel = "Continue",
                    onSubmit = {
                        if (!Vault.isValidPin(currentPin) &&
                            currentPin.length <=
                                Vault.PIN_MAX_LENGTH)
                            return@VaultPinPad
                        currentBusy = true
                        scope.launch {
                            val ok = runCatching {
                                onVerifyCurrent(currentPin) }
                                .getOrDefault(false)
                            currentBusy = false
                            if (ok) {
                                currentPin = ""
                                currentVerified = true
                            } else {
                                // M9: flash + shake, no vault
                                // visible behind the sheet.
                                currentError = "Wrong PIN"
                                shakeKey++
                                currentPin = ""
                            }
                        }
                    },
                )
            } else {
                VaultPinCreate(
                    title = title,
                    subtitle = body,
                    confirmTitle = "Confirm PIN",
                    busy = busy,
                    status = status,
                    onCreate = onConfirm,
                    keySize = dialogKeySize,
                    inCard = false,
                )
            }
            Spacer(Modifier.height(10.dp))
            VaultTextButton(onClick = onDismiss,
                enabled = !busy && !currentBusy,
                modifier = Modifier.heightIn(min = 48.dp)) {
                SebLabel(dismissLabel, color = VaultBody,
                    fontSize = 14.sp)
            }
        }
        }
    }
}

// ---------------------------------------------------------------------------
// Add-from-library picker. Same row anatomy as the vault list
// (spec section 16): 140 tall, radius 26, 96 leading image,
// 19/500 name, 13.5 meta, one trailing control (the check).
// Multi-select, then the selection moves into the vault. The
// system file picker stays as the secondary option.
// ---------------------------------------------------------------------------

@Composable
private fun VaultLibraryPicker(
    c: VaultCanvas, reduced: Boolean,
    library: List<VideoItem>,
    busy: Boolean,
    onInteract: () -> Unit = {},
    onClose: () -> Unit,
    onAddSelected: (List<VideoItem>) -> Unit,
    onPickFromDevice: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val filtered = remember(library, query) {
        val q = query.trim().lowercase(Locale.US)
        if (q.isEmpty()) library else library.filter {
            it.title.lowercase(Locale.US).contains(q) ||
                it.name.lowercase(Locale.US).contains(q) ||
                it.folder.lowercase(Locale.US).contains(q)
        }
    }
    val selected = remember(library, selectedIds) {
        library.filter { it.id in selectedIds }
    }
    Column(modifier = Modifier
        .offset(x = c.x(40f), y = c.y(196f))
        .size(c.d(640f), c.d(1240f))
        .vaultEnter(c, 1, reduced)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                VaultText("Add to Vault", c, 32f,
                    FontWeight.SemiBold, trackingEm = -0.03f,
                    color = Color.White)
                Spacer(Modifier.height(c.d(7f)))
                VaultText(
                    "The file itself moves into hidden app " +
                        "storage, out of your gallery.",
                    c, 14.5f,
                    color = Color.White.copy(alpha = 0.40f),
                    maxLines = 2)
            }
            Box(contentAlignment = Alignment.Center,
                modifier = Modifier.size(c.d(68f))
                    .semantics {
                        contentDescription = "Close picker"
                        role = Role.Button
                    }
                    .clickable(interactionSource = remember {
                        MutableInteractionSource() },
                        indication = null) { onClose() }) {
                Box(contentAlignment = Alignment.Center,
                    modifier = Modifier.size(c.d(58f))
                        .clip(CircleShape)
                        .border(c.d(1f),
                            Color.White.copy(alpha = 0.14f),
                            CircleShape)) {
                    Icon(Icons.Outlined.Close, null,
                        tint = Color.White.copy(alpha = 0.62f),
                        modifier = Modifier.size(c.d(27f)))
                }
            }
        }
        Spacer(Modifier.height(c.d(24f)))
        if (library.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center) {
                Column(horizontalAlignment =
                    Alignment.CenterHorizontally) {
                    VaultText("Your library is empty", c, 32f,
                        FontWeight.SemiBold, trackingEm = -0.03f,
                        color = Color.White,
                        textAlign = TextAlign.Center)
                    Spacer(Modifier.height(c.d(16f)))
                    VaultText("Pick a file from your device instead.",
                        c, 15f, lineHeightEm = 1.6f, color = VaultBody,
                        textAlign = TextAlign.Center)
                }
            }
        } else {
            OutlinedTextField(
                value = query,
                onValueChange = { onInteract(); query = it },
                placeholder = { Text("Search your library",
                        color = VaultBody, maxLines = 1,
                        overflow = TextOverflow.Ellipsis) },
                leadingIcon = {
                    Icon(Icons.Outlined.Search, null, tint = VaultBody,
                        modifier = Modifier.size(19.dp)) },
                trailingIcon = if (query.isNotEmpty()) {
                    { Box(contentAlignment = Alignment.Center,
                        modifier = Modifier.size(48.dp)
                            .semantics {
                                contentDescription = "Clear search"
                                role = Role.Button
                            }
                            .clickable(interactionSource = remember {
                                MutableInteractionSource() },
                                indication = null) { query = "" }) {
                        Icon(Icons.Outlined.Close, null,
                            tint = VaultBody,
                            modifier = Modifier.size(19.dp))
                    } }
                } else null,
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White,
                    focusedContainerColor = VaultRowFill,
                    unfocusedContainerColor = VaultRowFill,
                    focusedBorderColor = VaultAccentLine,
                    unfocusedBorderColor = VaultRowBorder,
                    cursorColor = VaultAccent),
                shape = RoundedCornerShape(c.d(26f)),
                modifier = Modifier.fillMaxWidth()
                    .heightIn(min = 52.dp))
            Spacer(Modifier.height(c.d(24f)))
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement =
                    Arrangement.spacedBy(c.d(14f)),
                contentPadding = PaddingValues(bottom = c.d(24f)),
            ) {
                items(filtered, key = { it.id },
                    contentType = { "vault-picker" }) { video ->
                    VaultLibraryRow(c, video,
                        selected = video.id in selectedIds,
                        modifier = if (reduced) Modifier
                            else Modifier.animateItem(),
                        onToggle = {
                            onInteract()
                            selectedIds =
                                if (video.id in selectedIds)
                                    selectedIds - video.id
                                else selectedIds + video.id
                        })
                }
            }
        }
        Spacer(Modifier.height(c.d(24f)))
        Row(horizontalArrangement = Arrangement.spacedBy(c.d(20f)),
            verticalAlignment = Alignment.CenterVertically) {
            // Quiet secondary: system picker.
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.weight(1f).height(c.d(96f))
                    .clip(RoundedCornerShape(c.d(28f)))
                    .border(c.d(1f), VaultAccentLine,
                        RoundedCornerShape(c.d(28f)))
                    .semantics {
                        contentDescription = "Pick from device"
                        role = Role.Button
                    }
                    .clickable(interactionSource = remember {
                        MutableInteractionSource() },
                        indication = null, enabled = !busy) {
                        onPickFromDevice() }
                    .padding(horizontal = c.d(14f))) {
                Icon(Icons.Outlined.Folder, null,
                    tint = VaultAccent.copy(alpha = 0.88f),
                    modifier = Modifier.size(c.d(26f)))
                Spacer(Modifier.width(c.d(10f)))
                VaultText("Pick from device", c, 20f,
                    FontWeight.Medium,
                    color = Color.White.copy(alpha = 0.82f))
            }
            // The one filled action on this surface.
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.weight(1f).height(c.d(96f))
                    .graphicsLayer {
                        alpha = if (selected.isNotEmpty() && !busy)
                            1f else 0.45f }
                    .clip(RoundedCornerShape(c.d(28f)))
                    .background(VaultAccent)
                    .semantics {
                        contentDescription = "Add to Vault"
                        role = Role.Button
                    }
                    .clickable(interactionSource = remember {
                        MutableInteractionSource() },
                        indication = null,
                        enabled = selected.isNotEmpty() && !busy) {
                        onAddSelected(selected) }
                    .padding(horizontal = c.d(14f))) {
                Icon(Icons.Outlined.Lock, null, tint = VaultOnAccent,
                    modifier = Modifier.size(c.d(26f)))
                Spacer(Modifier.width(c.d(10f)))
                VaultText(
                    if (selected.isEmpty()) "Add to Vault"
                    else "Add ${selected.size} to Vault",
                    c, 20f, FontWeight.SemiBold, color = VaultOnAccent)
            }
        }
    }
}

@Composable
private fun VaultLibraryRow(
    c: VaultCanvas, video: VideoItem, selected: Boolean,
    modifier: Modifier = Modifier, onToggle: () -> Unit,
) {
    val borderColor by animateColorAsState(
        targetValue = if (selected) VaultAccent.copy(alpha = 0.42f)
            else VaultRowBorder,
        animationSpec = tween(vaultAnimMs(160),
            easing = VaultEStandard),
        label = "vaultPickerRowBorder")
    Row(verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth().height(c.d(140f))
            .clip(RoundedCornerShape(c.d(26f)))
            .background(VaultRowFill)
            .border(c.d(1f), borderColor,
                RoundedCornerShape(c.d(26f)))
            .semantics {
                contentDescription =
                    video.title.ifBlank { video.name }
                role = Role.Button
                this.selected = selected
            }
            .clickable(interactionSource = remember {
                MutableInteractionSource() },
                indication = null) { onToggle() }
            .padding(start = c.d(24f), end = c.d(24f))) {
        Box(modifier = Modifier.size(c.d(96f))
            .clip(RoundedCornerShape(c.d(22f)))
            .border(c.d(1f), Color.White.copy(alpha = 0.07f),
                RoundedCornerShape(c.d(22f)))) {
            VaultLibraryThumb(video, Modifier.fillMaxSize())
            if (video.durationMs > 0) {
                Box(modifier = Modifier.align(Alignment.BottomEnd)
                    .padding(c.d(7f))
                    .clip(RoundedCornerShape(c.d(8f)))
                    .background(Color.Black.copy(alpha = 0.76f))
                    .padding(horizontal = c.d(7f),
                        vertical = c.d(4f))) {
                    VaultText(fmtDuration(video.durationMs), c, 10.5f,
                        FontWeight.SemiBold, trackingEm = 0.02f,
                        color = VaultLabel)
                }
            }
        }
        Spacer(Modifier.width(c.d(22f)))
        Column(modifier = Modifier.weight(1f)) {
            VaultText(video.title.ifBlank { video.name }, c, 19f,
                FontWeight.Medium, trackingEm = -0.014f,
                color = VaultLabel,
                modifier = Modifier.widthIn(max = c.d(430f)))
            Spacer(Modifier.height(c.d(7f)))
            VaultText(
                "${video.folder}  ·  " +
                    formatVaultBytes(video.sizeBytes),
                c, 13.5f, color = VaultMuted)
        }
        // Trailing check in the more-control slot.
        Box(contentAlignment = Alignment.Center,
            modifier = Modifier.size(c.d(44f))) {
            if (selected) {
                Box(contentAlignment = Alignment.Center,
                    modifier = Modifier.size(c.d(40f))
                        .clip(CircleShape)
                        .background(VaultAccent)) {
                    Icon(Icons.Outlined.Check, "Selected",
                        tint = VaultOnAccent,
                        modifier = Modifier.size(c.d(24f)))
                }
            } else {
                Box(Modifier.size(c.d(40f)).clip(CircleShape)
                    .border(c.d(1f),
                        Color.White.copy(alpha = 0.14f),
                        CircleShape))
            }
        }
    }
}

/** Poster for a library item in the picker: cached real poster first
 *  (Poster.kt, on-device cache only — no network fetch from inside the
 *  Vault), then the video's own thumbnail, then a calm fallback cover. */
@Composable
private fun VaultLibraryThumb(video: VideoItem, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var bmp by remember(video.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(video.id) {
        // GatedThumbLoader: bounded/single-flight/cached — never an
        // unbounded loadThumbnail per picker card (v2.6.9 severe:
        // saturated MediaProvider, hung device-wide media system).
        bmp = GatedThumbLoader.load(ctx, video)
    }
    Box(
        modifier.background(Color(0xFF14161B)),
        contentAlignment = Alignment.Center,
    ) {
        val image = bmp
        if (image != null) {
            Image(
                image.asImageBitmap(), contentDescription = null,
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
            )
        } else {
            Icon(Icons.Outlined.Movie, null,
                tint = VaultAccent.copy(alpha = 0.78f),
                modifier = Modifier.size(24.dp))
        }
    }
}

// ---------------------------------------------------------------------------
// Vault screen components — spec sections 6-11, legend section 13.
// All geometry is design units on the 720 x 1640 canvas, scaled by
// VaultCanvas.s. Visible sizes follow the spec exactly; hit areas
// are enlarged invisibly where the geometry allows (section 2:
// minimum touch target), without moving any visible element.
// ---------------------------------------------------------------------------

/** Header (section 6): identical in empty and populated states.
 *  [showCluster] is false while locked — no Lock now, no menu,
 *  and no count or file name is ever visible before the PIN. */
@Composable
private fun VaultHeader(
    c: VaultCanvas, reduced: Boolean, showCluster: Boolean,
    menuOpen: Boolean, scrolled: Boolean,
    onBack: (() -> Unit)?, onLock: () -> Unit, onMenu: () -> Unit,
) {
    // Scrolled-under treatment (M15): hairline at y 168 fades in
    // over 120ms; a translucent wash stands in for the 12-unit
    // backdrop blur (Compose has no backdrop blur on this stack).
    val hairAlpha by animateFloatAsState(
        targetValue = if (scrolled) 1f else 0f,
        animationSpec = tween(if (reduced) 120 else vaultAnimMs(120),
            easing = VaultEStandard),
        label = "vaultHeaderHairline")
    if (hairAlpha > 0f) {
        Box(Modifier.offset(x = c.x(0f), y = c.y(56f))
            .size(c.d(720f), c.d(112f))
            .background(Brush.verticalGradient(listOf(
                VaultBgMid.copy(alpha = 0.78f * hairAlpha),
                VaultBgMid.copy(alpha = 0f)))))
        Box(Modifier.offset(x = c.x(40f), y = c.y(168f))
            .size(c.d(640f), 1.dp)
            .background(VaultHairline.copy(
                alpha = VaultHairline.alpha * hairAlpha)))
    }
    Box(Modifier.fillMaxSize().vaultEnter(c, 0, reduced)) {
        if (onBack != null) {
            // Back: 48 circle at (40,80), 72-unit hit area.
            Box(contentAlignment = Alignment.Center,
                modifier = Modifier.offset(x = c.x(20f), y = c.y(60f))
                    .size(c.d(72f))
                    .semantics {
                        contentDescription = "Back"
                        role = Role.Button
                    }
                    .clickable(
                        interactionSource = remember {
                            MutableInteractionSource() },
                        indication = null) { onBack?.invoke() }) {
                Box(contentAlignment = Alignment.Center,
                    modifier = Modifier.size(c.d(64f))
                        .clip(CircleShape)
                        .border(c.d(1f),
                            Color.White.copy(alpha = 0.14f),
                            CircleShape)) {
                    Icon(Icons.Outlined.ChevronLeft, null,
                        tint = Color.White.copy(alpha = 0.62f),
                        modifier = Modifier.size(c.d(28f)))
                }
            }
        }
        // Title block at x 100 (left+up 2026-12-15).
        Column(modifier = Modifier.offset(x = c.x(100f), y = c.y(70f))
            .width(c.d(324f))) {
            VaultText("Vault", c, 42f, FontWeight.SemiBold,
                trackingEm = -0.032f, color = Color.White)
            Spacer(Modifier.height(c.d(7f)))
            VaultText("Private, auto-locks on leave", c, 15f,
                trackingEm = 0.005f,
                color = Color.White.copy(alpha = 0.40f))
        }
        if (showCluster) {
            // Lock now pill: 180 x 60 at (424,72), radius 30
            // (widened 2026-12-15, never clips).
            // (v2.7.8: 124x44 design units is only ~60x21dp
            // on his phone — buttons read tiny next to the
            // 42-unit title. Header cluster rebalanced up.)
            val lockInteraction = remember { MutableInteractionSource() }
            val lockPressed by lockInteraction.collectIsPressedAsState()
            val lockFill by animateColorAsState(
                targetValue = if (lockPressed)
                    VaultAccent.copy(alpha = 0.10f)
                    else Color.Transparent,
                animationSpec = tween(
                    vaultAnimMs(if (lockPressed) 90 else 160),
                    easing = VaultEStandard),
                label = "vaultLockFill")
            val lockBorder by animateColorAsState(
                targetValue = if (lockPressed)
                    VaultAccent.copy(alpha = 0.42f) else VaultAccentLine,
                animationSpec = tween(
                    vaultAnimMs(if (lockPressed) 90 else 160),
                    easing = VaultEStandard),
                label = "vaultLockBorder")
            Box(contentAlignment = Alignment.Center,
                modifier = Modifier.offset(x = c.x(424f), y = c.y(62f))
                    .size(c.d(180f), c.d(80f))
                    .semantics {
                        contentDescription = "Lock now"
                        role = Role.Button
                    }
                    .clickable(interactionSource = lockInteraction,
                        indication = null) { onLock() }) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.size(c.d(180f), c.d(60f))
                        .clip(RoundedCornerShape(c.d(30f)))
                        .background(lockFill)
                        .border(c.d(1f), lockBorder,
                            RoundedCornerShape(c.d(30f)))
                        .padding(horizontal = c.d(10f))) {
                    Icon(Icons.Outlined.Lock, null,
                        tint = VaultAccent.copy(alpha = 0.88f),
                        modifier = Modifier.size(c.d(21f)))
                    Spacer(Modifier.width(c.d(9f)))
                    VaultText("Lock now", c, 15.5f, FontWeight.Medium,
                        color = Color.White.copy(alpha = 0.82f))
                }
            }
            // Overflow: 60 circle at (620,72). Open state fills
            // accent-soft and the dots turn accent (M2, 90ms).
            val dotFill by animateColorAsState(
                targetValue = if (menuOpen)
                    VaultAccent.copy(alpha = 0.13f)
                    else Color.Transparent,
                animationSpec = tween(vaultAnimMs(90),
                    easing = VaultEStandard),
                label = "vaultOverflowFill")
            val dotBorder by animateColorAsState(
                targetValue = if (menuOpen)
                    VaultAccent.copy(alpha = 0.42f)
                    else Color.White.copy(alpha = 0.14f),
                animationSpec = tween(vaultAnimMs(90),
                    easing = VaultEStandard),
                label = "vaultOverflowBorder")
            val dotColor by animateColorAsState(
                targetValue = if (menuOpen) VaultAccent
                    else Color.White.copy(alpha = 0.70f),
                animationSpec = tween(vaultAnimMs(90),
                    easing = VaultEStandard),
                label = "vaultOverflowDots")
            Box(contentAlignment = Alignment.Center,
                modifier = Modifier.offset(x = c.x(612f), y = c.y(62f))
                    .size(c.d(80f))
                    .semantics {
                        contentDescription = "Vault settings"
                        role = Role.Button
                    }
                    .clickable(
                        interactionSource = remember {
                            MutableInteractionSource() },
                        indication = null) { onMenu() }) {
                Box(contentAlignment = Alignment.Center,
                    modifier = Modifier.size(c.d(60f))
                        .clip(CircleShape)
                        .background(dotFill)
                        .border(c.d(1f), dotBorder, CircleShape)) {
                    Column(horizontalAlignment =
                        Alignment.CenterHorizontally,
                        verticalArrangement =
                            Arrangement.spacedBy(c.d(4f))) {
                        repeat(3) {
                            Box(Modifier.size(c.d(5f))
                                .clip(CircleShape)
                                .background(dotColor))
                        }
                    }
                }
            }
        }
    }
}

/** Empty state (section 7): the drop panel runs from the header
 *  to just above the button; tapping it is Add file. */
@Composable
private fun VaultEmptyPanel(
    c: VaultCanvas, reduced: Boolean, loading: Boolean,
    counterText: String, onAdd: () -> Unit,
) {
    Box(modifier = Modifier.offset(x = c.x(40f), y = c.y(196f))
        .size(c.d(640f), c.d(1104f))
        .vaultEnter(c, 1, reduced)
        .drawBehind {
            val u = c.s * density
            val corner = androidx.compose.ui.geometry
                .CornerRadius(38f * u, 38f * u)
            drawRoundRect(
                color = Color.White.copy(alpha = 0.016f),
                cornerRadius = corner)
            drawRoundRect(
                color = VaultAccentDash,
                cornerRadius = corner,
                style = Stroke(
                    width = 1.5f * u,
                    pathEffect = PathEffect.dashPathEffect(
                        floatArrayOf(6f * u, 4f * u), 0f)))
        }
        .semantics {
            contentDescription = "Add file"
            role = Role.Button
        }
        .clickable(interactionSource = remember {
            MutableInteractionSource() },
            indication = null) { onAdd() }) {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxSize()
                .padding(horizontal = c.d(40f))) {
            Box(contentAlignment = Alignment.Center,
                modifier = Modifier.size(c.d(132f))
                    .clip(CircleShape)
                    .background(VaultAccentSoft)
                    .border(c.d(1f), VaultAccent.copy(alpha = 0.32f),
                        CircleShape)) {
                if (loading) SebLoading(size = c.d(54f),
                    color = VaultAccent)
                else Icon(Icons.Outlined.Lock, null,
                    tint = VaultAccent,
                    modifier = Modifier.size(c.d(54f)))
            }
            Spacer(Modifier.height(c.d(34f)))
            VaultText(
                if (loading) "Opening Vault…" else "Nothing here yet",
                c, 32f, FontWeight.SemiBold, trackingEm = -0.03f,
                color = Color.White, textAlign = TextAlign.Center)
            Spacer(Modifier.height(c.d(16f)))
            VaultText(
                if (loading) "Loading your hidden files."
                else "Add a file and it moves into hidden app " +
                    "storage, out of your gallery.",
                c, 15f, lineHeightEm = 1.6f, color = VaultBody,
                textAlign = TextAlign.Center, maxLines = 3,
                modifier = Modifier.width(c.d(500f)))
            Spacer(Modifier.height(c.d(30f)))
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center) {
                Icon(Icons.Outlined.Shield, null,
                    tint = VaultAccent.copy(alpha = 0.66f),
                    modifier = Modifier.size(c.d(16f)))
                Spacer(Modifier.width(c.d(10f)))
                VaultText(
                    "Moved files are not encrypted. Older " +
                        "encrypted items stay encrypted.",
                    c, 12.5f,
                    color = Color.White.copy(alpha = 0.34f),
                    maxLines = 2)
            }
        }
        // Counter pinned 52 above the panel's bottom edge.
        Box(contentAlignment = Alignment.Center,
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(bottom = c.d(52f))) {
            VaultText(counterText.uppercase(Locale.US), c, 11f,
                FontWeight.Medium, trackingEm = 0.18f,
                color = Color.White.copy(alpha = 0.26f))
        }
    }
}

/** Storage notice (section 8): closes the list, scrolls with it. */
@Composable
private fun VaultStorageNotice(c: VaultCanvas) {
    Row(verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().height(c.d(76f))
            .clip(RoundedCornerShape(c.d(20f)))
            .background(Color.White.copy(alpha = 0.030f))
            .border(c.d(1f), VaultAccent.copy(alpha = 0.10f),
                RoundedCornerShape(c.d(20f)))
            .padding(horizontal = c.d(24f))) {
        Icon(Icons.Outlined.Shield, null,
            tint = VaultAccent.copy(alpha = 0.66f),
            modifier = Modifier.size(c.d(20f)))
        Spacer(Modifier.width(c.d(14f)))
        VaultText(
            "Moved files are not encrypted. Older encrypted " +
                "items stay encrypted.",
            c, 12.5f, lineHeightEm = 1.45f,
            color = Color.White.copy(alpha = 0.52f), maxLines = 2)
    }
}

/** Add file (section 9): 640 x 104 at (40,1332), pinned in
 *  both states, the only filled element on the screen.
 *  (v2.7.8: 88 units = ~43dp read small under the list.) */
@Composable
private fun VaultAddButton(
    c: VaultCanvas, reduced: Boolean, floating: Boolean,
    enabled: Boolean, onAdd: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reduced) 0.97f else 1f,
        animationSpec = tween(vaultAnimMs(if (pressed) 90 else 140),
            easing = VaultEStandard),
        label = "vaultAddPress")
    Row(verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = Modifier.offset(x = c.x(40f), y = c.y(1332f))
            .size(c.d(640f), c.d(104f))
            .vaultEnter(c, 4, reduced)
            .graphicsLayer {
                scaleX = scale; scaleY = scale
                alpha = if (enabled) 1f else 0.55f
            }
            .then(if (floating) Modifier.shadow(
                elevation = c.d(18f),
                shape = RoundedCornerShape(c.d(30f)),
                ambientColor = Color.Black.copy(alpha = 0.55f),
                spotColor = Color.Black.copy(alpha = 0.55f))
                else Modifier)
            .clip(RoundedCornerShape(c.d(30f)))
            .background(VaultAccent)
            .semantics {
                contentDescription = "Add file"
                role = Role.Button
            }
            .clickable(interactionSource = interaction,
                indication = null, enabled = enabled) { onAdd() }) {
        Icon(Icons.Outlined.Add, null, tint = VaultOnAccent,
            modifier = Modifier.size(c.d(27f)))
        Spacer(Modifier.width(c.d(13f)))
        VaultText("Add file", c, 21f, FontWeight.SemiBold,
            trackingEm = -0.012f, color = VaultOnAccent)
    }
}

private data class VaultMenuItem(
    val label: String,
    val value: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val iconRotation: Float = 0f,
    val onClick: () -> Unit,
)

/** Overflow menu (section 10): 300 wide, right edge flush with
 *  the button at x 680, top 14 below it at y 138. The five
 *  settings live here and nowhere else. M2/M3/M4 motion. */
@Composable
private fun VaultOverflowMenu(
    c: VaultCanvas, reduced: Boolean, open: Boolean,
    items: List<VaultMenuItem>, onClose: () -> Unit,
) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(open) {
        if (open) progress.animateTo(1f, tween(
            if (reduced) 120 else vaultAnimMs(160),
            easing = if (reduced) VaultEStandard
                else VaultEDecelerate))
        else progress.animateTo(0f, tween(
            if (reduced) 120 else vaultAnimMs(120),
            easing = if (reduced) VaultEStandard
                else VaultEAccelerate))
    }
    if (!open && progress.value == 0f) return
    val scope = rememberCoroutineScope()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val liftPx = with(density) { c.d(28f).toPx() }
    Box(Modifier.fillMaxSize()) {
        // Scrim over the whole screen, header included.
        Box(Modifier.fillMaxSize()
            .background(Color(0xFF040406).copy(
                alpha = 0.52f * progress.value))
            .clickable(interactionSource = remember {
                MutableInteractionSource() },
                indication = null) { onClose() })
        Column(modifier = Modifier
            .offset(x = c.x(280f), y = c.y(152f))
            .width(c.d(400f))
            .graphicsLayer {
                alpha = progress.value
                if (!reduced) {
                    val sc = 0.86f + 0.14f * progress.value
                    scaleX = sc; scaleY = sc
                    translationY = (1f - progress.value) * liftPx
                    transformOrigin = TransformOrigin(1f, 0f)
                }
            }
            .shadow(elevation = c.d(28f),
                shape = RoundedCornerShape(c.d(24f)),
                ambientColor = Color.Black.copy(alpha = 0.66f),
                spotColor = Color.Black.copy(alpha = 0.66f))
            .clip(RoundedCornerShape(c.d(24f)))
            .background(Brush.verticalGradient(
                listOf(VaultMenuTop, VaultMenuBottom)))
            .border(c.d(1f), VaultMenuBorder,
                RoundedCornerShape(c.d(24f)))
            .padding(vertical = c.d(10f))) {
            // 1dp inner top highlight.
            Box(Modifier.fillMaxWidth()
                .padding(horizontal = c.d(24f)).height(1.dp)
                .background(Color.White.copy(alpha = 0.03f)))
            items.forEachIndexed { i, item ->
                if (i > 0) Box(Modifier.fillMaxWidth()
                    .padding(horizontal = c.d(20f)).height(1.dp)
                    .background(Color.White.copy(alpha = 0.06f)))
                val rowInteraction = remember {
                    MutableInteractionSource() }
                val rowPressed by rowInteraction
                    .collectIsPressedAsState()
                val rowFill by animateColorAsState(
                    targetValue = if (rowPressed)
                        Color.White.copy(alpha = 0.04f)
                        else Color.Transparent,
                    animationSpec = tween(vaultAnimMs(
                        if (rowPressed) 90 else 160),
                        easing = VaultEStandard),
                    label = "vaultMenuRowPress")
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .height(c.d(84f))
                        .background(rowFill)
                        .semantics {
                            contentDescription = item.label
                            role = Role.Button
                        }
                        .clickable(
                            interactionSource = rowInteraction,
                            indication = null) {
                            // M3: the press registers first,
                            // the close/action follows 60ms on.
                            if (reduced) item.onClick()
                            else scope.launch {
                                delay(60); item.onClick() }
                        }
                        .padding(horizontal = c.d(24f))) {
                    Icon(item.icon, null,
                        tint = VaultAccent.copy(alpha = 0.78f),
                        modifier = Modifier.size(c.d(30f))
                            .graphicsLayer {
                                rotationZ = item.iconRotation })
                    Spacer(Modifier.width(c.d(18f)))
                    VaultText(item.label, c, 19f,
                        FontWeight.Medium,
                        color = Color.White.copy(alpha = 0.88f),
                        modifier = Modifier.weight(1f))
                    VaultText(item.value, c, 15f,
                        color = Color.White.copy(alpha = 0.34f))
                }
            }
        }
    }
}

/** Bottom sheet surface for section 11 destinations. Rises over
 *  340ms decelerate, leaves over 260ms accelerate (M7/M8);
 *  reduced motion fades (M18). */
@Composable
private fun VaultBottomSheet(
    c: VaultCanvas, reduced: Boolean, open: Boolean,
    title: String, onClose: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(open) {
        if (open) progress.animateTo(1f, tween(
            if (reduced) 120 else vaultAnimMs(340),
            easing = if (reduced) VaultEStandard
                else VaultEDecelerate))
        else progress.animateTo(0f, tween(
            if (reduced) 120 else vaultAnimMs(260),
            easing = if (reduced) VaultEStandard
                else VaultEAccelerate))
    }
    if (!open && progress.value == 0f) return
    val density = androidx.compose.ui.platform.LocalDensity.current
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()
            .background(Color.Black.copy(
                alpha = 0.55f * progress.value))
            .clickable(interactionSource = remember {
                MutableInteractionSource() },
                indication = null) { onClose() })
        Column(modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = c.oy.dp + c.d(40f))
            .offset(x = 0.dp)
            .width(c.d(640f))
            .heightIn(max = c.d(1180f))
            .graphicsLayer {
                alpha = progress.value
                if (!reduced) translationY =
                    (1f - progress.value) *
                        with(density) { c.d(240f).toPx() }
            }
            .shadow(elevation = c.d(28f),
                shape = RoundedCornerShape(c.d(28f)),
                ambientColor = Color.Black.copy(alpha = 0.66f),
                spotColor = Color.Black.copy(alpha = 0.66f))
            .clip(RoundedCornerShape(c.d(28f)))
            .background(Brush.verticalGradient(
                listOf(VaultMenuTop, VaultMenuBottom)))
            .border(c.d(1f), VaultMenuBorder,
                RoundedCornerShape(c.d(28f)))
            .padding(horizontal = c.d(36f), vertical = c.d(32f))) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                VaultText(title, c, 32f, FontWeight.SemiBold,
                    trackingEm = -0.03f, color = Color.White,
                    modifier = Modifier.weight(1f))
                Box(contentAlignment = Alignment.Center,
                    modifier = Modifier.size(c.d(68f))
                        .semantics {
                            contentDescription = "Close"
                            role = Role.Button
                        }
                        .clickable(interactionSource = remember {
                            MutableInteractionSource() },
                            indication = null) { onClose() }) {
                    Icon(Icons.Outlined.Close, null,
                        tint = Color.White.copy(alpha = 0.62f),
                        modifier = Modifier.size(c.d(31f)))
                }
            }
            Spacer(Modifier.height(c.d(20f)))
            Column(modifier = Modifier
                .verticalScroll(rememberScrollState()),
                content = content)
        }
    }
}

/** Quiet text action with a guaranteed 48dp target (dialog
 *  buttons, PIN-sheet Cancel, status Cancel). */
@Composable
private fun VaultTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp),
        enabled = enabled,
        contentPadding = PaddingValues(
            horizontal = 14.dp, vertical = 10.dp),
        content = content,
    )
}

/** One quiet sheet row: icon, label, optional sublabel/value. */
@Composable
private fun VaultSheetRow(
    c: VaultCanvas, label: String, sublabel: String? = null,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    value: String? = null, checked: Boolean = false,
    enabled: Boolean = true, onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val fill by animateColorAsState(
        targetValue = if (pressed && enabled)
            Color.White.copy(alpha = 0.04f) else Color.Transparent,
        animationSpec = tween(vaultAnimMs(if (pressed) 90 else 160),
            easing = VaultEStandard),
        label = "vaultSheetRowPress")
    Row(verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = c.d(96f))
            .clip(RoundedCornerShape(c.d(18f)))
            .background(fill)
            .semantics {
                contentDescription = label
                role = Role.Button
                this.selected = checked
            }
            .clickable(interactionSource = interaction,
                indication = null, enabled = enabled) { onClick() }
            .padding(horizontal = c.d(20f), vertical = c.d(12f))) {
        if (icon != null) {
            Icon(icon, null,
                tint = if (enabled) VaultAccent.copy(alpha = 0.78f)
                    else VaultMuted,
                modifier = Modifier.size(c.d(36f)))
            Spacer(Modifier.width(c.d(20f)))
        }
        Column(modifier = Modifier.weight(1f)) {
            VaultText(label, c, 28f, FontWeight.Medium,
                color = if (enabled) VaultLabel else VaultMuted)
            if (sublabel != null) {
                Spacer(Modifier.height(c.d(6f)))
                VaultText(sublabel, c, 22f, color = VaultMuted,
                    lineHeightEm = 1.4f, maxLines = 2)
            }
        }
        if (value != null) VaultText(value, c, 22f,
            color = Color.White.copy(alpha = 0.34f))
        if (checked) {
            Spacer(Modifier.width(c.d(12f)))
            Icon(Icons.Outlined.Check, null, tint = VaultAccent,
                modifier = Modifier.size(c.d(34f)))
        }
    }
}

/** Thumbnail + duration for a moved entry, loaded on IO and
 *  cached small. Legacy encrypted entries have no readable
 *  first frame, so they keep the calm icon fallback. */
private object VaultThumbCache {
    private val map = object : LinkedHashMap<String,
        Pair<Bitmap?, Long>>(24, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String,
                Pair<Bitmap?, Long>>) = size > 24
    }
    @Synchronized fun get(id: String) = map[id]
    @Synchronized fun put(id: String, v: Pair<Bitmap?, Long>) {
        map[id] = v
    }
}

private fun loadVaultThumb(file: File, mime: String):
    Pair<Bitmap?, Long> {
    if (!file.isFile) return null to 0L
    return runCatching {
        when {
            mime.startsWith("image/") -> {
                val bounds = android.graphics.BitmapFactory.Options()
                    .apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory
                    .decodeFile(file.path, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 384 ||
                    bounds.outHeight / sample > 384) sample *= 2
                val opts = android.graphics.BitmapFactory.Options()
                    .apply { inSampleSize = sample }
                android.graphics.BitmapFactory
                    .decodeFile(file.path, opts) to 0L
            }
            mime.startsWith("video/") || mime.startsWith("audio/") -> {
                val r = android.media.MediaMetadataRetriever()
                try {
                    r.setDataSource(file.path)
                    val dur = r.extractMetadata(
                        android.media.MediaMetadataRetriever
                            .METADATA_KEY_DURATION)
                        ?.toLongOrNull() ?: 0L
                    val bmp = when {
                        mime.startsWith("audio/") ->
                            r.embeddedPicture?.let { bytes ->
                                android.graphics.BitmapFactory
                                    .decodeByteArray(
                                        bytes, 0, bytes.size) }
                        Build.VERSION.SDK_INT >= 27 ->
                            r.getScaledFrameAtTime(0,
                                android.media.MediaMetadataRetriever
                                    .OPTION_CLOSEST_SYNC, 192, 192)
                        else -> null
                    }
                    bmp to dur
                } finally { runCatching { r.release() } }
            }
            else -> null to 0L
        }
    }.getOrDefault(null to 0L)
}

/** File row (section 8): 640 x 140, radius 26, 96 thumbnail
 *  with duration chip, name/meta, one more control. */
@Composable
private fun VaultFileRow(
    c: VaultCanvas, entry: VaultEntry, session: VaultSession?,
    enabled: Boolean, progressPercent: Int?,
    onTap: () -> Unit, onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val icon = when {
        entry.mime.startsWith("video/") -> Icons.Outlined.Movie
        entry.mime.startsWith("audio/") -> Icons.Outlined.MusicNote
        entry.mime.startsWith("image/") -> Icons.Outlined.Image
        else -> Icons.Outlined.Description
    }
    var thumb by remember(entry.id) {
        mutableStateOf(VaultThumbCache.get(entry.id)) }
    LaunchedEffect(entry.id, entry.moved) {
        if (thumb == null && entry.moved) {
            val f = session?.thumbSource(entry)
            if (f != null) {
                val loaded = withContext(Dispatchers.IO) {
                    loadVaultThumb(f, entry.mime) }
                VaultThumbCache.put(entry.id, loaded)
                thumb = loaded
            }
        }
    }
    val durationMs = thumb?.second ?: 0L
    val date = remember(entry.addedAt) {
        SimpleDateFormat("d MMM yyyy", Locale.getDefault())
            .format(Date(entry.addedAt))
    }
    val ext = entry.name.substringAfterLast('.', "")
        .takeIf { it.length in 1..5 }?.uppercase(Locale.US)
        ?: entry.mime.substringAfter('/', "")
            .uppercase(Locale.US)
    val meta = listOfNotNull(
        ext.ifBlank { null },
        if (durationMs > 0) fmtDuration(durationMs) else null,
        formatVaultBytes(entry.size),
        date,
        entry.folder.ifBlank { null },
    ).joinToString("  ·  ")
    Box(modifier = modifier.fillMaxWidth().height(c.d(140f))
        .clip(RoundedCornerShape(c.d(26f)))
        .background(VaultRowFill)
        .border(c.d(1f), VaultRowBorder,
            RoundedCornerShape(c.d(26f)))) {
        Row(verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxSize()
                .semantics {
                    contentDescription = "Open ${entry.name}"
                    role = Role.Button
                }
                .clickable(interactionSource = remember {
                    MutableInteractionSource() },
                    indication = null, enabled = enabled) { onTap() }
                .padding(start = c.d(24f), end = c.d(12f))) {
            // Thumbnail 96, radius 22, inset ring, duration chip.
            Box(modifier = Modifier.size(c.d(96f))
                .clip(RoundedCornerShape(c.d(22f)))
                .background(Color(0xFF14161B))
                .border(c.d(1f), Color.White.copy(alpha = 0.07f),
                    RoundedCornerShape(c.d(22f))),
                contentAlignment = Alignment.Center) {
                val bmp = thumb?.first
                if (bmp != null) {
                    Image(bmp.asImageBitmap(), null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop)
                } else {
                    Icon(icon, null,
                        tint = VaultAccent.copy(alpha = 0.78f),
                        modifier = Modifier.size(c.d(34f)))
                }
                if (durationMs > 0) {
                    Box(modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(c.d(7f))
                        .clip(RoundedCornerShape(c.d(8f)))
                        .background(Color.Black.copy(alpha = 0.76f))
                        .padding(horizontal = c.d(7f),
                            vertical = c.d(4f))) {
                        VaultText(fmtDuration(durationMs), c, 10.5f,
                            FontWeight.SemiBold, trackingEm = 0.02f,
                            color = VaultLabel)
                    }
                }
            }
            Spacer(Modifier.width(c.d(22f)))
            Column(modifier = Modifier.weight(1f)) {
                VaultText(entry.name, c, 19f, FontWeight.Medium,
                    trackingEm = -0.014f, color = VaultLabel,
                    modifier = Modifier.widthIn(max = c.d(430f)))
                Spacer(Modifier.height(c.d(7f)))
                VaultText(meta, c, 13.5f, color = VaultMuted)
            }
            // More control: 28 drawn inside a 64x96 hit area
            // (v2.7.8: 44 units wide was a ~21dp tap target).
            Box(contentAlignment = Alignment.CenterEnd,
                modifier = Modifier.size(c.d(64f), c.d(96f))
                    .semantics {
                        contentDescription =
                            "More options for ${entry.name}"
                        role = Role.Button
                    }
                    .clickable(interactionSource = remember {
                        MutableInteractionSource() },
                        indication = null, enabled = enabled) {
                        onMore() }) {
                Icon(Icons.Outlined.MoreVert, null,
                    tint = Color.White.copy(alpha = 0.38f),
                    modifier = Modifier.size(c.d(28f)))
            }
        }
        // Transient per-file progress on the row's bottom edge;
        // the status card above Add file carries the words.
        if (progressPercent != null) {
            val animated by animateFloatAsState(
                targetValue = progressPercent / 100f,
                animationSpec = tween(vaultAnimMs(260),
                    easing = VaultEStandard),
                label = "vaultRowProgress")
            LinearProgressIndicator(
                progress = { animated },
                color = VaultAccent,
                trackColor = Color.Transparent,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .fillMaxWidth().height(c.d(3f)))
        }
    }
}

/** Count-line bytes (section 17 shape: "6 files, 3.5 GB",
 *  "0 files, 0 bytes"). */
private fun vaultCountBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes bytes"
    bytes < 1024L * 1024 -> String.format(Locale.US, "%.1f KB",
        bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> String.format(Locale.US,
        "%.1f MB", bytes / (1024.0 * 1024))
    else -> String.format(Locale.US, "%.1f GB",
        bytes / (1024.0 * 1024 * 1024))
}

private fun vaultCountLine(entries: List<VaultEntry>): String {
    val n = entries.size
    val total = entries.sumOf { it.size }
    return if (n == 1) "1 file, ${vaultCountBytes(total)}"
        else "$n files, ${vaultCountBytes(total)}"
}

/** Auto-lock value shown on the menu row: the truth, in the
 *  section 11 vocabulary where it applies. */
private fun vaultAutoLockValue(ms: Long): String = when (ms) {
    0L -> "Immediately"
    -1L -> "On leave"
    30_000L -> "30s idle"
    60_000L -> "1 min idle"
    else -> "${ms / 60_000} min idle"
}

private fun formatVaultBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024))
    else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024 * 1024))
}

// ---------------------------------------------------------------------------
// Biometric unlock — Vault only (fingerprint + PIN fallback).
// Profile PINs never use this. The decoy cannot enable,
// disable or reveal it.
// ---------------------------------------------------------------------------

/**
 * Optional fingerprint/face unlock for the MAIN vault. Design: an
 * Android Keystore AES key that requires user authentication for every
 * use (and is invalidated if a new biometric is enrolled) wraps a copy
 * of the vault master key in vault/main/biometric.json. The PIN path is
 * untouched and always works; the decoy vault is PIN-only, and the
 * biometric option is only offered inside the main vault, so the decoy
 * UI reveals nothing. Honest limits: anyone whose fingerprint/face is
 * enrolled on this phone can open the main vault this way, and the
 * mere presence of the fingerprint button shows biometric unlock is on.
 */
object VaultBiometric {
    private const val ALIAS = "seb_vault_biometric"

    private fun file(ctx: Context) = File(Vault.mainDir(ctx), "biometric.json")

    fun isEnabled(ctx: Context): Boolean = file(ctx).exists()

    fun isAvailable(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        return runCatching {
            val bm = ctx.getSystemService(android.hardware.biometrics.BiometricManager::class.java)
            bm?.canAuthenticate() ==
                android.hardware.biometrics.BiometricManager.BIOMETRIC_SUCCESS
        }.getOrDefault(false)
    }

    private fun keyStore(): java.security.KeyStore =
        java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun storedAlias(ctx: Context): String = runCatching {
        JSONObject(file(ctx).readText()).optString("alias", ALIAS)
            .ifBlank { ALIAS }
    }.getOrDefault(ALIAS)

    private fun createKey(alias: String): javax.crypto.SecretKey {
        val gen = javax.crypto.KeyGenerator.getInstance(
            android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                alias,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or
                    android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(
                    android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(true)
                .setInvalidatedByBiometricEnrollment(true)
                .build())
        return gen.generateKey()
    }

    private fun prompt(
        activity: Activity, title: String, subtitle: String,
        cipher: Cipher,
        onSuccess: (Cipher) -> Unit, onError: (String) -> Unit
    ) {
        if (Build.VERSION.SDK_INT < 29) {
            onError("Biometric unlock needs Android 10 or newer"); return
        }
        val executor = androidx.core.content.ContextCompat.getMainExecutor(activity)
        val callback = object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(
                result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult
            ) {
                val c = result.cryptoObject?.cipher
                if (c != null) onSuccess(c) else onError("Biometric unlock failed")
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                // Always report: callers surface it on the PIN
                // pad and clear their fingerprint-busy guard,
                // including cancel / Use PIN.
                onError(when (errorCode) {
                    10, 13, 5 -> "Fingerprint cancelled — " +
                        "use your PIN"
                    else -> errString.toString()
                        .ifBlank { "Biometric unlock failed" }
                })
            }
        }
        val builder = android.hardware.biometrics.BiometricPrompt.Builder(activity)
            .setTitle(title)
            .setSubtitle(subtitle)
            .setNegativeButton("Use PIN", executor) { _, _ -> }
        runCatching { builder.build().authenticate(
            android.hardware.biometrics.BiometricPrompt.CryptoObject(cipher),
            android.os.CancellationSignal(), executor, callback) }
            .onFailure { onError("Biometric unlock is not available") }
    }

    /** Enable from an unlocked MAIN session; confirms with a biometric
     *  prompt. A NEW key alias is generated first and only swapped in
     *  on success, so a cancelled/failed prompt never destroys the
     *  previously working biometric unlock. */
    fun enable(
        activity: Activity, session: VaultSession,
        onDone: (Boolean, String) -> Unit
    ) {
        if (session.isDecoy) {
            onDone(false, "Fingerprint is unavailable right now")
            return
        }
        if (!isAvailable(activity)) {
            onDone(false, "No fingerprint/face is set up on this phone"); return
        }
        val oldAlias = storedAlias(activity)
        val newAlias = ALIAS + "_" + System.currentTimeMillis()
        runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, createKey(newAlias))
            prompt(activity, "Enable biometric unlock",
                "Confirm it's you to protect the Vault key", cipher,
                onSuccess = { authed ->
                    runCatching {
                        val master = session.masterKeyCopy()
                        try {
                            val wrapped = authed.doFinal(master)
                            val o = JSONObject()
                                .put("version", 2)
                                .put("alias", newAlias)
                                .put("iv", Vault.b64(authed.iv))
                                .put("wrappedMaster", Vault.b64(wrapped))
                            Vault.atomicWrite(file(activity),
                                o.toString().toByteArray(Charsets.UTF_8))
                        } finally { master.fill(0) }
                        // Swap complete: the old key can go now.
                        if (oldAlias != newAlias)
                            runCatching { keyStore().deleteEntry(oldAlias) }
                        onDone(true, "Biometric unlock on — PIN still works")
                    }.onFailure {
                        runCatching { keyStore().deleteEntry(newAlias) }
                        onDone(false, "Could not enable biometric unlock")
                    }
                },
                onError = {
                    runCatching { keyStore().deleteEntry(newAlias) }
                    onDone(false, it)
                })
        }.onFailure {
            runCatching { keyStore().deleteEntry(newAlias) }
            onDone(false, "Could not enable biometric unlock")
        }
    }

    fun disable(ctx: Context) {
        val alias = storedAlias(ctx)
        runCatching { file(ctx).delete() }
        runCatching { keyStore().deleteEntry(alias) }
        runCatching { keyStore().deleteEntry(ALIAS) }
    }

    /** Unlock the main vault with biometrics; PIN remains the fallback. */
    fun unlock(
        activity: Activity,
        onSession: (VaultSession) -> Unit, onError: (String) -> Unit
    ) {
        val invalidatedMsg = "Your fingerprint/face enrollment changed, so " +
            "biometric unlock was turned off. Unlock with your PIN, then " +
            "turn fingerprint on again inside the Vault."
        runCatching {
            val o = JSONObject(file(activity).readText())
            val alias = o.optString("alias", ALIAS).ifBlank { ALIAS }
            val iv = Vault.unb64(o.getString("iv"))
            val wrapped = Vault.unb64(o.getString("wrappedMaster"))
            val key = (keyStore().getEntry(alias, null)
                as? java.security.KeyStore.SecretKeyEntry)?.secretKey
                ?: throw VaultException("Biometric key is gone — use your PIN")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            try {
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            } catch (e: android.security.keystore.KeyPermanentlyInvalidatedException) {
                disable(activity)
                onError(invalidatedMsg)
                return
            }
            prompt(activity, "Unlock Vault", "Use your fingerprint or face", cipher,
                onSuccess = { authed ->
                    runCatching {
                        val master = authed.doFinal(wrapped)
                        onSession(Vault.unlockWithMasterKey(activity, master))
                    }.onFailure { e ->
                        if (e is android.security.keystore
                                .KeyPermanentlyInvalidatedException) {
                            disable(activity)
                            onError(invalidatedMsg)
                        } else {
                            onError("Biometric unlock failed — use your PIN")
                        }
                    }
                },
                onError = onError)
        }.onFailure { e ->
            if (e is android.security.keystore.KeyPermanentlyInvalidatedException) {
                disable(activity)
                onError(invalidatedMsg)
            } else {
                onError(e.message ?: "Biometric unlock failed — use your PIN")
            }
        }
    }
}

/** File-menu "Add to Vault": opens Vault, hides this file after unlock. */
object VaultOpenRequest {
    var seq by androidx.compose.runtime.mutableIntStateOf(0)
    /** Bumped after hide/restore so the library rescans at once. */
    var librarySeq by androidx.compose.runtime.mutableIntStateOf(0)
    var pendingUri: Uri? = null
    var pendingTitle: String = ""
    var pendingAtMs: Long = 0L
    /** A pending Add older than this is dropped, not sprung
     *  on the user at some later unlock. */
    const val PENDING_TTL_MS = 5 * 60 * 1000L
    fun request(uri: Uri, title: String) {
        pendingUri = uri; pendingTitle = title
        pendingAtMs = System.currentTimeMillis(); seq++
    }
    fun pendingExpired(nowMs: Long = System.currentTimeMillis()):
        Boolean = pendingUri != null &&
            vaultPendingExpired(pendingAtMs, nowMs)
    fun clearPending() {
        pendingUri = null; pendingTitle = ""; pendingAtMs = 0L
    }
}

internal fun vaultPendingExpired(
    requestedAtMs: Long, nowMs: Long,
): Boolean = requestedAtMs <= 0L ||
    nowMs - requestedAtMs > VaultOpenRequest.PENDING_TTL_MS

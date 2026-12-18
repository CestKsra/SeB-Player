package com.ksra.sebplayer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

/**
 * Robust avatar handling.
 *
 * v1 copied the picked file byte-for-byte and decoded it full-size for display.
 * A normal phone photo (e.g. 4000x3000, HEIC/WebP, EXIF-rotated) then decoded
 * to null / OOM in the tiny avatar circle, so the pick appeared to do nothing.
 *
 * Here the picked image is decoded sampled (max 1024px), EXIF rotation is
 * applied, and it is re-encoded as a small JPEG written atomically
 * (temp file + rename) and verified decodable before success is reported.
 *
 * Canonical home (code140): filesDir/avatars/<profileId>.jpg — internal
 * storage, never a content:// URI (its grant dies with the picker) and
 * never cacheDir (the system clears it). Every existing display still
 * reads the legacy filesDir/avatar_<id>.jpg (Profile.avatarFileFor in
 * Settings.kt), so a save mirrors the same JPEG there until that path
 * is repointed; [loadFor] prefers the new home and falls back to the
 * legacy file, so photos set by older builds keep showing.
 */
object Avatar {
    private const val MAX_PX = 1024

    /**
     * Bumped on every successful save/remove. Compose displays key
     * their bitmap load on this, so a new photo appears everywhere
     * at once instead of waiting for a relaunch (the stale-avatar
     * half of "can't set profile photo", code139).
     */
    @Volatile var revision: Int = 0
        private set

    private fun bumpRevision() { revision++ }

    /** Pure: sanitized file name for a profile id (ids can come
     *  from a restored backup, so never trust them as paths). */
    internal fun fileNameFor(profileId: String): String =
        profileId.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(64).ifBlank { "profile" } + ".jpg"

    /** Canonical avatar file: filesDir/avatars/<profileId>.jpg. */
    fun fileFor(ctx: Context, profileId: String): File =
        File(File(ctx.applicationContext.filesDir, "avatars"),
            fileNameFor(profileId))

    /** Legacy location every pre-code140 display reads. */
    fun legacyFileFor(ctx: Context, profileId: String): File =
        File(ctx.applicationContext.filesDir,
            "avatar_" + fileNameFor(profileId))

    /** The file a display should load: new home first, legacy
     *  fallback (photo set before code140), new home if neither
     *  exists yet. */
    fun existingFileFor(ctx: Context, profileId: String): File {
        val current = fileFor(ctx, profileId)
        if (current.exists() && current.length() > 0) return current
        val legacy = legacyFileFor(ctx, profileId)
        return if (legacy.exists() && legacy.length() > 0) legacy
            else current
    }

    /** Load a profile's photo from wherever it actually is. */
    fun loadFor(ctx: Context, profileId: String,
                maxPx: Int = MAX_PX): Bitmap? =
        load(existingFileFor(ctx, profileId), maxPx)

    /**
     * Save a picked photo for [profileId] end to end: copy out of
     * the picker URI now (the grant is temporary), downscale,
     * JPEG into filesDir/avatars/, mirror to the legacy path,
     * bump [revision]. Returns null on success, else the exact
     * reason to show the user. Blocking — call from IO.
     */
    fun saveForProfile(ctx: Context, uri: Uri,
                       profileId: String): String? {
        val dest = fileFor(ctx, profileId)
        val why = saveFromUriReason(ctx, uri, dest)
        if (why != null) return why
        // Mirror for displays still reading the legacy path. A
        // mirror failure does not fail the save — the canonical
        // file is in place — but it is logged, not swallowed.
        runCatching {
            val legacy = legacyFileFor(ctx, profileId)
            dest.inputStream().use { input ->
                FileOutputStream(legacy).use { input.copyTo(it) } }
        }.onFailure {
            DiagnosticsLog.error(ctx, "avatar legacy mirror", it) }
        bumpRevision()
        return null
    }

    /** Remove a profile's photo from both homes. True if a photo
     *  was there and is now gone from both. */
    fun removeForProfile(ctx: Context, profileId: String): Boolean {
        val current = fileFor(ctx, profileId)
        val legacy = legacyFileFor(ctx, profileId)
        val had = current.exists() || legacy.exists()
        val gone = (!current.exists() || current.delete()) &&
            (!legacy.exists() || legacy.delete())
        if (had && gone) bumpRevision()
        return had && gone
    }

    /** Returns true only if a verified avatar JPEG is now in place. */
    fun saveFromUri(ctx: Context, uri: Uri, dest: File): Boolean =
        saveFromUriReason(ctx, uri, dest) == null

    /**
     * Same save, but returns the reason it failed instead of a bare
     * false (null = saved). Every silent `return false` in the old
     * path became a sentence the caller can show: a pick that does
     * nothing is indistinguishable from a broken app (tester
     * report 2026-12-15, jpeg/jpg/png all "failed").
     */
    fun saveFromUriReason(ctx: Context, uri: Uri,
                          dest: File): String? {
        // OpenDocument grants are persistable; take the grant so a
        // deferred save (create-profile submits after picking)
        // still reads after the picker activity is gone. GetContent
        // grants are not persistable and throw — caught, the copy
        // below happens immediately either way.
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return try {
            // Streamed sampled decode (v2.6.0): never load whole a
            // possibly huge photo into memory. Three short streams:
            // bounds, EXIF, sampled decode.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val boundsStream = ctx.contentResolver.openInputStream(uri)
                ?: return "Could not open that file. Pick the photo again."
            boundsStream.use {
                BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                // Some OEM/cloud providers hand back a stream whose
                // bounds decode reports -1 for a perfectly good
                // JPEG/PNG. The old code stopped here with "not an
                // image" and never tried the byte path — a pick
                // that always fails on that phone. Retry from
                // bounded bytes before giving up.
                val fromBytes = decodeFromBytes(ctx, uri)
                    ?: return "That file is not an image this phone " +
                        "can read. Try a JPG or PNG photo."
                return writeJpeg(fromBytes.first, fromBytes.second,
                    dest)
            }
            val orientation = runCatching {
                ctx.contentResolver.openInputStream(uri)?.use {
                    ExifInterface(it).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL) }
            }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, MAX_PX)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bitmap = ctx.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts) }
                ?: decodeFromBytes(ctx, uri)?.first
                ?: return "That photo could not be decoded. " +
                    "Try a JPG or PNG."
            return writeJpeg(bitmap, orientation, dest)
        } catch (e: OutOfMemoryError) {
            "That photo is too large for this phone's memory. " +
                "Try a smaller one."
        } catch (e: Exception) {
            "Could not use that photo (" +
                (e.javaClass.simpleName) + "). Try a JPG or PNG."
        }
    }


    /**
     * Bounded byte-path decode for providers whose streams defeat
     * BitmapFactory (bounds -1, sampled decode null). Returns the
     * bitmap + EXIF orientation, or null. Cap 32 MB: a photo
     * larger than that is not an avatar this phone can decode.
     */
    private fun decodeFromBytes(ctx: Context,
                                uri: Uri): Pair<Bitmap, Int>? =
        runCatching {
            val bytes = ctx.contentResolver.openInputStream(uri)
                ?.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(64 * 1024)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > 32 * 1024 * 1024) return null
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                } ?: return null
            if (bytes.isEmpty()) return null
            val orientation = runCatching {
                ExifInterface(java.io.ByteArrayInputStream(bytes))
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL)
            }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
            val bounds = BitmapFactory.Options()
                .apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                bounds)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = if (bounds.outWidth > 0)
                    sampleSize(bounds.outWidth, bounds.outHeight,
                        MAX_PX) else 1
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0,
                bytes.size, opts)
                ?: if (android.os.Build.VERSION.SDK_INT >= 28)
                    android.graphics.ImageDecoder.decodeBitmap(
                        android.graphics.ImageDecoder.createSource(
                            java.nio.ByteBuffer.wrap(bytes)),
                        // SOFTWARE, always: ImageDecoder hands
                        // back a hardware Bitmap by default, and
                        // every later step (rotate, scale,
                        // compress) throws on a hardware bitmap,
                        // so the OEM-picker path failed 100% of
                        // the time on API 28+ (2026-12-15).
                        android.graphics.ImageDecoder
                            .OnHeaderDecodedListener { d, _, _ ->
                                d.allocator = android.graphics
                                    .ImageDecoder.ALLOCATOR_SOFTWARE
                                d.setTargetSampleSize(
                                    opts.inSampleSize) })
                else null
            bmp?.let { it to orientation }
        }.getOrNull()

    /**
     * Rotate, downscale to <=1024, write JPEG atomically
     * (temp + verify-decode + rename) to [dest]. Null = saved
     * and verified; else the reason. Owns/recycles [bitmap].
     */
    private fun writeJpeg(bitmap: Bitmap, orientation: Int,
                          dest: File): String? {
        val rotated = applyExifRotation(orientation, bitmap)
        val scaled = scaleToMax(rotated, MAX_PX)
        try {
            val parent = dest.parentFile
            if (parent != null && !parent.exists() &&
                !parent.mkdirs() && !parent.exists())
                return "Could not save that photo. Is the phone " +
                    "storage full?"
            val tmp = File(parent, dest.name + ".tmp")
            FileOutputStream(tmp).use { out ->
                if (!scaled.compress(Bitmap.CompressFormat.JPEG,
                        88, out)) {
                    tmp.delete()
                    return "Could not save that photo. Is the " +
                        "phone storage full?"
                }
                out.flush()
            }
            // Verify the written file really decodes before
            // replacing the old avatar.
            val check = decodeFileSampled(tmp, MAX_PX)
            if (check == null) {
                tmp.delete()
                return "The saved photo could not be read back. " +
                    "Try another one."
            }
            check.recycle()
            if (dest.exists() && !dest.delete()) {
                tmp.delete()
                return "Could not replace the old photo. Try again."
            }
            if (!tmp.renameTo(dest)) {
                // Fallback if rename in the same dir fails.
                tmp.inputStream().use { input ->
                    FileOutputStream(dest).use { input.copyTo(it) }
                }
                tmp.delete()
            }
            val verify = decodeFileSampled(dest, MAX_PX)
            val ok = dest.exists() && dest.length() > 0 &&
                verify != null
            verify?.recycle()
            if (!ok) return "The photo did not save. Try again."
            bumpRevision()
            return null
        } finally {
            if (scaled !== rotated) scaled.recycle()
            if (rotated !== bitmap) rotated.recycle()
            bitmap.recycle()
        }
    }

    /** Sampled decode for display; never loads a full-size photo into memory. */
    fun load(file: File, maxPx: Int = MAX_PX): Bitmap? {
        if (!file.exists() || file.length() == 0L) return null
        return decodeFileSampled(file, maxPx)
    }

    private fun decodeFileSampled(file: File, maxPx: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxPx)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    /** Pure: power-of-two sample keeping the long edge
     *  >= maxPx where possible (never upscales). */
    internal fun sampleSize(width: Int, height: Int, maxPx: Int): Int {
        var sample = 1
        var w = width
        var h = height
        while (max(w, h) / 2 >= maxPx) {
            w /= 2; h /= 2; sample *= 2
        }
        return sample
    }

    private fun applyExifRotation(orientation: Int, bitmap: Bitmap): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
            else -> return bitmap
        }
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } catch (e: Exception) {
            bitmap
        } catch (e: OutOfMemoryError) {
            bitmap
        }
    }

    /** Pure: size after downscaling the long edge to <= maxPx,
     *  aspect kept, never below 1px, never upscaled. */
    internal fun scaledSize(width: Int, height: Int,
                            maxPx: Int): Pair<Int, Int> {
        val longest = max(width, height)
        if (longest <= maxPx || longest <= 0) return width to height
        val ratio = maxPx.toFloat() / longest
        return max(1, (width * ratio).toInt()) to
            max(1, (height * ratio).toInt())
    }

    private fun scaleToMax(bitmap: Bitmap, maxPx: Int): Bitmap {
        val (w, h) = scaledSize(bitmap.width, bitmap.height, maxPx)
        if (w == bitmap.width && h == bitmap.height) return bitmap
        return try {
            Bitmap.createScaledBitmap(bitmap, w, h, true)
        } catch (e: Exception) {
            bitmap
        } catch (e: OutOfMemoryError) {
            bitmap
        }
    }
}

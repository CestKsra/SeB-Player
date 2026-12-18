package com.ksra.sebplayer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.net.Uri
import android.provider.MediaStore
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * One photo, as the mode needs it. Built from MediaStore, so nothing is
 * copied or re-indexed: the mode shows the device's own photos.
 */
data class PhotoItem(
    val id: Long,
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val dateAdded: Long,
    val width: Int = 0,
    val height: Int = 0,
    val bucket: String = "",
    val bucketId: Long = 0,
    /** Video length when the provider reports one; 0 for a still. The
     *  grid's duration pill is drawn only when this is above zero. */
    val durationMs: Long = 0,
)

/** One month of the library: its heading, and its days under it. */
data class PhotoMonth(val title: String, val count: Int, val days: List<PhotoGroup>)

/** A group of photos under one heading. */
data class PhotoGroup(val title: String, val count: Int, val photos: List<PhotoItem>)

/** A smart album: a rule, its live count, and whether it is on. */
data class SmartAlbum(val id: String, val label: String, val count: Int)

/** Organise settings. They shape Albums / smart collections /
 *  the swipe deck only — the Photos date grid always shows
 *  every photo in date order, untouched by rules. */
data class PhotoRules(
    val splitScreenshots: Boolean = true,
    val mergeDuplicates: Boolean = true,
)

/** One real album (MediaStore bucket): its card cover is the
 *  newest photo, and [photos] is the exact set the card opens. */
data class PhotoAlbum(
    val name: String,
    val count: Int,
    val bytes: Long,
    val cover: PhotoItem,
    val photos: List<PhotoItem>,
    /** MediaStore bucket id this album is; 0 for the split-out
     *  Screenshots album and name-fallback groups. */
    val bucketId: Long = 0,
)

object PhotosData {

    /** MediaStore images, newest first. Read-only, no copies. */
    fun load(ctx: Context): List<PhotoItem> {
        val out = mutableListOf<PhotoItem>()
        // DURATION only exists from 29 up, and only some providers fill
        // it for images; a missing column or a null cell reads as 0.
        val withDuration = Build.VERSION.SDK_INT >= 29
        val proj = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.BUCKET_ID,
        ) + if (withDuration) arrayOf(MediaStore.MediaColumns.DURATION)
            else emptyArray<String>()
        runCatching {
            ctx.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, proj, null, null,
                MediaStore.Images.Media.DATE_ADDED + " DESC",
            )?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val iName = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val iSize = c.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
                val iDate = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
                val iW = c.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
                val iH = c.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
                val iBucket = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                val iBucketId = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_ID)
                val iDur = if (withDuration)
                    c.getColumnIndex(MediaStore.MediaColumns.DURATION) else -1
                while (c.moveToNext()) {
                    val id = c.getLong(iId)
                    out.add(
                        PhotoItem(
                            id = id,
                            uri = Uri.withAppendedPath(
                                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.toString()),
                            name = c.getString(iName) ?: "",
                            sizeBytes = c.getLong(iSize),
                            dateAdded = c.getLong(iDate) * 1000L,
                            width = c.getInt(iW),
                            height = c.getInt(iH),
                            bucket = c.getString(iBucket) ?: "",
                            bucketId = c.getLong(iBucketId),
                            durationMs = if (iDur >= 0)
                                c.getLong(iDur).coerceAtLeast(0L) else 0L,
                        )
                    )
                }
            }
        }
        return out
    }

    /** "Today" / "Yesterday" / a date. The section header. */
    fun dayLabel(dateAdded: Long, now: Long = System.currentTimeMillis()): String {
        val cal = Calendar.getInstance().apply { timeInMillis = dateAdded }
        val today = Calendar.getInstance()
        val yest = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        fun sameDay(a: Calendar, b: Calendar) =
            a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
                a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
        return when {
            sameDay(cal, today) -> "Today"
            sameDay(cal, yest) -> "Yesterday"
            else -> SimpleDateFormat("d MMMM yyyy", if (Settings.isArabic) Locale("ar") else Locale.ENGLISH).format(Date(dateAdded))
        }
    }

    /** Screenshot / camera / WhatsApp / download, from the file name. */
    fun sourceOf(name: String): String {
        val n = name.lowercase()
        return when {
            n.startsWith("screenshot") || n.contains("screenshot") -> "Screenshots"
            n.contains("wa0") || n.contains("whatsapp") -> "WhatsApp"
            n.contains("img_") || n.contains("dsc") -> "Camera"
            n.contains("download") -> "Downloads"
            else -> "Other sources"
        }
    }

    /** Same name + size = the same photo twice; keep the first. */
    fun dedupe(photos: List<PhotoItem>): List<PhotoItem> =
        photos.distinctBy { it.name to it.sizeBytes }

    /**
     * Real albums for the Albums tab: one card per MediaStore
     * bucket, biggest first. [splitScreenshots] gives screenshots
     * their own album instead of burying them in their bucket.
     * Cards only — the photos themselves live inside the album.
     */
    fun albums(
        photos: List<PhotoItem>,
        splitScreenshots: Boolean,
    ): List<PhotoAlbum> = photos
        // Group by bucketId, not bucket name: different folders
        // that share a display name (two "Camera", two
        // "Download") are different albums and must not merge
        // into one card. Name is only the fallback when the
        // provider gave no id.
        .groupBy {
            when {
                splitScreenshots &&
                    sourceOf(it.name) == "Screenshots" -> "screens"
                it.bucketId != 0L -> "id:" + it.bucketId
                else -> "name:" + it.bucket.ifBlank { "No album" }
            }
        }
        .map { (key, inAlbum) ->
            val sorted = inAlbum.sortedByDescending { it.dateAdded }
            PhotoAlbum(
                name = if (key == "screens") "Screenshots"
                    else sorted.first().bucket.ifBlank { "No album" },
                count = sorted.size,
                bytes = sorted.sumOf { it.sizeBytes },
                cover = sorted.first(),
                photos = sorted,
                bucketId = if (key.startsWith("id:"))
                    sorted.first().bucketId else 0L,
            )
        }
        .sortedWith(compareByDescending<PhotoAlbum> { it.count }
            .thenBy { it.name.lowercase() }
            .thenBy { it.bucketId })

    /** The exact subset a smart collection opens, so its count
     *  and the grid it leads to can never disagree. */
    fun smartPhotos(id: String, photos: List<PhotoItem>): List<PhotoItem> =
        when (id) {
            "screens" -> photos.filter { sourceOf(it.name) == "Screenshots" }
            "wa" -> photos.filter { sourceOf(it.name) == "WhatsApp" }
            "cam" -> photos.filter { sourceOf(it.name) == "Camera" }
            "best" -> photos.filter {
                it.width >= 1080 && it.sizeBytes > 400_000 }
            "large" -> photos.filter {
                sourceOf(it.name) == "Screenshots" && it.sizeBytes > 200_000 }
            "recent" -> photos.filter {
                System.currentTimeMillis() - it.dateAdded <
                    7L * 24 * 60 * 60 * 1000 }
            else -> emptyList()
        }

    /** The six smart collections, counted from the real photos. */
    fun smartAlbums(photos: List<PhotoItem>): List<SmartAlbum> =
        listOf(
            "screens" to "Screenshots",
            "wa" to "WhatsApp",
            "cam" to "Camera",
            "best" to "Best",
            "large" to "Large screenshots",
            "recent" to "Recent",
        ).map { (id, label) ->
            SmartAlbum(id, label, smartPhotos(id, photos).size)
        }

    /** How many photos the device holds. Counts rows, reads no cells. */
    fun count(ctx: Context): Int = runCatching {
        ctx.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Images.Media._ID), null, null, null,
        )?.use { it.count } ?: 0
    }.getOrDefault(0)

    /** "December 2026": the amber month heading over a run of days. */
    fun monthLabel(dateAdded: Long): String =
        SimpleDateFormat("MMMM yyyy", if (Settings.isArabic) Locale("ar") else Locale.ENGLISH).format(Date(dateAdded))

    /** Which month a photo belongs to; grouping key only. */
    private fun monthKey(dateAdded: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = dateAdded }
        return "${c.get(Calendar.YEAR)}-${c.get(Calendar.MONTH)}"
    }

    /** "17 December" under the month, or Today / Yesterday for the
     *  last two days. The year lives on the month heading. */
    fun dayHeader(dateAdded: Long,
                  now: Long = System.currentTimeMillis()): String {
        val cal = Calendar.getInstance().apply { timeInMillis = dateAdded }
        val today = Calendar.getInstance().apply { timeInMillis = now }
        val yest = Calendar.getInstance().apply {
            timeInMillis = now; add(Calendar.DAY_OF_YEAR, -1) }
        fun sameDay(a: Calendar, b: Calendar) =
            a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
                a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
        return when {
            sameDay(cal, today) -> "Today"
            sameDay(cal, yest) -> "Yesterday"
            else -> SimpleDateFormat("d MMMM", if (Settings.isArabic) Locale("ar") else Locale.ENGLISH).format(Date(dateAdded))
        }
    }

    /** The library split into months, each month into days, newest first.
     *  Order is the order of [photos], so the caller's sort is kept. */
    fun months(photos: List<PhotoItem>): List<PhotoMonth> {
        val byMonth = LinkedHashMap<String, MutableList<PhotoItem>>()
        photos.forEach { p ->
            byMonth.getOrPut(monthKey(p.dateAdded)) { mutableListOf() }.add(p)
        }
        return byMonth.map { (_, inMonth) ->
            val byDay = LinkedHashMap<String, MutableList<PhotoItem>>()
            inMonth.forEach { p ->
                byDay.getOrPut(dayHeader(p.dateAdded)) { mutableListOf() }.add(p)
            }
            PhotoMonth(
                title = monthLabel(inMonth.first().dateAdded),
                count = inMonth.size,
                days = byDay.map { (title, list) ->
                    PhotoGroup(title, list.size, list)
                })
        }
    }

    /**
     * Thumbnail at roughly [maxPx]. loadThumbnail needs API 29+; below
     * that (minSdk 26) decode sampled from the stream instead. Call on IO.
     */
    // Scrolling the wall re-enters cells constantly; without this every
    // return re-decoded the same thumbnail on IO (the grid jank source).
    // Bounded by bytes, keyed by uri+size bucket so grid/swipe sizes
    // never serve each other's bitmap.
    private val thumbCache = object : android.util.LruCache<String, Bitmap>(
        24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            value.byteCount
    }

    fun thumb(ctx: Context, uri: Uri, maxPx: Int): Bitmap? {
        val key = "$uri@$maxPx"
        synchronized(thumbCache) { thumbCache.get(key)?.let { return it } }
        val bmp = thumbUncached(ctx, uri, maxPx)
        if (bmp != null) synchronized(thumbCache) { thumbCache.put(key, bmp) }
        return bmp
    }

    private fun thumbUncached(ctx: Context, uri: Uri, maxPx: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= 29) {
            runCatching {
                return ctx.contentResolver.loadThumbnail(
                    uri, android.util.Size(maxPx, maxPx), null)
            }
        }
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxPx &&
                bounds.outHeight / (sample * 2) >= maxPx) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            ctx.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts) }
        }.getOrNull()
    }

    /** Newest photo thumbnail for the home centre circle; null if none
     *  or no permission. One-row query, never loads the whole library. */
    fun latestThumb(ctx: Context, maxPx: Int = 512): Bitmap? = runCatching {
        ctx.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.BUCKET_DISPLAY_NAME), null, null,
            MediaStore.Images.Media.DATE_ADDED + " DESC",
        )?.use { c ->
            // Newest real photo, not a screenshot of the app itself.
            var fallback: Uri? = null
            var scanned = 0
            while (c.moveToNext() && scanned < 60) {
                scanned++
                val uri = Uri.withAppendedPath(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    c.getLong(0).toString())
                if (fallback == null) fallback = uri
                val name = c.getString(1) ?: ""
                val bucket = c.getString(2) ?: ""
                if (sourceOf(name) != "Screenshots" &&
                    !bucket.contains("screenshot", ignoreCase = true)) {
                    return@use thumb(ctx, uri, maxPx)
                }
            }
            fallback?.let { thumb(ctx, it, maxPx) }
        }
    }.getOrNull()

    /** "2.4 MB" / "812 KB" / "940 B" for the swipe card meta line. */
    fun fmtSize(bytes: Long): String = when {
        bytes >= 1_000_000 -> "%.1f MB".format(if (Settings.isArabic) Locale("ar") else Locale.ENGLISH, bytes / 1_000_000.0)
        bytes >= 1_000 -> "${bytes / 1_000} KB"
        else -> "$bytes B"
    }

    /** "17 Dec 2026" for the swipe card meta line. */
    fun fmtDate(dateAdded: Long): String =
        SimpleDateFormat("d MMM yyyy", if (Settings.isArabic) Locale("ar") else Locale.ENGLISH).format(Date(dateAdded))

}

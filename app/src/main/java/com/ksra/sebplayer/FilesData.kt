package com.ksra.sebplayer

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The kinds Files mode groups by. Labels are resolved in the UI
 *  from the app language, never baked in here. */
enum class FileKind { VIDEO, DOCUMENT, AUDIO, APP }

/**
 * One row in a Files rail. Built from the app's own scans: VideoItem
 * for video, DocItem for documents, and [FilesData.scanExtra] for
 * audio and apps/archives (the documents scan only returns
 * PDF/PPT/DOC/TXT, so audio and apps need their own real query).
 * [dateAddedMs] is always milliseconds — MediaStore DATE_ADDED is
 * seconds, and mixing the two is what made every date read 1970.
 */
data class FileRow(
    val id: String,
    val name: String,
    val kind: FileKind,
    /** Short type badge: PDF, PPT, DOCX, MP3, ZIP, APK… */
    val badge: String,
    val sizeBytes: Long,
    val dateAddedMs: Long,
    val durationMs: Long = 0L,
    val folder: String = "",
    val videoId: Long = -1L,
    val uri: Uri? = null,
    /** Full containing directory (relative path when that is all
     *  MediaStore exposes). Grouping by the leaf [folder] alone
     *  merged different folders that share a name — every
     *  "Camera", "Download" and "Documents" on the phone became
     *  one folder. Empty = only the leaf is known. */
    val path: String = "",
) {
    /** Grouping key for Folders: the full path, leaf as fallback. */
    val folderPath: String
        get() = path.trim('/').ifBlank { folder }
    /** Leaf name to show for [folderPath]. */
    val folderName: String
        get() = folderPath.substringAfterLast('/').ifBlank { folder }
    val isVideo: Boolean get() = kind == FileKind.VIDEO
    val isHidden: Boolean get() = name.startsWith(".")
    /** Display name without the extension, as in the reference. */
    val displayName: String
        get() = name.substringBeforeLast('.', name).ifBlank { name }
}

/** A rail: a kind (or one folder), its accent and its rows. The
 *  count pill always reads [rows].size, so it can never drift. */
data class FileRail(
    val kind: FileKind?,
    val folder: String = "",
    val accent: Color,
    val rows: List<FileRow>,
) {
    val count: Int get() = rows.size
    val key: String get() = kind?.name ?: "folder:$folder"
}

/** One slice of the storage bar, with its real file count. */
data class StorageSlice(
    val kind: FileKind,
    val bytes: Long,
    val color: Color,
    val count: Int,
)

/** The storage hero: real device used/free/total (StatFs) plus the
 *  per-kind slices from the scans. */
data class StorageSummary(
    val usedBytes: Long,
    val totalBytes: Long,
    val slices: List<StorageSlice>,
) {
    val freeBytes: Long get() = (totalBytes - usedBytes).coerceAtLeast(0L)
}

/** The six Space donut categories, in legend order. Each owns one
 *  fixed colour (see [FilesData.spaceColor]) so a slice and its
 *  legend row can never drift apart or share a colour. */
enum class SpaceCategory { APPS, PHOTOS, VIDEOS, AUDIO, DOCUMENTS, OTHER }

/** One donut slice: real measured bytes/count for its category.
 *  OTHER is the honest remainder (used − measured), so its count
 *  is unknown and stays 0; the legend shows size + percent only. */
data class SpaceSlice(
    val category: SpaceCategory,
    val bytes: Long,
    val count: Int,
    val color: Color,
)

/** The two categories the Files rails do not already measure:
 *  installed apps and photos, from [FilesData.scanSpaceExtras]. */
data class SpaceExtras(
    val appsBytes: Long = 0L,
    val appsCount: Int = 0,
    val photosBytes: Long = 0L,
    val photosCount: Int = 0,
)

/** The one active download shown on Files home, from the real
 *  LinkDownloads job. Null when nothing is downloading — the card
 *  is hidden, never faked. */
data class FileDownload(
    val name: String,
    val badge: String,
    /** 0..1, or -1 when the job honestly does not know yet. */
    val progress: Float,
    val speed: String,
    val eta: String,
    val doneBytes: Long,
    val totalBytes: Long,
)

/**
 * Files-mode preferences that have no home in Settings yet. Kept in
 * their own prefs file so the menu toggles are real and survive
 * restarts; every one of them changes what Files home renders.
 */
object FilesPrefs {
    private var ctx: Context? = null
    private var loaded = false

    var sort by mutableStateOf("Recent") // Recent | Name | Duration | Size
    var showHidden by mutableStateOf(false)
    var groupByFolder by mutableStateOf(false)
    var foldersFirst by mutableStateOf(true)
    var thumbnails by mutableStateOf(true)

    fun load(context: Context) {
        ctx = context.applicationContext
        if (loaded) return
        loaded = true
        val p = ctx!!.getSharedPreferences("seb_files_prefs", Context.MODE_PRIVATE)
        sort = p.getString("sort", "Recent") ?: "Recent"
        if (sort !in listOf("Recent", "Name", "Duration", "Size")) sort = "Recent"
        showHidden = p.getBoolean("showHidden", false)
        groupByFolder = p.getBoolean("groupByFolder", false)
        foldersFirst = p.getBoolean("foldersFirst", true)
        thumbnails = p.getBoolean("thumbnails", true)
    }

    fun save() {
        val c = ctx ?: return
        c.getSharedPreferences("seb_files_prefs", Context.MODE_PRIVATE).edit()
            .putString("sort", sort)
            .putBoolean("showHidden", showHidden)
            .putBoolean("groupByFolder", groupByFolder)
            .putBoolean("foldersFirst", foldersFirst)
            .putBoolean("thumbnails", thumbnails)
            .apply()
    }
}

object FilesData {

    private fun accent(kind: FileKind): Color = when (kind) {
        FileKind.VIDEO -> SebSectionAccent.video
        FileKind.DOCUMENT -> SebSectionAccent.documents
        FileKind.AUDIO -> SebSectionAccent.audio
        FileKind.APP -> SebSectionAccent.apps
    }

    /** MediaStore dates are seconds; file mtimes here were divided
     *  by 1000 too. Anything below ~2001 in ms is really seconds. */
    private fun toMs(raw: Long): Long =
        if (raw in 1 until 1_000_000_000_000L) raw * 1000L else raw

    private fun badgeOf(name: String, mime: String): String {
        val ext = name.substringAfterLast('.', "").uppercase(Locale.US)
        if (ext.length in 2..5) return ext
        return when {
            mime == "application/pdf" -> "PDF"
            mime.contains("presentation") -> "PPT"
            mime.contains("wordprocessing") || mime == "application/msword" -> "DOC"
            mime.startsWith("audio/") -> "MP3"
            mime.contains("android.package") -> "APK"
            mime.contains("zip") -> "ZIP"
            else -> "FILE"
        }
    }

    private fun kindOf(name: String, mime: String): FileKind {
        val n = name.lowercase(Locale.US)
        return when {
            mime.startsWith("audio/") ||
                n.endsWith(".mp3") || n.endsWith(".m4a") ||
                n.endsWith(".opus") || n.endsWith(".wav") ||
                n.endsWith(".flac") || n.endsWith(".ogg") -> FileKind.AUDIO
            mime.contains("android.package") ||
                n.endsWith(".apk") || n.endsWith(".xapk") ||
                n.endsWith(".zip") || n.endsWith(".rar") ||
                n.endsWith(".7z") -> FileKind.APP
            else -> FileKind.DOCUMENT
        }
    }

    /**
     * The reference rails, in order: Video, Documents, Audio, Apps.
     * Every rail is real items; an empty rail is dropped rather than
     * shown with a heading over nothing. Audio/apps rows arrive via
     * [withExtra] because the documents scan never returns them.
     */
    fun rails(videos: List<VideoItem>, docs: List<DocItem>): List<FileRail> {
        val videoRows = videos.map {
            FileRow(
                id = "v:${it.id}", name = it.name, kind = FileKind.VIDEO,
                badge = badgeOf(it.name, "video/*"),
                sizeBytes = it.sizeBytes, dateAddedMs = toMs(it.dateAdded),
                durationMs = it.durationMs, folder = it.folder,
                videoId = it.id, uri = it.uri, path = it.path,
            )
        }
        val docRows = docs.map {
            FileRow(
                id = "d:${it.uri}", name = it.name,
                kind = kindOf(it.name, it.mime),
                badge = badgeOf(it.name, it.mime),
                sizeBytes = it.sizeBytes, dateAddedMs = toMs(it.dateAdded),
                folder = it.folder, uri = it.uri,
                // Walked documents carry a file uri: its parent is
                // the real full path. MediaStore rows only expose
                // the leaf through DocItem, so they fall back to it.
                path = if (it.uri.scheme == "file")
                    it.uri.path?.substringBeforeLast('/', "") ?: ""
                else "",
            )
        }
        return listOf(
            FileKind.VIDEO, FileKind.DOCUMENT, FileKind.AUDIO, FileKind.APP,
        ).mapNotNull { kind ->
            val rows = (if (kind == FileKind.VIDEO) videoRows
                else docRows.filter { it.kind == kind })
                .sortedByDescending { it.dateAddedMs }
            rows.takeIf { it.isNotEmpty() }
                ?.let { FileRail(kind, accent = accent(kind), rows = it) }
        }
    }

    /** Merge the audio/apps scan into the rails, keeping rail order
     *  and de-duplicating by uri so nothing shows twice. */
    fun withExtra(rails: List<FileRail>, extra: List<FileRow>): List<FileRail> {
        if (extra.isEmpty()) return rails
        val seen = rails.flatMap { it.rows }.map { it.id }.toMutableSet()
        val fresh = extra.filter { seen.add(it.id) }
        if (fresh.isEmpty()) return rails
        return listOf(
            FileKind.VIDEO, FileKind.DOCUMENT, FileKind.AUDIO, FileKind.APP,
        ).mapNotNull { kind ->
            val rows = ((rails.firstOrNull { it.kind == kind }?.rows
                ?: emptyList()) + fresh.filter { it.kind == kind })
                .sortedByDescending { it.dateAddedMs }
            rows.takeIf { it.isNotEmpty() }
                ?.let { FileRail(kind, accent = accent(kind), rows = it) }
        }
    }

    /**
     * Real audio + apps/archives scan. Audio comes from
     * MediaStore.Audio (READ_MEDIA_AUDIO is already declared);
     * apps/archives from the Files collection by extension, plus a
     * bounded walk of the folders they actually land in when the
     * app holds all-files access. Bounded and failure-quiet: a
     * denied query returns what it could read, never a crash.
     */
    fun scanExtra(ctx: Context): List<FileRow> {
        val out = mutableListOf<FileRow>()
        // --- audio ---
        runCatching {
            val pathCol = if (Build.VERSION.SDK_INT >= 29)
                MediaStore.Audio.Media.RELATIVE_PATH
            else MediaStore.Audio.Media.DATA
            val proj = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.MIME_TYPE,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.DATE_ADDED,
                MediaStore.Audio.Media.DURATION,
                pathCol,
            )
            ctx.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj, null, null,
                MediaStore.Audio.Media.DATE_ADDED + " DESC",
            )?.use { c ->
                while (c.moveToNext() && out.size < 500) {
                    val name = c.getString(1) ?: continue
                    val rawPath = c.getString(6) ?: ""
                    val fullPath = if (Build.VERSION.SDK_INT >= 29)
                        rawPath.trim('/')
                    else rawPath.substringBeforeLast('/', "")
                    val folder = fullPath.substringAfterLast('/')
                    out.add(FileRow(
                        id = "a:${c.getLong(0)}", name = name,
                        kind = FileKind.AUDIO,
                        badge = badgeOf(name, c.getString(2) ?: "audio/*"),
                        sizeBytes = c.getLong(3),
                        dateAddedMs = toMs(c.getLong(4)),
                        durationMs = c.getLong(5),
                        folder = folder,
                        uri = ContentUris.withAppendedId(
                            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                            c.getLong(0)),
                        path = fullPath,
                    ))
                }
            }
        }
        // --- apps / archives ---
        val seenApps = mutableSetOf<String>()
        runCatching {
            val uri = MediaStore.Files.getContentUri("external")
            val pathCol = if (Build.VERSION.SDK_INT >= 29)
                MediaStore.Files.FileColumns.RELATIVE_PATH
            else MediaStore.Files.FileColumns.DATA
            val proj = arrayOf(
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.MIME_TYPE,
                MediaStore.Files.FileColumns.SIZE,
                MediaStore.Files.FileColumns.DATE_ADDED,
                pathCol,
            )
            val sel = "(" + listOf("apk", "xapk", "zip", "rar", "7z")
                .joinToString(" OR ") {
                    "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?"
                } + ")"
            val args = arrayOf("%.apk", "%.xapk", "%.zip", "%.rar", "%.7z")
            ctx.contentResolver.query(
                uri, proj, sel, args,
                MediaStore.Files.FileColumns.DATE_ADDED + " DESC",
            )?.use { c ->
                var apps = 0
                while (c.moveToNext() && apps < 300) {
                    val name = c.getString(1) ?: continue
                    val size = c.getLong(3)
                    if (!seenApps.add(name.lowercase(Locale.US) + ":" + size)) continue
                    val rawPath = c.getString(5) ?: ""
                    val fullPath = if (Build.VERSION.SDK_INT >= 29)
                        rawPath.trim('/')
                    else rawPath.substringBeforeLast('/', "")
                    val folder = fullPath.substringAfterLast('/')
                    apps++
                    out.add(FileRow(
                        id = "p:${c.getLong(0)}", name = name,
                        kind = FileKind.APP,
                        badge = badgeOf(name, c.getString(2) ?: ""),
                        sizeBytes = size,
                        dateAddedMs = toMs(c.getLong(4)),
                        folder = folder,
                        uri = ContentUris.withAppendedId(uri, c.getLong(0)),
                        path = fullPath,
                    ))
                }
            }
        }
        if (Build.VERSION.SDK_INT < 30 ||
                android.os.Environment.isExternalStorageManager()) {
            val exts = setOf("apk", "xapk", "zip", "rar", "7z")
            val roots = listOfNotNull(
                android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS),
                android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOCUMENTS),
                File(android.os.Environment.getExternalStorageDirectory(),
                    "Telegram"),
            )
            for (root in roots) {
                if (!root.isDirectory) continue
                runCatching {
                    root.walkTopDown().maxDepth(3)
                        .filter { it.isFile &&
                            it.extension.lowercase(Locale.US) in exts &&
                            it.length() > 0 }
                        .take(200)
                        .forEach { f ->
                            val key = f.name.lowercase(Locale.US) +
                                ":" + f.length()
                            if (seenApps.add(key)) out.add(FileRow(
                                id = "p:${f.absolutePath}", name = f.name,
                                kind = FileKind.APP,
                                badge = badgeOf(f.name, ""),
                                sizeBytes = f.length(),
                                dateAddedMs = f.lastModified(),
                                folder = f.parentFile?.name ?: "",
                                uri = Uri.fromFile(f),
                                path = f.parentFile?.absolutePath ?: "",
                            ))
                        }
                }
            }
        }
        return out
    }

    /**
     * Storage by kind. Slice bytes/counts are the real scanned
     * items; used/total come from the device's own StatFs figures,
     * so the hero never invents a total. Audio/apps slices are
     * completed by [storageWithExtra] once that scan lands.
     */
    fun storage(
        ctx: Context,
        videos: List<VideoItem>,
        docs: List<DocItem>,
    ): StorageSummary {
        val docRows = docs.filter { kindOf(it.name, it.mime) == FileKind.DOCUMENT }
        val audioRows = docs.filter { kindOf(it.name, it.mime) == FileKind.AUDIO }
        val appRows = docs.filter { kindOf(it.name, it.mime) == FileKind.APP }
        val slices = listOf(
            StorageSlice(FileKind.VIDEO, videos.sumOf { it.sizeBytes },
                accent(FileKind.VIDEO), videos.size),
            StorageSlice(FileKind.DOCUMENT, docRows.sumOf { it.sizeBytes },
                accent(FileKind.DOCUMENT), docRows.size),
            StorageSlice(FileKind.AUDIO, audioRows.sumOf { it.sizeBytes },
                accent(FileKind.AUDIO), audioRows.size),
            StorageSlice(FileKind.APP, appRows.sumOf { it.sizeBytes },
                accent(FileKind.APP), appRows.size),
        )
        val stat = android.os.StatFs(
            android.os.Environment.getExternalStorageDirectory().path)
        val total = stat.blockCountLong * stat.blockSizeLong
        val free = stat.availableBlocksLong * stat.blockSizeLong
        val used = (total - free).coerceAtLeast(0L)
        return StorageSummary(usedBytes = used, totalBytes = total, slices = slices)
    }

    /** Fold the audio/apps scan into the legend so all four counts
     *  are the real scanned counts. */
    fun storageWithExtra(
        summary: StorageSummary,
        extra: List<FileRow>,
    ): StorageSummary {
        if (extra.isEmpty()) return summary
        val slices = summary.slices.map { slice ->
            val rows = extra.filter { it.kind == slice.kind }
            if (rows.isEmpty()) slice else slice.copy(
                bytes = slice.bytes + rows.sumOf { it.sizeBytes },
                count = slice.count + rows.size,
            )
        }
        return summary.copy(slices = slices)
    }

    /** One fixed colour per Space category — never the user accent,
     *  which could collide with a neighbour slice. */
    fun spaceColor(category: SpaceCategory): Color = when (category) {
        SpaceCategory.APPS -> Color(0xFF63B27A)
        SpaceCategory.PHOTOS -> Color(0xFFD98A6A)
        SpaceCategory.VIDEOS -> Color(0xFFE8A33D)
        SpaceCategory.AUDIO -> Color(0xFF9B7BE0)
        SpaceCategory.DOCUMENTS -> Color(0xFF5B84D6)
        SpaceCategory.OTHER -> Color(0xFF8A8F98)
    }

    /**
     * The donut's six slices from real measurements. [appsBytes]
     * is installed apps + APK/archive files, [photosBytes] the
     * MediaStore images total, the rest the deduped Files rails.
     * OTHER is exactly used − measured (never negative), so the
     * slices always add up to the device's real used space;
     * system files and app data/cache — which Android only
     * exposes with usage-access — honestly land in OTHER.
     */
    fun buildSpaceSlices(
        usedBytes: Long,
        appsBytes: Long, appsCount: Int,
        photosBytes: Long, photosCount: Int,
        videosBytes: Long, videosCount: Int,
        audioBytes: Long, audioCount: Int,
        documentsBytes: Long, documentsCount: Int,
    ): List<SpaceSlice> {
        val measured = listOf(
            SpaceCategory.APPS to (appsBytes to appsCount),
            SpaceCategory.PHOTOS to (photosBytes to photosCount),
            SpaceCategory.VIDEOS to (videosBytes to videosCount),
            SpaceCategory.AUDIO to (audioBytes to audioCount),
            SpaceCategory.DOCUMENTS to (documentsBytes to documentsCount),
        )
        val measuredBytes = measured.sumOf { it.second.first.coerceAtLeast(0L) }
        val otherBytes = (usedBytes - measuredBytes).coerceAtLeast(0L)
        return measured.map { (category, bytesCount) ->
            SpaceSlice(category, bytesCount.first.coerceAtLeast(0L),
                bytesCount.second.coerceAtLeast(0), spaceColor(category))
        } + SpaceSlice(SpaceCategory.OTHER, otherBytes, 0,
            spaceColor(SpaceCategory.OTHER))
    }

    /** A slice's share of used space, 0..1. The denominator is
     *  max(used, measured) so percentages can never pass 100%
     *  even if a scan briefly over-reads the StatFs figure. */
    fun spaceShare(bytes: Long, usedBytes: Long, measuredBytes: Long): Float {
        val total = maxOf(usedBytes, measuredBytes)
        if (total <= 0L || bytes <= 0L) return 0f
        return (bytes.toFloat() / total).coerceIn(0f, 1f)
    }

    /**
     * Real installed-apps + photos totals for the donut. Photos:
     * every MediaStore image's SIZE (permission-gated by Android
     * itself; without photo access only SeB's own images return
     * and the rest honestly stays in OTHER). Apps: base + split
     * APK sizes of user-installed packages — system APKs live on
     * the system partition, outside the StatFs used figure, so
     * counting them would inflate the donut past the disk.
     * Bounded and failure-quiet, like [scanExtra].
     */
    fun scanSpaceExtras(ctx: Context): SpaceExtras {
        var photosBytes = 0L
        var photosCount = 0
        runCatching {
            ctx.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media.SIZE), null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    photosBytes += c.getLong(0).coerceAtLeast(0L)
                    photosCount++
                }
            }
        }
        var appsBytes = 0L
        var appsCount = 0
        runCatching {
            val pm = ctx.packageManager
            @Suppress("DEPRECATION")
            val installed = pm.getInstalledApplications(0)
            for (app in installed) {
                val system = (app.flags and
                    android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
                val updatedSystem = (app.flags and
                    android.content.pm.ApplicationInfo
                        .FLAG_UPDATED_SYSTEM_APP) != 0
                if (system && !updatedSystem) continue
                var bytes = 0L
                app.sourceDir?.let { bytes += File(it).length() }
                app.splitSourceDirs?.forEach { bytes += File(it).length() }
                if (bytes > 0L) {
                    appsBytes += bytes
                    appsCount++
                }
            }
        }
        return SpaceExtras(appsBytes, appsCount, photosBytes, photosCount)
    }

    /** The first genuinely active download job, or null. Done /
     *  failed / cancelled / paused jobs never show the card. */
    fun activeDownload(): FileDownload? {
        val job = LinkDownloads.jobs.firstOrNull {
            val s = it.status.lowercase(Locale.US)
            !s.contains("done") && !s.contains("complete") &&
                !s.contains("fail") && !s.contains("error") &&
                !s.contains("cancel") && !s.contains("paused") &&
                !s.contains("queued")
        } ?: return null
        val name = job.directFileName.ifBlank {
            job.displayTitle.ifBlank {
                job.file?.name ?: job.url.substringAfterLast('/')
                    .substringBefore('?').ifBlank { "Download" }
            }
        }
        val progress = when {
            job.progress > 0f -> job.progress.coerceIn(0f, 1f)
            job.expectedBytes > 0 && job.doneBytes > 0 ->
                (job.doneBytes.toFloat() / job.expectedBytes).coerceIn(0f, 1f)
            else -> -1f
        }
        return FileDownload(
            name = name,
            badge = badgeOf(name, ""),
            progress = progress,
            speed = job.speed,
            eta = job.eta,
            doneBytes = job.doneBytes,
            totalBytes = job.expectedBytes,
        )
    }

    /** Clear the real thumbnail caches (memory + frame files).
     *  Returns how many cached frame files were removed. */
    fun clearThumbnails(ctx: Context): Int {
        runCatching { ThumbCache.cache.evictAll() }
        runCatching { ThumbCache.posters.evictAll() }
        var removed = 0
        runCatching {
            File(ctx.filesDir, "frames").listFiles()?.forEach {
                if (it.delete()) removed++
            }
        }
        return removed
    }

    /**
     * Files search match: name, badge, leaf folder and full path,
     * case-insensitive. Blank query matches everything. Pure/JVM.
     */
    fun matchesQuery(row: FileRow, query: String): Boolean {
        val q = query.trim()
        if (q.isBlank()) return true
        return row.name.contains(q, ignoreCase = true) ||
            row.displayName.contains(q, ignoreCase = true) ||
            row.badge.contains(q, ignoreCase = true) ||
            row.folderName.contains(q, ignoreCase = true) ||
            row.folderPath.contains(q, ignoreCase = true)
    }

    /** "63.1" — one decimal, Latin digits, for the storage hero. */
    fun gb(bytes: Long): String =
        String.format(Locale.US, "%.1f", bytes / (1024.0 * 1024 * 1024))

    /** "1.4 جيجا" / "620 ميجا" in Arabic, "1.4 GB" / "620 MB" in
     *  English — same real bytes either way. */
    fun size(bytes: Long, arabic: Boolean): String = when {
        bytes >= 1024L * 1024 * 1024 -> String.format(
            Locale.US, "%.1f %s", bytes / (1024.0 * 1024 * 1024),
            if (arabic) "جيجا" else "GB")
        bytes >= 1024L * 1024 -> String.format(
            Locale.US, "%.0f %s", bytes / (1024.0 * 1024),
            if (arabic) "ميجا" else "MB")
        bytes >= 1024L -> String.format(
            Locale.US, "%.0f %s", bytes / 1024.0,
            if (arabic) "كيلو" else "KB")
        else -> "$bytes " + if (arabic) "بايت" else "B"
    }

    /** "النهاردة" / "إمبارح" / "3 أيام" — "Today" / "Yesterday" /
     *  "3 days ago". [dateAddedMs] is milliseconds. */
    fun whenLabel(
        dateAddedMs: Long,
        arabic: Boolean,
        now: Long = System.currentTimeMillis(),
    ): String {
        if (dateAddedMs <= 0L) return ""
        val day = 24 * 60 * 60 * 1000L
        val diff = (now - dateAddedMs).coerceAtLeast(0L) / day
        return when {
            diff <= 0L -> if (arabic) "النهاردة" else "Today"
            diff == 1L -> if (arabic) "إمبارح" else "Yesterday"
            diff < 30L -> if (arabic) "$diff أيام" else "$diff days ago"
            else -> SimpleDateFormat("MMM yyyy", Locale.US)
                .format(Date(dateAddedMs))
        }
    }

    fun duration(ms: Long): String {
        if (ms <= 0) return ""
        val total = ms / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%d:%02d", m, s)
    }
}

package com.ksra.sebplayer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * CLOUD LIBRARY + SAFETY (Drive folder, auto-backup, storage-low,
 * undo). Honest shape: this app has no Google OAuth client ID, so
 * there is NO Google sign-in inside SeB and no Drive REST API here.
 * Instead the user picks a folder in the SYSTEM picker (Storage
 * Access Framework) — picking their Google Drive folder there hands
 * SeB a persisted content-URI permission through Android's Drive
 * documents provider. SeB then lists/streams/downloads/uploads via
 * DocumentsContract. Space is whatever the user's own Drive quota
 * is (15 GB on the free plan) — never "unlimited".
 *
 * Auto-backup reuses the existing backup payload verbatim
 * ([Store.exportJson], the same JSON BackupScreen/BackupQr export
 * and [Store.importJson] imports): a daily check on settings/cloud
 * open writes it locally and, when a cloud folder is connected,
 * into that folder too, keeping the last few copies.
 */

/** Pure decisions, no Android — unit-tested directly. */
object SebCloudLogic {
    const val LOW_FREE_BYTES: Long = 2L * 1024 * 1024 * 1024 // 2 GiB
    const val LOW_FREE_FRACTION: Double = 0.05 // or under 5% free
    const val CRITICAL_FREE_BYTES: Long = 500L * 1024 * 1024
    const val AUTO_BACKUP_INTERVAL_MS: Long = 24L * 60 * 60 * 1000
    const val KEEP_BACKUPS: Int = 5
    const val BACKUP_PREFIX: String = "seb-auto-backup-"
    const val UNDO_TIMEOUT_MS: Long = 6_000L

    private val VIDEO_EXT = setOf(
        "mp4", "mkv", "avi", "mov", "webm", "m4v", "ts", "3gp", "wmv")
    private val AUDIO_EXT = setOf(
        "mp3", "m4a", "flac", "ogg", "wav", "aac", "opus")

    fun isStorageLow(freeBytes: Long, totalBytes: Long): Boolean {
        if (totalBytes <= 0L) return false
        if (freeBytes < LOW_FREE_BYTES) return true
        return freeBytes.toDouble() / totalBytes.toDouble() <
            LOW_FREE_FRACTION
    }

    fun isStorageCritical(freeBytes: Long): Boolean =
        freeBytes in 0 until CRITICAL_FREE_BYTES

    /** Due when never backed up, or the interval has fully passed.
     *  A clock moved backwards (last in the future) is not due. */
    fun backupDue(lastBackupAt: Long, now: Long,
                  intervalMs: Long = AUTO_BACKUP_INTERVAL_MS): Boolean =
        lastBackupAt <= 0L || now - lastBackupAt >= intervalMs

    fun backupFileName(nowMs: Long): String =
        BACKUP_PREFIX + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
            .format(Date(nowMs)) + ".json"

    fun isBackupName(name: String): Boolean =
        name.startsWith(BACKUP_PREFIX) && name.endsWith(".json")

    /** Names to delete so only the newest [keep] backups remain.
     *  Timestamped names sort chronologically as plain strings. */
    fun backupsToPrune(names: List<String>,
                       keep: Int = KEEP_BACKUPS): List<String> =
        names.filter { isBackupName(it) }.sortedDescending()
            .drop(keep.coerceAtLeast(0))

    fun isVideoName(name: String, mime: String): Boolean =
        mime.startsWith("video/") ||
            name.substringAfterLast('.', "").lowercase(Locale.US) in
            VIDEO_EXT

    fun isAudioName(name: String, mime: String): Boolean =
        mime.startsWith("audio/") ||
            name.substringAfterLast('.', "").lowercase(Locale.US) in
            AUDIO_EXT

    fun isMediaName(name: String, mime: String): Boolean =
        isVideoName(name, mime) || isAudioName(name, mime)

    /** Safe single-segment file name for an offline copy. */
    fun offlineFileName(name: String): String {
        val clean = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim().trim('.')
        return clean.ifBlank { "cloud-media" }
    }
}

/** One media file inside the connected cloud folder. [uri] is a
 *  content URI from the documents provider (Drive when the user
 *  picked a Drive folder) — playable/openable as-is. */
data class SebCloudItem(
    val name: String,
    val uri: Uri,
    val mime: String,
    val sizeBytes: Long,
    val modifiedMs: Long,
    val folder: String,
) {
    val isVideo: Boolean
        get() = SebCloudLogic.isVideoName(name, mime)
}

object SebCloud {
    private const val PREFS = "seb_cloud"
    private const val KEY_TREE = "treeUri"
    private const val KEY_NAME = "folderName"
    private const val KEY_AUTO = "autoBackup"
    private const val KEY_LAST = "lastBackupAt"
    private const val KEY_LAST_WHERE = "lastBackupWhere"

    /** Display name of the connected folder, null = not connected.
     *  Account-agnostic on purpose: SAF never tells us which Google
     *  account owns the folder, so we never claim one. */
    var connectedName by mutableStateOf<String?>(null)
        private set
    var autoBackup by mutableStateOf(true)
        private set
    var lastBackupAt by mutableStateOf(0L)
        private set
    /** "local" | "local+cloud" | "" — where the last backup went. */
    var lastBackupWhere by mutableStateOf("")
        private set

    @Volatile private var backingUp = false

    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        val p = prefs(ctx)
        connectedName = p.getString(KEY_NAME, null)
            ?.takeIf { p.getString(KEY_TREE, null) != null }
        autoBackup = p.getBoolean(KEY_AUTO, true)
        lastBackupAt = p.getLong(KEY_LAST, 0L)
        lastBackupWhere = p.getString(KEY_LAST_WHERE, "") ?: ""
    }

    fun treeUri(ctx: Context): Uri? =
        prefs(ctx).getString(KEY_TREE, null)?.let { Uri.parse(it) }

    /** True only while Android still holds our persisted grant —
     *  if the user revoked it in system settings we say so instead
     *  of pretending the folder is still connected. */
    fun hasGrant(ctx: Context): Boolean {
        val tree = treeUri(ctx) ?: return false
        return ctx.contentResolver.persistedUriPermissions.any {
            it.uri == tree && it.isReadPermission
        }
    }

    fun folderDisplayName(ctx: Context, tree: Uri): String =
        runCatching {
            val doc = DocumentsContract.buildDocumentUriUsingTree(
                tree, DocumentsContract.getTreeDocumentId(tree))
            ctx.contentResolver.query(doc, arrayOf(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: Settings.tr("Cloud folder", "فولدر السحابة")

    /** Persist the picked folder (read+write so uploads/backups can
     *  land in it). Returns false if the provider refused a
     *  persistable grant — the caller must surface that, not fake
     *  a connection that dies on restart. */
    fun connect(ctx: Context, tree: Uri): Boolean {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val ok = runCatching {
            ctx.contentResolver.takePersistableUriPermission(tree, flags)
            true
        }.getOrDefault(false)
        if (!ok) return false
        val name = folderDisplayName(ctx, tree)
        prefs(ctx).edit().putString(KEY_TREE, tree.toString())
            .putString(KEY_NAME, name).apply()
        connectedName = name
        return true
    }

    /** Forget the folder. [releaseGrant] false keeps the persisted
     *  permission alive so an Undo can reconnect for real; the undo
     *  expiry path releases it. */
    fun disconnect(ctx: Context, releaseGrant: Boolean = true) {
        val tree = treeUri(ctx)
        prefs(ctx).edit().remove(KEY_TREE).remove(KEY_NAME).apply()
        connectedName = null
        if (releaseGrant && tree != null) runCatching {
            ctx.contentResolver.releasePersistableUriPermission(
                tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
    }

    fun setAutoBackup(ctx: Context, on: Boolean) {
        autoBackup = on
        prefs(ctx).edit().putBoolean(KEY_AUTO, on).apply()
    }

    /**
     * Bounded walk of the connected folder (depth 4, 500 media
     * items) via DocumentsContract. IO thread only. Empty when not
     * connected / grant revoked / provider error — callers show the
     * honest empty state, never invented rows.
     */
    fun listMedia(ctx: Context): List<SebCloudItem> {
        val tree = treeUri(ctx) ?: return emptyList()
        val out = mutableListOf<SebCloudItem>()
        fun walk(docId: String, folder: String, depth: Int) {
            if (depth > 4 || out.size >= 500) return
            val rows = mutableListOf<Array<String?>>()
            runCatching {
                val children = DocumentsContract
                    .buildChildDocumentsUriUsingTree(tree, docId)
                ctx.contentResolver.query(children, arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED),
                    null, null, null)?.use { c ->
                    while (c.moveToNext() && rows.size < 1000) rows +=
                        arrayOf(c.getString(0), c.getString(1),
                            c.getString(2),
                            runCatching { c.getLong(3).toString() }
                                .getOrNull(),
                            runCatching { c.getLong(4).toString() }
                                .getOrNull())
                }
            }
            for (r in rows) {
                if (out.size >= 500) return
                val id = r[0] ?: continue
                val name = r[1] ?: continue
                val mime = r[2] ?: ""
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    walk(id, if (folder.isBlank()) name
                        else "$folder/$name", depth + 1)
                    continue
                }
                if (!SebCloudLogic.isMediaName(name, mime)) continue
                out += SebCloudItem(
                    name = name,
                    uri = DocumentsContract
                        .buildDocumentUriUsingTree(tree, id),
                    mime = mime,
                    sizeBytes = r[3]?.toLongOrNull() ?: 0L,
                    modifiedMs = r[4]?.toLongOrNull() ?: 0L,
                    folder = folder)
            }
        }
        runCatching {
            walk(DocumentsContract.getTreeDocumentId(tree), "", 0) }
        return out.sortedWith(
            compareByDescending<SebCloudItem> { it.modifiedMs }
                .thenBy { it.name.lowercase(Locale.US) })
    }

    fun offlineDir(ctx: Context): File =
        File(ctx.filesDir, "cloud_offline").apply { mkdirs() }

    fun offlineFile(ctx: Context, item: SebCloudItem): File =
        File(offlineDir(ctx), SebCloudLogic.offlineFileName(item.name))

    /**
     * Copy a cloud item into app storage for offline play. Refuses
     * up front when the known size would not fit the real free
     * space; a partial copy is deleted, never left as a "download".
     * IO thread only. [onBytes] reports real copied bytes.
     */
    fun downloadOffline(ctx: Context, item: SebCloudItem,
                        onBytes: (Long) -> Unit = {}): File? {
        val info = sebStorageInfo()
        if (item.sizeBytes > 0 &&
            item.sizeBytes > info.freeBytes) return null
        val dest = offlineFile(ctx, item)
        val tmp = File(dest.parentFile, dest.name + ".part")
        val ok = runCatching {
            ctx.contentResolver.openInputStream(item.uri)?.use { input ->
                tmp.outputStream().use { output ->
                    val buf = ByteArray(256 * 1024)
                    var copied = 0L
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        output.write(buf, 0, n); copied += n
                        if (copied - lastReport >= 4L * 1024 * 1024) {
                            lastReport = copied; onBytes(copied)
                        }
                    }
                    onBytes(copied)
                }
            } ?: return null
            if (dest.exists()) dest.delete()
            tmp.renameTo(dest)
        }.getOrDefault(false)
        if (!ok) { tmp.delete(); return null }
        return dest
    }

    /**
     * Upload a local file (picked content URI) into the connected
     * folder root via DocumentsContract.createDocument. The bytes
     * count against the user's own Drive quota. IO thread only.
     */
    fun uploadFile(ctx: Context, src: Uri,
                   onBytes: (Long) -> Unit = {}): Boolean {
        val tree = treeUri(ctx) ?: return false
        val name = displayNameOf(ctx, src)
            ?: Settings.tr("Uploaded film", "فيلم مرفوع")
        val mime = ctx.contentResolver.getType(src)
            ?: "application/octet-stream"
        return runCatching {
            val parent = DocumentsContract.buildDocumentUriUsingTree(
                tree, DocumentsContract.getTreeDocumentId(tree))
            val created = DocumentsContract.createDocument(
                ctx.contentResolver, parent, mime, name)
                ?: return false
            ctx.contentResolver.openInputStream(src)?.use { input ->
                ctx.contentResolver.openOutputStream(created)
                    ?.use { output ->
                        val buf = ByteArray(256 * 1024)
                        var copied = 0L
                        var lastReport = 0L
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            output.write(buf, 0, n); copied += n
                            if (copied - lastReport >=
                                4L * 1024 * 1024) {
                                lastReport = copied; onBytes(copied)
                            }
                        }
                        onBytes(copied)
                    } ?: return false
            } ?: return false
            true
        }.getOrDefault(false)
    }

    fun displayNameOf(ctx: Context, uri: Uri): String? =
        runCatching {
            ctx.contentResolver.query(uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun localBackupDir(ctx: Context): File =
        File(ctx.filesDir, "auto-backup").apply { mkdirs() }

    /** Write the existing backup payload locally, prune to the
     *  newest few. Returns the file, or null on failure. */
    fun writeLocalBackup(ctx: Context, now: Long): File? =
        runCatching {
            val f = File(localBackupDir(ctx),
                SebCloudLogic.backupFileName(now))
            f.writeText(Store.exportJson(ctx))
            val names = localBackupDir(ctx).listFiles()
                ?.map { it.name } ?: emptyList()
            SebCloudLogic.backupsToPrune(names).forEach {
                File(localBackupDir(ctx), it).delete() }
            f
        }.getOrNull()

    /** Write the same payload into the connected cloud folder and
     *  prune older auto-backups there. False when not connected or
     *  the provider refuses (read-only folder, quota full…). */
    fun writeCloudBackup(ctx: Context, now: Long): Boolean {
        val tree = treeUri(ctx) ?: return false
        return runCatching {
            val parent = DocumentsContract.buildDocumentUriUsingTree(
                tree, DocumentsContract.getTreeDocumentId(tree))
            val created = DocumentsContract.createDocument(
                ctx.contentResolver, parent, "application/json",
                SebCloudLogic.backupFileName(now)) ?: return false
            ctx.contentResolver.openOutputStream(created)?.use {
                it.write(Store.exportJson(ctx).toByteArray()) }
                ?: return false
            pruneCloudBackups(ctx, tree)
            true
        }.getOrDefault(false)
    }

    private fun pruneCloudBackups(ctx: Context, tree: Uri) {
        runCatching {
            val rootId = DocumentsContract.getTreeDocumentId(tree)
            val children = DocumentsContract
                .buildChildDocumentsUriUsingTree(tree, rootId)
            val found = mutableListOf<Pair<String, String>>()
            ctx.contentResolver.query(children, arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    if (SebCloudLogic.isBackupName(name))
                        found += name to id
                }
            }
            val byName = found.toMap()
            SebCloudLogic.backupsToPrune(found.map { it.first })
                .forEach { name ->
                    byName[name]?.let { id ->
                        runCatching {
                            DocumentsContract.deleteDocument(
                                ctx.contentResolver,
                                DocumentsContract
                                    .buildDocumentUriUsingTree(tree, id))
                        }
                    }
                }
        }
    }

    /**
     * The auto-backup check: call on app/settings/cloud open (IO
     * thread). Writes at most once per interval unless [force];
     * local always, cloud too when connected. Only a successful
     * local write moves [lastBackupAt], so a failed attempt is
     * retried on the next open instead of silently skipped a day.
     */
    fun maybeAutoBackup(ctx: Context, force: Boolean = false,
                        now: Long = System.currentTimeMillis()): Boolean {
        load(ctx)
        if (!force && !autoBackup) return false
        if (!force && !SebCloudLogic.backupDue(lastBackupAt, now))
            return false
        if (backingUp) return false
        backingUp = true
        try {
            val local = writeLocalBackup(ctx, now) ?: return false
            val cloud = treeUri(ctx) != null &&
                writeCloudBackup(ctx, now)
            lastBackupAt = now
            lastBackupWhere = if (cloud) "local+cloud" else "local"
            prefs(ctx).edit().putLong(KEY_LAST, now)
                .putString(KEY_LAST_WHERE, lastBackupWhere).apply()
            return local.exists()
        } finally {
            backingUp = false
        }
    }

    fun lastBackupLabel(): String {
        if (lastBackupAt <= 0L)
            return Settings.tr("Never yet", "لسه مفيش")
        val whenText = SimpleDateFormat("d MMM, HH:mm", Locale.US)
            .format(Date(lastBackupAt))
        val where = when (lastBackupWhere) {
            "local+cloud" -> Settings.tr(
                "phone + cloud", "الموبايل + السحابة")
            else -> Settings.tr("phone", "الموبايل")
        }
        return "$whenText · $where"
    }
}

/* ------------------------------------------------------------------ */
/* Storage-low warning: real StatFs numbers, honest threshold.        */
/* ------------------------------------------------------------------ */

data class SebStorageInfo(val freeBytes: Long, val totalBytes: Long) {
    val freeFraction: Double
        get() = if (totalBytes > 0)
            freeBytes.toDouble() / totalBytes.toDouble() else 1.0
}

/** Real device free/total from StatFs — the same source FilesData
 *  uses for the storage hero, so the numbers always agree. */
fun sebStorageInfo(): SebStorageInfo = runCatching {
    val stat = StatFs(Environment.getExternalStorageDirectory().path)
    SebStorageInfo(
        freeBytes = stat.availableBlocksLong * stat.blockSizeLong,
        totalBytes = stat.blockCountLong * stat.blockSizeLong)
}.getOrDefault(SebStorageInfo(0L, 0L))

/**
 * Reusable storage-low banner: visible only when free space is
 * under 2 GiB or under 5% of total. Parent can place it anywhere;
 * Files Space already hosts it. Numbers are the real bytes passed
 * in (or read from StatFs by the no-arg-numbers overload).
 */
@Composable
fun SebStorageLowBanner(
    freeBytes: Long,
    totalBytes: Long,
    motion: SebMotion,
    modifier: Modifier = Modifier,
    onOpenSpace: (() -> Unit)? = null,
) {
    val low = SebCloudLogic.isStorageLow(freeBytes, totalBytes)
    val critical = SebCloudLogic.isStorageCritical(freeBytes)
    AnimatedVisibility(
        visible = low,
        enter = fadeIn(tween(motion.normal)) +
            slideInVertically(tween(motion.normal)) { -it / 3 },
        exit = fadeOut(tween(motion.fast)) +
            slideOutVertically(tween(motion.fast)) { -it / 3 },
    ) {
        val arabic = Settings.isArabic
        val pct = if (totalBytes > 0)
            (freeBytes * 100 / totalBytes).toInt() else 0
        Row(
            modifier.fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Amber.copy(alpha = 0.12f))
                .border(1.dp, GoldBorder, RoundedCornerShape(18.dp))
                .then(if (onOpenSpace != null)
                    Modifier.sebPress(motion) { onOpenSpace() }
                    else Modifier)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.WarningAmber, null, tint = Amber,
                modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (critical) Settings.tr(
                        "Storage almost full",
                        "المساحة قربت تخلص")
                    else Settings.tr(
                        "Storage running low", "المساحة بتقل"),
                    color = TextMain, fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Text(
                    Settings.tr(
                        "${FilesData.size(freeBytes, arabic)} free " +
                            "of ${FilesData.size(totalBytes, arabic)}" +
                            " ($pct%) — downloads and offline " +
                            "copies may fail.",
                        "فاضي ${FilesData.size(freeBytes, arabic)} " +
                            "من ${FilesData.size(totalBytes, arabic)}" +
                            " ($pct٪) — التنزيلات والنسخ الأوفلاين " +
                            "ممكن تفشل."),
                    color = TextMuted, fontSize = 13.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (onOpenSpace != null) {
                Spacer(Modifier.width(8.dp))
                Text(Settings.tr("Space", "المساحة"), color = Amber,
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1)
            }
        }
    }
}

/** StatFs-reading overload for hosts without a storage summary. */
@Composable
fun SebStorageLowBanner(
    motion: SebMotion,
    modifier: Modifier = Modifier,
    onOpenSpace: (() -> Unit)? = null,
) {
    val info = remember { sebStorageInfo() }
    SebStorageLowBanner(info.freeBytes, info.totalBytes, motion,
        modifier, onOpenSpace)
}

/* ------------------------------------------------------------------ */
/* Undo: one reusable bar + state holder the parent can host          */
/* app-wide. Message + action + timeout; expiry can finalise the      */
/* removal (delete the held copy, release the held grant…).           */
/* ------------------------------------------------------------------ */

class SebUndoState {
    var message by mutableStateOf<String?>(null)
        private set
    var actionLabel by mutableStateOf("")
        private set
    /** Bumps on every show() so the bar's timeout restarts even
     *  when the same message is shown twice. */
    var seq by mutableStateOf(0)
        private set
    private var undoAction: (() -> Unit)? = null
    private var expireAction: (() -> Unit)? = null

    fun show(message: String,
             actionLabel: String = Settings.tr("Undo", "تراجع"),
             onExpire: (() -> Unit)? = null,
             onUndo: () -> Unit) {
        // A still-pending removal is finalised before the new one
        // replaces it — held copies/grants never leak silently.
        expireAction?.invoke()
        this.message = message
        this.actionLabel = actionLabel
        undoAction = onUndo
        expireAction = onExpire
        seq++
    }

    fun undo() {
        val action = undoAction
        clear()
        action?.invoke()
    }

    fun expire() {
        val action = expireAction
        clear()
        action?.invoke()
    }

    fun dismiss() = expire()

    private fun clear() {
        message = null
        undoAction = null
        expireAction = null
    }
}

@Composable
fun rememberSebUndoState(): SebUndoState = remember { SebUndoState() }

/**
 * The undo bar. Host it in a bottom-aligned Box (above the mode
 * bar); it animates in/out and auto-expires after
 * [SebCloudLogic.UNDO_TIMEOUT_MS], finalising the removal then.
 */
@Composable
fun SebUndoBar(
    state: SebUndoState,
    motion: SebMotion,
    modifier: Modifier = Modifier,
) {
    val message = state.message
    LaunchedEffect(state.seq, message) {
        if (message != null) {
            delay(SebCloudLogic.UNDO_TIMEOUT_MS)
            state.expire()
        }
    }
    AnimatedVisibility(
        visible = message != null,
        modifier = modifier,
        enter = fadeIn(tween(motion.normal)) +
            slideInVertically(tween(motion.normal)) { it / 2 },
        exit = fadeOut(tween(motion.fast)) +
            slideOutVertically(tween(motion.fast)) { it / 2 },
    ) {
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Card)
                .border(1.dp, GoldBorder, RoundedCornerShape(18.dp))
                .padding(start = 16.dp, end = 8.dp,
                    top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(message ?: "", color = TextMain, fontSize = 14.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text(state.actionLabel, color = Amber, fontSize = 15.sp,
                fontWeight = FontWeight.Bold, maxLines = 1,
                modifier = Modifier.clip(RoundedCornerShape(12.dp))
                    .sebPress(motion) { state.undo() }
                    .padding(horizontal = 14.dp, vertical = 12.dp))
        }
    }
}

/* ------------------------------------------------------------------ */
/* Cloud library screen.                                              */
/* ------------------------------------------------------------------ */

/**
 * CLOUD LIBRARY — pick a Drive folder in the system picker once,
 * then browse/stream/download its films and upload local ones.
 * [onPlay] receives the item's content URI (cloud stream) or a
 * file:// URI (offline copy) plus its title; the parent routes it
 * to the player (e.g. playStream). No sign-in happens in SeB.
 */
@Composable
fun SebCloudScreen(
    motion: SebMotion,
    onBack: () -> Unit,
    onPlay: (Uri, String) -> Unit,
) {
    BackHandler { onBack() }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val undo = rememberSebUndoState()
    var cloudItems by remember { mutableStateOf<List<SebCloudItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var grantLost by remember { mutableStateOf(false) }
    var offlineTick by remember { mutableStateOf(0) }

    fun refresh() {
        if (SebCloud.treeUri(ctx) == null) {
            cloudItems = emptyList(); grantLost = false; return
        }
        loading = true
        scope.launch {
            val (list, grant) = withContext(Dispatchers.IO) {
                SebCloud.listMedia(ctx) to SebCloud.hasGrant(ctx)
            }
            cloudItems = list
            grantLost = !grant
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        SebCloud.load(ctx)
        // Daily auto-backup check on cloud open (IO, at most daily).
        withContext(Dispatchers.IO) {
            runCatching { SebCloud.maybeAutoBackup(ctx) } }
        refresh()
    }

    val pickFolder = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) {
            status = if (SebCloud.connect(ctx, tree)) {
                refresh()
                Settings.tr(
                    "Folder connected. Films in it show below.",
                    "الفولدر اتوصل. الأفلام اللي فيه هتظهر تحت.")
            } else Settings.tr(
                "That folder could not be kept connected. " +
                    "Pick it again from the system picker.",
                "الفولدر ده ماقدرناش نخليه متوصل. " +
                    "اختاره تاني من منتقي النظام.")
        }
    }
    val pickUpload = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()) { src ->
        if (src != null && busy == null) {
            busy = Settings.tr("Uploading…", "بيرفع…")
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    SebCloud.uploadFile(ctx, src) { copied ->
                        scope.launch {
                            busy = Settings.tr("Uploading… ", "بيرفع… ") +
                                FilesData.size(copied,
                                    Settings.isArabic)
                        }
                    }
                }
                busy = null
                status = if (ok) Settings.tr(
                    "Uploaded to your cloud folder.",
                    "اترفع لفولدر السحابة بتاعك.")
                else Settings.tr(
                    "Upload failed — check the folder is writable " +
                        "and your Drive still has space.",
                    "الرفع فشل — اتأكد إن الفولدر قابل للكتابة " +
                        "وإن درايف لسه فيه مساحة.")
                if (ok) refresh()
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize()
            .statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp,
                    vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(Settings.tr("Cloud library", "مكتبة السحابة"),
                    color = TextMain, fontSize = 26.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f))
                Box(Modifier.size(48.dp).clip(CircleShape)
                    .background(Card).sebPress(motion) { onBack() },
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack,
                        Settings.tr("Back", "رجوع"), tint = TextMain,
                        modifier = Modifier.size(24.dp))
                }
            }
            LazyColumn(Modifier.weight(1f)
                .padding(horizontal = 20.dp)) {
                item("storage-low") {
                    SebStorageLowBanner(motion,
                        Modifier.padding(bottom = 14.dp))
                }
                item("explain") {
                    Column(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(Card.copy(alpha = 0.72f))
                            .border(1.dp,
                                GoldBorder.copy(alpha = 0.6f),
                                RoundedCornerShape(24.dp))
                            .padding(18.dp)) {
                        Row(verticalAlignment =
                                Alignment.CenterVertically) {
                            Icon(
                                if (SebCloud.connectedName != null)
                                    Icons.Outlined.Cloud
                                else Icons.Outlined.CloudOff,
                                null, tint = Amber,
                                modifier = Modifier.size(28.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    SebCloud.connectedName
                                        ?: Settings.tr(
                                            "No folder connected",
                                            "مفيش فولدر متوصل"),
                                    color = TextMain, fontSize = 17.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                                Text(
                                    if (grantLost) Settings.tr(
                                        "Access was removed in system " +
                                            "settings — pick the " +
                                            "folder again.",
                                        "الوصول اتشال من إعدادات " +
                                            "النظام — اختار الفولدر " +
                                            "تاني.")
                                    else if (SebCloud.connectedName
                                        != null) Settings.tr(
                                        "Connected through Android's " +
                                            "folder permission.",
                                        "متوصل بتصريح فولدر أندرويد.")
                                    else Settings.tr(
                                        "Pick your Google Drive " +
                                            "folder in the system " +
                                            "picker.",
                                        "اختار فولدر جوجل درايف " +
                                            "بتاعك من منتقي النظام."),
                                    color = TextMuted, fontSize = 13.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(Settings.tr(
                            "SeB never asks for your Google password " +
                                "and has no Google sign-in inside " +
                                "the app. Android's system picker " +
                                "hands SeB permission for the one " +
                                "folder you choose — pick a Drive " +
                                "folder there and its films appear " +
                                "here. Space is your own Drive " +
                                "quota (15 GB free), not unlimited.",
                            "SeB عمره ما بيطلب كلمة سر جوجل ومفيهوش " +
                                "تسجيل دخول جوجل جوه التطبيق. منتقي " +
                                "النظام بيدي SeB تصريح للفولدر اللي " +
                                "تختاره بس — اختار فولدر درايف هناك " +
                                "وأفلامه هتظهر هنا. المساحة هي حصة " +
                                "درايف بتاعتك (15 جيجا مجاناً)، مش " +
                                "غير محدودة."),
                            color = TextMuted, fontSize = 13.sp)
                        Spacer(Modifier.height(16.dp))
                        Row {
                            CloudActionButton(
                                label = if (SebCloud.connectedName
                                    == null) Settings.tr(
                                    "Pick Drive folder",
                                    "اختار فولدر درايف")
                                else Settings.tr(
                                    "Change folder", "غيّر الفولدر"),
                                motion = motion,
                                modifier = Modifier.weight(1f)) {
                                pickFolder.launch(null)
                            }
                            if (SebCloud.connectedName != null) {
                                Spacer(Modifier.width(10.dp))
                                CloudActionButton(
                                    label = Settings.tr(
                                        "Disconnect", "افصل"),
                                    motion = motion,
                                    modifier = Modifier.weight(1f)) {
                                    val tree = SebCloud.treeUri(ctx)
                                    val name = SebCloud.connectedName
                                    // Keep the grant until the undo
                                    // window closes so Undo really
                                    // reconnects; expiry releases it.
                                    SebCloud.disconnect(ctx,
                                        releaseGrant = false)
                                    cloudItems = emptyList()
                                    undo.show(Settings.tr(
                                        "Cloud folder disconnected",
                                        "فولدر السحابة اتفصل"),
                                        onExpire = {
                                            if (tree != null)
                                                runCatching {
                                                    ctx.contentResolver
                                                        .releasePersistableUriPermission(
                                                            tree,
                                                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                                                Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                                                }
                                        }) {
                                        if (tree != null &&
                                            SebCloud.connect(ctx, tree))
                                            refresh()
                                        else status = Settings.tr(
                                            "Could not reconnect " +
                                                (name ?: "") +
                                                " — pick it again.",
                                            "ماقدرناش نرجع نوصل — " +
                                                "اختاره تاني.")
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
                item("backup") {
                    Column(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(Card.copy(alpha = 0.72f))
                            .border(1.dp,
                                GoldBorder.copy(alpha = 0.6f),
                                RoundedCornerShape(24.dp))
                            .padding(18.dp)) {
                        Row(verticalAlignment =
                                Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(Settings.tr(
                                    "Auto-backup",
                                    "النسخ الاحتياطي التلقائي"),
                                    color = TextMain, fontSize = 17.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                                Text(Settings.tr(
                                    "Settings & profiles, once a day " +
                                        "on the phone" +
                                        if (SebCloud.connectedName
                                            != null)
                                            " and in the cloud folder."
                                        else ".",
                                    "الإعدادات والبروفايلات، مرة في " +
                                        "اليوم على الموبايل" +
                                        if (SebCloud.connectedName
                                            != null)
                                            " وفي فولدر السحابة."
                                        else "."),
                                    color = TextMuted, fontSize = 13.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                            }
                            Switch(
                                checked = SebCloud.autoBackup,
                                onCheckedChange = {
                                    SebCloud.setAutoBackup(ctx, it) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.Black,
                                    checkedTrackColor = Amber,
                                    uncheckedThumbColor = TextMuted,
                                    uncheckedTrackColor = Card))
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment =
                                Alignment.CenterVertically) {
                            Text(Settings.tr("Last backup: ",
                                    "آخر نسخة: ") +
                                SebCloud.lastBackupLabel(),
                                color = TextMuted, fontSize = 13.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(10.dp))
                            Text(Settings.tr("Back up now",
                                    "انسخ دلوقتي"),
                                color = Amber, fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .sebPress(motion) {
                                        if (busy == null) {
                                            busy = Settings.tr(
                                                "Backing up…",
                                                "بينسخ…")
                                            scope.launch {
                                                val ok =
                                                    withContext(
                                                        Dispatchers.IO) {
                                                        SebCloud
                                                            .maybeAutoBackup(
                                                                ctx,
                                                                force = true)
                                                    }
                                                busy = null
                                                status = if (ok)
                                                    Settings.tr(
                                                        "Backup saved: " +
                                                            SebCloud
                                                                .lastBackupLabel(),
                                                        "النسخة اتحفظت: " +
                                                            SebCloud
                                                                .lastBackupLabel())
                                                else Settings.tr(
                                                    "Backup failed — " +
                                                        "check free space.",
                                                    "النسخ فشل — اتأكد " +
                                                        "من المساحة الفاضية.")
                                            }
                                        }
                                    }
                                    .padding(horizontal = 12.dp,
                                        vertical = 10.dp))
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
                if (SebCloud.connectedName != null) {
                    item("films-head") {
                        Row(verticalAlignment =
                                Alignment.CenterVertically) {
                            Text(Settings.tr("Films in folder",
                                    "أفلام الفولدر"),
                                color = TextMain, fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                modifier = Modifier.weight(1f))
                            Box(Modifier.size(48.dp)
                                .clip(CircleShape).background(Card)
                                .sebPress(motion) { refresh() },
                                contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Refresh,
                                    Settings.tr("Refresh", "تحديث"),
                                    tint = Amber,
                                    modifier = Modifier.size(22.dp))
                            }
                            Spacer(Modifier.width(8.dp))
                            Box(Modifier.size(48.dp)
                                .clip(CircleShape).background(Card)
                                .sebPress(motion) {
                                    if (busy == null) pickUpload.launch(
                                        arrayOf("video/*", "audio/*"))
                                },
                                contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.CloudUpload,
                                    Settings.tr("Upload a film",
                                        "ارفع فيلم"),
                                    tint = Amber,
                                    modifier = Modifier.size(22.dp))
                            }
                        }
                        Text(Settings.tr(
                            "Tap play to stream from the folder, or " +
                                "download an offline copy to this " +
                                "phone. Uploads count against your " +
                                "Drive quota.",
                            "دوس تشغيل للبث من الفولدر، أو نزّل نسخة " +
                                "أوفلاين على الموبايل ده. الرفع بيتحسب " +
                                "من حصة درايف بتاعتك."),
                            color = TextMuted, fontSize = 13.sp,
                            modifier = Modifier.padding(
                                top = 6.dp, bottom = 10.dp))
                    }
                    if (loading) item("loading") {
                        Text(Settings.tr("Reading folder…",
                                "بيقرا الفولدر…"),
                            color = TextMuted, fontSize = 14.sp,
                            modifier = Modifier.padding(vertical = 20.dp))
                    } else if (cloudItems.isEmpty()) item("empty") {
                        Text(Settings.tr(
                            "No films or songs in this folder yet. " +
                                "Upload one, or add files to the " +
                                "folder in Drive and refresh.",
                            "لسه مفيش أفلام أو أغاني في الفولدر ده. " +
                                "ارفع واحد، أو ضيف ملفات للفولدر في " +
                                "درايف وحدّث."),
                            color = TextMuted, fontSize = 14.sp,
                            modifier = Modifier.padding(vertical = 20.dp))
                    }
                    items(cloudItems, key = { it.uri.toString() }) { item ->
                        // offlineTick re-reads existence after a
                        // download/removal changes the copy on disk.
                        val offline = remember(item.uri, offlineTick) {
                            SebCloud.offlineFile(ctx, item)
                                .takeIf { it.exists() && it.length() > 0 }
                        }
                        CloudItemRow(
                            item = item, offline = offline != null,
                            motion = motion,
                            onPlay = {
                                onPlay(offline?.let { Uri.fromFile(it) }
                                    ?: item.uri, item.name) },
                            onDownload = {
                                if (busy == null) {
                                    busy = Settings.tr(
                                        "Downloading…", "بينزّل…")
                                    scope.launch {
                                        val f = withContext(
                                            Dispatchers.IO) {
                                            SebCloud.downloadOffline(
                                                ctx, item) { copied ->
                                                scope.launch {
                                                    busy = Settings.tr(
                                                        "Downloading… ",
                                                        "بينزّل… ") +
                                                        FilesData.size(
                                                            copied,
                                                            Settings
                                                                .isArabic)
                                                }
                                            }
                                        }
                                        busy = null
                                        offlineTick++
                                        status = if (f != null)
                                            Settings.tr(
                                                "Offline copy saved.",
                                                "النسخة الأوفلاين اتحفظت.")
                                        else Settings.tr(
                                            "Download failed — not " +
                                                "enough free space, or " +
                                                "the folder stopped " +
                                                "responding.",
                                            "التنزيل فشل — مفيش مساحة " +
                                                "فاضية كفاية، أو الفولدر " +
                                                "وقف يرد.")
                                    }
                                }
                            },
                            onRemoveOffline = {
                                val f = offline
                                if (f != null) {
                                    // Hold the copy aside so Undo
                                    // restores the exact file;
                                    // expiry deletes it for real.
                                    val held = File(f.parentFile,
                                        f.name + ".undo")
                                    if (held.exists()) held.delete()
                                    if (f.renameTo(held)) {
                                        offlineTick++
                                        undo.show(Settings.tr(
                                            "Offline copy removed",
                                            "النسخة الأوفلاين اتشالت"),
                                            onExpire = {
                                                held.delete()
                                                offlineTick++
                                            }) {
                                            if (f.exists()) f.delete()
                                            held.renameTo(f)
                                            offlineTick++
                                        }
                                    }
                                }
                            })
                    }
                }
                item("status") {
                    AnimatedVisibility(visible = busy != null ||
                            status != null,
                        enter = fadeIn(tween(motion.normal)),
                        exit = fadeOut(tween(motion.fast))) {
                        Text(busy ?: status ?: "", color = TextMuted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(
                                top = 12.dp, bottom = 4.dp))
                    }
                    Spacer(Modifier.height(96.dp))
                }
            }
        }
        SebUndoBar(undo, motion,
            Modifier.align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp))
    }
}

@Composable
private fun CloudActionButton(
    label: String,
    motion: SebMotion,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(modifier.heightIn(min = 52.dp)
        .clip(RoundedCornerShape(16.dp))
        .background(Amber.copy(alpha = 0.14f))
        .border(1.dp, GoldBorder, RoundedCornerShape(16.dp))
        .sebPress(motion) { onClick() }
        .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center) {
        Text(label, color = Amber, fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style
                .TextAlign.Center)
    }
}

@Composable
private fun CloudItemRow(
    item: SebCloudItem,
    offline: Boolean,
    motion: SebMotion,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    onRemoveOffline: () -> Unit,
) {
    val arabic = Settings.isArabic
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)
        .clip(RoundedCornerShape(18.dp))
        .background(Card.copy(alpha = 0.72f))
        .border(1.dp, GoldBorder.copy(alpha = 0.5f),
            RoundedCornerShape(18.dp))
        .sebPress(motion) { onPlay() }
        .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(CircleShape)
            .background(Amber.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center) {
            Icon(if (item.isVideo) Icons.Outlined.Movie
                else Icons.Outlined.MusicNote,
                null, tint = Amber, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, color = TextMain, fontSize = 15.sp,
                fontWeight = FontWeight.Medium, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
            Text(listOf(
                if (item.sizeBytes > 0)
                    FilesData.size(item.sizeBytes, arabic) else "",
                item.folder,
                if (offline) Settings.tr("Offline", "أوفلاين") else "",
            ).filter { it.isNotBlank() }.joinToString(" · "),
                color = TextMuted, fontSize = 12.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Box(Modifier.size(48.dp).clip(CircleShape).background(Card)
            .sebPress(motion) { onPlay() },
            contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.PlayArrow,
                Settings.tr("Play", "تشغيل"), tint = Amber,
                modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(8.dp))
        Box(Modifier.size(48.dp).clip(CircleShape).background(Card)
            .sebPress(motion) {
                if (offline) onRemoveOffline() else onDownload() },
            contentAlignment = Alignment.Center) {
            Icon(if (offline) Icons.Outlined.Delete
                else Icons.Outlined.Download,
                if (offline) Settings.tr(
                    "Remove offline copy", "شيل النسخة الأوفلاين")
                else Settings.tr(
                    "Download offline copy", "نزّل نسخة أوفلاين"),
                tint = if (offline) TextMuted else Amber,
                modifier = Modifier.size(22.dp))
        }
    }
}

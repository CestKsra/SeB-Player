package com.ksra.sebplayer

import android.content.Context
import java.io.File

/**
 * Nothing may cost him his library.
 *
 * Every time the on-disk store or the export schema changes shape,
 * the FIRST thing that happens on launch is an encrypted snapshot
 * of everything the app knows, written to internal storage before
 * any migration runs. If a migration then goes wrong, the previous
 * state is a file on the phone, not a memory.
 *
 * The snapshot is the same encrypted export the Backup screen
 * already produces (only this phone can read it), so restoring it
 * is the existing import path — no new format, no new failure mode.
 */
object StoreMigration {

    /** Bump when Store's shape or export schema changes. */
    const val SCHEMA_VERSION = 2

    private const val PREFS = "seb_store_migration"
    private const val KEY_VERSION = "schema_version"
    private const val DIR = "backups"
    private const val KEEP = 3

    /** Last snapshot written, for the UI to point at. */
    fun lastBackup(ctx: Context): File? = runCatching {
        File(ctx.filesDir, DIR).listFiles()
            ?.filter { it.isFile && it.name.endsWith(".enc") }
            ?.maxByOrNull { it.lastModified() }
    }.getOrNull()

    /**
     * Call once per launch, off the main thread. Returns the file it
     * wrote (null when the schema already matched, or when there was
     * nothing to back up). Never throws: a failed snapshot must not
     * stop the app from starting, but it must be recorded.
     */
    fun ensureBackupBeforeUpgrade(ctx: Context): File? {
        val app = ctx.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getInt(KEY_VERSION, 0)
        if (stored == SCHEMA_VERSION) return null
        // Nothing stored yet (fresh install): mark and leave.
        val hasData = runCatching {
            Store.exportJson(app).length > 64
        }.getOrDefault(false)
        if (!hasData) {
            prefs.edit().putInt(KEY_VERSION, SCHEMA_VERSION).apply()
            return null
        }
        val file = runCatching {
            val enc = Store.exportEncrypted(app) ?: return null
            val dir = File(app.filesDir, DIR).apply { mkdirs() }
            val f = File(dir, "auto-before-v$stored-to-v$SCHEMA_VERSION" +
                "-" + System.currentTimeMillis() + ".enc")
            f.writeText(enc, Charsets.UTF_8)
            // Keep the newest few, drop the rest: a snapshot is a
            // safety net, not a growth problem on a weak phone.
            dir.listFiles()?.filter { it.isFile }
                ?.sortedByDescending { it.lastModified() }
                ?.drop(KEEP)?.forEach { runCatching { it.delete() } }
            f
        }.getOrNull()
        // Mark the version only AFTER the snapshot exists. If the
        // snapshot failed, the next launch tries again instead of
        // silently migrating unprotected.
        if (file != null) {
            prefs.edit().putInt(KEY_VERSION, SCHEMA_VERSION).apply()
        } else {
            DiagnosticsLog.error(app, "pre-migration backup failed",
                IllegalStateException("schema $stored -> $SCHEMA_VERSION"))
        }
        return file
    }
}

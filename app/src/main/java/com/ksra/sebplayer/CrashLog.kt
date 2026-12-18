package com.ksra.sebplayer

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/** Current versionCode, or -1 if the package lookup fails. */
internal fun sebVersionCode(ctx: Context): Long = runCatching {
    val i = ctx.applicationContext.packageManager
        .getPackageInfo(ctx.applicationContext.packageName, 0)
    if (Build.VERSION.SDK_INT >= 28) i.longVersionCode
    else @Suppress("DEPRECATION") i.versionCode.toLong()
}.getOrDefault(-1L)

/**
 * Crash guard + log: records uncaught exceptions and guarded
 * startup failures to filesDir/crash-log.txt (last ~64KB) so a
 * "keeps stopping" report can be diagnosed from Health Check
 * instead of guessed. Never swallows the crash itself.
 *
 * v2.7.2 (Shehab trial): entries are stamped with the
 * versionCode + epoch, and the log is cleared on upgrade.
 * The old log survived updates, so Health Check / the Safe
 * Mode sheet kept blaming the new build for an old
 * MediaRouteButton crash from a previous version.
 */
object CrashLog {
    @Volatile private var installed = false

    fun install(ctx: Context) {
        if (installed) return
        installed = true
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // Only a genuine uncaught crash counts toward Safe
            // Mode. Guarded failures recorded via record() from
            // scan/poster/etc. call sites never do.
            SafeMode.noteCrash(app)
            record(app, "uncaught:${thread.name}", error)
            previous?.uncaughtException(thread, error)
        }
    }

    fun record(ctx: Context, where: String, error: Throwable) {
        // Mirror into the diagnostics log (sanitized one-liner)
        // so Profile -> Diagnostics & logs shows crashes beside
        // player/subtitle/download entries.
        // Blocking: async append would lose the crash line when
        // the process dies right after the uncaught handler.
        DiagnosticsLog.appendBlocking(ctx,
            DiagnosticsLog.Category.ERROR,
            "crash at ${where.take(80)}", error)
        runCatching {
            val sw = StringWriter()
            error.printStackTrace(PrintWriter(sw))
            val f = File(ctx.filesDir, "crash-log.txt")
            val entry = ("\n=== ${java.util.Date()} " +
                "v=${sebVersionCode(ctx)} " +
                "t=${System.currentTimeMillis()} " +
                "[${where.take(80)}] ===\n$sw").take(16 * 1024)
            // Bounded: read only the tail, never a grown log whole.
            val old = if (f.exists() && f.length() > 0) runCatching {
                java.io.RandomAccessFile(f, "r").use { raf ->
                    val keep = minOf(raf.length(), 48L * 1024)
                    raf.seek(raf.length() - keep)
                    val buf = ByteArray(keep.toInt()); raf.readFully(buf)
                    String(buf, Charsets.UTF_8)
                } }.getOrDefault("") else ""
            f.writeText((old + entry).takeLast(64 * 1024))
        }
    }

    fun read(ctx: Context): String = runCatching {
        val f = File(ctx.filesDir, "crash-log.txt")
        if (!f.exists()) "" else f.inputStream().use {
            SafePaths.readCapped(it, 64 * 1024)
                ?.let { b -> String(b, Charsets.UTF_8) } ?: "" }
    }.getOrDefault("")

    /** How many crash entries the log holds (0 = clean).
     *  Entries start with the "=== " header record() writes. */
    fun count(ctx: Context): Int = runCatching {
        read(ctx).lineSequence()
            .count { it.startsWith("=== ") }
    }.getOrDefault(0)

    /** Drop the log (upgrade: old-version crashes are stale). */
    fun clear(ctx: Context) {
        runCatching { File(ctx.filesDir, "crash-log.txt").delete() }
    }
}

/** Pure window check (unit-testable): at least [needed] crash
 *  stamps inside [windowMs] ending at [now], none in the future
 *  beyond a small clock-skew allowance. */
internal fun crashWindowActive(stamps: List<Long>, now: Long,
                               windowMs: Long, needed: Int = 2): Boolean =
    stamps.count { it in (now - windowMs)..(now + 60_000L) } >= needed

/**
 * Crash-safe mode (v2.7.2 rewrite).
 *
 * Old bug (Shehab v2.7.1 trial): every MainActivity start
 * incremented an "unstable" counter that only cleared after
 * 8s, with no version or time bound. Two quick healthy
 * open/close cycles — or opens left over from the previous
 * version — read as "closed unexpectedly a few times", Safe
 * Mode + its sheet appeared on a healthy open, and the stale
 * crash log named an old crash.
 *
 * Now Safe Mode arms ONLY on genuine uncaught crashes:
 * [noteCrash] (uncaught handler only) stamps the crash with
 * the current versionCode; [onStart] activates only when
 * >=2 stamps from THIS versionCode fall inside the window.
 * A version change clears the stamps, the legacy counter and
 * the stale crash log. A stable run ([markStable]) breaks
 * the chain. Merely starting/closing the app never counts.
 */
object SafeMode {
    @Volatile var active = false
        private set
    private const val PREFS = "seb_safemode"
    /** Repeated crashes inside this window arm Safe Mode. */
    const val WINDOW_MS = 12L * 3_600_000
    private const val NEEDED = 2

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(
            PREFS, Context.MODE_PRIVATE)

    private fun stamps(p: android.content.SharedPreferences): List<Long> =
        (p.getString("crash_stamps", "") ?: "")
            .split(',').mapNotNull { it.toLongOrNull() }

    /** Returns true when stored state belonged to another
     *  version (or the legacy counter) and was reset. */
    private fun resetIfVersionChanged(ctx: Context): Boolean {
        val p = prefs(ctx)
        val code = sebVersionCode(ctx)
        val stored = p.getLong("version_code", Long.MIN_VALUE)
        if (stored == code && code > 0) return false
        // Upgrade / downgrade / first run of the new scheme:
        // old crashes, the legacy "unstable" counter and the
        // stale crash log must never accuse this build.
        p.edit().clear().putLong("version_code", code).apply()
        CrashLog.clear(ctx)
        active = false
        return true
    }

    fun onStart(ctx: Context) {
        runCatching {
            if (resetIfVersionChanged(ctx)) return@runCatching
            val p = prefs(ctx)
            val now = System.currentTimeMillis()
            val recent = stamps(p).filter {
                it in (now - WINDOW_MS)..(now + 60_000L) }
            if (recent.size != stamps(p).size)
                p.edit().putString("crash_stamps",
                    recent.joinToString(",")).apply()
            active = crashWindowActive(recent, now, WINDOW_MS, NEEDED)
        }
    }

    /** Uncaught-crash handler only. Stamps this version's crash
     *  synchronously (commit) — the process is about to die. */
    fun noteCrash(ctx: Context) {
        runCatching {
            resetIfVersionChanged(ctx)
            val p = prefs(ctx)
            val now = System.currentTimeMillis()
            val recent = (stamps(p) + now).filter {
                it in (now - WINDOW_MS)..(now + 60_000L) }
                .takeLast(8)
            p.edit()
                .putLong("version_code", sebVersionCode(ctx))
                .putString("crash_stamps", recent.joinToString(","))
                .remove("unstable")
                .commit()
        }
    }

    /** Reached a stable Home: the crash chain is broken. */
    fun markStable(ctx: Context) {
        runCatching {
            prefs(ctx).edit()
                .remove("crash_stamps").remove("unstable").apply()
            active = false
        }
    }
}

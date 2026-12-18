package com.ksra.sebplayer

import android.content.Context

/**
 * Simple / Advanced — a PRESENTATION filter, nothing else.
 *
 * One list, one place. A control either appears in both modes
 * (because it is core) or its key is in [SIMPLE_HIDES], and then
 * Simple hides it. No feature is gated, disabled or degraded: a
 * hidden control works exactly the same when Advanced shows it
 * again. Adding a screen means adding its keys to that list once.
 *
 * Per profile: the choice is stored under the active profile id,
 * so a parent's Advanced phone and a child's Simple one do not
 * fight. Reading it goes through [shows], which subscribes to
 * [tick], so flipping the switch recomposes every screen that
 * asked.
 */
object UiMode {

    private const val PREFS = "seb_ui_mode"
    private var appCtx: Context? = null

    /** Bumped on every change; read by [shows] to subscribe. */
    val tick = androidx.compose.runtime.mutableIntStateOf(0)

    fun init(ctx: Context) { appCtx = ctx.applicationContext }

    private fun prefs() = appCtx?.getSharedPreferences(
        PREFS, Context.MODE_PRIVATE)

    private fun key() = "advanced_" + Profile.activeId

    /** True when the ACTIVE profile is in Advanced. */
    fun isAdvanced(): Boolean {
        tick.intValue // subscribe
        return prefs()?.getBoolean(key(), false) ?: false
    }

    fun setAdvanced(ctx: Context, on: Boolean) {
        if (appCtx == null) appCtx = ctx.applicationContext
        prefs()?.edit()?.putBoolean(key(), on)?.apply()
        tick.intValue = tick.intValue + 1
    }

    /**
     * Everything Simple hides, by key. Keep this list short and
     * boring: it is the whole definition of "advanced".
     */
    val SIMPLE_HIDES: Set<String> = setOf(
        // Torrent
        "torrent.limits",        // upload/download caps
        "torrent.seeding",       // seeding switch
        // Books
        "books.viewModes",       // 3-way grid/list switch
        "books.importFolder",    // folder import
        "books.goal",            // reading goal bar
        // Backup / diagnostics
        "backup.file",           // file export/import card
        "diagnostics.entry",     // drawer row
        "services.entry"         // services screen
    )

    /** Does this control appear right now? */
    fun shows(feature: String): Boolean =
        isAdvanced() || feature !in SIMPLE_HIDES
}

package com.ksra.sebplayer

import android.content.Context

/**
 * Where a pasted magnet or link lives after the sheet closes.
 *
 * Deliberately tiny: one SharedPreferences file, one line per
 * source, keyed by item id + kind. It is NOT a download queue and
 * it does not talk to TorrentManager: it only remembers that this
 * item has this magnet/URL, which is what the sheet's
 * "needs a magnet / needs a URL" state reads (hasInput in §6 of the
 * itemsheet file).
 */
object SourcesStore {

    private fun prefs(ctx: Context) = ctx.applicationContext
        .getSharedPreferences("seb_sources", Context.MODE_PRIVATE)

    private fun key(itemId: String, kind: SebSourceKind) =
        "$itemId|${kind.name}"

    fun save(ctx: Context, itemId: String, kind: SebSourceKind,
             value: String) {
        if (value.isBlank()) return
        prefs(ctx).edit().putString(key(itemId, kind),
            value.trim()).apply()
    }

    fun get(ctx: Context, itemId: String,
            kind: SebSourceKind): String? =
        prefs(ctx).getString(key(itemId, kind), null)

    fun has(ctx: Context, itemId: String, kind: SebSourceKind): Boolean =
        !get(ctx, itemId, kind).isNullOrBlank()

    fun remove(ctx: Context, itemId: String, kind: SebSourceKind) {
        prefs(ctx).edit().remove(key(itemId, kind)).apply()
    }
}

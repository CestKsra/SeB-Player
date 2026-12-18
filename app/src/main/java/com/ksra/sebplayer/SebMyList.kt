package com.ksra.sebplayer

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * My list: the titles he keeps, whether or not they are on the phone.
 *
 * Two things the old watchlist could not do, and this one must:
 *   1. survive a library rescan — so the key is the title's identity
 *      ("series|Loki", "movie|Memento", "tt33764258" for something he
 *      does not own), never a file path or a content uri, both of which
 *      change when the folder is re-indexed;
 *   2. hold a title he does not own — a Discovery item is stored by its
 *      IMDb id, and the rail resolves it back through SebCinemeta.
 *
 * Storage is one small JSON file per profile (Store.pk keeps profiles
 * apart, the same way favourites and history already work), written
 * atomically. Reads are served from memory because a rail asks "is this
 * in the list" once per card while scrolling.
 */
object SebMyList {

    data class Entry(
        val id: String,
        val title: String,
        val year: Int?,
        val type: String,          // "movie" | "series"
        val imdbId: String?,
        val addedAt: Long,
    ) {
        /** True when the entry is a catalogue title, not a local file. */
        val isCatalogue: Boolean get() = !imdbId.isNullOrBlank() && id.startsWith("tt")
    }

    private val mem = ConcurrentHashMap<String, List<Entry>>()

    private fun file(ctx: Context): File =
        File(ctx.filesDir, Store.pk("seb_my_list") + ".json")

    fun all(ctx: Context): List<Entry> {
        val f = file(ctx)
        mem[f.absolutePath]?.let { return it }
        val list = runCatching {
            if (!f.exists() || f.length() == 0L) emptyList()
            else {
                val arr = JSONArray(f.readText())
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val id = o.optString("id")
                    if (id.isBlank()) return@mapNotNull null
                    Entry(
                        id = id,
                        title = o.optString("title"),
                        year = o.optInt("year", 0).takeIf { it > 0 },
                        type = o.optString("type", SebCinemeta.MOVIE),
                        imdbId = o.optString("imdbId").takeIf { it.isNotBlank() },
                        addedAt = o.optLong("addedAt", 0L),
                    )
                }
            }
        }.getOrDefault(emptyList())
        mem[f.absolutePath] = list
        return list
    }

    fun ids(ctx: Context): Set<String> = all(ctx).map { it.id }.toSet()

    fun has(ctx: Context, id: String): Boolean = all(ctx).any { it.id == id }

    /** Adds or removes; returns true when the entry is now in the list. */
    fun toggle(ctx: Context, entry: Entry): Boolean {
        val current = all(ctx)
        val exists = current.any { it.id == entry.id }
        val next = if (exists) current.filterNot { it.id == entry.id }
        else current + entry.copy(addedAt = System.currentTimeMillis())
        write(ctx, next)
        return !exists
    }

    fun remove(ctx: Context, id: String) = write(ctx, all(ctx).filterNot { it.id == id })

    private fun write(ctx: Context, list: List<Entry>) {
        val f = file(ctx)
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(JSONObject().apply {
                put("id", e.id); put("title", e.title); put("year", e.year ?: 0)
                put("type", e.type); put("imdbId", e.imdbId ?: ""); put("addedAt", e.addedAt)
            })
        }
        runCatching {
            val tmp = File(f.absolutePath + ".tmp")
            tmp.writeText(arr.toString())
            if (f.exists()) f.delete()
            tmp.renameTo(f)
        }
        mem[f.absolutePath] = list
    }

    /** The entry for a library title. */
    fun entryOf(film: SebFilm): Entry = Entry(
        id = film.imdbId?.takeIf { it.startsWith("tt") && film.files.isEmpty() } ?: film.key,
        title = film.title,
        year = film.year,
        type = film.type,
        imdbId = film.imdbId,
        addedAt = 0L,
    )

    /** The entry for a catalogue title he does not own. */
    fun catalogueEntry(
        imdbId: String,
        title: String,
        year: Int?,
        type: String,
    ): Entry = Entry(id = imdbId, title = title, year = year,
        type = type, imdbId = imdbId, addedAt = 0L)
}

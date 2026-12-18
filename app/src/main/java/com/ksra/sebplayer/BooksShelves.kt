package com.ksra.sebplayer

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * A shelf is the folder. He names it (novel, science, self-development),
 * books go into it, and a book can move between shelves.
 *
 * A book lives on exactly one shelf: that is what makes dragging it from
 * one shelf to another meaningful. Books with no shelf live in the
 * implicit "Unshelved" shelf, which is computed, never stored, so no book
 * can ever be lost by a rename or a delete.
 */
data class Shelf(val id: String, val name: String, val bookIds: List<String>) {
    val count: Int get() = bookIds.size
}

object ShelfStore {
    private const val PREF = "seb_books_shelves"
    private const val KEY = "shelves"

    fun shelves(ctx: Context): List<Shelf> {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val ids = o.optJSONArray("books") ?: JSONArray()
                Shelf(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    bookIds = (0 until ids.length())
                        .mapNotNull { ids.optString(it).ifBlank { null } },
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun save(ctx: Context, list: List<Shelf>) {
        val arr = JSONArray()
        list.forEach { s ->
            val o = JSONObject()
            o.put("id", s.id)
            o.put("name", s.name)
            o.put("books", JSONArray(s.bookIds))
            arr.put(o)
        }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).apply()
    }

    fun create(ctx: Context, name: String): Shelf {
        val list = shelves(ctx).toMutableList()
        val s = Shelf("sh_" + System.currentTimeMillis().toString(36), name.trim(), emptyList())
        list.add(s)
        save(ctx, list)
        return s
    }

    fun rename(ctx: Context, id: String, name: String) {
        save(ctx, shelves(ctx).map { if (it.id == id) it.copy(name = name.trim()) else it })
    }

    /** Deleting a shelf never deletes a book: its books fall back to
     *  Unshelved, which is where they already are if they are nowhere. */
    fun delete(ctx: Context, id: String) {
        save(ctx, shelves(ctx).filterNot { it.id == id })
    }

    /** Puts [bookId] on [shelfId] and takes it off every other shelf. */
    fun place(ctx: Context, bookId: String, shelfId: String?) {
        save(ctx, shelves(ctx).map { s ->
            val ids = s.bookIds.filterNot { it == bookId }.toMutableList()
            if (s.id == shelfId) ids.add(bookId)
            s.copy(bookIds = ids)
        })
    }

    fun shelfOf(ctx: Context, bookId: String): String? =
        shelves(ctx).firstOrNull { it.bookIds.contains(bookId) }?.id

    /** Books on no shelf at all, in the order they were given. */
    fun unshelved(ctx: Context, allBookIds: List<String>): List<String> {
        val on = shelves(ctx).flatMap { it.bookIds }.toSet()
        return allBookIds.filterNot { on.contains(it) }
    }

    /** Six shelves for the Home row: his own first, then Unshelved
     *  last so the row never shows an empty gap. */
    fun homeRow(ctx: Context, allBookIds: List<String>, limit: Int = 6): List<Shelf> {
        val own = shelves(ctx).filter { it.count > 0 }.take(limit)
        if (own.size >= limit) return own
        val rest = limit - own.size
        val uns = unshelved(ctx, allBookIds)
        if (uns.isEmpty()) return own
        return own + Shelf("unshelved", "Unshelved", uns.take(rest * 12))
    }
}

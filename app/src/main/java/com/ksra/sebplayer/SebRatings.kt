package com.ksra.sebplayer

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * His own rating, and the taste profile it feeds.
 *
 * One star rating (1..5) per title, offered only after he has finished
 * it. Nothing is inferred: no rating exists until he taps a star, and an
 * unrated title simply does not contribute.
 *
 * What it feeds is stated exactly, because "feeds recommendations"
 * should not hide a black box: the profile is a weighted set of genres,
 * cast names and directors taken from the titles he rated 4 or 5, minus
 * the ones from titles he rated 1 or 2. Discovery then orders its rows
 * by how many of those a title matches. That is the whole algorithm; it
 * is local, explainable, and it never invents a score for a title that
 * matches nothing.
 */
object SebRatings {

    private val mem = ConcurrentHashMap<String, Map<String, Int>>()

    private fun file(ctx: Context): File =
        File(ctx.filesDir, Store.pk("seb_ratings") + ".json")

    fun all(ctx: Context): Map<String, Int> {
        val f = file(ctx)
        mem[f.absolutePath]?.let { return it }
        val map = runCatching {
            if (!f.exists() || f.length() == 0L) emptyMap()
            else {
                val o = JSONObject(f.readText())
                o.keys().asSequence()
                    .associateWith { k -> o.optInt(k, 0) }
                    .filterValues { it in 1..5 }
            }
        }.getOrDefault(emptyMap())
        mem[f.absolutePath] = map
        return map
    }

    fun get(ctx: Context, key: String): Int? = all(ctx)[key]

    /** 0 or null clears the rating. */
    fun set(ctx: Context, key: String, stars: Int?) {
        val f = file(ctx)
        val map = HashMap(all(ctx))
        if (stars == null || stars !in 1..5) map.remove(key) else map[key] = stars
        val o = JSONObject()
        map.forEach { (k, v) -> o.put(k, v) }
        runCatching {
            val tmp = File(f.absolutePath + ".tmp")
            tmp.writeText(o.toString())
            if (f.exists()) f.delete()
            tmp.renameTo(f)
        }
        mem[f.absolutePath] = map
    }
}

/** Genres, cast and directors he has shown he likes (and dislikes). */
data class SebTaste(
    val genres: Set<String> = emptySet(),
    val cast: Set<String> = emptySet(),
    val directors: Set<String> = emptySet(),
    val dislikedGenres: Set<String> = emptySet(),
) {
    val empty: Boolean
        get() = genres.isEmpty() && cast.isEmpty() && directors.isEmpty()
}

/**
 * Builds the profile from rated titles. [ratings] is keyed by the same
 * key the film uses, so a rating survives a rescan with the rest.
 */
fun sebTasteFrom(films: List<SebFilm>, ratings: Map<String, Int>): SebTaste {
    if (ratings.isEmpty()) return SebTaste()
    val likedGenres = LinkedHashSet<String>()
    val likedCast = LinkedHashSet<String>()
    val likedDirectors = LinkedHashSet<String>()
    val disliked = LinkedHashSet<String>()
    films.forEach { film ->
        val stars = ratings[film.key] ?: return@forEach
        when {
            stars >= 4 -> {
                likedGenres += film.genres
                likedCast += film.cast.take(4)
                likedDirectors += film.director
            }
            stars <= 2 -> disliked += film.genres
        }
    }
    return SebTaste(
        genres = likedGenres,
        cast = likedCast,
        directors = likedDirectors,
        dislikedGenres = disliked - likedGenres,
    )
}

/** How strongly a catalogue title matches the profile. 0 = no match. */
fun sebTasteScore(item: SebCatalogueItem, taste: SebTaste): Int {
    if (taste.empty) return 0
    var score = 0
    item.genres.forEach { g ->
        if (g in taste.genres) score += 2
        if (g in taste.dislikedGenres) score -= 2
    }
    if (item.cast.any { it in taste.cast }) score += 3
    if (item.director.any { it in taste.directors }) score += 3
    return score
}

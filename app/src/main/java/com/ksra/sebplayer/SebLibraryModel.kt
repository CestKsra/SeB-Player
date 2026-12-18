package com.ksra.sebplayer

/**
 * The library, as the Films mode needs to see it: films, shows, seasons
 * and episodes, each carrying its catalogue metadata when there is one.
 *
 * Pure data and pure functions: no Context, no IO, no Compose. The
 * screen builds this once per library change and then renders it; every
 * later batch (rails, hero, sheet, Discovery) reads these types, so this
 * file is the contract the rest of the mode is written against.
 *
 * Rules it keeps:
 *   - one row per thing, never one row per file (eight Loki episodes are
 *     one show, not eight films),
 *   - a rating exists only when Cinemeta returned one (null otherwise),
 *   - an episode's runtime comes from the local file only (Cinemeta has
 *     no episode runtime — verified),
 *   - only episodes he actually has appear, because a row that cannot
 *     play is a dead tap.
 */

enum class SebKind { FILM, SERIES }

/** One playable episode of a show. */
data class SebEpisodeRow(
    val file: VideoItem,
    val season: Int,
    val episode: Int,
    val name: String,
    val overview: String?,
    val released: String?,
    val fraction: Float,
    val watched: Boolean,
) {
    val code: String get() = "S${season}E$episode"
    val runtimeMin: Int
        get() = ((file.durationMs + 30_000L) / 60_000L).toInt()
    val stateLabel: String
        get() = when {
            watched -> "Watched"
            fraction > 0.02f -> "${((1f - fraction) * runtimeMin).toInt().coerceAtLeast(1)} min left"
            else -> "Not started"
        }
}

/** One season, its episodes in order. */
data class SebSeason(
    val number: Int,
    val episodes: List<SebEpisodeRow>,
) {
    val label: String get() = "S$number"
    val watched: Int get() = episodes.count { it.watched }
    val countLabel: String
        get() = "${episodes.size} " + if (episodes.size == 1) "episode" else "episodes"
}

/** One film, or one show with all of its episodes. */
data class SebFilm(
    val key: String,
    val kind: SebKind,
    val type: String,               // "movie" | "series" — Cinemeta's own word
    val title: String,
    val year: Int?,
    val imdbId: String?,
    val runtimeMin: Int?,
    val rating: String?,            // null = no real rating, never a guess
    val genres: List<String>,
    val overview: String?,
    val cast: List<String>,
    val director: List<String>,
    val files: List<VideoItem>,
    val seasons: List<SebSeason>,
    val progress: Float,            // 0..1
    val watchedCount: Int,
    val lastPlayedAt: Long,
    val dateAdded: Long,
    val downloaded: Boolean,
    val inMyList: Boolean,
    /** Progress per file, parallel to [files]. */
    val fileFractions: List<Float> = emptyList(),
) {
    val isSeries: Boolean get() = kind == SebKind.SERIES
    val episodeCount: Int get() = files.size
    val hasRating: Boolean get() = !rating.isNullOrBlank()
    val hasBackdrop: Boolean get() = imdbId != null && imdbId.startsWith("tt")

    /** "2021 · 12 episodes" or "2001 · 113 min". */
    val metaLine: String
        get() = buildString {
            if (year != null) append(year)
            if (isSeries) {
                if (isNotEmpty()) append(" · ")
                append(if (episodeCount == 1) "1 episode" else "$episodeCount episodes")
            } else {
                runtimeMin?.let { if (isNotEmpty()) append(" · "); append("$it min") }
            }
        }

    /** Where playback starts: the first unfinished episode, else the first. */
    val resumeFile: VideoItem?
        get() = files.firstOrNull { f ->
            val fr = fractionOf(f)
            fr > 0.02f && fr < 0.95f
        } ?: files.firstOrNull()

    fun fractionOf(f: VideoItem): Float =
        files.indexOf(f).let { i -> fileFractions.getOrElse(i) { 0f } }
}

/** Fraction watched for one file, from the store. 1f when marked watched. */
fun sebFractionOf(
    progress: Map<String, Store.Progress>,
    watchedUris: Set<String>,
    uri: String,
): Float {
    if (uri in watchedUris) return 1f
    val p = progress[uri] ?: return 0f
    if (p.durMs <= 0L) return 0f
    return (p.posMs.toFloat() / p.durMs.toFloat()).coerceIn(0f, 1f)
}

/**
 * Builds the mode's model.
 *
 * [metaOf] is cache-only on purpose: the page renders from what is
 * already on disk and a background prefetch fills the rest, so opening
 * Films never waits on the network.
 */
fun sebBuildLibrary(
    videos: List<VideoItem>,
    progress: Map<String, Store.Progress>,
    watchedUris: Set<String>,
    metaOf: (type: String, title: String, year: Int?) -> SebCinemeta.Meta?,
    inMyList: Set<String> = emptySet(),
    isDownloaded: (VideoItem) -> Boolean = { false },
): List<SebFilm> {
    if (videos.isEmpty()) return emptyList()

    // Group: a show is one entry, a film is one entry.
    val groups = LinkedHashMap<String, MutableList<VideoItem>>()
    videos.forEach { v ->
        val key = if (v.isEpisode) "series|" + (v.show ?: v.title) else "movie|" + v.title
        groups.getOrPut(key) { mutableListOf() }.add(v)
    }

    val out = ArrayList<SebFilm>(groups.size)
    groups.forEach { (key, raw) ->
        val isSeries = key.startsWith("series|")
        val first = raw.first()
        val title = if (isSeries) (first.show ?: first.title) else first.title
        val type = if (isSeries) SebCinemeta.SERIES else SebCinemeta.MOVIE
        val year = raw.mapNotNull { it.year }.minOrNull()
        val meta = metaOf(type, title, year)

        val files = if (isSeries) raw.sortedWith(
            compareBy({ it.season ?: 1 }, { it.episode ?: 0 }))
        else raw.sortedByDescending { it.dateAdded }

        val fractions = files.map {
            sebFractionOf(progress, watchedUris, it.uri.toString())
        }
        val watchedCount = fractions.count { it >= 0.9f }
        val mean = if (fractions.isEmpty()) 0f else fractions.average().toFloat()
        val lastPlayed = files.maxOfOrNull { f ->
            progress[f.uri.toString()]?.updatedAt ?: 0L
        } ?: 0L

        val seasons: List<SebSeason> = if (!isSeries) emptyList() else files
            .groupBy { it.season ?: 1 }
            .toSortedMap()
            .map { (number, eps) ->
                SebSeason(
                    number = number,
                    episodes = eps.map { ep ->
                        val catalogue = meta?.videos?.firstOrNull {
                            it.season == (ep.season ?: 1) && it.episode == (ep.episode ?: 0)
                        }
                        val fr = sebFractionOf(progress, watchedUris, ep.uri.toString())
                        SebEpisodeRow(
                            file = ep,
                            season = ep.season ?: 1,
                            episode = ep.episode ?: 0,
                            name = catalogue?.name?.takeIf { it.isNotBlank() }
                                ?: "Episode ${ep.episode ?: 0}",
                            overview = catalogue?.overview,
                            released = catalogue?.released,
                            fraction = fr,
                            watched = fr >= 0.9f,
                        )
                    },
                )
            }

        val runtime = if (isSeries) meta?.runtimeMin
        else meta?.runtimeMin ?: files.firstOrNull()
            ?.let { ((it.durationMs + 30_000L) / 60_000L).toInt().takeIf { m -> m > 0 } }

        out.add(
            SebFilm(
                key = key,
                kind = if (isSeries) SebKind.SERIES else SebKind.FILM,
                type = type,
                title = meta?.title?.takeIf { it.isNotBlank() } ?: title,
                year = year ?: meta?.year?.take(4)?.toIntOrNull(),
                imdbId = meta?.imdbId,
                runtimeMin = runtime,
                rating = meta?.rating,
                genres = meta?.genres ?: emptyList(),
                overview = meta?.description,
                cast = meta?.cast ?: emptyList(),
                director = meta?.director ?: emptyList(),
                files = files,
                seasons = seasons,
                progress = mean,
                watchedCount = watchedCount,
                lastPlayedAt = lastPlayed,
                dateAdded = files.maxOfOrNull { it.dateAdded } ?: 0L,
                downloaded = files.any(isDownloaded),
                inMyList = key in inMyList,
                fileFractions = fractions,
            )
        )
    }

    return out.sortedWith(
        compareByDescending<SebFilm> { it.lastPlayedAt }
            .thenByDescending { it.dateAdded }
            .thenBy { it.title.lowercase() }
    )
}

/** The show or film a file belongs to, in the same key space as above. */
fun sebKeyOf(v: VideoItem): String =
    if (v.isEpisode) "series|" + (v.show ?: v.title) else "movie|" + v.title

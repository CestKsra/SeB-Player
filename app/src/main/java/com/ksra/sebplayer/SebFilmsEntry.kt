package com.ksra.sebplayer

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The one line MainActivity needs.
 *
 * It owns everything between "the app has a library" and "the Films
 * screen has a model": progress and watched flags from Store, cached
 * metadata from SebCinemeta, the model from sebBuildLibrary, Discovery
 * shelves, and a bounded background prefetch. Featured selection
 * (trending online / random library offline) lives in the mode.
 *
 * Two passes on purpose: the first renders from cache in one frame, the
 * second fills what the network answered and renders again. Discovery is
 * a third, later pass so the library is never held behind the catalogue.
 *
 * Call site, inside the mode branch of MainActivity:
 *
 *     SebFilmsEntry(
 *         videos = videos,
 *         selectedMode = SebMode.FILMS,
 *         onSelectMode = { mode -> openMode(mode) },
 *         onPlay = { item -> openPlayer(item) },
 *         onTrailer = { ytId -> openBrowser("https://www.youtube.com/watch?v=" + ytId) },
 *         onMoreFrom = { person -> openPerson(person) },
 *         pendingAutoNext = autoNextItem,          // set by the player's end-of-item callback
 *         onAutoNextCancel = { autoNextItem = null },
 *     )
 */
@Composable
fun SebFilmsEntry(
    videos: List<VideoItem>,
    selectedMode: SebMode = SebMode.FILMS,
    onSelectMode: (SebMode) -> Unit = {},
    onPlay: (VideoItem) -> Unit = {},
    onTrailer: (String) -> Unit = {},
    onMoreFrom: (String) -> Unit = {},
    pendingAutoNext: SebNextUpItem? = null,
    onAutoNextCancel: () -> Unit = {},
    onSearch: () -> Unit = {},
    onAdvanced: (() -> Unit)? = null,
    motion: SebMotion? = null,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    // Keyed by the library only: keying by mode reset the whole
    // page to "0 films / Nothing here yet" and re-scanned on every
    // Library <-> Discovery <-> Series switch.
    var state by remember(videos) { mutableStateOf(SebFilmsState()) }

    LaunchedEffect(videos, selectedMode) {
        var current = state
        if (!current.ready && videos.isNotEmpty()) {
            current = withContext(Dispatchers.IO) {
                sebFilmsState(ctx, videos) }
            state = current
            withContext(Dispatchers.IO) {
                sebPrefetchMeta(ctx, current.films) }
            current = withContext(Dispatchers.IO) {
                sebFilmsState(ctx, videos) }
            state = current
        }
        // Discovery last: the library must never wait on the
        // catalogue. It loads even with an empty library — the
        // old early return left the Discovery tab empty forever
        // for a phone with no local films.
        val shelves = withContext(Dispatchers.IO) {
            SebDiscovery.shelves(ctx,
                if (selectedMode == SebMode.SERIES) SebCinemeta.SERIES
                else SebCinemeta.MOVIE) }
        val owned = current.films.mapNotNull { it.imdbId }.toSet()
        val marked = shelves.map { shelf ->
            shelf.copy(items = shelf.items.map { item ->
                item.copy(inLibrary = item.imdbId in owned)
            })
        }
        state = current.copy(
            discovery = marked.flatMap { it.items }
                .distinctBy { it.imdbId },
            discoveryShelves = marked,
            ready = true)
    }

    SebFilmsMode(
        // Series is its own bottom-bar mode: same page, series only.
        films = if (selectedMode == SebMode.SERIES)
            state.films.filter { it.isSeries } else state.films,
        // Series page: series only, rails included (movies used
        // to leak into Continue watching there).
        discovery = state.discovery,
        discoveryShelves = state.discoveryShelves,
        pendingAutoNext = pendingAutoNext,
        selectedMode = selectedMode,
        onSelectMode = onSelectMode,
        onPlay = onPlay,
        onTrailer = onTrailer,
        onMoreFrom = onMoreFrom,
        onAutoNextCancel = onAutoNextCancel,
        onSearch = onSearch,
        onAdvanced = onAdvanced,
        motion = motion,
        modifier = modifier,
    )
}

/** Everything the screen needs, in one immutable bundle. */
data class SebFilmsState(
    val films: List<SebFilm> = emptyList(),
    val discovery: List<SebCatalogueItem> = emptyList(),
    val discoveryShelves: List<SebDiscoveryShelf> = emptyList(),
    val ready: Boolean = false,
)

/** Store + cache + model. IO only. */
private fun sebFilmsState(ctx: Context, videos: List<VideoItem>): SebFilmsState {
    val progress = Store.allProgress(ctx)
    val watched = Store.watchedSet(ctx)
    val myList = SebMyList.ids(ctx)
    val films = sebBuildLibrary(
        videos = videos,
        progress = progress,
        watchedUris = watched,
        metaOf = { type, title, year ->
            Poster.cachedMeta(ctx, type, title, year)
                ?.imdbId?.takeIf { it.startsWith("tt") }
                ?.let { id -> SebCinemeta.cachedMeta(ctx, type, id) }
        },
        inMyList = myList,
        isDownloaded = { v -> sebIsDownloaded(ctx, v) },
    )
    return SebFilmsState(
        films = films,
        ready = true,
    )
}

/** Resolve and cache metadata for the titles the first paint lacked. */
private fun sebPrefetchMeta(ctx: Context, films: List<SebFilm>) {
    var budget = if (Perf.tier <= 0) 6 else 14
    for (film in films) {
        if (budget <= 0) break
        if (film.imdbId != null) continue
        val probe = film.files.firstOrNull() ?: continue
        val id = SebCinemeta.imdbIdFor(ctx, probe) ?: continue
        SebCinemeta.meta(ctx, film.type, id)
        budget--
    }
}

/**
 * A file counts as downloaded when it sits in one of the app's own
 * download folders. Nothing else is inferred: a file he copied in with a
 * cable is in his library, not in Downloads.
 */
fun sebIsDownloaded(ctx: Context, v: VideoItem): Boolean {
    val root = ctx.getExternalFilesDir(null)?.absolutePath ?: return false
    val path = v.path
    return path.startsWith("$root/link_downloads/") || path.startsWith("$root/torrents/")
}

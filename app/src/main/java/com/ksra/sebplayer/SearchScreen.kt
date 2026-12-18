package com.ksra.sebplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * SEARCH — the one surface, in the approved language.
 *
 * Backwards-compatible signature: the deep-link callbacks
 * (onOpenBook/onOpenSong/onOpenPhoto/onOpenGame) are optional and
 * fall back to the mode callbacks, so old call sites still compile
 * and behave as before. What changed is inside:
 *
 *  - every source is real: the library (through `classify`), books
 *    (`scanBooks`), songs (`scanSongs`), documents, the Arcade catalog
 *    (`GAMES`) and the settings index (`SebSettingsSection`);
 *  - the old hardcoded nine-entry settings list is gone;
 *  - the game filter matches a game's own name only. The old line
 *    `|| "arcade game".contains(q)` listed all twelve games for any
 *    query that happened to be a substring of "arcade game" ("a", "r",
 *    "game"), which is why search looked broken;
 *  - results are grouped, each row has a leading glyph, a title and one
 *    meta line, and every size comes from [SebMetrics];
 *  - an empty result says which sources were searched instead of
 *    showing a blank page.
 */
/**
 * One search row per title, not per file: episodes collapse to
 * their show, and duplicate copies/qualities of one film (same
 * clean title + year) collapse to a single row. Person searches
 * ("More from X") therefore list each matching film once even
 * when several files or episodes carry that person.
 */
internal fun sebSearchFilmKey(show: String?, title: String,
                              year: Int?): String =
    if (!show.isNullOrBlank()) "show:" + show.trim().lowercase()
    else "film:" + title.trim().lowercase() + "|" + (year ?: 0)

/** Cast match for a person query; blank query never matches. */
internal fun sebPersonMatches(cast: List<String>, query: String): Boolean {
    val q = query.trim().lowercase()
    return q.isNotEmpty() && cast.any { it.lowercase().contains(q) }
}

@Composable
fun UnifiedSearch(query: String, videos: List<VideoItem>,
                  documents: List<DocItem>,
                  onPlayVideo: (VideoItem) -> Unit,
                  onMusic: () -> Unit, onBooks: () -> Unit,
                  onArcade: () -> Unit, onSettings: (String) -> Unit,
                  onPhotos: () -> Unit = {},
                  // Deep links: tapping a result opens THAT item,
                  // not the mode home. Each is optional; when the
                  // host does not supply one, the row falls back to
                  // the mode callback above. onOpenSong also gets
                  // the scanned library as its queue so next/prev
                  // keep working; onOpenGame gets the game's
                  // stable GameInfo.key ("runner", "snake", …).
                  onOpenBook: ((BookItem) -> Unit)? = null,
                  onOpenSong: ((Song, List<Song>) -> Unit)? = null,
                  onOpenPhoto: ((PhotoItem) -> Unit)? = null,
                  onOpenGame: ((String) -> Unit)? = null) {
    val ctx = LocalContext.current
    val m = rememberSebMetrics()
    var songs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var books by remember { mutableStateOf<List<BookItem>>(emptyList()) }
    var photos by remember { mutableStateOf<List<PhotoItem>>(emptyList()) }
    var scanned by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        songs = withContext(Dispatchers.IO) {
            runCatching { scanSongs(ctx) }.getOrDefault(emptyList()) }
        books = withContext(Dispatchers.IO) {
            runCatching { scanBooks(ctx).filter { isBookItem(it) } }
                .getOrDefault(emptyList()) }
        photos = withContext(Dispatchers.IO) {
            runCatching { PhotosData.load(ctx) }
                .getOrDefault(emptyList()) }
        scanned = true
    }

    val q = query.trim().lowercase()
    val films = remember(videos, q) {
        if (q.isEmpty()) emptyList() else {
            // Dedupe to one representative per show/film BEFORE
            // matching, so a person query checks cached cast once
            // per title and never lists episodes/copies as
            // separate films. Cast comes from the on-device meta
            // cache only — search never hits the network.
            val titles = videos.distinctBy {
                sebSearchFilmKey(it.show, it.title, it.year) }
            titles.filter { v ->
                v.title.lowercase().contains(q) ||
                    (v.show?.lowercase()?.contains(q) == true) ||
                    sebPersonMatches(
                        runCatching {
                            // Meta cache has been written under
                            // both "series" and "tv" over time.
                            val types = if (v.isEpisode)
                                listOf("series", "tv")
                            else listOf("movie")
                            types.firstNotNullOfOrNull { t ->
                                Poster.cachedMeta(ctx, t,
                                    v.show ?: v.title, v.year)?.cast
                                    ?.takeIf { it.isNotEmpty() } }
                        }.getOrNull() ?: emptyList(), q)
            }.sortedWith(compareBy<VideoItem> { videoSearchRank(it, q) }
                .thenBy { it.title.lowercase() })
                .take(8)
        }
    }
    val bookHits = remember(books, q) {
        if (q.isEmpty()) emptyList() else groupBookCopies(books.filter {
            it.title.lowercase().contains(q) ||
                it.author.lowercase().contains(q) })
            .map { it.primary }
            .sortedBy { searchRank(it.title, it.author, it.title, q) }
            .take(6)
    }
    val songHits = remember(songs, q) {
        if (q.isEmpty()) emptyList() else songs.filter {
            it.title.lowercase().contains(q) ||
                it.artist.lowercase().contains(q) }
            .distinctBy { it.id }
            .sortedBy { searchRank(it.title, it.artist, it.title, q) }
            .take(6)
    }
    // The game's own name only. No substring tricks. Keep the
    // GameInfo (not just the title) so a tap can deep-link by key.
    val gameHits = remember(q) {
        if (q.isEmpty()) emptyList() else GAMES.filter {
            it.title.lowercase().contains(q) }
    }
    // The real settings index, not a hand-written list of nine.
    val settingHits = remember(q, Settings.appLanguage) {
        if (q.isEmpty()) emptyList() else SebSettingsSection.values().filter {
            it.title.lowercase().contains(q) ||
                it.detail.lowercase().contains(q) ||
                it.localizedTitle().contains(q) ||
                it.localizedDetail().contains(q) }
            .map { it.localizedTitle() to it.settingsTab() }
    }
    val photoHits = remember(photos, q) {
        if (q.isEmpty()) emptyList() else photos.filter {
            it.name.lowercase().contains(q) ||
                it.bucket.lowercase().contains(q) }.take(6)
    }
    val docHits = remember(documents, q) {
        if (q.isEmpty()) emptyList() else documents.filter {
            it.name.lowercase().contains(q) }
            .sortedBy { searchRank(cleanTitle(it.name), null, it.name, q) }
            .take(4)
    }

    // Permission-aware: a hit in a denied area must read as "no results".
    val anyHit = (films.isNotEmpty() && Profile.can("media")) ||
        (bookHits.isNotEmpty() && Profile.can("books")) ||
        (songHits.isNotEmpty() && Profile.can("music")) ||
        (gameHits.isNotEmpty() && Profile.can("arcade")) ||
        (settingHits.isNotEmpty() && Profile.can("settings")) ||
        (docHits.isNotEmpty() && Profile.can("books")) ||
        (photoHits.isNotEmpty() && Profile.can("media"))

    LazyColumn(Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(m.xs),
        contentPadding = PaddingValues(bottom = m.l)) {

        if (!anyHit) item {
            Column(Modifier.fillMaxWidth().padding(top = m.l),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Outlined.Search, null, tint = TextMuted,
                    modifier = Modifier.size(m.touch))
                Spacer(Modifier.height(m.s))
                SebFitText(
                    if (!scanned) Settings.tr("Searching your library…", "بندوّر في مكتبتك…")
                    else Settings.tr("Nothing matches “$query”", "مفيش حاجة مطابقة لـ“$query”"),
                    m.section, color = TextMain)
                Spacer(Modifier.height(m.xs))
                SebFitText(
                    if (!scanned) Settings.tr("Films, books, songs, documents", "أفلام وكتب وأغاني ومستندات")
                    else Settings.tr("Searched films, books, songs, photos, " +
                        "documents, games and settings",
                        "دوّرنا في الأفلام والكتب والأغاني والصور " +
                        "والمستندات والألعاب والإعدادات"),
                    m.micro, color = TextMuted, maxLines = 2)
            }
        }

        if (films.isNotEmpty() && Profile.can("media")) {
            item { SectionLabel(Settings.tr("Films", "الأفلام"), m) }
            items(films, key = { "f" + it.id }) { v ->
                ResultRow(
                    icon = Icons.Outlined.Movie, m = m,
                    title = cleanTitle(v.name),
                    meta = listOfNotNull(v.show, v.year?.toString(),
                        if (v.durationMs > 0) fmtDuration(v.durationMs) else null)
                        .joinToString(" · "),
                    onClick = { onPlayVideo(v) })
            }
        }
        if (bookHits.isNotEmpty() && Profile.can("books")) {
            item { SectionLabel(Settings.tr("Books", "الكتب"), m) }
            items(bookHits, key = { "b" + it.id }) { b ->
                val p = BooksStore.progress(ctx, b.id)
                ResultRow(
                    icon = Icons.Outlined.MenuBook, m = m, title = b.title,
                    meta = if (p in 1..99) Settings.tr("Resume reading · $p%", "كمّل قراءة · $p%")
                           else b.author.ifBlank { Settings.tr("Book", "كتاب") },
                    onClick = { onOpenBook?.invoke(b) ?: onBooks() })
            }
        }
        if (songHits.isNotEmpty() && Profile.can("music")) {
            item { SectionLabel(Settings.tr("Songs", "الأغاني"), m) }
            items(songHits, key = { "s" + it.id }) { s ->
                ResultRow(
                    icon = Icons.Outlined.MusicNote, m = m, title = s.title,
                    meta = s.artist.ifBlank { Settings.tr("Song", "أغنية") },
                    onClick = { onOpenSong?.invoke(s, songs) ?: onMusic() })
            }
        }
        if (photoHits.isNotEmpty() && Profile.can("media")) {
            item { SectionLabel(Settings.tr("Photos", "الصور"), m) }
            items(photoHits, key = { "p" + it.id }) { p ->
                ResultRow(icon = Icons.Outlined.PhotoLibrary, m = m,
                    title = p.name.ifBlank { Settings.tr("Photo", "صورة") },
                    meta = p.bucket.ifBlank { Settings.tr("Photos", "الصور") },
                    onClick = { onOpenPhoto?.invoke(p) ?: onPhotos() })
            }
        }
        if (docHits.isNotEmpty() && Profile.can("books")) {
            item { SectionLabel(Settings.tr("Documents", "المستندات"), m) }
            items(docHits, key = { "d" + it.uri }) { d ->
                ResultRow(
                    icon = Icons.Outlined.Description, m = m, title = d.name,
                    meta = fmtSize(d.sizeBytes),
                    onClick = { openDocument(ctx, d.uri, d.name, d.mime) })
            }
        }
        if (gameHits.isNotEmpty() && Profile.can("arcade")) {
            item { SectionLabel(Settings.tr("Games", "الألعاب"), m) }
            items(gameHits, key = { "g" + it.key }) { g ->
                ResultRow(
                    icon = Icons.Outlined.SportsEsports, m = m, title = g.title,
                    meta = Settings.tr("SeB Arcade", "ألعاب SeB"),
                    onClick = { onOpenGame?.invoke(g.key) ?: onArcade() })
            }
        }
        if (settingHits.isNotEmpty() && Profile.can("settings")) {
            item { SectionLabel(Settings.tr("Settings", "الإعدادات"), m) }
            items(settingHits, key = { "set" + it.first }) { (label, section) ->
                ResultRow(
                    icon = Icons.Outlined.Settings, m = m, title = label,
                    meta = Settings.tr("Setting", "إعداد"), onClick = { onSettings(section) })
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String, m: SebMetrics) {
    SebFitText(if (Settings.isArabic) text else text.uppercase(),
        m.micro, color = TextMuted,
        fontWeight = FontWeight.Medium,
        letterSpacing = if (Settings.isArabic) m.sp(0f) else m.kicker,
        modifier = Modifier.padding(top = m.m, bottom = m.xs))
}

@Composable
private fun ResultRow(icon: ImageVector, m: SebMetrics, title: String,
                      meta: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(m.rowH)
        .clip(RoundedCornerShape(m.rS))
        .background(Card)
        .sebModePress(onClick)
        .padding(horizontal = m.m),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(m.rowThumb).clip(RoundedCornerShape(m.rS))
            .background(Bg), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Amber,
                modifier = Modifier.size(m.rowThumb * 0.5f))
        }
        Spacer(Modifier.width(m.m))
        Column(Modifier.weight(1f)) {
            SebFitText(title, m.body, color = TextMain, maxLines = 1)
            if (meta.isNotBlank()) {
                Spacer(Modifier.height(m.xs * 0.5f))
                SebFitText(meta, m.micro, color = TextMuted, maxLines = 1)
            }
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null,
            tint = TextMuted,
            modifier = Modifier.size(m.dp(18f)))
    }
}

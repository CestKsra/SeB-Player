package com.ksra.sebplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Search destination (Discovery folded in, 2026-12-18).
 *
 * One search bar over two clearly separated worlds:
 *  - YOUR LIBRARY: grouped local results (songs / artists /
 *    albums) from the device, plus recent searches;
 *  - FREE SOURCES: legal free music only, every row labelled
 *    with its source (Audius artist-uploaded full tracks,
 *    Internet Archive public-domain / CC uploads), trending
 *    shelves included.
 * Nothing is invented: a failed fetch shows a plain
 * offline/error line with Retry, and local results still
 * render. No previews are dressed as full songs here.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MusicDiscoveryScreen(
    songs: List<Song>,
    onPlay: (Song, List<Song>) -> Unit,
    onHome: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
    onDownload: (Song) -> Unit = {},
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val byId = remember(songs) { songs.associateBy { it.id } }
    val recent = remember(songs) {
        MusicStore.recent(ctx).mapNotNull { byId[it] }.take(12)
    }
    val most = remember(songs, recent) {
        val counts = MusicStore.playCounts(ctx)
        val recentIds = recent.map { it.id }.toSet()
        songs.filter { (counts[it.id] ?: 0) > 0 && it.id !in recentIds }
            .sortedByDescending { counts[it.id] ?: 0 }.take(12)
    }
    val albums = remember(songs) {
        songs.filter { it.album.isNotBlank() && it.kind == "song" }
            .groupBy { it.album }.entries
            .sortedByDescending { it.value.size }.take(10)
    }
    val artists = remember(songs) {
        songs.filter { it.artist.isNotBlank() && it.kind == "song" }
            .groupBy { it.artist }.entries
            .sortedByDescending { it.value.size }.take(10)
    }

    // Free catalogue state. genre "" = all trending.
    var genre by remember { mutableStateOf("") }
    var trending by remember { mutableStateOf<List<Song>>(emptyList()) }
    var trendingLoading by remember { mutableStateOf(true) }
    var trendingFailed by remember { mutableStateOf(false) }
    var retryTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(genre, retryTick) {
        trendingLoading = true
        val out = FullSources.trendingAudius(genre, 20)
        trending = out
        trendingFailed = out.isEmpty()
        trendingLoading = false
    }

    // Free search across Audius + Archive, in parallel.
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Song>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    // Recent searches (this device only), newest first.
    var recentSearches by remember { mutableStateOf(
        (ctx.getSharedPreferences("seb_music",
            android.content.Context.MODE_PRIVATE)
            .getString("recent_searches", "") ?: "")
            .split("\n").filter { it.isNotBlank() }) }
    fun rememberSearch(q: String) {
        recentSearches = (listOf(q) + recentSearches)
            .distinct().take(8)
        ctx.getSharedPreferences("seb_music",
            android.content.Context.MODE_PRIVATE).edit()
            .putString("recent_searches",
                recentSearches.joinToString("\n")).apply()
    }
    fun runSearch() {
        val q = query.trim()
        if (q.isBlank()) { results = emptyList(); searched = false; return }
        rememberSearch(q)
        searching = true; searched = true
        scope.launch {
            results = coroutineScope {
                val a = async { FullSources.searchAudius(q, 12) }
                val b = async { FullSources.searchArchive(q, 6) }
                (a.await() + b.await())
                    .distinctBy { songIdentityKey(it.title, it.artist) }
            }
            searching = false
        }
    }

    Column(modifier.fillMaxSize().background(Bg)) {
        MusicReferenceHeader(
            title = Settings.tr("Search", "بحث"),
            onHome = onHome,
            onMenu = onMenu,
            subtitle = Settings.tr(
                "your library + free legal sources",
                "مكتبتك + مصادر مجانية قانونية"),
        )
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout
                .PaddingValues(bottom = 28.dp),
        ) {
            item("search") {
                Row(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        query, { query = it }, singleLine = true,
                        placeholder = {
                            Text(
                                Settings.tr(
                                    "Search songs, artists, albums…",
                                    "دوّر في أغاني وفنانين وألبومات…"),
                                color = TextMuted, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        },
                        leadingIcon = {
                            Icon(Icons.Outlined.Search, null,
                                tint = TextMuted)
                        },
                        trailingIcon = if (query.isNotEmpty()) {
                            {
                                IconButton(onClick = {
                                    query = ""; results = emptyList()
                                    searched = false
                                }) {
                                    Icon(Icons.Outlined.Close,
                                        "Clear search", tint = TextMuted)
                                }
                            }
                        } else null,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(999.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Amber,
                            unfocusedBorderColor = Color.Transparent,
                            focusedTextColor = TextMain,
                            unfocusedTextColor = TextMain,
                            focusedContainerColor = SebSpec.SurfaceHi,
                            unfocusedContainerColor = SebSpec.SurfaceHi),
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(48.dp).clip(CircleShape)
                            .background(Amber)
                            .sebModePress { runSearch() },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (searching) SebLoading(size = 20.dp)
                        else Icon(Icons.Outlined.Search,
                            Settings.tr("Search", "بحث"),
                            tint = SebSpec.OnAccent,
                            modifier = Modifier.size(22.dp))
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    Settings.tr(
                        "Your library first. Free full tracks from " +
                            "Audius (artist-uploaded) and the " +
                            "Internet Archive below — source is on " +
                            "every row.",
                        "مكتبتك الأول. وتحت تراكات كاملة مجانية " +
                            "من Audius و Internet Archive — " +
                            "المصدر مكتوب على كل سطر."),
                    color = TextMuted, fontSize = 12.sp,
                    modifier = Modifier.padding(
                        horizontal = 16.dp),
                )
                Spacer(Modifier.height(18.dp))
            }

            // Recent searches: fixed wrapping chips, no
            // sideways scrolling; tap re-runs that search.
            if (query.isBlank() && recentSearches.isNotEmpty()) {
                item("recent-searches") {
                    MusicSectionTitle(Settings.tr(
                        "Recent searches", "بحثت عنها قريب"))
                    FlowRow(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement =
                            Arrangement.spacedBy(8.dp),
                        verticalArrangement =
                            Arrangement.spacedBy(8.dp),
                    ) {
                        recentSearches.forEach { term ->
                            Box(Modifier.height(48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(SebSpec.SurfaceHi)
                                .border(1.dp, SebSpec.Hairline,
                                    RoundedCornerShape(999.dp))
                                .sebModePress {
                                    query = term; runSearch() }
                                .padding(horizontal = 16.dp),
                                contentAlignment = Alignment.Center) {
                                Text(term, color = TextMain,
                                    fontSize = 13.5.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Box(Modifier.height(48.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .sebModePress {
                                recentSearches = emptyList()
                                ctx.getSharedPreferences("seb_music",
                                    android.content.Context
                                        .MODE_PRIVATE).edit()
                                    .remove("recent_searches")
                                    .apply() }
                            .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center) {
                            Text(Settings.tr("Clear", "امسح"),
                                color = Amber, fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1)
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                }
            }

            // Grouped local results, live as he types: songs,
            // then artists, then albums — his library always
            // above the free sources.
            val localQuery = query.trim()
            if (localQuery.isNotBlank()) {
                val localSongs = songs.filter {
                    it.kind == "song" && (
                        it.title.contains(localQuery, true) ||
                        it.artist.contains(localQuery, true) ||
                        it.album.contains(localQuery, true)) }
                val songHits = localSongs.take(6)
                val artistHits = localSongs
                    .groupBy { it.artist }
                    .filter { it.key.contains(localQuery, true) }
                    .entries.take(4)
                val albumHits = localSongs
                    .groupBy { it.album }
                    .filter { it.key.isNotBlank() &&
                        it.key.contains(localQuery, true) }
                    .entries.take(4)
                item("local-head") {
                    MusicSectionTitle(Settings.tr(
                        "In your library", "في مكتبتك"))
                    if (songHits.isEmpty() && artistHits.isEmpty() &&
                        albumHits.isEmpty()) {
                        Text(Settings.tr(
                            "Nothing in your library matches — " +
                                "free sources are below.",
                            "مفيش حاجة في مكتبتك مطابقة — " +
                                "المصادر المجانية تحت."),
                            color = TextMuted, fontSize = 13.5.sp,
                            modifier = Modifier.padding(
                                horizontal = 16.dp))
                        Spacer(Modifier.height(14.dp))
                    }
                }
                if (songHits.isNotEmpty()) {
                    item("local-songs-head") {
                        MusicSectionTitle(Settings.tr(
                            "Songs", "الأغاني"))
                    }
                    items(songHits,
                        key = { "ls:" + it.id }) { s ->
                        LibraryRow(
                            cover = s,
                            title = s.title,
                            meta = listOf(s.artist, s.album)
                                .filter { it.isNotBlank() }
                                .joinToString(" · "),
                            onClick = { onPlay(s, songHits) },
                        )
                    }
                }
                if (artistHits.isNotEmpty()) {
                    item("local-artists-head") {
                        MusicSectionTitle(Settings.tr(
                            "Artists", "الفنانون"))
                    }
                    items(artistHits,
                        key = { "la:" + it.key }) { e ->
                        LibraryRow(
                            cover = e.value.first(),
                            title = e.key,
                            meta = songCountLabel(e.value.size),
                            onClick = {
                                onPlay(e.value.first(), e.value) },
                        )
                    }
                }
                if (albumHits.isNotEmpty()) {
                    item("local-albums-head") {
                        MusicSectionTitle(Settings.tr(
                            "Albums", "الألبومات"))
                    }
                    items(albumHits,
                        key = { "lal:" + it.key }) { e ->
                        LibraryRow(
                            cover = e.value.first(),
                            title = e.key,
                            meta = listOf(
                                songCountLabel(e.value.size),
                                e.value.first().artist,
                            ).filter { it.isNotBlank() }
                                .joinToString(" · "),
                            onClick = {
                                onPlay(e.value.first(), e.value) },
                        )
                    }
                }
                item("local-gap") { Spacer(Modifier.height(10.dp)) }
            }

            if (searched) {
                item("results-title") {
                    MusicSectionTitle(
                        if (searching) Settings.tr(
                            "Searching…", "بدوّر…")
                        else Settings.tr(
                            "Free sources", "مصادر مجانية"))
                }
                if (!searching && results.isEmpty()) {
                    item("results-empty") {
                        Text(
                            Settings.tr(
                                "Nothing free found for that — try " +
                                    "another name, or check your " +
                                    "connection.",
                                "ملقيناش حاجة مجانية بالاسم ده — " +
                                    "جرّب اسم تاني أو شوف النت."),
                            color = TextMuted, fontSize = 14.sp,
                            modifier = Modifier.padding(
                                horizontal = 16.dp),
                        )
                        Spacer(Modifier.height(18.dp))
                    }
                }
                items(results, key = { "r:" + it.id + it.uri }) { s ->
                    FreeTrackRow(s,
                        onClick = { onPlay(s, results) },
                        onDownload = { onDownload(s) })
                }
                item("results-gap") { Spacer(Modifier.height(18.dp)) }
            }

            item("genres") {
                MusicSectionTitle(Settings.tr(
                    "Free sources · trending",
                    "مصادر مجانية · ترند"))
                // Genre tabs in the reference tab language:
                // text + amber underline, wrapping to a second
                // line instead of scrolling sideways or pills.
                FlowRow(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    listOf(
                        "" to Settings.tr("All", "الكل"),
                        "Electronic" to "Electronic",
                        "Hip-Hop/Rap" to "Hip-Hop",
                        "Rock" to "Rock",
                        "Pop" to "Pop",
                        "Jazz" to "Jazz",
                        "Classical" to "Classical",
                        "Lo-Fi" to "Lo-Fi",
                    ).forEach { (g, label) ->
                        val on = genre == g
                        Column(
                            Modifier.width(IntrinsicSize.Max)
                                .clip(RoundedCornerShape(8.dp))
                                .sebModePress { genre = g }
                                .padding(vertical = 5.dp),
                            horizontalAlignment =
                                Alignment.CenterHorizontally) {
                            Text(label,
                                color = if (on) TextMain else TextMuted,
                                fontSize = 14.sp,
                                fontWeight = if (on)
                                    FontWeight.SemiBold
                                    else FontWeight.Medium,
                                maxLines = 1, softWrap = false)
                            Spacer(Modifier.height(5.dp))
                            // Underline exactly the label's width.
                            Box(Modifier.fillMaxWidth()
                                .height(2.5.dp)
                                .clip(RoundedCornerShape(1.dp))
                                .background(if (on) Amber
                                    else Color.Transparent))
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            if (trendingLoading && trending.isEmpty()) {
                item("trending-loading") {
                    Row(
                        Modifier.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SebLoading(size = 22.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(Settings.tr(
                            "Loading free tracks…",
                            "بنحمّل تراكات مجانية…"),
                            color = TextMuted, fontSize = 13.5.sp)
                    }
                    Spacer(Modifier.height(18.dp))
                }
            } else if (trendingFailed) {
                item("trending-failed") {
                    Row(
                        Modifier.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (Offline.isOnline(ctx)) Settings.tr(
                                "Couldn't load free tracks right now.",
                                "معرفناش نحمّل تراكات مجانية دلوقتي.")
                            else Settings.tr(
                                "You're offline — free tracks need " +
                                    "internet. Your music below " +
                                    "still plays.",
                                "إنت أوفلاين — التراكات المجانية " +
                                    "محتاجة نت. مزيكتك تحت شغالة."),
                            color = TextMuted, fontSize = 13.5.sp,
                            modifier = Modifier.weight(1f))
                        Box(
                            Modifier.clip(RoundedCornerShape(999.dp))
                                .background(SebSpec.SurfaceHi)
                                .border(1.dp, SebSpec.Hairline,
                                    RoundedCornerShape(999.dp))
                                .sebModePress { retryTick++ }
                                .padding(horizontal = 13.dp,
                                    vertical = 8.dp),
                        ) {
                            Row(verticalAlignment =
                                    Alignment.CenterVertically) {
                                Icon(Icons.Outlined.Refresh, null,
                                    tint = Amber,
                                    modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(Settings.tr("Retry", "حاول تاني"),
                                    color = Amber, fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, softWrap = false)
                            }
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                }
            } else {
                // Cards and rows are two halves of ONE list, never
                // the same tracks twice: the rail shows the first
                // half, the rows below it the rest (with the
                // download button the cards have no room for).
                val (trendingCards, trendingRows) =
                    splitTrendingTracks(trending)
                // Reference cover grid: 2 columns, square cover,
                // title/artist/source under it — no side rail.
                itemsIndexed(trendingCards.chunked(2),
                    key = { _, row -> "tg:" +
                        row.joinToString(":") { it.id.toString() } }
                ) { rowIdx, row ->
                    Row(Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 16.dp),
                        horizontalArrangement =
                            Arrangement.spacedBy(12.dp)) {
                        row.forEachIndexed { colIdx, s ->
                            MusicDiscoveryCard(s, rowIdx * 2 + colIdx,
                                source = "Audius · " + Settings.tr(
                                    "Free", "مجاني"),
                                modifier = Modifier.weight(1f),
                                onClick = { onPlay(s, trending) })
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                if (trendingRows.isNotEmpty()) {
                    item("trending-more-title") {
                        MusicSectionTitle(Settings.tr(
                            "More trending", "ترند أكتر"))
                    }
                    items(trendingRows,
                        key = { "tl:" + it.id + it.uri }) { s ->
                        FreeTrackRow(s,
                            onClick = { onPlay(s, trending) },
                            onDownload = { onDownload(s) })
                    }
                }
                item("trending-gap") { Spacer(Modifier.height(20.dp)) }
            }

            // His own listening is a separate, labelled section
            // below the free catalogue — not more Discovery, and
            // not a repeat of the Music home rails dressed as new.
            if (recent.isNotEmpty() || most.isNotEmpty() ||
                albums.isNotEmpty() || artists.isNotEmpty()) {
                item("own-library-head") {
                    Box(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .height(1.dp).background(SebSpec.Hairline))
                    MusicSectionTitle(Settings.tr(
                        "From your library", "من مكتبتك"))
                }
            }

            if (recent.isNotEmpty()) {
                item("recent-title") {
                    MusicSectionTitle(Settings.tr(
                        "Recently played", "اتشغلت قريب"))
                }
                itemsIndexed(recent.take(6).chunked(2),
                    key = { _, row -> "recentg:" +
                        row.joinToString(":") { it.id.toString() } }
                ) { rowIdx, row ->
                    Row(Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 16.dp),
                        horizontalArrangement =
                            Arrangement.spacedBy(12.dp)) {
                        row.forEachIndexed { colIdx, s ->
                            MusicDiscoveryCard(s, rowIdx * 2 + colIdx,
                                modifier = Modifier.weight(1f),
                                onClick = { onPlay(s, recent) })
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            if (most.isNotEmpty()) {
                item("most-title") {
                    MusicSectionTitle(Settings.tr(
                        "Most played", "الأكثر تشغيلًا"))
                }
                itemsIndexed(most.take(6).chunked(2),
                    key = { _, row -> "mostg:" +
                        row.joinToString(":") { it.id.toString() } }
                ) { rowIdx, row ->
                    Row(Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 16.dp),
                        horizontalArrangement =
                            Arrangement.spacedBy(12.dp)) {
                        row.forEachIndexed { colIdx, s ->
                            MusicDiscoveryCard(s, rowIdx * 2 + colIdx,
                                modifier = Modifier.weight(1f),
                                onClick = { onPlay(s, most) })
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            if (albums.isNotEmpty()) {
                item("albums-title") {
                    MusicSectionTitle(Settings.tr(
                        "Albums in your library", "ألبومات في مكتبتك"))
                }
                items(albums, key = { "al:" + it.key }) { e ->
                    LibraryRow(
                        cover = e.value.first(),
                        title = e.key,
                        meta = listOf(
                            songCountLabel(e.value.size),
                            e.value.first().artist,
                        ).filter { it.isNotBlank() }
                            .joinToString(" · "),
                        onClick = { onPlay(e.value.first(), e.value) },
                    )
                }
                item("albums-gap") { Spacer(Modifier.height(18.dp)) }
            }
            if (artists.isNotEmpty()) {
                item("artists-title") {
                    MusicSectionTitle(Settings.tr(
                        "Artists in your library", "فنانون في مكتبتك"))
                }
                items(artists, key = { "ar:" + it.key }) { e ->
                    LibraryRow(
                        cover = e.value.first(),
                        title = e.key,
                        meta = songCountLabel(e.value.size),
                        onClick = { onPlay(e.value.first(), e.value) },
                    )
                }
                item("artists-gap") { Spacer(Modifier.height(30.dp)) }
            }
            if (recent.isEmpty() && most.isEmpty() &&
                albums.isEmpty() && artists.isEmpty()) {
                item("own-empty") {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        Text(
                            Settings.tr(
                                "Your listening will live here too",
                                "استماعك هيعيش هنا كمان"),
                            color = TextMain, fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (songs.isEmpty()) Settings.tr(
                                "Songs on this phone appear here once " +
                                    "audio access is allowed.",
                                "أغاني الهاتف هتظهر هنا بعد السماح " +
                                    "بالوصول للصوت.")
                            else Settings.tr(
                                "Play a few songs and this fills with " +
                                    "what you actually listen to.",
                                "شغّل كام أغنية والشاشة دي هتتملى " +
                                    "باللي بتسمعه فعلًا."),
                            color = TextMuted, fontSize = 14.sp,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Split trending into the card rail and the rows under it with
 * no overlap: cards take the first [cardCount], rows take the
 * next [cardCount]. A short list is all cards and no rows, so a
 * track can never appear in both. Pure/JVM.
 */
internal fun <T> splitTrendingTracks(
    tracks: List<T>, cardCount: Int = 10,
): Pair<List<T>, List<T>> =
    tracks.take(cardCount) to tracks.drop(cardCount).take(cardCount)

private fun songCountLabel(n: Int): String = when {
    Settings.isArabic -> "$n أغنية"
    n == 1 -> "1 song"
    else -> "$n songs"
}

private fun freeSourceLabel(song: Song): String = when (song.kind) {
    "full-audius" -> "Audius · " + Settings.tr("Free", "مجاني")
    "full-archive" -> "Internet Archive · " +
        Settings.tr("Free", "مجاني")
    else -> Settings.tr("Free", "مجاني")
}

@Composable
private fun MusicSectionTitle(text: String) {
    Text(
        text = text,
        color = TextMain,
        fontSize = 18.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(
            start = 16.dp, end = 16.dp,
            top = 8.dp, bottom = 12.dp),
    )
}

/** One free track: cover, title, artist · source · duration,
 *  play affordance and a real download into his library. */
@Composable
private fun FreeTrackRow(
    song: Song,
    onClick: () -> Unit,
    onDownload: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .sebModePress(onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(54.dp).clip(RoundedCornerShape(12.dp))) {
            MusicArt(song, Modifier.fillMaxSize())
            Box(
                Modifier.align(Alignment.BottomEnd).padding(4.dp)
                    .size(20.dp).clip(CircleShape).background(Amber),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.PlayArrow, null,
                    tint = SebSpec.OnAccent,
                    modifier = Modifier.size(13.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(song.title, color = TextMain, fontSize = 15.sp,
                fontWeight = FontWeight.Medium, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(
                listOf(
                    song.artist,
                    freeSourceLabel(song),
                    song.durationMs.takeIf { it > 0 }
                        ?.let { fmtTime(it) } ?: "",
                ).filter { it.isNotBlank() }.joinToString(" · "),
                color = TextMuted, fontSize = 12.5.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onDownload) {
            Icon(Icons.Outlined.Download,
                Settings.tr("Download to library",
                    "نزّلها في مكتبتك"),
                tint = Amber, modifier = Modifier.size(21.dp))
        }
    }
}

/** Album/artist row WITH its cover (trial 22121 was bare text). */
@Composable
private fun LibraryRow(
    cover: Song,
    title: String,
    meta: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .sebModePress(onClick)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(54.dp).clip(RoundedCornerShape(12.dp))) {
            MusicArt(cover, Modifier.fillMaxSize())
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = TextMain, fontSize = 16.sp,
                fontWeight = FontWeight.Medium, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(meta, color = TextMuted, fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun MusicDiscoveryCard(
    song: Song,
    index: Int,
    source: String? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier.sebEnter(index)
            .clip(RoundedCornerShape(12.dp))
            .sebModePress(onClick),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))) {
            MusicArt(song, Modifier.fillMaxSize())
        }
        Spacer(Modifier.height(8.dp))
        // Reserved line heights: the artist line used to clip
        // against the title (trial 22121 "SWVGLY" cut in half).
        Text(
            text = song.title,
            color = TextMain, fontSize = 15.sp,
            fontWeight = FontWeight.Medium, lineHeight = 19.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
                .padding(start = 1.dp),
        )
        Text(
            text = song.artist.ifBlank { song.album }.ifBlank {
                Settings.tr("Unknown artist", "فنان غير معروف") },
            color = TextMuted, fontSize = 13.sp, lineHeight = 17.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
                .padding(start = 1.dp),
        )
        if (source != null) Text(
            text = source, color = Amber, fontSize = 11.5.sp,
            lineHeight = 15.sp, fontWeight = FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
                .padding(start = 1.dp),
        )
    }
}

package com.ksra.sebplayer

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap

/**
 * Counts the home cannot compute on the main thread. -1 means "not
 * counted yet", and that line is left blank rather than printing a zero
 * that is not true.
 */
data class SebCounts(
    val books: Int = -1,
    val songs: Int = -1,
    val photos: Int = -1,
    val folders: Int = -1,
    val photosArt: androidx.compose.ui.graphics.ImageBitmap? = null,
    // Real-content backgrounds for the four Home cards (dimmed in UI).
    val filmsArt: androidx.compose.ui.graphics.ImageBitmap? = null,
    val musicArt: androidx.compose.ui.graphics.ImageBitmap? = null,
    val booksArt: androidx.compose.ui.graphics.ImageBitmap? = null,
    val filesArt: androidx.compose.ui.graphics.ImageBitmap? = null,
)

/**
 * Active downloads across BOTH engines: link jobs that are
 * queued/starting/downloading/retrying/finishing plus active
 * torrents. Home stats used to count torrents only, so a link
 * download in flight read as "0 downloading".
 */
internal fun sebActiveDownloadCount(ctx: Context): Int {
    val link = LinkDownloads.jobs.count {
        it.status == "Queued" || it.status.startsWith("Starting") ||
            it.status.startsWith("Downloading") ||
            it.status.startsWith("Retrying") ||
            it.status.startsWith("Finishing") }
    val torrent = runCatching { TorrentManager.peekActiveCount(ctx) }
        .getOrDefault(0)
    return link + torrent
}

/** "124 فيلم ومسلسل" / "124 films & series"; blank until counted. */
private fun countLine(n: Int, en: String, ar: String): String =
    if (n < 0) "" else if (Settings.isArabic) "$n $ar" else "$n $en"

/** "أمس" / "النهاردة" / a date, for the hero's last-watched line. */
private fun lastWatchedLabel(at: Long, now: Long = System.currentTimeMillis()): String {
    val a = java.util.Calendar.getInstance().apply { timeInMillis = at }
    val today = java.util.Calendar.getInstance().apply { timeInMillis = now }
    val yest = java.util.Calendar.getInstance().apply {
        timeInMillis = now; add(java.util.Calendar.DAY_OF_YEAR, -1) }
    fun same(x: java.util.Calendar, y: java.util.Calendar) =
        x.get(java.util.Calendar.YEAR) == y.get(java.util.Calendar.YEAR) &&
            x.get(java.util.Calendar.DAY_OF_YEAR) == y.get(java.util.Calendar.DAY_OF_YEAR)
    return when {
        same(a, today) -> Settings.tr("today", "النهاردة")
        same(a, yest) -> Settings.tr("yesterday", "أمس")
        else -> java.text.SimpleDateFormat(
            if (Settings.isArabic) "d MMMM" else "d MMM",
            if (Settings.isArabic) java.util.Locale("ar") else java.util.Locale.ENGLISH)
            .format(java.util.Date(at))
    }
}

/** Adapters: real library/progress -> new UI models. No fake data:
 *  empty library yields null resume/films and honest counts. Art is
 *  left null (flat placeholder) until poster bitmaps are wired. */
object SebAdapters {
    private fun frac(ctx: Context, v: VideoItem): Float {
        val p = Store.progress(ctx, v.uri.toString()) ?: return 0f
        return if (p.durMs > 0) (p.posMs.toFloat() / p.durMs).coerceIn(0f, 1f) else 0f
    }
    private fun meta(v: VideoItem): String = listOfNotNull(
        v.year?.toString(),
        if (v.isEpisode) "S${v.season ?: 1} E${v.episode ?: 1}" else null,
        if (v.durationMs > 0) Settings.tr("${v.durationMs / 60000} min", "${v.durationMs / 60000} دقيقة") else null
    ).joinToString(" · ")

    /** The one definition of "a film" the new UI uses: the app's classifier. */
    private fun filmsOnly(videos: List<VideoItem>): List<VideoItem> =
        videos.filter {
            when (classify(it, Settings.movieMinMinutes)) {
                Kind.Movie, Kind.Series -> true
                Kind.Video -> false
            }
        }

    private fun item(ctx: Context, v: VideoItem): SebItem {
        val f = frac(ctx, v)
        return SebItem(
            id = v.uri.toString(),
            title = cleanTitle(v.name),
            meta = meta(v),
            state = if (f > 0f) "${(f * 100).toInt()}%" else Settings.tr("Not started", "لسه مبدأش"),
            fraction = f,
            type = if (v.isEpisode) "tv" else "movie",
            year = v.year)
    }

    /** "page 42 of 180" from the last book opened; honest when there is none. */
    private fun booksCountLine(ctx: Context): String {
        val all = BooksStore.prefs(ctx).all
        val last = all.entries.filter { it.key.startsWith("at:") }
            .maxByOrNull { (it.value as? Long) ?: 0L } ?: return Settings.tr("No book open", "مفيش كتاب مفتوح")
        val id = last.key.removePrefix("at:")
        val pages = BooksStore.pages(ctx, id)
        if (pages <= 0) return Settings.tr("No book open", "مفيش كتاب مفتوح")
        return Settings.tr("page ${BooksStore.page(ctx, id) + 1} of $pages", "صفحة ${BooksStore.page(ctx, id) + 1} من $pages")
    }

    fun home(ctx: Context, videos: List<VideoItem>, docs: Int,
             counts: SebCounts = SebCounts()): SebHomeData {
        val prog = Store.allProgress(ctx)
        val films = filmsOnly(videos)
        val resumable = films.filter {
            val p = prog[it.uri.toString()] ?: return@filter false
            p.posMs > 5_000 && (p.durMs <= 0 || p.posMs < p.durMs * 95 / 100)
        }
        val last = resumable.maxByOrNull { prog[it.uri.toString()]?.updatedAt ?: 0 }
        val downloads = sebActiveDownloadCount(ctx)
        // Last played, truly: progress and history merged by newest
        // timestamp. Drives the hero's "آخر مشاهدة …" line only.
        val history = runCatching { Store.history(ctx) }.getOrDefault(emptyList())
        val lastAt = maxOf(
            prog.values.maxOfOrNull { it.updatedAt } ?: 0L,
            history.maxOfOrNull { it.at } ?: 0L)
        val titles = runCatching { sebShows(films).size }.getOrDefault(films.size)
        return SebHomeData(
            initial = Profile.active.name.take(1).uppercase().ifBlank { "S" },
            avatar = runCatching { Avatar.load(Profile.avatarFile()) }
                .getOrNull()?.asImageBitmap(),
            // Home is a picker only: no resume/continue data
            // is built or shown here (Pick up removed).
            resume = null,
            continueItems = emptyList(),
            lastWatched = if (lastAt > 0)
                Settings.tr("Last watched ", "آخر مشاهدة ") +
                    lastWatchedLabel(lastAt) else null,
            inProgress = resumable.size,
            // Reference subtitles, all real: in-progress films,
            // playlists, current book page, document count.
            modes = listOf(
                SebModeCard(SebMode.FILMS, Settings.tr("Films", "الأفلام"),
Settings.tr("$titles films & series",
                        "$titles فيلم ومسلسل"), counts.filmsArt),
                SebModeCard(SebMode.MUSIC, Settings.tr("Music", "الأغاني"),
                    runCatching { MusicStore.playlists(ctx).size }
                        .getOrDefault(0).let { n ->
                            if (n == 0) Settings.tr("No playlists", "مفيش قوائم")
                            else Settings.tr("$n playlists", "$n قائمة") },
                    counts.musicArt),
                SebModeCard(SebMode.BOOKS, Settings.tr("Books", "الكتب"),
                    if (counts.books >= 0) Settings.tr("${counts.books} books", "${counts.books} كتاب") else "",
                    counts.booksArt),
                SebModeCard(SebMode.FILES, Settings.tr("Files", "الملفات"),
                    Settings.tr("$docs documents", "$docs مستند"),
                    counts.filesArt),
                SebModeCard(SebMode.PHOTOS, Settings.tr("Photos", "الصور"),
                    countLine(counts.photos, "photos", "صورة"))),
            photosArt = counts.photosArt,
            recent = emptyList(),
            stats = listOf(
                titles.toString() to Settings.tr("films & series", "فيلم ومسلسل"),
                docs.toString() to Settings.tr("documents", "مستند"),
                downloads.toString() to Settings.tr("downloading", "بيتحمّل")))
    }

    fun mode(ctx: Context, mode: SebMode, videos: List<VideoItem>): SebModeData {
        if (mode != SebMode.FILMS) return SebModeData()
        val films = filmsOnly(videos)
        val prog = Store.allProgress(ctx)
        val inProg = films.filter { (prog[it.uri.toString()]?.posMs ?: 0) > 0 }
            .sortedByDescending { prog[it.uri.toString()]?.updatedAt ?: 0 }
        return SebModeData(
            hero = inProg.firstOrNull()?.let { item(ctx, it) },
            upNext = inProg.drop(1).take(3).map { item(ctx, it) },
            recent = sebShows(films) { v -> frac(ctx, v) }.take(30)
                .map { show ->
                    val first = show.episodes.first()
                    if (show.episodes.size == 1 && !first.isEpisode)
                        item(ctx, first)
                    else SebItem(
                        id = first.uri.toString(),
                        title = show.title,
                        meta = show.countLabel,
                        state = show.stateLabel,
                        fraction = show.fraction,
                        type = "tv", year = show.year) })
    }
}

/** Host wiring new UI to existing screens/player. Music/Books/Files
 *  open their existing full screens; Films uses ModeScreen. */
@Composable
fun NewHomeHost(ctx: Context, videos: List<VideoItem>, documents: List<DocItem>,
                initialMode: SebMode? = null,
                onOpenExisting: (String) -> Unit) {
    var mode by remember(initialMode) { mutableStateOf<SebMode?>(initialMode) }
    val nav = remember { SebNavigator(SebRoute.Home) }
    val motion = rememberSebMotion(Settings.animations)
    fun play(item: SebItem) {
        val i = videos.indexOfFirst { it.uri.toString() == item.id }
        if (i >= 0) playVideos(ctx, videos, i)
    }
    var editOpen by remember { mutableStateOf(false) }
    var pinFor by remember { mutableStateOf<LocalProfile?>(null) }
    var pinText by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }
    fun trySwitch(u: SebUser) {
        val pr = Profile.profiles.firstOrNull { it.id == u.id } ?: return
        when {
            pr.id == Profile.activeId -> nav.push(SebRoute.User(u.id))
            pr.hasPin -> { pinFor = pr; pinText = ""; pinError = null }
            else -> { Profile.switchTo(pr.id); nav.pop() }
        }
    }
    if (nav.current is SebRoute.Users || nav.current is SebRoute.User) {
        val users = remember(videos, Profile.activeId, Avatar.revision) {
            sebUsers(ctx,
                films = runCatching {
                    sebShows(videos.filter {
                        classify(it, Settings.movieMinMinutes) !=
                            Kind.Video }).size
                }.getOrDefault(0),
                books = runCatching { cachedBookCount(ctx) }
                    .getOrDefault(0))
        }
        SebNavHost(nav, motion) { route ->
            when (route) {
                is SebRoute.Users -> UsersScreen(users, Profile.activeId, motion,
                    onBack = { nav.pop() },
                    onOpen = { trySwitch(it) },
                    onNewProfile = { onOpenExisting("profiles") })
                is SebRoute.User -> {
                    val u = users.firstOrNull { it.id == route.id } ?: users.first()
                    UserProfileScreen(u,
                        // Real stats for the active profile only;
                        // another profile's numbers are not stored
                        // per profile, so its page shows none
                        // rather than borrowing the active one's.
                        if (u.id == Profile.activeId) SebUserPage(
                            stats = listOf(
                                u.films.toString() to Settings.tr(
                                    "films & series", "فيلم ومسلسل"),
                                u.books.toString() to Settings.tr(
                                    "books", "كتاب"),
                                sebActiveDownloadCount(ctx)
                                    .toString() to Settings.tr(
                                    "downloading", "بيتحمّل")))
                        else SebUserPage(),
                        users.filter { it.id != u.id },
                        u.id == Profile.activeId, motion,
                        onBack = { nav.pop() },
                        onUsers = { nav.pop() },
                        onOther = { trySwitch(it) },
                        onItem = ::play,
                        onSettings = { onOpenExisting("settings") },
                        onEditProfile = { nav.pop(); editOpen = true })
                }
                else -> {}
            }
        }
        pinFor?.let { pr ->
            Box(Modifier.fillMaxSize()) {
                UsersPinSheet(userName = pr.name, pin = pinText,
                    error = pinError, hint = null, busy = false,
                    motion = motion, maxLen = 4, minLen = 4,
                    onPin = { pinText = it; pinError = null },
                    onSubmit = {
                        val lockedUntil = Profile.pinLockedUntil(pr.id)
                        when {
                            lockedUntil > System.currentTimeMillis() ->
                                pinError = Settings.tr("Too many tries — wait a few seconds.", "محاولات كتير — استنى شوية.")
                            Profile.checkPin(pr, pinText) -> {
                                Profile.recordPinSuccess(pr.id)
                                Profile.switchTo(pr.id)
                                pinFor = null; pinText = ""; nav.pop()
                            }
                            else -> {
                                Profile.recordPinFailure(pr.id)
                                pinError = Settings.tr("Wrong PIN", "الرقم غلط"); pinText = ""
                            }
                        }
                    },
                    onCancel = { pinFor = null; pinText = "" })
            }
        }
        return
    }
    var artRev by remember { mutableStateOf(0) }
    LaunchedEffect(videos) {
        val reqs = videos
            .filter { classify(it, Settings.movieMinMinutes) != Kind.Video }
            .take(16)
            .map { Poster.Request(if (it.isEpisode) "tv" else "movie",
                cleanTitle(it.name), it.year) }
        if (reqs.isNotEmpty() && Offline.isOnline(ctx)) {
            runCatching { Poster.prefetch(ctx, reqs) }
            artRev += 1
        }
    }
    var sheet by remember { mutableStateOf<SebSheetState?>(null) }
    var youOpen by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var settingsOpen by remember { mutableStateOf(false) }
    var advancedOpen by remember { mutableStateOf(false) }
    var linkUrl by remember { mutableStateOf<String?>(null) }
    var linkState by remember { mutableStateOf<DlSheetState>(DlSheetState.Reading) }
    val scope = rememberCoroutineScope()
    fun openItem(id: String) {
        sebDetail(ctx, videos, id)?.let { sheet = SebSheetState.Detail(it) }
    }
    fun playDetail(item: SebItemDetail, sourceId: String) {
        // Only the device source is real today; torrent/link open their
        // existing screens instead of pretending to play.
        when (sourceId) {
            SebSourceKind.DEVICE.name -> {
                val i = videos.indexOfFirst { it.uri.toString() == item.id }
                if (i >= 0) playVideos(ctx, videos, i)
                sheet = null
            }
            SebSourceKind.TORRENT.name -> {
                val saved = SourcesStore.get(ctx, item.id,
                    SebSourceKind.TORRENT)
                sheet = null
                if (!saved.isNullOrBlank())
                    TorrentManager.shared(ctx).addMagnet(saved)
                mode = SebMode.DOWNLOADS }
            else -> {
                val saved = SourcesStore.get(ctx, item.id,
                    SebSourceKind.LINK)
                sheet = null
                if (!saved.isNullOrBlank()) {
                    linkState = DlSheetState.Reading; linkUrl = saved
                } else onOpenExisting("browser") }
        }
    }
    // Cache expensive adapter work (classify/progress/avatar/playlists).
    // Recomputing it on every recomposition was the home lag source.
    // The counts the home cannot do on the main thread (books, songs,
    // photos) load once per library change, off the main thread; until
    // they land those lines stay blank instead of printing a zero.
    var counts by remember { mutableStateOf(SebCounts()) }
    // artRev: after Poster.prefetch lands, re-read the disk cache so
    // the Films card background appears without a relaunch.
    LaunchedEffect(videos, documents.size, artRev) {
        counts = withContext(Dispatchers.IO) {
            val songs = runCatching { scanSongs(ctx) }
                .getOrDefault(emptyList())
            SebCounts(
                books = runCatching {
                    cachedBookCount(ctx)
                }.getOrDefault(-1),
                songs = songs.size,
                photos = runCatching { PhotosData.count(ctx) }.getOrDefault(-1),
                folders = (videos.map { it.folder } + documents.map { it.folder })
                    .filter { it.isNotBlank() }.distinct().size,
                photosArt = runCatching {
                    PhotosData.latestThumb(ctx)?.asImageBitmap()
                }.getOrNull(),
                // Dim real-content card backgrounds. Cached/local
                // sources only, except one song's art through the
                // same ArtCache SongArtwork uses. Null stays plain.
                filmsArt = runCatching {
                    // Best fitted poster, not just the first film:
                    // scan the library for a cached portrait poster
                    // (the card is portrait); a wide backdrop is
                    // only the fallback.
                    val films = videos.filter {
                        classify(it, Settings.movieMinMinutes) != Kind.Video
                    }.take(24)
                    var backdrop: androidx.compose.ui.graphics.ImageBitmap? = null
                    var poster: androidx.compose.ui.graphics.ImageBitmap? = null
                    for (v in films) {
                        val type = if (v.isEpisode) "series" else "movie"
                        if (poster == null) poster =
                            Poster.cached(ctx, type, cleanTitle(v.name), v.year)
                                ?.asImageBitmap()
                        if (poster != null) break
                        if (backdrop == null) backdrop =
                            Poster.cachedBackdrop(ctx, type, cleanTitle(v.name), v.year)
                                ?.asImageBitmap()
                    }
                    poster ?: backdrop
                }.getOrNull(),
                musicArt = runCatching {
                    // First song that actually has local cover art.
                    songs.take(24).firstNotNullOfOrNull { s ->
                        (ArtCache.cache.get(ArtCache.key(s))
                            ?: ArtCache.load(ctx, s, localOnly = true))
                            ?.asImageBitmap()
                    }
                }.getOrNull(),
                booksArt = runCatching {
                    cachedBookCoverArt(ctx)?.asImageBitmap()
                }.getOrNull(),
                // Files gets no document-page "poster": the card
                // draws its own designed surface instead.
                filesArt = null)
        }
    }
    val homeData = remember(videos, documents.size, Profile.activeId, counts, Settings.appLanguage) {
        SebAdapters.home(ctx, videos, documents.size, counts) }
    Box(Modifier.fillMaxSize()) {
    androidx.compose.animation.AnimatedContent(
        targetState = mode,
        transitionSpec = {
            if (targetState == null) motion.backward()
            else motion.forward() },
        label = "homeMode") { currentMode ->
    if (currentMode == null) {
        HomePicker(homeData,
            onOpenMode = { m ->
                when (m) {
                    SebMode.FILMS, SebMode.SERIES, SebMode.DISCOVERY ->
                        mode = m
                    SebMode.MUSIC -> onOpenExisting("music")
                    SebMode.BOOKS -> onOpenExisting("books")
                    SebMode.FILES -> onOpenExisting("files")
                    SebMode.PHOTOS -> onOpenExisting("photos")
                    SebMode.DOWNLOADS -> mode = m
                    // LIBRARY is a music-shell cell, never emitted here.
                    SebMode.LIBRARY, SebMode.HOME -> mode = null
                } },
            onResume = { r ->
                val i = videos.indexOfFirst { it.uri.toString() == r.id }
                if (i >= 0) playVideos(ctx, videos, i) },
            onProfile = { youOpen = true },
            onSearch = { searchQuery = ""; searchOpen = true },
            onRecent = { openItem(it.id) },
            artRev = artRev)
    } else {
        // Films/Series/Discovery: the spec page. Bottom bar is the
        // only mode navigation; system back goes one level (home).
        androidx.activity.compose.BackHandler { mode = null }
        if (currentMode == SebMode.DOWNLOADS) {
            // Downloads hosted here so the Films bottom banner
            // stays visible instead of vanishing on torrent route.
            androidx.compose.foundation.layout.Column(
                Modifier.fillMaxSize()) {
                androidx.compose.foundation.layout.Box(
                    Modifier.weight(1f)) {
                    TorrentScreen(onPlay = { url, title ->
                        playStream(ctx, url, title) })
                }
                SebBottomBar(selected = SebMode.DOWNLOADS,
                    onSelect = { m ->
                        when (m) {
                            SebMode.FILMS, SebMode.SERIES,
                            SebMode.DISCOVERY -> mode = m
                            SebMode.HOME -> mode = null
                            else -> Unit
                        } },
                    m = rememberSebMetrics(), motion = motion)
            }
        } else SebFilmsEntry(
            videos = videos.filter {
                classify(it, Settings.movieMinMinutes) != Kind.Video },
            selectedMode = currentMode,
            onSelectMode = { m ->
                when (m) {
                    SebMode.HOME -> mode = null
                    SebMode.FILMS, SebMode.SERIES, SebMode.DISCOVERY ->
                        mode = m
                    SebMode.MUSIC -> onOpenExisting("music")
                    SebMode.DOWNLOADS -> mode = m
                    SebMode.BOOKS -> onOpenExisting("books")
                    SebMode.FILES -> onOpenExisting("files")
                    SebMode.PHOTOS -> onOpenExisting("photos")
                    // LIBRARY is a music-shell cell, never emitted here.
                    SebMode.LIBRARY -> mode = null
                } },
            onPlay = { v ->
                val i = videos.indexOfFirst {
                    it.uri.toString() == v.uri.toString() }
                if (i >= 0) playVideos(ctx, videos, i) },
            onTrailer = { ytId ->
                BrowserOpenRequest.url =
                    "https://www.youtube.com/watch?v=" + ytId
                onOpenExisting("browser") },
            onMoreFrom = { person ->
                searchQuery = person; searchOpen = true },
            // Auto Next: the player already owns next-episode
            // autoplay/countdown inside the frozen player; no second
            // overlay is wired here (would double-fire).
            pendingAutoNext = null,
            onAutoNextCancel = {},
            onSearch = { searchQuery = ""; searchOpen = true },
            onAdvanced = { onOpenExisting("settings:Playback") },
            motion = motion)
    }
    }
    androidx.compose.animation.AnimatedVisibility(
        visible = searchOpen,
        enter = androidx.compose.animation.fadeIn(
            androidx.compose.animation.core.tween(motion.fast)) +
            androidx.compose.animation.slideInVertically(
                androidx.compose.animation.core.tween(motion.normal)) { it / 24 },
        exit = androidx.compose.animation.fadeOut(
            androidx.compose.animation.core.tween(motion.fast))) {
    SebSearchScreen(ctx, videos, documents, motion,
        onBack = { searchOpen = false },
        onOpen = { id -> searchOpen = false; openItem(id) },
        onOpenExisting = { dest -> searchOpen = false; onOpenExisting(dest) },
        initialQuery = searchQuery,
        // Deep links: a result tap opens that exact item, never
        // just the mode home. Books reuses the Books shell hand-off
        // (BooksOpenRequest + the books route; the shell starts in
        // its reader host and opens that book); a song
        // starts playing through the same MusicPlayer path the
        // library rows use, then lands on Music; photo/game set
        // their one-shot request and route to the mode, which
        // consumes it and opens the viewer / that game.
        onOpenBook = { book ->
            searchOpen = false
            BooksOpenRequest.request(book.id)
            onOpenExisting("books") },
        onOpenSong = { song, queue ->
            searchOpen = false
            MusicPlayer.play(ctx, song,
                queue.ifEmpty { listOf(song) })
            MusicService.start(ctx)
            onOpenExisting("music") },
        onOpenPhoto = { photo ->
            searchOpen = false
            PhotosOpenRequest.request(photo.id)
            onOpenExisting("photos") },
        onOpenGame = { key ->
            searchOpen = false
            ArcadeOpenRequest.request(key)
            onOpenExisting("arcade") })
    }
    sheet?.let { sh ->
        when (sh) {
            is SebSheetState.Detail -> ItemSheet(
                item = sh.item, motion = motion,
                onPlay = { playDetail(sh.item, it) },
                onAddSource = { kind ->
                    sheet = SebSheetState.Sources(sh.item, focus = kind) },
                onPickSubtitle = { playDetail(sh.item, SebSourceKind.DEVICE.name) },
                onFixSubtitle = { playDetail(sh.item, SebSourceKind.DEVICE.name) },
                onOpenItem = { openItem(it) },
                onDismiss = { sheet = null })
            is SebSheetState.Sources -> SourcesSheet(
                item = sh.item, motion = motion, focus = sh.focus,
                onPlay = { playDetail(sh.item, it) },
                onAddSource = { kind ->
                    sheet = SebSheetState.Sources(sh.item, focus = kind) },
                onSubmitSource = { kind, value ->
                    SourcesStore.save(ctx, sh.item.id, kind, value)
                    sheet = null
                    when (kind) {
                        SebSourceKind.TORRENT -> {
                            TorrentManager.shared(ctx).addMagnet(value)
                            mode = SebMode.DOWNLOADS }
                        SebSourceKind.LINK -> {
                            linkState = DlSheetState.Reading; linkUrl = value }
                        SebSourceKind.DEVICE -> Unit
                    } },
                onCancelAdd = { sheet = SebSheetState.Detail(sh.item) },
                onRetry = { kind ->
                    sheet = SebSheetState.Sources(sh.item, focus = kind) },
                onDismiss = { sheet = null })
        }
    }
    }
    if (youOpen) YouSheet(
        profileId = Profile.activeId,
        name = Profile.active.name,
        subtitle = if (Profile.profiles.size == 1)
            Settings.tr("1 profile · this phone", "بروفايل واحد · الموبايل ده")
            else Settings.tr("${Profile.profiles.size} profiles · this phone",
                "${Profile.profiles.size} بروفايلات · الموبايل ده"),
        avatar = runCatching { Avatar.load(Profile.avatarFile()) }
            .getOrNull()?.asImageBitmap(),
        actions = youActions(
            downloads = sebActiveDownloadCount(ctx),
            vaultLocked = runCatching { Vault.isSetup(ctx) }
                .getOrDefault(false),
            profiles = Profile.profiles.size,
            games = ArcadeScores.gameCount,
            tutorialsDone = runCatching {
                TutorialProgress.doneCount(ctx) }.getOrDefault(0),
            tutorialsTotal = tutorialTopics.size,
            version = runCatching {
                ctx.packageManager.getPackageInfo(ctx.packageName, 0)
                    .versionName }.getOrNull() ?: ""),
        motion = motion,
        onAction = { id ->
            youOpen = false
            when (id) {
                "users" -> nav.push(SebRoute.Users)
                "settings" -> settingsOpen = true
                "vault" -> onOpenExisting("vault")
                // Same Films-hosted Downloads surface, not the
                // legacy torrent route out of the host.
                "downloads" -> mode = SebMode.DOWNLOADS
                "arcade" -> onOpenExisting("arcade")
                "tutorials" -> onOpenExisting("tutorials")
                "contact", "about" -> onOpenExisting("about")
                "edit" -> editOpen = true
                "diagnostics" -> onOpenExisting("diagnostics")
            } },
        onSwitchProfile = { youOpen = false; nav.push(SebRoute.Users) },
        onDismiss = { youOpen = false })
    androidx.compose.animation.AnimatedVisibility(
        visible = settingsOpen,
        enter = androidx.compose.animation.fadeIn(
            androidx.compose.animation.core.tween(motion.fast)) +
            androidx.compose.animation.slideInVertically(
                androidx.compose.animation.core.tween(motion.normal)) { it / 24 },
        exit = androidx.compose.animation.fadeOut(
            androidx.compose.animation.core.tween(motion.fast))) {
    SebGeneralSettings(motion,
        "v" + (runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0)
                .versionName }.getOrNull() ?: ""),
        onBack = { settingsOpen = false },
        onEdit = { settingsOpen = false; editOpen = true },
        onAdvanced = { settingsOpen = false; advancedOpen = true },
        onBackup = { settingsOpen = false;
            onOpenExisting("backup") },
        onCloud = { settingsOpen = false;
            onOpenExisting("cloud") })
    }
    androidx.compose.animation.AnimatedVisibility(
        visible = advancedOpen,
        enter = androidx.compose.animation.fadeIn(
            androidx.compose.animation.core.tween(motion.fast)),
        exit = androidx.compose.animation.fadeOut(
            androidx.compose.animation.core.tween(motion.fast))) {
    SebSettingsIndex(motion,
        "v" + (runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0)
                .versionName }.getOrNull() ?: ""),
        onOpen = { s ->
            advancedOpen = false
            when (s) {
                SebSettingsSection.USERS -> onOpenExisting("profiles")
                SebSettingsSection.ABOUT -> onOpenExisting("about")
                SebSettingsSection.STORAGE -> onOpenExisting("backup")
                SebSettingsSection.APPEARANCE ->
                    onOpenExisting("settings:Appearance")
                SebSettingsSection.PLAYBACK ->
                    onOpenExisting("settings:Playback")
                SebSettingsSection.SUBTITLES ->
                    onOpenExisting("settings:Subtitles")
                SebSettingsSection.DOWNLOADS ->
                    onOpenExisting("settings:Downloads")
                SebSettingsSection.PRIVACY ->
                    onOpenExisting("settings:Privacy")
            } },
        onBack = { advancedOpen = false })
    }
    if (editOpen) EditProfileSheet(
        name0 = Profile.active.name, pin0 = "",
        accent0 = Profile.active.coverArgb,
        accents = listOf(Profile.active.coverArgb, Settings.accentArgb),
        motion = motion,
        onSave = { name, pin, accent ->
            if (name.isNotBlank()) Profile.active.name = name
            Profile.active.coverArgb = accent
            // 4 digits = set/change. Empty = keep current PIN
            // (removing a PIN stays in Profiles & users).
            if (pin.length == 4) Profile.setPin(Profile.active, pin)
            Profile.save(); editOpen = false },
        profileId = Profile.activeId,
        onDismiss = { editOpen = false })
    linkUrl?.let { url ->
        LaunchedEffect(url) {
            linkState = DlSheetState.Reading
            val info = runCatching { LinkDownloads.fetchInfo(ctx, url) }.getOrNull()
            linkState = if (info != null) DlSheetState.Ready(info)
                else DlSheetState.Failed(Settings.tr("Could not read this link.", "معرفناش نقرا اللينك ده."))
        }
        LinkDownloadSheet(url, linkState, motion,
            onPick = { o ->
                val info = (linkState as? DlSheetState.Ready)?.info
                LinkDownloads.enqueue(ctx, url, o.label, true, false,
                    formatSelector = o.selector, extractAudio = o.extractAudio,
                    displayTitle = info?.title ?: "", expectedBytes = o.sizeBytes)
                linkUrl = null; mode = SebMode.DOWNLOADS },
            onDownloadImages = { info ->
                LinkDownloads.downloadImages(ctx, info.images,
                    info.title, info.imageSizes)
                linkUrl = null; mode = SebMode.DOWNLOADS },
            onRetry = { val u = url; linkUrl = null; scope.launch { linkUrl = u } },
            onDismiss = { linkUrl = null })
    }
}

/** Real detail for one library video; null when id is not in library. */
fun sebDetail(ctx: Context, videos: List<VideoItem>, id: String): SebItemDetail? {
    val v = videos.firstOrNull { it.uri.toString() == id } ?: return null
    val prog = Store.progress(ctx, id)
    val remaining = prog?.takeIf { it.durMs > 0 && it.posMs > 0 }
        ?.let { val left = ((it.durMs - it.posMs) / 60000).coerceAtLeast(0); Settings.tr("$left min left", "فاضل $left دقيقة") }
    val badges = listOf("2160p", "1080p", "720p", "480p", "H.265", "H.264")
        .filter { v.name.contains(it, ignoreCase = true) }
    val size = if (v.sizeBytes > 0) " · ${v.sizeBytes / 1048576} MB" else ""
    val sources = SebSourceKind.values().associateWith { kind ->
        val saved = SourcesStore.has(ctx, id, kind)
        sebSourceState(kind,
            presence = when {
                kind == SebSourceKind.DEVICE ->
                    SebPresence.Found(Settings.tr("On this device", "على الموبايل ده") + size)
                saved && kind == SebSourceKind.TORRENT ->
                    SebPresence.Found(Settings.tr("Magnet saved", "الماجنت محفوظ"))
                saved -> SebPresence.Found(Settings.tr("Link saved", "اللينك محفوظ"))
                else -> SebPresence.None
            },
            hasMagnetOrUrl = saved)
    }
    return SebItemDetail(
        id = id, title = v.title, year = v.year,
        genre = if (v.isEpisode) "S${v.season ?: 1} E${v.episode ?: 1}" else null,
        remaining = remaining, badges = badges,
        primaryLabel = if (remaining != null) Settings.tr("Resume", "كمّل") else Settings.tr("Play", "شغّل"),
        sources = sources, selected = SebSourceKind.DEVICE,
        more = videos.filter { it.uri.toString() != id }
            .distinctBy { it.uri.toString() }.take(6)
            .map { SebRelated(it.uri.toString(), it.title) })
}

fun SebItem.toDetail(): SebItemDetail =
    SebItemDetail(id = id, title = title, art = art)

fun SebTile.toDetail(): SebItemDetail =
    SebItemDetail(id = id, title = title, art = art)

/**
 * Real local profiles -> Users UI. Every profile shows its own
 * avatar file. Level (Achievements) and library counts belong
 * to the active profile only — they are not stored per profile,
 * so other profiles keep level 0 and the honest local label
 * instead of invented or borrowed numbers.
 */
fun sebUsers(ctx: Context, films: Int, books: Int): List<SebUser> =
    Profile.profiles.map { pr ->
    val active = pr.id == Profile.activeId
    SebUser(id = pr.id, name = pr.name,
        initial = pr.name.take(1).uppercase().ifBlank { "S" },
        level = if (active) runCatching {
            Achievements.snapshot(ctx).level }.getOrDefault(0) else 0,
        films = if (active) films else 0,
        books = if (active) books.coerceAtLeast(0) else 0,
        avatar = runCatching {
            Avatar.load(Profile.avatarFileFor(pr.id)) }
            .getOrNull()?.asImageBitmap(),
        activity = when {
            pr.id == Profile.activeId -> Settings.tr("Active now", "شغال دلوقتي")
            pr.guest -> Settings.tr("Guest", "ضيف")
            Profile.isAdmin(pr) -> Settings.tr("Admin", "أدمن")
            else -> Settings.tr("Local profile", "بروفايل محلي")
        },
        avatarFile = Avatar.existingFileFor(ctx, pr.id),
        accentArgb = pr.coverArgb)
}

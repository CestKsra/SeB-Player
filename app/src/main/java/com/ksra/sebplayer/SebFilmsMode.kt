package com.ksra.sebplayer

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.random.Random

/**
 * FILMS MODE, to the 2026-12-17 reference (image 3 + sheet image 11).
 *
 * Page order, one item per section in one LazyColumn:
 *   header (home circle · "Films" serif · search · menu),
 *   "N films · M shows" (real counts), Featured hero,
 *   [Filter · Sort · Random] outlined pills,
 *   "In your library" serif, then the whole library as a
 *   3-column poster grid.
 *
 * Library is only his titles and Discovery is only the catalogue:
 * no Cinemeta section, Continue/My-list/Downloaded rails or any
 * other repeat of a grid title lives on this page (2026-12-17).
 * Featured is a random OWNED library title per page open, and it
 * is excluded from the grid below it. Unowned trending titles
 * never appear in Library; trending lives only in Discovery's
 * catalogue shelves.
 * Bottom bar: Library / Discovery / Downloads, text only, amber
 * pill above the selected label.
 *
 * Long-press a row opens the info sheet; tap plays (a series opens
 * its folder view). Discovery rows open the same sheet in catalogue
 * mode, which has no Play and no Download.
 *
 * The menu side sheet is [SebModeSheet] (SE avatar, name, mode,
 * Advanced settings amber row, version footer) with the reference
 * rows. Rows backed by a real preference write that preference.
 * Skip intro / Autoplay previews / Sleep timer have no consumer in
 * the frozen player yet, so they persist in [SebFilmsPrefs] only —
 * stored honestly, not pretending to act.
 */

/** Films-only preferences with no home in Settings.kt yet. */
internal object SebFilmsPrefs {
    private const val FILE = "seb_films_prefs"
    private fun sp(ctx: Context) =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun hideWatched(ctx: Context): Boolean =
        sp(ctx).getBoolean("hide_watched", false)
    fun setHideWatched(ctx: Context, v: Boolean) =
        sp(ctx).edit().putBoolean("hide_watched", v).apply()

    fun skipIntro(ctx: Context): Boolean =
        sp(ctx).getBoolean("skip_intro", true)
    fun setSkipIntro(ctx: Context, v: Boolean) =
        sp(ctx).edit().putBoolean("skip_intro", v).apply()

    fun autoplayPreviews(ctx: Context): Boolean =
        sp(ctx).getBoolean("autoplay_previews", true)
    fun setAutoplayPreviews(ctx: Context, v: Boolean) =
        sp(ctx).edit().putBoolean("autoplay_previews", v).apply()

    fun sleepTimer(ctx: Context): Boolean =
        sp(ctx).getBoolean("sleep_timer", false)
    fun setSleepTimer(ctx: Context, v: Boolean) =
        sp(ctx).edit().putBoolean("sleep_timer", v).apply()
}

/**
 * Reference bottom bar: Library / Discovery / Downloads, labels
 * only. Library is the Films page (Series lives in it too, so the
 * Library cell stays selected there). Selected = amber label with
 * a short amber pill above it; both animate.
 */
@Composable
fun SebBottomBar(
    selected: SebMode,
    onSelect: (SebMode) -> Unit,
    m: SebMetrics,
    motion: SebMotion,
    modifier: Modifier = Modifier,
) {
    val entries = listOf(
        Triple(Settings.tr("Library", "المكتبة"), SebMode.FILMS,
            selected == SebMode.FILMS || selected == SebMode.SERIES),
        Triple(Settings.tr("Discovery", "اكتشف"), SebMode.DISCOVERY,
            selected == SebMode.DISCOVERY),
        Triple(Settings.tr("Downloads", "التنزيلات"), SebMode.DOWNLOADS,
            selected == SebMode.DOWNLOADS),
    )
    Column(modifier.fillMaxWidth().background(Bg)) {
        Box(
            Modifier.fillMaxWidth().height(m.hairline)
                .background(TextMuted.copy(alpha = 0.16f)),
        )
        Row(Modifier.fillMaxWidth().height(64.dp)) {
            entries.forEach { (label, mode, on) ->
                val tint by animateColorAsState(
                    if (on) Amber else TextMuted,
                    tween(motion.chipMs), label = "filmsBarTint")
                val pill by animateFloatAsState(
                    if (on) 1f else 0f,
                    tween(motion.chipMs), label = "filmsBarPill")
                Column(
                    Modifier.weight(1f).height(64.dp)
                        .sebPress(motion) { onSelect(mode) },
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.width(28.dp).height(3.dp)
                            .graphicsLayer { alpha = pill }
                            .clip(RoundedCornerShape(3.dp))
                            .background(Amber),
                    )
                    Spacer(Modifier.height(7.dp))
                    Text(
                        text = label,
                        color = tint,
                        fontSize = 15.sp,
                        fontWeight = if (on) FontWeight.SemiBold
                            else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
fun SebFilmsMode(
    films: List<SebFilm>,
    discovery: List<SebCatalogueItem> = emptyList(),
    discoveryShelves: List<SebDiscoveryShelf> = emptyList(),
    pendingAutoNext: SebNextUpItem? = null,
    selectedMode: SebMode = SebMode.FILMS,
    onSelectMode: (SebMode) -> Unit = {},
    onPlay: (VideoItem) -> Unit = {},
    onTrailer: (String) -> Unit = {},
    onMoreFrom: (String) -> Unit = {},
    onAutoNextCancel: () -> Unit = {},
    onSearch: () -> Unit = {},
    /** Real settings destination when the host wires one; without
     *  it Advanced expands real extra preferences in the sheet. */
    onAdvanced: (() -> Unit)? = null,
    motion: SebMotion? = null,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val m = rememberSebMetrics()
    val mo = motion ?: remember(m.f) { SebMotion(m.f) }

    var filter by remember {
        mutableStateOf(SebFilterState(
            unwatchedOnly = SebFilmsPrefs.hideWatched(ctx)))
    }
    var sort by remember { mutableStateOf(SebSort.RECENT) }
    var randomSeed by remember { mutableIntStateOf(0) }
    var sheet by remember { mutableStateOf<SebInfoItem?>(null) }
    var seriesOpen by remember { mutableStateOf<SebFilm?>(null) }
    var filterSheet by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var advancedOpen by remember { mutableStateOf(false) }
    BackHandler(enabled = menuOpen) { menuOpen = false }
    var sortSheet by remember { mutableStateOf(false) }
    // Rolled once per page open: Featured is random, not fixed.
    val featuredSeed = remember(selectedMode) { Random.nextInt() }
    var listOn by remember(sheet?.key) {
        mutableStateOf(sheet?.key?.let { SebMyList.has(ctx, it) } ?: false)
    }
    var myRating by remember(sheet?.key) {
        mutableStateOf(sheet?.key?.let { SebRatings.get(ctx, it) })
    }

    val filtered = remember(films, filter, sort) {
        sebApplyFilters(films, filter, sort) }
    val movieCount = films.count { !it.isSeries }
    val showCount = films.count { it.isSeries }

    val openSheet: (SebFilm) -> Unit = { film ->
        val id = film.imdbId
        val trailer = id?.let {
            SebCinemeta.cachedMeta(ctx, film.type, it)?.trailer?.ytId }
        sheet = sebInfoOfLocal(film, trailer)
    }

    // Never a dead tap: a film with no playable file (missing /
    // unmounted) opens its info sheet instead of doing nothing.
    val openLocal: (SebFilm) -> Unit = { film ->
        if (film.isSeries) seriesOpen = film
        else film.resumeFile?.let(onPlay) ?: openSheet(film)
    }

    // Featured: a random owned library title, rolled once per
    // page open via featuredSeed. No trending/catalogue pick here
    // even when online — an unowned hero in Library read as a
    // title he has but cannot play; trending is Discovery-only.
    val hero = sebRandomLibraryPick(films, featuredSeed)
    // The grid never repeats the Featured title underneath it.
    val gridFilms = remember(filtered, hero?.key) {
        filtered.filter { it.key != hero?.key } }

    // The folder view replaces the page, and its back goes one level up.
    val openSeries = seriesOpen
    BackHandler(enabled = openSeries != null) { seriesOpen = null }
    if (openSeries != null) {
        SebSeriesScreen(
            film = openSeries,
            listOn = SebMyList.has(ctx, openSeries.key),
            m = m, motion = mo,
            onPlay = onPlay,
            onInfo = { openSheet(openSeries) },
            onToggleList = {
                SebMyList.toggle(ctx, SebMyList.entryOf(openSeries))
            },
            onBack = { seriesOpen = null },
            selectedMode = selectedMode,
            // Leaving via the bottom bar closes the folder view
            // first; otherwise the series page stayed on screen
            // under the new mode and needed a second tap.
            onSelectMode = { mode ->
                seriesOpen = null; onSelectMode(mode) },
            modifier = modifier,
        )
        if (sheet != null) {
            SebInfoSheetHost(
                item = sheet!!, m = m, motion = mo,
                listOn = listOn, myRating = myRating,
                onDismiss = { sheet = null },
                onPlay = { sheet?.localFilm?.resumeFile?.let(onPlay)
                    sheet = null },
                onDownload = null,
                onTrailer = { id -> onTrailer(id) },
                onToggleList = {
                    listOn = SebMyList.toggle(
                        ctx, SebMyList.entryOf(openSeries))
                },
                onRate = { stars ->
                    sheet?.let { s ->
                        SebRatings.set(ctx, s.key, stars)
                        myRating = stars
                    }
                },
                onMoreFrom = onMoreFrom,
            )
        }
        return
    }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().background(Bg)) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                item(key = "title") {
                    Column(Modifier.fillMaxWidth()
                        .padding(horizontal = 18.dp)) {
                        Spacer(Modifier.height(14.dp))
                        Row(Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically) {
                            SebCircleButton(Icons.Outlined.Home,
                                Settings.tr("Home", "الرئيسية"),
                                onClick = { onSelectMode(SebMode.HOME) })
                            Spacer(Modifier.width(14.dp))
                            Text(
                                when (selectedMode) {
                                    SebMode.SERIES -> Settings.tr(
                                        "Series", "مسلسلات")
                                    SebMode.DISCOVERY -> Settings.tr(
                                        "Discovery", "اكتشف")
                                    else -> Settings.tr(
                                        "Films", "أفلام")
                                },
                                color = TextMain,
                                fontFamily = FontFamily.Serif,
                                fontSize = 30.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            // Same circle as Home: the bare icons
                            // read as a different, unfinished bar.
                            SebCircleButton(Icons.Outlined.Search,
                                Settings.tr("Search", "بحث"), onSearch)
                            Spacer(Modifier.width(10.dp))
                            // Named: a trailing lambda would bind
                            // to tint (last param), not onClick.
                            SebCircleButton(Icons.Outlined.Menu,
                                Settings.tr("Menu", "القائمة"),
                                onClick = { menuOpen = true })
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            when {
                                // Discovery counts its own catalogue,
                                // not the library behind it.
                                selectedMode == SebMode.DISCOVERY ->
                                    if (discovery.size == 1)
                                        Settings.tr("1 title to browse",
                                            "عنوان واحد للتصفح")
                                    else Settings.tr(
                                        "${discovery.size} titles to browse",
                                        "${discovery.size} عنوان للتصفح")
                                filter.active -> Settings.tr(
                                    "${filtered.size} of ${films.size} shown",
                                    "${filtered.size} من ${films.size}")
                                selectedMode == SebMode.SERIES ->
                                    if (Settings.isArabic)
                                        "$showCount مسلسل"
                                    else "$showCount " +
                                        if (showCount == 1) "show"
                                        else "shows"
                                Settings.isArabic ->
                                    "$movieCount فيلم · $showCount مسلسل"
                                else -> buildString {
                                    append(movieCount)
                                        .append(if (movieCount == 1)
                                            " film" else " films")
                                    append(" · ").append(showCount)
                                        .append(if (showCount == 1)
                                            " show" else " shows")
                                }
                            },
                            color = TextMuted, fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(16.dp))
                    }
                }

                if (selectedMode == SebMode.DISCOVERY) {
                    if (discoveryShelves.isNotEmpty()) {
                        item(key = "discoveryOnly") {
                          Box(Modifier.animateItem()) {
                            SebDiscoverySection(
                                shelves = discoveryShelves,
                                m = m, motion = mo,
                                onOpen = { item ->
                                    sheet = sebInfoOfCatalogue(item) },
                            )
                          }
                            Spacer(Modifier.height(m.l))
                        }
                    } else {
                        item(key = "discoveryEmpty") {
                            Text(Settings.tr(
                                "Discovery is empty right now. " +
                                    "It fills when you are online.",
                                "اكتشف فاضي دلوقتي. هيتملى لما " +
                                    "تكون أونلاين."),
                                color = TextMuted, fontSize = m.body,
                                modifier = Modifier
                                    .padding(horizontal = 18.dp))
                        }
                    }
                } else {
                    if (hero != null) {
                        item(key = "hero") {
                            SebStagger(0, mo) {
                                FilmsFeatured(
                                    hero = hero,
                                    m = m, motion = mo,
                                    onPlay = { openLocal(hero) },
                                    onInfo = { openSheet(hero) },
                                )
                            }
                            Spacer(Modifier.height(18.dp))
                        }
                    }
                    if (films.isEmpty()) {
                        item(key = "empty") {
                            Column(Modifier.fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = m.l)) {
                                Text(Settings.tr("Nothing here yet", "لا شيء هنا بعد"),
                                    color = TextMain,
                                    fontFamily = FontFamily.Serif,
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(m.xs))
                                Text(Settings.tr(
                                    "Films and shows appear here as soon " +
                                        "as the library has a file.",
                                    "الأفلام والمسلسلات هتظهر هنا أول " +
                                        "ما المكتبة يكون فيها ملف."),
                                    color = TextMuted, fontSize = m.body,
                                    maxLines = 3)
                            }
                        }
                    } else {
                    item(key = "controls") {
                        SebStagger(1, mo) {
                            Row(
                                Modifier.fillMaxWidth()
                                    .padding(horizontal = 18.dp),
                                horizontalArrangement =
                                    Arrangement.spacedBy(10.dp),
                            ) {
                                FilmsPill(
                                    Settings.tr("Filter", "فلترة"),
                                    filter.active, mo,
                                    Modifier.weight(1f)) {
                                    filterSheet = true }
                                FilmsPill(
                                    Settings.tr("Sort", "ترتيب"),
                                    sort != SebSort.RECENT, mo,
                                    Modifier.weight(1f)) {
                                    sortSheet = true }
                                FilmsPill(
                                    Settings.tr("Random", "عشوائي"),
                                    false, mo, Modifier.weight(1f)) {
                                    randomSeed++
                                    val pick = sebRandom(filtered,
                                        randomSeed)
                                    if (pick != null) openLocal(pick)
                                }
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                    }
                    item(key = "libraryHead") {
                        Text(
                            if (filter.active)
                                Settings.tr("Results", "النتائج")
                            else Settings.tr(
                                "In your library", "في مكتبتك"),
                            color = TextMain,
                            fontFamily = FontFamily.Serif,
                            fontSize = 25.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                                .padding(horizontal = 18.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        if (filtered.isEmpty()) {
                            Text(Settings.tr(
                                "Nothing matches this filter.",
                                "لا شيء يطابق هذه الفلترة."),
                                color = TextMuted, fontSize = 14.sp,
                                modifier = Modifier.padding(
                                    horizontal = 18.dp, vertical = m.s))
                        }
                    }
                    // The library itself: one 3-column poster grid,
                    // every title once. No wide rows, no rails
                    // repeating these posters underneath.
                    itemsIndexed(gridFilms.chunked(3),
                        key = { _, row -> row.first().key }) {
                            rowIndex, row ->
                        Box(Modifier.animateItem()) {
                            BoxWithConstraints(
                                Modifier.fillMaxWidth()
                                    .padding(horizontal = 18.dp)) {
                                val gap = 10.dp
                                val cardW = (maxWidth - gap * 2) / 3
                                val cardH = cardW * 1.4f
                                Row(Modifier.fillMaxWidth(),
                                    horizontalArrangement =
                                        Arrangement.spacedBy(gap)) {
                                    row.forEachIndexed { col, film ->
                                        SebStagger(
                                            (rowIndex * 3 + col) % 8, mo) {
                                            val art = sebArt(ctx, film.type,
                                                film.title, film.year)
                                            SebPosterCard(
                                                film = film, art = art,
                                                cardW = cardW, cardH = cardH,
                                                m = m, motion = mo,
                                                showProgress =
                                                    film.progress > 0.02f &&
                                                        film.progress < 0.95f,
                                                onClick = { openLocal(film) },
                                                onLongClick = {
                                                    openSheet(film) },
                                            )
                                        }
                                    }
                                    repeat(3 - row.size) {
                                        Spacer(Modifier.width(cardW))
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                    }
                }
                item(key = "tail") { Spacer(Modifier.height(m.l)) }
            }
            SebBottomBar(selected = selectedMode,
                onSelect = onSelectMode, m = m, motion = mo)
        }

        SebAutoNextOverlay(
            item = pendingAutoNext, m = m, motion = mo,
            onPlay = { pendingAutoNext?.episode?.file?.let(onPlay) },
            onDismiss = onAutoNextCancel,
        )

        if (filterSheet) {
            SebSheet(motion = mo, onDismiss = { filterSheet = false }) {
                SebFilterSheetBody(
                    state = filter, genres = sebGenres(films),
                    decades = sebDecades(films),
                    m = m, motion = mo,
                    onChange = { next ->
                        filter = next
                        SebFilmsPrefs.setHideWatched(
                            ctx, next.unwatchedOnly)
                    },
                    onClose = { filterSheet = false },
                )
            }
        }
        if (sortSheet) {
            SebSheet(motion = mo, onDismiss = { sortSheet = false }) {
                SebSortSheetBody(current = sort, m = m, motion = mo,
                    onPick = { sort = it; sortSheet = false })
            }
        }

        val open = sheet
        if (open != null) {
            SebInfoSheetHost(
                item = open, m = m, motion = mo,
                listOn = listOn, myRating = myRating,
                onDismiss = { sheet = null },
                onPlay = if (open.isLocal) ({
                    open.localFilm?.resumeFile?.let(onPlay)
                    sheet = null }) else null,
                onDownload = null,
                onTrailer = { id -> onTrailer(id) },
                onToggleList = {
                    listOn = SebMyList.toggle(ctx, SebMyList.Entry(
                        id = open.key, title = open.title,
                        year = open.year, type = open.type,
                        imdbId = open.imdbId, addedAt = 0L))
                },
                onRate = { stars ->
                    SebRatings.set(ctx, open.key, stars)
                    myRating = stars },
                onMoreFrom = onMoreFrom,
            )
        }

        // Reference side sheet (Films settings), real prefs only.
        SebModeSheet(
            open = menuOpen,
            modeLabel = Settings.tr("Films", "أفلام"),
            onDismiss = { menuOpen = false },
            onAdvanced = {
                if (onAdvanced != null) {
                    menuOpen = false
                    onAdvanced()
                } else {
                    advancedOpen = !advancedOpen
                }
            },
        ) {
            SebModeSheetToggle(Icons.Outlined.PlayCircle,
                Settings.tr("Autoplay", "تشغيل تلقائي"),
                Settings.autoplayNext) {
                Settings.autoplayNext = it; Settings.save()
            }
            SebModeSheetRow(Icons.Outlined.TextFields,
                Settings.tr("Subtitles", "الترجمة"),
                langLabel(Settings.prefSubLang) + "  ›") {
                Settings.prefSubLang = nextLang(Settings.prefSubLang)
                Settings.save()
            }
            SebModeSheetRow(Icons.Outlined.Tune,
                Settings.tr("Subtitle style", "شكل الترجمة"),
                styleLabel(Settings.subtitleLayout) + "  ›") {
                Settings.subtitleLayout = when (Settings.subtitleLayout) {
                    "Classic" -> "Cinema"
                    "Cinema" -> "Raised"
                    "Raised" -> "Top"
                    else -> "Classic"
                }
                Settings.save()
            }
            SebModeSheetRow(Icons.Outlined.GraphicEq,
                Settings.tr("Quality", "الجودة"),
                qualityLabel(Settings.performanceMode) + "  ›") {
                Settings.performanceMode =
                    when (Settings.performanceMode) {
                        "Auto" -> "Performance"
                        "Performance" -> "Balanced"
                        "Balanced" -> "Quality"
                        else -> "Auto"
                    }
                Settings.save()
            }
            SebModeSheetToggle(Icons.Outlined.Visibility,
                Settings.tr("Hide watched", "إخفاء المشاهَد"),
                filter.unwatchedOnly) { hide ->
                filter = filter.copy(unwatchedOnly = hide)
                SebFilmsPrefs.setHideWatched(ctx, hide)
            }
            var skipIntro by remember(menuOpen) {
                mutableStateOf(SebFilmsPrefs.skipIntro(ctx)) }
            SebModeSheetToggle(Icons.Outlined.SkipNext,
                Settings.tr("Skip intro", "تخطي المقدمة"), skipIntro) {
                skipIntro = it
                SebFilmsPrefs.setSkipIntro(ctx, it)
            }
            var previews by remember(menuOpen) {
                mutableStateOf(SebFilmsPrefs.autoplayPreviews(ctx)) }
            SebModeSheetToggle(Icons.Outlined.PlayCircle,
                Settings.tr("Autoplay previews", "معاينة تلقائية"),
                previews) {
                previews = it
                SebFilmsPrefs.setAutoplayPreviews(ctx, it)
            }
            SebModeSheetRow(Icons.Outlined.Audiotrack,
                Settings.tr("Audio track", "مسار الصوت"),
                langLabel(Settings.prefAudioLang) + "  ›") {
                Settings.prefAudioLang =
                    nextLang(Settings.prefAudioLang)
                Settings.save()
            }
            SebModeSheetRow(Icons.Outlined.Speed,
                Settings.tr("Speed", "السرعة"),
                speedLabel(Settings.defaultSpeed) + "  ›") {
                Settings.defaultSpeed = when (Settings.defaultSpeed) {
                    1f -> 1.25f; 1.25f -> 1.5f; 1.5f -> 2f
                    2f -> 0.75f
                    else -> 1f
                }
                Settings.save()
            }
            var sleep by remember(menuOpen) {
                mutableStateOf(SebFilmsPrefs.sleepTimer(ctx)) }
            SebModeSheetToggle(Icons.Outlined.Bedtime,
                Settings.tr("Sleep timer", "مؤقت النوم"), sleep) {
                sleep = it
                SebFilmsPrefs.setSleepTimer(ctx, it)
            }
            if (advancedOpen && onAdvanced == null) {
                Spacer(Modifier.height(8.dp))
                SebModeSheetToggle(Icons.Outlined.PlayCircle,
                    Settings.tr("Background play", "تشغيل في الخلفية"),
                    Settings.backgroundPlay) {
                    Settings.backgroundPlay = it; Settings.save()
                }
                SebModeSheetToggle(Icons.Outlined.PlayCircle,
                    Settings.tr("Picture in picture", "صورة داخل صورة"),
                    Settings.pipOn) {
                    Settings.pipOn = it; Settings.save()
                }
                SebModeSheetToggle(Icons.Outlined.PlayCircle,
                    Settings.tr("Resume where left", "كمّل من حيث وقفت"),
                    Settings.resumeOn) {
                    Settings.resumeOn = it; Settings.save()
                }
                SebModeSheetToggle(Icons.Outlined.Tune,
                    Settings.tr("Animations", "الحركات"),
                    Settings.animations) {
                    Settings.animations = it; Settings.save()
                }
            }
        }
    }
}

/** Outlined control pill (Filter / Sort / Random): amber when its
 *  state is active, quiet outline otherwise. */
@Composable
private fun FilmsPill(
    label: String,
    active: Boolean,
    motion: SebMotion,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val tint by animateColorAsState(
        if (active) Amber else TextMuted,
        tween(motion.chipMs), label = "filmsPillTint")
    Box(
        modifier.height(46.dp)
            .clip(RoundedCornerShape(23.dp))
            .border(1.dp,
                if (active) Amber.copy(alpha = 0.65f)
                else TextMuted.copy(alpha = 0.35f),
                RoundedCornerShape(23.dp))
            .background(
                if (active) Amber.copy(alpha = 0.12f)
                else Color.Transparent)
            .sebPress(motion, onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = tint,
            fontSize = 15.sp,
            fontWeight = if (active) FontWeight.SemiBold
                else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp),
        )
    }
}

/** Preferred-language label for the menu rows; "" means Any, the
 *  same stored values the settings ChoiceRows use. */
private fun langLabel(code: String): String = when (code) {
    "ar" -> Settings.tr("Arabic", "العربية")
    "en" -> Settings.tr("English", "الإنجليزية")
    "ja" -> Settings.tr("Japanese", "اليابانية")
    "ko" -> Settings.tr("Korean", "الكورية")
    else -> Settings.tr("Any", "أي لغة")
}

private fun nextLang(code: String): String = when (code) {
    "" -> "ar"
    "ar" -> "en"
    "en" -> "ja"
    "ja" -> "ko"
    else -> ""
}

private fun styleLabel(layout: String): String = when (layout) {
    "Cinema" -> Settings.tr("Cinema", "سينما")
    "Raised" -> Settings.tr("Raised", "مرفوعة")
    "Top" -> Settings.tr("Top", "فوق")
    "Custom" -> Settings.tr("Custom", "مخصصة")
    "Smart" -> Settings.tr("Smart", "ذكية")
    else -> Settings.tr("Classic", "كلاسيك")
}

private fun qualityLabel(mode: String): String = when (mode) {
    "Performance" -> Settings.tr("Performance", "أداء")
    "Balanced" -> Settings.tr("Balanced", "متوازنة")
    "Quality" -> Settings.tr("Quality", "جودة")
    else -> Settings.tr("Auto", "تلقائي")
}

private fun speedLabel(speed: Float): String =
    if (speed == speed.toInt().toFloat()) "${speed.toInt()}×"
    else "${speed}×"

/**
 * The Featured hero: always an owned library title, so Play is
 * always real. (Unowned trending heroes were removed from
 * Library; they belong to Discovery's shelves only.)
 */
@Composable
private fun FilmsFeatured(
    hero: SebFilm,
    m: SebMetrics,
    motion: SebMotion,
    onPlay: () -> Unit,
    onInfo: () -> Unit,
) {
    SebHero(
        film = hero, backdrop = sebBackdropArt(hero),
        m = m, motion = motion,
        onPlay = onPlay,
        onInfo = onInfo,
        kicker = Settings.tr("FEATURED", "مميز"),
    )
}

/** Small wrapper so the sheet's call site stays one shape in two places. */
@Composable
private fun SebInfoSheetHost(
    item: SebInfoItem,
    m: SebMetrics,
    motion: SebMotion,
    listOn: Boolean,
    myRating: Int?,
    onDismiss: () -> Unit,
    onPlay: (() -> Unit)?,
    onDownload: (() -> Unit)?,
    onTrailer: (String) -> Unit,
    onToggleList: () -> Unit,
    onRate: (Int?) -> Unit,
    onMoreFrom: (String) -> Unit,
) {
    SebInfoSheet(
        item = item, myListOn = listOn, myRating = myRating,
        m = m, motion = motion, onDismiss = onDismiss,
        onPlay = onPlay, onDownload = onDownload, onTrailer = onTrailer,
        onToggleList = onToggleList, onRate = onRate,
        onMoreFrom = onMoreFrom,
    )
}

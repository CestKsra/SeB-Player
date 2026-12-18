package com.ksra.sebplayer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Brightness6
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FormatLineSpacing
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.ScreenLockPortrait
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Legacy one-shot tab hand-off. Books has no Discovery/Library
 *  tab now; any stale request is consumed by the reader host and
 *  lands on Books instead of resurrecting either page. */
object BooksTabRequest {
    @Volatile private var pendingTab: String? = null
    fun request(tab: String) { pendingTab = tab }
    fun consume(): String? = pendingTab.also { pendingTab = null }
}

/** One-shot open-book hand-off: Books Home requests a book by id and
 *  routes to the existing Books screen, which consumes it once its
 *  library is loaded and opens the reader for that exact book. */
object BooksOpenRequest {
    @Volatile private var pendingId: String? = null
    fun request(id: String) { pendingId = id }
    fun peek(): String? = pendingId
    fun clear() { pendingId = null }
}

/**
 * Books mode as one screen: it scans the library once, keeps the list
 * live, and hosts the approved Home, the reference menu sheet and
 * the Books Advanced page.
 *
 * The scan is the same [scanBooks] the existing Books screen uses, with
 * its cached-first callback, so the Home paints from the index in one
 * frame and fills in what the scan finds a moment later. Nothing is
 * duplicated and nothing is scanned twice while the mode is open.
 *
 * Every menu/Advanced row reads and writes the reader's real stored
 * preference through [BooksPrefs]; tapping a value row cycles it to
 * the next real option. Nothing shown here is decorative.
 */
@Composable
fun BooksHomeShell(
    onHome: () -> Unit,
    onMenu: () -> Unit = {},
    onOpenExisting: (String) -> Unit = {},
    onOpenBook: (BookItem) -> Unit,
    onOpenLibrary: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    var books by remember { mutableStateOf<List<BookItem>>(emptyList()) }
    // A search deep link lands here with a pending open request:
    // go straight to the reader host inside this shell instead of
    // resurrecting the old standalone Library route.
    var mode by remember { mutableStateOf(
        if (BooksOpenRequest.peek() != null) SebBooksMode.READER
        else SebBooksMode.BOOKS) }
    // Where the reader returns to (Books or Reviews), so opening
    // from Reviews does not lose that context.
    var readerReturn by remember { mutableStateOf(SebBooksMode.BOOKS) }
    var menuOpen by remember { mutableStateOf(false) }
    var advancedOpen by remember { mutableStateOf(false) }
    // Bumped after every preference change so sheet/Advanced values
    // re-read the stored value they just wrote.
    var prefTick by remember { mutableIntStateOf(0) }
    BackHandler(enabled = menuOpen) { menuOpen = false }
    BackHandler(enabled = advancedOpen) { advancedOpen = false }

    val shellScope = androidx.compose.runtime
        .rememberCoroutineScope()
    LaunchedEffect(Unit) {
        // Entrance first: cover decodes wait for the 420ms
        // screenEnter to finish (BooksEntranceGate), and the
        // heavy scan (MediaStore + walk + probing) is deferred
        // past it too. The cached index still paints in the
        // first frames — entry contention was scan + covers +
        // double Home rebuild all inside the animation.
        armBooksEntranceGate(Motion.screenMs + 40L)
        // Same 25 s bound as the existing Books screen: a hung scan
        // keeps the cached library instead of a blank Home forever.
        val found = withTimeoutOrNull(25_000) {
            withContext(Dispatchers.IO) {
                scanBooks(ctx,
                    deferHeavyMs = Motion.screenMs + 60L,
                    onCached = { cached ->
                        // Paint from the index first, on the
                        // main thread; skip the assignment
                        // (and the Home rebuild it triggers)
                        // when nothing displayable changed.
                        if (booksDisplaySignature(cached) !=
                            booksDisplaySignature(books))
                            books = cached
                    })
            }
        }
        if (found != null &&
            (found.isNotEmpty() || books.isEmpty()) &&
            booksDisplaySignature(found) !=
                booksDisplaySignature(books)) {
            books = found
        }
        // Idle cover prefetch, strong devices only (Perf
        // tier >= 2): warm the disk/memory cache for the
        // first shelf after entry settles, through the same
        // Perf-gated cover gate. Weak tiers never prefetch —
        // covers load on demand, one at a time.
        if (Perf.prefetchPosters && books.isNotEmpty()) {
            shellScope.launch(Dispatchers.IO) {
                delay(1_500)
                books.take(18).forEach { b ->
                    runCatching { bookCover(ctx, b) } }
            }
        }
    }

    // Download watcher, isolated in its own composable:
    // reading LinkDownloads.jobs here subscribed the WHOLE
    // shell (Home included) to every download progress tick.
    // The watcher reads jobs via snapshotFlow instead, so
    // progress ticks recompose nothing and only a finished
    // book touches the library list.
    BooksShellDownloadWatcher(
        currentBooks = { books },
        currentMode = { mode },
        onBooks = { updated ->
            if (booksDisplaySignature(updated) !=
                booksDisplaySignature(books)) books = updated
        },
    )

    Box(modifier.fillMaxSize().background(Bg)) {
        when (mode) {
            SebBooksMode.BOOKS -> BooksHomeScreen(
                modifier = Modifier.screenEnter(mode),
                books = books,
                onHome = onHome,
                onMenu = { menuOpen = true },
                onOpenBook = { book ->
                    BooksOpenRequest.request(book.id)
                    readerReturn = SebBooksMode.BOOKS
                    mode = SebBooksMode.READER
                },
                onOpenShelf = { _ -> },
                onSeeAll = { mode = SebBooksMode.REVIEWS },
                onModeSelect = { picked -> mode = picked },
                selectedMode = mode,
            )
            SebBooksMode.REVIEWS -> BooksReviewsScreen(
                modifier = Modifier.screenEnter(mode),
                books = books,
                onHome = onHome,
                onMenu = { menuOpen = true },
                onOpenBook = { book ->
                    BooksOpenRequest.request(book.id)
                    readerReturn = SebBooksMode.REVIEWS
                    mode = SebBooksMode.READER
                },
                onModeSelect = { picked -> mode = picked },
            )
            // Internal reader host only. It is not a Library tab
            // and carries no Discovery catalogue.
            SebBooksMode.READER ->
                BooksScreen(
                    onBack = { mode = readerReturn },
                    initialTab = "Books",
                    onModeSelect = { picked -> mode = picked },
                    // Already scanned for Home: no second scan.
                    initialBooks = books,
                    // One list across mode switches: renames/
                    // removes in the reader host update Home and
                    // Reviews immediately.
                    onBooksChanged = { updated ->
                        if (updated !== books) books = updated })
        }

        // Reference side sheet: profile header (SE / Shehab /
        // Books), the reading rows, Advanced settings, footer.
        // The old app drawer never opens here.
        key(prefTick) {
            SebModeSheet(
                open = menuOpen,
                modeLabel = "Books",
                onDismiss = { menuOpen = false },
                onAdvanced = {
                    menuOpen = false
                    advancedOpen = true
                },
            ) {
                SebModeSheetRow(Icons.Outlined.DarkMode, "Theme",
                    BooksPrefs.themeLabel(ctx)) {
                    BooksPrefs.cycleTheme(ctx); prefTick++
                }
                SebModeSheetRow(Icons.Outlined.FormatSize,
                    "Font & size", BooksPrefs.fontLabel(ctx)) {
                    BooksPrefs.cycleFontSize(ctx); prefTick++
                }
                SebModeSheetRow(Icons.Outlined.FormatLineSpacing,
                    "Line spacing", BooksPrefs.lineLabel(ctx)) {
                    BooksPrefs.cycleLineSpacing(ctx); prefTick++
                }
                SebModeSheetRow(Icons.Outlined.Timer, "Reading goal",
                    "${BooksPrefs.goalMinutes(ctx)} min") {
                    BooksPrefs.cycleGoal(ctx); prefTick++
                }
                SebModeSheetRow(Icons.Outlined.SwapHoriz, "Page turn",
                    BooksPrefs.pageTurnLabel(ctx)) {
                    BooksPrefs.cyclePageTurn(ctx); prefTick++
                }
                SebModeSheetToggle(Icons.Outlined.RecordVoiceOver,
                    "Text to speech", BooksPrefs.ttsEnabled(ctx)) {
                    BooksPrefs.setTtsEnabled(ctx, it); prefTick++
                }
                SebModeSheetRow(Icons.Outlined.Brightness6,
                    "Brightness", BooksPrefs.brightnessLabel(ctx)) {
                    BooksPrefs.cycleBrightness(ctx); prefTick++
                }
                SebModeSheetToggle(
                    Icons.Outlined.ScreenLockPortrait,
                    "Keep screen on", BooksPrefs.keepScreenOn(ctx)) {
                    BooksPrefs.setKeepScreenOn(ctx, it); prefTick++
                }
                SebModeSheetToggle(Icons.Outlined.Sync,
                    "Sync position", BooksPrefs.syncPosition(ctx)) {
                    BooksPrefs.setSyncPosition(ctx, it); prefTick++
                }
                SebModeSheetRow(Icons.Outlined.Translate,
                    "Dictionary", BooksPrefs.dictionaryLabel(ctx)) {
                    BooksPrefs.cycleDictionary(ctx); prefTick++
                }
            }
        }

        if (advancedOpen) {
            Box(Modifier.fillMaxSize().screenEnter(advancedOpen)) {
            BooksAdvancedPage(
                books = books,
                prefTick = prefTick,
                onPrefChanged = { prefTick++ },
                onBack = { advancedOpen = false },
                onOpenLibrary = {
                    advancedOpen = false
                    mode = SebBooksMode.BOOKS
                },
                onOpenDiscovery = {
                    advancedOpen = false
                    mode = SebBooksMode.REVIEWS
                },
            )
            }
        }
    }
}

/**
 * Books Advanced settings, in the reference sections. READING is
 * the reader's real preferences, LIBRARY counts the real library,
 * STORAGE sums the real book files. Rows that cycle say so by
 * changing their value on tap; toggles write immediately.
 */
@Composable
private fun BooksAdvancedPage(
    books: List<BookItem>,
    prefTick: Int,
    onPrefChanged: () -> Unit,
    onBack: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenDiscovery: () -> Unit,
) {
    val ctx = LocalContext.current
    // "Books" / "Book files" count real books, not study PDFs that
    // live under Files, and not duplicate copies of one book.
    val readable = remember(books) {
        books.filter { !it.missing && isBookItem(it) } }
    var groupedCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(books) {
        groupedCount = withContext(Dispatchers.Default) {
            groupBookCopies(readable,
                BooksStore.preferredCopies(ctx)) {
                BooksStore.progress(ctx, it.id) }.size }
    }
    val totalBytes = remember(readable) {
        readable.sumOf { it.sizeBytes } }
    val shelves = remember(books, prefTick) {
        ShelfStore.shelves(ctx)
    }
    Column(
        Modifier.fillMaxSize().background(Bg)
            .statusBarsPadding().navigationBarsPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(
                start = SebSpec.Margin, end = SebSpec.Margin,
                top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SebCircleButton(Icons.Outlined.ChevronLeft, "Back", onBack)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Advanced settings", color = TextMain,
                    fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Books", color = TextMuted, fontSize = 13.sp,
                    maxLines = 1)
            }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = SebSpec.Margin),
        ) {
            key(prefTick) {
                AdvancedSection("READING")
                AdvancedRow(Icons.Outlined.DarkMode, "Theme",
                    BooksPrefs.themeLabel(ctx)) {
                    BooksPrefs.cycleTheme(ctx); onPrefChanged()
                }
                AdvancedRow(Icons.Outlined.FormatSize, "Font & size",
                    BooksPrefs.fontLabel(ctx)) {
                    BooksPrefs.cycleFontSize(ctx); onPrefChanged()
                }
                AdvancedToggle(Icons.Outlined.MenuBook, "Serif font",
                    BooksPrefs.serif(ctx)) {
                    BooksPrefs.setSerif(ctx, it); onPrefChanged()
                }
                AdvancedRow(Icons.Outlined.FormatLineSpacing,
                    "Line spacing", BooksPrefs.lineLabel(ctx)) {
                    BooksPrefs.cycleLineSpacing(ctx); onPrefChanged()
                }
                AdvancedRow(Icons.Outlined.SwapHoriz, "Margins",
                    "${BooksPrefs.margin(ctx).toInt()} dp") {
                    BooksPrefs.cycleMargin(ctx); onPrefChanged()
                }
                AdvancedRow(Icons.Outlined.SwapHoriz, "Page turn",
                    BooksPrefs.pageTurnLabel(ctx)) {
                    BooksPrefs.cyclePageTurn(ctx); onPrefChanged()
                }
                AdvancedRow(Icons.Outlined.Timer, "Reading goal",
                    "${BooksPrefs.goalMinutes(ctx)} min") {
                    BooksPrefs.cycleGoal(ctx); onPrefChanged()
                }
                AdvancedToggle(Icons.Outlined.RecordVoiceOver,
                    "Text to speech", BooksPrefs.ttsEnabled(ctx)) {
                    BooksPrefs.setTtsEnabled(ctx, it); onPrefChanged()
                }
                AdvancedRow(Icons.Outlined.RecordVoiceOver,
                    "Read-aloud speed",
                    String.format(java.util.Locale.US, "%.1fx",
                        BooksPrefs.ttsRate(ctx))) {
                    BooksPrefs.cycleTtsRate(ctx); onPrefChanged()
                }
                AdvancedRow(Icons.Outlined.Brightness6, "Brightness",
                    BooksPrefs.brightnessLabel(ctx)) {
                    BooksPrefs.cycleBrightness(ctx); onPrefChanged()
                }
                AdvancedRow(Icons.Outlined.Brightness6,
                    "Warm night filter",
                    "${(BooksPrefs.warm(ctx) * 100).toInt()}%") {
                    BooksPrefs.cycleWarm(ctx); onPrefChanged()
                }
                AdvancedToggle(Icons.Outlined.ScreenLockPortrait,
                    "Keep screen on", BooksPrefs.keepScreenOn(ctx)) {
                    BooksPrefs.setKeepScreenOn(ctx, it); onPrefChanged()
                }
                AdvancedToggle(Icons.Outlined.Sync, "Sync position",
                    BooksPrefs.syncPosition(ctx),
                    note = "Remember where you stopped, on this phone") {
                    BooksPrefs.setSyncPosition(ctx, it); onPrefChanged()
                }
                AdvancedRow(Icons.Outlined.Translate, "Dictionary",
                    BooksPrefs.dictionaryLabel(ctx)) {
                    BooksPrefs.cycleDictionary(ctx); onPrefChanged()
                }
                AdvancedRow(Icons.Outlined.Language, "App language",
                    if (Settings.isArabic) "العربية" else "English") {
                    Settings.applyAppLanguage(
                        if (Settings.isArabic) "en" else "ar")
                    onPrefChanged()
                }

                AdvancedSection("REVIEWS")
                AdvancedRow(Icons.Outlined.AutoStories, "Books",
                    "$groupedCount", onClick = onOpenLibrary)
                AdvancedRow(Icons.Outlined.FolderOpen, "Your shelves",
                    "${shelves.size}", onClick = onOpenLibrary)
                AdvancedRow(Icons.Outlined.MenuBook, "Reviews",
                    "", onClick = onOpenDiscovery)
                AdvancedRow(Icons.Outlined.Timer, "Read today",
                    "${BooksStore.todayMinutes(ctx)} min")
                AdvancedRow(Icons.Outlined.Timer, "Total reading",
                    "${BooksStore.totalMinutes(ctx)} min")

                AdvancedSection("STORAGE")
                AdvancedRow(Icons.Outlined.Storage, "Book files",
                    fmtSize(totalBytes))
                AdvancedRow(Icons.Outlined.Storage, "EPUB",
                    fmtSize(readable.filter { it.epub }
                        .sumOf { it.sizeBytes }))
                AdvancedRow(Icons.Outlined.Storage, "PDF",
                    fmtSize(readable.filter { !it.epub }
                        .sumOf { it.sizeBytes }))
                AdvancedRow(Icons.Outlined.Lock, "Missing files",
                    "${books.count { it.missing }}",
                    note = "Kept in the library, never deleted")
            }
            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun AdvancedSection(title: String) {
    Spacer(Modifier.height(22.dp))
    Text(
        title, color = Amber, fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold, maxLines = 1,
    )
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun AdvancedRow(
    icon: ImageVector,
    label: String,
    value: String,
    note: String? = null,
    // Null = a plain fact row (storage, minutes): it must not look
    // or feel tappable when tapping it does nothing.
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SebSpec.SurfaceHi)
            .border(1.dp, SebSpec.Hairline, RoundedCornerShape(14.dp))
            .then(if (onClick != null)
                Modifier.sebModePress(onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = TextMain.copy(alpha = 0.88f),
            modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(label, color = TextMain, fontSize = 15.5.sp,
                fontWeight = FontWeight.Medium, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            if (note != null) Text(note, color = TextMuted,
                fontSize = 12.sp, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
        }
        if (value.isNotBlank()) {
            Spacer(Modifier.width(10.dp))
            Text(value, color = Amber, fontSize = 14.sp,
                fontWeight = FontWeight.Medium, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 132.dp))
        }
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun AdvancedToggle(
    icon: ImageVector,
    label: String,
    checked: Boolean,
    note: String? = null,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SebSpec.SurfaceHi)
            .border(1.dp, SebSpec.Hairline, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = TextMain.copy(alpha = 0.88f),
            modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(label, color = TextMain, fontSize = 15.5.sp,
                fontWeight = FontWeight.Medium, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            if (note != null) Text(note, color = TextMuted,
                fontSize = 12.sp, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = SebSpec.OnAccent,
                checkedTrackColor = Amber,
                uncheckedThumbColor = TextMuted,
                uncheckedTrackColor = SebSpec.SurfaceHi,
            ),
        )
    }
    Spacer(Modifier.height(8.dp))
}

/**
 * Shell-level download watcher: a book that finishes while
 * Home (or another mode inside Books) is showing must appear
 * without leaving/re-entering. BooksScreen has its own
 * watcher for its status line; both insert by id and converge
 * on the one shell list. seenDoneBooks is seeded with
 * already-Done jobs so old downloads never re-trigger.
 *
 * Isolated on purpose: [LinkDownloads.jobs] is a snapshot
 * list mutated on every progress tick. Reading it in the
 * shell composition recomposed the whole Books Home per
 * tick. snapshotFlow + distinctUntilChanged on the Done-id
 * set means progress ticks cause no recomposition and no
 * effect relaunch here at all.
 */
@Composable
private fun BooksShellDownloadWatcher(
    currentBooks: () -> List<BookItem>,
    currentMode: () -> SebBooksMode,
    onBooks: (List<BookItem>) -> Unit,
) {
    val ctx = LocalContext.current
    var seenDoneBooks by remember { mutableStateOf(
        LinkDownloads.jobs.filter { it.status.startsWith("Done") }
            .map { it.id }.toSet()) }
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow {
            LinkDownloads.jobs
                .filter { it.quality == "Book" &&
                    it.status.startsWith("Done") }
                .map { it.id }.toSet()
        }.distinctUntilChanged().collect { doneIds ->
            val justDone = LinkDownloads.jobs.filter {
                it.quality == "Book" && it.id in doneIds &&
                    it.id !in seenDoneBooks }
            if (justDone.isEmpty()) return@collect
            seenDoneBooks = seenDoneBooks +
                justDone.map { it.id }
            justDone.forEach { job ->
                job.file?.let { f ->
                    if (f.exists()) {
                        val item = registerDownloadedBook(ctx, f)
                        val cur = currentBooks()
                        if (cur.none { it.id == item.id })
                            onBooks(listOf(item) + cur)
                    }
                }
            }
            // Full rescan (cache invalidated by register):
            // cover/author metadata and the durable index
            // catch up. The reader host has its own watcher;
            // don't scan twice.
            if (currentMode() == SebBooksMode.READER)
                return@collect
            val found = withTimeoutOrNull(25_000) {
                withContext(Dispatchers.IO) {
                    scanBooks(ctx, force = true) } }
            if (!found.isNullOrEmpty()) onBooks(found)
        }
    }
}

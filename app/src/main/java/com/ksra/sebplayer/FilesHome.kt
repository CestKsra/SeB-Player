package com.ksra.sebplayer

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** The three cells of Files mode, in the approved order. */
enum class SebFilesMode(val labelEn: String, val labelAr: String) {
    FILES("Files", "الملفات"),
    FOLDERS("Folders", "الفولدرات"),
    STORAGE("Space", "المساحة"),
}

private fun kindLabel(kind: FileKind, arabic: Boolean): String = when (kind) {
    FileKind.VIDEO -> if (arabic) "فيديو" else "Video"
    FileKind.DOCUMENT -> if (arabic) "مستندات" else "Documents"
    FileKind.AUDIO -> if (arabic) "صوت" else "Audio"
    FileKind.APP -> if (arabic) "تطبيقات" else "Apps"
}

private fun spaceLabel(category: SpaceCategory, arabic: Boolean): String =
    when (category) {
        SpaceCategory.APPS -> if (arabic) "تطبيقات" else "Apps"
        SpaceCategory.PHOTOS -> if (arabic) "صور" else "Photos"
        SpaceCategory.VIDEOS -> if (arabic) "فيديو" else "Videos"
        SpaceCategory.AUDIO -> if (arabic) "صوت" else "Audio"
        SpaceCategory.DOCUMENTS -> if (arabic) "مستندات" else "Documents"
        SpaceCategory.OTHER -> if (arabic) "أخرى" else "Other"
    }

/**
 * Files mode home, to the reference (Arabic RTL shown; the same
 * screen mirrors for English): Home circle, centred title and the
 * hamburger in the shared mode header; a storage card with real
 * used/free/total, a colour-segmented bar and real category
 * counts; the active-download card only while a real download is
 * running; then one rail per kind — Video (thumbnail, play circle,
 * duration badge), Documents (coloured PPT/PDF header), Audio,
 * Apps — each with its count pill; Files/Folders/Space tabs below.
 *
 * Chrome (header, tabs, menu sheet) stays LTR as in the reference;
 * the content column follows the app language direction.
 */
@Composable
fun FilesHomeScreen(
    rails: List<FileRail>,
    storage: StorageSummary,
    download: FileDownload?,
    onHome: () -> Unit,
    onMenu: () -> Unit = {},
    onOpenExisting: (String) -> Unit = {},
    onOpenFile: (FileRow) -> Unit,
    onOpenDownloads: () -> Unit,
    onRailMore: (FileRail) -> Unit,
    onModeSelect: (SebFilesMode) -> Unit,
    selectedMode: SebFilesMode = SebFilesMode.FILES,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val arabic = Settings.isArabic
    var menuOpen by remember { mutableStateOf(false) }
    // Files owns its three pages + rail/folder detail under one
    // persistent bottom bar. Routing Folders/Space out to legacy
    // screens is what made the bar disappear and lost scroll/state.
    var mode by remember(selectedMode) { mutableStateOf(selectedMode) }
    var detailTitle by remember { mutableStateOf<String?>(null) }
    var detailRows by remember { mutableStateOf<List<FileRow>>(emptyList()) }
    // Search filters every page of the mode (rails, folders,
    // folder/rail detail, largest) by name/badge/folder/path.
    var query by remember { mutableStateOf("") }
    BackHandler(enabled = menuOpen) { menuOpen = false }
    BackHandler(enabled = !menuOpen &&
        (detailTitle != null || mode != SebFilesMode.FILES)) {
        if (detailTitle != null) detailTitle = null
        else mode = SebFilesMode.FILES
    }

    // Audio/apps are not in the documents scan; fetch them for real
    // once, off the main thread, and fold them into rails + legend.
    var extra by remember { mutableStateOf<List<FileRow>>(emptyList()) }
    var extraLoaded by remember { mutableStateOf(false) }
    // Installed-apps + photos totals for the Space donut; null
    // until measured, so the donut never guesses a category.
    var spaceExtras by remember { mutableStateOf<SpaceExtras?>(null) }
    // "Scan now" replaces the passed-in snapshot with a fresh scan.
    var scannedRails by remember { mutableStateOf<List<FileRail>?>(null) }
    var scannedStorage by remember { mutableStateOf<StorageSummary?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var clearedThumbs by remember { mutableStateOf(false) }
    val motion = rememberSebMotion()
    val undo = rememberSebUndoState()

    LaunchedEffect(Unit) {
        FilesPrefs.load(ctx)
        val loaded = withContext(Dispatchers.IO) {
            runCatching { FilesData.scanExtra(ctx) }
                .getOrDefault(emptyList()) to
                runCatching { FilesData.scanSpaceExtras(ctx) }
                    .getOrDefault(SpaceExtras())
        }
        extra = loaded.first
        spaceExtras = loaded.second
        extraLoaded = true
    }

    // The documents scan and the audio/apps scan overlap: the same
    // song/APK arrived twice under two ids (d:<uri> and a:/p:<id>),
    // so rails showed duplicates and the storage legend counted
    // them twice. Dedupe by kind+name+size, then derive the legend
    // counts/bytes from the deduped rails themselves.
    val baseRails = dedupeRails(
        scannedRails ?: FilesData.withExtra(rails, extra))
    val rawStorage = scannedStorage
        ?: FilesData.storageWithExtra(storage, extra)
    val baseStorage = rawStorage.copy(
        slices = rawStorage.slices.map { slice ->
            val rows = baseRails.firstOrNull { it.kind == slice.kind }
                ?.rows.orEmpty()
            slice.copy(bytes = rows.sumOf { it.sizeBytes },
                count = rows.size)
        })
    // Donut slices: apps = installed + APK files, photos from
    // MediaStore, video/audio/documents from the deduped rails,
    // Other = the exact remainder of used space.
    val spaceSlices = spaceExtras?.let { extras ->
        fun sliceOf(kind: FileKind) =
            baseStorage.slices.firstOrNull { it.kind == kind }
        val apk = sliceOf(FileKind.APP)
        val video = sliceOf(FileKind.VIDEO)
        val audio = sliceOf(FileKind.AUDIO)
        val docs = sliceOf(FileKind.DOCUMENT)
        FilesData.buildSpaceSlices(
            usedBytes = baseStorage.usedBytes,
            appsBytes = extras.appsBytes + (apk?.bytes ?: 0L),
            appsCount = extras.appsCount + (apk?.count ?: 0),
            photosBytes = extras.photosBytes,
            photosCount = extras.photosCount,
            videosBytes = video?.bytes ?: 0L,
            videosCount = video?.count ?: 0,
            audioBytes = audio?.bytes ?: 0L,
            audioCount = audio?.count ?: 0,
            documentsBytes = docs?.bytes ?: 0L,
            documentsCount = docs?.count ?: 0,
        )
    }
    val shapedRails = remember(
        baseRails, FilesPrefs.sort, FilesPrefs.showHidden,
        FilesPrefs.groupByFolder, FilesPrefs.foldersFirst,
    ) { shapeRails(baseRails) }
    val displayRails = remember(shapedRails, query) {
        if (query.isBlank()) shapedRails
        else shapedRails.map { rail ->
            rail.copy(rows = rail.rows.filter {
                FilesData.matchesQuery(it, query) })
        }.filter { it.rows.isNotEmpty() }
    }
    // A real running job wins; the parameter stays for callers that
    // already resolved one. No job = no card, never a placeholder.
    val activeDownload = download ?: FilesData.activeDownload()

    // Audio tap plays THAT track here (queue = the audio rows
    // around it), with the now-playing banner above the bar.
    // Routing to Music home without playing anything was the gap.
    fun openRow(row: FileRow, around: List<FileRow>) {
        val uri = row.uri
        if (row.kind == FileKind.AUDIO && uri != null) {
            fun songOf(r: FileRow): Song? {
                val u = r.uri ?: return null
                val id = r.id.removePrefix("a:").toLongOrNull()
                    ?: r.id.hashCode().toLong()
                return Song(id, r.displayName, "", r.folderName,
                    r.durationMs, u, "song")
            }
            val queue = around.filter { it.kind == FileKind.AUDIO }
                .mapNotNull { songOf(it) }
            val song = songOf(row)
            if (song != null) {
                MusicPlayer.play(ctx, song,
                    queue.ifEmpty { listOf(song) })
                MusicService.start(ctx)
                return
            }
        }
        onOpenFile(row)
    }

    Box(modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize()) {
            SebModeHeader(
                // Detail state keeps the full folder path; the
                // header shows its leaf so it never ellipsises
                // the folder name away.
                title = detailTitle?.substringAfterLast('/')
                    ?.ifBlank { detailTitle } ?: when (mode) {
                    SebFilesMode.FILES ->
                        if (arabic) "الملفات" else "Files"
                    SebFilesMode.FOLDERS ->
                        if (arabic) "الفولدرات" else "Folders"
                    SebFilesMode.STORAGE ->
                        if (arabic) "المساحة" else "Space"
                },
                onHome = onHome,
                onMenu = { menuOpen = true },
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = {
                    Text(
                        if (arabic) "دوّر في ملفاتك…"
                        else "Search your files…",
                        color = TextMuted, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                },
                leadingIcon = {
                    Icon(Icons.Outlined.Search, null, tint = TextMuted)
                },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Outlined.Close,
                                if (arabic) "مسح البحث"
                                else "Clear search",
                                tint = TextMuted)
                        }
                    }
                } else null,
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = SebType.margin, vertical = 4.dp),
                shape = RoundedCornerShape(999.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Amber,
                    unfocusedBorderColor = Color.Transparent,
                    focusedTextColor = TextMain,
                    unfocusedTextColor = TextMain,
                    focusedContainerColor = SebSpec.SurfaceHi,
                    unfocusedContainerColor = SebSpec.SurfaceHi),
            )
            Box(Modifier.weight(1f)) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides
                        if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr
                ) {
                    val allRows = remember(displayRails) {
                        displayRails.flatMap { it.rows }
                            .distinctBy { it.id } }
                    Box(Modifier.fillMaxSize()
                        .screenEnter(mode to detailTitle)) {
                    when {
                        detailTitle != null -> {
                            val shownDetail = remember(detailRows, query) {
                                detailRows.filter {
                                    FilesData.matchesQuery(it, query) } }
                            LazyColumn(Modifier.fillMaxSize()) {
                                items(shownDetail, key = { it.id }) { row ->
                                    FileListRow(row, arabic) {
                                        openRow(row, shownDetail) }
                                }
                                if (shownDetail.isEmpty()) item {
                                    FilesEmpty(arabic, query) }
                            }
                        }
                        mode == SebFilesMode.FOLDERS -> {
                            // Group by full path: same-named
                            // folders in different places stay
                            // separate folders.
                            val folders = remember(allRows) {
                                allRows.groupBy {
                                    it.folderPath.ifBlank {
                                        if (arabic) "بدون فولدر"
                                        else "No folder" } }
                                    .entries.sortedBy {
                                        it.key.lowercase(Locale.US) } }
                            LazyColumn(Modifier.fillMaxSize()) {
                                items(folders, key = { it.key }) { e ->
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .sebEnter(folders.indexOf(e))
                                            .sebModePress {
                                                detailTitle = e.key
                                                detailRows = e.value
                                            }
                                            .padding(
                                                horizontal = SebType.margin,
                                                vertical = 14.dp),
                                        verticalAlignment =
                                            Alignment.CenterVertically) {
                                        Icon(Icons.Outlined.FolderOpen,
                                            null, tint = Amber,
                                            modifier = Modifier.size(30.dp))
                                        Spacer(Modifier.width(14.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                e.value.firstOrNull()
                                                    ?.folderName
                                                    ?.ifBlank { e.key }
                                                    ?: e.key,
                                                color = TextMain,
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis)
                                            Text(
                                                listOf(
                                                    if (arabic)
                                                        "${e.value.size} ملف"
                                                    else
                                                        "${e.value.size} files",
                                                    e.key,
                                                ).joinToString(" · "),
                                                color = TextMuted,
                                                fontSize = 12.5.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis)
                                        }
                                        Icon(
                                            if (arabic)
                                                Icons.Outlined.ChevronLeft
                                            else
                                                Icons.Outlined.ChevronRight,
                                            null, tint = TextMuted)
                                    }
                                }
                                if (folders.isEmpty()) item {
                                    FilesEmpty(arabic, query) }
                            }
                        }
                        mode == SebFilesMode.STORAGE -> {
                            val largest = remember(allRows) {
                                allRows.sortedByDescending {
                                    it.sizeBytes }.take(40) }
                            val dupes = remember(allRows) {
                                allRows.groupBy {
                                    it.name.lowercase(Locale.US) to
                                        it.sizeBytes }
                                    .values.filter { it.size > 1 }
                                    .flatten() }
                            LazyColumn(Modifier.fillMaxSize()) {
                                // Real StatFs-backed numbers from
                                // baseStorage; banner only shows
                                // under 2 GiB / 5% free.
                                item("storage-low") {
                                    SebStorageLowBanner(
                                        freeBytes = baseStorage.freeBytes,
                                        totalBytes =
                                            baseStorage.totalBytes,
                                        motion = motion,
                                        modifier = Modifier.padding(
                                            horizontal = SebType.margin,
                                            vertical = 10.dp))
                                }
                                item("space-donut") {
                                    SpaceDonutCard(
                                        storage = baseStorage,
                                        slices = spaceSlices,
                                        arabic = arabic)
                                }
                                item("largest-head") {
                                    Text(
                                        if (arabic) "أكبر الملفات"
                                        else "Largest files",
                                        color = TextMain, fontSize = 18.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(
                                            horizontal = SebType.margin,
                                            vertical = 12.dp))
                                }
                                items(largest, key = { "big:" + it.id }) {
                                    row -> FileListRow(row, arabic) {
                                        openRow(row, largest) } }
                                if (dupes.isNotEmpty()) {
                                    item("dup-head") {
                                        Text(
                                            if (arabic) "نسخ مكررة محتملة"
                                            else "Possible duplicates",
                                            color = TextMain,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(
                                                horizontal = SebType.margin,
                                                vertical = 12.dp))
                                    }
                                    items(dupes,
                                        key = { "dup:" + it.id }) { row ->
                                        FileListRow(row, arabic) {
                                            openRow(row, dupes) } }
                                }
                            }
                        }
                        else -> LazyColumn(
                        Modifier.fillMaxSize(),
                    ) {
                        item("storage") {
                            Box(Modifier.sebEnter(0)) {
                            StorageHero(baseStorage, arabic,
                                complete = extraLoaded || scannedRails != null)
                            }
                        }
                        if (activeDownload != null) {
                            item("download") {
                                DownloadStrip(activeDownload, arabic, onOpenDownloads)
                            }
                        }
                        if (displayRails.isEmpty()) {
                            item("empty") {
                                if (!extraLoaded)
                                    Text(
                                        if (arabic) "بندور على ملفاتك…"
                                        else "Finding your files…",
                                        color = TextMuted,
                                        modifier = Modifier.padding(
                                            horizontal = SebType.margin,
                                            vertical = 36.dp))
                                else FilesEmpty(arabic, query)
                            }
                        }
                        displayRails.forEachIndexed { railIndex, rail ->
                            item("rail-head:${rail.key}") {
                                RailHeader(rail, arabic) {
                                    detailTitle = rail.folder.ifBlank {
                                        kindLabel(rail.kind
                                            ?: FileKind.DOCUMENT, arabic) }
                                    detailRows = rail.rows
                                }
                                // (rail.folder is the full path
                                // when grouped by folder)
                            }
                            if (Settings.gridView) {
                                item("rail:${rail.key}") {
                                    LazyRow(
                                        contentPadding = PaddingValues(
                                            start = SebType.margin,
                                            end = SebType.margin),
                                        horizontalArrangement =
                                            Arrangement.spacedBy(SebType.gutter),
                                    ) {
                                        items(rail.rows.take(30),
                                            key = { it.id }) { row ->
                                            Box(Modifier.sebEnter(railIndex + 1)) {
                                            FileCard(row, arabic) {
                                                openRow(row, rail.rows) }
                                            }
                                        }
                                    }
                                    RailDivider()
                                }
                            } else {
                                items(rail.rows.take(50),
                                    key = { "${rail.key}:${it.id}" }) { row ->
                                    FileListRow(row, arabic) {
                                        openRow(row, rail.rows) }
                                }
                                item("rail-end:${rail.key}") { RailDivider() }
                            }
                        }
                    }
                    }
                    }
                }
                // Content fades under the header and above the bar.
                Box(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth().height(18.dp)
                        .background(Brush.verticalGradient(
                            listOf(Bg, Bg.copy(alpha = 0f))))
                )
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(26.dp)
                        .background(Brush.verticalGradient(
                            listOf(Bg.copy(alpha = 0f), Bg)))
                )
            }
            MusicBanner(onOpen = { onOpenExisting("music") })
            SebModeBar(
                items = SebFilesMode.values().map {
                    SebBarItem(
                        if (arabic) it.labelAr else it.labelEn,
                        when (it) {
                            SebFilesMode.FILES -> Icons.Outlined.Folder
                            SebFilesMode.FOLDERS -> Icons.Outlined.FolderOpen
                            SebFilesMode.STORAGE -> Icons.Outlined.Storage
                        },
                    )
                },
                selectedIndex = mode.ordinal,
                onSelect = { i ->
                    mode = SebFilesMode.values()[i]
                    detailTitle = null
                },
            )
        }

        // Reference side sheet; the old app drawer never opens here.
        SebModeSheet(
            open = menuOpen,
            modeLabel = if (arabic) "الملفات" else "Files",
            onDismiss = { menuOpen = false },
            onAdvanced = {
                menuOpen = false
                onOpenExisting("settings:Downloads")
            },
        ) {
            SebModeSheetRow(
                Icons.Outlined.Tune,
                if (arabic) "الترتيب" else "Sort by",
                sortLabel(FilesPrefs.sort, arabic),
            ) {
                FilesPrefs.sort = when (FilesPrefs.sort) {
                    "Recent" -> "Name"; "Name" -> "Duration"
                    "Duration" -> "Size"; else -> "Recent"
                }
                FilesPrefs.save()
            }
            SebModeSheetRow(
                Icons.Outlined.GridView,
                if (arabic) "العرض" else "View",
                if (Settings.gridView) {
                    if (arabic) "شبكة" else "Grid"
                } else {
                    if (arabic) "قائمة" else "List"
                },
            ) {
                Settings.gridView = !Settings.gridView
                Settings.save()
            }
            SebModeSheetToggle(
                Icons.Outlined.Visibility,
                if (arabic) "إظهار المخفي" else "Show hidden",
                FilesPrefs.showHidden,
            ) {
                FilesPrefs.showHidden = it; FilesPrefs.save()
            }
            SebModeSheetRow(
                Icons.Outlined.Folder,
                if (arabic) "التجميع" else "Group by",
                if (FilesPrefs.groupByFolder) {
                    if (arabic) "فولدر" else "Folder"
                } else {
                    if (arabic) "النوع" else "Kind"
                },
            ) {
                FilesPrefs.groupByFolder = !FilesPrefs.groupByFolder
                FilesPrefs.save()
            }
            // No "Folders first" toggle: folder grouping replaces
            // the kind rails outright (listing both duplicated
            // every file), so there is no order left to choose.
            SebModeSheetToggle(
                Icons.Outlined.Image,
                if (arabic) "الصور المصغرة" else "Thumbnails",
                FilesPrefs.thumbnails,
            ) {
                FilesPrefs.thumbnails = it; FilesPrefs.save()
            }
            SebModeSheetRow(
                Icons.Outlined.Folder,
                if (arabic) "فولدر التنزيل" else "Download folder",
                "",
            ) {
                menuOpen = false
                onOpenExisting("settings:Downloads")
            }
            SebModeSheetRow(
                Icons.Outlined.Refresh,
                if (arabic) "افحص دلوقتي" else "Scan now",
                if (scanning) {
                    if (arabic) "بيفحص…" else "Scanning…"
                } else "",
            ) {
                if (!scanning) {
                    scanning = true
                    scope.launch {
                        val fresh = withContext(Dispatchers.IO) {
                            val videos = runCatching { scanVideos(ctx) }
                                .getOrDefault(emptyList())
                            val docs = runCatching { scanDocuments(ctx) }
                                .getOrDefault(emptyList())
                            val ex = runCatching { FilesData.scanExtra(ctx) }
                                .getOrDefault(emptyList())
                            Triple(
                                FilesData.withExtra(
                                    FilesData.rails(videos, docs), ex),
                                FilesData.storageWithExtra(
                                    FilesData.storage(ctx, videos, docs), ex),
                                ex to runCatching {
                                    FilesData.scanSpaceExtras(ctx)
                                }.getOrDefault(SpaceExtras()),
                            )
                        }
                        scannedRails = fresh.first
                        scannedStorage = fresh.second
                        extra = fresh.third.first
                        spaceExtras = fresh.third.second
                        clearedThumbs = false
                        menuOpen = false
                        Settings.lastScanAt = System.currentTimeMillis()
                        Settings.save()
                        scanning = false
                    }
                }
            }
            SebModeSheetRow(
                Icons.Outlined.Storage,
                if (arabic) "المساحة" else "Storage",
                if (arabic) {
                    "${FilesData.gb(baseStorage.totalBytes)} جيجا · " +
                        "${FilesData.gb(baseStorage.freeBytes)} فاضي"
                } else {
                    "${FilesData.gb(baseStorage.totalBytes)} GB · " +
                        "${FilesData.gb(baseStorage.freeBytes)} free"
                },
            ) {
                menuOpen = false
                mode = SebFilesMode.STORAGE; detailTitle = null
            }
            SebModeSheetRow(
                Icons.Outlined.Delete,
                if (arabic) "مسح الصور المصغرة" else "Clear thumbnails",
                if (clearedThumbs) {
                    if (arabic) "اتمسحت" else "Cleared"
                } else "",
            ) {
                scope.launch {
                    // Undoable removal: hold the frame files aside
                    // before clearing; Undo moves the exact files
                    // back, expiry deletes the held copies. (The
                    // in-memory caches clearThumbnails evicts just
                    // regenerate.)
                    val held = withContext(Dispatchers.IO) {
                        val frames = java.io.File(ctx.filesDir,
                            "frames")
                        val hold = java.io.File(ctx.filesDir,
                            "frames_undo")
                        if (hold.exists()) hold.deleteRecursively()
                        val moved = frames.exists() &&
                            frames.renameTo(hold)
                        FilesData.clearThumbnails(ctx)
                        if (moved) hold else null
                    }
                    clearedThumbs = true
                    menuOpen = false
                    if (held != null) undo.show(
                        if (arabic) "الصور المصغرة اتمسحت"
                        else "Thumbnails cleared",
                        onExpire = {
                            scope.launch(Dispatchers.IO) {
                                held?.deleteRecursively() }
                        }) {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                val frames = java.io.File(
                                    ctx.filesDir, "frames")
                                if (held != null && held.exists()) {
                                    frames.mkdirs()
                                    held.listFiles()?.forEach { f ->
                                        f.renameTo(java.io.File(
                                            frames, f.name)) }
                                    held.deleteRecursively()
                                }
                            }
                            clearedThumbs = false
                        }
                    }
                }
            }
        }
        SebUndoBar(undo, motion,
            Modifier.align(Alignment.BottomCenter)
                .padding(horizontal = SebType.margin,
                    vertical = 84.dp))
    }
}

private fun sortLabel(sort: String, arabic: Boolean): String = when (sort) {
    "Name" -> if (arabic) "الاسم" else "Name"
    "Duration" -> if (arabic) "المدة" else "Duration"
    "Size" -> if (arabic) "الحجم" else "Size"
    else -> if (arabic) "الأحدث" else "Recent"
}

/** One row per real file: same kind, name and size = same file
 *  arriving from two scans. */
private fun dedupeRails(rails: List<FileRail>): List<FileRail> =
    rails.map { rail ->
        rail.copy(rows = rail.rows.distinctBy {
            if (it.sizeBytes > 0)
                "${it.kind}:${it.name.lowercase(Locale.US)}:${it.sizeBytes}"
            else it.id
        })
    }.filter { it.rows.isNotEmpty() }

/** Apply the menu preferences to the rails: hidden filter, sort,
 *  and — when grouping by folder — real folder rails, placed
 *  before or after the kind rails per "Folders first". */
private fun shapeRails(rails: List<FileRail>): List<FileRail> {
    fun sorted(rows: List<FileRow>): List<FileRow> {
        val visible = if (FilesPrefs.showHidden) rows
            else rows.filter { !it.isHidden }
        return when (FilesPrefs.sort) {
            "Name" -> visible.sortedBy { it.displayName.lowercase(Locale.US) }
            "Duration" -> visible.sortedByDescending { it.durationMs }
            "Size" -> visible.sortedByDescending { it.sizeBytes }
            else -> visible.sortedByDescending { it.dateAddedMs }
        }
    }
    val kindRails = rails.map { it.copy(rows = sorted(it.rows)) }
        .filter { it.rows.isNotEmpty() }
    if (!FilesPrefs.groupByFolder) return kindRails
    // Folder grouping REPLACES the kind rails. Appending both (the
    // old shape) listed every file twice on one page.
    val all = rails.flatMap { it.rows }
    // Full path, not the leaf name: two "Download" folders in
    // different places are two rails, not one merged rail.
    val folderRails = all.groupBy { it.folderPath }
        .entries.sortedBy { it.key.lowercase(Locale.US) }
        .mapNotNull { (folder, rows) ->
            val shaped = sorted(rows)
            shaped.takeIf { it.isNotEmpty() }?.let {
                FileRail(kind = null, folder = folder,
                    accent = SebSectionAccent.archive, rows = it)
            }
        }
    return folderRails
}

@Composable
private fun RailDivider() {
    Spacer(Modifier.height(18.dp))
    Box(
        Modifier.fillMaxWidth().padding(horizontal = SebType.margin)
            .height(SebType.hairline).background(SebSpec.Hairline)
    )
    Spacer(Modifier.height(14.dp))
}

@Composable
private fun FilesEmpty(arabic: Boolean, query: String = "") {
    Column(
        Modifier.fillMaxWidth().padding(
            horizontal = SebType.margin, vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Outlined.FolderOpen, null, tint = TextMuted,
            modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(12.dp))
        Text(
            if (query.isNotBlank()) {
                if (arabic) "مفيش ملفات مطابقة"
                else "No matching files"
            } else if (arabic) "لسه مفيش ملفات" else "No files yet",
            color = TextMain, fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            if (query.isNotBlank()) {
                if (arabic) "جرّب اسم أو فولدر تاني"
                else "Try another name or folder"
            } else if (arabic) "افحص من القائمة عشان تلاقي ملفاتك"
            else "Scan from the menu to find your files",
            color = TextMuted, fontSize = 13.5.sp,
            textAlign = TextAlign.Center,
        )
    }
}

/** Storage card: real used (big) / of total, free at the other
 *  end, segmented bar, and the four category counts. */
@Composable
private fun StorageHero(
    storage: StorageSummary,
    arabic: Boolean,
    complete: Boolean,
) {
    Column(
        Modifier.fillMaxWidth()
            .padding(horizontal = SebType.margin, vertical = 8.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Card)
            .border(1.dp, SebSpec.Hairline, RoundedCornerShape(22.dp))
            .padding(horizontal = 18.dp, vertical = 16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        FilesData.gb(storage.usedBytes),
                        color = TextMain, fontSize = 34.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 150.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (arabic) "جيجا" else "GB",
                        color = TextMuted, fontSize = 15.sp, maxLines = 1,
                        modifier = Modifier.padding(bottom = 5.dp),
                    )
                }
                Text(
                    if (arabic) "من ${FilesData.gb(storage.totalBytes)} جيجا"
                    else "of ${FilesData.gb(storage.totalBytes)} GB",
                    color = TextMuted, fontSize = 13.sp, maxLines = 1,
                )
            }
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    FilesData.gb(storage.freeBytes),
                    color = TextMain.copy(alpha = 0.85f), fontSize = 21.sp,
                    fontWeight = FontWeight.Medium, maxLines = 1,
                )
                Text(
                    if (arabic) "فاضي" else "Free",
                    color = TextMuted, fontSize = 13.sp, maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        // Segmented bar: each kind's real share of the whole disk,
        // then the rest of used space in grey, then free track.
        val total = storage.totalBytes.coerceAtLeast(1L).toFloat()
        val slicesBytes = storage.slices.sumOf { it.bytes }
        val otherBytes = (storage.usedBytes - slicesBytes).coerceAtLeast(0L)
        Row(
            Modifier.fillMaxWidth().height(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(SebSpec.SurfaceHi),
        ) {
            storage.slices.forEach { slice ->
                val fraction = slice.bytes / total
                if (fraction > 0.001f) {
                    Box(
                        Modifier.weight(fraction).height(10.dp)
                            .background(slice.color)
                    )
                }
            }
            val otherFraction = otherBytes / total
            if (otherFraction > 0.001f) {
                Box(
                    Modifier.weight(otherFraction).height(10.dp)
                        .background(Color(0xFF3A3A42))
                )
            }
            val freeFraction = (storage.freeBytes / total)
                .coerceAtLeast(0.001f)
            Spacer(Modifier.weight(freeFraction))
        }
        Spacer(Modifier.height(14.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Before the audio/apps scan lands, a 0 would be a
            // guess; those entries join once their count is real.
            // Each entry owns an equal cell and ellipsises inside
            // it — SpaceBetween let "1234 Documents" run off the
            // card / into its neighbour on a 360dp screen.
            storage.slices
                .filter { complete || it.count > 0 }
                .forEach { slice ->
                Row(Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${slice.count}",
                        color = slice.color, fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        kindLabel(slice.kind, arabic),
                        color = TextMuted, fontSize = 13.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Space donut: the whole used space split by category — Apps,
 * Photos, Videos, Audio, Documents, Other — each slice in its
 * own colour, legend rows with the real count, size and percent
 * of used space. Centre carries used / total / free. This is
 * the Space tab's own chart; Files home keeps the compact
 * segmented bar, so the two pages no longer repeat one card.
 * [slices] null = still measuring: say so, never draw a guess.
 */
@Composable
private fun SpaceDonutCard(
    storage: StorageSummary,
    slices: List<SpaceSlice>?,
    arabic: Boolean,
) {
    Column(
        Modifier.fillMaxWidth()
            .padding(horizontal = SebType.margin, vertical = 8.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Card)
            .border(1.dp, SebSpec.Hairline, RoundedCornerShape(22.dp))
            .padding(horizontal = 18.dp, vertical = 18.dp),
    ) {
        // Sweep in once, like the rest of the mode's entrances.
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { shown = true }
        val sweep by androidx.compose.animation.core
            .animateFloatAsState(
                targetValue = if (shown) 1f else 0f,
                animationSpec = androidx.compose.animation.core.tween(
                    Motion.ms(700),
                    easing = androidx.compose.animation.core
                        .FastOutSlowInEasing),
                label = "spaceDonut")
        if (slices == null) {
            Text(
                if (arabic) "بنقيس المساحة…" else "Measuring space…",
                color = TextMuted, fontSize = 15.sp, maxLines = 1,
                modifier = Modifier.fillMaxWidth()
                    .padding(vertical = 48.dp),
                textAlign = TextAlign.Center,
            )
            return@Column
        }
        val measuredBytes = slices.sumOf { it.bytes }
        Box(
            Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(208.dp)) {
                val stroke = 30.dp.toPx()
                val inset = stroke / 2f
                val arcSize = Size(size.width - stroke, size.height - stroke)
                val topLeft = Offset(inset, inset)
                // Track: the full ring under the slices.
                drawArc(
                    color = SebSpec.SurfaceHi,
                    startAngle = -90f, sweepAngle = 360f,
                    useCenter = false, topLeft = topLeft, size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Butt))
                var start = -90f
                val gap = 2.2f
                slices.forEach { slice ->
                    val share = FilesData.spaceShare(
                        slice.bytes, storage.usedBytes, measuredBytes)
                    val full = share * 360f
                    // A hairline gap separates neighbours; a slice
                    // thinner than the gap still draws its sliver.
                    val draw = (full - gap).coerceAtLeast(
                        if (full > 0f) 1.2f else 0f) * sweep
                    if (draw > 0f) {
                        drawArc(
                            color = slice.color,
                            startAngle = start + gap / 2f,
                            sweepAngle = draw,
                            useCenter = false, topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(
                                width = stroke, cap = StrokeCap.Butt))
                    }
                    start += full
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        FilesData.gb(storage.usedBytes),
                        color = TextMain, fontSize = 34.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        if (arabic) "جيجا" else "GB",
                        color = TextMuted, fontSize = 15.sp, maxLines = 1,
                        modifier = Modifier.padding(bottom = 5.dp),
                    )
                }
                Text(
                    if (arabic)
                        "من ${FilesData.gb(storage.totalBytes)} جيجا"
                    else "of ${FilesData.gb(storage.totalBytes)} GB",
                    color = TextMuted, fontSize = 13.sp, maxLines = 1,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (arabic)
                        "${FilesData.gb(storage.freeBytes)} جيجا فاضي"
                    else "${FilesData.gb(storage.freeBytes)} GB free",
                    color = Amber, fontSize = 13.sp,
                    fontWeight = FontWeight.Medium, maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        // Legend: dot, label, real count, size, percent of used.
        slices.forEachIndexed { index, slice ->
            if (index > 0) {
                Box(
                    Modifier.fillMaxWidth().height(SebType.hairline)
                        .background(SebSpec.Hairline))
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(11.dp).clip(CircleShape)
                        .background(slice.color))
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        spaceLabel(slice.category, arabic),
                        color = TextMain, fontSize = 15.sp,
                        fontWeight = FontWeight.Medium, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (slice.category != SpaceCategory.OTHER) {
                        Text(
                            if (arabic) "${slice.count} عنصر"
                            else "${slice.count} items",
                            color = TextMuted, fontSize = 12.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    FilesData.size(slice.bytes, arabic),
                    color = TextMain, fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium, maxLines = 1,
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    String.format(
                        Locale.US, "%.1f%%",
                        FilesData.spaceShare(
                            slice.bytes, storage.usedBytes,
                            measuredBytes) * 100f),
                    color = slice.color, fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(min = 52.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (arabic)
                "النسبة من المساحة المستخدمة. التطبيقات = المثبتة " +
                    "+ ملفات APK؛ النظام وبيانات التطبيقات ضمن «أخرى»."
            else
                "Percent of used space. Apps = installed apps + " +
                    "APK files; system and app data are in Other.",
            color = TextMuted, fontSize = 11.5.sp,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Active download card — only composed while a real job runs. */
@Composable
private fun DownloadStrip(
    download: FileDownload,
    arabic: Boolean,
    onOpenDownloads: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth()
            .padding(horizontal = SebType.margin, vertical = 6.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Card)
            .border(1.dp, SebSpec.Hairline, RoundedCornerShape(22.dp))
            .sebModePress(onOpenDownloads)
            .padding(horizontal = 18.dp, vertical = 16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(46.dp).clip(RoundedCornerShape(13.dp))
                    .border(1.dp, SebSpec.Hairline, RoundedCornerShape(13.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    download.badge, color = TextMuted, fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    download.name, color = TextMain, fontSize = 16.sp,
                    fontWeight = FontWeight.Medium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = downloadMeta(download, arabic)
                if (meta.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        meta, color = TextMuted, fontSize = 13.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    if (arabic) "بيتنزّل" else "Downloading",
                    color = TextMuted, fontSize = 12.5.sp, maxLines = 1,
                )
                Text(
                    if (download.progress >= 0f)
                        "${(download.progress * 100).toInt()}%" else "…",
                    color = Amber, fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Box(
            Modifier.fillMaxWidth().height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(SebSpec.SurfaceHi),
        ) {
            if (download.progress >= 0f) {
                Box(
                    Modifier.fillMaxWidth(
                        download.progress.coerceIn(0.01f, 1f))
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Amber)
                )
            } else {
                val pulse by rememberInfiniteTransition(label = "dlPulse")
                    .animateFloat(
                        initialValue = 0.25f, targetValue = 0.9f,
                        animationSpec = infiniteRepeatable(
                            tween(900), RepeatMode.Reverse),
                        label = "dlPulseAlpha",
                    )
                Box(
                    Modifier.fillMaxWidth(0.18f).height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Amber.copy(alpha = pulse))
                )
            }
        }
    }
}

/** "سرعة 1.2 ميجا، باقي 12 د" / "1.2 MiB/s · 12 min left", from
 *  the job's real speed/eta; falls back to done/total bytes. */
private fun downloadMeta(download: FileDownload, arabic: Boolean): String {
    val etaSec = Regex("(\\d+)").find(download.eta)
        ?.groupValues?.get(1)?.toLongOrNull()
    val parts = mutableListOf<String>()
    if (download.speed.isNotBlank()) {
        parts.add(
            if (arabic) "سرعة ${download.speed}" else download.speed)
    }
    if (etaSec != null && etaSec > 0) {
        val mins = (etaSec + 59) / 60
        parts.add(
            if (arabic) {
                if (etaSec >= 60) "باقي $mins د" else "باقي $etaSec ث"
            } else {
                if (etaSec >= 60) "$mins min left" else "$etaSec s left"
            })
    }
    if (parts.isEmpty() && download.totalBytes > 0) {
        parts.add(
            "${FilesData.size(download.doneBytes, arabic)} / " +
                FilesData.size(download.totalBytes, arabic))
    }
    return parts.joinToString(if (arabic) "، " else " · ")
}

@Composable
private fun RailHeader(rail: FileRail, arabic: Boolean, onMore: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .padding(start = SebType.margin, end = SebType.margin,
                top = 16.dp, bottom = 12.dp)
            .sebModePress(onMore),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            rail.kind?.let { kindLabel(it, arabic) }
                ?: rail.folder.substringAfterLast('/').ifBlank {
                    if (arabic) "الداخلي" else "Internal"
                },
            color = TextMain, fontSize = 21.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier.clip(RoundedCornerShape(9.dp))
                .background(rail.accent.copy(alpha = 0.18f))
                .border(1.dp, rail.accent.copy(alpha = 0.35f),
                    RoundedCornerShape(9.dp))
                .padding(horizontal = 9.dp, vertical = 3.dp),
        ) {
            Text(
                "${rail.count}", color = rail.accent, fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1,
            )
        }
        Spacer(Modifier.weight(1f))
        Icon(
            if (arabic) Icons.Outlined.ChevronLeft else Icons.Outlined.ChevronRight, null,
            tint = TextMuted, modifier = Modifier.size(22.dp),
        )
    }
}

private fun metaLine(row: FileRow, arabic: Boolean): String {
    val size = FilesData.size(row.sizeBytes, arabic)
    val whenLabel = fileWhenLabel(row.dateAddedMs, arabic)
    return if (whenLabel.isBlank()) size
        else size + (if (arabic) "، " else " · ") + whenLabel
}

/** Calendar-day label (the old 24h-diff called a file from this
 *  morning "Yesterday" and dropped the day after a month). */
private fun fileWhenLabel(dateAddedMs: Long, arabic: Boolean): String {
    if (dateAddedMs <= 0L) return ""
    val cal = java.util.Calendar.getInstance()
        .apply { timeInMillis = dateAddedMs }
    val today = java.util.Calendar.getInstance()
    fun dayStart(c: java.util.Calendar): Long =
        (c.clone() as java.util.Calendar).apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
    val diffDays = ((dayStart(today) - dayStart(cal)) /
        (24L * 60 * 60 * 1000)).toInt()
    return when {
        diffDays <= 0 -> if (arabic) "النهاردة" else "Today"
        diffDays == 1 -> if (arabic) "إمبارح" else "Yesterday"
        diffDays < 30 -> if (arabic) "من $diffDays أيام"
            else "$diffDays days ago"
        else -> java.text.SimpleDateFormat("d MMM yyyy",
            if (arabic) Locale("ar") else Locale.US)
            .format(java.util.Date(dateAddedMs))
    }
}

/** One rail card. Video: real thumbnail + play circle + duration
 *  badge. Documents: coloured type header over a paper body.
 *  Audio/apps: tinted header with the type badge. */
@Composable
private fun FileCard(row: FileRow, arabic: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.width(154.dp)
            .clip(RoundedCornerShape(SebType.cardRadius))
            .background(Card)
            .border(1.dp, SebSpec.Hairline,
                RoundedCornerShape(SebType.cardRadius))
            .sebModePress(onClick),
    ) {
        when (row.kind) {
            FileKind.VIDEO -> VideoThumb(row)
            FileKind.DOCUMENT -> DocHeader(row)
            FileKind.AUDIO -> AudioHeader(row)
            FileKind.APP -> AppHeader(row)
        }
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                row.displayName, color = TextMain, fontSize = 15.sp,
                fontWeight = FontWeight.Medium, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                metaLine(row, arabic), color = TextMuted, fontSize = 12.5.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun VideoThumb(row: FileRow) {
    Box(Modifier.fillMaxWidth().height(92.dp)) {
        val uri = row.uri
        if (FilesPrefs.thumbnails && uri != null) {
            Thumb(
                VideoItem(
                    id = row.videoId, uri = uri, name = row.name,
                    folder = row.folder, path = "",
                    durationMs = row.durationMs,
                    sizeBytes = row.sizeBytes,
                    dateAdded = row.dateAddedMs / 1000,
                ),
                Modifier.fillMaxSize(),
            )
        } else {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF2A2118), Color(0xFF171310))))
            ) {
                Icon(
                    Icons.Outlined.Movie, null,
                    tint = SebSectionAccent.video.copy(alpha = 0.7f),
                    modifier = Modifier.align(Alignment.Center).size(30.dp),
                )
            }
        }
        Box(
            Modifier.align(Alignment.Center).size(44.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.55f))
                .border(1.5.dp, Color.White.copy(alpha = 0.9f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.PlayArrow, null, tint = Color.White,
                modifier = Modifier.size(24.dp),
            )
        }
        val duration = FilesData.duration(row.durationMs)
        if (duration.isNotBlank()) {
            Box(
                Modifier.align(Alignment.BottomEnd)
                    .padding(end = 8.dp, bottom = 8.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(Color.Black.copy(alpha = 0.75f))
                    .padding(horizontal = 7.dp, vertical = 3.dp),
            ) {
                Text(
                    duration, color = Color.White, fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium, maxLines = 1,
                )
            }
        }
    }
}

private fun docColor(badge: String): Color = when (badge) {
    "PDF" -> Color(0xFFC94F4F)
    "PPT", "PPTX" -> Color(0xFFD97B4A)
    "DOC", "DOCX" -> Color(0xFF4A6FD9)
    "TXT", "MD" -> Color(0xFF6B7280)
    else -> SebSectionAccent.documents
}

@Composable
private fun DocHeader(row: FileRow) {
    Column(Modifier.fillMaxWidth().height(92.dp)) {
        Box(
            Modifier.fillMaxWidth().height(34.dp)
                .background(docColor(row.badge))
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Text(
                row.badge, color = Color.White, fontSize = 12.sp,
                fontWeight = FontWeight.Bold, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier.fillMaxWidth().weight(1f)
                .background(Color(0xFFE8E2D6))
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Column {
                Box(
                    Modifier.fillMaxWidth(0.55f).height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color(0xFFB9B0A0))
                        .align(Alignment.End)
                )
                Spacer(Modifier.height(7.dp))
                Box(
                    Modifier.fillMaxWidth(0.85f).height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color(0xFFC6BDA9))
                )
                Spacer(Modifier.height(9.dp))
                Box(
                    Modifier.fillMaxWidth().height(18.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color(0xFFD8D0BE))
                )
            }
        }
    }
}

@Composable
private fun AudioHeader(row: FileRow) {
    Box(
        Modifier.fillMaxWidth().height(92.dp).background(
            Brush.verticalGradient(
                listOf(Color(0xFF2E2440), Color(0xFF1B1626)))),
    ) {
        Row(
            Modifier.align(Alignment.Center),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // Decorative bars, seeded by the name so a card keeps
            // its shape; they carry no data.
            val seed = row.name.hashCode()
            repeat(9) { i ->
                val h = 12 + ((seed shr (i * 3)) and 0x1F)
                Box(
                    Modifier.width(4.dp).height(h.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(
                            SebSectionAccent.audio.copy(alpha = 0.85f))
                )
            }
        }
        Icon(
            Icons.Outlined.MusicNote, null,
            tint = SebSectionAccent.audio,
            modifier = Modifier.align(Alignment.TopStart)
                .padding(10.dp).size(20.dp),
        )
        val duration = FilesData.duration(row.durationMs)
        if (duration.isNotBlank()) {
            Box(
                Modifier.align(Alignment.BottomEnd)
                    .padding(end = 8.dp, bottom = 8.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(Color.Black.copy(alpha = 0.75f))
                    .padding(horizontal = 7.dp, vertical = 3.dp),
            ) {
                Text(
                    duration, color = Color.White, fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium, maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun AppHeader(row: FileRow) {
    Box(
        Modifier.fillMaxWidth().height(92.dp).background(
            Brush.verticalGradient(
                listOf(Color(0xFF1E2E22), Color(0xFF141C16)))),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Outlined.Extension, null,
                tint = SebSectionAccent.apps,
                modifier = Modifier.size(30.dp),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                row.badge, color = SebSectionAccent.apps, fontSize = 12.sp,
                fontWeight = FontWeight.Bold, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
    }
}

/** List view row (View = List): badge tile, name, size · date,
 *  duration at the end for video/audio. */
@Composable
private fun FileListRow(row: FileRow, arabic: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .padding(horizontal = SebType.margin, vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Card)
            .border(1.dp, SebSpec.Hairline, RoundedCornerShape(16.dp))
            .sebModePress(onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                .background(
                    when (row.kind) {
                        FileKind.VIDEO -> SebSectionAccent.video
                        FileKind.DOCUMENT -> docColor(row.badge)
                        FileKind.AUDIO -> SebSectionAccent.audio
                        FileKind.APP -> SebSectionAccent.apps
                    }.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                when (row.kind) {
                    FileKind.VIDEO -> Icons.Outlined.PlayArrow
                    FileKind.DOCUMENT -> Icons.Outlined.Description
                    FileKind.AUDIO -> Icons.Outlined.MusicNote
                    FileKind.APP -> Icons.Outlined.Extension
                },
                null,
                tint = when (row.kind) {
                    FileKind.VIDEO -> SebSectionAccent.video
                    FileKind.DOCUMENT -> docColor(row.badge)
                    FileKind.AUDIO -> SebSectionAccent.audio
                    FileKind.APP -> SebSectionAccent.apps
                },
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                row.displayName, color = TextMain, fontSize = 15.5.sp,
                fontWeight = FontWeight.Medium, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                metaLine(row, arabic) +
                    if (row.folder.isNotBlank()) " · ${row.folder}" else "",
                color = TextMuted, fontSize = 12.5.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val duration = FilesData.duration(row.durationMs)
        if (duration.isNotBlank()) {
            Spacer(Modifier.width(10.dp))
            Text(
                duration, color = TextMuted, fontSize = 13.sp, maxLines = 1,
            )
        }
    }
}

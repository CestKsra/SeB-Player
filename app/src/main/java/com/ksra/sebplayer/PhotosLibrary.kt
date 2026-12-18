package com.ksra.sebplayer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.GridView
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** The three cells of Photos mode, in the approved order. */
enum class SebPhotosMode(val label: String) {
    PHOTOS("Photos"),
    ALBUMS("Albums"),
    ORGANIZE("Organise"),
}

/**
 * Photos mode, to the approved example — three pages, no overlap:
 * Photos is the date grid only (month + day headings), Albums is
 * album cards only (cover, name, count, size — the photos live
 * inside the album), Organise is its own screen. Home sits left
 * like every other mode; search and menu on the right. The menu
 * carries only what the bottom bar does not: display settings.
 */
@Composable
fun PhotosLibraryScreen(
    photos: List<PhotoItem>,
    albums: List<PhotoAlbum>,
    query: String,
    onQuery: (String) -> Unit,
    onOpenAlbum: (PhotoAlbum) -> Unit,
    onOpenPhoto: (PhotoItem) -> Unit,
    onHome: () -> Unit,
    onModeSelect: (SebPhotosMode) -> Unit,
    selectedMode: SebPhotosMode = SebPhotosMode.PHOTOS,
    selection: Set<Long> = emptySet(),
    selecting: Boolean = false,
    onSelect: (PhotoItem) -> Unit = {},
    onLongPress: (PhotoItem) -> Unit = {},
    onStartSelection: () -> Unit = {},
    onExitSelection: () -> Unit = {},
    onShare: () -> Unit = {},
    onTrash: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var searchOpen by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var advancedOpen by remember { mutableStateOf(false) }
    BackHandler(enabled = menuOpen) { menuOpen = false }
    val albumsMode = selectedMode == SebPhotosMode.ALBUMS
    Box(modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize()) {
            androidx.compose.animation.AnimatedVisibility(
                visible = selecting && !albumsMode,
                enter = androidx.compose.animation.fadeIn(
                    androidx.compose.animation.core.tween(Motion.ms(180))) +
                    androidx.compose.animation.slideInVertically(
                        androidx.compose.animation.core.tween(Motion.ms(220))) { -it / 2 },
                exit = androidx.compose.animation.fadeOut(
                    androidx.compose.animation.core.tween(Motion.ms(140))) +
                    androidx.compose.animation.slideOutVertically(
                        androidx.compose.animation.core.tween(Motion.ms(180))) { -it / 2 },
            ) {
                SelectionBar(
                    count = selection.size,
                    onClose = onExitSelection,
                    onShare = onShare,
                    onTrash = onTrash,
                )
            }
            if (!selecting || albumsMode) {
                // Home left like every other mode, title centre,
                // search + menu right.
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(
                    start = SebType.margin, end = SebType.margin,
                    top = 8.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    SebCircleButton(Icons.Outlined.Home, "Home", onHome)
                    Text(
                        text = selectedMode.label,
                        color = TextMain,
                        style = SebType.ScreenTitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f)
                            .padding(horizontal = 8.dp),
                    )
                    SebCircleButton(Icons.Outlined.Search, "Search", {
                        searchOpen = !searchOpen
                    })
                    Spacer(Modifier.width(10.dp))
                    SebCircleButton(Icons.Outlined.Menu, "Menu", {
                        menuOpen = true
                    })
                }
                if (searchOpen) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = onQuery,
                        singleLine = true,
                        placeholder = {
                            Text(
                                if (albumsMode) "Search albums"
                                else "Search photos",
                                color = TextMuted, style = SebType.Body)
                        },
                        leadingIcon = {
                            Icon(Icons.Outlined.Search, null, tint = TextMuted)
                        },
                        trailingIcon = if (query.isNotEmpty()) {
                            { Icon(Icons.Outlined.Close, "Clear",
                                tint = TextMuted,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .sebModePress { onQuery("") }
                                    .padding(6.dp)) }
                        } else null,
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = SebType.margin, vertical = 6.dp),
                        shape = RoundedCornerShape(999.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = SebSpec.Accent,
                            unfocusedBorderColor = Color.Transparent,
                            focusedTextColor = TextMain,
                            unfocusedTextColor = TextMain,
                            focusedContainerColor = SebSpec.SurfaceHi,
                            unfocusedContainerColor = SebSpec.SurfaceHi,
                        ),
                    )
                }
                // Count + Select, the example's quiet second row.
                Row(Modifier.fillMaxWidth().padding(
                    start = SebType.margin, end = SebType.margin,
                    top = 2.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (albumsMode)
                            "${albums.size} albums · " +
                                "${albums.sumOf { it.count }} items"
                        else "${photos.size} photos",
                        color = TextMuted, style = SebType.Caption,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (!albumsMode && photos.isNotEmpty()) {
                        Text(
                            text = "Select",
                            color = SebSpec.Accent, style = SebType.Label,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .sebModePress(onStartSelection)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            Box(Modifier.weight(1f).screenEnter(selectedMode)) {
                if (albumsMode) {
                    AlbumsGrid(albums) { onOpenAlbum(it) }
                } else if (photos.isEmpty()) {
                    Box(Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center) {
                        Text("No photos here", color = TextMuted,
                            style = SebType.Body)
                    }
                } else {
                    DateGrid(
                        photos = photos,
                        selection = selection,
                        selecting = selecting,
                        onOpen = onOpenPhoto,
                        onToggle = onSelect,
                        onLongPress = onLongPress,
                    )
                }
            }
            SebModeBar(
                items = SebPhotosMode.values().map {
                    SebBarItem(it.label, when (it) {
                        SebPhotosMode.PHOTOS -> Icons.Outlined.PhotoLibrary
                        SebPhotosMode.ALBUMS -> Icons.Outlined.GridView
                        SebPhotosMode.ORGANIZE -> Icons.Outlined.Tune
                    })
                },
                selectedIndex = selectedMode.ordinal,
                onSelect = { i -> onModeSelect(SebPhotosMode.values()[i]) },
            )
        }

        // Display settings only — Photos/Albums/Organise live on
        // the bottom bar, Edit opens from a photo; repeating them
        // here was the duplication.
        SebModeSheet(
            open = menuOpen,
            modeLabel = "Photos",
            onDismiss = { menuOpen = false },
            onAdvanced = { advancedOpen = !advancedOpen },
        ) {
            SebModeSheetRow(Icons.Outlined.GridView, "Grid columns",
                "${Settings.photosColumns}") {
                Settings.photosColumns =
                    if (Settings.photosColumns >= 5) 2
                    else Settings.photosColumns + 1
                Settings.save()
            }
            SebModeSheetToggle(Icons.Outlined.PhotoLibrary,
                "Day headings", Settings.photosDayHeadings) {
                Settings.photosDayHeadings = it; Settings.save()
            }
            if (advancedOpen) {
                SebModeSheetToggle(Icons.Outlined.AutoAwesome,
                    "Animations", Settings.animations) {
                    Settings.animations = it; Settings.save()
                }
                SebModeSheetRow(Icons.Outlined.Palette, "Theme",
                    when (Settings.darkness) {
                        0 -> "Pure black"; 2 -> "Charcoal"; else -> "Dark"
                    }) {
                    Settings.darkness = (Settings.darkness + 1) % 3
                    Settings.save()
                }
                SebModeSheetRow(Icons.Outlined.Language, "Language",
                    if (Settings.isArabic) "العربية" else "English") {
                    Settings.applyAppLanguage(
                        if (Settings.isArabic) "en" else "ar")
                }
            }
        }
    }
}

/** The date grid: month heading, day heading, tight cells.
 *  Used by Photos and inside an album — nowhere else, and it
 *  never re-groups by album/source/size. */
@Composable
private fun DateGrid(
    photos: List<PhotoItem>,
    selection: Set<Long>,
    selecting: Boolean,
    onOpen: (PhotoItem) -> Unit,
    onToggle: (PhotoItem) -> Unit,
    onLongPress: (PhotoItem) -> Unit,
) {
    val months = remember(photos, Settings.appLanguage) {
        PhotosData.months(photos)
    }
    LazyColumn(Modifier.fillMaxSize()) {
        months.forEach { month ->
            item("m:${month.title}") {
                MonthHeader(month.title, month.count)
            }
            month.days.forEach { day ->
                if (Settings.photosDayHeadings) {
                    item("d:${month.title}:${day.title}") {
                        DayHeader(day.title)
                    }
                }
                day.photos.chunked(Settings.photosColumns)
                    .forEachIndexed { r, chunk ->
                        item("r:${month.title}:${day.title}:$r") {
                            Row(Modifier.fillMaxWidth()
                                .padding(bottom = 2.dp)) {
                                chunk.forEach { p ->
                                    PhotoCell(
                                        photo = p,
                                        selected = selection.contains(p.id),
                                        selecting = selecting,
                                        modifier = Modifier.weight(1f),
                                        onOpen = { onOpen(p) },
                                        onToggle = { onToggle(p) },
                                        onLongPress = { onLongPress(p) },
                                    )
                                    if (p != chunk.last())
                                        Spacer(Modifier.width(2.dp))
                                }
                                repeat(Settings.photosColumns - chunk.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
            }
        }
        item("tail") { Spacer(Modifier.height(20.dp)) }
    }
}

/** Albums: cards only — cover, name, count and size. No photo
 *  grid here; tapping a card opens that album's own page. */
@Composable
private fun AlbumsGrid(
    albums: List<PhotoAlbum>,
    onOpenAlbum: (PhotoAlbum) -> Unit,
) {
    if (albums.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No albums here", color = TextMuted, style = SebType.Body)
        }
        return
    }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = SebType.margin),
    ) {
        albums.chunked(2).forEachIndexed { r, pair ->
            item("albums:$r") {
                Row(Modifier.fillMaxWidth().padding(bottom = 16.dp),
                    horizontalArrangement =
                        Arrangement.spacedBy(SebType.gutter)) {
                    pair.forEach { album ->
                        AlbumCard(
                            album = album,
                            modifier = Modifier.weight(1f),
                            onClick = { onOpenAlbum(album) },
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        item("tail") { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun AlbumCard(
    album: PhotoAlbum,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(modifier.sebModePress(onClick)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1.45f)
                .clip(RoundedCornerShape(SebType.cardRadius))
                .background(SebSpec.SurfaceLo)
                .border(1.dp, SebSpec.Hairline,
                    RoundedCornerShape(SebType.cardRadius)),
        ) {
            PhotoThumb(album.cover, Modifier.fillMaxSize(), maxPx = 540)
        }
        Spacer(Modifier.height(8.dp))
        Text(album.name, color = TextMain, style = SebType.BodyStrong,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(2.dp))
        Text(
            "${album.count} items · ${PhotosData.fmtSize(album.bytes)}",
            color = TextMuted, style = SebType.Caption,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * One album (or smart collection) opened: Home left, its name,
 * back on the right, then its photos as a date grid with the
 * same selection/share/trash as Photos. The bottom bar stays
 * with the shell, Albums/Organise still selected underneath.
 */
@Composable
fun PhotosAlbumDetailScreen(
    title: String,
    photos: List<PhotoItem>,
    onBack: () -> Unit,
    onHome: () -> Unit,
    onOpenPhoto: (PhotoItem) -> Unit,
    selection: Set<Long> = emptySet(),
    selecting: Boolean = false,
    onSelect: (PhotoItem) -> Unit = {},
    onLongPress: (PhotoItem) -> Unit = {},
    onStartSelection: () -> Unit = {},
    onExitSelection: () -> Unit = {},
    onShare: () -> Unit = {},
    onTrash: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize()) {
            if (selecting) {
                SelectionBar(
                    count = selection.size,
                    onClose = onExitSelection,
                    onShare = onShare,
                    onTrash = onTrash,
                )
            } else {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(
                    start = SebType.margin, end = SebType.margin,
                    top = 8.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    SebCircleButton(Icons.Outlined.Home, "Home", onHome)
                    Column(
                        Modifier.weight(1f).padding(horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(title, color = TextMain,
                            style = SebType.ScreenTitle, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center)
                        Text("${photos.size} items", color = TextMuted,
                            style = SebType.Caption, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center)
                    }
                    SebCircleButton(
                        Icons.AutoMirrored.Outlined.ArrowBack,
                        "Back", onBack)
                }
                Row(Modifier.fillMaxWidth().padding(
                    start = SebType.margin, end = SebType.margin,
                    bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    if (photos.isNotEmpty()) {
                        Text(
                            text = "Select",
                            color = SebSpec.Accent, style = SebType.Label,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .sebModePress(onStartSelection)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            Box(Modifier.weight(1f)) {
                if (photos.isEmpty()) {
                    Box(Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center) {
                        Text("No photos here", color = TextMuted,
                            style = SebType.Body)
                    }
                } else {
                    DateGrid(
                        photos = photos,
                        selection = selection,
                        selecting = selecting,
                        onOpen = onOpenPhoto,
                        onToggle = onSelect,
                        onLongPress = onLongPress,
                    )
                }
            }
        }
    }
}

/** PhotosData's day labels are English literals; localise the
 *  two relative ones at display (dates already follow language). */
private fun photoHeaderLabel(title: String): String = when (title) {
    "Today" -> Settings.tr("Today", "النهاردة")
    "Yesterday" -> Settings.tr("Yesterday", "إمبارح")
    else -> title
}

/** The month heading: the accent line the wall is split by. */
@Composable
private fun MonthHeader(title: String, count: Int) {
    Row(Modifier.fillMaxWidth().padding(
        start = SebType.margin, end = SebType.margin,
        top = 14.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(photoHeaderLabel(title), color = SebSpec.Accent,
            style = SebType.SectionTitle,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        Text("$count", color = TextMuted, style = SebType.Caption,
            maxLines = 1)
    }
}

/** The day under the month, quiet, right above its photos. */
@Composable
private fun DayHeader(title: String) {
    Text(photoHeaderLabel(title), color = TextMuted,
        style = SebType.Label,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Start,
        modifier = Modifier.fillMaxWidth()
            .padding(start = SebType.margin, end = SebType.margin,
                bottom = 6.dp))
}

/**
 * One cell of the wall. Square, edge to edge, two overlays only: the
 * duration pill at the bottom-left and the selection circle at the
 * top-right (drawn while selecting, or on a selected cell).
 */
@Composable
private fun PhotoCell(
    photo: PhotoItem,
    selected: Boolean,
    selecting: Boolean,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onLongPress: () -> Unit,
) {
    Box(modifier.aspectRatio(1f)
        .background(SebSpec.SurfaceLo)
        // One pointer handler for both gestures: tap opens (or toggles
        // while selecting), long press starts a selection.
        .pointerInput(photo.id, selecting) {
            detectTapGestures(
                onTap = { if (selecting) onToggle() else onOpen() },
                onLongPress = { if (selecting) onToggle() else onLongPress() },
            )
        }) {
        PhotoThumb(photo, Modifier.fillMaxSize(), maxPx = 360)
        val selAlpha by androidx.compose.animation.core
            .animateFloatAsState(
                if (selected) 0.18f else 0f,
                tween(Motion.ms(180)), label = "photoSel")
        if (selAlpha > 0.01f) {
            Box(Modifier.fillMaxSize()
                .background(SebSpec.Accent.copy(alpha = selAlpha)))
        }
        // Duration pill, bottom-left.
        if (photo.durationMs > 0) {
            Text(
                text = fmtPhotoDuration(photo.durationMs),
                color = Color.White,
                style = SebType.Caption,
                maxLines = 1,
                modifier = Modifier.align(Alignment.BottomStart)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.62f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        // Selection circle, top-right (colour animates on toggle).
        if (selecting || selected) {
            val circleBg by androidx.compose.animation
                .animateColorAsState(
                    if (selected) SebSpec.Accent
                    else Color.Black.copy(alpha = 0.28f),
                    tween(Motion.ms(180)), label = "photoSelCircle")
            Box(Modifier.align(Alignment.TopEnd).padding(5.dp)
                .size(22.dp).clip(CircleShape)
                .background(circleBg)
                .border(1.5.dp,
                    if (selected) SebSpec.Accent
                    else Color.White.copy(alpha = 0.85f),
                    CircleShape),
                contentAlignment = Alignment.Center) {
                if (selected) Icon(Icons.Outlined.Check, "Selected",
                    tint = SebSpec.OnAccent,
                    modifier = Modifier.size(14.dp))
            }
        }
    }
}

/** The selection bar: how many, and the two actions. */
@Composable
private fun SelectionBar(
    count: Int,
    onClose: () -> Unit,
    onShare: () -> Unit,
    onTrash: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(
        start = SebType.margin, end = SebType.margin,
        top = 8.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        SebCircleButton(Icons.Outlined.Close, "Clear selection", onClose)
        Text(
            text = "$count selected",
            color = TextMain,
            style = SebType.ScreenTitle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        )
        SebCircleButton(Icons.Outlined.Share, "Share", onShare,
            tint = if (count > 0) Amber else TextMuted)
        Spacer(Modifier.width(8.dp))
        SebCircleButton(Icons.Outlined.Delete, "Move to trash", onTrash,
            tint = if (count > 0) SebSpec.Error else TextMuted)
    }
}

/** Full-screen viewer: tapping a photo LOOKS at it first.
 *  Edit is one deliberate tap from here, never the landing
 *  screen. Swipe or the chevrons move through the same set the
 *  photo was opened from; Home is always one tap away. */
@Composable
fun PhotosViewerScreen(
    photo: PhotoItem,
    index: Int,
    total: Int,
    onHome: () -> Unit,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onShare: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
) {
    Column(Modifier.fillMaxSize().background(Bg)) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(
            start = SebType.margin, end = SebType.margin,
            top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            SebCircleButton(Icons.Outlined.Home, "Home", onHome)
            Column(
                Modifier.weight(1f).padding(horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(photo.name, color = TextMain,
                    style = SebType.ScreenTitle, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center)
                Text(
                    listOf(
                        if (total > 1) "${index + 1} / $total" else "",
                        PhotosData.fmtDate(photo.dateAdded),
                        PhotosData.fmtSize(photo.sizeBytes),
                        if (photo.width > 0 && photo.height > 0)
                            "${photo.width}×${photo.height}" else "",
                        photo.bucket,
                    ).filter { it.isNotBlank() }
                        .joinToString(" · "),
                    color = TextMuted, style = SebType.Caption,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center)
            }
            SebCircleButton(
                Icons.AutoMirrored.Outlined.ArrowBack, "Back", onBack)
        }
        var dragX by remember(photo.id) { mutableStateOf(0f) }
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .padding(horizontal = SebType.margin)
                .clip(RoundedCornerShape(SebType.cardRadius))
                .background(SebSpec.SurfaceLo)
                .pointerInput(photo.id) {
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { _, drag -> dragX += drag },
                        onDragEnd = {
                            if (dragX < -90f) onNext()
                            else if (dragX > 90f) onPrev()
                            dragX = 0f
                        },
                        onDragCancel = { dragX = 0f },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            PhotoThumb(photo, Modifier.fillMaxSize(), maxPx = 1600,
                contentScale = ContentScale.Fit)
        }
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding()
                .padding(horizontal = SebType.margin, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SebCircleButton(Icons.Outlined.ChevronLeft,
                "Previous photo", onPrev)
            Box(
                Modifier.weight(1f).height(52.dp)
                    .clip(RoundedCornerShape(SebType.cardRadius))
                    .background(SebSpec.Accent)
                    .sebModePress(onEdit),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Edit, null,
                        tint = SebSpec.OnAccent,
                        modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Edit", color = SebSpec.OnAccent,
                        style = SebType.BodyStrong, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
            }
            SebCircleButton(Icons.Outlined.Share, "Share photo", onShare)
            SebCircleButton(Icons.Outlined.ChevronRight,
                "Next photo", onNext)
        }
    }
}

/**
 * Swipe organise, to the reference: progress bar, "Organise date"
 * title with n/N, the stacked card (filename, photo, size · date),
 * red X Delete / amber check Keep circles with labels, the outlined
 * Review N button, and Undo.
 *
 * Right keeps, left marks for the trash. Nothing moves while
 * swiping: decisions are only recorded, and Review (early via the
 * button, or at the end of the deck) is the only place anything is
 * sent to the system trash. No permanent delete at any point.
 */
@Composable
fun PhotosSwipeScreen(
    photos: List<PhotoItem>,
    onBack: () -> Unit,
    onFinish: (List<PhotoItem>) -> Unit,
    onHome: () -> Unit = {},
) {
    var index by remember { mutableIntStateOf(0) }
    val marked = remember { mutableStateListOf<PhotoItem>() }
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val total = photos.size
    val current = photos.getOrNull(index)

    var deciding by remember { mutableStateOf(false) }
    val flyPx = with(androidx.compose.ui.platform.LocalDensity.current) {
        androidx.compose.ui.platform.LocalConfiguration.current
            .screenWidthDp.dp.toPx() }
    fun decide(keep: Boolean) {
        val p = photos.getOrNull(index) ?: return
        if (deciding) return
        deciding = true
        scope.launch {
            if (Settings.animations) {
                offset.animateTo(
                    if (keep) flyPx else -flyPx,
                    tween(Motion.ms(220),
                        easing = androidx.compose.animation.core
                            .FastOutLinearInEasing))
            }
            if (!keep) marked.add(p)
            index += 1
            offset.snapTo(0f)
            deciding = false
            if (index >= total) onFinish(marked.toList())
        }
    }

    // One step back for an accidental swipe/tap: un-marks the
    // previous photo if it was marked.
    fun undoStep() {
        if (index <= 0 || deciding) return
        index -= 1
        photos.getOrNull(index)?.let { marked.remove(it) }
        scope.launch { offset.snapTo(0f) }
    }

    // Skip: neither keep nor mark — decide it another day.
    fun skip() {
        if (index >= total || deciding) return
        index += 1
        scope.launch { offset.snapTo(0f) }
        if (index >= total) onFinish(marked.toList())
    }

    Box(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize()) {
            // Progress through the deck.
            Box(Modifier.fillMaxWidth().statusBarsPadding()
                .padding(horizontal = SebType.margin, vertical = 10.dp)
                .height(4.dp).clip(RoundedCornerShape(2.dp))
                .background(TextMuted.copy(alpha = 0.30f))) {
                val frac = if (total > 0)
                    index.toFloat() / total else 0f
                Box(Modifier.fillMaxWidth(frac).fillMaxSize()
                    .clip(RoundedCornerShape(2.dp))
                    .background(SebSpec.Accent))
            }
            // Back, title, n/N.
            Row(Modifier.fillMaxWidth().padding(
                start = SebType.margin, end = SebType.margin,
                bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                SebCircleButton(Icons.Outlined.Home, "Home", onHome)
                Spacer(Modifier.width(8.dp))
                SebCircleButton(Icons.AutoMirrored.Outlined.ArrowBack,
                    "Back", onBack)
                Text("Organise", color = TextMain,
                    style = SebType.ScreenTitle, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                        .padding(horizontal = 8.dp))
                Text("${(index + 1).coerceAtMost(total)} / $total",
                    color = SebSpec.Accent, style = SebType.Label,
                    maxLines = 1)
            }
            if (current == null) {
                Box(Modifier.weight(1f).fillMaxWidth(),
                    contentAlignment = Alignment.Center) {
                    Text("No photos to organise", color = TextMuted,
                        style = SebType.Body)
                }
            } else {
                // The deck: next card peeks under the current one.
                Box(Modifier.weight(1f).fillMaxWidth()
                    .padding(horizontal = 28.dp)) {
                    photos.getOrNull(index + 1)?.let { next ->
                        Box(Modifier.fillMaxSize()
                            .padding(top = 16.dp, start = 8.dp, end = 8.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(SebSpec.SurfaceLo)) {
                            PhotoThumb(next, Modifier.fillMaxSize(),
                                maxPx = 720)
                        }
                    }
                    Column(
                        Modifier.fillMaxSize()
                            .graphicsLayer {
                                translationX = offset.value
                                rotationZ = offset.value / 42f
                            }
                            .clip(RoundedCornerShape(24.dp))
                            .background(SebSpec.SurfaceHi)
                            .border(1.dp, SebSpec.Hairline,
                                RoundedCornerShape(24.dp))
                            .pointerInput(index) {
                                detectHorizontalDragGestures(
                                    onHorizontalDrag = { _, drag ->
                                        scope.launch {
                                            offset.snapTo(
                                                offset.value + drag)
                                        }
                                    },
                                    onDragEnd = {
                                        val far = size.width * 0.28f
                                        when {
                                            offset.value > far ->
                                                decide(true)
                                            offset.value < -far ->
                                                decide(false)
                                            else -> scope.launch {
                                                offset.animateTo(
                                                    0f, tween(180))
                                            }
                                        }
                                    },
                                    onDragCancel = {
                                        scope.launch {
                                            offset.animateTo(0f, tween(180))
                                        }
                                    },
                                )
                            }
                            .padding(14.dp),
                    ) {
                        Text(current.name.ifBlank { "Photo" },
                            color = TextMain, style = SebType.BodyStrong,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(10.dp))
                        Box(Modifier.weight(1f).fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(SebSpec.SurfaceLo)) {
                            PhotoThumb(current, Modifier.fillMaxSize(),
                                maxPx = 1080)
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "${PhotosData.fmtSize(current.sizeBytes)} · " +
                                PhotosData.fmtDate(current.dateAdded),
                            color = TextMuted, style = SebType.Label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth())
                    }
                }
                Spacer(Modifier.height(12.dp))
                // Undo + gesture hint.
                Row(Modifier.fillMaxWidth()
                    .padding(horizontal = SebType.margin),
                    verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.clip(RoundedCornerShape(999.dp))
                            .then(if (index > 0)
                                Modifier.sebModePress { undoStep() }
                                else Modifier)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Undo, "Undo",
                            tint = if (index > 0) SebSpec.Accent
                                else TextMuted.copy(alpha = 0.4f),
                            modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Undo",
                            color = if (index > 0) SebSpec.Accent
                                else TextMuted.copy(alpha = 0.4f),
                            style = SebType.Label, maxLines = 1)
                    }
                    Spacer(Modifier.weight(1f))
                    Text("Swipe right to keep, left to mark",
                        color = TextMuted, style = SebType.Caption,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(10.dp))
                // Red X Delete / amber check Keep, circles + labels.
                Row(Modifier.fillMaxWidth()
                    .padding(horizontal = SebType.margin),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically) {
                    SwipeCircle("Delete", Icons.Outlined.Close,
                        SebSpec.Error) { decide(false) }
                    SwipeCircle("Keep", Icons.Outlined.Check,
                        SebSpec.Accent) { decide(true) }
                    SwipeCircle("Skip", Icons.Outlined.SkipNext,
                        TextMuted) { skip() }
                }
                Spacer(Modifier.height(14.dp))
                // Outlined Review N: full width, padded, ellipsised —
                // the reference clipped this text; it cannot here.
                val reviewCount = marked.size
                Box(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = SebType.margin)
                        .height(52.dp)
                        .clip(RoundedCornerShape(SebType.cardRadius))
                        .border(1.5.dp,
                            if (reviewCount > 0) SebSpec.Accent
                                else SebSpec.Hairline,
                            RoundedCornerShape(SebType.cardRadius))
                        .then(if (reviewCount > 0)
                            Modifier.sebModePress {
                                onFinish(marked.toList()) }
                            else Modifier)
                        .padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (reviewCount > 0)
                            "Review $reviewCount to delete"
                            else "Review 0 to delete",
                        color = if (reviewCount > 0) SebSpec.Accent
                            else TextMuted,
                        style = SebType.BodyStrong, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Spacer(Modifier.navigationBarsPadding())
            }
        }
    }
}

@Composable
private fun SwipeCircle(label: String,
                        icon: ImageVector,
                        color: Color,
                        onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(68.dp).clip(CircleShape)
                .background(color.copy(alpha = 0.12f))
                .border(1.5.dp, color, CircleShape)
                .sebModePress(onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, label, tint = color,
                modifier = Modifier.size(30.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(label, color = color, style = SebType.Label, maxLines = 1)
    }
}

/**
 * The review step, as approved (seb-photos-review.png).
 *
 * The whole set is shown with the marked photos bordered and ticked. Tapping
 * a cell takes it out of the set (or puts it back), so the set that gets
 * sent to the trash is exactly what is on screen when the button is pressed.
 * Undo after the fact re-uses the same set, which is why it restores exactly
 * what was reviewed and nothing else.
 */
@Composable
fun PhotosReviewScreen(
    photos: List<PhotoItem>,
    trashIds: Set<Long>,
    onToggle: (PhotoItem) -> Unit,
    onConfirm: () -> Unit,
    onBack: () -> Unit,
    onHome: () -> Unit = {},
) {
    val count = trashIds.size
    Box(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(
                start = SebType.margin, end = SebType.margin,
                top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                SebCircleButton(Icons.Outlined.Home, "Home", onHome)
                Spacer(Modifier.width(8.dp))
                SebCircleButton(Icons.AutoMirrored.Outlined.ArrowBack,
                    "Back", onBack)
                Text("Review $count", color = TextMain,
                    style = SebType.ScreenTitle, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                        .padding(horizontal = 8.dp))
                Text("$count", color = Amber, style = SebType.Label,
                    maxLines = 1)
            }
            Text("Tap a photo to keep it. Marked photos go to the " +
                "system trash, with Undo after.",
                color = TextMuted, style = SebType.Caption,
                modifier = Modifier.fillMaxWidth()
                    .padding(start = SebType.margin, end = SebType.margin,
                        bottom = 10.dp))
            LazyColumn(Modifier.weight(1f)) {
                photos.chunked(3).forEachIndexed { r, chunk ->
                    item("rr:$r") {
                        Row(Modifier.fillMaxWidth()
                            .padding(horizontal = 2.dp)) {
                            chunk.forEach { p ->
                                ReviewCell(
                                    photo = p,
                                    marked = trashIds.contains(p.id),
                                    modifier = Modifier.weight(1f),
                                    onToggle = { onToggle(p) },
                                )
                                if (p != chunk.last())
                                    Spacer(Modifier.width(2.dp))
                            }
                            repeat(3 - chunk.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                item("tail") { Spacer(Modifier.height(16.dp)) }
            }
            Box(Modifier.fillMaxWidth().navigationBarsPadding()
                .padding(horizontal = SebType.margin, vertical = 10.dp)
                .height(56.dp)
                .clip(RoundedCornerShape(SebType.cardRadius))
                .background(if (count > 0) SebSpec.Accent
                else SebSpec.SurfaceHi)
                .then(if (count > 0) Modifier.sebModePress(onConfirm)
                    else Modifier),
                contentAlignment = Alignment.Center) {
                Text(
                    text = if (count > 0) "Move $count to trash"
                    else "Nothing to remove",
                    color = if (count > 0) SebSpec.OnAccent else TextMuted,
                    style = SebType.BodyStrong, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
    }
}

@Composable
private fun ReviewCell(
    photo: PhotoItem,
    marked: Boolean,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit,
) {
    val markAlpha by androidx.compose.animation.core
        .animateFloatAsState(if (marked) 1f else 0f,
            tween(Motion.ms(180)), label = "reviewMark")
    Box(modifier.aspectRatio(1f)
        .background(SebSpec.SurfaceLo)
        .border(2.dp, SebSpec.Accent.copy(alpha = markAlpha))
        .pointerInput(photo.id) {
            detectTapGestures(
                onTap = { onToggle() })
        }) {
        PhotoThumb(photo, Modifier.fillMaxSize(), maxPx = 360)
        Box(Modifier.align(Alignment.TopEnd).padding(5.dp)
            .size(22.dp).clip(CircleShape)
            .background(if (marked) SebSpec.Accent
            else Color.Black.copy(alpha = 0.28f))
            .border(1.5.dp,
                if (marked) SebSpec.Accent
                else Color.White.copy(alpha = 0.85f), CircleShape),
            contentAlignment = Alignment.Center) {
            if (marked) Icon(Icons.Outlined.Check, "Will be removed",
                tint = SebSpec.OnAccent, modifier = Modifier.size(14.dp))
        }
    }
}

/** "0:48", "12:04", "1:02:33". */
internal fun fmtPhotoDuration(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s)
    else "%d:%02d".format(m, s)
}

/** The actual bitmap, decoded by the system at the requested size. */
@Composable
fun PhotoThumb(photo: PhotoItem, modifier: Modifier = Modifier,
               maxPx: Int = 540,
               colorFilter: androidx.compose.ui.graphics.ColorFilter? = null,
               contentScale: ContentScale = ContentScale.Crop) {
    val ctx = LocalContext.current
    var bmp by remember(photo.id, maxPx) {
        mutableStateOf<android.graphics.Bitmap?>(null)
    }
    LaunchedEffect(photo.id, maxPx) {
        bmp = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            PhotosData.thumb(ctx, photo.uri, maxPx)
        }
    }
    val b = bmp
    if (b != null) {
        Image(
            bitmap = b.asImageBitmap(),
            contentDescription = photo.name,
            contentScale = contentScale,
            colorFilter = colorFilter,
            modifier = modifier,
        )
    } else {
        Box(modifier.background(SebSpec.SurfaceLo))
    }
}

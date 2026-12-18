package com.ksra.sebplayer

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Photos mode shell: owns permission, the MediaStore load, page state
 * (library / albums / organize / filters / edit) and the real save.
 *
 * Permission: READ_MEDIA_IMAGES on 33+ (plus VISUAL_USER_SELECTED on
 * 34+ so partial access still shows the picked photos), legacy
 * READ_EXTERNAL_STORAGE at 32 and below. Requested on entry, never
 * before the user opens Photos.
 *
 * Save: decodes the original (bounded to 4096px on the long side),
 * bakes the same matrix the hero preview shows (look + adjustments),
 * sharpness convolution, and the four effects, then writes a NEW
 * MediaStore entry under Pictures/SeB Player. The original is never
 * overwritten.
 */
private enum class PhotosPage {
    /** Photos date grid or Albums cards, by mode. */
    LIBRARY,
    /** One album / smart collection opened. */
    ALBUM,
    ORGANIZE,
    /** One photo, looked at. Edit is reached from here. */
    VIEWER,
    EDIT,
    /** Swipe triage: records keep/trash decisions only. */
    SWIPE,
    /** The set the triage marked, before anything moves. */
    REVIEW,
}

private fun photosPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

private fun photosGranted(ctx: Context): Boolean = photosPermissions().any {
    ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
}

@Composable
fun PhotosShell(onHome: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var granted by remember { mutableStateOf(photosGranted(ctx)) }
    var asked by remember { mutableStateOf(false) }
    var photos by remember { mutableStateOf<List<PhotoItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf(PhotosPage.LIBRARY) }
    var mode by remember { mutableStateOf(SebPhotosMode.PHOTOS) }
    var query by remember { mutableStateOf("") }
    var rules by remember { mutableStateOf(PhotoRules()) }
    var selected by remember { mutableStateOf<PhotoItem?>(null) }
    var editState by remember { mutableStateOf(PhotoEditState()) }
    var editTab by remember { mutableStateOf(PhotoEditTab.ADJUST) }
    var notice by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var reloadTick by remember { mutableStateOf(0) }
    // The opened album/collection: title + the exact photo ids,
    // and where back returns (Albums grid or Organise).
    var detailTitle by remember { mutableStateOf("") }
    var detailIds by remember { mutableStateOf<List<Long>>(emptyList()) }
    var detailFromOrganise by remember { mutableStateOf(false) }
    // Where the viewer/editor returns: grid or the album the
    // photo was opened from.
    var editFromAlbum by remember { mutableStateOf(false) }
    // The set the viewer swipes through: exactly the list the
    // photo was opened from (grid search results or one album).
    var viewerIds by remember { mutableStateOf<List<Long>>(emptyList()) }

    // Unified-search deep link: open the exact tapped photo in
    // the viewer once the library has loaded (Books pattern).
    LaunchedEffect(photos) {
        val wanted = PhotosOpenRequest.peek() ?: return@LaunchedEffect
        val photo = photos.firstOrNull { it.id == wanted }
            ?: return@LaunchedEffect
        PhotosOpenRequest.clear()
        selected = photo
        viewerIds = photos.map { it.id }
        editFromAlbum = false
        page = PhotosPage.VIEWER
    }

    // ---- selection, trash and undo ----
    // Selecting is a mode, not a tap: a tap on a photo still opens it
    // until a long press starts a selection.
    var selecting by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf<Set<Long>>(emptySet()) }
    // The set the swipe triage marked, edited on the review screen.
    var reviewIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    // What the last trash request moved, so undo restores exactly that.
    var undoUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var undoShown by remember { mutableStateOf(false) }
    var pendingTrash by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var pendingUndo by remember { mutableStateOf(false) }

    val trashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val ok = result.resultCode == android.app.Activity.RESULT_OK
        val moved = pendingTrash
        val undoing = pendingUndo
        pendingTrash = emptyList()
        pendingUndo = false
        if (ok && undoing) {
            undoUris = emptyList()
            undoShown = false
            notice = "Photos restored"
            reloadTick++          // re-read: the rows are back
        } else if (ok) {
            val ids = moved.mapNotNull { u ->
                photos.firstOrNull { it.uri == u }?.id }.toSet()
            photos = photos.filterNot { it.id in ids }
            selection = emptySet()
            selecting = false
            reviewIds = emptySet()
            page = if (page == PhotosPage.REVIEW) PhotosPage.ORGANIZE
                else PhotosPage.LIBRARY
            undoUris = moved
            undoShown = moved.isNotEmpty()
            // No separate notice: the Undo row below already says
            // it (both stacked was a duplicated message).
            notice = null
        } else {
            notice = if (undoing) "Nothing was restored"
            else "Nothing was removed"
        }
    }

    /**
     * Send [uris] to the system trash ([undo] false) or back out of it
     * ([undo] true). Below Android 11 there is no trash, and this mode
     * never deletes for real: it says so and leaves the photos alone.
     */
    fun requestTrash(uris: List<Uri>, undo: Boolean) {
        if (uris.isEmpty()) return
        if (Build.VERSION.SDK_INT < 30) {
            notice = "Trash needs Android 11 — nothing was removed"
            return
        }
        val sender = runCatching {
            MediaStore.createTrashRequest(
                ctx.contentResolver, uris, !undo).intentSender
        }.getOrNull()
        if (sender == null) {
            notice = "Trash is not available on this device"
            return
        }
        pendingTrash = uris
        pendingUndo = undo
        trashLauncher.launch(IntentSenderRequest.Builder(sender).build())
    }

    fun selectedUris(): List<Uri> =
        photos.filter { selection.contains(it.id) }.map { it.uri }

    fun shareUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM,
                ArrayList(uris))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            ctx.startActivity(Intent.createChooser(send, "Share photos"))
        }
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        granted = result.values.any { it } || photosGranted(ctx)
        if (granted) reloadTick++
    }
    LaunchedEffect(Unit) {
        if (!granted && !asked) {
            asked = true
            launcher.launch(photosPermissions())
        }
    }
    LaunchedEffect(granted, reloadTick) {
        if (!granted) return@LaunchedEffect
        loading = true
        photos = withContext(Dispatchers.IO) { PhotosData.load(ctx) }
        loading = false
    }
    BackHandler(enabled = page != PhotosPage.LIBRARY) {
        when (page) {
            PhotosPage.REVIEW -> {
                reviewIds = emptySet()
                page = PhotosPage.ORGANIZE
            }
            PhotosPage.SWIPE -> page = PhotosPage.ORGANIZE
            PhotosPage.EDIT -> page = PhotosPage.VIEWER
            PhotosPage.VIEWER -> page =
                if (editFromAlbum) PhotosPage.ALBUM else PhotosPage.LIBRARY
            PhotosPage.ALBUM -> page =
                if (detailFromOrganise) PhotosPage.ORGANIZE
                else PhotosPage.LIBRARY
            PhotosPage.ORGANIZE -> {
                mode = SebPhotosMode.PHOTOS
                page = PhotosPage.LIBRARY
            }
            PhotosPage.LIBRARY -> Unit
        }
    }

    // Photos grid: every photo, date order, search only. Rules
    // never hide or re-order it.
    val libraryPhotos = remember(photos, query, mode) {
        if (query.isBlank() || mode == SebPhotosMode.ALBUMS) photos
        else photos.filter {
            it.name.contains(query, ignoreCase = true) ||
                it.bucket.contains(query, ignoreCase = true)
        }
    }
    // Albums / collections / swipe deck share the organised set.
    val organisedPhotos = remember(photos, rules) {
        if (rules.mergeDuplicates) PhotosData.dedupe(photos) else photos
    }
    val albums = remember(organisedPhotos, rules, query, mode) {
        val all = PhotosData.albums(
            organisedPhotos, rules.splitScreenshots)
        if (query.isBlank() || mode != SebPhotosMode.ALBUMS) all
        else all.filter { it.name.contains(query, ignoreCase = true) }
    }
    val detailPhotos = remember(photos, detailIds) {
        val byId = photos.associateBy { it.id }
        detailIds.mapNotNull { byId[it] }
    }

    Box(Modifier.fillMaxSize().background(Bg)) {
      // Page switch (library/organize/edit/filters/swipe/review)
      // animates like the main screens: single composition, the
      // incoming page slides/fades in alone.
      androidx.compose.runtime.key(page, granted) {
      Box(Modifier.fillMaxSize()
          .padding(bottom = if (granted &&
              (page == PhotosPage.ALBUM ||
                  page == PhotosPage.SWIPE ||
                  page == PhotosPage.REVIEW)) 65.dp else 0.dp)
          .screenEnter(page)) {
        when {
            !granted -> Column(
                Modifier.fillMaxSize().statusBarsPadding()
                    .navigationBarsPadding().padding(SebType.margin),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("Photos needs permission", color = TextMain,
                    style = SebType.ScreenTitle, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text("SeB reads your photos in place, without copies. " +
                    "Allow photo access so the library can show.",
                    color = TextMuted, style = SebType.Body,
                    textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                Box(
                    Modifier.fillMaxWidth().height(52.dp)
                        .clip(RoundedCornerShape(SebType.cardRadius))
                        .background(SebSpec.Accent)
                        .sebModePress {
                            launcher.launch(photosPermissions()) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Allow photos", color = SebSpec.OnAccent,
                        style = SebType.BodyStrong, maxLines = 1,
                        overflow = androidx.compose.ui.text.style
                            .TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 16.dp))
                }
                Spacer(Modifier.height(10.dp))
                Text("Back", color = TextMuted, style = SebType.Label,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .sebModePress(onHome)
                        .padding(horizontal = 16.dp, vertical = 12.dp))
            }
            page == PhotosPage.ORGANIZE -> PhotosOrganizeScreen(
                totalPhotos = organisedPhotos.size,
                smartAlbums = remember(organisedPhotos) {
                    PhotosData.smartAlbums(organisedPhotos) },
                rules = rules,
                onRules = { rules = it },
                onHome = onHome,
                onSwipe = { page = PhotosPage.SWIPE },
                onSmartAlbum = { id ->
                    val subset = PhotosData.smartPhotos(id, organisedPhotos)
                    detailTitle = PhotosData.smartAlbums(organisedPhotos)
                        .firstOrNull { it.id == id }?.label ?: "Collection"
                    detailIds = subset.map { it.id }
                    detailFromOrganise = true
                    selecting = false
                    selection = emptySet()
                    page = PhotosPage.ALBUM
                },
                onModeSelect = { picked ->
                    mode = picked
                    query = ""
                    if (picked != SebPhotosMode.ORGANIZE)
                        page = PhotosPage.LIBRARY
                },
            )
            page == PhotosPage.ALBUM -> PhotosAlbumDetailScreen(
                title = detailTitle,
                photos = detailPhotos,
                onBack = {
                    selecting = false
                    selection = emptySet()
                    page = if (detailFromOrganise) PhotosPage.ORGANIZE
                        else PhotosPage.LIBRARY
                },
                onHome = onHome,
                onOpenPhoto = { photo ->
                    selected = photo
                    viewerIds = detailPhotos.map { it.id }
                    editFromAlbum = true
                    page = PhotosPage.VIEWER
                },
                selection = selection,
                selecting = selecting,
                onSelect = { photo ->
                    selection = if (selection.contains(photo.id))
                        selection - photo.id else selection + photo.id
                },
                onLongPress = { photo ->
                    selecting = true
                    selection = selection + photo.id
                },
                onStartSelection = { selecting = true },
                onExitSelection = {
                    selecting = false
                    selection = emptySet()
                },
                onShare = { shareUris(selectedUris()) },
                onTrash = { requestTrash(selectedUris(), undo = false) },
            )
            page == PhotosPage.VIEWER -> {
                val byId = photos.associateBy { it.id }
                val viewerPhotos = viewerIds.mapNotNull { byId[it] }
                    .ifEmpty { listOfNotNull(selected) }
                val idx = viewerPhotos.indexOfFirst {
                    it.id == selected?.id }.coerceAtLeast(0)
                val current = viewerPhotos.getOrNull(idx)
                if (current == null) {
                    LaunchedEffect(Unit) { page = PhotosPage.LIBRARY }
                    Box(Modifier.fillMaxSize().background(Bg))
                } else PhotosViewerScreen(
                    photo = current,
                    index = idx,
                    total = viewerPhotos.size,
                    onHome = onHome,
                    onBack = {
                        page = if (editFromAlbum) PhotosPage.ALBUM
                            else PhotosPage.LIBRARY
                    },
                    onEdit = {
                        selected = current
                        editState = PhotoEditState()
                        editTab = PhotoEditTab.ADJUST
                        page = PhotosPage.EDIT
                    },
                    onShare = { shareUris(listOf(current.uri)) },
                    onPrev = {
                        viewerPhotos.getOrNull(idx - 1)?.let {
                            selected = it } },
                    onNext = {
                        viewerPhotos.getOrNull(idx + 1)?.let {
                            selected = it } },
                )
            }
            page == PhotosPage.EDIT -> PhotosEditScreen(
                photo = selected ?: photos.firstOrNull(),
                state = editState,
                onState = { editState = it },
                tab = editTab,
                onTab = { editTab = it },
                onSave = {
                    val target = selected ?: photos.firstOrNull()
                    if (target == null) {
                        notice = "No photo to save"
                    } else if (!saving) {
                        saving = true
                        notice = "Saving…"
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                saveEditedPhoto(ctx, target, editState)
                            }
                            saving = false
                            notice = if (ok) "Saved a new copy in Pictures/SeB Player"
                                else "Save failed — original untouched"
                            if (ok) reloadTick++
                        }
                    }
                },
                onCancel = { page = PhotosPage.VIEWER },
                onHome = onHome,
            )
            page == PhotosPage.SWIPE -> PhotosSwipeScreen(
                photos = organisedPhotos,
                onBack = { page = PhotosPage.ORGANIZE },
                onHome = onHome,
                onFinish = { marked ->
                    // Nothing has moved yet: this is only the set the
                    // review step will show.
                    reviewIds = marked.map { it.id }.toSet()
                    page = PhotosPage.REVIEW
                },
            )
            page == PhotosPage.REVIEW -> PhotosReviewScreen(
                photos = organisedPhotos,
                trashIds = reviewIds,
                onToggle = { photo ->
                    reviewIds = if (reviewIds.contains(photo.id))
                        reviewIds - photo.id else reviewIds + photo.id
                },
                onConfirm = {
                    requestTrash(
                        photos.filter { reviewIds.contains(it.id) }
                            .map { it.uri },
                        undo = false)
                },
                onBack = {
                    reviewIds = emptySet()
                    page = PhotosPage.ORGANIZE
                },
                onHome = onHome,
            )
            else -> PhotosLibraryScreen(
                photos = libraryPhotos,
                albums = albums,
                query = query,
                onQuery = { query = it },
                onOpenAlbum = { album ->
                    detailTitle = album.name
                    detailIds = album.photos.map { it.id }
                    detailFromOrganise = false
                    selecting = false
                    selection = emptySet()
                    page = PhotosPage.ALBUM
                },
                onOpenPhoto = { photo ->
                    selected = photo
                    viewerIds = libraryPhotos.map { it.id }
                    editFromAlbum = false
                    page = PhotosPage.VIEWER
                },
                onHome = onHome,
                onModeSelect = { picked ->
                    mode = picked
                    query = ""
                    selecting = false
                    selection = emptySet()
                    if (picked == SebPhotosMode.ORGANIZE)
                        page = PhotosPage.ORGANIZE
                },
                selectedMode = mode,
                selection = selection,
                selecting = selecting,
                onSelect = { photo ->
                    selection = if (selection.contains(photo.id))
                        selection - photo.id else selection + photo.id
                },
                onLongPress = { photo ->
                    selecting = true
                    selection = selection + photo.id
                },
                onStartSelection = { selecting = true },
                onExitSelection = {
                    selecting = false
                    selection = emptySet()
                },
                onShare = { shareUris(selectedUris()) },
                onTrash = { requestTrash(selectedUris(), undo = false) },
            )
        }
      }
      }
        // Persistent bottom banner on Album/Swipe/Review:
        // Library/Organise carry their own, and the editor is a
        // full-screen task with its tool row instead.
        if (granted && (page == PhotosPage.ALBUM ||
                page == PhotosPage.SWIPE ||
                page == PhotosPage.REVIEW)) {
            SebModeBar(
                items = SebPhotosMode.values().map {
                    SebBarItem(it.label, when (it) {
                        SebPhotosMode.PHOTOS -> Icons.Outlined.PhotoLibrary
                        SebPhotosMode.ALBUMS -> Icons.Outlined.GridView
                        SebPhotosMode.ORGANIZE -> Icons.Outlined.Tune
                    }) },
                selectedIndex = mode.ordinal,
                onSelect = { i ->
                    val picked = SebPhotosMode.values()[i]
                    mode = picked
                    query = ""
                    selecting = false
                    selection = emptySet()
                    reviewIds = emptySet()
                    page = if (picked == SebPhotosMode.ORGANIZE)
                        PhotosPage.ORGANIZE else PhotosPage.LIBRARY
                },
                modifier = Modifier.align(Alignment.BottomCenter))
        }
        // Undo, right where the result is reported: it re-uses the exact
        // set the trash request moved, so it restores that set only.
        if (undoShown && undoUris.isNotEmpty()) {
            LaunchedEffect(undoUris) {
                kotlinx.coroutines.delay(9000)
                undoShown = false
            }
            Row(
                Modifier.align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = SebType.margin, vertical = 132.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(SebSpec.SurfaceHi)
                    .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Moved ${undoUris.size} to trash",
                    color = TextMain, style = SebType.Label,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style
                        .TextOverflow.Ellipsis)
                Spacer(Modifier.size(8.dp))
                Box(Modifier.height(36.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .sebModePress {
                        val back = undoUris
                        undoShown = false
                        requestTrash(back, undo = true)
                    }
                    .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center) {
                    Text("Undo", color = SebSpec.Accent,
                        style = SebType.BodyStrong)
                }
            }
        }
        val n = notice
        if (n != null) {
            LaunchedEffect(n) {
                kotlinx.coroutines.delay(2600)
                if (notice == n) notice = null
            }
            Box(
                Modifier.align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = SebType.margin, vertical = 84.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(SebSpec.SurfaceHi)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text(n, color = TextMain, style = SebType.Label,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style
                        .TextOverflow.Ellipsis)
            }
        }
        if (loading && photos.isEmpty() && granted) {
            // Opaque: the grid's "No photos here" must not show
            // through under this at the same time.
            Box(Modifier.fillMaxSize().background(Bg),
                contentAlignment = Alignment.Center) {
                Text("Reading photos…", color = TextMuted,
                    style = SebType.Body, maxLines = 1)
            }
        }
    }
}

/**
 * Bake [state] into a new MediaStore image. Returns false on any
 * failure; the original row is never touched.
 */
private fun saveEditedPhoto(
    ctx: Context, photo: PhotoItem, state: PhotoEditState,
): Boolean = runCatching {
    val decoded = PhotosData.thumb(ctx, photo.uri, 4096) ?: return false
    val src = PhotoGeometry.transform(decoded, state)
    var bmp = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(
            android.graphics.ColorMatrix(photoColorMatrix(state).values))
    }
    Canvas(bmp).drawBitmap(src, 0f, 0f, paint)
    if (state.sharpness > 0) bmp = sharpen(bmp, state.sharpness / 100f)
    if (PhotoEffect.BLUR in state.effects) bmp = blur(bmp)
    val canvas = Canvas(bmp)
    val w = bmp.width.toFloat()
    val h = bmp.height.toFloat()
    val r = max(w, h) * 0.75f
    if (PhotoEffect.GLOW in state.effects) {
        val p = Paint().apply {
            shader = RadialGradient(w / 2, h / 2, r,
                intArrayOf(0x29FFFFFF, 0x0AFFFFFF, 0x00000000),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, p)
    }
    if (PhotoEffect.VIGNETTE in state.effects) {
        val p = Paint().apply {
            shader = RadialGradient(w / 2, h / 2, r,
                intArrayOf(0x00000000, 0x6B000000),
                floatArrayOf(0.55f, 1f), Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w, h, p)
    }
    if (PhotoEffect.GRAIN in state.effects) {
        val rnd = Random(42)
        val p = Paint()
        val dots = min(60_000, bmp.width * bmp.height / 90)
        repeat(dots) {
            p.color = android.graphics.Color.argb(
                12 + rnd.nextInt(22), 255, 255, 255)
            canvas.drawCircle(
                rnd.nextFloat() * w, rnd.nextFloat() * h, 1.1f, p)
        }
    }
    if (state.strokes.isNotEmpty()) drawPhotoStrokes(canvas, bmp, state)
    if (state.text.isNotBlank()) drawPhotoText(canvas, bmp, state)
    val name = "SeB_" + System.currentTimeMillis() + ".jpg"
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name)
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        if (Build.VERSION.SDK_INT >= 29) {
            put(MediaStore.Images.Media.RELATIVE_PATH,
                Environment.DIRECTORY_PICTURES + "/SeB Player")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
    }
    val uri = ctx.contentResolver.insert(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
    val written = runCatching {
        ctx.contentResolver.openOutputStream(uri)?.use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
        } ?: false
    }.getOrDefault(false)
    if (!written) {
        runCatching { ctx.contentResolver.delete(uri, null, null) }
        return false
    }
    if (Build.VERSION.SDK_INT >= 29) {
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        ctx.contentResolver.update(uri, values, null, null)
    }
    true
}.getOrDefault(false)

/** 3x3 sharpen convolution, strength 0..1. */
private fun sharpen(src: Bitmap, strength: Float): Bitmap {
    val w = src.width
    val h = src.height
    if (w < 3 || h < 3) return src
    val px = IntArray(w * h)
    src.getPixels(px, 0, w, 0, 0, w, h)
    val out = px.copyOf()
    val k = strength * 0.8f
    for (y in 1 until h - 1) {
        for (x in 1 until w - 1) {
            val i = y * w + x
            var r = 0f; var g = 0f; var b = 0f
            val center = px[i]
            r += android.graphics.Color.red(center) * (1f + 4f * k)
            g += android.graphics.Color.green(center) * (1f + 4f * k)
            b += android.graphics.Color.blue(center) * (1f + 4f * k)
            for (n in intArrayOf(px[i - 1], px[i + 1], px[i - w], px[i + w])) {
                r -= android.graphics.Color.red(n) * k
                g -= android.graphics.Color.green(n) * k
                b -= android.graphics.Color.blue(n) * k
            }
            out[i] = android.graphics.Color.argb(
                android.graphics.Color.alpha(center),
                r.toInt().coerceIn(0, 255),
                g.toInt().coerceIn(0, 255),
                b.toInt().coerceIn(0, 255))
        }
    }
    return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
}

/** Cheap real blur: downscale hard, scale back with filtering. */
private fun blur(src: Bitmap): Bitmap {
    val small = Bitmap.createScaledBitmap(
        src, max(1, src.width / 24), max(1, src.height / 24), true)
    return Bitmap.createScaledBitmap(small, src.width, src.height, true)
}

/** Bake the text overlay: same fractions, size, colour as the preview. */
private fun drawPhotoText(canvas: Canvas, bmp: Bitmap, state: PhotoEditState) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = state.textColor.toInt()
        textSize = bmp.width * state.textScale
        textAlign = Paint.Align.CENTER
        typeface = if (state.textBold)
            android.graphics.Typeface.create(
                android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
            else android.graphics.Typeface.DEFAULT
        setShadowLayer(textSize * 0.06f, 0f, textSize * 0.03f, 0x66000000)
    }
    val lines = state.text.split("\n")
    val lineH = paint.fontSpacing
    val cx = bmp.width * state.textX
    var y = bmp.height * state.textY - lineH * (lines.size - 1) / 2f -
        (paint.ascent() + paint.descent()) / 2f
    if (state.textBg) {
        val widest = lines.maxOf { paint.measureText(it) }
        val padX = paint.textSize * 0.45f
        val padY = paint.textSize * 0.3f
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x73000000 }
        canvas.drawRoundRect(
            cx - widest / 2f - padX, y + paint.ascent() - padY,
            cx + widest / 2f + padX,
            y + lineH * (lines.size - 1) + paint.descent() + padY,
            paint.textSize * 0.35f, paint.textSize * 0.35f, bg)
    }
    for (line in lines) {
        canvas.drawText(line, cx, y, paint)
        y += lineH
    }
}

/** Bake the drawn strokes: same fractions, colours and brush
 *  widths as the editor preview, at the saved resolution. */
private fun drawPhotoStrokes(canvas: Canvas, bmp: Bitmap, state: PhotoEditState) {
    for (stroke in state.strokes) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = stroke.color.toInt()
            style = Paint.Style.STROKE
            strokeWidth = stroke.width * bmp.width
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        if (stroke.points.size == 1) {
            val point = stroke.points.first()
            paint.style = Paint.Style.FILL
            canvas.drawCircle(
                point.x * bmp.width, point.y * bmp.height,
                paint.strokeWidth / 2f, paint)
        } else {
            val path = android.graphics.Path()
            stroke.points.forEachIndexed { index, point ->
                val x = point.x * bmp.width
                val y = point.y * bmp.height
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            canvas.drawPath(path, paint)
        }
    }
}

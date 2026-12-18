package com.ksra.sebplayer

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.LruCache
import android.util.Xml
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------
// Public API (kept stable for the rest of the app)
// ---------------------------------------------------------------------------

data class DocItem(val uri: Uri, val name: String, val mime: String,
                   val sizeBytes: Long, val dateAdded: Long,
                   val folder: String = "") {
    val kind: String get() = docKind(name, mime)
}

fun docKind(name: String, mime: String): String {
    val n = name.lowercase()
    return when {
        mime == "application/pdf" || n.endsWith(".pdf") -> "PDF"
        mime.contains("presentation") || n.endsWith(".pptx") || n.endsWith(".ppt") -> "PPTX"
        mime.contains("wordprocessing") || n.endsWith(".docx") || n.endsWith(".doc") -> "DOCX"
        mime.startsWith("text/") || n.endsWith(".txt") || n.endsWith(".md") -> "TXT"
        mime.startsWith("image/") -> "Image"
        else -> "Document"
    }
}

/** Best-effort document scan; Android may only expose files the app can access. */
fun scanDocuments(ctx: Context): List<DocItem> {
    val out = mutableListOf<DocItem>()
    try {
        val uri = MediaStore.Files.getContentUri("external")
        val pathCol = if (Build.VERSION.SDK_INT >= 29)
            MediaStore.Files.FileColumns.RELATIVE_PATH
        else MediaStore.Files.FileColumns.DATA
        val proj = arrayOf(MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_ADDED,
            pathCol)
        // v2.10.5: MIME alone missed real files whose type
        // Android stored as null/generic (common for PPTX/DOCX
        // from Telegram/WhatsApp) — match by extension too.
        val sel = "(${MediaStore.Files.FileColumns.MIME_TYPE} IN (?,?,?,?,?,?) OR " +
            "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ? OR " +
            "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ? OR " +
            "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ? OR " +
            "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ? OR " +
            "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ? OR " +
            "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?)"
        val args = arrayOf("application/pdf",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/msword", "text/plain", "text/markdown",
            "%.pdf", "%.pptx", "%.ppt", "%.docx", "%.doc", "%.txt")
        ctx.contentResolver.query(uri, proj, sel, args,
            MediaStore.Files.FileColumns.DATE_ADDED + " DESC")?.use { c ->
            val idI = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val nameI = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
            val mimeI = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
            val sizeI = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
            val dateI = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_ADDED)
            val pathI = c.getColumnIndex(pathCol)
            while (c.moveToNext() && out.size < 200) {
                val name = c.getString(nameI) ?: continue
                val rawPath = if (pathI >= 0) c.getString(pathI) ?: "" else ""
                val folder = if (Build.VERSION.SDK_INT >= 29)
                    rawPath.trim('/').substringAfterLast('/')
                else rawPath.substringBeforeLast('/').substringAfterLast('/')
                out.add(DocItem(
                    android.content.ContentUris.withAppendedId(uri, c.getLong(idI)),
                    name, c.getString(mimeI) ?: "", c.getLong(sizeI), c.getLong(dateI),
                    folder))
            }
        }
    } catch (e: Exception) { }
    // With all-files access, also walk the folders documents
    // actually live in — MediaStore.Files on Android 13+ only
    // exposes media types the app holds permission for, which
    // is why the Files page was blank (v2.10.2 trial).
    if (Build.VERSION.SDK_INT < 30 ||
            android.os.Environment.isExternalStorageManager()) {
        val exts = setOf("pdf", "pptx", "ppt", "docx", "doc", "txt", "md")
        val seen = out.map { it.name.lowercase() + ":" + it.sizeBytes }
            .toMutableSet()
        val roots = listOf(
            android.os.Environment.getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_DOWNLOADS),
            android.os.Environment.getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_DOCUMENTS),
            java.io.File(android.os.Environment
                .getExternalStorageDirectory(), "Telegram"),
            java.io.File(android.os.Environment
                .getExternalStorageDirectory(),
                "Android/media/com.whatsapp/WhatsApp/Media/" +
                "WhatsApp Documents"))
        for (root in roots) {
            if (root == null || !root.isDirectory) continue
            runCatching {
                root.walkTopDown().maxDepth(3)
                    .filter { it.isFile &&
                        it.extension.lowercase() in exts &&
                        it.length() > 0 }
                    .take(200)
                    .forEach { f ->
                        val key = f.name.lowercase() + ":" + f.length()
                        if (seen.add(key) && out.size < 300) out.add(DocItem(
                            Uri.fromFile(f), f.name, "",
                            f.length(), f.lastModified() / 1000,
                            f.parentFile?.name ?: ""))
                    }
            }
        }
        out.sortByDescending { it.dateAdded }
    }
    return out
}

fun openDocument(ctx: Context, uri: Uri, name: String = "", mime: String = "",
                 displayTitle: String = "") {
    val intent = android.content.Intent(ctx, DocumentActivity::class.java).apply {
        data = uri
        putExtra("name", name)
        putExtra("mime", mime)
        // Clean book title for the chrome; [name] stays the
        // identity the resume/bookmark key is built from, so
        // showing "يوتوبيا" never orphans saved progress.
        putExtra("displayTitle", displayTitle)
        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(intent)
}

class DocumentActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Settings.init(this)
        // Android 15 edge-to-edge (see MainActivity); safeDrawingPadding
        // below keeps the reader clear of the system bars, and shrinks
        // to zero in presentation mode when the bars are hidden.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) // screenshots allowed; FLAG_SECURE is Vault-only
        val uri = intent.data
        val name = intent.getStringExtra("name") ?: uri?.lastPathSegment ?: "Document"
        val mime = intent.getStringExtra("mime") ?: intent.type ?: ""
        val displayTitle = intent.getStringExtra("displayTitle") ?: ""
        setContent {
            // RTL/font-scale/shape wrapper; the reader's own
            // per-book direction still wins inside DocumentScreen.
            SebActivityTheme {
              Box(Modifier.fillMaxSize().background(Bg).safeDrawingPadding()) {
                if (uri == null) {
                    Box(Modifier.fillMaxSize().background(Bg), contentAlignment = Alignment.Center) {
                        Text("No document to open.", color = TextMuted)
                    }
                } else DocumentScreen(uri, name, mime, displayTitle) { finish() }
              }
            }
        }
    }
}

@Composable
fun DocumentScreen(uri: Uri, nameIn: String, mimeIn: String,
                   displayTitleIn: String = "", onBack: () -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(nameIn) }
    var mime by remember { mutableStateOf(mimeIn) }
    LaunchedEffect(uri) {
        withContext(Dispatchers.IO) {
            runCatching {
                if (mime.isBlank()) mime = ctx.contentResolver.getType(uri) ?: ""
                if (name.isBlank() || name.contains('/')) {
                    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME),
                        null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0)?.let { name = it }
                    }
                }
            }
        }
    }
    val kind = docKind(name, mime)
    // Never show a junk filename/.pdf in the chrome
    // (v2.7.1: "6xloYeolk9JBncc (1).pdf", "فن اللامبالاه
    // PDF.pdf"): explicit clean title wins, else clean the
    // filename the same way the Books shelf does.
    val shownTitle = displayTitleIn.ifBlank {
        cleanDisplayBookTitle(name.substringAfterLast('/')) }
    when (kind) {
        "PDF" -> PdfViewer(uri, name.substringAfterLast('/'),
            shownTitle, onBack)
        "PPTX" -> PptxViewer(uri, name.substringAfterLast('/'),
            shownTitle, onBack)
        else -> Column(Modifier.fillMaxSize().background(Bg)) {
            SimpleTopBar(shownTitle, kind, onBack)
            when (kind) {
                "DOCX" -> TextDocViewer(uri, docx = true)
                "TXT" -> TextDocViewer(uri, docx = false)
                "Image" -> ImageViewer(uri)
                else -> Box(Modifier.fillMaxSize().padding(32.dp),
                    contentAlignment = Alignment.Center) {
                    Text("SeB Player can't open this file type yet.\n" +
                        "PDF, PPTX, DOCX, TXT and images are supported.", color = TextMuted)
                }
            }
        }
    }
}

@Composable
private fun SimpleTopBar(title: String, subtitle: String, onBack: () -> Unit) {
    // New style: same header as every other screen; the title
    // wraps to two lines instead of clipping at one.
    SebScreenHeader(title = title, subtitle = subtitle, onBack = onBack)
}

@Composable
private fun CenterMessage(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = TextMuted, textAlign = TextAlign.Center)
    }
}

@Composable
private fun CenterLoading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        SebLoading()
    }
}

// ---------------------------------------------------------------------------
// Shared reader state: bookmarks / notes / annotations persisted in "seb_docs"
// ---------------------------------------------------------------------------

private const val DOC_PREFS = "seb_docs"

private fun docKey(uri: Uri, name: String): String {
    // SHA-256 of the same input (hashCode collided across documents).
    // NOTE: keys change vs the old hashCode form, so annotations /
    // bookmarks / resume saved under old keys are orphaned.
    val raw = uri.toString() + "|" + name
    return SecureStore.sha256Hex(raw).take(32)
}

private enum class DocTool { NONE, PEN, HIGHLIGHT, ERASER, LASER }

/** One annotation stroke; points are normalized 0..1 to the page/slide box. */
private data class InkStroke(
    val highlighter: Boolean,
    val colorArgb: Int,
    val widthFrac: Float,          // relative to page width
    val points: List<Offset>
)

private data class LaserPoint(val pos: Offset, val time: Long)

/** One page's entry in the study summary. Highlights/pen marks are ink
 *  annotations only: PdfRenderer exposes no text, so no highlighted text
 *  is (or can be) extracted — the summary lists the marked pages. */
private data class PageSummary(
    val page: Int,                 // 0-based
    val note: String?,
    val highlights: Int,
    val penStrokes: Int,
    val bookmarked: Boolean
)

private fun buildSummaryText(title: String, unit: String, pageCount: Int,
                             entries: List<PageSummary>): String {
    val noted = entries.count { !it.note.isNullOrBlank() }
    val marked = entries.count { it.highlights + it.penStrokes > 0 }
    return buildString {
        appendLine("Study summary — $title")
        appendLine("$pageCount ${unit.lowercase()}s · $noted with notes · " +
            "$marked with highlights/annotations")
        appendLine("Highlights are ink marks on the page; the highlighted " +
            "text itself isn't extracted. Open a listed ${unit.lowercase()} to see them.")
        for (e in entries) {
            appendLine()
            append("$unit ${e.page + 1}")
            if (e.bookmarked) append("  ★ bookmarked")
            appendLine()
            e.note?.takeIf { it.isNotBlank() }?.let { appendLine("Note: ${it.trim()}") }
            val marks = mutableListOf<String>()
            if (e.highlights > 0) marks.add(
                "${e.highlights} highlight${if (e.highlights == 1) "" else "s"}")
            if (e.penStrokes > 0) marks.add(
                "${e.penStrokes} pen stroke${if (e.penStrokes == 1) "" else "s"}")
            if (marks.isNotEmpty()) appendLine("Marks: " + marks.joinToString(", "))
        }
    }.trimEnd()
}

private fun encodeStrokes(strokes: List<InkStroke>): String =
    strokes.joinToString(";") { s ->
        val head = (if (s.highlighter) "H" else "P") + "," + s.colorArgb + "," + s.widthFrac
        head + "," + s.points.joinToString(" ") { it.x.toString() + ":" + it.y.toString() }
    }

private fun decodeStrokes(raw: String?): List<InkStroke> {
    if (raw.isNullOrBlank()) return emptyList()
    return raw.split(';').mapNotNull { part ->
        val seg = part.split(',', limit = 4)
        if (seg.size < 4) return@mapNotNull null
        val pts = seg[3].split(' ').mapNotNull { p ->
            val xy = p.split(':')
            val x = xy.getOrNull(0)?.toFloatOrNull()
            val y = xy.getOrNull(1)?.toFloatOrNull()
            if (x == null || y == null) null else Offset(x, y)
        }
        if (pts.isEmpty()) null
        else InkStroke(seg[0] == "H", seg[1].toIntOrNull() ?: 0xFFE5484D.toInt(),
            seg[2].toFloatOrNull() ?: 0.006f, pts)
    }
}

private val PenPalette = listOf(
    0xFFE5484D.toInt(),   // red
    0xFFF5A623.toInt(),   // amber
    0xFF4CC2FF.toInt(),   // blue
    0xFF8FE388.toInt()    // green
)

/** Landscape + hidden system bars + keep-screen-on for presentation mode. */
private fun setPresentation(activity: Activity, on: Boolean) {
    activity.requestedOrientation = if (on)
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    if (on) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    if (Build.VERSION.SDK_INT >= 30) {
        val controller = activity.window.insetsController ?: return
        if (on) {
            controller.systemBarsBehavior =
                WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsets.Type.systemBars())
        } else controller.show(WindowInsets.Type.systemBars())
    } else {
        @Suppress("DEPRECATION")
        activity.window.decorView.systemUiVisibility = if (on)
            (View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
        else 0
    }
}

// ---------------------------------------------------------------------------
// Zoomable page box: pinch zoom + pan (transformable), double-tap toggle.
// Single-finger swipe still reaches the pager while scale == 1 (canPan gate).
// ---------------------------------------------------------------------------

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ZoomablePageBox(
    modifier: Modifier = Modifier,
    enabled: Boolean,
    isCurrent: Boolean,
    onZoomed: (Boolean) -> Unit,
    page: Int = -1,
    content: @Composable () -> Unit
) {
    var scale by remember(page) { mutableFloatStateOf(1f) }
    var offset by remember(page) { mutableStateOf(Offset.Zero) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var showZoomUi by remember(page) { mutableStateOf(false) }
    LaunchedEffect(scale, showZoomUi) {
        if (showZoomUi) {
            kotlinx.coroutines.delay(1600)
            showZoomUi = false
        }
    }
    fun clamp(o: Offset, s: Float): Offset {
        val maxX = boxSize.width * (s - 1f) / 2f
        val maxY = boxSize.height * (s - 1f) / 2f
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }
    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        val ns = (scale * zoomChange).coerceIn(1f, 5f)
        if (ns != scale) showZoomUi = true
        scale = ns
        offset = if (ns <= 1.01f) Offset.Zero else clamp(offset + panChange, ns)
    }
    LaunchedEffect(scale, isCurrent, page) {
        if (!isCurrent) {
            // Non-current pages always return unzoomed.
            if (scale != 1f) scale = 1f
            if (offset != Offset.Zero) offset = Offset.Zero
        } else onZoomed(scale > 1.01f)
    }
    Box(modifier
        .onSizeChanged { boxSize = it }
        .pointerInput(enabled, page) {
            if (enabled) detectTapGestures(onDoubleTap = { tap ->
                showZoomUi = true
                if (scale > 1.01f) {
                    scale = 1f; offset = Offset.Zero
                } else {
                    // Zoom toward the tapped point, not the
                    // page centre (Kindle/ReadEra behaviour).
                    scale = 2.5f
                    offset = clamp(Offset(
                        (boxSize.width / 2f - tap.x) * 1.5f,
                        (boxSize.height / 2f - tap.y) * 1.5f),
                        2.5f)
                }
            })
        }
        .transformable(transformState, canPan = { scale > 1.01f }, enabled = enabled)
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer(
            scaleX = scale, scaleY = scale,
            translationX = offset.x, translationY = offset.y)) { content() }
        if (enabled && isCurrent && showZoomUi) Row(
            Modifier.align(Alignment.BottomCenter)
                .padding(bottom = 12.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically) {
            TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                showZoomUi = true
                scale = (scale / 1.4f).coerceAtLeast(1f)
                if (scale <= 1.01f) offset = Offset.Zero
            }) { Text("−", color = Color.White, fontSize = 20.sp) }
            Text("${(scale * 100).toInt()}%",
                color = Color.White, fontSize = 12.sp)
            TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                showZoomUi = true
                scale = (scale * 1.4f).coerceAtMost(5f)
            }) { Text("+", color = Color.White, fontSize = 20.sp) }
        }
    }
}

// ---------------------------------------------------------------------------
// Annotation + laser overlay (drawn inside the page/slide box, so it zooms
// and pans together with the page; coordinates stay normalized).
// ---------------------------------------------------------------------------

@Composable
private fun AnnotationOverlay(
    page: Int,
    strokes: List<InkStroke>,
    tool: DocTool,
    penColorArgb: Int,
    laserPoints: List<LaserPoint>,
    laserNow: Long,
    onStrokes: (List<InkStroke>, Boolean) -> Unit,
    onLaser: (List<LaserPoint>) -> Unit
) {
    val curStrokes by rememberUpdatedState(strokes)
    val curLaser by rememberUpdatedState(laserPoints)
    val curOnStrokes by rememberUpdatedState(onStrokes)
    val curOnLaser by rememberUpdatedState(onLaser)
    // Synchronous working copy during a gesture: snapshot state writes are
    // readable immediately, unlike the parent list which updates on recompose.
    var working by remember(page) { mutableStateOf<List<InkStroke>?>(null) }
    fun base(): List<InkStroke> = working ?: curStrokes
    fun push(list: List<InkStroke>, persist: Boolean) {
        working = list
        curOnStrokes(list, persist)
    }

    fun norm(pos: Offset, size: IntSize) = Offset(
        (pos.x / max(1, size.width)).coerceIn(0f, 1f),
        (pos.y / max(1, size.height)).coerceIn(0f, 1f))

    fun eraseAt(p: Offset, persist: Boolean) {
        val kept = base().filter { s ->
            s.points.none { hypot(it.x - p.x, it.y - p.y) < 0.035f }
        }
        if (kept.size != base().size) push(kept, persist)
    }
    fun beginStroke(p: Offset) {
        val hl = tool == DocTool.HIGHLIGHT
        push(base() + InkStroke(hl, penColorArgb,
            if (hl) 0.045f else 0.006f, listOf(p)), false)
    }
    fun extendStroke(p: Offset) {
        val list = base()
        val last = list.lastOrNull() ?: return
        val prev = last.points.lastOrNull() ?: return
        if (hypot(p.x - prev.x, p.y - prev.y) < 0.0015f) return
        push(list.dropLast(1) + last.copy(points = last.points + p), false)
    }
    fun finishGesture() {
        working?.let { curOnStrokes(it, true) }
        working = null
    }

    Canvas(Modifier.fillMaxSize()
        .pointerInput(tool, page, penColorArgb) {
            if (tool == DocTool.NONE) return@pointerInput
            detectTapGestures { pos ->
                val p = norm(pos, size)
                when (tool) {
                    DocTool.PEN, DocTool.HIGHLIGHT -> {
                        beginStroke(p); finishGesture()
                    }
                    DocTool.ERASER -> { eraseAt(p, persist = false); finishGesture() }
                    DocTool.LASER -> curOnLaser(
                        (curLaser + LaserPoint(p, System.currentTimeMillis())).takeLast(120))
                    DocTool.NONE -> Unit
                }
            }
        }
        .pointerInput(tool, page, penColorArgb) {
            if (tool == DocTool.NONE) return@pointerInput
            detectDragGestures(
                onDragStart = { pos ->
                    val p = norm(pos, size)
                    when (tool) {
                        DocTool.PEN, DocTool.HIGHLIGHT -> beginStroke(p)
                        DocTool.ERASER -> eraseAt(p, persist = false)
                        DocTool.LASER -> curOnLaser(
                            listOf(LaserPoint(p, System.currentTimeMillis())))
                        DocTool.NONE -> Unit
                    }
                },
                onDragEnd = { finishGesture() },
                onDragCancel = { finishGesture() },
                onDrag = { change, _ ->
                    change.consume()
                    val p = norm(change.position, size)
                    when (tool) {
                        DocTool.PEN, DocTool.HIGHLIGHT -> extendStroke(p)
                        DocTool.ERASER -> eraseAt(p, persist = false)
                        DocTool.LASER -> curOnLaser(
                            (curLaser + LaserPoint(p, System.currentTimeMillis()))
                                .takeLast(120))
                        DocTool.NONE -> Unit
                    }
                })
        }
    ) {
        for (s in strokes) {
            val color = Color(s.colorArgb)
                .copy(alpha = if (s.highlighter) 0.35f else 0.95f)
            val widthPx = max(1.5f, s.widthFrac * size.width)
            if (s.points.size == 1) {
                val p = s.points[0]
                drawCircle(color, widthPx / 2f,
                    Offset(p.x * size.width, p.y * size.height))
            } else {
                val path = Path()
                s.points.forEachIndexed { i, p ->
                    val x = p.x * size.width; val y = p.y * size.height
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, color, style = Stroke(
                    width = widthPx,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    join = androidx.compose.ui.graphics.StrokeJoin.Round))
            }
        }
        // Laser trail: fading red segments + bright head dot.
        if (laserPoints.isNotEmpty()) {
            val headR = max(5f, size.minDimension * 0.016f)
            for (i in 1 until laserPoints.size) {
                val a = laserPoints[i - 1]; val b = laserPoints[i]
                val age = (laserNow - b.time).coerceAtLeast(0)
                val alpha = (1f - age / 700f).coerceIn(0f, 1f) * 0.75f
                if (alpha <= 0f) continue
                drawLine(Color(0xFFFF2D2D).copy(alpha = alpha),
                    Offset(a.pos.x * size.width, a.pos.y * size.height),
                    Offset(b.pos.x * size.width, b.pos.y * size.height),
                    strokeWidth = headR * 0.9f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
            val head = laserPoints.last()
            val headAge = (laserNow - head.time).coerceAtLeast(0)
            val headAlpha = (1f - headAge / 700f).coerceIn(0f, 1f)
            if (headAlpha > 0f) {
                val c = Offset(head.pos.x * size.width, head.pos.y * size.height)
                drawCircle(Color(0xFFFF2D2D).copy(alpha = headAlpha * 0.35f),
                    headR * 2.1f, c)
                drawCircle(Color(0xFFFF2D2D).copy(alpha = headAlpha), headR, c)
                drawCircle(Color.White.copy(alpha = headAlpha * 0.85f),
                    headR * 0.38f, c)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Reader chrome shared by PDF + PPTX: pager, top bar, study toolbar,
// jump slider, thumbnails grid, bookmarks, notes, night, presentation mode.
// ---------------------------------------------------------------------------

@Composable
private fun ToolButton(icon: ImageVector, label: String, selected: Boolean,
                       tint: Color? = null, onClick: () -> Unit) {
    IconButton(onClick = onClick,
        modifier = Modifier.size(48.dp)
            .clip(CircleShape)
            .background(if (selected) Amber.copy(alpha = 0.22f) else Color.Transparent)) {
        Icon(icon, label, modifier = Modifier.size(20.dp),
            tint = tint ?: if (selected) Amber else TextMuted)
    }
}

/** Labelled row in the reader's More sheet: secondary tools
 *  live here with words, not as a second row of mystery
 *  icons crowding the page (v2.7.2). */
@Composable
private fun MoreRow(icon: ImageVector, label: String,
                    state: String = "", selected: Boolean = false,
                    onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
        .sebModePress(onClick)
        .padding(horizontal = 10.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, modifier = Modifier.size(20.dp),
            tint = if (selected) Amber else TextMuted)
        Spacer(Modifier.width(12.dp))
        Text(label, color = TextMain, fontSize = 15.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        if (state.isNotBlank()) {
            Spacer(Modifier.width(8.dp))
            Text(state, color = Amber, fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 110.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderChrome(
    title: String,
    kindLabel: String,               // e.g. "PDF · Page" / "PPTX · Slide"
    docKey: String,
    pageCount: Int,
    initialPage: Int,
    thumbAspect: Float,
    onBack: () -> Unit,
    thumbContent: @Composable (Int) -> Unit,
    searchPages: ((String) -> List<Int>)? = null,
    showFitModes: Boolean = false,
    // PDF books turn with the real page curl (same physics
    // as the text reader); slides keep the pager. [rtl]
    // mirrors the turn for Arabic books.
    bookCurl: Boolean = false,
    rtl: Boolean = false,
    pageContent: @Composable (
        page: Int, night: Boolean, isCurrent: Boolean,
        zoomEnabled: Boolean, onZoomed: (Boolean) -> Unit,
        fit: Int,
        overlay: @Composable () -> Unit) -> Unit
) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences(DOC_PREFS, Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(
        initialPage = initialPage.coerceIn(0, (pageCount - 1).coerceAtLeast(0)),
        pageCount = { pageCount })
    var curlPage by remember(docKey) { mutableIntStateOf(
        initialPage.coerceIn(0, (pageCount - 1).coerceAtLeast(0))) }
    val page = if (bookCurl) curlPage else pager.currentPage
    // Page-fold state (mirrors EpubReader): dragP follows the
    // finger directly; the Animatable settles/commits.
    val curlAnim = remember {
        androidx.compose.animation.core.Animatable(0f) }
    var dragP by remember { mutableFloatStateOf(-1f) }
    var curlDir by remember { mutableIntStateOf(1) }
    var curling by remember { mutableStateOf(false) }
    var grabY by remember { mutableFloatStateOf(0.7f) }
    var curlJob by remember {
        mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var showMore by remember { mutableStateOf(false) }
    // ONE pencil, at the top, with a small pop of tools
    // (v2.7.8: pencil lived top AND bottom and both opened
    // the full More sheet). Bottom pencil removed; the
    // More sheet keeps document tools only.
    var showPencilPop by remember { mutableStateOf(false) }
    var fitHint by remember { mutableStateOf("") }

    var tool by remember { mutableStateOf(DocTool.NONE) }
    var penColor by remember { mutableIntStateOf(PenPalette[0]) }
    var presenting by remember { mutableStateOf(false) }
    var showGrid by remember { mutableStateOf(false) }
    var showNotes by remember { mutableStateOf(false) }
    var showSummary by remember { mutableStateOf(false) }
    // Immersive chrome (v2.7.1): bars overlay the page and
    // auto-hide; tap centre toggles. No floating pencil FAB
    // over the page — the one pencil is in the top bar and
    // pops its tools down from there.
    var chromeVisible by remember { mutableStateOf(true) }
    LaunchedEffect(chromeVisible, tool, showPencilPop) {
        if (!chromeVisible) showPencilPop = false
        if (chromeVisible && tool == DocTool.NONE &&
            !showPencilPop) {
            delay(3200); chromeVisible = false
        }
    }
    // PDF fit: 0 = whole page, 1 = fill width (scroll),
    // 2 = fill width with white margins cropped (Librera-
    // style intelligent whitespace trimming). Per document.
    var fit by remember(docKey) { mutableIntStateOf(
        prefs.getInt("fit2:$docKey", 2).coerceIn(0, 2)) }
    var warm by remember { mutableFloatStateOf(
        prefs.getFloat("doc_warm", 0f).coerceIn(0f, 1f)) }
    var autoTurn by remember { mutableStateOf(false) }
    var counterVisible by remember { mutableStateOf(true) }
    // Counter shows on page change AND on entering presentation.
    LaunchedEffect(page, presenting) {
        counterVisible = true; delay(3000); counterVisible = false
    }
    var showClearConfirm by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var zoomedCurrent by remember { mutableStateOf(false) }
    var sliderValue by remember { mutableFloatStateOf(page.toFloat()) }
    var noteVersion by remember { mutableIntStateOf(0) }
    var night by remember(docKey) {
        mutableStateOf(prefs.getBoolean("night:$docKey", false))
    }
    var bookmarks by remember(docKey) {
        mutableStateOf(
            (prefs.getString("bookmarks:$docKey", "") ?: "")
                .split(',').mapNotNull { it.toIntOrNull() }.toSet())
    }
    val strokesByPage = remember(docKey) { mutableStateMapOf<Int, List<InkStroke>>() }
    var laserPoints by remember { mutableStateOf<List<LaserPoint>>(emptyList()) }
    var laserNow by remember { mutableLongStateOf(0L) }

    fun noteKey(p: Int) = "note:$docKey:$p"
    fun strokesKey(p: Int) = "strokes:$docKey:$p"
    fun persistStrokes(p: Int, list: List<InkStroke>) {
        val e = prefs.edit()
        if (list.isEmpty()) e.remove(strokesKey(p))
        else e.putString(strokesKey(p), encodeStrokes(list))
        e.apply()
    }
    fun settleBack(fromP: Float) {
        curlJob?.cancel()
        curlJob = scope.launch {
            curlAnim.snapTo(fromP.coerceIn(0f, 1f)); dragP = -1f
            curling = true
            curlAnim.animateTo(0f,
                androidx.compose.animation.core.spring(
                    dampingRatio = 0.9f, stiffness = 300f))
            curlAnim.snapTo(0f); curling = false
        }
    }
    fun commitFlip(fromP: Float, dir: Int) {
        val target = page + dir
        if (target !in 0 until pageCount) {
            settleBack(fromP); return }
        curlJob?.cancel()
        curlJob = scope.launch {
            curlAnim.snapTo(fromP.coerceIn(0f, 1f)); dragP = -1f
            curling = true
            curlAnim.animateTo(1f, tween(
                readerSettleMs(fromP, Motion.fadeOnly),
                easing = androidx.compose.animation.core
                    .FastOutSlowInEasing))
            curlPage = target
            curlAnim.snapTo(0f); curling = false
        }
    }
    fun flipTo(dir: Int, atY: Float = 0.7f) {
        if (!bookCurl || curling || dragP >= 0f) return
        val target = page + dir
        if (target !in 0 until pageCount) return
        curlDir = dir; grabY = atY; curling = true
        curlJob?.cancel()
        curlJob = scope.launch {
            curlAnim.snapTo(0f)
            curlAnim.animateTo(1f, tween(
                readerSettleMs(0f, Motion.fadeOnly),
                easing = androidx.compose.animation.core
                    .FastOutSlowInEasing))
            curlPage = target
            curlAnim.snapTo(0f); curling = false
        }
    }
    fun jumpTo(target: Int) {
        val t = target.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        if (bookCurl) {
            when {
                t == page -> Unit
                t == page + 1 -> flipTo(1)
                t == page - 1 -> flipTo(-1)
                else -> {
                    // Far jump (slider/grid/search): land
                    // directly, no fake flip across the book.
                    curlJob?.cancel(); dragP = -1f
                    curling = false; curlPage = t
                    scope.launch { curlAnim.snapTo(0f) }
                }
            }
            return
        }
        scope.launch {
            if (abs(t - pager.currentPage) > 3) pager.scrollToPage(t)
            else pager.animateScrollToPage(t)
        }
    }
    fun cycleFit() {
        fit = (fit + 1) % 3
        prefs.edit().putInt("fit2:$docKey", fit).apply()
        fitHint = when (fit) {
            0 -> "Whole page"
            1 -> "Fill width"
            else -> "Margins cropped — text fills the page"
        }
    }
    fun toggleBookmark() {
        bookmarks = if (page in bookmarks) bookmarks - page else bookmarks + page
        prefs.edit().putString("bookmarks:$docKey",
            bookmarks.sorted().joinToString(",")).apply()
    }
    fun toggleTool(t: DocTool) { tool = if (tool == t) DocTool.NONE else t }
    // Hands-free auto page-turn (Moon+ auto-scroll analogue
    // for fixed-layout pages): 25s a page, stops at the end.
    LaunchedEffect(autoTurn, page) {
        if (autoTurn && page < pageCount - 1) {
            delay(25_000); jumpTo(page + 1)
        } else if (autoTurn) autoTurn = false
    }

    // Resume position + lazy-load this page's annotations.
    LaunchedEffect(page) {
        prefs.edit().putInt("resume:$docKey", page).apply()
        // Slider + annotations load immediately; only the achievements
        // credit waits (page must actually be on screen ~1.5s).
        sliderValue = page.toFloat()
        if (!strokesByPage.containsKey(page)) {
            strokesByPage[page] = decodeStrokes(prefs.getString(strokesKey(page), null))
        }
        Achievements.ensureSeeded(ctx)
        delay(1500)
        Achievements.recordRead(ctx, docKey, page,
            slide = kindLabel.contains("Slide"))
    }
    // Laser fade ticker (only while a trail exists).
    LaunchedEffect(laserPoints.isNotEmpty()) {
        while (laserPoints.isNotEmpty()) {
            laserNow = System.currentTimeMillis()
            val cutoff = laserNow - 750
            val kept = laserPoints.filter { it.time >= cutoff }
            if (kept.size != laserPoints.size) laserPoints = kept
            delay(50)
        }
    }
    // Presentation mode: landscape fullscreen; laser is the default tool.
    DisposableEffect(presenting) {
        val activity = ctx.findActivity()
        if (activity != null) setPresentation(activity, presenting)
        if (presenting) tool = DocTool.LASER
        else if (tool == DocTool.LASER) tool = DocTool.NONE
        onDispose { if (presenting && activity != null) setPresentation(activity, false) }
    }
    BackHandler(enabled = presenting) { presenting = false }

    val hasNote = remember(page, noteVersion, showNotes) {
        prefs.contains(noteKey(page))
    }
    val currentStrokes = strokesByPage[page] ?: emptyList()

    // Elegant desk behind the page (never flat black bars):
    // warm dark gradient, page shadow does the rest.
    Box(Modifier.fillMaxSize().background(
        androidx.compose.ui.graphics.Brush.verticalGradient(
            listOf(Color(0xFF241B12), Color(0xFF14100B),
                Color(0xFF1D150E))))
        // Observe-only centre tap toggles chrome; never
        // consumes, so pager swipes / annotation strokes /
        // pinch zoom all keep working underneath.
        .pointerInput(tool) {
            awaitPointerEventScope {
                while (true) {
                    val down = awaitPointerEvent(
                        androidx.compose.ui.input.pointer
                            .PointerEventPass.Initial)
                    val change = down.changes.firstOrNull()
                        ?: continue
                    if (!change.pressed) continue
                    val startPos = change.position
                    val startTime = change.uptimeMillis
                    var moved = false
                    var up = false
                    while (!up) {
                        val ev = awaitPointerEvent(
                            androidx.compose.ui.input.pointer
                                .PointerEventPass.Initial)
                        val c = ev.changes.firstOrNull()
                            ?: break
                        if ((c.position - startPos)
                                .getDistance() > 24f)
                            moved = true
                        if (!c.pressed) {
                            up = true
                            if (!moved &&
                                c.uptimeMillis - startTime < 350 &&
                                tool == DocTool.NONE &&
                                !presenting &&
                                startPos.y in size.height * 0.18f..
                                    size.height * 0.82f) {
                                val xFrac = startPos.x / size.width
                                val yFrac = startPos.y / size.height
                                when {
                                    // Edge tap turns the page
                                    // (left = next in Arabic
                                    // books); fit 0 keeps the
                                    // edges for double-tap zoom.
                                    bookCurl &&
                                        xFrac < 0.18f ->
                                        flipTo(if (rtl) 1 else -1,
                                            yFrac)
                                    bookCurl &&
                                        xFrac > 0.82f ->
                                        flipTo(if (rtl) -1 else 1,
                                            yFrac)
                                    xFrac in 0.30f..0.70f ->
                                        chromeVisible =
                                            !chromeVisible
                                }
                            }
                        }
                    }
                }
            }
        }) {
        @Composable
        fun PageLayer(pg: Int, isCurrent: Boolean) {
            LaunchedEffect(pg) {
                if (!strokesByPage.containsKey(pg)) {
                    strokesByPage[pg] =
                        decodeStrokes(prefs.getString(
                            strokesKey(pg), null))
                }
            }
            pageContent(pg, night, isCurrent,
                tool == DocTool.NONE && isCurrent,
                { z -> if (pg == page) zoomedCurrent = z },
                fit) {
                AnnotationOverlay(
                    page = pg,
                    strokes = strokesByPage[pg] ?: emptyList(),
                    tool = if (isCurrent) tool else DocTool.NONE,
                    penColorArgb = penColor,
                    laserPoints = if (isCurrent) laserPoints
                        else emptyList(),
                    laserNow = laserNow,
                    onStrokes = { list, persist ->
                        strokesByPage[pg] = list
                        if (persist) persistStrokes(pg, list)
                    },
                    onLaser = { laserPoints = it })
            }
        }
        if (bookCurl) {
            // Real page turn: drag anywhere horizontally and
            // the fold forms at the finger and follows it
            // (shared physics with the text reader); release
            // commits or settles home, never backward.
            // Vertical drags still scroll a tall page, pinch
            // still zooms (zoomed state gates this detector),
            // annotation tools gate it too.
            val neighborIdx = (page + curlDir)
                .coerceIn(0, (pageCount - 1).coerceAtLeast(0))
            val displayP = if (dragP >= 0f) dragP
                else curlAnim.value
            val paperBg = if (night) Color(0xFF141210)
                else Color(0xFFFBF7EE)
            Box(Modifier.fillMaxSize()
                .pointerInput(tool, zoomedCurrent, presenting,
                    page, pageCount, rtl) {
                    if (tool != DocTool.NONE || zoomedCurrent ||
                        presenting || pageCount < 2)
                        return@pointerInput
                    var totalX = 0f
                    var lockedDir = 0
                    var baseP = 0f
                    var velX = 0f
                    var lastX = 0f
                    var lastT = 0L
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            totalX = 0f; velX = 0f
                            lastX = offset.x; lastT = 0L
                            // Grabbing mid-turn catches the
                            // page where it is.
                            baseP = if (dragP >= 0f) dragP
                                else curlAnim.value
                            lockedDir = if (baseP > 0.01f)
                                curlDir else 0
                            curlJob?.cancel(); curling = false
                            grabY = (offset.y / size.height)
                                .coerceIn(0.08f, 0.94f)
                        },
                        onDragEnd = {
                            val pp = if (dragP >= 0f) dragP else 0f
                            val dir = lockedDir
                            if (dir == 0 || pp <= 0f) dragP = -1f
                            else {
                                val velDir = if ((dir > 0) xor rtl)
                                    -velX else velX
                                if (readerShouldCommit(pp, velDir,
                                        dir))
                                    commitFlip(pp, dir)
                                else settleBack(pp)
                            }
                        },
                        onDragCancel = {
                            val pp = if (dragP >= 0f) dragP else 0f
                            if (pp > 0f) settleBack(pp)
                            else dragP = -1f
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            totalX += dragAmount
                            val now = change.uptimeMillis
                            if (lastT > 0L && now > lastT) {
                                val v = (change.position.x - lastX) /
                                    (now - lastT) * 1000f
                                velX = velX * 0.6f + v * 0.4f
                            }
                            lastX = change.position.x; lastT = now
                            // Direction locks for the whole
                            // drag: dragging back only unfolds
                            // the same page.
                            if (lockedDir == 0 &&
                                abs(totalX) > 24f)
                                lockedDir = if ((totalX < 0) xor
                                    rtl) 1 else -1
                            val dir = lockedDir
                            if (dir != 0) {
                                curlDir = dir
                                grabY += ((change.position.y /
                                    size.height).coerceIn(
                                        0.08f, 0.94f) - grabY) *
                                    0.35f
                                val disp = if ((dir > 0) xor rtl)
                                    -totalX else totalX
                                dragP = if (page + dir in
                                    0 until pageCount)
                                    readerDragProgress(disp,
                                        size.width.toFloat(), dir,
                                        baseP)
                                    else 0f
                            }
                        })
                }) {
                if (curlDir >= 0) CurlBox(
                    t = displayP, dir = 1, bg = paperBg,
                    grabY = grabY, rtl = rtl,
                    neighbor = { PageLayer(neighborIdx, false) },
                    current = { PageLayer(page, true) })
                else CurlBox(
                    // Previous page settles into place from
                    // the binding side, never flipped backward.
                    t = 1f - displayP, dir = -1, bg = paperBg,
                    grabY = grabY, rtl = rtl,
                    neighbor = { PageLayer(page, true) },
                    current = { PageLayer(neighborIdx, false) })
            }
        } else {
            HorizontalPager(
                state = pager,
                userScrollEnabled = tool == DocTool.NONE &&
                    !zoomedCurrent,
                modifier = Modifier.fillMaxSize()
            ) { pg -> PageLayer(pg, pg == page) }
        }
        if (warm > 0f) Box(Modifier.fillMaxSize()
            .background(Color(0xFFFF9A3C)
                .copy(alpha = warm * 0.16f)))
        // Bookmark ribbon on the page's top fore-edge.
        if (page in bookmarks) BookmarkRibbon(
            Modifier.align(if (rtl) Alignment.TopStart
                else Alignment.TopEnd)
                .padding(horizontal = 20.dp))
        // Prev/next tap zones while presenting or annotating
        // (pager swipe is disabled then).
        if (presenting || tool != DocTool.NONE) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(52.dp).fillMaxHeight()
                    .sebModePress { jumpTo(page - 1) },
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.ChevronLeft, "Previous page",
                        tint = TextMain.copy(alpha = 0.95f),
                        modifier = Modifier.size(26.dp))
                }
                Spacer(Modifier.weight(1f))
                Box(Modifier.width(52.dp).fillMaxHeight()
                    .sebModePress { jumpTo(page + 1) },
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.ChevronRight, "Next page",
                        tint = TextMain.copy(alpha = 0.95f),
                        modifier = Modifier.size(26.dp))
                }
            }
        }
        // Page counter pill: brief, on page change, then gone.
        AnimatedVisibility(visible = counterVisible &&
                !chromeVisible,
            enter = fadeIn(tween(200)), exit = fadeOut(tween(400)),
            modifier = Modifier.align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 18.dp)) {
            Box(Modifier.clip(RoundedCornerShape(50))
                .background(Card.copy(alpha = 0.88f))
                .border(1.dp, GoldBorder, RoundedCornerShape(50))
                .padding(horizontal = 12.dp, vertical = 4.dp)) {
                Text("${page + 1} / $pageCount" +
                    if (pageCount > 0)
                        " · ${(page + 1) * 100 / pageCount}%"
                    else "",
                    color = TextMuted, fontSize = 12.sp)
            }
        }
        // Immersive chrome (v2.7.2): two slim floating pills
        // over the page, slide+fade in/out, auto-hide. ONE
        // row of primary tools; everything else is labelled
        // in the More sheet. No solid bars, no icon wall.
        AnimatedVisibility(visible = chromeVisible && !presenting,
            enter = slideInVertically(tween(Motion.screenMs)) { -it } +
                fadeIn(tween(Motion.screenMs)),
            exit = slideOutVertically(tween(Motion.screenMs)) { -it } +
                fadeOut(tween(Motion.screenMs)),
            modifier = Modifier.align(Alignment.TopCenter)
                .statusBarsPadding()) {
            Row(Modifier.fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Card.copy(alpha = 0.94f))
                .border(1.dp, GoldBorder, RoundedCornerShape(18.dp))
                .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack,
                    modifier = Modifier.size(40.dp)) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack,
                        "Back", tint = TextMain,
                        modifier = Modifier.size(21.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(title, color = TextMain, fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text("$kindLabel ${page + 1} of $pageCount" +
                        if (page in bookmarks) "  ·  Bookmarked"
                        else "",
                        color = Amber, fontSize = 12.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
                if (hasNote) Icon(Icons.Outlined.NoteAlt, "Has note",
                    tint = Amber, modifier = Modifier.size(17.dp))
                IconButton(onClick = { toggleBookmark() },
                    modifier = Modifier.size(40.dp)) {
                    Icon(if (page in bookmarks)
                        Icons.Outlined.Bookmark
                        else Icons.Outlined.BookmarkBorder,
                        "Bookmark",
                        tint = if (page in bookmarks) Amber
                            else TextMuted,
                        modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = {
                        showPencilPop = !showPencilPop },
                    modifier = Modifier.size(40.dp)
                        .clip(CircleShape)
                        .background(if (tool != DocTool.NONE ||
                            showPencilPop)
                            Amber.copy(alpha = 0.22f)
                            else Color.Transparent)) {
                    Icon(Icons.Outlined.Edit, "Pencil tools",
                        tint = Amber, modifier = Modifier.size(20.dp))
                }
                // No second MoreVert here: the bottom row owns the
                // one More button (two identical buttons, one bar
                // each, read as a duplicate).
            }
        }
        // Pencil pop: small labelled tool card dropping from
        // the top pencil — pen/highlight/eraser/laser/notes,
        // undo/clear when marks exist, Done while annotating.
        // Opaque, clipped expand (no ghost over the page).
        AnimatedVisibility(
            visible = showPencilPop && chromeVisible &&
                !presenting,
            enter = androidx.compose.animation
                .expandVertically(tween(Motion.ms(200)),
                    expandFrom = Alignment.Top) +
                fadeIn(tween(Motion.ms(160))),
            exit = androidx.compose.animation
                .shrinkVertically(tween(Motion.ms(160)),
                    shrinkTowards = Alignment.Top) +
                fadeOut(tween(Motion.ms(120))),
            modifier = Modifier.align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 62.dp, end = 12.dp)) {
            Column(Modifier.width(224.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Card.copy(alpha = 0.97f))
                .border(1.dp, GoldBorder,
                    RoundedCornerShape(16.dp))
                .padding(6.dp)) {
                MoreRow(Icons.Outlined.Edit, "Pen",
                    selected = tool == DocTool.PEN) {
                    showPencilPop = false
                    toggleTool(DocTool.PEN) }
                MoreRow(Icons.Outlined.Highlight, "Highlight",
                    selected = tool == DocTool.HIGHLIGHT) {
                    showPencilPop = false
                    toggleTool(DocTool.HIGHLIGHT) }
                MoreRow(Icons.Outlined.CleaningServices,
                    "Eraser",
                    selected = tool == DocTool.ERASER) {
                    showPencilPop = false
                    toggleTool(DocTool.ERASER) }
                MoreRow(Icons.Outlined.MyLocation, "Laser",
                    selected = tool == DocTool.LASER) {
                    showPencilPop = false
                    toggleTool(DocTool.LASER) }
                MoreRow(Icons.Outlined.NoteAlt, "Page notes",
                    state = if (hasNote) "Has note" else "") {
                    showPencilPop = false; showNotes = true }
                if (currentStrokes.isNotEmpty()) {
                    Box(Modifier.fillMaxWidth()
                        .padding(horizontal = 10.dp,
                            vertical = 4.dp)
                        .height(1.dp)
                        .background(GoldBorder
                            .copy(alpha = 0.5f)))
                    MoreRow(Icons.AutoMirrored.Outlined.Undo,
                        "Undo last stroke") {
                        val kept = currentStrokes.dropLast(1)
                        strokesByPage[page] = kept
                        persistStrokes(page, kept) }
                    MoreRow(Icons.Outlined.Delete,
                        "Clear marks on this page") {
                        showPencilPop = false
                        showClearConfirm = true }
                }
                if (tool != DocTool.NONE) {
                    Box(Modifier.fillMaxWidth()
                        .padding(horizontal = 10.dp,
                            vertical = 4.dp)
                        .height(1.dp)
                        .background(GoldBorder
                            .copy(alpha = 0.5f)))
                    MoreRow(Icons.Outlined.Check,
                        "Done annotating", selected = true) {
                        showPencilPop = false
                        tool = DocTool.NONE }
                }
            }
        }
        // Transient fit label (replaces the permanent caption
        // row that cluttered the old toolbar).
        LaunchedEffect(fitHint) {
            if (fitHint.isNotBlank()) {
                delay(1600); fitHint = "" }
        }
        AnimatedVisibility(visible = fitHint.isNotBlank(),
            enter = fadeIn(tween(180)), exit = fadeOut(tween(300)),
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(bottom = 124.dp)) {
            Box(Modifier.clip(RoundedCornerShape(50))
                .background(Card.copy(alpha = 0.92f))
                .border(1.dp, GoldBorder, RoundedCornerShape(50))
                .padding(horizontal = 14.dp, vertical = 6.dp)) {
                Text(fitHint, color = TextMain, fontSize = 12.sp)
            }
        }
        AnimatedVisibility(visible = chromeVisible,
            enter = slideInVertically(tween(Motion.screenMs)) { it } +
                fadeIn(tween(Motion.screenMs)),
            exit = slideOutVertically(tween(Motion.screenMs)) { it } +
                fadeOut(tween(Motion.screenMs)),
            modifier = Modifier.align(Alignment.BottomCenter)
                .navigationBarsPadding()) {
            Column(Modifier.fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Card.copy(alpha = 0.94f))
                .border(1.dp, GoldBorder, RoundedCornerShape(20.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp)) {
                if (pageCount > 1 && !presenting) {
                    Row(Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("${sliderValue.roundToInt() + 1}",
                            color = Amber, fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier.widthIn(min = 30.dp),
                            textAlign = TextAlign.Center)
                        SebSlider(value = sliderValue,
                            onValueChange = { sliderValue = it },
                            onValueChangeFinished = {
                                jumpTo(sliderValue.roundToInt()) },
                            valueRange = 0f..(pageCount - 1).toFloat(),
                            modifier = Modifier.weight(1f))
                        Text("$pageCount", color = TextMuted,
                            fontSize = 12.sp, maxLines = 1,
                            modifier = Modifier.widthIn(min = 30.dp),
                            textAlign = TextAlign.Center)
                    }
                }
                if (tool == DocTool.PEN ||
                    tool == DocTool.HIGHLIGHT) {
                    Row(Modifier.padding(bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        PenPalette.forEach { c ->
                            Box(Modifier.size(36.dp)
                                .clip(CircleShape)
                                .sebModePress { penColor = c },
                                contentAlignment = Alignment.Center) {
                                Box(Modifier.size(24.dp)
                                    .clip(CircleShape)
                                    .background(Color(c))
                                    .border(if (penColor == c) 2.dp
                                        else 0.dp,
                                        if (penColor == c) TextMain
                                        else Color.Transparent,
                                        CircleShape))
                            }
                            Spacer(Modifier.width(4.dp))
                        }
                        Spacer(Modifier.weight(1f))
                        if (currentStrokes.isNotEmpty()) {
                            ToolButton(
                                Icons.AutoMirrored.Outlined.Undo,
                                "Undo last stroke", false) {
                                val kept = currentStrokes.dropLast(1)
                                strokesByPage[page] = kept
                                persistStrokes(page, kept) }
                            ToolButton(Icons.Outlined.Delete,
                                "Clear annotations", false) {
                                showClearConfirm = true }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement =
                        Arrangement.SpaceEvenly) {
                    if (tool == DocTool.NONE) {
                        ToolButton(Icons.Outlined.GridView,
                            "All pages", false) { showGrid = true }
                        if (showFitModes) ToolButton(
                            Icons.Outlined.FitScreen,
                            when (fit) {
                                0 -> "Fit: whole page"
                                1 -> "Fit: fill width"
                                else -> "Fit: crop margins"
                            }, fit != 0) { cycleFit() }
                        else if (searchPages != null) ToolButton(
                            Icons.Outlined.Search, "Search",
                            false) { showSearch = true }
                        ToolButton(
                            if (night) Icons.Outlined.LightMode
                            else Icons.Outlined.DarkMode,
                            "Night mode", night) {
                            night = !night
                            prefs.edit()
                                .putBoolean("night:$docKey", night)
                                .apply() }
                        // No bottom pencil: the one pencil is
                        // at the top (pop tools). This row is
                        // pages / fit-or-search / night / more.
                        ToolButton(Icons.Outlined.MoreVert,
                            "More tools", false) { showMore = true }
                    } else {
                        // Annotating: the palette replaces the
                        // primary row — contextual, one row.
                        ToolButton(Icons.Outlined.PanTool,
                            "Touch / scroll", false) {
                            tool = DocTool.NONE }
                        // Pen switching lives in the top
                        // pencil pop; colours stay below.
                        ToolButton(Icons.Outlined.Highlight,
                            "Highlighter",
                            tool == DocTool.HIGHLIGHT) {
                            toggleTool(DocTool.HIGHLIGHT) }
                        ToolButton(Icons.Outlined.CleaningServices,
                            "Eraser", tool == DocTool.ERASER) {
                            toggleTool(DocTool.ERASER) }
                        ToolButton(Icons.Outlined.MyLocation,
                            "Laser pointer",
                            tool == DocTool.LASER) {
                            toggleTool(DocTool.LASER) }
                        ToolButton(Icons.Outlined.Check,
                            "Done annotating", false,
                            tint = Amber) { tool = DocTool.NONE }
                    }
                }
            }
        }
        // More sheet: every secondary tool, labelled.
        if (showMore) {
            ModalBottomSheet(onDismissRequest = { showMore = false },
                containerColor = Card) {
                Column(Modifier.padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp)) {
                    Text("Reader tools", color = TextMain,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(
                            start = 10.dp, bottom = 6.dp))
                    if (showFitModes) MoreRow(
                        Icons.Outlined.FitScreen, "Page fit",
                        state = when (fit) {
                            0 -> "Whole page"
                            1 -> "Fill width"
                            else -> "Crop margins"
                        }) { cycleFit() }
                    // Pen/highlight/eraser/laser/notes live
                    // in the top pencil pop only — not here.
                    if (searchPages != null) MoreRow(
                        Icons.Outlined.Search, "Search in document") {
                        showMore = false; showSearch = true }
                    MoreRow(Icons.Outlined.WbSunny, "Warm filter",
                        state = if (warm <= 0f) "Off"
                            else "${(warm * 100).toInt()}%",
                        selected = warm > 0f) {
                        warm = when {
                            warm <= 0f -> 0.5f
                            warm < 0.9f -> 1f
                            else -> 0f
                        }
                        prefs.edit().putFloat("doc_warm", warm)
                            .apply() }
                    MoreRow(
                        if (presenting)
                            Icons.Outlined.FullscreenExit
                        else Icons.Outlined.Slideshow,
                        if (presenting) "Exit presentation"
                        else "Present") {
                        showMore = false
                        presenting = !presenting
                        chromeVisible = true }
                    MoreRow(Icons.Outlined.PlayCircleOutline,
                        "Auto page-turn (25s)",
                        state = if (autoTurn) "On" else "Off",
                        selected = autoTurn) {
                        showMore = false
                        autoTurn = !autoTurn
                        if (autoTurn) chromeVisible = false }
                    MoreRow(Icons.Outlined.Summarize,
                        "Study summary") {
                        showMore = false; showSummary = true }
                    // Undo/clear live in the pencil pop and the
                    // palette row; a third copy here was duplicate.
                }
            }
        }
        if (showClearConfirm) {
            AlertDialog(
                onDismissRequest = { showClearConfirm = false },
                containerColor = Card,
                title = { Text("Clear annotations?", color = TextMain) },
                text = { Text("All pen and highlighter marks on this " +
                    "page will be removed. This cannot be undone.",
                    color = TextMuted) },
                confirmButton = {
                    TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                        showClearConfirm = false
                        strokesByPage[page] = emptyList()
                        persistStrokes(page, emptyList())
                    }) { Text("Clear all", color = Amber) }
                },
                dismissButton = {
                    TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { showClearConfirm = false }) {
                        Text("Cancel", color = TextMuted)
                    }
                })
        }

        // ---- Search in document (text-bearing formats) ----
        if (showSearch && searchPages != null) {
            var query by remember { mutableStateOf("") }
            val results = remember(query) {
                if (query.isBlank()) emptyList() else searchPages(query.trim()) }
            ModalBottomSheet(onDismissRequest = { showSearch = false },
                containerColor = Card) {
                Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                    Text("Search in document", color = TextMain, fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(value = query, onValueChange = { query = it },
                        placeholder = { Text("Type to search…", color = TextMuted) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = TextMain, unfocusedTextColor = TextMain,
                            focusedBorderColor = Amber,
                            unfocusedBorderColor = TextMuted.copy(alpha = 0.5f),
                            cursorColor = Amber),
                        modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(10.dp))
                    if (query.isNotBlank()) Text(
                        if (results.isEmpty()) "No matches."
                        else "${results.size} matching ${kindLabel.substringAfterLast(' ').lowercase()}s — tap to jump.",
                        color = TextMuted, fontSize = 13.sp)
                    Column(Modifier.heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())) {
                        results.forEach { p ->
                            Text("${kindLabel.substringAfterLast(' ')} ${p + 1}",
                                color = Amber, fontSize = 15.sp,
                                modifier = Modifier.fillMaxWidth()
                                    .clickable { showSearch = false; jumpTo(p) }
                                    .padding(vertical = 10.dp))
                        }
                    }
                }
            }
        }

        // ---- Thumbnails / bookmarks grid sheet ----
        if (showGrid) {
            val notedPages = remember(showGrid, noteVersion) {
                if (pageCount > 1000) emptySet()
                else (0 until pageCount).filter { prefs.contains(noteKey(it)) }.toSet()
            }
            ModalBottomSheet(onDismissRequest = { showGrid = false },
                containerColor = Card) {
                Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Pages", color = TextMain, fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.weight(1f))
                        TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                            showGrid = false; showSummary = true
                        }) {
                            Icon(Icons.Outlined.Summarize, null, tint = Amber,
                                modifier = Modifier.size(16.dp))
                            Text("  Summary", color = Amber, fontSize = 13.sp)
                        }
                        Text("$pageCount total", color = TextMuted, fontSize = 13.sp)
                    }
                    if (bookmarks.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        SebChipFlow {
                            Icon(Icons.Outlined.Bookmark, null, tint = Amber,
                                modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            bookmarks.sorted().forEach { b ->
                                Box(Modifier.clip(RoundedCornerShape(50))
                                    .background(Amber.copy(alpha = 0.18f))
                                    .clickable { showGrid = false; jumpTo(b) }
                                    .padding(horizontal = 12.dp, vertical = 5.dp)) {
                                    Text("${b + 1}", color = Amber, fontSize = 13.sp)
                                }
                                Spacer(Modifier.width(8.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(84.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.heightIn(max = 520.dp)
                    ) {
                        items((0 until pageCount).toList()) { p ->
                            Column(Modifier.clickable {
                                showGrid = false; jumpTo(p)
                            }) {
                                Box(Modifier.fillMaxWidth()
                                    .aspectRatio(thumbAspect.coerceIn(0.3f, 2.5f))
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.White)
                                    .border(if (p == page) 2.dp else 0.dp,
                                        if (p == page) Amber else Color.Transparent,
                                        RoundedCornerShape(8.dp))) {
                                    thumbContent(p)
                                    if (p in bookmarks)
                                        Icon(Icons.Outlined.Bookmark, "Bookmarked",
                                            tint = Amber,
                                            modifier = Modifier.align(Alignment.TopEnd)
                                                .padding(3.dp).size(16.dp))
                                    if (p in notedPages)
                                        Box(Modifier.align(Alignment.BottomStart)
                                            .padding(5.dp).size(7.dp)
                                            .clip(CircleShape).background(Amber))
                                }
                                Text("${p + 1}",
                                    color = if (p == page) Amber else TextMuted,
                                    fontSize = 13.sp, textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().padding(top = 3.dp))
                            }
                        }
                    }
                }
            }
        }

        // ---- Notes sheet ----
        if (showNotes) {
            var draft by remember(page) {
                mutableStateOf(prefs.getString(noteKey(page), "") ?: "")
            }
            fun saveNote() {
                val e = prefs.edit()
                if (draft.isBlank()) e.remove(noteKey(page))
                else e.putString(noteKey(page), draft)
                e.apply(); noteVersion++
            }
            ModalBottomSheet(
                onDismissRequest = { saveNote(); showNotes = false },
                containerColor = Card) {
                Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                    Text("Notes · ${kindLabel.substringAfterLast(' ')} ${page + 1}",
                        color = TextMain, fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = draft, onValueChange = { draft = it },
                        placeholder = { Text("Write a note for this page…",
                            color = TextMuted) },
                        minLines = 4,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = TextMain, unfocusedTextColor = TextMain,
                            focusedBorderColor = Amber,
                            unfocusedBorderColor = TextMuted.copy(alpha = 0.5f),
                            cursorColor = Amber),
                        modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (draft.isNotBlank())
                            TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                draft = ""; saveNote(); showNotes = false
                            }) { Text("Delete note", color = TextMuted) }
                        Spacer(Modifier.weight(1f))
                        Button(modifier = Modifier.heightIn(min = 48.dp), onClick = { saveNote(); showNotes = false },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Amber, contentColor = Color.Black)) {
                            Text("Save")
                        }
                    }
                }
            }
        }

        // ---- Study summary sheet: notes + annotated/bookmarked pages ----
        if (showSummary) {
            val unit = kindLabel.substringAfterLast(' ')
            // Recomputed each time the sheet opens; counts come from the
            // in-memory strokes when loaded, else cheaply from the stored
            // encoding ("H,..."/"P,..." segments) without decoding points.
            val entries = remember(showSummary, noteVersion) {
                (0 until pageCount).mapNotNull { p ->
                    val note = prefs.getString(noteKey(p), null)
                        ?.takeIf { it.isNotBlank() }
                    val loaded = strokesByPage[p]
                    val (hl, pen) = if (loaded != null) {
                        loaded.count { it.highlighter } to
                            loaded.count { !it.highlighter }
                    } else {
                        val segs = (prefs.getString(strokesKey(p), null) ?: "")
                            .split(';').filter { it.isNotBlank() }
                        segs.count { it.startsWith("H,") } to
                            segs.count { it.startsWith("P,") }
                    }
                    if (note == null && hl + pen == 0 && p !in bookmarks) null
                    else PageSummary(p, note, hl, pen, p in bookmarks)
                }
            }
            var copied by remember(showSummary) { mutableStateOf(false) }
            ModalBottomSheet(onDismissRequest = { showSummary = false },
                containerColor = Card) {
                Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                    Text("Study summary", color = TextMain, fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (entries.isEmpty())
                            "No notes, highlights or bookmarks yet. Use the " +
                            "pen, highlighter, notes and bookmark tools and " +
                            "they'll collect here."
                        else "${entries.count { it.note != null }} noted · " +
                            "${entries.count { it.highlights + it.penStrokes > 0 }} " +
                            "annotated · ${entries.count { it.bookmarked }} " +
                            "bookmarked, of $pageCount ${unit.lowercase()}s. " +
                            "Tap one to jump to it.",
                        color = TextMuted, fontSize = 13.sp)
                    if (entries.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text("Highlights are ink marks — the highlighted text " +
                            "itself can't be extracted, so open the " +
                            "${unit.lowercase()} to see them.",
                            color = TextMuted, fontSize = 13.sp)
                        Spacer(Modifier.height(12.dp))
                        Column(Modifier.heightIn(max = 440.dp)
                            .verticalScroll(rememberScrollState())) {
                            entries.forEach { e ->
                                Column(Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Bg)
                                    .clickable {
                                        showSummary = false; jumpTo(e.page)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("$unit ${e.page + 1}", color = Amber,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold)
                                        if (e.bookmarked) {
                                            Spacer(Modifier.width(6.dp))
                                            Icon(Icons.Outlined.Bookmark, "Bookmarked",
                                                tint = Amber,
                                                modifier = Modifier.size(15.dp))
                                        }
                                        Spacer(Modifier.weight(1f))
                                        val marks = mutableListOf<String>()
                                        if (e.highlights > 0) marks.add(
                                            "${e.highlights} highlight" +
                                                if (e.highlights == 1) "" else "s")
                                        if (e.penStrokes > 0) marks.add(
                                            "${e.penStrokes} pen stroke" +
                                                if (e.penStrokes == 1) "" else "s")
                                        if (marks.isNotEmpty()) Text(
                                            marks.joinToString(" · "),
                                            color = TextMuted, fontSize = 13.sp)
                                    }
                                    e.note?.let {
                                        Spacer(Modifier.height(4.dp))
                                        Text(it.trim(), color = TextMain,
                                            fontSize = 14.sp, maxLines = 4,
                                            overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                val cm = ctx.getSystemService(
                                    Context.CLIPBOARD_SERVICE)
                                    as android.content.ClipboardManager
                                cm.setPrimaryClip(android.content.ClipData
                                    .newPlainText("Study summary",
                                        buildSummaryText(title, unit,
                                            pageCount, entries)))
                                copied = true
                            }) {
                                Icon(Icons.Outlined.ContentCopy, null,
                                    modifier = Modifier.size(16.dp), tint = Amber)
                                Text(if (copied) "  Copied" else "  Copy",
                                    color = Amber)
                            }
                            Spacer(Modifier.weight(1f))
                            Button(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                val send = android.content.Intent(
                                    android.content.Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(android.content.Intent.EXTRA_SUBJECT,
                                        "Study summary — $title")
                                    putExtra(android.content.Intent.EXTRA_TEXT,
                                        buildSummaryText(title, unit,
                                            pageCount, entries))
                                }
                                runCatching {
                                    ctx.startActivity(
                                        android.content.Intent.createChooser(
                                            send, "Share study summary"))
                                }
                            }, colors = ButtonDefaults.buttonColors(
                                containerColor = Amber, contentColor = Color.Black)) {
                                Icon(Icons.Outlined.Share, null,
                                    modifier = Modifier.size(16.dp))
                                Text("  Share summary")
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// PDF viewer (PdfRenderer). Pages render off the main thread into a small
// LRU cache; PdfRenderer itself is guarded by a lock (one page at a time).
// ---------------------------------------------------------------------------

private val InvertFilter = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
    -1f, 0f, 0f, 0f, 255f,
    0f, -1f, 0f, 0f, 255f,
    0f, 0f, -1f, 0f, 255f,
    0f, 0f, 0f, 1f, 0f)))

private fun renderPdfPage(renderer: PdfRenderer, lock: Any, page: Int,
                          width: Int): Bitmap? = synchronized(lock) {
    runCatching {
        renderer.openPage(page).use { pg ->
            val h = (width.toFloat() * pg.height / max(1, pg.width)).toInt()
                .coerceIn(80, 3200)
            Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888).also {
                it.eraseColor(android.graphics.Color.WHITE)
                pg.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        }
    }.getOrNull()
}

/** Page box (dp) for a fit mode. 0 = whole page inside
 *  the screen; 1/2 = full width, height follows the page
 *  ratio and scrolls. Pure/JVM. */
internal fun pdfFitBox(maxW: Float, maxH: Float,
        aspect: Float, fit: Int): Pair<Float, Float> {
    val a = aspect.coerceIn(0.2f, 4f)
    return if (fit == 0) {
        val w = min(maxW, maxH * a)
        w to w / a
    } else maxW to maxW / a
}

/** Ink bounds [left, top, right, bottom] (exclusive) by
 *  sampled scan, with a small padding kept. Null when the
 *  page is blank or already tight. Pure/JVM. */
internal fun pdfContentBounds(width: Int, height: Int,
        isInk: (Int, Int) -> Boolean): IntArray? {
    if (width < 40 || height < 40) return null
    val step = max(2, min(width, height) / 220)
    var left = width; var top = height
    var right = 0; var bottom = 0
    var y = 0
    while (y < height) {
        var x = 0
        while (x < width) {
            if (isInk(x, y)) {
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
            x += step
        }
        y += step
    }
    if (right <= left || bottom <= top) return null
    val padX = (width * 0.015f).toInt() + step
    val padY = (height * 0.012f).toInt() + step
    val l = (left - padX).coerceAtLeast(0)
    val t = (top - padY).coerceAtLeast(0)
    val r = (right + padX + 1).coerceAtMost(width)
    val b = (bottom + padY + 1).coerceAtMost(height)
    // Already tight (cover/full-bleed): cropping gains
    // nothing and would only shift annotations.
    if (r - l > width * 0.97f && b - t > height * 0.97f)
        return null
    return intArrayOf(l, t, r, b)
}

/** White-margin crop (Librera-style): scanned/book PDFs
 *  carry huge printed margins; trimming them lets the
 *  text itself fill the width. Dark pages (covers) are
 *  detected by corner colour and left alone. */
private fun cropPdfMargins(bmp: Bitmap): Bitmap {
    val w = bmp.width; val h = bmp.height
    fun dark(x: Int, y: Int): Boolean {
        val c = bmp.getPixel(x.coerceIn(0, w - 1),
            y.coerceIn(0, h - 1))
        val lum = (0.299f * android.graphics.Color.red(c) +
            0.587f * android.graphics.Color.green(c) +
            0.114f * android.graphics.Color.blue(c))
        return lum < 235f
    }
    // Cover / dark background: corners are ink everywhere.
    val corners = listOf(2 to 2, w - 3 to 2, 2 to h - 3,
        w - 3 to h - 3).count { (x, y) -> dark(x, y) }
    if (corners >= 3) return bmp
    val bounds = pdfContentBounds(w, h) { x, y -> dark(x, y) }
        ?: return bmp
    return runCatching {
        Bitmap.createBitmap(bmp, bounds[0], bounds[1],
            bounds[2] - bounds[0], bounds[3] - bounds[1])
    }.getOrDefault(bmp)
}

/** Average corner colour of a rendered page: the paper
 *  sheet behind/around it takes this colour, so a fill-
 *  width page on a tall phone reads as one full-screen
 *  sheet of paper instead of a picture between desk bars. */
private fun pdfSheetColor(bmp: Bitmap?, night: Boolean): Color {
    if (night) return Color.Black
    if (bmp == null || bmp.width < 8 || bmp.height < 8)
        return Color.White
    val ix = min(6, bmp.width / 20).coerceAtLeast(1)
    val iy = min(6, bmp.height / 20).coerceAtLeast(1)
    val pts = listOf(ix to iy, bmp.width - 1 - ix to iy,
        ix to bmp.height - 1 - iy,
        bmp.width - 1 - ix to bmp.height - 1 - iy)
    var r = 0; var g = 0; var b = 0
    for ((x, y) in pts) {
        val c = bmp.getPixel(x, y)
        r += android.graphics.Color.red(c)
        g += android.graphics.Color.green(c)
        b += android.graphics.Color.blue(c)
    }
    return Color(r / pts.size, g / pts.size, b / pts.size)
}

@Composable
private fun PdfViewer(uri: Uri, name: String, shownTitle: String,
                      onBack: () -> Unit) {
    val ctx = LocalContext.current
    var renderer by remember { mutableStateOf<PdfRenderer?>(null) }
    var fd by remember { mutableStateOf<ParcelFileDescriptor?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val lock = remember { Any() }
    val pageCache = remember { LruCache<Int, Bitmap>(6) }
    val thumbCache = remember { LruCache<Int, Bitmap>(48) }
    val cropCache = remember { LruCache<Int, Bitmap>(6) }
    val rtlBook = isArabicTitle(shownTitle)
    val key = remember(uri, name) { docKey(uri, name) }
    val initialPage = remember(key) {
        val prefs = ctx.getSharedPreferences(DOC_PREFS, Context.MODE_PRIVATE)
        if (prefs.contains("resume:$key")) prefs.getInt("resume:$key", 0)
        else ctx.getSharedPreferences("sebplayer_docs", Context.MODE_PRIVATE)
            .getInt("pdf:${uri.hashCode()}", 0)   // migrate v2.1 position
    }
    LaunchedEffect(uri) {
        withContext(Dispatchers.IO) {
            try {
                val d = ctx.contentResolver.openFileDescriptor(uri, "r")
                if (d == null) {
                    error = "Could not open this PDF."
                } else {
                    val r = PdfRenderer(d)
                    if (isActive) { fd = d; renderer = r }
                    else { runCatching { r.close() }; runCatching { d.close() } }
                }
            } catch (e: Exception) {
                error = "Could not open this PDF. It may be protected or damaged."
            }
        }
    }
    // Keyed on uri: switching documents closes the old renderer/fd.
    // Close under the render lock so it can't race a page render.
    DisposableEffect(uri) {
        onDispose {
            synchronized(lock) {
                runCatching { renderer?.close() }
                runCatching { fd?.close() }
                renderer = null; fd = null
            }
        }
    }
    val r = renderer
    when {
        error != null -> Column(Modifier.fillMaxSize().background(Bg)) {
            SimpleTopBar(shownTitle, "PDF", onBack); CenterMessage(error!!)
        }
        r == null || r.pageCount == 0 -> Column(Modifier.fillMaxSize().background(Bg)) {
            SimpleTopBar(shownTitle, "PDF", onBack)
            if (r == null) CenterLoading() else CenterMessage("This PDF has no pages.")
        }
        else -> ReaderChrome(
            title = shownTitle, kindLabel = "PDF · Page", docKey = key,
            showFitModes = true, bookCurl = true, rtl = rtlBook,
            pageCount = r.pageCount, initialPage = initialPage,
            thumbAspect = 0.707f, onBack = onBack,
            thumbContent = { page ->
                var bmp by remember(page) { mutableStateOf(thumbCache.get(page)) }
                LaunchedEffect(page) {
                    if (bmp == null) {
                        bmp = withContext(Dispatchers.IO) {
                            renderPdfPage(r, lock, page, 220)
                                ?.also { thumbCache.put(page, it) }
                        }
                    }
                }
                val b = bmp
                if (b != null) Image(b.asImageBitmap(), null,
                    Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                else Box(Modifier.fillMaxSize().background(Card),
                    contentAlignment = Alignment.Center) {
                    Text("${page + 1}", color = TextMuted, fontSize = 13.sp)
                }
            }
        ) { page, night, isCurrent, zoomEnabled, onZoomed, fit, overlay ->
            var bmp by remember(page) { mutableStateOf(pageCache.get(page)) }
            LaunchedEffect(page) {
                if (bmp == null) {
                    bmp = withContext(Dispatchers.IO) {
                        renderPdfPage(r, lock, page,
                            if (Perf.tier <= 0) 820 else 1080)
                            ?.also { pageCache.put(page, it) }
                    }
                }
            }
            // Prefetch the neighbouring pages (next only on
            // weak devices) so a drag-turn reveals paper,
            // never a loading blank.
            LaunchedEffect(page, isCurrent) {
                if (!isCurrent) return@LaunchedEffect
                val neighbours = if (Perf.tier <= 0)
                    listOf(page + 1) else listOf(page + 1, page - 1)
                withContext(Dispatchers.IO) {
                    for (np in neighbours) {
                        if (np in 0 until r.pageCount &&
                            pageCache.get(np) == null) {
                            renderPdfPage(r, lock, np,
                                if (Perf.tier <= 0) 820 else 1080)
                                ?.also { pageCache.put(np, it) }
                        }
                    }
                }
            }
            // Margin-cropped copy for fit=2, computed off the
            // main thread once per page (sampled scan) and
            // cached, so the curl's mirrored flap and the
            // revealed page use the identical bitmap.
            var cropped by remember(page) {
                mutableStateOf(cropCache.get(page)) }
            LaunchedEffect(page, fit, bmp) {
                val b = bmp
                if (fit == 2 && b != null && cropped == null)
                    cropped = withContext(Dispatchers.Default) {
                        cropPdfMargins(b)
                            .also { cropCache.put(page, it) } }
            }
            val shown = if (fit == 2) cropped ?: bmp else bmp
            BoxWithConstraints(Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center) {
                val aspect = shown?.let {
                    it.width.toFloat() / max(1, it.height) }
                    ?: 0.707f
                val (boxWf, boxHf) = pdfFitBox(maxWidth.value,
                    maxHeight.value, aspect, fit)
                val sheet = remember(page, shown, night) {
                    pdfSheetColor(shown, night) }
                val darkSheet = luminance(sheet) < 0.45f
                @Composable
                fun PageImage() {
                    Box(Modifier.fillMaxSize()) {
                        val b = shown
                        if (b == null) CenterLoading()
                        else Image(b.asImageBitmap(),
                            "Page ${page + 1}",
                            Modifier.fillMaxSize(),
                            contentScale = ContentScale.FillBounds,
                            colorFilter = if (night)
                                InvertFilter else null)
                        overlay()
                    }
                }
                when {
                    fit == 0 -> {
                        // Whole page on the desk: pinch zoom +
                        // double-tap, page shadow, paper grain.
                        ZoomablePageBox(
                            Modifier.size(boxWf.dp, boxHf.dp),
                            zoomEnabled, isCurrent, onZoomed,
                            page = page) {
                            Box(Modifier.fillMaxSize()
                                .shadow(18.dp,
                                    RoundedCornerShape(3.dp))
                                .clip(RoundedCornerShape(3.dp))
                                .background(sheet)) {
                                PageImage()
                                PaperTexture(dark = darkSheet,
                                    rtl = rtlBook)
                            }
                        }
                    }
                    boxHf <= maxHeight.value -> {
                        ZoomablePageBox(Modifier.fillMaxSize(),
                            zoomEnabled, isCurrent, onZoomed,
                            page = page) {
                        // Fill width / crop margins on a tall
                        // phone: the paper sheet fills the
                        // WHOLE screen in the page's own
                        // colour and the page sits centred on
                        // it — one real sheet, spine shadow
                        // and grain edge to edge, no desk bars
                        // above/below (the v2.7.1 screenshot).
                        Box(Modifier.fillMaxSize()
                            .background(sheet)) {
                            Box(Modifier.align(Alignment.Center)
                                .size(boxWf.dp, boxHf.dp)) {
                                PageImage()
                            }
                            PaperTexture(dark = darkSheet,
                                rtl = rtlBook)
                        }
                        }
                    }
                    else -> {
                        // Taller than the screen: fill width
                        // and scroll the sheet vertically;
                        // horizontal drag still turns.
                        Box(Modifier.fillMaxSize()
                            .background(sheet)) {
                            Column(Modifier.fillMaxSize()
                                .verticalScroll(
                                    rememberScrollState())) {
                                Box(Modifier.fillMaxWidth()
                                    .height(boxHf.dp)) {
                                    PageImage()
                                }
                            }
                            PaperTexture(dark = darkSheet,
                                rtl = rtlBook)
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// PPTX: real OOXML parsing with XmlPullParser (no regex).
// Fidelity scope, honestly: positioned text boxes (runs joined per paragraph,
// size/bold/italic/colour/alignment/bullets), positioned images via slide
// rels, shape fills and slide background. No theme fonts, SmartArt,
// charts, tables-as-grids (table cell text is read), or animations.
// ---------------------------------------------------------------------------

private data class PptRun(val text: String, val bold: Boolean, val italic: Boolean,
                          val sizePt: Float?, val color: Color?)
private data class PptPara(val runs: List<PptRun>, val align: TextAlign,
                           val level: Int, val bullet: Boolean)
private data class PptShape(val x: Float, val y: Float, val w: Float, val h: Float,
                            val paras: List<PptPara>, val image: Bitmap?,
                            val fill: Color?, val isTitle: Boolean)
private data class PptSlide(val shapes: List<PptShape>, val bg: Color?)
private data class PptDeck(val slides: List<PptSlide>, val aspect: Float,
                           val heightPt: Float)

private fun readZip(ctx: Context, uri: Uri): Map<String, ByteArray> {
    // Caps: 8 MB per entry, 32 MB total, 500 entries (weak phones).
    // Entries with
    // unknown size (size == -1, streamed zips) are read with the same
    // per-entry cap instead of being skipped.
    val map = mutableMapOf<String, ByteArray>()
    var total = 0L
    ctx.contentResolver.openInputStream(uri)?.use { input ->
        ZipInputStream(input).use { zip ->
            var e = zip.nextEntry
            var count = 0
            while (e != null && count < 500) {
                count++
                if (!e.isDirectory && (e.size == -1L || e.size in 0..8_000_000) &&
                    total < 32_000_000L) {
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(64 * 1024)
                    var entryBytes = 0L
                    var over = false
                    while (true) {
                        val n = zip.read(buf)
                        if (n < 0) break
                        entryBytes += n
                        if (entryBytes > 8_000_000L ||
                            total + entryBytes > 32_000_000L) {
                            over = true; break
                        }
                        out.write(buf, 0, n)
                    }
                    if (!over) {
                        val bytes = out.toByteArray()
                        map[e.name] = bytes
                        total += bytes.size
                    }
                }
                e = zip.nextEntry
            }
        }
    }
    return map
}

private fun newParser(bytes: ByteArray): XmlPullParser {
    val p = Xml.newPullParser()
    p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
    p.setInput(ByteArrayInputStream(bytes), "UTF-8")
    return p
}

/** Resolve an OOXML relationship target against its source folder. */
private fun resolveTarget(baseDir: String, target: String): String {
    val raw = if (target.startsWith("/")) target.trimStart('/')
              else baseDir + target
    val stack = mutableListOf<String>()
    for (seg in raw.split('/')) {
        when (seg) {
            "", "." -> Unit
            ".." -> if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
            else -> stack.add(seg)
        }
    }
    return stack.joinToString("/")
}

private fun parseRels(bytes: ByteArray?): Map<String, String> {
    if (bytes == null) return emptyMap()
    val out = mutableMapOf<String, String>()
    runCatching {
        val p = newParser(bytes)
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG && p.name == "Relationship") {
                val id = p.getAttributeValue(null, "Id")
                val target = p.getAttributeValue(null, "Target")
                if (id != null && target != null) out[id] = target
            }
            ev = p.next()
        }
    }
    return out
}

private fun decodeDownsampled(bytes: ByteArray, maxDim: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDim) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
}

private fun parseColorAttr(hex: String?): Color? {
    if (hex == null || hex.length != 6) return null
    val v = hex.toLongOrNull(16) ?: return null
    return Color(0xFF000000 or v)
}

private fun luminance(c: Color): Float =
    0.299f * c.red + 0.587f * c.green + 0.114f * c.blue

private fun parseSlide(bytes: ByteArray, rels: Map<String, String>,
                       files: Map<String, ByteArray>,
                       slideW: Float, slideH: Float): PptSlide {
    val shapes = mutableListOf<PptShape>()
    var bg: Color? = null
    var depth = 0
    var inBg = false

    // Current shape builder.
    var inShape = false
    var shapeDepth = -1
    var offX = -1f; var offY = -1f; var extX = -1f; var extY = -1f
    var inXfrm = false
    var imageRel: String? = null
    var fill: Color? = null
    var inSpPr = false; var inLn = false
    var phType: String? = null
    var paras = mutableListOf<PptPara>()
    var bulletExplicit = mutableListOf<Boolean?>()

    // Current paragraph / run builder.
    var inPara = false
    var paraRuns = mutableListOf<PptRun>()
    var paraAlign = TextAlign.Start
    var paraLevel = 0
    var paraBullet: Boolean? = null
    var paraDefSize: Float? = null
    var paraDefBold = false
    var paraDefColor: Color? = null
    var inRun = false; var inRPr = false; var inDefRPr = false
    var fldDepth = 0 // inside <a:fld> (slide number / date fields)
    var runBold = false; var runItalic = false
    var runSize: Float? = null; var runColor: Color? = null

    fun finishShape() {
        val isTitle = phType == "title" || phType == "ctrTitle"
        val finalParas = paras.mapIndexed { i, para ->
            val bullet = bulletExplicit.getOrNull(i)
                ?: (!isTitle && paras.size > 1)
            para.copy(bullet = bullet && para.runs.any { it.text.isNotBlank() })
        }
        val image = imageRel?.let { id ->
            val target = rels[id]?.let { resolveTarget("ppt/slides/", it) }
            val bytesImg = target?.let { files[it] }
                ?: target?.let { t ->
                    files.entries.firstOrNull {
                        it.key.substringAfterLast('/') == t.substringAfterLast('/')
                    }?.value
                }
            bytesImg?.let { decodeDownsampled(it, 1024) }
        }
        val hasText = finalParas.any { p -> p.runs.any { it.text.isNotBlank() } }
        if (hasText || image != null ||
            (fill != null && extX > slideW * 0.02f && extY > slideH * 0.01f)) {
            shapes.add(PptShape(
                x = if (offX >= 0) offX / slideW else -1f,
                y = if (offY >= 0) offY / slideH else -1f,
                w = if (extX > 0) (extX / slideW).coerceIn(0.02f, 1.2f) else 0.86f,
                h = if (extY > 0) (extY / slideH).coerceIn(0.02f, 1.2f) else -1f,
                paras = finalParas, image = image, fill = fill, isTitle = isTitle))
        }
        inShape = false; shapeDepth = -1
        offX = -1f; offY = -1f; extX = -1f; extY = -1f
        imageRel = null; fill = null; phType = null
        paras = mutableListOf(); bulletExplicit = mutableListOf()
    }

    val p = newParser(bytes)
    var ev = p.eventType
    while (ev != XmlPullParser.END_DOCUMENT) {
        when (ev) {
            XmlPullParser.START_TAG -> {
                val tag = p.name ?: ""
                if (tag == "a:t") {
                    // nextText() consumes through </a:t>; depth unchanged.
                    // Field text (a:fld: slide numbers, dates) is skipped.
                    val text = runCatching { p.nextText() }.getOrDefault("")
                    if (inPara && fldDepth == 0 && text.isNotEmpty()) {
                        paraRuns.add(PptRun(text, runBold, runItalic,
                            runSize, runColor))
                    }
                    ev = p.next(); continue
                }
                depth++
                when (tag) {
                    "a:fld" -> fldDepth++
                    "p:bg" -> inBg = true
                    "p:sp", "p:pic", "p:graphicFrame" ->
                        if (!inShape) { inShape = true; shapeDepth = depth }
                    "a:xfrm", "p:xfrm" -> if (inShape) inXfrm = true
                    "a:off" -> if (inShape && inXfrm && offX < 0) {
                        offX = p.getAttributeValue(null, "x")?.toFloatOrNull() ?: -1f
                        offY = p.getAttributeValue(null, "y")?.toFloatOrNull() ?: -1f
                    }
                    "a:ext" -> if (inShape && inXfrm && extX < 0) {
                        extX = p.getAttributeValue(null, "cx")?.toFloatOrNull() ?: -1f
                        extY = p.getAttributeValue(null, "cy")?.toFloatOrNull() ?: -1f
                    }
                    "a:blip" -> if (inShape && imageRel == null) {
                        imageRel = p.getAttributeValue(null, "r:embed")
                            ?: p.getAttributeValue(null, "embed")
                    }
                    "p:ph" -> if (inShape)
                        phType = p.getAttributeValue(null, "type") ?: "body"
                    "p:spPr" -> if (inShape) inSpPr = true
                    "a:ln" -> inLn = true
                    "a:srgbClr" -> {
                        val c = parseColorAttr(p.getAttributeValue(null, "val"))
                        when {
                            inBg -> if (bg == null) bg = c
                            inRPr -> runColor = c
                            inDefRPr -> paraDefColor = c
                            inShape && inSpPr && !inLn && fill == null -> fill = c
                        }
                    }
                    "a:sysClr" -> {
                        val c = parseColorAttr(p.getAttributeValue(null, "lastClr"))
                        when {
                            inBg -> if (bg == null) bg = c
                            inRPr -> runColor = c
                            inDefRPr -> paraDefColor = c
                            inShape && inSpPr && !inLn && fill == null -> fill = c
                        }
                    }
                    "a:p" -> if (inShape && !inPara) {
                        inPara = true
                        paraRuns = mutableListOf()
                        paraAlign = TextAlign.Start; paraLevel = 0
                        paraBullet = null; paraDefSize = null
                        paraDefBold = false; paraDefColor = null
                    }
                    "a:pPr" -> if (inPara) {
                        paraAlign = when (p.getAttributeValue(null, "algn")) {
                            "ctr" -> TextAlign.Center
                            "r" -> TextAlign.End
                            "just" -> TextAlign.Justify
                            else -> TextAlign.Start
                        }
                        paraLevel = p.getAttributeValue(null, "lvl")
                            ?.toIntOrNull() ?: 0
                    }
                    "a:buNone" -> if (inPara) paraBullet = false
                    "a:buChar", "a:buAutoNum" -> if (inPara) paraBullet = true
                    "a:r" -> if (inPara) {
                        inRun = true; runBold = false; runItalic = false
                        runSize = null; runColor = null
                    }
                    "a:rPr" -> if (inRun) {
                        inRPr = true
                        runSize = p.getAttributeValue(null, "sz")
                            ?.toFloatOrNull()?.div(100f)
                        runBold = p.getAttributeValue(null, "b") == "1"
                        runItalic = p.getAttributeValue(null, "i") == "1"
                    }
                    "a:defRPr" -> if (inPara) {
                        inDefRPr = true
                        paraDefSize = p.getAttributeValue(null, "sz")
                            ?.toFloatOrNull()?.div(100f)
                        paraDefBold = p.getAttributeValue(null, "b") == "1"
                    }
                    "a:endParaRPr" -> if (inPara && paraDefSize == null) {
                        paraDefSize = p.getAttributeValue(null, "sz")
                            ?.toFloatOrNull()?.div(100f)
                    }
                    "a:br" -> if (inPara)
                        paraRuns.add(PptRun("\n", false, false, runSize, null))
                }
            }
            XmlPullParser.END_TAG -> {
                val tag = p.name ?: ""
                when (tag) {
                    "a:fld" -> if (fldDepth > 0) fldDepth--
                    "p:bg" -> inBg = false
                    "a:xfrm", "p:xfrm" -> inXfrm = false
                    "p:spPr" -> inSpPr = false
                    "a:ln" -> inLn = false
                    "a:r" -> inRun = false
                    "a:rPr" -> inRPr = false
                    "a:defRPr" -> inDefRPr = false
                    "a:p" -> if (inPara) {
                        val runs = paraRuns.map { r ->
                            r.copy(sizePt = r.sizePt ?: paraDefSize,
                                bold = r.bold || paraDefBold,
                                color = r.color ?: paraDefColor)
                        }
                        if (runs.any { it.text.isNotBlank() }) {
                            paras.add(PptPara(runs, paraAlign, paraLevel, false))
                            bulletExplicit.add(paraBullet)
                        }
                        inPara = false
                    }
                    "p:sp", "p:pic", "p:graphicFrame" ->
                        if (inShape && depth == shapeDepth) finishShape()
                }
                depth--
            }
        }
        ev = p.next()
    }

    // Fallback layout for shapes without a transform: stack them full-width.
    var cursorY = 0.07f
    val laidOut = shapes.map { s ->
        if (s.x >= 0 && s.y >= 0 && s.h > 0) s
        else {
            val h = if (s.h > 0) s.h else if (s.isTitle) 0.16f else 0.55f
            val placed = s.copy(
                x = if (s.x >= 0) s.x else 0.07f,
                y = if (s.y >= 0) s.y else cursorY.coerceAtMost(0.92f),
                h = h)
            cursorY += h + 0.03f
            placed
        }
    }
    return PptSlide(laidOut, bg)
}

private fun parsePptx(ctx: Context, uri: Uri): PptDeck {
    val files = readZip(ctx, uri)
    var slideW = 12192000f   // 13.33in widescreen default
    var slideH = 6858000f    // 7.5in
    val orderedTargets = mutableListOf<String>()

    files["ppt/presentation.xml"]?.let { bytes ->
        val presRels = parseRels(files["ppt/_rels/presentation.xml.rels"])
        runCatching {
            val p = newParser(bytes)
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    when (p.name) {
                        "p:sldSz" -> {
                            slideW = p.getAttributeValue(null, "cx")
                                ?.toFloatOrNull() ?: slideW
                            slideH = p.getAttributeValue(null, "cy")
                                ?.toFloatOrNull() ?: slideH
                        }
                        "p:sldId" -> {
                            val rid = p.getAttributeValue(null, "r:id")
                                ?: p.getAttributeValue(null, "id")
                            val target = rid?.let { presRels[it] }
                            if (target != null)
                                orderedTargets.add(resolveTarget("ppt/", target))
                        }
                    }
                }
                ev = p.next()
            }
        }
    }
    val slideNames = orderedTargets.filter { files.containsKey(it) }
        .ifEmpty {
            files.keys.filter { name ->
                name.startsWith("ppt/slides/slide") && name.endsWith(".xml") &&
                    name.removePrefix("ppt/slides/slide")
                        .removeSuffix(".xml").all { it.isDigit() }
            }.sortedBy {
                it.removePrefix("ppt/slides/slide").removeSuffix(".xml")
                    .toIntOrNull() ?: 0
            }
        }
    val slides = slideNames.map { name ->
        val rels = parseRels(files[
            name.replace("ppt/slides/", "ppt/slides/_rels/") + ".rels"])
        parseSlide(files[name] ?: ByteArray(0), rels, files, slideW, slideH)
    }
    return PptDeck(slides, aspect = slideW / max(1f, slideH),
        heightPt = slideH / 12700f)   // EMU -> points
}

@Composable
private fun SlideCanvas(slide: PptSlide, deck: PptDeck, night: Boolean,
                        minFontSp: Float) {
    val slideBg = if (night) Color(0xFF101013) else slide.bg ?: Color.White
    BoxWithConstraints(Modifier.fillMaxSize().background(slideBg)) {
        val w = maxWidth; val h = maxHeight
        if (slide.shapes.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Empty slide", color = TextMuted, fontSize = 14.sp)
            }
        }
        for (shape in slide.shapes) {
            val shapeFill = when {
                shape.fill == null -> null
                night -> Color(0xFF232027)
                else -> shape.fill
            }
            val effectiveBg = shapeFill ?: slideBg
            val defaultText = when {
                night -> Color(0xFFEDE4D3)
                luminance(effectiveBg) < 0.45f -> Color.White
                else -> Color(0xFF1A1712)
            }
            Box(Modifier
                .offset(x = w * shape.x, y = h * shape.y)
                .size(w * shape.w, h * shape.h)
                .then(if (shapeFill != null && shape.image == null)
                    Modifier.clip(RoundedCornerShape(4.dp)).background(shapeFill)
                    else Modifier)
                .padding(horizontal = w * 0.012f, vertical = h * 0.01f)
            ) {
                val img = shape.image
                if (img != null) {
                    Image(img.asImageBitmap(), null, Modifier.fillMaxSize(),
                        contentScale = ContentScale.FillBounds)
                } else {
                    Column(Modifier.fillMaxSize().clip(RoundedCornerShape(2.dp))) {
                        for (para in shape.paras) {
                            val basePt = para.runs.firstNotNullOfOrNull { it.sizePt }
                                ?: if (shape.isTitle) 32f else 18f
                            val baseSp = max(minFontSp, h.value * basePt / deck.heightPt)
                            val text = buildAnnotatedString {
                                if (para.bullet) append("•  ")
                                for (run in para.runs) {
                                    val runSp = max(minFontSp,
                                        h.value * (run.sizePt ?: basePt) / deck.heightPt)
                                    val runColor = when {
                                        night -> defaultText
                                        run.color == null -> defaultText
                                        // Keep readable if author colour clashes with bg.
                                        abs(luminance(run.color) -
                                            luminance(effectiveBg)) < 0.18f -> defaultText
                                        else -> run.color
                                    }
                                    withStyle(SpanStyle(
                                        fontSize = runSp.sp,
                                        fontWeight = if (run.bold || shape.isTitle)
                                            FontWeight.SemiBold else FontWeight.Normal,
                                        fontStyle = if (run.italic)
                                            FontStyle.Italic else FontStyle.Normal,
                                        color = runColor)) { append(run.text) }
                                }
                            }
                            Text(text, textAlign = para.align,
                                lineHeight = (baseSp * 1.18f).sp,
                                modifier = Modifier.fillMaxWidth()
                                    .padding(start = w * 0.02f * para.level))
                            Spacer(Modifier.height(h * 0.014f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PptxViewer(uri: Uri, name: String, shownTitle: String,
                       onBack: () -> Unit) {
    val ctx = LocalContext.current
    var deck by remember { mutableStateOf<PptDeck?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val key = remember(uri, name) { docKey(uri, name) }
    val initialPage = remember(key) {
        ctx.getSharedPreferences(DOC_PREFS, Context.MODE_PRIVATE)
            .getInt("resume:$key", 0)
    }
    LaunchedEffect(uri) {
        withContext(Dispatchers.IO) {
            try { deck = parsePptx(ctx, uri) }
            catch (e: Exception) { error = "Could not read this presentation." }
        }
    }
    val d = deck
    when {
        error != null -> Column(Modifier.fillMaxSize().background(Bg)) {
            SimpleTopBar(shownTitle, "PPTX", onBack); CenterMessage(error!!)
        }
        d == null -> Column(Modifier.fillMaxSize().background(Bg)) {
            SimpleTopBar(shownTitle, "PPTX", onBack); CenterLoading()
        }
        d.slides.isEmpty() -> Column(Modifier.fillMaxSize().background(Bg)) {
            SimpleTopBar(shownTitle, "PPTX", onBack)
            CenterMessage("No slides found in this file.")
        }
        else -> ReaderChrome(
            title = shownTitle, kindLabel = "PPTX · Slide", docKey = key,
            // Slides flip with the same page-curl animation.
            bookCurl = true, rtl = isArabicTitle(shownTitle),
            pageCount = d.slides.size, initialPage = initialPage,
            thumbAspect = d.aspect, onBack = onBack,
            searchPages = { q ->
                d.slides.mapIndexedNotNull { i, slide ->
                    val text = slide.shapes.flatMap { it.paras }
                        .flatMap { it.runs }.joinToString(" ") { it.text }
                    if (text.contains(q, ignoreCase = true)) i else null
                }
            },
            thumbContent = { page ->
                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp))) {
                    SlideCanvas(d.slides[page], d, night = false, minFontSp = 1f)
                }
            }
        ) { page, night, isCurrent, zoomEnabled, onZoomed, _, overlay ->
            BoxWithConstraints(Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center) {
                val boxW = min(maxWidth.value, maxHeight.value * d.aspect).dp
                val boxH = (boxW.value / d.aspect).dp
                ZoomablePageBox(Modifier.size(boxW, boxH), zoomEnabled,
                    isCurrent, onZoomed, page = page) {
                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp))
                        .border(1.dp, TextMuted.copy(alpha = 0.25f),
                            RoundedCornerShape(6.dp))) {
                        SlideCanvas(d.slides[page], d, night, minFontSp = 4f)
                        overlay()
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// DOCX / TXT / image (kept simple; DOCX paragraphs via XmlPullParser too)
// ---------------------------------------------------------------------------

private fun parseDocxText(files: Map<String, ByteArray>): String {
    val bytes = files["word/document.xml"] ?: return "No readable text found."
    val paras = mutableListOf<String>()
    var totalChars = 0
    var current: StringBuilder? = null
    runCatching {
        val p = newParser(bytes)
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when {
                ev == XmlPullParser.START_TAG && p.name == "w:p" ->
                    current = StringBuilder()
                ev == XmlPullParser.START_TAG && p.name == "w:t" -> {
                    val t = runCatching { p.nextText() }.getOrDefault("")
                    current?.append(t)
                    ev = p.next(); continue
                }
                ev == XmlPullParser.START_TAG && p.name == "w:tab" ->
                    current?.append('\t')
                ev == XmlPullParser.START_TAG && p.name == "w:br" ->
                    current?.append('\n')
                ev == XmlPullParser.END_TAG && p.name == "w:p" -> {
                    current?.toString()?.let {
                        if (it.isNotBlank() && paras.size < 20_000 &&
                            totalChars < 500_000) {
                            paras.add(it.take(500_000 - totalChars))
                            totalChars += it.length
                        } }
                    current = null
                }
            }
            ev = p.next()
        }
    }
    return paras.joinToString("\n\n").ifBlank { "No readable text found." }
}

@Composable
private fun TextDocViewer(uri: Uri, docx: Boolean) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(uri) {
        text = withContext(Dispatchers.IO) {
            runCatching {
                if (docx) parseDocxText(readZip(ctx, uri))
                else ctx.contentResolver.openInputStream(uri)?.bufferedReader()
                    ?.use { r ->
                        // Bounded read: never load a huge TXT whole.
                        val sb = StringBuilder(); val buf = CharArray(8192)
                        while (sb.length < 500_000) {
                            val n = r.read(buf); if (n < 0) break
                            sb.append(buf, 0, minOf(n, 500_000 - sb.length))
                        }
                        sb.toString()
                    } ?: "Could not read this file."
            }.getOrElse { "Could not read this file." }
        }
    }
    val t = text
    if (t == null) CenterLoading()
    else {
        var query by remember { mutableStateOf("") }
        val matches = remember(t, query) {
            if (query.isBlank()) 0 else t.split(query, ignoreCase = true).size - 1 }
        val annotated = remember(t, query) {
            androidx.compose.ui.text.buildAnnotatedString {
                if (query.isBlank()) { append(t) } else {
                    var i = 0
                    while (true) {
                        val j = t.indexOf(query, i, ignoreCase = true)
                        if (j < 0) { append(t.substring(i)); break }
                        append(t.substring(i, j))
                        pushStyle(androidx.compose.ui.text.SpanStyle(
                            background = Amber.copy(alpha = 0.55f), color = Color.Black))
                        append(t.substring(j, j + query.length)); pop()
                        i = j + query.length
                    }
                }
            }
        }
        val docRtl = remember(t) { bookTextIsRtl(t) }
        Column(Modifier.fillMaxSize()
            .background(androidx.compose.ui.graphics.Brush
                .verticalGradient(listOf(Color(0xFF241B12),
                    Color(0xFF14100B), Color(0xFF1D150E))))
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 4.dp)) {
            OutlinedTextField(value = query, onValueChange = { query = it },
                placeholder = { Text("Search in document…", color = TextMuted) },
                leadingIcon = { Icon(Icons.Outlined.Search, null, tint = TextMuted) },
                trailingIcon = if (query.isNotBlank()) {
                    { Text("$matches", color = Amber,
                        modifier = Modifier.padding(end = 12.dp)) } } else null,
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = TextMain, unfocusedTextColor = TextMain,
                    focusedBorderColor = Amber,
                    unfocusedBorderColor = TextMuted.copy(alpha = 0.5f),
                    cursorColor = Amber, focusedContainerColor = Card,
                    unfocusedContainerColor = Card),
                modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxSize()
                .shadow(16.dp, RoundedCornerShape(6.dp))
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFFF3E7CF))) {
                Column(Modifier.fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 22.dp, vertical = 24.dp)) {
                    Text(annotated, color = Color(0xFF3A2E1E),
                        fontSize = 17.sp, lineHeight = 27.sp,
                        fontFamily = FontFamily.Serif,
                        textAlign = TextAlign.Justify,
                        style = TextStyle(textDirection =
                            if (docRtl) TextDirection.Rtl
                            else TextDirection.Ltr))
                    Spacer(Modifier.height(24.dp))
                }
                PaperTexture(dark = false, rtl = docRtl)
            }
        }
    }
}

@Composable
private fun ImageViewer(uri: Uri) {
    val ctx = LocalContext.current
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(uri) {
        bmp = withContext(Dispatchers.IO) {
            runCatching {
                // Sampled decode (max ~2048px): a 100MP image must
                // not OOM the viewer.
                val bounds = BitmapFactory.Options()
                    .apply { inJustDecodeBounds = true }
                ctx.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds) }
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) /
                    (sample * 2) >= 2048) sample *= 2
                ctx.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null,
                        BitmapFactory.Options().apply { inSampleSize = sample })
                }
            }.getOrNull()
        }
        if (bmp == null) failed = true
    }
    val b = bmp
    when {
        b != null -> Box(Modifier.fillMaxSize().padding(12.dp)) {
            ZoomablePageBox(Modifier.fillMaxSize(), enabled = true,
                isCurrent = true, onZoomed = {}) {
                Image(b.asImageBitmap(), null, Modifier.fillMaxSize()
                    .clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Fit)
            }
        }
        failed -> CenterMessage("Could not open this image.")
        else -> CenterLoading()
    }
}

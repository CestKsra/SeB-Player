package com.ksra.sebplayer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** The five tools of the one editor, in the approved order.
 *  Rotate lives inside Crop; there is no second Filters screen. */
enum class PhotoEditTab(val label: String, val labelAr: String) {
    CROP("Crop", "قص"),
    FILTER("Filters", "فلاتر"),
    ADJUST("Adjust", "تظبيط"),
    TEXT("Text", "نص"),
    DRAW("Draw", "رسم"),
}

/** Light + colour + sharpness, in the reference slider order. */
enum class PhotoAdjust(val label: String, val labelAr: String,
                       val min: Int, val max: Int) {
    BRIGHTNESS("Brightness", "السطوع", -100, 100),
    CONTRAST("Contrast", "التباين", -100, 100),
    SATURATION("Saturation", "تشبع الألوان", -100, 100),
    WARMTH("Warmth", "الدفء", -100, 100),
    SHARPNESS("Sharpness", "الحدة", 0, 100),
}

/** One point of a drawn stroke, as fractions of the photo. */
data class PhotoPoint(val x: Float, val y: Float)

/** One drawn stroke: fraction points, ARGB colour, brush width
 *  as a fraction of the photo width — the same recipe the save
 *  path bakes, at any resolution. */
data class PhotoStroke(
    val points: List<PhotoPoint>,
    val color: Long,
    val width: Float,
)

/** State of one photo being edited: look, adjustments, geometry,
 *  text and drawing — one recipe, previewed and saved alike. */
data class PhotoEditState(
    val lookId: String = "orig",
    val intensity: Float = 0.75f,
    val effects: Set<PhotoEffect> = emptySet(),
    val brightness: Int = 0,
    val contrast: Int = 0,
    val sharpness: Int = 0,
    val warmth: Int = 0,
    val saturation: Int = 0,
    // Crop: aspect w/h (null = free/full frame), zoom, pan -1..1.
    val cropAspect: Float? = null,
    val cropZoom: Float = 1f,
    val cropPanX: Float = 0f,
    val cropPanY: Float = 0f,
    // Rotate: quarter turns 0/90/180/270, flips, straighten degrees.
    val rotation: Int = 0,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val straighten: Float = 0f,
    // Text overlay: content, centre position as fractions, size as a
    // fraction of image width, ARGB colour, bold, backing pill.
    val text: String = "",
    val textX: Float = 0.5f,
    val textY: Float = 0.82f,
    val textScale: Float = 0.08f,
    val textColor: Long = 0xFFFFFFFF,
    val textBold: Boolean = true,
    val textBg: Boolean = false,
    // Freehand drawing over the photo.
    val strokes: List<PhotoStroke> = emptyList(),
)

/** Crop aspect presets; null keeps the whole frame. */
val PhotoCropAspects: List<Pair<String, Float?>> = listOf(
    "Free" to null, "1:1" to 1f, "4:3" to 4f / 3f, "3:2" to 3f / 2f,
    "16:9" to 16f / 9f, "3:4" to 3f / 4f, "9:16" to 9f / 16f,
)

/** Colours offered for text and drawing (ARGB). */
val PhotoTextColors: List<Long> = listOf(
    0xFFFFFFFF, 0xFF111111, 0xFFE8A458, 0xFFE5484D, 0xFF5B84D6, 0xFF63B27A,
)

/** English filter names for the look strip (PhotoLooks labels
 *  stay as they are for the rest of the app). */
private fun photoLookLabel(id: String): String = when (id) {
    "orig" -> Settings.tr("Original", "الأصلية")
    "warm" -> Settings.tr("Warm", "دافية")
    "film" -> Settings.tr("Film", "فيلم")
    "cool" -> Settings.tr("Cool", "باردة")
    "bw" -> Settings.tr("Mono", "أبيض وأسود")
    "fade" -> Settings.tr("Fade", "باهتة")
    "grey" -> Settings.tr("Grey", "رمادي")
    else -> id
}

/**
 * Geometry shared by preview and save, so what he sees is what is
 * written: flips + quarter rotation + straighten first (canvas
 * expands, nothing is cut), then the crop window (aspect, zoom, pan).
 */
object PhotoGeometry {
    fun transform(src: android.graphics.Bitmap, st: PhotoEditState): android.graphics.Bitmap {
        var bmp = src
        val deg = st.rotation + st.straighten
        if (deg != 0f || st.flipH || st.flipV) {
            val m = android.graphics.Matrix()
            if (st.flipH) m.postScale(-1f, 1f)
            if (st.flipV) m.postScale(1f, -1f)
            if (deg != 0f) m.postRotate(deg)
            bmp = runCatching {
                android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            }.getOrDefault(bmp)
        }
        val aspect = st.cropAspect
        if (aspect == null && st.cropZoom <= 1.01f) return bmp
        val srcAspect = bmp.width.toFloat() / bmp.height
        var cw = bmp.width.toFloat()
        var ch = bmp.height.toFloat()
        if (aspect != null) {
            if (srcAspect > aspect) cw = bmp.height * aspect else ch = bmp.width / aspect
        }
        cw /= st.cropZoom.coerceAtLeast(1f)
        ch /= st.cropZoom.coerceAtLeast(1f)
        val cx = bmp.width / 2f - st.cropPanX.coerceIn(-1f, 1f) * (bmp.width - cw) / 2f
        val cy = bmp.height / 2f - st.cropPanY.coerceIn(-1f, 1f) * (bmp.height - ch) / 2f
        val left = (cx - cw / 2f).roundToInt().coerceIn(0, bmp.width - 1)
        val top = (cy - ch / 2f).roundToInt().coerceIn(0, bmp.height - 1)
        val w = cw.roundToInt().coerceIn(1, bmp.width - left)
        val h = ch.roundToInt().coerceIn(1, bmp.height - top)
        return runCatching {
            android.graphics.Bitmap.createBitmap(bmp, left, top, w, h)
        }.getOrDefault(bmp)
    }
}

/**
 * Look + adjustments + saturation as one matrix. PhotoLooks bakes
 * brightness/contrast/warmth; saturation is concatenated here so the
 * hero preview and the saved file (PhotosShell) share this exact
 * recipe and the Saturation slider is never decorative.
 */
fun photoColorMatrix(state: PhotoEditState): ColorMatrix {
    val base = PhotoLooks.matrix(state).values
    if (state.saturation == 0) return ColorMatrix(base)
    val sat = android.graphics.ColorMatrix().apply {
        setSaturation(1f + state.saturation / 100f)
    }
    val out = android.graphics.ColorMatrix(base).apply { postConcat(sat) }
    return ColorMatrix(out.array.copyOf())
}

/** English effect labels (PhotoLooks labels stay untouched). */
fun photoEffectLabel(e: PhotoEffect): String = when (e) {
    PhotoEffect.GRAIN -> Settings.tr("Grain", "حبيبات")
    PhotoEffect.VIGNETTE -> Settings.tr("Vignette", "تعتيم الحواف")
    PhotoEffect.BLUR -> Settings.tr("Blur", "تمويه")
    PhotoEffect.GLOW -> Settings.tr("Glow", "توهج")
}

/**
 * The one photo editor, to the approved example: Cancel / Edit /
 * Save, the photo with a before–after split, the active tool's
 * panel, and Crop / Filters / Adjust / Text / Draw along the
 * bottom. Save writes a new copy (PhotosShell); the original is
 * never touched. Cancel restores the recipe as it was on entry.
 * No mode bar here — the editor is a full-screen task.
 */
@Composable
fun PhotosEditScreen(
    photo: PhotoItem?,
    state: PhotoEditState,
    onState: (PhotoEditState) -> Unit,
    tab: PhotoEditTab,
    onTab: (PhotoEditTab) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    onHome: () -> Unit = {},
) {
    val entryState = remember(photo?.id) { state }
    var holding by remember { mutableStateOf(false) }
    var compareOn by remember { mutableStateOf(false) }
    var comparePos by remember { mutableStateOf(0.5f) }
    var drawColor by remember { mutableStateOf(0xFFE8A458L) }
    var drawWidth by remember { mutableStateOf(0.012f) }
    var drawing by remember { mutableStateOf(false) }

    fun drawPoint(x: Float, y: Float, start: Boolean) {
        val point = PhotoPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
        if (start || !drawing || state.strokes.isEmpty()) {
            drawing = true
            onState(state.copy(
                strokes = state.strokes +
                    PhotoStroke(listOf(point), drawColor, drawWidth)))
        } else {
            val last = state.strokes.last()
            val prev = last.points.lastOrNull()
            // Thin the points: a stroke is a path, not a pixel log.
            if (prev != null &&
                kotlin.math.abs(prev.x - point.x) < 0.004f &&
                kotlin.math.abs(prev.y - point.y) < 0.004f) return
            onState(state.copy(
                strokes = state.strokes.dropLast(1) +
                    last.copy(points = last.points + point)))
        }
    }

    Column(modifier.fillMaxSize().background(Bg)) {
        // Cancel, centred title, amber Save (a new copy).
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(
            start = SebType.margin, end = SebType.margin,
            top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            SebCircleButton(Icons.Outlined.Home, "Home", onHome)
            Text(Settings.tr("Cancel", "إلغاء"), color = TextMain, style = SebType.BodyStrong,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clip(RoundedCornerShape(999.dp))
                    .sebModePress {
                        onState(entryState)
                        onCancel()
                    }
                    .padding(horizontal = 12.dp, vertical = 12.dp))
            Text(Settings.tr("Edit", "تعديل"), color = TextMain, style = SebType.ScreenTitle,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
            Text(Settings.tr("Save", "احفظ"), color = SebSpec.Accent,
                style = SebType.BodyStrong, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clip(RoundedCornerShape(999.dp))
                    .sebModePress(onSave)
                    .padding(horizontal = 12.dp, vertical = 12.dp))
        }

        // ---- the photo, before/after split when comparing ----
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth()
                .padding(horizontal = SebType.margin),
            contentAlignment = Alignment.Center,
        ) {
            val frameMaxWidth = maxWidth
            val frameMaxHeight = maxHeight
            val frameAspect = state.cropAspect?.let {
                if (state.rotation % 180 != 0) 1f / it else it }
            val heroModifier = if (frameAspect != null) {
                val w = minOf(frameMaxWidth, frameMaxHeight * frameAspect)
                Modifier.size(w, w / frameAspect)
            } else Modifier.fillMaxSize()
            PhotoHero(
                photo = photo,
                state = state,
                holding = holding,
                compare = if (compareOn) comparePos else null,
                onHolding = { holding = it },
                onDrag = when {
                    compareOn -> { dx, _ ->
                        comparePos = (comparePos + dx).coerceIn(0.05f, 0.95f) }
                    tab == PhotoEditTab.CROP -> { dx, dy -> onState(state.copy(
                        cropPanX = (state.cropPanX + dx * 1.6f).coerceIn(-1f, 1f),
                        cropPanY = (state.cropPanY + dy * 1.6f).coerceIn(-1f, 1f))) }
                    tab == PhotoEditTab.TEXT -> { dx, dy -> onState(state.copy(
                        textX = (state.textX + dx).coerceIn(0.05f, 0.95f),
                        textY = (state.textY + dy).coerceIn(0.05f, 0.95f))) }
                    else -> null
                },
                onDrawPoint = if (tab == PhotoEditTab.DRAW && !compareOn)
                    { x, y, start -> drawPoint(x, y, start) } else null,
                onDrawEnd = { drawing = false },
                modifier = heroModifier
                    .clip(RoundedCornerShape(SebType.cardRadius)),
            )
        }

        // Compare + restore, one quiet row over the panel.
        Row(Modifier.fillMaxWidth()
            .padding(start = SebType.margin, end = SebType.margin, top = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            PhotoChip(Settings.tr("Before / After", "قبل / بعد"), compareOn) {
                compareOn = !compareOn
            }
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.clip(RoundedCornerShape(999.dp))
                    .sebModePress { onState(PhotoEditState()) }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Refresh, null, tint = TextMuted,
                    modifier = Modifier.size(17.dp))
                Spacer(Modifier.size(6.dp))
                Text(Settings.tr("Restore original", "رجّع الأصلية"), color = TextMuted,
                    style = SebType.Label, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }

        // ---- the active tool's panel ----
        Column(
            Modifier.fillMaxWidth().height(when (tab) {
                    PhotoEditTab.ADJUST -> 302.dp
                    PhotoEditTab.CROP -> 262.dp
                    PhotoEditTab.TEXT -> 252.dp
                    PhotoEditTab.FILTER -> 212.dp
                    PhotoEditTab.DRAW -> 192.dp
                })
                .verticalScroll(rememberScrollState(),
                    enabled = tab != PhotoEditTab.DRAW)
                .padding(horizontal = SebType.margin, vertical = 10.dp),
        ) {
            when (tab) {
                PhotoEditTab.CROP -> CropPanel(state, onState)
                PhotoEditTab.FILTER -> FilterPanel(photo, state, onState)
                PhotoEditTab.ADJUST -> AdjustSliders(state, onState)
                PhotoEditTab.TEXT -> TextPanel(state, onState)
                PhotoEditTab.DRAW -> DrawPanel(
                    state = state,
                    color = drawColor,
                    onColor = { drawColor = it },
                    width = drawWidth,
                    onWidth = { drawWidth = it },
                    onUndo = {
                        if (state.strokes.isNotEmpty())
                            onState(state.copy(
                                strokes = state.strokes.dropLast(1)))
                    },
                    onClear = { onState(state.copy(strokes = emptyList())) },
                )
            }
        }

        // ---- tool row, fixed at the bottom like the example ----
        Row(Modifier.fillMaxWidth().navigationBarsPadding()
            .padding(horizontal = SebType.margin, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(SebType.gutter)) {
            listOf(
                PhotoEditTab.CROP to Icons.Outlined.Crop,
                PhotoEditTab.FILTER to Icons.Outlined.Palette,
                PhotoEditTab.ADJUST to Icons.Outlined.Tune,
                PhotoEditTab.TEXT to Icons.Outlined.TextFields,
                PhotoEditTab.DRAW to Icons.Outlined.Edit,
            ).forEach { (t, icon) ->
                val on = t == tab
                Column(
                    Modifier.weight(1f).height(62.dp)
                        .clip(RoundedCornerShape(SebType.cardRadius))
                        .background(if (on) SebSpec.AccentSoft
                            else SebSpec.SurfaceHi)
                        .border(if (on) 1.5.dp else 1.dp,
                            if (on) SebSpec.Accent else SebSpec.Hairline,
                            RoundedCornerShape(SebType.cardRadius))
                        .sebModePress { onTab(t) },
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(icon, Settings.tr(t.label, t.labelAr),
                        tint = if (on) SebSpec.Accent else TextMuted,
                        modifier = Modifier.size(23.dp))
                    Spacer(Modifier.height(4.dp))
                    Text(Settings.tr(t.label, t.labelAr),
                        color = if (on) SebSpec.Accent else TextMuted,
                        style = SebType.Label, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 4.dp))
                }
            }
        }
    }
}

/** Crop aspects + zoom, then rotate / flip / straighten — one
 *  geometry panel, drag on the photo to move the crop. */
@Composable
private fun CropPanel(state: PhotoEditState,
                      onState: (PhotoEditState) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(PhotoCropAspects, key = { it.first }) { (label, asp) ->
            PhotoChip(if (label == "Free") Settings.tr("Free", "حر") else label, state.cropAspect == asp) {
                onState(state.copy(cropAspect = asp))
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    PanelSlider(Settings.tr("Zoom", "تكبير"), "${(state.cropZoom * 100).roundToInt()}%",
        state.cropZoom, 1f..2.5f) {
        onState(state.copy(cropZoom = it)) }
    Row(Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) {
            PhotoChip(Settings.tr("Left 90°", "شمال ٩٠°"), false, fill = true) {
                onState(state.copy(rotation = (state.rotation + 270) % 360)) } }
        Box(Modifier.weight(1f)) {
            PhotoChip(Settings.tr("Right 90°", "يمين ٩٠°"), false, fill = true) {
                onState(state.copy(rotation = (state.rotation + 90) % 360)) } }
        Box(Modifier.weight(1f)) {
            PhotoChip(Settings.tr("Flip H", "قلب أفقي"), state.flipH, fill = true) {
                onState(state.copy(flipH = !state.flipH)) } }
        Box(Modifier.weight(1f)) {
            PhotoChip(Settings.tr("Flip V", "قلب رأسي"), state.flipV, fill = true) {
                onState(state.copy(flipV = !state.flipV)) } }
    }
    Spacer(Modifier.height(6.dp))
    PanelSlider(Settings.tr("Straighten", "عدّل الميل"), "${state.straighten.roundToInt()}°",
        state.straighten, -45f..45f) {
        onState(state.copy(straighten = it)) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PhotoChip(Settings.tr("Reset crop", "صفّر القص"), false) {
            onState(state.copy(cropAspect = null, cropZoom = 1f,
                cropPanX = 0f, cropPanY = 0f))
        }
        PhotoChip(Settings.tr("Reset rotation", "صفّر التدوير"), false) {
            onState(state.copy(rotation = 0, flipH = false,
                flipV = false, straighten = 0f))
        }
    }
    Spacer(Modifier.height(8.dp))
    Text(Settings.tr("Drag on the photo to move the crop", "اسحب على الصورة لتحريك القص"),
        color = TextMuted, style = SebType.Caption, maxLines = 1,
        overflow = TextOverflow.Ellipsis)
}

/** Filter strip: the photo itself under each look, intensity,
 *  and the four effects — the old Filters screen, folded in. */
@Composable
private fun FilterPanel(photo: PhotoItem?, state: PhotoEditState,
                        onState: (PhotoEditState) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(PhotoLooks.all, key = { it.id }) { look ->
            val on = state.lookId == look.id
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(68.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .border(if (on) 2.dp else 1.dp,
                            if (on) SebSpec.Accent else SebSpec.Hairline,
                            RoundedCornerShape(14.dp))
                        .sebModePress {
                            onState(state.copy(lookId = look.id)) },
                ) {
                    if (photo != null) {
                        PhotoThumb(
                            photo, Modifier.fillMaxSize(), maxPx = 240,
                            colorFilter = ColorFilter.colorMatrix(
                                PhotoLooks.matrix(look, 1f)))
                    } else {
                        Box(Modifier.fillMaxSize()
                            .background(SebSpec.SurfaceLo))
                    }
                }
                Spacer(Modifier.height(5.dp))
                Text(photoLookLabel(look.id),
                    color = if (on) SebSpec.Accent else TextMuted,
                    style = SebType.Caption, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    PanelSlider(Settings.tr("Intensity", "القوة"), "${(state.intensity * 100).roundToInt()}%",
        state.intensity, 0f..1f) {
        onState(state.copy(intensity = it)) }
    Row(Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(SebType.gutter)) {
        PhotoEffect.values().forEach { e ->
            val on = e in state.effects
            Box(
                Modifier.weight(1f).height(40.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (on) SebSpec.AccentSoft
                        else SebSpec.SurfaceLo)
                    .border(1.dp,
                        if (on) SebSpec.Accent else SebSpec.Hairline,
                        RoundedCornerShape(999.dp))
                    .sebModePress { onState(state.copy(
                        effects = if (on) state.effects - e
                            else state.effects + e)) },
                contentAlignment = Alignment.Center,
            ) {
                Text(photoEffectLabel(e),
                    color = if (on) SebSpec.Accent else TextMuted,
                    style = SebType.Label, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
    }
}

/** The five light/colour/sharpness sliders, signed like the
 *  example (+18, −12). */
@Composable
private fun AdjustSliders(state: PhotoEditState,
                          onState: (PhotoEditState) -> Unit) {
    PhotoAdjust.values().forEach { a ->
        val v = when (a) {
            PhotoAdjust.BRIGHTNESS -> state.brightness
            PhotoAdjust.CONTRAST -> state.contrast
            PhotoAdjust.SATURATION -> state.saturation
            PhotoAdjust.WARMTH -> state.warmth
            PhotoAdjust.SHARPNESS -> state.sharpness
        }
        PanelSlider(Settings.tr(a.label, a.labelAr), if (v > 0) "+$v" else "$v",
            v.toFloat(), a.min.toFloat()..a.max.toFloat()) { f ->
            val n = f.roundToInt()
            onState(when (a) {
                PhotoAdjust.BRIGHTNESS -> state.copy(brightness = n)
                PhotoAdjust.CONTRAST -> state.copy(contrast = n)
                PhotoAdjust.SATURATION -> state.copy(saturation = n)
                PhotoAdjust.WARMTH -> state.copy(warmth = n)
                PhotoAdjust.SHARPNESS -> state.copy(sharpness = n)
            })
        }
    }
    Text(Settings.tr("Sharpness is baked in when you save the copy", "الحدة بتتطبق لما تحفظ النسخة"),
        color = TextMuted, style = SebType.Caption, maxLines = 1,
        overflow = TextOverflow.Ellipsis)
}

/** Text overlay: content, colour, size, bold/backdrop; drag on
 *  the photo to place it. */
@Composable
private fun TextPanel(state: PhotoEditState,
                      onState: (PhotoEditState) -> Unit) {
    OutlinedTextField(
        value = state.text,
        onValueChange = { onState(state.copy(text = it)) },
        placeholder = { Text(Settings.tr("Type text…", "اكتب النص…"), color = TextMuted,
            style = SebType.Body) },
        modifier = Modifier.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = TextMain,
            unfocusedTextColor = TextMain,
            focusedBorderColor = SebSpec.AccentLine,
            unfocusedBorderColor = SebSpec.Hairline,
            cursorColor = SebSpec.Accent),
    )
    Spacer(Modifier.height(10.dp))
    ColorDots(state.textColor) { onState(state.copy(textColor = it)) }
    Spacer(Modifier.height(6.dp))
    PanelSlider(Settings.tr("Text size", "حجم النص"), "${(state.textScale * 100).roundToInt()}",
        state.textScale, 0.03f..0.18f) {
        onState(state.copy(textScale = it)) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PhotoChip(Settings.tr("Bold", "عريض"), state.textBold) {
            onState(state.copy(textBold = !state.textBold)) }
        PhotoChip(Settings.tr("Backdrop", "خلفية"), state.textBg) {
            onState(state.copy(textBg = !state.textBg)) }
        if (state.text.isNotEmpty()) PhotoChip(Settings.tr("Clear text", "امسح النص"), false) {
            onState(state.copy(text = "")) }
    }
    Spacer(Modifier.height(8.dp))
    Text(Settings.tr("Drag the text on the photo to place it", "اسحب النص على الصورة لمكانه"),
        color = TextMuted, style = SebType.Caption, maxLines = 1,
        overflow = TextOverflow.Ellipsis)
}

/** Drawing: colour, brush size, undo/clear. Strokes are drawn
 *  on the photo itself and baked into the saved copy. */
@Composable
private fun DrawPanel(
    state: PhotoEditState,
    color: Long,
    onColor: (Long) -> Unit,
    width: Float,
    onWidth: (Float) -> Unit,
    onUndo: () -> Unit,
    onClear: () -> Unit,
) {
    ColorDots(color, onColor)
    Spacer(Modifier.height(6.dp))
    PanelSlider(Settings.tr("Brush", "الفرشة"), "${(width * 1000).roundToInt()}",
        width, 0.004f..0.04f, onWidth)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PhotoChip(Settings.tr("Undo stroke", "تراجع عن خط"), false, onClick = onUndo)
        if (state.strokes.isNotEmpty())
            PhotoChip(Settings.tr("Clear drawing", "امسح الرسم"), false, onClick = onClear)
    }
    Spacer(Modifier.height(8.dp))
    Text(Settings.tr("Draw on the photo with your finger", "ارسم على الصورة بصوبعك"),
        color = TextMuted, style = SebType.Caption, maxLines = 1,
        overflow = TextOverflow.Ellipsis)
}

@Composable
private fun ColorDots(selected: Long, onPick: (Long) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        PhotoTextColors.forEach { c ->
            Box(Modifier.size(36.dp).clip(CircleShape)
                .background(Color(c))
                .border(if (selected == c) 2.dp else 1.dp,
                    if (selected == c) SebSpec.Accent
                    else SebSpec.Hairline, CircleShape)
                .sebModePress { onPick(c) })
        }
    }
}

/** Label + value over one amber slider, the panel's one shape. */
@Composable
private fun PanelSlider(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Row(Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = TextMain, style = SebType.Body,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        Text(valueLabel, color = SebSpec.Accent, style = SebType.Label,
            maxLines = 1)
    }
    SebSlider(value = value, valueRange = range,
        onValueChange = onChange, modifier = Modifier.fillMaxWidth())
}

/** One selectable chip used across the editor panels. */
@Composable
private fun PhotoChip(label: String, on: Boolean,
                      fill: Boolean = false, onClick: () -> Unit) {
    val bg by androidx.compose.animation.animateColorAsState(
        if (on) SebSpec.AccentSoft else SebSpec.SurfaceLo,
        androidx.compose.animation.core.tween(Motion.ms(180)),
        label = "photoChip")
    val line by androidx.compose.animation.animateColorAsState(
        if (on) SebSpec.AccentLine else SebSpec.Hairline,
        androidx.compose.animation.core.tween(Motion.ms(180)),
        label = "photoChipLine")
    Box(
        Modifier.height(40.dp)
            .then(if (fill) Modifier.fillMaxWidth() else Modifier)
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, line, RoundedCornerShape(999.dp))
            .sebModePress(onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (on) SebSpec.Accent else TextMuted,
            style = SebType.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Clips a layer to the left [fraction] of its width — the
 *  before side of the before/after split. */
private class LeftFractionShape(private val fraction: Float) : Shape {
    override fun createOutline(
        size: Size, layoutDirection: LayoutDirection, density: Density,
    ): Outline = Outline.Rectangle(
        Rect(0f, 0f, size.width * fraction.coerceIn(0f, 1f), size.height))
}

/**
 * The hero: the edited photo (geometry baked with the same
 * transform the save path uses, look/adjustments as a colour
 * filter, effects, drawing and text over it). [compare] splits
 * it against the untouched original with a draggable divider;
 * press-and-hold shows the original while held. The bitmap is
 * decoded once per photo, never per frame.
 */
@Composable
fun PhotoHero(
    photo: PhotoItem?,
    state: PhotoEditState,
    holding: Boolean,
    compare: Float?,
    onHolding: (Boolean) -> Unit,
    onDrag: ((Float, Float) -> Unit)? = null,
    onDrawPoint: ((Float, Float, Boolean) -> Unit)? = null,
    onDrawEnd: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var bmp by remember(photo?.id) {
        mutableStateOf<android.graphics.Bitmap?>(null)
    }
    androidx.compose.runtime.LaunchedEffect(photo?.id) {
        bmp = if (photo == null) null else
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                PhotosData.thumb(ctx, photo.uri, 1080)
            }
    }
    var shown by remember(photo?.id) {
        mutableStateOf<android.graphics.Bitmap?>(null) }
    val geoKey = listOf(state.cropAspect, state.cropZoom, state.cropPanX,
        state.cropPanY, state.rotation, state.flipH, state.flipV,
        state.straighten)
    androidx.compose.runtime.LaunchedEffect(bmp, geoKey) {
        val src = bmp
        shown = if (src == null) null else
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                PhotoGeometry.transform(src, state) }
    }
    BoxWithConstraints(
        modifier.background(SebSpec.SurfaceLo)
            .pointerInput(photo?.id, onDrag != null, onDrawPoint != null) {
                when {
                    onDrawPoint != null -> detectDragGestures(
                        onDragStart = { offset ->
                            onDrawPoint(
                                offset.x / size.width,
                                offset.y / size.height, true)
                        },
                        onDragEnd = onDrawEnd,
                        onDragCancel = onDrawEnd,
                    ) { change, _ ->
                        change.consume()
                        onDrawPoint(
                            change.position.x / size.width,
                            change.position.y / size.height, false)
                    }
                    onDrag != null -> detectDragGestures { change, drag ->
                        change.consume()
                        onDrag(drag.x / size.width, drag.y / size.height)
                    }
                    else -> detectTapGestures(
                        onPress = {
                            onHolding(true)
                            tryAwaitRelease()
                            onHolding(false)
                        },
                    )
                }
            }
            // A tap with the Draw tool leaves a dot.
            .pointerInput(photo?.id, onDrawPoint != null) {
                if (onDrawPoint != null) {
                    detectTapGestures(onTap = { offset ->
                        onDrawPoint(
                            offset.x / size.width,
                            offset.y / size.height, true)
                        onDrawEnd()
                    })
                }
            },
    ) {
        val heroMaxWidth = maxWidth
        val heroMaxHeight = maxHeight
        val edited = shown ?: bmp
        val original = bmp
        if (edited != null && !holding) {
            Image(
                bitmap = edited.asImageBitmap(),
                contentDescription = photo?.name ?: "",
                contentScale = ContentScale.Crop,
                colorFilter = ColorFilter.colorMatrix(
                    photoColorMatrix(state)),
                modifier = Modifier.fillMaxSize(),
            )
            PhotoEffectOverlay(state.effects, Modifier.fillMaxSize())
            if (state.strokes.isNotEmpty()) {
                Canvas(Modifier.fillMaxSize()) {
                    state.strokes.forEach { stroke ->
                        val strokeColor = Color(stroke.color)
                        val strokeWidth = stroke.width * size.width
                        if (stroke.points.size == 1) {
                            val p = stroke.points.first()
                            drawCircle(
                                color = strokeColor,
                                radius = strokeWidth / 2f,
                                center = Offset(
                                    p.x * size.width, p.y * size.height))
                        } else {
                            val path = Path()
                            stroke.points.forEachIndexed { i, p ->
                                val x = p.x * size.width
                                val y = p.y * size.height
                                if (i == 0) path.moveTo(x, y)
                                else path.lineTo(x, y)
                            }
                            drawPath(
                                path = path, color = strokeColor,
                                style = Stroke(
                                    width = strokeWidth,
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round))
                        }
                    }
                }
            }
            if (state.text.isNotBlank()) {
                val wPx = constraints.maxWidth
                val hPx = constraints.maxHeight
                Box(Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center) {
                    Text(
                        text = state.text,
                        color = Color(state.textColor),
                        fontSize = (heroMaxWidth.value * state.textScale).sp,
                        fontWeight = if (state.textBold) FontWeight.Bold
                            else FontWeight.Normal,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .offset { IntOffset(
                                ((state.textX - 0.5f) * wPx).roundToInt(),
                                ((state.textY - 0.5f) * hPx).roundToInt()) }
                            .padding(horizontal = 12.dp)
                            .then(if (state.textBg) Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.Black.copy(alpha = 0.45f))
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                                else Modifier),
                    )
                }
            }
        }
        // Before: the untouched original, clipped to the left of
        // the divider (or the whole frame while press-holding).
        val beforeFraction = when {
            holding -> 1f
            compare != null -> compare
            else -> null
        }
        if (original != null && beforeFraction != null) {
            Box(Modifier.fillMaxSize()
                .clip(LeftFractionShape(beforeFraction))) {
                Image(
                    bitmap = original.asImageBitmap(),
                    contentDescription = photo?.name ?: "",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (compare != null && !holding) {
                Box(
                    Modifier.fillMaxHeight().width(2.dp)
                        .offset(x = heroMaxWidth * compare - 1.dp)
                        .background(Color.White.copy(alpha = 0.9f)))
                Box(
                    Modifier.size(40.dp)
                        .offset(
                            x = heroMaxWidth * compare - 20.dp,
                            y = heroMaxHeight / 2 - 20.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .border(1.5.dp,
                            Color.White.copy(alpha = 0.9f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("‹ ›", color = Color.White, fontSize = 15.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1)
                }
                CompareLabel("Before", Alignment.BottomStart)
                CompareLabel("After", Alignment.BottomEnd)
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.CompareLabel(
    label: String,
    alignment: Alignment,
) {
    Text(
        label, color = Color.White, style = SebType.Caption,
        maxLines = 1,
        modifier = Modifier.align(alignment)
            .padding(12.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

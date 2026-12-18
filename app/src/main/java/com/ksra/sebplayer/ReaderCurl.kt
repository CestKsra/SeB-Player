package com.ksra.sebplayer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Paper page fold (v2.6.7 rebuild).
 *
 * One geometry for both directions, seamless at both ends:
 * [t]=0 the turning page ([current]) lies flat covering the
 * screen; [t]=1 it has fully left and [neighbor] is fully
 * revealed — so swapping the page index at either end never
 * jumps. The fold line travels right->left as t grows in an
 * LTR book and left->right in an RTL/Arabic book ([rtl]
 * mirrors the geometry, never the text), passing through
 * the finger's grab height [grabY] with only a gentle tilt
 * (the old build tilted so hard it became a huge blank
 * diagonal slab). Next page: callers animate t 0->1.
 * Previous page: callers animate t 1->0, so the previous page
 * settles into place from the binding side — it is never
 * flipped backward. An incomplete drag simply animates t back to its
 * start value and the page springs to its exact place.
 *
 * The folded flap is the reflection of the cut-off strip across
 * the fold line. On normal/strong devices it shows the turning
 * page's own text mirrored and faint, like print showing
 * through paper; on weak devices it shows paper texture with
 * faint text-lines instead (cheaper, still never a blank slab).
 * Shading: gradient across the flap, a crease highlight, a soft
 * shadow the flap casts on the page beneath, and a shadow band
 * along the fold on the revealed page. Colours derive from the
 * theme background [bg], so dark themes get dark paper.
 */
private fun blendColor(a: Color, b: Color, f: Float): Color = Color(
    a.red + (b.red - a.red) * f,
    a.green + (b.green - a.green) * f,
    a.blue + (b.blue - a.blue) * f, 1f)


/** Sutherland–Hodgman clip of [poly] to the half-plane of line
 *  a->b that contains [keep]. */
private fun clipHalfPlane(poly: List<Offset>, a: Offset, b: Offset,
                          keep: Offset): List<Offset> {
    fun side(p: Offset): Float =
        (b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x)
    val keepSign = if (side(keep) >= 0f) 1f else -1f
    fun inside(p: Offset) = side(p) * keepSign >= -0.01f
    fun intersect(p: Offset, q: Offset): Offset {
        val sp = side(p); val sq = side(q)
        val t = if (sp - sq == 0f) 0f else sp / (sp - sq)
        return Offset(p.x + (q.x - p.x) * t, p.y + (q.y - p.y) * t)
    }
    var out = poly
    if (out.isEmpty()) return out
    val result = mutableListOf<Offset>()
    var prev = out.last(); var prevIn = inside(prev)
    for (cur in out) {
        val curIn = inside(cur)
        if (curIn) {
            if (!prevIn) result.add(intersect(prev, cur))
            result.add(cur)
        } else if (prevIn) result.add(intersect(prev, cur))
        prev = cur; prevIn = curIn
    }
    return result
}

/** Fold-line x at progress [t]: LTR books turn from the
 *  right edge (fold travels right -> left), RTL/Arabic
 *  books from the left edge (fold travels left -> right).
 *  Seamless at both ends either way. */
internal fun readerCurlFoldX(width: Float, t: Float,
        rtl: Boolean): Float {
    val tt = t.coerceIn(0f, 1f)
    return if (rtl) width * tt else width * (1f - tt)
}

/** Gentle fold tilt from the grab height. RTL mirrors the
 *  whole geometry (slope sign included); page content itself
 *  is never mirrored. Weaker tier = calmer. */
private fun curlSlope(gy: Float, rtl: Boolean): Float =
    (gy - 0.5f) * (if (Perf.tier <= 0) 0.08f else 0.16f) *
        (if (rtl) -1f else 1f)

private fun curlLinePoints(w: Float, h: Float, tt: Float,
        gy: Float, slope: Float, rtl: Boolean):
        Pair<Offset, Offset> {
    val px = readerCurlFoldX(w, tt, rtl); val py = gy * h
    return Offset(px + (0f - py) * slope, 0f) to
        Offset(px + (h - py) * slope, h)
}

/** The part of the turning page still lying flat: the binding
 *  side of the fold line (left in LTR, right in RTL). */
private fun curlKeptPoly(w: Float, h: Float, tt: Float,
        gy: Float, slope: Float, rtl: Boolean): List<Offset> {
    val (a, b) = curlLinePoints(w, h, tt, gy, slope, rtl)
    val rect = listOf(Offset(0f, 0f), Offset(w, 0f),
        Offset(w, h), Offset(0f, h))
    return clipHalfPlane(rect, a, b,
        Offset(if (rtl) 2f * w else -w, h / 2f))
}

/** The folded flap: reflection of the cut-off strip across
 *  the fold line. */
private fun curlFlapPoly(w: Float, h: Float, tt: Float,
        gy: Float, slope: Float, rtl: Boolean): List<Offset> {
    val (a, b) = curlLinePoints(w, h, tt, gy, slope, rtl)
    val rect = listOf(Offset(0f, 0f), Offset(w, 0f),
        Offset(w, h), Offset(0f, h))
    val cut = clipHalfPlane(rect, a, b,
        Offset(if (rtl) -w else 2f * w, h / 2f))
    if (cut.size < 3) return emptyList()
    val abx = b.x - a.x; val aby = b.y - a.y
    val len2 = abx * abx + aby * aby
    if (len2 <= 0f) return emptyList()
    return cut.map { p ->
        val s = ((p.x - a.x) * abx + (p.y - a.y) * aby) / len2
        val proj = Offset(a.x + s * abx, a.y + s * aby)
        Offset(2f * proj.x - p.x, 2f * proj.y - p.y)
    }
}

private fun polyPath(poly: List<Offset>): Path = Path().apply {
    if (poly.isNotEmpty()) {
        moveTo(poly[0].x, poly[0].y)
        poly.drop(1).forEach { lineTo(it.x, it.y) }
        close()
    }
}

/** Weak-tier flap texture (faint text-lines + fibres) as
 *  normalised point lists, computed ONCE: the per-frame draw
 *  used to re-run the seeded random walk and issue ~100
 *  individual draw calls every frame of the flip. Batched
 *  drawLines/drawPoints of these lists is the same picture. */
private fun flapTexturePoints():
        Pair<List<Offset>, List<Offset>> {
    var seed = 987654
    fun rnd(): Float {
        seed = seed * 1103515245 + 12345
        return ((seed ushr 16) and 0x7FFF) / 32767f
    }
    val lines = mutableListOf<Offset>()
    var y = 0.06f
    while (y < 0.96f) {
        lines += Offset(0.06f + rnd() * 0.05f, y)
        lines += Offset(0.78f + rnd() * 0.16f, y)
        y += 0.032f
    }
    val dots = List(70) { Offset(rnd(), rnd()) }
    return lines to dots
}

/** Shadow band, flap gradient/texture and crease for one
 *  flip frame. Draw-phase only: callers pass the already-read
 *  [tt]/[gy] so no composition is invalidated by the drag. */
private fun DrawScope.drawCurlOverlay(tt: Float, gy: Float,
        slope: Float, rtl: Boolean, darkPaper: Boolean,
        paperLight: Color, paperMid: Color, paperEdge: Color,
        flapLines: List<Offset>, flapDots: List<Offset>) {
    if (tt <= 0.001f || tt >= 0.999f) return
    val w = size.width; val h = size.height
    val (a, b) = curlLinePoints(w, h, tt, gy, slope, rtl)
    val foldX = readerCurlFoldX(w, tt, rtl)
    // Shadow band the fold casts on the revealed page: right
    // of the fold in LTR, left of it in RTL.
    val band = if (rtl) -30f else 30f
    val path = Path().apply {
        moveTo(a.x, a.y); lineTo(b.x, b.y)
        lineTo(b.x + band, b.y); lineTo(a.x + band, a.y)
        close()
    }
    val lift = sin(PI * tt).toFloat()
    drawPath(path, Brush.linearGradient(
        listOf(Color.Black.copy(alpha = 0.10f + 0.16f * lift),
            Color.Transparent),
        start = Offset(foldX, gy * h),
        end = Offset(foldX + band, gy * h)))
    val flap = curlFlapPoly(w, h, tt, gy, slope, rtl)
    if (flap.size >= 3) {
        if (Perf.tier >= 1) {
            val shadowDx = if (rtl) 7f else -7f
            val sh = Path().apply {
                moveTo(flap[0].x + shadowDx, flap[0].y + 10f)
                flap.drop(1).forEach {
                    lineTo(it.x + shadowDx, it.y + 10f) }
                close()
            }
            drawPath(sh, Color.Black.copy(
                alpha = 0.08f + 0.12f * lift))
        }
        val flapPath = polyPath(flap)
        // Gradient from crease to the flap's free edge (the
        // fore-edge reflected in the fold).
        val tipX = if (rtl) 2f * foldX else 2f * foldX - w
        drawPath(flapPath, Brush.linearGradient(
            listOf(paperLight, paperMid, paperEdge),
            start = Offset(foldX, gy * h),
            end = Offset(tipX, gy * h)))
        if (Perf.tier < 2) {
            // Weak device: faint text-lines + fibres clipped
            // to the flap instead of a second text layout —
            // paper, never a blank slab. Batched: two draw
            // calls, points precomputed once by the caller.
            val ink = if (darkPaper) Color.White
                else Color(0xFF5A4632)
            clipPath(flapPath) {
                drawPoints(
                    flapLines.map { Offset(it.x * w, it.y * h) },
                    PointMode.Lines,
                    ink.copy(alpha = 0.10f), strokeWidth = 5f)
                drawPoints(
                    flapDots.map { Offset(it.x * w, it.y * h) },
                    PointMode.Points, ink.copy(alpha = 0.05f),
                    strokeWidth = 2.8f, cap = StrokeCap.Round)
            }
        }
        drawPath(flapPath, Color.Black.copy(alpha = 0.12f),
            style = Stroke(width = 1.5f))
    }
    // Crease highlight along the fold.
    drawLine(Color.White.copy(
        alpha = if (darkPaper) 0.18f else 0.35f),
        a, b, strokeWidth = 2f)
}

/** Paper colours derived from the theme background, so dark
 *  themes get dark paper. Returns darkPaper + light/mid/edge. */
private fun paperColors(bg: Color):
        Pair<Boolean, Triple<Color, Color, Color>> {
    val darkPaper = (0.299f * bg.red + 0.587f * bg.green +
        0.114f * bg.blue) < 0.45f
    val light = if (darkPaper) blendColor(bg, Color.White, 0.16f)
        else blendColor(bg, Color.White, 0.45f)
    val mid = if (darkPaper) blendColor(bg, Color.White, 0.07f)
        else blendColor(bg, Color(0xFFD9C69A), 0.45f)
    val edge = if (darkPaper) blendColor(bg, Color.Black, 0.25f)
        else blendColor(bg, Color(0xFFB99B62), 0.55f)
    return darkPaper to Triple(light, mid, edge)
}

@Composable
fun CurlBox(t: Float, dir: Int, bg: Color, grabY: Float = 0.85f,
            rtl: Boolean = false,
            neighbor: @Composable () -> Unit,
            current: @Composable () -> Unit) {
    val tt = t.coerceIn(0f, 1f)
    val gy = grabY.coerceIn(0.08f, 0.94f)
    val slope = curlSlope(gy, rtl)
    val (darkPaper, paper) = paperColors(bg)
    val (flapLines, flapDots) = remember { flapTexturePoints() }
    Box(Modifier.fillMaxSize().background(bg)) {
        if (tt > 0.001f) neighbor()
        if (tt < 0.999f) {
            Box(Modifier.fillMaxSize().clip(GenericShape { size, _ ->
                val poly = curlKeptPoly(size.width, size.height,
                    tt, gy, slope, rtl)
                if (poly.isNotEmpty()) {
                    moveTo(poly[0].x, poly[0].y)
                    poly.drop(1).forEach { lineTo(it.x, it.y) }
                    close()
                }
            })) { current() }
        }
        if (tt > 0.001f && tt < 0.999f) {
            Canvas(Modifier.fillMaxSize()) {
                drawCurlOverlay(tt, gy, slope, rtl, darkPaper,
                    paper.first, paper.second, paper.third,
                    flapLines, flapDots)
            }
            if (Perf.tier >= 2) {
                // Mirrored, faint print showing through the
                // paper: the turning page reflected across
                // the fold line, clipped to the flap.
                Box(Modifier.fillMaxSize().clip(
                    GenericShape { size, _ ->
                        val poly = curlFlapPoly(size.width,
                            size.height, tt, gy, slope, rtl)
                        if (poly.isNotEmpty()) {
                            moveTo(poly[0].x, poly[0].y)
                            poly.drop(1).forEach {
                                lineTo(it.x, it.y) }
                            close()
                        }
                    })) {
                    Box(Modifier.fillMaxSize()
                        .graphicsLayer { alpha = 0.34f }
                        .drawWithContent {
                            val w = size.width; val h = size.height
                            val px = readerCurlFoldX(w, tt, rtl)
                            val py = gy * h
                            val inv = 1f / kotlin.math.sqrt(
                                slope * slope + 1f)
                            val ux = slope * inv; val uy = inv
                            val m00 = 2f * ux * ux - 1f
                            val m01 = 2f * ux * uy
                            val m11 = 2f * uy * uy - 1f
                            val matrix = Matrix().apply {
                                this[0, 0] = m00; this[0, 1] = m01
                                this[1, 0] = m01; this[1, 1] = m11
                                this[0, 3] = px - (m00 * px + m01 * py)
                                this[1, 3] = py - (m01 * px + m11 * py)
                            }
                            withTransform({ transform(matrix) }) {
                                this@drawWithContent.drawContent()
                            }
                        }) { current() }
                }
            }
        }
    }
}

/**
 * Same fold as [CurlBox], but [t]/[grabY] are read ONLY in
 * the draw phase. The Float version recomposed both full
 * pages (text layout, paper texture, clip shape) on every
 * drag/animation frame — the page-turn lag on weak phones.
 * Here the drag value invalidates drawing only: pages sit in
 * their own graphics layers (raster/display-list cached),
 * the kept-page clip and flap are drawWithContent/drawWithCache,
 * and composition runs once when the flip starts/ends.
 * Callers compose this only while a flip is active and show
 * the plain page at rest; geometry is seamless at t=0/1, so
 * entering/leaving never jumps. The fold still follows the
 * finger exactly — [t] is the same drag progress.
 */
@Composable
fun CurlBoxLive(t: () -> Float, dir: Int, bg: Color,
            grabY: () -> Float = { 0.85f },
            rtl: Boolean = false,
            neighbor: @Composable () -> Unit,
            current: @Composable () -> Unit) {
    val (darkPaper, paper) = paperColors(bg)
    Box(Modifier.fillMaxSize().background(bg)) {
        // Revealed page underneath, layer-cached.
        Box(Modifier.fillMaxSize().graphicsLayer { }) {
            neighbor()
        }
        // Turning page, clipped to the kept side of the fold
        // in the draw phase; the page itself is layer-cached
        // so only the clip moves per frame.
        Box(Modifier.fillMaxSize().drawWithContent {
            val tt = t().coerceIn(0f, 1f)
            val gy = grabY().coerceIn(0.08f, 0.94f)
            val poly = curlKeptPoly(size.width, size.height,
                tt, gy, curlSlope(gy, rtl), rtl)
            if (poly.size >= 3) clipPath(polyPath(poly)) {
                this@drawWithContent.drawContent() }
        }) {
            Box(Modifier.fillMaxSize().graphicsLayer { }) {
                current()
            }
        }
        // Shadow band + flap + crease. Texture points are
        // cached per size; t is read in onDrawBehind only.
        Box(Modifier.fillMaxSize().drawWithCache {
            val (lines, dots) = flapTexturePoints()
            onDrawBehind {
                val tt = t().coerceIn(0f, 1f)
                val gy = grabY().coerceIn(0.08f, 0.94f)
                drawCurlOverlay(tt, gy, curlSlope(gy, rtl), rtl,
                    darkPaper, paper.first, paper.second,
                    paper.third, lines, dots)
            }
        }) { }
        if (Perf.tier >= 2) {
            // Mirrored print through the paper, clipped to
            // the flap — clip + reflection in draw phase.
            Box(Modifier.fillMaxSize()
                .graphicsLayer { alpha = 0.34f }
                .drawWithContent {
                    val tt = t().coerceIn(0f, 1f)
                    if (tt <= 0.001f || tt >= 0.999f)
                        return@drawWithContent
                    val gy = grabY().coerceIn(0.08f, 0.94f)
                    val slope = curlSlope(gy, rtl)
                    val w = size.width; val h = size.height
                    val flap = curlFlapPoly(w, h, tt, gy, slope,
                        rtl)
                    if (flap.size < 3) return@drawWithContent
                    val px = readerCurlFoldX(w, tt, rtl)
                    val py = gy * h
                    val inv = 1f / kotlin.math.sqrt(
                        slope * slope + 1f)
                    val ux = slope * inv; val uy = inv
                    val m00 = 2f * ux * ux - 1f
                    val m01 = 2f * ux * uy
                    val m11 = 2f * uy * uy - 1f
                    val matrix = Matrix().apply {
                        this[0, 0] = m00; this[0, 1] = m01
                        this[1, 0] = m01; this[1, 1] = m11
                        this[0, 3] = px - (m00 * px + m01 * py)
                        this[1, 3] = py - (m01 * px + m11 * py)
                    }
                    clipPath(polyPath(flap)) {
                        withTransform({ transform(matrix) }) {
                            this@drawWithContent.drawContent()
                        }
                    }
                }) {
                Box(Modifier.fillMaxSize().graphicsLayer { }) {
                    current()
                }
            }
        }
    }
}

/** Bookmark ribbon hanging from the top edge of the page,
 *  notched like a real ribbon marker. */
@Composable
fun BookmarkRibbon(modifier: Modifier = Modifier) {
    Canvas(modifier.width(22.dp).height(58.dp)) {
        val w = size.width; val h = size.height
        val ribbon = Path().apply {
            moveTo(0f, 0f); lineTo(w, 0f); lineTo(w, h)
            lineTo(w / 2f, h * 0.82f); lineTo(0f, h); close()
        }
        drawPath(ribbon, Brush.horizontalGradient(listOf(
            Color(0xFFB84A39), Color(0xFFD96C5A),
            Color(0xFF9E3B2C))))
        drawLine(Color.Black.copy(alpha = 0.18f),
            Offset(w, 0f), Offset(w, h), strokeWidth = 2f)
    }
}

/** Paper texture: faint deterministic fibres/dots.
 *  Points and gradient brushes are built once per size in
 *  drawWithCache and drawn as ONE batched drawPoints call;
 *  the old Canvas re-ran the seeded walk and issued up to
 *  220 drawCircle calls on every flip frame (two pages at
 *  once). Same picture, static cost. */
@Composable
fun PaperTexture(dark: Boolean, rtl: Boolean = false) {
    Box(Modifier.fillMaxSize().drawWithCache {
        val col = if (dark) Color.White else Color(0xFF8A6D3B)
        var seed = 1234567
        fun rnd(): Float {
            seed = seed * 1103515245 + 12345
            return ((seed ushr 16) and 0x7FFF) / 32767f
        }
        val w = size.width; val h = size.height
        val points = List(if (Perf.tier <= 0) 90 else 220) {
            Offset(rnd() * w, rnd() * h) }
        // Spine shadow on the binding edge (right in RTL),
        // fore-edge light on the opposite side, and a soft
        // top/bottom vignette — the page reads as paper in
        // a bound book, not a flat rectangle.
        val spine = if (rtl) Brush.horizontalGradient(listOf(
                Color.Transparent,
                Color.Black.copy(alpha = 0.22f)),
                startX = w - 40f, endX = w)
            else Brush.horizontalGradient(listOf(
                Color.Black.copy(alpha = 0.22f),
                Color.Transparent),
                startX = 0f, endX = 40f)
        val fore = if (rtl) Brush.horizontalGradient(listOf(
                Color.Black.copy(alpha = 0.07f),
                Color.Transparent),
                startX = 0f, endX = 16f)
            else Brush.horizontalGradient(listOf(
                Color.Transparent,
                Color.Black.copy(alpha = 0.07f)),
                startX = w - 16f, endX = w)
        val vignette = Brush.verticalGradient(listOf(
            Color.Black.copy(alpha = 0.06f), Color.Transparent,
            Color.Transparent,
            Color.Black.copy(alpha = 0.08f)))
        onDrawBehind {
            drawPoints(points, PointMode.Points,
                col.copy(alpha = 0.035f), strokeWidth = 2.8f,
                cap = StrokeCap.Round)
            drawRect(spine)
            drawRect(fore)
            drawRect(vignette)
        }
    }) { }
}

/** Illustrated test-book art (bundled, drawn in code — no
 *  copyrighted assets). Each page a different little scene. */
@Composable
fun TestBookArt(kind: Int, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val gold = Settings.accent; val ink = Color(0xFF3A2E1E)
        when (kind % 8) {
            0 -> { // cover: moon, stars, open book
                drawRect(Brush.verticalGradient(listOf(
                    Color(0xFF1B2436), Color(0xFF3A2E4A))))
                var seed = 42
                repeat(70) {
                    seed = seed * 1103515245 + 12345
                    val x = ((seed ushr 16) and 0x7FFF) / 32767f * w
                    seed = seed * 1103515245 + 12345
                    val y = ((seed ushr 16) and 0x7FFF) / 32767f * h * 0.7f
                    drawCircle(Color.White.copy(alpha = 0.8f), 2f, Offset(x, y))
                }
                drawCircle(Color(0xFFF3E7CF), w * 0.13f,
                    Offset(w * 0.72f, h * 0.24f))
                drawCircle(Color(0xFF232B40), w * 0.115f,
                    Offset(w * 0.77f, h * 0.21f))
                val book = Path().apply {
                    moveTo(w * 0.18f, h * 0.78f)
                    quadraticBezierTo(w * 0.36f, h * 0.68f, w * 0.5f, h * 0.76f)
                    quadraticBezierTo(w * 0.64f, h * 0.68f, w * 0.82f, h * 0.78f)
                    lineTo(w * 0.82f, h * 0.92f)
                    quadraticBezierTo(w * 0.64f, h * 0.84f, w * 0.5f, h * 0.90f)
                    quadraticBezierTo(w * 0.36f, h * 0.84f, w * 0.18f, h * 0.92f)
                    close()
                }
                drawPath(book, Color(0xFFF3E7CF))
                drawLine(gold, Offset(w * 0.5f, h * 0.76f),
                    Offset(w * 0.5f, h * 0.90f), strokeWidth = 3f)
            }
            1 -> { // lighthouse
                drawRect(Brush.verticalGradient(listOf(
                    Color(0xFFF6D9A8), Color(0xFFF3E7CF))))
                drawCircle(gold, w * 0.10f, Offset(w * 0.82f, h * 0.18f))
                val tower = Path().apply {
                    moveTo(w * 0.42f, h * 0.92f); lineTo(w * 0.47f, h * 0.30f)
                    lineTo(w * 0.58f, h * 0.30f); lineTo(w * 0.63f, h * 0.92f)
                    close()
                }
                drawPath(tower, Color(0xFFB84A39))
                drawRect(Color.White, Offset(w * 0.455f, h * 0.48f),
                    androidx.compose.ui.geometry.Size(w * 0.14f, h * 0.10f))
                drawRect(ink, Offset(w * 0.45f, h * 0.20f),
                    androidx.compose.ui.geometry.Size(w * 0.15f, h * 0.10f))
                drawPath(Path().apply {
                    moveTo(w * 0.60f, h * 0.25f); lineTo(w * 0.98f, h * 0.12f)
                    lineTo(w * 0.98f, h * 0.38f); close()
                }, gold.copy(alpha = 0.35f))
                repeat(4) { i ->
                    drawArc(Color(0xFF4A7FA5), 0f, 180f, false,
                        Offset(w * (0.05f + i * 0.24f), h * 0.88f),
                        androidx.compose.ui.geometry.Size(w * 0.22f, h * 0.10f),
                        style = Stroke(width = 4f))
                }
            }
            2 -> { // whale + waves
                drawRect(Brush.verticalGradient(listOf(
                    Color(0xFFBFE3EA), Color(0xFF6FA8C4))))
                drawOval(Color(0xFF33566E),
                    Offset(w * 0.18f, h * 0.38f),
                    androidx.compose.ui.geometry.Size(w * 0.62f, h * 0.30f))
                drawPath(Path().apply {
                    moveTo(w * 0.78f, h * 0.48f)
                    quadraticBezierTo(w * 0.95f, h * 0.30f, w * 0.92f, h * 0.52f)
                    quadraticBezierTo(w * 0.86f, h * 0.60f, w * 0.78f, h * 0.58f)
                    close()
                }, Color(0xFF33566E))
                drawCircle(Color.White, 5f, Offset(w * 0.30f, h * 0.50f))
                repeat(5) { i ->
                    drawArc(Color.White.copy(alpha = 0.8f), 0f, 180f, false,
                        Offset(w * (0.02f + i * 0.20f), h * 0.74f),
                        androidx.compose.ui.geometry.Size(w * 0.18f, h * 0.09f),
                        style = Stroke(width = 4f))
                }
                repeat(3) { i ->
                    drawCircle(Color.White.copy(alpha = 0.7f), 4f + i * 2f,
                        Offset(w * 0.42f, h * (0.30f - i * 0.07f)))
                }
            }
            3 -> { // forest
                drawRect(Brush.verticalGradient(listOf(
                    Color(0xFFEAF2DC), Color(0xFFCFE3B8))))
                drawCircle(gold, w * 0.09f, Offset(w * 0.16f, h * 0.16f))
                listOf(0.22f to 0.55f, 0.48f to 0.75f, 0.74f to 0.60f)
                    .forEach { (x, s) ->
                        drawRect(Color(0xFF6B4A2B),
                            Offset(w * x - 5f, h * (0.95f - s * 0.35f)),
                            androidx.compose.ui.geometry.Size(10f, h * s * 0.35f))
                        repeat(3) { i ->
                            val tw = w * s * (0.34f - i * 0.07f)
                            val ty = h * (0.95f - s * (0.30f + i * 0.22f))
                            drawPath(Path().apply {
                                moveTo(w * x - tw / 2, ty)
                                lineTo(w * x + tw / 2, ty)
                                lineTo(w * x, ty - h * s * 0.30f); close()
                            }, Color(0xFF3E6B3A))
                        }
                    }
            }
            4 -> { // rocket
                drawRect(Brush.verticalGradient(listOf(
                    Color(0xFF141B2E), Color(0xFF2A3A5E))))
                var seed = 7
                repeat(50) {
                    seed = seed * 1103515245 + 12345
                    val x = ((seed ushr 16) and 0x7FFF) / 32767f * w
                    seed = seed * 1103515245 + 12345
                    val y = ((seed ushr 16) and 0x7FFF) / 32767f * h
                    drawCircle(Color.White.copy(alpha = 0.75f), 2f, Offset(x, y))
                }
                drawOval(Color.White, Offset(w * 0.40f, h * 0.14f),
                    androidx.compose.ui.geometry.Size(w * 0.20f, h * 0.52f))
                drawCircle(Color(0xFF4A7FA5), w * 0.045f,
                    Offset(w * 0.50f, h * 0.34f))
                drawPath(Path().apply {
                    moveTo(w * 0.40f, h * 0.58f); lineTo(w * 0.26f, h * 0.76f)
                    lineTo(w * 0.42f, h * 0.72f); close()
                }, Color(0xFFB84A39))
                drawPath(Path().apply {
                    moveTo(w * 0.60f, h * 0.58f); lineTo(w * 0.74f, h * 0.76f)
                    lineTo(w * 0.58f, h * 0.72f); close()
                }, Color(0xFFB84A39))
                drawPath(Path().apply {
                    moveTo(w * 0.44f, h * 0.68f)
                    quadraticBezierTo(w * 0.50f, h * 0.98f, w * 0.56f, h * 0.68f)
                    close()
                }, gold)
            }
            5 -> { // garden
                drawRect(Brush.verticalGradient(listOf(
                    Color(0xFFFDF3D8), Color(0xFFF3E7CF))))
                drawCircle(gold, w * 0.10f, Offset(w * 0.84f, h * 0.16f))
                listOf(0.20f to Color(0xFFD96C8A), 0.42f to Color(0xFFB84A39),
                    0.64f to Color(0xFF8A6BC4), 0.84f to Color(0xFFE08A3C))
                    .forEach { (x, c) ->
                        drawLine(Color(0xFF3E6B3A), Offset(w * x, h * 0.95f),
                            Offset(w * x, h * 0.55f), strokeWidth = 5f)
                        repeat(6) { i ->
                            val a = i * PI / 3
                            drawCircle(c, w * 0.045f, Offset(
                                w * x + (cos(a) * w * 0.055f).toFloat(),
                                h * 0.48f + (sin(a) * w * 0.055f).toFloat()))
                        }
                        drawCircle(gold, w * 0.035f, Offset(w * x, h * 0.48f))
                    }
                drawRect(Color(0xFF9CC184), Offset(0f, h * 0.92f),
                    androidx.compose.ui.geometry.Size(w, h * 0.08f))
            }
            6 -> { // castle
                drawRect(Brush.verticalGradient(listOf(
                    Color(0xFFF6D9A8), Color(0xFFF3E7CF))))
                drawRect(Color(0xFF8A7A63), Offset(w * 0.30f, h * 0.42f),
                    androidx.compose.ui.geometry.Size(w * 0.40f, h * 0.50f))
                drawRect(Color(0xFF77664F), Offset(w * 0.18f, h * 0.30f),
                    androidx.compose.ui.geometry.Size(w * 0.14f, h * 0.62f))
                drawRect(Color(0xFF77664F), Offset(w * 0.68f, h * 0.30f),
                    androidx.compose.ui.geometry.Size(w * 0.14f, h * 0.62f))
                listOf(0.25f, 0.75f).forEach { x ->
                    drawPath(Path().apply {
                        moveTo(w * (x - 0.09f), h * 0.30f)
                        lineTo(w * (x + 0.09f), h * 0.30f)
                        lineTo(w * x, h * 0.14f); close()
                    }, Color(0xFFB84A39))
                }
                drawArc(ink, 180f, 180f, true, Offset(w * 0.43f, h * 0.66f),
                    androidx.compose.ui.geometry.Size(w * 0.14f, h * 0.26f))
                drawPath(Path().apply {
                    moveTo(w * 0.50f, h * 0.42f); lineTo(w * 0.50f, h * 0.24f)
                    lineTo(w * 0.62f, h * 0.28f); lineTo(w * 0.50f, h * 0.32f)
                    close()
                }, gold)
            }
            else -> { // sunrise hills
                drawRect(Brush.verticalGradient(listOf(
                    Color(0xFFF9C784), Color(0xFFF3E7CF))))
                drawCircle(Color(0xFFE08A3C), w * 0.14f,
                    Offset(w * 0.5f, h * 0.62f))
                drawPath(Path().apply {
                    moveTo(0f, h); lineTo(0f, h * 0.72f)
                    quadraticBezierTo(w * 0.3f, h * 0.52f, w * 0.62f, h * 0.74f)
                    quadraticBezierTo(w * 0.85f, h * 0.88f, w, h * 0.78f)
                    lineTo(w, h); close()
                }, Color(0xFF7A9B5E))
                drawPath(Path().apply {
                    moveTo(0f, h); lineTo(0f, h * 0.86f)
                    quadraticBezierTo(w * 0.4f, h * 0.68f, w, h * 0.90f)
                    lineTo(w, h); close()
                }, Color(0xFF5E7F47))
            }
        }
    }
}

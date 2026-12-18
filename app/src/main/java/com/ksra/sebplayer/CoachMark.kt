package com.ksra.sebplayer

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.sqrt

/*
 * Shared coach-mark tour, visually identical to the main CoachTour in
 * MainActivity, but driven by the REAL on-screen bounds of each
 * target element instead of computed dp positions. Targets register
 * themselves with [coachTarget]; the tour overlay registers its own
 * root offset so bounds line up even when the screen is not at the
 * window origin.
 *
 * Pointer design (v2.6.8 redesign, Shehab: the old big double
 * chevron floating over Continue Watching was ugly): NO chevrons.
 * A slim curved arrow grows out of the label bubble's edge and
 * sweeps to a soft arrowhead that stops just short of a thin ring
 * hugging the target's exact bounds (+ small pad). The bubble sits
 * ADJACENT to the target (above or below, whichever has room), so
 * the arrow is short and never crosses content or covers the
 * target. Each tutorial topic has its own [PointerStyle] accent +
 * motif detail matching its place in the app (see Tutorials.kt).
 * Arabic mirrors the curve's reading-start side and slide
 * direction. Weak devices / animations off: static arrow + ring,
 * fade only, no infinite work.
 */

/** True while any tutorial overlay is up: bottom nav + mini-card
 *  hide so spotlights are never clipped by them. */
object TutorialState { var active by mutableStateOf(false) }

/**
 * Per-topic pointer identity. Accents match the Tutorials hub
 * topics exactly; CINEMATIC follows the user's own accent colour.
 * Motif details are drawn in [AnimatedSpotlight]: subtitle pill
 * around the head, QR corner brackets, paper fold tick, dashed
 * update ring, equalizer travelling dots, seek echo head, and a
 * deliberately discreet lock (thin, no glow, no travelling dot).
 */
enum class PointerStyle(val accent: Color, val discreet: Boolean = false) {
    CINEMATIC(Color(0xFFE3B96B)),          // cinematic gold (user accent)
    NETFLIX(Color(0xFFE4574D)),            // profiles red
    SUBTITLE(Color(0xFF6EC1E4)),           // subtitle-pill sky
    SEEK(Color(0xFFF0B24A)),               // player amber
    PAPER(Color(0xFFD9B380)),              // book paper tan
    EQUALIZER(Color(0xFFE58BB1)),          // music pink
    OWL(Color(0xFF4FD1A5)),                // arcade owl teal
    LOCK(Color(0xFF8FA3B8), discreet = true), // vault slate, quiet
    DOWNLOADS(Color(0xFF6EA8E4)),          // downloads blue
    UPDATE(Color(0xFF7BD88F)),             // update green
    QR(Color(0xFFE8C87A)),                 // backup QR gold
    GRID(Color(0xFF7BD88F)),               // mode-grid green
    CLOUD(Color(0xFF6EC1E4)),              // Drive-cloud sky
    SEARCH(Color(0xFFF0B24A));             // search amber

    fun resolvedAccent(): Color =
        if (this == CINEMATIC) Amber else accent
}

/** Default style for the existing section tours, so their callers
 *  get the topic look without wiring; an explicit style wins. */
fun pointerStyleForTitle(introTitle: String): PointerStyle =
    when (introTitle.trim().lowercase()) {
        "vault" -> PointerStyle.LOCK
        "music" -> PointerStyle.EQUALIZER
        "browser", "downloads", "services", "network & cast" ->
            PointerStyle.DOWNLOADS
        "achievements", "arcade" -> PointerStyle.OWL
        "profiles & users", "profiles" -> PointerStyle.NETFLIX
        "captions", "subtitles" -> PointerStyle.SUBTITLE
        "books" -> PointerStyle.PAPER
        "backup" -> PointerStyle.QR
        "updates", "check for updates" -> PointerStyle.UPDATE
        "player" -> PointerStyle.SEEK
        "cloud" -> PointerStyle.CLOUD
        "search" -> PointerStyle.SEARCH
        "films", "files", "photos", "home" -> PointerStyle.GRID
        else -> PointerStyle.CINEMATIC
    }

data class CoachStep(
    val title: String,
    val body: String,
    /** Key into the bounds map; null = centred spotlight. */
    val targetKey: String? = null,
    /** Extra spotlight padding around the target, dp (small: the
     *  ring hugs the real bounds). */
    val padDp: Float = 4f,
    /** Per-step pointer style; null = the tour's style. */
    val style: PointerStyle? = null
)

/** Register this element's real bounds (root coordinates) under
 *  [key]. The entry is REMOVED when the element leaves the
 *  composition or detaches: stale bounds used to survive tab
 *  switches, so a tour spotlighted the empty place where a
 *  button used to be. */
fun Modifier.coachTarget(bounds: MutableMap<String, Rect>,
                         key: String): Modifier =
    this.then(Modifier.onGloballyPositioned { coords ->
        if (!coords.isAttached) {
            bounds.remove(key)
            return@onGloballyPositioned
        }
        val pos = coords.positionInRoot()
        val rect = Rect(pos.x, pos.y,
            pos.x + coords.size.width, pos.y + coords.size.height)
        if (bounds[key] != rect) bounds[key] = rect
    }).then(Modifier.composed {
        DisposableEffect(key) {
            onDispose { bounds.remove(key) }
        }
        Modifier
    })

/** Where the label bubble goes: its top edge (px, overlay coords)
 *  and whether it sits above the target (arrow points down). */
data class BubblePlacement(val topPx: Float, val aboveTarget: Boolean)

/**
 * Place the bubble ADJACENT to the target — just above it when
 * there is room (bottom tabs, lower-half targets), just below it
 * otherwise (header icons) — leaving a ~46dp gap for the slim
 * arrow. The bubble never covers the target; only when neither
 * side fits (very short screen / very tall bubble) does it anchor
 * to the roomier screen edge and the arrow spans the rest.
 * [bottomReservePx] keeps the bubble clear of e.g. the bottom nav
 * when the nav stays visible (main tour).
 */
fun placeBubble(rootHPx: Float, target: Rect?, bubbleHPx: Float,
                density: Float, bottomReservePx: Float = 0f): BubblePlacement {
    fun dp(v: Float) = v * density
    val topPad = dp(24f)
    val bottomPad = dp(24f) + bottomReservePx
    val gap = dp(46f)
    val maxTop = (rootHPx - bottomPad - bubbleHPx).coerceAtLeast(topPad)
    if (target == null)
        return BubblePlacement(maxTop, aboveTarget = false)
    val need = bubbleHPx + gap
    val spaceAbove = target.top - topPad
    val spaceBelow = rootHPx - bottomPad - target.bottom
    return when {
        spaceAbove >= need &&
            (spaceBelow < need || target.center.y > rootHPx / 2f) ->
            BubblePlacement(target.top - gap - bubbleHPx, aboveTarget = true)
        spaceBelow >= need ->
            BubblePlacement(target.bottom + gap, aboveTarget = false)
        spaceAbove >= spaceBelow ->
            BubblePlacement(
                minOf(topPad, target.top - dp(24f) - bubbleHPx)
                    .coerceAtLeast(dp(12f)), aboveTarget = true)
        else -> BubblePlacement(maxTop, aboveTarget = false)
    }
}

/**
 * Adaptive spotlight shared by EVERY tutorial (main, Music, Browser,
 * Achievements, Vault, Contact): the hole morphs smoothly between
 * steps and hugs the target's exact bounds (+ small pad) as a
 * rounded rect — never an oversized circle. A thin accent ring +
 * soft pulse marks the target; a slim curved arrow sweeps from
 * [anchor] (the label bubble's edge, supplied by the tour so the
 * arrow is visibly attached to the bubble) to a soft arrowhead
 * stopping just short of the ring. The arrow never covers the
 * target and, because the bubble is placed adjacent, stays short.
 * [stepKey] replays a gentle fade-in per step. Weak devices /
 * animations off: everything static, no infinite loops.
 */
@Composable
fun AnimatedSpotlight(targetRect: Rect, cornerRadiusPx: Float,
                      modifier: Modifier = Modifier,
                      accent: Color? = null,
                      showArrow: Boolean = true,
                      style: PointerStyle = PointerStyle.CINEMATIC,
                      anchor: Offset? = null,
                      arrowFromAbove: Boolean? = null,
                      stepKey: Any? = null) {
    val density = LocalDensity.current.density
    fun dp(v: Float) = v * density
    val col = accent ?: style.resolvedAccent()
    val animate = Settings.animationsOn
    val dur = if (animate) Motion.screenMs + 160 else 0
    val ease = FastOutSlowInEasing
    val left by animateFloatAsState(targetRect.left, tween(dur, easing = ease), label = "spotL")
    val top by animateFloatAsState(targetRect.top, tween(dur, easing = ease), label = "spotT")
    val right by animateFloatAsState(targetRect.right, tween(dur, easing = ease), label = "spotR")
    val bottom by animateFloatAsState(targetRect.bottom, tween(dur, easing = ease), label = "spotB")
    val corner by animateFloatAsState(cornerRadiusPx, tween(dur, easing = ease), label = "spotC")
    val accentAnim by animateColorAsState(col, tween(dur), label = "spotAccent")
    // Pulse (ring) + bounce (arrowhead) + per-step fade. Read inside
    // the draw phase only; loops stop entirely when animations are
    // off / on weak devices instead of recomposing forever.
    val pulse = remember { Animatable(0f) }
    val bounce = remember { Animatable(0f) }
    val fade = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(animate) {
        if (!animate) { pulse.snapTo(0f); bounce.snapTo(0f); return@LaunchedEffect }
        launch {
            while (true) {
                pulse.snapTo(0f)
                pulse.animateTo(1f, tween(1600, easing = LinearEasing))
            }
        }
        launch {
            while (true) {
                bounce.animateTo(1f, tween(700, easing = FastOutSlowInEasing))
                bounce.animateTo(0f, tween(700, easing = FastOutSlowInEasing))
            }
        }
    }
    LaunchedEffect(stepKey, animate) {
        if (!animate) { fade.snapTo(1f); return@LaunchedEffect }
        fade.snapTo(0.25f)
        fade.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
    }
    // Reading direction: in-app Arabic and/or an RTL layout both
    // mirror the curve's start side and bow.
    val arabic = Settings.isArabic ||
        LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(modifier.fillMaxSize()) {
        // Marker sizes fit the target exactly and never clip at
        // screen edges: clamp the spotlight rect inside the canvas
        // with a 2dp safety inset (ring/pulse/brackets draw inside).
        val inset = dp(2f)
        val rect = Rect(
            left.coerceIn(inset, (size.width - inset).coerceAtLeast(inset)),
            top.coerceIn(inset, (size.height - inset).coerceAtLeast(inset)),
            right.coerceIn(inset, (size.width - inset).coerceAtLeast(inset)),
            bottom.coerceIn(inset, (size.height - inset).coerceAtLeast(inset)))
        val cr = CornerRadius(corner.coerceAtMost(minOf(rect.width, rect.height) / 2f))
        val hole = Path().apply {
            fillType = PathFillType.EvenOdd
            addRect(Rect(0f, 0f, size.width, size.height))
            addRoundRect(RoundRect(rect, cr))
        }
        drawPath(hole, Color.Black.copy(alpha = 0.78f))
        val a = accentAnim
        val alpha = fade.value
        if (animate && !style.discreet) {
            // Soft pulse expanding a few dp from the exact bounds.
            val edgeRoom = minOf(rect.left, rect.top,
                size.width - rect.right, size.height - rect.bottom)
            val grow = pulse.value * minOf(dp(3.5f),
                (edgeRoom - dp(1f)).coerceAtLeast(0f))
            val ring = Rect(rect.left - grow, rect.top - grow,
                rect.right + grow, rect.bottom + grow)
            drawRoundRect(a.copy(alpha = (1f - pulse.value) * 0.32f * alpha),
                topLeft = ring.topLeft, size = ring.size,
                cornerRadius = CornerRadius(cr.x + grow),
                style = Stroke(width = dp(1.6f)))
        }
        // Halo + exact-bounds ring (slim; Netflix a touch bolder,
        // lock deliberately quiet).
        if (!style.discreet) drawRoundRect(a.copy(alpha = 0.16f * alpha),
            topLeft = rect.topLeft, size = rect.size, cornerRadius = cr,
            style = Stroke(width = dp(5.5f)))
        val ringWidth = dp(when (style) {
            PointerStyle.NETFLIX -> 2.4f
            PointerStyle.LOCK -> 1.6f
            else -> 2f
        })
        if (style == PointerStyle.UPDATE) {
            // Dashed ring slowly marching, like a progress ring.
            drawRoundRect(a.copy(alpha = alpha), topLeft = rect.topLeft,
                size = rect.size, cornerRadius = cr,
                style = Stroke(width = ringWidth,
                    pathEffect = PathEffect.dashPathEffect(
                        floatArrayOf(dp(7f), dp(5f)),
                        if (animate) -pulse.value * dp(12f) else 0f)))
        } else {
            drawRoundRect(a.copy(alpha = (if (style.discreet) 0.85f else 1f) * alpha),
                topLeft = rect.topLeft, size = rect.size,
                cornerRadius = cr, style = Stroke(width = ringWidth))
        }
        if (style == PointerStyle.QR) {
            // QR finder-frame corner brackets just outside the ring.
            val off = minOf(dp(4f), (minOf(rect.left, rect.top,
                size.width - rect.right, size.height - rect.bottom)
                - dp(2f)).coerceAtLeast(dp(1f)))
            val arm = minOf(dp(13f),
                minOf(rect.width, rect.height) * 0.32f)
                .coerceAtLeast(dp(6f))
            val x0 = rect.left - off; val x1 = rect.right + off
            val y0 = rect.top - off; val y1 = rect.bottom + off
            listOf(x0 to y0, x1 to y0, x0 to y1, x1 to y1).forEach { (px, py) ->
                val dx = if (px == x0) 1f else -1f
                val dy = if (py == y0) 1f else -1f
                drawLine(a.copy(alpha = alpha), Offset(px, py),
                    Offset(px + dx * arm, py), dp(2.4f), StrokeCap.Round)
                drawLine(a.copy(alpha = alpha), Offset(px, py),
                    Offset(px, py + dy * arm), dp(2.4f), StrokeCap.Round)
            }
        }
        if (style == PointerStyle.PAPER) {
            // Tiny page-fold tick at the reading-end top corner
            // (right in LTR, left in Arabic).
            val s = dp(11f)
            val fx = if (arabic) rect.left else rect.right
            val dirX = if (arabic) 1f else -1f
            val fold = Path().apply {
                moveTo(fx, rect.top)
                lineTo(fx + dirX * s, rect.top)
                lineTo(fx, rect.top + s)
                close()
            }
            drawPath(fold, a.copy(alpha = 0.85f * alpha))
        }
        if (!showArrow) return@Canvas

        // ---- Slim curved arrow: bubble edge -> just short of ring.
        // Explicit side from the tour's placement, so the head
        // never flips while the bubble glides between steps.
        val fromAbove = arrowFromAbove ?:
            (anchor == null || anchor.y <= rect.top)
        val headX = rect.center.x.coerceIn(dp(24f),
            (size.width - dp(24f)).coerceAtLeast(dp(24f)))
        val dirY = if (fromAbove) 1f else -1f
        val nudge = if (animate)
            bounce.value * dp(if (style == PointerStyle.OWL) 3.5f else 2.5f)
            else 0f
        val head = Offset(headX,
            (if (fromAbove) rect.top - dp(7f) else rect.bottom + dp(7f)) +
                dirY * nudge)
        // Tail: the bubble edge, shifted a little toward the
        // reading-start side so the curve sweeps in naturally
        // (mirrored in Arabic). Fallback: a short stem.
        val gapY = if (anchor != null) kotlin.math.abs(head.y - anchor.y)
            else dp(44f)
        val startDir = if (arabic) 1f else -1f
        val tail = if (anchor != null) Offset(
            (anchor.x + startDir * minOf(dp(38f), gapY * 0.22f))
                .coerceIn(dp(18f), (size.width - dp(18f)).coerceAtLeast(dp(18f))),
            anchor.y)
            else Offset(headX + startDir * dp(16f), head.y - dirY * dp(44f))
        // Control point: bowed sideways, away from screen centre,
        // mirrored for Arabic; paper bows more, seek stays straighter.
        val bowBase = minOf(dp(30f), gapY * 0.20f) * when (style) {
            PointerStyle.PAPER -> 1.5f
            PointerStyle.SEEK -> 0.55f
            PointerStyle.LOCK -> 0.7f
            else -> 1f
        }
        val bowDir = (if (rect.center.x < size.width / 2f) -1f else 1f) *
            (if (arabic) -1f else 1f)
        val ctrl = Offset(
            ((tail.x + head.x) / 2f + bowDir * bowBase)
                .coerceIn(dp(14f), (size.width - dp(14f)).coerceAtLeast(dp(14f))),
            (tail.y + head.y) / 2f)
        fun bez(t: Float): Offset {
            val u = 1f - t
            return Offset(
                u * u * tail.x + 2f * u * t * ctrl.x + t * t * head.x,
                u * u * tail.y + 2f * u * t * ctrl.y + t * t * head.y)
        }
        val lineWidth = dp(if (style.discreet) 1.6f else 2.2f)
        val curve = Path().apply {
            moveTo(tail.x, tail.y)
            quadraticBezierTo(ctrl.x, ctrl.y, head.x, head.y)
        }
        if (!style.discreet) drawPath(curve, a.copy(alpha = 0.10f * alpha),
            style = Stroke(width = dp(5.5f), cap = StrokeCap.Round))
        // Gradient: emerges faintly from the bubble, full strength
        // at the head — attached, never a floating glyph.
        drawPath(curve,
            brush = Brush.linearGradient(
                listOf(a.copy(alpha = 0.18f * alpha),
                    a.copy(alpha = (if (style.discreet) 0.8f else 0.95f) * alpha)),
                start = tail, end = head),
            style = Stroke(width = lineWidth, cap = StrokeCap.Round))
        // Travelling dot(s) along the curve (equalizer: three).
        if (animate && !style.discreet && gapY > dp(56f)) {
            val offsets = if (style == PointerStyle.EQUALIZER)
                listOf(-0.09f, 0f, 0.09f) else listOf(0f)
            offsets.forEach { off ->
                val t = (pulse.value + off).coerceIn(0f, 1f)
                val dotAlpha = kotlin.math.sin(t * Math.PI).toFloat()
                    .coerceIn(0f, 1f) * 0.9f * alpha
                if (dotAlpha > 0.02f) drawCircle(
                    a.copy(alpha = dotAlpha),
                    dp(if (style == PointerStyle.EQUALIZER) 2.2f else 2.7f),
                    bez(t))
            }
        }
        // Soft arrowhead: two slim wings + round tip, stopping
        // short of the ring so the target is never covered.
        fun drawHead(at: Offset, tangentFrom: Offset, len: Float,
                     width: Float, headAlpha: Float) {
            var tx = at.x - tangentFrom.x
            var ty = at.y - tangentFrom.y
            val lenT = sqrt(tx * tx + ty * ty).coerceAtLeast(0.001f)
            tx /= lenT; ty /= lenT
            val px = -ty; val py = tx
            listOf(1f, -1f).forEach { s ->
                drawLine(a.copy(alpha = headAlpha), at,
                    Offset(at.x - tx * len + s * px * len * 0.48f,
                        at.y - ty * len + s * py * len * 0.48f),
                    width, StrokeCap.Round)
            }
            drawCircle(a.copy(alpha = headAlpha), width * 0.62f, at)
        }
        if (style == PointerStyle.SUBTITLE) {
            // Subtitle pill cradling the head (always horizontal,
            // like a caption line); head peeks out toward target.
            val pillW = dp(32f); val pillH = dp(17f)
            val pc = Offset(head.x, head.y - dirY * dp(11f))
            drawRoundRect(Color.Black.copy(alpha = 0.5f * alpha),
                topLeft = Offset(pc.x - pillW / 2f, pc.y - pillH / 2f),
                size = androidx.compose.ui.geometry.Size(pillW, pillH),
                cornerRadius = CornerRadius(pillH / 2f))
            drawRoundRect(a.copy(alpha = 0.9f * alpha),
                topLeft = Offset(pc.x - pillW / 2f, pc.y - pillH / 2f),
                size = androidx.compose.ui.geometry.Size(pillW, pillH),
                cornerRadius = CornerRadius(pillH / 2f),
                style = Stroke(width = dp(1.7f)))
        }
        if (style == PointerStyle.SEEK && gapY > dp(64f)) {
            // One quiet echo head behind the real one (seek motif,
            // slim — not the old double chevron).
            drawHead(bez(0.80f), bez(0.72f), dp(7f), dp(1.9f), 0.4f * alpha)
        }
        drawHead(head, ctrl, dp(if (style.discreet) 8f else 9.5f),
            lineWidth, alpha)
    }
}

/**
 * Simple intro bubble shown BEFORE every tutorial, so the user knows
 * what section they are entering before the spotlight steps start.
 * One short title + one plain sentence, Start / Skip. Nothing else.
 */
@Composable
fun TutorialIntroBubble(title: String, body: String,
                        onStart: () -> Unit, onSkip: () -> Unit,
                        accent: Color = Amber) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.78f))
        .pointerInput(Unit) { detectTapGestures { } },
        contentAlignment = Alignment.Center) {
        Column(Modifier.padding(horizontal = 28.dp)
            .widthIn(max = 520.dp)
            .heightIn(max = 560.dp)
            .verticalScroll(rememberScrollState())
            .clip(RoundedCornerShape(24.dp)).background(Card)
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(24.dp))
            .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = TextMain, fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(body, color = TextMuted, fontSize = 15.sp, lineHeight = 21.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onSkip, modifier = Modifier.heightIn(min = 48.dp).height(48.dp)) {
                    SebLabel(Settings.tr("Skip", "تخطي"),
                        color = TextMuted, fontSize = 14.sp) }
                Spacer(Modifier.width(8.dp))
                Button(onClick = onStart,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accent, contentColor = Color.Black),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.heightIn(min = 48.dp).height(48.dp),
                    contentPadding = PaddingValues(horizontal = 22.dp, vertical = 0.dp)) {
                    SebLabel(Settings.tr("Show me", "ورّيني"), fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
fun CoachMarkTour(
    steps: List<CoachStep>,
    bounds: Map<String, Rect>,
    introTitle: String = "Quick tour",
    introBody: String = "A few simple steps to show you around this section.",
    accent: Color? = null,
    style: PointerStyle? = null,
    onStepChanged: (Int) -> Unit = {},
    /** Last-step Done only; null = same as [onDone]. Skip (intro
     *  or any step) always calls [onDone], never this. */
    onFinished: (() -> Unit)? = null,
    onDone: () -> Unit
) {
    // Empty tour must still settle the caller: returning silently
    // left showTour=true forever (invisible, blocking the
    // notification explainer, replay a no-op).
    if (steps.isEmpty()) {
        LaunchedEffect(Unit) { onDone() }
        return
    }
    DisposableEffect(Unit) {
        TutorialState.active = true
        onDispose { TutorialState.active = false }
    }
    // Keyed by tour identity: a different tour reusing this
    // composition slot starts at its intro, not mid-way.
    var showIntro by remember(introTitle, steps.size) {
        mutableStateOf(true) }
    var stepRaw by remember(introTitle, steps.size) {
        mutableIntStateOf(0) }
    // Clamp everywhere (the bubble indexed steps[step] raw and
    // crashed if the step list shrank while the tour was up).
    val step = stepRaw.coerceIn(0, steps.lastIndex)
    val cur = steps[step]
    val tourStyle = style ?: pointerStyleForTitle(introTitle)
    val stepStyle = cur.style ?: tourStyle
    val stepAccent = accent ?: stepStyle.resolvedAccent()
    val accentAnim by animateColorAsState(stepAccent,
        tween(Motion.ms(400)),
        label = "tourAccent")
    LaunchedEffect(step, showIntro) { if (!showIntro) onStepChanged(step) }
    var rootOffset by remember { mutableStateOf(Offset.Zero) }
    var rootW by remember { mutableFloatStateOf(1f) }
    var rootH by remember { mutableFloatStateOf(1f) }
    var bubbleH by remember { mutableFloatStateOf(0f) }
    if (showIntro) {
        TutorialIntroBubble(introTitle, introBody,
            onStart = { showIntro = false }, onSkip = onDone,
            accent = accent ?: tourStyle.resolvedAccent())
        return
    }
    val density = LocalDensity.current.density
    fun dp(v: Float) = v * density

    val target = cur.targetKey?.let { bounds[it] }
    // Ring hugs the real bounds + small pad, always a rounded rect
    // (corner follows the element), never an oversized circle.
    val spotRect: Rect
    val spotCorner: Float
    if (target != null) {
        val local = Rect(target.left - rootOffset.x, target.top - rootOffset.y,
            target.right - rootOffset.x, target.bottom - rootOffset.y)
        val pad = dp(cur.padDp.coerceIn(2f, 5f))
        spotRect = Rect(local.left - pad, local.top - pad,
            local.right + pad, local.bottom + pad)
        spotCorner = minOf(dp(18f), spotRect.height / 2f)
    } else if (cur.targetKey != null) {
        // Target registered a key but is not on screen (yet): dim
        // only — never a ghost circle floating over wrong content.
        spotRect = Rect(-dp(200f), -dp(200f), -dp(190f), -dp(190f))
        spotCorner = dp(8f)
    } else {
        val side = dp(56f)
        spotRect = Rect(rootW / 2f - side / 2f, rootH / 3f - side / 2f,
            rootW / 2f + side / 2f, rootH / 3f + side / 2f)
        spotCorner = side / 2f
    }
    val targetMissing = cur.targetKey != null && target == null
    // Exact bounds + small padding, intersected with the screen:
    // never shifted (shifting misaligns the ring from the target).
    val clampedSpot = if (targetMissing) spotRect else Rect(
        spotRect.left.coerceAtLeast(dp(4f)),
        spotRect.top.coerceAtLeast(dp(4f)),
        spotRect.right.coerceAtMost(rootW - dp(4f)),
        spotRect.bottom.coerceAtMost(rootH - dp(4f)))
    // Bubble adjacent to the target; arrow anchored to its edge.
    val estBubbleH = if (bubbleH > 0f) bubbleH else dp(200f)
    val placement = placeBubble(rootH,
        if (targetMissing) null else clampedSpot, estBubbleH, density)
    val bubbleTop by animateFloatAsState(placement.topPx,
        tween(Motion.ms(420),
            easing = FastOutSlowInEasing), label = "bubbleTop")
    val anchor = if (targetMissing) null else Offset(
        clampedSpot.center.x.coerceIn(dp(48f),
            (rootW - dp(48f)).coerceAtLeast(dp(48f))),
        if (placement.aboveTarget) bubbleTop + estBubbleH + dp(2f)
        else bubbleTop - dp(2f))

    Box(Modifier.fillMaxSize()
        .onGloballyPositioned {
            rootOffset = it.positionInRoot()
            rootW = it.size.width.toFloat().coerceAtLeast(1f)
            rootH = it.size.height.toFloat().coerceAtLeast(1f)
        }
        .pointerInput(step) { detectTapGestures { } }) {
        AnimatedSpotlight(clampedSpot, spotCorner, accent = stepAccent,
            showArrow = !targetMissing, style = stepStyle,
            anchor = anchor, arrowFromAbove = placement.aboveTarget,
            stepKey = step)
        Column(Modifier.align(Alignment.TopCenter)
            .offset { IntOffset(0, bubbleTop.roundToInt()) }
            .heightIn(max = (rootH / density * 0.78f).dp)
            .padding(horizontal = 22.dp)
            .onGloballyPositioned {
                bubbleH = it.size.height.toFloat()
            }
            .clip(RoundedCornerShape(20.dp)).background(Card)
            .border(1.dp, accentAnim.copy(alpha = 0.45f), RoundedCornerShape(20.dp)).padding(20.dp)) {
            // Direct swap: AnimatedContent ghosted both
            // step texts through each other mid-slide.
            androidx.compose.runtime.key(step) {
                val st = step
                Column(Modifier.screenEnter(step,
                    if (Settings.isArabic) -1 else 1)
                    .heightIn(max = (rootH / density * 0.42f).dp)
                    .verticalScroll(rememberScrollState())) {
                    Text(steps[st].title, color = TextMain, fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(steps[st].body, color = TextMuted, fontSize = 14.sp,
                        lineHeight = 20.sp)
                }
            }
            Spacer(Modifier.height(16.dp))
            // Dots on their own row (capped size) so Skip/Back/Next
            // never overflow or squeeze on a 360dp screen.
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (steps.size > 12) {
                    // Dots capped at 12 lied about progress on
                    // longer tours: a slim bar instead.
                    LinearProgressIndicator(
                        progress = {
                            (step + 1).toFloat() / steps.size },
                        color = accentAnim,
                        trackColor = Color.White.copy(alpha = 0.15f),
                        modifier = Modifier.weight(1f).height(5.dp)
                            .clip(RoundedCornerShape(3.dp)))
                    Spacer(Modifier.width(10.dp))
                } else steps.indices.forEach { i ->
                    val sel = i == step
                    if (i < step) {
                        Icon(Icons.Outlined.Check,
                            null, tint = accentAnim,
                            modifier = Modifier.padding(end = 3.dp).size(13.dp))
                    } else {
                        val dotW by animateDpAsState(
                            if (sel) 16.dp else 6.dp,
                            tween(Motion.ms(250)),
                            label = "dot")
                        Box(Modifier.padding(end = 4.dp)
                            .size(width = dotW, height = 6.dp)
                            .clip(CircleShape)
                            .background(if (sel) accentAnim
                                else Color.White.copy(alpha = 0.25f)))
                    }
                }
                Spacer(Modifier.weight(1f))
                Text(Settings.tr("Step ${step + 1} of ${steps.size}",
                    "خطوة ${step + 1} من ${steps.size}"),
                    color = TextMuted, fontSize = 12.sp, maxLines = 1)
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDone, modifier = Modifier.heightIn(min = 48.dp).height(48.dp)) {
                    SebLabel(Settings.tr("Skip", "تخطي"),
                        color = TextMuted, fontSize = 14.sp)
                }
                Spacer(Modifier.weight(1f))
                if (step > 0) TextButton(onClick = { stepRaw-- },
                    modifier = Modifier.heightIn(min = 48.dp).height(48.dp)) {
                    SebLabel(Settings.tr("Back", "رجوع"),
                        color = accentAnim, fontSize = 14.sp)
                }
                Button(onClick = {
                    if (step >= steps.lastIndex)
                        (onFinished ?: onDone)()
                    else stepRaw++
                }, colors = ButtonDefaults.buttonColors(
                    containerColor = accentAnim, contentColor = Color.Black),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 96.dp).height(48.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp)) {
                    SebLabel(if (step >= steps.lastIndex)
                        Settings.tr("Done", "تمام")
                        else Settings.tr("Next", "التالي"), fontSize = 14.5.sp)
                }
            }
        }
    }
}

/** Small dismissible in-context hint for new/changed areas
 *  (v2.6.4): shown once, remembered by the caller. [accent] lets a
 *  hint wear its topic colour; weak devices fade only. */
@Composable
fun HintCard(title: String, body: String, accent: Color = Amber,
             onDismiss: () -> Unit) {
    var visible by remember { mutableStateOf(true) }
    val expand = Settings.animationsOn && !Motion.fadeOnly
    androidx.compose.animation.AnimatedVisibility(visible = visible,
        enter = androidx.compose.animation.fadeIn(
            tween(Motion.screenMs)) +
            if (expand) androidx.compose.animation.expandVertically(
                tween(Motion.screenMs))
            else androidx.compose.animation.EnterTransition.None,
        exit = androidx.compose.animation.fadeOut(
            tween(Motion.screenMs)) +
            if (expand) androidx.compose.animation.shrinkVertically(
                tween(Motion.screenMs))
            else androidx.compose.animation.ExitTransition.None) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(Card)
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
            .padding(14.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp))
                .background(accent.copy(alpha = 0.16f))
                .border(1.dp, accent.copy(alpha = 0.40f),
                    RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Lightbulb,
                    null, tint = accent, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = TextMain, fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold)
                Text(body, color = TextMuted, fontSize = 13.sp,
                    lineHeight = 18.sp)
            }
            IconButton(onClick = { visible = false; onDismiss() },
                modifier = Modifier.size(34.dp)) {
                Icon(Icons.Outlined.Close,
                    "Dismiss hint", tint = TextMuted,
                    modifier = Modifier.size(18.dp))
            }
        }
    }
}

/**
 * Slim animated pointer cue for in-sheet guidance (Tutorials hub
 * runner: after ticking "Try it now", point at Next). Same design
 * language as the spotlight arrow — a short curved line with a soft
 * head, gently nudging toward the target; static on weak devices.
 * Points toward the reading-end side by default (mirrored in
 * side of the row, so it is correct in LTR and RTL layouts).
 */
@Composable
fun PointerCue(accent: Color, modifier: Modifier = Modifier,
               towardEnd: Boolean = true) {
    val animate = Settings.animationsOn
    val nudge = remember { Animatable(0f) }
    LaunchedEffect(animate) {
        if (!animate) { nudge.snapTo(0f); return@LaunchedEffect }
        while (true) {
            nudge.animateTo(1f, tween(650, easing = FastOutSlowInEasing))
            nudge.animateTo(0f, tween(650, easing = FastOutSlowInEasing))
        }
    }
    // Point at the physical button: the row's end side is right
    // in an LTR layout, left in an RTL layout.
    val layoutRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val dir = (if (towardEnd) 1f else -1f) * (if (layoutRtl) -1f else 1f)
    Canvas(modifier.size(width = 44.dp, height = 28.dp)) {
        val density = this.density
        fun dp(v: Float) = v * density
        val shift = nudge.value * dp(3f) * dir
        val tail = Offset(size.width / 2f - dir * dp(17f) + shift,
            size.height - dp(6f))
        val head = Offset(size.width / 2f + dir * dp(17f) + shift,
            size.height / 2f - dp(2f))
        val ctrl = Offset(size.width / 2f + shift, dp(3f))
        val curve = Path().apply {
            moveTo(tail.x, tail.y)
            quadraticBezierTo(ctrl.x, ctrl.y, head.x, head.y)
        }
        drawPath(curve,
            brush = Brush.linearGradient(
                listOf(accent.copy(alpha = 0.15f),
                    accent.copy(alpha = 0.95f)),
                start = tail, end = head),
            style = Stroke(width = dp(2.2f), cap = StrokeCap.Round))
        var tx = head.x - ctrl.x
        var ty = head.y - ctrl.y
        val lenT = sqrt(tx * tx + ty * ty).coerceAtLeast(0.001f)
        tx /= lenT; ty /= lenT
        val px = -ty; val py = tx
        val len = dp(8.5f)
        listOf(1f, -1f).forEach { s ->
            drawLine(accent, head,
                Offset(head.x - tx * len + s * px * len * 0.48f,
                    head.y - ty * len + s * py * len * 0.48f),
                dp(2.2f), StrokeCap.Round)
        }
        drawCircle(accent, dp(1.4f), head)
    }
}

/**
 * First-launch spotlight tour steps (Shehab: first app open has a
 * tour + Settings tutorial + cloud setup + everything). EN/AR via
 * Settings.tr, each step wearing its topic's [PointerStyle].
 *
 * targetKey is null (centred spotlight) on purpose: the new Home
 * registers no coachTarget bounds yet, and a key with no bounds
 * renders dim-only. Parent wiring: show via CoachMarkTour(
 * firstLaunchTourSteps(), emptyMap(), introTitle = ..., onDone =
 * { TutorialProgress.markFirstLaunchTourSeen(ctx); ... }) once
 * onboarding completes and TutorialProgress
 * .firstLaunchTourPending(ctx) is true. If Home later registers
 * bounds, use keys "home:modes", "home:photos", "home:search",
 * "home:profile" on steps 2/3/6/4 respectively.
 */
fun firstLaunchTourSteps(): List<CoachStep> = listOf(
    CoachStep(
        Settings.tr("Welcome to SeB Player", "أهلًا بيك في SeB Player"),
        Settings.tr(
            "Your films, music, books, files and photos in one calm app. This one-minute tour shows where everything lives — skip anytime, it stays in Tutorials.",
            "أفلامك ومزيكتك وكتبك وملفاتك وصورك في برنامج واحد هادي. الجولة دي دقيقة وبتوريك كل حاجة مكانها فين، تخطى أي وقت وهتلاقيها في الشروحات."),
        style = PointerStyle.CINEMATIC),
    CoachStep(
        Settings.tr("Home is one screen", "الهوم شاشة واحدة"),
        Settings.tr(
            "No scrolling: Films, Music, Books and Files cards, Photos in the centre, stats and search at the bottom.",
            "من غير تمرير: كروت الأفلام والمزيكا والكتب والملفات، والصور في النص، والإحصائيات والبحث تحت."),
        style = PointerStyle.GRID),
    CoachStep(
        Settings.tr("Photos in the centre", "الصور في النص"),
        Settings.tr(
            "The centre circle is Photos — date grid, Albums, Organise and a pro editor. Every mode has its own short tutorial in the hub.",
            "الدايرة اللي في النص هي الصور: شبكة تاريخ وألبومات وتنظيم ومحرر احترافي. وكل قسم له شرحه القصير في الشروحات."),
        style = PointerStyle.GRID),
    CoachStep(
        Settings.tr("You and Settings, top-right", "انت والإعدادات فوق يمين"),
        Settings.tr(
            "Tap your picture for your profile and Settings. Language, colour, theme and shape apply across the whole app at once.",
            "دوس على صورتك عشان بروفايلك والإعدادات. اللغة واللون والثيم والشكل بيطبقوا على البرنامج كله مرة واحدة."),
        style = PointerStyle.CINEMATIC),
    CoachStep(
        Settings.tr("Cloud setup — your Google Drive", "إعداد السحابة — Google Drive بتاعك"),
        Settings.tr(
            "Optional, one minute: in Settings → Cloud, pick a Drive folder in the system picker. SeB streams from it, downloads for offline and auto-backs-up there; the quota is your Drive's. Skip now, set it up anytime from the Cloud tutorial.",
            "اختياري ودقيقة واحدة: في الإعدادات ← السحابة، اختار فولدر درايف من منتقي النظام. SeB هيشغّل منه وينزّل للأوفلاين ويعمل نسخ احتياطي تلقائي هناك، والمساحة من درايفك. تخطى دلوقتي وظبطه أي وقت من شرح السحابة."),
        style = PointerStyle.CLOUD),
    CoachStep(
        Settings.tr("Search opens the exact item", "البحث بيفتح الحاجة بالظبط"),
        Settings.tr(
            "The search bar at the bottom of Home searches every mode and your cloud together — tapping a result opens that exact film, song, book, file or photo.",
            "شريط البحث تحت في الهوم بيدوّر في كل الأقسام وسحابتك مع بعض، والدوس على نتيجة بيفتح الفيلم أو الأغنية أو الكتاب أو الملف أو الصورة دي بالظبط."),
        style = PointerStyle.SEARCH),
    CoachStep(
        Settings.tr("Private Vault, simple Downloads", "خزنة خاصة وتنزيلات بسيطة"),
        Settings.tr(
            "Vault hides files behind your PIN, with optional fingerprint (hidden, not encrypted). Downloads keeps link and torrent jobs in one deduplicated list with an Undo bar for mistakes.",
            "الخزنة بتخبي الملفات ورا الرقم السري، والبصمة اختيارية (مستخبية، مش مشفّرة). والتنزيلات بتخلي شغل اللينكات والتورنت في قائمة واحدة من غير تكرار، مع شريط تراجع للغلطات."),
        style = PointerStyle.LOCK),
    CoachStep(
        Settings.tr("Tutorials for everything", "شروحات لكل حاجة"),
        Settings.tr(
            "Films, Music, Books, Files, Photos, Downloads, Vault, Settings, Cloud and Search each have a guide — your picture → Tutorials, progress remembered.",
            "الأفلام والمزيكا والكتب والملفات والصور والتنزيلات والخزنة والإعدادات والسحابة والبحث، كل واحد له شرحه: صورتك ← الشروحات، والتقدم بيتحفظ."),
        style = PointerStyle.CINEMATIC),
)

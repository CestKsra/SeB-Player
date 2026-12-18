package com.ksra.sebplayer

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

// ---------------------------------------------------------------
// Models. Pure data: the sheet draws them and reports taps. Where
// the data comes from (Library / Torrent / Link) is decided by the
// caller, so nothing here guesses a function name.
// ---------------------------------------------------------------

enum class SebSourceKind(val title: String) {
    DEVICE("This device"),
    TORRENT("Torrent"),
    LINK("Link"),
}

/** Every state a source can be in. The card is the same size in all. */
sealed interface SebSourceState {

    /** Playable right now. */
    data class Found(val detail: String) : SebSourceState

    /** A request is in flight for this source. */
    data object Searching : SebSourceState

    /** Looked, and there is nothing there. */
    data object None : SebSourceState

    /** A torrent with no magnet yet. */
    data object NeedsMagnet : SebSourceState

    /** A link with no URL yet. */
    data object NeedsUrl : SebSourceState

    /** Being added right now. 0f..1f. */
    data class Adding(val progress: Float, val rate: String = "") :
        SebSourceState

    /** Tried, failed, with a reason a person can read. */
    data class Failed(val reason: String) : SebSourceState
}

/**
 * What the Store can tell us TODAY: found or none. That is all.
 * When it starts returning an explicit state, [sebSourceState] takes
 * it as it is and nothing else in the sheet changes.
 */
sealed interface SebPresence {
    data class Found(val detail: String) : SebPresence
    data object None : SebPresence
}

/**
 * The one place where a Store answer becomes a card state.
 *
 * Order matters, and it is deliberate:
 *   1. an explicit state from the Store, if one ever exists;
 *   2. adding / failed, because they are this session's own facts;
 *   3. in flight -> Searching;
 *   4. found;
 *   5. nothing found -> needs a magnet / a link if the kind has none,
 *      otherwise honestly "nothing found".
 */
fun sebSourceState(
    kind: SebSourceKind,
    presence: SebPresence,
    explicit: SebSourceState? = null,
    inFlight: Boolean = false,
    adding: SebSourceState.Adding? = null,
    failedReason: String? = null,
    hasMagnetOrUrl: Boolean = false,
): SebSourceState {
    if (explicit != null) return explicit
    if (adding != null) return adding
    if (failedReason != null) return SebSourceState.Failed(failedReason)
    if (inFlight) return SebSourceState.Searching
    if (presence is SebPresence.Found) {
        return SebSourceState.Found(presence.detail)
    }
    if (!hasMagnetOrUrl) {
        when (kind) {
            SebSourceKind.TORRENT -> return SebSourceState.NeedsMagnet
            SebSourceKind.LINK -> return SebSourceState.NeedsUrl
            SebSourceKind.DEVICE -> Unit
        }
    }
    return SebSourceState.None
}

@Immutable
data class SebSubtitleInfo(
    val id: String,             // handed back through onPickSubtitle(id)
    val language: String,
    val state: String,          // "downloaded" / "not found" / "searching"
)

@Immutable
data class SebRelated(
    val id: String,
    val title: String,
    val art: ImageBitmap? = null,
)

/**
 * Everything the detail sheet draws. NOT the same class as the card
 * model in SebHomeData.kt: this one only exists while the sheet is
 * open, and every field past [id]/[title]/[art] is optional, so the
 * sheet works before the Store gives us more.
 */
@Immutable
data class SebItemDetail(
    val id: String,
    val title: String,
    val year: Int? = null,
    val genre: String? = null,
    val remaining: String? = null,           // "50 min left" — amber
    val badges: List<String> = emptyList(),  // 1080p / H.264 / Arabic subs
    val description: String = "",
    val art: ImageBitmap? = null,
    val primaryLabel: String = "Play",
    val sources: Map<SebSourceKind, SebSourceState> = emptyMap(),
    /**
     * The id the Store knows each source by. Empty by default, so
     * the sheet still works: it falls back to the kind's own name,
     * which is stable and unique inside one item.
     */
    val sourceIds: Map<SebSourceKind, String> = emptyMap(),
    val selected: SebSourceKind? = null,
    val subtitle: SebSubtitleInfo? = null,
    val more: List<SebRelated> = emptyList(),
) {
    /** The id that goes out through onPlay(sourceId). */
    fun sourceId(kind: SebSourceKind): String =
        sourceIds[kind] ?: kind.name

    /** "2015 · Drama ·" — null when we know nothing. */
    val metaLine: String?
        get() {
            val parts = listOfNotNull(
                year?.toString(),
                genre?.takeIf { it.isNotBlank() },
            )
            return if (parts.isEmpty()) null
            else parts.joinToString(" · ") + " ·"
        }
}

/** What the overlay is showing. null = nothing. */
sealed interface SebSheetState {
    data class Detail(val item: SebItemDetail) : SebSheetState
    data class Sources(
        val item: SebItemDetail,
        val focus: SebSourceKind? = null,
    ) : SebSheetState
}

/**
 * The visual of one source card, worked out once so the detail sheet
 * and the sources sheet can never disagree about it.
 */
@Immutable
data class SourceLook(
    val title: String,
    val sub: String,
    val titleColor: Color,
    val borderColor: Color,
    val tint: Color,
    val bar: Float?,            // null = none, -1f = still working
)

fun sourceLook(
    kind: SebSourceKind,
    state: SebSourceState,
    isSelected: Boolean,
): SourceLook = when (state) {
    is SebSourceState.Found -> SourceLook(
        title = kind.title,
        sub = if (isSelected) "${state.detail} · playing" else state.detail,
        titleColor = if (isSelected) Amber else TextMain,
        borderColor = if (isSelected) Amber else TextMuted.copy(alpha = 0.18f),
        tint = if (isSelected) Amber.copy(alpha = 0.10f) else Card,
        bar = null,
    )
    SebSourceState.Searching -> SourceLook(
        title = kind.title,
        sub = "Searching…",
        titleColor = TextMain,
        borderColor = TextMuted.copy(alpha = 0.18f),
        tint = Card,
        bar = -1f,
    )
    SebSourceState.None -> SourceLook(
        title = kind.title,
        sub = "Nothing found",
        titleColor = TextMuted,
        borderColor = TextMuted.copy(alpha = 0.10f),
        tint = Card,
        bar = null,
    )
    SebSourceState.NeedsMagnet -> SourceLook(
        title = kind.title,
        sub = "Add a magnet +",
        titleColor = TextMain,
        borderColor = Amber.copy(alpha = 0.30f),
        tint = Card,
        bar = null,
    )
    SebSourceState.NeedsUrl -> SourceLook(
        title = kind.title,
        sub = "Add a link +",
        titleColor = TextMain,
        borderColor = Amber.copy(alpha = 0.30f),
        tint = Card,
        bar = null,
    )
    is SebSourceState.Adding -> SourceLook(
        title = kind.title,
        sub = "Adding… ${(state.progress * 100).roundToInt()}%",
        titleColor = TextMain,
        borderColor = Amber,
        tint = Card,
        bar = state.progress,
    )
    is SebSourceState.Failed -> SourceLook(
        title = kind.title,
        sub = "Failed · Retry",
        titleColor = TextMain,
        borderColor = TextMuted.copy(alpha = 0.18f),
        tint = Card,
        bar = null,
    )
}

// ---------------------------------------------------------------
// The sheet surface: scrim, handle, drag to close, back to close,
// one motion set. Every sheet in the app sits in this.
// ---------------------------------------------------------------

@Composable
fun SebSheet(
    motion: SebMotion,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val m = rememberSebMetrics()
    var visible by remember { mutableStateOf(true) }
    var drag by remember { mutableFloatStateOf(0f) }
    var surfacePx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val closeAt = with(density) { m.dp(96f).toPx() }

    val slide by animateFloatAsState(
        targetValue = if (visible) 0f else 1f,
        animationSpec = tween(
            durationMillis = motion.sheetMs,
            easing = if (visible) motion.decelerate else motion.accelerate,
        ),
        label = "sheetSlide",
    )
    val scrim by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(motion.backMs, easing = motion.standard),
        label = "sheetScrim",
    )

    fun close() { visible = false }

    LaunchedEffect(visible) {
        if (!visible) {
            delay(motion.sheetMs.toLong())
            onDismiss()
        }
    }
    BackHandler(enabled = true) { close() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val maxSheet = maxHeight * 0.92f

        Box(
            Modifier.fillMaxSize()
                .background(Bg.copy(alpha = 0.72f * scrim))
                .clickable(
                    interactionSource = remember {
                        MutableInteractionSource()
                    },
                    indication = null,
                ) { close() },
        )

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .heightIn(max = maxSheet)
                .offset {
                    IntOffset(
                        0,
                        (slide * surfacePx + drag).roundToInt(),
                    )
                }
                .onSizeChanged { surfacePx = it.height }
                .clip(
                    RoundedCornerShape(
                        topStart = m.rXl, topEnd = m.rXl,
                    ),
                )
                .background(Bg)
                .border(
                    width = m.hairline,
                    color = TextMuted.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(
                        topStart = m.rXl, topEnd = m.rXl,
                    ),
                ),
        ) {
            // The handle is the only drag area, so the content can
            // still scroll. It is taller than it looks.
            Box(
                Modifier.fillMaxWidth()
                    .height(m.dp(28f))
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onDragEnd = {
                                if (drag > closeAt) close() else drag = 0f
                            },
                            onDragCancel = { drag = 0f },
                        ) { _, dy ->
                            drag = (drag + dy).coerceAtLeast(0f)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.width(m.dp(40f))
                        .height(m.dp(4f))
                        .clip(RoundedCornerShape(m.dp(2f)))
                        .background(TextMuted.copy(alpha = 0.30f)),
                )
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        start = m.m, end = m.m,
                        top = m.xs, bottom = m.l,
                    ),
                content = content,
            )
        }
    }
}

/** Thin amber bar. [fraction] < 0 means "still working". */
@Composable
fun SebThinBar(fraction: Float, m: SebMetrics, motion: SebMotion) {
    val h = m.barH
    Box(
        Modifier.fillMaxWidth().height(h)
            .clip(RoundedCornerShape(h))
            .background(TextMuted.copy(alpha = 0.20f)),
    ) {
        if (fraction >= 0f) {
            Box(
                Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .height(h)
                    .clip(RoundedCornerShape(h))
                    .background(Amber),
            )
        } else {
            val t = rememberInfiniteTransition(label = "thinBar")
            val x by t.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(
                        motion.loaderMs, easing = motion.standard,
                    ),
                    repeatMode = RepeatMode.Restart,
                ),
                label = "thinBarX",
            )
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val travel = maxWidth * 0.66f
                Box(
                    Modifier.width(maxWidth * 0.34f)
                        .height(h)
                        .offset(x = travel * x)
                        .clip(RoundedCornerShape(h))
                        .background(Amber.copy(alpha = 0.85f)),
                )
            }
        }
    }
}

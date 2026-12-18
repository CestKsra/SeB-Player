package com.ksra.sebplayer

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/**
 * Single-screen Home (approved examples, Shehab 2026-12-17): four
 * mode cards with dim real-content backgrounds, icons aligned in the
 * same position on every card, Photos as a larger simple-bordered
 * circle in the centre crossing. Every card's inner corner is cut
 * away around it with a clear gap. Card titles/counts sit centred
 * at the bottom of every card, raised clear of that void, and all
 * card art is clipped inside its cut frame. Simple stats and a
 * search bar at the bottom. Small profile button top-right (no
 * gear badge on the logo/avatar).
 * Deliberately no scrolling, resume/pick-up card, or film rail.
 */
@Composable
fun HomePicker(
    data: SebHomeData,
    onOpenMode: (SebMode) -> Unit,
    onResume: (SebResume) -> Unit,
    onProfile: () -> Unit,
    onSearch: () -> Unit = {},
    onRecent: (SebItem) -> Unit = {},
    artRev: Int = 0,
) {
    val h = rememberSebHomeMetrics()
    fun card(mode: SebMode) = data.modes.firstOrNull { it.mode == mode }
    val grid = listOf(SebMode.FILMS, SebMode.MUSIC, SebMode.BOOKS, SebMode.FILES)
    val cardR = h.dp(26f * Settings.shapeFactor)

    Column(
        Modifier.fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Amber.copy(alpha = 0.08f), Bg, Bg)
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = h.dp(18f), vertical = h.dp(8f))
    ) {
        // Header: wordmark + ONE small profile button top-right.
        // No gear/settings badge on it (Shehab 2026-12-17).
        Row(
            Modifier.fillMaxWidth().height(h.dp(52f)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "SeB.", color = TextMain, fontSize = h.sp(27f),
                    fontWeight = FontWeight.Bold, maxLines = 1
                )
                Text(
                    Settings.tr("Your library, your way", "مكتبتك على مزاجك"),
                    color = TextMuted, fontSize = h.sp(11.5f), maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                Modifier.size(h.dp(44f)).clip(CircleShape)
                    .background(Card.copy(alpha = 0.82f))
                    .border(1.dp, GoldBorder.copy(alpha = 0.55f), CircleShape)
                    .sebModePress(onProfile),
                contentAlignment = Alignment.Center
            ) {
                val avatar = data.avatar
                if (avatar != null) {
                    Image(
                        avatar, Settings.tr("Profile and settings", "البروفايل والإعدادات"),
                        Modifier.fillMaxSize(), contentScale = ContentScale.Crop
                    )
                } else {
                    Text(
                        data.initial, color = Amber, fontSize = h.sp(16f),
                        fontWeight = FontWeight.Bold, maxLines = 1
                    )
                }
            }
        }

        Spacer(Modifier.height(h.dp(14f)))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Eyebrow(Settings.tr("YOUR LIBRARY", "مكتبتك"), h)
            Spacer(Modifier.weight(1f))
            Text(
                Settings.tr("Choose a mode", "اختار وضع"),
                color = TextMuted, fontSize = h.sp(11.5f), maxLines = 1
            )
        }
        Spacer(Modifier.height(h.dp(10f)))

        // Flexible grid: both rows share whatever height remains, so
        // the complete Home fits one screen with no scrolling.
        Box(Modifier.fillMaxWidth().weight(1f)) {
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(h.dp(12f))
            ) {
                grid.chunked(2).forEachIndexed { row, pair ->
                    Row(
                        Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(h.dp(12f))
                    ) {
                        pair.forEachIndexed { col, mode ->
                            ModeCard(
                                card = card(mode),
                                mode = mode,
                                h = h,
                                radius = cardR,
                                row = row,
                                col = col,
                                modifier = Modifier.weight(1f).fillMaxHeight()
                                    .sebEnter(row * 2 + col)
                            ) { onOpenMode(mode) }
                        }
                    }
                }
            }

            // Photos: a larger circle in the centre crossing. The
            // 118dp background ring is the breathing gap; each card
            // is cut back to 66dp from the centre, so no card art,
            // border, title, count or icon crowds the circle.
            Box(
                Modifier.align(Alignment.Center).zIndex(2f)
                    .size(h.dp(118f)).clip(CircleShape).background(Bg),
                contentAlignment = Alignment.Center
            ) {
            Box(
                Modifier.size(h.dp(104f)).clip(CircleShape).background(Bg)
                    .border(1.5.dp, Amber.copy(alpha = 0.85f), CircleShape)
                    .sebModePress { onOpenMode(SebMode.PHOTOS) }
                    .sebEnter(4),
                contentAlignment = Alignment.Center
            ) {
                val art = data.photosArt
                if (art != null) {
                    Image(
                        art, null, Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        alignment = BiasAlignment(0f, -0.35f)
                    )
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent,
                                    Color.Black.copy(alpha = 0.55f))
                            )
                        )
                    )
                } else {
                    Icon(
                        Icons.Outlined.PhotoLibrary, null, tint = Amber,
                        modifier = Modifier.size(h.dp(36f))
                    )
                }
                Text(
                    card(SebMode.PHOTOS)?.name
                        ?: Settings.tr("Photos", "الصور"),
                    color = TextMain, fontSize = h.sp(12.5f),
                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(bottom = h.dp(10f))
                )
            }
            }
        }

        Spacer(Modifier.height(h.dp(12f)))

        // Simple honest stats, fixed above the search bar.
        Row(
            Modifier.fillMaxWidth().height(h.dp(62f)).sebEnter(5)
                .clip(RoundedCornerShape(cardR * 0.8f))
                .background(Card.copy(alpha = 0.58f))
                .border(
                    1.dp, GoldBorder.copy(alpha = 0.42f),
                    RoundedCornerShape(cardR * 0.8f)
                )
                .padding(horizontal = h.dp(14f), vertical = h.dp(8f)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val stats = data.stats.take(3)
            if (stats.isEmpty()) {
                Text(
                    Settings.tr("Everything in one place", "كل حاجة في مكان واحد"),
                    color = TextMuted, fontSize = h.sp(12.5f), maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                stats.forEachIndexed { index, stat ->
                    if (index > 0) {
                        Box(
                            Modifier.width(1.dp).height(h.dp(30f))
                                .background(GoldBorder.copy(alpha = 0.35f))
                        )
                    }
                    Column(
                        Modifier.weight(1f).padding(horizontal = h.dp(6f)),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            stat.first, color = TextMain,
                            fontSize = h.sp(16f), fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            stat.second, color = TextMuted,
                            fontSize = h.sp(10.5f), maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(h.dp(10f)))

        // Search bar at the bottom (approved example), opens search.
        Row(
            Modifier.fillMaxWidth().height(h.dp(52f)).sebEnter(6)
                .clip(RoundedCornerShape(h.dp(999f)))
                .background(Card.copy(alpha = 0.72f))
                .border(1.dp, GoldBorder.copy(alpha = 0.42f),
                    RoundedCornerShape(h.dp(999f)))
                .sebModePress(onSearch)
                .padding(horizontal = h.dp(18f)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Filled.Search, Settings.tr("Search", "بحث"),
                tint = TextMuted, modifier = Modifier.size(h.dp(20f))
            )
            Spacer(Modifier.width(h.dp(10f)))
            Text(
                Settings.tr("Search films, music, photos…",
                    "دوّر على أفلام، أغاني، صور…"),
                color = TextMuted, fontSize = h.sp(13f), maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun Eyebrow(text: String, h: SebHomeMetrics) {
    Text(
        text, color = Amber, fontSize = h.sp(11f),
        fontWeight = FontWeight.Bold,
        letterSpacing = if (Settings.isArabic) h.sp(0f) else h.sp(1.4f),
        maxLines = 1
    )
}

/**
 * One mode card: dim real-content art fills and is clipped inside
 * the card frame (plain dim surface when the library has no art
 * yet — never a fake image), icon centred at the top and
 * title/count centred at the bottom in the SAME position on all
 * four cards, so no title is clipped by the Photos cut.
 */
@Composable
private fun ModeCard(
    card: SebModeCard?,
    mode: SebMode,
    h: SebHomeMetrics,
    radius: androidx.compose.ui.unit.Dp,
    row: Int,
    col: Int,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit
) {
    // Inner corner cut around the Photos circle: centre of the
    // cut sits 6dp beyond the card corner (half the 12dp grid
    // gap), radius 66dp = 59dp gap ring + 7dp clear air.
    val shape = HomeCardCutShape(
        radiusPx = with(androidx.compose.ui.platform.LocalDensity.current) {
            radius.toPx() },
        cutRadiusPx = with(androidx.compose.ui.platform.LocalDensity.current) {
            h.dp(66f).toPx() },
        centreOffsetPx = with(androidx.compose.ui.platform.LocalDensity.current) {
            h.dp(6f).toPx() },
        innerOnRight = col == 0,
        innerOnBottom = row == 0,
    )
    Box(
        modifier.clip(shape)
            .background(Card.copy(alpha = 0.88f))
            .border(1.dp, GoldBorder.copy(alpha = 0.38f), shape)
            .sebModePress(onOpen)
    ) {
        val art = card?.art
        if (art != null) {
            // Fitted poster: crop fills the card, biased to the
            // part of the artwork that matters (poster/cover top,
            // album centre) instead of a blind centre crop.
            Image(
                art, null, Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                // Films stays inside its frame: gentler top bias
                // so the poster subject/title is not pushed out
                // of the card; Books covers keep the stronger bias.
                alignment = when (mode) {
                    SebMode.FILMS -> BiasAlignment(0f, -0.25f)
                    SebMode.BOOKS -> BiasAlignment(0f, -0.55f)
                    else -> BiasAlignment(0f, -0.15f)
                }
            )
            // Dim mainly at the bottom, where the title sits, so
            // the poster itself stays visible up top.
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.18f),
                            Color.Black.copy(alpha = 0.42f),
                            Color.Black.copy(alpha = 0.88f))
                    )
                )
            )
        } else if (mode == SebMode.FILES) {
            // Files has no poster: a calm designed surface with a
            // soft accent glow, never a document page as "art".
            Box(
                Modifier.fillMaxSize().background(
                    Brush.radialGradient(
                        listOf(Amber.copy(alpha = 0.20f),
                            Color.Transparent)
                    )
                )
            )
        }
        Column(
            Modifier.fillMaxSize().padding(
                start = h.dp(18f),
                end = h.dp(18f),
                // Bottom-row icons and top-row titles are lifted
                // clear of the Photos void instead of sitting in it.
                top = h.dp(if (row == 1) 42f else 18f),
                bottom = h.dp(if (row == 0) 42f else 18f),
            ),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                Modifier.size(h.dp(46f)).clip(CircleShape)
                    .background(Amber.copy(alpha = 0.14f))
                    .border(1.dp, Amber.copy(alpha = 0.42f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    mode.icon, null, tint = Amber,
                    modifier = Modifier.size(h.dp(24f))
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                card?.name ?: Settings.tr(
                    mode.label, when (mode) {
                        SebMode.FILMS -> "الأفلام"
                        SebMode.MUSIC -> "الأغاني"
                        SebMode.BOOKS -> "الكتب"
                        SebMode.FILES -> "الملفات"
                        SebMode.PHOTOS -> "الصور"
                        else -> mode.label
                    }
                ),
                color = TextMain, fontSize = h.sp(20f),
                fontWeight = FontWeight.Bold, maxLines = 1,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(h.dp(3f)))
            Text(
                card?.count.orEmpty(), color = TextMuted,
                fontSize = h.sp(12.5f), maxLines = 1,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}


/**
 * Rounded card with its inner corner concavely cut away around
 * the centre Photos circle. Boolean difference keeps art, dim,
 * border and press ripple on exactly the same cut edge.
 */
private class HomeCardCutShape(
    private val radiusPx: Float,
    private val cutRadiusPx: Float,
    private val centreOffsetPx: Float,
    private val innerOnRight: Boolean,
    private val innerOnBottom: Boolean,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val card = Path().apply {
            addRoundRect(
                androidx.compose.ui.geometry.RoundRect(
                    rect = Rect(0f, 0f, size.width, size.height),
                    cornerRadius = CornerRadius(radiusPx, radiusPx),
                )
            )
        }
        val cx = if (innerOnRight) size.width + centreOffsetPx
            else -centreOffsetPx
        val cy = if (innerOnBottom) size.height + centreOffsetPx
            else -centreOffsetPx
        val cut = Path().apply {
            addOval(Rect(
                cx - cutRadiusPx, cy - cutRadiusPx,
                cx + cutRadiusPx, cy + cutRadiusPx))
        }
        return Outline.Generic(Path().apply {
            op(card, cut, PathOperation.Difference)
        })
    }
}

/** One place for "an image, or a drawn placeholder when there is none". */
@Composable
fun Art(
    bmp: ImageBitmap?, modifier: Modifier,
    icon: ImageVector? = null, tint: Color = TextMuted
) {
    if (bmp != null) {
        Image(bmp, null, modifier, contentScale = ContentScale.Crop)
    } else {
        Box(
            modifier.background(
                Brush.verticalGradient(listOf(Card, Bg))
            ),
            contentAlignment = Alignment.Center
        ) {
            if (icon != null) {
                Icon(
                    icon, null, tint = tint.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxSize(0.34f)
                )
            }
        }
    }
}

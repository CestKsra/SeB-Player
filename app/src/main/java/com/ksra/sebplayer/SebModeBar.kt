package com.ksra.sebplayer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The mode shell: three modes in the bar, Home top-left of every mode
 * header, the drawer on the right. Nothing else lives here.
 *
 * Bar contents are settled: Music / Discovery / Library. Films and
 * Books are their own modes reached from the modes screen, so they are
 * not in the bar. Home left the bar because the header carries it.
 */
// SebMode is the one unified enum in SebHomeData.kt (Films package);
// this bar is generic (SebBarItem list) so Music and Books share it.

/** Mode/bar/header labels arrive in English from every caller;
 *  translate the known set here so Arabic mode never shows them raw. */
internal fun sebModeLabel(label: String): String =
    if (!Settings.isArabic) label else when (label) {
        "Home" -> "الهوم"; "Films" -> "الأفلام"; "Series" -> "مسلسلات"
        "Discovery" -> "اكتشف"; "Music" -> "الأغاني"
        "Downloads" -> "التنزيلات"; "Books" -> "الكتب"
        "Files" -> "الملفات"; "Photos" -> "الصور"
        "Library" -> "المكتبة"; "Track info" -> "معلومات التراك"
        "Menu" -> "القائمة"; "Back" -> "رجوع"
        else -> label
    }

/** Press feedback used by the bar and the header buttons. One scale
 *  ramp, one duration owner (Motion), reduced motion = no scale. */
@Composable
fun Modifier.sebModePress(onClick: () -> Unit): Modifier {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    // Animated dip (was an instant scale jump): spring in/out so
    // every bar cell, header circle and card using this press
    // feels the same under the finger. Animations off = no scale.
    val s by animateFloatAsState(
        targetValue = if (pressed && Settings.animations) 0.96f else 1f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 520f),
        label = "sebModePress")
    return this
        .scale(s)
        .then(Modifier)
        .clickableNoRipple(src, onClick)
}

@Composable
private fun Modifier.clickableNoRipple(
    src: MutableInteractionSource,
    onClick: () -> Unit,
): Modifier = this.then(
    clickable(
        interactionSource = src,
        indication = null,
        onClick = onClick,
    )
)


/** One cell of the bar: a label and its glyph. Both modes render their
 *  bar through the same composable so the two can never drift apart. */
data class SebBarItem(
    val label: String,
    val icon: ImageVector,
)

/**
 * The bar itself, for any mode. Equal cells, full width, no gaps: each
 * cell is 1/N of the screen, icon above its label.
 *
 * Music passes Music/Discovery/Library, Books passes Books/Discovery/
 * Library. Adding a mode never means touching this file.
 */
@Composable
fun SebModeBar(
    items: List<SebBarItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The bar owns the gesture-nav inset itself, so every mode
    // (Music/Books/Files/Photos) clears it exactly once and no
    // caller adds a second navigationBarsPadding around it.
    // Root already applies safeDrawingPadding once; adding
    // navigationBarsPadding here double-inset the bar and left
    // a dead strip under it (panel 1 F13). No divider: the
    // reference bar is flush and plain.
    Column(modifier.fillMaxWidth().background(Bg)) {
        Row(Modifier.fillMaxWidth().height(64.dp)) {
            items.forEachIndexed { index, item ->
                val on = index == selectedIndex
                val tint by animateColorAsState(
                    if (on) Amber else TextMuted,
                    tween(Motion.ms(180)),
                    label = "modeTint",
                )
                val pop by animateFloatAsState(
                    targetValue = if (on && Settings.animations) 1.12f else 1f,
                    animationSpec = spring(dampingRatio = 0.8f,
                        stiffness = 520f),
                    label = "modePop")
                Column(
                    Modifier.weight(1f).fillMaxWidth().height(64.dp)
                        .sebModePress { onSelect(index) }
                        .padding(horizontal = 4.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(item.icon, sebModeLabel(item.label), tint = tint,
                        modifier = Modifier.size(26.dp).scale(pop))
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = sebModeLabel(item.label),
                        color = tint,
                        fontSize = 12.5.sp,
                        fontWeight = if (on) FontWeight.SemiBold
                        else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/**
 * Mode header: Home, centred title/subtitle, optional trailing
 * actions, then the three-line menu — laid out in ONE Row, never
 * overlaid. The old Box centred the title on the full width while
 * the button Row sat on top of it, so Music's download/help circles
 * covered the end of "Music" and its count line (trial screenshot
 * 2026-12-17). The title now owns the space between the buttons and
 * ellipsises inside it; nothing can draw over it at any width.
 */
@Composable
fun SebModeHeader(
    title: String,
    onHome: () -> Unit,
    onMenu: (() -> Unit)?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().padding(
            start = SebSpec.Margin, end = SebSpec.Margin,
            top = 10.dp, bottom = 10.dp,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SebCircleButton(Icons.Outlined.Home,
            Settings.tr("Home", "الهوم"), onHome)
        Column(
            Modifier.weight(1f).padding(horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = sebModeLabel(title),
                style = SebSpecType.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = SebSpecType.rowMeta,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
        trailing()
        if (onMenu != null) {
            SebCircleButton(Icons.Outlined.Menu,
                Settings.tr("Menu", "القائمة"), onMenu)
        } else {
            Spacer(Modifier.width(44.dp))
        }
    }
}

/**
 * The reference mode menu (2026-12-17 sheets): a side panel sliding
 * in from the trailing edge over a scrim, profile header (amber
 * initial avatar + name + mode), icon rows, an amber-outlined
 * "Advanced settings" row and the version footer. Every mode menu
 * renders through this so none can fall back to the old app drawer
 * or drift into its own shape. Rows are supplied by the mode and
 * must be real (backed preference or existing destination).
 */
@Composable
fun SebModeSheet(
    open: Boolean,
    modeLabel: String,
    onDismiss: () -> Unit,
    onAdvanced: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = open,
            enter = fadeIn(tween(Motion.ms(160))),
            exit = fadeOut(tween(Motion.ms(140))),
        ) {
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    )
            )
        }
        AnimatedVisibility(
            visible = open,
            modifier = Modifier.align(Alignment.CenterEnd),
            enter = slideInHorizontally(
                animationSpec = tween(Motion.ms(300)),
                initialOffsetX = { it },
            ) + fadeIn(tween(Motion.ms(200))),
            exit = slideOutHorizontally(
                animationSpec = tween(Motion.ms(240)),
                targetOffsetX = { it },
            ) + fadeOut(tween(Motion.ms(160))),
        ) {
            Column(
                Modifier.fillMaxHeight()
                    .widthIn(min = 300.dp, max = 348.dp)
                    .fillMaxWidth(0.86f)
                    .clip(RoundedCornerShape(
                        topStart = 24.dp, bottomStart = 24.dp))
                    .background(SebSpec.MenuTop)
                    .border(1.dp, SebSpec.Hairline, RoundedCornerShape(
                        topStart = 24.dp, bottomStart = 24.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .statusBarsPadding().navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(52.dp).clip(CircleShape)
                            .background(Amber),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = initials(Profile.active.name),
                            color = SebSpec.OnAccent,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = Profile.active.name,
                            color = TextMain,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = modeLabel,
                            color = TextMuted,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Column(
                    Modifier.weight(1f)
                        .verticalScroll(rememberScrollState()),
                ) {
                    content()
                    if (onAdvanced != null) {
                        Spacer(Modifier.height(14.dp))
                        Row(
                            Modifier.fillMaxWidth().height(56.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Card)
                                .border(1.dp, GoldBorder,
                                    RoundedCornerShape(16.dp))
                                .sebModePress(onAdvanced)
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Outlined.Tune, null, tint = Amber,
                                modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(14.dp))
                            Text(
                                text = Settings.tr("Advanced settings",
                                    "إعدادات متقدمة"),
                                color = Amber,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                }
                Text(
                    text = "SeB Player · " + appVersionLabel(ctx),
                    color = TextMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

/** One reference-sheet row: icon, label, real value at the end. */
@Composable
fun SebModeSheetRow(
    icon: ImageVector,
    label: String,
    value: String = "",
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(56.dp)
            .clip(RoundedCornerShape(14.dp))
            .sebModePress(onClick)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = TextMain.copy(alpha = 0.88f),
            modifier = Modifier.size(23.dp))
        Spacer(Modifier.width(16.dp))
        Text(
            text = label,
            color = TextMain,
            fontSize = 16.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (value.isNotBlank()) {
            Spacer(Modifier.width(10.dp))
            Text(
                text = value,
                color = TextMuted,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 130.dp),
            )
        }
    }
}

/** One reference-sheet toggle row: amber switch, real preference. */
@Composable
fun SebModeSheetToggle(
    icon: ImageVector,
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(56.dp)
            .clip(RoundedCornerShape(14.dp))
            .sebModePress { onCheckedChange(!checked) }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = TextMain.copy(alpha = 0.88f),
            modifier = Modifier.size(23.dp))
        Spacer(Modifier.width(16.dp))
        Text(
            text = label,
            color = TextMain,
            fontSize = 16.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.Black,
                checkedTrackColor = Amber,
                uncheckedThumbColor = TextMuted,
                uncheckedTrackColor = SebSpec.SurfaceHi,
            ),
        )
    }
}

/** The one circular header button shape. 48 dp, surface fill, hairline. */
@Composable
fun SebCircleButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = TextMain,
    size: Int = 48,
) {
    Box(
        Modifier.size(size.dp).clip(CircleShape)
            .background(SebSpec.SurfaceHi)
            .sebModePress(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = tint, modifier = Modifier.size((size * 0.46f).dp))
    }
}

/** Rounded square button, used by the player's close and share slots. */
@Composable
fun SebSquareButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    size: Int = 48,
) {
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape(16.dp))
            .background(SebSpec.SurfaceHi)
            .border(1.dp, SebSpec.Hairline, RoundedCornerShape(16.dp))
            .sebModePress(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = TextMain, modifier = Modifier.size(22.dp))
    }
}

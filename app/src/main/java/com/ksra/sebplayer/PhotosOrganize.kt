package com.ksra.sebplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Organise, to the approved example: swipe review first, then
 * the settings that shape Albums / collections / the deck, then
 * smart collections with real counts. It never re-groups the
 * Photos date grid — that page is date order, always. Home sits
 * left like every other mode; no back arrow, this is a tab.
 */
@Composable
fun PhotosOrganizeScreen(
    totalPhotos: Int,
    smartAlbums: List<SmartAlbum>,
    rules: PhotoRules,
    onRules: (PhotoRules) -> Unit,
    onHome: () -> Unit,
    onSwipe: () -> Unit,
    onSmartAlbum: (String) -> Unit = {},
    onModeSelect: (SebPhotosMode) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(
                start = SebType.margin, end = SebType.margin,
                top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                SebCircleButton(Icons.Outlined.Home, Settings.tr("Home", "الرئيسية"), onHome)
                Column(
                    Modifier.weight(1f).padding(horizontal = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(Settings.tr("Organise", "تنظيم"), color = TextMain,
                        style = SebType.ScreenTitle, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = Settings.tr("$totalPhotos photos", "$totalPhotos صورة"),
                        color = TextMuted, style = SebType.Caption,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
                // Balances the Home circle so the title centres.
                Spacer(Modifier.size(48.dp))
            }
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState())
                    .padding(horizontal = SebType.margin),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Spacer(Modifier.height(4.dp))
                // ---- swipe review ----
                PhotoCard(title = Settings.tr("Swipe review", "مراجعة بالسحب")) {
                    Text(
                        Settings.tr(
                            "Go through photos one by one. Right keeps, " +
                                "left marks for the trash — nothing moves " +
                                "until you review the marked set.",
                            "عدّي على الصور واحدة واحدة. يمين يحتفظ، " +
                                "وشمال يعلّم للمهملات — مفيش حاجة بتتحرك " +
                                "لحد ما تراجع المجموعة المعلّمة."),
                        color = TextMuted, style = SebType.Body,
                    )
                    Spacer(Modifier.height(12.dp))
                    Box(
                        Modifier.fillMaxWidth().height(52.dp)
                            .clip(RoundedCornerShape(SebType.cardRadius))
                            .background(
                                if (totalPhotos > 0) SebSpec.Accent
                                else SebSpec.SurfaceLo)
                            .then(if (totalPhotos > 0)
                                Modifier.sebModePress(onSwipe)
                                else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.SwapHoriz, null,
                                tint = if (totalPhotos > 0)
                                    SebSpec.OnAccent else TextMuted,
                                modifier = Modifier.size(20.dp))
                            Spacer(Modifier.size(8.dp))
                            Text(
                                if (totalPhotos > 0)
                                    Settings.tr("Start swipe review",
                                        "ابدأ المراجعة بالسحب")
                                else Settings.tr(
                                    "No photos to organise",
                                    "مفيش صور للتنظيم"),
                                color = if (totalPhotos > 0)
                                    SebSpec.OnAccent else TextMuted,
                                style = SebType.BodyStrong, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                // ---- settings ----
                PhotoCard(title = Settings.tr("Settings", "الإعدادات")) {
                    RuleRow(Settings.tr("Separate screenshots", "افصل لقطات الشاشة"),
                        Settings.tr("Screenshots get their own album", "لقطات الشاشة ليها ألبوم لوحدها"),
                        rules.splitScreenshots) {
                        onRules(rules.copy(splitScreenshots = it))
                    }
                    RuleRow(Settings.tr("Merge duplicates", "ادمج المكرر"),
                        Settings.tr("Same name and size once in albums and swipe", "نفس الاسم والحجم مرة واحدة في الألبومات والسحب"),
                        rules.mergeDuplicates) {
                        onRules(rules.copy(mergeDuplicates = it))
                    }
                    RuleRow(Settings.tr("Day headings", "عناوين الأيام"),
                        Settings.tr("Today / Yesterday over each day in Photos", "النهارده / امبارح فوق كل يوم في الصور"),
                        Settings.photosDayHeadings) {
                        Settings.photosDayHeadings = it
                        Settings.save()
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(Settings.tr("Grid columns", "أعمدة الشبكة"), color = TextMain,
                        style = SebType.Body, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(),
                        horizontalArrangement =
                            Arrangement.spacedBy(SebType.gutter)) {
                        listOf(2, 3, 4, 5).forEach { columns ->
                            GroupChip(
                                label = "$columns",
                                selected =
                                    Settings.photosColumns == columns,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    Settings.photosColumns = columns
                                    Settings.save()
                                },
                            )
                        }
                    }
                }
                // ---- smart collections, real counts ----
                PhotoCard(title = Settings.tr("Smart collections", "مجموعات ذكية")) {
                    Column(verticalArrangement =
                        Arrangement.spacedBy(SebType.gutter)) {
                        smartAlbums.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(),
                                horizontalArrangement =
                                    Arrangement.spacedBy(SebType.gutter)) {
                                pair.forEach { a ->
                                    Row(
                                        Modifier.weight(1f)
                                            .clip(RoundedCornerShape(
                                                SebType.cardRadius))
                                            .background(SebSpec.SurfaceLo)
                                            .border(1.dp, SebSpec.Hairline,
                                                RoundedCornerShape(
                                                    SebType.cardRadius))
                                            .then(if (a.count > 0)
                                                Modifier.sebModePress {
                                                    onSmartAlbum(a.id) }
                                                else Modifier)
                                            .padding(horizontal = 12.dp,
                                                vertical = 12.dp),
                                        verticalAlignment =
                                            Alignment.CenterVertically,
                                    ) {
                                        Icon(smartAlbumIcon(a.id), null,
                                            tint = if (a.count > 0)
                                                SebSpec.Accent else TextMuted,
                                            modifier = Modifier.size(22.dp))
                                        Spacer(Modifier.size(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(smartAlbumLabel(a.id, a.label), color = TextMain,
                                                style = SebType.Body,
                                                maxLines = 1,
                                                overflow =
                                                    TextOverflow.Ellipsis)
                                            Spacer(Modifier.height(2.dp))
                                            Text(Settings.tr("${a.count} photos", "${a.count} صورة"),
                                                color = TextMuted,
                                                style = SebType.Caption,
                                                maxLines = 1,
                                                overflow =
                                                    TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                                if (pair.size == 1)
                                    Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
            SebModeBar(
                items = SebPhotosMode.values().map {
                    SebBarItem(photosModeLabel(it), when (it) {
                        SebPhotosMode.PHOTOS ->
                            Icons.Outlined.PhotoLibrary
                        SebPhotosMode.ALBUMS -> Icons.Outlined.GridView
                        SebPhotosMode.ORGANIZE -> Icons.Outlined.Tune
                    })
                },
                selectedIndex = SebPhotosMode.ORGANIZE.ordinal,
                onSelect = { i ->
                    onModeSelect(SebPhotosMode.values()[i]) },
            )
        }
    }
}

private fun smartAlbumIcon(id: String): ImageVector = when (id) {
    "screens", "large" -> Icons.Outlined.Crop
    "wa" -> Icons.Outlined.ChatBubbleOutline
    "cam" -> Icons.Outlined.PhotoCamera
    "best" -> Icons.Outlined.StarBorder
    "recent" -> Icons.Outlined.Schedule
    else -> Icons.Outlined.Storage
}

/** A titled card. One fill, one radius, one border, for every card. */
@Composable
private fun PhotoCard(title: String,
                      content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(SebType.cardRadius))
            .background(SebSpec.SurfaceHi)
            .border(1.dp, SebSpec.Hairline,
                RoundedCornerShape(SebType.cardRadius))
            .padding(14.dp),
    ) {
        Text(title, color = TextMain, style = SebType.SectionTitle,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(10.dp))
        content()
    }
}

@Composable
private fun GroupChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val bg by androidx.compose.animation.animateColorAsState(
        if (selected) SebSpec.AccentSoft else SebSpec.SurfaceLo,
        androidx.compose.animation.core.tween(Motion.ms(180)),
        label = "groupChip")
    val line by androidx.compose.animation.animateColorAsState(
        if (selected) SebSpec.Accent else SebSpec.Hairline,
        androidx.compose.animation.core.tween(Motion.ms(180)),
        label = "groupChipLine")
    Box(
        modifier.height(44.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(if (selected) 1.5.dp else 1.dp, line,
                RoundedCornerShape(999.dp))
            .sebModePress(onClick)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label,
            color = if (selected) SebSpec.Accent else TextMuted,
            style = SebType.Label, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center)
    }
}

@Composable
private fun RuleRow(label: String, detail: String, on: Boolean,
                    onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .sebModePress { onChange(!on) }
        .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = TextMain, style = SebType.Body,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, color = TextMuted, style = SebType.Caption,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.size(8.dp))
        Switch(
            checked = on,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = SebSpec.OnAccent,
                checkedTrackColor = SebSpec.Accent,
                uncheckedThumbColor = TextMuted,
                uncheckedTrackColor = SebSpec.SurfaceLo,
                uncheckedBorderColor = SebSpec.Hairline,
            ),
        )
    }
}

/** Main Organise labels in the app language (ids stay stable;
 *  PhotosData/PhotosLibrary labels are the English fallback). */
private fun smartAlbumLabel(id: String, fallback: String): String =
    when (id) {
        "screens" -> Settings.tr("Screenshots", "لقطات الشاشة")
        "wa" -> Settings.tr("WhatsApp", "واتساب")
        "cam" -> Settings.tr("Camera", "الكاميرا")
        "best" -> Settings.tr("Best", "الأفضل")
        "large" -> Settings.tr("Large screenshots",
            "لقطات شاشة كبيرة")
        "recent" -> Settings.tr("Recent", "الأحدث")
        else -> fallback
    }

private fun photosModeLabel(mode: SebPhotosMode): String =
    when (mode) {
        SebPhotosMode.PHOTOS -> Settings.tr("Photos", "الصور")
        SebPhotosMode.ALBUMS -> Settings.tr("Albums", "الألبومات")
        SebPhotosMode.ORGANIZE -> Settings.tr("Organise", "تنظيم")
    }

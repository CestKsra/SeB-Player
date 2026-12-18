package com.ksra.sebplayer

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The eight sections. One row each, nothing nested. */
enum class SebSettingsSection(val title: String, val detail: String) {
    APPEARANCE("Appearance", "Theme, accent, language, animations"),
    PLAYBACK("Playback", "Gestures, speed, resume, PiP"),
    SUBTITLES("Subtitles", "Language, size, position, download"),
    DOWNLOADS("Downloads & library", "Folder, quality, verification"),
    USERS("Profiles & users", "PIN, permissions, who's watching"),
    PRIVACY("Privacy & lock", "App lock, screenshots, vault, sync"),
    STORAGE("Storage & backup", "Backup, QR, export, import"),
    ABOUT("About & contact", "Version, updates, terms, contact"),
}

/** Localised title; the enum title stays the English search key. */
fun SebSettingsSection.localizedTitle(): String = Settings.tr(title, when (this) {
    SebSettingsSection.APPEARANCE -> "المظهر"
    SebSettingsSection.PLAYBACK -> "التشغيل"
    SebSettingsSection.SUBTITLES -> "الترجمة"
    SebSettingsSection.DOWNLOADS -> "التنزيلات والمكتبة"
    SebSettingsSection.USERS -> "الحسابات"
    SebSettingsSection.PRIVACY -> "الخصوصية والقفل"
    SebSettingsSection.STORAGE -> "المساحة والنسخ"
    SebSettingsSection.ABOUT -> "حول والتواصل"
})

fun SebSettingsSection.localizedDetail(): String = Settings.tr(detail, when (this) {
    SebSettingsSection.APPEARANCE -> "الثيم واللون واللغة والأنيميشن"
    SebSettingsSection.PLAYBACK -> "الإيماءات والسرعة والاستئناف والصورة المصغرة"
    SebSettingsSection.SUBTITLES -> "اللغة والحجم والمكان والتنزيل"
    SebSettingsSection.DOWNLOADS -> "المجلد والجودة والتحقق"
    SebSettingsSection.USERS -> "الرقم السري والصلاحيات ومين بيتفرج"
    SebSettingsSection.PRIVACY -> "قفل التطبيق والصور والخزنة والمزامنة"
    SebSettingsSection.STORAGE -> "النسخ والـQR والتصدير والاستيراد"
    SebSettingsSection.ABOUT -> "الإصدار والتحديثات والشروط والتواصل"
})

/** The SettingsScreen tab this section really opens. Section titles
 *  are NOT tab names: passing one landed search on a blank page. */
fun SebSettingsSection.settingsTab(): String = when (this) {
    SebSettingsSection.APPEARANCE -> "Appearance"
    SebSettingsSection.PLAYBACK -> "Playback"
    SebSettingsSection.SUBTITLES -> "Subtitles"
    SebSettingsSection.DOWNLOADS, SebSettingsSection.STORAGE -> "Downloads"
    SebSettingsSection.USERS -> "Profiles & users"
    SebSettingsSection.PRIVACY, SebSettingsSection.ABOUT -> "Privacy"
}

private fun SebSettingsSection.icon(): ImageVector = when (this) {
    SebSettingsSection.APPEARANCE -> Icons.Outlined.Palette
    SebSettingsSection.PLAYBACK -> Icons.Outlined.PlayCircle
    SebSettingsSection.SUBTITLES -> Icons.Outlined.Subtitles
    SebSettingsSection.DOWNLOADS -> Icons.Outlined.Download
    SebSettingsSection.USERS -> Icons.Outlined.People
    SebSettingsSection.PRIVACY -> Icons.Outlined.Lock
    SebSettingsSection.STORAGE -> Icons.Outlined.Storage
    SebSettingsSection.ABOUT -> Icons.Outlined.Info
}

/**
 * SETTINGS MENU — the new side sheet (reference 2026-12-17): a drawer
 * panel sliding in from the trailing edge over a scrim, profile header
 * (amber initial avatar + name), icon rows, an amber "Advanced
 * settings" row and the version footer. This is what the Home header
 * tune icon opens; it must never fall back to the old full-screen
 * settings list. Section bodies still live in the existing settings
 * screens, reached directly per section.
 */
@Composable
fun SebSettingsIndex(
    motion: SebMotion,
    versionLabel: String,
    onOpen: (SebSettingsSection) -> Unit,
    onBack: () -> Unit,
    // Host stage (SebSettingsHost): the same index as a calm
    // full page in the new style, so Back from a section lands
    // here — never on the old category list, never flipping
    // the whole UI to another mode.
    fullScreen: Boolean = false,
) {
    BackHandler { onBack() }
    if (fullScreen) {
        SebSettingsIndexPage(motion, versionLabel, onOpen, onBack)
        return
    }
    var shown by remember { mutableStateOf(!motion.enabled) }
    LaunchedEffect(Unit) { shown = true }
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(visible = shown,
            enter = fadeIn(tween(motion.fast))) {
            Box(Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.62f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null) { onBack() })
        }
        AnimatedVisibility(visible = shown,
            modifier = Modifier.align(Alignment.CenterEnd),
            enter = slideInHorizontally(tween(motion.normal)) { it } +
                fadeIn(tween(motion.fast))) {
            Column(
                Modifier.fillMaxHeight()
                    .widthIn(min = 300.dp, max = 360.dp)
                    .fillMaxWidth(0.88f)
                    .clip(RoundedCornerShape(
                        topStart = 24.dp, bottomStart = 24.dp))
                    .background(Bg)
                    .border(1.dp, GoldBorder, RoundedCornerShape(
                        topStart = 24.dp, bottomStart = 24.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null) {}
                    .statusBarsPadding().navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(52.dp).clip(CircleShape)
                        .background(Amber),
                        contentAlignment = Alignment.Center) {
                        Text(initials(Profile.active.name),
                            color = Color.Black, fontSize = 17.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(Profile.active.name, color = TextMain,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Text(Settings.tr("Settings", "الإعدادات"),
                            color = TextMuted, fontSize = 13.sp,
                            maxLines = 1)
                    }
                }
                Spacer(Modifier.height(18.dp))
                Column(Modifier.weight(1f)
                    .verticalScroll(rememberScrollState())) {
                    SebSettingsSection.values()
                        .forEachIndexed { i, s ->
                        SebStagger(i, motion) {
                            Row(
                                Modifier.fillMaxWidth()
                                    .heightIn(min = 64.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .sebPress(motion) { onOpen(s) }
                                    .padding(horizontal = 6.dp,
                                        vertical = 8.dp),
                                verticalAlignment =
                                    Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(42.dp)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(
                                        Amber.copy(alpha = 0.14f)),
                                    contentAlignment =
                                        Alignment.Center) {
                                    Icon(s.icon(), s.title, tint = Amber,
                                        modifier = Modifier.size(22.dp))
                                }
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(s.localizedTitle(),
                                        color = TextMain,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 2,
                                        overflow =
                                            TextOverflow.Ellipsis)
                                    Text(s.localizedDetail(), color = TextMuted,
                                        fontSize = 12.sp, maxLines = 2,
                                        overflow =
                                            TextOverflow.Ellipsis)
                                }
                                Icon(
                                    Icons.AutoMirrored.Outlined
                                        .ArrowForward,
                                    null, tint = TextMuted,
                                    modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                }
                Text("SeB Player · " + versionLabel.removePrefix("v"),
                    color = TextMuted, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}

/**
 * GENERAL SETTINGS — the full-screen grouped page from Shehab's
 * 2026-12-17 reference (profile header, Appearance / Photos /
 * Files groups). This is what Home Settings opens. Every row is
 * real: language and accent apply app-wide the moment they are
 * picked, Photos density/day headings drive the Photos grid,
 * Files rows drive FilesPrefs. Advanced opens the section index.
 */
@Composable
fun SebGeneralSettings(
    motion: SebMotion,
    versionLabel: String,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onAdvanced: () -> Unit,
    onBackup: () -> Unit = onAdvanced,
    onCloud: () -> Unit = {},
) {
    BackHandler { onBack() }
    val ctx = LocalContext.current
    remember { FilesPrefs.load(ctx); SebCloud.load(ctx); true }
    // Auto-backup daily check on settings open (IO; at most once a
    // day, local + cloud folder when connected — see SebCloud).
    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.IO) {
            runCatching { SebCloud.maybeAutoBackup(ctx) } }
    }
    var colorOpen by remember { mutableStateOf(false) }
    val accentNames = listOf(
        "Amber" to "كهرماني", "Gold" to "ذهبي", "Clay" to "طيني",
        "Sage" to "مريمي", "Teal" to "فيروزي", "Violet" to "بنفسجي",
        "Rose" to "وردي", "Ivory" to "عاجي")
    val accentIdx = accentOptions.indexOf(Settings.accentArgb)
    CompositionLocalProvider(
        LocalLayoutDirection provides
            if (Settings.isArabic) LayoutDirection.Rtl
            else LayoutDirection.Ltr) {
    Column(Modifier.fillMaxSize().background(Bg)
        .statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp,
                vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(Settings.tr("Settings", "الإعدادات"), color = TextMain,
                fontSize = 26.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, modifier = Modifier.weight(1f))
            Box(Modifier.size(48.dp).clip(CircleShape).background(Card)
                .sebPress(motion) { onBack() },
                contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack,
                    Settings.tr("Back", "رجوع"), tint = TextMain,
                    modifier = Modifier.size(24.dp))
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)) {
            // ---- profile header ----
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(64.dp).clip(CircleShape)
                    .background(Amber.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center) {
                    Text(initials(Profile.active.name),
                        color = TextMain, fontSize = 24.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1)
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(Profile.active.name, color = TextMain,
                        fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Settings.tr("Personal profile", "الملف الشخصي"),
                        color = TextMuted, fontSize = 14.sp, maxLines = 1)
                }
                Text(Settings.tr("Edit", "تعديل"), color = Amber,
                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp))
                        .sebPress(motion) { onEdit() }
                        .padding(horizontal = 12.dp, vertical = 10.dp))
            }
            Spacer(Modifier.height(18.dp))

            GeneralGroup(Settings.tr("Appearance", "المظهر")) {
                GeneralValueRow(Settings.tr("Language", "اللغة"),
                    if (Settings.isArabic) "العربية" else "English",
                    motion) {
                    Settings.applyAppLanguage(
                        if (Settings.isArabic) "en" else "ar")
                }
                GeneralDivider()
                GeneralValueRow(Settings.tr("App color", "لون التطبيق"),
                    accentNames.getOrNull(accentIdx)?.let {
                        Settings.tr(it.first, it.second) }
                        ?: Settings.tr("Custom", "مخصص"), motion) {
                    colorOpen = !colorOpen
                }
                if (colorOpen) {
                    Column(Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement =
                            androidx.compose.foundation.layout.Arrangement
                                .spacedBy(10.dp)) {
                      accentOptions.chunked(4).forEach { chunk ->
                        Row(horizontalArrangement =
                            androidx.compose.foundation.layout.Arrangement
                                .spacedBy(10.dp)) {
                        chunk.forEach { c ->
                            Box(Modifier.size(40.dp).clip(CircleShape)
                                .background(Color(c))
                                .border(
                                    if (Settings.accentArgb == c) 2.dp
                                    else 1.dp,
                                    if (Settings.accentArgb == c) TextMain
                                    else GoldBorder, CircleShape)
                                .sebPress(motion) {
                                    Settings.applyAccent(c) },
                                contentAlignment = Alignment.Center) {
                                if (Settings.accentArgb == c)
                                    Icon(Icons.Outlined.Check, null,
                                        tint = Color.Black,
                                        modifier = Modifier.size(18.dp))
                            }
                        }
                        }
                      }
                    }
                }
                GeneralDivider()
                GeneralValueRow(Settings.tr("Theme", "الثيم"),
                    when (Settings.darkness) {
                        0 -> Settings.tr("Pure black", "أسود")
                        2 -> Settings.tr("Charcoal", "فحمي")
                        else -> Settings.tr("Dark", "داكن") }, motion) {
                    Settings.darkness = when (Settings.darkness) {
                        1 -> 0; 0 -> 2; else -> 1 }
                    Settings.save()
                }
                GeneralDivider()
                // Shape applies app-wide: every shared corner radius
                // scales by Settings.shapeFactor.
                GeneralValueRow(Settings.tr("Shape", "الشكل"),
                    when (Settings.shapeStyle) {
                        "Sharp" -> Settings.tr("Sharp", "حاد")
                        "Soft" -> Settings.tr("Soft", "ناعم")
                        else -> Settings.tr("Rounded", "مدوّر") }, motion) {
                    Settings.applyShape(when (Settings.shapeStyle) {
                        "Rounded" -> "Soft"; "Soft" -> "Sharp"
                        else -> "Rounded" })
                }
                GeneralDivider()
                GeneralToggleRow(Settings.tr("Animations", "الأنيميشن"),
                    Settings.animations) {
                    Settings.animations = it; Settings.save()
                }
                GeneralDivider()
                GeneralToggleRow(Settings.tr("Calm night", "ليل هادي"),
                    Settings.eyeNightMode) {
                    Settings.eyeNightMode = it; Settings.save()
                }
                GeneralDivider()
                GeneralValueRow(Settings.tr("Text size", "حجم الخط"),
                    "${(Settings.fontScale * 100).toInt()}%", motion) {
                    Settings.fontScale = when {
                        Settings.fontScale < 1f -> 1f
                        Settings.fontScale < 1.15f -> 1.15f
                        Settings.fontScale < 1.3f -> 1.3f
                        else -> 0.9f }
                    Settings.save()
                }
            }
            Spacer(Modifier.height(22.dp))

            GeneralGroup(Settings.tr("Photos", "الصور")) {
                GeneralValueRow(
                    Settings.tr("Grid density", "كثافة الشبكة"),
                    when (Settings.photosColumns) {
                        2 -> Settings.tr("Two columns", "عمودان")
                        4 -> Settings.tr("Four columns", "أربعة أعمدة")
                        5 -> Settings.tr("Five columns", "خمسة أعمدة")
                        else -> Settings.tr("Three columns",
                            "ثلاثة أعمدة") }, motion) {
                    Settings.photosColumns = when (Settings.photosColumns) {
                        3 -> 4; 4 -> 2; 2 -> 5; else -> 3 }
                    Settings.save()
                }
                GeneralDivider()
                GeneralToggleRow(
                    Settings.tr("Day headings", "عناوين الأيام"),
                    Settings.photosDayHeadings) {
                    Settings.photosDayHeadings = it; Settings.save()
                }
            }
            Spacer(Modifier.height(22.dp))

            GeneralGroup(Settings.tr("Files", "الملفات")) {
                GeneralToggleRow(
                    Settings.tr("Show hidden", "إظهار المخفي"),
                    FilesPrefs.showHidden) {
                    FilesPrefs.showHidden = it; FilesPrefs.save()
                }
                GeneralDivider()
                GeneralValueRow(Settings.tr("Sort", "الترتيب"),
                    when (FilesPrefs.sort) {
                        "Name" -> Settings.tr("Name", "الاسم")
                        "Size" -> Settings.tr("Size", "الحجم")
                        "Duration" -> Settings.tr("Duration", "المدة")
                        else -> Settings.tr("Recent", "الأحدث") },
                    motion) {
                    FilesPrefs.sort = when (FilesPrefs.sort) {
                        "Recent" -> "Name"; "Name" -> "Size"
                        "Size" -> "Duration"; else -> "Recent" }
                    Settings.defaultSort = FilesPrefs.sort
                    FilesPrefs.save(); Settings.save()
                }
            }
            Spacer(Modifier.height(22.dp))
            GeneralGroup(Settings.tr("Cloud & backup",
                    "السحابة والنسخ")) {
                // SAF Drive folder, not in-app Google sign-in:
                // the value is the real connected folder name.
                GeneralValueRow(
                    Settings.tr("Cloud library (Drive folder)",
                        "مكتبة السحابة (فولدر درايف)"),
                    SebCloud.connectedName ?: Settings.tr(
                        "Not connected", "مش متوصل"),
                    motion) { onCloud() }
                GeneralDivider()
                GeneralToggleRow(
                    Settings.tr("Auto-backup daily",
                        "نسخ تلقائي يومي"),
                    SebCloud.autoBackup) {
                    SebCloud.setAutoBackup(ctx, it)
                }
                GeneralDivider()
                GeneralValueRow(
                    Settings.tr("Last auto-backup",
                        "آخر نسخة تلقائية"),
                    SebCloud.lastBackupLabel(),
                    motion) { onCloud() }
                GeneralDivider()
                GeneralValueRow(
                    Settings.tr("Settings & profiles",
                        "الإعدادات والبروفايلات"),
                    Settings.tr("Export / import", "تصدير / استيراد"),
                    motion) { onBackup() }
            }
            Spacer(Modifier.height(22.dp))

            Row(Modifier.fillMaxWidth().height(60.dp)
                .clip(RoundedCornerShape(20.dp)).background(Card)
                .border(1.dp, GoldBorder, RoundedCornerShape(20.dp))
                .sebPress(motion) { onAdvanced() }
                .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Tune, null, tint = Amber,
                    modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(14.dp))
                Text(Settings.tr("Advanced settings", "إعدادات متقدمة"),
                    color = Amber, fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                    modifier = Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Outlined.ArrowForward, null,
                    tint = Amber, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.height(18.dp))
            Text("SeB Player · " + versionLabel.removePrefix("v"),
                color = TextMuted, fontSize = 12.sp, maxLines = 1)
            Spacer(Modifier.height(28.dp))
        }
    }
    }
}

@Composable
private fun GeneralGroup(label: String,
                         content: @Composable () -> Unit) {
    Text(label, color = TextMuted, fontSize = 14.sp,
        fontWeight = FontWeight.Medium, maxLines = 1,
        modifier = Modifier.padding(bottom = 10.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
        .background(Card.copy(alpha = 0.72f))
        .border(1.dp, GoldBorder.copy(alpha = 0.6f),
            RoundedCornerShape(24.dp))) { content() }
}

@Composable
private fun GeneralDivider() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp)
        .height(1.dp).background(TextMuted.copy(alpha = 0.18f)))
}

@Composable
private fun GeneralValueRow(title: String, value: String,
                            motion: SebMotion, onClick: () -> Unit) {
    // Title and value STACK (Tank trial 2026-12-18): side by side
    // they squeezed each other on 360dp — "Cloud library (Drive
    // fol… Not connected" on one line, "Last auto-backup" glued
    // to its date. Title gets the full width and may wrap to two
    // lines; the value sits under it, ellipsised only if it is
    // genuinely longer than two lines.
    Row(Modifier.fillMaxWidth().heightIn(min = 68.dp)
        .sebPress(motion) { onClick() }
        .padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = TextMain, fontSize = 16.sp,
                fontWeight = FontWeight.Medium, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            Text(value, color = TextMuted, fontSize = 14.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(12.dp))
        Icon(Icons.AutoMirrored.Outlined.ArrowForward, null,
            tint = TextMuted, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun GeneralToggleRow(title: String, value: Boolean,
                             onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp)
        .sebModePress { onChange(!value) }
        .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = TextMain, fontSize = 16.sp,
            fontWeight = FontWeight.Medium, maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.Black,
                checkedTrackColor = Amber,
                uncheckedThumbColor = TextMuted,
                uncheckedTrackColor = Card))
    }
}

/**
 * SETTINGS BACK STACK (Tank trial 2026-12-18: "enter anything
 * here, press Back, it takes you to the old one / the whole UI
 * flips"). Root cause was routing, not the rows: a section tap
 * left the mode entirely (moreScreen = null, showSettings =
 * true) for the old full-screen SettingsScreen, and system
 * Back then hard-coded moreScreen = "newhome" — so Music /
 * Books / Files settings dumped the user on Home, and the
 * header Back landed on SettingsScreen's old category list.
 *
 * The host keeps one explicit stack inside the new UI:
 *   general -> advanced (index) -> section:<tab>
 * A direct section deep link starts at [advanced, section] so
 * Back always walks section -> index -> the mode it came from
 * (MainActivity owns the origin route and the stack string).
 * Stage changes are a short fade only: no scale, no rotation,
 * no slide that re-lays-out the page under the finger.
 */
fun sebSettingsInitialStack(tab: String?): List<String> =
    if (tab.isNullOrBlank() || tab == "Home") listOf("general")
    else listOf("advanced", "section:$tab")

/** One Back press. Empty result = leave Settings to the origin. */
fun sebSettingsBackStack(stack: List<String>): List<String> =
    if (stack.size <= 1) emptyList() else stack.dropLast(1)

/** Index sections that are real standalone destinations, not
 *  SettingsScreen tabs. Everything else opens its tab. */
fun sebSettingsDestination(section: SebSettingsSection): String? =
    when (section) {
        SebSettingsSection.USERS -> "profiles"
        SebSettingsSection.ABOUT -> "about"
        SebSettingsSection.STORAGE -> "backup"
        else -> null
    }

@Composable
fun SebSettingsHost(
    motion: SebMotion,
    versionLabel: String,
    stack: List<String>,
    onStackChange: (List<String>) -> Unit,
    onExit: () -> Unit,
    onOpenDestination: (String) -> Unit,
    onEditProfile: () -> Unit,
    sectionContent: @Composable (tab: String,
                                 onBack: () -> Unit) -> Unit,
) {
    val stages = stack.ifEmpty { listOf("general") }
    val top = stages.last()
    fun back() {
        val next = sebSettingsBackStack(stages)
        if (next.isEmpty()) onExit() else onStackChange(next)
    }
    // Section bodies (SettingsScreen) have no BackHandler of
    // their own, so this one owns system Back there. The
    // general/index stages declare their own handler calling
    // the same back(), composed later, so it wins there.
    BackHandler { back() }
    key(top) {
        val fade = remember(top) { Animatable(0f) }
        LaunchedEffect(top) {
            fade.snapTo(0f)
            fade.animateTo(1f, tween(motion.fast))
        }
        // code159: opaque background OUTSIDE the fade — alpha on
        // the whole box made Bg translucent, so the previous
        // screen ghosted through Settings during the fade.
        Box(Modifier.fillMaxSize().background(Bg)) {
          Box(Modifier.fillMaxSize()
            .alpha(0.35f + 0.65f * fade.value)) {
            when {
                top == "general" -> SebGeneralSettings(
                    motion, versionLabel,
                    onBack = { back() },
                    onEdit = onEditProfile,
                    onAdvanced = {
                        onStackChange(stages + "advanced") },
                    onBackup = { onOpenDestination("backup") },
                    onCloud = { onOpenDestination("cloud") })
                top == "advanced" -> SebSettingsIndex(
                    motion, versionLabel,
                    onOpen = { section ->
                        val dest = sebSettingsDestination(section)
                        if (dest != null) onOpenDestination(dest)
                        else onStackChange(
                            stages + "section:" +
                                section.settingsTab())
                    },
                    onBack = { back() },
                    fullScreen = true)
                top.startsWith("section:") -> sectionContent(
                    top.removePrefix("section:")) { back() }
                else -> SebGeneralSettings(
                    motion, versionLabel,
                    onBack = { back() },
                    onEdit = onEditProfile,
                    onAdvanced = {
                        onStackChange(listOf("general", "advanced")) },
                    onBackup = { onOpenDestination("backup") },
                    onCloud = { onOpenDestination("cloud") })
            }
          }
        }
    }
}

/** The index as a full page: profile header, one grouped card
 *  of section rows, version footer. Same rows/style as the
 *  sheet, balanced at 360dp — titles/details wrap to two
 *  lines instead of clipping. */
@Composable
private fun SebSettingsIndexPage(
    motion: SebMotion,
    versionLabel: String,
    onOpen: (SebSettingsSection) -> Unit,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxSize().background(Bg)
        .statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp,
                vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(Settings.tr("Settings", "الإعدادات"), color = TextMain,
                fontSize = 26.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, modifier = Modifier.weight(1f))
            Box(Modifier.size(48.dp).clip(CircleShape).background(Card)
                .sebPress(motion) { onBack() },
                contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack,
                    Settings.tr("Back", "رجوع"), tint = TextMain,
                    modifier = Modifier.size(24.dp))
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(56.dp).clip(CircleShape)
                    .background(Amber),
                    contentAlignment = Alignment.Center) {
                    Text(initials(Profile.active.name),
                        color = Color.Black, fontSize = 18.sp,
                        fontWeight = FontWeight.Bold, maxLines = 1)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(Profile.active.name, color = TextMain,
                        fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Settings.tr("Advanced settings",
                            "إعدادات متقدمة"),
                        color = TextMuted, fontSize = 13.sp, maxLines = 1)
                }
            }
            Spacer(Modifier.height(14.dp))
            Column(Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(Card.copy(alpha = 0.72f))
                .border(1.dp, GoldBorder.copy(alpha = 0.6f),
                    RoundedCornerShape(24.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp)) {
                SebSettingsSection.values().forEachIndexed { i, s ->
                    if (i > 0) GeneralDivider()
                    SebStagger(i, motion) {
                        Row(Modifier.fillMaxWidth()
                                .heightIn(min = 66.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .sebPress(motion) { onOpen(s) }
                                .padding(horizontal = 10.dp,
                                    vertical = 9.dp),
                            verticalAlignment =
                                Alignment.CenterVertically) {
                            Box(Modifier.size(44.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(Amber.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center) {
                                Icon(s.icon(), s.title, tint = Amber,
                                    modifier = Modifier.size(22.dp))
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(s.localizedTitle(),
                                    color = TextMain, fontSize = 16.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                                Text(s.localizedDetail(),
                                    color = TextMuted, fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(8.dp))
                            Icon(Icons.AutoMirrored.Outlined
                                    .ArrowForward,
                                null, tint = TextMuted,
                                modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            Text("SeB Player · " + versionLabel.removePrefix("v"),
                color = TextMuted, fontSize = 12.sp, maxLines = 1)
            Spacer(Modifier.height(28.dp))
        }
    }
}

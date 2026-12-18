package com.ksra.sebplayer

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Picked-file reads use SafePaths.readCapped (Security.kt):
// a picked URI is user-controlled, so every read is capped
// and an over-cap file returns null instead of OOMing.


val accentOptions = listOf(
    // Spec amber #E8A458 first (Vault §3); the rest are explicit
    // user alternatives, kept as a choice, never the default.
    0xFFE8A458.toInt(), 0xFFF0C078.toInt(), 0xFFD97757.toInt(), 0xFFA3B18A.toInt(),
    0xFF7FB3B0.toInt(), 0xFF9B8EC4.toInt(), 0xFFD48CA6.toInt(), 0xFFF5EFE6.toInt()
)

/** code154 Settings scroll entrance: fade + small rise,
 *  staggered by [index], graphicsLayer only (no re-measure,
 *  weak-phone safe). Replays as LazyColumn items enter.
 *  Respects the animations toggle via Motion.ms (0 = instant). */
@Composable
fun Modifier.settingsEnter(index: Int = 0): Modifier {
    if (!Settings.animations) return this
    val anim = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        anim.animateTo(1f, tween(Motion.ms(340),
            delayMillis = (index.coerceIn(0, 8) * 45),
            easing = FastOutSlowInEasing))
    }
    return this.graphicsLayer {
        alpha = anim.value
        translationY = (1f - anim.value) * 26f
    }
}

@Composable
fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    // New style (v2.10.5): kicker label + rL Card/GoldBorder
    // group card, shared by Settings/Backup/Profiles/About.
    // code154: entrance + smooth expand/collapse when content
    // height changes (permissions, previews, conditional rows).
    SebGroupCard(label = title, modifier = Modifier.settingsEnter()
        .animateContentSize(tween(Motion.ms(300),
            easing = FastOutSlowInEasing))) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            content()
        }
    }
}

@Composable
fun SwitchRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    // New-style grouped row; label wraps to 2 lines, never clipped.
    // code154: toggle springs slightly + track colour cross-fades.
    val toggleScale by animateFloatAsState(
        if (value) 1.07f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium), label = "toggleScale")
    val track by animateColorAsState(
        if (value) Amber else TextMuted.copy(alpha = 0.35f),
        tween(Motion.ms(240)), label = "toggleTrack")
    SebRow(title = label, modifier = Modifier.padding(horizontal = 0.dp),
        onClick = { onChange(!value); Settings.save() },
        trailing = {
            Switch(checked = value, onCheckedChange = { onChange(it); Settings.save() },
                modifier = Modifier.graphicsLayer {
                    scaleX = toggleScale; scaleY = toggleScale },
                colors = SwitchDefaults.colors(checkedThumbColor = Color.Black,
                    checkedTrackColor = track, uncheckedTrackColor = track,
                    uncheckedThumbColor = TextMuted))
        })
}

@Composable
fun ChoiceRow(label: String, options: List<String>, selected: String, onPick: (String) -> Unit) {
    val m = rememberSebMetrics()
    Column(Modifier.padding(vertical = 6.dp)) {
        SebFitText(label, m.body, color = TextMain,
            fontWeight = FontWeight.Medium, maxLines = 2)
        Spacer(Modifier.height(6.dp))
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { o ->
                // code154: chip colour cross-fades + selected chip
                // settles with a small spring (theme/shape picks).
                val chipBg by animateColorAsState(
                    if (selected == o) Amber else Bg,
                    tween(Motion.ms(260)), label = "chipBg")
                val chipScale by animateFloatAsState(
                    if (selected == o) 1.04f else 1f,
                    spring(dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium),
                    label = "chipScale")
                FilterChip(selected = selected == o, onClick = { onPick(o); Settings.save() },
                    modifier = Modifier.heightIn(min = 48.dp)
                        .graphicsLayer { scaleX = chipScale; scaleY = chipScale },
                    label = { SebChipLabel(o) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = chipBg, selectedLabelColor = Color.Black,
                        labelColor = TextMuted, containerColor = chipBg))
            }
        }
    }
}


/** Unified SeB slider: slim track + round thumb everywhere.
 *  (Material3's default thumb is an oversized vertical bar.) */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SebSlider(value: Float, onValueChange: (Float) -> Unit,
              modifier: Modifier = Modifier,
              valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
              onValueChangeFinished: (() -> Unit)? = null) {
    Slider(value = value, onValueChange = onValueChange,
        modifier = modifier.height(48.dp), valueRange = valueRange,
        onValueChangeFinished = onValueChangeFinished,
        thumb = {
            Box(Modifier.size(18.dp).clip(CircleShape).background(Amber)
                .border(2.dp, Color.Black.copy(alpha = 0.35f), CircleShape))
        },
        track = { state ->
            val frac = if (valueRange.endInclusive > valueRange.start)
                ((state.value - valueRange.start) /
                    (valueRange.endInclusive - valueRange.start))
                    .coerceIn(0f, 1f) else 0f
            val fillFrac by animateFloatAsState(frac,
                tween(Motion.ms(120)), label = "sliderFill")
            Box(Modifier.fillMaxWidth().height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(TextMuted.copy(alpha = 0.30f))) {
                Box(Modifier.fillMaxWidth(fillFrac).fillMaxHeight()
                    .clip(RoundedCornerShape(2.dp)).background(Amber))
            }
        })
}

@Composable
fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>,
              display: String, onChange: (Float) -> Unit) {
    val m = rememberSebMetrics()
    Column(Modifier.padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SebFitText(label, m.body, color = TextMain, maxLines = 2,
                modifier = Modifier.weight(1f))
            SebCountPill(display)
        }
        SebSlider(value = value, onValueChange = { onChange(it) },
            onValueChangeFinished = { Settings.save() }, valueRange = range)
    }
}

@Composable
fun ColorSwatches(selected: Int, options: List<Int> = accentOptions, onPick: (Int) -> Unit) {
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        options.forEach { c ->
            // code154: picked swatch springs up with an animated
            // ring; check scales/fades in (accent transition).
            val swScale by animateFloatAsState(
                if (selected == c) 1.14f else 1f,
                spring(dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium), label = "swScale")
            val ring by animateDpAsState(
                if (selected == c) 3.dp else 0.dp,
                tween(Motion.ms(220)), label = "swRing")
            Box(Modifier.size(48.dp)
                .graphicsLayer { scaleX = swScale; scaleY = swScale }
                .clip(CircleShape).background(Color(c))
                .border(ring, TextMain, CircleShape)
                .clickable { onPick(c); Settings.save() },
                contentAlignment = Alignment.Center) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = selected == c,
                    enter = scaleIn(tween(Motion.ms(200))) +
                        fadeIn(tween(Motion.ms(200))),
                    exit = scaleOut(tween(Motion.ms(140))) +
                        fadeOut(tween(Motion.ms(140)))) {
                    Icon(Icons.Outlined.Check, null,
                        tint = Color.Black, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/** Caption text honouring Settings font/bold/outline (preview + player share the rules). */
@Composable
fun CaptionPreviewText(text: String, sizeSp: Float, colorArgb: Int,
                       align: String = "center") {
    val family = when (Settings.subtitleFont) {
        "Sans" -> androidx.compose.ui.text.font.FontFamily.SansSerif
        "Serif" -> androidx.compose.ui.text.font.FontFamily.Serif
        "Monospace" -> androidx.compose.ui.text.font.FontFamily.Monospace
        "Cursive" -> androidx.compose.ui.text.font.FontFamily.Cursive
        else -> androidx.compose.ui.text.font.FontFamily.Default
    }
    val weight = if (Settings.subtitleBold) FontWeight.Bold else FontWeight.Normal
    // Per-line direction (reference JS): each line gets its own
    // first-strong-letter direction, so an Arabic line with an
    // English name reads RTL and an English line in an Arabic
    // file reads LTR; punctuation lands on the correct side.
    Column(horizontalAlignment = when (align) {
        "start" -> Alignment.Start; "end" -> Alignment.End
        else -> Alignment.CenterHorizontally }) {
        text.lines().take(6).forEach { line ->
            val dir = when (SubtitleEngine.detectDirection(line)) {
                "rtl" -> androidx.compose.ui.text.style.TextDirection.Rtl
                "ltr" -> androidx.compose.ui.text.style.TextDirection.Ltr
                else -> androidx.compose.ui.text.style.TextDirection.Content
            }
            val style = androidx.compose.ui.text.TextStyle(
                fontSize = sizeSp.sp, fontFamily = family,
                fontWeight = weight,
                textAlign = when (align) {
                    "start" -> androidx.compose.ui.text.style.TextAlign.Start
                    "end" -> androidx.compose.ui.text.style.TextAlign.End
                    else -> androidx.compose.ui.text.style.TextAlign.Center },
                textDirection = dir)
            Box {
                if (Settings.subtitleOutline >= 0.5f) {
                    val o = Settings.subtitleOutline
                    listOf(-o to 0f, o to 0f, 0f to -o, 0f to o)
                        .forEach { (x, y) ->
                            Text(line, color = Color.Black,
                                style = style, maxLines = 1,
                                modifier = Modifier.offset(x.dp, y.dp))
                        }
                }
                Text(line, color = Color(colorArgb), style = style,
                    maxLines = 1)
            }
        }
    }
}

/** Settings search index: label keywords -> category page.
 *  Top-level so it is built once, not rebuilt inside the
 *  LazyColumn DSL on every measure (v2.6.9 Settings hang). */
internal val settingsSearchIndex = listOf(
    "Profiles & users — who's watching, switch user auto-lock timeout البروفايل اليوزر" to "Profiles & users",
    "Profile PIN lock permissions access guest admin" to "Profiles & users",
    "App language English Arabic لغة البرنامج" to "Appearance",
    "Theme accent background custom image appearance view grid list columns" to "Appearance",
    "Gentle animations performance mode weak device battery smooth" to "Appearance",
    "Eye night mode warm dim comfort الوضع الليلي" to "Appearance",
    "Default sort font size" to "Appearance",
    "Double-tap seek gestures brightness volume swipe" to "Playback",
    "Long-press speed default speed" to "Playback",
    "Resume autoplay next background play picture in picture lock controls" to "Playback",
    "Subtitle font family size bold color background opacity outline position" to "Subtitles",
    "Preferred audio language default subtitle language auto-download subtitles" to "Subtitles",
    "Hide short videos group series movie length folders scan auto-scan" to "Downloads",
    "Cache storage clear cache downloads library backup QR" to "Downloads",
    "Storage Doctor big files duplicates free space تنظيف المساحة" to "Downloads",
    "App lock PIN screenshots vault privacy ad blocker popup tracker" to "Privacy",
    "Health Check crash log diagnostics safe mode sync export import" to "Privacy",
    "About version check for updates" to "Privacy",
    "Tutorials guides learn help شرح تعليم دروس" to "Tutorials")

/** Pure search match (every query word must appear in the label). */
internal fun settingsSearchHits(query: String): List<Pair<String, String>> {
    val words = query.trim().lowercase().split(" ").filter { it.isNotEmpty() }
    if (words.isEmpty()) return emptyList()
    return settingsSearchIndex.filter { (label, _) ->
        val hay = label.lowercase()
        words.all { hay.contains(it) }
    }
}

@Composable
fun SettingsScreen(folders: List<String>, onBack: () -> Unit, onReplayTutorial: () -> Unit,
                   onManualScan: () -> Unit = {}, scanning: Boolean = false,
                   onCancelScan: (() -> Unit)? = null,
                   scanProgress: String? = null,
                   scanResult: String? = null, initialTab: String = "Home",
                   videos: List<VideoItem> = emptyList(),
                   documents: List<DocItem> = emptyList(),
                   onOpenStorage: () -> Unit = {}) {
    val ctx = LocalContext.current
    val settingsScope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    var bgApplying by remember { mutableStateOf(false) }
    // Warm return: category + search survive activity recreation /
    // process death. Keyed on initialTab so an explicit deep link
    // (unified search -> category) still lands on that category.
    var settingsTab by rememberSaveable(initialTab) {
        mutableStateOf(initialTab) }
    var settingsQuery by rememberSaveable { mutableStateOf("") }
    // Hint visibility + tutorial count are read ONCE here, not
    // inside LazyColumn items: a disposed/recreated item used to
    // re-read prefs and re-run HintCard's expand animation,
    // shifting the list under the finger and cancelling taps
    // (v2.6.9 Settings hang: categories would not open).
    var showHint by remember { mutableStateOf(
        !ctx.getSharedPreferences("seb_tutorials", Context.MODE_PRIVATE)
            .getBoolean("settings_v264_seen", false)) }
    var showTutHint by remember { mutableStateOf(
        !ctx.getSharedPreferences("seb_tutorials", Context.MODE_PRIVATE)
            .getBoolean("tutorials_entry_hint_seen", false)) }
    val tutorialDone = remember(ctx,
        TutorialProgress.version.intValue) {
        TutorialProgress.doneCount(ctx) }
    // Derived outside the LazyColumn DSL: reading snapshot state
    // inside the list scope rebuilds the whole item list on
    // measure and is not a normal recomposition scope.
    val searching = settingsQuery.isNotBlank()
    val currentTab = settingsTab
    val searchHits = remember(settingsQuery) {
        settingsSearchHits(settingsQuery) }
    // Fresh scroll per category/search, same as the old per-tab
    // AnimatedContent copies — without keeping two lists alive.
    val settingsListState = remember(currentTab, searching) {
        androidx.compose.foundation.lazy.LazyListState() }
    // App-lock dialogs: "set" (new PIN x2), "off" (confirm current PIN)
    var lockDialog by remember { mutableStateOf<String?>(null) }
    var lockPin by remember { mutableStateOf("") }
    var lockPin2 by remember { mutableStateOf("") }
    var lockError by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().sebSpecBackground()) {
        SebScreenHeader(
            title = if (settingsTab == "Home" ||
                settingsQuery.isNotBlank()) "Settings" else settingsTab,
            // Host (SebSettingsHost) owns the back stack: header
            // Back must never flip to the old category list.
            onBack = onBack)
        OutlinedTextField(settingsQuery, { settingsQuery = it }, singleLine = true,
            placeholder = { Text("Search settings") },
            leadingIcon = { Icon(Icons.Outlined.Search, null, tint = TextMuted) },
            trailingIcon = if (settingsQuery.isNotBlank()) ({
                IconButton(onClick = { settingsQuery = "" }) {
                    Icon(Icons.Outlined.Close, "Clear", tint = TextMuted) }
            }) else null,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        Spacer(Modifier.height(12.dp))
        // Category switch is a direct swap, NOT AnimatedContent:
        // the old inner AnimatedContent (nested inside the outer
        // screen transition) kept the exiting LazyColumn composed
        // and hit-testable above the entering one while both huge
        // single-item category pages re-measured every frame —
        // on Shehab's very weak phone taps landed on the exiting
        // copy / stalled and categories would not open. One list,
        // stable item keys, instant switch (weak-device first).
        LazyColumn(state = settingsListState,
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp)) {
            if (searching) {
                if (searchHits.isEmpty()) item(key = "search-empty",
                        contentType = "search") {
                    Text("No settings match \u201C$settingsQuery\u201D.",
                        color = TextMuted, fontSize = 14.sp,
                        modifier = Modifier.padding(vertical = 12.dp))
                }
                itemsIndexed(searchHits, key = { _, it -> "search:" + it.first },
                        contentType = { _, _ -> "search" }) { idx, (label, tab) ->
                    Row(Modifier.settingsEnter(idx).fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Card)
                        .border(1.dp, GoldBorder, RoundedCornerShape(16.dp))
                        .clickable {
                            focusManager.clearFocus()
                            if (tab == "Tutorials") onReplayTutorial()
                            else { settingsTab = tab; settingsQuery = "" } }
                        .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(label.replaceFirstChar { it.uppercase() },
                                color = TextMain, fontSize = 15.sp)
                            Text(tab, color = Amber, fontSize = 12.sp)
                        }
                        Icon(Icons.AutoMirrored.Outlined.ArrowForward, null,
                            tint = TextMuted, modifier = Modifier.size(18.dp))
                    }
                }
            }
            if (currentTab == "Home" && !searching) {
                if (showHint) item(key = "home-hint",
                        contentType = "hint") {
                    HintCard(
                        Settings.tr("New Settings layout",
                            "شكل الإعدادات الجديد"),
                        Settings.tr(
                            "Categories instead of tabs. Appearance " +
                            "(theme, accent, background) has its own " +
                            "page now — search still finds everything.",
                            "أقسام بدل التابات. المظهر (الثيم واللون " +
                            "والخلفية) بقى في صفحة لوحده، والبحث " +
                            "لسه بيوصلك لأي حاجة.")) {
                        showHint = false
                        ctx.getSharedPreferences("seb_tutorials",
                            Context.MODE_PRIVATE).edit()
                            .putBoolean("settings_v264_seen", true).apply()
                    }
                }
                if (showTutHint) item(key = "home-tut-hint",
                        contentType = "hint") {
                    HintCard(
                        Settings.tr("Tutorials are here",
                            "الشروحات بقت هنا"),
                        Settings.tr(
                            "Short guides for everything new — profiles, " +
                            "captions repair, Arcade, QR backup and more. " +
                            "Tap Tutorials below; checkmarks are saved.",
                            "شروحات قصيرة لكل الجديد: الحسابات، إصلاح " +
                            "الترجمة، الأركيد، النسخ بالـQR وغيرها. " +
                            "دوس الشروحات تحت، والعلامات بتتحفظ.")) {
                        showTutHint = false
                        ctx.getSharedPreferences("seb_tutorials",
                            Context.MODE_PRIVATE).edit()
                            .putBoolean("tutorials_entry_hint_seen", true)
                            .apply()
                    }
                }
                item(key = "home-tutorials", contentType = "category") {
                    Row(Modifier.settingsEnter(0).fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(androidx.compose.ui.graphics.Brush
                            .linearGradient(listOf(
                                Amber.copy(alpha = 0.28f), Card)))
                        .border(1.dp, GoldBorder,
                            RoundedCornerShape(18.dp))
                        .clickable { focusManager.clearFocus(); onReplayTutorial() }
                        .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(44.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(Amber.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.School,
                                Settings.tr("Tutorials", "الشروحات"),
                                tint = Amber,
                                modifier = Modifier.size(23.dp))
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(Settings.tr("Tutorials", "الشروحات"),
                                color = TextMain, fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold)
                            Text(Settings.tr(
                                "Learn every feature, step by step",
                                "اتعلم كل ميزة خطوة بخطوة"),
                                color = TextMuted, fontSize = 13.sp,
                                maxLines = 2)
                        }
                        SebPill(
                            "$tutorialDone/" +
                                "${tutorialTopics.size}",
                            containerColor = Amber.copy(alpha = 0.16f),
                            contentColor = Amber, fontSize = 12.sp,
                            minHeight = 28.dp)
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.AutoMirrored.Outlined.ArrowForward,
                            null, tint = TextMuted,
                            modifier = Modifier.size(19.dp))
                    }
                }
                itemsIndexed(listOf(
                    Triple("Profiles & users",
                        "PIN · permissions · Who's watching",
                        Icons.Outlined.People),
                    Triple("Appearance", "Theme, accent, background, language",
                        Icons.Outlined.Palette),
                    Triple("Playback", "Gestures, speed, resume, PiP",
                        Icons.Outlined.PlayCircle),
                    Triple("Subtitles", "Font, size, colors, languages",
                        Icons.Outlined.Subtitles),
                    Triple("Downloads", "Library, scan, cache, storage",
                        Icons.Outlined.Download),
                    Triple("Privacy", "App lock, Health Check, sync, about",
                        Icons.Outlined.Lock)
                ), key = { _, it -> "cat:" + it.first },
                    contentType = { _, _ -> "category" }) { idx, (name, summary, icon) ->
                    Row(Modifier.settingsEnter(idx + 1).fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Card)
                        .border(1.dp, GoldBorder, RoundedCornerShape(18.dp))
                        .clickable { focusManager.clearFocus(); settingsTab = name }
                        .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(44.dp).clip(RoundedCornerShape(13.dp))
                            .background(Amber.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center) {
                            Icon(icon, name, tint = Amber,
                                modifier = Modifier.size(23.dp))
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(name, color = TextMain, fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold)
                            Text(summary, color = TextMuted, fontSize = 13.sp,
                                maxLines = 2)
                        }
                        Icon(Icons.AutoMirrored.Outlined.ArrowForward, null,
                            tint = TextMuted, modifier = Modifier.size(19.dp))
                    }
                }
            }
            if (currentTab == "Appearance" && !searching)
            item(key = "tab:Appearance", contentType = "page") { SectionCard("Appearance") {
                // Live preview: theme + accent + background together.
                // code154: preview cross-fades accent/theme and
                // morphs corner radius with the shape pick.
                val previewTop by animateColorAsState(
                    if (Settings.bgStyle == "Plain") Bg
                    else Amber.copy(alpha = 0.28f),
                    tween(Motion.ms(420)), label = "previewTop")
                val previewBg by animateColorAsState(Bg,
                    tween(Motion.ms(420)), label = "previewBg")
                val previewRadius by animateDpAsState(
                    (6 + 18 * Settings.shapeFactor).dp,
                    tween(Motion.ms(360),
                        easing = FastOutSlowInEasing),
                    label = "previewRadius")
                Box(Modifier.fillMaxWidth().height(104.dp)
                    .clip(RoundedCornerShape(previewRadius))
                    .background(androidx.compose.ui.graphics.Brush
                        .linearGradient(listOf(previewTop, previewBg)))
                    .border(1.dp, GoldBorder,
                        RoundedCornerShape(previewRadius))
                    .padding(14.dp)) {
                    Column {
                        Text("SeB Player", color = TextMain, fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold)
                        Text(Settings.bgStyle + " · " +
                            listOf("Pure black", "Calm dark", "Charcoal")
                                .getOrElse(Settings.darkness) { "Calm dark" },
                            color = TextMuted, fontSize = 12.sp)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            SebPill("Play", containerColor = Amber,
                                contentColor = Color.Black,
                                icon = Icons.Outlined.PlayArrow)
                            SebPill("Library", containerColor = Card,
                                contentColor = TextMain,
                                borderColor = GoldBorder)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                ChoiceRow(Settings.tr("App language", "لغة البرنامج"),
                    listOf("English", "العربية"),
                    if (Settings.isArabic) "العربية" else "English") {
                    Settings.applyAppLanguage(
                        if (it == "العربية") "ar" else "en")
                }
                Text(Settings.tr(
                    "Sets default subtitle, audio and notification language.",
                    "بتحدد لغة الترجمة والصوت والإشعارات الافتراضية."),
                    color = TextMuted, fontSize = 13.sp)
                HorizontalDivider(color = TextMuted.copy(alpha = 0.25f),
                    modifier = Modifier.padding(vertical = 10.dp))
                Text(Settings.tr("Theme", "المظهر"), color = TextMain, fontSize = 15.sp,
                    modifier = Modifier.padding(vertical = 6.dp))
                Row(Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(Triple("Pure black", 0, SebSpec.BgBottom),
                        Triple("Calm dark", 1, SebSpec.BgMid),
                        Triple("Charcoal", 2, SebSpec.SurfaceLo)
                    ).forEach { (name, idx, swatch) ->
                        val themeBorder by animateDpAsState(
                            if (Settings.darkness == idx) 2.5.dp else 1.dp,
                            tween(Motion.ms(240)), label = "themeBorder")
                        val themeBorderColor by animateColorAsState(
                            if (Settings.darkness == idx) Amber else GoldBorder,
                            tween(Motion.ms(300)), label = "themeBorderColor")
                        val themeScale by animateFloatAsState(
                            if (Settings.darkness == idx) 1.03f else 1f,
                            spring(dampingRatio =
                                Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMedium),
                            label = "themeScale")
                        Column(Modifier.weight(1f)
                            .graphicsLayer {
                                scaleX = themeScale; scaleY = themeScale }
                            .clip(RoundedCornerShape(14.dp))
                            .background(swatch)
                            .border(themeBorder, themeBorderColor,
                                RoundedCornerShape(14.dp))
                            .clickable {
                                Settings.darkness = idx; Settings.save() }
                            .heightIn(min = 84.dp)
                            .padding(vertical = 12.dp, horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center) {
                            Box(Modifier.size(22.dp).clip(CircleShape)
                                .background(Amber))
                            Spacer(Modifier.height(8.dp))
                            SebLabel(name, color = TextMain, fontSize = 12.sp)
                        }
                    }
                }
                Text(Settings.tr("Accent color", "لون التمييز"), color = TextMain, fontSize = 15.sp,
                    modifier = Modifier.padding(vertical = 6.dp))
                // One pick recolours the whole app (Amber/SebSpec
                // getters read Settings.accent) and is saved at once.
                ColorSwatches(Settings.accentArgb) { Settings.applyAccent(it) }
                // App-wide corner shape: shared radii everywhere
                // (cards, sheets, Home, Material shapes) scale by it.
                ChoiceRow(Settings.tr("Shape", "الشكل"),
                    listOf(Settings.tr("Sharp", "حاد"),
                        Settings.tr("Rounded", "مدوّر"),
                        Settings.tr("Soft", "ناعم")),
                    Settings.tr(Settings.shapeStyle, when (Settings.shapeStyle) {
                        "Sharp" -> "حاد"; "Soft" -> "ناعم"; else -> "مدوّر" })) { picked ->
                    Settings.applyShape(when (picked) {
                        "Sharp", "حاد" -> "Sharp"
                        "Soft", "ناعم" -> "Soft"
                        else -> "Rounded" })
                }
                Spacer(Modifier.height(8.dp))
                val bgPicker = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null && !bgApplying) {
                        bgApplying = true
                        settingsScope.launch {
                            val ok = withContext(
                                kotlinx.coroutines.Dispatchers.IO) {
                                runCatching {
                                    // Sampled decode, never the raw
                                    // (possibly 50MP) file: bounded
                                    // RAM + bounded stored size.
                                    val bounds = android.graphics
                                        .BitmapFactory.Options().apply {
                                            inJustDecodeBounds = true }
                                    ctx.contentResolver
                                        .openInputStream(uri)?.use {
                                            android.graphics.BitmapFactory
                                                .decodeStream(it, null, bounds)
                                        } ?: return@runCatching false
                                    if (bounds.outWidth <= 0 ||
                                        bounds.outHeight <= 0)
                                        return@runCatching false
                                    var sample = 1
                                    while (maxOf(bounds.outWidth,
                                            bounds.outHeight) /
                                        (sample * 2) >= 1600) sample *= 2
                                    val bmp = ctx.contentResolver
                                        .openInputStream(uri)?.use {
                                            android.graphics.BitmapFactory
                                                .decodeStream(it, null,
                                                    android.graphics
                                                        .BitmapFactory.Options()
                                                        .apply {
                                                            inSampleSize =
                                                                sample })
                                        } ?: return@runCatching false
                                    val dest = java.io.File(
                                        ctx.filesDir, "bg_image.jpg")
                                    val tmp = java.io.File(
                                        dest.absolutePath + ".tmp")
                                    val wrote = tmp.outputStream().use {
                                        bmp.compress(
                                            android.graphics.Bitmap
                                                .CompressFormat.JPEG, 85, it)
                                    }
                                    bmp.recycle()
                                    wrote && (tmp.renameTo(dest) ||
                                        runCatching {
                                            tmp.copyTo(dest, true)
                                            tmp.delete(); true
                                        }.getOrDefault(false))
                                }.getOrDefault(false)
                            }
                            bgApplying = false
                            if (ok) {
                                Settings.bgImagePath = java.io.File(
                                    ctx.filesDir, "bg_image.jpg")
                                    .absolutePath
                                Settings.save()
                            }
                        }
                    }
                }
                Text(Settings.tr("Background", "الخلفية"), color = TextMain, fontSize = 15.sp,
                    modifier = Modifier.padding(vertical = 6.dp))
                listOf(listOf("Spec", "Midnight", "Cinema"),
                    listOf("Music", "Forest", "Sunset", "Plain"))
                    .forEach { rowNames ->
                Row(Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    rowNames.forEach { name ->
                        val selected = Settings.bgStyle == name &&
                            Settings.bgImagePath.isBlank()
                        Column(Modifier.weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(androidx.compose.ui.graphics.Brush
                                .linearGradient(when (name) {
                                    "Midnight" -> listOf(
                                        Color(0xFF1D2A44), Color(0xFF0D1017))
                                    "Cinema" -> listOf(
                                        Color(0xFF5E1A1A), Color(0xFF140808))
                                    "Music" -> listOf(
                                        Color(0xFF3A1E5E), Color(0xFF10081E))
                                    "Forest" -> listOf(
                                        Color(0xFF1E4632), Color(0xFF08140E))
                                    "Sunset" -> listOf(
                                        Color(0xFF7A3A1E), Color(0xFF1A0E08))
                                    "Plain" -> listOf(Bg, Bg)
                                    else -> listOf(
                                        Amber.copy(alpha = 0.45f), Bg)
                                }))
                            .border(if (selected) 2.dp else 1.dp,
                                if (selected) Amber else GoldBorder,
                                RoundedCornerShape(14.dp))
                            .clickable {
                                // v2.7.1 (audit): style buttons were
                                // dead while a custom image was set.
                                if (Settings.bgImagePath.isNotBlank()) {
                                    SafePaths.deleteIfInside(
                                        Settings.bgImagePath,
                                        ctx.filesDir, ctx.cacheDir)
                                    Settings.bgImagePath = ""
                                }
                                Settings.bgStyle = name; Settings.save() }
                            .heightIn(min = 84.dp)
                            .padding(vertical = 12.dp, horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center) {
                            Icon(Icons.Outlined.Image, name, tint = Amber,
                                modifier = Modifier.size(22.dp))
                            Spacer(Modifier.height(8.dp))
                            SebLabel(name, color = TextMain, fontSize = 12.sp,
                                maxLines = 2)
                        }
                    }
                }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = {
                        bgPicker.launch(arrayOf("image/jpeg","image/png","image/webp","image/*")) },
                        enabled = !bgApplying,
                        modifier = Modifier.heightIn(min = 48.dp).heightIn(min = 48.dp)) {
                        SebLabel(if (bgApplying) "Applying…"
                            else if (Settings.bgImagePath.isBlank())
                            "Custom background image" else "Change background",
                            color = Amber, fontSize = 14.sp)
                    }
                    if (Settings.bgImagePath.isNotBlank())
                        TextButton(onClick = {
                            SafePaths.deleteIfInside(Settings.bgImagePath,
                                ctx.filesDir, ctx.cacheDir)
                            Settings.bgImagePath = ""; Settings.save()
                        }, modifier = Modifier.heightIn(min = 48.dp).heightIn(min = 48.dp)) {
                            SebLabel("Remove", color = TextMuted,
                                fontSize = 14.sp)
                        }
                }
                Text("A soft background art sits behind the app. On weak " +
                    "phones effects reduce automatically to stay smooth.",
                    color = TextMuted, fontSize = 13.sp)
                HorizontalDivider(color = TextMuted.copy(alpha = 0.25f),
                    modifier = Modifier.padding(vertical = 10.dp))
                ChoiceRow("View", listOf("Grid", "List"),
                    if (Settings.gridView) "Grid" else "List") { Settings.gridView = it == "Grid" }
                SliderRow("Columns", Settings.columns.toFloat(), 2f..5f, "${Settings.columns}") {
                    Settings.columns = it.toInt().coerceIn(2, 5)
                }
                SwitchRow("Gentle animations", Settings.animations) { Settings.animations = it }
                SwitchRow("Eye night mode", Settings.eyeNightMode) {
                    Settings.eyeNightMode = it; Settings.save() }
                Text("Warm, dimmer overlay over SeB screens for late-night " +
                    "eyes. The video player keeps its own brightness.",
                    color = TextMuted, fontSize = 13.sp)
                HorizontalDivider(color = TextMuted.copy(alpha = 0.25f),
                    modifier = Modifier.padding(vertical = 10.dp))
                Text("Weak-device mode", color = TextMain, fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(vertical = 6.dp))
                ChoiceRow("Performance mode", listOf("Auto", "Performance", "Balanced", "Quality"),
                    Settings.performanceMode) { Settings.performanceMode = it; Settings.save() }
                Text(when (Settings.performanceMode) {
                    "Performance" -> "Performance: short fade animations, " +
                        "no particles, smallest posters, lightest " +
                        "memory — smoothest on very weak phones."
                    "Balanced" -> "Balanced: gentle animations, no heavy " +
                        "particles, medium posters — a safe middle."
                    "Quality" -> "Quality: full animations, particles and " +
                        "sharpest posters, even on a weak phone (may feel slower)."
                    else -> "Auto: SeB measures your phone (detected: " +
                        Perf.tierLabel +
                        (if (Perf.ramGb > 0) ", ${"%.1f".format(Perf.ramGb)} GB RAM" else "") +
                        ") and picks the right level by itself."
                } + "\nNow: " + Perf.effectSummary,
                    color = TextMuted, fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 4.dp))
                ChoiceRow("Default sort", listOf("Recent", "Name", "Duration", "Size"),
                    Settings.defaultSort) { Settings.defaultSort = it }
                SliderRow("Font size", Settings.fontScale, 0.85f..1.3f,
                    "${(Settings.fontScale * 100).toInt()}%") { Settings.fontScale = it }
            } }
            if (currentTab == "Playback" && !searching)
            item(key = "tab:Playback", contentType = "page") { SectionCard("Playback") {
                ChoiceRow("Double-tap seek", listOf("5s", "10s", "15s", "30s"),
                    "${Settings.doubleTapSec}s") { Settings.doubleTapSec = it.dropLast(1).toInt() }
                SwitchRow("Brightness gesture (left side)", Settings.gestureBrightness) { Settings.gestureBrightness = it }
                SwitchRow("Volume gesture (right side)", Settings.gestureVolume) { Settings.gestureVolume = it }
                SwitchRow("Swipe to seek", Settings.gestureSeek) { Settings.gestureSeek = it }
                ChoiceRow("Long-press speed", listOf("1.5x", "2x", "2.5x", "3x"),
                    "${Settings.longPressSpeed}x".replace(".0x", "x")) {
                    Settings.longPressSpeed = it.dropLast(1).toFloat()
                }
                ChoiceRow("Default speed", listOf("0.75x", "1x", "1.25x", "1.5x"),
                    "${Settings.defaultSpeed}x".replace(".0x", "x")) {
                    Settings.defaultSpeed = it.dropLast(1).toFloat()
                }
                SwitchRow("Resume where I left off", Settings.resumeOn) { Settings.resumeOn = it }
                SliderRow("Resume after", Settings.resumeThresholdSec.toFloat(), 0f..60f,
                    "${Settings.resumeThresholdSec}s") { Settings.resumeThresholdSec = it.toInt() }
                SwitchRow("Autoplay next episode", Settings.autoplayNext) { Settings.autoplayNext = it }
                SwitchRow("Background play", Settings.backgroundPlay) { Settings.backgroundPlay = it }
                SwitchRow("Picture in picture", Settings.pipOn) { Settings.pipOn = it }
                SwitchRow("Lock controls by default", Settings.lockByDefault) { Settings.lockByDefault = it }
                // code169: escape hatch if decoder memory ever
                // pins files to the software decoder.
                var decoderMemoryCleared by remember {
                    mutableStateOf(false) }
                SebRow(
                    title = "Clear decoder memory",
                    detail = if (decoderMemoryCleared)
                        "Cleared — hardware decoding will be " +
                            "tried again"
                    else "Forget which files needed the " +
                        "software decoder",
                    modifier = Modifier.padding(horizontal = 0.dp),
                    onClick = {
                        DecoderMemory.clear(ctx)
                        decoderMemoryCleared = true
                    },
                    trailing = {
                        Text("Clear", color = Amber, maxLines = 1)
                    })
            } }
            if (currentTab == "Subtitles" && !searching)
            item(key = "tab:Subtitles", contentType = "page") { SectionCard("Subtitles") {
                // Live preview (v2.5.6): every control below updates it.
                Box(Modifier.fillMaxWidth().height(84.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF1A1A1A)),
                    contentAlignment = Alignment.BottomCenter) {
                    Box(Modifier.padding(bottom =
                            (SubtitlePosMath.bottomFraction(Settings.subtitlePos) * 84).dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(Settings.subtitleBgColorArgb)
                            .copy(alpha = Settings.subtitleBgAlpha))
                        .padding(horizontal = 10.dp, vertical = 3.dp)) {
                        CaptionPreviewText("Subtitle preview • ترجمة",
                            Settings.subtitleSize, Settings.subtitleColorArgb)
                    }
                }
                Spacer(Modifier.height(8.dp))
                ChoiceRow("Font family",
                    listOf("Default", "Sans", "Serif", "Monospace", "Cursive"),
                    Settings.subtitleFont) { Settings.subtitleFont = it }
                SliderRow("Font size", Settings.subtitleSize, 12f..32f,
                    "${Settings.subtitleSize.toInt()}sp") { Settings.subtitleSize = it }
                SwitchRow("Bold", Settings.subtitleBold) { Settings.subtitleBold = it }
                Text("Text color", color = TextMain, fontSize = 15.sp,
                    modifier = Modifier.padding(vertical = 6.dp))
                ColorSwatches(Settings.subtitleColorArgb, listOf(0xFFFFFFFF.toInt()) + accentOptions) { Settings.subtitleColorArgb = it }
                Text("Background color", color = TextMain, fontSize = 15.sp,
                    modifier = Modifier.padding(vertical = 6.dp))
                ColorSwatches(Settings.subtitleBgColorArgb, listOf(
                    0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF1A237E.toInt(),
                    0xFF4A148C.toInt(), 0xFFB71C1C.toInt(), 0xFF1B5E20.toInt())) {
                    Settings.subtitleBgColorArgb = it }
                SliderRow("Background opacity", Settings.subtitleBgAlpha, 0f..1f,
                    "${(Settings.subtitleBgAlpha * 100).toInt()}%") { Settings.subtitleBgAlpha = it }
                SliderRow("Outline", Settings.subtitleOutline, 0f..3f,
                    if (Settings.subtitleOutline < 0.5f) "Off"
                    else "%.1f".format(Settings.subtitleOutline)) {
                    Settings.subtitleOutline = it }
                ChoiceRow("Subtitle layout",
                    listOf("Classic", "Cinema", "Raised", "Top", "Smart", "Custom"),
                    Settings.subtitleLayout) { name ->
                    Settings.subtitleLayout = name
                    Settings.subtitleSmart = name == "Smart"
                    Settings.subtitlePos = when (name) {
                        "Cinema" -> 0f; "Raised" -> 0.20f
                        "Top" -> 0.92f; "Classic" -> 0.04f
                        else -> Settings.subtitlePos }
                    Settings.save()
                }
                SliderRow("Position (0% = very bottom)", Settings.subtitlePos,
                    0f..1f, "${(Settings.subtitlePos * 100).toInt()}%") {
                    Settings.subtitlePos = it
                    Settings.subtitleLayout = "Custom"
                    Settings.subtitleSmart = false }
                ChoiceRow("Preferred audio language", listOf("Any", "ar", "en", "ja", "ko"),
                    Settings.prefAudioLang.ifBlank { "Any" }) {
                    Settings.prefAudioLang = if (it == "Any") "" else it
                }
                ChoiceRow("Default subtitle language",
                    listOf("en", "ar", "Any", "ja", "ko"),
                    Settings.prefSubLang.ifBlank { "Any" }) {
                    Settings.prefSubLang = if (it == "Any") "" else it
                }
                SwitchRow("Auto-download subtitles", Settings.subtitleAutoDownload) {
                    Settings.subtitleAutoDownload = it }
            } }
            if (currentTab == "Downloads" && !searching)
            item(key = "tab:Downloads", contentType = "page") { SectionCard("Downloads & library") {
                SliderRow("Hide videos shorter than", Settings.hideShortSec.toFloat(), 0f..600f,
                    if (Settings.hideShortSec == 0) "Off" else "${Settings.hideShortSec}s") {
                    Settings.hideShortSec = it.toInt()
                }
                SwitchRow("Group series episodes", Settings.seriesGrouping) { Settings.seriesGrouping = it }
                SliderRow("Movie minimum length", Settings.movieMinMinutes.toFloat(), 20f..90f,
                    "${Settings.movieMinMinutes} min") {
                    Settings.movieMinMinutes = it.toInt()
                }
                Text("In Media, long files with a year or release tags are Movies. " +
                    "Clips, camera and chat videos are Videos. " +
                    "Use a card menu to move a file yourself.",
                    color = TextMuted, fontSize = 13.sp)
                if (folders.isNotEmpty()) {
                    Text("Folders to include in scan", color = TextMain, fontSize = 15.sp,
                        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                    folders.forEach { f ->
                        SwitchRow(f, !Settings.excludedFolders.contains(f)) { include ->
                            Settings.excludedFolders =
                                if (include) Settings.excludedFolders - f else Settings.excludedFolders + f
                        }
                    }
                }
                ChoiceRow("Auto-scan", listOf("On open", "Hourly", "Daily", "Off"),
                    Settings.autoScan) { Settings.autoScan = it }
                Text(when (Settings.autoScan) {
                    "Off" -> "New files appear only when you scan manually."
                    "Hourly" -> "Library refreshes at most once an hour."
                    "Daily" -> "Library refreshes at most once a day."
                    else -> "New downloads appear automatically."
                }, color = TextMuted, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                Button(modifier = Modifier.heightIn(min = 48.dp), onClick = onManualScan, enabled = !scanning,
                    colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color.Black)) {
                    if (scanning) {
                        SebLoading(size = 18.dp, color = Color.Black)
                        Spacer(Modifier.width(8.dp))
                        Text(scanProgress ?: "Scanning…",
                            fontWeight = FontWeight.SemiBold)
                    } else Text("Scan now", fontWeight = FontWeight.SemiBold)
                }
                if (scanning && onCancelScan != null)
                    OutlinedButton(modifier = Modifier.heightIn(min = 48.dp), onClick = onCancelScan) {
                        Text("Cancel", color = Amber,
                            fontWeight = FontWeight.SemiBold)
                    }
                }
                scanResult?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(it, color = Amber, fontSize = 13.sp)
                }
            
                HorizontalDivider(color = TextMuted.copy(alpha = 0.25f),
                    modifier = Modifier.padding(vertical = 10.dp))
                // ---- Storage Doctor: honest sizes, cache-only
                // one-tap cleanup; media deletes stay user-confirmed
                // in the Storage manager (system dialog). ----
                HorizontalDivider(color = TextMuted.copy(alpha = 0.25f),
                    modifier = Modifier.padding(vertical = 10.dp))
                Text("Storage Doctor", color = TextMain, fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold)
                var doctorTick by remember { mutableIntStateOf(0) }
                var doctor by remember {
                    mutableStateOf<List<Pair<String, Long>>?>(null) }
                var doctorMsg by remember { mutableStateOf<String?>(null) }
                val doctorScope = androidx.compose.runtime.rememberCoroutineScope()
                fun dirBytes(f: java.io.File): Long =
                    if (!f.exists()) 0 else if (f.isDirectory)
                        f.listFiles()?.sumOf { dirBytes(it) } ?: 0
                    else f.length()
                LaunchedEffect(doctorTick) {
                    doctor = withContext(kotlinx.coroutines.Dispatchers.IO) {
                        val rows = mutableListOf<Pair<String, Long>>()
                        rows += "Cache (safe to clear)" to dirBytes(ctx.cacheDir)
                        rows += "Posters (safe to clear)" to
                            dirBytes(java.io.File(ctx.filesDir, "posters"))
                        ctx.filesDir.listFiles()?.filter {
                            it.isDirectory && it.name != "posters" }
                            ?.map { it.name.replaceFirstChar { c -> c.uppercase() } to
                                dirBytes(it) }
                            ?.filter { it.second > 0 }
                            ?.sortedByDescending { it.second }?.take(4)
                            ?.let { rows += it }
                        rows += "SeB storage total" to dirBytes(ctx.filesDir)
                        rows
                    }
                }
                // Library stats off the main thread: the duplicate
                // scan is O(n^2) in the worst case and used to run
                // in composition when Downloads opened.
                var libraryStats by remember {
                    mutableStateOf<Triple<Long, List<VideoItem>,
                        Pair<Int, Long>>?>(null) }
                LaunchedEffect(videos, documents) {
                    libraryStats =
                        withContext(kotlinx.coroutines.Dispatchers.IO) {
                            val dupGroups = videos
                                .groupBy { it.title.lowercase() }.values
                                .filter { it.size > 1 }
                                .map { g -> g.filter { v ->
                                    g.any { o -> o.id != v.id &&
                                        (kotlin.math.abs(
                                            o.durationMs - v.durationMs) < 2000 ||
                                         o.sizeBytes == v.sizeBytes) } } }
                                .filter { it.size > 1 }
                            val dupWaste = dupGroups.sumOf { g ->
                                g.sortedByDescending { it.sizeBytes }
                                    .drop(1).sumOf { it.sizeBytes } }
                            Triple(videos.sumOf { it.sizeBytes },
                                videos.sortedByDescending { it.sizeBytes }
                                    .take(5),
                                dupGroups.size to dupWaste)
                        }
                }
                val biggest = libraryStats?.second ?: emptyList()
                if (doctor == null)
                    Text("Measuring…", color = TextMuted, fontSize = 13.sp)
                doctor?.forEach { (label, bytes) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Text(label, color = TextMuted, fontSize = 13.sp,
                            modifier = Modifier.weight(1f))
                        Text(fmtSize(bytes), color = TextMain, fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold)
                    }
                }
                if (videos.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text("Library: ${videos.size} videos (${fmtSize(libraryStats?.first ?: 0L)})" +
                        if (documents.isNotEmpty())
                            " · ${documents.size} documents (${fmtSize(documents.sumOf { it.sizeBytes })})"
                        else "",
                        color = TextMuted, fontSize = 13.sp)
                    if (biggest.isNotEmpty()) {
                        Text("Biggest files", color = TextMain, fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
                        biggest.forEach { v ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                Text(v.title, color = TextMuted, fontSize = 13.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f))
                                Text(fmtSize(v.sizeBytes), color = Amber,
                                    fontSize = 13.sp)
                            }
                        }
                    }
                    Text(when {
                            libraryStats == null ->
                                "Checking for duplicates…"
                            libraryStats!!.third.first == 0 ->
                                "No likely duplicate videos found."
                            else ->
                                "${libraryStats!!.third.first} likely " +
                                "duplicate group(s) — keeping one copy " +
                                "could free about " +
                                "${fmtSize(libraryStats!!.third.second)}."
                        },
                        color = TextMuted, fontSize = 13.sp,
                        modifier = Modifier.padding(top = 6.dp))
                }
                doctorMsg?.let {
                    Text(it, color = Amber, fontSize = 13.sp,
                        modifier = Modifier.padding(top = 6.dp)) }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = {
                        doctorScope.launch {
                            withContext(kotlinx.coroutines.Dispatchers.IO) {
                                ctx.cacheDir.deleteRecursively()
                                java.io.File(ctx.filesDir, "posters")
                                    .deleteRecursively()
                                java.io.File(ctx.filesDir, "artwork")
                                    .deleteRecursively()
                            }
                            // v2.7.1 (audit): cleared posters kept
                            // showing from in-memory caches.
                            Poster.clearMemory()
                            ArtCache.cache.evictAll()
                            ThumbCache.cache.evictAll()
                            ThumbCache.posters.evictAll()
                            doctorMsg = "Cache cleared. Posters will " +
                                "re-download when needed; your media is untouched."
                            doctorTick++
                        }
                    }, modifier = Modifier.heightIn(min = 48.dp).weight(1f)) {
                        Text("Clear cache only", color = Amber, maxLines = 1) }
                    Button(onClick = onOpenStorage,
                        modifier = Modifier.heightIn(min = 48.dp).weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Amber, contentColor = Color.Black)) {
                        Text("Review big files", fontWeight = FontWeight.SemiBold,
                            maxLines = 1) }
                }
                Text("Review opens the Storage manager, where every " +
                    "delete asks you (and Android) to confirm first — " +
                    "SeB never deletes your media by itself.",
                    color = TextMuted, fontSize = 12.sp,
                    modifier = Modifier.padding(top = 6.dp))
            } }
            if (currentTab == "Privacy" && !searching)
            item(key = "tab:Privacy", contentType = "page") {
                SectionCard("Privacy") {
                SwitchRow("Ad blocker (browser)", Settings.adBlock) {
                    Settings.adBlock = it }
                Text("Blocks ad & tracker domains, hides ad elements " +
                    "and stops popups in the in-app browser. " +
                    "Blocked this session: ${AdBlock.blockedCount}.",
                    color = TextMuted, fontSize = 13.sp)
                HorizontalDivider(color = TextMuted.copy(alpha = 0.25f),
                    modifier = Modifier.padding(vertical = 10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Lock, null, tint = Amber, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Screenshots allowed in the Vault", color = TextMain, fontSize = 15.sp)
                        Text("You can screenshot freely everywhere, " +
                            "including inside the Vault — screenshots " +
                            "are not blocked there.",
                            color = TextMuted, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(8.dp))
                SwitchRow("App lock (PIN on open)", Settings.appLockEnabled) { want ->
                    lockPin = ""; lockPin2 = ""; lockError = null
                    lockDialog = if (want) "set" else "off"
                }
                Text("Asks for a PIN when SeB opens fresh. Only a scrambled " +
                    "(hashed) copy is stored, encrypted on this phone. " +
                    "Forgot it? The only way back is clearing SeB's app " +
                    "data — that also deletes the Vault and private " +
                    "downloads, so keep the PIN somewhere safe.",
                    color = TextMuted, fontSize = 13.sp)
                if (Settings.appLockEnabled) {
                    TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                        lockPin = ""; lockPin2 = ""; lockError = null; lockDialog = "set"
                    }) { Text("Change app-lock PIN", color = Amber) }
                }
                Spacer(Modifier.height(4.dp))
                Text("Your settings, history, favorites, lists, profile and " +
                    "torrent list are encrypted on this phone. Torrent " +
                    "downloads stay private inside SeB until you export " +
                    "them. No account, no server — nothing to leak from " +
                    "our side, because there is no our side.",
                    color = TextMuted, fontSize = 13.sp)
            } }
            if (currentTab == "Privacy" && !searching)
            item(key = "tab:Privacy-troubleshooting",
                contentType = "page") {
                TroubleshootingEntryRow(onRetryScan = onManualScan) }
            if (currentTab == "Privacy" && !searching)
            item(key = "tab:Privacy-health", contentType = "page") {
                SectionCard("Health Check & Sync") {
                var health by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
                var syncStatus by remember { mutableStateOf("") }
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                Button(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                    scope.launch {
                        health = withContext(kotlinx.coroutines.Dispatchers.IO) {
                            HealthCheck.run(ctx) }
                    }
                }, colors = ButtonDefaults.buttonColors(
                    containerColor = Amber, contentColor = Color.Black)) {
                    Text("Run Health Check", fontWeight = FontWeight.SemiBold)
                }
                health.forEach { (k, v) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Text(k, color = TextMuted, fontSize = 13.sp,
                            modifier = Modifier.weight(1f))
                        Text(v, color = TextMain, fontSize = 13.sp,
                            modifier = Modifier.weight(1.4f))
                    }
                }
                // Full crash details: always visible (no Run needed),
                // selectable, copyable and shareable for diagnosis.
                var crashText by remember { mutableStateOf("") }
                var showCrash by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    crashText = withContext(kotlinx.coroutines.Dispatchers.IO) {
                        CrashLog.read(ctx) }
                }
                if (crashText.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showCrash = !showCrash },
                            modifier = Modifier.heightIn(min = 48.dp).weight(1.7f),
                            contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text(if (showCrash) "Hide crash details"
                                else "Show crash details", color = Amber,
                                maxLines = 1, softWrap = false)
                        }
                        val clipboard = androidx.compose.ui.platform
                            .LocalClipboardManager.current
                        OutlinedButton(onClick = {
                            clipboard.setText(androidx.compose.ui.text
                                .AnnotatedString(crashText))
                        }, modifier = Modifier.heightIn(min = 48.dp).weight(0.8f),
                            contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text("Copy", color = Amber,
                                maxLines = 1, softWrap = false) }
                        OutlinedButton(onClick = {
                            runCatching {
                                val send = android.content.Intent(
                                    android.content.Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(android.content.Intent.EXTRA_SUBJECT,
                                        "SeB Player crash log")
                                    putExtra(android.content.Intent.EXTRA_TEXT,
                                        crashText.takeLast(30_000))
                                }
                                ctx.startActivity(android.content.Intent
                                    .createChooser(send, "Share crash log"))
                            }
                        }, modifier = Modifier.heightIn(min = 48.dp).weight(0.9f),
                            contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text("Share", color = Amber,
                                maxLines = 1, softWrap = false) }
                    }
                    if (showCrash) {
                        Spacer(Modifier.height(8.dp))
                        Box(Modifier.fillMaxWidth().heightIn(max = 320.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF101014))
                            .verticalScroll(rememberScrollState())
                            .padding(12.dp)) {
                            androidx.compose.foundation.text.selection
                                .SelectionContainer {
                                Text(crashText, color = TextMain,
                                    fontSize = 12.sp,
                                    fontFamily = androidx.compose.ui.text.font
                                        .FontFamily.Monospace)
                            }
                        }
                    }
                }
                HorizontalDivider(color = TextMuted.copy(alpha = 0.25f),
                    modifier = Modifier.padding(vertical = 10.dp))
                Text("Continue everywhere — no server. Export a sync file, " +
                    "move it to your other phone yourself (Drive, Telegram, " +
                    "cable), then import it there. Progress, favorites, " +
                    "watchlist and lists merge, newest wins.",
                    color = TextMuted, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                val exportLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/json")) { uri ->
                    if (uri != null) scope.launch {
                        syncStatus = withContext(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching {
                                ctx.contentResolver.openOutputStream(uri)?.use {
                                    it.write(SyncFile.export(ctx).toByteArray()) }
                                "Sync file exported ✓"
                            }.getOrElse { "Export failed: ${it.message}" } }
                    }
                }
                val importLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) scope.launch {
                        syncStatus = withContext(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching {
                                val text = ctx.contentResolver
                                    .openInputStream(uri)?.use {
                                        SafePaths.readCapped(it, 5_000_000)
                                            ?.toString(Charsets.UTF_8) }
                                    ?: error("Could not read file")
                                SyncFile.import(ctx, text)
                            }.getOrElse { "Import failed: ${it.message}" } }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                        exportLauncher.launch("seb-sync.json") },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Amber, contentColor = Color.Black)) {
                        Text("Export sync file", fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                        importLauncher.launch(arrayOf("*/*")) }) {
                        Text("Import sync file", color = Amber)
                    }
                }
                if (syncStatus.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(syncStatus, color = Amber, fontSize = 13.sp)
                }
            } }
            if (currentTab == "Privacy" && !searching)
            item(key = "tab:Privacy-about", contentType = "page") {
                SectionCard("About") {
                val pkg = remember {
                    runCatching {
                        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
                        (info.versionName ?: "?") to
                            if (android.os.Build.VERSION.SDK_INT >= 28)
                                info.longVersionCode else @Suppress("DEPRECATION")
                                info.versionCode.toLong()
                    }.getOrDefault("?" to 0L)
                }
                var showUpdate by remember { mutableStateOf(false) }
                Text("SeB Player v${pkg.first} (${pkg.second}) — calm, simple, offline.\n" +
                    "Everything stays on your phone. No server, no account.",
                    color = TextMuted, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(modifier = Modifier.heightIn(min = 48.dp), onClick = onReplayTutorial,
                        colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color.Black)) {
                        Text(Settings.tr("Tutorials", "الشروحات"),
                            fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.height(10.dp))
                CheckForUpdatesRow()
                Text("Player powers: frame step, A-B repeat, " +
                    "0.25–3x speed, audio delay, screenshot, stats, " +
                    "zoom — all in the player menu. Subtitles: dual, " +
                    "layouts, Smart placement, translation offline.",
                    color = TextMuted, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 10.dp))
            } }
            if (currentTab == "Profiles & users" && !searching)
            item(key = "tab:Profiles & users", contentType = "page") { SectionCard("Profiles & users") {
                ProfilesManagementSection()
            } }
            item(key = "settings-bottom", contentType = "spacer") {
                Spacer(Modifier.height(24.dp)) }
        }
    }
    lockDialog?.let { mode ->
        AlertDialog(
            onDismissRequest = { lockDialog = null },
            containerColor = Card,
            title = { Text(
                if (mode == "set") "Set app-lock PIN" else "Turn off app lock",
                color = TextMain) },
            text = {
                Column {
                    Text(
                        if (mode == "set")
                            "Choose a 4-digit PIN. You'll enter it when SeB opens."
                        else "Enter your current 4-digit PIN to turn the app lock off.",
                        color = TextMuted, fontSize = 13.sp)
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = lockPin,
                        onValueChange = { lockPin = it.filter { c -> c.isDigit() }
                            .take(PIN_LENGTH) },
                        label = { Text(if (mode == "set")
                            "New PIN (4 digits)" else "Current PIN") },
                        singleLine = true,
                        visualTransformation =
                            androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Amber,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.15f),
                            focusedTextColor = TextMain, unfocusedTextColor = TextMain,
                            focusedLabelColor = Amber, unfocusedLabelColor = TextMuted))
                    if (mode == "set") {
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = lockPin2,
                            onValueChange = { lockPin2 = it.filter { c -> c.isDigit() }
                                .take(PIN_LENGTH) },
                            label = { Text("PIN again") }, singleLine = true,
                            visualTransformation =
                                androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Amber,
                                unfocusedBorderColor = Color.White.copy(alpha = 0.15f),
                                focusedTextColor = TextMain, unfocusedTextColor = TextMain,
                                focusedLabelColor = Amber, unfocusedLabelColor = TextMuted))
                    }
                    lockError?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, color = Amber, fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                    when {
                        mode == "set" && !isFourDigitPin(lockPin) ->
                            lockError = "PIN must be exactly 4 digits."
                        mode == "set" && lockPin != lockPin2 ->
                            lockError = "PINs don't match — try again."
                        mode == "set" -> {
                            Settings.setAppLockPin(lockPin); lockDialog = null
                        }
                        Settings.checkAppLockPin(lockPin) -> {
                            Settings.clearAppLock(); lockDialog = null
                        }
                        else -> lockError = "Wrong PIN."
                    }
                }) { Text(if (mode == "set") "Set PIN" else "Turn off", color = Amber) }
            },
            dismissButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { lockDialog = null }) {
                    Text("Cancel", color = TextMuted)
                }
            }
        )
    }
}

/**
 * Backup — its OWN full page (not buried in Profile). The QR code
 * is generated and visible immediately on open; file export/import
 * sits below it. Nothing is uploaded.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var qrPages by remember { mutableStateOf<List<String>>(emptyList()) }
    var qrIndex by remember { mutableIntStateOf(0) }
    var qrCollected by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingQrJson by remember { mutableStateOf<String?>(null) }

    // Deep-link QR scan lands here. Importing overwrites
    // settings/profiles, so a scanned code never imports
    // silently — the user confirms on this screen first.
    LaunchedEffect(IncomingBackup.seq) {
        val page = IncomingBackup.page ?: return@LaunchedEffect
        val all = (qrCollected + page).distinct()
        val json = BackupQr.assemble(all)
        if (json != null) {
            pendingQrJson = json; qrCollected = emptyList()
            message = "Backup QR ready — tap Import below to " +
                "replace this phone's settings and profiles."
        } else {
            qrCollected = all
            val info = BackupQr.pageInfo(all)
            message = if (info != null)
                "QR page ${info.first} of ${info.second} saved — scan the remaining page(s)."
            else "That QR code is not a SeB backup."
        }
        IncomingBackup.page = null
    }
    // QR visible right away — no extra tap, no hunting in Profile.
    LaunchedEffect(Unit) {
        qrPages = kotlinx.coroutines.withContext(
            kotlinx.coroutines.Dispatchers.IO) {
            runCatching { BackupQr.pages(Store.exportJson(ctx)) }
                .getOrDefault(emptyList()) }
        qrIndex = 0
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            message = kotlinx.coroutines.withContext(
                kotlinx.coroutines.Dispatchers.IO) {
                try {
                    val out = ctx.contentResolver.openOutputStream(uri)
                        ?: return@withContext "Export failed"
                    out.use { it.write(Store.exportJson(ctx).toByteArray()) }
                    "Backup saved. Move it to your other phone and import it there."
                } catch (e: Exception) { "Export failed" }
            }
        }
    }
    val exportEncLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) scope.launch {
            message = kotlinx.coroutines.withContext(
                kotlinx.coroutines.Dispatchers.IO) {
                try {
                    val enc = Store.exportEncrypted(ctx)
                        ?: return@withContext "Encrypted export failed on this phone."
                    val out = ctx.contentResolver.openOutputStream(uri)
                        ?: return@withContext "Export failed"
                    out.use { it.write(enc.toByteArray()) }
                    "Encrypted backup saved. Only this phone can import it."
                } catch (e: Exception) { "Export failed" }
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val ok = kotlinx.coroutines.withContext(
                kotlinx.coroutines.Dispatchers.IO) {
                val text = try {
                    ctx.contentResolver.openInputStream(uri)?.use { input ->
                        SafePaths.readCapped(input, 5_000_000)
                            ?.toString(Charsets.UTF_8)
                    }
                } catch (e: Exception) { null }
                text != null && Store.importJson(ctx, text)
            }
            message = if (ok) "Backup imported."
                else "Import failed — not a SeB Player backup, or an encrypted backup from another phone."
        }
    }
    val qrImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            val result = kotlinx.coroutines.withContext(
                kotlinx.coroutines.Dispatchers.IO) {
                val found = uris.take(24).mapNotNull { uri ->
                    runCatching {
                        ctx.contentResolver.openInputStream(uri)?.use {
                            SafePaths.readCapped(it, 12_000_000)
                                ?.let { b -> BackupQr.decodeImage(b) } }
                    }.getOrNull()
                }
                val all = (qrCollected + found).distinct()
                val json = BackupQr.assemble(all)
                Triple(all, json, json != null && Store.importJson(ctx, json))
            }
            qrCollected = result.first
            if (result.third) {
                message = "Backup imported from QR ✓"
                qrCollected = emptyList()
            } else {
                val info = BackupQr.pageInfo(result.first)
                message = if (info != null)
                    "QR page ${info.first} of ${info.second} saved — import the remaining page(s)."
                else "No SeB QR code found in that image."
            }
        }
    }

    Column(Modifier.fillMaxSize().sebSpecBackground()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SebScreenHeader(title = "Backup", onBack = onBack,
            subtitle = "Profile, settings, favorites, lists and " +
                "history — by QR code or by file. Nothing is uploaded.")

        // QR transfer — visible immediately.
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(androidx.compose.ui.graphics.Brush.linearGradient(
                listOf(Amber.copy(alpha = 0.16f), Card, Card)))
            .border(1.dp, GoldBorder, RoundedCornerShape(24.dp))
            .padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text("QR transfer", color = TextMain, fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold)
            Text("Screenshot this code, then on the other phone " +
                "open Backup and tap Import QR.",
                color = TextMuted, fontSize = 12.sp, lineHeight = 17.sp)
            Spacer(Modifier.height(12.dp))
            if (qrPages.isEmpty()) {
                SebLoading(size = 28.dp)
                Spacer(Modifier.height(8.dp))
                Text("Preparing your QR code…", color = TextMuted, fontSize = 13.sp)
            } else {
                // Direct swap: third-slide AnimatedContent
                // ghosted two QR codes through each other
                // (unscannable mid-transition, split image).
                // No enter animation on the code itself: any
                // cross-fade shows two QRs at once and a scanner
                // reads neither (the "QRان" screenshot). A QR
                // appears whole or not at all.
                androidx.compose.runtime.key(qrIndex) {
                    val page = qrIndex
                    val bmp = remember(qrPages, page) {
                        runCatching { BackupQr.bitmap(qrPages[page]) }.getOrNull() }
                    Box(Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.White)
                        .border(1.dp, GoldBorder, RoundedCornerShape(20.dp))
                        .padding(10.dp)
                        // Swipe is the primary pager: drag the code
                        // left for the next page, right for the one
                        // before. The dots and chevrons stay as the
                        // accessible fallback.
                        .pointerInput(qrPages.size) {
                            if (qrPages.size < 2) return@pointerInput
                            var dx = 0f
                            detectDragGestures(
                                onDragStart = { dx = 0f },
                                onDrag = { change, drag ->
                                    change.consume(); dx += drag.x },
                                onDragEnd = {
                                    val slop = 56.dp.toPx()
                                    if (dx <= -slop) qrIndex =
                                        (qrIndex + 1)
                                            .coerceAtMost(qrPages.lastIndex)
                                    else if (dx >= slop) qrIndex =
                                        (qrIndex - 1).coerceAtLeast(0)
                                })
                        }) {
                        if (bmp != null) Image(bmp.asImageBitmap(),
                            "Backup QR code page ${page + 1}",
                            Modifier.size(264.dp).clip(RoundedCornerShape(12.dp)))
                    }
                }
                if (qrPages.size > 1) {
                    Spacer(Modifier.height(10.dp))
                    // One row: chevron, page dots, chevron. The two
                    // full-width Previous/Next buttons were clutter
                    // over a gesture that should be natural, and
                    // they pushed the code itself up the card.
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement =
                            Arrangement.spacedBy(6.dp)) {
                        IconButton(
                            onClick = { qrIndex = (qrIndex - 1)
                                .coerceAtLeast(0) },
                            enabled = qrIndex > 0,
                            modifier = Modifier.size(48.dp)) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack,
                                "Previous code",
                                tint = if (qrIndex > 0) Amber
                                    else TextMuted.copy(alpha = 0.35f))
                        }
                        qrPages.indices.forEach { i ->
                            val w by animateDpAsState(
                                if (i == qrIndex) 18.dp else 7.dp,
                                tween(Motion.screenMs), label = "qrDot")
                            Box(Modifier.width(w).height(7.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (i == qrIndex) Amber
                                    else TextMuted.copy(alpha = 0.35f))
                                .clickable { qrIndex = i })
                        }
                        IconButton(
                            onClick = { qrIndex = (qrIndex + 1)
                                .coerceAtMost(qrPages.lastIndex) },
                            enabled = qrIndex < qrPages.lastIndex,
                            modifier = Modifier.size(48.dp)) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowForward,
                                "Next code",
                                tint = if (qrIndex < qrPages.lastIndex)
                                    Amber else TextMuted.copy(alpha = 0.35f))
                        }
                    }
                    Text("Page ${qrIndex + 1} of ${qrPages.size}" +
                        " — or swipe the code",
                        color = TextMuted,
                        fontSize = rememberSebSizes().caption)
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = {
                    scope.launch {
                        runCatching {
                            val bmp = withContext(kotlinx.coroutines.Dispatchers.IO) {
                                BackupQr.bitmap(qrPages[qrIndex]) }
                            val f = java.io.File(ctx.cacheDir,
                                "updates/seb-backup-qr-${qrIndex + 1}.png")
                            f.parentFile?.mkdirs()
                            withContext(kotlinx.coroutines.Dispatchers.IO) {
                                f.outputStream().use { out ->
                                    bmp.compress(android.graphics.Bitmap
                                        .CompressFormat.PNG, 100, out) } }
                            val uri = androidx.core.content.FileProvider
                                .getUriForFile(ctx,
                                    ctx.packageName + ".files", f)
                            val send = android.content.Intent(
                                android.content.Intent.ACTION_SEND).apply {
                                type = "image/png"
                                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                                addFlags(android.content.Intent
                                    .FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            ctx.startActivity(android.content.Intent
                                .createChooser(send, "Share backup QR"))
                        }
                    }
                }, modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Outlined.Share, null, tint = Amber,
                        modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Share QR image", color = Amber, maxLines = 1,
                        softWrap = false) }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    scope.launch {
                        qrPages = kotlinx.coroutines.withContext(
                            kotlinx.coroutines.Dispatchers.IO) {
                            BackupQr.pages(Store.exportJson(ctx)) }
                        qrIndex = 0
                    }
                }, modifier = Modifier.heightIn(min = 48.dp).weight(1f), shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Amber, contentColor = Color.Black)) {
                    Text("Refresh QR", fontWeight = FontWeight.SemiBold,
                        maxLines = 1, softWrap = false) }
                OutlinedButton(
                    onClick = { qrImportLauncher.launch(arrayOf("image/jpeg","image/png","image/webp","image/*")) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)) {
                    Text("Import QR", color = Amber, maxLines = 1, softWrap = false) }
            }
        }

        // File card — equal-width buttons, labels never wrap.
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(Card).border(1.dp, GoldBorder, RoundedCornerShape(20.dp))
            .padding(16.dp)) {
            Text("Backup file", color = TextMain, fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold)
            Text("Plain works on another phone — keep it private. " +
                "Encrypted opens only on this phone.",
                color = TextMuted, fontSize = 12.sp, lineHeight = 17.sp)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { exportLauncher.launch("seb-player-backup.json") },
                    modifier = Modifier.heightIn(min = 48.dp).weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Amber, contentColor = Color.Black)) {
                    Text("Export", fontWeight = FontWeight.SemiBold,
                        maxLines = 1, softWrap = false, fontSize = 13.sp) }
                OutlinedButton(onClick = { importLauncher.launch(arrayOf("*/*")) },
                    modifier = Modifier.heightIn(min = 48.dp).weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    shape = RoundedCornerShape(12.dp)) {
                    Text("Import", color = Amber,
                        maxLines = 1, softWrap = false, fontSize = 13.sp) }
                OutlinedButton(onClick = { exportEncLauncher.launch("seb-player-backup.enc") },
                    modifier = Modifier.heightIn(min = 48.dp).weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    shape = RoundedCornerShape(12.dp)) {
                    Text("Encrypted", color = Amber,
                        maxLines = 1, softWrap = false, fontSize = 13.sp) }
            }
        }
        message?.let { Text(it, color = Amber, fontSize = 13.sp) }
        pendingQrJson?.let { json ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    scope.launch {
                        val ok = kotlinx.coroutines.withContext(
                            kotlinx.coroutines.Dispatchers.IO) {
                            Store.importJson(ctx, json) }
                        pendingQrJson = null
                        message = if (ok) "Backup imported from QR ✓"
                            else "Import failed — not a SeB backup."
                    }
                }, modifier = Modifier.heightIn(min = 48.dp).weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Amber,
                        contentColor = Color.Black)) {
                    Text("Import this backup",
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                        softWrap = false) }
                OutlinedButton(onClick = {
                    pendingQrJson = null; message = null
                }, modifier = Modifier.heightIn(min = 48.dp).weight(1f),
                    shape = RoundedCornerShape(12.dp)) {
                    Text("Cancel", color = Amber, maxLines = 1,
                        softWrap = false) }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/**
 * Full profile management (Netflix-style): switch / add / guest,
 * per-profile PIN, access permissions, Who's watching + auto-lock.
 * Shared by the dedicated Profiles & users page, Settings →
 * Profiles & users so every path opens the
 * exact same controls. [onProfileChanged] lets a host screen
 * refresh profile-scoped data after a switch/edit.
 * v2.6.8: every profile is its own obvious card — avatar, name,
 * Admin/Guest badge, PIN status and plainly-labelled
 * Set/Change/Remove PIN buttons are visible without hunting
 * behind a "Manage" toggle (Shehab couldn't find the password).
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ProfilesManagementSection(onProfileChanged: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    remember(tick) { } // read tick: PIN/permission edits bump it to recompose
    var pinFor by remember { mutableStateOf<LocalProfile?>(null) }
    var permsFor by remember { mutableStateOf<LocalProfile?>(null) }
    var pinEditFor by remember { mutableStateOf<LocalProfile?>(null) }
    var pinText by remember { mutableStateOf("") }
    var pinText2 by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }
    var nameEditFor by remember { mutableStateOf<LocalProfile?>(null) }
    var nameText by remember { mutableStateOf("") }
    var deleteFor by remember { mutableStateOf<LocalProfile?>(null) }
    var photoFor by remember { mutableStateOf<LocalProfile?>(null) }
    val photoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()) { uri ->
        val target = photoFor
        if (uri != null && target != null) scope.launch {
            val why = withContext(kotlinx.coroutines.Dispatchers.IO) {
                Avatar.saveFromUriReason(ctx, uri,
                    Profile.avatarFileFor(target.id)) }
            if (why == null) { tick++; onProfileChanged() }
            else android.widget.Toast.makeText(ctx, why,
                android.widget.Toast.LENGTH_LONG).show()
        }
    }
    fun switchTo(pr: LocalProfile) {
        if (pr.hasPin && pr.id != Profile.activeId) pinFor = pr
        else { Profile.switchTo(pr.id); tick++; onProfileChanged() }
    }
    // code153: decluttered profiles — smaller buttons/text
    Text("Up to 3 profiles, each with its own favorites, " +
        "history and scores. A PIN is asked on switch/launch.",
        color = TextMuted, fontSize = 12.sp, lineHeight = 16.sp)
    Spacer(Modifier.height(10.dp))
    Text("${Profile.profiles.size} of ${Profile.MAX_PROFILES} profiles",
        color = Amber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(8.dp))
    Profile.profiles.forEach { pr ->
        val isActive = Profile.activeId == pr.id
        val avatar by produceState<android.graphics.Bitmap?>(
                null, tick, pr.id) {
            value = withContext(kotlinx.coroutines.Dispatchers.IO) {
                Avatar.load(Profile.avatarFileFor(pr.id)) }
        }
        Column(Modifier.fillMaxWidth()
            .animateContentSize(tween(Motion.ms(260)))
            .clip(RoundedCornerShape(18.dp))
            .background(if (isActive) Amber.copy(alpha = 0.10f) else Bg)
            .border(1.dp, if (isActive) Amber else GoldBorder,
                RoundedCornerShape(18.dp))
            .padding(11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(CircleShape)
                    .border(2.dp, if (isActive) Amber else GoldBorder,
                        CircleShape)
                    .background(Color(pr.coverArgb).copy(alpha = 0.4f)),
                    contentAlignment = Alignment.Center) {
                    val av = avatar
                    if (av != null) Image(av.asImageBitmap(),
                        null, Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop)
                    else Text(pr.name.take(1).uppercase(), color = Amber,
                        fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    if (pr.hasPin) Box(Modifier.align(Alignment.BottomEnd)
                        .size(20.dp).clip(CircleShape).background(Amber),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Lock, "PIN locked",
                            tint = Color.Black,
                            modifier = Modifier.size(12.dp)) }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(pr.name, color = TextMain, fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false))
                        val badge = when {
                            Profile.isAdmin(pr) -> "ADMIN"
                            pr.guest -> "GUEST"
                            else -> null }
                        if (badge != null) {
                            Spacer(Modifier.width(8.dp))
                            Text(badge, color = Color.Black, fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 1,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(Amber)
                                    .padding(horizontal = 6.dp,
                                        vertical = 2.dp))
                        }
                    }
                    Text(when {
                        isActive && pr.hasPin ->
                            "Active now · PIN locked 🔒"
                        isActive -> "Active now · no PIN"
                        pr.hasPin -> "PIN locked 🔒 — PIN needed to use"
                        pr.denied.isNotEmpty() ->
                            "No PIN · limited access " +
                                "(${pr.denied.size} areas hidden)"
                        else -> "No PIN · full access" },
                        color = TextMuted, fontSize = 11.5.sp)
                }
                if (isActive) Icon(Icons.Outlined.CheckCircle,
                    "Active", tint = Amber,
                    modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.height(8.dp))
            // Plainly-labelled actions, always visible. PIN /
            // permissions / delete are admin-only; name & photo
            // also for your own active profile.
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!isActive) Button(modifier = Modifier.heightIn(min = 40.dp), onClick = { switchTo(pr) },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Amber,
                        contentColor = Color.Black)) {
                    Text("Use this profile",
                        fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, maxLines = 1) }
                if (Profile.isAdmin) Button(modifier = Modifier.heightIn(min = 40.dp), onClick = {
                        pinEditFor = pr; pinText = ""; pinText2 = ""
                        pinError = null },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (pr.hasPin) Card else Amber,
                        contentColor = if (pr.hasPin) Amber
                            else Color.Black)) {
                    Icon(Icons.Outlined.Lock, null,
                        modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (pr.hasPin) "Change PIN" else "Set PIN",
                        fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, maxLines = 1) }
                if (Profile.isAdmin && pr.hasPin)
                    OutlinedButton(modifier = Modifier.heightIn(min = 40.dp), onClick = {
                        Profile.setPin(pr, null); tick++
                        onProfileChanged() },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                        Text("Remove PIN", color = TextMuted, fontSize = 12.5.sp,
                            maxLines = 1) }
                if (Profile.isAdmin || isActive) {
                    OutlinedButton(modifier = Modifier.heightIn(min = 40.dp), onClick = {
                        nameEditFor = pr; nameText = pr.name },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                        Text("Edit name", color = Amber, fontSize = 12.5.sp, maxLines = 1) }
                    OutlinedButton(modifier = Modifier.heightIn(min = 40.dp), onClick = {
                        photoFor = pr
                        photoLauncher.launch(arrayOf("image/jpeg","image/png","image/webp","image/*")) },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                        Text("Photo", color = Amber, fontSize = 12.5.sp, maxLines = 1) }
                }
                if (Profile.isAdmin && !Profile.isAdmin(pr))
                    OutlinedButton(modifier = Modifier.heightIn(min = 40.dp), onClick = {
                        permsFor =
                            if (permsFor?.id == pr.id) null else pr },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                        Text("Permissions", color = Amber, fontSize = 12.5.sp,
                            maxLines = 1) }
                if (Profile.isAdmin && !Profile.isAdmin(pr) &&
                    Profile.profiles.size > 1)
                    OutlinedButton(modifier = Modifier.heightIn(min = 40.dp), onClick = { deleteFor = pr },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                        Text("Delete profile",
                            color = Color(0xFFE08A7A), fontSize = 12.5.sp, maxLines = 1) }
            }
            if (Profile.isAdmin(pr)) {
                Spacer(Modifier.height(6.dp))
                Text("Main profile — full access, can't be deleted.",
                    color = TextMuted, fontSize = 11.5.sp)
            }
            // Permissions: turn off to hide an area from this profile.
            androidx.compose.animation.AnimatedVisibility(
                visible = permsFor?.id == pr.id && Profile.isAdmin &&
                    !Profile.isAdmin(pr),
                enter = androidx.compose.animation.expandVertically(
                    tween(Motion.ms(260))) +
                    fadeIn(tween(Motion.ms(260))),
                exit = androidx.compose.animation.shrinkVertically(
                    tween(Motion.ms(200))) +
                    fadeOut(tween(Motion.ms(160)))) {
                Column {
                    Spacer(Modifier.height(10.dp))
                    Text("Access for ${pr.name} — turn off to hide " +
                        "an area from this profile:",
                        color = TextMuted, fontSize = 13.sp)
                    ProfileAreas.ALL.forEach { area ->
                        Row(Modifier.fillMaxWidth()
                            .heightIn(min = 48.dp),
                            verticalAlignment =
                                Alignment.CenterVertically) {
                            Text(ProfileAreas.label(area),
                                color = TextMain, fontSize = 14.sp,
                                modifier = Modifier.weight(1f))
                            Switch(
                                checked = area !in pr.denied,
                                onCheckedChange = { on ->
                                    pr.denied = if (on)
                                        pr.denied - area
                                    else pr.denied + area
                                    Profile.save(); tick++
                                    onProfileChanged() },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.Black,
                                    checkedTrackColor = Amber))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
    }
    if (!Profile.isAdmin) {
        Text("You're using a non-admin profile. Switch to the " +
            "Admin profile to set PINs, permissions, add/delete " +
            "profiles or change Who's watching.",
            color = Amber, fontSize = 13.sp)
        Spacer(Modifier.height(10.dp))
    }
    // Max 3 profiles total (guest counts too) — Profile.add is
    // the enforcement point; buttons disable + note at the cap.
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = {
            val id = "p${System.currentTimeMillis()}"
            if (Profile.add(LocalProfile(id,
                    Profile.nextProfileName(),
                    0xFF2A2118.toInt()))) {
                Profile.switchTo(id); tick++; onProfileChanged()
            }
        }, enabled = Profile.canAddProfile && Profile.isAdmin,
            modifier = Modifier.heightIn(min = 40.dp).weight(1f),
            shape = RoundedCornerShape(11.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Amber, contentColor = Color.Black,
                disabledContainerColor =
                    Color.White.copy(alpha = 0.10f),
                disabledContentColor = TextMuted)) {
            Icon(Icons.Outlined.PersonAdd, null,
                modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Add profile", fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp,
                maxLines = 1) }
        if (Profile.profiles.none { it.guest })
            OutlinedButton(onClick = {
                if (Profile.addGuest() != null) {
                    tick++; onProfileChanged() }
            }, enabled = Profile.canAddProfile && Profile.isAdmin,
                modifier = Modifier.heightIn(min = 40.dp).weight(1f),
                shape = RoundedCornerShape(11.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Text("Add guest", fontSize = 12.5.sp, color = if (Profile.canAddProfile)
                    Amber else TextMuted, maxLines = 1) }
    }
    if (!Profile.canAddProfile) {
        Spacer(Modifier.height(6.dp))
        Text(Profile.limitMessage(), color = TextMuted,
            fontSize = 13.sp)
    }
    Spacer(Modifier.height(14.dp))
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Who's watching at launch",
                color = TextMain, fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold)
            Text("On by default: every time SeB opens, pick who " +
                "is watching first. Locked profiles ask for " +
                "their PIN. Turn off to go straight to Home.",
                color = TextMuted, fontSize = 12.sp,
                lineHeight = 16.sp)
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked = Profile.whoWatching,
            enabled = Profile.isAdmin,
            onCheckedChange = {
                Profile.chooseWhoWatching(it); tick++
                onProfileChanged() },
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.Black,
                checkedTrackColor = Amber))
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Auto-lock profiles",
                color = TextMain, fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold)
            Text("Ask who's watching again after time away " +
                "(locked profiles need their PIN).",
                color = TextMuted, fontSize = 12.sp)
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked = Profile.autoLock,
            enabled = Profile.isAdmin,
            onCheckedChange = {
                Profile.autoLock = it; Profile.save(); tick++
                onProfileChanged() },
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.Black,
                checkedTrackColor = Amber))
    }
    if (Profile.autoLock) {
        Spacer(Modifier.height(8.dp))
        Text("Lock after", color = TextMuted, fontSize = 13.sp)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "On leave", 1 to "1 min", 5 to "5 min",
                15 to "15 min", 30 to "30 min").forEach { (mins, label) ->
                FilterChip(
                    selected = Profile.autoLockMinutes == mins,
                    enabled = Profile.isAdmin,
                    onClick = {
                        Profile.autoLockMinutes = mins
                        Profile.save(); tick++ },
                    label = { Text(label, maxLines = 1, fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Amber,
                        selectedLabelColor = Color.Black,
                        labelColor = TextMuted, containerColor = Bg),
                    modifier = Modifier.weight(1f))
            }
        }
    }
    pinFor?.let { prof ->
        ProfilePinDialog(prof,
            onDismiss = { pinFor = null }) {
            Profile.switchTo(prof.id)
            pinFor = null; tick++; onProfileChanged()
        }
    }
    pinEditFor?.let { prof ->
        AlertDialog(onDismissRequest = { pinEditFor = null },
            containerColor = Card,
            title = { Text(
                if (prof.hasPin) "Change PIN for ${prof.name}"
                else "Set PIN for ${prof.name}",
                color = TextMain) },
            text = {
                Column {
                    Text("Choose a 4-digit PIN. ${prof.name} will " +
                        "need it to open this profile. Write it " +
                        "twice so a typo can't lock you out.",
                        color = TextMuted, fontSize = 13.sp,
                        lineHeight = 18.sp)
                    Spacer(Modifier.height(12.dp))
                    val fieldColors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Amber,
                        unfocusedBorderColor = GoldBorder,
                        focusedTextColor = TextMain,
                        unfocusedTextColor = TextMain,
                        focusedLabelColor = Amber,
                        unfocusedLabelColor = TextMuted)
                    OutlinedTextField(value = pinText,
                        onValueChange = {
                            pinText = it.filter { c -> c.isDigit() }
                                .take(PIN_LENGTH); pinError = null },
                        label = { Text("New PIN (4 digits)") },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui
                            .text.input.PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType =
                            androidx.compose.ui.text.input
                                .KeyboardType.NumberPassword),
                        colors = fieldColors)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(value = pinText2,
                        onValueChange = {
                            pinText2 = it.filter { c -> c.isDigit() }
                                .take(PIN_LENGTH); pinError = null },
                        label = { Text("PIN again") },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui
                            .text.input.PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType =
                            androidx.compose.ui.text.input
                                .KeyboardType.NumberPassword),
                        colors = fieldColors)
                    pinError?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, color = Color(0xFFE08A7A),
                            fontSize = 13.sp) }
                }
            },
            confirmButton = {
                TextButton(enabled = pinText.length == PIN_LENGTH &&
                        pinText2.length == PIN_LENGTH,
                    onClick = {
                        if (pinText != pinText2)
                            pinError =
                                "PINs don't match — try again."
                        else {
                            Profile.setPin(prof, pinText)
                            pinEditFor = null; tick++
                            onProfileChanged()
                        }
                    }) { Text("Save PIN", color = Amber) }
            },
            dismissButton = {
                TextButton(modifier = Modifier.heightIn(min = 40.dp), onClick = { pinEditFor = null }) {
                    Text("Cancel", color = TextMuted) }
            })
    }
    nameEditFor?.let { prof ->
        AlertDialog(onDismissRequest = { nameEditFor = null },
            containerColor = Card,
            title = { Text("Edit name", color = TextMain) },
            text = {
                OutlinedTextField(value = nameText,
                    onValueChange = { nameText = it.take(30) },
                    label = { Text("Profile name") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Amber,
                        unfocusedBorderColor = GoldBorder,
                        focusedTextColor = TextMain,
                        unfocusedTextColor = TextMain,
                        focusedLabelColor = Amber,
                        unfocusedLabelColor = TextMuted))
            },
            confirmButton = {
                TextButton(enabled = nameText.isNotBlank(),
                    onClick = {
                        prof.name = nameText.trim()
                        Profile.save(); nameEditFor = null; tick++
                        onProfileChanged()
                    }) { Text("Save", color = Amber) }
            },
            dismissButton = {
                TextButton(modifier = Modifier.heightIn(min = 40.dp), onClick = { nameEditFor = null }) {
                    Text("Cancel", color = TextMuted) }
            })
    }
    deleteFor?.let { prof ->
        AlertDialog(onDismissRequest = { deleteFor = null },
            containerColor = Card,
            title = { Text("Delete ${prof.name}?",
                color = TextMain) },
            text = {
                Text("This profile and its photo will be removed " +
                    "from this phone. Your movies and the other " +
                    "profiles stay. The Admin profile can never " +
                    "be deleted.",
                    color = TextMuted, fontSize = 14.sp,
                    lineHeight = 20.sp)
            },
            confirmButton = {
                TextButton(modifier = Modifier.heightIn(min = 40.dp), onClick = {
                    // Profile.delete enforces admin/last-profile
                    // safeguards and falls back to Admin if the
                    // deleted profile was active.
                    Profile.delete(prof)
                    deleteFor = null; tick++; onProfileChanged()
                }) { Text("Delete", color = Color(0xFFE08A7A)) }
            },
            dismissButton = {
                TextButton(modifier = Modifier.heightIn(min = 40.dp), onClick = { deleteFor = null }) {
                    Text("Cancel", color = TextMuted) }
            })
    }
}

/**
 * Dedicated Profiles & users page (drawer entry + Edit profile
 * button). Same controls as Settings → Profiles & users, with
 * plain how-to steps on top so the PIN is impossible to miss.
 */
@Composable
fun ProfilesScreen(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().sebSpecBackground()) {
        SebScreenHeader(title = "Profiles & users",
            subtitle = "PIN · permissions · Who's watching",
            onBack = onBack)
        LazyColumn(Modifier.fillMaxSize()
            .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                SectionCard("How it works") {
                    Text("1. Tap Set PIN on a profile and choose " +
                        "a 4-digit PIN (twice).\n" +
                        "2. Every time SeB opens, Who's watching " +
                        "asks who you are — locked profiles need " +
                        "their PIN.\n" +
                        "3. Maximum 3 profiles. Guest is limited " +
                        "(no Vault, Settings, Backup or Storage).\n" +
                        "4. Permissions hide areas from a profile; " +
                        "only Admin can change PINs and permissions.",
                        color = TextMuted, fontSize = 13.sp,
                        lineHeight = 19.sp)
                }
            }
            item {
                SectionCard("Profiles & users") {
                    ProfilesManagementSection()
                }
            }
        }
    }
}

@Composable
fun Onboarding(onDone: () -> Unit, onRequestPermission: () -> Unit,
               permissionGranted: Boolean = false) {
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    // The name field is the only text input in onboarding: once the
    // user leaves that page (Next, Skip, swipe or IME Done) the
    // keyboard must close and never follow them through the tour.
    fun dismissKeyboard() { keyboard?.hide(); focusManager.clearFocus() }
    var nameFieldBounds by remember { mutableStateOf<Rect?>(null) }
    val pageCount = 11
    val pager = rememberPagerState(pageCount = { pageCount })
    var name by remember { mutableStateOf(Profile.active.name) }
    var permissionRequested by remember { mutableStateOf(false) }
    var avatarTick by remember { mutableIntStateOf(0) }
    var avatarMessage by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    val avatarLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            avatarMessage = "Adding photo…"
            scope.launch {
                val ok = withContext(kotlinx.coroutines.Dispatchers.IO) {
                    Avatar.saveFromUri(ctx, uri, Profile.avatarFile())
                }
                if (ok) {
                    avatarTick++; avatarMessage = "Photo added."
                } else avatarMessage =
                    "Could not use that photo. Try a JPG or PNG photo."
            }
        }
    }
    // Toggle-gated pulse/drift; weak tier slower + shallower.
    // Animations off creates NO infinite transition (it used
    // to loop forever behind the static values below).
    val alphaState = if (Settings.animationsOn)
        rememberInfiniteTransition(label = "pulse")
            .animateFloat(0.55f, 1f,
                infiniteRepeatable(tween(
                    if (Perf.tier <= 0) 2000 else 1200),
                    RepeatMode.Reverse), label = "alpha")
    else remember { mutableFloatStateOf(1f) }
    val alphaAnim by alphaState
    val driftState = if (Settings.animationsOn)
        rememberInfiniteTransition(label = "pulseDrift")
            .animateFloat(-6f, 6f,
                infiniteRepeatable(tween(
                    if (Perf.tier <= 0) 2400 else 1500),
                    RepeatMode.Reverse), label = "drift")
    else remember { mutableFloatStateOf(0f) }
    val driftAnim by driftState
    val alpha = if (Settings.animations) alphaAnim else 1f
    val drift = if (Settings.animations) driftAnim else 0f

    @Composable
    fun Hero(icon: androidx.compose.ui.graphics.vector.ImageVector) {
        Box(Modifier.size(132.dp).clip(CircleShape)
            .background(Amber.copy(alpha = 0.10f)),
            contentAlignment = Alignment.Center) {
            Box(Modifier.size(104.dp).clip(CircleShape)
                .background(Card), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = Amber,
                    modifier = Modifier.size(54.dp).alpha(alpha))
            }
        }
    }
    @Composable
    fun Title(t: String, body: String) {
        Spacer(Modifier.height(26.dp))
        Text(t, color = TextMain, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        Text(body, color = TextMuted, fontSize = 15.sp, lineHeight = 22.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }

    LaunchedEffect(pager.currentPage) {
        if (pager.currentPage != 1) dismissKeyboard()
        // Swiping past the name page saves it too (not only Next).
        if (pager.currentPage > 1 &&
            name.isNotBlank() && name != Profile.active.name) {
            Profile.active.name = name; Profile.save()
        }
    }
    // Permission granted from the tour page: advance on its own,
    // no extra Next tap (Shehab trial 2026-12-15).
    LaunchedEffect(permissionGranted, permissionRequested) {
        if (permissionGranted && permissionRequested &&
            pager.currentPage == 2) {
            permissionRequested = false
            pager.animateScrollToPage(3)
        }
    }
    Column(Modifier.fillMaxSize().sebSpecBackground()
        .pointerInput(nameFieldBounds) {
            // Observe taps without consuming them: a tap anywhere
            // outside the name field closes the keyboard, while
            // buttons/avatar/pager still receive their taps.
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull()
                    if (change != null && change.pressed && !change.previousPressed) {
                        val b = nameFieldBounds
                        if (b == null || !b.contains(change.position)) dismissKeyboard()
                    }
                }
            }
        }
        .padding(24.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("SeB Player", color = TextMuted, fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            if (pager.currentPage < pageCount - 1) {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { dismissKeyboard(); onDone() }) {
                    Text("Skip", color = TextMuted) }
            }
        }
        HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { page ->
            Column(Modifier.fillMaxSize().padding(horizontal = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                when (page) {
                    0 -> {
                        Hero(Icons.Outlined.PlayCircle)
                        Title("Welcome to SeB Player",
                            "Calm, simple, beautiful.\nYour movies on your phone — offline, private, no account, no server.")
                    }
                    1 -> {
                        Text("Your local profile", color = TextMain, fontSize = 24.sp,
                            fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(20.dp))
                        val tutorialAvatar = remember(avatarTick, Profile.activeId) {
                            Avatar.load(Profile.avatarFile())
                        }
                        Box(Modifier.size(96.dp).clip(CircleShape).background(Card)
                            .clickable { avatarLauncher.launch(arrayOf("image/jpeg","image/png","image/webp","image/*")) },
                            contentAlignment = Alignment.Center) {
                            if (tutorialAvatar != null) Image(tutorialAvatar.asImageBitmap(), null,
                                Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            else Icon(Icons.Outlined.Person, null, tint = Amber, modifier = Modifier.size(48.dp))
                        }
                        Text(avatarMessage ?: "Tap to pick a photo", color = TextMuted, fontSize = 13.sp,
                            modifier = Modifier.padding(top = 8.dp))
                        Spacer(Modifier.height(16.dp))
                        OutlinedTextField(value = name, onValueChange = { name = it },
                            label = { Text("Your name") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = {
                                Profile.active.name = name.ifBlank { "Profile" }
                                Profile.save()
                                dismissKeyboard()
                                scope.launch { pager.animateScrollToPage(2) }
                            }),
                            modifier = Modifier.onGloballyPositioned {
                                nameFieldBounds = it.boundsInRoot()
                            },
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Amber, unfocusedBorderColor = Color.White.copy(alpha = 0.2f),
                                focusedTextColor = TextMain, unfocusedTextColor = TextMain,
                                focusedLabelColor = Amber, unfocusedLabelColor = TextMuted))
                        Spacer(Modifier.height(10.dp))
                        Text(Settings.tr(
                            "Saved only on this phone. Up to 3 " +
                                "profiles — add more later from " +
                                "Who's watching. A PIN is optional: " +
                                "skip it now, or set one anytime in " +
                                "Edit profile to lock this profile.",
                            "بيتحفظ على الموبايل ده بس. لحد 3 حسابات — " +
                                "تقدر تزود بعدين من شاشة مين بيتفرج. " +
                                "الرقم السري اختياري: تخطاه دلوقتي، أو " +
                                "حطه أي وقت من تعديل الحساب لقفل الحساب ده."),
                            color = TextMuted, fontSize = 13.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                    2 -> {
                        Hero(Icons.Outlined.VideoLibrary)
                        Title("Find your videos",
                            "Allow video access and SeB Player scans your device for movies and episodes. Nothing leaves your phone.")
                        Spacer(Modifier.height(20.dp))
                        val grantedScale by animateFloatAsState(
                            if (permissionGranted) 1.06f else 1f,
                            tween(320), label = "filesGranted")
                        Button(modifier = Modifier.heightIn(min = 48.dp)
                            .graphicsLayer { scaleX = grantedScale; scaleY = grantedScale },
                            enabled = !permissionGranted,
                            onClick = { permissionRequested = true; onRequestPermission() },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color.Black,
                                disabledContainerColor = Amber.copy(alpha = 0.35f),
                                disabledContentColor = Color.Black)) {
                            if (permissionGranted) Icon(Icons.Outlined.CheckCircle, null, modifier = Modifier.size(20.dp))
                            Text(if (permissionGranted) Settings.tr("Files access allowed ✓","تم السماح بالملفات ✓")
                                else Settings.tr("Allow video access","اسمح بالوصول للفيديو"),
                                fontWeight = FontWeight.SemiBold)
                        }
                        if (permissionRequested && !permissionGranted) {
                            // Denied (or only photos/audio granted):
                            // if the sheet stops appearing, the
                            // settings page is the way back.
                            TextButton(
                                modifier = Modifier.heightIn(min = 48.dp),
                                onClick = { openAppSettings(ctx) }) {
                                Text(Settings.tr("Open app settings",
                                    "افتح إعدادات البرنامج"),
                                    color = Amber)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(Settings.tr(
                            "You can say no and decide later — Music, " +
                                "Books and Downloads still work, and " +
                                "Home will offer this again.",
                            "تقدر ترفض وتقرر بعدين — الموسيقى والكتب " +
                                "والتحميلات هتفضل شغالة، والرئيسية " +
                                "هتعرض عليك الإذن تاني."),
                            color = TextMuted, fontSize = 13.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                    3 -> {
                        Hero(Icons.Outlined.Movie)
                        Title("Media, in three sections",
                            "Movies, Series and Videos each get their own calm section — shown only when you have them. Series live in Folders, gathered by show and season.")
                    }
                    4 -> {
                        Text("Easy gestures", color = TextMain, fontSize = 24.sp,
                            fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(20.dp))
                        GestureHint(Icons.Outlined.LightMode, "Swipe left side", "Brightness", drift)
                        GestureHint(Icons.Outlined.VolumeUp, "Swipe right side", "Volume", -drift)
                        GestureHint(Icons.Outlined.SwapHoriz, "Swipe sideways", "Seek", drift)
                        GestureHint(Icons.Outlined.TouchApp, "Double-tap sides", "Back / forward", 0f)
                        GestureHint(Icons.Outlined.Speed, "Press and hold", "Fast play", 0f)
                    }
                    5 -> {
                        Hero(Icons.Outlined.Lock)
                        Title("Vault, locked with your PIN",
                            "The file itself moves into the Vault and disappears from your gallery — one copy, no duplicate, hidden not encrypted. Your PIN always opens it; fingerprint is an optional shortcut. Restore puts it back in the same place.")
                    }
                    6 -> {
                        Hero(Icons.Outlined.CloudDownload)
                        Title("Downloads, your way",
                            "Magnet, .torrent or a shared link: pick quality (sizes in MB) or photos, and watch progress in Downloads. SeB warns before a torrent your phone may not play.")
                    }
                    7 -> {
                        Hero(Icons.Outlined.MenuBook)
                        Title("Books & documents too",
                            "SeB reads EPUB books and PDF, PPTX and document files — " +
                            "with a study system: pen, highlight, laser, presentation " +
                            "mode, notes and a study summary. Free classics included.")
                    }
                    8 -> {
                        Hero(Icons.Outlined.Shield)
                        Title("Private, between you and SeB",
                            "Everything lives on this phone — no account, no server. " +
                            "Your settings, history and favorites are encrypted at rest. " +
                            "Vault files are hidden, not encrypted, and open with " +
                            "your PIN (or fingerprint if you turn it on); torrent downloads " +
                            "stay private inside the app until you export them.\n\n" +
                            "Honestly: no app can promise perfect security. But SeB " +
                            "keeps your data yours, on your device, and tells you " +
                            "exactly where it is.")
                    }
                    9 -> {
                        Hero(Icons.Outlined.Cast)
                        Title("Network, cast & sync",
                            "Services finds DLNA servers and SMB shares on " +
                            "your Wi-Fi, Smart Collections organize your " +
                            "library, and Offline Pack saves posters, " +
                            "subtitles and lyrics. Cast to a TV from the " +
                            "player. Settings → Privacy has Health Check " +
                            "and a sync file to continue on another phone " +
                            "— no server, you move the file.")
                    }
                    else -> {
                        Hero(Icons.Outlined.Palette)
                        Title("Make it yours",
                            "Pick a calm accent color. Layout, gestures and subtitles can all be customized in Settings.")
                        Spacer(Modifier.height(20.dp))
                        ColorSwatches(Settings.accentArgb) { Settings.accentArgb = it }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically) {
            repeat(pageCount) { i ->
                val selected = pager.currentPage == i
                Box(Modifier.padding(horizontal = 3.dp)
                    .size(width = if (selected) 22.dp else 7.dp, height = 7.dp)
                    .clip(CircleShape)
                    .background(if (selected) Amber else Color.White.copy(alpha = 0.25f)))
            }
        }
        Spacer(Modifier.height(18.dp))
        Button(onClick = {
            dismissKeyboard()
            if (pager.currentPage == 1) {
                Profile.active.name = name.ifBlank { "Profile" }; Profile.save()
            }
            if (pager.currentPage >= pageCount - 1) onDone()
            else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
        }, modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Color.Black)) {
            Text(if (pager.currentPage >= pageCount - 1) "Start watching" else "Next",
                fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun GestureHint(icon: androidx.compose.ui.graphics.vector.ImageVector,
                title: String, sub: String, drift: Float) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)
        .clip(RoundedCornerShape(16.dp)).background(Card).border(1.dp, GoldBorder, RoundedCornerShape(16.dp)).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Amber,
            modifier = Modifier.size(30.dp).offset(y = drift.dp))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, color = TextMain, fontWeight = FontWeight.SemiBold)
            Text(sub, color = TextMuted, fontSize = 13.sp)
        }
    }
}

/**
 * Cold-start app-lock gate (only when the user enabled it in
 * Settings). Premium pad matching the profile PIN (v2.7.1):
 * exactly 4 digits, animated gold dots, auto-unlock on the
 * 4th digit, haptics, shake on wrong, success morph. No
 * "longer PIN" mode — app-lock PINs are 4 digits. Wrong
 * tries pause after 3 failures. No other recovery path
 * in-app — see Settings warning.
 */
@Composable
fun AppLockScreen(onUnlock: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var failures by remember { mutableIntStateOf(0) }
    var waitSec by remember { mutableIntStateOf(0) }
    var shakeKey by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var success by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val haptics = androidx.compose.ui.platform
        .LocalHapticFeedback.current
    LaunchedEffect(waitSec) {
        if (waitSec > 0) {
            kotlinx.coroutines.delay(1000)
            waitSec--
        }
    }
    val shakeX = remember { Animatable(0f) }
    LaunchedEffect(shakeKey) {
        if (shakeKey > 0 && Settings.animations) {
            for (target in listOf(-14f, 14f, -9f, 9f, -4f, 0f))
                shakeX.animateTo(target, tween(42))
        }
    }
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (Settings.animations) enter.animateTo(1f,
            tween(420, easing = FastOutSlowInEasing))
        else enter.snapTo(1f)
    }
    val successT by animateFloatAsState(
        targetValue = if (success) 1f else 0f,
        animationSpec = tween(
            Motion.ms(260)),
        label = "appLockSuccess")
    fun submit(attempt: String) {
        if (waitSec > 0 || attempt.length != PIN_LENGTH) return
        if (Settings.checkAppLockPin(attempt)) {
            failures = 0; error = null; success = true
            haptics.performHapticFeedback(
                androidx.compose.ui.hapticfeedback
                    .HapticFeedbackType.LongPress)
            scope.launch {
                kotlinx.coroutines.delay(
                    if (Settings.animations) 140L else 0L)
                pin = ""; onUnlock()
            }
        } else {
            failures++
            pin = ""; shakeKey++
            haptics.performHapticFeedback(
                androidx.compose.ui.hapticfeedback
                    .HapticFeedbackType.LongPress)
            if (failures >= 3) {
                waitSec = 10; failures = 0
                error = "Too many tries — wait a few seconds."
            } else error = "Wrong PIN — try again."
        }
    }
    fun press(d: String) {
        if (busy || waitSec > 0 || success) return
        haptics.performHapticFeedback(
            androidx.compose.ui.hapticfeedback
                .HapticFeedbackType.TextHandleMove)
        if (d == "⌫") { pin = pin.dropLast(1); error = null; return }
        if (pin.length >= PIN_LENGTH) return
        pin += d; error = null
        if (pin.length == PIN_LENGTH) {
            val attempt = pin
            busy = true
            scope.launch {
                kotlinx.coroutines.delay(
                    if (Settings.animations) 170L else 0L)
                busy = false
                submit(attempt)
            }
        }
    }
    Box(Modifier.fillMaxSize().sebSpecBackground()) {
        // Spec layered background (grid/bloom/vignette/grain)
        // behind the medallion; no extra glow circles.
        BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxWidth().widthIn(max = 348.dp)
                .align(Alignment.Center)
                .heightIn(min = maxHeight)
                .verticalScroll(rememberScrollState())
                .padding(28.dp)
                .graphicsLayer {
                    alpha = 0.94f + 0.06f * enter.value
                    translationY = (1f - enter.value) *
                        16.dp.toPx() - successT * 10.dp.toPx()
                    val sc = 1f + 0.02f * successT
                    scaleX = sc; scaleY = sc
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(Modifier.size(80.dp)
                .graphicsLayer {
                }
                .clip(CircleShape)
                .background(Brush.verticalGradient(listOf(
                    Amber.copy(alpha = 0.20f),
                    Amber.copy(alpha = 0.06f))))
                .border(1.5.dp, Amber.copy(alpha = 0.55f),
                    CircleShape),
                contentAlignment = Alignment.Center) {
                Icon(
                    if (success) Icons.Outlined.LockOpen
                    else Icons.Outlined.Lock,
                    null, tint = Amber,
                    modifier = Modifier.size(36.dp))
            }
            Spacer(Modifier.height(16.dp))
            Text("SeB Player is locked",
                color = TextMain, fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Text("Enter your 4-digit PIN to continue.",
                color = TextMuted, fontSize = 14.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.height(24.dp)
                    .offset(x = shakeX.value.dp)) {
                repeat(PIN_LENGTH) { i ->
                    val filled = i < pin.length || success
                    val dotScale by animateFloatAsState(
                        targetValue = if (filled) 1f else 0.62f,
                        animationSpec = tween(
                            if (Settings.animations) 150
                            else 0),
                        label = "pinDot")
                    val dotColor by animateColorAsState(
                        targetValue = if (filled) Amber
                            else Color.White.copy(alpha = 0.10f),
                        animationSpec = tween(
                            if (Settings.animations) 150
                            else 0),
                        label = "pinDotColor")
                    Box(Modifier.size(15.dp)
                        .graphicsLayer {
                            scaleX = dotScale; scaleY = dotScale
                        }
                        .clip(CircleShape)
                        .background(dotColor)
                        .border(1.5.dp,
                            if (filled) Amber
                            else Amber.copy(alpha = 0.60f),
                            CircleShape))
                }
            }
            Spacer(Modifier.height(12.dp))
            Box(Modifier.height(22.dp),
                contentAlignment = Alignment.Center) {
                when {
                    waitSec > 0 -> Text("Wait ${waitSec}s…",
                        color = Amber, fontSize = 13.sp,
                        textAlign = TextAlign.Center)
                    error != null -> Text(error!!,
                        color = Color(0xFFE08A7A),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center)
                    success -> Text("Welcome back ✓",
                        color = Amber, fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold)
                    busy -> Row(verticalAlignment =
                        Alignment.CenterVertically) {
                        SebLoading(size = 22.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Checking…", color = TextMuted,
                            fontSize = 13.sp) }
                }
            }
            Spacer(Modifier.height(14.dp))
            val keys = listOf("1", "2", "3", "4", "5", "6", "7",
                "8", "9", "", "0", "⌫")
            keys.chunked(3).forEach { row ->
                Row(horizontalArrangement =
                    Arrangement.spacedBy(18.dp),
                    modifier = Modifier.padding(vertical = 6.dp)) {
                    row.forEach { k ->
                        if (k.isEmpty()) {
                            Spacer(Modifier.size(64.dp))
                        } else key(k) {
                            val interaction = remember {
                                MutableInteractionSource() }
                            val pressed by interaction
                                .collectIsPressedAsState()
                            val keyScale by animateFloatAsState(
                                targetValue = if (pressed &&
                                    Settings.animations)
                                    0.92f else 1f,
                                animationSpec = tween(90),
                                label = "pinKey")
                            Box(Modifier.size(64.dp).aspectRatio(1f)
                                .graphicsLayer {
                                    scaleX = keyScale
                                    scaleY = keyScale
                                }
                                .clip(CircleShape)
                                .background(
                                    Brush.verticalGradient(
                                        if (pressed) listOf(
                                            Amber.copy(alpha = 0.38f),
                                            Amber.copy(alpha = 0.16f))
                                        else listOf(
                                            Color.White.copy(
                                                alpha = 0.07f),
                                            Color.White.copy(
                                                alpha = 0.02f))))
                                .border(1.dp,
                                    if (pressed) Amber
                                    else Amber.copy(alpha = 0.28f),
                                    CircleShape)
                                .clickable(
                                    interactionSource = interaction,
                                    indication = null,
                                    enabled = waitSec == 0 &&
                                        !busy && !success) {
                                    press(k) },
                                contentAlignment =
                                    Alignment.Center) {
                                if (k == "⌫") Icon(
                                    Icons.Outlined.Backspace,
                                    "Delete digit",
                                    tint = TextMuted,
                                    modifier = Modifier.size(24.dp))
                                else Text(k,
                                    color = TextMain,
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

// ---------------------------------------------------------------------
// Terms & Privacy
// ---------------------------------------------------------------------

/**
 * Persisted terms acceptance. Settings has no field for this (and this
 * file must not grow one), so acceptance is stored exactly the way
 * [Store] stores its values: encrypted via [SecureStore] in the same
 * "sebplayer" preferences file, on this phone only. It is deliberately
 * not part of a backup export — a new phone asks again.
 *
 * Bump [CURRENT_VERSION] when the terms change materially; anyone who
 * accepted an older version is then asked again.
 */
object TermsAcceptance {
    const val CURRENT_VERSION = 1
    private const val KEY = "termsAcceptedVersion"

    fun isAccepted(ctx: Context): Boolean {
        val stored = SecureStore.getString(
            ctx.getSharedPreferences("sebplayer", Context.MODE_PRIVATE), KEY, null)
        return (stored?.toIntOrNull() ?: 0) >= CURRENT_VERSION
    }

    fun accept(ctx: Context) {
        val e = ctx.getSharedPreferences("sebplayer", Context.MODE_PRIVATE).edit()
        SecureStore.putString(e, KEY, CURRENT_VERSION.toString())
        e.apply()
    }
}

@Composable
private fun TermsSection(title: String, body: String) {
    SectionCard(title) {
        Text(body, color = TextMuted, fontSize = 14.sp, lineHeight = 20.sp)
    }
    Spacer(Modifier.height(14.dp))
}

/** The full Terms & Privacy text, shared by [TermsScreen] and [TermsAcceptScreen]. */
@Composable
private fun TermsContent() {
    Column(Modifier.fillMaxWidth()) {
        Text("SeB Player is a local media player. By using it you agree to " +
            "the points below. They are written plainly, because there is " +
            "no company, account or server behind this app to hide behind.",
            color = TextMuted, fontSize = 14.sp, lineHeight = 20.sp)
        Spacer(Modifier.height(14.dp))

        TermsSection("Offline, no account, no server",
            "SeB Player works offline and needs no account. There is no SeB " +
            "server: your library scan, profile, settings, favorites, lists, " +
            "watch history and resume positions stay on this phone, " +
            "encrypted at rest. SeB has no ads or analytics of its own and " +
            "collects nothing about you. If you uninstall SeB or clear its " +
            "app data, that on-phone data is gone — export a backup first " +
            "if you want to keep it.")

        TermsSection("Your content, your responsibility",
            "SeB Player does not provide, host or sell any movies, shows or " +
            "streams, and it contains no catalog of copyrighted content. " +
            "Anything you play, download or stream through a magnet link, " +
            ".torrent file, add-on or other link is content you supplied " +
            "yourself. Only download or stream content you have the right " +
            "to, and follow the copyright law and network rules that apply " +
            "to you — that responsibility is yours, not the app's.\n\n" +
            "Torrenting is peer-to-peer: trackers and other peers can see " +
            "your IP address while a torrent is active, which is true of " +
            "every torrent client. Seeding (uploading to others) is off by " +
            "default; if you turn it on, you will upload pieces of that " +
            "content to other peers. Downloads also use your storage and, " +
            "on mobile data, your data allowance.")

        TermsSection("Downloads",
            "Torrent and link downloads show progress, sizes in MB and " +
            "Pause/Cancel in the Downloads page. Quick Download can save " +
            "video, audio or carousel photos from a link you share to SeB. " +
            "Before a torrent downloads, SeB warns if its codec (for " +
            "example HEVC 10-bit) may not play on your phone. Only " +
            "download content you have the right to.")

        TermsSection("Vault and PINs — no recovery",
            "Adding a file to the Vault moves the file itself into SeB's " +
            "hidden app storage: it disappears from your gallery, there " +
            "is one copy only, and Restore moves it back to the same " +
            "place. Moved files are hidden in app storage, not encrypted. " +
            "Android may ask you to Allow once to remove it from " +
            "the gallery. The Vault opens with your PIN, or with " +
            "fingerprint if you turn that on; there is " +
            "no reset or recovery if you forget it. Honestly: hidden " +
            "Vault files live inside the app, so uninstalling SeB or " +
            "clearing its data deletes them — restore anything important " +
            "before uninstalling. Older Vault items stay encrypted and " +
            "still open and restore normally.")

        TermsSection("Music, previews and Spotify",
            "Full songs come from your device and lawful free sources " +
            "(Audius, Internet Archive, radio); those can download for " +
            "offline. Commercial tracks may only have a 30-second " +
            "preview in SeB — the Spotify symbol opens the full song " +
            "in Spotify. SeB never downloads from Spotify and needs no " +
            "Spotify account. Aspect (Fit/Fill/Stretch) sits at the " +
            "bottom of the player; Fit is the default and never " +
            "stretches people.")

        TermsSection("Posters, details and subtitles",
            "Playing your own files needs no internet. When you are online, " +
            "SeB can look up posters and details from the Stremio Cinemeta " +
            "catalog and TVmaze, and subtitles from OpenSubtitles, using " +
            "the title (and year, language or file details where needed) " +
            "to find a match. Add-ons and services you add yourself, such " +
            "as Stremio add-ons, are run by their own providers. Those " +
            "third parties receive the lookup and their own privacy " +
            "policies apply; SeB cannot control what they log. Results are " +
            "cached on this phone so they keep working offline, and " +
            "matches are best-effort — a wrong poster or subtitle can " +
            "happen. Subtitles download in all languages, apply at once " +
            "and are remembered per file. Update checks and the " +
            "Contact box are the only SeB-run endpoints: an update " +
            "popup appears when a new version exists, and a contact " +
            "message goes to the developer only when you press Send.")

        TermsSection("Permissions and backups",
            "SeB asks for video access only to find and play media already " +
            "on your phone; nothing is uploaded. A plain backup file " +
            "contains your profile, settings, favorites, lists and history " +
            "in readable form — treat it as private and share it carefully. " +
            "An encrypted backup can only be opened on the phone that made it.")

        TermsSection("Honest limits",
            "SeB Player is provided as-is, without warranty. Encryption " +
            "for app data and the Vault's hidden (not encrypted) storage " +
            "protect your data at rest on this phone; no app can " +
            "promise perfect security, especially on an unlocked or " +
            "compromised device. If these terms change materially, SeB " +
            "will ask you to accept the new version.")
    }
}

/**
 * Read-only Terms & Privacy screen (e.g. from Settings or Profile).
 *
 * Pass [onAccept] to also show an "I agree" button at the bottom —
 * tapping it persists acceptance via [TermsAcceptance] and then calls
 * [onAccept]. With no [onAccept] the screen is purely informational.
 */
@Composable
fun TermsScreen(onBack: () -> Unit, onAccept: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val alreadyAccepted = remember { TermsAcceptance.isAccepted(ctx) }
    Column(Modifier.fillMaxSize().sebSpecBackground()) {
        SebScreenHeader(title = "Terms & Privacy",
            subtitle = if (alreadyAccepted)
                "Accepted on this phone" else null,
            onBack = onBack) {
            Icon(Icons.Outlined.Shield, null, tint = Amber,
                modifier = Modifier.size(22.dp))
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
            item { TermsContent() }
            item { Spacer(Modifier.height(10.dp)) }
        }
        if (onAccept != null) {
            Button(onClick = { TermsAcceptance.accept(ctx); onAccept() },
                modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth().padding(16.dp).height(54.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Amber, contentColor = Color.Black)) {
                Text("I agree", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/**
 * First-launch acceptance gate: the full terms, a required checkbox,
 * and an Accept button that stays disabled until the box is ticked.
 * Accepting persists via [TermsAcceptance] before [onAccept] runs, so
 * the caller only has to swap this screen for the app. There is no
 * dismiss/back affordance; pass [onDecline] to offer an explicit way
 * out (e.g. close the app) — the button is hidden when it is null.
 *
 * Gate it with [TermsAcceptance.isAccepted] before showing the app.
 */
@Composable
fun TermsAcceptScreen(onAccept: () -> Unit, onDecline: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    var agreed by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().sebSpecBackground().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(28.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clip(CircleShape)
                .background(Amber.copy(alpha = 0.10f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Description, null, tint = Amber,
                    modifier = Modifier.size(26.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(Settings.tr("Before you start", "قبل ما تبدأ"),
                    color = TextMain, fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(Settings.tr("Terms & Privacy — one short read",
                    "الشروط والخصوصية — قراءة قصيرة"), color = TextMuted,
                    fontSize = 13.sp, maxLines = 1)
            }
        }
        Spacer(Modifier.height(18.dp))
        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(Card).border(1.dp, GoldBorder, RoundedCornerShape(20.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp)) {
            Column(Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())) {
                TermsContent()
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .clickable { agreed = !agreed }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = agreed, onCheckedChange = { agreed = it },
                colors = CheckboxDefaults.colors(checkedColor = Amber,
                    checkmarkColor = Color.Black, uncheckedColor = TextMuted))
            Text(Settings.tr(
                "I have read and agree to the Terms & Privacy above.",
                "قرأت ووافقت على الشروط والخصوصية اللي فوق."),
                color = TextMain, fontSize = 14.sp, lineHeight = 19.sp,
                modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        Button(onClick = { TermsAcceptance.accept(ctx); onAccept() },
            enabled = agreed,
            modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Amber, contentColor = Color.Black,
                disabledContainerColor = Color.White.copy(alpha = 0.12f),
                disabledContentColor = TextMuted)) {
            Text(Settings.tr("Accept and continue", "وافق وكمل"),
                fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        if (onDecline != null) {
            TextButton(onClick = onDecline, modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth()) {
                Text(Settings.tr("Not now — close SeB",
                    "مش دلوقتي — اقفل SeB"), color = TextMuted)
            }
        }
        Spacer(Modifier.height(18.dp))
    }
}

// ---------------------------------------------------------------------
// Edit profile
// ---------------------------------------------------------------------

@Composable
private fun ProfileShortcutRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String, sub: String, onClick: () -> Unit
) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
        .clickable { onClick() }.padding(horizontal = 6.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, title, tint = Amber, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(sub, color = TextMuted, fontSize = 13.sp)
        }
        Icon(Icons.Outlined.ChevronRight, null, tint = TextMuted, modifier = Modifier.size(20.dp))
    }
}

/**
 * Full-screen profile editor: photo, name, cover color, the local
 * profiles list (add / switch / delete), and preference shortcuts.
 *
 * Reuses the existing [Profile] / [Avatar] storage exactly as
 * the old profile page did. The photo applies immediately; name and cover
 * color apply on Save, which then calls [onBack]. Switching profiles
 * discards unsaved name/cover edits. Shortcut rows are only shown for
 * callbacks the caller actually provides.
 */
@Composable
fun EditProfileScreen(
    onBack: () -> Unit,
    onOpenSettings: (() -> Unit)? = null,
    onOpenTerms: (() -> Unit)? = null,
    onReplayTutorial: (() -> Unit)? = null,
    onOpenProfiles: (() -> Unit)? = null,
    onOpenDiagnostics: (() -> Unit)? = null
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    fun dismissKeyboard() { keyboard?.hide(); focusManager.clearFocus() }
    var tick by remember { mutableIntStateOf(0) }
    // Keyed on the active profile so switching reloads that profile's
    // saved name/cover into the fields.
    var name by remember(Profile.activeId) { mutableStateOf(Profile.active.name) }
    var coverArgb by remember(Profile.activeId) { mutableIntStateOf(Profile.active.coverArgb) }
    var message by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<LocalProfile?>(null) }
    var pinFor by remember { mutableStateOf<LocalProfile?>(null) }
    val maxProfiles = Profile.MAX_PROFILES

    val avatarLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    Avatar.saveFromUri(ctx, uri, Profile.avatarFile())
                }
                if (ok) { tick++; message = "Profile photo updated." }
                else message = "Could not use that photo. Try a JPG or PNG photo."
            }
        }
    }

    Column(Modifier.fillMaxSize().sebSpecBackground()) {
        SebScreenHeader(title = "Edit profile", onBack = onBack)
        LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                val avatar = remember(tick, Profile.activeId) { Avatar.load(Profile.avatarFile()) }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Card)
                    .border(1.dp, GoldBorder, RoundedCornerShape(24.dp)).padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    // Cover banner in the chosen color, avatar on top.
                    Box(Modifier.fillMaxWidth().height(104.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(coverArgb).copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center) {
                        Box(Modifier.size(84.dp).clip(CircleShape)
                            .border(2.dp, Amber, CircleShape)
                            .background(Color(coverArgb).copy(alpha = 0.35f))
                            .clickable { avatarLauncher.launch(arrayOf("image/jpeg","image/png","image/webp","image/*")) },
                            contentAlignment = Alignment.Center) {
                            if (avatar != null) Image(avatar.asImageBitmap(), null,
                                Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            else Text(name.ifBlank { "?" }.take(1).uppercase(), color = Amber,
                                fontSize = 32.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Box(Modifier.align(Alignment.BottomEnd).padding(10.dp)
                            .size(30.dp).clip(CircleShape).background(Amber)
                            .clickable { avatarLauncher.launch(arrayOf("image/jpeg","image/png","image/webp","image/*")) },
                            contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.Image, "Change photo", tint = Color.Black,
                                modifier = Modifier.size(17.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { avatarLauncher.launch(arrayOf("image/jpeg","image/png","image/webp","image/*")) },
                            shape = RoundedCornerShape(12.dp)) {
                            Icon(Icons.Outlined.Image, null, tint = Amber,
                                modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (avatar != null) "Change photo" else "Add photo", color = Amber)
                        }
                        if (avatar != null) {
                            OutlinedButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                if (Profile.avatarFile().delete()) {
                                    tick++; message = "Profile photo removed."
                                } else message = "Could not remove the photo."
                            }, shape = RoundedCornerShape(12.dp)) {
                                Icon(Icons.Outlined.Delete, null, tint = TextMuted,
                                    modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Remove", color = TextMuted)
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    OutlinedTextField(value = name, onValueChange = { name = it },
                        singleLine = true, label = { Text("Name") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { dismissKeyboard() }),
                        isError = name.isBlank(),
                        supportingText = if (name.isBlank()) {
                            { Text("Name can't be empty", color = Amber, fontSize = 12.sp) }
                        } else null,
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Amber,
                            unfocusedBorderColor = Color.White.copy(alpha = 0.15f),
                            focusedTextColor = TextMain, unfocusedTextColor = TextMain,
                            focusedLabelColor = Amber, unfocusedLabelColor = TextMuted,
                            errorBorderColor = Amber, errorLabelColor = Amber))
                    Spacer(Modifier.height(12.dp))
                    Column(Modifier.fillMaxWidth()) {
                        Text("Cover color", color = TextMuted, fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                        ColorSwatches(coverArgb) { coverArgb = it }
                    }
                    message?.let {
                        Spacer(Modifier.height(12.dp))
                        Text(it, color = Amber, fontSize = 13.sp,
                            textAlign = TextAlign.Center)
                    }
                }
            }
            // v2.6.8: the password lives HERE, obviously — Shehab
            // looked for it on this page. Big gold button to the
            // dedicated Profiles & users page (PIN/permissions).
            if (onOpenProfiles != null) item {
                Button(onClick = onOpenProfiles,
                    modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth().height(58.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Amber,
                        contentColor = Color.Black)) {
                    Icon(Icons.Outlined.People, null,
                        modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Profiles & users",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        Text("Set PIN password · permissions · " +
                            "Who's watching",
                            fontSize = 12.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                    Icon(Icons.AutoMirrored.Outlined.ArrowForward,
                        null, modifier = Modifier.size(20.dp))
                }
            }
            item {
                SectionCard("Profiles on this phone") {
                    Text("${Profile.profiles.size} of $maxProfiles " +
                        "profiles — no account, everything stays on " +
                        "this phone. Tap one to switch (locked " +
                        "profiles ask for their PIN); unsaved " +
                        "name/cover edits are discarded.",
                        color = TextMuted, fontSize = 13.sp, lineHeight = 18.sp)
                    Spacer(Modifier.height(8.dp))
                    Profile.profiles.forEach { pr ->
                        val isActive = Profile.activeId == pr.id
                        // Same per-profile avatar file Profile.avatarFile()
                        // uses for the active profile.
                        val prAvatar = remember(tick, pr.id) {
                            Avatar.load(Profile.avatarFileFor(pr.id))
                        }
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(if (isActive) Amber.copy(alpha = 0.08f)
                                else Color.Transparent)
                            .clickable(enabled = !isActive) {
                                // PIN-gated like every other switch
                                // path (was a direct activeId write
                                // that bypassed locked profiles).
                                if (pr.hasPin) pinFor = pr
                                else {
                                    Profile.switchTo(pr.id); tick++
                                    message = "Switched to ${pr.name}."
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(44.dp).clip(CircleShape)
                                .border(1.5.dp, if (isActive) Amber else GoldBorder, CircleShape)
                                .background(Color(pr.coverArgb).copy(alpha = 0.35f)),
                                contentAlignment = Alignment.Center) {
                                if (prAvatar != null) Image(prAvatar.asImageBitmap(), null,
                                    Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                else Text(pr.name.take(1).uppercase(), color = Amber,
                                    fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(pr.name + when {
                                    Profile.isAdmin(pr) -> " · Admin"
                                    pr.guest -> " · Guest"
                                    else -> "" },
                                    color = TextMain, fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                                Text(when {
                                    isActive && pr.hasPin ->
                                        "Active profile · PIN locked 🔒"
                                    isActive -> "Active profile · no PIN"
                                    pr.hasPin ->
                                        "PIN locked 🔒 — tap, enter PIN"
                                    else -> "Tap to switch" },
                                    color = TextMuted, fontSize = 13.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                            if (pr.hasPin && !isActive) {
                                Icon(Icons.Outlined.Lock, "PIN locked",
                                    tint = Amber,
                                    modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                            }
                            if (isActive) {
                                Icon(Icons.Outlined.Check, "Active", tint = Amber,
                                    modifier = Modifier.size(20.dp))
                            } else if (Profile.profiles.size > 1 &&
                                !Profile.isAdmin(pr) && Profile.isAdmin) {
                                IconButton(onClick = { pendingDelete = pr }) {
                                    Icon(Icons.Outlined.Delete, "Delete ${pr.name}",
                                        tint = TextMuted, modifier = Modifier.size(19.dp))
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                        val id = "p${System.currentTimeMillis()}"
                        if (Profile.add(LocalProfile(id, "New profile",
                                0xFF2A2118.toInt(),
                                denied = Profile.creationDenied()))) {
                            Profile.switchTo(id); tick++
                            message = "New profile added — give it a name and photo above."
                        } else message = Profile.limitMessage()
                    }, enabled = Profile.profiles.size < maxProfiles,
                        shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Outlined.Add, null,
                            tint = if (Profile.profiles.size < maxProfiles) Amber else TextMuted,
                            modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add profile",
                            color = if (Profile.profiles.size < maxProfiles) Amber else TextMuted)
                    }
                    if (Profile.profiles.size >= maxProfiles) {
                        Spacer(Modifier.height(6.dp))
                        Text(Profile.limitMessage(),
                            color = TextMuted, fontSize = 13.sp)
                    }
                }
            }
            if (onOpenSettings != null || onOpenTerms != null || onReplayTutorial != null || onOpenDiagnostics != null) {
                item {
                    SectionCard("Preferences") {
                        if (onOpenSettings != null) ProfileShortcutRow(
                            Icons.Outlined.Settings, "Settings",
                            "Display, player, subtitles, privacy", onOpenSettings)
                        if (onOpenTerms != null) ProfileShortcutRow(
                            Icons.Outlined.Description, "Terms & Privacy",
                            "What SeB does and doesn't do with your data", onOpenTerms)
                        if (onReplayTutorial != null) ProfileShortcutRow(
                            Icons.Outlined.School, Settings.tr("Tutorials", "الشروحات"),
                            Settings.tr("Short guides for every feature",
                                "شروحات قصيرة لكل ميزة"), onReplayTutorial)
                        if (onOpenDiagnostics != null) ProfileShortcutRow(
                            Icons.Outlined.BugReport, "Diagnostics & logs",
                            "Player, subtitle, download and error logs",
                            onOpenDiagnostics)
                    }
                }
            }
            item { Spacer(Modifier.height(10.dp)) }
        }
        Button(onClick = {
            dismissKeyboard()
            Profile.active.name = name.trim().ifBlank { "Profile" }
            Profile.active.coverArgb = coverArgb
            Profile.save(); tick++
            onBack()
        }, enabled = name.isNotBlank(),
            modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth().padding(16.dp).height(54.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Amber, contentColor = Color.Black,
                disabledContainerColor = Color.White.copy(alpha = 0.12f),
                disabledContentColor = TextMuted)) {
            Text("Save profile", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    }

    pendingDelete?.let { pr ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = Card,
            title = { Text("Delete profile?", color = TextMain) },
            text = {
                Text("\"${pr.name}\" and its photo will be removed from this " +
                    "phone. Your movies, history and other profiles stay.",
                    color = TextMuted, fontSize = 14.sp, lineHeight = 20.sp)
            },
            confirmButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                    // Safeguarded delete (never Admin / last one).
                    Profile.delete(pr)
                    pendingDelete = null; tick++
                    message = "Profile deleted."
                }) { Text("Delete", color = Amber) }
            },
            dismissButton = {
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { pendingDelete = null }) {
                    Text("Cancel", color = TextMuted)
                }
            }
        )
    }
    pinFor?.let { pr ->
        ProfilePinDialog(pr, onDismiss = { pinFor = null }) {
            Profile.switchTo(pr.id); pinFor = null; tick++
            message = "Switched to ${pr.name}."
        }
    }
}

/** Contact form endpoint (Cloudflare Worker). Until it answers with
 *  JSON {ok:true}, messages queue on-device (encrypted) and retry —
 *  the UI says "queued", never "sent". No support email is shown:
 *  there is no confirmed live inbox to publish. */
const val SEB_CONTACT_ENDPOINT =
    "https://seb-updates.ksracave.workers.dev/contact"

object ContactQueue {
    private val lock = Any()
    private fun prefs(ctx: Context) =
        ctx.getSharedPreferences("seb_contact_queue", Context.MODE_PRIVATE)
    // Queue is encrypted at rest (SecureStore); legacy plaintext migrates.
    private fun read(ctx: Context): org.json.JSONArray = runCatching {
        org.json.JSONArray(SecureStore.getString(prefs(ctx), "q", "[]") ?: "[]")
    }.getOrDefault(org.json.JSONArray())
    private fun write(ctx: Context, arr: org.json.JSONArray) {
        val e = prefs(ctx).edit()
        SecureStore.putString(e, "q", arr.toString()); e.apply()
    }
    fun enqueue(ctx: Context, json: String) {
        synchronized(lock) {
            val arr = read(ctx)
            // Bounded queue: a dead endpoint must not grow an
            // ever-longer retry list on a weak phone.
            while (arr.length() >= 20) arr.remove(0)
            arr.put(json); write(ctx, arr)
        }
    }
    fun pending(ctx: Context): Int = read(ctx).length()
    /** What the endpoint actually said. A boolean cannot tell
     *  "no signal" from "this route does not exist", and the two
     *  need different words in front of the user. */
    enum class PostResult {
        /** 2xx with {"ok":true}: the worker accepted it. */
        SENT,
        /** 2xx but the worker said no, or a non-2xx status. */
        REJECTED,
        /** 2xx with something that is not JSON: the path is not a
         *  mailbox. A Cloudflare Worker answers 200 with the site's
         *  own text for a route it does not implement, and
         *  https://…workers.dev/contact answers exactly
         *  "SeB Player updates" today (checked 2026-12-16), which
         *  is why every message sat in the queue for ever. */
        NOT_A_ROUTE,
        /** No answer at all: offline, DNS, timeout. */
        UNREACHABLE
    }

    /** POST one payload and report what happened. Blocking — IO. */
    fun postDetailed(json: String): PostResult = runCatching {
        val c = java.net.URL(SEB_CONTACT_ENDPOINT).openConnection()
            as java.net.HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 8000; c.readTimeout = 10000
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
        if (c.responseCode !in 200..299)
            return@runCatching PostResult.REJECTED
        val body = c.inputStream.use { input ->
            val buf = ByteArray(4096); var total = 0
            while (total < buf.size) {
                val n = input.read(buf, total, buf.size - total)
                if (n < 0) break; total += n
            }
            String(buf, 0, total, Charsets.UTF_8)
        }.trim()
        val obj = runCatching { org.json.JSONObject(body) }.getOrNull()
            ?: return@runCatching PostResult.NOT_A_ROUTE
        if (obj.optBoolean("ok", false)) PostResult.SENT
        else PostResult.REJECTED
    }.getOrDefault(PostResult.UNREACHABLE)

    /** Kept for [flush]: true only on a real {"ok":true}. */
    fun post(json: String): Boolean =
        postDetailed(json) == PostResult.SENT
    /** Retry queued messages; returns how many were sent. Blocking. */
    fun flush(ctx: Context): Int = synchronized(lock) {
        val arr = read(ctx)
        val keep = org.json.JSONArray(); var sent = 0
        for (i in 0 until arr.length()) {
            val item = arr.optString(i)
            if (post(item)) sent++ else keep.put(item)
        }
        write(ctx, keep)
        sent
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val version = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }
            .getOrNull() ?: "?"
    }
    var kind by remember { mutableStateOf("Problem") }
    var title by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var sentOk by remember { mutableStateOf(false) }
    var queuedOk by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val coachBounds = remember { mutableStateMapOf<String, Rect>() }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var showContactTutorial by remember { mutableStateOf(
        !ctx.getSharedPreferences("seb_tutorials", Context.MODE_PRIVATE)
            .getBoolean("contact_seen", false)) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { ContactQueue.flush(ctx) } }
    }
    Column(Modifier.fillMaxSize().sebSpecBackground()) {
        SebScreenHeader(title = "About & contact", onBack = onBack)
        LazyColumn(state = listState,
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(top = 10.dp, bottom = 32.dp)) {
            // Hero
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))
                    .background(androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(SebSpec.SurfaceHi, Card, SebSpec.BgMid)))
                    .border(1.dp, GoldBorder, RoundedCornerShape(26.dp))
                    .padding(top = 44.dp, bottom = 28.dp, start = 20.dp, end = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(androidx.compose.ui.res.painterResource(
                        R.drawable.ic_seb_logo), "SeB Player",
                        modifier = Modifier.size(80.dp),
                        contentScale = ContentScale.Fit)
                    Spacer(Modifier.height(14.dp))
                    Text("SeB Player", color = TextMain, fontSize = 28.sp,
                        fontWeight = FontWeight.SemiBold)
                    Text("Licensed under GPL-3.0-only. Third-party " +
                        "notices: AndroidX/Media3 (Apache-2.0), " +
                        "NextLib FFmpeg + youtubedl-android " +
                        "(GPL-3.0), yt-dlp (Unlicense), " +
                        "jlibtorrent (MIT), SMBJ (Apache-2.0), " +
                        "Bouncy Castle, ZXing (Apache-2.0), " +
                        "Inter (OFL-1.1). Full texts ship in the " +
                        "app assets (LICENSE / NOTICE.md).",
                        color = TextMuted, fontSize = 12.sp,
                        textAlign = TextAlign.Center)
                    Spacer(Modifier.height(8.dp))
                    Text("Calm, simple, offline — everything you watch, " +
                        "hear and read, in one place.",
                        color = TextMuted, fontSize = 14.sp,
                        textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("v$version", "No account", "Offline-first").forEach {
                            Box(Modifier.clip(RoundedCornerShape(50))
                                .background(Amber.copy(alpha = 0.14f))
                                .border(1.dp, GoldBorder, RoundedCornerShape(50))
                                .padding(horizontal = 12.dp, vertical = 5.dp)) {
                                Text(it, color = Amber, fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
            // Features
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("What SeB does", color = TextMain, fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold)
                    val features = listOf(
                        Triple(Icons.Outlined.Movie, "Movies & series",
                            "Posters, ratings, resume and subtitles."),
                        Triple(Icons.Outlined.Headphones, "Music & podcasts",
                            "Full songs, labelled previews, offline."),
                        Triple(Icons.Outlined.MenuBook, "Books",
                            "EPUB & PDF, free classics, calm reader."),
                        Triple(Icons.Outlined.Description, "Documents & study",
                            "Pen, highlight, laser, notes, summary."),
                        Triple(Icons.Outlined.Lock, "Vault",
                            "Files hide in place — one copy, not encrypted."),
                        Triple(Icons.Outlined.Download, "Downloads",
                            "Links, torrents, books, honest progress."))
                    features.chunked(2).forEach { row ->
                        Row(Modifier.height(IntrinsicSize.Max),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { (icon, t, d) ->
                                Column(Modifier.weight(1f).fillMaxHeight()
                                    .clip(RoundedCornerShape(18.dp)).background(Card)
                                    .border(1.dp, GoldBorder, RoundedCornerShape(18.dp))
                                    .padding(14.dp)) {
                                    Icon(icon, null, tint = Amber,
                                        modifier = Modifier.size(24.dp))
                                    Spacer(Modifier.height(8.dp))
                                    Text(t, color = TextMain, fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis)
                                    Text(d, color = TextMuted, fontSize = 12.sp,
                                        lineHeight = 16.sp, maxLines = 2,
                                        overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                    Text("Device: ${Perf.tierLabel}" +
                        (if (Perf.ramGb > 0) " · ${"%.1f".format(Perf.ramGb)} GB RAM" else "") +
                        " · performance mode ${Settings.performanceMode}",
                        color = TextMuted, fontSize = 12.sp)
                }
            }
            // Ticket-style contact
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                    .background(Card).border(1.dp, GoldBorder, RoundedCornerShape(24.dp))
                    .padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Contact Me", color = TextMain, fontSize = 19.sp,
                                fontWeight = FontWeight.SemiBold)
                            Text("Write here — it goes straight to the developer. " +
                                "Offline? It queues and sends itself later.",
                                color = TextMuted, fontSize = 13.sp)
                        }
                        Box(Modifier.clip(RoundedCornerShape(12.dp))
                            .background(Amber).padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Text("✉", color = Color.Black, fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.coachTarget(coachBounds, "contact:kind")) {
                        listOf("Problem" to "PP", "Suggestion" to "SP",
                            "Question" to "QP").forEach { (k, code) ->
                            FilterChip(selected = kind == k,
                                onClick = { kind = k },
                                modifier = Modifier.heightIn(min = 48.dp).weight(1f),
                                leadingIcon = null,
                                label = {
                                    Box(Modifier.fillMaxWidth(),
                                        contentAlignment = Alignment.Center) {
                                        Text(k, maxLines = 1, softWrap = false,
                                            fontSize = 12.sp,
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                    }
                                })
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(title, { if (it.length <= 120) title = it },
                        label = { Text("Title") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                            .coachTarget(coachBounds, "contact:title"))
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(email, { email = it },
                        label = { Text("Your email (for the reply)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                            .coachTarget(coachBounds, "contact:email"))
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(message,
                        { if (it.length <= 4000) message = it },
                        label = { Text(when (kind) {
                            "Problem" -> "What happened?"
                            "Question" -> "Your question"
                            else -> "Your suggestion" }) },
                        supportingText = { Text("${message.length} / 4000") },
                        minLines = 4,
                        modifier = Modifier.fillMaxWidth()
                            .coachTarget(coachBounds, "contact:message"))
                    error?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, color = Color(0xFFE08A8A), fontSize = 13.sp)
                    }
                    if (sentOk || queuedOk) {
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                            .background(Amber.copy(alpha = 0.14f))
                            .border(1.dp, GoldBorder, RoundedCornerShape(16.dp))
                            .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.CheckCircle, null, tint = Amber,
                                modifier = Modifier.size(26.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(if (sentOk)
                                "Message received ✓ Thank you! It reaches " +
                                    "the developer within ~2 minutes."
                            else "Queued ✓ — it will send itself automatically " +
                                "when the inbox is reachable.",
                                color = TextMain, fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Button(onClick = {
                        error = when {
                            title.isBlank() -> "Please add a title."
                            email.isNotBlank() && !android.util.Patterns.EMAIL_ADDRESS
                                .matcher(email.trim()).matches() ->
                                "That email doesn't look right."
                            message.isBlank() -> "Please write a message."
                            else -> null
                        }
                        if (error == null && !sending) {
                            sending = true; sentOk = false; queuedOk = false
                            val payload = org.json.JSONObject()
                                .put("kind", kind).put("title", title.trim())
                                .put("email", email.trim()).put("message", message.trim())
                                .put("appVersion", version)
                                .put("android", android.os.Build.VERSION.RELEASE)
                                .put("device", android.os.Build.MANUFACTURER + " " +
                                    android.os.Build.MODEL)
                                .put("performance", Settings.performanceMode +
                                    " (" + Perf.tierLabel + ")")
                                .put("website", "").toString()
                            scope.launch {
                                val res = kotlinx.coroutines.withContext(
                                    kotlinx.coroutines.Dispatchers.IO) {
                                    ContactQueue.postDetailed(payload)
                                }
                                sending = false
                                when (res) {
                                    ContactQueue.PostResult.SENT -> {
                                        sentOk = true
                                        title = ""; message = ""
                                    }
                                    // The server has no mailbox at
                                    // this path. Queuing would be a
                                    // promise nobody can keep, and
                                    // clearing the form would lose
                                    // what he wrote: keep both and
                                    // say the truth.
                                    ContactQueue.PostResult.NOT_A_ROUTE -> {
                                        error = "The contact inbox is not " +
                                            "live on the server yet. Your " +
                                            "message was NOT sent and is " +
                                            "still in the box above."
                                    }
                                    else -> {
                                        ContactQueue.enqueue(ctx, payload)
                                        queuedOk = true
                                        title = ""; message = ""
                                        error = if (res ==
                                            ContactQueue.PostResult
                                                .UNREACHABLE)
                                            "Not sent — no connection. " +
                                                "Queued on this phone (" +
                                                ContactQueue.pending(ctx) +
                                                " queued) and will send " +
                                                "automatically."
                                        else
                                            "The server refused the " +
                                                "message just now. Queued " +
                                                "on this phone (" +
                                                ContactQueue.pending(ctx) +
                                                " queued) and it will " +
                                                "retry."
                                    }
                                }
                            }
                        }
                    }, colors = ButtonDefaults.buttonColors(
                        containerColor = Amber, contentColor = Color.Black),
                        enabled = !sending,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.heightIn(min = 48.dp).fillMaxWidth().height(50.dp)
                            .coachTarget(coachBounds, "contact:send")) {
                        Text(if (sending) "Sending…" else "Send",
                            fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    }
                }
            }
            item {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Made by Shehab", color = TextMain, fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold)
                    Text("SeB Player v$version · Thank you for using it 💛",
                        color = TextMuted, fontSize = 13.sp)
                }
            }
        }
    }
    if (showContactTutorial) {
        CoachMarkTour(
            steps = listOf(
                CoachStep("1 · Pick a ticket",
                    "Problem, suggestion or question.", "contact:kind"),
                CoachStep("2 · Title + email",
                    "One short line, and your email so the developer can reply.",
                    "contact:title"),
                CoachStep("3 · Message + Send",
                    "Describe it, tap Send — it goes to the developer " +
                    "directly from this box.", "contact:send")),
            bounds = coachBounds,
            introTitle = "Contact Me",
            introBody = "Three quick steps, that's it.",
            onStepChanged = { step ->
                scope.launch {
                    // Auto-scroll the target fully into view (step 3
                    // Send was clipped by the bottom bar before).
                    if (step == 2) listState.animateScrollToItem(3)
                    else listState.animateScrollToItem(2)
                }
            },
            onDone = {
                showContactTutorial = false
                ctx.getSharedPreferences("seb_tutorials",
                    Context.MODE_PRIVATE).edit()
                    .putBoolean("contact_seen", true).apply()
            })
    }
}

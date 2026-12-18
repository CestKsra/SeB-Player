package com.ksra.sebplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * INSIDE A MODE — Films, Music, Books or Files, same skeleton.
 *
 * Header (back, title, search) -> mode chips -> hero with Resume
 * and Info -> "Up next" row of three equal 16:9 cards -> "Recently
 * added" list. Nothing else on the screen; everything that is not
 * content is a sheet that rises from the bottom (sources,
 * subtitles, details) so the screen never fills with controls.
 */
@Composable
fun ModeScreen(
    mode: SebMode,
    data: SebModeData,
    onBack: () -> Unit,
    onSwitch: (SebMode) -> Unit,
    onSearch: () -> Unit,
    onResume: (SebItem) -> Unit,
    onInfo: (SebItem) -> Unit,
    onItem: (SebItem) -> Unit,
    artRev: Int = 0,
) {
    val m = rememberSebMetrics()
    Column(Modifier.fillMaxSize().background(Bg)
        .statusBarsPadding().navigationBarsPadding()) {

        // ---- header ----
        Row(Modifier.fillMaxWidth().padding(horizontal = m.m)
            .height(m.touch),
            verticalAlignment = Alignment.CenterVertically) {
            SebBubble(m, onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back",
                    tint = TextMain, modifier = Modifier.size(m.touch / 2))
            }
            Spacer(Modifier.size(m.s))
            SebFitText(mode.label, m.title, color = TextMain,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f))
            SebBubble(m, onClick = onSearch) {
                Icon(Icons.Filled.Search, "Search",
                    tint = TextMain, modifier = Modifier.size(m.touch / 2))
            }
        }

        LazyColumn(Modifier.fillMaxSize().padding(top = m.m),
            verticalArrangement = Arrangement.spacedBy(m.m),
            contentPadding = androidx.compose.foundation.layout
                .PaddingValues(horizontal = m.m, vertical = 0.dp)) {

            // ---- hero ----
            data.hero?.let { hero ->
                item {
                    HeroCard(hero, m, artRev,
                        onResume = { onResume(hero) },
                        onInfo = { onInfo(hero) })
                }
            }

            // ---- Up next: three equal 16:9 cards ----
            if (data.upNext.isNotEmpty()) {
                item {
                    Column {
                        SebSectionTitle("Up next", m)
                        Spacer(Modifier.height(m.s))
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            EqualRow(count = 3, gap = m.m) { i, cell ->
                                val it0 = data.upNext.getOrNull(i)
                                if (it0 != null) UpNextCard(it0, m, cell, artRev,
                                    onOpen = { onItem(it0) })
                                else Spacer(cell)
                            }
                        }
                    }
                }
            }

            // ---- Recently added ----
            if (data.recent.isNotEmpty()) {
                item { SebSectionTitle("Recently added", m) }
                items(data.recent, key = { it.id }) { item ->
                    RecentRow(item, m, artRev, onOpen = { onItem(item) })
                }
            }

            // Discover = titles NOT already in Recently added top,
            // chunked 3 per row; "more" expands to all of them.
            val discoverPool = data.recent.drop(3)
            if (mode == SebMode.FILMS && discoverPool.isNotEmpty()) {
                item {
                    var expanded by remember { mutableStateOf(false) }
                    val shown = if (expanded) discoverPool
                        else discoverPool.take(3)
                    DiscoverSection(
                        rows = shown.chunked(3).mapIndexed { ri, chunk ->
                            SebDiscoverRow(
                                if (ri == 0) "Discover" else "More to explore",
                                chunk.map {
                                    SebDiscoverItem(it.id, it.title,
                                        rememberSebArt(
                                            androidx.compose.ui.platform
                                                .LocalContext.current,
                                            it.type, it.title, it.year,
                                            revision = artRev)) },
                                trailing = if (ri == 0 &&
                                    discoverPool.size > 3)
                                    if (expanded) "Show less" else "More"
                                else null)
                        },
                        motion = rememberSebMotion(),
                        onOpen = { id -> data.recent
                            .firstOrNull { it.id == id }?.let(onItem) },
                        onMore = { expanded = !expanded })
                }
            }
            if (data.hero == null && data.recent.isEmpty()) {
                item {
                    Column(Modifier.fillMaxWidth().padding(m.m)) {
                        SebFitText("Nothing here yet", m.section,
                            color = TextMain,
                            fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(m.s))
                        SebFitText("Films on this phone will show " +
                            "here. Add or download one, then come back.",
                            m.label, color = TextMuted, maxLines = 3)
                    }
                }
            }
            item { Spacer(Modifier.height(m.l)) }
        }
    }
}

@Composable
private fun HeroCard(hero: SebItem, m: SebMetrics, artRev: Int = 0,
                     onResume: () -> Unit, onInfo: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(m.heroH)
        .clip(RoundedCornerShape(m.rXl))
        .background(Card)) {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        Art(hero.art ?: rememberSebArt(ctx, hero.type, hero.title, hero.year, revision = artRev),
            Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            listOf(Color.Transparent, Bg.copy(alpha = 0.60f),
                Bg.copy(alpha = 0.95f)))))
        Column(Modifier.align(Alignment.BottomStart).padding(m.m)) {
            SebKicker("Continue watching", m, color = Amber)
            Spacer(Modifier.height(m.xs))
            SebFitText(hero.title, m.display, color = TextMain,
                fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(m.xs))
            SebFitText(hero.meta, m.label, color = TextMuted)
            Spacer(Modifier.height(m.m))
            Row(Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically) {
                // Resume: takes the remaining width.
                Box(Modifier.weight(1f).height(m.buttonH)
                    .clip(RoundedCornerShape(m.rS))
                    .background(Amber)
                    .clickable(onClick = onResume),
                    contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.PlayArrow, null,
                            tint = Color.Black,
                            modifier = Modifier.size(m.buttonH / 2))
                        Spacer(Modifier.size(m.xs))
                        SebFitText("Resume", m.section,
                            color = Color.Black,
                            fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.size(m.s))
                // Info: a FIXED width, so the pair is symmetric
                // at every screen size (not weight-based).
                Box(Modifier.size(width = m.infoW, height = m.buttonH)
                    .clip(RoundedCornerShape(m.rS))
                    .background(Card)
                    .clickable(onClick = onInfo),
                    contentAlignment = Alignment.Center) {
                    SebFitText("Info", m.section, color = TextMain,
                        fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun UpNextCard(item: SebItem, m: SebMetrics, cell: Modifier, artRev: Int = 0,
                       onOpen: () -> Unit) {
    Column(cell.clickable(onClick = onOpen)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(m.rM))
            .background(Card)) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            Art(item.art ?: rememberSebArt(ctx, item.type, item.title, item.year, revision = artRev),
                Modifier.fillMaxSize())
            SebProgress(item.fraction, m,
                Modifier.align(Alignment.BottomCenter))
        }
        Spacer(Modifier.height(m.xs))
        SebFitText(item.title, m.label, color = TextMain)
    }
}

@Composable
private fun RecentRow(item: SebItem, m: SebMetrics, artRev: Int = 0,
                      onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(m.rowH)
        .clip(RoundedCornerShape(m.rS))
        .clickable(onClick = onOpen)
        .padding(horizontal = m.s),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(m.rowThumb)
            .clip(RoundedCornerShape(m.rS))
            .background(Card)) {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            Art(item.art ?: rememberSebArt(ctx, item.type, item.title, item.year, revision = artRev),
                Modifier.fillMaxSize()) }
        Spacer(Modifier.size(m.s))
        Column(Modifier.weight(1f)) {
            SebFitText(item.title, m.body, color = TextMain,
                fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(m.xs))
            SebFitText(item.meta, m.caption, color = TextMuted)
        }
        Spacer(Modifier.size(m.s))
        SebFitText(item.state, m.label,
            color = if (item.fraction > 0f) Amber else TextMuted,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End)
    }
}

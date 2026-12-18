package com.ksra.sebplayer

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight

/**
 * One-shot deep-link hand-offs for the two modes whose screens own
 * their selection state internally and take no initial-item
 * parameter (PhotosShell.selected/page, ArcadeScreen.game) — the
 * same pattern as BooksOpenRequest. Search sets the request and
 * routes to the mode; the mode peeks once its data is ready, opens
 * that exact item and clears. Peek (not consume) so a not-yet-
 * loaded library does not eat the request; a request older than
 * [EXPIRY_MS] is dead, so a denied-permission detour can never
 * make a stale tap fire minutes later on a manual visit.
 */
object PhotosOpenRequest {
    const val EXPIRY_MS = 60_000L
    @Volatile private var pendingId: Long? = null
    @Volatile private var requestedAt: Long = 0L
    fun request(id: Long, now: Long = System.currentTimeMillis()) {
        pendingId = id; requestedAt = now
    }
    fun peek(now: Long = System.currentTimeMillis()): Long? =
        pendingId?.takeIf { now - requestedAt in 0..EXPIRY_MS }
    fun clear() { pendingId = null }
}

/** Arcade twin of [PhotosOpenRequest]; carries the GameInfo.key. */
object ArcadeOpenRequest {
    const val EXPIRY_MS = 60_000L
    @Volatile private var pendingKey: String? = null
    @Volatile private var requestedAt: Long = 0L
    fun request(key: String, now: Long = System.currentTimeMillis()) {
        pendingKey = key; requestedAt = now
    }
    fun peek(now: Long = System.currentTimeMillis()): String? =
        pendingKey?.takeIf { now - requestedAt in 0..EXPIRY_MS }
    fun clear() { pendingKey = null }
}

/**
 * NEW search — the only search. It lives inside the new UI and
 * never routes to the old home (Shehab 2026-12-16: "Search opens
 * old home, delete old home route, new search only").
 * Searches the real library by clean title; tap opens the item.
 */
@Composable
fun SebSearchScreen(
    ctx: Context,
    videos: List<VideoItem>,
    documents: List<DocItem>,
    motion: SebMotion,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onOpenExisting: (String) -> Unit,
    initialQuery: String = "",
    // Deep links, forwarded to UnifiedSearch. Optional: when the
    // host omits one, that row falls back to opening the mode home
    // through onOpenExisting, exactly as before.
    onOpenBook: ((BookItem) -> Unit)? = null,
    onOpenSong: ((Song, List<Song>) -> Unit)? = null,
    onOpenPhoto: ((PhotoItem) -> Unit)? = null,
    onOpenGame: ((String) -> Unit)? = null,
) {
    val m = rememberSebMetrics()
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    BackHandler { onBack() }
    val q = query.trim()
    Column(
        Modifier.fillMaxSize().background(Bg)
            .statusBarsPadding().navigationBarsPadding().imePadding()
            .padding(horizontal = m.m),
    ) {
        Spacer(Modifier.height(m.s))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(m.touch).clip(RoundedCornerShape(m.rS))
                    .background(Card)
                    .border(m.hairline, GoldBorder, RoundedCornerShape(m.rS))
                    .sebPress(motion, onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, Settings.tr("Back", "رجوع"),
                    tint = TextMain, modifier = Modifier.size(m.dp(22f)))
            }
            Spacer(Modifier.width(m.s))
            Row(
                Modifier.weight(1f).height(m.touch)
                    .clip(RoundedCornerShape(m.dp(999f)))
                    .background(Card)
                    .border(m.hairline, GoldBorder,
                        RoundedCornerShape(m.dp(999f)))
                    .padding(horizontal = m.m),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Search, null, tint = Amber,
                    modifier = Modifier.size(m.dp(20f)))
                Spacer(Modifier.width(m.s))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) SebFitText(
                        Settings.tr("Search SeB", "دوّر في SeB"), m.body, color = TextMuted,
                        maxLines = 1)
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = TextMain,
                            fontSize = m.body),
                        cursorBrush = SolidColor(Amber),
                        modifier = Modifier.fillMaxWidth()
                            .focusRequester(focus),
                    )
                }
                if (query.isNotEmpty()) Box(
                    Modifier.size(m.dp(40f))
                        .clip(RoundedCornerShape(m.dp(999f)))
                        .sebPress(motion) { query = "" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.Close, Settings.tr("Clear", "امسح"), tint = TextMuted,
                        modifier = Modifier.size(m.dp(18f)))
                }
            }
        }
        Spacer(Modifier.height(m.m))
        if (q.isBlank()) {
            SebFitText(
                Settings.tr(
                    "Films, books, songs, documents, games, settings — " +
                        "all in the new SeB.",
                    "أفلام وكتب وأغاني ومستندات وألعاب وإعدادات — " +
                        "كله في SeB الجديد."),
                m.caption, color = TextMuted)
        } else {
            UnifiedSearch(q, videos, documents,
                onPlayVideo = { v -> onOpen(v.uri.toString()) },
                onMusic = { onOpenExisting("music") },
                onBooks = { onOpenExisting("books") },
                onArcade = { onOpenExisting("arcade") },
                onSettings = { tab ->
                    onOpenExisting("settings:" + tab) },
                onPhotos = { onOpenExisting("photos") },
                onOpenBook = onOpenBook,
                onOpenSong = onOpenSong,
                onOpenPhoto = onOpenPhoto,
                onOpenGame = onOpenGame)
        }
        Spacer(Modifier.height(m.m))
    }
}

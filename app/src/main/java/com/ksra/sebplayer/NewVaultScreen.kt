package com.ksra.sebplayer

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp

private val SebMetrics.vaultTileH: Dp get() = dp(96f)

/** One hidden file in the vault. */
data class SebVaultItem(
    val id: String,
    val name: String,
    val meta: String,          // "3.4 MB · PDF"
    val thumb: androidx.compose.ui.graphics.ImageBitmap? = null,
    val folder: String = "",
    val mime: String = "",
)

/**
 * VAULT — new look only.
 *
 * Existing Vault behaviour is NOT touched or reimplemented here.
 * Files are hidden/plaintext, never call them encrypted.
 *
 * Two states: locked (a sheet with the PIN pad) and unlocked
 * (header, add, search, grid of tiles).
 */
@Composable
fun NewVaultScreen(
    locked: Boolean,
    items: List<SebVaultItem>,
    pin: String,
    pinError: String?,
    busy: Boolean,
    motion: SebMotion,
    onBack: () -> Unit,
    onPin: (String) -> Unit,
    onSubmitPin: () -> Unit,
    onFingerprint: (() -> Unit)?,
    onAdd: () -> Unit,
    onSearch: () -> Unit,
    onOpen: (SebVaultItem) -> Unit,
    onLock: () -> Unit,
    // Wired host extras: old VaultScreen still owns create/change
    // PIN + decoy setup (reached via onMenu), row actions, search
    // filtering and operation status. Defaults keep preview use.
    onMenu: (() -> Unit)? = null,
    onMore: ((SebVaultItem) -> Unit)? = null,
    status: String? = null,
    loading: Boolean = false,
    query: String = "",
    onQuery: (String) -> Unit = {},
    folders: List<String> = emptyList(),
    selectedFolder: String? = null,
    onFolder: (String?) -> Unit = {},
    // Any real interaction (scroll/query/folder) resets the
    // host's idle auto-lock clock.
    onInteract: () -> Unit = {},
) {
    var searchOpen by remember { mutableStateOf(false) }
    LaunchedEffect(locked) { if (locked) searchOpen = false }
    val m = rememberSebMetrics()
    if (locked) {
        // Locked: the sheet sits over a dimmed vault, so you always
        // see what you are unlocking.
        Box(Modifier.fillMaxSize().background(Bg)) {
            Box(Modifier.fillMaxSize().background(
                Bg.copy(alpha = 0.72f)))
            Box(Modifier.align(Alignment.BottomCenter)) {
                UsersPinSheet(
                    userName = "the Vault",
                    pin = pin,
                    error = pinError,
                    subtitle = "No recovery if you forget " +
                        "your PIN — not even SeB Player can " +
                        "open the Vault.",
                    hint = "Hidden, not encrypted. Your PIN " +
                        "always works; fingerprint is only a " +
                        "shortcut if you turned it on.",
                    busy = busy,
                    motion = motion,
                    onPin = onPin,
                    onSubmit = onSubmitPin,
                    onFingerprint = onFingerprint,
                    onCancel = onBack)
            }
        }
        return
    }

    Column(Modifier.fillMaxSize().background(Bg)
        .statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = m.m)
            .heightIn(min = m.touch)
            .padding(vertical = m.s),
            verticalAlignment = Alignment.CenterVertically) {
            SebBubble(m, onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back",
                    tint = TextMain, modifier = Modifier.size(m.touch / 2))
            }
            Spacer(Modifier.size(m.s))
            // Title column flexes between four 48dp+ bubbles;
            // the subtitle must be short enough to fit that
            // remaining width at 360dp. The long version
            // ("Locks when you leave · hidden, not encrypted")
            // clipped mid-word in the trial screenshot — the
            // auto-lock half lives on the eyebrow line below.
            Column(Modifier.weight(1f).padding(end = m.s)) {
                SebFitText("Vault", m.title, color = TextMain,
                    fontWeight = FontWeight.Bold)
                SebFitText("Hidden, not encrypted", m.caption,
                    color = TextMuted, maxLines = 2)
            }
            SebBubble(m, onClick = { onInteract(); searchOpen = !searchOpen; if (!searchOpen) onQuery(""); onSearch() }) {
                Icon(Icons.Filled.Search, "Search",
                    tint = TextMain, modifier = Modifier.size(m.touch / 2))
            }
            Spacer(Modifier.size(m.s))
            SebBubble(m, onClick = onLock) {
                Icon(Icons.Filled.Lock, "Lock",
                    tint = Amber, modifier = Modifier.size(m.touch / 2))
            }
            if (onMenu != null) {
                Spacer(Modifier.size(m.s))
                SebBubble(m, onClick = onMenu) {
                    Icon(Icons.Filled.MoreVert, "Vault menu",
                        tint = TextMain,
                        modifier = Modifier.size(m.touch / 2))
                }
            }
        }
        if (searchOpen) {
            Row(Modifier.fillMaxWidth().padding(horizontal = m.m)
                .height(m.buttonH).clip(RoundedCornerShape(m.rS))
                .background(Card).padding(horizontal = m.m),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Search, null, tint = TextMuted,
                    modifier = Modifier.size(m.touch / 2))
                Spacer(Modifier.size(m.s))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) SebFitText(
                        "Search the Vault", m.body, color = TextMuted)
                    BasicTextField(query, { onInteract(); onQuery(it) },
                        singleLine = true,
                        textStyle = TextStyle(color = TextMain,
                            fontSize = m.body),
                        cursorBrush = SolidColor(Amber),
                        modifier = Modifier.fillMaxWidth())
                }
            }
            Spacer(Modifier.height(m.s))
        }
        if (status != null || busy) {
            Row(Modifier.fillMaxWidth().padding(horizontal = m.m)
                .clip(RoundedCornerShape(m.rS)).background(Card)
                .padding(m.m),
                verticalAlignment = Alignment.CenterVertically) {
                if (busy) {
                    SebLoading(size = m.touch / 2)
                    Spacer(Modifier.size(m.s))
                }
                SebFitText(status ?: "Working…", m.label,
                    color = TextMain, maxLines = 3,
                    modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(m.s))
        }

        // Eyebrow: padded to the same margin as everything
        // else and allowed to wrap. Bare SebKicker here had
        // zero horizontal padding and single-line clipping,
        // so both edges were cut off in the trial screenshot.
        SebFitText(
            "HIDDEN ON THIS PHONE ONLY · AUTO-LOCKS ON LEAVE",
            m.micro, color = TextMuted,
            fontWeight = FontWeight.Medium,
            letterSpacing = m.kicker, maxLines = 2,
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = m.m))
        Spacer(Modifier.height(m.m))
        if (folders.isNotEmpty() || selectedFolder != null) {
            LazyRow(Modifier.fillMaxWidth()
                .padding(horizontal = m.m),
                horizontalArrangement = Arrangement.spacedBy(m.s)) {
                item(key = "folder-all") {
                    SebPill("All", m, selectedFolder == null) {
                        onInteract(); onFolder(null) }
                }
                item(key = "folder-unfiled") {
                    SebPill("Unfiled", m, selectedFolder == "") {
                        onInteract(); onFolder("") }
                }
                items(folders, key = { "folder-$it" }) { f ->
                    SebPill(f, m, selectedFolder == f) {
                        onInteract(); onFolder(f) }
                }
            }
            Spacer(Modifier.height(m.s))
        }

        if (loading && items.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment =
                Alignment.Center) { SebLoading(size = m.touch) }
        } else if (items.isEmpty() &&
            (query.isNotBlank() || selectedFolder != null)) {
            Box(Modifier.fillMaxSize().padding(m.l),
                contentAlignment = Alignment.Center) {
                Column(horizontalAlignment =
                    Alignment.CenterHorizontally) {
                    SebFitText(
                        if (query.isNotBlank())
                            "Nothing in the Vault matches \"$query\""
                        else "Nothing in this folder yet",
                        m.section, color = TextMain,
                        fontWeight = FontWeight.SemiBold, maxLines = 3,
                        textAlign = TextAlign.Center)
                    Spacer(Modifier.height(m.m))
                    Box(Modifier.height(m.buttonH)
                        .clip(RoundedCornerShape(m.rS))
                        .background(Card)
                        .sebPress(motion) {
                            onInteract(); onQuery(""); onFolder(null) }
                        .padding(horizontal = m.l),
                        contentAlignment = Alignment.Center) {
                        SebFitText("Clear filters", m.section,
                            color = TextMain,
                            fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        } else if (items.isEmpty()) {
            // Balanced empty state: icon medallion, honest
            // wording, one prominent full-width Add, and the
            // auto-lock note — centred as one block instead of
            // three small lines floating in a huge void.
            Box(Modifier.fillMaxSize().padding(horizontal = m.l),
                contentAlignment = Alignment.Center) {
                Column(Modifier.fillMaxWidth(),
                    horizontalAlignment =
                        Alignment.CenterHorizontally) {
                    Box(Modifier.size(m.dp(84f)).clip(CircleShape)
                        .background(Amber.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Lock, null, tint = Amber,
                            modifier = Modifier.size(m.dp(38f)))
                    }
                    Spacer(Modifier.height(m.l))
                    SebFitText("Nothing in the Vault yet", m.section,
                        color = TextMain, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(m.s))
                    SebFitText("Files you add are hidden (not " +
                        "encrypted) from the rest of the phone. " +
                        "They stay on this phone only.", m.label,
                        color = TextMuted, maxLines = 3,
                        textAlign = TextAlign.Center)
                    Spacer(Modifier.height(m.l))
                    Row(Modifier.fillMaxWidth()
                        .height(m.buttonH + m.s)
                        .clip(RoundedCornerShape(m.rM))
                        .background(Amber)
                        .sebPress(motion, onAdd),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment =
                            Alignment.CenterVertically) {
                        Icon(Icons.Filled.Add, null,
                            tint = Color.Black,
                            modifier = Modifier.size(m.dp(22f)))
                        Spacer(Modifier.size(m.s))
                        SebFitText("Add a file", m.section,
                            color = Color.Black,
                            fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(m.m))
                    SebFitText("Locks when you leave · " +
                        "fingerprint or PIN to open", m.caption,
                        color = TextMuted, maxLines = 2,
                        textAlign = TextAlign.Center)
                }
            }
        } else {
            val listState = rememberLazyListState()
            LaunchedEffect(listState) {
                snapshotFlow {
                    listState.firstVisibleItemIndex to
                        listState.firstVisibleItemScrollOffset
                }.collect { onInteract() }
            }
            LazyColumn(state = listState,
                modifier = Modifier.fillMaxSize()
                    .padding(horizontal = m.m),
                // Breathing room between Add and the tiles:
                // the trial screenshot read as one crowded
                // stack glued under the eyebrow line.
                verticalArrangement = Arrangement.spacedBy(m.m),
                contentPadding = PaddingValues(
                    top = m.s, bottom = m.l)) {
                item(key = "vault-add") {
                    Row(Modifier.fillMaxWidth()
                        .height(m.buttonH + m.s)
                        .clip(RoundedCornerShape(m.rM))
                        .background(Amber).sebPress(motion, onAdd),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment =
                            Alignment.CenterVertically) {
                        Icon(Icons.Filled.Add, null,
                            tint = Color.Black,
                            modifier = Modifier.size(m.dp(22f)))
                        Spacer(Modifier.size(m.s))
                        SebFitText("Add a file", m.section,
                            color = Color.Black,
                            fontWeight = FontWeight.SemiBold)
                    }
                }
                items(items, key = { it.id }) { v ->
                    SebStagger(items.indexOf(v), motion) {
                        VaultTile(v, m, motion, onMore?.let { more -> { more(v) } }) { onOpen(v) }
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultTile(v: SebVaultItem, m: SebMetrics, motion: SebMotion,
                      onMore: (() -> Unit)? = null,
                      onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(m.vaultTileH)
        .clip(RoundedCornerShape(m.rM))
        .background(Card)
        .sebPress(motion, onOpen)
        .padding(m.m),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(m.rowThumb)
            .clip(RoundedCornerShape(m.rS))
            .background(Bg),
            contentAlignment = Alignment.Center) {
            if (v.thumb != null)
                Art(v.thumb, Modifier.fillMaxSize())
            else Icon(
                when {
                    v.mime.startsWith("video/") ->
                        Icons.Filled.Movie
                    v.mime.startsWith("audio/") ->
                        Icons.Filled.MusicNote
                    v.mime.startsWith("image/") ->
                        Icons.Filled.Image
                    else -> Icons.Filled.Description
                }, null, tint = Amber,
                modifier = Modifier.size(m.touch / 2))
        }
        Spacer(Modifier.size(m.m))
        Column(Modifier.weight(1f).padding(end = m.s)) {
            SebFitText(v.name, m.body, color = TextMain,
                fontWeight = FontWeight.SemiBold, maxLines = 2)
            Spacer(Modifier.height(m.xs))
            SebFitText(v.meta, m.caption, color = TextMuted,
                maxLines = 2)
            if (v.folder.isNotBlank()) {
                Spacer(Modifier.height(m.xs))
                SebFitText(v.folder, m.caption, color = Amber)
            }
        }
        if (onMore != null) {
            SebBubble(m, onClick = onMore) {
                Icon(Icons.Filled.MoreVert, "File actions",
                    tint = TextMain, modifier = Modifier.size(m.touch / 2))
            }
        }
    }
}

package com.ksra.sebplayer

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Music headers + fixed chip sets (2026-12-18 IA: bottom nav
 * Home / Search / Your Library, original SeB dark-amber style —
 * layout inspiration only, no copied branding).
 *
 * Chips are FIXED rows that always fit 360dp: Home gets
 * Music/Playlists/Songs/Podcasts pages in one row; Your Library wraps
 * All/Playlists/Artists/Albums/Liked/Downloads over two rows.
 * Nothing scrolls sideways, ever (Shehab's standing order).
 */
val SebMusicHomeChips = listOf("Music", "Playlists", "Songs", "Podcasts")
val SebMusicLibraryChips = listOf(
    "All", "Playlists", "Artists", "Albums", "Liked", "Downloads")

/** Centred title header (Search): home + menu circles in the top
 *  corners, title below them, muted subtitle under it. */
@Composable
fun MusicReferenceHeader(
    title: String,
    subtitle: String?,
    onHome: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
    menuIcon: androidx.compose.ui.graphics.vector.ImageVector =
        Icons.Outlined.Menu,
    menuLabel: String? = null,
    horizontalPadding: androidx.compose.ui.unit.Dp = 16.dp,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = horizontalPadding)
            .padding(top = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            SebCircleButton(Icons.Outlined.Home,
                Settings.tr("Home", "الهوم"), onHome, size = 42)
            SebCircleButton(menuIcon,
                menuLabel ?: Settings.tr("Menu", "القائمة"), onMenu, size = 42)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = sebModeLabel(title),
            color = TextMain, fontSize = 25.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = subtitle,
                color = TextMuted, fontSize = 12.5.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * Home header (Ember direction): avatar + time-of-day greeting +
 * profile name on the start side, app-home and menu circles on
 * the end side. One row, nothing overlaid, name ellipsises at
 * 360dp / large font scale / RTL.
 */
@Composable
fun MusicHomeHeader(
    userName: String,
    onHome: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hour = remember {
        java.util.Calendar.getInstance()
            .get(java.util.Calendar.HOUR_OF_DAY) }
    val greeting = when (hour) {
        in 5..11 -> Settings.tr("Good morning", "صباح الخير")
        in 12..16 -> Settings.tr("Good afternoon", "نهارك سعيد")
        in 17..21 -> Settings.tr("Good evening", "مساء الخير")
        else -> Settings.tr("Good night", "ليلة سعيدة")
    }
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .padding(top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Real profile photo when set; amber initial otherwise.
        val avatarBmp = remember(Profile.activeId) {
            Avatar.load(Profile.avatarFile()) }
        Box(
            Modifier.size(42.dp).clip(CircleShape).background(Amber)
                .sebModePress(onMenu),
            contentAlignment = Alignment.Center,
        ) {
            if (avatarBmp != null) {
                androidx.compose.foundation.Image(
                    bitmap = avatarBmp.asImageBitmap(),
                    contentDescription = userName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize())
            } else Text(
                text = userName.trim().firstOrNull()
                    ?.uppercase() ?: "S",
                color = SebSpec.OnAccent, fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(greeting, color = Amber, fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Text(
                text = userName.ifBlank {
                    Settings.tr("Made for tonight", "معمولة لليلتك") },
                color = TextMain, fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        SebCircleButton(Icons.Outlined.Home,
            Settings.tr("Home", "الهوم"), onHome, size = 42)
        Spacer(Modifier.width(8.dp))
        SebCircleButton(Icons.Outlined.Menu,
            Settings.tr("Menu", "القائمة"), onMenu, size = 42)
    }
}

/**
 * Your Library header (Solstice direction): large start-aligned
 * title, quiet counts under it, search + menu circles on the end
 * side. The search circle opens in-library search; the bottom
 * Search destination is the global one.
 */
@Composable
fun MusicLibraryHeader(
    subtitle: String?,
    onHome: () -> Unit,
    onMenu: () -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .padding(top = 12.dp, bottom = 2.dp),
    ) {
        Row(Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically) {
            SebCircleButton(Icons.Outlined.Home,
                Settings.tr("Home", "الهوم"), onHome, size = 42)
            Spacer(Modifier.weight(1f))
            SebCircleButton(Icons.Outlined.Search,
                Settings.tr("Search your library", "ابحث في مكتبتك"),
                onSearch, size = 42)
            Spacer(Modifier.width(8.dp))
            SebCircleButton(Icons.Outlined.Menu,
                Settings.tr("Menu", "القائمة"), onMenu, size = 42)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = Settings.tr("Your library", "مكتبتك"),
            color = TextMain, fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = subtitle,
                color = TextMuted, fontSize = 12.5.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

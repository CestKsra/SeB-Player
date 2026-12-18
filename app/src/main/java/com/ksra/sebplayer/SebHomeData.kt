package com.ksra.sebplayer

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Every mode, one enum. The home grid uses Films/Music/Books/Files;
 * the Films bottom bar (spec: the only mode navigation) carries
 * Home/Films/Series/Discovery/Music/Downloads. Books and Files stay
 * reachable from home and are not in that bar.
 */
enum class SebMode(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Outlined.Home),
    FILMS("Films", Icons.Outlined.Movie),
    SERIES("Series", Icons.Outlined.Tv),
    DISCOVERY("Discovery", Icons.Outlined.Explore),
    MUSIC("Music", Icons.Outlined.MusicNote),
    DOWNLOADS("Downloads", Icons.Outlined.CloudDownload),
    BOOKS("Books", Icons.Outlined.MenuBook),
    FILES("Files", Icons.Outlined.FolderOpen),
    PHOTOS("Photos", Icons.Outlined.PhotoLibrary),
    LIBRARY("Library", Icons.Outlined.GridView),
}

/** Anything shown as a card or a row. */
data class SebItem(
    val id: String,
    val title: String,
    val meta: String = "",
    /** Right-hand state: "23%", "page 42 of 180", "Not started". */
    val state: String = "",
    /** 0f..1f; 0 hides the progress bar. */
    val fraction: Float = 0f,
    val art: ImageBitmap? = null,
    /** Poster cache key: "movie" or "tv". */
    val type: String = "movie",
    /** Poster cache key. Null means "look up without a year". */
    val year: Int? = null,
)

data class SebResume(
    val title: String,
    val meta: String,
    val fraction: Float,
    val art: ImageBitmap? = null,
    /** Stable library id (uri), never the title: duplicates exist. */
    val id: String = title,
    val type: String = "movie",
    val year: Int? = null,
    val mode: SebMode = SebMode.FILMS,
)

/** One of the four cards on the approved home (mode_picker.png). */
data class SebModeCard(
    val mode: SebMode,
    val name: String,
    /** A TRUE count: "12 in progress", "3 playlists", "page 42 of 180". */
    val count: String,
    /** Real content art for the dim card background (poster / album /
     *  book cover / document image). Null = plain dim surface, never
     *  a stock/fake image. */
    val art: ImageBitmap? = null,
)

data class SebHomeData(
    val initial: String,
    val avatar: ImageBitmap? = null,
    val resume: SebResume? = null,
    val continueItems: List<SebResume> = emptyList(),
    /** "آخر مشاهدة أمس" on the Films hero. Null when nothing has played. */
    val lastWatched: String? = null,
    /** How many films are resumable; the Films rail's trailing line. */
    val inProgress: Int = 0,
    /** Always five: Films, Music, Books, Files grid + centre Photos. */
    val modes: List<SebModeCard> = emptyList(),
    /** Real recently-added films/series for the lower home rail. */
    val recent: List<SebItem> = emptyList(),
    /** Honest library totals shown under the rail. */
    val stats: List<Pair<String, String>> = emptyList(),
    /** Latest real photo for the centre Photos circle; null = icon. */
    val photosArt: ImageBitmap? = null,
)

data class SebModeData(
    val hero: SebItem? = null,
    val upNext: List<SebItem> = emptyList(),
    val recent: List<SebItem> = emptyList(),
)

// ---- retired by the mode_picker home; kept so nothing else breaks ----

data class SebTile(val title: String, val fraction: Float,
                   val art: ImageBitmap? = null,
                   /** Stable library id (uri), never the title. */
                   val id: String = title,
                   val type: String = "movie",
                   val year: Int? = null)

data class SebFilms(val inProgress: Int,
                    val tiles: List<SebTile>)

data class SebSmall(val mode: SebMode, val name: String,
                    val state: String, val art: ImageBitmap? = null)

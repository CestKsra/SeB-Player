package com.ksra.sebplayer

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import java.io.File
import java.text.NumberFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * The Music mode as one screen: Home / Search / Your Library
 * destinations, the now-playing banner above the bar, and the
 * drawer on the right (IA 2026-12-18).
 *
 * Destination state lives here so switching never leaves the
 * music screen (and playback) behind. Home and Your Library are
 * distinct screens inside MusicScreen (greeting+shelves vs the
 * library views); Search folds the old Discovery free sources
 * in as a clearly labelled section under grouped local results.
 * Your Library is THIS mode's own library — never the Films
 * library, and it must never route there.
 */
@Composable
fun MusicShell(
    onHome: () -> Unit,
    modifier: Modifier = Modifier,
    /** Existing app destinations (storage/settings/profiles/about),
     *  same convention as NewHomeHost's onOpenExisting. */
    onOpenExisting: (String) -> Unit = {},
) {
    val ctx = LocalContext.current
    // "Home" | "Search" | "Library" — one destination each,
    // no duplicate Music/Library landing on the same screen.
    var destination by remember { mutableStateOf("Home") }
    var drawer by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var trackInfo by remember { mutableStateOf<Song?>(null) }
    var songs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var pendingDownload by remember { mutableStateOf<Song?>(null) }
    // One-shot requests into MusicScreen (drawer rows, banner tap):
    // action name + tick so repeats still fire.
    var screenRequest by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var quality by remember { mutableStateOf(MusicStore.qualityLabel(ctx)) }
    // Last Library tab the user was on; the bottom Library item
    // returns there instead of always resetting to Songs, and the
    // highlight always matches the tab on screen (panel 1 F1).
    var libraryTab by remember { mutableStateOf("Songs") }
    var storageOpen by remember { mutableStateOf(false) }
    var playlistRequest by remember { mutableStateOf<Song?>(null) }
    var sleepNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Drawer numbers are read off the main thread in the effect
    // below; they used to be file-listing calls inside composition.
    var downloadsCount by remember { mutableStateOf("0") }
    var storageSize by remember { mutableStateOf("") }
    fun request(action: String) {
        // Highlight follows the tab MusicScreen reports back via
        // onTabChanged; forcing MUSIC here made Library content
        // sit under a Music highlight.
        screenRequest = action to ((screenRequest?.second ?: 0) + 1)
    }
    // Bottom-bar selection. Home and Library both stay inside
    // MusicScreen (different tabs, different screens); Search
    // slides over it. None of them touches Films.
    fun select(next: String) {
        when (next) {
            "Library" -> {
                destination = "Library"
                screenRequest = "tab:$libraryTab" to
                    ((screenRequest?.second ?: 0) + 1)
            }
            "Home" -> { destination = "Home"; request("home") }
            else -> destination = next
        }
    }
    // Sleep label ticks live while the drawer is open instead of
    // freezing at whatever it said when composed (panel 3 F11).
    LaunchedEffect(drawer, MusicPlayer.sleepEndsAt) {
        while (drawer && MusicPlayer.sleepEndsAt > 0L) {
            sleepNowMs = System.currentTimeMillis()
            delay(1000)
        }
    }

    // Discovery reads the same library the music screen scans. The scan
    // is cached by the OS; doing it here keeps the two screens in step
    // without threading a song list through the existing MusicScreen.
    // Re-scan when the drawer opens so its Local files count is real
    // after downloads, and never scan-crash without audio permission
    // (the music screen owns the permission ask).
    LaunchedEffect(drawer) {
        songs = withContext(Dispatchers.IO) {
            runCatching { scanSongs(ctx) }.getOrDefault(emptyList())
        }
        quality = MusicStore.qualityLabel(ctx)
        downloadsCount = withContext(Dispatchers.IO) {
            "${MusicStore.downloadCount(ctx)}" }
        storageSize = withContext(Dispatchers.IO) {
            MusicStore.librarySizeLabel(ctx) }
    }

    // Back from Search/Library returns to Home (registered
    // before the drawer's handler so an open drawer still wins).
    BackHandler(enabled = destination == "Search") {
        destination = "Home" }
    BackHandler(enabled = destination == "Library") {
        select("Home") }
    BackHandler(enabled = drawer) { drawer = false }
    BackHandler(enabled = settingsOpen) { settingsOpen = false }
    BackHandler(enabled = trackInfo != null) { trackInfo = null }
    Box(modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
              // MusicScreen stays composed under Search:
              // disposing it on every switch reset tab, search,
              // scroll and the expanded player and re-scanned.
              // Search slides over it and back; the banner
              // and bar below stay put either way.
              MusicScreen(
                  onBack = onHome,
                  onHome = onHome,
                  onMenu = { drawer = true },
                  onOpenTrackInfo = { trackInfo = it },
                  downloadRequest = pendingDownload,
                  onDownloadHandled = { pendingDownload = null },
                  screenRequest = screenRequest,
                  overlayOpen = drawer || settingsOpen ||
                      trackInfo != null || storageOpen,
                  playlistRequest = playlistRequest,
                  onPlaylistHandled = { playlistRequest = null },
                  onTabChanged = { tab ->
                      // Highlight follows the screen actually
                      // shown; Search overlay keeps its own.
                      if (destination != "Search") {
                          destination = if (tab == "Home") "Home"
                              else "Library"
                          if (tab in listOf("Songs", "Albums",
                                  "Artists", "Playlists",
                                  "Downloads"))
                              libraryTab = tab
                      }
                  },
              )
              // Fully qualified: inside Box-in-Column the bare name
              // is ambiguous with ColumnScope.AnimatedVisibility.
              androidx.compose.animation.AnimatedVisibility(
                  visible = destination == "Search",
                  enter = slideInHorizontally(
                      tween(Motion.ms(280))) { it / 6 } +
                      fadeIn(tween(Motion.ms(200))),
                  exit = slideOutHorizontally(
                      tween(Motion.ms(220))) { it / 6 } +
                      fadeOut(tween(Motion.ms(160))),
              ) {
                  Box(Modifier.fillMaxSize().background(Bg)
                      // Consume touches so empty Search areas
                      // never tap through to the music list.
                      .clickable(
                          interactionSource = remember {
                              MutableInteractionSource() },
                          indication = null, onClick = {})) {
                      MusicDiscoveryScreen(
                          songs = songs,
                          onPlay = { song, queue ->
                              MusicPlayer.play(ctx, song, queue,
                                  source = "Discovery")
                              MusicService.start(ctx)
                          },
                          onDownload = { song ->
                              // Same download sheet the library
                              // uses, URI pre-filled.
                              pendingDownload = song
                              destination = "Library"
                          },
                          onHome = onHome,
                          onMenu = { drawer = true },
                      )
                  }
              }
            }
            // Mini banner AND bottom bar hide under the expanded
            // player: reference panel 4 has no bottom bar, and
            // stacking either beneath it breaks the panel.
            androidx.compose.animation.AnimatedVisibility(
                visible = !MusicMorph.expanded,
                enter = slideInVertically(tween(Motion.ms(240))) { it } +
                    fadeIn(tween(Motion.ms(180))),
                exit = slideOutVertically(tween(Motion.ms(200))) { it } +
                    fadeOut(tween(Motion.ms(140))),
            ) {
                Column {
                    MusicBanner(onOpen = { request("expand") })
                    // Home / Search / Your Library. Labels are
                    // pre-translated (sebModeLabel passes unknown
                    // labels through unchanged).
                    SebModeBar(
                        items = listOf(
                            SebBarItem(
                                Settings.tr("Home", "الهوم"),
                                Icons.Outlined.Home),
                            SebBarItem(
                                Settings.tr("Search", "بحث"),
                                Icons.Outlined.Search),
                            SebBarItem(
                                Settings.tr(
                                    "Your Library", "مكتبتك"),
                                Icons.Outlined.LibraryMusic),
                        ),
                        selectedIndex = when (destination) {
                            "Search" -> 1
                            "Library" -> 2
                            else -> 0
                        },
                        onSelect = { index ->
                            select(listOf("Home", "Search",
                                "Library")[index])
                        },
                    )
                }
            }
        }

        MusicDrawer(
            open = drawer,
            onDismiss = { drawer = false },
            onLocalFiles = {
                drawer = false
                destination = "Library"
                screenRequest = "tab:Songs" to
                    ((screenRequest?.second ?: 0) + 1)
            },
            onDownloads = {
                // The drawer's Downloads row opens the Library's
                // Downloads tab itself (his downloaded songs), not
                // the add-from-link sheet.
                drawer = false
                destination = "Library"
                screenRequest = "downloads" to
                    ((screenRequest?.second ?: 0) + 1)
            },
            onStorage = { drawer = false; storageOpen = true },
            onSettings = { drawer = false; settingsOpen = true },
            onAudioQuality = {
                // Real stored preference, cycled in place.
                quality = when (quality) {
                    "Very high" -> "High"
                    "High" -> "Normal"
                    else -> "Very high"
                }
                MusicStore.setQualityLabel(ctx, quality)
            },
            onEqualizer = { drawer = false; request("sound") },
            onSleepTimer = { drawer = false; request("sleep") },
            onProfile = { drawer = false; onOpenExisting("profiles") },
            onAccount = { drawer = false; onOpenExisting("editprofile") },
            onAbout = { drawer = false; onOpenExisting("about") },
            localFilesCount = NumberFormat.getIntegerInstance()
                .format(songs.count { it.kind == "song" }),
            downloadsCount = NumberFormat.getIntegerInstance()
                .format(songs.count { it.kind == "song" && it.downloaded }),
            storageSize = storageSize,
            // Display translation only; stored value stays English.
            qualityLabel = when (quality) {
                "Very high" -> Settings.tr("Very high", "عالية جدًا")
                "High" -> Settings.tr("High", "عالية")
                else -> Settings.tr("Normal", "عادية")
            },
            sleepLabel = if (MusicPlayer.sleepEndsAt > sleepNowMs)
                // Ceiling of the real remainder: 15:00 set shows
                // 15, never 16 (panel 3 F11).
                (((MusicPlayer.sleepEndsAt - sleepNowMs) + 59_999)
                    / 60_000).toString() +
                    Settings.tr(" min", " دقيقة")
                else Settings.tr("Off", "مقفول"),
            userName = Profile.active.name,
        )

        if (settingsOpen) SebSettingsIndex(
            motion = rememberSebMotion(),
            versionLabel = "v" + appVersionLabel(ctx),
            onOpen = { section ->
                settingsOpen = false
                when (section) {
                    SebSettingsSection.USERS -> onOpenExisting("profiles")
                    SebSettingsSection.ABOUT -> onOpenExisting("about")
                    SebSettingsSection.STORAGE -> onOpenExisting("backup")
                    SebSettingsSection.APPEARANCE ->
                        onOpenExisting("settings:Appearance")
                    SebSettingsSection.PLAYBACK ->
                        onOpenExisting("settings:Playback")
                    SebSettingsSection.SUBTITLES ->
                        onOpenExisting("settings:Subtitles")
                    SebSettingsSection.DOWNLOADS ->
                        onOpenExisting("settings:Downloads")
                    SebSettingsSection.PRIVACY ->
                        onOpenExisting("settings:Privacy")
                }
            },
            onBack = { settingsOpen = false },
        )

        // Retained for the exit slide: clearing trackInfo used
        // to cut the page out with no animation at all.
        var lastTrack by remember { mutableStateOf<Song?>(null) }
        if (trackInfo != null) lastTrack = trackInfo
        androidx.compose.animation.AnimatedVisibility(
            visible = trackInfo != null,
            enter = slideInVertically(tween(Motion.ms(300))) { it / 8 } +
                fadeIn(tween(Motion.ms(200))),
            exit = slideOutVertically(tween(Motion.ms(240))) { it / 8 } +
                fadeOut(tween(Motion.ms(160))),
        ) {
          lastTrack?.let { song ->
            Box(Modifier.fillMaxSize().background(Bg)) {
            MusicTrackInfoScreen(
                song = song,
                onBack = { trackInfo = null },
                onPlay = {
                    MusicPlayer.play(ctx, song, listOf(song),
                        source = "Your library")
                    MusicService.start(ctx)
                    trackInfo = null
                },
                onAddToPlaylist = {
                    playlistRequest = song
                    trackInfo = null
                },
                onQueue = {
                    MusicPlayer.enqueueNext(song)
                    trackInfo = null
                },
                onDownload = {
                    // Same path the grid uses: open the download sheet
                    // with the song's URI already in it. Handled by
                    // MusicScreen through the request below.
                    pendingDownload = song
                    destination = "Library"
                    trackInfo = null
                },
                onShare = { MusicStore.share(ctx, song) },
            )
            }
          }
        }

        // Drawer Storage opens MUSIC storage (the value it shows),
        // not the Films/documents storage screen (panel 3 F8).
        if (storageOpen) {
            var musicBytes by remember { mutableLongStateOf(0L) }
            var musicFiles by remember { mutableLongStateOf(0L) }
            var podcastBytes by remember { mutableLongStateOf(0L) }
            LaunchedEffect(Unit) {
                withContext(Dispatchers.IO) {
                    fun dirBytes(dir: File): Pair<Long, Long> {
                        val files = dir.listFiles()?.filter { it.isFile }
                            ?: emptyList()
                        return files.sumOf { it.length() } to
                            files.size.toLong()
                    }
                    val (mb, mf) = dirBytes(File(ctx.filesDir,
                        "music_offline"))
                    musicBytes = mb; musicFiles = mf
                    podcastBytes = dirBytes(File(ctx.filesDir,
                        "podcasts")).first
                }
            }
            fun fmt(bytes: Long): String = when {
                bytes >= 1_000_000_000 ->
                    "%.1f GB".format(bytes / 1e9)
                bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1e6)
                bytes >= 1_000 -> "%.0f KB".format(bytes / 1e3)
                else -> "$bytes B"
            }
            Dialog(onDismissRequest = { storageOpen = false }) {
                Column(Modifier.fillMaxWidth()
                    .background(SebSpec.SurfaceHi,
                        RoundedCornerShape(22.dp))
                    .padding(20.dp)) {
                    Text(Settings.tr("Music storage",
                        "مساحة الموسيقى"), color = TextMain,
                        fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(14.dp))
                    listOf(
                        Settings.tr("Downloaded songs",
                            "الأغاني المنزلة") to
                            "${fmt(musicBytes)} · $musicFiles",
                        Settings.tr("Podcasts", "البودكاست") to
                            fmt(podcastBytes),
                        Settings.tr("Total", "الإجمالي") to
                            fmt(musicBytes + podcastBytes),
                    ).forEach { (label, value) ->
                        Row(Modifier.fillMaxWidth()
                            .padding(vertical = 7.dp)) {
                            Text(label, color = TextMuted,
                                fontSize = 14.sp,
                                modifier = Modifier.weight(1f))
                            Text(value, color = TextMain,
                                fontSize = 14.sp)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(Settings.tr(
                        "Delete downloads from the Downloads tab.",
                        "احذف المنزل من تبويب التنزيلات."),
                        color = TextMuted, fontSize = 12.5.sp)
                }
            }
        }
    }
}

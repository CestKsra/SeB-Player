package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Regression guards for the v2.5.6 black-screen player breakage.
 * These read the shipped sources so the dangerous calls cannot
 * silently return: window colorMode / preferredDisplayModeId /
 * Surface.setFrameRate in the player update path, and PixelCopy
 * rotation snapshots (black SurfaceView hole).
 */
class PlayerGuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        val f = candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name from ${File(".").absolutePath}")
        return f.readText()
    }

    @Test fun playerNeverTouchesDisplayModeOrColorMode() {
        val s = source("PlayerActivity.kt")
        assertFalse(s.contains(".colorMode ="))
        assertFalse(s.contains("preferredDisplayModeId"))
        assertFalse(s.contains(".setFrameRate("))
    }

    @Test fun hdrColorModeForbiddenEverywhere() {
        // v2.6.1: window color mode is a playback-crash suspect and
        // does not affect SurfaceView. Forbid it in ALL main sources.
        val roots = listOf(
            File("app/src/main/java/com/ksra/sebplayer"),
            File("src/main/java/com/ksra/sebplayer"),
            File("../app/src/main/java/com/ksra/sebplayer"))
        val dir = roots.firstOrNull { it.exists() }
            ?: error("main source dir not found")
        dir.walkTopDown().filter { it.extension == "kt" }.forEach { f ->
            val t = f.readText()
            assertFalse("${f.name} touches colorMode", t.contains(".colorMode ="))
            assertFalse("${f.name} uses COLOR_MODE", t.contains("COLOR_MODE_"))
            assertFalse("${f.name} uses HdrGuard", t.contains("HdrGuard"))
        }
        assertFalse(File(dir, "Hdr.kt").exists())
        val u = source("Updater.kt")
        assertFalse(u.contains("preferredDisplayModeId"))
    }

    @Test fun updaterVerifiesApkBeforeInstall() {
        val u = source("Updater.kt")
        assertTrue(u.contains("getPackageArchiveInfo"))
        assertTrue(u.contains("verifyApk"))
        assertTrue(u.contains("cleanupStale"))
        assertTrue(u.contains("cacheBust"))
    }

    @Test fun rotationOverlayNeverUsesPixelCopy() {
        // v2.6.7: PixelCopy is allowed ONLY for the explicit
        // screenshot-frame feature, never in the rotation overlay.
        val s = source("PlayerActivity.kt")
        val overlay = s.substringAfter("fun RotationOverlay(")
            .substringBefore("fun saveNow")
        assertFalse(overlay.contains("PixelCopy.request"))
        assertTrue(s.contains("Screenshot of the exact displayed frame"))
    }

    @Test fun seekUsesBackBufferAndKeyframeSnap() {
        val s = source("PlaybackService.kt")
        assertTrue(s.contains("setBackBuffer(20_000"))
        assertTrue(s.contains("SeekParameters.CLOSEST_SYNC"))
    }

    @Test fun videoStartCrashGuardsV261() {
        val svc = source("PlaybackService.kt")
        // Hardware-only normal path; FFmpeg native only on fallback.
        assertTrue(svc.contains("EXTENSION_RENDERER_MODE_OFF"))
        assertTrue(svc.contains("setTargetBufferBytes(24 * 1024 * 1024)"))
        assertTrue(svc.contains("CrashLog.install(this)"))
        val pl = source("PlayerActivity.kt")
        assertTrue(pl.contains("CrashLog.install(this)"))
        // No main-thread artwork/frame extraction at play time.
        assertTrue(pl.contains("withContext(Dispatchers.IO)")) // poster art off main thread
        assertFalse(pl.contains("1280, 720"))
    }

    @Test fun settingsSearchFindsHealthAndCrashShare() {
        val sc = source("Screens.kt")
        assertTrue(sc.contains("Health Check crash log diagnostics"))
        assertTrue(sc.contains("Show crash details"))
        assertTrue(sc.contains("Share crash log"))
        assertTrue(sc.contains("SelectionContainer"))
    }

    @Test fun homeBigCardsAndVaultExactRestore() {
        val m = source("MainActivity.kt")
        assertFalse(m.contains("Chip(Icons.Outlined.Download"))
        assertTrue(m.contains("Continue everywhere"))
        assertTrue(m.contains("More to continue"))
        assertTrue(m.contains("CONTINUE WATCHING"))
        val v = source("Vault.kt")
        assertFalse(v.contains("CreateDocument"))
        assertFalse(v.contains("exportLauncher"))
        assertTrue(v.contains("EXACT original place"))
        assertTrue(v.contains("kept in Vault"))
        assertTrue(v.contains("TRANSACTIONAL restore"))
        assertTrue(v.contains(".seb-restore-"))
        assertTrue(v.contains("recoverOrphansBlocking"))
        assertTrue(v.contains("vault-recovery"))
    }

    @Test fun servicesLazyAndSpotlightExact() {
        val sv = source("Services.kt")
        assertTrue(sv.contains("var showCast"))
        assertTrue(sv.contains("showChooser"))
        val cm = source("CoachMark.kt")
        assertTrue(cm.contains("intersected with the screen"))
        assertFalse(cm.contains("spotRect.left.coerceIn"))
        val m = source("MainActivity.kt")
        assertFalse(m.contains("spotRect.left.coerceIn"))
    }

    @Test fun captionsSheetHasNoNestedScroll() {
        val s = source("PlayerActivity.kt")
        val captions = s.substringAfter("ONE searchable subtitle")
            .substringBefore("Subtitle delay")
        assertFalse(captions.contains(".verticalScroll("))
    }

    @Test fun homeNeverRestoresTorrentsForBadge() {
        // v2.5.9: badge must peek prefs, manager init must not restore.
        val m = source("MainActivity.kt")
        assertFalse(m.contains("TorrentManager.shared(ctx)"))
        assertTrue(m.contains("peekActiveCount"))
        val tor = source("Torrent.kt")
        val init = tor.substringAfter("    init {").substringBefore("    }")
        assertFalse(init.contains("restorePersisted()"))
        assertTrue(tor.contains("fun ensureRestored()"))
    }

    @Test fun scanProbingIsCappedAndFailureCached() {
        val l = source("Library.kt")
        assertTrue(l.contains("probesLeft"))
        assertTrue(l.contains("SafeMode.active"))
    }

    @Test fun subtitleActiveTextFindsLongCueUnderShortOnes() {
        val cues = (0..30).map { i ->
            SubtitleEngine.Cue(i * 1000L, i * 1000L + 900, "short $i")
        } + SubtitleEngine.Cue(0, 60_000, "long line")
        val sorted = cues.sortedBy { it.startMs }
        // At 25.5s a short cue is active; in a gap the long cue wins.
        assertTrue(SubtitleEngine.activeText(sorted, 25_950)
            .isNotBlank())
    }

    @Test fun auditV260Guards() {
        val sec = source("Security.kt")
        assertTrue(sec.contains("object SafePaths"))
        assertTrue(sec.contains("deleteIfInside"))
        val up = source("Updater.kt")
        assertTrue(up.contains("requireValid"))
        assertTrue(up.contains("versionCode > installedCode"))
        assertFalse(up.contains("if (expected.isBlank()) return file.length() > 0"))
        val av = source("Avatar.kt")
        assertFalse(av.contains("readBytes()"))
        val tor = source("Torrent.kt")
        assertTrue(tor.contains("@Synchronized"))
        assertTrue(tor.contains("persistWrittenGen"))
        assertTrue(tor.contains("/\$token/stream"))
        val net = source("Network.kt")
        assertTrue(net.contains("/\$tok/media"))
        assertTrue(net.contains("416 Range Not Satisfiable"))
        val pl = source("PlayerActivity.kt")
        assertTrue(pl.contains("vaultPlayback"))
        assertTrue(pl.contains("if (!vault) IconButton"))
        val mus = source("Music.kt")
        assertTrue(mus.contains("tickerJob?.cancel()"))
        assertFalse(mus.contains("tickerStarted"))
    }

    @Test fun safePathsNeverTraverses() {
        assertTrue(SafePaths.fileName("../../etc/passwd") == "passwd")
        assertTrue(SafePaths.fileName("..") == "file")
        assertTrue(SafePaths.fileName("..\\..\\evil.mp3") == "evil.mp3")
        assertTrue(SafePaths.subDir("../../books") == "books")
        val dir = File("/tmp/seb-safe-test")
        assertTrue(SafePaths.child(dir, "../x").canonicalPath
            .startsWith(dir.canonicalPath))
    }

    @Test fun noMediaRouteButtonCrashV262() {
        // v2.6.1 crash: MediaRouteButton constructor threw
        // IllegalArgumentException background translucent #0 in
        // PlayerActivity on episode tap. It must never return;
        // cast picking is a guarded dialog on explicit tap only.
        val pl = source("PlayerActivity.kt")
        assertFalse(pl.contains("MediaRouteButton("))
        val sv = source("Services.kt")
        assertFalse(sv.contains("MediaRouteButton("))
        val net = source("Network.kt")
        assertTrue(net.contains("fun showChooser"))
        assertTrue(net.contains("ContextThemeWrapper"))
        assertTrue(net.contains("CALLBACK_FLAG_REQUEST_DISCOVERY"))
        assertFalse(net.contains("MediaRouteChooserDialog"))
        assertTrue(net.contains("cast-chooser"))
        // Share crash-log button must not wrap.
        val sc = source("Screens.kt")
        assertTrue(sc.contains("softWrap = false"))
    }

    @Test fun backupOwnFullPageQrVisible() {
        val m = source("MainActivity.kt")
        assertTrue(m.contains("more:backup\" -> BackupScreen"))
        assertFalse(m.contains("more:backup\" -> ProfileScreen"))
        val sc = source("Screens.kt")
        assertTrue(sc.contains("fun BackupScreen(onBack: () -> Unit)"))
        assertTrue(sc.contains("QR visible right away"))
        assertTrue(sc.contains("Preparing your QR code"))
    }

    @Test fun booksSplitFilesAndViewModes() {
        val b = source("Books.kt")
        assertTrue(b.contains("fun isBookItem"))
        assertTrue(b.contains("fun cleanBookTitle"))
        // ONE bottom bar only (Books/Reviews): the top
        // Books/Files/Discover segmented bar is gone, Files is
        // its own mode, filters stay in a bottom sheet.
        assertFalse(b.contains("Triple(\"Books\""))
        assertFalse(b.contains("Triple(\"Files\""))
        assertFalse(b.contains("tab = \"Files\""))
        assertTrue(b.contains("The ONE bottom bar: Books / Reviews"))
        assertTrue(b.contains("ModalBottomSheet"))
        assertTrue(b.contains("showFilters"))
        assertFalse(b.contains("\"fiction\" to \"Fiction\""))
        assertTrue(b.contains("view_mode"))
        assertTrue(b.contains("Icons.Outlined.GridView"))
        assertTrue(b.contains("Icons.Outlined.ViewList"))
        assertTrue(b.contains("Icons.Outlined.ViewModule"))
        assertFalse(b.contains("MediaRouteButton("))
    }

    @Test fun musicLocalOnlyAndQrLogoDeepLink() {
        val mus = source("Music.kt")
        // Music mode (code91) replaced the old tab Triples with
        // the settled centred filter line; Recordings is no
        // longer a filter entry but stays reachable (tutorial
        // step routes tab = "Recordings", search/filter logic
        // still handles it). Guard the real current shape.
        val filters = source("MusicFilters.kt")
        // Code140 IA: fixed equal-weight chips (Home/Search/
        // Your Library), never a scrolling filter line.
        assertTrue(filters.contains("SebMusicHomeChips"))
        assertTrue(filters.contains("SebMusicLibraryChips"))
        assertTrue(mus.contains("SebMusicLibraryChips.chunked(3)"))
        assertTrue(mus.contains("modifier = Modifier.weight(1f)"))
        assertFalse(mus.contains("MusicFilterLine("))
        assertTrue(mus.contains("tab = \"Recordings\""))
        assertTrue(mus.contains("\"Recordings\" -> Settings.tr(\n                            \"Search recordings"))
        assertFalse(mus.contains("horizontalScroll(tabsScroll)"))
        assertFalse(mus.contains("PodcastsSection(query)"))
        assertFalse(mus.contains("AudiobooksSection(songs"))
        // Approved 2026-12-14: legal Spotify import (local match only,
        // missing listed, nothing downloaded from Spotify).
        assertTrue(mus.contains("PlaylistLinkImport(songs) {"))
        assertTrue(mus.contains("Download song"))
        val qr = source("BackupQr.kt")
        assertTrue(qr.contains("ErrorCorrectionLevel.H"))
        assertTrue(qr.contains("seb://backup?d="))
        assertTrue(qr.contains("drawText(\"S\""))
        val ma = source("MainActivity.kt")
        assertTrue(ma.contains("IncomingBackup"))
        assertFalse(ma.contains("MediaRouteButton("))
    }

    @Test fun designedBackgroundAdaptiveAndSurface() {
        val main = source("MainActivity.kt"); val settings = source("Settings.kt")
        val screens = source("Screens.kt"); val player = source("PlayerActivity.kt")
        assertTrue(settings.contains("bgStyle"))
        assertTrue(main.contains("Cinematic Glow") || settings.contains("Cinematic Glow"))
        assertTrue(main.contains("Midnight"))
        assertTrue(screens.contains("Background"))
        assertTrue(settings.contains("isLowRamDevice"))
        assertTrue(settings.contains("performanceMode"))
        // Black-screen guard: graphicsLayer over SurfaceView ONLY
        // for a pixel-proven, non-suspect, non-suppressed filter;
        // zoom is a SurfaceView view transform, never a layer.
        // Error card is NOT hidden while playing: black-with-audio
        // isPlaying=true and its card must show.
        assertTrue(player.contains("filterLayerAllowed"))
        assertTrue(player.contains("visibleSnap.pixelVisible"))
        assertTrue(player.contains(
            "Zoom is a SurfaceView view transform"))
        assertFalse(player.contains("scaleX = zoomScale"))
        assertFalse(player.contains("if (!isPlaying) errorText"))
        assertFalse(player.contains("MediaRouteButton("))
    }

    @Test fun downloadErrorsHumanReadable() {
        val s = source("LinkDownloader.kt")
        assertTrue(s.contains("friendlyDownloadError"))
        assertFalse(s.contains("t.message?.take"))
        assertFalse(s.contains("e.message?.take"))
        val d = source("Downloads.kt")
        assertTrue(d.contains("\\u2068"))
    }

    @Test fun v266ArcadePageAndPlayerGeometry() {
        val m = source("MainActivity.kt")
        // Arcade is a routed page, never an overlay over Home
        // (overlay taps fell through and played a film).
        assertTrue(m.contains("more:arcade"))
        assertFalse(m.contains("showArcade"))
        val a = source("Arcade.kt")
        assertTrue(a.contains("pointerInput(Unit)"))
        // v2.7.5 twelve-game lineup: Gold Rush + Beat Tap
        // retired for Reel Merge + Moon Stack, Owl Breakout +
        // Lantern Sort added; "reaction" is gone for good.
        listOf("runner", "memory", "merge", "snake", "catch",
            "puzzle", "quiz", "stack", "glide", "bookworm",
            "breakout", "sort")
            .forEach { assertTrue(a.contains("\"$it\"")) }
        assertFalse(a.contains("\"reaction\""))
        val pl = source("PlayerActivity.kt")
        // No rotated full-screen layer skewing the picture.
        assertFalse(pl.contains("rotationZ = dir * 18f"))
        val b = source("Books.kt")
        // Fold from finger, page settles back to its place,
        // no center-tap chrome, no Previous/Next buttons.
        assertTrue(b.contains("grabY"))
        assertTrue(b.contains("dampingRatio = 0.9f"))
        assertFalse(b.contains("\"‹ Previous\""))
        assertFalse(b.contains("Tap the center"))
        // Subtitle delay sign: + = later; surface rebind on resume.
        assertTrue(pl.contains(
            "activeTextFast(\n                    sortedExtCues, pos, subDelayMs)"))
        assertFalse(pl.contains("subDelayMs + 45L"))
        assertTrue(pl.contains("ON_RESUME"))
        assertTrue(pl.contains("view.player = null"))
        val rc = source("ReaderCurl.kt")
        assertTrue(rc.contains("clipHalfPlane"))
        assertTrue(rc.contains("grabY"))
    }

    @Test fun subtitlePositionMapping() {
        // Endpoints: min = very bottom, max = near top.
        assertTrue(SubtitlePosMath.bottomFraction(0f) < 0.03f)
        assertTrue(SubtitlePosMath.bottomFraction(1f) > 0.75f)
        // Monotonic + roundtrip (preview equals render mapping).
        var prev = -1f
        for (i in 0..10) {
            val f = SubtitlePosMath.bottomFraction(i / 10f)
            assertTrue(f > prev); prev = f
            assertTrue(kotlin.math.abs(
                SubtitlePosMath.posFromBottomFraction(f) - i / 10f) < 0.001f)
        }
        // Controls lift without changing saved position.
        assertTrue(SubtitlePosMath.effectivePos(0f, true) >= 0.16f)
        assertTrue(SubtitlePosMath.effectivePos(0f, false) == 0f)
        assertTrue(SubtitlePosMath.dedupeLines("a\na\nb") == "a\nb")
    }

    @Test fun blackVideoGuardBackrooms() {
        // READY + playing + video track + no frame = black video,
        // regardless of position/audio/subtitles (no position
        // parameter exists to exempt it — that was the bug).
        assertTrue(BlackVideoGuard.isBlackVideo(
            ready = true, playWhenReady = true,
            hasVideoTrack = true, frameRendered = false))
        // A rendered frame is the only proof of picture.
        assertFalse(BlackVideoGuard.isBlackVideo(
            ready = true, playWhenReady = true,
            hasVideoTrack = true, frameRendered = true))
        // User pause: not black-video failure, never overridden.
        assertFalse(BlackVideoGuard.isBlackVideo(
            ready = true, playWhenReady = false,
            hasVideoTrack = true, frameRendered = false))
        // Audio-only unaffected.
        assertFalse(BlackVideoGuard.isBlackVideo(
            ready = true, playWhenReady = true,
            hasVideoTrack = false, frameRendered = false))
        assertFalse(BlackVideoGuard.isFailing(
            ready = true, ended = false, tracksKnown = true,
            hasVideoTrack = false, frameRendered = false))
        // Black video counts as failing; ended/frame do not.
        assertTrue(BlackVideoGuard.isFailing(
            ready = true, ended = false, tracksKnown = true,
            hasVideoTrack = true, frameRendered = false))
        assertFalse(BlackVideoGuard.isFailing(
            ready = true, ended = true, tracksKnown = true,
            hasVideoTrack = true, frameRendered = false))
        assertFalse(BlackVideoGuard.isFailing(
            ready = true, ended = false, tracksKnown = true,
            hasVideoTrack = true, frameRendered = true))
        // Buffering without a frame still counts (grace is timing).
        assertTrue(BlackVideoGuard.isFailing(
            ready = false, ended = false, tracksKnown = false,
            hasVideoTrack = false, frameRendered = false))
        // Source guards: no position exemption, staged fallback,
        // honest paused error card, proactive risky start.
        val pl = source("PlayerActivity.kt")
        assertFalse(pl.contains("p.currentPosition > 1500"))
        assertFalse(pl.contains("isPlaying && position > 2000"))
        assertTrue(pl.contains("BlackVideoGuard.isBlackVideo"))
        assertTrue(pl.contains("Preparing software decoder"))
        assertTrue(pl.contains("frameEverFor"))
        assertTrue(pl.contains("Repair the download or re-download"))
    }

    @Test fun codecDiagnosticsFromRealTrack() {
        // Misnamed file: real track says HEVC Main10.
        assertEquals("HEVC Main10",
            CodecCompat.codecLabelFor("hvc1.2.4.L120", "video/hevc"))
        assertEquals("HEVC",
            CodecCompat.codecLabelFor("hvc1.1.6.L120", "video/hevc"))
        assertEquals("HEVC",
            CodecCompat.codecLabelFor(null, "video/hevc"))
        assertEquals("H.264 High",
            CodecCompat.codecLabelFor("avc1.640028", "video/avc"))
        assertEquals("AV1",
            CodecCompat.codecLabelFor("av01.0.08M.10", "video/av01"))
        assertEquals("Video: HEVC Main10 · 1920×1080 · 23.98 fps" +
            " · 8.2 Mbps",
            CodecCompat.describeVideo("hvc1.2.4.L120", "video/hevc",
                1920, 1080, 23.976f, 8_200_000))
        // Unknowns omitted, never guessed.
        assertEquals("Video: H.264",
            CodecCompat.describeVideo(null, "video/avc", 0, 0, 0f, 0))
        assertEquals("", CodecCompat.describeVideo(
            null, null, 0, 0, 0f, 0))
        val pl = source("PlayerActivity.kt")
        // code53 report item 3: decoder/TextureView lines live in
        // diagnostics/stats only, not the Captions sheet.
        assertTrue(pl.contains("fun videoDiagnostics()"))
        assertTrue(!pl.contains("videoDiag = videoDiagnostics()"))
        assertTrue(pl.contains("Decoder: software fallback"))
    }

    @Test fun captionSizeMigrationV2() {
        // Untouched old default 15 -> 18, even if the v1 flag was
        // already set (alreadyMigratedV2 is the only gate now).
        assertEquals(18f, migratedCaptionSize(15f,
            userChosen = false, alreadyMigratedV2 = false))
        // Deliberately chosen 15 is respected.
        assertEquals(15f, migratedCaptionSize(15f,
            userChosen = true, alreadyMigratedV2 = false))
        // After v2 ran once, 15 stays (user may pick it later).
        assertEquals(15f, migratedCaptionSize(15f,
            userChosen = false, alreadyMigratedV2 = true))
        // Any other stored size untouched.
        assertEquals(22f, migratedCaptionSize(22f,
            userChosen = false, alreadyMigratedV2 = false))
        assertEquals(18f, migratedCaptionSize(18f,
            userChosen = false, alreadyMigratedV2 = false))
        val pl = source("PlayerActivity.kt")
        // V3 one-time floor replaced the V2 gate (v2.7.1: V2's
        // exact-15 + no-marker conditions never fired on device).
        assertTrue(pl.contains("size18MigratedV3"))
        assertTrue(pl.contains("sizeUserChosen"))
    }

    @Test fun captionsSheetNoTickRecomposition() {
        val pl = source("PlayerActivity.kt")
        // Sheet gets a position provider, not the 25fps tick value.
        assertTrue(pl.contains("subPositionProvider = {"))
        assertFalse(pl.contains("subPositionMs = subPosition"))
        // Ticker slows while the sheet is open; opaque sheet
        // surface; keyed audio/layout rows.
        assertTrue(pl.contains("extCues.isEmpty() && dualLines.isEmpty()"))
        // PlayerSheet is fully opaque in both the sheet
        // container and the content column (ghost-row fix).
        assertTrue(pl.contains("Fully opaque sheet surface"))
        assertTrue(pl.contains(
            "containerColor = Card.copy(alpha = 1f)"))
        assertTrue(pl.contains("key(\"audio-"))
    }
}

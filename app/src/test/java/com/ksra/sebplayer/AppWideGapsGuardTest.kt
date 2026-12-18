package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * App-wide gaps batch: secondary activities share the
 * RTL/font-scale/shape wrapper, QuickDownload inits Settings,
 * Films permission is video-specific (partial grant), shape
 * tokens scale, infinite transitions are animation-gated, and
 * Photos editor/organise main labels go through Settings.tr.
 */
class AppWideGapsGuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return (candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")).readText()
    }

    private val video = "android.permission.READ_MEDIA_VIDEO"
    private val images = "android.permission.READ_MEDIA_IMAGES"
    private val audio = "android.permission.READ_MEDIA_AUDIO"
    private val selected =
        "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
    private val legacy = "android.permission.READ_EXTERNAL_STORAGE"

    @Test fun filmsPermissionRequiresVideoNotAnyGrant() {
        // Partial grant on 33: photos/audio only is NOT Films.
        assertFalse(videoAccessGranted(33) { it == images })
        assertFalse(videoAccessGranted(33) { it == audio })
        assertFalse(videoAccessGranted(33) { it == images || it == audio })
        assertTrue(videoAccessGranted(33) { it == video })
        assertFalse(videoAccessGranted(33) { false })
        // 34+: selected-visual exposes picked videos, counts.
        assertTrue(videoAccessGranted(34) { it == selected })
        assertTrue(videoAccessGranted(34) { it == video })
        assertFalse(videoAccessGranted(34) { it == images || it == audio })
        // Legacy: the one storage permission.
        assertTrue(videoAccessGranted(32) { it == legacy })
        assertFalse(videoAccessGranted(32) { it == video })
    }

    @Test fun permissionResultAndDeniedSettingsLink() {
        val main = source("MainActivity.kt")
        // The combined-sheet result is re-checked specifically,
        // never any-grant.
        assertFalse(main.contains("granted = result.values.any"))
        assertTrue(main.contains("granted = hasPermission(ctx)"))
        assertTrue(main.contains("fun videoAccessGranted("))
        // Permanently-denied escape hatch on the Films gate and
        // in onboarding after a denied/partial request.
        assertTrue(main.contains("openAppSettings(ctx)"))
        val screens = source("Screens.kt")
        assertTrue(screens.contains(
            "if (permissionRequested && !permissionGranted)"))
        assertTrue(screens.contains("openAppSettings(ctx)"))
        val ui = source("Ui.kt")
        assertTrue(ui.contains("ACTION_APPLICATION_DETAILS_SETTINGS"))
    }

    @Test fun secondaryActivitiesUseSharedWrapper() {
        val ui = source("Ui.kt")
        assertTrue(ui.contains("fun SebActivityTheme("))
        assertTrue(ui.contains("density.fontScale * Settings.fontScale"))
        assertTrue(ui.contains(
            "if (Settings.isArabic) LayoutDirection.Rtl"))
        assertTrue(ui.contains("8.dp * Settings.shapeFactor"))
        assertTrue(ui.contains("24.dp * Settings.shapeFactor"))
        // Player/Documents/BookImport/QuickDownload all wrap;
        // none hand-rolls a bare MaterialTheme at setContent.
        assertTrue(source("PlayerActivity.kt")
            .contains("SebActivityTheme(background = Color.Black)"))
        assertTrue(source("Documents.kt").contains("SebActivityTheme {"))
        assertTrue(source("Books.kt").contains("SebActivityTheme {"))
        val link = source("LinkDownloader.kt")
        val quick = link.substringAfter("class QuickDownloadActivity")
            .substringBefore("class LinkDownloadService")
        assertTrue(quick.contains("Settings.init(this)"))
        assertTrue(quick.contains("SebActivityTheme {"))
    }

    @Test fun shapeTokensScaleWithShapeSetting() {
        val ui = source("Ui.kt")
        listOf("RadiusPanel", "RadiusAction", "RadiusRow",
            "RadiusMenu", "RadiusThumb", "RadiusNotice").forEach {
            assertTrue("$it scaled",
                ui.contains("val $it: Dp get() =") &&
                    ui.substringAfter("val $it: Dp get() =")
                        .take(40).contains("Settings.shapeFactor"))
        }
        val tokens = source("SebTokens.kt")
        val home = tokens.substringAfter("class SebHomeMetrics")
        listOf("continueR", "cardR", "markR", "heroR", "tileR",
            "railR", "pillR").forEach {
            assertTrue("$it scaled",
                home.substringAfter("val $it: Dp get() =")
                    .take(40).contains("Settings.shapeFactor"))
        }
        // Behavioural: Sharp < Rounded < Soft on a spec radius.
        val old = Settings.shapeStyle
        try {
            Settings.shapeStyle = "Sharp"
            val sharp = SebSpec.RadiusPanel.value
            Settings.shapeStyle = "Rounded"
            val rounded = SebSpec.RadiusPanel.value
            Settings.shapeStyle = "Soft"
            val soft = SebSpec.RadiusPanel.value
            assertTrue(sharp < rounded && rounded < soft)
            assertEquals(19f, rounded, 0.01f)
            assertTrue(SebHomeMetrics(1f).tileR.value > 16f)
            Settings.shapeStyle = "Sharp"
            assertTrue(SebHomeMetrics(1f).tileR.value < 16f)
        } finally {
            Settings.shapeStyle = old
        }
    }

    @Test fun infiniteTransitionsAreAnimationGated() {
        // Each site creates its infinite transition only inside
        // the animations-on branch, with a static fallback state.
        val books = source("Books.kt")
        val hint = books.substringAfter("Animated gesture hint")
            .take(1400)
        assertTrue(hint.contains("if (Settings.animationsOn)"))
        assertTrue(hint.contains("mutableFloatStateOf(1f)"))
        val tut = source("Tutorials.kt")
        val motif = tut.substringAfter("private fun TutMotifArt")
            .take(900)
        assertTrue(motif.contains("if (animate)"))
        assertTrue(motif.contains("mutableFloatStateOf(0.35f)"))
        val screens = source("Screens.kt")
        val pulse = screens.substringAfter("Toggle-gated pulse/drift")
            .take(1600)
        assertEquals(2, pulse.split("if (Settings.animationsOn)")
            .size - 1)
        assertTrue(pulse.contains("mutableFloatStateOf(1f)"))
        assertTrue(pulse.contains("mutableFloatStateOf(0f)"))
    }

    @Test fun photosEditorAndOrganiseLabelsTranslated() {
        val edit = source("PhotosEdit.kt")
        listOf(
            "Settings.tr(\"Cancel\"", "Settings.tr(\"Edit\"",
            "Settings.tr(\"Save\"", "Settings.tr(t.label, t.labelAr)",
            "Settings.tr(a.label, a.labelAr)",
            "Settings.tr(\"Before / After\"",
            "Settings.tr(\"Restore original\"",
            "Settings.tr(\"Zoom\"", "Settings.tr(\"Intensity\"",
            "Settings.tr(\"Brush\"",
        ).forEach { assertTrue(it, edit.contains(it)) }
        // Enum Arabic labels exist for every tab/adjustment.
        assertEquals(5, PhotoEditTab.values().size)
        assertTrue(PhotoEditTab.values().all { it.labelAr.isNotBlank() })
        assertTrue(PhotoAdjust.values().all { it.labelAr.isNotBlank() })
        val organise = source("PhotosOrganize.kt")
        listOf(
            "Settings.tr(\"Organise\"", "Settings.tr(\"Swipe review\"",
            "Settings.tr(\"Settings\"", "Settings.tr(\"Grid columns\"",
            "Settings.tr(\"Smart collections\"",
            "smartAlbumLabel(a.id, a.label)",
            "photosModeLabel(it)",
        ).forEach { assertTrue(it, organise.contains(it)) }
    }
}

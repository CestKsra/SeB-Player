package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Film-detail synopsis + diagnostics-card guards (2026-12-14). */
class DetailSynopsisGuardTest {
    private fun src(name: String): String = listOf(
        File("app/src/main/java/com/ksra/sebplayer/$name"),
        File("src/main/java/com/ksra/sebplayer/$name"),
        File("../app/src/main/java/com/ksra/sebplayer/$name"))
        .first { it.exists() }.readText()

    @Test fun synopsisCollapsedWithReadMore() {
        val main = src("MainActivity.kt")
        assertTrue(main.contains(
            "SebExpandableText(it, collapsedLines = 3)"))
        // No dead 5-line ellipsis synopsis any more.
        assertFalse(main.contains("maxLines = 5"))
        val ui = src("Ui.kt")
        assertTrue(ui.contains("\"Read more\""))
        assertTrue(ui.contains("\"Read less\""))
        assertTrue(ui.contains("hasVisualOverflow"))
    }

    @Test fun diagnosticsReportKeepsMarkerWhenTruncated() {
        val diag = src("Diagnostics.kt")
        // Truncation must not drop the split marker, or the Device
        // card renders the whole report as one giant wall.
        assertTrue(diag.contains(
            "\"\\n--- recent logs ---\\n\" + body.takeLast(room)"))
    }
}

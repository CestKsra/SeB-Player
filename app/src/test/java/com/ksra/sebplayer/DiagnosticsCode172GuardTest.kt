package com.ksra.sebplayer

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsCode172GuardTest {
    private fun src(name: String) = File(
        "src/main/java/com/ksra/sebplayer/$name").readText()

    @Test fun summaryIsDetailedAndFirst() {
        val checks = listOf(
            DiagCheck("Player", "Decoder", DiagStatus.FAIL,
                "HEVC Main10 rejected"),
            DiagCheck("Updates", "Popup", DiagStatus.UNKNOWN,
                "pin failed"),
            DiagCheck("Music", "Scan", DiagStatus.PASS, "7"))
        val out = diagnosticsSummary(checks,
            "2026 player-error code=4003\n" +
            "2026 service-software-switch ok\n" +
            "2026 update check failed SSL")
        assertTrue(out.contains("1 pass · 1 fail · 1 unknown"))
        assertTrue(out.contains("[FAIL] Player / Decoder"))
        assertTrue(out.contains("[UNKNOWN] Updates / Popup"))
        assertTrue(!out.contains("Music / Scan"))
        assertTrue(out.contains("Last player error:"))
        assertTrue(out.contains("Last software switch:"))
        assertTrue(out.contains("Last update error:"))
        assertTrue(src("Diagnostics.kt")
            .contains("diagnosticsSummary(checkList, logs)"))
    }

    @Test fun codeCollapsedBehindReadMore() {
        val d = src("Diagnostics.kt")
        assertTrue(d.contains("fun ReadMoreButton"))
        assertTrue(d.contains("\"Read more\""))
        assertTrue(d.contains("deviceLines.take(8)"))
        assertTrue(d.contains("logLines.takeLast(10)"))
        val a = src("SebDiagnosticsAll.kt")
        assertTrue(a.contains("checksMore"))
        assertTrue(a.contains(
            "it.status != DiagStatus.PASS"))
        assertTrue(a.contains("ReadMoreButton(checksMore)"))
    }
}

package com.ksra.sebplayer

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** EditProfileSheet uses FlowRow, experimental in compose-bom
 *  2024.09.00: the composable must carry the ExperimentalLayoutApi
 *  opt-in or CI compile fails. Enlarged profile sizes stay. */
class EditProfileSheetGuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        val f = candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")
        return f.readText()
    }

    @Test fun flowRowHasExperimentalLayoutOptIn() {
        val s = source("EditProfileSheet.kt")
        assertTrue(s.contains("androidx.compose.foundation.layout.FlowRow("))
        val optIn = s.indexOf(
            "@OptIn(androidx.compose.foundation.layout" +
                ".ExperimentalLayoutApi::class)")
        val funIdx = s.indexOf("fun EditProfileSheet(")
        assertTrue(optIn in 0 until funIdx)
    }

    @Test fun enlargedProfileSizesIntact() {
        val s = source("EditProfileSheet.kt")
        assertTrue(s.contains("m.dp(68f)"))
        assertTrue(s.contains("m.dp(56f)"))
        assertTrue(s.contains("m.dp(64f)"))
    }
}

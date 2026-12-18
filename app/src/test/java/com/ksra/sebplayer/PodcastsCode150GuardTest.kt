package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PodcastsCode150GuardTest {
    @Test fun calmDiscoveryChips() {
        val src = File("src/main/java/com/ksra/sebplayer/Podcasts.kt")
            .readText()
        assertTrue(src.contains("cats.take(8)"))
        assertTrue(src.contains("\"Show more\""))
        assertTrue(src.contains("Modifier.height(36.dp)"))
        assertFalse(src.contains(
            "modifier = Modifier.heightIn(min = 48.dp).heightIn(min = 48.dp),\n                    label = { SebChipLabel(label, 13.sp) }"))
    }
}

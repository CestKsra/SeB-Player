package com.ksra.sebplayer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
class MusicPlayerCode152GuardTest {
    @Test fun playerSheetOpaqueAndArtworkHighRes() {
        val m = File("src/main/java/com/ksra/sebplayer/Music.kt").readText()
        // No translucent gradient top ghosting the library through.
        assertTrue(m.contains("lerp(Bg, lerp(artColor, Amber, 0.35f)"))
        assertFalse(m.contains(".copy(alpha = 0.42f)"))
        // Higher-res artwork, no blur upscale in Now Playing.
        assertTrue(m.contains("listOf(480, 600, 720, 900)"))
        assertTrue(m.contains("\"v5|\""))
        assertTrue(m.contains("cover_xl"))
        assertFalse(m.contains("\"100x100\", \"300x300\""))
        val a = File("src/main/java/com/ksra/sebplayer/Artwork.kt").readText()
        assertTrue(a.contains("FilterQuality.High"))
        // Your Library top decluttered: compact chips/sort/pinned.
        assertTrue(m.contains("small: Boolean = false"))
        assertTrue(m.contains("if (small) 32.dp else 40.dp"))
        assertTrue(m.contains("heightIn(min = 56.dp)"))
    }
}

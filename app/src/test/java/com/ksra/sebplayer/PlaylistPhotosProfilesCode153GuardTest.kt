package com.ksra.sebplayer
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Base64
class PlaylistPhotosProfilesCode153GuardTest {
    @Test fun curatedCoversAreRealPhotos() {
        val music = File("src/main/java/com/ksra/sebplayer/Music.kt").readText()
        listOf("playlist_late_night", "playlist_energy",
            "playlist_chill_cinema").forEach { name ->
            assertTrue(music.contains("R.drawable.$name"))
            val b64 = File("src/main/res/drawable-nodpi/$name.jpg.b64")
            val raw = File("src/main/res/drawable-nodpi/$name.jpg")
            // CI decodes .b64 to .jpg (and removes .b64) before tests.
            assertTrue("$name cover missing", b64.exists() || raw.exists())
            val jpg = if (raw.exists()) raw.readBytes()
                else Base64.getDecoder().decode(b64.readText().trim())
            // Real photographic JPEG, not a tiny icon/placeholder.
            assertTrue("$name too small for a photo", jpg.size > 60_000)
            assertTrue(jpg[0] == 0xFF.toByte() && jpg[1] == 0xD8.toByte())
        }
    }
    @Test fun profilesDecluttered() {
        val s = File("src/main/java/com/ksra/sebplayer/Screens.kt").readText()
        val seg = s.substring(s.indexOf("fun ProfilesManagementSection"),
            s.indexOf("Dedicated Profiles & users page"))
        assertTrue(seg.contains("code153: decluttered profiles"))
        assertTrue(seg.contains("Modifier.size(44.dp)"))
        assertTrue(seg.contains("heightIn(min = 40.dp)"))
        assertTrue(seg.contains("fontSize = 12.5.sp"))
        assertTrue(!seg.contains("Modifier.size(54.dp)"))
    }
}

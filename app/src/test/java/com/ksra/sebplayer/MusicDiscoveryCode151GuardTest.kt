package com.ksra.sebplayer
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
class MusicDiscoveryCode151GuardTest {
    @Test fun discoveryBelowExistingEveryPage() {
        val s = File("src/main/java/com/ksra/sebplayer/Music.kt").readText()
        listOf("home-music-discovery","home-playlists-discovery",
            "home-songs-discovery","home-podcasts-discovery")
            .forEach { assertTrue(s.contains(it)) }
        assertTrue(s.indexOf("home-podcasts-head") <
            s.indexOf("home-podcasts-discovery"))
        assertTrue(s.indexOf("home-songs-head") <
            s.indexOf("home-songs-discovery"))
    }
}

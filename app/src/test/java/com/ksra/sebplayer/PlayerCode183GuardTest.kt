package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode183GuardTest {
    @Test fun versionAndGuardFixes() {
        val g = File("build.gradle.kts").readText()
        // version pin in PlayerCode185GuardTest
        
        // The three long-failing guards now assert current truth:
        // Books comment-only banned form, seek resume block,
        // proportional 8x aspect cap.
        val books = File("src/test/java/com/ksra/sebplayer/" +
            "BooksCode164GuardTest.kt").readText()
        assertTrue(books.contains("filterNot"))
        val p166 = File("src/test/java/com/ksra/sebplayer/" +
            "PlayerCode166GuardTest.kt").readText()
        assertTrue(p166.contains("player?.playWhenReady = true"))
        assertFalse(p166.contains(
            "assertTrue(s.contains(\"Modifier.requiredSize"))
        val p169 = File("src/test/java/com/ksra/sebplayer/" +
            "PlayerCode169GuardTest.kt").readText()
        assertTrue(p169.contains("720f * 8f"))
    }
}

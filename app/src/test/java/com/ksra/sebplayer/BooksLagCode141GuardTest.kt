package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BooksLagCode141GuardTest {
    private fun read(name: String): String {
        val roots = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return (roots.firstOrNull { it.exists() }
            ?: error("$name not found")).readText()
    }

    @Test fun shelfLazyAndQuoteSeparateAndFixedTileHeight() {
        val home = read("BooksHome.kt")
        assertFalse(home.contains("horizontalScroll"))
        assertTrue(home.contains("items(shelves, key = { it.id })"))
        assertTrue(home.contains("item(key = \"quote\")"))
        assertTrue(home.contains("height(34.dp)"))
        assertTrue(home.contains("Modifier.height(16.dp)"))
    }
}

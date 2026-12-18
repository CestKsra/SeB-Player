package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode180GuardTest {
    @Test fun buildGradleImports() {
        val g = File("build.gradle.kts").readText()
        // Gradle Kotlin DSL: the `java` extension accessor
        // shadows the java package in the script body, so
        // fully qualified java.* names do not resolve there.
        // Classes must be imported and used unqualified.
        listOf(
            "import java.io.ByteArrayInputStream",
            "import java.io.ByteArrayOutputStream",
            "import java.io.File",
            "import java.util.Properties",
            "import java.util.zip.ZipEntry",
            "import java.util.zip.ZipFile",
            "import java.util.zip.ZipInputStream",
            "import java.util.zip.ZipOutputStream"
        ).forEach { assertTrue(it, g.contains(it)) }
        val body = g.lines()
            .filterNot { it.startsWith("import ") }
            .filterNot { it.trimStart().startsWith("//") }
            .joinToString("\n")
        assertFalse(body.contains("java.util.zip."))
        assertFalse(body.contains("java.io."))
        assertTrue(body.contains("ZipFile(aar)"))
        assertTrue(body.contains("hasCurlCffi"))
        assertTrue(g.contains("versionCode = 180"))
        assertTrue(g.contains("versionName = \"3.10\""))
    }
}

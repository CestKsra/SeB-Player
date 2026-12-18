package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode179GuardTest {
    @Test fun anchors() {
        val g = File("build.gradle.kts").readText()
        // curl_cffi first: deterministic replace + hard verify.
        assertTrue(g.contains("sebPythonPkg"))
        assertTrue(g.contains("hasCurlCffi"))
        assertTrue(g.contains("curl_cffi missing"))
        assertTrue(g.contains("libquickjs.a"))
        // Phase 1 only: Picnic resources out, preview debug-only.
        assertTrue(g.contains(
            "org/bouncycastle/pqc/crypto/picnic/**"))
        assertTrue(g.contains(
            "debugImplementation(\"androidx.compose.ui:" +
                "ui-tooling-preview\")"))
        assertFalse(g.contains(
            "implementation(\"androidx.compose.ui:" +
                "ui-tooling-preview\")"))
        // No R8 keep narrowing in this phase.
        val p = File("proguard-rules.pro").readText()
        assertTrue(p.contains("-keep class org.bouncycastle.**"))
        assertTrue(p.contains("-keep class androidx.media3.**"))
    }
}

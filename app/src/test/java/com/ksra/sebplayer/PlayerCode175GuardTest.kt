package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode175GuardTest {
    @Test fun diagLenNullSafe() {
        val pa=File("src/main/java/com/ksra/sebplayer/PlayerActivity.kt").readText()
        assertTrue(pa.contains("diagLen=\${it.diagnosticInfo?.length ?: 0}"))
        assertFalse(pa.contains("diagLen=\${it.diagnosticInfo.length}"))
    }
}

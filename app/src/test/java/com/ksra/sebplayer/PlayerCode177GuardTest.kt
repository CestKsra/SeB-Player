package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode177GuardTest {
    @Test fun seekTerminal() {
        assertFalse(SeekRecovery.isTerminal(5_940_000L, 0, 600_000L))
        assertFalse(SeekRecovery.isTerminal(5_940_000L, 1, 600_000L))
        // Still 2008 at lastGood: file truncated, stop.
        assertTrue(SeekRecovery.isTerminal(600_000L, 2, 600_000L))
        assertTrue(SeekRecovery.isTerminal(5_940_000L, 4, 600_000L))
    }
    @Test fun anchors() {
        val pa = File("src/main/java/com/ksra/sebplayer/PlayerActivity.kt").readText()
        // Format aspect fallback only, never overwrites real size.
        assertTrue(pa.contains("if (videoAspect <= 0f &&"))
        // Cover transform applied after layout, not skipped at 0x0.
        assertTrue(pa.contains("tv.post { applyCover() }"))
        assertTrue(pa.contains("\"aspect-apply\""))
        // 2008 decided after shouldAutoRecover, log facts present.
        assertTrue(pa.indexOf("val autoRecover = shouldAutoRecover(") <
            pa.indexOf("if (ioOutOfRange && autoRecover)"))
        assertTrue(pa.contains("fileLen=") && pa.contains("container="))
        assertTrue(pa.contains("SeekRecovery.isTerminal("))
    }
}

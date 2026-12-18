package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UpdatePopupCode149GuardTest {
    @Test fun staleMirrorCannotEndRace() {
        // code116 arrived, installed 140, Worker pending, grace over
        assertFalse(Updater.mirrorRaceMayStop(116, 140, true, true))
        assertFalse(Updater.mirrorRaceMayStop(140, 140, true, true))
        // newer arrived + grace: may stop; none pending: may stop
        assertTrue(Updater.mirrorRaceMayStop(148, 140, true, true))
        assertFalse(Updater.mirrorRaceMayStop(148, 140, true, false))
        assertTrue(Updater.mirrorRaceMayStop(116, 140, false, false))
    }
    @Test fun noStaleVercelFallbackAndCacheGuard() {
        val src = File("src/main/java/com/ksra/sebplayer/Updater.kt")
            .readText()
        assertFalse(src.contains(
            "\"https://seb-updates-ksracave.vercel.app/update.json\""))
        assertTrue(src.contains("best.versionCode > (cached(ctx)"))
        assertTrue(src.contains("delay(5 * 60 * 1000L)"))
    }
}

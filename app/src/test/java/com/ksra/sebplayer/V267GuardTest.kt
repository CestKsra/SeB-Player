package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v2.6.7 guards: intro montage never skipped on weak devices,
 *  Vault has no drawer tile (lock icon only), profile PINs are
 *  salted hashes never exported, drawer swipe disabled in games. */
class V267GuardTest {
    private fun source(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        val f = candidates.firstOrNull { it.exists() }
            ?: error("source not found: $name")
        return f.readText()
    }

    @Test fun introMontageNotGatedByFadeOnly() {
        val s = source("MainActivity.kt")
        val splash = s.substringAfter("fun SebSplash()")
            .substringBefore("class MainActivity")
        assertFalse(splash.contains("if (!Motion.fadeOnly)"))
        assertTrue(splash.contains("Icons.Outlined.Movie"))
        assertTrue(splash.contains("Icons.Outlined.MenuBook"))
        assertTrue(splash.contains("Icons.Outlined.Headphones"))
    }

    @Test fun vaultHasNoDrawerTile() {
        val s = source("MainActivity.kt")
        assertFalse(s.contains("Tile(Icons.Outlined.Lock, \"Vault\")"))
        assertTrue(s.contains("Profile.can(\"vault\")"))
    }

    @Test fun drawerSwipeDisabledInGames() {
        val s = source("MainActivity.kt")
        // Legacy drawer edge-swipe is disabled entirely: games,
        // settings and sub-screens never get the drawer gesture,
        // and neither do the main tabs (new UI owns navigation).
        assertTrue(s.contains("gesturesEnabled = false"))
        assertFalse(s.contains(
            "gesturesEnabled = moreScreen == null && !showSettings"))
    }

    @Test fun profilePinHashedNeverExported() {
        val s = source("Settings.kt")
        assertTrue(s.contains("SecureStore.pinHash(pin, p.pinSalt)"))
        val toJson = s.substringAfter("fun toJson(): JSONObject")
            .substringBefore("fun fromJson")
        assertFalse(toJson.contains("pinHash"))
        assertFalse(toJson.contains("pinSalt"))
    }

    @Test fun perProfileStoreKeys() {
        val s = source("Store.kt")
        assertTrue(s.contains("fun pk(key: String)"))
        assertTrue(s.contains("pk(\"favorites\")"))
        assertTrue(s.contains("pk(\"history\")"))
        assertTrue(s.contains("pk(\"progress\")"))
    }
}

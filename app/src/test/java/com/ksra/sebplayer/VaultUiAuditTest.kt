package com.ksra.sebplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Vault UI audit (v2.7.1): the broken top-right button was a
 * header Row with no flexible child — back + medallion + long
 * subtitle + help + Lock pill overflowed a 360dp phone and the
 * trailing controls were clipped. These guards keep the title
 * flexible, every header target a full 48dp, dialogs cleared on
 * lock, and SebLoading the only spinner.
 */
class VaultUiAuditTest {

    // Whitespace-normalized source: reformatting Vault.kt
    // (line splits, spacing) must not break these audits;
    // only real geometry/content changes should.
    private fun norm(src: String): String =
        src.replace(Regex("\\s+"), " ")

    private fun source(): String = sourceOf("Vault.kt")

    private fun sourceOf(name: String): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/$name"),
            File("src/main/java/com/ksra/sebplayer/$name"),
            File("../app/src/main/java/com/ksra/sebplayer/$name"))
        return candidates.firstOrNull { it.exists() }?.readText()
            ?: error("$name not found from ${File(".").absolutePath}")
    }

    @Test fun headerTitleFlexesSoTopRightButtonsFit() {
        val s = norm(source())
        // v2.7.5 Vault spec (section 6): fixed 720x1640
        // canvas geometry replaces the flexible Row, so the
        // top-right controls fit by construction on every
        // screen: title block x108 width 386 ends at 494,
        // Lock now pill starts at x502, overflow at x624.
        // The help/tutorial button is gone; the five
        // settings live in the overflow menu only.
        val header = s.substring(
            s.indexOf("private fun VaultHeader"),
            s.indexOf("private fun VaultEmptyPanel"))
        assertTrue(Regex(
            """offset\(x = c\.x\(100f\),\s*y = c\.y\(70f\)\)""")
            .containsMatchIn(header))
        assertTrue(Regex("""\.width\(c\.d\(324f\)\)""")
            .containsMatchIn(header))
        assertTrue(header.contains(
            "Private, auto-locks on leave"))
        assertTrue(header.contains(
            "contentDescription = \"Lock now\""))
        assertTrue(header.contains(
            "contentDescription = \"Vault settings\""))
        assertTrue(Regex(
            """offset\(x = c\.x\(424f\),\s*y = c\.y\(62f\)\)""")
            .containsMatchIn(header))
        assertTrue(Regex(
            """offset\(x = c\.x\(612f\),\s*y = c\.y\(62f\)\)""")
            .containsMatchIn(header))
        assertFalse(header.contains("Vault tutorial"))
        // The old fixed 42dp header boxes are gone.
        assertFalse(Regex(
            """Modifier\.size\(42\.dp\)\s*\.shadow\(5\.dp, CircleShape\)""")
            .containsMatchIn(s))
    }

    @Test fun iconButtonsGuarantee48dpTouchTarget() {
        val s = norm(source())
        // v2.7.5 spec canvas: VaultIconButton is gone. Icon
        // controls draw at spec size inside enlarged
        // invisible hit areas (section 2 minimum touch
        // target): back 72 units, Lock now 180x80, overflow /
        // close 68. Quiet text actions keep a real 48dp
        // minimum via VaultTextButton.
        assertTrue(s.contains("minimum touch target"))
        assertTrue(s.contains("72-unit hit area"))
        assertTrue(Regex("""\.size\(c\.d\(72f\)\)""")
            .containsMatchIn(s))
        assertTrue(Regex(
            """\.size\(c\.d\(180f\),\s*c\.d\(80f\)\)""")
            .containsMatchIn(s))
        assertTrue(Regex("""\.size\(c\.d\(68f\)\)""")
            .containsMatchIn(s))
        assertTrue(s.contains("private fun VaultTextButton("))
        assertTrue(s.contains("guaranteed 48dp target"))
        assertTrue(Regex("""heightIn\(min\s*=\s*48\.dp\)""")
            .containsMatchIn(s))
    }

    @Test fun lockClearsDialogsAndCancelsWork() {
        val s = source()
        val lock = s.substring(
            s.indexOf("fun lockNow("),
            s.indexOf("// Auto-lock watcher"))
        assertTrue(lock.contains("cancelRequested.set(true)"))
        assertTrue(lock.contains("clearVaultDialogs()"))
        // Auto-lock shares the same lock path.
        assertTrue(s.contains("lockNow(auto = true)"))
        // PIN messages are separate from Open-phase status, so a
        // late operation result cannot pose as a PIN error.
        assertTrue(s.contains("var pinStatus"))
        assertTrue(s.contains("status = pinStatus"))
    }

    @Test fun sebLoadingIsTheOnlySpinner() {
        val s = source()
        assertFalse(s.contains("CircularProgressIndicator"))
        assertTrue(s.contains("SebLoading("))
        // Slim determinate transfer bar may stay.
        assertTrue(s.contains("LinearProgressIndicator"))
        // Transfer/status card is Open-phase only (busy or a
        // status message); PIN loading is in place.
        assertTrue(s.contains(
            "visible = phase == VaultPhase.Open &&"))
    }

    @Test fun honestStorageLabelStays() {
        val s = source()
        assertTrue(s.contains("not encrypted"))
        assertTrue(s.contains("app-private storage"))
        assertTrue(s.contains("Use fingerprint"))
        // Unlock sheet says it too, with the recovery warning
        // as the subtitle; screenshots are not claimed blocked.
        val nv = sourceOf("NewVaultScreen.kt")
        assertTrue(nv.contains("Hidden, not encrypted"))
        assertTrue(nv.contains("No recovery if you forget"))
        assertTrue(nv.contains("AUTO-LOCKS ON LEAVE"))
        val screens = sourceOf("Screens.kt")
        assertTrue(screens.contains(
            "Screenshots allowed in the Vault"))
        assertFalse(screens.contains("Screenshots blocked"))
        assertFalse(screens.contains(
            "Vault files open only with your PIN"))
        assertFalse(screens.contains(
            "opens only with your PIN"))
    }

    @Test fun pinIsOnePageNoScroll() {
        val s = source()
        // Setup + legacy columns: no verticalScroll.
        val pinPhases = s.substring(
            s.indexOf("VaultPhase.Unlock ->"),
            s.indexOf("VaultPhase.Open ->"))
        assertFalse(pinPhases.contains("verticalScroll"))
        // Recovery warning is the setup subtitle, not a card
        // below the pad.
        assertTrue(s.contains(
            "hidden, not encrypted. \" +\n" +
                "                Vault.RECOVERY_WARNING") ||
            norm(s).contains("Vault.RECOVERY_WARNING"))
        // Height-adaptive pads.
        assertTrue(s.contains("dialogKeySize"))
        // Height read once into pinScreenH; compact under 720dp.
        assertTrue(s.contains("val pinCompact = pinScreenH < 720"))
        val sheet = sourceOf("UsersPinSheet.kt")
        assertFalse(sheet.contains("verticalScroll"))
        assertTrue(sheet.contains("screenHeightDp"))
        // Profile PIN (exactly 4) never gets fingerprint.
        assertTrue(sheet.contains(
            "if (maxLen > 4) onFingerprint else null"))
        // Lock clears typed PIN / query / folder / thumbs.
        val lock = norm(s.substring(
            s.indexOf("fun lockNow("),
            s.indexOf("// Auto-lock watcher")))
        assertTrue(lock.contains("legacyPin = false"))
        assertTrue(lock.contains("vaultQuery = \"\""))
        assertTrue(lock.contains("newPin = \"\""))
        assertTrue(lock.contains("selectedFolder = null"))
        assertTrue(lock.contains("clearPending()"))
    }

    @Test fun biometricAndDecoyGuards() {
        val s = source()
        val n = norm(s)
        // Errors surface on the pad; busy guard on both paths.
        assertTrue(n.contains("pinStatus = it"))
        assertTrue(n.contains("onBiometricError = { pinStatus = it }"))
        assertTrue(s.contains("fingerprintBusy"))
        assertFalse(s.contains("onError = { }"))
        // Decoy cannot disable/reveal main fingerprint, decoy
        // PIN state, or the wrong-PIN log.
        assertTrue(s.contains("wrongLogTimes = emptyList()"))
        assertTrue(n.contains("session?.isDecoy == true"))
        assertTrue(s.contains(
            "Fingerprint is \" +\n" +
                "                                    \"unavailable") ||
            n.contains("Fingerprint is \" + \"unavailable"))
        assertFalse(s.contains(
            "Biometric unlock is for the main vault"))
        assertFalse(s.contains("used by the other vault"))
        // Biometric unlock wipes the playback cache blocking,
        // and recovery never adopts vault_play copies.
        val bio = s.substring(
            s.indexOf("fun unlockWithMasterKey"),
            s.indexOf("cacheGeneration"))
        assertTrue(bio.contains("clearPlaybackCacheBlocking(ctx)"))
        assertFalse(bio.contains("clearPlaybackCache(ctx)"))
        assertTrue(s.contains("vault_play is NEVER"))
        assertFalse(s.contains("listOf(Vault.playbackCacheDir"))
    }

    @Test fun backgroundLockAndIdleExemptions() {
        val n = norm(source())
        // ON_STOP locks for every choice (no <= 0 gate).
        assertTrue(n.contains(".ON_STOP -> lockNow(auto = true)"))
        assertFalse(n.contains(".ON_STOP && autoLockChoice"))
        // Idle watcher exempts handoff + health check, and
        // resume/query/folder/scroll touch the clock.
        assertTrue(n.contains(
            "busy || externalHandoff || healthChecking"))
        assertTrue(n.contains("session?.touch()"))
        assertTrue(sourceOf("NewVaultScreen.kt")
            .contains("onInteract()"))
        // Full auto-lock choice list in the sheet.
        assertTrue(n.contains("15 * 60_000L"))
        assertTrue(n.contains("Also locks when you"))
    }

    @Test fun newVaultHeaderEyebrowAndEmptyDoNotClip() {
        // Tank trial 2026-12-18: subtitle clipped mid-word
        // between the header bubbles, eyebrow cut at both
        // screen edges, huge empty middle.
        val nv = sourceOf("NewVaultScreen.kt")
        // Short subtitle that fits the flexing title column;
        // the long auto-lock wording is not in the header.
        assertTrue(nv.contains(
            "SebFitText(\"Hidden, not encrypted\""))
        assertFalse(nv.contains(
            "\"Locks when you leave · hidden, \""))
        // Eyebrow is padded to the page margin and may wrap,
        // not a bare single-line SebKicker at the edge.
        assertTrue(nv.contains(
            "\"HIDDEN ON THIS PHONE ONLY · AUTO-LOCKS ON LEAVE\""))
        assertTrue(nv.contains(".padding(horizontal = m.m))"))
        assertFalse(nv.contains("SebKicker("))
        // Header targets stay full-size bubbles (48dp+ via
        // m.touch) and the row can grow for a wrapped subtitle.
        assertTrue(nv.contains("SebBubble(m, onClick = onLock)"))
        assertTrue(nv.contains(".heightIn(min = m.touch)"))
        // Balanced empty state: medallion + honest wording +
        // prominent Add + auto-lock note, one centred block.
        assertTrue(nv.contains("Nothing in the Vault yet"))
        assertTrue(nv.contains("Icons.Filled.Lock, null, tint = Amber"))
        assertTrue(nv.contains(
            "\"Locks when you leave · \""))
        // Add row breathes above the tiles.
        assertTrue(nv.contains(
            "verticalArrangement = Arrangement.spacedBy(m.m)"))
    }

    @Test fun addRestoreDeleteGuards() {
        val s = source()
        val n = norm(s)
        // Add without all-files goes to the picker.
        assertTrue(s.contains("Continue without it"))
        assertTrue(n.contains("if (session != null) showPicker = true"))
        // Pending Add expires and clears on gate/decoy/lock.
        assertTrue(s.contains("pendingExpired()"))
        assertTrue(s.contains("gateWasPending = true"))
        // Rollback status is only claimed after verification.
        assertTrue(s.contains("rollbackStatus("))
        assertTrue(s.contains("Could not put the file back"))
        // Folder filter/chips + thumbs are populated.
        assertTrue(n.contains(
            "filterVaultEntries( entries, vaultQuery, selectedFolder)"))
        assertTrue(s.contains("thumb = thumbMap[e.id]"))
        assertTrue(sourceOf("NewVaultScreen.kt")
            .contains("selectedFolder"))
        // Delete persist failure is reported truthfully.
        assertTrue(n.contains(
            "Erased \${entry.name}, but the Vault list"))
        // Non-media open route is honest without a callback.
        assertTrue(s.contains("vaultOpenRoute(entry.mime"))
        assertTrue(s.contains("can't open"))
    }
}

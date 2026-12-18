package com.ksra.sebplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Vault PIN 4-8 digits (v2.7.0: "الفولت خلي بينه لحد 8 أرقام
 * لاكن اليوزر 4 يس") + remodel guards: dynamic dots,
 * Confirm/Unlock from 4, auto-submit at 8, decoy same rule,
 * profile/user PIN still exactly 4, existing 4-digit Vault PINs
 * keep working, opaque never-black UI with a loading state,
 * Vault fingerprint + PIN fallback (profile PIN: no
 * fingerprint), throttling kept.
 */
class VaultPinLengthTest {

    private fun source(): String {
        val candidates = listOf(
            File("app/src/main/java/com/ksra/sebplayer/Vault.kt"),
            File("src/main/java/com/ksra/sebplayer/Vault.kt"),
            File("../app/src/main/java/com/ksra/sebplayer/Vault.kt"))
        return candidates.firstOrNull { it.exists() }?.readText()
            ?: error("Vault.kt not found from ${File(".").absolutePath}")
    }

    @Test fun vaultPinAcceptsFourToEightDigits() {
        assertEquals(4, Vault.PIN_MIN_LENGTH)
        assertEquals(8, Vault.PIN_MAX_LENGTH)
        for (pin in listOf("1234", "12345", "123456", "1234567",
            "12345678", "9073", "90731852")) {
            assertTrue(pin, Vault.isValidPin(pin))
            assertTrue(pin, Vault.canSubmitPin(pin))
        }
    }

    @Test fun vaultPinRejectsOutsideRangeAndNonDigits() {
        for (pin in listOf("", "1", "12", "123", "123456789",
            "1234567890", "12a4", "12 4", " 1234", "1234 ",
            "١٢٣٤")) {
            assertFalse(pin, Vault.isValidPin(pin))
            assertFalse(pin, Vault.canSubmitPin(pin))
        }
    }

    @Test fun autoSubmitOnlyAtEightDigits() {
        assertFalse(Vault.shouldAutoSubmitPin("1234"))
        assertFalse(Vault.shouldAutoSubmitPin("1234567"))
        assertTrue(Vault.shouldAutoSubmitPin("12345678"))
        assertFalse(Vault.shouldAutoSubmitPin("123456789"))
        assertFalse(Vault.shouldAutoSubmitPin("1234567a"))
    }

    @Test fun dynamicDotsGrowFromFourToEight() {
        assertEquals(4, vaultPinDotCount(0, legacy = false))
        assertEquals(4, vaultPinDotCount(3, legacy = false))
        assertEquals(4, vaultPinDotCount(4, legacy = false))
        assertEquals(5, vaultPinDotCount(5, legacy = false))
        assertEquals(6, vaultPinDotCount(6, legacy = false))
        assertEquals(7, vaultPinDotCount(7, legacy = false))
        assertEquals(8, vaultPinDotCount(8, legacy = false))
        // Legacy longer-than-8 entry grows past 8, capped.
        assertEquals(8, vaultPinDotCount(0, legacy = true))
        assertEquals(12, vaultPinDotCount(12, legacy = true))
        assertEquals(16, vaultPinDotCount(32, legacy = true))
    }

    @Test fun profilePinStaysExactlyFour() {
        // The user/profile rule is untouched by the Vault change.
        assertEquals(4, PIN_LENGTH)
        assertTrue(isFourDigitPin("1234"))
        assertFalse(isFourDigitPin("12345"))
        assertFalse(isFourDigitPin("12345678"))
        assertFalse(isFourDigitPin("123"))
        // And the Vault rule no longer delegates to it.
        val s = source()
        assertFalse(s.contains(
            "fun isValidPin(pin: String): Boolean = isFourDigitPin"))
        assertTrue(s.contains(
            "pin.length in PIN_MIN_LENGTH..PIN_MAX_LENGTH"))
    }

    @Test fun weakPinWarningCoversNewLengths() {
        assertTrue(Vault.isWeakPin("1111"))
        assertTrue(Vault.isWeakPin("11111111"))
        assertTrue(Vault.isWeakPin("12345678"))
        assertTrue(Vault.isWeakPin("87654321"))
        assertFalse(Vault.isWeakPin("90731852"))
        assertFalse(Vault.isWeakPin("9073"))
    }

    @Test fun setupDecoyChangeShareRuleUnlockUngated() {
        val s = source()
        // New PINs (main setup, decoy setup, change) all gate on
        // the same 4-8 rule; decoy is not a special length.
        assertEquals(2, Regex(
            "require\\(isValidPin\\(pin\\)\\)").findAll(s).count())
        assertTrue(s.contains("require(Vault.isValidPin(newPin))"))
        assertTrue(s.contains("PIN must be \$PIN_MIN_LENGTH " +
            "to \$PIN_MAX_LENGTH digits"))
        // Unlock itself is NOT length-gated: an existing 4-digit
        // PIN (and a legacy longer one) unwraps as before, with
        // lockout throttling still enforced first.
        val unlock = s.substring(
            s.indexOf("suspend fun unlock(ctx: Context"),
            s.indexOf("suspend fun verifyPin"))
        assertFalse(unlock.contains("isValidPin"))
        assertTrue(unlock.contains("enforceLockout(ctx)"))
        assertTrue(unlock.contains("recordFailure(ctx)"))
        // Legacy reset is offered only past 8 digits now
        // (whitespace-tolerant: v2.7.5 re-indented the check).
        assertTrue(Regex("pin\\.length >\\s+Vault\\.PIN_MAX_LENGTH")
            .containsMatchIn(s))
        assertTrue(s.contains("My PIN is longer than 8 digits"))
    }

    @Test fun padButtonsAndAutoSubmitWiring() {
        val s = source()
        assertTrue(s.contains("Vault.shouldAutoSubmitPin(pin)"))
        assertTrue(s.contains("Vault.canSubmitPin(pin)"))
        assertTrue(s.contains("vaultPinDotCount(pin.length, legacy)"))
        assertTrue(s.contains(
            "submitLabel = if (stage == 0) \"Continue\" else \"Confirm\""))
        assertTrue(s.contains("else \"Unlock\""))
        assertTrue(s.contains("\"Unlock with old PIN\""))
        assertTrue(s.contains("4 to 8 digits"))
        // No stale exactly-4 Vault copy remains.
        assertFalse(s.contains("Choose a 4-digit PIN"))
        assertFalse(s.contains("Enter your 4-digit PIN"))
        assertFalse(s.contains("same 4 digits"))
        // Vault fingerprint entry with PIN fallback.
        assertTrue(s.contains("Use fingerprint"))
        assertTrue(s.contains("Icons.Outlined.Lock"))
    }

    @Test fun opaqueSurfaceLoadingAndRemodelGuards() {
        val s = source()
        // v2.7.5 Vault spec surface: VaultBackdrop paints the
        // opaque spec gradient (sections 3-5 palette) behind
        // every phase; never the app Bg, never a translucent
        // dialog over a black scrim. The old lighter
        // 0xFF282631 surface is superseded by the spec palette.
        assertTrue(s.contains("VaultBackdrop(c)"))
        assertTrue(s.contains(
            "private fun VaultBackdrop(c: VaultCanvas)"))
        assertTrue(s.contains("VaultBgTop = Color(0xFF0C0C11)"))
        assertTrue(s.contains("VaultSurfaceTop = VaultBgTop"))
        assertFalse(s.contains("background(Bg)"))
        assertFalse(s.contains("Amber.copy(alpha = 0.08f)"))
        // Screenshots are allowed in the Vault (Shehab's
        // decision): only ever clear FLAG_SECURE there.
        assertTrue(s.contains("VaultWindow.setSecure(it, false)"))
        assertFalse(s.contains("VaultWindow.setSecure(it, true)"))
        assertTrue(s.contains("Screenshots are ALLOWED"))
        // Loading state instead of blank/false-empty after
        // unlock: the empty panel shows Opening Vault…
        assertTrue(s.contains("entriesLoading"))
        assertTrue(s.contains("Opening Vault…"))
        assertTrue(s.contains("private fun VaultEmptyPanel("))
        // Remodel: phase enter, item enter/exit, animated
        // transfer progress. The transfer/status card is
        // Open-phase only and also carries plain status
        // messages, not just busy transfers. VaultPill is
        // gone; quiet actions are VaultTextButton (48dp).
        assertTrue(s.contains("phaseEnter"))
        assertTrue(s.contains("else Modifier.animateItem()"))
        assertTrue(s.contains(
            "visible = phase == VaultPhase.Open &&"))
        assertTrue(s.contains("heightIn(min = 48.dp)"))
        assertTrue(s.contains("private fun VaultTextButton("))
        assertTrue(s.contains("guaranteed 48dp target"))
        // Entry alpha never starts at 0 (no blank first frame).
        assertFalse(s.contains("alpha = enter.value"))
        assertTrue(s.contains("alpha = 0.97f + 0.03f * enter.value"))
    }
}

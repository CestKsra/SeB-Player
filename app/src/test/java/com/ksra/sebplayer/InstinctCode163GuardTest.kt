package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class InstinctCode163GuardTest {
 private fun src(name: String) =
  File("src/main/java/com/ksra/sebplayer/$name").readText()

 @Test fun main10ProfileGate() {
  assertTrue(SebCodecGate.isMain10Profile(2))
  assertTrue(SebCodecGate.isMain10Profile(4096))
  assertTrue(SebCodecGate.isMain10Profile(4097))
  assertFalse(SebCodecGate.isMain10Profile(1))
  assertFalse(SebCodecGate.isMain10Profile(0))
  assertTrue(src("SebCodecGate.kt")
   .contains("isMain10Profile(hevcProfileIdc(format))"))
 }

 @Test fun decodingFailed4003Rule() {
  // Backrooms: 4003 at init, no frame yet -> software straight.
  assertTrue(SebCodecGate
   .decodingFailedIsCodecRejection(4003, true, false))
  assertTrue(SebCodecGate
   .decodingFailedIsCodecRejection(4003, false, true))
  // Mid-playback glitch, healthy file -> REBIND first.
  assertFalse(SebCodecGate
   .decodingFailedIsCodecRejection(4003, false, false))
  assertFalse(SebCodecGate
   .decodingFailedIsCodecRejection(4001, true, true))
  val s = src("PlayerActivity.kt")
  assertTrue(s.contains("decodingFailedIsCodecRejection("))
  // Error recovery banner must be visible, not black + ring.
  assertTrue(s.contains("repairActive = true\n        executeRepairStep(step,"))
 }

 @Test fun updateCacheFreshness() {
  val now = 1_000_000_000L
  // Cached 116, installed 160: never a verdict.
  assertFalse(Updater.cacheIsFresh(116, 160, now, now))
  // Newer but unstamped (pre-code163 cache): not fresh.
  assertFalse(Updater.cacheIsFresh(163, 160, 0L, now))
  // Newer and within TTL: fresh.
  assertTrue(Updater.cacheIsFresh(163, 160, now - 60_000, now))
  // Newer but older than 6h TTL: stale, refetch.
  assertFalse(Updater.cacheIsFresh(163, 160,
   now - Updater.CACHE_TTL_MS - 1, now))
  val u = src("Updater.kt")
  assertTrue(u.contains("Updater.cachedFresh(ctx)"))
  assertTrue(u.contains("\"cached_at\""))
  // Silent popup failure must leave a diagnostics trail.
  assertTrue(u.contains("recordCheck(ctx, \"ok versionCode="))
  assertTrue(u.contains("recordCheck(ctx, \"failed \""))
  val d = src("SebDiagnosticsAll.kt")
  assertTrue(d.contains("STALE cache, not a verdict"))
  assertTrue(d.contains("Last update check"))
  assertFalse(d.contains("up to date per cache"))
 }
}

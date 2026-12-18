package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode165GuardTest {
 @Test fun profileParsedNotFormatField() {
  assertEquals(2, SebCodecGate.profileIdcFromCodecs("hvc1.2.4.L153.B0"))
  assertEquals(1, SebCodecGate.profileIdcFromCodecs("hev1.1.6.L120.90"))
  assertEquals(-1, SebCodecGate.profileIdcFromCodecs(""))
  assertEquals(-1, SebCodecGate.profileIdcFromCodecs("avc1.640028"))
  assertEquals(2, SebCodecGate.profileIdcFromHvcC(byteArrayOf(1, 2, 0, 0)))
  assertEquals(1, SebCodecGate.profileIdcFromHvcC(byteArrayOf(1, 0x21)))
  assertEquals(-1, SebCodecGate.profileIdcFromHvcC(byteArrayOf(1)))
  assertEquals(-1, SebCodecGate.profileIdcFromHvcC(null))
  assertTrue(SebCodecGate.isMain10Profile(
   SebCodecGate.profileIdcFromCodecs("hvc1.2.4.L153.B0")))
  val s = File("src/main/java/com/ksra/sebplayer/SebCodecGate.kt")
   .readText()
  assertFalse(s.contains("isMain10Profile(format.profile)"))
  assertTrue(s.contains("hevcProfileIdc(format)"))
 }
}

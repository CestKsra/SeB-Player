package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode168GuardTest {
 @Test fun noPinSetBlockingUpdateCheck(){
  val x=File("src/main/res/xml/network_security_config.xml").readText()
  assertFalse(x.contains("<pin-set"))
  assertTrue(x.contains("cleartextTrafficPermitted=\"false\""))
 }
 @Test fun softwareDecoderRemembered(){
  val s=File("src/main/java/com/ksra/sebplayer/PlayerActivity.kt").readText()
  assertTrue(s.contains("DecoderMemory.record(ctx,"))
  assertTrue(s.contains("DecoderMemory.rememberedFile(ctx, uris[start])"))
  assertTrue(s.contains("DecoderMemory.rememberedClass(ctx, videoFormat)"))
  assertEquals("", DecoderMemory.codecClass(null))
 }
}

package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode161GuardTest {
 private fun src(n:String)=File("src/main/java/com/ksra/sebplayer/$n").readText()
 @Test fun unsupportedTrackSwitchesToSoftwareLikeVlc(){
  assertTrue(SebCodecGate.needsSoftwareFallback(true,false,false))
  assertFalse(SebCodecGate.needsSoftwareFallback(true,false,true))
  assertFalse(SebCodecGate.needsSoftwareFallback(true,true,false))
  assertFalse(SebCodecGate.needsSoftwareFallback(false,false,false))
  val s=src("PlayerActivity.kt")
  assertTrue(s.contains("needsSoftwareFallback"))
  assertTrue(s.indexOf("needsSoftwareFallback") <
      s.indexOf("cannot decode this video format"))
 }
 @Test fun ffmpegSoftwarePathExists(){
  val s=src("PlaybackService.kt")
  assertTrue(s.contains("NextRenderersFactory"))
  assertTrue(s.contains("EXTENSION_RENDERER_MODE_PREFER"))
 }
}

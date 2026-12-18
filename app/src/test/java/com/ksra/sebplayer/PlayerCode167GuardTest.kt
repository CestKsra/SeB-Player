package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode167GuardTest {
 @Test fun backrooms4003NotBlockedByPreviousFilmFrame(){
  val s=File("src/main/java/com/ksra/sebplayer/PlayerActivity.kt").readText()
  assertTrue(s.contains("val noFrameYet = frameEverFor != mediaId"))
  assertFalse(s.contains("!visibleTracker.frameEver"))
  assertTrue(s.contains("id.isNotEmpty() && id == currentMediaId()"))
  assertTrue(SebCodecGate.decodingFailedIsCodecRejection(4003,true,false))
 }
}

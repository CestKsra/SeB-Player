package com.ksra.sebplayer
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
class PlayerCode160GuardTest {
 private fun src(n:String)=File("src/main/java/com/ksra/sebplayer/$n").readText()
 @Test fun audioOnlyAndUnsupportedSayWhy(){
  val s=src("PlayerActivity.kt")
  assertTrue(s.contains("This file has audio only - no video picture"))
  assertTrue(s.contains("cannot decode this video format"))
  assertTrue(s.contains("isTrackSupported"))
 }
 @Test fun closestSyncAllSeeks(){
  val s=src("PlaybackService.kt")
  assertTrue(s.contains("SeekParameters.CLOSEST_SYNC"))
  assertTrue(!src("PlayerActivity.kt").contains("SeekParameters.EXACT"))
 }
}

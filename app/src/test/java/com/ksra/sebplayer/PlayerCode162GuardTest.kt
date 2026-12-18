package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode162GuardTest {
 @Test fun portraitFillAndSensorRotate(){
  val s=File("src/main/java/com/ksra/sebplayer/PlayerActivity.kt").readText()
  assertTrue(s.contains("val portraitFill = maxHeight > maxWidth && videoAspect > 1f"))
  assertTrue(s.contains("(modeSnapshot == 0 && portraitFill)"))
  assertTrue(s.contains("requiredSize(cw.dp, ch.dp)")) // code166 crop, ZOOM stretched
  assertTrue(s.contains(".SCREEN_ORIENTATION_SENSOR"))
 }
}

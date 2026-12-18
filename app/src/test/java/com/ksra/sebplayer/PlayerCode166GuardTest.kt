package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class PlayerCode166GuardTest {
 @Test fun portraitCropZoomNeverStretch(){
  val s=File("src/main/java/com/ksra/sebplayer/PlayerActivity.kt").readText()
  assertTrue(s.contains("val cropFill = modeSnapshot == 1 ||"))
  // code182/183: requiredSize container removed (it never
  // landed on the TextureView); single applyVideoTransform
  // authority crops on the live view size instead.
  assertFalse(s.contains("Modifier.requiredSize(cw.dp, ch.dp)"))
  assertTrue(s.contains("private fun applyVideoTransform("))
  assertTrue(s.contains("clipToBounds()"))
  // code176: ZOOM only on SurfaceView path; TextureView crops
  // by buffer transform (ZOOM stretched there, code166).
  assertTrue(s.contains("RenderPath.TEXTURE_VIEW ->"))
  // landscape Fit normal: full screen + FIT
  assertTrue(s.contains("Modifier.fillMaxSize()"))
  assertTrue(s.contains("RESIZE_MODE_FIT"))
  assertTrue(s.contains(".SCREEN_ORIENTATION_SENSOR"))
  assertTrue(s.contains("val targetResize = when {"))
 }
 @Test fun cropMathOverflowsPortraitKeepsAspect(){
  // 720x1640 portrait, 2.4:1 film: height full, width overflows, ratio true
  val (w,h)=AspectMath.size(1,720f,1640f,2.4f)
  assertEquals(1640f,h,0.01f); assertTrue(w>720f)
  assertEquals(2.4f,w/h,0.001f)
 }
 @Test fun seekFreezeRecoversFastAndResumes(){
  val s=File("src/main/java/com/ksra/sebplayer/PlayerActivity.kt").readText()
  assertTrue(s.contains("const val SEEK_GRACE_MS = 2_500L"))
  // code171+: resume is playWhenReady + play() in a block.
  assertTrue(s.contains("if (wasPlaying) {"))
  assertTrue(s.contains("player?.playWhenReady = true"))
  assertTrue(s.contains("player?.play()"))
  assertEquals(2500L, seekStallThresholdMs(1000L))
  assertFalse(seekGraceActive(2600L))
 }
}

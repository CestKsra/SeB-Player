package com.ksra.sebplayer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
class BooksCode164GuardTest {
 @Test fun instinctBooksHomeFix() {
  val h = File("src/main/java/com/ksra/sebplayer/BooksHome.kt")
   .readText()
  // Title block sized by the text engine (minLines), not a dp/sp
  // height that clipped descenders or left a hole.
  assertTrue(h.contains("minLines = 2, maxLines = 2"))
  // code183: the banned form survives only in a comment
  // explaining why; check code lines, not comments.
  val code = h.lines().filterNot {
   it.trimStart().startsWith("//") }.joinToString("\n")
  assertFalse(code.contains("17.sp.toDp() * 2"))
  // Every shelf column same height: boards/names/counts share
  // one baseline while the row scrolls.
  assertTrue(h.contains("private val SPINE_SLOT = 150.dp"))
  assertTrue(h.contains("Box(Modifier.height(SPINE_SLOT),"))
  assertTrue(h.contains("contentAlignment = Alignment.BottomCenter"))
 }
}

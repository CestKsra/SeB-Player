package com.ksra.sebplayer
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
class BooksCode156GuardTest {
 private fun read(n:String)=listOf(File("app/src/main/java/com/ksra/sebplayer/$n"),File("src/main/java/com/ksra/sebplayer/$n")).first{it.exists()}.readText()
 @Test fun instinctBooksFix(){val h=read("BooksHome.kt");assertTrue(h.contains("remember(b) { bookFileKind(b) }"));assertTrue(h.contains("minLines = 2, maxLines = 2"));val b=read("Books.kt");assertTrue(b.contains("coverMissCache"));assertTrue(b.contains("rememberCoverMiss(book.id)"))}
}

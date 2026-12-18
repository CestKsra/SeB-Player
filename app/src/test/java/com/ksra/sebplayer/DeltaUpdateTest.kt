package com.ksra.sebplayer

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.zip.Adler32

/**
 * Delta/patch updates phase 1: real behaviour tests for the
 * VCDIFF decoder (hand-built RFC 3284 bytes: ADD/RUN/COPY with
 * SELF/HERE/NEAR/SAME, double instructions, app header, target
 * windows, malformed rejection) and for manifest patches[]
 * parsing/selection. Device behaviour is NOT covered here.
 */
class DeltaUpdateTest {

    // ---------------------------------------------------- builders
    private fun varint(n: Long): ByteArray {
        val parts = mutableListOf<Byte>()
        var v = n
        parts.add((v and 0x7F).toByte()); v = v ushr 7
        while (v > 0) {
            parts.add(((v and 0x7F) or 0x80).toByte()); v = v ushr 7
        }
        return parts.reversed().toByteArray()
    }

    private fun window(
        target: ByteArray, data: ByteArray, inst: ByteArray,
        addr: ByteArray, srcLen: Long? = null, srcPos: Long = 0,
        targetSeg: Boolean = false, adler: Boolean = true,
        deltaInd: Int = 0
    ): ByteArray {
        val winInd = (if (srcLen == null) 0 else if (targetSeg) 2 else 1) or
            (if (adler) 4 else 0)
        var body = varint(target.size.toLong()) +
            byteArrayOf(deltaInd.toByte())
        if (adler) {
            val a = Adler32(); a.update(target)
            body += byteArrayOf(
                (a.value ushr 24).toByte(), (a.value ushr 16).toByte(),
                (a.value ushr 8).toByte(), a.value.toByte())
        }
        body += varint(data.size.toLong()) + varint(inst.size.toLong()) +
            varint(addr.size.toLong()) + data + inst + addr
        var out = byteArrayOf(winInd.toByte())
        if (srcLen != null) out += varint(srcLen) + varint(srcPos)
        return out + varint(body.size.toLong()) + body
    }

    private fun patch(vararg windows: ByteArray, hdr: Int = 0,
                      hdrExtra: ByteArray = byteArrayOf()): ByteArray =
        byteArrayOf(0xD6.toByte(), 0xC3.toByte(), 0xC4.toByte(), 0,
            hdr.toByte()) + hdrExtra +
            windows.fold(byteArrayOf()) { acc, w -> acc + w }

    private fun expectBad(source: ByteArray, patch: ByteArray) {
        try {
            Vcdiff.applyBytes(source, patch)
            fail("malformed patch was accepted")
        } catch (e: Vcdiff.FormatException) {
            // expected
        }
    }

    // ------------------------------------------------------ varint
    @Test fun varintDecodes() {
        fun dec(bytes: ByteArray): Long = Vcdiff.Cursor(bytes).varint()
        assertEquals(0L, dec(byteArrayOf(0)))
        assertEquals(127L, dec(byteArrayOf(0x7F)))
        assertEquals(128L, dec(byteArrayOf(0x81.toByte(), 0)))
        assertEquals(300L, dec(varint(300)))
        // RFC 3284 section 2 example: 123456789 = BA EF 9A 15
        assertEquals(123456789L, dec(byteArrayOf(
            0xBA.toByte(), 0xEF.toByte(), 0x9A.toByte(), 0x15)))
        assertEquals(80_982_611L, dec(varint(80_982_611L)))
    }

    @Test fun varintRejectsTruncatedAndOverflow() {
        try {
            Vcdiff.Cursor(byteArrayOf(0x81.toByte())).varint()
            fail("truncated varint accepted")
        } catch (e: Vcdiff.FormatException) { }
        try {
            Vcdiff.Cursor(ByteArray(12) { 0xFF.toByte() }).varint()
            fail("overflowing varint accepted")
        } catch (e: Vcdiff.FormatException) { }
    }

    // ------------------------------------------------- instructions
    @Test fun addOnlyNoSource() {
        // ADD size 5 = opcode 1+5; data "hello"
        val p = patch(window("hello".toByteArray(),
            "hello".toByteArray(), byteArrayOf(6), byteArrayOf()))
        assertArrayEquals("hello".toByteArray(),
            Vcdiff.applyBytes(byteArrayOf(), p))
    }

    @Test fun addCodedSize() {
        val data = ByteArray(100) { it.toByte() }
        // ADD size 0 (coded) = opcode 1, then varint size
        val p = patch(window(data, data,
            byteArrayOf(1) + varint(100), byteArrayOf()))
        assertArrayEquals(data, Vcdiff.applyBytes(byteArrayOf(), p))
    }

    @Test fun runInstruction() {
        // RUN = opcode 0, varint size, one data byte
        val p = patch(window(ByteArray(10) { 'z'.code.toByte() },
            byteArrayOf('z'.code.toByte()),
            byteArrayOf(0) + varint(10), byteArrayOf()))
        assertArrayEquals(ByteArray(10) { 'z'.code.toByte() },
            Vcdiff.applyBytes(byteArrayOf(), p))
    }

    @Test fun copySelfCodedAndFixedSize() {
        val source = "abcdefgh".toByteArray()
        // COPY mode SELF size coded = opcode 19, varint 8, addr 0
        val coded = patch(window(source, byteArrayOf(),
            byteArrayOf(19) + varint(8), varint(0), srcLen = 8))
        assertArrayEquals(source, Vcdiff.applyBytes(source, coded))
        // COPY mode SELF size 4 = opcode 19+1, addr 2
        val fixed = patch(window("cdef".toByteArray(), byteArrayOf(),
            byteArrayOf(20), varint(2), srcLen = 8))
        assertArrayEquals("cdef".toByteArray(),
            Vcdiff.applyBytes(source, fixed))
    }

    @Test fun copyHereWithOverlap() {
        val source = "abcd".toByteArray()
        // ADD 2 "xy" (opcode 3), then COPY HERE size coded
        // (opcode 35) size 4: here=4+2=6, encoded addr 2 -> addr 4,
        // copying "xy" with overlap -> "xyxy"
        val p = patch(window("xyxyxy".toByteArray(),
            "xy".toByteArray(),
            byteArrayOf(3, 35) + varint(4), varint(2), srcLen = 4))
        assertArrayEquals("xyxyxy".toByteArray(),
            Vcdiff.applyBytes(source, p))
    }

    @Test fun copyNear() {
        val source = ByteArray(64) { it.toByte() }
        // COPY SELF size 4 addr 10 (opcode 20) -> near[0]=10
        // COPY NEAR(0) size 4 (opcode 51+1=52), delta 4 -> addr 14
        val p = patch(window(
            source.copyOfRange(10, 14) + source.copyOfRange(14, 18),
            byteArrayOf(), byteArrayOf(20, 52),
            varint(10) + varint(4), srcLen = 64))
        assertArrayEquals(
            source.copyOfRange(10, 14) + source.copyOfRange(14, 18),
            Vcdiff.applyBytes(source, p))
    }

    @Test fun copySame() {
        val source = ByteArray(512) { (it % 251).toByte() }
        // COPY SELF size 4 addr 300 -> same[300]=300
        // COPY SAME mode 7 (slot 300 = 1*256+44) size 4:
        // opcode 131+1=132, addr byte 44
        val expected = source.copyOfRange(300, 304) +
            source.copyOfRange(300, 304)
        val p = patch(window(expected, byteArrayOf(),
            byteArrayOf(20, 132.toByte()), varint(300) + byteArrayOf(44),
            srcLen = 512))
        assertArrayEquals(expected, Vcdiff.applyBytes(source, p))
    }

    @Test fun doubleInstructions() {
        val source = "abcd".toByteArray()
        // Opcode 163 = ADD 1 + COPY 4 mode SELF; data "Q", addr 0
        val addCopy = patch(window("Qabcd".toByteArray(),
            "Q".toByteArray(), byteArrayOf(163.toByte()), varint(0),
            srcLen = 4))
        assertArrayEquals("Qabcd".toByteArray(),
            Vcdiff.applyBytes(source, addCopy))
        // Opcode 247 = COPY 4 mode SELF + ADD 1; addr 0, data "Q"
        val copyAdd = patch(window("abcdQ".toByteArray(),
            "Q".toByteArray(), byteArrayOf(247.toByte()), varint(0),
            srcLen = 4))
        assertArrayEquals("abcdQ".toByteArray(),
            Vcdiff.applyBytes(source, copyAdd))
    }

    @Test fun targetSegmentWindow() {
        // Window 1: ADD "hello world" (opcode 1+11=12), no source.
        // Window 2: VCD_TARGET segment [0,11), COPY SELF 11 @0.
        val text = "hello world".toByteArray()
        val p = patch(
            window(text, text, byteArrayOf(12), byteArrayOf()),
            window(text, byteArrayOf(),
                byteArrayOf(19) + varint(11), varint(0),
                srcLen = 11, targetSeg = true))
        assertArrayEquals(text + text,
            Vcdiff.applyBytes(byteArrayOf(), p))
    }

    @Test fun appHeaderSkippedAndNoChecksumWindow() {
        val appHeader = "xdelta3".toByteArray()
        val p = patch(
            window("hi".toByteArray(), "hi".toByteArray(),
                byteArrayOf(3), byteArrayOf(), adler = false),
            hdr = 0x04, hdrExtra = varint(appHeader.size.toLong()) +
                appHeader)
        assertArrayEquals("hi".toByteArray(),
            Vcdiff.applyBytes(byteArrayOf(), p))
    }

    @Test fun emptyTarget() {
        val p = patch(window(byteArrayOf(), byteArrayOf(),
            byteArrayOf(), byteArrayOf(), srcLen = 4))
        assertArrayEquals(byteArrayOf(),
            Vcdiff.applyBytes("abcd".toByteArray(), p))
    }

    // ---------------------------------------------------- malformed
    @Test fun malformedRejected() {
        val source = "abcdefgh".toByteArray()
        val good = patch(window(source, byteArrayOf(),
            byteArrayOf(19) + varint(8), varint(0), srcLen = 8))
        expectBad(source, byteArrayOf())                     // empty
        expectBad(source, good.copyOf().also { it[0] = 0 })  // magic
        expectBad(source, good.copyOf(good.size - 2))        // truncated
        expectBad(source, good + byteArrayOf(0x7F))          // trailing
        // Secondary compressor id != 0
        expectBad(source, patch(window(source, byteArrayOf(),
            byteArrayOf(19) + varint(8), varint(0), srcLen = 8),
            hdr = 0x01, hdrExtra = byteArrayOf(1)))
        // Custom code table
        expectBad(source, patch(window(source, byteArrayOf(),
            byteArrayOf(19) + varint(8), varint(0), srcLen = 8),
            hdr = 0x02))
        // Delta_Indicator compression bit (VCD_DATACOMP)
        expectBad(source, patch(window(source, byteArrayOf(),
            byteArrayOf(19) + varint(8), varint(0), srcLen = 8,
            deltaInd = 1)))
        // Adler-32 mismatch: claim target "abcd" but COPY "efgh"
        expectBad(source, patch(window("abcd".toByteArray(),
            byteArrayOf(), byteArrayOf(20), varint(4), srcLen = 8)))
        // COPY address not yet available (addr == here)
        expectBad(source, patch(window("abcd".toByteArray(),
            byteArrayOf(), byteArrayOf(20), varint(8), srcLen = 8)))
        // Instruction overruns target window (ADD 5 into 4)
        expectBad(source, patch(window("abcd".toByteArray(),
            "abcde".toByteArray(), byteArrayOf(6), byteArrayOf())))
        // Source segment beyond source file
        expectBad(source, patch(window("abcd".toByteArray(),
            byteArrayOf(), byteArrayOf(20), varint(0), srcLen = 99)))
        // Unconsumed instruction bytes
        expectBad(source, patch(window("ab".toByteArray(),
            "ab".toByteArray(), byteArrayOf(3, 3), byteArrayOf())))
    }

    // ----------------------------------------------------- manifest
    private val shaA = "a".repeat(64)
    private val shaB = "b".repeat(64)
    private val shaC = "c".repeat(64)

    private fun manifestJson(patches: String): JSONObject = JSONObject(
        """{"versionCode":140,"versionName":"2.70","notes":"n",
           "apks":{"arm64-v8a":{"apkUrl":"https://x.example/seb.apk",
           "sha256":"$shaA","sizeBytes":80000000,
           "patches":$patches}}}""")

    @Test fun manifestPerAbiPatchesParsed() {
        val m = Updater.parseManifestJson(manifestJson(
            """[{"fromVersionCode":139,"fromSha256":"$shaB",
                "patchUrl":"https://x.example/p.vcdiff",
                "patchSizeBytes":8000000,"patchSha256":"$shaC"}]"""),
            listOf("arm64-v8a"))
        assertEquals(140L, m.versionCode)
        assertEquals(1, m.patches.size)
        assertEquals(139L, m.patches[0].fromVersionCode)
        assertEquals(shaB, m.patches[0].fromSha256)
        assertEquals(8_000_000L, m.patches[0].patchSizeBytes)
    }

    @Test fun manifestLegacyShapeStillWorks() {
        val m = Updater.parseManifestJson(JSONObject(
            """{"versionCode":140,"versionName":"2.70",
               "apkUrl":"https://x.example/seb.apk",
               "sha256":"$shaA","sizeBytes":80000000}"""),
            listOf("arm64-v8a"))
        assertTrue(m.patches.isEmpty())
        assertEquals("https://x.example/seb.apk", m.apkUrl)
    }

    @Test fun invalidPatchEntriesDroppedNotFatal() {
        val m = Updater.parseManifestJson(manifestJson(
            """[{"fromVersionCode":139,"fromSha256":"$shaB",
                "patchUrl":"http://x.example/p","patchSizeBytes":10,
                "patchSha256":"$shaC"},
               {"fromVersionCode":139,"patchUrl":"https://x.example/p",
                "patchSizeBytes":10,"patchSha256":"$shaC"},
               {"fromVersionCode":138,"fromSha256":"$shaB",
                "patchUrl":"https://x.example/p","patchSizeBytes":0,
                "patchSha256":"$shaC"},
               {"fromVersionCode":137,"fromSha256":"$shaB",
                "patchUrl":"https://x.example/p","patchSizeBytes":10,
                "patchSha256":"nothex"},
               {"fromVersionCode":136,"fromSha256":"$shaB",
                "patchUrl":"https://x.example/ok","patchSizeBytes":10,
                "patchSha256":"$shaC"}]"""),
            listOf("arm64-v8a"))
        assertEquals(listOf(136L), m.patches.map { it.fromVersionCode })
    }

    @Test fun patchSelection() {
        val m = Updater.parseManifestJson(manifestJson(
            """[{"fromVersionCode":139,"fromSha256":"$shaB",
                "patchUrl":"https://x.example/big","patchSizeBytes":9000000,
                "patchSha256":"$shaC"},
               {"fromVersionCode":139,"fromSha256":"$shaB",
                "patchUrl":"https://x.example/small","patchSizeBytes":8000000,
                "patchSha256":"$shaC"},
               {"fromVersionCode":138,"fromSha256":"$shaB",
                "patchUrl":"https://x.example/old","patchSizeBytes":7000000,
                "patchSha256":"$shaC"}]"""),
            listOf("arm64-v8a"))
        with(Updater) {
            // Smallest patch for the installed version wins.
            assertEquals(8_000_000L, m.patchFor(139)?.patchSizeBytes)
            // Exact installed-APK hash required when known.
            assertEquals(8_000_000L,
                m.patchFor(139, shaB)?.patchSizeBytes)
            assertNull(m.patchFor(139, shaA))
            // No patch from other versions.
            assertNull(m.patchFor(140))
        }
        // A patch no smaller than the full APK is never chosen.
        val huge = m.copy(patches = listOf(Updater.Patch(
            139, shaB, "https://x.example/huge", 80_000_000, shaC)))
        with(Updater) { assertNull(huge.patchFor(139)) }
    }

    @Test fun patchesJsonRoundTrip() {
        val patches = listOf(Updater.Patch(
            139, shaB, "https://x.example/p", 123, shaC))
        val back = Updater.parsePatches(Updater.patchesToJson(patches))
        assertEquals(patches, back)
    }
}

package com.ksra.sebplayer

import kotlinx.coroutines.CancellationException
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.zip.Adler32

/**
 * Pure-Kotlin VCDIFF (RFC 3284) decoder for delta/patch updates.
 *
 * Supports exactly what tools/make_patch.py emits, plus the parts
 * of standard xdelta3 output that need no extra machinery:
 *  - header magic D6 C3 C4 00; xdelta3 app header skipped
 *  - default code table (s_near=4, s_same=3), double instructions
 *  - VCD_SOURCE / VCD_TARGET / no-source windows
 *  - xdelta3 window Adler-32 checksum (Win_Indicator bit 0x04),
 *    verified when present
 *  - ADD / RUN / COPY with SELF / HERE / NEAR / SAME address modes,
 *    including overlapping target COPYs
 * Rejected (throws [FormatException], caller falls back to a full
 * download): secondary compression (VCD_DECOMPRESS id != 0 or any
 * Delta_Indicator compression bit), custom code tables, unknown
 * indicator bits, and anything malformed or out of bounds.
 *
 * Memory is windowed: one target window (capped at [MAX_WINDOW])
 * plus that window's data/instruction/address sections. The source
 * APK is random-accessed, never loaded whole.
 */
object Vcdiff {
    class FormatException(message: String) : IOException(message)

    private const val MAX_WINDOW = 32L * 1024 * 1024
    private const val MAX_DELTA = 128L * 1024 * 1024
    private const val S_NEAR = 4
    private const val S_SAME = 3

    private const val NOOP = 0
    private const val ADD = 1
    private const val RUN = 2
    private const val COPY = 3

    /** Bounded cursor over one patch section; also the varint
     *  reader the unit tests exercise directly. */
    internal class Cursor(val buf: ByteArray) {
        var pos = 0
            private set
        val remaining: Int get() = buf.size - pos

        fun byte(): Int {
            if (pos >= buf.size) throw FormatException("unexpected end of patch")
            return buf[pos++].toInt() and 0xFF
        }

        /** RFC 3284 base-128 varint, most significant digit first. */
        fun varint(): Long {
            var result = 0L
            repeat(10) {
                val b = byte()
                if (result > (1L shl 56))
                    throw FormatException("varint overflow")
                result = (result shl 7) or (b and 0x7F).toLong()
                if (b and 0x80 == 0) return result
            }
            throw FormatException("varint too long")
        }

        fun bytes(n: Int): ByteArray {
            if (n < 0 || n > remaining)
                throw FormatException("unexpected end of patch")
            val out = buf.copyOfRange(pos, pos + n)
            pos += n
            return out
        }
    }

    /** One code-table entry: two (type, size, mode) instructions.
     *  size 0 means the size is coded separately in the stream. */
    internal class Entry(
        val type1: Int, val size1: Int, val mode1: Int,
        val type2: Int, val size2: Int, val mode2: Int)

    internal val CODE_TABLE: Array<Entry> = buildDefaultCodeTable()

    private fun buildDefaultCodeTable(): Array<Entry> {
        // RFC 3284 section 5.6. Ranges with two varying fields are
        // nested loops, first field outermost.
        val table = arrayOfNulls<Entry>(256)
        table[0] = Entry(RUN, 0, 0, NOOP, 0, 0)
        var idx = 1
        for (size in listOf(0) + (1..17).toList())           // 1..18 ADD
            table[idx++] = Entry(ADD, size, 0, NOOP, 0, 0)
        for (mode in 0..8)                                   // 19..162 COPY
            for (size in listOf(0) + (4..18).toList())
                table[idx++] = Entry(COPY, size, mode, NOOP, 0, 0)
        for (mode in 0..5)                                   // 163..234
            for (addSize in 1..4)
                for (copySize in 4..6)
                    table[idx++] = Entry(ADD, addSize, 0, COPY, copySize, mode)
        for (mode in 6..8)                                   // 235..246
            for (addSize in 1..4)
                table[idx++] = Entry(ADD, addSize, 0, COPY, 4, mode)
        for (mode in 0..8)                                   // 247..255
            table[idx++] = Entry(COPY, 4, mode, ADD, 1, 0)
        check(idx == 256)
        return Array(256) { table[it]!! }
    }

    /** RFC 3284 address cache (near + same), reset per window. */
    internal class AddrCache {
        private val near = LongArray(S_NEAR)
        private var nextSlot = 0
        private val same = LongArray(S_SAME * 256)

        fun update(addr: Long) {
            near[nextSlot] = addr
            nextSlot = (nextSlot + 1) % S_NEAR
            same[(addr % (S_SAME * 256)).toInt()] = addr
        }

        fun decode(mode: Int, here: Long, addr: Cursor): Long {
            val result = when {
                mode == 0 -> addr.varint()                   // SELF
                mode == 1 -> here - addr.varint()            // HERE
                mode in 2 until 2 + S_NEAR ->                // NEAR
                    near[mode - 2] + addr.varint()
                mode in 2 + S_NEAR until 2 + S_NEAR + S_SAME -> // SAME
                    same[(mode - (2 + S_NEAR)) * 256 + addr.byte()]
                else -> throw FormatException("bad COPY address mode $mode")
            }
            if (result < 0) throw FormatException("negative COPY address")
            update(result)
            return result
        }
    }

    /**
     * Reconstruct the target file from [source] + [patch] into
     * [out] (created/truncated). Returns bytes written. Throws
     * [FormatException] on any malformed/unsupported patch and
     * [CancellationException] when [isCancelled] turns true; on
     * either, [out] holds partial data and must be discarded.
     * When [expectedSize] > 0 the output must match it exactly.
     */
    fun apply(source: File, patch: File, out: File,
              expectedSize: Long = -1,
              isCancelled: () -> Boolean = { false }): Long {
        RandomAccessFile(source, "r").use { src ->
            RandomAccessFile(out, "rw").use { dst ->
                dst.setLength(0)
                BufferedInputStream(FileInputStream(patch)).use { input ->
                    return decode(
                        sourceLen = src.length(),
                        sourceRead = { pos, buf, off, len ->
                            src.seek(pos); src.readFully(buf, off, len) },
                        targetRead = { pos, buf, off, len ->
                            val cur = dst.filePointer
                            dst.seek(pos); dst.readFully(buf, off, len)
                            dst.seek(cur) },
                        patch = input,
                        out = object : OutputStream() {
                            override fun write(b: Int) = dst.write(b)
                            override fun write(b: ByteArray, off: Int, len: Int) =
                                dst.write(b, off, len)
                        },
                        expectedSize = expectedSize,
                        isCancelled = isCancelled)
                }
            }
        }
    }

    /** In-memory variant for unit tests. */
    internal fun applyBytes(source: ByteArray, patch: ByteArray): ByteArray {
        val sink = ByteArrayOutputStream()
        decode(
            sourceLen = source.size.toLong(),
            sourceRead = { pos, buf, off, len ->
                System.arraycopy(source, pos.toInt(), buf, off, len) },
            targetRead = { pos, buf, off, len ->
                System.arraycopy(sink.toByteArray(), pos.toInt(), buf, off, len) },
            patch = patch.inputStream(),
            out = sink,
            expectedSize = -1,
            isCancelled = { false })
        return sink.toByteArray()
    }

    private fun decode(
        sourceLen: Long,
        sourceRead: (Long, ByteArray, Int, Int) -> Unit,
        targetRead: (Long, ByteArray, Int, Int) -> Unit,
        patch: InputStream,
        out: OutputStream,
        expectedSize: Long,
        isCancelled: () -> Boolean
    ): Long {
        val reader = StreamReader(patch)
        val magic = reader.bytes(4)
        if (!magic.contentEquals(byteArrayOf(
                0xD6.toByte(), 0xC3.toByte(), 0xC4.toByte(), 0)))
            throw FormatException("bad VCDIFF magic")
        val hdr = reader.byte()
        if (hdr and 0x07.inv() != 0)
            throw FormatException("unknown header indicator bits")
        if (hdr and 0x01 != 0 && reader.byte() != 0)         // VCD_DECOMPRESS
            throw FormatException("secondary compressor not supported")
        if (hdr and 0x02 != 0)                               // VCD_CODETABLE
            throw FormatException("custom code table not supported")
        if (hdr and 0x04 != 0) {                             // xdelta app header
            val len = reader.varint()
            if (len > MAX_DELTA) throw FormatException("app header too large")
            reader.skipFully(len)
        }

        var totalWritten = 0L
        var windows = 0
        while (true) {
            val first = reader.readOrEof()
            if (first < 0) break
            if (isCancelled()) throw CancellationException("patch apply cancelled")
            val winInd = first
            if (winInd and 0x07.inv() != 0 ||
                (winInd and 0x01 != 0 && winInd and 0x02 != 0))
                throw FormatException("bad window indicator")
            var srcLen = 0L
            var srcPos = 0L
            if (winInd and 0x03 != 0) {
                srcLen = reader.varint()
                srcPos = reader.varint()
            }
            val deltaLen = reader.varint()
            if (deltaLen > MAX_DELTA)
                throw FormatException("delta encoding too large")
            val deltaStart = reader.consumed
            val targetLen = reader.varint()
            if (targetLen > MAX_WINDOW)
                throw FormatException("target window too large")
            if (expectedSize > 0 && totalWritten + targetLen > expectedSize)
                throw FormatException("output larger than expected")
            val deltaInd = reader.byte()
            if (deltaInd != 0)
                throw FormatException("secondary compression not supported")
            var adler: Long? = null
            if (winInd and 0x04 != 0) {                      // xdelta checksum
                val b = reader.bytes(4)
                adler = ((b[0].toLong() and 0xFF) shl 24) or
                    ((b[1].toLong() and 0xFF) shl 16) or
                    ((b[2].toLong() and 0xFF) shl 8) or
                    (b[3].toLong() and 0xFF)
            }
            val dataLen = reader.varint()
            val instLen = reader.varint()
            val addrLen = reader.varint()
            if (dataLen > deltaLen || instLen > deltaLen || addrLen > deltaLen)
                throw FormatException("window section larger than delta")
            val data = Cursor(reader.bytes(dataLen.toInt()))
            val inst = Cursor(reader.bytes(instLen.toInt()))
            val addr = Cursor(reader.bytes(addrLen.toInt()))
            if (reader.consumed - deltaStart != deltaLen)
                throw FormatException("delta encoding length mismatch")

            // Source segment accessor: reads [segPos, segPos+len)
            // of the segment into the window being built.
            val segRead: (Long, ByteArray, Int, Int) -> Unit = when {
                winInd and 0x01 != 0 -> {                    // VCD_SOURCE
                    if (srcPos + srcLen > sourceLen || srcPos < 0)
                        throw FormatException("source segment out of range")
                    ({ pos, buf, off, len ->
                        sourceRead(srcPos + pos, buf, off, len) })
                }
                winInd and 0x02 != 0 -> {                    // VCD_TARGET
                    if (srcPos + srcLen > totalWritten || srcPos < 0)
                        throw FormatException("target segment out of range")
                    ({ pos, buf, off, len ->
                        targetRead(srcPos + pos, buf, off, len) })
                }
                else -> {
                    srcLen = 0
                    ({ _, _, _, _ ->
                        throw FormatException("COPY with no source segment") })
                }
            }

            val window = ByteArray(targetLen.toInt())
            var produced = 0
            val cache = AddrCache()
            var instCount = 0
            while (produced < targetLen) {
                if (++instCount and 0xFFF == 0 && isCancelled())
                    throw CancellationException("patch apply cancelled")
                val entry = CODE_TABLE[inst.byte()]
                for (slot in 0..1) {
                    val type = if (slot == 0) entry.type1 else entry.type2
                    if (type == NOOP) continue
                    var size = if (slot == 0) entry.size1 else entry.size2
                    val mode = if (slot == 0) entry.mode1 else entry.mode2
                    if (size == 0) {
                        val coded = inst.varint()
                        if (coded > targetLen)
                            throw FormatException("instruction size too large")
                        size = coded.toInt()
                    }
                    if (size <= 0 || produced + size > targetLen)
                        throw FormatException(
                            "instruction overruns target window")
                    when (type) {
                        ADD -> {
                            val bytes = data.bytes(size)
                            System.arraycopy(bytes, 0, window, produced, size)
                            produced += size
                        }
                        RUN -> {
                            val b = data.byte().toByte()
                            window.fill(b, produced, produced + size)
                            produced += size
                        }
                        COPY -> {
                            val here = srcLen + produced
                            val a = cache.decode(mode, here, addr)
                            if (a >= here)
                                throw FormatException(
                                    "COPY address not yet available")
                            copyInto(window, produced, a, size,
                                srcLen, segRead)
                            produced += size
                        }
                        else -> throw FormatException(
                            "bad instruction type $type")
                    }
                }
            }
            if (inst.remaining != 0 || data.remaining != 0 ||
                addr.remaining != 0)
                throw FormatException("unconsumed bytes in window sections")
            if (adler != null) {
                val check = Adler32()
                check.update(window)
                if (check.value != adler)
                    throw FormatException("window Adler-32 mismatch")
            }
            out.write(window)
            totalWritten += targetLen
            windows++
        }
        if (windows == 0) throw FormatException("patch has no windows")
        if (expectedSize > 0 && totalWritten != expectedSize)
            throw FormatException("output size mismatch")
        out.flush()
        return totalWritten
    }

    /** Copy [size] bytes from superstring address [addr] (source
     *  segment followed by the window built so far) into
     *  [window] at [produced]. Overlap into the bytes being
     *  written replicates byte-by-byte, per RFC 3284. */
    private fun copyInto(window: ByteArray, produced: Int, addr: Long,
                         size: Int, srcLen: Long,
                         segRead: (Long, ByteArray, Int, Int) -> Unit) {
        var done = 0
        while (done < size) {
            val p = addr + done
            val dest = produced + done
            when {
                p < srcLen -> {
                    val chunk = minOf((size - done).toLong(), srcLen - p).toInt()
                    segRead(p, window, dest, chunk)
                    done += chunk
                }
                else -> {
                    val tp = (p - srcLen).toInt()
                    val available = dest - tp
                    if (available <= 0)
                        throw FormatException("COPY address not yet available")
                    if (available >= size - done) {
                        System.arraycopy(window, tp, window, dest, size - done)
                        done = size
                    } else {
                        // Periodic overlap: replicate byte by byte.
                        for (i in done until size)
                            window[produced + i] =
                                window[(addr + i - srcLen).toInt()]
                        done = size
                    }
                }
            }
        }
    }

    /** Sequential patch reader tracking consumed bytes so window
     *  delta lengths can be verified exactly. */
    private class StreamReader(private val input: InputStream) {
        var consumed = 0L
            private set

        fun readOrEof(): Int {
            val b = input.read()
            if (b >= 0) consumed++
            return b
        }

        fun byte(): Int {
            val b = readOrEof()
            if (b < 0) throw FormatException("unexpected end of patch")
            return b
        }

        fun varint(): Long {
            var result = 0L
            repeat(10) {
                val b = byte()
                if (result > (1L shl 56))
                    throw FormatException("varint overflow")
                result = (result shl 7) or (b and 0x7F).toLong()
                if (b and 0x80 == 0) return result
            }
            throw FormatException("varint too long")
        }

        fun bytes(n: Int): ByteArray {
            if (n < 0) throw FormatException("negative section length")
            val buf = ByteArray(n)
            var off = 0
            while (off < n) {
                val read = input.read(buf, off, n - off)
                if (read < 0) throw FormatException("unexpected end of patch")
                off += read
                consumed += read
            }
            return buf
        }

        fun skipFully(n: Long) {
            var left = n
            val scratch = ByteArray(8192)
            while (left > 0) {
                val read = input.read(scratch, 0,
                    minOf(left, scratch.size.toLong()).toInt())
                if (read < 0) throw FormatException("unexpected end of patch")
                left -= read
                consumed += read
            }
        }
    }
}

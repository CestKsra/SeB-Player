package com.ksra.sebplayer

import android.content.Context
import android.net.Uri
import java.io.InputStream

/*
 * Embedded audiobook chapters, parsed on-device with no new dependency:
 *  - MP3: ID3v2.3/v2.4 CHAP frames (title from the TIT2 sub-frame).
 *  - M4A/MP4: Nero "chpl" chapter box (udta/chpl) when present.
 * Apple QuickTime chapter *tracks* (tref/chap + text track samples) are
 * not parsed — those files simply show no embedded chapters, and the
 * existing part-per-file chapters + bookmarks still apply.
 * Results are cached per uri for the session; parsing reads only the
 * tag/box headers, never the whole audio.
 */

data class Chapter(val title: String, val startMs: Long)

object Chapters {
    private val cache = mutableMapOf<String, List<Chapter>>()

    fun cached(uri: Uri): List<Chapter>? = synchronized(cache) { cache[uri.toString()] }

    /** Blocking; call on IO. Returns empty when no embedded chapters. */
    fun load(ctx: Context, uri: Uri): List<Chapter> {
        cached(uri)?.let { return it }
        val result = runCatching {
            val name = uri.lastPathSegment?.lowercase() ?: ""
            when {
                name.endsWith(".mp3") -> ctx.contentResolver.openInputStream(uri)
                    ?.use { parseId3Chapters(it) } ?: emptyList()
                name.endsWith(".m4a") || name.endsWith(".m4b") ||
                    name.endsWith(".mp4") || name.endsWith(".aac") ->
                    ctx.contentResolver.openInputStream(uri)
                        ?.use { parseMp4Chpl(it) } ?: emptyList()
                else -> {
                    // Unknown extension (content uri): sniff ID3 magic.
                    ctx.contentResolver.openInputStream(uri)?.use { input ->
                        val head = ByteArray(3)
                        val n = readFully(input, head)
                        if (n == 3 && head.decodeToString() == "ID3")
                            parseId3Chapters(PrependedInputStream(head, input))
                        else emptyList()
                    } ?: emptyList()
                }
            }
        }.getOrDefault(emptyList())
            .filter { it.startMs >= 0 }
            .distinctBy { it.startMs }
            .sortedBy { it.startMs }
        synchronized(cache) {
            if (cache.size > 64) cache.clear()
            cache[uri.toString()] = result
        }
        return result
    }

    private class PrependedInputStream(
        private val head: ByteArray, private val rest: InputStream
    ) : InputStream() {
        private var pos = 0
        override fun read(): Int =
            if (pos < head.size) head[pos++].toInt() and 0xFF else rest.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (pos < head.size) {
                val n = minOf(len, head.size - pos)
                System.arraycopy(head, pos, b, off, n); pos += n; return n
            }
            return rest.read(b, off, len)
        }
        override fun close() = rest.close()
    }

    private fun readFully(input: InputStream, buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val n = input.read(buf, total, buf.size - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    private fun skipFully(input: InputStream, bytes: Long) {
        var left = bytes
        val buf = ByteArray(8192)
        while (left > 0) {
            val skipped = input.skip(left)
            if (skipped > 0) { left -= skipped; continue }
            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) return
            left -= n
        }
    }

    // ------------------------------------------------------------ ID3v2 --
    internal fun parseId3Chapters(input: InputStream): List<Chapter> {
        val header = ByteArray(10)
        if (readFully(input, header) < 10) return emptyList()
        if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() ||
            header[2] != '3'.code.toByte()) return emptyList()
        val major = header[3].toInt() and 0xFF
        if (major !in 3..4) return emptyList()
        val tagSize = ((header[6].toInt() and 0x7F) shl 21) or
            ((header[7].toInt() and 0x7F) shl 14) or
            ((header[8].toInt() and 0x7F) shl 7) or
            (header[9].toInt() and 0x7F)
        if (tagSize <= 0 || tagSize > 64 * 1024 * 1024) return emptyList()
        val tag = ByteArray(tagSize)
        val read = readFully(input, tag)
        val chapters = mutableListOf<Chapter>()
        var pos = 0
        // Extended header flag (v2.3/v2.4): skip it.
        if (header[5].toInt() and 0x40 != 0 && read >= 4) {
            val extSize = if (major == 4) syncSafe(tag, 0) else be32(tag, 0) + 4
            if (extSize in 4..read) pos = extSize
        }
        while (pos + 10 <= read) {
            val id = tag.decodeToString(pos, pos + 4)
            if (id.any { it !in 'A'..'Z' && it !in '0'..'9' }) break
            val size = if (major == 4) syncSafe(tag, pos + 4) else be32(tag, pos + 4)
            if (size < 0 || pos + 10 + size > read) break
            if (id == "CHAP" && size >= 17) {
                parseChapFrame(tag, pos + 10, size, major)?.let { chapters += it }
            }
            pos += 10 + size
        }
        return chapters
    }

    private fun parseChapFrame(tag: ByteArray, off: Int, size: Int, major: Int): Chapter? {
        // elementID (null-terminated) + start/end ms + start/end byte offsets
        var p = off
        val end = off + size
        while (p < end && tag[p] != 0.toByte()) p++
        p++ // null terminator
        if (p + 16 > end) return null
        val startMs = be32(tag, p).toLong() and 0xFFFFFFFFL
        p += 16
        var title = ""
        while (p + 10 <= end) {
            val subId = tag.decodeToString(p, p + 4)
            if (subId.any { it !in 'A'..'Z' && it !in '0'..'9' }) break
            val subSize = if (major == 4) syncSafe(tag, p + 4) else be32(tag, p + 4)
            if (subSize < 0 || p + 10 + subSize > end) break
            if (subId == "TIT2" && subSize >= 1) {
                title = decodeId3Text(tag, p + 10, subSize)
            }
            p += 10 + subSize
        }
        return Chapter(title.ifBlank { "Chapter" }, startMs)
    }

    private fun decodeId3Text(buf: ByteArray, off: Int, size: Int): String {
        if (size < 1) return ""
        val enc = buf[off].toInt() and 0xFF
        val bytes = buf.copyOfRange(off + 1, off + size)
        val text = runCatching {
            when (enc) {
                0 -> String(bytes, Charsets.ISO_8859_1)
                1 -> String(bytes, Charsets.UTF_16)
                2 -> String(bytes, Charsets.UTF_16BE)
                else -> String(bytes, Charsets.UTF_8)
            }
        }.getOrDefault("")
        return text.trim('\u0000', ' ', '\n', '\r', '\t')
    }

    private fun be32(buf: ByteArray, off: Int): Int =
        ((buf[off].toInt() and 0xFF) shl 24) or ((buf[off + 1].toInt() and 0xFF) shl 16) or
            ((buf[off + 2].toInt() and 0xFF) shl 8) or (buf[off + 3].toInt() and 0xFF)

    private fun syncSafe(buf: ByteArray, off: Int): Int =
        ((buf[off].toInt() and 0x7F) shl 21) or ((buf[off + 1].toInt() and 0x7F) shl 14) or
            ((buf[off + 2].toInt() and 0x7F) shl 7) or (buf[off + 3].toInt() and 0x7F)

    // ------------------------------------------------------------- MP4 ---
    /** Nero chpl: version/flags(4) reserved(1) count(4), then per chapter
     *  start time (8 bytes, 100ns units) + title length(1) + title. */
    internal fun parseMp4Chpl(input: InputStream): List<Chapter> {
        // Walk top-level boxes looking for moov, then scan inside it.
        var scanned = 0L
        while (scanned < 256L * 1024 * 1024) {
            val head = ByteArray(8)
            if (readFully(input, head) < 8) return emptyList()
            var size = be32(head, 0).toLong() and 0xFFFFFFFFL
            val type = head.decodeToString(4, 8)
            var headerSize = 8L
            if (size == 1L) {
                val ext = ByteArray(8)
                if (readFully(input, ext) < 8) return emptyList()
                size = (be32(ext, 0).toLong() shl 32) or
                    (be32(ext, 4).toLong() and 0xFFFFFFFFL)
                headerSize = 16
            } else if (size == 0L) {
                return emptyList() // extends to EOF; not moov-first layout
            }
            if (size < headerSize) return emptyList()
            val payload = size - headerSize
            if (type == "moov") {
                if (payload > 64L * 1024 * 1024) return emptyList()
                val moov = ByteArray(payload.toInt())
                val read = readFully(input, moov)
                return findChpl(moov, read)
            }
            skipFully(input, payload)
            scanned += size
        }
        return emptyList()
    }

    private fun findChpl(buf: ByteArray, length: Int): List<Chapter> {
        // Search for the chpl box type; validate by parsing its payload.
        var i = 4
        while (i + 4 <= length) {
            if (buf[i] == 'c'.code.toByte() && buf[i + 1] == 'h'.code.toByte() &&
                buf[i + 2] == 'p'.code.toByte() && buf[i + 3] == 'l'.code.toByte()) {
                val size = be32(buf, i - 4)
                val start = i + 4
                if (size >= 8 && start + (size - 8) <= length) {
                    parseChplPayload(buf, start, size - 8)?.let { return it }
                }
            }
            i++
        }
        return emptyList()
    }

    private fun parseChplPayload(buf: ByteArray, off: Int, size: Int): List<Chapter>? {
        // version(1) flags(3) reserved(1) count(4)
        if (size < 9) return null
        val count = be32(buf, off + 5)
        if (count <= 0 || count > 10_000) return null
        var p = off + 9
        val end = off + size
        val out = mutableListOf<Chapter>()
        repeat(count) {
            if (p + 9 > end) return null
            val start100ns = (be32(buf, p).toLong() shl 32) or
                (be32(buf, p + 4).toLong() and 0xFFFFFFFFL)
            p += 8
            val titleLen = buf[p].toInt() and 0xFF; p++
            if (p + titleLen > end) return null
            val title = buf.decodeToString(p, p + titleLen).trim()
            p += titleLen
            out += Chapter(title.ifBlank { "Chapter" }, start100ns / 10_000)
        }
        return out.ifEmpty { null }
    }
}

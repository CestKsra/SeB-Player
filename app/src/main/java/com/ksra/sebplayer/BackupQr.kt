package com.ksra.sebplayer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** QR backup transfer: gzip+base64 backup split into numbered QR
 *  pages (SEB1:i/n:chunk). Save/share the QR image(s); on the other
 *  phone pick them in Import QR. No server, no account. */
object BackupQr {
    private const val CHUNK = 900
    fun pages(json: String): List<String> {
        val gz = ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { it.write(json.toByteArray()) }
        }.toByteArray()
        val b64 = Base64.encodeToString(gz, Base64.NO_WRAP)
        val parts = b64.chunked(CHUNK)
        return parts.mapIndexed { i, c -> "seb://backup?d=SEB1:${i + 1}/${parts.size}:$c" }
    }
    /** Pure module matrix (true = dark), no quiet zone. Unit-tested
     *  decode roundtrip with rounded modules + badge occlusion. */
    fun moduleMatrix(page: String): Array<BooleanArray> {
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.H,
            EncodeHintType.MARGIN to 0)
        val m = QRCodeWriter().encode(page, BarcodeFormat.QR_CODE, 0, 0, hints)
        return Array(m.height) { y -> BooleanArray(m.width) { x -> m[x, y] } }
    }

    /** Premium styled QR (v2.6.4): rounded modules, gold finder
     *  rings, circular gold badge, proper quiet zone. Dark-on-light
     *  + ErrorCorrectionLevel.H keep it reliably scannable. */
    fun bitmap(page: String, size: Int = 900): Bitmap {
        val modules = moduleMatrix(page)
        val n = modules.size
        val quiet = 4
        val cell = size.toFloat() / (n + quiet * 2)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFFFFFFFF.toInt())
        val dark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF171310.toInt() }
        val gold = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFB8860B.toInt() }
        fun inFinder(x: Int, y: Int) =
            (x < 7 && y < 7) || (x >= n - 7 && y < 7) || (x < 7 && y >= n - 7)
        for (y in 0 until n) for (x in 0 until n) {
            if (!modules[y][x] || inFinder(x, y)) continue
            val l = (x + quiet) * cell; val t = (y + quiet) * cell
            val inset = cell * 0.06f
            c.drawRoundRect(RectF(l + inset, t + inset,
                l + cell - inset, t + cell - inset),
                cell * 0.32f, cell * 0.32f, dark)
        }
        // Finder patterns: rounded gold ring + dark core.
        fun finder(fx: Int, fy: Int) {
            val l = (fx + quiet) * cell; val t = (fy + quiet) * cell
            val w = cell * 7
            c.drawRoundRect(RectF(l, t, l + w, t + w), cell * 1.6f, cell * 1.6f, gold)
            c.drawRoundRect(RectF(l + cell, t + cell, l + w - cell, t + w - cell),
                cell * 1.1f, cell * 1.1f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() })
            c.drawRoundRect(RectF(l + cell * 2, t + cell * 2,
                l + w - cell * 2, t + w - cell * 2),
                cell * 0.8f, cell * 0.8f, dark)
        }
        finder(0, 0); finder(n - 7, 0); finder(0, n - 7)
        // Circular gold badge with SeB S + play.
        val r = size * 0.105f; val cx = size / 2f; val cy = size / 2f
        c.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt() })
        c.drawCircle(cx, cy, r * 0.92f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF171310.toInt() })
        c.drawCircle(cx, cy, r * 0.92f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = r * 0.09f
            color = Settings.accentArgb })
        val sPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Settings.accentArgb; textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            textSize = r * 1.05f }
        c.drawText("S", cx - r * 0.14f, cy + r * 0.36f, sPaint)
        val tri = Path().apply {
            moveTo(cx + r * 0.30f, cy - r * 0.26f)
            lineTo(cx + r * 0.30f, cy + r * 0.26f)
            lineTo(cx + r * 0.68f, cy); close() }
        c.drawPath(tri, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Settings.accentArgb })
        return bmp
    }
    /** Accept deep-link QRs and legacy SEB1 pages alike. */
    fun normalize(page: String): String =
        page.trim().removePrefix("seb://backup?d=")
    fun decodeImage(bytes: ByteArray): String? = runCatching {
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val src = RGBLuminanceSource(bmp.width, bmp.height, px)
        MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(src))).text
    }.getOrNull()
    /** Returns backup JSON when all pages collected, else null. */
    fun assemble(pages: Collection<String>): String? = runCatching {
        val parsed = pages.mapNotNull { p ->
            val m = Regex("^SEB1:([0-9]+)/([0-9]+):(.+)$", RegexOption.DOT_MATCHES_ALL)
                .find(normalize(p)) ?: return@mapNotNull null
            Triple(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3])
        }
        if (parsed.isEmpty()) return null
        val total = parsed.first().second
        // Strict set: one total, indexes exactly 1..total, no
        // duplicates — mixed pages from two backups must never
        // assemble into a half-valid import.
        if (total < 1 || total > 512) return null
        if (parsed.any { it.second != total }) return null
        if (parsed.map { it.first }.toSet() != (1..total).toSet())
            return null
        if (parsed.size != total) return null
        val b64 = parsed.sortedBy { it.first }.joinToString("") { it.third }
        val gz = Base64.decode(b64, Base64.NO_WRAP)
        GZIPInputStream(ByteArrayInputStream(gz)).use { input ->
            // Capped inflate (backup JSON is well under 5 MB).
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf); if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > 5_000_000) return@runCatching null
            }
            out.toString(Charsets.UTF_8) }
    }.getOrNull()
    fun pageInfo(pages: Collection<String>): Pair<Int, Int>? {
        val m = pages.firstNotNullOfOrNull {
            Regex("^SEB1:([0-9]+)/([0-9]+):")
                .find(normalize(it)) } ?: return null
        val total = m.groupValues[2].toInt()
        val have = pages.mapNotNull {
            Regex("^SEB1:([0-9]+)/").find(normalize(it))?.groupValues?.get(1)?.toInt()
        }.toSet().size
        return have to total
    }
}

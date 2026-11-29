package com.haseeb.inventory.print

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextUtils
import android.text.TextPaint
import java.io.ByteArrayOutputStream

/** Columns that are visible in a format (80mm drops the a4Only ones). */
private fun visible(sec: Section, a4: Boolean) = sec.cols.indices.filter { a4 || !sec.cols[it].a4Only }

private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

object HtmlRender {
    fun html(rep: Report, a4: Boolean): String {
        val sb = StringBuilder()
        sb.append("<html><head><meta charset='utf-8'><style>")
        sb.append(if (a4) "@page{size:A4;margin:12mm} body{font-family:sans-serif;font-size:11pt}"
                  else "@page{size:80mm auto;margin:2mm} body{font-family:sans-serif;font-size:9pt;width:72mm}")
        sb.append("""
            h1{font-size:1.4em;margin:0 0 2px 0} .co{font-weight:bold;font-size:1.1em}
            .meta{margin:4px 0 8px 0} .meta td{padding:0 8px 0 0}
            h2{font-size:1.1em;margin:10px 0 4px 0;border-bottom:1px solid #444}
            table.g{border-collapse:collapse;width:100%} table.g th{background:#eee;text-align:left}
            table.g th,table.g td{border:1px solid #999;padding:2px 4px} .r{text-align:right}
            tr.t td{font-weight:bold;background:#f4f4f4} .pb{page-break-before:always}
            .sig{margin-top:28px;display:flex;gap:24px;flex-wrap:wrap} .sig div{border-top:1px solid #000;min-width:140px;padding-top:2px}
            .small{color:#444;font-size:.9em}
        """.trimIndent())
        sb.append("</style></head><body>")
        fun header() {
            if (rep.company.isNotBlank()) sb.append("<div class='co'>${esc(rep.company)}</div>")
            sb.append("<h1>${esc(rep.title)}</h1><table class='meta'>")
            rep.meta.forEach { (k, v) -> sb.append("<tr><td><b>${esc(k)}</b></td><td>${esc(v)}</td></tr>") }
            sb.append("</table>")
        }
        header()
        rep.sections.forEachIndexed { i, sec ->
            if (i > 0 && sec.pageBreak && a4) { sb.append("<div class='pb'></div>"); header() }
            if (sec.heading.isNotBlank()) sb.append("<h2>${esc(sec.heading)}</h2>")
            sec.meta.forEach { sb.append("<div class='small'>${esc(it)}</div>") }
            val idx = visible(sec, a4)
            sb.append("<table class='g'><tr>")
            idx.forEach { sb.append("<th${if (sec.cols[it].right) " class='r'" else ""}>${esc(sec.cols[it].label)}</th>") }
            sb.append("</tr>")
            fun row(cells: List<String>, cls: String) {
                sb.append("<tr$cls>")
                idx.forEach { sb.append("<td${if (sec.cols[it].right) " class='r'" else ""}>${esc(cells.getOrElse(it) { "" })}</td>") }
                sb.append("</tr>")
            }
            sec.rows.forEach { row(it, "") }
            sec.total?.let { row(it, " class='t'") }
            sb.append("</table>")
        }
        if (rep.signatures.isNotEmpty()) {
            sb.append("<div class='sig'>"); rep.signatures.forEach { sb.append("<div>${esc(it)}</div>") }; sb.append("</div>")
        }
        if (rep.footer.isNotBlank()) sb.append("<p class='small'>${esc(rep.footer)}</p>")
        sb.append("</body></html>")
        return sb.toString()
    }
}

/** ESC/POS for 80mm / 58mm thermal printers. */
object EscPos {
    private val INIT = byteArrayOf(0x1B, 0x40)
    private val BOLD_ON = byteArrayOf(0x1B, 0x45, 1); private val BOLD_OFF = byteArrayOf(0x1B, 0x45, 0)
    private val CENTER = byteArrayOf(0x1B, 0x61, 1); private val LEFT = byteArrayOf(0x1B, 0x61, 0)
    private val DOUBLE = byteArrayOf(0x1D, 0x21, 0x11); private val NORMAL = byteArrayOf(0x1D, 0x21, 0)
    private val CUT = byteArrayOf(0x0A, 0x0A, 0x0A, 0x1D, 0x56, 0x42, 0x00)

    /** Lay a section out in [chars] columns: text column gets the free width, numbers 6-8 chars. */
    fun lines(sec: Section, chars: Int, cells: List<String>): String {
        val idx = visible(sec, false)
        val numIdx = idx.filter { sec.cols[it].right }
        val numW = if (numIdx.size <= 2) 8 else if (numIdx.size <= 4) 7 else 6
        val textIdx = idx.filter { !sec.cols[it].right }
        val textW = (chars - numIdx.size * numW).coerceAtLeast(8)
        val text = textIdx.joinToString(" ") { cells.getOrElse(it) { "" } }.trim()
        val nums = numIdx.joinToString("") { cells.getOrElse(it) { "" }.take(numW - 1).padStart(numW) }
        return if (text.length <= textW) text.padEnd(textW) + nums
        else text.chunked(chars).joinToString("\n") + "\n" + "".padEnd(textW) + nums
    }

    fun plain(rep: Report, chars: Int): List<String> {   // one string per slip
        val slips = mutableListOf<StringBuilder>()
        var sb = StringBuilder()
        fun header() {
            if (rep.company.isNotBlank()) sb.append(rep.company).append('\n')
            sb.append(rep.title).append('\n')
            rep.meta.forEach { (k, v) -> sb.append("$k: $v").append('\n') }
            sb.append("-".repeat(chars)).append('\n')
        }
        header()
        rep.sections.forEachIndexed { i, sec ->
            if (i > 0 && rep.cutEachSection) { slips += sb; sb = StringBuilder(); header() }
            if (sec.heading.isNotBlank()) sb.append(sec.heading).append('\n')
            sec.meta.forEach { sb.append(it).append('\n') }
            sb.append(lines(sec, chars, sec.cols.map { it.label })).append('\n').append("-".repeat(chars)).append('\n')
            sec.rows.forEach { sb.append(lines(sec, chars, it)).append('\n') }
            sec.total?.let { sb.append("-".repeat(chars)).append('\n').append(lines(sec, chars, it)).append('\n') }
            sb.append('\n')
        }
        rep.signatures.forEach { sb.append("\n\n").append(it).append(": ____________________\n") }
        slips += sb
        return slips.map { it.toString() }
    }

    fun text(rep: Report, chars: Int): ByteArray {
        val out = ByteArrayOutputStream()
        plain(rep, chars).forEach { slip ->
            out.write(INIT)
            slip.lines().forEach { line ->
                val isTitle = line == rep.title
                if (isTitle) { out.write(CENTER); out.write(BOLD_ON); out.write(DOUBLE) }
                out.write(ascii(line)); out.write(0x0A)
                if (isTitle) { out.write(NORMAL); out.write(BOLD_OFF); out.write(LEFT) }
            }
            out.write(CUT)
        }
        return out.toByteArray()
    }

    private fun ascii(s: String) = s.map { if (it.code in 32..126) it else '?' }.joinToString("").toByteArray(Charsets.US_ASCII)

    /** Image mode: drawn by Android (Arabic shaping works), sent as raster (GS v 0). */
    fun image(rep: Report, dots: Int): ByteArray {
        val out = ByteArrayOutputStream()
        slipBitmaps(rep, dots).forEach { bmp ->
            out.write(INIT); out.write(raster(bmp)); out.write(CUT); bmp.recycle()
        }
        return out.toByteArray()
    }

    fun slipBitmaps(rep: Report, dots: Int): List<Bitmap> {
        val groups = if (rep.cutEachSection) rep.sections.map { listOf(it) } else listOf(rep.sections)
        return groups.map { secs -> drawSlip(rep, secs, dots) }
    }

    private fun drawSlip(rep: Report, secs: List<Section>, w: Int): Bitmap {
        val base = w / 24f   // ~24px text on 576 dots
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = base }
        val bold = TextPaint(p).apply { typeface = Typeface.DEFAULT_BOLD }
        val big = TextPaint(bold).apply { textSize = base * 1.5f }
        val ops = mutableListOf<(Canvas, Float) -> Float>()   // draw op, returns height used
        fun textLine(s: String, paint: TextPaint, center: Boolean = false) = ops.add { c, y ->
            val t = TextUtils.ellipsize(s, paint, w.toFloat(), TextUtils.TruncateAt.END).toString()
            val x = if (center) (w - paint.measureText(t)) / 2 else 0f
            c.drawText(t, x, y - paint.ascent(), paint); paint.textSize * 1.3f
        }
        fun rule() = ops.add { c, y -> c.drawLine(0f, y + 4, w.toFloat(), y + 4, p); 10f }
        if (rep.company.isNotBlank()) textLine(rep.company, bold, true)
        textLine(rep.title, big, true)
        rep.meta.forEach { (k, v) -> textLine("$k: $v", p) }
        rule()
        secs.forEach { sec ->
            val idx = visible(sec, false)
            val nums = idx.filter { sec.cols[it].right }
            val numW = w * (if (nums.size <= 2) 0.17f else if (nums.size <= 4) 0.14f else 0.12f)
            val textW = w - nums.size * numW
            fun row(cells: List<String>, paint: TextPaint) = ops.add { c, y ->
                val txt = idx.filter { !sec.cols[it].right }.joinToString(" ") { cells.getOrElse(it) { "" } }.trim()
                val t = TextUtils.ellipsize(txt, paint, textW - 6, TextUtils.TruncateAt.END).toString()
                c.drawText(t, 0f, y - paint.ascent(), paint)
                nums.forEachIndexed { k, ci ->
                    val v = cells.getOrElse(ci) { "" }
                    c.drawText(v, textW + (k + 1) * numW - paint.measureText(v) - 2, y - paint.ascent(), paint)
                }
                paint.textSize * 1.3f
            }
            if (sec.heading.isNotBlank()) textLine(sec.heading, bold)
            sec.meta.forEach { textLine(it, p) }
            row(sec.cols.map { it.label }, bold); rule()
            sec.rows.forEach { row(it, p) }
            sec.total?.let { rule(); row(it, bold) }
            ops.add { _, _ -> base }
        }
        rep.signatures.forEach { s -> ops.add { _, _ -> base * 2 }; textLine("$s: ____________________", p) }
        // measure, then draw
        var h = 0f
        val dummy = Canvas(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
        ops.forEach { h += it(dummy, -10000f) }
        val bmp = Bitmap.createBitmap(w, (h + 20).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp); c.drawColor(Color.WHITE)
        var y = 0f
        ops.forEach { y += it(c, y) }
        return bmp
    }

    private fun raster(bmp: Bitmap): ByteArray {
        val w = bmp.width; val h = bmp.height; val bw = (w + 7) / 8
        val out = ByteArrayOutputStream()
        // print in bands of 256 rows (some printers limit the height of one image)
        var y0 = 0
        val px = IntArray(w)
        while (y0 < h) {
            val bh = minOf(256, h - y0)
            out.write(byteArrayOf(0x1D, 0x76, 0x30, 0, (bw and 0xFF).toByte(), (bw shr 8).toByte(), (bh and 0xFF).toByte(), (bh shr 8).toByte()))
            for (y in y0 until y0 + bh) {
                bmp.getPixels(px, 0, w, 0, y, w, 1)
                val row = ByteArray(bw)
                for (x in 0 until w) {
                    val c = px[x]
                    val lum = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
                    if (lum < 150) row[x / 8] = (row[x / 8].toInt() or (0x80 shr (x % 8))).toByte()
                }
                out.write(row)
            }
            y0 += bh
        }
        return out.toByteArray()
    }
}

package fr.navgps.app.roadbook

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.Locale
import java.util.zip.Deflater

/**
 * Petit générateur PDF autonome (sans dépendance) : pages vectorielles, polices standard
 * Helvetica et Helvetica gras en WinAnsi (accents français, « € », « œ »).
 * Origine en haut à gauche, unités en points.
 */
class PdfDoc(val width: Double, val height: Double, private val title: String = "") {
    private val pages = ArrayList<PdfPage>()
    fun newPage(): PdfPage = PdfPage(this).also { pages += it }
    val pageCount get() = pages.size
    fun pages(): List<PdfPage> = pages

    fun toBytes(): ByteArray {
        val out = ByteArrayOutputStream()
        val offsets = ArrayList<Int>()
        fun w(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))
        fun obj(body: () -> Unit) { offsets += out.size(); w("${offsets.size} 0 obj\n"); body(); w("\nendobj\n") }
        w("%PDF-1.4\n%âãÏÓ\n")
        val n = pages.size
        // 1 catalogue, 2 pages, 3-4 polices, 5 infos, puis (page, contenu) × n
        val pageIds = (0 until n).map { 6 + it * 2 }
        obj { w("<< /Type /Catalog /Pages 2 0 R /ViewerPreferences << /DisplayDocTitle true >> >>") }
        obj { w("<< /Type /Pages /Count $n /Kids [${pageIds.joinToString(" ") { "$it 0 R" }}] >>") }
        obj { w("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>") }
        obj { w("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>") }
        obj { w("<< /Title ${utf16(title)} /Producer (NavGPS) /Creator (NavGPS) >>") }
        for ((i, p) in pages.withIndex()) {
            val content = deflate(p.content().toByteArray(Charsets.ISO_8859_1))
            obj {
                w("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${num(width)} ${num(height)}] " +
                    "/Resources << /Font << /F1 3 0 R /F2 4 0 R >> >> /Contents ${pageIds[i] + 1} 0 R >>")
            }
            obj {
                w("<< /Length ${content.size} /Filter /FlateDecode >>\nstream\n")
                out.write(content)
                w("\nendstream")
            }
        }
        val xref = out.size()
        w("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
        for (o in offsets) w("%010d 00000 n \n".format(o))
        w("trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R /Info 5 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return out.toByteArray()
    }

    private fun deflate(b: ByteArray): ByteArray {
        val d = Deflater(Deflater.BEST_COMPRESSION); d.setInput(b); d.finish()
        val out = ByteArrayOutputStream(); val buf = ByteArray(8192)
        while (!d.finished()) { val k = d.deflate(buf); out.write(buf, 0, k) }
        d.end(); return out.toByteArray()
    }

    private fun utf16(s: String): String {
        val b = ("\uFEFF" + s).toByteArray(Charsets.UTF_16BE)
        return "<" + b.joinToString("") { "%02X".format(it) } + ">"
    }

    companion object {
        fun num(v: Double): String = if (v == Math.rint(v)) v.toLong().toString() else "%.2f".format(Locale.ROOT, v)
    }
}

enum class PdfFont(val id: String) { REGULAR("F1"), BOLD("F2") }

class PdfPage(private val doc: PdfDoc) {
    private val sb = StringBuilder()
    fun content(): String = sb.toString()
    private fun n(v: Double) = PdfDoc.num(v)
    private fun y(v: Double) = doc.height - v

    fun fill(c: Long) { sb.append("${rgb(c)} rg\n") }
    fun stroke(c: Long) { sb.append("${rgb(c)} RG\n") }
    fun lineWidth(w: Double) { sb.append("${n(w)} w 1 J 1 j\n") }
    fun save() { sb.append("q\n") }
    fun restore() { sb.append("Q\n") }

    fun rect(x: Double, top: Double, w: Double, h: Double, fillColor: Long) {
        fill(fillColor); sb.append("${n(x)} ${n(y(top + h))} ${n(w)} ${n(h)} re f\n")
    }

    fun roundRect(x: Double, top: Double, w: Double, h: Double, r: Double, fillColor: Long? = null, strokeColor: Long? = null, strokeW: Double = 1.0) {
        val k = 0.5523 * r
        val x2 = x + w; val b = top + h
        fillColor?.let { sb.append("${rgb(it)} rg ") }
        strokeColor?.let { sb.append("${rgb(it)} RG ${n(strokeW)} w ") }
        sb.append("${n(x + r)} ${n(y(top))} m ")
        sb.append("${n(x2 - r)} ${n(y(top))} l ${n(x2 - r + k)} ${n(y(top))} ${n(x2)} ${n(y(top + r - k))} ${n(x2)} ${n(y(top + r))} c ")
        sb.append("${n(x2)} ${n(y(b - r))} l ${n(x2)} ${n(y(b - r + k))} ${n(x2 - r + k)} ${n(y(b))} ${n(x2 - r)} ${n(y(b))} c ")
        sb.append("${n(x + r)} ${n(y(b))} l ${n(x + r - k)} ${n(y(b))} ${n(x)} ${n(y(b - r + k))} ${n(x)} ${n(y(b - r))} c ")
        sb.append("${n(x)} ${n(y(top + r))} l ${n(x)} ${n(y(top + r - k))} ${n(x + r - k)} ${n(y(top))} ${n(x + r)} ${n(y(top))} c h ")
        sb.append(when {
            fillColor != null && strokeColor != null -> "B\n"
            fillColor != null -> "f\n"
            strokeColor != null -> "S\n"
            else -> "n\n"
        })
    }

    fun circle(cx: Double, cy: Double, r: Double, fillColor: Long? = null, strokeColor: Long? = null, strokeW: Double = 1.0) =
        roundRect(cx - r, cy - r, 2 * r, 2 * r, r, fillColor, strokeColor, strokeW)

    fun line(x1: Double, y1: Double, x2: Double, y2: Double, c: Long, w: Double) {
        sb.append("${rgb(c)} RG ${n(w)} w 1 J ${n(x1)} ${n(y(y1))} m ${n(x2)} ${n(y(y2))} l S\n")
    }

    /** Texte : [baseline] = position de la ligne de base depuis le haut. */
    fun text(x: Double, baseline: Double, s: String, size: Double, font: PdfFont = PdfFont.REGULAR, color: Long = 0xFF000000) {
        if (s.isEmpty()) return
        sb.append("BT ${rgb(color)} rg /${font.id} ${n(size)} Tf ${n(x)} ${n(y(baseline))} Td <${hex(s)}> Tj ET\n")
    }

    fun textRight(xRight: Double, baseline: Double, s: String, size: Double, font: PdfFont = PdfFont.REGULAR, color: Long = 0xFF000000) =
        text(xRight - PdfText.width(s, size, font), baseline, s, size, font, color)

    fun textCenter(cx: Double, baseline: Double, s: String, size: Double, font: PdfFont = PdfFont.REGULAR, color: Long = 0xFF000000) =
        text(cx - PdfText.width(s, size, font) / 2, baseline, s, size, font, color)

    /** Symbole vectoriel 24×24 mis à l'échelle dans un carré de côté [size] posé en (x, top). */
    fun glyph(g: Glyph, x: Double, top: Double, size: Double, fg: Long, bg: Long, exit: Int = 0) {
        val s = size / 24.0
        fun px(v: Double) = n(x + v * s)
        fun py(v: Double) = n(y(top + v * s))
        for (shape in Glyphs.shapes(g)) {
            val col = if (shape.knock) bg else fg
            val path = StringBuilder()
            for (o in shape.ops) when (o) {
                is Glyphs.Op.M -> path.append("${px(o.x)} ${py(o.y)} m ")
                is Glyphs.Op.L -> path.append("${px(o.x)} ${py(o.y)} l ")
                is Glyphs.Op.C -> path.append("${px(o.x1)} ${py(o.y1)} ${px(o.x2)} ${py(o.y2)} ${px(o.x)} ${py(o.y)} c ")
                Glyphs.Op.Z -> path.append("h ")
            }
            if (shape.fill) sb.append("${rgb(col)} rg ").append(path).append("f\n")
            else sb.append("${rgb(col)} RG ${n(shape.width * s)} w 1 J 1 j ").append(path).append("S\n")
        }
        Glyphs.label(g, exit)?.let { t ->
            if (g == Glyph.TOLL) textCenter(x + 12 * s, top + 16.5 * s, t, 15 * s, PdfFont.BOLD, fg)
            else textCenter(x + 12 * s, top + 13.8 * s, t, 7.5 * s, PdfFont.BOLD, fg)
        }
    }

    private fun rgb(c: Long): String {
        val r = (c shr 16 and 0xFF) / 255.0; val g = (c shr 8 and 0xFF) / 255.0; val b = (c and 0xFF) / 255.0
        return "%.3f %.3f %.3f".format(Locale.ROOT, r, g, b)
    }

    private fun hex(s: String): String = PdfText.encode(s).joinToString("") { "%02X".format(it) }
}

/** Mesure et encodage du texte (WinAnsi = windows-1252). */
object PdfText {
    private val CP1252: Charset = Charset.forName("windows-1252")
    private val REPLACE = mapOf('→' to "»", '←' to "«", '–' to "-", '—' to "-", ' ' to " ", ' ' to " ", '≈' to "env.", 'ʼ' to "'")

    fun encode(s: String): ByteArray {
        val clean = StringBuilder()
        for (ch in s) clean.append(REPLACE[ch] ?: if (CP1252.newEncoder().canEncode(ch)) ch.toString() else "?")
        return clean.toString().toByteArray(CP1252)
    }

    fun width(s: String, size: Double, font: PdfFont = PdfFont.REGULAR): Double {
        val t = if (font == PdfFont.BOLD) HELV_BOLD else HELV
        var w = 0
        for (b in encode(s)) { val c = b.toInt() and 0xFF; w += if (c >= 32) t[c - 32] else 0 }
        return w * size / 1000.0
    }

    /** Découpe en lignes de largeur ≤ [maxW]. */
    fun wrap(s: String, size: Double, font: PdfFont, maxW: Double): List<String> {
        val words = s.split(' ').filter { it.isNotEmpty() }
        val lines = ArrayList<String>(); var cur = ""
        for (wd in words) {
            val cand = if (cur.isEmpty()) wd else "$cur $wd"
            if (width(cand, size, font) <= maxW || cur.isEmpty()) cur = cand
            else { lines += cur; cur = wd }
        }
        if (cur.isNotEmpty()) lines += cur
        return lines.ifEmpty { listOf("") }
    }

    private val HELV = intArrayOf(
        278, 278, 355, 556, 556, 889, 667, 191, 333, 333, 389, 584, 278, 333, 278, 278, 556, 556, 556, 556,
        556, 556, 556, 556, 556, 556, 278, 278, 584, 584, 584, 556, 1015, 667, 667, 722, 722, 667, 611, 778,
        722, 278, 500, 667, 556, 833, 722, 778, 667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 278,
        278, 278, 469, 556, 333, 556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222, 833, 556, 556,
        556, 556, 333, 500, 278, 556, 500, 722, 500, 500, 500, 334, 260, 334, 584, 761, 556, 556, 222, 556,
        333, 1000, 556, 556, 333, 1000, 667, 333, 1000, 556, 611, 556, 556, 222, 222, 333, 333, 350, 556, 1000,
        333, 1000, 500, 333, 944, 556, 500, 667, 278, 333, 556, 556, 556, 556, 260, 556, 333, 737, 370, 556,
        584, 333, 737, 333, 400, 584, 333, 333, 333, 556, 537, 278, 333, 333, 365, 556, 834, 834, 834, 611,
        667, 667, 667, 667, 667, 667, 1000, 722, 667, 667, 667, 667, 278, 278, 278, 278, 722, 722, 778, 778,
        778, 778, 778, 584, 778, 722, 722, 722, 722, 667, 667, 611, 556, 556, 556, 556, 556, 556, 889, 500,
        556, 556, 556, 556, 278, 278, 278, 278, 556, 556, 556, 556, 556, 556, 556, 584, 611, 556, 556, 556,
        556, 500, 556, 500,
    )
    private val HELV_BOLD = intArrayOf(
        278, 333, 474, 556, 556, 889, 722, 238, 333, 333, 389, 584, 278, 333, 278, 278, 556, 556, 556, 556,
        556, 556, 556, 556, 556, 556, 333, 333, 584, 584, 584, 611, 975, 722, 722, 722, 722, 667, 611, 778,
        722, 278, 556, 722, 611, 833, 722, 778, 667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 333,
        278, 333, 584, 556, 333, 556, 611, 556, 611, 556, 333, 611, 611, 278, 278, 556, 278, 889, 611, 611,
        611, 611, 389, 556, 333, 611, 556, 778, 556, 556, 500, 389, 280, 389, 584, 761, 556, 556, 278, 556,
        500, 1000, 556, 556, 333, 1000, 667, 333, 1000, 556, 611, 556, 556, 278, 278, 500, 500, 350, 556, 1000,
        333, 1000, 556, 333, 944, 556, 500, 667, 278, 333, 556, 556, 556, 556, 280, 556, 333, 737, 370, 556,
        584, 333, 737, 333, 400, 584, 333, 333, 333, 611, 556, 278, 333, 333, 365, 556, 834, 834, 834, 611,
        722, 722, 722, 722, 722, 722, 1000, 722, 667, 667, 667, 667, 278, 278, 278, 278, 722, 722, 778, 778,
        778, 778, 778, 584, 778, 722, 722, 722, 722, 667, 667, 611, 556, 556, 556, 556, 556, 556, 889, 556,
        556, 556, 556, 556, 278, 278, 278, 278, 611, 611, 611, 611, 611, 611, 611, 584, 611, 611, 611, 611,
        611, 556, 611, 556,
    )
}

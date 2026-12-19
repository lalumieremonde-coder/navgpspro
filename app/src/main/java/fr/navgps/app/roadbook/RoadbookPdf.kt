package fr.navgps.app.roadbook

/**
 * Carnet de route en PDF, au format d'un écran de téléphone (lisible sans zoomer, en plein trajet) :
 * une ligne par consigne, colorée selon sa nature, avec symbole, kilomètre, heure prévue et limitation.
 */
object RoadbookPdf {
    const val W = 340.0
    const val H = 600.0
    private const val M = 14.0
    private const val CW = W - 2 * M
    private const val BOTTOM = H - 30.0

    private const val NAVY = 0xFF0B1A3AL
    private const val CYAN = 0xFF22D3EEL
    private const val INK = 0xFF111827L
    private const val GREY = 0xFF5B6475L
    private const val LIGHT = 0xFFF3F5F9L
    private const val RED = 0xFFDC2626L

    fun color(k: EntryKind): Long = when (k) {
        EntryKind.DEPART -> 0xFF0EA5E9L
        EntryKind.MANEUVER -> 0xFF1A73E8L
        EntryKind.STOP -> 0xFFF97316L
        EntryKind.AREA -> 0xFF16A34AL
        EntryKind.FUEL -> 0xFF0D9488L
        EntryKind.CHARGING -> 0xFF0EA5E9L
        EntryKind.TOLL -> 0xFFD97706L
        EntryKind.DANGER, EntryKind.CAMERA -> RED
        EntryKind.ARRIVE -> NAVY
    }

    fun tint(c: Long, a: Double): Long {
        fun ch(sh: Int) = (((c shr sh) and 0xFF) * a + 255 * (1 - a)).toLong().coerceIn(0, 255)
        return (0xFFL shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private val SERVICE_COLORS = mapOf('F' to 0xFFF97316L, 'G' to 0xFF0D9488L, 'E' to 0xFF0EA5E9L, 'R' to 0xFFE5484DL,
        'T' to 0xFF2E7DFFL, 'P' to 0xFF16A34AL)
    val SERVICE_NAMES = mapOf('F' to "Carburant", 'G' to "GPL", 'E' to "Recharge", 'R' to "Restaurant", 'T' to "Toilettes", 'P' to "Pique-nique")

    private class Ctx(val doc: PdfDoc, val rb: Roadbook) {
        var page: PdfPage = doc.newPage()
        var y = 0.0
    }

    fun render(rb: Roadbook): ByteArray {
        val doc = PdfDoc(W, H, "Carnet de route · ${rb.title}")
        val c = Ctx(doc, rb)
        header(c)
        facts(c)
        legend(c)
        rb.weatherSummary?.let { sum ->
            section(c, "Météo sur le trajet", if (rb.weatherZones.isEmpty()) "" else "${rb.weatherZones.size} zone${if (rb.weatherZones.size > 1) "s" else ""}")
            sum.forEachIndexed { i, t -> paragraph(c, t, 10.0, if (i == 0) INK else GREY) }
            for (z in rb.weatherZones) paragraph(c, "• $z", 10.0, RED)
        }
        rb.roadworks?.let { works ->
            section(c, "Travaux sur le trajet", "${works.size}")
            if (works.isEmpty()) paragraph(c, "Aucun chantier signalé par TomTom sur le trajet au moment de l'export.", 10.0, GREY)
            for (w in works) paragraph(c, "• $w", 10.0, INK)
        }
        section(c, "Feuille de route", "${rb.entries.count { it.kind == EntryKind.MANEUVER || it.kind == EntryKind.DEPART }} consignes")
        for (e in rb.entries) row(c, e, full = true)
        if (rb.parkings.isNotEmpty()) {
            section(c, "Stationnement", "${rb.parkings.size}")
            paragraph(c, rb.parkingIntro, 10.0, INK)
            for (e in rb.parkings) paragraph(c, "• ${e.title} — ${e.detail}", 10.0, INK)
        }
        if (rb.tolls.isNotEmpty()) {
            section(c, "Péages", "${rb.tolls.size}")
            for (e in rb.tolls) row(c, e, full = false)
        }
        if (rb.stopsAndAreas.isNotEmpty()) {
            section(c, "Stations, aires et bornes de recharge", "${rb.stopsAndAreas.size}")
            for (e in rb.stopsAndAreas) row(c, e, full = false)
        }
        if (rb.energyKnown) {
            section(c, "GPL et recharge sur l'itinéraire", "${rb.energy.size}")
            if (rb.energy.isEmpty()) paragraph(c, "Aucune station GPL ni borne de recharge connue au bord de l'itinéraire.", 10.0, GREY)
            for (e in rb.energy) row(c, e, full = false)
        }
        if (rb.detours.isNotEmpty() || rb.detourIntro.isNotEmpty()) {
            section(c, "GPL et recharge à proximité", "${rb.detours.size}")
            for (s in rb.detourIntro) paragraph(c, s, 10.0, INK)
            rb.detours.forEachIndexed { i, d -> detour(c, i + 1, d) }
        }
        section(c, if (rb.dangerZones) "Zones de danger" else "Radars", "${rb.dangers.size}")
        if (rb.dangers.isEmpty()) paragraph(c, if (rb.dangerZones) "Aucune zone de danger connue sur ce trajet." else "Aucun radar connu sur ce trajet.", 10.0, GREY)
        for (e in rb.dangers) row(c, e, full = false)
        section(c, "À savoir", "")
        for (n in rb.notes) paragraph(c, "• $n", 9.0, GREY)
        footers(c)
        return doc.toBytes()
    }

    private fun header(c: Ctx) {
        val p = c.page
        val titleLines = PdfText.wrap(c.rb.title, 19.0, PdfFont.BOLD, CW - 8)
        val h = 58.0 + titleLines.size * 23.0
        p.rect(0.0, 0.0, W, h, NAVY)
        p.rect(0.0, h - 4, W, 4.0, CYAN)
        p.glyph(Glyph.FLAG, M, 14.0, 14.0, CYAN, NAVY)
        p.text(M + 18, 25.0, "CARNET DE ROUTE · NAVGPS", 8.5, PdfFont.BOLD, CYAN)
        var y = 49.0
        for (l in titleLines) { p.text(M, y, l, 19.0, PdfFont.BOLD, 0xFFFFFFFFL); y += 23.0 }
        p.text(M, y - 4, c.rb.dateText + (c.rb.routeLabel.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""), 9.0, PdfFont.REGULAR, 0xFFB9C6E4L)
        c.y = h + 12
    }

    private fun contHeader(c: Ctx) {
        val p = c.page
        p.rect(0.0, 0.0, W, 26.0, NAVY)
        p.rect(0.0, 24.0, W, 2.0, CYAN)
        p.text(M, 17.0, ellipsize(c.rb.title, 10.0, PdfFont.BOLD, CW - 40), 10.0, PdfFont.BOLD, 0xFFFFFFFFL)
        c.y = 36.0
    }

    private fun ensure(c: Ctx, h: Double) {
        if (c.y + h <= BOTTOM) return
        c.page = c.doc.newPage()
        contHeader(c)
    }

    private fun facts(c: Ctx) {
        val colW = (CW - 8) / 2
        c.rb.facts.chunked(2).forEach { pair ->
            val heights = pair.map { f -> 22.0 + PdfText.wrap(f.value, 11.5, PdfFont.BOLD, colW - 16).size * 14.0 }
            val h = heights.max()
            ensure(c, h + 6)
            pair.forEachIndexed { i, f ->
                val x = M + i * (colW + 8)
                val col = f.kind?.let { color(it) } ?: 0xFF1A73E8L
                c.page.roundRect(x, c.y, colW, h, 8.0, LIGHT)
                c.page.roundRect(x, c.y, 4.0, h, 2.0, col)
                c.page.text(x + 11, c.y + 14, f.label.uppercase(), 7.5, PdfFont.BOLD, GREY)
                var yy = c.y + 29
                for (l in PdfText.wrap(f.value, 11.5, PdfFont.BOLD, colW - 16)) { c.page.text(x + 11, yy, l, 11.5, PdfFont.BOLD, INK); yy += 14.0 }
            }
            c.y += h + 6
        }
        c.y += 4
    }

    private fun legend(c: Ctx) {
        val items = listOf(EntryKind.MANEUVER to "Consigne", EntryKind.STOP to "Étape", EntryKind.AREA to "Aire",
            EntryKind.FUEL to "Station", EntryKind.CHARGING to "Recharge", EntryKind.TOLL to "Péage", (if (c.rb.dangerZones) EntryKind.DANGER else EntryKind.CAMERA) to
                if (c.rb.dangerZones) "Zone de danger" else "Radar")
        ensure(c, 40.0)
        var x = M; var y = c.y
        for ((k, label) in items) {
            val w = 14 + PdfText.width(label, 8.5, PdfFont.BOLD) + 10
            if (x + w > M + CW) { x = M; y += 16 }
            c.page.circle(x + 5, y + 5, 4.5, color(k))
            c.page.text(x + 13, y + 8.3, label, 8.5, PdfFont.BOLD, INK)
            x += w
        }
        // Services des aires
        y += 18; x = M
        for ((k, name) in SERVICE_NAMES) {
            val bw = if (k == 'G') 22.0 else 12.0
            if (x + bw + 3 + PdfText.width(name, 8.0) > M + CW) { x = M; y += 16 }
            badge(c.page, x, y, k)
            c.page.text(x + bw + 3, y + 9, name, 8.0, PdfFont.REGULAR, GREY)
            x += bw + 3 + PdfText.width(name, 8.0) + 10
        }
        c.y = y + 20
    }

    /** Pastille de service ; renvoie sa largeur. GPL : sigle « GPL » ; recharge : éclair. */
    private fun badge(p: PdfPage, x: Double, top: Double, k: Char): Double {
        val col = SERVICE_COLORS[k] ?: GREY
        return when (k) {
            'G' -> { p.roundRect(x, top, 22.0, 12.0, 3.0, col); p.textCenter(x + 11, top + 9, "GPL", 7.0, PdfFont.BOLD, 0xFFFFFFFFL); 22.0 }
            'E' -> { p.roundRect(x, top, 12.0, 12.0, 3.0, col); p.glyph(Glyph.BOLT, x + 1, top + 1, 10.0, 0xFFFFFFFFL, col); 12.0 }
            else -> { p.roundRect(x, top, 12.0, 12.0, 3.0, col); p.textCenter(x + 6, top + 9, k.toString(), 8.0, PdfFont.BOLD, 0xFFFFFFFFL); 12.0 }
        }
    }

    /** Station hors itinéraire : où quitter la route, puis chaque consigne jusqu'à la station. */
    private fun detour(c: Ctx, n: Int, d: Detour) {
        val col = color(d.kind)
        val tw = CW - 52
        val title = PdfText.wrap("$n. ${d.title}", 12.0, PdfFont.BOLD, tw)
        val info = PdfText.wrap(d.info, 9.0, PdfFont.REGULAR, tw)
        val h = 14.0 + title.size * 14.5 + info.size * 11.5 + (if (d.services.isNotEmpty()) 16.0 else 0.0) + 4
        ensure(c, h + 80)
        val p = c.page; val top = c.y
        p.roundRect(M, top, CW, h, 8.0, tint(col, 0.16))
        p.roundRect(M, top, 5.0, h, 2.5, col)
        p.roundRect(M + 11, top + 8, 30.0, 30.0, 8.0, col)
        p.glyph(if (d.kind == EntryKind.CHARGING) Glyph.BOLT else Glyph.PUMP, M + 14, top + 11, 24.0, 0xFFFFFFFFL, col)
        var y = top + 20
        for (l in title) { p.text(M + 48, y, l, 12.0, PdfFont.BOLD, INK); y += 14.5 }
        for (l in info) { p.text(M + 48, y - 2, l, 9.0, PdfFont.REGULAR, GREY); y += 11.5 }
        if (d.services.isNotEmpty()) { var bx = M + 48; for (k in d.services) if (k in SERVICE_COLORS) bx += badge(p, bx, y - 6, k) + 3 }
        c.y += h + 4
        paragraph(c, d.leave, 10.0, INK)
        if (d.access.isNotBlank()) paragraph(c, d.access, 9.5, GREY)
        d.steps.forEachIndexed { i, s ->
            val lines = PdfText.wrap(s.text, 10.5, PdfFont.BOLD, CW - 40)
            val det = if (s.detail.isNotBlank()) PdfText.wrap(s.detail, 9.0, PdfFont.REGULAR, CW - 40) else emptyList()
            val then = s.thenMeters?.takeIf { it >= 30 && i < d.steps.size - 1 }?.let { "puis ${RoadbookBuilder.fmtDist(it)}" }
            val sh = maxOf(28.0, 8.0 + lines.size * 13.0 + det.size * 11.0 + (if (then != null) 12.0 else 0.0))
            ensure(c, sh + 2)
            val pg = c.page; val t = c.y
            pg.roundRect(M + 6, t + 3, 22.0, 22.0, 6.0, col)
            pg.glyph(s.glyph, M + 8, t + 5, 18.0, 0xFFFFFFFFL, col, s.exit)
            var yy = t + 14
            for (l in lines) { pg.text(M + 36, yy, l, 10.5, PdfFont.BOLD, INK); yy += 13.0 }
            for (l in det) { pg.text(M + 36, yy - 2, l, 9.0, PdfFont.REGULAR, GREY); yy += 11.0 }
            if (then != null) pg.text(M + 36, yy, then, 9.0, PdfFont.BOLD, 0xFF1A73E8L)
            c.y += sh
        }
        if (d.back.isNotBlank()) paragraph(c, d.back, 9.5, GREY)
        c.y += 6
    }

    private fun section(c: Ctx, title: String, count: String) {
        ensure(c, 70.0)
        c.y += 6
        c.page.text(M, c.y + 12, title.uppercase(), 11.0, PdfFont.BOLD, NAVY)
        if (count.isNotEmpty()) c.page.textRight(M + CW, c.y + 12, count, 9.0, PdfFont.BOLD, GREY)
        c.page.line(M, c.y + 18, M + CW, c.y + 18, CYAN, 1.5)
        c.y += 26
    }

    private fun paragraph(c: Ctx, s: String, size: Double, col: Long) {
        for (l in PdfText.wrap(s, size, PdfFont.REGULAR, CW)) {
            ensure(c, size + 4)
            c.page.text(M, c.y + size, l, size, PdfFont.REGULAR, col)
            c.y += size + 3.5
        }
        c.y += 3
    }

    private const val TEXT_X = 98.0
    private const val SIGN = 40.0

    /** Une ligne : symbole coloré, km et heure, consigne, détails, « puis … », services, limitation. */
    private fun row(c: Ctx, e: Entry, full: Boolean) {
        val col = color(e.kind)
        val hasSign = e.limit != null && full
        val tw = CW - TEXT_X - (if (hasSign) SIGN else 6.0)
        val title = PdfText.wrap(e.title, 12.0, PdfFont.BOLD, tw)
        val detail = if (e.detail.isNotBlank()) PdfText.wrap(e.detail, 9.5, PdfFont.REGULAR, tw) else emptyList()
        val then = if (full && e.thenMeters != null && e.thenMeters >= 300 && e.kind != EntryKind.ARRIVE)
            "Puis continuer ${RoadbookBuilder.fmtDist(e.thenMeters)}" else null
        var h = 10.0 + title.size * 14.5 + detail.size * 12.0 + (if (then != null) 13.0 else 0.0) + (if (e.services.isNotEmpty()) 16.0 else 0.0) + 6
        h = maxOf(h, 50.0)
        ensure(c, h + 4)
        val p = c.page; val top = c.y
        val big = e.kind == EntryKind.DEPART || e.kind == EntryKind.ARRIVE || e.kind == EntryKind.STOP
        p.roundRect(M, top, CW, h, 8.0, tint(col, if (big) 0.16 else 0.08))
        p.roundRect(M, top, 5.0, h, 2.5, col)
        // symbole
        p.roundRect(M + 11, top + 8, 34.0, 34.0, 8.0, col)
        p.glyph(e.glyph, M + 15, top + 12, 26.0, 0xFFFFFFFFL, col, e.exit)
        // km et heure
        val kx = M + 50
        // Valeur puis unité : « 115 km »
        val kmText = RoadbookBuilder.km(e.atMeters)
        p.text(kx, top + 31, kmText, 14.0, PdfFont.BOLD, INK)
        p.text(kx + PdfText.width(kmText, 14.0, PdfFont.BOLD) + 2, top + 31, "km", 7.5, PdfFont.BOLD, GREY)
        p.text(kx, top + 43, e.clock, 8.5, PdfFont.REGULAR, GREY)
        // texte
        val tx = M + TEXT_X
        var y = top + 18
        for (l in title) { p.text(tx, y, l, 12.0, PdfFont.BOLD, if (e.kind == EntryKind.DANGER || e.kind == EntryKind.CAMERA) RED else INK); y += 14.5 }
        for (l in detail) { p.text(tx, y - 2, l, 9.5, PdfFont.REGULAR, GREY); y += 12.0 }
        if (then != null) { p.text(tx, y, then, 9.5, PdfFont.BOLD, 0xFF1A73E8L); y += 13.0 }
        if (e.services.isNotEmpty()) {
            var bx = tx
            for (k in e.services) if (k in SERVICE_COLORS) bx += badge(p, bx, y - 6, k) + 3
        }
        // limitation de vitesse (panneau)
        if (hasSign) {
            val cx = M + CW - 21; val cy = top + 25
            p.circle(cx, cy, 15.5, 0xFFFFFFFFL, RED, 3.6)
            val t = e.limit.toString()
            p.textCenter(cx, cy + 4.6, t, if (t.length >= 3) 11.5 else 13.5, PdfFont.BOLD, INK)
        }
        c.y += h + 4
    }

    private fun footers(c: Ctx) {
        val n = c.doc.pageCount
        c.doc.pages().forEachIndexed { i, p ->
            p.line(M, H - 22, M + CW, H - 22, 0xFFD5DAE3L, 0.8)
            p.text(M, H - 10, ellipsize("NavGPS Pro · ${c.rb.title}", 8.0, PdfFont.REGULAR, CW - 50), 8.0, PdfFont.REGULAR, GREY)
            p.textRight(M + CW, H - 10, "${i + 1} / $n", 8.0, PdfFont.BOLD, GREY)
        }
    }

    private fun ellipsize(s: String, size: Double, f: PdfFont, maxW: Double): String {
        if (PdfText.width(s, size, f) <= maxW) return s
        var t = s
        while (t.isNotEmpty() && PdfText.width("$t…", size, f) > maxW) t = t.dropLast(1)
        return "$t…"
    }
}

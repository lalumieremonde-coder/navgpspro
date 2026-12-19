package fr.navgps.app.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

/** Un tableau : nom (feuille Excel), en-têtes, lignes (texte ou nombre). */
data class Table(val name: String, val header: List<String>, val rows: List<List<Any?>>)

/**
 * Lecture et écriture de tableaux en CSV (point-virgule, comme Excel en français, UTF-8 avec BOM)
 * et en Excel .xlsx (fichier Office Open XML minimal, sans bibliothèque).
 */
object TableIO {
    // ---------------- CSV ----------------

    fun toCsv(t: Table): ByteArray {
        val sb = StringBuilder("\uFEFF")
        fun cell(v: Any?): String {
            val s = when (v) {
                null -> ""
                is Double -> if (v == Math.floor(v) && kotlin.math.abs(v) < 1e15) v.toLong().toString() else v.toString().replace('.', ',')
                is Float -> v.toDouble().toString().replace('.', ',')
                else -> v.toString()
            }
            return if (s.any { it == ';' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
        }
        sb.append(t.header.joinToString(";") { cell(it) }).append("\r\n")
        for (r in t.rows) sb.append(r.joinToString(";") { cell(it) }).append("\r\n")
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    /** Lit un CSV (séparateur ; , ou tabulation deviné sur la première ligne). Première ligne = en-têtes. */
    fun fromCsv(bytes: ByteArray, name: String = "CSV"): Table {
        var text = String(bytes, Charsets.UTF_8)
        if (text.startsWith("\uFEFF")) text = text.substring(1)
        // Fichier enregistré en Windows-1252 par un vieil Excel : caractères de remplacement → relire
        if (text.contains('\uFFFD')) text = String(bytes, charset("windows-1252"))
        val firstLine = text.lineSequence().firstOrNull() ?: ""
        val sep = listOf(';', '\t', ',').maxByOrNull { c -> firstLine.count { it == c } } ?: ';'
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>(); val cell = StringBuilder(); var quoted = false; var i = 0
        while (i < text.length) {
            val c = text[i]
            if (quoted) {
                if (c == '"') { if (i + 1 < text.length && text[i + 1] == '"') { cell.append('"'); i++ } else quoted = false }
                else cell.append(c)
            } else when (c) {
                '"' -> quoted = true
                sep -> { row += cell.toString(); cell.clear() }
                '\r' -> {}
                '\n' -> { row += cell.toString(); cell.clear(); if (row.any { it.isNotEmpty() }) rows += row; row = ArrayList() }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString(); if (row.any { it.isNotEmpty() }) rows += row }
        val header = rows.firstOrNull() ?: emptyList()
        return Table(name, header, rows.drop(1))
    }

    // ---------------- Excel (.xlsx) ----------------

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        .filter { it == '\t' || it == '\n' || it == '\r' || it.code >= 0x20 }

    private fun colName(i: Int): String { var n = i + 1; val sb = StringBuilder(); while (n > 0) { val r = (n - 1) % 26; sb.insert(0, 'A' + r); n = (n - 1) / 26 }; return sb.toString() }

    fun toXlsx(tables: List<Table>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            fun put(path: String, content: String) { z.putNextEntry(ZipEntry(path)); z.write(content.toByteArray(Charsets.UTF_8)); z.closeEntry() }
            put("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""" +
                tables.indices.joinToString("") { """<Override PartName="/xl/worksheets/sheet${it + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""" } + "</Types>")
            put("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
            put("xl/workbook.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>""" +
                tables.mapIndexed { i, t -> """<sheet name="${esc(t.name.take(31))}" sheetId="${i + 1}" r:id="rId${i + 1}"/>""" }.joinToString("") + "</sheets></workbook>")
            put("xl/_rels/workbook.xml.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
                tables.indices.joinToString("") { """<Relationship Id="rId${it + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet${it + 1}.xml"/>""" } +
                """<Relationship Id="rId${tables.size + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>""")
            // Style 1 : en-têtes en gras
            put("xl/styles.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts><fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills><borders count="1"><border/></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/></cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>""")
            tables.forEachIndexed { ti, t ->
                val sb = StringBuilder("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
                fun row(r: Int, cells: List<Any?>, style: Int) {
                    sb.append("<row r=\"${r + 1}\">")
                    cells.forEachIndexed { c, v ->
                        val ref = colName(c) + (r + 1)
                        val st = if (style > 0) " s=\"$style\"" else ""
                        when (v) {
                            null -> {}
                            is Number -> sb.append("<c r=\"$ref\"$st><v>${v.toDouble().let { d -> if (d == Math.floor(d) && kotlin.math.abs(d) < 1e15) d.toLong().toString() else d.toString() }}</v></c>")
                            else -> sb.append("<c r=\"$ref\" t=\"inlineStr\"$st><is><t xml:space=\"preserve\">${esc(v.toString())}</t></is></c>")
                        }
                    }
                    sb.append("</row>")
                }
                row(0, t.header, 1)
                t.rows.forEachIndexed { i, r -> row(i + 1, r, 0) }
                sb.append("</sheetData></worksheet>")
                put("xl/worksheets/sheet${ti + 1}.xml", sb.toString())
            }
        }
        return out.toByteArray()
    }

    /** Lit toutes les feuilles d'un .xlsx (texte en ligne ou partagé, nombres). Première ligne = en-têtes. */
    fun fromXlsx(bytes: ByteArray): List<Table> {
        val files = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) { val e = z.nextEntry ?: break; if (!e.isDirectory) files[e.name] = z.readBytes() }
        }
        val dbf = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }
        fun doc(b: ByteArray) = dbf.newDocumentBuilder().parse(ByteArrayInputStream(b))
        val shared = files["xl/sharedStrings.xml"]?.let { b ->
            val d = doc(b); val si = d.getElementsByTagName("si")
            (0 until si.length).map { i -> val ts = (si.item(i) as org.w3c.dom.Element).getElementsByTagName("t"); (0 until ts.length).joinToString("") { ts.item(it).textContent } }
        } ?: emptyList()
        // Noms et fichiers des feuilles, dans l'ordre du classeur
        val wb = files["xl/workbook.xml"]?.let { doc(it) }
        val rels = files["xl/_rels/workbook.xml.rels"]?.let { doc(it) }
        val relTarget = HashMap<String, String>()
        rels?.getElementsByTagName("Relationship")?.let { l -> for (i in 0 until l.length) { val e = l.item(i) as org.w3c.dom.Element; relTarget[e.getAttribute("Id")] = e.getAttribute("Target") } }
        val sheets = ArrayList<Pair<String, String>>()
        wb?.getElementsByTagName("sheet")?.let { l -> for (i in 0 until l.length) {
            val e = l.item(i) as org.w3c.dom.Element
            val target = relTarget[e.getAttribute("r:id")] ?: "worksheets/sheet${i + 1}.xml"
            sheets += e.getAttribute("name") to ("xl/" + target.removePrefix("/xl/").removePrefix("/"))
        } }
        if (sheets.isEmpty()) files.keys.filter { it.startsWith("xl/worksheets/sheet") }.sorted().forEachIndexed { i, p -> sheets += "Feuille ${i + 1}" to p }
        return sheets.mapNotNull { (name, path) ->
            val b = files[path] ?: return@mapNotNull null
            val d = doc(b)
            val rowsXml = d.getElementsByTagName("row")
            val rows = ArrayList<List<String>>()
            for (i in 0 until rowsXml.length) {
                val cells = (rowsXml.item(i) as org.w3c.dom.Element).getElementsByTagName("c")
                val row = ArrayList<String>()
                for (j in 0 until cells.length) {
                    val c = cells.item(j) as org.w3c.dom.Element
                    val ref = c.getAttribute("r").takeWhile { it.isLetter() }
                    val col = if (ref.isEmpty()) row.size else ref.fold(0) { a, ch -> a * 26 + (ch - 'A' + 1) } - 1
                    while (row.size < col) row += ""
                    val t = c.getAttribute("t")
                    val v = c.getElementsByTagName("v").item(0)?.textContent ?: ""
                    row += when (t) {
                        "s" -> shared.getOrNull(v.toIntOrNull() ?: -1) ?: ""
                        "inlineStr" -> { val ts = c.getElementsByTagName("t"); (0 until ts.length).joinToString("") { ts.item(it).textContent } }
                        else -> v
                    }
                }
                if (row.any { it.isNotEmpty() }) rows += row
            }
            Table(name, rows.firstOrNull() ?: emptyList(), rows.drop(1))
        }
    }
}

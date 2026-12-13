package fr.navgps.app.regionbuild

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.GZIPInputStream

class PmtilesExtractTest {
    @Test fun hilbert() {
        assertEquals(0L, Pmtiles.zxyToTileId(0, 0, 0))
        assertEquals(1L, Pmtiles.zxyToTileId(1, 0, 0))
        assertEquals(2L, Pmtiles.zxyToTileId(1, 0, 1))
        assertEquals(3L, Pmtiles.zxyToTileId(1, 1, 1))
        assertEquals(4L, Pmtiles.zxyToTileId(1, 1, 0))
        assertEquals(5L, Pmtiles.zxyToTileId(2, 0, 0))
        assertEquals(19078479L, Pmtiles.zxyToTileId(12, 3423, 1763)) // valeur de référence de la spécification
    }

    @Test fun extractMonaco() {
        val dir = File(System.getProperty("java.io.tmpdir"), "pmx-test").apply { deleteRecursively(); mkdirs() }
        val out = File(dir, "monaco.pmtiles")
        val src = HttpRangeSource(OkHttpClient(), MapSources.PROTOMAPS_V4)
        val ex = PmtilesExtractor(src, doubleArrayOf(7.40, 43.72, 7.44, 43.76), 15, out, File(dir, "work"))
        val plan = ex.plan()
        println("tuiles: ${plan.entries.size}, requêtes: ${plan.ranges.size}, maxzoom source ${plan.header.maxZoom}")
        ex.run(plan)
        println("taille: ${out.length()}")
        // Relecture : chaque tuile voulue doit être retrouvée et décodable
        val bytes = out.readBytes()
        val h = Pmtiles.parseHeader(bytes)
        val root = Pmtiles.decodeDirectory(Pmtiles.decompress(bytes.copyOfRange(h.rootOffset.toInt(), (h.rootOffset + h.rootLength).toInt()), h.internalCompression))
        assertTrue(root.isNotEmpty())
        val id = Pmtiles.zxyToTileId(15, Pmtiles.lonToX(7.42, 15), Pmtiles.latToY(43.735, 15))
        val e = root.last { it.tileId <= id }
        assertTrue(e.runLength > 0 && id < e.tileId + e.runLength)
        val tile = bytes.copyOfRange((h.dataOffset + e.offset).toInt(), (h.dataOffset + e.offset + e.length).toInt())
        val raw = if (h.tileCompression == 2) GZIPInputStream(tile.inputStream()).readBytes() else tile
        val text = String(raw, Charsets.ISO_8859_1)
        println("couches z15: " + listOf("earth", "water", "roads", "buildings", "pois", "places", "landuse").filter { text.contains(it) })
        assertTrue(text.contains("roads"))
        // Métadonnées
        println(String(Pmtiles.decompress(bytes.copyOfRange(h.metadataOffset.toInt(), (h.metadataOffset + h.metadataLength).toInt()), h.internalCompression)).take(400))
        // Reprise : relancer ne doit rien casser
        ex.run(ex.plan()); assertEquals(bytes.size.toLong(), out.length())
    }

    /** Extraction d'une zone libre (NAVGPS_BBOX=ouest,sud,est,nord) pour les essais de rendu. */
    @Test fun extractCustom() {
        val spec = System.getenv("NAVGPS_BBOX") ?: return
        val b = spec.split(',').map { it.toDouble() }.toDoubleArray()
        val dir = File(System.getProperty("java.io.tmpdir"), "pmx-custom").apply { mkdirs() }
        val ex = PmtilesExtractor(HttpRangeSource(OkHttpClient(), MapSources.PROTOMAPS_V4), b, 15, File(dir, "custom.pmtiles"), File(dir, "work"))
        val plan = ex.plan()
        val bytes = plan.entries.map { it.offset to it.length }.distinct().sumOf { it.second.toLong() }
        println("plan: ${plan.entries.size} tuiles, ${plan.ranges.size} requêtes, ${bytes / 1_000_000} Mo")
        if (System.getenv("NAVGPS_PLAN_ONLY") != null) return
        val t = System.currentTimeMillis()
        ex.run(plan)
        println("custom: ${plan.entries.size} tuiles, ${plan.ranges.size} requêtes, ${File(dir, "custom.pmtiles").length() / 1_000_000} Mo en ${(System.currentTimeMillis() - t) / 1000} s")
    }
}

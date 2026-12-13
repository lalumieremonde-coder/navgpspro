package fr.navgps.app.regionbuild

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TerrainBuildTest {
    private val andorra = doubleArrayOf(1.40, 42.42, 1.79, 42.66)

    @Test fun archiveIsValidAndResumes() {
        val dir = File(System.getProperty("java.io.tmpdir"), "terrain-test").apply { deleteRecursively(); mkdirs() }
        var calls = 0
        var failAfter = 30
        val fake: (Int, Long, Long) -> ByteArray? = { z, x, y ->
            calls++
            if (calls > failAfter) throw InterruptedException("coupure simulée")
            if (z == 3) null else "tile-$z-$x-$y".toByteArray()
        }
        val out = File(dir, "terrain.pmtiles")
        runCatching { TerrainBuild(fake, andorra, out, File(dir, "work"), maxZoom = 10).run() }
        failAfter = Int.MAX_VALUE
        val before = calls
        TerrainBuild(fake, andorra, out, File(dir, "work"), maxZoom = 10).run()
        val total = (0..10).sumOf { z -> (Pmtiles.lonToX(andorra[2], z) - Pmtiles.lonToX(andorra[0], z) + 1) * (Pmtiles.latToY(andorra[1], z) - Pmtiles.latToY(andorra[3], z) + 1) }.toInt()
        // reprise : les tuiles déjà téléchargées ne le sont pas une 2e fois (au plus un lot de 24 refait)
        assertTrue("appels=${calls - before} total=$total", calls - before <= total - 30 + 24 + 6)
        val bytes = out.readBytes()
        val h = Pmtiles.parseHeader(bytes)
        assertEquals(2, h.tileType); assertEquals(10, h.maxZoom)
        val root = Pmtiles.decodeDirectory(Pmtiles.decompress(bytes.copyOfRange(h.rootOffset.toInt(), (h.rootOffset + h.rootLength).toInt()), h.internalCompression))
        assertEquals(total - 1, root.size) // la tuile vide du zoom 3 n'est pas référencée
        val e = root.first { it.tileId == Pmtiles.zxyToTileId(10, Pmtiles.lonToX(1.5, 10), Pmtiles.latToY(42.5, 10)) }
        val data = String(bytes, (h.dataOffset + e.offset).toInt(), e.length)
        assertEquals("tile-10-${Pmtiles.lonToX(1.5, 10)}-${Pmtiles.latToY(42.5, 10)}", data)

        // Archive réelle (réseau), pour vérifier le rendu : NAVGPS_TERRAIN_OUT=/chemin/terrain.pmtiles
        System.getenv("NAVGPS_TERRAIN_OUT")?.let { path ->
            TerrainBuild(TerrainBuild.httpFetcher(okhttp3.OkHttpClient()), andorra, File(path), File(dir, "real")).run()
        }
    }
}

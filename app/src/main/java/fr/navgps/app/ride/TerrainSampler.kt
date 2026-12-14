package fr.navgps.app.ride

import android.graphics.BitmapFactory
import fr.navgps.app.regionbuild.Pmtiles
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/**
 * Altitude d'un point d'après le relief déjà installé avec les cartes (terrain.pmtiles : tuiles « terrarium »
 * du zoom le plus fort, ≈ 100 m). Hors ligne, sans rien télécharger.
 */
class TerrainSampler(files: List<File>) : AutoCloseable {
    private class Archive(val raf: RandomAccessFile, val h: Pmtiles.Header, val root: List<Pmtiles.Entry>)

    private val archives = files.filter { it.exists() && it.length() > Pmtiles.HEADER_LEN }.mapNotNull { f ->
        runCatching {
            val raf = RandomAccessFile(f, "r")
            val hb = ByteArray(Pmtiles.HEADER_LEN); raf.seek(0); raf.readFully(hb)
            val h = Pmtiles.parseHeader(hb)
            Archive(raf, h, Pmtiles.decodeDirectory(Pmtiles.decompress(read(raf, h.rootOffset, h.rootLength.toInt()), h.internalCompression)))
        }.getOrNull()
    }
    private val cache = object : LinkedHashMap<String, IntArray?>(32, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, IntArray?>) = size > 24
    }

    val available get() = archives.isNotEmpty()

    fun elevation(lat: Double, lon: Double): Double? {
        for ((i, a) in archives.withIndex()) {
            val h = a.h
            if (lon * 1e7 < h.minLonE7 || lon * 1e7 > h.maxLonE7 || lat * 1e7 < h.minLatE7 || lat * 1e7 > h.maxLatE7) continue
            val z = h.maxZoom
            val n = (1 shl z).toDouble()
            val fx = (lon + 180.0) / 360.0 * n
            val latR = Math.toRadians(lat)
            val fy = (1.0 - ln(tan(latR) + 1 / kotlin.math.cos(latR)) / Math.PI) / 2.0 * n
            val x = floor(fx).toLong(); val y = floor(fy).toLong()
            val px = tile(i, a, z, x, y) ?: continue
            val size = kotlin.math.sqrt(px.size.toDouble()).toInt()
            // Interpolation bilinéaire dans la tuile
            val u = (fx - x) * size - 0.5; val v = (fy - y) * size - 0.5
            val x0 = floor(u).toInt().coerceIn(0, size - 1); val y0 = floor(v).toInt().coerceIn(0, size - 1)
            val x1 = (x0 + 1).coerceAtMost(size - 1); val y1 = (y0 + 1).coerceAtMost(size - 1)
            val tx = (u - x0).coerceIn(0.0, 1.0); val ty = (v - y0).coerceIn(0.0, 1.0)
            fun e(xx: Int, yy: Int): Double { val c = px[yy * size + xx]; return ((c shr 16 and 0xff) * 256.0 + (c shr 8 and 0xff) + (c and 0xff) / 256.0) - 32768.0 }
            return (e(x0, y0) * (1 - tx) + e(x1, y0) * tx) * (1 - ty) + (e(x0, y1) * (1 - tx) + e(x1, y1) * tx) * ty
        }
        return null
    }

    private fun tile(i: Int, a: Archive, z: Int, x: Long, y: Long): IntArray? {
        val key = "$i/$z/$x/$y"
        if (cache.containsKey(key)) return cache[key]
        val px = runCatching {
            val e = find(a, Pmtiles.zxyToTileId(z, x, y)) ?: return@runCatching null
            val bytes = Pmtiles.decompress(read(a.raf, a.h.dataOffset + e.offset, e.length), a.h.tileCompression.coerceAtLeast(1))
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
            IntArray(bmp.width * bmp.height).also { bmp.getPixels(it, 0, bmp.width, 0, 0, bmp.width, bmp.height); bmp.recycle() }
        }.getOrNull()
        cache[key] = px
        return px
    }

    private fun find(a: Archive, id: Long): Pmtiles.Entry? {
        var dir = a.root
        repeat(4) {
            val e = lookup(dir, id) ?: return null
            if (e.runLength > 0) return e
            dir = Pmtiles.decodeDirectory(Pmtiles.decompress(read(a.raf, a.h.leafOffset + e.offset, e.length), a.h.internalCompression))
        }
        return null
    }

    private fun lookup(dir: List<Pmtiles.Entry>, id: Long): Pmtiles.Entry? {
        var lo = 0; var hi = dir.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val c = dir[mid].tileId
            if (c < id) lo = mid + 1 else if (c > id) hi = mid - 1 else return dir[mid]
        }
        if (hi >= 0) {
            val e = dir[hi]
            if (e.runLength == 0) return e
            if (id - e.tileId < e.runLength) return e
        }
        return null
    }

    override fun close() { archives.forEach { runCatching { it.raf.close() } } }

    private companion object {
        fun read(raf: RandomAccessFile, off: Long, len: Int): ByteArray = ByteArray(len).also { synchronized(raf) { raf.seek(off); raf.readFully(it) } }
    }
}

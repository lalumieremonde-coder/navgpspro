package fr.navgps.app.regionbuild

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Relief (ombrage des pentes) : tuiles d'altitude « terrarium » (données ouvertes Mapzen/AWS,
 * issues du SRTM et d'autres sources publiques), téléchargées pour l'emprise de la région
 * du zoom 0 à [maxZoom] et rangées dans une archive PMTiles locale lue par MapLibre (source raster-dem).
 * Reprise possible : les tuiles déjà téléchargées sont gardées dans le dossier de travail.
 */
class TerrainBuild(
    private val fetch: (z: Int, x: Long, y: Long) -> ByteArray?,
    private val bbox: DoubleArray,
    private val out: File,
    private val workDir: File,
    private val maxZoom: Int = MAX_ZOOM,
) {
    var onProgress: ((done: Int, total: Int) -> Unit)? = null

    private data class Tile(val id: Long, val z: Int, val x: Long, val y: Long)

    fun run() {
        workDir.mkdirs()
        val tiles = ArrayList<Tile>()
        for (z in 0..maxZoom) {
            for (x in Pmtiles.lonToX(bbox[0], z)..Pmtiles.lonToX(bbox[2], z))
                for (y in Pmtiles.latToY(bbox[3], z)..Pmtiles.latToY(bbox[1], z)) tiles += Tile(Pmtiles.zxyToTileId(z, x, y), z, x, y)
        }
        tiles.sortBy { it.id }
        val dataFile = File(workDir, "terrain.data")
        val indexFile = File(workDir, "terrain.index") // (id, longueur) des tuiles déjà écrites, dans l'ordre
        val done = ArrayList<Pair<Long, Int>>()
        if (indexFile.exists() && dataFile.exists()) runCatching {
            DataInputStream(indexFile.inputStream().buffered()).use { i -> while (i.available() > 0) done += i.readLong() to i.readInt() }
        }.onFailure { done.clear() }
        val written = done.sumOf { it.second.toLong() }
        if (!dataFile.exists() || dataFile.length() < written) done.clear()
        if (done.isEmpty()) { indexFile.delete(); dataFile.delete() }

        val pool = Executors.newFixedThreadPool(6)
        try {
            RandomAccessFile(dataFile, "rw").use { raf ->
                raf.setLength(done.sumOf { it.second.toLong() }); raf.seek(raf.length())
                DataOutputStream(java.io.FileOutputStream(indexFile, true).buffered()).use { idx ->
                    var k = done.size
                    while (k < tiles.size) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        val batch = tiles.subList(k, minOf(k + 24, tiles.size))
                        val futures = batch.map { t -> pool.submit(Callable { retry { fetch(t.z, t.x, t.y) } }) }
                        for ((i, f) in futures.withIndex()) {
                            val bytes = f.get() ?: ByteArray(0) // tuile absente (pleine mer) : vide
                            raf.write(bytes)
                            idx.writeLong(batch[i].id); idx.writeInt(bytes.size)
                            done += batch[i].id to bytes.size
                        }
                        idx.flush()
                        k += batch.size
                        onProgress?.invoke(k, tiles.size)
                    }
                }
            }
        } finally { pool.shutdownNow() }

        // Archive PMTiles : les tuiles vides ne sont pas référencées
        val entries = ArrayList<Pmtiles.Entry>()
        var off = 0L
        for ((id, len) in done) {
            if (len > 0) entries += Pmtiles.Entry(id, off, len, 1)
            off += len
        }
        val (root, leaves) = Pmtiles.buildDirectories(entries)
        val meta = Pmtiles.gzip("""{"name":"NavGPS relief","attribution":"Mapzen terrain tiles (SRTM, données publiques)","encoding":"terrarium"}""".toByteArray())
        val rootOff = Pmtiles.HEADER_LEN.toLong()
        val metaOff = rootOff + root.size
        val leafOff = metaOff + meta.size
        val dataOff = leafOff + leaves.size
        val e7 = { v: Double -> (v * 1e7).toInt() }
        val h = Pmtiles.Header(
            rootOff, root.size.toLong(), metaOff, meta.size.toLong(), leafOff, leaves.size.toLong(), dataOff, off,
            entries.size.toLong(), entries.size.toLong(), entries.size.toLong(), clustered = true,
            internalCompression = 2, tileCompression = 1, tileType = 2, // gzip, aucune, PNG
            minZoom = 0, maxZoom = maxZoom,
            minLonE7 = e7(bbox[0]), minLatE7 = e7(bbox[1]), maxLonE7 = e7(bbox[2]), maxLatE7 = e7(bbox[3]),
            centerZoom = minOf(8, maxZoom), centerLonE7 = e7((bbox[0] + bbox[2]) / 2), centerLatE7 = e7((bbox[1] + bbox[3]) / 2),
        )
        val tmp = File(out.path + ".tmp")
        tmp.outputStream().buffered(1 shl 16).use { o ->
            o.write(Pmtiles.serializeHeader(h)); o.write(root); o.write(meta); o.write(leaves)
            dataFile.inputStream().use { it.copyTo(o, 1 shl 16) }
        }
        out.delete()
        check(tmp.renameTo(out)) { "Impossible d'écrire ${out.name}" }
        dataFile.delete(); indexFile.delete()
    }

    private fun <T> retry(block: () -> T): T {
        var last: Throwable? = null
        repeat(4) { attempt ->
            try { return block() } catch (e: InterruptedException) { throw e } catch (e: Throwable) {
                last = e; Thread.sleep(1000L * (attempt + 1))
            }
        }
        throw last!!
    }

    companion object {
        /** Zoom 10 : environ 150 m par pixel, suffisant pour voir vallées et montagnes (surzoomé ensuite). */
        const val MAX_ZOOM = 10
        const val URL = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/%d/%d/%d.png"

        /** Téléchargement d'une tuile (null si absente : 403/404 en pleine mer). */
        fun httpFetcher(http: okhttp3.OkHttpClient): (Int, Long, Long) -> ByteArray? = { z, x, y ->
            http.newCall(okhttp3.Request.Builder().url(URL.format(z, x, y)).build()).execute().use { r ->
                when {
                    r.isSuccessful -> r.body!!.bytes()
                    r.code == 404 || r.code == 403 -> null
                    else -> throw java.io.IOException("Relief : erreur ${r.code}")
                }
            }
        }
    }
}

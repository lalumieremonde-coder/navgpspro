package fr.navgps.app.regionbuild

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/**
 * Lecture/écriture minimale du format PMTiles v3 (https://github.com/protomaps/PMTiles/blob/main/spec/v3/spec.md),
 * et extraction d'une zone d'une archive distante par requêtes HTTP « Range », comme « pmtiles extract ».
 * Code JVM pur (testé hors Android).
 */
object Pmtiles {
    const val HEADER_LEN = 127
    private const val ROOT_MAX = 16_384 - HEADER_LEN

    data class Header(
        val rootOffset: Long, val rootLength: Long,
        val metadataOffset: Long, val metadataLength: Long,
        val leafOffset: Long, val leafLength: Long,
        val dataOffset: Long, val dataLength: Long,
        val addressedTiles: Long, val tileEntries: Long, val tileContents: Long,
        val clustered: Boolean, val internalCompression: Int, val tileCompression: Int, val tileType: Int,
        val minZoom: Int, val maxZoom: Int,
        val minLonE7: Int, val minLatE7: Int, val maxLonE7: Int, val maxLatE7: Int,
        val centerZoom: Int, val centerLonE7: Int, val centerLatE7: Int,
    )

    data class Entry(val tileId: Long, val offset: Long, val length: Int, val runLength: Int)

    fun parseHeader(b: ByteArray): Header {
        require(b.size >= HEADER_LEN && String(b, 0, 7, Charsets.US_ASCII) == "PMTiles" && b[7].toInt() == 3) { "Archive PMTiles v3 invalide" }
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        fun l(o: Int) = bb.getLong(o)
        fun i(o: Int) = bb.getInt(o)
        fun u8(o: Int) = b[o].toInt() and 0xff
        return Header(
            l(8), l(16), l(24), l(32), l(40), l(48), l(56), l(64), l(72), l(80), l(88),
            u8(96) == 1, u8(97), u8(98), u8(99), u8(100), u8(101),
            i(102), i(106), i(110), i(114), u8(118), i(119), i(123),
        )
    }

    fun serializeHeader(h: Header): ByteArray {
        val bb = ByteBuffer.allocate(HEADER_LEN).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("PMTiles".toByteArray(Charsets.US_ASCII)); bb.put(3)
        listOf(h.rootOffset, h.rootLength, h.metadataOffset, h.metadataLength, h.leafOffset, h.leafLength,
            h.dataOffset, h.dataLength, h.addressedTiles, h.tileEntries, h.tileContents).forEach { bb.putLong(it) }
        bb.put((if (h.clustered) 1 else 0).toByte()); bb.put(h.internalCompression.toByte())
        bb.put(h.tileCompression.toByte()); bb.put(h.tileType.toByte())
        bb.put(h.minZoom.toByte()); bb.put(h.maxZoom.toByte())
        bb.putInt(h.minLonE7); bb.putInt(h.minLatE7); bb.putInt(h.maxLonE7); bb.putInt(h.maxLatE7)
        bb.put(h.centerZoom.toByte()); bb.putInt(h.centerLonE7); bb.putInt(h.centerLatE7)
        return bb.array()
    }

    // ---------- Compression interne ----------
    fun decompress(b: ByteArray, compression: Int): ByteArray = when (compression) {
        1 -> b // aucune
        2 -> GZIPInputStream(ByteArrayInputStream(b)).use { it.readBytes() }
        else -> error("Compression PMTiles non gérée : $compression")
    }

    fun gzip(b: ByteArray): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    // ---------- Répertoires ----------
    private fun readVarint(b: ByteArray, pos: IntArray): Long {
        var shift = 0; var r = 0L
        while (true) {
            val x = b[pos[0]++].toInt() and 0xff
            r = r or ((x and 0x7f).toLong() shl shift)
            if (x and 0x80 == 0) return r
            shift += 7
        }
    }

    private fun writeVarint(o: ByteArrayOutputStream, v0: Long) {
        var v = v0
        while (v >= 0x80) { o.write(((v and 0x7f) or 0x80).toInt()); v = v ushr 7 }
        o.write(v.toInt())
    }

    fun decodeDirectory(raw: ByteArray): List<Entry> {
        val p = intArrayOf(0)
        val n = readVarint(raw, p).toInt()
        val ids = LongArray(n); val runs = IntArray(n); val lens = IntArray(n); val offs = LongArray(n)
        var last = 0L
        for (i in 0 until n) { last += readVarint(raw, p); ids[i] = last }
        for (i in 0 until n) runs[i] = readVarint(raw, p).toInt()
        for (i in 0 until n) lens[i] = readVarint(raw, p).toInt()
        for (i in 0 until n) {
            val v = readVarint(raw, p)
            offs[i] = if (v == 0L && i > 0) offs[i - 1] + lens[i - 1] else v - 1
        }
        return List(n) { Entry(ids[it], offs[it], lens[it], runs[it]) }
    }

    fun encodeDirectory(entries: List<Entry>): ByteArray {
        val o = ByteArrayOutputStream()
        writeVarint(o, entries.size.toLong())
        var last = 0L
        for (e in entries) { writeVarint(o, e.tileId - last); last = e.tileId }
        for (e in entries) writeVarint(o, e.runLength.toLong())
        for (e in entries) writeVarint(o, e.length.toLong())
        for ((i, e) in entries.withIndex()) {
            if (i > 0 && e.offset == entries[i - 1].offset + entries[i - 1].length) writeVarint(o, 0) else writeVarint(o, e.offset + 1)
        }
        return o.toByteArray()
    }

    /** Répertoire racine + feuilles (gzip), selon la méthode de go-pmtiles. */
    fun buildDirectories(entries: List<Entry>): Pair<ByteArray, ByteArray> {
        val all = gzip(encodeDirectory(entries))
        if (all.size <= ROOT_MAX || entries.size < 2) return all to ByteArray(0)
        var leafSize = 4096.coerceAtLeast(entries.size / 3000)
        while (true) {
            val leaves = ByteArrayOutputStream()
            val root = ArrayList<Entry>()
            var i = 0
            while (i < entries.size) {
                val chunk = entries.subList(i, minOf(i + leafSize, entries.size))
                val enc = gzip(encodeDirectory(chunk))
                root += Entry(chunk[0].tileId, leaves.size().toLong(), enc.size, 0)
                leaves.write(enc)
                i += leafSize
            }
            val r = gzip(encodeDirectory(root))
            if (r.size <= ROOT_MAX) return r to leaves.toByteArray()
            leafSize = (leafSize * 1.2).toInt()
        }
    }

    // ---------- Identifiants de tuiles (courbe de Hilbert) ----------
    fun zxyToTileId(z: Int, x: Long, y: Long): Long {
        var acc = 0L
        for (t in 0 until z) acc += (1L shl t) * (1L shl t)
        val n = 1L shl z
        var tx = x; var ty = y; var d = 0L
        var s = n / 2
        while (s > 0) {
            val rx = if (tx and s > 0) 1L else 0L
            val ry = if (ty and s > 0) 1L else 0L
            d += s * s * ((3 * rx) xor ry)
            // rotation
            if (ry == 0L) {
                if (rx == 1L) { tx = s - 1 - tx; ty = s - 1 - ty }
                val t = tx; tx = ty; ty = t
            }
            s /= 2
        }
        return acc + d
    }

    fun lonToX(lon: Double, z: Int): Long = floor((lon + 180.0) / 360.0 * (1 shl z)).toLong().coerceIn(0, (1L shl z) - 1)
    fun latToY(lat: Double, z: Int): Long {
        val r = Math.toRadians(lat.coerceIn(-85.05112878, 85.05112878))
        return floor((1.0 - ln(tan(r) + 1.0 / kotlin.math.cos(r)) / PI) / 2.0 * (1 shl z)).toLong().coerceIn(0, (1L shl z) - 1)
    }

    /** Identifiants triés de toutes les tuiles qui recouvrent l'emprise, du zoom 0 à maxZoom. */
    fun tileIdsForBbox(west: Double, south: Double, east: Double, north: Double, maxZoom: Int): LongArray {
        var count = 0L
        for (z in 0..maxZoom) count += (lonToX(east, z) - lonToX(west, z) + 1) * (latToY(south, z) - latToY(north, z) + 1)
        require(count < 20_000_000) { "Zone trop grande ($count tuiles)" }
        val out = LongArray(count.toInt())
        var k = 0
        for (z in 0..maxZoom) {
            for (x in lonToX(west, z)..lonToX(east, z)) for (y in latToY(north, z)..latToY(south, z)) out[k++] = zxyToTileId(z, x, y)
        }
        out.sort()
        return out
    }
}

/** Source d'octets à accès aléatoire (HTTP Range ou fichier local pour les tests). */
interface RangeSource {
    fun read(offset: Long, length: Long): ByteArray
    /** Identifiant de version (ETag) : si la source change, l'extraction reprend de zéro. */
    val version: String
}

/**
 * Extraction d'une zone d'une archive PMTiles distante vers un fichier local.
 * Reprise : la liste des tuiles est recalculée à l'identique, et les données déjà écrites sont conservées.
 */
class PmtilesExtractor(
    private val src: RangeSource,
    private val bbox: DoubleArray, // ouest, sud, est, nord
    private val maxZoom: Int,
    private val out: File,
    private val workDir: File,
) {
    class Plan(val header: Pmtiles.Header, val entries: List<Pmtiles.Entry>, val ranges: List<LongArray>, val metadata: ByteArray)

    var onProgress: ((done: Long, total: Long) -> Unit)? = null

    /** Taille estimée des données (octets), après calcul du plan. */
    fun plan(): Plan {
        val h = Pmtiles.parseHeader(src.read(0, Pmtiles.HEADER_LEN.toLong()))
        require(h.internalCompression == 1 || h.internalCompression == 2) { "Compression interne non gérée" }
        val wanted = Pmtiles.tileIdsForBbox(bbox[0], bbox[1], bbox[2], bbox[3], minOf(maxZoom, h.maxZoom))
        val found = ArrayList<Pmtiles.Entry>() // entrées source (offset relatif aux données source), une par tuile voulue

        fun visit(dir: List<Pmtiles.Entry>, lo: Int, hi: Int) {
            // [lo, hi) : indices de « wanted » couverts par ce répertoire
            for ((i, e) in dir.withIndex()) {
                val end = if (i + 1 < dir.size) dir[i + 1].tileId else Long.MAX_VALUE
                var a = lowerBound(wanted, e.tileId, lo, hi)
                if (a >= hi || wanted[a] >= end) continue
                if (e.runLength == 0) {
                    val b = lowerBound(wanted, end, a, hi)
                    val leaf = Pmtiles.decodeDirectory(Pmtiles.decompress(src.read(h.leafOffset + e.offset, e.length.toLong()), h.internalCompression))
                    visit(leaf, a, b)
                } else {
                    val runEnd = e.tileId + e.runLength
                    while (a < hi && wanted[a] < runEnd) {
                        found += Pmtiles.Entry(wanted[a], e.offset, e.length, 1)
                        a++
                    }
                }
            }
        }
        val root = Pmtiles.decodeDirectory(Pmtiles.decompress(src.read(h.rootOffset, h.rootLength), h.internalCompression))
        visit(root, 0, wanted.size)
        found.sortBy { it.tileId }

        // Contenus uniques, triés par position dans la source ; regroupés en requêtes de ~4 Mo
        val unique = found.map { it.offset to it.length }.distinct().sortedBy { it.first }
        val ranges = ArrayList<LongArray>() // [offsetSource, longueur]
        for ((o, len) in unique) {
            val last = ranges.lastOrNull()
            if (last != null && o - (last[0] + last[1]) in 0..65_536 && last[1] + len < 4_000_000) {
                last[1] = o + len - last[0]
            } else ranges += longArrayOf(o, len.toLong())
        }
        val metadata = if (h.metadataLength > 0) src.read(h.metadataOffset, h.metadataLength) else ByteArray(0)
        return Plan(h, found, ranges, metadata)
    }

    fun run(plan: Plan = plan()) {
        workDir.mkdirs()
        val dataFile = File(workDir, "tiles.data")
        val state = File(workDir, "tiles.state")
        // État : version source ; nombre de requêtes terminées ; octets écrits
        var doneRanges = 0; var written = 0L
        if (state.exists() && dataFile.exists()) {
            val p = state.readText().split('\n')
            if (p.size >= 3 && p[0] == src.version + "|" + plan.ranges.size) { doneRanges = p[1].toInt(); written = p[2].toLong() }
        }
        // Nouvelle position de chaque contenu (offset source -> offset destination)
        val newOffset = HashMap<Long, Long>(plan.ranges.size * 4)
        val contents = plan.entries.map { it.offset to it.length }.distinct().sortedBy { it.first }
        var pos = 0L; var ci = 0
        val rangeStartPos = LongArray(plan.ranges.size + 1)
        val rangeFirstContent = IntArray(plan.ranges.size + 1)
        for ((ri, r) in plan.ranges.withIndex()) {
            rangeStartPos[ri] = pos
            rangeFirstContent[ri] = ci
            while (ci < contents.size && contents[ci].first < r[0] + r[1]) {
                newOffset[contents[ci].first] = pos; pos += contents[ci].second; ci++
            }
        }
        rangeStartPos[plan.ranges.size] = pos
        rangeFirstContent[plan.ranges.size] = ci
        val total = pos
        if (written != rangeStartPos[doneRanges]) { doneRanges = 0; written = 0 }

        RandomAccessFile(dataFile, "rw").use { raf ->
            raf.setLength(written); raf.seek(written)
            var ci2 = rangeFirstContent[doneRanges]
            for (ri in doneRanges until plan.ranges.size) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val r = plan.ranges[ri]
                val bytes = retry { src.read(plan.header.dataOffset + r[0], r[1]) }
                while (ci2 < contents.size && contents[ci2].first < r[0] + r[1]) {
                    val (o, len) = contents[ci2]
                    raf.write(bytes, (o - r[0]).toInt(), len)
                    ci2++
                }
                written = raf.filePointer
                state.writeText("${src.version}|${plan.ranges.size}\n${ri + 1}\n$written")
                onProgress?.invoke(written, total)
            }
        }

        // Répertoires de la nouvelle archive (regroupement des tuiles identiques consécutives)
        val outEntries = ArrayList<Pmtiles.Entry>()
        for (e in plan.entries) {
            val no = newOffset[e.offset]!!
            val last = outEntries.lastOrNull()
            if (last != null && last.offset == no && last.tileId + last.runLength == e.tileId) {
                outEntries[outEntries.size - 1] = last.copy(runLength = last.runLength + 1)
            } else outEntries += Pmtiles.Entry(e.tileId, no, e.length, 1)
        }
        val (root, leaves) = Pmtiles.buildDirectories(outEntries)
        val meta = plan.metadata
        val h0 = plan.header
        val rootOff = Pmtiles.HEADER_LEN.toLong()
        val metaOff = rootOff + root.size
        val leafOff = metaOff + meta.size
        val dataOff = leafOff + leaves.size
        val e7 = { v: Double -> (v * 1e7).toInt() }
        val h = h0.copy(
            rootOffset = rootOff, rootLength = root.size.toLong(),
            metadataOffset = metaOff, metadataLength = meta.size.toLong(),
            leafOffset = leafOff, leafLength = leaves.size.toLong(),
            dataOffset = dataOff, dataLength = total,
            addressedTiles = plan.entries.size.toLong(), tileEntries = outEntries.size.toLong(),
            tileContents = contents.size.toLong(), clustered = false,
            minZoom = 0, maxZoom = minOf(maxZoom, h0.maxZoom),
            minLonE7 = e7(bbox[0]), minLatE7 = e7(bbox[1]), maxLonE7 = e7(bbox[2]), maxLatE7 = e7(bbox[3]),
            centerZoom = minOf(10, maxZoom), centerLonE7 = e7((bbox[0] + bbox[2]) / 2), centerLatE7 = e7((bbox[1] + bbox[3]) / 2),
        )
        val tmp = File(out.path + ".tmp")
        tmp.outputStream().buffered(1 shl 16).use { o ->
            o.write(Pmtiles.serializeHeader(h)); o.write(root); o.write(meta); o.write(leaves)
            dataFile.inputStream().use { it.copyTo(o, 1 shl 16) }
        }
        out.delete()
        check(tmp.renameTo(out)) { "Impossible d'écrire ${out.name}" }
        dataFile.delete(); state.delete()
    }

    private fun <T> retry(block: () -> T): T {
        var wait = 2_000L
        repeat(6) { attempt ->
            try { return block() } catch (e: java.io.IOException) {
                if (attempt == 5) throw e
                Thread.sleep(wait); wait = (wait * 2).coerceAtMost(30_000)
            }
        }
        error("unreachable")
    }

    private fun lowerBound(a: LongArray, v: Long, lo: Int, hi: Int): Int {
        var l = lo; var h = hi
        while (l < h) { val m = (l + h) ushr 1; if (a[m] < v) l = m + 1 else h = m }
        return l
    }
}

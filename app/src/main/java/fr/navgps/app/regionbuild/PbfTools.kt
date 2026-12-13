package fr.navgps.app.regionbuild

import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.Inflater

/**
 * Outils minimaux sur les fichiers OpenStreetMap .osm.pbf (sans dépendance) :
 * emprise déclarée dans l'en-tête, et fusion de plusieurs extraits en un seul fichier
 * lisible par GraphHopper (tous les nœuds, puis tous les chemins, puis toutes les relations).
 */
object PbfTools {
    private class Proto(val b: ByteArray, var p: Int = 0, val end: Int = b.size) {
        fun more() = p < end
        fun varint(): Long {
            var shift = 0; var r = 0L
            while (true) {
                val x = b[p++].toInt() and 0xff
                r = r or ((x and 0x7f).toLong() shl shift)
                if (x and 0x80 == 0) return r
                shift += 7
            }
        }
        /** Renvoie (numéro de champ, type) */
        fun key(): Pair<Int, Int> { val k = varint(); return (k ushr 3).toInt() to (k and 7).toInt() }
        fun bytes(): Proto { val n = varint().toInt(); val s = p; p += n; return Proto(b, s, s + n) }
        fun skip(type: Int) {
            when (type) {
                0 -> varint()
                1 -> p += 8
                2 -> { val n = varint().toInt(); p += n }
                5 -> p += 4
                else -> error("type protobuf inconnu $type")
            }
        }
        fun string(): String { val x = bytes(); return String(b, x.p, x.end - x.p, Charsets.UTF_8) }
        fun copy(): ByteArray = b.copyOfRange(p, end)
    }

    private data class Item(val offset: Long, val size: Int, val rank: Int, val bytes: ByteArray?)

    private class RawBlob(val offset: Long, val size: Int, val type: String, val data: ByteArray?)

    /** Parcourt les blobs ; si wantData, renvoie aussi le contenu décompressé. */
    private fun forEachBlob(file: File, wantData: (String) -> Boolean, f: (RawBlob) -> Boolean) {
        DataInputStream(file.inputStream().buffered(1 shl 16)).use { input ->
            var offset = 0L
            while (true) {
                val hlen = try { input.readInt() } catch (_: EOFException) { break }
                val hb = ByteArray(hlen); input.readFully(hb)
                var type = ""; var dataSize = 0
                val h = Proto(hb)
                while (h.more()) {
                    val (n, t) = h.key()
                    when (n) { 1 -> type = h.string(); 3 -> dataSize = h.varint().toInt(); else -> h.skip(t) }
                }
                val db = ByteArray(dataSize); input.readFully(db)
                val data = if (wantData(type)) inflateBlob(db) else null
                if (!f(RawBlob(offset, 4 + hlen + dataSize, type, data))) break
                offset += 4 + hlen + dataSize
            }
        }
    }

    private fun inflateBlob(db: ByteArray): ByteArray {
        val p = Proto(db)
        var raw: ByteArray? = null; var zlib: ByteArray? = null; var rawSize = 0
        while (p.more()) {
            val (n, t) = p.key()
            when (n) {
                1 -> raw = p.bytes().copy()
                2 -> rawSize = p.varint().toInt()
                3 -> zlib = p.bytes().copy()
                else -> { if (t == 2) error("Compression .pbf non gérée (champ $n)"); p.skip(t) }
            }
        }
        if (raw != null) return raw
        val inf = Inflater()
        inf.setInput(zlib ?: error("Blob vide"))
        val out = ByteArray(rawSize)
        var k = 0
        while (k < rawSize && !inf.finished()) k += inf.inflate(out, k, rawSize - k)
        inf.end()
        return out
    }

    /** Emprise [ouest, sud, est, nord] déclarée dans l'en-tête, ou null. */
    fun bbox(file: File): DoubleArray? {
        var res: DoubleArray? = null
        forEachBlob(file, { it == "OSMHeader" }) { blob ->
            if (blob.data != null) {
                val p = Proto(blob.data)
                while (p.more()) {
                    val (n, t) = p.key()
                    if (n == 1) {
                        val b = p.bytes(); val v = LongArray(5)
                        while (b.more()) {
                            val (m, _) = b.key(); val raw = b.varint()
                            v[m] = (raw ushr 1) xor -(raw and 1) // zigzag
                        }
                        res = doubleArrayOf(v[1] / 1e9, v[4] / 1e9, v[2] / 1e9, v[3] / 1e9)
                    } else p.skip(t)
                }
            }
            false
        }
        return res
    }

    private fun groupRank(g: Proto): Int {
        var rank = -1
        while (g.more()) {
            val (m, tt) = g.key()
            val r = when (m) { 1, 2 -> 0; 3 -> 1; 4 -> 2; else -> -1 }
            if (r >= 0) rank = r
            g.skip(tt)
        }
        return rank
    }

    /**
     * Rangs présents dans un bloc (0 = nœuds, 1 = chemins, 2 = relations).
     * Si le bloc mélange plusieurs types (anciens fichiers), renvoie aussi un bloc réencodé par type.
     */
    private fun splitBlock(data: ByteArray): Map<Int, ByteArray?> {
        val p = Proto(data)
        val ranks = LinkedHashSet<Int>()
        while (p.more()) {
            val (n, t) = p.key()
            if (n == 2 && t == 2) ranks += groupRank(p.bytes()) else p.skip(t)
        }
        ranks.remove(-1)
        if (ranks.size <= 1) return mapOf((ranks.firstOrNull() ?: -1) to null)
        return ranks.associateWith { rank ->
            val o = java.io.ByteArrayOutputStream()
            val q = Proto(data)
            while (q.more()) {
                val start = q.p
                val (n, t) = q.key()
                if (n == 2 && t == 2) {
                    val g = q.bytes()
                    if (groupRank(Proto(g.b, g.p, g.end)) != rank) continue
                } else q.skip(t)
                o.write(data, start, q.p - start)
            }
            encodeBlob(o.toByteArray())
        }
    }

    private fun varintBytes(o: java.io.ByteArrayOutputStream, v0: Long) {
        var v = v0
        while (v >= 0x80) { o.write(((v and 0x7f) or 0x80).toInt()); v = v ushr 7 }
        o.write(v.toInt())
    }

    /** Blob OSMData complet (longueur + en-tête + données compressées). */
    private fun encodeBlob(block: ByteArray): ByteArray {
        val def = java.util.zip.Deflater()
        def.setInput(block); def.finish()
        val z = java.io.ByteArrayOutputStream()
        val buf = ByteArray(1 shl 16)
        while (!def.finished()) z.write(buf, 0, def.deflate(buf))
        def.end()
        val blob = java.io.ByteArrayOutputStream()
        blob.write(0x10); varintBytes(blob, block.size.toLong())
        blob.write(0x1a); varintBytes(blob, z.size().toLong()); z.writeTo(blob)
        val hdr = java.io.ByteArrayOutputStream()
        val type = "OSMData".toByteArray()
        hdr.write(0x0a); varintBytes(hdr, type.size.toLong()); hdr.write(type)
        hdr.write(0x18); varintBytes(hdr, blob.size().toLong())
        val out = java.io.ByteArrayOutputStream()
        val hl = hdr.size()
        out.write(hl ushr 24); out.write(hl ushr 16); out.write(hl ushr 8); out.write(hl)
        hdr.writeTo(out); blob.writeTo(out)
        return out.toByteArray()
    }

    // ---------- Identifiants et filtrage des éléments d'un bloc ----------

    private fun zz(v: Long) = (v ushr 1) xor -(v and 1)

    private fun packedSint(p: Proto): LongArray {
        val out = ArrayList<Long>(); var acc = 0L
        while (p.more()) { acc += zz(p.varint()); out += acc }
        return out.toLongArray()
    }

    /** Identifiants (dans l'ordre) des éléments du rang demandé dans un bloc. */
    private fun blockIds(data: ByteArray, rank: Int): LongArray {
        val ids = ArrayList<Long>()
        val p = Proto(data)
        while (p.more()) {
            val (n, t) = p.key()
            if (n != 2 || t != 2) { p.skip(t); continue }
            val g = p.bytes()
            while (g.more()) {
                val (m, tt) = g.key()
                when {
                    rank == 0 && m == 2 -> { val d = g.bytes(); while (d.more()) { val (k, kt) = d.key(); if (k == 1) packedSint(d.bytes()).forEach { ids += it } else d.skip(kt) } }
                    (rank == 0 && m == 1) || (rank == 1 && m == 3) || (rank == 2 && m == 4) -> {
                        val e = g.bytes()
                        while (e.more()) { val (k, kt) = e.key(); if (k == 1) { val v = e.varint(); ids += if (m == 1) zz(v) else v; break } else e.skip(kt) }
                    }
                    else -> g.skip(tt)
                }
            }
        }
        return ids.toLongArray()
    }

    private fun writeKey(o: java.io.ByteArrayOutputStream, field: Int, type: Int) = varintBytes(o, ((field shl 3) or type).toLong())
    private fun writeBytes(o: java.io.ByteArrayOutputStream, field: Int, b: ByteArray, off: Int = 0, len: Int = b.size) {
        writeKey(o, field, 2); varintBytes(o, len.toLong()); o.write(b, off, len)
    }
    private fun packed(values: LongArray, delta: Boolean, zigzag: Boolean): ByteArray {
        val o = java.io.ByteArrayOutputStream(); var last = 0L
        for (v0 in values) {
            val v = if (delta) v0 - last else v0; last = v0
            varintBytes(o, if (zigzag) (v shl 1) xor (v shr 63) else v)
        }
        return o.toByteArray()
    }

    /** Réencode un bloc sans les éléments dont l'identifiant est dans « drop ». */
    private fun filterBlock(data: ByteArray, rank: Int, drop: Set<Long>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val p = Proto(data)
        while (p.more()) {
            val start = p.p
            val (n, t) = p.key()
            if (n != 2 || t != 2) { p.skip(t); out.write(data, start, p.p - start); continue }
            val g = p.bytes()
            if (groupRank(Proto(g.b, g.p, g.end)) != rank) continue
            val ng = java.io.ByteArrayOutputStream()
            while (g.more()) {
                val gs = g.p
                val (m, tt) = g.key()
                if (rank == 0 && m == 2) {
                    // DenseNodes : on décode id/lat/lon/tags, on retire les doublons, on réencode (sans DenseInfo)
                    val d = g.bytes()
                    var ids = LongArray(0); var lats = LongArray(0); var lons = LongArray(0)
                    val kv = ArrayList<Long>()
                    while (d.more()) {
                        val (k, kt) = d.key()
                        when (k) {
                            1 -> ids = packedSint(d.bytes())
                            8 -> lats = packedSint(d.bytes())
                            9 -> lons = packedSint(d.bytes())
                            10 -> { val x = d.bytes(); while (x.more()) kv += x.varint() }
                            else -> d.skip(kt)
                        }
                    }
                    val keep = ids.indices.filter { ids[it] !in drop }
                    val kvOut = ArrayList<Long>()
                    if (kv.isNotEmpty()) {
                        var j = 0
                        for (i in ids.indices) {
                            val s0 = j
                            while (kv[j] != 0L) j += 2
                            if (ids[i] !in drop) for (q in s0..j) kvOut += kv[q]
                            j++
                        }
                    }
                    if (keep.isEmpty()) continue
                    val dn = java.io.ByteArrayOutputStream()
                    writeBytes(dn, 1, packed(LongArray(keep.size) { ids[keep[it]] }, true, true))
                    writeBytes(dn, 8, packed(LongArray(keep.size) { lats[keep[it]] }, true, true))
                    writeBytes(dn, 9, packed(LongArray(keep.size) { lons[keep[it]] }, true, true))
                    if (kvOut.isNotEmpty()) writeBytes(dn, 10, packed(kvOut.toLongArray(), false, false))
                    writeBytes(ng, 2, dn.toByteArray())
                } else if ((rank == 0 && m == 1) || (rank == 1 && m == 3) || (rank == 2 && m == 4)) {
                    val e = g.bytes()
                    var id = 0L
                    val e2 = Proto(e.b, e.p, e.end)
                    while (e2.more()) { val (k, kt) = e2.key(); if (k == 1) { val v = e2.varint(); id = if (m == 1) zz(v) else v; break } else e2.skip(kt) }
                    if (id in drop) continue
                    ng.write(data, gs, g.p - gs)
                } else { g.skip(tt); ng.write(data, gs, g.p - gs) }
            }
            if (ng.size() > 0) writeBytes(out, 2, ng.toByteArray())
        }
        return out.toByteArray()
    }

    /** Lit et décompresse le bloc d'origine d'un élément d'index. */
    private fun readBlock(file: RandomAccessFile, it: Item): ByteArray {
        val b = ByteArray(it.size); file.seek(it.offset); file.readFully(b)
        val hl = ((b[0].toInt() and 0xff) shl 24) or ((b[1].toInt() and 0xff) shl 16) or ((b[2].toInt() and 0xff) shl 8) or (b[3].toInt() and 0xff)
        return inflateBlob(b.copyOfRange(4 + hl, b.size))
    }

    /** Parcours ordonné des identifiants d'un type dans un fichier (les extraits Geofabrik sont triés). */
    /** Copie filtrée d'un fichier (sert aux tests de fusion). */
    internal fun subset(input: File, out: File, keep: (rank: Int, id: Long) -> Boolean) {
        out.outputStream().buffered().use { o ->
            RandomAccessFile(input, "r").use { raf ->
                forEachBlob(input, { false }) { b ->
                    val raw = ByteArray(b.size); raf.seek(b.offset); raf.readFully(raw)
                    if (b.type == "OSMHeader") { o.write(raw); return@forEachBlob true }
                    val data = readBlock(raf, Item(b.offset, b.size, 0, null))
                    for (rank in 0..2) {
                        val ids = blockIds(data, rank)
                        if (ids.isEmpty()) continue
                        val drop = ids.filter { !keep(rank, it) }.toHashSet()
                        if (drop.size < ids.size) o.write(encodeBlob(filterBlock(data, rank, drop)))
                    }
                    true
                }
            }
        }
    }

    /** Nombre d'éléments en double retirés lors de la dernière fusion (diagnostic). */
    @Volatile var lastMergeRemoved = 0L

    private class IdCursor(private val file: RandomAccessFile, private val items: List<Item>) {
        fun close() = file.close()
        private var bi = 0
        private var ids = LongArray(0)
        private var k = 0
        /** Vrai si id est présent (les appels doivent se faire par id croissant). */
        fun contains(id: Long): Boolean {
            while (true) {
                while (k < ids.size && ids[k] < id) k++
                if (k < ids.size) return ids[k] == id
                if (bi >= items.size) return false
                val it = items[bi++]
                ids = blockIds(readBlock(file, it), it.rank); k = 0
            }
        }
    }

    /**
     * Fusionne plusieurs extraits : nœuds de tous les fichiers, puis chemins, puis relations.
     * Les éléments présents dans deux extraits voisins sont dupliqués, ce que GraphHopper tolère.
     */
    fun merge(inputs: List<File>, out: File, onProgress: (Float) -> Unit = {}) {
        require(inputs.isNotEmpty())
        if (inputs.size == 1) { inputs[0].copyTo(out, overwrite = true); return }
        val index = inputs.map { f ->
            val list = ArrayList<Item>()
            forEachBlob(f, { it == "OSMData" }) { b ->
                if (b.type == "OSMHeader") list += Item(b.offset, b.size, -2, null)
                else b.data?.let { d -> splitBlock(d).forEach { (rank, bytes) -> list += Item(b.offset, b.size, rank, bytes) } }
                true
            }
            list
        }
        onProgress(0.3f)
        val total = index.sumOf { l -> l.sumOf { it.size.toLong() } } * 3
        var done = 0L
        var removed = 0L
        val tmp = File(out.path + ".tmp")
        val files = inputs.map { RandomAccessFile(it, "r") }
        try {
            tmp.outputStream().buffered(1 shl 16).use { o ->
                // En-tête du premier fichier
                index[0].firstOrNull { it.rank == -2 }?.let { h ->
                    val b = ByteArray(h.size); files[0].seek(h.offset); files[0].readFully(b); o.write(b)
                }
                for (rank in 0..2) for (i in inputs.indices) {
                    // Curseurs sur les fichiers précédents (dédoublonnage des éléments communs aux extraits voisins)
                    val cursors = (0 until i).map { j -> IdCursor(RandomAccessFile(inputs[j], "r"), index[j].filter { it.rank == rank }) }
                    var lastId = Long.MIN_VALUE
                    for (item in index[i]) if (item.rank == rank) {
                        done += item.size
                        if (done % (32 shl 20) < item.size) onProgress(0.3f + 0.7f * done / total)
                        if (cursors.isEmpty()) {
                            if (item.bytes != null) o.write(item.bytes) else { val b = ByteArray(item.size); files[i].seek(item.offset); files[i].readFully(b); o.write(b) }
                            continue
                        }
                        val data = readBlock(files[i], item)
                        val ids = blockIds(data, rank)
                        val drop = HashSet<Long>()
                        for (id in ids) {
                            check(id > lastId) { "Extrait OSM non trié : fusion impossible" }
                            lastId = id
                            if (cursors.any { it.contains(id) }) drop += id
                        }
                        removed += drop.size
                        when {
                            drop.isEmpty() && item.bytes == null -> { val b = ByteArray(item.size); files[i].seek(item.offset); files[i].readFully(b); o.write(b) }
                            drop.isEmpty() -> o.write(item.bytes!!)
                            drop.size < ids.size -> o.write(encodeBlob(filterBlock(data, rank, drop)))
                        }
                    }
                    cursors.forEach { it.close() }
                }
            }
        } finally { files.forEach { it.close() } }
        lastMergeRemoved = removed
        out.delete()
        check(tmp.renameTo(out)) { "Fusion impossible" }
    }

    // ---------- Mises à jour (modifications quotidiennes) ----------

    /** Informations de réplication de l'en-tête (extraits Geofabrik) : horodatage (s), numéro de séquence, adresse. */
    data class Replication(val timestamp: Long, val sequence: Long, val baseUrl: String)

    fun replication(file: File): Replication? {
        var res: Replication? = null
        forEachBlob(file, { it == "OSMHeader" }) { blob ->
            if (blob.data != null) {
                val p = Proto(blob.data)
                var ts = 0L; var seq = -1L; var url = ""
                while (p.more()) {
                    val (n, t) = p.key()
                    when (n) { 32 -> ts = p.varint(); 33 -> seq = p.varint(); 34 -> url = p.string(); else -> p.skip(t) }
                }
                if (seq >= 0) res = Replication(ts, seq, url)
            }
            false
        }
        return res
    }

    /**
     * Applique des modifications à un fichier : les éléments modifiés ou supprimés sont retirés de leurs blocs,
     * les éléments créés ou modifiés sont ajoutés à la fin de leur type (nœuds, puis chemins, puis relations).
     * Les blocs non touchés sont recopiés tels quels.
     */
    fun applyChanges(input: File, changes: OsmChangeSet, out: File, onProgress: (Float) -> Unit = {}) {
        val total = input.length().coerceAtLeast(1)
        val tmp = File(out.path + ".tmp")
        var flushed = -1
        RandomAccessFile(input, "r").use { raf ->
            tmp.outputStream().buffered(1 shl 16).use { o ->
                fun raw(b: RawBlob): ByteArray { val x = ByteArray(b.size); raf.seek(b.offset); raf.readFully(x); return x }
                fun flushUpTo(rank: Int) {
                    for (r in (flushed + 1)..rank) changes.elements(r).chunked(8000).forEach { o.write(encodeBlob(encodeElements(it, r))) }
                    if (rank > flushed) flushed = rank
                }
                var last = 0L
                forEachBlob(input, { it == "OSMData" }) { b ->
                    if (b.type != "OSMData") { if (b.type == "OSMHeader") o.write(raw(b)); return@forEachBlob true }
                    val data = b.data ?: return@forEachBlob true
                    val split = splitBlock(data)
                    for ((rank, enc) in split) {
                        if (rank < 0) { if (enc == null) o.write(raw(b)); continue }
                        flushUpTo(rank - 1)
                        val ids = blockIds(data, rank)
                        val drop = changes.changedIds(rank)
                        val hit = ids.count { it in drop }
                        when {
                            hit == 0 -> o.write(enc ?: raw(b))
                            hit < ids.size -> o.write(encodeBlob(filterBlock(data, rank, drop)))
                        }
                    }
                    if (b.offset - last > (16 shl 20)) { last = b.offset; onProgress(b.offset.toFloat() / total) }
                    true
                }
                flushUpTo(2)
            }
        }
        out.delete()
        check(tmp.renameTo(out)) { "Mise à jour des données impossible" }
        onProgress(1f)
    }

    /** Bloc PrimitiveBlock pour des éléments complets (nœuds simples, chemins ou relations). */
    internal fun encodeElements(list: List<OsmChangeSet.Element>, rank: Int): ByteArray {
        val strings = LinkedHashMap<String, Int>().apply { put("", 0) }
        fun sid(s: String) = strings.getOrPut(s) { strings.size }.toLong()
        val group = java.io.ByteArrayOutputStream()
        for (e in list) {
            val m = java.io.ByteArrayOutputStream()
            writeKey(m, 1, 0)
            varintBytes(m, if (rank == 0) (e.id shl 1) xor (e.id shr 63) else e.id)
            if (e.tags.isNotEmpty()) {
                val keys = LongArray(e.tags.size / 2) { sid(e.tags[2 * it]) }
                val vals = LongArray(e.tags.size / 2) { sid(e.tags[2 * it + 1]) }
                writeBytes(m, 2, packed(keys, false, false))
                writeBytes(m, 3, packed(vals, false, false))
            }
            when (rank) {
                0 -> {
                    val lat = Math.round(e.lat * 1e7); val lon = Math.round(e.lon * 1e7)
                    writeKey(m, 8, 0); varintBytes(m, (lat shl 1) xor (lat shr 63))
                    writeKey(m, 9, 0); varintBytes(m, (lon shl 1) xor (lon shr 63))
                }
                1 -> if (e.refs.isNotEmpty()) writeBytes(m, 8, packed(e.refs, true, true))
                2 -> if (e.memberRefs.isNotEmpty()) {
                    writeBytes(m, 8, packed(LongArray(e.memberRoles.size) { sid(e.memberRoles[it]) }, false, false))
                    writeBytes(m, 9, packed(e.memberRefs, true, true))
                    writeBytes(m, 10, packed(LongArray(e.memberTypes.size) { e.memberTypes[it].toLong() }, false, false))
                }
            }
            writeBytes(group, when (rank) { 0 -> 1; 1 -> 3; else -> 4 }, m.toByteArray())
        }
        val st = java.io.ByteArrayOutputStream()
        for (s in strings.keys) writeBytes(st, 1, s.toByteArray(Charsets.UTF_8))
        val block = java.io.ByteArrayOutputStream()
        writeBytes(block, 1, st.toByteArray())
        writeBytes(block, 2, group.toByteArray())
        return block.toByteArray()
    }
}

package fr.navgps.app.regionbuild

import java.io.InputStream
import java.io.Reader

/**
 * Modifications OpenStreetMap (fichiers .osc des mises à jour quotidiennes Geofabrik) :
 * pour chaque élément, sa dernière version connue, ou sa suppression.
 */
class OsmChangeSet {
    /** Élément complet (création ou modification). rank : 0 nœud, 1 chemin, 2 relation. */
    class Element(
        val rank: Int, val id: Long, val version: Int,
        val tags: Array<String>,          // clé, valeur, clé, valeur…
        val lat: Double = 0.0, val lon: Double = 0.0,
        val refs: LongArray = LongArray(0),
        val memberTypes: IntArray = IntArray(0), val memberRefs: LongArray = LongArray(0), val memberRoles: Array<String> = emptyArray(),
    )

    private class Entry(val version: Int, val element: Element?) // element null = suppression

    private val maps = Array(3) { HashMap<Long, Entry>() }

    val size get() = maps.sumOf { it.size }
    fun changedIds(rank: Int): Set<Long> = maps[rank].keys
    fun elements(rank: Int): List<Element> = maps[rank].values.mapNotNull { it.element }.sortedBy { it.id }
    fun deleted(rank: Int) = maps[rank].count { it.value.element == null }
    fun isEmpty() = maps.all { it.isEmpty() }

    /** Chemins à étiquette « highway » créés ou modifiés (réseau routier touché ?). */
    fun roadChanges(): Int = maps[1].values.count { e -> e.element?.tags?.let { t -> (t.indices step 2).any { t[it] == "highway" } } ?: true }

    /**
     * Ajoute une modification. Plusieurs fichiers (jours successifs, ou extraits voisins d'une même région) :
     * la version la plus récente l'emporte ; à version égale, un élément présent l'emporte sur une suppression
     * (élément sorti d'un extrait mais toujours dans l'extrait voisin).
     */
    fun put(rank: Int, id: Long, version: Int, element: Element?) {
        val m = maps[rank]
        val old = m[id]
        if (old == null || version > old.version || (version == old.version && element != null && old.element == null)) m[id] = Entry(version, element)
    }

    /** Lit un fichier .osc (XML osmChange). */
    fun read(input: InputStream) = read(input.bufferedReader(Charsets.UTF_8))

    fun read(reader: Reader) {
        val x = XmlScanner(reader)
        var action = ""
        var cur: Builder? = null
        while (true) {
            val ev = x.next() ?: break
            when (ev) {
                XmlScanner.Event.START -> when (x.name) {
                    "create", "modify", "delete" -> action = x.name
                    "node", "way", "relation" -> {
                        val rank = when (x.name) { "node" -> 0; "way" -> 1; else -> 2 }
                        cur = Builder(rank, x.attr("id")!!.toLong(), x.attr("version")?.toIntOrNull() ?: 0, action == "delete",
                            x.attr("lat")?.toDoubleOrNull() ?: 0.0, x.attr("lon")?.toDoubleOrNull() ?: 0.0)
                        if (x.selfClosing) { cur.finish(this); cur = null }
                    }
                    "tag" -> cur?.let { b -> b.tags += x.attr("k") ?: ""; b.tags += x.attr("v") ?: "" }
                    "nd" -> cur?.refs?.add(x.attr("ref")!!.toLong())
                    "member" -> cur?.let { b ->
                        b.mTypes += when (x.attr("type")) { "node" -> 0; "way" -> 1; else -> 2 }
                        b.mRefs += x.attr("ref")!!.toLong(); b.mRoles += x.attr("role") ?: ""
                    }
                }
                XmlScanner.Event.END -> when (x.name) {
                    "node", "way", "relation" -> { cur?.finish(this); cur = null }
                    "create", "modify", "delete" -> action = ""
                }
            }
        }
    }

    private class Builder(val rank: Int, val id: Long, val version: Int, val delete: Boolean, val lat: Double, val lon: Double) {
        val tags = ArrayList<String>(); val refs = ArrayList<Long>()
        val mTypes = ArrayList<Int>(); val mRefs = ArrayList<Long>(); val mRoles = ArrayList<String>()
        fun finish(set: OsmChangeSet) {
            if (delete) { set.put(rank, id, version, null); return }
            set.put(rank, id, version, Element(rank, id, version, tags.toTypedArray(), lat, lon, refs.toLongArray(),
                mTypes.toIntArray(), mRefs.toLongArray(), mRoles.toTypedArray()))
        }
    }
}

/** Lecteur XML minimal (balises, attributs, entités), suffisant pour les fichiers osmChange. */
class XmlScanner(private val r: Reader) {
    enum class Event { START, END }
    var name = ""; private set
    var selfClosing = false; private set
    private val attrs = HashMap<String, String>()
    private val buf = CharArray(1 shl 16)
    private var len = 0; private var pos = 0

    fun attr(k: String): String? = attrs[k]

    private fun read(): Int {
        if (pos >= len) { len = r.read(buf); pos = 0; if (len <= 0) return -1 }
        return buf[pos++].code
    }

    fun next(): Event? {
        while (true) {
            var c = read()
            while (c != -1 && c != '<'.code) c = read()
            if (c == -1) return null
            c = read()
            when (c) {
                '?'.code, '!'.code -> { skipTo('>'); continue }
                '/'.code -> { name = readName(read()).first; skipTo('>'); return Event.END }
            }
            val (n, after) = readName(c)
            name = n; attrs.clear(); selfClosing = false
            var ch = after
            while (true) {
                while (ch == ' '.code || ch == '\n'.code || ch == '\r'.code || ch == '\t'.code) ch = read()
                if (ch == -1) return null
                if (ch == '/'.code) { selfClosing = true; ch = read(); continue }
                if (ch == '>'.code) return Event.START
                val (k, a) = readName(ch)
                var q = a
                while (q != '='.code && q != -1) q = read()
                var quote = read()
                while (quote != '"'.code && quote != '\''.code && quote != -1) quote = read()
                val sb = StringBuilder()
                var v = read()
                while (v != quote && v != -1) { sb.append(v.toChar()); v = read() }
                attrs[k] = unescape(sb)
                ch = read()
            }
        }
    }

    private fun skipTo(end: Char) { var c = read(); while (c != -1 && c != end.code) c = read() }

    private fun readName(first: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var c = first
        while (c != -1 && c != ' '.code && c != '>'.code && c != '/'.code && c != '='.code && c != '\n'.code && c != '\t'.code && c != '\r'.code) {
            sb.append(c.toChar()); c = read()
        }
        return sb.toString() to c
    }

    private fun unescape(s: CharSequence): String {
        if (s.indexOf('&') < 0) return s.toString()
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c != '&') { out.append(c); i++; continue }
            val semi = s.indexOf(';', i)
            if (semi < 0) { out.append(c); i++; continue }
            val ent = s.substring(i + 1, semi)
            when {
                ent == "amp" -> out.append('&'); ent == "lt" -> out.append('<'); ent == "gt" -> out.append('>')
                ent == "quot" -> out.append('"'); ent == "apos" -> out.append('\'')
                ent.startsWith("#x") -> ent.substring(2).toIntOrNull(16)?.let { out.appendCodePoint(it) }
                ent.startsWith("#") -> ent.substring(1).toIntOrNull()?.let { out.appendCodePoint(it) }
                else -> out.append('&').append(ent).append(';')
            }
            i = semi + 1
        }
        return out.toString()
    }
}

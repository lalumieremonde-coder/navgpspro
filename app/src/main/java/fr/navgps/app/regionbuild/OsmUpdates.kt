package fr.navgps.app.regionbuild

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/**
 * Mises à jour quotidiennes des extraits Geofabrik : chaque extrait « europe/france/midi-pyrenees »
 * publie un fichier de modifications par jour (europe/france/midi-pyrenees-updates/000/004/123.osc.gz)
 * et un état (state.txt : dernier numéro de séquence et sa date).
 */
object OsmUpdates {
    data class State(val sequence: Long, val timestamp: String) {
        /** « 2026-12-13 ». */
        val date: String get() = timestamp.take(10)
    }

    /** Au-delà, on retélécharge l'extrait complet plutôt que les modifications jour par jour. */
    const val MAX_DAYS = 120

    fun base(src: String) = "https://download.geofabrik.de/$src-updates"

    fun diffUrl(src: String, seq: Long): String {
        val s = "%09d".format(seq)
        return "${base(src)}/${s.substring(0, 3)}/${s.substring(3, 6)}/${s.substring(6)}.osc.gz"
    }

    /** « sequenceNumber=4123 », « timestamp=2026-12-12T20\:21\:02Z ». */
    fun parseState(text: String): State? {
        var seq: Long? = null; var ts = ""
        for (line in text.lines()) {
            val k = line.substringBefore('=').trim(); val v = line.substringAfter('=', "").trim()
            when (k) { "sequenceNumber" -> seq = v.toLongOrNull(); "timestamp" -> ts = v.replace("\\:", ":") }
        }
        return seq?.let { State(it, ts) }
    }

    /** État publié d'un extrait (petite requête, aucune donnée personnelle envoyée). */
    fun fetchState(http: OkHttpClient, src: String): State {
        val req = Request.Builder().url("${base(src)}/state.txt").build()
        http.newCall(req).execute().use { rsp ->
            if (!rsp.isSuccessful) throw IOException("HTTP ${rsp.code}")
            return parseState(rsp.body?.string().orEmpty()) ?: throw IOException("état des mises à jour illisible")
        }
    }

    // ---------- État local (dossier osm/ de la région installée) ----------

    /** Fichier d'état : une ligne « source=séquence|horodatage » par extrait. */
    fun readLocal(file: File): Map<String, State> = if (!file.exists()) emptyMap() else
        file.readLines().mapNotNull { l ->
            val src = l.substringBefore('=', "").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val v = l.substringAfter('=')
            val seq = v.substringBefore('|').toLongOrNull() ?: return@mapNotNull null
            src to State(seq, v.substringAfter('|', ""))
        }.toMap()

    fun writeLocal(file: File, states: Map<String, State>) {
        file.parentFile?.mkdirs()
        file.writeText(states.entries.joinToString("\n") { (k, s) -> "$k=${s.sequence}|${s.timestamp}" })
    }

    /** Nombre de fichiers de modifications à appliquer (null si impossible : extrait non gardé, trop ancien…). */
    fun pendingDiffs(local: Map<String, State>, remote: Map<String, State>): Int? {
        if (remote.isEmpty() || remote.keys.any { it !in local }) return null
        var n = 0
        for ((src, r) in remote) {
            val d = r.sequence - local.getValue(src).sequence
            if (d < 0 || d > MAX_DAYS) return null
            n += d.toInt()
        }
        return n
    }
}

package fr.navgps.app.data

import fr.navgps.app.core.LatLon
import fr.navgps.app.routing.Route
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Position GPS réelle enregistrée pendant un guidage (t : heure en ms, v : vitesse m/s, b : cap en degrés, -1 inconnu). */
@Serializable
data class TrackPoint(val lat: Double, val lon: Double, val t: Long, val v: Float, val b: Float)

/**
 * Trajet réellement parcouru, gardé avec l'itinéraire prévu au départ : pour le retracer sur la carte,
 * le comparer à l'itinéraire choisi et le rejouer en simulation. Rattaché au journal par l'heure de départ.
 */
@Serializable
data class TripTrack(
    val format: Int = 1,
    val startedAt: Long,
    val destination: LatLon? = null,
    val destinationName: String = "",
    /** Itinéraire choisi au départ (complet : consignes, vitesses…), pour rejouer le guidage. */
    val planned: Route? = null,
    val points: List<TrackPoint> = emptyList(),
    /** Heures des recalculs pendant le trajet. */
    val reroutes: List<Long> = emptyList(),
) {
    val line: List<LatLon> get() = points.map { LatLon(it.lat, it.lon) }
}

/** Trajets GPS (dossier « traces » du téléphone, un fichier compressé par trajet). */
class TripTracks(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; allowSpecialFloatingPointValues = true }
    private fun file(startedAt: Long) = File(dir, "$startedAt.json.gz")

    fun save(track: TripTrack) {
        runCatching {
            dir.mkdirs()
            val f = file(track.startedAt)
            val tmp = File(f.path + ".tmp")
            GZIPOutputStream(tmp.outputStream().buffered()).bufferedWriter().use { it.write(json.encodeToString(TripTrack.serializer(), track)) }
            f.delete(); tmp.renameTo(f)
        }
        prune()
    }

    fun load(startedAt: Long): TripTrack? = runCatching {
        val f = file(startedAt)
        if (!f.exists()) return null
        GZIPInputStream(f.inputStream().buffered()).bufferedReader().use { json.decodeFromString(TripTrack.serializer(), it.readText()) }
    }.getOrNull()

    fun exists(startedAt: Long) = file(startedAt).exists()

    /**
     * Tracés sans trajet dans le journal (guidage interrompu : application fermée, téléphone éteint…) :
     * ils sont ajoutés au journal pour rester visibles. Les tracés modifiés il y a moins de 3 min (guidage en cours) sont laissés.
     */
    fun recoverInto(log: TripLog): Int {
        val known = log.trips.value.map { it.startedAt }.toSet()
        val now = System.currentTimeMillis()
        var n = 0
        dir.listFiles { f -> f.name.endsWith(".json.gz") }?.forEach { f ->
            val id = f.name.removeSuffix(".json.gz").toLongOrNull() ?: return@forEach
            if (id in known || now - f.lastModified() < 180_000) return@forEach
            val t = load(id) ?: return@forEach
            if (t.points.size < 2) return@forEach
            val meters = fr.navgps.app.core.Geo.cumulative(t.line).last()
            if (meters < 100) return@forEach
            val dur = (t.points.last().t - t.points.first().t).coerceAtLeast(0)
            val dest = t.destination
            val arrived = dest != null && fr.navgps.app.core.Geo.distance(t.line.last(), dest) < 150
            log.add(TripRecord(startedAt = id, endedAt = id + dur, from = "Ma position", to = t.destinationName.ifBlank { "Destination" },
                distanceMeters = meters, durationMs = dur, movingMs = t.points.zipWithNext().filter { (a, b) -> b.v > 1f || a.v > 1f }.sumOf { (a, b) -> b.t - a.t }.coerceAtMost(dur),
                maxKmh = ((t.points.maxOfOrNull { it.v } ?: 0f) * 3.6f).toInt(), mode = t.planned?.mode?.name ?: "CAR", arrived = arrived,
                toLat = dest?.lat, toLon = dest?.lon))
            n++
        }
        return n
    }
    fun delete(startedAt: Long) { file(startedAt).delete() }
    fun clear() { dir.listFiles()?.forEach { it.delete() } }

    /** Au plus [MAX] trajets gardés (les plus anciens sont effacés). */
    private fun prune() {
        val files = dir.listFiles { f -> f.name.endsWith(".json.gz") }?.sortedByDescending { it.name.removeSuffix(".json.gz").toLongOrNull() ?: 0L } ?: return
        files.drop(MAX).forEach { it.delete() }
    }

    companion object {
        const val MAX = 200
        /** Garde un point si l'on a bougé d'au moins 3 m ou si 5 s sont passées (≈ 1 point/s en roulant). */
        fun keep(last: TrackPoint?, p: TrackPoint): Boolean =
            last == null || p.t - last.t >= 5_000 || fr.navgps.app.core.Geo.distance(last.lat, last.lon, p.lat, p.lon) >= 3.0
    }
}

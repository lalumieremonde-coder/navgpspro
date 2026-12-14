package fr.navgps.app.ride

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale

/** Une sortie enregistrée : réglages de l'analyse (vélo, vent, température) et résumé pour la liste. */
@Serializable
data class Ride(
    val id: String,
    val startMs: Long,
    val endMs: Long = 0L,
    val name: String = "",
    val setup: BikeSetup = BikeSetup(),
    val wind: Wind = Wind(),
    val temperatureC: Double = 15.0,
    /** Résumé (mis à jour à la fin et après chaque nouvelle analyse). */
    val distanceM: Double = 0.0,
    val movingMs: Long = 0L,
    val gainM: Double = 0.0,
    val kcal: Double = 0.0,
)

/**
 * Sorties à vélo dans filesDir/sorties : <id>.csv (points, écrits au fil de l'eau : rien n'est perdu si
 * l'application est arrêtée) et <id>.json (réglages et résumé).
 */
class RideStore(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; allowSpecialFloatingPointValues = true }

    init { dir.mkdirs() }

    fun points(id: String) = File(dir, "$id.csv")
    private fun meta(id: String) = File(dir, "$id.json")

    fun list(): List<Ride> = (dir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray())
        .mapNotNull { f -> runCatching { json.decodeFromString(Ride.serializer(), f.readText()) }.getOrNull() }
        .sortedByDescending { it.startMs }

    fun get(id: String): Ride? = runCatching { json.decodeFromString(Ride.serializer(), meta(id).readText()) }.getOrNull()

    fun save(r: Ride) {
        val f = meta(r.id); val tmp = File(f.path + ".tmp")
        tmp.writeText(json.encodeToString(Ride.serializer(), r)); f.delete(); tmp.renameTo(f)
    }

    fun delete(id: String) { points(id).delete(); meta(id).delete() }

    fun readPoints(id: String): List<RidePoint> {
        val f = points(id)
        if (!f.exists()) return emptyList()
        return f.useLines { lines -> lines.mapNotNull { parse(it) }.toList() }
    }

    companion object {
        /** t;lat;lon;altGPS;pression;vitesse;précision (NaN vide). */
        fun line(p: RidePoint): String {
            fun f(x: Double, fmt: String) = if (x.isNaN()) "" else String.format(Locale.US, fmt, x)
            return "${p.t};${f(p.lat, "%.6f")};${f(p.lon, "%.6f")};${f(p.gpsAlt, "%.1f")};${f(p.pressure, "%.2f")};${f(p.speed, "%.2f")};${f(p.accuracy, "%.0f")}"
        }

        fun parse(s: String): RidePoint? {
            val a = s.split(';')
            if (a.size < 7) return null
            fun d(x: String) = x.toDoubleOrNull() ?: Double.NaN
            val t = a[0].toLongOrNull() ?: return null
            return RidePoint(t, d(a[1]).takeIf { !it.isNaN() } ?: return null, d(a[2]).takeIf { !it.isNaN() } ?: return null,
                d(a[3]), d(a[4]), d(a[5]), d(a[6]))
        }

        /** Trace GPX (pour Strava, OpenStreetMap, d'autres applications). */
        fun gpx(r: Ride, pts: List<RidePoint>): String = buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            append("<gpx version=\"1.1\" creator=\"NavGPS Pro\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n<trk><name>")
            append(r.name.ifBlank { "Sortie vélo" }.replace("&", "&amp;").replace("<", "&lt;"))
            append("</name><type>cycling</type><trkseg>\n")
            val iso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
            for (p in pts) {
                append(String.format(Locale.US, "<trkpt lat=\"%.6f\" lon=\"%.6f\">", p.lat, p.lon))
                if (!p.gpsAlt.isNaN()) append(String.format(Locale.US, "<ele>%.1f</ele>", p.gpsAlt))
                append("<time>").append(iso.format(java.util.Date(p.t))).append("</time></trkpt>\n")
            }
            append("</trkseg></trk>\n</gpx>\n")
        }
    }
}

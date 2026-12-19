package fr.navgps.app.routing

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/** Travaux signalés par TomTom. [alongMeters] : position sur l'itinéraire (null = à proximité, pas dessus). */
data class Roadwork(
    val location: LatLon,
    val alongMeters: Double?,
    val lengthMeters: Double,
    val description: String,
    val road: String,
    val closed: Boolean,
)

/**
 * Travaux le long de l'itinéraire (TomTom Traffic Incident Details v5, catégorie 9 « travaux »,
 * clé personnelle). Appelé seulement quand le trafic est activé.
 */
object RoadworksCheck {
    private const val FIELDS = "{incidents{type,geometry{type,coordinates},properties{iconCategory,events{description,code},from,to,length,roadNumbers}}}"

    /** Rectangles (minLon, minLat, maxLon, maxLat) couvrant le trajet par tronçons de 60 km, élargis de 1,5 km (bien < 10 000 km²). */
    fun boxes(route: Route, pieceMeters: Double = 60_000.0, maxBoxes: Int = 15): List<DoubleArray> {
        val pts = route.points; val c = route.cumulative
        if (pts.isEmpty()) return emptyList()
        val total = c.lastOrNull() ?: 0.0
        val piece = maxOf(pieceMeters, total / maxBoxes)
        val out = ArrayList<DoubleArray>()
        var i = 0
        while (i < pts.size) {
            val startM = c[i]
            var minLat = 90.0; var maxLat = -90.0; var minLon = 180.0; var maxLon = -180.0
            var j = i
            while (j < pts.size && (c[j] - startM <= piece || j == i)) {
                val p = pts[j]
                minLat = minOf(minLat, p.lat); maxLat = maxOf(maxLat, p.lat); minLon = minOf(minLon, p.lon); maxLon = maxOf(maxLon, p.lon)
                j++
            }
            val dLat = 1_500.0 / 111_000.0
            val dLon = dLat / kotlin.math.cos(Math.toRadians((minLat + maxLat) / 2)).coerceAtLeast(0.2)
            out += doubleArrayOf(minLon - dLon, minLat - dLat, maxLon + dLon, maxLat + dLat)
            if (j >= pts.size) break
            i = j - 1 // le tronçon suivant repart du dernier point
        }
        return out
    }

    fun url(key: String, box: DoubleArray): String {
        fun f(v: Double) = "%.5f".format(Locale.ROOT, v)
        return "https://api.tomtom.com/traffic/services/5/incidentDetails?key=$key" +
            "&bbox=${box.joinToString(",") { f(it) }}" +
            "&fields=" + URLEncoder.encode(FIELDS, "UTF-8") +
            "&language=fr-FR&categoryFilter=9&timeValidityFilter=present"
    }

    /** Télécharge les travaux autour du trajet et les place sur l'itinéraire. */
    fun check(key: String, route: Route): List<Roadwork> {
        val all = ArrayList<Roadwork>()
        for (b in boxes(route)) {
            if (Thread.currentThread().isInterrupted) break
            val c = (URL(url(key, b)).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000; readTimeout = 20_000; setRequestProperty("Accept", "application/json")
            }
            try {
                val code = c.responseCode
                if (code == 401 || code == 403) error("TomTom : clé refusée pour les travaux ($code)")
                if (code != 200) error("TomTom : erreur $code")
                all += parse(c.inputStream.bufferedReader().readText(), route)
            } finally { c.disconnect() }
        }
        // Un même chantier peut être dans deux rectangles voisins
        return all.distinctBy { "%.4f,%.4f".format(Locale.ROOT, it.location.lat, it.location.lon) }
            .sortedBy { it.alongMeters ?: Double.MAX_VALUE }
    }

    /** Analyse la réponse TomTom ({"incidents":[…]}) ; [onRouteMeters] : écart maximal pour être « sur le trajet ». */
    fun parse(json: String, route: Route, onRouteMeters: Double = 35.0): List<Roadwork> {
        val arr = JSONObject(json).optJSONArray("incidents") ?: return emptyList()
        val out = ArrayList<Roadwork>()
        for (k in 0 until arr.length()) {
            val inc = arr.optJSONObject(k) ?: continue
            val props = inc.optJSONObject("properties") ?: continue
            val cat = props.optInt("iconCategory", 9)
            if (cat != 9 && cat != 8 && cat != 7) continue
            val pts = coords(inc.optJSONObject("geometry"))
            if (pts.isEmpty()) continue
            // Position sur l'itinéraire : le premier point du chantier qui touche le trajet (sens de marche)
            var along: Double? = null
            for (p in pts) {
                val pr = Geo.project(p, route.points, route.cumulative) ?: continue
                if (pr.offsetMeters <= onRouteMeters) { along = minOf(along ?: Double.MAX_VALUE, pr.alongMeters) }
            }
            val events = props.optJSONArray("events")
            val desc = buildList {
                if (events != null) for (e in 0 until events.length()) events.optJSONObject(e)?.optString("description")?.takeIf { it.isNotBlank() }?.let { add(it) }
            }.distinct().joinToString(", ").ifBlank { "Travaux" }
            val roads = props.optJSONArray("roadNumbers")?.let { r -> (0 until r.length()).mapNotNull { r.optString(it).takeIf { s -> s.isNotBlank() } } }.orEmpty()
            val place = listOf(props.optString("from"), props.optString("to")).filter { it.isNotBlank() && it != "null" }.distinct().joinToString(" → ")
            val road = (roads.joinToString(", ") + if (place.isNotBlank()) (if (roads.isNotEmpty()) " · " else "") + place else "")
            // Symbole au début du chantier sur le trajet, sinon au milieu
            val loc = along?.let { Geo.pointAt(route.points, route.cumulative, it) } ?: pts[pts.size / 2]
            out += Roadwork(loc, along, props.optDouble("length", 0.0).takeIf { !it.isNaN() } ?: 0.0, desc, road,
                closed = cat == 8 || desc.contains("fermé", ignoreCase = true))
        }
        return out
    }

    private fun coords(g: JSONObject?): List<LatLon> {
        g ?: return emptyList()
        val c = g.optJSONArray("coordinates") ?: return emptyList()
        fun pt(a: JSONArray?) = a?.takeIf { it.length() >= 2 }?.let { LatLon(it.optDouble(1), it.optDouble(0)) }
        return when (g.optString("type")) {
            "Point" -> listOfNotNull(pt(c))
            "LineString" -> (0 until c.length()).mapNotNull { pt(c.optJSONArray(it)) }
            else -> emptyList()
        }
    }

    /** « Attention, travaux dans 800 mètres. » */
    fun phrase(w: Roadwork, inMeters: Double): String {
        val d = fr.navgps.app.navigation.Format.distanceSpoken(inMeters.coerceAtLeast(50.0))
        return if (w.closed) "Attention, travaux et voie fermée dans $d." else "Attention, travaux dans $d."
    }
}

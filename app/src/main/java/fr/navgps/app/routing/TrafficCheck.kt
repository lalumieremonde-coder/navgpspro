package fr.navgps.app.routing

import fr.navgps.app.core.LatLon
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** État de la circulation sur le trajet, d'après TomTom (temps réel). */
data class TrafficStatus(
    /** Durée avec la circulation actuelle (ms). */
    val liveMillis: Long,
    /** Durée sans circulation (ms). */
    val freeMillis: Long,
    /** Retard dû aux ralentissements et incidents (ms). */
    val delayMillis: Long,
    val checkedAt: Long = System.currentTimeMillis(),
) {
    /** « Circulation fluide » / « Ralentissements : environ 12 min de retard ». */
    val label: String get() = when {
        delayMillis < 2 * 60_000 -> "Circulation fluide"
        else -> "Ralentissements : environ ${fr.navgps.app.navigation.Format.durationShort(delayMillis)} de retard"
    }
    val heavy: Boolean get() = delayMillis >= 10 * 60_000
}

/**
 * Interroge TomTom Routing (clé personnelle de l'utilisateur) pour connaître le retard dû au trafic entre
 * le départ et l'arrivée, avec quelques points de passage pris sur notre itinéraire pour rester sur le même chemin.
 * Seules les coordonnées du trajet et la clé sont envoyées.
 */
object TrafficCheck {
    fun check(key: String, route: Route): TrafficStatus? {
        if (key.isBlank() || route.points.size < 2) return null
        // TomTom accepte jusqu'à 150 points : départ, quelques points de passage (tous les ~1/8 du trajet), arrivée
        val pts = route.points
        val picks = (0..8).map { pts[((pts.size - 1) * it / 8.0).toInt()] }.distinct()
        val locs = picks.joinToString(":") { "%.6f,%.6f".format(java.util.Locale.ROOT, it.lat, it.lon) }
        val url = "https://api.tomtom.com/routing/1/calculateRoute/$locs/json?key=${URLEncoder.encode(key.trim(), "UTF-8")}" +
            "&traffic=true&travelMode=car&routeType=fastest&computeTravelTimeFor=all&routeRepresentation=summaryOnly"
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 15_000
            setRequestProperty("User-Agent", "NavGPS")
        }
        try {
            if (c.responseCode != 200) throw IllegalStateException(
                if (c.responseCode == 403 || c.responseCode == 401) "Clé TomTom refusée" else "TomTom : erreur ${c.responseCode}")
            return parse(c.inputStream.bufferedReader().readText())
        } finally { c.disconnect() }
    }

    fun parse(json: String): TrafficStatus? {
        val s = org.json.JSONObject(json).optJSONArray("routes")?.optJSONObject(0)?.optJSONObject("summary") ?: return null
        val live = s.optLong("travelTimeInSeconds", -1)
        if (live < 0) return null
        val free = s.optLong("noTrafficTravelTimeInSeconds", live)
        val delay = s.optLong("trafficDelayInSeconds", (live - free).coerceAtLeast(0))
        return TrafficStatus(live * 1000, free * 1000, delay * 1000)
    }
}

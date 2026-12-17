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
    /** Garde seulement les caractères d'une clé (lettres, chiffres) : espaces, retours à la ligne, guillemets retirés. */
    fun cleanKey(k: String) = k.filter { it.isLetterOrDigit() && it.code < 128 }

    fun check(key: String, route: Route): TrafficStatus? {
        val k = cleanKey(key)
        if (k.isEmpty() || route.points.size < 2) return null
        // TomTom accepte jusqu'à 150 points : départ, quelques points de passage (tous les ~1/8 du trajet), arrivée
        val pts = route.points
        val picks = (0..8).map { pts[((pts.size - 1) * it / 8.0).toInt()] }.distinct()
        val locs = picks.joinToString(":") { "%.6f,%.6f".format(java.util.Locale.ROOT, it.lat, it.lon) }
        val enc = URLEncoder.encode(k, "UTF-8")
        // Clés récentes : API « Orbis » ; anciennes clés : Routing v1. On essaie l'une puis l'autre.
        val orbis = "https://api.tomtom.com/maps/orbis/routing/calculateRoute/$locs/json?apiVersion=2&key=$enc&traffic=live&travelMode=car&routeType=fastest"
        val legacy = "https://api.tomtom.com/routing/1/calculateRoute/$locs/json?key=$enc" +
            "&traffic=true&travelMode=car&routeType=fastest&computeTravelTimeFor=all&routeRepresentation=summaryOnly"
        val first = get(orbis)
        val res = if (first.first == 200) first else get(legacy).takeIf { it.first == 200 } ?: first
        if (res.first != 200) throw IllegalStateException(errorText(res.first, res.second, k.length))
        return parse(res.second)
    }

    /**
     * Test de la clé seule (bouton « Tester la clé ») : une tuile de trafic et un petit itinéraire à Toulouse.
     * Renvoie un texte lisible pour chaque service.
     */
    fun testKey(key: String): String {
        val k = cleanKey(key)
        if (k.isEmpty()) return "Aucune clé enregistrée."
        val enc = URLEncoder.encode(k, "UTF-8")
        val shown = if (k.length > 8) k.take(4) + "…" + k.takeLast(4) else k
        fun line(name: String, url: String): String = runCatching {
            val (code, body) = get(url)
            if (code == 200) "$name : OK ✓" else "$name : " + errorText(code, body, k.length)
        }.getOrElse { "$name : pas de connexion (${it.javaClass.simpleName})" }
        return listOf(
            "Clé testée : $shown (${k.length} caractères)",
            line("Carte du trafic", "https://api.tomtom.com/maps/orbis/traffic/flow/raster/tile/12/2064/1494?apiVersion=2&key=$enc&style=light&tileSize=256"),
            line("Temps de trajet", "https://api.tomtom.com/maps/orbis/routing/calculateRoute/43.6045,1.4440:43.5560,1.4690/json?apiVersion=2&key=$enc"),
            line("Temps de trajet (ancienne version)", "https://api.tomtom.com/routing/1/calculateRoute/43.6045,1.4440:43.5560,1.4690/json?key=$enc&routeRepresentation=summaryOnly"),
        ).joinToString("\n")
    }

    private fun get(url: String): Pair<Int, String> {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 20_000
            setRequestProperty("User-Agent", "NavGPS")
        }
        try {
            val code = c.responseCode
            val body = runCatching { (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText() }.getOrNull() ?: ""
            return code to body
        } finally { c.disconnect() }
    }

    /** Message clair selon la réponse de TomTom (le détail renvoyé par TomTom est ajouté s'il existe). */
    fun errorText(code: Int, body: String, keyLength: Int): String {
        val detail = runCatching {
            val o = org.json.JSONObject(body)
            o.optJSONObject("detailedError")?.optString("message")?.ifBlank { null }
                ?: o.optJSONObject("error")?.optString("description")?.ifBlank { null }
                ?: o.optString("errorText").ifBlank { null }
                ?: o.optString("message").ifBlank { null }
        }.getOrNull() ?: Regex("<h1>(.*?)</h1>").find(body)?.groupValues?.get(1)
        val base = when (code) {
            401, 403 -> if (keyLength != 32) "Clé TomTom refusée : elle doit faire 32 caractères (la vôtre en a $keyLength)"
                else "Clé TomTom refusée (erreur $code)"
            429 -> "TomTom : quota du jour atteint, réessayez plus tard"
            else -> "TomTom : erreur $code"
        }
        return base + (detail?.take(80)?.let { " · $it" } ?: "")
    }

    fun parse(json: String): TrafficStatus? {
        val s = org.json.JSONObject(json).optJSONArray("routes")?.optJSONObject(0)?.optJSONObject("summary") ?: return null
        val live = s.optLong("travelTimeInSeconds", -1)
        if (live < 0) return null
        val delay = s.optLong("trafficDelayInSeconds", -1).let { d ->
            if (d >= 0) d else (live - s.optLong("noTrafficTravelTimeInSeconds", live)).coerceAtLeast(0) }
        val free = s.optLong("noTrafficTravelTimeInSeconds", (live - delay).coerceAtLeast(0))
        return TrafficStatus(live * 1000, free * 1000, delay * 1000)
    }
}

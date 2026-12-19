package fr.navgps.app.routing

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** Météo défavorable, de la plus grave à la moins grave. */
enum class WeatherKind(val label: String, val spoken: String) {
    STORM("Orage", "orages"),
    SNOW("Neige", "neige"),
    ICE("Verglas possible", "risque de verglas"),
    FOG("Brouillard", "brouillard"),
    HEAVY_RAIN("Fortes pluies", "fortes pluies"),
    WIND("Vent fort", "vent fort"),
    RAIN("Pluie", "pluie"),
}

/** Prévision en un point du trajet, à l'heure où l'on y passera. */
data class WeatherSample(
    val atMeters: Double, val location: LatLon, val passAt: Long,
    val code: Int, val tempC: Double, val precipMm: Double, val gustKmh: Double, val visibilityM: Double, val snowCm: Double,
    val kind: WeatherKind?,
)

/** Portion du trajet où la météo est mauvaise. */
data class WeatherZone(
    val kind: WeatherKind, val startMeters: Double, val endMeters: Double, val passAt: Long,
    /** « 6 °C, 4 mm/h, rafales 75 km/h » */
    val detail: String,
)

data class RouteWeather(val fetchedAt: Long, val departAt: Long, val samples: List<WeatherSample>, val zones: List<WeatherZone>) {
    /** « Beau temps sur tout le trajet » ou « 2 zones de météo défavorable : pluie, brouillard ». */
    val summary: String get() = if (zones.isEmpty()) "Pas de météo défavorable prévue sur le trajet"
        else "${zones.size} zone${if (zones.size > 1) "s" else ""} de météo défavorable : " +
            zones.map { it.kind }.distinct().joinToString(", ") { it.label.lowercase(Locale.FRANCE) }
    val minTemp: Double? get() = samples.minOfOrNull { it.tempC }
    val maxTemp: Double? get() = samples.maxOfOrNull { it.tempC }
}

/**
 * Prévisions Open-Meteo (gratuit, sans clé, modèles de Météo-France en France) le long du trajet,
 * à l'heure de passage prévue en chaque point. Seules les positions du trajet sont envoyées.
 */
object RouteWeatherCheck {
    /** Points du trajet interrogés : environ tous les 10 km (au plus 45), départ et arrivée compris. */
    fun samplePoints(route: Route): List<Double> {
        val total = route.cumulative.lastOrNull() ?: return emptyList()
        if (total <= 0) return listOf(0.0)
        val step = maxOf(10_000.0, total / 44)
        val out = ArrayList<Double>()
        var d = 0.0
        while (d < total) { out += d; d += step }
        out += total
        return out
    }

    fun url(points: List<LatLon>, days: Int): String {
        // Arrondi à 0,01° (environ 1 km) : la prévision ne change pas, et ni le départ ni l'arrivée exacts ne sont transmis
        fun f(v: Double) = "%.2f".format(Locale.ROOT, v)
        return "https://api.open-meteo.com/v1/forecast?latitude=" + points.joinToString(",") { f(it.lat) } +
            "&longitude=" + points.joinToString(",") { f(it.lon) } +
            "&hourly=weather_code,precipitation,temperature_2m,wind_gusts_10m,visibility,snowfall" +
            "&forecast_days=$days&timeformat=unixtime&timezone=GMT"
    }

    /** Télécharge et analyse. [passAt] : heure de passage (ms) pour une distance depuis le départ. */
    fun check(route: Route, departAt: Long, passAt: (Double) -> Long): RouteWeather {
        val at = samplePoints(route)
        val pts = at.map { Geo.pointAt(route.points, route.cumulative, it) }
        val lastPass = passAt(at.last())
        val days = (((lastPass - System.currentTimeMillis()) / 86_400_000L) + 2).toInt().coerceIn(1, 7)
        val c = (URL(url(pts, days)).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 20_000; setRequestProperty("User-Agent", "NavGPS"); useCaches = false
        }
        val body = try {
            if (c.responseCode != 200) error("Météo : erreur ${c.responseCode}")
            c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
        return analyse(body, at, pts, at.map(passAt), departAt)
    }

    /** Analyse de la réponse (un objet pour un point, une liste pour plusieurs). */
    fun analyse(json: String, at: List<Double>, pts: List<LatLon>, pass: List<Long>, departAt: Long, now: Long = System.currentTimeMillis()): RouteWeather {
        val t = json.trimStart()
        val arr = if (t.startsWith("[")) JSONArray(t) else JSONArray().put(JSONObject(t))
        val samples = ArrayList<WeatherSample>()
        for (i in at.indices) {
            val h = arr.optJSONObject(i)?.optJSONObject("hourly") ?: continue
            val times = h.optJSONArray("time") ?: continue
            // Heure de prévision la plus proche du passage
            var best = 0; var bestD = Long.MAX_VALUE
            for (k in 0 until times.length()) {
                val d = kotlin.math.abs(times.optLong(k) * 1000 - pass[i])
                if (d < bestD) { bestD = d; best = k }
            }
            fun v(name: String, def: Double = 0.0) = h.optJSONArray(name)?.let { a -> if (a.isNull(best)) def else a.optDouble(best, def) } ?: def
            val code = v("weather_code").toInt()
            val s = WeatherSample(at[i], pts[i], pass[i], code, v("temperature_2m", 10.0), v("precipitation"), v("wind_gusts_10m"),
                v("visibility", 50_000.0), v("snowfall"), null)
            samples += s.copy(kind = classify(s))
        }
        return RouteWeather(now, departAt, samples, zones(samples))
    }

    /** Codes météo de l'OMS (WMO) et mesures → type de météo défavorable, ou null. */
    fun classify(s: WeatherSample): WeatherKind? = when {
        s.code in 95..99 -> WeatherKind.STORM
        s.code in 71..77 || s.code in 85..86 || s.snowCm >= 0.2 -> WeatherKind.SNOW
        s.code in listOf(56, 57, 66, 67) || (s.tempC <= 0.5 && s.precipMm >= 0.1) || (s.code == 48 && s.tempC <= 0.5) -> WeatherKind.ICE
        s.code == 45 || s.code == 48 || s.visibilityM < 500 -> WeatherKind.FOG
        s.code in listOf(65, 82) || s.precipMm >= 4.0 -> WeatherKind.HEAVY_RAIN
        s.gustKmh >= 70 -> WeatherKind.WIND
        s.code in listOf(63, 81) || (s.code in listOf(61, 80) && s.precipMm >= 0.5) || s.precipMm >= 1.0 -> WeatherKind.RAIN
        else -> null
    }

    /** Regroupe les points voisins de même météo en zones (chaque point compte pour la moitié de l'intervalle autour). */
    fun zones(samples: List<WeatherSample>): List<WeatherZone> {
        val out = ArrayList<WeatherZone>()
        var i = 0
        while (i < samples.size) {
            val k = samples[i].kind
            if (k == null) { i++; continue }
            var j = i
            while (j + 1 < samples.size && samples[j + 1].kind == k) j++
            val start = if (i == 0) 0.0 else (samples[i - 1].atMeters + samples[i].atMeters) / 2
            val end = if (j == samples.size - 1) samples[j].atMeters else (samples[j].atMeters + samples[j + 1].atMeters) / 2
            val part = samples.subList(i, j + 1)
            val detail = listOfNotNull(
                "%.0f °C".format(Locale.FRANCE, part.minOf { it.tempC }),
                part.maxOf { it.precipMm }.takeIf { it >= 0.1 }?.let { "%.1f mm/h".format(Locale.FRANCE, it) },
                part.maxOf { it.gustKmh }.takeIf { it >= 50 }?.let { "rafales %.0f km/h".format(Locale.FRANCE, it) },
                part.minOf { it.visibilityM }.takeIf { it < 1000 }?.let { "visibilité %.0f m".format(Locale.FRANCE, it) },
            ).joinToString(", ")
            out += WeatherZone(k, start, maxOf(end, start + 1), samples[i].passAt, detail)
            i = j + 1
        }
        return out
    }
}

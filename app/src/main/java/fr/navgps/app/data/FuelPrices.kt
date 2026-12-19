package fr.navgps.app.data

import android.content.Context
import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** Station-service et ses prix (€/L) par carburant : gazole, sp95, e10, sp98, e85, gplc. */
data class Station(val id: String, val location: LatLon, val address: String, val city: String, val prices: Map<String, Double>)

/** Prix retenu pour un trajet : médiane des stations proches du départ, et les moins chères. */
data class FuelQuote(
    val price: Double?,
    val source: String,
    val cheapest: List<Pair<Station, Double>>,
    val fetchedAt: Long,
)

/**
 * Prix des carburants : flux officiel « Prix des carburants en France – flux instantané v2 »
 * (ministère de l'Économie, données ouvertes). Téléchargé autour du départ quand le réseau est là,
 * puis gardé sur le téléphone pour fonctionner hors ligne.
 */
class FuelPrices(private val context: Context, private val http: OkHttpClient) {
    private val cacheFile get() = File(context.filesDir, "fuel_prices.json")

    private class Cache(val center: LatLon, val at: Long, val stations: List<Station>)

    @Volatile private var cache: Cache? = null

    /** Prix pour le carburant [key] autour de [from] ; télécharge si le cache est trop ancien ou trop loin. */
    fun quote(from: LatLon, key: String, allowNetwork: Boolean = true): FuelQuote? {
        var c = cache ?: load()?.also { cache = it }
        val fresh = c != null && System.currentTimeMillis() - c.at < MAX_AGE_MS && Geo.distance(c.center, from) < 8_000
        if (!fresh && allowNetwork) {
            runCatching { download(from) }.getOrNull()?.let { list ->
                c = Cache(from, System.currentTimeMillis(), list).also { cache = it; save(it) }
            }
        }
        val cc = c ?: return null
        val near = cc.stations.filter { Geo.distance(it.location, from) <= RADIUS_M }
            .ifEmpty { cc.stations.filter { Geo.distance(it.location, from) <= 30_000 } }
        return quoteFrom(near, from, key, cc.at)
    }

    private fun download(at: LatLon): List<Station> {
        val where = "within_distance(geom, geom'POINT(%.5f %.5f)', %dkm)".format(Locale.ROOT, at.lon, at.lat, RADIUS_M / 1000)
        val url = okhttp3.HttpUrl.Builder().scheme("https").host("data.economie.gouv.fr")
            .addPathSegments("api/explore/v2.1/catalog/datasets/prix-des-carburants-en-france-flux-instantane-v2/records")
            .addQueryParameter("where", where).addQueryParameter("limit", "100").build()
        http.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use { r ->
            if (!r.isSuccessful) error("Prix des carburants : erreur ${r.code}")
            return parse(r.body?.string() ?: "")
        }
    }

    private fun load(): Cache? = runCatching {
        val o = JSONObject(cacheFile.readText())
        Cache(LatLon(o.getDouble("lat"), o.getDouble("lon")), o.getLong("at"), parse(o.getJSONObject("data").toString()))
    }.getOrNull()

    private fun save(c: Cache) = runCatching {
        val arr = JSONArray()
        for (s in c.stations) arr.put(JSONObject().apply {
            put("id", s.id); put("adresse", s.address); put("ville", s.city)
            put("geom", JSONObject().put("lat", s.location.lat).put("lon", s.location.lon))
            s.prices.forEach { (k, v) -> put("${k}_prix", v) }
        })
        cacheFile.writeText(JSONObject().put("lat", c.center.lat).put("lon", c.center.lon).put("at", c.at)
            .put("data", JSONObject().put("results", arr)).toString())
    }

    // --- Prix station par station sur tout le trajet (toute la France) ---

    private val nationalFile get() = File(context.filesDir, "fuel_prices_fr.json")
    @Volatile private var national: PriceIndex? = null

    /**
     * Prix de toutes les stations de France (≈ 350 Ko compressés), gardés 6 h sur le téléphone. Sans réseau,
     * on garde la dernière liste téléchargée (même ancienne, ses prix restent indicatifs : voir [PriceIndex.at]).
     */
    fun nationalIndex(allowNetwork: Boolean): PriceIndex? {
        national?.let { if (!allowNetwork || System.currentTimeMillis() - it.at < MAX_AGE_MS) return it }
        if (national == null) runCatching {
            if (nationalFile.exists()) national = PriceIndex(parseArray(nationalFile.readText()), nationalFile.lastModified())
        }
        national?.let { if (!allowNetwork || System.currentTimeMillis() - it.at < MAX_AGE_MS) return it }
        if (allowNetwork) runCatching {
            val url = "https://data.economie.gouv.fr/api/explore/v2.1/catalog/datasets/prix-des-carburants-en-france-flux-instantane-v2/exports/json" +
                "?select=id,geom,gazole_prix,sp95_prix,e10_prix,sp98_prix,e85_prix,gplc_prix"
            http.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use { r ->
                if (!r.isSuccessful) error("Prix des carburants : erreur ${r.code}")
                val text = r.body?.string() ?: ""
                val list = parseArray(text)
                if (list.size > 100) {
                    val tmp = File(nationalFile.path + ".tmp")
                    tmp.writeText(text); tmp.renameTo(nationalFile)
                    national = PriceIndex(list, System.currentTimeMillis())
                }
            }
        }
        return national
    }

    /** Stations rangées par cases d'environ 1 km pour retrouver vite la plus proche d'un point. */
    class PriceIndex(stations: List<Station>, val at: Long) {
        private val grid = HashMap<Long, MutableList<Station>>()
        init { for (st in stations) grid.getOrPut(cell(st.location.lat, st.location.lon)) { ArrayList() } += st }
        private fun cell(lat: Double, lon: Double) = (Math.floor(lat / STEP).toLong() shl 32) xor (Math.floor(lon / STEP).toLong() and 0xffffffffL)

        /** Prix du carburant [key] à la station la plus proche de [p] (à moins de [maxMeters]), ou null. */
        fun priceNear(p: LatLon, key: String, maxMeters: Double): Double? {
            var best: Double? = null; var bestD = maxMeters
            val la = Math.floor(p.lat / STEP).toLong(); val lo = Math.floor(p.lon / STEP).toLong()
            for (i in -1L..1L) for (j in -1L..1L) {
                val list = grid[((la + i) shl 32) xor ((lo + j) and 0xffffffffL)] ?: continue
                for (st in list) {
                    val price = st.prices[key] ?: continue
                    val d = Geo.distance(p, st.location)
                    if (d <= bestD) { bestD = d; best = price }
                }
            }
            return best
        }

        /** Station la plus proche de [p] (à moins de [maxMeters]) ; avec [key], seulement une station qui vend ce carburant. */
        fun stationNear(p: LatLon, maxMeters: Double, key: String? = null): Station? {
            var best: Station? = null; var bestD = maxMeters
            val la = Math.floor(p.lat / STEP).toLong(); val lo = Math.floor(p.lon / STEP).toLong()
            val n = Math.ceil(maxMeters / (STEP * 111_000.0 * Math.cos(Math.toRadians(p.lat)).coerceAtLeast(0.2))).toLong().coerceIn(1L, 5L)
            for (i in -n..n) for (j in -n..n) {
                val list = grid[((la + i) shl 32) xor ((lo + j) and 0xffffffffL)] ?: continue
                for (st in list) {
                    if (key != null && st.prices[key] == null) continue
                    val d = Geo.distance(p, st.location)
                    if (d <= bestD) { bestD = d; best = st }
                }
            }
            return best
        }

        /**
         * Texte de prix d'une station ou aire du trajet : le carburant de « Ma voiture » s'il y est vendu,
         * sinon les deux premiers carburants affichés par la station (« Gazole 1,869 € · SP95-E10 1,799 € »).
         */
        fun priceText(p: LatLon, isStation: Boolean, key: String?, onlyKey: Boolean = false): String? {
            fun eur(v: Double) = "%.3f €".format(java.util.Locale.FRANCE, v)
            fun others(st: Station) = st.prices.entries.sortedBy { KEYS.indexOf(it.key) }.take(2).joinToString(" · ") { "${fuelName(it.key)} ${eur(it.value)}" }
            val near = if (isStation) 300.0 else 600.0
            // 1) Station officielle à côté du point OpenStreetMap
            if (key != null) stationNear(p, near, key)?.prices?.get(key)?.let { return "${fuelName(key)} ${eur(it)}" }
            if (!onlyKey) stationNear(p, near)?.let { return others(it) }
            // 2) Stations de campagne : la position officielle est souvent celle de l'adresse, à quelques centaines de mètres
            val far = FAR_METERS
            if (key != null) stationNear(p, far, key)?.prices?.get(key)?.let { return "≈ ${fuelName(key)} ${eur(it)}" }
            if (!onlyKey) stationNear(p, far)?.let { return "≈ " + others(it) }
            return if (onlyKey) null else "Prix non publié"
        }

        companion object { const val STEP = 0.01; const val FAR_METERS = 1_100.0 }
    }

    companion object {
        /** Liste exportée (tableau JSON) du flux officiel. */
        fun parseArray(json: String): List<Station> = parseResults(JSONArray(json))

        /** Nom court du carburant : « Gazole », « SP95-E10 »… */
        fun fuelName(key: String) = when (key) {
            "gazole" -> "Gazole"; "sp95" -> "SP95"; "e10" -> "SP95-E10"; "sp98" -> "SP98"; "e85" -> "E85"; "gplc" -> "GPL"; else -> key
        }

        const val RADIUS_M = 10_000
        const val MAX_AGE_MS = 6 * 3600_000L
        val KEYS = listOf("gazole", "sp95", "e10", "sp98", "e85", "gplc")

        /** Lecture tolérante de la réponse (champs « geom » ou « latitude/longitude » ×100 000, prix nombre ou texte). */
        fun parse(json: String): List<Station> {
            val root = JSONObject(json)
            return parseResults(root.optJSONArray("results") ?: return emptyList())
        }

        private fun parseResults(arr: JSONArray): List<Station> {
            val out = ArrayList<Station>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val loc = o.optJSONObject("geom")?.let { g -> LatLon(g.optDouble("lat"), g.optDouble("lon")) }
                    ?: run {
                        var la = o.optString("latitude").toDoubleOrNull() ?: Double.NaN
                        var lo = o.optString("longitude").toDoubleOrNull() ?: Double.NaN
                        if (kotlin.math.abs(la) > 90) la /= 100_000.0
                        if (kotlin.math.abs(lo) > 180) lo /= 100_000.0
                        LatLon(la, lo)
                    }
                if (loc.lat.isNaN() || loc.lon.isNaN()) continue
                val prices = HashMap<String, Double>()
                for (k in KEYS) {
                    val v = o.opt("${k}_prix")
                    val d = when (v) { is Number -> v.toDouble(); is String -> v.replace(',', '.').toDoubleOrNull(); else -> null } ?: continue
                    // Anciens flux en millièmes d'euro (1789 = 1,789 €)
                    val p = if (d > 50) d / 1000.0 else d
                    if (p in 0.3..5.0) prices[k] = p
                }
                if (prices.isEmpty()) continue
                out += Station(o.opt("id")?.toString() ?: "$i", loc, o.optString("adresse").trim(), o.optString("ville").trim(), prices)
            }
            return out
        }

        fun quoteFrom(stations: List<Station>, from: LatLon, key: String, at: Long): FuelQuote {
            val with = stations.mapNotNull { s -> s.prices[key]?.let { s to it } }
            val sorted = with.map { it.second }.sorted()
            val median = if (sorted.isEmpty()) null else sorted[sorted.size / 2]
            val cheapest = with.sortedWith(compareBy({ it.second }, { Geo.distance(it.first.location, from) })).take(3)
            return FuelQuote(median, if (median == null) "Aucune station proche avec ce carburant" else
                "Prix médian de ${with.size} station${if (with.size > 1) "s" else ""} à moins de 10 km du départ", cheapest, at)
        }
    }
}

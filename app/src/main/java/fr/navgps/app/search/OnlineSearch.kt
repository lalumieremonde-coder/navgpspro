package fr.navgps.app.search

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Recherche en ligne, seulement à la demande de l'utilisateur, quand la recherche hors ligne ne trouve pas.
 * Confidentialité : seul le texte tapé est envoyé. Pas de position, pas de zone de recherche autour de
 * l'utilisateur, pas d'identifiant, pas de cookie, un User-Agent générique (exigé par OpenStreetMap).
 * Ordre : OpenStreetMap (Nominatim), puis la Base Adresse Nationale (Géoplateforme IGN, ancienne adresse en secours).
 */
class OnlineSearch(base: OkHttpClient) {
    private val http = base.newBuilder()
        .cookieJar(okhttp3.CookieJar.NO_COOKIES)
        .cache(null)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    data class Result(val places: List<Place>, val source: String?, val error: String?)

    /** [near] ne sert qu'à calculer la distance sur le téléphone : il n'est jamais envoyé. */
    fun search(text: String, near: LatLon?): Result {
        val q = text.trim().take(200)
        if (q.isEmpty()) return Result(emptyList(), null, null)
        val errors = ArrayList<String>()
        runCatching { parseNominatim(get(nominatimUrl(q)), near) }
            .onSuccess { if (it.isNotEmpty()) return Result(it, OSM, null) }
            .onFailure { errors += "OpenStreetMap : ${it.message ?: it.javaClass.simpleName}" }
        for (url in banUrls(q)) {
            val r = runCatching { parseBan(get(url), near) }
            val list = r.getOrNull()
            if (list != null) { if (list.isNotEmpty()) return Result(list, BAN, null); break } // réponse valide : pas besoin de l'adresse de secours
            errors += "Base Adresse Nationale : ${r.exceptionOrNull()?.message ?: "erreur"}"
        }
        return Result(emptyList(), null, errors.takeIf { it.isNotEmpty() }?.joinToString(" ; "))
    }

    private fun get(url: String): String {
        val req = Request.Builder().url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()
        http.newCall(req).execute().use { rsp ->
            if (!rsp.isSuccessful) throw java.io.IOException("HTTP ${rsp.code}")
            return rsp.body?.string() ?: ""
        }
    }

    companion object {
        const val OSM = "OpenStreetMap"
        const val BAN = "Base Adresse Nationale"
        /** Générique : nom de l'application seulement, rien sur l'utilisateur ni l'appareil. */
        const val USER_AGENT = "NavGPSPro/1.0 (application de navigation hors ligne)"

        fun nominatimUrl(q: String): String = "https://nominatim.openstreetmap.org/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", q).addQueryParameter("format", "jsonv2")
            .addQueryParameter("limit", "10").addQueryParameter("accept-language", "fr")
            .build().toString()

        fun banUrls(q: String): List<String> = listOf("https://data.geopf.fr/geocodage/search", "https://api-adresse.data.gouv.fr/search/").map {
            it.toHttpUrl().newBuilder().addQueryParameter("q", q).addQueryParameter("limit", "10").build().toString()
        }

        fun parseNominatim(json: String, near: LatLon?): List<Place> {
            val a = JSONArray(json)
            return (0 until a.length()).mapNotNull { i ->
                val o = a.getJSONObject(i)
                val lat = o.optString("lat").toDoubleOrNull() ?: return@mapNotNull null
                val lon = o.optString("lon").toDoubleOrNull() ?: return@mapNotNull null
                val display = o.optString("display_name")
                val name = o.optString("name").ifBlank { display.substringBefore(',') }
                val rest = display.split(',').map { it.trim() }.filter { it.isNotEmpty() && it != name }
                val kind = when (o.optString("addresstype").ifBlank { o.optString("type") }) {
                    "city", "town", "village", "municipality", "hamlet" -> PlaceKind.CITY
                    "road", "street" -> PlaceKind.STREET
                    "house", "building" -> if (o.optString("category") == "building" || o.optString("category") == "place") PlaceKind.ADDRESS else PlaceKind.POI
                    else -> PlaceKind.POI
                }
                place(name, rest.take(4).joinToString(", "), kind, LatLon(lat, lon), near, OSM)
            }
        }

        fun parseBan(json: String, near: LatLon?): List<Place> {
            val f = JSONObject(json).optJSONArray("features") ?: return emptyList()
            return (0 until f.length()).mapNotNull { i ->
                val o = f.getJSONObject(i)
                val c = o.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return@mapNotNull null
                val p = o.optJSONObject("properties") ?: return@mapNotNull null
                val kind = when (p.optString("type")) {
                    "municipality" -> PlaceKind.CITY; "street", "locality" -> PlaceKind.STREET; else -> PlaceKind.ADDRESS
                }
                val name = p.optString("name").ifBlank { p.optString("label") }
                val detail = listOf(p.optString("postcode"), p.optString("city")).filter { it.isNotBlank() }.joinToString(" ")
                place(name, detail, kind, LatLon(c.getDouble(1), c.getDouble(0)), near, BAN)
            }
        }

        private fun place(name: String, detail: String, kind: PlaceKind, p: LatLon, near: LatLon?, src: String) =
            Place(name, detail, kind, if (kind == PlaceKind.POI) PoiCategory.OTHER else null, p, near?.let { Geo.distance(it, p) }, src)
    }
}

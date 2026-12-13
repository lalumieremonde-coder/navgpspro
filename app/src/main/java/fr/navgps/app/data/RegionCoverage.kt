package fr.navgps.app.data

import android.content.Context
import fr.navgps.app.core.LatLon
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Quelle région de la liste intégrée couvre un lieu ? (contours simplifiés des départements
 * et des pays, assets/region_coverage.json, généré par tools/coverage/make_coverage.py).
 */
class RegionCoverage(private val context: Context, private val regions: RegionRepository) {
    /** id région -> polygones (anneau extérieur puis trous), coordonnées [lon, lat]. */
    private val shapes: Map<String, List<List<DoubleArray>>> by lazy {
        runCatching {
            val root = Json.parseToJsonElement(context.assets.open("region_coverage.json").use { it.readBytes().decodeToString() })
            root.jsonObject["regions"]!!.jsonObject.mapValues { (_, polys) ->
                polys.jsonArray.map { poly ->
                    poly.jsonArray.map { ring ->
                        val r = ring.jsonArray
                        DoubleArray(r.size * 2).also { a ->
                            r.forEachIndexed { i, pt -> val c = pt as JsonArray; a[2 * i] = c[0].jsonPrimitive.double; a[2 * i + 1] = c[1].jsonPrimitive.double }
                        }
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    /** Régions intégrées qui couvrent [p], régions actuelles avant les anciennes. */
    fun builtinAt(p: LatLon): List<RegionInfo> {
        exact(p).takeIf { it.isNotEmpty() }?.let { return it }
        // Contours simplifiés (~1 km) : un lieu sur la côte peut tomber juste à l'extérieur
        for (r in listOf(0.015, 0.035)) for (k in 0 until 8) {
            val a = Math.PI / 4 * k
            exact(LatLon(p.lat + r * Math.sin(a), p.lon + r * Math.cos(a) / Math.cos(Math.toRadians(p.lat))))
                .takeIf { it.isNotEmpty() }?.let { return it }
        }
        return emptyList()
    }

    private fun exact(p: LatLon): List<RegionInfo> =
        regions.builtin.filter { r -> shapes[r.id]?.any { poly -> inPolygon(p, poly) } == true }

    /** Contours extérieurs d'une région ([lon, lat] à plat), pour trouver les routes qui la traversent. */
    fun outline(regionId: String): List<DoubleArray>? = shapes[regionId]?.mapNotNull { it.firstOrNull() }

    /** Une région installée couvre-t-elle [p] ? */
    fun installedAt(p: LatLon): InstalledRegion? {
        val ids = builtinAt(p).map { it.id }.toSet()
        val inst = regions.installed.value
        return inst.firstOrNull { it.info.id in ids } ?: inst.firstOrNull { r ->
            r.info.id !in shapes && r.info.bbox.size == 4 &&
                p.lon in r.info.bbox[0]..r.info.bbox[2] && p.lat in r.info.bbox[1]..r.info.bbox[3]
        }
    }

    /** Message d'avertissement si aucune carte installée ne couvre [p], sinon null. */
    fun missingMessage(p: LatLon, what: String = "Ce lieu"): String? {
        if (installedAt(p) != null) return null
        val sug = builtinAt(p).firstOrNull()
        return if (sug != null) "$what n'est couvert par aucune carte installée. Téléchargez la carte « ${sug.name} »."
        else "$what n'est couvert par aucune carte installée."
    }

    private fun inPolygon(p: LatLon, poly: List<DoubleArray>): Boolean {
        if (poly.isEmpty() || !inRing(p, poly[0])) return false
        for (k in 1 until poly.size) if (inRing(p, poly[k])) return false
        return true
    }

    /** Emprise de chaque anneau (calculée une fois) : la plupart des tests s'arrêtent là. */
    private val ringBox = java.util.IdentityHashMap<DoubleArray, DoubleArray>()

    private fun box(r: DoubleArray): DoubleArray = synchronized(ringBox) {
        ringBox.getOrPut(r) {
            var w = 180.0; var s = 90.0; var e = -180.0; var n = -90.0
            for (i in 0 until r.size / 2) { val x = r[2 * i]; val y = r[2 * i + 1]; if (x < w) w = x; if (x > e) e = x; if (y < s) s = y; if (y > n) n = y }
            doubleArrayOf(w, s, e, n)
        }
    }

    private fun inRing(p: LatLon, r: DoubleArray): Boolean {
        val b = box(r)
        if (p.lon < b[0] || p.lon > b[2] || p.lat < b[1] || p.lat > b[3]) return false
        var inside = false
        val n = r.size / 2
        var j = n - 1
        for (i in 0 until n) {
            val xi = r[2 * i]; val yi = r[2 * i + 1]; val xj = r[2 * j]; val yj = r[2 * j + 1]
            if ((yi > p.lat) != (yj > p.lat) && p.lon < (xj - xi) * (p.lat - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }
}

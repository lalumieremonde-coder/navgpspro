package fr.navgps.app.routing

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable

/**
 * Moteur Valhalla d'un jeu de tuiles : requêtes et réponses JSON brutes.
 * Sur le téléphone : bibliothèque valhalla-mobile ; en test : Valhalla en Python.
 * Les erreurs sont levées en [ValhallaError] (message de Valhalla).
 */
interface ValhallaEngine : Closeable {
    fun route(json: String): String
    fun traceAttributes(json: String): String
    fun matrix(json: String): String
}

class ValhallaError(val code: Int, message: String) : RuntimeException(message)

/** Point de passage d'une requête Valhalla. */
data class VLocation(
    val p: LatLon,
    /** break : étape (tronçon séparé) ; break_through : étape sans demi-tour ; through : simple passage. */
    val type: String = "break",
    /** Passage près d'une ville : sur une route principale à double sens, pas sur une autoroute ni une bretelle. */
    val cityVia: Boolean = false,
    /** Cap de la voiture (degrés) : l'itinéraire part dans le sens où l'on roule (recalcul en route), pas par un demi-tour. */
    val heading: Double? = null,
)

enum class BikeType(val valhalla: String, val label: String) {
    HYBRID("Hybrid", "VTC (polyvalent)"),
    CITY("City", "Vélo de ville"),
    ROAD("Road", "Vélo de route"),
    MOUNTAIN("Mountain", "VTT"),
}

/** Vélo : vitesse moyenne sur le plat (km/h), type, et éviter les fortes montées. */
data class BikeOptions(val speedKmh: Int = 16, val type: BikeType = BikeType.HYBRID, val avoidHills: Boolean = false)

/** Construction des requêtes et lecture des réponses Valhalla (indépendant d'Android). */
object ValhallaJson {

    fun costing(mode: TravelMode) = when (mode) {
        TravelMode.CAR -> "auto"
        TravelMode.FOOT -> "pedestrian"
        TravelMode.BIKE -> "bicycle"
    }

    /** Réglages du vélo (Réglages > Vélo), appliqués à tous les calculs à vélo. */
    @Volatile var bike: BikeOptions = BikeOptions()

    /**
     * Options de coût. « Grands axes » : autoroutes et nationales très favorisées, petites routes,
     * chemins et voies de service découragés.
     */
    fun costingOptions(mode: TravelMode, mainRoads: Boolean): JSONObject {
        val o = JSONObject()
        if (mode == TravelMode.CAR) {
            val a = JSONObject()
            if (mainRoads) {
                a.put("use_highways", 1.0)
                a.put("use_living_streets", 0.0)
                a.put("use_tracks", 0.0)
                a.put("service_penalty", 300)
                a.put("exclude_unpaved", true)
            }
            o.put("auto", a)
        } else if (mode == TravelMode.BIKE) {
            // Vitesse moyenne sur le plat ; Valhalla la réduit selon la pente (altitude des tuiles), le revêtement
            // et le type de voie, et n'emprunte que les voies permises aux vélos.
            o.put("bicycle", JSONObject()
                .put("bicycle_type", bike.type.valhalla)
                .put("cycling_speed", bike.speedKmh.toDouble())
                .put("use_hills", if (bike.avoidHills) 0.1 else 0.5)
                .put("use_roads", 0.25)
                .put("avoid_bad_surfaces", if (bike.type == BikeType.MOUNTAIN) 0.0 else 0.25))
        } else {
            o.put("pedestrian", JSONObject())
        }
        return o
    }

    fun routeRequest(locs: List<VLocation>, mode: TravelMode, mainRoads: Boolean, alternates: Int = 0,
                     exclude: List<List<LatLon>> = emptyList()): String {
        val r = JSONObject()
        val arr = JSONArray()
        locs.forEachIndexed { i, l ->
            val o = JSONObject().put("lat", l.p.lat).put("lon", l.p.lon)
            val first = i == 0; val last = i == locs.size - 1
            o.put("type", if (first || last) "break" else l.type)
            if (l.heading != null) { o.put("heading", ((l.heading % 360 + 360) % 360).toInt()); o.put("heading_tolerance", 45) }
            if (l.cityVia) {
                o.put("search_filter", JSONObject().put("max_road_class", "primary").put("min_road_class", "tertiary").put("exclude_ramp", true))
            }
            arr.put(o)
        }
        r.put("locations", arr)
        r.put("costing", costing(mode))
        r.put("costing_options", costingOptions(mode, mainRoads))
        r.put("directions_options", JSONObject().put("language", "fr-FR").put("units", "kilometers"))
        r.put("language", "fr-FR")
        r.put("units", "kilometers")
        if (alternates > 0 && locs.size == 2) r.put("alternates", alternates)
        // Zones interdites (variantes construites par l'application) : anneaux [lon, lat]
        if (exclude.isNotEmpty()) r.put("exclude_polygons", JSONArray().apply {
            for (ring in exclude) put(JSONArray().apply { for (p in ring) put(JSONArray().put(p.lon).put(p.lat)) })
        })
        return r.toString()
    }

    val EDGE_ATTRS = listOf("edge.road_class", "edge.use", "edge.speed_limit", "edge.speed", "edge.length", "edge.id", "edge.toll", "edge.traffic_signal", "edge.lane_count",
        // Carrefours (distinguer un simple virage d'un vrai changement de direction)
        "edge.begin_shape_index", "edge.end_shape_index", "edge.names", "edge.begin_heading", "edge.end_heading",
        "node.intersecting_edge.driveability", "node.intersecting_edge.road_class", "node.intersecting_edge.use", "node.intersecting_edge.begin_heading")

    fun traceRequest(shape: List<LatLon>, mode: TravelMode, mainRoads: Boolean): String {
        val r = JSONObject()
        r.put("encoded_polyline", Polyline6.encode(shape))
        r.put("shape_match", "walk_or_snap")
        r.put("costing", costing(mode))
        r.put("costing_options", costingOptions(mode, mainRoads))
        r.put("filters", JSONObject().put("attributes", JSONArray(EDGE_ATTRS)).put("action", "include"))
        r.put("units", "kilometers")
        return r.toString()
    }

    /** Calage d'un point : trace de deux points très proches, appariée à la route la plus proche. */
    fun snapRequest(p: LatLon, mode: TravelMode, radius: Double): String {
        val q = LatLon(p.lat + 0.00002, p.lon)
        val r = JSONObject()
        r.put("shape", JSONArray().put(JSONObject().put("lat", p.lat).put("lon", p.lon)).put(JSONObject().put("lat", q.lat).put("lon", q.lon)))
        r.put("shape_match", "map_snap")
        r.put("costing", costing(mode))
        r.put("trace_options", JSONObject().put("search_radius", radius))
        r.put("filters", JSONObject().put("attributes", JSONArray(listOf("matched.point", "matched.type", "matched.distance_from_trace_point"))).put("action", "include"))
        return r.toString()
    }

    fun parseSnap(json: String): LatLon? {
        val pts = JSONObject(json).optJSONArray("matched_points") ?: return null
        if (pts.length() == 0) return null
        val m = pts.getJSONObject(0)
        if (m.optString("type") == "unmatched") return null
        return LatLon(m.getDouble("lat"), m.getDouble("lon"))
    }

    fun matrixRequest(sources: List<LatLon>, targets: List<LatLon>, mode: TravelMode): String {
        fun arr(l: List<LatLon>) = JSONArray().apply { l.forEach { put(JSONObject().put("lat", it.lat).put("lon", it.lon)) } }
        return JSONObject().put("sources", arr(sources)).put("targets", arr(targets)).put("costing", costing(mode))
            .put("verbose", true).put("units", "kilometers").toString()
    }

    /** Durées en secondes [source][cible] ; null si pas de chemin. */
    fun parseMatrix(json: String, nSources: Int, nTargets: Int): Array<Array<Double?>> {
        val out = Array(nSources) { arrayOfNulls<Double>(nTargets) }
        val root = JSONObject(json)
        val st = root.opt("sources_to_targets")
        when (st) {
            is JSONArray -> for (i in 0 until st.length()) {
                val row = st.optJSONArray(i) ?: continue
                for (j in 0 until row.length()) {
                    val c = row.optJSONObject(j) ?: continue
                    val si = c.optInt("from_index", i); val tj = c.optInt("to_index", j)
                    if (c.isNull("time") || !c.has("time")) continue
                    if (si in 0 until nSources && tj in 0 until nTargets) out[si][tj] = c.getDouble("time")
                }
            }
            is JSONObject -> {
                val d = st.optJSONArray("durations") ?: return out
                for (i in 0 until minOf(d.length(), nSources)) {
                    val row = d.optJSONArray(i) ?: continue
                    for (j in 0 until minOf(row.length(), nTargets)) if (!row.isNull(j)) out[i][j] = row.getDouble(j)
                }
            }
        }
        return out
    }

    /** Un itinéraire de la réponse (trajet principal ou variante). */
    class Trip(val points: List<LatLon>, val maneuvers: List<Maneuver>, val distanceMeters: Double, val durationMillis: Long)

    /** Trajet principal puis variantes (« alternates »). */
    fun parseRoute(json: String, announceVia: Boolean): List<Trip> {
        val root = JSONObject(json)
        val out = ArrayList<Trip>()
        root.optJSONObject("trip")?.let { out += parseTrip(it, announceVia) }
        root.optJSONArray("alternates")?.let { alts ->
            for (i in 0 until alts.length()) alts.optJSONObject(i)?.optJSONObject("trip")?.let { out += parseTrip(it, announceVia) }
        }
        return out
    }

    fun parseTrip(trip: JSONObject, announceVia: Boolean): Trip {
        val legs = trip.getJSONArray("legs")
        val pts = ArrayList<LatLon>()
        val raw = ArrayList<Pair<Int, JSONObject>>() // (indice global du point de départ, manœuvre)
        for (k in 0 until legs.length()) {
            val leg = legs.getJSONObject(k)
            val shape = Polyline6.decode(leg.getString("shape"))
            val shift = if (pts.isEmpty()) 0 else pts.size - 1
            if (pts.isEmpty()) pts += shape else pts += shape.drop(1)
            val ms = leg.getJSONArray("maneuvers")
            for (i in 0 until ms.length()) {
                val m = ms.getJSONObject(i)
                val t = m.optInt("type")
                val isDepart = t in 1..3; val isArrive = t in 4..6
                if (k > 0 && isDepart) continue
                if (k < legs.length() - 1 && isArrive) {
                    if (announceVia) raw += (shift + m.optInt("begin_shape_index")) to JSONObject(m.toString()).put("type", -1)
                    continue
                }
                raw += (shift + m.optInt("begin_shape_index")) to m
            }
        }
        val cumul = Geo.cumulative(pts)
        val maneuvers = ArrayList<Maneuver>()
        var i = 0
        while (i < raw.size) {
            val (idx, m) = raw[i]
            val t = m.optInt("type")
            val at = cumul[idx.coerceIn(0, cumul.size - 1)]
            val loc = pts[idx.coerceIn(0, pts.size - 1)]
            var type = mapType(t)
            var street = names(m)
            var text = m.optString("instruction")
            var exit = 0
            var angle: Int? = null
            var end: Double? = null
            if (t == 26) {
                exit = m.optInt("roundabout_exit_count", 0)
                // La sortie du rond-point (type 27) suit : on n'annonce qu'une manœuvre, avec le nom de la route de sortie
                val next = raw.getOrNull(i + 1)?.second
                if (next != null && next.optInt("type") == 27) {
                    names(next).takeIf { it.isNotEmpty() }?.let { street = it }
                    end = cumul[raw[i + 1].first.coerceIn(0, cumul.size - 1)]
                    // Sens de la sortie (pictogramme fidèle : en face, à droite, à gauche…)
                    if (m.has("bearing_before") && next.has("bearing_after")) {
                        angle = (((next.optInt("bearing_after") - m.optInt("bearing_before")) % 360 + 540) % 360) - 180
                    }
                    i++
                }
                type = ManeuverType.ROUNDABOUT
            }
            if (t == -1) { type = ManeuverType.VIA; text = "Vous atteignez votre étape" }
            val sign = m.optJSONObject("sign")
            var dest = signText(sign)
            // « Gardez la droite pour prendre A 620 » en quittant une autoroute ou une rocade : c'est une sortie
            if (t in 23..24 && dest != null && !text.contains("rester") && isFastRoad(raw.getOrNull(i - 1)?.second?.let { names(it) } ?: "")) {
                type = if (t == 23) ManeuverType.EXIT_RIGHT else ManeuverType.EXIT_LEFT
            }
            if (type == ManeuverType.EXIT_LEFT || type == ManeuverType.EXIT_RIGHT) {
                // Les directions sont souvent sur la fourche qui suit la sortie : on les annonce dès la sortie
                val follow = raw.getOrNull(i + 1)
                if (follow != null && follow.second.optInt("type") in 22..24 &&
                    cumul[follow.first.coerceIn(0, cumul.size - 1)] - at < 600) {
                    val extra = signText(follow.second.optJSONObject("sign"))
                    if (extra != null) dest = ((dest?.split(" · ") ?: emptyList()) + extra.split(" · ")).distinct().take(5).joinToString(" · ")
                }
            }
            maneuvers += Maneuver(type, street, text, at, loc, exitNumber = exit, destination = dest, exitRef = exitNumber(sign), turnAngle = angle, endMeters = end)
            i++
        }
        if (maneuvers.isEmpty() || maneuvers.last().type != ManeuverType.ARRIVE) {
            if (pts.isNotEmpty()) maneuvers += Maneuver(ManeuverType.ARRIVE, "", "Vous êtes arrivé", cumul.lastOrNull() ?: 0.0, pts.last())
        }
        val summary = trip.optJSONObject("summary")
        val dist = (summary?.optDouble("length", Double.NaN) ?: Double.NaN).let { if (it.isNaN()) cumul.lastOrNull() ?: 0.0 else it * 1000 }
        val time = ((summary?.optDouble("time", 0.0) ?: 0.0) * 1000).toLong()
        return Trip(pts, maneuvers, dist, time)
    }

    private fun names(m: JSONObject): String {
        val a = m.optJSONArray("street_names") ?: return ""
        return (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }.joinToString(" / ")
    }

    private val FAST_ROAD = Regex("(^|/ )([AEMN] ?\\d+)|Périphérique|Rocade|Autoroute|Voie [Rr]apide|Autopista|Autovía|Autostrada|Tangenziale|Snelweg")

    /** Autoroute, voie rapide ou rocade d'après ses noms (« A 61 / E 09 / Périphérique Intérieur »). */
    fun isFastRoad(names: String): Boolean = FAST_ROAD.containsMatchIn(names)

    /** Numéro de sortie du panneau (« 19 »). */
    fun exitNumber(sign: JSONObject?): String? {
        val a = sign?.optJSONArray("exit_number_elements") ?: return null
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("text")?.takeIf { s -> s.isNotBlank() } }
            .firstOrNull()
    }

    /** Panneau de sortie de Valhalla : « A61 · Toulouse » (numéro de route, puis direction). */
    fun signText(sign: JSONObject?): String? {
        if (sign == null) return null
        fun texts(key: String): List<String> {
            val a = sign.optJSONArray(key) ?: return emptyList()
            return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("text")?.takeIf { s -> s.isNotBlank() } }
        }
        val parts = (texts("exit_branch_elements") + texts("exit_toward_elements") + texts("exit_name_elements")).distinct()
        return parts.take(4).joinToString(" · ").ifBlank { null }
    }

    fun mapType(t: Int): ManeuverType = when (t) {
        1, 2, 3 -> ManeuverType.DEPART
        4, 5, 6 -> ManeuverType.ARRIVE
        9 -> ManeuverType.SLIGHT_RIGHT
        10 -> ManeuverType.RIGHT
        11 -> ManeuverType.SHARP_RIGHT
        12, 13 -> ManeuverType.UTURN
        14 -> ManeuverType.SHARP_LEFT
        15 -> ManeuverType.LEFT
        16 -> ManeuverType.SLIGHT_LEFT
        20 -> ManeuverType.EXIT_RIGHT
        21 -> ManeuverType.EXIT_LEFT
        18, 23 -> ManeuverType.KEEP_RIGHT
        19, 24 -> ManeuverType.KEEP_LEFT
        26 -> ManeuverType.ROUNDABOUT
        27 -> ManeuverType.LEAVE_ROUNDABOUT
        else -> ManeuverType.CONTINUE // 7 devient, 8 continuer, 17 bretelle tout droit, 22 restez au milieu, 25/37/38 insertion, bacs…
    }

    /** Tronçons élémentaires appariés à un itinéraire (trace_attributes). */
    class Edge(val id: Long, val roadClass: String, val maxSpeed: Int, val lengthM: Double, val speedKmh: Double, val toll: Boolean,
               /** Feu tricolore au bout de l'arête (dans le sens du trajet). */
               val signal: Boolean = false,
               /** Nombre de voies dans le sens du trajet (OSM « lanes », 1 par défaut). */
               val lanes: Int = 0,
               val beginShape: Int = -1, val endShape: Int = -1,
               val names: List<String> = emptyList(),
               val beginHeading: Int = -1, val endHeading: Int = -1,
               /** Autres routes au nœud de fin de l'arête. */
               val crossings: List<Crossing> = emptyList(),
               /** Classe de route telle que Valhalla la donne (« primary », « service_other »…). */
               val rawClass: String = "")

    /** Route qui part d'un carrefour : classe, usage, sens autorisé (« forward », « both »…), cap au départ. */
    class Crossing(val roadClass: String, val use: String, val drive: String, val heading: Int)

    fun parseEdges(json: String): List<Edge> {
        val a = JSONObject(json).optJSONArray("edges") ?: return emptyList()
        return (0 until a.length()).map { i ->
            val e = a.getJSONObject(i)
            Edge(
                id = e.optLong("id"),
                roadClass = roadClass(e.optString("road_class"), e.optString("use")),
                maxSpeed = e.opt("speed_limit").let { v -> if (v is Number) v.toInt() else 0 },
                lengthM = e.optDouble("length", 0.0) * 1000,
                speedKmh = e.optDouble("speed", 0.0),
                toll = e.optBoolean("toll", false),
                signal = e.optBoolean("traffic_signal", false),
                lanes = e.optInt("lane_count", 0),
                rawClass = e.optString("road_class"),
                beginShape = e.optInt("begin_shape_index", -1), endShape = e.optInt("end_shape_index", -1),
                names = e.optJSONArray("names")?.let { n -> (0 until n.length()).map { n.optString(it) }.filter { it.isNotBlank() } } ?: emptyList(),
                beginHeading = e.optInt("begin_heading", -1), endHeading = e.optInt("end_heading", -1),
                crossings = e.optJSONObject("end_node")?.optJSONArray("intersecting_edges")?.let { a2 ->
                    (0 until a2.length()).mapNotNull { a2.optJSONObject(it) }.map { x ->
                        Crossing(x.optString("road_class"), x.optString("use"), x.optString("driveability"), x.optInt("begin_heading", -1))
                    }
                } ?: emptyList(),
            )
        }
    }

    private val TURNS = setOf(ManeuverType.SLIGHT_LEFT, ManeuverType.LEFT, ManeuverType.SHARP_LEFT,
        ManeuverType.SLIGHT_RIGHT, ManeuverType.RIGHT, ManeuverType.SHARP_RIGHT)
    private val CLASS_RANK = listOf("motorway", "trunk", "primary", "secondary", "tertiary", "unclassified", "residential", "service_other")
    private val MINOR_USES = setOf("driveway", "parking_aisle", "alley", "track", "cycleway", "footway", "path", "sidewalk", "steps",
        "pedestrian", "bridleway", "mountain_bike", "living_street", "service_road", "emergency_access", "drive_through", "construction")

    /**
     * Virage et non changement de direction : Valhalla dit parfois « tournez à gauche » là où la route tourne
     * simplement. On retire ces consignes (voiture) quand, au carrefour :
     * - aucune autre route carrossable n'en part (seulement des chemins, des entrées de parking, des sens interdits) ;
     * - ou on reste sur la même route, les autres sont plus petites et aucune ne continue tout droit.
     */
    fun isBend(m: Maneuver, cumul: DoubleArray, edges: List<Edge>): Boolean {
        if (m.type !in TURNS || edges.isEmpty()) return false
        val k = edges.indexOfFirst { it.endShape >= 0 && it.endShape < cumul.size && kotlin.math.abs(cumul[it.endShape] - m.atMeters) < 1.0 }
        if (k < 0 || k + 1 >= edges.size) return false
        val inE = edges[k]; val outE = edges[k + 1]
        if (inE.endHeading < 0) return false
        val significant = inE.crossings.filter { c ->
            (c.drive == "forward" || c.drive == "both") && c.roadClass != "service_other" && c.use !in MINOR_USES
        }
        if (significant.isEmpty()) return true
        val sameRoad = inE.names.isNotEmpty() && inE.names.any { it in outE.names }
        if (!sameRoad) return false
        val rankOf = { rc: String -> CLASS_RANK.indexOf(rc).let { if (it < 0) CLASS_RANK.size else it } }
        val outRank = rankOf(outE.rawClass)
        val straight = { h: Int -> h >= 0 && kotlin.math.abs(Geo.angleDiff(h.toDouble(), inE.endHeading.toDouble())) < 35 }
        return significant.all { rankOf(it.roadClass) > outRank && !straight(it.heading) }
    }

    /** Classe de route au format de l'application (motorway, primary, residential, service, footway…). */
    fun roadClass(rc: String, use: String): String = when (use) {
        "footway", "sidewalk", "pedestrian_crossing" -> "footway"
        "steps" -> "steps"
        "path", "mountain_bike", "bridleway" -> "path"
        "cycleway" -> "cycleway"
        "pedestrian" -> "pedestrian"
        "track" -> "track"
        "living_street" -> "living_street"
        "service_road", "driveway", "alley", "parking_aisle", "drive_through", "emergency_access" -> "service"
        else -> when (rc) {
            "service_other", "" -> "service"
            else -> rc
        }
    }

    /**
     * Répartit les tronçons sur les points de l'itinéraire (à la distance parcourue) :
     * classes de routes, vitesses limites, durées par tronçon (ms, ramenées à la durée totale).
     */
    /**
     * Valhalla roule presque à la vitesse limite : en voiture, la durée de chaque tronçon est allongée selon
     * le type de route (ralentissements, échangeurs, traversées de villes), comme le faisait NavGPS.
     */
    fun carTimeFactor(roadClass: String): Double = when (roadClass) {
        "motorway", "trunk" -> 1.10
        "primary" -> 1.12
        "secondary" -> 1.15
        "tertiary" -> 1.18
        else -> 1.25
    }

    /** Durée brute d'un tronçon (ms) à la vitesse de Valhalla. */
    fun rawMillis(e: Edge): Double = if (e.speedKmh > 0) e.lengthM / (e.speedKmh / 3.6) * 1000 else 0.0

    /** Coefficient global de durée d'un trajet en voiture (moyenne pondérée des tronçons). */
    fun carFactor(edges: List<Edge>): Double {
        val raw = edges.sumOf { rawMillis(it) }
        return if (raw > 0) edges.sumOf { rawMillis(it) * carTimeFactor(it.roadClass) } / raw else 1.15
    }

    /**
     * Feux tricolores de l'itinéraire (distance depuis le départ, m). Un carrefour à feux compte souvent
     * plusieurs feux (un par voie d'arrivée, chaussées séparées) : ceux à moins de 40 m l'un de l'autre n'en font qu'un.
     */
    fun signals(cumul: DoubleArray, edges: List<Edge>): List<Double> {
        if (edges.isEmpty() || cumul.isEmpty()) return emptyList()
        val scale = cumul.last() / edges.sumOf { it.lengthM }.coerceAtLeast(1e-6)
        val out = ArrayList<Double>()
        var d = 0.0
        for (e in edges) {
            d += e.lengthM * scale
            if (e.signal && (out.isEmpty() || d - out.last() > 40)) out += d
        }
        return out
    }

    /** Nombre de voies le long de l'itinéraire : (distance de fin de l'arête, voies, longueur de l'arête). */
    fun laneRuns(cumul: DoubleArray, edges: List<Edge>): List<Triple<Double, Int, Double>> {
        if (edges.isEmpty() || cumul.isEmpty()) return emptyList()
        val scale = cumul.last() / edges.sumOf { it.lengthM }.coerceAtLeast(1e-6)
        var d = 0.0
        return edges.map { e -> d += e.lengthM * scale; Triple(d, e.lanes, e.lengthM * scale) }
    }

    /**
     * Schéma de voies vraisemblable ? Les voies (turn:lanes) sont lues au bout du dernier tronçon avant le carrefour,
     * parfois un bout de 20 m dans le carrefour même, plus large que la route qu'on voit (4 voies là où il y en a 2).
     * On compare avec l'approche réelle (de 250 m à 35 m avant) : au plus une voie de plus (voie de tourne-à-gauche).
     */
    fun lanesPlausible(laneCount: Int, at: Double, runs: List<Triple<Double, Int, Double>>): Boolean {
        val approach = runs.filter { (end, n, len) -> n > 0 && end - len < at - 35 && end > at - 250 }.maxOfOrNull { it.second } ?: return true
        // 1 voie = souvent la valeur par défaut (pas d'étiquette lanes) : on ne peut rien conclure
        if (approach < 2) return true
        return laneCount <= approach + 1
    }

    fun spans(points: List<LatLon>, cumul: DoubleArray, edges: List<Edge>, totalMillis: Long,
              weight: (Edge) -> Double = { 1.0 }): Triple<List<Span>, List<Span>, List<Span>> {
        if (edges.isEmpty() || points.size < 2) return Triple(emptyList(), emptyList(), emptyList())
        val total = cumul.last()
        val sum = edges.sumOf { it.lengthM }.coerceAtLeast(1e-6)
        val scale = total / sum
        val rawTimes = edges.map { e -> rawMillis(e) * weight(e) }
        val tSum = rawTimes.sum()
        val tScale = if (tSum > 0) totalMillis / tSum else 0.0
        fun idxAt(d: Double): Int {
            var lo = 0; var hi = cumul.size - 1
            while (lo < hi) { val mid = (lo + hi + 1) ushr 1; if (cumul[mid] <= d + 1e-6) lo = mid else hi = mid - 1 }
            return lo
        }
        val rc = ArrayList<Span>(); val ms = ArrayList<Span>(); val tm = ArrayList<Span>()
        fun put(list: ArrayList<Span>, a: Int, b: Int, v: String) {
            val prev = list.lastOrNull()
            if (prev != null && prev.value == v && prev.last == a) list[list.size - 1] = prev.copy(last = b) else list += Span(a, b, v)
        }
        val last = points.size - 1
        var d = 0.0
        var a = 0
        var pending = 0L
        for ((k, e) in edges.withIndex()) {
            d += e.lengthM * scale
            val b = (if (k == edges.size - 1) last else idxAt(d)).coerceIn(a, last)
            val t = (rawTimes[k] * tScale).toLong() + pending
            // Arête plus courte que l'écart entre deux points : sa durée passe au tronçon suivant
            if (b == a) { pending = t; continue }
            pending = 0L
            put(rc, a, b, e.roadClass)
            put(ms, a, b, if (e.maxSpeed > 0) e.maxSpeed.toString() else "")
            tm += Span(a, b, t.toString()) // durées : jamais fusionnées, elles s'additionnent
            a = b
        }
        if (pending > 0 && tm.isNotEmpty()) tm[tm.size - 1] = tm.last().let { it.copy(value = ((it.value.toLongOrNull() ?: 0L) + pending).toString()) }
        return Triple(rc, ms, tm)
    }
}

/** Polyligne encodée à 6 décimales (format de Valhalla). */
object Polyline6 {
    fun decode(s: String): List<LatLon> {
        val out = ArrayList<LatLon>(s.length / 4)
        var i = 0; var lat = 0L; var lon = 0L
        while (i < s.length) {
            var shift = 0; var result = 0L; var b: Int
            do { b = s[i++].code - 63; result = result or ((b and 0x1f).toLong() shl shift); shift += 5 } while (b >= 0x20)
            lat += if (result and 1L != 0L) (result shr 1).inv() else (result shr 1)
            shift = 0; result = 0L
            do { b = s[i++].code - 63; result = result or ((b and 0x1f).toLong() shl shift); shift += 5 } while (b >= 0x20)
            lon += if (result and 1L != 0L) (result shr 1).inv() else (result shr 1)
            out += LatLon(lat / 1e6, lon / 1e6)
        }
        return out
    }

    fun encode(points: List<LatLon>): String {
        val sb = StringBuilder()
        var pLat = 0L; var pLon = 0L
        fun enc(v: Long) {
            var x = if (v < 0) (v shl 1).inv() else (v shl 1)
            while (x >= 0x20) { sb.append(((0x20 or (x and 0x1f).toInt()) + 63).toChar()); x = x shr 5 }
            sb.append((x.toInt() + 63).toChar())
        }
        for (p in points) {
            val la = Math.round(p.lat * 1e6); val lo = Math.round(p.lon * 1e6)
            enc(la - pLat); enc(lo - pLon); pLat = la; pLon = lo
        }
        return sb.toString()
    }
}

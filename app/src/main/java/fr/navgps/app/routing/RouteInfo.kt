package fr.navgps.app.routing

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon

/** Part de l'itinéraire sur un type de route. */
@kotlinx.serialization.Serializable
data class RoadShare(val label: String, val meters: Double, val millis: Long, val color: Long)

/** Barrière de péage : [tollMetersBefore] = km à péage parcourus depuis la barrière précédente (ou l'entrée). */
@kotlinx.serialization.Serializable
data class TollStop(val atMeters: Double, val name: String, val location: LatLon, val road: String, val city: String,
                    val tollMetersBefore: Double) {
    fun cost(ratePerKm: Double) = tollMetersBefore / 1000 * ratePerKm
}

/** Radar, station ou aire situé le long de l'itinéraire. */
@kotlinx.serialization.Serializable
data class RoutePoi(val kind: String, val atMeters: Double, val name: String, val location: LatLon,
    /** Services : F carburant, G GPL, E recharge électrique, R restauration, T toilettes, P pique-nique. */
    val services: String = "",
    /** Borne de recharge : « 4 points · 22 kW · Type 2, CCS ». */
    val detail: String = "",
    /** Distance à vol d'oiseau depuis l'itinéraire (stations à proximité). */
    val offsetMeters: Double = 0.0,
    /** Commune la plus proche. */
    val city: String = "",
    /** Adresse la plus proche (« 210 Avenue Jean Chaubet, 31500 Toulouse »), si connue. */
    val address: String = "",
) {
    /** « 210 Avenue Jean Chaubet, 31500 Toulouse » ou, à défaut, la commune. */
    val place: String get() = when {
        address.isNotBlank() && (city.isBlank() || address.contains(city, ignoreCase = true)) -> address
        address.isNotBlank() -> "$address ($city)"
        else -> city
    }
    val hasLpg get() = 'G' in services
    val hasCharging get() = 'E' in services || kind == "charging"
}

@kotlinx.serialization.Serializable
data class RouteInfo(
    val distanceMeters: Double,
    val durationMillis: Long,
    val shares: List<RoadShare>,
    val cameras: List<RoutePoi>,
    val fuel: List<RoutePoi>,
    val areas: List<RoutePoi>,
    /** false : la carte n'a pas encore les données de radars/stations/aires (à compléter). */
    val hasPoiData: Boolean,
    /** Kilomètres sur routes à péage (estimation), null si la carte ne le sait pas encore. */
    val tollMeters: Double? = null,
    val tollBooths: Int = 0,
    /** Barrières de péage sur le trajet, avec les km payants depuis la précédente (pour estimer le prix). */
    val tolls: List<TollStop> = emptyList(),
    /** Bornes de recharge seules (sans station-service à côté) le long du trajet. */
    val charging: List<RoutePoi> = emptyList(),
    /** Stations GPL à proximité (hors itinéraire), seulement s'il n'y en a aucune sur le trajet. */
    val nearbyLpg: List<RoutePoi> = emptyList(),
    /** Bornes de recharge à proximité (hors itinéraire), seulement s'il n'y en a aucune sur le trajet. */
    val nearbyCharging: List<RoutePoi> = emptyList(),
    /** false : la carte ne connaît pas encore le GPL et les bornes (à compléter). */
    val hasEnergyData: Boolean = false,
    /** Arrêts prévus (plein, recharge, pause), comptés dans [durationMillis]. */
    val pauses: List<RoutePause> = emptyList(),
) {
    val pauseMillis: Long get() = pauses.sumOf { it.millis }
    val driveMillis: Long get() = durationMillis - pauseMillis
    /** Stations GPL sur le trajet. */
    val lpgOnRoute: List<RoutePoi> get() = fuel.filter { it.hasLpg } + areas.filter { it.hasLpg }
    /** Recharges sur le trajet : stations équipées, aires équipées et bornes seules. */
    val chargingOnRoute: List<RoutePoi> get() =
        (fuel.filter { it.hasCharging } + areas.filter { it.hasCharging } + charging).sortedBy { it.atMeters }
    /** Prix estimé des péages au tarif moyen [ratePerKm] (€/km), null si inconnu. */
    fun tollCost(ratePerKm: Double): Double? = tollMeters?.let { it / 1000 * ratePerKm }
    /** Part (0..1) des grands axes : autoroutes, voies rapides, nationales et routes principales. */
    val mainShare: Double get() {
        val tot = shares.sumOf { it.meters }.coerceAtLeast(1.0)
        return shares.filter { it.label in MAIN_LABELS }.sumOf { it.meters } / tot
    }
    companion object {
        val MAIN_LABELS = setOf("Autoroutes", "Voies rapides et nationales", "Routes principales")
    }
}

object RouteInfoCalc {
    private data class Cat(val label: String, val color: Long)
    private val MOTORWAY = Cat("Autoroutes", 0xFF2E6BD9)
    private val TRUNK = Cat("Voies rapides et nationales", 0xFF16A34A)
    private val PRIMARY = Cat("Routes principales", 0xFFE8A317)
    private val SECONDARY = Cat("Routes secondaires", 0xFFF2C94C)
    private val COUNTRY = Cat("Routes de campagne", 0xFF9DB0D6)
    private val LOCAL = Cat("Rues et voies locales", 0xFF6B7A99)
    private val CYCLE = Cat("Pistes cyclables", 0xFF10B981)
    private val PATH = Cat("Chemins", 0xFF8D6E63)
    private val ORDER = listOf(MOTORWAY, TRUNK, PRIMARY, SECONDARY, COUNTRY, LOCAL, CYCLE, PATH)

    private fun cat(roadClass: String?): Cat = when (roadClass) {
        "motorway" -> MOTORWAY
        "trunk" -> TRUNK
        "primary" -> PRIMARY
        "secondary" -> SECONDARY
        "tertiary", "unclassified" -> COUNTRY
        "cycleway" -> CYCLE
        "path", "track", "footway", "pedestrian", "steps" -> PATH
        else -> LOCAL
    }

    fun compute(route: Route, lookup: JunctionLookup?, hasPoiData: Boolean = lookup != null,
                cityNear: (LatLon) -> String? = { null }): RouteInfo {
        val c = route.cumulative
        val meters = HashMap<Cat, Double>(); val millis = HashMap<Cat, Long>()
        if (route.times.isNotEmpty()) {
            for (t in route.times) {
                val k = cat(route.spanAt(route.roadClasses, t.first)?.value)
                val f = t.first.coerceIn(0, c.size - 1); val l = t.last.coerceIn(0, c.size - 1)
                meters[k] = (meters[k] ?: 0.0) + (c[l] - c[f])
                millis[k] = (millis[k] ?: 0L) + (t.value.toLongOrNull() ?: 0L)
            }
        } else for (s in route.roadClasses) {
            val k = cat(s.value)
            val d = c[s.last.coerceIn(0, c.size - 1)] - c[s.first.coerceIn(0, c.size - 1)]
            meters[k] = (meters[k] ?: 0.0) + d
            millis[k] = (millis[k] ?: 0L) + (route.driveMillis * d / route.distanceMeters.coerceAtLeast(1.0)).toLong()
        }
        val shares = ORDER.filter { (meters[it] ?: 0.0) > 1.0 }.map { RoadShare(it.label, meters[it]!!, millis[it] ?: 0L, it.color) }
        val tollData = lookup?.takeIf { it.dataVersion >= 3 }
        val tollSamples = tollData?.let { tollSamples(route, it) }
        val booths = along(route, tollData, "toll_booth", 40.0)
        val energyData = lookup?.takeIf { it.dataVersion >= 5 }
        val fuel = along(route, lookup, "fuel", FUEL_OFFSET)
        val areas = (along(route, lookup, "services", 350.0) + along(route, lookup, "rest_area", 200.0)).sortedBy { it.atMeters }
        val charging = along(route, energyData, "charging", CHARGING_OFFSET)
        val anyLpg = (fuel + areas).any { it.hasLpg }
        val anyCharging = charging.isNotEmpty() || (fuel + areas).any { it.hasCharging }
        val nearby = if (energyData != null && (!anyLpg || !anyCharging))
            nearbyStations(route, energyData, lpg = !anyLpg, ev = !anyCharging, cityNear) else emptyList()
        return RouteInfo(
            route.distanceMeters, route.durationMillis, shares,
            cameras = along(route, lookup, "camera", 30.0),
            fuel = fuel,
            areas = areas,
            hasPoiData = hasPoiData,
            tollMeters = tollSamples?.let { it.size * TOLL_STEP },
            tollBooths = booths.size,
            tolls = tollStops(route, booths, tollSamples, cityNear),
            charging = charging,
            nearbyLpg = nearby.filter { it.hasLpg },
            nearbyCharging = nearby.filter { it.hasCharging },
            hasEnergyData = energyData != null,
            pauses = route.pauses,
        )
    }

    private const val FUEL_OFFSET = 120.0
    private const val CHARGING_OFFSET = 150.0
    /** Rayon de recherche autour de l'itinéraire (et des villes traversées) pour le GPL et la recharge. */
    const val NEARBY_RADIUS = 5000.0
    private const val NEARBY_SPACING = 25_000.0
    private const val NEARBY_MAX = 8

    /**
     * Stations GPL et bornes à moins de [NEARBY_RADIUS] de l'itinéraire mais hors de celui-ci :
     * la plus proche de la route par tranche de 25 km, 8 au plus par type, avec la commune la plus proche.
     */
    fun nearbyStations(route: Route, lookup: JunctionLookup, lpg: Boolean, ev: Boolean,
                       cityNear: (LatLon) -> String? = { null }): List<RoutePoi> {
        val pts = route.points; val c = route.cumulative
        if (pts.size < 2) return emptyList()
        val total = c.last(); val step = 2000.0
        val found = HashMap<String, RoutePoi>()
        val kinds = listOfNotNull(if (lpg || ev) "fuel" else null, if (ev) "charging" else null, if (lpg || ev) "services" else null)
        var d = 0.0
        while (d <= total + step / 2) {
            val at = d.coerceAtMost(total)
            val p = Geo.pointAt(pts, c, at)
            for (kind in kinds) for (r in lookup.near(kind, p, NEARBY_RADIUS + step)) {
                val key = "%.5f,%.5f".format(java.util.Locale.ROOT, r.lat, r.lon)
                if (key in found) continue
                val (name, flags, detail) = fields(r.value, kind)
                val wantLpg = lpg && 'G' in flags
                val wantEv = ev && (kind == "charging" || 'E' in flags)
                if (!wantLpg && !wantEv) continue
                val loc = LatLon(r.lat, r.lon)
                val from = floorIndex(c, (at - 15_000).coerceAtLeast(0.0)).coerceIn(0, pts.size - 1)
                val to = (floorIndex(c, (at + 15_000).coerceAtMost(total)) + 1).coerceIn(0, pts.size - 1)
                val proj = Geo.project(loc, pts, c, from, to) ?: continue
                val onRoute = if (kind == "charging") CHARGING_OFFSET else FUEL_OFFSET
                if (proj.offsetMeters <= onRoute || proj.offsetMeters > NEARBY_RADIUS) continue
                // Un seul type par entrée, pour les deux listes : une station GPL + recharge apparaît dans les deux
                found[key] = RoutePoi(kind, proj.alongMeters, name, loc,
                    services = flags.filter { (it == 'G' && wantLpg) || (it == 'E' && wantEv) || it == 'F' },
                    detail = detail, offsetMeters = proj.offsetMeters)
            }
            d += step
        }
        fun pick(list: List<RoutePoi>): List<RoutePoi> = list
            .groupBy { (it.atMeters / NEARBY_SPACING).toInt() }
            .values.map { g -> g.minBy { it.offsetMeters } }
            .sortedBy { it.offsetMeters }.take(NEARBY_MAX).sortedBy { it.atMeters }
        val all = found.values.toList()
        val chosen = (if (lpg) pick(all.filter { it.hasLpg }) else emptyList()) +
            (if (ev) pick(all.filter { it.hasCharging }) else emptyList())
        return chosen.distinct().map { it.copy(city = runCatching { cityNear(it.location) }.getOrNull().orEmpty()) }
    }

    /** « nom|services|détail » ; ancienne station sans barre = « F ». */
    private fun fields(value: String, kind: String): Triple<String, String, String> {
        val p = value.split('|', limit = 3)
        val services = p.getOrNull(1) ?: when (kind) { "fuel" -> "F"; "charging" -> "E"; else -> "" }
        return Triple(p[0], services, p.getOrElse(2) { "" })
    }

    private const val TOLL_STEP = 100.0

    /** Kilomètres à péage (estimation par échantillons de 100 m). */
    fun tollMeters(route: Route, lookup: JunctionLookup): Double = tollSamples(route, lookup).size * TOLL_STEP

    /** Positions (m depuis le départ) des échantillons de 100 m situés sur une route à péage, dans le même sens. */
    fun tollSamples(route: Route, lookup: JunctionLookup): DoubleArray {
        val pts = route.points; val c = route.cumulative
        if (pts.size < 2) return DoubleArray(0)
        val total = c.last(); val step = TOLL_STEP
        val out = ArrayList<Double>()
        var d = step / 2
        while (d < total) {
            val p = Geo.pointAt(pts, c, d)
            val idx = floorIndex(c, d).coerceAtMost(pts.size - 2)
            val br = Geo.bearing(pts[idx], pts[idx + 1])
            val hit = lookup.near("toll", p, 70.0).any { r ->
                if (Geo.distance(p, LatLon(r.lat, r.lon)) > 70.0) return@any false
                val diff = Math.abs(((r.bearing - br) % 360 + 540) % 360 - 180) // 0 = même sens, 180 = opposé
                if (diff in 35.0..145.0) return@any false
                // La route à péage doit être celle de l'itinéraire, pas une route parallèle
                val pr = Geo.project(LatLon(r.lat, r.lon), pts, c, (idx - 20).coerceAtLeast(0), (idx + 20).coerceAtMost(pts.size - 1))
                pr != null && pr.offsetMeters <= 15.0
            }
            if (hit) out += d
            d += step
        }
        return out.toDoubleArray()
    }

    /** Barrières : autoroute (référence de la route à cet endroit), ville proche, km payants depuis la précédente. */
    private fun tollStops(route: Route, booths: List<RoutePoi>, samples: DoubleArray?, cityNear: (LatLon) -> String?): List<TollStop> {
        if (samples == null) return emptyList()
        var prevAt = 0.0
        val stops = booths.map { b ->
            val km = samples.count { it > prevAt && it <= b.atMeters } * TOLL_STEP
            prevAt = b.atMeters
            TollStop(b.atMeters, b.name, b.location, roadRefAt(route, b.atMeters), runCatching { cityNear(b.location) }.getOrNull().orEmpty(), km)
        }.toMutableList()
        // Km payants après la dernière barrière (sortie par une gare hors de l'itinéraire, péage sans barrière…) :
        // payés à cette dernière barrière, pour que la somme des prix par barrière égale le total affiché.
        if (stops.isNotEmpty()) {
            val after = samples.count { it > prevAt } * TOLL_STEP
            if (after > 0) stops[stops.size - 1] = stops.last().let { it.copy(tollMetersBefore = it.tollMetersBefore + after) }
        }
        return stops
    }

    /** Référence de la route (A 61, N 20…) à [at] m du départ, d'après les noms des manœuvres. */
    fun roadRefAt(route: Route, at: Double): String {
        val re = Regex("\\b([AEN])\\s?(\\d{1,4}[a-z]?)\\b")
        val before = route.maneuvers.filter { it.atMeters <= at + 1 }.asReversed()
        for (m in before) re.find(m.streetName)?.let { return "${it.groupValues[1]}${it.groupValues[2]}" }
        return ""
    }

    /** Éléments à moins de [maxOffset] m de l'itinéraire, triés par distance depuis le départ. */
    fun along(route: Route, lookup: JunctionLookup?, kind: String, maxOffset: Double): List<RoutePoi> {
        if (lookup == null || route.points.size < 2) return emptyList()
        val pts = route.points; val c = route.cumulative; val total = c.last()
        val step = 100.0
        val found = HashMap<String, RoutePoi>()
        var d = 0.0
        while (d <= total + step / 2) {
            val at = d.coerceAtMost(total)
            val p = Geo.pointAt(pts, c, at)
            val idx = floorIndex(c, at)
            for (r in lookup.near(kind, p, step + maxOffset)) {
                val key = "%.5f,%.5f".format(java.util.Locale.ROOT, r.lat, r.lon)
                if (key in found) continue
                val loc = LatLon(r.lat, r.lon)
                val proj = Geo.project(loc, pts, c, (idx - 40).coerceAtLeast(0), (idx + 40).coerceAtMost(pts.size - 1)) ?: continue
                if (proj.offsetMeters > maxOffset) continue
                // Autoroute et voie rapide : seules les aires de notre côté (à droite) sont accessibles
                if (kind == "services" || kind == "rest_area" || kind == "fuel" || kind == "toll_booth" || kind == "charging") {
                    val i = proj.segmentIndex.coerceIn(0, pts.size - 2)
                    val rc = route.spanAt(route.roadClasses, i)?.value
                    if ((rc == "motorway" || rc == "trunk") && proj.offsetMeters > 25 && !rightSide(pts[i], pts[i + 1], loc)) continue
                }
                val (name, services, detail) = fields(r.value, kind)
                found[key] = RoutePoi(kind, proj.alongMeters, name, loc, services, detail)
            }
            d += step
        }
        // Deux éléments très proches (même aire des deux côtés, radar double) : on n'en garde qu'un
        val sorted = found.values.sortedBy { it.atMeters }
        val out = ArrayList<RoutePoi>()
        for (p in sorted) if (out.lastOrNull()?.let { p.atMeters - it.atMeters < (if (kind == "camera") 60.0 else 400.0) && it.name == p.name } != true) out += p
        return out
    }

    /** Le point est-il à droite du sens de circulation a -> b ? */
    private fun rightSide(a: LatLon, b: LatLon, p: LatLon): Boolean {
        val k = Math.cos(Math.toRadians(a.lat))
        val cross = (b.lon - a.lon) * k * (p.lat - a.lat) - (b.lat - a.lat) * (p.lon - a.lon) * k
        return cross < 0
    }

    private fun floorIndex(c: DoubleArray, v: Double): Int {
        var lo = 0; var hi = c.size - 1
        while (lo < hi) { val mid = (lo + hi + 1) ushr 1; if (c[mid] <= v) lo = mid else hi = mid - 1 }
        return lo
    }
}

/** Zones de danger (France) : 4 km sur autoroute et voie rapide, 2 km sur route, 300 m en ville. */
object DangerZones {
    /** Zones de danger autour des radars, fusionnées quand elles se chevauchent. */
    fun compute(route: Route, cams: List<RoutePoi>): List<ClosedFloatingPointRange<Double>> {
        val c = route.cumulative
        if (c.isEmpty()) return emptyList()
        val raw = cams.map { cam ->
            var idx = c.indexOfFirst { it > cam.atMeters } - 1
            if (idx < 0) idx = 0
            val rc = route.spanAt(route.roadClasses, idx)?.value
            val lim = route.spanAt(route.maxSpeeds, idx)?.value?.toIntOrNull()
            val len = when {
                rc == "motorway" || rc == "trunk" -> 4_000.0
                lim != null && lim <= 50 -> 300.0
                else -> 2_000.0
            }
            // Le radar n'est pas placé au bord de la zone : on ne peut pas en déduire sa position
            (cam.atMeters - len * 0.6).coerceAtLeast(0.0)..(cam.atMeters + len * 0.4).coerceAtMost(c.last())
        }.sortedBy { it.start }
        val out = ArrayList<ClosedFloatingPointRange<Double>>()
        for (z in raw) {
            val last = out.lastOrNull()
            if (last != null && z.start <= last.endInclusive) out[out.size - 1] = last.start..maxOf(last.endInclusive, z.endInclusive)
            else out += z
        }
        return out
    }
}

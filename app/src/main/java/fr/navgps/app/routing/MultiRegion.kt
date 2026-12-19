package fr.navgps.app.routing

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon

/**
 * Outils des itinéraires qui traversent plusieurs cartes. Avec Valhalla, toutes les cartes d'un même
 * jeu de tuiles forment un seul réseau : il ne reste qu'à nommer les régions traversées et à mettre bout à bout
 * les tronçons calculés dans deux jeux de tuiles différents (France / Espagne…).
 */
class MultiRegionPlanner private constructor() {
    companion object {
        const val MULTI = "multi:"

        /** Régions d'un itinéraire (une seule, ou plusieurs pour un trajet entre cartes). */
        fun regionsOf(regionId: String): List<String> =
            if (regionId.startsWith(MULTI)) regionId.removePrefix(MULTI).split(',').filter { it.isNotEmpty() } else listOf(regionId)

        /** Tronçons mis bout à bout (le point commun n'est gardé qu'une fois). */
        fun concat(legs: List<Route>, announceVia: Boolean = false): Route {
            if (legs.size == 1) return legs[0]
            val pts = ArrayList<LatLon>()
            val man = ArrayList<Maneuver>()
            val rc = ArrayList<Span>(); val ms = ArrayList<Span>(); val tm = ArrayList<Span>()
            val sig = ArrayList<Double>(); val ln = ArrayList<Span>()
            var dist = 0.0; var time = 0L
            for ((k, r) in legs.withIndex()) {
                val shift = if (k == 0) 0 else pts.size - 1
                if (k == 0) pts += r.points else pts += r.points.drop(1)
                fun sh(s: List<Span>, to: MutableList<Span>) = s.forEach { to += it.copy(first = it.first + shift, last = it.last + shift) }
                sh(r.roadClasses, rc); sh(r.maxSpeeds, ms); sh(r.times, tm); sh(r.laneCounts, ln)
                r.signals.forEach { sig += it + dist }
                for (m in r.maneuvers) {
                    if (k > 0 && m.type == ManeuverType.DEPART) continue
                    if (k < legs.size - 1 && m.type == ManeuverType.ARRIVE) {
                        if (announceVia) man += m.copy(type = ManeuverType.VIA, atMeters = m.atMeters + dist)
                        continue
                    }
                    man += m.copy(atMeters = m.atMeters + dist, endMeters = m.endMeters?.plus(dist))
                }
                dist += r.distanceMeters; time += r.durationMillis
            }
            val ids = legs.flatMap { regionsOf(it.regionId) }.distinct()
            return Route(legs[0].mode, pts, Geo.cumulative(pts), dist, time, man,
                MULTI + ids.joinToString(","), roadClasses = rc, maxSpeeds = ms, times = tm, mainRoads = legs.all { it.mainRoads }, signals = sig, laneCounts = ln)
        }
    }
}

/** Données de carrefours de plusieurs cartes à la fois (itinéraire entre cartes). */
class CompositeJunctions(private val parts: List<JunctionLookup>) : JunctionLookup {
    override fun near(kind: String, p: LatLon, radiusM: Double): List<JunctionRec> = parts.flatMap { it.near(kind, p, radiusM) }
        .distinctBy { "${it.kind}|${"%.6f".format(java.util.Locale.ROOT, it.lat)}|${"%.6f".format(java.util.Locale.ROOT, it.lon)}" }
    override val dataVersion: Int get() = parts.minOfOrNull { it.dataVersion } ?: 0
}

/** Cartes à télécharger pour un trajet (estimation à vol d'oiseau, un point tous les 3 km). */
object MissingMaps {
    fun along(from: LatLon, to: LatLon, regionsAt: (LatLon) -> List<String>, installed: Set<String>): List<String> {
        val d = Geo.distance(from, to)
        val n = (d / 3_000).toInt().coerceIn(1, 2_000)
        val out = LinkedHashSet<String>()
        for (i in 0..n) {
            val f = i.toDouble() / n
            val p = LatLon(from.lat + (to.lat - from.lat) * f, from.lon + (to.lon - from.lon) * f)
            val rs = regionsAt(p)
            if (rs.isEmpty() || rs.any { it in installed }) continue
            out += rs.first()
        }
        return out.toList()
    }
}

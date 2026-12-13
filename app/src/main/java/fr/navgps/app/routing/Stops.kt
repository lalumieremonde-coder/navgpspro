package fr.navgps.app.routing

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import java.text.Normalizer

/**
 * Étape d'un trajet.
 * [cityOnly] : seule une ville est donnée → il suffit que l'itinéraire passe par la ville ou à côté
 * (une sortie d'autoroute vers cette ville suffit) ; on ne va pas au centre-ville.
 * Sinon (adresse, lieu précis) : l'itinéraire passe exactement par ce point.
 */
data class Waypoint(val name: String, val location: LatLon, val cityOnly: Boolean, val radiusMeters: Double = DEFAULT_RADIUS,
                    /** false : point technique (retour vers l'itinéraire), jamais annoncé. */
                    val announce: Boolean = true) {
    companion object {
        const val DEFAULT_RADIUS = 6_000.0
        /** Rayon « on passe par la ville » selon sa taille (détail de la recherche : « Ville », « Village »). */
        fun radiusFor(detail: String): Double = when {
            detail.contains("Ville") -> 7_000.0
            detail.contains("Village") -> 2_500.0
            else -> 1_500.0
        }
    }
}

object StopPlanner {
    /** Distance minimale (m) entre l'itinéraire et un point. */
    fun distanceTo(route: Route, p: LatLon): Double =
        if (route.points.size < 2) Double.MAX_VALUE else Geo.project(p, route.points, route.cumulative)?.offsetMeters ?: Double.MAX_VALUE

    /**
     * L'itinéraire passe-t-il par cette ville ? Oui s'il passe à moins du rayon de son centre,
     * ou s'il longe une sortie dont le panneau indique la ville (à moins de 25 km).
     */
    fun passesBy(route: Route, w: Waypoint, lookup: JunctionLookup?): Boolean {
        if (distanceTo(route, w.location) <= w.radiusMeters) return true
        if (lookup == null || route.points.size < 2) return false
        val name = norm(w.name)
        if (name.length < 3) return false
        // Le nom entier, entre séparateurs : « Albi » ne reconnaît pas « Albias »
        val re = Regex("(^|[ ,;])" + Regex.escape(name) + "($|[ ,;])")
        val pts = route.points; val c = route.cumulative
        var d = 0.0
        while (d <= c.last()) {
            val p = Geo.pointAt(pts, c, d)
            if (Geo.distance(p, w.location) <= 25_000) {
                val hit = lookup.near("dest", p, 75.0).any { r -> re.containsMatchIn(norm(r.value)) }
                if (hit) return true
            }
            d += 100.0
        }
        return false
    }

    /**
     * Itinéraire avec étapes : les adresses sont des points de passage ; une ville n'en devient un
     * que si le trajet ne passe pas déjà par elle, et alors sur une route principale proche de la ville.
     * [via] calcule un itinéraire par une suite de points ; [snapCity] trouve ce point de passage.
     */
    fun plan(
        from: LatLon, to: LatLon, stops: List<Waypoint>,
        via: (List<LatLon>) -> Route?,
        snapCity: (Waypoint) -> LatLon?,
        lookup: (Route) -> JunctionLookup?,
    ): Route? {
        val fixed = HashMap<Int, LatLon>()
        stops.forEachIndexed { i, w -> if (!w.cityOnly) fixed[i] = w.location }
        var best: Route? = null
        repeat(stops.size + 1) {
            val pts = listOf(from) + stops.indices.filter { it in fixed }.map { fixed[it]!! } + listOf(to)
            val r = via(pts) ?: return best
            best = r
            val lk = lookup(r)
            val missing = stops.indices.filter { i -> i !in fixed && !passesBy(r, stops[i], lk) }
            if (missing.isEmpty()) return keepAnnounced(r, stops, fixed)
            // Une ville à la fois, la première manquante : ajouter les autres d'un coup ferait des détours inutiles
            val i = missing.first()
            fixed[i] = snapCity(stops[i]) ?: stops[i].location
        }
        return best?.let { keepAnnounced(it, stops, fixed) }
    }

    /** « Vous atteignez votre étape » seulement pour les adresses ; les villes traversées restent silencieuses. */
    private fun keepAnnounced(r: Route, stops: List<Waypoint>, fixed: Map<Int, LatLon>): Route {
        val hard = stops.filter { !it.cityOnly && it.announce }.map { it.location }
        val man = r.maneuvers.filter { m -> m.type != ManeuverType.VIA || hard.any { Geo.distance(it, m.location) < 400 } }
        return if (man.size == r.maneuvers.size) r else r.copy(maneuvers = man)
    }

    private fun norm(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[^a-z0-9,;]+"), " ").trim()
}

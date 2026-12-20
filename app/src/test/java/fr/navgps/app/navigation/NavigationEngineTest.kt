package fr.navgps.app.navigation

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import fr.navgps.app.routing.Maneuver
import fr.navgps.app.routing.ManeuverType
import fr.navgps.app.routing.Route
import fr.navgps.app.routing.TravelMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationEngineTest {

    private fun route(pts: List<LatLon>): Route {
        val c = Geo.cumulative(pts)
        val total = c.lastOrNull() ?: 0.0
        val m = if (pts.isEmpty()) emptyList() else listOf(
            Maneuver(ManeuverType.DEPART, "Rue A", "Départ", 0.0, pts.first(), 0),
            Maneuver(ManeuverType.ARRIVE, "", "Arrivée", total, pts.last(), 0),
        )
        return Route(TravelMode.CAR, pts, c, total, (total / 13.9 * 1000).toLong(), m, "test")
    }

    private fun fix(p: LatLon, b: Float = 0f) = Fix(p, b, 14f, 4f, System.currentTimeMillis())

    /** Plantage 0.4.0 : itinéraire réduit à un point (départ ≈ arrivée, ou recalcul près de l'arrivée). */
    @Test fun degenerateRoutesDoNotCrash() {
        val p = LatLon(43.6, 1.44)
        for (r in listOf(route(listOf(p)), route(emptyList()))) {
            val ev = ArrayList<NavEvent>()
            val e = NavigationEngine(r)
            val out = e.update(fix(p)) { ev += it }
            assertTrue(out.arrived)
            assertTrue(ev.any { it is NavEvent.Arrived })
        }
    }

    /** Épingle à cheveux parcourue vite (×20) : en simulation, jamais de recalcul. */
    @Test fun simulationNeverReroutes() {
        val pts = ArrayList<LatLon>()
        for (i in 0..50) pts += LatLon(43.6 + i * 0.0001, 1.44)          // ~560 m vers le nord
        for (i in 50 downTo 0) pts += LatLon(43.6 + i * 0.0001, 1.44012) // retour à ~10 m à l'est
        val r = route(pts)
        val total = r.cumulative.last()
        for (simulated in listOf(true, false)) {
            val e = NavigationEngine(r).also { it.simulated = simulated }
            var reroutes = 0
            var d = 0.0
            while (d <= total) {
                val p = Geo.pointAt(r.points, r.cumulative, d)
                val b = Geo.bearing(Geo.pointAt(r.points, r.cumulative, d - 4), Geo.pointAt(r.points, r.cumulative, d + 8))
                e.update(fix(p, b.toFloat())) { if (it is NavEvent.RerouteNeeded) reroutes++ }
                d += 55.0
            }
            println("simulated=$simulated reroutes=$reroutes")
            if (simulated) assertEquals(0, reroutes)
        }
    }

    /** Reculer / avancer / recommencer : aucune exception, progression cohérente. */
    @Test fun seekBackAndForth() {
        val pts = (0..200).map { LatLon(43.6 + it * 0.0002, 1.44 + (it % 7) * 0.00005) }
        val r = route(pts)
        val e = NavigationEngine(r).also { it.simulated = true }
        val total = r.cumulative.last()
        for (target in listOf(total * 0.5, total * 0.1, total, 0.0, total * 0.9, total * 2, -50.0)) {
            val d = target.coerceIn(0.0, total)
            e.seekTo(d)
            val out = e.update(fix(Geo.pointAt(r.points, r.cumulative, d))) {}
            assertEquals(d, out.alongMeters, 5.0)
        }
    }

    /**
     * Cause probable du plantage 0.4.0 : un itinéraire qui fait demi-tour et repasse sur la même rue
     * (fréquent au départ). Au retour, la position se projette sur l'aller (sens opposé) :
     * le moteur croyait à un demi-tour et demandait un recalcul pendant la simulation. La route
     * remplacée ne correspondait plus à la simulation, jusqu'à un recalcul depuis l'arrivée
     * (route réduite à un point) puis NullPointerException.
     */
    @Test fun uTurnRouteDoesNotRerouteInSimulation() {
        val out = (0..30).map { LatLon(43.6 + it * 0.0002, 1.44) }
        val pts = out + out.reversed().drop(1) + (1..30).map { LatLon(43.6, 1.44 + it * 0.0003) }
        val r = route(pts)
        val total = r.cumulative.last()
        fun run(simulated: Boolean): Int {
            val e = NavigationEngine(r).also { it.simulated = simulated }
            var reroutes = 0; var d = 0.0
            while (d <= total) {
                val p = Geo.pointAt(r.points, r.cumulative, d)
                val b = Geo.bearing(p, Geo.pointAt(r.points, r.cumulative, d + 8))
                e.update(fix(p, b.toFloat()).copy(timeMillis = (d * 100).toLong())) { if (it is NavEvent.RerouteNeeded) reroutes++ }
                d += 2.78 * 5
            }
            return reroutes
        }
        println("guidage=${run(false)} simulation=${run(true)}")
        assertEquals(0, run(true))
        assertEquals(0, run(false)) // en guidage réel non plus : le cap départage l'aller du retour
    }

    /**
     * Carte « figée » : un point GPS bruité tombe plus près du retour d'une épingle à cheveux ; le suivi ne doit pas
     * sauter en avant et rester bloqué là-bas (la voiture affichée ne bougeait plus pendant des minutes).
     */
    @Test fun noisyFixDoesNotJumpAhead() {
        val pts = ArrayList<LatLon>()
        for (i in 0..50) pts += LatLon(43.6 + i * 0.0001, 1.44)
        for (i in 50 downTo 0) pts += LatLon(43.6 + i * 0.0001, 1.44012)
        val r = route(pts)
        val e = NavigationEngine(r)
        var t = 1_000_000L
        var d = 0.0
        var worst = 0.0
        while (d < 450) {
            var p = Geo.pointAt(r.points, r.cumulative, d)
            // un point sur 4 décalé de 7 m vers le retour (bruit GPS)
            if ((d / 14).toInt() % 4 == 2) p = LatLon(p.lat, p.lon + 0.000088)
            val out = e.update(Fix(p, null, 14f, 8f, t)) { }
            worst = maxOf(worst, kotlin.math.abs(out.alongMeters - d))
            t += 1000; d += 14.0
        }
        println("écart max du suivi : ${worst.toInt()} m")
        assertTrue("suivi parti à ${worst.toInt()} m", worst < 60)
    }

    /**
     * Gérald 1.8 : en entrant dans un rond-point, on entendait déjà la sortie du rond-point SUIVANT.
     * Deux ronds-points à 500 m l'un de l'autre, à 40 km/h : rien sur le second tant qu'on tourne dans le premier
     * ni pendant les 80 m qui suivent sa sortie ; puis l'annonce à 300 m et la consigne immédiate.
     */
    @Test fun nextRoundaboutNotAnnouncedTooEarly() {
        val pts = (0..150).map { LatLon(43.6 + it * 0.0001, 1.44) } // ~1,67 km tout droit vers le nord
        val c = Geo.cumulative(pts)
        val total = c.last()
        val m = listOf(
            Maneuver(ManeuverType.DEPART, "Rue A", "Départ", 0.0, pts.first()),
            Maneuver(ManeuverType.ROUNDABOUT, "Rue B", "", 400.0, Geo.pointAt(pts, c, 400.0), exitNumber = 2, turnAngle = 0, endMeters = 460.0),
            Maneuver(ManeuverType.ROUNDABOUT, "Rue C", "", 960.0, Geo.pointAt(pts, c, 960.0), exitNumber = 3, turnAngle = 90, endMeters = 1010.0),
            Maneuver(ManeuverType.ARRIVE, "", "Arrivée", total, pts.last()),
        )
        val r = Route(TravelMode.CAR, pts, c, total, (total / 11.0 * 1000).toLong(), m, "test")
        val e = NavigationEngine(r).also { it.simulated = true; it.longStretchVoice = false }
        val said = ArrayList<Pair<Double, String>>()
        var d = 0.0; var t = 1_000_000L
        while (d < total) {
            e.update(Fix(Geo.pointAt(pts, c, d), 0f, 11f, 4f, t)) { ev -> if (ev is NavEvent.Speak) said += d to ev.text }
            d += 11.0; t += 1000
        }
        said.forEach { println("%.0f m : %s".format(it.first, it.second)) }
        val second = said.filter { it.second.contains("troisième sortie") }
        assertTrue("second rond-point annoncé", second.isNotEmpty())
        assertTrue("trop tôt : ${second.first()}", second.all { it.first >= 460.0 + 80.0 })
        assertTrue("annonce à 300 m attendue", second.any { it.first in 640.0..700.0 })
        assertTrue("consigne immédiate attendue", second.any { it.first >= 880.0 })
    }

    /**
     * Gérald 1.9.3 : plus de 40 recalculs de suite. Nouvel itinéraire qui part d'une route voisine (chemin, voie que
     * le calcul n'emprunte pas) : pas de recalcul tant qu'on s'en rapproche.
     */
    @Test fun noRerouteWhileJoiningNewRoute() {
        // Itinéraire est-ouest ; on roule vers le nord depuis 200 m au sud pour le rejoindre
        val r = route((0..20).map { LatLon(43.6, 1.40 + it * 0.002) })
        val eng = NavigationEngine(r)
        eng.update(fix(LatLon(43.6, 1.40), 90f)) {}
        eng.replaceRoute(r)
        var reroutes = 0
        var t = System.currentTimeMillis()
        for (i in 0..18) {
            val p = LatLon(43.6 - 0.0018 + i * 0.0001, 1.41)
            eng.update(Fix(p, 0f, 10f, 5f, t)) { if (it is NavEvent.RerouteNeeded) reroutes++ }
            t += 1000
        }
        assertEquals(0, reroutes)
    }

    /** On ne retrouve jamais l'itinéraire : les recalculs s'espacent (au plus un par minute), jamais en boucle toutes les 4 s. */
    @Test fun reroutesBackOffWhenRouteNeverJoined() {
        val r = route((0..20).map { LatLon(43.6, 1.40 + it * 0.002) })
        val eng = NavigationEngine(r)
        var reroutes = 0
        var t = System.currentTimeMillis()
        // 10 minutes à 15 m/s vers le sud, en s'éloignant ; chaque recalcul redonne le même itinéraire
        for (i in 0 until 600) {
            val p = LatLon(43.599 - i * 15.0 / 111_000, 1.41)
            eng.update(Fix(p, 180f, 15f, 5f, t)) { if (it is NavEvent.RerouteNeeded) { reroutes++; eng.replaceRoute(r) } }
            t += 1000
        }
        assertTrue("recalculs : $reroutes", reroutes in 2..15)
    }
}

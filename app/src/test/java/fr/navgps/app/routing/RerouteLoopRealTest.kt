package fr.navgps.app.routing

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import fr.navgps.app.navigation.Fix
import fr.navgps.app.navigation.InstructionPhrases
import fr.navgps.app.navigation.NavEvent
import fr.navgps.app.navigation.NavigationEngine
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Gérald 1.9.2 : Fréjairolles → Réquista, itinéraire par la D 121, mais il part dans l'autre sens (vers Albi).
 * Le GPS répétait « nouvel itinéraire » toutes les 8 s sans jamais suivre sa direction : sans cap, Valhalla
 * faisait partir chaque nouvel itinéraire par un demi-tour sur place, aussitôt refusé par le guidage.
 */
class RerouteLoopRealTest {
    private val start = LatLon(43.8806, 2.2304)
    private val dest = LatLon(44.0335, 2.5370)
    private val albi = LatLon(43.9277, 2.1480)

    private fun router(): OfflineRouter? {
        val tiles = File("/tmp/oc/tiles")
        if (!(PyValhalla.available() && File(tiles.parentFile, "build.json").exists())) return null
        return OfflineRouter { d -> PyValhalla.Engine(d) }.apply {
            locator = { "occitanie" }; datasetOfRegion = { "oc" }; openDataset("oc", tiles)
        }
    }

    /** Roule vers Albi (sens opposé à l'itinéraire) sur 6 km ; renvoie le nombre de recalculs et le dernier itinéraire. */
    private fun drive(router: OfflineRouter, useHeading: Boolean): Pair<Int, Route> {
        val first = (router.route(start, dest, TravelMode.CAR, mainRoads = true) as RouteResult.Success).route
        val path = (router.route(start, albi, TravelMode.CAR, mainRoads = true) as RouteResult.Success).route
        val eng = NavigationEngine(first, InstructionPhrases())
        var reroutes = 0
        var t = 1_000_000L
        var d = 0.0
        while (d < 6_000) {
            val p = Geo.pointAt(path.points, path.cumulative, d)
            val q = Geo.pointAt(path.points, path.cumulative, d + 15)
            val fix = Fix(p, Geo.bearing(p, q).toFloat(), 13f, 5f, t)
            eng.update(fix) { ev ->
                if (ev is NavEvent.RerouteNeeded) {
                    reroutes++
                    val r = router.route(ev.from, dest, TravelMode.CAR, mainRoads = true, heading = if (useHeading) ev.bearing else null)
                    (r as? RouteResult.Success)?.route?.let { eng.replaceRoute(it) }
                }
            }
            d += 13.0; t += 1000
        }
        return reroutes to eng.route
    }

    @Test fun rerouteFollowsDrivingDirection() {
        val router = router(); assumeTrue(router != null)
        val (withHeading, last) = drive(router!!, true)
        val (without, _) = drive(router, false)
        println("recalculs sur 6 km : avec cap $withHeading, sans cap $without")
        last.maneuvers.take(6).forEach { println("%7.0f %s".format(it.atMeters, it.text)) }
        assertTrue("trop de recalculs avec le cap : $withHeading", withHeading <= 4)
        assertTrue("le cas de Gérald doit boucler sans cap", without > withHeading)
        // Le dernier itinéraire continue dans le sens de la marche (vers Albi, nord-ouest), sans demi-tour au départ
        val b = Geo.bearing(last.points.first(), Geo.pointAt(last.points, last.cumulative, 60.0))
        assertTrue("départ à $b°", kotlin.math.abs(Geo.angleDiff(b, 315.0)) < 90)
    }

    /** 1.10 réorientation : « continuer dans ma direction » ne doit pas renvoyer par la route que l'on vient de parcourir. */
    @Test fun onwardRouteDoesNotTurnBack() {
        val router = router(); assumeTrue(router != null)
        val path = (router!!.route(start, albi, TravelMode.CAR, mainRoads = true) as RouteResult.Success).route
        val here = Geo.pointAt(path.points, path.cumulative, 2_000.0)
        val heading = Geo.bearing(here, Geo.pointAt(path.points, path.cumulative, 2_030.0))
        val behind = Geo.pointAt(path.points, path.cumulative, 1_000.0)
        val onward = (router.routeOnward(here, heading, dest, TravelMode.CAR, mainRoads = true) as RouteResult.Success).route
        val normal = (router.route(here, dest, TravelMode.CAR, mainRoads = true, heading = heading) as RouteResult.Success).route
        fun passesBehind(r: Route) = r.points.any { Geo.distance(it, behind) < 40 }
        println("normal %.1f km (repasse derrière : %s), dans ma direction %.1f km (repasse : %s)".format(
            normal.distanceMeters / 1000, passesBehind(normal), onward.distanceMeters / 1000, passesBehind(onward)))
        assertTrue("l'itinéraire « dans ma direction » repasse par la route parcourue", !passesBehind(onward))
        val b = Geo.bearing(onward.points.first(), Geo.pointAt(onward.points, onward.cumulative, 60.0))
        assertTrue("départ à $b°", kotlin.math.abs(Geo.angleDiff(b, heading)) < 90)
    }

    @Test fun behindPolygonIsBehind() {
        val p = LatLon(43.9, 2.2)
        val ring = OfflineRouter { error("pas de moteur") }.behindPolygon(p, 0.0)
        assertTrue(ring.size == 5 && ring.first() == ring.last())
        // cap nord : le rectangle est au sud
        assertTrue(ring.dropLast(1).all { it.lat < p.lat })
        val far = ring.maxOf { Geo.distance(it, p) }
        assertTrue("$far", far in 1_400.0..1_600.0)
    }
}

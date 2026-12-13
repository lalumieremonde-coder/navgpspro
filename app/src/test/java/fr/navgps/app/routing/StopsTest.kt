package fr.navgps.app.routing

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StopsTest {
    /** « Itinéraire » en ligne brisée par les points demandés, avec une étape annoncée à chaque point intermédiaire. */
    private fun via(pts: List<LatLon>): Route {
        val line = ArrayList<LatLon>()
        for ((a, b) in pts.zipWithNext()) for (k in 0 until 50) line += Geo.interpolate(a, b, k / 50.0)
        line += pts.last()
        val c = Geo.cumulative(line)
        val man = ArrayList<Maneuver>()
        man += Maneuver(ManeuverType.DEPART, "", "", 0.0, pts.first())
        pts.drop(1).dropLast(1).forEach { p -> man += Maneuver(ManeuverType.VIA, "", "", Geo.project(p, line, c)!!.alongMeters, p) }
        man += Maneuver(ManeuverType.ARRIVE, "", "", c.last(), pts.last())
        return Route(TravelMode.CAR, line, c, c.last(), 1000, man, "t")
    }

    private val from = LatLon(44.0, 2.0)
    private val to = LatLon(45.0, 2.0)

    @Test fun cityNearRouteNeedsNoDetour() {
        var calls = 0; var snaps = 0
        val city = Waypoint("Rodez", LatLon(44.5, 2.05), cityOnly = true, radiusMeters = 7_000.0) // à 4 km de la route
        val r = StopPlanner.plan(from, to, listOf(city), { calls++; via(it) }, { snaps++; null }, { null })!!
        assertEquals(1, calls); assertEquals(0, snaps)
        assertEquals(0, r.maneuvers.count { it.type == ManeuverType.VIA })
    }

    @Test fun farCityAddsSilentPassage() {
        val city = Waypoint("Millau", LatLon(44.5, 2.6), cityOnly = true, radiusMeters = 7_000.0) // à 48 km
        val snapped = LatLon(44.5, 2.55)
        val r = StopPlanner.plan(from, to, listOf(city), ::via, { snapped }, { null })!!
        assertTrue(StopPlanner.distanceTo(r, snapped) < 50)
        // Une ville traversée n'est pas annoncée comme « étape atteinte »
        assertEquals(0, r.maneuvers.count { it.type == ManeuverType.VIA })
    }

    @Test fun motorwayExitToCityIsEnough() {
        // Ville à 12 km de la route, mais une sortie indique « Millau » sur le trajet
        val city = Waypoint("Millau", LatLon(44.5, 2.15), cityOnly = true, radiusMeters = 7_000.0)
        val sign = LatLon(44.45, 2.0)
        val lookup = JunctionLookup { kind, p, rad ->
            if (kind == "dest" && Geo.distance(p, sign) <= rad + 1) listOf(JunctionRec("dest", sign.lat, sign.lon, 90.0, "A75 · Millau, Saint-Affrique")) else emptyList()
        }
        var snaps = 0
        StopPlanner.plan(from, to, listOf(city), ::via, { snaps++; null }, { lookup })!!
        assertEquals(0, snaps)
    }

    @Test fun addressIsAnnouncedStop() {
        val addr = Waypoint("12 rue Victor Hugo", LatLon(44.5, 2.3), cityOnly = false)
        val r = StopPlanner.plan(from, to, listOf(addr), ::via, { null }, { null })!!
        assertEquals(1, r.maneuvers.count { it.type == ManeuverType.VIA })
    }
}

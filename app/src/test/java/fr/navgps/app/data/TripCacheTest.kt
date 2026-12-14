package fr.navgps.app.data

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import fr.navgps.app.navigation.Fix
import fr.navgps.app.navigation.NavigationEngine
import fr.navgps.app.routing.Maneuver
import fr.navgps.app.routing.ManeuverType
import fr.navgps.app.routing.Route
import fr.navgps.app.routing.RouteInfo
import fr.navgps.app.routing.RoutePause
import fr.navgps.app.routing.Span
import fr.navgps.app.routing.TravelMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class TripCacheTest {
    private fun route(): Route {
        val pts = (0..200).map { LatLon(43.6 + it * 0.001, 1.44) } // ~22 km vers le nord
        val c = Geo.cumulative(pts)
        val drive = (c.last() / 25.0 * 1000).toLong()
        val pauses = listOf(RoutePause(5_000.0, 10 * 60_000L, "Plein de carburant"), RoutePause(15_000.0, 25 * 60_000L, "Pause"))
        return Route(TravelMode.CAR, pts, c, c.last(), drive + pauses.sumOf { it.millis },
            listOf(Maneuver(ManeuverType.DEPART, "A61", "Départ", 0.0, pts.first(), exitRef = "19"),
                Maneuver(ManeuverType.ARRIVE, "", "Arrivée", c.last(), pts.last())),
            "valhalla", roadClasses = listOf(Span(0, 200, "motorway")), label = "Le plus rapide", pauses = pauses)
    }

    /** Un trajet favori est relu à l'identique : itinéraires, variantes, infos et arrêts. */
    @Test fun roundTrip() {
        val dir = Files.createTempDirectory("trajets").toFile()
        val r = route()
        val info = RouteInfo(r.distanceMeters, r.durationMillis, emptyList(), emptyList(), emptyList(), emptyList(), true,
            tollMeters = 12_000.0, pauses = r.pauses)
        TripCache.save(dir, "fav1", CachedTrip(start = r.points.first(), routes = mapOf("CAR" to r), routeInfos = mapOf("CAR" to info),
            carOptions = listOf(r, r.copy(label = "Grands axes")), optionInfos = listOf(info, null)))
        val back = TripCache.load(dir, "fav1")
        assertNotNull(back)
        val r2 = back!!.routes["CAR"]!!
        assertEquals(r.points, r2.points)
        assertTrue(r.cumulative.contentEquals(r2.cumulative))
        assertEquals(r.durationMillis, r2.durationMillis)
        assertEquals(r.pauses, r2.pauses)
        assertEquals("19", r2.maneuvers.first().exitRef)
        assertEquals(2, back.carOptions.size)
        assertEquals(null, back.optionInfos[1])
        assertEquals(35 * 60_000L, back.routeInfos["CAR"]!!.pauseMillis)
        TripCache.delete(dir, "fav1")
        assertEquals(null, TripCache.load(dir, "fav1"))
    }

    /** En navigation, les arrêts pas encore faits comptent dans le temps restant ; ceux passés non. */
    @Test fun remainingTimeCountsPendingPauses() {
        val r = route()
        val e = NavigationEngine(r).also { it.simulated = true }
        fun at(m: Double) = e.update(Fix(Geo.pointAt(r.points, r.cumulative, m), 0f, 25f, 4f, System.currentTimeMillis())) {}.remainingMillis
        val start = at(10.0)
        assertTrue(kotlin.math.abs(start - r.durationMillis) < 5_000)
        val mid = at(10_000.0)   // plein fait, pause encore à venir
        val driveLeft = r.driveMillis * (r.distanceMeters - 10_000.0) / r.distanceMeters
        assertEquals(driveLeft + 25 * 60_000.0, mid.toDouble(), 5_000.0)
        val late = at(20_000.0)  // les deux arrêts sont faits
        assertTrue(late < 5 * 60_000L)
    }
}

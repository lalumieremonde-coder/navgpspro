package fr.navgps.app.data

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import fr.navgps.app.routing.Route
import fr.navgps.app.routing.TravelMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackAnalysisTest {
    // Itinéraire droit vers l'est, ~40 km, un point tous les ~40 m
    private val pts = (0..1000).map { LatLon(44.0, 2.0 + it * 0.0005) }
    private val cum = Geo.cumulative(pts)
    private val route = Route(TravelMode.CAR, pts, cum, cum.last(), 1_800_000L, emptyList(), "test")

    private fun track(line: List<LatLon>) = TripTrack(startedAt = 1L, planned = route,
        points = line.mapIndexed { i, p -> TrackPoint(p.lat, p.lon, i * 2000L, 20f, 90f) })

    @Test fun followedRouteHasNoDeviation() {
        // Bruit GPS de ±20 m : pas une sortie
        val line = pts.mapIndexed { i, p -> LatLon(p.lat + (if (i % 2 == 0) 0.00018 else -0.00018), p.lon) }
        val r = TrackAnalysis.analyse(track(line))
        assertTrue(r.deviations.isEmpty())
        assertTrue(r.onRouteShare!! > 0.99)
    }

    @Test fun detourIsReported() {
        // Détour de 300 m au nord entre les points 300 et 360 (≈ 2,4 km), puis retour sur l'itinéraire
        val line = pts.mapIndexed { i, p -> if (i in 300..360) LatLon(p.lat + 0.0027, p.lon) else p }
        val r = TrackAnalysis.analyse(track(line))
        assertEquals(1, r.deviations.size)
        val d = r.deviations[0]
        println("sortie au km %.1f, rejoint au km %.1f, %.0f m roulés, écart %.0f m".format(d.leftAtMeters / 1000, d.rejoinedAtMeters!! / 1000, d.drivenMeters, d.maxGapMeters))
        assertEquals(300 * 40.0, d.leftAtMeters, 200.0)
        assertEquals(361 * 40.0, d.rejoinedAtMeters!!, 200.0)
        assertEquals(300.0, d.maxGapMeters, 20.0)
        assertTrue(d.drivenMeters in 2_400.0..3_400.0)
        assertTrue(r.realMeters > route.distanceMeters)
    }

    @Test fun neverRejoined() {
        val line = pts.take(500) + (1..200).map { LatLon(44.0 + it * 0.0004, 2.25) }
        val r = TrackAnalysis.analyse(track(line))
        assertEquals(1, r.deviations.size)
        assertNull(r.deviations[0].rejoinedAtMeters)
    }
}

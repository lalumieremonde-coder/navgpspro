package fr.navgps.app.data

import fr.navgps.app.core.LatLon
import fr.navgps.app.routing.OfflineRouter
import fr.navgps.app.routing.PyValhalla
import fr.navgps.app.routing.RouteResult
import fr.navgps.app.routing.TravelMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TripTracksTest {
    @Test fun saveAndLoadWithRealRoute() {
        val tiles = File("/tmp/oc/tiles")
        assumeTrue(PyValhalla.available() && File(tiles.parentFile, "build.json").exists())
        val router = OfflineRouter { d -> PyValhalla.Engine(d) }.apply { locator = { "occitanie" }; datasetOfRegion = { "oc" }; openDataset("oc", tiles) }
        val route = (router.route(LatLon(43.9277, 2.1480), LatLon(44.35, 2.57), TravelMode.CAR) as RouteResult.Success).route
        val pts = route.points.mapIndexed { i, p -> TrackPoint(p.lat, p.lon, 1_000_000L + i * 1000L, 20f, if (i % 2 == 0) -1f else 90f) }
        val dir = Files.createTempDirectory("traces").toFile()
        val tt = TripTracks(dir)
        tt.save(TripTrack(startedAt = 1234L, destination = route.points.last(), destinationName = "Rodez", planned = route, points = pts, reroutes = listOf(5L)))
        assertEquals(true, tt.exists(1234L))
        val back = tt.load(1234L)
        assertNotNull(back)
        assertEquals(pts.size, back!!.points.size)
        assertEquals(route.maneuvers.size, back.planned!!.maneuvers.size)
        println("fichier ${File(dir, "1234.json.gz").length() / 1024} Ko, ${pts.size} points")
    }
}

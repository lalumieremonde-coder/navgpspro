package fr.navgps.app.routing

import fr.navgps.app.core.LatLon
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager

/** Ramonville, avenue Latécoère → rue de Salas (retour terrain) : voies, rond-point, distances. */
class SalasRealTest {
    @Test fun salas() {
        val tiles = File("/tmp/oc/tiles"); val jdb = File("/tmp/occ/j.db")
        assumeTrue(PyValhalla.available() && File(tiles.parentFile, "build.json").exists() && jdb.exists())
        val router = OfflineRouter { d -> PyValhalla.Engine(d) }
        router.locator = { "occitanie" }; router.datasetOfRegion = { "oc" }
        router.openDataset("oc", tiles)
        val rows = ArrayList<JunctionRec>()
        DriverManager.getConnection("jdbc:sqlite:${jdb.path}").use { c -> c.createStatement().executeQuery("SELECT kind, lat, lon, bearing, value FROM junctions").use { r ->
            while (r.next()) rows += JunctionRec(r.getString(1), r.getDouble(2), r.getDouble(3), r.getDouble(4), r.getString(5)) } }
        val grid = JunctionGrid(rows.asSequence())
        router.setJunctions("occitanie", grid)
        val route = (router.route(LatLon(43.5530, 1.4900), LatLon(43.5423, 1.4648), TravelMode.CAR) as RouteResult.Success).route
        // Guidage simulé sur tout le trajet : aucune erreur, temps par position mesuré
        run {
            val e = fr.navgps.app.navigation.NavigationEngine(route)
            var t = 1_000_000L; var maxNs = 0L; var n = 0
            val pts = route.points
            for (i in pts.indices) {
                val f = fr.navgps.app.navigation.Fix(pts[i], null, 12f, 5f, t); t += 1000
                val t0 = System.nanoTime()
                val p = e.update(f) { }
                maxNs = maxOf(maxNs, System.nanoTime() - t0); n++
                if (i % 40 == 0) println("  nav $i along=${p.alongMeters.toInt()} next=${p.nextManeuver?.type} lane=${p.laneAdvice}")
            }
            println("  nav: $n positions, max ${maxNs / 1_000_000} ms")
        }
        println("total ${route.distanceMeters} cumul ${route.cumulative.last()}")
        for (m in route.maneuvers) {
            println("%7.0f %-12s %s angle=%s lanes=%s".format(m.atMeters, m.type, m.streetName, m.turnAngle, m.lanes?.joinToString("|") { it.indications.joinToString(";") + if (it.active) "*" else "" }))
            if (m.lanes != null) grid.near("lanes", m.location, 60.0).forEach { println("      lanes rec ${it.value} bearing=${it.bearing} d=${fr.navgps.app.core.Geo.distance(m.location, LatLon(it.lat, it.lon)).toInt()} at ${it.lat},${it.lon}") }
        }
    }
}

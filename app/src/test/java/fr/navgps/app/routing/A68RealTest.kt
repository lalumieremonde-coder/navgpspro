package fr.navgps.app.routing

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import fr.navgps.app.navigation.Fix
import fr.navgps.app.navigation.NavEvent
import fr.navgps.app.navigation.NavigationEngine
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager

/** Albi → Ramonville par l'A68 (retour terrain) : manœuvres et annonces vocales à l'échangeur A620/A61. */
class A68RealTest {
    @Test fun albiRamonville() {
        val tiles = File("/tmp/oc/tiles"); val jdb = File("/tmp/occ/j.db")
        assumeTrue(PyValhalla.available() && File(tiles.parentFile, "build.json").exists() && jdb.exists())
        val router = OfflineRouter { d -> PyValhalla.Engine(d) }
        router.locator = { "occitanie" }; router.datasetOfRegion = { "oc" }
        router.openDataset("oc", tiles)
        val rows = ArrayList<JunctionRec>()
        DriverManager.getConnection("jdbc:sqlite:${jdb.path}").use { c -> c.createStatement().executeQuery("SELECT kind, lat, lon, bearing, value FROM junctions").use { r ->
            while (r.next()) rows += JunctionRec(r.getString(1), r.getDouble(2), r.getDouble(3), r.getDouble(4), r.getString(5)) } }
        router.setJunctions("occitanie", JunctionGrid(rows.asSequence()))
        val route = (router.route(LatLon(43.9289, 2.1464), LatLon(43.5530, 1.4900), TravelMode.CAR) as RouteResult.Success).route
        for (m in route.maneuvers) if (m.atMeters > 75_000) println("%7.0f %-12s %s | %s | dir=%s".format(m.atMeters, m.type, m.streetName, m.text, m.destination))
        // Conduite simulée à 110 km/h puis 70 km/h sur la bretelle
        val said = drive(route, 74_000.0, 81_500.0) { a -> if (a < 79_000) 30.0 else 19.0 }
        // La sortie vers Ramonville / Castanet doit être annoncée dès le premier palier (1 km), pas une fois dans la bretelle
        org.junit.Assert.assertTrue(said.any { (a, t) -> a < 79_200 && t.contains("Ramonville") && t.contains("Dans 1 kilomètre") })
    }

    /** Ville : Ramonville → Capitole, feux tricolores dans les annonces. */
    @Test fun signalsInTown() {
        val tiles = File("/tmp/oc/tiles")
        assumeTrue(PyValhalla.available() && File(tiles.parentFile, "build.json").exists())
        val router = OfflineRouter { d -> PyValhalla.Engine(d) }
        router.locator = { "occitanie" }; router.datasetOfRegion = { "oc" }
        router.openDataset("oc", tiles)
        val route = (router.route(LatLon(43.5650, 1.4500), LatLon(43.6045, 1.4440), TravelMode.CAR) as RouteResult.Success).route
        println("feux : ${route.signals.size} sur ${route.distanceMeters.toInt()} m : ${route.signals.map { it.toInt() }}")
        org.junit.Assert.assertTrue(route.signals.isNotEmpty())
        for (m in route.maneuvers) println("%7.0f %-12s %s".format(m.atMeters, m.type, m.streetName))
        val said = drive(route, 0.0, route.distanceMeters) { 11.0 }
        org.junit.Assert.assertTrue(said.any { it.second.contains(" feu") })
    }

    private fun drive(route: Route, from: Double, to: Double, speed: (Double) -> Double): List<Pair<Double, String>> {
        val out = ArrayList<Pair<Double, String>>()
        val engine = NavigationEngine(route)
        var along = from
        var t = 0L
        while (along < to) {
            val v = speed(along)
            val p = Geo.pointAt(route.points, route.cumulative, along)
            val q = Geo.pointAt(route.points, route.cumulative, along + 5)
            engine.update(Fix(p, Geo.bearing(p, q).toFloat(), v.toFloat(), 5f, t)) { e ->
                if (e is NavEvent.Speak) { println("  @%.0f m : %s".format(along, e.text)); out += along to e.text }
            }
            along += v; t += 1000
        }
        return out
    }
}

package fr.navgps.app.routing

import fr.navgps.app.core.LatLon
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager

/** Temps de calcul sur un vrai trajet (tuiles et junctions.db Occitanie locales, si présents). */
class PerfRealTest {
    private class JdbcLookup(path: String) : JunctionLookup {
        private val c = DriverManager.getConnection("jdbc:sqlite:$path")
        private val st = c.prepareStatement("SELECT lat, lon, bearing, value FROM junctions WHERE kind = ? AND lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?")
        var queries = 0
        override fun near(kind: String, p: LatLon, radiusM: Double): List<JunctionRec> {
            queries++
            val dLat = radiusM / 111_320.0
            val dLon = radiusM / (111_320.0 * Math.cos(Math.toRadians(p.lat)).coerceAtLeast(0.2))
            st.setString(1, kind); st.setDouble(2, p.lat - dLat); st.setDouble(3, p.lat + dLat); st.setDouble(4, p.lon - dLon); st.setDouble(5, p.lon + dLon)
            val out = ArrayList<JunctionRec>()
            st.executeQuery().use { r -> while (r.next()) out += JunctionRec(kind, r.getDouble(1), r.getDouble(2), r.getDouble(3), r.getString(4)) }
            return out
        }
    }

    private fun <T> timed(label: String, f: () -> T): T { val t = System.nanoTime(); val r = f(); println("%-28s %6.2f s".format(label, (System.nanoTime() - t) / 1e9)); return r }

    @Test fun toulouseRodez() {
        val tiles = File("/tmp/oc/tiles"); val jdb = File("/tmp/occ/j.db")
        assumeTrue(PyValhalla.available() && File(tiles.parentFile, "build.json").exists() && jdb.exists())
        val router = OfflineRouter { d -> PyValhalla.Engine(d) }
        router.locator = { "occitanie" }; router.datasetOfRegion = { "oc" }
        router.openDataset("oc", tiles)
        val lookup = JdbcLookup(jdb.path)
        router.setJunctions("occitanie", lookup)
        val a = LatLon(43.6045, 1.4440); val b = LatLon(44.3506, 2.5750)
        for (m in TravelMode.entries) {
            val r = timed("route $m") { router.route(a, b, m) }
            println("   ${(r as? RouteResult.Success)?.route?.let { "${it.points.size} pts, ${it.distanceMeters.toInt() / 1000} km" } ?: r}")
        }
        val car = (router.route(a, b, TravelMode.CAR) as RouteResult.Success).route
        lookup.queries = 0
        val info = timed("RouteInfoCalc car") { RouteInfoCalc.compute(car, lookup, true) }
        println("   ${lookup.queries} requêtes, fuel=${info.fuel.size} areas=${info.areas.size} cams=${info.cameras.size} tolls=${info.tolls.size}")
        val opts = timed("routeOptions car") { router.routeOptions(a, b, TravelMode.CAR, car.regionId, alternatives = 2) }
        println("   ${opts.routes.size} options")
        for (o in opts.routes) timed("info option ${o.label}") { RouteInfoCalc.compute(o, lookup, true) }
        // Même calcul avec la base en mémoire (JunctionGrid), comme sur le téléphone désormais
        val rows = ArrayList<JunctionRec>()
        DriverManager.getConnection("jdbc:sqlite:${jdb.path}").use { c -> c.createStatement().executeQuery("SELECT kind, lat, lon, bearing, value FROM junctions").use { r ->
            while (r.next()) rows += JunctionRec(r.getString(1), r.getDouble(2), r.getDouble(3), r.getDouble(4), r.getString(5)) } }
        val grid = timed("chargement grille (${rows.size})") { JunctionGrid(rows.asSequence()) }
        val info2 = timed("RouteInfoCalc car (grille)") { RouteInfoCalc.compute(car, grid, true) }
        org.junit.Assert.assertEquals(info.fuel.map { it.location }, info2.fuel.map { it.location })
        org.junit.Assert.assertEquals(info.cameras.map { it.location }, info2.cameras.map { it.location })
        org.junit.Assert.assertEquals(info.tollMeters, info2.tollMeters)
        org.junit.Assert.assertEquals(info.areas.map { it.location }, info2.areas.map { it.location })
    }
}

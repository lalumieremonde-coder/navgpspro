package fr.navgps.app.routing

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager

/** Albi → Capitole de Toulouse : parkings proposés (vraies données Occitanie) et carnet de route. */
class ParkingRealTest {
    @Test fun capitole() {
        val tiles = File("/tmp/oc/tiles"); val sdb = File("/tmp/occ/s.db")
        assumeTrue(PyValhalla.available() && File(tiles.parentFile, "build.json").exists() && sdb.exists())
        val router = OfflineRouter { d -> PyValhalla.Engine(d) }
        router.locator = { "occitanie" }; router.datasetOfRegion = { "oc" }
        router.openDataset("oc", tiles)
        val dest = LatLon(43.6045, 1.4440)
        val d = ParkingPicker.RADIUS / 111_320.0
        val cands = ArrayList<ParkingPicker.Candidate>()
        DriverManager.getConnection("jdbc:sqlite:${sdb.path}").use { c ->
            c.prepareStatement("SELECT name, detail, lat, lon FROM places WHERE category = 'parking' AND lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?").use { st ->
                st.setDouble(1, dest.lat - d); st.setDouble(2, dest.lat + d); st.setDouble(3, dest.lon - d * 1.4); st.setDouble(4, dest.lon + d * 1.4)
                st.executeQuery().use { r -> while (r.next()) cands += ParkingPicker.Candidate(r.getString(1), r.getString(2), LatLon(r.getDouble(3), r.getDouble(4))) }
            }
        }
        val t0 = System.nanoTime()
        val spots = ParkingPicker.pick(dest, cands, address = { it.detail }, walk = { p ->
            (router.route(p, dest, TravelMode.FOOT) as? RouteResult.Success)?.route?.let { it.distanceMeters to it.durationMillis } })
        println("${cands.size} candidats, ${spots.size} proposés en %.2f s".format((System.nanoTime() - t0) / 1e9))
        spots.forEach { println("  ${it.name} | ${it.address} | ${it.walkMeters.toInt()} m | ${it.walkMillis / 60000} min | vol d'oiseau ${Geo.distance(it.location, dest).toInt()} m") }
        org.junit.Assert.assertTrue(spots.isNotEmpty())
        org.junit.Assert.assertTrue(spots.zipWithNext().all { (a, b) -> a.walkMeters <= b.walkMeters })
        // Itinéraire jusqu'au parking choisi, carnet de route avec départ, destination et stationnement
        val p = spots.first()
        val route = (router.route(LatLon(43.9289, 2.1464), p.location, TravelMode.CAR) as RouteResult.Success).route
        val rb = fr.navgps.app.roadbook.RoadbookBuilder.build(route, null, "Albi", "Capitole",
            fromAddress = "Ma position : 12 Rue de la République, 81000 Albi", toAddress = "Capitole, Place du Capitole, 31000 Toulouse",
            parking = p, parkingOptions = spots)
        rb.facts.take(3).forEach { println("  fait : ${it.label} = ${it.value}") }
        println("  ${rb.entries.last().title} / ${rb.entries.last().detail}")
        org.junit.Assert.assertEquals("Départ", rb.facts[0].label); org.junit.Assert.assertEquals("Destination", rb.facts[1].label)
        File("/tmp/carnet-parking.pdf").writeBytes(fr.navgps.app.roadbook.RoadbookPdf.render(rb))
    }
}

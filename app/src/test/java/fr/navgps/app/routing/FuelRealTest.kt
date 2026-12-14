package fr.navgps.app.routing

import fr.navgps.app.core.LatLon
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Consommation sur un vrai trajet (tuiles Occitanie locales, si présentes). */
class FuelRealTest {
    @Test fun albiRamonville() {
        val tiles = File("/tmp/oc/tiles")
        assumeTrue(PyValhalla.available() && File(tiles.parentFile, "build.json").exists())
        val router = OfflineRouter { d -> PyValhalla.Engine(d) }
        router.locator = { "occitanie" }
        router.datasetOfRegion = { "oc" }
        router.openDataset("oc", tiles)
        val v = Vehicle(energy = Energy.DIESEL, official = 5.6)
        for ((a, b) in listOf(LatLon(43.9289, 2.1464) to LatLon(43.5560, 1.4830), LatLon(43.9289, 2.1464) to LatLon(44.3506, 2.5750),
            LatLon(43.9289, 2.1464) to LatLon(43.6060, 2.2400), LatLon(43.9289, 2.1464) to LatLon(43.3442, 3.2158))) {
        val r = (router.route(a, b, TravelMode.CAR) as RouteResult.Success).route
        val use = FuelModel.estimate(r, v)
        println("dist=${r.distanceMeters / 1000} km dur=${r.durationMillis / 60000} min spans=${r.times.size} " +
            "-> ${"%.1f".format(use.amount)} L = ${"%.1f".format(use.amount / r.distanceMeters * 100_000)} L/100 ${use.byType}")
        }
    }
}

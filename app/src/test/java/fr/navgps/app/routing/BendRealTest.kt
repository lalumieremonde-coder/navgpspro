package fr.navgps.app.routing

import fr.navgps.app.core.LatLon
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Gérald 1.8 : « tournez à gauche » dans un simple virage. Route d'Assac (Tarn) : Valhalla dit
 * « Tournez à gauche pour rester sur Route d'Assac » là où seul un chemin de service part ; c'est un virage.
 * « Tournez à droite pour rester sur Route d'Assac » reste : une petite route continue tout droit.
 */
class BendRealTest {
    @Test fun bendsAreNotTurns() {
        val tiles = File("/tmp/oc/tiles")
        assumeTrue(PyValhalla.available() && File(tiles.parentFile, "build.json").exists())
        val router = OfflineRouter { d -> PyValhalla.Engine(d) }
        router.locator = { "occitanie" }; router.datasetOfRegion = { "oc" }
        router.openDataset("oc", tiles)
        val route = (router.route(LatLon(43.928, 2.148), LatLon(43.95, 2.40), TravelMode.CAR) as RouteResult.Success).route
        route.maneuvers.forEach { println("%7.0f %-12s %s | %s".format(it.atMeters, it.type, it.streetName, it.text)) }
        val texts = route.maneuvers.map { it.text }
        assertFalse("virage annoncé comme une direction", texts.any { it.startsWith("Tournez à gauche pour rester sur Route d'Assac") })
        assertTrue("vraie direction perdue", texts.any { it.startsWith("Tournez à droite pour rester sur Route d'Assac") })
        assertTrue(texts.any { it.startsWith("Tournez à gauche dans Route de Fabas") })
    }
}

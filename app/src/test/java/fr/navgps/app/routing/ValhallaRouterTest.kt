package fr.navgps.app.routing

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import fr.navgps.app.regionbuild.PbfTools
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/** Routage Valhalla de bout en bout sur l'Andorre (tuiles construites par pyvalhalla). */
class ValhallaRouterTest {
    companion object {
        private val pbf = File(System.getProperty("user.home"), "testdata/andorra.osm.pbf")
        private val dir = File(System.getProperty("java.io.tmpdir"), "vh-test")
        private var tiles: File? = null

        @JvmStatic @BeforeClass fun build() {
            if (!PyValhalla.available() || !pbf.exists()) return
            tiles = PyValhalla.buildTiles(pbf, File(dir, "and"))
        }

        @JvmStatic @AfterClass fun clean() { }
    }

    private val a = LatLon(42.5065, 1.5218)
    private val b = LatLon(42.5450, 1.5150)

    private fun router(): OfflineRouter {
        assumeTrue("pyvalhalla absent", tiles != null)
        return OfflineRouter { d -> PyValhalla.Engine(d) }.apply {
            assertTrue(openDataset("france", tiles!!))
            locator = { "andorre" }
            datasetOfRegion = { "france" }
        }
    }

    private fun describe(r: Route) = "%.1f km, %d min, %d manœuvres, classes=%s".format(r.distanceMeters / 1000, r.durationMillis / 60000,
        r.maneuvers.size, r.roadClasses.map { it.value }.distinct())

    @Test fun carAndFoot() {
        val r = router()
        for (m in TravelMode.entries) {
            val res = r.route(a, b, m)
            assertTrue("$m : $res", res is RouteResult.Success)
            val route = (res as RouteResult.Success).route
            println("$m -> ${describe(route)}")
            route.maneuvers.take(6).forEach { println("   ${it.type} « ${it.text} » ${it.streetName} à ${it.atMeters.toInt()} m sortie=${it.exitNumber} dir=${it.destination}") }
            assertEquals(ManeuverType.DEPART, route.maneuvers.first().type)
            assertEquals(ManeuverType.ARRIVE, route.maneuvers.last().type)
            assertTrue("ordre des manœuvres", route.maneuvers.zipWithNext().all { (x, y) -> x.atMeters <= y.atMeters + 1 })
            assertEquals(route.points.size, route.cumulative.size)
            assertTrue("distance cohérente", kotlin.math.abs(route.cumulative.last() - route.distanceMeters) < route.distanceMeters * 0.05 + 50)
            assertTrue("classes de route", route.roadClasses.isNotEmpty())
            assertEquals(0, route.roadClasses.first().first); assertEquals(route.points.size - 1, route.roadClasses.last().last)
            val t = route.times.sumOf { it.value.toLong() }
            assertTrue("durées par tronçon ($t / ${route.durationMillis})", kotlin.math.abs(t - route.durationMillis) < route.durationMillis * 0.02 + 1000)
            assertTrue("textes", route.maneuvers.any { it.text.isNotBlank() })
            assertEquals("andorre", route.regionId)
        }
        // Les ronds-points sont annoncés une seule fois, avec le numéro de sortie
        val car = (r.route(LatLon(42.5063, 1.5218), LatLon(42.5600, 1.6000), TravelMode.CAR) as RouteResult.Success).route
        car.maneuvers.forEach { println("   rp ${it.type} ${it.exitNumber} « ${it.text} »") }
        // Entrée + sortie fusionnées (une sortie seule reste possible quand le départ est sur l'anneau)
        assertTrue("sortie de rond-point", car.maneuvers.zipWithNext().none { (x, y) -> x.type == ManeuverType.ROUNDABOUT && y.type == ManeuverType.LEAVE_ROUNDABOUT })
        assertTrue("rond-point", car.maneuvers.any { it.type == ManeuverType.ROUNDABOUT && it.exitNumber > 0 })
        r.closeAll()
    }

    @Test fun optionsViaAndSnap() {
        val r = router()
        val opts = r.routeOptions(a, LatLon(42.5600, 1.6000), TravelMode.CAR, alternatives = 2)
        println("options : " + opts.routes.map { "${it.label} ${describe(it)}" } + " err=${opts.error}")
        assertTrue(opts.routes.isNotEmpty())
        val main = r.route(a, b, TravelMode.CAR, mainRoads = true)
        assertTrue(main is RouteResult.Success && main.route.mainRoads)

        // Étape annoncée au milieu
        val mid = LatLon(42.5340, 1.5800)
        val via = r.routeVia(listOf(a, mid, b), TravelMode.CAR, announceVia = true)
        assertTrue("$via", via is RouteResult.Success)
        val vr = (via as RouteResult.Success).route
        println("via -> ${describe(vr)} ; ${vr.maneuvers.filter { it.type == ManeuverType.VIA }}")
        assertEquals(1, vr.maneuvers.count { it.type == ManeuverType.VIA })
        assertEquals(1, vr.maneuvers.count { it.type == ManeuverType.DEPART })
        assertTrue(Geo.distance(vr.maneuvers.single { it.type == ManeuverType.VIA }.location, mid) < 300)
        // Point technique (non annoncé)
        val silent = (r.routeVia(listOf(a, mid, b), TravelMode.CAR, announceVia = false) as RouteResult.Success).route
        assertEquals(0, silent.maneuvers.count { it.type == ManeuverType.VIA })

        // Étapes : une ville sur le trajet n'ajoute pas de détour ; une adresse est un point de passage
        val stops = r.routeWithStops(a, LatLon(42.5600, 1.6000), listOf(Waypoint("Encamp", LatLon(42.5360, 1.5830), cityOnly = true, radiusMeters = 2500.0)), TravelMode.CAR)
        assertTrue("$stops", stops is RouteResult.Success)

        val s = r.snapToRoad(LatLon(42.50655, 1.52190), TravelMode.CAR, maxMeters = 50.0)
        println("calage : $s")
        assertNotNull(s)
        r.closeAll()
    }

    @Test fun errorsAreFriendly() {
        val r = router()
        val res = r.route(a, LatLon(48.85, 2.35), TravelMode.CAR)
        println("hors tuiles : $res")
        assertTrue(res is RouteResult.Failure)
        r.closeAll()
        val none = OfflineRouter { d -> PyValhalla.Engine(d) }
        assertEquals(OfflineRouter.NO_TILES, (none.route(a, b, TravelMode.CAR) as RouteResult.Failure).message)
    }

    /** Deux jeux de tuiles (ici le même, coupé en deux par la longitude 1.55) reliés par un passage de frontière. */
    @Test fun crossDatasets() {
        assumeTrue(tiles != null)
        val copy = File(dir, "and2/tiles"); copy.deleteRecursively(); tiles!!.copyRecursively(copy, true)
        File(tiles!!.parentFile, "build.json").copyTo(File(copy.parentFile, "build.json"), true)
        val r = OfflineRouter { d -> PyValhalla.Engine(d) }
        assertTrue(r.openDataset("ouest", tiles!!)); assertTrue(r.openDataset("est", copy))
        r.locator = { p -> if (p.lon < 1.55) "w" else "e" }
        r.datasetOfRegion = { id -> if (id == "w") "ouest" else "est" }
        val to = LatLon(42.5600, 1.6000)
        assertTrue(r.needsSeveralMaps(a, to))
        assertTrue(r.route(a, to, TravelMode.CAR) is RouteResult.Failure) // aucun passage connu
        r.crossings = listOf(Crossing("ouest", "est", LatLon(42.5340, 1.5800)), Crossing("ouest", "est", LatLon(42.4700, 1.4900)))
        val res = r.route(a, to, TravelMode.CAR)
        assertTrue("$res", res is RouteResult.Success)
        val route = (res as RouteResult.Success).route
        println("entre jeux -> ${describe(route)} régions=${route.regionId}")
        assertTrue(Geo.project(LatLon(42.5340, 1.5800), route.points, route.cumulative)!!.offsetMeters < 300)
        assertEquals(1, route.maneuvers.count { it.type == ManeuverType.ARRIVE })
        val opts = r.routeOptions(a, to, TravelMode.CAR)
        assertTrue(opts.routes.isNotEmpty())
        r.closeAll()
    }

    @Test fun mergedExtractsStillRoute() {
        assumeTrue(PyValhalla.available() && pbf.exists())
        val x = File(dir, "x.osm.pbf"); val y = File(dir, "y.osm.pbf")
        PbfTools.subset(pbf, x) { k, id -> if (k == 0) id % 3 != 0L else id % 2 == 0L }
        PbfTools.subset(pbf, y) { k, id -> if (k == 0) id % 3 != 1L else id % 2 == 1L || id % 5 == 0L }
        val merged = File(dir, "merged.osm.pbf")
        PbfTools.merge(listOf(x, y), merged)
        val t = PyValhalla.buildTiles(merged, File(dir, "merged"))
        val r = OfflineRouter { d -> PyValhalla.Engine(d) }
        assertTrue(r.openDataset("m", t))
        assertTrue(r.route(a, b, TravelMode.CAR) is RouteResult.Success)
        r.closeAll()
    }
}

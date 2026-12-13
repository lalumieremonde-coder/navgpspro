package fr.navgps.app.routing

import com.graphhopper.config.Profile
import fr.navgps.app.core.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MainRoadsTest {
    private val pbf = File(System.getProperty("user.home"), "testdata/andorra.osm.pbf")

    /** Graphe construit par une ancienne version (GraphHopper standard) : l'option « grands axes » y fonctionne. */
    @Test fun oldGraphStillLoadsAndMainRoadsWorks() {
        val g = File(System.getProperty("java.io.tmpdir"), "mr-old").apply { deleteRecursively() }
        val old = GraphHopperSetup.config(g.absolutePath, listOf("car")).apply {
            putObject("datareader.file", pbf.absolutePath)
        }
        com.graphhopper.GraphHopper().init(old).apply { importOrLoad(); close() }

        val r = OfflineRouter()
        assertTrue(r.open("t", g))
        val a = LatLon(42.4630, 1.4900); val z = LatLon(42.5560, 1.5330)
        val fast = (r.route(a, z, TravelMode.CAR) as RouteResult.Success).route
        val main = (r.route(a, z, TravelMode.CAR, mainRoads = true) as RouteResult.Success).route
        fun minorShare(rt: Route): Double {
            var minor = 0.0
            for (s in rt.roadClasses) if (s.value in setOf("residential", "unclassified", "service", "track", "living_street"))
                minor += rt.cumulative[s.last] - rt.cumulative[s.first]
            return minor / rt.distanceMeters
        }
        println("rapide : %.1f km, %d min, petites routes %.2f %%".format(fast.distanceMeters / 1000, fast.durationMillis / 60000, minorShare(fast) * 100))
        println("grands axes : %.1f km, %d min, petites routes %.2f %%".format(main.distanceMeters / 1000, main.durationMillis / 60000, minorShare(main) * 100))
        println("classes : " + fast.roadClasses.map { it.value }.distinct() + " ; limites : " + fast.maxSpeeds.map { it.value }.distinct())
        assertTrue(fast.roadClasses.isNotEmpty() && fast.maxSpeeds.isNotEmpty())
        assertTrue(main.mainRoads && !fast.mainRoads)
        // spanAt : chaque point retrouve son tronçon
        for (i in fast.points.indices step 7) assertTrue(fast.spanAt(fast.roadClasses, i) != null)
        r.closeAll()
    }

    /** Raccourci par un village (résidentiel, 1 km) contre détour par la départementale (2,5 km). */
    @Test fun mainRoadsAvoidsVillageShortcut() {
        val dir = File(System.getProperty("java.io.tmpdir"), "mr-synth").apply { deleteRecursively(); mkdirs() }
        val osm = File(dir, "s.osm")
        // A (43.60,1.40) -> B (43.609,1.40) tout droit par le village ; détour à l'est par la D 1
        val nodes = mapOf(1L to (43.600 to 1.400), 2L to (43.6045 to 1.400), 3L to (43.609 to 1.400),
            4L to (43.600 to 1.4100), 5L to (43.609 to 1.4100), 6L to (43.600 to 1.3980), 7L to (43.609 to 1.3980))
        val ways = listOf(listOf(1L, 2, 3) to "residential", listOf(1L, 4, 5, 3) to "primary",
            listOf(6L, 1) to "residential", listOf(7L, 3) to "residential")
        osm.printWriter().use { w ->
            w.println("<?xml version='1.0' encoding='UTF-8'?><osm version='0.6'>")
            nodes.forEach { (id, p) -> w.println("<node id='$id' version='1' lat='${p.first}' lon='${p.second}'/>") }
            ways.forEachIndexed { i, (nds, hw) ->
                w.println("<way id='${10 + i}' version='1'>"); nds.forEach { w.println("<nd ref='$it'/>") }
                w.println("<tag k='highway' v='$hw'/></way>")
            }
            w.println("</osm>")
        }
        val g = File(dir, "graph")
        com.graphhopper.GraphHopper().init(GraphHopperSetup.config(g.absolutePath, listOf("car")).apply {
            putObject("datareader.file", osm.absolutePath); putObject("prepare.min_network_size", 0)
        }).apply { importOrLoad(); close() }
        val r = OfflineRouter(); assertTrue(r.open("s", g))
        val a = LatLon(43.6000, 1.3985); val z = LatLon(43.6090, 1.3985)
        val fast = (r.route(a, z, TravelMode.CAR) as RouteResult.Success).route
        val main = (r.route(a, z, TravelMode.CAR, mainRoads = true) as RouteResult.Success).route
        println("rapide %.2f km %s / grands axes %.2f km %s".format(fast.distanceMeters / 1000, fast.roadClasses.map { it.value },
            main.distanceMeters / 1000, main.roadClasses.map { it.value }))
        assertTrue(fast.roadClasses.none { it.value == "primary" })
        assertTrue(main.roadClasses.any { it.value == "primary" })
        val opts = r.routeOptions(a, z, TravelMode.CAR, alternatives = 2)
        println("variantes synthétiques : " + opts.routes.map { "%.2f km".format(it.distanceMeters / 1000) } + " err=" + opts.error)
        assertEquals(2, opts.routes.size)
        r.closeAll()
    }

    @Test fun alternativesAndVia() {
        val g = File(System.getProperty("java.io.tmpdir"), "alt-graph").apply { deleteRecursively() }
        fr.navgps.app.regionbuild.GraphBuild.build(pbf, g)
        val r = OfflineRouter(); assertTrue(r.open("t", g))
        val a = LatLon(42.4630, 1.4900); val z = LatLon(42.5560, 1.5330)
        val opts = r.routeOptions(a, z, TravelMode.CAR, alternatives = 2)
        println("variantes : " + opts.routes.map { "%.1f km %d min".format(it.distanceMeters / 1000, it.durationMillis / 60000) } + " err=" + opts.error)
        assertTrue(opts.routes.isNotEmpty())
        val main = r.routeOptions(a, z, TravelMode.CAR, mainRoads = true, alternatives = 2)
        println("grands axes : " + main.routes.size + " err=" + main.error)
        assertTrue(main.routes.isNotEmpty())
        // Passage par un point : pas de manœuvre « étape » annoncée
        val via = r.routeVia(listOf(a, LatLon(42.5065, 1.5218), z), TravelMode.CAR) as RouteResult.Success
        println("via : %.1f km, manœuvres %s".format(via.route.distanceMeters / 1000, via.route.maneuvers.map { it.type }.distinct()))
        assertTrue(via.route.maneuvers.none { it.type == ManeuverType.VIA })
        r.closeAll()
    }

    /** Deux routes parallèles presque équivalentes : la variante doit être proposée. */
    @Test fun twoParallelRoads() {
        val dir = File(System.getProperty("java.io.tmpdir"), "alt-synth").apply { deleteRecursively(); mkdirs() }
        val osm = File(dir, "p.osm")
        val nodes = LinkedHashMap<Long, Pair<Double, Double>>()
        // Départ (1) et arrivée (9) ; route nord 1-2-3-4-9, route sud 1-5-6-7-9 un peu plus longue
        nodes[1] = 43.600 to 1.400; nodes[9] = 43.600 to 1.460
        nodes[2] = 43.605 to 1.410; nodes[3] = 43.606 to 1.430; nodes[4] = 43.605 to 1.450
        nodes[5] = 43.594 to 1.410; nodes[6] = 43.593 to 1.430; nodes[7] = 43.594 to 1.450
        nodes[10] = 43.600 to 1.395; nodes[11] = 43.600 to 1.465
        val ways = listOf(listOf(1L, 2, 3, 4, 9), listOf(1L, 5, 6, 7, 9), listOf(10L, 1), listOf(9L, 11))
        osm.printWriter().use { w ->
            w.println("<?xml version='1.0' encoding='UTF-8'?><osm version='0.6'>")
            nodes.forEach { (id, p) -> w.println("<node id='$id' version='1' lat='${p.first}' lon='${p.second}'/>") }
            ways.forEachIndexed { i, nds ->
                w.println("<way id='${10 + i}' version='1'>"); nds.forEach { w.println("<nd ref='$it'/>") }
                w.println("<tag k='highway' v='primary'/></way>")
            }
            w.println("</osm>")
        }
        val g = File(dir, "graph")
        com.graphhopper.GraphHopper().init(GraphHopperSetup.config(g.absolutePath, listOf("car")).apply {
            putObject("datareader.file", osm.absolutePath); putObject("prepare.min_network_size", 0)
        }).apply { importOrLoad(); close() }
        val r = OfflineRouter(); assertTrue(r.open("p", g))
        val opts = r.routeOptions(LatLon(43.600, 1.396), LatLon(43.600, 1.464), TravelMode.CAR, alternatives = 2)
        println("parallèles : " + opts.routes.map { "%.2f km".format(it.distanceMeters / 1000) })
        assertEquals(2, opts.routes.size)
        r.closeAll()
    }
}

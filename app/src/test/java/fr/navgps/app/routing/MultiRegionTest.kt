package fr.navgps.app.routing

import fr.navgps.app.core.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Trois « régions » côte à côte (A : lon < 1, B : 1..2, C : ≥ 2), chacune avec son graphe, comme sur le téléphone. */
class MultiRegionTest {
    private fun regionOf(lon: Double) = when { lon < 1.0 -> "A"; lon < 2.0 -> "B"; else -> "C" }

    private fun buildRegions(dir: File): Map<String, File> {
        // Nationale (trunk) sur 43,0° et route principale parallèle sur 43,08°, reliées aux deux bouts
        val nodes = LinkedHashMap<Long, LatLon>()
        val ways = ArrayList<Pair<List<Long>, Map<String, String>>>()
        var id = 1L
        fun line(lat: Double, cls: String, name: String): List<Long> {
            val ids = ArrayList<Long>()
            var lon = 0.5
            while (lon <= 2.5001) { nodes[id] = LatLon(lat, lon); ids += id; id++; lon += 0.02 }
            ids.chunked(6).forEachIndexed { i, c ->
                val prevLast = if (i == 0) null else ids[i * 6 - 1]
                ways += (listOfNotNull(prevLast) + c) to mapOf("highway" to cls, "name" to name)
            }
            return ids
        }
        val trunk = line(43.0, "trunk", "N 1")
        val prim = line(43.08, "primary", "D 2")
        for (k in listOf(0, trunk.size - 1)) ways += listOf(trunk[k], prim[k]) to mapOf("highway" to "secondary", "name" to "Liaison")
        val out = HashMap<String, File>()
        for (r in listOf("A", "B", "C")) {
            // Extrait façon Geofabrik : toute voie ayant au moins un nœud dans la région est gardée entière
            val keep = ways.filter { (nds, _) -> nds.any { regionOf(nodes[it]!!.lon) == r } }
            val used = keep.flatMap { it.first }.toSet()
            val osm = File(dir, "$r.osm")
            osm.printWriter().use { w ->
                w.println("<?xml version='1.0' encoding='UTF-8'?><osm version='0.6' generator='test'>")
                for ((nid, p) in nodes) if (nid in used) w.println("<node id='$nid' version='1' lat='${p.lat}' lon='${p.lon}'/>")
                keep.forEachIndexed { i, (nds, tags) ->
                    w.println("<way id='${1000 + ways.indexOf(nds to tags)}' version='1'>")
                    nds.forEach { w.println("<nd ref='$it'/>") }
                    tags.forEach { (k, v) -> w.println("<tag k='$k' v='$v'/>") }
                    w.println("</way>")
                }
                w.println("</osm>")
            }
            val g = File(dir, "graph-$r")
            val cfg = GraphHopperSetup.config(g.absolutePath, listOf("car")).apply {
                putObject("datareader.file", osm.absolutePath); putObject("prepare.min_network_size", 0)
            }
            com.graphhopper.GraphHopper().init(cfg).apply { importOrLoad(); close() }
            out[r] = g
        }
        return out
    }

    @Test fun routeAcrossThreeMaps() {
        val dir = File(System.getProperty("java.io.tmpdir"), "multi-test").apply { deleteRecursively(); mkdirs() }
        val graphs = buildRegions(dir)
        val from = LatLon(43.0, 0.55); val to = LatLon(43.0, 2.45)

        val router = OfflineRouter()
        graphs.forEach { (r, g) -> assertTrue(router.open(r, g)) }
        router.locator = { p -> regionOf(p.lon) }
        val t0 = System.currentTimeMillis()
        val r = (router.route(from, to, TravelMode.CAR) as RouteResult.Success).route
        println("3 cartes : %.1f km, %d min, %s, %d ms".format(r.distanceMeters / 1000, r.durationMillis / 60000, r.regionId, System.currentTimeMillis() - t0))
        assertTrue(r.distanceMeters in 150_000.0..160_000.0)
        assertEquals(listOf("A", "B", "C"), MultiRegionPlanner.regionsOf(r.regionId))
        assertEquals(1, r.maneuvers.count { it.type == ManeuverType.ARRIVE })
        assertEquals(1, r.maneuvers.count { it.type == ManeuverType.DEPART })
        assertTrue(r.maneuvers.zipWithNext().all { (a, b) -> b.atMeters >= a.atMeters })
        assertTrue(r.roadClasses.all { it.last < r.points.size })
        val gaps = (1 until r.points.size).map { i -> i to fr.navgps.app.core.Geo.distance(r.points[i - 1], r.points[i]) }.filter { it.second > 10_000 } // route droite : points simplifiés tous les 10 km au plus
        println("écarts : " + gaps.map { (i, d) -> "${r.points[i - 1]} -> ${r.points[i]} %.0f m".format(d) })
        assertTrue(gaps.isEmpty())

        val gwField = OfflineRouter::class.java.getDeclaredField("planner").apply { isAccessible = true }
        val gws = (gwField.get(router) as MultiRegionPlanner).gateways()
        println("passages : " + gws)
        val pl = gwField.get(router) as MultiRegionPlanner
        val alt = pl.plan(from, to, "A", "C", false, gws.filter { it.roadClass == 1 }.toSet())
        println("variante : " + alt?.map { (r, g) -> "%.1f km %d min %s".format(r.distanceMeters / 1000, r.durationMillis / 60000, g) })
        println("évaluations : ${pl.lastEvaluations}")
        val opts = router.routeOptions(from, to, TravelMode.CAR)
        println("options : " + opts.routes.map { "%s %.1f km".format(it.label, it.distanceMeters / 1000) })
        assertTrue(opts.routes.size >= 2)

        // Même résultat en n'examinant que les routes proches des contours des régions (comme sur le téléphone)
        val rect = { w: Double, e: Double -> listOf(doubleArrayOf(w, 42.0, e, 42.0, e, 44.0, w, 44.0)) }
        val r3 = OfflineRouter()
        graphs.forEach { (k, g) -> r3.open(k, g) }
        r3.locator = { p -> regionOf(p.lon) }
        r3.outlineOf = { id -> when (id) { "A" -> rect(0.0, 1.0); "B" -> rect(1.0, 2.0); else -> rect(2.0, 3.0) } }
        val viaOutline = (r3.route(from, to, TravelMode.CAR) as RouteResult.Success).route
        assertEquals(r.distanceMeters, viaOutline.distanceMeters, 1.0)
        val pl3 = (gwField.get(r3) as MultiRegionPlanner).gateways()
        assertEquals(gws.toSet(), pl3.toSet())

        // Carte du milieu absente : pas d'itinéraire, et elle est signalée comme manquante
        val r2 = OfflineRouter()
        r2.open("A", graphs["A"]!!); r2.open("C", graphs["C"]!!)
        r2.locator = { p -> regionOf(p.lon).takeIf { it != "B" } }
        assertTrue(r2.route(from, to, TravelMode.CAR) is RouteResult.Failure)
        assertEquals(listOf("B"), MissingMaps.along(from, to, { p -> listOf(regionOf(p.lon)) }, setOf("A", "C")))
        assertNull(r2.routeOptions(from, to, TravelMode.CAR).routes.firstOrNull())
    }
}

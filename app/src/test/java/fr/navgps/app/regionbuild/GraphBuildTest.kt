package fr.navgps.app.regionbuild

import fr.navgps.app.core.LatLon
import fr.navgps.app.routing.OfflineRouter
import fr.navgps.app.routing.RouteResult
import fr.navgps.app.routing.TravelMode
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GraphBuildTest {
    private val pbf = File(System.getProperty("user.home"), "testdata/andorra.osm.pbf")
    private val dir = File(System.getProperty("java.io.tmpdir"), "gb-test").apply { deleteRecursively(); mkdirs() }

    private fun check(graph: File) {
        val r = OfflineRouter()
        assertTrue(r.open("t", graph))
        for (m in TravelMode.entries) {
            val res = r.route(LatLon(42.5065, 1.5218), LatLon(42.5450, 1.5150), m)
            println("$m -> " + when (res) { is RouteResult.Success -> "%.1f km, %d manœuvres".format(res.route.distanceMeters / 1000, res.route.maneuvers.size); is RouteResult.Failure -> res.message })
            assertTrue(res is RouteResult.Success)
        }
        r.closeAll()
    }

    @Test fun bboxAndSingle() {
        println("bbox " + PbfTools.bbox(pbf)?.toList())
        val g = File(dir, "g1")
        val t = System.currentTimeMillis()
        GraphBuild.build(pbf, g)
        val rt = Runtime.getRuntime()
        println("import ${System.currentTimeMillis() - t} ms, heap utilisé ${(rt.totalMemory() - rt.freeMemory()) shr 20} Mo, fichiers " + g.list()?.sorted())
        check(g)
    }

    @Test fun mergedWithDuplicates() {
        val copy = File(dir, "copy.osm.pbf"); pbf.copyTo(copy, true)
        val merged = File(dir, "merged.osm.pbf")
        PbfTools.merge(listOf(pbf, copy), merged)
        println("fusion ${merged.length()} octets")
        val g = File(dir, "g2")
        GraphBuild.build(merged, g)
        check(g)
    }

    @Test fun mergedPartialOverlap() {
        val a = File(dir, "a.osm.pbf"); val b = File(dir, "b.osm.pbf")
        PbfTools.subset(pbf, a) { r, id -> if (r == 0) id % 3 != 0L else id % 2 == 0L }
        PbfTools.subset(pbf, b) { r, id -> if (r == 0) id % 3 != 1L else id % 2 == 1L || id % 5 == 0L }
        val merged = File(dir, "merged2.osm.pbf")
        PbfTools.merge(listOf(a, b), merged)
        println("fusion partielle : ${a.length()} + ${b.length()} -> ${merged.length()}, doublons retirés ${PbfTools.lastMergeRemoved}")
        val g = File(dir, "g3")
        GraphBuild.build(merged, g)
        check(g)
    }
}

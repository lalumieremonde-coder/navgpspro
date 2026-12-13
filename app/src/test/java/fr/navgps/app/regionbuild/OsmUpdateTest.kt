package fr.navgps.app.regionbuild

import com.graphhopper.reader.ReaderNode
import com.graphhopper.reader.ReaderRelation
import com.graphhopper.reader.ReaderWay
import com.graphhopper.reader.osm.OSMInputFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OsmUpdateTest {
    private val pbf = File(System.getProperty("user.home"), "testdata/andorra.osm.pbf")
    private val dir = File(System.getProperty("java.io.tmpdir"), "maj-test").apply { deleteRecursively(); mkdirs() }

    private fun readAll(f: File, each: (Any) -> Unit) {
        OSMInputFile(f).setWorkerThreads(1).open().use { input -> while (true) each(input.next ?: break) }
    }

    @Test fun replicationState() {
        val st = OsmUpdates.parseState("#Sat Dec 13 20:21:02 UTC 2026\nsequenceNumber=4123\ntimestamp=2026-12-12T20\\:21\\:02Z\n")!!
        assertEquals(4123L, st.sequence); assertEquals("2026-12-12", st.date)
        assertEquals("https://download.geofabrik.de/europe/france/midi-pyrenees-updates/000/004/123.osc.gz",
            OsmUpdates.diffUrl("europe/france/midi-pyrenees", 4123))
        val a = mapOf("x" to OsmUpdates.State(100, ""), "y" to OsmUpdates.State(50, ""))
        assertEquals(7, OsmUpdates.pendingDiffs(a, mapOf("x" to OsmUpdates.State(103, ""), "y" to OsmUpdates.State(54, ""))))
        assertNull(OsmUpdates.pendingDiffs(a, mapOf("x" to OsmUpdates.State(400, ""))))       // trop ancien : extrait complet
        assertNull(OsmUpdates.pendingDiffs(emptyMap(), mapOf("x" to OsmUpdates.State(101, "")))) // rien de gardé
        val f = File(dir, "state.txt"); OsmUpdates.writeLocal(f, a)
        assertEquals(a, OsmUpdates.readLocal(f))
    }

    @Test fun xmlScanner() {
        val set = OsmChangeSet()
        set.read("""<?xml version='1.0' encoding='UTF-8'?>
            <osmChange version="0.6" generator="test">
            <modify><node id="5" version="3" lat="42.5" lon="1.5"><tag k="name" v="L&apos;Arbre &amp; &#233;t&#xE9;"/></node></modify>
            <delete><way id="7" version="4"/></delete>
            <create><relation id="9" version="1"><member type="way" ref="7" role="outer"/><tag k="type" v="multipolygon"/></relation></create>
            </osmChange>""".reader())
        assertEquals(3, set.size)
        val n = set.elements(0).single()
        assertEquals("L'Arbre & été", n.tags[1]); assertEquals(42.5, n.lat, 0.0)
        assertEquals(1, set.deleted(1))
        val r = set.elements(2).single()
        assertEquals(1, r.memberTypes.single()); assertEquals("outer", r.memberRoles.single())
        // Version plus ancienne ignorée ; à version égale, présent > supprimé
        set.put(0, 5, 2, null); assertEquals(1, set.elements(0).size)
        set.put(1, 7, 4, OsmChangeSet.Element(1, 7, 4, arrayOf("highway", "primary"), refs = longArrayOf(1, 2)))
        assertEquals(1, set.elements(1).size)
    }

    @Test fun applyDailyChanges() {
        println("réplication : ${PbfTools.replication(pbf)}")
        // Un chemin routier, un nœud étiqueté isolé à supprimer
        var way: ReaderWay? = null
        var lone: ReaderNode? = null
        val wayNodes = HashSet<Long>()
        var nodes = 0; var ways = 0; var rels = 0
        readAll(pbf) { e ->
            when (e) {
                is ReaderWay -> { ways++; for (i in 0 until e.nodes.size()) wayNodes += e.nodes.get(i)
                    if (way == null && e.getTag("highway", "") == "residential" && e.nodes.size() >= 3) way = e }
                is ReaderNode -> nodes++
                is ReaderRelation -> rels++
            }
        }
        readAll(pbf) { e -> if (lone == null && e is ReaderNode && e.hasTags() && e.getTag("amenity", "") != "" && e.id !in wayNodes) lone = e }
        val w = way!!; val l = lone!!
        val first = w.nodes.get(0)
        val nd = (0 until w.nodes.size()).joinToString("") { "<nd ref=\"${w.nodes.get(it)}\"/>" }
        val osc = File(dir, "jour.osc")
        osc.writeText("""<?xml version='1.0' encoding='UTF-8'?>
            <osmChange version="0.6">
            <create><node id="9000000001" version="1" lat="42.5063" lon="1.5219"><tag k="amenity" v="fuel"/><tag k="fuel:lpg" v="yes"/><tag k="name" v="Station Test"/></node></create>
            <modify><way id="${w.id}" version="999">$nd<tag k="highway" v="residential"/><tag k="name" v="Rue Modifiée &amp; Test"/></way></modify>
            <delete><node id="${l.id}" version="999"/></delete>
            </osmChange>""")
        val set = OsmChangeSet().apply { osc.inputStream().use { read(it) } }
        assertEquals(1, set.roadChanges())
        val out = File(dir, "maj.osm.pbf")
        PbfTools.applyChanges(pbf, set, out)
        println("avant ${pbf.length()} octets, après ${out.length()}")

        var n2 = 0; var w2 = 0; var r2 = 0
        var station: ReaderNode? = null; var deleted = false; val seenWay = ArrayList<ReaderWay>()
        var lastRank = 0; var ordered = true
        readAll(out) { e ->
            val rank = when (e) { is ReaderNode -> 0; is ReaderWay -> 1; is ReaderRelation -> 2; else -> -1 }
            if (rank in 0..2) { if (rank < lastRank) ordered = false; lastRank = rank }
            when (e) {
                is ReaderNode -> { n2++; if (e.id == 9000000001L) station = e; if (e.id == l.id) deleted = true
                    if (e.id == first) assertTrue(true) }
                is ReaderWay -> { w2++; if (e.id == w.id) seenWay += e }
                is ReaderRelation -> r2++
            }
        }
        assertTrue("nœuds, puis chemins, puis relations", ordered)
        assertEquals(nodes, n2); assertEquals(ways, w2); assertEquals(rels, r2)
        assertEquals("Station Test", station!!.getTag("name", "")); assertEquals("yes", station!!.getTag("fuel:lpg", ""))
        assertEquals(42.5063, station!!.lat, 1e-7)
        assertTrue(!deleted)
        assertEquals("Rue Modifiée & Test", seenWay.single().getTag("name", ""))
        assertEquals(w.nodes.size(), seenWay.single().nodes.size())
        assertNull(seenWay.single().getTag("oneway", null as String?))

        // Le fichier mis à jour reste utilisable : réseau routier, stations (GPL)
        if (fr.navgps.app.routing.PyValhalla.available()) {
        val g = fr.navgps.app.routing.PyValhalla.buildTiles(out, File(dir, "valhalla"))
        val r = fr.navgps.app.routing.OfflineRouter { d -> fr.navgps.app.routing.PyValhalla.Engine(d) }
        assertTrue(r.openDataset("t", g))
        assertTrue(r.route(fr.navgps.app.core.LatLon(42.5065, 1.5218), fr.navgps.app.core.LatLon(42.5450, 1.5150), fr.navgps.app.routing.TravelMode.CAR) is fr.navgps.app.routing.RouteResult.Success)
        r.closeAll()
        }
        val recs = ArrayList<String>()
        fr.navgps.app.regionbuild.JunctionBuild(out) { kind, _, _, _, value -> if (kind == "fuel") recs += value }.run()
        assertTrue(recs.any { it.startsWith("Station Test|FG") })
    }
}

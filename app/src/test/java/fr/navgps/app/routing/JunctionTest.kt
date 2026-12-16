package fr.navgps.app.routing

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import fr.navgps.app.navigation.InstructionPhrases
import fr.navgps.app.regionbuild.GraphBuild
import fr.navgps.app.regionbuild.JunctionBuild
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class JunctionTest {
    private fun upcomingStopsForTest(r: Route, info: RouteInfo) = fr.navgps.app.ui.map.upcomingStops(r, info, 0.0)

    @Test fun laneSelection() {
        val l = LaneLogic.select("left|through|through;right", ManeuverType.LEFT)!!
        assertEquals(listOf(true, false, false), l.map { it.active })
        assertEquals("prenez la voie de gauche", LaneLogic.phrase(l))
        val r = LaneLogic.select("left|through|through;right|right", ManeuverType.RIGHT)!!
        assertEquals(listOf(false, false, true, true), r.map { it.active })
        assertEquals("utilisez l'une des deux voies de droite", LaneLogic.phrase(r))
        // Bifurcation d'autoroute : « restez à gauche » = voies tout droit
        val k = LaneLogic.select("through|through|slight_right", ManeuverType.KEEP_LEFT)!!
        assertEquals(listOf(true, true, false), k.map { it.active })
        // Voies vides = tout droit ; toutes les voies conviennent -> pas de schéma
        assertNull(LaneLogic.select("|", ManeuverType.CONTINUE))
        assertNull(LaneLogic.select("left|right", ManeuverType.ROUNDABOUT))
        val m = LaneLogic.select("left|through|right", ManeuverType.CONTINUE)!!
        assertEquals("prenez la voie du milieu", LaneLogic.phrase(m))
    }

    @Test fun phrasesWithDestinationAndLanes() {
        val p = InstructionPhrases()
        val ra = Maneuver(ManeuverType.ROUNDABOUT, "D 820", "", 100.0, LatLon(0.0, 0.0), 2, destination = "A61 · Toulouse")
        val txt = p.inDistance(ra, 300.0)
        println(txt)
        assertTrue(txt.contains("deuxième sortie, direction A 61, Toulouse, sur la D 820"))
        val left = Maneuver(ManeuverType.LEFT, "", "", 100.0, LatLon(0.0, 0.0),
            lanes = LaneLogic.select("left|through|through", ManeuverType.LEFT))
        val t2 = p.inDistance(left, 300.0, withLanes = true)
        println(t2)
        assertTrue(t2.endsWith("Prenez la voie de gauche."))
    }

    /**
     * Carrefour et rond-point synthétiques (les extraits de test disponibles hors ligne n'ont pas
     * de turn:lanes) : extraction, graphe, itinéraire, puis voies et directions sur les manœuvres.
     */
    @Test fun syntheticJunctionAndRoundabout() {
        val dir = File(System.getProperty("java.io.tmpdir"), "jt-synth").apply { deleteRecursively(); mkdirs() }
        val osm = File(dir, "synth.osm")
        val nodes = LinkedHashMap<Long, LatLon>()
        fun n(id: Long, lat: Double, lon: Double) { nodes[id] = LatLon(lat, lon) }
        // Carrefour J : approche depuis le sud avec 3 voies
        n(1, 43.6000, 1.4400); n(2, 43.6015, 1.4400); n(3, 43.6030, 1.4400)      // S -> J(3)
        n(4, 43.6030, 1.4380); n(5, 43.6030, 1.4360)                              // ouest
        n(6, 43.6045, 1.4400); n(7, 43.6060, 1.4400)                              // nord
        n(8, 43.6030, 1.4420); n(9, 43.6030, 1.4440)                              // est
        // Rond-point centré (43.6100, 1.4500), rayon ~30 m, sens antihoraire
        val cLat = 43.6100; val cLon = 1.4500; val rLat = 0.00027; val rLon = 0.00037
        val ring = (0 until 8).map { k -> 100L + k }
        for ((k, id) in ring.withIndex()) {
            val ang = Math.toRadians(270.0 + 45.0 * k)
            n(id, cLat + rLat * Math.sin(ang), cLon + rLon * Math.cos(ang))
        }
        // ring[0]=S, ring[2]=E, ring[4]=N, ring[6]=W
        n(7, 43.6060, 1.4400) // déjà défini : relie le carrefour au rond-point
        n(20, 43.6080, 1.4500)                                                    // approche sud du rond-point
        n(21, 43.6100, 1.4530); n(22, 43.6100, 1.4560)                            // sortie est (1re)
        n(23, 43.6125, 1.4500); n(24, 43.6150, 1.4500)                            // sortie nord (2e)
        n(25, 43.6100, 1.4470); n(26, 43.6100, 1.4440)                            // sortie ouest (3e)
        val ways = listOf(
            listOf(1L, 2, 3) to mapOf("highway" to "primary", "oneway" to "yes", "name" to "Avenue Sud", "maxspeed" to "50", "turn:lanes" to "left|through|through;right"),
            listOf(3L, 4, 5) to mapOf("highway" to "primary", "name" to "Route de l'Ouest", "destination" to "Toulouse;Colomiers", "destination:ref" to "A61"),
            listOf(3L, 6, 7) to mapOf("highway" to "primary", "name" to "Avenue Nord"),
            listOf(3L, 8, 9) to mapOf("highway" to "primary", "name" to "Rue Est"),
            listOf(7L, 20, ring[0]) to mapOf("highway" to "primary", "name" to "Avenue Nord", "toll" to "yes"),
            (ring + ring[0]) to mapOf("highway" to "primary", "junction" to "roundabout"),
            listOf(ring[2], 21, 22) to mapOf("highway" to "secondary", "name" to "D 1", "destination" to "Castres"),
            listOf(ring[4], 23, 24) to mapOf("highway" to "secondary", "name" to "D 988", "destination" to "Albi"),
            listOf(ring[6], 25, 26) to mapOf("highway" to "secondary", "name" to "D 2", "destination" to "Auch"),
        )
        osm.printWriter().use { w ->
            w.println("<?xml version='1.0' encoding='UTF-8'?><osm version='0.6' generator='test'>")
            for ((id, p) in nodes) w.println("<node id='$id' version='1' lat='${p.lat}' lon='${p.lon}'/>")
            // Radar sur l'avenue Sud, station sur la route de l'Ouest, aire loin de tout
            w.println("<node id='900' version='1' lat='43.6020' lon='1.44005'><tag k='highway' v='speed_camera'/><tag k='maxspeed' v='50'/></node>")
            w.println("<node id='901' version='1' lat='43.6031' lon='1.4370'><tag k='amenity' v='fuel'/><tag k='name' v='Relais Ouest'/><tag k='brand' v='TotalEnergies'/><tag k='fuel:lpg' v='yes'/></node>")
            // Borne à côté de la station (fusionnée : « E » sur la station) et borne seule sur l'avenue Sud
            w.println("<node id='906' version='1' lat='43.6031' lon='1.4372'><tag k='amenity' v='charging_station'/><tag k='capacity' v='2'/><tag k='socket:type2' v='2'/><tag k='socket:type2:output' v='22 kW'/></node>")
            w.println("<node id='907' version='1' lat='43.6010' lon='1.44012'><tag k='amenity' v='charging_station'/><tag k='name' v='Borne Sud'/><tag k='socket:type2_combo' v='1'/><tag k='charging_station:output' v='50 kW'/></node>")
            w.println("<node id='904' version='1' lat='43.6028' lon='1.4375'><tag k='highway' v='rest_area'/><tag k='name' v='Aire de l&apos;Ouest'/><tag k='toilets' v='yes'/></node>")
            w.println("<node id='905' version='1' lat='43.6027' lon='1.4376'><tag k='leisure' v='picnic_table'/></node>")
            w.println("<node id='903' version='1' lat='43.6070' lon='1.4450'><tag k='barrier' v='toll_booth'/></node>")
            w.println("<node id='902' version='1' lat='43.5000' lon='1.3000'><tag k='highway' v='rest_area'/></node>")
            ways.forEachIndexed { i, (nds, tags) ->
                w.println("<way id='${1000 + i}' version='1'>")
                nds.forEach { w.println("<nd ref='$it'/>") }
                tags.forEach { (k, v) -> w.println("<tag k='$k' v=\"${v.replace("'", "&apos;")}\"/>") }
                w.println("</way>")
            }
            w.println("</osm>")
        }
        val recs = ArrayList<JunctionRec>()
        JunctionBuild(osm) { kind, lat, lon, bearing, value -> recs += JunctionRec(kind, lat, lon, bearing, value) }.run()
        recs.forEach { println("  $it") }
        assertEquals(1, recs.count { it.kind == "lanes" })
        assertEquals(4, recs.count { it.kind == "dest" })
        assertEquals(1, recs.count { it.kind == "camera" && it.value == "50" })
        assertEquals("Relais Ouest (TotalEnergies)|FGE|2 points · 22 kW · Type 2", recs.single { it.kind == "fuel" }.value)
        assertEquals("Borne Sud|E|50 kW · CCS", recs.single { it.kind == "charging" }.value)
        val lookup = JunctionLookup { kind, p, radius -> recs.filter { it.kind == kind && Geo.distance(p, LatLon(it.lat, it.lon)) <= radius } }

        val g = File(dir, "graph")
        val cfg = GraphHopperSetup.config(g.absolutePath, listOf("car")).apply {
            putObject("datareader.file", osm.absolutePath)
            putObject("prepare.min_network_size", 0)
        }
        com.graphhopper.GraphHopper().init(cfg).apply { importOrLoad(); close() }
        val router = OfflineRouter()
        assertTrue(router.open("t", g))
        router.setJunctions("t", lookup)
        val phrases = InstructionPhrases()

        // 1. À gauche au carrefour : voie de gauche + direction A61 · Toulouse
        val r1 = (router.route(LatLon(43.6001, 1.4400), LatLon(43.6030, 1.4362), TravelMode.CAR) as RouteResult.Success).route
        r1.maneuvers.forEach { println("  1: ${it.type} ${it.streetName} lanes=${it.lanes} dest=${it.destination}") }
        val left = r1.maneuvers.first { it.type == ManeuverType.LEFT }
        assertEquals(listOf(true, false, false), left.lanes!!.map { it.active })
        assertEquals("A61 · Toulouse, Colomiers", left.destination)
        println("  -> " + phrases.inDistance(left, 300.0, withLanes = true))

        // Infos du trajet : radar et station le long de l'itinéraire, aire lointaine ignorée
        val info = RouteInfoCalc.compute(r1, lookup)
        println("  infos : ${info.shares} radars=${info.cameras} stations=${info.fuel} aires=${info.areas}")
        assertEquals(1, info.cameras.size); assertEquals(1, info.fuel.size); assertEquals(1, info.areas.size)
        assertEquals("Aire de l'Ouest", info.areas.single().name); assertEquals("FGETP", info.areas.single().services) // la station voisine compte aussi
        assertTrue(info.fuel.single().hasLpg && info.fuel.single().hasCharging)
        assertEquals("2 points · 22 kW · Type 2", info.fuel.single().detail)
        assertEquals("Borne Sud", info.charging.single().name)
        assertTrue(info.nearbyLpg.isEmpty() && info.nearbyCharging.isEmpty())
        val next = upcomingStopsForTest(r1, info)
        assertEquals(3, next.size)
        assertEquals(r1.distanceMeters, info.shares.sumOf { it.meters }, 5.0)
        assertTrue(r1.maxSpeeds.any { it.value == "50" })

        // Guidage : limite affichée, alerte radar puis alerte de vitesse
        // Mode zones de danger (France) : jamais de distance au radar
        val engZ = fr.navgps.app.navigation.NavigationEngine(r1).also { it.cameras = info.cameras; it.simulated = true }
        val saidZ = ArrayList<String>(); var beeps = 0; var zoneSeen = false
        var dz = 0.0
        while (dz < 400) {
            val out = engZ.update(fr.navgps.app.navigation.Fix(Geo.pointAt(r1.points, r1.cumulative, dz), 0f, 10f, 4f, (dz * 100).toLong())) {
                if (it is fr.navgps.app.navigation.NavEvent.Speak) saidZ += it.text
                if (it is fr.navgps.app.navigation.NavEvent.Beep) beeps++
            }
            if (out.dangerZoneRemaining != null) zoneSeen = true
            assertNull(out.nextCameraMeters)
            dz += 20
        }
        println("  zones : $saidZ, bips=$beeps")
        assertTrue(zoneSeen && beeps == 1 && saidZ.any { it.startsWith("Zone de danger") } && saidZ.none { it.startsWith("Radar") })

        val eng = fr.navgps.app.navigation.NavigationEngine(r1).also { it.dangerZoneMode = false; it.cameras = info.cameras; it.simulated = true; it.speedTolerance = 5 }
        val said = ArrayList<String>()
        var t = 0L
        var limitSeen: Int? = null
        var d = 0.0
        while (d < 200) {
            val p = Geo.pointAt(r1.points, r1.cumulative, d)
            val out = eng.update(fr.navgps.app.navigation.Fix(p, 0f, 20f /* 72 km/h */, 4f, t)) { if (it is fr.navgps.app.navigation.NavEvent.Speak) said += it.text }
            if (out.speedLimitKmh != null) limitSeen = out.speedLimitKmh
            d += 20; t += 1000
        }
        println("  annonces : $said")
        assertEquals(50, limitSeen)
        assertTrue(said.any { it.startsWith("Radar dans") && it.contains("contrôle à 50") })
        assertTrue(said.any { it == "Attention, vitesse limitée à 50." })

        // 2. À droite : voie de droite (through;right)
        val r2 = (router.route(LatLon(43.6001, 1.4400), LatLon(43.6030, 1.4438), TravelMode.CAR) as RouteResult.Success).route
        val right = r2.maneuvers.first { it.type == ManeuverType.RIGHT }
        assertEquals(listOf(false, false, true), right.lanes!!.map { it.active })
        // GPL hors trajet : la station de la route de l'Ouest est proposée « à proximité », avec le chemin pour y aller
        val info2 = RouteInfoCalc.compute(r2, lookup, cityNear = { "Toulouse" })
        assertTrue(info2.lpgOnRoute.isEmpty())
        assertEquals(1, info2.chargingOnRoute.size)
        val near = info2.nearbyLpg.single()
        assertEquals("Relais Ouest (TotalEnergies)", near.name); assertEquals("Toulouse", near.city)
        assertTrue(near.offsetMeters in 120.0..400.0)
        val access = (router.route(Geo.pointAt(r2.points, r2.cumulative, 0.0), near.location, TravelMode.CAR) as RouteResult.Success).route
        val rb = fr.navgps.app.roadbook.RoadbookBuilder.build(r2, info2, "Avenue Sud", "Rue Est",
            nearby = listOf(fr.navgps.app.roadbook.NearbyAccess(near, access, 0.0)))
        val det = rb.detours.single()
        det.steps.forEach { println("  accès : ${it.text} / ${it.detail} / ${it.thenMeters}") }
        println("  ${det.leave} ${det.access} ${det.info}")
        assertTrue(det.steps.any { it.text.contains("gauche") })
        assertTrue(det.steps.last().text.startsWith("Arrivée"))
        assertTrue(rb.detourIntro.single().startsWith("Aucune station GPL"))
        File(System.getProperty("java.io.tmpdir"), "carnet-gpl.pdf").writeBytes(fr.navgps.app.roadbook.RoadbookPdf.render(rb))

        // 3. Rond-point, 2e sortie : direction Albi
        val r3 = (router.route(LatLon(43.6046, 1.4400), LatLon(43.6148, 1.4500), TravelMode.CAR) as RouteResult.Success).route
        r3.maneuvers.forEach { println("  3: ${it.type} exit=${it.exitNumber} angle=${it.turnAngle} ${it.streetName} dest=${it.destination}") }
        val ra = r3.maneuvers.first { it.type == ManeuverType.ROUNDABOUT }
        // Pictogramme : 2e sortie en face ; 1re à droite ; 3e à gauche
        assertTrue(kotlin.math.abs(ra.turnAngle!!) <= 20)
        val east = (router.route(LatLon(43.6046, 1.4400), LatLon(43.6100, 1.4560), TravelMode.CAR) as RouteResult.Success).route
            .maneuvers.first { it.type == ManeuverType.ROUNDABOUT }
        val west = (router.route(LatLon(43.6046, 1.4400), LatLon(43.6100, 1.4440), TravelMode.CAR) as RouteResult.Success).route
            .maneuvers.first { it.type == ManeuverType.ROUNDABOUT }
        println("  angles : est=${east.turnAngle} ouest=${west.turnAngle}")
        assertTrue(east.turnAngle!! in 60..120); assertTrue(west.turnAngle!! in -120..-60)
        // Péages : tronçon payant 7 -> 20 -> rond-point (environ 1 km), aucun sur le trajet 1
        assertTrue(recs.count { it.kind == "toll" } >= 4)
        val toll3 = RouteInfoCalc.compute(r3, lookup).tollMeters!!
        println("  péage r3 : $toll3 m")
        assertTrue(toll3 in 800.0..1200.0)
        assertEquals(1, RouteInfoCalc.compute(r3, lookup).tollBooths)
        // Barrière détaillée : ville donnée par la recherche, km payants avant elle, prix estimé
        val t3 = RouteInfoCalc.compute(r3, lookup, cityNear = { "Albi" })
        val stop = t3.tolls.single()
        assertEquals("Albi", stop.city)
        // Tous les km payants sont rattachés à une barrière : la somme des prix égale le total
        assertEquals(t3.tollMeters!!, t3.tolls.sumOf { it.tollMetersBefore }, 1.0)
        assertTrue(stop.atMeters > 0 && stop.atMeters <= r3.distanceMeters)
        assertEquals("Péage d'Albi", TripFacts.tollTitle(stop.copy(name = "")))
        println("  barrière : km ${stop.atMeters / 1000}, payant avant ${stop.tollMetersBefore} m, total ≈ ${t3.tollCost(0.11)} €")
        assertEquals(0.0, RouteInfoCalc.compute(r1, lookup).tollMeters!!, 1.0)
        assertEquals(2, ra.exitNumber)
        assertEquals("Albi", ra.destination)
        println("  -> " + phrases.inDistance(ra, 300.0, withLanes = true))
        router.closeAll()
    }
}

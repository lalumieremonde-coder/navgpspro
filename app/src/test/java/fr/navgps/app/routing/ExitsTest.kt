package fr.navgps.app.routing

import fr.navgps.app.core.LatLon
import fr.navgps.app.navigation.InstructionPhrases
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sorties d'autoroute (cas du périphérique de Toulouse vers Ramonville / Castanet) et annonce de départ. */
class ExitsTest {
    private fun man(type: Int, begin: Int, text: String, streets: List<String> = emptyList(), toward: List<String> = emptyList(),
                    branch: List<String> = emptyList(), number: String? = null) = JSONObject().apply {
        put("type", type); put("begin_shape_index", begin); put("instruction", text)
        if (streets.isNotEmpty()) put("street_names", JSONArray(streets))
        if (toward.isNotEmpty() || branch.isNotEmpty() || number != null) put("sign", JSONObject().apply {
            fun arr(l: List<String>) = JSONArray().apply { l.forEach { put(JSONObject().put("text", it)) } }
            if (toward.isNotEmpty()) put("exit_toward_elements", arr(toward))
            if (branch.isNotEmpty()) put("exit_branch_elements", arr(branch))
            if (number != null) put("exit_number_elements", arr(listOf(number)))
        })
    }

    @Test fun exitsAreHighlighted() {
        // Ligne droite vers l'est, un point tous les ~100 m
        val pts = (0..40).map { LatLon(43.55, 1.40 + it * 0.00125) }
        val maneuvers = JSONArray().apply {
            put(man(1, 0, "Conduisez vers l'est.", listOf("A 61 / E 09 / Périphérique Intérieur")))
            put(man(23, 10, "Gardez la droite pour prendre A 620.", branch = listOf("A 620"), number = "19"))
            put(man(24, 11, "Gardez la gauche vers Carcassonne/Ramonville/Castanet.", toward = listOf("Carcassonne", "Ramonville", "Castanet")))
            put(man(24, 20, "Gardez la gauche pour rester sur A 620.", listOf("A 620"), toward = listOf("Montaudran")))
            put(man(20, 30, "Prenez la sortie vers Ramonville.", toward = listOf("Ramonville")))
            put(man(4, 40, "Vous êtes arrivé."))
        }
        val trip = JSONObject().put("legs", JSONArray().put(JSONObject().put("shape", Polyline6.encode(pts)).put("maneuvers", maneuvers)))
            .put("summary", JSONObject().put("length", 4.0).put("time", 200.0))
        val t = ValhallaJson.parseTrip(trip, false)
        val types = t.maneuvers.map { it.type }
        println(t.maneuvers.joinToString("\n") { "${it.type} ${it.exitRef} ${it.destination}" })
        assertEquals(ManeuverType.EXIT_RIGHT, types[1])
        assertEquals("19", t.maneuvers[1].exitRef)
        // Les directions de la fourche qui suit sont annoncées dès la sortie
        assertTrue(t.maneuvers[1].destination!!.contains("Ramonville"))
        // Une fois engagé, « restez à gauche » reste une simple consigne de voie
        assertEquals(ManeuverType.KEEP_LEFT, types[2])
        assertEquals(ManeuverType.KEEP_LEFT, types[3])
        assertEquals(ManeuverType.EXIT_RIGHT, types[4])
        val p = InstructionPhrases()
        val said = p.inDistance(t.maneuvers[1], 800.0)
        println(said)
        assertTrue(said.startsWith("Dans 800 mètres, prenez la sortie numéro 19"))
        assertTrue(said.contains("Ramonville"))
        assertTrue(fr.navgps.app.roadbook.RoadbookBuilder.instruction(t.maneuvers[1]).startsWith("SORTIE 19"))
    }

    @Test fun startAnnouncementHasDestinationAndArrival() {
        val pts = listOf(LatLon(43.9, 2.1), LatLon(43.6, 1.4))
        val r = Route(TravelMode.CAR, pts, doubleArrayOf(0.0, 80_000.0), 80_000.0, 3_600_000L, emptyList(), "x")
        val now = java.util.Calendar.getInstance().apply { set(2026, 11, 14, 10, 20, 0) }.timeInMillis
        val s = InstructionPhrases().start(r, null, 0.0, "2 Rue Hermès à Ramonville-Saint-Agne", now)
        println(s)
        assertEquals("C'est parti vers 2 Rue Hermès à Ramonville-Saint-Agne. Trajet de 80 kilomètres, environ 1 heure, arrivée prévue vers 11 heures 20.", s)
    }

    @Test fun carDurationsAreLonger() {
        val e = listOf(ValhallaJson.Edge(1, "motorway", 130, 50_000.0, 130.0, true), ValhallaJson.Edge(2, "residential", 50, 2_000.0, 40.0, false))
        val f = ValhallaJson.carFactor(e)
        assertTrue(f > 1.10 && f < 1.15)
    }
}

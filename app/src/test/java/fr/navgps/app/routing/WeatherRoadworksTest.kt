package fr.navgps.app.routing

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherRoadworksTest {

    private fun route(pts: List<LatLon>): Route {
        val c = Geo.cumulative(pts)
        val total = c.last()
        val m = listOf(
            Maneuver(ManeuverType.DEPART, "", "Départ", 0.0, pts.first(), 0),
            Maneuver(ManeuverType.ARRIVE, "", "Arrivée", total, pts.last(), 0),
        )
        return Route(TravelMode.CAR, pts, c, total, (total / 25.0 * 1000).toLong(), m, "test")
    }

    private fun sample(at: Double, code: Int = 0, t: Double = 10.0, p: Double = 0.0, g: Double = 10.0, v: Double = 30_000.0, s: Double = 0.0) =
        WeatherSample(at, LatLon(43.6, 1.44), 0, code, t, p, g, v, s, null).let { it.copy(kind = RouteWeatherCheck.classify(it)) }

    @Test fun classifyCodes() {
        assertNull(sample(0.0).kind)
        assertEquals(WeatherKind.STORM, sample(0.0, code = 95).kind)
        assertEquals(WeatherKind.SNOW, sample(0.0, code = 73).kind)
        assertEquals(WeatherKind.ICE, sample(0.0, code = 61, t = -1.0, p = 0.5).kind)
        assertEquals(WeatherKind.FOG, sample(0.0, code = 45).kind)
        assertEquals(WeatherKind.FOG, sample(0.0, v = 300.0).kind)
        assertEquals(WeatherKind.HEAVY_RAIN, sample(0.0, code = 65, p = 6.0).kind)
        assertEquals(WeatherKind.WIND, sample(0.0, g = 85.0).kind)
        assertEquals(WeatherKind.RAIN, sample(0.0, code = 61, p = 0.8).kind)
        assertNull("bruine légère", sample(0.0, code = 51, p = 0.1).kind)
    }

    @Test fun zonesMergeNeighbours() {
        val s = listOf(sample(0.0), sample(10_000.0, code = 61, p = 1.0), sample(20_000.0, code = 63, p = 2.0), sample(30_000.0), sample(40_000.0, code = 45))
        val z = RouteWeatherCheck.zones(s)
        assertEquals(2, z.size)
        assertEquals(WeatherKind.RAIN, z[0].kind)
        assertEquals(5_000.0, z[0].startMeters, 0.1)
        assertEquals(25_000.0, z[0].endMeters, 0.1)
        assertEquals(WeatherKind.FOG, z[1].kind)
        assertEquals(35_000.0, z[1].startMeters, 0.1)
        assertTrue(z[0].detail.contains("mm/h"))
    }

    /** Réponse réelle d'Open-Meteo pour 2 points (Toulouse, Rodez). */
    @Test fun analyseRealResponse() {
        val json = javaClass.classLoader!!.getResource("openmeteo-sample.json")!!.readText()
        val pts = listOf(LatLon(43.6, 1.44), LatLon(44.35, 2.57))
        val first = Regex("\"time\":\\[(\\d+)").find(json)!!.groupValues[1].toLong() * 1000
        val w = RouteWeatherCheck.analyse(json, listOf(0.0, 120_000.0), pts, listOf(first + 3_600_000, first + 5 * 3_600_000), first, now = first)
        assertEquals(2, w.samples.size)
        assertNotNull(w.minTemp)
        assertTrue(w.minTemp!! > -40 && w.maxTemp!! < 50)
        assertTrue(w.summary.isNotBlank())
        // L'URL envoie seulement les positions
        val u = RouteWeatherCheck.url(pts, 2)
        assertTrue(u.startsWith("https://api.open-meteo.com/v1/forecast?latitude=43.6000,44.3500&longitude=1.4400,2.5700"))
    }

    @Test fun samplePointsEvery10km() {
        val r = route(listOf(LatLon(43.6, 1.44), LatLon(44.35, 2.57)))
        val a = RouteWeatherCheck.samplePoints(r)
        assertEquals(0.0, a.first(), 0.0)
        assertEquals(r.distanceMeters, a.last(), 0.1)
        assertTrue(a.size in 12..16)
    }

    @Test fun roadworkBoxesStayUnderTomTomLimit() {
        val pts = (0..200).map { LatLon(43.6 + it * 0.02, 1.44 + it * 0.015) } // ~550 km
        val r = route(pts)
        val boxes = RoadworksCheck.boxes(r)
        assertTrue(boxes.size in 2..15)
        for (b in boxes) {
            val h = (b[3] - b[1]) * 111.0
            val w = (b[2] - b[0]) * 111.0 * kotlin.math.cos(Math.toRadians((b[1] + b[3]) / 2))
            assertTrue("rectangle ${w * h} km²", w * h < 10_000)
        }
        // Tous les points du trajet sont couverts
        for (p in pts) assertTrue(boxes.any { b -> p.lon >= b[0] && p.lon <= b[2] && p.lat >= b[1] && p.lat <= b[3] })
    }

    @Test fun roadworkParsedOntoRoute() {
        val r = route(listOf(LatLon(43.60, 1.40), LatLon(43.60, 1.50)))
        val json = """{"incidents":[
            {"type":"Feature","geometry":{"type":"LineString","coordinates":[[1.45,43.6],[1.46,43.6]]},
             "properties":{"iconCategory":9,"events":[{"description":"Travaux","code":701}],"from":"Balma","to":"Quint","length":800,"roadNumbers":["D112"]}},
            {"type":"Feature","geometry":{"type":"Point","coordinates":[1.45,43.65]},
             "properties":{"iconCategory":9,"events":[{"description":"Chantier","code":701}],"length":100}},
            {"type":"Feature","geometry":{"type":"Point","coordinates":[1.47,43.6]},
             "properties":{"iconCategory":6,"events":[{"description":"Bouchon","code":101}]}}]}"""
        val list = RoadworksCheck.parse(json, r)
        assertEquals(2, list.size)
        val on = list.first { it.alongMeters != null }
        assertEquals(r.distanceMeters / 2, on.alongMeters!!, 100.0)
        assertEquals("D112 · Balma → Quint", on.road)
        assertNull(list.first { it.description == "Chantier" }.alongMeters)
        assertTrue(RoadworksCheck.phrase(on, 800.0).startsWith("Attention, travaux dans"))
    }
}

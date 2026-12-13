package fr.navgps.app.roadbook

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import fr.navgps.app.routing.Maneuver
import fr.navgps.app.routing.ManeuverType
import fr.navgps.app.routing.Route
import fr.navgps.app.routing.RouteInfo
import fr.navgps.app.routing.RoutePoi
import fr.navgps.app.routing.Span
import fr.navgps.app.routing.TollStop
import fr.navgps.app.routing.TravelMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RoadbookTest {
    /** Trajet fictif Albi → Clermont-Ferrand (≈ 150 km, en ligne droite vers le nord). */
    private fun sample(): Pair<Route, RouteInfo> {
        val n = 301
        val pts = (0 until n).map { i -> LatLon(43.93 + i * (1.35 / (n - 1)), 2.15) }
        val c = Geo.cumulative(pts)
        val total = c.last()
        fun idx(m: Double) = c.indexOfFirst { it >= m }.let { if (it < 0) n - 1 else it }
        fun at(m: Double) = Geo.pointAt(pts, c, m)
        val man = listOf(
            Maneuver(ManeuverType.DEPART, "Rue de la République", "", 0.0, at(0.0)),
            Maneuver(ManeuverType.RIGHT, "Avenue de Toulouse", "", 450.0, at(450.0)),
            Maneuver(ManeuverType.ROUNDABOUT, "D 999", "", 1_600.0, at(1_600.0), exitNumber = 2),
            Maneuver(ManeuverType.KEEP_RIGHT, "A 68", "", 3_200.0, at(3_200.0), destination = "A68 · Toulouse"),
            Maneuver(ManeuverType.SLIGHT_LEFT, "A 75 - La Méridienne", "", 62_000.0, at(62_000.0), destination = "A75 · Clermont-Ferrand"),
            Maneuver(ManeuverType.VIA, "", "", 80_000.0, at(80_000.0)),
            Maneuver(ManeuverType.SLIGHT_RIGHT, "Sortie 23 : Issoire", "", 140_000.0, at(140_000.0)),
            Maneuver(ManeuverType.LEFT, "Boulevard Pierre Semard", "", 147_500.0, at(147_500.0)),
            Maneuver(ManeuverType.UTURN, "", "", 148_800.0, at(148_800.0)),
            Maneuver(ManeuverType.ARRIVE, "", "", total, at(total)),
        )
        val speeds = listOf(Span(0, idx(3_200.0), "50"), Span(idx(3_200.0), idx(140_000.0), "130"), Span(idx(140_000.0), idx(147_500.0), "70"), Span(idx(147_500.0), n - 1, "50"))
        val classes = listOf(Span(0, idx(3_200.0), "primary"), Span(idx(3_200.0), idx(140_000.0), "motorway"), Span(idx(140_000.0), n - 1, "secondary"))
        val times = (0 until n - 1).map { i ->
            val kmh = when { c[i] < 3_200 -> 40.0; c[i] < 140_000 -> 120.0; else -> 60.0 }
            Span(i, i + 1, ((c[i + 1] - c[i]) / (kmh / 3.6) * 1000).toLong().toString())
        }
        val dur = times.sumOf { it.value.toLong() }
        val route = Route(TravelMode.CAR, pts, c, total, dur, man, "test", roadClasses = classes, maxSpeeds = speeds, times = times, label = "Le plus rapide")
        val info = RouteInfo(
            total, dur, emptyList(),
            cameras = listOf(RoutePoi("camera", 40_000.0, "130", at(40_000.0)), RoutePoi("camera", 41_000.0, "110", at(41_000.0)), RoutePoi("camera", 146_000.0, "70", at(146_000.0))),
            fuel = listOf(RoutePoi("fuel", 1_200.0, "TotalEnergies", at(1_200.0), "F")),
            areas = listOf(
                RoutePoi("services", 35_000.0, "Aire du Viaur", at(35_000.0), "FRTP"),
                RoutePoi("rest_area", 98_000.0, "Aire de la Lozère", at(98_000.0), "TP"),
            ),
            hasPoiData = true, tollMeters = 58_000.0, tollBooths = 2,
            tolls = listOf(
                TollStop(5_000.0, "", at(5_000.0), "A68", "Albi", 0.0),
                TollStop(61_500.0, "Péage de Millau", at(61_500.0), "A75", "Millau", 56_500.0),
            ),
        )
        return route to info
    }

    @Test fun pdf() {
        val (route, info) = sample()
        val rb = RoadbookBuilder.build(route, info, "Albi", "Clermont-Ferrand",
            stops = listOf(RoadbookStop("Aire de Lestards", Geo.pointAt(route.points, route.cumulative, 80_000.0), cityOnly = false),
                RoadbookStop("Saint-Flour", Geo.pointAt(route.points, route.cumulative, 120_000.0).let { LatLon(it.lat, it.lon + 0.03) }, cityOnly = true)),
            tollRate = 0.11, dangerZones = true, fuel = "9,8 L · 18,20 €", departMillis = 1_765_000_000_000L,
            tz = java.util.TimeZone.getTimeZone("Europe/Paris"))
        // Consignes, étapes, aires, péages et zones dans l'ordre des km
        assertTrue(rb.entries.zipWithNext().all { (a, b) -> a.atMeters <= b.atMeters })
        assertEquals(EntryKind.DEPART, rb.entries.first().kind)
        assertEquals(EntryKind.ARRIVE, rb.entries.last().kind)
        assertEquals(2, rb.tolls.size)
        assertTrue(rb.entries.any { it.title == "Étape : Aire de Lestards" })
        assertTrue(rb.entries.any { it.title == "Passage par Saint-Flour" })
        // Deux radars proches : une seule zone de danger, plus celle de la fin
        assertEquals(2, rb.dangers.size)
        val keep = rb.entries.first { it.title.startsWith("Restez à droite") }
        assertEquals(130, keep.limit)
        assertEquals("Direction A68 · Toulouse", keep.detail)

        val out = File("build/roadbook-sample").apply { mkdirs() }
        val pdf = RoadbookPdf.render(rb)
        File(out, "carnet.pdf").writeBytes(pdf)
        assertTrue(String(pdf, 0, 8, Charsets.ISO_8859_1).startsWith("%PDF-1.4"))
    }

    @Test fun winAnsiText() {
        assertEquals(listOf(0xE9, 0x80, 0x9C).map { it.toByte() }, PdfText.encode("é€œ").toList())
        assertTrue(PdfText.width("Péage", 10.0, PdfFont.BOLD) > PdfText.width("Péage", 10.0))
        assertEquals(2, PdfText.wrap("Tournez à droite sur Avenue de Toulouse", 12.0, PdfFont.BOLD, 150.0).size)
    }
}

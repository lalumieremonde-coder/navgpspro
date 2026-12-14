package fr.navgps.app.ride

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RideAnalysisTest {
    /** Sortie vers le nord : 5 km de plat à 25 km/h, pause de 2 min, puis 2 km de côte à 5 % à 12 km/h. */
    private fun ride(): List<RidePoint> {
        val pts = ArrayList<RidePoint>()
        var t = 1_000_000L; var y = 0.0; var alt = 100.0
        val mPerDegLat = 111_195.0
        fun add(v: Double) { pts += RidePoint(t, 43.6 + y / mPerDegLat, 1.44, alt, Double.NaN, v, 5.0) }
        while (y < 5000) { add(25 / 3.6); y += 25 / 3.6; t += 1000 }
        repeat(120) { add(0.0); t += 1000 }
        val y0 = y
        while (y < y0 + 2000) { add(12 / 3.6); y += 12 / 3.6; alt += 12 / 3.6 * 0.05; t += 1000 }
        add(12 / 3.6)
        return pts
    }

    @Test fun flatThenClimb() {
        val s = RideAnalysis.analyze(ride(), BikeSetup())
        assertNotNull(s); s!!
        println("dist=%.0f total=%d s moving=%d s pauses=%d avg=%.1f max=%.1f min=%.1f D+=%.0f P=%.0f NP=%.0f Pmax=%.0f kcal=%.0f"
            .format(s.distanceM, s.totalMs / 1000, s.movingMs / 1000, s.pauses.size, s.avgMovingKmh, s.maxKmh, s.minMovingKmh,
                s.elevationGain, s.avgPowerW, s.normalizedPowerW, s.maxPowerW, s.kcal))
        assertEquals(7000.0, s.distanceM, 30.0)
        assertEquals(1, s.pauses.size)
        assertEquals(120.0, s.pauses[0].durationMs / 1000.0, 8.0)
        assertEquals(25.0, s.maxKmh, 1.0)
        assertEquals(12.0, s.minMovingKmh, 1.0)
        assertEquals(100.0, s.elevationGain, 12.0)
        assertEquals(ElevationSource.GPS, s.elevationSource)
        // Physique : ≈ 130 W sur le plat à 25 km/h, ≈ 175 W en côte à 5 % à 12 km/h
        val flat = s.samples.filter { it.km in 1.0..4.5 }.map { it.powerW }.average()
        val climb = s.samples.filter { it.km in 5.3..6.8 }.map { it.powerW }.average()
        println("plat=%.0f W côte=%.0f W".format(flat, climb))
        assertEquals(132.0, flat, 15.0)
        assertEquals(177.0, climb, 25.0)
        assertTrue(s.kcal in 150.0..400.0)
    }

    @Test fun windAndHeavierSetup() {
        val calm = RideAnalysis.analyze(ride(), BikeSetup())!!
        val head = RideAnalysis.analyze(ride(), BikeSetup(), Wind(20.0, 0.0))!!     // vent du nord : de face
        val tail = RideAnalysis.analyze(ride(), BikeSetup(), Wind(20.0, 180.0))!!   // vent du sud : de dos
        println("calme=%.0f face=%.0f (%+.0f) dos=%.0f (%+.0f)".format(calm.avgPowerW, head.avgPowerW, head.windEffectW, tail.avgPowerW, tail.windEffectW))
        assertTrue(head.avgPowerW > calm.avgPowerW + 40)
        assertTrue(tail.avgPowerW < calm.avgPowerW - 30)
        assertTrue(head.windEffectW > 0 && tail.windEffectW < 0)
        val mtb = RideAnalysis.analyze(ride(), BikeSetup(tire = TireType.MTB, wheel = WheelSize.W26, tireWidthMm = 55, bikeKg = 15.0))!!
        assertTrue(mtb.avgPowerW > calm.avgPowerW)
        val ebike = RideAnalysis.analyze(ride(), BikeSetup(assistPercent = 50))!!
        assertEquals(calm.avgPowerW / 2, ebike.avgPowerW, calm.avgPowerW * 0.05)
        assertTrue(ebike.motorKj > 0)
    }

    @Test fun storeRoundTrip() {
        val p = RidePoint(123L, 43.6, 1.44, Double.NaN, 1003.25, 5.5, 4.0)
        val back = RideStore.parse(RideStore.line(p))!!
        assertEquals(p.t, back.t); assertEquals(p.lat, back.lat, 1e-6); assertTrue(back.gpsAlt.isNaN()); assertEquals(1003.25, back.pressure, 1e-6)
        assertEquals(BikeSetup(riderKg = 82.0), BikeSetup.decode(BikeSetup(riderKg = 82.0).encode()))
    }
}

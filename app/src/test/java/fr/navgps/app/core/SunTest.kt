package fr.navgps.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class SunTest {
    private val toulouse = LatLon(43.6045, 1.444)
    private val paris = ZoneId.of("Europe/Paris")

    @Test fun toulouseDecember() {
        // 12 décembre à Toulouse : lever ~8h15, coucher ~17h10 (heure locale) ; crépuscule civil ~30 min
        val (rise, set) = Sun.riseSetUtcMinutes(toulouse, LocalDate.of(2026, 12, 12))!!
        println("crépuscule civil UTC : ${rise / 60}h${rise % 60} – ${set / 60}h${set % 60}")
        assertEquals((6 * 60 + 45).toDouble(), rise.toDouble(), 20.0)   // ~7h45 heure de Paris
        assertEquals((16 * 60 + 40).toDouble(), set.toDouble(), 20.0)   // ~17h40 heure de Paris
        assertTrue(Sun.isNight(toulouse, ZonedDateTime.of(2026, 12, 12, 19, 0, 0, 0, paris)))
        assertFalse(Sun.isNight(toulouse, ZonedDateTime.of(2026, 12, 12, 13, 0, 0, 0, paris)))
        assertTrue(Sun.isNight(toulouse, ZonedDateTime.of(2026, 12, 12, 6, 30, 0, 0, paris)))
    }

    @Test fun summerAndReunion() {
        assertFalse(Sun.isNight(toulouse, ZonedDateTime.of(2026, 6, 21, 21, 30, 0, 0, paris)))
        val reunion = LatLon(-20.88, 55.45)
        val rz = ZoneId.of("Indian/Reunion")
        assertTrue(Sun.isNight(reunion, ZonedDateTime.of(2026, 12, 12, 22, 0, 0, 0, rz)))
        assertFalse(Sun.isNight(reunion, ZonedDateTime.of(2026, 12, 12, 12, 0, 0, 0, rz)))
    }
}

package fr.navgps.app.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrafficCheckTest {
    @Test
    fun parsesSummary() {
        val json = """{"formatVersion":"0.0.12","routes":[{"summary":{"lengthInMeters":76000,"travelTimeInSeconds":4200,
            "trafficDelayInSeconds":720,"noTrafficTravelTimeInSeconds":3480,"historicTrafficTravelTimeInSeconds":3700,
            "liveTrafficIncidentsTravelTimeInSeconds":4200}}]}"""
        val s = TrafficCheck.parse(json)!!
        assertEquals(720_000L, s.delayMillis)
        assertEquals(4_200_000L, s.liveMillis)
        assertTrue(s.label, s.label.startsWith("Ralentissements : environ 12 min"))
        assertEquals("Circulation fluide", TrafficStatus(1000, 1000, 30_000).label)
    }
}

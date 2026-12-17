package fr.navgps.app.routing

import fr.navgps.app.regionbuild.SearchIndexBuild
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParkingLabelTest {
    private fun label(vararg kv: Pair<String, String>) = SearchIndexBuild.parkingLabel(mapOf(*kv))

    @Test
    fun labelsAndDescriptions() {
        assertEquals("Parking souterrain, payant", label("parking" to "underground", "fee" to "yes"))
        assertEquals("Parking en plein air, gratuit", label("parking" to "surface", "fee" to "no"))
        assertEquals("Parking à étages", label("parking" to "multi-storey"))
        assertEquals("Parking en bordure de rue, payant", label("parking" to "street_side", "fee" to "Mo-Sa 09:00-19:00"))
        assertEquals("Parking couvert", label("covered" to "yes"))
        assertEquals("Parking", label())
        assertEquals("Parking, privé", label("access" to "private"))

        assertEquals("Souterrain · payant", ParkingPicker.describe("Parking souterrain, payant · Toulouse"))
        assertEquals("", ParkingPicker.describe("Parking · Toulouse"))
        assertEquals("", ParkingPicker.describe("Toulouse"))
        assertTrue(ParkingPicker.isPrivate("Parking, privé · Albi"))
        assertEquals("Souterrain · payant", ParkingPicker.describe("Parking souterrain, réservé aux clients, payant · Toulouse"))
        assertEquals("Réservé aux clients · gratuit", ParkingPicker.describe("Parking, réservé aux clients, gratuit · Albi"))
    }
}

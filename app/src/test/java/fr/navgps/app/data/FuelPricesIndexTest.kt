package fr.navgps.app.data

import fr.navgps.app.core.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FuelPricesIndexTest {
    // Extrait réel de l'export du flux officiel (format « exports/json »)
    private val sample = """[
      {"id": 31200022, "geom": {"lon": 1.421, "lat": 43.616}, "gazole_prix": 1.869, "sp95_prix": null, "e10_prix": 1.837, "sp98_prix": null, "e85_prix": null, "gplc_prix": null},
      {"id": 25115001, "geom": {"lon": 5.9240872885659, "lat": 47.257413021458}, "gazole_prix": 1.89, "sp95_prix": null, "e10_prix": 1.899, "sp98_prix": 1.999, "e85_prix": 0.899, "gplc_prix": 1.099}
    ]"""

    @Test
    fun parsesExportAndFindsNearestStation() {
        val list = FuelPrices.parseArray(sample)
        assertEquals(2, list.size)
        val idx = FuelPrices.PriceIndex(list, 0)
        // Station OSM à ~120 m de la station officielle
        assertEquals(1.869, idx.priceNear(LatLon(43.6170, 1.4215), "gazole", 300.0)!!, 1e-9)
        assertEquals(1.837, idx.priceNear(LatLon(43.6170, 1.4215), "e10", 300.0)!!, 1e-9)
        // Carburant absent de cette station, ou trop loin
        assertNull(idx.priceNear(LatLon(43.6170, 1.4215), "sp98", 300.0))
        assertNull(idx.priceNear(LatLon(43.64, 1.4215), "gazole", 300.0))
        // Bord de case (la recherche regarde les cases voisines)
        assertEquals(1.099, idx.priceNear(LatLon(47.2601, 5.9241), "gplc", 600.0)!!, 1e-9)
        assertEquals("Gazole", FuelPrices.fuelName("gazole"))
    }

    /** Panneau de droite : prix de « Ma voiture », sinon les carburants de la station ; rien si aucune station proche. */
    @Test
    fun priceTextFallsBackToStationFuels() {
        val idx = FuelPrices.PriceIndex(FuelPrices.parseArray(sample), 0)
        val p = LatLon(43.6170, 1.4215)
        assertEquals("Gazole 1,869 €", idx.priceText(p, true, "gazole"))
        assertEquals("Gazole 1,869 € · SP95-E10 1,837 €", idx.priceText(p, true, "gplc"))
        assertEquals("Gazole 1,869 € · SP95-E10 1,837 €", idx.priceText(p, true, null))
        assertNull(idx.priceText(p, true, "gplc", onlyKey = true))
        // ~1 km : prix probable de la station officielle, marqué « ≈ » ; au-delà : prix non publié
        assertEquals("≈ Gazole 1,869 €", idx.priceText(LatLon(43.6250, 1.4215), true, "gazole"))
        assertEquals("Prix non publié", idx.priceText(LatLon(43.64, 1.4215), true, "gazole"))
        assertNull(idx.priceText(LatLon(43.64, 1.4215), true, "gazole", onlyKey = true))
    }
}

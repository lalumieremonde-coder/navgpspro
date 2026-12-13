package fr.navgps.app.search

import fr.navgps.app.core.LatLon
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineSearchTest {
    @Test fun onlyTheTypedTextIsSent() {
        val u = OnlineSearch.nominatimUrl("Mairie de Cordes-sur-Ciel").toHttpUrl()
        assertEquals("nominatim.openstreetmap.org", u.host)
        assertEquals(setOf("q", "format", "limit", "accept-language"), u.queryParameterNames)
        assertEquals("Mairie de Cordes-sur-Ciel", u.queryParameter("q"))
        for (b in OnlineSearch.banUrls("12 rue Victor Hugo Albi").map { it.toHttpUrl() })
            assertEquals(setOf("q", "limit"), b.queryParameterNames)
        assertTrue(OnlineSearch.banUrls("x").first().startsWith("https://data.geopf.fr/geocodage/search"))
        assertTrue("@" !in OnlineSearch.USER_AGENT)
    }

    @Test fun parse() {
        val nom = """[{"place_id":1,"lat":"44.0634","lon":"1.9512","category":"amenity","type":"townhall","addresstype":"amenity",
            "name":"Mairie","display_name":"Mairie, Place de la Mairie, Cordes-sur-Ciel, Tarn, Occitanie, 81170, France"}]"""
        val p = OnlineSearch.parseNominatim(nom, LatLon(43.92, 2.15)).single()
        assertEquals("Mairie", p.name)
        assertEquals(PlaceKind.POI, p.kind)
        assertEquals("OpenStreetMap", p.onlineSource)
        assertTrue(p.detail.startsWith("Place de la Mairie, Cordes-sur-Ciel"))
        assertTrue(p.distanceMeters!! > 10_000)
        val ban = """{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"Point","coordinates":[2.1481,43.9289]},
            "properties":{"label":"12 Rue Victor Hugo 81000 Albi","type":"housenumber","name":"12 Rue Victor Hugo","postcode":"81000","city":"Albi"}}]}"""
        val b = OnlineSearch.parseBan(ban, null).single()
        assertEquals("12 Rue Victor Hugo", b.name); assertEquals("81000 Albi", b.detail); assertEquals(PlaceKind.ADDRESS, b.kind)
        assertEquals(43.9289, b.location.lat, 1e-6)
    }
}

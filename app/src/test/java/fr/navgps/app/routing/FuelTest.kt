package fr.navgps.app.routing

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import fr.navgps.app.data.FuelPrices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FuelTest {
    private fun route(kmh: Double, km: Double, rc: String): Route {
        val pts = listOf(LatLon(43.6, 1.4), LatLon(43.6 + km / 111.32, 1.4))
        val c = Geo.cumulative(pts)
        val ms = (c.last() / (kmh / 3.6) * 1000).toLong()
        return Route(TravelMode.CAR, pts, c, c.last(), ms, emptyList(), "t",
            roadClasses = listOf(Span(0, 1, rc)), times = listOf(Span(0, 1, ms.toString())))
    }

    @Test fun speedCurveAndCalibration() {
        val v = Vehicle("Peugeot", "308", 2021, Energy.DIESEL, VehicleCategory.COMPACT, official = 4.8)
        val p50 = FuelModel.per100(v, 50.0); val p90 = FuelModel.per100(v, 90.0)
        val p110 = FuelModel.per100(v, 110.0); val p130 = FuelModel.per100(v, 130.0); val city = FuelModel.per100(v, 20.0)
        println("gazole 4,8 : 20=%.2f 50=%.2f 90=%.2f 110=%.2f 130=%.2f".format(city, p50, p90, p110, p130))
        assertTrue(p130 > p110 && p110 > p90 && city > p50)
        assertTrue(p130 / p110 > 1.12)
        // Autoroute 100 km à 130 : autour de 6 à 7 L pour une compacte diesel à 4,8 L officiels
        val u = FuelModel.estimate(route(130.0, 100.0, "motorway"), v)
        assertEquals(p130, u.amount, 0.3)
        assertEquals("Autoroute", u.byType.single().first)
        assertEquals(u.amount * 1.8, u.cost(1.8)!!, 1e-9)
    }

    @Test fun estimateAndEncoding() {
        val old = Vehicle(year = 2005, energy = Energy.E10, category = VehicleCategory.CITY)
        assertTrue(old.isEstimated && old.mixed > VehicleCategory.CITY.petrol)
        val v = Vehicle("Renault", "Clio | V", 2019, Energy.GPL, VehicleCategory.CITY, official = 6.4, manualPrice = 0.99)
        val d = Vehicle.decode(v.encode())!!
        assertEquals(v.copy(model = "Clio   V"), d)
        assertNull(Vehicle.decode(""))
    }

    @Test fun parsePrices() {
        val json = """{"total_count":3,"results":[
          {"id":31000001,"latitude":"4360000","longitude":"140000","adresse":"1 route de Paris","ville":"Toulouse",
           "geom":{"lon":1.4,"lat":43.6},"gazole_prix":1.789,"e10_prix":"1.759","sp98_prix":null},
          {"id":31000002,"latitude":"4361000","longitude":"141000","adresse":"Avenue X","ville":"Blagnac","gazole_prix":1.699},
          {"id":31000003,"geom":{"lon":1.5,"lat":43.7},"gazole_prix":1749}
        ]}"""
        val st = FuelPrices.parse(json)
        assertEquals(3, st.size)
        assertEquals(43.61, st[1].location.lat, 1e-6)
        assertEquals(1.749, st[2].prices["gazole"]!!, 1e-9)
        assertEquals(1.759, st[0].prices["e10"]!!, 1e-9)
        val q = FuelPrices.quoteFrom(st, LatLon(43.6, 1.4), "gazole", 0)
        assertEquals(1.749, q.price!!, 1e-9)
        assertEquals("Avenue X", q.cheapest.first().first.address)
        assertNull(FuelPrices.quoteFrom(st, LatLon(43.6, 1.4), "e85", 0).price)
    }
}

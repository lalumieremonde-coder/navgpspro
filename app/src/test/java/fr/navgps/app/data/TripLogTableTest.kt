package fr.navgps.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class TripLogTableTest {
    private val trips = listOf(
        TripRecord(1_766_150_000_000, 1_766_150_000_000 + 4_200_000, "Ma position", "Gare de Toulouse; quai \"A\"", 52_345.0, 4_200_000, 3_900_000, 112, "CAR", true, 43.61, 1.45),
        TripRecord(1_766_250_000_000, 1_766_250_000_000 + 600_000, "Albi", "Rodez", 7_800.0, 600_000, 540_000, 64, "BIKE", false),
    )
    private val history = listOf(SavedPlace("Toulouse", "Haute-Garonne", "CITY", null, 43.6045, 1.444), SavedPlace("Mairie, Albi", "", "POI", "townhall", 43.92, 2.14))

    private fun check(back: List<TripRecord>) {
        assertEquals(2, back.size)
        for ((a, b) in trips.zip(back)) {
            assertEquals(a.startedAt / 1000, b.startedAt / 1000)
            assertEquals(a.endedAt / 1000, b.endedAt / 1000)
            assertEquals(a.to, b.to); assertEquals(a.from, b.from)
            assertEquals(a.distanceMeters, b.distanceMeters, 60.0)
            assertEquals(a.durationMs.toDouble(), b.durationMs.toDouble(), 6_000.0)
            assertEquals(a.mode, b.mode); assertEquals(a.arrived, b.arrived); assertEquals(a.maxKmh, b.maxKmh)
        }
    }

    @Test fun csvRoundTrip() {
        val csv = TableIO.toCsv(TripLog.tripsTable(trips))
        check(TripLog.tripsFrom(TableIO.fromCsv(csv)))
        val h = TripLog.historyFrom(TableIO.fromCsv(TableIO.toCsv(TripLog.historyTable(history))))
        assertEquals(history, h)
    }

    @Test fun xlsxRoundTrip() {
        val x = TableIO.toXlsx(listOf(TripLog.tripsTable(trips), TripLog.historyTable(history)))
        val tables = TableIO.fromXlsx(x)
        assertEquals(listOf("Trajets", "Historique"), tables.map { it.name })
        check(TripLog.tripsFrom(tables[0]))
        assertEquals(history, TripLog.historyFrom(tables[1]))
        java.io.File("/tmp/navgps-export-test.xlsx").writeBytes(x)
    }

    /** Fichier retouché dans Excel puis enregistré en CSV « à la française » sans les colonnes ISO. */
    @Test fun importsHandMadeCsv() {
        val csv = "Date;Heure de départ;Heure d'arrivée;Départ;Destination;Distance (km);Durée (min);Mode\r\n19/12/2026;08:15;09:02;Albi;Toulouse;76,5;47;Voiture\r\n"
        val t = TripLog.tripsFrom(TableIO.fromCsv(csv.toByteArray()))
        assertEquals(1, t.size)
        assertEquals(76_500.0, t[0].distanceMeters, 1.0)
        assertEquals(47 * 60_000L, t[0].durationMs)
    }
}

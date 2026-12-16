package fr.navgps.app.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechTextTest {
    @Test fun unitsInWords() {
        assertEquals("Arrivée prévue vers 8 heures 30.", SpeechText.forSpeech("Arrivée prévue vers 8 h 30."))
        assertEquals("Arrivée à 8 heures 5.", SpeechText.forSpeech("Arrivée à 8h05."))
        assertEquals("Départ à 14 heures.", SpeechText.forSpeech("Départ à 14h."))
        assertEquals("Aire dans 12 kilomètres, 9 minutes.", SpeechText.forSpeech("Aire dans 12 km, 9 min."))
        assertEquals("Limité à 90 kilomètres heure, radar à 300 mètres.", SpeechText.forSpeech("Limité à 90 km/h, radar à 300 m."))
        assertEquals("Prenez la sortie sur la M 113a.", SpeechText.forSpeech("Prenez la sortie sur la M 113a."))
        assertEquals("1 heure 5", Format.clockSpoken(java.util.Calendar.getInstance().apply { set(2026, 0, 1, 1, 5) }.timeInMillis))
    }
}

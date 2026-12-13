package fr.navgps.app.core

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** Lever et coucher du soleil (algorithme NOAA simplifié, précision ~2 min) : thème de carte automatique. */
object Sun {
    /** true si le soleil est couché à [time] au lieu [p] (crépuscule civil compris). */
    fun isNight(p: LatLon, time: ZonedDateTime = ZonedDateTime.now()): Boolean {
        val (rise, set) = riseSetUtcMinutes(p, time.toLocalDate()) ?: return polarNight(p, time.toLocalDate())
        val utc = time.withZoneSameInstant(ZoneId.of("UTC"))
        val m = utc.hour * 60 + utc.minute
        return if (rise < set) m < rise || m > set else m in (set + 1) until rise
    }

    private fun polarNight(p: LatLon, d: LocalDate): Boolean {
        val decl = declination(d)
        return p.lat * decl < 0 // hiver polaire : nuit ; été polaire : jour
    }

    private fun declination(d: LocalDate): Double {
        val g = 2 * Math.PI / 365.0 * (d.dayOfYear - 1)
        return 0.006918 - 0.399912 * cos(g) + 0.070257 * sin(g) - 0.006758 * cos(2 * g) + 0.000907 * sin(2 * g) -
            0.002697 * cos(3 * g) + 0.00148 * sin(3 * g)
    }

    /** Minutes UTC (0..1440) du lever et du coucher, ou null en jour/nuit polaire. */
    fun riseSetUtcMinutes(p: LatLon, d: LocalDate): Pair<Int, Int>? {
        val g = 2 * Math.PI / 365.0 * (d.dayOfYear - 1)
        val eqTime = 229.18 * (0.000075 + 0.001868 * cos(g) - 0.032077 * sin(g) - 0.014615 * cos(2 * g) - 0.040849 * sin(2 * g))
        val decl = declination(d)
        val lat = Math.toRadians(p.lat)
        val zenith = Math.toRadians(96.0) // crépuscule civil
        val c = cos(zenith) / (cos(lat) * cos(decl)) - tan(lat) * tan(decl)
        if (c < -1 || c > 1) return null
        val ha = Math.toDegrees(acos(c))
        val noon = 720 - 4 * p.lon - eqTime
        fun norm(x: Double) = (((x % 1440) + 1440) % 1440).toInt()
        return norm(noon - 4 * ha) to norm(noon + 4 * ha)
    }

}

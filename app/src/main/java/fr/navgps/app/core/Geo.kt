package fr.navgps.app.core

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Point géographique simple (WGS84). */
@kotlinx.serialization.Serializable
data class LatLon(val lat: Double, val lon: Double)

/** Résultat de la projection d'un point sur une polyligne. */
data class Projection(
    val point: LatLon,
    /** index du segment [segmentIndex, segmentIndex+1] */
    val segmentIndex: Int,
    /** distance depuis le début de la polyligne jusqu'au point projeté (m) */
    val alongMeters: Double,
    /** distance perpendiculaire entre le point et la polyligne (m) */
    val offsetMeters: Double,
    /** cap du segment (degrés, 0 = nord) */
    val segmentBearing: Double,
)

object Geo {
    private const val R = 6_371_008.8

    fun distance(a: LatLon, b: LatLon): Double = distance(a.lat, a.lon, b.lat, b.lon)

    fun distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val s = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * R * atan2(sqrt(s), sqrt(1 - s))
    }

    fun bearing(a: LatLon, b: LatLon): Double {
        val la1 = Math.toRadians(a.lat)
        val la2 = Math.toRadians(b.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val y = sin(dLon) * cos(la2)
        val x = cos(la1) * sin(la2) - sin(la1) * cos(la2) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    /** Différence angulaire signée dans [-180, 180]. */
    fun angleDiff(a: Double, b: Double): Double {
        var d = (b - a) % 360.0
        if (d > 180) d -= 360.0
        if (d < -180) d += 360.0
        return d
    }

    fun interpolate(a: LatLon, b: LatLon, t: Double) =
        LatLon(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)

    /** Interpolation de cap par le chemin le plus court. */
    fun interpolateBearing(a: Double, b: Double, t: Double): Double =
        (a + angleDiff(a, b) * t + 360.0) % 360.0

    /**
     * Projette [p] sur la polyligne [line] (distances cumulées [cumul]) en ne
     * cherchant que dans la fenêtre [from, to) de segments.
     */
    fun project(
        p: LatLon,
        line: List<LatLon>,
        cumul: DoubleArray,
        from: Int = 0,
        to: Int = line.size - 1,
        heading: Double? = null,
    ): Projection? {
        if (line.size < 2) return null
        var best: Projection? = null
        var bestCost = Double.MAX_VALUE
        val start = from.coerceIn(0, line.size - 2)
        val end = to.coerceIn(start + 1, line.size - 1)
        // Projection équirectangulaire locale (précise à l'échelle de quelques km)
        val cosLat = cos(Math.toRadians(p.lat))
        for (i in start until end) {
            val a = line[i]
            val b = line[i + 1]
            val ax = (a.lon - p.lon) * cosLat
            val ay = a.lat - p.lat
            val bx = (b.lon - p.lon) * cosLat
            val by = b.lat - p.lat
            val dx = bx - ax
            val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val proj = interpolate(a, b, t)
            val off = distance(p, proj)
            // Avec un cap connu, on pénalise les segments parcourus dans l'autre sens
            // (itinéraire qui repasse par la même rue après un demi-tour).
            val segBearing = bearing(a, b)
            val cost = if (heading != null && len2 > 0.0 && kotlin.math.abs(angleDiff(heading, segBearing)) > 100) off + 40.0 else off
            if (best == null || cost < bestCost) {
                val segLen = cumul[i + 1] - cumul[i]
                best = Projection(proj, i, cumul[i] + segLen * t, off, segBearing)
                bestCost = cost
            }
        }
        return best
    }

    /** Distances cumulées le long d'une polyligne. */
    fun cumulative(line: List<LatLon>): DoubleArray {
        val c = DoubleArray(line.size)
        for (i in 1 until line.size) c[i] = c[i - 1] + distance(line[i - 1], line[i])
        return c
    }

    /** Point situé à [meters] du début de la polyligne. */
    fun pointAt(line: List<LatLon>, cumul: DoubleArray, meters: Double): LatLon {
        if (meters <= 0) return line.first()
        if (meters >= cumul.last()) return line.last()
        var i = cumul.binarySearchFloor(meters)
        if (i >= line.size - 1) i = line.size - 2
        val seg = cumul[i + 1] - cumul[i]
        val t = if (seg == 0.0) 0.0 else (meters - cumul[i]) / seg
        return interpolate(line[i], line[i + 1], t)
    }

    /** Sous-polyligne de [fromMeters] jusqu'à la fin. */
    fun remainder(line: List<LatLon>, cumul: DoubleArray, fromMeters: Double): List<LatLon> {
        if (line.isEmpty()) return line
        val i = cumul.binarySearchFloor(fromMeters).coerceIn(0, line.size - 1)
        val out = ArrayList<LatLon>(line.size - i + 1)
        out += pointAt(line, cumul, fromMeters)
        for (k in i + 1 until line.size) out += line[k]
        return out
    }

    private fun DoubleArray.binarySearchFloor(v: Double): Int {
        var lo = 0
        var hi = size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (this[mid] <= v) lo = mid else hi = mid - 1
        }
        return lo
    }
}

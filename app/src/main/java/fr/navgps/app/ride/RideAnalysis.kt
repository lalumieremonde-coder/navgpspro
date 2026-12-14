package fr.navgps.app.ride

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Un point enregistré : heure, position, altitude GPS, pression (baromètre), vitesse GPS, précision. NaN = inconnu. */
@Serializable
data class RidePoint(
    val t: Long, val lat: Double, val lon: Double,
    val gpsAlt: Double = Double.NaN, val pressure: Double = Double.NaN,
    val speed: Double = Double.NaN, val accuracy: Double = Double.NaN,
)

/** D'où vient l'altitude utilisée pour le dénivelé et la puissance. */
enum class ElevationSource(val label: String) {
    BAROMETER("baromètre du téléphone, calé sur le relief"),
    TERRAIN("relief des cartes (SRTM)"),
    GPS("altitude GPS (moins précise)"),
    NONE("inconnue : terrain supposé plat"),
}

data class RidePause(val startMs: Long, val durationMs: Long, val at: LatLon)

/** Échantillon des courbes : distance (km), altitude (m), vitesse (km/h), puissance (W). */
data class RideSample(val km: Double, val elevation: Double, val speedKmh: Double, val powerW: Double)

data class RideStats(
    val distanceM: Double,
    val totalMs: Long,
    val movingMs: Long,
    val pauses: List<RidePause>,
    val avgMovingKmh: Double,
    val avgOverallKmh: Double,
    val maxKmh: Double,
    val minMovingKmh: Double,
    val elevationGain: Double,
    val elevationLoss: Double,
    val minElevation: Double,
    val maxElevation: Double,
    val maxGradePercent: Double,
    val elevationSource: ElevationSource,
    /** Puissance moyenne fournie par le cycliste en roulant (W), roue libre comprise. */
    val avgPowerW: Double,
    /** Puissance normalisée (effort ressenti, moyenne mobile 30 s à la puissance 4). */
    val normalizedPowerW: Double,
    /** Puissance maximale sur 5 s (W). */
    val maxPowerW: Double,
    /** Puissance moyenne pendant le pédalage seul (W). */
    val avgPedalingPowerW: Double,
    val wPerKg: Double,
    /** Travail du cycliste (kJ) et part du moteur si vélo à assistance (kJ). */
    val riderKj: Double,
    val motorKj: Double,
    val kcal: Double,
    /** Effet du vent saisi : puissance moyenne en plus (+) ou en moins (−) par rapport à un air calme (W). */
    val windEffectW: Double,
    val samples: List<RideSample>,
)

/**
 * Analyse d'une sortie à vélo : nettoyage de la trace, vitesses lissées, pauses, altitude (baromètre, relief ou GPS),
 * puis puissance par un modèle physique : poids et pente, roulement, air (vent compris), accélérations,
 * rendement de la transmission. Calories = travail du cycliste / rendement musculaire (≈ 24 %).
 */
object RideAnalysis {
    private const val G = 9.81
    private const val MUSCLE_EFFICIENCY = 0.24
    private const val STOP_MPS = 1.0         // en dessous de 3,6 km/h : arrêté
    private const val MIN_PAUSE_MS = 10_000L // un arrêt de plus de 10 s compte comme pause

    fun analyze(
        raw: List<RidePoint>,
        setup: BikeSetup,
        wind: Wind = Wind(),
        temperatureC: Double = 15.0,
        terrain: ((Double, Double) -> Double?)? = null,
    ): RideStats? {
        val pts = clean(raw)
        if (pts.size < 3) return null
        val n = pts.size
        val t = LongArray(n) { pts[it].t }
        val d = DoubleArray(n)
        for (i in 1 until n) d[i] = d[i - 1] + Geo.distance(pts[i - 1].lat, pts[i - 1].lon, pts[i].lat, pts[i].lon)

        // --- Vitesses : GPS (Doppler) si présent, sinon distance / temps ; lissées sur ±3 s
        val rawV = DoubleArray(n) { i ->
            val s = pts[i].speed
            if (!s.isNaN() && s >= 0) s else {
                val a = max(0, i - 1); val b = min(n - 1, i + 1)
                val dt = (t[b] - t[a]) / 1000.0
                if (dt > 0) (d[b] - d[a]) / dt else 0.0
            }
        }
        val v = smoothByTime(t, rawV, 3_000)

        // --- Pauses : vitesse quasi nulle, ou trou dans la trace sans déplacement
        val stopped = BooleanArray(n - 1) { i ->
            val dt = (t[i + 1] - t[i]) / 1000.0
            val seg = d[i + 1] - d[i]
            (v[i] < STOP_MPS && v[i + 1] < STOP_MPS) || (dt > 15 && seg / dt < STOP_MPS)
        }
        val pauses = ArrayList<RidePause>()
        val inPause = BooleanArray(n - 1)
        var i0 = 0
        while (i0 < n - 1) {
            if (!stopped[i0]) { i0++; continue }
            var j = i0
            while (j < n - 1 && stopped[j]) j++
            val dur = t[j] - t[i0]
            if (dur >= MIN_PAUSE_MS) {
                pauses += RidePause(t[i0], dur, LatLon(pts[i0].lat, pts[i0].lon))
                for (k in i0 until j) inPause[k] = true
            }
            i0 = j
        }
        val totalMs = t[n - 1] - t[0]
        val movingMs = totalMs - pauses.sumOf { it.durationMs }

        // --- Altitude
        val (h, source) = elevations(pts, d, terrain)
        val gainThreshold = when (source) { ElevationSource.BAROMETER -> 2.0; ElevationSource.TERRAIN -> 3.0; else -> 6.0 }
        var gain = 0.0; var loss = 0.0
        var ref = h[0]
        for (k in 1 until n) {
            val dh = h[k] - ref
            if (dh >= gainThreshold) { gain += dh; ref = h[k] } else if (dh <= -gainThreshold) { loss -= dh; ref = h[k] }
        }
        val grade = DoubleArray(n) { k -> gradeAt(d, h, k, 40.0) }
        var maxGrade = 0.0
        for (k in 0 until n) if (d[n - 1] > 200) maxGrade = max(maxGrade, gradeAt(d, h, k, 100.0))

        // --- Puissance par tronçon
        val segP = DoubleArray(n - 1)
        val segPCalm = DoubleArray(n - 1)
        val segMotor = DoubleArray(n - 1)
        val rho0 = 1.225 * (288.15 / (273.15 + temperatureC))
        val m = setup.totalKg; val mi = setup.inertialKg
        val crr = setup.crr; val cda = setup.position.cda
        val assist = (setup.assistPercent / 100.0).coerceIn(0.0, 0.9)
        for (k in 0 until n - 1) {
            if (inPause[k]) continue
            val dt = (t[k + 1] - t[k]) / 1000.0
            if (dt <= 0) continue
            val vs = (v[k] + v[k + 1]) / 2
            if (vs < STOP_MPS) continue
            val acc = ((v[k + 1] - v[k]) / dt).coerceIn(-3.0, 3.0)
            val theta = atan(((grade[k] + grade[k + 1]) / 2).coerceIn(-0.25, 0.25))
            val rho = rho0 * exp(-h[k] / 8434.0)
            val bearing = Geo.bearing(LatLon(pts[k].lat, pts[k].lon), LatLon(pts[k + 1].lat, pts[k + 1].lon))
            fun power(head: Double): Double {
                val air = vs + head
                val f = m * G * (crr * cos(theta) + sin(theta)) + mi * acc + 0.5 * rho * cda * air * abs(air)
                return max(0.0, f * vs / setup.drivetrain)
            }
            val total = power(wind.headwind(bearing))
            segP[k] = total * (1 - assist)
            segMotor[k] = total * assist
            segPCalm[k] = power(0.0) * (1 - assist)
        }
        // Moyennes pondérées par le temps, en roulant
        var eJ = 0.0; var eCalm = 0.0; var eMotor = 0.0; var movS = 0.0; var pedS = 0.0
        for (k in 0 until n - 1) {
            if (inPause[k]) continue
            val dt = ((t[k + 1] - t[k]) / 1000.0).coerceAtMost(30.0)
            eJ += segP[k] * dt; eCalm += segPCalm[k] * dt; eMotor += segMotor[k] * dt; movS += dt
            if (segP[k] > 5) pedS += dt
        }
        val avgP = if (movS > 0) eJ / movS else 0.0
        val pedP = if (pedS > 0) eJ / pedS else 0.0
        val segT = LongArray(n - 1) { t[it] }
        val p5 = rolling(segT, segP, inPause, 5_000)
        val p30 = rolling(segT, segP, inPause, 30_000)
        val np = p30.filterIndexed { k, _ -> !inPause[k] }.let { l -> if (l.isEmpty()) 0.0 else l.map { it.pow(4) }.average().pow(0.25) }

        // --- Vitesses
        val movingDist = (0 until n - 1).filter { !inPause[it] }.sumOf { d[it + 1] - d[it] }
        val v30 = rollingSpeed(t, d, inPause, 30_000)
        val maxV = v.withIndex().filter { (k, _) -> k < n - 1 && !inPause[k] }.maxOfOrNull { it.value } ?: 0.0
        val minV = v30.withIndex().filter { (k, x) -> !inPause[k] && x >= STOP_MPS && x < 1e6 && t[k] - t[0] > 30_000 }.minOfOrNull { it.value } ?: 0.0

        // --- Courbes (400 points au plus)
        val step = max(1, n / 400)
        val samples = (0 until n step step).map { k ->
            RideSample(d[k] / 1000, h[k], v[k] * 3.6, if (k < n - 1) p5[k] else 0.0)
        }

        val riderKj = eJ / 1000
        return RideStats(
            distanceM = d[n - 1], totalMs = totalMs, movingMs = movingMs, pauses = pauses,
            avgMovingKmh = if (movingMs > 0) movingDist / (movingMs / 1000.0) * 3.6 else 0.0,
            avgOverallKmh = if (totalMs > 0) d[n - 1] / (totalMs / 1000.0) * 3.6 else 0.0,
            maxKmh = maxV * 3.6, minMovingKmh = minV * 3.6,
            elevationGain = gain, elevationLoss = loss,
            minElevation = h.minOrNull() ?: 0.0, maxElevation = h.maxOrNull() ?: 0.0,
            maxGradePercent = maxGrade * 100, elevationSource = source,
            avgPowerW = avgP, normalizedPowerW = np, maxPowerW = p5.maxOrNull() ?: 0.0, avgPedalingPowerW = pedP,
            wPerKg = avgP / setup.riderKg,
            riderKj = riderKj, motorKj = eMotor / 1000,
            kcal = riderKj / MUSCLE_EFFICIENCY / 4.184,
            windEffectW = if (movS > 0) (eJ - eCalm) / movS else 0.0,
            samples = samples,
        )
    }

    /** Points imprécis (> 30 m), doublons et sauts impossibles (> 100 km/h) écartés. */
    fun clean(raw: List<RidePoint>): List<RidePoint> {
        val out = ArrayList<RidePoint>(raw.size)
        for (p in raw.sortedBy { it.t }) {
            if (!p.accuracy.isNaN() && p.accuracy > 30) continue
            val last = out.lastOrNull()
            if (last != null) {
                if (p.t <= last.t) continue
                val dist = Geo.distance(last.lat, last.lon, p.lat, p.lon)
                if (dist / ((p.t - last.t) / 1000.0) > 28) continue
            }
            out += p
        }
        return out
    }

    private fun elevations(pts: List<RidePoint>, d: DoubleArray, terrain: ((Double, Double) -> Double?)?): Pair<DoubleArray, ElevationSource> {
        val n = pts.size
        val dem = terrain?.let { f -> DoubleArray(n) { f(pts[it].lat, pts[it].lon) ?: Double.NaN } }
        val demOk = dem != null && dem.count { !it.isNaN() } >= n * 0.8
        val gps = DoubleArray(n) { pts[it].gpsAlt }
        val gpsOk = gps.count { !it.isNaN() } >= n * 0.8
        val baroOk = pts.count { !it.pressure.isNaN() && it.pressure > 300 } >= n * 0.8
        val (series, src, window) = when {
            baroOk -> {
                val p0 = 1013.25
                val b = DoubleArray(n) { val p = pts[it].pressure; if (p.isNaN() || p <= 300) Double.NaN else 44330.0 * (1 - (p / p0).pow(1 / 5.255)) }
                // Le baromètre donne les variations ; le niveau vient du relief (ou du GPS) au début de la sortie
                val anchor = (if (demOk) dem!! else if (gpsOk) gps else null)
                val offset = anchor?.let { a ->
                    val diffs = (0 until n).filter { !a[it].isNaN() && !b[it].isNaN() }.take(60).map { a[it] - b[it] }.sorted()
                    if (diffs.isEmpty()) 0.0 else diffs[diffs.size / 2]
                } ?: 0.0
                Triple(DoubleArray(n) { b[it] + offset }, ElevationSource.BAROMETER, 25.0)
            }
            demOk -> Triple(dem!!, ElevationSource.TERRAIN, 60.0)
            gpsOk -> Triple(gps, ElevationSource.GPS, 120.0)
            else -> return DoubleArray(n) to ElevationSource.NONE
        }
        fill(series)
        return smoothByDistance(d, series, window) to src
    }

    private fun fill(a: DoubleArray) {
        val first = a.indexOfFirst { !it.isNaN() }
        if (first < 0) { a.fill(0.0); return }
        var last = a[first]
        for (i in a.indices) if (a[i].isNaN()) a[i] = last else last = a[i]
    }

    private fun gradeAt(d: DoubleArray, h: DoubleArray, k: Int, half: Double): Double {
        var a = k; while (a > 0 && d[k] - d[a] < half) a--
        var b = k; while (b < d.size - 1 && d[b] - d[k] < half) b++
        val dd = d[b] - d[a]
        return if (dd < 10) 0.0 else (h[b] - h[a]) / dd
    }

    private fun smoothByTime(t: LongArray, x: DoubleArray, half: Long): DoubleArray {
        val n = x.size; val out = DoubleArray(n)
        var a = 0; var b = 0; var sum = 0.0
        for (i in 0 until n) {
            while (b < n && t[b] <= t[i] + half) { sum += x[b]; b++ }
            while (t[a] < t[i] - half) { sum -= x[a]; a++ }
            out[i] = sum / (b - a)
        }
        return out
    }

    private fun smoothByDistance(d: DoubleArray, x: DoubleArray, half: Double): DoubleArray {
        val n = x.size; val out = DoubleArray(n)
        var a = 0; var b = 0; var sum = 0.0
        for (i in 0 until n) {
            while (b < n && d[b] <= d[i] + half) { sum += x[b]; b++ }
            while (d[a] < d[i] - half) { sum -= x[a]; a++ }
            out[i] = sum / (b - a)
        }
        return out
    }

    /** Moyenne glissante dans le temps (fenêtre [win] finissant à chaque tronçon), hors pauses. */
    private fun rolling(t: LongArray, p: DoubleArray, pause: BooleanArray, win: Long): DoubleArray {
        val n = p.size; val out = DoubleArray(n)
        var a = 0; var sum = 0.0; var cnt = 0
        for (i in 0 until n) {
            if (!pause[i]) { sum += p[i]; cnt++ }
            while (t[a] < t[i] - win) { if (!pause[a]) { sum -= p[a]; cnt-- }; a++ }
            out[i] = if (cnt > 0) sum / cnt else 0.0
        }
        return out
    }

    /** Vitesse moyenne sur une fenêtre de temps (m/s), pour la vitesse minimale en roulant. */
    private fun rollingSpeed(t: LongArray, d: DoubleArray, pause: BooleanArray, win: Long): DoubleArray {
        val n = d.size - 1
        val out = DoubleArray(n)
        var a = 0
        for (i in 0 until n) {
            while (t[a] < t[i + 1] - win) a++
            var paused = false
            for (k in a..i) if (pause[k]) { paused = true; break }
            val dt = (t[i + 1] - t[a]) / 1000.0
            out[i] = if (paused || dt < win / 2000.0) Double.MAX_VALUE else (d[i + 1] - d[a]) / dt
        }
        return out
    }
}

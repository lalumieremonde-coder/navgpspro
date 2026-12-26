package fr.navgps.app.data

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import fr.navgps.app.routing.Route

/** Sortie de l'itinéraire prévu pendant un trajet réel. */
data class Deviation(
    /** Où l'on a quitté l'itinéraire prévu (m depuis son départ). */
    val leftAtMeters: Double,
    /** Où on l'a rejoint (m depuis son départ), null si jamais rejoint (jusqu'à l'arrivée). */
    val rejoinedAtMeters: Double?,
    /** Distance roulée hors de l'itinéraire (m). */
    val drivenMeters: Double,
    /** Écart maximal avec l'itinéraire (m). */
    val maxGapMeters: Double,
    val start: LatLon,
)

/** Bilan d'un trajet réel comparé à l'itinéraire prévu. */
data class TrackReport(
    val plannedMeters: Double?,
    val realMeters: Double,
    val plannedMs: Long?,
    val realMs: Long,
    /** Part de la distance réelle roulée sur l'itinéraire prévu (0..1), null sans itinéraire. */
    val onRouteShare: Double?,
    val deviations: List<Deviation>,
    val maxGapMeters: Double?,
    val reroutes: Int,
) {
    val offRouteMeters: Double get() = deviations.sumOf { it.drivenMeters }
}

object TrackAnalysis {
    /** Au-delà de cette distance de l'itinéraire, on le considère quitté (bruit GPS en dessous). */
    const val OFF_METERS = 60.0
    /** Une sortie plus courte (roulée) est ignorée : imprécision du GPS. */
    const val MIN_DEVIATION = 150.0

    fun analyse(track: TripTrack): TrackReport {
        val real = track.line
        val cumReal = Geo.cumulative(real)
        val realMeters = cumReal.lastOrNull() ?: 0.0
        val realMs = if (track.points.size >= 2) (track.points.last().t - track.points.first().t).coerceAtLeast(0) else 0L
        val r: Route = track.planned
            ?: return TrackReport(null, realMeters, null, realMs, null, emptyList(), null, track.reroutes.size)
        if (r.points.size < 2 || real.size < 2) return TrackReport(r.distanceMeters, realMeters, r.durationMillis, realMs, null, emptyList(), null, track.reroutes.size)
        val devs = ArrayList<Deviation>()
        var seg = 0
        var onMeters = 0.0
        var maxGap = 0.0
        // Sortie en cours
        var curStart = -1; var curLeft = 0.0; var curMax = 0.0
        var lastOnIndex = 0
        for (i in real.indices) {
            val p = real[i]
            // Fenêtre autour de la dernière position sur l'itinéraire, puis tout l'itinéraire si l'on en est loin
            val local = Geo.project(p, r.points, r.cumulative, (seg - 20).coerceAtLeast(0), (seg + 300).coerceAtMost(r.points.size - 1))
            val proj = (if (local == null || local.offsetMeters > OFF_METERS) {
                val full = Geo.project(p, r.points, r.cumulative)
                if (full != null && (local == null || full.offsetMeters < local.offsetMeters)) full else local
            } else local) ?: continue
            val step = if (i > 0) cumReal[i] - cumReal[i - 1] else 0.0
            if (proj.offsetMeters > maxGap) maxGap = proj.offsetMeters
            if (proj.offsetMeters <= OFF_METERS) {
                seg = proj.segmentIndex
                if (curStart < 0) onMeters += step
                else {
                    val driven = cumReal[i] - cumReal[curStart]
                    if (driven >= MIN_DEVIATION) devs += Deviation(curLeft, proj.alongMeters, driven, curMax, real[curStart])
                    else onMeters += driven
                    curStart = -1
                }
                lastOnIndex = i
                curLeft = proj.alongMeters
            } else {
                if (curStart < 0) { curStart = lastOnIndex; curMax = 0.0 }
                if (proj.offsetMeters > curMax) curMax = proj.offsetMeters
            }
        }
        if (curStart >= 0) {
            val driven = realMeters - cumReal[curStart]
            if (driven >= MIN_DEVIATION) devs += Deviation(curLeft, null, driven, curMax, real[curStart]) else onMeters += driven
        }
        // Sorties très proches l'une de l'autre : une seule
        val merged = ArrayList<Deviation>()
        for (d in devs) {
            val prev = merged.lastOrNull()
            if (prev != null && prev.rejoinedAtMeters != null && d.leftAtMeters - prev.rejoinedAtMeters < 200)
                merged[merged.size - 1] = prev.copy(rejoinedAtMeters = d.rejoinedAtMeters, drivenMeters = prev.drivenMeters + d.drivenMeters,
                    maxGapMeters = maxOf(prev.maxGapMeters, d.maxGapMeters))
            else merged += d
        }
        return TrackReport(r.distanceMeters, realMeters, r.durationMillis, realMs,
            if (realMeters > 0) (onMeters / realMeters).coerceIn(0.0, 1.0) else null, merged, maxGap, track.reroutes.size)
    }
}

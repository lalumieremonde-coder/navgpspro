package fr.navgps.app.ui.map

import fr.navgps.app.data.TrackReport
import fr.navgps.app.navigation.Format

/** Textes du bilan des écarts entre trajet réel et itinéraire prévu. */
object TrackReportText {
    private fun dur(ms: Long): String { val m = ms / 60_000; return if (m >= 60) "${m / 60} h ${"%02d".format(m % 60)}" else "$m min" }
    private fun km(m: Double) = Format.distanceShort(m)
    private fun diff(real: Double, plan: Double, unit: (Double) -> String): String {
        val d = real - plan
        return when { kotlin.math.abs(d) < 0.5 -> "identique"; d > 0 -> "+" + unit(d); else -> "−" + unit(-d) }
    }

    /** Ligne courte (liste des trajets). */
    fun short(r: TrackReport): String = when {
        r.plannedMeters == null -> "Tracé GPS enregistré (itinéraire prévu non gardé)"
        r.deviations.isEmpty() -> "Itinéraire prévu suivi" + (r.onRouteShare?.let { " (${(it * 100).toInt()} %)" } ?: "")
        else -> "${r.deviations.size} sortie${if (r.deviations.size > 1) "s" else ""} d'itinéraire · ${km(r.offRouteMeters)} hors itinéraire"
    }

    /** Lignes détaillées (carte). */
    fun details(r: TrackReport): List<String> = buildList {
        val pm = r.plannedMeters
        add("Distance : ${km(r.realMeters)}" + (pm?.let { " · prévu ${km(it)} (${diff(r.realMeters, it) { v -> km(v) }})" } ?: ""))
        add("Durée : ${dur(r.realMs)}" + (r.plannedMs?.let { " · prévu ${dur(it)} (${diff(r.realMs.toDouble(), it.toDouble()) { v -> dur(v.toLong()) }})" } ?: ""))
        r.onRouteShare?.let { add("Sur l'itinéraire prévu : ${(it * 100).toInt()} % du trajet") }
        add(if (r.reroutes == 0) "Aucun recalcul" else "${r.reroutes} recalcul${if (r.reroutes > 1) "s" else ""}")
        if (pm != null) {
            if (r.deviations.isEmpty()) add("Aucune sortie d'itinéraire")
            r.deviations.take(6).forEach { d ->
                val where = "Au km ${"%.1f".format(java.util.Locale.FRANCE, d.leftAtMeters / 1000)}"
                val back = d.rejoinedAtMeters?.let { "rejoint au km ${"%.1f".format(java.util.Locale.FRANCE, it / 1000)}" } ?: "jamais rejoint (jusqu'à l'arrivée)"
                add("• $where : ${km(d.drivenMeters)} hors itinéraire, écart max ${km(d.maxGapMeters)}, $back")
            }
            if (r.deviations.size > 6) add("• … et ${r.deviations.size - 6} autres sorties")
        }
    }
}

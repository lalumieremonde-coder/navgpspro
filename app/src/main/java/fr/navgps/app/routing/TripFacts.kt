package fr.navgps.app.routing

import java.util.Locale

/** Résumés courts des péages et radars, partagés par l'aperçu, les panneaux et le carnet de route. */
object TripFacts {
    fun euros(v: Double): String = "≈ %.2f €".format(Locale.FRANCE, v)

    /** Barrière où l'on paie (et non simple prise de ticket à l'entrée d'un système fermé). */
    fun isPayPoint(t: TollStop): Boolean = t.tollMetersBefore >= 500

    /** « 2 péages · ≈ 14,30 € », « sans péage », ou null si la carte ne le sait pas. */
    fun tolls(info: RouteInfo?, rate: Double): String? {
        val m = info?.tollMeters ?: return null
        if (m < 500) return "sans péage"
        val cost = info.tollCost(rate) ?: return null
        val n = info.tolls.size
        return if (n > 0) "$n péage${if (n > 1) "s" else ""} · ${euros(cost)}" else "péage · ${euros(cost)}"
    }

    /** « 3 radars » ou, en mode France, « 2 zones de danger ». */
    fun cameras(info: RouteInfo?, route: Route?, dangerZones: Boolean): String? {
        if (info == null || !info.hasPoiData) return null
        return if (dangerZones) {
            val n = route?.let { DangerZones.compute(it, info.cameras).size } ?: return null
            if (n == 0) "aucune zone de danger" else "$n zone${if (n > 1) "s" else ""} de danger"
        } else {
            val n = info.cameras.size
            if (n == 0) "aucun radar" else "$n radar${if (n > 1) "s" else ""}"
        }
    }

    /** Libellé d'une barrière : « Péage de Toulouse Sud · A61 », avec repli sur la ville. */
    fun tollTitle(t: TollStop): String {
        return t.name.ifBlank { if (t.city.isNotBlank()) "Péage " + de(t.city) else "Barrière de péage" }
    }

    /** « de Toulouse », « d'Albi », « du Mans », « des Ulis ». */
    fun de(city: String): String = when {
        city.startsWith("Le ") -> "du " + city.substring(3)
        city.startsWith("Les ") -> "des " + city.substring(4)
        city.firstOrNull()?.lowercaseChar()?.let { it in "aeiouyéèêâîôûh" } == true -> "d'$city"
        else -> "de $city"
    }

    fun tollSubtitle(t: TollStop, rate: Double): String = listOfNotNull(
        t.road.ifBlank { null },
        t.city.takeIf { it.isNotBlank() && !t.name.contains(it, ignoreCase = true) },
        if (isPayPoint(t)) euros(t.cost(rate)) else "ticket / pas de paiement",
    ).joinToString(" · ")
}

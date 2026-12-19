package fr.navgps.app.routing

import fr.navgps.app.core.LatLon

enum class TravelMode(val profile: String, val label: String) {
    CAR("car", "Voiture"),
    FOOT("foot", "À pied"),
    BIKE("bicycle", "Vélo"),
}

/** Type de manœuvre, indépendant de GraphHopper. */
enum class ManeuverType {
    DEPART, CONTINUE, SLIGHT_LEFT, LEFT, SHARP_LEFT, SLIGHT_RIGHT, RIGHT, SHARP_RIGHT,
    KEEP_LEFT, KEEP_RIGHT, UTURN, ROUNDABOUT, LEAVE_ROUNDABOUT, ARRIVE, VIA,
    /** Sortie d'autoroute ou de voie rapide (à gauche / à droite). */
    EXIT_LEFT, EXIT_RIGHT,
}

/** Un arrêt prévu sur le trajet : où (m depuis le départ), combien de temps, pourquoi. */
@kotlinx.serialization.Serializable
data class RoutePause(val atMeters: Double, val millis: Long, val purpose: String = "")

@kotlinx.serialization.Serializable
data class Maneuver(
    val type: ManeuverType,
    /** nom de la voie à emprunter (peut être vide) */
    val streetName: String,
    /** texte d'affichage (GraphHopper, en français) */
    val text: String,
    /** distance depuis le départ de l'itinéraire jusqu'au point de manœuvre (m) */
    val atMeters: Double,
    val location: LatLon,
    /** numéro de sortie pour les ronds-points */
    val exitNumber: Int = 0,
    /** voies à l'approche (schéma), si connues */
    val lanes: List<Lane>? = null,
    /** direction indiquée sur le panneau (« A61 · Toulouse »), si connue */
    val destination: String? = null,
    /** numéro de la sortie sur le panneau (« 19 »), si connu */
    val exitRef: String? = null,
    /** Rond-point : angle de la sortie par rapport à l'entrée (degrés, 0 = en face, + = à droite, - = à gauche). */
    val turnAngle: Int? = null,
    /** Fin de la manœuvre (m depuis le départ) : sortie du rond-point ; null = au point de manœuvre. */
    val endMeters: Double? = null,
)

@kotlinx.serialization.Serializable
data class Route(
    val mode: TravelMode,
    val points: List<LatLon>,
    val cumulative: DoubleArray,
    val distanceMeters: Double,
    val durationMillis: Long,
    val maneuvers: List<Maneuver>,
    val regionId: String,
    /** Classe de route par tronçon (indices de points) : motorway, primary, residential… */
    val roadClasses: List<Span> = emptyList(),
    /** Vitesse maximale autorisée par tronçon (km/h, 0 = inconnue). */
    val maxSpeeds: List<Span> = emptyList(),
    /** Durée de chaque tronçon élémentaire (ms). */
    val times: List<Span> = emptyList(),
    /** Calculé avec l'option « grands axes ». */
    val mainRoads: Boolean = false,
    /** Nom de la variante quand plusieurs itinéraires sont proposés : « Le plus rapide », « Grands axes »… */
    val label: String = "",
    /** Arrêts prévus (plein, recharge, pause) : leur durée est comprise dans [durationMillis]. */
    val pauses: List<RoutePause> = emptyList(),
    /** Feux tricolores sur l'itinéraire (distance depuis le départ, m, croissante). */
    val signals: List<Double> = emptyList(),
    /** Nombre de voies dans le sens du trajet, par tronçon (indices de points). */
    val laneCounts: List<Span> = emptyList(),
) {
    /** Durée totale des arrêts prévus. */
    val pauseMillis: Long get() = pauses.sumOf { it.millis }
    /** Durée de conduite seule (sans les arrêts). */
    val driveMillis: Long get() = durationMillis - pauseMillis

    /** Valeur du tronçon contenant le point d'indice [idx]. */
    fun spanAt(spans: List<Span>, idx: Int): Span? {
        var lo = 0; var hi = spans.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val s = spans[mid]
            when { idx < s.first -> hi = mid - 1; idx >= s.last && mid < spans.size - 1 -> lo = mid + 1; else -> return s }
        }
        return null
    }

    override fun equals(other: Any?) = this === other
    override fun hashCode() = System.identityHashCode(this)
}

/** Tronçon d'itinéraire [first, last] (indices de points) portant une valeur. */
@kotlinx.serialization.Serializable
data class Span(val first: Int, val last: Int, val value: String)

sealed class RouteResult {
    data class Success(val route: Route) : RouteResult()
    data class Failure(val message: String) : RouteResult()
}

/** Itinéraire principal + variantes ; [error] si aucun. */
data class RouteOptions(val routes: List<Route>, val error: String?)

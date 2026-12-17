package fr.navgps.app.routing

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon

/** Parking proposé près de la destination : adresse et chemin à pied jusqu'à elle. */
@kotlinx.serialization.Serializable
data class ParkingSpot(
    val name: String,
    val address: String,
    val location: LatLon,
    /** Distance à pied jusqu'à la destination (m). */
    val walkMeters: Double,
    /** Durée de marche (ms). */
    val walkMillis: Long,
    /** « Souterrain · payant », « En plein air · gratuit »… (vide si la carte ne le dit pas). */
    val info: String = "",
)

/** Choix des parkings à proposer. */
object ParkingPicker {
    /** Rayon de recherche autour de la destination (à vol d'oiseau). */
    const val RADIUS = 800.0
    /** Au-delà, la marche est trop longue pour être proposée. */
    const val MAX_WALK = 1_200.0
    /** Vitesse de marche quand l'itinéraire piéton n'a pas pu être calculé (4,5 km/h). */
    private const val WALK_MPS = 1.25

    data class Candidate(val name: String, val detail: String, val location: LatLon)

    /** Libellé de l'index (« Parking souterrain, payant · Toulouse ») -> « Souterrain · payant ». */
    fun describe(detail: String): String {
        val label = detail.substringBefore(" · ")
        if (!label.startsWith("Parking")) return ""
        val parts = label.removePrefix("Parking").trim().split(", ").filter { it.isNotBlank() }
        // « réservé aux clients » + payant : un parking public payant (les clients sont ceux qui paient)
        return (if ("payant" in parts) parts - "réservé aux clients" else parts)
            .joinToString(" · ").replaceFirstChar { it.uppercase() }
    }

    /** Parking interdit au public (accès privé) : jamais proposé. */
    fun isPrivate(detail: String) = detail.substringBefore(" · ").split(", ").contains("privé")

    /**
     * Les [max] parkings les plus proches à pied : les 8 plus proches à vol d'oiseau sont mesurés par [walk]
     * (itinéraire piéton : distance, durée), puis triés par marche. Un parking sur la destination même est ignoré.
     */
    fun pick(dest: LatLon, candidates: List<Candidate>, address: (Candidate) -> String,
             walk: (LatLon) -> Pair<Double, Long>?, max: Int = 4): List<ParkingSpot> =
        candidates.asSequence()
            .map { it to Geo.distance(it.location, dest) }
            .filter { (c, d) -> d in 25.0..RADIUS && !isPrivate(c.detail) }
            .sortedBy { it.second }
            .distinctBy { (c, _) -> c.name.lowercase() + "|" + (c.location.lat * 2000).toInt() + "|" + (c.location.lon * 2000).toInt() }
            .take(6)
            .mapNotNull { (c, d) ->
                val (m, ms) = walk(c.location) ?: (d * 1.3 to (d * 1.3 / WALK_MPS * 1000).toLong())
                if (m > MAX_WALK) null else ParkingSpot(c.name.ifBlank { "Parking" }, address(c), c.location, m, ms, describe(c.detail))
            }
            .sortedBy { it.walkMeters }
            .take(max)
            .toList()
}

package fr.navgps.app.routing

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import kotlin.math.abs

/** Une voie de circulation : flèches peintes (left, through, right…) et voie à emprunter ou non. */
@kotlinx.serialization.Serializable
data class Lane(val indications: List<String>, val active: Boolean)

/** Donnée de carrefour (voies à l'approche ou direction au départ d'un tronçon). */
data class JunctionRec(val kind: String, val lat: Double, val lon: Double, val bearing: Double, val value: String)

/** Accès aux données de carrefours d'une région (SQLite sur le téléphone). */
fun interface JunctionLookup {
    fun near(kind: String, p: LatLon, radiusM: Double): List<JunctionRec>
    /** Version des données (JunctionDb.VERSION) : 3 et plus = routes à péage connues. */
    val dataVersion: Int get() = JunctionDb.VERSION
}

object LaneLogic {
    /** « left|through;right|right » -> indications par voie (de gauche à droite). */
    fun parse(turnLanes: String): List<List<String>> =
        turnLanes.split('|').map { lane ->
            lane.split(';').map { it.trim().lowercase() }.map { if (it.isEmpty() || it == "none") "through" else it }
        }

    private val LEFTS = listOf("sharp_left", "left", "slight_left", "merge_to_left", "reverse")
    private val RIGHTS = listOf("sharp_right", "right", "slight_right", "merge_to_right")

    /** Indications acceptables pour une manœuvre, par ordre de préférence. */
    private fun wanted(t: ManeuverType): List<List<String>> = when (t) {
        ManeuverType.SHARP_LEFT -> listOf(listOf("sharp_left"), listOf("left"))
        ManeuverType.LEFT -> listOf(listOf("left"), listOf("sharp_left", "slight_left"))
        ManeuverType.SLIGHT_LEFT -> listOf(listOf("slight_left"), listOf("left"), listOf("merge_to_left"))
        ManeuverType.KEEP_LEFT, ManeuverType.EXIT_LEFT -> listOf(listOf("slight_left", "merge_to_left"), listOf("left"))
        ManeuverType.UTURN -> listOf(listOf("reverse"), listOf("left"))
        ManeuverType.SHARP_RIGHT -> listOf(listOf("sharp_right"), listOf("right"))
        ManeuverType.RIGHT -> listOf(listOf("right"), listOf("sharp_right", "slight_right"))
        ManeuverType.SLIGHT_RIGHT -> listOf(listOf("slight_right"), listOf("right"), listOf("merge_to_right"))
        ManeuverType.KEEP_RIGHT, ManeuverType.EXIT_RIGHT -> listOf(listOf("slight_right", "merge_to_right"), listOf("right"))
        ManeuverType.CONTINUE -> listOf(listOf("through"))
        else -> emptyList()
    }

    /**
     * Voies à emprunter pour la manœuvre ; null si on ne sait pas (pas de flèche correspondante)
     * ou si toutes les voies conviennent (aucun intérêt à afficher le schéma).
     */
    fun select(turnLanes: String, t: ManeuverType): List<Lane>? {
        val lanes = parse(turnLanes)
        if (lanes.size < 2) return null
        var active: Set<Int>? = null
        for (group in wanted(t)) {
            val idx = lanes.indices.filter { i -> lanes[i].any { it in group } }.toSet()
            if (idx.isNotEmpty()) { active = idx; break }
        }
        // Bifurcation (« restez à gauche/droite ») sans flèche spécifique : les voies « tout droit » du bon côté
        if (active == null && (t == ManeuverType.KEEP_LEFT || t == ManeuverType.KEEP_RIGHT || t == ManeuverType.EXIT_LEFT || t == ManeuverType.EXIT_RIGHT || t == ManeuverType.SLIGHT_LEFT || t == ManeuverType.SLIGHT_RIGHT)) {
            val through = lanes.indices.filter { "through" in lanes[it] }
            val other = lanes.indices.filter { i -> lanes[i].any { it in (if (t == ManeuverType.KEEP_LEFT || t == ManeuverType.EXIT_LEFT || t == ManeuverType.SLIGHT_LEFT) RIGHTS else LEFTS) } }
            if (through.isNotEmpty() && other.isNotEmpty()) active = through.toSet()
        }
        val a = active ?: return null
        if (a.size == lanes.size) return null
        return lanes.mapIndexed { i, ind -> Lane(ind, i in a) }
    }

    /** « Prenez la voie de gauche », « Utilisez l'une des deux voies de droite »… ; null si rien d'utile. */
    fun phrase(lanes: List<Lane>): String? {
        val n = lanes.size
        val act = lanes.indices.filter { lanes[it].active }
        if (act.isEmpty() || act.size == n) return null
        val contiguous = act.last() - act.first() + 1 == act.size
        if (!contiguous) return null
        val k = act.size
        val side = when {
            act.first() == 0 -> "de gauche"
            act.last() == n - 1 -> "de droite"
            k == 1 && n % 2 == 1 && act.first() == n / 2 -> "du milieu"
            else -> "du centre"
        }
        return when (k) {
            1 -> "prenez la voie $side"
            2 -> "utilisez l'une des deux voies $side"
            3 -> "utilisez l'une des trois voies $side"
            else -> "utilisez les voies $side"
        }
    }

    fun angleOk(a: Double, b: Double, max: Double) = abs(Geo.angleDiff(a, b)) <= max
}

/** Complète les manœuvres d'un itinéraire avec les voies et les directions des panneaux. */
object JunctionEnricher {
    fun enrich(points: List<LatLon>, cumul: DoubleArray, maneuvers: List<Maneuver>, lookup: JunctionLookup): List<Maneuver> {
        if (points.size < 2) return maneuvers
        val total = cumul.last()
        return maneuvers.mapIndexed { i, m ->
            if (m.type == ManeuverType.DEPART || m.type == ManeuverType.ARRIVE || m.type == ManeuverType.VIA) return@mapIndexed m
            runCatching {
                val at = m.atMeters
                // Sens d'arrivée au carrefour et sens de sortie
                val inBearing = Geo.bearing(Geo.pointAt(points, cumul, at - 20), Geo.pointAt(points, cumul, at))
                val dest = if (m.type == ManeuverType.ROUNDABOUT) roundaboutExitDest(points, cumul, at, lookup) else {
                    val exitPt = Geo.pointAt(points, cumul, at)
                    val outBearing = Geo.bearing(exitPt, Geo.pointAt(points, cumul, (at + 25).coerceAtMost(total)))
                    lookup.near("dest", exitPt, 25.0)
                        .filter { LaneLogic.angleOk(it.bearing, outBearing, 40.0) }
                        .minByOrNull { Geo.distance(LatLon(it.lat, it.lon), exitPt) }?.value
                }

                val lanes = if (m.type == ManeuverType.ROUNDABOUT || m.type == ManeuverType.LEAVE_ROUNDABOUT) null else
                    lookup.near("lanes", m.location, 40.0)
                        .filter { LaneLogic.angleOk(it.bearing, inBearing, 40.0) }
                        // le tronçon doit arriver AU carrefour (sa fin est proche du point de manœuvre, sur l'itinéraire)
                        .minByOrNull { Geo.distance(LatLon(it.lat, it.lon), m.location) }
                        ?.let { LaneLogic.select(it.value, m.type) }
                // Le panneau de Valhalla est celui de l'arête empruntée : il prime. Celui de la base, cherché autour du point,
                // peut être celui de la branche voisine quand les deux partent presque dans le même sens (sortie / autoroute).
                m.copy(destination = m.destination ?: dest, lanes = lanes ?: m.lanes)
            }.getOrDefault(m)
        }
    }

    /**
     * Rond-point : on longe l'anneau à partir de l'entrée ; la sortie empruntée est le premier nœud
     * où un panneau part exactement dans le sens de l'itinéraire (les sorties ignorées partent de biais).
     */
    private fun roundaboutExitDest(points: List<LatLon>, cumul: DoubleArray, at: Double, lookup: JunctionLookup): String? {
        val total = cumul.last()
        var k = cumul.indexOfFirst { it >= at - 1 }.coerceAtLeast(0)
        while (k < points.size - 1 && cumul[k] <= at + 350) {
            val p = points[k]
            val out = Geo.bearing(p, Geo.pointAt(points, cumul, (cumul[k] + 15).coerceAtMost(total)))
            lookup.near("dest", p, 6.0).firstOrNull { LaneLogic.angleOk(it.bearing, out, 30.0) }?.let { return it.value }
            k++
        }
        return null
    }
}

/**
 * Données de carrefours en mémoire, rangées par cases de ≈ 1 km : une recherche autour d'un point ne lit que
 * quelques cases. Une région ne compte que quelques dizaines de milliers d'éléments (quelques Mo) ; les charger
 * une fois évite des dizaines de milliers de requêtes SQLite par calcul d'infos du trajet.
 */
class JunctionGrid(records: Sequence<JunctionRec>, override val dataVersion: Int = JunctionDb.VERSION) : JunctionLookup {
    private val cells = HashMap<String, HashMap<Long, ArrayList<JunctionRec>>>()
    var size = 0; private set

    init {
        for (r in records) {
            cells.getOrPut(r.kind) { HashMap() }.getOrPut(key(cell(r.lat), cell(r.lon))) { ArrayList(4) }.add(r)
            size++
        }
    }

    override fun near(kind: String, p: LatLon, radiusM: Double): List<JunctionRec> {
        val byCell = cells[kind] ?: return emptyList()
        val dLat = radiusM / 111_320.0
        val dLon = radiusM / (111_320.0 * kotlin.math.cos(Math.toRadians(p.lat)).coerceAtLeast(0.2))
        val out = ArrayList<JunctionRec>()
        for (cy in cell(p.lat - dLat)..cell(p.lat + dLat)) for (cx in cell(p.lon - dLon)..cell(p.lon + dLon)) {
            val list = byCell[key(cy, cx)] ?: continue
            for (r in list) if (r.lat >= p.lat - dLat && r.lat <= p.lat + dLat && r.lon >= p.lon - dLon && r.lon <= p.lon + dLon) out += r
        }
        return out
    }

    private companion object {
        const val STEP = 0.01
        fun cell(v: Double) = kotlin.math.floor(v / STEP).toInt()
        fun key(y: Int, x: Int) = (y.toLong() shl 32) or (x.toLong() and 0xffffffffL)
    }
}

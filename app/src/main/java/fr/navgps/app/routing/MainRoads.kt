package fr.navgps.app.routing

import com.graphhopper.GraphHopper
import com.graphhopper.config.Profile
import com.graphhopper.routing.DefaultWeightingFactory
import com.graphhopper.routing.WeightingFactory
import com.graphhopper.routing.ev.EnumEncodedValue
import com.graphhopper.routing.ev.RoadClass
import com.graphhopper.routing.util.FlagEncoder
import com.carrotsearch.hppc.IntSet
import com.graphhopper.routing.weighting.AvoidEdgesWeighting
import com.graphhopper.routing.weighting.FastestWeighting
import com.graphhopper.routing.weighting.Weighting
import com.graphhopper.util.EdgeIteratorState
import com.graphhopper.util.PMap

/**
 * Option « grands axes » : même vitesse que le profil voiture, mais les petites routes coûtent
 * beaucoup plus cher. L'itinéraire ne les emprunte que pour partir et arriver, au lieu de couper
 * par les villages comme le font souvent les GPS « au plus rapide ».
 * (GraphHopper 5.3 sans modèles personnalisés : pondération écrite en Kotlin.)
 */
class MainRoadsWeighting(encoder: FlagEncoder, hints: PMap, private val roadClass: EnumEncodedValue<RoadClass>) :
    FastestWeighting(encoder, hints) {

    override fun calcEdgeWeight(edge: EdgeIteratorState, reverse: Boolean): Double {
        val w = super.calcEdgeWeight(edge, reverse)
        if (w.isInfinite()) return w
        return w * factor(edge.get(roadClass))
    }

    override fun getName() = NAME

    companion object {
        const val NAME = "main_roads"
        const val HINT = "navgps_main_roads"
        fun factor(rc: RoadClass?): Double = when (rc) {
            RoadClass.MOTORWAY, RoadClass.TRUNK, RoadClass.PRIMARY -> 1.0
            RoadClass.SECONDARY -> 1.2
            RoadClass.TERTIARY -> 1.8
            RoadClass.UNCLASSIFIED, RoadClass.RESIDENTIAL, RoadClass.LIVING_STREET -> 4.0
            RoadClass.SERVICE, RoadClass.TRACK, RoadClass.ROAD -> 6.0
            else -> 3.0
        }
    }
}

/** GraphHopper qui connaît la pondération « grands axes » et le calcul de variantes. */
class NavGraphHopper : GraphHopper() {
    override fun createWeightingFactory(): WeightingFactory {
        val base = DefaultWeightingFactory(graphHopperStorage, encodingManager)
        return WeightingFactory { profile: Profile, hints: PMap, disableTurnCosts: Boolean ->
            val w = if (hints.getBool(MainRoadsWeighting.HINT, false) && profile.vehicle == "car") {
                val enc = encodingManager.getEncoder(profile.vehicle)
                val merged = PMap(profile.hints).putAll(hints)
                MainRoadsWeighting(enc, merged, encodingManager.getEnumEncodedValue(RoadClass.KEY, RoadClass::class.java))
            } else base.createWeighting(profile, hints, disableTurnCosts)
            // Variante : les tronçons de l'itinéraire principal coûtent plus cher, pour trouver un autre chemin
            val avoid = hints.getObject<IntSet?>(AVOID_EDGES, null)
            if (avoid != null && !avoid.isEmpty) AvoidEdgesWeighting(w).setEdgePenaltyFactor(hints.getDouble(AVOID_FACTOR, 1.6)).setAvoidedEdges(avoid)
            else w
        }
    }

    companion object {
        const val AVOID_EDGES = "navgps_avoid_edges"
        const val AVOID_FACTOR = "navgps_avoid_factor"
    }
}

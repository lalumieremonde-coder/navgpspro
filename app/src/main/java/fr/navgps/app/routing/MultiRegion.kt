package fr.navgps.app.routing

import com.graphhopper.GraphHopper
import com.graphhopper.routing.ev.RoadClass
import com.graphhopper.routing.util.EdgeFilter
import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import java.util.PriorityQueue

/** Point de passage entre deux cartes : un nœud de route présent dans les deux graphes. */
data class Gateway(val p: LatLon, val a: String, val b: String, val roadClass: Int)

/**
 * Itinéraires sur plusieurs cartes. Chaque région a son propre graphe ; les extraits OpenStreetMap
 * gardent entières les routes qui traversent la limite, donc ces routes figurent dans les deux graphes.
 * 1. Points de passage : nœuds des grands axes (autoroute, voie rapide, nationale) situés juste
 *    de l'autre côté de la limite, retrouvés dans le graphe voisin.
 * 2. Recherche A* sur ces points de passage : chaque arc est un trajet calculé dans une seule carte
 *    (rapide grâce à l'accélération CH), l'heuristique est le temps à vol d'oiseau à 130 km/h.
 * 3. Les tronçons sont mis bout à bout en un seul itinéraire.
 */
class MultiRegionPlanner(
    private val hoppers: () -> Map<String, GraphHopper>,
    /** Région installée qui couvre un point (null hors des cartes installées). */
    private val locate: (LatLon) -> String?,
    /** Durée seule d'un trajet dans une seule carte (calcul rapide, sans tracé ni instructions). */
    private val cost: (from: LatLon, to: LatLon, region: String) -> Long?,
    /** Trajet complet dans une seule carte (tracé, instructions, voies…). */
    private val leg: (from: LatLon, to: LatLon, region: String, mainRoads: Boolean) -> Route?,
    /** Fichier où garder les points de passage entre deux lancements (calcul long sur le téléphone). */
    private val cacheFile: () -> java.io.File? = { null },
    /** Clé des graphes installés (date de chaque graphe) : le cache est refait si une carte change. */
    private val graphStamp: (String) -> Long = { 0L },
    /** Contours de la région ([lon, lat] à plat) : on n'examine que les routes proches de la limite. */
    private val outline: (String) -> List<DoubleArray>? = { null },
) {
    /** Nombre de calculs de tronçons du dernier appel à plan() (mesure, tests). */
    var lastEvaluations = 0; private set
    /** Le dernier calcul a dépassé le temps permis. */
    var lastTimedOut = false; private set
    private var cacheKey: Set<String> = emptySet()
    private var cache: List<Gateway> = emptyList()

    /** Points de passage entre les cartes installées (calculés une fois par ensemble de cartes). */
    @Synchronized
    fun gateways(): List<Gateway> {
        val hs = hoppers()
        if (hs.keys == cacheKey) return cache
        val stamp = hs.keys.sorted().joinToString(",") { "$it@${graphStamp(it)}" }
        loadCache(stamp)?.let { cache = it; cacheKey = hs.keys.toSet(); return it }
        val all = ArrayList<Gateway>()
        for ((id, h) in hs) runCatching { all += scan(id, h, hs) }
        // Par paire de cartes : au plus 8 points, grands axes d'abord, sans doublons à moins de 50 m
        val out = ArrayList<Gateway>()
        all.groupBy { setOf(it.a, it.b) }.forEach { (_, list) ->
            val kept = ArrayList<Gateway>()
            for (g in list.sortedBy { it.roadClass }) {
                if (kept.size >= 8) break
                if (kept.none { Geo.distance(it.p, g.p) < 50 }) kept += g
            }
            out += kept
        }
        cache = out; cacheKey = hs.keys.toSet()
        saveCache(stamp, out)
        return out
    }

    private fun loadCache(stamp: String): List<Gateway>? = runCatching {
        val f = cacheFile() ?: return null
        if (!f.exists()) return null
        val lines = f.readLines()
        if (lines.firstOrNull() != stamp) return null
        lines.drop(1).filter { it.isNotBlank() }.map { l ->
            val p = l.split(';')
            Gateway(LatLon(p[0].toDouble(), p[1].toDouble()), p[2], p[3], p[4].toInt())
        }
    }.getOrNull()

    private fun saveCache(stamp: String, list: List<Gateway>) = runCatching {
        val f = cacheFile() ?: return@runCatching
        f.writeText(stamp + "\n" + list.joinToString("\n") { "${it.p.lat};${it.p.lon};${it.a};${it.b};${it.roadClass}" })
    }

    private fun scan(id: String, h: GraphHopper, hs: Map<String, GraphHopper>): List<Gateway> {
        val g = h.graphHopperStorage
        val na = g.nodeAccess
        val rcEv = h.encodingManager.getEnumEncodedValue(RoadClass.KEY, RoadClass::class.java)
        // Région de chaque cellule de 0,01° (≈ 1 km) : évite un test de polygone par nœud
        val cells = HashMap<Long, String?>()
        fun cellRegion(lat: Double, lon: Double): String? {
            val cy = Math.floor(lat * 100).toLong(); val cx = Math.floor(lon * 100).toLong()
            val key = cy * 100_000 + cx
            if (cells.containsKey(key)) return cells[key]
            val r = locate(LatLon((cy + 0.5) / 100, (cx + 0.5) / 100))
            cells[key] = r
            return r
        }
        val out = ArrayList<Gateway>()
        // Tronçons proches de la limite seulement (requêtes dans l'index spatial le long du contour) ;
        // à défaut de contour, tout le graphe est parcouru (lent sur une grande région).
        val rings = outline(id)
        val it: EdgeCursor = if (rings.isNullOrEmpty()) AllEdges(g.allEdges) else {
            val ids = com.carrotsearch.hppc.IntHashSet()
            val step = 0.02 // ≈ 2 km, requêtes de 2,4 × 1,8 km qui se recouvrent
            for (r in rings) {
                val n = r.size / 2
                for (i in 0 until n) {
                    val x0 = r[2 * i]; val y0 = r[2 * i + 1]
                    val x1 = r[2 * ((i + 1) % n)]; val y1 = r[2 * ((i + 1) % n) + 1]
                    val parts = (maxOf(Math.abs(x1 - x0), Math.abs(y1 - y0)) / step).toInt().coerceAtLeast(1)
                    for (k in 0 until parts) {
                        val x = x0 + (x1 - x0) * k / parts; val y = y0 + (y1 - y0) * k / parts
                        h.locationIndex.query(com.graphhopper.util.shapes.BBox(x - 0.012, x + 0.012, y - 0.009, y + 0.009)) { e -> ids.add(e) }
                    }
                }
            }
            EdgeList(g, ids.toArray().sortedArray())
        }
        while (it.next()) {
            val cls = when (it.get(rcEv)) {
                RoadClass.MOTORWAY -> 0; RoadClass.TRUNK -> 1; RoadClass.PRIMARY -> 2; else -> continue
            }
            val a = it.baseNode; val b = it.adjNode
            val la = na.getLat(a); val lo = na.getLon(a); val lb = na.getLat(b); val lob = na.getLon(b)
            val ca = cellRegion(la, lo); val cb = cellRegion(lb, lob)
            if (ca == cb) continue
            // Limite probable : test exact des deux extrémités
            val pa = LatLon(la, lo); val pb = LatLon(lb, lob)
            val ra = locate(pa); val rb = locate(pb)
            val (outside, other) = when {
                ra == id && rb != null && rb != id -> pb to rb
                rb == id && ra != null && ra != id -> pa to ra
                else -> continue
            }
            val nh = hs[other] ?: continue
            // Le nœud doit exister dans le graphe voisin (route entière dans les deux extraits)
            val snap = nh.locationIndex.findClosest(outside.lat, outside.lon, EdgeFilter.ALL_EDGES)
            if (!snap.isValid || Geo.distance(outside, LatLon(snap.snappedPoint.lat, snap.snappedPoint.lon)) > 15) continue
            out += Gateway(outside, id, other, cls)
        }
        return out
    }

    private class Node(val p: LatLon, val regions: List<String>, val gw: Gateway?)

    /**
     * Meilleur itinéraire de [from] (carte [startRegion]) à [to] (carte [endRegion]) en enchaînant les cartes.
     * [banned] : points de passage à éviter (pour proposer d'autres itinéraires).
     */
    fun plan(from: LatLon, to: LatLon, startRegion: String, endRegion: String, mainRoads: Boolean,
             banned: Set<Gateway> = emptySet(), timeLimitMs: Long = 25_000): List<Pair<Route, Gateway?>>? {
        val deadline = System.currentTimeMillis() + timeLimitMs
        lastTimedOut = false; lastEvaluations = 0
        // Points de passage utiles seulement : à peu près sur le chemin (ellipse autour du vol d'oiseau)
        // et au plus 4 par paire de cartes (autoroutes et voies rapides d'abord) : beaucoup moins de calculs
        val direct = Geo.distance(from, to)
        val gws = gateways().filter { it !in banned }
            .filter { Geo.distance(from, it.p) + Geo.distance(it.p, to) <= direct * 1.25 + 30_000 }
            .groupBy { setOf(it.a, it.b) }.values.flatMap { l -> l.sortedBy { it.roadClass }.take(4) }
        val nodes = ArrayList<Node>()
        nodes += Node(from, listOf(startRegion), null)
        nodes += Node(to, listOf(endRegion), null)
        gws.forEach { nodes += Node(it.p, listOf(it.a, it.b), it) }
        val dist = HashMap<Int, Long>(); val prev = HashMap<Int, Pair<Int, String>>()
        // Heuristique : vol d'oiseau à 110 km/h (temps réel ≈ 1,3 à 1,5 fois le vol d'oiseau à 130) :
        // un peu optimiste sur autoroute, mais la recherche reste courte même entre régions éloignées.
        fun h(i: Int) = (Geo.distance(nodes[i].p, to) / 30.5 * 1000).toLong()
        val pq = PriorityQueue<Pair<Int, Long>>(compareBy { it.second })
        dist[0] = 0; pq += 0 to h(0)
        val closed = HashSet<Int>()
        while (pq.isNotEmpty()) {
            val (u, _) = pq.poll()
            if (!closed.add(u)) continue
            if (u == 1) break
            if (System.currentTimeMillis() > deadline) { lastTimedOut = true; return null }
            val du = dist[u] ?: continue
            for (r in nodes[u].regions) {
                // Les 5 points de passage les plus prometteurs (vol d'oiseau jusqu'à eux, puis jusqu'à l'arrivée)
                val targets = nodes.indices.filter { v ->
                    v != u && v !in closed && (if (v == 1) endRegion == r else r in nodes[v].regions)
                }.sortedBy { v -> Geo.distance(nodes[u].p, nodes[v].p) + Geo.distance(nodes[v].p, to) }.take(5)
                for (v in targets) {
                    lastEvaluations++
                    val c = cost(nodes[u].p, nodes[v].p, r) ?: continue
                    val nd = du + c
                    if (nd < (dist[v] ?: Long.MAX_VALUE)) {
                        dist[v] = nd; prev[v] = u to r
                        pq += v to nd + h(v)
                    }
                }
            }
        }
        if (!prev.containsKey(1)) return null
        // Tracé complet seulement pour les tronçons retenus
        val chain = ArrayList<Pair<Int, String>>()
        var v = 1
        while (v != 0) { val (u, r) = prev[v]!!; chain += u to r; v = u }
        chain.reverse()
        val legs = ArrayList<Pair<Route, Gateway?>>()
        for ((i, step) in chain.withIndex()) {
            val (u, r) = step
            val target = if (i + 1 < chain.size) chain[i + 1].first else 1
            val route = leg(nodes[u].p, nodes[target].p, r, mainRoads) ?: (if (mainRoads) leg(nodes[u].p, nodes[target].p, r, false) else null) ?: return null
            legs += route to nodes[u].gw
        }
        return legs
    }

    companion object {
        const val MULTI = "multi:"

        /** Régions d'un itinéraire (une seule, ou plusieurs pour un trajet entre cartes). */
        fun regionsOf(regionId: String): List<String> =
            if (regionId.startsWith(MULTI)) regionId.removePrefix(MULTI).split(',').filter { it.isNotEmpty() } else listOf(regionId)

        /** Tronçons mis bout à bout (le point commun n'est gardé qu'une fois). */
        fun concat(legs: List<Route>, announceVia: Boolean = false): Route {
            if (legs.size == 1) return legs[0]
            val pts = ArrayList<LatLon>()
            val man = ArrayList<Maneuver>()
            val rc = ArrayList<Span>(); val ms = ArrayList<Span>(); val tm = ArrayList<Span>()
            var dist = 0.0; var time = 0L
            for ((k, r) in legs.withIndex()) {
                val shift = if (k == 0) 0 else pts.size - 1
                if (k == 0) pts += r.points else pts += r.points.drop(1)
                fun sh(s: List<Span>, to: MutableList<Span>) = s.forEach { to += it.copy(first = it.first + shift, last = it.last + shift) }
                sh(r.roadClasses, rc); sh(r.maxSpeeds, ms); sh(r.times, tm)
                for (m in r.maneuvers) {
                    if (k > 0 && m.type == ManeuverType.DEPART) continue
                    if (k < legs.size - 1 && m.type == ManeuverType.ARRIVE) {
                        if (announceVia) man += m.copy(type = ManeuverType.VIA, atMeters = m.atMeters + dist)
                        continue
                    }
                    man += m.copy(atMeters = m.atMeters + dist)
                }
                dist += r.distanceMeters; time += r.durationMillis
            }
            val ids = legs.flatMap { regionsOf(it.regionId) }.distinct()
            return Route(legs[0].mode, pts, Geo.cumulative(pts), dist, time, man,
                MULTI + ids.joinToString(","), roadClasses = rc, maxSpeeds = ms, times = tm, mainRoads = legs.all { it.mainRoads })
        }
    }
}

/** Parcours de tronçons : tout le graphe, ou une liste (tronçons proches de la limite). */
private interface EdgeCursor {
    fun next(): Boolean
    val baseNode: Int
    val adjNode: Int
    fun get(ev: com.graphhopper.routing.ev.EnumEncodedValue<RoadClass>): RoadClass
}

private class AllEdges(private val it: com.graphhopper.routing.util.AllEdgesIterator) : EdgeCursor {
    override fun next() = it.next()
    override val baseNode get() = it.baseNode
    override val adjNode get() = it.adjNode
    override fun get(ev: com.graphhopper.routing.ev.EnumEncodedValue<RoadClass>): RoadClass = it.get(ev)
}

private class EdgeList(private val g: com.graphhopper.storage.Graph, private val ids: IntArray) : EdgeCursor {
    private var i = -1
    private var cur: com.graphhopper.util.EdgeIteratorState? = null
    override fun next(): Boolean { i++; if (i >= ids.size) return false; cur = g.getEdgeIteratorState(ids[i], Int.MIN_VALUE); return true }
    override val baseNode get() = cur!!.baseNode
    override val adjNode get() = cur!!.adjNode
    override fun get(ev: com.graphhopper.routing.ev.EnumEncodedValue<RoadClass>): RoadClass = cur!!.get(ev)
}

/** Données de carrefours de plusieurs cartes à la fois (itinéraire entre cartes). */
class CompositeJunctions(private val parts: List<JunctionLookup>) : JunctionLookup {
    override fun near(kind: String, p: LatLon, radiusM: Double): List<JunctionRec> = parts.flatMap { it.near(kind, p, radiusM) }
        .distinctBy { "${it.kind}|${"%.6f".format(java.util.Locale.ROOT, it.lat)}|${"%.6f".format(java.util.Locale.ROOT, it.lon)}" }
    override val dataVersion: Int get() = parts.minOfOrNull { it.dataVersion } ?: 0
}

/** Cartes à télécharger pour un trajet (estimation à vol d'oiseau, un point tous les 3 km). */
object MissingMaps {
    fun along(from: LatLon, to: LatLon, regionsAt: (LatLon) -> List<String>, installed: Set<String>): List<String> {
        val d = Geo.distance(from, to)
        val n = (d / 3_000).toInt().coerceIn(1, 2_000)
        val out = LinkedHashSet<String>()
        for (i in 0..n) {
            val f = i.toDouble() / n
            val p = LatLon(from.lat + (to.lat - from.lat) * f, from.lon + (to.lon - from.lon) * f)
            val rs = regionsAt(p)
            if (rs.isEmpty() || rs.any { it in installed }) continue
            out += rs.first()
        }
        return out.toList()
    }
}

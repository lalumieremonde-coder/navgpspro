package fr.navgps.app.routing

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Passage de frontière entre deux jeux de tuiles (route présente dans les deux). */
data class Crossing(val a: String, val b: String, val p: LatLon, val roadClass: String = "")

/**
 * Routage entièrement hors ligne avec Valhalla.
 *
 * Un « jeu de tuiles » (dataset) est construit d'un seul tenant sur GitHub (France + pays voisins proches, Espagne-Portugal…) :
 * toutes les régions installées d'un même jeu forment un seul réseau routier, donc les trajets entre régions
 * se calculent directement. Entre deux jeux différents, le trajet passe par un point de frontière ([crossings]).
 *
 * Les appels sont bloquants : à exécuter sur Dispatchers.Default / IO.
 */
class OfflineRouter(private val engineFactory: (File) -> ValhallaEngine) {
    private val engines = ConcurrentHashMap<String, ValhallaEngine>()
    private val engineDirs = ConcurrentHashMap<String, File>()
    private val junctions = ConcurrentHashMap<String, JunctionLookup>()
    /** Points de passage « près d'une ville » (étapes ville) : calés sur une route principale. */
    private val cityPoints = ConcurrentHashMap.newKeySet<LatLon>()

    /** Carte installée qui couvre un point (fourni par l'application). */
    var locator: ((LatLon) -> String?)? = null
    /** Jeu de tuiles d'une région installée (fourni par l'application). */
    var datasetOfRegion: ((String) -> String?)? = null
    /** Passages de frontière entre jeux de tuiles (manifeste des tuiles). */
    @Volatile var crossings: List<Crossing> = emptyList()

    /** Explication du dernier échec d'un trajet entre jeux de tuiles, sinon null. */
    @Volatile var lastMultiError: String? = null

    // ---------- Jeux de tuiles ----------

    @Synchronized
    fun openDataset(id: String, tilesDir: File): Boolean {
        if (engineDirs[id] == tilesDir && engines.containsKey(id)) return true
        closeDataset(id)
        if (!tilesDir.isDirectory || tilesDir.list().isNullOrEmpty()) return false
        val e = runCatching { engineFactory(tilesDir) }.getOrNull() ?: return false
        engines[id] = e; engineDirs[id] = tilesDir
        return true
    }

    @Synchronized
    fun closeDataset(id: String) {
        engines.remove(id)?.let { e -> lockOf(e).withLock { runCatching { e.close() } } }
        engineDirs.remove(id)
    }

    @Synchronized
    fun closeAll() { engines.keys.toList().forEach { closeDataset(it) } }

    val loadedDatasets: Set<String> get() = engines.keys
    fun hasRouting() = engines.isNotEmpty()

    // ---------- Carrefours (voies, panneaux, péages…) : par région ----------

    @Synchronized
    fun openJunctions(regionId: String, file: File) {
        (junctions.remove(regionId) as? JunctionDb)?.close()
        JunctionDb.open(file)?.let { junctions[regionId] = it }
    }

    @Synchronized
    fun close(regionId: String) { (junctions.remove(regionId) as? JunctionDb)?.close() }

    /** Android manque de mémoire (application en arrière-plan, pas de guidage) : copies en mémoire des carrefours libérées. */
    fun trimCaches() { junctions.values.forEach { (it as? JunctionDb)?.trim() } }

    fun hasJunctions(regionId: String) = junctions.containsKey(regionId)
    fun junctionsFor(regionId: String): JunctionLookup? =
        if (regionId.startsWith(MultiRegionPlanner.MULTI)) MultiRegionPlanner.regionsOf(regionId).mapNotNull { junctions[it] }
            .takeIf { it.isNotEmpty() }?.let { if (it.size == 1) it[0] else CompositeJunctions(it) }
        else junctions[regionId]

    /** Tests : données de carrefours en mémoire. */
    internal fun setJunctions(regionId: String, lookup: JunctionLookup) { junctions[regionId] = lookup }

    // ---------- Outils ----------

    private fun datasetAt(p: LatLon): String? {
        val ds = locator?.invoke(p)?.let { datasetOfRegion?.invoke(it) }
        if (ds != null && engines.containsKey(ds)) return ds
        return if (engines.size == 1) engines.keys.first() else null
    }

    private fun <T> call(ds: String, f: (ValhallaEngine) -> T): T {
        val e = engines[ds] ?: throw ValhallaError(-1, NO_TILES)
        return lockOf(e).withLock { f(e) }
    }

    /** Un verrou par moteur (un moteur Valhalla ne sert qu'une requête à la fois). */
    private val locks = java.util.Collections.synchronizedMap(java.util.WeakHashMap<ValhallaEngine, java.util.concurrent.locks.ReentrantLock>())
    private fun lockOf(e: ValhallaEngine) = locks.getOrPut(e) { java.util.concurrent.locks.ReentrantLock() }
    private inline fun <T> java.util.concurrent.locks.ReentrantLock.withLock(f: () -> T): T { lock(); try { return f() } finally { unlock() } }

    /** Comme [call], mais renonce aussitôt si le moteur est occupé par un autre calcul (jamais d'attente). */
    private fun <T> tryCall(ds: String, f: (ValhallaEngine) -> T): T? {
        val e = engines[ds] ?: return null
        val l = lockOf(e)
        if (!l.tryLock()) return null
        try { return f(e) } finally { l.unlock() }
    }

    /** Régions traversées (un point tous les 3 km) : sert aux données de carrefours. */
    private fun regionsAlong(points: List<LatLon>, cumul: DoubleArray, fallback: String): String {
        val loc = locator ?: return fallback
        if (points.isEmpty()) return fallback
        val ids = LinkedHashSet<String>()
        var d = 0.0
        val total = cumul.last()
        while (true) {
            loc(Geo.pointAt(points, cumul, d))?.let { ids += it }
            if (d >= total) break
            d = (d + 3_000).coerceAtMost(total)
        }
        return when (ids.size) { 0 -> fallback; 1 -> ids.first(); else -> MultiRegionPlanner.MULTI + ids.joinToString(",") }
    }

    private fun friendly(e: Throwable): String {
        val code = (e as? ValhallaError)?.code ?: -1
        val msg = e.message ?: ""
        return when {
            msg == NO_TILES -> NO_TILES
            code in 170..172 || msg.contains("No suitable edges") ->
                "Aucune route trouvée près du départ ou de l'arrivée. Le réseau routier de cette zone est-il installé ?"
            code in 440..449 || msg.contains("No path could be found") ->
                "Aucun itinéraire trouvé entre ces points avec les cartes installées."
            code in 150..159 || msg.contains("exceeds") -> "Trajet trop long pour ce mode de déplacement."
            else -> "Itinéraire introuvable ($msg)."
        }
    }

    private class Raw(val route: Route, val edges: LongArray)

    /** Calcul dans un jeu de tuiles : itinéraire (et variantes), puis attributs des routes et données de carrefours. */
    private fun compute(ds: String, locs: List<VLocation>, mode: TravelMode, mainRoads: Boolean, alternates: Int, announceVia: Boolean,
                        exclude: List<List<LatLon>> = emptyList()): List<Raw> {
        val useMain = mainRoads && mode == TravelMode.CAR
        val rsp = call(ds) { it.route(ValhallaJson.routeRequest(locs, mode, useMain, alternates, exclude)) }
        val trips = ValhallaJson.parseRoute(rsp, announceVia)
        if (trips.isEmpty()) throw ValhallaError(442, "No path could be found for input")
        return trips.map { t ->
            val cumul = Geo.cumulative(t.points)
            val edges = runCatching { ValhallaJson.parseEdges(call(ds) { it.traceAttributes(ValhallaJson.traceRequest(t.points, mode, useMain)) }) }
                .getOrDefault(emptyList())
            // Durées réalistes en voiture (Valhalla roule presque à la vitesse limite)
            val car = mode == TravelMode.CAR
            val duration = if (car) (t.durationMillis * (if (edges.isNotEmpty()) ValhallaJson.carFactor(edges) else 1.15)).toLong() else t.durationMillis
            val (rc, ms, tm) = ValhallaJson.spans(t.points, cumul, edges, duration,
                weight = if (car) { e -> ValhallaJson.carTimeFactor(e.roadClass) } else { _ -> 1.0 })
            val regionId = regionsAlong(t.points, cumul, ds)
            val runs = ValhallaJson.laneRuns(cumul, edges)
            // Simples virages (pas de vraie route qui part ailleurs) : pas de consigne « tournez »
            val maneuvers = if (car) t.maneuvers.filterNot { m -> runCatching { ValhallaJson.isBend(m, cumul, edges) }.getOrDefault(false) } else t.maneuvers
            val enriched = (junctionsFor(regionId)?.let { j -> runCatching { JunctionEnricher.enrich(t.points, cumul, maneuvers, j) }.getOrNull() } ?: maneuvers)
                .map { m -> if (m.lanes != null && !ValhallaJson.lanesPlausible(m.lanes.size, m.atMeters, runs)) m.copy(lanes = null) else m }
            // Voies de la route suivie (conseil de voie à l'avance), en tronçons de points comme les autres attributs
            val laneSpans = ValhallaJson.spans(t.points, cumul, edges.map { e -> ValhallaJson.Edge(e.id, e.lanes.toString(), 0, e.lengthM, e.speedKmh, false) }, 0L).first
            Raw(Route(mode, t.points, cumul, t.distanceMeters, duration, enriched, regionId,
                roadClasses = rc, maxSpeeds = ms, times = tm, mainRoads = useMain,
                signals = ValhallaJson.signals(cumul, edges), laneCounts = laneSpans), edges.map { it.id }.toLongArray())
        }
    }

    // ---------- API ----------

    /** Calage d'une position sur la route la plus proche (hors navigation). */
    fun snapToRoad(p: LatLon, mode: TravelMode, regionId: String? = null, maxMeters: Double = 30.0): LatLon? {
        val ds = datasetAt(p) ?: return null
        // Calage de la position : si le moteur calcule un itinéraire, on n'attend pas (position brute)
        val q = runCatching { tryCall(ds) { it.traceAttributes(ValhallaJson.snapRequest(p, mode, maxMeters)) }?.let { ValhallaJson.parseSnap(it) } }.getOrNull() ?: return null
        return q.takeIf { Geo.distance(p, it) <= maxMeters }
    }

    /** [heading] : cap actuel (recalcul en route) ; l'itinéraire part alors dans le sens de la marche. */
    fun route(from: LatLon, to: LatLon, mode: TravelMode, preferredRegion: String? = null, mainRoads: Boolean = false, heading: Double? = null): RouteResult {
        lastMultiError = null
        if (engines.isEmpty()) return RouteResult.Failure(NO_TILES)
        if (needsSeveralMaps(from, to)) return crossDataset(from, to, mode, mainRoads)?.let { RouteResult.Success(it) }
            ?: RouteResult.Failure(lastMultiError ?: "Aucun passage trouvé entre les cartes installées.")
        val ds = datasetAt(from) ?: datasetAt(to) ?: return RouteResult.Failure(NO_TILES)
        return runCatching { compute(ds, listOf(VLocation(from, heading = heading), VLocation(to)), mode, mainRoads, 0, false).first().route }
            .fold({ RouteResult.Success(it) }, { RouteResult.Failure(friendly(it)) })
    }

    /**
     * Réorientation : itinéraire qui CONTINUE dans le sens de la marche. Départ calé dans le sens du [heading],
     * et la route parcourue juste derrière la voiture (40 m à 1,5 km en arrière) interdite, pour qu'il ne propose
     * pas de faire demi-tour pour revenir à l'ancien itinéraire, même si c'est plus long.
     */
    fun routeOnward(from: LatLon, heading: Double, to: LatLon, mode: TravelMode, mainRoads: Boolean = false): RouteResult {
        lastMultiError = null
        if (engines.isEmpty()) return RouteResult.Failure(NO_TILES)
        if (needsSeveralMaps(from, to)) return route(from, to, mode, mainRoads = mainRoads, heading = heading)
        val ds = datasetAt(from) ?: return RouteResult.Failure(NO_TILES)
        val behind = behindPolygon(from, heading)
        return runCatching { compute(ds, listOf(VLocation(from, heading = heading), VLocation(to)), mode, mainRoads, 0, false, listOf(behind)).first().route }
            .recoverCatching { compute(ds, listOf(VLocation(from, heading = heading), VLocation(to)), mode, mainRoads, 0, false).first().route }
            .fold({ RouteResult.Success(it) }, { RouteResult.Failure(friendly(it)) })
    }

    /** Rectangle de 120 m de large derrière la voiture, de 40 m à 1,5 km en arrière (anneau fermé). */
    internal fun behindPolygon(p: LatLon, heading: Double, near: Double = 40.0, far: Double = 1_500.0, half: Double = 60.0): List<LatLon> {
        val back = Math.toRadians(heading + 180)
        val side = Math.toRadians(heading + 90)
        val mLat = 111_320.0; val mLon = 111_320.0 * Math.cos(Math.toRadians(p.lat))
        fun at(along: Double, across: Double) = LatLon(
            p.lat + (along * Math.cos(back) + across * Math.cos(side)) / mLat,
            p.lon + (along * Math.sin(back) + across * Math.sin(side)) / mLon)
        val ring = listOf(at(near, -half), at(far, -half), at(far, half), at(near, half))
        return ring + ring.first()
    }

    /** Passage par des points (retour vers l'itinéraire, étapes). */
    fun routeVia(points: List<LatLon>, mode: TravelMode, preferredRegion: String? = null, mainRoads: Boolean = false,
                 announceVia: Boolean = false, heading: Double? = null): RouteResult {
        lastMultiError = null
        if (engines.isEmpty()) return RouteResult.Failure(NO_TILES)
        if (points.size == 2) return route(points[0], points[1], mode, preferredRegion, mainRoads, heading)
        val dss = points.map { datasetAt(it) }
        if (dss.all { it != null && it == dss[0] }) {
            val locs = points.mapIndexed { i, p ->
                val city = p in cityPoints
                VLocation(p, type = if (city || !announceVia) "through" else "break_through", cityVia = city, heading = if (i == 0) heading else null)
            }
            return runCatching { compute(dss[0]!!, locs, mode, mainRoads, 0, announceVia).first().route }
                .fold({ RouteResult.Success(it) }, { RouteResult.Failure(friendly(it)) })
        }
        // Points dans des jeux de tuiles différents : tronçon par tronçon, mis bout à bout
        val legs = points.zipWithNext().mapIndexed { i, (a, b) -> route(a, b, mode, preferredRegion, mainRoads, if (i == 0) heading else null) }
        val ok = legs.mapNotNull { (it as? RouteResult.Success)?.route }
        return if (ok.size == legs.size) RouteResult.Success(MultiRegionPlanner.concat(ok, announceVia))
        else RouteResult.Failure((legs.firstOrNull { it is RouteResult.Failure } as? RouteResult.Failure)?.message ?: "Itinéraire introuvable.")
    }

    /** Itinéraire avec étapes (adresses = points de passage, villes = passer par la ville ou à côté). */
    fun routeWithStops(from: LatLon, to: LatLon, stops: List<Waypoint>, mode: TravelMode, mainRoads: Boolean = false, heading: Double? = null): RouteResult {
        if (stops.isEmpty()) return route(from, to, mode, mainRoads = mainRoads, heading = heading)
        var err: String? = null
        val r = StopPlanner.plan(from, to, stops,
            via = { pts ->
                val h = if (pts[0] == from) heading else null
                val res = if (pts.size == 2) route(pts[0], pts[1], mode, mainRoads = mainRoads, heading = h) else routeVia(pts, mode, mainRoads = mainRoads, announceVia = true, heading = h)
                (res as? RouteResult.Success)?.route.also { if (res is RouteResult.Failure) err = res.message }
            },
            snapCity = { w -> snapNearCity(w.location, mode) },
            lookup = { rt -> junctionsFor(rt.regionId) },
        )
        return r?.let { RouteResult.Success(it) } ?: RouteResult.Failure(err ?: "Itinéraire avec étapes introuvable.")
    }

    /**
     * Point de passage pour « passer par une ville » : le centre de la ville, que Valhalla cale sur la route
     * principale la plus proche (ni autoroute, ni bretelle : pas de demi-tour sur la mauvaise chaussée).
     */
    fun snapNearCity(p: LatLon, mode: TravelMode): LatLon? {
        if (mode == TravelMode.CAR) cityPoints += p
        return p
    }

    /**
     * Itinéraires au choix avant le départ : le plus rapide (ou grands axes selon le réglage), les variantes
     * proposées par Valhalla, et l'autre option (grands axes / plus rapide).
     * Les doublons (plus de 80 % de tronçons communs) et les détours de plus de 50 % sont écartés.
     */
    fun routeOptions(from: LatLon, to: LatLon, mode: TravelMode, preferredRegion: String? = null, mainRoads: Boolean = false, alternatives: Int = 2): RouteOptions {
        lastMultiError = null
        if (engines.isEmpty()) return RouteOptions(emptyList(), NO_TILES)
        val cands = ArrayList<Raw>()
        if (needsSeveralMaps(from, to)) {
            val best = crossDataset(from, to, mode, mainRoads) ?: return RouteOptions(emptyList(), lastMultiError ?: "Aucun passage trouvé entre les cartes installées.")
            cands += Raw(best, LongArray(0))
            if (alternatives > 0 && mode == TravelMode.CAR) crossDataset(from, to, mode, !mainRoads)?.let { cands += Raw(it, LongArray(0)) }
        } else {
            val ds = datasetAt(from) ?: datasetAt(to) ?: return RouteOptions(emptyList(), NO_TILES)
            val first = runCatching { compute(ds, listOf(VLocation(from), VLocation(to)), mode, mainRoads, alternatives, false) }
            first.exceptionOrNull()?.let { return RouteOptions(emptyList(), friendly(it)) }
            cands += first.getOrThrow()
            if (alternatives > 0 && mode == TravelMode.CAR) {
                runCatching { compute(ds, listOf(VLocation(from), VLocation(to)), mode, !mainRoads, 0, false) }.getOrNull()?.firstOrNull()?.let { cands += it }
                // Valhalla ne propose souvent aucune variante : on en fabrique en interdisant une partie du meilleur trajet
                val best = cands.first().route
                for ((a, b) in listOf(0.3 to 0.7, 0.12 to 0.45, 0.55 to 0.88)) {
                    if (distinct(cands).size >= alternatives + 1) break
                    val blocks = blockers(best, a, b).takeIf { it.isNotEmpty() } ?: continue
                    runCatching { compute(ds, listOf(VLocation(from), VLocation(to)), mode, mainRoads, 0, false, blocks) }
                        .getOrNull()?.firstOrNull()?.let { cands += it }
                }
            }
        }
        val kept = distinct(cands).take(alternatives + 1)
        val fastest = kept.minOf { it.route.durationMillis }
        return RouteOptions(kept.map { raw ->
            val r = raw.route
            r.copy(label = when {
                kept.size == 1 -> ""
                r.durationMillis == fastest && r.mainRoads -> "Le plus rapide · grands axes"
                r.durationMillis == fastest -> "Le plus rapide"
                r.mainRoads -> "Grands axes"
                else -> "Autre itinéraire"
            })
        }, null)
    }

    /**
     * Petits carrés (≈ 250 m) posés sur le meilleur trajet entre les fractions [a] et [b] de sa longueur,
     * à au moins 2 km du départ et de l'arrivée : Valhalla doit passer ailleurs.
     */
    private fun blockers(r: Route, a: Double, b: Double): List<List<LatLon>> {
        val total = r.cumulative.lastOrNull() ?: return emptyList()
        if (total < 8_000) return emptyList()
        val from = maxOf(total * a, 2_000.0); val to = minOf(total * b, total - 2_000.0)
        if (to <= from) return emptyList()
        val step = maxOf(1_500.0, (to - from) / 12)
        val out = ArrayList<List<LatLon>>()
        var d = from
        while (d <= to && out.size < 14) {
            val p = Geo.pointAt(r.points, r.cumulative, d)
            val dLat = 125.0 / 111_320.0
            val dLon = 125.0 / (111_320.0 * kotlin.math.cos(Math.toRadians(p.lat)).coerceAtLeast(0.2))
            out += listOf(LatLon(p.lat - dLat, p.lon - dLon), LatLon(p.lat - dLat, p.lon + dLon), LatLon(p.lat + dLat, p.lon + dLon),
                LatLon(p.lat + dLat, p.lon - dLon), LatLon(p.lat - dLat, p.lon - dLon))
            d += step
        }
        return out
    }

    /** Garde l'ordre, écarte les itinéraires trop proches d'un précédent ou bien plus longs que le meilleur. */
    private fun distinct(cands: List<Raw>): List<Raw> {
        if (cands.isEmpty()) return cands
        val fastest = cands.minOf { it.route.durationMillis }.toDouble()
        val out = ArrayList<Raw>()
        for (c in cands) {
            if (c.route.durationMillis > fastest * 1.5 + 120_000) continue
            if (out.any { o -> shared(o, c) > 0.8 }) continue
            out += c
        }
        return out
    }

    /** Part des tronçons de [b] déjà présents dans [a] (en nombre d'arêtes, ou en points faute d'identifiants). */
    private fun shared(a: Raw, b: Raw): Double {
        if (a.edges.isNotEmpty() && b.edges.isNotEmpty()) {
            val set = a.edges.toHashSet()
            return b.edges.count { it in set }.toDouble() / b.edges.size
        }
        val ra = a.route; val rb = b.route
        if (rb.points.isEmpty()) return 1.0
        val step = maxOf(1, rb.points.size / 200)
        var n = 0; var hit = 0
        for (i in rb.points.indices step step) {
            n++
            val pr = Geo.project(rb.points[i], ra.points, ra.cumulative)
            if (pr != null && pr.offsetMeters < 20) hit++
        }
        return hit.toDouble() / n
    }

    /** Sans objet avec Valhalla (gardé pour l'interface) : les régions d'un même jeu de tuiles forment un seul réseau. */
    fun prepareSeveralMaps() {}

    /** Le trajet entre ces deux points demande-t-il plusieurs jeux de tuiles (passage de frontière) ? */
    fun needsSeveralMaps(from: LatLon, to: LatLon): Boolean {
        val a = datasetAt(from); val b = datasetAt(to)
        return a != null && b != null && a != b
    }

    // ---------- Entre deux jeux de tuiles ----------

    /** Suite de jeux de tuiles reliés par des passages, de [a] à [b] (au plus 3 jeux). */
    private fun datasetPath(a: String, b: String): List<String>? {
        val links = crossings.filter { engines.containsKey(it.a) && engines.containsKey(it.b) }
            .flatMap { listOf(it.a to it.b, it.b to it.a) }.toSet()
        if ((a to b) in links) return listOf(a, b)
        val mid = engines.keys.firstOrNull { m -> (a to m) in links && (m to b) in links } ?: return null
        return listOf(a, mid, b)
    }

    private fun crossingsBetween(a: String, b: String, from: LatLon, to: LatLon): List<LatLon> =
        crossings.filter { (it.a == a && it.b == b) || (it.a == b && it.b == a) }
            .sortedBy { Geo.distance(from, it.p) + Geo.distance(it.p, to) }
            .take(MAX_CROSSINGS).map { it.p }

    private fun times(ds: String, src: List<LatLon>, dst: List<LatLon>): Array<Array<Double?>> =
        runCatching { ValhallaJson.parseMatrix(call(ds) { it.matrix(ValhallaJson.matrixRequest(src, dst, TravelMode.CAR)) }, src.size, dst.size) }
            .getOrElse { Array(src.size) { i -> Array<Double?>(dst.size) { j -> Geo.distance(src[i], dst[j]) * 1.3 / 25.0 } } }

    /** Trajet voiture qui change de jeu de tuiles : meilleur passage de frontière (matrices de durées), puis tronçons mis bout à bout. */
    private fun crossDataset(from: LatLon, to: LatLon, mode: TravelMode, mainRoads: Boolean): Route? {
        if (mode != TravelMode.CAR) { lastMultiError = (if (mode == TravelMode.BIKE) "À vélo" else "À pied") + ", le trajet doit rester dans un même jeu de cartes."; return null }
        val a = datasetAt(from) ?: return null; val b = datasetAt(to) ?: return null
        val path = datasetPath(a, b) ?: run {
            lastMultiError = "Aucun passage de frontière connu entre ces cartes. Mettez à jour le réseau routier dans « Cartes hors ligne »."
            return null
        }
        // Couches : départ, passages de chaque frontière, arrivée ; coût cumulé minimal par programmation dynamique
        val layers = ArrayList<List<LatLon>>()
        layers += listOf(from)
        for (h in 0 until path.size - 1) {
            val c = crossingsBetween(path[h], path[h + 1], from, to)
            if (c.isEmpty()) { lastMultiError = "Aucun passage de frontière connu entre ces cartes."; return null }
            layers += c
        }
        layers += listOf(to)
        val cost = ArrayList<DoubleArray>(); val back = ArrayList<IntArray>()
        cost += doubleArrayOf(0.0); back += intArrayOf(-1)
        for (h in 1 until layers.size) {
            val m = times(path[h - 1], layers[h - 1], layers[h])
            val c = DoubleArray(layers[h].size) { Double.MAX_VALUE }; val bk = IntArray(layers[h].size) { -1 }
            for (i in layers[h - 1].indices) {
                if (cost[h - 1][i] == Double.MAX_VALUE) continue
                for (j in layers[h].indices) {
                    val t = m[i][j] ?: continue
                    val v = cost[h - 1][i] + t
                    if (v < c[j]) { c[j] = v; bk[j] = i }
                }
            }
            cost += c; back += bk
        }
        if (cost.last()[0] == Double.MAX_VALUE) { lastMultiError = "Aucun passage trouvé entre les cartes installées."; return null }
        val chosen = ArrayList<LatLon>()
        var j = 0
        for (h in layers.size - 1 downTo 1) { chosen += layers[h][j]; j = back[h][j] }
        chosen += from
        chosen.reverse()
        // Tronçons : chacun part exactement du bout du précédent (la route frontalière existe dans les deux jeux)
        val legs = ArrayList<Route>()
        var start = from
        for (h in path.indices) {
            val end = chosen[h + 1]
            val leg = runCatching { compute(path[h], listOf(VLocation(start), VLocation(end)), mode, mainRoads, 0, false).first().route }
                .getOrElse { lastMultiError = friendly(it); return null }
            legs += leg
            start = leg.points.lastOrNull() ?: end
        }
        return MultiRegionPlanner.concat(legs)
    }

    companion object {
        const val NO_TILES = "Réseau routier (Valhalla) non installé. Ouvrez « Cartes hors ligne » et touchez « Réseau routier » pour le télécharger."
        private const val MAX_CROSSINGS = 12
    }
}

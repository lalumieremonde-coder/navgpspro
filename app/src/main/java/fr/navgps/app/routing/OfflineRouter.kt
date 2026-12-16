package fr.navgps.app.routing

import com.carrotsearch.hppc.IntHashSet

import com.graphhopper.GHRequest
import com.graphhopper.GraphHopper
import com.graphhopper.GraphHopperConfig
import com.graphhopper.config.CHProfile
import com.graphhopper.config.Profile
import com.graphhopper.routing.util.EdgeFilter
import com.graphhopper.routing.ev.RoadClass
import com.graphhopper.util.Instruction
import com.graphhopper.util.RoundaboutInstruction
import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Configuration GraphHopper. DOIT rester identique à tools/graph-builder (GraphBuilder.config),
 * sinon le chargement du graphe échoue.
 */
object GraphHopperSetup {

    /** Profils dotés d'une préparation CH (accélération) dans un graphe existant. */
    fun chProfilesIn(graphDir: File): List<String> =
        listOf("car", "foot").filter { File(graphDir, "nodes_ch_$it").exists() }.ifEmpty { listOf("car") }

    /**
     * @param chProfiles profils accélérés (CH). Les graphes construits sur le téléphone n'accélèrent que la voiture
     * (la préparation piéton demande trop de mémoire) ; les paquets préparés sur ordinateur accélèrent les deux.
     */
    fun config(graphDir: String, chProfiles: List<String> = chProfilesIn(File(graphDir))): GraphHopperConfig = GraphHopperConfig().apply {
        putObject("graph.location", graphDir)
        putObject("graph.flag_encoders", "car,foot")
        putObject("graph.encoded_values", "road_class,road_environment,max_speed,roundabout")
        // Projection mémoire : faible consommation de RAM sur téléphone
        putObject("graph.dataaccess", "MMAP")
        putObject("import.osm.ignored_highways", "")
        setProfiles(
            listOf(
                Profile("car").setVehicle("car").setWeighting("fastest").setTurnCosts(false),
                Profile("foot").setVehicle("foot").setWeighting("fastest").setTurnCosts(false),
            )
        )
        setCHProfiles(chProfiles.map { CHProfile(it) })
    }
}

/**
 * Routage entièrement hors ligne : un graphe GraphHopper par région installée.
 * Les appels sont bloquants : à exécuter sur Dispatchers.Default / IO.
 */
class OfflineRouter {
    private val hoppers = ConcurrentHashMap<String, GraphHopper>()
    private val chByRegion = ConcurrentHashMap<String, List<String>>()
    private val junctions = ConcurrentHashMap<String, JunctionLookup>()

    /** Carte installée qui couvre un point (fourni par l'application) : nécessaire aux trajets entre cartes. */
    var locator: ((LatLon) -> String?)? = null

    /** Fichier des points de passage entre cartes (fourni par l'application). */
    var gatewayCacheFile: File? = null
    private val graphDirs = ConcurrentHashMap<String, File>()

    private val planner = MultiRegionPlanner(
        hoppers = { hoppers },
        locate = { p -> locator?.invoke(p) },
        cost = { a, b, region -> quickTime(a, b, region) },
        leg = { a, b, region, main -> (routes(listOf(a, b), TravelMode.CAR, region, main, 0, onlyRegion = true) as? MultiResult.Ok)?.routes?.firstOrNull()?.route },
        cacheFile = { gatewayCacheFile },
        graphStamp = { id -> graphDirs[id]?.let { File(it, "properties").lastModified() } ?: 0L },
        outline = { id -> outlineOf?.invoke(id) },
    )

    /** Contour d'une région installée ([lon, lat] à plat), fourni par l'application. */
    var outlineOf: ((String) -> List<DoubleArray>?)? = null

    /** Durée seule (voiture, CH) : pas de tracé, pas d'instructions, pas d'enrichissement. Quelques millisecondes. */
    /** Durées déjà calculées entre deux points d'une carte (points de passage surtout). */
    private val quickCache = ConcurrentHashMap<String, Long>()

    private fun quickTime(a: LatLon, b: LatLon, region: String): Long? {
        val key = "%.5f,%.5f>%.5f,%.5f@%s".format(Locale.ROOT, a.lat, a.lon, b.lat, b.lon, region)
        quickCache[key]?.let { return if (it < 0) null else it }
        val t = quickTimeCompute(a, b, region)
        if (quickCache.size > 50_000) quickCache.clear()
        quickCache[key] = t ?: -1L
        return t
    }

    private fun quickTimeCompute(a: LatLon, b: LatLon, region: String): Long? {
        val h = hoppers[region] ?: return null
        val req = GHRequest(a.lat, a.lon, b.lat, b.lon).setProfile("car")
        req.hints.putObject("instructions", false)
        req.hints.putObject("calc_points", false)
        if ("car" !in chByRegion[region].orEmpty()) req.hints.putObject("ch.disable", true)
        val rsp = runCatching { h.route(req) }.getOrNull() ?: return null
        if (rsp.hasErrors()) return null
        return rsp.best.time
    }

    /** Voies et directions des panneaux (junctions.db) : facultatif, enrichit les manœuvres. */
    @Synchronized
    fun openJunctions(regionId: String, file: File) {
        (junctions.remove(regionId) as? JunctionDb)?.close()
        JunctionDb.open(file)?.let { junctions[regionId] = it }
    }

    fun hasJunctions(regionId: String) = junctions.containsKey(regionId)
    fun junctionsFor(regionId: String): JunctionLookup? =
        if (regionId.startsWith(MultiRegionPlanner.MULTI)) MultiRegionPlanner.regionsOf(regionId).mapNotNull { junctions[it] }
            .takeIf { it.isNotEmpty() }?.let { CompositeJunctions(it) }
        else junctions[regionId]

    /** Tests : données de carrefours en mémoire. */
    internal fun setJunctions(regionId: String, lookup: JunctionLookup) { junctions[regionId] = lookup }

    @Synchronized
    fun open(regionId: String, graphDir: File): Boolean {
        if (hoppers.containsKey(regionId)) return true
        if (!File(graphDir, "properties").exists()) return false
        val ch = GraphHopperSetup.chProfilesIn(graphDir)
        chByRegion[regionId] = ch
        graphDirs[regionId] = graphDir
        val hopper = NavGraphHopper().init(GraphHopperSetup.config(graphDir.absolutePath, ch))
        hopper.setAllowWrites(false)
        val ok = runCatching { hopper.load() }.getOrDefault(false)
        if (ok) hoppers[regionId] = hopper else runCatching { hopper.close() }
        clearMultiCaches()
        return ok
    }

    @Synchronized
    fun close(regionId: String) {
        hoppers.remove(regionId)?.close()
        (junctions.remove(regionId) as? JunctionDb)?.close()
        clearMultiCaches()
    }

    @Synchronized
    fun closeAll() {
        hoppers.values.forEach { runCatching { it.close() } }
        hoppers.clear()
    }

    val loadedRegions: Set<String> get() = hoppers.keys

    /** Calage d'une position sur la route la plus proche (hors navigation). */
    fun snapToRoad(p: LatLon, mode: TravelMode, regionId: String? = null, maxMeters: Double = 30.0): LatLon? {
        val candidates = if (regionId != null) listOfNotNull(hoppers[regionId]) else hoppers.values
        for (h in candidates) {
            val snap = h.locationIndex.findClosest(p.lat, p.lon, EdgeFilter.ALL_EDGES)
            if (snap.isValid) {
                val s = snap.snappedPoint
                val q = LatLon(s.lat, s.lon)
                if (Geo.distance(p, q) <= maxMeters) return q
            }
        }
        return null
    }

    fun route(from: LatLon, to: LatLon, mode: TravelMode, preferredRegion: String? = null, mainRoads: Boolean = false): RouteResult =
        if (needsSeveralMaps(from, to)) {
            // Départ et arrivée sur deux cartes : inutile d'essayer chaque carte seule
            if (mode != TravelMode.CAR) RouteResult.Failure("À pied, le trajet doit rester sur une seule carte.")
            else multi(from, to, mode, mainRoads)?.let { RouteResult.Success(it) }
                ?: RouteResult.Failure(lastMultiError ?: "Aucun passage trouvé entre les cartes installées.")
        } else when (val r = routes(listOf(from, to), mode, preferredRegion, mainRoads, alternatives = 0)) {
            is MultiResult.Ok -> RouteResult.Success(r.routes.first().route)
            is MultiResult.Err -> multi(from, to, mode, mainRoads)?.let { RouteResult.Success(it) } ?: RouteResult.Failure(r.message)
        }

    /** Départ et arrivée sur deux cartes différentes : itinéraire qui enchaîne les cartes (voiture). */
    /** Derniers trajets entre cartes : l'aperçu puis les options redemandent le même. */
    private val multiMemo = object : LinkedHashMap<String, Pair<Route, List<Gateway>>>(8, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Pair<Route, List<Gateway>>>?) = size > 6
    }

    private fun multi(from: LatLon, to: LatLon, mode: TravelMode, mainRoads: Boolean, banned: Set<Gateway> = emptySet()): Route? {
        if (mode != TravelMode.CAR) return null
        val key = "%.5f,%.5f>%.5f,%.5f|%b|%d".format(Locale.ROOT, from.lat, from.lon, to.lat, to.lon, mainRoads, banned.hashCode())
        synchronized(multiMemo) { multiMemo[key] }?.let { (r, gws) -> lastGateways = gws; lastMultiError = null; return r }
        return multiCompute(from, to, mode, mainRoads, banned)?.also { r -> synchronized(multiMemo) { multiMemo[key] = r to lastGateways } }
    }

    private fun multiCompute(from: LatLon, to: LatLon, mode: TravelMode, mainRoads: Boolean, banned: Set<Gateway>): Route? {
        lastMultiError = null
        val loc = locator ?: return null
        val a = loc(from) ?: return null; val b = loc(to) ?: return null
        if (a == b || !hoppers.containsKey(a) || !hoppers.containsKey(b)) return null
        val legs = runCatching { planner.plan(from, to, a, b, mainRoads, banned) }.getOrNull()
        if (legs == null) { if (planner.lastTimedOut) lastMultiError = "Le calcul entre plusieurs cartes a pris trop de temps. Réessayez, ou choisissez une étape intermédiaire."; return null }
        lastGateways = legs.mapNotNull { it.second }
        return MultiRegionPlanner.concat(legs.map { it.first })
    }
    @Volatile private var lastGateways: List<Gateway> = emptyList()
    /** Explication du dernier échec d'un trajet entre cartes (temps dépassé…), sinon null. */
    @Volatile var lastMultiError: String? = null

    private fun clearMultiCaches() {
        synchronized(multiMemo) { multiMemo.clear() }
        quickCache.clear()
    }

    /** Calcul d'avance des points de passage entre cartes (sinon fait au premier trajet entre cartes). */
    fun prepareSeveralMaps() { if (hoppers.size > 1) planner.gateways() }

    /** Le trajet entre ces deux points demande-t-il plusieurs cartes ? */
    fun needsSeveralMaps(from: LatLon, to: LatLon): Boolean {
        val loc = locator ?: return false
        val a = loc(from); val b = loc(to)
        return a != null && b != null && a != b
    }

    /** Passage par un point (retour vers l'itinéraire après une erreur de route). */
    fun routeVia(points: List<LatLon>, mode: TravelMode, preferredRegion: String? = null, mainRoads: Boolean = false,
                 announceVia: Boolean = false): RouteResult {
        val r = if (points.zipWithNext().any { (a, b) -> needsSeveralMaps(a, b) }) MultiResult.Err("plusieurs cartes")
            else routes(points, mode, preferredRegion, mainRoads, alternatives = 0, announceVia = announceVia)
        return when (r) {
            is MultiResult.Ok -> RouteResult.Success(r.routes.first().route)
            is MultiResult.Err -> {
                // Points sur plusieurs cartes : tronçon par tronçon, mis bout à bout
                val legs = points.zipWithNext().map { (a, b) -> (route(a, b, mode, preferredRegion, mainRoads) as? RouteResult.Success)?.route }
                if (legs.all { it != null } && legs.isNotEmpty()) RouteResult.Success(MultiRegionPlanner.concat(legs.filterNotNull(), announceVia))
                else RouteResult.Failure(if (r.message == "plusieurs cartes") lastMultiError ?: "Itinéraire introuvable." else r.message)
            }
        }
    }

    /** Itinéraire avec étapes (adresses = points de passage, villes = passer par la ville ou à côté). */
    fun routeWithStops(from: LatLon, to: LatLon, stops: List<Waypoint>, mode: TravelMode, mainRoads: Boolean = false): RouteResult {
        if (stops.isEmpty()) return route(from, to, mode, mainRoads = mainRoads)
        var err: String? = null
        val r = StopPlanner.plan(from, to, stops,
            via = { pts ->
                val res = if (pts.size == 2) route(pts[0], pts[1], mode, mainRoads = mainRoads) else routeVia(pts, mode, mainRoads = mainRoads, announceVia = true)
                (res as? RouteResult.Success)?.route.also { if (res is RouteResult.Failure) err = res.message }
            },
            snapCity = { w -> snapNearCity(w.location, mode) },
            lookup = { rt -> junctionsFor(rt.regionId) },
        )
        return r?.let { RouteResult.Success(it) } ?: RouteResult.Failure(err ?: "Itinéraire avec étapes introuvable.")
    }

    /**
     * Point de passage pour « passer par une ville » : le nœud le plus proche du centre sur une route
     * principale à double sens (pas d'autoroute : on éviterait un demi-tour sur la mauvaise chaussée).
     */
    fun snapNearCity(p: LatLon, mode: TravelMode): LatLon? {
        val id = locator?.invoke(p)
        val h = (id?.let { hoppers[it] } ?: hoppers.values.firstOrNull { it.graphHopperStorage.bounds.contains(p.lat, p.lon) }) ?: return null
        val g = h.graphHopperStorage
        val na = g.nodeAccess
        val rcEv = h.encodingManager.getEnumEncodedValue(RoadClass.KEY, RoadClass::class.java)
        val acc = runCatching { h.encodingManager.getEncoder(if (mode == TravelMode.CAR) "car" else "foot").accessEnc }.getOrNull()
        val ids = IntHashSet()
        h.locationIndex.query(com.graphhopper.util.shapes.BBox(p.lon - 0.09, p.lon + 0.09, p.lat - 0.06, p.lat + 0.06)) { e -> ids.add(e) }
        var best: LatLon? = null; var bestScore = Double.MAX_VALUE
        for (c in ids) {
            val e = g.getEdgeIteratorState(c.value, Int.MIN_VALUE)
            val factor = when (e.get(rcEv)) {
                RoadClass.PRIMARY, RoadClass.SECONDARY -> 1.0
                RoadClass.TRUNK, RoadClass.TERTIARY -> 1.3
                RoadClass.RESIDENTIAL, RoadClass.UNCLASSIFIED -> 2.5
                else -> continue
            }
            if (acc != null && !(e.get(acc) && e.getReverse(acc))) continue
            for (n in intArrayOf(e.baseNode, e.adjNode)) {
                val q = LatLon(na.getLat(n), na.getLon(n))
                val score = Geo.distance(p, q) * factor
                if (score < bestScore) { bestScore = score; best = q }
            }
        }
        return best
    }

    /**
     * Itinéraires au choix avant le départ (comme Maps) : le plus rapide (ou grands axes selon le réglage),
     * l'autre option (grands axes / plus rapide), et une variante qui évite autant que possible le premier.
     * Les doublons (plus de 80 % de tronçons communs) et les détours de plus de 50 % sont écartés.
     */
    fun routeOptions(from: LatLon, to: LatLon, mode: TravelMode, preferredRegion: String? = null, mainRoads: Boolean = false, alternatives: Int = 2): RouteOptions {
        if (needsSeveralMaps(from, to)) return multiOptions(from, to, mode, mainRoads, alternatives)
            ?: RouteOptions(emptyList(), lastMultiError ?: "Aucun passage trouvé entre les cartes installées.")
        val first = routes(listOf(from, to), mode, preferredRegion, mainRoads, alternatives)
        if (first is MultiResult.Err) return multiOptions(from, to, mode, mainRoads, alternatives) ?: RouteOptions(emptyList(), first.message)
        val cands = ArrayList((first as MultiResult.Ok).routes)
        val best = cands.first()
        val region = best.route.regionId
        if (alternatives > 0 && mode == TravelMode.CAR) {
            (routes(listOf(from, to), mode, region, !mainRoads, 0, onlyRegion = true) as? MultiResult.Ok)?.routes?.firstOrNull()?.let { cands += it }
        }
        if (alternatives > 0 && best.edges.isNotEmpty()) {
            val avoid = IntHashSet(best.edges.size)
            best.edges.forEach { avoid.add(it) }
            for (factor in doubleArrayOf(1.6, 3.0)) {
                if (distinct(cands).size > alternatives) break
                (routes(listOf(from, to), mode, region, mainRoads, 0, avoid = avoid, avoidFactor = factor, onlyRegion = true) as? MultiResult.Ok)
                    ?.routes?.firstOrNull()?.let { cands += it }
            }
        }
        val kept = distinct(cands).take(alternatives + 1)
        val fastest = kept.minOf { it.route.durationMillis }
        val labelled = kept.map { raw ->
            val r = raw.route
            val label = when {
                kept.size == 1 -> ""
                r.durationMillis == fastest && r.mainRoads -> "Le plus rapide · grands axes"
                r.durationMillis == fastest -> "Le plus rapide"
                r.mainRoads -> "Grands axes"
                else -> "Autre itinéraire"
            }
            r.copy(label = label)
        }
        return RouteOptions(labelled, null)
    }

    /** Plusieurs cartes : le meilleur, l'option grands axes / plus rapide, et un passage par d'autres points de la limite. */
    private fun multiOptions(from: LatLon, to: LatLon, mode: TravelMode, mainRoads: Boolean, alternatives: Int): RouteOptions? {
        val best = multi(from, to, mode, mainRoads) ?: return null
        val used = lastGateways
        val cands = arrayListOf(Raw(best, IntArray(0)))
        if (alternatives > 0) {
            val t0 = System.currentTimeMillis()
            // Autre passage : on interdit les points de passage situés sur le meilleur itinéraire (calcul rapide)
            if (used.isNotEmpty()) {
                val all = planner.gateways()
                val banned = all.filter { g -> (Geo.project(g.p, best.points, best.cumulative)?.offsetMeters ?: 1e9) < 300 }.toSet()
                multi(from, to, mode, mainRoads, banned)?.let { cands += Raw(it, IntArray(0)) }
            }
            // Grands axes / plus rapide : pondération sans accélération, plus lente sur de longs tronçons
            if (System.currentTimeMillis() - t0 < 15_000) multi(from, to, mode, !mainRoads)?.let { cands += Raw(it, IntArray(0)) }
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

    /** Garde l'ordre, écarte les itinéraires trop proches d'un précédent ou bien plus longs que le meilleur. */
    private fun distinct(cands: List<Raw>): List<Raw> {
        val fastest = cands.minOf { it.route.durationMillis }.toDouble()
        val out = ArrayList<Raw>()
        for (c in cands) {
            if (c.route.durationMillis > fastest * 1.5 + 120_000) continue
            if (out.any { o -> shared(o, c) > 0.8 }) continue
            out += c
        }
        return out
    }

    /** Part des tronçons de [b] déjà présents dans [a] (en nombre de tronçons, ou de points faute d'identifiants). */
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

    private class Raw(val route: Route, val edges: IntArray)

    private sealed class MultiResult {
        class Ok(val routes: List<Raw>) : MultiResult()
        class Err(val message: String) : MultiResult()
    }

    private fun routes(
        points: List<LatLon>, mode: TravelMode, preferredRegion: String?, mainRoads: Boolean, alternatives: Int,
        avoid: IntHashSet? = null, avoidFactor: Double = 1.6, onlyRegion: Boolean = false, announceVia: Boolean = false,
    ): MultiResult {
        if (hoppers.isEmpty()) return MultiResult.Err("Aucune région installée pour le calcul d'itinéraire.")
        val order = buildList {
            preferredRegion?.let { id -> hoppers[id]?.let { add(id to it) } }
            if (!onlyRegion) hoppers.forEach { (id, h) -> if (id != preferredRegion) add(id to h) }
        }
        var lastError = "Itinéraire introuvable."
        for ((id, hopper) in order) {
            val profile = mode.profile
            val useMain = mainRoads && mode == TravelMode.CAR
            val req = GHRequest(points.map { com.graphhopper.util.shapes.GHPoint(it.lat, it.lon) })
                .setProfile(profile)
                .setLocale(Locale.FRENCH)
                .setPathDetails(listOf("road_class", "max_speed", "time", "edge_id"))
            req.hints.putObject("instructions", true)
            req.hints.putObject("calc_points", true)
            if (useMain) {
                // Grands axes : pondération propre, donc sans l'accélération CH (calcul un peu plus long).
                // Un indice de requête plutôt qu'un profil : ajouter un profil rendrait les graphes déjà installés illisibles.
                req.hints.putObject(MainRoadsWeighting.HINT, true)
                req.hints.putObject("ch.disable", true)
            } else if (profile !in chByRegion[id].orEmpty()) req.hints.putObject("ch.disable", true)
            if (avoid != null) {
                req.hints.putObject(NavGraphHopper.AVOID_EDGES, avoid)
                req.hints.putObject(NavGraphHopper.AVOID_FACTOR, avoidFactor)
                req.hints.putObject("ch.disable", true)
            }
            if (alternatives > 0 && points.size == 2) {
                req.algorithm = "alternative_route"
                req.hints.putObject("alternative_route.max_paths", alternatives + 1)
                req.hints.putObject("alternative_route.max_weight_factor", 1.5)
                req.hints.putObject("alternative_route.max_share_factor", 0.7)
            }
            var rsp = runCatching { hopper.route(req) }.getOrElse {
                lastError = it.message ?: lastError
                null
            }
            // Variantes de GraphHopper indisponibles avec ce graphe : itinéraire principal seul
            if ((rsp == null || rsp.hasErrors()) && alternatives > 0) {
                req.algorithm = ""
                rsp = runCatching { hopper.route(req) }.getOrNull()
            }
            if (rsp == null) continue
            if (rsp.hasErrors()) {
                lastError = rsp.errors.firstOrNull()?.message ?: lastError
                continue
            }
            val list = rsp.all.take(alternatives + 1).map { p ->
                val edges = p.pathDetails["edge_id"].orEmpty().mapNotNull { (it.value as? Number)?.toInt() }.toIntArray()
                Raw(convert(p, mode, id, hopper, announceVia).copy(mainRoads = useMain), edges)
            }
            return MultiResult.Ok(list)
        }
        return MultiResult.Err(lastError)
    }

    private fun convert(path: com.graphhopper.ResponsePath, mode: TravelMode, regionId: String, hopper: GraphHopper, announceVia: Boolean = false): Route {
        val pl = path.points
        val pts = ArrayList<LatLon>(pl.size())
        for (i in 0 until pl.size()) pts += LatLon(pl.getLat(i), pl.getLon(i))
        val cumul = Geo.cumulative(pts)
        val tr = hopper.translationMap.getWithFallBack(Locale.FRENCH)

        val maneuvers = ArrayList<Maneuver>()
        var along = 0.0
        val instructions = path.instructions
        for (i in 0 until instructions.size) {
            val ins = instructions[i]
            // Point de passage technique (retour vers l'itinéraire) : pas une étape à annoncer
            if (ins.sign == Instruction.REACHED_VIA && !announceVia) { along += ins.distance; continue }
            val ipts = ins.points
            val loc = if (ipts.size() > 0) LatLon(ipts.getLat(0), ipts.getLon(0)) else pts.last()
            val type = when {
                i == 0 && ins.sign == Instruction.CONTINUE_ON_STREET -> ManeuverType.DEPART
                else -> mapSign(ins.sign)
            }
            maneuvers += Maneuver(
                type = type,
                streetName = ins.name ?: "",
                text = runCatching { ins.getTurnDescription(tr) }.getOrDefault(ins.name ?: ""),
                atMeters = along,
                location = loc,
                exitNumber = (ins as? RoundaboutInstruction)?.exitNumber ?: 0,
                turnAngle = (ins as? RoundaboutInstruction)?.let { ra -> roundaboutAngle(ra) },
            )
            along += ins.distance
        }
        // Recaler les distances des manœuvres sur la géométrie réelle
        val fixed = maneuvers.map { m ->
            val pr = Geo.project(m.location, pts, cumul)
            if (pr != null && pr.offsetMeters < 5) m.copy(atMeters = pr.alongMeters) else m
        }
        val enriched = junctions[regionId]?.let { j -> JunctionEnricher.enrich(pts, cumul, fixed, j) } ?: fixed
        fun spans(name: String) = path.pathDetails[name].orEmpty().map { d ->
            val v = d.value
            Span(d.first, d.last, when (v) { null -> ""; is Number -> if (v.toDouble().isInfinite()) "" else v.toDouble().toInt().toString(); else -> v.toString().lowercase() })
        }
        return Route(mode, pts, cumul, path.distance, path.time, enriched, regionId,
            roadClasses = spans("road_class"), maxSpeeds = spans("max_speed"), times = spans("time"))
    }

    private fun mapSign(sign: Int): ManeuverType = when (sign) {
        Instruction.U_TURN_UNKNOWN, Instruction.U_TURN_LEFT, Instruction.U_TURN_RIGHT -> ManeuverType.UTURN
        Instruction.KEEP_LEFT -> ManeuverType.KEEP_LEFT
        Instruction.KEEP_RIGHT -> ManeuverType.KEEP_RIGHT
        Instruction.LEAVE_ROUNDABOUT -> ManeuverType.LEAVE_ROUNDABOUT
        Instruction.TURN_SHARP_LEFT -> ManeuverType.SHARP_LEFT
        Instruction.TURN_LEFT -> ManeuverType.LEFT
        Instruction.TURN_SLIGHT_LEFT -> ManeuverType.SLIGHT_LEFT
        Instruction.TURN_SLIGHT_RIGHT -> ManeuverType.SLIGHT_RIGHT
        Instruction.TURN_RIGHT -> ManeuverType.RIGHT
        Instruction.TURN_SHARP_RIGHT -> ManeuverType.SHARP_RIGHT
        Instruction.FINISH -> ManeuverType.ARRIVE
        Instruction.REACHED_VIA -> ManeuverType.VIA
        Instruction.USE_ROUNDABOUT -> ManeuverType.ROUNDABOUT
        else -> ManeuverType.CONTINUE
    }
}


/**
 * Sortie de rond-point en degrés (0 = en face, + = à droite, - = à gauche) d'après GraphHopper : son angle est
 * la rotation parcourue sur l'anneau (sens inverse des aiguilles d'une montre en France), en radians.
 */
internal fun roundaboutAngle(ra: RoundaboutInstruction): Int? {
    val t = runCatching { ra.turnAngle }.getOrNull() ?: return null
    if (t.isNaN()) return null
    val deg = 180.0 - Math.toDegrees(kotlin.math.abs(t))
    return ((deg.toInt() % 360 + 540) % 360) - 180
}

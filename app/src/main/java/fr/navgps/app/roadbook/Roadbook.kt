package fr.navgps.app.roadbook

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import fr.navgps.app.routing.DangerZones
import fr.navgps.app.routing.Maneuver
import fr.navgps.app.routing.ManeuverType
import fr.navgps.app.routing.Route
import fr.navgps.app.routing.RouteInfo
import fr.navgps.app.routing.TripFacts
import java.util.Locale
import kotlin.math.roundToInt

/** Catégories de lignes du carnet de route : chacune a sa couleur et son symbole. */
enum class EntryKind { DEPART, MANEUVER, STOP, AREA, FUEL, CHARGING, TOLL, DANGER, CAMERA, ARRIVE }

/** Symbole dessiné (vectoriel) en tête de ligne. */
enum class Glyph {
    DEPART, STRAIGHT, SLIGHT_LEFT, LEFT, SHARP_LEFT, SLIGHT_RIGHT, RIGHT, SHARP_RIGHT, KEEP_LEFT, KEEP_RIGHT,
    UTURN, ROUNDABOUT, FLAG, PIN, CUP, TREE, PUMP, BOLT, TOLL, DANGER, CAMERA,
}

data class Entry(
    val kind: EntryKind,
    val glyph: Glyph,
    /** Position depuis le départ (m). */
    val atMeters: Double,
    /** Heure de passage prévue (« 14h32 ») si l'heure de départ est connue. */
    val clock: String,
    val title: String,
    val detail: String = "",
    /** Limitation de vitesse sur la portion qui suit (km/h), si connue. */
    val limit: Int? = null,
    /** Services : F carburant, G GPL, E recharge électrique, R restauration, T toilettes, P pique-nique. */
    val services: String = "",
    /** Distance jusqu'à la consigne suivante (m) : « puis continuer 12 km ». */
    val thenMeters: Double? = null,
    /** Numéro de sortie (rond-point). */
    val exit: Int = 0,
)

data class Fact(val label: String, val value: String, val kind: EntryKind?)

/** Une consigne du chemin d'accès à une station hors itinéraire. */
data class DetourStep(val glyph: Glyph, val text: String, val detail: String, val thenMeters: Double?, val exit: Int = 0)

/** Station GPL ou borne de recharge hors itinéraire, avec le chemin pour y aller. */
data class Detour(
    val kind: EntryKind,
    val title: String,
    val services: String,
    /** Commune, distance à la route, puissance de recharge… */
    val info: String,
    /** Où quitter l'itinéraire (km, heure, consigne). */
    val leaveAtMeters: Double,
    val leaveClock: String,
    val leave: String,
    /** « 4,2 km · 6 min depuis l'itinéraire ». */
    val access: String,
    val steps: List<DetourStep>,
    val back: String,
)

/** Station hors itinéraire et, si le calcul a réussi, le trajet depuis l'itinéraire jusqu'à elle. */
data class NearbyAccess(val poi: fr.navgps.app.routing.RoutePoi, val path: Route?, val startAtMeters: Double)

/** Étape demandée par l'utilisateur (ville seule = passage). */
data class RoadbookStop(val name: String, val location: LatLon, val cityOnly: Boolean,
    /** Durée de l'arrêt (min), 0 si aucune. */
    val pauseMinutes: Int = 0,
    /** Ce qu'on y fait : « Plein de carburant », « Recharge », « Pause »… */
    val purpose: String = "",
    /** Adresse ou commune. */
    val place: String = "")

data class Roadbook(
    val title: String,
    val from: String,
    val to: String,
    val dateText: String,
    val routeLabel: String,
    val facts: List<Fact>,
    val entries: List<Entry>,
    val tolls: List<Entry>,
    val stopsAndAreas: List<Entry>,
    val dangers: List<Entry>,
    val dangerZones: Boolean,
    val notes: List<String>,
    /** Stations GPL et recharges sur l'itinéraire. */
    val energy: List<Entry> = emptyList(),
    /** Phrases d'en-tête de la section « à proximité » (aucune station GPL / recharge sur l'itinéraire). */
    val detourIntro: List<String> = emptyList(),
    val detours: List<Detour> = emptyList(),
    /** false : la carte ne connaît pas encore le GPL et les bornes. */
    val energyKnown: Boolean = false,
    /** Stationnement près de la destination : phrase d'en-tête puis un parking par ligne (nom, adresse, marche). */
    val parkingIntro: String = "",
    val parkings: List<Entry> = emptyList(),
    /** Météo sur le trajet : résumé puis une ligne par zone défavorable (null = option coupée). */
    val weatherSummary: List<String>? = null,
    val weatherZones: List<String> = emptyList(),
    /** Travaux sur le trajet (TomTom, null = trafic coupé). */
    val roadworks: List<String>? = null,
)

object RoadbookBuilder {
    private val FR = Locale.FRANCE

    fun build(
        route: Route, info: RouteInfo?, from: String, to: String,
        stops: List<RoadbookStop> = emptyList(),
        tollRate: Double = 0.11, dangerZones: Boolean = true,
        fuel: String? = null,
        nearby: List<NearbyAccess> = emptyList(),
        /** Adresses complètes du départ et de la destination (affichées en tête du carnet). */
        fromAddress: String = "", toAddress: String = "",
        /** Parking choisi (l'itinéraire s'y arrête) et autres parkings proches de la destination. */
        parking: fr.navgps.app.routing.ParkingSpot? = null,
        parkingOptions: List<fr.navgps.app.routing.ParkingSpot> = emptyList(),
        departMillis: Long = System.currentTimeMillis(),
        tz: java.util.TimeZone = java.util.TimeZone.getDefault(),
    ): Roadbook {
        val cal = java.util.Calendar.getInstance(tz, FR)
        // Arrêts choisis avant le départ : leurs pauses décalent les heures qui suivent
        val pauses = stops.filter { it.pauseMinutes > 0 }.mapNotNull { s ->
            Geo.project(s.location, route.points, route.cumulative)?.let { it.alongMeters to s.pauseMinutes * 60_000L }
        }
        fun pauseBefore(m: Double): Long = pauses.filter { it.first < m - 1 }.sumOf { it.second }
        fun clockAt(m: Double): String {
            cal.timeInMillis = departMillis + timeAt(route, m) + pauseBefore(m)
            return "%02dh%02d".format(cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE))
        }
        val total = route.distanceMeters
        val entries = ArrayList<Entry>()
        // Arrivée : au parking choisi, puis la fin à pied
        fun arrival(at: Double, clock: String) = if (parking != null)
            Entry(EntryKind.ARRIVE, Glyph.FLAG, at, clock, "Arrivée au parking : ${parking.name}" + (parking.info.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""),
                "puis ${fmtDist(parking.walkMeters)} à pied (${fmtDuration(parking.walkMillis)}) jusqu'à $to")
        else Entry(EntryKind.ARRIVE, Glyph.FLAG, at, clock, "Arrivée : $to", toAddress.takeIf { it.isNotBlank() && it != to } ?: "")

        // --- Consignes ---
        val mans = route.maneuvers
        mans.forEachIndexed { i, m ->
            val next = mans.getOrNull(i + 1)
            val then = next?.let { (it.atMeters - m.atMeters).coerceAtLeast(0.0) }
            val limit = dominantLimit(route, m.atMeters, next?.atMeters ?: total)
            when (m.type) {
                ManeuverType.ARRIVE -> entries += arrival(m.atMeters.coerceAtMost(total), clockAt(total))
                ManeuverType.VIA -> {
                    val s = nearestStop(stops, m.location)
                    val detail = listOf(s?.purpose.orEmpty(), s?.place.orEmpty(),
                        if ((s?.pauseMinutes ?: 0) > 0) "arrêt de ${fmtDuration(s!!.pauseMinutes * 60_000L)}, départ vers ${clockAt(m.atMeters + 2)}" else "")
                        .filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Arrêt prévu" }
                    entries += Entry(EntryKind.STOP, Glyph.PIN, m.atMeters, clockAt(m.atMeters),
                        "Étape : " + (s?.name ?: "point de passage"), detail, limit, thenMeters = then)
                }
                else -> entries += Entry(
                    if (i == 0) EntryKind.DEPART else EntryKind.MANEUVER,
                    if (i == 0) Glyph.DEPART else glyphOf(m), m.atMeters, clockAt(m.atMeters),
                    if (i == 0) "Départ : $from" else instruction(m),
                    detail = if (i == 0) instruction(m) else direction(m),
                    limit = limit, thenMeters = then, exit = m.exitNumber,
                )
            }
        }
        if (entries.none { it.kind == EntryKind.ARRIVE }) entries += arrival(total, clockAt(total))

        // --- Étapes « ville » (passage, sans arrêt) ---
        val viaEntries = entries.filter { it.kind == EntryKind.STOP }
        for (s in stops.filter { it.cityOnly }) {
            val pr = Geo.project(s.location, route.points, route.cumulative) ?: continue
            if (viaEntries.any { Math.abs(it.atMeters - pr.alongMeters) < 500 }) continue
            entries += Entry(EntryKind.STOP, Glyph.PIN, pr.alongMeters, clockAt(pr.alongMeters), "Passage par ${s.name}",
                if (pr.offsetMeters > 800) "à ${fmtDist(pr.offsetMeters)} de la ville" else "traversée")
        }

        // --- Aires, stations, péages, radars ---
        val areas = ArrayList<Entry>()
        val tolls = ArrayList<Entry>()
        val dangers = ArrayList<Entry>()
        if (info != null) {
            fun withPlace(d: String, p: fr.navgps.app.routing.RoutePoi) = listOf(d, p.place).filter { it.isNotBlank() }.joinToString(" · ")
            for (a in info.areas) areas += Entry(EntryKind.AREA, if (a.kind == "services") Glyph.CUP else Glyph.TREE, a.atMeters, clockAt(a.atMeters),
                a.name.ifBlank { if (a.kind == "services") "Aire de services" else "Aire de repos" },
                withPlace(if (a.kind == "services") "Aire de services" else "Aire de repos", a), services = a.services)
            for (f in info.fuel) areas += Entry(EntryKind.FUEL, Glyph.PUMP, f.atMeters, clockAt(f.atMeters), f.name.ifBlank { "Station-service" },
                withPlace(fuelDetail(f), f), services = f.services.ifBlank { "F" })
            for (b in info.charging) areas += Entry(EntryKind.CHARGING, Glyph.BOLT, b.atMeters, clockAt(b.atMeters), b.name.ifBlank { "Borne de recharge" },
                withPlace(b.detail.ifBlank { "Borne de recharge électrique" }, b), services = "E")
            for (t in info.tolls) tolls += Entry(EntryKind.TOLL, Glyph.TOLL, t.atMeters, clockAt(t.atMeters), TripFacts.tollTitle(t),
                TripFacts.tollSubtitle(t, tollRate))
            if (info.hasPoiData) {
                if (dangerZones) for (z in DangerZones.compute(route, info.cameras)) dangers += Entry(EntryKind.DANGER, Glyph.DANGER, z.start, clockAt(z.start),
                    "Zone de danger · ${fmtDist(z.endInclusive - z.start)}", "de ${km(z.start)} km à ${km(z.endInclusive)} km")
                else for (c in info.cameras) dangers += Entry(EntryKind.CAMERA, Glyph.CAMERA, c.atMeters, clockAt(c.atMeters),
                    c.name.toIntOrNull()?.let { "Radar · $it km/h" } ?: "Radar", "contrôle de vitesse")
            }
        }
        // Stations, aires et bornes ne sont plus mêlées aux consignes : elles sont listées à la fin du carnet
        // (seuls les arrêts choisis avant le départ deviennent des étapes de la feuille de route)
        val merged = (entries + tolls + dangers).sortedWith(compareBy<Entry>({ it.atMeters }, { order(it.kind) }))

        // --- Résumé ---
        val facts = ArrayList<Fact>()
        // En tête : d'où l'on part et où l'on va, avec les adresses
        facts += Fact("Départ", fromAddress.ifBlank { from }, EntryKind.DEPART)
        facts += Fact("Destination", toAddress.ifBlank { to }, EntryKind.ARRIVE)
        if (parking != null) facts += Fact("Stationnement", "${parking.name}" + (if (parking.address.isNotBlank()) ", ${parking.address}" else "") +
            " · puis ${fmtDist(parking.walkMeters)} à pied (${fmtDuration(parking.walkMillis)})", EntryKind.STOP)
        facts += Fact("Distance", fmtDist(total), null)
        facts += Fact("Durée", fmtDuration(route.durationMillis), null)
        if (route.pauseMillis > 0) facts += Fact("Arrêts prévus", "${fmtDuration(route.pauseMillis)} (${route.pauses.size} arrêt${if (route.pauses.size > 1) "s" else ""}) · conduite ${fmtDuration(route.driveMillis)}", EntryKind.STOP)
        facts += Fact("Arrivée prévue", clockAt(total + 1), EntryKind.ARRIVE)
        TripFacts.tolls(info, tollRate)?.let { facts += Fact("Péages", it.replaceFirstChar { c -> c.uppercase() }, EntryKind.TOLL) }
        fuel?.let { facts += Fact("Carburant", it, EntryKind.FUEL) }
        TripFacts.cameras(info, route, dangerZones)?.let { facts += Fact(if (dangerZones) "Zones de danger" else "Radars", it, if (dangerZones) EntryKind.DANGER else EntryKind.CAMERA) }
        if (info != null) facts += Fact("Aires et stations", "${plural(info.areas.size, "aire")} · ${plural(info.fuel.size, "station")}", EntryKind.AREA)
        if (info != null && info.hasEnergyData) {
            val lpg = info.lpgOnRoute.size; val ev = info.chargingOnRoute.size
            facts += Fact("GPL", if (lpg == 0) "Aucune station sur le trajet" else plural(lpg, "station") + " sur le trajet", EntryKind.FUEL)
            facts += Fact("Recharge électrique", if (ev == 0) "Aucune sur le trajet" else plural(ev, "point") + " sur le trajet", EntryKind.CHARGING)
        }
        if (stops.isNotEmpty()) facts += Fact("Étapes", stops.joinToString(", ") { it.name }, EntryKind.STOP)
        if (pauses.isNotEmpty()) facts += Fact("Arrêts", fmtDuration(pauses.sumOf { it.second }), EntryKind.STOP)

        val notes = buildList {
            add("Distances et heures calculées pour un départ à ${clockAt(0.0)}, " +
                (if (pauses.isEmpty()) "sans pause" else "arrêts prévus compris") + " : elles servent de repère.")
            if (tolls.isNotEmpty() || (info?.tollMeters ?: 0.0) > 500)
                add("Prix des péages estimés à %.3f €/km (tarif moyen voiture). Le prix réel est affiché à la barrière.".format(FR, tollRate))
            if (dangerZones) add("Conformément à la loi française, les radars sont signalés par des zones de danger, sans position exacte.")
            if (info != null && info.hasPoiData && !info.hasEnergyData)
                add("GPL et bornes de recharge inconnus : touchez « Compléter » sur la carte de la région dans « Cartes hors ligne ».")
            if (info != null && !info.hasPoiData) add("Aires, stations et radars inconnus : complétez la carte de la région dans « Cartes hors ligne ».")
            add("Données OpenStreetMap, parfois incomplètes. Respectez toujours la signalisation.")
        }
        // --- GPL et recharge : sur l'itinéraire, sinon à proximité avec le chemin d'accès ---
        val energy = areas.filter { 'G' in it.services || 'E' in it.services }.sortedBy { it.atMeters }
        val detourIntro = ArrayList<String>()
        if (info != null && info.hasEnergyData) {
            if (info.lpgOnRoute.isEmpty()) detourIntro += if (info.nearbyLpg.isEmpty())
                "Aucune station GPL sur l'itinéraire ni à moins de ${fmtDist(fr.navgps.app.routing.RouteInfoCalc.NEARBY_RADIUS)} de celui-ci."
            else "Aucune station GPL sur l'itinéraire. Stations les plus proches de la route :"
            if (info.chargingOnRoute.isEmpty()) detourIntro += if (info.nearbyCharging.isEmpty())
                "Aucune borne de recharge sur l'itinéraire ni à moins de ${fmtDist(fr.navgps.app.routing.RouteInfoCalc.NEARBY_RADIUS)} de celui-ci."
            else "Aucune borne de recharge sur l'itinéraire. Points de recharge les plus proches de la route :"
        }
        val detours = nearby.map { detour(route, it, ::clockAt) }.sortedWith(compareBy({ it.kind != EntryKind.FUEL }, { it.leaveAtMeters }))
        val dateFmt = java.text.SimpleDateFormat("EEEE d MMMM yyyy 'à' HH'h'mm", FR).apply { timeZone = tz }
        return Roadbook(
            title = "$from » $to", from = from, to = to,
            dateText = dateFmt.format(java.util.Date(departMillis)).replaceFirstChar { it.uppercase() },
            routeLabel = route.label,
            facts = facts, entries = merged,
            tolls = tolls, stopsAndAreas = (areas + entries.filter { it.kind == EntryKind.STOP }).sortedBy { it.atMeters },
            dangers = dangers, dangerZones = dangerZones, notes = notes,
            energy = energy, detourIntro = detourIntro, detours = detours, energyKnown = info?.hasEnergyData == true,
            parkingIntro = when {
                parking != null -> "Parking choisi pour $to, et les autres parkings proches (distance et durée à pied jusqu'à la destination) :"
                parkingOptions.isNotEmpty() -> "Parkings les plus proches de $to (distance et durée à pied jusqu'à la destination) :"
                else -> ""
            },
            parkings = (listOfNotNull(parking) + parkingOptions.filter { it.location != parking?.location }).map { p ->
                Entry(EntryKind.STOP, Glyph.PIN, 0.0, "", (if (p == parking) "Choisi · " else "") + p.name,
                    listOf(p.info, p.address, "${fmtDist(p.walkMeters)} à pied · ${fmtDuration(p.walkMillis)}").filter { it.isNotBlank() }.joinToString(" · "))
            },
        )
    }

    private fun fuelDetail(f: fr.navgps.app.routing.RoutePoi): String {
        val extra = listOfNotNull(if (f.hasLpg) "GPL" else null, if (f.hasCharging) "recharge électrique" else null)
        val base = "Station-service" + if (extra.isEmpty()) "" else " · " + extra.joinToString(" et ")
        return if (f.detail.isNotBlank()) "$base (${f.detail})" else base
    }

    /**
     * Chemin d'accès : les consignes du trajet calculé depuis l'itinéraire, à partir de l'endroit où il s'en écarte
     * (avant, on suit simplement l'itinéraire).
     */
    fun detour(route: Route, n: NearbyAccess, clockAt: (Double) -> String): Detour {
        val p = n.poi
        val isEv = p.kind == "charging" || ('E' in p.services && 'G' !in p.services)
        val kind = if (isEv) EntryKind.CHARGING else EntryKind.FUEL
        val title = p.name.ifBlank { if (p.kind == "charging") "Borne de recharge" else "Station-service" }
        val info = buildList {
            if (p.place.isNotBlank()) add(p.place)
            add("à ${fmtDist(p.offsetMeters)} de la route à vol d'oiseau")
            if (p.detail.isNotBlank()) add(p.detail)
        }.joinToString(" · ")
        val path = n.path
        if (path == null || path.maneuvers.isEmpty()) {
            return Detour(kind, title, p.services, info, p.atMeters, clockAt(p.atMeters),
                "Vers ${km(p.atMeters)} km, la station est à ${fmtDist(p.offsetMeters)} de la route" +
                    (if (p.place.isNotBlank()) ", ${p.place}" else "") + ". Chemin non calculé : suivez la signalisation.",
                "", emptyList(), "")
        }
        // Premier point du chemin qui s'écarte de l'itinéraire de plus de 40 m
        val pts = route.points; val c = route.cumulative
        val from = floorIdx(c, (n.startAtMeters - 2_000).coerceAtLeast(0.0))
        val to = (floorIdx(c, n.startAtMeters + 30_000) + 1).coerceAtMost(pts.size - 1)
        var leaveAlongPath = 0.0
        for (i in path.points.indices) {
            val pr = Geo.project(path.points[i], pts, c, from, to)
            if (pr == null || pr.offsetMeters > 40.0) { leaveAlongPath = path.cumulative[(i - 1).coerceAtLeast(0)]; break }
        }
        val mans = path.maneuvers
        val k = mans.indexOfLast { it.atMeters <= leaveAlongPath + 5 }.coerceAtLeast(0)
        val leaveMan = mans[k]
        val leaveAt = (Geo.project(leaveMan.location, pts, c, from, to)?.alongMeters ?: n.startAtMeters)
        val steps = ArrayList<DetourStep>()
        for (i in k until mans.size) {
            val m = mans[i]
            val next = mans.getOrNull(i + 1)
            val then = next?.let { (it.atMeters - m.atMeters).coerceAtLeast(0.0) }
            when (m.type) {
                ManeuverType.ARRIVE, ManeuverType.VIA -> steps += DetourStep(Glyph.FLAG, "Arrivée : $title",
                    if (p.city.isNotBlank()) p.city else "", null)
                else -> steps += DetourStep(if (i == k && m.type == ManeuverType.DEPART) Glyph.STRAIGHT else glyphOf(m),
                    if (i == k && m.type == ManeuverType.DEPART) "Quittez l'itinéraire" + m.streetName.trim().let { if (it.isNotEmpty()) " par $it" else "" }
                    else instruction(m), direction(m), then, m.exitNumber)
            }
        }
        if (steps.none { it.glyph == Glyph.FLAG }) steps += DetourStep(Glyph.FLAG, "Arrivée : $title", p.city, null)
        val accessMeters = (path.distanceMeters - (mans.getOrNull(k)?.atMeters ?: 0.0)).coerceAtLeast(0.0)
        val accessMs = (path.durationMillis - timeAt(path, mans[k].atMeters)).coerceAtLeast(0L)
        val road = fr.navgps.app.routing.RouteInfoCalc.roadRefAt(route, leaveAt)
        val leave = "À ${km(leaveAt)} km" + (if (road.isNotEmpty()) " ($road)" else "") + ", vers ${clockAt(leaveAt)}, quittez l'itinéraire."
        return Detour(kind, title, p.services, info, leaveAt, clockAt(leaveAt), leave,
            "Accès : ${fmtDist(accessMeters)} · ${fmtDuration(accessMs)} depuis l'itinéraire",
            steps, "Pour reprendre la route, refaites ce chemin en sens inverse jusqu'à ${km(leaveAt)} km.")
    }

    private fun floorIdx(c: DoubleArray, v: Double): Int {
        var lo = 0; var hi = c.size - 1
        while (lo < hi) { val mid = (lo + hi + 1) / 2; if (c[mid] <= v) lo = mid else hi = mid - 1 }
        return lo
    }

    private fun plural(n: Int, w: String) = "$n $w${if (n > 1) "s" else ""}"

    private fun order(k: EntryKind) = when (k) { EntryKind.DEPART -> 0; EntryKind.ARRIVE -> 9; else -> 5 }

    private fun nearestStop(stops: List<RoadbookStop>, p: LatLon) = stops.filter { !it.cityOnly }.minByOrNull { Geo.distance(it.location, p) }
        ?.takeIf { Geo.distance(it.location, p) < 500 }

    /** Limitation la plus présente (en longueur) entre deux positions. */
    fun dominantLimit(route: Route, from: Double, to: Double): Int? {
        val c = route.cumulative
        if (c.isEmpty() || to <= from) return null
        val acc = HashMap<Int, Double>()
        for (s in route.maxSpeeds) {
            val v = s.value.toIntOrNull()?.takeIf { it in 5..200 } ?: continue
            val a = c[s.first.coerceIn(0, c.size - 1)]; val b = c[s.last.coerceIn(0, c.size - 1)]
            val len = minOf(b, to) - maxOf(a, from)
            if (len > 0) acc[v] = (acc[v] ?: 0.0) + len
        }
        return acc.maxByOrNull { it.value }?.key
    }

    fun glyphOf(m: Maneuver): Glyph = when (m.type) {
        ManeuverType.DEPART -> Glyph.DEPART
        ManeuverType.CONTINUE -> Glyph.STRAIGHT
        ManeuverType.SLIGHT_LEFT -> Glyph.SLIGHT_LEFT
        ManeuverType.LEFT -> Glyph.LEFT
        ManeuverType.SHARP_LEFT -> Glyph.SHARP_LEFT
        ManeuverType.SLIGHT_RIGHT -> Glyph.SLIGHT_RIGHT
        ManeuverType.RIGHT -> Glyph.RIGHT
        ManeuverType.SHARP_RIGHT -> Glyph.SHARP_RIGHT
        ManeuverType.KEEP_LEFT -> Glyph.KEEP_LEFT
        ManeuverType.KEEP_RIGHT -> Glyph.KEEP_RIGHT
        ManeuverType.EXIT_LEFT -> Glyph.SLIGHT_LEFT
        ManeuverType.EXIT_RIGHT -> Glyph.SLIGHT_RIGHT
        ManeuverType.UTURN -> Glyph.UTURN
        ManeuverType.ROUNDABOUT, ManeuverType.LEAVE_ROUNDABOUT -> Glyph.ROUNDABOUT
        ManeuverType.ARRIVE -> Glyph.FLAG
        ManeuverType.VIA -> Glyph.PIN
    }

    /** Consigne écrite : « Tournez à droite sur Avenue de Toulouse ». */
    fun instruction(m: Maneuver): String {
        val st = m.streetName.trim()
        val on = if (st.isNotEmpty()) " sur $st" else ""
        return when (m.type) {
            ManeuverType.DEPART -> "Partez$on"
            ManeuverType.CONTINUE -> "Continuez tout droit$on"
            ManeuverType.SLIGHT_LEFT -> "Tournez légèrement à gauche$on"
            ManeuverType.LEFT -> "Tournez à gauche$on"
            ManeuverType.SHARP_LEFT -> "Tournez franchement à gauche$on"
            ManeuverType.SLIGHT_RIGHT -> "Tournez légèrement à droite$on"
            ManeuverType.RIGHT -> "Tournez à droite$on"
            ManeuverType.SHARP_RIGHT -> "Tournez franchement à droite$on"
            ManeuverType.KEEP_LEFT -> "Restez à gauche$on"
            ManeuverType.KEEP_RIGHT -> "Restez à droite$on"
            ManeuverType.EXIT_LEFT, ManeuverType.EXIT_RIGHT -> exitText(m) + on
            ManeuverType.UTURN -> "Faites demi-tour$on"
            ManeuverType.ROUNDABOUT -> if (m.exitNumber > 0) "Au rond-point, prenez la ${ordinal(m.exitNumber)} sortie$on" else "Prenez le rond-point$on"
            ManeuverType.LEAVE_ROUNDABOUT -> "Quittez le rond-point$on"
            ManeuverType.VIA -> "Étape atteinte"
            ManeuverType.ARRIVE -> "Arrivée"
        }
    }

    /** « SORTIE 19 à droite » : bien visible dans le carnet. */
    fun exitText(m: Maneuver): String {
        val n = m.exitRef?.trim()?.takeIf { it.isNotEmpty() }?.let { " $it" } ?: ""
        val side = if (m.type == ManeuverType.EXIT_LEFT) " à gauche" else ""
        return "SORTIE$n : prenez la sortie$side"
    }

    private fun direction(m: Maneuver): String = m.destination?.trim()?.takeIf { it.isNotEmpty() }?.let { "Direction $it" } ?: ""

    private fun ordinal(n: Int) = if (n == 1) "1re" else "${n}e"

    fun km(m: Double): String = if (m < 10_000) "%.1f".format(FR, m / 1000) else "${(m / 1000).roundToInt()}"

    fun fmtDist(m: Double): String = when {
        m < 1000 -> "${((m / 10).roundToInt() * 10).coerceAtLeast(10)} m"
        m < 10_000 -> "%.1f km".format(FR, m / 1000)
        else -> "${(m / 1000).roundToInt()} km"
    }

    fun fmtDuration(ms: Long): String {
        val min = (ms / 60_000.0).roundToInt().coerceAtLeast(1)
        return if (min < 60) "$min min" else "${min / 60} h ${"%02d".format(min % 60)}"
    }

    /** Temps de parcours depuis le départ jusqu'à [meters]. */
    fun timeAt(route: Route, meters: Double): Long {
        val c = route.cumulative
        if (route.times.isEmpty() || c.isEmpty()) return (route.driveMillis * (meters / route.distanceMeters.coerceAtLeast(1.0))).toLong()
        var t = 0L
        for (s in route.times) {
            val a = c[s.first.coerceIn(0, c.size - 1)]; val b = c[s.last.coerceIn(0, c.size - 1)]
            val ms = s.value.toLongOrNull() ?: 0L
            if (meters >= b) t += ms
            else { if (meters > a && b > a) t += (ms * (meters - a) / (b - a)).toLong(); break }
        }
        return t
    }
}

package fr.navgps.app.navigation

import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import fr.navgps.app.routing.Maneuver
import fr.navgps.app.routing.ManeuverType
import fr.navgps.app.routing.Route
import fr.navgps.app.routing.TravelMode
import kotlin.math.max
import kotlin.math.min

/** Position brute reçue du GPS. */
data class Fix(
    val position: LatLon,
    val bearing: Float?,
    val speedMps: Float?,
    val accuracyM: Float,
    val timeMillis: Long,
)

/** État de navigation calculé à chaque position. */
data class NavProgress(
    /** position calée sur l'itinéraire (ou brute si hors itinéraire) */
    val displayPosition: LatLon,
    val displayBearing: Double,
    val onRoute: Boolean,
    val alongMeters: Double,
    val remainingMeters: Double,
    val remainingMillis: Long,
    val nextManeuver: Maneuver?,
    val distanceToNextManeuver: Double,
    /** manœuvre qui suit la prochaine (pour l'aperçu « puis ») */
    val thenManeuver: Maneuver?,
    val remainingLine: List<LatLon>,
    val speedKmh: Int,
    val arrived: Boolean,
    /** Vitesse maximale autorisée sur le tronçon actuel (km/h), si connue. */
    val speedLimitKmh: Int? = null,
    /** Dépassement de la vitesse autorisée (au-delà de la tolérance réglée). */
    val overSpeed: Boolean = false,
    /** Distance jusqu'au prochain radar (m), s'il est proche. */
    val nextCameraMeters: Double? = null,
    /** Mode « zones de danger » (France) : distance restante dans la zone, si on y est. */
    val dangerZoneRemaining: Double? = null,
    /** Voie conseillée à l'avance (« gauche » / « droite ») sur une route à plusieurs voies, sans schéma des voies. */
    val laneAdvice: String? = null,
)

/** Événements produits par le moteur. */
sealed class NavEvent {
    /** [maxAgeMs] : au-delà, l'annonce n'est plus d'actualité si elle a dû attendre la fin d'une autre. */
    /**
     * [refresh] : texte remis à jour au moment où la voix est libre (distance actuelle), ou null si l'annonce
     * n'a plus lieu d'être ; une annonce qui attend n'est donc plus perdue ni dite avec une distance périmée.
     */
    data class Speak(val text: String, val urgent: Boolean = false, val maxAgeMs: Long = 15_000,
                     val refresh: (() -> String?)? = null) : NavEvent()
    data class RerouteNeeded(val from: LatLon, val bearing: Double?) : NavEvent()
    data object Arrived : NavEvent()
    /** Bip d'avertissement (radar / zone de danger). */
    data object Beep : NavEvent()
    /** Son d'alerte choisi dans les réglages : « danger » (zone de danger, radar) ou « speed » (excès de vitesse). */
    data class Sound(val kind: String) : NavEvent()
}

/**
 * Suivi de l'itinéraire : calage sur la route (map-matching le long de l'itinéraire),
 * détection d'écart, annonces vocales graduées.
 * Classe pure Kotlin (sans dépendance Android) : testable sur JVM.
 */
class NavigationEngine(
    route: Route,
    private val phrases: InstructionPhrases = InstructionPhrases(),
) {
    var route: Route = route
        private set

    @Volatile private var lastAlong = 0.0
    private var lastSegment = 0
    private var offRouteCount = 0
    private var lastFixAt = 0L
    private var behindCount = 0
    private var aheadCount = 0
    private var lastRerouteAt = 0L
    /** Recalculs de suite sans retrouver l'itinéraire : l'intervalle entre deux recalculs s'allonge (plus de boucle). */
    private var rerouteStreak = 0
    private var onRouteStreak = 0
    /**
     * Itinéraire qui ne part pas de la position (chemin, parking ou voie que le calcul n'emprunte pas) : on rejoint
     * d'abord l'itinéraire. Pas de recalcul tant qu'on s'en rapproche (valeur = écart le plus faible atteint).
     */
    private var approachMin: Double? = null
    private var freshRoute = true
    private val spoken = HashMap<Int, MutableSet<Int>>() // index manœuvre -> paliers annoncés
    /** Distance à laquelle chaque manœuvre a été annoncée pour la dernière fois (pas de redite trop rapprochée). */
    private val lastSaidAt = HashMap<Int, Double>()
    private var arrivedAnnounced = false
    private var startAnnounced = false

    private val mode get() = route.mode

    /**
     * Simulation : la position suit exactement l'itinéraire, donc pas de détection
     * d'écart ni de recalcul (un recalcul pendant la simulation remplaçait la route
     * sous les pieds de la simulation).
     */
    var simulated = false

    /** Nom de la destination dit dans l'annonce de départ. */
    var destinationName = ""
    /** Jusqu'à cet instant, aucune annonce ne coupe la phrase de départ (elles sont mises à la suite). */
    private var startGuardUntil = 0L

    // --- Réglages ---
    /** Radars de l'itinéraire (distances depuis le départ) ; vidé après un recalcul jusqu'à la nouvelle liste. */
    var cameras: List<fr.navgps.app.routing.RoutePoi> = emptyList()
        set(v) { field = v; zones = dangerZones(v) }
    var cameraAlerts = true
    /**
     * true (défaut, obligatoire en France) : on ne signale pas l'emplacement exact des radars mais des
     * « zones de danger » : 4 km sur autoroute et voie rapide, 2 km sur route, 300 m en ville.
     */
    var dangerZoneMode = true
    private var zones: List<ClosedFloatingPointRange<Double>> = emptyList()
    private val zoneAnnounced = HashSet<Int>()
    /** Tolérance de l'alerte de vitesse (km/h) ; null = alerte désactivée. */
    var speedTolerance: Int? = 5
    var laneVoice = true
    var longStretchVoice = true

    private val cameraAnnounced = HashSet<Int>()
    private var overCount = 0
    private var lastSpeedAlertAt = Long.MIN_VALUE / 2

    /** Distance parcourue sur l'itinéraire (dernier point sûr). */
    val alongMeters: Double get() = lastAlong

    /** Hors de l'itinéraire depuis plusieurs positions. */
    val isOffRoute: Boolean get() = offRouteCount >= 3

    fun replaceRoute(newRoute: Route) {
        route = newRoute
        freshRoute = true
        lastAlong = 0.0
        lastSegment = 0
        offRouteCount = 0; behindCount = 0; aheadCount = 0
        spoken.clear(); longAnnounced.clear()
        cameras = emptyList(); cameraAnnounced.clear(); zoneAnnounced.clear()
        startAnnounced = true // pas de « départ » après un recalcul
    }

    private val longAnnounced = HashSet<Int>()

    /** Repositionne le suivi (simulation : recommencer, reculer, avancer). */
    fun seekTo(along: Double) {
        val cumul = route.cumulative
        lastAlong = along.coerceIn(0.0, cumul.last())
        lastSegment = cumul.indexOfFirst { it > lastAlong }.let { if (it <= 0) 0 else it - 1 }
        offRouteCount = 0
        spoken.clear(); longAnnounced.clear()
        route.maneuvers.forEachIndexed { i, m -> if (m.atMeters <= lastAlong + 2) { spoken[i] = mutableSetOf(ALL_DONE); longAnnounced += i } }
        arrivedAnnounced = false
        startAnnounced = true
        cameraAnnounced.clear(); zoneAnnounced.clear()
        zones.forEachIndexed { i, z -> if (z.start < lastAlong) zoneAnnounced += i }
        cameras.forEachIndexed { i, c -> if (c.atMeters < lastAlong) cameraAnnounced += i }
    }

    fun update(fix: Fix, emit: (NavEvent) -> Unit): NavProgress {
        val pts = route.points
        val cumul = route.cumulative
        val speed = (fix.speedMps ?: 0f).toDouble()
        if (pts.size < 2 || cumul.size != pts.size) return degenerate(fix, speed, emit)

        // 1) Recherche de la projection dans une fenêtre autour du dernier segment
        //    (évite de « sauter » sur une portion parallèle de l'itinéraire).
        val window = if (mode == TravelMode.CAR) 60 else 30
        val heading = fix.bearing?.toDouble()?.takeIf { speed > 2 }
        var proj = Geo.project(fix.position, pts, cumul, max(0, lastSegment - 3), min(pts.size - 1, lastSegment + window), heading)
        if (proj == null || proj.offsetMeters > 60) {
            Geo.project(fix.position, pts, cumul, heading = heading)?.let { full ->
                if (proj == null || full.offsetMeters < proj!!.offsetMeters) proj = full
            }
        }
        val p = proj ?: return degenerate(fix, speed, emit)

        // 2) Écart à l'itinéraire : seuil dépendant du mode et de la précision GPS
        val tolerance = (if (mode == TravelMode.CAR) 35.0 else 25.0) + min(fix.accuracyM.toDouble(), 40.0)
        val headingMismatch = fix.bearing != null && speed > 4 &&
            kotlin.math.abs(Geo.angleDiff(fix.bearing.toDouble(), p.segmentBearing)) > 120
        // Juste après un recalcul, l'itinéraire part peut-être d'une route voisine : mode « rejoindre »
        if (freshRoute) { freshRoute = false; approachMin = if (!simulated && p.offsetMeters > tolerance) p.offsetMeters else null }
        approachMin?.let { m ->
            if (p.offsetMeters <= tolerance) approachMin = null else approachMin = min(m, p.offsetMeters)
        }
        // En approche : écart toléré tant qu'on ne s'éloigne pas nettement (300 m) de l'itinéraire
        val approaching = approachMin?.let { p.offsetMeters < it + 300 } == true
        val off = !simulated && !approaching && (p.offsetMeters > tolerance || headingMismatch)
        offRouteCount = if (off) offRouteCount + 1 else 0
        val onRoute = offRouteCount < 3 && !approaching
        if (onRoute) { if (++onRouteStreak >= 5) rerouteStreak = 0 } else onRouteStreak = 0

        // 4 s, puis 10 s, 20 s, 40 s, 60 s au plus entre deux recalculs si l'on ne retrouve jamais l'itinéraire
        val gap = when (rerouteStreak) { 0, 1 -> 4_000L; 2 -> 10_000L; 3 -> 20_000L; 4 -> 40_000L; else -> 60_000L }
        if (offRouteCount >= 3 && fix.timeMillis - lastRerouteAt > gap) {
            lastRerouteAt = fix.timeMillis
            rerouteStreak++
            // Cap transmis seulement en mouvement (à l'arrêt, le cap GPS n'a pas de sens)
            emit(NavEvent.RerouteNeeded(fix.position, fix.bearing?.toDouble()?.takeIf { speed > 2.5 }))
        }

        if (onRoute) {
            // Avance plausible depuis la dernière position : au-delà, la projection a sans doute « sauté »
            // sur une portion plus lointaine de l'itinéraire qui passe tout près (boucle, rond-point, aller-retour)
            val dt = ((fix.timeMillis - lastFixAt) / 1000.0).coerceIn(1.0, 30.0)
            val maxAdvance = 40.0 + kotlin.math.max(speed, 15.0) * dt * 1.6
            when {
                simulated || lastFixAt == 0L || p.alongMeters <= lastAlong + maxAdvance -> {
                    // Interdire les retours en arrière dus au bruit GPS ; mais si la position est nettement
                    // en arrière plusieurs fois de suite, c'est le suivi qui était parti trop loin : on le recale
                    if (p.alongMeters >= lastAlong - 15) {
                        lastAlong = max(lastAlong, p.alongMeters); lastSegment = p.segmentIndex; behindCount = 0
                    } else if (++behindCount >= 3) {
                        lastAlong = p.alongMeters; lastSegment = p.segmentIndex; behindCount = 0
                    }
                    aheadCount = 0
                }
                // Saut en avant : d'abord chercher une projection proche dans la portion atteignable
                else -> {
                    val limit = cumul.indexOfFirst { it > lastAlong + maxAdvance }.let { if (it < 0) pts.size - 1 else it }
                    val near = Geo.project(fix.position, pts, cumul, max(0, lastSegment - 3), limit, heading)
                    if (near != null && near.offsetMeters <= tolerance) {
                        if (near.alongMeters >= lastAlong - 15) { lastAlong = max(lastAlong, near.alongMeters); lastSegment = near.segmentIndex }
                        aheadCount = 0
                    } else if (++aheadCount >= 3) {
                        lastAlong = p.alongMeters; lastSegment = p.segmentIndex; aheadCount = 0
                    }
                    behindCount = 0
                }
            }
        }
        lastFixAt = fix.timeMillis

        val along = if (onRoute) lastAlong else p.alongMeters
        val total = route.distanceMeters.coerceAtLeast(cumul.lastOrNull() ?: 0.0)
        val remaining = (cumul.last() - along).coerceAtLeast(0.0)
        val driveLeft = if (total > 0) (route.driveMillis * (remaining / total)).toLong() else 0L
        // Arrêts prévus pas encore faits (plein, recharge, pause) : ils comptent dans le temps restant et l'heure d'arrivée
        val remainingMillis = driveLeft + route.pauses.filter { it.atMeters > along - 100 }.sumOf { it.millis }

        val nextIdx = route.maneuvers.indexOfFirst { it.atMeters > along + 2 && it.type != ManeuverType.DEPART }
        val next = route.maneuvers.getOrNull(nextIdx)
        val then = if (nextIdx >= 0) route.maneuvers.getOrNull(nextIdx + 1) else null
        // Arrivée : même valeur que le reste du trajet (panneau du haut = barre du bas)
        val distToNext = next?.takeIf { it.type != ManeuverType.ARRIVE }?.let { (it.atMeters - along).coerceAtLeast(0.0) } ?: remaining
        val laneAdvice = if (next != null && onRoute && distToNext < 2_000) laneSide(next) else null

        // 3) Annonces vocales
        val emitRaw = emit
        @Suppress("NAME_SHADOWING")
        val emit: (NavEvent) -> Unit = { ev ->
            if (ev is NavEvent.Speak && ev.urgent && fix.timeMillis < startGuardUntil) emitRaw(ev.copy(urgent = false)) else emitRaw(ev)
        }
        if (!startAnnounced) {
            startAnnounced = true
            startGuardUntil = fix.timeMillis + 12_000
            emit(NavEvent.Speak(phrases.start(route, next, distToNext, destinationName)))
            if (nextIdx >= 0) {
                longAnnounced += nextIdx
                // La première consigne vient d'être dite : ne pas la répéter aussitôt
                val done = spoken.getOrPut(nextIdx) { mutableSetOf() }
                done += TIER_FAR
                stages(speed, next).filter { it.second >= distToNext && it.first != IMMEDIATE }.forEach { done += it.first }
                lastSaidAt[nextIdx] = distToNext
            }
        }
        val arrived = remaining < (if (mode == TravelMode.CAR) 25.0 else 12.0)
        if (arrived && !arrivedAnnounced) {
            arrivedAnnounced = true
            emit(NavEvent.Speak(phrases.arrived(), urgent = true))
            emit(NavEvent.Arrived)
        } else if (onRoute && next != null && !arrived) {
            // Longue portion : annoncer la distance à parcourir et l'heure de la prochaine direction
            val longMin = if (mode == TravelMode.CAR) 5_000.0 else 1_500.0
            val prev = route.maneuvers.getOrNull(nextIdx - 1)
            if (longStretchVoice && distToNext > longMin && nextIdx !in longAnnounced && (prev == null || along - (prev.endMeters ?: prev.atMeters) > 30)) {
                longAnnounced += nextIdx
                val millis = if (remaining > 0) (driveLeft * (distToNext / remaining)).toLong() else 0L
                emit(NavEvent.Speak(phrases.longStretch(prev?.streetName ?: "", next, distToNext, millis)))
            } else announce(nextIdx, next, then, distToNext, speed, emit)
        }

        // 3 bis) Limite de vitesse et radars (voiture)
        val limit = if (mode == TravelMode.CAR && onRoute) route.spanAt(route.maxSpeeds, lastSegment)?.value?.toIntOrNull()?.takeIf { it in 5..150 } else null
        val kmh = (speed * 3.6).toInt()
        val tol = speedTolerance
        // En simulation, la vitesse est fictive (moyenne du trajet) : pas d'alerte
        val over = !simulated && limit != null && tol != null && kmh > limit + tol
        overCount = if (over) overCount + 1 else 0
        if (overCount == 2 && fix.timeMillis - lastSpeedAlertAt > 60_000) {
            lastSpeedAlertAt = fix.timeMillis
            emit(NavEvent.Sound("speed"))
            emit(NavEvent.Speak("Attention, vitesse limitée à $limit.", urgent = false, maxAgeMs = 8_000))
        }
        var camDist: Double? = null
        var zoneLeft: Double? = null
        if (mode == TravelMode.CAR && dangerZoneMode) {
            val zi = zones.indexOfFirst { along in it }
            if (zi >= 0) {
                zoneLeft = zones[zi].endInclusive - along
                if (cameraAlerts && zi !in zoneAnnounced) {
                    zoneAnnounced += zi
                    emit(NavEvent.Sound("danger"))
                    emit(NavEvent.Speak("Zone de danger sur ${Format.distanceSpoken(zones[zi].endInclusive - along)}. Soyez prudent.", urgent = false))
                }
            }
        } else if (mode == TravelMode.CAR) {
            val ci = cameras.indexOfFirst { it.atMeters > along - 5 }
            if (ci >= 0) {
                val d = cameras[ci].atMeters - along
                if (d < 1_500) camDist = d
                // Bien avant : au moins 800 m, ou 30 secondes de route
                val warn = maxOf(800.0, speed * 30)
                if (cameraAlerts && d <= warn && ci !in cameraAnnounced) {
                    cameraAnnounced += ci
                    emit(NavEvent.Sound("danger"))
                    val ctl = cameras[ci].name.toIntOrNull()?.let { ", contrôle à $it" } ?: ""
                    emit(NavEvent.Speak("Radar dans ${Format.distanceSpoken(d)}$ctl.", urgent = false))
                }
            }
        }

        // 4) Position affichée : calée sur la route quand on la suit
        val displayPos = if (onRoute) Geo.pointAt(pts, cumul, along) else fix.position
        val displayBearing = when {
            onRoute -> p.segmentBearing
            fix.bearing != null -> fix.bearing.toDouble()
            else -> p.segmentBearing
        }

        return NavProgress(
            displayPosition = displayPos,
            displayBearing = displayBearing,
            onRoute = onRoute,
            alongMeters = along,
            remainingMeters = remaining,
            remainingMillis = remainingMillis,
            nextManeuver = next,
            distanceToNextManeuver = distToNext,
            thenManeuver = then,
            remainingLine = Geo.remainder(pts, cumul, along),
            speedKmh = kmh,
            arrived = arrived,
            speedLimitKmh = limit,
            overSpeed = over,
            nextCameraMeters = camDist,
            dangerZoneRemaining = zoneLeft,
            laneAdvice = laneAdvice,
        )
    }

    /** Nombre de voies (dans notre sens) du tronçon actuel, si connu. */
    private fun currentLanes(): Int = route.spanAt(route.laneCounts, lastSegment)?.value?.toIntOrNull() ?: 0

    /**
     * Voie à prendre par anticipation (« gauche » / « droite ») quand la route a au moins deux voies
     * et que la manœuvre n'a pas de schéma des voies (sinon c'est le schéma qui guide).
     */
    private fun laneSide(m: Maneuver): String? {
        if (mode != TravelMode.CAR || m.lanes != null || currentLanes() < 2) return null
        return when (m.type) {
            ManeuverType.LEFT, ManeuverType.SHARP_LEFT, ManeuverType.SLIGHT_LEFT, ManeuverType.KEEP_LEFT,
            ManeuverType.EXIT_LEFT, ManeuverType.UTURN -> "gauche"
            ManeuverType.RIGHT, ManeuverType.SHARP_RIGHT, ManeuverType.SLIGHT_RIGHT, ManeuverType.KEEP_RIGHT,
            ManeuverType.EXIT_RIGHT -> "droite"
            ManeuverType.ROUNDABOUT -> m.turnAngle?.let { if (it <= -45) "gauche" else if (it >= 45) "droite" else null }
            else -> null
        }
    }

    private fun dangerZones(cams: List<fr.navgps.app.routing.RoutePoi>) = fr.navgps.app.routing.DangerZones.compute(route, cams)

    /** Itinéraire sans géométrie exploitable (départ ≈ arrivée) : on considère l'arrivée atteinte. */
    private fun degenerate(fix: Fix, speed: Double, emit: (NavEvent) -> Unit): NavProgress {
        val end = route.points.lastOrNull() ?: fix.position
        val remaining = Geo.distance(fix.position, end)
        val arrived = remaining < (if (mode == TravelMode.CAR) 60.0 else 30.0)
        if (arrived && !arrivedAnnounced) {
            arrivedAnnounced = true
            emit(NavEvent.Speak(phrases.arrived(), urgent = true))
            emit(NavEvent.Arrived)
        }
        return NavProgress(
            displayPosition = fix.position,
            displayBearing = fix.bearing?.toDouble() ?: 0.0,
            onRoute = arrived,
            alongMeters = lastAlong,
            remainingMeters = remaining,
            remainingMillis = 0L,
            nextManeuver = null,
            distanceToNextManeuver = remaining,
            thenManeuver = null,
            remainingLine = listOf(fix.position, end),
            speedKmh = (speed * 3.6).toInt(),
            arrived = arrived,
        )
    }

    /**
     * Paliers d'annonce, du plus lointain au plus proche ; le dernier est l'annonce immédiate.
     * Sur voie rapide : 2 km, 1 km, 400 m puis 8 s avant (les sorties doivent être connues tôt).
     */
    private fun stages(speedMps: Double, m: Maneuver? = null): List<Pair<Int, Double>> {
        val all: List<Pair<Int, Double>> = when (mode) {
            // Gérald 1.9.3 : au moins 1 min puis 30 s avant sur route et voie rapide (sorties, changements de direction)
            // Voie rapide (> 80 km/h) : ~70 s (2 km au moins), ~35 s (1 km), ~15 s (400 m), puis 9 s avant
            // Route (> 55 km/h) : ~60 s (1 km au moins), ~30 s (400 m), puis 7 s avant
            // En ville : 300 m puis 6 s avant (pas d'annonce à 1 km : trop tôt, et trop de paroles)
            TravelMode.CAR -> when {
                speedMps > 22 -> listOf(TIER_FAR to max(2000.0, speedMps * 70), TIER_MID to max(1000.0, speedMps * 35),
                    TIER_NEAR to max(400.0, speedMps * 15), IMMEDIATE to max(40.0, speedMps * 9))
                speedMps > 15 -> listOf(TIER_FAR to max(1000.0, speedMps * 60), TIER_MID to max(400.0, speedMps * 30), IMMEDIATE to max(40.0, speedMps * 7))
                else -> listOf(TIER_NEAR to 300.0, IMMEDIATE to max(35.0, speedMps * 6))
            }
            TravelMode.BIKE -> listOf(TIER_MID to 300.0, TIER_NEAR to 100.0, IMMEDIATE to max(20.0, speedMps * 4))
            else -> listOf(TIER_MID to 200.0, TIER_NEAR to 60.0, IMMEDIATE to 15.0)
        }
        // Ronds-points : moins de paroles (une annonce environ 30 s avant, puis la consigne immédiate)
        return if (mode == TravelMode.CAR && m?.type == ManeuverType.ROUNDABOUT && all.any { it.first == TIER_MID })
            all.filter { it.first == TIER_MID || it.first == IMMEDIATE }
        else all
    }

    /**
     * Deux manœuvres rapprochées (sortie puis fourche 100 m plus loin) : la seconde est annoncée avec la première,
     * dès la première annonce, sinon on ne l'entend qu'une fois engagé dans la bretelle.
     */
    private fun chainGap(speedMps: Double): Double = when (mode) {
        TravelMode.CAR -> max(200.0, speedMps * 10)
        TravelMode.BIKE -> 60.0
        else -> 30.0
    }

    /**
     * Repère des feux tricolores pour un changement de direction : « au feu », « au deuxième feu »,
     * « après le feu ». Rien au-delà de trois feux (on ne les compte pas à l'oreille).
     */
    internal fun signalHint(m: Maneuver, along: Double): String? {
        if (mode == TravelMode.FOOT || m.type !in SIGNAL_TURNS) return null
        val sig = route.signals
        if (sig.isEmpty()) return null
        val atTurn = sig.any { kotlin.math.abs(it - m.atMeters) <= 30 }
        val before = sig.filter { it > along + 5 && it < m.atMeters - 30 }
        return if (atTurn) when (before.size) {
            0 -> "au feu"; 1 -> "au deuxième feu"; 2 -> "au troisième feu"; else -> null
        } else when {
            before.isEmpty() || m.atMeters - before.last() > 250 -> null
            before.size == 1 -> "après le feu"
            before.size == 2 -> "après le deuxième feu"
            else -> null
        }
    }

    private fun announce(
        idx: Int, m: Maneuver, then: Maneuver?, dist: Double, speedMps: Double, emit: (NavEvent) -> Unit,
    ) {
        val done = spoken.getOrPut(idx) { mutableSetOf() }
        if (ALL_DONE in done) return
        val marks = stages(speedMps, m)
        val last = marks.size - 1
        var stage = -1
        for (k in marks.indices) if (dist <= marks[k].second) stage = k
        // Paliers repérés par leur rang (loin, mi-distance, près, immédiat) : leur distance suit la vitesse
        fun key(k: Int) = marks[k].first
        if (stage < 0 || key(stage) in done) return
        // Manœuvre précédente pas encore finie (on tourne encore dans le rond-point) ou tout juste finie :
        // on attend avant d'annoncer la suivante, sinon on entend la sortie du rond-point SUIVANT en entrant
        // dans celui-ci. La consigne immédiate n'attend pas (elle est enchaînée à la précédente si elles sont proches).
        if (stage < last && inQuietAfterPrevious(idx, speedMps)) return
        if (m.type == ManeuverType.ARRIVE && stage < last) { done += key(stage); return }
        // Ne pas annoncer un palier plus lointain si on est déjà plus près
        for (k in 0..stage) done += key(k)
        // Pas d'annonce « lointaine » pour une manœuvre très proche du départ de la précédente
        if (stage == 0 && last >= 1 && dist < marks[1].second * 1.2) return
        // Déjà annoncée un peu avant (« dans 400 m » puis « dans 300 m ») : on ne la redit pas
        if (stage < last && lastSaidAt[idx]?.let { it < marks[stage].second * 1.6 } == true) return
        lastSaidAt[idx] = dist
        val chained = then?.takeIf { it.type != ManeuverType.ARRIVE && it.type != ManeuverType.VIA && it.atMeters - (m.endMeters ?: m.atMeters) < chainGap(speedMps) }
        val hint = signalHint(m, alongMeters)
        val lanes = laneVoice && stage > 0
        val side = if (lanes) laneSide(m) else null
        val text = if (stage == last) phrases.now(m, chained, hint)
            else phrases.inDistance(m, dist, withLanes = lanes, then = chained, landmark = hint, laneSide = side)
        // Si la voix est occupée, l'annonce attend et sera dite avec la distance du moment (ou abandonnée si la
        // consigne immédiate est proche) : elle n'est plus perdue
        val immediateAt = marks[last].second
        val refresh: (() -> String?)? = if (stage == last) null else ({
            val d = m.atMeters - lastAlong
            if (d <= immediateAt * 1.3) null
            else phrases.inDistance(m, d, withLanes = lanes, then = chained, landmark = signalHint(m, lastAlong), laneSide = side)
        })
        emit(NavEvent.Speak(text, urgent = stage == last, maxAgeMs = if (stage == last) 5_000 else 60_000, refresh = refresh))
    }

    /**
     * Juste après la manœuvre précédente : pendant qu'on y est (rond-point) et sur max(80 m, 6 s) après sa fin.
     */
    private fun inQuietAfterPrevious(idx: Int, speedMps: Double): Boolean {
        if (mode != TravelMode.CAR && mode != TravelMode.BIKE) return false
        val prev = route.maneuvers.getOrNull(idx - 1) ?: return false
        if (prev.type == ManeuverType.DEPART) return false
        val end = prev.endMeters ?: prev.atMeters
        val quiet = if (mode == TravelMode.CAR) max(80.0, speedMps * 6) else 30.0
        return lastAlong < end + quiet
    }

    companion object {
        private const val IMMEDIATE = -1
        private const val TIER_FAR = 1
        private const val TIER_MID = 2
        private const val TIER_NEAR = 3
        private const val ALL_DONE = -2
        private val SIGNAL_TURNS = setOf(
            ManeuverType.LEFT, ManeuverType.RIGHT, ManeuverType.SLIGHT_LEFT, ManeuverType.SLIGHT_RIGHT,
            ManeuverType.SHARP_LEFT, ManeuverType.SHARP_RIGHT, ManeuverType.KEEP_LEFT, ManeuverType.KEEP_RIGHT, ManeuverType.UTURN,
        )
    }
}

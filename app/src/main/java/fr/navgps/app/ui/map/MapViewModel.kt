package fr.navgps.app.ui.map

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import fr.navgps.app.NavGpsApp
import fr.navgps.app.core.Geo
import fr.navgps.app.core.LatLon
import fr.navgps.app.data.AppSettings
import fr.navgps.app.data.InstalledRegion
import fr.navgps.app.navigation.Fix
import fr.navgps.app.navigation.InstructionPhrases
import fr.navgps.app.navigation.NavEvent
import fr.navgps.app.navigation.NavProgress
import fr.navgps.app.navigation.NavigationEngine
import fr.navgps.app.navigation.Format
import fr.navgps.app.routing.Route
import fr.navgps.app.routing.RouteResult
import fr.navgps.app.routing.TravelMode
import fr.navgps.app.search.Place
import fr.navgps.app.search.PlaceKind
import fr.navgps.app.search.PoiCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Screen { BROWSE, SEARCH, PLACE, ROUTE_PREVIEW, NAVIGATION }

/** État de la simulation : facteur d'accélération, pause, position le long de l'itinéraire. */
data class SimState(val factor: Float = 1f, val paused: Boolean = false, val along: Double = 0.0, val avgSpeedMps: Double = 13.9) {
    /** Durée simulée écoulée (à la vitesse moyenne de l'itinéraire). */
    val elapsedMs: Long get() = (along / avgSpeedMps * 1000).toLong()
}

/** Arrêt choisi avant le départ : durée prévue (min), but (« Plein », « Recharge », « Pause »), adresse. */
data class StopExtra(val pauseMinutes: Int, val purpose: String, val place: String)

/** Choix fait dans la fenêtre « Arrêts sur le trajet ». */
data class StopChoice(val poi: fr.navgps.app.routing.RoutePoi, val pauseMinutes: Int, val purpose: String, val defaultName: String)

data class MapUiState(
    val screen: Screen = Screen.BROWSE,
    /** Circulation en temps réel sur l'itinéraire choisi (TomTom), si vérifiée. */
    val traffic: fr.navgps.app.routing.TrafficStatus? = null,
    val trafficChecking: Boolean = false,
    val trafficError: String? = null,
    val location: LatLon? = null,
    val bearing: Double = 0.0,
    val speedKmh: Int = 0,
    val gpsAccuracy: Float? = null,
    val query: String = "",
    val results: List<Place> = emptyList(),
    val nearbyCategory: PoiCategory? = null,
    val selected: Place? = null,
    /** Adresse complète de la destination (rue, code postal, commune, pays). */
    val selectedAddress: String? = null,
    val mode: TravelMode = TravelMode.CAR,
    val routes: Map<TravelMode, Route> = emptyMap(),
    val routing: Boolean = false,
    /** Indication pendant un calcul long (trajet sur plusieurs cartes). */
    val routingNote: String? = null,
    val routeError: String? = null,
    val nav: NavProgress? = null,
    val rerouting: Boolean = false,
    /** Guidage réel sans position GPS récente (tunnel, signal perdu) : alerte rouge clignotante. */
    val gpsLost: Boolean = false,
    val simulating: Boolean = false,
    val following: Boolean = true,
    val arrived: Boolean = false,
    /** Départ choisi (null = ma position). */
    val origin: Place? = null,
    /** Recherche en cours pour choisir le départ. */
    val pickingOrigin: Boolean = false,
    val sim: SimState = SimState(),
    /** Durée d'animation entre deux positions (GPS : 1 s ; simulation : plus court). */
    val posAnimMs: Long = 1000,
    /** Début de la navigation réelle (pour la durée parcourue). */
    val navStartMs: Long = 0,
    /** Avertissement « carte manquante » pour la destination / le départ. */
    val placeWarning: String? = null,
    val originWarning: String? = null,
    /** Informations des itinéraires (types de routes, radars, stations, aires). */
    val routeInfos: Map<TravelMode, fr.navgps.app.routing.RouteInfo> = emptyMap(),
    /** Résumé affiché à la fin d'un trajet. */
    val tripSummary: TripSummary? = null,
    /** Itinéraires voiture proposés avant le départ (comme Maps) et celui choisi. */
    val carOptions: List<Route> = emptyList(),
    val optionInfos: List<fr.navgps.app.routing.RouteInfo?> = emptyList(),
    /** Erreur de route : choix entre revenir à l'itinéraire et un nouvel itinéraire. */
    val offRoute: OffRouteChoice? = null,
    /** Recherche des autres itinéraires voiture en cours. */
    val loadingOptions: Boolean = false,
    /** Modes dont l'itinéraire est encore en calcul (en arrière-plan, après celui affiché). */
    val modesLoading: Set<TravelMode> = emptySet(),
    /** Prix du carburant près du départ (flux officiel, gardé hors ligne). */
    val fuelQuote: fr.navgps.app.data.FuelQuote? = null,
    /** Prix du carburant de « Ma voiture » aux stations et aires du trajet (flux officiel), par position. */
    val poiPrices: Map<LatLon, Double> = emptyMap(),
    /** Prix de toutes les stations de France (flux officiel, gardé 6 h hors ligne) : prix lus station par station à l'affichage. */
    val fuelIndex: fr.navgps.app.data.FuelPrices.PriceIndex? = null,
    /** Étapes entre le départ et la destination, dans l'ordre. */
    val stops: List<Place> = emptyList(),
    /** Arrêts choisis avant le départ (station, borne, aire) : durée et but, par position. */
    val stopExtras: Map<LatLon, StopExtra> = emptyMap(),
    /** Question « voulez-vous vous arrêter ? » affichée (valeur = simulation). */
    val stopAsk: Boolean? = null,
    /** Question déjà posée pour ce trajet. */
    val stopsAsked: Boolean = false,
    /** Départ à lancer dès que l'itinéraire avec les arrêts choisis est calculé (valeur = simulation). */
    val pendingStart: Boolean? = null,
    /** Parkings proches de la destination (à pied), pour [parkingFor]. */
    val parkingOptions: List<fr.navgps.app.routing.ParkingSpot> = emptyList(),
    val parkingFor: LatLon? = null,
    val parkingLoading: Boolean = false,
    /** Question « où vous garer ? » affichée (valeur = simulation). */
    val parkingAsk: Boolean? = null,
    val parkingAsked: Boolean = false,
    /** Parking choisi : il est devenu la destination ; [finalDestination] est la destination d'origine, à pied. */
    val parking: fr.navgps.app.routing.ParkingSpot? = null,
    val finalDestination: Place? = null,
    /** Trajet favori affiché (ses itinéraires sont mémorisés avec lui). */
    val favoriteId: String? = null,
    /** Point de départ réel du dernier calcul. */
    val routeStart: LatLon? = null,
    /** Recherche en cours pour ajouter une étape. */
    val pickingStop: Boolean = false,
    /** Carnet de route : génération en cours, puis fichier produit (ou erreur). */
    val exporting: Boolean = false,
    val exported: fr.navgps.app.roadbook.ExportedFile? = null,
    val exportError: String? = null,
    /** Recherche en ligne (à la demande) : en cours, résultats, message. */
    val onlineSearching: Boolean = false,
    val onlineResults: List<Place> = emptyList(),
    val onlineMessage: String? = null,
    /** Hors navigation : carte tournée dans le sens de la marche (bouton de position, 2e appui). */
    val headingUp: Boolean = false,
    /** Panneau « Démarrer » replié : la carte reste libre pour regarder le trajet. */
    val previewCollapsed: Boolean = false,
    /** Météo prévue sur l'itinéraire [weatherRoute] (option « Prévisions météo sur le trajet »). */
    val routeWeather: fr.navgps.app.routing.RouteWeather? = null,
    val weatherRoute: Route? = null,
    val weatherLoading: Boolean = false,
    val weatherError: String? = null,
    /** Alerte météo en navigation : signal rouge clignotant pendant l'annonce et 10 s après. */
    val weatherAlert: String? = null,
    /** Travaux (TomTom, trafic activé) autour de l'itinéraire [roadworksRoute]. */
    val roadworks: List<fr.navgps.app.routing.Roadwork> = emptyList(),
    val roadworksRoute: Route? = null,
    /** Trajet passé rejoué en simulation (positions GPS enregistrées, avec guidage et recalculs). */
    val replaying: Boolean = false,
    /** Trajet passé affiché sur la carte (Mes trajets › Voir sur la carte). */
    val trackView: TrackView? = null,
) {
    /** Météo de l'itinéraire affiché (null si elle concerne un autre itinéraire). */
    val weather: fr.navgps.app.routing.RouteWeather? get() = routeWeather?.takeIf { weatherRoute === route }
    val route: Route? get() = routes[mode]
    /** Un trajet calculé est gardé en mémoire (même en parcourant la carte) jusqu'à la prochaine destination. */
    val hasTrip: Boolean get() = selected != null && routes.isNotEmpty()
}

const val ROUTE_TIMEOUT_MS = 60_000L

const val MISSING_PREFIX = "Cartes à télécharger pour ce trajet : "

/** Trajet passé affiché : itinéraire prévu (bleu) et trajet réel (orange). */
data class TrackView(
    val startedAt: Long, val title: String, val planned: List<LatLon>, val real: List<LatLon>,
    val plannedMeters: Double?, val realMeters: Double, val durationMs: Long, val reroutes: Int, val canReplay: Boolean,
    /** Écart maximal entre le trajet réel et l'itinéraire prévu (m), si l'itinéraire est connu. */
    val maxGapMeters: Double?,
    /** Bilan des écarts avec l'itinéraire prévu. */
    val report: fr.navgps.app.data.TrackReport? = null,
)

/** Erreur de route : 1 = revenir à l'itinéraire, 2 = nouvel itinéraire. */
data class OffRouteChoice(val back: Route, val fresh: Route, val shownAt: Long, val test: Boolean = false,
                          /** Réorientation : le conducteur insiste sur un autre chemin ; 2 = continuer dans sa direction (choix par défaut). */
                          val reorient: Boolean = false) {
    companion object { const val AUTO_MS = 20_000L }
}

/** Statistiques d'un trajet terminé ou arrêté. */
data class TripSummary(
    val destination: String,
    val simulated: Boolean,
    val distanceMeters: Double,
    val durationMs: Long,
    val movingMs: Long,
    val maxKmh: Int,
    val overSpeedAlerts: Int,
    val arrived: Boolean,
) {
    val avgKmh: Double get() = if (durationMs > 0) distanceMeters / (durationMs / 1000.0) * 3.6 else 0.0
    val avgMovingKmh: Double get() = if (movingMs > 0) distanceMeters / (movingMs / 1000.0) * 3.6 else 0.0
}

/** Accumulateur de statistiques pendant la navigation. */
private class TripTracker(val simulated: Boolean) {
    var distance = 0.0; var moving = 0L; var maxKmh = 0; var overAlerts = 0
    var lastAlong: Double? = null; var lastPos: LatLon? = null; var lastTime = 0L
    var wasOver = false
    fun add(p: NavProgress, raw: LatLon, time: Long, simFactor: Float) {
        val d = if (p.onRoute && lastAlong != null) (p.alongMeters - lastAlong!!).coerceAtLeast(0.0)
        else lastPos?.let { Geo.distance(it, raw) } ?: 0.0
        val dt = if (lastTime > 0) (time - lastTime).coerceIn(0, 10_000) else 0L
        if (d < 2_000) distance += d
        // En simulation accélérée, le temps « vécu » est multiplié par le facteur
        if (p.speedKmh >= 3) moving += (dt * simFactor).toLong()
        maxKmh = maxOf(maxKmh, if (simulated) p.speedKmh else p.speedKmh)
        if (p.overSpeed && !wasOver) overAlerts++
        wasOver = p.overSpeed
        lastAlong = p.alongMeters; lastPos = raw; lastTime = time
    }
}

@OptIn(FlowPreview::class)
class MapViewModel(app: Application) : AndroidViewModel(app) {
    private val g = app as NavGpsApp

    private val _state = MutableStateFlow(MapUiState())
    val state: StateFlow<MapUiState> = _state.asStateFlow()

    val settings: StateFlow<AppSettings> = g.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    val regions: StateFlow<List<InstalledRegion>> = g.regions.installed
    val places: StateFlow<fr.navgps.app.data.PlacesData> = g.places.data

    private val queryFlow = MutableStateFlow("")
    private var locationJob: Job? = null
    private var simJob: Job? = null
    private var engine: NavigationEngine? = null
    private val phrases = InstructionPhrases()

    init {
        viewModelScope.launch {
            settings.collect { s ->
                fr.navgps.app.routing.ValhallaJson.bike = s.bike
                if (_state.value.screen == Screen.BROWSE) _state.update { it.copy(mode = s.defaultMode) }
            }
        }
        viewModelScope.launch {
            // collectLatest : une nouvelle saisie annule la recherche précédente (et sa requête SQLite)
            queryFlow.debounce(180).collectLatest { q -> runSearch(q) }
        }
        g.location.lastKnown()?.let { f -> _state.update { it.copy(location = f.position) } }
        // Prix du carburant aux stations : chaque fois que les infos du trajet voiture changent, quelle qu'en soit
        // l'origine (calcul, trajet favori mémorisé, choix d'une autre option, recalcul en route)
        viewModelScope.launch {
            _state.map { it.routeInfos[TravelMode.CAR] }.distinctUntilChanged().collect { info -> if (info != null) loadPoiPrices(info) }
        }
        // Prix des stations (panneau de droite, choix des arrêts) : dès qu'un trajet existe, quel que soit l'écran
        viewModelScope.launch {
            _state.map { it.routes.isNotEmpty() to it.screen }.distinctUntilChanged().collect { (has, _) -> if (has) ensureFuelIndex() }
        }
        // Météo sur le trajet : seulement si l'option est activée (sinon aucune connexion), pour l'itinéraire affiché
        viewModelScope.launch {
            combine(
                // Au démarrage du guidage, nouvelles prévisions (heures de passage depuis maintenant) si les précédentes ont plus de 10 min
                _state.map { st -> st.route.takeIf { st.screen == Screen.ROUTE_PREVIEW || st.screen == Screen.NAVIGATION } to (st.screen == Screen.NAVIGATION) }
                    .distinctUntilChanged { a, b -> a.first === b.first && a.second == b.second },
                settings.map { it.weatherOn }.distinctUntilChanged(),
            ) { r, on -> if (on && r.first != null) r else null }
                .distinctUntilChanged { a, b -> a?.first === b?.first && a?.second == b?.second }
                .collectLatest { r -> weatherLoop(r?.first, r?.second == true) }
        }
        // Travaux (TomTom) : seulement si le trafic est activé (sinon aucune connexion), itinéraire voiture affiché
        viewModelScope.launch {
            combine(
                _state.map { st -> st.route.takeIf { (st.screen == Screen.ROUTE_PREVIEW || st.screen == Screen.NAVIGATION) && it?.mode == TravelMode.CAR } }
                    .distinctUntilChanged { a, b -> a === b },
                settings.map { Triple(it.trafficOn, it.roadworksOn, it.tomtomKey) }.distinctUntilChanged(),
            ) { r, (on, rw, key) -> if (on && rw && key.isNotBlank() && r != null) r to key else null }
                .distinctUntilChanged { a, b -> a?.first === b?.first && a?.second == b?.second }
                .collectLatest { p -> roadworksLoop(p?.first, p?.second.orEmpty()) }
        }
    }

    // ---------- Localisation ----------

    /** GPS coupé quand plus aucun écran n'est ouvert (téléphone, voiture) et qu'aucun guidage n'est en cours. */
    fun stopLocationIfIdle() {
        if (_state.value.screen == Screen.NAVIGATION) return
        locationJob?.cancel(); locationJob = null
    }

    /**
     * Android Auto : départ choisi sur l'écran de la voiture (favori ou destination récente). Itinéraire voiture
     * calculé puis guidage lancé directement, sans les questions du téléphone (parking, arrêts).
     */
    fun startFromCar(pick: () -> Unit, onError: (String) -> Unit) {
        if (_state.value.screen == Screen.NAVIGATION) stopNavigation()
        startLocation()
        if (_state.value.mode != TravelMode.CAR) _state.update { it.copy(mode = TravelMode.CAR) }
        pick()
        viewModelScope.launch {
            // Favori « trajet complet » : l'itinéraire mémorisé est déjà là ; sinon, calcul
            if (_state.value.screen == Screen.PLACE) computeRoutes(keepMode = true)
            val st = kotlinx.coroutines.withTimeoutOrNull(ROUTE_TIMEOUT_MS + 5_000) {
                _state.first { (it.screen == Screen.ROUTE_PREVIEW && it.route != null && !it.routing) || it.routeError != null }
            }
            when {
                st == null -> onError("Calcul de l'itinéraire trop long.")
                st.routeError != null && st.route == null -> onError(st.routeError)
                else -> { _state.update { it.copy(stopsAsked = true, parkingAsked = true) }; startNavigation(false) }
            }
        }
    }

    fun startLocation() {
        if (locationJob != null) return
        g.location.lastKnown()?.let { onFix(it, fromSimulation = false) }
        locationJob = viewModelScope.launch {
            g.location.updates().collect { onFix(it, fromSimulation = false) }
        }
    }

    private var trip: TripTracker? = null

    private fun applyEngineSettings(e: NavigationEngine) {
        val s = settings.value
        e.cameraAlerts = s.cameraAlerts
        e.dangerZoneMode = s.dangerZones
        e.speedTolerance = s.speedTolerance.takeIf { it >= 0 }
        e.laneVoice = s.laneVoice
        e.longStretchVoice = s.longStretchVoice
    }

    /** Dernière vraie position GPS (jamais une position de simulation). */
    private var lastRealFix: Fix? = null

    /** Position actuelle réelle pour « Ma position » : dernier point GPS reçu, sinon le dernier connu du téléphone. */
    private fun currentPosition(): LatLon? {
        val real = lastRealFix
        val sys = runCatching { g.location.lastKnown() }.getOrNull()
        val best = listOfNotNull(real, sys).maxByOrNull { it.timeMillis }
        return best?.position ?: if (_state.value.simulating) null else _state.value.location
    }

    private var snapJob: Job? = null

    /** Heure de réception (horloge du téléphone) de la dernière vraie position. */
    @Volatile private var lastFixReceivedAt = 0L
    private var gpsWatch: Job? = null

    /**
     * Surveillance du signal pendant le guidage réel : plus de position depuis 6 s → alerte rouge clignotante,
     * son (réglable) et « Signal GPS perdu », puis le son toutes les 30 s ; « Signal GPS retrouvé » au retour.
     */
    private fun startGpsWatch() {
        gpsWatch?.cancel()
        val startedAt = android.os.SystemClock.elapsedRealtime()
        gpsWatch = viewModelScope.launch {
            var lastSoundAt = 0L
            while (true) {
                delay(1000)
                if (_state.value.screen != Screen.NAVIGATION || _state.value.simulating) break
                val now = android.os.SystemClock.elapsedRealtime()
                val since = if (lastFixReceivedAt > startedAt) now - lastFixReceivedAt else now - startedAt
                // Au démarrage, le GPS peut mettre un peu de temps à répondre
                val limit = if (lastFixReceivedAt > startedAt) 6_000 else 12_000
                val lost = since > limit
                val was = _state.value.gpsLost
                if (lost != was) _state.update { it.copy(gpsLost = lost) }
                val s = settings.value
                if (lost && s.gpsLostAlert) {
                    if (!was) {
                        g.voice.playSound(s.soundGps)
                        g.voice.speak("Signal GPS perdu.", urgent = false, maxAgeMs = 10_000)
                        lastSoundAt = now
                    } else if (now - lastSoundAt >= 30_000) {
                        g.voice.playSound(s.soundGps)
                        lastSoundAt = now
                    }
                } else if (!lost && was && s.gpsLostAlert) {
                    g.voice.speak("Signal GPS retrouvé.", urgent = false, maxAgeMs = 10_000)
                }
            }
        }
    }

    private fun onFix(fix: Fix, fromSimulation: Boolean) {
        if (!fromSimulation) { lastRealFix = fix; lastFixReceivedAt = android.os.SystemClock.elapsedRealtime() }
        else if (replayTrack != null) lastReplayFix = fix
        // Enregistrement du trajet réel (guidage réel seulement)
        if (!fromSimulation && recording && _state.value.screen == Screen.NAVIGATION && !_state.value.simulating) {
            val tp = fr.navgps.app.data.TrackPoint(fix.position.lat, fix.position.lon, fix.timeMillis, fix.speedMps ?: 0f, fix.bearing ?: -1f)
            if (fr.navgps.app.data.TripTracks.keep(trackBuf.lastOrNull(), tp) && trackBuf.size < 40_000) trackBuf += tp
            // Sauvegarde du tracé chaque minute : il reste même si l'application est fermée en route
            val nowMs = System.currentTimeMillis()
            if (nowMs - lastTrackSave >= 60_000 && trackBuf.size >= 2) { lastTrackSave = nowMs; saveTrack() }
        }
        if (_state.value.simulating && !fromSimulation) return
        val eng = engine
        eng?.let { applyEngineSettings(it) }
        val progress = if (eng != null && _state.value.screen == Screen.NAVIGATION) {
            try {
                eng.update(fix) { ev -> handleEvent(ev) }.also { checkBackOnRoute(eng) }
            } catch (t: Throwable) {
                // Ne jamais faire tomber l'application pendant le guidage : on note l'erreur
                // (visible dans « Partager le rapport ») et on affiche la position brute.
                fr.navgps.app.CrashReporter.recordNonFatal(getApplication(), t)
                null
            }
        } else null
        if (progress != null) {
            trip?.add(progress, fix.position, fix.timeMillis, if (fromSimulation) _state.value.sim.factor else 1f)
            runCatching { checkWeatherAhead(progress); checkRoadworksAhead(progress) }
                .onFailure { fr.navgps.app.CrashReporter.recordNonFatal(getApplication(), it) }
            _state.update {
                it.copy(location = progress.displayPosition, bearing = progress.displayBearing,
                    speedKmh = progress.speedKmh, gpsAccuracy = fix.accuracyM, nav = progress,
                    posAnimMs = if (fromSimulation) SIM_TICK_MS else 1000)
            }
        } else {
            // Hors navigation : position affichée tout de suite ; calage sur la route la plus proche (voiture en mouvement)
            // calculé à part, pour ne jamais bloquer la carte
            _state.update {
                it.copy(location = fix.position, bearing = fix.bearing?.toDouble() ?: it.bearing,
                    speedKmh = ((fix.speedMps ?: 0f) * 3.6f).toInt(), gpsAccuracy = fix.accuracyM)
            }
            snapJob?.cancel()
            if (_state.value.mode == TravelMode.CAR && (fix.speedMps ?: 0f) > 3f) {
                val raw = fix.position
                snapJob = viewModelScope.launch {
                    val snapped = withContext(Dispatchers.Default) { runCatching { g.router.snapToRoad(raw, TravelMode.CAR, maxMeters = 25.0) }.getOrNull() }
                    if (snapped != null && _state.value.location == raw && engine == null) _state.update { it.copy(location = snapped) }
                }
            }
        }
    }

    private val tone by lazy { runCatching { android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 90) }.getOrNull() }
    private fun beep() { runCatching { tone?.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 400) } }

    private fun handleEvent(ev: NavEvent) {
        if (ev is NavEvent.RerouteNeeded && ((_state.value.simulating && !_state.value.replaying) || _state.value.offRoute != null)) return
        when (ev) {
            is NavEvent.Speak -> g.voice.speak(ev.text, ev.urgent, ev.maxAgeMs, refresh = ev.refresh)
            is NavEvent.Beep -> beep()
            is NavEvent.Sound -> g.voice.playSound(if (ev.kind == "speed") settings.value.soundSpeed else settings.value.soundDanger)
            is NavEvent.Arrived -> {
                val sumA = summary(arrived = true)
                sumA?.let { logTrip(it) }
                _state.update { it.copy(arrived = true, tripSummary = sumA) }
                sumA?.let { g.voice.speak(travelledPhrase(it), urgent = false) }
                // Arrivé au parking : rappel de la marche jusqu'à la vraie destination
                val s = _state.value
                val pk = s.parking; val fd = s.finalDestination
                if (pk != null && fd != null) g.voice.speak("Vous pouvez vous garer ici. ${fd.name} est à ${Format.distanceSpoken(pk.walkMeters)} à pied, " +
                    "environ ${Format.durationSpoken(pk.walkMillis)} de marche.", urgent = false)
            }
            is NavEvent.RerouteNeeded -> reroute(ev.from, heading = ev.bearing)
        }
    }

    private var offRouteJob: Job? = null
    private var backOnRouteFixes = 0

    /**
     * Erreur de route : deux solutions, toujours dans le même ordre
     * (1 = revenir à l'itinéraire, 2 = nouvel itinéraire), annoncées et affichées avec durée et distance.
     * Sans choix au bout de 20 s, la plus rapide est prise automatiquement.
     */
    /** Heures des derniers recalculs (pour ne pas répéter la même phrase en boucle). */
    private val rerouteTimes = ArrayDeque<Long>()
    /** Jusqu'à cet instant, les recalculs suivent la direction choisie par le conducteur (réorientation confirmée). */
    private var followMyWayUntil = 0L
    private var lastReroutePhraseAt = 0L

    /** Cap de la dernière vraie position, si l'on roule (pour recalculer dans le sens de la marche). */
    private fun currentHeading(): Double? = (if (_state.value.replaying) lastReplayFix else lastRealFix)?.takeIf { (it.speedMps ?: 0f) > 2.5f }?.bearing?.toDouble()

    private fun reroute(from: LatLon, test: Boolean = false, heading: Double? = null) {
        val dest = _state.value.selected?.location ?: return
        val s0 = _state.value
        if (s0.rerouting || s0.offRoute != null || (s0.simulating && !test && !s0.replaying)) return
        val eng = engine ?: return
        val mode = s0.mode
        _state.update { it.copy(rerouting = true) }
        viewModelScope.launch {
            val orig = eng.route
            val along = if (test) _state.value.sim.along else eng.alongMeters
            val now = System.currentTimeMillis()
            while (rerouteTimes.isNotEmpty() && now - rerouteTimes.first() > 120_000) rerouteTimes.removeFirst()
            rerouteTimes.addLast(now)
            if (recording) trackReroutes += now
            // Le conducteur a choisi « continuer dans ma direction » il y a peu : on suit sa route, sans redemander
            val followMine = now < followMyWayUntil && heading != null
            // Deuxième recalcul en 2 minutes : il suit sans doute un autre chemin → on lui demande de confirmer,
            // avec un itinéraire qui continue vraiment dans sa direction (même plus long)
            val reorient = !followMine && !test && rerouteTimes.size >= 2 && heading != null && mode == TravelMode.CAR
            val (back, fresh) = withContext(Dispatchers.Default) {
                offRouteOptions(from, dest, orig, along, mode, heading, withBack = !followMine, onward = followMine || reorient)
            }
            g.voice.note("Recalcul n°${rerouteTimes.size} en 2 min, position %.5f,%.5f, cap %s : retour %s, nouvel itinéraire %s".format(java.util.Locale.ROOT,
                from.lat, from.lon, heading?.toInt()?.toString() ?: "inconnu",
                back?.let { Format.distanceShort(it.distanceMeters) } ?: "aucun", fresh?.let { Format.distanceShort(it.distanceMeters) } ?: "aucun"))
            if (engine !== eng || _state.value.screen != Screen.NAVIGATION) {
                _state.update { it.copy(rerouting = false) }
                return@launch
            }
            val similar = back != null && fresh != null &&
                kotlin.math.abs(back.durationMillis - fresh.durationMillis) < 45_000 && kotlin.math.abs(back.distanceMeters - fresh.distanceMeters) < 300
            when {
                back == null && fresh == null -> _state.update { it.copy(rerouting = false) }
                reorient && back != null && fresh != null -> {
                    val choice = OffRouteChoice(back, fresh, System.currentTimeMillis(), reorient = true)
                    backOnRouteFixes = 0
                    _state.update { it.copy(rerouting = false, offRoute = choice) }
                    g.voice.speak("Vous semblez suivre un autre chemin. Option 1, revenir à l'itinéraire prévu : ${Format.durationSpoken(back.durationMillis)}. " +
                        "Option 2, continuer dans votre direction : ${Format.durationSpoken(fresh.durationMillis)}. Sans réponse, je continue dans votre direction.",
                        urgent = true, maxAgeMs = 20_000)
                    offRouteJob?.cancel()
                    offRouteJob = viewModelScope.launch {
                        while (true) {
                            delay(1000)
                            val c = _state.value.offRoute ?: break
                            if (c !== choice) break
                            if (System.currentTimeMillis() - c.shownAt >= OffRouteChoice.AUTO_MS) { chooseOffRoute(1, auto = true); break }
                        }
                    }
                }
                back == null || fresh == null || (similar && !test) -> {
                    // Une seule solution raisonnable : on l'applique, comme avant
                    // Toujours dit à voix haute : le conducteur ne regarde pas l'écran
                    // Phrase complète une fois ; si l'on recalcule encore peu après, simplement « Nouvel itinéraire. »
                    val t = System.currentTimeMillis()
                    val text = when {
                        t - lastReroutePhraseAt < 45_000 -> "Nouvel itinéraire."
                        mode == TravelMode.CAR -> "Vous avez quitté l'itinéraire. Nouvel itinéraire calculé."
                        else -> phrases.rerouting(mode)
                    }
                    lastReroutePhraseAt = t
                    g.voice.speak(text, urgent = true, maxAgeMs = 20_000)
                    applyRoute(eng, (fresh ?: back)!!)
                }
                else -> {
                    val choice = OffRouteChoice(back, fresh, System.currentTimeMillis(), test)
                    backOnRouteFixes = 0
                    _state.update { it.copy(rerouting = false, offRoute = choice) }
                    g.voice.speak(offRoutePhrase(back, fresh), urgent = true, maxAgeMs = 20_000)
                    offRouteJob?.cancel()
                    offRouteJob = viewModelScope.launch {
                        while (true) {
                            delay(1000)
                            val c = _state.value.offRoute ?: break
                            if (c !== choice) break
                            if (System.currentTimeMillis() - c.shownAt >= OffRouteChoice.AUTO_MS) {
                                chooseOffRoute(if (fresh.durationMillis < back.durationMillis) 1 else 0, auto = true)
                                break
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Les deux solutions après une erreur de route. [heading] : cap de la voiture ; les itinéraires partent alors
     * dans le sens où l'on roule (sans cap, Valhalla pouvait partir par un demi-tour sur place, aussitôt
     * refusé par le guidage : recalcul en boucle, Gérald 1.9.2).
     */
    private fun offRouteOptions(from: LatLon, dest: LatLon, orig: Route, along: Double, mode: TravelMode,
                                heading: Double? = null, withBack: Boolean = true, onward: Boolean = false): Pair<Route?, Route?> {
        val h = heading?.takeIf { mode == TravelMode.CAR }
        val main = settings.value.mainRoads
        val ahead = if (mode == TravelMode.CAR) 400.0 else 100.0
        val total = orig.cumulative.lastOrNull() ?: 0.0
        val rest = remainingStops(orig, along + ahead)
        val back = if (withBack && along + ahead < total - 50) {
            val rejoin = Geo.pointAt(orig.points, orig.cumulative, along + ahead)
            (runCatching {
                if (rest.isEmpty()) g.router.routeVia(listOf(from, rejoin, dest), mode, orig.regionId, main, heading = h)
                else g.router.routeWithStops(from, dest, listOf(fr.navgps.app.routing.Waypoint("", rejoin, cityOnly = false, announce = false)) + rest, mode, main, h)
            }.getOrNull() as? RouteResult.Success)?.route
        } else null
        fun freshWith(hh: Double?) = (runCatching {
            if (rest.isEmpty()) { if (onward && hh != null) g.router.routeOnward(from, hh, dest, mode, main) else g.router.route(from, dest, mode, orig.regionId, main, hh) }
            else g.router.routeWithStops(from, dest, rest, mode, main, hh)
        }.getOrNull() as? RouteResult.Success)?.route
        // Aucune route dans ce sens près de la position (cap imprécis) : calcul sans cap
        val fresh = freshWith(h) ?: if (h != null) freshWith(null) else null
        return back?.takeIf { it.points.size >= 2 } to fresh?.takeIf { it.points.size >= 2 }
    }

    private fun offRoutePhrase(back: Route, fresh: Route): String =
        "Vous avez quitté l'itinéraire. Nouvel itinéraire calculé. " +
            "Option 1, revenir à l'itinéraire : ${Format.durationSpoken(back.durationMillis)}. " +
            "Option 2, nouvel itinéraire : ${Format.durationSpoken(fresh.durationMillis)}. " +
            "Sans réponse, je prendrai le plus rapide."

    /** Choix de l'utilisateur (0 = revenir à l'itinéraire, 1 = nouvel itinéraire). */
    fun chooseOffRoute(i: Int, auto: Boolean = false) {
        val c = _state.value.offRoute ?: return
        val eng = engine ?: return
        offRouteJob?.cancel(); offRouteJob = null
        val chosen = if (i == 0) c.back else c.fresh
        _state.update { it.copy(offRoute = null) }
        g.voice.speak(when {
            c.reorient && i == 1 -> if (auto) "Je continue dans votre direction." else "D'accord, on continue dans votre direction."
            c.reorient -> "Retour à l'itinéraire prévu."
            auto && i == 0 -> "Choix automatique : retour à l'itinéraire."
            auto -> "Choix automatique : nouvel itinéraire."
            i == 0 -> "Retour à l'itinéraire."
            else -> "Nouvel itinéraire."
        }, urgent = true)
        // Direction du conducteur confirmée : les recalculs suivants (10 min) gardent sa direction, sans redemander
        if (c.reorient) followMyWayUntil = if (i == 1) System.currentTimeMillis() + 10 * 60_000L else 0L
        if (c.reorient && i == 0) rerouteTimes.clear()
        // Recalcul depuis la position actuelle (quelques secondes ont pu passer), sinon la solution déjà calculée
        val from = _state.value.location
        val dest = _state.value.selected?.location
        viewModelScope.launch {
            val fresh = if (from != null && dest != null && !c.test && System.currentTimeMillis() - c.shownAt > 3_000) withContext(Dispatchers.Default) {
                val (b, f) = offRouteOptions(from, dest, eng.route, eng.alongMeters, _state.value.mode, currentHeading(), onward = c.reorient)
                if (i == 0) b else f
            } else null
            if (engine === eng && _state.value.screen == Screen.NAVIGATION) applyRoute(eng, fresh ?: chosen)
        }
    }

    /** L'utilisateur est revenu sur l'itinéraire avant de choisir : on retire la question. */
    private fun checkBackOnRoute(eng: NavigationEngine) {
        val c = _state.value.offRoute ?: return
        if (c.test) return
        backOnRouteFixes = if (eng.isOffRoute) 0 else backOnRouteFixes + 1
        if (backOnRouteFixes >= 5) {
            offRouteJob?.cancel(); offRouteJob = null
            _state.update { it.copy(offRoute = null) }
            g.voice.speak("Vous êtes de nouveau sur l'itinéraire.", urgent = false)
        }
    }

    private fun applyRoute(eng: NavigationEngine, r0: Route) {
        // Nouvel itinéraire en route : seuls les arrêts pas encore faits gardent leur durée
        val keep = remainingStops(eng.route, eng.alongMeters).map { it.location }.toSet()
        val r = withPauses(r0) { it in keep }
        eng.replaceRoute(r)
        _state.update { it.copy(routes = it.routes + (it.mode to r), rerouting = false,
            sim = if (it.simulating) it.sim.copy(along = 0.0) else it.sim) }
        computeInfo(it = _state.value.mode, route = r) { info -> if (engine === eng) eng.cameras = info.cameras }
    }

    /** Simulation : montrer le choix proposé en cas d'erreur de route (sans quitter réellement l'itinéraire). */
    fun simTestOffRoute() {
        val pos = _state.value.location ?: return
        reroute(pos, test = true)
    }

    // ---------- Recherche ----------

    fun openSearch() = _state.update { it.copy(screen = Screen.SEARCH, onlineResults = emptyList(), onlineMessage = null) }

    fun onQueryChange(q: String) {
        _state.update { it.copy(query = q, nearbyCategory = null, onlineResults = emptyList(), onlineMessage = null) }
        queryFlow.value = q
    }

    private suspend fun runSearch(q: String) {
        if (fr.navgps.app.search.AddressQuery.isBlankQuery(q)) { _state.update { it.copy(results = emptyList()) }; return }
        val near = _state.value.location
        val signal = android.os.CancellationSignal()
        val res = kotlinx.coroutines.coroutineScope {
            val watcher = launch { try { kotlinx.coroutines.awaitCancellation() } finally { signal.cancel() } }
            try { withContext(Dispatchers.IO) { g.search.search(q, near, signal = signal) } } finally { watcher.cancel() }
        }
        if (_state.value.query == q) _state.update { it.copy(results = res) }
    }

    /**
     * Recherche en ligne, seulement sur demande : n'envoie que le texte tapé (ni position, ni identifiant).
     * OpenStreetMap d'abord, puis la Base Adresse Nationale.
     */
    fun searchOnline() {
        val q = _state.value.query
        val text = fr.navgps.app.search.AddressQuery.decode(q)?.let { listOf(it.street, it.city, it.country).filter { s -> s.isNotBlank() }.joinToString(", ") } ?: q
        if (text.isBlank() || _state.value.onlineSearching) return
        _state.update { it.copy(onlineSearching = true, onlineMessage = null, onlineResults = emptyList()) }
        val near = _state.value.location
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { g.onlineSearch.search(text, near) }
            if (_state.value.query != q) { _state.update { it.copy(onlineSearching = false) }; return@launch }
            _state.update { it.copy(onlineSearching = false, onlineResults = r.places,
                onlineMessage = when {
                    r.places.isNotEmpty() -> "Résultats en ligne : ${r.source}"
                    r.error != null -> "Recherche en ligne impossible (pas de réseau ?). ${r.error}"
                    else -> "Rien trouvé en ligne non plus. Essayez une autre orthographe ou ajoutez la ville."
                }) }
        }
    }

    fun searchNearby(cat: PoiCategory) {
        val center = _state.value.location ?: return
        _state.update { it.copy(screen = Screen.SEARCH, nearbyCategory = cat, query = "") }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { g.search.nearby(cat, center) }
            _state.update { it.copy(results = res) }
        }
    }

    fun selectPlace(p: Place) {
        if (_state.value.pickingOrigin) { setOrigin(p); return }
        if (_state.value.pickingStop) { addStopPlace(p); return }
        routeGen++
        g.places.addHistory(p)
        // Nouvelle destination après un trajet : le départ de l'ancien trajet est oublié (retour à « Ma position »).
        // Un départ choisi juste avant (« Partir d'ici ») est gardé.
        _state.update { it.copy(screen = Screen.PLACE, selected = p, selectedAddress = null, routes = emptyMap(), routeError = null, placeWarning = null, stops = emptyList(), stopExtras = emptyMap(), stopsAsked = false, favoriteId = null, parkingOptions = emptyList(), parkingFor = null, parkingLoading = false, parkingAsk = null, parkingAsked = false, parking = null, finalDestination = null, poiPrices = emptyMap(),
            origin = if (it.hasTrip) null else it.origin, originWarning = if (it.hasTrip) null else it.originWarning,
            carOptions = emptyList(), optionInfos = emptyList(), routeInfos = emptyMap(), previewCollapsed = false) }
        checkCoverage(p, origin = false)
    }

    /** Vérifie qu'une carte installée couvre le lieu ; sinon, avertissement avec la carte à télécharger. */
    private fun checkCoverage(p: Place, origin: Boolean) {
        if (!origin) viewModelScope.launch(Dispatchers.IO) {
            val addr = runCatching { fullAddress(p) }.getOrNull()
            _state.update { if (it.selected?.location == p.location) it.copy(selectedAddress = addr) else it }
        }
        viewModelScope.launch(Dispatchers.Default) {
            val msg = runCatching { g.coverage.missingMessage(p.location, if (origin) "Le départ" else "Ce lieu") }.getOrNull()
            _state.update {
                when {
                    origin && it.origin?.location == p.location -> it.copy(originWarning = msg)
                    !origin && it.selected?.location == p.location -> it.copy(placeWarning = msg)
                    else -> it
                }
            }
        }
    }

    // ---------- Historique et favoris ----------

    fun matchHistory(q: String) = g.places.matchHistory(fr.navgps.app.search.AddressQuery.decode(q)?.let { "${it.street} ${it.city}".trim() } ?: q)
    fun removeHistory(s: fr.navgps.app.data.SavedPlace) = g.places.removeHistory(s)
    fun pickHistory(s: fr.navgps.app.data.SavedPlace) = selectPlace(s.toPlace(_state.value.location))

    fun openFavorite(f: fr.navgps.app.data.Favorite) {
        val here = _state.value.location
        val dest = f.place.toPlace(here)
        if (_state.value.pickingOrigin) { setOrigin(dest); return }
        if (_state.value.pickingStop) { addStopPlace(dest); return }
        if (!f.fullTrip) { selectPlace(dest); return }
        val cachedTrip = fr.navgps.app.data.TripCache.load(getApplication<android.app.Application>().filesDir, f.id)
        // Trajet enregistré depuis « Ma position » (versions précédentes) : le départ est celui du calcul mémorisé,
        // sinon un trajet Albi → Ramonville rouvert à Ramonville partirait… de Ramonville.
        val origin = f.origin?.toPlace(here) ?: cachedTrip?.start?.let { st ->
            startPlace(st).also { p -> runCatching { g.places.updateFavorite(f.copy(origin = fr.navgps.app.data.SavedPlace.of(p))) } }
        }
        val stops = f.stops.map { it.toPlace(here) }
        val extras = f.stopExtras.associate { LatLon(it.lat, it.lon) to StopExtra(it.pauseMinutes, it.purpose, it.place) }
        _state.update { it.copy(origin = origin, selected = dest, selectedAddress = null, mode = f.travelMode ?: it.mode, query = "", results = emptyList(),
            nearbyCategory = null, routes = emptyMap(), placeWarning = null, originWarning = null,
            stops = stops, stopExtras = extras, stopsAsked = extras.isNotEmpty(), favoriteId = f.id, parkingOptions = emptyList(), parkingFor = null, parkingLoading = false, parkingAsk = null, parkingAsked = false, parking = null, finalDestination = null, poiPrices = emptyMap()) }
        checkCoverage(dest, origin = false)
        origin?.let { checkCoverage(it, origin = true) }
        // Itinéraires mémorisés avec le favori : rien à recalculer si l'on part du même endroit
        val start = origin?.location ?: currentPosition()
        val cached = cachedTrip
        if (cached != null && start != null && Geo.distance(cached.start, start) < 500) {
            val modes = cached.routes.mapNotNull { (k, r) -> runCatching { TravelMode.valueOf(k) }.getOrNull()?.let { it to r } }.toMap()
            val infos = cached.routeInfos.mapNotNull { (k, r) -> runCatching { TravelMode.valueOf(k) }.getOrNull()?.let { it to r } }.toMap()
            // La voiture de l'itinéraire principal doit être la même instance que l'option choisie (comparaison par identité)
            val car = modes[TravelMode.CAR]
            val opts = cached.carOptions.map { o -> if (car != null && o.points == car.points && o.label == car.label) car else o }
            _state.update { it.copy(screen = Screen.ROUTE_PREVIEW, routing = false, routeError = null, previewCollapsed = false,
                mode = f.travelMode?.takeIf { m -> m in modes } ?: modes.keys.firstOrNull() ?: it.mode,
                routes = modes, routeInfos = infos, carOptions = opts, optionInfos = cached.optionInfos, loadingOptions = false,
                routeStart = cached.start, routingNote = null) }
            if (modes.containsKey(TravelMode.CAR)) loadFuelQuote(start)
            return
        }
        computeRoutes(keepMode = f.travelMode != null)
    }

    /** Mémorise les itinéraires du trajet favori affiché (appelé quand un calcul ou des infos arrivent). */
    private fun persistFavoriteTrip(idOverride: String? = null) {
        val s = _state.value
        val id = idOverride ?: s.favoriteId ?: return
        val start = s.routeStart ?: return
        if (s.routes.isEmpty() || s.routing) return
        val trip = fr.navgps.app.data.CachedTrip(start = start,
            routes = s.routes.mapKeys { it.key.name }, routeInfos = s.routeInfos.mapKeys { it.key.name },
            carOptions = s.carOptions, optionInfos = s.optionInfos)
        val dir = getApplication<android.app.Application>().filesDir
        viewModelScope.launch(Dispatchers.IO) { fr.navgps.app.data.TripCache.save(dir, id, trip) }
    }

    fun saveFavorite(label: String, category: String, fullTrip: Boolean) {
        val s = _state.value
        val p = s.selected ?: return
        // Trajet complet : le départ est toujours enregistré, même « Ma position » (le lieu où l'on était)
        val from = if (!fullTrip) null else s.origin ?: (s.routeStart ?: currentPosition())?.let { startPlace(it) }
        val fav = fr.navgps.app.data.Favorite(
            category = category, place = fr.navgps.app.data.SavedPlace.of(p), fullTrip = fullTrip,
            origin = from?.let { fr.navgps.app.data.SavedPlace.of(it) },
            mode = if (fullTrip) s.mode.name else null, label = label,
            stops = if (fullTrip) s.stops.map { fr.navgps.app.data.SavedPlace.of(it) } else emptyList(),
            stopExtras = if (fullTrip) s.stopExtras.map { (k, v) -> fr.navgps.app.data.SavedStopExtra(k.lat, k.lon, v.pauseMinutes, v.purpose, v.place) } else emptyList(),
        )
        g.places.addFavorite(fav)
        if (fullTrip) { _state.update { it.copy(favoriteId = fav.id) }; persistFavoriteTrip(fav.id) }
    }

    /** Départ nommé d'après l'adresse (ou la localité) la plus proche. */
    private fun startPlace(p: LatLon): Place {
        val addr = runCatching { g.search.nearestAddress(p, 120.0) }.getOrNull()
        val city = runCatching { g.search.nearestCity(p) }.getOrNull()
        return Place(name = addr?.substringBefore(", ") ?: city ?: "Point de départ",
            detail = addr?.substringAfter(", ", "") ?: city.orEmpty(),
            kind = if (addr != null) fr.navgps.app.search.PlaceKind.ADDRESS else fr.navgps.app.search.PlaceKind.CITY,
            category = null, location = p)
    }

    fun isFavorite(p: Place) = g.places.isFavorite(p)

    val placesActions = PlacesActions(
        addCategory = g.places::addCategory,
        renameCategory = g.places::renameCategory,
        deleteCategory = g.places::deleteCategory,
        moveCategory = g.places::moveCategory,
        renameFavorite = { f, n -> g.places.updateFavorite(f.copy(label = n)) },
        moveFavorite = { f, c -> g.places.updateFavorite(f.copy(category = c)) },
        removeFavorite = { f -> g.places.removeFavorite(f.id) },
        clearHistory = g.places::clearHistory,
    )

    // ---------- Départ ----------

    /** Ouvre la recherche pour choisir le point de départ. */
    fun pickOrigin() = _state.update { it.copy(screen = Screen.SEARCH, pickingOrigin = true, query = "", results = emptyList(), nearbyCategory = null) }

    /** Définit le départ (null = ma position) puis recalcule l'itinéraire si une destination est choisie. */
    fun setOrigin(p: Place?) {
        if (p != null) { g.places.addHistory(p); checkCoverage(p, origin = true) }
        _state.update { it.copy(origin = p, favoriteId = null, originWarning = null, pickingOrigin = false, query = "", results = emptyList(), nearbyCategory = null,
            screen = if (it.selected != null) Screen.PLACE else Screen.BROWSE) }
        if (_state.value.selected != null) computeRoutes(keepMode = true)
    }

    // ---------- Carnet de route (PDF) ----------

    fun exportRoadbook() {
        val s = _state.value
        val route = s.route ?: return
        val set = settings.value
        _state.update { it.copy(exporting = true, exported = null, exportError = null) }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    // Départ et destination avec leurs adresses (en tête du carnet)
                    val startPt = s.routeStart ?: s.origin?.location ?: s.location
                    val startAddr = startPt?.let { runCatching { g.search.nearestAddress(it, 150.0) }.getOrNull() }
                    val startCity = startPt?.let { runCatching { g.search.nearestCity(it) }.getOrNull() }
                    val here = s.origin?.name ?: startCity ?: "Ma position"
                    val fromAddress = s.origin?.let { o -> fr.navgps.app.search.Addresses.full(o, null,
                            if (o.kind == PlaceKind.POI) runCatching { g.search.nearestAddress(o.location, 120.0) }.getOrNull() else null) }
                        ?: listOfNotNull("Ma position", startAddr ?: startCity).joinToString(" : ")
                    val dest = s.finalDestination ?: s.selected
                    val to = dest?.name ?: "Destination"
                    val toAddress = dest?.let { d -> fr.navgps.app.search.Addresses.full(d, null,
                        if (d.kind == PlaceKind.POI || d.kind == PlaceKind.CITY) runCatching { g.search.nearestAddress(d.location, 120.0) }.getOrNull() else null) } ?: to
                    val info = s.routeInfos[route.mode]
                    val rb = fr.navgps.app.roadbook.RoadbookBuilder.build(
                        route, info, here, to,
                        nearby = nearbyAccess(route, info),
                        stops = s.stops.map { p -> val x = s.stopExtras[p.location]
                            fr.navgps.app.roadbook.RoadbookStop(p.name, p.location, p.kind == PlaceKind.CITY, x?.pauseMinutes ?: 0, x?.purpose.orEmpty(), x?.place ?: p.detail) },
                        tollRate = set.tollRatePerKm.toDouble(), dangerZones = set.dangerZones,
                        fuel = fuelSummary(route, set.vehicle, s.fuelQuote),
                        fromAddress = fromAddress, toAddress = toAddress,
                        parking = s.parking, parkingOptions = s.parkingOptions,
                    ).let { rb0 ->
                        val w = s.weather
                        val withWeather = if (!set.weatherOn) rb0 else rb0.copy(
                            weatherSummary = if (w == null) listOf(s.weatherError ?: "Prévisions météo indisponibles (Internet nécessaire).")
                                else listOfNotNull(w.summary + ".",
                                    if (w.minTemp != null && w.maxTemp != null) "Températures prévues : %.0f à %.0f °C. Prévisions Open-Meteo à l'heure de passage, établies à %s."
                                        .format(java.util.Locale.FRANCE, w.minTemp, w.maxTemp, clockShort(w.fetchedAt)) else null),
                            weatherZones = w?.zones.orEmpty().map { z ->
                                "${z.kind.label} — km %.0f à %.0f, vers %s".format(java.util.Locale.FRANCE, z.startMeters / 1000, z.endMeters / 1000, clockShort(z.passAt)) +
                                    (if (z.detail.isNotBlank()) " · ${z.detail}" else "")
                            })
                        if (set.trafficOn && set.roadworksOn && set.tomtomKey.isNotBlank() && route.mode == TravelMode.CAR && s.roadworksRoute === route)
                            withWeather.copy(roadworks = s.roadworks.filter { it.alongMeters != null }.map { rw ->
                                "km %.0f : %s".format(java.util.Locale.FRANCE, rw.alongMeters!! / 1000, rw.description) + (if (rw.road.isNotBlank()) " (${rw.road})" else "")
                            })
                        else withWeather
                    }
                    val bytes = fr.navgps.app.roadbook.RoadbookPdf.render(rb)
                    val name = fr.navgps.app.roadbook.RoadbookExport.fileName(here, to, "pdf")
                    fr.navgps.app.roadbook.RoadbookExport.save(getApplication(), bytes, name, fr.navgps.app.roadbook.RoadbookExport.PDF)
                }
            }
            res.exceptionOrNull()?.let { fr.navgps.app.CrashReporter.recordNonFatal(getApplication(), it) }
            _state.update { it.copy(exporting = false, exported = res.getOrNull(),
                exportError = res.exceptionOrNull()?.let { e -> "Le carnet de route n'a pas pu être créé : ${e.message ?: e.javaClass.simpleName}" }) }
        }
    }

    fun dismissExport() = _state.update { it.copy(exported = null, exportError = null) }

    // ---------- Étapes ----------

    /** Ouvre la recherche pour ajouter une étape (ville seule = passer par la ville, adresse = s'y arrêter). */
    fun addStop() = _state.update { it.copy(screen = Screen.SEARCH, pickingStop = true, query = "", results = emptyList(), nearbyCategory = null) }

    private fun addStopPlace(p: Place) {
        g.places.addHistory(p)
        _state.update { it.copy(stops = it.stops + p, favoriteId = null, pickingStop = false, query = "", results = emptyList(), nearbyCategory = null, screen = Screen.PLACE) }
        checkCoverage(p, origin = false)
        computeRoutes(keepMode = true)
    }

    fun removeStop(i: Int) {
        _state.update { it.copy(stops = it.stops.filterIndexed { k, _ -> k != i }, favoriteId = null, stopExtras = it.stopExtras - (it.stops.getOrNull(i)?.location ?: LatLon(0.0, 0.0))) }
        computeRoutes(keepMode = true)
    }

    /** Monter une étape d'un cran (réordonner). */
    fun moveStopUp(i: Int) {
        if (i <= 0) return
        _state.update { s -> s.copy(favoriteId = null, stops = s.stops.toMutableList().also { l -> val x = l.removeAt(i); l.add(i - 1, x) }) }
        computeRoutes(keepMode = true)
    }

    private fun waypoints(stops: List<Place>) = stops.map { p ->
        val city = p.kind == PlaceKind.CITY
        fr.navgps.app.routing.Waypoint(p.name, p.location, cityOnly = city,
            radiusMeters = if (city) fr.navgps.app.routing.Waypoint.radiusFor(p.detail) else 0.0)
    }

    /** Étapes pas encore passées (projetées plus loin que [along] sur l'itinéraire en cours). */
    /**
     * Ajoute à un itinéraire voiture la durée des arrêts prévus (plein, recharge, pause) qu'il dessert,
     * placés à leur distance depuis le départ : infos du trajet, carnet de route et heure d'arrivée en tiennent compte.
     */
    private fun withPauses(r: Route, keep: (LatLon) -> Boolean = { true }): Route {
        if (r.mode != TravelMode.CAR) return r
        val drive = r.driveMillis
        val pauses = _state.value.stopExtras.filter { (loc, x) -> x.pauseMinutes > 0 && keep(loc) }.mapNotNull { (loc, x) ->
            val pr = Geo.project(loc, r.points, r.cumulative) ?: return@mapNotNull null
            if (pr.offsetMeters > 5_000) null else fr.navgps.app.routing.RoutePause(pr.alongMeters, x.pauseMinutes * 60_000L, x.purpose)
        }.sortedBy { it.atMeters }
        if (pauses.isEmpty() && r.pauses.isEmpty()) return r
        return r.copy(durationMillis = drive + pauses.sumOf { it.millis }, pauses = pauses)
    }

    private fun remainingStops(route: Route, along: Double): List<fr.navgps.app.routing.Waypoint> =
        waypoints(_state.value.stops).filter { w ->
            val pr = Geo.project(w.location, route.points, route.cumulative)
            pr == null || pr.alongMeters > along + 50
        }

    /** « Partir d'ici » depuis la fiche d'un lieu. */
    fun useSelectedAsOrigin() {
        val p = _state.value.selected ?: return
        _state.update { it.copy(origin = p, selected = null, screen = Screen.BROWSE, routes = emptyMap(), originWarning = it.placeWarning, placeWarning = null) }
    }

    /** Toucher la carte : pendant l'aperçu d'un trajet, on replie seulement le panneau (le trajet est gardé). */
    fun onMapPick(name: String, p: LatLon) {
        when (_state.value.screen) {
            Screen.ROUTE_PREVIEW -> _state.update { it.copy(previewCollapsed = true) }
            Screen.NAVIGATION -> Unit
            else -> selectPoint(name, p)
        }
    }

    fun setPreviewCollapsed(c: Boolean) = _state.update { it.copy(previewCollapsed = c) }

    /** Rouvre le panneau « Démarrer » du trajet gardé en mémoire. */
    fun resumeTrip() = _state.update { if (it.hasTrip) it.copy(screen = Screen.ROUTE_PREVIEW, previewCollapsed = false) else it }

    fun selectPoint(name: String, p: LatLon) = selectPlace(
        Place(name, "%.5f, %.5f".format(java.util.Locale.FRANCE, p.lat, p.lon), PlaceKind.POI, null, p,
            _state.value.location?.let { Geo.distance(it, p) })
    )

    fun back() {
        when (_state.value.screen) {
            Screen.SEARCH -> _state.update {
                if (it.pickingStop) it.copy(pickingStop = false, query = "", results = emptyList(), nearbyCategory = null,
                    screen = if (it.routes.isNotEmpty()) Screen.ROUTE_PREVIEW else if (it.selected != null) Screen.PLACE else Screen.BROWSE)
                else if (it.pickingOrigin) it.copy(pickingOrigin = false, query = "", results = emptyList(), nearbyCategory = null,
                    screen = if (it.routes.isNotEmpty()) Screen.ROUTE_PREVIEW else if (it.selected != null) Screen.PLACE else Screen.BROWSE)
                else it.copy(screen = Screen.BROWSE, query = "", results = emptyList(), nearbyCategory = null)
            }
            Screen.PLACE -> _state.update { it.copy(screen = if (it.results.isNotEmpty()) Screen.SEARCH else Screen.BROWSE, selected = null) }
            // Retour : replier le panneau, puis revenir à la carte en gardant le trajet (bouton « Reprendre »)
            Screen.ROUTE_PREVIEW -> _state.update { if (!it.previewCollapsed) it.copy(previewCollapsed = true) else it.copy(screen = Screen.BROWSE, previewCollapsed = false) }
            Screen.NAVIGATION -> stopNavigation()
            Screen.BROWSE -> Unit
        }
    }

    // ---------- Itinéraire ----------

    fun computeRoutes() = computeRoutes(keepMode = false)

    fun computeRoutes(keepMode: Boolean) {
        // « Ma position » : la position GPS du moment, jamais un ancien départ ni la voiture d'une simulation
        val from = _state.value.origin?.location ?: currentPosition()
        val to = _state.value.selected?.location ?: return
        if (from == null) {
            _state.update { it.copy(routeError = "Position GPS inconnue. Activez la localisation, ou choisissez un point de départ.") }
            return
        }
        val several = runCatching { g.router.needsSeveralMaps(from, to) }.getOrDefault(false)
        _state.update { it.copy(routeStart = from) }
        _state.update { it.copy(screen = Screen.ROUTE_PREVIEW, routing = true, routeError = null, previewCollapsed = false, mode = if (keepMode) it.mode else settings.value.defaultMode,
            routingNote = if (several) "Trajet sur plusieurs cartes : le calcul peut prendre jusqu'à une minute (plus long la toute première fois)." else null) }
        val stopsW = waypoints(_state.value.stops)
        viewModelScope.launch {
            val main = settings.value.mainRoads
            // Le mode affiché d'abord (le moteur de routage ne fait qu'un calcul à la fois) : son itinéraire et ses
            // infos arrivent sans attendre ceux des autres modes, calculés ensuite en arrière-plan.
            val first0 = _state.value.mode
            fun job(m: TravelMode) = viewModelScope.async(Dispatchers.Default) {
                runCatching { if (stopsW.isEmpty()) g.router.route(from, to, m, mainRoads = main) else g.router.routeWithStops(from, to, stopsW, m, main) }
                    .getOrElse { RouteResult.Failure(it.message ?: "Erreur de calcul") }
            }
            suspend fun await(d: kotlinx.coroutines.Deferred<RouteResult>) = kotlinx.coroutines.withTimeoutOrNull(ROUTE_TIMEOUT_MS) { d.await() }
                ?: RouteResult.Failure("Le calcul de l'itinéraire a pris trop de temps (plus d'une minute). Réessayez.")
            val mainRes = await(job(first0))
            val others = TravelMode.entries.filter { it != first0 }
            val results = mapOf(first0 to mainRes)
            // Arrêts prévus (plein, recharge, pause) : leur durée s'ajoute au trajet en voiture
            val ok = results.mapNotNull { (m, r) -> (r as? RouteResult.Success)?.let { m to withPauses(it.route) } }.toMap()
            var err = (mainRes as? RouteResult.Failure)?.message
            if (ok.isEmpty() && err?.contains("trop de temps") != true) withContext(Dispatchers.Default) { crossRegionMessage(from, to) }?.let { err = it }
            _state.update { it.copy(routes = ok, routing = false, routeError = if (ok.isEmpty()) err ?: "Itinéraire introuvable" else null,
                routeInfos = emptyMap(), modesLoading = others.toSet(),
                carOptions = emptyList(), optionInfos = emptyList(), loadingOptions = ok.containsKey(TravelMode.CAR)) }
            // Les autres modes, sans bloquer la suite
            val gen = ++routeGen
            viewModelScope.launch {
                for (m in others) {
                    val r = await(job(m))
                    // Pas pendant le guidage : le téléphone garde toute sa puissance pour suivre la voiture
                    if (gen != routeGen || _state.value.screen != Screen.ROUTE_PREVIEW) {
                        if (gen == routeGen) _state.update { s -> s.copy(modesLoading = emptySet()) }
                        return@launch
                    }
                    val route = (r as? RouteResult.Success)?.route?.let { withPauses(it) }
                    _state.update { s -> s.copy(routes = if (route != null) s.routes + (m to route) else s.routes, modesLoading = s.modesLoading - m) }
                    if (route != null) {
                        computeInfo(m, route)
                        if (m == TravelMode.CAR && first0 != TravelMode.CAR) loadFuelQuote(from)
                    }
                }
            }
            ok.forEach { (m, r) -> computeInfo(m, r) }
            if (ok.containsKey(TravelMode.CAR)) loadFuelQuote(from)
            if (first0 == TravelMode.CAR || ok.containsKey(TravelMode.CAR)) loadParkings()
            // Départ demandé avec des arrêts : on part dès que l'itinéraire qui les dessert est prêt
            _state.value.pendingStart?.let { sim ->
                _state.update { it.copy(pendingStart = null) }
                if (ok.containsKey(TravelMode.CAR)) { _state.update { it.copy(mode = TravelMode.CAR) }; requestStart(sim); return@launch }
            }
            val first = ok[TravelMode.CAR] ?: return@launch
            // Puis, sans faire attendre, les autres itinéraires voiture à proposer (comme Maps)
            val optsJob = viewModelScope.async(Dispatchers.Default) {
                if (stopsW.isNotEmpty()) runCatching { stopOptions(from, to, stopsW, first, main) }.getOrNull()
                else runCatching { g.router.routeOptions(from, to, TravelMode.CAR, first.regionId, mainRoads = main, alternatives = 2) }.getOrNull()
            }
            val opts = kotlinx.coroutines.withTimeoutOrNull(ROUTE_TIMEOUT_MS) { optsJob.await() }
            val list = opts?.routes.orEmpty().map { withPauses(it) }
            if (_state.value.routes[TravelMode.CAR] !== first || _state.value.screen != Screen.ROUTE_PREVIEW) {
                _state.update { it.copy(loadingOptions = false) }
                return@launch
            }
            // Le premier proposé est le même que celui déjà affiché : on garde ce dernier (et ses infos)
            val merged = if (list.isEmpty()) listOf(first) else listOf(first.copy(label = list.first().label)) + list.drop(1)
            _state.update { s ->
                val infos = merged.map { r -> if (r === merged.first()) s.routeInfos[TravelMode.CAR] else null }
                s.copy(carOptions = if (merged.size > 1) merged else emptyList(), optionInfos = infos, loadingOptions = false,
                    routes = if (merged.size > 1) s.routes + (TravelMode.CAR to merged.first()) else s.routes)
            }
            // Le premier est l'itinéraire déjà affiché : ses infos sont déjà là ou en cours de calcul
            if (merged.size > 1) merged.forEachIndexed { i, r -> if (i > 0 || !sameTrack(r, first)) computeOptionInfo(i, r) }
        }
    }

    /** Avec des étapes : le plus rapide et la variante par les grands axes (ou l'inverse), si elle diffère. */
    private fun stopOptions(from: LatLon, to: LatLon, stops: List<fr.navgps.app.routing.Waypoint>, first: Route, main: Boolean): fr.navgps.app.routing.RouteOptions {
        val other = (g.router.routeWithStops(from, to, stops, TravelMode.CAR, !main) as? RouteResult.Success)?.route
        val a = first.copy(label = if (main) "Grands axes" else "Le plus rapide")
        val differs = other != null && (kotlin.math.abs(other.durationMillis - first.driveMillis) > 60_000 ||
            kotlin.math.abs(other.distanceMeters - first.distanceMeters) > 1_000)
        return fr.navgps.app.routing.RouteOptions(if (differs) listOf(a, other!!.copy(label = if (main) "Le plus rapide" else "Grands axes")) else listOf(a), null)
    }

    /** Prix du carburant de « Ma voiture » autour du départ (téléchargé si besoin, sinon dernier prix connu). */
    private fun loadFuelQuote(from: LatLon) {
        val key = settings.value.vehicle?.energy?.priceKey ?: return
        viewModelScope.launch {
            val q = withContext(Dispatchers.IO) { runCatching { g.fuelPrices.quote(from, key) }.getOrNull() }
            _state.update { it.copy(fuelQuote = q) }
        }
    }

    /** Choix d'un des itinéraires voiture proposés. */
    fun selectOption(i: Int) {
        _state.update { s ->
            val r = s.carOptions.getOrNull(i) ?: return@update s
            val info = s.optionInfos.getOrNull(i)
            s.copy(routes = s.routes + (TravelMode.CAR to r), mode = TravelMode.CAR,
                routeInfos = if (info != null) s.routeInfos + (TravelMode.CAR to info) else s.routeInfos - TravelMode.CAR)
        }
    }

    /** Numéro du dernier calcul d'itinéraire : un calcul en arrière-plan d'un trajet abandonné s'arrête. */
    private var routeGen = 0

    /** Même tracé (une copie avec un autre nom de variante, ou avec les arrêts ajoutés, garde la liste de points). */
    private fun sameTrack(a: Route, b: Route) = a === b || (a.points === b.points && a.mode == b.mode)

    private fun computeOptionInfo(i: Int, route: Route) {
        viewModelScope.launch {
            val info = withContext(Dispatchers.IO) { runCatching { infoFor(route) }.getOrNull() } ?: return@launch
            _state.update { s ->
                if (s.carOptions.getOrNull(i)?.let { sameTrack(it, route) } != true) return@update s
                val infos = s.optionInfos.toMutableList().also { it[i] = info }
                s.copy(optionInfos = infos,
                    routeInfos = if (s.routes[TravelMode.CAR]?.let { sameTrack(it, route) } == true) s.routeInfos + (TravelMode.CAR to info) else s.routeInfos)
            }
            persistFavoriteTrip()
        }
    }

    /**
     * Stations GPL et bornes hors itinéraire : trajet calculé depuis un point de l'itinéraire situé 3 km avant
     * l'endroit le plus proche, pour donner au carnet de route le chemin exact (sortie à prendre, rues…).
     */
    private fun nearbyAccess(route: Route, info: fr.navgps.app.routing.RouteInfo?): List<fr.navgps.app.roadbook.NearbyAccess> {
        if (info == null) return emptyList()
        val all = (info.nearbyLpg + info.nearbyCharging).distinctBy { "%.5f,%.5f".format(java.util.Locale.ROOT, it.location.lat, it.location.lon) }
        return all.map { poi ->
            val start = (poi.atMeters - 3_000).coerceAtLeast(0.0)
            val from = fr.navgps.app.core.Geo.pointAt(route.points, route.cumulative, start)
            val path = runCatching { g.router.route(from, poi.location, TravelMode.CAR, route.regionId.takeUnless { it.startsWith("multi:") }) }
                .getOrNull()?.let { (it as? fr.navgps.app.routing.RouteResult.Success)?.route }
                ?.takeIf { it.distanceMeters < 40_000 }
            fr.navgps.app.roadbook.NearbyAccess(poi, path, start)
        }
    }

    private fun infoFor(route: Route): fr.navgps.app.routing.RouteInfo {
        // Trajet sur plusieurs cartes : toutes doivent avoir les données de radars, stations et aires
        val ids = fr.navgps.app.routing.MultiRegionPlanner.regionsOf(route.regionId)
        val regs = ids.map { id -> g.regions.installed.value.firstOrNull { r -> r.info.id == id } }
        val hasPoi = regs.isNotEmpty() && regs.all { reg -> reg != null && fr.navgps.app.routing.JunctionDb.versionOf(reg.junctionsDb) >= 2 }
        val info = fr.navgps.app.routing.RouteInfoCalc.compute(route, g.router.junctionsFor(route.regionId)?.takeIf { hasPoi }, hasPoi,
            cityNear = { p -> g.search.nearestCity(p) })
        // Localité et adresse des stations, aires et bornes (Infos du trajet, choix des arrêts, carnet de route)
        val cache = HashMap<LatLon, fr.navgps.app.routing.RoutePoi>()
        fun placed(p: fr.navgps.app.routing.RoutePoi) = cache.getOrPut(p.location) {
            p.copy(city = p.city.ifBlank { runCatching { g.search.nearestCity(p.location) }.getOrNull().orEmpty() },
                address = p.address.ifBlank { runCatching { g.search.nearestAddress(p.location, 150.0) }.getOrNull().orEmpty() })
        }
        return info.copy(fuel = info.fuel.map(::placed), areas = info.areas.map(::placed), charging = info.charging.map(::placed),
            nearbyLpg = info.nearbyLpg.map(::placed), nearbyCharging = info.nearbyCharging.map(::placed))
    }

    /** Infos du trajet (types de routes, radars, stations, aires), calculées en arrière-plan. */
    private fun computeInfo(it: TravelMode, route: fr.navgps.app.routing.Route, then: (fr.navgps.app.routing.RouteInfo) -> Unit = {}) {
        viewModelScope.launch {
            val info = withContext(Dispatchers.IO) { runCatching { infoFor(route) }.getOrNull() } ?: return@launch
            // L'itinéraire affiché peut être une copie (même tracé, nom de variante ajouté) : les infos valent pour lui
            _state.update { s ->
                val cur = s.routes[it]
                if (cur == null || !sameTrack(cur, route)) return@update s
                s.copy(routeInfos = s.routeInfos + (it to info),
                    optionInfos = if (it == TravelMode.CAR) s.carOptions.mapIndexed { i, o -> if (sameTrack(o, route)) info else s.optionInfos.getOrNull(i) } else s.optionInfos)
            }
            then(info)
            persistFavoriteTrip()
        }
    }

    /**
     * Prix station par station : chaque station ou aire avec carburant du trajet est rapprochée de la station
     * la plus proche du flux officiel. Téléchargement seulement avant le départ (jamais pendant le guidage).
     */
    private var fuelIndexJob: Job? = null

    /**
     * Charge le fichier national des prix (déjà téléchargé : lu sur le téléphone ; sinon ou s'il a plus de 6 h,
     * téléchargé une fois, en arrière-plan, sans gêner le guidage). Rien de personnel n'est envoyé.
     */
    private fun ensureFuelIndex() {
        val cur = _state.value.fuelIndex
        if (cur != null && System.currentTimeMillis() - cur.at < fr.navgps.app.data.FuelPrices.MAX_AGE_MS) return
        if (fuelIndexJob?.isActive == true) return
        fuelIndexJob = viewModelScope.launch {
            // En navigation, nouveau téléchargement seulement s'il n'y a encore aucun fichier
            val allowNetwork = _state.value.screen != Screen.NAVIGATION || cur == null
            val idx = withContext(Dispatchers.IO) { runCatching { g.fuelPrices.nationalIndex(allowNetwork) }.getOrNull() }
            if (idx != null && idx !== _state.value.fuelIndex) _state.update { it.copy(fuelIndex = idx) }
        }
    }

    private fun loadPoiPrices(info: fr.navgps.app.routing.RouteInfo) {
        ensureFuelIndex()
        val key = settings.value.vehicle?.energy?.priceKey ?: return
        val pois = (info.fuel + info.areas).filter { p -> p.kind == "fuel" || 'F' in p.services }
        if (pois.isEmpty()) return
        val allowNetwork = _state.value.screen != Screen.NAVIGATION
        viewModelScope.launch {
            val found = withContext(Dispatchers.IO) {
                runCatching {
                    val idx = g.fuelPrices.nationalIndex(allowNetwork) ?: return@runCatching emptyMap()
                    pois.mapNotNull { p ->
                        idx.priceNear(p.location, key, if (p.kind == "fuel") 300.0 else 600.0)?.let { p.location to it }
                    }.toMap()
                }.getOrDefault(emptyMap())
            }
            if (found.isNotEmpty()) _state.update { it.copy(poiPrices = it.poiPrices + found) }
        }
    }

    private fun summary(arrived: Boolean): TripSummary? {
        val t = trip ?: return null
        val s = _state.value
        val dur = if (s.simulating) s.sim.elapsedMs else System.currentTimeMillis() - s.navStartMs
        return TripSummary(s.selected?.name ?: "", t.simulated, if (s.simulating) s.sim.along else t.distance, dur,
            if (s.simulating) dur else t.moving, t.maxKmh, t.overAlerts, arrived)
    }

    fun dismissSummary() = _state.update { it.copy(tripSummary = null) }

    /** Explication claire quand aucun itinéraire n'est possible avec les cartes installées : cartes à télécharger. */
    private fun crossRegionMessage(from: LatLon, to: LatLon): String? = runCatching {
        val installed = g.regions.installed.value.map { it.info.id }.toSet()
        val missing = fr.navgps.app.routing.MissingMaps.along(from, to, { p -> g.coverage.builtinAt(p).map { it.id } }, installed)
        val names = missing.mapNotNull { id -> g.regions.builtin.firstOrNull { it.id == id }?.name }
        val a = g.coverage.installedAt(from); val b = g.coverage.installedAt(to)
        g.router.lastMultiError?.let { return@runCatching it }
        when {
            names.isNotEmpty() -> MISSING_PREFIX + names.joinToString(", ") +
                ". (Estimation à vol d'oiseau : la route peut aussi passer par une carte voisine.)"
            b == null -> g.coverage.missingMessage(to, "La destination")
            a == null -> g.coverage.missingMessage(from, "Le départ")
            a.info.id != b.info.id && _state.value.mode != TravelMode.CAR -> "${if (_state.value.mode == TravelMode.BIKE) "À vélo" else "À pied"}, le trajet doit rester sur une seule carte."
            a.info.id != b.info.id -> "Aucun passage trouvé entre les cartes « ${a.info.name} » et « ${b.info.name} ». " +
                "La route passe sans doute par une carte voisine qui n'est pas installée."
            else -> null
        }
    }.getOrNull()

    fun setMode(m: TravelMode) = _state.update { it.copy(mode = m) }

    /** Adresse complète d'un lieu : « 2 Rue Hermès, 31520 Ramonville-Saint-Agne, France ». */
    fun fullAddress(p: Place): String {
        val region = runCatching { g.coverage.builtinAt(p.location).firstOrNull() }.getOrNull()
        val country = region?.let { fr.navgps.app.search.SearchRepository.countryOf(it.id) }
        val near = if (p.kind == fr.navgps.app.search.PlaceKind.POI) runCatching { g.search.nearestAddress(p.location, 120.0) }.getOrNull() else null
        return fr.navgps.app.search.Addresses.full(p, country, near)
    }

    /** Destination dite au départ : « 2 rue Hermès à Ramonville-Saint-Agne », « Toulouse ». */
    private fun destinationSpoken(p: fr.navgps.app.search.Place?): String {
        p ?: return ""
        val city = fr.navgps.app.search.Addresses.cityOf(p)
        return if (city != null && !p.name.contains(city, ignoreCase = true)) "${p.name} à $city" else p.name
    }

    /**
     * Bouton Démarrer / Simuler : en voiture, sur un trajet de plus de 30 km avec stations, bornes ou aires,
     * on demande d'abord si l'on veut s'arrêter (une fois par trajet).
     */
    fun requestStart(simulate: Boolean) {
        val s = _state.value
        // D'abord, pour une destination en ville : où se garer ? (une fois par trajet)
        if (s.route?.mode == TravelMode.CAR && !s.parkingAsked && s.selected?.category != fr.navgps.app.search.PoiCategory.PARKING) {
            val target = s.finalDestination ?: s.selected
            val ready = target != null && s.parkingFor == target.location && !s.parkingLoading
            if (!ready || s.parkingOptions.isNotEmpty()) {
                _state.update { it.copy(parkingAsk = simulate) }
                if (!ready && !s.parkingLoading) loadParkings()
                return
            }
        }
        val route = s.route
        val info = route?.let { s.routeInfos[it.mode] }
        // Infos du trajet (stations, aires) pas encore prêtes, par exemple juste après le choix d'un parking qui
        // recalcule l'itinéraire : on les attend (30 s au plus) pour proposer quand même les arrêts.
        if (route != null && route.mode == TravelMode.CAR && route.distanceMeters > 30_000 && info == null && !s.stopsAsked && !waitingInfo) {
            waitingInfo = true
            viewModelScope.launch {
                kotlinx.coroutines.withTimeoutOrNull(30_000) {
                    _state.first { st -> st.screen != Screen.ROUTE_PREVIEW || st.routeInfos[TravelMode.CAR] != null }
                }
                waitingInfo = false
                val st = _state.value
                val cur = st.route
                if (st.screen == Screen.ROUTE_PREVIEW && cur != null) {
                    if (st.routeInfos[cur.mode] != null) requestStart(simulate) else startNavigation(simulate)
                }
            }
            return
        }
        if (waitingInfo) return
        val worth = route != null && route.mode == TravelMode.CAR && route.distanceMeters > 30_000 && info != null && info.hasPoiData &&
            (info.fuel.isNotEmpty() || info.areas.isNotEmpty() || info.chargingOnRoute.isNotEmpty() || info.nearbyCharging.isNotEmpty())
        if (!worth || s.stopsAsked) { startNavigation(simulate); return }
        _state.update { it.copy(stopAsk = simulate) }
    }

    /** Départ en attente des infos du trajet (voir requestStart). */
    private var waitingInfo = false

    /**
     * Parkings les plus proches de la destination (à pied), calculés en arrière-plan dès que l'itinéraire voiture
     * est prêt : proposés au départ, et affichés dans Infos du trajet et le carnet de route.
     */
    private fun loadParkings() {
        val s0 = _state.value
        val target = s0.finalDestination ?: s0.selected ?: return
        if (s0.parkingFor == target.location && (s0.parkingLoading || s0.parkingOptions.isNotEmpty() || s0.parkingAsked)) return
        if (target.category == fr.navgps.app.search.PoiCategory.PARKING) return
        _state.update { it.copy(parkingLoading = true, parkingFor = target.location) }
        viewModelScope.launch {
            val list = withContext(Dispatchers.Default) {
                runCatching {
                    val cands = g.search.nearby(fr.navgps.app.search.PoiCategory.PARKING, target.location, fr.navgps.app.routing.ParkingPicker.RADIUS, 40)
                        .map { fr.navgps.app.routing.ParkingPicker.Candidate(it.name, it.detail, it.location) }
                    fr.navgps.app.routing.ParkingPicker.pick(target.location, cands,
                        address = { c -> runCatching { g.search.nearestAddress(c.location, 120.0) }.getOrNull()
                            ?: c.detail.substringAfter(" · ", c.detail) },
                        walk = { p -> (runCatching { g.router.route(p, target.location, TravelMode.FOOT) }.getOrNull() as? RouteResult.Success)
                            ?.route?.let { it.distanceMeters to it.durationMillis } })
                }.getOrDefault(emptyList())
            }
            if (_state.value.parkingFor != target.location) return@launch
            _state.update { it.copy(parkingOptions = list, parkingLoading = false) }
            // Le départ attendait la liste : rien à proposer, on continue
            _state.value.parkingAsk?.let { sim -> if (list.isEmpty()) { _state.update { it.copy(parkingAsk = null, parkingAsked = true) }; requestStart(sim) } }
        }
    }

    /** « Garder ma destination » : pas de parking, on continue le départ. */
    fun skipParking() {
        val sim = _state.value.parkingAsk ?: false
        _state.update { it.copy(parkingAsk = null, parkingAsked = true) }
        requestStart(sim)
    }

    fun dismissParking() = _state.update { it.copy(parkingAsk = null) }

    /** Parking choisi : il devient la destination (la destination d'origine est gardée pour la fin à pied). */
    fun chooseParking(p: fr.navgps.app.routing.ParkingSpot) {
        val sim = _state.value.parkingAsk ?: false
        _state.update { s ->
            s.copy(finalDestination = s.finalDestination ?: s.selected, parking = p, parkingAsk = null, parkingAsked = true,
                selected = Place(p.name, p.address, PlaceKind.POI, fr.navgps.app.search.PoiCategory.PARKING, p.location),
                favoriteId = null, pendingStart = sim)
        }
        computeRoutes(keepMode = true)
    }

    /** « Pas d'arrêt » : départ immédiat. */
    fun skipStops() {
        val sim = _state.value.stopAsk ?: false
        _state.update { it.copy(stopAsk = null, stopsAsked = true) }
        startNavigation(sim)
    }

    fun dismissStops() = _state.update { it.copy(stopAsk = null) }

    /** Arrêts choisis : ils deviennent des étapes du trajet, qui est recalculé, puis la navigation démarre. */
    fun applyStops(chosen: List<StopChoice>) {
        val sim = _state.value.stopAsk ?: false
        if (chosen.isEmpty()) { skipStops(); return }
        val places = chosen.map { c -> Place(c.poi.name.ifBlank { c.defaultName }, c.poi.place, PlaceKind.POI, null, c.poi.location) }
        _state.update { s ->
            // Ordre du trajet : les étapes déjà choisies gardent leur place, les arrêts sont rangés par distance
            s.copy(favoriteId = null, stops = (s.stops + places).sortedBy { p -> s.route?.let { r -> Geo.project(p.location, r.points, r.cumulative)?.alongMeters } ?: 0.0 },
                stopExtras = s.stopExtras + chosen.associate { it.poi.location to StopExtra(it.pauseMinutes, it.purpose, it.poi.place) },
                stopAsk = null, stopsAsked = true, pendingStart = sim)
        }
        computeRoutes(keepMode = true)
    }

    fun startNavigation(simulate: Boolean = false) {
        val route = _state.value.route ?: return
        if (route.points.size < 2 || route.distanceMeters < 1.0) {
            _state.update { it.copy(routeError = "Le départ et l'arrivée sont au même endroit.") }
            return
        }
        simJob?.cancel(); simJob = null
        engine = NavigationEngine(route, phrases).also {
            // Trajet rejoué : vraies positions GPS, donc détection des erreurs de route et recalculs comme en vrai
            it.simulated = simulate && replayTrack == null
            it.destinationName = destinationSpoken(_state.value.selected)
            applyEngineSettings(it)
            it.cameras = _state.value.routeInfos[route.mode]?.cameras.orEmpty()
        }
        trip = TripTracker(simulate)
        if (!simulate) { trackBuf.clear(); trackReroutes.clear(); plannedAtStart = route; recording = true; lastTrackSave = System.currentTimeMillis() } else recording = false
        weatherAnnounced.clear(); weatherKindAt.clear(); roadworksAnnounced.clear(); weatherChecked = false
        rerouteTimes.clear(); lastReroutePhraseAt = 0L; followMyWayUntil = 0L
        // Trajet guidé à vélo : enregistré pour l'analyse de performance (Mes sorties à vélo)
        if (!simulate && route.mode == TravelMode.BIKE && settings.value.autoRecordBike && fr.navgps.app.ride.RideRecorderService.live.value == null) {
            runCatching { fr.navgps.app.ride.RideRecorderService.start(getApplication(), settings.value.bikeSetup, "Vers ${_state.value.selected?.name.orEmpty()}") }
                .onSuccess { autoRide = true }
        }
        val avg = (route.distanceMeters / (route.driveMillis / 1000.0).coerceAtLeast(1.0)).coerceIn(1.0, 45.0)
        _state.update { it.copy(screen = Screen.NAVIGATION, simulating = simulate, arrived = false, nav = null, following = true, speedKmh = 0,
            tripSummary = null, offRoute = null, rerouting = false,
            sim = it.sim.copy(paused = false, along = 0.0, avgSpeedMps = avg, factor = settings.value.simFactor.coerceIn(1f, 20f)), navStartMs = System.currentTimeMillis()) }
        if (!simulate) startGpsWatch()
        // Guidage réel : service au premier plan (notification), le GPS continue écran éteint ou sur l'écran de la voiture
        if (!simulate) fr.navgps.app.navigation.NavigationService.start(getApplication(), _state.value.selected?.name.orEmpty())
        if (simulate) { if (replayTrack != null) startReplay() else startSimulation() }
        else if (route.mode == TravelMode.CAR && settings.value.tomtomKey.isNotBlank()) {
            // État de la circulation au départ, puis toutes les 5 minutes tant que le trafic est affiché
            // (trafic désactivé : checkTraffic n'envoie rien, la boucle attend sans rien envoyer)
            checkTraffic(force = true, speak = true)
            trafficLoop?.cancel()
            trafficLoop = viewModelScope.launch {
                var last = _state.value.traffic?.delayMillis
                while (true) {
                    kotlinx.coroutines.delay(5 * 60_000L)
                    if (_state.value.screen != Screen.NAVIGATION) break
                    if (!settings.value.trafficOn) continue
                    checkTraffic(force = true)
                    trafficJob?.join()
                    val now = _state.value.traffic?.delayMillis ?: continue
                    // Annonce seulement si le retard change nettement
                    if (last == null || kotlin.math.abs(now - last) >= 5 * 60_000L) {
                        if (settings.value.voiceEnabled) g.voice.speak(_state.value.traffic!!.label + ".", urgent = false)
                    }
                    last = now
                }
            }
        }
    }
    private var trafficLoop: Job? = null

    /**
     * Arrête la navigation ou la simulation SANS oublier le départ ni la destination :
     * on revient à l'aperçu de l'itinéraire, d'où l'on peut relancer la simulation ou démarrer.
     */
    /** La sortie vélo en cours a été lancée par le guidage : elle s'arrête avec lui. */
    private var autoRide = false

    // ---------------- Trafic en temps réel (TomTom) ----------------
    private var trafficRoute: Route? = null
    private var trafficJob: Job? = null

    /**
     * Vérifie la circulation sur l'itinéraire voiture affiché (clé TomTom requise, Internet).
     * [force] : nouvelle vérification même si l'itinéraire n'a pas changé.
     */
    fun checkTraffic(force: Boolean = false, speak: Boolean = false, on: Boolean = settings.value.trafficOn) {
        val key = settings.value.tomtomKey
        // Trafic désactivé : rien n'est envoyé sur Internet
        if (!on) { stopTrafficChecks(); return }
        val r = _state.value.route ?: return
        if (key.isBlank() || r.mode != TravelMode.CAR) { if (_state.value.traffic != null) _state.update { it.copy(traffic = null, trafficError = null) }; return }
        if (!force && trafficRoute === r && (_state.value.traffic != null || _state.value.trafficChecking)) return
        trafficRoute = r
        trafficJob?.cancel()
        _state.update { it.copy(trafficChecking = true, trafficError = null, traffic = if (force) it.traffic else null) }
        trafficJob = viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { fr.navgps.app.routing.TrafficCheck.check(key, r) } }
            if (trafficRoute !== r) return@launch
            val st = res.getOrNull()
            _state.update { it.copy(trafficChecking = false, traffic = st ?: it.traffic,
                trafficError = res.exceptionOrNull()?.let { e -> e.message?.takeIf { m -> m.startsWith("Clé") || m.startsWith("TomTom") } ?: "Circulation : pas de connexion" }) }
            if (speak && st != null && settings.value.voiceEnabled) g.voice.speak(st.label + ".", urgent = false)
        }
    }

    /** Coupe toute requête TomTom en cours et efface l'état du trafic. */
    private fun stopTrafficChecks() {
        trafficJob?.cancel(); trafficJob = null
        trafficRoute = null
        if (_state.value.traffic != null || _state.value.trafficChecking || _state.value.trafficError != null)
            _state.update { it.copy(traffic = null, trafficChecking = false, trafficError = null) }
    }

    /** Bouton rond « Trafic » : affiche ou masque les couleurs du trafic. Renvoie le message à afficher. */
    fun toggleTraffic(): String {
        val s = settings.value
        if (s.tomtomKey.isBlank()) return "Ajoutez d'abord votre clé TomTom dans Réglages › Trafic en temps réel."
        val on = !s.trafficOn
        viewModelScope.launch { g.settings.setTrafficOn(on) }
        if (on) checkTraffic(force = true, on = true) else stopTrafficChecks()
        return if (on) "Trafic affiché" else "Trafic masqué"
    }

    // ---------------- Météo sur le trajet (Open-Meteo) ----------------
    private var weatherCache: Pair<Route, fr.navgps.app.routing.RouteWeather>? = null

    /** Prévisions pour [r] (null = option coupée ou pas d'itinéraire), puis mises à jour toutes les 30 minutes. */
    private suspend fun weatherLoop(r: Route?, navigating: Boolean = false) {
        if (r == null) {
            if (_state.value.routeWeather != null || _state.value.weatherLoading || _state.value.weatherError != null)
                _state.update { it.copy(routeWeather = null, weatherRoute = null, weatherLoading = false, weatherError = null) }
            return
        }
        val c = weatherCache
        if (c != null && c.first === r && System.currentTimeMillis() - c.second.fetchedAt < (if (navigating) 10 else 20) * 60_000L) {
            _state.update { it.copy(routeWeather = c.second, weatherRoute = r, weatherLoading = false, weatherError = null) }
            delay(30 * 60_000L - (System.currentTimeMillis() - c.second.fetchedAt))
        } else delay(1_500) // l'itinéraire affiché change souvent pendant les calculs
        while (true) {
            _state.update { it.copy(weatherLoading = true, weatherError = null) }
            val nav = _state.value.nav?.takeIf { _state.value.screen == Screen.NAVIGATION }
            val now = System.currentTimeMillis()
            val base = nav?.let { timeAt(r, it.alongMeters) } ?: 0L
            val res = kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
                runCatching { fr.navgps.app.routing.RouteWeatherCheck.check(r, now) { m -> now + (timeAt(r, m) - base).coerceAtLeast(0) } }
            }
            val w = res.getOrNull()
            if (w != null) weatherCache = r to w
            _state.update { it.copy(weatherLoading = false, routeWeather = w ?: it.routeWeather?.takeIf { _ -> it.weatherRoute === r },
                weatherRoute = if (w != null) r else it.weatherRoute, weatherError = if (w == null) "Météo : pas de connexion" else null) }
            delay(if (w != null) 30 * 60_000L else 5 * 60_000L)
        }
    }

    private val weatherAnnounced = HashSet<String>()
    private var weatherChecked = false
    private val weatherKindAt = HashMap<fr.navgps.app.routing.WeatherKind, Long>()
    @Volatile private var weatherAlertUntil = 0L
    private var weatherAlertJob: Job? = null

    /** En navigation : annonce l'entrée dans une zone de météo défavorable environ 5 minutes avant. */
    private fun checkWeatherAhead(p: NavProgress) {
        val s = settings.value
        if (!s.weatherOn || !s.weatherAlerts) return
        val st = _state.value
        val r = st.route ?: return
        val w = st.weather ?: return
        val along = p.alongMeters
        val first = !weatherChecked
        weatherChecked = true
        val base = timeAt(r, along)
        fun keyOf(z: fr.navgps.app.routing.WeatherZone): String {
            val at = Geo.pointAt(r.points, r.cumulative, z.startMeters)
            return "${z.kind}:${"%.1f".format(java.util.Locale.ROOT, at.lat)},${"%.1f".format(java.util.Locale.ROOT, at.lon)}"
        }
        // Au démarrage du guidage : avertissement rouge et annonce de toutes les zones à venir
        if (first) {
            val ahead = w.zones.filter { it.endMeters > along }
            if (ahead.isNotEmpty()) {
                val shown = ahead.take(3)
                val spoken = "Météo défavorable sur le trajet : " + shown.joinToString(", puis ") { z ->
                    if (z.startMeters <= along) "${z.kind.spoken} dès maintenant"
                    else "${z.kind.spoken} dans ${Format.distanceSpoken(z.startMeters - along)}"
                } + (if (ahead.size > 3) ", et d'autres zones plus loin." else ".")
                val banner = "Météo défavorable : " + shown.joinToString(" · ") { z ->
                    if (z.startMeters <= along) "${z.kind.label} ici" else "${z.kind.label} km ${((z.startMeters - along) / 1000).toInt().coerceAtLeast(1)}"
                } + (if (ahead.size > 3) " · +${ahead.size - 3}" else "")
                // Déjà dites : la zone où l'on est et celles qui commencent dans moins de 5 min (les autres seront annoncées 5 min avant)
                for (z in ahead) if (z.startMeters <= along || (timeAt(r, z.startMeters) - base) / 1000 <= 330) {
                    weatherAnnounced += keyOf(z); weatherKindAt[z.kind] = System.currentTimeMillis()
                }
                showWeatherAlert(banner, spoken, s.soundWeather)
                return
            }
        }
        for (z in w.zones) {
            if (z.endMeters <= along) continue
            val key = keyOf(z)
            if (key in weatherAnnounced) continue
            val inside = z.startMeters <= along
            val secs = (timeAt(r, z.startMeters) - base) / 1000
            val text = when {
                // Déjà dans la zone : annoncé au départ, ou juste après un nouvel itinéraire si cette météo n'a pas été annoncée récemment
                inside -> if ((!first && along - z.startMeters > 3_000) || (weatherKindAt[z.kind]?.let { System.currentTimeMillis() - it < 15 * 60_000L } == true)) { weatherAnnounced += key; continue }
                    else "Météo défavorable : ${z.kind.spoken} sur ${if (z.endMeters - along >= 1_000) "les ${Format.distanceSpoken(z.endMeters - along)} à venir" else "quelques centaines de mètres"}."
                secs <= 330 || z.startMeters - along <= 1_000 -> {
                    val inTxt = if (secs >= 60) "dans ${Format.durationSpoken(secs * 1000)}" else "dans ${Format.distanceSpoken(z.startMeters - along)}"
                    val len = z.endMeters - z.startMeters
                    "Attention, ${z.kind.spoken} $inTxt" + (if (len >= 1_000) ", sur ${Format.distanceSpoken(len)}." else ".")
                }
                else -> continue
            }
            weatherAnnounced += key
            weatherKindAt[z.kind] = System.currentTimeMillis()
            showWeatherAlert(z.kind.label + " " + (if (inside) "sur le trajet" else if (secs >= 60) "dans ${Format.durationShort(secs * 1000)}" else "dans ${Format.distanceShort(z.startMeters - along)}") +
                (if (z.detail.isNotBlank()) " · ${z.detail}" else ""), text, s.soundWeather)
            break
        }
    }

    /** Signal rouge clignotant pendant l'annonce et 10 s après. */
    private fun showWeatherAlert(banner: String, spoken: String, sound: String) {
        weatherAlertUntil = System.currentTimeMillis() + 60_000 // au plus, si la fin de l'annonce n'arrive pas
        _state.update { it.copy(weatherAlert = banner) }
        g.voice.playSound(sound, maxAgeMs = 15_000)
        g.voice.speak(spoken, urgent = false, maxAgeMs = 30_000, onDone = { weatherAlertUntil = System.currentTimeMillis() + 10_000 })
        weatherAlertJob?.cancel()
        weatherAlertJob = viewModelScope.launch {
            while (System.currentTimeMillis() < weatherAlertUntil) delay(250)
            _state.update { it.copy(weatherAlert = null) }
        }
    }

    /** Ferme le signal météo (appui). */
    fun dismissWeatherAlert() { weatherAlertUntil = 0; weatherAlertJob?.cancel(); _state.update { it.copy(weatherAlert = null) } }

    // ---------------- Travaux (TomTom, trafic activé) ----------------
    private var roadworksCache: Pair<Route, Pair<Long, List<fr.navgps.app.routing.Roadwork>>>? = null

    /** Travaux autour de [r] (null = trafic ou option coupés : rien n'est envoyé), mis à jour toutes les 15 minutes. */
    private suspend fun roadworksLoop(r: Route?, key: String) {
        if (r == null) {
            if (_state.value.roadworks.isNotEmpty() || _state.value.roadworksRoute != null) _state.update { it.copy(roadworks = emptyList(), roadworksRoute = null) }
            return
        }
        val c = roadworksCache
        if (c != null && c.first === r && System.currentTimeMillis() - c.second.first < 10 * 60_000L) {
            _state.update { it.copy(roadworks = c.second.second, roadworksRoute = r) }
            delay(15 * 60_000L - (System.currentTimeMillis() - c.second.first))
        } else delay(1_500)
        while (true) {
            val res = kotlinx.coroutines.runInterruptible(Dispatchers.IO) { runCatching { fr.navgps.app.routing.RoadworksCheck.check(key, r) } }
            res.getOrNull()?.let { list ->
                roadworksCache = r to (System.currentTimeMillis() to list)
                _state.update { it.copy(roadworks = list, roadworksRoute = r) }
            }
            delay(if (res.isSuccess) 15 * 60_000L else 5 * 60_000L)
        }
    }

    private val roadworksAnnounced = HashSet<String>()

    /** En navigation : « Attention, travaux dans 800 mètres » (une fois par chantier). */
    private fun checkRoadworksAhead(p: NavProgress) {
        val s = settings.value
        if (!s.trafficOn || !s.roadworksOn) return
        val st = _state.value
        if (st.roadworksRoute !== st.route) return
        val v = p.speedKmh / 3.6
        val lead = when { v > 22 -> 1_500.0; v > 15 -> 800.0; else -> 300.0 }
        for (w in st.roadworks) {
            val a = w.alongMeters ?: continue
            val d = a - p.alongMeters
            if (d < -30 || d > lead) continue
            val k = "%.4f,%.4f".format(java.util.Locale.ROOT, w.location.lat, w.location.lon)
            if (!roadworksAnnounced.add(k)) continue
            g.voice.playSound(s.soundWeather, maxAgeMs = 10_000)
            g.voice.speak(fr.navgps.app.routing.RoadworksCheck.phrase(w, d), urgent = false, maxAgeMs = 15_000)
            break
        }
    }

    /** Bouton rond « Météo » : active ou coupe la météo sur le trajet (coupée : plus aucune connexion météo). */
    fun toggleWeather(): String {
        val on = !settings.value.weatherOn
        viewModelScope.launch { g.settings.setWeatherOn(on) }
        if (!on) dismissWeatherAlert()
        return if (on) "Météo sur le trajet activée" else "Météo coupée : plus aucune connexion pour la météo"
    }

    // ---------------- Trajets enregistrés : carte et rejouer ----------------
    private val trackBuf = ArrayList<fr.navgps.app.data.TrackPoint>()
    private val trackReroutes = ArrayList<Long>()
    private var plannedAtStart: Route? = null
    private var recording = false
    private var replayTrack: fr.navgps.app.data.TripTrack? = null
    private var replayJob: Job? = null
    @Volatile private var lastReplayFix: Fix? = null

    /** Mes trajets › Voir sur la carte : itinéraire prévu en bleu, trajet réel en orange. Renvoie un message d'erreur ou null. */
    fun showTrack(startedAt: Long, title: String, onError: (String) -> Unit) {
        viewModelScope.launch {
            // Lecture et comparaison hors du fil principal (jusqu'à 40 000 points)
            val tv = withContext(Dispatchers.Default) {
                val tr = g.tripTracks.load(startedAt) ?: return@withContext null
                val real = tr.line
                val rep = runCatching { fr.navgps.app.data.TrackAnalysis.analyse(tr) }.getOrNull()
                TrackView(startedAt, title, tr.planned?.points.orEmpty(), real,
                    tr.planned?.distanceMeters, Geo.cumulative(real).lastOrNull() ?: 0.0,
                    if (tr.points.size >= 2) (tr.points.last().t - tr.points.first().t).coerceAtLeast(0) else 0L,
                    tr.reroutes.size, tr.planned != null, rep?.maxGapMeters, rep)
            }
            if (tv == null) onError("Le trajet GPS de ce déplacement n'a pas été enregistré (trajets faits avant la version 1.10).")
            else _state.update { it.copy(screen = Screen.BROWSE, trackView = tv) }
        }
    }

    fun closeTrack() = _state.update { it.copy(trackView = null) }

    /**
     * Rejoue un trajet enregistré : les positions GPS réelles sont envoyées au guidage, sur l'itinéraire prévu,
     * comme pendant le vrai trajet (annonces, erreurs de route, recalculs, réorientation), accélérées de 1 à 20 fois.
     */
    fun replayTrack(startedAt: Long, onError: (String) -> Unit) {
        viewModelScope.launch {
            val tr = withContext(Dispatchers.IO) { g.tripTracks.load(startedAt) }
            val err = when {
                tr == null -> "Trajet GPS introuvable."
                tr.planned == null -> "L'itinéraire prévu de ce trajet n'a pas été gardé : impossible de le rejouer."
                tr.points.size < 2 -> "Trajet trop court pour être rejoué."
                else -> null
            }
            if (err != null || tr == null) onError(err ?: "Trajet GPS introuvable.") else replayLoaded(tr)
        }
    }

    private fun replayLoaded(tr: fr.navgps.app.data.TripTrack) {
        val planned = tr.planned ?: return
        if (_state.value.screen == Screen.NAVIGATION) stopNavigation()
        replayTrack = tr
        val dest = tr.destination ?: planned.points.last()
        _state.update { it.copy(trackView = null, selected = Place(tr.destinationName.ifBlank { "Destination" }, "Trajet rejoué", PlaceKind.ADDRESS, null, dest),
            routes = mapOf(planned.mode to planned), mode = planned.mode, carOptions = emptyList(), optionInfos = emptyList(), routeInfos = emptyMap(),
            stops = emptyList(), stopExtras = emptyMap(), stopsAsked = true, parking = null, finalDestination = null, parkingAsked = true,
            origin = null, replaying = true) }
        startNavigation(simulate = true)
    }

    private fun startReplay() {
        val tr = replayTrack ?: return
        val eng = engine ?: return
        replayJob?.cancel()
        replayJob = viewModelScope.launch {
            val pts = tr.points
            var i = 0
            while (isActive && i < pts.size) {
                if (engine !== eng || !_state.value.simulating) break
                val sim = _state.value.sim
                if (sim.paused) { delay(200); continue }
                val p = pts[i]
                val fix = Fix(LatLon(p.lat, p.lon), p.b.takeIf { it >= 0f }, p.v, 5f, p.t)
                onFix(fix, fromSimulation = true)
                _state.update { it.copy(sim = it.sim.copy(along = engine?.alongMeters ?: it.sim.along)) }
                val next = pts.getOrNull(i + 1) ?: break
                delay(((next.t - p.t) / sim.factor.coerceIn(1f, 20f)).toLong().coerceIn(20L, 3_000L))
                i++
            }
        }
    }

    /** « Vous avez parcouru 12,4 kilomètres en 18 minutes. » */
    private fun travelledPhrase(t: TripSummary) =
        "Vous avez parcouru ${Format.distanceSpoken(t.distanceMeters)} en ${Format.durationSpoken(t.durationMs.coerceAtLeast(60_000))}."

    /** Journal des trajets : chaque trajet réel guidé (pas les simulations), une seule fois. */
    private var loggedStart = 0L
    private fun logTrip(t: TripSummary) {
        val st = _state.value
        if (t.simulated || st.simulating || t.distanceMeters < 100 || loggedStart == st.navStartMs) return
        loggedStart = st.navStartMs
        val dest = st.finalDestination ?: st.selected
        val rec = fr.navgps.app.data.TripRecord(
            startedAt = st.navStartMs, endedAt = System.currentTimeMillis(),
            from = st.origin?.name ?: "Ma position", to = dest?.name ?: t.destination,
            distanceMeters = t.distanceMeters, durationMs = t.durationMs, movingMs = t.movingMs, maxKmh = t.maxKmh,
            mode = st.mode.name, arrived = t.arrived, toLat = dest?.location?.lat, toLon = dest?.location?.lon)
        viewModelScope.launch(Dispatchers.IO) { runCatching { g.tripLog.add(rec) } }
        // Trajet GPS réel, avec l'itinéraire prévu au départ (Mes trajets : carte, comparaison, rejouer)
        saveTrack()
        recording = false
    }

    private var lastTrackSave = 0L
    /** Un seul enregistrement de tracé à la fois (même fichier). */
    private val trackIo = Dispatchers.IO.limitedParallelism(1)

    private fun saveTrack() {
        val st = _state.value
        val pts = trackBuf.toList(); val rr = trackReroutes.toList(); val planned = plannedAtStart
        if (pts.size < 2 || st.navStartMs <= 0) return
        val dest = st.finalDestination ?: st.selected
        val track = fr.navgps.app.data.TripTrack(startedAt = st.navStartMs, destination = dest?.location,
            destinationName = dest?.name.orEmpty(), planned = planned, points = pts, reroutes = rr)
        viewModelScope.launch(trackIo) { runCatching { g.tripTracks.save(track) } }
    }

    fun stopNavigation() {
        if (autoRide) { autoRide = false; fr.navgps.app.ride.RideRecorderService.stop(getApplication()) }
        // Résumé du trajet (sauf trajet à peine commencé) ; à l'arrivée, il est déjà prêt
        // (à l'arrivée, le résumé a déjà été montré sur l'écran d'arrivée)
        val sum = if (_state.value.arrived) null else summary(arrived = false)?.takeIf { it.distanceMeters > 20 }
        sum?.let { logTrip(it) }
        val wasSim = _state.value.simulating
        simJob?.cancel(); simJob = null
        replayJob?.cancel(); replayJob = null
        replayTrack = null; recording = false
        if (_state.value.replaying) _state.update { it.copy(replaying = false) }
        offRouteJob?.cancel(); offRouteJob = null
        trafficLoop?.cancel(); trafficLoop = null
        gpsWatch?.cancel(); gpsWatch = null
        weatherAlertJob?.cancel(); weatherAlertJob = null
        if (_state.value.weatherAlert != null) _state.update { it.copy(weatherAlert = null) }
        if (_state.value.gpsLost) _state.update { it.copy(gpsLost = false) }
        trip = null
        engine = null
        fr.navgps.app.navigation.NavigationService.stop(getApplication())
        g.voice.stop()
        sum?.let { g.voice.speak("Navigation arrêtée. " + travelledPhrase(it), urgent = false) }
        _state.update { it.copy(screen = if (it.routes.isNotEmpty()) Screen.ROUTE_PREVIEW else Screen.BROWSE, nav = null,
            simulating = false, arrived = false, following = true, tripSummary = sum, offRoute = null, rerouting = false,
            speedKmh = if (wasSim) 0 else it.speedKmh,
            location = if (wasSim) currentPosition() ?: it.location else it.location) }
    }

    /** Abandonne complètement l'itinéraire (départ et destination effacés). */
    fun clearTrip() {
        routeGen++
        stopNavigation()
        _state.update { it.copy(screen = Screen.BROWSE, routes = emptyMap(), carOptions = emptyList(), optionInfos = emptyList(), selected = null, origin = null, results = emptyList(), query = "", stops = emptyList(), stopExtras = emptyMap(), stopsAsked = false, stopAsk = null, pendingStart = null, favoriteId = null, parkingOptions = emptyList(), parkingFor = null, parkingLoading = false, parkingAsk = null, parkingAsked = false, parking = null, finalDestination = null, poiPrices = emptyMap()) }
    }

    fun setFollowing(f: Boolean) = _state.update { it.copy(following = f) }

    /**
     * Bouton de position : 1er appui = recentrer et suivre (nord en haut) ; appuis suivants = basculer
     * entre « nord en haut » et « sens de la marche ». Renvoie le message à afficher.
     */
    fun onLocateButton(): String {
        val s = _state.value
        return when {
            !s.following -> { _state.update { it.copy(following = true) }
                if (s.screen == Screen.NAVIGATION) "La carte suit de nouveau votre position" else
                    if (s.headingUp) "Carte centrée sur vous, dans le sens de la marche" else "Carte centrée sur votre position, nord en haut" }
            s.screen == Screen.NAVIGATION -> {
                val north = !settings.value.northUp
                viewModelScope.launch { g.settings.setNorthUp(north) }
                if (north) "Navigation : nord en haut" else "Navigation : carte dans le sens de la marche"
            }
            else -> { _state.update { it.copy(headingUp = !it.headingUp) }
                if (!s.headingUp) "Carte dans le sens de la marche" else "Nord en haut" }
        }
    }

    // ---------- Simulation ----------

    fun setSimFactor(f: Float) {
        _state.update { it.copy(sim = it.sim.copy(factor = f.coerceIn(1f, 20f))) }
        viewModelScope.launch { g.settings.setSimFactor(f.coerceIn(1f, 20f)) }
    }
    fun toggleSimPause() = _state.update { it.copy(sim = it.sim.copy(paused = !it.sim.paused)) }

    /** Avance (delta > 0) ou recule dans la simulation. */
    fun simSeek(deltaMeters: Double) = simJump(_state.value.sim.along + deltaMeters)

    fun simRestart() {
        replayTrack?.let { replayLoaded(it); return }
        g.voice.stop()
        _state.update { it.copy(arrived = false) }
        simJump(0.0)
        if (simJob?.isActive != true) startSimulation()
    }

    /** Pas d'avance/recul rapide : 2 % du trajet, au moins 500 m (100 m à pied). */
    fun simStep(): Double {
        val r = _state.value.route ?: return 500.0
        return maxOf(if (r.mode == TravelMode.CAR) 500.0 else 100.0, r.distanceMeters * 0.02)
    }

    private fun simJump(along: Double) {
        if (replayTrack != null) return // trajet rejoué : les positions enregistrées se suivent
        val r = engine?.route ?: return
        val d = along.coerceIn(0.0, r.cumulative.last())
        engine?.seekTo(d)
        _state.update { it.copy(sim = it.sim.copy(along = d), arrived = false) }
        if (simJob?.isActive != true) startSimulation()
    }

    /** Simulation de conduite le long de l'itinéraire, accélérable de 1 à 20 fois. */
    private fun startSimulation() {
        simJob?.cancel()
        val eng = engine ?: return
        simJob = viewModelScope.launch(Dispatchers.Default) {
            var last = System.nanoTime()
            var lastSent = -1.0
            var lastBearing = 0f
            while (isActive) {
                if (engine !== eng) break
                val r = eng.route
                if (r.points.size < 2) break
                val total = r.cumulative.last()
                val now = System.nanoTime()
                val dt = (now - last) / 1e9; last = now
                // Mise à jour atomique : un « reculer/avancer » fait en même temps n'est pas écrasé
                val st = _state.updateAndGet { s ->
                    val cur = s.sim
                    val d = if (cur.paused) cur.along else (cur.along + cur.avgSpeedMps * dt * cur.factor)
                    s.copy(sim = cur.copy(along = d.coerceIn(0.0, total)))
                }.sim
                val d = st.along
                if (d != lastSent) {
                    lastSent = d
                    val p = Geo.pointAt(r.points, r.cumulative, d)
                    val back = Geo.pointAt(r.points, r.cumulative, d - 4)
                    val ahead = Geo.pointAt(r.points, r.cumulative, d + 8)
                    if (back != ahead) lastBearing = Geo.bearing(back, ahead).toFloat()
                    val speed = if (st.paused) 0f else st.avgSpeedMps.toFloat()
                    val fix = Fix(p, lastBearing, speed, 4f, System.currentTimeMillis())
                    withContext(Dispatchers.Main) {
                        if (engine === eng && _state.value.simulating) onFix(fix, fromSimulation = true)
                    }
                }
                if (d >= total) break
                delay(SIM_TICK_MS)
            }
        }
    }

    fun setVoiceEnabled(on: Boolean) {
        g.voice.enabled = on
        if (!on) g.voice.stop()
        viewModelScope.launch { g.settings.setVoiceEnabled(on) }
    }

    fun setVoiceVolume(v: Float) {
        g.voice.volume = v
        viewModelScope.launch { g.settings.setVoiceVolume(v) }
    }

    fun speakTest(text: String = "Dans 300 mètres, tournez à droite sur l'avenue des Champs-Élysées.") =
        g.voice.speak(text, urgent = true)

    override fun onCleared() {
        simJob?.cancel()
        locationJob?.cancel()
    }
}

private const val SIM_TICK_MS = 200L

fun MapViewModel.toggle3d(v: Boolean) {
    viewModelScope.launch { (getApplication<NavGpsApp>()).settings.setMap3d(v) }
}

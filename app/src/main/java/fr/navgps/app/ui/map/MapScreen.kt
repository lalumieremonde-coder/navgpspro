package fr.navgps.app.ui.map

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import fr.navgps.app.ui.theme.NavColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import fr.navgps.app.map.MapController
import fr.navgps.app.map.MapStyleFactory
import fr.navgps.app.routing.TravelMode
import fr.navgps.app.core.LatLon

@Composable
fun MapScreen(
    onOpenSettings: () -> Unit,
    onOpenRegions: () -> Unit,
    vm: MapViewModel = viewModel(),
) {
    val context = LocalContext.current
    val state by vm.state.collectAsState()
    val settings by vm.settings.collectAsState()
    val regions by vm.regions.collectAsState()

    // --- Permission de localisation ---
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.any { it }) vm.startLocation()
    }
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (granted) vm.startLocation()
        else permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    // Écran allumé pendant la navigation
    val view = LocalView.current
    LaunchedEffect(state.screen) { view.keepScreenOn = state.screen == Screen.NAVIGATION }

    BackHandler(enabled = state.screen != Screen.BROWSE) { vm.back() }

    if (regions.isEmpty()) {
        NoRegionState(onOpenRegions = onOpenRegions, onOpenSettings = onOpenSettings)
        return
    }

    // --- Carte ---
    val mapView = rememberMapView()
    var controller by remember { mutableStateOf<MapController?>(null) }
    // Libère le contrôleur AVANT la destruction de la carte (les effets sont libérés en ordre inverse)
    DisposableEffect(mapView) {
        var disposed = false
        mapView.getMapAsync { map ->
            if (disposed) return@getMapAsync
            controller = MapController(context, map, viewHeight = { mapView.height }).apply {
                onUserMovedMap = { vm.setFollowing(false) }
                onFollowLost = { vm.setFollowing(false) }
                onMapLongPress = { p -> vm.onMapPick("Point sélectionné", p) }
                onFeatureTap = { name, p -> vm.onMapPick(name, p) }
            }
        }
        onDispose {
            disposed = true
            controller?.release()
            controller = null
        }
    }

    // Carte sombre : réglage, ou automatique entre le coucher et le lever du soleil (vérifié chaque minute)
    var minuteTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(60_000); minuteTick++ } }
    val nightNow = remember(minuteTick, settings.autoDark, state.location != null) {
        settings.autoDark && fr.navgps.app.core.Sun.isNight(state.location ?: fr.navgps.app.core.LatLon(46.6, 2.4))
    }
    val darkMap = settings.mapDark || nightNow
    val places by vm.places.collectAsState()
    var saving by remember { mutableStateOf(false) }
    var saveFullTrip by remember { mutableStateOf(false) }
    var managePlaces by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(false) }
    // Panneau des itinéraires replié (carte visible) et hauteur occupée en bas de l'écran
    val previewCollapsed = state.previewCollapsed
    var stopsCollapsed by remember { mutableStateOf(false) }
    var showExport by remember { mutableStateOf(false) }
    var tollsCollapsed by remember { mutableStateOf(true) }
    var dangersCollapsed by remember { mutableStateOf(true) }
    var sheetPx by remember { mutableIntStateOf(900) }

    // Commandes de simulation repliées par défaut ; se replient seules après 6 s sans action
    var simPanelOpen by remember { mutableStateOf(false) }
    var simTouch by remember { mutableIntStateOf(0) }
    LaunchedEffect(simPanelOpen, simTouch) { if (simPanelOpen) { kotlinx.coroutines.delay(6000); simPanelOpen = false } }
    LaunchedEffect(state.screen) { if (state.screen != Screen.NAVIGATION) simPanelOpen = false }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        val c = controller
        if (c != null) {
            LaunchedEffect(c, regions, settings.buildings3d, darkMap) {
                c.darkMap = darkMap
                c.applyStyle(MapStyleFactory.build(context, regions, settings.buildings3d, darkMap)) {
                    c.setCarIcon(settings.carIcon)
                    c.setPedestrian(state.mode == TravelMode.FOOT)
                    state.location?.let { c.updatePosition(it, state.bearing) } ?: regions.firstOrNull()?.info?.bbox?.takeIf { it.size == 4 }?.let { b ->
                        c.flyTo(fr.navgps.app.core.LatLon((b[1] + b[3]) / 2, (b[0] + b[2]) / 2), 10.0)
                    }
                }
            }
            LaunchedEffect(c, settings.carIcon) { c.setCarIcon(settings.carIcon) }
            LaunchedEffect(c, settings.map3d) { c.pitch3d = settings.map3d }
            LaunchedEffect(c, state.mode) { c.setPedestrian(state.mode == TravelMode.FOOT) }
            LaunchedEffect(c, settings.autoZoom, settings.northUp) { c.autoZoom = settings.autoZoom; c.northUp = settings.northUp }
            // Aperçu d'un trajet au départ choisi : la voiture est posée sur ce départ, tournée vers la route
            val previewStart = state.route?.takeIf { state.screen == Screen.ROUTE_PREVIEW && state.origin != null && it.points.size >= 2 }
            val carPos = previewStart?.points?.first() ?: state.location
            val carBearing = previewStart?.let { fr.navgps.app.core.Geo.bearing(it.points[0], it.points[1]) } ?: state.bearing
            LaunchedEffect(c, carPos, carBearing) {
                c.speedKmh = state.speedKmh
                carPos?.let { c.updatePosition(it, carBearing, state.posAnimMs) }
            }
            LaunchedEffect(c, state.headingUp) { c.headingUp = state.headingUp }
            LaunchedEffect(c, state.following) {
                c.navFollow = state.following
                if (state.following) c.recenter()
            }
            LaunchedEffect(c, state.screen) {
                when (state.screen) {
                    Screen.NAVIGATION -> c.startNavigationCamera()
                    else -> if (c.navigating) c.stopNavigationCamera()
                }
            }
            // Itinéraire : restant en navigation, complet en aperçu (+ alternative de l'autre mode)
            val routeLine = when (state.screen) {
                Screen.NAVIGATION -> state.nav?.remainingLine ?: state.route?.points
                Screen.ROUTE_PREVIEW -> state.route?.points
                else -> null
            }
            LaunchedEffect(c, routeLine) { c.showRoute(routeLine) }
            // Aperçu : autres itinéraires voiture proposés (ou l'itinéraire de l'autre mode) ;
            // erreur de route : les deux solutions proposées
            val alts: List<List<LatLon>> = when {
                state.screen == Screen.NAVIGATION && state.offRoute != null -> listOf(state.offRoute!!.back.points, state.offRoute!!.fresh.points)
                state.screen != Screen.ROUTE_PREVIEW -> emptyList()
                state.mode == TravelMode.CAR && state.carOptions.size > 1 -> state.carOptions.filter { it !== state.route }.map { it.points }
                else -> listOfNotNull(state.routes.entries.firstOrNull { it.key != state.mode }?.value?.points)
            }
            LaunchedEffect(c, alts) { c.showAlternatives(alts) }
            LaunchedEffect(c, state.screen, state.route, previewCollapsed) {
                if (state.screen == Screen.ROUTE_PREVIEW) state.route?.let {
                    kotlinx.coroutines.delay(250) // le panneau a pris sa nouvelle hauteur
                    c.overview(it.points, sheetPx + 60)
                }
            }
            LaunchedEffect(c, state.selected) {
                c.showDestination(state.selected?.location)
                if (state.screen == Screen.PLACE) state.selected?.let { c.flyTo(it.location) }
            }
            LaunchedEffect(c, state.stops, darkMap, regions) {
                kotlinx.coroutines.delay(300) // après un changement de style, la source est recréée vide
                c.showStops(state.stops.map { it.location })
            }
            LaunchedEffect(c, state.results, state.screen) {
                c.showResults(if (state.screen == Screen.SEARCH || state.screen == Screen.PLACE) state.results else emptyList())
            }
        }

        val app = androidx.compose.ui.platform.LocalContext.current.applicationContext as fr.navgps.app.NavGpsApp
        var ageNotice by remember { mutableStateOf(app.mapUpdates.shouldShowAgeNotice()) }
        // --- Surcouches ---
        Column(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AnimatedVisibility(state.screen == Screen.BROWSE || state.screen == Screen.PLACE, enter = fadeIn(), exit = fadeOut()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SearchPill(onClick = vm::openSearch, onSettings = onOpenSettings)
                    CategoryChips(onPick = vm::searchNearby)
                    // Départ choisi (« Définir comme point de départ ») : rappel, et croix pour revenir au GPS
                    // Trajet gardé en mémoire : on peut rouvrir le panneau « Démarrer »
                    if (state.screen == Screen.BROWSE && state.hasTrip) Row(
                        Modifier.clip(RoundedCornerShape(50)).background(NavColors.Night.copy(alpha = 0.92f))
                            .border(1.dp, NavColors.Cyan, RoundedCornerShape(50)).clickable(onClick = vm::resumeTrip)
                            .padding(start = 14.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.PlayArrow, null, tint = NavColors.Cyan, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Trajet vers ${state.selected?.name ?: ""} · Reprendre", color = NavColors.Text,
                            style = MaterialTheme.typography.labelLarge, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                        IconButton(onClick = vm::clearTrip) { Icon(Icons.Filled.Close, "Oublier ce trajet", tint = NavColors.TextDim) }
                    }
                    // Cartes de plus de 3 mois : avis discret, une fois par mois au plus
                    if (state.screen == Screen.BROWSE && ageNotice) Row(
                        Modifier.clip(RoundedCornerShape(50)).background(NavColors.Night.copy(alpha = 0.92f))
                            .border(1.dp, NavColors.Orange, RoundedCornerShape(50))
                            .clickable { app.mapUpdates.ageNoticeShown(); ageNotice = false; onOpenRegions() }
                            .padding(start = 14.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Refresh, null, tint = NavColors.Orange, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Cartes de plus de 3 mois · Mettre à jour", color = NavColors.Text,
                            style = MaterialTheme.typography.labelLarge, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                        IconButton(onClick = { app.mapUpdates.ageNoticeShown(); ageNotice = false }) { Icon(Icons.Filled.Close, "Plus tard", tint = NavColors.TextDim) }
                    }
                    state.origin?.takeIf { state.screen == Screen.BROWSE && !state.hasTrip }?.let { o ->
                        Row(
                            Modifier.clip(RoundedCornerShape(50)).background(NavColors.Night.copy(alpha = 0.92f))
                                .border(1.dp, NavColors.Cyan, RoundedCornerShape(50)).padding(start = 14.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Départ : ${o.name} · choisissez la destination", color = NavColors.Text,
                                style = MaterialTheme.typography.labelLarge, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                            IconButton(onClick = { vm.setOrigin(null) }) { Icon(Icons.Filled.Close, "Revenir à ma position", tint = NavColors.TextDim) }
                        }
                    }
                }
            }
            AnimatedVisibility(state.screen == Screen.NAVIGATION, enter = slideInVertically { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.nav?.let { ManeuverBanner(it, state.rerouting) } ?: StartingBanner()
                    if (settings.cameraAlerts) {
                        if (settings.dangerZones) state.nav?.dangerZoneRemaining?.let { DangerZoneChip(it) }
                        else state.nav?.nextCameraMeters?.let { CameraChip(it) }
                    }
                    // Prochaines aires et stations, à droite (repliable pour ne pas cacher la route)
                    val stops = remember(state.route, state.routeInfos[state.mode], (state.nav?.alongMeters ?: 0.0).toInt() / 50) {
                        upcomingStops(state.route, state.routeInfos[state.mode], state.nav?.alongMeters ?: 0.0)
                    }
                    val alongNow = state.nav?.alongMeters ?: 0.0
                    val tolls = remember(state.route, state.routeInfos[state.mode], alongNow.toInt() / 50) {
                        upcomingTolls(state.route, state.routeInfos[state.mode], alongNow)
                    }
                    val dangers = remember(state.route, state.routeInfos[state.mode], alongNow.toInt() / 25, settings.dangerZones) {
                        if (settings.cameraAlerts) upcomingDangers(state.route, state.routeInfos[state.mode], alongNow, settings.dangerZones) else emptyList()
                    }
                    if (state.offRoute == null && (stops.isNotEmpty() || tolls.isNotEmpty() || dangers.isNotEmpty())) {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (stops.isNotEmpty()) UpcomingStopsPanel(stops, stopsCollapsed) { stopsCollapsed = !stopsCollapsed }
                            if (tolls.isNotEmpty()) UpcomingTollsPanel(tolls, settings.tollRatePerKm.toDouble(), tollsCollapsed) { tollsCollapsed = !tollsCollapsed }
                            if (dangers.isNotEmpty()) UpcomingDangersPanel(dangers, settings.dangerZones, dangersCollapsed) { dangersCollapsed = !dangersCollapsed }
                        }
                    }
                }
            }
        }

        if (state.screen == Screen.SEARCH) {
            SearchPanel(
                query = state.query,
                results = state.results,
                nearbyCategory = state.nearbyCategory,
                onQuery = vm::onQueryChange,
                onPick = vm::selectPlace,
                onBack = vm::back,
                onCategory = vm::searchNearby,
                pickingOrigin = state.pickingOrigin,
                pickingStop = state.pickingStop,
                onMyPosition = { vm.setOrigin(null) },
                places = places,
                historyMatches = remember(state.query, places) { vm.matchHistory(state.query) },
                onPickHistory = vm::pickHistory,
                onRemoveHistory = vm::removeHistory,
                onPickFavorite = vm::openFavorite,
                onManagePlaces = { managePlaces = true },
                onlineResults = state.onlineResults,
                onlineSearching = state.onlineSearching,
                onlineMessage = state.onlineMessage,
                onSearchOnline = vm::searchOnline,
            )
        }

        // Boutons flottants
        // En navigation : tout en bas à droite, juste au-dessus du bandeau du bas, pour ne pas cacher les panneaux latéraux
        val navFabs = state.screen == Screen.NAVIGATION
        if (state.screen == Screen.BROWSE || navFabs) {
            val sheetDp = with(androidx.compose.ui.platform.LocalDensity.current) { sheetPx.toDp() }
            MapFabs(
                modifier = if (navFabs) Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 14.dp, bottom = sheetDp + 22.dp)
                    else Modifier.align(Alignment.CenterEnd).padding(end = 14.dp),
                following = state.following,
                map3d = settings.map3d,
                showRegions = state.screen == Screen.BROWSE,
                headingUp = if (state.screen == Screen.NAVIGATION) !settings.northUp else state.headingUp,
                onRecenter = {
                    val msg = vm.onLocateButton()
                    controller?.let { c -> c.headingUp = vm.state.value.headingUp; c.recenter() }
                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                },
                onToggle3d = { controller?.let { ctl -> ctl.pitch3d = !settings.map3d }; vm.toggle3d(!settings.map3d) },
                onRegions = onOpenRegions,
                extra = if (state.screen == Screen.NAVIGATION && state.simulating) {
                    { SimFab(state.sim.factor, simPanelOpen) { simPanelOpen = !simPanelOpen; simTouch++ } }
                } else null,
            )
        }

        Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp)
            .onSizeChanged { sheetPx = it.height }) {
            when (state.screen) {
                Screen.PLACE -> state.selected?.let { p ->
                    PlaceCard(place = p, error = state.routeError, onRoute = { vm.computeRoutes() }, onClose = vm::back, onStartHere = vm::useSelectedAsOrigin,
                        favorite = remember(p, places) { vm.isFavorite(p) }, onSave = { saveFullTrip = false; saving = true },
                        warning = state.placeWarning, onOpenRegions = onOpenRegions)
                }
                Screen.ROUTE_PREVIEW -> RoutePreviewSheet(
                    state = state,
                    onMode = vm::setMode,
                    onStart = { vm.startNavigation(false) },
                    onSimulate = { vm.startNavigation(true) },
                    onClose = vm::clearTrip,
                    onPickOrigin = vm::pickOrigin,
                    onSave = { saveFullTrip = true; saving = true },
                    onOpenRegions = onOpenRegions,
                    onInfo = { showInfo = true },
                    onOption = vm::selectOption,
                    vehicle = settings.vehicle,
                    collapsed = previewCollapsed,
                    onToggleCollapse = { vm.setPreviewCollapsed(!previewCollapsed) },
                    tollRate = settings.tollRatePerKm.toDouble(),
                    dangerZones = settings.dangerZones,
                    onAddStop = vm::addStop,
                    onRemoveStop = vm::removeStop,
                )
                Screen.NAVIGATION -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AnimatedVisibility(state.simulating && simPanelOpen,
                        enter = slideInVertically { it / 2 } + fadeIn(), exit = slideOutVertically { it / 2 } + fadeOut()) {
                        SimControls(
                            factor = state.sim.factor, paused = state.sim.paused,
                            onFactor = { vm.setSimFactor(it); simTouch++ }, onRestart = { vm.simRestart(); simTouch++ },
                            onRewind = { vm.simSeek(-vm.simStep()); simTouch++ }, onPlayPause = { vm.toggleSimPause(); simTouch++ },
                            onForward = { vm.simSeek(vm.simStep()); simTouch++ }, onStop = vm::stopNavigation,
                            onTestOffRoute = { vm.simTestOffRoute(); simPanelOpen = false },
                        )
                    }
                    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1000); now = System.currentTimeMillis() } }
                    val off = state.offRoute
                    if (off != null) OffRoutePanel(off, now, onChoose = { vm.chooseOffRoute(it) })
                    else NavigationBottomBar(
                        nav = state.nav, route = state.route, simulating = state.simulating,
                        travelledM = if (state.simulating) state.sim.along else state.nav?.alongMeters ?: 0.0,
                        elapsedMs = if (state.simulating) state.sim.elapsedMs else (now - state.navStartMs).coerceAtLeast(0),
                        onStop = vm::stopNavigation,
                    )
                }
                else -> Unit
            }
        }

        if (state.screen == Screen.NAVIGATION && !simPanelOpen) {
            Column(Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 16.dp, bottom = 96.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.nav?.speedLimitKmh?.let { SpeedLimitSign(it) }
                SpeedBubble(state.speedKmh, over = state.nav?.overSpeed == true)
            }
        }

        if (state.arrived) ArrivedOverlay(name = state.selected?.name ?: "", onClose = vm::stopNavigation, summary = state.tripSummary)
        if (!state.arrived && state.screen != Screen.NAVIGATION) state.tripSummary?.let { TripSummaryDialog(it, vm::dismissSummary) }
        if (showInfo && state.screen == Screen.ROUTE_PREVIEW) RouteInfoDialog(
            info = state.routeInfos[state.mode], mainRoads = state.route?.mainRoads == true,
            dangerZones = settings.dangerZones, route = state.route, vehicle = settings.vehicle, quote = state.fuelQuote,
            tollRate = settings.tollRatePerKm.toDouble(),
            onExport = { showExport = true },
            onOpenRegions = { showInfo = false; onOpenRegions() }, onDismiss = { showInfo = false },
        )
        if (showExport) RoadbookExportDialog(state.exporting, state.exported, state.exportError,
            onExport = { vm.exportRoadbook() }, onDismiss = { showExport = false; vm.dismissExport() })

        if (saving) state.selected?.let { p ->
            SaveFavoriteDialog(
                placeName = p.name, originName = state.origin?.name, categories = places.categories,
                defaultFullTrip = saveFullTrip,
                onSave = { label, cat, full -> vm.saveFavorite(label, cat, full); saving = false },
                onDismiss = { saving = false },
            )
        }
        if (managePlaces) ManagePlacesDialog(places, vm.placesActions) { managePlaces = false }
    }
}
